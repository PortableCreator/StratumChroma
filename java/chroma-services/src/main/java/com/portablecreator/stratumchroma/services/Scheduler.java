package com.portablecreator.stratumchroma.services;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** setTimeout and Date.now, so the debounce and the undo bursts are deterministic in tests. */
public interface Scheduler {
    long nowMs();

    /** Runs `task` (on any thread) after `delayMs`; the returned Runnable cancels it. */
    Runnable schedule(long delayMs, Runnable task);

    /** The wall clock and one daemon timer thread. */
    static Scheduler system() {
        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "debounce");
            t.setDaemon(true);
            return t;
        });
        return new Scheduler() {
            @Override public long nowMs() { return System.currentTimeMillis(); }

            @Override public Runnable schedule(long delayMs, Runnable task) {
                var f = timer.schedule(task, delayMs, TimeUnit.MILLISECONDS);
                return () -> f.cancel(false);
            }
        };
    }
}
