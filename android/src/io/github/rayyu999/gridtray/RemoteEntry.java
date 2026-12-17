package io.github.rayyu999.gridtray;

/** Normalized metadata for one WebDAV directory entry. */
final class RemoteEntry {
    final String name;
    final String relPath; // Forward-slash path relative to server base URL, no leading/trailing slash
    final boolean folder;
    final long size;
    final long modifiedMs;
    final String etag;

    RemoteEntry(String name, String relPath, boolean folder, long size, long modifiedMs, String etag) {
        this.name = name;
        this.relPath = normalizeRel(relPath);
        this.folder = folder;
        this.size = size;
        this.modifiedMs = modifiedMs;
        this.etag = etag == null ? "" : etag;
    }

    static String normalizeRel(String path) {
        if (path == null) return "";
        String s = path.replace('\\', '/').trim();
        while (s.startsWith("/")) s = s.substring(1);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    static String join(String base, String child) {
        String a = normalizeRel(base);
        String b = normalizeRel(child);
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return a + "/" + b;
    }

    static String parent(String relPath) {
        String p = normalizeRel(relPath);
        int i = p.lastIndexOf('/');
        return i < 0 ? "" : p.substring(0, i);
    }

    static String nameOf(String relPath) {
        String p = normalizeRel(relPath);
        int i = p.lastIndexOf('/');
        return i < 0 ? p : p.substring(i + 1);
    }
}
