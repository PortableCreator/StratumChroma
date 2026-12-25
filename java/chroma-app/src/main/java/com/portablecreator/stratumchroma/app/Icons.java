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

    // The image editor's ToolStrip (#76, design/components/ToolStrip), in the strip's order.
    public static final String HAND = "M5 9V4.5a1 1 0 0 1 2 0V8M7 8V3.5a1 1 0 0 1 2 0V8M9 8V4.5a1 1 0 0 1 2 0V8M11 8V6a1 1 0 0 1 2 0v3.5A4.5 4.5 0 0 1 8.5 14H8c-1.5 0-2.4-.6-3.2-1.7L2.6 9.4a1 1 0 0 1 1.6-1.2L5 9";
    public static final String BRUSH = "M13.5 2.5 8.5 7.5M6.5 7.5l2 2M6.5 7.5c-1.7 0-3 1.3-3 3 0 1.2-.6 2.2-1.5 3h3c1.9 0 3.5-1.6 3.5-3.5";
    public static final String ERASER = "M9 2.5l4.5 4.5-6.5 6.5H4.5l-2-2zM6 5.5l4.5 4.5M7 13.5h6.5";
    public static final String BUCKET = "M7 2.5l5.5 5.5-5 5L2 7.5zM2 7.5h10.5M13.5 10.5s1.5 1.6 1.5 2.5a1.5 1.5 0 0 1-3 0c0-.9 1.5-2.5 1.5-2.5";
    public static final String PICKER = EYEDROPPER;
    public static final String SELECT_RECT = "M2.5 2.5h3M7.5 2.5h1M10.5 2.5h3v3M13.5 7.5v1M13.5 10.5v3h-3M8.5 13.5h-1M5.5 13.5h-3v-3M2.5 8.5v-1M2.5 5.5v-3";
    public static final String SELECT_ELLIPSE = "M13.4 8.8A5.5 5.5 0 0 1 12.4 11.3M11.3 12.4A5.5 5.5 0 0 1 8.8 13.4M7.2 13.4A5.5 5.5 0 0 1 4.7 12.4M3.6 11.3A5.5 5.5 0 0 1 2.6 8.8M2.6 7.2A5.5 5.5 0 0 1 3.6 4.7M4.7 3.6A5.5 5.5 0 0 1 7.2 2.6M8.8 2.6A5.5 5.5 0 0 1 11.3 3.6M12.4 4.7A5.5 5.5 0 0 1 13.4 7.2";
    public static final String LASSO = "M8 2.5c3.3 0 6 1.6 6 3.5S11.3 9.5 8 9.5 2 7.9 2 6s2.7-3.5 6-3.5zM5 9c-.8.6-1.2 1.3-1 2 .3 1 1.5 1 1.8 2l-.3 1.5";
    public static final String WAND = "M2.5 13.5 10 6M8.5 4.5l3 3M12.5 1.5v3M11 3h3M5 2v2M4 3h2";
    public static final String MOVE = "M8 1.5v13M1.5 8h13M6 3.5l2-2 2 2M6 12.5l2 2 2-2M3.5 6l-2 2 2 2M12.5 6l2 2-2 2";
    /** Swap the primary and secondary paint colors (X). */
    public static final String SWAP = "M3 6.5a4 4 0 0 1 4-4h3M8.5 1l1.5 1.5L8.5 4M13 9.5a4 4 0 0 1-4 4H6M7.5 12l-1.5 1.5L7.5 15";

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
