package com.n1remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int KEY_UP = 19;
    private static final int KEY_DOWN = 20;
    private static final int KEY_LEFT = 21;
    private static final int KEY_RIGHT = 22;
    private static final int KEY_BACK = 4;
    private static final int KEY_VOL_UP = 24;
    private static final int KEY_VOL_MINUS = 25;
    private static final int KEY_HOME = 3;
    private static final int KEY_MENU = 82;
    private static final int KEY_OK = 23;
    private static final int KEY_ENTER = 66;
    private static final int KEY_POWER = 26;

    /** 按住多久之后开始连发 */
    private static final long REPEAT_START_DELAY = 380;

    private static final int COLOR_IDLE = 0xFFC6CBD2;
    private static final int COLOR_OK = 0xFF22C55E;
    private static final int COLOR_FAIL = 0xFFE5484D;
    private static final int COLOR_INK_SOFT = 0xFF6B7280;

    private static final int[] SPEEDS = {200, 130, 80};

    /** 手势模式的"按住走一格"节奏，慢 / 中 / 快 */
    private static final int[] GESTURE_SPEEDS = {320, 230, 160};

    /** 鼠标灵敏度：手指位移 → 光标位移的倍数 */
    private static final float[] MOUSE_GAINS = {0.55f, 0.9f, 1.35f};

    private static final int MODE_KEYS = 0;
    private static final int MODE_GESTURE = 1;
    private static final int MODE_MOUSE = 2;

    private static final int REQ_BT_PERMISSIONS = 1001;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final N1Client client = new N1Client();
    private final Discovery discovery = new Discovery();

    private SharedPreferences prefs;
    private Vibrator vibrator;
    private View dot;
    private TextView statusView;
    private View keysPad;
    private GesturePadView gesturePad;
    private View padMouse;
    private MousePadView mousePad;
    private TextView mouseStatus;
    private TextView segKeys;
    private TextView segGesture;
    private TextView segMouse;
    private TextView tipView;

    private BtMouse btMouse;

    private String ip = "";
    private boolean hapticOn = true;
    private int hapticLevel = 1;
    private int speedIndex = 1;
    private int gestureSpeedIndex = 1;
    private int mouseSpeedIndex = 1;
    private int mode = MODE_KEYS;
    private long lastFailToastAt = 0L;
    private boolean scanCancelled = false;

    private AlertDialog settingsDialog;
    private TextView[] settingsValues;
    private boolean pickerShowing;
    private boolean pickerAutoShown;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences("n1remote", MODE_PRIVATE);
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);

        dot = findViewById(R.id.dot);
        statusView = findViewById(R.id.status);
        keysPad = findViewById(R.id.pad_keys);
        gesturePad = findViewById(R.id.pad_gesture);
        padMouse = findViewById(R.id.pad_mouse);
        mousePad = findViewById(R.id.mouse_pad);
        mouseStatus = findViewById(R.id.mouse_status);
        segKeys = findViewById(R.id.seg_keys);
        segGesture = findViewById(R.id.seg_gesture);
        segMouse = findViewById(R.id.seg_mouse);
        tipView = findViewById(R.id.tip);

        btMouse = new BtMouse(this);
        btMouse.setListener(this::onBtState);

        loadPrefs();
        bindViews();

        if (ip.isEmpty()) {
            setStatus(COLOR_IDLE, getString(R.string.status_no_ip));
            handler.postDelayed(this::scan, 350);
        } else {
            applyIp(ip, true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从蓝牙设置页回来后自动重试一次，省得来回切模式
        if (mode == MODE_MOUSE && btMouse != null && btMouse.getState() != BtMouse.ST_READY) {
            ensureBtReady();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        discovery.cancel();
        if (btMouse != null) {
            btMouse.stop();
        }
        super.onDestroy();
    }

    // ======================= 按键绑定 =======================

    private void bindViews() {
        bindRepeatable(findViewById(R.id.btn_up), KEY_UP);
        bindRepeatable(findViewById(R.id.btn_down), KEY_DOWN);
        bindRepeatable(findViewById(R.id.btn_left), KEY_LEFT);
        bindRepeatable(findViewById(R.id.btn_right), KEY_RIGHT);
        bindRepeatable(findViewById(R.id.btn_vol_plus), KEY_VOL_UP);
        bindRepeatable(findViewById(R.id.btn_vol_minus), KEY_VOL_MINUS);

        bindTap(findViewById(R.id.btn_ok), KEY_OK);
        bindTap(findViewById(R.id.btn_back), KEY_BACK);
        bindTap(findViewById(R.id.btn_home), KEY_HOME);
        bindTap(findViewById(R.id.btn_menu), KEY_MENU);
        bindTap(findViewById(R.id.btn_setting), -1);

        findViewById(R.id.btn_scan).setOnClickListener(v -> {
            hapticTap();
            scan();
        });
        findViewById(R.id.text_bar).setOnClickListener(v -> {
            hapticTap();
            showTextInput();
        });
        findViewById(R.id.btn_settings).setOnClickListener(v -> {
            hapticTap();
            showSettings();
        });
        findViewById(R.id.btn_power).setOnClickListener(v -> {
            hapticTap();
            confirmPowerOff();
        });

        gesturePad.setListener(new GesturePadView.Listener() {
            @Override
            public void onDirection(int keycode, boolean repeat) {
                if (repeat) {
                    hapticTick();
                } else {
                    hapticTap();
                }
                sendKey(keycode);
            }

            @Override
            public void onOk() {
                hapticTap();
                sendKey(KEY_OK);
            }
        });

        segKeys.setOnClickListener(v -> setMode(MODE_KEYS));
        segGesture.setOnClickListener(v -> setMode(MODE_GESTURE));
        segMouse.setOnClickListener(v -> setMode(MODE_MOUSE));

        mousePad.setListener(new MousePadView.Listener() {
            @Override
            public void onMove(int dx, int dy) {
                btMouse.move(dx, dy);
            }

            @Override
            public void onButton(boolean down) {
                if (down) {
                    hapticTap();
                }
                btMouse.button(down);
            }

            @Override
            public void onClick() {
                hapticTap();
                btMouse.click();
            }

            @Override
            public void onScroll(int amount) {
                hapticTick();
                btMouse.wheel(amount * 2);
            }
        });
        mouseStatus.setOnClickListener(v -> onMouseStatusTap());

        applyMode();
    }

    // ======================= 控制方式：按键 / 手势 =======================

    private void setMode(int value) {
        if (mode == value) {
            return;
        }
        mode = value;
        hapticTap();
        savePrefs();
        applyMode();
    }

    private void applyMode() {
        boolean keys = mode == MODE_KEYS;
        boolean gesture = mode == MODE_GESTURE;
        boolean mouse = mode == MODE_MOUSE;
        keysPad.setVisibility(keys ? View.VISIBLE : View.GONE);
        gesturePad.setVisibility(gesture ? View.VISIBLE : View.GONE);
        padMouse.setVisibility(mouse ? View.VISIBLE : View.GONE);
        gesturePad.setRepeatInterval(GESTURE_SPEEDS[gestureSpeedIndex]);
        mousePad.setGain(MOUSE_GAINS[mouseSpeedIndex]);
        styleSeg(segKeys, keys);
        styleSeg(segGesture, gesture);
        styleSeg(segMouse, mouse);
        tipView.setText(keys ? R.string.tip : gesture ? R.string.tip_gesture : R.string.tip_mouse);

        if (mouse) {
            ensureBtReady();
        } else {
            btMouse.stop();
        }
    }

    // ======================= 蓝牙鼠标 =======================

    private void ensureBtReady() {
        if (!BtMouse.supported()) {
            onBtState(BtMouse.ST_UNSUPPORTED, null);
            return;
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        "android.permission.BLUETOOTH_CONNECT",
                        "android.permission.BLUETOOTH_ADVERTISE"}, REQ_BT_PERMISSIONS);
                return;
            }
        }
        btMouse.start();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_BT_PERMISSIONS) {
            return;
        }
        boolean granted = grantResults.length > 0;
        for (int result : grantResults) {
            if (result != PackageManager.PERMISSION_GRANTED) {
                granted = false;
            }
        }
        if (granted) {
            btMouse.start();
        } else {
            onBtState(BtMouse.ST_ERROR, "没有蓝牙权限");
        }
    }

    private void onBtState(int state, String detail) {
        if (mouseStatus == null) {
            return;
        }
        mouseStatus.setVisibility(View.VISIBLE);
        switch (state) {
            case BtMouse.ST_READY:
                // 连上之后把提示收起来，整块面板都留给触控
                pickerShowing = false;
                pickerAutoShown = false;
                mouseStatus.setVisibility(View.GONE);
                mouseStatus.setText(R.string.mouse_ready);
                mouseStatus.setTextColor(0xFF16A34A);
                break;
            case BtMouse.ST_PICK_DEVICE:
                mouseStatus.setText(getString(R.string.mouse_pick));
                mouseStatus.setTextColor(COLOR_INK_SOFT);
                if (!pickerAutoShown) {
                    pickerAutoShown = true;
                    showDevicePicker();
                }
                break;
            case BtMouse.ST_HID_REJECT:
                mouseStatus.setText(getString(R.string.mouse_hid_reject,
                        detail == null ? "没有回应" : detail));
                mouseStatus.setTextColor(COLOR_INK_SOFT);
                break;
            case BtMouse.ST_NEED_PAIR:
                mouseStatus.setText(getString(R.string.mouse_need_pair, btMouse.phoneName()));
                mouseStatus.setTextColor(COLOR_INK_SOFT);
                break;
            case BtMouse.ST_BT_OFF:
                mouseStatus.setText(R.string.mouse_bt_off);
                mouseStatus.setTextColor(COLOR_INK_SOFT);
                break;
            case BtMouse.ST_CONNECTING:
                mouseStatus.setText(detail == null ? getString(R.string.mouse_connecting)
                        : getString(R.string.mouse_connecting) + " · " + detail);
                mouseStatus.setTextColor(COLOR_INK_SOFT);
                break;
            case BtMouse.ST_UNSUPPORTED:
                mouseStatus.setText(R.string.mouse_unsupported);
                mouseStatus.setTextColor(COLOR_INK_SOFT);
                break;
            case BtMouse.ST_ERROR:
                mouseStatus.setText(getString(R.string.mouse_error,
                        detail == null ? "未知" : detail));
                mouseStatus.setTextColor(COLOR_INK_SOFT);
                break;
            default:
                mouseStatus.setText(R.string.mouse_preparing);
                mouseStatus.setTextColor(COLOR_INK_SOFT);
                break;
        }
    }

    /** 已配对设备列表：盒子固件常把自己报成"手机"，所以按类别排好并标出来 */
    private void showDevicePicker() {
        if (pickerShowing || isFinishing()) {
            return;
        }
        final List<android.bluetooth.BluetoothDevice> devices = btMouse.bonded();
        if (devices.isEmpty()) {
            Toast.makeText(this, R.string.mouse_no_bond, Toast.LENGTH_LONG).show();
            return;
        }
        final String[] items = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++) {
            items[i] = BtMouse.label(devices.get(i));
        }
        pickerShowing = true;
        new AlertDialog.Builder(this)
                .setTitle(R.string.bt_pick_title)
                .setItems(items, (d, which) -> {
                    pickerShowing = false;
                    btMouse.connect(BtMouse.addressOf(devices.get(which)));
                })
                .setNegativeButton(R.string.cancel, null)
                .setOnDismissListener(d -> pickerShowing = false)
                .show();
    }

    private void onMouseStatusTap() {
        hapticTap();
        int st = btMouse.getState();
        if (st == BtMouse.ST_BT_OFF) {
            try {
                startActivity(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE));
            } catch (Throwable ignored) {
            }
            return;
        }
        if (!BtMouse.supported()) {
            Toast.makeText(this, R.string.mouse_unsupported, Toast.LENGTH_LONG).show();
            return;
        }
        if ((st == BtMouse.ST_PICK_DEVICE || st == BtMouse.ST_HID_REJECT)
                && !btMouse.bonded().isEmpty()) {
            showDevicePicker();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.mouse_dialog_title)
                .setMessage(getString(R.string.mouse_dialog_msg, btMouse.phoneName()))
                .setPositiveButton(R.string.mouse_btn_discoverable,
                        (d, w) -> btMouse.requestDiscoverable(this))
                .setNeutralButton(R.string.mouse_btn_pick,
                        (d, w) -> showDevicePicker())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void styleSeg(TextView view, boolean selected) {
        view.setBackgroundResource(selected ? R.drawable.bg_seg_on : 0);
        view.setTextColor(selected ? 0xFFFFFFFF : COLOR_INK_SOFT);
    }

    private void bindTap(View view, final int keycode) {
        view.setSoundEffectsEnabled(false);
        view.setOnClickListener(v -> {
            hapticTap();
            if (keycode == -1) {
                sendSettingAction();
            } else {
                sendKey(keycode);
            }
        });
    }

    /** 按下即发一次，按住 380ms 后按设定间隔连续触发，抬手立刻停。 */
    private void bindRepeatable(View view, final int keycode) {
        view.setSoundEffectsEnabled(false);
        final Runnable[] task = new Runnable[1];
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.setPressed(true);
                        hapticTap();
                        sendKey(keycode);
                        task[0] = new Runnable() {
                            @Override
                            public void run() {
                                sendKey(keycode);
                                hapticTick();
                                handler.postDelayed(task[0], SPEEDS[speedIndex]);
                            }
                        };
                        handler.postDelayed(task[0], REPEAT_START_DELAY);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.setPressed(false);
                        if (task[0] != null) {
                            handler.removeCallbacks(task[0]);
                        }
                        v.performClick();
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    // ======================= 发送指令 =======================

    private void sendKey(int keycode) {
        client.sendKey(keycode, this::onSendResult);
    }

    private void sendSettingAction() {
        client.sendAction("setting", this::onSendResult);
    }

    private void onSendResult(boolean ok) {
        if (ok) {
            setStatus(COLOR_OK, getString(R.string.status_connected) + " · " + ip);
        } else {
            setStatus(COLOR_FAIL, getString(R.string.status_failed) + " · " + ip);
            long now = System.currentTimeMillis();
            if (now - lastFailToastAt > 4000) {
                lastFailToastAt = now;
                Toast.makeText(this, "连不上盒子，请确认 IP 和 WiFi", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void confirmPowerOff() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.power_confirm_title)
                .setMessage(R.string.power_confirm_msg)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.power, (d, w) -> sendKey(KEY_POWER))
                .show();
    }

    // ======================= 状态显示 =======================

    private void setStatus(int color, String text) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        dot.setBackground(d);
        statusView.setText(text);
    }

    // ======================= IP 设置与扫描 =======================

    private void applyIp(String value, boolean checkConnection) {
        ip = value;
        client.setIp(value);
        prefs.edit().putString("ip", value).apply();
        setStatus(COLOR_IDLE, value + " · 待连接");
        if (!checkConnection) {
            return;
        }
        client.ping(ok -> {
            if (ok) {
                setStatus(COLOR_OK, getString(R.string.status_connected) + " · " + ip);
            } else {
                setStatus(COLOR_FAIL, getString(R.string.status_failed) + " · " + ip);
            }
        });
    }

    private void scan() {
        if (isFinishing()) {
            return;
        }
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(getString(R.string.scanning));
        pd.setCanceledOnTouchOutside(false);
        pd.setCancelable(true);
        scanCancelled = false;
        pd.setOnCancelListener(dialog -> {
            scanCancelled = true;
            discovery.cancel();
        });
        pd.show();

        final int[] count = {0};
        discovery.start(new Discovery.Listener() {
            @Override
            public void onFound(String foundIp) {
                count[0]++;
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        pd.setMessage(getString(R.string.scanning) + "\n已发现 " + count[0] + " 台");
                    }
                });
            }

            @Override
            public void onFinish(final List<String> ips) {
                runOnUiThread(() -> {
                    if (isFinishing()) {
                        return;
                    }
                    if (pd.isShowing()) {
                        pd.dismiss();
                    }
                    if (scanCancelled) {
                        return;
                    }
                    onScanFinished(ips);
                });
            }
        });
    }

    private void onScanFinished(List<String> ips) {
        if (ips.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("没找到盒子")
                    .setMessage(R.string.scan_none)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.manual_input, (d, w) -> showIpInputDialog())
                    .show();
            return;
        }
        if (ips.size() == 1) {
            applyIp(ips.get(0), true);
            Toast.makeText(this, "已连接 " + ips.get(0), Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] items = ips.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(R.string.scan_found)
                .setItems(items, (d, which) -> applyIp(items[which], true))
                .setNegativeButton(R.string.manual_input, (d, w) -> showIpInputDialog())
                .show();
    }

    private void showIpInputDialog() {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint(R.string.input_hint);
        et.setText(ip);
        et.setSelection(et.getText().length());

        FrameLayout box = new FrameLayout(this);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);
        box.addView(et, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle(R.string.input_title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, (d, w) -> {
                    String value = et.getText().toString().trim();
                    if (!isValidIp(value)) {
                        Toast.makeText(this, R.string.input_invalid, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    applyIp(value, true);
                })
                .show();
    }

    private static boolean isValidIp(String value) {
        if (value == null) {
            return false;
        }
        String[] parts = value.trim().split("\\.");
        if (parts.length != 4) {
            return false;
        }
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 3) {
                return false;
            }
            int n;
            try {
                n = Integer.parseInt(p);
            } catch (NumberFormatException e) {
                return false;
            }
            if (n < 0 || n > 255) {
                return false;
            }
        }
        return true;
    }

    // ======================= 设置面板 =======================

    private void showSettings() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(6), 0, dp(6));

        String[] titles = {
                getString(R.string.settings_haptic),
                getString(R.string.settings_level),
                getString(R.string.settings_speed),
                getString(R.string.settings_gesture_speed),
                getString(R.string.settings_mouse_speed),
                getString(R.string.settings_ip)
        };
        settingsValues = new TextView[titles.length];

        for (int i = 0; i < titles.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(22), dp(14), dp(22), dp(14));
            TypedValue out = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, out, true);
            row.setBackgroundResource(out.resourceId);

            TextView title = new TextView(this);
            title.setText(titles[i]);
            title.setTextSize(15);
            title.setTextColor(0xFF262B33);
            title.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView value = new TextView(this);
            value.setTextSize(14);
            value.setTextColor(COLOR_INK_SOFT);
            settingsValues[i] = value;

            row.addView(title);
            row.addView(value);
            final int index = i;
            row.setOnClickListener(v -> {
                onSettingTap(index);
                refreshSettingsValues();
            });
            root.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        LinearLayout scanRow = new LinearLayout(this);
        scanRow.setOrientation(LinearLayout.HORIZONTAL);
        scanRow.setGravity(Gravity.CENTER_VERTICAL);
        scanRow.setPadding(dp(22), dp(14), dp(22), dp(14));
        TypedValue out2 = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, out2, true);
        scanRow.setBackgroundResource(out2.resourceId);
        TextView scanText = new TextView(this);
        scanText.setText(R.string.settings_scan);
        scanText.setTextSize(15);
        scanText.setTextColor(0xFFE5484D);
        scanRow.addView(scanText);
        scanRow.setOnClickListener(v -> {
            if (settingsDialog != null) {
                settingsDialog.dismiss();
            }
            scan();
        });
        root.addView(scanRow);

        refreshSettingsValues();

        settingsDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.settings)
                .setView(root)
                .setNegativeButton("关闭", null)
                .create();
        settingsDialog.show();
    }

    private void onSettingTap(int index) {
        switch (index) {
            case 0:
                hapticOn = !hapticOn;
                hapticTap();
                savePrefs();
                break;
            case 1:
                hapticLevel = (hapticLevel + 1) % 3;
                hapticTap();
                savePrefs();
                break;
            case 2:
                speedIndex = (speedIndex + 1) % SPEEDS.length;
                savePrefs();
                break;
            case 3:
                gestureSpeedIndex = (gestureSpeedIndex + 1) % GESTURE_SPEEDS.length;
                gesturePad.setRepeatInterval(GESTURE_SPEEDS[gestureSpeedIndex]);
                savePrefs();
                break;
            case 4:
                mouseSpeedIndex = (mouseSpeedIndex + 1) % MOUSE_GAINS.length;
                mousePad.setGain(MOUSE_GAINS[mouseSpeedIndex]);
                savePrefs();
                break;
            case 5:
                showIpInputDialog();
                break;
            default:
                break;
        }
    }

    private void refreshSettingsValues() {
        if (settingsValues == null) {
            return;
        }
        settingsValues[0].setText(hapticOn ? R.string.on : R.string.off);
        settingsValues[1].setText(hapticLevel == 0 ? R.string.level_low
                : hapticLevel == 1 ? R.string.level_normal : R.string.level_strong);
        settingsValues[2].setText(getString(speedIndex == 0 ? R.string.speed_slow
                : speedIndex == 1 ? R.string.speed_normal : R.string.speed_fast)
                + " · " + SPEEDS[speedIndex] + "ms");
        settingsValues[3].setText(getString(gestureSpeedIndex == 0 ? R.string.speed_slow
                : gestureSpeedIndex == 1 ? R.string.speed_normal : R.string.speed_fast)
                + " · " + GESTURE_SPEEDS[gestureSpeedIndex] + "ms");
        settingsValues[4].setText(getString(mouseSpeedIndex == 0 ? R.string.speed_slow
                : mouseSpeedIndex == 1 ? R.string.speed_normal : R.string.speed_fast)
                + " · ×" + MOUSE_GAINS[mouseSpeedIndex]);
        settingsValues[5].setText(ip.isEmpty() ? "未设置" : ip);
    }

    // ======================= 文字输入 =======================

    /** 发送代次：每次新的发送自增，旧的回调看到代次变了就不再继续 */
    private int typeGeneration = 0;

    private void showTextInput() {
        if (ip.isEmpty()) {
            Toast.makeText(this, R.string.status_no_ip, Toast.LENGTH_SHORT).show();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(10), dp(20), dp(2));

        final EditText edit = new EditText(this);
        edit.setHint(R.string.text_hint);
        edit.setTextSize(16);
        edit.setGravity(Gravity.TOP | Gravity.START);
        edit.setMinLines(3);
        edit.setMaxLines(5);
        edit.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView note = new TextView(this);
        note.setText(R.string.text_note);
        note.setTextSize(11.5f);
        note.setTextColor(COLOR_INK_SOFT);
        note.setPadding(0, dp(8), 0, 0);
        root.addView(note);

        final CheckBox enter = new CheckBox(this);
        enter.setText(R.string.text_enter);
        enter.setTextSize(13);
        enter.setChecked(true);
        enter.setTextColor(0xFF262B33);
        root.addView(enter);

        final TextView progress = new TextView(this);
        progress.setTextSize(12.5f);
        progress.setTextColor(COLOR_INK_SOFT);
        progress.setVisibility(View.GONE);
        root.addView(progress);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.text_title)
                .setView(root)
                .setPositiveButton(R.string.text_send, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.show();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        edit.requestFocus();

        final View sendBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        sendBtn.setOnClickListener(v -> {
            String raw = edit.getText().toString();
            final ArrayList<Integer> codes = new ArrayList<>();
            int skipped = 0;
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                int key = KeyMap.codeOf(c);
                if (key > 0) {
                    codes.add(key);
                } else if (!Character.isWhitespace(c)) {
                    skipped++;
                }
            }
            if (enter.isChecked()) {
                codes.add(KEY_ENTER);
            }
            if (codes.isEmpty()) {
                Toast.makeText(this, R.string.text_none, Toast.LENGTH_SHORT).show();
                return;
            }
            if (skipped > 0) {
                Toast.makeText(this, getString(R.string.text_skipped, skipped),
                        Toast.LENGTH_LONG).show();
            }

            final int gen = ++typeGeneration;
            progress.setVisibility(View.VISIBLE);
            sendBtn.setEnabled(false);
            edit.setEnabled(false);
            hideIme(edit);
            dialog.setCancelable(false);
            typeAt(codes, 0, gen, progress, dialog, sendBtn);
        });
    }

    /** 逐字符串行发送：等上一个字符的响应回来再发下一个，保证顺序 */
    private void typeAt(final List<Integer> codes, final int index, final int gen,
                        final TextView progress, final AlertDialog dialog, final View sendBtn) {
        if (gen != typeGeneration) {
            return;
        }
        if (index >= codes.size()) {
            if (dialog.isShowing()) {
                dialog.dismiss();
            }
            hapticTap();
            Toast.makeText(this, getString(R.string.text_done, codes.size()),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        progress.setText(getString(R.string.text_typing, index + 1, codes.size()));
        client.sendKey(codes.get(index), ok -> {
            if (gen != typeGeneration) {
                return;
            }
            if (!ok) {
                vibrate(60);
                progress.setText(getString(R.string.text_fail, index + 1));
                if (dialog.isShowing()) {
                    dialog.setCancelable(true);
                    sendBtn.setEnabled(true);
                }
                Toast.makeText(this, getString(R.string.text_fail, index + 1),
                        Toast.LENGTH_LONG).show();
                return;
            }
            typeAt(codes, index + 1, gen, progress, dialog, sendBtn);
        });
    }

    private void hideIme(View view) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    // ======================= 振动 =======================

    private void hapticTap() {
        vibrate(22);
    }

    private void hapticTick() {
        vibrate(12);
    }

    private void vibrate(int millis) {
        if (!hapticOn || vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                int amplitude = hapticLevel == 0 ? 70 : hapticLevel == 1 ? 140 : 255;
                vibrator.vibrate(VibrationEffect.createOneShot(millis, amplitude));
            } else {
                vibrator.vibrate(millis);
            }
        } catch (Exception ignored) {
            // 某些机型在静音/省电模式下会抛异常，忽略即可
        }
    }

    // ======================= 持久化 =======================

    private void loadPrefs() {
        hapticOn = prefs.getBoolean("haptic", true);
        hapticLevel = prefs.getInt("level", 1);
        speedIndex = prefs.getInt("speed", 1);
        gestureSpeedIndex = prefs.getInt("gspeed", 1);
        mouseSpeedIndex = prefs.getInt("mspeed", 1);
        mode = prefs.getInt("mode", MODE_KEYS);
        ip = prefs.getString("ip", "");
        if (speedIndex < 0 || speedIndex >= SPEEDS.length) {
            speedIndex = 1;
        }
        if (gestureSpeedIndex < 0 || gestureSpeedIndex >= GESTURE_SPEEDS.length) {
            gestureSpeedIndex = 1;
        }
        if (mouseSpeedIndex < 0 || mouseSpeedIndex >= MOUSE_GAINS.length) {
            mouseSpeedIndex = 1;
        }
        if (hapticLevel < 0 || hapticLevel > 2) {
            hapticLevel = 1;
        }
        if (mode != MODE_KEYS && mode != MODE_GESTURE && mode != MODE_MOUSE) {
            mode = MODE_KEYS;
        }
        client.setIp(ip);
    }

    private void savePrefs() {
        prefs.edit()
                .putBoolean("haptic", hapticOn)
                .putInt("level", hapticLevel)
                .putInt("speed", speedIndex)
                .putInt("gspeed", gestureSpeedIndex)
                .putInt("mspeed", mouseSpeedIndex)
                .putInt("mode", mode)
                .apply();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
