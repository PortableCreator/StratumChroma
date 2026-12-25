package com.portablecreator.stratumchroma.tools;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/**
 * {@code ./gradlew :tools:icon}: renders chroma-app/icons/icon.svg into the app's icons, and sample.svg into the
 * tour's sample.png (#62). The outputs are committed (package.sh and the app read them); re-run after editing
 * either SVG. WebView draws them, since both use text and icon.svg a gradient, which SVGPath cannot.
 * <ul>
 *   <li>resources .../app/icon-{16,32,48,256}.png: the window's icons (Stage.getIcons)</li>
 *   <li>icons/icon.ico (PNG in ICO, 16 to 256), icon.png (Linux, 256), icon.icns (macOS: ic08, ic09, ic10: 256, 512, 1024)</li>
 *   <li>icons/*Logo.png: the MSIX tiles, the icon centred on a clear tile of the tile's shape</li>
 *   <li>resources .../app/sample.png: sample.svg on a 512 px canvas</li>
 * </ul>
 */
public final class MakeIcon extends Application {
    static final int[] ICO = {16, 24, 32, 48, 64, 128, 256};
    static final int[] WINDOW = {16, 32, 48, 256};
    static final Object[][] TILES = {{"StoreLogo", 50, 50}, {"Square44x44Logo", 44, 44}, {"Square150x150Logo", 150, 150}, {"Wide310x150Logo", 310, 150}};
    /** Rendered at 4x and downsampled, so the small sizes stay crisp. */
    static final int FULL = 1024;
    static Path repo;

    public static void main(String[] args) {
        repo = Path.of(args[0]);
        launch(args);
    }

    @Override
    public void start(Stage stage) throws Exception {
        stage.initStyle(StageStyle.TRANSPARENT);
        stage.setX(-FULL * 2); // off screen: a snapshot needs a shown scene, not a visible one
        stage.setY(-FULL * 2);
        stage.show();
        Path icons = repo.resolve("java/chroma-app/icons");
        Path res = repo.resolve("java/chroma-app/src/main/resources/com/portablecreator/stratumchroma/app");
        String iconSvg = Files.readString(icons.resolve("icon.svg")), sampleSvg = Files.readString(icons.resolve("sample.svg"));
        render(stage, iconSvg, FULL, full -> {
            BufferedImage big = toAwt(full, BufferedImage.TYPE_INT_ARGB_PRE);
            Map<Integer, byte[]> png = new LinkedHashMap<>();
            for (int s : ICO) png.put(s, png(resize(big, s)));
            for (int s : WINDOW) write(res.resolve("icon-" + s + ".png"), png.get(s));
            write(icons.resolve("icon.ico"), ico(png));
            write(icons.resolve("icon.png"), png.get(256));
            write(icons.resolve("icon.icns"), icns(png.get(256), png(resize(big, 512)), png(big)));
            for (Object[] t : TILES) write(icons.resolve(t[0] + ".png"), png(tile(big, (int) t[1], (int) t[2])));
            System.out.println("icons written: ico " + ICO.length + " sizes, icns, png, " + TILES.length + " tiles, window icons");
            render(stage, sampleSvg, 512, sample -> {
                write(res.resolve("sample.png"), png(toAwt(sample, BufferedImage.TYPE_INT_ARGB)));
                System.out.println("sample.png written");
                Platform.exit();
            });
        });
    }

    /** The SVG drawn px x px on a clear background, the same page make-icon.cjs captured. */
    static void render(Stage stage, String svg, int px, Consumer<Image> done) {
        WebView web = new WebView(); // a fresh one per render: no listener left over
        web.setPageFill(Color.TRANSPARENT);
        web.setMinSize(px, px);
        web.setPrefSize(px, px);
        web.setMaxSize(px, px);
        stage.setScene(new Scene(new Group(web), px, px, Color.TRANSPARENT));
        web.getEngine().getLoadWorker().stateProperty().addListener((o, was, now) -> {
            if (now == Worker.State.FAILED) fail(new IllegalStateException("WebView could not load the SVG"));
            if (now != Worker.State.SUCCEEDED) return;
            PauseTransition beat = new PauseTransition(Duration.millis(600)); // let WebKit lay out and paint
            beat.setOnFinished(e -> {
                try {
                    SnapshotParameters p = new SnapshotParameters();
                    p.setFill(Color.TRANSPARENT);
                    WritableImage img = web.snapshot(p, null);
                    if (img.getWidth() != px || img.getHeight() != px)
                        throw new IllegalStateException("snapshot " + img.getWidth() + "x" + img.getHeight() + ", not " + px);
                    if (opaque(img) == 0) throw new IllegalStateException("snapshot came back empty");
                    done.accept(img);
                } catch (RuntimeException ex) {
                    fail(ex);
                }
            });
            beat.play();
        });
        web.getEngine().loadContent(("<html><head><style>html,body{margin:0;padding:0;background:transparent;width:%1$dpx;"
                + "height:%1$dpx;overflow:hidden}svg{display:block;width:%1$dpx;height:%1$dpx}</style></head><body>%2$s</body></html>")
                .formatted(px, svg));
    }

    private static void fail(Throwable t) {
        t.printStackTrace();
        Platform.exit();
        System.exit(1);
    }

    private static int opaque(Image img) {
        int n = 0;
        for (int y = 0; y < img.getHeight(); y += 8)
            for (int x = 0; x < img.getWidth(); x += 8) if ((img.getPixelReader().getArgb(x, y) >>> 24) != 0) n++;
        return n;
    }

    static BufferedImage toAwt(Image fx, int type) {
        int w = (int) fx.getWidth(), h = (int) fx.getHeight();
        int[] argb = new int[w * h];
        fx.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), argb, 0, w); // not premultiplied
        BufferedImage b = new BufferedImage(w, h, type);
        b.setRGB(0, 0, w, h, argb, 0, w);
        return b;
    }

    /** Halves (bilinear at exactly 1/2 is a 2x2 box) while that fits, then one bilinear step; premultiplied, so
     *  clear edges do not darken. */
    static BufferedImage resize(BufferedImage src, int size) {
        BufferedImage cur = src;
        int w = src.getWidth();
        while (w / 2 >= size) cur = scale(cur, w /= 2);
        return w == size ? cur : scale(cur, size);
    }

    private static BufferedImage scale(BufferedImage s, int n) {
        BufferedImage d = new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = d.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(s, 0, 0, n, n, null);
        g.dispose();
        return d;
    }

    static BufferedImage tile(BufferedImage big, int w, int h) {
        int side = Math.min(w, h);
        BufferedImage t = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = t.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.drawImage(resize(big, side), (w - side) >> 1, (h - side) >> 1, null);
        g.dispose();
        return t;
    }

    /** ICO holding one PNG per size; Vista and later read PNG at every size. */
    static byte[] ico(Map<Integer, byte[]> images) {
        int n = images.size(), offset = 6 + 16 * n;
        ByteBuffer b = ByteBuffer.allocate(offset + images.values().stream().mapToInt(x -> x.length).sum()).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) 0).putShort((short) 1).putShort((short) n); // reserved, type icon, count
        for (var e : images.entrySet()) {
            byte s = (byte) (e.getKey() >= 256 ? 0 : e.getKey()); // 0 means 256
            b.put(s).put(s).put((byte) 0).put((byte) 0).putShort((short) 1).putShort((short) 32).putInt(e.getValue().length).putInt(offset);
            offset += e.getValue().length;
        }
        images.values().forEach(b::put);
        return b.array();
    }

    /** 'icns' and its length, then 'ic08', 'ic09' and 'ic10' entries (256, 512 and 1024 px PNGs), each with its length; big-endian. */
    static byte[] icns(byte[] png256, byte[] png512, byte[] png1024) {
        String[] types = {"ic08", "ic09", "ic10"};
        byte[][] pngs = {png256, png512, png1024};
        int total = 8;
        for (byte[] p : pngs) total += 8 + p.length;
        ByteBuffer b = ByteBuffer.allocate(total).put("icns".getBytes(US_ASCII)).putInt(total);
        for (int i = 0; i < pngs.length; i++) b.put(types[i].getBytes(US_ASCII)).putInt(8 + pngs[i].length).put(pngs[i]);
        return b.array();
    }

    static byte[] png(BufferedImage img) {
        BufferedImage argb = img;
        if (img.getType() != BufferedImage.TYPE_INT_ARGB) { // PNG stores straight alpha
            argb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = argb.createGraphics();
            g.setComposite(AlphaComposite.Src);
            g.drawImage(img, 0, 0, null);
            g.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(argb, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void write(Path p, byte[] bytes) {
        try {
            Files.createDirectories(p.getParent());
            Files.write(p, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
