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
import java.util.concurrent.Executors;

import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static org.junit.jupiter.api.Assertions.*;

/** The editor's selections and fills (#77) on a synthetic image: a red left half, a blue right half with a red dot. */
class PixelEditorSelectionTest {
    static final int W = 20, H = 10;
    @TempDir Path dir;
    PixelEditor ed;

    static RawImage image() {
        byte[] d = new byte[W * H * 4];
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                int i = (y * W + x) * 4;
                boolean red = x < 10 || x == 15 && y == 5;
                d[i] = (byte) (red ? 255 : 0);
                d[i + 2] = (byte) (red ? 0 : 255);
                d[i + 3] = (byte) 255;
            }
        return new RawImage(W, H, d);
    }

    int alpha(int x, int y) { return ed.copy().data()[(y * W + x) * 4 + 3] & 0xff; }
    int red(int x, int y) { return ed.copy().data()[(y * W + x) * 4] & 0xff; }
    int green(int x, int y) { return ed.copy().data()[(y * W + x) * 4 + 1] & 0xff; }

    static KeyEvent key(KeyCode c, boolean shortcut) {
        return new KeyEvent(KeyEvent.KEY_PRESSED, "", "", c, false, shortcut, false, false);
    }

    static final boolean MAC = System.getProperty("os.name", "").startsWith("Mac");

    /** A mouse event on the editor's surface; with no scene the canvas is unfitted, so its points are image pixels. */
    static MouseEvent mouse(javafx.event.EventType<MouseEvent> t, MouseButton b, double x, double y, boolean shift, boolean ctrl, boolean alt) {
        return new MouseEvent(t, x, y, x, y, b, 1, shift, ctrl && !MAC, alt, ctrl && MAC,
                b == MouseButton.PRIMARY, false, b == MouseButton.SECONDARY, false, false, false, null);
    }

    /** A left-button drag from (x0, y0) through (xm, ym) to (x1, y1), with the modifiers held throughout. */
    void drag(double x0, double y0, double xm, double ym, double x1, double y1, boolean shift, boolean ctrl, boolean alt) throws Exception {
        fx(() -> {
            var n = ed.surface();
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_PRESSED, MouseButton.PRIMARY, x0, y0, shift, ctrl, alt));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_DRAGGED, MouseButton.PRIMARY, xm, ym, shift, ctrl, alt));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_RELEASED, MouseButton.PRIMARY, x1, y1, shift, ctrl, alt));
            return null;
        });
    }

    @BeforeEach
    void open() throws Exception {
        FxStart.orSkip();
        FxPlatform platform = new FxPlatform(() -> null);
        AppState st = new AppState(new AppState.Seams(Platform::runLater, Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor(),
                Scheduler.system(), platform, platform, platform, dir, "test"));
        RawImage img = image();
        ed = fx(() -> { PixelEditor e = new PixelEditor(st); e.open("a", img, img, "A"); return e; });
    }

    @Test
    void aRectSelectionThenDeleteClearsExactlyThatRect() throws Exception {
        fx(() -> { ed.select(PixelEditor.Tool.SELECT_RECT); ed.selectBox(2, 3, 6, 8, Mode.REPLACE, false); ed.key(key(KeyCode.DELETE, false)); return null; });
        int cleared = 0;
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                boolean in = x >= 2 && x < 6 && y >= 3 && y < 8;
                assertEquals(in ? 0 : 255, alpha(x, y), x + "," + y);
                if (in) cleared++;
            }
        assertEquals(20, cleared);
        assertEquals("Erase selection", fx(() -> ed.steps().get(ed.current()).name()));
    }

    @Test
    void theWandAtToleranceZeroSelectsOneFlatArea() throws Exception {
        fx(() -> { ed.tolerance = 0; ed.global = false; ed.wandAt(12, 2, Mode.REPLACE); return null; });
        assertEquals(10 * H - 1, fx(() -> ed.selection().count()), "the blue half less its red dot");
        assertFalse(fx(() -> ed.selection().get(15, 5)));
        fx(() -> { ed.global = true; ed.wandAt(0, 0, Mode.REPLACE); return null; });
        assertEquals(10 * H + 1, fx(() -> ed.selection().count()), "global: the red half and the dot");
        // Ctrl adds, Alt subtracts
        fx(() -> { ed.wandAt(12, 2, Mode.ADD); return null; });
        assertEquals(W * H, fx(() -> ed.selection().count()));
        fx(() -> { ed.global = false; ed.wandAt(0, 0, Mode.SUBTRACT); return null; });
        assertEquals(10 * H, fx(() -> ed.selection().count()), "the blue half and the dot");
    }

    @Test
    void theBucketFillsContiguousOnlyAndRespectsTheSelection() throws Exception {
        fx(() -> { ed.primary = "#00FF00"; ed.tolerance = 0; ed.global = false; ed.bucketAt(0, 0, false); return null; });
        assertEquals(255, green(3, 3));
        assertEquals(0, green(15, 5), "the dot is not joined to the red half");
        assertEquals(255, red(15, 5));
        // inside a selection the fill stops at its edge
        fx(() -> { ed.selectBox(12, 0, 14, H, Mode.REPLACE, false); ed.primary = "#000000"; ed.bucketAt(12, 0, false); return null; });
        assertEquals(0, ed.copy().data()[(0 * W + 12) * 4 + 2] & 0xff, "filled inside");
        assertEquals(255, ed.copy().data()[(0 * W + 16) * 4 + 2] & 0xff, "blue outside the selection");
        assertEquals(255, ed.copy().data()[(0 * W + 11) * 4 + 2] & 0xff);
        // a right click fills with the secondary, Transparent clears
        fx(() -> { ed.secondary = null; ed.selectBox(0, 0, 0, 0, Mode.REPLACE, false); ed.bucketAt(0, 0, true); return null; });
        assertNull(fx(ed::selection), "a click with no drag deselects");
        assertEquals(0, alpha(0, 0));
    }

    @Test
    void theBrushIsClippedToTheSelection() throws Exception {
        fx(() -> {
            ed.selectBox(0, 0, 5, H, Mode.REPLACE, false);
            ed.select(PixelEditor.Tool.BRUSH);
            ed.primary = "#00FF00";
            ed.size = 6;
            ed.strokeBegin(2, 5, false);
            ed.strokeTo(18, 5);
            ed.strokeEnd();
            return null;
        });
        assertEquals(255, green(3, 5), "painted inside");
        for (int y = 0; y < H; y++) for (int x = 5; x < W; x++) assertEquals(0, green(x, y), "nothing outside " + x + "," + y);
        // a stroke wholly outside changes nothing and adds no step
        int steps = fx(() -> ed.steps().size());
        fx(() -> { ed.strokeBegin(15, 5, false); ed.strokeTo(18, 2); ed.strokeEnd(); return null; });
        assertEquals(steps, fx(() -> ed.steps().size()));
    }

    @Test
    void undoStepsBackThroughSelectionAndFill() throws Exception {
        byte[] before = ed.copy().data().clone();
        fx(() -> {
            ed.select(PixelEditor.Tool.SELECT_ELLIPSE);
            ed.selectBox(0, 0, 10, 10, Mode.REPLACE, false);
            ed.key(key(KeyCode.I, true));   // invert
            ed.primary = "#00FF00";
            ed.key(key(KeyCode.BACK_SPACE, false)); // fill with the primary
            return null;
        });
        assertEquals(java.util.List.of("Open", "Ellipse select", "Invert selection", "Fill selection"),
                fx(() -> ed.steps().stream().map(PixelEditor.Step::name).toList()));
        assertEquals(255, green(19, 9));
        assertEquals(0, green(5, 5), "the ellipse's middle is outside the inverted selection");
        int inverted = fx(() -> ed.selection().count());
        fx(() -> { ed.key(key(KeyCode.Z, true)); return null; });
        assertArrayEquals(before, ed.copy().data(), "the fill undone");
        assertEquals(inverted, fx(() -> ed.selection().count()), "the selection as it was");
        fx(() -> { ed.key(key(KeyCode.Z, true)); return null; });
        assertEquals(W * H - inverted, fx(() -> ed.selection().count()), "the ellipse again");
        fx(() -> { ed.key(key(KeyCode.Z, true)); return null; });
        assertNull(fx(ed::selection), "Open: nothing selected");
        fx(() -> { ed.key(key(KeyCode.Y, true)); ed.key(key(KeyCode.Y, true)); ed.key(key(KeyCode.Y, true)); return null; });
        assertEquals(255, green(19, 9), "redone");
        // Ctrl+A, Ctrl+D; deselecting twice is one step
        fx(() -> { ed.key(key(KeyCode.A, true)); ed.key(key(KeyCode.D, true)); ed.key(key(KeyCode.D, true)); return null; });
        assertEquals("Deselect", fx(() -> ed.steps().get(ed.current()).name()));
        assertEquals("Select all", fx(() -> ed.steps().get(ed.current() - 1).name()));
    }

    @Test
    void sCyclesTheSelectionToolsAndFPicksTheBucket() throws Exception {
        fx(() -> {
            for (PixelEditor.Tool t : java.util.List.of(PixelEditor.Tool.SELECT_RECT, PixelEditor.Tool.SELECT_ELLIPSE, PixelEditor.Tool.LASSO,
                    PixelEditor.Tool.WAND, PixelEditor.Tool.SELECT_RECT)) {
                ed.key(key(KeyCode.S, false));
                assertEquals(t, ed.tool);
            }
            ed.key(key(KeyCode.F, false));
            assertEquals(PixelEditor.Tool.BUCKET, ed.tool);
            ed.selectLasso(new double[] {0, 4, 0}, new double[] {0, 0, 4}, Mode.REPLACE);
            assertTrue(ed.selection().get(0, 0));
            assertFalse(ed.selection().get(3, 3));
            return null;
        });
    }

    @Test
    void theMouseDrawsEachShapeWithItsModifiers() throws Exception {
        fx(() -> { ed.select(PixelEditor.Tool.SELECT_RECT); return null; });
        drag(2, 3, 4, 5, 6, 8, false, false, false);
        assertEquals(20, fx(() -> ed.selection().count()), "a 4 x 5 rectangle");
        assertTrue(fx(() -> ed.selection().get(2, 3) && !ed.selection().get(6, 8)));
        drag(0, 0, 1, 1, 2, 2, false, false, false);
        drag(10, 0, 11, 1, 12, 2, false, true, false);
        assertEquals(8, fx(() -> ed.selection().count()), "Ctrl adds");
        drag(0, 0, 1, 1, 1, 1, false, false, true);
        assertEquals(7, fx(() -> ed.selection().count()), "Alt subtracts");
        drag(0, 0, 5, 5, 11, 2, false, true, true);
        assertEquals(5, fx(() -> ed.selection().count()), "Ctrl+Alt intersects with 0..11 x 0..2: three on the left, (10, 0) and (10, 1)");
        drag(0, 0, 2, 1, 4, 2, true, false, false);
        assertEquals(16, fx(() -> ed.selection().count()), "Shift: a 4 x 4 square");

        fx(() -> { ed.select(PixelEditor.Tool.SELECT_ELLIPSE); return null; });
        drag(0, 0, 5, 5, 10, 10, false, false, false);
        assertEquals("Ellipse select", fx(() -> ed.steps().get(ed.current()).name()));
        assertFalse(fx(() -> ed.selection().get(0, 0)), "a corner is outside the ellipse");
        assertTrue(fx(() -> ed.selection().get(5, 5) && ed.selection().get(5, 0)));

        fx(() -> {
            ed.select(PixelEditor.Tool.LASSO);
            var n = ed.surface();
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_PRESSED, MouseButton.PRIMARY, 0, 0, false, false, false));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_DRAGGED, MouseButton.PRIMARY, 8, 0, false, false, false));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_RELEASED, MouseButton.PRIMARY, 0, 8, false, false, false));
            return null;
        });
        assertTrue(fx(() -> ed.selection().get(1, 1) && !ed.selection().get(7, 7)), "the lasso's triangle");
        assertEquals("Lasso select", fx(() -> ed.steps().get(ed.current()).name()));
    }

    @Test
    void aSecondButtonDoesNotEndTheDrag() throws Exception {
        fx(() -> {
            ed.select(PixelEditor.Tool.SELECT_RECT);
            var n = ed.surface();
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_PRESSED, MouseButton.PRIMARY, 0, 0, false, false, false));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_DRAGGED, MouseButton.PRIMARY, 3, 3, false, false, false));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_PRESSED, MouseButton.SECONDARY, 3, 3, false, false, false));
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_RELEASED, MouseButton.SECONDARY, 3, 3, false, false, false));
            assertNull(ed.selection(), "nothing committed on the right button's release");
            javafx.event.Event.fireEvent(n, mouse(MouseEvent.MOUSE_RELEASED, MouseButton.PRIMARY, 6, 6, false, false, false));
            return null;
        });
        assertEquals(36, fx(() -> ed.selection().count()));
    }

    @Test
    void aFillThatChangesNothingAddsNoStepAndRedoKeepsTheSelection() throws Exception {
        fx(() -> { ed.primary = "#FF0000"; ed.tolerance = 0; ed.bucketAt(0, 0, false); return null; });
        assertEquals(1, fx(() -> ed.steps().size()), "red over red");
        fx(() -> {
            ed.selectBox(0, 0, 4, 4, Mode.REPLACE, false);
            ed.selectBox(1, 1, 1, 1, Mode.REPLACE, false);
            return null;
        });
        assertEquals("Deselect", fx(() -> ed.steps().get(ed.current()).name()), "a click under Replace deselects");
        fx(() -> {
            ed.undo();
            ed.primary = "#00FF00";
            ed.key(key(KeyCode.BACK_SPACE, false));
            ed.undo();
            ed.redo();
            return null;
        });
        assertEquals("Fill selection", fx(() -> ed.steps().get(ed.current()).name()));
        assertEquals(16, fx(() -> ed.selection().count()), "the selection after the redone fill");
    }

    @Test
    void theOutlineIsDrawnWhileSomethingIsSelected() throws Exception {
        fx(() -> {
            var scene = new javafx.scene.Scene(new javafx.scene.layout.StackPane(ed.canvas()), 400, 300);
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            ed.selectBox(2, 2, 6, 6, Mode.REPLACE, false);
            return null;
        });
        var img = fx(ed::outlineImage);
        assertNotNull(img);
        int lit = 0;
        for (int y = 0; y < (int) img.getHeight(); y++)
            for (int x = 0; x < (int) img.getWidth(); x++) if (img.getPixelReader().getArgb(x, y) != 0) lit++;
        assertTrue(lit > 0, "the outline has pixels");
        fx(() -> { ed.deselect(); return null; });
        assertNull(fx(ed::outlineImage), "nothing drawn with nothing selected");
    }
}
