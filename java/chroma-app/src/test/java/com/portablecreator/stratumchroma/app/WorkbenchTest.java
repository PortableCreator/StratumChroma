package com.portablecreator.stratumchroma.app;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkbenchTest {
    @Test
    void filesPastTheLimitAreNamedInOneWarning() {
        assertEquals("x.png wasn't added. A project holds 8 images. Remove one to add another.", Workbench.tooMany(List.of("x.png")));
        assertEquals("x.png, y.jpg and z.png weren't added. A project holds 8 images. Remove one to add another.",
                Workbench.tooMany(List.of("x.png", "y.jpg", "z.png")));
    }
}
