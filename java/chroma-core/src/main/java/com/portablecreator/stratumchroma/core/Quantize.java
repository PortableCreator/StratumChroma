package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RGB;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

import static com.portablecreator.stratumchroma.core.Color.labDist2;
import static com.portablecreator.stratumchroma.core.Color.rgbToLab;
import static com.portablecreator.stratumchroma.core.Types.NO_MATERIAL;

/**
 * Port of src/core/quantize.ts: color reduction in CIELAB, k-means from a deterministic split start,
 * then the boundary clean-up (smoothLabels) and the repaint of removed colors. Float32Array buffers are
 * float[] with every store rounded through (float); sums the source keeps in plain numbers are double.
 */
public final class Quantize {
    private Quantize() {}

    static final int ALPHA_CUTOFF = 128, MAX_SAMPLES = 24000, MAX_ITERATIONS = 24;
    /** A color holding less than this share of the samples wastes a filament. */
    static final double STARVED = 0.002;

    /** mulberry32: deterministic PRNG so the same image and settings give the same palette. */
    static java.util.function.DoubleSupplier mulberry32(int seed) {
        int[] a = {seed};
        return () -> {
            a[0] = a[0] + 0x6d2b79f5;
            int t = a[0];
            t = (t ^ (t >>> 15)) * (t | 1);
            t ^= t + (t ^ (t >>> 7)) * (t | 61);
            return Integer.toUnsignedLong(t ^ (t >>> 14)) / 4294967296.0;
        };
    }

    public record QuantizeInput(List<byte[]> faces, int k, double mergeDE, Integer seed) {
        public QuantizeInput(List<byte[]> faces, int k, double mergeDE) { this(faces, k, mergeDE, null); }
    }

    /** colors: k centers as RGB; indices: one map per face (255 = no material); counts: pixels per entry. */
    public record QuantizeOutput(List<RGB> colors, List<byte[]> indices, List<Integer> counts) {}

    /** A Lab subsample of all opaque pixels across every face. */
    static float[] sampleLab(List<byte[]> faces, java.util.function.DoubleSupplier rnd) {
        int opaque = 0;
        for (byte[] f : faces) for (int i = 3; i < f.length; i += 4) if ((f[i] & 0xff) >= ALPHA_CUTOFF) opaque++;
        if (opaque == 0) return new float[0];
        int take = Math.min(opaque, MAX_SAMPLES);
        double keep = (double) take / opaque;
        float[] out = new float[take * 3];
        int n = 0;
        for (byte[] f : faces)
            for (int i = 0; i < f.length; i += 4) {
                if ((f[i + 3] & 0xff) < ALPHA_CUTOFF) continue;
                if (n < take && (keep >= 1 || rnd.getAsDouble() < keep)) {
                    rgbToLab(f[i] & 0xff, f[i + 1] & 0xff, f[i + 2] & 0xff, out, n * 3);
                    n++;
                }
            }
        return n == take ? out : Arrays.copyOf(out, n * 3);
    }

    private record Box(int[] idx, double[] mean, double sse, int axis) {}

    private static Box box(float[] samples, int[] idx) {
        double[] mean = new double[3], v = new double[3];
        for (int i : idx) for (int c = 0; c < 3; c++) mean[c] += samples[i * 3 + c] / (double) idx.length;
        for (int i : idx) for (int c = 0; c < 3; c++) { double d = samples[i * 3 + c] - mean[c]; v[c] += d * d; }
        double max = Math.max(v[0], Math.max(v[1], v[2]));
        int axis = v[0] == max ? 0 : v[1] == max ? 1 : 2; // indexOf: the first
        return new Box(idx, mean, v[0] + v[1] + v[2], axis);
    }

    /** Deterministic start: split the samples into k boxes along the widest Lab axis at the Otsu cut. */
    static float[] splitCenters(float[] samples, int k) {
        List<Box> boxes = new ArrayList<>();
        int[] all = new int[samples.length / 3];
        for (int i = 0; i < all.length; i++) all[i] = i;
        boxes.add(box(samples, all));
        while (boxes.size() < k) {
            int at = -1;
            for (int b = 0; b < boxes.size(); b++)
                if (boxes.get(b).idx().length > 1 && (at < 0 || boxes.get(b).sse() > boxes.get(at).sse())) at = b;
            if (at < 0 || boxes.get(at).sse() <= 0) break;
            int[] idx = boxes.get(at).idx();
            int axis = boxes.get(at).axis();
            double[] v = new double[idx.length];
            for (int j = 0; j < idx.length; j++) v[j] = samples[idx[j] * 3 + axis];
            Arrays.sort(v);
            double total = 0;
            for (double x : v) total += x;
            double left = 0, cut = v[0], best = -1;
            for (int j = 0; j < v.length - 1; j++) {
                left += v[j];
                if (v[j] == v[j + 1]) continue;
                double nl = j + 1, nr = v.length - nl, m = left / nl - (total - left) / nr;
                double score = nl * nr * (m * m);
                if (score > best) { best = score; cut = (v[j] + v[j + 1]) / 2; }
            }
            double c = cut;
            int[] lo = Arrays.stream(idx).filter(i -> samples[i * 3 + axis] < c).toArray();
            int[] hi = Arrays.stream(idx).filter(i -> samples[i * 3 + axis] >= c).toArray();
            if (lo.length == 0 || hi.length == 0) break;
            boxes.set(at, box(samples, lo));
            boxes.add(at + 1, box(samples, hi));
        }
        float[] centers = new float[k * 3];
        for (int c = 0; c < k; c++) {
            double[] m = boxes.get(Math.min(c, boxes.size() - 1)).mean();
            for (int j = 0; j < 3; j++) centers[c * 3 + j] = (float) m[j];
        }
        return centers;
    }

    /** Move a color that holds almost no samples to the sample furthest from every center, and settle again. */
    static void feedStarved(float[] samples, float[] centers, int k) {
        int n = samples.length / 3;
        int[] hits = new int[k];
        for (int round = 0; round < k; round++) {
            Arrays.fill(hits, 0);
            int worst = 0;
            double worstD = -1;
            for (int i = 0; i < n; i++) {
                int best = 0;
                double bestD = Double.POSITIVE_INFINITY;
                for (int c = 0; c < k; c++) {
                    double d = labDist2(samples, i * 3, centers, c * 3);
                    if (d < bestD) { bestD = d; best = c; }
                }
                hits[best]++;
                if (bestD > worstD) { worstD = bestD; worst = i; }
            }
            int starved = -1;
            for (int c = 0; c < k; c++) if (hits[c] < n * STARVED && (starved < 0 || hits[c] < hits[starved])) starved = c;
            if (starved < 0) return;
            System.arraycopy(samples, worst * 3, centers, starved * 3, 3);
            lloyd(samples, centers, k);
        }
    }

    static void lloyd(float[] samples, float[] centers, int k) {
        int n = samples.length / 3;
        if (n == 0) return;
        double[] sums = new double[k * 3];
        int[] hits = new int[k], assign = new int[n];
        Arrays.fill(assign, -1);
        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            Arrays.fill(sums, 0);
            Arrays.fill(hits, 0);
            int moved = 0;
            for (int i = 0; i < n; i++) {
                int best = 0;
                double bestD = Double.POSITIVE_INFINITY;
                for (int c = 0; c < k; c++) {
                    double d = labDist2(samples, i * 3, centers, c * 3);
                    if (d < bestD) { bestD = d; best = c; }
                }
                if (assign[i] != best) { assign[i] = best; moved++; }
                sums[best * 3] += samples[i * 3];
                sums[best * 3 + 1] += samples[i * 3 + 1];
                sums[best * 3 + 2] += samples[i * 3 + 2];
                hits[best]++;
            }
            for (int c = 0; c < k; c++) {
                if (hits[c] == 0) {
                    // Re-seed a dead cluster onto the sample furthest from its center.
                    int worst = 0;
                    double worstD = -1;
                    for (int i = 0; i < n; i++) {
                        double d = labDist2(samples, i * 3, centers, assign[i] * 3);
                        if (d > worstD) { worstD = d; worst = i; }
                    }
                    System.arraycopy(samples, worst * 3, centers, c * 3, 3);
                    continue;
                }
                centers[c * 3] = (float) (sums[c * 3] / hits[c]);
                centers[c * 3 + 1] = (float) (sums[c * 3 + 1] / hits[c]);
                centers[c * 3 + 2] = (float) (sums[c * 3 + 2] / hits[c]);
            }
            if (moved == 0) break;
        }
    }

    public static QuantizeOutput quantize(QuantizeInput input) {
        int kMax = Math.max(2, Math.min(16, input.k()));
        java.util.function.DoubleSupplier rnd = mulberry32(input.seed() != null ? input.seed() : 0x5eed);
        float[] samples = sampleLab(input.faces(), rnd);
        if (samples.length == 0) {
            List<byte[]> idx = new ArrayList<>();
            for (byte[] f : input.faces()) { byte[] m = new byte[f.length / 4]; Arrays.fill(m, (byte) NO_MATERIAL); idx.add(m); }
            return new QuantizeOutput(List.of(), idx, List.of());
        }
        float[] centers = splitCenters(samples, kMax);
        int k = kMax;
        lloyd(samples, centers, k);
        feedStarved(samples, centers, k);
        for (;;) {
            int drop = -1;
            double closest = input.mergeDE() * input.mergeDE();
            for (int i = 0; i < k; i++)
                for (int j = i + 1; j < k; j++) {
                    double d = labDist2(centers, i * 3, centers, j * 3);
                    if (d < closest) { closest = d; drop = j; }
                }
            if (drop < 0 || k <= 2) break;
            float[] next = new float[(k - 1) * 3];
            System.arraycopy(centers, 0, next, 0, drop * 3);
            System.arraycopy(centers, drop * 3 + 3, next, drop * 3, (k - 1 - drop) * 3);
            centers = next;
            k--;
            lloyd(samples, centers, k);
        }
        List<RGB> colors = new ArrayList<>();
        for (int c = 0; c < k; c++) colors.add(Color.labToRgb(centers[c * 3], centers[c * 3 + 1], centers[c * 3 + 2]));
        int[] counts = new int[k];
        List<byte[]> indices = new ArrayList<>();
        for (byte[] f : input.faces()) indices.add(nearest(f, centers, k, counts));
        List<Integer> countList = new ArrayList<>();
        for (int c : counts) countList.add(c);
        return new QuantizeOutput(colors, indices, countList);
    }

    /** Index each pixel to its nearest center in Lab; alpha under the cutoff is a hole. */
    static byte[] nearest(byte[] f, float[] centers, int k, int[] counts) {
        byte[] idx = new byte[f.length / 4];
        float[] px = new float[3];
        Map<Integer, Integer> memo = new HashMap<>();
        for (int p = 0, i = 0; i < f.length; i += 4, p++) {
            if ((f[i + 3] & 0xff) < ALPHA_CUTOFF) { idx[p] = (byte) NO_MATERIAL; continue; }
            int key = ((f[i] & 0xff) << 16) | ((f[i + 1] & 0xff) << 8) | (f[i + 2] & 0xff);
            Integer best = memo.get(key);
            if (best == null) {
                rgbToLab(f[i] & 0xff, f[i + 1] & 0xff, f[i + 2] & 0xff, px, 0);
                int b = 0;
                double bestD = Double.POSITIVE_INFINITY;
                for (int c = 0; c < k; c++) {
                    double d = labDist2(px, 0, centers, c * 3);
                    if (d < bestD) { bestD = d; b = c; }
                }
                memo.put(key, best = b);
            }
            idx[p] = (byte) (int) best;
            if (counts != null) counts[best]++;
        }
        return idx;
    }

    /** Index a face against an existing palette: the full-resolution preview reuses the mesh grid's palette. */
    public static byte[] assignToPalette(byte[] f, List<RGB> colors) {
        return nearest(f, centersOf(colors), colors.size(), null);
    }

    static float[] centersOf(List<RGB> colors) {
        float[] centers = new float[colors.size() * 3];
        for (int i = 0; i < colors.size(); i++) rgbToLab(colors.get(i).r(), colors.get(i).g(), colors.get(i).b(), centers, i * 3);
        return centers;
    }

    /** Cost of disagreeing with the whole neighbourhood at Edge smoothing 50, in squared Lab distance (≈ ΔE 12). */
    static final double SMOOTH_BETA = 144;
    static final int SMOOTH_PASSES = 3;
    /** Bands narrower than this many source pixels may be blends (dropThinBands). */
    static final int THIN_SOURCE_PX = 2;
    /** The most grid cells per source pixel the boundary clean-up works at (#85). */
    static final double SMOOTH_MAX_SCALE = 4;
    /** How close (≈ ΔE) a thin band's color must lie to the mix of two solid neighbours. */
    public static final double BLEND_DE = 10;
    static final double BLEED_L = 6, BLEED_AB = 30;
    /** A color with at least this share of its cells in thin bands is a rim color. */
    static final double RIM_SHARE = 0.8;

    /** Squared Lab distance from each distinct pixel color to every center (a Float32Array per color there). */
    static IntFunction<float[]> costTable(byte[] f, float[] centers, int k) {
        float[] lab = new float[3];
        Map<Integer, float[]> memo = new HashMap<>();
        return p -> {
            int i = p * 4, key = ((f[i] & 0xff) << 16) | ((f[i + 1] & 0xff) << 8) | (f[i + 2] & 0xff);
            float[] d = memo.get(key);
            if (d == null) {
                rgbToLab(f[i] & 0xff, f[i + 1] & 0xff, f[i + 2] & 0xff, lab, 0);
                d = new float[k];
                for (int c = 0; c < k; c++) d[c] = (float) labDist2(lab, 0, centers, c * 3);
                memo.put(key, d);
            }
            return d;
        };
    }

    /**
     * Clean boundaries after nearest-color assignment: drop thin blend bands, then a Potts relabel (ICM)
     * whose strength is Settings.smoothing (0 off, 50 = SMOOTH_BETA over one source pixel, 100 = 4x over three).
     */
    public static void smoothLabels(byte[] index, byte[] f, int width, int height, List<RGB> colors, double scale, double strength) {
        int k = colors.size();
        if (k < 2 || strength <= 0) return;
        scale = Math.min(scale, SMOOTH_MAX_SCALE);
        double t = Math.min(100, strength) / 50, beta = SMOOTH_BETA * t * t;
        float[] centers = centersOf(colors);
        IntFunction<float[]> cost = costTable(f, centers, k);
        byte[] fixed = dropThinBands(index, f, width, height, centers, cost, (int) Js.round(scale * THIN_SOURCE_PX));
        int r = (int) Math.max(1, Js.round(scale * (t <= 1 ? 1 : 1 + 2 * (t - 1))));
        int[] count = new int[k];
        for (int pass = 0; pass < SMOOTH_PASSES; pass++) {
            int changed = 0;
            for (int y = 0; y < height; y++) {
                int y0 = Math.max(0, y - r), y1 = Math.min(height - 1, y + r);
                Arrays.fill(count, 0);
                int total = 0;
                for (int x = 0; x <= Math.min(width - 1, r); x++) total += add(index, count, k, width, x, y0, y1, 1);
                for (int x = 0; x < width; x++) {
                    int p = y * width + x, own = index[p] & 0xff;
                    if (own < k && fixed[p] == 0 && count[own] < total) {
                        float[] d = cost.apply(p);
                        int best = own;
                        double bestE = d[own] + (beta * (total - count[own])) / total;
                        for (int c = 0; c < k; c++) {
                            if (count[c] == 0 || c == own) continue;
                            double e = d[c] + (beta * (total - count[c])) / total;
                            if (e < bestE) { bestE = e; best = c; }
                        }
                        if (best != own) {
                            index[p] = (byte) best;
                            count[own]--;
                            count[best]++;
                            changed++;
                        }
                    }
                    if (x - r >= 0) total += add(index, count, k, width, x - r, y0, y1, -1);
                    if (x + r + 1 < width) total += add(index, count, k, width, x + r + 1, y0, y1, 1);
                }
            }
            if (changed == 0) break;
        }
    }

    private static int add(byte[] index, int[] count, int k, int width, int x, int y0, int y1, int sign) {
        int n = 0;
        for (int y = y0; y <= y1; y++) {
            int l = index[y * width + x] & 0xff;
            if (l < k) { count[l] += sign; n += sign; }
        }
        return n;
    }

    /** Squared Lab distance from p to the segment between centers a and b. */
    public static double blendDist2(float[] p, float[] c, int a, int b) {
        double ax = c[a * 3], ay = c[a * 3 + 1], az = c[a * 3 + 2];
        double ux = c[b * 3] - ax, uy = c[b * 3 + 1] - ay, uz = c[b * 3 + 2] - az;
        double len2 = ux * ux + uy * uy + uz * uz;
        double t = len2 > 0 ? Math.max(0, Math.min(1, ((p[0] - ax) * ux + (p[1] - ay) * uy + (p[2] - az) * uz) / len2)) : 0;
        double dx = p[0] - ax - t * ux, dy = p[1] - ay - t * uy, dz = p[2] - az - t * uz;
        return dx * dx + dy * dy + dz * dz;
    }

    /** JPEG chroma bleed: the side whose lightness p kept, or -1. */
    static int chromaBleedSide(float[] p, float[] c, int a, int b) {
        for (int[] so : new int[][]{{a, b}, {b, a}}) {
            int s = so[0], o = so[1];
            if (Math.abs((double) p[0] - c[s * 3]) > BLEED_L) continue;
            double ax = c[s * 3 + 1], ay = c[s * 3 + 2], ux = c[o * 3 + 1] - ax, uy = c[o * 3 + 2] - ay;
            double len2 = ux * ux + uy * uy;
            if (len2 < BLEED_AB * BLEED_AB) continue;
            double t = Math.max(0, Math.min(1, ((p[1] - ax) * ux + (p[2] - ay) * uy) / len2));
            double dx = p[1] - ax - t * ux, dy = p[2] - ay - t * uy;
            if (dx * dx + dy * dy < BLEND_DE * BLEND_DE) return s;
        }
        return -1;
    }

    /** Morphological opening by an s x s square, limited to blends; returns 1 per cell taken off a rim color. */
    static byte[] dropThinBands(byte[] index, byte[] f, int width, int height, float[] centers, IntFunction<float[]> cost, int s) {
        int n = width * height;
        if (s < 2) return new byte[n];
        int[] run = new int[n]; // Uint16Array: values stay <= s
        for (int y = 0; y < height; y++)
            for (int x = width - 1; x >= 0; x--) {
                int p = y * width + x;
                run[p] = x < width - 1 && index[p + 1] == index[p] ? Math.min(s, run[p + 1] + 1) : 1;
            }
        int[] down = new int[n];
        for (int y = height - 1; y >= 0; y--)
            for (int x = 0; x < width; x++) {
                int p = y * width + x;
                if (run[p] < s || (index[p] & 0xff) == NO_MATERIAL) continue;
                down[p] = y < height - 1 && index[p + width] == index[p] ? Math.min(s, down[p + width] + 1) : 1;
            }
        byte[] across = new byte[n];
        for (int y = 0; y < height; y++)
            for (int x = 0, last = -s; x < width; x++) {
                if (down[y * width + x] >= s) last = x;
                if (x - last < s) across[y * width + x] = 1;
            }
        List<Integer> thin = new ArrayList<>();
        for (int x = 0; x < width; x++)
            for (int y = 0, last = -s; y < height; y++) {
                int p = y * width + x;
                if (across[p] != 0) last = y;
                if (y - last >= s && (index[p] & 0xff) != NO_MATERIAL) thin.add(p);
            }
        byte[] solid = new byte[n];
        Arrays.fill(solid, (byte) 1);
        for (int p : thin) solid[p] = 0;
        Map<Integer, Integer> next = new LinkedHashMap<>();
        List<Integer> near = new ArrayList<>();
        float[] lab = new float[3];
        double blend2 = BLEND_DE * BLEND_DE;
        Map<Long, Integer> memo = new HashMap<>();
        for (int p : thin) {
            int x = p % width, y = p / width;
            near.clear();
            for (int yy = Math.max(0, y - 2 * s); yy <= Math.min(height - 1, y + 2 * s); yy++)
                for (int xx = Math.max(0, x - 2 * s); xx <= Math.min(width - 1, x + 2 * s); xx++) {
                    int q = yy * width + xx, l = index[q] & 0xff;
                    if (solid[q] != 0 && l != NO_MATERIAL && l != (index[p] & 0xff) && !near.contains(l)) near.add(l);
                }
            if (near.size() < 2) continue;
            near.sort(null);
            int i4 = p * 4, mask = 0;
            for (int l : near) mask |= 1 << l;
            long key = (long) (((f[i4] & 0xff) << 16) | ((f[i4 + 1] & 0xff) << 8) | (f[i4 + 2] & 0xff)) * 65536 + mask;
            Integer to = memo.get(key);
            if (to == null) {
                to = relabel(p, near, f, lab, centers, cost, blend2);
                memo.put(key, to);
            }
            if (to >= 0) next.put(p, to);
        }
        int[] total = new int[256], rims = new int[256];
        for (int p = 0; p < n; p++) total[index[p] & 0xff]++;
        for (int p : thin) rims[index[p] & 0xff]++;
        byte[] fixed = new byte[n];
        for (Map.Entry<Integer, Integer> e : next.entrySet()) {
            int p = e.getKey(), l = index[p] & 0xff;
            if (rims[l] >= total[l] * RIM_SHARE) fixed[p] = 1;
            index[p] = (byte) (int) e.getValue();
        }
        return fixed;
    }

    private static int relabel(int p, List<Integer> near, byte[] f, float[] lab, float[] centers, IntFunction<float[]> cost, double blend2) {
        rgbToLab(f[p * 4] & 0xff, f[p * 4 + 1] & 0xff, f[p * 4 + 2] & 0xff, lab, 0);
        int side = -1;
        for (int i = 0; i < near.size() && side < 0; i++)
            for (int j = i + 1; j < near.size() && side < 0; j++) side = chromaBleedSide(lab, centers, near.get(i), near.get(j));
        int pair = -1;
        double pairD = blend2;
        for (int i = 0; i < near.size() && side < 0; i++)
            for (int j = i + 1; j < near.size(); j++) {
                double dd = blendDist2(lab, centers, near.get(i), near.get(j));
                if (dd < pairD) { pairD = dd; pair = i * near.size() + j; }
            }
        if (side >= 0) return side;
        if (pair < 0) return -1;
        int a = near.get(pair / near.size()), b = near.get(pair % near.size());
        float[] d = cost.apply(p);
        return d[a] <= d[b] ? a : b;
    }

    /** The colors a removed one may be repainted with; null when nothing would change or the palette would empty. */
    public static List<Integer> survivingColors(Set<Integer> removed, List<Integer> counts) {
        List<Integer> keep = new ArrayList<>();
        for (int c = 0; c < counts.size(); c++) if (!removed.contains(c) && counts.get(c) > 0) keep.add(c);
        if (keep.isEmpty()) return null;
        for (int c : removed) if (c >= 0 && c < counts.size() && counts.get(c) > 0) return keep;
        return null;
    }

    public static void reassignRemoved(byte[] index, byte[] f, int width, List<RGB> colors, Set<Integer> removed, List<Integer> keep) {
        reassignRemoved(index, f, width, colors, removed, keep, null, removed);
    }

    /** Repaint each area of removed pixels with the kept colors that border it (#38, #53). */
    public static void reassignRemoved(byte[] index, byte[] f, int width, List<RGB> colors, Set<Integer> removed, List<Integer> keep, byte[] keyed, Set<Integer> chosen) {
        float[] centers = centersOf(colors);
        Set<Integer> kept = new java.util.HashSet<>(keep);
        int everywhere = 0;
        for (int c : keep) everywhere |= 1 << c;
        float[] px = new float[3], mean = new float[3];
        double blend2 = BLEND_DE * BLEND_DE;
        Map<Long, Integer> memo = new HashMap<>();
        byte[] seen = new byte[index.length];
        List<Integer> area = new ArrayList<>();
        for (int start = 0; start < index.length; start++) {
            if (seen[start] != 0 || !removed.contains(index[start] & 0xff)) continue;
            area.clear();
            area.add(start);
            seen[start] = 1;
            int mask = 0, solid = 0, holes = 0;
            boolean own = chosen.contains(index[start] & 0xff);
            for (int n = 0; n < area.size(); n++) {
                int p = area.get(n), x = p % width;
                for (int q : new int[]{x > 0 ? p - 1 : -1, x < width - 1 ? p + 1 : -1, p - width, p + width}) {
                    if (q < 0 || q >= index.length || seen[q] == 1) continue;
                    int l = index[q] & 0xff;
                    if (removed.contains(l)) {
                        seen[q] = 1;
                        area.add(q);
                        own |= chosen.contains(l);
                    } else if (kept.contains(l)) {
                        mask |= 1 << l;
                        solid++;
                    } else if (keyed != null && keyed[q] != 0) holes++;
                }
            }
            if (own && holes > solid) {
                for (int p : area) index[p] = (byte) NO_MATERIAL;
                continue;
            }
            if (mask == 0) mask = everywhere;
            List<Integer> near = new ArrayList<>();
            for (int c = 0; c < colors.size(); c++) if ((mask & (1 << c)) != 0) near.add(c);
            Arrays.fill(mean, 0);
            for (int p : area) {
                rgbToLab(f[p * 4] & 0xff, f[p * 4 + 1] & 0xff, f[p * 4 + 2] & 0xff, px, 0);
                // A Float32Array accumulator: each += rounds to float.
                mean[0] = (float) (mean[0] + px[0] / (double) area.size());
                mean[1] = (float) (mean[1] + px[1] / (double) area.size());
                mean[2] = (float) (mean[2] + px[2] / (double) area.size());
            }
            int whole = nearestOf(near, mean, centers);
            for (int p : area) {
                int i = p * 4;
                long key = (long) (((f[i] & 0xff) << 16) | ((f[i + 1] & 0xff) << 8) | (f[i + 2] & 0xff)) * 65536 + mask;
                Integer blend = memo.get(key);
                if (blend == null) {
                    rgbToLab(f[i] & 0xff, f[i + 1] & 0xff, f[i + 2] & 0xff, px, 0);
                    boolean mixed = false;
                    for (int a = 0; a < near.size() && !mixed; a++)
                        for (int b = a + 1; b < near.size() && !mixed; b++) mixed = blendDist2(px, centers, near.get(a), near.get(b)) < blend2;
                    blend = mixed ? nearestOf(near, px, centers) : -1;
                    memo.put(key, blend);
                }
                index[p] = (byte) (blend >= 0 ? blend : whole);
            }
        }
    }

    /** near.reduce(...) with no initial value: starts from near[0]; a later one wins only when strictly nearer. */
    private static int nearestOf(List<Integer> near, float[] lab, float[] centers) {
        int best = near.get(0);
        for (int i = 1; i < near.size(); i++) {
            int c = near.get(i);
            if (labDist2(lab, 0, centers, c * 3) < labDist2(lab, 0, centers, best * 3)) best = c;
        }
        return best;
    }

    /** Paint an index map back out as RGBA for the image preview. */
    public static byte[] renderIndexed(byte[] index, List<RGB> colors) {
        byte[] rgba = new byte[index.length * 4];
        for (int p = 0; p < index.length; p++) {
            int ci = index[p] & 0xff, o = p * 4;
            if (ci == NO_MATERIAL || ci >= colors.size()) continue;
            RGB c = colors.get(ci);
            rgba[o] = (byte) c.r();
            rgba[o + 1] = (byte) c.g();
            rgba[o + 2] = (byte) c.b();
            rgba[o + 3] = (byte) 255;
        }
        return rgba;
    }
}
