package com.portablecreator.stratumchroma.services;

import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Png;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The edited-image state (#76 E3): edits live in AppState, are one undo step and follow their image. */
class EditedStateTest {
    @TempDir Path dir;

    private Rig rig() { return new Rig(dir.resolve("userData")); }

    /** `src` with its top-left quadrant painted the color of its top-right one (Rig.quadrants' layout). */
    static RawImage painted(RawImage src) {
        byte[] d = src.data().clone();
        int w = src.width(), h = src.height();
        int from = (w - 1) * 4;
        for (int y = 0; y < h / 2; y++)
            for (int x = 0; x < w / 2; x++) System.arraycopy(d, from, d, (y * w + x) * 4, 4);
        return new RawImage(w, h, d);
    }

    static int idAt(ImageResult r, double fx, double fy) {
        int x = (int) (r.faceA.width() * fx), y = (int) (r.faceA.height() * fy);
        return r.faceA.index()[y * r.faceA.width() + x] & 0xff;
    }

    static List<String> rows(ImageResult r) {
        return r.palette.stream().map(p -> p.index() + p.hex()).toList();
    }

    @Test
    void doneIsOneStepAndUndoRestoresTheOriginal() {
        Rig r = rig().withA();
        AppState app = r.app;
        r.pause();
        RawImage original = app.images().a().raw();
        assertTrue(app.beginEdit("a"));
        assertEquals("a", app.editingKey());
        RawImage edit = painted(original);
        app.commitEdit("a", edit);
        assertFalse(app.isEditing());
        assertSame(edit, app.editedOf("a"));
        assertSame(original, app.images().a().raw(), "the slot keeps the original");
        assertEquals(1, app.past().size(), "one step");
        r.settle();
        int topRight = idAt(app.result(), 0.75, 0.25);
        assertEquals(topRight, idAt(app.result(), 0.25, 0.25), "the run used the edit");

        app.undo();
        assertNull(app.editedOf("a"));
        r.settle();
        assertNotEquals(topRight, idAt(app.result(), 0.25, 0.25), "undo brought the original back");
        app.redo();
        assertSame(edit, app.editedOf("a"));
        r.settle();
        assertEquals(topRight, idAt(app.result(), 0.25, 0.25));
    }

    @Test
    void paletteIdsSurviveAnEdit() {
        Rig r = rig().withA();
        AppState app = r.app;
        List<String> before = rows(app.result());
        app.beginEdit("a");
        app.commitEdit("a", painted(app.images().a().raw()));
        r.settle();
        List<String> after = rows(app.result());
        // The painted-over red is gone from the image, so its rows are; every other row keeps its id and hex.
        assertTrue(before.containsAll(after), "ids and hexes are the original's: " + before + " / " + after);
        assertTrue(after.size() > 1 && after.size() < before.size());
    }

    @Test
    void dirtyAfterDoneCleanAfterUndo() {
        Rig r = rig().withA();
        AppState app = r.app;
        r.dialogs.save = dir.resolve("p.scproj");
        r.save();
        assertFalse(app.isDirty());
        r.pause();
        app.beginEdit("a");
        assertFalse(app.isDirty(), "opening the editor changes nothing");
        app.commitEdit("a", painted(app.images().a().raw()));
        assertTrue(app.isDirty());
        app.undo();
        assertFalse(app.isDirty());
    }

    @Test
    void noRunWhileTheEditorIsOpen() {
        Rig r = rig().withA();
        AppState app = r.app;
        int ran = r.worker.ran;
        app.beginEdit("a");
        assertFalse(app.beginEdit("a"), "one session at a time");
        app.patchSettings("detail", 20.0);
        r.settle();
        assertEquals(ran, r.worker.ran, "nothing runs during a session");
        app.cancelEdit();
        assertFalse(app.isEditing());
        assertNull(app.editedOf("a"));
        r.settle();
        assertEquals(20, app.lastRunSettings().detail(), "the held change runs on close");
    }

    @Test
    void doneWithoutAChangeIsNoStep() {
        Rig r = rig().withA();
        AppState app = r.app;
        r.pause();
        int ran = r.worker.ran;
        app.beginEdit("a");
        app.commitEdit("a", null);
        r.settle();
        assertTrue(app.past().isEmpty());
        assertEquals(ran, r.worker.ran);
    }

    @Test
    void doneWithoutAnEditRevertsInOneStep() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        RawImage edit = painted(app.images().a().raw());
        app.commitEdit("a", edit);
        r.pause();
        app.beginEdit("a");
        app.commitEdit("a", null);
        assertNull(app.editedOf("a"));
        assertEquals(2, app.past().size());
        app.undo();
        assertSame(edit, app.editedOf("a"));
    }

    @Test
    void editsFollowTheirImage() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB(), c = r.addB();
        RawImage eb = painted(AppState.layerSlot(app.images(), b).raw());
        app.beginEdit(b);
        app.commitEdit(b, eb);
        RawImage ea = painted(app.images().a().raw());
        app.beginEdit("a");
        app.commitEdit("a", ea);

        app.moveLayer(c, 0);
        assertSame(eb, app.editedOf(b), "moveLayer keeps it");

        app.makePrimary(b);
        assertSame(eb, app.editedOf("a"), "B's edit went with B to A");
        assertSame(ea, app.editedOf(b), "A's edit went with A to the layer");

        app.removeLayer(b);
        assertNull(app.editedOf(b), "removed with its image");
        assertSame(eb, app.editedOf("a"));

        app.removeImage("a");
        assertNull(app.editedOf("a"), "A's edit goes with A; C becomes A unedited");
        assertNotNull(app.images().a());
    }

    @Test
    void newProjectClearsEdits() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        app.commitEdit("a", painted(app.images().a().raw()));
        r.dialogs.answer = "discard";
        app.newProject().join();
        assertNull(app.editedOf("a"));
        assertFalse(app.isDirty());
    }

    @Test
    void anUnknownImageCannotBeEdited() {
        AppState app = rig().withA().app;
        assertFalse(app.beginEdit("L9"));
        assertFalse(app.isEditing());
    }

    @Test
    void aLayersEditReachesTheRun() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        app.setPlacement("merge", b);
        r.settle();
        assertNotEquals(idAt(app.result(), 0.75, 0.25), idAt(app.result(), 0.25, 0.25));
        assertTrue(app.beginEdit("b"), "'b' names the first layer");
        assertEquals(b, app.editingKey());
        RawImage edit = painted(AppState.layerSlot(app.images(), b).raw());
        app.commitEdit("b", edit);
        assertFalse(app.isEditing());
        assertSame(edit, app.editedOf(b));
        r.settle();
        assertEquals(idAt(app.result(), 0.75, 0.25), idAt(app.result(), 0.25, 0.25), "the merged layer ran edited");
    }

    @Test
    void anUnplacedLayerCanBeEdited() {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        List<String> before = rows(app.result());
        assertTrue(app.beginEdit(b), "a layer that is not placed opens too");
        RawImage edit = painted(AppState.layerSlot(app.images(), b).raw());
        app.commitEdit(b, edit);
        assertSame(edit, app.editedOf(b));
        r.settle();
        assertEquals(before, rows(app.result()), "off the model, so out of the palette");
        var v = app.result().view;
        assertNotNull(v.keyed.get(b), "the unplaced layer's picture");
        byte[] px = v.keyed.get(b);
        int w = v.width, tl = ((v.height / 4) * w + w / 4) * 4, tr = ((v.height / 4) * w + 3 * w / 4) * 4;
        assertArrayEquals(java.util.Arrays.copyOfRange(px, tr, tr + 4), java.util.Arrays.copyOfRange(px, tl, tl + 4), "its row shows the edit");
    }

    @Test
    void aShapesFacepaintCanBeEdited() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.patchSettings("shape", Records.with(app.settings().shape(), java.util.Map.of("kind", "rect", "baseHex", "#ff00ff")));
        r.settle();
        List<String> before = rows(app.result());
        byte[] face = app.result().faceA.index().clone();
        assertTrue(app.beginEdit("a"));
        app.commitEdit("a", painted(app.images().a().raw()));
        r.settle();
        List<String> after = rows(app.result());
        assertTrue(Boolean.TRUE.equals(app.result().palette.getFirst().base()), "the base stays the first row");
        // The palette is the original's: no row is added, not even a blend for the new navy | cream edge (#217).
        assertTrue(before.containsAll(after), "painting adds no filament: " + before + " / " + after);
        assertTrue(after.containsAll(before.stream().filter(p -> !p.endsWith("e63946")).toList()),
                "every color still shown keeps its row: " + before + " / " + after);
        assertFalse(java.util.Arrays.equals(face, app.result().faceA.index()), "the face shows the edit");
    }

    @Test
    void openProjectClearsEdits() {
        Rig r = rig().withA();
        AppState app = r.app;
        r.dialogs.save = dir.resolve("p.scproj");
        r.save();
        app.beginEdit("a");
        app.commitEdit("a", painted(app.images().a().raw()));
        r.dialogs.answer = "discard";
        r.dialogs.project = dir.resolve("p.scproj");
        r.await(app.openProject());
        r.settle();
        assertTrue(app.edited().isEmpty());
        assertFalse(app.isDirty());
    }

    @Test
    void aSettingChangedInASessionIsPartOfDone() {
        // #76 E8b: the editor's Clean-up sets settings while it is open; Done is one step from the state at open.
        Rig r = rig().withA();
        AppState app = r.app;
        r.pause();
        app.beginEdit("a");
        app.patchSettings("detail", 20.0);
        RawImage edit = painted(app.images().a().raw());
        app.commitEdit("a", edit);
        assertEquals(1, app.past().size());
        app.undo();
        assertNull(app.editedOf("a"));
        assertEquals(50, app.settings().detail());
    }

    @Test
    void undoDoesNothingWhileTheEditorIsOpen() {
        Rig r = rig().withA();
        AppState app = r.app;
        r.pause();
        app.patchSettings("detail", 20.0);
        app.beginEdit("a");
        app.undo();
        assertEquals(20, app.settings().detail());
        assertEquals(1, app.past().size());
    }

    @Test
    void noImportWhileTheEditorIsOpen() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        app.importFromBytes(Rig.B, "b.png", null);
        assertTrue(app.images().added().isEmpty());
        assertTrue(app.isEditing());
    }

    @Test
    void removingNothingKeepsTheSession() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        app.removeImage("L9");
        assertTrue(app.isEditing());
    }

    @Test
    void anEditOfAnotherSizeIsRefused() {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        app.commitEdit("a", new RawImage(16, 16, new byte[16 * 16 * 4]));
        assertTrue(app.isEditing());
        assertNull(app.editedOf("a"));
    }

    @Test
    void editsSaveAndOpen() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        String b = r.addB();
        app.setPlacement("merge", b);
        r.settle();
        RawImage aEdit = painted(app.images().a().raw()), bEdit = painted(AppState.layerSlot(app.images(), b).raw());
        app.beginEdit("a");
        app.commitEdit("a", aEdit);
        app.beginEdit(b);
        app.commitEdit(b, bEdit);
        Path file = dir.resolve("e.scproj");
        r.dialogs.save = file;
        r.save();
        assertFalse(app.isDirty());
        assertTrue(Files.readString(file).contains("\"version\":3,"));

        app.newProject().join();
        r.await(app.openRecent(file));
        assertArrayEquals(Rig.A, app.images().a().bytes(), "the original stays");
        assertArrayEquals(aEdit.data(), app.editedOf("a").data());
        assertArrayEquals(bEdit.data(), app.editedOf(b).data());
        assertFalse(app.isDirty());
        assertNull(app.status());
        r.settle();
        assertEquals(idAt(app.result(), 0.75, 0.25), idAt(app.result(), 0.25, 0.25), "the run uses the opened edit");

        app.beginEdit("a");
        app.commitEdit("a", null);
        app.beginEdit(b);
        app.commitEdit(b, null);
        r.save();
        assertTrue(Files.readString(file).contains("\"version\":2,"), "no edits left: version 2 again");
    }

    @Test
    void anEditThatIsNotAnImageIsLeftOut() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        app.commitEdit("a", painted(app.images().a().raw()));
        Path file = dir.resolve("bad.scproj");
        r.dialogs.save = file;
        r.save();
        String text = Files.readString(file).replaceAll("\"edited\":\"[^\"]*\"", "\"edited\":\"AAAA\"");
        Files.writeString(file, text);

        app.newProject().join();
        r.await(app.openRecent(file));
        assertArrayEquals(Rig.A, app.images().a().bytes(), "the project opened");
        assertTrue(app.edited().isEmpty());
        assertEquals("warning", app.status().kind());
        assertEquals("Couldn't read the pixel edits of a.png. It opened as loaded.", app.status().text());
    }

    @Test
    void anOpenedEditOfAnotherSizeRunsAndCanBeClosed() throws Exception {
        Rig r = rig().withA();
        AppState app = r.app;
        app.beginEdit("a");
        app.commitEdit("a", painted(app.images().a().raw()));
        Path file = dir.resolve("size.scproj");
        r.dialogs.save = file;
        r.save();
        byte[] wide = new byte[16 * 8 * 4];
        for (int i = 0; i < wide.length; i++) wide[i] = (byte) (i % 4 == 3 ? 255 : i % 4 == 0 ? 200 : 40);
        String png = Base64.getEncoder().encodeToString(Png.encode(new RawImage(16, 8, wide)));
        Files.writeString(file, Files.readString(file).replaceAll("\"edited\":\"[^\"]*\"", "\"edited\":\"" + png + "\""));

        app.newProject().join();
        r.await(app.openRecent(file));
        assertEquals(16, app.editedOf("a").width());
        r.settle();
        assertEquals(2 * app.result().faceA.height(), app.result().faceA.width(), "the edit decides the size");
        assertTrue(app.beginEdit("a"));
        app.cancelEdit();
        assertFalse(app.isEditing(), "Cancel closes on an edit of another size");
        app.beginEdit("a");
        app.commitEdit("a", painted(app.editedOf("a")));
        assertFalse(app.isEditing(), "Done takes a copy of the edit's size");
    }
}
