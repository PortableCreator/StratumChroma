package com.portablecreator.stratumchroma.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.portablecreator.stratumchroma.core.Compose.Grid;
import com.portablecreator.stratumchroma.core.Compose.PixelBox;
import com.portablecreator.stratumchroma.core.Compose.Placed;
import com.portablecreator.stratumchroma.core.Compose.Size;
import com.portablecreator.stratumchroma.core.Mesh.Backing;
import com.portablecreator.stratumchroma.core.Mesh.LatticeBody;
import com.portablecreator.stratumchroma.core.Mesh.LatticeFrame;
import com.portablecreator.stratumchroma.core.Mesh.MeshOutput;
import com.portablecreator.stratumchroma.core.Quantize.QuantizeInput;
import com.portablecreator.stratumchroma.core.Quantize.QuantizeOutput;
import com.portablecreator.stratumchroma.core.Regions.Flattened;
import com.portablecreator.stratumchroma.core.Types.AddedImage;
import com.portablecreator.stratumchroma.core.Types.BoundsMm;
import com.portablecreator.stratumchroma.core.Types.Cleanup;
import com.portablecreator.stratumchroma.core.Types.DepthSettings;
import com.portablecreator.stratumchroma.core.Types.LayerPlan;
import com.portablecreator.stratumchroma.core.Types.PaletteEntry;
import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import com.portablecreator.stratumchroma.core.Types.Settings;
import com.portablecreator.stratumchroma.core.Types.Transform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import static com.portablecreator.stratumchroma.core.Color.labDist2;
import static com.portablecreator.stratumchroma.core.Color.parseHex;
import static com.portablecreator.stratumchroma.core.Color.rgbToLab;
import static com.portablecreator.stratumchroma.core.Color.toHex;
import static com.portablecreator.stratumchroma.core.Compose.alphaBox;
import static com.portablecreator.stratumchroma.core.Compose.bleedEdgesCached;
import static com.portablecreator.stratumchroma.core.Compose.cropRaw;
import static com.portablecreator.stratumchroma.core.Compose.fitGrid;
import static com.portablecreator.stratumchroma.core.Compose.fittedSize;
import static com.portablecreator.stratumchroma.core.Compose.mergeOver;
import static com.portablecreator.stratumchroma.core.Compose.mirrorRgba;
import static com.portablecreator.stratumchroma.core.Compose.placeImage;
import static com.portablecreator.stratumchroma.core.Compose.resample;
import static com.portablecreator.stratumchroma.core.Types.NO_MATERIAL;
import static com.portablecreator.stratumchroma.core.Types.addedOf;
import static com.portablecreator.stratumchroma.core.Types.askedPlacements;
import static com.portablecreator.stratumchroma.core.Types.cleanupOf;

/**
 * Port of src/core/pipeline.ts: the image stage (everything up to the palette, the index maps and the
 * image view) and the model stage. Object identity is kept where the source compares by it (`===` on
 * inputs, images and pixel buffers), so the stages share and skip work exactly as there.
 */
public final class Pipeline {
    private Pipeline() {}

    /**
     * Intersection-over-union at which an added image on the back face counts as the base's reverse
     * rather than decoration: a little under 1, so anti-aliased edges do not tip a reverse into Free.
     */
    public static final double REVERSE_IOU = 0.95;

    /** B has a base color only if it is mostly opaque over its own image; a logo on transparency has none. */
    static final double B_BASE_MIN_OPAQUE = 0.75;

    public record QuantizedFace(int width, int height, byte[] index, byte[] preview) {}

    /** The image view's faces, at the artwork's own resolution (up to VIEW_MAX). Mutable: a run adds unplaced layers. */
    public static final class ViewFaces {
        public int width;
        public int height;
        /** reduced-color result per face */
        public byte[] a;
        public byte[] b;
        /** placed pixels before reduction, for the Original pane; sourceB is set for Merge too */
        public byte[] sourceA;
        public byte[] sourceB;
        /** every added image as placed, before reduction, by id (#74) */
        public Map<String, byte[]> layers;
        /** the same with each layer's own transparent colors cleared */
        public Map<String, byte[]> keyed;
        /** 1 on the Shape's edge pixels; null without a Shape */
        public byte[] outline;

        public ViewFaces() {}

        ViewFaces(int width, int height, byte[] a, byte[] b, byte[] sourceA, byte[] sourceB, Map<String, byte[]> layers, Map<String, byte[]> keyed, byte[] outline) {
            this.width = width;
            this.height = height;
            this.a = a;
            this.b = b;
            this.sourceA = sourceA;
            this.sourceB = sourceB;
            this.layers = layers;
            this.keyed = keyed;
            this.outline = outline;
        }
    }

    /** An added image as a run applied it (#74). fit is null while not placed. */
    public record LayerInfo(String placement, String mirror, boolean reverse, Size fit, List<Integer> colors) {}

    public record Cleared(String center, double coverage, int rank) {}

    /** The image stage (#26). Mutable, as there: an outer run fills in unplaced layers and cleared colors. */
    public static class ImageResult {
        public List<PaletteEntry> palette;
        public QuantizedFace faceA;
        public QuantizedFace faceB;
        public LayerPlan plan;
        public BoundsMm bounds;
        public int clusterCount;
        public List<RGB> clusters;
        public List<RGB> printed;
        public List<Cleared> cleared;
        public boolean depthBlocked;
        public Backing backing;
        public Integer backFill;
        public double backFillShare;
        /** picked | b-base | fallback, or null */
        public String backFillFrom;
        public boolean bReverse;
        public String placement;
        public String mirror;
        public Map<String, String> placements;
        public List<Integer> aColors;
        public Map<String, LayerInfo> layers;
        public Size bFit;
        public Size aFit;
        /** A's printed part in its source pixels (`cropA`), stretched to the face; null with a Shape. Not a public field: Electron had none, so the golden results carry none. */
        private Compose.PixelBox aCrop;
        public Compose.PixelBox aCrop() { return aCrop; }
        public double aAspect;
        public ViewFaces view;
        public double elapsedMs;
        public List<String> warnings;

        public ImageResult() {}

        ImageResult(ImageResult r) {
            palette = r.palette; faceA = r.faceA; faceB = r.faceB; plan = r.plan; bounds = r.bounds;
            clusterCount = r.clusterCount; clusters = r.clusters; printed = r.printed; cleared = r.cleared;
            depthBlocked = r.depthBlocked; backing = r.backing; backFill = r.backFill; backFillShare = r.backFillShare;
            backFillFrom = r.backFillFrom; bReverse = r.bReverse; placement = r.placement; mirror = r.mirror;
            placements = r.placements; aColors = r.aColors; layers = r.layers; bFit = r.bFit; aFit = r.aFit; aCrop = r.aCrop;
            aAspect = r.aAspect; view = r.view; elapsedMs = r.elapsedMs; warnings = r.warnings;
        }
    }

    /** The model stage: the mesh, with the palette and size it was built for. */
    public record BuiltModel(List<LatticeBody> bodies, LatticeFrame frame, int triangleCount, List<PaletteEntry> palette, BoundsMm bounds) {}

    /** Both stages, as one run. */
    public static final class PipelineResult extends ImageResult {
        public List<LatticeBody> bodies;
        public LatticeFrame frame;
        public int triangleCount;

        PipelineResult(ImageResult image, BuiltModel built) {
            super(image);
            bodies = built.bodies();
            frame = built.frame();
            triangleCount = built.triangleCount();
            palette = built.palette();
            bounds = built.bounds();
        }
    }

    public record Originals(RawImage a, Map<String, RawImage> added) {}

    /** A run's input; copied as `{...raw}` is there, so identity comparisons keep their meaning. */
    public static final class PipelineInput {
        public RawImage a;
        /** the added images by id (#74); null: `b` stands for added[0] */
        public Map<String, RawImage> added;
        public RawImage b;
        public Settings settings;
        /** palette index -> hex, from the swatch color picker */
        public Map<Integer, String> overrides;
        /** an interactive drag: skip the full-resolution view pass */
        public boolean draft;
        /** the largest size the view is shown at, in device pixels (#118); null: the artwork's own */
        public Double viewMax;
        /** the clusters to use instead of choosing them (#38) */
        public List<RGB> palette;
        public List<RGB> printed;
        public List<Integer> paletteLive;
        /** the images as loaded, before any color was made transparent (#44) */
        public Originals originals;
        /** the images before an edit (#76): the palette is chosen from these; null when nothing is edited */
        public Originals unedited;

        public PipelineInput(RawImage a, Map<String, RawImage> added, RawImage b, Settings settings) {
            this.a = a;
            this.added = added;
            this.b = b;
            this.settings = settings;
        }

        PipelineInput copy() {
            PipelineInput c = new PipelineInput(a, added, b, settings);
            c.overrides = overrides;
            c.draft = draft;
            c.viewMax = viewMax;
            c.palette = palette;
            c.printed = printed;
            c.paletteLive = paletteLive;
            c.originals = originals;
            c.unedited = unedited;
            return c;
        }
    }

    /** Depth is front-face only, so a back-face secondary disables it. */
    public static boolean depthIsBlocked(Settings settings, boolean hasSecondary) {
        return hasSecondary && askedPlacements(settings).contains("back");
    }

    /** `{...s, maxColors, removedColors, transparent, backgroundOnly, added}`. */
    static Settings with(Settings s, int maxColors, List<Integer> removedColors, List<String> transparent, boolean backgroundOnly, List<AddedImage> added) {
        return new Settings(s.mode(), transparent, backgroundOnly, maxColors, removedColors, s.mergeDE(), s.contrast(), s.noise(), s.noiseMethod(),
                s.sharpen(), s.regions(), s.smoothing(), s.straighten(), s.detail(), s.lineWidth(), added, s.depth(), s.size(), s.shape(),
                s.backing(), s.resolution(), s.guides());
    }

    static AddedImage withCleanup(AddedImage e, Cleanup c) {
        return new AddedImage(e.id(), e.placement(), e.mirror(), e.mergeOpacity(), e.transform(), c);
    }

    static Cleanup unkeyed(Cleanup c, boolean backgroundOnly) {
        return new Cleanup(c.contrast(), c.noise(), c.noiseMethod(), c.sharpen(), c.regions(), c.smoothing(), c.straighten(), c.detail(), c.lineWidth(), List.of(), backgroundOnly);
    }

    /** The input with `b` as `added`: one image for added[0], the defaults' entry while there is none. */
    static PipelineInput withLayers(PipelineInput raw) {
        if (raw.added != null) return raw;
        PipelineInput out = raw.copy();
        out.added = new LinkedHashMap<>();
        if (raw.b == null) return out;
        AddedImage e = addedOf(raw.settings);
        out.added.put(e.id(), raw.b);
        if (raw.settings.added().isEmpty()) {
            Settings s = raw.settings;
            out.settings = with(s, s.maxColors(), s.removedColors(), s.transparent(), s.backgroundOnly(), List.of(e));
        }
        return out;
    }

    record LayerIn(AddedImage e, RawImage img) {}

    /** The run's added images in layer order, each with its settings entry. */
    static List<LayerIn> layersOf(PipelineInput input) {
        List<LayerIn> out = new ArrayList<>();
        for (AddedImage e : input.settings.added()) {
            RawImage img = input.added == null ? null : input.added.get(e.id());
            if (img != null) out.add(new LayerIn(e, img));
        }
        return out;
    }

    /** `f` on A with its clean-up and on each added image with its own (#36); the same input when nothing changes. */
    static PipelineInput eachImage(PipelineInput from, BiFunction<RawImage, Cleanup, RawImage> f) {
        RawImage a = f.apply(from.a, cleanupOf(from.settings, "a"));
        boolean changed = a != from.a;
        Map<String, RawImage> added = new LinkedHashMap<>();
        for (LayerIn l : layersOf(from)) {
            RawImage r = f.apply(l.img(), l.e().cleanup());
            added.put(l.e().id(), r);
            changed = changed || r != l.img();
        }
        if (!changed) return from;
        PipelineInput out = from.copy();
        out.a = a;
        out.added = added;
        return out;
    }

    public static boolean isIdentity(Transform t) {
        return t.xMm() == 0 && t.yMm() == 0 && t.scale() == 1 && t.rotationDeg() % 360 == 0;
    }

    /** A transform in mm, as a placement in grid pixels (before any mirror). */
    public static Placed placedFrom(Transform t, Size fit, Grid grid, double widthMm) {
        double cell = widthMm / grid.width();
        return new Placed(grid.width() / 2.0 + t.xMm() / cell, grid.height() / 2.0 + t.yMm() / cell, fit.w() * t.scale(), fit.h() * t.scale(), t.rotationDeg());
    }

    static boolean hasOwnOutline(RawImage img) {
        byte[] d = img.data();
        for (int i = 3; i < d.length; i += 4) if ((d[i] & 0xff) < 128) return true;
        return false;
    }

    static double iou(byte[] rgba, byte[] mask) {
        int both = 0, either = 0;
        for (int p = 0; p < mask.length; p++) {
            boolean a = (rgba[p * 4 + 3] & 0xff) >= 128;
            if (a && mask[p] != 0) both++;
            if (a || mask[p] != 0) either++;
        }
        return either == 0 ? 1 : (double) both / either;
    }

    /** Clip to the outline: outside -> hole, a clear pixel inside -> `fill`. Returns how many pixels were filled. */
    static int clipToOutline(byte[] index, byte[] silhouette, int fill) {
        int filled = 0;
        for (int p = 0; p < index.length; p++) {
            if (silhouette[p] == 0) {
                index[p] = (byte) NO_MATERIAL;
            } else if ((index[p] & 0xff) == NO_MATERIAL) {
                index[p] = (byte) fill;
                filled++;
            }
        }
        return filled;
    }

    /** Inside pixels with a 4-neighbour outside (or on the grid's border). */
    static byte[] edgeOf(byte[] mask, Grid grid) {
        int w = grid.width(), h = grid.height();
        byte[] out = new byte[mask.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int p = y * w + x;
                if (mask[p] == 0) continue;
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) out[p] = 1;
                else if (mask[p - 1] == 0 || mask[p + 1] == 0 || mask[p - w] == 0 || mask[p + w] == 0) out[p] = 1;
            }
        return out;
    }

    static int countCoverage(byte[] index, int k, int[] into) {
        int total = 0;
        for (byte b : index) {
            int c = b & 0xff;
            if (c == NO_MATERIAL || c >= k) continue;
            into[c]++;
            total++;
        }
        return total;
    }

    /** One added image as laid out (#74). Where it went is decided once on the mesh grid and reused at full resolution. */
    static final class LayerOut {
        AddedImage e;
        /** its silhouette matches the base's, so it is locked to Auto on the back */
        boolean reverse;
        String placement;
        String mirror;
        /** cut to its own printed part (a reverse) or to A's box (a layer on A's canvas), #72 */
        PixelBox crop;
        RawImage src;
        /** centred and letterboxed in grid pixels: the transform's scale 1 */
        Size fit;
        /** fitted and centred, wherever it has been moved: what the palette sees */
        byte[] centred;
        /** as placed (and mirrored if on the back) */
        byte[] placed;
    }

    record Composed(Grid grid, double heightMm, PixelBox cropA, Size aSize, byte[] faceApx, byte[] faceBpx, byte[] silhouette,
                    List<LayerOut> layers, Size aFit, List<byte[]> paletteFaces) {}

    /** B cut to `box`, filling the face: a reverse by its own printed part, a layer on A's canvas by A's box. */
    private static void cutTo(LayerOut l, RawImage b, PixelBox box, Grid grid, Size full) {
        l.src = cropRaw(b, box);
        l.fit = full;
        l.centred = at(l.src, full, grid);
        l.crop = box;
    }

    private static byte[] at(RawImage img, Size fit, Grid grid) {
        return placeImage(img, grid, new Placed(grid.width() / 2.0, grid.height() / 2.0, fit.w(), fit.h(), 0));
    }

    /**
     * Lay the images out on a grid whose longest edge is `res`: once at the mesh grid, and again at the
     * image's own resolution for the preview. The outline is captured before anything composites onto
     * A, so every other image is confined to the same footprint (one silhouette, cut once).
     */
    static Composed compose(PipelineInput input, double res, Composed decided) {
        Settings settings = input.settings;
        double widthMm = settings.size().widthMm();
        boolean shaped = !settings.shape().kind().equals("image");
        // Without a Shape the model is A's printed part, not its canvas (#72).
        PixelBox cropA = shaped ? null : decided != null ? decided.cropA() : alphaBox(input.a);
        RawImage a = cropA != null ? cropRaw(input.a, cropA) : input.a;

        Grid grid;
        byte[] faceApx, silhouette, aBase;
        Size aFit = null;
        double heightMm;
        if (shaped) {
            heightMm = Shapes.shapeHeightMm(settings.shape(), settings.size());
            grid = Shapes.shapeGrid(widthMm, heightMm, res);
            aFit = fittedSize(a.width(), a.height(), grid, settings.shape().fit());
            aBase = at(a, aFit, grid);
            Transform t = settings.shape().transform();
            faceApx = isIdentity(t) ? aBase : placeImage(a, grid, placedFrom(t, aFit, grid, widthMm));
            // The Shape overrides A's alpha: A's clear areas show the base, not a hole.
            silhouette = Shapes.shapeMask(settings.shape(), grid, widthMm, heightMm);
        } else {
            // Linked, Height follows A's printed part; unlinked, A is stretched to W x H.
            heightMm = settings.size().linked() ? (widthMm * a.height()) / a.width() : Math.max(1, settings.size().heightMm());
            grid = settings.size().linked() ? fitGrid(a.width(), a.height(), res) : Shapes.shapeGrid(widthMm, heightMm, res);
            // Down: the box filter. Up: bilinear, so edges land between source pixels.
            faceApx = grid.width() > a.width() || grid.height() > a.height()
                    ? placeImage(a, grid, new Placed(grid.width() / 2.0, grid.height() / 2.0, grid.width(), grid.height(), 0))
                    : resample(a, grid);
            silhouette = new byte[grid.width() * grid.height()];
            for (int p = 0; p < silhouette.length; p++) silhouette[p] = (byte) ((faceApx[p * 4 + 3] & 0xff) >= 128 ? 1 : 0);
            aBase = faceApx;
        }
        // B's reverse is told from A's own outline, not the Shape's.
        byte[] aOutline;
        if (shaped) {
            aOutline = new byte[silhouette.length];
            for (int p = 0; p < aOutline.length; p++) aOutline[p] = (byte) ((aBase[p * 4 + 3] & 0xff) >= 128 ? 1 : 0);
        } else aOutline = silhouette;

        Size full = new Size(grid.width(), grid.height());
        List<String> asked = askedPlacements(settings);
        boolean locked = false;
        List<LayerOut> layers = new ArrayList<>();
        for (int i = 0; i < settings.added().size(); i++) {
            AddedImage e = settings.added().get(i);
            RawImage b = input.added == null ? null : input.added.get(e.id());
            if (b == null) continue;
            LayerOut l = new LayerOut();
            l.e = e;
            l.mirror = e.mirror();
            l.placement = asked.get(i);
            l.reverse = false;
            l.src = b;
            l.fit = fittedSize(b.width(), b.height(), grid, "contain");
            l.centred = at(b, l.fit, grid);
            l.crop = null;

            LayerOut before = null;
            if (decided != null) for (LayerOut d : decided.layers()) if (d.e.id().equals(e.id())) { before = d; break; }
            if (before != null) {
                l.reverse = before.reverse;
                l.placement = before.placement;
                l.mirror = before.mirror;
                if (before.crop != null) cutTo(l, b, before.crop, grid, full);
            } else {
                PixelBox own = shaped ? null : alphaBox(b);
                RawImage cut = own != null ? cropRaw(b, own) : null;
                byte[] test = cut != null ? at(cut, full, grid) : l.centred;
                // Cut and stretched to the face, any solid part would match A's box: a cut B is a reverse only
                // with transparency of its own inside the cut and A's proportions (within 5%).
                boolean fits = cut == null || (hasOwnOutline(cut) && Math.abs(((double) cut.height() / cut.width()) * ((double) a.width() / a.height()) - 1) < 0.05);
                // An added image whose outline mirrors the base's is the base's other side: on the back face
                // with the registering mirror, locked to Auto. Only the first such layer locks (#74).
                List<String> candidates = locked || !hasOwnOutline(b) || !fits
                        ? List.of()
                        : l.placement.equals("back") ? List.of(l.mirror, "horizontal", "vertical") : List.of("horizontal", "vertical");
                for (String m : candidates) {
                    if (iou(mirrorRgba(test, grid.width(), grid.height(), m), aOutline) >= REVERSE_IOU) {
                        l.reverse = locked = true;
                        l.placement = "back";
                        l.mirror = m;
                        break;
                    }
                }
                if (l.reverse && own != null) cutTo(l, b, own, grid, full);
                else if (cropA != null && b.width() == input.a.width() && b.height() == input.a.height()) cutTo(l, b, cropA, grid, full);
            }
            l.placed = l.centred;
            layers.add(l);
        }
        // One back face (#74): a locked reverse takes it from a layer that only asked for it.
        if (locked) for (LayerOut l : layers) if (l.placement.equals("back") && !l.reverse) l.placement = "merge";

        byte[] faceBpx = null;
        for (LayerOut l : layers) {
            // Mirror after placing, and before reduction so preview and mesh agree.
            boolean onBack = l.placement.equals("back");
            Transform t = l.e.transform();
            Transform aT = settings.shape().transform();
            RawImage src = l.src;
            if (l.reverse && shaped && !isIdentity(aT)) {
                // A locked reverse follows A wherever A has been moved (#52): mirrored, then placed by A's transform.
                RawImage flipped = new RawImage(src.width(), src.height(), mirrorRgba(src.data(), src.width(), src.height(), l.mirror));
                l.placed = placeImage(flipped, grid, placedFrom(aT, l.fit, grid, widthMm));
            } else {
                byte[] placed = l.reverse || isIdentity(t) ? l.centred : placeImage(src, grid, placedFrom(t, l.fit, grid, widthMm));
                l.placed = mirrorRgba(placed, grid.width(), grid.height(), onBack ? l.mirror : "none");
            }
            // Merged layers paint over what is below, in list order (#74).
            if (onBack) faceBpx = l.placed;
            else faceApx = mergeOver(faceApx, l.placed, l.e.mergeOpacity());
        }

        // Nothing outside the outline takes part in the palette.
        for (int p = 0; p < silhouette.length; p++) {
            if (silhouette[p] != 0) continue;
            faceApx[p * 4 + 3] = 0;
            aBase[p * 4 + 3] = 0;
        }

        List<LayerOut> byId = new ArrayList<>(layers);
        byId.sort((x, y) -> x.e.id().compareTo(y.e.id()));
        List<byte[]> paletteFaces = new ArrayList<>();
        paletteFaces.add(aBase);
        for (LayerOut l : byId) paletteFaces.add(l.centred);
        return new Composed(grid, heightMm, cropA, new Size(a.width(), a.height()), faceApx, faceBpx, silhouette, layers, aFit, paletteFaces);
    }

    /** Longest edge of the full-resolution preview. */
    static final int VIEW_MAX = 2560;

    public static PipelineResult runPipeline(PipelineInput raw) {
        ImageResult image = runImageStage(raw, null);
        return new PipelineResult(image, buildModel(image, raw.settings));
    }

    /** The model stage on an image stage's result: depth bands or the flat slab. */
    public static BuiltModel buildModel(ImageResult r, Settings settings) {
        int width = r.faceA.width(), height = r.faceA.height();
        MeshOutput built = r.plan != null
                ? Mesh.buildDepthBodies(r.faceA.index(), width, height, r.plan, r.bounds.x(), r.bounds.y())
                : Mesh.buildFlatBodies(r.faceA.index(), r.faceB != null ? r.faceB.index() : null, width, height, r.clusterCount,
                        r.bounds.x(), r.bounds.y(), settings.size().slabMm(), r.backing);
        return new BuiltModel(built.bodies(), built.frame(), built.triangleCount(), r.palette, r.bounds);
    }

    private record Plain(RawImage a, Map<String, RawImage> added, String key, String liveKey, List<RGB> colors, List<RGB> printed,
                         List<Integer> live, List<PaletteEntry> palette) {}

    /** The palette the images have with no color made transparent: the last one is kept (#86). */
    private static Plain plain = null;

    private static List<Integer> liveOf(ImageResult r) {
        List<Integer> out = new ArrayList<>();
        for (PaletteEntry p : r.palette) {
            if (p.members() != null) out.addAll(p.members());
            else out.add(p.index());
        }
        return out;
    }

    static synchronized Plain plainClusters(PipelineInput raw) {
        Settings s = raw.settings;
        List<AddedImage> added = new ArrayList<>();
        for (AddedImage e : s.added()) added.add(withCleanup(e, unkeyed(e.cleanup(), false)));
        Settings settings = with(s, s.maxColors(), s.removedColors(), List.of(), false, added);
        // Guides are never in a run (#65).
        String liveKey = Json.stringify(new Settings(settings.mode(), settings.transparent(), settings.backgroundOnly(), settings.maxColors(),
                settings.removedColors(), settings.mergeDE(), settings.contrast(), settings.noise(), settings.noiseMethod(), settings.sharpen(),
                settings.regions(), settings.smoothing(), settings.straighten(), settings.detail(), settings.lineWidth(), settings.added(),
                settings.depth(), settings.size(), settings.shape(), settings.backing(), settings.resolution(), null));
        // What chooses the palette: not the clean-up sliders, removals, depth, backing nor guides.
        Map<String, Object> chooses = new LinkedHashMap<>();
        chooses.put("mode", settings.mode());
        chooses.put("transparent", settings.transparent());
        chooses.put("backgroundOnly", settings.backgroundOnly());
        chooses.put("maxColors", settings.maxColors());
        chooses.put("mergeDE", settings.mergeDE());
        chooses.put("contrast", settings.contrast());
        chooses.put("noise", settings.noise());
        chooses.put("noiseMethod", settings.noiseMethod());
        chooses.put("sharpen", settings.sharpen());
        chooses.put("regions", settings.regions());
        // By id: the palette is clustered from the layers by id, so their order chooses nothing (#74).
        List<AddedImage> sorted = new ArrayList<>(settings.added());
        sorted.sort((x, y) -> x.id().compareTo(y.id()));
        List<Map<String, Object>> addedKey = new ArrayList<>();
        for (AddedImage e : sorted) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.id());
            m.put("placement", e.placement());
            m.put("mirror", e.mirror());
            m.put("mergeOpacity", null);
            m.put("transform", null);
            Cleanup c = e.cleanup();
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("contrast", c.contrast());
            cm.put("noise", c.noise());
            cm.put("noiseMethod", c.noiseMethod());
            cm.put("sharpen", c.sharpen());
            cm.put("regions", c.regions());
            m.put("cleanup", cm);
            addedKey.add(m);
        }
        chooses.put("added", addedKey);
        chooses.put("size", settings.size());
        // Neither moves nor recolours a cluster: the palette is A fitted and centred, the base is never clustered.
        Map<String, Object> shape = new LinkedHashMap<>();
        shape.put("kind", settings.shape().kind());
        shape.put("cornerMm", settings.shape().cornerMm());
        shape.put("fit", settings.shape().fit());
        shape.put("baseHex", null);
        shape.put("transform", null);
        shape.put("hole", settings.shape().hole());
        chooses.put("shape", shape);
        chooses.put("resolution", settings.resolution());
        String key = Json.stringify(chooses);

        Set<String> ids = raw.added.keySet();
        boolean sameImages = plain != null && ids.size() == plain.added().size();
        if (sameImages) for (String id : ids) if (plain.added().get(id) != raw.added.get(id)) { sameImages = false; break; }
        if (plain == null || plain.a() != raw.a || !sameImages || !plain.key().equals(key)) {
            PipelineInput in = raw.copy();
            in.settings = settings;
            in.overrides = Map.of();
            in.draft = true;
            ImageResult r = runImageStage(in, null);
            plain = new Plain(raw.a, raw.added, key, liveKey, r.clusters, r.printed, liveOf(r), r.palette);
        } else if (!plain.liveKey().equals(liveKey)) {
            // The same palette, cleaned with the current sliders: no k-means.
            PipelineInput in = raw.copy();
            in.settings = settings;
            in.overrides = Map.of();
            in.draft = true;
            in.palette = plain.colors();
            in.printed = plain.printed();
            ImageResult r = runImageStage(in, null);
            plain = new Plain(plain.a(), plain.added(), plain.key(), liveKey, plain.colors(), plain.printed(), liveOf(r), plain.palette());
        }
        return plain;
    }

    /** Each cluster's mean color over the faces, by an index map per face; an empty cluster keeps its fallback. */
    static List<RGB> clusterMeans(List<byte[]> faces, List<byte[]> indices, List<RGB> fallback) {
        double[] sum = new double[fallback.size() * 4];
        for (int k = 0; k < faces.size(); k++) {
            byte[] f = faces.get(k), idx = indices.get(k);
            for (int p = 0; p < idx.length; p++) {
                int c = idx[p] & 0xff;
                if (c == NO_MATERIAL) continue;
                sum[c * 4] += f[p * 4] & 0xff;
                sum[c * 4 + 1] += f[p * 4 + 1] & 0xff;
                sum[c * 4 + 2] += f[p * 4 + 2] & 0xff;
                sum[c * 4 + 3]++;
            }
        }
        List<RGB> out = new ArrayList<>();
        for (int c = 0; c < fallback.size(); c++) {
            double n = sum[c * 4 + 3];
            out.add(n != 0 ? new RGB((int) Js.round(sum[c * 4] / n), (int) Js.round(sum[c * 4 + 1] / n), (int) Js.round(sum[c * 4 + 2] / n)) : fallback.get(c));
        }
        return out;
    }

    private static String override(Map<Integer, String> overrides, int i) {
        String o = overrides == null ? null : overrides.get(i);
        return o == null || o.isEmpty() ? null : o;
    }

    private static boolean anyLayer(List<LayerIn> layers, java.util.function.Predicate<Cleanup> p) {
        for (LayerIn l : layers) if (p.test(l.e().cleanup())) return true;
        return false;
    }

    public static ImageResult runImageStage(PipelineInput given) { return runImageStage(given, null); }

    /**
     * `early`, when given, gets the result at the Mesh grid's resolution before the view pass redoes the
     * clean-up at the image's own (#118). Only when there is a view pass to wait for.
     */
    public static ImageResult runImageStage(PipelineInput given, Consumer<ImageResult> early) {
        PipelineInput raw = withLayers(given);
        Settings s0 = raw.settings;
        // Not placed yet: an added image is in the image preview only (#25). SVG mode has no back face (#9).
        List<String> asked = askedPlacements(s0);
        List<AddedImage> out = new ArrayList<>();
        for (int i = 0; i < s0.added().size(); i++) {
            AddedImage e = s0.added().get(i);
            if (raw.added.get(e.id()) != null && (asked.get(i).equals("none") || (s0.mode().equals("svg") && asked.get(i).equals("back")))) out.add(e);
        }
        if (!out.isEmpty()) {
            AddedImage first = s0.added().get(0);
            UnaryOperator<ImageResult> unplaced = r -> {
                for (AddedImage e : out) r.placements.put(e.id(), "none");
                Grid grid = new Grid(r.view.width, r.view.height);
                // Its transparent colors apply once it is placed and in the palette.
                for (AddedImage e : out) {
                    RawImage img = raw.added.get(e.id());
                    Size fit = fittedSize(img.width(), img.height(), grid, "contain");
                    r.view.layers.put(e.id(), at(bleedEdgesCached(img), fit, grid));
                    // Not placed, so not in the palette: its keys don't apply yet.
                    r.view.keyed.put(e.id(), r.view.layers.get(e.id()));
                    r.layers.put(e.id(), new LayerInfo("none", e.mirror(), false, null, List.of()));
                }
                if (out.contains(first)) {
                    r.view.sourceB = r.view.layers.get(first.id());
                    r.placement = "none";
                }
                return r;
            };
            Map<String, RawImage> placed = new LinkedHashMap<>();
            for (Map.Entry<String, RawImage> en : raw.added.entrySet())
                if (out.stream().noneMatch(e -> e.id().equals(en.getKey()))) placed.put(en.getKey(), en.getValue());
            PipelineInput next = raw.copy();
            next.added = placed;
            return unplaced.apply(runImageStage(next, early == null ? null : e -> early.accept(unplaced.apply(e))));
        }
        // Each image is cleaned with its own sliders (#36).
        Cleanup ca = cleanupOf(s0, "a");
        List<LayerIn> inRun = layersOf(raw);
        // Every image's keys, placed or not.
        List<String> allKeys = new ArrayList<>(ca.transparent());
        for (AddedImage e : s0.added()) allKeys.addAll(e.cleanup().transparent());
        // Transparent colors (#38): the palette comes from the images as they are, then each image's keyed
        // clusters go clear and the run repeats on that palette, so clearing a color only takes it away.
        // An edited image (#76) is matched against the original's palette, so its colors and ids survive the edit.
        if (raw.palette == null && (raw.unedited != null || !ca.transparent().isEmpty() || anyLayer(inRun, c -> !c.transparent().isEmpty()))) {
            PipelineInput from = raw;
            if (raw.unedited != null) {
                from = raw.copy();
                from.unedited = null;
                if (raw.unedited.a() != null) from.a = raw.unedited.a();
                from.added = new LinkedHashMap<>();
                for (Map.Entry<String, RawImage> en : raw.added.entrySet()) {
                    RawImage u = raw.unedited.added() == null ? null : raw.unedited.added().get(en.getKey());
                    from.added.put(en.getKey(), u != null ? u : en.getValue());
                }
            }
            Plain pc = plainClusters(from);
            Set<Integer> gone = Transparent.keyedClusters(pc.printed(), allKeys);
            UnaryOperator<ImageResult> withCleared = r -> {
                List<Cleared> cleared = new ArrayList<>();
                for (int rank = 0; rank < pc.palette().size(); rank++) {
                    PaletteEntry p = pc.palette().get(rank);
                    if (!gone.contains(p.index())) continue;
                    boolean shown = false;
                    for (PaletteEntry q : r.palette) if (q.index() == p.index()) { shown = true; break; }
                    if (!shown) cleared.add(new Cleared(p.center(), p.coverage(), rank));
                }
                r.cleared = cleared;
                return r;
            };
            PipelineInput keyed = eachImage(raw, (img, c) -> Transparent.clearKeysCached(img, pc.printed(), c.transparent(), c.backgroundOnly(), s0.removedColors()));
            PipelineInput next = keyed.copy();
            next.palette = pc.colors();
            next.printed = pc.printed();
            next.paletteLive = pc.live();
            next.originals = new Originals(raw.a, raw.added);
            return withCleared.apply(runImageStage(next, early == null ? null : e -> early.accept(withCleared.apply(e))));
        }
        return new Stage(raw, ca, inRun, allKeys).run(early);
    }

    record Stages(PipelineInput input, PipelineInput paletteInput, PipelineInput quiet, PipelineInput sharp) {}

    record Area(byte[] px, Cleanup c) {}

    @FunctionalInterface
    interface Pass {
        void run(byte[] index, byte[] px, int w, int h, double cell, Cleanup c);
    }

    /** The rest of runImageStage, once no image is left unplaced and keys are applied: its locals as fields. */
    private static final class Stage {
        final PipelineInput raw;
        final Cleanup ca;
        final List<LayerIn> inRun;
        final List<String> allKeys;
        boolean shaped;
        int sourceRes;
        List<RGB> colors;
        RGB baseRgb;
        /** Face A's pixels to their own pass's outline (#89) */
        final Map<byte[], byte[]> outlineOfFaceA = new IdentityHashMap<>();
        /** Each face's pixels before keying (#53) */
        final Map<byte[], byte[]> unkeyed = new IdentityHashMap<>();
        Set<Integer> removedSet;
        Set<Integer> chosen;
        List<Integer> keep = null;
        List<LayerOut> merges;

        Stage(PipelineInput raw, Cleanup ca, List<LayerIn> inRun, List<String> allKeys) {
            this.raw = raw;
            this.ca = ca;
            this.inRun = inRun;
            this.allKeys = allKeys;
        }

        Stages prepare(PipelineInput from, boolean sharpened, boolean sharpenOn) {
            // Noise reduction next, so JPG noise never reaches the palette.
            PipelineInput quiet = eachImage(from, (img, c) -> c.noise() > 0 ? Denoise.denoiseCached(img, c.noise(), c.noiseMethod()) : img);
            // Then sharpening: after noise reduction, or the noise is sharpened too.
            PipelineInput sharp = sharpened && sharpenOn ? eachImage(quiet, (img, c) -> c.sharpen() > 0 ? Sharpen.sharpenCached(img, c.sharpen()) : img) : quiet;
            // Then each region between the image's edges is flattened to one color: the palette from the flat
            // images, the pixels matched from the soft ones.
            BiFunction<RawImage, Cleanup, Flattened> flat = (img, c) -> c.regions() > 0 ? Regions.flattenRegionsCached(img, c.regions()) : null;
            PipelineInput soft = eachImage(sharp, (img, c) -> {
                Flattened f = flat.apply(img, c);
                return f != null ? f.soft() : img;
            });
            if (soft == sharp) return new Stages(sharp, sharp, quiet, sharp);
            return new Stages(soft, eachImage(sharp, (img, c) -> {
                Flattened f = flat.apply(img, c);
                return f != null ? f.flat() : img;
            }), quiet, sharp);
        }

        /** Which ids an image shows (#74): inside its opaque pixels, or for A (null) wherever no merged layer is. */
        List<Integer> idsUnder(byte[] index, byte[] px) {
            Set<Integer> ids = new LinkedHashSet<>();
            if (index != null)
                for (int p = 0; p < index.length; p++) {
                    boolean in;
                    if (px != null) in = (px[p * 4 + 3] & 0xff) >= 128;
                    else {
                        in = true;
                        for (LayerOut l : merges) if ((l.placed[p * 4 + 3] & 0xff) >= 128) { in = false; break; }
                    }
                    if (in) ids.add(index[p] & 0xff);
                }
            return new ArrayList<>(ids);
        }

        static Map<String, byte[]> placedOf(Composed c) {
            Map<String, byte[]> out = new LinkedHashMap<>();
            for (LayerOut l : c.layers()) out.put(l.e.id(), l.placed);
            return out;
        }

        // Under a Shape A's clear cells are the base, which prints (#52): Minimum line width sees it as one more color.
        int lineWidth(byte[] index, byte[] px, int w, int h, double cell, Cleanup c) {
            byte[] outline = shaped && c.lineWidth() > 0 ? outlineOfFaceA.get(px) : null;
            if (outline == null) return LineWidth.enforceLineWidth(index, w, h, colors, c.lineWidth(), cell);
            int base = colors.size();
            for (int p = 0; p < index.length; p++) if ((index[p] & 0xff) == NO_MATERIAL && outline[p] != 0) index[p] = (byte) base;
            List<RGB> withBase = new ArrayList<>(colors);
            withBase.add(baseRgb);
            int n = LineWidth.enforceLineWidth(index, w, h, withBase, c.lineWidth(), cell);
            for (int p = 0; p < index.length; p++) if ((index[p] & 0xff) == base) index[p] = (byte) NO_MATERIAL;
            return n;
        }

        // Neighbour-aware relabel, Straighten outlines, then Detail; the smoothing radius is one source pixel.
        void clean(byte[] index, byte[] px, int w, int h, double cell, Cleanup c) {
            double scale = Math.max(w, h) / (double) sourceRes;
            Quantize.smoothLabels(index, px, w, h, colors, scale, c.smoothing());
            Straighten.straightenLabels(index, w, h, colors.size(), scale, c.straighten());
            Despeckle.despeckle(index, w, h, c.detail(), cell, scale, colors);
            // Minimum line width after Detail; what it folds away can leave a speck.
            if (lineWidth(index, px, w, h, cell, c) != 0) Despeckle.despeckle(index, w, h, c.detail(), cell, scale, colors);
        }

        void removeFrom(byte[] index, byte[] px, int w, int h, double cell, Cleanup c) {
            if (keep == null) return;
            byte[] plain = unkeyed.get(px);
            byte[] keyed = null;
            if (plain != null) {
                keyed = new byte[w * h];
                for (int p = 0; p < keyed.length; p++) keyed[p] = (byte) ((px[4 * p + 3] & 0xff) < 128 && (plain[4 * p + 3] & 0xff) >= 128 ? 1 : 0);
            }
            Quantize.reassignRemoved(index, px, w, colors, removedSet, keep, keyed, chosen);
            double scale = Math.max(w, h) / (double) sourceRes;
            Despeckle.despeckle(index, w, h, c.detail(), cell, scale, colors);
            if (lineWidth(index, px, w, h, cell, c) != 0) Despeckle.despeckle(index, w, h, c.detail(), cell, scale, colors);
        }

        static String passKey(Cleanup c) {
            return Js.str(c.smoothing()) + "," + Js.str(c.straighten()) + "," + Js.str(c.detail()) + "," + Js.str(c.lineWidth());
        }

        // Face A with layers merged onto it: each layer's own clean-up inside its placed area, the topmost's
        // where they overlap (#74), A's everywhere else (#36). Equal values are one pass.
        void onFaceA(Pass pass, byte[] index, byte[] px, int w, int h, double cell, List<Area> areas) {
            String own = passKey(ca);
            boolean all = true;
            for (Area x : areas) if (!passKey(x.c()).equals(own)) { all = false; break; }
            if (all) { pass.run(index, px, w, h, cell, ca); return; }
            byte[] before = index.clone();
            pass.run(index, px, w, h, cell, ca);
            short[] top = new short[index.length];
            Arrays.fill(top, (short) -1);
            for (int i = 0; i < areas.size(); i++) {
                byte[] apx = areas.get(i).px();
                for (int p = 0; p < index.length; p++) if ((apx[4 * p + 3] & 0xff) >= 128) top[p] = (short) i;
            }
            Map<String, byte[]> theirs = new HashMap<>();
            for (int p = 0; p < index.length; p++) {
                if (top[p] < 0) continue;
                Cleanup c = areas.get(top[p]).c();
                String key = passKey(c);
                if (key.equals(own)) continue;
                byte[] r = theirs.get(key);
                if (r == null) {
                    r = before.clone();
                    pass.run(r, px, w, h, cell, c);
                    theirs.put(key, r);
                }
                index[p] = r[p];
            }
        }

        static List<Area> areasOf(Composed c) {
            List<Area> out = new ArrayList<>();
            for (LayerOut l : c.layers()) if (l.placement.equals("merge")) out.add(new Area(l.placed, l.e.cleanup()));
            return out;
        }

        void unkeyFaces(Composed keyedFaces, Composed plain) {
            unkeyed.put(keyedFaces.faceApx(), plain.faceApx());
            if (keyedFaces.faceBpx() != null) unkeyed.put(keyedFaces.faceBpx(), plain.faceBpx());
        }

        ImageResult run(Consumer<ImageResult> early) {
            double started = System.nanoTime() / 1e6;
            // Edge pixels' matte colour is not artwork (bleedEdges).
            PipelineInput bled = eachImage(raw, (img, c) -> bleedEdgesCached(img));
            boolean sharpenOn = ca.sharpen() > 0 || anyLayer(inRun, c -> c.sharpen() > 0);
            // Local contrast before both (#16), Sharpen after Noise reduction (#17): the palette is chosen from
            // and matched against the enhanced images, and prints as the plain ones' colors.
            boolean contrastOn = ca.contrast() > 0 || anyLayer(inRun, c -> c.contrast() > 0);
            Stages plainStages = prepare(bled, false, sharpenOn);
            Stages lifted = contrastOn || sharpenOn
                    ? prepare(contrastOn ? eachImage(bled, (img, c) -> c.contrast() > 0 ? Contrast.localContrastCached(img, c.contrast()) : img) : bled, true, sharpenOn)
                    : plainStages;
            PipelineInput input = lifted.input(), paletteInput = lifted.paletteInput();
            boolean sharpened = lifted.sharp() != lifted.quiet();
            Settings settings = input.settings;
            List<String> warnings = new ArrayList<>();
            shaped = !settings.shape().kind().equals("image");

            Composed mesh = compose(input, settings.resolution(), null);
            Grid grid = mesh.grid();
            byte[] faceApx = mesh.faceApx(), faceBpx = mesh.faceBpx(), silhouette = mesh.silhouette();
            Size aFit = mesh.aFit();
            // Image B, the first added image, as the result reports it; and the one on the back face.
            String firstId = settings.added().isEmpty() ? null : settings.added().get(0).id();
            java.util.function.Function<Composed, LayerOut> bOf = c -> {
                for (LayerOut l : c.layers()) if (l.e.id().equals(firstId)) return l;
                return null;
            };
            java.util.function.Function<Composed, LayerOut> backOf = c -> {
                for (LayerOut l : c.layers()) if (l.placement.equals("back")) return l;
                return null;
            };
            LayerOut bLayer = bOf.apply(mesh);
            merges = new ArrayList<>();
            for (LayerOut l : mesh.layers()) if (l.placement.equals("merge")) merges.add(l);
            LayerOut back = backOf.apply(mesh);
            Cleanup cb = back != null ? back.e.cleanup() : cleanupOf(settings, "b");
            int silhouetteCount = 0;
            for (byte v : silhouette) silhouetteCount += v;
            boolean depthBlocked = back != null;

            // One palette across both faces, from the unplaced images (paletteFaces), at the artwork's own
            // resolution: neither the halos of an upscaled grid nor a coarser grid's other samples.
            int sourceRes = Math.max((int) mesh.aSize().w(), (int) mesh.aSize().h());
            for (LayerOut l : mesh.layers()) sourceRes = Math.max(sourceRes, Math.max(l.src.width(), l.src.height()));
            this.sourceRes = sourceRes;
            int paletteRes = Math.min(VIEW_MAX, sourceRes);
            Composed paletteSrc = paletteRes != settings.resolution() || paletteInput != input ? compose(paletteInput, paletteRes, mesh) : mesh;
            List<RGB> qColors;
            List<byte[]> qIndices;
            if (input.palette != null) {
                qColors = input.palette;
                qIndices = new ArrayList<>();
                for (byte[] f : paletteSrc.paletteFaces()) qIndices.add(Quantize.assignToPalette(f, input.palette));
            } else {
                QuantizeOutput q = Quantize.quantize(new QuantizeInput(paletteSrc.paletteFaces(), settings.maxColors(), settings.mergeDE()));
                qColors = q.colors();
                qIndices = q.indices();
            }
            // Sharpen picks the clusters, never the printed colors: those come from the unsharpened pixels.
            if (input.palette == null && sharpened) qColors = Sharpen.sourceColors(compose(lifted.quiet(), paletteRes, mesh).paletteFaces(), qIndices, qColors);
            colors = qColors;
            // Each cluster's mean where Local contrast lifted it, so filaments stay true to the artwork.
            List<RGB> printed = input.printed != null ? input.printed
                    : contrastOn ? clusterMeans(compose(plainStages.paletteInput(), paletteRes, mesh).paletteFaces(), qIndices, colors) : colors;
            byte[] indexA = faceApx != mesh.paletteFaces().get(0) || paletteSrc != mesh || sharpened ? Quantize.assignToPalette(faceApx, colors) : qIndices.get(0);
            byte[] indexB = faceBpx != null ? Quantize.assignToPalette(faceBpx, colors) : null;

            // The back image's base color: its most common color, only when it has a base at all.
            Integer bBase = null;
            LayerOut paletteBack = backOf.apply(paletteSrc);
            if (paletteBack != null) {
                int[] n = new int[colors.size()];
                int opaque = countCoverage(qIndices.get(paletteSrc.paletteFaces().indexOf(paletteBack.centred)), colors.size(), n);
                Size fit = paletteBack.fit;
                if (opaque >= fit.w() * fit.h() * B_BASE_MIN_OPAQUE) {
                    int best = 0;
                    for (int c = 0; c < n.length; c++) if (n[c] > n[best]) best = c;
                    bBase = best;
                }
            }

            RGB parsedBase = parseHex(settings.shape().baseHex());
            baseRgb = parsedBase != null ? parsedBase : new RGB(255, 255, 255);
            outlineOfFaceA.put(faceApx, silhouette);
            List<Area> mergedArea = areasOf(mesh);
            double cellMm = settings.size().widthMm() / grid.width();
            onFaceA(this::clean, indexA, faceApx, grid.width(), grid.height(), cellMm, mergedArea);
            if (indexB != null && faceBpx != null) clean(indexB, faceBpx, grid.width(), grid.height(), cellMm, cb);

            // Removal runs after despeckling, so the live cluster set matches the palette on screen; then
            // despeckle once more. Not smoothLabels: it weighs pixels by their source color.
            chosen = new LinkedHashSet<>(settings.removedColors());
            removedSet = new LinkedHashSet<>(chosen);
            // With a color made clear, its edge blends with a kept color fold into their neighbours.
            if (input.palette != null && input.paletteLive != null) {
                Set<Integer> cleared = Transparent.keyedClusters(input.printed != null ? input.printed : input.palette, allKeys);
                removedSet.addAll(Transparent.blendsOfCleared(input.palette, cleared, input.paletteLive));
            }
            // An edit (#76) keeps the original's palette: a cluster its clean-up folded away stays away, or a new
            // edge with no blend of its own takes other edges' blends and they come back as rows.
            if (raw.unedited != null && input.palette != null && input.paletteLive != null)
                for (int c = 0; c < input.palette.size(); c++) if (!input.paletteLive.contains(c)) removedSet.add(c);
            Originals o = raw.originals;
            PipelineInput loaded;
            if (o != null) {
                PipelineInput from = raw.copy();
                from.a = o.a();
                from.added = o.added();
                loaded = eachImage(from, (img, c) -> bleedEdgesCached(img));
            } else loaded = bled;
            if (!removedSet.isEmpty()) {
                int[] live = new int[colors.size()];
                countCoverage(indexA, colors.size(), live);
                if (indexB != null) countCoverage(indexB, colors.size(), live);
                List<Integer> liveList = new ArrayList<>();
                for (int n : live) liveList.add(n);
                keep = Quantize.survivingColors(removedSet, liveList);
                if (keep != null) {
                    if (loaded != bled) unkeyFaces(mesh, compose(loaded, settings.resolution(), mesh));
                    onFaceA(this::removeFrom, indexA, faceApx, grid.width(), grid.height(), cellMm, mergedArea);
                    if (indexB != null && faceBpx != null) removeFrom(indexB, faceBpx, grid.width(), grid.height(), cellMm, cb);
                } else {
                    boolean removable = false;
                    for (int c = 0; c < live.length; c++) if (live[c] > 0 && removedSet.contains(c)) { removable = true; break; }
                    // Something was removable but nothing could be kept.
                    if (removable) warnings.add("That would remove every color, so the palette was kept.");
                }
            }

            // A Shape is a solid base (#52): where the images leave it clear it shows its own color, an
            // on-screen one within Merge similar of it, else one more id past the clusters, k.
            int k = colors.size();
            Integer baseId = null;
            if (shaped) {
                // Live in the palette faces, not the placed ones, so moving A never switches the base's id.
                int[] live = new int[k];
                for (byte[] idx : qIndices) countCoverage(idx, k, live);
                float[] lab = new float[6];
                rgbToLab(baseRgb.r(), baseRgb.g(), baseRgb.b(), lab, 0);
                double best = settings.mergeDE() * settings.mergeDE();
                baseId = k;
                for (int c = 0; c < k; c++) {
                    if (live[c] == 0 || removedSet.contains(c)) continue;
                    String ov = override(input.overrides, c);
                    RGB parsed = ov != null ? parseHex(ov) : null;
                    RGB rgb = parsed != null ? parsed : printed.get(c);
                    rgbToLab(rgb.r(), rgb.g(), rgb.b(), lab, 3);
                    double d = labDist2(lab, 0, lab, 3);
                    if (d <= best) {
                        best = d;
                        baseId = c;
                    }
                }
                clipToOutline(indexA, silhouette, baseId);
            }
            // Ids in use: the clusters, and the base when it is its own.
            int ids = baseId != null && baseId == k ? k + 1 : k;

            // The shared silhouette on the back face: B is clipped to the base's outline, and where it is clear
            // inside it falls back to a solid color rather than a hole.
            Integer backFill = null;
            double backFillShare = 0;
            String backFillFrom = null;
            if (indexB != null) {
                int[] live = new int[ids];
                countCoverage(indexA, ids, live);
                countCoverage(indexB, ids, live);
                Integer wanted = settings.backing().colorIndex();
                // Where B is clear the back takes B's own base color unless one was picked; else the fallback.
                backFillFrom = wanted != null && wanted >= 0 && wanted < ids && live[wanted] > 0 ? "picked"
                        : bBase != null && bBase < ids && live[bBase] > 0 ? "b-base" : "fallback";
                if (backFillFrom.equals("picked")) backFill = wanted;
                else if (backFillFrom.equals("b-base")) backFill = bBase;
                else if (baseId != null) backFill = baseId;
                else {
                    int best = 0;
                    for (int c = 0; c < live.length; c++) if (live[c] > live[best]) best = c;
                    backFill = best;
                }
                if (silhouetteCount > 0) backFillShare = (double) clipToOutline(indexB, silhouette, backFill) / silhouetteCount;
            }

            // Previews are indexed by cluster id: a cluster-ordered color table with the overrides applied.
            Map<Integer, String> overrides = input.overrides != null ? input.overrides : Map.of();
            List<RGB> shownColors = new ArrayList<>();
            for (int i = 0; i < printed.size(); i++) {
                String ov = override(overrides, i);
                RGB over = ov != null ? parseHex(ov) : null;
                shownColors.add(over != null ? over : printed.get(i));
            }
            if (ids > k) shownColors.add(baseRgb);

            // Colors that print the same hex are one (#56): each id maps to the first id of its hex (the base
            // first, then the lowest cluster) before coverage. Derived each run; the clusters stay apart.
            int[] cells = new int[ids];
            countCoverage(indexA, ids, cells);
            if (indexB != null) countCoverage(indexB, ids, cells);
            int[] rep = new int[256];
            for (int i = 0; i < 256; i++) rep[i] = i;
            Map<String, Integer> firstOf = new LinkedHashMap<>();
            List<Integer> order = new ArrayList<>();
            if (ids > k) order.add(k);
            for (int i = 0; i < k; i++) order.add(i);
            for (int c : order) {
                if (cells[c] == 0) continue;
                RGB sc = shownColors.get(c);
                String hex = toHex(sc.r(), sc.g(), sc.b());
                Integer first = firstOf.get(hex);
                if (first == null) firstOf.put(hex, c);
                else rep[c] = first;
            }
            int nonEmpty = 0;
            for (int n : cells) if (n > 0) nonEmpty++;
            boolean merged = firstOf.size() < nonEmpty;
            java.util.function.Consumer<byte[]> remap = index -> {
                if (merged) for (int p = 0; p < index.length; p++) index[p] = (byte) rep[index[p] & 0xff];
            };
            remap.accept(indexA);
            if (indexB != null) remap.accept(indexB);
            if (baseId != null) baseId = rep[baseId];
            if (backFill != null) backFill = rep[backFill];

            // Coverage last, so the swatch percentages match the mesh.
            int[] counts = new int[ids];
            int total = countCoverage(indexA, ids, counts);
            if (indexB != null) total += countCoverage(indexB, ids, counts);
            if (total == 0) total = 1;

            String baseHex = toHex(baseRgb.r(), baseRgb.g(), baseRgb.b());
            List<PaletteEntry> all = new ArrayList<>();
            for (int index = 0; index < printed.size(); index++) {
                RGB rgb = printed.get(index);
                String ov = override(overrides, index);
                RGB over = ov != null ? parseHex(ov) : null;
                RGB shown = over != null ? over : rgb;
                all.add(new PaletteEntry(index, shown, toHex(shown.r(), shown.g(), shown.b()), (double) counts[index] / total, 1, over != null,
                        toHex(rgb.r(), rgb.g(), rgb.b()), null, null));
            }
            if (ids > k) all.add(new PaletteEntry(k, baseRgb, baseHex, (double) counts[k] / total, 1, false, baseHex, true, null));
            List<PaletteEntry> palette = new ArrayList<>();
            for (PaletteEntry p : all) if (counts[p.index()] > 0) palette.add(p);
            // A Shape's own base color first: it does not come from the images, so its row and T1 stay put (#52).
            palette.sort((x, y) -> {
                int byBase = (Boolean.TRUE.equals(y.base()) ? 1 : 0) - (Boolean.TRUE.equals(x.base()) ? 1 : 0);
                return byBase != 0 ? byBase : Double.compare(y.coverage(), x.coverage());
            });
            for (int i = 0; i < palette.size(); i++) {
                PaletteEntry p = palette.get(i);
                List<Integer> members = new ArrayList<>();
                for (int c = 0; c < ids; c++) if (cells[c] > 0 && rep[c] == p.index() && c < k) members.add(c);
                // One filament per color, numbered by coverage: T1 is the most used (after the base).
                palette.set(i, new PaletteEntry(p.index(), p.rgb(), p.hex(), p.coverage(), i + 1, p.overridden(), p.center(), p.base(),
                        members.size() > 1 ? members : null));
            }

            DepthSettings depth = Depth.reconcileDepth(settings.depth(), palette, baseId);
            boolean useDepth = depth.enabled() && !depthBlocked && !settings.mode().equals("svg");
            LayerPlan plan = useDepth ? Depth.buildLayerPlan(depth, palette) : null;

            // A single image gets a blank backing in one color, so the reverse doesn't read as a mirror.
            Backing backing = null;
            if (settings.backing().enabled() && indexB == null && !palette.isEmpty()) {
                Integer ci = settings.backing().colorIndex();
                Integer wanted = ci == null ? null : ci >= 0 && ci < 256 ? rep[ci] : -1; // rep[out of range] is undefined there: no match
                // Unpicked, a Shape's base color, when it shows.
                Integer bid = baseId;
                int fallback = bid != null && palette.stream().anyMatch(p -> p.index() == bid) ? bid : palette.get(0).index();
                int colorIndex = wanted != null && palette.stream().anyMatch(p -> p.index() == wanted) ? wanted : fallback;
                // Leave at least one tenth of the slab for the artwork on top.
                double maxBacking = settings.size().slabMm() * 0.9;
                double thicknessMm = Math.min(Math.max(0.04, settings.backing().thicknessMm()), maxBacking);
                backing = new Backing(colorIndex, thicknessMm);
            }

            // The size buildModel's frame will have: W x H exactly (#72), and the bands' height or the slab.
            double heightMm = mesh.heightMm();
            double zTop;
            if (plan != null) {
                int layers = 0;
                for (Types.DepthBand band : plan.bands()) layers += band.layers();
                zTop = layers * plan.layerHeight();
            } else zTop = settings.size().slabMm();

            // The image view: the same reduction at the artwork's own resolution, no finer than shown (#118).
            double viewRes = Math.min(Math.min(VIEW_MAX, sourceRes), input.viewMax != null ? input.viewMax : Double.POSITIVE_INFINITY);
            boolean viewPass = viewRes > settings.resolution() && !input.draft;
            final byte[] fIndexA = indexA, fIndexB = indexB;
            final Integer fBackFill = backFill, fBaseId = baseId;
            final double fBackFillShare = backFillShare;
            final String fBackFillFrom = backFillFrom;
            final Backing fBacking = backing;
            java.util.function.Function<ViewFaces, ImageResult> resultWith = view -> {
                ImageResult r = new ImageResult();
                r.palette = palette;
                r.faceA = new QuantizedFace(grid.width(), grid.height(), fIndexA, Quantize.renderIndexed(fIndexA, shownColors));
                r.faceB = fIndexB != null ? new QuantizedFace(grid.width(), grid.height(), fIndexB, Quantize.renderIndexed(fIndexB, shownColors)) : null;
                r.plan = plan;
                r.bounds = new BoundsMm(settings.size().widthMm(), heightMm, zTop);
                r.clusterCount = ids;
                r.clusters = colors;
                r.printed = printed;
                r.cleared = new ArrayList<>();
                r.depthBlocked = depthBlocked;
                r.backing = plan != null ? null : fBacking;
                r.backFill = fBackFill;
                r.backFillShare = fBackFillShare;
                r.backFillFrom = fBackFillFrom;
                r.bReverse = bLayer != null && bLayer.reverse;
                r.placement = bLayer != null ? bLayer.placement : addedOf(settings).placement();
                r.mirror = bLayer != null ? bLayer.mirror : addedOf(settings).mirror();
                r.placements = new LinkedHashMap<>();
                r.layers = new LinkedHashMap<>();
                for (LayerOut l : mesh.layers()) {
                    r.placements.put(l.e.id(), l.placement);
                    r.layers.put(l.e.id(), new LayerInfo(l.placement, l.mirror, l.reverse, l.fit, idsUnder(l.placement.equals("back") ? fIndexB : fIndexA, l.placed)));
                }
                r.aColors = idsUnder(fIndexA, null);
                r.bFit = bLayer != null ? bLayer.fit : null;
                r.aAspect = mesh.aSize().h() / mesh.aSize().w();
                r.aFit = aFit;
                r.aCrop = mesh.cropA();
                r.view = view;
                r.elapsedMs = System.nanoTime() / 1e6 - started;
                r.warnings = new ArrayList<>(warnings);
                return r;
            };
            // The images keyed but not cleaned up, for each layer's As placed pane.
            java.util.function.BiFunction<Double, Composed, Composed> keyedOf = (res, plainC) -> loaded == bled ? plainC : compose(bled, res, mesh);
            // The view pass is most of a run on an image larger than the Mesh grid: the mesh pass's picture goes out first (#118).
            if (early != null && viewPass) {
                Composed source = input == loaded ? mesh : compose(loaded, settings.resolution(), mesh);
                LayerOut sb = bOf.apply(source);
                early.accept(resultWith.apply(new ViewFaces(grid.width(), grid.height(),
                        Quantize.renderIndexed(indexA, shownColors), indexB != null ? Quantize.renderIndexed(indexB, shownColors) : null,
                        source.faceApx(), sb != null ? sb.placed : null, placedOf(source),
                        placedOf(keyedOf.apply((double) settings.resolution(), source)), shaped ? edgeOf(mesh.silhouette(), grid) : null)));
            }
            Composed full = viewPass ? compose(input, viewRes, mesh) : mesh;
            outlineOfFaceA.put(full.faceApx(), full.silhouette());
            java.util.function.BiFunction<byte[], Boolean, byte[]> reduce = (px, isB) -> {
                if (full == mesh) return isB ? fIndexB : fIndexA;
                byte[] index = Quantize.assignToPalette(px, colors);
                double cell = settings.size().widthMm() / full.grid().width();
                int w = full.grid().width(), h = full.grid().height();
                if (isB) {
                    clean(index, px, w, h, cell, cb);
                    removeFrom(index, px, w, h, cell, cb);
                } else {
                    List<Area> area = areasOf(full);
                    onFaceA(this::clean, index, px, w, h, cell, area);
                    onFaceA(this::removeFrom, index, px, w, h, cell, area);
                }
                if (isB && fBackFill != null) clipToOutline(index, full.silhouette(), fBackFill);
                if (!isB && fBaseId != null) clipToOutline(index, full.silhouette(), fBaseId);
                remap.accept(index);
                return index;
            };
            // The Original pane shows the source as it is: not flattened, nor cleared.
            double res = full == mesh ? settings.resolution() : viewRes;
            Composed original = input == loaded ? full : compose(loaded, res, mesh);
            if (keep != null && loaded != bled && full != mesh) unkeyFaces(full, original);
            byte[] viewA = Quantize.renderIndexed(reduce.apply(full.faceApx(), false), shownColors);
            byte[] viewB = full.faceBpx() != null ? Quantize.renderIndexed(reduce.apply(full.faceBpx(), true), shownColors) : null;
            LayerOut ob = bOf.apply(original);
            ViewFaces view = new ViewFaces(full.grid().width(), full.grid().height(), viewA, viewB, original.faceApx(),
                    ob != null ? ob.placed : null, placedOf(original), placedOf(keyedOf.apply(res, original)),
                    shaped ? edgeOf(full.silhouette(), full.grid()) : null);
            return resultWith.apply(view);
        }
    }

    /** A color holding less of the image than this is a rim or noise, not one to print (#68). */
    public static final double SUGGEST_MIN_SHARE = 0.005;

    /** How near a color at the suggested count must come to one found at 16. */
    public static final double SUGGEST_MATCH_DE = 10;

    /**
     * Max colors for a freshly loaded side A (#68): the colors the image really has at the 16-color
     * ceiling, counting only those with a real share; then the run at that count must hold every one of
     * them (within SUGGEST_MATCH_DE), or it takes one more, up to 16. A Shape's base color does not count.
     */
    public static int suggestColors(RawImage a, Settings settings, Map<String, RawImage> added) {
        // With the placed layers too (#74): what the images have together, their keys aside like A's.
        List<AddedImage> unkeyedAdded = new ArrayList<>();
        for (AddedImage e : settings.added()) {
            Cleanup c = e.cleanup();
            unkeyedAdded.add(withCleanup(e, unkeyed(c, c.backgroundOnly())));
        }
        java.util.function.IntFunction<List<float[]>> palette = maxColors -> {
            PipelineInput in = new PipelineInput(a, added, null, with(settings, maxColors, List.of(), List.of(), settings.backgroundOnly(), unkeyedAdded));
            in.overrides = Map.of();
            in.draft = true;
            List<float[]> out = new ArrayList<>();
            for (PaletteEntry p : runImageStage(in, null).palette) {
                if (Boolean.TRUE.equals(p.base()) || !(p.coverage() >= SUGGEST_MIN_SHARE)) continue;
                float[] lab = new float[3];
                rgbToLab(p.rgb().r(), p.rgb().g(), p.rgb().b(), lab, 0);
                out.add(lab);
            }
            return out;
        };
        List<float[]> real = palette.apply(16);
        java.util.function.IntPredicate holds = n -> {
            List<float[]> got = palette.apply(n);
            for (float[] c : real) {
                boolean some = false;
                for (float[] g : got) if (labDist2(c, 0, g, 0) <= SUGGEST_MATCH_DE * SUGGEST_MATCH_DE) { some = true; break; }
                if (!some) return false;
            }
            return true;
        };
        int n = Math.min(16, Math.max(2, real.size()));
        while (n < 16 && !holds.test(n)) n++;
        return n;
    }

    public static int suggestColors(RawImage a, Settings settings) { return suggestColors(a, settings, new LinkedHashMap<>()); }
}
