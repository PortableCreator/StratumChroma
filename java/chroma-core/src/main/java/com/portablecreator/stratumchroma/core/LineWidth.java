package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RGB;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.geometry.Geometry;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.portablecreator.stratumchroma.core.Types.NO_MATERIAL;

/**
 * Port of src/core/linewidth.ts: Minimum line width (#15). Per color, where a disc of the width does not
 * fit (distance transform), each connected thin stretch is thickened when it is a line, else folded into
 * the color it borders most. Returns the cells changed.
 */
public final class LineWidth {
    private LineWidth() {}

    /** A thin stretch is a line when it is at least this many widths long. */
    static final double LINE_RATIO = 3;

    public static int enforceLineWidth(byte[] index, int width, int height, List<RGB> colors, double widthMm, double cellMm) {
        double W = widthMm / cellMm;
        if (W <= 1 || colors.size() < 2) return 0;
        Cv.load();
        int n = width * height;
        float[] centers = Quantize.centersOf(colors);
        double coreD = (W + 1) / 2, reach = Math.ceil(coreD) - 1 + 0.5;
        byte[] locked = new byte[n];
        Mat mask = new Mat(height, width, CvType.CV_8UC1), free = new Mat(height, width, CvType.CV_8UC1), dist = new Mat(), dCore = new Mat();
        Mat thin = new Mat(height, width, CvType.CV_8UC1), labels = new Mat(), stats = new Mat(), centroids = new Mat();
        Mat grow = new Mat(height, width, CvType.CV_8UC1), grown = new Mat();
        byte[] m = new byte[n], f = new byte[n], t = new byte[n], g = new byte[n], gr = new byte[n];
        float[] d = new float[n], dc = new float[n];
        int[] lab = new int[n];
        int changed = 0;
        try {
            for (int color = 0; color < colors.size(); color++) {
                int any = 0;
                for (int p = 0; p < n; p++) { m[p] = (byte) ((index[p] & 0xff) == color ? 255 : 0); any += m[p] & 0xff; }
                if (any == 0) continue;
                mask.put(0, 0, m);
                Imgproc.distanceTransform(mask, dist, Geometry.DIST_L2, 5);
                dist.get(0, 0, d);
                for (int p = 0; p < n; p++) f[p] = (byte) (d[p] >= coreD ? 0 : 255);
                free.put(0, 0, f);
                Imgproc.distanceTransform(free, dCore, Geometry.DIST_L2, 5);
                dCore.get(0, 0, dc);
                int thinCount = 0;
                for (int p = 0; p < n; p++) { t[p] = (byte) (m[p] != 0 && dc[p] > reach ? 255 : 0); thinCount += t[p] & 0xff; }
                if (thinCount == 0) continue;
                thin.put(0, 0, t);
                int count = Imgproc.connectedComponentsWithStats(thin, labels, stats, centroids, 8, CvType.CV_32S);
                labels.get(0, 0, lab);
                float[] deep = new float[count], far = new float[count];
                List<Map<Integer, Integer>> border = new ArrayList<>();
                for (int s = 0; s < count; s++) border.add(new LinkedHashMap<>());
                for (int p = 0; p < n; p++) {
                    int s = lab[p];
                    if (s == 0) continue;
                    if (d[p] > deep[s]) deep[s] = d[p];
                    if (dc[p] > far[s]) far[s] = dc[p];
                    int x = p % width;
                    for (int q : new int[]{x > 0 ? p - 1 : -1, x < width - 1 ? p + 1 : -1, p - width, p + width}) {
                        if (q < 0 || q >= n) continue;
                        int o = index[q] & 0xff;
                        if (o != color && o != NO_MATERIAL) border.get(s).merge(o, 1, Integer::sum);
                    }
                }
                int[] plan = new int[count], fold = new int[count];
                Arrays.fill(plan, -1);
                Arrays.fill(fold, -1);
                float[] own = Arrays.copyOfRange(centers, color * 3, color * 3 + 3);
                for (int s = 1; s < count; s++) {
                    int area = (int) stats.get(s, Imgproc.CC_STAT_AREA)[0];
                    if (far[s] < 1.5 * reach + 1) continue; // a corner the disc does not reach
                    List<int[]> sides = new ArrayList<>();
                    for (Map.Entry<Integer, Integer> e : border.get(s).entrySet()) sides.add(new int[]{e.getKey(), e.getValue()});
                    sides.sort((a, b) -> b[1] != a[1] ? b[1] - a[1] : a[0] - b[0]);
                    double thick = Math.max(1, 2.0 * deep[s] - 1);
                    boolean isLine = area / thick >= LINE_RATIO * W;
                    boolean blend = sides.size() >= 2 && Quantize.blendDist2(own, centers, sides.get(0)[0], sides.get(1)[0]) < Quantize.BLEND_DE * Quantize.BLEND_DE;
                    if (isLine && !blend) plan[s] = (int) Math.max(1, Math.ceil((W - thick) / 2));
                    else if (!sides.isEmpty()) { plan[s] = 0; fold[s] = sides.get(0)[0]; }
                }
                for (int p = 0; p < n; p++) {
                    int s = lab[p];
                    if (s != 0 && plan[s] == 0 && locked[p] == 0) { index[p] = (byte) fold[s]; changed++; }
                    else if (s != 0 && plan[s] > 0) locked[p] = 1;
                }
                Set<Integer> ks = new LinkedHashSet<>();
                for (int k : plan) if (k > 0) ks.add(k);
                for (int k : ks) {
                    for (int p = 0; p < n; p++) g[p] = (byte) (lab[p] != 0 && plan[lab[p]] == k ? 255 : 0);
                    grow.put(0, 0, g);
                    Mat kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(2 * k + 1, 2 * k + 1));
                    Imgproc.dilate(grow, grown, kernel);
                    kernel.release();
                    grown.get(0, 0, gr);
                    for (int p = 0; p < n; p++)
                        if (gr[p] != 0 && locked[p] == 0 && (index[p] & 0xff) != color && (index[p] & 0xff) != NO_MATERIAL) {
                            index[p] = (byte) color;
                            locked[p] = 1;
                            changed++;
                        }
                }
            }
        } finally {
            for (Mat mat : new Mat[]{mask, free, dist, dCore, thin, labels, stats, centroids, grow, grown}) mat.release();
        }
        return changed;
    }
}
