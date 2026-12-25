package com.portablecreator.stratumchroma.core;

/**
 * The image editor's round brush (#76 step E2): stamps dabs into a {@link Types.RawImage} in place,
 * straight alpha, never premultiplied. A dab of diameter {@code size} px is solid out to
 * {@code hardness}% of its radius and falls off linearly to the rim; antialiasing weighs the rim
 * pixel by how far its centre lies inside it, without it a pixel is in (its centre within the radius,
 * or it holds the dab's centre, so a 1 px brush never misses) or out. So at hardness 100 with
 * antialiasing off and an opaque color every pixel touched is exactly the color: no off-palette shade
 * (a color with alpha under 255 builds up where a stroke's dabs overlap). The eraser drives alpha
 * toward 0 and keeps the color channels.
 *
 * <p>A stroke is {@link #begin} then {@link #to} for each new point: dabs every quarter of the size
 * along the segment, the leftover distance carried to the next one. Each call returns the rectangle
 * of the pixels it changed. Coordinates are in pixels, pixel (x, y) covering [x, x + 1); a non-finite
 * point paints nothing. A Brush holds the stroke's state: one per stroke, one thread.
 *
 * <p>It edits {@code img.data()} in place, and the pipeline's caches key a RawImage by that array:
 * stamp only into the editor's own copy and hand the pipeline a new RawImage on Done.
 */
public final class Brush {
    /** A pixel rectangle; width or height 0 is empty. */
    public record Rect(int x, int y, int width, int height) {
        public static final Rect EMPTY = new Rect(0, 0, 0, 0);

        public boolean isEmpty() { return width <= 0 || height <= 0; }

        public Rect union(Rect o) {
            if (o.isEmpty()) return this;
            if (isEmpty()) return o;
            int x0 = Math.min(x, o.x), y0 = Math.min(y, o.y);
            return new Rect(x0, y0, Math.max(x + width, o.x + o.width) - x0, Math.max(y + height, o.y + o.height) - y0);
        }
    }

    private final double radius, inner, spacing;
    private final boolean antialias, eraser;
    private final int r, g, b, a;
    private double lastX, lastY, carry;

    /** {@code size} &gt; 0 px, {@code hardness} 0–100, color channels 0–255 (ignored by the eraser). */
    public Brush(double size, double hardness, boolean antialias, boolean eraser, int r, int g, int b, int a) {
        if (!(size > 0)) throw new IllegalArgumentException("brush size must be positive: " + size);
        radius = size / 2;
        inner = radius * Math.max(0, Math.min(100, hardness)) / 100;
        spacing = Math.max(0.25, size / 4);
        this.antialias = antialias;
        this.eraser = eraser;
        this.r = r; this.g = g; this.b = b; this.a = a;
    }

    /** Starts a stroke at (x, y) with one dab. */
    public Rect begin(Types.RawImage img, double x, double y) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) return Rect.EMPTY;
        lastX = x; lastY = y; carry = 0;
        return dab(img, x, y);
    }

    /** Continues the stroke to (x, y): dabs along the segment from the last point, no gaps. */
    public Rect to(Types.RawImage img, double x, double y) {
        double dx = x - lastX, dy = y - lastY, len = Math.hypot(dx, dy);
        if (!Double.isFinite(len)) return Rect.EMPTY;
        double t0 = spacing - carry;
        if (len == 0 || t0 > len) { carry += len; lastX = x; lastY = y; return Rect.EMPTY; }
        long n = (long) Math.floor((len - t0) / spacing);
        // only the dabs within reach of the image: a far point costs nothing
        double reach = radius + 1, lo = 0, hi = len;
        double[] p = {lastX, lastY}, d = {dx / len, dy / len}, max = {img.width() + reach, img.height() + reach};
        for (int k = 0; k < 2; k++) {
            if (d[k] == 0) { if (p[k] < -reach || p[k] > max[k]) hi = -1; continue; }
            double ta = (-reach - p[k]) / d[k], tb = (max[k] - p[k]) / d[k];
            lo = Math.max(lo, Math.min(ta, tb)); hi = Math.min(hi, Math.max(ta, tb));
        }
        Rect dirty = Rect.EMPTY;
        for (long i = Math.max(0, (long) Math.ceil((lo - t0) / spacing)), i1 = Math.min(n, (long) Math.floor((hi - t0) / spacing)); i <= i1; i++) {
            double t = t0 + i * spacing;
            dirty = dirty.union(dab(img, lastX + dx * t / len, lastY + dy * t / len));
        }
        carry = len - (t0 + n * spacing);
        lastX = x; lastY = y;
        return dirty;
    }

    /** One dab centred at (x, y). */
    public Rect dab(Types.RawImage img, double x, double y) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) return Rect.EMPTY;
        double reach = radius + (antialias ? 0.5 : 0);
        int x0 = Math.max(0, (int) Math.floor(x - reach)), x1 = Math.min(img.width() - 1, (int) Math.ceil(x + reach));
        int y0 = Math.max(0, (int) Math.floor(y - reach)), y1 = Math.min(img.height() - 1, (int) Math.ceil(y + reach));
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = -1, maxY = -1;
        byte[] d = img.data();
        for (int py = y0; py <= y1; py++) for (int px = x0; px <= x1; px++) {
            boolean holdsCentre = !antialias && px == (int) Math.floor(x) && py == (int) Math.floor(y);
            double cov = coverage(holdsCentre ? 0 : Math.hypot(px + 0.5 - x, py + 0.5 - y));
            if (cov <= 0 || !blend(d, (py * img.width() + px) * 4, cov)) continue;
            minX = Math.min(minX, px); maxX = Math.max(maxX, px); minY = Math.min(minY, py); maxY = Math.max(maxY, py);
        }
        return maxX < 0 ? Rect.EMPTY : new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private double coverage(double dist) {
        double edge = antialias ? Math.max(0, Math.min(1, radius + 0.5 - dist)) : dist <= radius ? 1 : 0;
        double falloff = dist <= inner || inner >= radius ? 1 : Math.max(0, 1 - (dist - inner) / (radius - inner));
        return edge * falloff;
    }

    /** Blends one pixel by coverage; true when its bytes changed. */
    private boolean blend(byte[] d, int i, double cov) {
        int da = d[i + 3] & 0xff;
        if (eraser) {
            int na = (int) Math.round(da * (1 - cov));
            d[i + 3] = (byte) na;
            return na != da;
        }
        double s = a / 255.0 * cov, dA = da / 255.0, oA = s + dA * (1 - s);
        int nr = r, ng = g, nb = b, na = (int) Math.round(oA * 255);
        if (s < 1 && oA > 0) {
            double w = dA * (1 - s);
            nr = (int) Math.round((r * s + (d[i] & 0xff) * w) / oA);
            ng = (int) Math.round((g * s + (d[i + 1] & 0xff) * w) / oA);
            nb = (int) Math.round((b * s + (d[i + 2] & 0xff) * w) / oA);
        } else if (oA <= 0) {
            return false;
        }
        boolean changed = nr != (d[i] & 0xff) || ng != (d[i + 1] & 0xff) || nb != (d[i + 2] & 0xff) || na != da;
        d[i] = (byte) nr; d[i + 1] = (byte) ng; d[i + 2] = (byte) nb; d[i + 3] = (byte) na;
        return changed;
    }
}
