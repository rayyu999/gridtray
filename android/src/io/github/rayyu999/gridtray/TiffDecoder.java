package io.github.rayyu999.gridtray;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Minimal baseline TIFF decoder (strip-based, chunky).
 * Pure Java on purpose: Android has no TIFF decoder and this can be tested on a desktop JVM.
 * shortcut: no CCITT/JPEG compression, tiles, BigTIFF, planar, orientation tag or alpha; add when users report such files.
 */
final class TiffDecoder {
    static final class Image {
        final int width, height;
        final int[] argb;
        Image(int width, int height, int[] argb) { this.width = width; this.height = height; this.argb = argb; }
    }

    private static final int MAX_OUT_PIXELS = 4_000_000;
    private static final int TAG_WIDTH = 256, TAG_HEIGHT = 257, TAG_BITS = 258, TAG_COMPRESSION = 259,
        TAG_PHOTOMETRIC = 262, TAG_STRIP_OFFSETS = 273, TAG_SAMPLES = 277, TAG_ROWS_PER_STRIP = 278,
        TAG_STRIP_COUNTS = 279, TAG_PLANAR = 284, TAG_PREDICTOR = 317, TAG_COLORMAP = 320, TAG_TILE_WIDTH = 322;

    private TiffDecoder() { }

    static Image decode(byte[] d) throws IOException {
        if (d.length < 8) throw bad("不是有效的 TIFF 文件");
        boolean le;
        if (d[0] == 'I' && d[1] == 'I') le = true;
        else if (d[0] == 'M' && d[1] == 'M') le = false;
        else throw bad("不是有效的 TIFF 文件");
        if (u16(d, 2, le) != 42) throw bad("不支持的 TIFF 版本");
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

        if (tags.containsKey(TAG_TILE_WIDTH)) throw bad("暂不支持分块存储的 TIFF");
        long w0 = val(tags, TAG_WIDTH, 0), h0 = val(tags, TAG_HEIGHT, 0);
        if (w0 <= 0 || h0 <= 0 || w0 > 65535 || h0 > 65535) throw bad("TIFF 尺寸无效");
        int width = (int) w0, height = (int) h0;
        int compression = (int) val(tags, TAG_COMPRESSION, 1);
        if (compression != 1 && compression != 5 && compression != 8 && compression != 32946 && compression != 32773) {
            throw bad("不支持的 TIFF 压缩方式（" + compression + "）");
        }
        int photometric = (int) val(tags, TAG_PHOTOMETRIC, 1);
        int samples = (int) val(tags, TAG_SAMPLES, 1);
        int rowsPerStrip = (int) Math.min(val(tags, TAG_ROWS_PER_STRIP, height), height);
        if (rowsPerStrip <= 0) rowsPerStrip = height;
        if (val(tags, TAG_PLANAR, 1) != 1) throw bad("暂不支持分离通道的 TIFF");
        int predictor = (int) val(tags, TAG_PREDICTOR, 1);
        if (predictor != 1 && predictor != 2) throw bad("不支持的 TIFF 预测器");

        long[] bps = tags.get(TAG_BITS);
        int bits = bps == null ? 1 : (int) bps[0];
        if (bps != null) for (int i = 0; i < Math.min(samples, bps.length); i++) if (bps[i] != bits) throw bad("暂不支持该 TIFF 图像类型");
        boolean gray = (photometric == 0 || photometric == 1) && samples == 1 && (bits == 1 || bits == 8 || bits == 16);
        boolean rgb = photometric == 2 && bits == 8 && (samples == 3 || samples == 4);
        boolean palette = photometric == 3 && bits == 8 && samples == 1;
        if (!gray && !rgb && !palette) throw bad("暂不支持该 TIFF 图像类型");
        if (predictor == 2 && bits == 1) throw bad("暂不支持该 TIFF 图像类型");
        long[] cmap = tags.get(TAG_COLORMAP);
        if (palette && (cmap == null || cmap.length < 768)) throw bad("TIFF 文件已损坏");

        long rowBytesL = ((long) width * samples * bits + 7) / 8;
        if (rowBytesL > 4_000_000) throw bad("TIFF 尺寸无效");
        int rowBytes = (int) rowBytesL;
        long[] offsets = tags.get(TAG_STRIP_OFFSETS);
        if (offsets == null || offsets.length == 0) throw bad("TIFF 缺少图像数据");
        int strips = (height + rowsPerStrip - 1) / rowsPerStrip;
        if (offsets.length < strips) throw bad("TIFF 文件已损坏");
        long[] counts = tags.get(TAG_STRIP_COUNTS);
        if (counts == null) {
            if (compression != 1) throw bad("TIFF 文件已损坏");
            counts = new long[strips];
            for (int s = 0; s < strips; s++) counts[s] = (long) Math.min(rowsPerStrip, height - s * rowsPerStrip) * rowBytes;
        }
        if (counts.length < strips) throw bad("TIFF 文件已损坏");

        int step = 1;
        while ((long) ((width + step - 1) / step) * ((height + step - 1) / step) > MAX_OUT_PIXELS) step++;
        int outW = (width + step - 1) / step, outH = (height + step - 1) / step;
        int[] argb = new int[outW * outH];

        for (int s = 0; s < strips; s++) {
            int y0 = s * rowsPerStrip;
            int rows = Math.min(rowsPerStrip, height - y0);
            int need = rows * rowBytes;
            if (need > 256 * 1024 * 1024) throw bad("TIFF 图像过大");
            long off = offsets[s], cnt = counts[s];
            if (off < 0 || cnt < 0 || off + cnt > d.length) throw bad("TIFF 文件已损坏");
            byte[] row = decompress(d, (int) off, (int) cnt, compression, need);
            if (predictor == 2) undoPredictor(row, rows, width, rowBytes, samples, bits, le);
            for (int r = 0; r < rows; r++) {
                int y = y0 + r;
                if (y % step != 0) continue;
                int base = (y / step) * outW, rp = r * rowBytes;
                for (int ox = 0, sx = 0; ox < outW; ox++, sx += step) {
                    int c;
                    if (gray) {
                        int v = bits == 1 ? (((row[rp + (sx >> 3)] >> (7 - (sx & 7))) & 1) * 255)
                            : bits == 8 ? (row[rp + sx] & 0xFF) : (u16(row, rp + sx * 2, le) >>> 8);
                        if (photometric == 0) v = 255 - v; // WhiteIsZero
                        c = (v << 16) | (v << 8) | v;
                    } else if (rgb) {
                        int p = rp + sx * samples;
                        c = ((row[p] & 0xFF) << 16) | ((row[p + 1] & 0xFF) << 8) | (row[p + 2] & 0xFF);
                    } else {
                        int idx = row[rp + sx] & 0xFF;
                        c = ((int) (cmap[idx] >> 8) << 16) | ((int) (cmap[256 + idx] >> 8) << 8) | (int) (cmap[512 + idx] >> 8);
                    }
                    argb[base + ox] = 0xFF000000 | c;
                }
            }
        }
        return new Image(outW, outH, argb);
    }

    private static boolean wanted(int tag) {
        return tag == TAG_WIDTH || tag == TAG_HEIGHT || tag == TAG_BITS || tag == TAG_COMPRESSION
            || tag == TAG_PHOTOMETRIC || tag == TAG_STRIP_OFFSETS || tag == TAG_SAMPLES || tag == TAG_ROWS_PER_STRIP
            || tag == TAG_STRIP_COUNTS || tag == TAG_PLANAR || tag == TAG_PREDICTOR || tag == TAG_COLORMAP
            || tag == TAG_TILE_WIDTH;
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
            for (int r = 0; r < rows; r++) {
                int rp = r * rowBytes;
                for (int i = 1; i < width; i++) {
                    int p = rp + i * 2;
                    int v = (u16(row, p, le) + u16(row, p - 2, le)) & 0xFFFF;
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
