package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Effects.Effect;
import com.portablecreator.stratumchroma.core.Types.Cleanup;
import com.portablecreator.stratumchroma.core.Types.RawImage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The image editor's Effects (#76 E8, Java only, so no golden fixture). */
class EffectsTest {
    static final int W = 9, H = 9;

    /** 9 x 9 white (250, 250, 250) with a 3 x 3 white (255) square enclosed by a black ring in the middle. */
    static RawImage framed() {
        byte[] d = new byte[W * H * 4];
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                int o = (y * W + x) * 4;
                boolean ring = x >= 2 && x <= 6 && y >= 2 && y <= 6 && !(x >= 3 && x <= 5 && y >= 3 && y <= 5);
                int v = ring ? 0 : x >= 3 && x <= 5 && y >= 3 && y <= 5 ? 255 : 250;
                d[o] = d[o + 1] = d[o + 2] = (byte) v;
                d[o + 3] = (byte) 255;
            }
        return new RawImage(W, H, d);
    }

    static int alpha(RawImage img, int x, int y) { return img.data()[(y * img.width() + x) * 4 + 3] & 0xff; }

    static int clear(RawImage img) {
        int n = 0;
        for (int p = 0; p < img.width() * img.height(); p++) if (img.data()[p * 4 + 3] == 0) n++;
        return n;
    }

    @Test
    void transparentEverywhereWithinTolerance() {
        RawImage src = framed();
        RawImage out = Effects.apply(src, List.of(Effect.transparent("#ffffff", 0, false)));
        assertEquals(9, clear(out), "0 % is exact: the inner square only");
        out = Effects.apply(src, List.of(Effect.transparent("#ffffff", 2, false)));
        assertEquals(W * H - 16, clear(out), "5 / 255 is under 2 %: both whites, not the ring");
        assertEquals(255, alpha(src, 4, 4), "the input is untouched");
        assertEquals(250, out.data()[0] & 0xff, "RGB is kept under the cleared pixel");
    }

    @Test
    void backgroundOnlyKeepsWhatTheRingEncloses() {
        RawImage out = Effects.apply(framed(), List.of(Effect.transparent("#ffffff", 2, true)));
        assertEquals(W * H - 16 - 9, clear(out), "the border-connected white only");
        assertEquals(255, alpha(out, 4, 4), "the enclosed white stays");
        assertEquals(0, alpha(out, 0, 0));
    }

    @Test
    void backgroundOnlyFloodsThroughClearPixels() {
        RawImage src = framed();
        byte[] d = src.data().clone();
        // A clear gap in the ring at (2, 4): the inner square is now reachable.
        d[(4 * W + 2) * 4 + 3] = 0;
        RawImage out = Effects.apply(new RawImage(W, H, d), List.of(Effect.transparent("#ffffff", 2, true)));
        assertEquals(0, alpha(out, 4, 4));
    }

    @Test
    void oldKeysFloodTogether() {
        // A baked checker of 8 px squares, both shades keyed with Background only (#53, #55): one shade's squares
        // touch only at corners, so only a flood across both keys reaches every square.
        int n = 64;
        byte[] d = new byte[n * n * 4];
        for (int p = 0; p < n * n; p++) {
            int v = ((p % n) / 8 + (p / n) / 8) % 2 == 0 ? 0xff : 0xcc;
            d[p * 4] = d[p * 4 + 1] = d[p * 4 + 2] = (byte) v;
            d[p * 4 + 3] = (byte) 255;
        }
        Cleanup keys = new Cleanup(0, 0, "bilateral", 0, 0, 50, 0, 50, 0, List.of("#ffffff", "#cccccc"), true);
        assertEquals(n * n, clear(Effects.apply(new RawImage(n, n, d), Effects.fromSettings(keys))));
    }

    @Test
    void replaceRecolorsAndKeepsAlpha() {
        RawImage src = framed();
        byte[] d = src.data().clone();
        d[3] = (byte) 128;
        RawImage out = Effects.apply(new RawImage(W, H, d), List.of(Effect.replace("#000000", "#ff0000", 0)));
        int o = (2 * W + 2) * 4;
        assertEquals(255, out.data()[o] & 0xff);
        assertEquals(0, out.data()[o + 1] & 0xff);
        assertEquals(255, out.data()[o + 3] & 0xff);
        out = Effects.apply(new RawImage(W, H, d), List.of(Effect.replace("#fafafa", "#00ff00", 0)));
        assertEquals(128, out.data()[3] & 0xff, "alpha kept");
        assertEquals(255, out.data()[1] & 0xff);
    }

    @Test
    void filtersKeepAlphaAndOffIsTheSameImage() {
        RawImage src = framed();
        byte[] d = src.data().clone();
        for (int x = 0; x < W; x++) d[x * 4 + 3] = 0;
        RawImage img = new RawImage(W, H, d);
        for (Effect e : List.of(Effect.noise(60, "bilateral"), Effect.noise(60, "median"), Effect.sharpen(50), Effect.contrast(50), Effect.flatten(8))) {
            RawImage out = Effects.apply(img, List.of(e));
            for (int p = 0; p < W * H; p++) assertEquals(d[p * 4 + 3], out.data()[p * 4 + 3], e + " keeps alpha");
        }
        assertSame(img, Effects.apply(img, List.of(Effect.sharpen(0))));
        assertSame(img, Effects.apply(img, List.of()));
        assertSame(img, Effects.applyCached(img, List.of()));
        List<Effect> fx = List.of(Effect.noise(30, "bilateral"), Effect.replace("#000000", "#ff0000", 0));
        assertSame(Effects.applyCached(img, fx), Effects.applyCached(img, List.copyOf(fx)), "a replay is cached by image and list");
    }

    @Test
    void effectsApplyInOrder() {
        RawImage src = framed();
        List<Effect> a = List.of(Effect.replace("#000000", "#ffffff", 0), Effect.transparent("#ffffff", 0, false));
        List<Effect> b = List.of(Effect.transparent("#ffffff", 0, false), Effect.replace("#000000", "#ffffff", 0));
        assertEquals(25, clear(Effects.apply(src, a)), "the ring became white, then cleared");
        assertEquals(9, clear(Effects.apply(src, b)));
    }

    @Test
    void oldSettingsBecomeEffects() {
        assertEquals(List.of(), Effects.fromSettings(Types.DEFAULT_CLEANUP));
        Cleanup guidedOff = new Cleanup(0, 0, "guided", 0, 0, 50, 0, 50, 0, List.of(), true);
        assertEquals(List.of(), Effects.fromSettings(guidedOff), "a method or Background only alone does nothing");
        Cleanup c = new Cleanup(20, 40, "median", 30, 6, 70, 10, 60, 0.4, List.of("#FFFFFF", "#000000"), true);
        String l = Effects.FROM_PROJECT;
        assertEquals(List.of(
                Effect.transparent(List.of("#FFFFFF", "#000000"), Effects.KEY_TOLERANCE, true).labelled(l),
                Effect.contrast(20).labelled(l), Effect.noise(40, "median").labelled(l),
                Effect.sharpen(30).labelled(l), Effect.flatten(6).labelled(l)), Effects.fromSettings(c));
        assertEquals(new Cleanup(0, 0, "bilateral", 0, 0, 70, 10, 60, 0.4, List.of(), false), Effects.withoutEffectSettings(c),
                "the clean-up that stays a setting is kept");
    }
}
