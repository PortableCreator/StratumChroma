package com.portablecreator.stratumchroma.app;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.ImagePattern;

/**
 * The window's shared parts (#150, design/README.md "Layout"): the title bar, column headers, icon
 * buttons, segmented controls and the checker. The columns themselves are the Workbench's.
 * Measurements are the canvas's (artboard 1, 1440 x 900), through Tokens.
 */
public final class Shell {
    private Shell() {}

    /** The title bar's content: name, project, then Settings, Undo and Redo (the caption buttons are the OS's). */
    public static HBox titleBar(String project) {
        Label name = new Label("StratumChroma");
        name.getStyleClass().add("t-button");
        Label proj = new Label("— " + project);
        proj.getStyleClass().add("muted");
        proj.setId("project-title");
        Button undo = iconButton(Icons.UNDO, "Undo (Ctrl+Z)"), redo = iconButton(Icons.REDO, "Redo (Ctrl+Y)");
        undo.setId("undo");
        redo.setId("redo");
        Button settings = iconButton(Icons.SETTINGS, "Settings");
        settings.setId("settings");
        HBox history = Tour.target(new HBox(12, undo, redo), "history");
        history.setAlignment(Pos.CENTER);
        HBox bar = new HBox(12, name, proj, grow(), settings, history);
        bar.getStyleClass().add("title-bar");
        bar.setFillHeight(false);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setMinHeight(Tokens.TITLEBAR_H);
        bar.setPrefHeight(Tokens.TITLEBAR_H);
        return bar;
    }

    // ---- parts ----

    /** A column header: 40px, uppercase column-header text, then its controls. */
    /** A group's heading inside a column (Shape, Size, Transform). */
    static Label colhead(String s) {
        Label l = new Label(s.toUpperCase());
        l.getStyleClass().addAll("t-column-header", "muted");
        return l;
    }

    static HBox header(String title, Node... right) {
        Label t = new Label(title.toUpperCase());
        t.getStyleClass().addAll("t-column-header", "muted");
        HBox h = new HBox(8, t);
        boolean spaced = java.util.Arrays.stream(right).anyMatch(n -> n.getStyleClass().contains("grow"));
        if (right.length > 0 && !spaced) h.getChildren().add(grow());
        h.getChildren().addAll(right);
        h.setFillHeight(false);
        h.getStyleClass().add("column-header");
        h.setAlignment(Pos.CENTER_LEFT);
        h.setPadding(new Insets(0, 8, 0, 16));
        h.setMinHeight(40);
        h.setPrefHeight(40);
        return h;
    }

    static Button iconButton(String glyph, String label) {
        Button b = new Button(null, Icons.of(glyph));
        b.getStyleClass().add("icon-button");
        b.setAccessibleText(label);
        b.setTooltip(Controls.tip(label));
        return b;
    }

    static HBox segmented(boolean small, String... options) {
        ToggleGroup g = new ToggleGroup();
        HBox box = new HBox(0);
        box.getStyleClass().addAll("segmented", small ? "small" : "wide");
        for (String o : options) {
            ToggleButton t = new ToggleButton(o);
            t.setToggleGroup(g);
            if (!small) { t.setMaxWidth(Double.MAX_VALUE); HBox.setHgrow(t, Priority.ALWAYS); }
            box.getChildren().add(t);
        }
        g.selectToggle(g.getToggles().get(0));
        return box;
    }

    /** A pane on the transparency checker (24px squares of canvas and checker). */
    static StackPane checker(Node... children) {
        StackPane p = new StackPane(children);
        p.getStyleClass().add("checker");
        p.setBackground(new Background(new BackgroundFill(new ImagePattern(checkerTile(), 0, 0, 24, 24, false), new CornerRadii(Tokens.RADIUS_LG), null)));
        return p;
    }

    private static WritableImage checkerTile() {
        // The token colors, dark theme; shortcut: the light theme's checker follows when theming lands (#164 3d).
        Color canvas = Color.web("#0c0d0f"), square = Color.web("#1a1c20");
        WritableImage img = new WritableImage(24, 24);
        for (int y = 0; y < 24; y++) for (int x = 0; x < 24; x++) img.getPixelWriter().setColor(x, y, (x < 12) == (y < 12) ? square : canvas);
        return img;
    }

    static ScrollPane scroller(Node content) {
        ScrollPane s = new ScrollPane(content);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        s.getStyleClass().add("column-scroll");
        return s;
    }

    static Label label(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.getStyleClass().add("muted");
        return l;
    }

    static Region grow() {
        Region r = new Region();
        r.getStyleClass().add("grow");
        HBox.setHgrow(r, Priority.ALWAYS);
        VBox.setVgrow(r, Priority.ALWAYS);
        return r;
    }

    static <T extends javafx.scene.control.Control> T disabled(T c) {
        c.setDisable(true);
        return c;
    }
}
