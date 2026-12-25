package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.PixelEdit.Mask;
import com.portablecreator.stratumchroma.core.PixelEdit.Mode;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The editor's selections and fills (#77, Java only, so no golden fixture). */
class PixelEditTest {
    /** 10 x 4: columns 0-3 red, 4-5 dark red (200), 6-7 alpha 0 (two different RGBs), 8-9 red again. */
    private static RawImage strip() {
        int w = 10, h = 4;
        byte[] d = new byte[w * h * 4];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int o = (y * w + x) * 4;
                int r = x == 4 || x == 5 ? 200 : 255, a = x == 6 || x == 7 ? 0 : 255;
                d[o] = (byte) (x == 7 ? 10 : r);
                d[o + 1] = (byte) (x == 7 ? 90 : 0);
                d[o + 3] = (byte) a;
            }
        return new RawImage(w, h, d);
    }

    @Test
    void wandTolerance() {
        RawImage img = strip();
        assertEquals(16, PixelEdit.wand(img, 0, 0, 0, true).count(), "0 % is exact: only the first red block");
        // 255 - 200 = 55 is 21.6 % of 255: inside 50 %, so the dark red joins; the clear columns stop it.
        assertEquals(24, PixelEdit.wand(img, 0, 0, 50, true).count());
        assertEquals(40, PixelEdit.wand(img, 0, 0, 100, true).count(), "100 % is everything");
        assertEquals(16, PixelEdit.wand(img, 0, 0, 21, true).count(), "just under 55 / 255");
        assertEquals(24, PixelEdit.wand(img, 0, 0, 22, true).count(), "just over");
        assertEquals(16, PixelEdit.wand(img, 0, 0, -5, true).count(), "below 0 is 0");
        assertEquals(24, PixelEdit.wand(img, 0, 0, Double.NaN, false).count(), "NaN is 0");
        assertEquals(8, PixelEdit.wand(img, 9, 0, 0, true).count(), "no wrap past the right edge");
    }

    @Test
    void wandAlpha() {
        byte[] d = {(byte) 255, 0, 0, (byte) 255, (byte) 255, 0, 0, (byte) 128};
        RawImage img = new RawImage(2, 1, d);
        assertEquals(1, PixelEdit.wand(img, 0, 0, 49, true).count(), "127 / 255 of alpha apart");
        assertEquals(2, PixelEdit.wand(img, 0, 0, 50, true).count());
    }

    @Test
    void wandContiguousVsGlobal() {
        RawImage img = strip();
        assertEquals(16, PixelEdit.wand(img, 1, 1, 0, true).count());
        Mask g = PixelEdit.wand(img, 1, 1, 0, false);
        assertEquals(24, g.count(), "global also takes columns 8-9");
        assertTrue(g.get(9, 3));
        assertFalse(g.get(5, 0));
    }

    @Test
    void wandOnClearPixel() {
        RawImage img = strip();
        // Every alpha-0 pixel is the same color whatever its RGB, and nothing opaque is near it at 50 %.
        Mask m = PixelEdit.wand(img, 6, 0, 0, true);
        assertEquals(8, m.count());
        assertTrue(m.get(7, 3));
        assertEquals(8, PixelEdit.wand(img, 6, 0, 50, false).count());
        assertEquals(0, PixelEdit.wand(img, -1, 0, 50, false).count(), "a seed off the image selects nothing");
    }

    @Test
    void shapes() {
        int w = 100, h = 80;
        Mask r = PixelEdit.rect(w, h, 10, 5, 30, 25);
        assertEquals(400, r.count());
        assertArrayEquals(new int[] {10, 5, 30, 25}, r.bounds());
        assertEquals(5 * 5, PixelEdit.rect(w, h, 95, 75, 120, 120).count(), "clipped to the image");
        assertEquals(400, PixelEdit.rect(w, h, 30, 25, 10, 5).count(), "corners in any order");

        Mask e = PixelEdit.ellipse(w, h, 0, 0, 60, 40);
        assertEquals(Math.PI * 30 * 20, e.count(), 20);
        assertArrayEquals(new int[] {0, 0, 60, 40}, e.bounds());
        assertEquals(Math.PI * 20 * 20, PixelEdit.ellipse(w, h, 20, 20, 60, 60).count(), 15);

        Mask t = PixelEdit.polygon(w, h, new double[] {0, 40, 0}, new double[] {0, 0, 40});
        assertEquals(800, t.count(), 25);
        Mask sq = PixelEdit.polygon(w, h, new double[] {10, 30, 30, 10}, new double[] {10, 10, 30, 30});
        assertEquals(400, sq.count(), "an axis-aligned square is exact");
        assertTrue(sq.get(10, 10) && !sq.get(30, 30) && !sq.get(9, 10));
    }

    @Test
    void combineModes() {
        Mask a = PixelEdit.rect(20, 20, 0, 0, 10, 10), b = PixelEdit.rect(20, 20, 5, 5, 15, 15);
        assertEquals(100, PixelEdit.combine(a, b, Mode.REPLACE).count());
        assertTrue(PixelEdit.combine(a, b, Mode.REPLACE).get(14, 14));
        assertEquals(175, PixelEdit.combine(a, b, Mode.ADD).count());
        assertEquals(75, PixelEdit.combine(a, b, Mode.SUBTRACT).count());
        Mask i = PixelEdit.combine(a, b, Mode.INTERSECT);
        assertEquals(25, i.count());
        assertArrayEquals(new int[] {5, 5, 10, 10}, i.bounds());
        assertEquals(100, PixelEdit.combine(null, b, Mode.ADD).count(), "no selection yet: add is replace");
        assertEquals(0, PixelEdit.combine(null, b, Mode.SUBTRACT).count(), "nothing minus b is nothing");
        assertEquals(0, PixelEdit.combine(null, b, Mode.INTERSECT).count());
        Mask big = PixelEdit.rect(20, 20, 0, 0, 10, 10), small = PixelEdit.rect(20, 20, 2, 2, 7, 7);
        Mask s = PixelEdit.combine(big, small, Mode.SUBTRACT);
        assertEquals(75, s.count());
        assertTrue(s.get(0, 0) && !s.get(3, 3));
        assertEquals(0, PixelEdit.combine(small, big, Mode.SUBTRACT).count());
        assertThrows(IllegalArgumentException.class, () -> PixelEdit.combine(PixelEdit.none(10, 40), b, Mode.ADD));
        assertThrows(IllegalArgumentException.class,
                () -> PixelEdit.polygon(20, 20, new double[] {0, 1, 2, 3}, new double[] {0, 1, 2}));
        assertEquals(100, a.count(), "inputs untouched");
    }

    @Test
    void invertAndBounds() {
        Mask a = PixelEdit.rect(20, 10, 0, 0, 5, 10);
        Mask inv = a.invert();
        assertEquals(150, inv.count());
        assertArrayEquals(new int[] {5, 0, 20, 10}, inv.bounds());
        assertNull(PixelEdit.all(20, 10).invert().bounds(), "an empty mask has no bounds");
        assertEquals(200, PixelEdit.all(20, 10).count());
    }

    @Test
    void fillAndEraseClippedToMask() {
        RawImage img = strip();
        Mask m = PixelEdit.rect(10, 4, 2, 1, 5, 3);
        RawImage f = PixelEdit.fill(img, m, 1, 2, 3, 255);
        int changed = 0;
        for (int p = 0; p < 40; p++) {
            boolean in = m.get(p % 10, p / 10);
            boolean same = java.util.Arrays.equals(java.util.Arrays.copyOfRange(img.data(), p * 4, p * 4 + 4),
                    java.util.Arrays.copyOfRange(f.data(), p * 4, p * 4 + 4));
            if (in) assertArrayEquals(new byte[] {1, 2, 3, (byte) 255}, java.util.Arrays.copyOfRange(f.data(), p * 4, p * 4 + 4));
            else assertTrue(same, "outside the mask unchanged at " + p);
            if (!same) changed++;
        }
        assertEquals(6, changed);
        assertEquals((byte) 255, img.data()[(10 + 2) * 4], "the source is not modified");

        RawImage er = PixelEdit.erase(img, m);
        for (int p = 0; p < 40; p++)
            assertEquals(m.get(p % 10, p / 10) ? 0 : img.data()[p * 4 + 3], er.data()[p * 4 + 3]);
        assertEquals((byte) 255, img.data()[(10 + 2) * 4 + 3], "erase leaves the source alone");

        RawImage clear = PixelEdit.fill(img, m, 1, 2, 3, 0);
        assertEquals(0, clear.data()[(10 + 2) * 4 + 3], "fill with transparent");
        assertEquals((byte) 255, clear.data()[3], "outside the mask unchanged");
        assertThrows(IllegalArgumentException.class, () -> PixelEdit.fill(img, PixelEdit.all(20, 20), 0, 0, 0, 255));
    }
}
