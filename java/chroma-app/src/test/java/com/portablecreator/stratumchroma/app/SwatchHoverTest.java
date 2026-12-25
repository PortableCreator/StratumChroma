package com.portablecreator.stratumchroma.app;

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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.mouse;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.settle;
import static org.junit.jupiter.api.Assertions.*;

/** #227: a palette row hovered and held starts no refresh loop; #228: an emit with nothing to rebuild is cheap. */
class SwatchHoverTest {
    @TempDir Path dir;

    @Test
    void aHoveredRowHeldStillEmitsNothingMore() throws Exception {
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
        try {
            int[] emits = {0};
            fx(() -> { st.addListener(() -> emits[0]++); return null; });
            // The pointer rests on the first row. Like the scene does at each pulse, a row taken out from under
            // it gets an exit and the row now under it an enter: before #227 every emit replaced the rows, so this never ended.
            int after = fx(() -> {
                Node row = scene.getRoot().lookup(".swatch-row");
                Event.fireEvent(row, mouse(MouseEvent.MOUSE_ENTERED, MouseButton.NONE, 1, 1));
                int first = emits[0];
                for (int i = 0; i < 50 && row.getScene() == null; i++) {
                    Event.fireEvent(row, mouse(MouseEvent.MOUSE_EXITED, MouseButton.NONE, 1, 1));
                    row = scene.getRoot().lookup(".swatch-row");
                    Event.fireEvent(row, mouse(MouseEvent.MOUSE_ENTERED, MouseButton.NONE, 1, 1));
                }
                // Held still: an enter again on the same row is no change.
                Event.fireEvent(row, mouse(MouseEvent.MOUSE_ENTERED, MouseButton.NONE, 1, 1));
                assertEquals(1, first, "the first enter focuses its color once");
                assertNotNull(st.focusColor());
                return emits[0] - first;
            });
            System.out.println("#227 emits after the first: " + after);
            assertEquals(0, after, "no further emits while the pointer rests on the row");
            fx(() -> {
                Node row = scene.getRoot().lookup(".swatch-row");
                Event.fireEvent(row, mouse(MouseEvent.MOUSE_EXITED, MouseButton.NONE, 1, 1));
                assertNull(st.focusColor(), "leaving the row clears the focus");
                return null;
            });

            // #228: an emit with nothing to rebuild keeps every row and chip: the same nodes, not new ones.
            fx(() -> {
                List<Node> before = shown(scene);
                assertTrue(before.stream().anyMatch(n -> n.getStyleClass().contains("swatch-row")) && before.stream().anyMatch(n -> n.getStyleClass().contains("layer-row"))
                        && before.stream().anyMatch(n -> n.getStyleClass().contains("chip-pick")), "rows and chips to compare");
                st.setStatus(st.status());
                List<Node> now = shown(scene);
                assertEquals(before.size(), now.size());
                for (int i = 0; i < before.size(); i++) assertSame(before.get(i), now.get(i), "kept: " + before.get(i).getStyleClass());
                return null;
            });

            // A row made transparent under the pointer is replaced, and its exit comes while it is out of the scene:
            // that still clears the focus, or Undo brings the color back and the face fades to it.
            Node[] hovered = new Node[1];
            Object[] was = new Object[1];
            fx(() -> {
                was[0] = st.result();
                hovered[0] = scene.getRoot().lookup(".swatch-row");
                Event.fireEvent(hovered[0], mouse(MouseEvent.MOUSE_ENTERED, MouseButton.NONE, 1, 1));
                var focused = st.focusColor();
                st.makeTransparent(st.result().palette.stream().filter(p -> focused.equals(p.rgb())).findFirst().orElseThrow().index());
                return null;
            });
            rerun(st, was);
            fx(() -> {
                was[0] = st.result();
                assertNull(hovered[0].getScene(), "the row was replaced");
                Event.fireEvent(hovered[0], mouse(MouseEvent.MOUSE_EXITED, MouseButton.NONE, 1, 1));
                st.undo();
                return null;
            });
            rerun(st, was);
            fx(() -> { assertNull(st.focusColor(), "a replaced row's exit clears the focus"); return null; });

            // #228: an emit that changes nothing any panel shows (no run, the same result), with the CSS and layout
            // pass it causes: on the FX thread it costs about what a pass with no emit does.
            double emit = median(scene, () -> st.setStatus(st.status())), idle = median(scene, () -> { });
            System.out.println("#228 emit with nothing to rebuild: median " + emit + " ms with CSS and layout, " + idle + " ms with no emit");
        } finally {
            fx(() -> { stage[0].close(); return null; });
        }
    }

    /** Waits for a run after the one in `was[0]`. */
    private static void rerun(AppState st, Object[] was) throws Exception {
        for (int i = 0; i < 600; i++) {
            if (fx(() -> st.result() != was[0] && !st.running())) return;
            Thread.sleep(50);
        }
        fail("no new run settled");
    }

    /** Every palette row, layer row and color chip on screen, in scene order. */
    private static List<Node> shown(Scene scene) {
        List<Node> out = new ArrayList<>();
        for (String c : List.of(".swatch-row", ".layer-row", ".chip-pick")) out.addAll(scene.getRoot().lookupAll(c));
        return out;
    }

    /** The median FX time of `change` and the CSS and layout pass after it, over 30 runs after 30 to warm up. */
    private static double median(Scene scene, Runnable change) throws Exception {
        return fx(() -> {
            double[] t = new double[30];
            for (int i = 0; i < 60; i++) {
                long t0 = System.nanoTime();
                change.run();
                scene.getRoot().applyCss();
                scene.getRoot().layout();
                if (i >= 30) t[i - 30] = (System.nanoTime() - t0) / 1e6;
            }
            java.util.Arrays.sort(t);
            return t[15];
        });
    }
}
