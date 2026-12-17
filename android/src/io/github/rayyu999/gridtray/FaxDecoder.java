package io.github.rayyu999.gridtray;

import java.io.IOException;

/**
 * CCITT fax decoder for TIFF compression 2 (RLE), 3 (Group 3 T.4) and 4 (Group 4 T.6).
 * Output is bilevel sample bytes, each row padded to a byte boundary; bit 1 = black (fax "white" runs are sample 0,
 * as TIFF readers such as libtiff and ImageIO render them regardless of PhotometricInterpretation).
 * shortcut: no uncompressed/extension modes; add when a real file needs them.
 */
final class FaxDecoder {
    private static final int WHITE = 0, BLACK = 1, PASS = 100, HORZ = 101;
    private static final int[] LUT_W = new int[1 << 13], LUT_B = new int[1 << 13];

    // ITU-T T.4 code tables, packed as (length << 16) | code
    private static final int[] WHITE_TERM = {
        (8 << 16) | 0x35, (6 << 16) | 0x7, (4 << 16) | 0x7, (4 << 16) | 0x8, (4 << 16) | 0xb, (4 << 16) | 0xc, (4 << 16) | 0xe, (4 << 16) | 0xf,
        (5 << 16) | 0x13, (5 << 16) | 0x14, (5 << 16) | 0x7, (5 << 16) | 0x8, (6 << 16) | 0x8, (6 << 16) | 0x3, (6 << 16) | 0x34, (6 << 16) | 0x35,
        (6 << 16) | 0x2a, (6 << 16) | 0x2b, (7 << 16) | 0x27, (7 << 16) | 0xc, (7 << 16) | 0x8, (7 << 16) | 0x17, (7 << 16) | 0x3, (7 << 16) | 0x4,
        (7 << 16) | 0x28, (7 << 16) | 0x2b, (7 << 16) | 0x13, (7 << 16) | 0x24, (7 << 16) | 0x18, (8 << 16) | 0x2, (8 << 16) | 0x3, (8 << 16) | 0x1a,
        (8 << 16) | 0x1b, (8 << 16) | 0x12, (8 << 16) | 0x13, (8 << 16) | 0x14, (8 << 16) | 0x15, (8 << 16) | 0x16, (8 << 16) | 0x17, (8 << 16) | 0x28,
        (8 << 16) | 0x29, (8 << 16) | 0x2a, (8 << 16) | 0x2b, (8 << 16) | 0x2c, (8 << 16) | 0x2d, (8 << 16) | 0x4, (8 << 16) | 0x5, (8 << 16) | 0xa,
        (8 << 16) | 0xb, (8 << 16) | 0x52, (8 << 16) | 0x53, (8 << 16) | 0x54, (8 << 16) | 0x55, (8 << 16) | 0x24, (8 << 16) | 0x25, (8 << 16) | 0x58,
        (8 << 16) | 0x59, (8 << 16) | 0x5a, (8 << 16) | 0x5b, (8 << 16) | 0x4a, (8 << 16) | 0x4b, (8 << 16) | 0x32, (8 << 16) | 0x33, (8 << 16) | 0x34
    };
    private static final int[] BLACK_TERM = {
        (10 << 16) | 0x37, (3 << 16) | 0x2, (2 << 16) | 0x3, (2 << 16) | 0x2, (3 << 16) | 0x3, (4 << 16) | 0x3, (4 << 16) | 0x2, (5 << 16) | 0x3,
        (6 << 16) | 0x5, (6 << 16) | 0x4, (7 << 16) | 0x4, (7 << 16) | 0x5, (7 << 16) | 0x7, (8 << 16) | 0x4, (8 << 16) | 0x7, (9 << 16) | 0x18,
        (10 << 16) | 0x17, (10 << 16) | 0x18, (10 << 16) | 0x8, (11 << 16) | 0x67, (11 << 16) | 0x68, (11 << 16) | 0x6c, (11 << 16) | 0x37, (11 << 16) | 0x28,
        (11 << 16) | 0x17, (11 << 16) | 0x18, (12 << 16) | 0xca, (12 << 16) | 0xcb, (12 << 16) | 0xcc, (12 << 16) | 0xcd, (12 << 16) | 0x68, (12 << 16) | 0x69,
        (12 << 16) | 0x6a, (12 << 16) | 0x6b, (12 << 16) | 0xd2, (12 << 16) | 0xd3, (12 << 16) | 0xd4, (12 << 16) | 0xd5, (12 << 16) | 0xd6, (12 << 16) | 0xd7,
        (12 << 16) | 0x6c, (12 << 16) | 0x6d, (12 << 16) | 0xda, (12 << 16) | 0xdb, (12 << 16) | 0x54, (12 << 16) | 0x55, (12 << 16) | 0x56, (12 << 16) | 0x57,
        (12 << 16) | 0x64, (12 << 16) | 0x65, (12 << 16) | 0x52, (12 << 16) | 0x53, (12 << 16) | 0x24, (12 << 16) | 0x37, (12 << 16) | 0x38, (12 << 16) | 0x27,
        (12 << 16) | 0x28, (12 << 16) | 0x58, (12 << 16) | 0x59, (12 << 16) | 0x2b, (12 << 16) | 0x2c, (12 << 16) | 0x5a, (12 << 16) | 0x66, (12 << 16) | 0x67
    };
    private static final int[] WHITE_MAKEUP = {
        (5 << 16) | 0x1b, (5 << 16) | 0x12, (6 << 16) | 0x17, (7 << 16) | 0x37, (8 << 16) | 0x36, (8 << 16) | 0x37, (8 << 16) | 0x64, (8 << 16) | 0x65,
        (8 << 16) | 0x68, (8 << 16) | 0x67, (9 << 16) | 0xcc, (9 << 16) | 0xcd, (9 << 16) | 0xd2, (9 << 16) | 0xd3, (9 << 16) | 0xd4, (9 << 16) | 0xd5,
        (9 << 16) | 0xd6, (9 << 16) | 0xd7, (9 << 16) | 0xd8, (9 << 16) | 0xd9, (9 << 16) | 0xda, (9 << 16) | 0xdb, (9 << 16) | 0x98, (9 << 16) | 0x99,
        (9 << 16) | 0x9a, (6 << 16) | 0x18, (9 << 16) | 0x9b, (11 << 16) | 0x8, (11 << 16) | 0xc, (11 << 16) | 0xd, (12 << 16) | 0x12, (12 << 16) | 0x13,
        (12 << 16) | 0x14, (12 << 16) | 0x15, (12 << 16) | 0x16, (12 << 16) | 0x17, (12 << 16) | 0x1c, (12 << 16) | 0x1d, (12 << 16) | 0x1e, (12 << 16) | 0x1f
    };
    private static final int[] BLACK_MAKEUP = {
        (10 << 16) | 0xf, (12 << 16) | 0xc8, (12 << 16) | 0xc9, (12 << 16) | 0x5b, (12 << 16) | 0x33, (12 << 16) | 0x34, (12 << 16) | 0x35, (13 << 16) | 0x6c,
        (13 << 16) | 0x6d, (13 << 16) | 0x4a, (13 << 16) | 0x4b, (13 << 16) | 0x4c, (13 << 16) | 0x4d, (13 << 16) | 0x72, (13 << 16) | 0x73, (13 << 16) | 0x74,
        (13 << 16) | 0x75, (13 << 16) | 0x76, (13 << 16) | 0x77, (13 << 16) | 0x52, (13 << 16) | 0x53, (13 << 16) | 0x54, (13 << 16) | 0x55, (13 << 16) | 0x5a,
        (13 << 16) | 0x5b, (13 << 16) | 0x64, (13 << 16) | 0x65, (11 << 16) | 0x8, (11 << 16) | 0xc, (11 << 16) | 0xd, (12 << 16) | 0x12, (12 << 16) | 0x13,
        (12 << 16) | 0x14, (12 << 16) | 0x15, (12 << 16) | 0x16, (12 << 16) | 0x17, (12 << 16) | 0x1c, (12 << 16) | 0x1d, (12 << 16) | 0x1e, (12 << 16) | 0x1f
    };

    static {
        for (int i = 0; i < 64; i++) { add(LUT_W, WHITE_TERM[i], i); add(LUT_B, BLACK_TERM[i], i); }
        for (int i = 0; i < 40; i++) { add(LUT_W, WHITE_MAKEUP[i], (i + 1) * 64); add(LUT_B, BLACK_MAKEUP[i], (i + 1) * 64); }
    }

    private static void add(int[] lut, int packed, int run) {
        int len = packed >>> 16, code = packed & 0xFFFF, span = 1 << (13 - len), val = (run << 4) | len;
        for (int i = 0; i < span; i++) lut[(code << (13 - len)) + i] = val;
    }

    static byte[] decode(byte[] src, int off, int len, int width, int rows, int compression, int t4Options) throws IOException {
        return new FaxDecoder(src, off, len, width, rows, compression, t4Options).run();
    }

    private final byte[] src;
    private final int off, end, totalBits, width, rows, compression, t4Options, rowBytes;
    private int bitPos, refPos;

    private FaxDecoder(byte[] src, int off, int len, int width, int rows, int compression, int t4Options) {
        this.src = src; this.off = off; this.end = off + len; this.totalBits = len * 8;
        this.width = width; this.rows = rows; this.compression = compression; this.t4Options = t4Options;
        this.rowBytes = (width + 7) >> 3;
    }

    private byte[] run() throws IOException {
        byte[] out = new byte[rows * rowBytes];
        int[] prev = new int[2 * (width + 2)], cur = new int[2 * (width + 2)];
        int prevN = 0;
        boolean twoD = (t4Options & 1) != 0;
        for (int r = 0; r < rows; r++) {
            int n;
            if (compression == 4) {
                n = row2D(cur, prev, prevN);
            } else if (compression == 3) {
                skipEOL();
                n = twoD && bit() == 0 ? row2D(cur, prev, prevN) : row1D(cur);
            } else {
                bitPos = (bitPos + 7) & ~7; // RLE rows are byte-aligned and carry no EOL
                n = row1D(cur);
            }
            paint(out, r * rowBytes, cur, n);
            int[] t = prev; prev = cur; cur = t; prevN = n;
        }
        return out;
    }

    private int bit() throws IOException {
        if (bitPos >= totalBits) throw new IOException("TIFF 数据不完整");
        int b = (src[off + (bitPos >> 3)] >> (7 - (bitPos & 7))) & 1;
        bitPos++;
        return b;
    }

    private int peek13() {
        int bi = off + (bitPos >> 3), sh = bitPos & 7, v = 0;
        for (int i = 0; i < 3; i++) v = (v << 8) | (bi + i < end ? src[bi + i] & 0xFF : 0);
        return (v >>> (11 - sh)) & 0x1FFF;
    }

    // consumes an EOL (11+ zeros then a 1) if one starts at the current bit
    private void skipEOL() {
        int p = bitPos, zeros = 0;
        while (p < totalBits && zeros < 64) {
            if (((src[off + (p >> 3)] >> (7 - (p & 7))) & 1) == 1) break;
            p++; zeros++;
        }
        if (zeros >= 11 && p < totalBits) bitPos = p + 1;
    }

    private int run1D(boolean white) throws IOException {
        int e = (white ? LUT_W : LUT_B)[peek13()];
        if (e == 0) throw new IOException("CCITT 数据损坏");
        bitPos += e & 15;
        return e >>> 4;
    }

    // one full run: zero or more makeup codes (multiples of 64) then a terminating code
    private int runLength(boolean white) throws IOException {
        long run = 0;
        for (int r; ; ) {
            r = run1D(white);
            run += r;
            if (r < 64) return (int) Math.min(run, Integer.MAX_VALUE);
            if (run > 1 << 24) throw new IOException("CCITT 数据损坏");
        }
    }

    private int row1D(int[] trans) throws IOException {
        int x = 0, n = 0;
        for (int color = WHITE, guard = 0; x < width; color ^= 1) {
            if (++guard > width + 64) throw new IOException("CCITT 数据损坏");
            int to = (int) Math.min((long) x + runLength(color == WHITE), width);
            if (color == BLACK && to > x) { trans[n++] = x; trans[n++] = to; }
            x = to;
        }
        return n;
    }

    // 2D row (T.4 2D / T.6): trans receives black-run pairs, same as row1D
    private int row2D(int[] trans, int[] ref, int refN) throws IOException {
        int n = 0, a0 = 0, color = WHITE;
        refPos = 0;
        boolean start = true; // b1 may sit at position 0 then (a0 is a virtual element before the row)
        while (a0 < width) {
            int mode = mode2D();
            if (mode == PASS) {
                int i = seekB1(ref, refN, a0, color, start);
                a0 = Math.min(i + 1 < refN ? ref[i + 1] : width, width);
            } else if (mode == HORZ) {
                int a1 = (int) Math.min((long) a0 + runLength(color == WHITE), width);
                int a2 = (int) Math.min((long) a1 + runLength(color == BLACK), width);
                if (color == WHITE) {
                    if (a1 < width) { trans[n++] = a1; n = closeRun(trans, n, a2); }
                } else {
                    n = closeRun(trans, n, a1);
                    if (a2 < width) trans[n++] = a2;
                }
                a0 = a2;
            } else {
                int i = seekB1(ref, refN, a0, color, start);
                int b1 = i < refN ? ref[i] : width;
                int a1 = Math.max(a0, Math.min(b1 + mode, width));
                if (color == WHITE) {
                    if (a1 < width) { trans[n++] = a1; }
                } else {
                    n = closeRun(trans, n, a1);
                }
                a0 = a1;
                color ^= 1;
            }
            start = false;
        }
        if ((n & 1) == 1) n = closeRun(trans, n, width);
        return n;
    }

    // refPos walks ref entries that are at or left of a0; the returned index is the first
    // entry right of a0 whose parity matches the wanted colour (even = black start, odd = black end)
    private int seekB1(int[] ref, int refN, int a0, int color, boolean start) {
        while (refPos < refN && (ref[refPos] < a0 || (!start && ref[refPos] == a0))) refPos++;
        int want = color == WHITE ? 0 : 1;
        int i = refPos;
        if ((i & 1) != want) i++;
        return i < refN ? i : refN;
    }

    // closes a black run at pos, dropping zero-length runs (n is odd on entry)
    private static int closeRun(int[] trans, int n, int pos) {
        if (pos > trans[n - 1]) trans[n++] = pos; else n--;
        return n;
    }

    // bit pattern: 1=V0, 010/011=VL1/VR1, 001=H, 0001=Pass, 000010/000011=VL2/VR2, 0000010/0000011=VL3/VR3
    private int mode2D() throws IOException {
        if (bit() == 1) return 0;
        if (bit() == 1) return bit() == 0 ? -1 : 1;
        if (bit() == 1) return HORZ;
        if (bit() == 1) return PASS;
        if (bit() == 1) return bit() == 0 ? -2 : 2;
        if (bit() == 1) return bit() == 0 ? -3 : 3;
        throw new IOException("CCITT 数据损坏");
    }

    private void paint(byte[] out, int rowStart, int[] trans, int n) {
        for (int i = 0; i < n; i += 2) putRun(out, rowStart, trans[i], trans[i + 1]);
    }

    private void putRun(byte[] out, int rowStart, int from, int to) {
        if (from >= to) return;
        int b0 = from >> 3, b1 = (to - 1) >> 3;
        for (int b = b0; b <= b1; b++) {
            int lo = Math.max(from, b * 8) - b * 8, hi = Math.min(to, b * 8 + 8) - b * 8;
            out[rowStart + b] |= (byte) (((1 << (hi - lo)) - 1) << (8 - hi));
        }
    }
}
