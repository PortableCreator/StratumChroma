package com.portablecreator.stratumchroma.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** #269: an isolated FxPlatform (--regress) keeps recent.json in its own folder and its preferences in memory. */
class FxPlatformIsolatedTest {
    @TempDir Path dir;

    @Test
    void anIsolatedPlatformLeavesTheUsersFolderAndPreferencesAlone() {
        String key = "fxPlatformIsolatedTest";
        String before = FxPlatform.userPrefs().get(key, null);
        FxPlatform platform = new FxPlatform(() -> null, dir);
        assertEquals(dir, platform.seams().userData());
        assertNull(platform.get(key));
        platform.put(key, "1");
        assertEquals("1", platform.get(key));
        assertEquals(before, FxPlatform.userPrefs().get(key, null), "the user's preferences are unchanged");
        platform.put(key, null);
        assertNull(platform.get(key));
    }
}
