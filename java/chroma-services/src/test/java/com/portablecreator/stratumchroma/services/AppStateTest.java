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
        r.save();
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
        r.await(app.newProject());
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
    void anEmitFromAListenerRunsAfterItNotInsideIt() {
        // #278: a swatch row's mouse-exited (setFocusColor) fired while ModelSettings.build cleared its rows for New
        // project, and the nested rebuild shortened the list the outer clear was walking.
        Rig r = rig().withA();
        AppState app = r.app;
        app.setFocusColor(new Types.RGB(1, 2, 3));
        r.dialogs.answer = "discard"; // the image is unsaved
        int[] depth = {0}, deepest = {0}, runs = {0};
        java.util.List<Types.RGB> seen = new java.util.ArrayList<>();
        app.addListener(() -> {
            deepest[0] = Math.max(deepest[0], ++depth[0]);
            if (app.images().a() == null) {
                runs[0]++;
                seen.add(app.focusColor());
                if (app.focusColor() != null) app.setFocusColor(null);
            }
            depth[0]--;
        });
        app.newProject().join();
        assertEquals(1, deepest[0], "listeners never run inside themselves");
        assertEquals(2, runs[0], "the emit from inside the listener runs once after it");
        assertNull(seen.getLast(), "the second pass sees the listener's change");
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
        app.patchCleanup("a", "transparent", List.of("#e63946"));
        r.pause();
        app.patchCleanup("a", "backgroundOnly", true);
        assertTrue(app.settings().backgroundOnly());
        assertTrue(app.settings().transparent().isEmpty());
        app.undo();
        assertFalse(app.settings().backgroundOnly());
        assertEquals(List.of("#e63946"), app.settings().transparent());

        // A layer's own list, the same way.
        String b = r.addB();
        app.patchCleanup(b, "transparent", List.of("#111111"));
        r.pause();
        app.patchCleanup(b, Map.of("backgroundOnly", true, "detail", 10.0));
        assertTrue(Types.cleanupOf(app.settings(), b).transparent().isEmpty());
        assertEquals(10, Types.cleanupOf(app.settings(), b).detail());
        // Setting it to what it is keeps the keys.
        app.patchCleanup(b, "transparent", List.of("#111111"));
        app.patchCleanup(b, "backgroundOnly", true);
        assertEquals(List.of("#111111"), Types.cleanupOf(app.settings(), b).transparent());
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
        app.makePrimary(b);
        assertSame(bs, app.images().a());
        assertSame(a, AppState.layerSlot(app.images(), b));
        assertEquals(70, app.settings().detail());
        assertEquals(20, Types.cleanupOf(app.settings(), b).detail());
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

    /** a removal, an override and a depth order, all cluster ids of the palette now shown */
    private static void markPalette(Rig r) {
        AppState app = r.app;
        app.patchSettings("maxColors", 3);
        app.setDepthEnabled(true);
        r.settle();
        app.removeColor(nonBaseIndex(app, 0));
        app.overrideColor(nonBaseIndex(app, 1), "#123456");
        r.settle();
        app.reorderBand(0, 1);
        r.settle();
        assertFalse(app.settings().removedColors().isEmpty());
        assertFalse(app.overrides().isEmpty());
        assertFalse(app.settings().depth().order().isEmpty());
    }

    private static void assertPaletteCleared(AppState app, String what) {
        assertTrue(app.settings().removedColors().isEmpty(), what + ": removals");
        assertTrue(app.overrides().isEmpty(), what + ": overrides");
        assertTrue(app.settings().depth().order().isEmpty(), what + ": depth order");
        assertTrue(app.past().isEmpty(), what + ": history");
    }

    // #264: each renumbers the clusters, so ids of the old palette would remove and recolor others.
    @Test
    void removingAClearsRemovalsAndOverrides() {
        Rig r = rig().withA();
        r.addB();
        markPalette(r);
        r.app.removeImage("a");
        assertPaletteCleared(r.app, "removing A");
    }

    @Test
    void removingAPlacedLayerClearsRemovalsAndOverrides() {
        Rig r = rig().withA();
        String b = r.addB();
        r.app.setPlacement("merge", b);
        r.settle();
        markPalette(r);
        r.app.removeImage(b);
        assertPaletteCleared(r.app, "removing a placed layer");
    }

    @Test
    void makePrimaryClearsRemovalsAndOverrides() {
        Rig r = rig().withA();
        String b = r.addB();
        markPalette(r);
        r.app.makePrimary(b);
        assertPaletteCleared(r.app, "make primary");
    }

    @Test
    void removingAnUnplacedLayerKeepsRemovals() {
        Rig r = rig().withA();
        String b = r.addB();
        markPalette(r);
        r.app.removeImage(b);
        assertFalse(r.app.settings().removedColors().isEmpty());
        assertFalse(r.app.overrides().isEmpty());
        assertFalse(r.app.settings().depth().order().isEmpty());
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
    void filesAreReadOffTheUiThreadAndCheckedAsTheyLand() throws Exception {
        Rig r = rig();
        AppState app = r.app;
        Path a = Files.write(dir.resolve("a.png"), Rig.A), b = Files.write(dir.resolve("b.png"), Rig.B);
        CompletableFuture<Void> done = app.importFiles(List.of(a, b));
        assertNull(app.images().a(), "nothing is read on the ui thread (#231)");
        assertTrue(app.busy());
        assertEquals("progress", app.status().kind());
        r.await(done);
        assertEquals("a.png", app.images().a().name());
        assertEquals(1, app.images().added().size());
        assertFalse(app.busy());
        r.settle();
        // The editor opened before a drop lands: the layers are locked, so it is refused when it lands.
        done = app.importFiles(List.of(b));
        assertTrue(app.beginEdit("a"));
        r.await(done);
        assertEquals(1, app.images().added().size());
    }

    @Test
    void aSaveWritesTheStateItWasAskedForAndAChangeMeanwhileStaysUnsaved() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        Path file = dir.resolve("p.scproj");
        r.dialogs.save = file;
        int before = app.settings().maxColors();
        CompletableFuture<Void> saved = app.saveProject();
        assertFalse(Files.exists(file), "written off the ui thread (#231)");
        assertTrue(app.busy());
        assertEquals("progress", app.status().kind());
        app.patchSettings("maxColors", before == 3 ? 4 : 3);
        r.await(saved);
        assertTrue(Files.readString(file).contains("\"maxColors\":" + before + ","), "the state as it was when asked");
        assertTrue(app.isDirty(), "the change made during the save is still unsaved");
        assertEquals("success", app.status().kind());
        assertEquals(file, app.projectPath());
        assertFalse(app.busy());
    }

    @Test
    void anOpenSupersededByANewerActionIsDropped() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        Path file = dir.resolve("p.scproj");
        r.dialogs.save = file;
        r.save();
        r.await(app.newProject());
        CompletableFuture<Void> opening = app.openRecent(file);
        assertNull(app.images().a(), "read off the ui thread (#231)");
        assertEquals("Opening p.scproj…", app.status().text());
        app.importFromBytes(Rig.B, "new.png", null);
        r.await(opening);
        assertEquals("new.png", app.images().a().name(), "the import came after, so the open is dropped");
        assertTrue(app.images().added().isEmpty());
        assertNull(app.projectPath());
        assertFalse(app.busy());
        // An older open is dropped for a newer one.
        r.dialogs.answer = "discard";
        r.await(app.newProject());
        CompletableFuture<Void> first = app.openRecent(file);
        Path other = Files.copy(file, dir.resolve("q.scproj"));
        CompletableFuture<Void> second = app.openRecent(other);
        r.await(first);
        r.await(second);
        assertEquals(other, app.projectPath());
    }

    @Test
    void aSaveLandsOnlyInTheProjectItSaved() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        Path p = dir.resolve("p.scproj"), q = dir.resolve("q.scproj");
        r.dialogs.save = p;
        r.save();
        // New while a save is written waits for it, and the new project keeps no path of the old one.
        CompletableFuture<Void> saving = app.saveProject();
        r.await(app.newProject());
        assertTrue(saving.isDone());
        assertNull(app.projectPath());
        String first = Files.readString(p);
        app.importFromBytes(Rig.B, "b.png", null);
        r.settle();
        r.dialogs.save = q;
        r.save();
        assertTrue(first.equals(Files.readString(p)), "the old project's file is not overwritten");
        assertEquals(q, app.projectPath());
        // A save asked while an open is read: the opened project keeps its own path (#231).
        CompletableFuture<Void> open = app.openRecent(p);
        CompletableFuture<Void> s = app.saveProject();
        r.await(open);
        r.await(s);
        assertEquals("a.png", app.images().a().name());
        assertEquals(p, app.projectPath());
        assertEquals("p", app.projectName());
        assertFalse(app.isDirty());
    }

    @Test
    void closingWhileASaveIsWrittenWaitsForIt() {
        Rig r = rig().withA();
        AppState app = r.app;
        r.dialogs.save = dir.resolve("p.scproj");
        CompletableFuture<Void> s = app.saveProject();
        assertTrue(app.busy());
        CompletableFuture<Boolean> ok = app.requestClose();
        assertFalse(ok.isDone(), "the window stays until the file is written");
        assertTrue(r.await(ok));
        assertTrue(s.isDone());
        assertTrue(r.dialogs.asked.isEmpty(), "a project being saved is not asked about");
    }

    @Test
    void filesStillReadForAnOldProjectAreDropped() throws Exception {
        Rig r = rig();
        AppState app = r.app;
        Path a = Files.write(dir.resolve("a.png"), Rig.A), b = Files.write(dir.resolve("b.png"), Rig.B);
        CompletableFuture<Void> done = app.importFiles(List.of(a, b));
        r.helper.step();
        assertEquals("a.png", app.images().a().name());
        r.dialogs.answer = "discard";
        app.newProject().join();
        r.await(done);
        assertNull(app.images().a(), "the rest of the drop belongs to the old project");
        assertFalse(app.busy());
    }

    @Test
    void anOpenIsDroppedWhenTheEditorOpenedMeanwhile() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        Path p = dir.resolve("p.scproj");
        r.dialogs.save = p;
        r.save();
        CompletableFuture<Void> open = app.openRecent(p);
        assertTrue(app.beginEdit("a"));
        r.await(open);
        assertEquals("a", app.editingKey(), "the editor's strokes are not thrown away");
        assertEquals("warning", app.status().kind());
    }

    @Test
    void aFileTooLargeToDecodeLeavesTheRestOfTheDrop() throws Exception {
        Rig r = rig();
        AppState app = r.app;
        Path huge = Files.write(dir.resolve("huge.png"), Rig.B), a = Files.write(dir.resolve("a.png"), Rig.A);
        r.await(app.importFiles(List.of(huge, a)));
        assertEquals("a.png", app.images().a().name(), "the other file still lands (#263)");
        assertEquals(0, app.images().added().size());
        assertEquals(new AppState.Status("danger", "huge.png is too large to open."), app.status(), "said after the rest landed");
        assertFalse(app.busy());
        r.settle();
        r.await(app.importFiles(List.of(a, huge)));
        assertEquals(1, app.images().added().size());
        assertEquals(new AppState.Status("danger", "huge.png is too large to open."), app.status());
        app.importFromBytes(Rig.B, "huge.png", null);
        assertEquals(new AppState.Status("danger", "huge.png is too large to open."), app.status());
    }

    @Test
    void aRunOutOfMemoryEndsAndSaysSo() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.patchSettings("mode", "3d");
        r.settle();
        app.modelStage = (res, s) -> { throw new OutOfMemoryError("Java heap space"); };
        CompletableFuture<Void> f = app.renderModel();
        r.settle();
        assertTrue(f.isDone(), "the waiter is released (#263)");
        assertFalse(app.running());
        assertEquals(AppState.OUT_OF_MEMORY, app.status().text());
        // A run that builds the model (Auto-render, output open) ends too.
        app.setAutoRender(true);
        app.generate();
        r.settle();
        app.patchSettings("maxColors", 3);
        r.settle();
        assertFalse(app.running());
        assertEquals(AppState.OUT_OF_MEMORY, app.status().text());
        app.modelStage = com.portablecreator.stratumchroma.core.Pipeline::buildModel;
        app.patchSettings("maxColors", 4);
        r.settle();
        assertNotNull(app.model(), "the next run works");
    }

    @Test
    void aCancelledExportBuildsNothing() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.patchSettings("mode", "3d");
        r.settle();
        assertNull(app.model());
        r.dialogs.export = null;
        app.export3mf();
        r.settle();
        assertNull(app.model(), "the path is asked first, and a cancel renders nothing (#234)");
        assertFalse(app.exporting());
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
        r.save();
        assertEquals("round", app.projectName());
        Settings settings = app.settings();
        Map<Integer, String> overrides = app.overrides();
        byte[] aBytes = app.images().a().bytes();

        app.newProject().join();
        assertNull(app.images().a());
        r.await(app.openRecent(file));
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
            r.save();
        }
        assertEquals(AppState.RECENT_MAX, app.recent().size());
        assertEquals(dir.resolve("p9.scproj").toString(), app.recent().getFirst().path());

        Path gone = dir.resolve("p8.scproj");
        Files.delete(gone);
        app.newProject().join();
        r.await(app.openRecent(gone));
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
        r.await(r.app.openProject());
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
        assertFalse(app.exporting(), "Rendering…, not Saving…, while the model builds (#234)");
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
    void generateSvgTracesTheCurrentImageStageAlone() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.patchSettings("mode", "svg");
        r.settle();
        assertNull(app.svg(), "no trace while row 2 is closed");
        app.generate();
        assertFalse(r.clock.pending(), "no pipeline run is scheduled");
        assertTrue(app.running());
        assertEquals(1, r.worker.tasks.size());
        r.settle();
        assertNotNull(app.svg());
        // Closed, changed, opened again: the SVG follows the change, not the stale trace.
        Object first = app.svg();
        app.closeOutput();
        app.patchSettings("detail", 10.0);
        r.settle();
        assertSame(first, app.svg());
        app.generate();
        r.settle();
        assertNotSame(first, app.svg());
        // Opened again with nothing changed: nothing to trace.
        Object second = app.svg();
        app.closeOutput();
        app.generate();
        assertFalse(app.running());
        assertSame(second, app.svg());
    }

    @Test
    void suggestingLastsUntilTheSuggestionLands() {
        Rig r = rig();
        AppState app = r.app;
        app.importFromBytes(Rig.A, "a.png", null);
        assertTrue(app.suggesting());
        r.settle();
        assertFalse(app.suggesting(), "landed");

        Rig e = rig();
        e.app.importFromBytes(Rig.A, "a.png", null);
        e.app.patchSettings("maxColors", 9);
        e.settle();
        assertFalse(e.app.suggesting(), "dropped for an edit");

        Rig gone = rig();
        gone.app.importFromBytes(Rig.A, "a.png", null);
        gone.app.removeImage("a");
        gone.settle();
        assertFalse(gone.app.suggesting(), "dropped with no picture to land on");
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
