package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Pipeline.LayerInfo;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.AppState.ImageSlot;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static com.portablecreator.stratumchroma.app.Shell.checker;
import static com.portablecreator.stratumchroma.app.Shell.header;

/**
 * The Image column's top (design/components/ImageColumn, #155): the selected layer alone, as loaded or
 * as placed, and what it is. View only: placing happens on the face.
 */
final class ImageColumn extends VBox {
    private final AppState st;
    private final Function<ImageSlot, Image> thumb;
    private final HBox chip = new HBox(6);
    private final ToggleButton original = new ToggleButton("Original"), placed = new ToggleButton("As placed");
    private final ImageView view = new ImageView();
    private final Label size = new Label(), where = new Label();
    private final FlowPane colors = new FlowPane(3, 3);
    private Object shownFor;
    private List<Object> builtFor; // what the chip and the colors were built from
    /** The pixels the pane shows, for a pick. */
    private byte[] shownRgba;
    private int shownW, shownH;
    private final VBox body;
    private final Button edit = new Button("Edit pixels", Icons.of(Icons.EDIT));
    private final Tooltip editTip = Controls.tip(null);

    ImageColumn(AppState st, Function<ImageSlot, Image> thumb) {
        this.st = st;
        this.thumb = thumb;
        ToggleGroup g = new ToggleGroup();
        original.setToggleGroup(g);
        placed.setToggleGroup(g);
        original.setSelected(true);
        g.selectedToggleProperty().addListener((o, a, b) -> { if (b == null) a.setSelected(true); else refresh(); });
        HBox seg = new HBox(original, placed);
        seg.getStyleClass().addAll("segmented", "wide");
        for (ToggleButton t : List.of(original, placed)) { t.setMaxWidth(Double.MAX_VALUE); HBox.setHgrow(t, Priority.ALWAYS); }
        view.setPreserveRatio(true);
        view.getStyleClass().add("pickable");
        view.setOnMouseClicked(this::pick);
        SwatchList.altTarget(st, view, this::hexAt);
        view.setFitWidth(216);
        view.setFitHeight(196);
        StackPane pane = checker(view);
        pane.setMinHeight(220);
        pane.setPrefHeight(220);
        pane.setMaxHeight(220);
        size.getStyleClass().add("t-value");
        GridPane info = new GridPane(8, 6);
        info.getColumnConstraints().addAll(new ColumnConstraints(56), new ColumnConstraints(10, 150, Double.MAX_VALUE, Priority.ALWAYS, null, true));
        info.addRow(0, caption("Size"), size);
        info.addRow(1, caption("Placed"), where);
        info.addRow(2, caption("Colors"), colors);
        edit.setOnAction(e -> st.beginEdit(st.selectedSide()));
        edit.setMaxWidth(Double.MAX_VALUE);
        // a disabled button gets no hover, so the reason sits on a wrapper the button then lets the mouse through to
        edit.mouseTransparentProperty().bind(edit.disabledProperty());
        StackPane editBox = Tour.target(new StackPane(edit), "edit-pixels");
        Tooltip.install(editBox, editTip);
        body = new VBox(12, seg, pane, info, editBox);
        body.setPadding(new Insets(12));
        chip.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(header("Image", chip), body);
    }

    /** While the editor is open only the header stays: the canvas and tools panel follow it (#76). */
    void setEditing(boolean on) {
        body.setVisible(!on);
        body.setManaged(!on);
    }

    void refresh() {
        ImageResult r = st.result();
        String key = st.selectedSide();
        ImageSlot slot = st.images().a() == null ? null : AppState.slotOf(st.images(), st.settings(), key);
        AddedImage e = key.equals("a") ? null : Types.layerOf(st.settings(), key);
        // The chip and the colors are rebuilt only when what they read changed (#228).
        List<Object> reads = java.util.Arrays.asList(r, key, slot, e);
        boolean rebuild = !reads.equals(builtFor);
        builtFor = reads;
        if (rebuild) {
            chip.getChildren().clear();
            chip.getStyleClass().setAll("chip", key.equals("a") ? "chip-a" : "chip-b");
        }
        chip.setVisible(slot != null);
        // The editor's paint colors are the palette, so it waits for the first run's result.
        edit.setDisable(slot == null || r == null);
        editTip.setText(slot == null ? "Add an image to edit its pixels."
                : r == null ? "Wait for the image to finish loading." : "Paint, erase and pick colors on this image.");
        if (slot == null) { view.setImage(null); size.setText(""); where.setText(""); colors.getChildren().clear(); shownFor = null; return; }
        if (rebuild) {
            String letter = AppState.letterOf(st.settings(), key);
            Label badge = new Label(letter);
            badge.getStyleClass().addAll("badge", key.equals("a") ? "badge-a" : letter.equals("B") ? "badge-b" : "badge-n");
            Label name = new Label(slot.name());
            name.setMaxWidth(150);
            chip.getChildren().addAll(badge, name);
        }

        // As placed: its transparent colors cleared, fitted as it sits on its face.
        Object want = slot.raw();
        Image img = null;
        if (placed.isSelected() && r != null && r.view != null) {
            byte[] px = key.equals("a") ? r.view.sourceA : r.view.keyed == null ? null : r.view.keyed.get(key);
            if (px != null) { want = px; if (px != shownFor) img = Pix.image(px, r.view.width, r.view.height); }
        }
        if (want != shownFor) {
            view.setImage(img != null ? img : thumb.apply(slot));
            shownFor = want;
            boolean asPlaced = want != slot.raw();
            shownRgba = asPlaced ? (byte[]) want : slot.raw().data();
            shownW = asPlaced ? r.view.width : slot.width();
            shownH = asPlaced ? r.view.height : slot.height();
        }
        view.setCursor(st.picking() != null ? javafx.scene.Cursor.CROSSHAIR : null);
        size.setText(slot.width() + " × " + slot.height() + " px");
        where.setText(e == null ? "Base · outline and size" : Workbench.placementText(e));

        // The colors it shows (#74): A's where no merged layer covers it, a layer's where it is opaque.
        if (!rebuild) return;
        colors.getChildren().clear();
        if (r == null) return;
        LayerInfo info = e == null || r.layers == null ? null : r.layers.get(e.id());
        List<Integer> ids = e == null ? r.aColors : info == null ? null : info.colors();
        Set<Integer> own = new HashSet<>(ids == null ? List.of() : ids);
        for (PaletteEntry p : r.palette) {
            List<Integer> members = p.members() != null ? p.members() : List.of(p.index());
            if (members.stream().noneMatch(own::contains)) continue;
            Region c = new Region();
            c.getStyleClass().add("chip-swatch");
            c.setStyle("-fx-background-color: " + p.hex() + ";");
            c.setMinSize(14, 14);
            c.setMaxSize(14, 14);
            Tooltip.install(c, Controls.tip(p.hex().toUpperCase() + " · T" + p.slot()));
            colors.getChildren().add(c);
        }
        if (colors.getChildren().isEmpty()) colors.getChildren().add(caption(e != null && e.placement().equals("none") ? "Not placed" : "None"));
    }

    /** Armed (#56): the pixel under the pointer, snapped to a palette hex within ΔE 1. */
    private void pick(javafx.scene.input.MouseEvent e) {
        if (st.picking() == null || shownRgba == null) return;
        String hex = hexAt(e.getX(), e.getY());
        if (hex != null) st.pickColor(hex);
        e.consume();
    }

    private String hexAt(double x, double y) {
        ImageResult r = st.result();
        if (r == null || shownRgba == null) return null;
        var b = view.getBoundsInLocal();
        Integer cell = com.portablecreator.stratumchroma.core.Pick.cellAt(x, y, b.getWidth(), b.getHeight(), shownW, shownH);
        return cell == null ? null : com.portablecreator.stratumchroma.core.Pick.pickOriginal(shownRgba, cell, r.palette.stream().map(PaletteEntry::hex).toList());
    }

    private static Label caption(String s) {
        Label l = new Label(s);
        l.getStyleClass().addAll("t-caption", "muted");
        return l;
    }
}
