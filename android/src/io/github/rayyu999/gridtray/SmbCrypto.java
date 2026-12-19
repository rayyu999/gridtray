package io.github.rayyu999.gridtray;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;

/**
 * Dependency-free MD4 / HMAC / NTLMv2 / SPNEGO helpers for SmbClient.
 * No Android imports so it can be exercised on a desktop JVM (dev/SmbClientTest.java).
 */
final class SmbCrypto {
    private SmbCrypto() { }

    static final int NEGOTIATE_UNICODE = 0x00000001;
    static final int REQUEST_TARGET = 0x00000004;
    static final int NEGOTIATE_SIGN = 0x00000010;
    static final int NEGOTIATE_NTLM = 0x00000200;
    static final int NEGOTIATE_ALWAYS_SIGN = 0x00008000;
    static final int NEGOTIATE_EXTENDED_SESSIONSECURITY = 0x00080000;
    static final int NEGOTIATE_TARGET_INFO = 0x00800000;
    static final int NEGOTIATE_128 = 0x20000000;
    static final int NEGOTIATE_56 = 0x80000000;
    static final int NEGOTIATE_VERSION = 0x02000000;

    // No KEY_EXCH: the SMB session key is then the NTLMv2 SessionBaseKey (needed to sign/verify SMB 2.x).
    static final int NTLM_FLAGS = NEGOTIATE_UNICODE | REQUEST_TARGET | NEGOTIATE_SIGN | NEGOTIATE_NTLM
        | NEGOTIATE_ALWAYS_SIGN | NEGOTIATE_EXTENDED_SESSIONSECURITY | NEGOTIATE_TARGET_INFO
        | NEGOTIATE_128 | NEGOTIATE_56;

    private static final byte[] OID_SPNEGO = {0x06, 0x06, 0x2b, 0x06, 0x01, 0x05, 0x05, 0x02};
    private static final byte[] OID_NTLMSSP = {0x06, 0x0a, 0x2b, 0x06, 0x01, 0x04, 0x01, (byte) 0x82, 0x37, 0x02, 0x02, 0x0a};
    private static final byte[] SIGNATURE = "NTLMSSP\0".getBytes(StandardCharsets.US_ASCII);

    static final class Challenge {
        byte[] serverChallenge; // 8 bytes
        byte[] targetInfo;      // AV pairs from the server, may be empty
        int flags;
        long timestamp;         // FILETIME from MsvAvTimestamp, or 0
        String serverName = ""; // NetBIOS/DNS computer name advertised in target info, or ""
    }

    static final class Auth {
        byte[] type3;
        byte[] sessionKey;
    }

    static byte[] utf16(String s) {
        return s.getBytes(StandardCharsets.UTF_16LE);
    }

    static byte[] concat(byte[]... parts) {
        int len = 0;
        for (byte[] p : parts) len += p.length;
        byte[] out = new byte[len];
        int pos = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }

    private static MessageDigest digest(String alg) {
        try { return MessageDigest.getInstance(alg); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(alg + " unavailable", e); }
    }

    static byte[] hmacMd5(byte[] key, byte[]... parts) {
        return hmac("MD5", key, concat(parts));
    }

    static byte[] hmacSha256(byte[] key, byte[] data, int off, int len) {
        MessageDigest md = digest("SHA-256");
        byte[] k = key.length > 64 ? md.digest(key) : key;
        byte[] ipad = new byte[64], opad = new byte[64];
        for (int i = 0; i < 64; i++) {
            byte b = i < k.length ? k[i] : 0;
            ipad[i] = (byte) (b ^ 0x36);
            opad[i] = (byte) (b ^ 0x5c);
        }
        md.reset();
        md.update(ipad);
        md.update(data, off, len);
        byte[] inner = md.digest();
        md.reset();
        md.update(opad);
        md.update(inner);
        return md.digest();
    }

    private static byte[] hmac(String alg, byte[] key, byte[] data) {
        MessageDigest md = digest(alg);
        int block = 64;
        byte[] k = key.length > block ? md.digest(key) : key;
        byte[] ipad = new byte[block], opad = new byte[block];
        for (int i = 0; i < block; i++) {
            byte b = i < k.length ? k[i] : 0;
            ipad[i] = (byte) (b ^ 0x36);
            opad[i] = (byte) (b ^ 0x5c);
        }
        md.reset();
        md.update(ipad);
        md.update(data);
        byte[] inner = md.digest();
        md.reset();
        md.update(opad);
        md.update(inner);
        return md.digest();
    }

    // ---- MD4 (RFC 1320) — Android has no MD4 provider; needed for the NT password hash ----

    private static int rotl(int x, int n) { return (x << n) | (x >>> (32 - n)); }
    private static int f(int x, int y, int z) { return (x & y) | (~x & z); }
    private static int g(int x, int y, int z) { return (x & y) | (x & z) | (y & z); }
    private static int h(int x, int y, int z) { return x ^ y ^ z; }

    static byte[] md4(byte[] data) {
        long bitLen = (long) data.length * 8;
        int pad = ((data.length % 64) < 56 ? 56 : 120) - (data.length % 64);
        byte[] msg = new byte[data.length + pad + 8];
        System.arraycopy(data, 0, msg, 0, data.length);
        msg[data.length] = (byte) 0x80;
        for (int i = 0; i < 8; i++) msg[msg.length - 8 + i] = (byte) (bitLen >>> (8 * i));
        int a0 = 0x67452301, b0 = 0xefcdab89, c0 = 0x98badcfe, d0 = 0x10325476;
        int[] x = new int[16];
        for (int off = 0; off < msg.length; off += 64) {
            for (int i = 0; i < 16; i++) {
                int p = off + i * 4;
                x[i] = (msg[p] & 0xff) | ((msg[p + 1] & 0xff) << 8) | ((msg[p + 2] & 0xff) << 16) | (msg[p + 3] << 24);
            }
            int a = a0, b = b0, c = c0, d = d0;
            // Round 1
            a = rotl(a + f(b, c, d) + x[0], 3);
            d = rotl(d + f(a, b, c) + x[1], 7);
            c = rotl(c + f(d, a, b) + x[2], 11);
            b = rotl(b + f(c, d, a) + x[3], 19);
            a = rotl(a + f(b, c, d) + x[4], 3);
            d = rotl(d + f(a, b, c) + x[5], 7);
            c = rotl(c + f(d, a, b) + x[6], 11);
            b = rotl(b + f(c, d, a) + x[7], 19);
            a = rotl(a + f(b, c, d) + x[8], 3);
            d = rotl(d + f(a, b, c) + x[9], 7);
            c = rotl(c + f(d, a, b) + x[10], 11);
            b = rotl(b + f(c, d, a) + x[11], 19);
            a = rotl(a + f(b, c, d) + x[12], 3);
            d = rotl(d + f(a, b, c) + x[13], 7);
            c = rotl(c + f(d, a, b) + x[14], 11);
            b = rotl(b + f(c, d, a) + x[15], 19);
            // Round 2
            int k2 = 0x5a827999;
            a = rotl(a + g(b, c, d) + x[0] + k2, 3);
            d = rotl(d + g(a, b, c) + x[4] + k2, 5);
            c = rotl(c + g(d, a, b) + x[8] + k2, 9);
            b = rotl(b + g(c, d, a) + x[12] + k2, 13);
            a = rotl(a + g(b, c, d) + x[1] + k2, 3);
            d = rotl(d + g(a, b, c) + x[5] + k2, 5);
            c = rotl(c + g(d, a, b) + x[9] + k2, 9);
            b = rotl(b + g(c, d, a) + x[13] + k2, 13);
            a = rotl(a + g(b, c, d) + x[2] + k2, 3);
            d = rotl(d + g(a, b, c) + x[6] + k2, 5);
            c = rotl(c + g(d, a, b) + x[10] + k2, 9);
            b = rotl(b + g(c, d, a) + x[14] + k2, 13);
            a = rotl(a + g(b, c, d) + x[3] + k2, 3);
            d = rotl(d + g(a, b, c) + x[7] + k2, 5);
            c = rotl(c + g(d, a, b) + x[11] + k2, 9);
            b = rotl(b + g(c, d, a) + x[15] + k2, 13);
            // Round 3
            int k3 = 0x6ed9eba1;
            a = rotl(a + h(b, c, d) + x[0] + k3, 3);
            d = rotl(d + h(a, b, c) + x[8] + k3, 9);
            c = rotl(c + h(d, a, b) + x[4] + k3, 11);
            b = rotl(b + h(c, d, a) + x[12] + k3, 15);
            a = rotl(a + h(b, c, d) + x[2] + k3, 3);
            d = rotl(d + h(a, b, c) + x[10] + k3, 9);
            c = rotl(c + h(d, a, b) + x[6] + k3, 11);
            b = rotl(b + h(c, d, a) + x[14] + k3, 15);
            a = rotl(a + h(b, c, d) + x[1] + k3, 3);
            d = rotl(d + h(a, b, c) + x[9] + k3, 9);
            c = rotl(c + h(d, a, b) + x[5] + k3, 11);
            b = rotl(b + h(c, d, a) + x[13] + k3, 15);
            a = rotl(a + h(b, c, d) + x[3] + k3, 3);
            d = rotl(d + h(a, b, c) + x[11] + k3, 9);
            c = rotl(c + h(d, a, b) + x[7] + k3, 11);
            b = rotl(b + h(c, d, a) + x[15] + k3, 15);
            a0 += a; b0 += b; c0 += c; d0 += d;
        }
        byte[] out = new byte[16];
        int[] words = {a0, b0, c0, d0};
        for (int i = 0; i < 4; i++) {
            out[i * 4] = (byte) words[i];
            out[i * 4 + 1] = (byte) (words[i] >>> 8);
            out[i * 4 + 2] = (byte) (words[i] >>> 16);
            out[i * 4 + 3] = (byte) (words[i] >>> 24);
        }
        return out;
    }

    // ---- NTLMSSP ----

    static byte[] ntlmType1() {
        byte[] out = new byte[32];
        System.arraycopy(SIGNATURE, 0, out, 0, 8);
        putInt(out, 8, 1);
        putInt(out, 12, NTLM_FLAGS);
        // DomainNameFields @16 and WorkstationFields @24 stay all-zero (empty fields)
        return out;
    }

    static Challenge parseType2(byte[] msg) throws IOException {
        if (msg.length < 48 || !startsWith(msg, SIGNATURE) || getInt(msg, 8) != 2) {
            throw new IOException("SMB 服务器认证响应无法识别");
        }
        Challenge c = new Challenge();
        c.flags = getInt(msg, 20);
        c.serverChallenge = Arrays.copyOfRange(msg, 24, 32);
        int tiLen = getShort(msg, 40);
        int tiOff = getInt(msg, 44);
        if (tiLen > 0 && tiOff >= 0 && tiOff + tiLen <= msg.length) {
            c.targetInfo = Arrays.copyOfRange(msg, tiOff, tiOff + tiLen);
        } else {
            c.targetInfo = new byte[0];
        }
        int p = 0;
        String nbName = "", dnsName = "";
        while (p + 4 <= c.targetInfo.length) {
            int id = getShort(c.targetInfo, p);
            int len = getShort(c.targetInfo, p + 2);
            p += 4;
            if (id == 0 || p + len > c.targetInfo.length) break;
            if (id == 7 && len == 8) c.timestamp = getLong(c.targetInfo, p); // MsvAvTimestamp
            if ((id == 1 || id == 3) && len > 0 && len <= 512 && (len & 1) == 0) { // MsvAvNbComputerName / MsvAvDnsComputerName
                String name = new String(c.targetInfo, p, len, StandardCharsets.UTF_16LE).replace("\0", "").trim();
                if (name.length() > 64) name = name.substring(0, 64);
                if (id == 1) nbName = name; else dnsName = name;
            }
            p += len;
        }
        c.serverName = !nbName.isEmpty() ? nbName : dnsName;
        return c;
    }

    static Auth ntlmType3(String username, String password, Challenge c) {
        byte[] clientChallenge = new byte[8];
        new SecureRandom().nextBytes(clientChallenge);
        return ntlmType3(username, password, c, clientChallenge);
    }

    static Auth ntlmType3(String username, String password, Challenge c, byte[] clientChallenge) {
        String domain = "", user = username == null ? "" : username;
        int bs = user.indexOf('\\');
        if (bs >= 0) {
            domain = user.substring(0, bs);
            user = user.substring(bs + 1);
        }
        byte[] ntHash = md4(utf16(password == null ? "" : password));
        byte[] responseKey = hmacMd5(ntHash, utf16(user.toUpperCase(Locale.ROOT) + domain));
        long timestamp = c.timestamp != 0 ? c.timestamp : (System.currentTimeMillis() + 11644473600000L) * 10000L;
        byte[] av = c.targetInfo;
        boolean hasEol = av.length >= 4 && av[av.length - 4] == 0 && av[av.length - 3] == 0
            && av[av.length - 2] == 0 && av[av.length - 1] == 0;
        ByteArrayOutputStream blobOut = new ByteArrayOutputStream();
        blobOut.write(0x01); blobOut.write(0x01); // RespType, HiRespType
        blobOut.write(new byte[6], 0, 6);         // Reserved
        writeLong(blobOut, timestamp);
        blobOut.write(clientChallenge, 0, 8);
        blobOut.write(new byte[4], 0, 4);
        blobOut.write(av, 0, av.length);
        if (!hasEol) blobOut.write(new byte[4], 0, 4);
        byte[] blob = blobOut.toByteArray();

        byte[] ntProof = hmacMd5(responseKey, c.serverChallenge, blob);
        byte[] ntResponse = concat(ntProof, blob);
        byte[] lmResponse = concat(hmacMd5(responseKey, c.serverChallenge, clientChallenge), clientChallenge);

        byte[] domainB = utf16(domain);
        byte[] userB = utf16(user);
        byte[] wsB = new byte[0];
        int flags = NTLM_FLAGS & c.flags & ~(NEGOTIATE_TARGET_INFO | NEGOTIATE_VERSION);

        int off = 64;
        int lmOff = off; off += lmResponse.length;
        int ntOff = off; off += ntResponse.length;
        int domOff = off; off += domainB.length;
        int userOff = off; off += userB.length;
        int wsOff = off;
        byte[] out = new byte[off];
        System.arraycopy(SIGNATURE, 0, out, 0, 8);
        putInt(out, 8, 3);
        putField(out, 12, lmResponse.length, lmOff);
        putField(out, 20, ntResponse.length, ntOff);
        putField(out, 28, domainB.length, domOff);
        putField(out, 36, userB.length, userOff);
        putField(out, 44, wsB.length, wsOff);
        putField(out, 52, 0, off); // EncryptedRandomSessionKey (empty)
        putInt(out, 60, flags);
        System.arraycopy(lmResponse, 0, out, lmOff, lmResponse.length);
        System.arraycopy(ntResponse, 0, out, ntOff, ntResponse.length);
        System.arraycopy(domainB, 0, out, domOff, domainB.length);
        System.arraycopy(userB, 0, out, userOff, userB.length);

        Auth auth = new Auth();
        auth.type3 = out;
        auth.sessionKey = hmacMd5(responseKey, ntProof);
        return auth;
    }

    // ---- SPNEGO (DER) ----

    private static byte[] der(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(content.length + 6);
        out.write(tag);
        int n = content.length;
        if (n < 0x80) out.write(n);
        else if (n < 0x100) { out.write(0x81); out.write(n); }
        else { out.write(0x82); out.write(n >>> 8); out.write(n & 0xff); }
        out.write(content, 0, n);
        return out.toByteArray();
    }

    private static byte[] spnegoMechTypes() {
        return der(0xA0, der(0x30, OID_NTLMSSP));
    }

    /** NegTokenInit with mechTypes only (SMB2 NEGOTIATE security buffer). */
    static byte[] spnegoInit() {
        byte[] negInit = der(0x30, spnegoMechTypes());
        return der(0x60, concat(OID_SPNEGO, der(0xA0, negInit)));
    }

    /** NegTokenInit carrying the NTLM Type 1 token (SESSION_SETUP #1). */
    static byte[] spnegoInit(byte[] mechToken) {
        byte[] negInit = der(0x30, concat(spnegoMechTypes(), der(0xA2, der(0x04, mechToken))));
        return der(0x60, concat(OID_SPNEGO, der(0xA0, negInit)));
    }

    /** NegTokenResp carrying the NTLM Type 3 token (SESSION_SETUP #2). */
    static byte[] spnegoResp(byte[] responseToken) {
        return der(0xA1, der(0x30, der(0xA2, der(0x04, responseToken))));
    }

    /** Pulls the raw "NTLMSSP\0..." message out of a server SPNEGO (or raw NTLM) blob. */
    static byte[] extractNtlm(byte[] blob) throws IOException {
        for (int i = 0; i + SIGNATURE.length <= blob.length; i++) {
            int j = 0;
            while (j < SIGNATURE.length && blob[i + j] == SIGNATURE[j]) j++;
            if (j == SIGNATURE.length) return Arrays.copyOfRange(blob, i, blob.length);
        }
        throw new IOException("SMB 服务器认证响应无法识别");
    }

    // ---- misc ----

    static long filetimeToMillis(long ft) {
        if (ft <= 0) return 0;
        long ms = ft / 10000L - 11644473600000L;
        return Math.max(0, ms);
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if (data[i] != prefix[i]) return false;
        return true;
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) v; b[off + 1] = (byte) (v >>> 8); b[off + 2] = (byte) (v >>> 16); b[off + 3] = (byte) (v >>> 24);
    }

    private static void putField(byte[] b, int off, int len, int dataOff) {
        b[off] = (byte) len; b[off + 1] = (byte) (len >>> 8);
        b[off + 2] = (byte) len; b[off + 3] = (byte) (len >>> 8);
        putInt(b, off + 4, dataOff);
    }

    private static void writeLong(ByteArrayOutputStream out, long v) {
        for (int i = 0; i < 8; i++) out.write((int) (v >>> (8 * i)) & 0xff);
    }

    static int getShort(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8);
    }

    static int getInt(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8) | ((b[off + 2] & 0xff) << 16) | ((b[off + 3] & 0xff) << 24);
    }

    static long getLong(byte[] b, int off) {
        return (getInt(b, off) & 0xffffffffL) | ((long) getInt(b, off + 4) << 32);
    }
}
