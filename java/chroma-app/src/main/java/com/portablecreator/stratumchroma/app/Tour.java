package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import javafx.animation.AnimationTimer;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.Path;
import javafx.scene.shape.Rectangle;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import static com.portablecreator.stratumchroma.app.Shell.grow;

/**
 * The first-run tour (design/components/Tour, #62): a dimmed window with a cut-out over each step's
 * target and a callout beside it. Targets are tagged with `Tour.target(node, key)`, never found by class;
 * a step whose target is not on screen is skipped, and the targets are read again every frame, so loading
 * the sample brings the image steps in. The layer takes no click: only the callout does.
 */
final class Tour {
    /** Prefs key: finished or skipped once, the tour waits for Take the tour. */
    static final String SEEN = "tourSeen";
    private static final String KEY = "tour";
    private static final double GAP = 12, PAD = 4;

    record Step(String target, String title, String body) {}

    static final List<Step> STEPS = List.of(
            new Step("add-image", "Add an image", "Click Add image, or drop a PNG, JPG or WebP anywhere on the window; pick several at once. A is the base, and B, C and the rest are layers over it."),
            new Step("layers", "Layers", "Front first, with A locked at the bottom. The eye places or hides a layer, the grip reorders it, and the bar below brings it to the front or sends it back, makes it primary or removes it."),
            new Step("face", "The face", "The whole face as it will print. Drag an added layer's box (or A's, on a Shape) to move it, a corner to scale it and the top handle to rotate it; it snaps to the center and edges (hold Alt to place freely)."),
            new Step("max-colors", "Colors", "Max colors is the most filaments the print uses. It is set from the image when you load it: the sample has 11 colors, so it starts at 11. Merge similar joins near shades, so noise does not take a filament."),
            new Step("palette", "The palette", "One row per color and filament. Point at a row for its × (removes the color) and eyedropper (copies an exact color from the image); colors set to the same hex become one."),
            new Step("props", "Properties", "Where an added layer goes (merged onto the front, the back face or not placed), its opacity or mirror, and its position, size and rotation. A holds the outline and stays put unless a Shape is set."),
            new Step("edit-pixels", "Edit pixels", "Opens the selected image in the image editor: paint, fill, select and move its pixels, apply effects and set its clean-up. Done keeps it all as one step you can undo."),
            new Step("export", "Make it", "Choose SVG or 3D model, then Generate SVG or Render model (or tick Auto-render); Save is on the output below."),
            new Step("history", "Undo and projects", "Undo and Redo are here (Ctrl+Z, Ctrl+Y). Save project (Ctrl+S) keeps every image and setting in one .scproj file; recent projects are in the Projects rail, and the gear brings this tour back."));

    /** Marks a node as a tour step's target. */
    static <T extends Node> T target(T node, String key) {
        node.getProperties().put(KEY, key);
        return node;
    }

    private final AppState st;
    private final Overlay overlay;
    private final FxPlatform prefs;
    private final Path dim = new Path();
    private final Rectangle ring = new Rectangle();
    private final VBox card = new VBox(10);
    private final Label title = new Label(), body = new Label(), count = new Label();
    private final Button sample = new Button("Use a sample image"), skip = new Button("Skip tour"), back = new Button("Back"), next = new Button("Next");
    private final AnimationTimer frame;
    /** One instance, so it can be removed again. */
    private final javafx.event.EventHandler<KeyEvent> keys = this::key;
    private int at = -1;
    private Node before;
    /** The cut-out as last drawn, and where a step change glides it from (#235): `glide` runs 0 to 1 over `motion-move`. */
    private double[] drawn, from;
    final javafx.beans.property.DoubleProperty glide = new javafx.beans.property.SimpleDoubleProperty(1);
    private final javafx.animation.Timeline glider = new javafx.animation.Timeline();

    Tour(AppState st, Overlay overlay, FxPlatform prefs) {
        this.st = st;
        this.overlay = overlay;
        this.prefs = prefs;
        dim.setFillRule(FillRule.EVEN_ODD);
        dim.getStyleClass().add("tour-dim");
        dim.setMouseTransparent(true);
        ring.getStyleClass().add("tour-spot");
        ring.setMouseTransparent(true);
        ring.setArcWidth(12);
        ring.setArcHeight(12);
        title.getStyleClass().add("tour-title");
        body.setWrapText(true);
        count.getStyleClass().addAll("t-value", "muted");
        skip.getStyleClass().add("ghost");
        next.getStyleClass().add("primary");
        sample.setOnAction(e -> useSample());
        skip.setOnAction(e -> end());
        back.setOnAction(e -> go(-1));
        next.setOnAction(e -> go(+1));
        HBox foot = new HBox(8, count, grow(), skip, back, next);
        foot.setAlignment(Pos.CENTER_LEFT);
        card.getChildren().addAll(title, body, sample, foot);
        card.getStyleClass().add("tour-card");
        card.setPadding(new Insets(16));
        card.setPrefWidth(320);
        card.setMaxWidth(320);
        card.setAccessibleRole(javafx.scene.AccessibleRole.DIALOG);
        frame = new AnimationTimer() {
            @Override public void handle(long now) { place(); }
        };
    }

    boolean running() { return at >= 0; }

    /** the callout's title and count, for --regress */
    String shownTitle() { return title.getText(); }
    String shownCount() { return count.getText(); }

    /** First launch only: once finished or skipped, it waits for Take the tour. */
    void startIfNew() {
        if (prefs.get(SEEN) == null) start();
    }

    void start() {
        if (running()) return;
        before = overlay.getScene() == null ? null : overlay.getScene().getFocusOwner();
        overlay.tourLayer.getChildren().setAll(dim, ring, card);
        overlay.getScene().addEventFilter(KeyEvent.KEY_PRESSED, keys);
        at = -1;
        drawn = null;
        glider.stop();
        glide.set(1);
        go(+1);
        frame.start();
    }

    private void end() {
        frame.stop();
        overlay.getScene().removeEventFilter(KeyEvent.KEY_PRESSED, keys);
        overlay.tourLayer.getChildren().clear();
        at = -1;
        prefs.put(SEEN, "1");
        if (before != null) before.requestFocus();
    }

    /** Esc skips; ← and → step back and on. Tab stays free. */
    private void key(KeyEvent e) {
        if (!running()) return;
        if (e.getCode() == KeyCode.ESCAPE) { e.consume(); end(); }
        else if (e.getCode() == KeyCode.LEFT && !(e.getTarget() instanceof javafx.scene.control.TextInputControl)) { e.consume(); go(-1); }
        else if (e.getCode() == KeyCode.RIGHT && !(e.getTarget() instanceof javafx.scene.control.TextInputControl)) { e.consume(); go(+1); }
    }

    /** The next step in `dir` whose target is on screen; past the last, the tour ends. */
    private void go(int dir) {
        int i = at + dir;
        while (i >= 0 && i < STEPS.size() && find(STEPS.get(i).target) == null) i += dir;
        if (i >= STEPS.size()) { end(); return; }
        if (i < 0) return;
        at = i;
        if (drawn != null) {
            from = drawn;
            glide.set(0);
            Motion.tween(overlay, glider, Tokens.MOTION_MOVE, new javafx.animation.KeyValue(glide, 1.0));
        }
        Step s = STEPS.get(at);
        title.setText(s.title);
        body.setText(s.body);
        boolean first = at == firstShown();
        back.setDisable(first);
        next.setText(at == lastShown() ? "Done" : "Next");
        Node target = find(s.target);
        if (target != null) scrollIntoView(target);
        card.setAccessibleText(s.title);
        next.requestFocus();
        place();
    }

    private int firstShown() {
        for (int i = 0; i < STEPS.size(); i++) if (find(STEPS.get(i).target) != null) return i;
        return 0;
    }

    private int lastShown() {
        for (int i = STEPS.size() - 1; i >= 0; i--) if (find(STEPS.get(i).target) != null) return i;
        return STEPS.size() - 1;
    }

    /** Every frame: the cut-out and the callout follow the target; a target gone moves the tour on. */
    private void place() {
        if (!running()) return;
        Node target = find(STEPS.get(at).target);
        if (target == null) { go(+1); return; }
        int shown = 0, index = 0;
        for (int i = 0; i < STEPS.size(); i++) if (find(STEPS.get(i).target) != null) { shown++; if (i <= at) index = shown; }
        count.setText(index + " of " + shown);
        next.setText(at == lastShown() ? "Done" : "Next");
        boolean wantSample = at == 0 && st.images().a() == null;
        sample.setVisible(wantSample);
        sample.setManaged(wantSample);

        Bounds b = overlay.sceneToLocal(target.localToScene(target.getBoundsInLocal()));
        double w = overlay.getWidth(), h = overlay.getHeight();
        double x = b.getMinX() - PAD, y = b.getMinY() - PAD, sw = b.getWidth() + 2 * PAD, sh = b.getHeight() + 2 * PAD;
        double[] to = {x, y, sw, sh}, r = to;
        if (glide.get() < 1 && from != null) {
            r = new double[4];
            for (int i = 0; i < 4; i++) r[i] = from[i] + (to[i] - from[i]) * glide.get();
        }
        drawn = r;
        dim.getElements().setAll(
                new javafx.scene.shape.MoveTo(0, 0), new javafx.scene.shape.LineTo(w, 0), new javafx.scene.shape.LineTo(w, h), new javafx.scene.shape.LineTo(0, h), new javafx.scene.shape.ClosePath(),
                new javafx.scene.shape.MoveTo(r[0], r[1]), new javafx.scene.shape.LineTo(r[0] + r[2], r[1]), new javafx.scene.shape.LineTo(r[0] + r[2], r[1] + r[3]), new javafx.scene.shape.LineTo(r[0], r[1] + r[3]), new javafx.scene.shape.ClosePath());
        ring.setX(r[0]);
        ring.setY(r[1]);
        ring.setWidth(r[2]);
        ring.setHeight(r[3]);
        // the callout goes straight to the new step's place; only the cut-out glides
        // Below the target, else above, else beside it; always inside the window.
        card.applyCss();
        card.autosize();
        double cw = card.getWidth(), ch = card.getHeight();
        double cx = Math.min(Math.max(GAP, x), w - cw - GAP), cy;
        if (y + sh + GAP + ch <= h - GAP) cy = y + sh + GAP;
        else if (y - GAP - ch >= GAP) cy = y - GAP - ch;
        else {
            cy = Math.min(Math.max(GAP, y), h - ch - GAP);
            cx = x + sw + GAP + cw <= w - GAP ? x + sw + GAP : Math.max(GAP, x - GAP - cw);
        }
        card.relocate(cx, cy);
    }

    /** The tagged node for `key` that is showing, or null. */
    private Node find(String key) {
        if (overlay.getScene() == null) return null;
        return find(overlay.getScene().getRoot(), key);
    }

    private Node find(Node n, String key) {
        if (!n.isVisible() || n == overlay) return null;
        if (key.equals(n.getProperties().get(KEY))) {
            Bounds b = n.localToScene(n.getBoundsInLocal());
            return b.getWidth() > 0 && b.getHeight() > 0 ? n : null;
        }
        if (n instanceof ScrollPane sp && sp.getContent() != null) return find(sp.getContent(), key);
        if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) {
            Node f = find(c, key);
            if (f != null) return f;
        }
        return null;
    }

    /** A target inside a scrolled column is scrolled to. */
    private static void scrollIntoView(Node target) {
        for (Node p = target.getParent(); p != null; p = p.getParent()) {
            if (!(p instanceof ScrollPane sp) || sp.getContent() == null) continue;
            Bounds in = sp.getContent().sceneToLocal(target.localToScene(target.getBoundsInLocal()));
            double extra = sp.getContent().getBoundsInLocal().getHeight() - sp.getViewportBounds().getHeight();
            if (extra > 0) sp.setVvalue(Math.min(1, Math.max(0, (in.getMinY() - 8) / extra)));
        }
    }

    /** The app icon in flat colors (#62): never a user's or a ChessKids image. */
    private void useSample() {
        try (InputStream in = Tour.class.getResourceAsStream("sample.png")) {
            st.importFromBytes(in.readAllBytes(), "sample.png", null);
        } catch (IOException | NullPointerException e) {
            st.setStatus(new AppState.Status("danger", "Couldn't load the sample image: " + e.getMessage()));
        }
        next.requestFocus();
    }
}
