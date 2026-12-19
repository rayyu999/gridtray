package io.github.rayyu999.gridtray;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Xml;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** WebView shell + JSON bridge for the GridTray front end. */
public final class MainActivity extends Activity {
    private static final String ORIGIN = "https://gridtray.invalid";
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
        + "img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self'; base-uri 'none'; frame-src 'none'; form-action 'none'";
    private static final int MAX_TEXT_BYTES = 256 * 1024;
    private static final long MAX_TIFF_BYTES = 128L * 1024 * 1024;
    private static final int THUMB_MAX_PIXELS = 360_000;
    // Grid tiles request several TIFFs at once; decoding one 100 MB scan holds ~100 MB+ of buffers, so serialize decodes.
    private final Object tiffLock = new Object();
    // Thumbnails are downloaded to temp files (no big heap buffers) and decoded one at a time; cap disk/bandwidth use.
    private final Semaphore tiffDownloads = new Semaphore(3);
    private volatile long previewEpoch;
    // Atom feed avoids the 60/hour unauthenticated GitHub API rate limit; prereleases are recognized by their semver tag suffix.
    private static final String RELEASES_URL = "https://github.com/rayyu999/gridtray/releases.atom";
    private static final String UPDATE_APK = "GridTray-Android.apk";
    private static final int REQ_UPLOAD = 1, REQ_DOWNLOAD_DIR = 2;

    private final ExecutorService net = Executors.newFixedThreadPool(4);
    private final ExecutorService transfers = Executors.newSingleThreadExecutor();
    private CredentialStore store; // created in onCreate: Activity context is not attached during field init
    private final WebDavStore dav = new WebDavStore();
    private WebView web;
    private WebMessagePort port;
    private JSONObject pendingUpload;
    private JSONObject pendingDownload;
    private volatile boolean closed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new CredentialStore(this);
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int bg = night ? Color.rgb(18, 18, 20) : Color.rgb(250, 250, 250);
        web = new WebView(this);
        web.setBackgroundColor(bg);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        FrameLayout viewport = safeViewport(web, bg);
        setContentView(viewport);
        viewport.requestApplyInsets();
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setUserAgentString(settings.getUserAgentString() + " GridTray/Android");
        settings.setGeolocationEnabled(false);
        settings.setSupportMultipleWindows(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                try {
                    if (closed || !"GET".equals(request.getMethod())) return notFound();
                    String url = request.getUrl().toString();
                    if (url.startsWith(ORIGIN + "/raw/")) return raw(request);
                    if (url.startsWith(ORIGIN + "/")) return asset(request.getUrl());
                } catch (Exception ignored) { /* fall through to 404 */ }
                return notFound();
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (closed || !(ORIGIN + "/").equals(url) || port != null) return;
                WebMessagePort[] channel = v.createWebMessageChannel();
                port = channel[0];
                port.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
                    @Override public void onMessage(WebMessagePort p, WebMessage message) {
                        if (!closed) receive(message.getData());
                    }
                });
                v.postWebMessage(new WebMessage("GridTray", new WebMessagePort[]{channel[1]}), Uri.parse(ORIGIN));
            }
        });
        web.loadUrl(ORIGIN + "/");
    }

    private static FrameLayout safeViewport(View content, int bg) {
        // WebView padding does not constrain its HTML viewport; lay out the whole child inside the safe area.
        FrameLayout viewport = new FrameLayout(content.getContext());
        viewport.setBackgroundColor(bg);
        viewport.addView(content, new FrameLayout.LayoutParams(-1, -1));
        if (Build.VERSION.SDK_INT >= 30) {
            viewport.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets b = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, b.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        return viewport;
    }

    private static WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", null, null);
    }

    private WebResourceResponse asset(Uri uri) throws IOException {
        List<String> parts = uri.getPathSegments();
        String file = parts.isEmpty() ? "index.html" : parts.get(0);
        if (!file.matches("[a-z0-9-]+\\.(html|js|css)")) return notFound();
        String type = file.endsWith(".js") ? "text/javascript" : file.endsWith(".css") ? "text/css" : "text/html";
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Security-Policy", CSP);
        headers.put("cache-control", "no-store");
        return new WebResourceResponse(type, "UTF-8", 200, "OK", headers, getAssets().open(file));
    }

    private static boolean isLocal(JSONObject msg) {
        return LocalStore.ID.equals(msg.optString("serverId"));
    }

    private WebResourceResponse raw(WebResourceRequest request) throws IOException {
        Uri uri = request.getUrl();
        List<String> parts = uri.getPathSegments(); // ["raw", serverId, path...]
        if (parts.size() < 3) return notFound();
        if (LocalStore.ID.equals(parts.get(1))) return localRaw(request, parts);
        CredentialStore.Server server = store.get(parts.get(1));
        if (server == null) return notFound();
        String rel = "";
        for (int i = 2; i < parts.size(); i++) rel = RemoteEntry.join(rel, parts.get(i));
        String mime = mimeOf(rel);
        if ("image/tiff".equals(mime)) return remoteTiff(server, rel, "1".equals(uri.getQueryParameter("thumb")));
        boolean text = isText(mime);
        String range = header(request.getRequestHeaders(), "Range");
        WebDavStore.Stream s = openRemote(server, rel, text ? null : range);
        Map<String, String> headers = new HashMap<>();
        headers.put("accept-ranges", "bytes");
        headers.put("cache-control", "no-store");
        if (text) {
            long known = parseLong(s.headers.get("content-length"), -1);
            long limit = known >= 0 && known < MAX_TEXT_BYTES ? known : MAX_TEXT_BYTES;
            return new WebResourceResponse(mime, "UTF-8", 200, "OK", headers,
                known >= 0 && known <= MAX_TEXT_BYTES ? s.body : new LimitedInputStream(s.body, limit));
        }
        String cr = s.headers.get("content-range");
        if (cr != null) headers.put("content-range", cr);
        InputStream body = s.body;
        long rangeStart = contentRangeStart(cr), rangeEnd = contentRangeEnd(cr);
        if (s.status == 206 && rangeStart >= 0 && rangeEnd >= 0) body = new RangePrefixStream(rangeStart, rangeEnd, body);
        return new WebResourceResponse(mime, null, s.status, s.status == 206 ? "Partial Content" : "OK", headers, body);
    }

    private WebResourceResponse localRaw(WebResourceRequest request, List<String> parts) throws IOException {
        String rel = "";
        for (int i = 2; i < parts.size(); i++) rel = RemoteEntry.join(rel, parts.get(i));
        File f = LocalStore.resolve(rel);
        if (!f.isFile()) return notFound();
        String mime = mimeOf(rel);
        if ("image/tiff".equals(mime)) return localTiff(f, rel, "1".equals(request.getUrl().getQueryParameter("thumb")));
        boolean text = isText(mime);
        long length = f.length();
        Map<String, String> headers = new HashMap<>();
        headers.put("accept-ranges", "bytes");
        headers.put("cache-control", "no-store");
        if (text) {
            long limit = Math.min(length, MAX_TEXT_BYTES);
            InputStream in = new FileInputStream(f);
            return new WebResourceResponse(mime, "UTF-8", 200, "OK", headers,
                length <= MAX_TEXT_BYTES ? in : new LimitedInputStream(in, limit));
        }
        long start = 0, end = length - 1;
        int status = 200;
        String reason = "OK";
        String range = header(request.getRequestHeaders(), "Range");
        if (range != null && range.startsWith("bytes=")) {
            String spec = range.substring(6).trim();
            int comma = spec.indexOf(',');
            if (comma >= 0) spec = spec.substring(0, comma).trim();
            int dash = spec.indexOf('-');
            try {
                if (dash > 0) {
                    start = Long.parseLong(spec.substring(0, dash));
                    String e = spec.substring(dash + 1);
                    if (!e.isEmpty()) end = Math.min(Long.parseLong(e), length - 1);
                } else if (dash == 0) {
                    start = Math.max(0, length - Long.parseLong(spec.substring(1)));
                }
            } catch (NumberFormatException ignored) { start = 0; end = length - 1; }
            if (start < 0) start = 0;
            if (length == 0 || start >= length || start > end) {
                return new WebResourceResponse(mime, null, 416, "Range Not Satisfiable", headers, new ByteArrayInputStream(new byte[0]));
            }
            status = 206;
            reason = "Partial Content";
            headers.put("content-range", "bytes " + start + "-" + end + "/" + length);
        }
        long len = length == 0 ? 0 : end - start + 1;
        InputStream in = new FileInputStream(f);
        if (start > 0 && in.skip(start) != start) { in.close(); return notFound(); }
        InputStream body = new LimitedInputStream(in, len);
        if (status == 206) body = new RangePrefixStream(start, end + 1, body);
        return new WebResourceResponse(mime, null, status, reason, headers, body);
    }

    // Android and WebView cannot decode TIFF, so decode natively and hand the page a JPEG.
    // Failures return 415 with a short UTF-8 reason that the page shows instead of a generic message.
    // shortcut: remote cache key is serverId|path without mtime; replacing a file in place keeps the old thumbnail until cache is cleared.
    // shortcut: the cacheDir thumbnail files are never evicted; clear app cache if they grow.
    private File tiffCacheFile(CredentialStore.Server server, String rel) {
        return new File(tiffCacheDir(), hashKey(server.id + "|" + rel) + ".jpg");
    }

    private File tiffCacheDir() {
        File d = new File(getCacheDir(), "tiff-thumbs");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String hashKey(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder(h.length * 2);
            for (byte x : h) b.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
            return b.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    private static WebResourceResponse jpegResponse(byte[] out) {
        Map<String, String> headers = new HashMap<>();
        headers.put("cache-control", "no-store");
        return new WebResourceResponse("image/jpeg", null, 200, "OK", headers, new ByteArrayInputStream(out));
    }

    private static WebResourceResponse cachedThumb(File cache) {
        if (!cache.isFile() || cache.length() == 0 || cache.length() > 4 * 1024 * 1024) return null;
        byte[] b = new byte[(int) cache.length()];
        try (InputStream in = new FileInputStream(cache)) {
            int o = 0;
            while (o < b.length) {
                int n = in.read(b, o, b.length - o);
                if (n < 0) return null;
                o += n;
            }
            return jpegResponse(b);
        } catch (Exception e) {
            return null;
        }
    }

    private WebResourceResponse remoteTiff(CredentialStore.Server server, String rel, boolean thumb) {
        long epoch = previewEpoch;
        if (!thumb) previewEpoch++;
        File cache = tiffCacheFile(server, rel);
        if (thumb) {
            WebResourceResponse hit = cachedThumb(cache);
            if (hit != null) return hit;
        }
        File tmp = null;
        boolean slot = false;
        try {
            WebDavStore.Stream s = openRemote(server, rel, null);
            long hint = parseLong(s.headers == null ? null : s.headers.get("content-length"), -1);
            if (hint > MAX_TIFF_BYTES) {
                s.close();
                return tiffError("文件过大（超过 " + (MAX_TIFF_BYTES >> 20) + " MB）");
            }
            if (thumb && hint > 4 * 1024 * 1024) {
                s.close();
                s = null;
                TiffDecoder.Source src = null;
                try {
                    tiffDownloads.acquire();
                    slot = true;
                    src = rangeSource(server, rel, hint, epoch);
                    TiffDecoder.Sampled plan = TiffDecoder.sample(src, THUMB_MAX_PIXELS);
                    if (plan != null) {
                        byte[] rows = plan.fetchRows();
                        src.close();
                        src = null;
                        tiffDownloads.release();
                        slot = false;
                        synchronized (tiffLock) {
                            WebResourceResponse hit = cachedThumb(cache);
                            if (hit != null) return hit;
                            TiffDecoder.Image img = plan.decode(rows);
                            byte[] out = encodeJpeg(img.argb, img.width, img.height, 80);
                            writeCache(cache, out);
                            return jpegResponse(out);
                        }
                    }
                } catch (AbortedException e) {
                    return tiffError("已取消");
                } catch (Exception ignored) {
                    // Range unsupported, unsupported layout or read failed: fall back to a full download below.
                } finally {
                    if (src != null) src.close();
                    if (slot) {
                        tiffDownloads.release();
                        slot = false;
                    }
                }
                s = openRemote(server, rel, null);
                hint = parseLong(s.headers == null ? null : s.headers.get("content-length"), -1);
                if (hint > MAX_TIFF_BYTES) {
                    s.close();
                    return tiffError("文件过大（超过 " + (MAX_TIFF_BYTES >> 20) + " MB）");
                }
            }
            File dir = new File(getCacheDir(), "tiff-tmp");
            if (!dir.exists()) dir.mkdirs();
            tmp = new File(dir, hashKey(server.id + "|" + rel) + "-" + Thread.currentThread().getId() + "-" + System.nanoTime() + ".tmp");
            if (thumb) {
                tiffDownloads.acquire();
                slot = true;
            }
            try (InputStream in = s.body; OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                long total = 0;
                for (int n; (n = in.read(buf)) != -1; ) {
                    total += n;
                    if (thumb && previewEpoch != epoch) return tiffError("已取消");
                    if (total > MAX_TIFF_BYTES) return tiffError("文件过大（超过 " + (MAX_TIFF_BYTES >> 20) + " MB）");
                    out.write(buf, 0, n);
                }
            } finally {
                if (slot) tiffDownloads.release();
                slot = false;
            }
            File f = tmp;
            tmp = null;
            return decodeTiffFile(f, thumb, cache, true);
        } catch (OutOfMemoryError e) {
            return tiffError("图片过大，内存不足");
        } catch (Exception e) {
            String reason = e.getMessage();
            return tiffError(reason == null || reason.isEmpty() ? "无法解码 TIFF" : reason);
        } finally {
            if (slot) tiffDownloads.release();
            if (tmp != null) tmp.delete();
        }
    }

    private static final class AbortedException extends IOException { }

    // Kept-alive range requests; unsupported servers throw and callers fall back to a full download.
    // Abort in-flight thumbnail reads when a preview starts so the tapped file does not share bandwidth with grid tiles.
    private TiffDecoder.Source rangeSource(CredentialStore.Server server, String rel, long length, long epoch) throws IOException {
        final SmbClient.RangeReader smb = isSmb(server) ? SmbStore.rangeReader(server, rel) : null;
        final WebDavStore.RangeReader dav = smb == null ? WebDavStore.rangeReader(server, rel) : null;
        return new TiffDecoder.Source() {
            @Override public long length() { return length; }
            @Override public byte[] read(long off, int len) throws IOException {
                if (previewEpoch != epoch) throw new AbortedException();
                return smb != null ? smb.read(off, len) : dav.read(off, len);
            }
            @Override public void close() {
                if (smb != null) smb.close();
                if (dav != null) dav.close();
            }
        };
    }

    private WebResourceResponse localTiff(File f, String rel, boolean thumb) {
        File cache = new File(tiffCacheDir(), hashKey("local|" + rel + "|" + f.length()) + ".jpg");
        if (thumb) {
            WebResourceResponse hit = cachedThumb(cache);
            if (hit != null) return hit;
        }
        return decodeTiffFile(f, thumb, cache, false);
    }

    private WebResourceResponse decodeTiffFile(File src, boolean thumb, File cache, boolean deleteSrc) {
        synchronized (tiffLock) {
            try {
                if (thumb) {
                    WebResourceResponse hit = cachedThumb(cache);
                    if (hit != null) return hit;
                }
                byte[] out;
                try (InputStream in = new FileInputStream(src)) {
                    TiffDecoder.Image img = TiffDecoder.decode(readAll(in, src.length()), thumb ? THUMB_MAX_PIXELS : TiffDecoder.MAX_OUT_PIXELS);
                    out = encodeJpeg(img.argb, img.width, img.height, thumb ? 80 : 85);
                    if (!thumb) writeThumbFromDecoded(cache, img.argb, img.width, img.height);
                }
                if (thumb) writeCache(cache, out);
                return jpegResponse(out);
            } catch (OutOfMemoryError e) {
                return tiffError("图片过大，内存不足");
            } catch (Exception e) {
                String reason = e.getMessage();
                return tiffError(reason == null || reason.isEmpty() ? "无法解码 TIFF" : reason);
            } finally {
                if (deleteSrc) src.delete();
            }
        }
    }

    private static byte[] encodeJpeg(int[] argb, int w, int h, int quality) {
        Bitmap bmp = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, jpeg);
        bmp.recycle();
        return jpeg.toByteArray();
    }

    // A full preview also warms the grid thumbnail, so returning to the list shows that tile immediately.
    private static void writeThumbFromDecoded(File cache, int[] argb, int w, int h) {
        try {
            int step = 1;
            while ((long) ((w + step - 1) / step) * ((h + step - 1) / step) > THUMB_MAX_PIXELS) step++;
            int tw = (w + step - 1) / step, th = (h + step - 1) / step;
            int[] small = argb;
            if (step > 1) {
                small = new int[tw * th];
                for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) small[y * tw + x] = argb[(y * step) * w + x * step];
            }
            writeCache(cache, encodeJpeg(small, tw, th, 80));
        } catch (Exception | OutOfMemoryError ignored) { }
    }

    private static void writeCache(File cache, byte[] jpeg) {
        File tmp = new File(cache.getParentFile(), cache.getName() + "." + Thread.currentThread().getId() + ".tmp");
        try (OutputStream o = new FileOutputStream(tmp)) {
            o.write(jpeg);
        } catch (Exception e) {
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(cache)) tmp.delete();
    }

    private static WebResourceResponse tiffError(String reason) {
        if (reason.length() > 80) reason = reason.substring(0, 80);
        return new WebResourceResponse("text/plain", "UTF-8", 415, "Unsupported Media Type", null,
            new ByteArrayInputStream(reason.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] readAll(InputStream in, long hint) throws IOException {
        if (hint > MAX_TIFF_BYTES) throw new IOException("文件过大（超过 " + (MAX_TIFF_BYTES >> 20) + " MB）");
        // exact-size buffer when the length is known: one copy instead of ByteArrayOutputStream doubling
        byte[] exact = hint > 0 ? new byte[(int) hint] : null;
        ByteArrayOutputStream buf = exact == null ? new ByteArrayOutputStream() : null;
        byte[] chunk = new byte[65536];
        long total = 0;
        for (int n; (n = in.read(chunk)) != -1; ) {
            if (total + n > MAX_TIFF_BYTES) throw new IOException("文件过大（超过 " + (MAX_TIFF_BYTES >> 20) + " MB）");
            if (exact != null && total + n <= hint) {
                System.arraycopy(chunk, 0, exact, (int) total, n);
            } else {
                if (buf == null) {
                    buf = new ByteArrayOutputStream((int) Math.max(total, 65536));
                    if (exact != null) { buf.write(exact, 0, (int) total); exact = null; }
                }
                buf.write(chunk, 0, n);
            }
            total += n;
        }
        if (exact != null) return total == hint ? exact : Arrays.copyOf(exact, (int) total);
        return buf.toByteArray();
    }

    private static long contentRangeStart(String contentRange) {
        if (contentRange == null || !contentRange.startsWith("bytes ")) return -1;
        int dash = contentRange.indexOf('-', 6);
        if (dash < 0) return -1;
        return parseLong(contentRange.substring(6, dash), -1);
    }

    private static long contentRangeEnd(String contentRange) {
        if (contentRange == null || !contentRange.startsWith("bytes ")) return -1;
        int dash = contentRange.indexOf('-', 6);
        int slash = dash < 0 ? -1 : contentRange.indexOf('/', dash + 1);
        if (slash < 0) return -1;
        long end = parseLong(contentRange.substring(dash + 1, slash), -1);
        return end >= 0 ? end + 1 : -1;
    }

    // WebView's intercept reader skips the Range start itself before reading the body;
    // a 206 body already starts there, so expose fake prefix bytes that only skip() consumes.
    private static final class RangePrefixStream extends InputStream {
        private long prefix;
        private boolean skipped;
        private final long totalEnd;
        private final InputStream body;
        RangePrefixStream(long prefix, long totalEnd, InputStream body) { this.prefix = prefix; this.totalEnd = totalEnd; this.body = body; }
        @Override public int available() throws IOException {
            // WebView reads available() as int32; 0 disables its range bounds check.
            if (!skipped && totalEnd > Integer.MAX_VALUE) return 0;
            long total = prefix + Math.max(0, body.available());
            return total > Integer.MAX_VALUE ? 0 : (int) total;
        }
        @Override public long skip(long n) throws IOException {
            if (n <= 0) return 0;
            skipped = true;
            if (prefix == 0) return body.skip(n);
            long s = Math.min(n, prefix);
            prefix -= s;
            return s;
        }
        @Override public int read() throws IOException { return body.read(); }
        @Override public int read(byte[] b, int off, int len) throws IOException { return body.read(b, off, len); }
        @Override public void close() throws IOException { body.close(); }
    }

    private static final class LimitedInputStream extends InputStream {
        private final InputStream in;
        private long remaining;
        LimitedInputStream(InputStream in, long limit) { this.in = in; this.remaining = limit; }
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
            // WebView derives Content-Length from available() and appends it to any explicit header.
            return (int) Math.min(Math.max(0, remaining), Integer.MAX_VALUE);
        }
        @Override public void close() { try { in.close(); } catch (Exception ignored) { } }
    }

    private static String header(Map<String, String> headers, String name) {
        if (headers == null) return null;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (name.equalsIgnoreCase(e.getKey())) return e.getValue();
        }
        return null;
    }

    private static long parseLong(String text, long fallback) {
        if (text == null) return fallback;
        try { return Long.parseLong(text.trim()); }
        catch (NumberFormatException e) { return fallback; }
    }

    private static String mimeOf(String path) {
        String name = RemoteEntry.nameOf(path).toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1);
        switch (ext) {
            case "jpg": case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "bmp": return "image/bmp";
            case "svg": return "image/svg+xml";
            case "heic": case "heif": return "image/heic";
            case "avif": return "image/avif";
            case "tif": case "tiff": return "image/tiff";
            case "mp4": case "m4v": return "video/mp4";
            case "webm": return "video/webm";
            case "mkv": return "video/x-matroska";
            case "mov": return "video/quicktime";
            case "3gp": return "video/3gpp";
            case "mp3": return "audio/mpeg";
            case "m4a": case "aac": return "audio/mp4";
            case "wav": return "audio/wav";
            case "flac": return "audio/flac";
            case "ogg": case "opus": return "audio/ogg";
            case "pdf": return "application/pdf";
            case "txt": case "md": case "log": case "json": case "xml": case "csv": case "js": case "ts":
            case "css": case "html": case "htm": case "java": case "py": case "sh": case "yml": case "yaml":
            case "ini": case "conf": case "toml": case "srt": case "m3u8": return "text/plain";
            default: return "application/octet-stream";
        }
    }

    private static boolean isText(String mime) {
        return "text/plain".equals(mime);
    }

    // ---- Bridge ----

    private void post(JSONObject o) {
        if (closed) return;
        String payload = o.toString();
        runOnUiThread(() -> {
            if (!closed && port != null) port.postMessage(new WebMessage(payload));
        });
    }

    private void reply(String rid, Object data) {
        JSONObject o = CredentialStore.json("rid", rid, "ok", true, "data", data == null ? new JSONObject() : data);
        post(o);
    }

    private void fail(String rid, String message) {
        post(CredentialStore.json("rid", rid, "ok", false, "error", message == null ? "操作失败" : message));
    }

    private void event(String name, JSONObject data) {
        try { data.put("event", name); } catch (Exception ignored) { }
        post(data);
    }

    private static String message(Exception e) {
        return e.getMessage() == null || e.getMessage().isEmpty() ? "操作失败" : e.getMessage();
    }

    private void receive(String text) {
        String rid = "";
        try {
            JSONObject msg = new JSONObject(text);
            rid = msg.optString("rid");
            String action = msg.getString("action");
            if ("pickUpload".equals(action)) { startUploadPicker(msg, rid); return; }
            if ("pickDownloadDir".equals(action)) { startDownloadPicker(msg, rid); return; }
            if ("localInfo".equals(action)) { reply(rid, LocalStore.info(this)); return; }
            if ("localRequestAccess".equals(action)) { LocalStore.request(this); reply(rid, LocalStore.info(this)); return; }
            if ("openUrl".equals(action)) { openUrl(msg.optString("url"), rid); return; }
            final String frid = rid;
            net.execute(() -> handleWorker(action, msg, frid));
        } catch (Exception e) {
            if (!rid.isEmpty()) fail(rid, message(e));
        }
    }

    private CredentialStore.Server server(JSONObject msg) throws IOException {
        CredentialStore.Server s = store.get(msg.optString("serverId"));
        if (s == null) throw new IOException("连接配置不存在，请重新添加");
        return s;
    }

    private static boolean isSmb(CredentialStore.Server s) {
        return CredentialStore.TYPE_SMB.equals(s.type);
    }

    private WebDavStore.Stream openRemote(CredentialStore.Server s, String rel, String range) throws IOException {
        return isSmb(s) ? SmbStore.open(s, rel, range) : dav.open(s, rel, range);
    }

    private CredentialStore.Server existing(JSONObject msg) {
        String id = msg.optString("id");
        return id.isEmpty() ? null : store.get(id);
    }

    private void handleWorker(String action, JSONObject msg, String rid) {
        try {
            switch (action) {
                case "serversList":
                    reply(rid, store.publicList());
                    break;
                case "serverTest": {
                    CredentialStore.Server s = CredentialStore.parseInput(msg, existing(msg));
                    if (isSmb(s)) SmbStore.test(s); else dav.listDir(s, "");
                    reply(rid, CredentialStore.json("ok", true));
                    break;
                }
                case "lanScan": {
                    String user = msg.optString("username", "");
                    String pass = msg.optString("password", "");
                    if (!msg.has("password")) {
                        CredentialStore.Server ex = existing(msg);
                        if (ex != null && isSmb(ex)) {
                            if (user.isEmpty()) user = ex.username;
                            pass = ex.password;
                        }
                    }
                    List<LanScanner.Device> found = LanScanner.scan(user, pass);
                    JSONArray arr = new JSONArray();
                    for (LanScanner.Device d : found) {
                        JSONArray shares = new JSONArray();
                        for (SmbClient.Share sh : d.shares) {
                            shares.put(CredentialStore.json("name", sh.name, "remark", sh.remark));
                        }
                        arr.put(CredentialStore.json("host", d.host, "name", d.name, "shares", shares));
                    }
                    reply(rid, arr);
                    break;
                }
                case "serverSave": {
                    CredentialStore.Server s = CredentialStore.parseInput(msg, existing(msg));
                    store.save(s);
                    reply(rid, s.publicJson());
                    break;
                }
                case "serverDelete":
                    store.delete(msg.getString("id"));
                    reply(rid, CredentialStore.json());
                    break;
                case "list": {
                    if (isLocal(msg)) { reply(rid, LocalStore.list(this, msg.optString("path"))); break; }
                    CredentialStore.Server s = server(msg);
                    List<RemoteEntry> entries = isSmb(s) ? SmbStore.listDir(s, msg.optString("path")) : dav.listDir(s, msg.optString("path"));
                    JSONArray arr = new JSONArray();
                    for (RemoteEntry e : entries) {
                        arr.put(CredentialStore.json(
                            "name", e.name, "path", e.relPath, "folder", e.folder,
                            "size", e.size, "mtime", e.modifiedMs, "etag", e.etag));
                    }
                    reply(rid, arr);
                    break;
                }
                case "mkdir": {
                    if (isLocal(msg)) {
                        LocalStore.mkdir(this, msg.getString("path"));
                    } else {
                        CredentialStore.Server s = server(msg);
                        if (isSmb(s)) SmbStore.mkdir(s, msg.getString("path"));
                        else dav.mkdir(s, msg.getString("path"));
                    }
                    reply(rid, CredentialStore.json());
                    break;
                }
                case "move": {
                    if (isLocal(msg)) {
                        LocalStore.move(this, msg.getString("from"), msg.getString("to"));
                    } else {
                        CredentialStore.Server s = server(msg);
                        if (isSmb(s)) SmbStore.move(s, msg.getString("from"), msg.getString("to"));
                        else dav.move(s, msg.getString("from"), msg.getString("to"));
                    }
                    reply(rid, CredentialStore.json());
                    break;
                }
                case "copy": {
                    if (isLocal(msg)) {
                        LocalStore.copy(this, msg.getString("from"), msg.getString("to"));
                    } else {
                        CredentialStore.Server s = server(msg);
                        if (isSmb(s)) SmbStore.copy(s, msg.getString("from"), msg.getString("to"));
                        else dav.copy(s, msg.getString("from"), msg.getString("to"));
                    }
                    reply(rid, CredentialStore.json());
                    break;
                }
                case "delete": {
                    JSONArray paths = msg.getJSONArray("paths");
                    if (isLocal(msg)) {
                        reply(rid, CredentialStore.json("failed", LocalStore.delete(this, paths)));
                        break;
                    }
                    CredentialStore.Server s = server(msg);
                    JSONArray failed = new JSONArray();
                    for (int i = 0; i < paths.length(); i++) {
                        String path = paths.getString(i);
                        try {
                            if (isSmb(s)) SmbStore.delete(s, path); else dav.delete(s, path);
                        } catch (Exception e) { failed.put(CredentialStore.json("path", path, "error", message(e))); }
                    }
                    reply(rid, CredentialStore.json("failed", failed));
                    break;
                }
                case "checkUpdate":
                    reply(rid, checkUpdate(msg.optBoolean("includePrerelease", false)));
                    break;
                case "downloadUpdate":
                    reply(rid, downloadUpdate(msg.optString("version")));
                    break;
                default:
                    fail(rid, "未知操作：" + action);
            }
        } catch (Exception e) {
            fail(rid, message(e));
        }
    }

    private void openUrl(String url, String rid) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) { fail(rid, "链接无效"); return; }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            reply(rid, CredentialStore.json());
        } catch (Exception e) {
            fail(rid, "无法打开浏览器");
        }
    }

    // Downloads the release APK into private storage, then hands it to the system installer via UpdateProvider.
    private JSONObject downloadUpdate(String version) throws IOException {
        if (version == null || !version.matches("[0-9A-Za-z._+-]+")) throw new IOException("版本号无效");
        String url = "https://github.com/rayyu999/gridtray/releases/download/" + version + "/" + UPDATE_APK;
        File dir = new File(getFilesDir(), "update");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建下载目录");
        File tmp = new File(dir, UPDATE_APK + ".tmp");
        File apk = new File(dir, UPDATE_APK);
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "GridTray-Android");
            int code = c.getResponseCode();
            if (code != 200) {
                if (code == 404) throw new IOException("该版本未提供安装包（HTTP 404）");
                throw new IOException("下载失败（HTTP " + code + "）");
            }
            long total = parseLong(c.getHeaderField("Content-Length"), -1);
            long done = 0, last = 0;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16384];
                event("updateProgress", CredentialStore.json("done", 0L, "total", total > 0 ? total : 0L));
                for (int n; (n = in.read(buf)) != -1; ) {
                    out.write(buf, 0, n);
                    done += n;
                    if (done > 50L * 1024 * 1024) throw new IOException("更新安装包过大");
                    long now = System.currentTimeMillis();
                    if (now - last >= 150 || (total > 0 && done == total)) {
                        last = now;
                        event("updateProgress", CredentialStore.json("done", done, "total", total > 0 ? total : done));
                    }
                }
            }
            if (total > 0 && done != total) throw new IOException("下载不完整，请重试");
            if (!tmp.renameTo(apk)) throw new IOException("无法保存安装包");
            event("updateProgress", CredentialStore.json("done", done, "total", done));
        } catch (IOException e) {
            tmp.delete();
            String m = e.getMessage();
            if (m != null && (m.contains("下载") || m.contains("安装包") || m.contains("版本"))) throw e;
            throw new IOException("无法连接更新服务器，请检查网络");
        } finally {
            c.disconnect();
        }
        if (!getPackageManager().canRequestPackageInstalls()) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) { }
            throw new IOException("请在系统设置中允许 GridTray 安装应用，返回后重试");
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse("content://" + UpdateProvider.AUTHORITY + "/" + UPDATE_APK), "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            throw new IOException("无法打开系统安装界面");
        }
        return CredentialStore.json("version", version);
    }

    private String appVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return ""; }
    }

    private JSONObject checkUpdate(boolean includePrereleases) throws IOException {
        List<UpdateChecker.Release> releases = parseReleases(fetchText(RELEASES_URL));
        UpdateChecker.Release latest = UpdateChecker.pickLatest(releases, includePrereleases);
        String current = appVersion();
        boolean available = latest != null && UpdateChecker.compareVersions(latest.version, current) > 0;
        return CredentialStore.json("current", current, "updateAvailable", available,
            "latest", latest == null ? JSONObject.NULL : CredentialStore.json(
                "version", latest.version, "name", latest.name, "url", latest.url,
                "prerelease", latest.prerelease || UpdateChecker.isPrereleaseTag(latest.version),
                "publishedAt", latest.publishedAt));
    }

    private static List<UpdateChecker.Release> parseReleases(String xml) throws IOException {
        List<UpdateChecker.Release> releases = new ArrayList<>();
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(new StringReader(xml));
            String title = null, url = null, updated = null;
            for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
                if (ev == XmlPullParser.START_TAG) {
                    String name = p.getName();
                    if ("entry".equals(name)) { title = null; url = null; updated = null; }
                    else if ("title".equals(name)) title = p.nextText();
                    else if ("link".equals(name)) {
                        if ("alternate".equals(p.getAttributeValue(null, "rel"))) url = p.getAttributeValue(null, "href");
                    } else if ("updated".equals(name)) updated = p.nextText();
                } else if (ev == XmlPullParser.END_TAG && "entry".equals(p.getName())) {
                    String tag = tagOf(url);
                    if (tag != null && !tag.isEmpty()) {
                        releases.add(new UpdateChecker.Release(tag, title == null ? "" : title, url,
                            UpdateChecker.isPrereleaseTag(tag), updated == null ? "" : updated));
                    }
                }
            }
        } catch (Exception e) {
            throw new IOException("更新信息格式错误");
        }
        return releases;
    }

    private static String tagOf(String url) {
        if (url == null) return null;
        String key = "/releases/tag/";
        int i = url.indexOf(key);
        if (i < 0) return null;
        String tag = url.substring(i + key.length());
        int q = tag.indexOf('?');
        if (q >= 0) tag = tag.substring(0, q);
        return Uri.decode(tag);
    }

    private static String fetchText(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", "GridTray-Android");
            int code = c.getResponseCode();
            if (code != 200) {
                if (code == 403 || code == 429) throw new IOException("更新服务器请求过于频繁，请稍后再试");
                throw new IOException("更新服务器返回错误（HTTP " + code + "）");
            }
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) != -1; ) {
                    out.write(buf, 0, n);
                    if (out.size() > 2 * 1024 * 1024) throw new IOException("更新信息过大");
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            String m = e.getMessage();
            if (m != null && (m.contains("更新") || m.contains("HTTP"))) throw e;
            throw new IOException("无法连接更新服务器，请检查网络");
        } finally {
            c.disconnect();
        }
    }

    // ---- Upload / download via SAF ----

    private void startUploadPicker(JSONObject msg, String rid) {
        if (pendingUpload != null || pendingDownload != null) { fail(rid, "请先完成当前的文件选择"); return; }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            pendingUpload = msg;
            startActivityForResult(intent, REQ_UPLOAD);
            reply(rid, CredentialStore.json("picking", true));
        } catch (Exception e) {
            pendingUpload = null;
            fail(rid, "系统文件选择器不可用");
        }
    }

    private void startDownloadPicker(JSONObject msg, String rid) {
        if (pendingUpload != null || pendingDownload != null) { fail(rid, "请先完成当前的文件选择"); return; }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            pendingDownload = msg;
            startActivityForResult(intent, REQ_DOWNLOAD_DIR);
            reply(rid, CredentialStore.json("picking", true));
        } catch (Exception e) {
            pendingDownload = null;
            fail(rid, "系统文件夹选择器不可用");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQ_UPLOAD) {
            JSONObject job = pendingUpload;
            pendingUpload = null;
            if (job == null) return;
            List<Uri> uris = new ArrayList<>();
            if (result == RESULT_OK && data != null) {
                ClipData clip = data.getClipData();
                if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
                if (data.getData() != null && !uris.contains(data.getData())) uris.add(data.getData());
            }
            if (uris.isEmpty()) { event("uploadDone", CredentialStore.json("cancelled", true)); return; }
            final String serverId = job.optString("serverId");
            final String dir = RemoteEntry.normalizeRel(job.optString("dir"));
            transfers.execute(() -> runUpload(serverId, dir, uris));
        } else if (request == REQ_DOWNLOAD_DIR) {
            JSONObject job = pendingDownload;
            pendingDownload = null;
            if (job == null) return;
            if (result != RESULT_OK || data == null || data.getData() == null) {
                event("downloadDone", CredentialStore.json("cancelled", true));
                return;
            }
            Uri tree = data.getData();
            int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            try { getContentResolver().takePersistableUriPermission(tree, flags); } catch (Exception ignored) { }
            final String serverId = job.optString("serverId");
            final JSONArray arr = job.optJSONArray("paths");
            final List<String> paths = new ArrayList<>();
            if (arr != null) for (int i = 0; i < arr.length(); i++) paths.add(arr.optString(i));
            if (paths.isEmpty()) { event("downloadDone", CredentialStore.json("cancelled", true)); return; }
            transfers.execute(() -> runDownload(serverId, tree, paths));
        }
    }

    private String[] queryNameAndSize(Uri uri) {
        String name = "upload.bin";
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String v = c.getString(idx);
                    if (v != null && !v.isEmpty()) name = v;
                }
            }
        } catch (Exception ignored) { }
        return new String[]{name};
    }

    private void runUpload(String serverId, String dir, List<Uri> uris) {
        int uploaded = 0;
        JSONArray failed = new JSONArray();
        File tmpDir = new File(getCacheDir(), "upload");
        try {
            CredentialStore.Server srv = store.get(serverId);
            if (srv == null) throw new IOException("连接配置不存在，请重新添加");
            if (!tmpDir.exists()) tmpDir.mkdirs();
            for (Uri uri : uris) {
                if (closed) break;
                String name = "upload.bin";
                File tmp = new File(tmpDir, "put-" + System.nanoTime());
                try {
                    name = queryNameAndSize(uri)[0];
                    try (InputStream in = getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(tmp)) {
                        if (in == null) throw new IOException("无法读取所选文件");
                        byte[] buf = new byte[65536];
                        for (int n; (n = in.read(buf)) != -1; ) out.write(buf, 0, n);
                    }
                    final String fname = name;
                    WebDavStore.Progress progress = (done, total) -> event("uploadProgress", CredentialStore.json("name", fname, "sent", done, "total", total));
                    if (isSmb(srv)) SmbStore.upload(srv, RemoteEntry.join(dir, name), tmp, progress);
                    else dav.upload(srv, RemoteEntry.join(dir, name), tmp, progress);
                    uploaded++;
                } catch (Exception e) {
                    failed.put(CredentialStore.json("name", name, "error", message(e)));
                } finally {
                    tmp.delete();
                }
            }
        } catch (Exception e) {
            failed.put(CredentialStore.json("name", "", "error", message(e)));
        }
        event("uploadDone", CredentialStore.json("uploaded", uploaded, "failed", failed, "dir", dir, "serverId", serverId));
    }

    private void runDownload(String serverId, Uri tree, List<String> paths) {
        int saved = 0;
        JSONArray failed = new JSONArray();
        try {
            CredentialStore.Server srv = store.get(serverId);
            if (srv == null) throw new IOException("连接配置不存在，请重新添加");
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            for (String path : paths) {
                String name = RemoteEntry.nameOf(path);
                try {
                    // shortcut: relies on the document provider renaming duplicate names; add explicit conflict handling if providers overwrite.
                    Uri doc = DocumentsContract.createDocument(getContentResolver(), parent, "application/octet-stream", name);
                    if (doc == null) throw new IOException("无法在所选目录创建文件");
                    try (OutputStream out = getContentResolver().openOutputStream(doc, "w")) {
                        if (out == null) throw new IOException("无法写入所选目录");
                        final String fname = name;
                        long[] last = {0};
                        WebDavStore.Progress progress = (done, total) -> {
                            long now = System.currentTimeMillis();
                            if (done == total || now - last[0] >= 150) {
                                last[0] = now;
                                event("downloadProgress", CredentialStore.json("name", fname, "done", done, "total", total));
                            }
                        };
                        if (isSmb(srv)) SmbStore.download(srv, path, out, progress);
                        else dav.download(srv, path, out, progress);
                    }
                    saved++;
                } catch (Exception e) {
                    failed.put(CredentialStore.json("name", name, "error", message(e)));
                }
            }
        } catch (Exception e) {
            failed.put(CredentialStore.json("name", "", "error", message(e)));
        }
        event("downloadDone", CredentialStore.json("saved", saved, "failed", failed));
    }

    @Override protected void onResume() {
        super.onResume();
        if (closed) return;
        if (port == null) return;
        event("localAccess", LocalStore.info(this));
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == LocalStore.REQ_PERMISSION) event("localAccess", LocalStore.info(this));
    }

    @Override public void onBackPressed() {
        web.evaluateJavascript("window.gridTrayBack && window.gridTrayBack()", answer -> {
            if (!"true".equals(answer)) finish();
        });
    }

    @Override protected void onDestroy() {
        closed = true;
        if (port != null) port.close();
        web.destroy();
        net.shutdownNow();
        transfers.shutdownNow();
        super.onDestroy();
    }
}
