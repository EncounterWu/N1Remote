package com.n1remote;

import android.annotation.TargetApi;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import android.bluetooth.BluetoothClass;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * 把手机变成一只标准的蓝牙鼠标（HID Device）。
 * <p>
 * 盒子那边什么都不用装：它会把手机当成一个普通蓝牙鼠标，由系统自己画光标，
 * 所以 PiliPlus 这种纯触控应用也能用——点哪就是哪。
 * <p>
 * 流程：注册 HID 服务 → 在电视的蓝牙设置里搜索并配对这台手机 → 自动连接 → 开始发报告。
 * 配对一次后 MAC 记在本地，下次进鼠标模式自动重连。
 */
@TargetApi(28)
public class BtMouse {

    public interface Listener {
        void onState(int state, String detail);
    }

    public static final int ST_UNSUPPORTED = 0;
    public static final int ST_BT_OFF = 1;
    public static final int ST_NEED_PAIR = 2;
    public static final int ST_WORKING = 3;
    public static final int ST_CONNECTING = 4;
    public static final int ST_READY = 5;
    public static final int ST_ERROR = 6;
    /** 手机已配对若干设备，需要用户指明哪台是盒子 */
    public static final int ST_PICK_DEVICE = 7;
    /** 盒子收下了配对，但不接受 HID（鼠标）连接 */
    public static final int ST_HID_REJECT = 8;

    /** 连接失败后最多再重试几次 */
    private static final int CONNECT_RETRY = 2;
    /** 发起连接后多久没回声就算失败 */
    private static final long CONNECT_TIMEOUT = 6000L;

    /** 3 键鼠标 + 滚轮；不带 Report ID，报告长度固定 4 字节 */
    private static final byte[] REPORT_MAP = {
            0x05, 0x01,        // Usage Page (Generic Desktop)
            0x09, 0x02,        // Usage (Mouse)
            (byte) 0xA1, 0x01, // Collection (Application)
            0x09, 0x01,        //   Usage (Pointer)
            (byte) 0xA1, 0x00, //   Collection (Physical)
            0x05, 0x09,        //     Usage Page (Button)
            0x19, 0x01,        //     Usage Minimum (1)
            0x29, 0x03,        //     Usage Maximum (3)
            0x15, 0x00,        //     Logical Minimum (0)
            0x25, 0x01,        //     Logical Maximum (1)
            (byte) 0x95, 0x03, //     Report Count (3)
            0x75, 0x01,        //     Report Size (1)
            (byte) 0x81, 0x02, //     Input (Data,Var,Abs)
            (byte) 0x95, 0x01, //     Report Count (1)
            0x75, 0x05,        //     Report Size (5)  按钮后的填充位
            (byte) 0x81, 0x01, //     Input (Const)
            0x05, 0x01,        //     Usage Page (Generic Desktop)
            0x09, 0x30,        //     Usage (X)
            0x09, 0x31,        //     Usage (Y)
            0x09, 0x38,        //     Usage (Wheel)
            0x15, (byte) 0x81, //     Logical Minimum (-127)
            0x25, 0x7F,        //     Logical Maximum (127)
            0x75, 0x08,        //     Report Size (8)
            (byte) 0x95, 0x03, //     Report Count (3)
            (byte) 0x81, 0x06, //     Input (Data,Var,Rel)
            (byte) 0xC0,       //   End Collection
            (byte) 0xC0        // End Collection
    };

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Listener listener;
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private BluetoothDevice device;
    private boolean registered;
    private int state = ST_UNSUPPORTED;
    private String detail;
    private int buttons;
    private int connectAttempts;

    private final Executor executor = new Executor() {
        @Override
        public void execute(Runnable command) {
            handler.post(command);
        }
    };

    private final BluetoothProfile.ServiceListener serviceListener = new BluetoothProfile.ServiceListener() {
        @Override
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            hid = (BluetoothHidDevice) proxy;
            registerApp();
        }

        @Override
        public void onServiceDisconnected(int profile) {
            hid = null;
            registered = false;
            device = null;
            setState(ST_NEED_PAIR, null);
        }
    };

    private final BluetoothHidDevice.Callback callback = new BluetoothHidDevice.Callback() {
        @Override
        public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean isRegistered) {
            registered = isRegistered;
            if (!isRegistered) {
                setState(ST_ERROR, "系统不允许注册 HID 服务");
                return;
            }
            if (state == ST_READY && device != null) {
                return;
            }
            if (pluggedDevice != null) {
                connectAttempts = 0;
                connectTo(pluggedDevice);
                return;
            }
            BluetoothDevice saved = savedDevice();
            if (saved != null) {
                connectAttempts = 0;
                connectTo(saved);
                return;
            }
            // 没记过地址：从系统已配对列表里找一个最像盒子的（盒子固件常把自己报成"手机"）
            String auto = autoPick();
            if (auto != null) {
                connectAttempts = 0;
                connectTo(remote(auto));
                return;
            }
            List<BluetoothDevice> all = bonded();
            if (all.isEmpty()) {
                setState(ST_NEED_PAIR, "手机蓝牙里还没有任何配对设备");
            } else {
                setState(ST_PICK_DEVICE, "已配对 " + all.size() + " 台");
            }
        }

        @Override
        public void onConnectionStateChanged(BluetoothDevice d, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                device = d;
                connectAttempts = 0;
                saveMac(safeAddress(d));
                setState(ST_READY, null);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                BluetoothDevice old = device;
                device = null;
                buttons = 0;
                if (state == ST_READY) {
                    connectAttempts = 0;
                    if (old != null && registered) {
                        setState(ST_CONNECTING, "断线重连");
                        connectTo(old);
                    } else {
                        setState(ST_NEED_PAIR, "连接已断开");
                    }
                } else if (state == ST_CONNECTING && old != null) {
                    retryOrFail(old, null);
                }
            }
        }
    };

    public BtMouse(Context context) {
        this.ctx = context.getApplicationContext();
        this.prefs = ctx.getSharedPreferences("n1remote", Context.MODE_PRIVATE);
    }

    public static boolean supported() {
        return Build.VERSION.SDK_INT >= 28 && BluetoothAdapter.getDefaultAdapter() != null;
    }

    public void setListener(Listener l) {
        listener = l;
        if (l != null) {
            l.onState(state, detail);
        }
    }

    public int getState() {
        return state;
    }

    public boolean isReady() {
        return state == ST_READY;
    }

    /** 手机在蓝牙里显示的名字，配对时对照用 */
    public String phoneName() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) {
            return "手机";
        }
        try {
            String name = a.getName();
            return name == null || name.isEmpty() ? "手机" : name;
        } catch (SecurityException e) {
            return "手机";
        }
    }

    public String boxAddress() {
        return prefs.getString("bt_mac", "");
    }

    /** 打开 HID 服务；蓝牙没开或系统太老会给出对应状态 */
    public void start() {
        if (Build.VERSION.SDK_INT < 28) {
            setState(ST_UNSUPPORTED, "系统版本低于 Android 9");
            return;
        }
        adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            setState(ST_UNSUPPORTED, "这台手机没有蓝牙");
            return;
        }
        boolean enabled;
        try {
            enabled = adapter.isEnabled();
        } catch (SecurityException e) {
            setState(ST_ERROR, "缺少蓝牙权限");
            return;
        }
        if (!enabled) {
            setState(ST_BT_OFF, null);
            return;
        }
        if (hid != null) {
            if (registered) {
                // 已经注册过 HID 服务，只把当前状态回放给界面，避免重复注册
                notifyState();
            } else {
                registerApp();
            }
            return;
        }
        setState(ST_WORKING, null);
        try {
            adapter.getProfileProxy(ctx, serviceListener, BluetoothProfile.HID_DEVICE);
        } catch (Throwable t) {
            setState(ST_ERROR, t.getClass().getSimpleName());
            return;
        }
        // 有的 ROM 直接砍掉了 HID 设备服务，getProfileProxy 会一直不回调，这里兜个底
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (hid == null && state == ST_WORKING) {
                    setState(ST_ERROR, "系统没提供 HID 服务（ROM 砍了蓝牙鼠标功能）");
                }
            }
        }, 5000L);
    }

    public void stop() {
        handler.removeCallbacksAndMessages(null);
        if (hid != null) {
            try {
                if (device != null) {
                    hid.disconnect(device);
                }
                hid.unregisterApp();
            } catch (Throwable ignored) {
            }
            if (adapter != null) {
                try {
                    adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
                } catch (Throwable ignored) {
                }
            }
        }
        hid = null;
        device = null;
        registered = false;
    }

    /** 让手机在 5 分钟内可被电视搜索到 */
    public void requestDiscoverable(Activity activity) {
        try {
            Intent intent = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            intent.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
            activity.startActivity(intent);
        } catch (Throwable t) {
            setState(ST_ERROR, "无法打开可见模式");
        }
    }

    public void openBluetoothSettings(Activity activity) {
        try {
            activity.startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
        } catch (Throwable ignored) {
        }
    }

    // ======================= 动作 =======================

    public void move(int dx, int dy) {
        report(buttons, dx, dy, 0);
    }

    public void button(boolean down) {
        buttons = down ? 1 : 0;
        report(buttons, 0, 0, 0);
    }

    /** 左键单击：按下和抬起之间留一点间隔，盒子才认得出是一次点击 */
    public void click() {
        button(true);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                button(false);
            }
        }, 45L);
    }

    public void wheel(int amount) {
        report(buttons, 0, 0, amount);
    }

    // ======================= 内部 =======================

    private void registerApp() {
        if (hid == null) {
            return;
        }
        try {
            BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                    "N1 Remote", "N1 remote mouse", "n1remote",
                    BluetoothHidDevice.SUBCLASS1_MOUSE, REPORT_MAP);
            boolean ok = hid.registerApp(sdp, null, null, executor, callback);
            if (!ok) {
                setState(ST_ERROR, "系统拒绝了注册（这台 ROM 没有 HID 设备功能）");
            }
        } catch (Throwable t) {
            setState(ST_ERROR, t.getClass().getSimpleName());
        }
    }

    private void connectTo(final BluetoothDevice d) {
        if (hid == null || d == null || !registered) {
            return;
        }
        device = d;
        if (state != ST_CONNECTING) {
            setState(ST_CONNECTING, null);
        }
        boolean ok;
        try {
            ok = hid.connect(d);
        } catch (Throwable t) {
            ok = false;
        }
        if (ok) {
            watchTimeout(d);
            return;
        }
        device = null;
        retryOrFail(d, null);
    }

    /** 连接没成：先重试几次，还不行就给出可读的原因 */
    private void retryOrFail(final BluetoothDevice d, String why) {
        if (d == null) {
            setState(ST_NEED_PAIR, why);
            return;
        }
        if (connectAttempts < CONNECT_RETRY) {
            connectAttempts++;
            setState(ST_CONNECTING, "第 " + (connectAttempts + 1) + " 次尝试");
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    connectTo(d);
                }
            }, 1200L);
            return;
        }
        int tried = connectAttempts;
        connectAttempts = 0;
        device = null;
        buttons = 0;
        int bond = -1;
        try {
            bond = d.getBondState();
        } catch (Throwable ignored) {
        }
        if (bond != BluetoothDevice.BOND_BONDED) {
            setState(ST_NEED_PAIR, "这台设备还没配对");
            return;
        }
        if (why == null) {
            why = tried > 0 ? "试了 " + (tried + 1) + " 次都没接住" : "没有回应";
        }
        setState(ST_HID_REJECT, why);
    }

    /** connect() 说成功也可能永远没有回调，超时就当失败 */
    private void watchTimeout(final BluetoothDevice target) {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (state == ST_CONNECTING && device == target) {
                    device = null;
                    retryOrFail(target, "盒子 6 秒内没有回应");
                }
            }
        }, CONNECT_TIMEOUT);
    }

    /** 系统里已配对的设备，越像电视盒子排得越前 */
    public List<BluetoothDevice> bonded() {
        List<BluetoothDevice> list = new ArrayList<>();
        if (adapter == null) {
            return list;
        }
        try {
            Set<BluetoothDevice> set = adapter.getBondedDevices();
            if (set != null) {
                list.addAll(set);
            }
        } catch (Throwable ignored) {
        }
        try {
            Collections.sort(list, new Comparator<BluetoothDevice>() {
                @Override
                public int compare(BluetoothDevice a, BluetoothDevice b) {
                    int r = rank(a) - rank(b);
                    return r != 0 ? r : label(a).compareTo(label(b));
                }
            });
        } catch (Throwable ignored) {
        }
        return list;
    }

    /**
     * 只在"唯一明显可疑"的时候自动连：正好有一台设备报的类别是手机/未分类。
     * 盒子固件（YYF 这类）经常把 CoD 写成手机，所以手机图标本身就是线索。
     */
    private String autoPick() {
        List<BluetoothDevice> list = bonded();
        String only = null;
        int hits = 0;
        for (BluetoothDevice d : list) {
            if (rank(d) == 0) {
                hits++;
                only = safeAddress(d);
            }
        }
        return hits == 1 ? only : null;
    }

    public void connect(String address) {
        BluetoothDevice d = remote(address);
        if (d == null) {
            setState(ST_ERROR, "地址无效");
            return;
        }
        connectAttempts = 0;
        setState(ST_CONNECTING, null);
        connectTo(d);
    }

    private BluetoothDevice remote(String address) {
        if (adapter == null || address == null || address.isEmpty()) {
            return null;
        }
        try {
            return adapter.getRemoteDevice(address);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 主设备类别：0x0200=手机 0x1F00=未分类 0x0100=电脑 0x0400=音视频 0x0500=外设 0x0700=穿戴 */
    private static int majorClass(BluetoothDevice d) {
        try {
            BluetoothClass cls = d.getBluetoothClass();
            return cls == null ? 0x1F00 : cls.getMajorDeviceClass();
        } catch (Throwable t) {
            return 0x1F00;
        }
    }

    private static int rank(BluetoothDevice d) {
        int major = majorClass(d);
        if (major == 0x0200 || major == 0x1F00) {
            return 0;
        }
        if (major == 0x0100) {
            return 1;
        }
        if (major == 0x0700) {
            return 2;
        }
        if (major == 0x0400) {
            return 3;
        }
        return 4;
    }

    /** 选择列表里的一行：名字 + 地址 + 类别 */
    public static String label(BluetoothDevice d) {
        String name;
        try {
            name = d.getName();
        } catch (Throwable t) {
            name = null;
        }
        if (name == null || name.isEmpty()) {
            name = "未命名设备";
        }
        String mac = safeAddress(d);
        String kind;
        switch (majorClass(d)) {
            case 0x0200:
                kind = "类别：手机";
                break;
            case 0x0100:
                kind = "类别：电脑";
                break;
            case 0x0400:
                kind = "类别：音视频";
                break;
            case 0x0500:
                kind = "类别：外设";
                break;
            case 0x0700:
                kind = "类别：穿戴";
                break;
            default:
                kind = "类别：未分类";
                break;
        }
        String bond = "";
        try {
            bond = d.getBondState() == BluetoothDevice.BOND_BONDED ? " · 已配对" : " · 未配对";
        } catch (Throwable ignored) {
        }
        return name + "\n" + mac + " · " + kind + bond;
    }

    public boolean isRegistered() {
        return registered;
    }

    private void report(int btn, int dx, int dy, int wheel) {
        if (hid == null || device == null || state != ST_READY) {
            return;
        }
        byte[] data = {(byte) btn, (byte) clamp(dx), (byte) clamp(dy), (byte) clamp(wheel)};
        try {
            hid.sendReport(device, 0, data);
        } catch (Throwable ignored) {
        }
    }

    private static int clamp(int v) {
        if (v > 127) {
            return 127;
        }
        if (v < -127) {
            return -127;
        }
        return v;
    }

    private BluetoothDevice savedDevice() {
        String mac = prefs.getString("bt_mac", "");
        if (mac.isEmpty() || adapter == null) {
            return null;
        }
        try {
            BluetoothDevice d = adapter.getRemoteDevice(mac);
            if (d.getBondState() == BluetoothDevice.BOND_BONDED) {
                return d;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void saveMac(String mac) {
        if (mac != null && !mac.isEmpty()) {
            prefs.edit().putString("bt_mac", mac).apply();
        }
    }

    private static String safeAddress(BluetoothDevice d) {
        try {
            return d.getAddress();
        } catch (Throwable t) {
            return "";
        }
    }

    public static String addressOf(BluetoothDevice d) {
        return d == null ? "" : safeAddress(d);
    }

    private void setState(int value, String message) {
        state = value;
        detail = message;
        notifyState();
    }

    private void notifyState() {
        if (listener != null) {
            listener.onState(state, detail);
        }
    }
}
