package com.portablecreator.stratumchroma.app;

import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.value.WritableValue;
import javafx.scene.Node;
import javafx.util.Duration;

/** The app's moves (#235, design/README.md Motion): one ease-out tween, or none under reduced motion. */
final class Motion {
    private Motion() {}

    /** when the last tween started ends (System.nanoTime); the idle GC waits for it (#232) */
    private static volatile long busyUntil;

    /** Is a tween still playing? */
    static boolean busy() { return System.nanoTime() - busyUntil < 0; }

    /** The scene's reduced-motion preference (the platform's unless a scene overrides it). */
    static boolean reduced(Node n) {
        return n.getScene() != null ? n.getScene().getPreferences().isReducedMotion()
                : javafx.application.Platform.getPreferences().isReducedMotion();
    }

    /** Plays `t` once from where each value is to its end over `ms`, ease-out; under reduced motion sets them at once. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void tween(Node owner, Timeline t, double ms, KeyValue... ends) {
        t.stop();
        if (reduced(owner)) {
            for (KeyValue kv : ends) ((WritableValue) kv.getTarget()).setValue(kv.getEndValue());
            return;
        }
        KeyValue[] eased = new KeyValue[ends.length];
        for (int i = 0; i < ends.length; i++) eased[i] = new KeyValue((WritableValue) ends[i].getTarget(), ends[i].getEndValue(), Interpolator.EASE_OUT);
        t.getKeyFrames().setAll(new KeyFrame(Duration.millis(ms), eased));
        busyUntil = Math.max(busyUntil, System.nanoTime() + (long) (ms * 1_000_000));
        t.playFromStart();
    }

    /** `to` the nearest turn-equivalent angle to `from`, so a tween never winds round more than half a turn. */
    static double nearest(double from, double to) {
        return to + 360 * Math.round((from - to) / 360);
    }
}
