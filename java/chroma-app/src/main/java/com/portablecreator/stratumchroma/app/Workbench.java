package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.AppState.ImageSlot;
import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * The four parts over the app state (#150): Projects rail | Layers + Model settings | Image + Properties |
 * Model preview. AppState owns runs, undo, saving and exports; each part reads it on every change.
 */
final class Workbench {
    final AppState st;
    private final FxPlatform platform;
    /** Each loaded image as the panes show it, at most PANE_PX: dropped with its image (#180). */
    private final Map<Object, Image> thumbs = new java.util.WeakHashMap<>();
    static final int PANE_PX = 512;
    private final ProjectRail rail;
    private final LayerPanel layers;
    private final ModelSettings modelSettings;
    private final ImageColumn image;
    private final Properties properties;
    private final ModelPreview preview;
    final PixelEditor editor;
    private VBox layersCol, imageCol;
    private HBox cols;
    /** The pictures of the old layout wiped away over the new one (#226); input passes through. */
    final javafx.scene.layout.Pane wipes = new javafx.scene.layout.Pane();
    private javafx.animation.Timeline wipe;
    /** Whether layout changes animate: the OS's reduced motion turns them off; tests may too. */
    java.util.function.BooleanSupplier motion = () -> !javafx.application.Platform.getPreferences().isReducedMotion();

    Workbench(AppState st, FxPlatform platform) {
        this.st = st;
        this.platform = platform;
        rail = new ProjectRail(st);
        layers = new LayerPanel(st, this::thumb, this::addImages, this::switchEdit);
        modelSettings = new ModelSettings(st);
        image = new ImageColumn(st, this::thumb);
        properties = new Properties(st);
        editor = new PixelEditor(st);
        st.setEditFlush(editor::done);
        st.setEditPending(editor::pending);
        preview = new ModelPreview(st, key -> {
            ImageSlot s = AppState.slotOf(st.images(), st.settings(), key);
            return s == null ? null : thumb(s);
        }, this::addImages);
        st.addListener(this::refresh);
    }

    /** A loaded image as JavaFX shows it, once per image. */
    private Image thumb(ImageSlot slot) { return thumbs.computeIfAbsent(slot.raw(), k -> Pix.scaled(slot.raw(), PANE_PX)); }

    Node columns() {
        layersCol = new VBox(layers, modelSettings);
        VBox.setVgrow(modelSettings, Priority.ALWAYS);
        layersCol.getStyleClass().addAll("column", "border-right");
        fixed(layersCol, Tokens.COL_LAYERS);
        imageCol = new VBox(image, properties);
        VBox.setVgrow(properties, Priority.ALWAYS);
        imageCol.getStyleClass().addAll("column", "border-right");
        fixed(imageCol, Tokens.COL_IMAGE);
        wipes.setManaged(false);
        wipes.setMouseTransparent(true);
        cols = new HBox(rail, layersCol, imageCol, preview, wipes);
        HBox.setHgrow(preview, Priority.ALWAYS);
        VBox.setVgrow(cols, Priority.ALWAYS);
        refresh();
        return cols;
    }

    private void refresh() {
        editing();
        rail.refresh();
        layers.refresh();
        modelSettings.refresh();
        image.refresh();
        properties.refresh();
        preview.refresh();
    }

    /**
     * The editor's layout (design/README.md "Editing pixels"): Model preview and Model settings hide, the Image
     * column takes their width, its pane becomes the canvas and the tools panel takes Properties' place.
     */
    private void editing() {
        String key = st.editingKey();
        if (imageCol == null || java.util.Objects.equals(key, editor.key())) return;
        boolean on = key != null;
        // From one image straight to another (#256): the editor stays, only its image changes.
        if (on && editor.key() != null) { editor.close(); swapLayout(key, true); return; }
        Runnable swap = () -> swapLayout(key, on);
        if (wipe != null) { wipe.stop(); wipe = null; } // a switch mid-wipe ends it, animated or not
        wipes.getChildren().clear();
        if (motion.getAsBoolean()) animate(on, swap); else swap.run();
    }

    /**
     * Another layer chosen while the editor is open (#256): with nothing changed it switches at once, else it asks
     * whether to keep this session's edits (Done) or discard them, then edits that layer; Cancel stays. An Apply
     * still computing lands first.
     */
    void switchEdit(String key) {
        String from = st.editingKey();
        if (from == null || key.equals(from) || editor.applying()) {
            if (editor.applying()) editor.pending().thenRun(() -> switchEdit(key));
            return;
        }
        if (!editor.changed()) { st.switchEdit(key, editor::discard); return; }
        String a = AppState.letterOf(st.settings(), from), b = AppState.letterOf(st.settings(), key);
        st.ask(new AppState.Question("Keep your edits to " + a + " before editing " + b + "?",
                        "Discard edits takes image " + a + " back to how it was when you opened it.",
                        List.of(new AppState.Action("cancel", "Cancel"), new AppState.Action("discard", "Discard edits"),
                                new AppState.Action("keep", "Keep edits"))))
                .thenAccept(id -> {
                    // the editor may have closed or moved on while the question was open
                    if (id.equals("cancel") || !from.equals(st.editingKey())) return;
                    st.switchEdit(key, id.equals("keep") ? editor::done : editor::discard);
                });
    }

    private void swapLayout(String key, boolean on) {
        if (on) {
            ImageSlot slot = AppState.slotOf(st.images(), st.settings(), key);
            RawImage now = st.editedOf(key);
            editor.open(key, now != null ? now : slot.raw(), slot.raw(), AppState.letterOf(st.settings(), key));
            imageCol.getChildren().setAll(image, editor.canvas(), editor.panel());
            // the width the hidden Model preview leaves, not what the canvas would like
            imageCol.setMinWidth(0);
            imageCol.setPrefWidth(0);
            imageCol.setMaxWidth(Double.MAX_VALUE);
        } else {
            editor.close();
            imageCol.getChildren().setAll(image, properties);
            fixed(imageCol, Tokens.COL_IMAGE);
        }
        image.setEditing(on);
        HBox.setHgrow(imageCol, on ? Priority.ALWAYS : null);
        for (Node n : List.<Node>of(modelSettings, preview)) { n.setVisible(!on); n.setManaged(!on); }
    }

    /**
     * Opening or closing the editor (#226, design/README.md "Editing pixels"): the new layout goes in at once, so
     * input, the canvas and Done's run never wait, and a picture of the old one is wiped off over it in
     * motion-layout. Opening, Model preview's edge runs to the right and Model settings and Properties close up;
     * closing, the editor's edge runs back left and the panels open downward. A clip moves, nothing is laid out.
     */
    private void animate(boolean on, Runnable swap) {
        javafx.scene.Scene scene = cols.getScene();
        if (scene == null || scene.getWindow() == null || cols.getWidth() <= 0) { swap.run(); return; }
        double sx = scene.getWindow().getRenderScaleX(), sy = scene.getWindow().getRenderScaleY();
        javafx.scene.SnapshotParameters p = new javafx.scene.SnapshotParameters();
        p.setTransform(javafx.scene.transform.Transform.scale(sx, sy));
        // the root sits at the scene's origin, so its picture's pixels are scene coordinates times the scale
        p.setViewport(new javafx.geometry.Rectangle2D(0, 0, scene.getWidth() * sx, scene.getHeight() * sy));
        Image shot = scene.getRoot().snapshot(p, null);
        List<Region> panes = List.of(preview, modelSettings, properties);
        // each pane's place in the layout that has it: the old one opening, the new one closing
        List<javafx.geometry.Bounds> at = on ? inScene(panes) : null;
        swap.run();
        if (!on) { cols.applyCss(); cols.layout(); at = inScene(panes); }
        List<javafx.animation.KeyValue> end = new java.util.ArrayList<>();
        for (int i = 0; i < panes.size(); i++) {
            // opening: the preview shrinks to its right edge, the others to their top; closing: to the left, the bottom
            String edge = i == 0 ? (on ? "right" : "left") : (on ? "top" : "bottom");
            end.addAll(wipeOf(shot, at.get(i), sx, sy, edge));
        }
        wipe = new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.millis(Tokens.MOTION_LAYOUT),
                e -> { wipes.getChildren().clear(); wipe = null; }, end.toArray(javafx.animation.KeyValue[]::new)));
        wipe.play();
    }

    private static List<javafx.geometry.Bounds> inScene(List<Region> panes) {
        return panes.stream().map(n -> n.localToScene(n.getLayoutBounds())).toList();
    }

    /** One pane's part of the old picture, over the new layout at b (scene coordinates), and its end values. */
    private List<javafx.animation.KeyValue> wipeOf(Image shot, javafx.geometry.Bounds b, double sx, double sy, String edge) {
        if (b == null || b.getWidth() <= 0 || b.getHeight() <= 0) return List.of();
        javafx.scene.image.ImageView v = new javafx.scene.image.ImageView(shot);
        v.setViewport(new javafx.geometry.Rectangle2D(b.getMinX() * sx, b.getMinY() * sy, b.getWidth() * sx, b.getHeight() * sy));
        v.setFitWidth(b.getWidth());
        v.setFitHeight(b.getHeight());
        javafx.geometry.Point2D at = cols.sceneToLocal(b.getMinX(), b.getMinY());
        v.relocate(at.getX(), at.getY());
        javafx.scene.shape.Rectangle clip = new javafx.scene.shape.Rectangle(b.getWidth(), b.getHeight());
        v.setClip(clip);
        wipes.getChildren().add(v);
        javafx.animation.Interpolator out = javafx.animation.Interpolator.EASE_OUT;
        List<javafx.animation.KeyValue> kv = new java.util.ArrayList<>(List.of(new javafx.animation.KeyValue(v.opacityProperty(), 0, out)));
        switch (edge) {
            case "right" -> { kv.add(new javafx.animation.KeyValue(clip.xProperty(), b.getWidth(), out)); kv.add(new javafx.animation.KeyValue(clip.widthProperty(), 0, out)); }
            case "left" -> kv.add(new javafx.animation.KeyValue(clip.widthProperty(), 0, out));
            case "top" -> kv.add(new javafx.animation.KeyValue(clip.heightProperty(), 0, out));
            default -> { kv.add(new javafx.animation.KeyValue(clip.yProperty(), b.getHeight(), out)); kv.add(new javafx.animation.KeyValue(clip.heightProperty(), 0, out)); }
        }
        return kv;
    }

    static String placementText(AddedImage e) {
        if (e == null) return "";
        return switch (e.placement()) {
            case "merge" -> "Merged · " + Math.round(e.mergeOpacity()) + "%";
            case "back" -> "Back face · " + Character.toUpperCase(e.mirror().charAt(0)) + e.mirror().substring(1);
            default -> "Not placed";
        };
    }

    // ---- files ----

    void addImages() {
        addFiles(platform.openImages());
    }

    /**
     * Several files (picked or dropped) are imported in turn: the first becomes A when there is none (#149). Those
     * past the project's 8 images are named in one warning, not one each (the last would hide the others), once
     * the others are in. They are read and decoded off the FX thread (#231).
     */
    void addFiles(List<Path> files) {
        int room = (st.images().a() == null ? 1 : 0) + AppState.MAX_ADDED - st.images().added().size();
        List<Path> fit = files.subList(0, Math.max(0, Math.min(room, files.size())));
        List<String> over = files.subList(fit.size(), files.size()).stream().map(f -> f.getFileName().toString()).toList();
        st.importFiles(List.copyOf(fit)).thenRun(() -> {
            if (!over.isEmpty()) st.setStatus(new AppState.Status("warning", tooMany(over)));
        });
    }

    /** "x.png wasn't added." or "x.png, y.png and z.png weren't added.", then the limit. */
    static String tooMany(List<String> names) {
        String list = names.size() == 1 ? names.getFirst()
                : String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast();
        return list + (names.size() == 1 ? " wasn't" : " weren't") + " added. A project holds " + (AppState.MAX_ADDED + 1)
                + " images. Remove one to add another.";
    }

    private static void fixed(Region r, double w) {
        r.setMinWidth(w);
        r.setPrefWidth(w);
        r.setMaxWidth(w);
    }
}
