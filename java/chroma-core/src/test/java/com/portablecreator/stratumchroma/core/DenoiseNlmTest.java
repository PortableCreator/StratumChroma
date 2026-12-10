package com.portablecreator.stratumchroma.core;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Non-local means (#142, Java only, so no golden fixture): alpha kept, noise cut, the same every run. */
class DenoiseNlmTest {
    @Test
    void cutsNoiseKeepsAlphaAndRepeats() {
        Cv.load();
        int w = 64, h = 64;
        byte[] d = new byte[w * h * 4];
        Random rnd = new Random(142);
        for (int i = 0; i < w * h; i++) {
            for (int c = 0; c < 3; c++) d[i * 4 + c] = (byte) Math.max(0, Math.min(255, 128 + (int) Math.round(rnd.nextGaussian() * 12)));
            d[i * 4 + 3] = (byte) (i % 256);
        }
        Types.RawImage src = new Types.RawImage(w, h, d);
        Types.RawImage a = Denoise.denoise(src, 60, "nlmeans"), b = Denoise.denoise(src, 60, "nlmeans");
        assertArrayEquals(a.data(), b.data(), "deterministic");
        for (int i = 0; i < w * h; i++) assertEquals(d[i * 4 + 3], a.data()[i * 4 + 3], "alpha untouched");
        assertTrue(spread(a.data()) < spread(d) / 3, "noise cut: " + spread(d) + " -> " + spread(a.data()));
        assertEquals(9.0, Denoise.nlmH(60), 1e-9);
    }

    /** The standard deviation of the red channel. */
    private static double spread(byte[] rgba) {
        double[] r = new double[rgba.length / 4];
        for (int i = 0; i < r.length; i++) r[i] = rgba[i * 4] & 0xff;
        double m = Arrays.stream(r).average().orElse(0);
        return Math.sqrt(Arrays.stream(r).map(x -> (x - m) * (x - m)).average().orElse(0));
    }
}
