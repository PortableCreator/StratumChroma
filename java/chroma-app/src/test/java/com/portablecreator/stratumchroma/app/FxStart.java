package com.portablecreator.stratumchroma.app;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import javafx.application.Platform;

/** Starts JavaFX once for the FX tests, or skips them where it can't start (a Linux build without X). */
final class FxStart {
    private static String failed; // why the first start failed, or null once it worked
    private static boolean tried;

    private FxStart() {}

    /** After a failed start, a second Platform.startup says "already initialized" and every runLater then waits forever. */
    static synchronized void orSkip() {
        if (!tried) {
            tried = true;
            try { Platform.startup(() -> {}); } catch (IllegalStateException alreadyRunning) {
            } catch (RuntimeException noDisplay) {
                failed = String.valueOf(noDisplay.getMessage());
            }
            // the other FX tests' windows closing must not end the toolkit under the next one
            if (failed == null) Platform.setImplicitExit(false);
        }
        assumeTrue(failed == null, "JavaFX can't start here: " + failed);
    }
}
