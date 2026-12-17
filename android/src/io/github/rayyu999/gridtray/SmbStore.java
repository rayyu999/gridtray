package io.github.rayyu999.gridtray;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/** Maps CredentialStore.Server onto SmbClient and wraps its stream as WebDavStore.Stream. */
final class SmbStore {
    private SmbStore() { }

    private static SmbClient connect(CredentialStore.Server s) throws IOException {
        return SmbClient.connect(s.baseUrl, s.username, s.password);
    }

    static void test(CredentialStore.Server s) throws IOException {
        try (SmbClient c = connect(s)) {
            c.listDir("");
        }
    }

    static List<RemoteEntry> listDir(CredentialStore.Server s, String relPath) throws IOException {
        try (SmbClient c = connect(s)) {
            return c.listDir(relPath);
        }
    }

    static SmbClient.RangeReader rangeReader(CredentialStore.Server s, String relPath) throws IOException {
        SmbClient c = connect(s);
        try {
            return c.openRangeReader(relPath);
        } catch (IOException | RuntimeException e) {
            c.close();
            throw e;
        }
    }

    static WebDavStore.Stream open(CredentialStore.Server s, String relPath, String range) throws IOException {
        SmbClient c = connect(s);
        try {
            SmbClient.Stream st = c.open(relPath, range);
            return new WebDavStore.Stream(st.status, st.headers, st.body);
        } catch (IOException | RuntimeException e) {
            c.close();
            throw e;
        }
    }

    static void download(CredentialStore.Server s, String relPath, OutputStream out, WebDavStore.Progress progress) throws IOException {
        try (SmbClient c = connect(s)) {
            c.download(relPath, out, progress == null ? null : (done, total) -> progress.onProgress(done, total));
        }
    }

    static void upload(CredentialStore.Server s, String relPath, File file, WebDavStore.Progress progress) throws IOException {
        try (SmbClient c = connect(s)) {
            c.upload(relPath, file, progress == null ? null : (done, total) -> progress.onProgress(done, total));
        }
    }

    static void mkdir(CredentialStore.Server s, String relPath) throws IOException {
        try (SmbClient c = connect(s)) {
            c.mkdir(relPath);
        }
    }

    static void move(CredentialStore.Server s, String fromRel, String toRel) throws IOException {
        try (SmbClient c = connect(s)) {
            c.move(fromRel, toRel);
        }
    }

    static void copy(CredentialStore.Server s, String fromRel, String toRel) throws IOException {
        try (SmbClient c = connect(s)) {
            c.copy(fromRel, toRel);
        }
    }

    static void delete(CredentialStore.Server s, String relPath) throws IOException {
        try (SmbClient c = connect(s)) {
            c.delete(relPath);
        }
    }
}
