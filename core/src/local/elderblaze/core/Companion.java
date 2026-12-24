package local.elderblaze.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The companion's own numbers, as the original keeps them in its record at
 * 0x48b7d8 (docs/classes_and_world.md section 4, docs/companion.md). Where it
 * stands, its hit points and its animation live in a Monster.
 */
public final class Companion {
    public static final int MAX_LEVEL = 29;
    /** The levels at which a form's five abilities are learned, and their bits by form (0x46b908, 0x46ba48). */
    public static final int[] LEARN_AT = {3, 5, 7, 9, 11};
    public static final int[][] ABILITY = {{0x1, 0x2, 0x4, 0x8, 0x10}, {0x20, 0x40, 0x80, 0x100, 0x200},
            {0x400, 0x800, 0x1000, 0x2000, 0x4000}, {0x8000, 0x10000, 0x20000, 0x400000, 0x800000}};

    public int level = 1, exp, maxHp = 20, ch = 100;
    /** 0..1000; it rises when the companion is kept close and fed, and falls when left behind or hurt. */
    public int loyalty = 500;
    /** 0..88, 44 in the middle: below is bolder (more attack), above more careful (more defence). */
    public int slider = 44;
    /** -1 its own judgment, 0 support, 1 defend, 2 use abilities often, 3 stay, 4 look for items. */
    public int order = -1;
    /** -1 the first shape, then 0..3 once it reaches level 2 with enough bonus points in a row. */
    public int form = -1;
    public int abilities;
    /** The three rows of bonus points that bend its growth: attack and dexterity, defence and agility, intelligence. */
    public int b0, b1, b2;
    /** What it has swallowed for safe keeping; it holds as many things as its level, up to 7. */
    public final List<Item.Thing> bag = new ArrayList<>();
    public int bagSize = 1;
    /**
     * Timed states put on it by potions and monsters, as the hero has them: flags (+0x68) and the one timer they
     * share (+0x76, 0x431ed1). A new state takes the place of the others (mask 0x2038077) but leaves haste alone.
     */
    public static final int PARALYSED = 0x1, CONFUSED = 0x2, FROZEN = 0x4, BLIND = 0x20, ASLEEP = 0x40, FAST = 0x80,
            UNSEEN = 0x8000, TIRELESS = 0x20000, TIMED = 0x2038077;
    public int flags, timer;
    /** The record's own ATK number (+0x44, 8 to start with) that potions move, and the most it has been (+0x45). */
    public int atkOwn = 8, atkTop = 8;

    /** Paralysed, frozen or asleep: it plans nothing (0x436d16; a hold is kept apart). */
    public boolean cannotAct() { return (flags & (PARALYSED | FROZEN | ASLEEP)) != 0; }
    /** Confused or blind: it only turns about, and its CH counts half toward a hit (0x436d21, 0x401cb0). */
    public boolean muddled() { return (flags & (CONFUSED | BLIND)) != 0; }
    public void put(int flag, int turns) {
        flags = (flags & ~TIMED) | flag;
        timer = Math.max(0, Math.min(255, turns));
    }

    private int curve(double per, double weight, int points, double base) {
        return Math.min(70, Math.abs((int) (Math.sin(level / per) * (points * weight + base))) + 1);
    }

    // each total is the record's own starting number plus the curve for its level (0x41c380)
    public int atk() { return atkOwn + curve(52, 1.428571, b0, 50) + (form == 0 ? 2 : form == 2 ? 1 : 0); }
    public int def() { return 10 + curve(50, 1.666667, b1, 52) + (form == 1 ? 2 : form == 2 ? 1 : 0); }
    public int dex() { return 10 + curve(52, 1.25, b0, 50) + (form == 1 ? 2 : form == 3 ? 1 : 0); }
    public int agl() { return 10 + curve(50, 1.0, b1, 52) + (form == 0 ? 2 : form == 3 ? 1 : 0); }
    public int intl() { return 10 + curve(51, 0.833333, b2, 51) + (form == 2 ? 2 : form == 3 ? 1 : 0); }

    /** The sheet for its shape: SQU000 at first, then 002, 001, 003, 004 for forms 0 to 3 (0x415440). */
    public String sheetName() {
        return form == 0 ? "SQU002" : form == 1 ? "SQU001" : form == 2 ? "SQU003" : form == 3 ? "SQU004" : "SQU000";
    }

    /**
     * On reaching level 2 the bonus rows decide its shape (0x40d5c8): the
     * fullest row if it has 8 or more, or the fourth shape when the top two
     * rows are level and every row has at least 2. True when it changed.
     */
    public boolean decideForm() {
        int[] b = {b0, b1, b2};
        int i = b0 < b1 ? 1 : 0;
        if (b[i] < b2) i = 2;
        int j = i == 0 ? (b1 >= b2 ? 1 : 2) : i == 1 ? (b0 >= b2 ? 0 : 2) : (b0 >= b1 ? 0 : 1);
        int was = form;
        if (b[i] == b[j] && b0 >= 2 && b1 >= 2 && b2 >= 2) form = 3;
        else if (b[i] >= 8) form = i;
        return form != was;
    }

    /** The ability bit learned on reaching this level, or 0. */
    public int learnedAt(int newLevel) {
        if (form < 0) return 0;
        for (int k = 0; k < LEARN_AT.length; k++) if (LEARN_AT[k] == newLevel && (abilities & ABILITY[form][k]) == 0) return ABILITY[form][k];
        return 0;
    }

    /** Which of the 20 abilities a bit is, 0..19 in table order. */
    public static int abilityIndex(int bit) {
        for (int f = 0; f < 4; f++) for (int k = 0; k < 5; k++) if (ABILITY[f][k] == bit) return f * 5 + k;
        return -1;
    }
}
