package io.github.rayyu999.gridtray;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Dependency-free SMB 2.0.2 / 2.1 client: NTLMv2 auth over SPNEGO, one TCP connection per instance.
 * Supports listing, streaming reads with HTTP Range, writes, mkdir, rename/move, recursive copy/delete.
 * SMB 3.x dialects are not offered, so signing (when the server requires it) is always HMAC-SHA256.
 * No Android imports so it can be exercised on a desktop JVM (dev/SmbClientTest.java).
 */
final class SmbClient implements Closeable {
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int CHUNK = 65536;
    private static final int QUERY_BUFFER = 60000;

    private static final int CMD_SESSION_SETUP = 1;
    private static final int CMD_TREE_CONNECT = 3;
    private static final int CMD_CREATE = 5;
    private static final int CMD_CLOSE = 6;
    private static final int CMD_READ = 8;
    private static final int CMD_WRITE = 9;
    private static final int CMD_QUERY_DIRECTORY = 14;
    private static final int CMD_SET_INFO = 17;

    private static final int STATUS_SUCCESS = 0;
    private static final int STATUS_BUFFER_OVERFLOW = 0x80000005;
    private static final int STATUS_NO_MORE_FILES = 0x80000006;
    private static final int STATUS_END_OF_FILE = 0xC0000011;
    private static final int STATUS_MORE_PROCESSING_REQUIRED = 0xC0000016;
    private static final int STATUS_ACCESS_DENIED = 0xC0000022;
    private static final int STATUS_OBJECT_NAME_COLLISION = 0xC0000035;
    private static final int STATUS_OBJECT_NAME_NOT_FOUND = 0xC0000034;
    private static final int STATUS_OBJECT_PATH_NOT_FOUND = 0xC000003A;
    private static final int STATUS_SHARING_VIOLATION = 0xC0000043;
    private static final int STATUS_LOGON_FAILURE = 0xC000006D;
    private static final int STATUS_WRONG_PASSWORD = 0xC000006A;
    private static final int STATUS_ACCOUNT_RESTRICTION = 0xC000006E;
    private static final int STATUS_ACCOUNT_DISABLED = 0xC0000072;
    private static final int STATUS_FILE_IS_A_DIRECTORY = 0xC00000BA;
    private static final int STATUS_NOT_SUPPORTED = 0xC00000BB;
    private static final int STATUS_BAD_NETWORK_NAME = 0xC00000CC;
    private static final int STATUS_DIRECTORY_NOT_EMPTY = 0xC0000101;
    private static final int STATUS_NOT_A_DIRECTORY = 0xC0000103;
    private static final int STATUS_NO_SUCH_FILE = 0xC000000F;

    private static final int FLAGS_SIGNED = 0x00000008;

    private static final int FILE_READ_DATA = 0x1;
    private static final int FILE_WRITE_DATA = 0x2;
    private static final int FILE_LIST_DIRECTORY = 0x1;
    private static final int FILE_READ_ATTRIBUTES = 0x80;
    private static final int DELETE = 0x10000;
    private static final int SYNCHRONIZE = 0x100000;
    private static final int READ_ACCESS = FILE_READ_DATA | FILE_READ_ATTRIBUTES | SYNCHRONIZE;
    private static final int WRITE_ACCESS = FILE_WRITE_DATA | FILE_READ_ATTRIBUTES | SYNCHRONIZE;
    private static final int DIR_ACCESS = FILE_LIST_DIRECTORY | FILE_READ_ATTRIBUTES | SYNCHRONIZE;
    private static final int DELETE_ACCESS = DELETE | FILE_READ_ATTRIBUTES | SYNCHRONIZE;
    private static final int SHARE_ALL = 7;
    private static final int FILE_OPEN = 1;
    private static final int FILE_CREATE = 2;
    private static final int FILE_OVERWRITE_IF = 5;
    private static final int OPT_DIRECTORY = 0x1;
    private static final int OPT_NON_DIRECTORY = 0x40;
    private static final int ATTR_DIRECTORY = 0x10;
    private static final int ATTR_NORMAL = 0x80;

    private static final int FILE_RENAME_INFO = 10;
    private static final int FILE_DISPOSITION_INFO = 13;

    interface Progress {
        void onProgress(long done, long total);
    }

    static final class Stream implements Closeable {
        final int status;
        final Map<String, String> headers;
        final InputStream body;

        Stream(int status, Map<String, String> headers, InputStream body) {
            this.status = status;
            this.headers = headers;
            this.body = body;
        }

        @Override public void close() {
            try { body.close(); } catch (Exception ignored) { }
        }
    }

    // ---- URL handling ----

    static final class Target {
        final String host;
        final int port;
        final String share;
        final String basePath; // backslash-joined subfolder below the share, or ""
        final String canonical;

        Target(String host, int port, String share, String basePath, String canonical) {
            this.host = host; this.port = port; this.share = share; this.basePath = basePath; this.canonical = canonical;
        }
    }

    static Target parseUrl(String raw) throws IOException {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) throw new IOException("请填写局域网共享地址");
        s = s.replace('\\', '/');
        if (s.regionMatches(true, 0, "smb://", 0, 6)) s = s.substring(6);
        else if (s.startsWith("//")) s = s.substring(2);
        else if (s.contains("://")) throw new IOException("局域网连接请填写 SMB 地址，例如 smb://192.168.1.10/share");
        while (s.startsWith("/")) s = s.substring(1);
        int slash = s.indexOf('/');
        if (slash < 0) throw new IOException("请填写共享名称，例如 smb://192.168.1.10/share");
        String authority = s.substring(0, slash);
        String rest = s.substring(slash + 1);
        int at = authority.lastIndexOf('@');
        if (at >= 0) authority = authority.substring(at + 1);
        if (authority.isEmpty()) throw new IOException("请填写服务器地址");
        String host;
        int port = 445;
        if (authority.startsWith("[")) {
            int end = authority.indexOf(']');
            if (end < 0) throw new IOException("服务器地址格式无效");
            host = authority.substring(1, end);
            String tail = authority.substring(end + 1);
            if (!tail.isEmpty()) {
                if (!tail.startsWith(":")) throw new IOException("服务器地址格式无效");
                port = parsePort(tail.substring(1));
            }
        } else {
            int colon = authority.indexOf(':');
            if (colon >= 0 && authority.indexOf(':', colon + 1) < 0) {
                host = authority.substring(0, colon);
                port = parsePort(authority.substring(colon + 1));
            } else {
                host = authority;
            }
        }
        host = host.trim();
        if (host.isEmpty() || host.contains(" ") || host.contains("/")) throw new IOException("请填写有效的服务器地址");
        List<String> parts = new ArrayList<>();
        for (String p : rest.split("/")) if (!p.isEmpty()) parts.add(p);
        if (parts.isEmpty()) throw new IOException("请填写共享名称，例如 smb://192.168.1.10/share");
        String share = parts.get(0);
        StringBuilder base = new StringBuilder();
        for (int i = 1; i < parts.size(); i++) {
            if (base.length() > 0) base.append('\\');
            base.append(parts.get(i));
        }
        StringBuilder canon = new StringBuilder("smb://");
        canon.append(host.contains(":") ? "[" + host + "]" : host);
        if (port != 445) canon.append(':').append(port);
        canon.append('/').append(share);
        for (int i = 1; i < parts.size(); i++) canon.append('/').append(parts.get(i));
        return new Target(host, port, share, base.toString(), canon.toString());
    }

    private static int parsePort(String text) throws IOException {
        try {
            int port = Integer.parseInt(text.trim());
            if (port < 1 || port > 65535) throw new NumberFormatException();
            return port;
        } catch (NumberFormatException e) {
            throw new IOException("端口无效");
        }
    }

    static String normalizeUrl(String raw) throws IOException {
        return parseUrl(raw).canonical;
    }

    static String defaultLabel(String url) throws IOException {
        return parseUrl(url).share;
    }

    // ---- connection state ----

    private final Target target;
    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private long sessionId;
    private int treeId;
    private long messageId;
    private byte[] signingKey;
    private boolean signRequests;
    private String serverName = "";
    private boolean closed;

    private SmbClient(Socket socket, Target target) throws IOException {
        this.socket = socket;
        this.target = target;
        this.in = new BufferedInputStream(socket.getInputStream());
        this.out = socket.getOutputStream();
    }

    static SmbClient connect(String url, String username, String password) throws IOException {
        return connect(url, username, password, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
    }

    private static SmbClient connect(String url, String username, String password, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        Target t = parseUrl(url);
        Socket sock = new Socket();
        try {
            sock.connect(new InetSocketAddress(t.host, t.port), connectTimeoutMs);
            sock.setSoTimeout(readTimeoutMs);
            sock.setTcpNoDelay(true);
        } catch (IOException e) {
            try { sock.close(); } catch (Exception ignored) { }
            throw connectError(e, t);
        }
        SmbClient c = new SmbClient(sock, t);
        try {
            c.negotiate();
            c.authenticate(username == null ? "" : username, password == null ? "" : password);
            c.treeConnect();
            return c;
        } catch (IOException | RuntimeException e) {
            c.close();
            throw e;
        }
    }

    private static IOException connectError(IOException e, Target t) {
        if (e instanceof SocketTimeoutException) return new IOException("无法连接局域网共享：连接超时（" + t.host + "）");
        if (e instanceof UnknownHostException) return new IOException("无法连接局域网共享：找不到主机 " + t.host);
        if (e instanceof ConnectException) return new IOException("无法连接局域网共享：" + t.host + ":" + t.port + " 拒绝连接");
        if (e instanceof NoRouteToHostException) return new IOException("无法连接局域网共享：网络不可达（" + t.host + "）");
        String msg = e.getMessage();
        return new IOException("无法连接局域网共享：" + (msg == null || msg.isEmpty() ? t.host : msg));
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try { socket.close(); } catch (Exception ignored) { }
    }

    private boolean signOutgoing() {
        return signRequests && signingKey != null;
    }

    // ---- framing ----

    private static final class Resp {
        final int status;
        final byte[] body;
        final long sessionId;
        final int treeId;
        final int flags;

        Resp(int status, byte[] body, long sessionId, int treeId, int flags) {
            this.status = status; this.body = body; this.sessionId = sessionId; this.treeId = treeId; this.flags = flags;
        }
    }

    private Resp call(int command, byte[] body, boolean sign) throws IOException {
        if (closed) throw new IOException("与局域网共享的连接已关闭");
        long mid = messageId++;
        byte[] msg = new byte[64 + body.length];
        msg[0] = (byte) 0xFE; msg[1] = 'S'; msg[2] = 'M'; msg[3] = 'B';
        putShort(msg, 4, 64);
        putShort(msg, 6, 1); // CreditCharge
        putShort(msg, 12, command);
        putShort(msg, 14, 1); // CreditRequest
        putLong(msg, 24, mid);
        putInt(msg, 36, treeId);
        putLong(msg, 40, sessionId);
        System.arraycopy(body, 0, msg, 64, body.length);
        if (sign) signMessage(msg);
        try {
            sendFrame(msg);
            byte[] raw = readFrame();
            if (raw.length < 64 || raw[0] != (byte) 0xFE || raw[1] != 'S' || raw[2] != 'M' || raw[3] != 'B') {
                throw new IOException("对方不是可用的 SMB 2/3 服务（不支持 SMB1）");
            }
            int flags = getInt(raw, 16);
            if ((flags & FLAGS_SIGNED) != 0 && signingKey != null) verifySignature(raw);
            int status = getInt(raw, 8);
            long sid = getLong(raw, 40);
            int tid = getInt(raw, 36);
            return new Resp(status, Arrays.copyOfRange(raw, 64, raw.length), sid, tid, flags);
        } catch (SocketTimeoutException e) {
            throw new IOException("读取局域网共享超时");
        } catch (EOFException e) {
            throw new IOException("与局域网共享的连接已中断");
        }
    }

    private void sendFrame(byte[] msg) throws IOException {
        byte[] frame = new byte[4 + msg.length];
        frame[1] = (byte) (msg.length >>> 16);
        frame[2] = (byte) (msg.length >>> 8);
        frame[3] = (byte) msg.length;
        System.arraycopy(msg, 0, frame, 4, msg.length);
        out.write(frame);
        out.flush();
    }

    private byte[] readFrame() throws IOException {
        byte[] h = new byte[4];
        readFully(h, 4);
        if (h[0] != 0) throw new IOException("对方不是可用的 SMB 2/3 服务");
        int len = ((h[1] & 0xff) << 16) | ((h[2] & 0xff) << 8) | (h[3] & 0xff);
        if (len < 64 || len > 32 * 1024 * 1024) throw new IOException("SMB 服务器响应异常");
        byte[] msg = new byte[len];
        readFully(msg, len);
        return msg;
    }

    private void readFully(byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
    }

    private void signMessage(byte[] msg) {
        msg[16] |= FLAGS_SIGNED;
        byte[] sig = SmbCrypto.hmacSha256(signingKey, msg, 0, msg.length);
        System.arraycopy(sig, 0, msg, 48, 16);
    }

    private void verifySignature(byte[] raw) throws IOException {
        byte[] received = Arrays.copyOfRange(raw, 48, 64);
        byte[] copy = raw.clone();
        Arrays.fill(copy, 48, 64, (byte) 0);
        byte[] expect = Arrays.copyOf(SmbCrypto.hmacSha256(signingKey, copy, 0, copy.length), 16);
        if (!MessageDigest.isEqual(received, expect)) throw new IOException("SMB 响应签名校验失败");
    }

    // ---- handshake ----

    private void negotiate() throws IOException {
        byte[] spnego = SmbCrypto.spnegoInit();
        ByteBuffer b = ByteBuffer.allocate(40 + spnego.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(0, (short) 36);
        b.putShort(2, (short) 2); // DialectCount
        b.putShort(4, (short) 1); // SecurityMode: signing enabled
        b.putShort(6, (short) 0);
        b.putInt(8, 0);
        byte[] guid = new byte[16];
        new SecureRandom().nextBytes(guid);
        b.position(12);
        b.put(guid);
        b.putLong(28, 0);
        b.putShort(36, (short) 0x0210);
        b.putShort(38, (short) 0x0202);
        b.position(40);
        b.put(spnego);
        Resp r = call(0, b.array(), false);
        if (r.status != STATUS_SUCCESS) throw statusError(r.status, "SMB 协商失败");
        byte[] body = r.body;
        if (body.length < 64) throw new IOException("SMB 服务器响应异常");
        int securityMode = getShort(body, 2);
        int dialect = getShort(body, 4);
        if (dialect != 0x0202 && dialect != 0x0210) {
            throw new IOException(String.format(Locale.ROOT, "SMB 服务器协商了不支持的版本（0x%04X）", dialect));
        }
        signRequests = (securityMode & 0x2) != 0;
    }

    private Resp sessionSetup(byte[] securityBuffer, long sid, int securityMode) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(24 + securityBuffer.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(0, (short) 25);
        b.put(2, (byte) 0); // Flags
        b.put(3, (byte) securityMode);
        b.putInt(4, 0); // Capabilities
        b.putInt(8, 0); // Channel
        b.putShort(12, (short) (64 + 24));
        b.putShort(14, (short) securityBuffer.length);
        b.putLong(16, 0); // PreviousSessionId
        b.position(24);
        b.put(securityBuffer);
        sessionId = sid;
        return call(CMD_SESSION_SETUP, b.array(), false);
    }

    private void authenticate(String username, String password) throws IOException {
        int securityMode = signRequests ? 2 : 1;
        Resp r = sessionSetup(SmbCrypto.spnegoInit(SmbCrypto.ntlmType1()), 0, securityMode);
        if (r.status != STATUS_MORE_PROCESSING_REQUIRED && r.status != STATUS_SUCCESS) throw authError(r.status);
        if (r.status == STATUS_SUCCESS) {
            applySessionFlags(r, null);
            return;
        }
        long sid = r.sessionId;
        if (sid == 0) throw new IOException("SMB 服务器响应异常");
        byte[] type2 = SmbCrypto.extractNtlm(securityBuffer(r.body));
        SmbCrypto.Challenge challenge = SmbCrypto.parseType2(type2);
        serverName = challenge.serverName;
        SmbCrypto.Auth auth = SmbCrypto.ntlmType3(username, password, challenge);
        Resp r2 = sessionSetup(SmbCrypto.spnegoResp(auth.type3), sid, securityMode);
        if (r2.status != STATUS_SUCCESS) throw authError(r2.status);
        applySessionFlags(r2, auth.sessionKey);
    }

    private void applySessionFlags(Resp r, byte[] sessionKey) {
        int flags = r.body.length >= 4 ? getShort(r.body, 2) : 0;
        boolean guestOrNull = (flags & 0x3) != 0;
        signingKey = guestOrNull ? null : sessionKey;
    }

    private static byte[] securityBuffer(byte[] body) throws IOException {
        if (body.length < 8) throw new IOException("SMB 服务器响应异常");
        int off = getShort(body, 4);
        int len = getShort(body, 6);
        int start = off - 64;
        if (start < 0 || len <= 0 || start + len > body.length) throw new IOException("SMB 服务器响应异常");
        return Arrays.copyOfRange(body, start, start + len);
    }

    private static IOException authError(int status) {
        switch (status) {
            case STATUS_LOGON_FAILURE:
            case STATUS_WRONG_PASSWORD:
                return new IOException("SMB 账号或密码错误，请检查凭据");
            case STATUS_ACCOUNT_RESTRICTION:
            case STATUS_ACCOUNT_DISABLED:
                return new IOException("SMB 账号被限制或已停用");
            case STATUS_ACCESS_DENIED:
                return new IOException("没有访问权限（请检查账号权限或共享设置）");
            default:
                return statusError(status, "SMB 登录失败");
        }
    }

    private void treeConnect() throws IOException {
        byte[] path = SmbCrypto.utf16("\\\\" + target.host + "\\" + target.share);
        ByteBuffer b = ByteBuffer.allocate(8 + path.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(0, (short) 9);
        b.putShort(2, (short) 0);
        b.putShort(4, (short) (64 + 8));
        b.putShort(6, (short) path.length);
        b.position(8);
        b.put(path);
        Resp r = call(CMD_TREE_CONNECT, b.array(), signOutgoing());
        if (r.status == STATUS_BAD_NETWORK_NAME || r.status == STATUS_OBJECT_PATH_NOT_FOUND || r.status == STATUS_OBJECT_NAME_NOT_FOUND) {
            throw new IOException("共享不存在或无权访问：" + target.share);
        }
        if (r.status != STATUS_SUCCESS) throw statusError(r.status, "无法访问共享");
        boolean ipc = "IPC$".equalsIgnoreCase(target.share);
        if (r.body.length < 3 || (r.body[2] != 1 && !(ipc && r.body[2] == 2))) throw new IOException("目标不是文件共享：" + target.share);
        treeId = r.treeId;
    }

    // ---- SMB2 helpers ----

    private String fullPath(String rel) {
        String norm = RemoteEntry.normalizeRel(rel).replace('/', '\\');
        if (target.basePath.isEmpty()) return norm;
        if (norm.isEmpty()) return target.basePath;
        return target.basePath + "\\" + norm;
    }

    private Resp createReq(String full, int access, int disposition, int options, int attributes) throws IOException {
        byte[] name = SmbCrypto.utf16(full);
        ByteBuffer b = ByteBuffer.allocate(56 + name.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(0, (short) 57);
        b.put(2, (byte) 0); // SecurityFlags
        b.put(3, (byte) 0); // RequestedOplockLevel
        b.putInt(4, 2);     // ImpersonationLevel
        b.putLong(8, 0);
        b.putLong(16, 0);
        b.putInt(24, access);
        b.putInt(28, attributes);
        b.putInt(32, SHARE_ALL);
        b.putInt(36, disposition);
        b.putInt(40, options);
        b.putShort(44, (short) (64 + 56));
        b.putShort(46, (short) name.length);
        b.putInt(48, 0);
        b.putInt(52, 0);
        if (name.length > 0) {
            b.position(56);
            b.put(name);
        }
        return call(CMD_CREATE, b.array(), signOutgoing());
    }

    private static byte[] fileId(Resp r, long[] sizeOut, int[] attrsOut) throws IOException {
        if (r.body.length < 80) throw new IOException("SMB 服务器响应异常");
        if (sizeOut != null) sizeOut[0] = getLong(r.body, 48);
        if (attrsOut != null) attrsOut[0] = getInt(r.body, 56);
        return Arrays.copyOfRange(r.body, 64, 80);
    }

    private void closeHandle(byte[] fid) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(0, (short) 24);
        b.position(8);
        b.put(fid);
        Resp r = call(CMD_CLOSE, b.array(), signOutgoing());
        if (r.status != STATUS_SUCCESS) throw statusError(r.status, "SMB 关闭文件失败");
    }

    private void closeQuietly(byte[] fid) {
        try { closeHandle(fid); } catch (Exception ignored) { }
    }

    private byte[] readChunk(byte[] fid, long offset, int length) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(49).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(0, (short) 49);
        b.putInt(4, length);
        b.putLong(8, offset);
        b.position(16);
        b.put(fid);
        b.putInt(32, 0); // MinimumCount
        b.putInt(36, 0); // Channel
        b.putInt(40, 0); // RemainingBytes
        b.putShort(44, (short) 0);
        b.putShort(46, (short) 0);
        b.put(48, (byte) 0);
        Resp r = call(CMD_READ, b.array(), signOutgoing());
        if (r.status == STATUS_END_OF_FILE) return new byte[0];
        if (r.status != STATUS_SUCCESS) throw statusError(r.status, "无法读取文件");
        byte[] body = r.body;
        if (body.length < 16) throw new IOException("SMB 服务器响应异常");
        int start = (body[2] & 0xff) - 64;
        int len = getInt(body, 4);
        if (start < 0 || len < 0 || start + len > body.length) throw new IOException("SMB 服务器响应异常");
        return Arrays.copyOfRange(body, start, start + len);
    }

    private void writeChunk(byte[] fid, long offset, byte[] data, int len) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(48 + len).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(0, (short) 49);
        b.putShort(2, (short) (64 + 48));
        b.putInt(4, len);
        b.putLong(8, offset);
        b.position(16);
        b.put(fid);
        b.putInt(32, 0); // Channel
        b.putInt(36, 0); // RemainingBytes
        b.putShort(40, (short) 0);
        b.putShort(42, (short) 0);
        b.putInt(44, 0); // Flags
        b.position(48);
        b.put(data, 0, len);
        Resp r = call(CMD_WRITE, b.array(), signOutgoing());
        if (r.status != STATUS_SUCCESS) throw statusError(r.status, "上传失败");
        if (r.body.length < 8 || getInt(r.body, 4) != len) throw new IOException("写入不完整，请重试");
    }

    private Resp setInfo(byte[] fid, int infoClass, byte[] info) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(32 + info.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(0, (short) 33);
        b.put(2, (byte) 1); // SMB2_0_INFO_FILE
        b.put(3, (byte) infoClass);
        b.putInt(4, info.length);
        b.putShort(8, (short) (64 + 32));
        b.putShort(10, (short) 0);
        b.putInt(12, 0);
        b.position(16);
        b.put(fid);
        b.position(32);
        b.put(info);
        return call(CMD_SET_INFO, b.array(), signOutgoing());
    }

    private static final class Attr {
        boolean folder;
        long size;
    }

    // ---- srvsvc share enumeration (DCE/RPC over \\host\IPC$\\srvsvc) ----

    static final class Share {
        final String name;
        final int type;
        final String remark;

        Share(String name, int type, String remark) {
            this.name = name; this.type = type; this.remark = remark;
        }
    }

    static final class ShareListing {
        final String serverName;
        final List<Share> shares;

        ShareListing(String serverName, List<Share> shares) {
            this.serverName = serverName == null ? "" : serverName;
            this.shares = shares;
        }
    }

    /** Connects to IPC$ and asks srvsvc for the share list; throws if auth, IPC$ or the pipe is unavailable. */
    static ShareListing listShares(String host, int port, String username, String password) throws IOException {
        String url = "smb://" + host + ":" + port + "/IPC$";
        try (SmbClient c = connect(url, username, password, 4000, 8000)) {
            return new ShareListing(c.serverName, c.rpcListShares(host));
        }
    }

    /** NEGOTIATE + first NTLM step (no credentials sent) to read the computer name from the Type 2 challenge. */
    static String probeServerName(String host, int port, int timeoutMs) {
        Target t = new Target(host, port, "IPC$", "", "smb://" + host + ":" + port + "/IPC$");
        Socket sock = new Socket();
        SmbClient c = null;
        try {
            sock.connect(new InetSocketAddress(host, port), timeoutMs);
            sock.setSoTimeout(timeoutMs);
            sock.setTcpNoDelay(true);
            c = new SmbClient(sock, t);
            c.negotiate();
            Resp r = c.sessionSetup(SmbCrypto.spnegoInit(SmbCrypto.ntlmType1()), 0, c.signRequests ? 2 : 1);
            if (r.status != STATUS_MORE_PROCESSING_REQUIRED || r.body.length < 8) return "";
            byte[] type2 = SmbCrypto.extractNtlm(securityBuffer(r.body));
            return SmbCrypto.parseType2(type2).serverName;
        } catch (IOException | RuntimeException e) {
            return "";
        } finally {
            if (c != null) c.close();
            else try { sock.close(); } catch (Exception ignored) { }
        }
    }

    private List<Share> rpcListShares(String host) throws IOException {
        Resp cr = createReq("srvsvc", FILE_READ_DATA | FILE_WRITE_DATA, FILE_OPEN, 0, 0);
        if (cr.status != STATUS_SUCCESS) throw statusError(cr.status, "无法枚举共享");
        byte[] fid = fileId(cr, null, null);
        try {
            PipeReader pipe = new PipeReader(fid);
            byte[] bind = dceBind();
            writeChunk(fid, 0, bind, bind.length);
            checkBindAck(pipe.readPdu());
            byte[] req = dceRequest(2, 15, shareEnumStub("\\\\" + host));
            writeChunk(fid, 0, req, req.length);
            ByteArrayOutputStream stub = new ByteArrayOutputStream();
            while (true) {
                byte[] pdu = pipe.readPdu();
                if (pdu.length < 16 || pdu[0] != 5) throw new IOException("SMB 服务器响应异常");
                int ptype = pdu[2] & 0xff;
                if (ptype == 3) throw dceFault(pdu);
                if (ptype != 2 || pdu.length < 24) throw new IOException("SMB 服务器响应异常");
                int authLen = getShort(pdu, 10);
                int end = pdu.length - (authLen > 0 ? authLen + 8 : 0);
                if (end < 24) throw new IOException("SMB 服务器响应异常");
                stub.write(pdu, 24, end - 24);
                if ((pdu[3] & 0x02) != 0) break; // PFC_LAST_FRAG
            }
            return parseShares(stub.toByteArray());
        } finally {
            closeQuietly(fid);
        }
    }

    // Buffers named pipe reads so partial/coalesced SMB READs still yield whole DCE/RPC PDUs.
    private final class PipeReader {
        private final byte[] fid;
        private byte[] buf = new byte[0];
        private int pos;

        PipeReader(byte[] fid) { this.fid = fid; }

        byte[] readPdu() throws IOException {
            while (true) {
                int avail = buf.length - pos;
                if (avail >= 16) {
                    int fragLen = getShort(buf, pos + 8);
                    if (fragLen < 16 || fragLen > 1024 * 1024) throw new IOException("SMB 服务器响应异常");
                    if (avail >= fragLen) {
                        byte[] pdu = Arrays.copyOfRange(buf, pos, pos + fragLen);
                        pos += fragLen;
                        if (pos >= buf.length) { buf = new byte[0]; pos = 0; }
                        return pdu;
                    }
                }
                byte[] chunk = readChunk(fid, 0, 65536);
                if (chunk.length == 0) throw new IOException("无法枚举共享");
                int keep = buf.length - pos;
                byte[] next = new byte[keep + chunk.length];
                System.arraycopy(buf, pos, next, 0, keep);
                System.arraycopy(chunk, 0, next, keep, chunk.length);
                buf = next;
                pos = 0;
            }
        }
    }

    private static final byte[] SRVS_UUID = {
        (byte) 0xC8, 0x4F, 0x32, 0x4B, 0x70, 0x16, (byte) 0xD3, 0x01,
        0x12, 0x78, 0x5A, 0x47, (byte) 0xBF, 0x6E, (byte) 0xE1, (byte) 0x88
    };
    private static final byte[] NDR_UUID = {
        0x04, 0x5D, (byte) 0x88, (byte) 0x8A, (byte) 0xEB, 0x1C, (byte) 0xC9, 0x11,
        (byte) 0x9F, (byte) 0xE8, 0x08, 0x00, 0x2B, 0x10, 0x48, 0x60
    };

    private static byte[] dceBind() {
        byte[] p = new byte[72];
        p[0] = 5; p[1] = 0; p[2] = 11; p[3] = 3; p[4] = 0x10; // bind, first|last frag, little-endian
        putShort(p, 8, 72);
        putInt(p, 12, 1); // call id
        putShort(p, 16, 4280); // max xmit
        putShort(p, 18, 4280); // max recv
        p[24] = 1; // one context item
        p[30] = 1; // one transfer syntax
        System.arraycopy(SRVS_UUID, 0, p, 32, 16);
        putInt(p, 48, 3); // srvsvc 3.0
        System.arraycopy(NDR_UUID, 0, p, 52, 16);
        putInt(p, 68, 2); // NDR 2.0
        return p;
    }

    private static byte[] dceRequest(int callId, int opnum, byte[] stub) {
        byte[] p = new byte[24 + stub.length];
        p[0] = 5; p[1] = 0; p[2] = 0; p[3] = 3; p[4] = 0x10; // request
        putShort(p, 8, p.length);
        putInt(p, 12, callId);
        putInt(p, 16, stub.length); // alloc hint
        putShort(p, 22, opnum);
        System.arraycopy(stub, 0, p, 24, stub.length);
        return p;
    }

    // NDR stub for NetrShareEnum(ServerName, Level=1), matching impacket's wire layout.
    static byte[] shareEnumStub(String serverName) {
        byte[] chars = SmbCrypto.utf16(serverName == null ? "" : serverName);
        int padded = (chars.length + 3) & ~3;
        byte[] out = new byte[16 + padded + 36];
        putInt(out, 0, 1); // ServerName referent
        putInt(out, 4, chars.length / 2); // MaxCount
        putInt(out, 8, 0); // Offset
        putInt(out, 12, chars.length / 2); // ActualCount
        System.arraycopy(chars, 0, out, 16, chars.length);
        int p = 16 + padded;
        putInt(out, p, 1); // InfoStruct.Level
        putInt(out, p + 4, 1); // union tag
        putInt(out, p + 8, 1); // container referent
        putInt(out, p + 12, 0); // EntriesRead
        putInt(out, p + 16, 1); // array referent
        putInt(out, p + 20, 0); // array MaxCount
        putInt(out, p + 24, 0xffffffff); // PreferedMaximumLength
        putInt(out, p + 28, 1); // ResumeHandle referent
        putInt(out, p + 32, 0); // ResumeHandle value
        return out;
    }

    static void checkBindAck(byte[] pdu) throws IOException {
        if (pdu.length < 16 || pdu[0] != 5) throw new IOException("SMB 服务器响应异常");
        int ptype = pdu[2] & 0xff;
        if (ptype == 13) throw new IOException("服务器拒绝枚举共享");
        if (ptype == 3) throw dceFault(pdu);
        if (ptype != 12 || pdu.length < 44) throw new IOException("SMB 服务器响应异常");
        int off = (26 + getShort(pdu, 24) + 3) & ~3;
        if (off + 6 > pdu.length || (pdu[off] & 0xff) < 1) throw new IOException("服务器不支持枚举共享");
        if (getShort(pdu, off + 4) != 0) throw new IOException("服务器不支持枚举共享");
    }

    private static IOException dceFault(byte[] pdu) {
        if (pdu.length >= 28) {
            int status = getInt(pdu, 24);
            if (status == 5 || status == 0xC0000022) return new IOException("没有权限枚举共享");
        }
        return new IOException("服务器拒绝枚举共享");
    }

    // Parses a complete NetrShareEnumResponse stub (Level 1): fixed struct + LPWSTR referents.
    static List<Share> parseShares(byte[] stub) throws IOException {
        if (stub.length < 24) throw new IOException("SMB 服务器响应异常");
        if (getInt(stub, 0) != 1 || getInt(stub, 4) != 1) throw new IOException("无法解析共享列表");
        int entriesRead = getInt(stub, 12);
        int maxCount = getInt(stub, 20);
        if (entriesRead < 0 || maxCount < 0 || maxCount > 4096) throw new IOException("SMB 服务器响应异常");
        int p = 24 + maxCount * 12;
        if (p > stub.length) throw new IOException("SMB 服务器响应异常");
        int count = Math.min(entriesRead, maxCount);
        Cursor cur = new Cursor();
        cur.p = p;
        List<Share> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int base = 24 + i * 12;
            int nameRef = getInt(stub, base);
            int type = getInt(stub, base + 4);
            int remarkRef = getInt(stub, base + 8);
            String name = nameRef == 0 ? "" : readLpwstr(stub, cur);
            String remark = remarkRef == 0 ? "" : readLpwstr(stub, cur);
            if (!name.isEmpty()) out.add(new Share(name, type, remark));
        }
        return out;
    }

    private static final class Cursor { int p; }

    private static String readLpwstr(byte[] b, Cursor c) throws IOException {
        int p = c.p;
        if (p + 12 > b.length) throw new IOException("SMB 服务器响应异常");
        int actual = getInt(b, p + 8);
        long bytes = (long) actual * 2;
        if (actual < 0 || p + 12 + bytes > b.length) throw new IOException("SMB 服务器响应异常");
        String s = new String(b, p + 12, (int) bytes, StandardCharsets.UTF_16LE);
        int z = s.indexOf('\0');
        if (z >= 0) s = s.substring(0, z);
        c.p = (int) ((p + 12 + bytes + 3) & ~3L);
        return s;
    }

    // ---- high-level operations ----

    public List<RemoteEntry> listDir(String relPath) throws IOException {
        return listFull(fullPath(relPath), RemoteEntry.normalizeRel(relPath));
    }

    private List<RemoteEntry> listFull(String full, String relPrefix) throws IOException {
        Resp r = createReq(full, DIR_ACCESS, FILE_OPEN, OPT_DIRECTORY, 0);
        if (r.status == STATUS_NOT_A_DIRECTORY || r.status == STATUS_FILE_IS_A_DIRECTORY) throw new IOException("这不是文件夹");
        if (r.status != STATUS_SUCCESS) throw openError(r.status, false);
        byte[] fid = fileId(r, null, null);
        List<RemoteEntry> out = new ArrayList<>();
        try {
            byte[] pattern = SmbCrypto.utf16("*");
            boolean restart = true;
            while (true) {
                ByteBuffer b = ByteBuffer.allocate(32 + pattern.length).order(ByteOrder.LITTLE_ENDIAN);
                b.putShort(0, (short) 33);
                b.put(2, (byte) 1); // FileDirectoryInformation
                b.put(3, (byte) (restart ? 1 : 0)); // SMB2_RESTART_SCANS
                b.putInt(4, 0);
                b.position(8);
                b.put(fid);
                b.putShort(24, (short) (64 + 32));
                b.putShort(26, (short) pattern.length);
                b.putInt(28, QUERY_BUFFER);
                b.position(32);
                b.put(pattern);
                Resp q = call(CMD_QUERY_DIRECTORY, b.array(), signOutgoing());
                if (q.status == STATUS_NO_MORE_FILES || q.status == STATUS_NO_SUCH_FILE) break;
                if (q.status == 0xC000000D) throw new IOException("这不是文件夹"); // INVALID_PARAMETER on a non-directory handle (Samba/impacket)
                if (q.status != STATUS_SUCCESS && q.status != STATUS_BUFFER_OVERFLOW) throw statusError(q.status, "无法读取共享目录");
                restart = false;
                if (q.body.length < 8) break;
                int bufStart = getShort(q.body, 2) - 64;
                int bufLen = getInt(q.body, 4);
                if (bufStart < 0 || bufLen < 0 || bufStart + bufLen > q.body.length) throw new IOException("SMB 服务器响应异常");
                int p = 0;
                boolean progress = false;
                while (p + 64 <= bufLen) {
                    int base = bufStart + p;
                    int next = getInt(q.body, base);
                    long mtime = SmbCrypto.filetimeToMillis(getLong(q.body, base + 24));
                    long endOfFile = getLong(q.body, base + 40);
                    int attrs = getInt(q.body, base + 56);
                    int nameLen = getInt(q.body, base + 60);
                    if (nameLen < 0 || p + 64 + nameLen > bufLen) break;
                    String name = new String(q.body, base + 64, nameLen, StandardCharsets.UTF_16LE);
                    if (!name.isEmpty() && !".".equals(name) && !"..".equals(name)) {
                        boolean folder = (attrs & ATTR_DIRECTORY) != 0;
                        out.add(new RemoteEntry(name, RemoteEntry.join(relPrefix, name), folder, folder ? 0 : endOfFile, mtime, ""));
                        progress = true;
                    }
                    if (next <= 0) break;
                    p += next;
                }
                if (!progress && bufLen == 0) break;
            }
        } finally {
            closeQuietly(fid);
        }
        return out;
    }

    private static IOException openError(int status, boolean forDirectory) {
        if (status == STATUS_OBJECT_NAME_NOT_FOUND || status == STATUS_NO_SUCH_FILE || status == STATUS_OBJECT_PATH_NOT_FOUND) {
            return new IOException("目录或文件不存在");
        }
        if (status == STATUS_FILE_IS_A_DIRECTORY || status == STATUS_NOT_A_DIRECTORY) {
            return new IOException(forDirectory ? "这不是文件夹" : "无法读取文件夹");
        }
        return statusError(status, "无法打开文件");
    }

    private Attr stat(String full) throws IOException {
        Resp r = createReq(full, FILE_READ_ATTRIBUTES, FILE_OPEN, 0, 0);
        if (r.status != STATUS_SUCCESS) throw openError(r.status, false);
        long[] size = new long[1];
        int[] attrs = new int[1];
        byte[] fid = fileId(r, size, attrs);
        closeQuietly(fid);
        Attr a = new Attr();
        a.folder = (attrs[0] & ATTR_DIRECTORY) != 0;
        a.size = size[0];
        return a;
    }

    /** Sequential random-access reader over one open SMB handle; owns this connection and closes it on close(). */
    static final class RangeReader implements Closeable {
        private final SmbClient client;
        private final byte[] fid;
        private final long length;
        private boolean closed;

        RangeReader(SmbClient client, byte[] fid, long length) {
            this.client = client; this.fid = fid; this.length = length;
        }

        byte[] read(long off, int len) throws IOException {
            if (closed) throw new IOException("流已关闭");
            if (len <= 0) return new byte[0];
            if (off < 0 || off + len > length) throw new IOException("读取失败");
            byte[] out = new byte[len];
            int done = 0;
            while (done < len) {
                byte[] chunk = client.readChunk(fid, off + done, Math.min(len - done, CHUNK));
                if (chunk.length == 0) throw new IOException("读取失败");
                int n = Math.min(chunk.length, len - done);
                System.arraycopy(chunk, 0, out, done, n);
                done += n;
            }
            return out;
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            client.closeQuietly(fid);
            client.close();
        }
    }

    RangeReader openRangeReader(String relPath) throws IOException {
        Resp r = createReq(fullPath(relPath), READ_ACCESS, FILE_OPEN, OPT_NON_DIRECTORY, 0);
        if (r.status != STATUS_SUCCESS) throw openError(r.status, false);
        long[] size = new long[1];
        byte[] fid = fileId(r, size, null);
        return new RangeReader(this, fid, size[0]);
    }

    /** Opens a file for streaming; the returned Stream owns this connection and closes it on close(). */
    public Stream open(String relPath, String range) throws IOException {
        Resp r = createReq(fullPath(relPath), READ_ACCESS, FILE_OPEN, OPT_NON_DIRECTORY, 0);
        if (r.status != STATUS_SUCCESS) throw openError(r.status, false);
        long[] size = new long[1];
        byte[] fid = fileId(r, size, null);
        long total = size[0];
        Map<String, String> headers = new LinkedHashMap<>();
        boolean ranged = range != null && !range.isEmpty();
        long start = 0, end = total - 1;
        int status = 200;
        if (ranged) {
            long[] rg = parseRange(range, total);
            if (rg == null) {
                closeQuietly(fid);
                close();
                headers.put("content-range", "bytes */" + total);
                headers.put("content-length", "0");
                return new Stream(416, headers, new ByteArrayInputStream(new byte[0]));
            }
            start = rg[0];
            end = rg[1];
            status = 206;
            headers.put("content-range", "bytes " + start + "-" + end + "/" + total);
        }
        long length = total == 0 ? 0 : end - start + 1;
        headers.put("content-length", String.valueOf(length));
        if (length == 0) {
            closeQuietly(fid);
            close();
            return new Stream(status, headers, new ByteArrayInputStream(new byte[0]));
        }
        return new Stream(status, headers, new ReadBody(fid, start, length));
    }

    private static long[] parseRange(String range, long size) {
        String s = range.trim();
        if (!s.regionMatches(true, 0, "bytes=", 0, 6) || size <= 0) return null;
        s = s.substring(6).trim();
        int comma = s.indexOf(',');
        if (comma >= 0) s = s.substring(0, comma).trim();
        int dash = s.indexOf('-');
        if (dash < 0) return null;
        try {
            String a = s.substring(0, dash).trim();
            String b = s.substring(dash + 1).trim();
            long start, end;
            if (a.isEmpty()) {
                long suffix = Long.parseLong(b);
                if (suffix <= 0) return null;
                start = Math.max(0, size - suffix);
                end = size - 1;
            } else {
                start = Long.parseLong(a);
                if (start < 0 || start >= size) return null;
                if (b.isEmpty()) {
                    end = size - 1;
                } else {
                    end = Math.min(Long.parseLong(b), size - 1);
                    if (end < start) return null;
                }
            }
            return new long[]{start, end};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private final class ReadBody extends InputStream {
        private final byte[] fid;
        private long offset;
        private long remaining;
        private byte[] buf = new byte[0];
        private int pos;
        private boolean eof;
        private boolean bodyClosed;

        ReadBody(byte[] fid, long offset, long length) {
            this.fid = fid;
            this.offset = offset;
            this.remaining = length;
        }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xff;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (bodyClosed) throw new IOException("流已关闭");
            if (pos >= buf.length) {
                if (eof || remaining <= 0) return -1;
                try {
                    buf = readChunk(fid, offset, (int) Math.min(CHUNK, remaining));
                } catch (IOException e) {
                    close();
                    throw e;
                }
                pos = 0;
                if (buf.length == 0) {
                    eof = true;
                    return -1;
                }
                offset += buf.length;
                remaining -= buf.length;
            }
            int n = Math.min(len, buf.length - pos);
            System.arraycopy(buf, pos, b, off, n);
            pos += n;
            return n;
        }

        @Override public int available() {
            return (int) Math.min(Integer.MAX_VALUE, (buf.length - pos) + Math.max(0, remaining));
        }

        @Override public void close() {
            if (bodyClosed) return;
            bodyClosed = true;
            closeQuietly(fid);
            SmbClient.this.close();
        }
    }

    public void download(String relPath, OutputStream outStream, Progress progress) throws IOException {
        try (Stream s = open(relPath, null)) {
            if (s.status != 200) throw new IOException("无法读取文件");
            long total = parseLong(s.headers.get("content-length"), -1);
            byte[] buf = new byte[CHUNK];
            long done = 0;
            for (int n; (n = s.body.read(buf)) != -1; ) {
                outStream.write(buf, 0, n);
                done += n;
                if (progress != null) progress.onProgress(done, total);
            }
            outStream.flush();
        }
    }

    public void upload(String relPath, File file, Progress progress) throws IOException {
        Resp r = createReq(fullPath(relPath), WRITE_ACCESS, FILE_OVERWRITE_IF, OPT_NON_DIRECTORY, ATTR_NORMAL);
        if (r.status == STATUS_FILE_IS_A_DIRECTORY || r.status == STATUS_NOT_A_DIRECTORY) throw new IOException("同名目录已存在，无法覆盖");
        if (r.status == STATUS_SHARING_VIOLATION) throw new IOException("文件正在被其他程序使用，请稍后重试");
        if (r.status != STATUS_SUCCESS) throw statusError(r.status, "上传失败");
        byte[] fid = fileId(r, null, null);
        long total = file.length();
        if (progress != null) progress.onProgress(0, total);
        try (InputStream fin = new FileInputStream(file)) {
            byte[] buf = new byte[CHUNK];
            long offset = 0;
            int n;
            while ((n = fin.read(buf)) > 0) {
                writeChunk(fid, offset, buf, n);
                offset += n;
                if (progress != null) progress.onProgress(offset, total);
            }
        } catch (IOException e) {
            closeQuietly(fid);
            throw e;
        }
        closeHandle(fid);
    }

    public void mkdir(String relPath) throws IOException {
        Resp r = createReq(fullPath(relPath), DIR_ACCESS, FILE_CREATE, OPT_DIRECTORY, ATTR_DIRECTORY);
        if (r.status == STATUS_OBJECT_NAME_COLLISION) throw new IOException("同名目录或文件已存在");
        if (r.status == STATUS_OBJECT_PATH_NOT_FOUND) throw new IOException("父目录不存在");
        if (r.status != STATUS_SUCCESS) throw statusError(r.status, "无法创建文件夹");
        closeQuietly(fileId(r, null, null));
    }

    public void move(String fromRel, String toRel) throws IOException {
        String fullFrom = fullPath(fromRel);
        String fullTo = fullPath(toRel);
        if (fullFrom.equals(fullTo)) return;
        Resp r = createReq(fullFrom, DELETE_ACCESS, FILE_OPEN, 0, 0);
        if (r.status != STATUS_SUCCESS) throw openError(r.status, false);
        byte[] fid = fileId(r, null, null);
        try {
            byte[] name = SmbCrypto.utf16(fullTo);
            ByteBuffer info = ByteBuffer.allocate(20 + name.length).order(ByteOrder.LITTLE_ENDIAN);
            info.put(0, (byte) 0); // ReplaceIfExists = false, like WebDAV Overwrite: F
            info.putLong(8, 0);
            info.putInt(16, name.length);
            info.position(20);
            info.put(name);
            Resp s = setInfo(fid, FILE_RENAME_INFO, info.array());
            if (s.status == STATUS_OBJECT_NAME_COLLISION) throw new IOException("目标位置已有同名文件，未覆盖");
            if (s.status == STATUS_OBJECT_PATH_NOT_FOUND) throw new IOException("目标位置冲突或父目录不存在");
            if (s.status != STATUS_SUCCESS) throw statusError(s.status, "SMB 移动失败");
        } finally {
            closeQuietly(fid);
        }
    }

    public void copy(String fromRel, String toRel) throws IOException {
        String fullFrom = fullPath(fromRel);
        String fullTo = fullPath(toRel);
        if (fullFrom.equals(fullTo)) return;
        Attr a = stat(fullFrom);
        if (a.folder) copyDir(fullFrom, fullTo);
        else copyFile(fullFrom, fullTo, a.size);
    }

    private void copyFile(String fullFrom, String fullTo, long size) throws IOException {
        Resp sr = createReq(fullFrom, READ_ACCESS, FILE_OPEN, OPT_NON_DIRECTORY, 0);
        if (sr.status != STATUS_SUCCESS) throw openError(sr.status, false);
        byte[] srcFid = fileId(sr, null, null);
        byte[] dstFid = null;
        try {
            Resp dr = createReq(fullTo, WRITE_ACCESS, FILE_CREATE, OPT_NON_DIRECTORY, ATTR_NORMAL);
            if (dr.status == STATUS_OBJECT_NAME_COLLISION) throw new IOException("目标位置已有同名文件，未覆盖");
            if (dr.status == STATUS_OBJECT_PATH_NOT_FOUND) throw new IOException("目标位置冲突或父目录不存在");
            if (dr.status != STATUS_SUCCESS) throw statusError(dr.status, "SMB 复制失败");
            dstFid = fileId(dr, null, null);
            long offset = 0;
            while (offset < size) {
                int want = (int) Math.min(CHUNK, size - offset);
                byte[] chunk = readChunk(srcFid, offset, want);
                if (chunk.length == 0) throw new IOException("读取源文件时提前结束");
                writeChunk(dstFid, offset, chunk, chunk.length);
                offset += chunk.length;
            }
        } finally {
            if (dstFid != null) closeQuietly(dstFid);
            closeQuietly(srcFid);
        }
    }

    private void copyDir(String fullFrom, String fullTo) throws IOException {
        Resp dr = createReq(fullTo, DIR_ACCESS, FILE_CREATE, OPT_DIRECTORY, ATTR_DIRECTORY);
        if (dr.status == STATUS_OBJECT_NAME_COLLISION) throw new IOException("目标位置已有同名文件，未覆盖");
        if (dr.status == STATUS_OBJECT_PATH_NOT_FOUND) throw new IOException("目标位置冲突或父目录不存在");
        if (dr.status != STATUS_SUCCESS) throw statusError(dr.status, "SMB 复制失败");
        closeQuietly(fileId(dr, null, null));
        for (RemoteEntry e : listFull(fullFrom, "")) {
            String src = fullFrom + "\\" + e.name;
            String dst = fullTo + "\\" + e.name;
            if (e.folder) copyDir(src, dst);
            else copyFile(src, dst, e.size);
        }
    }

    public void delete(String relPath) throws IOException {
        deleteFull(fullPath(relPath));
    }

    private void deleteFull(String full) throws IOException {
        Attr a = stat(full);
        if (a.folder) {
            for (RemoteEntry e : listFull(full, "")) deleteFull(full + "\\" + e.name);
        }
        Resp r = createReq(full, DELETE_ACCESS, FILE_OPEN, a.folder ? OPT_DIRECTORY : OPT_NON_DIRECTORY, 0);
        if (r.status == STATUS_DIRECTORY_NOT_EMPTY) throw new IOException("文件夹不为空");
        if (r.status != STATUS_SUCCESS) throw statusError(r.status, "SMB 删除失败");
        byte[] fid = fileId(r, null, null);
        try {
            ByteBuffer info = ByteBuffer.allocate(1).order(ByteOrder.LITTLE_ENDIAN);
            info.put(0, (byte) 1); // DeletePending
            Resp s = setInfo(fid, FILE_DISPOSITION_INFO, info.array());
            if (s.status != STATUS_SUCCESS) throw statusError(s.status, "SMB 删除失败");
        } finally {
            closeQuietly(fid);
        }
    }

    // ---- small utils ----

    private static long parseLong(String s, long fallback) {
        if (s == null) return fallback;
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    private static void putShort(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) v; b[off + 1] = (byte) (v >>> 8); b[off + 2] = (byte) (v >>> 16); b[off + 3] = (byte) (v >>> 24);
    }

    private static void putLong(byte[] b, int off, long v) {
        for (int i = 0; i < 8; i++) b[off + i] = (byte) (v >>> (8 * i));
    }

    private static int getShort(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8);
    }

    private static int getInt(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8) | ((b[off + 2] & 0xff) << 16) | ((b[off + 3] & 0xff) << 24);
    }

    private static long getLong(byte[] b, int off) {
        return (getInt(b, off) & 0xffffffffL) | ((long) getInt(b, off + 4) << 32);
    }

    private static IOException statusError(int status, String action) {
        switch (status) {
            case STATUS_LOGON_FAILURE:
            case STATUS_WRONG_PASSWORD:
                return new IOException("SMB 账号或密码错误，请检查凭据");
            case STATUS_ACCOUNT_RESTRICTION:
            case STATUS_ACCOUNT_DISABLED:
                return new IOException("SMB 账号被限制或已停用");
            case STATUS_ACCESS_DENIED:
                return new IOException("没有访问权限（请检查账号权限或共享设置）");
            case STATUS_BAD_NETWORK_NAME:
                return new IOException("共享不存在或无权访问");
            case STATUS_OBJECT_NAME_NOT_FOUND:
            case STATUS_NO_SUCH_FILE:
            case STATUS_OBJECT_PATH_NOT_FOUND:
                return new IOException("目录或文件不存在");
            case STATUS_OBJECT_NAME_COLLISION:
                return new IOException("同名文件或目录已存在");
            case STATUS_SHARING_VIOLATION:
                return new IOException("文件正在被其他程序使用，请稍后重试");
            case STATUS_FILE_IS_A_DIRECTORY:
            case STATUS_NOT_A_DIRECTORY:
                return new IOException("这不是文件夹");
            case STATUS_DIRECTORY_NOT_EMPTY:
                return new IOException("文件夹不为空");
            case STATUS_NOT_SUPPORTED:
                return new IOException("服务器不支持此操作");
            default:
                return new IOException(action + "（SMB 状态 0x" + Integer.toHexString(status).toUpperCase(Locale.ROOT) + "）");
        }
    }
}
