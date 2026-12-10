package com.portablecreator.stratumchroma.services;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/**
 * The app's dialogs (electron/main.ts's dialog handlers and the themed Dialog, #70). The file pickers are
 * called on the ui thread and return null when cancelled; `ask` completes on the ui thread with the id of
 * the button pressed ("cancel" on Esc).
 */
public interface Dialogs {
    /** Import image: PNG, JPG or WebP. */
    Path openImage();

    /** Open project: a .scproj. */
    Path openProject();

    /** Save project, for a project that has no file yet. */
    Path saveProject(String suggestedName);

    /** Export 3MF / STL / Save SVG: `extension` is 3mf, stl or svg. */
    Path saveExport(String suggestedName, String extension);

    /** Save one SVG per color: the folder they go in. */
    Path chooseFolder();

    CompletableFuture<String> ask(AppState.Question q);
}
