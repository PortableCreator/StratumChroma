package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Color;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Executors;

import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.press;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.settle;
import static org.junit.jupiter.api.Assertions.*;

/** #76's Done when on a layer: the Eraser (E), the Paintbrush (B) and Revert on B; and a recolored row's chip paints into that row. */
class PixelEditorLayerTest {
    @TempDir Path dir;

    static int alphaAt(byte[] d, int w, int x, int y) { return d[(y * w + x) * 4 + 3] & 0xff; }

    static RGB rgbAt(byte[] d, int w, int x, int y) {
        int p = (y * w + x) * 4;
        return new RGB(d[p] & 0xff, d[p + 1] & 0xff, d[p + 2] & 0xff);
    }

    @Test
    void eraserBrushAndRevertOnALayerAndARecoloredRowPaintsItsCluster() throws Exception {
        FxStart.orSkip();
        FxPlatform platform = new FxPlatform(() -> null);
        AppState st = new AppState(new AppState.Seams(Platform::runLater, Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor(),
                Scheduler.system(), platform, platform, platform, dir, "test"));
        Workbench bench = fx(() -> new Workbench(st, platform));
        Stage[] stage = new Stage[1];
        byte[] png = App.class.getResourceAsStream("sample.png").readAllBytes();
        fx(() -> {
            Scene scene = new Scene(new StackPane(new VBox(bench.columns())), 1440, 860);
            scene.getStylesheets().addAll(App.class.getResource("tokens.css").toExternalForm(), App.class.getResource("app.css").toExternalForm());
            stage[0] = new Stage();
            stage[0].setScene(scene);
            App.keys(scene, st, bench);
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

        // On B: E picks the Eraser and its stroke clears pixels.
        assertTrue(fx(() -> st.beginEdit(b)));
        int w = fx(() -> ed.copy().width()), h = fx(() -> ed.copy().height());
        byte[] original = fx(() -> ed.copy().data().clone());
        int cx = w / 2, cy = h / 2;
        assertEquals(255, alphaAt(original, w, cx, cy), "the sample is opaque in its middle");
        fx(() -> {
            press(scene, KeyCode.E, false);
            assertEquals(PixelEditor.Tool.ERASER, ed.tool);
            ed.strokeBegin(cx, cy, false);
            ed.strokeTo(cx + 10, cy);
            ed.strokeEnd();
            return null;
        });
        assertEquals(0, fx(() -> alphaAt(ed.copy().data(), w, cx, cy)), "the Eraser cleared B's pixels");

        // B picks the Paintbrush; its stroke paints the primary.
        fx(() -> {
            press(scene, KeyCode.B, false);
            assertEquals(PixelEditor.Tool.BRUSH, ed.tool);
            ed.primary = "#FF00FF";
            ed.strokeBegin(cx, cy + 20, false);
            ed.strokeEnd();
            return null;
        });
        assertEquals(new RGB(255, 0, 255), fx(() -> rgbAt(ed.copy().data(), w, cx, cy + 20)), "the Paintbrush painted B");
        assertEquals(3, fx(() -> ed.steps().size()), "Open, the eraser and the brush");

        // Revert edits is a History step back to B as loaded; Ctrl+Z undoes it.
        fx(() -> { ed.revert(); return null; });
        assertArrayEquals(original, fx(() -> ed.copy().data()), "Revert brings back B as loaded");
        fx(() -> { press(scene, KeyCode.Z, true); return null; });
        assertFalse(fx(() -> Arrays.equals(original, ed.copy().data())), "and Ctrl+Z undoes the Revert");
        fx(() -> { ed.revert(); ed.done(); return null; });
        assertFalse(fx(st::isEditing));
        settle(st);

        // A row recolored to green: its chip shows green but paints the row's own cluster color, so the paint prints as that row.
        PaletteEntry row = fx(() -> st.result().palette.stream().filter(p -> !Boolean.TRUE.equals(p.base())).findFirst().orElseThrow());
        fx(() -> { st.overrideColor(row.index(), "#00FF00"); return null; });
        // the run is debounced: wait for the row to print green, not only for an idle state
        for (int i = 0; i < 600 && !fx(() -> st.result().palette.stream().anyMatch(p -> p.hex().equalsIgnoreCase("#00FF00"))); i++) Thread.sleep(50);
        settle(st);
        assertTrue(fx(() -> st.beginEdit("a")));
        fx(() -> {
            // the green chip, as a click on it picks it
            ((javafx.scene.control.Button) ed.panel().lookupAll(".paint-chip").stream().filter(n -> "#00FF00".equals(n.getUserData())).findFirst().orElseThrow()).fire();
            assertEquals("#00FF00", ed.primary);
            ed.strokeBegin(cx, cy, false);
            ed.strokeEnd();
            return null;
        });
        assertEquals(Color.parseHex(row.center()), fx(() -> rgbAt(ed.copy().data(), ed.copy().width(), cx, cy)), "the chip painted the row's cluster color");
        fx(() -> { ed.revert(); ed.done(); stage[0].close(); return null; });
    }
}
