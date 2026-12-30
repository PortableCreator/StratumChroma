package com.portablecreator.stratumchroma.core;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of src/core/types.ts. Field names are the TypeScript ones, so a project file and the golden
 * fixtures map onto these records directly. Conventions for the whole port: a Java primitive array is
 * a JavaScript typed array (byte[] for Uint8Array / Uint8ClampedArray, int[] for Int32Array /
 * Uint32Array, float[] Float32Array, double[] Float64Array); a List is a plain JavaScript array; an
 * optional TypeScript field ({@code x?: T}) is null when absent and left out of the JSON.
 */
public final class Types {
    private Types() {}

    public record RGB(int r, int g, int b) {}

    /** Raw decoded pixels, RGBA, 8 bits per channel; data.length = width * height * 4. */
    public record RawImage(int width, int height, byte[] data) {}

    public record PaletteEntry(
            int index, RGB rgb, String hex, double coverage, int slot, boolean overridden, String center,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean base,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> members) {}

    public record DepthBand(int colorIndex, int startLayer, double startMm, int layers, double thicknessMm) {}

    public record LayerPlan(double layerHeight, double baseThickness, int baseLayers, List<DepthBand> bands, int totalLayers, double totalMm, List<String> swaps) {}

    public record DepthSettings(boolean enabled, double baseThickness, double layerHeight, List<Integer> order, List<Integer> bandLayers) {}

    public record Transform(double xMm, double yMm, double scale, double rotationDeg) {}

    public static final Transform IDENTITY_TRANSFORM = new Transform(0, 0, 1, 0);

    public record Cleanup(double contrast, double noise, String noiseMethod, double sharpen, double regions, double smoothing,
                          double straighten, double detail, double lineWidth, List<String> transparent, boolean backgroundOnly) {}

    public static final Cleanup DEFAULT_CLEANUP = new Cleanup(0, 0, "bilateral", 0, 0, 50, 0, 50, 0, List.of(), false);

    /** One added image (#74): B is added[0]. placement: none | merge | back; mirror: none | horizontal | vertical. */
    public record AddedImage(String id, String placement, String mirror, double mergeOpacity, Transform transform, Cleanup cleanup) {}

    public static final AddedImage DEFAULT_ADDED = new AddedImage("", "merge", "horizontal", 100, IDENTITY_TRANSFORM, DEFAULT_CLEANUP);

    /** How many images may be added besides A (#74): letters A to H.
     *  shortcut: a fixed cap, as each image is held decoded; measure memory before raising it. */
    public static final int MAX_ADDED = 7;

    public record Hole(boolean enabled, double diameterMm, double insetMm, String edge) {}

    /** kind: image | rect | rounded-rect | circle | hexagon | tag; fit: cover | contain. */
    public record ShapeSettings(String kind, double cornerMm, String fit, String baseHex, Transform transform, Hole hole) {}

    public record SizeSettings(double widthMm, double heightMm, boolean linked, double slabMm) {}

    /** colorIndex null follows the highest-coverage color. */
    public record BackingSettings(boolean enabled, Integer colorIndex, double thicknessMm) {}

    public record Guides(List<Double> xs, List<Double> ys) {}

    public record Settings(
            String mode, List<String> transparent, boolean backgroundOnly, int maxColors, List<Integer> removedColors,
            double mergeDE, double contrast, double noise, String noiseMethod, double sharpen, double regions,
            double smoothing, double straighten, double detail, double lineWidth, List<AddedImage> added,
            DepthSettings depth, SizeSettings size, ShapeSettings shape, BackingSettings backing, int resolution, Guides guides) {}

    /** Indexed color map over the working grid. 255 = no material (alpha hole). */
    public static final int NO_MATERIAL = 255;

    public record BoundsMm(double x, double y, double z) {}

    /**
     * Where `id` goes in the layer list when dropped above row `over` ('a' is the base's row, just above
     * it is index 0), or null when it would not move.
     */
    public static Integer dropIndex(List<String> order, String id, String over) {
        int from = order.indexOf(id);
        if (from < 0) return null;
        int j = over.equals("a") ? -1 : order.indexOf(over);
        if (!over.equals("a") && j < 0) return null;
        int to = from <= j ? j : j + 1;
        return to == from ? null : to;
    }

    private static final Pattern LAYER_ID = Pattern.compile("^L(\\d+)$");

    /** An added image's letter, from its id (#79): L1 is B, L2 is C, ... */
    public static String letterOfId(String id) {
        Matcher n = LAYER_ID.matcher(id);
        // Number() of a long digit run is a huge double, never <= 25; parse as double the same way.
        return n.find() && Double.parseDouble(n.group(1)) <= 25 ? String.valueOf((char) (65 + Integer.parseInt(n.group(1)))) : "?";
    }

    /** The added image `key` names: 'b' is the first, else by id. */
    public static AddedImage layerOf(Settings s, String key) {
        if (key.equals("b")) return s.added().isEmpty() ? null : s.added().get(0);
        for (AddedImage e : s.added()) if (e.id().equals(key)) return e;
        return null;
    }

    public static Cleanup cleanupOf(Settings s, String side) {
        if (side.equals("a"))
            return new Cleanup(s.contrast(), s.noise(), s.noiseMethod(), s.sharpen(), s.regions(), s.smoothing(), s.straighten(), s.detail(), s.lineWidth(), s.transparent(), s.backgroundOnly());
        return Objects.requireNonNullElse(layerOf(s, side), DEFAULT_ADDED).cleanup();
    }

    /** Added image `i`, or the defaults while there is none. */
    public static AddedImage addedOf(Settings s, int i) {
        return i >= 0 && i < s.added().size() ? s.added().get(i) : DEFAULT_ADDED;
    }

    public static AddedImage addedOf(Settings s) { return addedOf(s, 0); }

    /** A layer id not in `taken` (#74): the lowest free L<n>. */
    public static String newLayerId(Iterable<String> taken) {
        java.util.Set<String> used = new java.util.HashSet<>();
        taken.forEach(used::add);
        for (int n = 1; ; n++) if (!used.contains("L" + n)) return "L" + n;
    }

    /** Each added image's placement as asked, with one back face (#74): a 'back' after the first is merged. */
    public static List<String> askedPlacements(Settings s) {
        boolean back = false;
        List<String> out = new ArrayList<>();
        for (AddedImage e : s.added()) {
            if (!e.placement().equals("back")) out.add(e.placement());
            else if (back) out.add("merge");
            else { back = true; out.add("back"); }
        }
        return out;
    }

    // 3D model is the default mode in the Java build (SVG is the newer, less used output; Electron defaults to SVG).
    public static final Settings DEFAULT_SETTINGS = new Settings(
            "3d", List.of(), false, 6, List.of(), 8, 0, 0, "bilateral", 0, 0, 50, 0, 50, 0, List.of(),
            new DepthSettings(false, 0.48, 0.08, List.of(), List.of()),
            new SizeSettings(80, 50, true, 2.4),
            new ShapeSettings("image", 6, "contain", "#FFFFFF", IDENTITY_TRANSFORM, new Hole(false, 4, 6, "left")),
            new BackingSettings(true, null, 1.2), 1024, new Guides(List.of(), List.of()));
}
