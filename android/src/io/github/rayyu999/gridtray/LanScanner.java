package io.github.rayyu999.gridtray;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Discovers SMB hosts on local /24 IPv4 subnets (TCP 445) and best-effort lists their shares.
 * No Android imports so it can be exercised on a desktop JVM (dev/LanScannerTest.java).
 */
final class LanScanner {
    static final int SMB_PORT = 445;
    private static final int CONNECT_TIMEOUT_MS = 300;
    private static final int THREADS = 48;
    private static final long SCAN_BUDGET_MS = 15_000;

    static final class Device {
        final String host;
        final String name;
        final List<SmbClient.Share> shares;

        Device(String host, String name, List<SmbClient.Share> shares) {
            this.host = host;
            this.name = name == null ? "" : name;
            this.shares = shares;
        }
    }

    private LanScanner() { }

    static List<Device> scan(String username, String password) throws IOException {
        List<String> subnets = localSubnets();
        if (subnets.isEmpty()) throw new IOException("没有检测到局域网连接，请先连接 Wi-Fi");
        Set<String> hosts = new LinkedHashSet<>();
        for (String subnet : subnets) {
            for (int i = 1; i <= 254; i++) hosts.add(subnet + "." + i);
        }
        return scan(new ArrayList<>(hosts), SMB_PORT, username, password, CONNECT_TIMEOUT_MS, SCAN_BUDGET_MS);
    }

    static List<Device> scan(List<String> hosts, int port, String username, String password, int connectTimeoutMs, long budgetMs) throws IOException {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        ExecutorCompletionService<Device> done = new ExecutorCompletionService<>(pool);
        try {
            for (String host : hosts) done.submit(() -> probe(host, port, username, password, connectTimeoutMs));
            List<Device> devices = new ArrayList<>();
            long deadline = System.currentTimeMillis() + budgetMs;
            for (int i = 0; i < hosts.size(); i++) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                Future<Device> f = done.poll(left, TimeUnit.MILLISECONDS);
                if (f == null) break;
                try {
                    Device d = f.get();
                    if (d != null) devices.add(d);
                } catch (Exception ignored) { }
            }
            devices.sort(Comparator.comparingLong(d -> hostOrder(d.host)));
            return devices;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("扫描已取消");
        } finally {
            pool.shutdownNow();
        }
    }

    static Device probe(String host, int port, String username, String password, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
        } catch (IOException e) {
            return null;
        }
        String name = "";
        List<SmbClient.Share> shares = new ArrayList<>();
        try {
            SmbClient.ShareListing listing = SmbClient.listShares(host, port, username, password);
            name = listing.serverName;
            for (SmbClient.Share sh : listing.shares) {
                if ((sh.type & 0xFFFF) == 0 && !"IPC$".equalsIgnoreCase(sh.name)) shares.add(sh);
            }
        } catch (IOException e) {
            name = SmbClient.probeServerName(host, port, Math.max(timeoutMs, 1500));
        }
        return new Device(host, name, shares);
    }

    // Private IPv4 /24 prefixes of active non-virtual interfaces (wlan/eth; skip VPN, cellular, loopback).
    static List<String> localSubnets() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String n = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.ROOT);
                if (n.startsWith("lo") || n.startsWith("tun") || n.startsWith("ppp") || n.startsWith("rmnet")
                    || n.startsWith("ccmni") || n.startsWith("dummy") || n.startsWith("p2p") || n.startsWith("v4-")) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress() || !a.isSiteLocalAddress()) continue;
                    byte[] b = a.getAddress();
                    String subnet = (b[0] & 0xff) + "." + (b[1] & 0xff) + "." + (b[2] & 0xff);
                    if (!out.contains(subnet)) out.add(subnet);
                }
            }
        } catch (Exception ignored) { }
        if (out.size() > 4) return new ArrayList<>(out.subList(0, 4));
        return out;
    }

    private static long hostOrder(String host) {
        String[] p = host.split("\\.");
        if (p.length != 4) return 0;
        try {
            return (Long.parseLong(p[0]) << 24) | (Long.parseLong(p[1]) << 16) | (Long.parseLong(p[2]) << 8) | Long.parseLong(p[3]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
