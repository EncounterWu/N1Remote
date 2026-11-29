package com.n1remote;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 扫描手机所在 /24 网段，找出所有在 8080 端口上讲 HTTP 的设备。 */
class Discovery {

    interface Listener {
        void onFound(String ip);

        void onFinish(List<String> ips);
    }

    private static final int PORT = 8080;
    private static final int THREADS = 48;
    private static final int CONNECT_TIMEOUT_MS = 350;

    private final List<String> found = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean cancelled;
    private ExecutorService pool;
    private ExecutorService monitor;

    static String localPrefix() {
        String fallback = null;
        try {
            Enumeration<NetworkInterface> nics = NetworkInterface.getNetworkInterfaces();
            while (nics != null && nics.hasMoreElements()) {
                NetworkInterface nic = nics.nextElement();
                if (!nic.isUp() || nic.isLoopback()) {
                    continue;
                }
                Enumeration<InetAddress> addrs = nic.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) {
                        continue;
                    }
                    if (!addr.isSiteLocalAddress()) {
                        continue;
                    }
                    String ip = addr.getHostAddress();
                    int idx = ip.lastIndexOf('.');
                    if (idx <= 0) {
                        continue;
                    }
                    String prefix = ip.substring(0, idx + 1);
                    String name = nic.getName() == null ? "" : nic.getName().toLowerCase();
                    if (name.contains("wlan") || name.startsWith("ap") || name.contains("wifi")) {
                        return prefix;
                    }
                    if (fallback == null) {
                        fallback = prefix;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    void start(final Listener listener) {
        final String prefix = localPrefix();
        if (prefix == null) {
            listener.onFinish(new ArrayList<>());
            return;
        }
        cancelled = false;
        found.clear();
        pool = Executors.newFixedThreadPool(THREADS);
        final CountDownLatch latch = new CountDownLatch(254);
        for (int i = 1; i <= 254; i++) {
            final String ip = prefix + i;
            pool.execute(() -> {
                try {
                    if (!cancelled && probe(ip)) {
                        found.add(ip);
                        listener.onFound(ip);
                    }
                } finally {
                    latch.countDown();
                }
            });
        }
        monitor = Executors.newSingleThreadExecutor();
        monitor.execute(() -> {
            try {
                latch.await(15, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            shutdown();
            List<String> result = new ArrayList<>(found);
            Collections.sort(result, new Comparator<String>() {
                @Override
                public int compare(String a, String b) {
                    return lastOctet(a) - lastOctet(b);
                }
            });
            listener.onFinish(result);
        });
    }

    void cancel() {
        cancelled = true;
        shutdown();
    }

    private void shutdown() {
        if (pool != null) {
            pool.shutdownNow();
        }
        if (monitor != null) {
            monitor.shutdownNow();
        }
    }

    private static int lastOctet(String ip) {
        try {
            return Integer.parseInt(ip.substring(ip.lastIndexOf('.') + 1));
        } catch (Exception e) {
            return 0;
        }
    }

    /** 先连 TCP，再发一个最小 HTTP 请求，确认对面确实是 HTTP 服务。 */
    private static boolean probe(String ip) {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(ip, PORT), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(400);
            socket.getOutputStream().write(
                    ("GET / HTTP/1.0\r\nHost: " + ip + "\r\nConnection: close\r\n\r\n")
                            .getBytes("UTF-8"));
            socket.getOutputStream().flush();
            int first = socket.getInputStream().read();
            return first != -1;
        } catch (Exception e) {
            return false;
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }
}
