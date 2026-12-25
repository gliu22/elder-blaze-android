package local.elderblaze.core;

import java.util.List;

/**
 * A sprite sheet: frames laid out in a grid, each frame's top-left corner at
 * the top-left of its cell. Sizes come from assets/img/NAME.txt.
 */
public final class Sheet {
    public final String name;
    public final int cols, cellW, cellH, scale;
    /** Where a trimmed frame sits inside the game's original frame. */
    public final int offsetX, offsetY;
    private final int[] w, h;
    /** Packed sheets only: where each frame's piece is, and where it sat in its frame. */
    private final int[] atX, atY, inX, inY, frameW, frameH;

    public Sheet(Platform p, String name) {
        this.name = name;
        List<String> lines = p.readLines("img/" + name + ".txt");
        String[] head = lines.get(0).trim().split("\\s+");
        int n = lines.size() - 1;
        w = new int[n];
        h = new int[n];
        if (head[0].equals("atlas")) {
            cols = cellW = cellH = offsetX = offsetY = 0;
            scale = Integer.parseInt(head[1]);
            atX = new int[n];
            atY = new int[n];
            inX = new int[n];
            inY = new int[n];
            frameW = new int[n];
            frameH = new int[n];
            for (int i = 0; i < n; i++) {
                String[] s = lines.get(i + 1).trim().split("\\s+");
                atX[i] = Integer.parseInt(s[0]);
                atY[i] = Integer.parseInt(s[1]);
                w[i] = Integer.parseInt(s[2]);
                h[i] = Integer.parseInt(s[3]);
                inX[i] = Integer.parseInt(s[4]);
                inY[i] = Integer.parseInt(s[5]);
                frameW[i] = s.length > 7 ? Integer.parseInt(s[6]) : 252;
                frameH[i] = s.length > 7 ? Integer.parseInt(s[7]) : 66;
            }
            return;
        }
        atX = atY = inX = inY = frameW = frameH = null;
        cols = Integer.parseInt(head[0]);
        cellW = Integer.parseInt(head[1]);
        cellH = Integer.parseInt(head[2]);
        scale = Integer.parseInt(head[3]);
        offsetX = head.length > 4 ? Integer.parseInt(head[4]) : 0;
        offsetY = head.length > 5 ? Integer.parseInt(head[5]) : 0;
        for (int i = 0; i < n; i++) {
            String[] s = lines.get(i + 1).trim().split("\\s+");
            w[i] = Integer.parseInt(s[0]);
            h[i] = Integer.parseInt(s[1]);
        }
    }

    public int count() { return w.length; }
    public int width(int frame) { return w[frame]; }
    public int height(int frame) { return h[frame]; }
    /** Packed sheets: how far below the top of its original frame a frame's drawn part ends. */
    public int bottom(int frame) { return atX == null ? h[frame] : inY[frame] + h[frame]; }

    /** Draw only the left part of a frame, for bars that fill up. */
    public void drawPart(Platform p, int frame, int dx, int dy, int width) {
        if (frame < 0 || frame >= w.length || width <= 0) return;
        int part = Math.min(width, w[frame]);
        int sx = (frame % cols) * cellW, sy = (frame / cols) * cellH;
        p.drawImage(name, sx * scale, sy * scale, part * scale, h[frame] * scale,
                dx + offsetX, dy + offsetY, part, h[frame]);
    }

    /**
     * Draw a packed frame with the CENTRE of its original frame at (cx, cy).
     * The game registers its figures this way: frames of one sheet differ in
     * height, and only their centres line up from frame to frame.
     */
    public void drawCentred(Platform p, int frame, int cx, int cy) {
        if (frame < 0 || frame >= w.length || w[frame] == 0 || h[frame] == 0) return;
        if (atX == null) {
            draw(p, frame, cx - w[frame] / 2, cy - h[frame] / 2);
            return;
        }
        p.drawImage(name, atX[frame] * scale, atY[frame] * scale, w[frame] * scale, h[frame] * scale,
                cx - frameW[frame] / 2 + inX[frame], cy - frameH[frame] / 2 + inY[frame], w[frame], h[frame]);
    }

    /**
     * As drawCentred, but each row pushed aside along a wave that runs up the figure: the hero confused (0x44cf80 with
     * the table made at 0x44bd75: 15 * cos(2.8 + 0.05 * n) for row n past the phase). Rows pushed alike go together.
     */
    public void drawCentredWavy(Platform p, int frame, int cx, int cy, int phase) {
        if (frame < 0 || frame >= w.length || w[frame] == 0 || h[frame] == 0) return;
        if (atX == null) {
            drawCentred(p, frame, cx, cy);
            return;
        }
        int left = cx - frameW[frame] / 2 + inX[frame], top = cy - frameH[frame] / 2 + inY[frame];
        for (int y = 0, from = 0; y < h[frame]; y = from) {
            int push = wave(phase + inY[frame] + y);
            while (from < h[frame] && wave(phase + inY[frame] + from) == push) from++;
            p.drawImage(name, atX[frame] * scale, (atY[frame] + y) * scale, w[frame] * scale, (from - y) * scale,
                    left + push, top + y, w[frame], from - y);
        }
    }

    private static int wave(int row) { return (int) (15 * Math.cos(2.8 + 0.05 * row)); }

    /** As drawCentred, but narrower by a factor about the centre, the height kept: a monster dying (0x44af4d). */
    public void drawCentredSquashed(Platform p, int frame, int cx, int cy, float factor) {
        if (frame < 0 || frame >= w.length || w[frame] == 0 || h[frame] == 0 || factor <= 0) return;
        int dw = Math.max(1, Math.round(w[frame] * factor));
        if (atX == null) {
            int sx = (frame % cols) * cellW, sy = (frame / cols) * cellH;
            p.drawImage(name, sx * scale, sy * scale, w[frame] * scale, h[frame] * scale,
                    cx - dw / 2 + offsetX, cy - h[frame] / 2 + offsetY, dw, h[frame]);
            return;
        }
        int left = Math.round((-frameW[frame] / 2 + inX[frame]) * factor);
        p.drawImage(name, atX[frame] * scale, atY[frame] * scale, w[frame] * scale, h[frame] * scale,
                cx + left, cy - frameH[frame] / 2 + inY[frame], dw, h[frame]);
    }

    /** As drawCentred, larger or smaller by a factor about the centre: a monster's breath growing as it flies (0x44b4e1). */
    public void drawCentredScaled(Platform p, int frame, int cx, int cy, float factor) {
        if (frame < 0 || frame >= w.length || w[frame] == 0 || h[frame] == 0 || factor <= 0) return;
        int dw = Math.max(1, Math.round(w[frame] * factor)), dh = Math.max(1, Math.round(h[frame] * factor));
        if (atX == null) {
            int sx = (frame % cols) * cellW, sy = (frame / cols) * cellH;
            p.drawImage(name, sx * scale, sy * scale, w[frame] * scale, h[frame] * scale,
                    cx - dw / 2 + offsetX, cy - dh / 2 + offsetY, dw, dh);
            return;
        }
        int left = Math.round((-frameW[frame] / 2 + inX[frame]) * factor), top = Math.round((-frameH[frame] / 2 + inY[frame]) * factor);
        p.drawImage(name, atX[frame] * scale, atY[frame] * scale, w[frame] * scale, h[frame] * scale, cx + left, cy + top, dw, dh);
    }

    /** A frame drawn into a box of its own size (dw x dh) with its top-left at (dx, dy): the whole-floor map. */
    public void drawScaled(Platform p, int frame, int dx, int dy, int dw, int dh) {
        if (frame < 0 || frame >= w.length || w[frame] == 0 || h[frame] == 0) return;
        if (atX != null) {
            p.drawImage(name, atX[frame] * scale, atY[frame] * scale, w[frame] * scale, h[frame] * scale, dx, dy, dw, dh);
            return;
        }
        int sx = (frame % cols) * cellW, sy = (frame / cols) * cellH;
        p.drawImage(name, sx * scale, sy * scale, w[frame] * scale, h[frame] * scale, dx, dy, dw, dh);
    }

    /** Draw a frame with the top-left corner of its original frame at (dx, dy). */
    public void draw(Platform p, int frame, int dx, int dy) {
        if (frame < 0 || frame >= w.length || w[frame] == 0 || h[frame] == 0) return;
        if (atX != null) {
            p.drawImage(name, atX[frame] * scale, atY[frame] * scale, w[frame] * scale, h[frame] * scale,
                    dx + inX[frame], dy + inY[frame], w[frame], h[frame]);
            return;
        }
        int sx = (frame % cols) * cellW, sy = (frame / cols) * cellH;
        p.drawImage(name, sx * scale, sy * scale, w[frame] * scale, h[frame] * scale,
                dx + offsetX, dy + offsetY, w[frame], h[frame]);
    }
}
