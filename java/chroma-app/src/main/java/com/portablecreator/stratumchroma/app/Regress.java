package com.portablecreator.stratumchroma.app;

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
 * regress2.cjs), against the JavaFX app. It drives the real window: the app state's actions, the keys through the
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
            boolean idle = fx(() -> !st.running() && !st.exporting() && (st.images().a() == null || st.result() != null));
            quiet = idle ? quiet + 1 : 0;
            Thread.sleep(idle ? 500 : 100);
        }
    }

    private void await(CompletableFuture<?> f) throws Exception { f.get(); settle(); }

    private void key(Node target, KeyCode code, boolean shortcut, boolean shift, boolean alt) throws Exception {
        fx(() -> Event.fireEvent(target, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, shortcut, alt, false)));
        settle();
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
        try { s.run(); } catch (Throwable e) { check(name, false, "threw: " + String.valueOf(e).split("\n")[0]); }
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

    private static String text(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    private Path file(String name) throws Exception {
        Path p = out.resolve(name);
        Files.deleteIfExists(p);
        return p;
    }

    // ---- the run ----

    int run(Path chessKids, Path icon, Path logo) throws Exception {
        Files.createDirectories(out);
        // The tour step marks the tour seen; put the user's preference back afterwards.
        String tourSeen = platform.get(Tour.SEEN);
        Thread.sleep(1500);

        step("tour: Use a sample image loads image A", () -> {
            fx(() -> { tour.start(); });
            Node sample = fx(() -> scene.getRoot().lookupAll(".button").stream()
                    .filter(n -> n instanceof javafx.scene.control.Button b && "Use a sample image".equals(b.getText())).findFirst().orElse(null));
            check("tour offers Use a sample image on an empty window", sample != null);
            if (sample != null) fx(() -> ((javafx.scene.control.Button) sample).fire());
            settle();
            check("tour: Use a sample image loads image A", rows().equals("A"), rows());
            key(scene.getRoot(), KeyCode.ESCAPE, false, false, false);
            check("Esc skips the tour", !fx(tour::running));
        });

        step("load", () -> {
            platform.scriptedAnswers.add("discard");
            await(fx(st::newProject));
            fx(() -> bench.addFiles(List.of(chessKids)));
            settle();
            String p = pal();
            check("ChessKids loads as A with a palette", rows().equals("A") && p.split(" ").length >= 2, p.split(" ").length + " colors");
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

        step("transparent", () -> {
            String b = fx(() -> st.settings().added().getFirst().id());
            fx(() -> st.setPlacement("merge", b));
            settle();
            String hex = fx(() -> {
                var info = st.result().layers.get(b);
                for (PaletteEntry p : st.result().palette) if (info != null && info.colors().contains(p.index()) && p.base() == null) return p.center();
                return null;
            });
            fx(() -> st.toggleTransparent(b, List.of(hex)));
            settle();
            check("a transparent color can be set on B", fx(() -> Types.layerOf(st.settings(), b).cleanup().transparent().size()) == 1);
            fx(() -> st.patchCleanup(b, "backgroundOnly", true));
            settle();
            check("Background only clears B's transparent colors (#145)", fx(() -> Types.layerOf(st.settings(), b).cleanup().transparent().isEmpty()));
            fx(() -> st.patchCleanup(b, "backgroundOnly", false));
            settle();
        });

        String[] saved = new String[2];
        step("projects", () -> {
            Path proj = file("a.scproj");
            platform.scriptedPaths.add(proj);
            key(scene.getRoot(), KeyCode.S, true, false, false);
            for (int i = 0; i < 50 && !Files.exists(proj); i++) Thread.sleep(100);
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

        step("noise reduction", () -> {
            for (String m : List.of("bilateral", "guided", "median", "nlmeans")) {
                fx(() -> st.patchCleanup("a", Map.of("noise", 60.0, "noiseMethod", m)));
                settle();
                int n = fx(() -> st.result().palette.size());
                check("Noise reduction " + m + " at 60 gives a palette", n >= 2, n + " colors");
            }
        });

        boolean danger = fx(() -> st.status() != null && st.status().kind().equals("danger"));
        check("no uncaught errors and no failed action", errors.isEmpty() && !danger, String.join(" | ", errors.stream().limit(3).toList()) + (danger ? " status: " + fx(() -> st.status().text()) : ""));
        platform.put(Tour.SEEN, tourSeen);
        System.out.println("RESULT " + passed + " of " + (passed + failed.size()) + " pass" + (failed.isEmpty() ? "" : "; failed: " + failed));
        return failed.isEmpty() ? 0 : 1;
    }
}
