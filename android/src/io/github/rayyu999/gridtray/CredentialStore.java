package io.github.rayyu999.gridtray;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Persists connection configurations (WebDAV / SMB) in SharedPreferences with passwords
 * encrypted by an AndroidKeyStore AES-256-GCM key. Never exposes plaintext
 * secrets to the WebView. Adapted from photo-desk's CredentialStore.
 */
final class CredentialStore {
    static final String TYPE_WEBDAV = "webdav";
    static final String TYPE_SMB = "smb";
    private static final String PREFS = "servers";
    private static final String KEY_LIST = "list";
    private static final String KEY_ALIAS = "gridtray_servers_v1";
    private static final int IV_LEN = 12;

    static final class Server {
        final String id;
        final String label;
        final String baseUrl;
        final String username;
        final String password;
        final String type;

        Server(String id, String label, String baseUrl, String username, String password, String type) {
            this.id = id;
            this.label = label;
            this.baseUrl = baseUrl;
            this.username = username == null ? "" : username;
            this.password = password == null ? "" : password;
            this.type = type == null || type.isEmpty() ? TYPE_WEBDAV : type;
        }

        JSONObject publicJson() {
            return json(
                "id", id,
                "label", label,
                "baseUrl", baseUrl,
                "username", username,
                "hasPassword", !password.isEmpty(),
                "type", type
            );
        }
    }

    private final SharedPreferences prefs;

    CredentialStore(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static JSONObject json(Object... pairs) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i + 1 < pairs.length; i += 2) o.put(String.valueOf(pairs[i]), pairs[i + 1]);
        } catch (Exception ignored) { }
        return o;
    }

    private synchronized SecretKey secretKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return gen.generateKey();
    }

    private String encrypt(String plain) throws Exception {
        if (plain == null || plain.isEmpty()) return "";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secretKey());
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(ct, 0, out, iv.length, ct.length);
        return Base64.encodeToString(out, Base64.NO_WRAP);
    }

    private String decrypt(String encoded) throws Exception {
        if (encoded == null || encoded.isEmpty()) return "";
        byte[] all = Base64.decode(encoded, Base64.NO_WRAP);
        if (all.length <= IV_LEN) return "";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), new GCMParameterSpec(128, all, 0, IV_LEN));
        return new String(cipher.doFinal(all, IV_LEN, all.length - IV_LEN), StandardCharsets.UTF_8);
    }

    private synchronized Map<String, JSONObject> loadRaw() {
        Map<String, JSONObject> map = new LinkedHashMap<>();
        String raw = prefs.getString(KEY_LIST, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String id = o.optString("id");
                if (!id.isEmpty()) map.put(id, o);
            }
        } catch (Exception ignored) { }
        return map;
    }

    private synchronized void saveRaw(Map<String, JSONObject> map) {
        JSONArray arr = new JSONArray();
        for (JSONObject o : map.values()) arr.put(o);
        prefs.edit().putString(KEY_LIST, arr.toString()).apply();
    }

    private Server decode(JSONObject o) {
        String pass = "";
        try { pass = decrypt(o.optString("encPassword")); }
        catch (Exception ignored) { }
        return new Server(
            o.optString("id"),
            o.optString("label"),
            o.optString("baseUrl"),
            o.optString("username"),
            pass,
            o.optString("type", TYPE_WEBDAV)
        );
    }

    synchronized List<Server> list() {
        List<Server> out = new ArrayList<>();
        for (JSONObject o : loadRaw().values()) {
            try { out.add(decode(o)); }
            catch (Exception ignored) { }
        }
        return out;
    }

    synchronized JSONArray publicList() {
        JSONArray arr = new JSONArray();
        for (Server s : list()) arr.put(s.publicJson());
        return arr;
    }

    synchronized Server get(String id) {
        if (id == null || id.isEmpty()) return null;
        JSONObject o = loadRaw().get(id);
        if (o == null) return null;
        try { return decode(o); }
        catch (Exception e) { return null; }
    }

    static String normalizeWebDavUrl(String raw) throws IOException {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) throw new IOException("请填写 WebDAV 地址");
        if (!s.regionMatches(true, 0, "https://", 0, 8) && !s.regionMatches(true, 0, "http://", 0, 7)) {
            s = "https://" + s;
        }
        java.net.URI u;
        try { u = java.net.URI.create(s); }
        catch (Exception e) { throw new IOException("WebDAV 地址格式无效"); }
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) throw new IOException("仅支持 http 或 https 协议");
        if (u.getHost() == null || u.getHost().isEmpty()) throw new IOException("请填写有效的服务器地址");
        StringBuilder out = new StringBuilder(scheme).append("://").append(u.getHost());
        if (u.getPort() > 0 && !("https".equals(scheme) && u.getPort() == 443) && !("http".equals(scheme) && u.getPort() == 80)) {
            out.append(':').append(u.getPort());
        }
        String p = u.getRawPath();
        if (p != null && !p.isEmpty()) {
            while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
            out.append(p);
        }
        return out.toString();
    }

    static Server parseInput(JSONObject input, Server existing) throws IOException {
        String id = input.optString("id");
        if (id.isEmpty()) id = existing != null ? existing.id : UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String label = input.optString("label").trim();
        String username = input.optString("username").trim();
        String password;
        if (input.has("password")) {
            password = input.optString("password", "");
        } else if (existing != null) {
            password = existing.password;
        } else {
            password = "";
        }
        String type = input.optString("type", "");
        if (type.isEmpty()) type = existing != null ? existing.type : TYPE_WEBDAV;
        if (!TYPE_WEBDAV.equals(type) && !TYPE_SMB.equals(type)) throw new IOException("不支持的连接类型");
        String baseUrl = TYPE_SMB.equals(type)
            ? SmbClient.normalizeUrl(input.optString("baseUrl"))
            : normalizeWebDavUrl(input.optString("baseUrl"));
        if (label.isEmpty()) label = TYPE_SMB.equals(type) ? SmbClient.defaultLabel(baseUrl) : java.net.URI.create(baseUrl).getHost();
        return new Server(id, label, baseUrl, username, password, type);
    }

    synchronized Server save(Server server) throws Exception {
        Map<String, JSONObject> map = loadRaw();
        JSONObject row = json(
            "id", server.id,
            "label", server.label,
            "baseUrl", server.baseUrl,
            "username", server.username,
            "encPassword", encrypt(server.password),
            "type", server.type
        );
        map.put(server.id, row);
        saveRaw(map);
        return server;
    }

    synchronized void delete(String id) {
        Map<String, JSONObject> map = loadRaw();
        if (map.remove(id) != null) saveRaw(map);
    }
}
