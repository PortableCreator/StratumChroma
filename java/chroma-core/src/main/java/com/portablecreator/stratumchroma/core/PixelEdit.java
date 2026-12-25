package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RawImage;

import java.util.Arrays;

/**
 * The image editor's selections and fills on an RGBA image (#77): the magic wand and bucket's flood, rectangle,
 * ellipse and lasso masks (antialiasing off: a pixel is in when its centre is), the paint.net combine modes, and
 * fill / erase clipped to a mask. Java only, so no golden fixture. Never modifies its inputs.
 *
 * <p>Tolerance is in RGB %, the scale paint.net shows (0 is the exact color, 100 is everything): two pixels match
 * when their largest channel difference, alpha included, is at most tolerance / 100 x 255. A clear pixel (alpha 0)
 * compares as 0, 0, 0, 0 whatever RGB it holds, so every clear pixel is one color for the wand; a nearly clear
 * pixel is compared by its raw RGB.
 */
public final class PixelEdit {
    private PixelEdit() {}

    public enum Mode { REPLACE, ADD, SUBTRACT, INTERSECT }

    /** One flag per pixel, row-major. */
    public record Mask(int width, int height, boolean[] on) {
        public boolean get(int x, int y) { return x >= 0 && y >= 0 && x < width && y < height && on[y * width + x]; }

        public int count() {
            int n = 0;
            for (boolean b : on) if (b) n++;
            return n;
        }

        /** { x0, y0, x1, y1 }, the right and bottom exclusive; null when nothing is selected. */
        public int[] bounds() {
            int x0 = width, y0 = height, x1 = -1, y1 = -1;
            for (int y = 0; y < height; y++)
                for (int x = 0; x < width; x++)
                    if (on[y * width + x]) { x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = y; }
            return x1 < 0 ? null : new int[] {x0, y0, x1 + 1, y1 + 1};
        }

        public Mask invert() {
            boolean[] r = new boolean[on.length];
            for (int i = 0; i < r.length; i++) r[i] = !on[i];
            return new Mask(width, height, r);
        }
    }

    public static Mask none(int w, int h) { return new Mask(w, h, new boolean[w * h]); }

    public static Mask all(int w, int h) { return none(w, h).invert(); }

    /** The largest channel difference of pixels p and q, alpha included; a clear pixel counts as 0, 0, 0, 0. */
    static int distance(byte[] d, int p, int q) {
        int m = 0;
        boolean cp = d[p * 4 + 3] == 0, cq = d[q * 4 + 3] == 0;
        for (int c = 0; c < 4; c++) {
            int a = cp ? 0 : d[p * 4 + c] & 0xff, b = cq ? 0 : d[q * 4 + c] & 0xff;
            m = Math.max(m, Math.abs(a - b));
        }
        return m;
    }

    /**
     * The magic wand / bucket area from seed (x, y): the pixels within tolerance % of the seed, 4-connected to it
     * when contiguous, anywhere when not. A seed off the image selects nothing.
     */
    public static Mask wand(RawImage img, int x, int y, double tolerancePct, boolean contiguous) {
        int w = img.width(), h = img.height();
        Mask m = none(w, h);
        if (x < 0 || y < 0 || x >= w || y >= h) return m;
        byte[] d = img.data();
        double limit = (Double.isNaN(tolerancePct) ? 0 : Math.max(0, Math.min(100, tolerancePct))) / 100 * 255;
        int seed = y * w + x;
        if (!contiguous) {
            for (int p = 0; p < w * h; p++) m.on[p] = distance(d, p, seed) <= limit;
            return m;
        }
        int[] stack = new int[w * h];
        int top = 0;
        stack[top++] = seed;
        m.on[seed] = true;
        while (top > 0) {
            int p = stack[--top], px = p % w;
            if (px > 0) top = visit(d, m.on, stack, top, p - 1, seed, limit);
            if (px < w - 1) top = visit(d, m.on, stack, top, p + 1, seed, limit);
            if (p >= w) top = visit(d, m.on, stack, top, p - w, seed, limit);
            if (p < w * (h - 1)) top = visit(d, m.on, stack, top, p + w, seed, limit);
        }
        return m;
    }

    private static int visit(byte[] d, boolean[] on, int[] stack, int top, int q, int seed, double limit) {
        if (!on[q] && distance(d, q, seed) <= limit) { on[q] = true; stack[top++] = q; }
        return top;
    }

    /** The pixels in the box with corners (x0, y0) and (x1, y1), right and bottom exclusive, in either order. */
    public static Mask rect(int w, int h, int x0, int y0, int x1, int y1) {
        Mask m = none(w, h);
        int ax = clamp(Math.min(x0, x1), w), bx = clamp(Math.max(x0, x1), w);
        int ay = clamp(Math.min(y0, y1), h), by = clamp(Math.max(y0, y1), h);
        for (int y = ay; y < by; y++) Arrays.fill(m.on, y * w + ax, y * w + bx, true);
        return m;
    }

    /** The ellipse inscribed in the box (as rect), by pixel centres. */
    public static Mask ellipse(int w, int h, int x0, int y0, int x1, int y1) {
        Mask m = none(w, h);
        double cx = (x0 + x1) / 2.0, cy = (y0 + y1) / 2.0, rx = Math.abs(x1 - x0) / 2.0, ry = Math.abs(y1 - y0) / 2.0;
        if (rx == 0 || ry == 0) return m;
        int xa = clamp(Math.min(x0, x1), w), xb = clamp(Math.max(x0, x1), w);
        for (int y = clamp(Math.min(y0, y1), h), yb = clamp(Math.max(y0, y1), h); y < yb; y++)
            for (int x = xa; x < xb; x++) {
                double dx = (x + 0.5 - cx) / rx, dy = (y + 0.5 - cy) / ry;
                m.on[y * w + x] = dx * dx + dy * dy <= 1;
            }
        return m;
    }

    /** The lasso: pixels whose centre is inside the closed polygon (even-odd), in pixel coordinates. */
    public static Mask polygon(int w, int h, double[] xs, double[] ys) {
        if (xs.length != ys.length) throw new IllegalArgumentException("xs and ys differ in length");
        Mask m = none(w, h);
        int n = xs.length;
        if (n < 3) return m;
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]);
            minY = Math.min(minY, ys[i]); maxY = Math.max(maxY, ys[i]);
        }
        // shortcut: every edge per pixel of the bounding box; a scanline fill if big lassos get slow.
        int xa = (int) Math.max(0, Math.floor(minX)), xb = (int) Math.min(w, Math.ceil(maxX));
        int ya = (int) Math.max(0, Math.floor(minY)), yb = (int) Math.min(h, Math.ceil(maxY));
        for (int y = ya; y < yb; y++) {
            double py = y + 0.5;
            for (int x = xa; x < xb; x++) {
                double px = x + 0.5;
                boolean in = false;
                for (int i = 0, j = n - 1; i < n; j = i++)
                    if ((ys[i] > py) != (ys[j] > py) && px < (xs[j] - xs[i]) * (py - ys[i]) / (ys[j] - ys[i]) + xs[i]) in = !in;
                m.on[y * w + x] = in;
            }
        }
        return m;
    }

    /** The selection after applying next to old by mode; old null (nothing selected yet) acts as empty. */
    public static Mask combine(Mask old, Mask next, Mode mode) {
        if (mode == Mode.REPLACE) return new Mask(next.width, next.height, next.on.clone());
        if (old == null) old = none(next.width, next.height);
        sameSize(old, next.width, next.height);
        boolean[] r = new boolean[next.on.length];
        for (int i = 0; i < r.length; i++)
            r[i] = switch (mode) {
                case ADD -> old.on[i] || next.on[i];
                case SUBTRACT -> old.on[i] && !next.on[i];
                case INTERSECT -> old.on[i] && next.on[i];
                case REPLACE -> next.on[i];
            };
        return new Mask(next.width, next.height, r);
    }

    /** A copy of img with every masked pixel set to r, g, b, a (0-255). */
    public static RawImage fill(RawImage img, Mask m, int r, int g, int b, int a) {
        sameSize(m, img.width(), img.height());
        byte[] d = img.data().clone();
        for (int p = 0; p < m.on.length; p++)
            if (m.on[p]) { d[p * 4] = (byte) r; d[p * 4 + 1] = (byte) g; d[p * 4 + 2] = (byte) b; d[p * 4 + 3] = (byte) a; }
        return new RawImage(img.width(), img.height(), d);
    }

    /** A copy of img with the masked pixels made clear (alpha 0; their RGB kept). */
    public static RawImage erase(RawImage img, Mask m) {
        sameSize(m, img.width(), img.height());
        byte[] d = img.data().clone();
        for (int p = 0; p < m.on.length; p++) if (m.on[p]) d[p * 4 + 3] = 0;
        return new RawImage(img.width(), img.height(), d);
    }

    private static void sameSize(Mask m, int w, int h) {
        if (m.width != w || m.height != h)
            throw new IllegalArgumentException("mask " + m.width + " x " + m.height + " on " + w + " x " + h);
    }

    private static int clamp(int v, int max) { return Math.max(0, Math.min(max, v)); }
}
