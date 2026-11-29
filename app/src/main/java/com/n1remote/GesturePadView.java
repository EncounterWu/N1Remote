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
 * 手势触摸区：一块干净的空白面板，只有跟随手指的柔和阴影。
 * <p>
 * 操作方式（按时间计步，像按住摇杆不放）：
 * 1. 从落点向某一方向划出 {@link #deadZone} → 立刻走一格，阴影跟手；
 * 2. 保持在这个方向不动 → 每隔 {@link #repeatInterval} 毫秒再走一格，
 * 按住越久走得越远，与滑了多远无关；
 * 3. 手指滑回落点附近 → 回中，连走立刻停；
 * 4. 换个方向滑 → 立刻按新方向走一格；
 * 5. 位移很小就抬指 → 发 OK。
 * <p>
 * 方向判定用"相对落点"的向量，所以回中和换向都很自然。
 */
public class GesturePadView extends View {

    public interface Listener {
        /**
         * @param keycode 方向键键码
         * @param repeat  true 表示这是按住之后的连走（可用更轻的反馈）
         */
        void onDirection(int keycode, boolean repeat);

        void onOk();
    }

    private static final int KEY_UP = 19;
    private static final int KEY_DOWN = 20;
    private static final int KEY_LEFT = 21;
    private static final int KEY_RIGHT = 22;

    private static final int DIR_NONE = 0;
    private static final int DIR_UP = 1;
    private static final int DIR_DOWN = 2;
    private static final int DIR_LEFT = 3;
    private static final int DIR_RIGHT = 4;

    private static final int SRC_NONE = 0;
    private static final int SRC_SWIPE = 1;
    private static final int SRC_ZONE = 2;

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

    /** 划出多远才开始第一格（只决定"算不算滑动"，与走几格无关） */
    private float deadZone = 14f;
    /** 位移小于这个值才算"点按"（点按发 OK） */
    private float tapSlop = 10f;
    /** 落点离面板中心多远之外才允许"原地长按连走" */
    private float zoneRadius = 48f;

    /** 按住一格的节奏：每隔这么久走一格 */
    private int repeatInterval = 220;
    /** 走完第一格之后，等这么久开始走第二格（给快速轻划留出"只走一格"的空间） */
    private long armDelay = 220L;
    /** 原地按住多久开始连走 */
    private long zoneHoldDelay = 520L;
    /** 按下后超过这个时间还没滑动，就不算点按了 */
    private long tapTimeout = 500L;

    private boolean tracking;
    private float downX, downY;
    private float maxDist;
    private long downAt;
    private int dir = DIR_NONE;
    private int dirSource = SRC_NONE;

    private final Runnable repeatTask = new Runnable() {
        @Override
        public void run() {
            if (!tracking || dir == DIR_NONE) {
                return;
            }
            if (listener != null) {
                listener.onDirection(keyOf(dir), true);
            }
            handler.postDelayed(this, Math.max(60, repeatInterval));
        }
    };

    /** 停在原地按住不放时，到时间就当作方向长按 */
    private final Runnable zoneHoldTask = new Runnable() {
        @Override
        public void run() {
            if (!tracking || dir != DIR_NONE) {
                return;
            }
            int zone = zoneOf(downX, downY);
            if (zone == DIR_NONE) {
                return;
            }
            dir = zone;
            dirSource = SRC_ZONE;
            if (listener != null) {
                listener.onDirection(zone, false);
            }
            handler.postDelayed(repeatTask, Math.max(60, repeatInterval));
        }
    };

    public GesturePadView(Context context) {
        super(context);
        init();
    }

    public GesturePadView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public GesturePadView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        density = getResources().getDisplayMetrics().density;
        deadZone = 14f * density;
        tapSlop = 10f * density;
        zoneRadius = 48f * density;
        glowRadius = 72f * density;
        glow = buildGlow();
        setClickable(true);
        setFocusable(false);
    }

    /** 预渲染一张径向渐变阴影，跟手时只做一次 drawBitmap，不每帧重建 shader */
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

    /**
     * 设置"按住走一格"的时间节奏。
     *
     * @param millis 相邻两格之间的间隔，越大越稳、越小越灵敏
     */
    public void setRepeatInterval(int millis) {
        repeatInterval = Math.max(60, millis);
        // 第二格起跳稍晚一点：快速轻划只走一格，按住不放才继续走
        armDelay = Math.max(190L, repeatInterval);
    }

    // ======================= 触摸判定 =======================

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                parentIntercept(true);
                tracking = true;
                downX = event.getX();
                downY = event.getY();
                moveGlow(downX, downY);
                downAt = SystemClock.uptimeMillis();
                maxDist = 0f;
                dir = DIR_NONE;
                dirSource = SRC_NONE;
                handler.removeCallbacks(repeatTask);
                handler.removeCallbacks(zoneHoldTask);
                handler.postDelayed(zoneHoldTask, zoneHoldDelay);
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                if (!tracking) {
                    return true;
                }
                final float x = event.getX();
                final float y = event.getY();
                moveGlow(x, y);

                final float dx = x - downX;
                final float dy = y - downY;
                final float dist = (float) Math.hypot(dx, dy);
                if (dist > maxDist) {
                    maxDist = dist;
                }

                int newDir;
                if (dist >= deadZone) {
                    newDir = Math.abs(dx) >= Math.abs(dy)
                            ? (dx > 0 ? DIR_RIGHT : DIR_LEFT)
                            : (dy > 0 ? DIR_DOWN : DIR_UP);
                } else if (dir != DIR_NONE && dirSource == SRC_SWIPE
                        && dist >= deadZone * 0.6f) {
                    // 滞回区：手指在阈值线上轻微抖动时不清方向，避免连走被打断后再触发
                    newDir = dir;
                } else {
                    newDir = DIR_NONE;
                }

                if (newDir == dir) {
                    // 方向没变就什么都不做：走几格完全由时间决定，和滑了多远无关
                    return true;
                }

                if (newDir == DIR_NONE && dirSource == SRC_ZONE && dist < deadZone) {
                    // 原地长按进行中，手指轻微抖动不清除
                    return true;
                }

                handler.removeCallbacks(zoneHoldTask);
                handler.removeCallbacks(repeatTask);
                dir = newDir;

                if (dir != DIR_NONE) {
                    dirSource = SRC_SWIPE;
                    if (listener != null) {
                        listener.onDirection(keyOf(dir), false);
                    }
                    handler.postDelayed(repeatTask, armDelay);
                } else {
                    dirSource = SRC_NONE;
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                boolean tap = tracking && dir == DIR_NONE && maxDist < tapSlop
                        && (SystemClock.uptimeMillis() - downAt) <= tapTimeout;
                release();
                if (tap) {
                    performClick();
                    if (listener != null) {
                        listener.onOk();
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                release();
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

    private void release() {
        handler.removeCallbacks(repeatTask);
        handler.removeCallbacks(zoneHoldTask);
        tracking = false;
        dir = DIR_NONE;
        dirSource = SRC_NONE;
        parentIntercept(false);
        fadeGlowOut();
    }

    private void parentIntercept(boolean disallow) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(disallow);
        }
    }

    /** 落点落在哪个方向区（离中心太近则不是方向） */
    private int zoneOf(float x, float y) {
        float dx = x - getWidth() / 2f;
        float dy = y - getHeight() / 2f;
        if (Math.hypot(dx, dy) < zoneRadius) {
            return DIR_NONE;
        }
        if (Math.abs(dx) >= Math.abs(dy)) {
            return dx > 0 ? DIR_RIGHT : DIR_LEFT;
        }
        return dy > 0 ? DIR_DOWN : DIR_UP;
    }

    private static int keyOf(int direction) {
        switch (direction) {
            case DIR_UP:
                return KEY_UP;
            case DIR_DOWN:
                return KEY_DOWN;
            case DIR_LEFT:
                return KEY_LEFT;
            case DIR_RIGHT:
                return KEY_RIGHT;
            default:
                return KEY_UP;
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

        // 空白面板
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(COLOR_PAD);
        canvas.drawRoundRect(rect, radius, radius, paint);

        // 跟手阴影（裁在面板内，不溢出圆角）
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

        // 边框最后画，压在阴影上面
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.1f * density);
        paint.setColor(COLOR_PAD_LINE);
        canvas.drawRoundRect(rect, radius, radius, paint);
    }
}
