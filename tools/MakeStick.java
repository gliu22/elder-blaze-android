import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Draws the port's own pictures from the original's stone: java tools/MakeStick.java assets/img
 *
 * For each stick style N (0 stone, 1 star, 2 glass, 3 compass, 4 iron, 5 arrows):
 *   stick_base_N  396x396, the ring (198 = the stick's radius)
 *   stick_lit_N   8 frames of 396x396 in a 4x2 sheet, one way glowing
 *   stick_knob_N  2 frames of 192x192: idle and held
 * act_icons, 7x2 cells of 96x96: MOVE's arrow eight ways, then sword, bow and star, and the three again dimmed;
 * aim_mark, 2 frames of 128x64: the tile faced, and the one ATTACK would strike;
 * and ui/MN_ICON_97, the bag of the bar's last slot, and ui/BTNSYS_11, the MENU button (then run MakeChinesePictures for its Chinese copy).
 */
public class MakeStick {
    static final int S = 396, K = 192, STONE = 0, STAR = 1, GLASS = 2, COMPASS = 3, IRON = 4, ARROWS = 5;
    static final double C = S / 2.0, M = K / 2.0;
    static BufferedImage stone, pad, ctl;

    static Graphics2D pen(BufferedImage b) {
        Graphics2D g = b.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g;
    }

    static Color c(int argb) { return new Color(argb, true); }

    static Shape disc(double cx, double cy, double r) { return new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r); }

    static Area ring(double out, double in) {
        Area a = new Area(disc(C, C, out));
        a.subtract(new Area(disc(C, C, in)));
        return a;
    }

    static Paint glow(double x, double y, double r, float[] at, int... argb) {
        Color[] cs = new Color[argb.length];
        for (int i = 0; i < cs.length; i++) cs[i] = c(argb[i]);
        return new RadialGradientPaint(new Point2D.Double(x, y), (float) r, at, cs);
    }

    static Paint slope(float[] at, int... argb) {
        Color[] cs = new Color[argb.length];
        for (int i = 0; i < cs.length; i++) cs[i] = c(argb[i]);
        return new LinearGradientPaint(60, 40, 340, 360, at, cs);
    }

    static void fill(Graphics2D g, Shape s, Paint p) { g.setPaint(p); g.fill(s); }

    static void line(Graphics2D g, Shape s, float w, int argb) {
        g.setStroke(new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setPaint(c(argb));
        g.draw(s);
    }

    static Paint stonePaint() { return new TexturePaint(stone, new Rectangle(0, 0, stone.getWidth(), stone.getHeight())); }

    /** A shape given for the way up, turned to a way. */
    static Shape turned(int dir, double... xy) {
        Path2D p = new Path2D.Double();
        for (int i = 0; i < xy.length; i += 2) {
            if (i == 0) p.moveTo(xy[0], xy[1]);
            else p.lineTo(xy[i], xy[i + 1]);
        }
        p.closePath();
        return turn(dir, p);
    }

    static Shape turn(int dir, Shape s) {
        AffineTransform t = AffineTransform.getTranslateInstance(C, C);
        t.rotate(dir * Math.PI / 4);
        return t.createTransformedShape(s);
    }

    /** A kite pointing outward, like the original pad's gems. */
    static Shape kite(int dir) {
        double half = dir % 2 == 0 ? 17 : 13;
        return turned(dir, 0, -184, half, -156, 0, -139, -half, -156);
    }

    static Shape triangle(int dir) { return turned(dir, 0, -182, 15, -157, -15, -157); }

    /** One point of the compass, and the half of it in shadow. */
    static Shape point(int dir) { return dir % 2 == 0 ? turned(dir, 0, -186, 25, -62, 0, -40, -25, -62) : turned(dir, 0, -158, 18, -66, 0, -40, -18, -66); }

    static Shape half(int dir) { return dir % 2 == 0 ? turned(dir, 0, -186, 25, -62, 0, -40) : turned(dir, 0, -158, 18, -66, 0, -40); }

    /** A slice of a ring. */
    static Shape slice(int dir, double out, double in, double degrees) {
        Area a = new Area(new Arc2D.Double(-out, -out, 2 * out, 2 * out, 90 - degrees / 2, degrees, Arc2D.PIE));
        a.subtract(new Area(new Ellipse2D.Double(-in, -in, 2 * in, 2 * in)));
        return turn(dir, a);
    }

    static Shape arrow(int dir) { return turned(dir, 0, -178, 19, -148, 8, -148, 8, -126, -8, -126, -8, -148, -19, -148); }

    static void base(Graphics2D g, int style) {
        switch (style) {
            case STONE:
                fill(g, disc(C, C, 150), glow(C, C, 150, new float[]{0f, 1f}, 0x5A0A0A10, 0xA5000000));
                fill(g, ring(194, 128), stonePaint());
                fill(g, ring(194, 128), slope(new float[]{0f, 0.5f, 1f}, 0x46FFFFFF, 0x14000000, 0x82000000));
                line(g, disc(C, C, 194), 5, 0xFF14120E);
                line(g, disc(C, C, 128), 5, 0xFF14120E);
                line(g, disc(C, C, 188), 3, 0xFFCDBC82);
                line(g, disc(C, C, 133), 3, 0xFFCDBC82);
                for (int d = 0; d < 8; d++) {
                    line(g, kite(d), 7, 0xFF1E1A12);
                    line(g, kite(d), 4, 0xFFD8C686);
                    fill(g, kite(d), c(0xFF101218));
                }
                break;
            case STAR:
                g.drawImage(pad, 0, 0, S, S, null);
                break;
            case GLASS:
                fill(g, disc(C, C, 190), glow(C, C, 190, new float[]{0f, 0.75f, 1f}, 0x14FFFFFF, 0x24FFFFFF, 0x50FFFFFF));
                line(g, disc(C, C, 190), 9, 0x50000000);
                line(g, disc(C, C, 190), 5, 0xC8FFFFFF);
                for (int d = 0; d < 8; d++) {
                    line(g, triangle(d), 5, 0x64000000);
                    fill(g, triangle(d), c(d % 2 == 0 ? 0xD2FFFFFF : 0x96FFFFFF));
                }
                break;
            case COMPASS:
                fill(g, disc(C, C, 192), glow(C, C, 192, new float[]{0f, 0.7f, 1f}, 0xDC1C2A52, 0xDC101A38, 0xF0080C1C));
                line(g, disc(C, C, 191), 12, 0xFF3A2808);
                line(g, disc(C, C, 191), 7, 0xFFD9A93C);
                line(g, disc(C, C, 188), 2, 0xFFFFF0B4);
                line(g, disc(C, C, 120), 2, 0x96D9A93C);
                for (int k = 1; k >= 0; k--) {
                    for (int d = k; d < 8; d += 2) {
                        fill(g, point(d), c(d % 2 == 0 ? 0xFFF2CE6A : 0xFFB98C34));
                        fill(g, half(d), c(d % 2 == 0 ? 0xFF9A6E1E : 0xFF6E4E14));
                        line(g, point(d), 3, 0xFF2A1C04);
                    }
                }
                break;
            case IRON:
                fill(g, disc(C, C, 150), c(0xB4000000));
                fill(g, ring(194, 124), slope(new float[]{0f, 0.5f, 1f}, 0xFF6A6E78, 0xFF30333A, 0xFF121317));
                line(g, disc(C, C, 194), 4, 0xFF08080A);
                line(g, disc(C, C, 124), 5, 0xFF08080A);
                line(g, disc(C, C, 188), 2, 0x82C8CCD8);
                for (int d = 0; d < 8; d++) {
                    Shape s = slice(d, 178, 140, 22);
                    line(g, s, 6, 0xFF08080A);
                    fill(g, s, c(0xFF4A0C10));
                    double a = (d + 0.5) * Math.PI / 4, x = C + 159 * Math.sin(a), y = C - 159 * Math.cos(a);
                    fill(g, disc(x, y, 8), c(0xFF08080A));
                    fill(g, disc(x, y, 6), glow(x - 2, y - 2, 8, new float[]{0f, 1f}, 0xFFC8CCD8, 0xFF3A3D46));
                }
                break;
            default:
                for (int d = 0; d < 8; d++) {
                    Shape s = slice(d, 192, 100, 38);
                    fill(g, s, c(0xBE14181F));
                    line(g, s, 3, 0xC8A9B4C4);
                    fill(g, arrow(d), c(0xF0E6ECF4));
                }
        }
    }

    static void lit(Graphics2D g, int style, int d) {
        double a = d * Math.PI / 4, x = C + 160 * Math.sin(a), y = C - 160 * Math.cos(a);
        float[] two = {0f, 1f};
        switch (style) {
            case STONE:
                fill(g, disc(x, y, 62), glow(x, y, 62, two, 0xBE5AFF6E, 0x0028C83C));
                fill(g, kite(d), c(0xFF46EB5A));
                line(g, kite(d), 4, 0xFFE1FFD7);
                break;
            case STAR:
                // the original's own lit gems: the small one red, the large one green (WND_CTL frames 1-8 and 9-16)
                for (int f : new int[]{d + 1, d + 9}) {
                    BufferedImage part = ctl.getSubimage(f % 16 * 160, f / 16 * 160, 160, 160);
                    g.drawImage(part, 0, 0, S, S, null);
                }
                break;
            case GLASS:
                fill(g, slice(d, 188, 100, 45), glow(C, C, 188, new float[]{0f, 0.55f, 1f}, 0x0064C8FF, 0x1464C8FF, 0xC864C8FF));
                fill(g, triangle(d), Color.WHITE);
                break;
            case COMPASS:
                fill(g, disc(x, y, 70), glow(x, y, 70, two, 0xB4FFF0A0, 0x00FFC832));
                // only the outer part, so the word on the knob stays clear
                g.clip(ring(198, 122));
                fill(g, point(d), c(0xFFFFF6C8));
                line(g, point(d), 4, 0xFFFFFFFF);
                break;
            case IRON:
                fill(g, disc(x, y, 66), glow(x, y, 66, two, 0xC8FF5A3C, 0x00FF2814));
                fill(g, slice(d, 178, 140, 22), c(0xFFFF4632));
                line(g, slice(d, 178, 140, 22), 3, 0xFFFFDCC8);
                break;
            default:
                fill(g, slice(d, 192, 100, 38), c(0xF0F5A623));
                line(g, slice(d, 192, 100, 38), 4, 0xFFFFE9B8);
                fill(g, arrow(d), c(0xFF201404));
        }
    }

    static void knob(Graphics2D k, int style, boolean held) {
        float[] three = {0f, 0.5f, 1f};
        if (style != GLASS) fill(k, disc(M, M + 1, 95), glow(M, M + 6, 95, new float[]{0.8f, 1f}, 0xAA000000, 0));
        switch (style) {
            case GLASS:
                fill(k, disc(M, M, 84), held ? glow(M, M, 84, new float[]{0f, 1f}, 0xD264C8FF, 0xBE2882DC) : glow(M, M, 84, new float[]{0f, 1f}, 0x78506478, 0x96A0AAB4));
                line(k, disc(M, M, 84), 9, 0x50000000);
                line(k, disc(M, M, 84), 5, 0xE6FFFFFF);
                return;
            case COMPASS:
                fill(k, disc(M, M, 86), glow(M - 28, M - 34, 135, three, 0xFFFFF2B8, 0xFFD9A93C, 0xFF5E400C));
                line(k, disc(M, M, 86), 4, 0xFF2A1C04);
                fill(k, disc(M, M, 64), held ? glow(M - 18, M - 22, 88, three, 0xFF5A78C8, 0xFF24387C, 0xFF0C1636) : glow(M - 18, M - 22, 88, three, 0xFF324478, 0xFF141E42, 0xFF060A1A));
                line(k, disc(M, M, 64), 4, 0xFF4A3208);
                return;
            case IRON:
                fill(k, disc(M, M, 86), glow(M - 28, M - 34, 135, three, 0xFF8A8E9A, 0xFF383B44, 0xFF0E0F12));
                line(k, disc(M, M, 86), 4, 0xFF08080A);
                fill(k, disc(M, M, 62), held ? glow(M - 18, M - 22, 88, three, 0xFFFFA08C, 0xFFE62A1E, 0xFF6E0808) : glow(M - 18, M - 22, 88, three, 0xFFE65046, 0xFF96100E, 0xFF320204));
                line(k, disc(M, M, 62), 5, 0xFF08080A);
                break;
            case ARROWS:
                fill(k, disc(M, M, 86), held ? glow(M, M, 86, new float[]{0f, 1f}, 0xFFFFC85A, 0xFFD27D0A) : glow(M, M, 86, new float[]{0f, 1f}, 0xF0323A46, 0xF0161A20));
                line(k, disc(M, M, 84), 6, 0xFFA9B4C4);
                return;
            default:
                fill(k, disc(M, M, 86), stonePaint());
                fill(k, disc(M, M, 86), glow(M - 28, M - 34, 135, new float[]{0f, 0.55f, 1f}, 0x6EFFFFFF, 0x14000000, 0xAA000000));
                line(k, disc(M, M, 86), 4, 0xFF18140E);
                fill(k, disc(M, M, 62), held ? glow(M - 18, M - 22, 88, three, 0xFF82AAFF, 0xFF2840DC, 0xFF080E64) : glow(M - 18, M - 22, 88, three, 0xFF4660EB, 0xFF121A96, 0xFF040632));
                line(k, disc(M, M, 63), 5, 0xFFD8C686);
        }
        k.setPaint(new GradientPaint(0, (float) M - 56, c(0x5FFFFFFF), 0, (float) M - 16, c(0x00FFFFFF)));
        k.fill(new Ellipse2D.Double(M - 40, M - 57, 80, 42));
    }

    /** MENU on the original's blank gold button, in its three states. */
    static void menu(File ui) throws Exception {
        BufferedImage b = ImageIO.read(new File(ui, "BTNSYS_00_zh.png")), o = new BufferedImage(b.getWidth(), b.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = pen(o);
        g.drawImage(b, 0, 0, null);
        g.setFont(new Font("Times New Roman", Font.BOLD, 17));
        int w = g.getFontMetrics().stringWidth("MENU");
        for (int s = 0; s < 3; s++) {
            int x = (b.getWidth() - w) / 2 - (s == 2 ? 1 : 0), y = 24 * s + 18;
            g.setColor(s == 0 ? c(0xFFE8E0C0) : c(0xFF181008));
            g.drawString("MENU", x + 1, y + 1);
            g.setColor(s == 0 ? c(0xFF100C04) : Color.WHITE);
            g.drawString("MENU", x, y);
        }
        ImageIO.write(o, "png", new File(ui, "BTNSYS_11.png"));
    }

    /** The bag: a leather pack, drawn eight times too large and brought down to the 32x32 grain of the original's icons. */
    static void bag(File ui) throws Exception {
        BufferedImage big = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = pen(big);
        int edge = 0xFF1C0E06;
        // the carrying loop, the two side pockets, the body, the flap
        g.setStroke(new BasicStroke(22, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setPaint(c(edge));
        g.draw(new Arc2D.Double(92, 14, 72, 70, 0, 180, Arc2D.OPEN));
        line(g, new Arc2D.Double(92, 14, 72, 70, 0, 180, Arc2D.OPEN), 9, 0xFFA8693A);
        for (int x : new int[]{14, 194}) {
            Shape s = new RoundRectangle2D.Double(x, 132, 48, 90, 26, 26);
            fill(g, s, new GradientPaint(x, 132, c(0xFF9A5A2E), x + 48, 222, c(0xFF4A2410)));
            line(g, s, 9, edge);
        }
        Shape body = new RoundRectangle2D.Double(38, 44, 180, 196, 62, 62);
        fill(g, body, new LinearGradientPaint(50, 50, 210, 240, new float[]{0f, 0.45f, 1f}, new Color[]{c(0xFFC98850), c(0xFF8E5229), c(0xFF4C2611)}));
        line(g, body, 9, edge);
        Path2D flap = new Path2D.Double();
        flap.moveTo(40, 92);
        flap.curveTo(40, 40, 70, 42, 128, 42);
        flap.curveTo(186, 42, 216, 40, 216, 92);
        flap.lineTo(216, 128);
        flap.curveTo(190, 158, 66, 158, 40, 128);
        flap.closePath();
        fill(g, flap, new LinearGradientPaint(60, 40, 200, 160, new float[]{0f, 0.5f, 1f}, new Color[]{c(0xFFE0A468), c(0xFFAC6A38), c(0xFF6A3819)}));
        line(g, flap, 9, edge);
        // two straps with gold buckles
        for (int x : new int[]{74, 158}) {
            fill(g, new Rectangle(x - 4, 96, 32, 104), c(edge));
            fill(g, new Rectangle(x + 4, 96, 16, 98), c(0xFF7A4420));
            fill(g, new Rectangle(x - 6, 152, 36, 32), c(edge));
            fill(g, new Rectangle(x, 158, 24, 20), c(0xFFF0C860));
            fill(g, new Rectangle(x + 8, 164, 8, 8), c(0xFF5A3A10));
        }
        BufferedImage o = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        java.util.Random r = new java.util.Random(32);
        for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) {
            int[] sum = new int[4];
            for (int j = 0; j < 8; j++) for (int i = 0; i < 8; i++) {
                int p = big.getRGB(8 * x + i, 8 * y + j), a = p >>> 24;
                sum[0] += a;
                for (int k = 1; k < 4; k++) sum[k] += (p >> 24 - 8 * k & 255) * a;
            }
            if (sum[0] < 32 * 255) continue;
            int grain = r.nextInt(17) - 8, p = 0xFF;
            for (int k = 1; k < 4; k++) p = p << 8 | Math.max(0, Math.min(255, sum[k] / sum[0] + grain));
            o.setRGB(x, y, p);
        }
        ImageIO.write(o, "png", new File(ui, "MN_ICON_97.png"));
    }

    /** A light shape with a dark edge, readable on every knob. */
    static void sign(Graphics2D g, Shape s, int top, int bottom) {
        line(g, s, 9, 0xE0101010);
        fill(g, s, new GradientPaint(0, -36, c(top), 0, 36, c(bottom)));
    }

    static void actions(File dir) throws Exception {
        BufferedImage o = new BufferedImage(7 * 96, 2 * 96, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < 14; i++) {
            Graphics2D g = pen(o);
            g.setClip(i % 7 * 96, i / 7 * 96, 96, 96);
            g.translate(i % 7 * 96 + 48, i / 7 * 96 + 48);
            boolean dim = i >= 11;
            int what = i < 8 ? 0 : (i - 8) % 3 + 1, top = dim ? 0xFFA0A0A0 : 0xFFFFFFFF, low = dim ? 0xFF747474 : 0xFFC4D4E4,
                    gold = dim ? 0xFF8A8A8A : 0xFFFFD870, brown = dim ? 0xFF606060 : 0xFFC07A30;
            Path2D s = new Path2D.Double();
            if (what == 0) {
                g.rotate(i * Math.PI / 4);
                double[] q = {0, -38, 30, -4, 12, -4, 12, 34, -12, 34, -12, -4, -30, -4};
                for (int k = 0; k < q.length; k += 2) if (k == 0) s.moveTo(q[0], q[1]); else s.lineTo(q[k], q[k + 1]);
                s.closePath();
                sign(g, s, top, low);
            } else if (what == 1) {
                // a sword, point up to the right
                g.rotate(Math.PI / 4);
                sign(g, new RoundRectangle2D.Double(-4, 18, 8, 22, 4, 4), brown, brown);
                sign(g, new Ellipse2D.Double(-6, 35, 12, 12), gold, brown);
                s.moveTo(0, -46);
                s.lineTo(8, -34);
                s.lineTo(8, 16);
                s.lineTo(-8, 16);
                s.lineTo(-8, -34);
                s.closePath();
                sign(g, s, top, low);
                line(g, new Line2D.Double(0, -32, 0, 12), 2, dim ? 0xFF585858 : 0xFF7890A8);
                sign(g, new RoundRectangle2D.Double(-21, 13, 42, 9, 6, 6), gold, brown);
            } else if (what == 2) {
                // a bow with an arrow on it, aimed up to the right
                g.rotate(Math.PI / 4);
                Shape bow = new Arc2D.Double(-36, -26, 72, 72, 12, 156, Arc2D.OPEN);
                line(g, bow, 13, 0xE0101010);
                line(g, bow, 7, gold);
                line(g, new Line2D.Double(-35, 3, 0, 22), 2.5f, top);
                line(g, new Line2D.Double(35, 3, 0, 22), 2.5f, top);
                sign(g, new Rectangle(-3, -28, 6, 54), top, low);
                s.moveTo(0, -46);
                s.lineTo(12, -26);
                s.lineTo(-12, -26);
                s.closePath();
                sign(g, s, top, low);
            } else {
                // a spell: a large star and a small one
                for (int n = 0; n < 2; n++) {
                    double x = n == 0 ? -4 : 26, y = n == 0 ? 6 : -28, big = n == 0 ? 36 : 14;
                    Path2D t = new Path2D.Double();
                    for (int k = 0; k < 8; k++) {
                        double a = k * Math.PI / 4, d = k % 2 == 0 ? big : big * 0.3;
                        if (k == 0) t.moveTo(x + d * Math.sin(a), y - d * Math.cos(a));
                        else t.lineTo(x + d * Math.sin(a), y - d * Math.cos(a));
                    }
                    t.closePath();
                    sign(g, t, top, gold);
                }
            }
        }
        ImageIO.write(o, "png", new File(dir, "act_icons.png"));

        BufferedImage m = new BufferedImage(256, 64, BufferedImage.TYPE_INT_ARGB);
        for (int f = 0; f < 2; f++) {
            Graphics2D g = pen(m);
            g.translate(f * 128, 0);
            Path2D d = new Path2D.Double();
            d.moveTo(64, 5);
            d.lineTo(118, 32);
            d.lineTo(64, 59);
            d.lineTo(10, 32);
            d.closePath();
            fill(g, d, c(f == 0 ? 0x20FFFFFF : 0x48FF3020));
            line(g, d, 6, 0x60000000);
            line(g, d, 3, f == 0 ? 0xA0FFFFFF : 0xF0FF5040);
        }
        ImageIO.write(m, "png", new File(dir, "aim_mark.png"));
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]);
        pad = ImageIO.read(new File(dir, "pad.png"));
        ctl = ImageIO.read(new File(dir, "WND_CTL.png"));
        // the grey of the original pad, evened out: its grain only, on one tone, so the pieces take one light
        java.util.Random r = new java.util.Random(7);
        java.util.List<Integer> greys = new java.util.ArrayList<>();
        for (int y = 0; y < 160; y++) for (int x = 0; x < 160; x++) {
            int p = pad.getRGB(x, y), red = p >> 16 & 255, gr = p >> 8 & 255, bl = p & 255;
            if (p >>> 24 == 255 && Math.abs(red - gr) < 14 && Math.abs(gr - bl) < 14 && red > 120 && red < 185) greys.add(p);
        }
        BufferedImage grain = new BufferedImage(66, 66, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 66; y++) for (int x = 0; x < 66; x++) grain.setRGB(x, y, greys.get(r.nextInt(greys.size())));
        stone = new BufferedImage(132, 132, BufferedImage.TYPE_INT_RGB);
        pen(stone).drawImage(grain, 0, 0, 132, 132, null);
        for (int style = 0; style < 6; style++) {
            BufferedImage base = new BufferedImage(S, S, BufferedImage.TYPE_INT_ARGB), lit = new BufferedImage(4 * S, 2 * S, BufferedImage.TYPE_INT_ARGB),
                    knob = new BufferedImage(2 * K, K, BufferedImage.TYPE_INT_ARGB);
            base(pen(base), style);
            for (int d = 0; d < 8; d++) {
                Graphics2D g = pen(lit);
                g.translate(d % 4 * S, d / 4 * S);
                g.setClip(0, 0, S, S);
                lit(g, style, d);
            }
            for (int h = 0; h < 2; h++) {
                Graphics2D g = pen(knob);
                g.translate(h * K, 0);
                knob(g, style, h == 1);
            }
            ImageIO.write(base, "png", new File(dir, "stick_base_" + style + ".png"));
            ImageIO.write(lit, "png", new File(dir, "stick_lit_" + style + ".png"));
            ImageIO.write(knob, "png", new File(dir, "stick_knob_" + style + ".png"));
        }
        actions(dir);
        menu(new File(dir, "ui"));
        bag(new File(dir, "ui"));
    }
}
