import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * backdrop.png, 1100x432: the red fire behind the original's title, without its lettering, as wide as the widest
 * phone. The original paints the same fire twice with the logo at two heights (title and ST_BG), so each fills in
 * what the logo hides in the other; the little that both hide is taken from the fire nearby. Beside the middle 640
 * it goes on mirrored, so the title picture lies on it without a seam.
 *
 * Usage: java tools/MakeBackdrop.java assets/img
 */
public class MakeBackdrop {
    static final int W = 640, H = 432, WIDE = 1100;

    static boolean in(int x, int y, int... r) { return x >= r[0] && y >= r[1] && x < r[2] && y < r[3]; }

    /** How far outside both hidden places a point is, 0 inside one. */
    static double away(int x, int y) {
        double best = 99;
        for (int[] r : new int[][]{{28, 118, 612, 196}, {190, 203, 450, 285}}) {
            double dx = Math.max(0, Math.max(r[0] - x, x - r[2] + 1)), dy = Math.max(0, Math.max(r[1] - y, y - r[3] + 1));
            best = Math.min(best, Math.hypot(dx, dy));
        }
        return best;
    }

    public static void main(String[] a) throws Exception {
        BufferedImage title = ImageIO.read(new File(a[0], "title.png")), other = ImageIO.read(new File(a[0], "ui/ST_BG_00.png"));
        int[][] clean = new int[H][W];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            boolean hidden = in(x, y, 28, 26, 612, 196) || in(x, y, 190, 203, 450, 385) || in(x, y, 170, 410, 470, H);
            clean[y][x] = (hidden ? other : title).getRGB(x, y);
        }
        BufferedImage out = new BufferedImage(WIDE, H, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < H; y++) for (int i = 0; i < WIDE; i++) {
            int x = i - (WIDE - W) / 2;
            if (x < 0) x = -1 - x;
            if (x >= W) x = 2 * W - 1 - x;
            double keep = Math.min(1, away(x, y) / 28);
            int c = clean[y][x];
            if (keep < 1) {
                keep = keep * keep * (3 - 2 * keep);
                boolean menu = y > 224 || y > 199 && x > 200 && x < 440;
                int from = !menu ? Math.max(0, y - 110) : y + 85, s = clean[from][x], mixed = 0;
                for (int k = 16; k >= 0; k -= 8) mixed = mixed << 8 | (int) Math.round((c >> k & 255) * keep + (s >> k & 255) * (1 - keep));
                c = mixed;
            }
            out.setRGB(i, y, c);
        }
        ImageIO.write(out, "png", new File(a[0], "backdrop.png"));
    }
}
