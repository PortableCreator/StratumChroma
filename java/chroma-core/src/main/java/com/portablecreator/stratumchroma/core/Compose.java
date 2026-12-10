package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RawImage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Port of src/core/compose.ts: resampling, merging and mirroring, everything that happens to pixels
 * before color reduction. Every write into what is a Uint8ClampedArray there goes through
 * {@link Js#clamped} (round half to even, clamp to 0..255).
 */
public final class Compose {
    private Compose() {}

    public record Grid(int width, int height) {}

    /** Fit an image onto the working grid, longest edge = resolution, up as well as down. */
    public static Grid fitGrid(double srcW, double srcH, double resolution) {
        if (srcW <= 0 || srcH <= 0) return new Grid(1, 1);
        double scale = resolution / Math.max(srcW, srcH);
        return new Grid((int) Math.max(1, Js.round(srcW * scale)), (int) Math.max(1, Js.round(srcH * scale)));
    }

    /** Box-filter resample into grid, alpha premultiplied during the average. */
    public static byte[] resample(RawImage src, Grid grid) {
        int dw = grid.width(), dh = grid.height(), sw = src.width(), sh = src.height();
        byte[] data = src.data(), out = new byte[dw * dh * 4];
        double xRatio = (double) sw / dw, yRatio = (double) sh / dh;
        for (int dy = 0; dy < dh; dy++) {
            int sy0 = (int) Math.floor(dy * yRatio);
            int sy1 = (int) Math.max(sy0 + 1, Math.min(sh, Math.ceil((dy + 1) * yRatio)));
            for (int dx = 0; dx < dw; dx++) {
                int sx0 = (int) Math.floor(dx * xRatio);
                int sx1 = (int) Math.max(sx0 + 1, Math.min(sw, Math.ceil((dx + 1) * xRatio)));
                double r = 0, g = 0, b = 0, a = 0;
                int n = 0;
                for (int sy = sy0; sy < sy1; sy++) {
                    int o = (sy * sw + sx0) * 4;
                    for (int sx = sx0; sx < sx1; sx++, o += 4) {
                        double al = (data[o + 3] & 0xff) / 255.0;
                        r += (data[o] & 0xff) * al;
                        g += (data[o + 1] & 0xff) * al;
                        b += (data[o + 2] & 0xff) * al;
                        a += data[o + 3] & 0xff;
                        n++;
                    }
                }
                int d = (dy * dw + dx) * 4;
                if (n == 0 || a == 0) continue; // already 0, 0, 0, 0
                double avgA = a / n, wsum = a / 255;
                if (wsum == 0) wsum = 1;
                out[d] = Js.clamped(r / wsum);
                out[d + 1] = Js.clamped(g / wsum);
                out[d + 2] = Js.clamped(b / wsum);
                out[d + 3] = Js.clamped(avgA);
            }
        }
        return out;
    }

    /** How deep into the opaque area, from the outline, edge pixels are re-coloured. */
    static final int RIM_PX = 2;
    /** Below this short side the canvas edge is not an outline to bleed (#104). */
    public static final int CANVAS_RIM_MIN_PX = 32;

    private static final Map<RawImage, RawImage> BLED = Collections.synchronizedMap(new WeakHashMap<>());

    /** bleedEdges, once per source image. */
    public static RawImage bleedEdgesCached(RawImage src) {
        return BLED.computeIfAbsent(src, Compose::bleedEdges);
    }

    public static RawImage bleedEdges(RawImage src) { return bleedEdges(src, 4); }

    /**
     * Give anti-aliased edge pixels the colour of the artwork they border: each partly transparent
     * pixel, and the outermost opaque ones, take the average of the trusted pixels next to them,
     * growing `rings` rings outward. Alpha, and so the outline, is untouched.
     */
    public static RawImage bleedEdges(RawImage src, int rings) {
        int w = src.width(), h = src.height();
        byte[] data = src.data().clone();
        boolean canvasRim = Math.min(w, h) >= CANVAS_RIM_MIN_PX;
        byte[] solid = new byte[w * h];
        List<Integer> pending = new ArrayList<>();
        for (int p = 0; p < w * h; p++) {
            int a = data[p * 4 + 3] & 0xff;
            if (a == 0) continue;
            int x = p % w, y = p / w;
            boolean rim = a == 255 && nearOutline(data, w, h, x, y, canvasRim);
            if (a == 255 && !rim) solid[p] = 1;
            else pending.add(p);
        }
        if (pending.isEmpty()) return src;
        for (int ring = 0; ring < rings && !pending.isEmpty(); ring++) {
            List<Integer> next = new ArrayList<>(), done = new ArrayList<>();
            for (int p : pending) {
                int x = p % w, y = p / w, n = 0;
                double r = 0, g = 0, b = 0;
                for (int dy = -1; dy <= 1; dy++)
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx, ny = y + dy;
                        if ((dx == 0 && dy == 0) || nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                        int q = ny * w + nx;
                        if (solid[q] == 0) continue;
                        r += data[q * 4] & 0xff;
                        g += data[q * 4 + 1] & 0xff;
                        b += data[q * 4 + 2] & 0xff;
                        n++;
                    }
                if (n == 0) { next.add(p); continue; }
                data[p * 4] = Js.clamped(r / n);
                data[p * 4 + 1] = Js.clamped(g / n);
                data[p * 4 + 2] = Js.clamped(b / n);
                done.add(p);
            }
            for (int p : done) solid[p] = 1; // after the ring, so a ring only reads the one inside it
            pending = next;
        }
        return new RawImage(w, h, data);
    }

    private static boolean clear(byte[] data, int w, int h, int x, int y, boolean canvasRim) {
        return x < 0 || y < 0 || x >= w || y >= h ? canvasRim : (data[(y * w + x) * 4 + 3] & 0xff) < 255;
    }

    private static boolean nearOutline(byte[] data, int w, int h, int x, int y, boolean canvasRim) {
        for (int d = 1; d <= RIM_PX; d++)
            if (clear(data, w, h, x - d, y, canvasRim) || clear(data, w, h, x + d, y, canvasRim)
                    || clear(data, w, h, x, y - d, canvasRim) || clear(data, w, h, x, y + d, canvasRim)) return true;
        return false;
    }

    /** Mirror RGBA; mode none | horizontal | vertical, `src` itself for none. */
    public static byte[] mirrorRgba(byte[] src, int width, int height, String mode) {
        if (mode.equals("none")) return src;
        byte[] out = new byte[src.length];
        for (int y = 0; y < height; y++) {
            int sy = mode.equals("vertical") ? height - 1 - y : y;
            for (int x = 0; x < width; x++) {
                int sx = mode.equals("horizontal") ? width - 1 - x : x;
                System.arraycopy(src, (sy * width + sx) * 4, out, (y * width + x) * 4, 4);
            }
        }
        return out;
    }

    /** Source-over composite of `top` onto `base`, both on the same grid; opacity 0..100. */
    public static byte[] mergeOver(byte[] base, byte[] top, double opacity) {
        double k = Math.max(0, Math.min(100, opacity)) / 100;
        byte[] out = new byte[base.length];
        for (int i = 0; i < base.length; i += 4) {
            double ta = ((top[i + 3] & 0xff) / 255.0) * k;
            if (ta <= 0) { System.arraycopy(base, i, out, i, 4); continue; }
            double ba = (base[i + 3] & 0xff) / 255.0, oa = ta + ba * (1 - ta);
            if (oa <= 0) continue;
            for (int c = 0; c < 3; c++) out[i + c] = Js.clamped(((top[i + c] & 0xff) * ta + (base[i + c] & 0xff) * ba * (1 - ta)) / oa);
            out[i + 3] = Js.clamped(oa * 255);
        }
        return out;
    }

    /** Where an image lands on the grid, in grid pixels: centre, size, angle. */
    public record Placed(double cx, double cy, double w, double h, double rotationDeg) {}

    public record Size(double w, double h) {}

    /** Size of a sw x sh image letterboxed (contain) or cropped (cover) into grid. */
    public static Size fittedSize(double sw, double sh, Grid grid, String fit) {
        double kx = grid.width() / sw, ky = grid.height() / sh;
        double k = fit.equals("cover") ? Math.max(kx, ky) : Math.min(kx, ky);
        return new Size(sw * k, sh * k);
    }

    /**
     * Rasterise src onto grid through an affine placement, transparent outside: box-filtered down to the
     * placed size, then sampled bilinearly, premultiplied. An unrotated placement snaps to whole pixels.
     */
    public static byte[] placeImage(RawImage src, Grid grid, Placed at) {
        int tw = (int) Math.max(1, Js.round(at.w())), th = (int) Math.max(1, Js.round(at.h()));
        Grid dim = new Grid(Math.min(tw, src.width()), Math.min(th, src.height()));
        RawImage img = tw < src.width() || th < src.height() ? new RawImage(dim.width(), dim.height(), resample(src, dim)) : src;
        int gw = grid.width(), gh = grid.height();
        byte[] out = new byte[gw * gh * 4];
        double rot = (((at.rotationDeg() % 360) + 360) % 360) * (Math.PI / 180);
        double cos = StrictMath.cos(rot), sin = StrictMath.sin(rot);
        double sx = img.width() / at.w(), sy = img.height() / at.h();
        boolean snap = rot == 0;
        double ox = snap ? Js.round(at.cx() - at.w() / 2) + at.w() / 2 : at.cx();
        double oy = snap ? Js.round(at.cy() - at.h() / 2) + at.h() / 2 : at.cy();
        int iw = img.width(), ih = img.height();
        byte[] data = img.data();
        for (int y = 0; y < gh; y++)
            for (int x = 0; x < gw; x++) {
                double dx = x + 0.5 - ox, dy = y + 0.5 - oy;
                double u = (dx * cos + dy * sin) * sx + iw / 2.0 - 0.5;
                double v = (-dx * sin + dy * cos) * sy + ih / 2.0 - 0.5;
                if (u < -0.5 || v < -0.5 || u > iw - 0.5 || v > ih - 0.5) continue;
                double x0 = Math.floor(u), y0 = Math.floor(v), fx = u - x0, fy = v - y0;
                double r = 0, g = 0, b = 0, a = 0;
                for (int j = 0; j < 2; j++) {
                    int yy = (int) Math.min(ih - 1, Math.max(0, y0 + j));
                    double wy = j != 0 ? fy : 1 - fy;
                    for (int i = 0; i < 2; i++) {
                        double wt = wy * (i != 0 ? fx : 1 - fx);
                        if (wt == 0) continue;
                        int xx = (int) Math.min(iw - 1, Math.max(0, x0 + i));
                        int o = (yy * iw + xx) * 4;
                        double al = (data[o + 3] & 0xff) * wt;
                        r += (data[o] & 0xff) * al;
                        g += (data[o + 1] & 0xff) * al;
                        b += (data[o + 2] & 0xff) * al;
                        a += al;
                    }
                }
                if (a <= 0) continue;
                int d = (y * gw + x) * 4;
                out[d] = Js.clamped(r / a);
                out[d + 1] = Js.clamped(g / a);
                out[d + 2] = Js.clamped(b / a);
                out[d + 3] = Js.clamped(a);
            }
        return out;
    }

    /** Source pixels [x0, x1) x [y0, y1). */
    public record PixelBox(int x0, int y0, int x1, int y1) {}

    private static final Map<RawImage, PixelBox> BOXES = Collections.synchronizedMap(new WeakHashMap<>());

    /** The box round img's printed part: alpha 128 and up (#72); the whole image when it has none. */
    public static PixelBox alphaBox(RawImage img) {
        return BOXES.computeIfAbsent(img, Compose::scanAlpha);
    }

    private static PixelBox scanAlpha(RawImage img) {
        int w = img.width(), h = img.height(), x0 = w, y0 = h, x1 = 0, y1 = 0;
        byte[] data = img.data();
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                if ((data[(y * w + x) * 4 + 3] & 0xff) < 128) continue;
                if (x < x0) x0 = x;
                if (x >= x1) x1 = x + 1;
                if (y < y0) y0 = y;
                if (y >= y1) y1 = y + 1;
            }
        return x1 > x0 ? new PixelBox(x0, y0, x1, y1) : new PixelBox(0, 0, w, h);
    }

    private record Crop(PixelBox box, RawImage out) {}

    private static final Map<RawImage, Crop> CROPS = Collections.synchronizedMap(new WeakHashMap<>());

    /** img cut to box; the image itself when the box is all of it. */
    public static RawImage cropRaw(RawImage img, PixelBox box) {
        if (box.x0() == 0 && box.y0() == 0 && box.x1() == img.width() && box.y1() == img.height()) return img;
        Crop hit = CROPS.get(img);
        if (hit != null && hit.box().equals(box)) return hit.out();
        int w = box.x1() - box.x0(), h = box.y1() - box.y0();
        byte[] data = new byte[w * h * 4];
        for (int y = 0; y < h; y++) System.arraycopy(img.data(), ((box.y0() + y) * img.width() + box.x0()) * 4, data, y * w * 4, w * 4);
        RawImage out = new RawImage(w, h, data);
        CROPS.put(img, new Crop(box, out));
        return out;
    }
}
