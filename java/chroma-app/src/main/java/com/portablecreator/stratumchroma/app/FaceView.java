package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.app.Placement.Guides;
import com.portablecreator.stratumchroma.app.Placement.Mode;
import com.portablecreator.stratumchroma.app.Placement.Pt;
import com.portablecreator.stratumchroma.core.Js;
import com.portablecreator.stratumchroma.core.Pipeline.ImageResult;
import com.portablecreator.stratumchroma.core.Types;
import com.portablecreator.stratumchroma.core.Types.Transform;
import com.portablecreator.stratumchroma.services.AppState;
import javafx.animation.PauseTransition;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Model preview row 1 (design/components/ModelPreview, #153): the whole face as it will print, the
 * selected layer's placement box (#59) and the mm rulers with their guides (#65, #81). A drag runs no
 * pipeline: the box and the image follow the pointer over the dimmed face, and the transform is stored
 * once on release; the drawing stays until the run with it lands.
 */
final class FaceView extends Region {
    /** The ruler's thickness, and where the top one starts, under the face's label. */
    static final double S = 16, TOP = 28, BAR = 44, CHIPS = 40;
    private static final double[] STEPS = {1, 5, 10, 50, 100, 500, 1000};

    private final AppState st;
    /** A layer's picture as loaded, by key, for the drawing that follows a drag. */
    private final Function<String, Image> source;
    private final ImageView pic = new ImageView(), liveImg = new ImageView();
    private final Label title = new Label("RESULT · FRONT FACE"), chip = new Label();
    private final Pane overlay = new Pane();
    private final Polygon box = new Polygon();
    private final Line stem = new Line(), gx = new Line(), gy = new Line(), dragGuide = new Line();
    private final Circle rot = new Circle(5);
    private final Rectangle[] handles = new Rectangle[4];
    private final Text snapLabel = new Text();
    private final Pane rulerTop = new Pane(), rulerLeft = new Pane(), guides = new Pane();
    private final Region corner = new Region();
    private final Label guideValue = new Label();

    private boolean backFace;
    // The face as an image, kept for a focus going back to none, and the faded one, written over in place (#227).
    private byte[] plainFor;
    private Image plainImage;
    private WritableImage fadedImage;
    /** Zoom (1 is the fit) and pan (screen px from the fitted place), and the area the picture fits in. */
    private double zoom = 1, panX, panY, fitK = 1, areaX, areaY, areaW = 1, areaH = 1;
    private static final double EDGE = 48;
    private final Rectangle clip = new Rectangle();
    private final javafx.scene.layout.HBox zoomChip = new javafx.scene.layout.HBox(6);
    private final javafx.scene.control.Slider zoomSlider = new javafx.scene.control.Slider(0, 1, 0);
    private final Label zoomValue = new Label();
    private boolean syncingZoom, space;
    private Point2D panFrom;
    private double reported = -1;
    private final PauseTransition sizeRest = new PauseTransition(Duration.millis(300));
    private Object shownBytes;
    private Types.RGB shownFocus;
    /** The picture's box in this region, and screen px per grid cell / per mm. */
    private double px, py, pw, ph, k, kmm;
    private Placement p;
    private Transform live, held;
    private Object heldResult;
    private final PauseTransition holdLimit = new PauseTransition(Duration.seconds(5));
    private Mode mode;
    private Pt from;
    private Transform t0;
    private Guides snapGuides;
    /** A guide being dragged out of or along a ruler: its axis, index (-1 new), starting value and press. */
    private char gAxis;
    private int gIndex;
    private double gFrom, gPress;
    private boolean gMoved;

    FaceView(AppState st, Function<String, Image> source) {
        this.st = st;
        this.source = source;
        getStyleClass().add("face");
        pic.setPreserveRatio(false);
        pic.setSmooth(false);
        pic.getStyleClass().add("pickable");
        pic.setOnMouseClicked(this::pick);
        SwatchList.altTarget(st, pic, this::hexAt);
        liveImg.setPreserveRatio(false);
        liveImg.setMouseTransparent(true);
        title.getStyleClass().addAll("t-column-header", "muted", "face-title");
        chip.getStyleClass().addAll("t-caption", "overlay");
        box.getStyleClass().add("gizmo-box");
        stem.getStyleClass().add("gizmo-stem");
        rot.getStyleClass().add("gizmo-handle");
        rot.setCursor(Cursor.OPEN_HAND);
        for (Line l : List.of(gx, gy)) { l.getStyleClass().add("gizmo-guide"); l.setMouseTransparent(true); }
        snapLabel.getStyleClass().add("gizmo-label");
        snapLabel.setMouseTransparent(true);
        overlay.getChildren().addAll(liveImg, gx, gy, box, stem, rot);
        for (int i = 0; i < 4; i++) {
            handles[i] = new Rectangle(8, 8);
            handles[i].getStyleClass().add("gizmo-handle");
            handles[i].setCursor(i % 2 == 0 ? Cursor.NW_RESIZE : Cursor.NE_RESIZE);
            handles[i].setOnMousePressed(start(Mode.SCALE));
            overlay.getChildren().add(handles[i]);
        }
        overlay.getChildren().add(snapLabel);
        overlay.setPickOnBounds(false);
        box.setCursor(Cursor.MOVE);
        box.setOnMousePressed(start(Mode.MOVE));
        rot.setOnMousePressed(start(Mode.ROTATE));
        for (var n : List.of(box, rot, handles[0], handles[1], handles[2], handles[3])) {
            n.setOnMouseDragged(this::drag);
            n.setOnMouseReleased(e -> end());
        }
        box.setFocusTraversable(true);
        box.setOnKeyPressed(e -> {
            int dx = e.getCode() == KeyCode.LEFT ? -1 : e.getCode() == KeyCode.RIGHT ? 1 : 0;
            int dy = e.getCode() == KeyCode.UP ? -1 : e.getCode() == KeyCode.DOWN ? 1 : 0;
            if (p == null || dx == 0 && dy == 0) return;
            // 0.5 mm per press, 5 with Shift.
            double step = (e.isShiftDown() ? 5 : 0.5) / (p.W() / p.gw());
            st.setTransform(p.side(), p.dragTo(Mode.MOVE, new Pt(0, 0), new Pt(dx * step, dy * step), p.transform()));
            e.consume();
        });

        for (Pane r : List.of(rulerTop, rulerLeft)) r.getStyleClass().add("ruler");
        corner.getStyleClass().add("ruler");
        rulerTop.setCursor(Cursor.H_RESIZE);
        rulerLeft.setCursor(Cursor.V_RESIZE);
        rulerTop.setOnMousePressed(e -> guideStart('x', e));
        rulerLeft.setOnMousePressed(e -> guideStart('y', e));
        for (Pane r : List.of(rulerTop, rulerLeft)) {
            r.setOnMouseDragged(this::guideDrag);
            r.setOnMouseReleased(this::guideEnd);
        }
        guides.setMouseTransparent(true);
        dragGuide.getStyleClass().add("ruler-guide");
        dragGuide.setVisible(false);
        guideValue.getStyleClass().add("ruler-value");
        guideValue.setVisible(false);
        guideValue.setMouseTransparent(true);
        holdLimit.setOnFinished(e -> { held = null; refresh(); });

        // The rulers lie under the box, so its handles win where they meet.
        getChildren().addAll(pic, guides, rulerTop, rulerLeft, corner, overlay, title, chip, zoomChip, dragGuide, guideValue);
        wireZoom();
    }

    void setBackFace(boolean back) {
        backFace = back;
        refresh();
    }

    // ---- state ----

    void refresh() {
        ImageResult r = st.result();
        // Hold the drawing until the run with the new transform has replaced the result.
        if (held != null && r != heldResult && !st.running()) { held = null; holdLimit.stop(); }
        byte[] bytes = r == null || r.view == null ? null : backFace ? r.view.b : r.view.a;
        // A hovered palette row fades every other color (#42); never while picking, so a pick sees the real colors.
        Types.RGB focus = st.picking() == null ? st.focusColor() : null;
        if (bytes != shownBytes || !java.util.Objects.equals(focus, shownFocus)) {
            shownBytes = bytes;
            shownFocus = focus;
            if (bytes != plainFor) {
                plainFor = bytes;
                plainImage = bytes == null ? null : Pix.image(bytes, r.view.width, r.view.height);
            }
            pic.setImage(focus == null || plainImage == null ? plainImage : faded(bytes, focus, r.view.width, r.view.height));
        }
        // Armed, the face is a color to pick: the box steps aside and the pointer is a crosshair.
        overlay.setMouseTransparent(st.picking() != null || st.altHeld());
        pic.setCursor(st.picking() != null ? Cursor.CROSSHAIR : null);
        title.setText(backFace ? "RESULT · BACK FACE" : "RESULT · FRONT FACE");
        Placement q = Placement.of(st.selectedSide(), r, st.settings(), st.rulers());
        // Only the face it lies on shows its box.
        p = q != null && q.back() == backFace ? q : null;
        requestLayout();
        draw();
    }

    @Override protected void layoutChildren() {
        ImageResult r = st.result();
        boolean rulers = st.rulers() && r != null;
        double w = getWidth(), h = getHeight();
        areaX = (rulers ? S : 0) + 16;
        areaY = TOP + (rulers ? S : 0) + 8;
        areaW = Math.max(1, w - areaX - 16);
        areaH = Math.max(1, h - areaY - BAR - CHIPS);
        if (r != null && r.faceA != null) {
            int gw = r.faceA.width(), gh = r.faceA.height();
            fitK = Math.min(areaW / gw, areaH / gh);
            zoom = Math.min(Math.max(1, zoom), maxZoom());
            k = fitK * zoom;
            pw = gw * k;
            ph = gh * k;
            kmm = r.bounds == null ? 1 : pw / r.bounds.x();
        } else { pw = ph = 0; k = kmm = fitK = 1; zoom = 1; panX = panY = 0; }
        // The picture never leaves the face entirely: its edge stays EDGE px inside.
        double cx = areaX + (areaW - pw) / 2, cy = areaY + (areaH - ph) / 2;
        panX = Math.min(Math.max(panX, EDGE - pw - cx), w - EDGE - cx);
        panY = Math.min(Math.max(panY, EDGE - ph - cy), h - EDGE - cy);
        px = cx + panX;
        py = cy + panY;
        clip.setWidth(w);
        clip.setHeight(h);
        zoomChip.autosize();
        zoomChip.relocate(w - 12 - zoomChip.getWidth(), h - BAR - 10 - zoomChip.getHeight());
        zoomChip.setVisible(r != null);
        syncZoomChip();
        reportSize();
        pic.relocate(px, py);
        pic.setFitWidth(pw);
        pic.setFitHeight(ph);
        overlay.resizeRelocate(0, 0, w, h);
        guides.resizeRelocate(0, 0, w, h);
        title.autosize();
        title.relocate(12, 6);
        chip.autosize();
        chip.relocate(12, h - BAR - 10 - chip.getHeight());
        for (var n : List.of(rulerTop, rulerLeft, corner)) { n.setVisible(rulers); n.setManaged(false); }
        rulerTop.resizeRelocate(S, TOP, Math.max(0, w - S), S);
        rulerLeft.resizeRelocate(0, TOP + S, S, Math.max(0, h - TOP - S - BAR));
        corner.resizeRelocate(0, TOP, S, S);
        guideValue.autosize();
        draw();
    }

    /**
     * Tells the state how fine the face is shown (#118, #180): the picture's long side in device px, zoom
     * included (before an image, the most a fitted one could be). Once it has rested 300 ms, as a slider's
     * drag settles, so a zoom drag asks for one finer drawing, not one per step.
     */
    private void reportSize() {
        double scale = getScene() == null || getScene().getWindow() == null ? 1 : getScene().getWindow().getOutputScaleX();
        double need = (pw > 0 ? Math.max(pw, ph) : Math.max(areaW, areaH)) * scale;
        if (Math.abs(need - reported) < 1) return;
        reported = need;
        sizeRest.setOnFinished(e -> st.showViewAt(reported));
        sizeRest.playFromStart();
    }

    // ---- zoom and pan (#135, design/components/Viewport) ----

    /** Image A's own pixels across the face: what 100% means (the view's width follows the shown size, #180). */
    private double artWidth() {
        return st.images().a() == null ? 0 : st.images().a().width();
    }

    /** 8x the artwork's own pixels at most. */
    private double maxZoom() {
        ImageResult r = st.result();
        if (r == null || r.faceA == null || fitK <= 0 || artWidth() == 0) return 1;
        return Math.max(1, 8.0 * artWidth() / (fitK * r.faceA.width()));
    }

    /** Screen px per artwork px, as the chip shows it. */
    private double realZoom() {
        return artWidth() == 0 ? 1 : pw / artWidth();
    }

    /** Zooms to `z` (1 is the fit), keeping the picture point under (sx, sy) where it is. */
    void zoomAbout(double z, double sx, double sy) {
        if (pw <= 0) return;
        z = Math.min(Math.max(1, z), maxZoom());
        double gx = (sx - px) / k, gy = (sy - py) / k, k2 = fitK * z;
        double pw2 = pw / k * k2, ph2 = ph / k * k2;
        panX = sx - gx * k2 - (areaX + (areaW - pw2) / 2);
        panY = sy - gy * k2 - (areaY + (areaH - ph2) / 2);
        zoom = z;
        requestLayout();
    }

    void zoomBy(double factor) { zoomAbout(zoom * factor, areaX + areaW / 2, areaY + areaH / 2); }

    void fit() {
        zoom = 1;
        panX = panY = 0;
        requestLayout();
    }

    private void syncZoomChip() {
        double max = maxZoom();
        syncingZoom = true;
        zoomSlider.setValue(max <= 1 ? 0 : Math.log(zoom) / Math.log(max));
        syncingZoom = false;
        zoomSlider.setDisable(max <= 1);
        String pct = Math.round(realZoom() * 100) + "%";
        zoomValue.setText(pct);
        zoomSlider.setAccessibleText("Zoom, " + pct);
    }

    private void wireZoom() {
        clip.setManaged(false);
        setClip(clip);
        javafx.scene.control.Button fitButton = new javafx.scene.control.Button("Fit");
        fitButton.getStyleClass().add("ghost");
        fitButton.setOnAction(e -> fit());
        zoomSlider.setPrefWidth(96);
        zoomSlider.setMaxWidth(96);
        zoomSlider.valueProperty().addListener((o, a, v) -> {
            if (syncingZoom) return;
            zoomAbout(Math.exp(v.doubleValue() * Math.log(maxZoom())), areaX + areaW / 2, areaY + areaH / 2);
        });
        zoomValue.getStyleClass().add("t-value");
        zoomValue.setMinWidth(44);
        zoomChip.getChildren().addAll(fitButton, zoomSlider, zoomValue);
        zoomChip.getStyleClass().addAll("overlay", "zoom-chip");
        zoomChip.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        zoomChip.setManaged(false);
        // Ctrl + wheel zooms about the pointer; the wheel alone pans (Shift sideways).
        setOnScroll(e -> {
            if (pw <= 0) return;
            if (e.isShortcutDown()) zoomAbout(zoom * Math.exp(e.getDeltaY() * 0.0025), e.getX(), e.getY());
            else {
                double dx = e.isShiftDown() ? e.getDeltaY() : e.getDeltaX(), dy = e.isShiftDown() ? 0 : e.getDeltaY();
                panX += dx;
                panY += dy;
                requestLayout();
            }
            e.consume();
        });
        setOnZoom(e -> { zoomAbout(zoom * e.getZoomFactor(), e.getX(), e.getY()); e.consume(); });
        // A middle drag, or Space + drag, pans.
        addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (e.getButton() == javafx.scene.input.MouseButton.MIDDLE || space && e.getButton() == javafx.scene.input.MouseButton.PRIMARY) {
                panFrom = new Point2D(e.getX() - panX, e.getY() - panY);
                e.consume();
            }
        });
        addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
            if (panFrom == null) return;
            panX = e.getX() - panFrom.getX();
            panY = e.getY() - panFrom.getY();
            requestLayout();
            e.consume();
        });
        addEventFilter(MouseEvent.MOUSE_RELEASED, e -> { if (panFrom != null) { panFrom = null; e.consume(); } });
        // A double-click on the margin round the picture fits it again.
        setOnMouseClicked(e -> { if (e.getClickCount() == 2 && e.getTarget() == this) fit(); });
        sceneProperty().addListener((o, a, scene) -> {
            if (scene == null) return;
            scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
                if (scene.getFocusOwner() instanceof javafx.scene.control.TextInputControl) return;
                if (e.getCode() == KeyCode.SPACE) space = true;
                if (!e.isShortcutDown()) return;
                switch (e.getCode()) {
                    case EQUALS, PLUS, ADD -> { zoomBy(1.25); e.consume(); }
                    case MINUS, SUBTRACT -> { zoomBy(0.8); e.consume(); }
                    case DIGIT0, NUMPAD0 -> { fit(); e.consume(); }
                    default -> { }
                }
            });
            scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_RELEASED, e -> { if (e.getCode() == KeyCode.SPACE) space = false; });
        });
    }

    /** The face with every pixel but `keep`'s at 15% (#42), into the last faded image when it is that size. */
    private Image faded(byte[] rgba, Types.RGB keep, int w, int h) {
        if (fadedImage == null || fadedImage.getWidth() != w || fadedImage.getHeight() != h) fadedImage = new WritableImage(w, h);
        int rgb = keep.r() << 16 | keep.g() << 8 | keep.b();
        int[] line = new int[w];
        var writer = fadedImage.getPixelWriter();
        for (int y = 0; y < h; y++) {
            for (int x = 0, i = y * w * 4; x < w; x++, i += 4) {
                int c = (rgba[i] & 255) << 16 | (rgba[i + 1] & 255) << 8 | (rgba[i + 2] & 255), a = rgba[i + 3] & 255;
                line[x] = (c == rgb ? a : (int) Math.round(a * 0.15)) << 24 | c;
            }
            writer.setPixels(0, y, w, 1, javafx.scene.image.PixelFormat.getIntArgbInstance(), line, 0, w);
        }
        return fadedImage;
    }

    /** Armed (#56): the row color under the pointer, exactly, as the face draws the rows' own colors. */
    private void pick(MouseEvent e) {
        if (st.picking() == null || shownBytes == null) return;
        String hex = hexAt(e.getX(), e.getY());
        // A clear cell leaves it armed.
        if (hex != null) st.pickColor(hex);
        e.consume();
    }

    private String hexAt(double x, double y) {
        ImageResult r = st.result();
        if (r == null || r.view == null || shownBytes == null) return null;
        Integer cell = com.portablecreator.stratumchroma.core.Pick.cellAt(x, y, pic.getFitWidth(), pic.getFitHeight(), r.view.width, r.view.height);
        return cell == null ? null : com.portablecreator.stratumchroma.core.Pick.pickResult((byte[]) shownBytes, cell, r.palette);
    }

    // ---- the box ----

    private Placement shownP() {
        Transform t = live != null ? live : held;
        return p == null ? null : t == null ? p : p.with(t);
    }

    private Point2D screen(Pt g) { return new Point2D(px + g.x() * k, py + g.y() * k); }

    private void draw() {
        Placement q = shownP();
        boolean on = q != null && pw > 0;
        for (var n : List.of(box, stem, rot, handles[0], handles[1], handles[2], handles[3])) n.setVisible(on);
        boolean drawing = on && (live != null || held != null);
        liveImg.setVisible(drawing);
        pic.setOpacity(drawing ? 0.35 : 1);
        box.getStyleClass().remove("gizmo-a");
        stem.getStyleClass().remove("gizmo-a");
        if (on) {
            if (q.side().equals("a")) { box.getStyleClass().add("gizmo-a"); stem.getStyleClass().add("gizmo-a"); }
            Placement.Display b = q.display();
            List<Pt> cs = b.corners();
            box.getPoints().clear();
            for (int i = 0; i < 4; i++) {
                Point2D s = screen(cs.get(i));
                box.getPoints().addAll(s.getX(), s.getY());
                handles[i].setX(s.getX() - 4);
                handles[i].setY(s.getY() - 4);
            }
            Point2D mid = screen(b.pt(0, -b.h / 2)), centre = screen(b.pt(0, 0));
            double len = Math.max(1e-9, mid.distance(centre));
            Point2D tip = mid.add(mid.subtract(centre).multiply(17 / len));
            stem.setStartX(mid.getX()); stem.setStartY(mid.getY());
            stem.setEndX(tip.getX()); stem.setEndY(tip.getY());
            rot.setCenterX(tip.getX());
            rot.setCenterY(tip.getY());
            if (drawing) {
                liveImg.setImage(source.apply(q.side()));
                liveImg.setFitWidth(b.w * k);
                liveImg.setFitHeight(b.h * k);
                liveImg.relocate(centre.getX() - b.w * k / 2, centre.getY() - b.h * k / 2);
                liveImg.setRotate(Math.toDegrees(Math.atan2(b.sin, b.cos)));
                liveImg.setScaleX(b.hflip ? -1 : 1);
                liveImg.setScaleY(b.vflip ? -1 : 1);
            }
            Transform t = q.transform();
            chip.setText(q.letter() + "   X " + fixed1(t.xMm()) + "   Y " + fixed1(t.yMm()) + " mm · " + Js.str(Math.round(t.scale() * 1000) / 10.0) + "%"
                    + (t.rotationDeg() == 0 ? "" : " · " + Js.str(t.rotationDeg()) + "°"));
        }
        chip.setVisible(on);
        // Snap guides across the whole picture, in mm from the face's centre.
        boolean showX = on && snapGuides != null && snapGuides.x() != null, showY = on && snapGuides != null && snapGuides.y() != null;
        gx.setVisible(showX);
        gy.setVisible(showY);
        if (showX) { double x = px + (snapGuides.x() + p.W() / 2) * kmm; gx.setStartX(x); gx.setEndX(x); gx.setStartY(py); gx.setEndY(py + ph); }
        if (showY) { double y = py + (snapGuides.y() + p.H() / 2) * kmm; gy.setStartY(y); gy.setEndY(y); gy.setStartX(px); gy.setEndX(px + pw); }
        snapLabel.setVisible(on && snapGuides != null && !snapGuides.label().isEmpty());
        if (snapLabel.isVisible()) {
            snapLabel.setText(snapGuides.label());
            Point2D c = screen(q.display().pt(0, 0));
            snapLabel.setX(c.getX() - snapLabel.getLayoutBounds().getWidth() / 2);
            snapLabel.setY(Math.min(py + ph - 6, c.getY() + q.display().h * k / 2 + 20));
        }
        drawRulers();
    }

    private javafx.event.EventHandler<MouseEvent> start(Mode m) {
        return e -> {
            if (p == null || e.getButton() != javafx.scene.input.MouseButton.PRIMARY) return;
            mode = m;
            from = grid(e);
            t0 = p.transform();
            box.requestFocus();
            e.consume();
        };
    }

    private Pt grid(MouseEvent e) {
        Point2D l = sceneToLocal(e.getSceneX(), e.getSceneY());
        return new Pt((l.getX() - px) / k, (l.getY() - py) / k);
    }

    private void drag(MouseEvent e) {
        if (mode == null || p == null) return;
        Transform t = p.dragTo(mode, from, grid(e), t0);
        // Alt places freely; the reach is SNAP_PX on screen, in mm.
        Placement.Snapped s = e.isAltDown() ? new Placement.Snapped(t, null) : p.snap(mode, t, Placement.SNAP_PX / kmm);
        snapGuides = s.guides();
        live = s.t();
        draw();
    }

    private void end() {
        if (mode == null) return;
        mode = null;
        snapGuides = null;
        // One run for the whole drag; a plain click stores nothing.
        if (live != null && p != null && !live.equals(p.transform())) {
            held = live;
            heldResult = st.result();
            holdLimit.playFromStart();
            live = null;
            st.setTransform(p.side(), held);
        } else live = null;
        draw();
    }

    // ---- rulers and guides ----

    /** Tick spacing in mm: the finest step at least 5 px apart, labels at least 40 px apart. */
    static double[] rulerSteps(double pxPerMm) {
        double tick = 1000, label = 1000;
        for (double s : STEPS) if (s * pxPerMm >= 5) { tick = s; break; }
        for (double s : STEPS) if (s >= tick && s * pxPerMm >= 40) { label = s; break; }
        return new double[]{tick, label};
    }

    private void drawRulers() {
        ImageResult r = st.result();
        guides.getChildren().clear();
        if (!st.rulers() || r == null || r.bounds == null || pw <= 0) return;
        double W = r.bounds.x(), H = r.bounds.y();
        double[] steps = rulerSteps(kmm);
        ruler(rulerTop, 'x', W, steps);
        ruler(rulerLeft, 'y', H, steps);
        Types.Guides g = st.settings().guides();
        double w = getWidth(), h = getHeight();
        for (double at : g.xs()) {
            double x = mmToPx('x', at);
            if (x < S || x > w) continue;
            Line l = new Line(x, TOP + S, x, h - BAR);
            l.getStyleClass().add("ruler-guide");
            guides.getChildren().add(l);
        }
        for (double at : g.ys()) {
            double y = mmToPx('y', at);
            if (y < TOP + S || y > h - BAR) continue;
            Line l = new Line(S, y, w, y);
            l.getStyleClass().add("ruler-guide");
            guides.getChildren().add(l);
        }
    }

    private void ruler(Pane pane, char axis, double size, double[] steps) {
        pane.getChildren().clear();
        Path ticks = new Path();
        ticks.getStyleClass().add("ruler-ticks");
        double len = axis == 'x' ? pane.getWidth() : pane.getHeight();
        double origin = axis == 'x' ? S : TOP + S;
        double lo = pxToMm(axis, origin), hi = pxToMm(axis, origin + len);
        for (double mm = Math.ceil(lo / steps[0]) * steps[0]; mm <= hi; mm += steps[0]) {
            double at = mmToPx(axis, mm) - origin;
            boolean major = Math.abs(Math.IEEEremainder(mm, steps[1])) < 1e-6;
            double tl = major ? S : Math.abs(Math.IEEEremainder(mm, steps[0] * 5)) < 1e-6 ? 7 : 4;
            if (axis == 'x') { ticks.getElements().addAll(new MoveTo(at + 0.5, S), new LineTo(at + 0.5, S - tl)); }
            else { ticks.getElements().addAll(new MoveTo(S, at + 0.5), new LineTo(S - tl, at + 0.5)); }
            if (major) {
                Text t = new Text(Js.str(Math.round(mm)));
                t.getStyleClass().add("ruler-text");
                if (axis == 'x') { t.setX(at + 2); t.setY(9); }
                else { t.setRotate(-90); t.setX(-2); t.setY(at - 4); }
                pane.getChildren().add(t);
            }
        }
        pane.getChildren().add(0, ticks);
        // Each guide's mark: grab it here to move it, since the box takes clicks over the picture.
        Types.Guides g = st.settings().guides();
        for (double at : axis == 'x' ? g.xs() : g.ys()) {
            double c = mmToPx(axis, at) - origin;
            if (c < 0 || c > len) continue;
            Polygon mark = axis == 'x' ? new Polygon(c - 4, 0, c + 4, 0, c, 6) : new Polygon(0, c - 4, 0, c + 4, 6, c);
            mark.getStyleClass().add("ruler-mark");
            mark.setMouseTransparent(true);
            pane.getChildren().add(mark);
        }
    }

    private double mmToPx(char axis, double mm) {
        ImageResult r = st.result();
        return axis == 'x' ? px + (mm + r.bounds.x() / 2) * kmm : py + (mm + r.bounds.y() / 2) * kmm;
    }

    private double pxToMm(char axis, double c) {
        ImageResult r = st.result();
        return axis == 'x' ? (c - px) / kmm - r.bounds.x() / 2 : (c - py) / kmm - r.bounds.y() / 2;
    }

    private List<Double> list(char axis) { return axis == 'x' ? st.settings().guides().xs() : st.settings().guides().ys(); }

    private void guideStart(char axis, MouseEvent e) {
        if (e.getButton() != javafx.scene.input.MouseButton.PRIMARY || st.result() == null) return;
        Point2D l = sceneToLocal(e.getSceneX(), e.getSceneY());
        double c = axis == 'x' ? l.getX() : l.getY();
        gAxis = axis;
        gIndex = -1;
        List<Double> g = list(axis);
        for (int i = 0; i < g.size(); i++) if (Math.abs(mmToPx(axis, g.get(i)) - c) <= 4) { gIndex = i; break; }
        gFrom = gIndex >= 0 ? g.get(gIndex) : Double.NaN;
        gPress = c;
        gMoved = false;
        e.consume();
    }

    /** Where the guide is: a new one at the pointer, a moved one offset by the drag; whole mm, 0.1 with Shift. */
    private double guideAt(MouseEvent e) {
        Point2D l = sceneToLocal(e.getSceneX(), e.getSceneY());
        double c = gAxis == 'x' ? l.getX() : l.getY();
        double raw = gIndex >= 0 ? gFrom + (c - gPress) / kmm : pxToMm(gAxis, c);
        return e.isShiftDown() ? Math.round(raw * 10) / 10.0 : Math.round(raw);
    }

    /** Over the pane below and right of the rulers. */
    private boolean inside(MouseEvent e) {
        Point2D l = sceneToLocal(e.getSceneX(), e.getSceneY());
        return l.getX() >= S && l.getX() <= getWidth() && l.getY() >= TOP + S && l.getY() <= getHeight() - BAR;
    }

    private void guideDrag(MouseEvent e) {
        if (gAxis == 0) return;
        Point2D l = sceneToLocal(e.getSceneX(), e.getSceneY());
        if (Math.abs((gAxis == 'x' ? l.getX() : l.getY()) - gPress) >= 3 || !inside(e)) gMoved = true;
        double mm = guideAt(e), at = mmToPx(gAxis, mm);
        boolean in = inside(e);
        dragGuide.setVisible(in);
        guideValue.setVisible(in);
        if (gAxis == 'x') { dragGuide.setStartX(at); dragGuide.setEndX(at); dragGuide.setStartY(TOP + S); dragGuide.setEndY(getHeight() - BAR); }
        else { dragGuide.setStartY(at); dragGuide.setEndY(at); dragGuide.setStartX(S); dragGuide.setEndX(getWidth()); }
        guideValue.setText(Js.str(mm) + " mm");
        guideValue.autosize();
        guideValue.relocate(gAxis == 'x' ? at + 4 : S + 4, gAxis == 'x' ? TOP + S + 4 : at + 4);
    }

    private void guideEnd(MouseEvent e) {
        if (gAxis == 0) return;
        char axis = gAxis;
        gAxis = 0;
        dragGuide.setVisible(false);
        guideValue.setVisible(false);
        // A click is no move.
        if (!gMoved) return;
        double mm = guideAt(e);
        List<Double> next = new ArrayList<>(list(axis));
        // Let go over the pane to place it; on a ruler or off the pane removes it.
        if (gIndex < 0) { if (inside(e)) next.add(mm); else return; }
        else if (inside(e)) next.set(gIndex, mm);
        else next.remove(gIndex);
        Types.Guides g = st.settings().guides();
        st.setGuides(axis == 'x' ? new Types.Guides(List.copyOf(next), g.ys()) : new Types.Guides(g.xs(), List.copyOf(next)));
        // shortcut: no double-click to type a guide's value and no arrow keys on a focused guide (Electron has both); add with 3d.
    }

    private static String fixed1(double v) { return Js.toFixed(v, 1); }
}
