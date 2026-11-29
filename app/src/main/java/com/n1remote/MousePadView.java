package com.n1remote;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * 鼠标触控板：外观与手势区一致（纯白面板 + 跟手阴影），行为按笔记本触控板来。
 * <p>
 * 1. 单指移动 → 光标按位移量移动（相对位移，和物理鼠标一样）；
 * 2. 轻点 → 左键单击；
 * 3. 按住 {@link #dragDelay} 毫秒后再移动 → 按住左键拖动（拖进度条、拖瀑布流）；
 * 4. 两指上下滑 → 滚轮（电视上没有滚轮事件时也能翻页/翻列表）。
 */
public class MousePadView extends View {

    public interface Listener {
        void onMove(int dx, int dy);

        void onButton(boolean down);

        void onClick();

        void onScroll(int amount);
    }

    private static final int COLOR_PAD = 0xFFFFFFFF;
    private static final int COLOR_PAD_LINE = 0xFFE3E6EB;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clipPath = new Path();

    private Listener listener;

    private Bitmap glow;
    private float glowRadius;
    private float glowAlpha;
    private float touchX = -1f;
    private float touchY = -1f;
    private ValueAnimator fadeAnim;

    private float density = 2f;

    /** 手指位移 → 光标位移的倍数（越大光标跑得越快） */
    private float gain = 0.9f;
    /** 单个 HID 报告最多走多少单位：报告越小，盒子那边的"加速曲线"越不起作用 */
    private static final int MAX_STEP = 6;
    /** 一次触摸事件最多攒多少单位：手指狂甩时也不让它一帧瞬移半屏 */
    private static final float MAX_PER_EVENT = 24f;
    /** 位移小于这个值才算点按 */
    private float tapSlop = 10f;
    /** 判定"按住拖动"时的静止容差，比 tapSlop 更严，免得划到一半停一下就变成拖动 */
    private float dragSlop = 6f;
    /** 按住多久后开始拖动 */
    private long dragDelay = 520L;
    /** 两指滚动：每划过这么多 dp 发一格滚轮 */
    private float scrollStep = 18f;

    private boolean tracking;
    private float lastX, lastY;
    private float downX, downY;
    private float maxDist;
    private long downAt;
    private float pendingX, pendingY;
    private boolean dragging;
    private boolean scrollMode;
    private float scrollLastY;
    private float scrollAcc;

    private final Runnable armDrag = new Runnable() {
        @Override
        public void run() {
            if (!tracking || dragging || scrollMode || maxDist > dragSlop) {
                return;
            }
            dragging = true;
            if (listener != null) {
                listener.onButton(true);
            }
        }
    };

    public MousePadView(Context context) {
        super(context);
        init();
    }

    public MousePadView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public MousePadView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        density = getResources().getDisplayMetrics().density;
        tapSlop = 10f * density;
        dragSlop = 6f * density;
        scrollStep = 18f * density;
        glowRadius = 72f * density;
        glow = buildGlow();
        setClickable(true);
        setFocusable(false);
    }

    private Bitmap buildGlow() {
        int size = Math.max(2, (int) (glowRadius * 2f));
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(glowRadius, glowRadius, glowRadius,
                new int[]{0x40000000, 0x1B000000, 0x00000000},
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP));
        c.drawCircle(glowRadius, glowRadius, glowRadius, p);
        return bmp;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** 光标灵敏度倍数 */
    public void setGain(float value) {
        gain = Math.max(0.3f, Math.min(3f, value));
    }

    public float getGain() {
        return gain;
    }

    // ======================= 触摸判定 =======================

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                parentIntercept(true);
                tracking = true;
                downX = lastX = event.getX();
                downY = lastY = event.getY();
                downAt = SystemClock.uptimeMillis();
                maxDist = 0f;
                pendingX = pendingY = 0f;
                dragging = false;
                scrollMode = false;
                scrollAcc = 0f;
                moveGlow(downX, downY);
                handler.removeCallbacks(armDrag);
                handler.postDelayed(armDrag, dragDelay);
                return true;
            }

            case MotionEvent.ACTION_POINTER_DOWN: {
                // 第二根手指落下 → 进入滚动模式，别把它当成拖动
                if (dragging) {
                    dragging = false;
                    if (listener != null) {
                        listener.onButton(false);
                    }
                }
                handler.removeCallbacks(armDrag);
                scrollMode = true;
                scrollLastY = averageY(event);
                scrollAcc = 0f;
                moveGlow(event.getX(0), event.getY(0));
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                if (!tracking) {
                    return true;
                }
                if (scrollMode && event.getPointerCount() >= 2) {
                    float y = averageY(event);
                    scrollAcc += (scrollLastY - y);
                    scrollLastY = y;
                    while (Math.abs(scrollAcc) >= scrollStep) {
                        int dir = scrollAcc > 0 ? 1 : -1;
                        scrollAcc -= dir * scrollStep;
                        if (listener != null) {
                            listener.onScroll(dir);
                        }
                    }
                    moveGlow(event.getX(0), event.getY(0));
                    return true;
                }

                float x = event.getX();
                float y = event.getY();
                float ddx = x - lastX;
                float ddy = y - lastY;
                lastX = x;
                lastY = y;
                moveGlow(x, y);

                float dist = (float) Math.hypot(x - downX, y - downY);
                if (dist > maxDist) {
                    maxDist = dist;
                }

                accMove(ddx, ddy);
                return true;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                // 抬起一根手指，剩下那根继续当单指用
                if (scrollMode) {
                    scrollMode = false;
                    scrollAcc = 0f;
                    int remaining = event.getActionIndex() == 0 ? 1 : 0;
                    lastX = event.getX(remaining);
                    lastY = event.getY(remaining);
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                boolean tap = tracking && !dragging && !scrollMode && maxDist < tapSlop
                        && (SystemClock.uptimeMillis() - downAt) <= 300L;
                boolean wasDragging = dragging;
                release();
                if (wasDragging) {
                    if (listener != null) {
                        listener.onButton(false);
                    }
                } else if (tap) {
                    performClick();
                    if (listener != null) {
                        listener.onClick();
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                boolean wasDragging = dragging;
                release();
                if (wasDragging && listener != null) {
                    listener.onButton(false);
                }
                return true;
            }

            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    /**
     * 把这段位移换算成若干个"小报告"发出去。
     * <p>
     * 一次报很大的位移时，主机（盒子）往往按"速度"做非线性放大，看起来就像 Windows 的
     * "提高鼠标精准度"；把它拆成每份不超过 {@link #MAX_STEP} 单位，曲线就基本退化成线性，
     * 同时也不会撞上 HID 报告 8 位有符号的上限。
     */
    private void accMove(float ddx, float ddy) {
        pendingX += clamp(ddx * gain, MAX_PER_EVENT);
        pendingY += clamp(ddy * gain, MAX_PER_EVENT);
        for (int i = 0; i < 8; i++) {
            int mx = (int) clamp(pendingX, MAX_STEP);
            int my = (int) clamp(pendingY, MAX_STEP);
            if (mx == 0 && my == 0) {
                break;
            }
            pendingX -= mx;
            pendingY -= my;
            if (listener != null) {
                listener.onMove(mx, my);
            }
        }
    }

    private static float clamp(float value, float limit) {
        if (value > limit) {
            return limit;
        }
        if (value < -limit) {
            return -limit;
        }
        return value;
    }

    private static float averageY(MotionEvent event) {
        float sum = 0f;
        int count = event.getPointerCount();
        for (int i = 0; i < count; i++) {
            sum += event.getY(i);
        }
        return count > 0 ? sum / count : 0f;
    }

    private void release() {
        handler.removeCallbacks(armDrag);
        tracking = false;
        dragging = false;
        scrollMode = false;
        pendingX = pendingY = 0f;
        parentIntercept(false);
        fadeGlowOut();
    }

    private void parentIntercept(boolean disallow) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(disallow);
        }
    }

    // ======================= 跟手阴影 =======================

    private void moveGlow(float x, float y) {
        if (fadeAnim != null) {
            fadeAnim.cancel();
            fadeAnim = null;
        }
        touchX = x;
        touchY = y;
        glowAlpha = 1f;
        invalidate();
    }

    private void fadeGlowOut() {
        if (fadeAnim != null) {
            fadeAnim.cancel();
        }
        fadeAnim = ValueAnimator.ofFloat(glowAlpha, 0f);
        fadeAnim.setDuration(160L);
        fadeAnim.addUpdateListener(a -> {
            glowAlpha = (Float) a.getAnimatedValue();
            invalidate();
        });
        fadeAnim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (fadeAnim != null) {
            fadeAnim.cancel();
            fadeAnim = null;
        }
        handler.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }

    // ======================= 绘制 =======================

    @Override
    protected void onDraw(Canvas canvas) {
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        final float inset = density;
        float radius = 28f * density;
        rect.set(inset, inset, w - inset, h - inset);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(COLOR_PAD);
        canvas.drawRoundRect(rect, radius, radius, paint);

        if (glowAlpha > 0.004f && glow != null && touchX >= 0) {
            canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW);
            canvas.clipPath(clipPath);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha((int) (255f * glowAlpha));
            canvas.drawBitmap(glow, touchX - glowRadius, touchY - glowRadius, paint);
            paint.setAlpha(255);
            canvas.restore();
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.1f * density);
        paint.setColor(COLOR_PAD_LINE);
        canvas.drawRoundRect(rect, radius, radius, paint);
    }
}
