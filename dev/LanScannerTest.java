package io.github.rayyu999.gridtray;

import java.util.ArrayList;
import java.util.List;

/**
 * Desktop self-check for LanScanner.
 * With args "host port user pass" (e.g. the impacket dev server on 4450) also probes a live SMB host.
 */
public final class LanScannerTest {
    private static int checks;
    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }

    public static void main(String[] args) throws Exception {
        List<String> subnets = LanScanner.localSubnets();
        for (String s : subnets) {
            String[] p = s.split("\\.");
            check(p.length == 3 && p[0].matches("\\d+") && Integer.parseInt(p[0]) <= 255, "subnet format " + s);
        }
        check(LanScanner.probe("127.0.0.1", 1, "", "", 200) == null, "closed port returns null");
        try (java.net.ServerSocket ss = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))) {
            Thread t = new Thread(() -> {
                try { while (true) ss.accept().close(); } catch (Exception ignored) { }
            });
            t.setDaemon(true);
            t.start();
            LanScanner.Device bare = LanScanner.probe("127.0.0.1", ss.getLocalPort(), "", "", 300);
            check(bare != null && bare.host.equals("127.0.0.1") && bare.name.isEmpty() && bare.shares.isEmpty(), "non-SMB open port returns bare device");
        }
        if (args.length >= 4) {
            String host = args[0];
            int port = Integer.parseInt(args[1]);
            String user = args[2], pass = args[3];
            List<String> hosts = new ArrayList<>();
            hosts.add(host);
            hosts.add("192.0.2.1"); // TEST-NET, expected to time out or fail
            List<LanScanner.Device> found = LanScanner.scan(hosts, port, user, pass, 500, 8000);
            check(found.size() == 1 && found.get(0).host.equals(host), "scan finds live host only");
            List<String> names = new ArrayList<>();
            for (SmbClient.Share sh : found.get(0).shares) names.add(sh.name.toUpperCase());
            check(names.contains("EMU") && names.contains("PUB"), "shares listed: " + names);
            boolean ipc = false;
            for (String n : names) if (n.equals("IPC$")) ipc = true;
            check(!ipc, "IPC$ filtered");
            check(!found.get(0).name.isEmpty(), "device name parsed from NTLM target info");
            check(LanScanner.scan(new ArrayList<String>() {{ add(host); }}, port, user, pass, 300, 4000).size() == 1, "anonymous scan finds host");
            check(LanScanner.scan(new ArrayList<String>() {{ add("127.0.0.1"); }}, port + 1, user, pass, 200, 1000).isEmpty(), "closed port scan empty");
        }
        System.out.println("OK " + checks + " checks");
    }
}
