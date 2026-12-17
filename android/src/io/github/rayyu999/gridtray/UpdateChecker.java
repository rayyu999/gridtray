package io.github.rayyu999.gridtray;

import java.util.List;

/** Release version comparison for the update check; no Android deps so dev/UpdateCheckerTest runs on the JVM. */
final class UpdateChecker {
    static final class Release {
        final String version, name, url, publishedAt;
        final boolean prerelease;

        Release(String version, String name, String url, boolean prerelease, String publishedAt) {
            this.version = version;
            this.name = name;
            this.url = url;
            this.prerelease = prerelease;
            this.publishedAt = publishedAt;
        }
    }

    static boolean isPrereleaseTag(String tag) {
        String t = strip(tag);
        int plus = t.indexOf('+');
        if (plus >= 0) t = t.substring(0, plus);
        return t.indexOf('-') >= 0;
    }

    static Release pickLatest(List<Release> releases, boolean includePrereleases) {
        Release best = null;
        for (Release r : releases) {
            if (r == null || strip(r.version).isEmpty()) continue;
            if (!includePrereleases && (r.prerelease || isPrereleaseTag(r.version))) continue;
            if (best == null || compareVersions(r.version, best.version) > 0) best = r;
        }
        return best;
    }

    /** Semver-style compare, tolerant of a leading v and missing patch numbers: 0.1.0-alpha.10 > 0.1.0-alpha.9, 0.1.0 > 0.1.0-alpha.9. */
    static int compareVersions(String a, String b) {
        String x = strip(a), y = strip(b);
        int xp = x.indexOf('+'), yp = y.indexOf('+');
        if (xp >= 0) x = x.substring(0, xp);
        if (yp >= 0) y = y.substring(0, yp);
        String xc = x, xpre = "", yc = y, ypre = "";
        int xi = x.indexOf('-'), yi = y.indexOf('-');
        if (xi >= 0) { xc = x.substring(0, xi); xpre = x.substring(xi + 1); }
        if (yi >= 0) { yc = y.substring(0, yi); ypre = y.substring(yi + 1); }
        String[] xs = xc.split("\\."), ys = yc.split("\\.");
        for (int i = 0; i < Math.max(xs.length, ys.length); i++) {
            long xv = number(i < xs.length ? xs[i] : ""), yv = number(i < ys.length ? ys[i] : "");
            if (xv != yv) return xv < yv ? -1 : 1;
        }
        if (xpre.isEmpty() || ypre.isEmpty()) {
            if (xpre.isEmpty() && ypre.isEmpty()) return 0;
            return xpre.isEmpty() ? 1 : -1; // a release outranks its prereleases
        }
        String[] xp2 = xpre.split("\\."), yp2 = ypre.split("\\.");
        for (int i = 0; i < Math.min(xp2.length, yp2.length); i++) {
            boolean xn = digits(xp2[i]), yn = digits(yp2[i]);
            int c;
            if (xn && yn) {
                long xv = number(xp2[i]), yv = number(yp2[i]);
                c = xv == yv ? 0 : xv < yv ? -1 : 1;
            } else if (xn != yn) {
                c = xn ? -1 : 1;
            } else c = xp2[i].compareTo(yp2[i]);
            if (c != 0) return c < 0 ? -1 : 1;
        }
        return Integer.compare(xp2.length, yp2.length);
    }

    private static String strip(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.startsWith("v") || t.startsWith("V")) t = t.substring(1);
        return t;
    }

    private static boolean digits(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return true;
    }

    private static long number(String s) {
        if (!digits(s)) return 0;
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return Long.MAX_VALUE; }
    }

    private UpdateChecker() { }
}
