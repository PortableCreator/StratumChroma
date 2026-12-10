package com.portablecreator.stratumchroma.app;

import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.shape.SVGPath;

/**
 * The 16 x 16 stroke glyphs of the #150 canvas, drawn in the text color (design/README.md,
 * Iconography). Kept as paths, not a font, so they look the same on every OS.
 */
public final class Icons {
    private Icons() {}

    public static final String EXPAND = "M3 2v12M7 5l3 3-3 3";
    public static final String NEW = "M8 3v10M3 8h10";
    public static final String OPEN = "M2 4h4l1.5 1.5H14V13H2z";
    public static final String SAVE = "M3 2.5h8l2 2v9H3zM5.5 2.5v3h5v-3M5 13.5v-4h6v4";
    public static final String SETTINGS = "M8 5.5a2.5 2.5 0 1 1 0 5a2.5 2.5 0 1 1 0-5M8 1.5v2M8 12.5v2M1.5 8h2M12.5 8h2M3.4 3.4l1.4 1.4M11.2 11.2l1.4 1.4M3.4 12.6l1.4-1.4M11.2 4.8l1.4-1.4";
    public static final String UNDO = "M5 4 2 7l3 3M2 7h8a4 4 0 0 1 0 8H8";
    public static final String REDO = "M11 4l3 3-3 3M14 7H6a4 4 0 0 0 0 8h2";
    public static final String ADD_IMAGE = "M8 2v8M4.5 6.5 8 10l3.5-3.5M3 13h10";
    public static final String TO_FRONT = "M3 3h10M8 13V6M5 9l3-3 3 3";
    public static final String TO_BACK = "M3 13h10M8 3v7M5 7l3 3 3-3";
    public static final String PRIMARY = "M8 2l1.8 3.8 4.2.5-3.1 2.9.8 4.1L8 11.3 4.3 13.3l.8-4.1L2 6.3l4.2-.5z";
    public static final String REMOVE = "M3 4h10M6 4V2.5h4V4M4.5 4l.7 9.5h5.6l.7-9.5";
    public static final String EDIT = "M10.5 2.5l3 3L6 13H3v-3z";
    public static final String EYE = "M1.5 8S4 3.5 8 3.5 14.5 8 14.5 8 12 12.5 8 12.5 1.5 8 1.5 8zM8 6a2 2 0 1 1 0 4a2 2 0 1 1 0-4";
    public static final String EYE_OFF = "M1.5 8S4 3.5 8 3.5 14.5 8 14.5 8 12 12.5 8 12.5 1.5 8 1.5 8zM2.5 2.5l11 11";
    public static final String RESET = "M3 8a5 5 0 1 0 1.5-3.5M3 2.5v3h3";
    public static final String EYEDROPPER = "M10.5 2.5l3 3-1.5 1.5-3-3zM9 4l3 3-6.5 6.5H2.5v-3z";
    public static final String CLEAR = "M2.5 2.5h11v11h-11zM2.5 13.5l11-11";
    public static final String LINK = "M6.5 9.5l3-3M7 4.5l1-1a2.8 2.8 0 0 1 4 4l-1 1M9 11.5l-1 1a2.8 2.8 0 0 1-4-4l1-1";
    public static final String COLLAPSE = "M13 2v12M9 5L6 8l3 3";
    public static final String HELP = "M8 1.5a6.5 6.5 0 1 1 0 13a6.5 6.5 0 1 1 0-13M6.2 6.2a1.9 1.9 0 1 1 2.6 1.8c-.5.2-.8.6-.8 1.1v.4M8 11.2v.3";
    public static final String MODEL = "M8 1.5 14 5v6l-6 3.5L2 11V5zM2 5l6 3.5L14 5M8 8.5v6";

    /** A 16 x 16 glyph; its stroke follows the enclosing style (.icon). */
    public static Node of(String path) {
        SVGPath p = new SVGPath();
        p.setContent(path);
        p.getStyleClass().add("icon");
        Group g = new Group(p);
        g.setManaged(true);
        return g;
    }
}
