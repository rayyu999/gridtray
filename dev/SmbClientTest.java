package io.github.rayyu999.gridtray;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * Desktop self-check for SmbCrypto and SmbClient.
 * Unit checks always run; pass "smb://host:port/share username password" to also run the live integration flow.
 */
public final class SmbClientTest {
    private static int checks;
    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static byte[] unhex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    public static void main(String[] args) throws Exception {
        unit();
        if (args.length >= 3) integration(args[0], args[1], args[2]);
        System.out.println("OK " + checks + " checks");
    }

    static void unit() throws Exception {
        // MD4 / NT hash
        check(hex(SmbCrypto.md4(new byte[0])).equals("31d6cfe0d16ae931b73c59d7e0c089c0"), "md4 empty");
        check(hex(SmbCrypto.md4("a".getBytes(StandardCharsets.US_ASCII))).equals("bde52cb31de33e46245e05fbdbd6fb24"), "md4 a");
        check(hex(SmbCrypto.md4("abc".getBytes(StandardCharsets.US_ASCII))).equals("a448017aaf21d8525fc10ae87aa6729d"), "md4 abc");
        check(hex(SmbCrypto.md4("message digest".getBytes(StandardCharsets.US_ASCII))).equals("d9130a8164549fe818874806e1c7014b"), "md4 message digest");
        check(hex(SmbCrypto.md4("Password".getBytes(StandardCharsets.UTF_16LE))).equals("a4f49c406510bdcab6824ee7c30fd852"), "NT hash of Password");
        check(hex(SmbCrypto.md4("password".getBytes(StandardCharsets.UTF_16LE))).equals("8846f7eaee8fb117ad06bdd830b7586c"), "NT hash of password");
        byte[] rfcKey = new byte[20];
        Arrays.fill(rfcKey, (byte) 0x0b);
        check(hex(SmbCrypto.hmacSha256(rfcKey, "Hi There".getBytes(StandardCharsets.US_ASCII), 0, 8))
            .equals("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7"), "hmac-sha256 rfc4231");

        // NTLMv2 vector generated with impacket's ntlm helpers (see dev notes in CONTEXT)
        SmbCrypto.Challenge ch = new SmbCrypto.Challenge();
        ch.serverChallenge = unhex("0123456789abcdef");
        ch.targetInfo = new byte[0];
        ch.flags = SmbCrypto.NTLM_FLAGS;
        ch.timestamp = 133000000000000000L;
        SmbCrypto.Auth auth = SmbCrypto.ntlmType3("Domain\\User", "Password", ch, unhex("ffffff0011223344"));
        byte[] t3 = auth.type3;
        check(hex(Arrays.copyOfRange(t3, 12, 20)).equals("1800180040000000"), "type3 lm field");
        int lmOff = SmbCrypto.getInt(t3, 16);
        int ntOff = SmbCrypto.getInt(t3, 24);
        int ntLen = SmbCrypto.getShort(t3, 20);
        check(hex(Arrays.copyOfRange(t3, lmOff, lmOff + 24)).equals("683b04f879b28ebe848df8e4f9f2dc4cffffff0011223344"), "LMv2 response");
        String nt = hex(Arrays.copyOfRange(t3, ntOff, ntOff + ntLen));
        check(nt.equals("8e19f5d6abea2780a1c2facab12bae5001010000000000000080209bcb82d801ffffff00112233440000000000000000"), "NTLMv2 response");
        check(hex(auth.sessionKey).equals("f640bb13ecfd93895830411b92c5bd73"), "session base key");
        int domOff = SmbCrypto.getInt(t3, 32), domLen = SmbCrypto.getShort(t3, 28);
        int userOff = SmbCrypto.getInt(t3, 40), userLen = SmbCrypto.getShort(t3, 36);
        check(new String(t3, domOff, domLen, StandardCharsets.UTF_16LE).equals("Domain"), "domain field");
        check(new String(t3, userOff, userLen, StandardCharsets.UTF_16LE).equals("User"), "user field");
        check((SmbCrypto.getInt(t3, 60) & SmbCrypto.NEGOTIATE_SIGN) != 0, "type3 keeps sign flag");

        // Type 2 parsing with AV timestamp
        byte[] av = new byte[24];
        av[0] = 7; av[1] = 0; av[2] = 8; av[3] = 0;
        for (int i = 0; i < 8; i++) av[4 + i] = (byte) (133000000000000000L >>> (8 * i));
        byte[] t2 = new byte[56 + av.length];
        System.arraycopy("NTLMSSP\0".getBytes(StandardCharsets.US_ASCII), 0, t2, 0, 8);
        t2[8] = 2;
        t2[20] = (byte) 0x15; t2[21] = (byte) 0x82; t2[22] = (byte) 0x88; t2[23] = (byte) 0xA0;
        System.arraycopy(unhex("0123456789abcdef"), 0, t2, 24, 8);
        t2[40] = (byte) av.length; t2[44] = 56;
        System.arraycopy(av, 0, t2, 56, av.length);
        SmbCrypto.Challenge parsed = SmbCrypto.parseType2(t2);
        check(hex(parsed.serverChallenge).equals("0123456789abcdef"), "type2 challenge");
        check(parsed.timestamp == 133000000000000000L, "type2 timestamp");
        check(parsed.targetInfo.length == av.length, "type2 target info");
        check(parsed.serverName.isEmpty(), "type2 no server name");

        // Type 2 server name from AV pairs (NbComputerName preferred over DNS name)
        byte[] dnsRaw = "nas.example.lan".getBytes(StandardCharsets.UTF_16LE);
        byte[] nbRaw = "NAS".getBytes(StandardCharsets.UTF_16LE);
        byte[] nav = new byte[4 + dnsRaw.length + 4 + nbRaw.length + 4];
        int np = 0;
        nav[np] = 3; nav[np + 2] = (byte) dnsRaw.length; np += 4;
        System.arraycopy(dnsRaw, 0, nav, np, dnsRaw.length); np += dnsRaw.length;
        nav[np] = 1; nav[np + 2] = (byte) nbRaw.length; np += 4;
        System.arraycopy(nbRaw, 0, nav, np, nbRaw.length); np += nbRaw.length;
        byte[] t2n = Arrays.copyOf(t2, 56 + nav.length);
        System.arraycopy(nav, 0, t2n, 56, nav.length);
        t2n[40] = (byte) nav.length; t2n[44] = 56;
        check("NAS".equals(SmbCrypto.parseType2(t2n).serverName), "type2 nb computer name");
        // DNS-only variant (id 3 + EOL)
        byte[] dav = new byte[4 + dnsRaw.length + 4];
        System.arraycopy(nav, 0, dav, 0, 4 + dnsRaw.length);
        byte[] t2d = Arrays.copyOf(t2, 56 + dav.length);
        System.arraycopy(dav, 0, t2d, 56, dav.length);
        t2d[40] = (byte) dav.length; t2d[44] = 56;
        check("nas.example.lan".equals(SmbCrypto.parseType2(t2d).serverName), "type2 dns computer name");

        // SPNEGO / extractNtlm
        byte[] wrapped = SmbCrypto.spnegoResp(t2);
        check(SmbCrypto.extractNtlm(wrapped).length == t2.length && Arrays.equals(SmbCrypto.extractNtlm(wrapped), t2), "spnegoResp + extract");
        check(Arrays.equals(SmbCrypto.extractNtlm(t2), t2), "raw ntlm extract");
        byte[] init = SmbCrypto.spnegoInit(SmbCrypto.ntlmType1());
        check(SmbCrypto.extractNtlm(init).length == 32 && SmbCrypto.getInt(SmbCrypto.extractNtlm(init), 8) == 1, "spnegoInit type1");
        check(init[0] == 0x60 && SmbCrypto.spnegoInit()[0] == 0x60 && wrapped[0] == (byte) 0xA1, "spnego tags");

        // FILETIME
        check(SmbCrypto.filetimeToMillis(133000000000000000L) == 1655526400000L, "filetime to millis");
        check(SmbCrypto.filetimeToMillis(0) == 0, "filetime zero");

        // SMB URL parsing
        SmbClient.Target t = SmbClient.parseUrl("smb://192.168.1.10/share");
        check(t.canonical.equals("smb://192.168.1.10/share"), "smb url canonical");
        check(t.host.equals("192.168.1.10") && t.port == 445 && t.share.equals("share") && t.basePath.isEmpty(), "smb url parts");
        check(SmbClient.defaultLabel(t.canonical).equals("share"), "smb default label");
        check(SmbClient.normalizeUrl("\\\\NAS\\media\\影片").equals("smb://NAS/media/影片"), "UNC backslash input");
        check(SmbClient.parseUrl("\\\\NAS\\media\\影片").basePath.equals("影片"), "UNC base path");
        check(SmbClient.normalizeUrl("//nas/My Share").equals("smb://nas/My Share"), "share with space");
        check(SmbClient.normalizeUrl("192.168.1.10:1445/test/dir/").equals("smb://192.168.1.10:1445/test/dir"), "port + trailing slash");
        check(SmbClient.normalizeUrl("smb://host:445/share").equals("smb://host/share"), "default port stripped");
        check(SmbClient.normalizeUrl("smb://[fe80::1]:1445/share").equals("smb://[fe80::1]:1445/share"), "ipv6");
        String[] bad = {"", "smb://host", "http://host/share", "smb://host:0/share", "smb://host:70000/share", "smb:///share"};
        for (String b : bad) {
            boolean threw = false;
            try { SmbClient.parseUrl(b); } catch (IOException e) { threw = true; }
            check(threw, "reject bad smb url: " + b);
        }

        // srvsvc NetrShareEnum request stub vs impacket-generated capture (referents normalized to 1)
        byte[] stub = SmbClient.shareEnumStub("HOST");
        check(stub.length == 60, "share enum stub length");
        String ref = "3456000004000000000000000400000048004f005300540001000000010000005896000000000000ba31000000000000ffffffffbeef000000000000";
        byte[] refBytes = unhex(ref);
        for (int off : new int[]{0, 32, 40, 52}) { refBytes[off] = 1; refBytes[off + 1] = 0; refBytes[off + 2] = 0; refBytes[off + 3] = 0; }
        check(hex(stub).equals(hex(refBytes)), "share enum stub layout");
        check(SmbClient.shareEnumStub("").length == 52, "empty server name stub length");

        // bind_ack acceptance from impacket capture, plus rejection cases
        byte[] ack = unhex("05000c03100000004400000001000000b810b810341200000d005c504950455c73727673766300410100000000000000045d888aeb1cc9119fe808002b10486002000000");
        SmbClient.checkBindAck(ack);
        byte[] reject = ack.clone(); reject[44] = 1;
        boolean rejected = false;
        try { SmbClient.checkBindAck(reject); } catch (IOException e) { rejected = true; }
        check(rejected, "bind_ack rejects context result");
        byte[] nak = ack.clone(); nak[2] = 13;
        rejected = false;
        try { SmbClient.checkBindAck(nak); } catch (IOException e) { rejected = e.getMessage().contains("拒绝"); }
        check(rejected, "bind_nak rejected");

        // NetrShareEnumResponse parsing from impacket capture (4 shares, with remarks)
        String resp = "010000000100000066c100000400000060f5000004000000c86e0000000000009fa4000015ad000000000000559e0000b292000000000000586d0000d360000000000000a918000005000000000000000500000049005000430024000000abab0100000000000000010000000000abab04000000000000000400000045004d00550000000a000000000000000a00000045006d007500200073006800610072006500000004000000000000000400000050005500420000000d000000000000000d0000005000750062006c00690063002000660069006c00650073000000abab060000000000000006000000500052004900560024000000070000000000000007000000680069006400640065006e000000bfbf04000000413200000000000000000000";
        List<SmbClient.Share> shares = SmbClient.parseShares(unhex(resp));
        check(shares.size() == 4, "share enum parsed count");
        check(shares.get(0).name.equals("IPC$") && shares.get(1).name.equals("EMU") && shares.get(2).name.equals("PUB") && shares.get(3).name.equals("PRIV$"), "share enum names");
        check(shares.get(1).remark.equals("Emu share") && shares.get(2).remark.equals("Public files") && shares.get(3).remark.equals("hidden"), "share enum remarks");
        check(shares.get(0).type == 0 && shares.get(1).type == 0, "share enum types");
        boolean truncated = false;
        try { SmbClient.parseShares(Arrays.copyOf(unhex(resp), 60)); } catch (IOException e) { truncated = true; }
        check(truncated, "share enum truncated rejected");
    }

    private static RemoteEntry find(List<RemoteEntry> list, String name) {
        for (RemoteEntry e : list) if (e.name.equals(name)) return e;
        return null;
    }

    private static List<RemoteEntry> list(String url, String u, String p, String path) throws IOException {
        try (SmbClient c = SmbClient.connect(url, u, p)) { return c.listDir(path); }
    }

    private static byte[] readAll(SmbClient.Stream s) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = s.body.read(buf)) != -1; ) out.write(buf, 0, n);
        return out.toByteArray();
    }

    static void integration(String url, String user, String pass) throws Exception {
        byte[] data = new byte[200_000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 31 + 7);
        File tmp = File.createTempFile("gt-smb-", ".bin");
        Files.write(tmp.toPath(), data);
        byte[] small = "gridtray smb overwrite test\n".getBytes(StandardCharsets.UTF_8);
        File tmpSmall = File.createTempFile("gt-smb-small-", ".bin");
        Files.write(tmpSmall.toPath(), small);
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;

        List<RemoteEntry> before = list(base, user, pass, "");
        check(find(before, "gt-dir") == null, "clean start");

        // writes on one connection
        try (SmbClient c = SmbClient.connect(base, user, pass)) {
            c.mkdir("gt-dir");
            c.mkdir("gt-dir/sub");
            boolean dup = false;
            try { c.mkdir("gt-dir"); } catch (IOException e) { dup = e.getMessage().contains("同名"); }
            check(dup, "mkdir collision");
            c.upload("gt-dir/hello.bin", tmp, (done, total) -> { });
            c.upload("gt-dir/sub/empty.bin", emptyFile(), null);
            try { c.upload("gt-dir/中文 空格.txt", tmpSmall, null); } catch (IOException e) { throw e; }

            List<RemoteEntry> dir = c.listDir("gt-dir");
            RemoteEntry h = find(dir, "hello.bin");
            check(h != null && !h.folder && h.size == data.length, "upload listed with size");
            RemoteEntry sub = find(dir, "sub");
            check(sub != null && sub.folder, "subdir listed");
            RemoteEntry zh = find(dir, "中文 空格.txt");
            check(zh != null && zh.size == small.length, "utf8 + space name listed");
            check(find(c.listDir("gt-dir/sub"), "empty.bin").size == 0, "zero-byte file");

            // copy / move / recursive
            c.copy("gt-dir/hello.bin", "gt-dir/copy.bin");
            boolean collision = false;
            try { c.copy("gt-dir/hello.bin", "gt-dir/copy.bin"); } catch (IOException e) { collision = e.getMessage().contains("未覆盖"); }
            check(collision, "copy refuses overwrite");
            check(find(c.listDir("gt-dir"), "copy.bin").size == data.length, "copy size");

            c.copy("gt-dir", "gt-copy");
            check(find(c.listDir("gt-copy"), "hello.bin") != null, "recursive dir copy file");
            check(find(c.listDir("gt-copy"), "sub") != null && find(c.listDir("gt-copy/sub"), "empty.bin") != null, "recursive dir copy nested");

            c.move("gt-dir/copy.bin", "gt-dir/sub/moved.bin");
            check(find(c.listDir("gt-dir"), "copy.bin") == null, "move removes source");
            check(find(c.listDir("gt-dir/sub"), "moved.bin").size == data.length, "move creates target");
            boolean moveCollision = false;
            try { c.move("gt-dir/hello.bin", "gt-dir/sub/moved.bin"); } catch (IOException e) { moveCollision = e.getMessage().contains("未覆盖"); }
            check(moveCollision, "move refuses overwrite");
            c.move("gt-copy", "gt-copy2");
            check(find(c.listDir(""), "gt-copy") == null && find(c.listDir(""), "gt-copy2") != null, "rename folder");

            c.upload("gt-dir/中文 空格.txt", tmp, null); // overwrite/truncate
            check(find(c.listDir("gt-dir"), "中文 空格.txt").size == data.length, "upload overwrite size");
        }

        // streaming reads on fresh connections (a stream owns its connection)
        try (SmbClient c = SmbClient.connect(base, user, pass);
             SmbClient.Stream s = c.open("gt-dir/hello.bin", null)) {
            check(s.status == 200 && "200000".equals(s.headers.get("content-length")), "open full headers");
            check(Arrays.equals(readAll(s), data), "open full bytes");
        }
        try (SmbClient c = SmbClient.connect(base, user, pass);
             SmbClient.Stream s = c.open("gt-dir/hello.bin", "bytes=100-199")) {
            check(s.status == 206 && "bytes 100-199/200000".equals(s.headers.get("content-range")), "range headers");
            check("100".equals(s.headers.get("content-length")), "range length");
            check(Arrays.equals(readAll(s), Arrays.copyOfRange(data, 100, 200)), "range bytes");
        }
        try (SmbClient c = SmbClient.connect(base, user, pass);
             SmbClient.Stream s = c.open("gt-dir/hello.bin", "bytes=199950-")) {
            check(s.status == 206 && Arrays.equals(readAll(s), Arrays.copyOfRange(data, 199950, data.length)), "range open-ended");
        }
        try (SmbClient c = SmbClient.connect(base, user, pass);
             SmbClient.Stream s = c.open("gt-dir/hello.bin", "bytes=-50")) {
            check(s.status == 206 && Arrays.equals(readAll(s), Arrays.copyOfRange(data, data.length - 50, data.length)), "range suffix");
        }
        try (SmbClient c = SmbClient.connect(base, user, pass);
             SmbClient.Stream s = c.open("gt-dir/hello.bin", "bytes=999999-")) {
            check(s.status == 416 && "bytes */200000".equals(s.headers.get("content-range")), "range unsatisfiable");
        }
        try (SmbClient c = SmbClient.connect(base, user, pass);
             SmbClient.Stream s = c.open("gt-dir/sub/empty.bin", null)) {
            check(s.status == 200 && "0".equals(s.headers.get("content-length")) && readAll(s).length == 0, "open empty file");
        }
        try (SmbClient c = SmbClient.connect(base, user, pass)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            c.download("gt-dir/hello.bin", out, null);
            check(Arrays.equals(out.toByteArray(), data), "download bytes");
        }
        try (SmbClient c = SmbClient.connect(base, user, pass)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            c.download("gt-dir/sub/empty.bin", out, null);
            check(out.size() == 0, "download empty");
        }

        // basePath URL
        List<RemoteEntry> subView = list(base + "/gt-dir", user, pass, "");
        check(find(subView, "hello.bin") != null && find(subView, "sub") != null, "base path listing");
        try (SmbClient c = SmbClient.connect(base + "/gt-dir", user, pass);
             SmbClient.Stream s = c.open("hello.bin", null)) {
            check(s.status == 200 && Arrays.equals(readAll(s), data), "base path open");
        }

        // errors
        try (SmbClient c = SmbClient.connect(base, user, pass);
             SmbClient.Stream s = c.open("gt-dir", null)) {
            check(false, "open dir should fail");
        } catch (IOException e) {
            check(e.getMessage().contains("无法读取文件夹"), "open dir error: " + e.getMessage());
        }
        boolean listFile = false;
        try (SmbClient c = SmbClient.connect(base, user, pass)) { c.listDir("gt-dir/hello.bin"); }
        catch (IOException e) { listFile = e.getMessage().contains("不是文件夹"); }
        check(listFile, "list file error");

        // recursive delete
        try (SmbClient c = SmbClient.connect(base, user, pass)) {
            c.delete("gt-dir");
            c.delete("gt-copy2");
            check(c.listDir("").size() == before.size(), "root back to initial");
            check(find(c.listDir(""), "gt-dir") == null && find(c.listDir(""), "gt-copy2") == null, "deleted entries gone");
        }

        tmp.delete();
        tmpSmall.delete();
    }

    private static File emptyFile() throws IOException {
        File f = File.createTempFile("gt-smb-empty-", ".bin");
        f.deleteOnExit();
        return f;
    }
}
