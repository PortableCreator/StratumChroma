package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Color;
import com.portablecreator.stratumchroma.core.Js;
import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Pipeline.LayerInfo;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.Cleanup;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.core.Types.Transform;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.AppState.ImageSlot;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.TitledPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import com.portablecreator.stratumchroma.app.Controls.NumberField;
import com.portablecreator.stratumchroma.app.Controls.SliderRow;

import static com.portablecreator.stratumchroma.app.Controls.unit;
import static com.portablecreator.stratumchroma.app.Shell.header;

/**
 * The selected layer's settings (design/components/Properties, #154): placement, opacity and mirror,
 * its transform, its clean-up and its transparent colors. Built once per layer and placement, so a
 * slider is never rebuilt under a drag; the values follow the state.
 */
final class Properties extends VBox {
    private final AppState st;
    private static final Map<String, String> METHODS = Map.of("bilateral", "Bilateral", "guided", "Guided", "median", "Median", "nlmeans", "Non-local means");
    private final Label title = new Label("PROPERTIES");
    private final VBox body = new VBox(12);
    private String builtFor;
    /** Each control's way of following the state, run on every change. */
    private final List<Runnable> follow = new ArrayList<>();
    private final FlowPane chips = new FlowPane(4, 4);
    private final Label chipNote = new Label();
    private TitledPane cleanup;

    Properties(AppState st) {
        this.st = st;
        HBox head = header("Properties");
        head.getChildren().set(0, title);
        title.getStyleClass().addAll("t-column-header", "muted");
        head.getStyleClass().add("border-top");
        body.setPadding(new Insets(12));
        var scroll = Shell.scroller(body);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        chipNote.getStyleClass().addAll("t-caption", "muted");
        chipNote.setWrapText(true);
        getChildren().addAll(head, scroll);
        Tour.target(this, "props");
        VBox.setVgrow(this, Priority.ALWAYS);
    }

    private String key() { return st.selectedSide(); }

    private AddedImage layer() { return key().equals("a") ? null : Types.layerOf(st.settings(), key()); }

    private Cleanup c() { return Types.cleanupOf(st.settings(), key()); }

    void refresh() {
        ImageResult r = st.result();
        AddedImage e = layer();
        boolean shaped = !st.settings().shape().kind().equals("image");
        LayerInfo info = e == null || r == null || r.layers == null ? null : r.layers.get(e.id());
        String structure = key() + "|" + (e == null ? "" : e.placement()) + "|" + st.settings().mode() + "|" + shaped + "|"
                + (info != null && info.reverse()) + "|" + System.identityHashCode(st.images().a());
        if (!structure.equals(builtFor)) { build(); builtFor = structure; }
        for (Runnable f : follow) f.run();
        chips();
    }

    private void build() {
        body.getChildren().clear();
        follow.clear();
        String key = key();
        ImageSlot slot = st.images().a() == null ? null : AppState.slotOf(st.images(), st.settings(), key);
        String letter = slot == null ? "" : AppState.letterOf(st.settings(), key);
        title.setText(slot == null ? "PROPERTIES" : "PROPERTIES · IMAGE " + letter);
        if (slot == null) { body.getChildren().add(Shell.label("Select a layer to see its settings.")); return; }

        AddedImage e = layer();
        boolean svg = st.settings().mode().equals("svg");
        boolean shaped = !st.settings().shape().kind().equals("image");

        // Placement grid: where it goes, how opaque, which way it mirrors.
        if (e != null) {
            GridPane grid = new GridPane(8, 8);
            grid.getColumnConstraints().addAll(new ColumnConstraints(72), new ColumnConstraints(10, 160, Double.MAX_VALUE, Priority.ALWAYS, null, true));
            ChoiceBox<String> where = new ChoiceBox<>();
            where.setId("placement");
            where.getItems().add("Merge onto front");
            if (!svg) where.getItems().add("Back face");
            where.getItems().add("Not placed");
            where.setMaxWidth(Double.MAX_VALUE);
            where.setValue(switch (e.placement()) { case "merge" -> "Merge onto front"; case "back" -> svg ? "Merge onto front" : "Back face"; default -> "Not placed"; });
            where.setOnAction(ev -> {
                String to = switch (where.getValue()) { case "Back face" -> "back"; case "Not placed" -> "none"; default -> "merge"; };
                if (!to.equals(layer().placement())) st.setPlacement(to, key);
            });
            grid.addRow(0, muted("Placement"), where);
            if (e.placement().equals("merge")) {
                SliderRow op = new SliderRow(st, "", 0, 100, 1, e.mergeOpacity(), unit("%"), v -> st.setOpacity(key, v));
                follow.add(() -> { AddedImage x = layer(); if (x != null) op.set(x.mergeOpacity()); });
                grid.addRow(1, muted("Opacity"), opacityRow(op));
            }
            if (e.placement().equals("back")) {
                ChoiceBox<String> mirror = new ChoiceBox<>();
                mirror.getItems().addAll("None", "Horizontal", "Vertical");
                mirror.setMaxWidth(Double.MAX_VALUE);
                mirror.setOnAction(ev -> {
                    String m = mirror.getValue().toLowerCase();
                    if (!m.equals(layer().mirror())) st.setMirror(m, key);
                });
                follow.add(() -> { AddedImage x = layer(); if (x != null) mirror.setValue(cap(x.mirror())); });
                grid.addRow(2, muted("Mirror"), mirror);
            }
            body.getChildren().add(grid);
        }

        // Transform: an unlocked placed layer, or A on a Shape's base (#52).
        ImageResult r = st.result();
        LayerInfo info = e == null || r == null || r.layers == null ? null : r.layers.get(e.id());
        boolean movable = e == null ? shaped : !e.placement().equals("none") && (info == null || !info.reverse());
        if (movable) body.getChildren().add(transform(key));
        else if (info != null && info.reverse()) body.getChildren().add(note("Image " + letter + " mirrors the base's outline, so it is locked to the back face, registered with A."));

        body.getChildren().add(cleanup(key));
        body.getChildren().add(transparent(key));
    }

    private Node opacityRow(SliderRow op) {
        // The slider with its value at the end, in one row.
        Label value = (Label) ((HBox) op.getChildren().get(0)).getChildren().get(2);
        value.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        op.getChildren().remove(0);
        HBox row = new HBox(8, op, value);
        row.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(op, Priority.ALWAYS);
        return row;
    }

    private Node transform(String key) {
        Consumer<Transform> set = t -> st.setTransform(key, t);
        NumberField x = new NumberField(0, v -> set.accept(with(cur(), "x", v)));
        NumberField y = new NumberField(0, v -> set.accept(with(cur(), "y", v)));
        NumberField s = new NumberField(100, v -> { if (v > 0) set.accept(with(cur(), "s", v / 100)); });
        NumberField rot = new NumberField(0, v -> set.accept(with(cur(), "r", v)));
        follow.add(() -> {
            Transform t = cur();
            if (t == null) return;
            x.set(t.xMm());
            y.set(t.yMm());
            s.set(Math.round(t.scale() * 1000) / 10.0);
            rot.set(t.rotationDeg());
        });
        GridPane g = new GridPane(8, 8);
        g.getColumnConstraints().addAll(new ColumnConstraints(10, 100, Double.MAX_VALUE, Priority.ALWAYS, null, true), new ColumnConstraints(10, 100, Double.MAX_VALUE, Priority.ALWAYS, null, true));
        g.addRow(0, field("X (mm)", x), field("Y (mm)", y));
        g.addRow(1, field("Scale (%)", s), field("Rotation (°)", rot));
        Button reset = new Button("Reset placement", Icons.of(Icons.RESET));
        reset.setMaxWidth(Double.MAX_VALUE);
        reset.setOnAction(ev -> set.accept(Types.IDENTITY_TRANSFORM));
        follow.add(() -> reset.setDisable(Types.IDENTITY_TRANSFORM.equals(cur())));
        VBox box = new VBox(8, colhead("Transform"), g, reset);
        return box;
    }

    private Transform cur() {
        if (key().equals("a")) return st.settings().shape().transform();
        AddedImage e = layer();
        return e == null ? null : e.transform();
    }

    private static Transform with(Transform t, String f, double v) {
        return switch (f) {
            case "x" -> new Transform(v, t.yMm(), t.scale(), t.rotationDeg());
            case "y" -> new Transform(t.xMm(), v, t.scale(), t.rotationDeg());
            case "s" -> new Transform(t.xMm(), t.yMm(), Math.min(20, Math.max(0.05, v)), t.rotationDeg());
            default -> new Transform(t.xMm(), t.yMm(), t.scale(), ((v + 180) % 360 + 360) % 360 - 180);
        };
    }

    private Node cleanup(String key) {
        VBox box = new VBox(14);
        record S(String label, String field, double min, double max, double step, String unit) {}
        List<S> sliders = List.of(
                new S("Local contrast", "contrast", 0, 100, 1, "%"),
                new S("Noise reduction", "noise", 0, 100, 1, ""),
                new S("Sharpen", "sharpen", 0, 100, 1, ""),
                new S("Flatten shading", "regions", 0, 20, 1, ""),
                new S("Edge smoothing", "smoothing", 0, 100, 1, "%"),
                new S("Straighten outlines", "straighten", 0, 100, 1, ""),
                new S("Detail", "detail", 0, 100, 1, "%"),
                new S("Minimum line width", "lineWidth", 0, 1.2, 0.05, " mm"));
        for (S s : sliders) {
            SliderRow row = new SliderRow(st, s.label, s.min, s.max, s.step, value(c(), s.field),
                    // Every one but Detail is off at 0.
                    v -> v == 0 && !s.field.equals("detail") ? "off" : Js.str(v) + s.unit,
                    v -> st.patchCleanup(key, s.field, v));
            follow.add(() -> row.set(value(c(), s.field)));
            if (s.field.equals("noise")) Controls.help(row, "Noise reduction", () ->
                    "Smooths JPG noise and grain before the colors are chosen; edges stay. Bilateral evens out soft noise and grain; Guided does the same with no halo along edges; "
                    + "Median removes specks and dust and keeps edges straight; Non-local means is the strongest on JPG blocks and photo noise, and the slowest. "
                    + "With Flatten shading on, it mainly affects edges, since Flatten already evens out each area.");
            box.getChildren().add(row);
            if (s.field.equals("noise")) {
                // Method sits with its slider (#142).
                ChoiceBox<String> method = new ChoiceBox<>();
                method.getItems().addAll("bilateral", "guided", "median", "nlmeans");
                method.setConverter(new javafx.util.StringConverter<>() {
                    @Override public String toString(String v) { return v == null ? "" : METHODS.getOrDefault(v, v); }
                    @Override public String fromString(String s) { return s; }
                });
                method.setOnAction(ev -> {
                    if (method.getValue() != null && !method.getValue().equals(c().noiseMethod())) st.patchCleanup(key, "noiseMethod", method.getValue());
                });
                follow.add(() -> method.setValue(c().noiseMethod()));
                box.getChildren().add(field("Method", method));
            }
        }
        cleanup = new TitledPane("Clean-up", box);
        cleanup.setExpanded(false);
        cleanup.getStyleClass().add("cleanup");
        follow.add(() -> cleanup.setText("Clean-up · Detail " + Js.str(c().detail()) + "% · Edge " + Js.str(c().smoothing()) + "%"));
        return cleanup;
    }

    private static double value(Cleanup c, String field) {
        return switch (field) {
            case "contrast" -> c.contrast();
            case "noise" -> c.noise();
            case "sharpen" -> c.sharpen();
            case "regions" -> c.regions();
            case "smoothing" -> c.smoothing();
            case "straighten" -> c.straighten();
            case "detail" -> c.detail();
            default -> c.lineWidth();
        };
    }

    private Node transparent(String key) {
        CheckBox bgOnly = new CheckBox("Background only");
        bgOnly.setWrapText(true);
        bgOnly.setTooltip(new Tooltip("Clear only where the color reaches the image's edge, so the same color inside the artwork stays. Changing it clears this image's transparent colors, to pick again."));
        bgOnly.setOnAction(ev -> st.patchCleanup(key, "backgroundOnly", bgOnly.isSelected()));
        follow.add(() -> bgOnly.setSelected(c().backgroundOnly()));
        VBox box = new VBox(8, colhead("Transparent colors"), chips, chipNote, bgOnly);
        box.getStyleClass().add("border-top-rule");
        box.setPadding(new Insets(12, 0, 0, 0));
        return box;
    }

    /** The image's own colors as chips (#38, #74): a click clears one, or brings a cleared one back. */
    private void chips() {
        chips.getChildren().clear();
        ImageResult r = st.result();
        if (r == null || st.images().a() == null) { chipNote.setText(""); return; }
        String key = key();
        AddedImage e = layer();
        LayerInfo info = e == null || r.layers == null ? null : r.layers.get(e.id());
        List<Integer> ownIds = key.equals("a") ? r.aColors : info == null ? null : info.colors();
        Set<Integer> own = new HashSet<>(ownIds == null ? List.of() : ownIds);
        List<String> clear = c().transparent();
        Map<String, List<String>> shown = new LinkedHashMap<>();
        for (PaletteEntry p : r.palette) {
            if (Boolean.TRUE.equals(p.base())) continue;
            List<Integer> members = p.members() != null ? p.members() : List.of(p.index());
            if (members.stream().noneMatch(own::contains)) continue;
            List<String> hexes = new ArrayList<>();
            if (p.members() != null) for (int m : p.members()) { RGB c = r.printed.get(m); hexes.add(Color.toHex(c.r(), c.g(), c.b())); }
            else hexes.add(p.center());
            if (!clear.containsAll(hexes)) shown.put(p.center(), hexes);
        }
        for (String hex : clear) shown.put(hex, List.of(hex));
        for (var en : shown.entrySet()) {
            String hex = en.getKey();
            boolean cleared = clear.containsAll(en.getValue());
            Button chip = new Button();
            chip.getStyleClass().add("chip-pick");
            if (cleared) chip.getStyleClass().add("chip-clear");
            chip.setStyle("-fx-background-color: " + hex + ";");
            chip.setMinSize(22, 22);
            chip.setMaxSize(22, 22);
            String label = cleared ? "Bring back " + hex.toUpperCase() : "Make " + hex.toUpperCase() + " transparent";
            chip.setTooltip(new Tooltip(label));
            chip.setAccessibleText(label);
            List<String> hexes = en.getValue();
            chip.setOnAction(ev -> st.toggleTransparent(key, hexes));
            chips.getChildren().add(chip);
        }
        String letter = AppState.letterOf(st.settings(), key);
        chipNote.setText(e != null && e.placement().equals("none")
                ? "Image " + letter + " is not placed, so its colors are not in the palette yet. Place it to make one transparent."
                : own.isEmpty() ? "None of its colors show on the model." : "");
        chipNote.setVisible(!chipNote.getText().isEmpty());
        chipNote.setManaged(chipNote.isVisible());
    }

    // ---- small pieces ----

    private static Label muted(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("muted");
        return l;
    }

    private static Label colhead(String s) {
        Label l = new Label(s.toUpperCase());
        l.getStyleClass().addAll("t-column-header", "muted");
        return l;
    }

    private static Node note(String s) {
        Label l = new Label(s);
        l.setWrapText(true);
        l.getStyleClass().addAll("t-caption", "muted");
        return l;
    }

    static Node field(String label, Node control) {
        if (control instanceof javafx.scene.control.Control c) c.setMaxWidth(Double.MAX_VALUE);
        return new VBox(4, muted(label), control);
    }

    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
}
