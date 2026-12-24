import java.awt.*;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.PrintWriter;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Chinese lettering for the pictures that have English painted into them (the original has them in English in
 * every language). For each such picture:
 *
 *   NAME_zh.png     the same picture with the lettering taken out, patched with the stone beside it
 *   labels_zh.png   all the Chinese labels, three times the game's size so they stay sharp on a phone
 *   labels_zh.txt   picture, state, x y w h in that picture, x y in labels_zh.png
 *
 * and help_plate.png, the HELP overlay without its text (the game writes the text itself).
 * Usage: java tools/MakeChinesePictures.java <HELP_00.png of the Chinese build> <assets/img folder>
 */
public class MakeChinesePictures {
    static final int S = 3, PAD = 3, ATLAS_W = 1536;
    static File img, ui;
    static final Map<String, BufferedImage> open = new TreeMap<>();
    static final Random rnd = new Random(1998);
    static final BufferedImage atlas = new BufferedImage(ATLAS_W, 3000, BufferedImage.TYPE_INT_ARGB);
    static final List<String> index = new ArrayList<>();
    static int ax, ay, shelf;
    static Font face;

    enum Style { ENGRAVE, RAISED, GOLD, CREAM, CHROME, BLUE, GREY }

    public static void main(String[] a) throws Exception {
        System.setProperty("java.awt.headless", "true");
        img = new File(a[1]);
        ui = new File(img, "ui");
        face = new Font("STSongti-TC-Bold", Font.PLAIN, 1);
        if (!face.getFamily(Locale.ENGLISH).startsWith("Songti")) throw new Exception("no Songti font: " + face.getFamily(Locale.ENGLISH));

        // the small stone buttons: idle, pointed at, pressed
        button("BOTTUN_04", 20, "食用清單", 12, true);
        button("BOTTUN_06", 24, "確定", 15, true);
        button("BOTTUN_07", 24, "取消", 15, true);
        button("BOTTUN_08", 24, "是", 16, true);
        button("BOTTUN_09", 24, "否", 16, true);
        button("BOTTUN_10", 24, "離開", 15, true);
        button("BOTTUN_11", 24, "偷竊", 15, true);
        button("BTNSYS_00", 24, "存檔", 15, true);
        button("BTNSYS_01", 24, "設定", 15, true);
        button("BTNSYS_02", 24, "說明", 15, true);
        button("BTNSYS_04", 24, "物品", 15, false);
        button("BTNSYS_06", 24, "伙伴", 15, false);
        button("BTNSYS_10", 24, "排行榜", 15, true);
        button("STARTUP_12", 20, "重設", 13, true);
        sort();
        search();
        big("STARTUP_08", "進入迷宮", "STARTUP_08", true);
        big("STARTUP_09", "標題畫面", "STARTUP_09", false);
        big("STARTUP_10", "庫存物品", "STARTUP_09", false);
        big("STARTUP_11", "狀態", "STARTUP_09", false);
        String[] classes = {"見習", "戰士", "盜賊", "弓箭手", "魔法師"};
        for (int i = 0; i < 5; i++) {
            for (String n : new String[]{"STARTUP_0" + (3 + i), "TITLE_0" + (1 + i)}) {
                black(n, 0, 0, 80, 18);
                label(n, 0, classes[i], 0, 0, 80, 18, 14, Style.RAISED);
            }
            if (i == 0) continue;
            String bar = "STARTUP_" + (14 + i), splat = "STARTUP_" + (22 + i);
            for (int s = 0; s < 3; s++) {
                rows(bar, 40, 20 * s + 1, 82, 18, bar, 124, 144, 0);
                label(bar, s, classes[i], 40, 1, 80, 18, 14, s == 0 ? Style.ENGRAVE : Style.RAISED);
            }
            splat(splat, 196, 18, 110, 40);
            label(splat, 0, classes[i], 180, 14, 130, 44, 28, Style.CREAM);
        }

        // the preparation screen
        String p = "STARTUP_00";
        rows(p, 55, 27, 180, 20, p, 26, 41, 0);
        label(p, 0, "攜帶物品", 46, 25, 200, 22, 18, Style.ENGRAVE);
        rows(p, 420, 27, 174, 20, p, 601, 612, 0);
        label(p, 0, "庫存物品", 400, 25, 200, 22, 18, Style.ENGRAVE);
        rows(p, 290, 62, 64, 17, p, 255, 286, 0);
        label(p, 0, "名字", 254, 61, 136, 18, 14, Style.ENGRAVE);
        rows(p, 284, 107, 70, 16, p, 355, 364, 0);
        label(p, 0, "職業", 254, 105, 136, 18, 14, Style.ENGRAVE);
        rows(p, 281, 177, 80, 18, p, 362, 370, 0);
        label(p, 0, "狀態", 268, 160, 112, 50, 18, Style.ENGRAVE);
        rows(p, 274, 229, 74, 18, p, 350, 368, 0);
        rows(p, 308, 246, 60, 18, p, 276, 306, 0);
        label(p, 0, "庫存物品", 268, 220, 112, 50, 18, Style.ENGRAVE);
        p = "STARTUP_01";
        rows(p, 57, 1, 94, 18, p, 12, 54, 0);
        label(p, 0, "狀態", 0, 0, 208, 19, 17, Style.ENGRAVE);
        rows(p, 24, 166, 94, 60, p, 119, 139, 0);
        label(p, 0, "冒險次數", 26, 165, 112, 20, 13, Style.ENGRAVE, -1);
        label(p, 0, "打倒總數", 26, 185, 112, 20, 13, Style.ENGRAVE, -1);
        label(p, 0, "最深樓層", 26, 205, 112, 20, 13, Style.ENGRAVE, -1);
        rows(p, 24, 229, 116, 32, p, 119, 140, -50);
        label(p, 0, "上次樓層換得的", 26, 228, 114, 17, 12, Style.ENGRAVE, -1);
        label(p, 0, "伙伴獎勵點數", 26, 244, 114, 17, 12, Style.ENGRAVE, -1);
        rows(p, 38, 264, 134, 20, p, 173, 179, 0);
        label(p, 0, "轉職", 0, 263, 208, 19, 15, Style.ENGRAVE);
        p = "STARTUP_02";
        rows(p, 55, 1, 96, 25, p, 12, 52, 0);
        label(p, 0, "伙伴", 0, 0, 208, 19, 17, Style.ENGRAVE);
        rows(p, 25, 166, 41, 57, p, 18, 24, 0);
        label(p, 0, "攻擊", 17, 165, 50, 20, 13, Style.ENGRAVE);
        label(p, 0, "防禦", 17, 185, 50, 20, 13, Style.ENGRAVE);
        label(p, 0, "特殊", 17, 205, 50, 20, 13, Style.ENGRAVE);
        rows(p, 19, 231, 47, 16, p, 18, 24, -40);
        label(p, 0, "點數", 17, 229, 50, 20, 13, Style.ENGRAVE);
        black(p, 21, 347, 100, 17);
        label(p, 0, "成長曲線", 22, 346, 90, 17, 12, Style.CREAM, -1);

        // naming and the class change
        for (int f = 19; f <= 22; f++) {
            p = "STARTUP_" + f;
            rows(p, 145, 6, 60, 16, p, 212, 280, 0);
            label(p, 0, "名字", 148, 4, 80, 18, 14, Style.ENGRAVE, -1);
            splat(p, 294, 10, 134, 54);
            label(p, 0, f < 21 ? "見習戰士" : "伙伴", 290, 14, 140, 44, 26, Style.CREAM);
        }
        p = "STARTUP_27";
        red(p, 11, 11, 181, 26);
        label(p, 0, "輸入名字", 0, 0, 200, 48, 26, Style.RAISED);
        p = "TITLE_06";
        red(p, 20, 5, 200, 23);
        label(p, 0, "探索者資料", 0, 0, 240, 31, 20, Style.RAISED);

        // options and ranking
        p = "OPTION_00";
        rowsFrom(p, 132, 8, 137, 24, "BOTTUN_09", 3, 11, 28, 16);
        label(p, 0, "設定", 124, 3, 154, 33, 23, Style.ENGRAVE);
        black(p, 12, 50, 130, 153);
        String[] rows = {"速度", "音樂", "音效", "對比", "語言"};
        int[] at = {62, 95, 127, 159, 191};
        for (int i = 0; i < 5; i++) label(p, 0, rows[i], 12, at[i] - 12, 126, 24, 19, Style.GOLD);
        for (int f = 2; f <= 5; f++) {
            p = "OPTION_0" + f;
            for (int s = 0; s < 3; s++) {
                smooth(p, 9, 32 * s + 6, 38, 20);
                label(p, s, f < 4 ? "開" : "關", 0, 0, 56, 31, 18, f % 2 == 0 ? Style.RAISED : Style.GREY);
            }
        }
        p = "RANK_00";
        rows(p, 124, 5, 264, 42, p, 104, 122, 0);
        label(p, 0, "排行榜", 100, 2, 312, 48, 36, Style.CHROME, 0, 10);

        // the item box, the status sheet, the companion's window, the panel
        p = "MESBOX_01";
        rows(p, 6, 1, 64, 12, p, 76, 155, 0);
        label(p, 0, "物品名稱", 8, 0, 100, 11, 11, Style.ENGRAVE, -1);
        rows(p, 9, 36, 34, 12, p, 60, 128, 0);
        rows(p, 6, 36, 3, 12, p, 3, 6, 0);
        label(p, 0, "狀態", 8, 33, 100, 11, 11, Style.ENGRAVE, -1);
        rows(p, 144, 36, 39, 12, p, 60, 128, 0);
        rows(p, 183, 36, 7, 12, p, 190, 197, 0);
        label(p, 0, "數量", 146, 33, 50, 11, 11, Style.ENGRAVE, -1);
        rows(p, 7, 72, 114, 14, p, 130, 190, 0);
        label(p, 0, "效果與說明", 8, 70, 100, 11, 11, Style.ENGRAVE, -1);
        p = "WND_ETC_03";
        rows(p, 8, 11, 34, 13, p, 50, 105, 0);
        rows(p, 116, 11, 32, 13, p, 50, 105, 0);
        rows(p, 20, 36, 45, 15, p, 66, 76, 0);
        rows(p, 13, 36, 7, 15, p, 7, 12, 0);
        rows(p, 99, 36, 54, 15, p, 66, 76, 0);
        rows(p, 92, 36, 7, 15, p, 86, 91, 0);
        rows(p, 20, 61, 22, 15, p, 45, 76, 0);
        rows(p, 13, 61, 7, 15, p, 7, 12, 0);
        rows(p, 99, 61, 47, 15, p, 147, 160, 0);
        rows(p, 92, 61, 7, 15, p, 86, 91, 0);
        rows(p, 23, 85, 22, 14, p, 50, 78, 0);
        rows(p, 16, 85, 7, 14, p, 7, 12, 0);
        rows(p, 99, 85, 36, 14, p, 50, 78, 0);
        rows(p, 92, 85, 7, 14, p, 87, 91, 0);
        rows(p, 46, 116, 31, 13, p, 78, 90, 0);
        rows(p, 91, 116, 28, 13, p, 78, 90, 0);
        rows(p, 9, 131, 34, 120, p, 150, 165, 0);
        Object[][] sheet = {{"姓名", 9, 10}, {"職業", 117, 10}, {"狀態", 21, 36}, {"經驗值", 100, 36}, {"金錢", 21, 60}, {"升級所需", 100, 60},
                {"體力", 24, 84}, {"充能", 100, 84}};
        for (Object[] r : sheet) label(p, 0, (String) r[0], (Integer) r[1], (Integer) r[2], 60, 12, 11, Style.ENGRAVE, -1);
        label(p, 0, "基本", 44, 116, 32, 13, 12, Style.ENGRAVE);
        label(p, 0, "合計", 88, 116, 32, 13, 12, Style.ENGRAVE);
        String[] stats = {"攻擊", "防禦", "靈巧", "敏捷", "知識", "魅力"};
        for (int i = 0; i < 6; i++) label(p, 0, stats[i], 8, 131 + 20 * i, 34, 18, 13, Style.ENGRAVE);
        p = "WND_SQU_00";
        rows(p, 126, 1, 78, 13, p, 206, 228, 0);
        rows(p, 121, 1, 5, 13, p, 116, 120, 0);
        label(p, 0, "伙伴名字", 125, 1, 100, 13, 12, Style.ENGRAVE, -1);
        rows(p, 123, 40, 52, 13, p, 177, 181, 0);
        label(p, 0, "攻擊", 124, 40, 60, 13, 12, Style.RAISED, -1);
        rows(p, 184, 74, 53, 4, p, 179, 182, 0);
        rows(p, 184, 78, 53, 10, p, 200, 230, 9);
        label(p, 0, "防守", 176, 74, 58, 13, 12, Style.RAISED, 1);
        for (int f = 1; f <= 2; f++) {
            p = "WND_ETC_0" + f;
            smooth(p, 38, 8, 21, 12);
            label(p, 0, "飽食", 37, 7, 23, 13, 11, Style.RAISED);
        }

        // words that are whole pictures on black: the game blacks the place and draws only the label
        String[] kinds = {"武器", "鎧甲", "盾牌", "戒指", "藥水", "法杖", "卷軸", "食物", "其他", "未鑑定", "一般", "魔法", "被詛咒", "腐壞"};
        for (int i = 0; i < 14; i++) label("IT_IC_" + two(i), 0, kinds[i], 0, 0, 56, 16, 13, Style.RAISED, -1);
        words();
        title();
        help(ImageIO.read(new File(a[0])));
        // the port's own button (MakeStick.java), last so that the grain of the others stays as it was
        button("BTNSYS_11", 24, "選單", 15, true);

        for (Map.Entry<String, BufferedImage> e : open.entrySet()) {
            File dir = e.getKey().equals("title") ? img : ui;
            ImageIO.write(e.getValue(), "png", new File(dir, e.getKey() + "_zh.png"));
        }
        ImageIO.write(atlas.getSubimage(0, 0, ATLAS_W, ay + shelf), "png", new File(img, "labels_zh.png"));
        try (PrintWriter w = new PrintWriter(new File(img, "labels_zh.txt"), "UTF-8")) {
            for (String n : open.keySet()) w.println("clean " + n);
            for (String l : index) w.println(l);
        }
        System.out.println(open.size() + " pictures, " + index.size() + " labels, atlas " + ATLAS_W + "x" + (ay + shelf));
    }

    static String two(int n) { return (n < 10 ? "0" : "") + n; }

    static BufferedImage pic(String name) throws Exception {
        BufferedImage b = open.get(name);
        if (b == null) {
            BufferedImage r = ImageIO.read(new File(name.equals("title") ? img : ui, name + ".png"));
            b = new BufferedImage(r.getWidth(), r.getHeight(), BufferedImage.TYPE_INT_ARGB);
            b.createGraphics().drawImage(r, 0, 0, null);
            open.put(name, b);
        }
        return b;
    }

    static BufferedImage read(String name) throws Exception { return ImageIO.read(new File(ui, name + ".png")); }

    // ----- taking the English out -----

    static void black(String n, int x, int y, int w, int h) throws Exception {
        BufferedImage b = pic(n);
        for (int j = y; j < y + h; j++) for (int i = x; i < x + w; i++) b.setRGB(i, j, 0xFF000000);
    }

    /** Fill a box with short runs of the same rows (or `off` rows lower) between two columns that have no lettering. */
    static void rows(String n, int x, int y, int w, int h, String from, int d0, int d1, int off) throws Exception {
        BufferedImage b = pic(n), d = read(from);
        for (int j = y; j < y + h; j++) run(b, x, j, w, d, d0, d1, j + off);
    }

    static void rowsFrom(String n, int x, int y, int w, int h, String from, int d0, int d1, int dy, int dh) throws Exception {
        BufferedImage b = pic(n), d = read(from);
        for (int j = 0; j < h; j++) run(b, x, y + j, w, d, d0, d1, dy + j % dh);
    }

    private static void run(BufferedImage b, int x, int j, int w, BufferedImage d, int d0, int d1, int row) {
        int i = x;
        while (i < x + w) {
            int len = 2 + rnd.nextInt(5), at = d0 + rnd.nextInt(d1 - d0 + 1);
            for (int k = 0; k < len && i < x + w && at + k <= d1; k++) b.setRGB(i++, j, d.getRGB(at + k, row));
        }
    }

    /** Everything inside the box flows in smoothly from its edge. */
    static void smooth(String n, int x, int y, int w, int h) throws Exception {
        boolean[][] m = new boolean[w + 2][h + 2];
        for (int i = 1; i <= w; i++) for (int j = 1; j <= h; j++) m[i][j] = true;
        flow(pic(n), x - 1, y - 1, m, 5);
    }

    static void flow(BufferedImage b, int x, int y, boolean[][] m, int grain) {
        int w = m.length, h = m[0].length;
        float[][][] v = new float[w][h][3];
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            int c = b.getRGB(x + i, y + j);
            for (int k = 0; k < 3; k++) v[i][j][k] = (c >> (16 - 8 * k)) & 255;
        }
        for (int t = 0; t < 1500; t++) for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            if (!m[i][j]) continue;
            for (int k = 0; k < 3; k++) {
                float s = 0;
                int c = 0;
                if (i > 0) { s += v[i - 1][j][k]; c++; }
                if (i < w - 1) { s += v[i + 1][j][k]; c++; }
                if (j > 0) { s += v[i][j - 1][k]; c++; }
                if (j < h - 1) { s += v[i][j + 1][k]; c++; }
                v[i][j][k] = s / c;
            }
        }
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            if (!m[i][j]) continue;
            int g = grain == 0 ? 0 : rnd.nextInt(2 * grain + 1) - grain, c = 0xFF;
            for (int k = 0; k < 3; k++) c = c << 8 | Math.max(0, Math.min(255, Math.round(v[i][j][k]) + g));
            b.setRGB(x + i, y + j, c);
        }
    }

    /** The masked pixels take the colour of a random unmasked one close by. */
    static void grainy(BufferedImage b, int x, int y, boolean[][] m0, int grow) {
        int w = m0.length, h = m0[0].length;
        boolean[][] m = new boolean[w][h];
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) for (int p = -grow; p <= grow; p++) for (int q = -grow; q <= grow; q++)
            if (i + p >= 0 && i + p < w && j + q >= 0 && j + q < h && m0[i + p][j + q]) m[i][j] = true;
        BufferedImage was = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) was.setRGB(i, j, b.getRGB(x + i, y + j));
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            if (!m[i][j]) continue;
            for (int r = 3, t = 0; ; t++) {
                if (t % 12 == 11) r++;
                int p = i + rnd.nextInt(2 * r + 1) - r, q = j + rnd.nextInt(2 * r + 1) - r;
                if (p < 0 || q < 0 || p >= w || q >= h || m[p][q]) continue;
                b.setRGB(x + i, y + j, was.getRGB(p, q));
                break;
            }
        }
    }

    /** Cream letters on a black splash. */
    static void splat(String n, int x, int y, int w, int h) throws Exception {
        BufferedImage b = pic(n);
        boolean[][] m = new boolean[w][h];
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            int c = b.getRGB(x + i, y + j), r = c >> 16 & 255, bl = c & 255;
            m[i][j] = r - bl > 18 && r > 60;
        }
        // the letters' soft edge is grey like the stone, so what is near a letter is painted as splash
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            boolean near = false;
            for (int p = -2; p <= 2; p++) for (int q = -2; q <= 2; q++)
                if (i + p >= 0 && i + p < w && j + q >= 0 && j + q < h && m[i + p][j + q]) near = true;
            if (near) {
                int g = rnd.nextInt(3) == 0 ? 20 + rnd.nextInt(14) : rnd.nextInt(8);
                b.setRGB(x + i, y + j, 0xFF000000 | g << 16 | g << 8 | g);
            }
        }
    }

    /** White letters with a black edge on red. */
    static void red(String n, int x, int y, int w, int h) throws Exception {
        BufferedImage b = pic(n);
        boolean[][] m = new boolean[w][h];
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            int c = b.getRGB(x + i, y + j), r = c >> 16 & 255, g = c >> 8 & 255, bl = c & 255;
            m[i][j] = r < 90 || g > 110 || bl > 90;
        }
        grainy(b, x, y, m, 1);
    }

    // ----- writing the Chinese -----

    static void button(String n, int high, String text, float size, boolean gold) throws Exception {
        int edge = high == 24 ? 4 : 3, w = pic(n).getWidth();
        for (int s = 0; s < 3; s++) {
            for (int j = edge; j < high - edge; j++) {
                BufferedImage d = read(gold ? "BOTTUN_09" : "BTNSYS_04");
                run(pic(n), 2, high * s + j, w - (s == 2 ? 5 : 4), d, gold ? 4 : 49, gold ? 11 : 51, 24 * s + Math.min(j, 19));
            }
            label(n, s, text, s == 2 ? -1 : 0, 0, w, high, size, s == 0 ? Style.ENGRAVE : Style.RAISED);
        }
    }

    static void sort() throws Exception {
        for (int s = 0; s < 3; s++) {
            for (int j = 2; j < 14; j++) run(pic("BOTTUN_02"), 18, 16 * s + j, 35, read("BOTTUN_09"), 4, 11, 24 * s + 4 + j);
            label("BOTTUN_02", s, "整理", 18, 0, 34, 16, 13, s == 0 ? Style.ENGRAVE : Style.RAISED);
        }
    }

    static void search() throws Exception {
        for (int s = 0; s < 3; s++) {
            smooth("BOTTUN_03", 1, 36 * s + 13, 34, 12);
            label("BOTTUN_03", s, "搜尋", 0, 0, 36, 37, 15, Style.RAISED);
        }
    }

    static void big(String n, String text, String from, boolean grey) throws Exception {
        for (int s = 0; s < 3; s++) {
            if (grey) rowsFrom(n, 8, 48 * s + 13, 96, 22, from, 12, 98, 48 * s + 7, 6);
            else rows(n, 8, 48 * s + 5, 94, 36, from, 9, 20, 0);
            label(n, s, text, s == 2 ? -2 : 0, 0, 110, 47, 19, s == 0 ? Style.ENGRAVE : Style.RAISED);
        }
    }

    /** The conditions and class names of ST_CON, each in its own colour. */
    static void words() throws Exception {
        BufferedImage st = ImageIO.read(new File(img, "ST_CON.png"));
        List<String> lines = java.nio.file.Files.readAllLines(new File(img, "ST_CON.txt").toPath());
        String[] head = lines.get(0).trim().split("\\s+");
        int cols = Integer.parseInt(head[0]), cw = Integer.parseInt(head[1]), ch = Integer.parseInt(head[2]);
        String[] states = {"正常", "混亂", "睡眠", "麻痺", "定身", "失明", "加速", "減速"}, classes = {"見習", "戰士", "盜賊", "弓箭手", "魔法師"};
        for (int f = 0; f < lines.size() - 1; f++) {
            if (f == 16 || f == 17) continue;
            String[] s = lines.get(f + 1).trim().split("\\s+");
            int w = Integer.parseInt(s[0]), h = Integer.parseInt(s[1]), x = f % cols * cw, y = f / cols * ch;
            int best = 0, colour = 0;
            for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
                int c = st.getRGB(x + i, y + j), l = (c >> 16 & 255) + (c >> 8 & 255) + (c & 255);
                if (l > best) { best = l; colour = c & 0xFFFFFF; }
            }
            plain = colour;
            String text = f < 8 ? states[f] : f < 16 ? states[f - 8] : classes[f - 18];
            label("ST_CON_" + two(f), 0, text, 0, 0, w, h, Math.min(13, h - 1), null);
        }
    }

    static int plain;

    /** The title's menu: blue letters on a pale panel over the red picture. */
    static void title() throws Exception {
        BufferedImage b = pic("title");
        int x = 228, y = 230, w = 196, h = 134;
        boolean[][] m = new boolean[w][h], n = new boolean[w][h];
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            int c = b.getRGB(x + i, y + j), r = c >> 16 & 255, g = c >> 8 & 255, bl = c & 255;
            m[i][j] = bl > r + 6 || r + g + bl < 90;
        }
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) for (int p = -2; p <= 2; p++) for (int q = -2; q <= 2; q++)
            if (i + p >= 0 && i + p < w && j + q >= 0 && j + q < h && m[i + p][j + q]) n[i][j] = true;
        grainy(b, x, y, n, 0);
        String[] text = {"新遊戲", "繼續遊戲", "設定", "製作人員", "離開遊戲"};
        // five lines where the original has four: 設定 stands among them (MakeTitleMenu.java does it for the English)
        for (int i = 0; i < 5; i++) label("title", 0, text[i], 205, 223 + 29 * i, 240, 29, 25, Style.BLUE, 0, i == 2 ? 14 : 4);
    }

    static void help(BufferedImage zh) throws Exception {
        int w = zh.getWidth(), h = zh.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            boolean bar = (y >= 154 && y <= 172) || (y >= 248 && y <= 267);
            for (int x = 0; x < w; x++) {
                int c = zh.getRGB(x, y);
                boolean text = (c >>> 24) != 0 && (c & 0xFFFFFF) == 0xFFFFFF;
                out.setRGB(x, y, text ? (bar ? 0xFFACA47B : 0) : c);
            }
        }
        ImageIO.write(out, "png", new File(img, "help_plate.png"));
    }

    static void label(String n, int state, String text, int x, int y, int w, int h, float size, Style st) { label(n, state, text, x, y, w, h, size, st, 0, 0); }

    static void label(String n, int state, String text, int x, int y, int w, int h, float size, Style st, int side) { label(n, state, text, x, y, w, h, size, st, side, 0); }

    /** One label, centred in its box (side 0), from its left (-1) or to its right (1), with `gap` more between letters. */
    static void label(String n, int state, String text, int x, int y, int w, int h, float size, Style st, int side, float gap) {
        for (int i = 0; i < text.length(); i++) if (!face.canDisplay(text.charAt(i))) throw new RuntimeException("no glyph " + text.charAt(i));
        float wide = text.length() * size + (text.length() - 1) * gap;
        if (wide > w + 2) throw new RuntimeException(n + " " + text + " is " + wide + " wide in " + w);
        int bw = (int) Math.ceil(wide) + 2 * PAD, bh = (int) Math.ceil(size) + 2 * PAD + 2;
        int left = side < 0 ? x : side > 0 ? x + w - (int) Math.ceil(wide) : Math.round(x + (w - wide) / 2);
        int top = Math.round(y + (h - size) / 2f);
        if (ax + bw * S > ATLAS_W) { ax = 0; ay += shelf; shelf = 0; }
        Graphics2D g = atlas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.clipRect(ax, ay, bw * S, bh * S);
        g.translate(ax, ay);
        g.scale(S, S);
        g.translate(PAD, PAD);
        Font f = face.deriveFont(size);
        java.awt.geom.Path2D shape = new java.awt.geom.Path2D.Float();
        for (int i = 0; i < text.length(); i++) {
            Shape one = new TextLayout(text.substring(i, i + 1), f, g.getFontRenderContext()).getOutline(
                    AffineTransform.getTranslateInstance(i * (size + gap), size * 0.86));
            shape.append(one, false);
        }
        // small letters get a little more weight, as the original's bold English has
        float weight = size < 16 ? 0.35f : 0.2f;
        if (st == null) {
            paint(g, shape, 0, 0, new Color(plain), weight);
        } else switch (st) {
            case ENGRAVE:
                paint(g, shape, -0.8f, 0.7f, new Color(0xE8E8E8), weight);
                paint(g, shape, 0, 0, new Color(0x080808), weight);
                break;
            case RAISED:
                paint(g, shape, -0.8f, 0.8f, Color.BLACK, weight + 0.3f);
                paint(g, shape, 0, 0, Color.WHITE, weight);
                break;
            case GREY:
                paint(g, shape, -0.6f, 0.6f, new Color(0x303030), weight + 0.3f);
                paint(g, shape, 0, 0, new Color(0xB0B0B0), weight);
                break;
            case GOLD:
                paint(g, shape, 0.7f, 0.7f, new Color(0x4C4228), weight);
                paint(g, shape, -0.5f, -0.5f, new Color(0xE6E0CC), weight);
                paint(g, shape, 0, 0, new GradientPaint(0, 0, new Color(0xC0B48C), 0, size, new Color(0x8C7E54)), weight);
                break;
            case CREAM:
                paint(g, shape, 0, 0, new Color(0x101010), 2f);
                paint(g, shape, 0, 0, new GradientPaint(0, 0, new Color(0xF4E6BC), 0, size, new Color(0xDCC488)), weight);
                break;
            case CHROME:
                paint(g, shape, 0, 0, new Color(0x202020), 2.4f);
                paint(g, shape, 0, 0, new GradientPaint(0, 0, new Color(0x9A9A9A), 0, size * 0.8f, Color.WHITE), 0.3f);
                break;
            case BLUE:
                paint(g, shape, -1.2f, 1.2f, new Color(0x080818), 0.8f);
                paint(g, shape, 0, 0, new LinearGradientPaint(0, 0, 0, size, new float[]{0, 0.45f, 0.55f, 1},
                        new Color[]{new Color(0x2030B8), new Color(0x7888F0), new Color(0xD8DCF8), new Color(0x5060D8)}), 0.4f);
                break;
        }
        g.dispose();
        index.add(n + " " + state + " " + (left - PAD) + " " + (top - PAD) + " " + bw + " " + bh + " " + ax + " " + ay);
        ax += bw * S;
        shelf = Math.max(shelf, bh * S);
    }

    private static void paint(Graphics2D g, Shape s, float dx, float dy, Paint c, float weight) {
        g.translate(dx, dy);
        g.setPaint(c);
        g.fill(s);
        g.setStroke(new BasicStroke(weight, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(s);
        g.translate(-dx, -dy);
    }
}
