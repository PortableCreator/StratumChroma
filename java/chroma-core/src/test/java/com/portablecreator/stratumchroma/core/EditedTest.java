package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Pipeline.Originals;
import com.portablecreator.stratumchroma.core.Pipeline.PipelineInput;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.core.Types.Settings;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An edited copy is matched against the palette chosen from the original (#76 E1). */
class EditedTest {
    static final int W = 64;
    static final RGB WHITE = new RGB(255, 255, 255), NAVY = new RGB(30, 40, 120), RED = new RGB(200, 30, 30), GREEN = new RGB(30, 200, 30);
    /** Grid cells per source pixel at resolution 128. */
    static final int S = 2;

    @BeforeAll
    static void load() { Cv.load(); }

    /** White, a navy square 8..56, a red square 24..40 in it. */
    static RawImage original() {
        RawImage img = new RawImage(W, W, new byte[W * W * 4]);
        fill(img, 0, 0, W, W, WHITE);
        fill(img, 8, 8, 56, 56, NAVY);
        fill(img, 24, 24, 40, 40, RED);
        return img;
    }

    static RawImage copy(RawImage img) { return new RawImage(img.width(), img.height(), img.data().clone()); }

    static void fill(RawImage img, int x0, int y0, int x1, int y1, RGB c) {
        for (int y = y0; y < y1; y++)
            for (int x = x0; x < x1; x++) {
                int p = (y * img.width() + x) * 4;
                img.data()[p] = (byte) c.r(); img.data()[p + 1] = (byte) c.g(); img.data()[p + 2] = (byte) c.b(); img.data()[p + 3] = (byte) 255;
            }
    }

    static RGB rgb(String hex) { return Color.parseHex(hex); }

    static Settings settings(int maxColors, List<Integer> removed, List<String> transparent, boolean backgroundOnly, double contrast) {
        return settings(maxColors, removed, transparent, backgroundOnly, contrast, List.of());
    }

    static Settings settings(int maxColors, List<Integer> removed, List<String> transparent, boolean backgroundOnly, double contrast,
                             List<AddedImage> added) {
        Settings d = Types.DEFAULT_SETTINGS;
        return new Settings(d.mode(), transparent, backgroundOnly, maxColors, removed, d.mergeDE(), contrast, d.noise(), d.noiseMethod(),
                d.sharpen(), d.regions(), d.smoothing(), d.straighten(), d.detail(), d.lineWidth(), added, d.depth(), d.size(), d.shape(),
                d.backing(), 128, d.guides());
    }

    /** Layer L1 at `placement`, on A's canvas so it registers with A. */
    static List<AddedImage> layer(String placement) {
        return List.of(new AddedImage("L1", placement, "horizontal", 100, Types.IDENTITY_TRANSFORM, Types.DEFAULT_CLEANUP));
    }

    static ImageResult runLayer(RawImage a, RawImage l1, Originals unedited, Settings s) {
        Map<String, RawImage> added = new LinkedHashMap<>();
        added.put("L1", l1);
        PipelineInput in = new PipelineInput(a, added, null, s);
        in.unedited = unedited;
        return Pipeline.runImageStage(in);
    }

    static ImageResult run(RawImage a, RawImage unedited, Settings s, Map<Integer, String> overrides) {
        PipelineInput in = new PipelineInput(a, new LinkedHashMap<>(), null, s);
        in.overrides = overrides;
        if (unedited != null) in.unedited = new Originals(unedited, new LinkedHashMap<>());
        return Pipeline.runImageStage(in);
    }

    static ImageResult run(RawImage a, RawImage unedited, Settings s) { return run(a, unedited, s, Map.of()); }

    /** The cluster id of the palette row printing `c`. */
    static int idOf(ImageResult r, RGB c) {
        for (PaletteEntry p : r.palette) if (rgb(p.center()).equals(c)) return p.index();
        throw new AssertionError("no row prints " + c + ": " + r.palette);
    }

    /** Every grid cell inside source block x0..x1, y0..y1, two cells in from its edge. */
    static List<Integer> cells(ImageResult r, int x0, int y0, int x1, int y1) {
        List<Integer> out = new ArrayList<>();
        for (int y = y0 * S + 2; y < y1 * S - 2; y++)
            for (int x = x0 * S + 2; x < x1 * S - 2; x++) out.add(r.faceA.index()[y * r.faceA.width() + x] & 0xff);
        return out;
    }

    static void allAre(List<Integer> cells, int id, String what) {
        for (int c : cells) assertEquals(id, c, what);
    }

    static void samePalette(ImageResult want, ImageResult got) {
        assertEquals(want.clusters, got.clusters, "clusters");
        assertEquals(want.printed, got.printed, "printed");
        assertEquals(want.palette.size(), got.palette.size(), "rows");
        for (int i = 0; i < want.palette.size(); i++) {
            PaletteEntry w = want.palette.get(i), g = got.palette.get(i);
            assertEquals(w.index(), g.index(), "id of row " + i);
            assertEquals(w.center(), g.center(), "center of row " + i);
            assertEquals(w.hex(), g.hex(), "hex of row " + i);
            assertEquals(w.slot(), g.slot(), "T number of row " + i);
        }
    }

    @Test
    void anUneditedCopyRunsAsTheOriginal() {
        RawImage a = original();
        ImageResult plain = run(a, null, settings(3, List.of(), List.of(), false, 0));
        ImageResult same = run(copy(a), a, settings(3, List.of(), List.of(), false, 0));
        samePalette(plain, same);
        assertArrayEquals(plain.faceA.index(), same.faceA.index());
    }

    @Test
    void paintingARowsColorMakesThatRow() {
        RawImage a = original();
        Settings s = settings(3, List.of(), List.of(), false, 0);
        ImageResult plain = run(a, null, s);
        assertEquals(3, plain.palette.size());
        RawImage edited = copy(a);
        fill(edited, 12, 12, 20, 20, RED);
        fill(edited, 0, 0, 8, 8, RED);
        ImageResult r = run(edited, a, s);
        samePalette(plain, r);
        allAre(cells(r, 12, 12, 20, 20), idOf(r, RED), "red painted on navy");
        allAre(cells(r, 0, 0, 8, 8), idOf(r, RED), "red painted on white");
    }

    @Test
    void aNewColorIsMatchedNotClustered() {
        RawImage a = original();
        Settings s = settings(3, List.of(), List.of(), false, 0);
        ImageResult plain = run(a, null, s);
        RawImage edited = copy(a);
        fill(edited, 0, 0, W, 8, GREEN);
        ImageResult r = run(edited, a, s);
        assertEquals(plain.clusters, r.clusters, "green chooses no cluster");
        assertEquals(plain.printed, r.printed);
        // Without the original, green takes a cluster of its own.
        assertNotEquals(plain.clusters, run(edited, null, s).clusters);
    }

    @Test
    void removalsAndOverridesApplyInPaintedAreas() {
        RawImage a = original();
        ImageResult plain = run(a, null, settings(3, List.of(), List.of(), false, 0));
        int red = idOf(plain, RED), navy = idOf(plain, NAVY);
        RawImage edited = copy(a);
        fill(edited, 12, 12, 20, 20, RED);

        ImageResult removed = run(edited, a, settings(3, List.of(red), List.of(), false, 0));
        assertEquals(plain.clusters, removed.clusters);
        allAre(cells(removed, 12, 12, 20, 20), navy, "a removed color painted on navy folds into navy");

        ImageResult over = run(edited, a, settings(3, List.of(), List.of(), false, 0), Map.of(red, "#00FF00"));
        allAre(cells(over, 12, 12, 20, 20), red, "painted red is still red's id");
        PaletteEntry row = over.palette.stream().filter(p -> p.index() == red).findFirst().orElseThrow();
        assertTrue(row.overridden());
        assertEquals("#00ff00", row.hex());
    }

    @Test
    void transparentKeysClearPaintedAreas() {
        RawImage a = original();
        ImageResult plain = run(a, null, settings(3, List.of(), List.of(), false, 0));
        String redKey = plain.palette.stream().filter(p -> rgb(p.center()).equals(RED)).findFirst().orElseThrow().center();
        RawImage edited = copy(a);
        fill(edited, 12, 12, 20, 20, RED);
        fill(edited, 0, 0, 8, 8, RED);

        ImageResult all = run(edited, a, settings(3, List.of(), List.of(redKey), false, 0));
        assertEquals(plain.clusters, all.clusters);
        allAre(cells(all, 12, 12, 20, 20), Types.NO_MATERIAL, "keyed paint inside navy goes clear");
        allAre(cells(all, 24, 24, 40, 40), Types.NO_MATERIAL, "the original red goes clear");

        // Background only: the corner block touches the border, the block inside navy does not.
        ImageResult bg = run(edited, a, settings(3, List.of(), List.of(redKey), true, 0));
        allAre(cells(bg, 12, 12, 20, 20), idOf(plain, RED), "enclosed paint stays");
        allAre(cells(bg, 24, 24, 40, 40), idOf(plain, RED), "enclosed red stays");
        allAre(cells(bg, 0, 0, 8, 8), Types.NO_MATERIAL, "paint reaching the border goes clear");
    }

    @Test
    void aRemovedColorBesideAnErasedAreaFoldsIntoItsNeighbour() {
        RawImage a = original();
        ImageResult plain = run(a, null, settings(3, List.of(), List.of(), false, 0));
        int navy = idOf(plain, NAVY), red = idOf(plain, RED);
        RawImage edited = copy(a);
        // Erase the navy above and beside the red square, keeping the navy below it; white stays at the border,
        // so A's box is unchanged. Were the erased cells counted as keyed (originals = the unedited image), red
        // would border them more than navy and go clear.
        for (int y = 8; y < 40; y++)
            for (int x = 8; x < 56; x++)
                if (x < 24 || x >= 40 || y < 24 || y >= 40) edited.data()[(y * W + x) * 4 + 3] = 0;
        ImageResult r = run(edited, a, settings(3, List.of(red), List.of(), false, 0));
        allAre(cells(r, 24, 24, 40, 40), navy, "removed red folds into navy, it does not go clear");
    }

    @Test
    void anEditedMergedLayerKeepsTheOriginalsPalette() {
        RawImage a = original(), l1 = original();
        Settings s = settings(4, List.of(), List.of(), false, 0, layer("merge"));
        ImageResult plain = runLayer(a, l1, null, s);
        RawImage edited = copy(l1);
        fill(edited, 0, 0, W, 8, GREEN);
        samePalette(plain, runLayer(a, edited, new Originals(null, Map.of("L1", l1)), s));
        assertNotEquals(plain.clusters, runLayer(a, edited, null, s).clusters, "without the original, green takes a cluster");
    }

    @Test
    void movingAnEditedLayerMovesItsEdits() {
        RawImage a = original(), l1 = original(), edited = copy(l1);
        fill(edited, 0, 0, 8, 8, RED);
        Originals unedited = new Originals(null, Map.of("L1", l1));
        ImageResult still = runLayer(a, edited, unedited, settings(4, List.of(), List.of(), false, 0, layer("merge")));
        int red = idOf(still, RED);
        allAre(cells(still, 0, 0, 8, 8), red, "the painted corner prints red");
        // A quarter of the face to the right: the paint goes with the layer, A's white shows where it was.
        double quarter = Types.DEFAULT_SETTINGS.size().widthMm() / 4;
        List<AddedImage> moved = List.of(new AddedImage("L1", "merge", "horizontal", 100, new Types.Transform(quarter, 0, 1, 0), Types.DEFAULT_CLEANUP));
        ImageResult r = runLayer(a, edited, unedited, settings(4, List.of(), List.of(), false, 0, moved));
        allAre(cells(r, W / 4, 0, W / 4 + 8, 8), red, "the painted corner moved with its layer");
        assertTrue(!cells(r, 0, 0, 8, 8).contains(red), "and left where it was");
    }

    @Test
    void anEditedABesideAnUnplacedLayerKeepsTheOriginalsPalette() {
        RawImage a = original(), l1 = original();
        Settings s = settings(4, List.of(), List.of(), false, 0, layer("none"));
        ImageResult plain = runLayer(a, l1, null, s);
        RawImage edited = copy(a);
        fill(edited, 0, 0, W, 8, GREEN);
        // The unplaced branch reruns on raw.copy(), which must carry `unedited`.
        samePalette(plain, runLayer(edited, l1, new Originals(a, Map.of()), s));
        assertNotEquals(plain.clusters, runLayer(edited, l1, null, s).clusters, "without the original, green takes a cluster");
    }

    /**
     * Local contrast lifts the edited copy on its own (CLAHE per tile) and matches it against the original's
     * lifted clusters. Measured: on these well-apart colors the clusters are lifted (navy 30,40,120 to 43,48,130)
     * yet paint in a row's printed color still lands on that row, on navy, on white and in a full-width strip.
     * Close shades may not: the lift of the painted tile can carry a flat color nearer a neighbouring cluster.
     */
    @Test
    void localContrastStillMatchesPaintOnApartColors() {
        RawImage a = original();
        Settings s = settings(3, List.of(), List.of(), false, 100);
        ImageResult plain = run(a, null, s);
        assertNotEquals(plain.clusters, plain.printed, "the lift moves the clusters off the printed colors");
        RawImage edited = copy(a);
        fill(edited, 12, 12, 20, 20, RED);
        fill(edited, 0, 0, 8, 8, RED);
        fill(edited, 0, 56, W, W, NAVY);
        ImageResult r = run(edited, a, s);
        samePalette(plain, r);
        allAre(cells(r, 12, 12, 20, 20), idOf(r, RED), "red on navy");
        allAre(cells(r, 0, 0, 8, 8), idOf(r, RED), "red on white");
        allAre(cells(r, 0, 56, W, W), idOf(r, NAVY), "navy strip on white");
    }
}
