package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.AppState.ImageSlot;
import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.nio.file.Files;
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

    Workbench(AppState st, FxPlatform platform) {
        this.st = st;
        this.platform = platform;
        rail = new ProjectRail(st);
        layers = new LayerPanel(st, this::thumb, this::addImages);
        modelSettings = new ModelSettings(st);
        image = new ImageColumn(st, this::thumb);
        properties = new Properties(st);
        preview = new ModelPreview(st, key -> {
            ImageSlot s = AppState.slotOf(st.images(), st.settings(), key);
            return s == null ? null : thumb(s);
        }, this::addImages);
        st.addListener(this::refresh);
    }

    /** A loaded image as JavaFX shows it, once per image. */
    private Image thumb(ImageSlot slot) { return thumbs.computeIfAbsent(slot.raw(), k -> Pix.scaled(slot.raw(), PANE_PX)); }

    Node columns() {
        VBox layersCol = new VBox(layers, modelSettings);
        VBox.setVgrow(modelSettings, Priority.ALWAYS);
        layersCol.getStyleClass().addAll("column", "border-right");
        fixed(layersCol, Tokens.COL_LAYERS);
        VBox imageCol = new VBox(image, properties);
        VBox.setVgrow(properties, Priority.ALWAYS);
        imageCol.getStyleClass().addAll("column", "border-right");
        fixed(imageCol, Tokens.COL_IMAGE);
        HBox cols = new HBox(rail, layersCol, imageCol, preview);
        HBox.setHgrow(preview, Priority.ALWAYS);
        VBox.setVgrow(cols, Priority.ALWAYS);
        refresh();
        return cols;
    }

    private void refresh() {
        rail.refresh();
        layers.refresh();
        modelSettings.refresh();
        image.refresh();
        properties.refresh();
        preview.refresh();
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
     * past the project's 8 images are named in one warning, not one each (the last would hide the others).
     */
    void addFiles(List<Path> files) {
        int room = (st.images().a() == null ? 1 : 0) + AppState.MAX_ADDED - st.images().added().size();
        List<Path> fit = files.subList(0, Math.max(0, Math.min(room, files.size())));
        List<Path> over = files.subList(fit.size(), files.size());
        for (Path f : fit) {
            try {
                st.importFromBytes(Files.readAllBytes(f), f.getFileName().toString(), f);
            } catch (IOException ex) {
                st.setStatus(new AppState.Status("danger", "Couldn't read " + f.getFileName() + ": " + ex.getMessage()));
            }
        }
        if (!over.isEmpty()) st.setStatus(new AppState.Status("warning", tooMany(over.stream().map(f -> f.getFileName().toString()).toList())));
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
