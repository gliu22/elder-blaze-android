package local.elderblaze.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** One monster in the dungeon, plus the table of monster kinds. */
public final class Monster {

    /**
     * A kind of monster, read from assets/data/monsters.txt. The numbers are
     * the exe's own (its 68-byte records at 0x4770F0) for a level 1 monster.
     */
    public static final class Kind {
        public final int number, hp, atk, def, eva, hit, exp, element, flags;
        /** The second flag word (special abilities), the movement word and byte +0x3a of the exe's record. */
        public final int flags2, move, b3a;
        public final String[] name = new String[3];
        public final Sheet sheet;

        Kind(Platform p, String[] f) {
            number = Integer.parseInt(f[1]);
            hp = Integer.parseInt(f[2]);
            atk = Integer.parseInt(f[3]);
            def = Integer.parseInt(f[4]);
            eva = Integer.parseInt(f[5]);
            hit = Integer.parseInt(f[6]);
            exp = Integer.parseInt(f[7]);
            element = Integer.parseInt(f[8]);
            flags = (int) Long.parseLong(f[9], 16);
            name[Lang.EN] = f[10];
            name[Lang.JA] = f[11];
            name[Lang.ZH] = f[12];
            flags2 = (int) Long.parseLong(f[13], 16);
            move = (int) Long.parseLong(f[14], 16);
            b3a = Integer.parseInt(f[15]);
            sheet = new Sheet(p, String.format("M%03d", number));
        }

        /** The original's monsters start a floor asleep when this flag is set. */
        public boolean startsAsleep() { return (flags & 0x8) != 0; }
    }

    /** All monster kinds and the list of kinds each floor draws from. */
    public static final class Table {
        public final Map<Integer, Kind> kinds = new HashMap<>();
        private final Map<Integer, int[]> floors = new HashMap<>();

        public Table(Platform p) {
            for (String line : p.readLines("data/monsters.txt")) {
                if (line.startsWith("#") || line.trim().isEmpty()) continue;
                String[] f = line.split("\\|", -1);
                if (f[0].equals("monster")) {
                    Kind k = new Kind(p, f);
                    kinds.put(k.number, k);
                } else if (f[0].equals("floor")) {
                    String[] ids = f[2].isEmpty() ? new String[0] : f[2].split(",");
                    int[] row = new int[ids.length];
                    for (int i = 0; i < ids.length; i++) row[i] = Integer.parseInt(ids[i]);
                    floors.put(Integer.parseInt(f[1]), row);
                }
            }
        }

        /** Every kind a floor can draw from. The table repeats after floor 30. */
        public int[] candidates(int floor) {
            int[] row = floors.get((floor - 1) % 30 + 1);
            return row == null ? new int[0] : row.clone();
        }

        /**
         * The kinds that actually live on a floor this visit (0x453a81): up
         * to 99 picks from the floor's ten slots, each kind taken once, until
         * five places are filled. The ice monster takes two places and the
         * two big dragons take three, which is how the original keeps the
         * sprites it must hold in memory down.
         */
        public List<Kind> pickForFloor(Random rnd, int floor) {
            int[] row = new int[10];
            java.util.Arrays.fill(row, -1);
            int[] have = candidates(floor);
            System.arraycopy(have, 0, row, 0, Math.min(10, have.length));
            List<Kind> out = new ArrayList<>();
            int places = 0;
            for (int tries = 0; tries < 99 && places <= 4; tries++) {
                int i = rnd.nextInt(32768) % 10;
                if (row[i] < 0) continue;
                int id = row[i];
                row[i] = -1;
                places++;
                if (id == 8) places++;
                if (id == 0x26 || id == 3) places += 2;
                if (kinds.containsKey(id)) out.add(kinds.get(id));
            }
            return out;
        }
    }

    public final Kind kind;
    /** floor / 30 + 1 in the original, so 1 until the dungeon repeats. */
    public int level;
    /** This monster's own numbers: the kind's, raised for its level (0x423070). */
    public final int def, eva, hit, exp;
    /** Fixed for a monster; the companion's grows with its level. */
    public int maxHp;
    /** Attack can rise: the Minotaur and Ox Head gain a point from an axe they find. */
    public int atk;
    /** Working copies of the kind's ability and movement words; a staff or a theft changes them. */
    public int ability, moveWord;
    /** After a special attack lands it cannot use another until this clears (1 chance in 15 a turn). */
    public boolean recharging;
    /** Looks like a chest or a statue until someone comes next to it (Mimic, Xeroc). */
    public boolean disguised;
    /** Cannot be seen without help (Phantom, Specter). */
    public final boolean invisible;
    /** Its first move after waking is a random one. */
    public boolean firstMoveRandom;
    public int x, y, fromX, fromY, facing = 4, hp;
    /** Game clock time of the last move and attack, for animation. */
    public long movedAt = -10_000, attackedAt = -10_000;
    /** When it was last hit, and when it started dying (-1 while alive). */
    public long hurtAt = -10_000, dyingAt = -1;
    /** Its death cry has played (0x40db90). */
    public boolean cried;
    /** A split-off twin is not seen until this time: the blow that made it has to land first. */
    public long appearAt = -10_000;
    /** The hit points its bar shows until a blow that is still in the air lands. */
    public int barHp;
    public long barUntil = -10_000;
    /** What it carries and may drop when it dies, or null. */
    public Item.Thing carried;
    /** Asleep since the floor began; noise or a blow wakes it. */
    public boolean asleep;
    /** No noise wakes it (status bit 0x10 cleared): the hold and sleep scrolls leave every monster so. */
    public boolean deaf;
    /** Conditions put on it by scrolls and staffs. Held lasts until it is hit; the rest count turns. */
    public boolean held;
    /**
     * Numb (flag 0x10000000, set only by a thrown restore, paralysis or CH potion, 0x41e798): it does nothing,
     * but it is not asleep: it can be missed, and the timer runs twice an action as for confusion (0x4259a0).
     */
    public boolean numb;
    /**
     * One of the monsters of the rescue an adventurer has come to (flag 0x10000, set at 0x42a28f): the rescue
     * lasts while any marked monster lives. A teleport takes the mark off (0x440211).
     */
    public boolean marked;
    /**
     * Conditions from scrolls, staffs, potions and the companion (flags +0x18: 0x2000008 timed sleep, 0x200
     * confused, 0x2 slowed, 0x1 hasted), and the one status timer they all share (+0x28): each new condition
     * restarts it; asleep it counts down to waking, awake it counts once an action and at exactly 0 the
     * haste, slowness and confusion end together (0x426431). A confused monster's random walk counts it a
     * second time (0x4259a0). Staff timers are set doubled, as in the original.
     */
    public int timer;

    /** The timer is one byte (+0x28): counted down from 0 it stands at 255, and comes back to 0 after 256 counts. */
    public void tick() { timer = (timer - 1) & 0xff; }

    /** At or below 0 as the original's signed tests read that byte (0x4259c8, 0x42630e). */
    public boolean timerOut() { return timer == 0 || timer > 127; }
    public boolean timedSleep, confused, slowed, hasted;
    /**
     * Where it is going (monster +0x30) and the waypoint on the way (+0x34),
     * and the step cache the original keeps per slot (0x490274 + 16 * slot):
     * the waypoint last stepped toward, the direction taken, the room the
     * route was aiming at, and whether the waypoint is new.
     */
    public int targetX = -1, targetY = -1, wayX, wayY, cacheX = -1, cacheY = -1, cacheDir = 4, cacheRoom = -1;
    /** The cell the monsters' planner (0x426090) has it stepping to this turn, or -1 while it stays. */
    public int planX = -1, planY = -1, planStep;
    /** A hasted monster's second step, planned in the planner's second pass from where the first will leave it. */
    public int plan2X = -1, plan2Y = -1, plan2Step;
    public boolean cacheNew;

    public Monster(Kind kind, int x, int y, int level) {
        this.kind = kind;
        this.level = level;
        this.x = fromX = x;
        this.y = fromY = y;
        int up = level - 1;
        maxHp = hp = kind.hp + 3 * (kind.hp / 5) * up;
        atk = kind.atk + 2 * (kind.atk / 4) * up;
        def = kind.def + 2 * (kind.def / 5) * up;
        eva = kind.eva + 2 * (kind.eva / 4) * up;
        hit = kind.hit + 2 * (kind.hit / 4) * up;
        exp = kind.exp + 2 * (kind.exp / 4) * up;
        ability = kind.flags2;
        moveWord = kind.move;
        disguised = (kind.flags & 0x20000) != 0;
        invisible = (kind.flags & 0x4) != 0;
        firstMoveRandom = (kind.flags & 0x1000000) != 0;
    }

    /** How it looked before something that is not seen to have happened yet (Game.unveil). */
    static final class Look {
        final Monster who;
        final int x, y, hp;
        final boolean disguised, asleep, confused;
        final long hurtAt, dyingAt;
        long until;

        Look(Monster m) {
            who = m;
            x = m.x;
            y = m.y;
            hp = m.hp;
            disguised = m.disguised;
            asleep = m.sleeping();
            confused = m.confused;
            hurtAt = m.hurtAt;
            dyingAt = m.dyingAt;
        }

        boolean differs() { return x != who.x || y != who.y || hp != who.hp || disguised != who.disguised || asleep != who.sleeping() || confused != who.confused; }
    }

    private final List<Look> looks = new ArrayList<>();

    void keepShowing(Look l) {
        int i = 0;
        while (i < looks.size() && looks.get(i).until <= l.until) i++;
        looks.add(i, l);
    }

    /** How it is still to be shown, or null for as it is. */
    Look look(long clock) {
        while (!looks.isEmpty() && looks.get(0).until <= clock) looks.remove(0);
        return looks.isEmpty() ? null : looks.get(0);
    }

    void showNow() { looks.clear(); }

    /** Flutters about at random and attacks only now and then (bats, Phantom, Specter). */
    public boolean erratic() { return (kind.flags & 0x80) != 0; }
    /** Never leaves its cell (Venus Flytrap). */
    public boolean rooted() { return (kind.flags & 0x40000000) != 0; }
    /** The Imp's and Demon's magic power, raised for level like the other numbers. */
    public int magic() { return kind.b3a + 2 * (kind.b3a / 4) * (level - 1); }

    /** Asleep for any reason: the hero cannot miss it then. */
    public boolean sleeping() { return asleep || timedSleep; }
}
