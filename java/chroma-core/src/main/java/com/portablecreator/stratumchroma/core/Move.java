package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.PixelEdit.Mask;
import com.portablecreator.stratumchroma.core.Snap.SnapLine;
import com.portablecreator.stratumchroma.core.Types.RawImage;

import java.util.ArrayList;
import java.util.List;

/**
 * The image editor's Move Selected Pixels and Move Selection (#78): lift a selection's pixels into a floating
 * piece, place it back at an offset, move a mask, and the smart guides a drag snaps to. Snapping reuses
 * {@link Snap} (#59), which is unit-free, in image px here. Java only, so no golden fixture. Never modifies its inputs, but {@link #draw}.
 */
public final class Move {
    private Move() {}

    /** Lifted pixels at (x, y) in the image: pixels and mask cropped to the selection's bounds. */
    public record Piece(int x, int y, RawImage pixels, Mask mask) {}

    /** The floating piece (null when nothing was selected) and the image with the lifted area clear. */
    public record Lifted(Piece piece, RawImage rest) {}

    /** The offset to add to the dragged box, and the guide line it snapped to per axis (null: none). */
    public record Snapped(int dx, int dy, SnapLine guideX, SnapLine guideY) {}

    public static Lifted lift(RawImage img, Mask m) {
        RawImage rest = PixelEdit.erase(img, m);
        int[] b = m.bounds();
        if (b == null) return new Lifted(null, rest);
        int w = img.width(), pw = b[2] - b[0], ph = b[3] - b[1];
        byte[] src = img.data(), d = new byte[pw * ph * 4];
        boolean[] on = new boolean[pw * ph];
        for (int y = 0; y < ph; y++)
            for (int x = 0; x < pw; x++) {
                int p = (b[1] + y) * w + b[0] + x, q = y * pw + x;
                if (!m.on()[p]) continue;
                on[q] = true;
                System.arraycopy(src, p * 4, d, q * 4, 4);
            }
        return new Lifted(new Piece(b[0], b[1], new RawImage(pw, ph, d), new Mask(pw, ph, on)), rest);
    }

    /** A copy of img with the piece drawn source-over (straight alpha) moved by dx, dy; what falls off is dropped. */
    public static RawImage place(RawImage img, Piece piece, int dx, int dy) {
        RawImage out = new RawImage(img.width(), img.height(), img.data().clone());
        draw(out, piece, dx, dy);
        return out;
    }

    /** {@link #place} into img itself, for a drag's every frame (the one method here that modifies its input). */
    public static void draw(RawImage img, Piece piece, int dx, int dy) {
        int w = img.width(), h = img.height();
        byte[] d = img.data(), s = piece.pixels().data();
        int pw = piece.pixels().width(), ph = piece.pixels().height();
        for (int y = 0; y < ph; y++) {
            int ty = piece.y() + dy + y;
            if (ty < 0 || ty >= h) continue;
            for (int x = 0; x < pw; x++) {
                int tx = piece.x() + dx + x, q = y * pw + x;
                if (tx < 0 || tx >= w || !piece.mask().on()[q]) continue;
                int o = (ty * w + tx) * 4, sa = s[q * 4 + 3] & 0xff, da = d[o + 3] & 0xff;
                if (sa == 0) continue;
                if (sa == 255 || da == 0) { System.arraycopy(s, q * 4, d, o, 4); continue; }
                double a = sa / 255.0, b = da / 255.0 * (1 - a), out = a + b;
                for (int c = 0; c < 3; c++) d[o + c] = (byte) Math.round(((s[q * 4 + c] & 0xff) * a + (d[o + c] & 0xff) * b) / out);
                d[o + 3] = (byte) Math.round(out * 255);
            }
        }
    }

    /** The mask moved by dx, dy (Move Selection: the outline only); what falls off is dropped. */
    public static Mask translate(Mask m, int dx, int dy) {
        int w = m.width(), h = m.height();
        boolean[] on = new boolean[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if (m.on()[y * w + x] && x + dx >= 0 && x + dx < w && y + dy >= 0 && y + dy < h) on[(y + dy) * w + x + dx] = true;
        return new Mask(w, h, on);
    }

    /**
     * The bounding boxes { x0, y0, x1, y1 } (right and bottom exclusive) of the image's opaque areas, 8-connected over
     * alpha 128 and up, in scan order; areas under minPx pixels are left out. Call it on the image minus the lifted piece.
     */
    public static List<int[]> areas(RawImage img, int minPx) {
        int w = img.width(), h = img.height();
        byte[] d = img.data();
        boolean[] seen = new boolean[w * h];
        int[] stack = new int[w * h];
        List<int[]> out = new ArrayList<>();
        for (int start = 0; start < w * h; start++) {
            if (seen[start] || (d[start * 4 + 3] & 0xff) < 128) continue;
            int top = 0, n = 0, x0 = w, y0 = h, x1 = 0, y1 = 0;
            stack[top++] = start;
            seen[start] = true;
            while (top > 0) {
                int p = stack[--top], px = p % w, py = p / w;
                n++;
                x0 = Math.min(x0, px); x1 = Math.max(x1, px + 1); y0 = Math.min(y0, py); y1 = Math.max(y1, py + 1);
                for (int ny = Math.max(0, py - 1); ny <= Math.min(h - 1, py + 1); ny++)
                    for (int nx = Math.max(0, px - 1); nx <= Math.min(w - 1, px + 1); nx++) {
                        int q = ny * w + nx;
                        if (!seen[q] && (d[q * 4 + 3] & 0xff) >= 128) { seen[q] = true; stack[top++] = q; }
                    }
            }
            if (n >= minPx) out.add(new int[] {x0, y0, x1, y1});
        }
        return out;
    }

    /**
     * Snap the dragged box (x, y, w, h in image px) within tol px: its left / centre / right and top / middle / bottom
     * against the image's edges and centre, the other areas' (from {@link #areas}) and the extra guide lines; the
     * nearest per axis wins ({@link Snap#snapAxis}). The offset is rounded to whole px, so a centre may land half a px off.
     * No other areas or guides is an empty list or array, never null.
     */
    public static Snapped snap(int x, int y, int w, int h, int imgW, int imgH, List<int[]> others,
                               double[] guideXs, double[] guideYs, double tol) {
        List<SnapLine> xs = new ArrayList<>(Snap.boxLines(0, imgW, "image")), ys = new ArrayList<>(Snap.boxLines(0, imgH, "image"));
        for (int[] b : others) { xs.addAll(Snap.boxLines(b[0], b[2], "area")); ys.addAll(Snap.boxLines(b[1], b[3], "area")); }
        for (double g : guideXs) xs.add(new SnapLine(g, "guide"));
        for (double g : guideYs) ys.add(new SnapLine(g, "guide"));
        Snap.BoxSnap s = Snap.snapBox(new Snap.Box(x, x + w, y, y + h), xs, ys, tol);
        return new Snapped(s.x() == null ? 0 : (int) Math.round(s.x().d()), s.y() == null ? 0 : (int) Math.round(s.y().d()),
                s.x() == null ? null : s.x().line(), s.y() == null ? null : s.y().line());
    }
}
