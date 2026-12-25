package com.portablecreator.stratumchroma.services;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portablecreator.stratumchroma.core.Color;
import com.portablecreator.stratumchroma.core.Depth;
import com.portablecreator.stratumchroma.core.Effects;
import com.portablecreator.stratumchroma.core.Effects.Effect;
import com.portablecreator.stratumchroma.core.Pipeline;
import com.portablecreator.stratumchroma.core.Pipeline.BuiltModel;
import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Pipeline.PipelineInput;
import com.portablecreator.stratumchroma.core.Png;
import com.portablecreator.stratumchroma.core.Project;
import com.portablecreator.stratumchroma.core.Shapes;
import com.portablecreator.stratumchroma.core.Stl;
import com.portablecreator.stratumchroma.core.Svg;
import com.portablecreator.stratumchroma.core.Svg.SvgArt;
import com.portablecreator.stratumchroma.core.Svg.SvgGroup;
import com.portablecreator.stratumchroma.core.ThreeMf;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.Cleanup;
import com.portablecreator.stratumchroma.core.Types.DepthSettings;
import com.portablecreator.stratumchroma.core.Types.Guides;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.core.Types.Settings;
import com.portablecreator.stratumchroma.core.Types.SizeSettings;
import com.portablecreator.stratumchroma.core.Zip;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;

/**
 * The app's state and every action on it: the port of src/state/store.ts (zustand), behaviour for
 * behaviour. Every field is read and changed on the `ui` executor; listeners run there after each change.
 * The pipeline runs on `worker` (one thread; the Electron filter pool is not ported, #160), the load's
 * Max colors suggestion on `helper` (#118).
 *
 * Left out, as the browser or Electron did them: localStorage (Prefs), the window's close guard
 * (isDirty() and requestClose() for the app), main's path grants (#99, no sandbox here), object URLs
 * and re-decoding a swapped image into the worker (the slots hold the decoded pixels).
 */
public final class AppState {
    /** How many images may be added besides A (#74): letters A to H.
     *  shortcut: a fixed cap, as each image is held decoded; measure memory before raising it. */
    public static final int MAX_ADDED = 7;
    static final int UNDO_LIMIT = 100;
    /** changes closer together than this are one step, so a slider drag undoes at once */
    public static final long UNDO_BURST_MS = 500;
    /** the slider README asks for ~150ms */
    public static final long DEBOUNCE_MS = 150;
    /** How long a dragged slider must rest before it runs (#118). */
    static final long SLIDER_SETTLE_MS = 300;
    static final int VIEW_STEP = 256;
    static final int RECENT_MAX = 8;
    static final String RULERS = "stratumchroma.rulers";
    static final String PROCESSING = "stratumchroma.processing";

    // ---- the state's shapes ----

    /** A loaded image: its file as read (saved into the project) and its pixels. */
    public record ImageSlot(String name, Path path, int width, int height, int byteSize, byte[] bytes, RawImage raw) {}

    public record Layer(String id, ImageSlot slot) {}

    /** A, and the added images in load order by id (#74); settings.added is the layer order. */
    public record Images(ImageSlot a, List<Layer> added) {}

    public record Status(String kind, String text, Path path) {
        public Status(String kind, String text) { this(kind, text, null); }
    }

    public record Action(String id, String label) {}

    /** A question for the Dialog (#70); the last action is the primary. */
    public record Question(String title, String body, List<Action> actions) {}

    /** The eyedropper armed for a palette row (index) or the Shape's base (#56). */
    public record Picking(Integer index, boolean base) {
        public static Picking row(int index) { return new Picking(index, false); }
        public static final Picking BASE = new Picking(null, true);
    }

    public record RecentProject(String path, String name, long savedAt, String thumb) {}

    /** What one undo step restores. Images are not in it; adding, removing or swapping one clears the history.
     *  The pixel edits are (#76), so Done and Revert edits undo like any change. */
    public record Edit(Settings settings, Map<Integer, String> overrides, Map<String, Edited> edited) {}

    /** One image's pixel edit (#76): its pixels as edited, and the effects among the edits, in order (E8), which
     *  the palette replays on the original. */
    public record Edited(RawImage pixels, List<Effect> effects) {}

    /** What the project looked like at the last new / open / save, compared by reference. */
    public record Snapshot(Images images, Settings settings, Map<Integer, String> overrides, Map<String, Edited> edited) {}

    /** Settings > Image processing (#123). Remembered; it sized the Electron filter pool, which is not ported (#160). */
    public enum Processing { off, balanced, fast }

    /** Everything the state reaches outside itself. */
    public record Seams(Executor ui, Executor worker, Executor helper, Scheduler scheduler, Dialogs dialogs, Decoder decoder,
                        Prefs prefs, Path userData, String appVersion) {}

    // ---- the state ----

    private String projectName = "untitled";
    private Path projectPath;
    /** a project converted on open (#76 E8): its file is copied once to this backup before the first save overwrites it; null for none */
    private Path backupOnSave;
    private List<RecentProject> recent = List.of();
    private static final Images NO_IMAGES = new Images(null, List.of());
    private static final Map<String, Edited> NO_EDITS = Map.of();
    // A fresh app starts clean: the same references as the snapshot.
    private Images images = NO_IMAGES;
    private Settings settings = Types.DEFAULT_SETTINGS;
    private Map<Integer, String> overrides = emptyOverrides();
    /** Pixel edits (#76) by image key ('a' or a layer id): each image as edited, in place of its slot's pixels in
     *  every run. Here, not in ImageSlot, since a change of images clears the undo history and an edit undoes. */
    private Map<String, Edited> edited = NO_EDITS;
    private Snapshot clean = new Snapshot(images, settings, overrides, edited);
    private List<Edit> past = List.of(), future = List.of();

    private ImageResult result;
    private BuiltModel model;
    private boolean modelStale, autoRender, outputOpen;
    private SvgArt svg;
    /** What the shown SVG was traced from: the run's Snapshot, so a finer view alone does not trace again. */
    private Snapshot svgFrom;
    private boolean running, exporting;
    /** A path was picked for an export whose model is still being built (#234). */
    private boolean exportQueued;
    /** The image A whose Max colors suggestion (#68) has not landed yet: another change to the picture is coming. */
    private ImageSlot suggestingFor;
    private Status status;
    /** File work off the ui thread (#231): images being read, the open that may still land, the save being written. */
    private int importing;
    private Object opening;
    private CompletableFuture<Void> saving;
    /** Which project is open: replaced by New and by an open landing, so file work begun on another never lands in it. */
    private Object project = new Object();

    private String modelView = "iso";
    private boolean libraryOpen, rulers;
    private Processing processing;
    private RGB focusColor;
    private String selectedSide = "a";
    private String editing;
    /** The image the pixel editor is open on (#76). */
    private String editingKey;
    private Runnable editFlush;
    /** A run was asked for while the editor was open; it runs when the editor closes. */
    private boolean heldRun;
    /** The image the editor opens on next as this session ends (#256, `switchEdit`); null for none. */
    private String switchTo;
    /** An emit that records only: the editor goes from one image to the next without showing it closed between. */
    private boolean quiet;
    private Picking picking;
    private boolean altHeld;
    private String altHex;
    private Question question;
    private Integer autoColors;

    // ---- the store module's own variables ----

    private final Seams env;
    private final List<Runnable> listeners = new ArrayList<>();
    private final List<Runnable> watchers = new ArrayList<>();
    private Images seenImages = images;
    private Settings seenSettings = settings;
    private Map<Integer, String> seenOverrides = overrides;
    private Map<String, Edited> seenEdited = edited;
    private long lastEdit = Long.MIN_VALUE;
    private boolean restoring;
    /** The Result pane's size on screen in device px, rounded up to VIEW_STEP (#118); 0 until a pane reports. */
    private int viewNeed;
    /** What the last run drew the view for. */
    private int viewDrawn;
    private Runnable runTimer;
    /** A pointer is down on a slider. */
    private boolean sliding;
    private boolean inFlight, again;
    /** a model was asked for (Render model, Export) and not built yet */
    private boolean wantModel;
    private List<CompletableFuture<Void>> modelWaiters = new ArrayList<>();
    /** the worker's last image stage and its settings, which Render model builds on */
    private ImageResult lastImage;
    private Settings lastSettings;
    /** What the last finished image run was made from: a run from the same is only a resize (a finer view). */
    private Snapshot lastRunFrom;
    /** The run in flight builds the output (the model: Auto-render, Render model, an export; or the SVG's trace),
     *  not only the picture. */
    private boolean buildingModel;

    public AppState(Seams env) {
        this.env = env;
        rulers = "1".equals(env.prefs().get(RULERS));
        String p = env.prefs().get(PROCESSING);
        processing = "off".equals(p) || "fast".equals(p) ? Processing.valueOf(p) : Processing.balanced;
    }

    // ---- reading ----

    public String projectName() { return projectName; }
    public Path projectPath() { return projectPath; }
    public List<RecentProject> recent() { return recent; }
    public Images images() { return images; }
    public Settings settings() { return settings; }
    public Map<Integer, String> overrides() { return overrides; }
    /** Every pixel edit, by image key (#76). */
    public Map<String, Edited> edited() { return edited; }
    /** The image `key` as edited, or null when it has no edit. */
    public RawImage editedOf(String key) { String k = editKey(key); Edited e = k == null ? null : edited.get(k); return e == null ? null : e.pixels(); }
    /** The effects image `key`'s edit applied, in order (#76 E8); empty when none. */
    public List<Effect> effectsOf(String key) { String k = editKey(key); Edited e = k == null ? null : edited.get(k); return e == null ? List.of() : e.effects(); }
    /** The pixel editor is open (#76); not editing(), which is the image settings panel. */
    public boolean isEditing() { return editingKey != null; }
    /** the helper thread, for the image editor's Apply (#250) */
    public java.util.concurrent.Executor helper() { return env.helper(); }
    public String editingKey() { return editingKey; }
    public Snapshot clean() { return clean; }
    public List<Edit> past() { return past; }
    public List<Edit> future() { return future; }
    public ImageResult result() { return result; }
    public BuiltModel model() { return model; }
    public boolean modelStale() { return modelStale; }
    public boolean autoRender() { return autoRender; }
    public boolean outputOpen() { return outputOpen; }
    public SvgArt svg() { return svg; }
    public boolean running() { return running; }
    /** A freshly loaded A's Max colors suggestion is still to land (#230). */
    public boolean suggesting() { return suggestingFor != null && suggestingFor == images.a(); }
    public boolean buildingModel() { return buildingModel; }
    public boolean exporting() { return exporting; }
    /** Images are being read, a project opened or saved (#231). */
    public boolean busy() { return importing > 0 || opening != null || saving != null; }
    public Status status() { return status; }
    public String modelView() { return modelView; }
    public boolean libraryOpen() { return libraryOpen; }
    public boolean rulers() { return rulers; }
    public Processing processing() { return processing; }
    public RGB focusColor() { return focusColor; }
    public String selectedSide() { return selectedSide; }
    public String editing() { return editing; }
    public Picking picking() { return picking; }
    public boolean altHeld() { return altHeld; }
    public String altHex() { return altHex; }
    public Question question() { return question; }
    public Integer autoColors() { return autoColors; }
    /** the settings the last run (or Render model) ran with */
    Settings lastRunSettings() { return lastSettings; }

    /** Called on the ui executor after every change. */
    public void addListener(Runnable r) { listeners.add(r); }

    /** Derived: anything changed since the last new / open / save? */
    public boolean isDirty() {
        return images != clean.images() || settings != clean.settings() || overrides != clean.overrides() || edited != clean.edited();
    }

    /** Derived: is depth vetoed by the back-face rule right now? The last result knows best. */
    public boolean depthBlocked() {
        return result != null ? result.depthBlocked : Pipeline.depthIsBlocked(settings, !images.added().isEmpty());
    }

    /** The image `key` names: A, or an added image by id ('b' is the first, #74). */
    public static ImageSlot slotOf(Images images, Settings settings, String key) {
        if (key.equals("a")) return images.a();
        AddedImage e = Types.layerOf(settings, key);
        return layerSlot(images, e == null ? null : e.id());
    }

    /** The letter shown for an image: A for the base, else its layer's, which stays put when layers move (#79). */
    public static String letterOf(Settings settings, String key) {
        if (key.equals("a")) return "A";
        AddedImage e = Types.layerOf(settings, key);
        return e != null ? Types.letterOfId(e.id()) : "?";
    }

    /** An added image's slot, by its id (#74). */
    public static ImageSlot layerSlot(Images images, String id) {
        for (Layer x : images.added()) if (x.id().equals(id)) return x.slot();
        return null;
    }

    // ---- the subscription: undo, image changes, listeners ----

    /**
     * What store.ts's useApp.subscribe did after each set: every settings or overrides change is recorded
     * here rather than in each action, so a new action cannot forget to be undoable.
     */
    private void emit() {
        // While the pixel editor is open (#76) its Clean-up settings are no step of their own: Done records one
        // step from the state at open, so the seen state stays there until it closes.
        boolean held = images == seenImages && editingKey != null;
        if (held) {
            // nothing to record
        } else if (images != seenImages) {
            // A model of another base image is not this project's, out of date or not.
            if (images.a() != seenImages.a() && (model != null || svg != null || outputOpen)) {
                model = null;
                svg = null;
                outputOpen = false;
            }
            // Undo steps hold cluster ids and placements for the images they were made on.
            past = List.of();
            future = List.of();
            // So does an armed eyedropper: its row index names a cluster of the old palette.
            picking = null;
        } else if (!restoring && (settings != seenSettings || overrides != seenOverrides || edited != seenEdited)) {
            long now = env.scheduler().nowMs();
            boolean burst = lastEdit != Long.MIN_VALUE && now - lastEdit < UNDO_BURST_MS;
            lastEdit = now;
            if (!burst) {
                List<Edit> p = new ArrayList<>(past);
                p.add(new Edit(seenSettings, seenOverrides, seenEdited));
                past = List.copyOf(p.subList(Math.max(0, p.size() - UNDO_LIMIT), p.size()));
                future = List.of();
            }
        }
        seenImages = images;
        if (!held) {
            seenSettings = settings;
            seenOverrides = overrides;
            seenEdited = edited;
        }
        if (quiet) return;
        for (Runnable w : List.copyOf(watchers)) w.run();
        for (Runnable l : List.copyOf(listeners)) l.run();
    }

    /** Completes (on the ui executor) once `cond` holds after a change, or at once. */
    private CompletableFuture<Void> when(BooleanSupplier cond) {
        CompletableFuture<Void> f = new CompletableFuture<>();
        if (cond.getAsBoolean()) { f.complete(null); return f; }
        Runnable[] self = new Runnable[1];
        self[0] = () -> {
            if (!cond.getAsBoolean()) return;
            watchers.remove(self[0]);
            f.complete(null);
        };
        watchers.add(self[0]);
        return f;
    }

    private static Map<Integer, String> emptyOverrides() { return Collections.unmodifiableMap(new LinkedHashMap<>()); }

    private void fail(Throwable err) {
        Throwable e = err instanceof CompletionException && err.getCause() != null ? err.getCause() : err;
        status = new Status("danger", e.getMessage() != null ? e.getMessage() : String.valueOf(e));
    }

    // ---- runs ----

    private void schedule() { schedule(DEBOUNCE_MS); }

    private void schedule(long delay) {
        // No run while the pixel editor is open (#76): closing it runs once.
        if (editingKey != null) { heldRun = true; return; }
        if (runTimer != null) runTimer.run();
        // A slider being dragged runs once it has stopped moving, not on every step (#118).
        Runnable[] handle = new Runnable[1];
        handle[0] = env.scheduler().schedule(sliding ? Math.max(delay, SLIDER_SETTLE_MS) : delay, () -> env.ui().execute(() -> {
            if (runTimer != handle[0]) return; // cancelled after it fired
            runTimer = null;
            regenerate();
        }));
        runTimer = handle[0];
    }

    /** A pointer went down on a slider (true) or let go (false): letting go runs what the drag held back at once. */
    public void setSliding(boolean on) {
        if (on) { sliding = true; return; }
        if (!sliding) return;
        sliding = false;
        if (runTimer != null) schedule(0);
    }

    private Map<String, RawImage> rawAdded() {
        Map<String, RawImage> out = new LinkedHashMap<>();
        for (Layer x : images.added()) out.put(x.id(), x.slot().raw());
        return out;
    }

    /** What a run is made from: each image as edited (#76); with any edit, the images as loaded with the edits'
     *  effects replayed choose the palette (E8), so painting adds no color while an effect may renumber them. */
    private PipelineInput runInput(Settings s) {
        Map<String, RawImage> added = rawAdded();
        PipelineInput in = new PipelineInput(pixelsOf("a", images.a().raw()), added, null, s);
        if (edited.isEmpty()) return in;
        Map<String, RawImage> asEdited = new LinkedHashMap<>(added);
        asEdited.replaceAll(this::pixelsOf);
        in.added = asEdited;
        // The originals as loaded; replayOn puts their effects on them on the worker.
        in.unedited = new Pipeline.Originals(images.a().raw(), added);
        return in;
    }

    /** in's palette images with the effects of `ed` replayed (E8). Off the ui thread: the filters can take a second. */
    private static void replayOn(PipelineInput in, Map<String, Edited> ed) {
        if (in.unedited == null) return;
        Map<String, RawImage> added = new LinkedHashMap<>(in.unedited.added());
        added.replaceAll((k, raw) -> replayed(ed, k, raw));
        in.unedited = new Pipeline.Originals(replayed(ed, "a", in.unedited.a()), added);
    }

    private RawImage pixelsOf(String key, RawImage raw) { Edited e = edited.get(key); return e == null ? raw : e.pixels(); }

    /** The image as loaded with its edit's effects applied: what its palette is chosen from. */
    private static RawImage replayed(Map<String, Edited> ed, String key, RawImage raw) { Edited e = ed.get(key); return e == null ? raw : Effects.applyCached(raw, e.effects()); }

    /**
     * One run in flight at a time. A request that arrives meanwhile only marks that another is needed, and
     * that one reads the latest state when it starts, so the worker never queues stale runs behind a busy one.
     */
    private void regenerate() {
        if (inFlight) {
            again = true;
            return;
        }
        if (images.a() == null) {
            result = null;
            model = null;
            modelStale = false;
            running = false;
            emit();
            modelArrived(true);
            return;
        }
        Settings s = settings;
        // A run with nothing changed but the size the panes want (a window resize, #118) redraws the picture
        // only: the model and the SVG stay current, and nothing is marked out of date.
        Snapshot from = new Snapshot(images, s, overrides, edited);
        boolean viewOnly = from.equals(lastRunFrom);
        boolean withModel = (!viewOnly && autoRender && outputOpen && s.mode().equals("3d")) || wantModel;
        inFlight = true;
        running = true;
        buildingModel = withModel;
        emit();
        // As fine as the Result pane shows it, and no finer (#118); the Mesh grid's size until a pane says.
        viewDrawn = viewNeed != 0 ? viewNeed : s.resolution();
        PipelineInput in = runInput(s);
        in.overrides = overrides;
        in.viewMax = (double) viewDrawn;
        Map<String, Edited> ed = edited;
        env.worker().execute(() -> {
            try {
                replayOn(in, ed);
                // The coarse picture first (#118), unless a newer change already waits; `running` stays on until the real one.
                ImageResult r = Pipeline.runImageStage(in, early -> env.ui().execute(() -> {
                    if (again || runTimer != null) return;
                    result = early;
                    emit();
                }));
                BuiltModel m = withModel ? Pipeline.buildModel(r, s) : null;
                env.ui().execute(() -> {
                    lastImage = r;
                    lastSettings = s;
                    lastRunFrom = from;
                    result = r;
                    if (m != null) { model = m; modelStale = false; }
                    else if (!viewOnly) modelStale = true;
                    if (m != null) modelArrived(false);
                    runEnded();
                });
            } catch (RuntimeException err) {
                env.ui().execute(() -> {
                    fail(err);
                    modelArrived(true);
                    runEnded();
                });
            }
        });
    }

    private void runEnded() {
        inFlight = false;
        buildingModel = false;
        if (again) {
            again = false;
            emit();
            regenerate();
        } else if (runTimer == null && svgWanted()) traceNow(); // a pending run traces at its own end
        else {
            running = false;
            emit();
            if (wantModel) buildModelNow();
        }
    }

    /** The SVG row is open and its art is not of the last image stage. */
    private boolean svgWanted() {
        return outputOpen && settings.mode().equals("svg") && lastImage != null && (svg == null || !lastRunFrom.equals(svgFrom));
    }

    /** The SVG of the last image stage, traced on the worker (#229): the picture shows first, and Generate SVG
     *  on a current image stage costs the trace alone. */
    private void traceNow() {
        inFlight = true;
        running = true;
        buildingModel = true; // the output, not the picture
        emit();
        ImageResult r = lastImage;
        Snapshot from = lastRunFrom;
        env.worker().execute(() -> {
            try {
                SvgArt art = Svg.traceSvg(r.faceA.index(), r.faceA.width(), r.faceA.height(), r.palette, r.bounds.x(), r.bounds.y());
                env.ui().execute(() -> { svg = art; svgFrom = from; runEnded(); });
            } catch (RuntimeException err) {
                env.ui().execute(() -> { fail(err); svgFrom = from; runEnded(); }); // svgFrom set: no retry loop
            }
        });
    }

    /** The model stage alone, on the worker's last image stage. */
    private void buildModelNow() {
        if (inFlight || runTimer != null) return; // that run's end builds it
        if (result == null) { modelArrived(true); return; }
        inFlight = true;
        running = true;
        buildingModel = true;
        emit();
        ImageResult r = lastImage;
        Settings s = lastSettings;
        env.worker().execute(() -> {
            BuiltModel m;
            try {
                if (r == null) throw new IllegalStateException("No image loaded");
                m = Pipeline.buildModel(r, s);
            } catch (RuntimeException err) {
                env.ui().execute(() -> { fail(err); modelEnded(true); });
                return;
            }
            env.ui().execute(() -> {
                model = m;
                modelStale = false;
                modelEnded(false);
            });
        });
    }

    private void modelEnded(boolean failed) {
        inFlight = false;
        buildingModel = false;
        modelArrived(failed);
        if (again) {
            again = false;
            emit();
            regenerate();
        } else {
            running = false;
            emit();
        }
    }

    /** Release whoever waits for a model, unless a newer change is still to run: then wantModel stays set
     *  and that run builds it. `failed` releases anyway. */
    private void modelArrived(boolean failed) {
        if (!failed && (again || runTimer != null)) return;
        wantModel = false;
        List<CompletableFuture<Void>> waiters = modelWaiters;
        modelWaiters = new ArrayList<>();
        for (CompletableFuture<Void> w : waiters) w.complete(null);
    }

    /**
     * Placing an added image brings its colors into the shared palette (#74): Max colors is raised to what
     * the images have together, never lowered. Part of the placing, outside undo history like the load's
     * (#68), and dropped if anything changed meanwhile. On the helper thread, on copies of the images, so
     * the next run (a slider moved right after placing) does not wait for it (#146: about 0.5 s on
     * ChessKids + the logo in Java, 3 s in Electron).
     */
    private void raiseColorsForLayers() {
        Settings before = settings;
        Images beforeImages = images;
        if (images.a() == null) return;
        // The images the palette is chosen from: as loaded, with their edits' effects (E8), replayed on the helper.
        RawImage a0 = images.a().raw();
        Map<String, RawImage> raw0 = rawAdded();
        Map<String, Edited> ed = edited;
        CompletableFuture.supplyAsync(() -> {
                    RawImage a = copy(replayed(ed, "a", a0));
                    Map<String, RawImage> added = new LinkedHashMap<>();
                    raw0.forEach((id, raw) -> added.put(id, copy(replayed(ed, id, raw))));
                    return Pipeline.suggestColors(a, before, added);
                }, env.helper())
                .thenAcceptAsync(n -> {
                    // Not while the editor is open: Done would record it as an undo step (#76 E8).
                    if (settings != before || images != beforeImages || editingKey != null || n <= settings.maxColors()) return;
                    restoring = true;
                    settings = Records.with(settings, "maxColors", n);
                    autoColors = n;
                    emit();
                    restoring = false;
                    schedule(0);
                }, env.ui())
                .exceptionally(e -> null);
    }

    /** Max colors for a freshly loaded A (#68), on a helper thread on a copy of the image, so the first
     *  result doesn't wait for it (#118); null when it fails. */
    private CompletableFuture<Integer> suggestInParallel(RawImage raw, Settings s) {
        RawImage copy = copy(raw);
        return CompletableFuture.supplyAsync(() -> (Integer) Pipeline.suggestColors(copy, s), env.helper()).exceptionally(e -> null);
    }

    /** The pipeline's runs never share a buffer across threads. */
    private static RawImage copy(RawImage raw) { return new RawImage(raw.width(), raw.height(), raw.data().clone()); }

    /** build the model for the current state; completes once it is up to date (or failed) */
    public CompletableFuture<Void> renderModel() {
        if (result == null || (model != null && !modelStale && !inFlight && runTimer == null)) return CompletableFuture.completedFuture(null);
        CompletableFuture<Void> f = new CompletableFuture<>();
        modelWaiters.add(f);
        wantModel = true;
        buildModelNow();
        return f;
    }

    public void setAutoRender(boolean on) {
        autoRender = on;
        emit();
        if (on && modelStale) renderModel();
    }

    /** open column 4 and build what the mode makes: the SVG or the model */
    public CompletableFuture<Void> generate() {
        outputOpen = true;
        emit();
        if (settings.mode().equals("3d")) return renderModel();
        // A run pending or in flight traces once it ends; else the last image stage is current, and only the trace runs.
        if (!inFlight && runTimer == null && svgWanted()) traceNow();
        return CompletableFuture.completedFuture(null);
    }

    public void closeOutput() { outputOpen = false; emit(); }

    /** a pane shows the image at this many device px on its long side (#118); a larger one than drawn redraws */
    public void showViewAt(double px) {
        viewNeed = Math.max(VIEW_STEP, (int) Math.ceil(px / VIEW_STEP) * VIEW_STEP);
        // Bigger than the shown picture was drawn for, and the art has the detail: draw it again, finer.
        int art = 0;
        if (images.a() != null) art = Math.max(images.a().width(), images.a().height());
        for (Layer x : images.added()) art = Math.max(art, Math.max(x.slot().width(), x.slot().height()));
        art = Math.min(2560, art);
        if (result != null && viewNeed > viewDrawn && viewDrawn < art) schedule(0);
    }

    // ---- questions ----

    /** show a themed dialog and wait for the button pressed ("cancel" on Esc) */
    public CompletableFuture<String> ask(Question q) {
        // One question at a time: a second (the close button twice) is cancelled, so the first still gets its answer (#93).
        if (question != null) return CompletableFuture.completedFuture("cancel");
        question = q;
        emit();
        return env.dialogs().ask(q).whenComplete((id, e) -> {
            question = null;
            emit();
        });
    }

    /** Only unsaved changes are worth a question; a fresh or just-saved project isn't. Save goes on only once
     *  the project is saved (#70). */
    public CompletableFuture<Boolean> confirmDiscard() {
        // A save still being written: ask once it landed, so a project being saved is not asked about (#231).
        if (saving != null) return saving.thenCompose(v -> confirmDiscard());
        // An Apply still computing in the editor: flush once it landed, so its session is not lost unasked (#250).
        CompletableFuture<Void> pending = editPending.get();
        if (editingKey != null && !pending.isDone()) return pending.thenCompose(v -> confirmDiscard());
        flushEdit();
        if (!isDirty()) return CompletableFuture.completedFuture(true);
        boolean canSave = images.a() != null;
        List<Action> actions = new ArrayList<>(List.of(new Action("cancel", "Cancel"), new Action("discard", "Don't save")));
        if (canSave) actions.add(new Action("save", "Save"));
        return ask(new Question("Save changes to " + projectName + "?", "Your changes will be lost if you don't save them.", actions))
                .thenCompose(answer -> answer.equals("save")
                        ? saveProject().thenApply(v -> !isDirty())
                        : CompletableFuture.completedFuture(answer.equals("discard")));
    }

    /** the window's close button with unsaved changes: ask; true when the window may close */
    public CompletableFuture<Boolean> requestClose() { return confirmDiscard(); }

    // ---- images ----

    public void importFromBytes(byte[] bytes, String name, Path path) {
        if (refused(name)) return;
        RawImage raw;
        try {
            raw = env.decoder().decode(bytes, name);
        } catch (RuntimeException err) {
            fail(err);
            emit();
            return;
        }
        importDecoded(bytes, raw, name, path);
    }

    /** Layers are locked while the pixel editor is open (#76), and a full project never has an image replaced
     *  (#74: a drop used to overwrite B, past undo). */
    private boolean refused(String name) {
        if (editingKey != null) return true;
        if (images.a() != null && images.added().size() >= MAX_ADDED) {
            status = new Status("warning", name + " wasn't added. A project holds " + (MAX_ADDED + 1) + " images. Remove one to add another.");
            emit();
            return true;
        }
        return false;
    }

    private record ReadFile(Path path, byte[] bytes, RawImage raw, Exception err) {}

    /** Picked or dropped files (#231): read and decoded on the helper, then added in order on the ui thread, each
     *  checked against the editor and the image limit as it lands. Completes on the ui thread once all landed. */
    public CompletableFuture<Void> importFiles(List<Path> files) {
        if (files.isEmpty()) return CompletableFuture.completedFuture(null);
        Status adding = new Status("progress", files.size() == 1 ? "Adding " + files.getFirst().getFileName() + "…" : "Adding " + files.size() + " images…");
        importing++;
        Object into = project;
        status = adding;
        emit();
        CompletableFuture<Void> landed = CompletableFuture.completedFuture(null);
        for (int i = 0; i < files.size(); i++) {
            Path f = files.get(i);
            boolean last = i == files.size() - 1;
            CompletableFuture<ReadFile> read = CompletableFuture.supplyAsync(() -> {
                byte[] bytes = null;
                try {
                    bytes = Files.readAllBytes(f);
                    return new ReadFile(f, bytes, env.decoder().decode(bytes, f.getFileName().toString()), null);
                } catch (IOException | RuntimeException e) {
                    return new ReadFile(f, bytes, null, e);
                }
            }, env.helper());
            landed = landed.thenCompose(v -> read).thenAcceptAsync(r -> {
                // A new project or an open came meanwhile: the rest of the drop belongs to the old one.
                if (project != into) return;
                String name = r.path().getFileName().toString();
                if (status == adding) status = null;
                if (r.err() instanceof IOException e) setStatus(new Status("danger", "Couldn't read " + name + ": " + e.getMessage()));
                else if (r.err() != null) { fail(r.err()); emit(); }
                else importDecoded(r.bytes(), r.raw(), name, r.path());
                // Still reading the rest: say so, unless this one left a warning or an error.
                if (!last && status == null) setStatus(adding);
            }, env.ui());
        }
        return landed.whenCompleteAsync((v, e) -> {
            importing--;
            if (status == adding) status = null;
            emit();
        }, env.ui());
    }

    private void importDecoded(byte[] bytes, RawImage raw, String name, Path path) {
        if (refused(name)) return;
        try {
            ImageSlot slot = new ImageSlot(name, path, raw.width(), raw.height(), bytes.length, bytes, raw);
            // First import is side A, the next are added on top, side B first.
            boolean sideA = images.a() == null;
            boolean shapedB = !sideA && !settings.shape().kind().equals("image");
            List<String> taken = new ArrayList<>();
            for (AddedImage e : settings.added()) taken.add(e.id());
            for (Layer x : images.added()) taken.add(x.id());
            String id = sideA ? "a" : Types.newLayerId(taken);

            // A fresh side A sets Max colors from the image (#68); opening a project keeps its own, and a new B
            // leaves the shared value alone. It runs alongside the first run (#118), and lands below once both match.
            CompletableFuture<Integer> suggestion = sideA ? suggestInParallel(raw, settings) : null;

            if (sideA) images = new Images(slot, images.added());
            else {
                List<Layer> added = new ArrayList<>(images.added());
                added.add(new Layer(id, slot));
                images = new Images(images.a(), List.copyOf(added));
            }
            // A saved project keeps its own name; a new one is named after A.
            if (sideA && projectPath == null) projectName = projectNameFrom(name);
            selectedSide = id;
            // A fresh palette invalidates the depth order, the removals and the color overrides, all keyed by
            // cluster id. An added B is in the image preview only until the user places it (#25), so it does
            // not touch the palette yet; on a Shape's base it starts on the front (#52), which renumbers like A.
            if (sideA || shapedB) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("removedColors", List.of());
                p.put("depth", clearedDepth(settings.depth()));
                if (shapedB) p.put("added", appended(settings.added(), newLayer(id, "merge")));
                settings = Records.with(settings, p);
                overrides = emptyOverrides();
            } else {
                // A new B is not placed yet (#25), and starts at the default clean-up (#36).
                settings = Records.with(settings, "added", appended(settings.added(), newLayer(id, "none")));
            }
            if (sideA) autoColors = null;
            status = null;
            emit();
            schedule(0);
            // On a Shape's base a new layer starts placed (#52), so its colors count at once (#74).
            if (shapedB) raiseColorsForLayers();
            if (suggestion != null) {
                Settings loadedSettings = settings;
                Map<Integer, String> loadedOverrides = overrides;
                // Only once the first picture is fully rendered do the colors change (#118); a failed run lands it too,
                // so `suggesting` never stays on.
                CompletableFuture<Void> rendered = when(() -> !running && runTimer == null);
                suggestingFor = slot; // set here, next to the continuation that clears it
                suggestion.thenCombine(rendered, (n, v) -> n).thenAcceptAsync(n -> {
                    if (suggestingFor == slot) suggestingFor = null;
                    // Any edit since the load (a slider, a removal, another image) wins over the suggestion.
                    // So does opening the editor: landing then, Done would record it as an undo step (#76 E8).
                    if (n == null || result == null || images.a() != slot || settings != loadedSettings || overrides != loadedOverrides || editingKey != null) { emit(); return; }
                    if (n == settings.maxColors()) { autoColors = n; emit(); return; }
                    // Part of loading, not an undo step: the user didn't make it.
                    restoring = true;
                    settings = Records.with(settings, "maxColors", n);
                    autoColors = n;
                    emit();
                    restoring = false;
                    schedule(0);
                }, env.ui());
            }
        } catch (RuntimeException err) {
            fail(err);
            emit();
        }
    }

    private static AddedImage newLayer(String id, String placement) {
        AddedImage d = Types.DEFAULT_ADDED;
        return new AddedImage(id, placement, d.mirror(), d.mergeOpacity(), d.transform(), Types.DEFAULT_CLEANUP);
    }

    private static <T> List<T> appended(List<T> list, T x) {
        List<T> out = new ArrayList<>(list);
        out.add(x);
        return List.copyOf(out);
    }

    private static DepthSettings clearedDepth(DepthSettings d) {
        return new DepthSettings(d.enabled(), d.baseThickness(), d.layerHeight(), List.of(), List.of());
    }

    static String projectNameFrom(String fileName) {
        String n = fileName.replaceFirst("\\.[^.]+$", "");
        return n.isEmpty() ? "untitled" : n;
    }

    public void removeImage(String key) {
        if (!key.equals("a")) {
            AddedImage e = Types.layerOf(settings, key);
            removeLayer(e == null ? "" : e.id());
            return;
        }
        if (images.a() == null) return;
        closeEditor();
        // Its settings would describe an image that is gone, or moved to A.
        editing = null;
        // Dropping A promotes the first layer (B) rather than leaving an empty primary.
        Settings s = settings;
        AddedImage first = s.added().isEmpty() ? null : s.added().get(0);
        ImageSlot b = first == null ? null : layerSlot(images, first.id());
        if (first != null && b != null) {
            // B becomes the base, with its own clean-up.
            images = new Images(b, images.added().stream().filter(x -> !x.id().equals(first.id())).toList());
            // B's edit comes with it to A; A's goes with A.
            edited = rekeyed(edited, Map.of(first.id(), "a"), "a");
            selectedSide = "a";
            settings = Records.with(withCleanup(s, first.cleanup()), "added", List.copyOf(s.added().subList(1, s.added().size())));
            emit();
            schedule(0);
        } else {
            images = NO_IMAGES;
            edited = NO_EDITS;
            result = null;
            model = null;
            modelStale = false;
            emit();
        }
    }

    /** remove an added image and its settings entry (#74) */
    public void removeLayer(String id) {
        if (layerSlot(images, id) == null) return;
        closeEditor();
        editing = null;
        images = new Images(images.a(), images.added().stream().filter(x -> !x.id().equals(id)).toList());
        edited = rekeyed(edited, Map.of(), id);
        selectedSide = "a";
        settings = Records.with(settings, "added", settings.added().stream().filter(e -> !e.id().equals(id)).toList());
        emit();
        schedule(0);
    }

    /** an added image becomes A, and A takes its place in the layers (#74) */
    public void makePrimary(String id) {
        ImageSlot b = layerSlot(images, id);
        if (images.a() == null || b == null) return;
        closeEditor();
        ImageSlot a = images.a();
        Settings s = settings;
        int i = indexOfId(s.added(), id);
        AddedImage sb = s.added().get(i);
        images = new Images(b, images.added().stream().map(x -> x.id().equals(id) ? new Layer(id, a) : x).toList());
        // Each edit goes with its image.
        edited = rekeyed(edited, Map.of("a", id, id, "a"));
        // The panel follows the image it was editing to its new side.
        editing = "a".equals(editing) ? id : id.equals(editing) ? "a" : editing;
        // Each image keeps its clean-up across the swap; under a Shape each keeps its placement too (#52).
        if (s.shape().kind().equals("image")) {
            settings = Records.with(withCleanup(s, sb.cleanup()), "added", withAdded(s, i, Map.of("cleanup", Types.cleanupOf(s, "a"))));
        } else {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("shape", Records.with(s.shape(), "transform", sb.transform()));
            p.put("added", withAdded(s, i, Map.of("cleanup", Types.cleanupOf(s, "a"), "transform", s.shape().transform())));
            settings = Records.with(withCleanup(s, sb.cleanup()), p);
        }
        emit();
        schedule(0);
    }

    /** move an added image to `toIndex` in the layer order (#74, #79): an undo step */
    public void moveLayer(String id, int toIndex) {
        Settings s = settings;
        int from = indexOfId(s.added(), id);
        if (from < 0 || toIndex < 0 || toIndex >= s.added().size() || from == toIndex) return;
        // Only the order changes: the images stay keyed by id, so this is an ordinary undo step.
        List<AddedImage> added = new ArrayList<>(s.added());
        added.add(toIndex, added.remove(from));
        settings = Records.with(s, "added", List.copyOf(added));
        emit();
        schedule(0);
    }

    public void selectSide(String key) { selectedSide = key; emit(); }

    // ---- pixel edits (#76) ----

    /** Open the pixel editor on one image: false while it is open on another, or for no image. Nothing runs
     *  and no undo step is recorded until it closes. */
    public boolean beginEdit(String key) {
        if (editingKey != null || images.a() == null) return false;
        String k = editKey(key);
        if (k == null || slotOf(images, settings, k) == null) return false;
        editingKey = k;
        selectedSide = k;
        emit();
        return true;
    }

    /** Done: `image` is the edited copy, never written to again (runs cache by identity); null keeps the
     *  image as loaded. One undo step for the edit (a setting changed meanwhile is part of it), and one run.
     *  The editor paints in place, so the copy keeps the size of the image it edits (an opened edit may differ
     *  from its original). */
    public void commitEdit(String key, RawImage image) {
        String k = editKey(key);
        Edited cur = k == null ? null : edited.get(k);
        commitEdit(key, image, cur == null ? List.of() : cur.effects());
    }

    /** Done with the effects the edit applied, in order (#76 E8): the palette replays them on the original, so a
     *  change in them renumbers the colors and clears removals and overrides as Max colors does. null image: no
     *  edit, and so no effects. */
    public void commitEdit(String key, RawImage image, List<Effect> effects) {
        String k = editKey(key);
        if (editingKey == null || !editingKey.equals(k)) return;
        Edited curEdit = edited.get(k);
        RawImage cur = curEdit == null ? null : curEdit.pixels();
        ImageSlot slot = slotOf(images, settings, k);
        int w = cur != null ? cur.width() : slot.width(), h = cur != null ? cur.height() : slot.height();
        if (image != null && (image.width() != w || image.height() != h)) return;
        Map<String, Edited> was = edited;
        Map<String, Edited> next = new LinkedHashMap<>(edited);
        if (image == null) next.remove(k);
        else next.put(k, new Edited(image, List.copyOf(effects)));
        if (!next.equals(edited)) {
            renumberIfEffectsChange(curEdit, next.get(k));
            edited = Collections.unmodifiableMap(next);
        }
        boolean held = heldRun;
        String nextKey = switchTo;
        switchTo = null;
        closeEditor();
        // Clean-up moved and put back while editing is no change: emit compares by reference.
        if (settings.equals(seenSettings)) settings = seenSettings;
        // Its own step, never folded into a setting changed just before.
        lastEdit = Long.MIN_VALUE;
        quiet = nextKey != null;
        try { emit(); } finally { quiet = false; }
        lastEdit = Long.MIN_VALUE;
        if (nextKey != null) {
            // Straight on to the next image (#256): the run waits for that session's Done.
            editingKey = nextKey;
            selectedSide = nextKey;
            emit();
        }
        if (held || edited != was) schedule(0);
    }

    /**
     * Another image while the editor is open (#256): `end` ends this session (the editor's Done, or its discard),
     * and the editor opens on `key` with no closed state shown between. The session is its own undo step as with
     * Done; false (and nothing changes) for the image already open, no session or no such image.
     */
    public boolean switchEdit(String key, Runnable end) {
        String k = editKey(key);
        if (editingKey == null || k == null || k.equals(editingKey) || slotOf(images, settings, k) == null) return false;
        switchTo = k;
        try { end.run(); } finally { switchTo = null; }
        return k.equals(editingKey);
    }

    /** The editor's Done, set by the app: its strokes live in the editor until then (#76). */
    public void setEditFlush(Runnable done) { editFlush = done; }
    /** the editor's work still landing (an Apply on the helper, #250), which a flush must wait for */
    private java.util.function.Supplier<CompletableFuture<Void>> editPending = () -> CompletableFuture.completedFuture(null);
    public void setEditPending(java.util.function.Supplier<CompletableFuture<Void>> pending) { editPending = pending; }

    /** Saving, closing, New and Open first commit an open session, as Done does, so its strokes are saved
     *  or asked about rather than dropped. */
    private void flushEdit() { if (editingKey != null && editFlush != null) editFlush.run(); }

    /** Close the editor without a change to its image. */
    public void cancelEdit() {
        if (editingKey != null) commitEdit(editingKey, editedOf(editingKey));
    }

    /** Drop an image's edit, outside the editor (inside, Done with null does it): one undo step. */
    public void revertEdits(String key) {
        String k = editKey(key);
        if (editingKey != null || k == null || !edited.containsKey(k)) return;
        renumberIfEffectsChange(edited.get(k), null);
        edited = rekeyed(edited, Map.of(), k);
        emit();
        schedule(0);
    }

    /** Effects choose the palette (E8): when they change, removals, overrides and the depth order go, as with Max colors. */
    private void renumberIfEffectsChange(Edited from, Edited to) {
        List<Effect> a = from == null ? List.of() : from.effects(), b = to == null ? List.of() : to.effects();
        if (a.equals(b)) return;
        settings = Records.with(settings, Map.of("removedColors", List.of(), "depth", clearedDepth(settings.depth())));
        overrides = emptyOverrides();
    }

    /** Ends a session without emitting: removing or swapping images closes the editor on them. */
    private void closeEditor() {
        editingKey = null;
        heldRun = false;
    }

    /** 'a', or the layer id a key names ('b' too); null for none. */
    private String editKey(String key) {
        if (key.equals("a")) return "a";
        AddedImage e = Types.layerOf(settings, key);
        return e == null ? null : e.id();
    }

    /** `edits` with keys renamed by `moves` and the `dropped` ones left out; the same map when nothing changes. */
    private static Map<String, Edited> rekeyed(Map<String, Edited> edits, Map<String, String> moves, String... dropped) {
        Map<String, Edited> out = new LinkedHashMap<>();
        List<String> gone = List.of(dropped);
        edits.forEach((k, v) -> { if (!gone.contains(k)) out.put(moves.getOrDefault(k, k), v); });
        // A move onto a dropped key (B's edit onto A's) wins over the dropped one.
        return out.equals(edits) ? edits : out.isEmpty() ? NO_EDITS : Collections.unmodifiableMap(out);
    }

    /** open an image's settings in place of the model view; it also selects it */
    public void editImage(String key) {
        AddedImage e = key.equals("a") ? null : Types.layerOf(settings, key);
        String k = key.equals("a") ? "a" : e == null ? null : e.id();
        if (k != null && slotOf(images, settings, k) != null) {
            editing = k;
            selectedSide = k;
            emit();
        }
    }

    private static int indexOfId(List<AddedImage> added, String id) {
        for (int i = 0; i < added.size(); i++) if (added.get(i).id().equals(id)) return i;
        return -1;
    }

    /** `{ ...s, ...cleanup }`: A's clean-up is the top-level fields (#36). */
    private static Settings withCleanup(Settings s, Cleanup c) {
        Map<String, Object> p = new LinkedHashMap<>();
        for (var rc : Cleanup.class.getRecordComponents()) p.put(rc.getName(), Records.get(c, rc.getName()));
        return Records.with(s, p);
    }

    /** types.ts's withAdded: entry i patched; the same list when nothing changes. */
    static List<AddedImage> withAdded(Settings s, int i, Map<String, ?> patch) {
        if (i < 0 || i >= s.added().size()) return s.added();
        AddedImage e = s.added().get(i);
        if (patch.entrySet().stream().allMatch(kv -> strictEq(Records.get(e, kv.getKey()), kv.getValue()))) return s.added();
        List<AddedImage> out = new ArrayList<>(s.added());
        out.set(i, Records.with(e, patch));
        return List.copyOf(out);
    }

    /** The added list with `f` on each entry; the same list when no entry changes (#96). */
    private static List<AddedImage> mapAdded(Settings s, UnaryOperator<AddedImage> f) {
        List<AddedImage> next = s.added().stream().map(f).toList();
        for (int i = 0; i < next.size(); i++) if (next.get(i) != s.added().get(i)) return next;
        return s.added();
    }

    /** JavaScript's ===: values for strings, numbers and booleans, references for the rest. */
    private static boolean strictEq(Object a, Object b) {
        if (a == b) return true;
        if (a instanceof Number x && b instanceof Number y) return x.doubleValue() == y.doubleValue();
        return (a instanceof String || a instanceof Boolean) && a.equals(b);
    }

    // ---- settings ----

    public void patchSettings(String field, Object value) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put(field, value);
        patchSettings(p);
    }

    /** `patch` names Settings fields, as Partial<Settings> there. */
    public void patchSettings(Map<String, ?> patch) {
        Settings current = settings;
        // The value already set (the active segment clicked again) is no change: no run, no undo step, nothing
        // unsaved (#96). Groups compare one level down.
        if (patch.entrySet().stream().allMatch(kv -> same(kv.getValue(), Records.get(current, kv.getKey())))) return;
        Settings next = Records.with(current, patch);
        // Removals and color overrides are keyed by cluster id. Re-running the reduction at a different k or
        // merge distance renumbers the clusters, so both have to go or they would land on unrelated colors.
        if (changes(patch, current, "maxColors") || changes(patch, current, "mergeDE") || changes(patch, current, "regions")
                || changes(patch, current, "contrast") || changes(patch, current, "noise")
                || (changes(patch, current, "noiseMethod") && next.noise() > 0) || changes(patch, current, "sharpen")
                || (patch.containsKey("added") && !choosing(next).equals(choosing(current)))) {
            settings = Records.with(next, Map.of("removedColors", List.of(), "depth", clearedDepth(next.depth())));
            overrides = emptyOverrides();
            emit();
            schedule();
            return;
        }
        settings = next;
        emit();
        schedule();
    }

    private static boolean changes(Map<String, ?> patch, Settings current, String field) {
        return patch.containsKey(field) && patch.get(field) != null && !strictEq(patch.get(field), Records.get(current, field));
    }

    private static boolean same(Object a, Object b) {
        if (strictEq(a, b)) return true;
        if (!(a instanceof Record ra) || !(b instanceof Record rb) || a.getClass() != b.getClass()) return false;
        for (var rc : ra.getClass().getRecordComponents())
            if (!strictEq(Records.get(ra, rc.getName()), Records.get(rb, rc.getName()))) return false;
        return true;
    }

    /** What each added image's clean-up gives the palette, by id: the layer order chooses nothing (#74). */
    private static String choosing(Settings s) {
        List<String> out = new ArrayList<>();
        for (AddedImage e : s.added()) {
            Cleanup c = e.cleanup();
            out.add(String.join("|", e.id(), num(c.contrast()), num(c.noise()), c.noise() > 0 ? c.noiseMethod() : "false", num(c.sharpen()), num(c.regions())));
        }
        Collections.sort(out);
        return String.join(";", out);
    }

    private static String num(double v) { return Double.toString(v); }

    /** Width, Height or the link between them (#72); null leaves one as it is. */
    public void setSize(Double widthMm, Double heightMm, Boolean linked) {
        SizeSettings size = settings.size();
        // A size is positive and finite, or nothing changes (#87).
        if (!okSize(widthMm) || !okSize(heightMm)) return;
        // The face as it shows: A's printed part (from the last run), a circle's or hexagon's own aspect, or the stored Height.
        boolean shaped = !settings.shape().kind().equals("image");
        double raw = shaped ? Shapes.shapeHeightMm(settings.shape(), size) / size.widthMm() : result != null ? result.aAspect : size.heightMm() / size.widthMm();
        // A stored size that went bad (an older build's) must not spread: square until it is set again.
        double aspect = Double.isFinite(raw) && raw > 0 ? raw : 1;
        double shownH = size.linked() ? size.widthMm() * aspect : size.heightMm();
        double w = widthMm != null ? widthMm : size.widthMm(), h = heightMm != null ? heightMm : size.heightMm();
        boolean l = linked != null ? linked : size.linked();
        // Unlinking keeps the size on screen; linked, one field moves the other by the aspect.
        if (Boolean.FALSE.equals(linked)) h = r2(shownH);
        // Not clamped: fields commit per keystroke, and a clamped "6" of "60" would lose a rect's proportions.
        else if (size.linked() && widthMm != null) h = r2(widthMm * aspect);
        else if (size.linked() && heightMm != null) w = r2(heightMm / aspect);
        patchSettings("size", new SizeSettings(w, h, l, size.slabMm()));
    }

    private static boolean okSize(Double v) { return v == null || (Double.isFinite(v) && v > 0); }

    private static double r2(double v) { return Math.round(v * 100) / 100.0; }

    /** one image's clean-up sliders (#36); `patch` names Cleanup fields */
    public void patchCleanup(String key, Map<String, ?> patch) {
        Settings s = settings;
        // Background only changes what every key clears (#145): the image's keys go with it, to be picked again.
        Object bg = patch.get("backgroundOnly");
        if (bg != null && !bg.equals(Types.cleanupOf(s, key).backgroundOnly())) {
            Map<String, Object> p = new LinkedHashMap<>(patch);
            p.put("transparent", List.of());
            patch = p;
        }
        if (key.equals("a")) { patchSettings(patch); return; }
        AddedImage e = Types.layerOf(s, key);
        if (e != null) patchSettings("added", withAdded(s, s.added().indexOf(e), Map.of("cleanup", Records.with(e.cleanup(), patch))));
    }

    public void patchCleanup(String key, String field, Object value) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put(field, value);
        patchCleanup(key, p);
    }

    // ---- transparent colors (#38) ----

    /** make a palette color clear, in A and in every merged image */
    public void makeTransparent(int index) {
        if (nonBase() <= 1) return;
        PaletteEntry entry = entry(index);
        // A Shape's base is not in the image, so it cannot be cleared (#52).
        if (entry == null || Boolean.TRUE.equals(entry.base())) return;
        // Every cluster printing as this row's hex (#56).
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (int c : entry.members() != null ? entry.members() : List.of(entry.index())) {
            RGB rgb = result.printed.get(c);
            set.add(Color.toHex(rgb.r(), rgb.g(), rgb.b()));
        }
        List<String> centers = List.copyOf(set);
        // Clear in A and in every merged image: the color as it shows on the face (#38).
        UnaryOperator<List<String>> add = list -> {
            List<String> out = new ArrayList<>(list);
            for (String c : centers) if (!list.contains(c)) out.add(c);
            return List.copyOf(out);
        };
        Settings s = settings;
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("transparent", add.apply(s.transparent()));
        p.put("added", mapAdded(s, e -> "merge".equals(result.placements.get(e.id()))
                ? Records.with(e, "cleanup", Records.with(e.cleanup(), "transparent", add.apply(e.cleanup().transparent()))) : e));
        patchSettings(p);
    }

    /** make colors clear in one image, or bring them back: a merged row (#56) passes every member's hex */
    public void toggleTransparent(String key, List<String> hexes) {
        List<String> list = Types.cleanupOf(settings, key).transparent();
        boolean clear = list.containsAll(hexes);
        List<String> next = new ArrayList<>();
        if (clear) for (String h : list) { if (!hexes.contains(h)) next.add(h); }
        else {
            next.addAll(list);
            for (String h : hexes) if (!list.contains(h)) next.add(h);
        }
        patchCleanup(key, "transparent", List.copyOf(next));
    }

    /** bring a transparent color back in every image */
    public void restoreTransparent(String hex) {
        Settings s = settings;
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("transparent", s.transparent().stream().filter(h -> !h.equals(hex)).toList());
        p.put("added", mapAdded(s, e -> e.cleanup().transparent().contains(hex)
                ? Records.with(e, "cleanup", Records.with(e.cleanup(), "transparent", e.cleanup().transparent().stream().filter(h -> !h.equals(hex)).toList())) : e));
        patchSettings(p);
    }

    // ---- placement ----

    public void setPlacement(String placement) {
        if (!settings.added().isEmpty()) setPlacement(placement, settings.added().get(0).id());
        else setPlacement(placement, null);
    }

    /** an added image's placement: one on the back face moves the one there to the front (#74) */
    public void setPlacement(String placement, String id) {
        Settings s = settings;
        int i = id == null ? -1 : indexOfId(s.added(), id);
        // One back face (#74): an image placed there moves the one already on it to the front.
        List<AddedImage> added = i < 0 ? s.added() : mapAdded(s, e -> e.id().equals(id) ? Records.with(e, "placement", placement)
                : placement.equals("back") && e.placement().equals("back") ? Records.with(e, "placement", "merge") : e);
        // Placing B, or taking it off the model, adds or drops its colors from the palette and renumbers the
        // clusters: removals and overrides go.
        if (placement.equals("none") != (i < 0 ? Types.addedOf(s) : s.added().get(i)).placement().equals("none")) {
            settings = Records.with(s, Map.of("added", added, "removedColors", List.of(), "depth", clearedDepth(s.depth())));
            overrides = emptyOverrides();
            emit();
            if (!placement.equals("none")) raiseColorsForLayers();
        } else {
            settings = Records.with(s, "added", added);
            emit();
        }
        schedule();
    }

    public void setMirror(String mirror) {
        setMirror(mirror, settings.added().isEmpty() ? null : settings.added().get(0).id());
    }

    public void setMirror(String mirror, String id) {
        Settings s = settings;
        settings = Records.with(s, "added", withAdded(s, id == null ? -1 : indexOfId(s.added(), id), Map.of("mirror", mirror)));
        emit();
        schedule();
    }

    /** A merged layer's opacity in %, as the panel's Opacity slider sets it. */
    public void setOpacity(String id, double percent) {
        int i = indexOfId(settings.added(), id);
        if (i < 0) return;
        patchSettings("added", withAdded(settings, i, Map.of("mergeOpacity", Math.max(0, Math.min(100, percent)))));
    }

    /** The placement box's result: a layer's transform, or A's under a Shape (`key` 'a', #52). Stored once on release. */
    public void setTransform(String key, Types.Transform t) {
        if (key.equals("a")) { patchSettings("shape", Records.with(settings.shape(), "transform", t)); return; }
        AddedImage e = Types.layerOf(settings, key);
        if (e != null) patchSettings("added", withAdded(settings, settings.added().indexOf(e), Map.of("transform", t)));
    }

    // ---- depth ----

    public void setDepthEnabled(boolean enabled) {
        Settings s = settings;
        settings = Records.with(s, "depth", Records.with(s.depth(), "enabled", enabled));
        emit();
        schedule(0);
    }

    /** The bands as the last run showed them: store.ts read s.depth as stored, empty after any renumbering,
     *  so a band could not be moved or resized until it was reconciled with the palette (#164 3b). */
    private DepthSettings shownDepth() {
        DepthSettings d = settings.depth();
        if (result == null) return d;
        Integer baseId = null;
        for (PaletteEntry p : result.palette) if (Boolean.TRUE.equals(p.base())) baseId = p.index();
        return Depth.reconcileDepth(d, result.palette, baseId);
    }

    public void setBandLayers(int at, int layers) {
        Settings s = settings;
        DepthSettings d = shownDepth();
        List<Integer> bandLayers = new ArrayList<>(d.bandLayers());
        while (bandLayers.size() <= at) bandLayers.add(Depth.DEFAULT_BAND_LAYERS);
        bandLayers.set(at, Math.max(1, Math.min(60, layers)));
        settings = Records.with(s, "depth", new DepthSettings(s.depth().enabled(), s.depth().baseThickness(), s.depth().layerHeight(), d.order(), List.copyOf(bandLayers)));
        emit();
        schedule(0);
    }

    public void reorderBand(int from, int to) {
        Settings s = settings;
        DepthSettings d = shownDepth();
        List<Integer> order = new ArrayList<>(d.order());
        List<Integer> layers = new ArrayList<>(d.bandLayers());
        if (from < 0 || from >= order.size() || to < 0 || to >= order.size() || from == to) return;
        order.add(to, order.remove(from));
        Integer moved = from < layers.size() ? layers.remove(from) : null;
        layers.add(Math.min(to, layers.size()), moved != null ? moved : Depth.DEFAULT_BAND_LAYERS);
        settings = Records.with(s, "depth", new DepthSettings(s.depth().enabled(), s.depth().baseThickness(), s.depth().layerHeight(), List.copyOf(order), List.copyOf(layers)));
        emit();
        schedule(0);
    }

    // ---- palette ----

    private PaletteEntry entry(int index) {
        if (result == null) return null;
        for (PaletteEntry p : result.palette) if (p.index() == index) return p;
        return null;
    }

    private int nonBase() {
        if (result == null) return 0;
        int n = 0;
        for (PaletteEntry p : result.palette) if (!Boolean.TRUE.equals(p.base())) n++;
        return n;
    }

    public void overrideColor(int index, String hex) {
        // A merged row (#56) recolors as one: writing only its own cluster left the others on their old
        // override, so a second merge brought one back as a row.
        PaletteEntry e = entry(index);
        List<Integer> members = e != null && e.members() != null ? e.members() : List.of(index);
        Map<Integer, String> next = new LinkedHashMap<>(overrides);
        for (int m : members) next.put(m, hex);
        overrides = Collections.unmodifiableMap(next);
        emit();
        schedule(0);
    }

    public void removeColor(int index) {
        Settings s = settings;
        if (s.removedColors().contains(index)) return;
        PaletteEntry e = entry(index);
        if (e != null && Boolean.TRUE.equals(e.base())) return;
        // Never let the last color go; a Shape's base is not one (#52).
        if (nonBase() <= 1) return;
        List<Integer> removed = new ArrayList<>(s.removedColors());
        // A merged row (#56) goes with all its clusters.
        removed.addAll(e != null && e.members() != null ? e.members() : List.of(index));
        // The depth stack is rebuilt from the surviving palette.
        settings = Records.with(s, Map.of("removedColors", List.copyOf(removed), "depth", clearedDepth(s.depth())));
        emit();
        schedule(0);
    }

    public void restoreColors() {
        Settings s = settings;
        if (s.removedColors().isEmpty() && s.transparent().isEmpty() && s.added().stream().allMatch(e -> e.cleanup().transparent().isEmpty())) return;
        // Removed and transparent colors alike (#38).
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("removedColors", List.of());
        p.put("depth", clearedDepth(s.depth()));
        p.put("transparent", List.of());
        p.put("added", mapAdded(s, e -> e.cleanup().transparent().isEmpty() ? e : Records.with(e, "cleanup", Records.with(e.cleanup(), "transparent", List.of()))));
        patchSettings(p);
    }

    public void setPicking(Picking p) { picking = p; emit(); }

    /** the armed eyedropper's pick: one override (or base color) write, then disarm */
    public void pickColor(String hex) {
        if (picking == null) return;
        Picking p = picking;
        String own = p.base() ? settings.shape().baseHex() : entry(p.index()) == null ? null : entry(p.index()).hex();
        // Picking a row's own color does nothing; it stays armed.
        if (own != null && hex.equalsIgnoreCase(own)) return;
        picking = null;
        emit();
        if (p.base()) patchSettings("shape", Records.with(settings.shape(), "baseHex", hex));
        else overrideColor(p.index(), hex);
    }

    // ---- undo (#28) ----

    private static boolean onlyGuides(Settings a, Settings b) {
        return a.guides() != b.guides() && Records.with(a, "guides", null).equals(Records.with(b, "guides", null));
    }

    public void undo() {
        // The editor has its own history (#76).
        if (past.isEmpty() || editingKey != null) return;
        Edit to = past.getLast();
        Settings was = settings;
        Map<Integer, String> wasOverrides = overrides;
        Map<String, Edited> wasEdited = edited;
        restoring = true;
        settings = to.settings();
        overrides = to.overrides();
        edited = to.edited();
        past = List.copyOf(past.subList(0, past.size() - 1));
        future = appended(future, new Edit(was, wasOverrides, wasEdited));
        emit();
        restoring = false;
        lastEdit = Long.MIN_VALUE;
        if (!onlyGuides(was, to.settings()) || wasOverrides != to.overrides() || wasEdited != to.edited()) schedule(0);
    }

    public void redo() {
        if (future.isEmpty() || editingKey != null) return;
        Edit to = future.getLast();
        Settings was = settings;
        Map<Integer, String> wasOverrides = overrides;
        Map<String, Edited> wasEdited = edited;
        restoring = true;
        settings = to.settings();
        overrides = to.overrides();
        edited = to.edited();
        future = List.copyOf(future.subList(0, future.size() - 1));
        past = appended(past, new Edit(was, wasOverrides, wasEdited));
        emit();
        restoring = false;
        lastEdit = Long.MIN_VALUE;
        if (!onlyGuides(was, to.settings()) || wasOverrides != to.overrides() || wasEdited != to.edited()) schedule(0);
    }

    /** ruler guides (#65): undoable and saved, but display only, so no run */
    public void setGuides(Guides guides) {
        settings = Records.with(settings, "guides", guides);
        emit();
    }

    // ---- view state, remembered or not ----

    public void setModelView(String v) { modelView = v; emit(); }
    public void toggleLibrary() { libraryOpen = !libraryOpen; emit(); }

    public void setRulers(boolean on) {
        env.prefs().put(RULERS, on ? "1" : "0");
        rulers = on;
        emit();
    }

    /** Remembered only: the filter pool it sized is not ported (#160, OpenCV's own threads). */
    public void setProcessing(Processing p) {
        env.prefs().put(PROCESSING, p.name());
        processing = p;
        emit();
    }

    /** swatch under the pointer or focus; the image view fades every other color */
    public void setFocusColor(RGB c) {
        if (java.util.Objects.equals(focusColor, c)) return;
        focusColor = c;
        emit();
    }
    /** Alt held (#56): every eyedropper shows; let go, the marked row goes too */
    public void setAltHeld(boolean on) {
        if (altHeld == on) return;
        altHeld = on;
        if (!on) altHex = null;
        emit();
    }
    /** held Alt: the hex of the row under the pointer in a pane, marked in the palette; null for none */
    public void setAltHex(String hex) {
        if (java.util.Objects.equals(altHex, hex)) return;
        altHex = hex;
        emit();
    }
    public void setStatus(Status s) { status = s; emit(); }

    // ---- projects ----

    public CompletableFuture<Void> newProject() {
        return confirmDiscard().thenAccept(ok -> {
            if (!ok) return;
            Images none = new Images(null, List.of());
            Map<Integer, String> noOverrides = emptyOverrides();
            images = none;
            settings = Types.DEFAULT_SETTINGS;
            overrides = noOverrides;
            edited = NO_EDITS;
            closeEditor();
            project = new Object();
            clean = new Snapshot(none, Types.DEFAULT_SETTINGS, noOverrides, NO_EDITS);
            projectName = "untitled";
            projectPath = null;
            backupOnSave = null;
            result = null;
            status = null;
            selectedSide = "a";
            editing = null;
            autoColors = null;
            emit();
        });
    }

    public CompletableFuture<Void> openProject() {
        return confirmDiscard().thenCompose(ok -> {
            if (!ok) return CompletableFuture.<Void>completedFuture(null);
            Path picked = env.dialogs().openProject();
            return picked != null ? applyOpened(picked) : CompletableFuture.<Void>completedFuture(null);
        });
    }

    public CompletableFuture<Void> openRecent(Path path) {
        return confirmDiscard().thenCompose(ok -> ok ? applyOpened(path) : CompletableFuture.<Void>completedFuture(null));
    }

    /** A project read and decoded off the ui thread (#231); gone when the file couldn't be read. */
    private record Opened(boolean gone, ImageSlot a, List<Layer> added, Settings settings, Map<Integer, String> overrides,
                          Map<String, Edited> edited, List<String> lost, List<String> rebuilt,
                          Settings fileSettings, boolean reset, int version, String thumb) {}

    /** Load a .scproj into the app, or report why it couldn't be (main's openProjectAt and store.ts's applyOpened).
     *  Read, parsed and decoded on the helper (#231); it lands on the ui thread only if nothing newer came meanwhile
     *  (another open, a new project, an image added or edited). Completes once it landed or was dropped. */
    private CompletableFuture<Void> applyOpened(Path path) {
        String fileName = path.getFileName().toString();
        Object token = new Object();
        Images imagesBefore = images;
        Map<String, Edited> editedBefore = edited;
        String editingBefore = editingKey;
        Status reading = new Status("progress", "Opening " + fileName + "…");
        opening = token;
        status = reading;
        emit();
        return CompletableFuture.supplyAsync(() -> readProject(path, fileName), env.helper()).handleAsync((o, err) -> {
            CompletableFuture<Void> none = CompletableFuture.completedFuture(null);
            if (opening != token) return none;
            opening = null;
            // A setting changed meanwhile is replaced by the open, as any open replaces the project's settings.
            if (images != imagesBefore || edited != editedBefore || !Objects.equals(editingKey, editingBefore)) {
                status = new Status("warning", fileName + " wasn't opened: the project changed while it was read. Open it again.");
                emit();
                return none;
            }
            if (err != null) {
                fail(err);
                emit();
                return none;
            }
            if (o.gone()) {
                // Gone or unreadable: drop it from the recent list so it stops offering.
                List<RecentProject> list = readRecent().stream().filter(r -> !r.path().equals(path.toString())).toList();
                try { writeRecent(list); } catch (IOException ignored) {}
                status = new Status("danger", "Couldn't open " + fileName + ". It may have been moved or deleted.");
                loadRecent();
                return none;
            }
            try {
                images = new Images(o.a(), List.copyOf(o.added()));
                settings = o.settings();
                overrides = o.overrides();
                edited = o.edited().isEmpty() ? NO_EDITS : Collections.unmodifiableMap(o.edited());
                closeEditor();
                project = new Object();
                // A project just opened has nothing unsaved, unless it was converted (#76 E8): then the file still holds
                // the old settings, so closing asks, and the first save keeps a copy of the old file.
                boolean converted = o.fileSettings() != null;
                clean = new Snapshot(images, converted ? o.fileSettings() : settings, overrides, edited);
                backupOnSave = converted ? backupPath(path, o.version()) : null;
                projectName = projectNameFrom(fileName);
                projectPath = path;
                selectedSide = o.added().isEmpty() ? "a" : o.added().get(0).id();
                autoColors = null;
                editing = null;
                List<String> lost = o.lost(), rebuilt = o.rebuilt(), notes = new ArrayList<>();
                if (!lost.isEmpty()) notes.add("Couldn't read the pixel edits of " + String.join(", ", lost) + ". " + (lost.size() == 1 ? "It opened" : "They opened") + " as loaded.");
                if (!rebuilt.isEmpty()) notes.add("Couldn't read the painting on " + String.join(", ", rebuilt) + ". Its effects were applied again.");
                if (converted) notes.add("The clean-up and transparent colors are now pixel edits" + (o.reset() ? ", so removed and recolored colors were reset." : ".") + " Saving keeps a copy of the old file.");
                status = notes.isEmpty() ? null : new Status("warning", String.join(" ", notes));
                emit();
                schedule(0);
                RecentProject entry = new RecentProject(path.toString(), projectNameFrom(fileName), env.scheduler().nowMs(), o.thumb());
                // The recent list is written on the helper too; the open completes once it is.
                return CompletableFuture.supplyAsync(() -> {
                    try { return remember(entry); } catch (IOException e) { throw new CompletionException(e); }
                }, env.helper()).<Void>handleAsync((list, e) -> {
                    if (e != null) fail(e);
                    else recent = list;
                    emit();
                    return null;
                }, env.ui());
            } catch (RuntimeException e) {
                fail(e);
                emit();
            }
            return none;
        }, env.ui()).thenCompose(f -> f);
    }

    /** The helper's part of an open: no app state is read or written here. */
    private Opened readProject(Path path, String fileName) {
        String text;
        try {
            text = Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return new Opened(true, null, null, null, null, null, null, null, null, false, 0, null);
        }
        try {
            Project.ProjectFile project = Project.parseProject(text, fileName);
            Project.ProjectImage pa = project.images().a();
            RawImage aRaw = env.decoder().decode(pa.bytes(), pa.name());
            ImageSlot a = new ImageSlot(pa.name(), null, aRaw.width(), aRaw.height(), pa.bytes().length, pa.bytes(), aRaw);
            List<Layer> added = new ArrayList<>();
            for (Project.AddedProjectImage x : project.images().added()) {
                RawImage raw = env.decoder().decode(x.bytes(), x.name());
                added.add(new Layer(x.id(), new ImageSlot(x.name(), null, raw.width(), raw.height(), x.bytes().length, x.bytes(), raw)));
            }
            AddedImage first = project.settings().added().isEmpty() ? null : project.settings().added().get(0);
            ImageSlot b = first == null ? null : added.stream().filter(x -> x.id().equals(first.id())).map(Layer::slot).findFirst().orElse(null);
            Settings s = Boolean.TRUE.equals(project.faceFromCanvas()) && b != null
                    ? Project.fromCanvasFace(project.settings(), aRaw, b.width(), b.height()) : project.settings();
            // An edit that doesn't decode is left out, not the whole project; its size is the edit's own (#76).
            Map<String, Edited> opened = new LinkedHashMap<>();
            List<String> lost = new ArrayList<>(), rebuilt = new ArrayList<>();
            if (project.edited() != null)
                project.edited().forEach((k, bytes) -> {
                    String name = k.equals("a") ? pa.name() : project.images().added().stream().filter(x -> x.id().equals(k)).map(Project.AddedProjectImage::name).findFirst().orElse(k);
                    List<Effect> fx = project.effects() == null || project.effects().get(k) == null ? List.of() : project.effects().get(k);
                    try {
                        RawImage raw = env.decoder().decode(bytes, name);
                        if (raw.width() <= 0 || raw.height() <= 0 || raw.data().length != raw.width() * raw.height() * 4) throw new IllegalArgumentException(name);
                        opened.put(k, new Edited(raw, fx));
                    } catch (RuntimeException e) {
                        // Its effects still rebuild most of it on the original: only the painting is lost.
                        RawImage orig = k.equals("a") ? aRaw : added.stream().filter(x -> x.id().equals(k)).map(x -> x.slot().raw()).findFirst().orElse(null);
                        if (!fx.isEmpty() && orig != null) { opened.put(k, new Edited(Effects.apply(orig, fx), fx)); rebuilt.add(name); }
                        else lost.add(name);
                    }
                });
            // Old clean-up settings become effects (#76 E8), here on the helper, since replaying them is image work.
            Settings converted = fromProjectSettings(s, new Images(a, added), opened);
            // Effects choose the palette, so a conversion renumbers it as Max colors does: the saved ids no longer
            // name the same colors, so removals, overrides and the depth order go.
            boolean renumbered = converted != s;
            boolean reset = renumbered && (!s.removedColors().isEmpty() || !project.overrides().isEmpty());
            if (renumbered) converted = Records.with(converted, Map.of("removedColors", List.of(), "depth", clearedDepth(converted.depth())));
            int version = renumbered ? JSON.readTree(text).path("version").asInt(Project.PROJECT_VERSION) : 0;
            return new Opened(false, a, added, converted, renumbered ? emptyOverrides() : project.overrides(), opened, lost, rebuilt,
                    renumbered ? s : null, reset, version, env.decoder().thumbnail(aRaw));
        } catch (Project.ProjectException | IOException e) {
            throw new CompletionException(e);
        }
    }

    /**
     * An old project's clean-up effect settings and transparent keys (#76 E8) become an edit of their image, its
     * effects labelled Effects.FROM_PROJECT and applied on top of any saved edit, and the settings are cleared;
     * `opened` gets those edits. A project with them all off is left as it is, so it saves as it was. Runs on the
     * helper, as part of reading the file (#231).
     */
    private static Settings fromProjectSettings(Settings s, Images images, Map<String, Edited> opened) {
        List<String> keys = new ArrayList<>(List.of("a"));
        for (Layer x : images.added()) keys.add(x.id());
        Settings out = s;
        for (String k : keys) {
            Cleanup c = Types.cleanupOf(s, k);
            List<Effect> fx = Effects.fromSettings(c);
            AddedImage e = k.equals("a") ? null : Types.layerOf(s, k);
            if (fx.isEmpty() || (!k.equals("a") && e == null)) continue;
            Edited was = opened.get(k);
            RawImage raw = k.equals("a") ? images.a().raw() : layerSlot(images, k).raw();
            List<Effect> all = new ArrayList<>(was == null ? List.of() : was.effects());
            all.addAll(fx);
            // Unpainted, the edit is the original replayed: the very image the palette is chosen from.
            RawImage px = was == null ? Effects.applyCached(raw, all) : Effects.apply(was.pixels(), fx);
            opened.put(k, new Edited(px, List.copyOf(all)));
            Cleanup cleared = Effects.withoutEffectSettings(c);
            out = k.equals("a") ? withCleanup(out, cleared)
                    : Records.with(out, "added", withAdded(out, indexOfId(out.added(), k), Map.of("cleanup", cleared)));
        }
        return out;
    }

    /** `<name>.v<version>.scproj` beside a project's file: the copy a converted project keeps of it. */
    static Path backupPath(Path file, int version) {
        String n = file.getFileName().toString();
        String stem = n.toLowerCase(java.util.Locale.ROOT).endsWith(".scproj") ? n.substring(0, n.length() - ".scproj".length()) : n;
        return file.resolveSibling(stem + ".v" + version + ".scproj");
    }

    /** `path`, or `<stem> (2).scproj`, (3), … : the first that is not a file yet. */
    static Path freeName(Path path) {
        String n = path.getFileName().toString(), stem = n.substring(0, n.length() - ".scproj".length());
        Path p = path;
        for (int i = 2; Files.exists(p); i++) p = path.resolveSibling(stem + " (" + i + ").scproj");
        return p;
    }

    /** Saves to the project's file, or asks where; completes once saved, cancelled or failed (ui thread). The file is
     *  built and written on the helper (#231), from the state as it was when asked: a change meanwhile stays unsaved.
     *  A project converted on open (#76 E8) first copies its old file aside, once. */
    public CompletableFuture<Void> saveProject() {
        // An Apply still computing in the editor: save once it landed, with the session in it (#250).
        CompletableFuture<Void> pending = editPending.get();
        if (editingKey != null && !pending.isDone()) return pending.thenCompose(v -> saveProject());
        flushEdit();
        if (saving != null) return saving;
        Images imgs = images;
        Settings s = settings;
        Map<Integer, String> ov = overrides;
        Map<String, Edited> ed = edited;
        String title = projectName;
        Object saved = project;
        if (imgs.a() == null) return CompletableFuture.completedFuture(null);
        Path target = projectPath != null ? projectPath : env.dialogs().saveProject(projectName + ".scproj");
        if (target == null) return CompletableFuture.completedFuture(null);
        // Before a converted project's file is overwritten, once, under a name no file has yet.
        Path backup = backupOnSave != null && target.equals(projectPath) ? backupOnSave : null;
        Path[] kept = new Path[1];
        Status writing = new Status("progress", "Saving " + target.getFileName() + "…");
        status = writing;
        CompletableFuture<Void> done = new CompletableFuture<>();
        saving = done;
        emit();
        CompletableFuture.supplyAsync(() -> {
            try {
                // In layer order, so an older 2a app pairs them by position.
                List<Project.AddedProjectImage> added = new ArrayList<>();
                for (AddedImage e : s.added())
                    for (Layer x : imgs.added()) if (x.id().equals(e.id())) added.add(new Project.AddedProjectImage(x.slot().name(), x.slot().bytes(), x.id()));
                Map<String, byte[]> edits = new LinkedHashMap<>();
                Map<String, List<Effect>> effects = new LinkedHashMap<>();
                ed.forEach((k, e) -> {
                    edits.put(k, Png.encode(e.pixels()));
                    if (!e.effects().isEmpty()) effects.put(k, e.effects());
                });
                String text = Project.buildProject(new Project.ProjectFile(title, s, ov,
                        new Project.Images(new Project.ProjectImage(imgs.a().name(), imgs.a().bytes()), added), null, edits, effects));
                if (backup != null && Files.exists(target)) kept[0] = Files.copy(target, freeName(backup));
                Files.writeString(target, text, StandardCharsets.UTF_8);
                // Named after the file it was saved as, which is what the app shows too.
                return remember(new RecentProject(target.toString(), projectNameFrom(target.getFileName().toString()), env.scheduler().nowMs(), env.decoder().thumbnail(imgs.a().raw())));
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, env.helper()).whenCompleteAsync((list, err) -> {
            try {
                saving = null;
                // Copied once, even if the write then failed: a retry needs no second copy.
                if (kept[0] != null && project == saved) backupOnSave = null;
                if (err != null) fail(err);
                else {
                    // Another project opened meanwhile keeps its own path, name and unsaved state.
                    if (project == saved) {
                        clean = new Snapshot(imgs, s, ov, ed);
                        projectPath = target;
                        projectName = projectNameFrom(target.getFileName().toString());
                        backupOnSave = null;
                    }
                    if (status == writing || status == null)
                        status = new Status("success", kept[0] == null ? "Project saved." : "Project saved. The old file was kept as " + kept[0].getFileName() + ".", target);
                    recent = list;
                }
                emit();
            } finally {
                done.complete(null);
            }
        }, env.ui());
        return done;
    }

    // The recent list: main's recent.json in userData.
    private static final ObjectMapper JSON = new ObjectMapper();

    private Path recentFile() { return env.userData().resolve("recent.json"); }

    private List<RecentProject> readRecent() {
        try {
            List<RecentProject> list = JSON.readValue(recentFile().toFile(), new TypeReference<List<RecentProject>>() {});
            return list.stream().filter(r -> r != null && r.path() != null).toList();
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    private void writeRecent(List<RecentProject> list) throws IOException {
        Files.createDirectories(env.userData());
        JSON.writeValue(recentFile().toFile(), list);
    }

    /** Puts `entry` first in recent.json; returns the list as written. */
    private List<RecentProject> remember(RecentProject entry) throws IOException {
        List<RecentProject> list = new ArrayList<>();
        list.add(entry);
        for (RecentProject r : readRecent()) if (!r.path().equals(entry.path())) list.add(r);
        List<RecentProject> kept = List.copyOf(list.subList(0, Math.min(RECENT_MAX, list.size())));
        writeRecent(kept);
        return kept;
    }

    public void loadRecent() {
        recent = readRecent();
        emit();
    }

    // ---- exports ----

    public CompletableFuture<Void> export3mf() {
        return exportModel("3mf", (m, plan, title) -> {
            List<Zip.ZipEntry> entries = new ArrayList<>();
            for (ThreeMf.PackagePart p : ThreeMf.buildPackage(new ThreeMf.ModelPartOptions(m.bodies(), m.frame(), m.palette(), plan, title, env.appVersion())))
                entries.add(new Zip.ZipEntry(p.path(), p.text().getBytes(StandardCharsets.UTF_8)));
            // [Content_Types].xml must be the first entry in an OPC package.
            entries.sort((x, y) -> x.path().equals("[Content_Types].xml") ? -1 : y.path().equals("[Content_Types].xml") ? 1 : 0);
            return Zip.makeZip(entries);
        }, m -> "Exported " + m.bodies().size() + " bodies.");
    }

    public CompletableFuture<Void> exportStl() {
        return exportModel("stl", (m, plan, title) -> Stl.writeBinaryStl(m.bodies(), m.frame(), title), m -> "Exported STL.");
    }

    private interface Writer { byte[] bytes(BuiltModel m, Types.LayerPlan plan, String title); }

    private CompletableFuture<Void> exportModel(String ext, Writer writer, java.util.function.Function<BuiltModel, String> done) {
        if (result == null || exporting || exportQueued) return CompletableFuture.completedFuture(null);
        // The path first, so the dialog opens at once and a cancel builds nothing (#234).
        Path target = env.dialogs().saveExport(projectName + "." + ext, ext);
        if (target == null) return CompletableFuture.completedFuture(null);
        exportQueued = true;
        status = null;
        emit();
        // Never a stale model: build it first if it is out of date ("Rendering…"), then write it ("Saving…").
        return renderModel().thenComposeAsync(v -> {
            if (model == null || modelStale) throw new IllegalStateException("The model couldn't be built, so nothing was exported.");
            BuiltModel m = model;
            Types.LayerPlan plan = lastImage == null ? null : lastImage.plan;
            String title = projectName;
            exporting = true;
            emit();
            return CompletableFuture.supplyAsync(() -> {
                try {
                    Files.write(target, writer.bytes(m, plan, title));
                    return target;
                } catch (IOException e) {
                    throw new CompletionException(e);
                }
            }, env.worker());
        }, env.ui()).handleAsync((saved, err) -> {
            exporting = false;
            exportQueued = false;
            if (err != null) fail(err);
            else status = new Status("success", done.apply(model), saved);
            emit();
            return null;
        }, env.ui());
    }

    public void exportSvg() {
        if (svg == null || running) return;
        Path target = env.dialogs().saveExport(projectName + ".svg", "svg");
        if (target == null) return;
        try {
            Files.writeString(target, Svg.svgDocument(svg), StandardCharsets.UTF_8);
            status = new Status("success", "Saved an SVG with " + svg.groups().size() + " colors.", target);
        } catch (IOException e) {
            fail(e);
        }
        emit();
    }

    /** One SVG per color, into a folder the user picks: a slicer's SVG tool makes one part per file. */
    public void exportSvgFiles() {
        if (svg == null || running || svg.groups().isEmpty()) return;
        Path dir = env.dialogs().chooseFolder();
        if (dir == null) return;
        try {
            Path first = null;
            for (SvgGroup g : svg.groups()) {
                // Keep each name a plain file in that folder.
                Path f = dir.resolve(Path.of(projectName + "-" + g.id() + ".svg").getFileName());
                Files.writeString(f, Svg.svgDocument(svg, List.of(g)), StandardCharsets.UTF_8);
                if (first == null) first = f;
            }
            status = new Status("success", "Saved " + svg.groups().size() + " SVG files, one per color.", first);
        } catch (IOException | RuntimeException e) {
            fail(e);
        }
        emit();
    }

}
