package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;

import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.settle;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** #265: a layer dragged by its grip lands where the drop line is, the target row's top border. */
class LayerPanelDropTest {
    @TempDir Path dir;

    @Test
    void aDroppedLayerLandsAboveTheTargetRow() throws Exception {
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
        for (String name : List.of("b.png", "c.png", "d.png")) {
            fx(() -> { st.importFromBytes(png, name, null); return null; });
            settle(st);
        }
        try {
            Scene scene = stage[0].getScene();
            assertEquals(List.of("L1", "L2", "L3"), fx(() -> ids(st)));
            int past = fx(() -> st.past().size());

            // D onto C's row, the one just under it: the line is D's own place, nothing moves and no step.
            fx(() -> { drag(scene, "L3", "L2"); return null; });
            assertEquals(List.of("L1", "L2", "L3"), fx(() -> ids(st)));
            assertEquals(past, fx(() -> st.past().size()), "no undo step");

            // D onto B's row: between C and B.
            fx(() -> { drag(scene, "L3", "L1"); return null; });
            assertEquals(List.of("L1", "L3", "L2"), fx(() -> ids(st)));
        } finally {
            fx(() -> { stage[0].close(); return null; });
        }
    }

    private static List<String> ids(AppState st) {
        return st.settings().added().stream().map(AddedImage::id).toList();
    }

    private static Node row(Scene scene, String key) {
        return scene.lookup(".layer-list").lookupAll(".layer-row").stream().filter(r -> key.equals(r.getUserData())).findFirst().orElseThrow();
    }

    /** Press on {@code from}'s grip, drag to the middle of {@code to}'s row, release there. */
    private static void drag(Scene scene, String from, String to) {
        scene.getRoot().applyCss();
        scene.getRoot().layout();
        Node grip = row(scene, from).lookup(".grip");
        var b = row(scene, to).localToScene(row(scene, to).getBoundsInLocal());
        double y = (b.getMinY() + b.getMaxY()) / 2;
        Event.fireEvent(grip, mouse(MouseEvent.MOUSE_PRESSED, y));
        Event.fireEvent(grip, mouse(MouseEvent.MOUSE_DRAGGED, y));
        Event.fireEvent(grip, mouse(MouseEvent.MOUSE_RELEASED, y));
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type, double sceneY) {
        return new MouseEvent(type, 10, sceneY, 10, sceneY, MouseButton.PRIMARY, 1,
                false, false, false, false, true, false, false, false, false, false, null);
    }
}
