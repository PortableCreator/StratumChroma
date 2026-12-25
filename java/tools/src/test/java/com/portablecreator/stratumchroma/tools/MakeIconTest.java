package com.portablecreator.stratumchroma.tools;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The ICNS writer on given bytes, so it needs no display. */
class MakeIconTest {
    @Test
    void icnsHasIc08Ic09Ic10WithTheirLengths() {
        byte[] p256 = {1, 2, 3}, p512 = {4, 5, 6, 7, 8}, p1024 = {9};
        ByteBuffer b = ByteBuffer.wrap(MakeIcon.icns(p256, p512, p1024));
        assertEquals("icns", type(b));
        assertEquals(8 + 3 * 8 + 3 + 5 + 1, b.getInt());
        assertEquals(b.capacity(), 8 + 3 * 8 + 3 + 5 + 1);
        String[] types = {"ic08", "ic09", "ic10"};
        byte[][] pngs = {p256, p512, p1024};
        for (int i = 0; i < 3; i++) {
            assertEquals(types[i], type(b));
            assertEquals(8 + pngs[i].length, b.getInt());
            byte[] got = new byte[pngs[i].length];
            b.get(got);
            assertArrayEquals(pngs[i], got);
        }
        assertEquals(0, b.remaining());
    }

    private static String type(ByteBuffer b) {
        byte[] t = new byte[4];
        b.get(t);
        return new String(t, StandardCharsets.US_ASCII);
    }
}
