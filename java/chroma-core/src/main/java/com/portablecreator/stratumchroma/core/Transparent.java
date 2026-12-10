package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.core.Types.RawImage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.portablecreator.stratumchroma.core.Color.rgbToLab;

/** Port of src/core/transparent.ts: transparent colors (#38) and Background only (#55). */
public final class Transparent {
    private Transparent() {}

    /** How far (≈ ΔE) a key may be from the cluster it names. */
    public static final double TRANSPARENT_DE = 10;
    /** Share of the image's border a removed cluster must cover to count as background. */
    public static final double BORDER_SHARE = 0.1;

    private static float[] lab(RGB c) {
        float[] l = new float[3];
        rgbToLab(c.r(), c.g(), c.b(), l, 0);
        return l;
    }

    private static double sq(double x) { return x * x; }

    /** The clusters the keys name, in the order found (a Set there; its order is recorded). */
    public static Set<Integer> keyedClusters(List<RGB> colors, List<String> keys) {
        Set<Integer> out = new LinkedHashSet<>();
        float[] lab = new float[3];
        List<float[]> centers = colors.stream().map(Transparent::lab).toList();
        for (String hex : keys) {
            RGB c = Color.parseHex(hex);
            if (c == null) continue;
            rgbToLab(c.r(), c.g(), c.b(), lab, 0);
            int best = -1;
            double min = Double.POSITIVE_INFINITY;
            for (int i = 0; i < centers.size(); i++) {
                float[] k = centers.get(i);
                double d = sq((double) lab[0] - k[0]) + sq((double) lab[1] - k[1]) + sq((double) lab[2] - k[2]);
                if (d < min) { min = d; best = i; } // indexOf(Math.min(...)): the first
            }
            if (best < 0 || min > TRANSPARENT_DE * TRANSPARENT_DE) continue;
            String shown = Color.toHex(colors.get(best).r(), colors.get(best).g(), colors.get(best).b());
            for (int i = 0; i < colors.size(); i++)
                if (Color.toHex(colors.get(i).r(), colors.get(i).g(), colors.get(i).b()).equals(shown)) out.add(i);
        }
        return out;
    }

    /** Edge blends of a cleared color: off-screen clusters lying between a keyed cluster and another one. */
    public static List<Integer> blendsOfCleared(List<RGB> colors, Set<Integer> cleared, List<Integer> live) {
        List<float[]> lab = colors.stream().map(Transparent::lab).toList();
        List<Integer> out = new ArrayList<>();
        for (int c = 0; c < colors.size(); c++) {
            if (live.contains(c) || cleared.contains(c)) continue;
            boolean isBlend = false;
            for (int k : cleared) {
                for (int ji = 0; ji < lab.size() && !isBlend; ji++) {
                    if (ji == c || ji == k) continue;
                    float[] j = lab.get(ji), lk = lab.get(k), lc = lab.get(c);
                    double[] d = new double[3], v = new double[3];
                    for (int i = 0; i < 3; i++) { d[i] = (double) j[i] - lk[i]; v[i] = (double) lc[i] - lk[i]; }
                    double len2 = sq(d[0]) + sq(d[1]) + sq(d[2]);
                    if (len2 == 0) continue;
                    double t = (v[0] * d[0] + v[1] * d[1] + v[2] * d[2]) / len2;
                    if (t <= 0.05 || t >= 0.95) continue;
                    double off = sq(v[0] - t * d[0]) + sq(v[1] - t * d[1]) + sq(v[2] - t * d[2]);
                    isBlend = off <= TRANSPARENT_DE * TRANSPARENT_DE;
                }
                if (isBlend) break;
            }
            if (isBlend) out.add(c);
        }
        return out;
    }

    public static RawImage clearClusters(RawImage src, List<RGB> colors, Set<Integer> cleared) {
        return clearClusters(src, colors, cleared, false, List.of());
    }

    /**
     * The image with every pixel of the keyed clusters made clear; with backgroundOnly (#55) only those
     * connected to the border through keyed pixels, near-key pixels, clear ones and removed background
     * clusters (through, at least BORDER_SHARE of the border).
     */
    public static RawImage clearClusters(RawImage src, List<RGB> colors, Set<Integer> cleared, boolean backgroundOnly, List<Integer> through) {
        byte[] index = Quantize.assignToPalette(src.data(), colors);
        byte[] data = src.data().clone();
        int n = index.length;
        if (!backgroundOnly) {
            for (int p = 0; p < n; p++) if (cleared.contains(index[p] & 0xff)) data[p * 4 + 3] = 0;
            return new RawImage(src.width(), src.height(), data);
        }
        int w = src.width(), h = src.height();
        Map<Integer, Integer> onBorder = new HashMap<>();
        for (int p = 0; p < n; p++) {
            int x = p % w;
            if (x == 0 || x == w - 1 || p < w || p >= n - w) onBorder.merge(index[p] & 0xff, 1, Integer::sum);
        }
        int borderN = 2 * (w + h) - 4;
        List<Integer> bgThrough = through.stream().filter(c -> onBorder.getOrDefault(c, 0) >= borderN * BORDER_SHARE).toList();
        List<float[]> keyLab = cleared.stream().map(c -> lab(colors.get(c))).toList();
        float[] lab = new float[3];
        byte[] s = src.data();
        byte[] seen = new byte[n];
        int[] queue = new int[n];
        int tail = 0;
        java.util.function.IntPredicate passable = p -> {
            if (cleared.contains(index[p] & 0xff) || bgThrough.contains(index[p] & 0xff) || (s[p * 4 + 3] & 0xff) < 128) return true;
            rgbToLab(s[p * 4] & 0xff, s[p * 4 + 1] & 0xff, s[p * 4 + 2] & 0xff, lab, 0);
            for (float[] k : keyLab)
                if (sq((double) lab[0] - k[0]) + sq((double) lab[1] - k[1]) + sq((double) lab[2] - k[2]) <= TRANSPARENT_DE * TRANSPARENT_DE) return true;
            return false;
        };
        int[] edge = new int[2 * (w + h)];
        int e = 0;
        for (int x = 0; x < w; x++) { edge[e++] = x; edge[e++] = (h - 1) * w + x; }
        for (int y = 0; y < h; y++) { edge[e++] = y * w; edge[e++] = y * w + w - 1; }
        for (int i = 0; i < e; i++) tail = push(edge[i], seen, queue, tail, passable);
        for (int head = 0; head < tail; head++) {
            int p = queue[head], x = p % w;
            if (cleared.contains(index[p] & 0xff)) data[p * 4 + 3] = 0;
            if (x > 0) tail = push(p - 1, seen, queue, tail, passable);
            if (x < w - 1) tail = push(p + 1, seen, queue, tail, passable);
            if (p >= w) tail = push(p - w, seen, queue, tail, passable);
            if (p < n - w) tail = push(p + w, seen, queue, tail, passable);
        }
        return new RawImage(w, h, data);
    }

    private static int push(int p, byte[] seen, int[] queue, int tail, java.util.function.IntPredicate passable) {
        if (seen[p] != 0) return tail;
        seen[p] = 1;
        if (passable.test(p)) queue[tail++] = p;
        return tail;
    }

    private static final Cache<String, RawImage> CACHE = new Cache<>();

    /** clearClusters, remembered for the image's last palettes and key sets; no keys is the image itself. */
    public static RawImage clearKeysCached(RawImage src, List<RGB> colors, List<String> keys, boolean backgroundOnly, List<Integer> through) {
        Set<Integer> cleared = keyedClusters(colors, keys);
        if (cleared.isEmpty()) return src;
        // As there: [...set].sort() sorts numbers as strings.
        String id = colors.stream().map(c -> c.r() + "," + c.g() + "," + c.b()).collect(Collectors.joining(";")) + "|"
                + cleared.stream().map(String::valueOf).sorted().collect(Collectors.joining(","))
                + (backgroundOnly ? "|bg" + through.stream().map(String::valueOf).sorted().collect(Collectors.joining(",")) : "");
        return CACHE.recent(src, id, () -> clearClusters(src, colors, cleared, backgroundOnly, through));
    }
}
