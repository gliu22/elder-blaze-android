package local.elderblaze.core;

/** Something standing on the dungeon floor, drawn back to front by depth. */
final class Standing {
    float depth, x, y;
    Monster monster;
    boolean hero;
    /** A decoration's frame number, or 0. */
    int decor;
}
