package com.portablecreator.stratumchroma.core;

import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Scalar;
import org.opencv.geometry.Geometry;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import static com.portablecreator.stratumchroma.core.Types.NO_MATERIAL;

/**
 * Port of src/core/straighten.ts: Straighten outlines (#18). Each color's outline is traced, simplified
 * with approxPolyDP and filled back, the most used color first; a cell no polygon covers joins a
 * neighbour. OpenCV 5 moved approxPolyDP to Geometry; its Java binding takes float points, and contour
 * coordinates are whole numbers well under 2^24, so they and its products are exact in float.
 */
public final class Straighten {
    private Straighten() {}

    /** Simplification tolerance at Straighten outlines 100, in source pixels. */
    public static final double STRAIGHTEN_MAX_PX = 3;

    public static void straightenLabels(byte[] index, int width, int height, int k, double scale, double strength) {
        if (strength <= 0 || k < 2) return;
        double eps = (Math.min(100, strength) / 100) * STRAIGHTEN_MAX_PX * scale;
        Cv.load();
        int n = width * height;
        int[] count = new int[k];
        for (int p = 0; p < n; p++) if ((index[p] & 0xff) < k) count[index[p] & 0xff]++;
        List<Integer> order = new ArrayList<>();
        for (int l = 0; l < k; l++) if (count[l] > 0) order.add(l);
        order.sort(Comparator.comparingInt((Integer l) -> count[l]).reversed()); // stable, most used first
        if (order.size() < 2) return;

        final byte UNSET = (byte) 254;
        byte[] out = new byte[n];
        Arrays.fill(out, UNSET);
        Mat mask = new Mat(height, width, CvType.CV_8UC1), fill = new Mat(height, width, CvType.CV_8UC1);
        byte[] m = new byte[n], f = new byte[n];
        try {
            for (int l : order) {
                for (int p = 0; p < n; p++) m[p] = (byte) ((index[p] & 0xff) == l ? 1 : 0);
                mask.put(0, 0, m);
                fill.setTo(new Scalar(0));
                List<MatOfPoint> contours = new ArrayList<>();
                Mat hier = new Mat();
                try {
                    Imgproc.findContours(mask, contours, hier, Imgproc.RETR_CCOMP, Imgproc.CHAIN_APPROX_NONE);
                    int[] h = new int[contours.size() * 4];
                    if (!contours.isEmpty()) hier.get(0, 0, h);
                    // One fillPoly per outer contour with its holes, so its even-odd fill leaves the holes open.
                    for (int i = 0; i < contours.size(); i++) {
                        if (h[4 * i + 3] != -1) continue;
                        List<MatOfPoint> polys = new ArrayList<>();
                        try {
                            for (int j = i; j != -1; j = j == i ? h[4 * i + 2] : h[4 * j]) polys.add(approx(contours.get(j), eps));
                            Imgproc.fillPoly(fill, polys, new Scalar(1));
                        } finally {
                            polys.forEach(Mat::release);
                        }
                    }
                } finally {
                    contours.forEach(Mat::release);
                    hier.release();
                }
                fill.get(0, 0, f);
                for (int p = 0; p < n; p++) if (f[p] != 0 && (index[p] & 0xff) != NO_MATERIAL) out[p] = (byte) l;
            }
        } finally {
            mask.release();
            fill.release();
        }
        // A cell no polygon covers goes to a neighbour across its own body's simplified edge.
        for (int pass = 0; pass < 3; pass++) {
            List<int[]> moves = new ArrayList<>();
            for (int p = 0; p < n; p++) {
                if (out[p] != UNSET || (index[p] & 0xff) == NO_MATERIAL) continue;
                int x = p % width;
                byte pick = UNSET;
                for (int q : new int[]{x > 0 ? p - 1 : -1, x < width - 1 ? p + 1 : -1, p - width, p + width}) {
                    if (q < 0 || q >= n || out[q] == UNSET) continue;
                    if (pick == UNSET || (pick == index[p] && out[q] != index[p])) pick = out[q];
                }
                if (pick != UNSET) moves.add(new int[]{p, pick});
            }
            if (moves.isEmpty()) break;
            for (int[] mv : moves) out[mv[0]] = (byte) mv[1];
        }
        for (int p = 0; p < n; p++) if (out[p] != UNSET && (index[p] & 0xff) != NO_MATERIAL) index[p] = out[p];
    }

    private static MatOfPoint approx(MatOfPoint contour, double eps) {
        MatOfPoint2f src = new MatOfPoint2f(contour.toArray()), poly = new MatOfPoint2f();
        try {
            Geometry.approxPolyDP(src, poly, eps, true);
            return new MatOfPoint(Arrays.stream(poly.toArray()).map(pt -> new org.opencv.core.Point(Math.round(pt.x), Math.round(pt.y))).toArray(org.opencv.core.Point[]::new));
        } finally {
            src.release();
            poly.release();
        }
    }
}
