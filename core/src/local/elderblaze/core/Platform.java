package local.elderblaze.core;

import java.util.List;

/**
 * Everything the game needs from the device. The Android app and the
 * desktop test harness each provide one. All coordinates are in the game's
 * own 640x432 screen; the platform scales that to the real display.
 */
public interface Platform {
    /** Draw part of an image from assets/img/NAME.png. Source rect is in image pixels. */
    void drawImage(String name, int sx, int sy, int sw, int sh, int dx, int dy, int dw, int dh);

    void fillRect(int x, int y, int w, int h, int argb);

    /** Draw text with its left edge at x and its baseline at y. */
    void drawText(String text, int x, int y, int size, int argb);

    int textWidth(String text, int size);

    /** Lines of a text file under assets/. */
    List<String> readLines(String assetPath);

    /** Loop a music file under assets/, or stop the music when null; false when it cannot be played. */
    boolean playMusic(String assetPath);

    /** Whether a file is among the assets (the CD tracks are only in a build that was given them). */
    boolean hasAsset(String assetPath);

    /** Play a sound effect once: assets/audio/se/NAME.wav. */
    void playSound(String name);

    /**
     * Keep a piece of saved data between runs under a name; null erases it. The game uses "config" (the
     * four save slots, the options and the ranking), "metaN" (slot N's hero between adventures) and
     * "stick" (the walking stick's size and place), "gameN" (slot N's adventure in progress); "meta" and "game" are the single save of earlier builds.
     */
    void store(String key, String data);

    /** The data kept under a name, or null. */
    String fetch(String key);

    /** Ask for a line of text (a name); the answer comes back through Game.textEntered, or not at all. */
    void askText(String title, String initial, int maxLength);

    /**
     * Darken the pictures drawn from now on to a level 0-15 (the light map's shade tables, 0x444010): each
     * colour moves level - 1 steps of sixteen toward black (level 0 one step brighter, 1 as it is, 15
     * nearly black). Text and filled boxes are not affected.
     */
    void setShade(int level);

    /**
     * The one shade that is not a darkness: what is drawn shows only as a pale glass shape. The original turns each
     * pixel behind an unseen person to grey 106 + 8 * its step in its ramp (table 0x493d0c, ramp made at 0x44415a);
     * half of what is there and half of grey 212 comes to the same.
     */
    int GHOST = 16, GHOST_GREY = 212;

    /** Draw only inside this rectangle until unclip (the original's clipped blits, as for the companion's portrait). */
    void clip(int x, int y, int w, int h);

    void unclip();

    /**
     * How a shade level changes a colour, per channel c * SCALE + OFFSET. The original moves each palette
     * colour down its own 16-step ramp by level - 1 steps (0x444010), and its ramps step 6 to 17 a level;
     * these are the closest straight lines to that, fitted over every colour the floor tiles use
     * (palette WR2_PDAT): average brightness within a tenth of the original's at every level.
     */
    float[] SHADE_SCALE = {1.00f, 1f, 1.02f, 1.04f, 1.06f, 1.10f, 1.12f, 1.14f, 1.16f, 1.16f, 1.20f, 1.32f, 1.48f, 1.52f, 1.44f, 1.40f};
    float[] SHADE_OFFSET = {14, 0, -16, -34, -52, -72, -92, -112, -134, -152, -176, -220, -272, -300, -296, -300};

    /** Loudness of sound effects, 0 to 1 (the options panel's SOUND). */
    void setSoundVolume(float volume);

    /** A picture that will not be drawn for a while; the platform may free it. */
    void unloadImage(String name);

    void quit();
}
