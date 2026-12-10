package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.app.Placement.Mode;
import com.portablecreator.stratumchroma.app.Placement.Pt;
import com.portablecreator.stratumchroma.core.Compose.Size;
import com.portablecreator.stratumchroma.core.Snap.SnapLine;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.Transform;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The placement box's math (#59), as placement.ts does it: a face 100 x 50 mm on a 200 x 100 grid. */
class PlacementTest {
    private static Placement face(String mirror) {
        List<SnapLine> xs = List.of(new SnapLine(-50, "edge"), new SnapLine(0, "centered"), new SnapLine(50, "edge"));
        List<SnapLine> ys = List.of(new SnapLine(-25, "edge"), new SnapLine(0, "centered"), new SnapLine(25, "edge"));
        return new Placement("L1", "B", new Size(40, 20), Types.IDENTITY_TRANSFORM, mirror, false, 100, 50, 200, 100, xs, ys);
    }

    @Test
    void moveIsInMmAndMirrored() {
        Transform t = face("none").dragTo(Mode.MOVE, new Pt(0, 0), new Pt(20, -10), Types.IDENTITY_TRANSFORM);
        assertEquals(new Transform(10, -5, 1, 0), t);
        // On a horizontally mirrored back face, a drag right moves the stored transform left.
        assertEquals(-10, face("horizontal").dragTo(Mode.MOVE, new Pt(0, 0), new Pt(20, 0), Types.IDENTITY_TRANSFORM).xMm());
    }

    @Test
    void scaleFollowsDistanceFromCentre() {
        // The centre is at grid (100, 50); twice as far is twice the scale.
        assertEquals(2, face("none").dragTo(Mode.SCALE, new Pt(110, 50), new Pt(120, 50), Types.IDENTITY_TRANSFORM).scale());
    }

    @Test
    void snapsToTheCentreWithinReach() {
        Placement p = face("none");
        Placement.Snapped s = p.snap(Mode.MOVE, new Transform(0.4, 7, 1, 0), 1);
        assertEquals(0, s.t().xMm());
        assertEquals(0, s.guides().x());
        assertNull(s.guides().y());
        // Out of reach nothing moves.
        assertNull(p.snap(Mode.MOVE, new Transform(3, 7, 1, 0), 1).guides());
    }

    @Test
    void rotationSnapsTo15Degrees() {
        assertEquals(45, face("none").snap(Mode.ROTATE, new Transform(0, 0, 1, 43.5), 1).t().rotationDeg());
    }

    @Test
    void rulerSteps() {
        // 2 px per mm: ticks every 5 mm (10 px), labels every 50 (100 px).
        assertEquals(5, FaceView.rulerSteps(2)[0]);
        assertEquals(50, FaceView.rulerSteps(2)[1]);
    }
}
