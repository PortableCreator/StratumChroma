package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.opencv.core.CvType;
import org.opencv.core.Mat;

/**
 * Port of src/core/cv.ts: OpenCV, loaded once per process (one library shared by every thread, #160),
 * and the image <-> Mat copies. Every Mat is released after use, as .delete() there.
 */
public final class Cv {
    private Cv() {}

    private static volatile boolean loaded;

    /** Loads OpenCV 5.0's native library (opencv_java500) from java.library.path: the app's folder, or the tests' OPENCV_JAVA_DIR. */
    public static synchronized void load() {
        if (loaded) return;
        System.loadLibrary(org.opencv.core.Core.NATIVE_LIBRARY_NAME);
        loaded = true;
    }

    /** The image's RGB as a CV_8UC3 Mat; the caller releases it. */
    public static Mat rgbMat(RawImage img) {
        load();
        int n = img.width() * img.height();
        byte[] out = new byte[n * 3], src = img.data();
        for (int p = 0, i = 0, o = 0; p < n; p++, i += 4, o += 3) {
            out[o] = src[i];
            out[o + 1] = src[i + 1];
            out[o + 2] = src[i + 2];
        }
        Mat m = new Mat(img.height(), img.width(), CvType.CV_8UC3);
        m.put(0, 0, out);
        return m;
    }

    /** src with its RGB replaced by a CV_8UC3 Mat's, alpha kept. */
    static RawImage withRgb(RawImage src, Mat rgb) {
        int n = src.width() * src.height();
        byte[] o = new byte[n * 3];
        rgb.get(0, 0, o);
        byte[] data = src.data().clone();
        for (int p = 0, i = 0, j = 0; p < n; p++, i += 4, j += 3) {
            data[i] = o[j];
            data[i + 1] = o[j + 1];
            data[i + 2] = o[j + 2];
        }
        return new RawImage(src.width(), src.height(), data);
    }
}
