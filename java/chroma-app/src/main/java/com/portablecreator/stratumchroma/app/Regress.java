package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.PixelEdit;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.services.AppState;
import com.portablecreator.stratumchroma.services.Records;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Gate 3's regression run (#164): the 33 checks Electron 0.4.0 passed before its release (its regress.cjs and
 * regress2.cjs), then the Alt eyedropper and the image editor (#76), against the JavaFX app. It drives the real window: the app state's actions, the keys through the
 * scene (Alt+Down, Ctrl+Z, Ctrl+S), the tour's sample button; only the file pickers and the save question are
 * scripted (FxPlatform's queues), since a test cannot click native dialogs. Prints PASS / FAIL per check and exits
 * 0 when all pass. `--regress <outdir> <ChessKids.png> <Icon.jpg> <logo.jpg>`
 */
final class Regress {
    private final AppState st;
    private final FxPlatform platform;
    private final Scene scene;
    private final Workbench bench;
    private final Tour tour;
    private final Path out;
    private final List<String> failed = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private int passed;

    Regress(AppState st, FxPlatform platform, Scene scene, Workbench bench, Tour tour, Path out) {
        this.st = st;
        this.platform = platform;
        this.scene = scene;
        this.bench = bench;
        this.tour = tour;
        this.out = out;
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> errors.add(t.getName() + ": " + e));
    }

    // ---- driving ----

    private <T> T fx(Callable<T> c) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> {
            try { f.complete(c.call()); } catch (Throwable e) { f.completeExceptionally(e); }
        });
        return f.get();
    }

    private void fx(Runnable r) throws Exception { fx(() -> { r.run(); return null; }); }

    /** Until the latest change has a result and nothing runs, twice in a row (a suggestion can start a run). */
    private void settle() throws Exception {
        Thread.sleep(300);
        int quiet = 0;
        for (int i = 0; i < 600 && quiet < 2; i++) {
            boolean idle = fx(() -> !st.running() && !st.exporting() && !st.busy() && (st.images().a() == null || st.result() != null));
            quiet = idle ? quiet + 1 : 0;
            Thread.sleep(idle ? 500 : 100);
        }
    }

    private void await(CompletableFuture<?> f) throws Exception { f.get(); settle(); }

    private void key(Node target, KeyCode code, boolean shortcut, boolean shift, boolean alt) throws Exception {
        // JavaFX's shortcut is Meta (Cmd) on macOS, Control elsewhere
        boolean mac = System.getProperty("os.name", "").startsWith("Mac");
        fx(() -> Event.fireEvent(target, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, shortcut && !mac, alt, shortcut && mac)));
        settle();
    }

    /** Equal images, where a clear pixel's color does not count (a PNG need not keep it). */
    private static boolean samePixels(byte[] a, byte[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i += 4) {
            if (a[i + 3] != b[i + 3]) return false;
            if (a[i + 3] != 0 && (a[i] != b[i] || a[i + 1] != b[i + 1] || a[i + 2] != b[i + 2])) return false;
        }
        return true;
    }

    /** The layer rows top to bottom, as letters ("C B A"). */
    private String rows() throws Exception {
        return fx(() -> {
            List<String> l = new ArrayList<>();
            List<AddedImage> added = st.settings().added();
            for (int i = added.size() - 1; i >= 0; i--) l.add(Types.letterOfId(added.get(i).id()));
            if (st.images().a() != null) l.add("A");
            return String.join(" ", l);
        });
    }

    /** The palette as "id:hex" in row order. */
    private String pal() throws Exception {
        return fx(() -> st.result() == null ? "" : st.result().palette.stream().map(p -> p.index() + ":" + p.hex()).collect(Collectors.joining(" ")));
    }

    private void check(String name, boolean ok, String detail) {
        if (ok) passed++;
        else failed.add(name);
        System.out.println((ok ? "PASS " : "FAIL ") + name + (detail == null || detail.isEmpty() ? "" : "  (" + detail + ")"));
        System.out.flush();
    }

    private void check(String name, boolean ok) { check(name, ok, ""); }

    private interface Step { void run() throws Exception; }

    private void step(String name, Step s) {
        try { s.run(); } catch (Throwable e) {
            check(name, false, "threw: " + String.valueOf(e).split("\n")[0]);
            // The whole trace, causes included: a race seen once in CI is otherwise only its first line.
            e.printStackTrace(System.out);
            System.out.flush();
        }
    }

    private static Map<String, byte[]> unzip(Path p) throws Exception {
        Map<String, byte[]> m = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(p))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                z.transferTo(b);
                m.put(e.getName(), b.toByteArray());
            }
        }
        return m;
    }

    /** On screen: it and every parent visible. */
    private static boolean shown(Node n) {
        for (Node p = n; p != null; p = p.getParent()) if (!p.isVisible()) return false;
        return n.getScene() != null;
    }

    private static long count(byte[] index, int id) {
        long n = 0;
        for (byte b : index) if ((b & 0xff) == id) n++;
        return n;
    }

    /** Pixels under alpha 128. */
    private static long clearCount(byte[] rgba) {
        long n = 0;
        for (int i = 3; i < rgba.length; i += 4) if ((rgba[i] & 0xff) < 128) n++;
        return n;
    }

    private static String text(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    private Path file(String name) throws Exception {
        Path p = out.resolve(name);
        Files.deleteIfExists(p);
        return p;
    }

    private static byte[] readOrNull(Path p) {
        try { return Files.readAllBytes(p); } catch (java.io.IOException e) { return null; }
    }

    /** The user's own preferences (FxPlatform's node), to compare; never printed. */
    private static Map<String, String> userPrefs() throws java.util.prefs.BackingStoreException {
        java.util.prefs.Preferences p = FxPlatform.userPrefs();
        Map<String, String> all = new LinkedHashMap<>();
        for (String k : p.keys()) all.put(k, p.get(k, null));
        return all;
    }

    // ---- the run ----

    int run(Path chessKids, Path icon, Path logo) throws Exception {
        Files.createDirectories(out);
        // The run keeps its recent list and preferences to itself (#269): the user's must be the same at the end.
        Path userRecent = FxPlatform.userData().resolve("recent.json");
        byte[] recent0 = readOrNull(userRecent);
        Map<String, String> prefs0 = userPrefs();
        Thread.sleep(1500);

        step("tour: Use a sample image loads image A", () -> {
            fx(() -> { tour.start(); });
            Node sample = fx(() -> scene.getRoot().lookupAll(".button").stream()
                    .filter(n -> n instanceof javafx.scene.control.Button b && "Use a sample image".equals(b.getText())).findFirst().orElse(null));
            check("tour offers Use a sample image on an empty window", sample != null);
            if (sample != null) fx(() -> ((javafx.scene.control.Button) sample).fire());
            settle();
            check("tour: Use a sample image loads image A", rows().equals("A"), rows());
            // Every step's target is on screen with an image loaded; each step's picture goes to the output folder.
            List<String> seen = new ArrayList<>();
            for (int i = 0; i < Tour.STEPS.size() && fx(tour::running); i++) {
                seen.add(fx(tour::shownTitle) + " (" + fx(tour::shownCount) + ")");
                Thread.sleep(400); // the cut-out's glide
                int n = i + 1;
                fx(() -> { javax.imageio.ImageIO.write(App.toBuffered(scene.snapshot(null)), "png", out.resolve("tour-" + n + ".png").toFile()); return null; });
                if (i < Tour.STEPS.size() - 1) key(scene.getRoot(), KeyCode.RIGHT, false, false, false);
            }
            check("the tour shows all " + Tour.STEPS.size() + " steps with an image", seen.size() == Tour.STEPS.size()
                    && seen.getLast().endsWith("(" + Tour.STEPS.size() + " of " + Tour.STEPS.size() + ")"), String.join(", ", seen));
            key(scene.getRoot(), KeyCode.ESCAPE, false, false, false);
            check("Esc skips the tour", !fx(tour::running));
        });

        step("load", () -> {
            platform.scriptedAnswers.add("discard");
            await(fx(st::newProject));
            fx(() -> bench.addFiles(List.of(chessKids)));
            settle();
            String p = pal(), layers = rows();
            // The layer rows too: a CI flake (run 48) failed here with only the color count to go on.
            check("ChessKids loads as A with a palette", layers.equals("A") && p.split(" ").length >= 2,
                    "layer rows \"" + layers + "\", " + p.split(" ").length + " colors");
        });

        step("alt eyedropper", () -> {
            key(scene.getRoot(), KeyCode.ALT, false, false, true);
            check("held Alt shows every eyedropper (#56)", fx(() -> st.altHeld() && !scene.getRoot().lookupAll(".eyedrop").isEmpty()
                    && scene.getRoot().lookupAll(".swatch-row .eyedrop").stream().allMatch(n -> n.getStyleClass().contains("shown"))));
            // Alt + click on the Result pane arms the row of the color there: the first of a few spots that is not clear.
            Node face = fx(() -> scene.getRoot().lookupAll(".face .pickable").stream().filter(Node::isVisible).findFirst().orElse(null));
            String size = face == null ? "no Result pane" : fx(() -> face.getBoundsInLocal().getWidth() + " x " + face.getBoundsInLocal().getHeight());
            for (double f : new double[] {0.5, 0.35, 0.65, 0.2, 0.8}) {
                if (face == null || fx(() -> st.picking() != null)) break;
                fx(() -> {
                    var b = face.getBoundsInLocal();
                    // The event takes scene coordinates; delivery maps them into the pane.
                    var at = face.localToScene(b.getMinX() + b.getWidth() * f, b.getMinY() + b.getHeight() * f);
                    Event.fireEvent(face, new javafx.scene.input.MouseEvent(javafx.scene.input.MouseEvent.MOUSE_CLICKED, at.getX(), at.getY(), 0, 0,
                            javafx.scene.input.MouseButton.PRIMARY, 1, false, false, true, false, false, false, false, false, false, true, null));
                });
                settle();
            }
            check("Alt + click on the Result pane arms its color's row", fx(() -> st.picking() != null), size);
            fx(() -> Event.fireEvent(scene.getRoot(), new KeyEvent(KeyEvent.KEY_RELEASED, "", "", KeyCode.ALT, false, false, false, false)));
            settle();
            check("letting go of Alt hides them again", !fx(st::altHeld));
            key(scene.getRoot(), KeyCode.ESCAPE, false, false, false);
        });

        step("svg", () -> {
            fx(() -> { st.patchSettings("mode", "svg"); st.generate(); });
            settle();
            Path svg = file("a.svg");
            platform.scriptedPaths.add(svg);
            fx(st::exportSvg);
            settle();
            String s = Files.exists(svg) ? Files.readString(svg) : "";
            int groups = s.split("<g id=\"T").length - 1;
            check("Save SVG writes one group per color, sized in mm", groups >= 2 && s.matches("(?s).*width=\"[\\d.]+mm\".*"), groups + " groups");
            Path dir = out.resolve("per-color");
            if (Files.exists(dir)) try (var l = Files.list(dir)) { for (Path f : l.toList()) Files.delete(f); }
            Files.createDirectories(dir);
            platform.scriptedPaths.add(dir);
            fx(st::exportSvgFiles);
            settle();
            long files;
            try (var l = Files.list(dir)) { files = l.count(); }
            check("Save one per color writes a file per group", files == groups, files + " files");
        });

        step("3mf and stl", () -> {
            fx(() -> st.patchSettings("mode", "3d"));
            settle();
            Path mf = file("a.3mf");
            platform.scriptedPaths.add(mf);
            await(fx(st::export3mf));
            Map<String, byte[]> z = unzip(mf);
            String first = z.keySet().iterator().next();
            String model = z.entrySet().stream().filter(e -> e.getKey().endsWith(".model")).map(e -> text(e.getValue())).collect(Collectors.joining());
            int comps = model.split("<component ").length - 1;
            check("3MF: [Content_Types].xml first, one object with components", first.equals("[Content_Types].xml") && comps >= 2, z.size() + " parts, " + comps + " components");
            check("3MF names the app's version", z.values().stream().anyMatch(b -> text(b).contains(App.VERSION)), App.VERSION);
            check("3MF has per-part extruders", z.entrySet().stream().anyMatch(e -> e.getKey().endsWith("model_settings.config") && text(e.getValue()).contains("extruder")));
            Path stl = file("a.stl");
            platform.scriptedPaths.add(stl);
            await(fx(st::exportStl));
            byte[] b = Files.readAllBytes(stl);
            long tris = b.length > 84 ? ByteBuffer.wrap(b, 80, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xffffffffL : -1;
            check("Save STL writes a binary STL", b.length > 84 && tris * 50 + 84 == b.length, b.length + " bytes");
            fx(() -> st.patchSettings("mode", "svg"));
            settle();
        });

        String[] p0 = new String[1];
        step("layers", () -> {
            fx(() -> bench.addFiles(List.of(icon, logo)));
            settle();
            check("two more images add as B and C, nothing replaced", rows().equals("C B A"), rows());
            p0[0] = pal();
            Node list = fx(() -> scene.getRoot().lookup(".layer-list"));
            fx(() -> st.selectSide(st.settings().added().getLast().id()));
            key(list, KeyCode.DOWN, false, false, true);
            check("Alt+Down moves C under B", rows().equals("B C A"), rows());
            key(scene.getRoot(), KeyCode.Z, true, false, false);
            check("Ctrl+Z puts C back in front", rows().equals("C B A"), rows());
            check("palette ids survive reorder and undo", pal().equals(p0[0]));
        });

        // #76 E8: transparent colors are the editor's Make a color transparent, here with Background only on B, and an
        // effect is one History step: Apply, then Ctrl+Z in the editor takes it back.
        step("transparent", () -> {
            String b = fx(() -> st.settings().added().getFirst().id());
            fx(() -> st.setPlacement("merge", b));
            settle();
            int past = fx(() -> st.past().size());
            fx(() -> st.selectSide(b));
            settle();
            Node edit = fx(() -> scene.getRoot().lookupAll(".button").stream()
                    .filter(n -> n instanceof javafx.scene.control.Button x && "Edit pixels".equals(x.getText())).findFirst().orElse(null));
            if (edit != null) fx(() -> ((javafx.scene.control.Button) edit).fire());
            settle();
            check("Edit pixels opens the editor on B", fx(() -> b.equals(st.editingKey())), edit == null ? "no Edit pixels button" : "");
            byte[] opened = fx(() -> bench.editor.copy().data().clone());
            fx(() -> {
                PixelEditor ed = bench.editor;
                byte[] d = ed.copy().data();
                // the color at B's corner, so the flood from the border reaches it
                ed.primary = com.portablecreator.stratumchroma.core.Color.toHex(d[0] & 0xff, d[1] & 0xff, d[2] & 0xff).toUpperCase();
                ed.fx = PixelEditor.Fx.TRANSPARENT;
                ed.fxBackgroundOnly = true;
            });
            fx(() -> bench.editor.applyEffect(bench.editor.effectNow())).get(60, java.util.concurrent.TimeUnit.SECONDS);
            byte[] cleared = fx(() -> bench.editor.copy().data().clone());
            String name = fx(() -> bench.editor.steps().get(bench.editor.current()).name());
            check("Make a color transparent with Background only clears B's border color as one History step",
                    "Make a color transparent".equals(name) && clearCount(cleared) > clearCount(opened)
                            && fx(() -> bench.editor.effects().size() == 1 && Boolean.TRUE.equals(bench.editor.effects().getFirst().backgroundOnly())),
                    name + ", " + clearCount(opened) + " -> " + clearCount(cleared) + " clear px");
            key(scene.getRoot(), KeyCode.Z, true, false, false);
            check("Ctrl+Z in the editor takes the effect back", fx(() -> java.util.Arrays.equals(opened, bench.editor.copy().data()) && bench.editor.effects().isEmpty()));
            key(scene.getRoot(), KeyCode.Y, true, false, false);
            Node done = fx(() -> bench.editor.panel().lookupAll(".button").stream()
                    .filter(n -> n instanceof javafx.scene.control.Button x && "Done".equals(x.getText())).findFirst().orElse(null));
            if (done != null) fx(() -> ((javafx.scene.control.Button) done).fire());
            settle();
            check("Done keeps it as B's effect, one app undo step", fx(() -> !st.isEditing() && st.effectsOf(b).size() == 1
                    && "transparent".equals(st.effectsOf(b).getFirst().kind()) && st.past().size() == past + 1), fx(() -> st.effectsOf(b).toString()));
            key(scene.getRoot(), KeyCode.Z, true, false, false);
            settle();
            check("Ctrl+Z after Done takes B's transparent color back", fx(() -> st.editedOf(b) == null && st.effectsOf(b).isEmpty()));
        });

        // #256: a click on another layer's row while editing asks to keep the edits, then edits that image.
        step("switch layers", () -> {
            String b = fx(() -> st.settings().added().getFirst().id());
            int past = fx(() -> st.past().size());
            check("the editor opens on B", fx(() -> st.beginEdit(b)));
            settle();
            fx(() -> {
                PixelEditor ed = bench.editor;
                int cx = ed.copy().width() / 2, cy = ed.copy().height() / 2;
                ed.strokeBegin(cx, cy, false);
                ed.strokeTo(cx + 10, cy);
                ed.strokeEnd();
            });
            int asked = platform.asked;
            platform.scriptedAnswers.add("keep");
            fx(() -> {
                Node row = scene.getRoot().lookup(".layer-list").lookupAll(".layer-row").stream()
                        .filter(r -> "a".equals(r.getUserData())).findFirst().orElseThrow();
                row.getOnMouseClicked().handle(null);
            });
            settle();
            check("A's row asks, and Keep edits keeps B's stroke as one step and edits A", platform.asked == asked + 1
                    && fx(() -> "a".equals(st.editingKey()) && "a".equals(bench.editor.key()) && st.editedOf(b) != null && st.past().size() == past + 1),
                    fx(() -> st.editingKey() + ", " + (st.past().size() - past) + " steps"));
            fx(() -> bench.editor.done());
            settle();
            check("Done on A unchanged adds no step", fx(() -> !st.isEditing() && st.past().size() == past + 1));
            key(scene.getRoot(), KeyCode.Z, true, false, false);
            settle();
            check("Ctrl+Z takes B's kept stroke back", fx(() -> st.editedOf(b) == null));
        });

        String[] saved = new String[2];
        step("projects", () -> {
            Path proj = file("a.scproj");
            platform.scriptedPaths.add(proj);
            key(scene.getRoot(), KeyCode.S, true, false, false);
            settle();
            var doc = new com.fasterxml.jackson.databind.ObjectMapper().readTree(proj.toFile());
            check("Ctrl+S saves a version 2 project with both added images", doc.path("version").asInt() == 2 && doc.path("images").path("added").size() == 2,
                    "version " + doc.path("version").asInt());
            saved[0] = rows();
            saved[1] = pal();
            int asked = platform.asked;
            await(fx(st::newProject));
            check("New project with nothing unsaved asks nothing", platform.asked == asked && rows().isEmpty(), rows());
            platform.scriptedPaths.add(proj);
            await(fx(st::openProject));
            check("opening it restores the layers", rows().equals(saved[0]), rows());
            check("opening it restores the palette", pal().equals(saved[1]));
        });

        step("shape", () -> {
            fx(() -> st.patchSettings("shape", Records.with(st.settings().shape(), Map.of("kind", "rounded-rect", "baseHex", "#ff00ff"))));
            settle();
            check("a Shape adds its base as the first palette row", fx(() -> Boolean.TRUE.equals(st.result().palette.getFirst().base())), pal().split(" ")[0]);
            int asked = platform.asked;
            platform.scriptedAnswers.add("cancel");
            await(fx(st::newProject));
            check("New project with unsaved changes asks first", platform.asked == asked + 1);
            check("Cancel keeps the project", rows().equals(saved[0]), rows());
            fx(() -> st.patchSettings("shape", Records.with(st.settings().shape(), "kind", "image")));
            settle();
        });

        // regress2: the back face, depth, noise reduction, the modes
        step("back face", () -> {
            String b = fx(() -> st.settings().added().getFirst().id());
            // Properties lists Back face only in 3D (design/components/Properties).
            fx(() -> st.selectSide(b));
            settle();
            boolean svgHasBack = fx(() -> ((javafx.scene.control.ChoiceBox<?>) scene.getRoot().lookup("#placement")).getItems().contains("Back face"));
            fx(() -> st.patchSettings("mode", "3d"));
            settle();
            boolean threeDHasBack = fx(() -> ((javafx.scene.control.ChoiceBox<?>) scene.getRoot().lookup("#placement")).getItems().contains("Back face"));
            check("SVG mode offers no back face; 3D mode does", !svgHasBack && threeDHasBack, "svg " + svgHasBack + ", 3d " + threeDHasBack);
            fx(() -> st.setPlacement("back", b));
            settle();
            check("B on the back face", fx(() -> "back".equals(st.result().layers.get(b).placement())), fx(() -> st.result().layers.get(b).placement()));
            check("Depth is blocked with a notice while B is on the back", fx(() -> st.depthBlocked() && scene.getRoot().lookupAll(".label").stream()
                    .anyMatch(n -> n.isVisible() && "Depth unavailable.".equals(((javafx.scene.control.Label) n).getText()))));
            Path mf = file("back.3mf");
            platform.scriptedPaths.add(mf);
            await(fx(st::export3mf));
            String model = unzip(mf).entrySet().stream().filter(e -> e.getKey().endsWith(".model")).map(e -> text(e.getValue())).collect(Collectors.joining());
            int backs = model.split(" back\"").length - 1;
            check("back-face 3MF has back-layer bodies", backs > 0, backs + " back bodies");
            fx(() -> st.setPlacement("merge", b));
            settle();
        });

        step("depth", () -> {
            fx(() -> st.setDepthEnabled(true));
            settle();
            int layers = fx(() -> st.result().plan == null ? 0 : st.result().plan.totalLayers());
            check("Depth mode plans layers", layers > 0, layers + " layers");
            Path mf = file("depth.3mf");
            platform.scriptedPaths.add(mf);
            await(fx(st::export3mf));
            check("Depth mode exports a 3MF", Files.size(mf) > 0);
            fx(() -> st.setDepthEnabled(false));
            settle();
        });

        // Noise reduction is an editor effect (#76 E8): each method at 60, Done, then the app's undo.
        step("noise reduction", () -> {
            for (String m : List.of("bilateral", "guided", "median", "nlmeans")) {
                fx(() -> st.beginEdit("a"));
                settle();
                fx(() -> {
                    PixelEditor ed = bench.editor;
                    ed.fx = PixelEditor.Fx.NOISE;
                    ed.noiseMethod = m;
                    ed.fxLevels[PixelEditor.Fx.NOISE.ordinal()] = 60;
                });
                fx(() -> bench.editor.applyEffect(bench.editor.effectNow())).get(60, java.util.concurrent.TimeUnit.SECONDS);
                fx(() -> bench.editor.done());
                settle();
                int n = fx(() -> st.result().palette.size());
                boolean kept = fx(() -> st.effectsOf("a").equals(List.of(com.portablecreator.stratumchroma.core.Effects.Effect.noise(60, m))));
                check("Noise reduction " + m + " at 60 in the editor gives a palette", kept && n >= 2, n + " colors");
                key(scene.getRoot(), KeyCode.Z, true, false, false);
                settle();
            }
        });

        // #76: the image editor on A, a Brush stroke in a palette color, Done, the app's undo, and the project.
        step("image editor", () -> {
            fx(() -> st.selectSide("a"));
            settle();
            String p1 = pal();
            byte[] face0 = fx(() -> st.result().faceA.index().clone());
            int past = fx(() -> st.past().size());
            Node edit = fx(() -> scene.getRoot().lookupAll(".button").stream()
                    .filter(n -> n instanceof javafx.scene.control.Button b && "Edit pixels".equals(b.getText())).findFirst().orElse(null));
            if (edit != null) fx(() -> ((javafx.scene.control.Button) edit).fire());
            settle();
            check("Edit pixels opens the editor on A and hides the model", fx(() -> "a".equals(st.editingKey())
                    && scene.getRoot().lookupAll(".face").stream().noneMatch(Regress::shown)), edit == null ? "no Edit pixels button" : "");
            PaletteEntry paint = fx(() -> st.result().palette.stream().filter(p -> p.base() == null).reduce((a, b) -> b).orElseThrow());
            byte[] opened = fx(() -> bench.editor.copy().data().clone());
            fx(() -> {
                PixelEditor ed = bench.editor;
                var img = ed.copy();
                ed.select(PixelEditor.Tool.BRUSH);
                ed.primary = paint.hex().toUpperCase();
                ed.size = Math.max(8, img.height() / 8.0);
                ed.strokeBegin(img.width() * 0.1, img.height() * 0.5, false);
                ed.strokeTo(img.width() * 0.9, img.height() * 0.5);
                ed.strokeEnd();
            });
            byte[] stroked = fx(() -> bench.editor.copy().data().clone());
            key(scene.getRoot(), KeyCode.Z, true, false, false);
            boolean undone = fx(() -> java.util.Arrays.equals(opened, bench.editor.copy().data()) && st.isEditing());
            key(scene.getRoot(), KeyCode.Y, true, false, false);
            check("Ctrl+Z and Ctrl+Y in the editor walk its own History", undone && fx(() -> java.util.Arrays.equals(stroked, bench.editor.copy().data())));
            Node done = fx(() -> bench.editor.panel().lookupAll(".button").stream()
                    .filter(n -> n instanceof javafx.scene.control.Button b && "Done".equals(b.getText())).findFirst().orElse(null));
            if (done != null) fx(() -> ((javafx.scene.control.Button) done).fire());
            settle();
            check("Done closes the editor as one app undo step", fx(() -> !st.isEditing() && st.past().size() == past + 1 && st.editedOf("a") != null),
                    fx(() -> (st.past().size() - past) + " steps"));
            String p2 = pal();
            // the palette is the original's: the same ids and hexes (the stroke paints over no whole color)
            boolean kept = java.util.Set.of(p1.split(" ")).equals(java.util.Set.of(p2.split(" ")));
            check("an edit keeps the palette's ids and hexes", kept, p1 + " / " + p2);
            byte[] face1 = fx(() -> st.result().faceA.index().clone());
            int id = paint.index();
            long n0 = count(face0, id), n1 = count(face1, id);
            check("the face shows the paint where painted", n1 > n0, paint.hex() + ": " + n0 + " -> " + n1 + " cells");
            key(scene.getRoot(), KeyCode.Z, true, false, false);
            check("Ctrl+Z restores the unedited face", fx(() -> st.editedOf("a") == null && java.util.Arrays.equals(face0, st.result().faceA.index())));
            key(scene.getRoot(), KeyCode.Y, true, false, false);
            check("Ctrl+Y redoes the edit", fx(() -> st.editedOf("a") != null && java.util.Arrays.equals(face1, st.result().faceA.index())));
            // Ctrl+S saves to the project opened above, with no dialog
            Path proj = file("a.scproj");
            key(scene.getRoot(), KeyCode.S, true, false, false);
            settle();
            var doc = new com.fasterxml.jackson.databind.ObjectMapper().readTree(proj.toFile());
            check("a project with an edit saves as version 3", doc.path("version").asInt() == 3, "version " + doc.path("version").asInt());
            await(fx(st::newProject));
            platform.scriptedPaths.add(proj);
            await(fx(st::openProject));
            check("reopening it brings the edit back", fx(() -> st.editedOf("a") != null && java.util.Arrays.equals(stroked, st.editedOf("a").data())
                    && java.util.Arrays.equals(face1, st.result().faceA.index())));
        });

        // #77 "Done when": a fill, a magic-wand delete and Ctrl+I then Delete, through Done, save and open, keep the palette and settings.
        step("image editor selections", () -> {
            fx(() -> st.selectSide("a"));
            settle();
            String p1 = pal();
            var settings1 = fx(st::settings);
            var overrides1 = fx(() -> new java.util.HashMap<>(st.overrides()));
            Node edit = fx(() -> scene.getRoot().lookupAll(".button").stream()
                    .filter(n -> n instanceof javafx.scene.control.Button b && "Edit pixels".equals(b.getText())).findFirst().orElse(null));
            if (edit != null) fx(() -> ((javafx.scene.control.Button) edit).fire());
            settle();
            check("Edit pixels opens the editor again", fx(() -> "a".equals(st.editingKey())), edit == null ? "no Edit pixels button" : "");
            fx(() -> {
                PixelEditor ed = bench.editor;
                var img = ed.copy();
                int w = img.width(), h = img.height(), r = Math.max(4, Math.min(w, h) / 20);
                // the bucket in a palette color other than the pixel's, clipped to a small box at the centre
                int i = (h / 2 * w + w / 2) * 4;
                String under = com.portablecreator.stratumchroma.core.Color.toHex(img.data()[i] & 0xff, img.data()[i + 1] & 0xff, img.data()[i + 2] & 0xff);
                ed.primary = st.result().palette.stream().filter(p -> p.base() == null && !p.hex().equalsIgnoreCase(under))
                        .map(p -> p.hex().toUpperCase()).findFirst().orElse("#000000");
                ed.tolerance = 0;
                ed.global = false;
                ed.select(PixelEditor.Tool.SELECT_RECT);
                ed.selectBox(w / 2 - r, h / 2 - r, w / 2 + r, h / 2 + r, PixelEdit.Mode.REPLACE, false);
                ed.select(PixelEditor.Tool.BUCKET);
                ed.bucketAt(w / 2, h / 2, false);
                // the wand's area, cut to a small box so the face keeps its colors, deleted
                ed.select(PixelEditor.Tool.WAND);
                ed.wandAt(w / 4, h / 2, PixelEdit.Mode.REPLACE);
                ed.select(PixelEditor.Tool.SELECT_RECT);
                ed.selectBox(w / 4 - r, h / 2 - r, w / 4 + r, h / 2 + r, PixelEdit.Mode.INTERSECT, false);
            });
            key(scene.getRoot(), KeyCode.DELETE, false, false, false);
            fx(() -> {
                var img = bench.editor.copy();
                int w = img.width(), h = img.height(), r = Math.max(4, Math.min(w, h) / 20);
                // all but a small box, for Ctrl+I to turn into that box
                bench.editor.selectAll();
                bench.editor.select(PixelEditor.Tool.SELECT_RECT);
                bench.editor.selectBox(3 * w / 4 - r, h / 2 - r, 3 * w / 4 + r, h / 2 + r, PixelEdit.Mode.SUBTRACT, false);
            });
            key(scene.getRoot(), KeyCode.I, true, false, false);
            key(scene.getRoot(), KeyCode.DELETE, false, false, false);
            List<String> names = fx(() -> bench.editor.steps().stream().map(PixelEditor.Step::name).toList());
            check("a fill, a wand delete and Ctrl+I then Delete are each a History step", names.contains("Paint bucket") && names.contains("Magic wand")
                    && names.contains("Invert selection") && names.stream().filter("Erase selection"::equals).count() == 2, String.join(", ", names));
            byte[] edited = fx(() -> bench.editor.copy().data().clone());
            Node done = fx(() -> bench.editor.panel().lookupAll(".button").stream()
                    .filter(n -> n instanceof javafx.scene.control.Button b && "Done".equals(b.getText())).findFirst().orElse(null));
            if (done != null) fx(() -> ((javafx.scene.control.Button) done).fire());
            settle();
            String p2 = pal();
            check("the selection edits keep the palette's ids and hexes", java.util.Set.of(p1.split(" ")).equals(java.util.Set.of(p2.split(" "))), p1 + " / " + p2);
            check("and the removals, overrides and transparent colors", fx(() -> settings1.equals(st.settings()) && overrides1.equals(st.overrides())));
            Path proj = file("a.scproj");
            key(scene.getRoot(), KeyCode.S, true, false, false);
            settle();
            await(fx(st::newProject));
            platform.scriptedPaths.add(proj);
            await(fx(st::openProject));
            String p3 = pal();
            check("they round-trip through save and open", fx(() -> st.editedOf("a") != null && samePixels(edited, st.editedOf("a").data()))
                    && java.util.Set.of(p1.split(" ")).equals(java.util.Set.of(p3.split(" "))), p3);
        });

        boolean danger = fx(() -> st.status() != null && st.status().kind().equals("danger"));
        check("no uncaught errors and no failed action", errors.isEmpty() && !danger, String.join(" | ", errors.stream().limit(3).toList()) + (danger ? " status: " + fx(() -> st.status().text()) : ""));
        check("the user's recent projects and preferences are untouched (#269)",
                java.util.Arrays.equals(recent0, readOrNull(userRecent)) && prefs0.equals(userPrefs()));
        System.out.println("RESULT " + passed + " of " + (passed + failed.size()) + " pass" + (failed.isEmpty() ? "" : "; failed: " + failed));
        return failed.isEmpty() ? 0 : 1;
    }
}
