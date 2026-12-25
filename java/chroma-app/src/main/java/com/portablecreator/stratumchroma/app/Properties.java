package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Pipeline.LayerInfo;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.Transform;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.AppState.ImageSlot;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.portablecreator.stratumchroma.app.Controls.NumberField;
import com.portablecreator.stratumchroma.app.Controls.SliderRow;

import static com.portablecreator.stratumchroma.app.Controls.unit;
import static com.portablecreator.stratumchroma.app.Shell.header;

/**
 * The selected layer's settings (design/components/Properties, #154): placement, opacity and mirror and
 * its transform; its clean-up, effects and transparent colors are in the image editor (#76 E8). Built once
 * per layer and placement, so a slider is never rebuilt under a drag; the values follow the state.
 */
final class Properties extends VBox {
    private final AppState st;
    private final Label title = new Label("PROPERTIES");
    private final VBox body = new VBox(12);
    private String builtFor;
    /** Each control's way of following the state, run on every change. */
    private final List<Runnable> follow = new ArrayList<>();

    Properties(AppState st) {
        this.st = st;
        HBox head = header("Properties");
        head.getChildren().set(0, title);
        title.getStyleClass().addAll("t-column-header", "muted");
        head.getStyleClass().add("border-top");
        body.setPadding(new Insets(12));
        var scroll = Shell.scroller(body);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().addAll(head, scroll);
        getStyleClass().add("properties");
        Tour.target(this, "props");
        VBox.setVgrow(this, Priority.ALWAYS);
    }

    private String key() { return st.selectedSide(); }

    private AddedImage layer() { return key().equals("a") ? null : Types.layerOf(st.settings(), key()); }

    void refresh() {
        ImageResult r = st.result();
        AddedImage e = layer();
        boolean shaped = !st.settings().shape().kind().equals("image");
        LayerInfo info = e == null || r == null || r.layers == null ? null : r.layers.get(e.id());
        String structure = key() + "|" + (e == null ? "" : e.placement()) + "|" + st.settings().mode() + "|" + shaped + "|"
                + (info != null && info.reverse()) + "|" + System.identityHashCode(st.images().a());
        if (!structure.equals(builtFor)) { build(); builtFor = structure; }
        for (Runnable f : follow) f.run();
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
        else if (e == null) body.getChildren().add(note("Image A holds the outline, so it stays in place."));
        body.getChildren().add(note("Clean-up, effects and transparent colors are in Edit pixels."));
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
