package com.portablecreator.stratumchroma.core;

/** JavaScript's number semantics where Java's differ, for a line-for-line port. */
public final class Js {
    private Js() {}

    /**
     * Math.round: the nearest integer, ties toward +Infinity, which is Java's Math.round too; that one
     * returns a long and maps NaN to 0, and above 2^52 every double is already whole.
     */
    public static double round(double x) {
        if (Double.isNaN(x) || Math.abs(x) >= 0x1p52) return x;
        return Math.round(x);
    }

    /**
     * Math.hypot as V8 computes it (builtins/math.tq): scaled by the largest magnitude, the squares
     * summed with Kahan compensation. Not fdlibm's hypot, which can differ in the last bit.
     */
    public static double hypot(double... xs) {
        double max = 0;
        boolean nan = false;
        for (double x : xs) {
            double a = Math.abs(x);
            if (a == Double.POSITIVE_INFINITY) return Double.POSITIVE_INFINITY;
            if (Double.isNaN(a)) nan = true;
            else if (a > max) max = a;
        }
        if (nan) return Double.NaN;
        if (max == 0) return 0;
        double sum = 0, compensation = 0;
        for (double x : xs) {
            double n = Math.abs(x) / max, summand = n * n - compensation, preliminary = sum + summand;
            compensation = (preliminary - sum) - summand;
            sum = preliminary;
        }
        return Math.sqrt(sum) * max;
    }

    /**
     * String(x): the shortest digits that read back as x (Java 19+'s Double.toString finds the same
     * ones), written plain from 1e-6 to 1e21 as JavaScript does; exponent form outside that.
     */
    public static String str(double x) {
        if (Double.isNaN(x)) return "NaN";
        if (Double.isInfinite(x)) return x > 0 ? "Infinity" : "-Infinity";
        if (x == 0) return "0";
        double a = Math.abs(x);
        if (a >= 1e-6 && a < 1e21) return new java.math.BigDecimal(Double.toString(x)).stripTrailingZeros().toPlainString();
        java.math.BigDecimal d = new java.math.BigDecimal(Double.toString(x)).stripTrailingZeros();
        String digits = d.unscaledValue().abs().toString();
        int exp = digits.length() - 1 - d.scale();
        String mant = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
        return (x < 0 ? "-" : "") + mant + "e" + (exp >= 0 ? "+" : "-") + Math.abs(exp);
    }

    /** Number.prototype.toFixed(f) for |x| < 1e21: the exact binary value rounded, ties away from zero. */
    public static String toFixed(double x, int f) {
        if (Double.isNaN(x)) return "NaN";
        String s = new java.math.BigDecimal(Math.abs(x)).setScale(f, java.math.RoundingMode.HALF_UP).toPlainString();
        return x < 0 && !(x == 0) ? "-" + s : s;
    }

    /** ToInt32 (x | 0, x >> 0): wraps modulo 2^32, NaN and infinities are 0. */
    public static int toInt32(double x) {
        if (Double.isNaN(x) || Double.isInfinite(x)) return 0;
        return (int) (long) (x % 4294967296.0);
    }

    /** A Uint8ClampedArray store: rounds half to even, clamps to 0..255. */
    public static byte clamped(double x) {
        if (Double.isNaN(x)) return 0;
        if (x <= 0) return 0;
        if (x >= 255) return (byte) 255;
        return (byte) (int) Math.rint(x);
    }

    /** A Uint8Array store: ToUint8, modulo 256. */
    public static byte u8(double x) {
        return (byte) toInt32(x);
    }
}
