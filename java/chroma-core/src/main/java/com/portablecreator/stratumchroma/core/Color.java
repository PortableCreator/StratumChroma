package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RGB;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of src/core/color.ts: sRGB <-> CIELAB and the palette helpers. Exactness rules that hold for
 * the whole port: pow and cbrt go through StrictMath (fdlibm, as V8's Math does), a Float32Array
 * element is widened to double before any arithmetic (Java would subtract floats in float), and a
 * store into a Float32Array rounds with (float).
 */
public final class Color {
    private Color() {}

    static double toLinear(double c) {
        double s = c / 255;
        return s <= 0.04045 ? s / 12.92 : StrictMath.pow((s + 0.055) / 1.055, 2.4);
    }

    static int fromLinear(double v) {
        double s = v <= 0.0031308 ? v * 12.92 : 1.055 * StrictMath.pow(v, 1 / 2.4) - 0.055;
        return (int) Math.max(0, Math.min(255, Js.round(s * 255)));
    }

    // D65 white point
    static final double XN = 0.95047, YN = 1.0, ZN = 1.08883;

    static double fLab(double t) { return t > 216.0 / 24389 ? StrictMath.cbrt(t) : (841.0 / 108) * t + 4.0 / 29; }

    static double fLabInv(double t) { return t > 6.0 / 29 ? t * t * t : (108.0 / 841) * (t - 4.0 / 29); }

    /** Writes L, a, b into `out` at `o`. */
    public static void rgbToLab(double r, double g, double b, float[] out, int o) {
        double lr = toLinear(r), lg = toLinear(g), lb = toLinear(b);
        double x = (0.4124564 * lr + 0.3575761 * lg + 0.1804375 * lb) / XN;
        double y = (0.2126729 * lr + 0.7151522 * lg + 0.072175 * lb) / YN;
        double z = (0.0193339 * lr + 0.119192 * lg + 0.9503041 * lb) / ZN;
        double fx = fLab(x), fy = fLab(y), fz = fLab(z);
        out[o] = (float) (116 * fy - 16);
        out[o + 1] = (float) (500 * (fx - fy));
        out[o + 2] = (float) (200 * (fy - fz));
    }

    public static RGB labToRgb(double L, double a, double bb) {
        double fy = (L + 16) / 116, fx = fy + a / 500, fz = fy - bb / 200;
        double x = fLabInv(fx) * XN, y = fLabInv(fy) * YN, z = fLabInv(fz) * ZN;
        double lr = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z;
        double lg = -0.969266 * x + 1.8760108 * y + 0.041556 * z;
        double lb = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z;
        return new RGB(fromLinear(lr), fromLinear(lg), fromLinear(lb));
    }

    /** Squared CIE76 distance, in double as JavaScript computes it from Float32Array elements. */
    public static double labDist2(float[] a, int ai, float[] b, int bi) {
        double dl = (double) a[ai] - b[bi], da = (double) a[ai + 1] - b[bi + 1], db = (double) a[ai + 2] - b[bi + 2];
        return dl * dl + da * da + db * db;
    }

    private static final String HEX = "0123456789abcdef";

    public static String toHex(int r, int g, int b) {
        return "#" + HEX.charAt((r >> 4) & 15) + HEX.charAt(r & 15) + HEX.charAt((g >> 4) & 15) + HEX.charAt(g & 15) + HEX.charAt((b >> 4) & 15) + HEX.charAt(b & 15);
    }

    private static final Pattern HEX6 = Pattern.compile("^#?([0-9a-f]{6})$", Pattern.CASE_INSENSITIVE);

    /** null when `hex` is not #rrggbb. */
    public static RGB parseHex(String hex) {
        Matcher m = HEX6.matcher(hex.strip());
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group(1), 16);
        return new RGB((n >> 16) & 255, (n >> 8) & 255, n & 255);
    }

    /** Perceptual lightness 0..100 (a Float32Array element, as there), used to order depth bands. */
    public static double lightness(double r, double g, double b) {
        float[] tmp = new float[3];
        rgbToLab(r, g, b, tmp, 0);
        return tmp[0];
    }

    /** An eyedropper pick (#56): within ΔE maxDE of a palette hex it snaps to that exact hex. */
    public static String snapHex(String picked, List<String> targets, double maxDE) {
        RGB p = parseHex(picked);
        if (p == null) return picked;
        float[] lab = new float[6];
        rgbToLab(p.r(), p.g(), p.b(), lab, 0);
        double best = maxDE * maxDE;
        String out = toHex(p.r(), p.g(), p.b());
        for (String hex : targets) {
            RGB t = parseHex(hex);
            if (t == null) continue;
            rgbToLab(t.r(), t.g(), t.b(), lab, 3);
            double d = labDist2(lab, 0, lab, 3);
            if (d <= best) { best = d; out = toHex(t.r(), t.g(), t.b()); }
        }
        return out;
    }

    public static String snapHex(String picked, List<String> targets) { return snapHex(picked, targets, 1); }
}
