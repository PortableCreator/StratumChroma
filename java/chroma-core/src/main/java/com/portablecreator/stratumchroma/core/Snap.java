package com.portablecreator.stratumchroma.core;

import java.util.List;

/** Port of src/core/snap.ts: smart guides for the placement box (#59), pure math on the face plane in mm. */
public final class Snap {
    private Snap() {}

    /** A snap target on one axis: a line at `at` mm, and what it is. */
    public record SnapLine(double at, String name) {}

    /** An axis-aligned box on the face, in mm. */
    public record Box(double x0, double x1, double y0, double y1) {}

    /** Move the box by d to land on the line. */
    public record AxisSnap(double d, SnapLine line) {}

    public record BoxSnap(AxisSnap x, AxisSnap y) {}

    /**
     * The nearest of the box's middle, start and end to a target line, within tol mm; null when nothing
     * is that close. Ties go to the first: the middle, then the earlier line.
     */
    public static AxisSnap snapAxis(double lo, double hi, List<SnapLine> lines, double tol) {
        AxisSnap best = null;
        for (double v : new double[]{(lo + hi) / 2, lo, hi})
            for (SnapLine line : lines) {
                double d = line.at() - v;
                if (Math.abs(d) <= tol && (best == null || Math.abs(d) < Math.abs(best.d()) - 1e-6)) best = new AxisSnap(d, line);
            }
        return best;
    }

    public static BoxSnap snapBox(Box box, List<SnapLine> xs, List<SnapLine> ys, double tol) {
        return new BoxSnap(snapAxis(box.x0(), box.x1(), xs, tol), snapAxis(box.y0(), box.y1(), ys, tol));
    }

    /** The start, middle and end of a box as targets. */
    public static List<SnapLine> boxLines(double lo, double hi, String name) {
        return List.of(new SnapLine(lo, name + " edge"), new SnapLine((lo + hi) / 2, name + " center"), new SnapLine(hi, name + " edge"));
    }

    /** Rotation in 15° steps, when within tolDeg of one. */
    public static double snapAngle(double deg, double tolDeg) {
        double s = Js.round(deg / 15) * 15;
        return Math.abs(s - deg) <= tolDeg ? s : deg;
    }

    public static double snapAngle(double deg) { return snapAngle(deg, 3); }
}
