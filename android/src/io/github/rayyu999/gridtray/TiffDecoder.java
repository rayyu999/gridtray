package io.github.rayyu999.gridtray;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Minimal baseline TIFF decoder (strips or tiles, chunky).
 * Pure Java on purpose: Android has no TIFF decoder and this can be tested on a desktop JVM.
 * shortcut: no JPEG compression, BigTIFF, planar, YCbCr, orientation tag or alpha; add when users report such files.
 */
final class TiffDecoder {
    static final class Image {
        final int width, height;
        final int[] argb;
        Image(int width, int height, int[] argb) { this.width = width; this.height = height; this.argb = argb; }
    }

    static final int MAX_OUT_PIXELS = 4_000_000;
    private static final int MAX_BLOCK_BYTES = 256 * 1024 * 1024;
    private static final int TAG_WIDTH = 256, TAG_HEIGHT = 257, TAG_BITS = 258, TAG_COMPRESSION = 259,
        TAG_PHOTOMETRIC = 262, TAG_FILL_ORDER = 266, TAG_STRIP_OFFSETS = 273, TAG_SAMPLES = 277,
        TAG_ROWS_PER_STRIP = 278, TAG_STRIP_COUNTS = 279, TAG_PLANAR = 284, TAG_T4_OPTIONS = 292,
        TAG_PREDICTOR = 317, TAG_COLORMAP = 320, TAG_TILE_WIDTH = 322, TAG_TILE_LENGTH = 323,
        TAG_TILE_OFFSETS = 324, TAG_TILE_COUNTS = 325;

    private TiffDecoder() { }

    static Image decode(byte[] d) throws IOException { return decode(d, MAX_OUT_PIXELS); }

    static Image decode(byte[] d, int maxPixels) throws IOException {
        if (d.length < 8) throw bad("不是有效的 TIFF 文件");
        boolean le;
        if (d[0] == 'I' && d[1] == 'I') le = true;
        else if (d[0] == 'M' && d[1] == 'M') le = false;
        else throw bad("不是有效的 TIFF 文件");
        int magic = u16(d, 2, le);
        if (magic == 43) throw bad("暂不支持 BigTIFF 格式");
        if (magic != 42) throw bad("不支持的 TIFF 版本");
        long ifd = u32(d, 4, le);
        if (ifd < 8 || ifd + 2 > d.length) throw bad("TIFF 文件已损坏");
        int n = u16(d, (int) ifd, le);
        if (ifd + 2 + n * 12L > d.length) throw bad("TIFF 文件已损坏");

        Map<Integer, long[]> tags = new HashMap<>();
        for (int i = 0; i < n; i++) {
            int p = (int) ifd + 2 + i * 12;
            int tag = u16(d, p, le), type = u16(d, p + 2, le);
            long count = u32(d, p + 4, le);
            if (!wanted(tag)) continue;
            int size = type == 3 ? 2 : type == 4 ? 4 : 0;
            if (size == 0 || count < 1 || count > 1_000_000) throw bad("TIFF 文件已损坏");
            long bytes = count * size;
            long at = bytes <= 4 ? p + 8 : u32(d, p + 8, le);
            if (at < 0 || at + bytes > d.length) throw bad("TIFF 文件已损坏");
            long[] vals = new long[(int) count];
            for (int j = 0; j < count; j++) {
                vals[j] = size == 2 ? u16(d, (int) (at + j * 2), le) : u32(d, (int) (at + j * 4), le);
            }
            tags.put(tag, vals);
        }

        long w0 = val(tags, TAG_WIDTH, 0), h0 = val(tags, TAG_HEIGHT, 0);
        if (w0 <= 0 || h0 <= 0 || w0 > 65535 || h0 > 65535) throw bad("TIFF 尺寸无效");
        int width = (int) w0, height = (int) h0;
        int compression = (int) val(tags, TAG_COMPRESSION, 1);
        if (compression != 1 && compression != 2 && compression != 3 && compression != 4 && compression != 5
            && compression != 8 && compression != 32946 && compression != 32773) {
            throw bad("不支持的 TIFF 压缩方式（" + compression + "）");
        }
        int photometric = (int) val(tags, TAG_PHOTOMETRIC, 1);
        int samples = (int) val(tags, TAG_SAMPLES, 1);
        int fillOrder = (int) val(tags, TAG_FILL_ORDER, 1);
        if (fillOrder != 1 && fillOrder != 2) throw bad("不支持的 TIFF 填充顺序");
        if (val(tags, TAG_PLANAR, 1) != 1) throw bad("暂不支持分离通道的 TIFF");
        int predictor = (int) val(tags, TAG_PREDICTOR, 1);
        if (predictor != 1 && predictor != 2) throw bad("不支持的 TIFF 预测器");

        long[] bps = tags.get(TAG_BITS);
        int bits = bps == null ? 1 : (int) bps[0];
        if (bps != null) for (int i = 0; i < Math.min(samples, bps.length); i++) if (bps[i] != bits) throw bad("暂不支持该 TIFF 图像类型");
        boolean gray = (photometric == 0 || photometric == 1) && samples == 1 && (bits == 1 || bits == 8 || bits == 16);
        boolean rgb = photometric == 2 && (bits == 8 || bits == 16) && (samples == 3 || samples == 4);
        boolean cmyk = photometric == 5 && bits == 8 && samples == 4;
        boolean palette = photometric == 3 && bits == 8 && samples == 1;
        if (!gray && !rgb && !cmyk && !palette) {
            throw bad("暂不支持该 TIFF 图像类型（颜色模式 " + photometric + "，" + bits + " 位，" + samples + " 通道）");
        }
        boolean bilevel = gray && bits == 1;
        boolean ccitt = compression == 2 || compression == 3 || compression == 4;
        if (ccitt && !bilevel) throw bad("CCITT 传真压缩仅支持 1 位黑白图");
        if (predictor == 2 && bits == 1) throw bad("暂不支持该 TIFF 图像类型");
        long[] cmap = tags.get(TAG_COLORMAP);
        if (palette && (cmap == null || cmap.length < 768)) throw bad("TIFF 文件已损坏");
        int t4Options = (int) val(tags, TAG_T4_OPTIONS, 0);

        boolean tiled = tags.containsKey(TAG_TILE_WIDTH) || tags.containsKey(TAG_TILE_OFFSETS);
        int blockW, blockH, cols, blockRows;
        long[] offsets, counts;
        if (tiled) {
            blockW = (int) val(tags, TAG_TILE_WIDTH, 0);
            blockH = (int) val(tags, TAG_TILE_LENGTH, 0);
            if (blockW <= 0 || blockH <= 0 || blockW > 65535 || blockH > 65535) throw bad("TIFF 尺寸无效");
            cols = (width + blockW - 1) / blockW;
            blockRows = (height + blockH - 1) / blockH;
            offsets = tags.get(TAG_TILE_OFFSETS);
            counts = tags.get(TAG_TILE_COUNTS);
            if (offsets == null) throw bad("TIFF 缺少图像数据");
        } else {
            blockW = width;
            blockH = (int) Math.min(val(tags, TAG_ROWS_PER_STRIP, height), height);
            if (blockH <= 0) blockH = height;
            cols = 1;
            blockRows = (height + blockH - 1) / blockH;
            offsets = tags.get(TAG_STRIP_OFFSETS);
            counts = tags.get(TAG_STRIP_COUNTS);
            if (offsets == null || offsets.length == 0) throw bad("TIFF 缺少图像数据");
        }
        int blocks = cols * blockRows;
        if (offsets.length < blocks) throw bad("TIFF 文件已损坏");
        long blockRowBytesL = ((long) blockW * samples * bits + 7) / 8;
        if (blockRowBytesL > 4_000_000) throw bad("TIFF 尺寸无效");
        int blockRowBytes = (int) blockRowBytesL;
        if (counts == null) {
            if (compression != 1) throw bad("TIFF 文件已损坏");
            counts = new long[blocks];
            for (int i = 0; i < blocks; i++) {
                int bh = tiled ? blockH : Math.min(blockH, height - (i / cols) * blockH);
                counts[i] = (long) bh * blockRowBytes;
            }
        }
        if (counts.length < blocks) throw bad("TIFF 文件已损坏");

        int step = 1, limit = Math.max(1, maxPixels);
        while ((long) ((width + step - 1) / step) * ((height + step - 1) / step) > limit) step++;
        int outW = (width + step - 1) / step, outH = (height + step - 1) / step;
        int[] argb = new int[outW * outH];

        Ctx ctx = new Ctx();
        ctx.argb = argb; ctx.outW = outW; ctx.height = height; ctx.step = step; ctx.width = width;
        ctx.bits = bits; ctx.samples = samples; ctx.photometric = photometric; ctx.le = le;
        ctx.gray = gray; ctx.bilevel = bilevel; ctx.rgb = rgb; ctx.cmyk = cmyk; ctx.cmap = cmap;

        for (int by = 0; by < blockRows; by++) {
            int blockY = by * blockH;
            int rows = tiled ? blockH : Math.min(blockH, height - blockY);
            long needL = (long) rows * blockRowBytes;
            if (needL > MAX_BLOCK_BYTES) throw bad("TIFF 图像过大");
            int need = (int) needL;
            for (int bx = 0; bx < cols; bx++) {
                int bi = by * cols + bx;
                long off = offsets[bi], cnt = counts[bi];
                if (off < 0 || cnt < 0 || off + cnt > d.length) throw bad("TIFF 文件已损坏");
                byte[] data;
                int dataOff = 0;
                if (ccitt) {
                    data = decodeFax(d, (int) off, (int) cnt, blockW, rows, compression, t4Options, fillOrder);
                } else if (compression == 1 && predictor != 2) {
                    if (cnt < need) throw bad("TIFF 文件已损坏");
                    data = d;
                    dataOff = (int) off;
                } else {
                    data = decompress(d, (int) off, (int) cnt, compression, need);
                    if (predictor == 2) undoPredictor(data, rows, blockW, blockRowBytes, samples, bits, le);
                }
                ctx.paint(bx * blockW, blockY, blockW, rows, data, dataOff, blockRowBytes);
            }
        }
        return new Image(outW, outH, argb);
    }

    /** Random-access byte source; used to fetch only sampled rows of a remote uncompressed TIFF. */
    interface Source extends java.io.Closeable {
        long length();
        byte[] read(long off, int len) throws IOException;
        @Override default void close() {}
    }

    /**
     * Plan for a thumbnail of an uncompressed, strip-based remote TIFF by reading only every step-th row.
     * sample() parses the header only; fetchRows() reads the sampled rows outside any decode lock;
     * decode() builds the image (callers serialize it with other decodes). Returns null when the file needs a full read.
     * shortcut: rows are fetched one range request at a time, one after another; parallelize if remote thumbnails feel slow.
     */
    static final class Sampled {
        final int width, height, outW, outH, step, bits, samples, photometric, predictor, blockH, blockRows, rowBytes;
        final boolean le;
        final long[] offsets, counts;
        final long length;
        private final Source src;

        private Sampled(Source src, long length, int width, int height, int outW, int outH, int step, int bits, int samples,
                        int photometric, int predictor, boolean le, int blockH, int blockRows, int rowBytes,
                        long[] offsets, long[] counts) {
            this.src = src; this.length = length; this.width = width; this.height = height; this.outW = outW; this.outH = outH;
            this.step = step; this.bits = bits; this.samples = samples; this.photometric = photometric;
            this.predictor = predictor; this.le = le; this.blockH = blockH; this.blockRows = blockRows;
            this.rowBytes = rowBytes; this.offsets = offsets; this.counts = counts;
        }

        byte[] fetchRows() throws IOException {
            byte[] rows = new byte[rowBytes * outH];
            for (int oy = 0; oy < outH; oy++) {
                int gy = oy * step;
                int si = gy / blockH, rowIn = gy - si * blockH;
                int stripRows = Math.min(blockH, height - si * blockH);
                if (si >= blockRows || rowIn >= stripRows) throw bad("TIFF 文件已损坏");
                long off = offsets[si] + (long) rowIn * rowBytes;
                long cnt = counts == null ? (long) stripRows * rowBytes : counts[si];
                if (cnt < (long) (rowIn + 1) * rowBytes || off < 0 || off + rowBytes > length) throw bad("TIFF 文件已损坏");
                byte[] row = src.read(off, rowBytes);
                if (row == null || row.length != rowBytes) throw new IOException("读取失败");
                System.arraycopy(row, 0, rows, oy * rowBytes, rowBytes);
            }
            return rows;
        }

        Image decode(byte[] rows) throws IOException {
            byte[] synthetic = buildSynthetic(width, outH, bits, samples, photometric, predictor, le, rows, rowBytes);
            Image full = TiffDecoder.decode(synthetic, width * outH); // step 1: rows were already sampled vertically
            int[] small = new int[outW * outH];
            for (int y = 0; y < outH; y++) {
                int base = y * width, ob = y * outW;
                for (int x = 0; x < outW; x++) small[ob + x] = full.argb[base + x * step];
            }
            return new Image(outW, outH, small);
        }
    }

    static Sampled sample(Source src, int maxPixels) throws IOException {
        long length = src.length();
        if (length < 8) return null;
        Cache c = new Cache(src, length);
        byte[] first = c.slice(0, 8);
        boolean le;
        if (first[0] == 'I' && first[1] == 'I') le = true;
        else if (first[0] == 'M' && first[1] == 'M') le = false;
        else return null;
        if (u16(first, 2, le) != 42) return null;
        long ifd = u32(first, 4, le);
        if (ifd < 8 || ifd + 2 > length) return null;
        byte[] nb = c.slice(ifd, 2);
        int n = u16(nb, 0, le);
        if (n < 1 || n > 1000) return null;
        byte[] entries = c.slice(ifd + 2, n * 12);
        Map<Integer, long[]> tags = new HashMap<>();
        for (int i = 0; i < n; i++) {
            int p = i * 12;
            int tag = u16(entries, p, le), type = u16(entries, p + 2, le);
            long count = u32(entries, p + 4, le);
            if (!wanted(tag)) continue;
            int size = type == 3 ? 2 : type == 4 ? 4 : 0;
            if (size == 0 || count < 1 || count > 1_000_000) return null;
            long bytes = count * size;
            if (bytes > 4_000_000) return null;
            long at = bytes <= 4 ? ifd + 2 + p + 8 : u32(entries, p + 8, le);
            byte[] raw = c.slice(at, (int) bytes);
            long[] vals = new long[(int) count];
            for (int j = 0; j < count; j++) {
                vals[j] = size == 2 ? u16(raw, j * 2, le) : u32(raw, j * 4, le);
            }
            tags.put(tag, vals);
        }
        long w0 = val(tags, TAG_WIDTH, 0), h0 = val(tags, TAG_HEIGHT, 0);
        if (w0 <= 0 || h0 <= 0 || w0 > 65535 || h0 > 65535) return null;
        int width = (int) w0, height = (int) h0;
        if (val(tags, TAG_COMPRESSION, 1) != 1) return null;
        if (val(tags, TAG_FILL_ORDER, 1) != 1) return null;
        if (val(tags, TAG_PLANAR, 1) != 1) return null;
        if (tags.containsKey(TAG_TILE_WIDTH) || tags.containsKey(TAG_TILE_OFFSETS)) return null;
        int predictor = (int) val(tags, TAG_PREDICTOR, 1);
        if (predictor != 1 && predictor != 2) return null;
        int photometric = (int) val(tags, TAG_PHOTOMETRIC, 1);
        int samples = (int) val(tags, TAG_SAMPLES, 1);
        long[] bps = tags.get(TAG_BITS);
        int bits = bps == null ? 1 : (int) bps[0];
        if (bps != null) for (int i = 0; i < Math.min(samples, bps.length); i++) if (bps[i] != bits) return null;
        boolean gray = (photometric == 0 || photometric == 1) && samples == 1 && (bits == 8 || bits == 16);
        boolean rgb = photometric == 2 && (bits == 8 || bits == 16) && (samples == 3 || samples == 4);
        boolean cmyk = photometric == 5 && bits == 8 && samples == 4;
        if (!gray && !rgb && !cmyk) return null;

        int blockH = (int) Math.min(val(tags, TAG_ROWS_PER_STRIP, height), height);
        if (blockH <= 0) blockH = height;
        int blockRows = (height + blockH - 1) / blockH;
        long[] offsets = tags.get(TAG_STRIP_OFFSETS);
        if (offsets == null || offsets.length < blockRows) return null;
        long[] counts = tags.get(TAG_STRIP_COUNTS);
        long rowBytesL = ((long) width * samples * bits + 7) / 8;
        if (rowBytesL > 4_000_000) return null;
        int rowBytes = (int) rowBytesL;
        if (counts != null && counts.length < blockRows) return null;

        int step = 1, limit = Math.max(1, maxPixels);
        while ((long) ((width + step - 1) / step) * ((height + step - 1) / step) > limit) step++;
        int outW = (width + step - 1) / step, outH = (height + step - 1) / step;
        if ((long) width * outH > 4_000_000) return null;
        if ((long) rowBytes * outH > 64 * 1024 * 1024) return null;
        return new Sampled(src, length, width, height, outW, outH, step, bits, samples, photometric, predictor,
            le, blockH, blockRows, rowBytes, offsets, counts);
    }

    private static byte[] buildSynthetic(int width, int height, int bits, int samples, int photometric, int predictor,
                                         boolean le, byte[] rows, int rowBytes) throws IOException {
        int entries = 11;
        int ifdLen = 2 + entries * 12 + 4;
        int bitsExtra = samples > 1 ? samples * 2 : 0;
        int dataOff = 8 + ifdLen + bitsExtra;
        long total = dataOff + (long) rows.length;
        if (total > Integer.MAX_VALUE) throw bad("TIFF 图像过大");
        byte[] d = new byte[(int) total];
        d[0] = d[1] = (byte) (le ? 'I' : 'M');
        put16(d, 2, 42, le);
        put32(d, 4, 8, le);
        int p = 8;
        put16(d, p, entries, le);
        p += 2;
        int extra = 8 + ifdLen;
        // tags must be written in ascending order for strict readers; our decoder accepts any order
        p = entry(d, p, 256, 4, 1, width, le);               // ImageWidth
        p = entry(d, p, 257, 4, 1, height, le);              // ImageLength
        p = entry(d, p, 258, 3, samples, samples > 1 ? extra : bits, le);
        if (samples > 1) for (int i = 0; i < samples; i++) put16(d, extra + i * 2, bits, le);
        p = entry(d, p, 259, 3, 1, 1, le);                   // Compression = none
        p = entry(d, p, 262, 3, 1, photometric, le);         // Photometric
        p = entry(d, p, 273, 4, 1, dataOff, le);             // StripOffsets
        p = entry(d, p, 277, 3, 1, samples, le);
        p = entry(d, p, 278, 4, 1, height, le);              // RowsPerStrip = all sampled rows
        p = entry(d, p, 279, 4, 1, rows.length, le);         // StripByteCounts
        p = entry(d, p, 284, 3, 1, 1, le);                   // PlanarConfiguration
        p = entry(d, p, 317, 3, 1, predictor, le);
        put32(d, p, 0, le);                                  // next IFD
        System.arraycopy(rows, 0, d, dataOff, rows.length);
        return d;
    }

    private static int entry(byte[] d, int p, int tag, int type, int count, long value, boolean le) {
        put16(d, p, tag, le);
        put16(d, p + 2, type, le);
        put32(d, p + 4, count, le);
        if (type == 3 && count == 1) put16(d, p + 8, (int) value, le);
        else put32(d, p + 8, value, le);
        return p + 12;
    }

    private static void put16(byte[] d, int p, int v, boolean le) {
        if (le) { d[p] = (byte) v; d[p + 1] = (byte) (v >> 8); }
        else { d[p] = (byte) (v >> 8); d[p + 1] = (byte) v; }
    }

    private static void put32(byte[] d, int p, long v, boolean le) {
        if (le) { d[p] = (byte) v; d[p + 1] = (byte) (v >> 8); d[p + 2] = (byte) (v >> 16); d[p + 3] = (byte) (v >> 24); }
        else { d[p] = (byte) (v >> 24); d[p + 1] = (byte) (v >> 16); d[p + 2] = (byte) (v >> 8); d[p + 3] = (byte) v; }
    }

    private static final class Cache {
        final Source src;
        final long length;
        static final int BLOCK = 16384;
        final Map<Long, byte[]> blocks = new LinkedHashMap<Long, byte[]>(8, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Long, byte[]> e) { return size() > 32; }
        };

        Cache(Source src, long length) { this.src = src; this.length = length; }

        byte[] slice(long off, int len) throws IOException {
            if (off < 0 || len < 0 || off + len > length) throw bad("TIFF 文件已损坏");
            byte[] out = new byte[len];
            int done = 0;
            while (done < len) {
                long at = off + done;
                long bi = at / BLOCK;
                int in = (int) (at % BLOCK);
                byte[] b = blocks.get(bi);
                if (b == null) {
                    int want = (int) Math.min(BLOCK, length - bi * BLOCK);
                    b = src.read(bi * BLOCK, want);
                    if (b == null || b.length != want) throw new IOException("读取失败");
                    blocks.put(bi, b);
                }
                int n = Math.min(len - done, b.length - in);
                System.arraycopy(b, in, out, done, n);
                done += n;
            }
            return out;
        }
    }

    private static byte[] decodeFax(byte[] d, int off, int len, int width, int rows, int compression, int t4Options,
                                    int fillOrder) throws IOException {
        if (fillOrder == 2) {
            byte[] rev = new byte[len];
            for (int i = 0; i < len; i++) rev[i] = (byte) (Integer.reverse(d[off + i] & 0xFF) >>> 24);
            return FaxDecoder.decode(rev, 0, len, width, rows, compression, t4Options);
        }
        return FaxDecoder.decode(d, off, len, width, rows, compression, t4Options);
    }

    private static final class Ctx {
        int[] argb;
        int outW, height, step, width, bits, samples, photometric;
        boolean le, gray, bilevel, rgb, cmyk;
        long[] cmap;

        void paint(int blockX, int blockY, int blockW, int rows, byte[] data, int dataOff, int rowBytes) {
            int sx0 = ((blockX + step - 1) / step) * step;
            int blockEnd = Math.min(blockX + blockW, width);
            for (int r = 0; r < rows; r++) {
                int gy = blockY + r;
                if (gy >= height) break;
                if (gy % step != 0) continue;
                int base = (gy / step) * outW, rp = dataOff + r * rowBytes;
                for (int sx = sx0; sx < blockEnd; sx += step) {
                    int lx = sx - blockX, c;
                    if (gray) {
                        int v = bilevel ? (((data[rp + (lx >> 3)] >> (7 - (lx & 7))) & 1) * 255)
                            : bits == 8 ? (data[rp + lx] & 0xFF) : (u16(data, rp + lx * 2, le) >>> 8);
                        if (photometric == 0) v = 255 - v; // WhiteIsZero
                        c = (v << 16) | (v << 8) | v;
                    } else if (rgb) {
                        if (bits == 16) {
                            int p = rp + lx * samples * 2 + (le ? 1 : 0); // high byte of each 16-bit sample
                            c = ((data[p] & 0xFF) << 16) | ((data[p + 2] & 0xFF) << 8) | (data[p + 4] & 0xFF);
                        } else {
                            int p = rp + lx * samples;
                            c = ((data[p] & 0xFF) << 16) | ((data[p + 1] & 0xFF) << 8) | (data[p + 2] & 0xFF);
                        }
                    } else if (cmyk) {
                        int p = rp + lx * 4;
                        int k = 255 - (data[p + 3] & 0xFF);
                        c = (((255 - (data[p] & 0xFF)) * k / 255) << 16)
                            | (((255 - (data[p + 1] & 0xFF)) * k / 255) << 8)
                            | ((255 - (data[p + 2] & 0xFF)) * k / 255);
                    } else {
                        int idx = data[rp + lx] & 0xFF;
                        c = ((int) (cmap[idx] >> 8) << 16) | ((int) (cmap[256 + idx] >> 8) << 8) | (int) (cmap[512 + idx] >> 8);
                    }
                    argb[base + sx / step] = 0xFF000000 | c;
                }
            }
        }
    }

    private static boolean wanted(int tag) {
        return tag == TAG_WIDTH || tag == TAG_HEIGHT || tag == TAG_BITS || tag == TAG_COMPRESSION
            || tag == TAG_PHOTOMETRIC || tag == TAG_FILL_ORDER || tag == TAG_STRIP_OFFSETS || tag == TAG_SAMPLES
            || tag == TAG_ROWS_PER_STRIP || tag == TAG_STRIP_COUNTS || tag == TAG_PLANAR || tag == TAG_T4_OPTIONS
            || tag == TAG_PREDICTOR || tag == TAG_COLORMAP || tag == TAG_TILE_WIDTH || tag == TAG_TILE_LENGTH
            || tag == TAG_TILE_OFFSETS || tag == TAG_TILE_COUNTS;
    }

    private static byte[] decompress(byte[] src, int off, int len, int compression, int need) throws IOException {
        if (off + len > src.length) throw bad("TIFF 文件已损坏");
        byte[] out;
        if (compression == 1) {
            if (len < need) throw bad("TIFF 文件已损坏");
            out = new byte[need];
            System.arraycopy(src, off, out, 0, need);
        } else if (compression == 5) {
            out = new byte[need];
            lzwDecode(src, off, len, out);
        } else if (compression == 32773) {
            out = new byte[need];
            packBits(src, off, len, out);
        } else {
            out = inflate(src, off, len, need, false);
            if (out == null) out = inflate(src, off, len, need, true); // some writers omit the zlib header
            if (out == null) throw bad("TIFF 解压失败");
        }
        return out;
    }

    private static void packBits(byte[] src, int off, int len, byte[] out) {
        int i = off, end = off + len, o = 0;
        while (i < end && o < out.length) {
            int n = src[i++];
            if (n >= 0) {
                for (int c = n + 1; c > 0 && i < end && o < out.length; c--) out[o++] = src[i++];
            } else if (n != -128 && i < end) {
                byte b = src[i++];
                for (int c = -n + 1; c > 0 && o < out.length; c--) out[o++] = b;
            }
        }
    }

    private static byte[] inflate(byte[] src, int off, int len, int need, boolean nowrap) {
        Inflater inf = new Inflater(nowrap);
        try {
            inf.setInput(src, off, len);
            byte[] out = new byte[need];
            int o = 0;
            while (o < need) {
                int n = inf.inflate(out, o, need - o);
                if (n == 0) break;
                o += n;
            }
            return o > 0 || inf.finished() ? out : null;
        } catch (DataFormatException e) {
            return null;
        } finally {
            inf.end();
        }
    }

    // TIFF LZW: MSB-first, 9–12 bit codes, width grows one code early (when next free code is 511/1023/2047).
    private static void lzwDecode(byte[] src, int off, int len, byte[] out) throws IOException {
        int[] prefix = new int[4096];
        byte[] suffix = new byte[4096], stack = new byte[4096];
        int pos = off, end = off + len, bitBuf = 0, bitCnt = 0;
        int nbits = 9, next = 258, old = -1, outPos = 0;
        byte first = 0;
        while (outPos < out.length) {
            while (bitCnt < nbits) {
                if (pos >= end) return;
                bitBuf = (bitBuf << 8) | (src[pos++] & 0xFF);
                bitCnt += 8;
            }
            bitCnt -= nbits;
            int code = (bitBuf >>> bitCnt) & ((1 << nbits) - 1);
            if (code == 256) { nbits = 9; next = 258; old = -1; continue; }
            if (code == 257) return;
            if (code > next || (code == next && old < 0)) throw bad("TIFF 数据损坏");
            int sp = 0, cur = code;
            if (cur == next) { stack[sp++] = first; cur = old; }
            while (cur >= 258) {
                if (sp >= 4096) throw bad("TIFF 数据损坏");
                stack[sp++] = suffix[cur];
                cur = prefix[cur];
            }
            stack[sp++] = (byte) cur;
            byte rowFirst = (byte) cur;
            for (int i = sp - 1; i >= 0 && outPos < out.length; i--) out[outPos++] = stack[i];
            if (old >= 0 && next < 4096) {
                prefix[next] = old; suffix[next] = rowFirst; next++;
                if (next == (1 << nbits) - 1 && nbits < 12) nbits++;
            }
            old = code; first = rowFirst;
        }
    }

    private static void undoPredictor(byte[] row, int rows, int width, int rowBytes, int samples, int bits, boolean le) {
        if (bits == 16) {
            int n = width * samples, strideBytes = samples * 2;
            for (int r = 0; r < rows; r++) {
                int rp = r * rowBytes;
                for (int i = samples; i < n; i++) {
                    int p = rp + i * 2;
                    int v = (u16(row, p, le) + u16(row, p - strideBytes, le)) & 0xFFFF;
                    row[p] = (byte) (le ? v : v >> 8);
                    row[p + 1] = (byte) (le ? v >> 8 : v);
                }
            }
        } else {
            int stride = samples;
            int n = width * samples;
            for (int r = 0; r < rows; r++) {
                int rp = r * rowBytes;
                for (int i = stride; i < n; i++) row[rp + i] = (byte) (row[rp + i] + row[rp + i - stride]);
            }
        }
    }

    private static long val(Map<Integer, long[]> tags, int tag, long fallback) {
        long[] v = tags.get(tag);
        return v == null || v.length == 0 ? fallback : v[0];
    }

    private static int u16(byte[] d, int p, boolean le) {
        return le ? (d[p] & 0xFF) | (d[p + 1] & 0xFF) << 8 : (d[p] & 0xFF) << 8 | (d[p + 1] & 0xFF);
    }

    private static long u32(byte[] d, int p, boolean le) {
        return le
            ? (d[p] & 0xFFL) | (d[p + 1] & 0xFFL) << 8 | (d[p + 2] & 0xFFL) << 16 | (d[p + 3] & 0xFFL) << 24
            : (d[p] & 0xFFL) << 24 | (d[p + 1] & 0xFFL) << 16 | (d[p + 2] & 0xFFL) << 8 | (d[p + 3] & 0xFFL);
    }

    private static IOException bad(String message) {
        return new IOException(message);
    }
}
