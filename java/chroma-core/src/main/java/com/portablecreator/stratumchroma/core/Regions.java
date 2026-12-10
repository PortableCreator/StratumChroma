package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.portablecreator.stratumchroma.core.Color.rgbToLab;

/**
 * Port of src/core/regions.ts: Flatten shading (#11). The image is grown into regions between its
 * Canny edges (#12), small and weak-edged regions merge, thin blend bands fold into the nearer side,
 * and each region is painted its interior mean (flat), with boundary cells kept as a mix of the two
 * sides (soft). Iteration orders are the source's (Maps and Sets in insertion order, stable sorts).
 */
public final class Regions {
    private Regions() {}

    static final int ALPHA_CUTOFF = 128;
    /** Regions smaller than this many source pixels are edge blends, not areas. */
    static final int MIN_AREA = 8;
    /** Contrast across an edge, as a share of de, that Canny starts at (its high threshold). */
    static final double EDGE_SHARE = 0.6;
    /** A shared boundary with less than this share on edges is no real edge: the regions merge. */
    static final double WEAK_EDGE_SHARE = 0.2;
    /** A region with less than this share of its cells inside is a band. */
    static final double THIN_INSIDE = 0.35;
    static final double BLEND_DE = 10;

    public record Flattened(RawImage flat, RawImage soft) {}

    /** Canny edge mask, 1 per edge pixel: a 3x3 blur, then Canny on each 8-bit Lab channel, OR'd. */
    static byte[] edgeMask(RawImage src, double de) {
        Mat rgb = Cv.rgbMat(src), blur = new Mat(), lab = new Mat(), e = new Mat();
        Mat all = Mat.zeros(src.height(), src.width(), CvType.CV_8UC1);
        List<Mat> chans = new ArrayList<>();
        try {
            Imgproc.GaussianBlur(rgb, blur, new Size(3, 3), 0);
            Imgproc.cvtColor(blur, lab, Imgproc.COLOR_RGB2Lab);
            Core.split(lab, chans);
            for (int i = 0; i < 3; i++) {
                double high = 3 * de * EDGE_SHARE * (i == 0 ? 2.55 : 1);
                Imgproc.Canny(chans.get(i), e, high / 2, high);
                Core.bitwise_or(all, e, all);
            }
            byte[] out = new byte[src.width() * src.height()];
            all.get(0, 0, out);
            for (int i = 0; i < out.length; i++) out[i] = (byte) (out[i] != 0 ? 1 : 0);
            return out;
        } finally {
            for (Mat m : new Mat[]{rgb, blur, lab, e, all}) m.release();
            chans.forEach(Mat::release);
        }
    }

    static double blendDist2(double[] p, double[] a, double[] b) {
        double u0 = b[0] - a[0], u1 = b[1] - a[1], u2 = b[2] - a[2];
        double len2 = u0 * u0 + u1 * u1 + u2 * u2;
        double t = len2 > 0 ? Math.max(0, Math.min(1, ((p[0] - a[0]) * u0 + (p[1] - a[1]) * u1 + (p[2] - a[2]) * u2) / len2)) : 0;
        return sq(p[0] - a[0] - t * u0) + sq(p[1] - a[1] - t * u1) + sq(p[2] - a[2] - t * u2);
    }

    private static double sq(double x) { return x * x; }

    private static final Cache<Double, Flattened> CACHE = new Cache<>();

    /** flattenRegions, remembered for the image's last thresholds. */
    public static Flattened flattenRegionsCached(RawImage src, double de) {
        return CACHE.recent(src, de, () -> flattenRegions(src, de));
    }

    private static int[] around(int p, int w) {
        int x = p % w;
        return new int[]{x > 0 ? p - 1 : -1, x < w - 1 ? p + 1 : -1, p - w, p + w};
    }

    public static Flattened flattenRegions(RawImage src, double de) {
        int w = src.width(), h = src.height(), n = w * h;
        byte[] px = src.data();
        float[] lab = new float[n * 3];
        for (int p = 0; p < n; p++) rgbToLab(px[p * 4] & 0xff, px[p * 4 + 1] & 0xff, px[p * 4 + 2] & 0xff, lab, p * 3);
        int[] label = new int[n];
        Arrays.fill(label, -1);
        List<Double> sumsL = new ArrayList<>();
        List<Integer> areaL = new ArrayList<>();
        int[] queue = new int[n];
        double de2 = de * de;
        byte[] edge = edgeMask(src, de);
        for (int seed = 0; seed < n; seed++) {
            if (label[seed] != -1) continue;
            if ((px[seed * 4 + 3] & 0xff) < ALPHA_CUTOFF) { label[seed] = -2; continue; }
            int r = areaL.size();
            double sL = lab[seed * 3], sA = lab[seed * 3 + 1], sB = lab[seed * 3 + 2];
            int count = 1;
            byte onEdge = edge[seed];
            label[seed] = r;
            int head = 0, tail = 0;
            queue[tail++] = seed;
            while (head < tail) {
                int p = queue[head++];
                for (int q : around(p, w)) {
                    if (q < 0 || q >= n || label[q] != -1 || (px[q * 4 + 3] & 0xff) < ALPHA_CUTOFF) continue;
                    double dL = lab[q * 3] - sL / count, dA = lab[q * 3 + 1] - sA / count, dB = lab[q * 3 + 2] - sB / count;
                    if (dL * dL + dA * dA + dB * dB >= de2 || edge[q] != onEdge) continue;
                    label[q] = r;
                    sL += lab[q * 3];
                    sA += lab[q * 3 + 1];
                    sB += lab[q * 3 + 2];
                    count++;
                    queue[tail++] = q;
                }
            }
            sumsL.add(sL); sumsL.add(sA); sumsL.add(sB);
            areaL.add(count);
        }
        int regions = areaL.size();
        double[] sums = new double[regions * 3];
        for (int i = 0; i < sums.length; i++) sums[i] = sumsL.get(i);
        int[] area = new int[regions];
        for (int i = 0; i < regions; i++) area[i] = areaL.get(i);
        int[] into = new int[regions];
        for (int r = 0; r < regions; r++) into[r] = r;
        Fold f = new Fold(into, sums, area);

        // Fold the small regions into the neighbour whose mean is closest, smallest first.
        int[] best = new int[regions];
        Arrays.fill(best, -1);
        double[] bestD = new double[regions];
        Arrays.fill(bestD, Double.POSITIVE_INFINITY);
        for (int p = 0; p < n; p++) {
            int r = label[p];
            if (r < 0 || area[r] >= MIN_AREA) continue;
            for (int q : around(p, w)) {
                if (q < 0 || q >= n) continue;
                int s = label[q];
                if (s < 0 || s == r) continue;
                double d = sq(f.mean(s, 0) - f.mean(r, 0)) + sq(f.mean(s, 1) - f.mean(r, 1)) + sq(f.mean(s, 2) - f.mean(r, 2));
                if (d < bestD[r]) { bestD[r] = d; best[r] = s; }
            }
        }
        List<Integer> small = new ArrayList<>();
        for (int r = 0; r < regions; r++) if (area[r] < MIN_AREA && best[r] >= 0) small.add(r);
        small.sort(Comparator.comparingInt(r -> area[r]));
        for (int r : small) {
            int to = f.find(best[r]);
            if (to == r) continue;
            into[r] = to;
            f.absorb(to, r);
        }

        // Merge neighbours with no edge between them.
        Map<Long, Integer> pairSum = new LinkedHashMap<>();
        Map<Long, Integer> pairCount = new HashMap<>();
        for (int p = 0; p < n; p++) {
            if (label[p] < 0) continue;
            int r = f.find(label[p]), x = p % w;
            for (int q : new int[]{x < w - 1 ? p + 1 : -1, p + w < n ? p + w : -1}) {
                if (q < 0 || label[q] < 0) continue;
                int s = f.find(label[q]);
                if (s == r) continue;
                long key = r < s ? (long) r * regions + s : (long) s * regions + r;
                pairSum.merge(key, edge[p] | edge[q], Integer::sum);
                pairCount.merge(key, 1, Integer::sum);
            }
        }
        record Weak(long key, double onEdges) {}
        List<Weak> weak = new ArrayList<>();
        for (Map.Entry<Long, Integer> e : pairSum.entrySet()) {
            double onEdges = (double) e.getValue() / pairCount.get(e.getKey());
            if (onEdges < WEAK_EDGE_SHARE) weak.add(new Weak(e.getKey(), onEdges));
        }
        weak.sort(Comparator.comparingDouble(Weak::onEdges));
        for (Weak wk : weak) {
            int r = f.find((int) Math.floorDiv(wk.key(), regions)), s = f.find((int) (wk.key() % regions));
            if (r == s) continue;
            double gap = 0;
            for (int c = 0; c < 3; c++) gap += sq(f.mean(r, c) - f.mean(s, c));
            if (gap >= 16 * de2) continue;
            int big = area[r] >= area[s] ? r : s, other = area[r] >= area[s] ? s : r;
            into[other] = big;
            f.absorb(big, other);
        }

        // A thin region that is a mix of two it touches (or within de of one) joins the nearer side.
        int[] insideCount = new int[regions];
        Map<Integer, Set<Integer>> touches = new LinkedHashMap<>();
        for (int p = 0; p < n; p++) {
            if (label[p] < 0) continue;
            int r = f.find(label[p]);
            boolean interior = true;
            for (int q : around(p, w)) {
                int s = q < 0 || q >= n || label[q] < 0 ? -1 : f.find(label[q]);
                if (s == r) continue;
                interior = false;
                if (s < 0) continue;
                touches.computeIfAbsent(r, k -> new LinkedHashSet<>()).add(s);
            }
            if (interior) insideCount[r]++;
        }
        java.util.function.IntPredicate thin = r -> insideCount[r] < area[r] * THIN_INSIDE;
        for (Map.Entry<Integer, Set<Integer>> e : touches.entrySet()) {
            int r = e.getKey();
            if (!thin.test(r) || f.find(r) != r) continue;
            double[] own = f.m(r);
            List<Integer> near = new ArrayList<>();
            for (int s0 : e.getValue()) { int s = f.find(s0); if (s != r && !thin.test(s)) near.add(s); }
            if (near.isEmpty()) continue;
            boolean mixed = false;
            for (int s : near) if (d2(own, f.m(s)) < de2) { mixed = true; break; }
            for (int i = 0; i < near.size() && !mixed; i++)
                for (int j = i + 1; j < near.size() && !mixed; j++) mixed = blendDist2(own, f.m(near.get(i)), f.m(near.get(j))) < BLEND_DE * BLEND_DE;
            if (!mixed) continue;
            int to = near.get(0);
            for (int i = 1; i < near.size(); i++) { int b = near.get(i); if (d2(own, f.m(b)) < d2(own, f.m(to))) to = b; }
            into[r] = to;
            f.absorb(to, r);
        }

        // Paint each region the mean of its interior; a region with none keeps its full mean.
        double[] inner = new double[regions * 4];
        byte[] isInner = new byte[n];
        for (int p = 0; p < n; p++) {
            if (label[p] < 0) continue;
            int r = f.find(label[p]);
            boolean interior = true;
            for (int q : around(p, w)) if (q >= 0 && q < n && (label[q] < 0 || f.find(label[q]) != r)) interior = false;
            if (!interior) continue;
            isInner[p] = 1;
            inner[r * 4] += lab[p * 3];
            inner[r * 4 + 1] += lab[p * 3 + 1];
            inner[r * 4 + 2] += lab[p * 3 + 2];
            inner[r * 4 + 3]++;
        }
        Map<Integer, double[]> colorOf = new HashMap<>();
        java.util.function.IntFunction<double[]> labOf = r -> colorOf.computeIfAbsent(r, k -> {
            double c = inner[k * 4 + 3];
            return c > 0 ? new double[]{inner[k * 4] / c, inner[k * 4 + 1] / c, inner[k * 4 + 2] / c} : f.m(k);
        });
        byte[] flat = px.clone(), soft = px.clone();
        Map<Integer, RGB> rgb = new HashMap<>();
        for (int p = 0; p < n; p++) {
            if (label[p] < 0) continue;
            int r = f.find(label[p]);
            RGB c = rgb.computeIfAbsent(r, k -> { double[] l = labOf.apply(k); return Color.labToRgb(l[0], l[1], l[2]); });
            flat[p * 4] = (byte) c.r();
            flat[p * 4 + 1] = (byte) c.g();
            flat[p * 4 + 2] = (byte) c.b();
            RGB o = c;
            if (isInner[p] == 0) {
                double[] own = labOf.apply(r), at = {lab[p * 3], lab[p * 3 + 1], lab[p * 3 + 2]};
                int bestS = -1;
                double bd = Double.POSITIVE_INFINITY;
                for (int q : around(p, w)) {
                    if (q < 0 || q >= n || label[q] < 0) continue;
                    int s2 = f.find(label[q]);
                    if (s2 == r) continue;
                    double d = blendDist2(at, own, labOf.apply(s2));
                    if (d < bd) { bd = d; bestS = s2; }
                }
                if (bestS >= 0) {
                    double[] other = labOf.apply(bestS);
                    double u0 = other[0] - own[0], u1 = other[1] - own[1], u2 = other[2] - own[2];
                    double len2 = u0 * u0 + u1 * u1 + u2 * u2;
                    double t = len2 > 0 ? Math.max(0, Math.min(1, ((at[0] - own[0]) * u0 + (at[1] - own[1]) * u1 + (at[2] - own[2]) * u2) / len2)) : 0;
                    o = Color.labToRgb(own[0] + t * u0, own[1] + t * u1, own[2] + t * u2);
                }
            }
            soft[p * 4] = (byte) o.r();
            soft[p * 4 + 1] = (byte) o.g();
            soft[p * 4 + 2] = (byte) o.b();
        }
        return new Flattened(new RawImage(w, h, flat), new RawImage(w, h, soft));
    }

    private static double d2(double[] u, double[] v) { return sq(u[0] - v[0]) + sq(u[1] - v[1]) + sq(u[2] - v[2]); }

    /** The regions' union-find and running sums. */
    private record Fold(int[] into, double[] sums, int[] area) {
        /** Path halving, as `r = into[r] = into[into[r]]` there. */
        int find(int r) {
            while (into[r] != r) { int v = into[into[r]]; into[r] = v; r = v; }
            return r;
        }

        double mean(int r, int c) { return sums[r * 3 + c] / area[r]; }

        double[] m(int r) { return new double[]{mean(r, 0), mean(r, 1), mean(r, 2)}; }

        void absorb(int to, int from) {
            sums[to * 3] += sums[from * 3];
            sums[to * 3 + 1] += sums[from * 3 + 1];
            sums[to * 3 + 2] += sums[from * 3 + 2];
            area[to] += area[from];
        }
    }
}
