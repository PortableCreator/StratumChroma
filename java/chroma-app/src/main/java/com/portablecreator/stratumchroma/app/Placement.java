package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Compose.Grid;
import com.portablecreator.stratumchroma.core.Compose.Placed;
import com.portablecreator.stratumchroma.core.Compose.Size;
import com.portablecreator.stratumchroma.core.Pipeline;
import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Pipeline.LayerInfo;
import com.portablecreator.stratumchroma.core.Snap;
import com.portablecreator.stratumchroma.core.Snap.Box;
import com.portablecreator.stratumchroma.core.Snap.SnapLine;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.Settings;
import com.portablecreator.stratumchroma.core.Types.Transform;

import java.util.ArrayList;
import java.util.List;

/**
 * Port of src/ui/placement.ts (#59): an image's box on its face, a drag as a new transform, and the
 * lines it snaps to. Grid pixels y down; mm from the face's centre.
 */
record Placement(String side, String letter, Size fit, Transform transform, String mirror, boolean back,
                 double W, double H, int gw, int gh, List<SnapLine> xs, List<SnapLine> ys) {

    /** How near, on screen, a drag snaps. */
    static final double SNAP_PX = 6;

    enum Mode { MOVE, SCALE, ROTATE }

    /** What a snap shows: guide lines in mm from the face's centre, and a label. */
    record Guides(Double x, Double y, String label) {}

    record Pt(double x, double y) {}

    Placement with(Transform t) { return new Placement(side, letter, fit, t, mirror, back, W, H, gw, gh, xs, ys); }

    /** The placed box on the face, in grid pixels (y down), mirror applied. */
    final class Display {
        final double cx, cy, w, h, cos, sin;
        final boolean hflip, vflip;

        Display() {
            hflip = mirror.equals("horizontal");
            vflip = mirror.equals("vertical");
            Placed at = Pipeline.placedFrom(transform, fit, new Grid(gw, gh), W);
            cx = hflip ? gw - at.cx() : at.cx();
            cy = vflip ? gh - at.cy() : at.cy();
            w = at.w();
            h = at.h();
            double rad = Math.toRadians(hflip || vflip ? -at.rotationDeg() : at.rotationDeg());
            cos = Math.cos(rad);
            sin = Math.sin(rad);
        }

        /** local box offset -> grid point */
        Pt pt(double u, double v) { return new Pt(cx + u * cos - v * sin, cy + u * sin + v * cos); }

        List<Pt> corners() {
            return List.of(pt(-w / 2, -h / 2), pt(w / 2, -h / 2), pt(w / 2, h / 2), pt(-w / 2, h / 2));
        }
    }

    Display display() { return new Display(); }

    /** The placed box's bounds on the face, in mm from its centre, y down. */
    Box boxMm() {
        double cell = W / gw, x0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, y0 = Double.MAX_VALUE, y1 = -Double.MAX_VALUE;
        for (Pt q : display().corners()) {
            double x = q.x() * cell - W / 2, y = q.y() * cell - H / 2;
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
        }
        return new Box(x0, x1, y0, y1);
    }

    /** The image `key` moves on its face, or null: a placed, unlocked layer, or A on a Shape's base (#52). */
    static Placement of(String key, ImageResult r, Settings s, boolean rulers) {
        if (r == null || r.faceA == null || r.bounds == null) return null;
        double W = r.bounds.x(), H = r.bounds.y();
        int gw = r.faceA.width(), gh = r.faceA.height();
        Placement p = null;
        if (key.equals("a")) {
            if (r.aFit != null) p = new Placement("a", "A", r.aFit, s.shape().transform(), "none", false, W, H, gw, gh, List.of(), List.of());
        } else {
            AddedImage e = Types.layerOf(s, key);
            LayerInfo info = e == null || r.layers == null ? null : r.layers.get(e.id());
            if (info != null && info.fit() != null && !info.reverse() && !"none".equals(info.placement())) {
                boolean back = "back".equals(info.placement());
                p = new Placement(e.id(), Types.letterOfId(e.id()), info.fit(), e.transform(), back ? info.mirror() : "none", back, W, H, gw, gh, List.of(), List.of());
            }
        }
        return p == null ? null : p.withLines(r, s, rulers);
    }

    /** The face's edges and centre, every other image on the front, the ruler guides and a Shape's ring hole. */
    private Placement withLines(ImageResult r, Settings s, boolean rulers) {
        // shortcut: without a Shape this is the face's box, not the silhouette's own bounds.
        List<SnapLine> lx = new ArrayList<>(List.of(new SnapLine(-W / 2, "edge"), new SnapLine(0, "centered"), new SnapLine(W / 2, "edge")));
        List<SnapLine> ly = new ArrayList<>(List.of(new SnapLine(-H / 2, "edge"), new SnapLine(0, "centered"), new SnapLine(H / 2, "edge")));
        List<Placement> others = new ArrayList<>();
        if (!back) {
            if (!side.equals("a") && r.aFit != null)
                others.add(new Placement("a", "A", r.aFit, s.shape().transform(), "none", false, W, H, gw, gh, List.of(), List.of()));
            for (AddedImage e : s.added()) {
                LayerInfo info = r.layers == null ? null : r.layers.get(e.id());
                if (e.id().equals(side) || info == null || info.fit() == null || !"merge".equals(info.placement()) || info.reverse()) continue;
                others.add(new Placement(e.id(), Types.letterOfId(e.id()), info.fit(), e.transform(), "none", false, W, H, gw, gh, List.of(), List.of()));
            }
        }
        for (Placement o : others) {
            Box b = o.boxMm();
            lx.addAll(Snap.boxLines(b.x0(), b.x1(), o.letter + "'s"));
            ly.addAll(Snap.boxLines(b.y0(), b.y1(), o.letter + "'s"));
        }
        if (rulers) {
            for (double at : s.guides().xs()) lx.add(new SnapLine(at, "guide"));
            for (double at : s.guides().ys()) ly.add(new SnapLine(at, "guide"));
        }
        Types.Hole hole = s.shape().hole();
        if (r.aFit != null && hole.enabled()) {
            double bx = W / 2, by = H / 2;
            lx.add(new SnapLine(hole.edge().equals("left") ? -bx + hole.insetMm() : hole.edge().equals("right") ? bx - hole.insetMm() : 0, "hole"));
            ly.add(new SnapLine(hole.edge().equals("top") ? -by + hole.insetMm() : hole.edge().equals("bottom") ? by - hole.insetMm() : 0, "hole"));
        }
        return new Placement(side, letter, fit, transform, mirror, back, W, H, gw, gh, List.copyOf(lx), List.copyOf(ly));
    }

    record Snapped(Transform t, Guides guides) {}

    /** Snap a dragged transform to the face's lines, within tol mm (#59). */
    Snapped snap(Mode mode, Transform t, double tol) {
        if (mode == Mode.ROTATE) return new Snapped(new Transform(t.xMm(), t.yMm(), t.scale(), Snap.snapAngle(t.rotationDeg())), null);
        Box box = with(t).boxMm();
        if (mode == Mode.SCALE) {
            double w = box.x1() - box.x0(), h = box.y1() - box.y0(), dw = Math.abs(w - W), dh = Math.abs(h - H);
            boolean fw = dw <= 2 * tol, fh = dh <= 2 * tol;
            if (!fw && !fh) return new Snapped(t, null);
            boolean width = fw && (!fh || dw <= dh);
            double k = width ? W / w : H / h;
            return new Snapped(new Transform(t.xMm(), t.yMm(), Math.round(t.scale() * k * 1000) / 1000.0, t.rotationDeg()),
                    new Guides(null, null, "Scale fits the " + (width ? "width" : "height")));
        }
        Snap.BoxSnap sn = Snap.snapBox(box, xs, ys, tol);
        if (sn.x() == null && sn.y() == null) return new Snapped(t, null);
        double dx = sn.x() == null ? 0 : sn.x().d(), dy = sn.y() == null ? 0 : sn.y().d();
        Transform next = new Transform(Math.round((t.xMm() + (mirror.equals("horizontal") ? -dx : dx)) * 1000) / 1000.0,
                Math.round((t.yMm() + (mirror.equals("vertical") ? -dy : dy)) * 1000) / 1000.0, t.scale(), t.rotationDeg());
        return new Snapped(next, new Guides(sn.x() == null ? null : sn.x().line().at(), sn.y() == null ? null : sn.y().line().at(), ""));
    }

    /** A drag on the face, in grid pixels, as a new stored transform. */
    Transform dragTo(Mode mode, Pt from, Pt to, Transform t0) {
        Display b = with(t0).display();
        double cell = W / gw;
        if (mode == Mode.MOVE) {
            double dx = to.x() - from.x(), dy = to.y() - from.y();
            return new Transform(round(t0.xMm() + (b.hflip ? -dx : dx) * cell, 10), round(t0.yMm() + (b.vflip ? -dy : dy) * cell, 10), t0.scale(), t0.rotationDeg());
        }
        if (mode == Mode.SCALE) {
            double r0 = Math.hypot(from.x() - b.cx, from.y() - b.cy);
            if (r0 == 0) r0 = 1;
            double r1 = Math.hypot(to.x() - b.cx, to.y() - b.cy);
            return new Transform(t0.xMm(), t0.yMm(), round(Math.min(20, Math.max(0.05, t0.scale() * (r1 / r0))), 1000), t0.rotationDeg());
        }
        double a0 = Math.atan2(from.y() - b.cy, from.x() - b.cx), a1 = Math.atan2(to.y() - b.cy, to.x() - b.cx);
        double delta = Math.toDegrees(a1 - a0);
        return new Transform(t0.xMm(), t0.yMm(), t0.scale(), round(wrapDeg(t0.rotationDeg() + (b.hflip || b.vflip ? -delta : delta)), 10));
    }

    private static double round(double v, double k) { return Math.round(v * k) / k; }

    private static double wrapDeg(double d) { return (((d + 180) % 360) + 360) % 360 - 180; }
}
