package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Point;
import org.opencv.imgproc.Imgproc;
import org.opencv.photo.Photo;

/**
 * Port of src/core/denoise.ts: Noise reduction before the palette is chosen (#12): bilateral (default),
 * guided (He et al., self-guided per channel), median (#142) or, in the Java build only, non-local means
 * (OpenCV's photo module, which OpenCV.js leaves out). Alpha is untouched.
 */
public final class Denoise {
    private Denoise() {}

    public static RawImage denoise(RawImage src, double level) { return denoise(src, level, "bilateral"); }

    public static RawImage denoise(RawImage src, double level, String method) {
        Mat rgb = Cv.rgbMat(src), out = new Mat();
        try {
            if (method.equals("guided")) return guided(src, rgb, level);
            if (method.equals("median")) Imgproc.medianBlur(rgb, out, medianKsize(level));
            // OpenCV's recommended 7 px patches and 21 px search: 0.5-0.8 s on a 1-2 MP JPG (#142).
            else if (method.equals("nlmeans")) Photo.fastNlMeansDenoisingColored(rgb, out, (float) nlmH(level), (float) nlmH(level), 7, 21);
            else Imgproc.bilateralFilter(rgb, out, -1, 0.3 * level, 1 + level / 25);
            return Cv.withRgb(src, out);
        } finally {
            rgb.release();
            out.release();
        }
    }

    /** Non-local means' filter strength, for lightness and color alike: 0.15 x level (9 at 60, 15 at 100). */
    public static double nlmH(double level) { return 0.15 * level; }

    public record GuidedParams(int r, double eps) {}

    /** Guided's window radius (2..6 px) and eps (sigma 0.3 x level in 8-bit, as Bilateral's color range). */
    public static GuidedParams guidedParams(double level) {
        double s = 0.3 * level;
        return new GuidedParams((int) (2 + Js.round(level / 25)), s * s);
    }

    /** The guided filter in doubles; box sums with a kernel of ones, exact in any order. */
    private static RawImage guided(RawImage src, Mat rgb, double level) {
        GuidedParams gp = guidedParams(level);
        int n = 2 * gp.r() + 1, w = src.width(), h = src.height(), len = w * h * 3;
        Mat ones = new Mat(1, n, CvType.CV_64F);
        double[] row = new double[n];
        java.util.Arrays.fill(row, 1);
        ones.put(0, 0, row);
        try {
            byte[] px = new byte[len];
            rgb.get(0, 0, px);
            double[] I = new double[len], sq = new double[len];
            for (int i = 0; i < len; i++) { I[i] = px[i] & 0xff; sq[i] = I[i] * I[i]; }
            double k = n * n;
            double[] mean = box(I, w, h, ones), corr = box(sq, w, h, ones), a = new double[len], b = new double[len];
            for (int i = 0; i < len; i++) {
                double m = mean[i] / k, v = corr[i] / k - m * m;
                a[i] = v / (v + gp.eps());
                b[i] = m - a[i] * m;
            }
            double[] ma = box(a, w, h, ones), mb = box(b, w, h, ones);
            byte[] data = src.data().clone();
            for (int p = 0, i = 0, j = 0; p < w * h; p++, i += 4, j += 3)
                for (int ch = 0; ch < 3; ch++) data[i + ch] = Js.clamped(Js.round((ma[j + ch] * I[j + ch] + mb[j + ch]) / k));
            return new RawImage(w, h, data);
        } finally {
            ones.release();
        }
    }

    private static double[] box(double[] data, int w, int h, Mat ones) {
        Mat m = new Mat(h, w, CvType.CV_64FC3), o = new Mat();
        try {
            m.put(0, 0, data);
            Imgproc.sepFilter2D(m, o, CvType.CV_64F, ones, ones, new Point(-1, -1), 0, Core.BORDER_REFLECT_101);
            double[] out = new double[data.length];
            o.get(0, 0, out);
            return out;
        } finally {
            m.release();
            o.release();
        }
    }

    /** Median's square, from the level: 3 px to 33, 5 to 66, 7 above. */
    public static int medianKsize(double level) { return level <= 33 ? 3 : level <= 66 ? 5 : 7; }

    private static final Cache<String, RawImage> CACHE = new Cache<>();

    /** denoise, remembered for the image's last levels. */
    public static RawImage denoiseCached(RawImage src, double level, String method) {
        return CACHE.recent(src, method + ":" + Js.str(level), () -> denoise(src, level, method));
    }
}
