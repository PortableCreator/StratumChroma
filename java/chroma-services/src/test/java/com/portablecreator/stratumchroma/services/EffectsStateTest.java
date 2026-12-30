package com.portablecreator.stratumchroma.services;

import com.portablecreator.stratumchroma.core.Effects;
import com.portablecreator.stratumchroma.core.Effects.Effect;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static com.portablecreator.stratumchroma.services.EditedStateTest.painted;
import static com.portablecreator.stratumchroma.services.EditedStateTest.rows;
import static org.junit.jupiter.api.Assertions.*;

/** An edit's effects (#76 E8): they choose the palette, renumber it, save beside the edit, and old settings become them. */
class EffectsStateTest {
    @TempDir Path dir;

    private Rig rig() { return new Rig(dir.resolve("userData")); }

    static final List<Effect> RED_TO_CREAM = List.of(Effect.replace("#e63946", "#f1faee", 0));

    /** A removal and an override, so a renumber shows. */
    private static void markPalette(Rig r) {
        AppState app = r.app;
        int first = app.result().palette.get(0).index(), second = app.result().palette.get(1).index();
        app.removeColor(first);
        r.settle();
        app.overrideColor(second, "#123456");
        r.settle();
        assertFalse(app.settings().removedColors().isEmpty());
        assertFalse(app.overrides().isEmpty());
    }

    @Test
    void anEffectChoosesThePaletteAndRenumbers() {
        Rig r = rig().withA();
        AppState app = r.app;
        assertTrue(rows(app.result()).stream().anyMatch(x -> x.endsWith("e63946")));
        markPalette(r);
        r.pause();
        RawImage px = Effects.apply(app.images().a().raw(), RED_TO_CREAM);
        app.beginEdit("a");
        app.commitEdit("a", px, RED_TO_CREAM);
        assertEquals(RED_TO_CREAM, app.effectsOf("a"));
        assertTrue(app.settings().removedColors().isEmpty(), "removals cleared");
        assertTrue(app.overrides().isEmpty(), "overrides cleared");
        r.settle();
        assertTrue(rows(app.result()).stream().noneMatch(x -> x.endsWith("e63946")), "the palette comes from the replay: " + rows(app.result()));
        app.undo();
        assertTrue(app.effectsOf("a").isEmpty());
        assertFalse(app.settings().removedColors().isEmpty(), "one undo step brings them back");
        assertFalse(app.overrides().isEmpty());
    }

    @Test
    void aColorAnEffectAddsIsInThePalette() {
        Rig r = rig().withA();
        AppState app = r.app;
        List<Effect> toGreen = List.of(Effect.replace("#e63946", "#00ff00", 0));
        app.beginEdit("a");
        app.commitEdit("a", Effects.apply(app.images().a().raw(), toGreen), toGreen);
        r.settle();
        // From the original's palette the green pixels would print the nearest old color.
        assertTrue(rows(app.result()).stream().anyMatch(x -> x.endsWith("00ff00")), "chosen from the replay: " + rows(app.result()));
    }

    @Test
    void anUnreadableEditKeepsItsEffects() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        app.commitEdit("a", painted(Effects.apply(app.images().a().raw(), RED_TO_CREAM)), RED_TO_CREAM);
        Path file = dir.resolve("bad.scproj");
        r.dialogs.save = file;
        r.save();
        Files.writeString(file, Files.readString(file).replaceFirst("\"edited\":\"[^\"]*\"", "\"edited\":\"AAAA\""));
        r.await(app.newProject());
        r.await(app.openRecent(file));
        assertEquals(RED_TO_CREAM, app.effectsOf("a"));
        assertArrayEquals(Effects.apply(app.images().a().raw(), RED_TO_CREAM).data(), app.editedOf("a").data(), "the effects on the original");
        assertEquals("warning", app.status().kind());
    }

    @Test
    void paintingKeepsRemovalsAndEffects() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        app.commitEdit("a", Effects.apply(app.images().a().raw(), RED_TO_CREAM), RED_TO_CREAM);
        r.settle();
        markPalette(r);
        app.beginEdit("a");
        // Painting over the effect: the same effects, so nothing renumbers.
        app.commitEdit("a", painted(app.editedOf("a")));
        assertEquals(RED_TO_CREAM, app.effectsOf("a"));
        assertFalse(app.settings().removedColors().isEmpty());
        assertFalse(app.overrides().isEmpty());
        app.beginEdit("a");
        app.commitEdit("a", null);
        assertTrue(app.settings().removedColors().isEmpty(), "dropping the effects renumbers too");
    }

    @Test
    void effectsSaveAndOpen() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        RawImage px = Effects.apply(app.images().a().raw(), RED_TO_CREAM);
        app.commitEdit("a", px, RED_TO_CREAM);
        Path file = dir.resolve("fx.scproj");
        r.dialogs.save = file;
        r.save();
        String text = Files.readString(file);
        assertTrue(text.contains("\"version\":3,") && text.contains("\"effects\":[{\"kind\":\"replace\""), text);
        r.await(app.newProject());
        r.await(app.openRecent(file));
        assertEquals(RED_TO_CREAM, app.effectsOf("a"));
        assertArrayEquals(px.data(), app.editedOf("a").data());
        assertFalse(app.isDirty());
    }

    /** An old project: Local contrast and a transparent key on A, Sharpen on a layer. */
    private Path oldProject(Rig r) {
        AppState app = r.app;
        String b = r.addB();
        app.setPlacement("merge", b);
        app.patchSettings(Map.of("contrast", 30.0, "noiseMethod", "median"));
        app.patchCleanup("a", "transparent", List.of("#2a9d8f"));
        app.patchCleanup(b, "sharpen", 40.0);
        r.settle();
        // Last: each change above renumbers.
        markPalette(r);
        Path file = dir.resolve("old.scproj");
        r.dialogs.save = file;
        r.save();
        return file;
    }

    @Test
    void oldSettingsOpenAsAnEdit() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        Path file = oldProject(r);
        String b = app.settings().added().get(0).id();
        assertTrue(Files.readString(file).contains("\"version\":2,"));
        r.await(app.newProject());
        r.await(app.openRecent(file));
        String l = Effects.FROM_PROJECT;
        assertEquals(List.of(Effect.transparent("#2a9d8f", Effects.KEY_TOLERANCE, false).labelled(l), Effect.contrast(30).labelled(l)), app.effectsOf("a"));
        assertEquals(List.of(Effect.sharpen(40).labelled(l)), app.effectsOf(b));
        assertEquals(0, app.settings().contrast());
        assertEquals("bilateral", app.settings().noiseMethod());
        assertTrue(app.settings().transparent().isEmpty());
        assertEquals(0, app.settings().added().get(0).cleanup().sharpen());
        assertEquals(50, app.settings().detail(), "Detail stays a setting");
        assertTrue(app.settings().removedColors().isEmpty(), "the effects renumber: removals go");
        assertTrue(app.overrides().isEmpty(), "and overrides");
        assertEquals("warning", app.status().kind(), "and the open says so");
        RawImage a = app.editedOf("a");
        assertEquals(0, a.data()[(31 * 32 + 31) * 4 + 3], "the keyed teal quadrant is clear");
        assertTrue(app.isDirty(), "converted: the file still holds the old settings, so closing asks");
        r.settle();
        assertNotNull(app.result());

        String old = Files.readString(file);
        Path taken = dir.resolve("old.v2.scproj"), backup = dir.resolve("old.v2 (2).scproj");
        Files.writeString(taken, "mine");
        r.save();
        assertFalse(app.isDirty());
        assertEquals("mine", Files.readString(taken), "a file of that name is never replaced");
        assertEquals(old, Files.readString(backup), "the first save keeps the old file");
        assertTrue(app.status().text().contains("old.v2 (2).scproj"), app.status().text());
        r.save();
        assertFalse(Files.exists(dir.resolve("old.v2 (3).scproj")), "once: a later save makes no backup");
        assertEquals(old, Files.readString(backup));
        String text = Files.readString(file);
        assertTrue(text.contains("\"version\":3,") && text.contains("\"label\":\"From project settings\""), text);
        r.await(app.newProject());
        r.await(app.openRecent(file));
        assertEquals(2, app.effectsOf("a").size(), "a v3 file is not converted again");
        assertArrayEquals(a.data(), app.editedOf("a").data());
    }

    @Test
    void anAllDefaultProjectOpensAndSavesUnchanged() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        r.addB();
        // A method alone, with Noise reduction off, is no effect.
        app.patchSettings("noiseMethod", "guided");
        r.settle();
        Path file = dir.resolve("plain.scproj");
        r.dialogs.save = file;
        r.save();
        r.save(); // now named after its file
        String before = Files.readString(file);
        r.await(app.newProject());
        r.await(app.openRecent(file));
        assertTrue(app.edited().isEmpty());
        r.save();
        assertEquals(before, Files.readString(file), "v2, byte for byte");
    }

    @Test
    void oldSettingsGoOnTopOfAnEditWithoutEffects() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        RawImage paintedA = painted(app.images().a().raw());
        app.commitEdit("a", paintedA);
        app.patchSettings("sharpen", 25.0);
        r.settle();
        Path file = dir.resolve("v3.scproj");
        r.dialogs.save = file;
        r.save();
        assertFalse(Files.readString(file).contains("\"effects\""), "a #224 file: an edit, no effects");
        r.await(app.newProject());
        r.await(app.openRecent(file));
        assertEquals(List.of(Effect.sharpen(25).labelled(Effects.FROM_PROJECT)), app.effectsOf("a"));
        assertArrayEquals(Effects.apply(paintedA, List.of(Effect.sharpen(25))).data(), app.editedOf("a").data(), "on the painted pixels");
        assertEquals(0, app.settings().sharpen());
    }

    /** The editor's Clean-up (#76 E8b): a change while it is open is no step of its own; Done is one step with it. */
    @Test
    void cleanUpWhileEditingIsPartOfDone() {
        Rig r = rig().withA();
        AppState app = r.app;
        r.pause();
        int past = app.past().size();
        app.beginEdit("a");
        app.patchCleanup("a", "detail", 80.0);
        r.pause();
        app.patchCleanup("a", "smoothing", 20.0);
        assertEquals(past, app.past().size(), "no step while the editor is open");
        app.commitEdit("a", null);
        assertEquals(past + 1, app.past().size(), "Done is one step");
        assertEquals(80, app.settings().detail());
        r.settle();
        app.undo();
        assertEquals(50, app.settings().detail(), "one undo takes the clean-up back");
        assertEquals(50, app.settings().smoothing());
    }

    /** The load's Max colors suggestion does not land while the editor is open: Done would make it an undo step. */
    @Test
    void theSuggestionWaitsForNoEditor() {
        Rig r = rig();
        AppState app = r.app;
        app.importFromBytes(Rig.A, "a.png", null);
        assertTrue(app.beginEdit("a"));
        r.settle();
        app.commitEdit("a", null);
        r.settle();
        assertTrue(app.past().isEmpty(), "an editor session that changed nothing is no undo step");
    }

    @Test
    void aSaveOrADiscardQuestionWaitsForTheEditorsApply() {
        Rig r = rig().withA();
        AppState app = r.app;
        java.util.concurrent.CompletableFuture<Void> apply = new java.util.concurrent.CompletableFuture<>();
        int[] flushed = {0};
        app.setEditFlush(() -> flushed[0]++);
        app.setEditPending(() -> apply);
        app.beginEdit("a");
        r.dialogs.save = dir.resolve("w.scproj");
        java.util.concurrent.CompletableFuture<Void> saved = app.saveProject();
        java.util.concurrent.CompletableFuture<Boolean> asked = app.confirmDiscard();
        assertEquals(0, flushed[0], "nothing flushes while the Apply computes (#250)");
        assertFalse(saved.isDone());
        assertFalse(asked.isDone());
        apply.complete(null);
        assertEquals(2, flushed[0], "both flush once it landed");
    }
}
