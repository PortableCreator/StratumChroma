package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputControl;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.HeaderBar;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * StratumChroma in JavaFX (#164): the window, its title bar and the four parts over AppState
 * (chroma-services). The title bar is a HeaderBar over StageStyle.EXTENDED where that preview API is on.
 *
 * A .scproj path among the arguments opens that project (a file association's command line).
 *
 * Arguments (for checks, not users):
 *   --screenshot out.png [images... | project.scproj] [--3d] [--rulers] [--drag] [--shape kind] [--projects] [--tour] [--ask] [--zoom f] [--size WxH] [--export file]
 *                [--select a|L1..] [--view front|back|iso] [--generate] [--face-back] [--edit [--move]]  loads the images
 *                                     (merging the layers), --rulers shows
 *                                     the rulers with a guide, --3d renders the
 *                                     model, --edit opens the image editor on the
 *                                     selected image with two strokes and a Magic wand selection (--move: then a box mid-move,
 *                                     snapped, its guides drawn), writes the window and exits.
 *   --regress out a b c               gate 3's release checks (Regress); exits 0 when all pass.
 *   --auto a b c ...                  the memory steps (#160): prints "STEP name" at each and waits for a
 *                                     line on stdin: idle, A loaded, all merged, 10 Edge smoothing steps (#232),
 *                                     3D model rendered.
 */
public class App extends Application {
    /** The packaged app's version (package.sh's VERSION, which jpackage passes on); "dev" when run from Gradle. */
    public static final String VERSION = System.getProperty("jpackage.app-version", "dev");
    /** Once nothing has changed for this long, a full GC gives the heap back (#172). */
    static final long IDLE_GC_MS = 1500;

    private AppState st;
    private Workbench bench;
    private FxPlatform platform;
    private final ScheduledExecutorService idle = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "idle-gc");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> idleGc;
    /** the last input on the window (System.nanoTime) and whether a mouse button is down: the idle GC waits for both (#232) */
    private volatile long lastInput;
    private volatile boolean pressed;

    @Override
    public void start(Stage stage) {
        List<String> args = getParameters().getRaw();
        int regress = args.indexOf("--regress");
        // --regress keeps its recent list and preferences to itself (#269), set before anything reads them
        platform = new FxPlatform(() -> stage, regress >= 0 ? Path.of(args.get(regress + 1)).resolve("user-data") : null);
        st = new AppState(platform.seams());
        bench = new Workbench(st, platform);
        boolean extended = Boolean.getBoolean("javafx.enablePreview");
        HBox title = Shell.titleBar(st.projectName());
        Parent top;
        if (extended) {
            HeaderBar bar = new HeaderBar();
            bar.setCenter(title);
            bar.setMinHeight(Tokens.TITLEBAR_H);
            stage.initStyle(StageStyle.EXTENDED);
            top = bar;
        } else top = title;
        VBox main = new VBox(top, bench.columns());
        // The tour and the dialog lie over the window (#62, #70).
        Overlay overlay = new Overlay();
        platform.overlay = overlay;
        javafx.scene.layout.StackPane root = new javafx.scene.layout.StackPane(main, overlay);
        root.getStyleClass().add("app");
        root.setStyle("-fx-font-family: \"" + sansFamily() + "\";");
        Scene scene = new Scene(root, 1440, 900);
        scene.getStylesheets().addAll(css("tokens.css"), css("app.css"));
        stage.setMinWidth(Tokens.WINDOW_MIN);
        stage.setMinHeight(700);
        stage.setScene(scene);
        // The app icon (chroma-app/icons/icon.svg, rendered by ./gradlew :tools:icon) in the title bar and taskbar.
        for (int size : new int[] {16, 32, 48, 256}) stage.getIcons().add(new javafx.scene.image.Image(App.class.getResource("icon-" + size + ".png").toExternalForm()));
        root.setFocusTraversable(true);
        Platform.runLater(root::requestFocus);

        Button undo = (Button) title.lookup("#undo"), redo = (Button) title.lookup("#redo");
        Label projectTitle = (Label) title.lookup("#project-title");
        undo.setOnAction(e -> st.undo());
        redo.setOnAction(e -> st.redo());
        Runnable titles = () -> {
            String name = st.projectName() + (st.isDirty() ? " · unsaved" : "");
            projectTitle.setText("— " + name);
            stage.setTitle("StratumChroma — " + name);
            // the editor has its own History (Ctrl+Z inside it); the app's undo waits for Done
            undo.setDisable(st.past().isEmpty() || st.isEditing());
            redo.setDisable(st.future().isEmpty() || st.isEditing());
        };
        st.addListener(() -> { titles.run(); settle(); });
        scene.addEventFilter(javafx.scene.input.InputEvent.ANY, e -> {
            lastInput = System.nanoTime();
            if (e instanceof javafx.scene.input.MouseEvent m) pressed = m.isPrimaryButtonDown() || m.isSecondaryButtonDown() || m.isMiddleButtonDown();
        });
        titles.run();
        st.loadRecent();

        // A drop anywhere adds the files (the first becomes A when there is none).
        scene.setOnDragOver(e -> { if (e.getDragboard().hasFiles()) e.acceptTransferModes(TransferMode.COPY); e.consume(); });
        scene.setOnDragDropped(e -> {
            bench.addFiles(e.getDragboard().getFiles().stream().map(File::toPath).toList());
            e.setDropCompleted(true);
            e.consume();
        });
        keys(scene, st, bench);
        // Held Alt shows every eyedropper and marks the row under the pointer (#56); losing focus lets it go.
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (e.getCode() == KeyCode.ALT) st.setAltHeld(true); });
        scene.addEventFilter(KeyEvent.KEY_RELEASED, e -> { if (e.getCode() == KeyCode.ALT) st.setAltHeld(false); });
        stage.focusedProperty().addListener((o, was, now) -> { if (!now) { st.setAltHeld(false); bench.editor.blur(); } });
        // Armed, a click anywhere but a picture, a palette row or an eyedropper cancels (#56).
        scene.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> {
            if (st.picking() == null) return;
            for (javafx.scene.Node n = e.getPickResult().getIntersectedNode(); n != null; n = n.getParent())
                if (n.getStyleClass().contains("pickable") || n.getStyleClass().contains("swatch-row") || n.getStyleClass().contains("eyedrop")) return;
            st.setPicking(null);
        });
        // Closing asks first when there are unsaved changes (#70, #98).
        stage.setOnCloseRequest(e -> {
            // A save still being written waits too, so the JVM never exits mid-write (#231).
            if (!st.isDirty() && !st.busy()) return;
            e.consume();
            st.requestClose().thenAccept(ok -> { if (ok) Platform.runLater(Platform::exit); });
        });

        Tour tour = new Tour(st, overlay, platform);
        Button gear = (Button) title.lookup("#settings");
        gear.setOnAction(e -> settings(gear, tour));
        int sizeAt = args.indexOf("--size");
        if (sizeAt >= 0) {
            String[] wh = args.get(sizeAt + 1).split("x");
            stage.setWidth(Double.parseDouble(wh[0]));
            stage.setHeight(Double.parseDouble(wh[1]));
        }
        stage.show();
        // The first launch shows the tour; the checks never do (--tour shows it for a screenshot).
        if (args.contains("--tour")) tour.start();
        else if (!args.contains("--screenshot") && !args.contains("--auto") && !args.contains("--regress")) tour.startIfNew();
        // A project given on the command line opens (#165): what a .scproj file association runs.
        args.stream().filter(a -> a.toLowerCase().endsWith(".scproj")).findFirst()
                .ifPresent(a -> Platform.runLater(() -> st.openRecent(Path.of(a))));
        // Gate 3's regression run (#164): --regress <outdir> <ChessKids.png> <Icon.jpg> <logo.jpg>
        if (regress >= 0) {
            Regress r = new Regress(st, platform, scene, bench, tour, Path.of(args.get(regress + 1)));
            Thread.ofPlatform().daemon().start(() -> {
                int code = 1;
                try {
                    code = r.run(Path.of(args.get(regress + 2)), Path.of(args.get(regress + 3)), Path.of(args.get(regress + 4)));
                } catch (Exception e) {
                    e.printStackTrace();
                }
                int exit = code;
                Platform.runLater(() -> { Platform.exit(); System.exit(exit); });
            });
        }
        int shot = args.indexOf("--screenshot");
        if (shot >= 0 && shot + 1 < args.size()) screenshot(scene, Path.of(args.get(shot + 1)), files(args.subList(shot + 2, args.size())), args.contains("--3d"), args);
        int auto = args.indexOf("--auto");
        if (auto >= 0) Thread.ofPlatform().daemon().start(() -> autoRun(files(args.subList(auto + 1, args.size()))));
    }

    /**
     * App settings and help (design/components/Settings, #123): a flyout under the gear, Esc or a click
     * outside closes it and focus goes back to the gear. App-wide and not in the project, so no undo step.
     * Performance is left out: the JavaFX app has no filter pool to size yet (#167).
     */
    private void settings(Button gear, Tour tour) {
        javafx.stage.Popup pop = new javafx.stage.Popup();
        pop.setAutoHide(true);
        pop.setHideOnEscape(true);
        Label head = new Label("HELP");
        head.getStyleClass().addAll("t-column-header", "muted");
        Button take = new Button("Take the tour");
        take.setOnAction(e -> { pop.hide(); tour.start(); });
        Label version = new Label("Version " + VERSION);
        version.getStyleClass().add("faint");
        VBox card = new VBox(10, head, take, version);
        card.getStyleClass().addAll("app", "flyout");
        card.setStyle("-fx-font-family: \"" + sansFamily() + "\";");
        card.getStylesheets().addAll(css("tokens.css"), css("app.css"));
        card.setPadding(new javafx.geometry.Insets(16));
        card.setPrefWidth(320);
        card.setAccessibleRole(javafx.scene.AccessibleRole.DIALOG);
        card.setAccessibleText("Settings");
        pop.getContent().add(card);
        pop.setOnHidden(e -> gear.requestFocus());
        var b = gear.localToScreen(gear.getBoundsInLocal());
        pop.show(gear, b.getMaxX() - 320, b.getMaxY() + 4);
        take.requestFocus();
    }

    /**
     * A run leaves several times its live data behind (about 50 MB live after one with three images, 240 MB
     * committed), and the Serial collector gives the heap back only after a full GC (#172).
     */
    private void settle() {
        if (idleGc != null) idleGc.cancel(false);
        idleGc = idle.schedule(() -> {
            CompletableFuture<Boolean> quiet = new CompletableFuture<>();
            Platform.runLater(() -> quiet.complete(!st.running() && !st.exporting()));
            if (!quiet.join()) return;
            // A full collection stops the app for 30–80 ms: not mid-gesture or mid-tween, so try again once they rest.
            if (pressed || Motion.busy() || System.nanoTime() - lastInput < IDLE_GC_MS * 1_000_000) Platform.runLater(this::settle);
            else System.gc();
        }, IDLE_GC_MS, TimeUnit.MILLISECONDS);
    }

    private static List<Path> files(List<String> paths) {
        List<Path> out = new ArrayList<>();
        // A project among them is opened, not added as an image.
        for (String p : paths) if (p.startsWith("--")) break; else if (!p.toLowerCase().endsWith(".scproj")) out.add(Path.of(p));
        return out;
    }

    /** Runs fn on the FX thread, then waits until the state has a result for the latest change. */
    private void andSettle(Runnable fn) throws Exception {
        Platform.runLater(fn);
        Thread.sleep(400);
        while (true) {
            CompletableFuture<Boolean> done = new CompletableFuture<>();
            Platform.runLater(() -> done.complete(!st.running() && !st.busy() && st.result() != null));
            if (done.get()) break;
            Thread.sleep(200);
        }
        Thread.sleep(800);
    }

    private void mergeAll() {
        st.settings().added().forEach(e -> st.setPlacement("merge", e.id()));
    }

    private void render() throws Exception {
        CompletableFuture<Void> rendered = new CompletableFuture<>();
        Platform.runLater(() -> st.generate().whenComplete((v, e) -> rendered.complete(null)));
        rendered.get();
        Thread.sleep(1000);
    }

    private void screenshot(Scene scene, Path out, List<Path> images, boolean model, List<String> args) {
        Thread.ofPlatform().daemon().start(() -> {
            try {
                // A project on the command line: wait for it to open.
                if (images.isEmpty() && args.stream().anyMatch(a -> a.toLowerCase().endsWith(".scproj"))) andSettle(() -> { });
                if (!images.isEmpty()) {
                    andSettle(() -> bench.addFiles(images));
                    if (images.size() > 1) andSettle(this::mergeAll);
                    if (args.contains("--rulers")) andSettle(() -> {
                        st.setRulers(true);
                        st.setGuides(new com.portablecreator.stratumchroma.core.Types.Guides(List.of(0.0), List.of()));
                    });
                    if (args.contains("--drag")) drag(scene);
                    if (args.contains("--pick")) pick(scene);
                    int shape = args.indexOf("--shape");
                    if (shape >= 0) andSettle(() -> st.patchSettings("shape",
                            com.portablecreator.stratumchroma.services.Records.with(st.settings().shape(), "kind", args.get(shape + 1))));
                    if (model) {
                        andSettle(() -> st.patchSettings("mode", "3d"));
                        render();
                    }
                }
                // For a project too (the Store screenshots): --select <a|L1..>, --view <front|back|iso>, --generate, --face-back.
                int selectAt = args.indexOf("--select");
                if (selectAt >= 0) Platform.runLater(() -> st.selectSide(args.get(selectAt + 1)));
                int viewAt = args.indexOf("--view");
                if (viewAt >= 0) Platform.runLater(() -> st.setModelView(args.get(viewAt + 1)));
                if (args.contains("--generate")) render();
                if (args.contains("--face-back")) Platform.runLater(() -> ((javafx.scene.control.ToggleButton) scene.lookup("#face-back")).setSelected(true));
                if (args.contains("--projects")) Platform.runLater(st::toggleLibrary);
                if (args.contains("--edit")) Platform.runLater(() -> {
                    st.beginEdit(st.selectedSide());
                    PixelEditor ed = bench.editor;
                    var img = ed.copy();
                    ed.strokeBegin(img.width() * 0.2, img.height() * 0.3, false);
                    ed.strokeTo(img.width() * 0.6, img.height() * 0.5);
                    ed.strokeEnd();
                    ed.select(PixelEditor.Tool.ERASER);
                    ed.strokeBegin(img.width() * 0.3, img.height() * 0.7, false);
                    ed.strokeTo(img.width() * 0.7, img.height() * 0.7);
                    ed.strokeEnd();
                    ed.undo();
                    // #77: a Magic wand selection, so its options and the outline show
                    ed.select(PixelEditor.Tool.WAND);
                    ed.wandAt(img.width() / 2, img.height() / 2, com.portablecreator.stratumchroma.core.PixelEdit.Mode.REPLACE);
                    // #78 (--move): a box lifted and dragged mid-way, snapped to the image's centre lines, its guides drawn
                    if (args.contains("--move")) {
                        ed.select(PixelEditor.Tool.SELECT_RECT);
                        ed.selectBox(img.width() * 0.15, img.height() * 0.62, img.width() * 0.4, img.height() * 0.8, com.portablecreator.stratumchroma.core.PixelEdit.Mode.REPLACE, false);
                        ed.select(PixelEditor.Tool.MOVE);
                        ed.moveBegin(img.width() * 0.2, img.height() * 0.7);
                        ed.moveDrag(img.width() * 0.43, img.height() * 0.49, false);
                    }
                });
                // --export <file>: Generate SVG and Save SVG to it, so the "Done." notice shows.
                int exportAt = args.indexOf("--export");
                if (exportAt >= 0) {
                    andSettle(() -> { st.patchSettings("mode", "svg"); st.generate(); });
                    platform.scriptedPaths.add(Path.of(args.get(exportAt + 1)));
                    andSettle(st::exportSvg);
                }
                int zoomAt = args.indexOf("--zoom");
                if (zoomAt >= 0) Platform.runLater(() -> ((FaceView) scene.lookup(".face")).zoomBy(Double.parseDouble(args.get(zoomAt + 1))));
                // --ask: New project on unsaved work, so the save-changes dialog shows (#70).
                if (args.contains("--ask")) Platform.runLater(st::newProject);
                Thread.sleep(600);
                CompletableFuture<Void> f = new CompletableFuture<>();
                Platform.runLater(() -> {
                    try {
                        // --column: the whole Model settings content, scrolled or not.
                        javafx.scene.Node column = args.contains("--column") ? scene.lookup(".model-settings-body") : null;
                        javax.imageio.ImageIO.write(toBuffered(column != null ? column.snapshot(null, null) : scene.snapshot(null)), "png", out.toFile());
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                    f.complete(null);
                });
                f.get();
                // The rulers are the user's setting (Prefs): leave it as it was.
                if (args.contains("--rulers")) Platform.runLater(() -> st.setRulers(false));
                Thread.sleep(200);
            } catch (Exception e) {
                e.printStackTrace();
            }
            Platform.exit();
        });
    }

    /** Drags the selected layer's box 80 px right and 40 down with the system pointer, as a user would. */
    private void drag(Scene scene) throws Exception {
        CompletableFuture<javafx.geometry.Point2D> at = new CompletableFuture<>();
        Platform.runLater(() -> {
            javafx.scene.Node box = scene.lookup(".gizmo-box");
            var b = box == null || !box.isVisible() ? null : box.localToScreen(box.getBoundsInLocal());
            at.complete(b == null ? null : new javafx.geometry.Point2D(b.getCenterX(), b.getCenterY()));
        });
        javafx.geometry.Point2D c = at.get();
        if (c == null) { System.err.println("drag: no placement box"); return; }
        andSettle(() -> {
            javafx.scene.robot.Robot robot = new javafx.scene.robot.Robot();
            robot.mouseMove(c);
            robot.mousePress(javafx.scene.input.MouseButton.PRIMARY);
            for (int i = 1; i <= 8; i++) robot.mouseMove(c.add(i * 10, i * 5));
            robot.mouseRelease(javafx.scene.input.MouseButton.PRIMARY);
        });
        CompletableFuture<String> t = new CompletableFuture<>();
        Platform.runLater(() -> t.complete(String.valueOf(st.settings().added().getLast().transform())));
        System.out.println("DRAG " + t.get());
    }

    /** Arms the last palette row's eyedropper and clicks the face's centre with the system pointer (#56). */
    private void pick(Scene scene) throws Exception {
        CompletableFuture<javafx.geometry.Point2D> at = new CompletableFuture<>();
        Platform.runLater(() -> {
            var rows = st.result().palette;
            st.setPicking(AppState.Picking.row(rows.getLast().index()));
            javafx.scene.Node face = scene.lookup(".face .pickable");
            var b = face.localToScreen(face.getBoundsInLocal());
            at.complete(new javafx.geometry.Point2D(b.getCenterX(), b.getCenterY()));
        });
        javafx.geometry.Point2D c = at.get();
        andSettle(() -> {
            javafx.scene.robot.Robot robot = new javafx.scene.robot.Robot();
            robot.mouseMove(c);
            robot.mouseClick(javafx.scene.input.MouseButton.PRIMARY);
        });
        CompletableFuture<String> t = new CompletableFuture<>();
        Platform.runLater(() -> t.complete("overrides " + st.overrides() + ", armed " + (st.picking() != null)));
        System.out.println("PICK " + t.get());
    }

    private void autoRun(List<Path> images) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in))) {
            Thread.sleep(2000);
            step(in, "idle, no image");
            andSettle(() -> bench.addFiles(images.subList(0, 1)));
            step(in, "A loaded");
            andSettle(() -> bench.addFiles(images.subList(1, images.size())));
            andSettle(this::mergeAll);
            step(in, "A + B + C merged");
            // Ten Edge smoothing steps on A, out and back to its value, so the 3D step's state is unchanged (#232).
            CompletableFuture<Double> start = new CompletableFuture<>();
            Platform.runLater(() -> start.complete(st.settings().smoothing()));
            double edge = start.get();
            for (int i = 1; i <= 10; i++) {
                double v = edge + 5 * (i <= 5 ? i : 10 - i);
                andSettle(() -> st.patchCleanup("a", "smoothing", v));
            }
            step(in, "A + B + C merged, 10 slider steps");
            andSettle(() -> st.patchSettings("mode", "3d"));
            render();
            Thread.sleep(500);
            step(in, "A + B + C merged, 3D model rendered");
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            Platform.exit();
        }
    }

    private void step(BufferedReader in, String name) throws Exception {
        CompletableFuture<String> info = new CompletableFuture<>();
        Platform.runLater(() -> info.complete((st.result() == null ? 0 : st.result().palette.size()) + " colors"
                + (st.model() == null ? "" : ", " + st.model().triangleCount() + " triangles")));
        System.out.println("STEP " + name + " | " + info.get() + " | pid=" + ProcessHandle.current().pid());
        System.out.flush();
        in.readLine();
    }

    /** The snapshot as an AWT image for ImageIO, without the javafx.swing module. */
    static java.awt.image.BufferedImage toBuffered(WritableImage img) {
        int w = (int) img.getWidth(), h = (int) img.getHeight();
        java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            img.getPixelReader().getPixels(0, y, w, 1, javafx.scene.image.PixelFormat.getIntArgbInstance(), row, 0, w);
            out.setRGB(0, y, w, 1, row, 0, w);
        }
        return out;
    }

    private static String css(String name) {
        return App.class.getResource(name).toExternalForm();
    }

    /** The design's sans face where the OS has it (Segoe UI Variable on Windows 11), else the system font. */
    static String sansFamily() {
        for (String f : List.of("Segoe UI Variable Text", "Segoe UI")) if (Font.getFamilies().contains(f)) return f;
        return Font.getDefault().getFamily();
    }

    public static void main(String[] args) {
        launch(args);
    }

    /** The scene's shortcut keys, in a method so PixelEditorTest routes keys through the same filters. */
    static void keys(Scene scene, AppState st, Workbench bench) {
        // Ctrl+S, Ctrl+Z, Ctrl+Y / Ctrl+Shift+Z; a focused text field keeps its own undo (#28).
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            // Esc cancels an armed eyedropper (#56).
            if (e.getCode() == KeyCode.ESCAPE && st.picking() != null) { st.setPicking(null); e.consume(); return; }
            if (scene.getFocusOwner() instanceof TextInputControl) return;
            // A question over the editor (#256) has the keys: none reach the canvas or its History behind it.
            if (st.isEditing() && st.question() != null) return;
            // The editor's keys and its own History while it is open (#76).
            if (bench.editor.key(e)) return;
            if (new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN).match(e)) { st.saveProject(); e.consume(); }
            else if (new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN).match(e)
                    || new KeyCodeCombination(KeyCode.Y, KeyCombination.SHORTCUT_DOWN).match(e)) { st.redo(); e.consume(); }
            else if (new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN).match(e)) { st.undo(); e.consume(); }
        });
        scene.addEventFilter(KeyEvent.KEY_RELEASED, e -> bench.editor.key(e));
    }
}
