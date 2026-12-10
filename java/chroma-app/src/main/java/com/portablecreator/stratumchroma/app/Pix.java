package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Types.RawImage;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;

import java.io.ByteArrayInputStream;

/** Pictures in and out: a decoded file as a RawImage (RGBA, straight alpha), and RGBA bytes as an Image. */
final class Pix {
    private Pix() {}

    /** Decodes PNG / JPG / GIF / BMP through JavaFX. */
    static RawImage decode(byte[] file) {
        Image img = new Image(new ByteArrayInputStream(file));
        if (img.isError() || img.getWidth() <= 0) throw new IllegalArgumentException("not an image this app can read");
        int w = (int) img.getWidth(), h = (int) img.getHeight();
        int[] argb = new int[w * h];
        PixelReader r = img.getPixelReader();
        r.getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), argb, 0, w);
        byte[] rgba = new byte[w * h * 4];
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i];
            rgba[i * 4] = (byte) (c >> 16);
            rgba[i * 4 + 1] = (byte) (c >> 8);
            rgba[i * 4 + 2] = (byte) c;
            rgba[i * 4 + 3] = (byte) (c >>> 24);
        }
        return new RawImage(w, h, rgba);
    }

    static Image image(byte[] rgba, int w, int h) {
        if (rgba == null || w <= 0 || h <= 0) return null;
        WritableImage img = new WritableImage(w, h);
        int[] argb = new int[w * h];
        for (int i = 0; i < argb.length; i++)
            argb[i] = (rgba[i * 4 + 3] & 0xff) << 24 | (rgba[i * 4] & 0xff) << 16 | (rgba[i * 4 + 1] & 0xff) << 8 | (rgba[i * 4 + 2] & 0xff);
        img.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), argb, 0, w);
        return img;
    }

    static Image image(RawImage r) { return r == null ? null : image(r.data(), r.width(), r.height()); }

    /**
     * The picture no larger than `maxSide` on its long side, each pixel the mean of the block it covers
     * (alpha-weighted, so clear pixels don't darken edges): a pane holds only the pixels it can show (#180).
     */
    static Image scaled(RawImage r, int maxSide) {
        if (r == null) return null;
        int w = r.width(), h = r.height();
        double k = Math.min(1, (double) maxSide / Math.max(w, h));
        if (k >= 1) return image(r);
        int sw = Math.max(1, (int) Math.round(w * k)), sh = Math.max(1, (int) Math.round(h * k));
        byte[] d = r.data();
        int[] argb = new int[sw * sh];
        for (int y = 0; y < sh; y++) {
            int y0 = (int) ((long) y * h / sh), y1 = Math.max(y0 + 1, (int) ((long) (y + 1) * h / sh));
            for (int x = 0; x < sw; x++) {
                int x0 = (int) ((long) x * w / sw), x1 = Math.max(x0 + 1, (int) ((long) (x + 1) * w / sw));
                long sr = 0, sg = 0, sb = 0, sa = 0;
                for (int yy = y0; yy < y1; yy++)
                    for (int xx = x0; xx < x1; xx++) {
                        int i = (yy * w + xx) * 4, a = d[i + 3] & 0xff;
                        sr += (long) (d[i] & 0xff) * a;
                        sg += (long) (d[i + 1] & 0xff) * a;
                        sb += (long) (d[i + 2] & 0xff) * a;
                        sa += a;
                    }
                int n = (x1 - x0) * (y1 - y0);
                argb[y * sw + x] = sa == 0 ? 0 : (int) (sa / n) << 24 | (int) (sr / sa) << 16 | (int) (sg / sa) << 8 | (int) (sb / sa);
            }
        }
        WritableImage img = new WritableImage(sw, sh);
        img.getPixelWriter().setPixels(0, 0, sw, sh, PixelFormat.getIntArgbInstance(), argb, 0, sw);
        return img;
    }
}
