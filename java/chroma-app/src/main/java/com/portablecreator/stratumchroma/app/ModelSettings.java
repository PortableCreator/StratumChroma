package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.app.Controls.NumberField;
import com.portablecreator.stratumchroma.app.Controls.SliderRow;
import com.portablecreator.stratumchroma.core.Js;
import com.portablecreator.stratumchroma.core.Pipeline;
import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Shapes;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.DepthBand;
import com.portablecreator.stratumchroma.core.Types.DepthSettings;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.core.Types.Settings;
import com.portablecreator.stratumchroma.core.Types.ShapeSettings;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Records;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.portablecreator.stratumchroma.app.Controls.unit;
import static com.portablecreator.stratumchroma.app.Shell.grow;

/**
 * Model settings (design/README.md, column 2's lower part): Max colors and Merge similar, the palette,
 * Depth, Shape, Size, Mesh grid (Save project is in the Projects rail, #150). The order is fixed
 * by the design system. Built once per base image and mode, so a drag is never rebuilt; the values
 * follow the state, and the parts that come and go (palette, depth rows, chips) are redrawn when what they read changes (#228).
 */
final class ModelSettings extends VBox {
    private static final Map<String, String> SHAPES = new java.util.LinkedHashMap<>();
    static {
        SHAPES.put("image", "Image A's outline");
        SHAPES.put("rect", "Rectangle");
        SHAPES.put("rounded-rect", "Rounded rectangle");
        SHAPES.put("circle", "Circle");
        SHAPES.put("hexagon", "Hexagon");
        SHAPES.put("tag", "Tag");
    }
    private static final List<String> EDGES = List.of("left", "right", "top", "bottom");

    private final AppState st;
    private final VBox body = new VBox(20);
    private final SwatchList swatches;
    private final HBox restore = new HBox(8);
    private final Label removed = new Label();
    private List<Object> depthFor; // what depthRows was built from (#228)
    private final VBox depthRows = new VBox(), shapeBody = new VBox(10), backColors = new VBox(6);
    private final FlowPane baseChips = new FlowPane(4, 4), backChips = new FlowPane(4, 4);
    private final java.util.List<Runnable> follow = new java.util.ArrayList<>();
    private String builtFor;
    private Integer dragBand;

    ModelSettings(AppState st) {
        this.st = st;
        swatches = new SwatchList(st);
        body.setPadding(new Insets(16));
        body.getStyleClass().add("model-settings-body");
        var scroll = Shell.scroller(body);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().addAll(Shell.header("Model settings"), scroll);
    }

    private Settings s() { return st.settings(); }

    void refresh() {
        String structure = System.identityHashCode(st.images().a()) + "|" + s().mode() + "|" + s().depth().enabled() + "|" + s().shape().kind()
                + "|" + s().shape().hole().enabled() + "|" + st.images().added().isEmpty() + "|" + s().backing().enabled();
        if (!structure.equals(builtFor)) { build(); builtFor = structure; }
        for (Runnable f : follow) f.run();
        swatches.refresh();
        int count = s().removedColors().size();
        removed.setText(count + " color" + (count == 1 ? "" : "s") + " removed");
        restore.setVisible(count > 0);
        restore.setManaged(count > 0);
        depthRows();
        chips(baseChips, true);
        chips(backChips, false);
    }

    private void build() {
        body.getChildren().clear();
        follow.clear();
        if (st.images().a() == null) { body.getChildren().add(Shell.label("Add an image to set up the model: its colors, shape and size.")); return; }
        boolean svg = s().mode().equals("svg");

        // Max colors is the filament count; Merge similar is shared like it: one palette for every image.
        SliderRow max = new SliderRow(st, "Max colors", 2, 16, 1, s().maxColors(), unit(" colors"), v -> st.patchSettings("maxColors", (int) Math.round(v)));
        Controls.help(max, "Max colors", () -> (st.autoColors() != null && s().maxColors() == st.autoColors() ? "Set to " + st.autoColors() + " from the image. " : "")
                + "The most filament colors the image is reduced to; colors closer than Merge similar join, so it can use fewer.");
        SliderRow merge = new SliderRow(st, "Merge similar", 0, 20, 1, s().mergeDE(), v -> v == 0 ? "off" : "ΔE " + Js.str(v), v -> st.patchSettings("mergeDE", v));
        follow.add(() -> { max.set(s().maxColors()); merge.set(s().mergeDE()); });

        Button restoreAll = new Button("Restore all");
        restoreAll.getStyleClass().add("ghost");
        restoreAll.setOnAction(e -> st.restoreColors());
        removed.getStyleClass().add("muted");
        restore.getChildren().setAll(removed, grow(), restoreAll);
        restore.setAlignment(Pos.CENTER_LEFT);
        Tour.target(max, "max-colors");
        Tour.target(swatches, "palette");
        body.getChildren().addAll(group(max, merge), group(swatches, restore));

        if (!svg) body.getChildren().add(depth());
        body.getChildren().add(shape());
        body.getChildren().add(size(svg));
    }

    private static VBox group(Node... nodes) {
        VBox g = new VBox(12, nodes);
        return g;
    }

    private static Label colhead(String s) {
        Label l = new Label(s.toUpperCase());
        l.getStyleClass().addAll("t-column-header", "muted");
        return l;
    }

    // ---- Depth (DepthStack) ----

    private Node depth() {
        Label head = new Label("Depth · single-color printer");
        Label total = new Label();
        total.getStyleClass().add("t-value");
        follow.add(() -> { ImageResult r = st.result(); total.setText(r == null || r.plan == null ? "—" : r.plan.totalLayers() + " layers"); });
        CheckBox on = new CheckBox("Build a height band per color");
        on.setOnAction(e -> st.setDepthEnabled(on.isSelected()));
        Label blocked = new Label();
        blocked.setWrapText(true);
        HBox notice = new HBox(6, new Label("Depth unavailable."), blocked);
        notice.getStyleClass().addAll("notice", "notice-warning");
        notice.getChildren().get(0).getStyleClass().add("notice-lead");
        notice.setPadding(new Insets(8, 10, 8, 10));
        follow.add(() -> {
            boolean b = st.depthBlocked();
            on.setSelected(s().depth().enabled());
            on.setDisable(b);
            notice.setVisible(b);
            notice.setManaged(b);
            if (b) {
                String letter = "B";
                ImageResult r = st.result();
                for (AddedImage e : s().added()) if (r != null && r.layers != null && r.layers.get(e.id()) != null && "back".equals(r.layers.get(e.id()).placement())) letter = Types.letterOfId(e.id());
                blocked.setText("Depth works on one face only, so no detail ends up floating. Switch image " + letter + " to Merge to use depth.");
            }
        });
        VBox g = new VBox(12, notice, new HBox(head, grow(), total), on);
        if (s().depth().enabled()) {
            NumberField base = new NumberField(s().depth().baseThickness(), v -> { if (v > 0) setDepth("baseThickness", v); });
            NumberField layer = new NumberField(s().depth().layerHeight(), v -> { if (v >= 0.04 && v <= 0.4) setDepth("layerHeight", v); });
            follow.add(() -> {
                base.set(s().depth().baseThickness());
                layer.set(s().depth().layerHeight());
                base.setDisable(st.depthBlocked());
                layer.setDisable(st.depthBlocked());
            });
            HBox fields = new HBox(12, Properties.field("Base (mm)", base), Properties.field("Layer height (mm)", layer));
            for (Node n : fields.getChildren()) HBox.setHgrow(n, Priority.ALWAYS);
            g.getChildren().addAll(depthRows, fields);
        }
        return g;
    }

    private void setDepth(String field, double v) {
        DepthSettings d = s().depth();
        st.patchSettings("depth", Records.with(d, field, v));
    }

    /** The bands bottom to top, with a stack showing each one's share; drag a row to reorder. */
    private void depthRows() {
        ImageResult r = st.result();
        List<Object> key = java.util.Arrays.asList(r, s().depth(), st.depthBlocked());
        if (key.equals(depthFor)) return;
        depthFor = key;
        depthRows.getChildren().clear();
        if (!s().depth().enabled() || r == null || r.plan == null) return;
        Map<Integer, PaletteEntry> byIndex = new HashMap<>();
        for (PaletteEntry p : r.palette) byIndex.put(p.index(), p);
        boolean off = st.depthBlocked();
        VBox stack = new VBox();
        stack.getStyleClass().add("depth-stack");
        stack.setMinWidth(16);
        stack.setPrefWidth(16);
        VBox rows = new VBox(2);
        List<DepthBand> bands = r.plan.bands();
        for (int i = bands.size() - 1; i >= 0; i--) {
            Region band = new Region();
            band.setStyle("-fx-background-color: " + hexOf(byIndex, bands.get(i).colorIndex()) + ";");
            band.setPrefHeight(Math.max(2, 6.0 * bands.get(i).layers()));
            stack.getChildren().add(band);
        }
        for (int i = 0; i < bands.size(); i++) {
            DepthBand b = bands.get(i);
            int at = i;
            String hex = hexOf(byIndex, b.colorIndex());
            Region chip = new Region();
            chip.getStyleClass().add("chip-swatch");
            chip.setStyle("-fx-background-color: " + hex + ";");
            chip.setMinSize(16, 16);
            chip.setMaxSize(16, 16);
            Label h = new Label(hex.toUpperCase());
            h.getStyleClass().add("t-hex");
            Label start = new Label(i == 0 ? "Base" : "L" + b.startLayer());
            start.getStyleClass().addAll("t-value", "muted");
            // The unit is in the tooltip, so the row fits the column at 1920 px without cutting the values short.
            Label mm = new Label(Js.toFixed(b.startMm(), 2));
            mm.getStyleClass().add("t-value");
            mm.setTooltip(Controls.tip("Starts at " + Js.toFixed(b.startMm(), 2) + " mm"));
            for (Label l : List.of(h, start, mm)) l.setMinWidth(Region.USE_PREF_SIZE);
            Button less = new Button("−"), more = new Button("+");
            for (Button x : List.of(less, more)) x.getStyleClass().addAll("icon-button", "step");
            less.setDisable(off || i == 0 || b.layers() <= 1);
            more.setDisable(off || i == 0);
            less.setAccessibleText("Fewer layers for " + hex);
            more.setAccessibleText("More layers for " + hex);
            less.setOnAction(e -> st.setBandLayers(at, b.layers() - 1));
            more.setOnAction(e -> st.setBandLayers(at, b.layers() + 1));
            HBox row = new HBox(6, chip, h, grow(), start, mm, less, more);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("depth-row");
            row.setUserData(i);
            if (!off) {
                row.setOnMousePressed(e -> dragBand = at);
                row.setOnMouseDragged(e -> {
                    for (Node n : rows.getChildren()) n.getStyleClass().remove("drop");
                    Node over = rowAt(rows, e.getSceneY());
                    if (over != null) over.getStyleClass().add("drop");
                });
                row.setOnMouseReleased(e -> {
                    Node over = rowAt(rows, e.getSceneY());
                    for (Node n : rows.getChildren()) n.getStyleClass().remove("drop");
                    if (dragBand != null && over != null && (int) over.getUserData() != dragBand) st.reorderBand(dragBand, (int) over.getUserData());
                    dragBand = null;
                });
            }
            rows.getChildren().add(row);
        }
        HBox.setHgrow(rows, Priority.ALWAYS);
        HBox d = new HBox(8, stack, rows);
        d.setDisable(off);
        depthRows.getChildren().add(d);
        if (!r.plan.swaps().isEmpty()) {
            VBox swaps = new VBox(2);
            swaps.getStyleClass().add("swaps");
            for (String sw : r.plan.swaps()) {
                Label l = new Label(sw);
                l.getStyleClass().add("t-hex");
                swaps.getChildren().add(l);
            }
            depthRows.getChildren().addAll(new Label("Filament swaps"), swaps);
        }
    }

    private static Node rowAt(VBox rows, double sceneY) {
        for (Node n : rows.getChildren()) {
            var b = n.localToScene(n.getBoundsInLocal());
            if (sceneY >= b.getMinY() && sceneY < b.getMaxY()) return n;
        }
        return null;
    }

    private static String hexOf(Map<Integer, PaletteEntry> byIndex, int i) {
        PaletteEntry p = byIndex.get(i);
        return p == null ? "#808080" : p.hex();
    }

    // ---- Shape ----

    private void setShape(String field, Object v) { st.patchSettings("shape", Records.with(s().shape(), field, v)); }

    private void setHole(String field, Object v) { setShape("hole", Records.with(s().shape().hole(), field, v)); }

    private Node shape() {
        ChoiceBox<String> kind = new ChoiceBox<>();
        kind.getItems().addAll(SHAPES.keySet());
        kind.setConverter(converter(SHAPES));
        kind.setMaxWidth(Double.MAX_VALUE);
        kind.setValue(s().shape().kind());
        kind.setOnAction(e -> { if (!kind.getValue().equals(s().shape().kind())) setShape("kind", kind.getValue()); });
        kind.setAccessibleText("Outline shape");
        VBox g = new VBox(10, colhead("Shape"), kind);
        if (s().shape().kind().equals("image")) {
            // Names the base the outline comes from (design/README.md, Shape).
            if (st.images().a() != null) {
                Label badge = new Label("A");
                badge.getStyleClass().addAll("badge", "badge-a");
                Label meta = new Label(st.images().a().name() + ", the base layer");
                meta.getStyleClass().addAll("t-caption", "muted");
                meta.setTextOverrun(javafx.scene.control.OverrunStyle.ELLIPSIS);
                meta.setMinWidth(0);
                HBox base = new HBox(6, badge, meta);
                base.setAlignment(Pos.CENTER_LEFT);
                g.getChildren().add(base);
            }
            return g;
        }

        // Fit image A: Custom while A has been moved; Cover or Contain reset it (#59).
        ToggleButton cover = new ToggleButton("Cover"), contain = new ToggleButton("Contain"), custom = new ToggleButton("Custom");
        cover.setTooltip(Controls.tip("Crop to fill the shape, centred"));
        contain.setTooltip(Controls.tip("Fit inside, centred; the base shows round it"));
        custom.setTooltip(Controls.tip("Moved, scaled or rotated by you: drag image A or use its placement fields"));
        ToggleGroup fg = new ToggleGroup();
        for (ToggleButton t : List.of(cover, contain, custom)) t.setToggleGroup(fg);
        cover.setOnAction(e -> st.patchSettings("shape", Records.with(s().shape(), Map.of("fit", "cover", "transform", Types.IDENTITY_TRANSFORM))));
        contain.setOnAction(e -> st.patchSettings("shape", Records.with(s().shape(), Map.of("fit", "contain", "transform", Types.IDENTITY_TRANSFORM))));
        follow.add(() -> {
            ShapeSettings sh = s().shape();
            (Pipeline.isIdentity(sh.transform()) ? sh.fit().equals("cover") ? cover : contain : custom).setSelected(true);
            custom.setDisable(Pipeline.isIdentity(sh.transform()));
        });
        HBox fit = new HBox(cover, contain, custom);
        fit.getStyleClass().addAll("segmented", "wide");
        for (ToggleButton t : List.of(cover, contain, custom)) { t.setMaxWidth(Double.MAX_VALUE); HBox.setHgrow(t, Priority.ALWAYS); }
        Node fitRow = Properties.field("Fit image A", fit);

        // The base's color (#52): one of the image's colors, or any color.
        HBox anyBox = new HBox();
        Label baseHex = new Label();
        baseHex.getStyleClass().add("t-hex");
        follow.add(() -> {
            anyBox.getChildren().setAll(SwatchList.chip(s().shape().baseHex(), "Base in " + s().shape().baseHex() + ". Choose another color",
                    "Choose any color", hex -> setShape("baseHex", hex)));
            baseHex.setText(s().shape().baseHex().toUpperCase());
        });
        Node dropper = new HBox();
        HBox baseRow = new HBox(6, dropper, anyBox, baseHex);
        baseRow.setAlignment(Pos.CENTER_LEFT);
        follow.add(() -> baseRow.getChildren().set(0, SwatchList.eyedropper(st, AppState.Picking.BASE, s().shape().baseHex(),
                st.picking() != null && st.picking().base())));
        Label baseLabel = new Label("Base color");
        baseLabel.getStyleClass().add("muted");

        g.getChildren().addAll(fitRow, baseLabel, baseChips, baseRow);
        if (List.of("rounded-rect", "tag").contains(s().shape().kind())) {
            NumberField corner = new NumberField(s().shape().cornerMm(), v -> { if (v >= 0 && v <= 200) setShape("cornerMm", v); });
            follow.add(() -> corner.set(s().shape().cornerMm()));
            g.getChildren().add(Properties.field("Corner (mm)", corner));
        }
        CheckBox hole = new CheckBox("Ring hole");
        hole.setOnAction(e -> setHole("enabled", hole.isSelected()));
        follow.add(() -> hole.setSelected(s().shape().hole().enabled()));
        g.getChildren().add(hole);
        if (s().shape().hole().enabled()) {
            NumberField dia = new NumberField(s().shape().hole().diameterMm(), v -> { if (v >= 1 && v <= 100) setHole("diameterMm", v); });
            NumberField inset = new NumberField(s().shape().hole().insetMm(), v -> { if (v >= 0 && v <= 200) setHole("insetMm", v); });
            ChoiceBox<String> edge = new ChoiceBox<>();
            edge.getItems().addAll(EDGES);
            edge.setConverter(converter(Map.of("left", "Left edge", "right", "Right edge", "top", "Top edge", "bottom", "Bottom edge")));
            edge.setOnAction(e -> { if (!edge.getValue().equals(s().shape().hole().edge())) setHole("edge", edge.getValue()); });
            follow.add(() -> {
                dia.set(s().shape().hole().diameterMm());
                inset.set(s().shape().hole().insetMm());
                edge.setValue(s().shape().hole().edge());
            });
            HBox r1 = new HBox(8, Properties.field("Diameter (mm)", dia), Properties.field("From edge (mm)", inset));
            for (Node n : r1.getChildren()) HBox.setHgrow(n, Priority.ALWAYS);
            g.getChildren().addAll(r1, Properties.field("Edge", edge));
        }
        Label note = new Label("The shape is a solid base in this color; images are painted on its front. A base color not in the images adds one filament.");
        note.setWrapText(true);
        note.getStyleClass().addAll("t-caption", "faint");
        g.getChildren().add(note);
        return g;
    }

    /** One chip per image color (base or back face); the pressed one is the current choice. */
    private void chips(FlowPane pane, boolean base) {
        ImageResult r = st.result();
        List<Object> key = java.util.Arrays.asList(r, s().shape(), s().backing());
        if (key.equals(pane.getUserData())) return;
        pane.setUserData(key);
        pane.getChildren().clear();
        if (r == null) return;
        List<PaletteEntry> order = new java.util.ArrayList<>(r.palette);
        order.sort(java.util.Comparator.comparingInt(PaletteEntry::index));
        for (PaletteEntry p : order) {
            if (base && Boolean.TRUE.equals(p.base())) continue;
            Button chip = new Button();
            chip.getStyleClass().add("chip-pick");
            boolean on = base ? p.hex().equalsIgnoreCase(s().shape().baseHex()) : r.backing != null && r.backing.colorIndex() == p.index();
            if (on) chip.getStyleClass().add("chip-on");
            chip.setStyle("-fx-background-color: " + p.hex() + ";");
            chip.setMinSize(22, 22);
            chip.setMaxSize(22, 22);
            String label = (base ? "Base in " : "Back face in ") + p.hex().toUpperCase();
            chip.setTooltip(Controls.tip(label));
            chip.setAccessibleText(label);
            chip.setOnAction(e -> {
                if (base) setShape("baseHex", p.hex());
                else st.patchSettings("backing", Records.with(s().backing(), "colorIndex", p.index()));
            });
            pane.getChildren().add(chip);
        }
    }

    // ---- Size ----

    /** Height as the model has it: a Shape's own, A's printed part's while linked, or the typed one (#72). */
    private double heightMm() {
        ImageResult r = st.result();
        if (!s().shape().kind().equals("image")) return Shapes.shapeHeightMm(s().shape(), s().size());
        return s().size().linked() && r != null ? s().size().widthMm() * r.aAspect : s().size().heightMm();
    }

    private Node size(boolean svg) {
        NumberField w = new NumberField(s().size().widthMm(), v -> { if (v >= 5 && v <= 400) st.setSize(v, null, null); });
        NumberField h = new NumberField(heightMm(), v -> { if (v >= 5 && v <= 400) st.setSize(null, v, null); });
        ToggleButton link = new ToggleButton(null, Icons.of(Icons.LINK));
        link.getStyleClass().addAll("icon-button", "size-link");
        link.setAccessibleText("Link width and height");
        link.setOnAction(e -> st.setSize(null, null, link.isSelected()));
        follow.add(() -> {
            w.set(s().size().widthMm());
            h.set(Math.round(heightMm() * 100) / 100.0);
            link.setSelected(s().size().linked());
            link.setTooltip(Controls.tip(s().size().linked() ? "Linked: width and height keep their proportions. Click to set them separately"
                    : "Unlinked: width and height are set separately (image A is stretched to fit). Click to link them"));
        });
        Node wf = Properties.field("Width (mm)", w), hf = Properties.field("Height (mm)", h);
        HBox.setHgrow(wf, Priority.ALWAYS);
        HBox.setHgrow(hf, Priority.ALWAYS);
        HBox dims = new HBox(6, wf, link, hf);
        dims.setAlignment(Pos.BOTTOM_LEFT);
        VBox g = new VBox(12, colhead("Size"), dims);

        if (!svg) {
            boolean depthActive = s().depth().enabled() && !st.depthBlocked();
            NumberField slab = new NumberField(s().size().slabMm(), v -> { if (v >= 0.4 && v <= 20) st.patchSettings("size", Records.with(s().size(), "slabMm", v)); });
            follow.add(() -> { slab.set(s().size().slabMm()); slab.setDisable(s().depth().enabled() && !st.depthBlocked()); });
            g.getChildren().add(Properties.field("Thickness (mm)", slab));
            // A single image would show mirrored on the reverse, so the back is laid down blank in one color.
            if (st.images().added().isEmpty() && !depthActive) {
                CheckBox blank = new CheckBox("Blank back face");
                blank.setOnAction(e -> st.patchSettings("backing", Records.with(s().backing(), "enabled", blank.isSelected())));
                NumberField thick = new NumberField(s().backing().thicknessMm(), v -> {
                    if (v >= 0.04 && v <= s().size().slabMm() * 0.9) st.patchSettings("backing", Records.with(s().backing(), "thicknessMm", v));
                });
                thick.setPrefColumnCount(4);
                follow.add(() -> { blank.setSelected(s().backing().enabled()); thick.set(s().backing().thicknessMm()); thick.setDisable(!s().backing().enabled()); });
                HBox row = new HBox(8, blank, grow(), thick, new Label("mm"));
                row.setAlignment(Pos.CENTER_LEFT);
                g.getChildren().add(row);
                if (s().backing().enabled()) {
                    Label c = new Label("Color");
                    c.getStyleClass().add("muted");
                    c.setMinWidth(Region.USE_PREF_SIZE);
                    g.getChildren().add(new HBox(8, c, backChips));
                }
            }
        }
        // The grid only shapes the mesh; the cell size is what a printer sees.
        SliderRow grid = new SliderRow(st, "Mesh grid", 128, 2048, 128, s().resolution(),
                v -> (int) v + " px · " + Js.toFixed(Math.max(s().size().widthMm(), heightMm()) / v, 2) + " mm", v -> st.patchSettings("resolution", (int) Math.round(v)));
        follow.add(() -> grid.set(s().resolution()));
        g.getChildren().add(grid);
        return g;
    }

    private static StringConverter<String> converter(Map<String, String> labels) {
        return new StringConverter<>() {
            @Override public String toString(String v) { return v == null ? "" : labels.getOrDefault(v, v); }
            @Override public String fromString(String s) { return s; }
        };
    }
}
