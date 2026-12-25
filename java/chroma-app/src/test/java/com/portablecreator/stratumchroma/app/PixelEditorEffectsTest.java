package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Effects;
import com.portablecreator.stratumchroma.core.Effects.Effect;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;

import static com.portablecreator.stratumchroma.app.PixelEditorTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** The editor's Effects and Clean-up (#76 E8b), and what left Properties and the palette for them. */
class PixelEditorEffectsTest {
    @TempDir Path dir;

    @Test
    void effectsAreHistoryStepsAndCleanUpIsPartOfDone() throws Exception {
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
            st.importFromBytes(App.class.getResourceAsStream("sample.png").readAllBytes(), "sample.png", null);
            return null;
        });
        settle(st);
        Scene scene = stage[0].getScene();

        // Properties keeps placement, mirror, transform and size only; the palette has no make-transparent drop.
        fx(() -> {
            Node props = scene.lookup(".properties");
            assertNotNull(props);
            assertNull(props.lookup(".titled-pane"), "no Clean-up in Properties");
            assertNull(byText(props, "Background only"), "no Background only");
            assertTrue(props.lookupAll(".chip-pick").isEmpty(), "no transparent chips");
            assertTrue(props.lookupAll(".slider").isEmpty(), "no clean-up sliders on A");
            assertTrue(scene.getRoot().lookupAll(".swatch-drop").stream().noneMatch(n -> String.valueOf(n.getAccessibleText()).contains("transparent")),
                    "no make-transparent drop on the palette");
            return null;
        });

        int past = fx(() -> st.past().size());
        fx(() -> { editButton(scene).fire(); return null; });
        assertEquals("a", fx(st::editingKey));
        byte[] opened = fx(() -> bench.editor.copy().data().clone());
        RawImage original = fx(() -> st.images().a().raw());

        // Replace a color: the secondary becomes the primary, one History step recorded as an effect.
        String from = fx(() -> st.result().palette.get(0).hex().toUpperCase());
        fx(() -> {
            PixelEditor ed = bench.editor;
            ed.fx = PixelEditor.Fx.REPLACE;
            ed.secondary = from;
            ed.primary = "#FF00FF";
            ed.fxTolerance = 0;
            assertEquals(Effect.replace(from, "#FF00FF", 0), ed.effectNow());
            return ed.applyEffect(ed.effectNow());
        }).get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("Replace a color", fx(() -> bench.editor.steps().get(bench.editor.current()).name()));
        assertEquals(List.of(Effect.replace(from, "#FF00FF", 0)), fx(() -> bench.editor.effects()));
        assertArrayEquals(Effects.apply(original, List.of(Effect.replace(from, "#FF00FF", 0))).data(), fx(() -> bench.editor.copy().data()));

        // Ctrl+Z in the editor takes the pixels and the effect back; Ctrl+Y brings both.
        fx(() -> { press(scene, KeyCode.Z, true); return null; });
        assertArrayEquals(opened, fx(() -> bench.editor.copy().data()));
        assertTrue(fx(() -> bench.editor.effects()).isEmpty());
        fx(() -> { press(scene, KeyCode.Y, true); return null; });
        assertEquals(1, fx(() -> bench.editor.effects().size()));

        // Make a color transparent needs a primary color.
        fx(() -> {
            PixelEditor ed = bench.editor;
            ed.fx = PixelEditor.Fx.TRANSPARENT;
            ed.primary = null;
            assertNull(ed.effectNow());
            ed.applyEffect(ed.effectNow());
            assertEquals(2, ed.steps().size(), "nothing applied");
            return null;
        });

        // An effect that changes no pixel (a color the image no longer has) is no step and no effect.
        fx(() -> {
            PixelEditor ed = bench.editor;
            ed.fx = PixelEditor.Fx.REPLACE;
            ed.secondary = from;
            ed.primary = "#00FFFF";
            return ed.applyEffect(ed.effectNow());
        }).get(10, java.util.concurrent.TimeUnit.SECONDS);
        fx(() -> {
            PixelEditor ed = bench.editor;
            assertEquals(2, ed.steps().size(), "no step for an effect that changed nothing");
            assertEquals(1, ed.effects().size());
            return null;
        });

        // While an Apply is computed (#250), the canvas and Done wait, and Apply says so.
        java.util.concurrent.CountDownLatch hold = new java.util.concurrent.CountDownLatch(1);
        st.helper().execute(() -> { try { hold.await(); } catch (InterruptedException ignored) {} });
        java.util.concurrent.CompletableFuture<Void> later = fx(() -> {
            PixelEditor ed = bench.editor;
            ed.fx = PixelEditor.Fx.REPLACE;
            ed.secondary = "#FF00FF";
            ed.primary = from;
            java.util.concurrent.CompletableFuture<Void> f = ed.applyEffect(ed.effectNow());
            assertTrue(ed.applying());
            ed.done();
            assertTrue(st.isEditing(), "Done waits for the Apply");
            assertEquals(2, ed.steps().size());
            return f;
        });
        hold.countDown();
        later.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(fx(() -> bench.editor.applying()));
        assertEquals(3, fx(() -> bench.editor.steps().size()), "it lands as one step");
        fx(() -> { bench.editor.undo(); return null; });

        // A Clean-up slider sets the image's setting; no run and no app step until Done.
        fx(() -> {
            Controls.SliderRow detail = (Controls.SliderRow) bench.editor.panel().lookup("#cleanup-detail");
            assertNotNull(detail, "Detail is in the editor");
            detail.slider.setValue(80);
            return null;
        });
        assertEquals(80, fx(() -> st.settings().detail()));
        assertEquals(past, fx(() -> st.past().size()));
        // It is an editor History step: Ctrl+Z puts the setting and its slider back, Ctrl+Y sets it again.
        fx(() -> {
            PixelEditor ed = bench.editor;
            assertEquals("Detail", ed.steps().get(ed.steps().size() - 1).name());
            ed.undo();
            assertEquals(50, st.settings().detail());
            assertEquals(50, ((Controls.SliderRow) ed.panel().lookup("#cleanup-detail")).slider.getValue());
            ed.redo();
            assertEquals(80, st.settings().detail());
            assertEquals(80, ((Controls.SliderRow) ed.panel().lookup("#cleanup-detail")).slider.getValue());
            return null;
        });

        fx(() -> { bench.editor.done(); return null; });
        assertFalse(fx(st::isEditing));
        assertEquals(past + 1, fx(() -> st.past().size()), "Done is one app step, clean-up included");
        assertEquals(List.of(Effect.replace(from, "#FF00FF", 0)), fx(() -> st.effectsOf("a")));
        settle(st);
        fx(() -> { st.undo(); return null; });
        assertTrue(fx(() -> st.effectsOf("a")).isEmpty());
        assertEquals(50, fx(() -> st.settings().detail()));
        fx(() -> { stage[0].close(); return null; });
    }

    /** An old project's settings as an unpainted edit open as their own History step, which Ctrl+Z takes back. */
    @Test
    void fromProjectSettingsIsAStep() throws Exception {
        FxStart.orSkip();
        FxPlatform platform = new FxPlatform(() -> null);
        AppState st = new AppState(new AppState.Seams(Platform::runLater, Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor(),
                Scheduler.system(), platform, platform, platform, dir, "test"));
        Workbench bench = fx(() -> new Workbench(st, platform));
        Stage[] stage = new Stage[1];
        fx(() -> {
            Scene scene = new Scene(new StackPane(new VBox(bench.columns())), 1440, 860);
            stage[0] = new Stage();
            stage[0].setScene(scene);
            stage[0].show();
            st.importFromBytes(App.class.getResourceAsStream("sample.png").readAllBytes(), "sample.png", null);
            return null;
        });
        settle(st);
        List<Effect> old = List.of(Effect.sharpen(40).labelled(Effects.FROM_PROJECT));
        fx(() -> {
            RawImage raw = st.images().a().raw();
            st.beginEdit("a");
            st.commitEdit("a", Effects.applyCached(raw, old), old);
            st.beginEdit("a");
            return null;
        });
        assertEquals(List.of("Open", Effects.FROM_PROJECT), fx(() -> bench.editor.steps().stream().map(PixelEditor.Step::name).toList()));
        assertEquals(1, fx(() -> bench.editor.current()));
        fx(() -> { bench.editor.undo(); return null; });
        assertTrue(fx(() -> Arrays.equals(st.images().a().raw().data(), bench.editor.copy().data())), "the image as loaded");
        assertTrue(fx(() -> bench.editor.effects()).isEmpty());
        fx(() -> { bench.editor.done(); return null; });
        assertNull(fx(() -> st.editedOf("a")), "Done drops the edit");
        fx(() -> { stage[0].close(); return null; });
    }
}
