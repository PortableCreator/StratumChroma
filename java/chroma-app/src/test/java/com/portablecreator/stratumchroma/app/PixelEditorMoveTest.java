package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.PixelEdit.Mode;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.portablecreator.stratumchroma.app.PixelEditorSelectionTest.mouse;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Move selected pixels and Move selection (#78) on a clear 100 x 100 image with one red 10 x 10 square at (2, 40):
 * its centre is at x 7, so a drag of 41 brings it 2 px from the image's centre line (snaps) and one of 30 leaves
 * every line at least 8 px off (does not). With no scene the canvas is unfitted: zoom 1, points are image pixels.
 */
class PixelEditorMoveTest {
    static final int N = 100;
    @TempDir Path dir;
    AppState st;
    FxPlatform platform;
    PixelEditor ed;

    static RawImage image() {
        byte[] d = new byte[N * N * 4];
        for (int y = 40; y < 50; y++)
            for (int x = 2; x < 12; x++) { int i = (y * N + x) * 4; d[i] = (byte) 255; d[i + 3] = (byte) 255; }
        return new RawImage(N, N, d);
    }

    int alpha(int x, int y) { return ed.copy().data()[(y * N + x) * 4 + 3] & 0xff; }

    /** The x range of opaque pixels on row 45. */
    int[] span() {
        int x0 = -1, x1 = -1;
        for (int x = 0; x < N; x++) if (alpha(x, 45) == 255) { if (x0 < 0) x0 = x; x1 = x + 1; }
        return new int[] {x0, x1};
    }

    static byte[] visible(byte[] d) {
        byte[] o = d.clone();
        for (int i = 0; i < o.length; i += 4) if (o[i + 3] == 0) o[i] = o[i + 1] = o[i + 2] = 0;
        return o;
    }

    void drag(double x0, double y0, double x1, double y1, boolean alt) throws Exception {
        fx(() -> {
            var n = ed.surface();
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_PRESSED, MouseButton.PRIMARY, x0, y0, false, false, alt));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_DRAGGED, MouseButton.PRIMARY, (x0 + x1) / 2, (y0 + y1) / 2, false, false, alt));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_DRAGGED, MouseButton.PRIMARY, x1, y1, false, false, alt));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_RELEASED, MouseButton.PRIMARY, x1, y1, false, false, alt));
            return null;
        });
    }

    boolean key(KeyCode c, boolean shift) throws Exception {
        return fx(() -> ed.key(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", c, shift, false, false, false)));
    }

    @BeforeEach
    void open() throws Exception {
        FxStart.orSkip();
        platform = new FxPlatform(() -> null);
        st = new AppState(new AppState.Seams(Platform::runLater, Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor(),
                Scheduler.system(), platform, platform, platform, dir, "test"));
        RawImage img = image();
        ed = fx(() -> {
            PixelEditor e = new PixelEditor(st);
            e.open("a", img, img, "A");
            e.select(PixelEditor.Tool.SELECT_RECT);
            e.selectBox(2, 40, 12, 50, Mode.REPLACE, false);
            e.select(PixelEditor.Tool.MOVE);
            return e;
        });
    }

    @Test
    void aDragMovesThePixelsAndLeavesTheirPlaceClearAsOneStep() throws Exception {
        int steps = fx(() -> ed.steps().size());
        drag(5, 45, 15, 45, true);
        assertTrue(fx(ed::floating), "it floats until committed");
        assertArrayEquals(new int[] {12, 22}, fx(this::span), "drawn at its new place while floating");
        assertEquals(steps, fx(() -> ed.steps().size()), "no step while it floats");
        assertTrue(key(KeyCode.ENTER, false));
        assertFalse(fx(ed::floating));
        assertArrayEquals(new int[] {12, 22}, fx(this::span));
        assertEquals(0, fx(() -> alpha(2, 45)), "the old place is clear");
        assertEquals(steps + 1, fx(() -> ed.steps().size()), "one History step");
        assertEquals("Move selected pixels", fx(() -> ed.steps().get(ed.current()).name()));
        assertTrue(fx(() -> ed.selection().get(12, 40) && !ed.selection().get(2, 40)), "the selection moved with them");
        fx(() -> { ed.undo(); return null; });
        assertArrayEquals(new int[] {2, 12}, fx(this::span), "undo puts them back");
        assertTrue(fx(() -> ed.selection().get(2, 40)));
    }

    @Test
    void escPutsThemBackAndAddsNoStep() throws Exception {
        byte[] before = fx(() -> ed.copy().data().clone());
        int steps = fx(() -> ed.steps().size());
        drag(5, 45, 25, 45, true);
        drag(25, 45, 35, 45, true);
        assertArrayEquals(new int[] {32, 42}, fx(this::span), "a second drag moves the same float");
        key(KeyCode.ESCAPE, false);
        assertArrayEquals(before, fx(() -> ed.copy().data()));
        assertEquals(steps, fx(() -> ed.steps().size()));
        assertTrue(fx(() -> ed.selection().get(2, 40)));
    }

    @Test
    void snapsToTheImageCentreWithinTolerance() throws Exception {
        drag(5, 45, 46, 45, false);
        assertArrayEquals(new int[] {45, 55}, fx(this::span), "2 px off the centre line: snapped onto it");
        fx(() -> { ed.cancelMove(); return null; });
        drag(5, 45, 35, 45, false);
        assertArrayEquals(new int[] {32, 42}, fx(this::span), "8 px off every line: no snap");
        fx(() -> { ed.cancelMove(); return null; });
        drag(5, 45, 46, 45, true);
        assertArrayEquals(new int[] {43, 53}, fx(this::span), "Alt turns snapping off");
    }

    @Test
    void theGuideHidesOnRelease() throws Exception {
        fx(() -> {
            ed.moveBegin(5, 45);
            ed.moveDrag(46, 45, false);
            assertEquals(50.0, ed.snapped()[0]);
            ed.moveEnd();
            assertTrue(Double.isNaN(ed.snapped()[0]));
            return null;
        });
    }

    @Test
    void snapsToAnotherOpaqueArea() throws Exception {
        // a green bar at x 70..86, y 0..10: dragged to x 66..76, the red square's centre (71) is 1 px off the bar's left edge
        fx(() -> {
            ed.select(PixelEditor.Tool.SELECT_RECT);
            ed.selectBox(70, 0, 86, 10, Mode.REPLACE, false);
            ed.primary = "#00FF00";
            ed.fillSelection("#00FF00");
            ed.selectBox(2, 40, 12, 50, Mode.REPLACE, false);
            ed.select(PixelEditor.Tool.MOVE);
            return null;
        });
        fx(() -> { ed.moveBegin(5, 45); ed.moveDrag(69, 45, false); return null; });
        assertEquals(70.0, fx(ed::snapped)[0], "the guide at the bar's edge");
        fx(() -> { ed.moveEnd(); return null; });
        assertArrayEquals(new int[] {65, 75}, fx(this::span), "centred on the bar's edge");
    }

    @Test
    void arrowsNudgeOneOrTenPixels() throws Exception {
        int steps = fx(() -> ed.steps().size());
        assertTrue(key(KeyCode.RIGHT, false));
        assertTrue(key(KeyCode.RIGHT, true));
        assertTrue(key(KeyCode.DOWN, false));
        assertArrayEquals(new int[] {11, 1}, fx(ed::moveOffset));
        key(KeyCode.ENTER, false);
        assertEquals(255, fx(() -> alpha(13, 41)));
        assertEquals(0, fx(() -> alpha(2, 45)));
        assertEquals(steps + 1, fx(() -> ed.steps().size()), "the nudges are one step");
    }

    @Test
    void anotherToolOrAPressOutsideCommits() throws Exception {
        drag(5, 45, 15, 45, true);
        fx(() -> { ed.select(PixelEditor.Tool.BRUSH); return null; });
        assertFalse(fx(ed::floating));
        assertEquals("Move selected pixels", fx(() -> ed.steps().get(ed.current()).name()));
        fx(() -> { ed.select(PixelEditor.Tool.MOVE); return null; });
        drag(15, 45, 25, 45, true);
        fx(() -> { ed.moveBegin(90, 90); return null; });
        assertFalse(fx(ed::floating), "a press outside commits");
        assertArrayEquals(new int[] {22, 32}, fx(this::span));
    }

    @Test
    void moveSelectionMovesTheOutlineOnly() throws Exception {
        byte[] before = fx(() -> ed.copy().data().clone());
        assertTrue(key(KeyCode.M, false));
        assertTrue(fx(() -> ed.moveSelection));
        assertEquals("Move selection", fx(ed::toolLabel));
        drag(5, 45, 25, 45, true);
        key(KeyCode.ENTER, false);
        assertArrayEquals(before, fx(() -> ed.copy().data()), "no pixel moved");
        assertTrue(fx(() -> ed.selection().get(22, 40) && !ed.selection().get(2, 40)));
        assertEquals("Move selection", fx(() -> ed.steps().get(ed.current()).name()));
        key(KeyCode.M, false);
        assertFalse(fx(() -> ed.moveSelection), "M again switches back");
    }

    @Test
    void rulerGuidesMapFromTheFaceIntoA() throws Exception {
        // without a Shape A's printed part (its crop) is stretched to the face: 0 mm is the crop's middle, -W/2 its left edge
        byte[] png = App.class.getResourceAsStream("sample.png").readAllBytes();
        fx(() -> { st.importFromBytes(png, "sample.png", null); return null; });
        PixelEditorTest.settle(st);
        fx(() -> {
            var r = st.result();
            var c = r.aCrop();
            assertNotNull(c);
            double W = r.bounds.x(), H = r.bounds.y();
            var s = com.portablecreator.stratumchroma.services.Records.with(st.settings(), "guides",
                    new com.portablecreator.stratumchroma.core.Types.Guides(java.util.List.of(0.0, -W / 2), java.util.List.of(H / 2)));
            var raw = st.images().a().raw();
            double[][] g = PixelEditor.rulerGuides("a", r, s, true, raw, raw);
            assertArrayEquals(new double[] {(c.x0() + c.x1()) / 2.0, c.x0()}, g[0], 1e-6);
            assertArrayEquals(new double[] {c.y1()}, g[1], 1e-6);
            assertEquals(0, PixelEditor.rulerGuides("a", r, s, false, raw, raw)[0].length, "none while the rulers are off");
            return null;
        });
    }

    @Test
    void aMovedSelectionRoundTripsThroughSaveAndOpen() throws Exception {
        byte[] png = App.class.getResourceAsStream("sample.png").readAllBytes();
        fx(() -> { st.importFromBytes(png, "sample.png", null); return null; });
        PixelEditorTest.settle(st);
        byte[] moved = fx(() -> {
            assertTrue(st.beginEdit("a"));
            RawImage raw = st.images().a().raw();
            ed.open("a", raw, raw, "A");
            ed.select(PixelEditor.Tool.SELECT_RECT);
            ed.selectBox(raw.width() * 0.3, raw.height() * 0.3, raw.width() * 0.6, raw.height() * 0.6, Mode.REPLACE, false);
            ed.select(PixelEditor.Tool.MOVE);
            ed.nudge(25, -10);
            byte[] d = ed.copy().data().clone();
            assertFalse(Arrays.equals(d, raw.data()), "the move changed pixels");
            ed.done(); // commits the float itself
            return d;
        });
        assertArrayEquals(moved, fx(() -> st.editedOf("a").data()), "Done keeps the moved pixels");
        // The load's Max colors suggestion lands first: a save is written off the FX thread (#231), and a change
        // landing meanwhile would rightly stay unsaved.
        for (int i = 0; i < 200 && fx(st::autoColors) == null; i++) Thread.sleep(50);
        PixelEditorTest.settle(st);
        Path file = dir.resolve("moved.scproj");
        platform.scriptedPaths.add(file);
        fx(st::saveProject).get(10, TimeUnit.SECONDS);
        assertFalse(fx(st::isDirty));
        fx(st::newProject).get(10, TimeUnit.SECONDS);
        assertNull(fx(() -> st.editedOf("a")));
        platform.scriptedPaths.add(file);
        fx(st::openProject).get(10, TimeUnit.SECONDS);
        // the file keeps a clear pixel's alpha, not its color
        assertArrayEquals(visible(moved), visible(fx(() -> st.editedOf("a").data())), "the moved pixels come back from the file");
    }

    @Test
    void movingAClearAreaIsASelectionStep() throws Exception {
        int steps = fx(() -> {
            ed.select(PixelEditor.Tool.SELECT_RECT);
            ed.selectBox(60, 60, 70, 70, Mode.REPLACE, false);
            ed.select(PixelEditor.Tool.MOVE);
            return ed.steps().size();
        });
        fx(() -> { ed.nudge(10, 0); ed.commitMove(); return null; });
        assertEquals(steps + 1, fx(() -> ed.steps().size()), "no pixel changed, but the selection moved: one step");
        assertTrue(fx(() -> ed.steps().get(ed.current()).sel().get(70, 60)), "the step holds the moved selection");
        fx(() -> { ed.undo(); return null; });
        assertTrue(fx(() -> ed.selection().get(60, 60) && !ed.selection().get(75, 60)), "undo puts the selection back");
    }

    @Test
    void undoWhileFloatingTakesBackTheMove() throws Exception {
        byte[] before = fx(() -> ed.copy().data().clone());
        fx(() -> { ed.nudge(10, 0); ed.undo(); return null; });
        assertFalse(fx(ed::floating));
        assertArrayEquals(before, fx(() -> ed.copy().data()), "the pixels are back");
        assertTrue(fx(() -> ed.selection().get(2, 40) && !ed.selection().get(15, 40)), "and the selection");
        fx(() -> { ed.redo(); return null; });
        assertArrayEquals(new int[] {12, 22}, fx(this::span), "redo moves them again");
    }

    @Test
    void deleteAndRevertWhileFloatingCommitFirst() throws Exception {
        byte[] before = fx(() -> ed.copy().data().clone());
        int steps = fx(() -> ed.steps().size());
        fx(() -> { ed.nudge(10, 0); ed.fillSelection(null); return null; });
        assertFalse(fx(ed::floating));
        assertArrayEquals(new int[] {-1, -1}, fx(this::span), "Delete erased the moved pixels, nothing left behind");
        assertEquals(steps + 2, fx(() -> ed.steps().size()), "the move, then the erase");
        fx(() -> { ed.undo(); ed.nudge(5, 0); ed.revert(); return null; });
        assertFalse(fx(ed::floating));
        assertArrayEquals(before, fx(() -> ed.copy().data()), "Revert edits after the float landed");
    }

    @Test
    void theSnapToleranceIsSixScreenPixels() throws Exception {
        // at 200% 6 screen px are 3 image px: the right edge 4 px off the image's edge does not snap, 2 px off does
        fx(() -> { ed.zoomAt(0, 0, 2); ed.moveBegin(5, 45); ed.moveDrag(5 + 84, 45, false); return null; });
        assertTrue(Double.isNaN(fx(ed::snapped)[0]), "4 image px at 200% is 8 screen px");
        fx(() -> { ed.moveDrag(5 + 86, 45, false); ed.moveEnd(); return null; });
        assertArrayEquals(new int[] {90, 100}, fx(this::span), "2 image px off: snapped to the edge");
    }

    @Test
    void aDragSnapsToARulerGuideWhileTheRulersShow() throws Exception {
        byte[] png = App.class.getResourceAsStream("sample.png").readAllBytes();
        fx(() -> { st.importFromBytes(png, "sample.png", null); return null; });
        PixelEditorTest.settle(st);
        double W = fx(() -> st.result().bounds.x());
        fx(() -> { st.setGuides(new com.portablecreator.stratumchroma.core.Types.Guides(java.util.List.of(W * 0.13), java.util.List.of())); return null; });
        PixelEditorTest.settle(st);
        for (boolean rulers : new boolean[] {true, false}) {
            double[] at = fx(() -> {
                st.setRulers(rulers);
                RawImage raw = st.images().a().raw();
                double gx = PixelEditor.rulerGuides("a", st.result(), st.settings(), true, raw, raw)[0][0];
                ed.open("a", raw, raw, "A");
                ed.select(PixelEditor.Tool.SELECT_RECT);
                ed.selectBox(10, 10, 30, 30, Mode.REPLACE, false);
                ed.select(PixelEditor.Tool.MOVE);
                ed.moveBegin(20, 20);
                ed.moveDrag(20 + Math.round(gx - 10), 20, false);
                double s = ed.snapped()[0];
                ed.cancelMove();
                return new double[] {gx, s};
            });
            if (rulers) assertEquals(at[0], at[1], 1e-9, "the left edge snaps to the guide");
            else assertNotEquals(at[0], at[1], "no guide while the rulers are off");
        }
    }

    @Test
    void rulerGuidesOfACutLayerMapIntoItsCrop() throws Exception {
        // a layer the pipeline cut to a box (Pipeline's cutTo) is stretched to the face by that box, not its whole canvas
        byte[] png = App.class.getResourceAsStream("sample.png").readAllBytes();
        fx(() -> { st.importFromBytes(png, "sample.png", null); st.importFromBytes(png, "layer.png", null); return null; });
        PixelEditorTest.settle(st);
        String id = fx(() -> st.settings().added().getFirst().id());
        fx(() -> { st.setPlacement("merge", id); return null; });
        Thread.sleep(500); // past the debounce, so settle waits for this run and not the last one
        PixelEditorTest.settle(st);
        fx(() -> {
            var r = st.result();
            var c = r.aCrop();
            RawImage raw = st.images().a().raw();
            assertTrue(c.x0() > 0 || c.y0() > 0 || c.x1() < raw.width() || c.y1() < raw.height(), "the sample has a margin to cut");
            double W = r.bounds.x(), H = r.bounds.y();
            var s = com.portablecreator.stratumchroma.services.Records.with(st.settings(), "guides",
                    new com.portablecreator.stratumchroma.core.Types.Guides(java.util.List.of(0.0, -W / 2), java.util.List.of(H / 2)));
            double[][] g = PixelEditor.rulerGuides(id, r, s, true, raw, raw);
            // the sample's outline mirrors itself, so the layer locks as A's reverse: on the back, mirrored, cut to its own part (A's)
            var info = r.layers.get(id);
            assertTrue(info.reverse() && info.placement().equals("back"));
            boolean h = info.mirror().equals("horizontal"), v = info.mirror().equals("vertical");
            assertArrayEquals(new double[] {(c.x0() + c.x1()) / 2.0, h ? c.x1() : c.x0()}, g[0], 1e-6);
            assertArrayEquals(new double[] {v ? c.y0() : c.y1()}, g[1], 1e-6);
            return null;
        });
    }

    @Test
    void rulerGuidesOfAMergedLayerOnAsCanvasMapIntoAsCrop() throws Exception {
        // the sample with its left 40% cleared: A's size, so cut to A's printed part, but no mirror of A, so merged and movable
        byte[] png = App.class.getResourceAsStream("sample.png").readAllBytes();
        var bi = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
        var half = new java.awt.image.BufferedImage(bi.getWidth(), bi.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < bi.getHeight(); y++)
            for (int x = (int) (bi.getWidth() * 0.4); x < bi.getWidth(); x++) half.setRGB(x, y, bi.getRGB(x, y));
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(half, "png", out);
        fx(() -> { st.importFromBytes(png, "sample.png", null); st.importFromBytes(out.toByteArray(), "half.png", null); return null; });
        PixelEditorTest.settle(st);
        String id = fx(() -> st.settings().added().getFirst().id());
        fx(() -> { st.setPlacement("merge", id); return null; });
        Thread.sleep(500);
        PixelEditorTest.settle(st);
        fx(() -> {
            var r = st.result();
            var c = r.aCrop();
            assertEquals("merge", r.layers.get(id).placement());
            RawImage raw = st.images().added().getFirst().slot().raw();
            double W = r.bounds.x();
            var s = com.portablecreator.stratumchroma.services.Records.with(st.settings(), "guides",
                    new com.portablecreator.stratumchroma.core.Types.Guides(java.util.List.of(0.0, -W / 2), java.util.List.of()));
            double[][] g = PixelEditor.rulerGuides(id, r, s, true, raw, st.images().a().raw());
            assertArrayEquals(new double[] {(c.x0() + c.x1()) / 2.0, c.x0()}, g[0], 1e-6, "A's crop, not the layer's whole canvas");
            return null;
        });
    }
}
