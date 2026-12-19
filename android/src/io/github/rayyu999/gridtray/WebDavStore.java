package io.github.rayyu999.gridtray;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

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
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Dependency-free RFC 4918 WebDAV client over HTTP/1.1 + system TLS.
 * Supports PROPFIND, MKCOL, MOVE (Overwrite: F), COPY (Overwrite: F), PUT, GET with Range,
 * DELETE, Basic and Digest authentication, chunked responses, and UTF-8 paths.
 * Adapted from photo-desk's WebDavStore.
 */
final class WebDavStore {
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final byte[] PROPFIND_BODY = (
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
        "<d:propfind xmlns:d=\"DAV:\"><d:prop>" +
        "<d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:getetag/><d:displayname/>" +
        "</d:prop></d:propfind>"
    ).getBytes(StandardCharsets.UTF_8);

    interface Progress {
        void onProgress(long done, long total);
    }

    private interface Payload {
        long length();
        boolean replayable();
        void write(OutputStream out, Progress progress) throws IOException;
    }

    private static Payload bytes(final byte[] body) {
        if (body == null) return null;
        return new Payload() {
            @Override public long length() { return body.length; }
            @Override public boolean replayable() { return true; }
            @Override public void write(OutputStream out, Progress progress) throws IOException { out.write(body); }
        };
    }

    private static Payload filePayload(final File file) {
        return new Payload() {
            @Override public long length() { return file.length(); }
            @Override public boolean replayable() { return true; }
            @Override public void write(OutputStream out, Progress progress) throws IOException {
                long total = file.length();
                if (progress != null) progress.onProgress(0, total);
                try (InputStream in = new FileInputStream(file)) {
                    byte[] buf = new byte[65536];
                    long done = 0;
                    for (int n; (n = in.read(buf)) != -1; ) {
                        out.write(buf, 0, n);
                        done += n;
                        if (progress != null) progress.onProgress(done, total);
                    }
                }
            }
        };
    }

    private static final class Response {
        final int status;
        final Map<String, String> headers;
        final InputStream body;
        final Socket socket;

        Response(int status, Map<String, String> headers, InputStream body, Socket socket) {
            this.status = status;
            this.headers = headers;
            this.body = body;
            this.socket = socket;
        }

        byte[] readAll(int maxBytes) throws IOException {
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int total = 0;
                for (int n; (n = body.read(buf)) != -1; ) {
                    total += n;
                    if (total > maxBytes) throw new IOException("WebDAV 响应过大");
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            } finally {
                closeQuietly();
            }
        }

        void closeQuietly() {
            try { body.close(); } catch (Exception ignored) { }
            try { socket.close(); } catch (Exception ignored) { }
        }
    }

    /** Streaming GET body; caller must close. */
    static final class Stream implements Closeable {
        final int status;
        final Map<String, String> headers;
        final InputStream body;

        Stream(Response r) {
            this(r.status, r.headers, r.body);
        }

        Stream(int status, Map<String, String> headers, InputStream body) {
            this.status = status;
            this.headers = headers;
            this.body = body;
        }

        @Override public void close() {
            try { body.close(); } catch (Exception ignored) { }
        }
    }

    private static String encodeSegment(String segment) {
        byte[] bytes = segment.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            int c = b & 0xFF;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '.' || c == '_' || c == '~') {
                sb.append((char) c);
            } else {
                sb.append('%');
                sb.append(Character.toUpperCase(Character.forDigit((c >>> 4) & 0xF, 16)));
                sb.append(Character.toUpperCase(Character.forDigit(c & 0xF, 16)));
            }
        }
        return sb.toString();
    }

    static String buildUrl(CredentialStore.Server server, String relPath, boolean trailingSlash) {
        String base = server.baseUrl;
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String norm = RemoteEntry.normalizeRel(relPath);
        StringBuilder url = new StringBuilder(base);
        if (!norm.isEmpty()) {
            for (String seg : norm.split("/")) {
                if (!seg.isEmpty()) url.append('/').append(encodeSegment(seg));
            }
        }
        if (trailingSlash) url.append('/');
        return url.toString();
    }

    private static String decodePath(String rawPath) {
        if (rawPath == null) return "";
        try {
            // Preserve '+' literally (URLDecoder turns '+' into space).
            return URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return rawPath;
        }
    }

    private static String normalizeHrefPath(String href) {
        if (href == null) return "";
        String p = href.trim();
        if (p.startsWith("http://") || p.startsWith("https://")) {
            try { p = URI.create(p).getRawPath(); } catch (Exception ignored) { }
        }
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        p = decodePath(p);
        while (p.startsWith("/")) p = p.substring(1);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    private Response send(CredentialStore.Server server, String method, String urlStr,
                          Map<String, String> extraHeaders, byte[] body) throws IOException {
        return send(server, method, urlStr, extraHeaders, bytes(body));
    }

    private Response send(CredentialStore.Server server, String method, String urlStr,
                          Map<String, String> extraHeaders, Payload payload) throws IOException {
        String authHeader = (!server.username.isEmpty() || !server.password.isEmpty())
            ? basicAuth(server.username, server.password) : null;
        Response resp = executeWithRedirects(method, urlStr, extraHeaders, payload, authHeader, 0);
        if (resp.status == 401 && (!server.username.isEmpty() || !server.password.isEmpty())) {
            String challenge = resp.headers.get("www-authenticate");
            resp.closeQuietly();
            if (challenge != null && challenge.toLowerCase(Locale.ROOT).startsWith("digest ")
                    && (payload == null || payload.replayable())) {
                URI uri = URI.create(urlStr);
                String target = uri.getRawPath();
                if (target == null || target.isEmpty()) target = "/";
                if (uri.getRawQuery() != null) target += "?" + uri.getRawQuery();
                String digestAuth = buildDigestAuth(challenge, method, target, server.username, server.password);
                if (digestAuth != null) {
                    return executeWithRedirects(method, urlStr, extraHeaders, payload, digestAuth, 0);
                }
            }
            throw new IOException("WebDAV 账号或密码错误，请检查凭据");
        }
        return resp;
    }

    private Response executeWithRedirects(String method, String urlStr, Map<String, String> extraHeaders,
                                          Payload payload, String authHeader, int depth) throws IOException {
        if (depth > 4) throw new IOException("WebDAV 重定向次数过多");
        URI uri;
        try { uri = URI.create(urlStr); }
        catch (Exception e) { throw new IOException("WebDAV 地址无效"); }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        boolean https = "https".equals(scheme);
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : (https ? 443 : 80);
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();

        Socket socket = openSocket(host, port, https);
        try {
            OutputStream out = socket.getOutputStream();
            StringBuilder req = new StringBuilder();
            req.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            boolean defaultPort = (https && port == 443) || (!https && port == 80);
            req.append("Host: ").append(host).append(defaultPort ? "" : ":" + port).append("\r\n");
            req.append("User-Agent: GridTray-Android\r\n");
            req.append("Connection: close\r\n");
            if (authHeader != null) req.append("Authorization: ").append(authHeader).append("\r\n");
            if (extraHeaders != null) {
                for (Map.Entry<String, String> h : extraHeaders.entrySet()) {
                    req.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
                }
            }
            if (payload != null) {
                req.append("Content-Length: ").append(payload.length()).append("\r\n");
            } else if ("PROPFIND".equals(method) || "PUT".equals(method) || "POST".equals(method)) {
                req.append("Content-Length: 0\r\n");
            }
            req.append("\r\n");
            out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (payload != null) payload.write(out, null);
            out.flush();

            BufferedInputStream in = new BufferedInputStream(socket.getInputStream(), 16384);
            String statusLine = readLine(in);
            if (statusLine == null || !statusLine.startsWith("HTTP/")) {
                throw new IOException("WebDAV 服务器响应无效");
            }
            String[] parts = statusLine.split(" ");
            int status = parts.length >= 2 ? Integer.parseInt(parts[1]) : 0;
            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        line.substring(colon + 1).trim());
                }
            }
            if ((status == 301 || status == 302 || status == 307 || status == 308) && headers.containsKey("location")) {
                String loc = headers.get("location");
                try { socket.close(); } catch (Exception ignored) { }
                URI resolved = uri.resolve(loc);
                // Never forward credentials to a different host or downgrade https -> http.
                boolean sameOrigin = host.equalsIgnoreCase(resolved.getHost())
                    && (port == (resolved.getPort() > 0 ? resolved.getPort() : ("https".equalsIgnoreCase(resolved.getScheme()) ? 443 : 80)))
                    && (!https || "https".equalsIgnoreCase(resolved.getScheme()));
                return executeWithRedirects(method, resolved.toString(), extraHeaders, payload,
                    sameOrigin ? authHeader : null, depth + 1);
            }
            InputStream bodyStream = wrapBodyStream(in, socket, status, method, headers);
            return new Response(status, headers, bodyStream, socket);
        } catch (IOException e) {
            try { socket.close(); } catch (Exception ignored) { }
            throw e;
        }
    }

    private static Socket openSocket(String host, int port, boolean https) throws IOException {
        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            raw.setSoTimeout(READ_TIMEOUT_MS);
            if (!https) return raw;
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ssl = (SSLSocket) factory.createSocket(raw, host, port, true);
            ssl.setSoTimeout(READ_TIMEOUT_MS);
            ssl.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.getSession())) {
                try { ssl.close(); } catch (Exception ignored) { }
                throw new SSLHandshakeException("服务器证书域名不匹配");
            }
            return ssl;
        } catch (SSLHandshakeException e) {
            try { raw.close(); } catch (Exception ignored) { }
            throw new IOException("HTTPS 证书校验失败，请检查服务器证书或局域网地址");
        } catch (IOException e) {
            try { raw.close(); } catch (Exception ignored) { }
            String m = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
            if (m.contains("timed out")) throw new IOException("连接 WebDAV 超时，请检查地址和网络");
            throw new IOException("无法连接 WebDAV 服务器：" + (e.getMessage() == null ? "请检查网络" : e.getMessage()), e);
        }
    }

    private static InputStream wrapBodyStream(BufferedInputStream in, Socket socket, int status,
                                              String method, Map<String, String> headers) {
        if ("HEAD".equals(method) || status == 204 || status == 304) {
            return new ByteArrayInputStream(new byte[0]) {
                @Override public void close() { try { socket.close(); } catch (Exception ignored) { } }
            };
        }
        String te = headers.get("transfer-encoding");
        if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
            return new ChunkedInputStream(in, socket);
        }
        String cl = headers.get("content-length");
        if (cl != null) {
            try {
                long len = Long.parseLong(cl.trim());
                return new FixedLengthInputStream(in, socket, len);
            } catch (NumberFormatException ignored) { }
        }
        return new InputStream() {
            @Override public int read() throws IOException { return in.read(); }
            @Override public int read(byte[] b, int off, int len) throws IOException { return in.read(b, off, len); }
            @Override public void close() throws IOException {
                try { in.close(); } finally { try { socket.close(); } catch (Exception ignored) { } }
            }
        };
    }

    private static final class FixedLengthInputStream extends InputStream {
        private final InputStream in;
        private final Socket socket;
        private long remaining;
        FixedLengthInputStream(InputStream in, Socket socket, long length) {
            this.in = in; this.socket = socket; this.remaining = Math.max(0, length);
        }
        @Override public int read() throws IOException {
            if (remaining <= 0) return -1;
            int b = in.read();
            if (b >= 0) remaining--;
            return b;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) return -1;
            int n = in.read(b, off, (int) Math.min(len, remaining));
            if (n > 0) remaining -= n;
            return n;
        }
        @Override public int available() {
            return (int) Math.min(remaining, Integer.MAX_VALUE);
        }
        @Override public void close() throws IOException {
            try { in.close(); } finally { try { socket.close(); } catch (Exception ignored) { } }
        }
    }

    private static final class ChunkedInputStream extends InputStream {
        private final BufferedInputStream in;
        private final Socket socket;
        private int chunkRem = 0;
        private boolean eof = false;
        ChunkedInputStream(BufferedInputStream in, Socket socket) { this.in = in; this.socket = socket; }
        private boolean nextChunk() throws IOException {
            if (eof) return false;
            String line;
            do {
                line = readLine(in);
                if (line == null) { eof = true; return false; }
            } while (line.isEmpty());
            int semi = line.indexOf(';');
            if (semi >= 0) line = line.substring(0, semi);
            chunkRem = Integer.parseInt(line.trim(), 16);
            if (chunkRem == 0) {
                eof = true;
                return false;
            }
            return true;
        }
        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : (one[0] & 0xFF);
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (eof) return -1;
            if (chunkRem == 0 && !nextChunk()) return -1;
            int n = in.read(b, off, Math.min(len, chunkRem));
            if (n < 0) throw new EOFException("Unexpected EOF in chunked stream");
            chunkRem -= n;
            return n;
        }
        @Override public void close() throws IOException {
            try { in.close(); } finally { try { socket.close(); } catch (Exception ignored) { } }
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
            if (buf.size() > 16384) throw new IOException("HTTP 头行过长");
        }
        if (b == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static String basicAuth(String user, String pass) {
        String token = Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8));
        return "Basic " + token;
    }

    private static String buildDigestAuth(String header, String method, String uri, String user, String pass) {
        Map<String, String> params = new HashMap<>();
        String body = header.substring(7);
        int i = 0, n = body.length();
        while (i < n) {
            while (i < n && (body.charAt(i) == ' ' || body.charAt(i) == ',')) i++;
            int eq = body.indexOf('=', i);
            if (eq < 0) break;
            String k = body.substring(i, eq).trim().toLowerCase(Locale.ROOT);
            i = eq + 1;
            String v;
            if (i < n && body.charAt(i) == '"') {
                int end = body.indexOf('"', ++i);
                if (end < 0) break;
                v = body.substring(i, end);
                i = end + 1;
            } else {
                int comma = body.indexOf(',', i);
                if (comma < 0) comma = n;
                v = body.substring(i, comma).trim();
                i = comma + 1;
            }
            params.put(k, v);
        }
        String realm = params.get("realm");
        String nonce = params.get("nonce");
        if (realm == null || nonce == null) return null;
        String alg = params.getOrDefault("algorithm", "MD5").toUpperCase(Locale.ROOT);
        String jcaAlg = alg.startsWith("SHA-256") ? "SHA-256" : "MD5";
        String qop = params.get("qop");
        boolean useAuthQop = qop != null && (qop.equals("auth") || qop.contains("auth"));
        String cnonce = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String nc = "00000001";
        try {
            String ha1 = hashHex(jcaAlg, user + ":" + realm + ":" + pass);
            String ha2 = hashHex(jcaAlg, method + ":" + uri);
            String respHash = useAuthQop
                ? hashHex(jcaAlg, ha1 + ":" + nonce + ":" + nc + ":" + cnonce + ":auth:" + ha2)
                : hashHex(jcaAlg, ha1 + ":" + nonce + ":" + ha2);
            StringBuilder sb = new StringBuilder("Digest ");
            sb.append("username=\"").append(user).append("\", realm=\"").append(realm)
              .append("\", nonce=\"").append(nonce).append("\", uri=\"").append(uri)
              .append("\", response=\"").append(respHash).append("\"");
            if (params.containsKey("opaque")) sb.append(", opaque=\"").append(params.get("opaque")).append("\"");
            if (params.containsKey("algorithm")) sb.append(", algorithm=").append(alg);
            if (useAuthQop) sb.append(", qop=auth, nc=").append(nc).append(", cnonce=\"").append(cnonce).append("\"");
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String hashHex(String alg, String text) throws Exception {
        MessageDigest md = MessageDigest.getInstance(alg);
        return hex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static IOException statusError(int status, String fallback) {
        if (status == 401) return new IOException("WebDAV 账号或密码错误，请检查凭据");
        if (status == 403) return new IOException("没有访问该 WebDAV 目录的权限");
        if (status == 404) return new IOException("WebDAV 目录或文件不存在");
        if (status == 405) return new IOException("服务器不支持此 WebDAV 操作");
        if (status == 409) return new IOException("目标位置冲突或父目录不存在");
        if (status == 412) return new IOException("目标位置已有同名文件，未覆盖");
        if (status == 423) return new IOException("文件被服务器锁定，请稍后重试");
        if (status == 507) return new IOException("WebDAV 服务器空间不足");
        return new IOException(fallback + "（HTTP " + status + "）");
    }

    List<RemoteEntry> listDir(CredentialStore.Server server, String relPath) throws IOException {
        String norm = RemoteEntry.normalizeRel(relPath);
        String url = buildUrl(server, norm, true);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Depth", "1");
        h.put("Content-Type", "application/xml; charset=utf-8");
        Response r = send(server, "PROPFIND", url, h, PROPFIND_BODY);
        if (r.status != 207) {
            int code = r.status;
            r.closeQuietly();
            throw statusError(code, "无法读取 WebDAV 目录");
        }
        byte[] xml = r.readAll(8 * 1024 * 1024);
        String basePath = normalizeHrefPath(server.baseUrl);
        String selfPath = RemoteEntry.join(basePath, norm);
        return parsePropfind(xml, basePath, selfPath);
    }

    /** Streams a GET response. Server errors other than 2xx are thrown here. */
    Stream open(CredentialStore.Server server, String relPath, String range) throws IOException {
        String url = buildUrl(server, relPath, false);
        Map<String, String> h = range == null ? null : Collections.singletonMap("Range", range);
        Response r = send(server, "GET", url, h, (Payload) null);
        if (r.status != 200 && r.status != 206) {
            int code = r.status;
            r.closeQuietly();
            throw statusError(code, "无法读取 WebDAV 文件");
        }
        return new Stream(r);
    }

    /**
     * Sequential byte-range reader over one kept-alive HTTP connection (Basic auth only; fall back to open() otherwise).
     * shortcut: no redirect, Digest auth or chunked-body handling; such servers make read() fail and callers use a full GET.
     */
    static final class RangeReader implements Closeable {
        private final String host, path, auth;
        private final int port;
        private final boolean https;
        private Socket socket;
        private BufferedInputStream in;
        private boolean unsupported;

        RangeReader(CredentialStore.Server server, String relPath) throws IOException {
            URI uri;
            try { uri = URI.create(buildUrl(server, relPath, false)); }
            catch (Exception e) { throw new IOException("WebDAV 地址无效"); }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            https = "https".equals(scheme);
            if (!https && !"http".equals(scheme)) throw new IOException("WebDAV 地址无效");
            host = uri.getHost();
            if (host == null) throw new IOException("WebDAV 地址无效");
            port = uri.getPort() > 0 ? uri.getPort() : (https ? 443 : 80);
            String p = uri.getRawPath();
            if (p == null || p.isEmpty()) p = "/";
            if (uri.getRawQuery() != null) p += "?" + uri.getRawQuery();
            path = p;
            auth = (!server.username.isEmpty() || !server.password.isEmpty())
                ? basicAuth(server.username, server.password) : null;
        }

        byte[] read(long off, int len) throws IOException {
            if (len <= 0) return new byte[0];
            if (unsupported) throw new IOException("服务器不支持分段读取");
            for (int attempt = 0; ; attempt++) {
                try {
                    return request(off, len);
                } catch (RangeUnsupported e) {
                    unsupported = true;
                    close();
                    throw new IOException("服务器不支持分段读取");
                } catch (IOException e) {
                    close();
                    if (attempt >= 1) throw e;
                }
            }
        }

        private byte[] request(long off, int len) throws IOException {
            if (socket == null || socket.isClosed() || socket.isInputShutdown() || socket.isOutputShutdown()) {
                socket = openSocket(host, port, https);
                in = new BufferedInputStream(socket.getInputStream(), 16384);
            }
            StringBuilder req = new StringBuilder();
            req.append("GET ").append(path).append(" HTTP/1.1\r\n");
            boolean defaultPort = (https && port == 443) || (!https && port == 80);
            req.append("Host: ").append(host).append(defaultPort ? "" : ":" + port).append("\r\n");
            req.append("User-Agent: GridTray-Android\r\n");
            req.append("Connection: keep-alive\r\n");
            if (auth != null) req.append("Authorization: ").append(auth).append("\r\n");
            req.append("Range: bytes=").append(off).append('-').append(off + len - 1).append("\r\n\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            String statusLine = readLine(in);
            if (statusLine == null || !statusLine.startsWith("HTTP/")) throw new IOException("WebDAV 服务器响应无效");
            String[] parts = statusLine.split(" ");
            int status = parts.length >= 2 ? Integer.parseInt(parts[1]) : 0;
            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
            }
            String te = headers.get("transfer-encoding");
            String cl = headers.get("content-length");
            if (status != 206 || te != null || cl == null || !cl.trim().equals(String.valueOf(len))) throw new RangeUnsupported();
            String cr = headers.get("content-range");
            if (cr == null || !cr.trim().startsWith("bytes " + off + "-")) throw new RangeUnsupported();
            byte[] b = new byte[len];
            int o = 0;
            while (o < len) {
                int n = in.read(b, o, len - o);
                if (n < 0) throw new IOException("读取失败");
                o += n;
            }
            String conn = headers.get("connection");
            if (conn != null && conn.toLowerCase(Locale.ROOT).contains("close")) close();
            return b;
        }

        @Override public void close() {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
            try { if (socket != null) socket.close(); } catch (Exception ignored) { }
            in = null;
            socket = null;
        }
    }

    private static final class RangeUnsupported extends IOException {
        RangeUnsupported() { super("range unsupported"); }
    }

    static RangeReader rangeReader(CredentialStore.Server server, String relPath) throws IOException {
        return new RangeReader(server, relPath);
    }

    void download(CredentialStore.Server server, String relPath, OutputStream out, Progress progress) throws IOException {
        try (Stream s = open(server, relPath, null)) {
            long total = -1;
            try { total = Long.parseLong(s.headers.getOrDefault("content-length", "-1").trim()); }
            catch (NumberFormatException ignored) { }
            byte[] buf = new byte[65536];
            long done = 0;
            for (int n; (n = s.body.read(buf)) != -1; ) {
                out.write(buf, 0, n);
                done += n;
                if (progress != null) progress.onProgress(done, total);
            }
            out.flush();
        }
    }

    // shortcut: uploads are copied to a temp file first so PUT can be replayed on redirect/Digest retry; switch to direct streaming when upload speed matters.
    void upload(CredentialStore.Server server, String relPath, File file, Progress progress) throws IOException {
        String url = buildUrl(server, relPath, false);
        long total = file.length();
        Payload payload = filePayload(file);
        String authHeader = (!server.username.isEmpty() || !server.password.isEmpty())
            ? basicAuth(server.username, server.password) : null;
        long[] lastReport = {0};
        Progress throttled = progress == null ? null : (done, tot) -> {
            long now = System.currentTimeMillis();
            if (done == tot || now - lastReport[0] >= 150) {
                lastReport[0] = now;
                progress.onProgress(done, tot);
            }
        };
        Response r;
        // Write progress through a wrapper payload.
        Payload withProgress = new Payload() {
            @Override public long length() { return payload.length(); }
            @Override public boolean replayable() { return true; }
            @Override public void write(OutputStream out, Progress ignored) throws IOException { payload.write(out, throttled); }
        };
        try {
            r = executeWithRedirects("PUT", url, null, withProgress, authHeader, 0);
            if (r.status == 401 && authHeader != null) {
                String challenge = r.headers.get("www-authenticate");
                r.closeQuietly();
                if (challenge != null && challenge.toLowerCase(Locale.ROOT).startsWith("digest ")) {
                    URI uri = URI.create(url);
                    String target = uri.getRawPath();
                    if (target == null || target.isEmpty()) target = "/";
                    String digestAuth = buildDigestAuth(challenge, "PUT", target, server.username, server.password);
                    if (digestAuth != null) {
                        r = executeWithRedirects("PUT", url, null, withProgress, digestAuth, 0);
                    } else {
                        throw new IOException("WebDAV 账号或密码错误，请检查凭据");
                    }
                } else {
                    throw new IOException("WebDAV 账号或密码错误，请检查凭据");
                }
            }
        } catch (IOException e) {
            throw e;
        }
        int code = r.status;
        r.closeQuietly();
        if (code == 201 || code == 204 || code == 200) return;
        throw statusError(code, "上传失败");
    }

    void mkdir(CredentialStore.Server server, String relPath) throws IOException {
        String url = buildUrl(server, relPath, true);
        Response r = send(server, "MKCOL", url, null, (byte[]) null);
        int code = r.status;
        r.closeQuietly();
        if (code == 201 || code == 200 || code == 204) return;
        if (code == 405) throw new IOException("同名目录或文件已存在");
        throw statusError(code, "无法创建文件夹");
    }

    void move(CredentialStore.Server server, String fromRel, String toRel) throws IOException {
        String fromUrl = buildUrl(server, fromRel, false);
        String toUrl = buildUrl(server, toRel, false);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Destination", toUrl);
        h.put("Overwrite", "F");
        Response r = send(server, "MOVE", fromUrl, h, (byte[]) null);
        int code = r.status;
        r.closeQuietly();
        if (code == 201 || code == 204 || code == 200) return;
        if (code == 412) throw new IOException("目标位置已有同名文件，未覆盖");
        if (code == 403 || code == 405 || code == 502) {
            throw new IOException("此 WebDAV 服务不支持移动，原文件已保留");
        }
        throw statusError(code, "WebDAV 移动失败");
    }

    void copy(CredentialStore.Server server, String fromRel, String toRel) throws IOException {
        String fromUrl = buildUrl(server, fromRel, false);
        String toUrl = buildUrl(server, toRel, false);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Destination", toUrl);
        h.put("Overwrite", "F");
        Response r = send(server, "COPY", fromUrl, h, (byte[]) null);
        int code = r.status;
        r.closeQuietly();
        if (code == 201 || code == 204 || code == 200) return;
        if (code == 412) throw new IOException("目标位置已有同名文件，未覆盖");
        if (code == 403 || code == 405 || code == 502) {
            throw new IOException("此 WebDAV 服务不支持复制");
        }
        throw statusError(code, "WebDAV 复制失败");
    }

    void delete(CredentialStore.Server server, String relPath) throws IOException {
        String url = buildUrl(server, relPath, false);
        Response r = send(server, "DELETE", url, null, (byte[]) null);
        int code = r.status;
        r.closeQuietly();
        if (code == 200 || code == 204 || code == 202) return;
        throw statusError(code, "WebDAV 删除失败");
    }

    static List<RemoteEntry> parsePropfind(byte[] xml, String basePath, String selfPath) throws IOException {
        List<RemoteEntry> results = new ArrayList<>();
        try {
            XmlPullParserFactory f = XmlPullParserFactory.newInstance();
            f.setNamespaceAware(true);
            XmlPullParser p = f.newPullParser();
            p.setInput(new ByteArrayInputStream(xml), "UTF-8");
            boolean inResponse = false, inPropStat = false, okStatus = true, isCollection = false, psCollection = false;
            String href = "", displayName = "", etag = "", contentLength = "", lastModified = "";
            String psName = "", psEtag = "", psLen = "", psMtime = "", psStatus = "";
            String currentTag = null;
            int event = p.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String local = p.getName();
                    if ("response".equalsIgnoreCase(local)) {
                        inResponse = true;
                        href = ""; displayName = ""; etag = ""; contentLength = ""; lastModified = "";
                        isCollection = false;
                    } else if (inResponse && "propstat".equalsIgnoreCase(local)) {
                        inPropStat = true; okStatus = true; psCollection = false;
                        psName = ""; psEtag = ""; psLen = ""; psMtime = ""; psStatus = "";
                    } else if (inResponse && inPropStat && "collection".equalsIgnoreCase(local)) {
                        psCollection = true;
                    } else if (inResponse) {
                        currentTag = local;
                    }
                } else if (event == XmlPullParser.TEXT && currentTag != null && inResponse) {
                    String text = p.getText();
                    if (text != null) {
                        if ("href".equalsIgnoreCase(currentTag) && !inPropStat) href += text;
                        else if (inPropStat) {
                            if ("status".equalsIgnoreCase(currentTag)) psStatus += text;
                            else if ("getcontentlength".equalsIgnoreCase(currentTag)) psLen += text;
                            else if ("getlastmodified".equalsIgnoreCase(currentTag)) psMtime += text;
                            else if ("getetag".equalsIgnoreCase(currentTag)) psEtag += text;
                            else if ("displayname".equalsIgnoreCase(currentTag)) psName += text;
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String local = p.getName();
                    if ("propstat".equalsIgnoreCase(local) && inPropStat) {
                        inPropStat = false;
                        okStatus = psStatus.isEmpty() || psStatus.contains(" 200 ");
                        if (okStatus) {
                            if (psCollection) isCollection = true;
                            if (!psLen.trim().isEmpty()) contentLength = psLen;
                            if (!psMtime.trim().isEmpty()) lastModified = psMtime;
                            if (!psEtag.trim().isEmpty()) etag = psEtag;
                            if (!psName.trim().isEmpty()) displayName = psName;
                        }
                    } else if ("response".equalsIgnoreCase(local) && inResponse) {
                        inResponse = false;
                        String normHref = normalizeHrefPath(href);
                        if (normHref.equalsIgnoreCase(selfPath)) {
                            // Skip the queried directory itself.
                        } else {
                            String rel = normHref;
                            if (!basePath.isEmpty()) {
                                if (normHref.equalsIgnoreCase(basePath)) rel = "";
                                else if (normHref.toLowerCase(Locale.ROOT).startsWith(basePath.toLowerCase(Locale.ROOT) + "/")) {
                                    rel = normHref.substring(basePath.length() + 1);
                                }
                            }
                            int slash = rel.lastIndexOf('/');
                            String name = slash >= 0 ? rel.substring(slash + 1) : rel;
                            if (name.isEmpty()) name = displayName.trim();
                            long size = 0;
                            try { if (!contentLength.trim().isEmpty()) size = Long.parseLong(contentLength.trim()); }
                            catch (NumberFormatException ignored) { }
                            long mtime = parseHttpDate(lastModified.trim());
                            String cleanEtag = etag.trim().replace("\"", "");
                            results.add(new RemoteEntry(name, rel, isCollection, isCollection ? 0 : size, mtime, cleanEtag));
                        }
                    }
                    currentTag = null;
                }
                event = p.next();
            }
        } catch (Exception e) {
            throw new IOException("无法解析 WebDAV 目录响应", e);
        }
        return results;
    }

    private static long parseHttpDate(String text) {
        if (text == null || text.isEmpty()) return 0;
        String[] formats = {
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "EEE, dd-MMM-yy HH:mm:ss zzz"
        };
        for (String fmt : formats) {
            try {
                SimpleDateFormat df = new SimpleDateFormat(fmt, Locale.US);
                df.setTimeZone(TimeZone.getTimeZone("GMT"));
                Date d = df.parse(text);
                if (d != null) return d.getTime();
            } catch (ParseException ignored) { }
        }
        return 0;
    }
}
