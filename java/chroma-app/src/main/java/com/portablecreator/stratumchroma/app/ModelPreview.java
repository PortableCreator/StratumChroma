package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Js;
import com.portablecreator.stratumchroma.core.Mesh;
import com.portablecreator.stratumchroma.core.Mesh.LatticeBody;
import com.portablecreator.stratumchroma.core.Pipeline.BuiltModel;
import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Svg;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.services.AppState;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.PerspectiveCamera;
import javafx.scene.SceneAntialiasing;
import javafx.scene.SubScene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.image.Image;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.transform.Rotate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.portablecreator.stratumchroma.app.Shell.checker;
import static com.portablecreator.stratumchroma.app.Shell.grow;
import static com.portablecreator.stratumchroma.app.Shell.header;

/**
 * The Model preview (design/components/ModelPreview, #153): row 1 the face as it will print with the
 * placement box and rulers (FaceView), row 2 the output, SVG or 3D, with its saves and the last action's notice
 * at its foot. Row 2 shows once Generate opens it, as column 4 did, and its × closes it.
 * The 3D view orbits, pans and zooms (#165); its mesh is the export's (100k triangles at Mesh grid 2048 with three
 * images, about 50 MB in JavaFX), so there is no decimated preview yet.
 */
final class ModelPreview extends VBox {
    private final AppState st;
    private final FaceView face;
    private final VBox emptyState;
    /** Between an import and its first picture (#230). */
    private final Label reading = Shell.label("Reading the image…");
    private final Label colorCount = new Label(), outName = new Label(), outStatus = new Label();
    private final StatusNotice notice;
    private final ToggleButton faceFront = new ToggleButton("Front"), faceBack = new ToggleButton("Back");
    private final HBox faceSeg = new HBox(faceFront, faceBack);
    private final CheckBox rulers = new CheckBox("Rulers"), auto = new CheckBox("Auto-render");
    private final ToggleButton modeSvg = new ToggleButton("SVG"), mode3d = new ToggleButton("3D model");
    private final Button generate = new Button("Generate SVG", Icons.of(Icons.MODEL));
    private final Button saveA = new Button(), saveB = new Button();
    final StackPane outBody = new StackPane();
    private final VBox output = new VBox();
    private final HBox outFoot = new HBox(12);
    /** Row 1's bottom bar: the mode, Auto-render, the notice while row 2 is closed (#235), the primary button. */
    private final HBox faceBar = Tour.target(new HBox(12), "export");
    private final ToggleButton vFront = new ToggleButton("Front"), vBack = new ToggleButton("Back"), vIso = new ToggleButton("Iso");
    private final HBox viewSeg = new HBox(vFront, vBack, vIso);
    private final Label sizeChip = new Label(), bodiesChip = new Label();
    private Group modelBody;
    /** The orbit (#165): the model's pitch and yaw, and the camera's distance; kept across renders. */
    private final Rotate rotX = new Rotate(-35, Rotate.X_AXIS), rotY = new Rotate(-30, Rotate.Y_AXIS);
    private PerspectiveCamera cam;
    private final javafx.scene.layout.Pane axes = new javafx.scene.layout.Pane();
    private double distance = 100, modelSize;
    /**
     * The camera's start distance, in model sizes (its larger side). The default camera sees 30 degrees
     * vertically, 0.54 x the distance: at 1.6 a square model's top and bottom were cut off, in every view.
     */
    private static final double FIT = 2.2;
    private String shownView;
    /** While a model builds: a 2px side-a bar sweeps along row 2's header and the last model turns slowly. */
    private final javafx.scene.layout.Region sweep = new javafx.scene.layout.Region();
    /** While the picture is recomputed (#230): the same bar along row 1's header, once it has lasted DEBOUNCE_MS. */
    private final javafx.scene.layout.Region faceSweep = new javafx.scene.layout.Region();
    final Rotate spin = new Rotate(0, Rotate.Y_AXIS);
    /** The turn easing back to 0 when a render stops (#235), and the camera's move to a preset. */
    final javafx.animation.Timeline spinBack = new javafx.animation.Timeline(), toPreset = new javafx.animation.Timeline();
    private final javafx.animation.AnimationTimer rendering = new javafx.animation.AnimationTimer() {
        private long last;
        @Override public void start() { last = 0; super.start(); }
        @Override public void handle(long now) {
            if (rendering3d) {
                slide(sweep, now);
                if (last != 0) spin.setAngle(spin.getAngle() + (now - last) / 1e9 * 15);
            }
            last = now;
            boolean show = recomputing && now - recomputeSince >= AppState.DEBOUNCE_MS * 1_000_000;
            faceSweep.setVisible(show);
            if (show && !reducedMotion()) slide(faceSweep, now);
        }
    };
    private boolean animating, rendering3d, recomputing;
    private long recomputeSince;
    /** The fit of the shown SVG to row 2's box: one pair of size listeners calls it (#229). */
    private Runnable fitSvg = () -> {};
    private SubScene shownSub;
    private Object shownOutput;
    private boolean syncing;

    ModelPreview(AppState st, Function<String, Image> source, Runnable addImages) {
        this.st = st;
        face = new FaceView(st, source);
        colorCount.getStyleClass().addAll("t-value", "muted");

        ToggleGroup fg = new ToggleGroup();
        faceFront.setToggleGroup(fg);
        faceBack.setToggleGroup(fg);
        faceFront.setSelected(true);
        faceBack.setId("face-back");
        fg.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) { a.setSelected(true); return; }
            face.setBackFace(b == faceBack);
        });
        faceSeg.getStyleClass().addAll("segmented", "small");
        rulers.getStyleClass().add("muted");
        rulers.setOnAction(e -> st.setRulers(rulers.isSelected()));
        HBox head = header("Model preview", faceSeg, grow(), rulers, colorCount);
        reading.setVisible(false);
        notice = new StatusNotice(st);

        Button add = new Button("Add image", Icons.of(Icons.ADD_IMAGE));
        add.getStyleClass().add("primary");
        add.setOnAction(e -> addImages.run());
        emptyState = new VBox(12, Shell.label("Start with an image: a PNG with a transparent background makes the outline. Several files at once become layers."), add);
        emptyState.setAlignment(Pos.CENTER);
        emptyState.setMaxSize(360, 160);

        ToggleGroup mg = new ToggleGroup();
        modeSvg.setToggleGroup(mg);
        mode3d.setToggleGroup(mg);
        mg.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) { a.setSelected(true); return; }
            String mode = b == mode3d ? "3d" : "svg";
            if (!syncing && !mode.equals(st.settings().mode())) st.patchSettings("mode", mode);
        });
        HBox seg = new HBox(mode3d, modeSvg); // the default first
        seg.getStyleClass().addAll("segmented", "small", "mode");
        auto.getStyleClass().add("muted");
        auto.setOnAction(e -> st.setAutoRender(auto.isSelected()));
        generate.getStyleClass().add("primary");
        generate.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE); // the notice's sentence takes the squeeze in the bar, not the primary button
        generate.setOnAction(e -> st.generate());
        HBox bottom = faceBar;
        bottom.getChildren().setAll(seg, auto, grow(), generate);
        bottom.getStyleClass().add("face-bar");
        bottom.setFillHeight(false);
        bottom.setAlignment(Pos.CENTER_LEFT);
        bottom.setPadding(new Insets(0, 8, 0, 12));
        bottom.setMinHeight(FaceView.BAR);
        bottom.setMaxHeight(FaceView.BAR);
        StackPane faceBox = Tour.target(checker(face, emptyState, reading, bottom), "face");
        StackPane.setAlignment(bottom, Pos.BOTTOM_LEFT);
        faceBox.getStyleClass().add("viewport");
        VBox.setMargin(faceBox, new Insets(12, 12, 6, 12));
        VBox.setVgrow(faceBox, Priority.ALWAYS);

        outStatus.getStyleClass().add("muted");
        outStatus.setAccessibleRole(javafx.scene.AccessibleRole.TEXT);
        saveB.getStyleClass().add("primary");
        saveA.setOnAction(e -> { if (st.settings().mode().equals("svg")) st.exportSvgFiles(); else st.exportStl(); });
        saveB.setOnAction(e -> { if (st.settings().mode().equals("svg")) st.exportSvg(); else st.export3mf(); });
        Button close = new Button("×");
        close.getStyleClass().add("icon-button");
        close.setTooltip(Controls.tip("Close the output"));
        close.setAccessibleText("Close the output");
        close.setOnAction(e -> st.closeOutput());
        HBox outHead = new HBox(12, outName, outStatus, grow(), close);
        sweep.getStyleClass().add("render-sweep");
        sweep.setManaged(false);
        sweep.setVisible(false);
        sweep.setMouseTransparent(true);
        outHead.getStyleClass().add("row-header");
        outHead.setFillHeight(false);
        outHead.setAlignment(Pos.CENTER_LEFT);
        outHead.setPadding(new Insets(0, 8, 0, 12));
        outHead.setMinHeight(40);

        ToggleGroup vg = new ToggleGroup();
        for (ToggleButton t : List.of(vFront, vBack, vIso)) t.setToggleGroup(vg);
        vg.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) { a.setSelected(true); return; }
            String v = b == vFront ? "front" : b == vBack ? "back" : "iso";
            if (!syncing && !v.equals(st.modelView())) st.setModelView(v);
        });
        // The chosen preset clicked again resets the view to it.
        vFront.setOnMouseClicked(e -> preset("front"));
        vBack.setOnMouseClicked(e -> preset("back"));
        vIso.setOnMouseClicked(e -> preset("iso"));
        viewSeg.getStyleClass().addAll("segmented", "small");
        for (Label l : List.of(sizeChip, bodiesChip)) l.getStyleClass().addAll("t-caption", "muted", "overlay");
        outBody.getStyleClass().add("canvas");
        outBody.setMinSize(0, 0);
        javafx.scene.shape.Rectangle outClip = new javafx.scene.shape.Rectangle();
        outClip.widthProperty().bind(outBody.widthProperty());
        outClip.heightProperty().bind(outBody.heightProperty());
        outBody.setClip(outClip);
        VBox.setVgrow(outBody, Priority.ALWAYS);
        // The saves at the foot, with what the last one did beside them: one box, so nothing below moves.
        outFoot.getStyleClass().add("face-bar");
        outFoot.setAlignment(Pos.CENTER_LEFT);
        outFoot.setPadding(new Insets(6, 8, 6, 12));
        outFoot.setMinHeight(FaceView.BAR);
        outFoot.setMaxHeight(FaceView.BAR); // a notice coming or going never moves the model view
        outBody.widthProperty().addListener(o -> fitSvg.run());
        outBody.heightProperty().addListener(o -> fitSvg.run());
        output.getChildren().addAll(swept(outHead, sweep), outBody, outFoot);
        output.getStyleClass().add("output");
        // Row 2 grows with the window: 40% of the column, at least 240 px; the face takes the rest.
        output.setMinHeight(240);
        output.prefHeightProperty().bind(heightProperty().multiply(0.4).map(h -> Math.max(240, h.doubleValue())));
        output.maxHeightProperty().bind(output.prefHeightProperty());
        VBox.setMargin(output, new Insets(6, 12, 12, 12));
        faceSweep.getStyleClass().add("render-sweep");
        faceSweep.setManaged(false);
        faceSweep.setVisible(false);
        faceSweep.setMouseTransparent(true);
        toPreset.currentTimeProperty().addListener(o -> drawAxes());
        toPreset.setOnFinished(e -> drawAxes()); // currentTime fires before a frame's values land, so the last one is drawn here
        getChildren().addAll(swept(head, faceSweep), faceBox, output);
        getStyleClass().add("preview");
        setMinWidth(480);
    }

    /** A header with its sweep riding along the bottom edge, a third of its width, clipped to it. */
    private static javafx.scene.layout.Pane swept(HBox head, javafx.scene.layout.Region bar) {
        javafx.scene.layout.Pane box = new javafx.scene.layout.Pane(head, bar) {
            @Override protected void layoutChildren() {
                head.resizeRelocate(0, 0, getWidth(), getHeight());
                bar.resizeRelocate(0, getHeight() - 2, getWidth() / 3, 2);
            }
            @Override protected double computePrefHeight(double w) { return head.prefHeight(w); }
            @Override protected double computeMinHeight(double w) { return head.minHeight(w); }
        };
        javafx.scene.shape.Rectangle clip = new javafx.scene.shape.Rectangle();
        clip.widthProperty().bind(box.widthProperty());
        clip.heightProperty().bind(box.heightProperty());
        box.setClip(clip);
        return box;
    }

    private static void slide(javafx.scene.layout.Region bar, long now) {
        double w = bar.getParent() == null ? 0 : ((javafx.scene.layout.Region) bar.getParent()).getWidth();
        bar.setTranslateX((now / 1.2e9 % 1) * (w + bar.getWidth()) - bar.getWidth());
    }

    private static boolean reducedMotion() { return javafx.application.Platform.getPreferences().isReducedMotion(); }

    void refresh() {
        ImageResult r = st.result();
        boolean hasA = st.images().a() != null;
        emptyState.setVisible(!hasA);
        reading.setVisible(hasA && r == null && (st.running() || st.suggesting()));
        face.refresh();
        // Back only when the slab has a back face.
        boolean back = r != null && r.view != null && r.view.b != null;
        faceSeg.setVisible(back);
        faceSeg.setManaged(back);
        if (!back && faceBack.isSelected()) faceFront.setSelected(true);
        colorCount.setText((r == null ? 0 : r.palette.size()) + " colors");
        notice.refresh();
        // Row 2 once Generate opened it; the notice sits in its foot then, else in the face's bottom bar: both
        // are fixed-height bars, so a notice coming or going moves nothing (#235).
        boolean open = st.outputOpen() && hasA;
        output.setVisible(open);
        output.setManaged(open);
        HBox.setHgrow(notice, Priority.ALWAYS);
        if (open && notice.getParent() != outFoot) {
            faceBar.getChildren().remove(notice);
            outFoot.getChildren().setAll(notice, grow(), saveA, saveB);
        } else if (!open && notice.getParent() != faceBar) {
            outFoot.getChildren().remove(notice);
            faceBar.getChildren().add(2, notice); // after Auto-render, before the spacer and the primary button
        }
        boolean svg = st.settings().mode().equals("svg");
        syncing = true;
        modeSvg.setSelected(svg);
        mode3d.setSelected(!svg);
        auto.setSelected(st.autoRender());
        rulers.setSelected(st.rulers());
        (switch (st.modelView()) { case "front" -> vFront; case "back" -> vBack; default -> vIso; }).setSelected(true);
        syncing = false;
        generate.setText(svg ? "Generate SVG" : "Render model");
        generate.setDisable(!hasA || (open && !svg && st.model() != null && !st.modelStale()));
        saveA.setText(svg ? "Save one per color" : "Save STL");
        saveB.setText(svg ? "Save SVG" : "Save 3MF");
        saveA.setDisable(!hasA || st.exporting());
        saveB.setDisable(!hasA || st.exporting());
        outName.setText(svg ? "SVG" : "3D model");
        boolean building = st.buildingModel();
        outStatus.setText(st.exporting() ? "Saving…" : building ? "Rendering…"
                : !svg && st.model() != null && st.modelStale() ? "Out of date." : "");
        boolean busy = hasA && ((st.running() && !st.buildingModel()) || st.suggesting());
        if (busy && !recomputing) recomputeSince = System.nanoTime();
        recomputing = busy;
        animate(building && open && !reducedMotion(), busy);
        // Only an open row 2 shows its output (#229): nothing is built for it while it is closed.
        if (open && svg) showSvg(st.svg());
        else if (open) showModel(st.model());
        if (modelBody != null) {
            modelBody.setOpacity(st.modelStale() ? 0.5 : 1);
            view(modelBody, st.model());
        }
    }

    private void showSvg(Svg.SvgArt art) {
        if (art == shownOutput && art != null) return;
        shownOutput = art;
        modelBody = null;
        fitSvg = () -> {};
        if (art == null) { outBody.getChildren().clear(); return; }
        Group g = new Group();
        for (Svg.SvgGroup grp : art.groups()) {
            SVGPath path = new SVGPath();
            path.setContent(grp.d());
            path.setFillRule(FillRule.EVEN_ODD);
            path.setFill(Color.web(grp.fill()));
            g.getChildren().add(path);
        }
        // Fitted to the output's box, whatever the window's size.
        fitSvg = () -> {
            double k = Math.max(0.01, Math.min((outBody.getWidth() - 24) / art.width(), (outBody.getHeight() - 24) / art.height()));
            g.setScaleX(k);
            g.setScaleY(k);
        };
        fitSvg.run();
        outBody.getChildren().setAll(checker(new Group(g)));
    }

    private void showModel(BuiltModel m) {
        if (m == shownOutput && m != null) return;
        shownOutput = m;
        fitSvg = () -> {};
        if (m == null) { modelBody = null; outBody.getChildren().setAll(Shell.label("Render model builds the 3D model.")); return; }
        sizeChip.setText(Js.toFixed(m.bounds().x(), 1) + " × " + Js.toFixed(m.bounds().y(), 1) + " × " + Js.toFixed(m.bounds().z(), 1) + " mm");
        bodiesChip.setText(m.bodies().size() + " bodies");
        // Software rendering draws no 3D (#182): say so, in place of an empty pane; exports don't need the view.
        if (!javafx.application.Platform.isSupported(javafx.application.ConditionalFeature.SCENE3D)) {
            modelBody = null;
            Label lead = new Label("3D preview unavailable.");
            lead.getStyleClass().add("notice-lead");
            lead.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            Label why = new Label("This computer's graphics can't draw the model here. Save 3MF and Save STL still work.");
            why.setWrapText(true);
            HBox notice = new HBox(6, lead, why);
            notice.getStyleClass().addAll("notice", "notice-warning");
            notice.setPadding(new Insets(8, 10, 8, 10));
            notice.setMaxSize(420, javafx.scene.layout.Region.USE_PREF_SIZE);
            notice.setId("no-3d");
            for (Node n : List.of(sizeChip, bodiesChip)) StackPane.setMargin(n, new Insets(10));
            StackPane.setAlignment(sizeChip, Pos.BOTTOM_LEFT);
            StackPane.setAlignment(bodiesChip, Pos.BOTTOM_RIGHT);
            outBody.getChildren().setAll(notice, sizeChip, bodiesChip);
            return;
        }
        Group body = new Group();
        Map<Integer, PaletteEntry> byIndex = new HashMap<>();
        for (PaletteEntry p : m.palette()) byIndex.put(p.index(), p);
        for (LatticeBody b : m.bodies()) {
            TriangleMesh mesh = new TriangleMesh();
            mesh.getTexCoords().addAll(0, 0);
            float[] pts = new float[b.triangleCount() * 9];
            int[] faces = new int[b.triangleCount() * 6];
            int[] t = b.tris();
            for (int i = 0; i < b.triangleCount() * 3; i++) {
                pts[i * 3] = (float) Mesh.latticeX(m.frame(), t[i * 3]);
                pts[i * 3 + 1] = (float) -Mesh.latticeY(m.frame(), t[i * 3 + 1]);
                pts[i * 3 + 2] = (float) -Mesh.latticeZ(m.frame(), t[i * 3 + 2]);
            }
            // Negating Y and Z is a rotation, so the mesh keeps its outward winding, which JavaFX culls by.
            for (int f = 0; f < b.triangleCount(); f++) { faces[f * 6] = f * 3; faces[f * 6 + 2] = f * 3 + 1; faces[f * 6 + 4] = f * 3 + 2; }
            mesh.getPoints().setAll(pts);
            mesh.getFaces().setAll(faces);
            mesh.getFaceSmoothingGroups().setAll(new int[b.triangleCount()]); // flat faces
            MeshView mv = new MeshView(mesh);
            PaletteEntry p = byIndex.get(b.colorIndex());
            mv.setMaterial(new PhongMaterial(p == null ? Color.GRAY : Color.web(p.hex())));
            body.getChildren().add(mv);
        }
        // The camera keeps its orbit, pan and zoom across renders; a new size of model resets the distance.
        double size = Math.max(m.bounds().x(), m.bounds().y());
        if (cam == null) cam = new PerspectiveCamera(true);
        if (Math.abs(size - modelSize) > 1e-6) { modelSize = size; distance = size * FIT; cam.setTranslateX(0); cam.setTranslateY(0); }
        cam.setNearClip(0.1);
        cam.setFarClip(size * 40);
        cam.setTranslateZ(-distance);
        // a glide still running holds the old size's distance in its key values: aim it again
        if (toPreset.getStatus() == javafx.animation.Animation.Status.RUNNING) preset(st.modelView());
        // the turn is not reset here: a render that stops eases it back (animate), so the new model does not jump
        body.getTransforms().setAll(rotX, rotY, spin);
        // One camera keeps the orbit; it belongs to one SubScene at a time, so the last one lets it go.
        if (shownSub != null) shownSub.setCamera(null);
        SubScene sub = new SubScene(new Group(body), 10, 10, true, SceneAntialiasing.DISABLED);
        sub.setCamera(cam);
        shownSub = sub;
        orbit(sub);
        sub.setFill(Color.TRANSPARENT);
        sub.widthProperty().bind(outBody.widthProperty());
        sub.heightProperty().bind(outBody.heightProperty());
        modelBody = body;
        for (Node n : List.of(viewSeg, sizeChip, bodiesChip)) StackPane.setMargin(n, new Insets(10));
        StackPane.setAlignment(viewSeg, Pos.TOP_LEFT);
        StackPane.setAlignment(sizeChip, Pos.BOTTOM_LEFT);
        StackPane.setAlignment(bodiesChip, Pos.BOTTOM_RIGHT);
        viewSeg.setMaxSize(javafx.scene.layout.Region.USE_PREF_SIZE, javafx.scene.layout.Region.USE_PREF_SIZE);
        // A Pane fills its StackPane unless held to its size.
        axes.setMinSize(52, 52);
        axes.setPrefSize(52, 52);
        axes.setMaxSize(52, 52);
        axes.setMouseTransparent(true);
        StackPane.setAlignment(axes, Pos.BOTTOM_LEFT);
        StackPane.setMargin(axes, new Insets(0, 0, 40, 10));
        outBody.getChildren().setAll(sub, viewSeg, axes, sizeChip, bodiesChip);
        drawAxes();
    }

    /** The rendering animation (row 2) and the recompute bar (row 1) on or off; row 2 off returns the model to
     *  the orbit it was left at. */
    void animate(boolean render, boolean recompute) {
        if (render != rendering3d) {
            rendering3d = render;
            sweep.setVisible(render);
            if (render) spinBack.stop();
            else {
                spin.setAngle(Motion.nearest(0, spin.getAngle())); // within half a turn of 0
                Motion.tween(this, spinBack, Tokens.MOTION_MOVE, new javafx.animation.KeyValue(spin.angleProperty(), 0.0));
            }
        }
        if (!recompute) { faceSweep.setVisible(false); faceSweep.setTranslateX(0); }
        boolean on = render || recompute;
        if (on == animating) return;
        animating = on;
        if (on) rendering.start();
        else rendering.stop();
    }

    /**
     * Orbit with the left drag, pan with the right, zoom with the wheel (design/components/Viewport); a
     * double-click goes back to the chosen preset.
     */
    private void orbit(SubScene sub) {
        double[] from = new double[2];
        sub.setOnMousePressed(e -> { stopPreset(); from[0] = e.getSceneX(); from[1] = e.getSceneY(); });
        sub.setOnMouseDragged(e -> {
            double dx = e.getSceneX() - from[0], dy = e.getSceneY() - from[1];
            from[0] = e.getSceneX();
            from[1] = e.getSceneY();
            if (e.isSecondaryButtonDown() || e.isMiddleButtonDown()) {
                // The pan follows the pointer: a model width across the view is about one model width of drag.
                double k = distance / Math.max(1, sub.getHeight()) * 0.8;
                cam.setTranslateX(cam.getTranslateX() - dx * k);
                cam.setTranslateY(cam.getTranslateY() - dy * k);
            } else {
                rotY.setAngle(rotY.getAngle() - dx * 0.4);
                rotX.setAngle(Math.max(-90, Math.min(90, rotX.getAngle() + dy * 0.4)));
                drawAxes();
            }
        });
        sub.setOnScroll(e -> {
            stopPreset();
            distance = Math.max(modelSize * 0.2, Math.min(modelSize * 10, distance * Math.exp(-e.getDeltaY() * 0.002)));
            cam.setTranslateZ(-distance);
        });
        sub.setOnMouseClicked(e -> { if (e.getClickCount() == 2) preset(st.modelView()); });
    }

    /** Stops a glide part-way; the zoom and pan go on from where the camera is, not the glide's end. */
    private void stopPreset() {
        if (toPreset.getStatus() == javafx.animation.Animation.Status.STOPPED) return;
        toPreset.stop();
        distance = -cam.getTranslateZ();
    }

    /** Front, Back or Iso: the model turned to face the camera, centred again; a `motion-move` tween (#235). */
    void preset(String v) {
        double x = v.equals("front") || v.equals("back") ? 0 : -35, y = v.equals("front") ? 0 : v.equals("back") ? 180 : -30;
        y = Motion.nearest(rotY.getAngle(), y); // the short way round, after an orbit of several turns
        if (cam == null) { toPreset.stop(); rotX.setAngle(x); rotY.setAngle(y); return; }
        distance = modelSize * FIT;
        Motion.tween(this, toPreset, Tokens.MOTION_MOVE, new javafx.animation.KeyValue(rotX.angleProperty(), x), new javafx.animation.KeyValue(rotY.angleProperty(), y),
                new javafx.animation.KeyValue(cam.translateXProperty(), 0.0), new javafx.animation.KeyValue(cam.translateYProperty(), 0.0),
                new javafx.animation.KeyValue(cam.translateZProperty(), -distance));
        drawAxes();
    }

    /** The axis gizmo: X red, Y green, Z blue (the 3D convention, not UI status), as the model is turned. */
    private void drawAxes() {
        axes.getChildren().clear();
        double c = 26, len = 20;
        javafx.geometry.Point3D[] dirs = {new javafx.geometry.Point3D(1, 0, 0), new javafx.geometry.Point3D(0, -1, 0), new javafx.geometry.Point3D(0, 0, -1)};
        String[] names = {"X", "Y", "Z"};
        String[] colors = {"#e5484d", "#46a758", "#3e63dd"};
        for (int i = 0; i < 3; i++) {
            // The model's axis as the camera sees it: through the same rotations as the body.
            javafx.geometry.Point3D d = rotX.transform(rotY.transform(dirs[i]));
            javafx.scene.shape.Line l = new javafx.scene.shape.Line(c, c, c + d.getX() * len, c + d.getY() * len);
            l.setStroke(Color.web(colors[i]));
            l.setStrokeWidth(2);
            javafx.scene.text.Text t = new javafx.scene.text.Text(c + d.getX() * (len + 6) - 3, c + d.getY() * (len + 6) + 4, names[i]);
            t.setFill(Color.web(colors[i]));
            t.getStyleClass().add("axis-label");
            axes.getChildren().addAll(l, t);
        }
    }

    /** A new preset chosen (here or by undoing a choice) turns the model to it; an orbit since stays. */
    private void view(Group body, BuiltModel m) {
        if (m == null || st.modelView().equals(shownView)) return;
        shownView = st.modelView();
        preset(shownView);
    }
}
