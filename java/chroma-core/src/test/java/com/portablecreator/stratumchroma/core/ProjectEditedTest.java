package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Project.AddedProjectImage;
import com.portablecreator.stratumchroma.core.Project.Images;
import com.portablecreator.stratumchroma.core.Project.ProjectException;
import com.portablecreator.stratumchroma.core.Project.ProjectFile;
import com.portablecreator.stratumchroma.core.Project.ProjectImage;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.core.Types.Settings;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Project v3 (#76 E4): pixel edits in the file, and v2 whenever there are none. */
class ProjectEditedTest {
    static final byte[] A = {1, 2, 3}, B = {4, 5, 6}, A_EDIT = {7, 8}, B_EDIT = {9};

    static ProjectFile file(Map<String, byte[]> edited) {
        AddedImage layer = new AddedImage("L1", "merge", Types.DEFAULT_ADDED.mirror(), Types.DEFAULT_ADDED.mergeOpacity(),
                Types.DEFAULT_ADDED.transform(), Types.DEFAULT_ADDED.cleanup());
        Settings s = Project.withAdded(Types.DEFAULT_SETTINGS, List.of(layer));
        return new ProjectFile("p", s, Map.of(), new Images(new ProjectImage("a.png", A), List.of(new AddedProjectImage("b.png", B, "L1"))), null, edited);
    }

    @Test
    void noEditsWritesVersionTwoAsBefore() throws Exception {
        String none = Project.buildProject(file(null));
        assertEquals(none, Project.buildProject(file(Map.of())));
        assertTrue(none.contains("\"version\":2,"), none);
        assertFalse(none.contains("edited"));
        assertNull(Project.parseProject(none, "p.scproj").edited());
    }

    @Test
    void editsOnAAndALayerRoundTrip() throws Exception {
        String text = Project.buildProject(file(Map.of("a", A_EDIT, "L1", B_EDIT)));
        assertTrue(text.contains("\"version\":3,"), text);
        ProjectFile back = Project.parseProject(text, "p.scproj");
        assertEquals(2, back.edited().size());
        assertArrayEquals(A_EDIT, back.edited().get("a"));
        assertArrayEquals(B_EDIT, back.edited().get("L1"));
        assertArrayEquals(A, back.images().a().bytes(), "the original stays beside the edit");
        assertArrayEquals(B, back.images().added().get(0).bytes());
        assertEquals(text, Project.buildProject(back), "written again, the same file");
    }

    @Test
    void anEditThatIsNotBase64IsLeftOut() throws Exception {
        String text = Project.buildProject(file(Map.of("a", A_EDIT, "L1", B_EDIT)))
                .replace("\"edited\":\"" + java.util.Base64.getEncoder().encodeToString(A_EDIT) + "\"", "\"edited\":\"%%%\"");
        ProjectFile back = Project.parseProject(text, "p.scproj");
        assertEquals(List.of("L1"), List.copyOf(back.edited().keySet()));
        assertArrayEquals(A, back.images().a().bytes());
    }

    @Test
    void aVersionTwoFileIgnoresEditFields() throws Exception {
        String text = Project.buildProject(file(Map.of("a", A_EDIT))).replace("\"version\":3,", "\"version\":2,");
        assertNull(Project.parseProject(text, "p.scproj").edited());
    }

    @Test
    void effectsRoundTripBesideTheirEdit() throws Exception {
        List<Effects.Effect> fx = List.of(Effects.Effect.noise(40, "guided"), Effects.Effect.transparent(List.of("#ffffff", "#cccccc"), 12, true).labelled(Effects.FROM_PROJECT),
                Effects.Effect.replace("#000000", "#ff0000", 5), Effects.Effect.flatten(6));
        ProjectFile f = file(Map.of("a", A_EDIT, "L1", B_EDIT));
        String text = Project.buildProject(new ProjectFile(f.name(), f.settings(), f.overrides(), f.images(), null, f.edited(), Map.of("L1", fx, "a", List.of())));
        assertTrue(text.contains("\"effects\":[{\"kind\":\"noise\",\"level\":40,\"method\":\"guided\"}"), text);
        ProjectFile back = Project.parseProject(text, "p.scproj");
        assertEquals(Map.of("L1", fx), back.effects(), "an empty list is not written");
        assertEquals(text, Project.buildProject(back));
    }

    @Test
    void aVersionThreeFileWithoutEffectsOpens() throws Exception {
        ProjectFile back = Project.parseProject(Project.buildProject(file(Map.of("a", A_EDIT))), "p.scproj");
        assertArrayEquals(A_EDIT, back.edited().get("a"));
        assertNull(back.effects());
    }

    @Test
    void aBadEffectIsLeftOut() throws Exception {
        ProjectFile f = file(Map.of("a", A_EDIT));
        String text = Project.buildProject(new ProjectFile(f.name(), f.settings(), f.overrides(), f.images(), null, f.edited(),
                Map.of("a", List.of(Effects.Effect.sharpen(30), Effects.Effect.contrast(50)))));
        text = text.replace("{\"kind\":\"sharpen\",\"level\":30}", "{\"kind\":\"sharpen\",\"level\":300},{\"kind\":\"blur\"},7,"
                + "{\"kind\":\"noise\",\"level\":5,\"method\":\"box\"},{\"kind\":\"transparent\",\"hex\":\"white\",\"tolerance\":5,\"backgroundOnly\":false}");
        assertEquals(List.of(Effects.Effect.contrast(50)), Project.parseProject(text, "p.scproj").effects().get("a"));
    }

    @Test
    void aNewerVersionIsRefused() {
        String text = Project.buildProject(file(null)).replace("\"version\":2,", "\"version\":4,");
        ProjectException e = assertThrows(ProjectException.class, () -> Project.parseProject(text, "p.scproj"));
        assertEquals("p.scproj was saved by a newer StratumChroma. Update the app to open it.", e.getMessage());
    }

    @Test
    void pngKeepsEveryRgbaValue() throws Exception {
        int w = 3, h = 2;
        byte[] d = new byte[w * h * 4];
        for (int i = 0; i < d.length; i++) d[i] = (byte) (i * 37);
        d[3] = 0; // clear, with color under it
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(Png.encode(new RawImage(w, h, d))));
        assertEquals(w, img.getWidth());
        assertEquals(h, img.getHeight());
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int[] px = img.getRaster().getPixel(x, y, (int[]) null);
                int o = (y * w + x) * 4;
                for (int c = 0; c < 4; c++) assertEquals(d[o + c] & 255, px[c], "pixel " + x + "," + y + " channel " + c);
            }
    }
}
