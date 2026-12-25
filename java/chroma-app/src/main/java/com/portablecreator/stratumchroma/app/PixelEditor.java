package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Brush;
import com.portablecreator.stratumchroma.core.Brush.Rect;
import com.portablecreator.stratumchroma.core.Color;
import com.portablecreator.stratumchroma.core.Compose;
import com.portablecreator.stratumchroma.core.Compose.PixelBox;
import com.portablecreator.stratumchroma.core.Effects;
import com.portablecreator.stratumchroma.core.Effects.Effect;
import com.portablecreator.stratumchroma.core.Js;
import com.portablecreator.stratumchroma.core.Move;
import com.portablecreator.stratumchroma.core.PixelEdit;
import com.portablecreator.stratumchroma.core.PixelEdit.Mask;
import com.portablecreator.stratumchroma.core.PixelEdit.Mode;
import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Pipeline.LayerInfo;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Snap.SnapLine;
import com.portablecreator.stratumchroma.core.Types.Settings;
import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.services.AppState;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.ArcTo;
import javafx.scene.shape.ClosePath;
import javafx.scene.shape.Line;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import javafx.scene.shape.PathElement;
import javafx.scene.shape.Rectangle;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.Arrays;
import java.util.List;

import static com.portablecreator.stratumchroma.app.Shell.header;

/**
 * The image editor (#76 E6, design/components/ToolStrip, design/README.md "Editing pixels"): the canvas that
 * takes the Image column's pane and the tools panel that takes Properties' place. It paints into its own copy
 * of the image, with its own History; nothing runs until Done hands the copy to AppState.commitEdit.
 */
final class PixelEditor {
    /** A tool of the strip, in its order; `live` once its core is wired (the others show disabled). */
    enum Tool {
        PAN("Pan", "H", Icons.HAND, true), BRUSH("Paintbrush", "B", Icons.BRUSH, true), ERASER("Eraser", "E", Icons.ERASER, true),
        BUCKET("Paint bucket", "F", Icons.BUCKET, true), PICKER("Color picker", "K", Icons.PICKER, true),
        SELECT_RECT("Rectangle select", "S", Icons.SELECT_RECT, true), SELECT_ELLIPSE("Ellipse select", "S", Icons.SELECT_ELLIPSE, true),
        LASSO("Lasso select", "S", Icons.LASSO, true), WAND("Magic wand", "S", Icons.WAND, true), MOVE("Move selected pixels", "M", Icons.MOVE, true);

        final String label, key, glyph;
        final boolean live;

        Tool(String label, String key, String glyph, boolean live) { this.label = label; this.key = key; this.glyph = glyph; this.live = live; }

        boolean selects() { return this == SELECT_RECT || this == SELECT_ELLIPSE || this == LASSO || this == WAND; }
    }

    /** One History step: the rectangle it changed, as it was and as it is (Open and selection steps have none), the
     *  selection after it, the effects after it (#76 E8; null: as the step before) and the image's Clean-up after it
     *  (null: as the step before), so Ctrl+Z walks the Clean-up sliders too. */
    record Step(String name, Rect r, byte[] before, byte[] after, Mask sel, List<Effect> fx, Types.Cleanup clean) {
        Step(String name, Rect r, byte[] before, byte[] after, Mask sel, List<Effect> fx) { this(name, r, before, after, sel, fx, null); }
        Step(String name, Rect r, byte[] before, byte[] after, Mask sel) { this(name, r, before, after, sel, null, null); }
    }

    /** An effect of the Effects section (ToolStrip README "Effects"), in its dropdown's order, with its default level and top. */
    enum Fx {
        NOISE("Noise reduction", "noise", 30, 100), SHARPEN("Sharpen", "sharpen", 50, 100), CONTRAST("Local contrast", "contrast", 50, 100),
        FLATTEN("Flatten shading", "flatten", 8, 20), TRANSPARENT("Make a color transparent", "transparent", 0, 0), REPLACE("Replace a color", "replace", 0, 0);

        final String label, kind;
        final double level, max;

        Fx(String label, String kind, double level, double max) { this.label = label; this.kind = kind; this.level = level; this.max = max; }

        boolean leveled() { return max > 0; }

        static String labelOf(String kind) {
            for (Fx f : values()) if (f.kind.equals(kind)) return f.label;
            return kind;
        }
    }

    private static final List<String> METHODS = List.of("bilateral", "guided", "median", "nlmeans");
    private static final List<String> METHOD_NAMES = List.of("Bilateral", "Guided", "Median", "Non-local means");

    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");

    private final AppState st;
    private String key;
    private RawImage copy, start, original;
    private WritableImage shown;
    private final List<Step> steps = new ArrayList<>();
    private int current;
    Tool tool = Tool.BRUSH;
    /** The paint colors as hex; null is Transparent. */
    String primary, secondary;
    /** Whether primary / secondary came from a palette chip (or Palette sampling): only then do they paint that row's cluster color (`ink`). */
    private boolean primaryFromRow, secondaryFromRow;
    /** The mouse moved over the canvas since the last key other than Space: a keyboard user's Space stays with the focused control. */
    private boolean mouseOnCanvas;
    double size = 12, hardness = 100;
    boolean antialias = true, samplePalette;
    /** The bucket and wand's options (ToolStrip README "Tool options"), and the selection tools' Mode. */
    double tolerance = 20;
    boolean global;
    Mode mode = Mode.REPLACE;
    /** The selected pixels; null when nothing is. */
    private Mask selection;
    /** The selection's edges in image pixels: (y, x0, x1) along rows, (x, y0, y1) along columns. */
    private int[] hEdges = new int[0], vEdges = new int[0];
    private List<String> paints = List.of();
    /** A palette chip's printed hex to its cluster's own color, which the run matches pixels against (an overridden row prints another hex). */
    private final java.util.Map<String, String> ink = new java.util.HashMap<>();
    /** The effects the image had when the editor opened. */
    private List<Effect> startFx = List.of();
    /** the Clean-up the session opened with, which a discard goes back to (#256) */
    private Types.Cleanup startClean;
    /** The Effects section's choice and options, kept for the session (levels by Fx ordinal). */
    Fx fx = Fx.NOISE;
    final double[] fxLevels = Arrays.stream(Fx.values()).mapToDouble(f -> f.level).toArray();
    String noiseMethod = "bilateral";
    double fxTolerance = Effects.KEY_TOLERANCE;
    boolean fxBackgroundOnly;
    private final List<String> extra = new ArrayList<>();

    // the stroke under way
    private Brush brush;
    private byte[] strokeBefore;
    private Rect strokeDirty = Rect.EMPTY;
    private String strokeName;

    // the selection shape under way: its press point, its mode, the lasso's points
    private double selX = Double.NaN, selY;
    private Mode selMode;
    private final List<double[]> lasso = new ArrayList<>();
    private boolean square;

    // Move (#78): what M moves, and the float: the selection at its lift, the lifted piece (null for Move
    // selection), the image less it, the image before it, its offset, and what a drag snaps to
    boolean moveSelection;
    private Mask moveMask;
    private Move.Piece piece;
    private RawImage rest;
    private byte[] moveBefore;
    private int mdx, mdy;
    private List<int[]> moveAreas = List.of();
    private double[] guideXs = new double[0], guideYs = new double[0];
    // the drag under way: its press point and the float's offset then
    private double dragX = Double.NaN, dragY;
    private int dragDx0, dragDy0;
    private final Line guideX = guideLine(), guideY = guideLine();

    // the canvas
    private final ImageView view = new ImageView();
    // selUnder and selAnts stay empty: they carry the CSS (colors, dashes) the outline's raster is drawn with
    private final Path selUnder = selPath("under"), selAnts = selPath("ants"), dragUnder = selPath("under"), dragAnts = selPath("ants");
    private final ImageView selView = new ImageView();
    private WritableImage selImg;
    private int[] selBuf;
    private final Pane stage = new Pane(view, selView, selUnder, selAnts, dragUnder, dragAnts, guideX, guideY);
    private final Label zoomLabel = new Label();
    private final StackPane canvas;
    private double zoom = 1, tx, ty;
    private boolean fitted = true, space;
    private double panX = Double.NaN, panY;

    // the panel
    private final VBox panel = new VBox();
    private final Label title = new Label();
    private final Button revert = new Button("Revert edits"), done = new Button("Done");
    private final List<Button> toolButtons = new ArrayList<>();
    private final Button primaryChip = new Button(), secondaryChip = new Button(), swap = Shell.iconButton(Icons.SWAP, "Swap colors (X)");
    private final Label toolName = new Label();
    private final FlowPane options = new FlowPane(12, 8);
    private final FlowPane paintChips = new FlowPane(4, 4);
    private final VBox history = new VBox();
    private final ScrollPane historyScroll = new ScrollPane(history);
    private final FlowPane fxOptions = new FlowPane(12, 8);
    private final ChoiceBox<String> fxChoice = new ChoiceBox<>();
    private final Button apply = new Button("Apply");
    private final GridPane cleanup = new GridPane(Tokens.SPACE_6, Tokens.SPACE_3);

    PixelEditor(AppState st) {
        this.st = st;
        view.setSmooth(false);
        view.setPreserveRatio(false);
        view.setManaged(false);
        selView.setSmooth(false);
        selView.setManaged(false);
        selView.setMouseTransparent(true);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(stage.widthProperty());
        clip.heightProperty().bind(stage.heightProperty());
        stage.setClip(clip);
        stage.widthProperty().addListener((o, a, b) -> { if (fitted) fit(); });
        stage.heightProperty().addListener((o, a, b) -> { if (fitted) fit(); });
        stage.setFocusTraversable(true);
        stage.setOnMousePressed(this::pressed);
        stage.addEventHandler(MouseEvent.MOUSE_MOVED, e -> mouseOnCanvas = true);
        stage.setOnMouseDragged(this::dragged);
        stage.setOnMouseReleased(this::released);
        stage.setOnScroll(e -> {
            // Ctrl + wheel zooms about the pointer; the wheel alone pans (as the face does).
            if (e.isShortcutDown()) zoomAt(e.getX(), e.getY(), Math.pow(1.0015, e.getDeltaY()));
            else { tx += e.getDeltaX(); ty += e.getDeltaY(); fitted = false; place(); }
            e.consume();
        });
        zoomLabel.getStyleClass().addAll("overlay", "t-value", "muted");
        StackPane.setAlignment(zoomLabel, Pos.BOTTOM_RIGHT);
        StackPane.setMargin(zoomLabel, new Insets(Tokens.SPACE_2));
        zoomLabel.setMouseTransparent(true);
        canvas = Shell.checker(stage, zoomLabel);
        canvas.getStyleClass().add("edit-canvas");
        VBox.setVgrow(canvas, Priority.ALWAYS);
        VBox.setMargin(canvas, new Insets(Tokens.SPACE_3));
        buildPanel();
    }

    Node canvas() { return canvas; }
    /** The pane the strokes' mouse handlers are on (for tests). */
    Node surface() { return stage; }
    Node panel() { return panel; }
    String key() { return key; }
    RawImage copy() { return copy; }
    List<Step> steps() { return steps; }
    int current() { return current; }
    Mask selection() { return selection; }
    /** The outline's raster, null with nothing selected (for tests). */
    javafx.scene.image.Image outlineImage() { return selView.getImage(); }

    // ---- open and close ----

    /** Opens on `key`: `from` is the image as it is now (its edit, or as loaded), `original` as loaded. */
    void open(String key, RawImage from, RawImage original, String letter) {
        this.key = key;
        this.start = from;
        this.original = original;
        copy = new RawImage(from.width(), from.height(), from.data().clone());
        steps.clear();
        startFx = st.effectsOf(key);
        steps.add(new Step("Open", Rect.EMPTY, null, null, null, startFx, Types.cleanupOf(st.settings(), key)));
        current = 0;
        // An old project's settings as an edit (#76 E8): unpainted, it is a step of its own, so Ctrl+Z goes back to the image as loaded.
        if (fromProject(from)) {
            steps.set(0, new Step("Open", Rect.EMPTY, null, null, null, List.of(), Types.cleanupOf(st.settings(), key)));
            steps.add(new Step(Effects.FROM_PROJECT, new Rect(0, 0, from.width(), from.height()), original.data().clone(), from.data().clone(), null, startFx));
            current = 1;
        }
        startClean = Types.cleanupOf(st.settings(), key);
        selection = null;
        selX = Double.NaN;
        dropMove();
        extra.clear();
        var r = st.result();
        // A Shape's own base row is never matched against: Transparent is how to paint it.
        var rows = r == null ? List.<Types.PaletteEntry>of() : r.palette.stream().filter(p -> !Boolean.TRUE.equals(p.base())).toList();
        paints = rows.stream().map(p -> p.hex().toUpperCase()).distinct().toList();
        ink.clear();
        for (var p : rows) if (p.center() != null) ink.putIfAbsent(p.hex().toUpperCase(), p.center().toUpperCase());
        primary = paints.isEmpty() ? "#000000" : paints.getFirst();
        secondary = null;
        primaryFromRow = !paints.isEmpty();
        secondaryFromRow = false;
        tool = Tool.BRUSH;
        shown = new WritableImage(copy.width(), copy.height());
        redraw(new Rect(0, 0, copy.width(), copy.height()));
        view.setImage(shown);
        fitted = true;
        fit();
        title.setText(("Edit pixels · Image " + letter).toUpperCase());
        buildCleanup();
        refreshPanel();
    }

    /** The edit is only an old project's settings on the image as loaded (its effects replayed, cached since it opened). */
    private boolean fromProject(RawImage from) {
        if (startFx.isEmpty() || !startFx.stream().allMatch(e -> Effects.FROM_PROJECT.equals(e.label()))) return false;
        if (from.width() != original.width() || from.height() != original.height()) return false;
        // shortcut: replays on the ui thread unless applyCached still holds it (about 1 s for Non-local means at 2 MP); a
        // reopened edit's partly clear pixels may round apart and fold the step into Open (no data lost). Clear pixels
        // match whatever their color, since the decoder drops it.
        byte[] want = Effects.applyCached(original, startFx).data(), got = from.data();
        for (int i = 0; i < want.length; i += 4) {
            if (want[i + 3] == 0 && got[i + 3] == 0) continue;
            if (want[i] != got[i] || want[i + 1] != got[i + 1] || want[i + 2] != got[i + 2] || want[i + 3] != got[i + 3]) return false;
        }
        return true;
    }

    /** The window lost focus: a Space released elsewhere never reaches the filter. */
    void blur() {
        if (!space) return;
        space = false;
        cursor();
    }

    void close() {
        key = null;
        copy = start = original = null;
        shown = null;
        view.setImage(null);
        steps.clear();
        brush = null;
        space = false;
        selection = null;
        selX = Double.NaN;
        dropMove();
        drawSelection();
    }

    /** Done: the copy and its effects, or the image's earlier state when nothing changed, so an unchanged session adds no step. */
    void done() {
        if (key == null || applying != null) return;
        cancelStroke();
        commitMove();
        List<Effect> fx = effects();
        if (fx.equals(startFx) && Arrays.equals(copy.data(), start.data())) st.commitEdit(key, st.editedOf(key));
        else if (fx.isEmpty() && Arrays.equals(copy.data(), original.data())) st.commitEdit(key, null, List.of());
        else st.commitEdit(key, copy, fx);
    }

    /** Anything done since it opened (#256): pixels, effects or Clean-up; a float counts by where it lies now. */
    boolean changed() {
        return key != null && (!effects().equals(startFx) || !Arrays.equals(copy.data(), start.data())
                || !Types.cleanupOf(st.settings(), key).equals(startClean));
    }

    /** Discard (#256): closed with the image and effects it opened with, and its Clean-up put back; no step. */
    void discard() {
        if (key == null || applying != null) return;
        cancelStroke();
        cancelMove();
        setCleanupTo(startClean);
        st.cancelEdit();
    }

    boolean hasEdit() { return copy != null && (!Arrays.equals(copy.data(), original.data()) || !effects().isEmpty()); }

    /** The effects applied as of the current History step, in order. */
    List<Effect> effects() {
        for (int i = current; i >= 0; i--) if (steps.get(i).fx() != null) return steps.get(i).fx();
        return List.of();
    }

    /** The Effects section's effect with its options; null while the color it needs is Transparent. */
    Effect effectNow() {
        double lv = fxLevels[fx.ordinal()];
        return switch (fx) {
            case NOISE -> Effect.noise(lv, noiseMethod);
            case SHARPEN -> Effect.sharpen(lv);
            case CONTRAST -> Effect.contrast(lv);
            case FLATTEN -> Effect.flatten(lv);
            case TRANSPARENT -> primary == null ? null : Effect.transparent(inkOf(false), fxTolerance, fxBackgroundOnly);
            case REPLACE -> primary == null || secondary == null ? null : Effect.replace(inkOf(true), inkOf(false), fxTolerance);
        };
    }

    /** an Apply being computed on the helper (#250); null when none. The canvas, History, Revert and Done wait for it. */
    private CompletableFuture<Void> applying;

    boolean applying() { return applying != null; }

    /** what a save or a discard question waits for before it flushes the editor: the Apply under way, if any */
    CompletableFuture<Void> pending() { return applying != null ? applying : CompletableFuture.completedFuture(null); }

    /**
     * Apply: the effect on the whole copy (never the selection: the palette replays it on the original, which has none),
     * one History step by its name that records it among the effects. Computed on the helper from a copy of the pixels
     * (#250: Non-local means takes about a second on a 2 MP image); completes once it landed or was dropped.
     */
    CompletableFuture<Void> applyEffect(Effect e) {
        if (key == null || e == null || applying != null) return CompletableFuture.completedFuture(null);
        cancelStroke();
        commitMove();
        RawImage target = copy, in = new RawImage(copy.width(), copy.height(), copy.data().clone());
        CompletableFuture<Void> done = new CompletableFuture<>();
        applying = done;
        refreshPanel();
        CompletableFuture.supplyAsync(() -> Effects.apply(in, List.of(e)), st.helper()).whenCompleteAsync((out, err) -> {
            try {
                applying = null;
                // Closed or opened on another image meanwhile: the result belongs to no copy.
                if (copy != target) return;
                if (err != null) {
                    st.setStatus(new AppState.Status("danger", "Couldn't apply " + Fx.labelOf(e.kind()) + ".", null));
                    return;
                }
                byte[] before = in.data(), after = out == in ? before : out.data();
                // A change that leaves the pixels as they were adds no step, nor an effect that would renumber the palette.
                if (!Arrays.equals(before, after)) {
                    System.arraycopy(after, 0, copy.data(), 0, after.length);
                    List<Effect> next = new ArrayList<>(effects());
                    next.add(e);
                    Rect all = new Rect(0, 0, copy.width(), copy.height());
                    push(new Step(Fx.labelOf(e.kind()), all, before, after, selection, List.copyOf(next)));
                    redraw(all);
                }
            } finally {
                // Every way out, a failure and a dropped result too: Apply, Done and Revert come back.
                refreshPanel();
                done.complete(null);
            }
        }, javafx.application.Platform::runLater);
        return done;
    }

    /** In place only: an opened edit of another size than its original has nothing to copy back over (#76). */
    private boolean canRevert() { return hasEdit() && copy.width() == original.width() && copy.height() == original.height(); }

    /** Revert edits: back to the image as loaded, as a History step. */
    void revert() {
        if (applying != null) return;
        commitMove();
        if (!canRevert()) return;
        cancelStroke();
        Rect all = new Rect(0, 0, copy.width(), copy.height());
        byte[] before = copy.data().clone();
        System.arraycopy(original.data(), 0, copy.data(), 0, before.length);
        push(new Step("Revert edits", all, before, original.data().clone(), selection, List.of()));
        redraw(all);
    }

    // ---- strokes and History ----

    /** Starts a Paintbrush or Eraser stroke at image pixel (x, y); `alt` paints the secondary color. */
    void strokeBegin(double x, double y, boolean alt) {
        String c = tool == Tool.ERASER ? null : inkOf(alt);
        RGB rgb = c == null ? null : Color.parseHex(c);
        brush = new Brush(size, hardness, antialias, rgb == null, rgb == null ? 0 : rgb.r(), rgb == null ? 0 : rgb.g(), rgb == null ? 0 : rgb.b(), 255);
        strokeName = tool.label;
        // shortcut: a whole-image snapshot per stroke and an uncapped History (26 MB a press at 2560 px); snapshot per dirty rect and cap it if memory shows up
        strokeBefore = copy.data().clone();
        strokeDirty = clip(brush.begin(copy, x, y));
        redraw(strokeDirty);
    }

    void strokeTo(double x, double y) {
        if (brush == null) return;
        Rect r = clip(brush.to(copy, x, y));
        strokeDirty = strokeDirty.union(r);
        redraw(r);
    }

    /** Ends the stroke: one History step, unless it changed nothing. */
    void strokeEnd() {
        if (brush == null) return;
        brush = null;
        Rect r = strokeDirty;
        byte[] before = r.isEmpty() ? null : patch(strokeBefore, r), after = r.isEmpty() ? null : patch(copy.data(), r);
        strokeBefore = null;
        // a stroke wholly outside the selection changed nothing
        if (r.isEmpty() || Arrays.equals(before, after)) return;
        push(new Step(strokeName, r, before, after, selection));
    }

    /** Esc: a stroke under way is undone as if it never started. */
    private void cancelStroke() {
        if (brush == null) return;
        brush = null;
        Rect r = strokeDirty;
        if (!r.isEmpty()) { unpatch(patch(strokeBefore, r), r); redraw(r); }
        strokeBefore = null;
    }

    private void push(Step s) {
        while (steps.size() > current + 1) steps.removeLast();
        steps.add(s);
        current = steps.size() - 1;
        refreshPanel();
    }

    /** Goes to History step `i`, undoing or redoing the steps between. */
    void goTo(int i) {
        if (applying != null) return;
        cancelStroke();
        commitMove();
        if (i < 0 || i >= steps.size() || i == current) return;
        Rect dirty = Rect.EMPTY;
        while (current > i) { Step s = steps.get(current--); unpatch(s.before(), s.r()); dirty = dirty.union(s.r()); }
        while (current < i) { Step s = steps.get(++current); unpatch(s.after(), s.r()); dirty = dirty.union(s.r()); }
        redraw(dirty);
        selection = steps.get(current).sel();
        drawSelection();
        restoreCleanup();
        refreshPanel();
    }

    /** The Clean-up as of the current step: the last step at or before it that set one. */
    private Types.Cleanup cleanupNow() {
        for (int i = current; i >= 0; i--) if (steps.get(i).clean() != null) return steps.get(i).clean();
        return Types.cleanupOf(st.settings(), key);
    }

    /** After an undo or redo, the image's Clean-up settings and sliders follow the step. */
    private void restoreCleanup() {
        if (setCleanupTo(cleanupNow())) buildCleanup();
    }

    /** The image's Clean-up settings set to `want`; false when they already were. */
    private boolean setCleanupTo(Types.Cleanup want) {
        if (want.equals(Types.cleanupOf(st.settings(), key))) return false;
        java.util.Map<String, Object> p = new java.util.LinkedHashMap<>();
        p.put("smoothing", want.smoothing());
        p.put("straighten", want.straighten());
        p.put("detail", want.detail());
        p.put("lineWidth", want.lineWidth());
        st.patchCleanup(key, p);
        return true;
    }

    /** A Clean-up slider moved: set it, as a History step; one drag (changes under UNDO_BURST_MS apart) is one step. */
    private void setCleanup(String label, String field, double v) {
        commitMove();
        st.patchCleanup(key, field, v);
        Types.Cleanup after = Types.cleanupOf(st.settings(), key);
        if (after.equals(cleanupNow())) return;
        long now = System.nanoTime();
        Step top = steps.get(current);
        if (top.name().equals(label) && top.clean() != null && current == steps.size() - 1 && now - lastCleanup < AppState.UNDO_BURST_MS * 1_000_000L)
            steps.set(current, new Step(label, Rect.EMPTY, null, null, selection, null, after));
        else push(new Step(label, Rect.EMPTY, null, null, selection, null, after));
        lastCleanup = now;
        refreshPanel();
    }
    private long lastCleanup;

    // a float is committed first, so undo takes back the move itself
    void undo() { commitMove(); goTo(current - 1); }
    void redo() { commitMove(); goTo(current + 1); }

    private byte[] patch(byte[] src, Rect r) {
        int w = copy.width(), row = r.width() * 4;
        byte[] out = new byte[row * r.height()];
        for (int y = 0; y < r.height(); y++) System.arraycopy(src, ((r.y() + y) * w + r.x()) * 4, out, y * row, row);
        return out;
    }

    private void unpatch(byte[] p, Rect r) {
        int w = copy.width(), row = r.width() * 4;
        for (int y = 0; y < r.height(); y++) System.arraycopy(p, y * row, copy.data(), ((r.y() + y) * w + r.x()) * 4, row);
    }

    /** The canvas follows the copy in `r` only. */
    private void redraw(Rect r) {
        if (r.isEmpty() || shown == null) return;
        int w = copy.width();
        byte[] d = copy.data();
        int[] argb = new int[r.width() * r.height()];
        for (int y = 0; y < r.height(); y++)
            for (int x = 0; x < r.width(); x++) {
                int i = ((r.y() + y) * w + r.x() + x) * 4;
                argb[y * r.width() + x] = (d[i + 3] & 0xff) << 24 | (d[i] & 0xff) << 16 | (d[i + 1] & 0xff) << 8 | (d[i + 2] & 0xff);
            }
        shown.getPixelWriter().setPixels(r.x(), r.y(), r.width(), r.height(), PixelFormat.getIntArgbInstance(), argb, 0, r.width());
    }

    /** The Color picker at image pixel (x, y): a clear pixel is Transparent; Palette snaps to the nearest paint. */
    void pickAt(int x, int y, boolean alt) {
        if (x < 0 || y < 0 || x >= copy.width() || y >= copy.height()) return;
        int i = (y * copy.width() + x) * 4;
        byte[] d = copy.data();
        String hex = (d[i + 3] & 0xff) < 128 ? null : Color.toHex(d[i] & 0xff, d[i + 1] & 0xff, d[i + 2] & 0xff).toUpperCase();
        if (hex != null && samplePalette && !paints.isEmpty()) hex = Color.snapHex(hex, paints, Double.MAX_VALUE / 4).toUpperCase();
        boolean chip = hex != null && samplePalette && !paints.isEmpty();
        if (alt) { secondary = hex; secondaryFromRow = chip; } else { primary = hex; primaryFromRow = chip; }
        refreshPanel();
    }

    // ---- selections and fills (#77) ----

    /** While there is a selection, a brush dab's pixels outside it go back to how the stroke found them. */
    private Rect clip(Rect r) {
        if (selection == null || r.isEmpty()) return r;
        int w = copy.width();
        byte[] d = copy.data();
        for (int y = r.y(); y < r.y() + r.height(); y++)
            for (int x = r.x(); x < r.x() + r.width(); x++)
                if (!selection.on()[y * w + x]) System.arraycopy(strokeBefore, (y * w + x) * 4, d, (y * w + x) * 4, 4);
        return r;
    }

    /** The selection becomes `next` (empty is none) as a History step `name`; no step when it is unchanged. */
    private void setSelection(String name, Mask next) {
        commitMove();
        if (next != null && next.count() == 0) next = null;
        if (selection == null ? next == null : next != null && Arrays.equals(selection.on(), next.on())) return;
        selection = next;
        push(new Step(next == null ? "Deselect" : name, Rect.EMPTY, null, null, next));
        drawSelection();
    }

    private void combineSelection(String name, Mask shape, Mode m) { setSelection(name, PixelEdit.combine(selection, shape, m)); }

    /** Rectangle or Ellipse select (the active tool decides) between two image points; `square` gives a square or a circle. */
    void selectBox(double x0, double y0, double x1, double y1, Mode m, boolean square) {
        if (square) {
            double side = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
            x1 = x0 + Math.copySign(side, x1 - x0);
            y1 = y0 + Math.copySign(side, y1 - y0);
        }
        int ax = (int) Math.round(x0), ay = (int) Math.round(y0), bx = (int) Math.round(x1), by = (int) Math.round(y1);
        int w = copy.width(), h = copy.height();
        boolean ellipse = tool == Tool.SELECT_ELLIPSE;
        String name = ellipse ? Tool.SELECT_ELLIPSE.label : Tool.SELECT_RECT.label;
        combineSelection(name, ellipse ? PixelEdit.ellipse(w, h, ax, ay, bx, by) : PixelEdit.rect(w, h, ax, ay, bx, by), m);
    }

    void selectLasso(double[] xs, double[] ys, Mode m) {
        combineSelection(Tool.LASSO.label, PixelEdit.polygon(copy.width(), copy.height(), xs, ys), m);
    }

    void wandAt(int x, int y, Mode m) {
        if (x < 0 || y < 0 || x >= copy.width() || y >= copy.height()) return;
        combineSelection(Tool.WAND.label, PixelEdit.wand(copy, x, y, tolerance, !global), m);
    }

    /** The Paint bucket at (x, y): its match, within the selection if there is one, in the primary color (`alt`: the secondary). */
    void bucketAt(int x, int y, boolean alt) {
        if (x < 0 || y < 0 || x >= copy.width() || y >= copy.height()) return;
        Mask m = PixelEdit.wand(copy, x, y, tolerance, !global);
        if (selection != null) m = PixelEdit.combine(selection, m, Mode.INTERSECT);
        fillMask(Tool.BUCKET.label, m, inkOf(alt));
    }

    /** Delete (hex null) or Backspace on the selection. */
    /** What painting the primary (`alt`: the secondary) writes: a palette chip's row cluster color, so the pixels match that row; any other color as it is. */
    private String inkOf(boolean alt) {
        String hex = alt ? secondary : primary;
        return hex == null || !(alt ? secondaryFromRow : primaryFromRow) ? hex : ink.getOrDefault(hex.toUpperCase(), hex);
    }

    void fillSelection(String hex) {
        commitMove();
        if (selection != null) fillMask(hex == null ? "Erase selection" : "Fill selection", selection, hex);
    }

    /** Fills mask m with hex (null: Transparent) as one History step; none when no pixel changes. */
    private void fillMask(String name, Mask m, String hex) {
        int[] b = m.bounds();
        if (b == null) return;
        cancelStroke();
        RGB c = hex == null ? null : Color.parseHex(hex);
        RawImage out = c == null ? PixelEdit.erase(copy, m) : PixelEdit.fill(copy, m, c.r(), c.g(), c.b(), 255);
        Rect r = new Rect(b[0], b[1], b[2] - b[0], b[3] - b[1]);
        byte[] before = patch(copy.data(), r), after = patch(out.data(), r);
        if (Arrays.equals(before, after)) return;
        unpatch(after, r);
        push(new Step(name, r, before, after, selection));
        redraw(r);
    }

    void selectAll() { setSelection("Select all", PixelEdit.all(copy.width(), copy.height())); }
    void deselect() { setSelection("Deselect", null); }
    void invertSelection() {
        setSelection("Invert selection", selection == null ? PixelEdit.all(copy.width(), copy.height()) : selection.invert());
    }

    private static Path selPath(String kind) {
        Path p = new Path();
        p.getStyleClass().addAll("edit-selection", kind);
        p.setManaged(false);
        p.setMouseTransparent(true);
        return p;
    }

    /** The selection's outline along its pixel edges, in image pixels, cached until it changes; drawn by place(). */
    private void drawSelection() {
        int[] hs = new int[0], vs = new int[0];
        int hn = 0, vn = 0;
        if (selection != null) {
            // one run of edge per segment, scanned over the whole image (two w x h passes per change, not per frame)
            int w = selection.width(), h = selection.height();
            for (int y = 0; y <= h; y++)
                for (int x = 0; x < w; ) {
                    if (selection.get(x, y - 1) == selection.get(x, y)) { x++; continue; }
                    int x0 = x;
                    while (x < w && selection.get(x, y - 1) != selection.get(x, y)) x++;
                    if (hn + 3 > hs.length) hs = Arrays.copyOf(hs, Math.max(48, hs.length * 2));
                    hs[hn++] = y; hs[hn++] = x0; hs[hn++] = x;
                }
            for (int x = 0; x <= w; x++)
                for (int y = 0; y < h; ) {
                    if (selection.get(x - 1, y) == selection.get(x, y)) { y++; continue; }
                    int y0 = y;
                    while (y < h && selection.get(x - 1, y) != selection.get(x, y)) y++;
                    if (vn + 3 > vs.length) vs = Arrays.copyOf(vs, Math.max(48, vs.length * 2));
                    vs[vn++] = x; vs[vn++] = y0; vs[vn++] = y;
                }
        }
        hEdges = Arrays.copyOf(hs, hn);
        vEdges = Arrays.copyOf(vs, vn);
        place();
    }

    /** Image pixel edges to screen: on the half pixel, so a 1px line is crisp. */
    private double sx(double x) { return Math.round(tx + x * zoom) + 0.5; }
    private double sy(double y) { return Math.round(ty + y * zoom) + 0.5; }

    private static int argb(javafx.scene.paint.Paint p) {
        if (!(p instanceof javafx.scene.paint.Color c)) return 0xff000000;
        return (int) Math.round(c.getOpacity() * 255) << 24 | (int) Math.round(c.getRed() * 255) << 16
                | (int) Math.round(c.getGreen() * 255) << 8 | (int) Math.round(c.getBlue() * 255);
    }

    /**
     * Draws the outline into a raster the stage's size in device pixels: a JPG's global wand pick has tens of
     * thousands of edge runs, which as Path elements took 300 ms a frame to pan; written as pixels they cost the
     * runs on screen. The dashes run along each line (`selAnts`'s dash array) over `selUnder`'s solid color.
     */
    private void placeSelection() {
        double sw = stage.getWidth(), sh = stage.getHeight();
        if (hEdges.length == 0 && vEdges.length == 0 || sw <= 0 || sh <= 0) { selView.setImage(null); return; }
        var win = stage.getScene() == null ? null : stage.getScene().getWindow();
        double k = win == null ? 1 : win.getRenderScaleX();
        int W = (int) Math.ceil(sw * k), H = (int) Math.ceil(sh * k), t = Math.max(1, (int) Math.round(k));
        if (selBuf == null || selBuf.length != W * H || selImg == null || (int) selImg.getWidth() != W) {
            selBuf = new int[W * H];
            selImg = new WritableImage(W, H);
        } else Arrays.fill(selBuf, 0);
        selUnder.applyCss();
        selAnts.applyCss();
        int under = argb(selUnder.getStroke()), ants = argb(selAnts.getStroke());
        var dash = selAnts.getStrokeDashArray();
        int on = dash.isEmpty() ? 1 : Math.max(1, (int) Math.round(dash.get(0) * k));
        int period = dash.size() < 2 ? on : on + Math.max(0, (int) Math.round(dash.get(1) * k));
        // a float's outline is its lift's, moved with it
        int ox = moveMask == null ? 0 : mdx, oy = moveMask == null ? 0 : mdy;
        for (int i = 0; i < hEdges.length; i += 3) {
            int py = (int) Math.round((ty + (hEdges[i] + oy) * zoom) * k);
            if (py < 0 || py > H) continue;
            py = Math.min(py, H - t);
            int a = Math.max(0, (int) Math.round((tx + (hEdges[i + 1] + ox) * zoom) * k)), b = Math.min(W, (int) Math.round((tx + (hEdges[i + 2] + ox) * zoom) * k) + t);
            for (int r = py; r < py + t; r++)
                for (int px = a; px < b; px++) selBuf[r * W + px] = px % period < on ? ants : under;
        }
        for (int i = 0; i < vEdges.length; i += 3) {
            int px = (int) Math.round((tx + (vEdges[i] + ox) * zoom) * k);
            if (px < 0 || px > W) continue;
            px = Math.min(px, W - t);
            int a = Math.max(0, (int) Math.round((ty + (vEdges[i + 1] + oy) * zoom) * k)), b = Math.min(H, (int) Math.round((ty + (vEdges[i + 2] + oy) * zoom) * k) + t);
            for (int r = a; r < b; r++)
                for (int c = px; c < px + t; c++) selBuf[r * W + c] = r % period < on ? ants : under;
        }
        selImg.getPixelWriter().setPixels(0, 0, W, H, PixelFormat.getIntArgbInstance(), selBuf, 0, W);
        selView.setImage(selImg);
        selView.setFitWidth(sw);
        selView.setFitHeight(sh);
        selView.relocate(0, 0);
    }

    /** The shape under way, to image point (x, y). */
    private void drawDrag(double x, double y) {
        List<PathElement> els = new ArrayList<>();
        if (!Double.isNaN(selX)) {
            if (tool == Tool.LASSO) {
                for (int i = 0; i < lasso.size(); i++) {
                    double[] p = lasso.get(i);
                    els.add(i == 0 ? new MoveTo(sx(p[0]), sy(p[1])) : new LineTo(sx(p[0]), sy(p[1])));
                }
                if (!els.isEmpty()) els.add(new ClosePath());
            } else {
                if (square) {
                    double side = Math.max(Math.abs(x - selX), Math.abs(y - selY));
                    x = selX + Math.copySign(side, x - selX);
                    y = selY + Math.copySign(side, y - selY);
                }
                double ax = sx(Math.round(selX)), ay = sy(Math.round(selY)), bx = sx(Math.round(x)), by = sy(Math.round(y));
                if (tool == Tool.SELECT_ELLIPSE) {
                    double rx = Math.abs(bx - ax) / 2, ry = Math.abs(by - ay) / 2, cy = (ay + by) / 2;
                    els.add(new MoveTo(Math.min(ax, bx), cy));
                    els.add(new ArcTo(rx, ry, 0, Math.max(ax, bx), cy, false, true));
                    els.add(new ArcTo(rx, ry, 0, Math.min(ax, bx), cy, false, true));
                } else {
                    els.add(new MoveTo(ax, ay));
                    els.add(new LineTo(bx, ay));
                    els.add(new LineTo(bx, by));
                    els.add(new LineTo(ax, by));
                    els.add(new ClosePath());
                }
            }
        }
        dragUnder.getElements().setAll(els);
        dragAnts.getElements().setAll(els);
    }

    private void cancelSelect() {
        selX = Double.NaN;
        lasso.clear();
        drawDrag(0, 0);
    }

    // ---- Move (#78) ----

    String toolLabel() { return tool == Tool.MOVE && moveSelection ? "Move selection" : tool.label; }

    /** Move selected pixels (false) or Move selection (true); a float is committed first. */
    void setMoveSelection(boolean outline) {
        if (outline == moveSelection) return;
        commitMove();
        moveSelection = outline;
        toolName.setText(toolLabel());
    }

    /** Whether something floats: a move pressed or nudged and not yet committed. */
    boolean floating() { return moveMask != null; }

    /** The float's offset from where it was lifted (for tests). */
    int[] moveOffset() { return new int[] {mdx, mdy}; }

    /** The guide lines the last drag frame snapped to, in image px, NaN for none (for tests). */
    double[] snapped() { return new double[] {guideX.isVisible() ? (double) guideX.getUserData() : Double.NaN, guideY.isVisible() ? (double) guideY.getUserData() : Double.NaN}; }

    /** Lifts the selection into a float (its pixels too unless moving the outline), and what its drags snap to. */
    private boolean lift() {
        if (moveMask != null) return true;
        if (selection == null) return false;
        cancelStroke();
        moveMask = selection;
        mdx = mdy = 0;
        if (!moveSelection) {
            moveBefore = copy.data().clone();
            Move.Lifted l = Move.lift(copy, selection);
            piece = l.piece();
            rest = l.rest();
        }
        moveAreas = Move.areas(rest != null ? rest : copy, MOVE_AREA_MIN_PX);
        RawImage a = st.editedOf("a") != null ? st.editedOf("a") : st.images().a() == null ? null : st.images().a().raw();
        double[][] g = rulerGuides(key, st.result(), st.settings(), st.rulers(), start, a);
        guideXs = g[0];
        guideYs = g[1];
        return true;
    }

    /** Areas of fewer pixels are no snap target: JPG specks would each add lines. */
    static final int MOVE_AREA_MIN_PX = 4;

    /** The float's bounds at offset (dx, dy), clipped to the image. */
    private Rect floatRect(int dx, int dy) {
        int[] b = moveMask.bounds();
        int x0 = Math.max(0, b[0] + dx), y0 = Math.max(0, b[1] + dy), x1 = Math.min(copy.width(), b[2] + dx), y1 = Math.min(copy.height(), b[3] + dy);
        return x1 <= x0 || y1 <= y0 ? Rect.EMPTY : new Rect(x0, y0, x1 - x0, y1 - y0);
    }

    /** The float to offset (dx, dy) from its lift: its old place shows the image less it, its new one the piece over that. */
    private void moveTo(int dx, int dy) {
        if (dx == mdx && dy == mdy) return;
        if (piece != null) {
            Rect old = floatRect(mdx, mdy);
            if (!old.isEmpty()) unpatch(patch(rest.data(), old), old);
            Move.draw(copy, piece, dx, dy);
            redraw(old.union(floatRect(dx, dy)));
        }
        mdx = dx;
        mdy = dy;
        placeSelection();
    }

    /** A press with Move: inside the selection (or the float) it starts a drag; outside it commits the float. */
    void moveBegin(double x, double y) {
        int px = (int) Math.floor(x), py = (int) Math.floor(y);
        boolean inside = moveMask != null ? moveMask.get(px - mdx, py - mdy) : selection != null && selection.get(px, py);
        if (!inside) { commitMove(); return; }
        if (!lift()) return;
        dragX = x;
        dragY = y;
        dragDx0 = mdx;
        dragDy0 = mdy;
    }

    /** A drag frame to image point (x, y): snapped within 6 screen px unless Alt is held. */
    void moveDrag(double x, double y, boolean alt) {
        if (Double.isNaN(dragX)) return;
        int dx = dragDx0 + (int) Math.round(x - dragX), dy = dragDy0 + (int) Math.round(y - dragY);
        Move.Snapped sn = null;
        if (!alt) {
            int[] b = moveMask.bounds();
            sn = Move.snap(b[0] + dx, b[1] + dy, b[2] - b[0], b[3] - b[1], copy.width(), copy.height(), moveAreas, guideXs, guideYs, Placement.SNAP_PX / zoom);
            dx += sn.dx();
            dy += sn.dy();
        }
        showGuide(guideX, sn == null ? null : sn.guideX());
        showGuide(guideY, sn == null ? null : sn.guideY());
        moveTo(dx, dy);
    }

    void moveEnd() {
        dragX = Double.NaN;
        showGuide(guideX, null);
        showGuide(guideY, null);
    }

    /** Arrow keys: the float (lifted first) moves by (dx, dy), with no snapping. */
    void nudge(int dx, int dy) {
        if (lift()) moveTo(mdx + dx, mdy + dy);
    }

    /** Enter, another tool or a press outside: the float lands as one History step; none when it is back where it started. */
    void commitMove() {
        if (moveMask == null) return;
        moveEnd();
        Mask from = moveMask, moved = Move.translate(from, mdx, mdy);
        Rect r = mdx == 0 && mdy == 0 ? Rect.EMPTY : floatRect(0, 0).union(floatRect(mdx, mdy));
        byte[] before = piece == null || r.isEmpty() ? null : patch(moveBefore, r), after = before == null ? null : patch(copy.data(), r);
        boolean outline = piece == null;
        dropMove();
        if (r.isEmpty()) { drawSelection(); return; }
        if (outline) { setSelection("Move selection", moved); return; }
        // no pixel changed (a clear area): the step is the selection's alone, so History and the outline agree
        if (Arrays.equals(before, after)) { setSelection(Tool.MOVE.label, moved); return; }
        selection = moved.count() == 0 ? null : moved;
        push(new Step(Tool.MOVE.label, r, before, after, selection));
        drawSelection();
    }

    /** Esc: the float goes back where it was lifted, pixels and outline. */
    void cancelMove() {
        if (moveMask == null) return;
        moveEnd();
        if (piece != null) {
            Rect r = floatRect(0, 0).union(floatRect(mdx, mdy));
            if (!r.isEmpty()) { unpatch(patch(moveBefore, r), r); redraw(r); }
        }
        selection = moveMask;
        dropMove();
        drawSelection();
    }

    private void dropMove() {
        moveMask = null;
        piece = null;
        rest = null;
        moveBefore = null;
        mdx = mdy = 0;
        moveAreas = List.of();
        dragX = Double.NaN;
    }

    private static Line guideLine() {
        Line l = new Line();
        l.getStyleClass().add("gizmo-guide");
        l.setManaged(false);
        l.setMouseTransparent(true);
        l.setVisible(false);
        return l;
    }

    private void showGuide(Line l, SnapLine at) {
        l.setVisible(at != null);
        if (at != null) l.setUserData(at.at());
        placeGuides();
    }

    /** The snapped lines across the canvas, on the image's pixel edge. */
    private void placeGuides() {
        double w = stage.getWidth(), h = stage.getHeight();
        if (guideX.isVisible()) { double x = sx((double) guideX.getUserData()); guideX.setStartX(x); guideX.setEndX(x); guideX.setStartY(0); guideX.setEndY(h); }
        if (guideY.isVisible()) { double y = sy((double) guideY.getUserData()); guideY.setStartY(y); guideY.setEndY(y); guideY.setStartX(0); guideY.setEndX(w); }
    }

    /**
     * The ruler guides (settings.guides, mm from the face's centre as the face shows them) as lines in `img`'s own
     * pixels, while the Rulers preference is on: through A's printed part stretched to the face, or a placed image's box
     * (mirror included); a layer the pipeline cut to a box (a reverse to its own printed part, one on A's canvas to A's)
     * maps into that box. `a` is A as the pipeline saw it. None while the image is not placed or is rotated.
     * shortcut: a rotated image gets none (its guides would not be axis lines).
     */
    static double[][] rulerGuides(String key, ImageResult r, Settings s, boolean rulers, RawImage img, RawImage a) {
        double[][] none = {new double[0], new double[0]};
        if (!rulers || r == null || r.bounds == null || r.faceA == null || s.guides() == null) return none;
        double W = r.bounds.x(), H = r.bounds.y();
        double ax = -W / 2, aw = W, ay = -H / 2, ah = H;
        boolean hflip = false, vflip = false;
        PixelBox c = new PixelBox(0, 0, img.width(), img.height());
        Placement p = Placement.of(key, r, s, false);
        if (p != null) {
            Placement.Display d = p.display();
            if (Math.abs(d.sin) > 1e-9 || d.cos < 0) return none;
            double cell = W / p.gw();
            ax = (d.cx - d.w / 2) * cell - W / 2; aw = d.w * cell;
            ay = (d.cy - d.h / 2) * cell - H / 2; ah = d.h * cell;
            hflip = d.hflip;
            vflip = d.vflip;
            // a layer on A's very canvas is cut to A's printed part (Pipeline's cutTo), only without a Shape
            if (!key.equals("a") && r.aCrop() != null && a != null && img.width() == a.width() && img.height() == a.height()) c = r.aCrop();
        } else if (key.equals("a") && r.aCrop() != null) c = r.aCrop(); // without a Shape A's printed part fills the face
        else {
            // a locked reverse (no placement box) fills the back face, cut to its own printed part and mirrored
            var e = key.equals("a") ? null : Types.layerOf(s, key);
            LayerInfo info = e == null || r.layers == null ? null : r.layers.get(e.id());
            PixelBox own = info == null || !info.reverse() || r.aCrop() == null ? null : Compose.alphaBox(img);
            if (own == null) return none;
            c = own;
            hflip = info.mirror().equals("horizontal");
            vflip = info.mirror().equals("vertical");
        }
        final double fax = ax, faw = aw, fay = ay, fah = ah;
        final boolean fh = hflip, fv = vflip;
        final PixelBox fc = c;
        return new double[][] {
                s.guides().xs().stream().mapToDouble(g -> { double f = (g - fax) / faw; return fc.x0() + (fh ? 1 - f : f) * (fc.x1() - fc.x0()); }).toArray(),
                s.guides().ys().stream().mapToDouble(g -> { double f = (g - fay) / fah; return fc.y0() + (fv ? 1 - f : f) * (fc.y1() - fc.y0()); }).toArray()};
    }

    // ---- the canvas ----

    private void fit() {
        double w = stage.getWidth(), h = stage.getHeight();
        if (copy == null || w <= 0 || h <= 0) return;
        zoom = Math.min(w / copy.width(), h / copy.height());
        tx = (w - copy.width() * zoom) / 2;
        ty = (h - copy.height() * zoom) / 2;
        place();
    }

    void zoomAt(double px, double py, double k) {
        double z = Math.max(0.05, Math.min(64, zoom * k));
        tx = px - (px - tx) * z / zoom;
        ty = py - (py - ty) * z / zoom;
        zoom = z;
        fitted = false;
        place();
    }

    private void place() {
        if (copy == null) return;
        view.setFitWidth(copy.width() * zoom);
        view.setFitHeight(copy.height() * zoom);
        view.relocate(tx, ty);
        zoomLabel.setText(Math.round(zoom * 100) + "%");
        placeSelection();
        placeGuides();
    }

    private boolean panning() { return space || tool == Tool.PAN; }

    private void pressed(MouseEvent e) {
        stage.requestFocus();
        // a second button during a stroke or a pan starts nothing: its pixels would belong to no History step
        if (copy == null || brush != null || !Double.isNaN(panX) || !Double.isNaN(selX) || !Double.isNaN(dragX)) return;
        if (panning() || e.getButton() == MouseButton.MIDDLE) { panX = e.getX(); panY = e.getY(); stage.setCursor(Cursor.CLOSED_HAND); return; }
        // While an Apply is computed, only panning: anything else would change pixels its result is about to replace.
        if (applying != null) return;
        double x = (e.getX() - tx) / zoom, y = (e.getY() - ty) / zoom;
        boolean alt = e.getButton() == MouseButton.SECONDARY;
        if (tool == Tool.BRUSH || tool == Tool.ERASER) strokeBegin(x, y, alt);
        else if (tool == Tool.PICKER) pickAt((int) Math.floor(x), (int) Math.floor(y), alt);
        else if (tool == Tool.BUCKET) bucketAt((int) Math.floor(x), (int) Math.floor(y), alt);
        else if (tool == Tool.MOVE && e.getButton() == MouseButton.PRIMARY) moveBegin(x, y);
        else if (tool.selects() && e.getButton() == MouseButton.PRIMARY) {
            // a modifier held at the press wins over the options' Mode: Ctrl adds, Alt subtracts, both intersect
            Mode m = e.isShortcutDown() && e.isAltDown() ? Mode.INTERSECT : e.isShortcutDown() ? Mode.ADD : e.isAltDown() ? Mode.SUBTRACT : mode;
            if (tool == Tool.WAND) { wandAt((int) Math.floor(x), (int) Math.floor(y), m); return; }
            selX = x; selY = y; selMode = m;
            square = e.isShiftDown();
            lasso.clear();
            lasso.add(new double[] {x, y});
            drawDrag(x, y);
        }
    }

    private void dragged(MouseEvent e) {
        if (!Double.isNaN(panX)) {
            tx += e.getX() - panX; ty += e.getY() - panY;
            panX = e.getX(); panY = e.getY();
            fitted = false;
            place();
        } else if (!Double.isNaN(selX)) {
            double x = (e.getX() - tx) / zoom, y = (e.getY() - ty) / zoom;
            square = e.isShiftDown();
            if (tool == Tool.LASSO) lasso.add(new double[] {x, y});
            drawDrag(x, y);
        } else if (!Double.isNaN(dragX)) moveDrag((e.getX() - tx) / zoom, (e.getY() - ty) / zoom, e.isAltDown());
        else strokeTo((e.getX() - tx) / zoom, (e.getY() - ty) / zoom);
    }

    private void released(MouseEvent e) {
        panX = Double.NaN;
        strokeEnd();
        if (e.getButton() == MouseButton.PRIMARY) moveEnd();
        // only the button that started the drag ends it
        if (!Double.isNaN(selX) && e.getButton() == MouseButton.PRIMARY) {
            double x = (e.getX() - tx) / zoom, y = (e.getY() - ty) / zoom;
            if (tool == Tool.LASSO) {
                lasso.add(new double[] {x, y});
                double[] xs = lasso.stream().mapToDouble(p -> p[0]).toArray(), ys = lasso.stream().mapToDouble(p -> p[1]).toArray();
                Mode m = selMode;
                cancelSelect();
                // a lasso of under three points is a click: under Replace it deselects
                if (xs.length < 3 && m == Mode.REPLACE) deselect(); else selectLasso(xs, ys, m);
            } else {
                double x0 = selX, y0 = selY;
                Mode m = selMode;
                cancelSelect();
                selectBox(x0, y0, x, y, m, e.isShiftDown());
            }
        }
        cursor();
    }

    private void cursor() {
        stage.setCursor(panning() ? Cursor.OPEN_HAND : tool == Tool.PAN ? Cursor.DEFAULT : tool == Tool.MOVE ? Cursor.MOVE : Cursor.CROSSHAIR);
    }

    // ---- keys ----

    /** The editor's keys (ToolStrip README "Keyboard"), from the scene's filters; true when it took the key. */
    boolean key(KeyEvent e) {
        if (key == null) return false;
        // An Apply under way: the editor's keys wait, so none edits pixels its result is about to replace.
        if (applying != null && e.getCode() != KeyCode.SPACE) { e.consume(); return true; }
        if (e.getEventType() == KeyEvent.KEY_PRESSED && e.getCode() != KeyCode.SPACE) mouseOnCanvas = false;
        if (e.getEventType() == KeyEvent.KEY_RELEASED) {
            if (e.getCode() == KeyCode.SPACE && space) { space = false; cursor(); e.consume(); return true; }
            return false;
        }
        if (e.isShortcutDown()) {
            KeyCode c = e.getCode();
            if (c == KeyCode.Z && e.isShiftDown() || c == KeyCode.Y) redo();
            else if (c == KeyCode.Z) undo();
            else if (c == KeyCode.DIGIT0 || c == KeyCode.NUMPAD0) { fitted = true; fit(); }
            else if (c == KeyCode.A) selectAll();
            else if (c == KeyCode.D) deselect();
            else if (c == KeyCode.I) invertSelection();
            else return false;
            e.consume();
            return true;
        }
        if (e.isAltDown() || e.isMetaDown()) return false;
        switch (e.getCode()) {
            case ESCAPE -> { cancelStroke(); cancelSelect(); cancelMove(); panX = Double.NaN; }
            case ENTER -> { if (moveMask == null) return false; commitMove(); }
            case LEFT, RIGHT, UP, DOWN -> {
                // the strip and the paint chips keep their arrows; with Move and a selection they nudge it
                if (tool != Tool.MOVE || selection == null || !Double.isNaN(dragX) || e.getTarget() instanceof ButtonBase || e.getTarget() instanceof ChoiceBox) return false;
                int n = e.isShiftDown() ? 10 : 1;
                nudge(e.getCode() == KeyCode.LEFT ? -n : e.getCode() == KeyCode.RIGHT ? n : 0, e.getCode() == KeyCode.UP ? -n : e.getCode() == KeyCode.DOWN ? n : 0);
            }
            // a focused button or dropdown keeps Space for itself, unless the mouse was last moved over the canvas: then Space pans
            case SPACE -> { if ((e.getTarget() instanceof ButtonBase || e.getTarget() instanceof ChoiceBox) && !(mouseOnCanvas && stage.isHover())) return false; space = true; cursor(); }
            case H -> select(Tool.PAN);
            case B -> select(Tool.BRUSH);
            case E -> select(Tool.ERASER);
            case K -> select(Tool.PICKER);
            case F -> select(Tool.BUCKET);
            // S again cycles the four selection tools in the strip's order
            case S -> select(tool == Tool.SELECT_RECT ? Tool.SELECT_ELLIPSE : tool == Tool.SELECT_ELLIPSE ? Tool.LASSO : tool == Tool.LASSO ? Tool.WAND : Tool.SELECT_RECT);
            // M again switches Move selected pixels and Move selection
            case M -> { if (tool == Tool.MOVE) { setMoveSelection(!moveSelection); refreshPanel(); } else select(Tool.MOVE); }
            case DELETE -> fillSelection(null);
            case BACK_SPACE -> fillSelection(inkOf(false));
            case X -> swap();
            default -> { return false; }
        }
        e.consume();
        return true;
    }

    void select(Tool t) {
        if (!t.live || t == tool) return;
        cancelStroke();
        commitMove();
        cancelSelect();
        tool = t;
        cursor();
        refreshPanel();
    }

    void swap() {
        String p = primary;
        primary = secondary;
        secondary = p;
        boolean c = primaryFromRow;
        primaryFromRow = secondaryFromRow;
        secondaryFromRow = c;
        refreshPanel();
    }

    // ---- the panel ----

    private void buildPanel() {
        title.getStyleClass().addAll("t-column-header", "muted");
        revert.getStyleClass().add("ghost");
        revert.setOnAction(e -> revert());
        done.setOnAction(e -> done());
        HBox head = new HBox(8, title, Shell.grow(), revert, done);
        head.getStyleClass().add("column-header");
        head.setAlignment(Pos.CENTER_LEFT);
        head.setPadding(new Insets(0, Tokens.SPACE_3, 0, Tokens.SPACE_3));
        head.setMinHeight(Tokens.ROW_H);
        head.setPrefHeight(Tokens.ROW_H);

        // Tools: the strip, then the active tool's name and options.
        HBox strip = new HBox();
        strip.getStyleClass().add("tool-strip");
        strip.setAccessibleText("Tools");
        for (Tool t : Tool.values()) {
            Button b = Shell.iconButton(t.glyph, t.label + " (" + t.key + ")");
            b.getStyleClass().setAll("button", "tool-button");
            b.setAccessibleText(t.label);
            b.setDisable(!t.live);
            b.setOnAction(e -> select(t));
            toolButtons.add(b);
            if (t.live) strip.getChildren().add(b);
            else {
                // a disabled node gets no hover, so its tooltip sits on a wrapper the button lets the mouse through to
                b.setMouseTransparent(true);
                StackPane w = new StackPane(b);
                Tooltip.install(w, b.getTooltip());
                strip.getChildren().add(w);
            }
            if (t == Tool.PICKER || t == Tool.MOVE) strip.getChildren().add(rule());
        }
        for (Button c : List.of(primaryChip, secondaryChip)) {
            c.getStyleClass().add("tool-color");
            c.setManaged(false);
            c.resize(18, 18);
            // a click on a chip moves focus to that color among the Paint colors
            c.setOnAction(e -> focusPaint(c == primaryChip ? primary : secondary));
        }
        primaryChip.relocate(0, 0);
        secondaryChip.relocate(10, 10);
        Pane colors = new Pane(secondaryChip, primaryChip);
        colors.getStyleClass().add("tool-colors");
        swap.getStyleClass().setAll("button", "tool-button");
        swap.setAccessibleText("Swap colors");
        swap.setOnAction(e -> swap());
        strip.getChildren().addAll(colors, swap);
        List<Button> roving = new ArrayList<>(toolButtons);
        roving.addAll(List.of(primaryChip, secondaryChip, swap));
        roving(roving);
        options.setMinHeight(Tokens.CONTROL_H);
        options.setAlignment(Pos.CENTER_LEFT);
        options.setRowValignment(javafx.geometry.VPos.CENTER);
        VBox tools = section("Tools", strip, toolName, options);
        tools.setMinWidth(Region.USE_PREF_SIZE);
        toolName.getStyleClass().addAll("t-label", "muted");

        VBox paintSec = section("Paint colors", paintChips);
        paintSec.getStyleClass().add("ruled");
        paintSec.setMinWidth(126 + 24);
        HBox.setHgrow(paintSec, Priority.ALWAYS);

        historyScroll.getStyleClass().add("column-scroll");
        historyScroll.setFitToWidth(true);
        historyScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        historyScroll.setMaxHeight(4 * Tokens.CONTROL_H);
        historyScroll.setPrefViewportHeight(4 * Tokens.CONTROL_H);
        historyScroll.setFocusTraversable(false);
        VBox histSec = section("History", historyScroll);
        histSec.getStyleClass().add("ruled");
        histSec.setPrefWidth(Tokens.COL_IMAGE);
        histSec.setMinWidth(96 + 24);

        HBox body = new HBox(tools, paintSec, histSec);
        body.getStyleClass().add("tool-panel-body");

        // The second row (#76 E8): Effects under Tools, at its width, then Clean-up.
        for (Fx f : Fx.values()) fxChoice.getItems().add(f.label);
        fxChoice.getSelectionModel().select(fx.ordinal());
        fxChoice.setAccessibleText("Effect");
        fxChoice.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> {
            if (b.intValue() >= 0 && b.intValue() != fx.ordinal()) { fx = Fx.values()[b.intValue()]; refreshPanel(); }
        });
        apply.setOnAction(e -> applyEffect(effectNow()));
        HBox fxRow = new HBox(8, fxChoice, apply);
        fxRow.setAlignment(Pos.CENTER_LEFT);
        fxOptions.setMinHeight(Tokens.CONTROL_H);
        fxOptions.setAlignment(Pos.CENTER_LEFT);
        fxOptions.setRowValignment(javafx.geometry.VPos.CENTER);
        VBox fxSec = section("Effects", fxRow, fxOptions, meta("Applies to the whole image. On Done the colors are chosen again, so removed and recolored colors reset."));
        fxSec.minWidthProperty().bind(tools.widthProperty());
        fxSec.prefWidthProperty().bind(tools.widthProperty());
        fxSec.maxWidthProperty().bind(tools.widthProperty());
        ColumnConstraints half = new ColumnConstraints();
        half.setPercentWidth(50);
        cleanup.getColumnConstraints().addAll(half, half);
        VBox cleanSec = section("Clean-up", cleanup, meta("They work on the colors, not the pixels, so they show after Done."));
        cleanSec.getStyleClass().add("ruled");
        HBox.setHgrow(cleanSec, Priority.ALWAYS);
        HBox body2 = new HBox(fxSec, cleanSec);
        body2.getStyleClass().addAll("tool-panel-body", "ruled");

        panel.getStyleClass().add("tool-panel");
        panel.setAccessibleText("Edit pixels");
        panel.getChildren().addAll(head, body, body2);
    }

    private static Label meta(String text) {
        Label l = new Label(text);
        l.getStyleClass().addAll("t-caption", "muted");
        l.setWrapText(true);
        return l;
    }

    /** The image's Clean-up sliders (ToolStrip README "Clean-up"): its settings, set through patchCleanup; nothing runs until Done. */
    private void buildCleanup() {
        cleanup.getChildren().clear();
        record S(String label, String field, double max, double step, String unit, String help) {}
        List<S> sliders = List.of(
                new S("Edge smoothing", "smoothing", 100, 1, "%", "Lets stray pixels along an edge follow their neighbours, so a soft or JPG edge comes out clean. Higher also straightens a wide soft fade."),
                new S("Straighten outlines", "straighten", 100, 1, "", "Straightens each color's outline, so the one-pixel bumps of a JPG edge go. Holes and the image's outline stay."),
                new S("Detail", "detail", 100, 1, "%", "Low merges small specks into their neighbours; high keeps small islands. In mm² on the model: 2 mm² at 0, 0.5 mm² at 50, none at 100."),
                new S("Minimum line width", "lineWidth", 1.2, 0.05, " mm", "Thickens lines thinner than this so they print, and folds small bits that are not lines into the color around them."));
        Types.Cleanup c = Types.cleanupOf(st.settings(), key);
        for (int i = 0; i < sliders.size(); i++) {
            S s = sliders.get(i);
            double v = switch (s.field) { case "smoothing" -> c.smoothing(); case "straighten" -> c.straighten(); case "detail" -> c.detail(); default -> c.lineWidth(); };
            // Every one but Detail is off at 0.
            Controls.SliderRow row = new Controls.SliderRow(st, s.label, 0, s.max, s.step, v,
                    x -> x == 0 && !s.field.equals("detail") ? "off" : Js.str(x) + s.unit, x -> setCleanup(s.label, s.field, x));
            row.setId("cleanup-" + s.field);
            Controls.help(row, s.label, s::help);
            cleanup.add(row, i % 2, i / 2);
        }
    }

    private static VBox section(String name, Node... content) {
        Label l = new Label(name);
        l.getStyleClass().addAll("t-label", "muted");
        VBox v = new VBox(8, l);
        v.getChildren().addAll(content);
        v.getStyleClass().add("tool-panel-section");
        return v;
    }

    private static Region rule() {
        Region r = new Region();
        r.getStyleClass().add("tool-strip-rule");
        HBox.setMargin(r, new Insets(0, Tokens.SPACE_1, 0, Tokens.SPACE_1));
        return r;
    }

    /** One Tab stop for a row of buttons (roving tabindex): Left / Right move along it, Home / End jump. */
    private static void roving(List<Button> items) {
        for (Button b : items) {
            b.focusedProperty().addListener((o, was, now) -> { if (now) for (Button x : items) x.setFocusTraversable(x == b); });
            b.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
                int i = items.indexOf(b), n = items.size();
                int from, step;
                switch (e.getCode()) {
                    case LEFT -> { from = i - 1; step = -1; }
                    case RIGHT -> { from = i + 1; step = 1; }
                    case HOME -> { from = 0; step = 1; }
                    case END -> { from = n - 1; step = -1; }
                    default -> { return; }
                }
                for (int j = from; j >= 0 && j < n; j += step) if (!items.get(j).isDisabled()) { items.get(j).requestFocus(); break; }
                e.consume();
            });
        }
    }

    private void refreshPanel() {
        if (key == null) return;
        revert.setDisable(!canRevert() || applying != null);
        done.setDisable(applying != null);
        for (int i = 0; i < toolButtons.size(); i++) {
            Button b = toolButtons.get(i);
            Tool t = Tool.values()[i];
            b.pseudoClassStateChanged(SELECTED, t == tool);
            b.setAccessibleRoleDescription(t == tool ? "selected" : null);
        }
        if (toolButtons.stream().noneMatch(Node::isFocused)) for (int i = 0; i < toolButtons.size(); i++) toolButtons.get(i).setFocusTraversable(Tool.values()[i] == tool);
        colorChip(primaryChip, primary, "Primary color ");
        colorChip(secondaryChip, secondary, "Secondary color ");
        toolName.setText(toolLabel());
        options();
        effectOptions();
        paints();
        historyRows();
        cursor();
    }

    private static void colorChip(Button b, String hex, String label) {
        b.getStyleClass().remove("chip-transparent");
        b.setStyle(hex == null ? null : "-fx-background-color: " + hex + ";");
        if (hex == null) b.getStyleClass().add("chip-transparent");
        String name = hex == null ? "Transparent" : hex;
        b.setAccessibleText(label + name);
        b.setTooltip(Controls.tip(label + name));
    }

    private void options() {
        options.getChildren().clear();
        if (tool == Tool.BRUSH || tool == Tool.ERASER) {
            options.getChildren().addAll(
                    field("Size", size, "px", v -> size = Math.max(1, Math.min(500, v))),
                    field("Hardness", hardness, "%", v -> hardness = Math.max(0, Math.min(100, v))));
            CheckBox aa = new CheckBox("Antialiasing");
            aa.setSelected(antialias);
            aa.selectedProperty().addListener((o, a, b) -> antialias = b);
            options.getChildren().add(aa);
            if (tool == Tool.ERASER) {
                Label tip = new Label("Erasing at the image's edge changes its printed outline.");
                tip.getStyleClass().addAll("t-caption", "muted");
                options.getChildren().add(tip);
            }
        } else if (tool == Tool.PICKER) {
            Label l = new Label("Sample");
            l.getStyleClass().add("muted");
            HBox seg = Shell.segmented(true, "Image", "Palette");
            ToggleButton image = (ToggleButton) seg.getChildren().get(0), palette = (ToggleButton) seg.getChildren().get(1);
            palette.setSelected(samplePalette);
            image.setSelected(!samplePalette);
            palette.selectedProperty().addListener((o, a, b) -> samplePalette = b);
            image.selectedProperty().addListener((o, a, b) -> { if (!b && !palette.isSelected()) image.setSelected(true); });
            palette.selectedProperty().addListener((o, a, b) -> { if (!b && !image.isSelected()) palette.setSelected(true); });
            HBox h = new HBox(8, l, seg);
            h.setAlignment(Pos.CENTER_LEFT);
            options.getChildren().add(h);
        }
        if (tool == Tool.MOVE)
            options.getChildren().add(choice("Move", List.of("Selected pixels", "Selection"), moveSelection ? 1 : 0, i -> setMoveSelection(i == 1)).getChildren().get(1));
        if (tool.selects())
            options.getChildren().add(choice("Mode", List.of("Replace", "Add", "Subtract", "Intersect"), mode.ordinal(), i -> mode = Mode.values()[i]));
        if (tool == Tool.BUCKET || tool == Tool.WAND) {
            options.getChildren().add(field("Tolerance", tolerance, "%", v -> tolerance = Math.max(0, Math.min(100, v))));
            // no label before it ("Contiguous" says what it is), so the wand's three options fit one row
            options.getChildren().add(choice("Flood mode", List.of("Contiguous", "Global"), global ? 1 : 0, i -> global = i == 1).getChildren().get(1));
        }
    }

    /** The chosen effect's options (ToolStrip README "Effects"), and Apply off while its color is Transparent. */
    private void effectOptions() {
        fxOptions.getChildren().clear();
        if (fxChoice.getSelectionModel().getSelectedIndex() != fx.ordinal()) fxChoice.getSelectionModel().select(fx.ordinal());
        if (fx == Fx.NOISE)
            fxOptions.getChildren().add(choice("Method", METHOD_NAMES, METHODS.indexOf(noiseMethod), i -> noiseMethod = METHODS.get(i)).getChildren().get(1));
        if (fx.leveled()) {
            Fx f = fx;
            fxOptions.getChildren().add(field("Level", fxLevels[f.ordinal()], f == Fx.FLATTEN ? "ΔE" : "", v -> fxLevels[f.ordinal()] = Math.max(1, Math.min(f.max, v))));
        }
        if (fx == Fx.TRANSPARENT) fxOptions.getChildren().add(colorOpt("Color", primary, "Primary color "));
        if (fx == Fx.REPLACE) {
            fxOptions.getChildren().add(colorOpt("Replace", secondary, "Secondary color "));
            fxOptions.getChildren().add(colorOpt("with", primary, "Primary color "));
        }
        if (fx == Fx.TRANSPARENT || fx == Fx.REPLACE)
            fxOptions.getChildren().add(field("Tolerance", fxTolerance, "%", v -> fxTolerance = Math.max(0, Math.min(100, v))));
        if (fx == Fx.TRANSPARENT) {
            CheckBox bg = new CheckBox("Background only");
            bg.setSelected(fxBackgroundOnly);
            bg.setTooltip(Controls.tip("Clear only where the color reaches the image's border, so the same color inside the art stays."));
            bg.selectedProperty().addListener((o, a, b) -> fxBackgroundOnly = b);
            fxOptions.getChildren().add(bg);
        }
        boolean ready = effectNow() != null;
        apply.setText(applying != null ? "Applying…" : "Apply");
        apply.setDisable(!ready || applying != null);
        apply.setTooltip(ready ? null : Controls.tip(fx == Fx.REPLACE && primary != null ? "Pick a secondary color first" : "Pick a primary color first"));
    }

    /** A read-only chip of one of the two colors, its name before it. */
    private static Node colorOpt(String name, String hex, String label) {
        Label l = new Label(name);
        l.getStyleClass().add("muted");
        Label chip = new Label();
        chip.getStyleClass().add("tool-color");
        if (hex == null) chip.getStyleClass().add("chip-transparent");
        else chip.setStyle("-fx-background-color: " + hex + ";");
        chip.setAccessibleText(label + (hex == null ? "Transparent" : hex));
        chip.setTooltip(Controls.tip(label + (hex == null ? "Transparent" : hex)));
        HBox h = new HBox(8, l, chip);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private static HBox choice(String name, List<String> items, int at, java.util.function.IntConsumer set) {
        Label l = new Label(name);
        l.getStyleClass().add("muted");
        ChoiceBox<String> c = new ChoiceBox<>();
        c.getItems().setAll(items);
        c.getSelectionModel().select(at);
        c.setAccessibleText(name);
        c.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> { if (b.intValue() >= 0) set.accept(b.intValue()); });
        HBox h = new HBox(8, l, c);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private static Node field(String name, double v, String unit, java.util.function.DoubleUnaryOperator set) {
        Label l = new Label(name);
        l.getStyleClass().add("muted");
        Controls.NumberField[] f = new Controls.NumberField[1];
        f[0] = new Controls.NumberField(v, n -> f[0].set(set.applyAsDouble(n)));
        f[0].setPrefColumnCount(3);
        f[0].setAccessibleText(name);
        Label u = new Label(unit);
        u.getStyleClass().add("muted");
        HBox h = new HBox(8, l, f[0], u);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private void paints() {
        paintChips.getChildren().clear();
        List<String> all = new ArrayList<>(paints);
        all.add(null);
        for (String x : extra) if (!all.contains(x)) all.add(x);
        List<Button> chips = new ArrayList<>();
        for (String hex : all) {
            Button b = new Button();
            b.getStyleClass().add("paint-chip");
            colorChip(b, hex, "Paint ");
            b.setUserData(hex == null ? "" : hex);
            b.pseudoClassStateChanged(SELECTED, java.util.Objects.equals(hex, primary));
            b.setOnAction(e -> { primary = hex; primaryFromRow = true; refreshPanel(); focusPaint(hex); });
            b.setOnMouseClicked(e -> { if (e.getButton() == MouseButton.SECONDARY) { secondary = hex; secondaryFromRow = true; refreshPanel(); } });
            chips.add(b);
        }
        ColorPicker picker = new ColorPicker();
        picker.setOpacity(0);
        picker.setMouseTransparent(true);
        picker.setFocusTraversable(false);
        picker.setManaged(false);
        picker.resize(22, 22);
        picker.setOnAction(e -> {
            javafx.scene.paint.Color c = picker.getValue();
            String hex = Color.toHex((int) Math.round(c.getRed() * 255), (int) Math.round(c.getGreen() * 255), (int) Math.round(c.getBlue() * 255)).toUpperCase();
            extra.add(hex);
            primary = hex;
            primaryFromRow = false;
            refreshPanel();
        });
        Button add = new Button(null, Icons.of(Icons.NEW));
        add.getStyleClass().add("paint-chip");
        add.setAccessibleText("Add a color");
        add.setTooltip(Controls.tip("Add a color"));
        add.setOnAction(e -> picker.show());
        chips.add(add);
        StackPane addBox = new StackPane(picker, add);
        paintChips.getChildren().addAll(chips.subList(0, chips.size() - 1));
        paintChips.getChildren().add(addBox);
        roving(chips);
        int at = all.indexOf(primary);
        for (int i = 0; i < chips.size(); i++) chips.get(i).setFocusTraversable(i == Math.max(0, at));
    }

    private void focusPaint(String hex) {
        String id = hex == null ? "" : hex;
        for (Node n : paintChips.getChildren()) if (id.equals(n.getUserData())) { n.requestFocus(); return; }
    }

    private void historyRows() {
        history.getChildren().clear();
        for (int i = 0; i < steps.size(); i++) {
            Label l = new Label(steps.get(i).name());
            l.getStyleClass().addAll("history-step", "t-label");
            if (i == current) l.getStyleClass().add("current");
            if (i > current) l.getStyleClass().add("undone");
            l.setMaxWidth(Double.MAX_VALUE);
            int at = i;
            l.setOnMouseClicked(e -> goTo(at));
            history.getChildren().add(l);
        }
        int cur = current;
        javafx.application.Platform.runLater(() -> historyScroll.setVvalue(steps.size() <= 1 ? 0 : (double) cur / (steps.size() - 1)));
    }
}
