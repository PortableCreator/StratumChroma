package com.portablecreator.stratumchroma.app;

import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.settle;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.shown;
import static org.junit.jupiter.api.Assertions.*;

import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.Executors;

/** Opening and closing the editor (#226): the new layout at once under a wipe that takes no input; none under reduced motion. */
class EditorMotionTest {
    @TempDir Path dir;

    @Test
    void theLayoutSwitchesAtOnceUnderAWipe() throws Exception {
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
            st.importFromBytes(App.class.getResourceAsStream("sample.png").readAllBytes(), "sample.png", null);
            return null;
        });
        settle(st);
        Scene scene = stage[0].getScene();
        bench.motion = () -> true;
        double previewW = fx(() -> bench.wipes.getParent().getChildrenUnmodifiable().get(3).getLayoutBounds().getWidth()); // Model preview

        assertTrue(fx(() -> st.beginEdit("a")));
        fx(() -> {
            assertFalse(shown(scene.lookup(".face")), "the face is gone at once");
            assertTrue(shown(bench.editor.canvas()), "the canvas is in at once");
            assertEquals(3, bench.wipes.getChildren().size(), "Model preview, Model settings and Properties wipe off");
            assertTrue(bench.wipes.isMouseTransparent(), "clicks go to the new layout");
            assertEquals(previewW, ((ImageView) bench.wipes.getChildren().getFirst()).getFitWidth(), 0.5, "the preview's picture at its old width");
            return null;
        });
        long until = System.currentTimeMillis() + (long) Tokens.MOTION_LAYOUT + 5000; // polled: a busy runner may lag
        while (fx(() -> bench.wipes.getChildren().size()) > 0 && System.currentTimeMillis() < until) Thread.sleep(50);
        assertEquals(0, (int) fx(() -> bench.wipes.getChildren().size()), "the wipe ends");

        fx(() -> { bench.editor.done(); return null; });
        assertFalse(fx(st::isEditing));
        fx(() -> {
            assertTrue(shown(scene.lookup(".face")), "the face is back at once");
            assertEquals(3, bench.wipes.getChildren().size(), "closing wipes too");
            return null;
        });

        // reduced motion: one frame, no wipe
        bench.motion = () -> false;
        assertTrue(fx(() -> st.beginEdit("a")));
        fx(() -> {
            assertTrue(bench.wipes.getChildren().isEmpty(), "no wipe under reduced motion");
            assertTrue(shown(bench.editor.canvas()));
            bench.editor.done();
            assertTrue(bench.wipes.getChildren().isEmpty());
            stage[0].close();
            return null;
        });
    }
}
