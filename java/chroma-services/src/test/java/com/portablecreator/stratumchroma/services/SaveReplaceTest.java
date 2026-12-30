package com.portablecreator.stratumchroma.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Save writes a temp file beside the project and moves it over (#262). */
class SaveReplaceTest {
    @TempDir Path dir;

    @Test
    void replacesTheFileAndLeavesNoTemp() throws Exception {
        Path f = dir.resolve("p.scproj");
        Files.writeString(f, "old");
        AppState.writeReplacing(f, "new");
        assertEquals("new", Files.readString(f, StandardCharsets.UTF_8));
        try (var files = Files.list(dir)) { assertEquals(1, files.count()); }
    }

    @Test
    void aFailedTempWriteLeavesTheOldFile() throws Exception {
        Path f = dir.resolve("p.scproj");
        Files.writeString(f, "old");
        Files.createDirectory(dir.resolve("p.scproj.tmp")); // the temp can't be written; an in-place write would succeed
        assertThrows(IOException.class, () -> AppState.writeReplacing(f, "new"));
        assertEquals("old", Files.readString(f, StandardCharsets.UTF_8));
    }
}
