package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.AppState.RecentProject;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.HashMap;
import java.util.Map;

import static com.portablecreator.stratumchroma.app.Shell.grow;
import static com.portablecreator.stratumchroma.app.Shell.iconButton;

/**
 * Column 1 (design/components/ProjectList): projects and nothing else. Collapsed (the default) a 48px
 * rail of icon buttons; open, New project, Open project, Save project and the recent list. Always the rail under
 * 1280px, whatever the toggle says.
 */
final class ProjectRail extends StackPane {
    static final double FORCE_RAIL_BELOW = 1280;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault());

    private final AppState st;
    private final VBox rail, list = new VBox(), recent = new VBox();
    private final Map<String, Image> thumbs = new HashMap<>();
    private final Button save;
    /** The list's Save project row, kept across refreshes: it leaves the same project open, so focus must stay on it. */
    private Node saveRow;
    private boolean narrow;

    ProjectRail(AppState st) {
        this.st = st;
        Button expand = iconButton(Icons.EXPAND, "Expand projects"), newP = iconButton(Icons.NEW, "New project"),
                open = iconButton(Icons.OPEN, "Open project…");
        save = iconButton(Icons.SAVE, "Save project (Ctrl+S)");
        expand.setOnAction(e -> st.toggleLibrary());
        newP.setOnAction(e -> st.newProject());
        open.setOnAction(e -> st.openProject());
        save.setOnAction(e -> st.saveProject());
        rail = new VBox(8, expand, newP, open, save);
        saveRow = row("Save project", "Ctrl+S", null, false, null, st::saveProject);
        rail.getStyleClass().add("rail");
        rail.setAlignment(Pos.TOP_CENTER);
        rail.setPadding(new Insets(8, 0, 0, 0));

        Button collapse = iconButton(Icons.COLLAPSE, "Collapse projects");
        collapse.setOnAction(e -> st.toggleLibrary());
        Label head = new Label("RECENT");
        head.getStyleClass().addAll("t-column-header", "muted");
        head.setPadding(new Insets(12, 16, 4, 16));
        var scroll = Shell.scroller(recent);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        list.getChildren().addAll(Shell.header("Projects", collapse), new VBox(), head, scroll);
        list.getStyleClass().addAll("column", "border-right");
        getChildren().addAll(rail, list);
        sceneProperty().addListener((o, a, scene) -> {
            if (scene != null) scene.widthProperty().addListener((oo, w0, w) -> { narrow = w.doubleValue() < FORCE_RAIL_BELOW; refresh(); });
        });
    }

    void refresh() {
        boolean open = st.libraryOpen() && !narrow, nothing = st.images().a() == null;
        save.setDisable(nothing);
        rail.setVisible(!open);
        list.setVisible(open);
        double w = open ? Tokens.COL_LIBRARY : Tokens.COL_RAIL;
        setMinWidth(w);
        setPrefWidth(w);
        setMaxWidth(w);
        if (!open) return;
        Path at = st.projectPath();
        // While the open project has never been saved, it is the New project row.
        // New and Open are redrawn; Save stays the same node, so it keeps the focus.
        VBox top = (VBox) list.getChildren().get(1);
        if (top.getChildren().isEmpty()) top.getChildren().addAll(new VBox(), new VBox(), saveRow);
        top.getChildren().set(0, row("New project", "Start an empty one", null, at == null, null, st::newProject));
        top.getChildren().set(1, row("Open project…", "A .scproj file", null, false, null, st::openProject));
        saveRow.setDisable(nothing);
        recent.getChildren().clear();
        if (st.recent().isEmpty()) {
            Label none = new Label("No saved projects yet.");
            none.getStyleClass().addAll("t-caption", "muted");
            none.setPadding(new Insets(8, 16, 8, 16));
            recent.getChildren().add(none);
        }
        for (RecentProject r : st.recent())
            recent.getChildren().add(row(r.name(), DATE.format(Instant.ofEpochMilli(r.savedAt())), r.thumb(), at != null && r.path().equals(at.toString()), r.path(),
                    () -> st.openRecent(Path.of(r.path()))));
    }

    private Node row(String name, String meta, String thumb, boolean selected, String title, Runnable go) {
        ImageView img = new ImageView(thumb == null ? null : thumbs.computeIfAbsent(thumb, t -> new Image(t)));
        img.setFitWidth(32);
        img.setFitHeight(32);
        img.setPreserveRatio(true);
        StackPane box = new StackPane(img);
        box.getStyleClass().add("thumb");
        box.setMinSize(32, 32);
        box.setMaxSize(32, 32);
        Label n = new Label(name), m = new Label(meta);
        m.getStyleClass().addAll("t-caption", "muted");
        VBox text = new VBox(1, n, m);
        text.setMinWidth(0);
        HBox row = new HBox(8, box, text, grow());
        row.getStyleClass().add("layer-row");
        if (selected) row.getStyleClass().add("selected-a");
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(0, 12, 0, 12));
        row.setMinHeight(44);
        row.setFocusTraversable(true);
        if (title != null) Tooltip.install(row, Controls.tip(title));
        row.setOnMouseClicked(e -> go.run());
        row.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.ENTER || e.getCode() == KeyCode.SPACE) { go.run(); e.consume(); } });
        return row;
    }
}
