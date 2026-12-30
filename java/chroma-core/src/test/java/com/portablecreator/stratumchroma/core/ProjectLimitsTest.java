package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Project.AddedProjectImage;
import com.portablecreator.stratumchroma.core.Project.Images;
import com.portablecreator.stratumchroma.core.Project.ProjectException;
import com.portablecreator.stratumchroma.core.Project.ProjectFile;
import com.portablecreator.stratumchroma.core.Project.ProjectImage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Opening a project (#262): large images, the image cap, numbers past an int. */
class ProjectLimitsTest {
    static String file(byte[] a, int added) {
        List<AddedProjectImage> list = new ArrayList<>();
        for (int i = 1; i <= added; i++) list.add(new AddedProjectImage("l" + i + ".png", new byte[]{(byte) i}, "L" + i));
        return Project.buildProject(new ProjectFile("p", Types.DEFAULT_SETTINGS, Map.of(), new Images(new ProjectImage("a.png", a), list), null, null));
    }

    @Test
    void anImagePastJacksonsDefaultStringLimitOpens() throws Exception {
        byte[] big = new byte[15_100_000]; // 20.1M base64 chars, over Jackson's default 20M
        big[big.length - 1] = 42;
        String text = file(big, 0);
        ProjectFile back = Project.parseProject(text, "p.scproj");
        assertArrayEquals(big, back.images().a().bytes());
        assertEquals(Project.PROJECT_VERSION, Project.versionOf(text));
    }

    @Test
    void versionOfReadsTheField() {
        assertEquals(3, Project.versionOf("{\"app\":\"StratumChroma\",\"settings\":{\"version\":9},\"version\":3}"));
        assertEquals(Project.PROJECT_VERSION, Project.versionOf("not json"));
    }

    @Test
    void moreImagesThanAProjectHoldsAreRefused() throws Exception {
        assertEquals(Types.MAX_ADDED, Project.parseProject(file(new byte[]{1}, Types.MAX_ADDED), "p.scproj").images().added().size());
        ProjectException e = assertThrows(ProjectException.class, () -> Project.parseProject(file(new byte[]{1}, 30), "p.scproj"));
        assertEquals("Couldn't open p.scproj. It holds 31 images, and a project holds at most 8.", e.getMessage());
    }

    @Test
    void aNumberPastAnIntTakesTheDefault() throws Exception {
        String text = file(new byte[]{1}, 0)
                .replace("\"removedColors\":[]", "\"removedColors\":[3000000000,2]")
                .replace("\"order\":[]", "\"order\":[1e12]")
                .replace("\"colorIndex\":null", "\"colorIndex\":3000000000");
        assertTrue(text.contains("3000000000,2") && text.contains("1e12") && text.contains("\"colorIndex\":3000000000"), text);
        Types.Settings s = Project.parseProject(text, "p.scproj").settings();
        assertEquals(List.of(2), s.removedColors());
        assertEquals(List.of(), s.depth().order());
        assertNull(s.backing().colorIndex());
    }
}
