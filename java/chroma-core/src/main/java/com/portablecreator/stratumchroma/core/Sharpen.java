package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RGB;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.List;

/**
 * Port of src/core/sharpen.ts: an unsharp mask in Lab before the palette is chosen (#17), clamped to the
 * unsharpened neighbourhood's min/max so a hard edge gets no halo. The printed colors come from the
 * unsharpened pixels (sourceColors).
 */
public final class Sharpen {
    private Sharpen() {}

    public static RawImage sharpen(RawImage src, double level) {
        double amount = level / 25, sigma = 0.5 + level / 50;
        int reach = (int) (2 * Math.ceil(sigma) + 1);
        Mat rgb = Cv.rgbMat(src), lab = new Mat(), blur = new Mat(), out = new Mat(), lo = new Mat(), hi = new Mat();
        Mat kernel = Mat.ones(reach, reach, CvType.CV_8U);
        try {
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab);
            Imgproc.GaussianBlur(lab, blur, new Size(0, 0), sigma, sigma);
            Core.addWeighted(lab, 1 + amount, blur, -amount, 0, out);
            Imgproc.erode(lab, lo, kernel);
            Imgproc.dilate(lab, hi, kernel);
            Core.max(out, lo, out);
            Core.min(out, hi, out);
            Imgproc.cvtColor(out, rgb, Imgproc.COLOR_Lab2RGB);
            return Cv.withRgb(src, rgb);
        } finally {
            for (Mat m : new Mat[]{rgb, lab, blur, out, lo, hi, kernel}) m.release();
        }
    }

    private static final Cache<Double, RawImage> CACHE = new Cache<>();

    /** sharpen, remembered for the image's last levels. */
    public static RawImage sharpenCached(RawImage src, double level) {
        return CACHE.recent(src, level, () -> sharpen(src, level));
    }

    /**
     * The palette's printed colors with Sharpen on: each cluster's Lab mean over the unsharpened pixels
     * it was given that would have gone to it unsharpened too; a cluster with none keeps its center.
     */
    public static List<RGB> sourceColors(List<byte[]> unsharp, List<byte[]> indices, List<RGB> colors) {
        int k = colors.size();
        double[] sum = new double[k * 3], n = new double[k];
        float[] lab = new float[3];
        for (int i = 0; i < unsharp.size(); i++) {
            byte[] f = unsharp.get(i), idx = indices.get(i), own = Quantize.assignToPalette(f, colors);
            for (int p = 0; p < idx.length; p++) {
                int c = idx[p] & 0xff;
                if (c >= k || (own[p] & 0xff) != c) continue;
                Color.rgbToLab(f[p * 4] & 0xff, f[p * 4 + 1] & 0xff, f[p * 4 + 2] & 0xff, lab, 0);
                sum[c * 3] += lab[0];
                sum[c * 3 + 1] += lab[1];
                sum[c * 3 + 2] += lab[2];
                n[c]++;
            }
        }
        List<RGB> out = new ArrayList<>();
        for (int c = 0; c < k; c++) out.add(n[c] != 0 ? Color.labToRgb(sum[c * 3] / n[c], sum[c * 3 + 1] / n[c], sum[c * 3 + 2] / n[c]) : colors.get(c));
        return out;
    }
}
