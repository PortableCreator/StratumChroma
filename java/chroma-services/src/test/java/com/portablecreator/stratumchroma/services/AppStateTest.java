package com.portablecreator.stratumchroma.services;

import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.core.Types.Settings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class AppStateTest {
    @TempDir Path dir;

    private Rig rig() { return new Rig(dir.resolve("userData")); }

    private static int nonBaseIndex(AppState app, int nth) {
        return app.result().palette.stream().filter(p -> !Boolean.TRUE.equals(p.base())).toList().get(nth).index();
    }

    @Test
    void loadSetsMaxColorsOutsideUndo() {
        Rig r = rig().withA();
        AppState app = r.app;
        assertNotNull(app.result());
        assertEquals(app.settings().maxColors(), app.autoColors());
        assertTrue(app.past().isEmpty(), "the load's suggestion is not an undo step");
    }

    @Test
    void anEditBeforeTheSuggestionWins() {
        Rig r = rig();
        AppState app = r.app;
        app.importFromBytes(Rig.A, "a.png", null);
        app.patchSettings("maxColors", 9);
        r.settle();
        assertEquals(9, app.settings().maxColors());
        assertNull(app.autoColors());
    }

    @Test
    void undoRedoGroupsBursts() {
        Rig r = rig().withA();
        AppState app = r.app;
        int start = app.settings().maxColors();
        app.patchSettings("maxColors", 3);
        app.patchSettings("maxColors", 4); // within UNDO_BURST_MS: the same step
        r.pause();
        app.patchSettings("detail", 20.0);
        assertEquals(2, app.past().size());
        app.undo();
        assertEquals(50, app.settings().detail());
        assertEquals(4, app.settings().maxColors());
        app.undo();
        assertEquals(start, app.settings().maxColors());
        app.redo();
        assertEquals(4, app.settings().maxColors());
        assertEquals(1, app.future().size());
        r.pause();
        app.patchSettings("smoothing", 10.0);
        assertTrue(app.future().isEmpty(), "a new edit drops the redo steps");
    }

    @Test
    void aNoOpEditIsNotDirty() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        r.dialogs.save = dir.resolve("p.scproj");
        app.saveProject();
        assertFalse(app.isDirty());
        Settings before = app.settings();
        int steps = app.past().size();
        app.patchSettings("maxColors", before.maxColors());
        app.patchSettings("size", before.size());
        app.patchSettings("depth", new Types.DepthSettings(before.depth().enabled(), before.depth().baseThickness(), before.depth().layerHeight(), before.depth().order(), before.depth().bandLayers()));
        assertSame(before, app.settings());
        assertEquals(steps, app.past().size());
        assertFalse(app.isDirty());
        assertFalse(r.clock.pending(), "no run");
    }

    @Test
    void confirmDiscardCancelDiscardAndSave() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        assertTrue(app.isDirty());

        r.dialogs.answer = "cancel";
        app.newProject().join();
        assertNotNull(app.images().a(), "cancel keeps the project");
        assertEquals(List.of("cancel", "discard", "save"), r.dialogs.asked.getLast().actions().stream().map(AppState.Action::id).toList());

        // Save, but the save dialog is cancelled: nothing is discarded.
        r.dialogs.answer = "save";
        r.dialogs.save = null;
        app.newProject().join();
        assertNotNull(app.images().a());

        r.dialogs.save = dir.resolve("kept.scproj");
        app.newProject().join();
        assertTrue(Files.exists(r.dialogs.save));
        assertNull(app.images().a(), "saved, then new");
        assertFalse(app.isDirty());

        r.app.importFromBytes(Rig.A, "a.png", null);
        r.settle();
        r.dialogs.answer = "discard";
        int asked = r.dialogs.asked.size();
        app.newProject().join();
        assertNull(app.images().a());
        assertEquals(asked + 1, r.dialogs.asked.size());

        // Clean: no question.
        app.newProject().join();
        assertEquals(asked + 1, r.dialogs.asked.size());
    }

    @Test
    void oneQuestionAtATime() {
        Rig r = rig();
        CompletableFuture<String> held = new CompletableFuture<>();
        Rig.FakeDialogs dialogs = new Rig.FakeDialogs() {
            @Override public CompletableFuture<String> ask(AppState.Question q) { return held; }
        };
        Prefs none = new Prefs() {
            @Override public String get(String key) { return null; }
            @Override public void put(String key, String value) {}
        };
        AppState app = new AppState(new AppState.Seams(Runnable::run, r.worker, r.helper, r.clock, dialogs, Rig.DECODER, none, dir, "t"));
        // A second ask while one is open is cancelled; the first still gets its answer.
        AppState.Question q = new AppState.Question("t", "b", List.of(new AppState.Action("ok", "OK")));
        CompletableFuture<String> first = app.ask(q);
        assertEquals("cancel", app.ask(q).join());
        held.complete("ok");
        assertEquals("ok", first.join());
        assertNull(app.question());
    }

    @Test
    void placingClearsRemovalsAndOverridesAndRaisesMaxColors() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        assertEquals("none", app.settings().added().getFirst().placement());
        app.patchSettings("maxColors", 3);
        r.settle();
        app.removeColor(nonBaseIndex(app, 0));
        app.overrideColor(nonBaseIndex(app, 1), "#123456");
        r.settle();
        assertFalse(app.settings().removedColors().isEmpty());
        assertFalse(app.overrides().isEmpty());
        r.pause();

        app.setPlacement("merge", b);
        assertTrue(app.settings().removedColors().isEmpty());
        assertTrue(app.overrides().isEmpty());
        r.settle();
        assertTrue(app.settings().maxColors() > 3, "placing B raises Max colors to fit its colors: " + app.settings().maxColors());
        assertEquals(app.settings().maxColors(), app.autoColors());

        // The raise is part of the placing: one undo goes back to before it.
        app.undo();
        assertEquals(3, app.settings().maxColors());
        assertEquals("none", app.settings().added().getFirst().placement());
    }

    @Test
    void theRaiseIsDroppedWhenSomethingChanged() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        app.patchSettings("maxColors", 3);
        r.settle();
        app.setPlacement("merge", b);
        app.patchSettings("detail", 10.0); // before the suggestion lands
        r.settle();
        assertEquals(3, app.settings().maxColors());
    }

    @Test
    void oneBackFace() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB(), c = r.addB();
        app.setPlacement("back", b);
        app.setPlacement("back", c);
        assertEquals("merge", Types.layerOf(app.settings(), b).placement());
        assertEquals("back", Types.layerOf(app.settings(), c).placement());
    }

    @Test
    void opacityIsClampedAndOneUndoStep() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        r.pause();
        app.setOpacity(b, 140);
        assertEquals(100, Types.layerOf(app.settings(), b).mergeOpacity());
        app.setOpacity(b, 40);
        r.pause();
        app.undo();
        assertEquals(100, Types.layerOf(app.settings(), b).mergeOpacity());
    }

    @Test
    void backgroundOnlyEmptiesThatImagesKeysInOneStep() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.toggleTransparent("a", List.of("#e63946"));
        r.pause();
        app.patchCleanup("a", "backgroundOnly", true);
        assertTrue(app.settings().backgroundOnly());
        assertTrue(app.settings().transparent().isEmpty());
        app.undo();
        assertFalse(app.settings().backgroundOnly());
        assertEquals(List.of("#e63946"), app.settings().transparent());

        // A layer's own list, the same way.
        String b = r.addB();
        app.toggleTransparent(b, List.of("#111111"));
        r.pause();
        app.patchCleanup(b, Map.of("backgroundOnly", true, "detail", 10.0));
        assertTrue(Types.cleanupOf(app.settings(), b).transparent().isEmpty());
        assertEquals(10, Types.cleanupOf(app.settings(), b).detail());
        // Setting it to what it is keeps the keys.
        app.toggleTransparent(b, List.of("#111111"));
        app.patchCleanup(b, "backgroundOnly", true);
        assertEquals(List.of("#111111"), Types.cleanupOf(app.settings(), b).transparent());
    }

    @Test
    void toggleTransparentAddsAllOrDropsAll() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.toggleTransparent("a", List.of("#aaaaaa"));
        app.toggleTransparent("a", List.of("#aaaaaa", "#bbbbbb")); // not all clear yet: all go clear
        assertEquals(List.of("#aaaaaa", "#bbbbbb"), app.settings().transparent());
        app.toggleTransparent("a", List.of("#aaaaaa", "#bbbbbb"));
        assertEquals(List.of(), app.settings().transparent());
        app.toggleTransparent("a", List.of("#cccccc"));
        app.restoreTransparent("#cccccc");
        assertEquals(List.of(), app.settings().transparent());
    }

    @Test
    void moveLayerKeepsLetters() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB(), c = r.addB();
        assertEquals(List.of("L1", "L2"), List.of(b, c));
        r.pause();
        app.moveLayer(c, 0);
        assertEquals(List.of("L2", "L1"), app.settings().added().stream().map(Types.AddedImage::id).toList());
        assertEquals("C", AppState.letterOf(app.settings(), c));
        assertEquals("B", AppState.letterOf(app.settings(), b));
        assertFalse(app.past().isEmpty(), "an ordinary undo step");
        app.undo();
        assertEquals(List.of("L1", "L2"), app.settings().added().stream().map(Types.AddedImage::id).toList());
        app.moveLayer(c, 5); // out of range: nothing
        assertEquals("L1", app.settings().added().getFirst().id());
    }

    @Test
    void makePrimarySwapsImagesAndCleanup() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        app.patchCleanup("a", "detail", 20.0);
        app.patchCleanup(b, "detail", 70.0);
        AppState.ImageSlot a = app.images().a(), bs = AppState.layerSlot(app.images(), b);
        app.editImage(b);
        app.makePrimary(b);
        assertSame(bs, app.images().a());
        assertSame(a, AppState.layerSlot(app.images(), b));
        assertEquals(70, app.settings().detail());
        assertEquals(20, Types.cleanupOf(app.settings(), b).detail());
        assertEquals("a", app.editing(), "the panel follows the image");
        assertTrue(app.past().isEmpty(), "images changed: history cleared");
    }

    @Test
    void removingImagesClearsHistoryAndPromotesB() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        app.patchCleanup(b, "detail", 70.0);
        assertFalse(app.past().isEmpty());
        AppState.ImageSlot bs = AppState.layerSlot(app.images(), b);
        app.removeImage("a");
        assertTrue(app.past().isEmpty());
        assertSame(bs, app.images().a());
        assertTrue(app.settings().added().isEmpty());
        assertEquals(70, app.settings().detail(), "B brings its clean-up");
        r.settle();
        String c = r.addB();
        app.patchSettings("detail", 30.0);
        app.removeImage(c);
        assertTrue(app.past().isEmpty());
        assertTrue(app.images().added().isEmpty());
        app.removeImage("a");
        assertNull(app.images().a());
        assertNull(app.result());
    }

    @Test
    void addingIsCappedAtEightImages() {
        Rig r = rig().withA();
        for (int i = 0; i < AppState.MAX_ADDED; i++) r.app.importFromBytes(Rig.B, "b.png", null);
        assertEquals(AppState.MAX_ADDED, r.app.images().added().size());
        r.app.importFromBytes(Rig.B, "extra.png", null);
        assertEquals(AppState.MAX_ADDED, r.app.images().added().size());
        assertEquals("warning", r.app.status().kind());
    }

    @Test
    void aNewLayerIsPlacedOnlyOnAShape() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        assertEquals("none", Types.layerOf(app.settings(), b).placement());
        app.patchSettings("shape", Records.with(app.settings().shape(), "kind", "rect"));
        String c = r.addB();
        assertEquals("merge", Types.layerOf(app.settings(), c).placement());
    }

    @Test
    void saveThenOpenRoundTrips() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        app.setPlacement("merge", b);
        r.settle();
        app.overrideColor(nonBaseIndex(app, 0), "#abcdef");
        app.patchCleanup(b, "detail", 33.0);
        r.settle();
        Path file = dir.resolve("round.scproj");
        r.dialogs.save = file;
        app.saveProject();
        assertEquals("round", app.projectName());
        Settings settings = app.settings();
        Map<Integer, String> overrides = app.overrides();
        byte[] aBytes = app.images().a().bytes();

        app.newProject().join();
        assertNull(app.images().a());
        app.openRecent(file).join();
        assertEquals(settings, app.settings());
        assertEquals(overrides, app.overrides());
        assertArrayEquals(aBytes, app.images().a().bytes());
        assertArrayEquals(Rig.B, AppState.layerSlot(app.images(), b).bytes());
        assertEquals(b, app.selectedSide());
        assertFalse(app.isDirty());
        assertEquals(file, app.projectPath());
        r.settle();
        assertNotNull(app.result());
    }

    @Test
    void recentListKeepsEightAndDropsMissingFiles() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        for (int i = 0; i < 10; i++) {
            r.dialogs.save = dir.resolve("p" + i + ".scproj");
            app.newProject().join(); // clean after each save
            app.importFromBytes(Rig.A, "a.png", null);
            r.settle();
            app.saveProject();
        }
        assertEquals(AppState.RECENT_MAX, app.recent().size());
        assertEquals(dir.resolve("p9.scproj").toString(), app.recent().getFirst().path());

        Path gone = dir.resolve("p8.scproj");
        Files.delete(gone);
        app.newProject().join();
        app.openRecent(gone).join();
        assertEquals("danger", app.status().kind());
        assertTrue(app.status().text().startsWith("Couldn't open p8.scproj."), app.status().text());
        assertTrue(app.recent().stream().noneMatch(x -> x.path().equals(gone.toString())));
        assertEquals(AppState.RECENT_MAX - 1, app.recent().size());
    }

    @Test
    void aBadProjectSaysWhy() throws Exception {
        Rig r = rig();
        Path bad = dir.resolve("bad.scproj");
        Files.writeString(bad, "not json");
        r.dialogs.project = bad;
        r.app.openProject().join();
        assertEquals("Couldn't open bad.scproj. It isn't a StratumChroma project.", r.app.status().text());
    }

    @Test
    void onlyTheLatestStateRunsNext() {
        Rig r = rig().withA();
        AppState app = r.app;
        int before = r.worker.ran;
        app.patchSettings("maxColors", 3);
        r.clock.advance(200); // the debounce fires: run 1 starts with maxColors 3
        assertTrue(app.running());
        assertEquals(1, r.worker.tasks.size());
        app.patchSettings("maxColors", 4);
        r.clock.advance(200);
        app.patchSettings("maxColors", 5);
        r.clock.advance(200);
        assertEquals(1, r.worker.tasks.size(), "nothing queues behind the busy run");
        r.worker.step(); // run 1 ends, and the latest state runs next
        assertEquals(3, app.lastRunSettings().maxColors());
        assertEquals(1, r.worker.tasks.size());
        r.worker.step();
        assertEquals(5, app.lastRunSettings().maxColors());
        assertFalse(app.running());
        assertEquals(before + 2, r.worker.ran);
    }

    @Test
    void aDraggedSliderRunsOnceItRestsOrAtRelease() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.setSliding(true);
        app.patchSettings("detail", 10.0);
        r.clock.advance(200);
        assertFalse(app.running(), "held back while it moves");
        app.setSliding(false);
        r.clock.advance(0);
        assertTrue(app.running(), "letting go runs at once");
    }

    @Test
    void aResizeRedrawsThePictureButLeavesTheModelCurrent() {
        // 600 px square (Rig's raw format: 16-bit width and height, then RGBA), drawn first at a 128 px grid.
        int n = 600;
        byte[] big = new byte[4 + n * n * 4];
        big[0] = (byte) (n >> 8); big[1] = (byte) n; big[2] = (byte) (n >> 8); big[3] = (byte) n;
        for (int i = 0; i < n * n; i++) { big[4 + i * 4] = (byte) (i % n < n / 2 ? 200 : 20); big[7 + i * 4] = (byte) 255; }
        Rig r = rig();
        AppState app = r.app;
        app.importFromBytes(big, "big.png", null);
        r.settle();
        app.patchSettings("resolution", 128);
        app.patchSettings("mode", "3d");
        app.setAutoRender(true);
        app.generate();
        r.settle();
        var model = app.model();
        var before = app.result();
        assertNotNull(model);
        assertFalse(app.modelStale());
        app.showViewAt(512); // the window grew: the panes want a finer picture
        r.settle();
        assertNotSame(before, app.result(), "the picture was drawn again, finer");
        assertSame(model, app.model(), "no model was rebuilt for a resize");
        assertFalse(app.modelStale(), "a resize is not a change to the model");
        assertFalse(app.buildingModel());
    }

    @Test
    void exportWaitsForAFreshModel() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        app.patchSettings("mode", "3d");
        r.settle();
        assertTrue(app.modelStale());
        Path out = dir.resolve("out.3mf");
        r.dialogs.export = out;
        app.patchSettings("maxColors", 3); // a change still to run
        CompletableFuture<Void> done = app.export3mf();
        assertFalse(done.isDone());
        assertFalse(Files.exists(out));
        r.settle();
        assertTrue(done.isDone());
        assertTrue(Files.exists(out));
        assertFalse(app.modelStale());
        assertEquals(3, app.lastRunSettings().maxColors(), "the model is of the latest state");
        assertEquals("success", app.status().kind(), String.valueOf(app.status()));
        byte[] zip = Files.readAllBytes(out);
        assertEquals('P', zip[0]);

        Path stl = dir.resolve("out.stl");
        r.dialogs.export = stl;
        app.exportStl();
        r.settle();
        assertTrue(Files.size(stl) > 84);
    }

    @Test
    void svgExports() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        app.patchSettings("mode", "svg");
        app.generate();
        r.settle();
        assertNotNull(app.svg());
        r.dialogs.export = dir.resolve("art.svg");
        app.exportSvg();
        assertTrue(Files.readString(dir.resolve("art.svg")).startsWith("<svg") || Files.readString(dir.resolve("art.svg")).startsWith("<?xml"));
        Path folder = Files.createDirectories(dir.resolve("each"));
        r.dialogs.folder = folder;
        app.exportSvgFiles();
        try (var files = Files.list(folder)) {
            assertEquals(app.svg().groups().size(), files.count());
        }
    }

    @Test
    void setSizeFollowsTheLink() {
        Rig r = rig().withA();
        AppState app = r.app;
        double aspect = app.result().aAspect;
        app.setSize(100.0, null, null);
        assertEquals(Math.round(100 * aspect * 100) / 100.0, app.settings().size().heightMm());
        Settings s = app.settings();
        app.setSize(-1.0, null, null);
        app.setSize(Double.NaN, null, null);
        assertSame(s, app.settings(), "a bad size commits nothing");
        app.setSize(null, null, false);
        app.setSize(120.0, null, null);
        assertEquals(120, app.settings().size().widthMm());
        assertEquals(s.size().heightMm(), app.settings().size().heightMm(), "unlinked, Height stays");
    }

    @Test
    void depthBandsMoveFromWhatTheRunShows() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.patchSettings("mode", "3d");
        app.setDepthEnabled(true);
        r.settle();
        List<Integer> shown = app.result().plan.bands().stream().map(Types.DepthBand::colorIndex).toList();
        app.reorderBand(0, 1);
        r.settle();
        List<Integer> now = app.result().plan.bands().stream().map(Types.DepthBand::colorIndex).toList();
        assertEquals(shown.get(0), now.get(1));
        assertEquals(shown.get(1), now.get(0));
        app.setBandLayers(1, 5); // band 0 is the base thickness
        r.settle();
        assertEquals(5, app.result().plan.bands().get(1).layers());
    }

    @Test
    void guidesRunNothingButUndo() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.setGuides(new Types.Guides(List.of(1.0), List.of()));
        assertFalse(r.clock.pending(), "no run");
        assertEquals(1, app.past().size());
        app.undo();
        assertFalse(r.clock.pending(), "undoing a guide runs nothing");
    }

    @Test
    void pickColorOverridesOnceThenDisarms() {
        Rig r = rig().withA();
        AppState app = r.app;
        PaletteEntry p = app.result().palette.getFirst();
        app.setPicking(AppState.Picking.row(p.index()));
        app.pickColor(p.hex().toUpperCase());
        assertNotNull(app.picking(), "its own color leaves it armed");
        app.pickColor("#010203");
        assertNull(app.picking());
        assertEquals("#010203", app.overrides().get(p.index()));
    }

    @Test
    void lettingGoOfAltClearsTheMarkedRow() {
        AppState app = rig().withA().app;
        app.setAltHeld(true);
        app.setAltHex("#112233");
        assertEquals("#112233", app.altHex());
        app.setAltHeld(false);
        assertFalse(app.altHeld());
        assertNull(app.altHex(), "no row stays marked once Alt is up (#56)");
    }

    @Test
    void prefsAreRemembered() {
        Rig r = rig();
        r.app.setRulers(true);
        r.app.setProcessing(AppState.Processing.fast);
        assertEquals("1", r.prefs.get(AppState.RULERS));
        assertEquals("fast", r.prefs.get(AppState.PROCESSING));
        assertTrue(Arrays.asList(AppState.Processing.values()).contains(r.app.processing()));
    }
}
