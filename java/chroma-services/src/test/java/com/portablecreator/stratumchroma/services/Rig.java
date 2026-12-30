package com.portablecreator.stratumchroma.services;

import com.portablecreator.stratumchroma.core.Types.RawImage;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** An AppState on a fake clock and hand-run executors: every run happens on the test's thread, when the test says. */
final class Rig {
    /** setTimeout on a clock the test moves. */
    static final class Clock implements Scheduler {
        record Task(long due, long seq, Runnable run, boolean[] cancelled) {}
        long now = 1_000_000;
        long seq;
        final List<Task> tasks = new ArrayList<>();

        @Override public long nowMs() { return now; }

        @Override public Runnable schedule(long delayMs, Runnable task) {
            boolean[] cancelled = {false};
            tasks.add(new Task(now + delayMs, seq++, task, cancelled));
            return () -> cancelled[0] = true;
        }

        boolean pending() {
            tasks.removeIf(t -> t.cancelled()[0]);
            return !tasks.isEmpty();
        }

        void advance(long ms) {
            long to = now + ms;
            while (true) {
                tasks.removeIf(t -> t.cancelled()[0]);
                Task next = null;
                for (Task t : tasks) if (t.due() <= to && (next == null || t.due() < next.due() || (t.due() == next.due() && t.seq() < next.seq()))) next = t;
                if (next == null) break;
                tasks.remove(next);
                now = Math.max(now, next.due());
                next.run().run();
            }
            now = to;
        }
    }

    /** An executor that holds its tasks until drained. */
    static final class Queue implements Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        int ran;

        @Override public void execute(Runnable r) { tasks.add(r); }

        /** Runs the oldest task; false when there is none. */
        boolean step() {
            Runnable r = tasks.poll();
            if (r == null) return false;
            ran++;
            r.run();
            return true;
        }

        void drain() { while (step()) {} }
    }

    static class FakeDialogs implements Dialogs {
        Path project, save, export, folder;
        String answer = "cancel";
        final List<AppState.Question> asked = new ArrayList<>();

        @Override public Path openProject() { return project; }
        @Override public Path saveProject(String suggestedName) { return save; }
        @Override public Path saveExport(String suggestedName, String extension) { return export; }
        @Override public Path chooseFolder() { return folder; }

        @Override public CompletableFuture<String> ask(AppState.Question q) {
            asked.add(q);
            return CompletableFuture.completedFuture(answer);
        }
    }

    /** "Files" are 4 bytes of size and then RGBA. */
    static final Decoder DECODER = (bytes, name) -> {
        if (name.startsWith("huge")) throw new OutOfMemoryError("Java heap space"); // too large to decode (#263)
        if (bytes.length > 8 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') return png(bytes, name); // an edit saved by Png
        int w = ((bytes[0] & 255) << 8) | (bytes[1] & 255), h = ((bytes[2] & 255) << 8) | (bytes[3] & 255);
        if (bytes.length != 4 + w * h * 4) throw new IllegalArgumentException("Couldn't read " + name + ".");
        byte[] data = new byte[w * h * 4];
        System.arraycopy(bytes, 4, data, 0, data.length);
        return new RawImage(w, h, data);
    };

    static RawImage png(byte[] bytes, String name) {
        try {
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            int w = img.getWidth(), h = img.getHeight();
            byte[] data = new byte[w * h * 4];
            int[] px = new int[4];
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++) {
                    img.getRaster().getPixel(x, y, px);
                    for (int c = 0; c < 4; c++) data[(y * w + x) * 4 + c] = (byte) px[c];
                }
            return new RawImage(w, h, data);
        } catch (java.io.IOException | RuntimeException e) {
            throw new IllegalArgumentException("Couldn't read " + name + ".");
        }
    }

    /** A 32x32 file of four flat quadrants, top-left, top-right, bottom-left, bottom-right. */
    static byte[] quadrants(int... rgb) {
        int n = 32;
        byte[] out = new byte[4 + n * n * 4];
        out[1] = (byte) n;
        out[3] = (byte) n;
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                int c = rgb[(y < n / 2 ? 0 : 2) + (x < n / 2 ? 0 : 1)], o = 4 + (y * n + x) * 4;
                out[o] = (byte) (c >> 16);
                out[o + 1] = (byte) (c >> 8);
                out[o + 2] = (byte) c;
                out[o + 3] = (byte) 255;
            }
        return out;
    }

    static final byte[] A = quadrants(0xE63946, 0x1D3557, 0xF1FAEE, 0x2A9D8F);
    static final byte[] B = quadrants(0xFFB703, 0x8338EC, 0x06D6A0, 0x111111);

    final Clock clock = new Clock();
    final Queue worker = new Queue(), helper = new Queue();
    final FakeDialogs dialogs = new FakeDialogs();
    final Map<String, String> prefs = new HashMap<>();
    final AppState app;

    Rig(Path userData) {
        Prefs p = new Prefs() {
            @Override public String get(String key) { return prefs.get(key); }
            @Override public void put(String key, String value) { prefs.put(key, value); }
        };
        app = new AppState(new AppState.Seams(Runnable::run, worker, helper, clock, dialogs, DECODER, p, userData, "0.0.0-test"));
    }

    /** Lets every timer fire and every queued task run, until nothing is left. */
    void settle() {
        do {
            clock.advance(1000);
            worker.drain();
            helper.drain();
        } while (clock.pending() || !worker.tasks.isEmpty() || !helper.tasks.isEmpty());
    }

    /** Runs the helper's queued file work (#231), then waits for `f`, which completes once that work landed. */
    <T> T await(java.util.concurrent.CompletableFuture<T> f) {
        helper.drain();
        return f.join();
    }

    /** Saves and lets the helper write the file. */
    void save() { await(app.saveProject()); }

    /** Past the undo burst, so the next edit is a step of its own. */
    void pause() { clock.advance(AppState.UNDO_BURST_MS + 100); }

    Rig withA() {
        app.importFromBytes(A, "a.png", null);
        settle();
        return this;
    }

    String addB() {
        app.importFromBytes(B, "b.png", null);
        settle();
        return app.settings().added().getLast().id();
    }
}
