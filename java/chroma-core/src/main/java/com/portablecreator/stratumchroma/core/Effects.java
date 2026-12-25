package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.Cleanup;
import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.core.Types.RawImage;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The image editor's Effects (#76 E8): filters and color changes written into an image's pixels, kept as an ordered
 * list of steps so the palette can be chosen from the original with them replayed. Java only, so no golden fixture.
 * Never modifies its input.
 *
 * <p>Tolerance is in RGB %, as PixelEdit's wand: a pixel matches a color when its largest RGB channel difference is
 * at most tolerance / 100 x 255. A clear pixel (alpha 0) never matches.
 */
public final class Effects {
    private Effects() {}

    public static final Set<String> KINDS = Set.of("noise", "sharpen", "contrast", "flatten", "transparent", "replace");
    /** The History label of the effects an old project's settings became when it opened. */
    public static final String FROM_PROJECT = "From project settings";
    /** The tolerance an old transparent key (#38, a cluster within ΔE 10) opens with: about ΔE 10 in RGB. */
    public static final double KEY_TOLERANCE = 12;

    /**
     * One step. kind: noise {level, method}, sharpen {level}, contrast {level}, flatten {level (≈ ΔE, 0-20)},
     * transparent {hex, hexes, tolerance, backgroundOnly}, replace {hex (from), toHex, tolerance}; the other fields
     * null. hexes: null, or a transparent step's further colors, cleared with hex in one flood (an old project's keys,
     * whose Background only crossed every key at once: a checker with both shades keyed, #53).
     * label: null, or the History step it was applied under ({@link #FROM_PROJECT}).
     */
    public record Effect(String kind, Double level, String method, String hex, List<String> hexes, String toHex, Double tolerance,
                         Boolean backgroundOnly, String label) {
        public static Effect noise(double level, String method) { return new Effect("noise", level, method, null, null, null, null, null, null); }
        public static Effect sharpen(double level) { return new Effect("sharpen", level, null, null, null, null, null, null, null); }
        public static Effect contrast(double level) { return new Effect("contrast", level, null, null, null, null, null, null, null); }
        public static Effect flatten(double level) { return new Effect("flatten", level, null, null, null, null, null, null, null); }
        public static Effect transparent(String hex, double tolerance, boolean backgroundOnly) {
            return transparent(List.of(hex), tolerance, backgroundOnly);
        }
        /** One step clearing every color in hexes (at least one). */
        public static Effect transparent(List<String> hexes, double tolerance, boolean backgroundOnly) {
            List<String> more = hexes.size() > 1 ? List.copyOf(hexes.subList(1, hexes.size())) : null;
            return new Effect("transparent", null, null, hexes.get(0), more, null, tolerance, backgroundOnly, null);
        }
        public static Effect replace(String fromHex, String toHex, double tolerance) {
            return new Effect("replace", null, null, fromHex, null, toHex, tolerance, null, null);
        }

        public Effect labelled(String l) { return new Effect(kind, level, method, hex, hexes, toHex, tolerance, backgroundOnly, l); }

        /** A transparent step's colors: hex, then hexes. */
        public List<String> allHexes() {
            List<String> out = new ArrayList<>(List.of(hex));
            if (hexes != null) out.addAll(hexes);
            return out;
        }
    }

    /** The image with each effect applied in order; the same image for none. */
    public static RawImage apply(RawImage src, List<Effect> effects) {
        RawImage img = src;
        for (Effect e : effects) img = apply(img, e);
        return img;
    }

    private static final Cache<List<Effect>, RawImage> CACHE = new Cache<>();

    /** apply, remembered for the image's last effect lists: a run replays the edit's effects on the original every time. */
    public static RawImage applyCached(RawImage src, List<Effect> effects) {
        if (effects.isEmpty()) return src;
        return CACHE.recent(src, List.copyOf(effects), () -> apply(src, effects));
    }

    static RawImage apply(RawImage img, Effect e) {
        double level = e.level() == null ? 0 : e.level();
        return switch (e.kind()) {
            // On the image with its edges bled, as the pipeline filters it, so the color under clear pixels never
            // smears into the art; the filters keep alpha.
            case "noise" -> level > 0 ? Denoise.denoise(Compose.bleedEdges(img), level, e.method() == null ? "bilateral" : e.method()) : img;
            case "sharpen" -> level > 0 ? Sharpen.sharpen(Compose.bleedEdges(img), level) : img;
            case "contrast" -> level > 0 ? Contrast.localContrast(Compose.bleedEdges(img), level) : img;
            case "flatten" -> level > 0 ? Regions.flattenRegions(Compose.bleedEdges(img), level).flat() : img;
            case "transparent" -> makeTransparent(img, e.allHexes(), tol(e), Boolean.TRUE.equals(e.backgroundOnly()));
            case "replace" -> replace(img, e.hex(), e.toHex(), tol(e));
            default -> img;
        };
    }

    private static double tol(Effect e) {
        double t = e.tolerance() == null || Double.isNaN(e.tolerance()) ? 0 : e.tolerance();
        return Math.max(0, Math.min(100, t)) / 100 * 255;
    }

    /** Pixel p is not clear and within limit of c in every RGB channel. */
    private static boolean near(byte[] d, int p, RGB c, double limit) {
        if (d[p * 4 + 3] == 0) return false;
        return Math.abs((d[p * 4] & 0xff) - c.r()) <= limit && Math.abs((d[p * 4 + 1] & 0xff) - c.g()) <= limit
                && Math.abs((d[p * 4 + 2] & 0xff) - c.b()) <= limit;
    }

    private static boolean near(byte[] d, int p, List<RGB> cs, double limit) {
        for (RGB c : cs) if (near(d, p, c, limit)) return true;
        return false;
    }

    public static RawImage makeTransparent(RawImage img, String hex, double limit, boolean backgroundOnly) {
        return makeTransparent(img, List.of(hex), limit, backgroundOnly);
    }

    /**
     * The pixels within tolerance of any of hexes made clear (alpha 0, RGB kept); with backgroundOnly only those
     * connected (4-connected) to the image's border through such pixels and already clear ones (alpha under 128), in
     * one flood across all of them, as Transparent.clearClusters floods for keys (#55).
     */
    public static RawImage makeTransparent(RawImage img, List<String> hexes, double limit, boolean backgroundOnly) {
        List<RGB> c = new ArrayList<>();
        for (String hex : hexes) { RGB x = Color.parseHex(hex); if (x != null) c.add(x); }
        if (c.isEmpty()) return img;
        int w = img.width(), h = img.height(), n = w * h;
        byte[] s = img.data(), d = s.clone();
        if (!backgroundOnly) {
            for (int p = 0; p < n; p++) if (near(s, p, c, limit)) d[p * 4 + 3] = 0;
            return new RawImage(w, h, d);
        }
        boolean[] seen = new boolean[n];
        int[] queue = new int[n];
        int tail = 0;
        for (int x = 0; x < w; x++) { tail = push(s, x, c, limit, seen, queue, tail); tail = push(s, (h - 1) * w + x, c, limit, seen, queue, tail); }
        for (int y = 0; y < h; y++) { tail = push(s, y * w, c, limit, seen, queue, tail); tail = push(s, y * w + w - 1, c, limit, seen, queue, tail); }
        for (int head = 0; head < tail; head++) {
            int p = queue[head], x = p % w;
            if (near(s, p, c, limit)) d[p * 4 + 3] = 0;
            if (x > 0) tail = push(s, p - 1, c, limit, seen, queue, tail);
            if (x < w - 1) tail = push(s, p + 1, c, limit, seen, queue, tail);
            if (p >= w) tail = push(s, p - w, c, limit, seen, queue, tail);
            if (p < n - w) tail = push(s, p + w, c, limit, seen, queue, tail);
        }
        return new RawImage(w, h, d);
    }

    private static int push(byte[] s, int p, List<RGB> c, double limit, boolean[] seen, int[] queue, int tail) {
        if (seen[p]) return tail;
        seen[p] = true;
        if ((s[p * 4 + 3] & 0xff) < 128 || near(s, p, c, limit)) queue[tail++] = p;
        return tail;
    }

    /** Every pixel within tolerance of fromHex recolored to toHex, its alpha kept. */
    public static RawImage replace(RawImage img, String fromHex, String toHex, double limit) {
        RGB from = Color.parseHex(fromHex), to = Color.parseHex(toHex);
        if (from == null || to == null) return img;
        byte[] d = img.data().clone();
        for (int p = 0; p < img.width() * img.height(); p++)
            if (near(img.data(), p, from, limit)) { d[p * 4] = (byte) to.r(); d[p * 4 + 1] = (byte) to.g(); d[p * 4 + 2] = (byte) to.b(); }
        return new RawImage(img.width(), img.height(), d);
    }

    /**
     * What an image's old clean-up settings and transparent keys stand for as effects, labelled FROM_PROJECT; empty
     * when they are all off. In the pipeline's order: the keys cleared the loaded pixels, then Local contrast, Noise
     * reduction, Sharpen and Flatten shading ran on them.
     */
    public static List<Effect> fromSettings(Cleanup c) {
        List<Effect> out = new ArrayList<>();
        // One step for all the keys: Background only flooded across every key together.
        if (!c.transparent().isEmpty()) out.add(Effect.transparent(c.transparent(), KEY_TOLERANCE, c.backgroundOnly()));
        if (c.contrast() > 0) out.add(Effect.contrast(c.contrast()));
        if (c.noise() > 0) out.add(Effect.noise(c.noise(), c.noiseMethod()));
        if (c.sharpen() > 0) out.add(Effect.sharpen(c.sharpen()));
        if (c.regions() > 0) out.add(Effect.flatten(c.regions()));
        return out.stream().map(e -> e.labelled(FROM_PROJECT)).toList();
    }

    /** c with the settings fromSettings turns into effects back at their defaults; Background only too. */
    public static Cleanup withoutEffectSettings(Cleanup c) {
        Cleanup d = Types.DEFAULT_CLEANUP;
        return new Cleanup(d.contrast(), d.noise(), d.noiseMethod(), d.sharpen(), d.regions(), c.smoothing(), c.straighten(), c.detail(),
                c.lineWidth(), List.of(), d.backgroundOnly());
    }
}
