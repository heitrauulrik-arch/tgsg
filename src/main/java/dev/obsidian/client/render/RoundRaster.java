package dev.obsidian.client.render;

/**
 * Rastert abgerundete Rechtecke und Ringe mit Kantenglaettung.
 * Arbeitet in echten Bildschirmpixeln (nicht in GUI-Pixeln) und gibt nur
 * waagerechte Streifen aus: volle Spannen als ein Rechteck, Kantenpixel einzeln
 * mit passender Deckkraft. Gerade Mittelteile werden zu einem Block zusammengefasst.
 */
final class RoundRaster {
    @FunctionalInterface
    interface Sink {
        void fill(int x1, int y1, int x2, int y2, int color);
    }

    /** Unterzeilen pro Pixel fuer die senkrechte Glaettung. */
    private static final int SS = 4;
    private static final float EMPTY_L = 1e9f;
    private static final float EMPTY_R = -1e9f;

    // Nur der Render-Thread zeichnet, daher reichen statische Puffer.
    private static final float[] OL = new float[SS], OR = new float[SS], IL = new float[SS], IR = new float[SS];
    private static final int[] PTS = new int[8];

    private RoundRaster() {}

    /**
     * @param border 0 = gefuellte Form, sonst Ring mit dieser Dicke (Pixel)
     */
    /** Fertig gerasterte Formen: je Streifen x1, y1, x2, y2, Deckkraft (0..1024), relativ zu (0, 0). */
    private static final java.util.LinkedHashMap<Long, int[]> CACHE = new java.util.LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<Long, int[]> e) {
            return size() > 512;
        }
    };

    static void shape(Sink out, int x, int y, int w, int h, float r, int border, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        if (w > 0xFFFF || h > 0xFFFF) return;
        int rq = Math.max(0, Math.min(0xFFF, Math.round(r * 8f)));
        long key = ((long) w << 48) | ((long) h << 32) | ((long) rq << 16) | (border & 0xFFFF);
        int[] spans = CACHE.get(key);
        if (spans == null) {
            spans = record(w, h, rq / 8f, border);
            CACHE.put(key, spans);
        }
        int a = (color >>> 24) & 255;
        int rgb = color & 0x00FFFFFF;
        for (int i = 0; i < spans.length; i += 5) {
            int cov = spans[i + 4];
            int col = cov >= 1024 ? color : (((a * cov + 512) >> 10) << 24) | rgb;
            if ((col >>> 24) == 0) continue;
            out.fill(x + spans[i], y + spans[i + 1], x + spans[i + 2], y + spans[i + 3], col);
        }
    }

    /** Deckkraft (0..255) je Pixel einer Form der Groesse w*h - fuer die Eck-Texturen. */
    static int[] alphaMask(int w, int h, float r, int border) {
        int[] out = new int[w * h];
        raster((x1, y1, x2, y2, c) -> {
            int a = Math.min(255, (c * 255 + 512) >> 10);
            for (int yy = Math.max(0, y1); yy < Math.min(h, y2); yy++) {
                for (int xx = Math.max(0, x1); xx < Math.min(w, x2); xx++) out[yy * w + xx] = a;
            }
        }, 0, 0, w, h, r, border);
        return out;
    }

    private static int[] record(int w, int h, float r, int border) {
        int[][] buf = { new int[256] };
        int[] n = { 0 };
        raster((x1, y1, x2, y2, c) -> {
            int[] b = buf[0];
            int m = n[0];
            // Nachbarpixel mit (fast) gleicher Deckkraft zu einem Streifen zusammenfassen
            if (m >= 5 && b[m - 4] == y1 && b[m - 2] == y2 && b[m - 3] == x1 && Math.abs(b[m - 1] - c) <= 24) {
                b[m - 3] = x2;
                b[m - 1] = (b[m - 1] + c) / 2;
                return;
            }
            if (m + 5 > b.length) buf[0] = b = java.util.Arrays.copyOf(b, b.length * 2);
            b[m] = x1;
            b[m + 1] = y1;
            b[m + 2] = x2;
            b[m + 3] = y2;
            b[m + 4] = c;
            n[0] = m + 5;
        }, 0, 0, w, h, r, border);
        return java.util.Arrays.copyOf(buf[0], n[0]);
    }

    /** Rastert die Form; der Sink bekommt statt einer Farbe die Deckkraft 0..1024. */
    private static void raster(Sink out, int x, int y, int w, int h, float r, int border) {
        r = Math.max(0f, Math.min(r, Math.min(w, h) / 2f));
        boolean ring = border > 0 && w > border * 2 && h > border * 2;
        int ix = x + border, iy = y + border, iw = w - border * 2, ih = h - border * 2;
        float ir = Math.max(0f, r - border);

        float bandTop = y + r, bandBot = y + h - r;
        if (ring) {
            bandTop = Math.max(bandTop, iy + ir);
            bandBot = Math.min(bandBot, iy + ih - ir);
        }
        int j0 = (int) Math.ceil(bandTop);
        int j1 = (int) Math.floor(bandBot);

        for (int j = y; j < y + h; j++) {
            if (j >= j0 && j < j1) {
                row(out, j, j1 - j0, x, y, w, h, r, ring, ix, iy, iw, ih, ir);
                j = j1 - 1;
            } else {
                row(out, j, 1, x, y, w, h, r, ring, ix, iy, iw, ih, ir);
            }
        }
    }

    private static boolean bounds(int x, int y, int w, int h, float r, int j, float[] L, float[] R) {
        boolean any = false;
        for (int k = 0; k < SS; k++) {
            float sy = j + (k + 0.5f) / SS;
            if (sy < y || sy > y + h) {
                L[k] = EMPTY_L;
                R[k] = EMPTY_R;
                continue;
            }
            float dy = 0f;
            if (sy < y + r) dy = y + r - sy;
            else if (sy > y + h - r) dy = sy - (y + h - r);
            float dx = r - (float) Math.sqrt(Math.max(0f, r * r - dy * dy));
            L[k] = x + dx;
            R[k] = x + w - dx;
            any = true;
        }
        return any;
    }

    private static float cover(float[] L, float[] R, int i) {
        float sum = 0f;
        for (int k = 0; k < SS; k++) {
            float c = Math.min(i + 1f, R[k]) - Math.max((float) i, L[k]);
            if (c > 0f) sum += Math.min(1f, c);
        }
        return sum / SS;
    }

    private static void row(Sink out, int j, int rows,
                            int x, int y, int w, int h, float r,
                            boolean ring, int ix, int iy, int iw, int ih, float ir) {
        if (!bounds(x, y, w, h, r, j, OL, OR)) return;
        boolean inner = ring && bounds(ix, iy, iw, ih, ir, j, IL, IR);

        int n = 0;
        n = ranges(OL, OR, n);
        if (inner) n = ranges(IL, IR, n);
        // kleine Einfuegesortierung
        for (int a = 1; a < n; a++) {
            int v = PTS[a], b = a - 1;
            while (b >= 0 && PTS[b] > v) {
                PTS[b + 1] = PTS[b];
                b--;
            }
            PTS[b + 1] = v;
        }
        int start = PTS[0], end = PTS[n - 1];

        int p = start;
        for (int a = 1; a < n; a++) {
            int q = PTS[a];
            if (q <= p) continue;
            if (partial(p, inner)) {
                for (int i = p; i < q; i++) emit(out, i, j, i + 1, rows, coverage(i, inner));
            } else {
                emit(out, p, j, q, rows, coverage(p, inner));
            }
            p = q;
        }
        if (p < end) emit(out, p, j, end, rows, coverage(p, inner));
    }

    private static int ranges(float[] L, float[] R, int n) {
        float lMin = EMPTY_L, lMax = EMPTY_R, rMin = EMPTY_L, rMax = EMPTY_R;
        for (int k = 0; k < SS; k++) {
            if (L[k] > R[k]) continue;
            lMin = Math.min(lMin, L[k]);
            lMax = Math.max(lMax, L[k]);
            rMin = Math.min(rMin, R[k]);
            rMax = Math.max(rMax, R[k]);
        }
        PTS[n++] = (int) Math.floor(lMin);
        PTS[n++] = (int) Math.ceil(lMax);
        PTS[n++] = (int) Math.floor(rMin);
        PTS[n++] = (int) Math.ceil(rMax);
        return n;
    }

    /** Liegt Pixel i in einem Kantenbereich (dort aendert sich die Deckkraft pro Pixel)? */
    private static boolean partial(int i, boolean inner) {
        if (inPartial(OL, OR, i)) return true;
        return inner && inPartial(IL, IR, i);
    }

    private static boolean inPartial(float[] L, float[] R, int i) {
        float lMin = EMPTY_L, lMax = EMPTY_R, rMin = EMPTY_L, rMax = EMPTY_R;
        for (int k = 0; k < SS; k++) {
            if (L[k] > R[k]) continue;
            lMin = Math.min(lMin, L[k]);
            lMax = Math.max(lMax, L[k]);
            rMin = Math.min(rMin, R[k]);
            rMax = Math.max(rMax, R[k]);
        }
        if (lMin > lMax) return false;
        return (i >= (int) Math.floor(lMin) && i < (int) Math.ceil(lMax))
                || (i >= (int) Math.floor(rMin) && i < (int) Math.ceil(rMax));
    }

    private static float coverage(int i, boolean inner) {
        float c = cover(OL, OR, i);
        if (inner) c -= cover(IL, IR, i);
        return c;
    }

    private static void emit(Sink out, int x1, int j, int x2, int rows, float c) {
        if (c <= 0.004f) return;
        int cov = c >= 0.996f ? 1024 : Math.round(c * 1024f);
        out.fill(x1, j, x2, j + rows, cov);
    }
}
