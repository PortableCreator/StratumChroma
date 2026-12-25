package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The editor shell (#76 E6): its layout, a stroke as one History step, its own undo, and Done as one app step. */
class PixelEditorTest {
    @TempDir Path dir;

    static <T> T fx(Callable<T> c) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> { try { f.complete(c.call()); } catch (Throwable t) { f.completeExceptionally(t); } });
        return f.get(30, TimeUnit.SECONDS);
    }

    static void settle(AppState st) throws Exception {
        for (int i = 0; i < 600; i++) {
            if (fx(() -> st.result() != null && !st.running())) return;
            Thread.sleep(50);
        }
        fail("no run settled");
    }

    static boolean shown(Node n) {
        if (n == null || n.getScene() == null) return false;
        for (Node p = n; p != null; p = p.getParent()) if (!p.isVisible()) return false;
        return true;
    }

    static Node byText(Node n, String text) {
        if (text.equals(n.getAccessibleText())) return n;
        if (n instanceof javafx.scene.Parent p) for (Node c : p.getChildrenUnmodifiable()) { Node f = byText(c, text); if (f != null) return f; }
        return null;
    }

    /** A key pressed through the scene's filters (App.keys); JavaFX's shortcut is Meta on macOS, Control elsewhere. */
    static void press(Scene scene, KeyCode code, boolean shortcut) {
        boolean mac = System.getProperty("os.name", "").startsWith("Mac");
        javafx.event.Event.fireEvent(scene, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, shortcut && !mac, false, shortcut && mac));
    }

    static javafx.scene.input.MouseEvent mouse(javafx.event.EventType<javafx.scene.input.MouseEvent> type, javafx.scene.input.MouseButton b, double x, double y) {
        return new javafx.scene.input.MouseEvent(type, x, y, x, y, b, 1, false, false, false, false,
                b == javafx.scene.input.MouseButton.PRIMARY, false, b == javafx.scene.input.MouseButton.SECONDARY, false, false, false, null);
    }

    static javafx.scene.control.Button editButton(Scene scene) {
        return (javafx.scene.control.Button) scene.getRoot().lookupAll(".button").stream()
                .filter(n -> n instanceof javafx.scene.control.Button b && "Edit pixels".equals(b.getText())).findFirst().orElseThrow();
    }

    @Test
    void editingHidesTheModelAndPaintsIntoItsOwnCopy() throws Exception {
        FxStart.orSkip();
        FxPlatform platform = new FxPlatform(() -> null);
        AppState st = new AppState(new AppState.Seams(Platform::runLater, Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor(),
                Scheduler.system(), platform, platform, platform, dir, "test"));
        Workbench bench = fx(() -> new Workbench(st, platform));
        Stage[] stage = new Stage[1];
        fx(() -> {
            Scene scene = new Scene(new StackPane(new VBox(bench.columns())), 1440, 860);
            scene.getStylesheets().addAll(App.class.getResource("tokens.css").toExternalForm(), App.class.getResource("app.css").toExternalForm());
            stage[0] = new Stage();
            stage[0].setScene(scene);
            App.keys(scene, st, bench);
            stage[0].show();
            assertTrue(editButton(stage[0].getScene()).isDisabled(), "Edit pixels is off with no image");
            byte[] png = App.class.getResourceAsStream("sample.png").readAllBytes();
            st.importFromBytes(png, "sample.png", null);
            // Its first run is pending: the editor's paint colors are the palette, so it waits for it.
            assertNull(st.result());
            assertTrue(editButton(stage[0].getScene()).isDisabled(), "Edit pixels waits for the first run");
            return null;
        });
        settle(st);
        Scene scene = stage[0].getScene();
        assertTrue(fx(() -> shown(scene.lookup(".face"))), "the face shows");
        assertTrue(fx(() -> shown(scene.lookup(".model-settings-body"))), "Model settings shows");
        assertNotNull(fx(() -> scene.lookup(".properties")), "Properties shows");

        // Edit pixels opens the editor on the selected image; Done with no change adds no step.
        int pastOpen = fx(() -> st.past().size());
        fx(() -> { assertFalse(editButton(scene).isDisabled()); editButton(scene).fire(); return null; });
        assertEquals("a", fx(st::editingKey));
        fx(() -> { bench.editor.done(); return null; });
        assertFalse(fx(st::isEditing));
        assertEquals(pastOpen, fx(() -> st.past().size()), "an unchanged session is no step");

        assertTrue(fx(() -> st.beginEdit("a")));
        fx(() -> {
            assertFalse(shown(scene.lookup(".face")), "the face is hidden");
            assertFalse(shown(scene.lookup(".model-settings-body")), "Model settings is hidden");
            assertTrue(shown(bench.editor.panel()), "the tools panel shows");
            assertTrue(shown(bench.editor.canvas()), "the canvas shows");
            assertNull(scene.lookup(".properties"), "Properties is out of the column");
            assertFalse(scene.lookup(".layer-list").isMouseTransparent(), "a row's click switches the image (#256)");
            assertTrue(byText(scene.getRoot(), "Add image").isDisabled(), "Add image is off");
            for (Node b : ((javafx.scene.Parent) scene.lookup(".action-bar")).getChildrenUnmodifiable())
                if (b instanceof javafx.scene.control.Button) assertTrue(b.isDisabled(), "the action bar is off: " + b.getAccessibleText());
            return null;
        });

        int pastBefore = fx(() -> st.past().size());
        byte[] before = fx(() -> bench.editor.copy().data().clone());
        fx(() -> {
            PixelEditor ed = bench.editor;
            ed.primary = "#FF00FF";
            ed.strokeBegin(5, 5, false);
            ed.strokeTo(40, 40);
            ed.strokeEnd();
            return null;
        });
        assertFalse(fx(() -> Arrays.equals(before, bench.editor.copy().data())), "the stroke changed the copy");
        assertArrayEquals(before, fx(() -> st.images().a().raw().data()), "the image as loaded is untouched");
        assertEquals(2, fx(() -> bench.editor.steps().size()), "Open and one stroke");
        assertEquals("Paintbrush", fx(() -> bench.editor.steps().get(1).name()));
        assertEquals(pastBefore, fx(() -> st.past().size()), "no app step while editing");

        // Ctrl+Z through the scene walks the editor's History, not the app's undo.
        fx(() -> { press(scene, KeyCode.Z, true); return null; });
        assertArrayEquals(before, fx(() -> bench.editor.copy().data()), "undone");
        assertEquals(0, fx(() -> bench.editor.current()));
        fx(() -> { press(scene, KeyCode.Y, true); return null; });
        assertEquals(1, fx(() -> bench.editor.current()), "redone");

        // Keys pick tools; S picks Rectangle select (#77).
        fx(() -> {
            bench.editor.key(new KeyEvent(KeyEvent.KEY_PRESSED, "e", "e", KeyCode.E, false, false, false, false));
            assertEquals(PixelEditor.Tool.ERASER, bench.editor.tool);
            bench.editor.key(new KeyEvent(KeyEvent.KEY_PRESSED, "s", "s", KeyCode.S, false, false, false, false));
            assertEquals(PixelEditor.Tool.SELECT_RECT, bench.editor.tool);
            bench.editor.key(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false));
            assertTrue(st.isEditing(), "Esc never closes the editor");
            return null;
        });

        fx(() -> { bench.editor.done(); return null; });
        assertFalse(fx(st::isEditing));
        assertEquals(pastBefore + 1, fx(() -> st.past().size()), "Done is one app step");
        assertNotNull(fx(() -> st.editedOf("a")));
        fx(() -> {
            assertTrue(shown(scene.lookup(".face")), "the face is back");
            return null;
        });

        // A second button pressed mid-stroke starts nothing: Open still gives the opened image back.
        assertTrue(fx(() -> st.beginEdit("a")));
        byte[] opened = fx(() -> bench.editor.copy().data().clone());
        fx(() -> {
            PixelEditor ed = bench.editor;
            ed.select(PixelEditor.Tool.BRUSH);
            ed.primary = "#FF00FF";
            Node c = ed.surface();
            javafx.geometry.Bounds b = c.localToScene(c.getLayoutBounds());
            double x = b.getCenterX(), y = b.getCenterY();
            javafx.event.Event.fireEvent(c, mouse(javafx.scene.input.MouseEvent.MOUSE_PRESSED, javafx.scene.input.MouseButton.PRIMARY, x, y));
            javafx.event.Event.fireEvent(c, mouse(javafx.scene.input.MouseEvent.MOUSE_DRAGGED, javafx.scene.input.MouseButton.PRIMARY, x + 20, y));
            javafx.event.Event.fireEvent(c, mouse(javafx.scene.input.MouseEvent.MOUSE_PRESSED, javafx.scene.input.MouseButton.SECONDARY, x - 30, y - 30));
            javafx.event.Event.fireEvent(c, mouse(javafx.scene.input.MouseEvent.MOUSE_RELEASED, javafx.scene.input.MouseButton.SECONDARY, x - 30, y - 30));
            assertEquals(2, ed.steps().size(), "Open and the first stroke");
            ed.goTo(0);
            return null;
        });
        assertArrayEquals(opened, fx(() -> bench.editor.copy().data()), "every painted pixel is in a step");

        // Closing (or New, Open, Save) with strokes open commits them first, so they are asked about, not dropped.
        fx(() -> { bench.editor.primary = "#00FF00"; bench.editor.strokeBegin(8, 8, false); bench.editor.strokeEnd(); return null; });
        platform.scriptedAnswers.add("cancel");
        assertFalse(fx(() -> st.confirmDiscard()).get(10, TimeUnit.SECONDS), "asked, and cancelled");
        assertEquals(1, platform.asked);
        assertFalse(fx(st::isEditing), "the session was committed");
        fx(() -> { stage[0].close(); return null; });
    }
}
