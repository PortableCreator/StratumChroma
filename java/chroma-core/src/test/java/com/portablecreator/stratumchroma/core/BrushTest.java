package com.portablecreator.stratumchroma.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The image editor's brush (#76 step E2): straight-alpha dabs, segments, eraser, dirty rectangle. */
class BrushTest {
    private static Types.RawImage fill(int w, int h, int r, int g, int b, int a) {
        byte[] d = new byte[w * h * 4];
        for (int i = 0; i < w * h; i++) { d[i * 4] = (byte) r; d[i * 4 + 1] = (byte) g; d[i * 4 + 2] = (byte) b; d[i * 4 + 3] = (byte) a; }
        return new Types.RawImage(w, h, d);
    }

    private static int at(Types.RawImage img, int x, int y, int c) { return img.data()[(y * img.width() + x) * 4 + c] & 0xff; }

    private static boolean changed(Types.RawImage a, Types.RawImage b, int x, int y) {
        for (int c = 0; c < 4; c++) if (at(a, x, y, c) != at(b, x, y, c)) return true;
        return false;
    }

    /** The bounding box of the pixels that differ, or null when none do. */
    private static Brush.Rect diff(Types.RawImage a, Types.RawImage b) {
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = -1, y1 = -1;
        for (int y = 0; y < a.height(); y++) for (int x = 0; x < a.width(); x++) if (changed(a, b, x, y)) {
            x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y);
        }
        return x1 < 0 ? null : new Brush.Rect(x0, y0, x1 - x0 + 1, y1 - y0 + 1);
    }

    private static Types.RawImage copy(Types.RawImage img) { return new Types.RawImage(img.width(), img.height(), img.data().clone()); }

    @Test
    void hardAliasedDabIsExactlyTheColor() {
        Types.RawImage img = fill(32, 32, 10, 20, 30, 255), before = copy(img);
        Brush brush = new Brush(9, 100, false, false, 200, 100, 50, 255);
        Brush.Rect r = brush.begin(img, 16, 16);
        int painted = 0;
        for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) {
            boolean same = at(img, x, y, 0) == 10 && at(img, x, y, 1) == 20 && at(img, x, y, 2) == 30;
            boolean color = at(img, x, y, 0) == 200 && at(img, x, y, 1) == 100 && at(img, x, y, 2) == 50 && at(img, x, y, 3) == 255;
            assertTrue(same || color, "no off-palette shade at " + x + "," + y);
            if (color) painted++;
        }
        assertEquals(60, painted, "a disc of diameter 9: pixel centres within 4.5");
        assertEquals(diff(before, img), r, "dirty rect is exactly the touched pixels");
    }

    @Test
    void paintingOnClearTakesTheColorExactly() {
        Types.RawImage img = fill(16, 16, 0, 0, 0, 0);
        new Brush(5, 100, false, false, 40, 50, 60, 255).begin(img, 8, 8);
        assertEquals(40, at(img, 8, 8, 0));
        assertEquals(60, at(img, 8, 8, 2));
        assertEquals(255, at(img, 8, 8, 3));
    }

    @Test
    void antialiasedRimBlendsBetweenOldAndNew() {
        Types.RawImage img = fill(32, 32, 0, 0, 0, 255), before = copy(img);
        Brush.Rect r = new Brush(10.3, 100, true, false, 255, 255, 255, 255).begin(img, 16, 16);
        assertEquals(255, at(img, 16, 16, 0), "centre is the color");
        int rims = 0;
        for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) {
            int v = at(img, x, y, 0);
            if (v > 0 && v < 255) { rims++; assertEquals(v, at(img, x, y, 1)); assertEquals(255, at(img, x, y, 3)); }
        }
        assertTrue(rims > 8, "an antialiased rim: " + rims);
        assertEquals(diff(before, img), r);
    }

    @Test
    void softBrushFallsOff() {
        Types.RawImage img = fill(32, 32, 0, 0, 0, 255);
        new Brush(16, 0, true, false, 255, 255, 255, 255).begin(img, 16, 16);
        int c = at(img, 16, 16, 0), mid = at(img, 20, 16, 0), edge = at(img, 23, 16, 0);
        assertTrue(c > mid && mid > edge && edge > 0, c + " > " + mid + " > " + edge);
    }

    @Test
    void eraserClearsTheCentre() {
        Types.RawImage img = fill(32, 32, 90, 90, 90, 255), before = copy(img);
        Brush.Rect r = new Brush(8, 100, true, true, 0, 0, 0, 255).begin(img, 16, 16);
        assertEquals(0, at(img, 16, 16, 3));
        assertEquals(90, at(img, 16, 16, 0), "color kept, straight alpha");
        assertEquals(255, at(img, 0, 0, 3));
        assertEquals(diff(before, img), r);
    }

    @Test
    void segmentLeavesNoGaps() {
        Types.RawImage img = fill(64, 64, 0, 0, 0, 255), before = copy(img);
        Brush brush = new Brush(3, 100, false, false, 255, 0, 0, 255);
        Brush.Rect r = brush.begin(img, 5.5, 5.5);
        r = r.union(brush.to(img, 58.5, 40.5));
        r = r.union(brush.to(img, 10.5, 60.5));
        for (double t = 0; t <= 1; t += 0.01) {
            assertEquals(255, at(img, (int) (5.5 + t * 53), (int) (5.5 + t * 35), 0), "first leg at t=" + t);
            assertEquals(255, at(img, (int) (58.5 - t * 48), (int) (40.5 + t * 20), 0), "second leg at t=" + t);
        }
        assertEquals(diff(before, img), r);
    }

    @Test
    void onePixelBrushLeavesNoGaps() {
        Types.RawImage img = fill(64, 64, 0, 0, 0, 255);
        Brush brush = new Brush(1, 100, false, false, 255, 0, 0, 255);
        Types.RawImage click = fill(16, 16, 0, 0, 0, 255);
        assertTrue(!brush.begin(click, 8, 8).isEmpty(), "a click on a pixel corner paints that pixel");
        assertEquals(255, at(click, 8, 8, 0));
        brush.begin(img, 3.9, 2.1);
        brush.to(img, 60.2, 50.7);
        int prev = -1; // the slope is under 1: every column has a red pixel, each next to the last (8-connected)
        for (int x = 3; x <= 60; x++) {
            int row = -1;
            for (int y = 0; y < 64; y++) if (at(img, x, y, 0) == 255) row = y;
            assertTrue(row >= 0 && (prev < 0 || Math.abs(row - prev) <= 1), "column " + x + ": row " + row + " after " + prev);
            prev = row;
        }
    }

    @Test
    void straightAlphaOnClear() {
        Types.RawImage img = fill(32, 32, 0, 0, 0, 0);
        new Brush(10.3, 100, true, false, 200, 100, 50, 255).begin(img, 16, 16);
        int rims = 0;
        for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) {
            int a = at(img, x, y, 3);
            if (a == 0 || a == 255) continue;
            rims++;
            assertEquals(200, at(img, x, y, 0), "rim keeps the brush RGB at " + x + "," + y);
            assertEquals(100, at(img, x, y, 1));
            assertEquals(50, at(img, x, y, 2));
        }
        assertTrue(rims > 8, "an antialiased rim: " + rims);
    }

    @Test
    void colorAlphaIsApplied() {
        Types.RawImage clear = fill(8, 8, 0, 0, 0, 0), black = fill(8, 8, 0, 0, 0, 255);
        new Brush(3, 100, false, false, 200, 100, 50, 128).begin(clear, 4, 4);
        new Brush(3, 100, false, false, 200, 100, 50, 128).begin(black, 4, 4);
        assertEquals(128, at(clear, 4, 4, 3));
        assertEquals(200, at(clear, 4, 4, 0));
        assertEquals(255, at(black, 4, 4, 3));
        assertEquals(100, at(black, 4, 4, 0));
        assertEquals(50, at(black, 4, 4, 1));
        assertEquals(25, at(black, 4, 4, 2));
    }

    @Test
    void spacingCarriesAcrossShortSteps() {
        Types.RawImage one = fill(64, 16, 0, 0, 0, 255), many = copy(one);
        Brush a = new Brush(2, 100, false, false, 255, 0, 0, 255), b = new Brush(2, 100, false, false, 255, 0, 0, 255);
        a.begin(one, 2.25, 7.75); // dyadic steps, so both sum exactly
        a.to(one, 61.25, 7.75);
        b.begin(many, 2.25, 7.75);
        for (int i = 1; i <= 472; i++) b.to(many, 2.25 + i * 0.125, 7.75);
        assertEquals(null, diff(one, many), "one long step paints what many short ones do");
    }

    @Test
    void nonFiniteAndFarPointsAreIgnored() {
        Types.RawImage img = fill(8, 8, 0, 0, 0, 255), before = copy(img);
        Brush brush = new Brush(4, 100, true, false, 200, 100, 50, 255);
        assertTrue(brush.begin(img, Double.NaN, 3).isEmpty());
        Brush.Rect r = brush.begin(img, 3, 3);
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(1), () -> assertTrue(brush.to(img, Double.POSITIVE_INFINITY, 3).isEmpty()));
        assertEquals(diff(before, img), r, "NaN wrote nothing");
        Brush far = new Brush(1, 100, false, false, 255, 255, 255, 255);
        far.begin(img, 4.5, 6.5);
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(1), () -> far.to(img, 1e12, 6.5));
        assertEquals(255, at(img, 7, 6, 0), "the in-image part still paints");
    }

    @Test
    void clipsAtTheImageEdges() {
        Types.RawImage img = fill(10, 10, 0, 0, 0, 255), before = copy(img);
        Brush brush = new Brush(8, 100, true, false, 255, 255, 255, 255);
        Brush.Rect r = brush.begin(img, 0, 0);
        assertEquals(0, r.x());
        assertEquals(0, r.y());
        assertEquals(diff(before, img), r);
        assertEquals(255, at(img, 0, 0, 0));
        Brush.Rect off = brush.to(img, -30, -30);
        assertTrue(off.union(r).equals(r), "off-image dabs add nothing: " + off);
        Brush.Rect corner = brush.begin(img, 10, 10);
        assertEquals(9, corner.x() + corner.width() - 1);
        assertEquals(9, corner.y() + corner.height() - 1);
    }
}
