package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Decoder;
import com.portablecreator.stratumchroma.services.Dialogs;
import com.portablecreator.stratumchroma.services.Prefs;
import com.portablecreator.stratumchroma.services.Scheduler;
import javafx.application.Platform;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * The JavaFX side of AppState's seams (#164 3b): file choosers, the question dialog (#70), JavaFX's
 * image decoding, java.util.prefs for what localStorage held, and a per-user folder for recent.json.
 */
final class FxPlatform implements Dialogs, Decoder, Prefs {
    private final Supplier<Window> window;
    /** The user's preferences, or null while isolated: then they live in `memory`. */
    private final java.util.prefs.Preferences prefs;
    private final java.util.Map<String, String> memory = new java.util.concurrent.ConcurrentHashMap<>();
    /** null for the user's own folder (userData()) */
    private final Path isolated;
    private Path lastFolder;
    /** For --regress: what the pickers return and the questions answer, in order; empty means ask the user. */
    final java.util.ArrayDeque<Path> scriptedPaths = new java.util.ArrayDeque<>();
    final java.util.ArrayDeque<String> scriptedAnswers = new java.util.ArrayDeque<>();
    /** How many questions have been asked, scripted or not. */
    int asked;

    FxPlatform(Supplier<Window> window) { this(window, null); }

    /** With `isolated` set (--regress, #269) recent.json goes there and the preferences stay in memory: the user's are never touched. */
    FxPlatform(Supplier<Window> window, Path isolated) {
        this.window = window;
        this.isolated = isolated;
        this.prefs = isolated == null ? userPrefs() : null;
    }

    static java.util.prefs.Preferences userPrefs() { return java.util.prefs.Preferences.userNodeForPackage(FxPlatform.class); }

    AppState.Seams seams() {
        Executor ui = Platform::runLater;
        return new AppState.Seams(ui, Executors.newSingleThreadExecutor(r -> daemon(r, "pipeline")), Executors.newSingleThreadExecutor(r -> daemon(r, "helper")),
                Scheduler.system(), this, this, this, isolated != null ? isolated : userData(), App.VERSION);
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    /** %APPDATA%\StratumChroma on Windows, ~/.config/stratumchroma elsewhere: where recent.json lives. */
    static Path userData() {
        String appData = System.getenv("APPDATA");
        Path dir = appData != null ? Path.of(appData, "StratumChroma") : Path.of(System.getProperty("user.home"), ".config", "stratumchroma");
        try { Files.createDirectories(dir); } catch (java.io.IOException ignored) { }
        return dir;
    }

    // ---- Dialogs ----

    private FileChooser chooser(String title, String what, String... patterns) {
        FileChooser fc = new FileChooser();
        fc.setTitle(title);
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(what, patterns));
        if (lastFolder != null && Files.isDirectory(lastFolder)) fc.setInitialDirectory(lastFolder.toFile());
        return fc;
    }

    private Path remember(File f) {
        if (f == null) return null;
        lastFolder = f.toPath().getParent();
        return f.toPath();
    }

    /** Add image picks several at once (#149): the app imports each in turn. */
    List<Path> openImages() {
        if (!scriptedPaths.isEmpty()) return List.of(scriptedPaths.poll());
        List<File> files = chooser("Add image", "Images", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.bmp").showOpenMultipleDialog(window.get());
        if (files == null) return List.of();
        remember(files.get(0));
        return files.stream().map(File::toPath).toList();
    }

    @Override public Path openProject() { if (!scriptedPaths.isEmpty()) return scriptedPaths.poll(); return remember(chooser("Open project", "StratumChroma project", "*.scproj").showOpenDialog(window.get())); }

    @Override public Path saveProject(String suggestedName) {
        if (!scriptedPaths.isEmpty()) return scriptedPaths.poll();
        FileChooser fc = chooser("Save project", "StratumChroma project", "*.scproj");
        fc.setInitialFileName(suggestedName.endsWith(".scproj") ? suggestedName : suggestedName + ".scproj");
        return remember(fc.showSaveDialog(window.get()));
    }

    @Override public Path saveExport(String suggestedName, String extension) {
        if (!scriptedPaths.isEmpty()) return scriptedPaths.poll();
        String ext = extension.startsWith(".") ? extension.substring(1) : extension;
        FileChooser fc = chooser("Save " + ext.toUpperCase(), ext.toUpperCase(), "*." + ext);
        fc.setInitialFileName(suggestedName.endsWith("." + ext) ? suggestedName : suggestedName + "." + ext);
        return remember(fc.showSaveDialog(window.get()));
    }

    @Override public Path chooseFolder() {
        if (!scriptedPaths.isEmpty()) return scriptedPaths.poll();
        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle("Save one SVG per color");
        if (lastFolder != null && Files.isDirectory(lastFolder)) dc.setInitialDirectory(lastFolder.toFile());
        return remember(dc.showDialog(window.get()));
    }

    /** The in-window dialog (#70); set once the window is built. */
    Overlay overlay;

    /** "Save changes to X?" in the themed dialog, over the window (design/components/Dialog). */
    @Override public CompletableFuture<String> ask(AppState.Question q) {
        asked++;
        if (!scriptedAnswers.isEmpty()) return CompletableFuture.completedFuture(scriptedAnswers.poll());
        CompletableFuture<String> answer = new CompletableFuture<>();
        Platform.runLater(() -> overlay.ask(q).whenComplete((id, e) -> answer.complete(e == null ? id : "cancel")));
        return answer;
    }

    /** Shows a saved file in the system's file manager (#61's "Show in folder"). */
    static void showInFolder(Path path) {
        if (path == null) return;
        Thread.ofVirtual().start(() -> {
            try {
                java.awt.Desktop d = java.awt.Desktop.getDesktop();
                if (d.isSupported(java.awt.Desktop.Action.BROWSE_FILE_DIR)) d.browseFileDirectory(path.toFile());
                else d.open(path.getParent().toFile());
            } catch (Exception ignored) {
                // Nothing to do: the path is in the notice.
            }
        });
    }

    // ---- Decoder ----

    @Override public RawImage decode(byte[] bytes, String name) { return Pix.decode(bytes); }

    /** The recent list's thumbnail: side A at 64 px, as a PNG data URL (Electron's form, which JavaFX's Image reads). */
    @Override public String thumbnail(RawImage a) {
        if (a == null) return null;
        double k = Math.min(1, 64.0 / Math.max(a.width(), a.height()));
        int w = Math.max(1, (int) Math.round(a.width() * k)), h = Math.max(1, (int) Math.round(a.height() * k));
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        byte[] d = a.data();
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = (Math.min(a.height() - 1, (int) (y / k)) * a.width() + Math.min(a.width() - 1, (int) (x / k))) * 4;
                img.setRGB(x, y, (d[i + 3] & 255) << 24 | (d[i] & 255) << 16 | (d[i + 1] & 255) << 8 | d[i + 2] & 255);
            }
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(img, "png", out);
            return "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (java.io.IOException e) {
            return null;
        }
    }

    // ---- Prefs ----

    @Override public String get(String key) { return prefs == null ? memory.get(key) : prefs.get(key, null); }

    @Override public void put(String key, String value) {
        if (prefs == null) {
            if (value == null) memory.remove(key);
            else memory.put(key, value);
        } else if (value == null) prefs.remove(key);
        else prefs.put(key, value);
    }
}
