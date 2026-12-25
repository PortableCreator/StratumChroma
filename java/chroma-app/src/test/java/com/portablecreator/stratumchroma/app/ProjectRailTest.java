package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.Executors;

import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.settle;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.shown;
import static org.junit.jupiter.api.Assertions.*;

/** #150: Save project is in the Projects column only, a row of the open list that keeps its focus, off without an image. */
class ProjectRailTest {
    @TempDir Path dir;

    static Node saveRow(Scene scene) {
        return scene.getRoot().lookupAll(".layer-row").stream()
                .filter(r -> r.lookupAll(".label").stream().anyMatch(l -> l instanceof Label t && "Save project".equals(t.getText())))
                .filter(PixelEditorTest::shown).findFirst().orElse(null);
    }

    @Test
    void theOpenListHasSaveProjectAndModelSettingsDoesNot() throws Exception {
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
            stage[0].show();
            st.toggleLibrary();
            return null;
        });
        Scene scene = stage[0].getScene();
        assertTrue(fx(() -> saveRow(scene).isDisabled()), "Save project is off with no image");
        fx(() -> { st.importFromBytes(App.class.getResourceAsStream("sample.png").readAllBytes(), "sample.png", null); return null; });
        settle(st);
        Node row = fx(() -> saveRow(scene));
        assertFalse(fx(row::isDisabled), "and on with one");
        assertTrue(fx(() -> shown(row)));
        assertFalse(fx(() -> scene.getRoot().lookupAll(".button").stream()
                .anyMatch(b -> b instanceof javafx.scene.control.Button x && "Save project".equals(x.getText()) && shown(b))), "Model settings has no Save project");
        // A refresh keeps the row, and so its focus.
        fx(() -> { row.requestFocus(); st.setRulers(!st.rulers()); return null; });
        assertSame(row, fx(() -> saveRow(scene)));
        assertTrue(fx(row::isFocused), "the row keeps the focus");
        fx(() -> { stage[0].close(); return null; });
    }
}
