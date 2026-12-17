package io.github.rayyu999.gridtray;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.Deflater;

/**
 * Desktop self-check for TiffDecoder (no Android needed):
 *   javac -d /tmp/gt-tiff android/src/io/github/rayyu999/gridtray/TiffDecoder.java dev/TiffDecoderTest.java
 *   java -Djava.awt.headless=true -cp /tmp/gt-tiff io.github.rayyu999.gridtray.TiffDecoderTest
 */
public class TiffDecoderTest {
    static int checks = 0;

    public static void main(String[] args) throws Exception {
        imageIoCompressions();
        handcrafted();
        sampledRows();
        System.out.println("TiffDecoderTest OK (" + checks + " checks)");
    }

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    static int rgb(int r, int g, int b) { return 0xFF000000 | (r << 16) | (g << 8) | b; }

    static void expectPixel(TiffDecoder.Image img, int x, int y, int argb) {
        int got = img.argb[y * img.width + x];
        check(got == argb, "pixel (" + x + "," + y + ") expected " + Integer.toHexString(argb) + " got " + Integer.toHexString(got));
    }

    // ---- 1. Real encoder output: JDK ImageIO TIFF writer in every supported compression ----

    static void imageIoCompressions() throws Exception {
        BufferedImage img = new BufferedImage(120, 90, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 90; y++) for (int x = 0; x < 120; x++) img.setRGB(x, y, ((x * 2) << 16) | (y * 2 << 8) | ((x * y) & 255));
        for (String c : new String[]{"LZW", "ZLib", "Deflate", "PackBits"}) {
            byte[] bytes = writeImageIo(img, c);
            TiffDecoder.Image got = TiffDecoder.decode(bytes);
            check(got.width == 120 && got.height == 90, c + " size");
            int diff = 0;
            for (int y = 0; y < 90; y++) for (int x = 0; x < 120; x++) if (got.argb[y * got.width + x] != img.getRGB(x, y)) diff++;
            check(diff == 0, c + " pixels differ: " + diff);
        }
        // Noisy image forces the LZW table past 4096 entries and through clear codes.
        BufferedImage noise = new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB);
        int seed = 12345;
        for (int y = 0; y < 300; y++) for (int x = 0; x < 300; x++) {
            seed = seed * 1103515245 + 12345;
            int v = (seed >>> 16);
            noise.setRGB(x, y, ((v & 255) << 16) | (((v >> 8) & 255) << 8) | ((x + y) & 255));
        }
        TiffDecoder.Image got = TiffDecoder.decode(writeImageIo(noise, "LZW"));
        int diff = 0;
        for (int y = 0; y < 300; y++) for (int x = 0; x < 300; x++) if (got.argb[y * 300 + x] != noise.getRGB(x, y)) diff++;
        check(diff == 0, "LZW noisy pixels differ: " + diff);

        // Bilevel CCITT fax (RLE, G3 T.4 with 2D lines, G4 T.6), width not a multiple of 8,
        // rows starting black and rows starting white.
        BufferedImage bin = new BufferedImage(201, 77, BufferedImage.TYPE_BYTE_BINARY);
        for (int y = 0; y < 77; y++) for (int x = 0; x < 201; x++) {
            boolean on = (x > 15 + y / 2 && x < 190 - y) || (x + y * 3) % 17 < 3;
            if ((x / 25 + y / 9) % 2 == 0) on = false;
            if (y == 0) on = x < 30 && x % 2 == 0;
            if (on) bin.getRaster().setSample(x, y, 0, 1);
        }
        for (String c : new String[]{"CCITT RLE", "CCITT T.4", "CCITT T.6"}) {
            byte[] bytes = writeImageIo(bin, c);
            TiffDecoder.Image bif = TiffDecoder.decode(bytes);
            check(bif.width == 201 && bif.height == 77, c + " size");
            int bd = 0;
            for (int y = 0; y < 77; y++) for (int x = 0; x < 201; x++) if (bif.argb[y * bif.width + x] != bin.getRGB(x, y)) bd++;
            check(bd == 0, c + " pixels differ: " + bd);
        }

        // Long runs (extended makeup codes up to 2560), all-white and all-black rows, width 1800.
        BufferedImage wide = new BufferedImage(1800, 24, BufferedImage.TYPE_BYTE_BINARY);
        for (int y = 0; y < 24; y++) for (int x = 0; x < 1800; x++) {
            boolean on = y != 5 && y != 6 && (y == 0 || y == 12 ? x >= 1700 : true);
            if (y == 7) on = x % 2 == 0;
            if (on) wide.getRaster().setSample(x, y, 0, 1);
        }
        for (String c : new String[]{"CCITT RLE", "CCITT T.4", "CCITT T.6"}) {
            TiffDecoder.Image wi = TiffDecoder.decode(writeImageIo(wide, c));
            int wd = 0;
            for (int y = 0; y < 24; y++) for (int x = 0; x < 1800; x++) if (wi.argb[y * wi.width + x] != wide.getRGB(x, y)) wd++;
            check(wd == 0, c + " wide pixels differ: " + wd);
        }

        // Tiled RGB: 40x30 image with 16x16 tiles (partial edge tiles), compressed per tile.
        BufferedImage tileImg = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 30; y++) for (int x = 0; x < 40; x++) tileImg.setRGB(x, y, ((x * 6) << 16) | ((y * 8) << 8) | ((x * y) & 255));
        for (String c : new String[]{"LZW", "PackBits", "ZLib"}) {
            TiffDecoder.Image ti = TiffDecoder.decode(writeImageIo(tileImg, c, 16, 16));
            int td = 0;
            for (int y = 0; y < 30; y++) for (int x = 0; x < 40; x++) if (ti.argb[y * ti.width + x] != tileImg.getRGB(x, y)) td++;
            check(td == 0, "tiled " + c + " pixels differ: " + td);
        }
    }

    static byte[] writeImageIo(BufferedImage img, String compression) throws Exception {
        return writeImageIo(img, compression, 0, 0);
    }

    static byte[] writeImageIo(BufferedImage img, String compression, int tileW, int tileH) throws Exception {
        ImageWriter w = ImageIO.getImageWritersByFormatName("tiff").next();
        ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionType(compression);
        if (tileW > 0) {
            p.setTilingMode(ImageWriteParam.MODE_EXPLICIT);
            p.setTiling(tileW, tileH, 0, 0);
        }
        File f = File.createTempFile("gt-tiff-", ".tif");
        f.deleteOnExit();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(f)) {
            w.setOutput(ios);
            w.write(null, new IIOImage(img, null, null), p);
        } finally {
            w.dispose();
        }
        byte[] bytes = java.nio.file.Files.readAllBytes(f.toPath());
        f.delete();
        return bytes;
    }

    // ---- 2. Handcrafted baseline files: endianness, bilevel, 16-bit, palette, alpha, strips, predictor ----

    static void handcrafted() throws Exception {
        // 1-bit bilevel, width not a multiple of 8; photometric 1 = min-is-black, 0 = min-is-white.
        boolean[][] bits = new boolean[3][10];
        int[][] pattern = {{1, 0, 1, 1, 0, 0, 0, 0, 1, 0}, {0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, {1, 1, 1, 1, 1, 1, 1, 1, 1, 1}};
        for (int y = 0; y < 3; y++) for (int x = 10; x-- > 0; ) bits[y][x] = pattern[y][x] == 1;
        byte[] bilevel = new byte[3 * 2];
        for (int y = 0; y < 3; y++) for (int x = 0; x < 10; x++) if (bits[y][x]) bilevel[y * 2 + (x >> 3)] |= 1 << (7 - (x & 7));
        for (int photo = 0; photo <= 1; photo++) {
            Tiff t = new Tiff(10, 3);
            t.bits = 1; t.photometric = photo; t.predictor = 1;
            t.strips.add(bilevel);
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            check(img.width == 10 && img.height == 3, "bilevel size");
            for (int y = 0; y < 3; y++) for (int x = 0; x < 10; x++) {
                boolean one = bits[y][x];
                boolean white = photo == 1 ? one : !one;
                expectPixel(img, x, y, white ? rgb(255, 255, 255) : rgb(0, 0, 0));
            }
        }

        // 8-bit grayscale, BE and LE, both photometric variants.
        for (boolean le : new boolean[]{true, false}) for (int photo = 0; photo <= 1; photo++) {
            Tiff t = new Tiff(3, 2); t.le = le; t.photometric = photo;
            t.strips.add(new byte[]{0, 40, (byte) 255, 10, 20, 30});
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            for (int i = 0; i < 6; i++) {
                int v = new int[]{0, 40, 255, 10, 20, 30}[i];
                if (photo == 0) v = 255 - v;
                expectPixel(img, i % 3, i / 3, rgb(v, v, v));
            }
        }

        // 16-bit grayscale BE and LE (high byte is kept).
        for (boolean le : new boolean[]{true, false}) {
            int[] vals = {0x0000, 0x1234, 0x80FF, 0xFFFF, 0x7F01, 0xFEFF};
            byte[] data = new byte[vals.length * 2];
            for (int i = 0; i < vals.length; i++) {
                data[i * 2] = (byte) (le ? vals[i] : vals[i] >> 8);
                data[i * 2 + 1] = (byte) (le ? vals[i] >> 8 : vals[i]);
            }
            Tiff t = new Tiff(3, 2); t.le = le; t.bits = 16; t.photometric = 1; t.strips.add(data);
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            for (int i = 0; i < vals.length; i++) {
                int v = vals[i] >> 8;
                expectPixel(img, i % 3, i / 3, rgb(v, v, v));
            }
        }

        // 16-bit RGB / RGBA (12-bit scanner data often lands here too), BE and LE; alpha ignored.
        for (boolean le : new boolean[]{true, false}) for (int samples : new int[]{3, 4}) {
            int[][] px = {{0x1234, 0x5678, 0x9ABC, 0xFFFF}, {0x00FF, 0xFF00, 0x8001, 0x7FFF}, {0xFFFF, 0x0000, 0xABCD, 0x0000}};
            byte[] data = new byte[px.length * samples * 2];
            for (int i = 0; i < px.length; i++) for (int c = 0; c < samples; c++) {
                int p = (i * samples + c) * 2, v = px[i][c];
                data[p] = (byte) (le ? v : v >> 8);
                data[p + 1] = (byte) (le ? v >> 8 : v);
            }
            Tiff t = new Tiff(3, 1); t.le = le; t.bits = 16; t.samples = samples; t.photometric = 2; t.strips.add(data);
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            for (int i = 0; i < 3; i++) {
                expectPixel(img, i, 0, rgb(px[i][0] >> 8, px[i][1] >> 8, px[i][2] >> 8));
            }
        }

        // Predictor 2 on 16-bit RGB (per-sample horizontal differencing) with Deflate, LE and BE.
        for (boolean le : new boolean[]{true, false}) {
            int w = 4, h = 2, samples = 3;
            int[] raw = new int[w * h * samples];
            for (int i = 0; i < raw.length; i++) raw[i] = (i * 0x1235 + 0x00F0 * (i % 7)) & 0xFFFF;
            byte[] diff = new byte[raw.length * 2];
            for (int r = 0; r < h; r++) for (int i = 0; i < w * samples; i++) {
                int idx = r * w * samples + i;
                int v = i < samples ? raw[idx] : (raw[idx] - raw[idx - samples]) & 0xFFFF;
                int p = (r * w * samples + i) * 2;
                diff[p] = (byte) (le ? v : v >> 8);
                diff[p + 1] = (byte) (le ? v >> 8 : v);
            }
            Tiff t = new Tiff(w, h); t.le = le; t.bits = 16; t.samples = samples; t.photometric = 2; t.predictor = 2; t.compression = 8;
            t.strips.add(deflate(diff, false));
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            for (int i = 0; i < w * h; i++) {
                expectPixel(img, i % w, i / w, rgb(raw[i * 3] >> 8, raw[i * 3 + 1] >> 8, raw[i * 3 + 2] >> 8));
            }
        }

        // 8-bit palette.
        {
            Tiff t = new Tiff(4, 1); t.photometric = 3;
            t.colormap = new int[768];
            t.colormap[0] = 0xFFFF; t.colormap[256] = 0; t.colormap[512] = 0;
            t.colormap[1] = 0; t.colormap[257] = 0xFFFF; t.colormap[513] = 0;
            t.colormap[255] = 0x1234; t.colormap[256 + 255] = 0x5678; t.colormap[512 + 255] = 0x9ABC;
            t.strips.add(new byte[]{0, 1, 1, (byte) 255});
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            expectPixel(img, 0, 0, rgb(255, 0, 0));
            expectPixel(img, 1, 0, rgb(0, 255, 0));
            expectPixel(img, 2, 0, rgb(0, 255, 0));
            expectPixel(img, 3, 0, rgb(0x12, 0x56, 0x9A));
        }

        // RGB with extra alpha sample: alpha is ignored (output stays opaque).
        {
            Tiff t = new Tiff(2, 1); t.samples = 4; t.photometric = 2;
            t.strips.add(new byte[]{10, 20, 30, 0, 40, 50, 60, (byte) 255});
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            expectPixel(img, 0, 0, rgb(10, 20, 30));
            expectPixel(img, 1, 0, rgb(40, 50, 60));
        }

        // Big-endian RGB with several strips (rowsPerStrip = 2).
        {
            Tiff t = new Tiff(3, 5); t.le = false; t.samples = 3; t.photometric = 2; t.rowsPerStrip = 2;
            for (int s = 0; s < 3; s++) {
                int rows = s == 2 ? 1 : 2;
                byte[] strip = new byte[rows * 3 * 3];
                for (int r = 0; r < rows; r++) for (int x = 0; x < 3; x++) {
                    int v = (s * 2 + r) * 3 + x;
                    strip[(r * 3 + x) * 3] = (byte) v;
                    strip[(r * 3 + x) * 3 + 1] = (byte) (v + 1);
                    strip[(r * 3 + x) * 3 + 2] = (byte) (v + 2);
                }
                t.strips.add(strip);
            }
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            for (int i = 0; i < 15; i++) expectPixel(img, i % 3, i / 3, rgb(i, i + 1, i + 2));
        }

        // Predictor 2 with Deflate (zlib) and raw deflate, 8-bit RGB and 16-bit gray BE.
        {
            int w = 5, h = 4;
            byte[] raw = new byte[w * h * 3];
            for (int i = 0; i < raw.length; i++) raw[i] = (byte) (i * 7 + (i / 3) * 13);
            byte[] diff = raw.clone();
            for (int r = 0; r < h; r++) for (int i = 3; i < w * 3; i++) diff[r * w * 3 + i] = (byte) (raw[r * w * 3 + i] - raw[r * w * 3 + i - 3]);
            for (boolean nowrap : new boolean[]{false, true}) {
                Tiff t = new Tiff(w, h); t.samples = 3; t.photometric = 2; t.predictor = 2; t.compression = 8;
                t.strips.add(deflate(diff, nowrap));
                TiffDecoder.Image img = TiffDecoder.decode(t.build());
                for (int i = 0; i < w * h; i++) expectPixel(img, i % w, i / w, rgb(raw[i * 3] & 255, raw[i * 3 + 1] & 255, raw[i * 3 + 2] & 255));
            }
            int[] gv = {0x0001, 0x0002, 0xFFFF, 0x0005, 0x7FFF, 0x0010, 0x0000, 0xFF00, 0x1234, 0xABCD};
            byte[] be = new byte[gv.length * 2];
            for (int i = 0; i < gv.length; i++) { be[i * 2] = (byte) (gv[i] >> 8); be[i * 2 + 1] = (byte) gv[i]; }
            byte[] gd = be.clone();
            for (int r = 0; r < 2; r++) for (int i = 1; i < w; i++) {
                int p = (r * w + i) * 2, prev = p - 2;
                int v = (gv[r * w + i] - gv[r * w + i - 1]) & 0xFFFF;
                gd[p] = (byte) (v >> 8); gd[p + 1] = (byte) v;
            }
            Tiff t = new Tiff(w, 2); t.le = false; t.bits = 16; t.photometric = 1; t.predictor = 2; t.compression = 8;
            t.strips.add(deflate(gd, false));
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            for (int i = 0; i < gv.length; i++) { int v = gv[i] >> 8; expectPixel(img, i % w, i / w, rgb(v, v, v)); }
        }

        // Large image is subsampled to <= 4M output pixels.
        {
            int w = 3000, h = 2000;
            byte[] data = new byte[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) data[y * w + x] = (byte) (x + y);
            Tiff t = new Tiff(w, h); t.photometric = 1; t.strips.add(data);
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            check(img.width == 1500 && img.height == 1000, "subsample size " + img.width + "x" + img.height);
            for (int[] p : new int[][]{{0, 0}, {1, 0}, {0, 1}, {749, 499}, {1499, 999}}) {
                int v = (p[0] * 2 + p[1] * 2) & 255;
                expectPixel(img, p[0], p[1], rgb(v, v, v));
            }
        }

        // Thumbnail limit: small output cap forces a bigger subsample step.
        {
            BufferedImage src = new BufferedImage(120, 90, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 90; y++) for (int x = 0; x < 120; x++) src.setRGB(x, y, ((x * 2) << 16) | ((y * 2) << 8) | ((x * y) & 255));
            TiffDecoder.Image thumb = TiffDecoder.decode(writeImageIo(src, "LZW"), 100);
            check(thumb.width * thumb.height <= 100, "thumb pixels " + thumb.width + "x" + thumb.height);
            check(thumb.width == 11 && thumb.height == 9, "thumb size " + thumb.width + "x" + thumb.height);
            expectPixel(thumb, 1, 1, src.getRGB(11, 11));
        }

        // CMYK: naive conversion without ICC profile.
        {
            Tiff t = new Tiff(4, 1); t.samples = 4; t.photometric = 5;
            t.strips.add(new byte[]{0, 0, 0, 0, (byte) 255, 0, 0, 0, 0, 0, 0, (byte) 255, (byte) 128, 0, 0, 64});
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            expectPixel(img, 0, 0, rgb(255, 255, 255));
            expectPixel(img, 1, 0, rgb(0, 255, 255));
            expectPixel(img, 2, 0, rgb(0, 0, 0));
            expectPixel(img, 3, 0, rgb(95, 191, 191));
        }

        // CCITT RLE: byte-aligned rows without EOL; fax "white" is sample 0, so photometric 1 shows it black.
        {
            Tiff t = new Tiff(4, 1); t.bits = 1; t.photometric = 1; t.compression = 2;
            t.strips.add(new byte[]{0x7C}); // white run 2 (0111) + black run 2 (11) + pad
            TiffDecoder.Image img = TiffDecoder.decode(t.build());
            expectPixel(img, 0, 0, rgb(0, 0, 0));
            expectPixel(img, 1, 0, rgb(0, 0, 0));
            expectPixel(img, 2, 0, rgb(255, 255, 255));
            expectPixel(img, 3, 0, rgb(255, 255, 255));
        }

        // Rejections.
        expectBad(new byte[]{0, 1, 2, 3, 4, 5, 6, 7}, "garbage");
        Tiff ccitt = new Tiff(8, 8); ccitt.compression = 3; ccitt.strips.add(new byte[8]);
        expectBad(ccitt.build(), "CCITT on non-bilevel");
        Tiff tiled = new Tiff(8, 8); tiled.tileTag = true; tiled.strips.add(new byte[8]); tiled.rowsPerStrip = 1;
        expectBad(tiled.build(), "tiled without tile length");
        Tiff jpeg = new Tiff(8, 8); jpeg.compression = 7; jpeg.strips.add(new byte[8]);
        expectBad(jpeg.build(), "JPEG compression");
    }

    static final class CountingSource implements TiffDecoder.Source {
        final byte[] d;
        long read;
        CountingSource(byte[] d) { this.d = d; }
        @Override public long length() { return d.length; }
        @Override public byte[] read(long off, int len) throws IOException {
            read += len;
            return java.util.Arrays.copyOfRange(d, (int) off, (int) off + len);
        }
    }

    static void sampledRows() throws Exception {
        for (boolean le : new boolean[]{true, false}) for (boolean pred : new boolean[]{false, true}) for (int bits : new int[]{8, 16}) {
            int w = 640, h = 480, samples = 3, rps = 17;
            int rowBytes = w * samples * bits / 8;
            Tiff t = new Tiff(w, h);
            t.le = le; t.bits = bits; t.samples = samples; t.photometric = 2; t.rowsPerStrip = rps;
            if (pred) t.predictor = 2;
            byte[] all = new byte[w * h * rowBytes / w];
            for (int y = 0; y < h; y++) {
                byte[] rowsrc = new byte[rowBytes];
                if (bits == 8) {
                    for (int x = 0; x < w; x++) for (int c = 0; c < samples; c++) rowsrc[x * samples + c] = (byte) (x * 3 + y * 5 + c * 40);
                } else {
                    for (int x = 0; x < w; x++) for (int c = 0; c < samples; c++) {
                        int v = (x * 7919 + y * 104729 + c * 15485) & 0xFFFF;
                        int p = (x * samples + c) * 2;
                        rowsrc[p] = (byte) (le ? v & 255 : v >> 8);
                        rowsrc[p + 1] = (byte) (le ? v >> 8 : v & 255);
                    }
                }
                if (pred) {
                    if (bits == 8) for (int i = rowBytes - 1; i >= samples; i--) rowsrc[i] = (byte) (rowsrc[i] - rowsrc[i - samples]);
                    else for (int i = w * samples - 1; i >= samples; i--) {
                        int p = i * 2, q = (i - samples) * 2;
                        int v = (le ? (rowsrc[p] & 255) | (rowsrc[p + 1] & 255) << 8 : (rowsrc[p] & 255) << 8 | (rowsrc[p + 1] & 255));
                        int pv = (le ? (rowsrc[q] & 255) | (rowsrc[q + 1] & 255) << 8 : (rowsrc[q] & 255) << 8 | (rowsrc[q + 1] & 255));
                        int dv = (v - pv) & 0xFFFF;
                        rowsrc[p] = (byte) (le ? dv & 255 : dv >> 8);
                        rowsrc[p + 1] = (byte) (le ? dv >> 8 : dv & 255);
                    }
                }
                System.arraycopy(rowsrc, 0, all, y * rowBytes, rowBytes);
            }
            for (int sy = 0; sy < h; sy += rps) {
                int n = Math.min(rps, h - sy);
                byte[] strip = new byte[n * rowBytes];
                System.arraycopy(all, sy * rowBytes, strip, 0, strip.length);
                t.strips.add(strip);
            }
            byte[] full = t.build();
            CountingSource src = new CountingSource(full);
            TiffDecoder.Sampled plan = TiffDecoder.sample(src, 100);
            check(plan != null, "sampled null " + le + "/" + pred + "/" + bits);
            TiffDecoder.Image got = plan.decode(plan.fetchRows());
            TiffDecoder.Image want = TiffDecoder.decode(full, 100);
            check(got.width == want.width && got.height == want.height, "sampled size " + got.width + "x" + got.height);
            for (int i = 0; i < want.argb.length; i++) check(got.argb[i] == want.argb[i], "sampled pixel " + i);
            check(src.read < full.length / 3, "sampled read too much: " + src.read + " of " + full.length);
        }
        // Compressed and tiled files decline sampling (caller falls back to a full read).
        Tiff lzw = new Tiff(8, 8); lzw.compression = 5; lzw.strips.add(new byte[8]);
        check(TiffDecoder.sample(new CountingSource(lzw.build()), 10) == null, "compressed sampled");
        Tiff tiled = new Tiff(8, 8); tiled.tileTag = true; tiled.strips.add(new byte[8]); tiled.rowsPerStrip = 1;
        check(TiffDecoder.sample(new CountingSource(tiled.build()), 10) == null, "tiled sampled");
    }

    static void expectBad(byte[] data, String what) {
        try {
            TiffDecoder.decode(data);
            check(false, "should reject " + what);
        } catch (IOException expected) {
            checks++;
        }
    }

    static byte[] deflate(byte[] data, boolean nowrap) {
        Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, nowrap);
        d.setInput(data);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        d.end();
        return out.toByteArray();
    }

    /** Tiny baseline TIFF writer for handcrafted cases. */
    static final class Tiff {
        boolean le = true, tileTag = false;
        int width, height, bits = 8, samples = 1, photometric = 1, compression = 1, rowsPerStrip, predictor = 1;
        int[] colormap;
        final List<byte[]> strips = new ArrayList<>();

        Tiff(int w, int h) { width = w; height = h; rowsPerStrip = h; }

        static final class Entry {
            final int tag, type;
            final long[] vals;
            Entry(int tag, int type, long... vals) { this.tag = tag; this.type = type; this.vals = vals; }
        }

        byte[] build() {
            List<Entry> es = new ArrayList<>();
            es.add(new Entry(256, 4, width));
            es.add(new Entry(257, 4, height));
            long[] bps = new long[Math.max(1, samples)];
            for (int i = 0; i < bps.length; i++) bps[i] = bits;
            es.add(new Entry(258, 3, bps));
            es.add(new Entry(259, 3, compression));
            es.add(new Entry(262, 3, photometric));
            long[] offs = new long[strips.size()], cnts = new long[strips.size()];
            es.add(new Entry(273, 4, offs));
            es.add(new Entry(277, 3, samples));
            es.add(new Entry(278, 4, rowsPerStrip));
            es.add(new Entry(279, 4, cnts));
            es.add(new Entry(284, 3, 1));
            es.add(new Entry(317, 3, predictor));
            if (colormap != null) {
                long[] cm = new long[colormap.length];
                for (int i = 0; i < cm.length; i++) cm[i] = colormap[i];
                es.add(new Entry(320, 3, cm));
            }
            if (tileTag) es.add(new Entry(322, 3, 16));
            es.sort(Comparator.comparingInt(e -> e.tag));

            int extraSize = 0;
            for (Entry e : es) { int b = e.vals.length * (e.type == 3 ? 2 : 4); if (b > 4) extraSize += (b + 1) & ~1; }
            int extraPos = 8 + 2 + es.size() * 12 + 4;
            int[] extraAt = new int[es.size()];
            int cur = extraPos;
            for (int i = 0; i < es.size(); i++) {
                Entry e = es.get(i);
                int b = e.vals.length * (e.type == 3 ? 2 : 4);
                if (b > 4) { extraAt[i] = cur; cur += (b + 1) & ~1; }
            }
            int stripPos = cur;
            for (int i = 0; i < strips.size(); i++) { offs[i] = stripPos; cnts[i] = strips.get(i).length; stripPos += strips.get(i).length; }

            byte[] out = new byte[stripPos];
            out[0] = (byte) (le ? 'I' : 'M'); out[1] = out[0];
            w16(out, 2, 42); w32(out, 4, 8);
            w16(out, 8, es.size());
            int p = 10;
            for (int i = 0; i < es.size(); i++) {
                Entry e = es.get(i);
                w16(out, p, e.tag); w16(out, p + 2, e.type); w32(out, p + 4, e.vals.length);
                int bytes = e.vals.length * (e.type == 3 ? 2 : 4);
                int q = bytes <= 4 ? p + 8 : extraAt[i];
                if (bytes > 4) w32(out, p + 8, q);
                for (long val : e.vals) {
                    if (e.type == 3) { w16(out, q, (int) val); q += 2; } else { w32(out, q, (int) val); q += 4; }
                }
                p += 12;
            }
            w32(out, p, 0);
            int sp = cur;
            for (byte[] s : strips) { System.arraycopy(s, 0, out, sp, s.length); sp += s.length; }
            return out;
        }

        private void w16(byte[] b, int p, int v) { b[p] = (byte) (le ? v & 255 : v >> 8 & 255); b[p + 1] = (byte) (le ? v >> 8 & 255 : v & 255); }
        private void w32(byte[] b, int p, int v) {
            if (le) { b[p] = (byte) v; b[p + 1] = (byte) (v >> 8); b[p + 2] = (byte) (v >> 16); b[p + 3] = (byte) (v >> 24); }
            else { b[p] = (byte) (v >> 24); b[p + 1] = (byte) (v >> 16); b[p + 2] = (byte) (v >> 8); b[p + 3] = (byte) v; }
        }
    }
}
