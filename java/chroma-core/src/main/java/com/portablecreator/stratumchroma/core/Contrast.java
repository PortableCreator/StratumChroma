package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.CLAHE;
import org.opencv.imgproc.Imgproc;

/**
 * Port of src/core/contrast.ts: Local contrast (#16), OpenCV's CLAHE on the source's lightness in float
 * Lab, the lift taken from L blurred SIGMA px and scaled by the level.
 */
public final class Contrast {
    private Contrast() {}

    static final double SIGMA = 2, CLIP = 4;

    public static RawImage localContrast(RawImage src, double level) {
        int w = src.width(), h = src.height(), n = w * h;
        Mat rgb = Cv.rgbMat(src), f = new Mat(), lab = new Mat(), l = new Mat(h, w, CvType.CV_8UC1), out = new Mat(), soft = new Mat();
        CLAHE clahe = Imgproc.createCLAHE(CLIP, new Size(8, 8));
        try {
            rgb.convertTo(f, CvType.CV_32F, 1 / 255.0);
            Imgproc.cvtColor(f, lab, Imgproc.COLOR_RGB2Lab);
            float[] L = new float[n * 3];
            lab.get(0, 0, L);
            byte[] lb = new byte[n];
            for (int p = 0; p < n; p++) lb[p] = Js.u8(Js.round(L[p * 3] * 2.55));
            l.put(0, 0, lb);
            Imgproc.GaussianBlur(l, soft, new Size(0, 0), SIGMA);
            clahe.apply(soft, out);
            byte[] o8 = new byte[n], s8 = new byte[n];
            out.get(0, 0, o8);
            soft.get(0, 0, s8);
            for (int p = 0; p < n; p++)
                L[p * 3] = (float) Math.max(0, Math.min(100, L[p * 3] + (((o8[p] & 0xff) - (s8[p] & 0xff)) * level) / 255));
            lab.put(0, 0, L);
            Imgproc.cvtColor(lab, f, Imgproc.COLOR_Lab2RGB);
            float[] o = new float[n * 3];
            f.get(0, 0, o);
            byte[] data = src.data().clone();
            for (int p = 0, i = 0, j = 0; p < n; p++, i += 4, j += 3) {
                data[i] = Js.clamped(Js.round(o[j] * 255.0));
                data[i + 1] = Js.clamped(Js.round(o[j + 1] * 255.0));
                data[i + 2] = Js.clamped(Js.round(o[j + 2] * 255.0));
            }
            return new RawImage(w, h, data);
        } finally {
            for (Mat m : new Mat[]{rgb, f, lab, l, out, soft}) m.release();
        }
    }

    private static final Cache<Double, RawImage> CACHE = new Cache<>();

    /** localContrast, remembered for the image's last levels. */
    public static RawImage localContrastCached(RawImage src, double level) {
        return CACHE.recent(src, level, () -> localContrast(src, level));
    }
}
