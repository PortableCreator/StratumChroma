package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Compose.Grid;
import com.portablecreator.stratumchroma.core.Types.Hole;
import com.portablecreator.stratumchroma.core.Types.ShapeSettings;
import com.portablecreator.stratumchroma.core.Types.SizeSettings;

/** Port of src/core/shapes.ts: parametric outlines, rasterised by testing each pixel centre in mm. */
public final class Shapes {
    private Shapes() {}

    /** Height of the shape's bounding box (#72): linked, a circle and a hexagon keep their own aspect. */
    public static double shapeHeightMm(ShapeSettings shape, SizeSettings size) {
        if (size.linked() && shape.kind().equals("circle")) return size.widthMm();
        if (size.linked() && shape.kind().equals("hexagon")) return (size.widthMm() * Math.sqrt(3)) / 2;
        return Math.max(1, size.heightMm());
    }

    /** Grid for a shape: the longest edge gets `resolution` pixels. */
    public static Grid shapeGrid(double widthMm, double heightMm, double resolution) {
        double k = resolution / Math.max(widthMm, heightMm);
        return new Grid((int) Math.max(1, Js.round(widthMm * k)), (int) Math.max(1, Js.round(heightMm * k)));
    }

    /** Box of half-size (bx, by) with corner radius r. */
    static boolean inRoundBox(double px, double py, double bx, double by, double r) {
        r = Math.min(r, Math.min(bx, by));
        double qx = Math.abs(px) - bx + r, qy = Math.abs(py) - by + r;
        return Js.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - r <= 0;
    }

    /** Analytic area in mm², hole excluded. */
    public static double shapeAreaMm2(ShapeSettings shape, double w, double h) {
        switch (shape.kind()) {
            case "circle": return (Math.PI * w * h) / 4;
            case "hexagon": return (3.0 / 4) * w * h;
            case "rounded-rect": return w * h - cornerLoss(Math.min(shape.cornerMm(), Math.min(w / 2, h / 2)));
            case "tag": {
                double r = Math.min(shape.cornerMm(), Math.min(w / 2, h / 2));
                return w * h - cornerLoss(h / 2) / 2 - cornerLoss(r) / 2;
            }
            default: return w * h;
        }
    }

    private static double cornerLoss(double r) { return (4 - Math.PI) * r * r; }

    /** 1 inside the shape, 0 outside or inside the hole. */
    public static byte[] shapeMask(ShapeSettings shape, Grid grid, double widthMm, double heightMm) {
        int gw = grid.width(), gh = grid.height();
        double cx = widthMm / gw, cy = heightMm / gh, bx = widthMm / 2, by = heightMm / 2;
        double hexBy = (bx * Math.sqrt(3)) / 2;
        byte[] out = new byte[gw * gh];
        Hole hole = shape.hole();
        double hr = hole.diameterMm() / 2;
        double hx = hole.edge().equals("left") ? -bx + hole.insetMm() : hole.edge().equals("right") ? bx - hole.insetMm() : 0;
        double hy = hole.edge().equals("top") ? -by + hole.insetMm() : hole.edge().equals("bottom") ? by - hole.insetMm() : 0;
        for (int y = 0; y < gh; y++) {
            double py = (y + 0.5) * cy - by;
            for (int x = 0; x < gw; x++) {
                double px = (x + 0.5) * cx - bx;
                boolean inside;
                switch (shape.kind()) {
                    case "circle" -> inside = sq(px / bx) + sq(py / by) <= 1;
                    case "hexagon" -> {
                        double qy = (Math.abs(py) * hexBy) / by;
                        inside = qy <= hexBy && Math.sqrt(3) * Math.abs(px) + qy <= Math.sqrt(3) * bx;
                    }
                    case "rounded-rect" -> inside = inRoundBox(px, py, bx, by, shape.cornerMm());
                    case "tag" -> inside = inRoundBox(px, py, bx, by, px < 0 ? by : shape.cornerMm());
                    default -> inside = true;
                }
                if (inside && hole.enabled() && sq(px - hx) + sq(py - hy) < hr * hr) inside = false;
                if (inside) out[y * gw + x] = 1;
            }
        }
        return out;
    }

    /** x ** 2: fdlibm's pow returns x * x exactly for y = 2. */
    private static double sq(double x) { return x * x; }
}
