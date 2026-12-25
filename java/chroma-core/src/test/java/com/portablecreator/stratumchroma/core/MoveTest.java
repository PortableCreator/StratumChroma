package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Move.Lifted;
import com.portablecreator.stratumchroma.core.Move.Snapped;
import com.portablecreator.stratumchroma.core.PixelEdit.Mask;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Move Selected Pixels and Move Selection (#78 M1, Java only, so no golden fixture). */
class MoveTest {
    /** w x h, every pixel a different RGB, alpha from a pattern including 0 and partial values. */
    private static RawImage busy(int w, int h) {
        byte[] d = new byte[w * h * 4];
        for (int p = 0; p < w * h; p++) {
            d[p * 4] = (byte) (p * 7);
            d[p * 4 + 1] = (byte) (p * 13);
            d[p * 4 + 2] = (byte) (p * 29);
            d[p * 4 + 3] = (byte) new int[] {255, 0, 128, 255, 40}[p % 5];
        }
        return new RawImage(w, h, d);
    }

    private static int alpha(RawImage img, int x, int y) { return img.data()[(y * img.width() + x) * 4 + 3] & 0xff; }

    private static int red(RawImage img, int x, int y) { return img.data()[(y * img.width() + x) * 4] & 0xff; }

    @Test
    void liftThenPlaceAtZeroRestores() {
        RawImage img = busy(9, 7);
        byte[] before = img.data().clone();
        Mask m = PixelEdit.ellipse(9, 7, 1, 1, 8, 6);
        Lifted l = Move.lift(img, m);
        assertArrayEquals(before, img.data(), "input untouched");
        assertEquals(1, l.piece().x());
        assertEquals(1, l.piece().y());
        assertEquals(7, l.piece().pixels().width());
        assertEquals(5, l.piece().pixels().height());
        for (int y = 0; y < 7; y++)
            for (int x = 0; x < 9; x++) {
                if (m.get(x, y)) assertEquals(0, alpha(l.rest(), x, y));
                else assertEquals(alpha(img, x, y), alpha(l.rest(), x, y));
                assertEquals(red(img, x, y), red(l.rest(), x, y), "RGB kept like erase");
            }
        assertArrayEquals(before, Move.place(l.rest(), l.piece(), 0, 0).data());
    }

    @Test
    void liftNothing() {
        Lifted l = Move.lift(busy(3, 3), PixelEdit.none(3, 3));
        assertNull(l.piece());
    }

    @Test
    void placeMovesAndClipsOffTheEdges() {
        byte[] d = new byte[4 * 4 * 4];
        for (int p = 0; p < 16; p++) { d[p * 4] = (byte) p; d[p * 4 + 3] = (byte) 255; }
        RawImage img = new RawImage(4, 4, d);
        Lifted l = Move.lift(img, PixelEdit.rect(4, 4, 0, 0, 2, 2));
        RawImage moved = Move.place(l.rest(), l.piece(), 3, 3);
        assertEquals(0, red(moved, 3, 3), "the piece's top-left lands on the last pixel");
        assertEquals(255, alpha(moved, 3, 3));
        assertEquals(0, alpha(moved, 0, 0), "left behind clear");
        assertEquals(255, alpha(moved, 2, 2), "untouched");
        assertEquals(10, red(moved, 2, 2));
        RawImage gone = Move.place(l.rest(), l.piece(), -5, 0);
        assertArrayEquals(l.rest().data(), gone.data(), "wholly off the image: dropped");
        RawImage left = Move.place(l.rest(), l.piece(), -1, 0);
        assertEquals(1, red(left, 0, 0), "the piece's second column at x 0");
        assertEquals(255, alpha(left, 0, 1));
        RawImage clear = new RawImage(1, 1, new byte[] {5, 6, 7, 0});
        Move.Piece ghost = new Move.Piece(0, 0, new RawImage(1, 1, new byte[] {9, 9, 9, 0}), PixelEdit.all(1, 1));
        assertArrayEquals(clear.data(), Move.place(clear, ghost, 0, 0).data(), "a clear piece pixel keeps the hidden RGB under it");
    }

    @Test
    void placeComposesPartialAlphaSourceOver() {
        RawImage dst = new RawImage(1, 1, new byte[] {0, 0, (byte) 255, (byte) 255});
        RawImage src = new RawImage(1, 1, new byte[] {(byte) 255, 0, 0, (byte) 128});
        Move.Piece p = new Move.Piece(0, 0, src, PixelEdit.all(1, 1));
        byte[] o = Move.place(dst, p, 0, 0).data();
        assertEquals(128, o[0] & 0xff);
        assertEquals(127, o[2] & 0xff);
        assertEquals(255, o[3] & 0xff);
        RawImage half = new RawImage(1, 1, new byte[] {0, 0, (byte) 255, (byte) 128});
        byte[] h = Move.place(half, p, 0, 0).data();
        assertEquals(192, h[3] & 0xff, "128 + 128 x (1 - 128/255)");
        assertEquals(170, h[0] & 0xff, "255 x 0.502 / 0.752");
        assertEquals(85, h[2] & 0xff, "255 x 0.502 x 0.498 / 0.752");
    }

    @Test
    void translate() {
        Mask m = PixelEdit.rect(5, 4, 0, 0, 2, 2);
        Mask t = Move.translate(m, 2, 1);
        assertEquals(4, t.count());
        assertTrue(t.get(2, 1) && t.get(3, 2));
        assertFalse(t.get(0, 0));
        assertEquals(1, Move.translate(m, -1, -1).count(), "off the edge dropped");
        assertEquals(0, Move.translate(m, 9, 0).count());
    }

    @Test
    void areasAreEightConnectedOpaqueBoxes() {
        int w = 10, h = 6;
        byte[] d = new byte[w * h * 4];
        int[][] on = {{1, 1}, {2, 2}, {3, 3}, {6, 0}, {7, 0}, {6, 1}, {7, 1}, {9, 5}};
        for (int[] c : on) d[(c[1] * w + c[0]) * 4 + 3] = (byte) 255;
        d[(4 * w + 0) * 4 + 3] = 127; // under 128: not opaque
        List<int[]> boxes = Move.areas(new RawImage(w, h, d), 2);
        assertEquals(2, boxes.size(), "the lone pixel at 9,5 is under the minimum");
        assertArrayEquals(new int[] {1, 1, 4, 4}, boxes.get(1), "a diagonal is one area");
        assertArrayEquals(new int[] {6, 0, 8, 2}, boxes.get(0), "scan order: row 0 first");
        assertEquals(3, Move.areas(new RawImage(w, h, d), 1).size());
    }

    @Test
    void snapsToImageCentreAndEdges() {
        // 100 x 80 image; a 10 x 10 box at 44,3: its centre 49 is 1 off the image's 50, its top 3 off 0.
        Snapped s = Move.snap(44, 3, 10, 10, 100, 80, List.of(), new double[0], new double[0], 4);
        assertEquals(1, s.dx());
        assertEquals(-3, s.dy());
        assertEquals("image center", s.guideX().name());
        assertEquals(50, s.guideX().at());
        assertEquals(0, s.guideY().at());
        Snapped r = Move.snap(88, 68, 10, 10, 100, 80, List.of(), new double[0], new double[0], 4);
        assertEquals(2, r.dx(), "right edge to 100");
        assertEquals(2, r.dy(), "bottom edge to 80");
    }

    @Test
    void snapsToAnotherAreaAndGuides() {
        Snapped s = Move.snap(13, 31, 4, 4, 100, 100, List.<int[]>of(new int[] {20, 60, 30, 70}), new double[0], new double[0], 3);
        assertEquals(3, s.dx(), "right 17 to the area's left 20");
        assertEquals("area edge", s.guideX().name());
        assertNull(s.guideY());
        assertEquals(0, s.dy());
        Snapped g = Move.snap(13, 31, 4, 4, 100, 100, List.of(), new double[] {12}, new double[] {36}, 2);
        assertEquals(-1, g.dx(), "left 13 to the guide at 12");
        assertEquals("guide", g.guideX().name());
        assertEquals(1, g.dy(), "bottom 35 to 36");
    }

    @Test
    void snappedOffsetRoundsToWholePixels() {
        Snapped f = Move.snap(13, 31, 4, 4, 100, 100, List.of(), new double[] {12.3}, new double[0], 2);
        assertEquals(-1, f.dx(), "left 13 to a guide at 12.3: -0.7 rounds to -1");
        assertEquals(12.3, f.guideX().at());
        // a 10 px box on a 101 px image: centre 49 to 50.5 is 1.5, rounded to 2, so the centre lands half a px past it.
        Snapped c = Move.snap(44, 30, 10, 10, 101, 101, List.of(), new double[0], new double[0], 4);
        assertEquals(2, c.dx());
        assertEquals(50.5, c.guideX().at());
    }

    @Test
    void nearestWinsAndNothingBeyondTolerance() {
        // left 10 is 2 from a guide at 8; right 20 is 1 from one at 21: the right wins.
        Snapped s = Move.snap(10, 30, 10, 10, 100, 100, List.of(), new double[] {8, 21}, new double[0], 3);
        assertEquals(1, s.dx());
        assertEquals(21, s.guideX().at());
        Snapped none = Move.snap(10, 30, 10, 10, 100, 100, List.of(), new double[] {6, 25}, new double[0], 3);
        assertEquals(0, none.dx());
        assertNull(none.guideX());
        assertNull(none.guideY());
    }
}
