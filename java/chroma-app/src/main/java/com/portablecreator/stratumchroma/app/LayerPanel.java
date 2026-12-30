package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.AppState.ImageSlot;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static com.portablecreator.stratumchroma.app.Shell.grow;
import static com.portablecreator.stratumchroma.app.Shell.header;
import static com.portablecreator.stratumchroma.app.Shell.iconButton;

/**
 * The layers (design/components/LayerPanel, #154): every image, front first, A last and locked; the
 * eye places or unplaces, the grip drags (#79), and the action bar acts on the selected row.
 */
final class LayerPanel extends VBox {
    private final AppState st;
    private final Function<ImageSlot, Image> thumb;
    private final VBox rows = new VBox();
    private final Label count = new Label();
    private final Button front = iconButton(Icons.TO_FRONT, "Bring to front"), back = iconButton(Icons.TO_BACK, "Send to back"),
            primary = iconButton(Icons.PRIMARY, "Make primary"), remove = iconButton(Icons.REMOVE, "Remove");
    /** The layer being dragged by its grip, and the row it would land on. */
    private String dragging;
    private Node dropRow;
    private final Button add;
    private final java.util.function.Consumer<String> switchEdit;

    LayerPanel(AppState st, Function<ImageSlot, Image> thumb, Runnable addImages, java.util.function.Consumer<String> switchEdit) {
        this.st = st;
        this.switchEdit = switchEdit;
        this.thumb = thumb;
        count.getStyleClass().addAll("t-value", "muted");
        add = Tour.target(iconButton(Icons.ADD_IMAGE, "Add image"), "add-image");
        add.setOnAction(e -> addImages.run());
        rows.getStyleClass().add("layer-list");
        Tour.target(rows, "layers");
        rows.setPadding(new Insets(4, 0, 4, 0));
        rows.setFocusTraversable(true);
        rows.setOnKeyPressed(e -> {
            String sel = st.selectedSide();
            List<String> order = order();
            int i = order.indexOf(sel);
            if (st.isEditing()) {
                // While editing (#256) Up / Down go to the next image as a click does; nothing else acts.
                if (e.isAltDown() || (e.getCode() != KeyCode.UP && e.getCode() != KeyCode.DOWN)) return;
                int j = i + (e.getCode() == KeyCode.UP ? -1 : 1);
                if (j >= 0 && j < order.size()) switchEdit.accept(order.get(j));
                e.consume();
                return;
            }
            if (e.getCode() == KeyCode.UP || e.getCode() == KeyCode.DOWN) {
                int dir = e.getCode() == KeyCode.UP ? -1 : 1;
                // Alt moves the layer a step (#79): up is toward the front, the end of the list.
                if (e.isAltDown()) { if (!sel.equals("a")) st.moveLayer(sel, addedIndex(sel) - dir); }
                else if (i + dir >= 0 && i + dir < order.size()) st.selectSide(order.get(i + dir));
                e.consume();
            } else if (e.getCode() == KeyCode.DELETE && st.images().a() != null) { askRemove(sel); e.consume(); }
        });
        front.setOnAction(e -> st.moveLayer(st.selectedSide(), st.settings().added().size() - 1));
        back.setOnAction(e -> st.moveLayer(st.selectedSide(), 0));
        primary.setOnAction(e -> st.makePrimary(st.selectedSide()));
        remove.setOnAction(e -> askRemove(st.selectedSide()));
        HBox actions = new HBox(2, front, back, primary, grow(), remove);
        actions.getStyleClass().add("action-bar");
        actions.setPadding(new Insets(4, 8, 4, 8));
        getChildren().addAll(header("Layers", count, add), rows, actions);
    }

    /** Rows top to bottom: the layers front first, then A. */
    private List<String> order() {
        List<String> out = new ArrayList<>();
        List<AddedImage> added = st.settings().added();
        for (int i = added.size() - 1; i >= 0; i--) if (AppState.layerSlot(st.images(), added.get(i).id()) != null) out.add(added.get(i).id());
        if (st.images().a() != null) out.add("a");
        return out;
    }

    private int addedIndex(String id) {
        List<AddedImage> added = st.settings().added();
        for (int i = 0; i < added.size(); i++) if (added.get(i).id().equals(id)) return i;
        return -1;
    }

    private void askRemove(String key) {
        ImageSlot slot = AppState.slotOf(st.images(), st.settings(), key);
        if (slot == null) return;
        String letter = AppState.letterOf(st.settings(), key);
        st.ask(new AppState.Question("Remove image " + letter + "?", slot.name() + " leaves the project. Undo can't bring it back.",
                List.of(new AppState.Action("cancel", "Cancel"), new AppState.Action("remove", "Remove"))))
                .thenAccept(id -> { if (id.equals("remove")) javafx.application.Platform.runLater(() -> st.removeImage(key)); });
    }

    void refresh() {
        String sel = st.selectedSide();
        List<String> order = order();
        // Rebuilt only when what the rows show changed (#228).
        List<Object> reads = java.util.Arrays.asList(st.images(), st.settings().added(), sel);
        if (!reads.equals(rows.getUserData())) {
            rows.setUserData(reads);
            rows.getChildren().clear();
            for (String key : order) rows.getChildren().add(row(key, sel));
            if (order.isEmpty()) rows.getChildren().add(Shell.label("  No images yet. Add image to start."));
        }
        count.setText(order.size() + " of " + (AppState.MAX_ADDED + 1));
        boolean layer = !sel.equals("a") && addedIndex(sel) >= 0;
        int n = st.settings().added().size();
        front.setDisable(!layer || addedIndex(sel) == n - 1);
        back.setDisable(!layer || addedIndex(sel) == 0);
        primary.setDisable(!layer);
        remove.setDisable(order.isEmpty());
        // While the editor is open (#76) a row's click edits that image instead (#256); its grip and eye, Add and
        // the actions are locked.
        boolean locked = st.isEditing();
        for (Node r : rows.getChildren()) if (r instanceof HBox h && !h.getChildren().isEmpty()) {
            Node lead = h.getChildren().getFirst();
            lead.setMouseTransparent(locked); // the click goes to the row
            lead.setDisable(locked); // and the eye is no Tab stop
        }
        add.setDisable(locked);
        if (locked) for (Button b : List.of(front, back, primary, remove)) b.setDisable(true);
        String letter = order.isEmpty() ? "" : " image " + AppState.letterOf(st.settings(), sel);
        if (remove.getTooltip() == null || !remove.getTooltip().getText().equals("Remove" + letter)) remove.setTooltip(Controls.tip("Remove" + letter));
    }

    private Node row(String key, String selected) {
        ImageSlot slot = AppState.slotOf(st.images(), st.settings(), key);
        String letter = AppState.letterOf(st.settings(), key);
        boolean isA = key.equals("a");
        AddedImage e = isA ? null : st.settings().added().get(addedIndex(key));

        Node lead;
        if (isA) {
            Label lock = new Label("🔒");
            lock.getStyleClass().add("muted");
            lock.setTooltip(Controls.tip("Locked base"));
            lead = fixed(lock, 34);
        } else {
            Label grip = new Label("⋮⋮");
            grip.getStyleClass().addAll("muted", "grip");
            grip.setOnMousePressed(ev -> { dragging = key; ev.consume(); });
            grip.setOnMouseDragged(ev -> {
                Node over = rowAt(ev.getSceneY());
                if (over != dropRow) {
                    if (dropRow != null) dropRow.getStyleClass().remove("drop");
                    dropRow = over;
                    if (over != null) over.getStyleClass().add("drop");
                }
            });
            grip.setOnMouseReleased(ev -> {
                if (dropRow != null) {
                    dropRow.getStyleClass().remove("drop");
                    String target = (String) dropRow.getUserData();
                    // The drop line is the target row's top border, so the layer lands just above (in front of) it.
                    Integer to = Types.dropIndex(st.settings().added().stream().map(AddedImage::id).toList(), dragging, target);
                    if (to != null) st.moveLayer(dragging, to);
                }
                dragging = null;
                dropRow = null;
            });
            boolean placed = !e.placement().equals("none");
            Button eye = iconButton(placed ? Icons.EYE : Icons.EYE_OFF,
                    "Image " + letter + (placed ? " is placed; click to set Not placed" : " is not placed; click to merge it onto the front"));
            eye.setOnAction(ev -> st.setPlacement(placed ? "none" : "merge", key));
            HBox h = new HBox(0, grip, eye);
            h.setAlignment(Pos.CENTER_LEFT);
            lead = fixed(h, 34);
        }

        ImageView t = new ImageView(thumb.apply(slot));
        t.setFitWidth(46);
        t.setFitHeight(30);
        t.setPreserveRatio(true);
        StackPane box = new StackPane(t);
        box.getStyleClass().add("thumb");
        if (key.equals(selected)) box.getStyleClass().add(isA ? "thumb-a" : "thumb-b");
        box.setMinSize(48, 32);
        box.setMaxSize(48, 32);
        Label badge = new Label(letter);
        badge.getStyleClass().addAll("badge", isA ? "badge-a" : letter.equals("B") ? "badge-b" : "badge-n");
        Label name = new Label(slot.name());
        name.setTextOverrun(javafx.scene.control.OverrunStyle.ELLIPSIS);
        Label where = new Label(isA ? "Base · outline and size" : Workbench.placementText(e));
        where.getStyleClass().addAll("t-caption", "muted");
        HBox top = new HBox(6, badge, name);
        top.setAlignment(Pos.CENTER_LEFT);
        VBox text = new VBox(2, top, where);
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox row = new HBox(8, lead, box, text);
        row.setUserData(key);
        row.getStyleClass().add("layer-row");
        if (key.equals(selected)) row.getStyleClass().add(isA ? "selected-a" : "selected");
        if (isA && !st.settings().added().isEmpty()) row.getStyleClass().add("base-row");
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(0, 8, 0, 8));
        row.setMinHeight(48);
        row.setOnMouseClicked(ev -> {
            if (st.isEditing()) switchEdit.accept(key);
            else st.selectSide(key);
            rows.requestFocus();
        });
        return row;
    }

    private Node rowAt(double sceneY) {
        for (Node n : rows.getChildren()) {
            var b = n.localToScene(n.getBoundsInLocal());
            if (sceneY >= b.getMinY() && sceneY < b.getMaxY() && n.getUserData() != null) return n;
        }
        return null;
    }

    private static Region fixed(Node n, double w) {
        StackPane p = new StackPane(n);
        p.setAlignment(Pos.CENTER_LEFT);
        p.setMinWidth(w);
        p.setPrefWidth(w);
        p.setMaxWidth(w);
        return p;
    }
}
