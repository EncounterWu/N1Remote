package com.n1remote;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * 极简 N1 遥控客户端。
 * 盒子（YYF 固件）在 8080 端口暴露两个接口：
 * POST /v1/keyevent  {"keycode":19,"longclick":false}
 * POST /v1/action    {"action":"setting"}
 */
class N1Client {

    interface Callback {
        void onResult(boolean ok);
    }

    /** 单次请求超时（毫秒）。盒子在局域网内，正常响应在 20ms 内。 */
    private static final int TIMEOUT_MS = 900;
    /** 最多允许 4 个请求排队，超出的直接丢弃，避免长按时把请求堆爆。 */
    private static final int MAX_PENDING = 4;

    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Semaphore slots = new Semaphore(MAX_PENDING);

    private volatile String host = "";

    void setIp(String ip) {
        host = buildHost(ip);
    }

    static String buildHost(String ip) {
        if (ip == null) {
            return "";
        }
        ip = ip.trim();
        if (ip.isEmpty()) {
            return "";
        }
        if (ip.startsWith("http://") || ip.startsWith("https://")) {
            return ip.endsWith("/") ? ip + "v1/" : ip + "/v1/";
        }
        return "http://" + ip + ":8080/v1/";
    }

    void sendKey(int keycode, Callback callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("keycode", keycode);
            body.put("longclick", false);
            post("keyevent", body.toString(), callback);
        } catch (JSONException e) {
            if (callback != null) {
                callback.onResult(false);
            }
        }
    }

    void sendAction(String action, Callback callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("action", action);
            post("action", body.toString(), callback);
        } catch (JSONException e) {
            if (callback != null) {
                callback.onResult(false);
            }
        }
    }

    /** 只探活，不发任何按键指令（对盒子无副作用）。 */
    void ping(final Callback callback) {
        final String base = host;
        if (base.isEmpty()) {
            if (callback != null) {
                callback.onResult(false);
            }
            return;
        }
        if (!slots.tryAcquire()) {
            return;
        }
        pool.execute(() -> {
            boolean ok = false;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(base).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(TIMEOUT_MS);
                conn.setReadTimeout(TIMEOUT_MS);
                conn.setRequestProperty("Connection", "close");
                ok = conn.getResponseCode() > 0;
            } catch (Exception ignored) {
                ok = false;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
                slots.release();
            }
            final boolean result = ok;
            if (callback != null) {
                main.post(() -> callback.onResult(result));
            }
        });
    }

    private void post(final String path, final String body, final Callback callback) {
        final String base = host;
        if (base.isEmpty()) {
            if (callback != null) {
                callback.onResult(false);
            }
            return;
        }
        if (!slots.tryAcquire()) {
            // 队列已满：这一发丢掉，比让用户等待积压的旧指令更好
            return;
        }
        pool.execute(() -> {
            boolean ok = false;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(base + path).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(TIMEOUT_MS);
                conn.setReadTimeout(TIMEOUT_MS);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Connection", "close");
                byte[] payload = body.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream out = conn.getOutputStream();
                out.write(payload);
                out.flush();
                out.close();
                int code = conn.getResponseCode();
                ok = code >= 200 && code < 400;
                drain(conn);
            } catch (Exception ignored) {
                ok = false;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
                slots.release();
            }
            final boolean result = ok;
            if (callback != null) {
                main.post(() -> callback.onResult(result));
            }
        });
    }

    private static void drain(HttpURLConnection conn) {
        try {
            InputStream in = conn.getInputStream();
            if (in != null) {
                byte[] buf = new byte[512];
                while (in.read(buf) != -1) {
                    // 丢掉响应体
                }
                in.close();
            }
        } catch (Exception ignored) {
        }
    }
}
