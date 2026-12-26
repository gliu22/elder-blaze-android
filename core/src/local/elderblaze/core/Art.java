package local.elderblaze.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The original's interface art: the frames of its RX2 files, one picture
 * each under assets/img/ui (BOTTUN_06 is frame 6 of BOTTUN.RX2). A button's
 * picture holds its states one under another: normal, pointed at, pressed.
 */
public final class Art {
    private final Platform p;
    private final Map<String, int[]> size = new HashMap<>();

    public Art(Platform p) {
        this.p = p;
        for (String line : p.readLines("img/ui/sizes.txt")) {
            String[] s = line.trim().split("\\s+");
            if (s.length == 3) size.put(s[0], new int[] {Integer.parseInt(s[1]), Integer.parseInt(s[2])});
        }
        for (String line : p.readLines("img/labels_zh.txt")) {
            String[] s = line.trim().split("\\s+");
            if (s[0].equals("clean")) clean.add(s[1]);
            else if (s.length == 8) {
                int[] v = new int[7];
                for (int i = 0; i < 7; i++) v[i] = Integer.parseInt(s[i + 1]);
                List<int[]> of = labels.get(s[0]);
                if (of == null) labels.put(s[0], of = new ArrayList<>());
                of.add(v);
            }
        }
    }

    // ----- the Chinese lettering (tools/MakeChinesePictures.java): the pictures have their words in English -----

    private static final int LABEL_SCALE = 3;
    /** Pictures that have a copy without their English, and the labels to write on each: state, x y w h, place in labels_zh. */
    private final Set<String> clean = new HashSet<>();
    private final Map<String, List<int[]>> labels = new HashMap<>();
    /** Whether the pictures are shown with Chinese words. */
    public boolean chinese;

    private String image(String n) { return (n.equals("title") ? "" : "ui/") + n + (chinese && clean.contains(n) ? "_zh" : ""); }

    private void write(String n, int state, int x, int y) {
        if (!chinese) return;
        List<int[]> of = labels.get(n);
        if (of == null) return;
        for (int[] v : of) {
            if (v[0] != state) continue;
            p.drawImage("labels_zh", v[5], v[6], v[3] * LABEL_SCALE, v[4] * LABEL_SCALE, x + v[1], y + v[2], v[3], v[4]);
        }
    }

    /** A picture that is nothing but a word on black (ST_CON, IT_IC), in Chinese; false when it is to be drawn as it is. */
    public boolean word(String sheet, int frame, int x, int y, int w, int h) {
        if (!chinese || !labels.containsKey(name(sheet, frame))) return false;
        p.fillRect(x, y, w, h, 0xFF000000);
        write(name(sheet, frame), 0, x, y);
        return true;
    }

    /** The title picture with its menu. */
    public void title(int x) {
        // the list has OPTION where the original has CREDIT, so it is written over the title without one (tools/MakeTitleMenu.java)
        p.drawImage("title_zh", 0, 0, Game.W, Game.H, x, 0, Game.W, Game.H);
        if (!chinese) p.drawImage("title_menu", 0, 0, 240, 136, x + 205, 232, 240, 136);
        write("title", 0, x, 0);
    }

    /** Test hooks: the pictures with a clean copy, and whether one has words for a state. */
    public Set<String> cleaned() { return clean; }
    public boolean written(String n, int state) {
        if (labels.get(n) != null) for (int[] v : labels.get(n)) if (v[0] == state) return true;
        return false;
    }

    public static String name(String file, int frame) { return file + (frame < 10 ? "_0" : "_") + frame; }

    public int w(String file, int frame) {
        int[] s = size.get(name(file, frame));
        return s == null ? 0 : s[0];
    }

    public int h(String file, int frame) {
        int[] s = size.get(name(file, frame));
        return s == null ? 0 : s[1];
    }

    /** A whole frame with its top-left corner at x, y. */
    public void draw(String file, int frame, int x, int y) {
        int[] s = size.get(name(file, frame));
        if (s == null) return;
        p.drawImage(image(name(file, frame)), 0, 0, s[0], s[1], x, y, s[0], s[1]);
        write(name(file, frame), 0, x, y);
    }

    /** One of the states stacked in a frame: state 0 is the top one of `states`. */
    /** Where a finger is down, if one is: a three-state button under it shows its pressed picture. */
    private int pressX, pressY;
    private boolean pressed;

    public void press(int x, int y) {
        pressX = x;
        pressY = y;
        pressed = true;
    }

    public void release() { pressed = false; }

    public void drawState(String file, int frame, int state, int states, int x, int y) {
        int[] s = size.get(name(file, frame));
        if (s == null) return;
        int h = s[1] / states;
        // the third picture is the pressed one (BTNSYS, BOTTUN, OPTION...: idle, pointed at, pressed)
        if (states == 3 && state == 0 && pressed && pressX >= x && pressX < x + s[0] && pressY >= y && pressY < y + h) state = 2;
        p.drawImage(image(name(file, frame)), 0, state * h, s[0], h, x, y, s[0], h);
        write(name(file, frame), state, x, y);
    }

    /** A three-state button without its word, for one of ours in the same stone: the cleaned picture of tools/MakeChinesePictures.java. */
    public void drawBlank(String file, int frame, int states, int x, int y) {
        int[] s = size.get(name(file, frame));
        if (s == null) return;
        int h = s[1] / states;
        boolean down = pressed && pressX >= x && pressX < x + s[0] && pressY >= y && pressY < y + h;
        p.drawImage("ui/" + name(file, frame) + "_zh", 0, down ? 2 * h : 0, s[0], h, x, y, s[0], h);
    }

    /** Part of a frame. */
    public void drawPart(String file, int frame, int sx, int sy, int w, int h, int x, int y) {
        if (size.containsKey(name(file, frame))) p.drawImage("ui/" + name(file, frame), sx, sy, w, h, x, y, w, h);
    }

    /** A frame stretched or tiled across a width, for bars and edges. */
    public void tile(String file, int frame, int x, int y, int width) {
        int[] s = size.get(name(file, frame));
        if (s == null) return;
        for (int at = 0; at < width; at += s[0]) {
            int part = Math.min(s[0], width - at);
            p.drawImage("ui/" + name(file, frame), 0, 0, part, s[1], x + at, y, part, s[1]);
        }
    }
}
