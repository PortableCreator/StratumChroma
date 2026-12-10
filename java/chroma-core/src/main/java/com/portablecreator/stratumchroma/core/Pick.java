package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.core.Types.RGB;

import java.util.List;
import java.util.Map;

/** Port of src/core/pick.ts: the eyedropper, the loupe and Background only's edge flood (#56, #55, #63). */
public final class Pick {
    private Pick() {}

    /**
     * Which pixel of a gw x gh picture drawn into a boxW x boxH element with object-fit: contain lies
     * under (x, y); null on the letterbox bars.
     */
    public static Integer cellAt(double x, double y, double boxW, double boxH, double gw, double gh) {
        double k = Math.min(boxW / gw, boxH / gh);
        double px = Math.floor((x - (boxW - gw * k) / 2) / k);
        double py = Math.floor((y - (boxH - gh * k) / 2) / k);
        return px >= 0 && py >= 0 && px < gw && py < gh ? (int) (py * gw + px) : null;
    }

    /** A Result cell's row hex: its pixel is that row's color exactly, so it matches by RGB; null on a clear cell. */
    public static String pickResult(byte[] rgba, int cell, List<PaletteEntry> palette) {
        int o = cell * 4;
        if ((rgba[o + 3] & 0xff) < 128) return null;
        for (PaletteEntry p : palette)
            if (p.rgb().r() == (rgba[o] & 0xff) && p.rgb().g() == (rgba[o + 1] & 0xff) && p.rgb().b() == (rgba[o + 2] & 0xff)) return p.hex();
        return null;
    }

    /** An Original cell's color, snapped to a palette hex within ΔE 1; null where clear. */
    public static String pickOriginal(byte[] rgba, int cell, List<String> hexes) {
        int o = cell * 4;
        if ((rgba[o + 3] & 0xff) < 128) return null;
        return Color.snapHex(Color.toHex(rgba[o] & 0xff, rgba[o + 1] & 0xff, rgba[o + 2] & 0xff), hexes);
    }

    /** Alt + click (#56): the row a picked hex belongs to, {index} or {base: true}; null when no row prints it. */
    public static Map<String, Object> rowOf(List<PaletteEntry> palette, String hex) {
        if (hex == null) return null;
        for (PaletteEntry e : palette)
            if (e.hex().equalsIgnoreCase(hex)) return Boolean.TRUE.equals(e.base()) ? Map.of("base", true) : Map.of("index", e.index());
        return null;
    }

    public record Loupe(double left, double top) {}

    /** The loupe's top-left for a size box beside the pointer, gap off both axes, flipped where it would leave the window. */
    public static Loupe loupeAt(double x, double y, double size, double gap, double winW, double winH) {
        double left = x + gap + size > winW ? x - gap - size : x + gap;
        double top = y + gap + size > winH ? y - gap - size : y + gap;
        return new Loupe(Math.max(0, left), Math.max(0, top));
    }

    /**
     * Background only (#55, #63): the cells of color rgb that reach the image's edge through that color,
     * clear cells or the colors already keyed (through), as clearing it would take them.
     */
    public static byte[] edgeCells(byte[] rgba, int w, RGB rgb, List<RGB> through) {
        int n = rgba.length / 4, h = n / w;
        byte[] seen = new byte[n];
        int[] stack = new int[n];
        int[] top = {0};
        java.util.function.IntConsumer push = p -> {
            if (seen[p] == 0 && open(rgba, p, rgb, through)) { seen[p] = 1; stack[top[0]++] = p; }
        };
        for (int x = 0; x < w; x++) { push.accept(x); push.accept((h - 1) * w + x); }
        for (int y = 0; y < h; y++) { push.accept(y * w); push.accept(y * w + w - 1); }
        while (top[0] > 0) {
            int p = stack[--top[0]], x = p % w;
            if (x > 0) push.accept(p - 1);
            if (x < w - 1) push.accept(p + 1);
            if (p >= w) push.accept(p - w);
            if (p < n - w) push.accept(p + w);
        }
        return seen;
    }

    public static byte[] edgeCells(byte[] rgba, int w, RGB rgb) { return edgeCells(rgba, w, rgb, List.of()); }

    private static boolean is(byte[] rgba, int p, RGB c) {
        return (rgba[p * 4] & 0xff) == c.r() && (rgba[p * 4 + 1] & 0xff) == c.g() && (rgba[p * 4 + 2] & 0xff) == c.b();
    }

    private static boolean open(byte[] rgba, int p, RGB rgb, List<RGB> through) {
        if ((rgba[p * 4 + 3] & 0xff) < 128 || is(rgba, p, rgb)) return true;
        for (RGB c : through) if (is(rgba, p, c)) return true;
        return false;
    }
}
