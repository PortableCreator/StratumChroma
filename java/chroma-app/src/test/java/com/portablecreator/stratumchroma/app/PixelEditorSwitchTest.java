package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Executors;

import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.settle;
import static org.junit.jupiter.api.Assertions.*;

/** #256: another layer while editing switches at once when nothing changed, else asks Keep / Discard / Cancel. */
class PixelEditorSwitchTest {
    @TempDir Path dir;

    @Test
    void switchingLayersWhileEditingKeepsDiscardsOrStays() throws Exception {
        FxStart.orSkip();
        FxPlatform platform = new FxPlatform(() -> null);
        AppState st = new AppState(new AppState.Seams(Platform::runLater, Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor(),
                Scheduler.system(), platform, platform, platform, dir, "test"));
        Workbench bench = fx(() -> new Workbench(st, platform));
        bench.motion = () -> false;
        Stage[] stage = new Stage[1];
        byte[] png = App.class.getResourceAsStream("sample.png").readAllBytes();
        fx(() -> {
            Scene scene = new Scene(new StackPane(new VBox(bench.columns())), 1440, 860);
            scene.getStylesheets().addAll(App.class.getResource("tokens.css").toExternalForm(), App.class.getResource("app.css").toExternalForm());
            stage[0] = new Stage();
            stage[0].setScene(scene);
            stage[0].show();
            st.importFromBytes(png, "sample.png", null);
            return null;
        });
        settle(st);
        fx(() -> { st.importFromBytes(png, "layer.png", null); return null; });
        settle(st);
        Scene scene = stage[0].getScene();
        String b = fx(() -> st.settings().added().getFirst().id());
        PixelEditor ed = bench.editor;
        Runnable stroke = () -> {
            int cx = ed.copy().width() / 2, cy = ed.copy().height() / 2;
            ed.strokeBegin(cx, cy, false);
            ed.strokeTo(cx + 10, cy);
            ed.strokeEnd();
        };
        int past = fx(() -> st.past().size());

        // Nothing changed: a click on B's row switches at once, no question, no step.
        assertTrue(fx(() -> st.beginEdit("a")));
        fx(() -> {
            Node row = scene.lookup(".layer-list").lookupAll(".layer-row").stream().filter(r -> b.equals(r.getUserData())).findFirst().orElseThrow();
            row.getOnMouseClicked().handle(null);
            return null;
        });
        assertEquals(b, fx(st::editingKey), "the editor moved to B");
        assertEquals(b, fx(ed::key));
        assertEquals(b, fx(st::selectedSide));
        assertEquals(0, platform.asked, "nothing to keep, nothing asked");
        assertEquals(past, fx(() -> st.past().size()));

        // A stroke on B, then Cancel: still on B with the stroke.
        fx(() -> { stroke.run(); return null; });
        byte[] painted = fx(() -> ed.copy().data().clone());
        platform.scriptedAnswers.add("cancel");
        fx(() -> { bench.switchEdit("a"); return null; });
        assertEquals(1, platform.asked, "a change asks first");
        assertEquals(b, fx(st::editingKey), "Cancel stays");
        assertArrayEquals(painted, fx(() -> ed.copy().data()), "and keeps the stroke");

        // Discard edits: B as it opened, on to A, no step.
        platform.scriptedAnswers.add("discard");
        fx(() -> { bench.switchEdit("a"); return null; });
        assertEquals("a", fx(st::editingKey));
        assertNull(fx(() -> st.editedOf(b)), "B's stroke is gone");
        assertEquals(past, fx(() -> st.past().size()), "a discard is no step");

        // A Clean-up change then Discard: put back, no step, redo kept, nothing unsaved (#256 review).
        double detail = fx(() -> st.settings().detail());
        fx(() -> { st.patchCleanup("a", "detail", detail == 80 ? 20 : 80); return null; });
        assertTrue(fx(ed::changed), "a Clean-up change is a change");
        boolean dirty = fx(st::isDirty);
        platform.scriptedAnswers.add("discard");
        fx(() -> { bench.switchEdit(b); return null; });
        assertEquals(b, fx(st::editingKey));
        assertEquals(detail, fx(() -> st.settings().detail()), "Discard puts Detail back");
        assertEquals(past, fx(() -> st.past().size()), "and records no step");
        assertEquals(dirty, fx(st::isDirty), "nor an unsaved change");
        platform.scriptedAnswers.add("discard");
        fx(() -> { stroke.run(); bench.switchEdit("a"); return null; });
        assertEquals("a", fx(st::editingKey));

        // Keep edits: A's stroke is its own step, and the editor opens on B with B's pixels.
        fx(() -> { stroke.run(); return null; });
        platform.scriptedAnswers.add("keep");
        fx(() -> { bench.switchEdit(b); return null; });
        assertEquals(b, fx(st::editingKey));
        assertNotNull(fx(() -> st.editedOf("a")), "A keeps its stroke");
        assertEquals(past + 1, fx(() -> st.past().size()), "Keep is one app step");
        assertFalse(fx(() -> Arrays.equals(painted, ed.copy().data())), "the canvas shows B as it is, not the discarded stroke");
        assertFalse(fx(ed::changed));

        // Done on B unchanged: closed, no further step, and the run held since A's Done goes.
        fx(() -> { ed.done(); return null; });
        assertFalse(fx(st::isEditing));
        assertEquals(past + 1, fx(() -> st.past().size()));
        settle(st);
        assertNotNull(fx(st::result));
        fx(() -> { stage[0].close(); return null; });
    }
}
