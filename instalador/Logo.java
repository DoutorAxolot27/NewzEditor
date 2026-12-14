import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Claquete com a parte de cima em fita de filme. Gera os PNGs da logo e o .ico do instalador. */
public class Logo {
    static final Color GREEN = new Color(0xA6, 0xCF, 0x2C), GREEN_DARK = new Color(0x7D, 0xA3, 0x12);

    static BufferedImage draw(int size, Color strip, Color holes, boolean icon) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 256.0, size / 256.0);
        if (icon) {
            g.setColor(new Color(0x1B, 0x1D, 0x23));
            g.fill(new RoundRectangle2D.Double(0, 0, 256, 256, 56, 56));
        }
        double x = 34, w = 188;
        // corpo
        g.setPaint(new GradientPaint(0, 120, GREEN, 0, 226, GREEN_DARK));
        g.fill(new RoundRectangle2D.Double(x, 118, w, 104, 22, 22));
        // play no corpo
        Path2D play = new Path2D.Double();
        play.moveTo(112, 150); play.lineTo(112, 200); play.lineTo(154, 175); play.closePath();
        g.setColor(strip);
        g.fill(play);
        // faixa fixa (fita de filme) em cima do corpo
        filmStrip(g, x, 112, w, 34, strip, holes);
        // braço que abre (fita de filme), girado na dobradiça da esquerda
        AffineTransform keep = g.getTransform();
        g.rotate(Math.toRadians(-17), x + 4, 108);
        filmStrip(g, x, 70, w, 34, strip, holes);
        g.setTransform(keep);
        // dobradiça
        g.setColor(GREEN);
        g.fill(new Ellipse2D.Double(x - 6, 100, 18, 18));
        g.dispose();
        return img;
    }

    static void filmStrip(Graphics2D g, double x, double y, double w, double h, Color strip, Color holes) {
        g.setColor(strip);
        g.fill(new RoundRectangle2D.Double(x, y, w, h, 10, 10));
        g.setColor(holes);
        int n = 9;
        double step = (w - 16) / n, hs = 7;
        for (int i = 0; i < n; i++) {
            double hx = x + 8 + i * step + (step - hs) / 2;
            g.fill(new RoundRectangle2D.Double(hx, y + 4, hs, hs - 1, 3, 3));
            g.fill(new RoundRectangle2D.Double(hx, y + h - 4 - (hs - 1), hs, hs - 1, 3, 3));
        }
        // quadrinhos da fita
        g.setColor(new Color(holes.getRed(), holes.getGreen(), holes.getBlue(), 70));
        int frames = 4;
        double fw = (w - 16 - (frames - 1) * 6) / frames;
        for (int i = 0; i < frames; i++)
            g.fill(new RoundRectangle2D.Double(x + 8 + i * (fw + 6), y + 12.5, fw, h - 25, 3, 3));
    }

    static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(img, "png", o);
        return o.toByteArray();
    }

    /** .ico com imagens PNG dentro (Windows Vista em diante). */
    static void ico(Path out, int... sizes) throws IOException {
        java.util.List<byte[]> imgs = new ArrayList<>();
        for (int s : sizes) imgs.add(png(draw(s, new Color(0xF4, 0xF4, 0xF6), new Color(0x22, 0x25, 0x2C), true)));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        java.nio.ByteBuffer head = java.nio.ByteBuffer.allocate(6 + 16 * sizes.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        head.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);
        int offset = 6 + 16 * sizes.length;
        for (int i = 0; i < sizes.length; i++) {
            int s = sizes[i];
            head.put((byte) (s >= 256 ? 0 : s)).put((byte) (s >= 256 ? 0 : s)).put((byte) 0).put((byte) 0);
            head.putShort((short) 1).putShort((short) 32).putInt(imgs.get(i).length).putInt(offset);
            offset += imgs.get(i).length;
        }
        o.write(head.array());
        for (byte[] b : imgs) o.write(b);
        Files.write(out, o.toByteArray());
    }

    public static void main(String[] a) throws IOException {
        Path res = Path.of(a[0]), pack = Path.of(a[1]);
        Files.createDirectories(pack);
        Color dark = new Color(0x22, 0x25, 0x2C), light = new Color(0xF4, 0xF4, 0xF6);
        ImageIO.write(draw(256, light, dark, false), "png", res.resolve("logo-claro.png").toFile());   // para o tema escuro
        ImageIO.write(draw(256, dark, light, false), "png", res.resolve("logo-escuro.png").toFile());  // para o tema claro
        ImageIO.write(draw(256, light, dark, true), "png", res.resolve("logo-icone.png").toFile());    // ícone da janela
        ico(pack.resolve("newzeditor.ico"), 256, 64, 48, 32, 16);
        ImageIO.write(draw(512, light, dark, true), "png", pack.resolve("newzeditor-512.png").toFile());
    }
}
