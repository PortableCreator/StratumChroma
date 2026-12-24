package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Color;
import com.portablecreator.stratumchroma.core.Pipeline.Cleared;
import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.AppState.Picking;
import com.portablecreator.stratumchroma.services.Records;
import javafx.geometry.Insets;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.portablecreator.stratumchroma.app.Shell.grow;

/**
 * The palette (design/components/SwatchList): one row per filament, by coverage. The chip overrides a
 * color, the eyedropper (#56) picks one from the face or the palette, and the two drops make a color
 * transparent (#38) or fold it into its neighbours. A cleared color keeps its row, in place.
 * shortcut: no Alt shortcut and no loupe (#56); add with the image editor (#57).
 */
final class SwatchList extends VBox {
    private final AppState st;
    private final VBox rows = new VBox();
    private final Label armedNote = new Label("Click a color in the image or the palette. Esc cancels.");

    SwatchList(AppState st) {
        super(6);
        this.st = st;
        rows.getStyleClass().add("swatches");
        armedNote.getStyleClass().addAll("t-caption", "muted");
        getChildren().addAll(rows, armedNote);
    }

    void refresh() {
        ImageResult r = st.result();
        rows.getChildren().clear();
        armedNote.setVisible(st.picking() != null);
        armedNote.setManaged(st.picking() != null);
        if (r == null) { rows.setVisible(false); rows.setManaged(false); return; }
        List<Node> list = new ArrayList<>();
        long kept = r.palette.stream().filter(p -> !Boolean.TRUE.equals(p.base())).count();
        for (PaletteEntry p : r.palette) list.add(row(p, kept > 1));
        // A cleared color goes back to the row it had before it was cleared.
        if (r.cleared != null) {
            List<Cleared> cleared = new ArrayList<>(r.cleared);
            cleared.sort(Comparator.comparingInt(Cleared::rank));
            for (Cleared c : cleared) list.add(Math.min(c.rank(), list.size()), clearRow(c));
        }
        rows.getChildren().setAll(list);
        rows.setVisible(!list.isEmpty());
        rows.setManaged(!list.isEmpty());
    }

    private boolean armed(Picking t) {
        Picking p = st.picking();
        return p != null && (t.base() ? p.base() : !p.base() && p.index().equals(t.index()));
    }

    /** Alt + click on a pane (#56): the row that prints hex, or null when none does. */
    static Picking rowFor(AppState st, String hex) {
        var row = st.result() == null ? null : com.portablecreator.stratumchroma.core.Pick.rowOf(st.result().palette, hex);
        return row == null ? null : row.containsKey("base") ? Picking.BASE : Picking.row((Integer) row.get("index"));
    }

    /**
     * Held Alt over a pane (#56): the pane marks the palette row of the color under the pointer, from its
     * last point at rest too; Alt + click arms that row. hexAt maps a point in the pane to the color a pick takes.
     */
    static void altTarget(AppState st, javafx.scene.Node pane, java.util.function.BiFunction<Double, Double, String> hexAt) {
        Point2D[] last = {null};
        java.util.function.Function<Point2D, String> rowHex = p -> {
            String hex = hexAt.apply(p.getX(), p.getY());
            return rowFor(st, hex) == null ? null : hex;
        };
        pane.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_MOVED, e -> {
            last[0] = new Point2D(e.getX(), e.getY());
            st.setAltHex(e.isAltDown() ? rowHex.apply(last[0]) : null);
        });
        pane.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_EXITED, e -> { last[0] = null; st.setAltHex(null); });
        pane.sceneProperty().addListener((o, was, scene) -> {
            if (was == null && scene != null)
                scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, k -> {
                    if (k.getCode() == javafx.scene.input.KeyCode.ALT && last[0] != null) st.setAltHex(rowHex.apply(last[0]));
                });
        });
        pane.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_CLICKED, e -> {
            if (!e.isAltDown()) return;
            e.consume();
            Picking row = rowFor(st, hexAt.apply(e.getX(), e.getY()));
            if (row != null) st.setPicking(row);
        });
    }

    /** Arms a pick for a row or the base; pressed while armed. */
    static ToggleButton eyedropper(AppState st, Picking target, String hex, boolean armed) {
        ToggleButton b = new ToggleButton(null, Icons.of(Icons.EYEDROPPER));
        b.getStyleClass().addAll("icon-button", "eyedrop");
        b.setSelected(armed);
        // Held Alt shows every eyedropper (#56).
        if (st.altHeld()) b.getStyleClass().add("shown");
        String label = "Pick a color for " + hex.toUpperCase() + " from the image";
        b.setTooltip(new Tooltip(label));
        b.setAccessibleText(label);
        b.setOnAction(e -> st.setPicking(st.altHeld() || !armed ? target : null));
        return b;
    }

    private Node row(PaletteEntry p, boolean canRemove) {
        boolean base = Boolean.TRUE.equals(p.base());
        Picking target = base ? Picking.BASE : Picking.row(p.index());
        ToggleButton drop = eyedropper(st, target, p.hex(), armed(target));

        Node chip = chip(p.hex(), base ? "Change the base color, " + p.hex() : "Change " + p.hex(),
                base ? "The base color" : p.overridden() ? "Overridden color" : "Match a filament color", hex -> {
                    if (base) st.patchSettings("shape", Records.with(st.settings().shape(), "baseHex", hex));
                    else st.overrideColor(p.index(), hex);
                });

        Label hex = new Label(p.hex().toUpperCase());
        hex.getStyleClass().add("t-hex");
        hex.setMinWidth(Region.USE_PREF_SIZE);
        // The coverage bar takes the row's spare width, so the row never outgrows the column.
        javafx.scene.shape.Rectangle bar = new javafx.scene.shape.Rectangle(0, 4);
        bar.getStyleClass().add("swatch-bar");
        bar.setArcWidth(2);
        bar.setArcHeight(2);
        javafx.scene.layout.Pane track = new javafx.scene.layout.Pane(bar);
        track.setMinWidth(0);
        bar.setLayoutX(6);
        bar.layoutYProperty().bind(track.heightProperty().subtract(4).divide(2));
        bar.widthProperty().bind(javafx.beans.binding.Bindings.max(1, track.widthProperty().subtract(10).multiply(p.coverage())));
        HBox.setHgrow(track, javafx.scene.layout.Priority.ALWAYS);
        Label cov = new Label(Math.round(p.coverage() * 100) + "%");
        cov.getStyleClass().addAll("t-hex", "muted");
        cov.setMinWidth(28);
        cov.setAlignment(Pos.CENTER_RIGHT);
        Label slot = new Label("T" + p.slot());
        slot.getStyleClass().addAll("t-hex", "slot");
        slot.setTooltip(new Tooltip("Filament slot"));

        HBox row = new HBox(4, drop, chip, hex, track, cov, slot);
        if (base) {
            Label b = new Label("Base");
            b.getStyleClass().add("faint");
            b.setMinWidth(40);
            b.setTooltip(new Tooltip("The Shape's base color"));
            row.getChildren().add(b);
        } else {
            Button clear = dropButton(Icons.CLEAR, "Make " + p.hex().toUpperCase() + " transparent: it leaves the SVG and the model", canRemove);
            clear.setOnAction(e -> st.makeTransparent(p.index()));
            Button remove = dropButton(null, "Remove " + p.hex().toUpperCase() + ", folding it into the nearest color", canRemove);
            remove.setText("×");
            remove.setOnAction(e -> st.removeColor(p.index()));
            row.getChildren().addAll(clear, remove);
        }
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("swatch-row");
        if (st.altHex() != null && st.altHex().equalsIgnoreCase(p.hex())) row.getStyleClass().add("target");
        row.setMinHeight(32);
        row.setPadding(new Insets(0, 4, 0, 4));
        // Hover or focus finds the color in the face (#42), except while picking.
        row.setOnMouseEntered(e -> { if (st.picking() == null) st.setFocusColor(p.rgb()); });
        row.setOnMouseExited(e -> { if (st.focusColor() != null) st.setFocusColor(null); });
        // Armed, a row is a color to pick: its hex.
        row.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_CLICKED, e -> {
            if (drop.isHover()) return;
            // Alt + click arms the row, again if it is armed already (#56).
            if (e.isAltDown()) { e.consume(); st.setPicking(target); return; }
            if (st.picking() == null) return;
            e.consume();
            st.pickColor(p.hex());
        });
        return row;
    }

    /** A 20px color chip that opens the system-styled color picker; a new color calls `set` with its hex. */
    static Node chip(String hex, String label, String tip, java.util.function.Consumer<String> set) {
        ColorPicker picker = new ColorPicker(javafx.scene.paint.Color.web(hex));
        picker.setOpacity(0);
        picker.setMouseTransparent(true);
        picker.setFocusTraversable(false);
        picker.setMaxSize(20, 20);
        picker.setOnAction(e -> {
            javafx.scene.paint.Color c = picker.getValue();
            set.accept(Color.toHex((int) Math.round(c.getRed() * 255), (int) Math.round(c.getGreen() * 255), (int) Math.round(c.getBlue() * 255)));
        });
        Button b = new Button();
        b.getStyleClass().addAll("chip-pick", "chip-20");
        b.setStyle("-fx-background-color: " + hex + ";");
        b.setMinSize(20, 20);
        b.setPrefSize(20, 20);
        b.setMaxSize(20, 20);
        b.setTooltip(new Tooltip(tip));
        b.setAccessibleText(label);
        b.setOnAction(e -> picker.show());
        StackPane box = new StackPane(picker, b);
        box.setMinSize(20, 20);
        box.setMaxSize(20, 20);
        return box;
    }

    private Node clearRow(Cleared c) {
        Region chip = new Region();
        chip.getStyleClass().addAll("chip-swatch", "chip-transparent");
        chip.setMinSize(20, 20);
        chip.setMaxSize(20, 20);
        Label hex = new Label(c.center().toUpperCase());
        hex.getStyleClass().addAll("t-hex", "muted");
        Label what = new Label("Transparent");
        what.getStyleClass().add("faint");
        Label cov = new Label(Math.round(c.coverage() * 100) + "%");
        cov.getStyleClass().addAll("t-hex", "muted");
        Button back = dropButton(null, "Bring " + c.center().toUpperCase() + " back", true);
        back.setText("↺");
        back.getStyleClass().add("shown");
        back.setOnAction(e -> st.restoreTransparent(c.center()));
        Region spacer = new Region();
        spacer.setMinWidth(22);
        HBox row = new HBox(4, spacer, chip, hex, grow(), what, cov, back);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().addAll("swatch-row", "swatch-clear");
        row.setMinHeight(32);
        row.setPadding(new Insets(0, 4, 0, 4));
        return row;
    }

    private static Button dropButton(String icon, String label, boolean enabled) {
        Button b = icon == null ? new Button() : new Button(null, Icons.of(icon));
        b.getStyleClass().addAll("icon-button", "swatch-drop");
        b.setTooltip(new Tooltip(label));
        b.setAccessibleText(label);
        b.setDisable(!enabled);
        return b;
    }
}
