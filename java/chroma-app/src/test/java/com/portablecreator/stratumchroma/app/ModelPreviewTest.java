package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.scene.Group;
import javafx.scene.Node;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static org.junit.jupiter.api.Assertions.*;

/** SVG mode's output row (#229): nothing traced or drawn while it is closed, and one fit per shown SVG. No window. */
class ModelPreviewTest {
    @TempDir Path dir;

    static void until(BooleanSupplier cond) throws Exception {
        for (int i = 0; i < 600; i++) {
            if (fx(cond::getAsBoolean)) return;
            Thread.sleep(50);
        }
        fail("timed out");
    }

    @Test
    void svgRowTracesOnlyWhenOpenAndKeepsOneFit() throws Exception {
        FxStart.orSkip();
        FxPlatform platform = new FxPlatform(() -> null);
        AppState st = new AppState(new AppState.Seams(Platform::runLater, Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor(),
                Scheduler.system(), platform, platform, platform, dir, "test"));
        ModelPreview p = fx(() -> new ModelPreview(st, k -> null, () -> {}));
        fx(() -> { st.addListener(p::refresh); return null; });
        byte[] png = App.class.getResourceAsStream("sample.png").readAllBytes();
        fx(() -> { st.importFromBytes(png, "sample.png", null); return null; });
        until(() -> st.result() != null && !st.running() && !st.suggesting());
        fx(() -> { st.patchSettings("mode", "svg"); return null; });
        Thread.sleep(400);
        until(() -> !st.running());
        assertTrue(fx(() -> p.outBody.lookupAll("SVGPath").isEmpty() && st.svg() == null), "nothing traced with row 2 closed");

        fx(() -> st.generate());
        until(() -> st.svg() != null && !st.running());
        Group first = fx(() -> (Group) p.outBody.lookupAll("SVGPath").stream().map(Node::getParent).findFirst().orElseThrow());
        Object art = fx(st::svg);
        fx(() -> { st.patchSettings("detail", 20.0); return null; });
        until(() -> st.svg() != art && !st.running());
        Group second = fx(() -> (Group) p.outBody.lookupAll("SVGPath").stream().map(Node::getParent).findFirst().orElseThrow());
        assertNotSame(first, second);
        double before = fx(first::getScaleX);
        fx(() -> { p.outBody.resize(900, 700); return null; });
        assertEquals(before, fx(first::getScaleX), "a replaced SVG's fit no longer runs on a resize");
        assertNotEquals(before, fx(second::getScaleX), "the shown one fits");
    }
}
