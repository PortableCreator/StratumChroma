package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.animation.Animation;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import static com.portablecreator.stratumchroma.app.ModelPreviewTest.until;
import static com.portablecreator.stratumchroma.app.PixelEditorTest.fx;
import static org.junit.jupiter.api.Assertions.*;

/** #235: hover transitions, tooltip delays, the notice's bar and the tweens, with and without reduced motion. No window. */
class MotionTest {
    @TempDir Path dir;

    private static Scene scene(Node root, boolean reduced) {
        Scene s = new Scene(new StackPane(root), 400, 300);
        s.getStylesheets().addAll(App.class.getResource("tokens.css").toExternalForm(), App.class.getResource("app.css").toExternalForm());
        s.getPreferences().setReducedMotion(reduced);
        return s;
    }

    /** How many transitions CSS gives a button. A transition runs only on a showing node, so without a window
     *  this reads the definitions CSS set (Node's package-private list: JavaFX is on the tests' class path). */
    private static int buttonTransitions(boolean reduced) throws Exception {
        java.lang.reflect.Method defs = Node.class.getDeclaredMethod("getTransitionDefinitions");
        defs.setAccessible(true);
        return fx(() -> {
            Button b = new Button("x");
            scene(b, reduced);
            b.applyCss();
            Object v = defs.invoke(b);
            return v == null ? 0 : ((List<?>) v).size();
        });
    }

    @Test
    void hoverEasesUnlessMotionIsReduced() throws Exception {
        FxStart.orSkip();
        assertEquals(1, buttonTransitions(false), "a hover eases the fill");
        assertEquals(0, buttonTransitions(true), "reduced motion: the fill changes at once");
    }

    @Test
    void tooltipsShowAfterTheTokenDelay() throws Exception {
        FxStart.orSkip();
        assertEquals(Duration.millis(Tokens.TIP_DELAY), fx(() -> Controls.tip("Remove").getShowDelay()));
        // every tooltip comes from Controls.tip (or HelpTip's, in Controls), never JavaFX's 1 s default
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java") && !p.endsWith("Controls.java")).toList())
                assertFalse(Files.readString(f).matches("(?s).*new (javafx\\.scene\\.control\\.)?Tooltip\\(.*"), f + " makes its own Tooltip");
        }
    }

    @Test
    void tweenEasesOrSetsAtOnce() throws Exception {
        FxStart.orSkip();
        SimpleDoubleProperty v = new SimpleDoubleProperty(0);
        Timeline t = new Timeline();
        fx(() -> {
            Group g = new Group();
            scene(g, false);
            Motion.tween(g, t, Tokens.MOTION_MOVE, new KeyValue(v, 1.0));
            assertEquals(Animation.Status.RUNNING, t.getStatus());
            assertTrue(v.get() < 1, "not there at once");
            return null;
        });
        until(() -> v.get() == 1.0 && t.getStatus() == Animation.Status.STOPPED);
        fx(() -> {
            Group g = new Group();
            scene(g, true);
            Motion.tween(g, t, Tokens.MOTION_MOVE, new KeyValue(v, 0.0));
            assertEquals(0.0, v.get(), "reduced motion: at once");
            assertEquals(Animation.Status.STOPPED, t.getStatus());
            return null;
        });
        assertEquals(720.0, Motion.nearest(730, 0));
        assertEquals(-10.0, Motion.nearest(0, 350));
    }

    @Test
    void renderTurnEasesBackAndNoticeSitsInTheFaceBar() throws Exception {
        FxStart.orSkip();
        FxPlatform platform = new FxPlatform(() -> null);
        AppState st = new AppState(new AppState.Seams(Platform::runLater, Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor(),
                Scheduler.system(), platform, platform, platform, dir, "test"));
        ModelPreview p = fx(() -> new ModelPreview(st, k -> null, () -> {}));
        fx(() -> {
            scene(p, false);
            p.animate(true, false);
            p.spin.setAngle(370); // a render that turned the model a little over a turn
            p.animate(false, false);
            assertEquals(10.0, p.spin.getAngle(), 1e-9, "no snap: it starts back from where it is, the short way");
            assertEquals(Animation.Status.RUNNING, p.spinBack.getStatus());
            return null;
        });
        until(() -> p.spin.getAngle() == 0.0);

        // #235 item 3: with row 2 closed, the notice is in the face's fixed-height bar, not under the face
        fx(() -> {
            st.setStatus(new AppState.Status("success", "Saved."));
            p.refresh();
            Node notice = p.lookup(".notice");
            assertNotNull(notice);
            assertTrue(notice.getParent().getStyleClass().contains("face-bar"), "in the face's bottom bar");
            assertNotSame(p, notice.getParent());
            return null;
        });
    }

    @Test
    void aTweenHoldsOffTheIdleGc() throws Exception {
        FxStart.orSkip();
        Thread.sleep(400); // past any tween an earlier test started
        assertTrue(fx(() -> {
            SimpleDoubleProperty v = new SimpleDoubleProperty();
            Group g = new Group();
            scene(g, true);
            Motion.tween(g, new Timeline(), 300, new KeyValue(v, 1));
            return !Motion.busy() && v.get() == 1;
        }), "reduced motion: set at once, nothing plays");
        assertTrue(fx(() -> {
            SimpleDoubleProperty v = new SimpleDoubleProperty();
            Group g = new Group();
            scene(g, false);
            Motion.tween(g, new Timeline(), 300, new KeyValue(v, 1));
            return Motion.busy();
        }), "busy while it plays");
        Thread.sleep(400);
        assertFalse(Motion.busy(), "and not after");
    }
}
