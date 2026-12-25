package com.portablecreator.stratumchroma.app;

import javafx.geometry.Bounds;
import javafx.scene.shape.SVGPath;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class IconsTest {
    /** The ToolStrip's glyphs (#76) parse and stay on the 16 x 16 grid. */
    @Test
    void toolGlyphsFitTheGrid() {
        Map<String, String> tools = Map.ofEntries(
                Map.entry("HAND", Icons.HAND), Map.entry("BRUSH", Icons.BRUSH), Map.entry("ERASER", Icons.ERASER),
                Map.entry("PICKER", Icons.PICKER), Map.entry("BUCKET", Icons.BUCKET), Map.entry("WAND", Icons.WAND),
                Map.entry("SELECT_RECT", Icons.SELECT_RECT), Map.entry("SELECT_ELLIPSE", Icons.SELECT_ELLIPSE),
                Map.entry("LASSO", Icons.LASSO), Map.entry("MOVE", Icons.MOVE), Map.entry("SWAP", Icons.SWAP));
        tools.forEach((name, path) -> {
            SVGPath p = new SVGPath();
            p.setContent(path);
            Bounds b = p.getLayoutBounds(); // geometry only: no stroke width
            assertTrue(b.getWidth() > 6 && b.getHeight() > 6, name + " is empty or tiny: " + b);
            assertTrue(b.getMinX() >= 0.5 && b.getMinY() >= 0.5 && b.getMaxX() <= 15.5 && b.getMaxY() <= 15.5, name + " leaves the grid: " + b);
        });
    }
}
