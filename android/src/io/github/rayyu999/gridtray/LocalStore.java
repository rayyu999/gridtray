package io.github.rayyu999.gridtray;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Shared-storage ("本机存储") operations, exposed with the same bridge shape as WebDAV. */
final class LocalStore {
    static final String ID = "local";
    static final int REQ_PERMISSION = 3;

    private LocalStore() { }

    static boolean granted(Context c) {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            && c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    static JSONObject info(Context c) {
        JSONObject o = CredentialStore.json("granted", granted(c), "root", Environment.getExternalStorageDirectory().getAbsolutePath());
        try {
            StatFs sf = new StatFs(Environment.getExternalStorageDirectory().getPath());
            o.put("total", sf.getTotalBytes());
            o.put("free", sf.getAvailableBytes());
        } catch (Exception ignored) { }
        return o;
    }

    static void request(Activity a) {
        if (Build.VERSION.SDK_INT >= 30) {
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + a.getPackageName()));
            try { a.startActivity(i); }
            catch (Exception e) { a.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
        } else {
            a.requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_PERMISSION);
        }
    }

    private static void require(Context c) throws IOException {
        if (!granted(c)) throw new IOException("需要允许访问本机文件");
    }

    // Resolves a relative path under shared storage root; rejects escapes via "..", absolute paths or symlinks.
    static File resolve(String rel) throws IOException {
        File base = Environment.getExternalStorageDirectory().getCanonicalFile();
        String p = RemoteEntry.normalizeRel(rel);
        if (!p.isEmpty()) {
            for (String seg : p.split("/")) if ("..".equals(seg)) throw new IOException("路径无效");
        }
        File f = p.isEmpty() ? base : new File(base, p).getCanonicalFile();
        if (!f.equals(base) && !f.getPath().startsWith(base.getPath() + File.separator)) throw new IOException("路径无效");
        return f;
    }

    static JSONArray list(Context c, String rel) throws IOException {
        require(c);
        String norm = RemoteEntry.normalizeRel(rel);
        File dir = resolve(norm);
        if (!dir.isDirectory()) throw new IOException("目录不存在");
        File[] files = dir.listFiles();
        if (files == null) throw new IOException("无法读取文件夹");
        JSONArray out = new JSONArray();
        for (File f : files) {
            out.put(CredentialStore.json(
                "name", f.getName(), "path", RemoteEntry.join(norm, f.getName()), "folder", f.isDirectory(),
                "size", f.isDirectory() ? 0 : f.length(), "mtime", f.lastModified(), "etag", ""));
        }
        return out;
    }

    static void mkdir(Context c, String rel) throws IOException {
        require(c);
        if (RemoteEntry.normalizeRel(rel).isEmpty()) throw new IOException("名称无效");
        File f = resolve(rel);
        if (f.exists()) throw new IOException("同名项目已存在");
        if (!f.mkdirs()) throw new IOException("无法创建文件夹");
    }

    static void move(Context c, String from, String to) throws IOException {
        require(c);
        if (RemoteEntry.normalizeRel(from).isEmpty()) throw new IOException("路径无效");
        File src = resolve(from), dst = resolve(to);
        if (!src.exists()) throw new IOException("项目不存在");
        if (dst.exists()) throw new IOException("目标位置已有同名项目");
        if (dst.getPath().startsWith(src.getPath() + File.separator)) throw new IOException("不能移动到文件夹自身内部");
        File parent = dst.getParentFile();
        if (parent == null || !parent.isDirectory()) throw new IOException("目标文件夹不存在");
        if (!src.renameTo(dst)) throw new IOException("无法移动项目");
    }

    static void copy(Context c, String from, String to) throws IOException {
        require(c);
        if (RemoteEntry.normalizeRel(from).isEmpty()) throw new IOException("路径无效");
        File src = resolve(from), dst = resolve(to);
        if (!src.exists()) throw new IOException("项目不存在");
        if (dst.exists()) throw new IOException("目标位置已有同名项目");
        if (dst.getPath().startsWith(src.getPath() + File.separator)) throw new IOException("不能复制到文件夹自身内部");
        File parent = dst.getParentFile();
        if (parent == null || !parent.isDirectory()) throw new IOException("目标文件夹不存在");
        copyRec(src, dst);
    }

    private static void copyRec(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.mkdirs()) throw new IOException("无法创建文件夹：" + dst.getName());
            File[] kids = src.listFiles();
            if (kids == null) throw new IOException("无法读取文件夹：" + src.getName());
            for (File k : kids) copyRec(k, new File(dst, k.getName()));
            return;
        }
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) != -1; ) out.write(buf, 0, n);
        }
        dst.setLastModified(src.lastModified());
    }

    static JSONArray delete(Context c, JSONArray paths) {
        JSONArray failed = new JSONArray();
        for (int i = 0; i < paths.length(); i++) {
            String path = paths.optString(i);
            try {
                require(c);
                if (RemoteEntry.normalizeRel(path).isEmpty()) throw new IOException("不能删除存储根目录");
                File f = resolve(path);
                if (!f.exists()) throw new IOException("项目不存在");
                deleteRec(f);
            } catch (Exception e) {
                failed.put(CredentialStore.json("path", path, "error", message(e)));
            }
        }
        return failed;
    }

    private static void deleteRec(File f) throws IOException {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids == null) throw new IOException("无法删除：" + f.getName());
            for (File k : kids) deleteRec(k);
        }
        if (!f.delete()) throw new IOException("无法删除：" + f.getName());
    }

    private static String message(Exception e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? "操作失败" : m;
    }
}
