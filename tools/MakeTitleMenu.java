import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayDeque;
import javax.imageio.ImageIO;

/**
 * The title's list with OPTION in the place of CREDIT, for English and Japanese: java tools/MakeTitleMenu.java assets/img
 *
 *   title_menu.png     240x136, clear: NEW GAME, CONTINUE, OPTION, QUIT, one every 32 rows as in title.png, which they are lifted off;
 *                      OPTION is put together from CONTINUE's letters, its P being CREDIT's R without the leg
 *   option_lang.png    130x24, LANGUAGE for the options panel, in the manner of the words above it
 *
 * They go over title_zh.png, the title without its list (MakeChinesePictures.java, which also writes the Chinese list).
 */
public class MakeTitleMenu {
    static final int W = 240, X = 205, STEP = 32;
    static BufferedImage title;

    static boolean blue(int c) { return (c & 255) > (c >> 16 & 255) + 40; }
    static boolean dark(int c) { return (c >> 16 & 255) + (c >> 8 & 255) + (c & 255) < 90; }

    /** The letters of a box of the title: what is blue or black there and hangs together, the panel's grain left out. */
    static BufferedImage lift(int x, int y, int w, int h) {
        boolean[][] m = new boolean[w][h], done = new boolean[w][h];
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            int c = title.getRGB(x + i, y + j), r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
            m[i][j] = blue(c) || dark(c) || (b > r + 6 && r + g + b > 420);
        }
        BufferedImage o = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            if (!m[i][j] || done[i][j]) continue;
            java.util.List<int[]> part = new java.util.ArrayList<>();
            ArrayDeque<int[]> todo = new ArrayDeque<>();
            todo.add(new int[]{i, j});
            done[i][j] = true;
            while (!todo.isEmpty()) {
                int[] at = todo.poll();
                part.add(at);
                for (int p = -1; p <= 1; p++) for (int q = -1; q <= 1; q++) {
                    int a = at[0] + p, b = at[1] + q;
                    if (a < 0 || b < 0 || a >= w || b >= h || !m[a][b] || done[a][b]) continue;
                    done[a][b] = true;
                    todo.add(new int[]{a, b});
                }
            }
            if (part.size() > 20) for (int[] at : part) o.setRGB(at[0], at[1], title.getRGB(x + at[0], y + at[1]));
        }
        return o;
    }

    public static void main(String[] a) throws Exception {
        System.setProperty("java.awt.headless", "true");
        File img = new File(a[0]);
        title = ImageIO.read(new File(img, "title.png"));
        BufferedImage o = new BufferedImage(W, 4 * STEP + 8, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = o.createGraphics();
        // the letters stand 32 rows apart in the title, from x 228
        int left = 228 - X;
        int[] from = {232, 264, -1, 328};
        for (int i = 0; i < 4; i++) if (from[i] > 0) g.drawImage(lift(228, from[i], 194, i == 3 ? 34 : 32), left, STEP * i, null);
        BufferedImage row = lift(228, 264, 182, 32), r = lift(228 + 27, 296, 22, 32);
        for (int y = 15; y < 32; y++) for (int x = 11; x < 22; x++) r.setRGB(x, y, 0);
        int x = left + 4, y = 2 * STEP;
        g.drawImage(row.getSubimage(28, 0, 25, 32), x, y, null);
        g.drawImage(r, x + 25, y, null);
        g.drawImage(row.getSubimage(76, 0, 21, 32), x + 45, y, null);
        g.drawImage(row.getSubimage(97, 0, 9, 32), x + 66, y, null);
        g.drawImage(row.getSubimage(28, 0, 25, 32), x + 76, y, null);
        g.drawImage(row.getSubimage(108, 0, 21, 32), x + 102, y, null);
        ImageIO.write(o, "png", new File(img, "title_menu.png"));

        // LANGUAGE: light from the upper left on a gold face, like SPEED and MUSIC
        Font f = new Font("Times New Roman", Font.PLAIN, 25);
        f = f.deriveFont(java.util.Map.of(java.awt.font.TextAttribute.TRACKING, -0.05));
        BufferedImage w = new BufferedImage(130, 24, BufferedImage.TYPE_INT_ARGB);
        g = w.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        Shape word = new java.awt.font.TextLayout("LANGUAGE", f, g.getFontRenderContext()).getOutline(null);
        double wide = word.getBounds2D().getWidth(), fit = Math.min(1, 126 / wide);
        java.awt.geom.AffineTransform t = java.awt.geom.AffineTransform.getTranslateInstance((130 - wide * fit) / 2, 20);
        t.scale(fit, 1);
        word = t.createTransformedShape(word);
        g.setStroke(new BasicStroke(0.4f));
        for (int k = 0; k < 3; k++) {
            g.setTransform(java.awt.geom.AffineTransform.getTranslateInstance(k == 0 ? 0.8 : k == 1 ? -0.7 : 0, k == 0 ? 0.8 : k == 1 ? -0.7 : 0));
            g.setPaint(new Color(k == 0 ? 0x4C4228 : k == 1 ? 0xF4F0E4 : 0x988A5E));
            g.fill(word);
            if (k == 2) continue;
            g.draw(word);
        }
        java.util.Random dice = new java.util.Random(5);
        for (int i = 0; i < 130; i++) for (int j = 0; j < 24; j++) {
            int c = w.getRGB(i, j), n = dice.nextInt(25) - 12, v = c >>> 24;
            for (int k = 16; k >= 0; k -= 8) v = v << 8 | Math.max(0, Math.min(255, (c >> k & 255) + n));
            w.setRGB(i, j, v);
        }
        ImageIO.write(w, "png", new File(img, "option_lang.png"));
    }
}
