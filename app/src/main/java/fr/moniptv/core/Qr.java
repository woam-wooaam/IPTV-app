package fr.moniptv.core;

import java.nio.charset.StandardCharsets;

/** Small QR code maker: bytes, low error correction, up to 106 characters. */
public final class Qr {
    /** Data and correction bytes of versions 1 to 5, level L. */
    private static final int[] DATA = {19, 34, 55, 80, 108}, ECC = {7, 10, 15, 20, 26};

    private final int size, version;
    private final boolean[][] dark, fixed;

    private Qr(int version) {
        this.version = version;
        size = 17 + 4 * version;
        dark = new boolean[size][size];
        fixed = new boolean[size][size];
    }

    /** true: black square. Rows, then columns; without the white border. */
    public static boolean[][] encode(String text) {
        byte[] t = text.getBytes(StandardCharsets.UTF_8);
        int v = 1;
        while (v <= 5 && t.length + 2 > DATA[v - 1]) v++;
        if (v > 5) throw new IllegalArgumentException("Texte trop long");
        int n = DATA[v - 1];
        byte[] d = new byte[n];
        // Mode 0100, length on 8 bits, then the text: everything is shifted by four bits.
        d[0] = (byte) (0x40 | t.length >> 4);
        d[1] = (byte) (t.length << 4);
        for (int i = 0; i < t.length; i++) {
            d[i + 1] |= (byte) ((t[i] & 255) >> 4);
            d[i + 2] = (byte) (t[i] << 4);
        }
        for (int i = t.length + 2, k = 0; i < n; i++, k++) d[i] = (byte) (k % 2 == 0 ? 0xEC : 0x11);
        byte[] e = correction(d, ECC[v - 1]);
        Qr best = null;
        int least = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            Qr q = new Qr(v);
            q.patterns(mask);
            q.fill(d, e, mask);
            int p = q.penalty();
            if (p < least) { least = p; best = q; }
        }
        return best.dark;
    }

    private static int times(int a, int b) {
        int r = 0;
        for (; b > 0; b >>= 1) {
            if ((b & 1) != 0) r ^= a;
            a <<= 1;
            if (a > 255) a ^= 0x11D;
        }
        return r;
    }

    private static byte[] correction(byte[] d, int n) {
        int[] g = new int[n];
        g[n - 1] = 1;
        for (int i = 0, root = 1; i < n; i++, root = times(root, 2)) for (int j = 0; j < n; j++) g[j] = times(g[j], root) ^ (j + 1 < n ? g[j + 1] : 0);
        int[] r = new int[n];
        for (byte b : d) {
            int f = (b & 255) ^ r[0];
            System.arraycopy(r, 1, r, 0, n - 1);
            r[n - 1] = 0;
            for (int j = 0; j < n; j++) r[j] ^= times(g[j], f);
        }
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) out[i] = (byte) r[i];
        return out;
    }

    private void set(int row, int col, boolean on) {
        dark[row][col] = on;
        fixed[row][col] = true;
    }

    private void patterns(int mask) {
        for (int i = 0; i < size; i++) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0); }
        int[][] corners = {{3, 3}, {3, size - 4}, {size - 4, 3}};
        for (int[] c : corners) for (int y = -4; y <= 4; y++) for (int x = -4; x <= 4; x++) {
            int r = c[0] + y, k = c[1] + x, ring = Math.max(Math.abs(x), Math.abs(y));
            if (r >= 0 && r < size && k >= 0 && k < size) set(r, k, ring != 2 && ring != 4);
        }
        if (version > 1) for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) set(size - 7 + y, size - 7 + x, Math.max(Math.abs(x), Math.abs(y)) != 1);
        int data = 1 << 3 | mask, rem = data; // level L
        for (int i = 0; i < 10; i++) rem = rem << 1 ^ (rem >> 9) * 0x537;
        int bits = (data << 10 | rem) ^ 0x5412;
        for (int i = 0; i < 15; i++) {
            boolean on = (bits >> i & 1) != 0;
            if (i < 6) set(i, 8, on); else if (i < 8) set(i + 1, 8, on); else if (i == 8) set(8, 7, on); else set(8, 14 - i, on);
            if (i < 8) set(8, size - 1 - i, on); else set(size - 15 + i, 8, on);
        }
        set(size - 8, 8, true);
    }

    private void fill(byte[] d, byte[] e, int mask) {
        int bit = 0, total = (d.length + e.length) * 8;
        for (int right = size - 1; right > 0; right -= 2) {
            if (right == 6) right = 5;
            for (int k = 0; k < size; k++) for (int j = 0; j < 2; j++) {
                int col = right - j, row = (right + 1 & 2) == 0 ? size - 1 - k : k;
                if (fixed[row][col]) continue;
                boolean on = false;
                if (bit < total) {
                    int b = bit / 8 < d.length ? d[bit / 8] : e[bit / 8 - d.length];
                    on = (b >> 7 - bit % 8 & 1) != 0;
                    bit++;
                }
                dark[row][col] = on ^ masked(mask, row, col);
            }
        }
    }

    private static boolean masked(int m, int r, int c) {
        switch (m) {
            case 0: return (r + c) % 2 == 0;
            case 1: return r % 2 == 0;
            case 2: return c % 3 == 0;
            case 3: return (r + c) % 3 == 0;
            case 4: return (r / 2 + c / 3) % 2 == 0;
            case 5: return r * c % 2 + r * c % 3 == 0;
            case 6: return (r * c % 2 + r * c % 3) % 2 == 0;
            default: return ((r + c) % 2 + r * c % 3) % 2 == 0;
        }
    }

    /** Long runs, blocks and an uneven balance make a code harder to scan. */
    private int penalty() {
        int p = 0, on = 0;
        for (int a = 0; a < size; a++) {
            for (int way = 0; way < 2; way++) {
                int run = 0;
                for (int b = 0; b < size; b++) {
                    boolean v = way == 0 ? dark[a][b] : dark[b][a];
                    run = b > 0 && v == (way == 0 ? dark[a][b - 1] : dark[b - 1][a]) ? run + 1 : 1;
                    if (run == 5) p += 3; else if (run > 5) p++;
                }
            }
            for (int b = 0; b < size; b++) {
                if (dark[a][b]) on++;
                if (a > 0 && b > 0 && dark[a][b] == dark[a - 1][b] && dark[a][b] == dark[a][b - 1] && dark[a][b] == dark[a - 1][b - 1]) p += 3;
            }
        }
        return p + Math.abs(on * 20 / (size * size) - 10) * 10;
    }
}
