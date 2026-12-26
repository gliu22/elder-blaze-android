package local.elderblaze.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The game itself, independent of Android. The host calls tick() with the
 * time passed, render() to draw a frame, and the touch methods for input.
 *
 * What is the original's and what is a stand-in:
 *  - art, music, monster names, monster attack dice and the list of
 *    monsters per floor are the original game's;
 *  - the floor layout, the hero's numbers (hit points, damage, chance to
 *    hit) and monster levels are stand-ins until the original's are read
 *    out of the exe. They are marked PLACEHOLDER below.
 */
public final class Game {
    public static final int W = 640, H = 432;

    // Frame layout of a character sheet: animations x 8 directions x 8 frames.
    // Which animation is which is read off the sheets by eye.
    // Monsters: walk, stand, attack, hurt/die. The hero has a fifth (use or cast).
    private static final int ANIM_WALK = 0, ANIM_STAND = 1, ANIM_ATTACK = 2, ANIM_HURT = 3;
    private static final int FRAMES_PER_DIR = 8, FRAMES_PER_ANIM = 64;
    // Where a character's feet are inside its original 252-wide frame.
    private static final int FOOT_X = 122, FOOT_Y = 58;
    /**
     * Where the centre of a figure's 252-wide frame goes, measured from the middle of its tile. Figures are
     * registered by the centre of their frame: a man's feet are 31 below it whatever the frame's height.
     */
    private static final int CENTRE_X = 4, CENTRE_Y = -25;
    // Tile sheet frames.
    private static final int FIXTURE_FRAMES = 8;
    // PLACEHOLDER: the companion's numbers and behaviour are stand-ins.
    private static final int SQUIRE_KIND = 900;
    private static final int TILE_W = 64, TILE_H = 32;
    private static final float STEP_MS = 220f;
    /**
     * A blow in the original's melee routine (0x44f740), eight frames of 50 ms at its default speed: four frames
     * of the swing; then the blow is worked out (0x4033a0), the hit sound plays and the struck one takes its hurt
     * pose with the damage rising over it; the swing's other four frames run beside the first four of that; then
     * the hurt pose and the number run their last four frames with the hero held on the swing's last frame.
     * A slime's twin is on its tile from the moment the blow is worked out.
     */
    private static final int FRAME_MS = 50, HIT_MS = 4 * FRAME_MS, REACT_MS = 8 * FRAME_MS;
    /** How high the number stands over its tile in each of the eight frames (0x480764). */
    private static final int[] POP_Y = {-26, -32, -38, -44, -38, -32, -32, -32};
    /** Numbers now rising: tile x, y, the amount, the digit set (6 orange for harm, 5 cyan for healing), 1 for a person, when it starts. */
    private final List<long[]> pops = new ArrayList<>();
    private final List<Object[]> soundsDue = new ArrayList<>();
    private long reactUntil;
    /**
     * A monster's blow (0x40fe70): its whole eight-frame swing plays first; then the blow is worked out
     * (0x402b90), its sound plays (0x41d0e0, or se42 for a critical) and the one struck takes its hurt
     * pose with the number rising for eight frames. Monsters strike one after another, each waiting for
     * the last. blowCursor is when the next blow of this turn may start; landing is when the one being
     * worked out shows, -1 outside a monster's blow.
     */
    private static final int SWING_MS = 8 * FRAME_MS;
    private long blowCursor = -1, landing = -1, blowsUntil = -10_000, dieAt = -1;
    private boolean landed, monsterCritical;
    /** HP the bar still shows until a blow is seen to land: when, how much. */
    private final List<long[]> heroLoss = new ArrayList<>();
    /** A critical knock-back (0x410020): the hero is drawn on the old tile until the blow shows. */
    private int knockDX, knockDY;
    private long knockUntil = -10_000;
    /** Each kind's death cry (0x41d120, table 0x46dd38): sound slots 11-16, se52-se57. */
    private static final int[] DEATH_CRY = {12, 11, 14, 14, 11, 15, 14, 12, 14, 14, 11, 12, 13, 13, 12, 15, 11, 11, 15, 14, 11, 12,
            15, 12, 14, 12, 12, 14, 14, 12, 16, 16, 11, 11, 15, 14, 13, 14, 14, 15, 15, 16, 12, 14};

    private long at() { return landing >= 0 ? landing : clock; }

    // The original plays a picture through and only then works out what it did, so nothing is ever seen to change
    // before its cause. Here all is worked out at once; so whatever that changed goes on being shown as it was
    // until the picture has played: scene() before, unveil() after.

    /** The numbers of the two panels as they stood. */
    private static final class Panel {
        int level, hng, ch, maxHp, badge, mateLevel, mateCh, mateCond, mateMax, heroLooks, mateLooks, npcLooks;
        String mark = "", mateMark = "";
        boolean mateAlive, npcHostile;
        long until;

        boolean same(Panel o) {
            return level == o.level && hng == o.hng && ch == o.ch && maxHp == o.maxHp && badge == o.badge && mateLevel == o.mateLevel
                    && mateCh == o.mateCh && mateCond == o.mateCond && mateMax == o.mateMax && mark.equals(o.mark)
                    && mateMark.equals(o.mateMark) && mateAlive == o.mateAlive && npcHostile == o.npcHostile
                    && heroLooks == o.heroLooks && mateLooks == o.mateLooks && npcLooks == o.npcLooks;
        }
    }

    /** What could be seen at one moment. */
    private static final class Scene {
        final List<Monster.Look> looks = new ArrayList<>();
        final List<Item.Thing> things = new ArrayList<>();
        final List<int[]> places = new ArrayList<>();
        Panel panel;
        long hp;
    }

    private final List<Panel> panels = new ArrayList<>();
    /** Those gone or changed into something else, still standing there until it is seen to happen. */
    private final List<Monster.Look> ghosts = new ArrayList<>();
    /** Things on the floor not seen yet, and those already gone but still seen: thing, x, y, until. */
    private final java.util.IdentityHashMap<Item.Thing, Long> veiled = new java.util.IdentityHashMap<>();
    private final List<Object[]> goneThings = new ArrayList<>();
    /** A trap taken away by the companion, still seen: x, y, kind, until. */
    private long[] goneTrap;

    private Panel panelNow() {
        Panel n = new Panel();
        n.level = level;
        n.hng = hng;
        n.ch = ch;
        n.maxHp = heroMaxHp;
        n.badge = badge();
        n.mark = stateMark();
        n.mateAlive = squireAlive();
        n.mateLevel = mate.level;
        n.mateCh = mate.ch;
        n.mateCond = mateCondition();
        n.mateMark = mateMark();
        n.mateMax = squire == null ? 1 : squire.maxHp;
        n.npcHostile = npcHostile;
        n.heroLooks = looksHero();
        n.mateLooks = looksMate();
        n.npcLooks = looksNpc();
        return n;
    }

    // How a state shows on a person (0x44b234..0x44b496). One who is paralysed, frozen, asleep or in a leg trap (flags
    // 0x445) is a still blue figure, the frozen in the hurt pose, whatever else happens to it; asleep with little Zs
    // beside it. Otherwise one unseen is a shape of glass (0x8000), and one confused sways like water if it is the hero
    // and has stars going round its head if it is anybody else (0x2). A flytrap's hold (0x200) does not show.
    public static final int LOOKS_STILL = 1, LOOKS_FROZEN = 2, LOOKS_ASLEEP = 4, LOOKS_GLASS = 8, LOOKS_DIZZY = 16;

    private int looksHero() {
        return status == ST_FROZEN ? LOOKS_STILL | LOOKS_FROZEN : status == ST_ASLEEP ? LOOKS_STILL | LOOKS_ASLEEP
                : status == ST_PARALYSED || legTrap ? LOOKS_STILL : status == ST_INVISIBLE ? LOOKS_GLASS : status == ST_CONFUSED ? LOOKS_DIZZY : 0;
    }

    private int looksMate() {
        int f = mate.flags;
        return (f & Companion.FROZEN) != 0 ? LOOKS_STILL | LOOKS_FROZEN : (f & Companion.ASLEEP) != 0 ? LOOKS_STILL | LOOKS_ASLEEP
                : (f & Companion.PARALYSED) != 0 ? LOOKS_STILL : (f & Companion.UNSEEN) != 0 ? LOOKS_GLASS : (f & Companion.CONFUSED) != 0 ? LOOKS_DIZZY : 0;
    }

    private int looksNpc() { return npcStill ? npcSleeping ? LOOKS_STILL | LOOKS_ASLEEP : LOOKS_STILL : npcDazedTurns ? LOOKS_DIZZY : 0; }

    /** Test hooks: how the hero, the companion and the adventurer are shown now. */
    public int heroLooks() { return heroLooksNow(); }
    public int mateLooks() { return squire == null ? 0 : looksOf(squire); }
    public int adventurerLooks() { return npc == null ? 0 : looksOf(npc); }

    /** The original finishes a step or a blow before the state is on; here the step may still be on its way. */
    private int heroLooksNow() {
        int l = panelShown().heroLooks;
        return walking || attacking() ? l & ~(LOOKS_STILL | LOOKS_FROZEN | LOOKS_ASLEEP) : l;
    }

    private int looksOf(Monster m) {
        if (m.dyingAt >= 0) return 0;
        int l = m == squire ? panelShown().mateLooks : m == npc ? panelShown().npcLooks : 0;
        boolean busy = clock - m.movedAt < STEP_MS || clock >= m.attackedAt && clock - m.attackedAt < ATTACK_MS;
        return busy ? l & ~(LOOKS_STILL | LOOKS_FROZEN | LOOKS_ASLEEP) : l;
    }

    private final java.util.Map<String, Sheet> stillSheets = new java.util.HashMap<>();
    private Sheet marks;

    /** A person in the scene, as its state shows it; (sx, sy) is the middle of its tile and `lit` the shade it stands in. */
    private void drawPerson(Sheet sheet, int frame, int facing, int looks, boolean isHero, int sx, int sy, int lit) {
        int x = sx + CENTRE_X, y = sy + CENTRE_Y;
        if ((looks & LOOKS_STILL) != 0) {
            // the blue takes the place of the darkness (one table or the other)
            p.setShade(1);
            stillSheet(sheet).drawCentred(p, (facing & 7) + ((looks & LOOKS_FROZEN) != 0 ? 8 : 0), x, y);
            if ((looks & LOOKS_ASLEEP) != 0) mark(0, 12, sx - 2, sy - 64);
        } else if ((looks & LOOKS_GLASS) != 0) {
            p.setShade(Platform.GHOST);
            sheet.drawCentred(p, frame, x, y);
        } else if ((looks & LOOKS_DIZZY) != 0 && isHero) {
            sheet.drawCentredWavy(p, frame, x, y, (int) (clock / 12 % 376));
        } else {
            sheet.drawCentred(p, frame, x, y);
            if ((looks & LOOKS_DIZZY) != 0) mark(3, 6, sx - 16, sy - 52);
        }
        p.setShade(lit);
    }

    private Sheet stillSheet(Sheet sheet) {
        String name = "STILL_" + sheet.name;
        Sheet still = stillSheets.get(name);
        if (still == null) stillSheets.put(name, still = new Sheet(p, name));
        return still;
    }

    /** One of EF_NM's three-picture marks, `round` ticks for all three: Zs from 0 (0x44b2a3), stars from 3 (0x44b453). */
    private void mark(int first, int round, int x, int y) {
        if (marks == null) marks = new Sheet(p, "EF_NM");
        p.setShade(1);
        marks.draw(p, first + (int) (clock / FRAME_MS % round) / (round / 3), x, y);
    }

    /** The panels as they are to be shown now. */
    private Panel panelShown() {
        while (!panels.isEmpty() && panels.get(0).until <= clock) panels.remove(0);
        return panels.isEmpty() ? panelNow() : panels.get(0);
    }

    private long pendingHp() {
        long hp = heroHp;
        for (long[] loss : heroLoss) if (loss[0] > clock) hp += loss[1];
        return hp;
    }

    private Scene scene() {
        Scene s = new Scene();
        for (Monster m : monsters) s.looks.add(new Monster.Look(m));
        if (squire != null) s.looks.add(new Monster.Look(squire));
        if (npc != null) s.looks.add(new Monster.Look(npc));
        s.things.addAll(lying);
        s.places.addAll(lyingAt);
        s.panel = panelNow();
        s.hp = pendingHp();
        return s;
    }

    private static boolean holds(List<?> list, Object it) {
        for (Object o : list) if (o == it) return true;
        return false;
    }

    /** Whatever has changed since `was` is seen to change only at `when`; harm to one already seen earlier keeps its own time. */
    private void unveil(Scene was, long when) {
        if (when <= clock) return;
        for (Monster.Look l : was.looks) {
            Monster m = l.who;
            if (m != squire && m != npc && !holds(monsters, m)) {
                l.until = when;
                ghosts.add(l);
            } else if (l.differs()) {
                l.until = l.dyingAt < 0 && m.dyingAt >= 0 ? m.dyingAt : m.hurtAt != l.hurtAt ? m.hurtAt : when;
                if (l.until > clock) m.keepShowing(l);
            }
        }
        for (Monster m : monsters) {
            boolean stood = false;
            for (Monster.Look l : was.looks) stood |= l.who == m;
            if (!stood) m.appearAt = Math.max(m.appearAt, when);
        }
        for (int i = 0; i < was.things.size(); i++) {
            Item.Thing t = was.things.get(i);
            if (t != flying && !holds(lying, t)) goneThings.add(new Object[]{t, was.places.get(i)[0], was.places.get(i)[1], when});
        }
        for (Item.Thing t : lying) {
            if (t == flying || holds(was.things, t)) continue;
            Long till = veiled.get(t);
            if (till == null || till < when) veiled.put(t, when);
        }
        if (!was.panel.same(panelNow())) {
            was.panel.until = when;
            int i = 0;
            while (i < panels.size() && panels.get(i).until <= when) i++;
            panels.add(i, was.panel);
        }
        long rest = was.hp - pendingHp();
        if (rest != 0) heroLoss.add(new long[]{when, rest});
    }

    private boolean veiled(Item.Thing t) {
        Long till = veiled.get(t);
        if (till == null) return false;
        if (clock < till) return true;
        veiled.remove(t);
        return false;
    }

    /**
     * What follows a death, once the fallen has cried out and shrunk away (0x40db90 plays that, then 0x402e80): what
     * it leaves, the experience and any new level.
     */
    private void spoils(Monster m, int killerLuck, boolean ours, boolean experience, boolean byMate) {
        long was = landing;
        boolean saying = blowSaying;
        Scene before = scene();
        landing = m.dyingAt + DIE_MS;
        blowSaying = true;
        dropFrom(m, killerLuck, ours);
        if (experience) shareExp(m.exp, byMate);
        unveil(before, landing);
        landing = was;
        blowSaying = saying;
    }

    /** Test hooks: how a figure is shown now, and whether a thing lying there can be seen yet. */
    public int[] shownAt(Monster m) {
        Monster.Look l = lookOf(m);
        return l == null ? new int[]{m.x, m.y} : new int[]{l.x, l.y};
    }
    public boolean shownAsleep(Monster m) {
        Monster.Look l = lookOf(m);
        return l == null ? m.sleeping() : l.asleep;
    }
    private Monster.Look lookOf(Monster m) {
        for (Monster.Look l : ghosts) if (l.who == m && clock < l.until) return l;
        return m.look(clock);
    }
    public boolean shownThere(Monster m) {
        for (Monster.Look l : ghosts) if (l.who == m && clock < l.until) return true;
        return (m == squire || m == npc || holds(monsters, m)) && clock >= m.appearAt;
    }
    public boolean thingShown(Item.Thing t) { return holds(lying, t) && !veiled(t) && !(t == flying && clock < flyUntil); }
    public int shownHp() { return shownHeroHp(); }
    public int shownLevel() { return panelShown().level; }
    public int shownCh() { return panelShown().ch; }
    public int shownBadge() { return panelShown().badge; }
    public boolean picturePlaying() {
        for (Shot s : shots) if (clock < s.end) return true;
        return false;
    }

    /**
     * Something in the air or on a tile for a while (the original's effect records at 0x484970):
     * 0 a hero's arrow or knife, frame base + direction (EFCT.V8, 0x44b75e); 1 a spell's picture on
     * a tile, frame base + step, eight steps; 2 a monster's breath, its own sheet's frames from 320,
     * four a direction, growing a third larger each frame (0x44b4e1).
     */
    private static final class Shot {
        final int type, dir, base, lift;
        final float x0, y0, x1, y1, maxScale;
        final long start, end;
        final Sheet sheet;

        Shot(int type, float x0, float y0, float x1, float y1, long start, long end, int dir, Sheet sheet, int base,
             float maxScale, int lift) {
            this.type = type;
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
            this.start = start;
            this.end = end;
            this.dir = dir;
            this.sheet = sheet;
            this.base = base;
            this.maxScale = maxScale;
            this.lift = lift;
        }
    }

    private final List<Shot> shots = new ArrayList<>();
    private Sheet efct;
    /** A wizard's spells (0x44dcc0): the sound each casts with, its picture (EFCT row, +9), and its spread. */
    private static final int[] SPELL_SOUND = {84, 83, 66, 69, 72, 75, 67, 70, 73, 76, 71, 74, 77, 78, 79, 38, 80};
    private static final int[] SPELL_FX = {0, 1, 2, 3, 4, 5, 2, 3, 4, 5, 3, 4, 5, 6, 6, 7, 8};
    private static final int[] SPELL_AREA = {1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 2, 3, 1, 1};
    /** How many tiles each spread covers, and in which order the pictures start, one a frame (0x4806f0, 0x4806f4). */
    private static final int[] AREA_CELLS = {0, 1, 5, 13};
    private static final int[] AREA_DX = {0, 0, 1, 0, -1, 1, 1, -1, -1, 0, 2, 0, -2};
    private static final int[] AREA_DY = {0, -1, 0, 1, 0, -1, 1, 1, -1, -2, 0, 2, 0};
    /** The four kinds whose breath flies (0x40fc9b: numbers 3, 8, 0x26, 0x2b); only their sheets have the frames for it. */
    private static boolean breathFlies(Monster m) {
        int k = m.kind.number;
        return k == 3 || k == 8 || k == 0x26 || k == 0x2b;
    }

    /**
     * The Imp's and the Demon's spell (0x410250): no swing; its picture (EFCT 120-127) plays on the target's
     * tile, the Demon's on the four around it too, one tile a frame (0x44dd50); then the blow is worked out.
     */
    private void thunderPictures(Monster m, int tx, int ty) {
        if ((m.ability & 0xc0) == 0) return;
        int cells = (m.ability & 0x80) != 0 ? 5 : 1;
        landing = m.attackedAt + (cells + 7) * FRAME_MS;
        spellLight(tx, ty, cells, m.attackedAt, landing);
        for (int i = 0; i < cells; i++) {
            int x = tx + AREA_DX[i], y = ty + AREA_DY[i];
            if (x < 0 || y < 0 || x >= Dungeon.SIZE || y >= Dungeon.SIZE) continue;
            shots.add(new Shot(1, x, y, x, y, m.attackedAt + i * FRAME_MS, m.attackedAt + (i + 8) * FRAME_MS, 0, efct(), 120, 1f, 0));
        }
    }

    private Sheet efct() {
        if (efct == null) efct = new Sheet(p, "EFCT");
        return efct;
    }

    /** Test hook: how many shots or spell pictures are showing now. */
    public int shotsShown() {
        int n = 0;
        for (Shot s : shots) if (clock >= s.start && clock < s.end) n++;
        return n;
    }

    /** Steps of a shot's flight, two frames a tile, and the first monster it meets on the way (0x44f010). */
    private int lineSteps;

    private Monster firstInLine(int tx, int ty, Monster aimed) {
        int dist = Math.max(Math.abs(tx - px), Math.abs(ty - py)), steps = 2 * dist;
        lineSteps = steps;
        for (int s = 1; s <= steps; s++) {
            int x = px + Math.round((tx - px) * (float) s / steps), y = py + Math.round((ty - py) * (float) s / steps);
            Monster m = monsterAt(x, y);
            if (m != null) {
                lineSteps = s;
                return m;
            }
        }
        return aimed;
    }

    private void renderShots(float cx, float cy, int originX, int originY) {
        for (int i = shots.size() - 1; i >= 0; i--) {
            Shot s = shots.get(i);
            if (clock >= s.end) {
                shots.remove(i);
                continue;
            }
            if (clock < s.start) continue;
            float t = s.end > s.start ? (clock - s.start) / (float) (s.end - s.start) : 1f;
            float x = s.x0 + (s.x1 - s.x0) * t, y = s.y0 + (s.y1 - s.y0) * t;
            int sx = originX + Math.round((x - cx - (y - cy)) * (TILE_W / 2f));
            int sy = originY + Math.round((x - cx + (y - cy)) * (TILE_H / 2f));
            int step = (int) ((clock - s.start) / FRAME_MS);
            if (s.type == 0) {
                s.sheet.drawCentred(p, s.base + s.dir, sx + CENTRE_X, sy + CENTRE_Y - s.lift);
            } else if (s.type == 1) {
                s.sheet.drawCentred(p, s.base + Math.min(7, step), sx + CENTRE_X, sy + CENTRE_Y - s.lift);
            } else if (s.type == 3) {
                s.sheet.drawCentred(p, s.base + (step & 7), sx + CENTRE_X, sy + CENTRE_Y - s.lift);
            } else if (s.type == 4) {
                // a thrown thing, as it lies on a floor: 44 above its tile to start, three lower a frame (0x40d06c, 0x40d0e0)
                s.sheet.draw(p, s.base, sx - TILE_W / 2, sy + 8 - s.sheet.height(s.base) - Math.max(0, s.lift - 3 * step));
            } else {
                float scale = Math.min(s.maxScale, 1f + step / 3f);
                int frame = s.base + 4 * s.dir + (step & 3);
                if (frame < s.sheet.count()) s.sheet.drawCentredScaled(p, frame, sx + CENTRE_X, sy + CENTRE_Y - s.lift, scale);
            }
        }
    }

    private void soundWhen(String event, long at) {
        if (at <= clock) sound(event);
        else soundAt(event, at);
    }

    private int shownHeroHp() {
        int hp = heroHp;
        for (int i = heroLoss.size() - 1; i >= 0; i--) {
            if (clock >= heroLoss.get(i)[0]) heroLoss.remove(i);
            else hp += (int) heroLoss.get(i)[1];
        }
        return Math.min(panelShown().maxHp, hp);
    }

    private void clearBlows() {
        blowCursor = -1;
        landing = -1;
        blowsUntil = -10_000;
        dieAt = -1;
        heroLoss.clear();
        knockUntil = -10_000;
        fallAt = -1;
        shots.clear();
        saysDue.clear();
        blowSaying = false;
        panels.clear();
        ghosts.clear();
        veiled.clear();
        goneThings.clear();
        goneTrap = null;
        beforeBlow = null;
        if (squire != null) squire.showNow();
        if (npc != null) npc.showNow();
    }

    /** Test hooks: whether blows are still playing out, and the HP the bar shows. */
    public boolean blowsPending() { return clock < blowsUntil || dieAt >= 0 || fallAt >= 0; }
    public boolean ready() { return !busy(); }
    public int barHeroHp() { return shownHeroHp(); }

    private void pop(int x, int y, int value, boolean heal, boolean person, long at) {
        pops.add(new long[]{x, y, Math.max(0, value), heal ? 5 : 6, person ? 1 : 0, at});
    }

    private void soundAt(String event, long at) { soundsDue.add(new Object[]{event, at}); }

    public int popsShown() { return pops.size(); }

    /** The rising numbers (0x40dc70 for monsters, 0x40d300 for people): the large digits, ending 16 right of the tile's middle. */
    private void renderPops(float cx, float cy, int originX, int originY) {
        for (int i = pops.size() - 1; i >= 0; i--) {
            long[] n = pops.get(i);
            if (clock < n[5]) continue;
            int step = (int) ((clock - n[5]) / FRAME_MS);
            if (step >= 8) {
                pops.remove(i);
                continue;
            }
            int sx = originX + Math.round((n[0] - cx - (n[1] - cy)) * (TILE_W / 2f));
            int sy = originY + Math.round((n[0] - cx + (n[1] - cy)) * (TILE_H / 2f));
            String digits = String.valueOf(n[2]);
            int top = sy - TILE_H / 2 + POP_Y[step] - (n[4] == 1 ? 18 : 0), right = sx + 16;
            for (int d = 0; d < digits.length(); d++) {
                font.draw(p, (int) n[3] * 10 + digits.charAt(d) - '0', right - 16 * (digits.length() - d), top);
            }
        }
    }

    private static final int ATTACK_MS = 400, HURT_MS = 400;
    /** A dying monster (0x40db90): its eight hurt frames, then four frames squeezed thinner (0x44af4d). */
    private static final int DIE_MS = 600;

    // The hero is the trainee (class 0, the P_M000 sprite). The starting
    // numbers are the exe's own, from the per-class tables the new-game
    // routine reads (0x47ea00, 0x4310b0); a trainee then adds their level to
    // every one of them (0x404f00).
    private static final int LUCK = 9, PACK_SIZE = 24, MAX_LEVEL = 29, MAX_HP = 99;
    /** Experience needed to leave each level, from the exe's table at 0x46b874. */
    private static final int[] EXP_FOR = {0, 8, 20, 40, 80, 160, 320, 640, 1300, 2600, 5200, 10000, 20000, 40000,
            80000, 130000, 190000, 260000, 340000, 430000, 530000, 640000, 760000, 890000, 1130000, 1280000,
            1440000, 1610000, 3220000};
    /** Monsters that always carry one special piece of gear: {monster, item} (jump table 0x423698). */
    private static final int[][] FIXED_CARRY = {{2, 25}, {3, 48}, {6, 24}, {8, 47}, {9, 41}, {12, 46}, {21, 42}, {28, 40}, {29, 23}};
    /** How much of the defence a blow gets past, by where it lands: 2 is head-on, 6 from behind (0x402604). */
    private static final int[] FACING_CUT = {4, 5, 0, 5, 3, 4, 2, 3};
    /** The same for a blow between two characters (jump table 0x4021ec): places 4 and 5 are the other way round. */
    private static final int[] CHAR_FACING_CUT = {4, 5, 0, 5, 4, 3, 2, 3};
    /** The six looks of the dungeon, five floors each, and the three tile sets of each look (0x415170). */
    private static final String[][] TILE_SETS = {{"BGA0", "BGA2", "BGA1"}, {"BGB0", "BGB1", "BGB2"},
            {"BGC1", "BGC0", "BGC0"}, {"BGD0", "BGD1", "BGD2"}, {"BGE1", "BGE0", "BGE0"}, {"BGF0", "BGF1", "BGF2"}};

    private static final int TITLE = 0, DUNGEON = 2, SOUND_TEST = 3, INVENTORY = 4, ASK_STAIRS = 5,
            RESULT = 6, ENDING = 7, RANKING = 8, SPELLS = 9, STOCK = 10, DYING = 11, STATUS_WND = 12, SQUIRE_WND = 13, PREP = 14;
    private static final int DEATH_MS = 1700;
    private long deathAt;
    /** Monsters defeated this adventure, by kind, for the ending's list (the original keeps them at player+0xa4). */
    private final int[] kills = new int[64];
    /** The day's market (0x4310b0): one category of goods is dear and one cheap, and one kind in each more so. */
    private int dearCategory, cheapCategory, dearKind, cheapKind;
    /** On the ranking screen: whether the latest run's row is marked. */
    private boolean showLast;

    private final Platform p;
    private final Sheet bars, floorItems, statusLabels;
    /** The hero's sheet for what they have on now; the others load when the outfit changes. */
    private Sheet hero;
    private final java.util.Map<String, Sheet> heroSheets = new java.util.HashMap<>();
    private Sheet tiles;
    private final java.util.Map<String, Sheet> tileSets = new java.util.HashMap<>();
    /** How many frames this tile set's animated fixture has (seven or eight). */
    private int fixtureFrames = FIXTURE_FRAMES;
    /** The kinds of monster living on this floor. */
    private List<Monster.Kind> floorKinds = new ArrayList<>();
    /** The companion who follows the hero, or null when there is none. */
    private Monster squire;
    /** The companion's own numbers; kept while it lies fallen so a holy circle can bring it back as it was. */
    private Companion mate = new Companion();
    /** Bonus points not yet put into the companion's growth rows: the deepest floor of the last adventure. */
    private int matePool;
    private final java.util.Map<String, Sheet> mateSheets = new java.util.HashMap<>();
    private final Item.Table items;
    /** Items lying on this floor: parallel lists of thing and position. */
    private final List<Item.Thing> lying = new ArrayList<>();
    private final List<int[]> lyingAt = new ArrayList<>();
    private final List<Item.Thing> pack = new ArrayList<>();
    private Item.Thing weapon, armour, shield;
    private int turns, gold, invPage;
    /** Which appearance each potion kind has this game, and which kinds have been identified. */
    private final int[] potionLook = new int[18];
    private final boolean[] potionKnown = new boolean[18];
    /** For rings, staffs and scrolls: the look each kind has this game, and which kinds are identified. */
    private final int[] lookOf = new int[200];
    private final boolean[] kindKnown = new boolean[200];
    private Item.Thing ring1, ring2;
    /** LUCK starts at 9 in the original and a scroll can raise it to 20. */
    private int luck = LUCK;
    // scroll effects that last until the next level-up
    private boolean sureHit, dodgeAll, doubleExp, noWear;
    /** The highest the attack modifier has been, for the restore potion. The hero's class (0 trainee). */
    private int atkMax, heroClass;
    // The hero's condition, as the original keeps it: fullness 0..1000,
    // CH 0..100, a permanent attack change from potions, and one timed state.
    private int hng = 1000, ch = 100, atkMod, status, statusTimer, hpRegenIn, chRegenIn;
    /**
     * Haste (flag 0x80) and the leg trap (0x400) are not among the states that replace one another: every state
     * that is put on the hero keeps them (the masks all leave bits 0x780 alone, as 0xfdfc7f88 does), and they end
     * with whatever else is running when the one timer runs out (0x431f62, 0x432066).
     */
    private boolean fast, legTrap;
    /** Whether the monsters and the companion sit this turn out: the hero hasted and the timer odd (0x408476). */
    private boolean hasteSkip;
    public boolean heroFast() { return fast; }
    public boolean heroInLegTrap() { return legTrap; }
    private long idleTurnAt;
    // timed states; the numbers are also the frames of the condition labels
    private static final int ST_NORMAL = 0, ST_CONFUSED = 1, ST_ASLEEP = 2, ST_PARALYSED = 3, ST_FROZEN = 4, ST_BLIND = 5,
            ST_FAST = 6, ST_NO_FATIGUE = 8, ST_SICK = 9, ST_INVISIBLE = 10, ST_LEVITATE = 11, ST_LEGTRAP = 12;
    /** Traps: the kind on each tile (-1 none) and whether it is still hidden. */
    private final int[][] trap = new int[Dungeon.SIZE][Dungeon.SIZE];
    private final boolean[][] trapHidden = new boolean[Dungeon.SIZE][Dungeon.SIZE];
    /** The Venus Flytrap holding the hero, or null. */
    private Monster heldBy;
    /** The flytrap holding the companion (monster +0x45 == 1), or null. */
    private Monster mateHeldBy;
    /** How many times this floor has checked for a newcomer, and whether the hero sees the unseen. */
    private int arrivals;
    private boolean seeInvisible;
    /** Lasting changes to the hero's own DEF, DEX, INT and AGL (the Blood Sucker lowers them). */
    private int defMod, dexMod, intMod, aglMod;
    private final Monster.Table monsterTable;
    private final Random rnd;
    /**
     * What each floor is built from. The original starts its random numbers from the time of day (0x4428c0) and gives
     * every floor it builds a fresh seed (0x4437aa, 0x4437b5), so no two adventures share a floor and one gone back
     * to is another floor. It has a generator of its own here, so that a test's dice do not depend on the floor.
     */
    private final Random floorDice;
    /** The seed this floor was built from and whether the Elder Blaze was carried when it was; a save keeps both. */
    private long builtFrom;
    private boolean builtBlaze;
    /** The mini-map: which tiles have been seen on this floor, and what potions and scrolls have revealed. */
    private final boolean[][] seen = new boolean[Dungeon.SIZE][Dungeon.SIZE];
    private boolean detectMonsters, detectItems, detectFood, showMap = true;
    /** The item list: the selected row, and whether an identify scroll is waiting for a choice. */
    private int invSelected = -1;
    private boolean pickingIdentify;
    /** A staff waiting for its target to be tapped, or null. */
    private Item.Thing aiming;
    private int state = TITLE;
    /** TESTING AID, not in the original: the floor NEW GAME begins on, chosen on the title screen. */
    /** The language the game opens in until one is chosen in the options: Chinese. */
    public static int openingLanguage = Lang.ZH;
    private int lang = openingLanguage;
    /** The language chosen in the options and kept; -1 while none was, when the game opens in Chinese. The one to go back to on Cancel. */
    private int langKept = -1, langBefore;
    private long clock;

    private Dungeon map;
    private final List<Monster> monsters = new ArrayList<>();
    private int floor = 1;
    private int px, py, facing = 4, heroHp = 14, heroMaxHp = 14;
    private int level = 1, exp;
    private final List<Integer> route = new ArrayList<>();
    private float stepProgress;
    private boolean walking;
    private long heroAttackedAt = -10_000, heroHurtAt = -10_000;
    /** When the monsters take their turn after the hero's attack, or -1. */
    private long monsterTurnAt = -1;
    /** Which sound file plays for each event, and every sound for the sound test. */
    private final java.util.Map<String, String> soundFor = new java.util.HashMap<>();
    private String message = "";
    private long messageUntil;

    /**
     * Width of the visible game area. The height is always H; on a screen
     * wider than the original 640x432 the dungeon shows more of the map and
     * the title art sits in the middle.
     */
    private int vw = W;

    public Game(Platform platform) { this(platform, System.nanoTime()); }

    /** A fixed seed makes monster placement and dice repeatable, for tests. */
    public Game(Platform platform, long seed) {
        p = platform;
        rnd = new Random(seed);
        floorDice = new Random(~seed);
        useTileSet("BGA0");
        hero = heroSheet();
        bars = new Sheet(p, "BAR_FRM");
        floorItems = new Sheet(p, "BGITEM");
        statusLabels = new Sheet(p, "ST_CON");
        art = new Art(p);
        font = new Sheet(p, "FONT");
        mapButton = new Sheet(p, "MINI_MAP");
        squireBar = new Sheet(p, "WND_SQU");
        loadStick();
        smallIcons = new Sheet(p, "SICON");
        labels = new Sheet(p, "IT_IC");
        items = new Item.Table(p);
        monsterTable = new Monster.Table(p);
        for (String line : p.readLines("data/sounds.txt")) {
            String[] f = line.split("\\|");
            if (f[0].equals("use")) soundFor.put(f[1], f[2]);
        }
        loadConfig();
        loadMeta();
        sharedRanking();
        // the original asks at start-up whether the music is to come from the CD (0x40bc8d); asked here only
        // when this build carries the CD's tracks
        if (cdTrack(1) != null) {
            askKind = ASK_CD;
            state = ASK_STAIRS;
        } else {
            music("audio/eb01.mid");
        }
    }

    public void setViewWidth(int width) { vw = Math.max(W, width); }
    public int viewWidth() { return vw; }
    public boolean inDungeon() { return state == DUNGEON; }
    public int playerX() { return px; }
    public int playerY() { return py; }
    public int language() { return lang; }
    public int heroHp() { return heroHp; }
    public int floor() { return floor; }
    public List<Monster> monsters() { return Collections.unmodifiableList(monsters); }
    public long clock() { return clock; }
    public int monsterCount() { return monsters.size(); }

    public List<Item.Thing> pack() { return Collections.unmodifiableList(pack); }
    public int gold() { return gold; }
    public int ch() { return ch; }
    public Item.Thing armour() { return armour; }
    public Item.Thing shield() { return shield; }
    public Item.Thing ring1() { return ring1; }
    public Item.Thing ring2() { return ring2; }
    public String nameOf(Item.Thing t) { return describe(t); }
    /** Test hooks: this game's looks, the magic lines of the information box, and the keeper's welcome for a title. */
    public int potionLookOf(int k) { return potionLook[k]; }
    public void setLanguage(int l) { lang = l; }
    public int lookOfKind(int id) { return lookOf[id]; }
    public String magicText(Item.Thing t) {
        return t.prefix < 0 ? "" : String.format(Lang.get(lang, Lang.MAGIC_OF), Lang.MAGIC_NAMES[lang][t.prefix]) + " " + magicCorrection(t);
    }
    public String welcomeFor(int titleValue) {
        int was = title;
        title = titleValue;
        String w = greeting("K");
        title = was;
        return w;
    }
    public List<int[]> itemPositions() { return Collections.unmodifiableList(lyingAt); }
    public Item.Thing weapon() { return weapon; }
    public Monster squire() { return squire; }
    public Companion mate() { return mate; }
    /** Test hook: how many commands the open item offers. */
    public int menuSize() { return menu.size(); }
    public int matePoints() { return matePool; }
    public String tileSet() { return tiles.name; }
    public List<Monster.Kind> floorKinds() { return Collections.unmodifiableList(floorKinds); }
    public int heroAtkTotal() { return heroAtk(); }
    public int heroDefTotal() { return heroDef(); }

    /** Which tile set a floor uses (0x415170); the pattern repeats after floor 30. */
    public static String tileSetFor(int floor) {
        if (floor == 61) return "BGF2";
        if (floor == SHOP) return "BGSP";
        if (floor == TEMPLE) return "BGSD";
        int n = (floor - 1) % 30, within = n % 5 + 1;
        return TILE_SETS[n / 5][within < 3 ? 0 : within < 5 ? 1 : 2];
    }

    /**
     * Where the top of a standing thing's picture goes, from the middle of its cell. The original hangs these pictures
     * by their middle in a box 80 high (0x443e40, called from 0x4151fd..0x415268), so the frames of a fire, which differ
     * in height, stay on one spot: fires 42 up, other things 32, or 42 in the shop and 64 in the temple.
     */
    private int decorTop(int frame) {
        boolean fire = frame >= Dungeon.FIXTURE_FIRST && frame < Dungeon.FIXTURE_FIRST + FIXTURE_FRAMES;
        int up = fire || floor == SHOP ? 42 : floor == TEMPLE ? 64 : 32;
        return -TILE_H - up + (80 - tiles.height(frame)) / 2;
    }

    /** Test hook: how far below the middle of its cell the picture of a standing thing hangs by its own middle, doubled. */
    public int decorMiddle(int frame) { return 2 * decorTop(frame) + tiles.height(frame); }

    private void useTileSet(String name) {
        Sheet set = tileSets.get(name);
        if (set == null) tileSets.put(name, set = new Sheet(p, name));
        if (tiles != null && tiles != set) p.unloadImage(tiles.name);
        tiles = set;
        fixtureFrames = 0;
        while (fixtureFrames < FIXTURE_FRAMES && set.height(Dungeon.FIXTURE_FIRST + fixtureFrames) > 0) fixtureFrames++;
        if (fixtureFrames == 0) fixtureFrames = 1;
    }

    /** Test hook: jump straight to a floor. */
    public void goToFloor(int n) {
        floor = n;
        if (n < SHOP && !hasBlaze()) runDepth = Math.max(runDepth, n);
        enterFloor();
    }
    public int level() { return level; }
    public int exp() { return exp; }
    public int hunger() { return hng / 10; }
    public int heroMaxHp() { return heroMaxHp; }

    /** Put an item of a given kind straight into the pack. Used by the tests. */
    public Item.Thing giveItem(int id) {
        Item.Thing t = new Item.Thing(items.get(id));
        pack.add(t);
        return t;
    }

    /** Lay an item of a given kind on a free tile next to the hero. Used by the tests. */
    public void dropNearHero(int id) {
        for (int d = 0; d < 8; d++) {
            int x = px + Dungeon.DX[d], y = py + Dungeon.DY[d];
            boolean taken = false;
            for (int[] at : lyingAt) taken |= at[0] == x && at[1] == y;
            if (taken || !map.walkable(x, y)) continue;
            lying.add(new Item.Thing(items.get(id)));
            lyingAt.add(new int[]{x, y});
            return;
        }
    }

    /** Empty the current floor of monsters. Used by the movement tests. */
    public void clearMonsters() { monsters.clear(); }

    public Dungeon dungeon() { return map; }
    public boolean heldFast() { return heldBy != null; }
    /** The hero's timed state in words, for tests. */
    public String statusName() {
        switch (status) {
            case ST_CONFUSED: return "confused";
            case ST_ASLEEP: return "asleep";
            case ST_PARALYSED: return "paralysed";
            case ST_FROZEN: return "frozen";
            case ST_BLIND: return "blind";
            case ST_NO_FATIGUE: return "no fatigue";
            case ST_SICK: return "sick";
            case ST_INVISIBLE: return "invisible";
            case ST_LEVITATE: return "levitating";
            default: return fast ? "fast" : legTrap ? "leg trap" : "normal";
        }
    }

    /** Test hook: an awake monster of a kind on a tile. */
    public Monster putMonster(int kind, int x, int y) {
        Monster m = new Monster(monsterTable.kinds.get(kind), x, y, floor / 30 + 1);
        monsters.add(m);
        return m;
    }

    /** Test hooks. */
    public void setFullness(int n) { hng = n; }
    public int hungerWarned() { return hungerStage; }
    public void setSenseMonsters(boolean on) { detectMonsters = on; }
    public void addGold(int n) { gold += n; }
    public void setHp(int n) { heroHp = n; }
    public void setCh(int n) { ch = n; }
    public int mateSleepTurns() { return mate.cannotAct() ? Math.max(1, mate.timer) : 0; }
    /** Test hooks: the companion's timed states, their timer and its ATK. */
    public int mateFlags() { return mate.flags; }
    public int mateTimer() { return mate.timer; }
    public int mateAtk() { return mate.atk(); }
    public void setMateState(int flag, int turns) { mate.put(flag, turns); }
    public boolean mateHeld() { return mateHeldBy != null; }
    public long heroHurtTime() { return heroHurtAt; }
    public void goInvisible(int turns) { timed(ST_INVISIBLE, turns); }
    public List<Item.Thing> lyingItems() { return Collections.unmodifiableList(lying); }
    public int houseRoom() { return houseRoom; }

    /** Test hook: hand the hero experience as a defeated monster would. */
    public void addExp(int points) { gainOwnExp(points); }

    // ----- time -----

    public void tick(int ms) {
        tickOn(ms);
        // once everyone has acted and the hero may act again, note whether a marked monster is left
        if (state == DUNGEON && !busy()) marksLeft = anyMarked();
        keepGame();
    }

    private void tickOn(int ms) {
        if (state == PROLOGUE) {
            clock += ms;
            tickPrologue(ms);
            return;
        }
        if (state == ENDING) {
            clock += ms;
            tickEnding(ms);
            return;
        }
        if (speed != 6 && (state == DUNGEON || state == DYING)) {
            // SPEED (0x41a6e0) sets how long the original's frames last; here it runs the game's clock faster or slower
            speedCarry += ms * speedFactor();
            ms = (int) speedCarry;
            speedCarry -= ms;
        }
        clock += ms;
        if (codeHoldAt >= 0 && state == PREP && clock - codeHoldAt >= 2000) {
            codeHoldAt = -1;
            askCode();
        }
        for (int i = soundsDue.size() - 1; i >= 0; i--) {
            if (clock >= (Long) soundsDue.get(i)[1]) sound((String) soundsDue.remove(i)[0]);
        }
        while (!saysDue.isEmpty() && clock >= (Long) saysDue.get(0)[1]) {
            Object due = saysDue.remove(0)[0];
            if (due instanceof String[]) tell(((String[]) due)[0]);
            else say((String) due);
        }
        if (state == DYING && clock - deathAt >= DEATH_MS) {
            // the death sentence stands in the log for up to 11 s, or until a touch (0x44e6ec, 0x40f3c0)
            if (deathSaidAt < 0) deathSentence();
            else if (clock - deathSaidAt >= 11000) finishRun(RUN_DEAD);
        }
        if (state != DUNGEON) return;
        if (codeDue != null && !busy() && dieAt < 0 && fallAt < 0) {
            String code = codeDue;
            codeDue = null;
            enterCode(code);
        }
        if (dieAt >= 0 && clock >= dieAt) {
            dieAt = -1;
            die();
            return;
        }
        if (fallAt >= 0 && clock >= fallAt && heroHp > 0) {
            fallBelow();
            return;
        }
        for (int i = monsters.size() - 1; i >= 0; i--) {
            Monster m = monsters.get(i);
            if (m.dyingAt >= 0 && !m.cried && clock - m.dyingAt >= REACT_MS) {
                m.cried = true;
                if (m.kind.number >= 0 && m.kind.number < DEATH_CRY.length) sound("die_" + DEATH_CRY[m.kind.number]);
            }
            if (m.dyingAt >= 0 && clock - m.dyingAt >= DIE_MS) monsters.remove(i);
        }
        if (npc != null && npc.dyingAt >= 0 && clock - npc.dyingAt >= DIE_MS) {
            npc = null;
            npcType = -1;
        }
        if (squire != null && squire.dyingAt >= 0 && clock - squire.dyingAt >= DIE_MS) {
            // what it had swallowed is scattered where it fell (0x421540)
            for (Item.Thing t : mate.bag) {
                for (int tries = 0; tries < 60; tries++) {
                    int x = squire.x + rnd.nextInt(5) - 2, y = squire.y + rnd.nextInt(5) - 2;
                    if (!map.walkable(x, y) || itemAt(x, y) || (x == map.exitX && y == map.exitY)) continue;
                    lying.add(t);
                    lyingAt.add(new int[]{x, y});
                    break;
                }
            }
            mate.bag.clear();
            squire = null;
        }
        if (gemAsked >= 0 && state == DUNGEON) {
            askKind = ASK_GEM;
            askIndex = gemAsked;
            gemAsked = -1;
            state = ASK_STAIRS;
            return;
        }
        if (holyFadesAt >= 0 && clock >= holyFadesAt) {
            holyFadesAt = -1;
            map.clearHoly();
        }
        if (!arriveIfIdle()) return;
        // Paralysed, frozen, asleep, confused or caught in leg irons, the hero's turn is taken before anything is
        // asked of the player (0x406f88, flags 0x447): one line on it, eight frames, and the turn is gone. Only
        // the confused do anything in it.
        if (takenOver() && !walking && !attacking() && !blowsPending() && monsterTurnAt < 0 && clock >= idleTurnAt) {
            idleTurnAt = clock + 400;
            stopWalking();
            stuckLine();
            if (status == ST_CONFUSED) {
                stagger();
                return;
            }
            endTurn();
            if (state != DUNGEON) return;
            monstersAct();
            if (state != DUNGEON) return;
            idleTurnAt = Math.max(idleTurnAt, blowsUntil);
        }
        if (monsterTurnAt >= 0 && clock >= monsterTurnAt) {
            monsterTurnAt = -1;
            monstersAct();
            if (state != DUNGEON) return;
        }
        if (late != null && (clock > lateUntil || (!walking && !busy()))) {
            int[] at = late;
            late = null;
            if (clock <= lateUntil) tap(at[0], at[1]);
            if (state != DUNGEON) return;
        }
        act();
        if (state != DUNGEON) return;
        if (!walking) {
            if (pad >= 0 && !busy()) startNextStep();
            return;
        }
        stepProgress += ms / STEP_MS;
        while (walking && stepProgress >= 1f) {
            stepProgress -= 1f;
            px += Dungeon.DX[facing];
            py += Dungeon.DY[facing];
            route.remove(0);
            reveal();
            // everyone else acts first, and only then does the tile have its say (0x4081c0, 0x432880, then 0x407ac3)
            arrivalPending = arrivalMoved = true;
            endTurn();
            if (state != DUNGEON) return;
            monstersAct();
            if (state != DUNGEON) return;
            if (blowsPending()) {
                // a blow stops the walk; a held pad carries on once it has played out
                stopWalking();
                return;
            }
            if (!settleArrival()) return;
            if (hitWanted || hitHeld) {
                // ATTACK has its say between two steps
                stopWalking();
                return;
            }
            startNextStep();
        }
    }

    /** The hero's tile has yet to be seen to after a step or a search, and whether it was a step. */
    private boolean arrivalPending, arrivalMoved;
    /** The Elder Blaze has been asked about on this tile. */
    private boolean blazeAnswered;

    /**
     * What the hero's tile does once a step or a search is over and everyone has acted (0x407ac3..0x407f95), in
     * this order: the thing lying there, the trap (a step only), the shop's counter, a gem, the holy circle, the
     * circle home, the stairs. So a search on the stairs asks again, and one over a thing picks it up. False when
     * something else has the player's attention, or the floor has changed.
     */
    private boolean settleArrival() {
        boolean moved = arrivalMoved;
        arrivalPending = false;
        if (heroHp <= 0) return false;
        int x = px, y = py;
        if (floor == SHOP && offerSale()) return false;
        if (!blazeAnswered) {
            for (int i = 0; i < lying.size(); i++) {
                if (lyingAt.get(i)[0] != x || lyingAt.get(i)[1] != y || lying.get(i).kind.category != Item.ELDER_BLAZE || !askAtStairs) continue;
                // the Elder Blaze is asked about before it is taken (0x41dde7); the rest waits for the answer
                stopWalking();
                arrivalPending = true;
                askKind = ASK_BLAZE;
                state = ASK_STAIRS;
                return false;
            }
            pickUp();
        }
        blazeAnswered = false;
        if (moved && springTrap()) return false;
        // a trap may have taken the hero elsewhere; the tile left behind has nothing more to say
        if (state != DUNGEON || heroHp <= 0) return false;
        if (px != x || py != y) return true;
        if (floor == SHOP && map.atCounter(px, py) && inShop() && !heroWanted) {
            counterService();
            if (state != DUNGEON) return false;
        }
        int gem = floor == TEMPLE ? map.gemBeside(px, py) : -1;
        if (gem >= 0 && !classOpen(Dungeon.GEM_CLASS[gem])) {
            // whose gem it is, in a box of its own, and then the question (0x434fb0, 0x434fd6)
            stopWalking();
            sound("stairs");
            gemAsked = Dungeon.GEM_CLASS[gem];
            tell(String.format(Lang.get(lang, Lang.GEM_SET), Lang.CLASSES[lang][gemAsked]));
            return false;
        }
        if (px == map.holyX && py == map.holyY && !holyUsed) holyCircle();
        if (px == map.circleX && py == map.circleY) {
            returnCircle();
            return false;
        }
        if (px == map.exitX && py == map.exitY) {
            stopWalking();
            sound("stairs");
            askKind = ASK_DOWN;
            if (askAtStairs) state = ASK_STAIRS;
            else descend();
            return false;
        }
        return state == DUNGEON;
    }

    /** See to the hero's tile as soon as nothing is playing out and no box is open; false when that took the player's attention. */
    private boolean arriveIfIdle() {
        if (state != DUNGEON || !arrivalPending || walking || attacking() || blowsPending() || monsterTurnAt >= 0) return true;
        return settleArrival();
    }

    /** The class whose gem is to be asked about once the box naming it is closed; -1 for none. */
    private int gemAsked = -1;

    private boolean attacking() { return clock - heroAttackedAt < ATTACK_MS; }
    /** After a blow beside it the hero stays on the swing's last frame while the struck one's hurt frames finish (0x44f740). */
    private long heroHoldUntil = -10_000;

    /** True while an attack is playing out and input has to wait. */
    private boolean busy() { return attacking() || monsterTurnAt >= 0 || (takenOver() && !staggering) || blowsPending() || arrivalPending; }

    /** The states that take the hero's turns away (flags 0x447, 0x406f88). */
    private boolean takenOver() { return helpless() || legTrap || status == ST_CONFUSED; }
    /** While a confused hero is being made to act. */
    private boolean staggering;
    /** The way the hero faced when the last turn began (0x483dfd): sliding along a wall keeps to it. */
    private int lastDir;

    /** The line for a turn lost (0x4322c0): the irons alone, or one for each other state; a sleeper's has none. */
    private void stuckLine() {
        if (legTrap) {
            say(Lang.get(lang, Lang.LEG_HELD));
            return;
        }
        if (status == ST_FROZEN) say(Lang.get(lang, Lang.STUCK_FROZEN));
        if (status == ST_PARALYSED) say(Lang.get(lang, Lang.STUCK_PARALYSED));
        if (status == ST_CONFUSED) say(Lang.get(lang, Lang.STUCK_CONFUSED));
    }

    /**
     * A confused hero's turn (0x407026): a number from 0 to 31 is the way they turn. Whoever stands there is
     * struck, or changed places with if a friend; else a number under eight takes a step and the others only
     * turn about. Rock ahead is drawn again, but for a step, which slides along it. The irons do not hold the
     * confused: nothing on this path asks after them.
     */
    private void stagger() {
        staggering = true;
        for (int tries = 0; tries < 200; tries++) {
            int r = rr(0, 31), d = r & 7;
            int tx = px + Dungeon.DX[d], ty = py + Dungeon.DY[d];
            int there = occupant(tx, ty);
            if (there == 1) {
                if (r >= 8) continue;
                d = slideFrom(d);
                if (d < 0) continue;
            } else if (there == 0 && r >= 8) {
                facing = d;
                endTurn();
                if (state == DUNGEON) monstersAct();
                break;
            }
            if (there == 2 && npcAt(tx, ty) && npcType == KEEPER && !npcHostile) continue;
            route.clear();
            route.add(d);
            startNextStep();
            break;
        }
        staggering = false;
        idleTurnAt = Math.max(idleTurnAt, blowsUntil);
    }

    /**
     * The way round for a hero who walks at rock (0x4074c7): the detour everyone uses (0x418580), taken only when
     * the tile it gives is free or the companion's; -1 when there is none.
     */
    private int slideFrom(int dir) {
        int d = detour(px, py, dir, lastDir);
        if (d < 0 || d > 7) return -1;
        int x = px + Dungeon.DX[d], y = py + Dungeon.DY[d];
        return occupant(x, y) == 0 || squireAt(x, y) ? d : -1;
    }

    private void sound(String event) {
        if (landing > clock) {
            soundAt(event, landing);
            return;
        }
        String file = soundFor.get(event);
        if (file != null) p.playSound(file);
    }

    private void stopWalking() {
        route.clear();
        walking = false;
        stepProgress = 0f;
    }

    private void startNextStep() {
        if (takenOver() && !staggering) {
            stopWalking();
            return;
        }
        // a held direction keeps the hero walking one tile at a time
        boolean held = route.isEmpty() && pad >= 0;
        if (held) {
            route.add(pad);
            moveUntil = -1;
        }
        if (route.isEmpty()) {
            stopWalking();
            return;
        }
        int dir = route.get(0);
        if (held && !map.canStep(px, py, dir)) {
            // walking at rock with a direction held slides along it
            int round = slideFrom(dir);
            if (round >= 0) {
                dir = round;
                route.set(0, dir);
            }
        }
        int stepX = px + Dungeon.DX[dir], stepY = py + Dungeon.DY[dir];
        // one already held changes places with nobody (0x40740f, 0x4083f5); one who becomes the stand-in in this
        // very step has first moved onto the companion's tile (0x418108, then 0x4181ad)
        boolean stuck = heldBy != null;
        if (npcAt(stepX, stepY) && map.canStep(px, py, dir) && !(stuck && !npcHostile && npcType != KEEPER)) {
            if (npcType == KEEPER && !npcHostile) {
                stopWalking();
                facing = dir;
                return;
            }
            if (npcHostile) {
                stopWalking();
                facing = dir;
                if (held && walkOnly) return;
                if (!busy()) attackAdventurer();
                return;
            }
            // walking into a friendly adventurer changes places with it (0x407407)
            npc.fromX = npc.x;
            npc.fromY = npc.y;
            npc.x = px;
            npc.y = py;
            npc.facing = (dir + 4) % 8;
            npc.movedAt = clock;
        }
        if (squireAt(stepX, stepY) && map.canStep(px, py, dir) && !stuck) {
            // walking into the companion swaps places with them
            squire.fromX = squire.x;
            squire.fromY = squire.y;
            squire.x = px;
            squire.y = py;
            squire.facing = (dir + 4) % 8;
            squire.movedAt = clock;
            if (mateHeldBy != null && heldBy == null) {
                // the hero becomes the stand-in (0x4181ad)
                heldBy = mateHeldBy;
                mateHeldBy = null;
                say(String.format(Lang.get(lang, Lang.STAND_IN), heroDisplayName()));
                mate.loyalty = Math.min(1000, mate.loyalty + 300);
            }
        }
        Monster target = monsterAt(stepX, stepY);
        if (target != null && map.canStep(px, py, dir)) {
            // walking into a monster attacks it, as in the original
            stopWalking();
            facing = dir;
            // MOVE strikes nobody the player can see; one unseen is walked into, as ever
            if (held && walkOnly && inSight(target)) return;
            if (!busy()) attack(target);
            return;
        }
        if (!map.canStep(px, py, dir)) {
            stopWalking();
            facing = dir;
            return;
        }
        facing = dir;
        if (stuck) {
            // stuck: the try still costs a turn
            stopWalking();
            if (clock < idleTurnAt) return;
            idleTurnAt = clock + 300;
            say(String.format(Lang.get(lang, Lang.HELD_FAST), heldBy.kind.name[lang]));
            endTurn();
            if (state == DUNGEON) monstersAct();
            return;
        }
        chestAhead(px + Dungeon.DX[dir], py + Dungeon.DY[dir]);
        leaveForceField();
        walking = true;
    }

    /** The scroll stuck to the floor is used up when the hero steps off it (0x40842c, 0x4217b0). */
    private void leaveForceField() {
        for (int i = 0; i < lying.size(); i++) {
            int[] at = lyingAt.get(i);
            if (at[0] != px || at[1] != py || !lying.get(i).stuck) continue;
            say(String.format(Lang.get(lang, Lang.SCROLL_GONE), lying.get(i).kind.name[lang]));
            lying.remove(i);
            lyingAt.remove(i);
            return;
        }
    }

    private void enterFloor() {
        waiting.clear();
        arrivalPending = blazeAnswered = false;
        gemAsked = -1;
        clearBlows();
        // A holy circle on some floors (halved for a trainee, more likely while the companion
        // is down); a return circle on every floor once the Elder Blaze is carried (0x443790).
        boolean blaze = hasBlaze();
        boolean holy = floor < 100 && (heroClass != NOVICE || rnd(2) == 0) && rr(1, squireAlive() ? 60 : 20) <= 10;
        // a floor taken up again by CONTINUE is built from the seed it was first built from, then its state as left
        // is laid back over it
        String restore = pendingFloor;
        pendingFloor = null;
        String[] was = restore == null ? new String[0] : restore.substring(0, restore.indexOf('~')).split(",");
        if (restore != null) holy = was[0].equals("1");
        if (was.length > 15) blaze = was[15].equals("1");
        int layout = floor == 61 ? Dungeon.TWO_ROOMS : floor == SHOP ? Dungeon.SHOP_LAYOUT : floor == TEMPLE ? Dungeon.TEMPLE_LAYOUT : Dungeon.NORMAL;
        map = null;
        // no stairs on the bottom floor, nor on any floor built while the Elder Blaze is carried (0x43b4f0)
        boolean stairs = floor != 61 && !blaze;
        // a floor with no room for its circle is given up and another built, up to a thousand times (0x443790)
        for (int k = 0; k < 1000 && map == null; k++) {
            if (was.length > 14) builtFrom = Long.parseLong(was[14]);
            // saved by an older build, whose floors came from their number alone
            else if (restore != null) builtFrom = 1000L + floor + 7919L * k + (blaze ? 500000 : 0) + (floor >= SHOP ? 31L * savedFloor : 0);
            else builtFrom = floorDice.nextInt() & 0x7fffffffL;
            Dungeon d = new Dungeon(builtFrom, layout, stairs);
            if (holy && !d.stamp(Dungeon.HOLY_FIRST)) continue;
            if (blaze && !d.stamp(Dungeon.CIRCLE_FIRST)) continue;
            map = d;
        }
        if (map == null) {
            map = new Dungeon(builtFrom, layout, stairs);
            holy = false;
        }
        holyHere = holy;
        builtBlaze = blaze;
        if (floor == TEMPLE) map.setGems(0x1e & ~unlocked);
        holyUsed = false;
        holyFadesAt = -1;
        selling = false;
        useTileSet(tileSetFor(floor));
        px = map.startX;
        py = map.startY;
        stopWalking();
        facing = 4;
        // the companion comes along if alive; a fallen one stays behind until a holy circle
        if (squireAlive()) {
            boolean placed = false;
            for (int d = 0; d < 8 && !placed; d++) {
                int sx = px + Dungeon.DX[d], sy = py + Dungeon.DY[d];
                if (!map.walkable(sx, sy)) continue;
                squire.x = squire.fromX = sx;
                squire.y = squire.fromY = sy;
                placed = true;
            }
            if (!placed) squire = null;
        } else {
            squire = null;
        }
        for (boolean[] col : seen) java.util.Arrays.fill(col, false);
        detectMonsters = detectItems = detectFood = seeInvisible = false;
        aiming = null;
        heldBy = null;
        mateHeldBy = null;
        mateCast = null;
        mateStrikeDir = -1;
        arrivals = 0;
        // a thief senses the floor's items, an archer its monsters (0x443965, 0x44397c)
        if (heroClass == THIEF) detectItems = true;
        if (heroClass == ARCHER) detectMonsters = true;
        reveal();
        lying.clear();
        lyingAt.clear();
        // a floor's items, counted and rolled as the original does (0x41fa30)
        int wanted = floor >= SHOP ? 0 : items.countForFloor(rnd, luckNow());
        if (floor == SHOP) stockShop();
        // each on a random tile of a random room, never in a passage (0x420998)
        for (int tries = 0; tries < 2000 && lying.size() < wanted && map.roomCount() > 0; tries++) {
            int[] room = map.room(rnd(map.roomCount()));
            int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
            if (!map.walkable(x, y) || (x == px && y == py) || (x == map.exitX && y == map.exitY)) continue;
            if (itemAt(x, y)) continue;
            lying.add(items.roll(rnd, floor, luckNow()));
            lyingAt.add(new int[]{x, y});
        }
        // the Elder Blaze lies on every floor from 26 down until it is carried (0x420a90)
        if (floor >= 26 && floor < 100 && !blaze && map.roomCount() > 0) {
            for (int tries = 0; tries < 2000; tries++) {
                int[] room = map.room(rnd(map.roomCount()));
                int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
                if (!map.walkable(x, y) || itemAt(x, y) || (x == px && y == py) || (x == map.exitX && y == map.exitY)) continue;
                lying.add(new Item.Thing(items.get(0)));
                lyingAt.add(new int[]{x, y});
                break;
            }
        }
        placeTraps();
        // The floor's monsters, as the original sets them out (0x453a81,
        // 0x4229d0, 0x422a20): pick which kinds live here, then put four to
        // eight of them at random spots inside random rooms.
        monsters.clear();
        floorKinds = floor >= SHOP ? new ArrayList<>() : monsterTable.pickForFloor(rnd, floor);
        if (floor == 61) {
            // the bottom: the King Dragon alone, and the whole floor laid open (0x453a7c, 0x443910)
            floorKinds = new ArrayList<>();
            floorKinds.add(monsterTable.kinds.get(0x2b));
            for (boolean[] col : seen) java.util.Arrays.fill(col, true);
            detectMonsters = detectItems = true;
        }
        for (Monster.Kind k : monsterTable.kinds.values()) {
            if (k.number != SQUIRE_KIND && !floorKinds.contains(k)) p.unloadImage(k.sheet.name);
        }
        int count = floorKinds.isEmpty() || map.roomCount() == 0 ? 0 : floor == 61 ? 1 : rr(4, 8);
        for (int tries = 0; tries < 2000 && monsters.size() < count; tries++) {
            int[] room = map.room(rnd.nextInt(32768) % map.roomCount());
            int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
            if (!map.walkable(x, y) || monsterAt(x, y) != null || itemAt(x, y)) continue;
            if ((x == px && y == py) || squireAt(x, y) || (x == map.exitX && y == map.exitY)) continue;
            monsters.add(newMonster(x, y));
        }
        maybeMonsterHouse();
        npcCalled = npcRescuing = npcDeclared = npcHelping = npcThanks = false;
        npcShouts = 0;
        npcHoldTurns = 0;
        // a floor taken up again keeps the adventurer it had; building one afresh would also sway the keeper twice
        if (restore == null) maybeAdventurer();
        if (restore != null) {
            try {
                restoreFloor(restore);
            } catch (RuntimeException e) {
                // a state that cannot be read leaves the fresh floor
            }
        }
    }

    /** Mark what the hero can see from here as seen, for the mini-map. */
    private void reveal() {
        // what the hero's light reaches below shade 10 is seen (0x44c040, 0x4533c0), unless they are blind
        lightPass(px, py, squireAlive() ? squire.x : -100, squireAlive() ? squire.y : -100);
        if (status == ST_BLIND) return;
        for (int x = Math.max(0, px - 12); x <= Math.min(Dungeon.SIZE - 1, px + 12); x++)
            for (int y = Math.max(0, py - 12); y <= Math.min(Dungeon.SIZE - 1, py + 12); y++) if (shade[x][y] < 10) seen[x][y] = true;
    }

    public boolean seenAt(int x, int y) { return seen[x][y]; }
    public boolean aiming() { return aiming != null; }
    public boolean choosingItem() { return pickingIdentify; }

    /**
     * What a dying monster leaves (0x40194c): the gold thief always drops
     * what it carries; anything else does so 1 time in 2*(25-LUCK), leaving
     * monster meat if it carried nothing. The item thief drops what it has
     * but never meat. The LUCK is that of whoever struck the blow (+0x58), and
     * only the hero's and the companion's kills are counted (0x4018dd).
     */
    private void dropFrom(Monster m, int killerLuck, boolean ours) {
        if (ours && m.kind.number < kills.length) {
            kills[m.kind.number]++;
            slayerTitle(m.kind.number);
        }
        Item.Thing left = null;
        if (m.kind.number == 11) {
            left = m.carried;
        } else if (rnd.nextInt(32768) % Math.max(1, 2 * (25 - killerLuck)) == 0 || m.kind.number == 13) {
            if (m.carried != null) left = m.carried;
            else if (m.kind.number != 13) left = new Item.Thing(items.get(Item.MONSTER_MEAT));
        }
        m.carried = null;
        if (left == null) return;
        // on its own tile, whatever lay there before being lost (0x401a28)
        for (int i = lying.size() - 1; i >= 0; i--) {
            if (lyingAt.get(i)[0] != m.x || lyingAt.get(i)[1] != m.y) continue;
            lying.remove(i);
            lyingAt.remove(i);
        }
        lying.add(left);
        lyingAt.add(new int[]{m.x, m.y});
    }

    private boolean itemAt(int x, int y) {
        for (int[] at : lyingAt) if (at[0] == x && at[1] == y) return true;
        return false;
    }

    /** One of this floor's kinds, made as the original makes it (0x423070). */
    private Monster newMonster(int x, int y) {
        Monster.Kind kind = floorKinds.get(rnd.nextInt(32768) % floorKinds.size());
        Monster m = new Monster(kind, x, y, floor / 30 + 1);
        m.facing = rnd.nextInt(8);
        m.asleep = kind.startsAsleep();
        // what it carries (0x4233ed): a rolled item, or for nine kinds a fixed prize put in the rolled one's place
        // (0x423436..): when the roll gave nothing there is no place, so they go without; then element and
        // magic name are rolled again on whatever it holds (0x42365d, 0x423678)
        Item.Thing held = (kind.flags2 & 0x6000) == 0 ? items.rollCarried(rnd, floor, luckNow()) : null;
        for (int[] prize : FIXED_CARRY) if (prize[0] == kind.number && held != null) held = inPlaceOf(held, items.get(prize[1]));
        if (held != null) items.rollMagic(rnd, held);
        m.carried = held;
        return m;
    }

    /**
     * A fixed prize written over a rolled item: only the kind and count change, so the prize keeps the roll's
     * enchantment, curse, bonuses and name. A weapon's plus is its ATK byte and armour's its DEF byte, so a
     * plus carried across to the other sort lands on the other number.
     */
    private Item.Thing inPlaceOf(Item.Thing rolled, Item kind) {
        Item.Thing t = new Item.Thing(kind);
        if (!rolled.kind.equipment()) return t;
        boolean wasWeapon = rolled.kind.category == Item.WEAPON, isWeapon = kind.category == Item.WEAPON;
        t.cursed = rolled.cursed;
        t.element = kind.element != 255 ? kind.element : rolled.element;
        t.atkBonus = rolled.atkBonus;
        t.defBonus = rolled.defBonus;
        t.dexBonus = rolled.dexBonus;
        t.intBonus = rolled.intBonus;
        t.aglBonus = rolled.aglBonus;
        t.prefix = rolled.prefix;
        if (wasWeapon == isWeapon) t.plus = rolled.plus;
        else if (wasWeapon) t.atkBonus += rolled.plus;
        else t.defBonus += rolled.plus;
        return t;
    }

    /** One of an item's plus bytes as the original keeps them (+5 ATK, +6 DEF, +7 DEX, +8 INT, +9 AGL). */
    private static int plusByte(Item.Thing t, int stat) {
        Item k = t.kind;
        switch (stat) {
            case 0: return t.atkBonus + (k.category == Item.WEAPON || k.id == 53 ? t.plus : 0);
            case 1: return t.defBonus + (k.category == Item.ARMOUR || k.category == Item.SHIELD || k.id == 60 ? t.plus : 0);
            case 2: return t.dexBonus;
            case 3: return t.intBonus + (k.id == 63 ? t.plus : 0);
            default: return t.aglBonus + (k.id == 55 ? t.plus : 0);
        }
    }

    private int rr(int lo, int hi) {
        if (lo > hi) {
            int t = lo;
            lo = hi;
            hi = t;
        }
        return lo + rnd.nextInt(32768) % (hi - lo + 1);
    }

    /** What an item is called right now: potions go by their look until identified. */
    private String describe(Item.Thing t) {
        Item k = t.kind;
        String name = k.name[lang];
        if (k.category == Item.POTION && !allKnown && !potionKnown[k.id - Item.FIRST_POTION]) {
            name = items.potionLooks.get(potionLook[k.id - Item.FIRST_POTION])[lang];
        }
        if ((k.category == Item.SCROLL || k.category == Item.STAFF || k.category == Item.RING) && !named(t)) {
            List<String[]> looks = k.category == Item.SCROLL ? items.scrollLooks
                    : k.category == Item.STAFF ? items.staffLooks : items.ringLooks;
            name = looks.get(lookOf[k.id] % looks.size())[lang];
        }
        if (t.alias != null && unidentified(t)) name = t.alias;
        if ((k.equipment() || k.category == Item.RING) && t.known && t.plus != 0) name += (t.plus > 0 ? " +" : " ") + t.plus;
        if (t.count > 1 && k.category != Item.GOLD) name += " x" + t.count;
        return name;
    }

    /** Things that gather into piles (kind flag 0x40000000): daggers, every scroll but the one that sticks, and food. */
    private static boolean piles(Item.Thing t) { return (t.kind.flags & 0x40000000) != 0; }

    /**
     * A thing picked up joins the first pile of its kind that stays under 100 with it (0x41df4e), in the hero's
     * pack or an adventurer's alike; true when it did, and then it needs no place of its own.
     */
    private boolean joinPile(List<Item.Thing> held, Item.Thing it) {
        if (!piles(it)) return false;
        for (Item.Thing q : held) {
            if (q == it || q.kind != it.kind || q.count + it.count >= 100) continue;
            q.count += it.count;
            return true;
        }
        return false;
    }

    /**
     * The tidy the original runs after nearly everything that changes a pack (0x41f6e0, forty callers): piles of
     * one kind are gathered, an earlier one taking in each later one while the two stay under 100, and the places
     * close up. What the hero held ready passes to the pile that took it in.
     */
    private void tidy(List<Item.Thing> held) {
        // What the hero held ready has gone from the pack without the hand being emptied for it: the first thing
        // of the same kind takes its place (0x41f6f2, 0x41f918). Throwing, dropping, drinking and reading empty
        // the hand themselves first (0x41faa0), so this is for the rarer ways a thing can leave.
        if (held == pack && hand != null && !pack.contains(hand)) {
            Item kind = hand.kind;
            hand = null;
            for (Item.Thing t : pack) if (hand == null && t.kind == kind) hand = t;
        }
        for (int i = 0; i < held.size(); i++) {
            Item.Thing a = held.get(i);
            if (!piles(a)) continue;
            for (int j = i + 1; j < held.size(); j++) {
                Item.Thing b = held.get(j);
                if (b.kind != a.kind || a.count + b.count >= 100) continue;
                a.count += b.count;
                if (held == pack && hand == b) hand = a;
                if (held == pack && weapon == b) weapon = a;
                held.remove(j--);
            }
        }
    }

    /** Pick up whatever lies on the hero's tile. Gold goes to the purse; like items stack. */
    private void pickUp() {
        for (int i = 0; i < lying.size(); i++) {
            int[] at = lyingAt.get(i);
            if (at[0] != px || at[1] != py) continue;
            Item.Thing it = lying.get(i);
            if (it.stuck || it.forSale) return;
            if (it.kind.category == Item.GOLD) {
                gold += it.count;
                say(String.format(Lang.get(lang, Lang.GOT_GOLD), it.count));
            } else if (it.kind.id == Item.SMALL_CHEST || it.kind.id == Item.BIG_CHEST) {
                openChest(i);
                return;
            } else {
                // a pile is looked for before a free place, so a full pack still takes what joins one (0x41e042)
                boolean willJoin = false;
                if (piles(it)) for (Item.Thing q : pack) willJoin |= q.kind == it.kind && q.count + it.count < 100;
                if (!willJoin && pack.size() >= PACK_SIZE) {
                    sound("pickup");
                    say(Lang.get(lang, Lang.PACK_FULL));
                    return;
                }
                say(String.format(Lang.get(lang, Lang.PICKED_UP), describe(it)));
                if (!joinPile(pack, it)) pack.add(it);
                if (it.kind.category == Item.ELDER_BLAZE) {
                    // a circle home appears on this floor (0x407b5b)
                    it.known = true;
                    sound("blaze");
                    say(Lang.get(lang, Lang.BLAZE_CHARM));
                    say(Lang.get(lang, Lang.BLAZE_UP));
                    if (!map.stamp(Dungeon.CIRCLE_FIRST)) {
                        for (int tries = 0; tries < 4000 && map.circleX < 0; tries++) {
                            int x = rnd.nextInt(Dungeon.SIZE), y = rnd.nextInt(Dungeon.SIZE);
                            if (map.walkable(x, y) && map.tile[x][y] <= Dungeon.FLOOR_LAST && !(x == px && y == py)) map.circleAt(x, y);
                        }
                    }
                    for (boolean[] col : seen) java.util.Arrays.fill(col, true);
                }
            }
            // the turn loop itself plays this, whatever was there and whether or not it could be taken (0x407b4a)
            sound("pickup");
            lying.remove(i);
            lyingAt.remove(i);
            return;
        }
    }

    /**
     * A chest opens as the hero walks into it, before anything else happens (0x4084a3, 0x421880): a small one is
     * gold, three times the usual amount; a large one up to three things, as many as there are free places. It is
     * gone either way: with no place free it was empty.
     */
    private void openChest(int i) {
        Item.Thing chest = lying.remove(i);
        lyingAt.remove(i);
        sound("chest");
        soundAt("pickup", clock + 4 * FRAME_MS);
        if (chest.kind.id == Item.SMALL_CHEST) {
            int found = 3 * rr(4 * floor, 32 * floor);
            gold += found;
            say(String.format(Lang.get(lang, Lang.GOT_GOLD), found));
            return;
        }
        int room = Math.min(3, PACK_SIZE - pack.size());
        if (room <= 0) say(Lang.get(lang, Lang.CHEST_EMPTY));
        for (int n = 0; n < room; n++) {
            Item.Thing inside = items.rollForChest(rnd, floor, luckNow());
            say(String.format(Lang.get(lang, Lang.PICKED_UP), describe(inside)));
            if (!joinPile(pack, inside)) pack.add(inside);
        }
    }

    /** The chest on a tile the hero is about to step onto, if there is one. */
    private void chestAhead(int x, int y) {
        for (int i = 0; i < lying.size(); i++) {
            int id = lying.get(i).kind.id;
            if (lyingAt.get(i)[0] != x || lyingAt.get(i)[1] != y || lying.get(i).forSale || (id != Item.SMALL_CHEST && id != Item.BIG_CHEST)) continue;
            openChest(i);
            return;
        }
    }

    /** How many of a ring kind (by item id) the hero is wearing. */
    private int wearing(int id) {
        return (ring1 != null && ring1.kind.id == id ? 1 : 0) + (ring2 != null && ring2.kind.id == id ? 1 : 0);
    }

    /** A ring adds its kind's ATK and DEF; the power and protect rings add their plus as well. */
    private int ringAtk(Item.Thing r) { return r == null ? 0 : r.kind.atk + (r.kind.id == 53 ? r.plus : 0); }
    private int ringDef(Item.Thing r) { return r == null ? 0 : r.kind.def + (r.kind.id == 60 ? r.plus : 0); }

    private int luckNow() {
        int v = luck + (ring1 != null && ring1.kind.id == 64 ? ring1.plus : 0) + (ring2 != null && ring2.kind.id == 64 ? ring2.plus : 0);
        return Math.max(0, Math.min(22, v));
    }

    /** What everything worn adds to one number: 0 ATK, 1 DEF, 2 DEX, 3 INT, 4 AGL (0x405c60). */
    private int gear(int stat) {
        int sum = 0;
        for (Item.Thing t : new Item.Thing[]{weapon, armour, shield, ring1, ring2}) {
            if (t == null) continue;
            Item k = t.kind;
            switch (stat) {
                case 0: sum += k.atk + t.atkBonus + (k.category == Item.WEAPON || k.id == 53 ? t.plus : 0); break;
                case 1: sum += k.def + t.defBonus + (k.category == Item.ARMOUR || k.category == Item.SHIELD || k.id == 60 ? t.plus : 0); break;
                case 2: sum += k.dex + t.dexBonus; break;
                case 3: sum += k.intl + t.intBonus + (k.id == 63 ? t.plus : 0); break;
                default: sum += k.agl + t.aglBonus + (k.id == 55 ? t.plus : 0); break;
            }
        }
        return sum;
    }

    private int heroDex() { return START_DEX[heroClass] + dexMod + bonus(3) + gear(2); }
    private int heroInt() { return START_INT[heroClass] + intMod + bonus(5) + gear(3); }
    private int heroAgl() { return START_AGL[heroClass] + aglMod + bonus(4) + gear(4); }
    private int heroAtk() { return START_ATK[heroClass] + bonus(1) + atkMod + gear(0); }
    private int heroDef() { return START_DEF[heroClass] + defMod + bonus(2) + gear(1); }

    private static int elementShift(int damage, int r) {
        return r == -1 ? damage - damage / 3 : r == 1 ? damage + damage / 3 : r == 2 ? damage + damage / 5 : r == 3 ? damage - damage / 5 : damage;
    }

    /** A worn piece loses durability and breaks at nothing (0x403647, 0x4048d0); not under the durability scroll. */
    private void wear(Item.Thing t, int amount) {
        if (t == null || noWear) return;
        t.durability -= amount;
        if (t.durability > 0) return;
        sound("broken");
        say(String.format(Lang.get(lang, Lang.BROKE), describe(t)));
        breakGear(t);
    }

    /** Somewhere else on the floor, at random. */
    /** To a tile of some other room with no monster, person or thing on it; a flytrap's hold ends (0x43ef90). */
    private void teleportHero() {
        for (int tries = 0; tries < 400 && map.roomCount() > 0; tries++) {
            int[] room = map.room(rnd(map.roomCount()));
            if (px >= room[0] && px < room[0] + room[2] && py >= room[1] && py < room[1] + room[3]) continue;
            int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
            if (!freeFor(null, x, y) || itemAt(x, y)) continue;
            px = x;
            py = y;
            heldBy = null;
            stopWalking();
            reveal();
            return;
        }
        for (int tries = 0; tries < 2000; tries++) {
            int x = rnd.nextInt(Dungeon.SIZE), y = rnd.nextInt(Dungeon.SIZE);
            if (!map.walkable(x, y) || monsterAt(x, y) != null || squireAt(x, y)) continue;
            px = x;
            py = y;
            stopWalking();
            reveal();
            return;
        }
    }

    /**
     * One turn passes. Hunger, the slow return of HP and CH, and the timed
     * state follow the original's per-turn routine (0x431c60, 0x4320e0).
     */
    private void endTurn() {
        turns++;
        lastDir = facing;
        tidy(pack);
        hasteSkip = fast && statusTimer % 2 == 1;
        // a throwing knife in the pack is known for what it is (0x431cf9: weapon kind 5 gets its identified bit every turn)
        for (Item.Thing t : pack) if (t.kind.id == 6) t.known = true;
        if (hng != 0) {
            if (hpRegenIn <= 0) {
                if (heroHp < heroMaxHp && status != ST_SICK) heroHp++;
                hpRegenIn = Math.max(1, 20 - level / 3 - level);
            }
            if (chRegenIn <= 0) {
                if (ch < 100) ch++;
                chRegenIn = 5;
            }
            hpRegenIn--;
            chRegenIn--;
            // rings: regeneration gives a hit point a turn, relax speeds the return of CH
            if (status != ST_SICK) heroHp = Math.min(heroMaxHp, heroHp + wearing(51));
            if (ring1 != null && ring1.kind.id == 65 && !ring1.cursed) chRegenIn = Math.max(0, chRegenIn - 1);
            if (ring2 != null && ring2.kind.id == 65 && !ring2.cursed) chRegenIn = Math.max(0, chRegenIn - 1);
        }
        if (wearing(50) > 0 && rr(0, 100) < 10 * wearing(50)) teleportHero();
        if (turns % 4 == 0) {
            // (0x431d61) 3, or 4 with a ring on the first finger, one more with a ring on the second; a fighter's
            // doubles every tenth turn; then the satiety ring halves it; then the Diabolic Blade doubles it
            int eaten = ring1 == null ? 3 : 4;
            if (ring2 != null) eaten++;
            if (heroClass == FIGHTER && turns % 10 == 0) eaten *= 2;
            if (wearing(52) > 0) eaten /= 2;
            if (weapon != null && (weapon.kind.flags & 0x2000000) != 0) eaten *= 2;
            hng = Math.max(0, hng - eaten);
        }
        if (neverTired) {
            hng = 1000;
            ch = 100;
            mate.ch = 100;
        }
        // the warnings (0x4319c4): each is said when the fullness stands in its band of six and it was not the
        // last one said; any fullness outside the bands forgets the last
        int stage = hng >= 300 && hng <= 305 ? 1 : hng >= 150 && hng <= 155 ? 2 : hng >= 20 && hng <= 25 ? 3 : hng == 0 ? 4 : 0;
        if (stage == 4) {
            // starving: the sound once, and again on every turn the HP is odd and under 10
            if (hungerStage != 4 || (heroHp < 10 && heroHp % 2 != 0)) sound("hungry");
        } else if (stage != 0 && stage != hungerStage) {
            hungerNote(stage == 1 ? Lang.HUNGRY : stage == 2 ? Lang.HUNGRY_WEAK : Lang.HUNGRY_DYING);
        }
        hungerStage = stage;
        if (hng == 0) {
            if (turns % 10 == 0) say(Lang.get(lang, Lang.STARVING));
            if (rr(0, 100) < 60 && !neverHurt) {
                heroHp--;
                if (heroHp <= 0) {
                    hurtBy = 200;
                    say(Lang.get(lang, Lang.TOO_HUNGRY));
                    say(String.format(Lang.get(lang, Lang.NPC_EXPIRED), heroDisplayName()));
                    die();
                    return;
                }
            }
        }
        if (statusTimer > 0 && --statusTimer == 0) statesEnd();
        afterTurn();
    }

    /**
     * Which hunger warning was said last (0x48a468): 0 none, 1 hungry, 2 weak, 3 dying, 4 starving. The original
     * keeps it for as long as the program runs and never writes it to the save, so a game continued after a restart
     * says the warning of the band it stands in once more.
     */
    private int hungerStage;
    /** Turns until the companion's and the adventurer's next point of HP and of CH (+0x7a, +0x7b). */
    private int mateHpIn, mateChIn, npcHpIn, npcChIn;

    private void hungerNote(int line) {
        sound("hungry");
        say(Lang.get(lang, line));
    }

    /** Experience and levels as the original keeps them (0x401000). */
    private void gainExp(int points) { shareExp(points, false); }

    /** Experience that is the hero's alone (the test hook, the start-floor aid). */
    private void gainOwnExp(int points) {
        exp += points;
        while (level < MAX_LEVEL && exp >= EXP_FOR[level]) levelUp();
    }

    private void levelUp() {
        level++;
        int grow = bonus(0);
        int more = rr((grow + 3) / 5, grow / 3 + 2);
        learnSpells();
        heroMaxHp += more;
        heroHp += more;
        // past 99 both the maximum and the HP itself become 99 (0x4011a8)
        if (heroMaxHp > MAX_HP) heroMaxHp = heroHp = MAX_HP;
        say(String.format(Lang.get(lang, Lang.LEVEL_UP_NAMED), heroDisplayName()));
        // the four "until you grow" scrolls end here, each with its line (0x4012be..0x4013a8)
        if (sureHit) say(String.format(Lang.get(lang, Lang.END_SIGHT), heroDisplayName()));
        if (dodgeAll) say(String.format(Lang.get(lang, Lang.END_REFLEX), heroDisplayName()));
        if (noWear) say(Lang.get(lang, Lang.END_GLOW));
        if (doubleExp) say(Lang.get(lang, Lang.END_GROWTH));
        sureHit = dodgeAll = doubleExp = noWear = false;
    }

    /** The companion falls to a monster (0x402f57): who beat it, and its things scattered if it carried any. */
    private void mateBeaten(Monster m) {
        say(String.format(Lang.get(lang, Lang.MATE_BEATEN), mateName(), m.kind.name[lang]));
        if (!mate.bag.isEmpty()) say(String.format(Lang.get(lang, Lang.MATE_SCATTERED), mateName()));
    }

    /** An adventurer falls to a monster (0x40316c, 0x403195): it breathes its last and what it carried is scattered. */
    private void npcFalls() {
        say(String.format(Lang.get(lang, Lang.NPC_EXPIRED), npcName()));
        int dropped = 0;
        for (Item.Thing t : npcPack) {
            for (int d = -1; d < 8 && dropped < 9; d++) {
                int x = npc.x + (d < 0 ? 0 : Dungeon.DX[d]), y = npc.y + (d < 0 ? 0 : Dungeon.DY[d]);
                if (!map.walkable(x, y) || itemAt(x, y) || (x == map.exitX && y == map.exitY)) continue;
                lying.add(t);
                lyingAt.add(new int[]{x, y});
                dropped++;
                break;
            }
        }
        if (dropped > 0) say(String.format(Lang.get(lang, Lang.NPC_SCATTERED), npcName()));
        npcPack.clear();
    }

    // ----- saving -----

    /** A monster's place among the living ones, as the floor is written and read back; -1 for none. */
    private int aliveIndex(Monster m) {
        int i = 0;
        for (Monster o : monsters) {
            if (o.dyingAt >= 0) continue;
            if (o == m) return i;
            i++;
        }
        return -1;
    }

    /** Whom a flytrap held when the game was saved, until the floor is read back. */
    private int savedHeld = -1, savedMateHeld = -1;

    private static String join(int[] v) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length; i++) sb.append(i == 0 ? "" : ",").append(v[i]);
        return sb.toString();
    }

    /** Out in the dungeon, with at most a window open over it; a question or a talk is not, as its answer is still to come. */
    private boolean exploring() {
        int s = state == OPTIONS ? optFrom : state;
        return s == DUNGEON || s == INVENTORY || s == STATUS_WND || s == SQUIRE_WND || s == SPELLS || s == MAPVIEW
                || s == STICK_SET || s == MENU_WND || s == CHEAT_WND;
    }

    /** The turn of the last save, and when it was written. */
    private int savedTurn = -1;
    private long savedAt;

    /**
     * The game keeps itself: after every turn, once everyone has acted and nothing is playing out. On a long walk
     * every other second will do. Leaving the app saves too, so this only matters when the app is cut off.
     */
    private void keepGame() {
        if (state != DUNGEON || turns == savedTurn || busy() || !waiting.isEmpty()) return;
        if (squire != null && squire.dyingAt >= 0) return;
        if (walking && clock - savedAt < 2000 && clock >= savedAt) return;
        save();
    }

    /**
     * Write the game down as it stands, the hero, the floor and what is remembered between adventures (the
     * original's file holds it all, 0x4110d0). Not while the hero is falling, to the floor below or for good.
     */
    public void save() {
        if (map == null || !exploring() || heroHp <= 0 || fallAt >= 0 || dieAt >= 0) return;
        savedTurn = turns;
        savedAt = clock;
        StringBuilder sb = new StringBuilder("v10|");
        int[] nums = {floor, heroHp, heroMaxHp, level, exp, hng, ch, turns, gold, atkMod, luck,
                sureHit ? 1 : 0, dodgeAll ? 1 : 0, doubleExp ? 1 : 0, defMod, dexMod, intMod, aglMod,
                runDepth, squireAlive() ? squire.hp : 0, noWear ? 1 : 0, atkMax, heroClass, spells, spell, savedFloor,
                mate.level, mate.exp, mate.maxHp, mate.ch, mate.loyalty, mate.slider, mate.order, mate.form, mate.abilities, wordSeed, chrMod,
                // the original writes the whole record (0x4110d0): the timed state and its timer, the countdowns,
                // the companion's states, and who a flytrap holds
                status | (fast ? 64 : 0) | (legTrap ? 128 : 0), statusTimer, hpRegenIn, chRegenIn,
                mate.cannotAct() ? mate.timer : 0, (mate.flags & Companion.CONFUSED) != 0 ? mate.timer : 0, 0,
                aliveIndex(heldBy), aliveIndex(mateHeldBy), mate.flags, mate.timer, mate.atkOwn, mate.atkTop};
        sb.append(join(nums)).append('|').append(join(potionLook)).append('|');
        for (int i = 0; i < 18; i++) sb.append(potionKnown[i] ? '1' : '0');
        sb.append('|');
        for (int i = 0; i < pack.size(); i++) {
            Item.Thing t = pack.get(i);
            int slot = t == weapon ? 1 : t == armour ? 2 : t == shield ? 3 : t == ring1 ? 4 : t == ring2 ? 5 : t == hand ? 6 : 0;
            sb.append(i == 0 ? "" : ";").append(t.kind.id).append(':').append(t.count).append(':').append(t.plus)
                    .append(':').append(t.cursed ? 1 : 0).append(':').append(t.known ? 1 : 0).append(':').append(slot)
                    .append(':').append(t.charges).append(':').append(t.durability).append(':').append(t.element)
                    .append(':').append(t.atkBonus).append(':').append(t.defBonus).append(':').append(t.dexBonus)
                    .append(':').append(t.intBonus).append(':').append(t.aglBonus).append(':').append(t.rustProof ? 1 : 0)
                    .append(':').append(t.alias == null ? "" : hex(t.alias)).append(':').append(t.prefix);
        }
        sb.append('|');
        for (int id = Item.FIRST_RING; id < 130; id++) sb.append(id == Item.FIRST_RING ? "" : ",").append(lookOf[id]);
        sb.append('|');
        for (int id = Item.FIRST_RING; id < 130; id++) sb.append(kindKnown[id] ? '1' : '0');
        sb.append('|').append(floorState()).append('|');
        // what the companion has swallowed, the day's market and the words learned
        for (int i = 0; i < mate.bag.size(); i++) {
            Item.Thing t = mate.bag.get(i);
            sb.append(i == 0 ? "" : ";").append(t.known ? 1 : 0).append(',').append(pack(t));
        }
        int words = 0;
        for (int k = 0; k < secret.length; k++) if (secret[k]) words |= 1 << k;
        sb.append('|').append(join(new int[]{dearCategory, cheapCategory, dearKind, cheapKind, words}));
        p.store(gameKey(), sb.toString());
        // the regard of the people met, the monsters beaten and the title belong to the same moment
        if (!metaText().equals(p.fetch(metaKey()))) saveMeta();
    }

    /** Restore saved progress and start at the top of the saved floor. */
    private boolean load() {
        String data = p.fetch(gameKey());
        if (data == null || !data.startsWith("v10|")) return false;
        try {
            String[] f = data.split("\\|", -1);
            String[] n = f[1].split(",");
            heroClass = Integer.parseInt(n[22]);
            newHero();
            pack.clear();
            weapon = armour = null;
            floor = Integer.parseInt(n[0]);
            heroHp = Integer.parseInt(n[1]);
            heroMaxHp = Integer.parseInt(n[2]);
            level = Integer.parseInt(n[3]);
            exp = Integer.parseInt(n[4]);
            hng = Integer.parseInt(n[5]);
            ch = Integer.parseInt(n[6]);
            turns = Integer.parseInt(n[7]);
            gold = Integer.parseInt(n[8]);
            atkMod = Integer.parseInt(n[9]);
            luck = Integer.parseInt(n[10]);
            sureHit = n[11].equals("1");
            dodgeAll = n[12].equals("1");
            doubleExp = n[13].equals("1");
            defMod = Integer.parseInt(n[14]);
            dexMod = Integer.parseInt(n[15]);
            intMod = Integer.parseInt(n[16]);
            aglMod = Integer.parseInt(n[17]);
            runDepth = Integer.parseInt(n[18]);
            noWear = n[20].equals("1");
            atkMax = Integer.parseInt(n[21]);
            spells = Integer.parseInt(n[23]);
            spell = Integer.parseInt(n[24]);
            savedFloor = Integer.parseInt(n[25]);
            mate.level = Integer.parseInt(n[26]);
            mate.exp = Integer.parseInt(n[27]);
            mate.maxHp = Integer.parseInt(n[28]);
            mate.ch = Integer.parseInt(n[29]);
            mate.loyalty = Integer.parseInt(n[30]);
            mate.slider = Integer.parseInt(n[31]);
            mate.order = Integer.parseInt(n[32]);
            mate.form = Integer.parseInt(n[33]);
            mate.abilities = Integer.parseInt(n[34]);
            if (n.length > 35) wordSeed = Integer.parseInt(n[35]);
            chrMod = n.length > 36 ? Integer.parseInt(n[36]) : 0;
            if (n.length > 45) {
                status = Integer.parseInt(n[37]);
                fast = (status & 64) != 0 || status == ST_FAST;
                legTrap = (status & 128) != 0 || status == ST_LEGTRAP;
                status &= 63;
                if (status == ST_FAST || status == ST_LEGTRAP) status = ST_NORMAL;
                statusTimer = Integer.parseInt(n[38]);
                hpRegenIn = Integer.parseInt(n[39]);
                chRegenIn = Integer.parseInt(n[40]);
                // n[43] was the hunger warning last said; the original keeps that outside every saved block
                // (0x48a468, between the adventurers' block and the monsters', 0x4111a1), so it is not read back
                savedHeld = Integer.parseInt(n[44]);
                savedMateHeld = Integer.parseInt(n[45]);
                if (n.length > 49) {
                    mate.flags = Integer.parseInt(n[46]);
                    mate.timer = Integer.parseInt(n[47]);
                    mate.atkOwn = Integer.parseInt(n[48]);
                    mate.atkTop = Integer.parseInt(n[49]);
                } else {
                    // a game saved before the companion's states were kept as flags
                    int still = Integer.parseInt(n[41]), dazed = Integer.parseInt(n[42]);
                    if (still > 0) mate.put(Companion.PARALYSED, still);
                    else if (dazed > 0) mate.put(Companion.CONFUSED, dazed);
                }
            }
            mate.bagSize = Math.min(7, Math.max(1, mate.level));
            if (Integer.parseInt(n[19]) <= 0) squire = null;
            else standMate(0, 0, Integer.parseInt(n[19]));
            String[] otherLooks = f[5].split(",");
            for (int id = Item.FIRST_RING; id < 130; id++) {
                lookOf[id] = Integer.parseInt(otherLooks[id - Item.FIRST_RING]);
                kindKnown[id] = f[6].charAt(id - Item.FIRST_RING) == '1';
            }
            String[] looks = f[2].split(",");
            for (int i = 0; i < 18; i++) {
                potionLook[i] = Integer.parseInt(looks[i]);
                potionKnown[i] = f[3].charAt(i) == '1';
            }
            if (!f[4].isEmpty()) {
                for (String entry : f[4].split(";")) {
                    String[] e = entry.split(":");
                    Item kind = items.get(Integer.parseInt(e[0]));
                    if (kind == null) continue;
                    Item.Thing t = new Item.Thing(kind);
                    t.count = Integer.parseInt(e[1]);
                    t.plus = Integer.parseInt(e[2]);
                    t.cursed = e[3].equals("1");
                    t.known = e[4].equals("1");
                    t.charges = Integer.parseInt(e[6]);
                    t.durability = Integer.parseInt(e[7]);
                    t.element = Integer.parseInt(e[8]);
                    t.atkBonus = Integer.parseInt(e[9]);
                    t.defBonus = Integer.parseInt(e[10]);
                    t.dexBonus = Integer.parseInt(e[11]);
                    t.intBonus = Integer.parseInt(e[12]);
                    t.aglBonus = Integer.parseInt(e[13]);
                    t.rustProof = e[14].equals("1");
                    if (e.length > 15 && !e[15].isEmpty()) t.alias = unhex(e[15]);
                    t.prefix = e.length > 16 ? Integer.parseInt(e[16]) : prefixOfOldSave(t);
                    pack.add(t);
                    if (e[5].equals("1")) weapon = t;
                    else if (e[5].equals("2")) armour = t;
                    else if (e[5].equals("3")) shield = t;
                    else if (e[5].equals("4")) ring1 = t;
                    else if (e[5].equals("5")) ring2 = t;
                    else if (e[5].equals("6")) hand = t;
                }
            }
            // the floor as it was left, a shop or the temple too (the original's save holds the whole map, 0x4110d0)
            pendingFloor = f.length > 7 && !f[7].isEmpty() ? f[7] : null;
            if (f.length > 9) {
                if (!f[8].isEmpty()) {
                    for (String one : f[8].split(";")) {
                        Item.Thing t = unpack(one.substring(2));
                        if (t == null) continue;
                        t.known = one.charAt(0) == '1';
                        mate.bag.add(t);
                    }
                }
                String[] m = f[9].split(",");
                dearCategory = Integer.parseInt(m[0]);
                cheapCategory = Integer.parseInt(m[1]);
                dearKind = Integer.parseInt(m[2]);
                cheapKind = Integer.parseInt(m[3]);
                for (int k = 0; k < secret.length; k++) secret[k] = (Integer.parseInt(m[4]) >> k & 1) != 0;
            }
            // a shop or temple saved by an older build, which kept no floor there: go on to the floor below it
            if (floor >= SHOP && pendingFloor == null) floor = Math.max(1, savedFloor);
            return floor >= 1 && heroHp > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** A fresh hero for a new game, with this game's shuffle of potion looks. */
    private void newHero() {
        // the seed of the scholar's words, new each adventure (0x48b780: the word stops working outside)
        wordSeed = rnd.nextInt();
        codeDue = null;
        floor = 1;
        heroHp = heroMaxHp = START_HP[heroClass];
        level = 1;
        exp = 0;
        hng = 1000;
        ch = 100;
        atkMod = defMod = dexMod = intMod = aglMod = atkMax = chrMod = 0;
        runDepth = 1;
        heroWanted = false;
        npc = null;
        npcType = -1;
        npcEscort = npcEscortOffer = false;
        hand = null;
        java.util.Arrays.fill(secret, false);
        dearCategory = rr(1, 8);
        do {
            cheapCategory = rr(1, 8);
        } while (cheapCategory == dearCategory);
        dearKind = randomKindOf(dearCategory);
        cheapKind = randomKindOf(cheapCategory);
        // the companion is made anew for every adventure (0x43165f); its bonus rows are kept
        int k0 = mate.b0, k1 = mate.b1, k2 = mate.b2;
        mate = new Companion();
        mate.b0 = k0;
        mate.b1 = k1;
        mate.b2 = k2;
        standMate(0, 0, mate.maxHp);
        status = ST_NORMAL;
        statusTimer = 0;
        fast = legTrap = hasteSkip = false;
        hpRegenIn = chRegenIn = 0;
        turns = 0;
        gold = 0;
        pack.clear();
        weapon = armour = shield = ring1 = ring2 = null;
        luck = LUCK;
        sureHit = dodgeAll = doubleExp = noWear = false;
        java.util.Arrays.fill(kindKnown, false);
        // the looks are dealt as the original deals them (0x41d9b0..): random pairs swapped, 34 times over the
        // rings' 17, 36 over the potions' 18, 26 over the staffs' 13 and 66 over the scrolls' 33. Its slip is
        // copied too: the potions read the rings' deal, so potion k looks like look k of the rings' order and
        // the last potion always has the last look, while their own shuffle goes unused
        // (the deal has a generator of its own, seeded by as many draws as the port always made here, so that
        // the rest of a game from a given seed stays as it was)
        long dealSeed = 0;
        for (int n : new int[]{items.scrollLooks.size(), items.staffLooks.size(), items.ringLooks.size(), 18})
            for (int i = n - 1; i > 0; i--) dealSeed = dealSeed * 31 + rnd.nextInt(i + 1);
        Random deal = new Random(dealSeed);
        int[] ringDeal = shuffleLooks(deal, Item.FIRST_RING, 17, 34);
        dealSwaps(deal, 18, 36);
        shuffleLooks(deal, Item.FIRST_STAFF, 13, 26);
        shuffleLooks(deal, Item.FIRST_SCROLL, 33, 66);
        // identify and return scrolls are known from the start, as in the original
        kindKnown[101] = kindKnown[120] = true;
        for (int i = 0; i < 18; i++) {
            potionLook[i] = i < 17 ? ringDeal[i] : 17;
            potionKnown[i] = false;
        }
        // what the original hands a new hero (0x4313b3, 0x431418): bread for all; a short sword
        // and soft leather armour, or the archer's short bow, or the wizard's herb potion and cloak
        pack.add(new Item.Thing(items.get(Item.BREAD)));
        if (heroClass == WIZARD) {
            Item.Thing herb = new Item.Thing(items.get(77));
            pack.add(herb);
            armour = new Item.Thing(items.get(37));
        } else {
            weapon = new Item.Thing(items.get(heroClass == ARCHER ? 1 : 21));
            weapon.known = true;
            pack.add(weapon);
            armour = new Item.Thing(items.get(26));
        }
        armour.known = true;
        pack.add(armour);
        spells = 0;
        spell = heroClass == WIZARD ? 2 : -1;
        learnSpells();
    }

    /** Deal this game's looks to a run of item kinds; the deal is returned. */
    private int[] shuffleLooks(Random deal, int firstId, int kinds, int swaps) {
        int[] deck = dealSwaps(deal, kinds, swaps);
        for (int k = 0; k < kinds; k++) lookOf[firstId + k] = deck[k];
        return deck;
    }

    /** The original's deal: 0..n-1 in order, then this many swaps of two places drawn at random (either may repeat). */
    private static int[] dealSwaps(Random deal, int n, int swaps) {
        int[] deck = new int[n];
        for (int i = 0; i < n; i++) deck[i] = i;
        for (int k = 0; k < swaps; k++) {
            int a = deal.nextInt(32768) % n, b = deal.nextInt(32768) % n, t = deck[a];
            deck[a] = deck[b];
            deck[b] = t;
        }
        return deck;
    }

    private void startPlaying() {
        monsterTurnAt = -1;
        clearBlows();
        sound("menu_start");
        enterFloor();
        state = DUNGEON;
        messageUntil = 0;
        music("audio/eb02.mid");
        save();
    }

    /** Use the pack item at an index: eat, drink, or put on / take off. */
    public void useItem(int index) {
        if (index < 0 || index >= pack.size() || busy()) return;
        Item.Thing it = pack.get(index);
        int cat = it.kind.category;
        invSelected = -1;
        if (cat == Item.STAFF || (it.kind.id >= 121 && it.kind.id <= 123)) {
            // a staff or a Lost Spell scroll is aimed: the next tap on the dungeon picks its target
            aiming = it;
            state = DUNGEON;
            say(Lang.get(lang, Lang.PICK_TARGET));
            return;
        }
        if (cat == Item.FOOD) eat(it);
        else if (cat == Item.POTION) drink(it);
        else if (cat == Item.SCROLL) {
            if (!read(it)) return;
        } else if (cat == Item.RING) {
            if (!wearRing(it)) return;
        } else if (it.kind.id == 6) {
            // a throwing knife is held in the hand, not wielded (menu id 3, "hold")
            hand = hand == it ? null : it;
            say(String.format(Lang.get(lang, hand == null ? Lang.UNEQUIPPED : Lang.HELD), describe(it)));
        } else if (it.kind.equipment()) {
            if (!equip(it)) return;
        } else {
            return;
        }
        if (it.count <= 0) pack.remove(it);
        if (pickingIdentify) {
            // the identify scroll is read; the turn passes once an item is chosen
            state = INVENTORY;
            return;
        }
        passTurn();
    }

    /** Close the item list and let a turn go by. */
    private void passTurn() {
        if (state == INVENTORY) state = DUNGEON;
        if (state != DUNGEON) return;
        long wait = turnWaits;
        turnWaits = -1;
        endTurn();
        if (state != DUNGEON) return;
        // the others move once what is in the air has come down and played out
        if (wait > clock) monsterTurnAt = Math.max(clock + ATTACK_MS, wait);
        else monstersAct();
    }

    /** When the thing now in the air will have played out, for the turn that follows it; -1 for none. */
    private long turnWaits = -1;

    /** Aim the waiting staff at a tile (0x43f220 takes a cell). An empty tile still costs a charge. */
    public void target(int tx, int ty) {
        if (aiming == null || busy()) return;
        Item.Thing it = aiming;
        aiming = null;
        Monster m = monsterAt(tx, ty);
        if (it.kind.category == Item.SCROLL) {
            // Lost Spell scrolls cast thunder burst, death or holy hammer (0x43eb27..0x43ec3b);
            // a wizard who reads one keeps the spell for good
            int which = it.kind.id - 121, n = which == 0 ? 13 : which == 1 ? 15 : 16;
            kindKnown[it.kind.id] = true;
            it.count--;
            if (heroClass == WIZARD) {
                lostSpells |= 1 << which;
                learnSpells();
                saveMeta();
            }
            sound("spell");
            say(m != null && targetable(m) ? spellLands(n, m.x, m.y) : Lang.get(lang, Lang.NOTHING));
            if (it.count <= 0) pack.remove(it);
            passTurn();
            return;
        }
        turnWaits = wave(it, tx, ty);
        if (it.count <= 0) pack.remove(it);
        passTurn();
    }

    private boolean canSeeInvisible() { return seeInvisible || wearing(57) > 0; }

    private boolean worn(Item.Thing it) { return it == weapon || it == armour || it == shield || it == ring1 || it == ring2 || it == hand; }

    private boolean unidentified(Item.Thing t) {
        if (allKnown) return false;
        int cat = t.kind.category;
        if (cat == Item.POTION) return !potionKnown[t.kind.id - Item.FIRST_POTION];
        if (cat == Item.SCROLL || cat == Item.STAFF) return !named(t);
        if (cat == Item.RING) return !t.known;
        return t.kind.equipment() && !t.known;
    }

    /**
     * Whether a scroll, staff or ring goes by its real name: its kind has been learnt, or this one piece is marked
     * identified without the kind being learnt (the original's item bit 0x2 without the kind's 0x4000000), as
     * the ring and the staff Fei hands over are (0x42c167, 0x430be2).
     */
    /** On while something is drawn on a screen where everything is known. */
    private boolean allKnown;

    private boolean named(Item.Thing t) { return allKnown || kindKnown[t.kind.id] || t.known; }

    private void identify(Item.Thing t) {
        t.known = true;
        if (t.kind.category == Item.POTION) potionKnown[t.kind.id - Item.FIRST_POTION] = true;
        else if (!t.kind.equipment()) kindKnown[t.kind.id] = true;
    }

    /** Put a carried item down on the hero's tile. A force field scroll sticks there (0x41e63f). */
    public void drop(int index) {
        if (index < 0 || index >= pack.size() || busy()) return;
        Item.Thing it = pack.get(index);
        if (worn(it)) {
            say(Lang.get(lang, Lang.REMOVE_FIRST));
            return;
        }
        if (inShop() && it.kind.category != Item.ELDER_BLAZE) {
            offerToSell(index);
            return;
        }
        if (itemAt(px, py) || (px == map.exitX && py == map.exitY)) {
            say(Lang.get(lang, Lang.SOMETHING_HERE));
            return;
        }
        pack.remove(it);
        lying.add(it);
        lyingAt.add(new int[]{px, py});
        invSelected = -1;
        if (it.kind.id == 104) {
            it.stuck = true;
            say(String.format(Lang.get(lang, Lang.STICKS), describe(it)));
            say(Lang.get(lang, Lang.FEET_POWER));
        } else {
            say(String.format(Lang.get(lang, Lang.DROPPED), describe(it)));
        }
        passTurn();
    }

    private boolean onForceField() { return forceFieldAt(px, py); }

    private boolean forceFieldAt(int x, int y) {
        for (int i = 0; i < lying.size(); i++) {
            int[] at = lyingAt.get(i);
            if (at[0] == x && at[1] == y && lying.get(i).stuck) return true;
        }
        return false;
    }

    /** Food (0x43d460). Returns nothing; the amounts are the original's. */
    private void eat(Item.Thing it) {
        String line = String.format(Lang.get(lang, Lang.ATE), it.kind.name[lang]);
        if (it.kind.id == Item.BREAD) {
            hng += 500;
            ch = Math.min(100, ch + 50);
        } else {
            if (it.kind.id == Item.MONSTER_MEAT && rr(0, luckNow() / 4) == 0 && heroClass != FIGHTER) {
                heroHp = (heroHp + 1) / 2;
                line = Lang.get(lang, Lang.ROTTEN);
            }
            hng += 1000;
            ch = 100;
        }
        hng = Math.min(1000, hng);
        it.count--;
        say(line);
    }

    /**
     * The one timer has run out (0x431ee7..0x432066): each state that was on the hero says that it is over, in this
     * order, and they all end together, haste and the leg trap with them.
     */
    private void statesEnd() {
        String who = heroDisplayName();
        if (status == ST_PARALYSED || status == ST_FROZEN || legTrap) say(said(Lang.OFF_MOVE, who));
        if (status == ST_CONFUSED) say(said(Lang.OFF_CLEAR, who));
        if (status == ST_ASLEEP) say(said(Lang.OFF_WAKE, who));
        if (fast) say(said(Lang.OFF_SPEED, who));
        if (status == ST_BLIND) say(said(Lang.OFF_SEE, who));
        if (status == ST_INVISIBLE) say(said(Lang.OFF_SHOWN, who));
        if (status == ST_NO_FATIGUE) say(said(Lang.OFF_TIRED, who));
        if (status == ST_LEVITATE) say(said(Lang.OFF_LAND, who));
        if (status == ST_SICK) say(said(Lang.OFF_WELL, who));
        status = ST_NORMAL;
        fast = legTrap = false;
    }

    /**
     * The condition badge (0x4161fb, 0x4168c0): looked up only while one of the states that replace one another is
     * on (mask 0x2038077), so a hero who is only fast, only in a leg trap or only held shows NORMAL; then the
     * first that fits of confusion, sleep, paralysis, FREEZE (frozen, held or leg trap), blind, fast.
     */
    private int badge() {
        if (status == ST_NORMAL) return 0;
        if (status == ST_CONFUSED) return 1;
        if (status == ST_ASLEEP) return 2;
        if (status == ST_PARALYSED) return 3;
        if (status == ST_FROZEN || heldBy != null || legTrap) return 4;
        if (status == ST_BLIND) return 5;
        return fast ? 6 : 0;
    }
    public int heroBadge() { return badge(); }

    /** A condition or class name from ST_CON, in Chinese when the game is. */
    private void condition(int frame, int x, int y) {
        if (!art.word("ST_CON", frame, x, y, statusLabels.width(frame), statusLabels.height(frame))) statusLabels.draw(p, frame, x, y);
    }

    /** The same for the companion: hidden, hasted or tireless. */
    private String mateMark() {
        if ((mate.flags & Companion.UNSEEN) != 0) return Lang.MARKS[lang][2];
        if ((mate.flags & Companion.FAST) != 0) return Lang.MARKS[lang][5];
        if ((mate.flags & Companion.TIRELESS) != 0) return Lang.MARKS[lang][0];
        return "";
    }
    public String companionMark() { return mateMark(); }

    /** The port's own small mark for a state the badge has no picture for or is not showing. */
    private String stateMark() {
        if (status > 7) return Lang.MARKS[lang][status - 8];
        if (fast && badge() != 6) return Lang.MARKS[lang][5];
        if (legTrap && badge() != 4) return Lang.MARKS[lang][4];
        return "";
    }

    private void timed(int state, int turns) {
        status = state;
        statusTimer = Math.max(1, Math.min(255, turns));
    }

    private String potionLine(int which) { return Lang.POTION[which][lang]; }

    /** The potions' healing (0x43d300): INT + 2, or what is missing if that is less. */
    private int potionHeal() {
        int amount = Math.min(heroInt() + 2, heroMaxHp - heroHp);
        heroHp += amount;
        pop(px, py, amount, true, true, clock);
        return amount;
    }

    /**
     * Potions (0x43c1d0, the hero drinking). Each says the original's own lines and nothing before them. Every
     * kind is known once drunk but the seventeenth, which does nothing at all and is never learnt (0x43d21b).
     */
    private void drink(Item.Thing it) {
        int kind = it.kind.id - Item.FIRST_POTION;
        if (kind != 16) potionKnown[kind] = true;
        // the ring that wards a potion off, if one is worn: force protection for weakness, stubbornness for
        // blindness, paralysis and confusion (0x43c76a, 0x43ca83, 0x43cc51, 0x43cdd8)
        int wardId = kind == 4 ? 54 : kind == 6 || kind == 7 || kind == 10 ? 61 : -1;
        Item.Thing ward = wardId < 0 ? null : ring1 != null && ring1.kind.id == wardId ? ring1
                : ring2 != null && ring2.kind.id == wardId ? ring2 : null;
        if (ward != null) {
            say(potionLine(kind == 4 ? Lang.P_WEAK_IS : kind == 6 ? Lang.P_BLIND_IS : kind == 7 ? Lang.P_PARA_IS : Lang.P_CONF_IS));
            say(String.format(potionLine(Lang.P_RING), describe(ward)));
            kind = -1;
        }
        switch (kind) {
            case 0:
                atkMod++;
                atkMax = Math.max(atkMax, atkMod);
                say(potionLine(Lang.P_POWER));
                say(potionLine(Lang.P_ATK_UP));
                break;
            case 1:
                say(potionLine(Lang.P_HOT));
                if (atkMod != atkMax) {
                    atkMod = atkMax;
                    say(potionLine(Lang.P_ATK_BACK));
                }
                break;
            case 2: {
                int amount = potionHeal();
                say(amount != 0 ? String.format(potionLine(Lang.P_HP), amount) : potionLine(Lang.P_HP_FEEL));
                if (status == ST_BLIND) {
                    status = ST_NORMAL;
                    statusTimer = 0;
                    say(potionLine(Lang.P_EYES));
                }
                break;
            }
            case 3: {
                // blind, it speaks as the lesser potion does and cures; sighted, it is silent when nothing was
                // missing (0x43c558, 0x43c65b); then a point of HP and of maximum, to 99
                boolean blind = status == ST_BLIND;
                int amount = potionHeal();
                if (blind) {
                    say(amount != 0 ? String.format(potionLine(Lang.P_HP), amount) : potionLine(Lang.P_HP_FEEL));
                    status = ST_NORMAL;
                    statusTimer = 0;
                    say(potionLine(Lang.P_EYES));
                } else if (amount != 0) {
                    say(String.format(potionLine(Lang.P_HP), amount));
                }
                heroHp++;
                heroMaxHp++;
                if (heroMaxHp > MAX_HP) heroMaxHp = MAX_HP;
                else say(potionLine(Lang.P_MAXHP));
                if (heroHp > MAX_HP) heroHp = MAX_HP;
                break;
            }
            case 4:
                // a point of ATK, which never goes under 1 (0x43c8f9, 0x43c978)
                atkMod--;
                if (START_ATK[heroClass] + atkMod >= 1) sound("ailment");
                else atkMod = 1 - START_ATK[heroClass];
                say(potionLine(Lang.P_HEAVY));
                say(potionLine(Lang.P_ATK_DOWN));
                break;
            case 5:
                // at level 29 only a word; else the experience is set a point short of the next level and one
                // point is earned in the usual way, the companion's share included (0x43c9de..0x43ca33)
                if (level >= MAX_LEVEL) {
                    say(potionLine(Lang.P_EH));
                } else {
                    say(potionLine(Lang.P_LEVEL));
                    exp = EXP_FOR[level] - 1;
                    gainExp(1);
                }
                break;
            case 6:
                sound("ailment");
                timed(ST_BLIND, rr(0, 10) + 15);
                say(potionLine(Lang.P_BLIND));
                break;
            case 7:
                // four turns, without a word or a sound (0x43cd29)
                timed(ST_PARALYSED, 4);
                break;
            case 8:
                detectMonsters = true;
                say(potionLine(Lang.P_ENEMIES));
                break;
            case 9:
                detectItems = true;
                say(potionLine(Lang.P_ITEMS));
                break;
            case 10:
                // the turns are added to whatever the timer held (0x43cea4)
                timed(ST_CONFUSED, statusTimer + heroInt() / 2);
                say(potionLine(Lang.P_CONF));
                break;
            case 11:
                ch = 100;
                say(potionLine(Lang.P_TASTY));
                break;
            case 12:
                // the other states go (mask 0xfdfc7f88) and the timer starts afresh (0x43cfbc)
                timed(ST_NORMAL, 2 * rr(5, heroInt() / 5 + 5));
                fast = true;
                say(potionLine(Lang.P_FAST));
                break;
            case 13:
                // the timer is stopped and every timed state cleared but speed (0x43d048, mask 0xfdfc7f88): as
                // compiled, a hero who was fast keeps the flag, since a stopped timer never runs out, though with
                // the timer at 0 it wins no turns (0x408476); and one in leg irons (0x400, kept by the mask too)
                // stays in them until some other timed state ends.
                if (status == ST_BLIND) say(potionLine(Lang.P_EYES));
                seeInvisible = true;
                status = ST_NORMAL;
                statusTimer = 0;
                say(potionLine(Lang.P_HM));
                break;
            case 14:
                timed(ST_INVISIBLE, 2 * rr(6, heroInt() / 5 + 6));
                say(potionLine(Lang.P_CLEAR));
                break;
            case 15:
                timed(ST_LEVITATE, 2 * rr(5, heroInt() / 5 + 5));
                say(potionLine(Lang.P_FLOAT));
                break;
            case 17:
                ch = 100;
                timed(ST_NO_FATIGUE, heroInt() / 2 + 4);
                say(potionLine(Lang.P_TIRELESS));
                break;
            default:
                break;
        }
        hng = Math.min(1000, hng + 50);
        it.count--;
    }

    /**
     * Whether the original's 512x400 play view shows any part of a tile. Its scroll puts the hero's tile, a 64x32
     * diamond, at (224, 206) (0x443c70), and a click picks the tile under the pointer (0x418df0, 0x410870), so this
     * is what an arrow, a spell, a thrown knife or a staff can be aimed at: eight tiles across the screen, twelve
     * down it and fourteen up.
     */
    private boolean onOriginalView(int x, int y) {
        int u = (x - px) - (y - py), v = (x - px) + (y - py);
        float cx = 256 + 32f * u, cy = 222 + 16f * v;
        float nx = Math.max(0, Math.min(511, cx)), ny = Math.max(0, Math.min(399, cy));
        return Math.abs(nx - cx) / 32f + Math.abs(ny - cy) / 16f < 1;
    }

    /** Test hook: whether a tile could be clicked in the original's play view. */
    public boolean aimable(int x, int y) { return onOriginalView(x, y); }

    /** A living monster that could be clicked in the original. */
    private boolean targetable(Monster m) {
        return m.dyingAt < 0 && onOriginalView(m.x, m.y);
    }

    /** The scrolls' sees(m) (0x426850): fewer than 12 tiles off in both directions, walls or not. */
    private boolean sees(Monster m) {
        return m.dyingAt < 0 && Math.abs(m.x - px) < 12 && Math.abs(m.y - py) < 12;
    }

    /** The living monster nearest the hero (Manhattan) that the summoning scrolls reach: seen, or any for a wizard. */
    private Monster nearestMonster() {
        Monster best = null;
        for (Monster m : monsters) {
            if (m.dyingAt >= 0 || !(sees(m) || heroClass == WIZARD)) continue;
            if (best == null || Math.abs(m.x - px) + Math.abs(m.y - py) < Math.abs(best.x - px) + Math.abs(best.y - py)) best = m;
        }
        return best;
    }

    /** hurtMonster for harm that neither wakes nor frees (the two summoning scrolls). */
    private void hurtQuietly(Monster m, int damage) {
        boolean asleep = m.asleep, timed = m.timedSleep, held = m.held;
        hurtMonster(m, damage);
        m.asleep = asleep;
        m.timedSleep = timed;
        m.held = held;
    }

    /** Turns an adventurer stands dazed for; and whether it only turns about (confused) or does nothing at all. */
    private int npcDazed;
    private boolean npcDazedTurns;
    /** Paralysed or asleep (0x645); 1 hasted, 2 slowed (0x80, 0x100); its own INT, a copy of the companion's like the rest. */
    private boolean npcStill;
    /** Whether the stillness is sleep, which ends with "woke up", not paralysis, which ends with "can move". */
    private boolean npcSleeping;
    private int npcSpeed, npcInt;

    /**
     * The hero's hold, sleep or confuse scroll catches the adventurer on the floor too, wherever it is (0x43dc50,
     * 0x43de7a, 0x43e2d2): it is dazed for the turns given and thinks a fifth less of the hero. Unless the hero is
     * already wanted it then says its piece and, its regard under rnd(1000), turns on them; the keeper always does.
     */
    private boolean npcCaught(boolean confused, int turns) {
        if (npc == null || npc.dyingAt >= 0) return false;
        npcDazed = turns;
        npcDazedTurns = confused;
        npcStill = !confused;
        npcSleeping = false;
        Person who = people[npcType];
        who.liking -= who.liking / 5;
        if (!heroWanted) {
            tell(Lang.NPC_DRAGGED[lang][Math.min(5, npcType)]);
            if (npcType == KEEPER || who.liking < rnd(1000)) turnHostile();
        }
        return true;
    }

    private void hurtMonster(Monster m, int damage) {
        long at = at();
        m.barHp = clock < m.barUntil ? m.barHp : m.hp;
        m.barUntil = at;
        m.hp -= damage;
        pop(m.x, m.y, damage, false, false, at);
        m.held = false;
        m.asleep = false;
        m.timedSleep = false;
        if (m.hp <= 0) {
            m.dyingAt = at;
            reactUntil = Math.max(reactUntil, at + DIE_MS);
            spoils(m, luckNow(), true, true, false);
        } else {
            m.hurtAt = at;
            reactUntil = Math.max(reactUntil, at + REACT_MS);
        }
    }

    private void breakGear(Item.Thing t) {
        if (t == null) return;
        pack.remove(t);
        if (t == weapon) weapon = null;
        if (t == armour) armour = null;
        if (t == shield) shield = null;
        if (t == hand) hand = null;
    }

    /**
     * Scrolls (0x43db40). False when the scroll cannot be read and stays in
     * the pack. Kinds whose effect needs something the app lacks do nothing.
     */
    private boolean read(Item.Thing it) {
        int kind = it.kind.id - Item.FIRST_SCROLL;
        String effect = Lang.get(lang, Lang.NOTHING);
        boolean reveal = true;
        switch (kind) {
            case 1:
                // every monster on the floor is held and left deaf to noise (0x43dc0b); an adventurer on the
                // floor is paralysed too, thinks a fifth less of the hero, and may turn on them
                for (Monster m : monsters) {
                    if (m.dyingAt >= 0) continue;
                    m.held = true;
                    m.deaf = true;
                }
                effect = Lang.get(lang, Lang.MONSTERS_STOP);
                npcCaught(false, heroInt() / 4 + 2);
                break;
            case 2:
                // with no weapon in hand the scroll is not even known afterwards (0x43dd00); the armour's and
                // the shield's are (0x43dd38)
                if (weapon != null) {
                    weapon.plus = Math.min(99, weapon.plus + 1);
                    effect = String.format(Lang.get(lang, Lang.GLOWS), describe(weapon));
                } else {
                    reveal = false;
                }
                break;
            case 3:
                if (armour != null) {
                    armour.plus = Math.min(99, armour.plus + 1);
                    effect = String.format(Lang.get(lang, Lang.GLOWS), describe(armour));
                }
                break;
            case 21:
                if (shield != null) {
                    shield.plus = Math.min(99, shield.plus + 1);
                    effect = String.format(Lang.get(lang, Lang.GLOWS), describe(shield));
                }
                break;
            case 4: {
                // Four times in five a trainee picks one item; otherwise everything
                // carried is identified (0x4131dc, the odds differ by class).
                boolean any = false;
                for (Item.Thing t : pack) any |= t != it && unidentified(t);
                if (!any) break;
                if (rnd(IDENTIFY_ODDS[heroClass]) != 0) {
                    pickingIdentify = true;
                    effect = Lang.get(lang, Lang.PICK_ITEM);
                } else {
                    for (Item.Thing t : pack) identify(t);
                    effect = Lang.get(lang, Lang.ALL_KNOWN);
                }
                break;
            }
            case 5:
                teleportHero();
                effect = Lang.get(lang, Lang.TELEPORTED);
                break;
            case 6: {
                // every monster on the floor, for a time and deaf to noise (0x43de19); an adventurer too
                int slept = 0;
                for (Monster m : monsters) {
                    if (m.dyingAt >= 0) continue;
                    sleepFor(m, rr(heroInt() / 6 + 1, heroInt() / 4) + 2);
                    m.deaf = true;
                    slept++;
                }
                boolean caught = npcCaught(false, heroInt() / 4 + 2);
                npcSleeping = caught;
                // with nobody to put to sleep nothing happens, and the scroll's kind is learnt only from monsters
                effect = slept > 0 ? Lang.get(lang, Lang.MONSTERS_SLEEP) : caught ? "" : Lang.get(lang, Lang.NOTHING);
                reveal = slept > 0;
                break;
            }
            case 7:
                // the force field scroll works by lying on the floor; read, it is only used up (0x43dfeb)
                effect = Lang.get(lang, Lang.CANT_READ);
                reveal = false;
                break;
            case 8: {
                boolean any = false;
                for (Item.Thing t : new Item.Thing[]{weapon, armour, shield, ring1, ring2}) {
                    if (t == null) continue;
                    any |= t.cursed;
                    t.cursed = false;
                }
                effect = Lang.get(lang, any ? Lang.UNCURSED : Lang.NOT_CURSED);
                break;
            }
            case 9:
                // a newcomer as the floor's own arrive (0x422a20(1, 0, 1)): in another room, well away
                spawnWanderer();
                effect = Lang.get(lang, Lang.ROAR_FAR);
                break;
            case 13: {
                boolean any = false;
                for (Monster m : monsters) {
                    if (!sees(m)) continue;
                    confuse(m, heroInt() / 2 + 6);
                    any = true;
                }
                boolean caught = npcCaught(true, heroInt() / 3);
                effect = any ? Lang.get(lang, Lang.MONSTERS_CONFUSED) : caught ? "" : Lang.get(lang, Lang.NOTHING);
                break;
            }
            case 17:
                // the harm is all these two do (0x43e4e8, 0x43e57c): no monster is woken or let go by it
                for (Monster m : new ArrayList<>(monsters)) if (sees(m) || heroClass == WIZARD) hurtQuietly(m, rr(30, level + 35));
                effect = Lang.get(lang, Lang.DEMON);
                break;
            case 18:
                for (Monster m : new ArrayList<>(monsters)) if ((sees(m) || heroClass == WIZARD) && m.hp > 1) hurtQuietly(m, (m.hp + 1) / 2);
                effect = Lang.get(lang, Lang.DEMON);
                break;
            case 19:
            case 20:
                for (int n = 0; n < (level + 1) / 2; n++) {
                    Monster m = nearestMonster();
                    if (m == null) break;
                    if (m.kind.number == 0x2b) {
                        // when the nearest is the King Dragon the scroll stops there (0x43e9d2)
                        say(Lang.get(lang, Lang.KING_IMMUNE));
                        break;
                    }
                    if (kind == 19) {
                        hurtMonster(m, m.hp);
                    } else {
                        // the Trickster turns a monster into an item
                        monsters.remove(m);
                        lying.add(items.roll(rnd, floor, luckNow()));
                        lyingAt.add(new int[]{m.x, m.y});
                    }
                }
                effect = Lang.get(lang, Lang.DEMON);
                break;
            case 22:
                breakGear(weapon);
                breakGear(armour);
                breakGear(shield);
                sound("broken");
                effect = Lang.get(lang, Lang.ALL_BROKEN);
                break;
            case 23:
                // out of the dungeon alive, unless the Elder Blaze seals it (0x4133a0)
                if (hasBlaze()) {
                    effect = Lang.get(lang, Lang.SEALED);
                    break;
                }
                kindKnown[it.kind.id] = true;
                it.count--;
                if (it.count <= 0) pack.remove(it);
                finishRun(RUN_RETURNED);
                return true;
            // the six from 27 on end without marking the scroll or its kind as known (0x43ee50)
            case 27:
                sureHit = true;
                effect = Lang.get(lang, Lang.POWER_UNTIL_LEVEL);
                reveal = false;
                break;
            case 28:
                dodgeAll = true;
                effect = Lang.get(lang, Lang.POWER_UNTIL_LEVEL);
                reveal = false;
                break;
            case 30:
                doubleExp = true;
                effect = Lang.get(lang, Lang.POWER_UNTIL_LEVEL);
                reveal = false;
                break;
            case 32:
                luck = Math.min(20, luck + 1);
                effect = Lang.get(lang, Lang.LUCKY);
                reveal = false;
                break;
            case 14:
            case 15:
            case 16: {
                Item.Thing piece = kind == 14 ? weapon : kind == 15 ? armour : shield;
                if (piece != null) {
                    piece.durability = Math.min(100, piece.durability + 4 * heroInt());
                    effect = String.format(Lang.get(lang, Lang.MENDED), describe(piece));
                } else {
                    reveal = false;
                }
                break;
            }
            case 29:
                noWear = true;
                effect = Lang.get(lang, Lang.POWER_UNTIL_LEVEL);
                reveal = false;
                break;
            case 31:
                if (armour != null) {
                    armour.rustProof = true;
                    effect = Lang.get(lang, Lang.OILED);
                }
                reveal = false;
                break;
            case 0:
                detectFood = true;
                effect = Lang.get(lang, Lang.SENSE_FOOD);
                break;
            case 10:
                // nothing in a shop or the temple; elsewhere it wakes the sleepers a noise could wake (0x43f140)
                if (floor >= SHOP) {
                    reveal = false;
                    break;
                }
                for (Monster m : monsters) if (!m.deaf) m.asleep = false;
                effect = Lang.get(lang, Lang.ROAR_NEAR);
                break;
            case 11:
                for (boolean[] col : seen) java.util.Arrays.fill(col, true);
                effect = Lang.get(lang, Lang.MAP_KNOWN);
                break;
            case 12:
                // blank paper only says what it is, and is known for it (0x43e25a); it is renamed with the
                // scholar's word instead (0x430f60)
                effect = Lang.get(lang, Lang.BLANK_SCROLL);
                break;
            default:
                reveal = false;
                break;
        }
        if (reveal) kindKnown[it.kind.id] = true;
        it.count--;
        // the original has no "you read" line: the effect's own line stands alone
        if (effect != null && !effect.isEmpty()) say(effect);
        return true;
    }

    /**
     * A staff waved at a tile (0x43f220). Whatever stands there takes it, a monster or an adventurer, and the
     * staff is known from then on whatever it did; nothing is said for an empty tile. Every wave costs a charge.
     */
    private long wave(Item.Thing it, int tx, int ty) {
        int kind = it.kind.id - Item.FIRST_STAFF;
        // how it looks (0x44e840): the cast's sound and its picture on the hero for eight frames (EFCT row 6), a ball
        // of light to the tile (row 5, two frames a tile, 24 up, over whatever stands between: 0x44ea00 with its last
        // argument 0), then the burst where it lands with the staff's own sound (0x44ece0); the effect after that
        long cast = clock + 8L * FRAME_MS;
        int dist = Math.max(Math.abs(tx - px), Math.abs(ty - py));
        long fly = cast + 2L * dist * FRAME_MS, hit = fly + 8L * FRAME_MS;
        sound("mate_cast");
        shots.add(new Shot(1, px, py, px, py, clock, cast, 0, efct(), 48, 1f, 0));
        if (dist > 0) {
            shots.add(new Shot(3, px, py, tx, ty, cast, fly, 0, efct(), 40, 1f, 24));
            for (int k = 0; k < 2 * dist; k++) {
                float f = (k + 0.5f) / (2 * dist);
                flash(px + (tx - px) * f, py + (ty - py) * f, 12, 1, cast + k * FRAME_MS, cast + (k + 1) * FRAME_MS);
            }
        }
        burst(kind, tx, ty, fly);
        landing = hit;
        blowSaying = true;
        Scene was = scene();
        Monster m = monsterAt(tx, ty);
        if (m != null && m.dyingAt >= 0) m = null;
        if (m != null) {
            m.disguised = false;
            staffOn(m, kind, false);
            identify(it);
        } else if (npcAt(tx, ty)) {
            boolean bolt = kind == 3 || kind == 7 || kind == 10 || kind == 11;
            int before = npc.hp;
            staffOnNpc(kind, false);
            identify(it);
            // any staff costs a fifth of its regard (again, for those that already did) and makes an enemy of it
            // when what is left is under rnd(1100), the keeper always: without a word (0x43f561..0x43f63e). The
            // "Ouch!" of one hurt by a bolt is written into a buffer there and never shown (0x43f598)
            if (!bolt || npc.hp != before) {
                Person who = people[npcType];
                who.liking -= who.liking / 5;
                if (who.liking < rnd(1100) || npcType == KEEPER) npcHostile = heroWanted = true;
            }
            if (npc.hp <= 0) npcSlain();
        }
        unveil(was, hit);
        landing = -1;
        blowSaying = false;
        it.charges--;
        if (it.charges <= 0) it.count = 0;
        // the others wait for it, and for the hurt or the fall it caused
        return Math.max(hit, reactUntil);
    }

    /**
     * Where a staff's bolt lands (0x44ece0): its sound and eight frames of its picture, by the staff: fire SE32 and
     * EFCT row 1, wind SE35 and row 4, water SE34 and row 2, thunder SE33 and row 3, the last staff SE38 and row 16,
     * the rest SE18 and row 7.
     */
    private void burst(int kind, int x, int y, long when) {
        soundWhen(kind == 3 ? "bolt_1" : kind == 7 ? "bolt_3" : kind == 10 ? "bolt_2" : kind == 11 ? "bolt_4" : kind == 12 ? "cast_15" : "mate_spell", when);
        int row = kind == 3 ? 1 : kind == 7 ? 4 : kind == 10 ? 2 : kind == 11 ? 3 : kind == 12 ? 16 : 7;
        shots.add(new Shot(1, x, y, x, y, when, when + 8L * FRAME_MS, 0, efct(), 8 * row, 1f, 0));
    }

    private String theName(Monster m) { return lang == 0 ? "The " + m.kind.name[lang] : m.kind.name[lang]; }

    /** A monster lets go of whoever it holds (0x43f86e and its copies). */
    private void letGo(Monster m) {
        if (heldBy == m) heldBy = null;
        if (mateHeldBy == m) mateHeldBy = null;
    }

    /**
     * What a staff does to a monster, waved or thrown (0x43f6e0; the four bolts 0x43fd50, 0x4400e0, 0x43fe80 and
     * 0x43ffb0). The bolts' harm neither wakes nor frees; thrown, they do twice the harm.
     */
    private void staffOn(Monster m, int kind, boolean thrown) {
        String name = theName(m);
        int wit = heroInt();
        switch (kind) {
            case 0:
                // to a tile of some other room (0x440200)
                letGo(m);
                blink(m);
                say(String.format(Lang.get(lang, Lang.STAFF_GONE), name));
                say(String.format(Lang.get(lang, Lang.STAFF_TELEPORTED), name));
                break;
            case 1:
                if (m.hasted) {
                    m.hasted = false;
                    m.timer = 0;
                    say(String.format(Lang.get(lang, Lang.STAFF_NORMAL), name));
                } else {
                    m.slowed = true;
                    m.timer = 2 * (rr(wit / 6, wit / 3) + 2);
                    say(String.format(Lang.get(lang, Lang.STAFF_SLOWED), name));
                }
                break;
            case 2:
                confuse(m, 2 * (rr(wit / 4, wit / 2) + 2));
                say(String.format(Lang.get(lang, Lang.STAFF_CONFUSED), name));
                break;
            case 3:
            case 7:
            case 10:
            case 11: {
                // fire, wind, water or thunder against the monster's element; a draw is made and dropped first
                rr(50, 100);
                int boltElement = kind == 3 ? 1 : kind == 7 ? 3 : kind == 10 ? 2 : 4;
                int fares = Item.ELEM[boltElement][Math.min(4, m.kind.element)];
                int bolt = fares == -1 ? rr(1, 1) : rr(level + 10, wit + 10);
                int harm = fares == 1 ? 3 * bolt : fares == 2 ? 2 * bolt : bolt;
                hurtQuietly(m, Math.min(99, thrown ? 2 * harm : harm));
                break;
            }
            case 4: {
                if (m.kind.number == 0x2b) {
                    say(Lang.get(lang, Lang.STAFF_KING));
                    break;
                }
                // another of this floor's kinds in its place, never its own, keeping what it carried and awake
                // (0x422f90)
                letGo(m);
                Monster changed = newMonster(m.x, m.y);
                for (int tries = 0; changed.kind == m.kind && tries < 200; tries++) changed = newMonster(m.x, m.y);
                changed.carried = m.carried;
                changed.asleep = false;
                changed.disguised = false;
                monsters.set(monsters.indexOf(m), changed);
                say(Lang.get(lang, Lang.STAFF_CHANGED));
                break;
            }
            case 5:
                // the line is the same whether it speeds up or only stops being slow (0x43f83b)
                if (m.slowed) {
                    m.slowed = false;
                    m.timer = 0;
                } else {
                    m.hasted = true;
                    m.timer = 2 * (rr(wit / 8 + 1, wit / 4) + 1);
                }
                say(String.format(Lang.get(lang, Lang.STAFF_FAST), name));
                break;
            case 6:
                sleepFor(m, 2 * (rr(wit / 8 + 1, wit / 4) + 2));
                say(String.format(Lang.get(lang, Lang.STAFF_ASLEEP), name));
                break;
            case 8:
                // the absorption staff takes a monster's special attack away
                letGo(m);
                if ((m.ability & 0xabfcd3) != 0) {
                    m.ability &= 0xff54032c;
                    say(String.format(Lang.get(lang, Lang.STAFF_VOID), name));
                } else {
                    say(Lang.get(lang, Lang.NOTHING));
                }
                break;
            case 12:
                if (m.kind.number == 0x2b) {
                    say(Lang.get(lang, Lang.STAFF_KING));
                    break;
                }
                hurtMonster(m, m.hp);
                say(String.format(Lang.get(lang, Lang.STAFF_DEAD), name));
                break;
            default:
                // the plain oak staff
                say(Lang.get(lang, Lang.NOTHING));
                break;
        }
    }

    /**
     * What a staff does to an adventurer (0x440900; the bolts 0x4403f0, 0x4407e0, 0x440520 and 0x440680). The
     * bolts go by its armour's element, and it wears none, so they do their plain harm. As compiled, the slow
     * staff on a hasted one (and the haste staff on a slowed one) stops the timer without clearing the state.
     */
    private void staffOnNpc(int kind, boolean thrown) {
        Person who = people[npcType];
        String name = npcName();
        int wit = heroInt();
        switch (kind) {
            case 0:
                // to a tile of some other room with nothing on it (0x43ef90)
                for (int tries = 0; tries < 200 && map.roomCount() > 0; tries++) {
                    int[] room = map.room(rnd(map.roomCount()));
                    if (npc.x >= room[0] && npc.x < room[0] + room[2] && npc.y >= room[1] && npc.y < room[1] + room[3]) continue;
                    int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
                    if (!freeFor(npc, x, y) || itemAt(x, y)) continue;
                    npc.x = npc.fromX = x;
                    npc.y = npc.fromY = y;
                    break;
                }
                say(String.format(Lang.get(lang, Lang.STAFF_TELEPORTED), name));
                break;
            case 1:
                npcStill = npcDazedTurns = false;
                if (npcSpeed == 1) {
                    npcDazed = 0;
                    say(String.format(Lang.get(lang, Lang.STAFF_NORMAL), name));
                    who.liking += who.liking / 5;
                } else {
                    who.liking -= who.liking / 5;
                    npcSpeed = 2;
                    npcDazed = 2 * (rr(wit / 8 + 1, wit / 4) + 2);
                    say(String.format(Lang.get(lang, Lang.STAFF_SLOWED), name));
                }
                break;
            case 2:
                who.liking -= who.liking / 5;
                npcStill = false;
                npcDazedTurns = true;
                npcDazed = npcInt / 2 + 2;
                say(String.format(Lang.get(lang, Lang.NPC_CONFUSED), name));
                break;
            case 3:
            case 7:
            case 10:
            case 11: {
                int harm = rr(level + 10, wit + 10);
                harm = Math.min(99, thrown ? 2 * harm : harm);
                // only the water and thunder staffs say what they did (0x440615, 0x440775)
                if (kind >= 10) say(String.format(Lang.get(lang, Lang.NPC_DAMAGE), name, harm));
                npc.hp = Math.max(0, npc.hp - harm);
                pop(npc.x, npc.y, harm, false, true, at());
                npc.hurtAt = at();
                reactUntil = Math.max(reactUntil, at() + REACT_MS);
                break;
            }
            case 5:
                npcStill = npcDazedTurns = false;
                if (npcSpeed == 2) {
                    who.liking += who.liking / 5;
                    npcDazed = 0;
                    say(String.format(Lang.get(lang, Lang.STAFF_NORMAL), name));
                } else {
                    npcSpeed = 1;
                    npcDazed = 2 * (rr(wit / 8 + 1, wit / 4) + 1);
                    say(String.format(Lang.get(lang, Lang.STAFF_FAST), name));
                }
                break;
            case 6:
                // asleep for half its own INT in turns, and not a word (0x440c45)
                who.liking -= who.liking / 5;
                npcDazedTurns = false;
                npcStill = true;
                npcSleeping = true;
                npcDazed = npcInt / 2;
                break;
            case 12:
                who.liking -= who.liking / 5;
                npc.hp = 0;
                say(String.format(Lang.get(lang, Lang.STAFF_DEAD), name));
                break;
            default:
                // the transforming, absorbing and oak staffs
                say(Lang.get(lang, Lang.NOTHING));
                break;
        }
    }

    /**
     * A thrown bolt staff that landed marks as known, not itself, but whatever lies in the pack slot numbered as
     * the staff's kind (0x43f6f2 reads the slot by the kind number; 0x43fcf5, 0x440d2b). The other staffs,
     * thrown, are not learnt at all.
     */
    private void thrownStaffKnown(int kind) {
        if ((kind == 3 || kind == 7 || kind == 10 || kind == 11) && kind < pack.size()) identify(pack.get(kind));
    }

    /** Put a ring on a free hand, or take it off. False when nothing changed. */
    private boolean wearRing(Item.Thing it) {
        if (it == ring1 || it == ring2) {
            if (it.cursed) {
                sound("cursed");
                say(String.format(Lang.get(lang, Lang.CANT_REMOVE), describe(it)));
                return false;
            }
            if (it == ring1) ring1 = null;
            else ring2 = null;
            say(String.format(Lang.get(lang, Lang.UNEQUIPPED), describe(it)));
            return true;
        }
        if (ring1 != null && ring2 != null) {
            if (ring1.cursed) {
                sound("cursed");
                say(String.format(Lang.get(lang, Lang.CANT_REMOVE), describe(ring1)));
                return false;
            }
            ring1 = null;
        }
        if (ring1 == null) ring1 = it;
        else ring2 = it;
        if (it.cursed) {
            sound("cursed");
            say(String.format(Lang.get(lang, Lang.IS_CURSED), describe(it)));
        } else {
            say(String.format(Lang.get(lang, Lang.EQUIPPED), describe(it)));
        }
        return true;
    }

    private void spawnMonsterNearHero() {
        if (floorKinds.isEmpty()) return;
        for (int tries = 0; tries < 400; tries++) {
            int x = px + rnd.nextInt(9) - 4, y = py + rnd.nextInt(9) - 4;
            if (!map.walkable(x, y) || monsterAt(x, y) != null || squireAt(x, y) || (x == px && y == py)) continue;
            Monster m = newMonster(x, y);
            m.asleep = false;
            monsters.add(m);
            return;
        }
    }

    /** Put on or take off a weapon, armour or shield (0x405510). False when nothing changed. */
    private boolean equip(Item.Thing it) {
        int cat = it.kind.category;
        // which classes may use a piece is in its low flag bits; the trainee shares the warrior's (0x4063a0)
        if (!worn(it) && (it.kind.flags & (1 << Math.max(heroClass - 1, 0))) == 0) {
            say(String.format(Lang.get(lang, Lang.CANT_EQUIP), describe(it)));
            return false;
        }
        Item.Thing worn = cat == Item.WEAPON ? weapon : cat == Item.ARMOUR ? armour : shield;
        if (worn != null && worn.cursed) {
            sound("cursed");
            say(String.format(Lang.get(lang, Lang.CANT_REMOVE), describe(worn)));
            return false;
        }
        if (worn == it) {
            if (cat == Item.WEAPON) weapon = null;
            else if (cat == Item.ARMOUR) armour = null;
            else shield = null;
            say(String.format(Lang.get(lang, Lang.UNEQUIPPED), describe(it)));
            return true;
        }
        // a two-handed weapon and a shield cannot be used together
        if (cat == Item.WEAPON && it.kind.twoHanded() && shield != null) {
            if (shield.cursed) {
                sound("cursed");
                say(String.format(Lang.get(lang, Lang.CANT_REMOVE), describe(shield)));
                return false;
            }
            shield = null;
        }
        if (cat == Item.SHIELD && weapon != null && weapon.kind.twoHanded()) {
            if (weapon.cursed) {
                sound("cursed");
                say(String.format(Lang.get(lang, Lang.CANT_REMOVE), describe(weapon)));
                return false;
            }
            weapon = null;
        }
        if (cat == Item.WEAPON) weapon = it;
        else if (cat == Item.ARMOUR) armour = it;
        else shield = it;
        it.known = true;
        if (it.cursed) {
            sound("cursed");
            say(String.format(Lang.get(lang, Lang.IS_CURSED), describe(it)));
        } else {
            say(String.format(Lang.get(lang, Lang.EQUIPPED), describe(it)));
        }
        return true;
    }

    /** The last lines said, newest last (the original keeps its lines in a message window). */
    private final java.util.ArrayDeque<String> said = new java.util.ArrayDeque<>();

    public List<String> recentMessages() { return new ArrayList<>(said); }

    /** Lines about a monster's blow wait until it shows: the original prints them once it is worked out (0x402b90). */
    private boolean blowSaying;
    private final List<Object[]> saysDue = new ArrayList<>();

    /** A line, or with a third part a box, for later: in order of time, and of saying where that is the same. */
    private void sayAt(Object text, long when) {
        int i = saysDue.size();
        while (i > 0 && (Long) saysDue.get(i - 1)[1] > when) i--;
        saysDue.add(i, new Object[]{text, when});
    }

    private void say(String text) {
        if (text == null) return;
        if (blowSaying && landing > clock) {
            sayAt(text, landing);
            return;
        }
        message = text;
        messageUntil = clock + 3000;
        if (clock != blockClock) block.clear();
        blockClock = clock;
        if (block.size() < 3) block.add(text);
        else block.set(2, text);
        said.addLast(text);
        while (said.size() > 12) said.removeFirst();
    }

    // ----- monsters and combat -----

    private Monster monsterAt(int x, int y) {
        for (Monster m : monsters) if (m.x == x && m.y == y && m.dyingAt < 0) return m;
        return null;
    }

    private static int directionTo(int dx, int dy) {
        for (int d = 0; d < 8; d++) if (Dungeon.DX[d] == dx && Dungeon.DY[d] == dy) return d;
        return -1;
    }

    /** Where a blow lands on its target: 2 head-on, 6 from behind. */
    private static int landsOn(int targetFacing, int fromDx, int fromDy) {
        int from = directionTo(Integer.signum(fromDx), Integer.signum(fromDy));
        return from < 0 ? 2 : (targetFacing - from + 2) & 7;
    }

    private static int cutDefence(int defence, int rel) {
        return FACING_CUT[rel] == 0 ? defence : defence - defence / FACING_CUT[rel];
    }

    /**
     * A blow struck at a monster, as the original works it out (0x402210):
     * attack less the monster's defence, which counts for less from the side
     * or behind; now and then a critical; then a roll between two thirds
     * and all of it. Weapon and monster elements are not in yet.
     */
    private int blowAt(Monster m, int power, int rawAtk, int fromX, int fromY, int element) {
        int defence = cutDefence(m.def + 2 * m.level, landsOn(m.facing, fromX - m.x, fromY - m.y));
        int damage = power - defence;
        if (element >= 0) damage = elementShift(damage, Item.ELEM[element][Math.min(4, m.kind.element)]);
        // the critical weighs the attacker's plain ATK total (+0x47), not the power worked out above (0x4024e4)
        lastCritical = rnd.nextInt(32768) % 110 > m.def / 5 - rawAtk / 5 + 100;
        if (lastCritical) damage = damage < 0 ? rr(1, 5) : damage + damage / 5;
        return damage;
    }

    /**
     * What a blow does to its monster besides the harm (0x40259d): it wakes only while the monster's timer is
     * at 0, so one put to sleep for a time sleeps on; a hold and a disguise end.
     */
    private void struck(Monster m) {
        if (m.timer == 0) m.asleep = m.timedSleep = false;
        m.held = false;
        m.disguised = false;
    }

    /** hurtMonster for a blow worked out by 0x402210: the sleep rule above, not the plain waking. */
    private void hurtByBlow(Monster m, int damage) {
        boolean asleep = m.asleep, timed = m.timedSleep;
        hurtMonster(m, damage);
        if (m.timer != 0) {
            m.asleep = asleep;
            m.timedSleep = timed;
        }
        m.disguised = false;
    }

    /**
     * Whether the hero's blow or throw finds a monster (0x401ca0): CH (halved blind or confused) and twice DEX,
     * less a quarter with a two-handed weapon and an eighth with the great axe; then luck, less twice the
     * monster's level and its evasion (a second time for a thrown knife from anyone but an archer); below 0 is 1;
     * a sleeping or confused monster and the Critical Bow make it 100; rr(0, 100) must not exceed it.
     */
    private boolean heroHits(Monster m, boolean thrown) {
        int chance = status == ST_BLIND || status == ST_CONFUSED ? ch / 2 : ch;
        chance += 2 * heroDex();
        if (weapon != null && weapon.kind.twoHanded()) chance -= chance / 4;
        if (weapon != null && weapon.kind.icon == Item.ICON_GREAT_AXE) chance -= chance / 8;
        chance += luckNow() - 2 * m.level - m.eva;
        if (thrown && heroClass != ARCHER) chance -= m.eva;
        if (chance < 0) chance = 1;
        if (m.sleeping() || m.confused) chance = 100;
        if (weapon != null && (weapon.kind.flags & 0x400000) != 0) chance = 100;
        return sureHit || rr(0, 100) <= chance;
    }

    /** The hero's power with the weapon in hand counted (0x4022ad): a third more two-handed, an eighth more with the great axe. */
    private int withWeapon(int power) {
        if (weapon != null && weapon.kind.twoHanded()) power += power / 3;
        if (weapon != null && weapon.kind.icon == Item.ICON_GREAT_AXE) power += power / 8;
        return power;
    }

    /**
     * The companion's blow as 0x402210 works it out, CH charged and the roll made: its ATK less 1, bolder with
     * the stance low and away from the hero's side; nothing from 128 up (a signed byte); a blow that empties
     * its CH does nothing (0x402591).
     */
    private int mateBlow(Monster m) {
        int fx = squire != null ? squire.x : px, fy = squire != null ? squire.y : py;
        int power = mate.atk() - 1 + (44 - mate.slider) / 6 + (Math.abs(px - fx) + Math.abs(py - fy)) / 2;
        if (power < 0 || (power & 0x80) != 0) power = 0;
        int damage = Math.max(0, blowAt(m, power, mate.atk(), fx, fy, -1));
        // a blow costs nothing while it feels no fatigue (0x40218a)
        if ((mate.flags & Companion.TIRELESS) == 0) mate.ch -= damage / (mate.level + 1);
        if (mate.ch < 0) {
            mate.ch = 0;
            damage = 0;
        }
        struck(m);
        return Math.min(99, rr(2 * (damage / 3), damage));
    }

    /** Whether the last blow worked out by blowAt was a critical hit. */
    private boolean lastCritical;

    /** The sound of the hero's blow landing (0x41cf40): by class, not by weapon. */
    /**
     * The sound of a blow that does harm (0x41cf40): anyone but a wizard with empty hands makes the plain one,
     * slot 1; a blow for nothing is slot 7 (SE07) and a miss slot 8 (SE39).
     */
    private String heroHitSound() {
        if (weapon == null) return "hit";
        if (heroClass == ARCHER) return weapon.kind.icon == 4 ? "hit_weapon" : "hit";
        return lastCritical ? "hit_critical" : "hit";
    }

    /** The hero attacks (0x401ca0 for the chance, 0x402210 for the damage). */
    private void attack(Monster m) {
        if (heroClass == WIZARD) {
            // a wizard's attack is always the chosen spell, even at arm's length
            castAt(m.x, m.y);
            return;
        }
        int toward = directionTo(Integer.signum(m.x - px), Integer.signum(m.y - py));
        if (toward >= 0) facing = toward;
        heroAttackedAt = clock;
        long land = clock + HIT_MS;
        boolean melee = beside(px, py, m.x, m.y);
        if (!melee) {
            // an arrow flies two frames a tile and strikes the first monster in its way (0x44f010, EFCT 64-71)
            m = firstInLine(m.x, m.y, m);
            land = clock + Math.max(1, lineSteps) * FRAME_MS;
            shots.add(new Shot(0, px, py, m.x, m.y, clock, land, facing, efct(), 64, 1f, 0));
        }
        String name = m.kind.name[lang];
        Scene before = scene();
        landing = land;
        blowSaying = true;
        if (heroHits(m, false)) {
            int damage = Math.max(0, blowAt(m, withWeapon(heroAtk()), heroAtk(), px, py, weapon == null ? -1 : weapon.element));
            Item.Thing used = weapon;
            if (damage > 0 && status != ST_NO_FATIGUE) ch -= damage / (level + 1);
            if (ch < 0) {
                ch = 0;
                damage = 0;
            }
            damage = Math.min(99, rr(2 * (damage / 3), damage));
            // the bar keeps what it showed until the blow is seen to land
            m.barHp = clock < m.barUntil ? m.barHp : m.hp;
            m.barUntil = land;
            m.hp -= damage;
            pop(m.x, m.y, damage, false, false, land);
            reactUntil = land + REACT_MS;
            if (melee) heroHoldUntil = reactUntil;
            struck(m);
            if (m.hp <= 0) {
                m.dyingAt = land;
                // the dead are swept away (0x40db90) only after the hurt frames
                reactUntil = m.dyingAt + DIE_MS;
                // the original plays the ordinary hit sound on a killing blow
                soundAt(heroHitSound(), land);
                spoils(m, luckNow(), true, true, false);
            } else {
                m.hurtAt = land;
                soundAt(damage == 0 ? "no_damage" : heroHitSound(), land);
                maybeSplit(m, land);
            }
            if (used != null) {
                // every blow that lands wears the weapon; the Shooting Star wears twice as fast
                wear(used, used.kind.id == 24 ? 4 : 2);
            }
        } else {
            soundAt("miss", land);
        }
        unveil(before, land);
        landing = -1;
        blowSaying = false;
        endTurn();
        if (state != DUNGEON) return;
        // the monsters answer once the hero's swing, and what it did, have played out
        monsterTurnAt = Math.max(clock + ATTACK_MS, reactUntil);
    }

    /**
     * A monster's blow at someone (0x402640 for the chance, 0x402700 for
     * the damage). Returns -1 for a miss, otherwise the damage, which can
     * be 0. The armour and shield amounts are what those pieces add to the
     * defence; pass 0 for someone without them.
     */
    private int monsterBlow(Monster m, int defence, int agility, int luckv, int targetFacing, int tx, int ty,
                            int armourDef, int shieldDef, boolean twoHanded, int targetAtk, boolean helpless,
                            int armourElement, int shieldElement, boolean frostShield) {
        return monsterBlow(m, defence, defence, 0, agility, luckv, targetFacing, tx, ty, armourDef, shieldDef, twoHanded,
                targetAtk, helpless, armourElement, shieldElement, frostShield);
    }

    /** The same with the plain DEF total the critical weighs (+0x4f, 0x402a93) and a cut to the chance given apart. */
    private int monsterBlow(Monster m, int defence, int critDef, int chanceCut, int agility, int luckv, int targetFacing,
                            int tx, int ty, int armourDef, int shieldDef, boolean twoHanded, int targetAtk, boolean helpless,
                            int armourElement, int shieldElement, boolean frostShield) {
        int chance = 2 * m.level - luckv - 3 * agility + m.hit - 2;
        if (twoHanded) chance += targetAtk / 2;
        chance -= chanceCut;
        if (chance < 0) chance = 1;
        if (!helpless && rr(0, 100) > chance) return -1;
        int rel = landsOn(targetFacing, m.x - tx, m.y - ty), total = critDef;
        int guard = -1;
        if (rel <= 3) {
            // the shield side
            if (frostShield && m.kind.element == 1) defence += shieldDef;
            if (shieldDef != 0 && armourDef != 0) defence -= shieldDef / 2 + armourDef / 2;
            guard = shieldElement >= 0 ? shieldElement : armourElement;
        } else {
            if (armourDef != 0 && shieldDef != 0) defence -= shieldDef;
            guard = armourElement;
        }
        defence = cutDefence(defence, rel);
        int damage = 2 * m.level + m.atk - 2 - defence;
        if (guard >= 0) damage = elementShift(damage, Item.ELEM[Math.min(4, m.kind.element)][guard]);
        if (forceCritical || rnd.nextInt(32768) % 110 > total / 5 - m.atk / 5 + 100) {
            damage = damage < 0 ? rr(1, 5) : damage + damage / 5;
            monsterCritical = true;
        }
        if (damage < 0) return 0;
        return Math.min(99, rr(2 * (damage / 3), damage));
    }

    /** Every monster takes one turn: attack if next to the hero, otherwise close in. */
    private boolean squireAt(int x, int y) {
        return squire != null && squire.dyingAt < 0 && squire.x == x && squire.y == y;
    }

    /** The companion's turn: attack a monster next to them, otherwise keep up with the hero. */
    private String mateName() { return squireName.isEmpty() ? monsterTable.kinds.get(SQUIRE_KIND).name[lang] : squireName; }

    private Sheet mateSheet() {
        String name = mate.sheetName();
        Sheet sheet = mateSheets.get(name);
        if (sheet == null) mateSheets.put(name, sheet = new Sheet(p, name));
        return sheet;
    }

    /** Put the companion's Monster on a tile with its record's hit points. */
    private void standMate(int x, int y, int hp) {
        squire = new Monster(monsterTable.kinds.get(SQUIRE_KIND), x, y, 1);
        squire.maxHp = mate.maxHp;
        squire.hp = Math.min(hp, mate.maxHp);
    }

    /** The companion's blow at a monster: a character's rules (0x401ca0, 0x402210) with its stance counted (0x402313). */
    private void mateStrikes(Monster m) {
        int d = directionTo(Integer.signum(m.x - squire.x), Integer.signum(m.y - squire.y));
        if (d >= 0) squire.facing = d;
        // it waits for any blow already playing this turn (the original runs them one at a time)
        long t0 = Math.max(clock, blowCursor);
        squire.attackedAt = t0;
        blowCursor = t0 + ATTACK_MS;
        int chance = (mate.muddled() ? mate.ch / 2 : mate.ch) + 2 * mate.dex() + LUCK - 2 * m.level - m.eva;
        if (chance < 0) chance = 1;
        if (!m.sleeping() && !m.confused && rr(0, 100) > chance) {
            soundAt("miss", t0 + HIT_MS);
            return;
        }
        Scene before = scene();
        int damage = mateBlow(m);
        // The companion carries no weapon, so its blow makes the plain hit sound (0x41cf40: weapon byte 0x48b858
        // is always empty, class 10). It uses the hero's melee routine (0x44f740): the blow shows four frames in.
        soundAt(damage == 0 ? "no_damage" : "hit", t0 + HIT_MS);
        m.barHp = clock < m.barUntil ? m.barHp : m.hp;
        m.barUntil = t0 + HIT_MS;
        m.hp -= damage;
        pop(m.x, m.y, damage, false, false, t0 + HIT_MS);
        blowCursor = t0 + HIT_MS + REACT_MS;
        if (m.hp <= 0) {
            m.dyingAt = t0 + HIT_MS;
            blowCursor = m.dyingAt + DIE_MS;
            spoils(m, LUCK, true, true, true);
        } else {
            m.hurtAt = t0 + HIT_MS;
        }
        unveil(before, t0 + HIT_MS);
    }

    /** Whether an adventurer who has turned on the hero, the shopkeeper apart, is within so many cells of a cell. */
    private boolean enemyAt(int x, int y, int range) {
        return npc != null && npc.dyingAt < 0 && npcHostile && npcType != KEEPER
                && Math.abs(npc.x - x) <= range && Math.abs(npc.y - y) <= range;
    }

    /**
     * The companion's blow at a hostile adventurer. In the original it plans this blow and makes the swing, but the
     * routine that carries it out (0x403bc0) only looks for a monster on the cell, so nothing ever comes of it. Here
     * it lands, by the rules of a blow between two characters (0x401de0, 0x401f00). A death counts as any of the
     * hero's side does (0x4050b0, which the original runs after the companion's blows too).
     */
    private void mateStrikesPerson() {
        int d = directionTo(npc.x - squire.x, npc.y - squire.y);
        if (d >= 0) squire.facing = d;
        long t0 = Math.max(clock, blowCursor), lands = t0 + HIT_MS;
        squire.attackedAt = t0;
        blowCursor = t0 + ATTACK_MS;
        Scene before = scene();
        int damage = duel(mate.ch, mate.muddled(), mate.dex(), LUCK, null, mate.atk(), false, npcDef, npcAgl, LUCK,
                npcStill || npcDazedTurns, false, npc.facing, squire.x - npc.x, squire.y - npc.y);
        if (damage < 0) {
            soundAt("miss", lands);
            return;
        }
        if ((mate.flags & Companion.TIRELESS) == 0) mate.ch -= damage / (mate.level + 1);
        if (mate.ch < 0) {
            mate.ch = 0;
            damage = 0;
        } else {
            // an adventurer's DEF is a copy of the companion's own (0x427f1a), so by those rules alone nearly every
            // blow would come to nothing: one that lands does a little, more as the companion grows. Not the original's.
            damage = Math.min(99, Math.max(rr(2 * (damage / 3), damage), rr(1, 3 + mate.level / 2)));
        }
        if (npcSleeping) npcStill = npcSleeping = false;
        soundAt(damage == 0 ? "no_damage" : "hit", lands);
        npc.barHp = clock < npc.barUntil ? npc.barHp : npc.hp;
        npc.barUntil = lands;
        npc.hp -= damage;
        pop(npc.x, npc.y, damage, false, true, lands);
        blowCursor = lands + REACT_MS;
        if (npc.hp <= 0) {
            landing = lands;
            npcSlain();
            landing = -1;
            blowCursor = lands + DIE_MS;
        } else {
            npc.hurtAt = lands;
        }
        unveil(before, lands);
    }

    private boolean mateSteps(int step) {
        int nx = squire.x + Dungeon.DX[step], ny = squire.y + Dungeon.DY[step];
        if (occupant(nx, ny) != 0) return false;
        squire.fromX = squire.x;
        squire.fromY = squire.y;
        squire.x = nx;
        squire.y = ny;
        squire.facing = step;
        squire.movedAt = clock;
        return true;
    }

    /**
     * The companion's turn, after the original's planner (0x436ab0; notes in
     * docs/companion.md). An ability first if it chooses one; then it fights
     * what is beside it while it is healthy enough for its loyalty and near
     * enough to the hero for its stance, goes for a monster near the hero,
     * or else takes its place behind the hero.
     */
    private void squireAct() {
        if (squire == null || squire.dyingAt >= 0) return;
        if (mateHeldBy != null) {
            // held by a flytrap (0x436cbb): it strikes the weakest monster beside it unless told to defend,
            // or else uses an ability; it cannot move
            Monster weakest = null;
            int least = 99;
            for (int d = 0; d < 8; d++) {
                Monster m = monsterAt(squire.x + Dungeon.DX[d], squire.y + Dungeon.DY[d]);
                if (m == null || m.disguised || m.hp >= least) continue;
                least = m.hp;
                weakest = m;
            }
            if (mate.order != 1 && weakest != null) mateStrikeLater(weakest);
            else mateAbility();
            return;
        }
        // paralysed, frozen or asleep it plans nothing (0x436d16); the timer runs in mateUpkeep, once a turn
        if (mate.cannotAct()) return;
        if (mate.muddled()) {
            // as read, a confused or a blind companion only turns about on the spot (0x436d21..0x436e61)
            squire.facing = rnd(8);
            return;
        }
        if (mateAbility()) return;
        int reach = 10 - mate.slider / 8, nerve = mate.loyalty / 100;
        if (mate.order == 0) {
            nerve = 0;
            reach = Math.max(reach - 3, 0);
        } else if (mate.order == 3) {
            nerve = 0;
            reach = 99;
        } else if (mate.order == 4) {
            // item search: walk to the nearest thing lying on the floor and stand on it; nothing is picked up
            int best = -1, bestD = 999;
            for (int i = 0; i < lying.size(); i++) {
                int[] at = lyingAt.get(i);
                int d = Math.abs(at[0] - squire.x) + Math.abs(at[1] - squire.y);
                if (d < bestD) {
                    bestD = d;
                    best = i;
                }
            }
            if (best < 0) say(String.format(Lang.get(lang, Lang.MATE_STILL), mateName()));
            else if (bestD > 0) mateGo(lyingAt.get(best)[0], lyingAt.get(best)[1], false, 0);
            return;
        }
        boolean fights = squire.hp >= (squire.maxHp / 10) * nerve
                && Math.abs(squire.x - px) < reach && Math.abs(squire.y - py) < reach;
        if (fights) {
            // the weakest monster beside it (0x426890)
            Monster weakest = null;
            int least = 99;
            for (int d = 0; d < 8; d++) {
                Monster m = monsterAt(squire.x + Dungeon.DX[d], squire.y + Dungeon.DY[d]);
                if (m == null || m.disguised || m.hp >= least) continue;
                least = m.hp;
                weakest = m;
            }
            if (weakest == null) {
                for (int d = 0; d < 8 && weakest == null; d++) {
                    Monster m = monsterAt(squire.x + Dungeon.DX[d], squire.y + Dungeon.DY[d]);
                    if (m != null && !m.disguised) weakest = m;
                }
            }
            if (mate.order != 1 && weakest != null) {
                mateStrikeLater(weakest);
                return;
            }
            if (mate.order != 1 && enemyAt(squire.x, squire.y, 1)) {
                // no monster beside it but an adventurer who has turned on the hero (0x43712b, 0x426b60)
                mateStrikeLater(npc);
                return;
            }
            if (mate.order == 3) return;
            // otherwise the first monster found in growing squares around the hero, out to its reach
            for (int k = 0; k < reach && k < 12; k++) {
                for (int cx = px - k; cx <= px + k; cx++) {
                    for (int cy = py - k; cy <= py + k; cy++) {
                        Monster m = monsterAt(cx, cy);
                        // the original looks for monsters only; here a hostile adventurer is gone for as well
                        if ((m == null || m.disguised) && !enemyAt(cx, cy, 0)) continue;
                        // straight for it, its cell the waypoint (0x4373c7)
                        mateGo(cx, cy, true, 0);
                        return;
                    }
                }
            }
        }
        if (mate.order == 3) return;
        // its place: the tile behind the hero, or in front when ordered to support
        int d = mate.order == 0 ? facing : (facing + 4) % 8;
        int tx = px + Dungeon.DX[d], ty = py + Dungeon.DY[d];
        if (!map.walkable(tx, ty) || monsterAt(tx, ty) != null) {
            if (beside(squire.x, squire.y, px, py)) return;
            tx = px;
            ty = py;
        }
        // near the hero it steps straight for its place; farther off it takes the route (0x437270)
        if (squire.x != tx || squire.y != ty) mateGo(tx, ty, Math.abs(px - squire.x) < 8 && Math.abs(py - squire.y) < 8, facing);
    }

    /** The companion heads for a cell: straight, with the cell as its waypoint, or by the route builder (step cache slot 100). */
    private void mateGo(int tx, int ty, boolean straight, int ahead) {
        Monster s = squire;
        s.targetX = tx;
        s.targetY = ty;
        if (straight) {
            s.wayX = tx;
            s.wayY = ty;
        } else {
            s.wayX = s.x;
            s.wayY = s.y;
            route(s, tx, ty, ahead);
        }
        int a = routeStep(s, MOVER_MATE, s.x, s.y, s.wayX, s.wayY);
        if (a < 8) mateSteps(a);
        else s.facing = a & 7;
    }

    private static final int[][] ABILITY_COST = {{40, 40, 40, 40, 40}, {25, 40, 55, 70, 85}, {25, 40, 55, 70, 85}, {30, 40, 55, 70, 85}};

    private Monster nearestTo(int x, int y, int range) {
        Monster best = null;
        int bestD = 1 << 30;
        for (Monster m : monsters) {
            if (m.dyingAt >= 0 || Math.abs(m.x - x) > range || Math.abs(m.y - y) > range) continue;
            int d = Math.abs(m.x - x) + Math.abs(m.y - y);
            if (d < bestD) {
                bestD = d;
                best = m;
            }
        }
        return best;
    }

    /**
     * Whether the companion uses one of its abilities this turn, and which
     * (0x4375b0 and the four choosers). Loyalty, its orders and how many
     * monsters crowd the hero set how willing it is; each costs CH.
     */
    private boolean mateAbility() {
        if (mate.form < 0 || mate.abilities == 0) return false;
        int level = mate.level, form = mate.form, has = mate.abilities;
        int unwilling = (form == 3 ? 2810 : 2720) - mate.loyalty;
        if (unwilling < 0) unwilling = 0;
        if (mate.order == 0) unwilling = 500;
        else if (mate.order == 2) unwilling = 200;
        boolean crowded = false;
        for (Monster m : monsters) {
            if (m.dyingAt >= 0) continue;
            if (Math.abs(px - m.x) < 4 && Math.abs(py - m.y) < 4) unwilling += form == 3 ? 75 : -185;
            if (Math.abs(squire.x - m.x) < 4 && Math.abs(squire.y - m.y) < 4) crowded = true;
        }
        if (unwilling < 0) unwilling = 0;
        int which = -1;
        Monster target = null;
        int trapX = -1, trapY = -1;
        boolean hurt = (has & 0x400000) != 0 && squire.hp < squire.maxHp / 3;
        if (hurt && crowded) {
            which = 3;   // the escape, taken without a roll
        } else {
            if (rr(0, 2000) < unwilling) return false;
            int range = level / 3 + 2;
            if (form == 0) {
                target = nearestTo(squire.x, squire.y, range);
                if (target == null) return false;
                // the bolt its element fares best against; a bolt that would do no better than plain is never cast
                for (int want = 1; want <= 3 && which < 0; want++) {
                    for (int e = 0; e < 5 && which < 0; e++) {
                        if (Item.ELEM[e][Math.min(4, target.kind.element)] == want && (has & (1 << e)) != 0) which = e;
                    }
                }
            } else if (form == 1) {
                if (Math.abs(px - squire.x) <= range && Math.abs(py - squire.y) <= range) {
                    int n = Math.min(level / 2, 4);
                    for (int tries = 0; tries < n && which < 0; tries++) {
                        int c = rnd(n);
                        if (c == 0 && (has & 0x20) != 0 && rr(0, 8) > heroHp * 10 / heroMaxHp) which = 0;
                        else if (c == 1 && (has & 0x80) != 0 && rr(1, 5) > hng / 100) which = 2;
                        else if (c == 2 && (has & 0x100) != 0 && (status == ST_PARALYSED || status == ST_FROZEN || status == ST_CONFUSED || status == ST_BLIND || status == ST_SICK)) which = 3;
                        else if (c == 3 && (has & 0x40) != 0 && rr(0, 10) > ch / 10) which = 1;
                    }
                }
                if (which < 0 && (has & 0x200) != 0) {
                    // disarm: as read, only the rows straight below it are looked at
                    for (int k = 0; k <= level / 2 + 1 && which < 0; k++) {
                        for (int cx = squire.x - k; cx < squire.x + k && which < 0; cx++) {
                            int cy = squire.y + k;
                            if (cx < 0 || cy < 0 || cx >= Dungeon.SIZE || cy >= Dungeon.SIZE || trap[cx][cy] < 0) continue;
                            which = 4;
                            trapX = cx;
                            trapY = cy;
                        }
                    }
                }
            } else if (form == 2) {
                target = nearestTo(squire.x, squire.y, range);
                if (target == null) return false;
                int diff = target.hp - squire.hp;
                int sel = diff < 0 ? (rnd(2) != 0 ? rnd(5) : 0) : diff / 7;
                boolean clean = !target.slowed && !target.sleeping() && !target.confused;
                // the stronger the monster beside its own HP, the stronger the spell tried first
                if (sel >= 4 && (has & 0x4000) != 0 && clean) which = 4;
                else if (sel >= 3 && (has & 0x2000) != 0) which = 3;
                else if (sel >= 2 && (has & 0x1000) != 0 && (target.ability & 0xabfcd3) != 0) which = 2;
                else if (sel >= 1 && (has & 0x800) != 0 && clean) which = 1;
                else if ((has & 0x400) != 0 && clean) which = 0;
            } else {
                int near = level / 4 + 2;
                if (Math.abs(px - squire.x) > near || Math.abs(py - squire.y) > near) return false;
                boolean close = Math.abs(px - squire.x) < 3 && Math.abs(py - squire.y) < 3;
                boolean serve = mate.order != 0 && !(hurt && rr(0, 1000) > mate.loyalty);
                if (serve && close) {
                    boolean unknown = false, cursedKnown = false;
                    for (Item.Thing t : pack) {
                        unknown |= unidentified(t);
                        cursedKnown |= t.known && t.cursed;
                    }
                    if ((has & 0x8000) != 0 && unknown) which = 0;
                    else if ((has & 0x20000) != 0 && cursedKnown) which = 2;
                    else if ((has & 0x10000) != 0 && !(weapon != null && weapon.cursed)) {
                        for (Item.Thing t : new Item.Thing[]{weapon, armour, shield}) {
                            if (t != null && which < 0 && rr(0, 44) > t.durability) which = 1;
                        }
                    }
                }
                if (which < 0) {
                    if (hurt) which = 3;
                    else if ((has & 0x800000) != 0 && close && rnd(15) == 0) {
                        for (Item.Thing t : new Item.Thing[]{weapon, armour, shield}) {
                            if (t != null && which < 0 && rr(0, 10) > t.plus) which = 4;
                        }
                    }
                }
            }
        }
        if (which < 0) return false;
        int cost = Math.max(9, ABILITY_COST[form][which] - 3 * level);
        if (mate.ch < cost) return false;
        mate.ch -= cost;
        // the CH is paid now; the spell itself goes off once the monsters have moved (0x41b940 -> 0x44e010 -> 0x403bc0)
        int tx = target != null ? target.x : form == 1 && which == 4 ? trapX : which == 3 && form == 3 ? squire.x : px;
        int ty = target != null ? target.y : form == 1 && which == 4 ? trapY : which == 3 && form == 3 ? squire.y : py;
        mateCast = new int[]{form * 5 + which, tx, ty, trapX, trapY};
        return true;
    }

    /** The ability the companion chose this turn and where it aims: {ability, x, y, trap x, trap y}, or null. */
    private int[] mateCast;
    /** The picture where a bolt lands, by element (0x44ece0: earth 0xb, fire 1, ice 2, wind 4, thunder 3). */
    private static final int[] BOLT_ROW = {11, 1, 2, 4, 3};

    /**
     * The companion's ability goes off (0x44e010, 0x403bc0): the cast sound, a ball of light from it to the
     * spot (EFCT row 0x12, 0x13 for the support and serving shapes, two frames a tile, 24 pixels up), then,
     * except for the support shape, the burst where it lands with its own sound; the effect when that has
     * played. A bolt or hex finds whatever monster now stands on the spot, or nothing.
     */
    private void mateCastNow() {
        int[] c = mateCast;
        mateCast = null;
        if (c == null || !squireAlive()) return;
        int ability = c[0], form = ability / 5, tx = c[1], ty = c[2];
        Monster m = form == 0 || form == 2 ? monsterAt(tx, ty) : null;
        long start = Math.max(clock, blowCursor);
        int dist = Math.max(Math.abs(tx - squire.x), Math.abs(ty - squire.y));
        long fly = start + 2L * dist * FRAME_MS;
        int d = directionTo(Integer.signum(tx - squire.x), Integer.signum(ty - squire.y));
        if (d >= 0) squire.facing = d;
        squire.attackedAt = start;
        soundWhen("mate_cast", start);
        if (dist > 0) {
            shots.add(new Shot(3, squire.x, squire.y, tx, ty, start, fly, 0, efct(), form == 1 || form == 3 ? 152 : 144, 1f, 24));
            for (int k = 0; k < 2 * dist; k++) {
                float f = (k + 0.5f) / (2 * dist);
                flash(squire.x + (tx - squire.x) * f, squire.y + (ty - squire.y) * f, 12, 1, start + k * FRAME_MS, start + (k + 1) * FRAME_MS);
            }
        }
        long hit = fly;
        if (form != 1) {
            shots.add(new Shot(1, tx, ty, tx, ty, fly, fly + 8 * FRAME_MS, 0, efct(), 8 * (form == 0 ? BOLT_ROW[ability] : 7), 1f, 0));
            soundWhen(form == 0 ? "bolt_" + ability : "mate_spell", fly);
            hit = fly + 8 * FRAME_MS;
        }
        landing = hit;
        blowSaying = true;
        landed = false;
        if ((form == 0 || form == 2) && m == null) {
            // the monster has moved off the spot: the spell goes off on nothing
            blowCursor = hit;
            landing = -1;
            blowSaying = false;
            return;
        }
        Scene before = scene();
        mateCasts(ability, m, c[3], c[4]);
        unveil(before, hit);
        endBlow();
        if (blowCursor < hit) blowCursor = hit;
        if (m != null && m.dyingAt >= 0) blowCursor = Math.max(blowCursor, m.dyingAt + DIE_MS);
    }

    /** Test hooks: the companion's bolt at a monster, any of its abilities, and the hero put to sleep for some turns. */
    public void mateBolt(int element, Monster m) { mateCasts(element, m, -1, -1); }
    /** Test hook: the companion's ability with its light and all, as in a turn. */
    public void mateCastAt(int ability, Monster m) {
        mateCast = new int[]{ability, m == null ? px : m.x, m == null ? py : m.y, -1, -1};
        mateCastNow();
    }
    public void mateAbility(int ability, Monster m, int trapX, int trapY) { mateCasts(ability, m, trapX, trapY); }
    public void sleepHero(int turns) { timed(ST_ASLEEP, turns); }

    /**
     * One of the companion's 20 abilities takes effect (0x438530, 0x4388b0, 0x438c30, 0x439140). Each says its own
     * line or two in the message band, and one that finds nothing to work on says nothing at all.
     */
    private void mateCasts(int ability, Monster m, int trapX, int trapY) {
        String who = mateName(), hero = heroDisplayName();
        int wit = mate.intl();
        if (m != null) {
            int d = directionTo(Integer.signum(m.x - squire.x), Integer.signum(m.y - squire.y));
            if (d >= 0) squire.facing = d;
        }
        switch (ability) {
            case 0: case 1: case 2: case 3: case 4: {
                int r = Item.ELEM[ability][Math.min(4, m.kind.element)];
                int dmg = r == -1 ? 1 : r == 1 ? rr(wit / 2 + 10, wit + 10) : r == 2 ? rr(wit / 2 + 5, wit + 5) : rr(wit / 2, wit);
                // the one line is the harm done (0x4386a0); then the sweep every blow ends with (0x403d3a ->
                // 0x4050b0): it wakes only one whose timer is at 0, so one put to sleep for a time sleeps on
                say(String.format(Lang.get(lang, Lang.MATE_DAMAGE), m.kind.name[lang], dmg));
                m.barHp = clock < m.barUntil ? m.barHp : m.hp;
                m.barUntil = at();
                m.hp -= dmg;
                landed = true;
                pop(m.x, m.y, dmg, false, false, at());
                struck(m);
                if (m.hp <= 0) {
                    m.dyingAt = at();
                    spoils(m, LUCK, true, true, true);
                } else {
                    m.hurtAt = at();
                }
                return;
            }
            case 5: {
                int amount = Math.min(rr(wit / 4, wit / 2), heroMaxHp - heroHp);
                heroHp += amount;
                say(String.format(Lang.get(lang, Lang.MA_HEAL_CAST), who));
                say(String.format(Lang.get(lang, Lang.MA_HEAL), hero, amount));
                return;
            }
            case 6:
                ch += Math.min(rr(wit / 4, wit / 2), 100 - ch);
                say(String.format(Lang.get(lang, Lang.MA_CH_CAST), who));
                say(String.format(Lang.get(lang, Lang.MA_CH), hero));
                return;
            case 7:
                hng += Math.min(rr(4 * wit, 6 * wit), 1000 - hng);
                say(String.format(Lang.get(lang, Lang.MA_HNG_CAST), who));
                say(String.format(Lang.get(lang, Lang.MA_HNG), hero));
                return;
            case 8:
                // only for one paralysed, confused, frozen, blind or sick (0x438b56); the timer is stopped, so
                // one who was also fast stays fast
                if (status != ST_PARALYSED && status != ST_CONFUSED && status != ST_FROZEN && status != ST_BLIND && status != ST_SICK) return;
                say(String.format(Lang.get(lang, Lang.MA_STATUS_CAST), who));
                say(String.format(Lang.get(lang, Lang.MA_STATUS), hero));
                status = ST_NORMAL;
                statusTimer = 0;
                return;
            case 9:
                if (trapX < 0 || trap[trapX][trapY] < 0) return;
                if (landing > clock) goneTrap = new long[]{trapX, trapY, trap[trapX][trapY], landing};
                trap[trapX][trapY] = -1;
                say(String.format(Lang.get(lang, Lang.MA_TRAP), who));
                return;
            case 10:
                m.asleep = false;
                confuse(m, 2 * rr(wit / 4, wit / 2));
                say(String.format(Lang.get(lang, Lang.MA_CONFUSE), m.kind.name[lang]));
                return;
            case 11:
                if (m.hasted) {
                    m.hasted = false;
                    m.timer = 0;
                    say(String.format(Lang.get(lang, Lang.MA_UNHASTE), m.kind.name[lang]));
                } else {
                    m.slowed = true;
                    m.timer = 2 * rr(wit / 4, wit / 2);
                    say(String.format(Lang.get(lang, Lang.MA_SLOW), m.kind.name[lang]));
                }
                return;
            case 12:
                // whoever it holds is let go either way; with no special attack to seal, "Nothing happens!" (0x438ecc)
                if (heldBy == m) heldBy = null;
                if (mateHeldBy == m) mateHeldBy = null;
                if ((m.ability & 0xabfcd3) == 0) {
                    say(Lang.get(lang, Lang.MA_NOTHING));
                    return;
                }
                m.ability &= 0xff54032c;
                say(String.format(Lang.get(lang, Lang.MA_SEAL), m.kind.name[lang]));
                return;
            case 13:
                teleportMonster(m);
                say(String.format(Lang.get(lang, Lang.MA_TELE_OTHER), m.kind.name[lang]));
                return;
            case 14:
                sleepFor(m, rr(wit / 4, wit / 2));
                say(String.format(Lang.get(lang, Lang.MA_SLEEP), m.kind.name[lang]));
                return;
            case 15: {
                // one of the 24 places up to 48 times, then the first unidentified thing in the pack (0x439168, 0x43931a)
                Item.Thing t = null;
                for (int tries = 0; tries < 48 && t == null; tries++) {
                    int slot = rnd(PACK_SIZE);
                    if (slot < pack.size() && unidentified(pack.get(slot))) t = pack.get(slot);
                }
                boolean drawn = t != null;
                for (Item.Thing c : pack) if (t == null && unidentified(c)) t = c;
                if (t == null) return;
                int cat = t.kind.category;
                String before = describe(t);
                // a drawn ring of a kind already known is named without the opening line (0x4391ff)
                boolean knownRing = drawn && cat == Item.RING && kindKnown[t.kind.id];
                if (!knownRing) say(String.format(Lang.get(lang, Lang.MA_ID_CAST), who));
                if (knownRing || cat == Item.WEAPON || cat == Item.ARMOUR || cat == Item.SHIELD) say(String.format(Lang.get(lang, Lang.MA_ID_WAS), before));
                else say(String.format(Lang.get(lang, Lang.MA_ID_IS), before, t.kind.name[lang]));
                identify(t);
                return;
            }
            case 16:
                for (int round = 0; round < 99; round++) {
                    Item.Thing mended = null;
                    for (Item.Thing t : new Item.Thing[]{weapon, armour, shield}) if (t != null && mended == null && rr(0, 70) > t.durability) mended = t;
                    if (mended == null) continue;
                    mended.durability = Math.min(100, mended.durability + wit);
                    say(String.format(Lang.get(lang, Lang.MA_REPAIR), who, mended.kind.name[lang]));
                    return;
                }
                return;
            case 17:
                for (Item.Thing t : pack) {
                    if (t.known && t.cursed) {
                        t.cursed = false;
                        say(String.format(Lang.get(lang, Lang.MA_UNCURSE), who, t.kind.name[lang]));
                        return;
                    }
                }
                return;
            case 18:
                teleportMate();
                say(String.format(Lang.get(lang, Lang.MA_TELE_SELF), who));
                return;
            default:
                // enchant: a plus can be raised as far as the companion's own level
                for (int round = 0; round < 99; round++) {
                    Item.Thing raised = null;
                    for (Item.Thing t : new Item.Thing[]{weapon, armour, shield}) if (t != null && raised == null && rr(0, mate.level) > t.plus) raised = t;
                    if (raised == null) continue;
                    raised.plus++;
                    say(String.format(Lang.get(lang, Lang.MA_ENCHANT), who, raised.kind.name[lang]));
                    return;
                }
        }
    }

    /**
     * The companion's own teleport is the one everybody uses (0x43ef90): to a free tile of another room with
     * nothing lying on it, and out of a flytrap's hold.
     */
    private void teleportMate() {
        for (int tries = 0; tries < 400 && map.roomCount() > 0; tries++) {
            int[] room = map.room(rnd(map.roomCount()));
            if (squire.x >= room[0] && squire.x < room[0] + room[2] && squire.y >= room[1] && squire.y < room[1] + room[3]) continue;
            int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
            if (!freeFor(null, x, y) || itemAt(x, y)) continue;
            squire.x = squire.fromX = x;
            squire.y = squire.fromY = y;
            mateHeldBy = null;
            return;
        }
        for (int tries = 0; tries < 2000; tries++) {
            int x = rnd.nextInt(Dungeon.SIZE), y = rnd.nextInt(Dungeon.SIZE);
            if (!freeFor(null, x, y)) continue;
            squire.x = squire.fromX = x;
            squire.y = squire.fromY = y;
            return;
        }
    }

    /**
     * Experience for a defeated monster (0x401000): whoever struck the blow
     * gets it all and the other a quarter plus one, while both are alive.
     */
    private void shareExp(int points, boolean byMate) {
        if (doubleExp) points *= 2;
        boolean both = squireAlive();
        int mine = byMate ? points / 4 + 1 : points, theirs = byMate ? points : points / 4 + 1;
        exp += mine;
        while (level < MAX_LEVEL && exp >= EXP_FOR[level]) levelUp();
        if (!both) return;
        mate.exp += theirs;
        mateGrows();
    }

    /** The companion's levels for the experience it has. */
    private void mateGrows() {
        while (mate.level < Companion.MAX_LEVEL && mate.exp >= EXP_FOR[mate.level]) {
            mate.level++;
            int more = rr((mate.level + 3) / 5, mate.level / 3 + 2);
            mate.maxHp += more;
            squire.hp += more;
            if (mate.maxHp > MAX_HP) mate.maxHp = squire.hp = MAX_HP;
            squire.maxHp = mate.maxHp;
            if (mate.level < 8) mate.bagSize = mate.level;
            say(String.format(Lang.get(lang, Lang.MATE_LEVEL), mateName(), mate.level));
            if (mate.level == 2 && mate.decideForm()) say(String.format(Lang.get(lang, Lang.MATE_FORM), mateName()));
            int bit = mate.learnedAt(mate.level);
            if (bit != 0) {
                mate.abilities |= bit;
                say(String.format(Lang.get(lang, Lang.MATE_LEARNS), mateName(), Lang.ABILITIES[lang][Companion.abilityIndex(bit)]));
            }
        }
    }

    /** Hand the companion something from the pack (0x41edc0): it drinks a potion, eats food, and swallows anything else for keeping. */
    public void give(int index) {
        if (index < 0 || index >= pack.size() || busy() || !squireAlive()) return;
        handOver(index);
    }

    /** The same once it is settled that the thing goes to the companion: by hand, or thrown to it (0x41f106). */
    private void handOver(int index) {
        Item.Thing it = pack.get(index);
        if (worn(it)) {
            say(Lang.get(lang, Lang.REMOVE_FIRST));
            return;
        }
        String who = mateName(), what = describe(it);
        int cat = it.kind.category;
        if (cat == Item.FOOD) {
            mate.loyalty = Math.min(1000, mate.loyalty + 300);
            mate.ch = 100;
            say(String.format(Lang.get(lang, Lang.MATE_EATS), who, what));
            if (--it.count <= 0) pack.remove(it);
        } else if (cat == Item.POTION) {
            int potion = it.kind.id - Item.FIRST_POTION;
            boolean spoke = mateDrinks(potion);
            // the kinds that work on the hero alone, and the seventeenth, are not learnt this way (0x43cd66,
            // 0x43cd8f, 0x43d027, 0x43d21b)
            if (potion != 8 && potion != 9 && potion != 13 && potion != 16) potionKnown[potion] = true;
            // where the port keeps the effect the original's own line was said; otherwise only that it drank
            if (!spoke) say(String.format(Lang.get(lang, Lang.MATE_DRINKS), who, it.kind.name[lang]));
            if (--it.count <= 0) pack.remove(it);
        } else if (mate.bag.size() >= mate.bagSize) {
            say(String.format(Lang.get(lang, Lang.MATE_FULL), who));
            return;
        } else {
            pack.remove(it);
            mate.bag.add(it);
            say(String.format(Lang.get(lang, Lang.MATE_SWALLOWS), who, what));
        }
        invSelected = -1;
        passTurn();
    }

    /**
     * A potion's effect on the companion and what it does to its loyalty (0x43c1d0 with the companion drinking,
     * the adds to 0x48b8ec). The restore potion would add 100 when it brought ATK back, but the companion's ATK
     * only then; blindness, haste, the seventeenth and the tireless potion change no loyalty. Its states are the
     * hero's own, on its own flags and timer.
     */
    private boolean mateDrinks(int kind) {
        int[] loyal = {100, 0, 40, 80, -100, 100, 0, -80, 0, 0, -100, 20, 0, 0, 0, 0, 0, 0};
        mate.loyalty = Math.max(0, Math.min(1000, mate.loyalty + loyal[kind]));
        String who = mateName();
        int wit = mate.intl();
        switch (kind) {
            case 0:
                // a point of its own ATK, and the most it has been follows it up, to 99 (0x43c24f)
                mate.atkOwn++;
                if (mate.atkOwn > mate.atkTop) {
                    mate.atkTop = mate.atkOwn;
                    if (mate.atkTop > 99) mate.atkOwn = mate.atkTop = 99;
                }
                sayOf(Lang.P_POWER, who);
                sayOf(Lang.P_ATK_UP, who);
                return true;
            case 1:
                // its ATK back to the most it has been; this is the one time the potion pleases it (0x43c394..0x43c412)
                sayOf(Lang.P_HOT, who);
                if (mate.atkOwn != mate.atkTop) {
                    mate.atkOwn = mate.atkTop;
                    sayOf(Lang.P_ATK_BACK, who);
                    mate.loyalty = Math.min(1000, mate.loyalty + 100);
                }
                return true;
            case 4:
                // a point of its own ATK, never under 1 (0x43c8f9, 0x43c978)
                mate.atkOwn = Math.max(1, mate.atkOwn - 1);
                sayOf(Lang.P_HEAVY, who);
                sayOf(Lang.P_ATK_DOWN, who);
                return true;
            case 6:
                mate.put(Companion.BLIND, rr(0, 10) + 15);
                sayOf(Lang.P_BLIND, who);
                return true;
            case 12:
                mate.put(Companion.FAST, 2 * rr(5, wit / 5 + 5));
                sayOf(Lang.P_FAST, who);
                return true;
            case 14:
                mate.put(Companion.UNSEEN, 2 * rr(6, wit / 5 + 6));
                sayOf(Lang.P_CLEAR, who);
                return true;
            case 2:
            case 3: {
                int amount = Math.min(mate.intl() + 2, squire.maxHp - squire.hp);
                squire.hp += amount;
                boolean spoke = amount != 0 || kind == 2;
                if (amount != 0) say(String.format(Lang.POTION_OF[Lang.P_HP][lang], who, amount));
                else if (kind == 2) sayOf(Lang.P_HP_FEEL, who);
                if ((mate.flags & Companion.BLIND) != 0) {
                    // it cures blindness and stops the timer, as for the hero (0x43c4b6)
                    mate.flags &= ~Companion.BLIND;
                    mate.timer = 0;
                    sayOf(Lang.P_EYES, who);
                    spoke = true;
                }
                if (kind == 3) {
                    // then a point of HP and of maximum (0x43c6c5)
                    if (mate.maxHp < MAX_HP) {
                        mate.maxHp++;
                        sayOf(Lang.P_MAXHP, who);
                        spoke = true;
                    }
                    squire.maxHp = mate.maxHp;
                    squire.hp = Math.min(MAX_HP, squire.hp + 1);
                }
                return spoke;
            }
            case 5:
                if (mate.level < Companion.MAX_LEVEL) {
                    sayOf(Lang.P_LEVEL, who);
                    mate.exp = EXP_FOR[mate.level] - 1;
                    int before = exp;
                    shareExp(1, true);
                    exp = before;
                    return true;
                }
                return false;
            case 7:
                mate.put(Companion.PARALYSED, 4);
                return false;
            case 10:
                // the turns are added to whatever the timer held (0x43cea4)
                mate.put(Companion.CONFUSED, mate.timer + mate.intl() / 2);
                sayOf(Lang.P_CONF, who);
                return true;
            case 11:
                mate.ch = 100;
                sayOf(Lang.P_TASTY, who);
                return true;
            case 17:
                mate.ch = 100;
                mate.put(Companion.TIRELESS, wit / 2 + 4);
                sayOf(Lang.P_TIRELESS, who);
                return true;
            default:
                return false;
        }
    }

    /** Loyalty, once a turn (0x4374c0): it likes to be a step or two from the hero, unhurt and rested. */
    private void mateUpkeep() {
        if (!squireAlive()) return;
        int d = Math.abs(px - squire.x) + Math.abs(py - squire.y);
        int l = mate.loyalty + (d == 1 || d == 2 ? 2 : -(d + d / 4));
        // any of the timed states costs it (0x437520, mask 0x2038077)
        if ((mate.flags & Companion.TIMED) != 0) l -= 20;
        int r = squire.hp / Math.max(1, squire.maxHp / 10);
        if (r < 10) l += 4 * r - 40;
        l -= (100 - mate.ch) / 8;
        mate.loyalty = Math.max(0, Math.min(1000, l));
        // rest comes back as the hero's does (0x4320e0, run for the companion at 0x432ac9): a point of HP every
        // 20 - level / 3 - level turns (at least 1), a point of CH every 5, and none of it while the hero starves
        if (hng != 0) {
            if (mateHpIn <= 0) {
                if (squire.hp < squire.maxHp) squire.hp++;
                mateHpIn = Math.max(1, 20 - mate.level / 3 - mate.level);
            }
            if (mateChIn <= 0) {
                if (mate.ch < 100) mate.ch++;
                mateChIn = 5;
            }
            mateHpIn--;
            mateChIn--;
        }
        // its one timer (0x431ed1, run for the companion at 0x432ac9): at 0 each state says it is over and all end
        if (mate.timer > 0 && --mate.timer == 0) {
            String who = mateName();
            int f = mate.flags;
            if ((f & (Companion.PARALYSED | Companion.FROZEN)) != 0) say(said(Lang.OFF_MOVE, who));
            if ((f & Companion.CONFUSED) != 0) say(said(Lang.OFF_CLEAR, who));
            if ((f & Companion.ASLEEP) != 0) say(said(Lang.OFF_WAKE, who));
            if ((f & Companion.FAST) != 0) say(said(Lang.OFF_SPEED, who));
            if ((f & Companion.BLIND) != 0) say(said(Lang.OFF_SEE, who));
            if ((f & Companion.UNSEEN) != 0) say(said(Lang.OFF_SHOWN, who));
            if ((f & Companion.TIRELESS) != 0) say(said(Lang.OFF_TIRED, who));
            mate.flags = 0;
        }
    }

    /** The same for the adventurer on the floor (0x432b7b), the shopkeeper included. */
    private void npcRests() {
        // the one timer runs every state out together (0x431ed1); a state left with the timer at 0 stays
        if (npcDazed > 0 && --npcDazed == 0) {
            // each state that ends says so (0x431ee7..0x431f96)
            if (npc != null && npc.dyingAt < 0 && npcType >= 0) {
                if (npcStill) say(said(npcSleeping ? Lang.OFF_WAKE : Lang.OFF_MOVE, npcName()));
                if (npcDazedTurns) say(said(Lang.OFF_CLEAR, npcName()));
                if (npcSpeed != 0) say(said(Lang.OFF_SPEED, npcName()));
            }
            npcStill = npcDazedTurns = npcSleeping = false;
            npcSpeed = 0;
        }
        if (npc == null || npc.dyingAt >= 0 || hng == 0) return;
        if (npcHpIn <= 0) {
            if (npc.hp < npc.maxHp) npc.hp++;
            npcHpIn = Math.max(1, 20 - npcLevel / 3 - npcLevel);
        }
        if (npcChIn <= 0) {
            if (npcCh < 100) npcCh++;
            npcChIn = 5;
        }
        npcHpIn--;
        npcChIn--;
    }

    private int rnd(int n) { return n <= 0 ? 0 : rnd.nextInt(32768) % n; }

    private boolean helpless() { return status == ST_PARALYSED || status == ST_FROZEN || status == ST_ASLEEP; }

    private static boolean beside(int ax, int ay, int bx, int by) {
        return Math.max(Math.abs(ax - bx), Math.abs(ay - by)) == 1;
    }

    private boolean freeFor(Monster m, int x, int y) {
        return map.walkable(x, y) && !(x == px && y == py) && monsterAt(x, y) == null && !squireAt(x, y) && !npcAt(x, y);
    }

    /**
     * The monsters' turn, after the original's planner (0x426090; notes in
     * docs/monsters/monster_behaviour.md). Sleepers may wake; the awake
     * attack whoever is beside them or come for the hero from anywhere on
     * the floor.
     */
    private void monstersAct() {
        // a hasted hero gets a turn to themselves while the timer is odd (0x408476)
        if (hasteSkip) return;
        blowCursor = clock;
        npcAct();
        if (state != DUNGEON) return;
        squireAct();
        if ((mate.flags & Companion.FAST) != 0 && squireAlive()) {
            // haste buys it exactly one more action and is gone, as for a monster (0x40fb70 clears the flag)
            mate.flags &= ~Companion.FAST;
            squireAct();
        }
        // every monster plans (0x426090), then the Phantoms blink (0x40fae0), then all step at once (0x4184e0),
        // then the blows land one at a time (0x40fc60); a hasted monster's extra action comes after (0x40fb40)
        List<Monster> again = new ArrayList<>();
        List<Monster> acting = new ArrayList<>();
        for (Monster m : monsters) {
            if (m.dyingAt >= 0) continue;
            int goes = 1;
            if (m.hasted) {
                // the haste staff buys exactly one extra action (0x40fb40 clears the flag)
                m.hasted = false;
                goes = 2;
            }
            if (m.slowed && m.timer % 2 == 0) {
                // slowed: no action on an even timer, which the skip makes odd (0x4261b9)
                m.tick();
                goes--;
            }
            if (goes > 0) acting.add(m);
            if (goes > 1) again.add(m);
        }
        if (!monstersRound(acting, again)) return;
        if (state == DUNGEON) mateStrikeNow();
        if (state == DUNGEON) mateCastNow();
        if (blowCursor > clock) blowsUntil = Math.max(blowsUntil, blowCursor);
    }

    /** A blow the planner chose, carried out once everyone has stepped: 0 a blow beside it, 1 at range, 2 a Phantom's blink. */
    private static final class PlannedBlow {
        final Monster m;
        final int kind, who;
        final boolean special;

        PlannedBlow(Monster m, int kind, int who, boolean special) {
            this.m = m;
            this.kind = kind;
            this.who = who;
            this.special = special;
        }
    }

    /** True while the monsters' planner runs: steps are only marked, and blows wait. */
    private boolean planning, secondPass;
    private List<PlannedBlow> plannedBlows = new ArrayList<>();

    /**
     * The monsters' turn: the planner's first pass for every monster that acts, its second for the hasted ones
     * from the cell their first step will leave them on (0x426090, actions +8 and +9); then the blinks, the steps
     * all together and the blows; then the hasted monsters' second actions (0x40fb40). False when the floor was left.
     */
    private boolean monstersRound(List<Monster> acting, List<Monster> again) {
        for (Monster m : monsters) m.planX = m.plan2X = -1;
        List<PlannedBlow> blows = new ArrayList<>(), blows2 = new ArrayList<>();
        planning = true;
        try {
            plannedBlows = blows;
            for (Monster m : acting) if (m.dyingAt < 0 && monsters.contains(m)) monsterTurn(m);
            secondPass = true;
            plannedBlows = blows2;
            for (Monster m : again) {
                if (m.dyingAt >= 0 || !monsters.contains(m)) continue;
                int ox = m.x, oy = m.y;
                if (m.planX >= 0) {
                    m.x = m.planX;
                    m.y = m.planY;
                }
                try {
                    monsterTurn(m);
                } finally {
                    m.x = ox;
                    m.y = oy;
                }
            }
        } finally {
            planning = secondPass = false;
            plannedBlows = new ArrayList<>();
        }
        if (!playOut(blows, false)) return false;
        if (again.isEmpty() || heroHp <= 0) return true;
        return playOut(blows2, true);
    }

    /** Carry out one set of plans: blinks, then every step at once, then the blows one at a time. */
    private boolean playOut(List<PlannedBlow> blows, boolean second) {
        for (PlannedBlow b : blows) if (b.kind == 2 && monsters.contains(b.m)) blink(b.m);
        for (Monster m : new ArrayList<>(monsters)) {
            int nx = second ? m.plan2X : m.planX, ny = second ? m.plan2Y : m.planY, step = second ? m.plan2Step : m.planStep;
            if (nx < 0) continue;
            if (second) m.plan2X = -1;
            else m.planX = -1;
            if (m.dyingAt >= 0) continue;
            // the second step is taken as planned, unless someone has come to stand there since
            if (second && !freeFor(m, nx, ny)) continue;
            m.fromX = m.x;
            m.fromY = m.y;
            m.x = nx;
            m.y = ny;
            m.facing = step;
            m.movedAt = clock;
            itemEater(m);
        }
        for (PlannedBlow b : blows) {
            if (b.kind == 2 || b.m.dyingAt >= 0 || !monsters.contains(b.m)) continue;
            hurtBy = b.m == npc ? 300 : b.m.kind.number;
            if (b.kind == 0) {
                int tx = b.who == 1 ? px : b.who == 2 && squire != null ? squire.x : npc != null ? npc.x : -9;
                int ty = b.who == 1 ? py : b.who == 2 && squire != null ? squire.y : npc != null ? npc.y : -9;
                // whoever it meant to strike must still be there to be struck
                boolean there = (b.who == 1 || (b.who == 2 && squire != null && squire.dyingAt < 0)
                        || (b.who == 3 && npc != null && npc.dyingAt < 0)) && beside(b.m.x, b.m.y, tx, ty);
                if (there) strike(b.m, b.who, b.special);
            } else {
                rangedBlow(b.m, b.who);
            }
            if (state != DUNGEON) return false;
            if (heroHp <= 0) break;
        }
        return state == DUNGEON;
    }

    /**
     * Whether a monster may step onto a cell as the planner's grid has it (0x4866a4): walls, people, and the
     * monsters where they will be after the steps already planned this turn. Outside the planner, the map.
     */
    private int gridOccupant(int x, int y) {
        if (!planning) return occupant(x, y);
        if (!map.walkable(x, y)) return 1;
        for (Monster o : monsters) {
            if (o.dyingAt >= 0) continue;
            int ox = o.plan2X >= 0 ? o.plan2X : o.planX >= 0 ? o.planX : o.x, oy = o.plan2X >= 0 ? o.plan2Y : o.planX >= 0 ? o.planY : o.y;
            if (ox == x && oy == y) return 3;
        }
        if ((x == px && y == py) || squireAt(x, y) || npcAt(x, y)) return 2;
        return 0;
    }

    /** The direction the companion meant to strike this turn, or -1: its blow lands after the monsters have moved. */
    private int mateStrikeDir = -1;

    private void mateStrikeLater(Monster m) {
        mateStrikeDir = directionTo(Integer.signum(m.x - squire.x), Integer.signum(m.y - squire.y));
    }

    private Monster mateNeighbour(int d) { return monsterAt(squire.x + Dungeon.DX[d], squire.y + Dungeon.DY[d]); }

    /**
     * The companion's blow once the monsters have moved (0x41b940): aimed again, the planned way if a monster
     * is still there, else one step round either side (0x418f20), else at any monster beside it; never at the hero.
     */
    private void mateStrikeNow() {
        int d = mateStrikeDir;
        mateStrikeDir = -1;
        if (d < 0 || !squireAlive()) return;
        if (enemyAt(squire.x + Dungeon.DX[d], squire.y + Dungeon.DY[d], 0)) {
            // an adventurer the planned way is struck without aiming again (0x41b976)
            mateStrikesPerson();
            return;
        }
        int a = d;
        if (mateNeighbour(a) == null) a = (d + 7) % 8;
        if (mateNeighbour(a) == null) a = (d + 1) % 8;
        for (int k = 0; k < 8 && mateNeighbour(a) == null; k++) if (mateNeighbour(k) != null) a = k;
        squire.facing = a;
        int tx = squire.x + Dungeon.DX[a], ty = squire.y + Dungeon.DY[a];
        Monster m = monsterAt(tx, ty);
        if (m == null && enemyAt(squire.x, squire.y, 1)) {
            mateStrikesPerson();
            return;
        }
        if ((tx == px && ty == py) || m == null) return;
        mateStrikes(m);
    }

    private void monsterTurn(Monster m) {
        hurtBy = m == npc ? 300 : m.kind.number;
        if (m.timedSleep) {
            // put to sleep: the timer runs down and it wakes at 0; no noise wakes it (0x4262f3)
            m.tick();
            if (m.timerOut()) m.timedSleep = false;
            return;
        }
        if (m.asleep) {
            // one a hold or sleep scroll has left deaf to noise only a blow wakes (bit 0x10, 0x42631c)
            if (m.deaf) return;
            // Noise may wake it (0x426324): easier with someone right beside it; the
            // ice monster and the two big dragons sleep far deeper.
            boolean deep = m.kind.number == 3 || m.kind.number == 8 || m.kind.number == 0x26;
            // "near" is anyone at all on a tile beside it, an adventurer too (0x426b00)
            boolean near = beside(m.x, m.y, px, py) || (squire != null && squire.dyingAt < 0 && beside(m.x, m.y, squire.x, squire.y))
                    || (npc != null && npc.dyingAt < 0 && beside(m.x, m.y, npc.x, npc.y));
            int limit = near ? (deep ? 5 : 80) : deep ? 20 : 60;
            // a thief is quieter still (0x42634d, 0x4263be)
            if (heroClass == THIEF) limit = near || Math.abs(m.x - px) <= 4 || Math.abs(m.y - py) <= 4 ? limit / 5 : limit / 10;
            if (!near && wearing(49) > 0) limit = 5;
            if (rr(0, Math.max(0, 5 * (heroAgl() + luckNow() + 20) - m.eva)) < limit) m.asleep = false;
            return;
        }
        if (m.held) {
            // held by the hold-monster scroll: the timer still runs, nothing else happens
            tickTimer(m);
            return;
        }
        if (m.confused || m.numb) {
            // confused or numb, the action goes to the random walk (0x4264d5: flags 0x10000200)
            tickTimer(m);
            if (m.confused || m.numb) {
                randomWalk(m);
                return;
            }
        } else {
            tickTimer(m);
        }
        // the ones that keep their distance (movement word bit 4: the Emu, the Imp, a thief that has stolen)
        // move instead of attacking on one turn in two. The draw is made for every monster, and the bit is read
        // from the movement word at +0x3c (0x4264e0, 0x4264f0), not from the ability word, whose bit 4 has no reader.
        if (rnd(2) != 0 && (m.moveWord & 0x4) != 0) {
            chooseMove(m);
            return;
        }
        boolean blinker = (m.ability & 0x80000000) != 0;
        if (blinker && rnd(5) == 0) {
            blinkLater(m);
            return;
        }
        int who = adjacentTarget(m);
        if (who != 0) {
            m.disguised = false;
            if (blinker && rnd(5) == 0) {
                blinkLater(m);
                return;
            }
            if (m.erratic() && rr(0, 100) < 70) return;
            boolean special = rr(0, 3) != 0 && (m.ability & 0xabfcd3) != 0 && !m.recharging;
            if (planning) plannedBlows.add(new PlannedBlow(m, 0, who, special));
            else strike(m, who, special);
            return;
        }
        if ((m.ability & 0x8010c0) != 0 && !m.recharging) {
            int t = rangedTarget(m);
            if (t != 0 && !((m.ability & 0x1000) != 0 && t == 1 && status == ST_FROZEN)) {
                if (planning) plannedBlows.add(new PlannedBlow(m, 1, t, true));
                else rangedBlow(m, t);
                return;
            }
        }
        chooseMove(m);
    }

    private void blinkLater(Monster m) {
        if (planning) plannedBlows.add(new PlannedBlow(m, 2, 0, false));
        else blink(m);
    }

    /** A breath or spell at whoever rangedTarget found (0x40d740). */
    private void rangedBlow(Monster m, int t) {
        if (t == 2 && (squire == null || squire.dyingAt >= 0)) return;
        if (t == 3 && (npc == null || npc.dyingAt >= 0)) return;
        int tx = t == 1 ? px : t == 2 ? squire.x : npc.x, ty = t == 1 ? py : t == 2 ? squire.y : npc.y;
        int dir = directionTo(Integer.signum(tx - m.x), Integer.signum(ty - m.y));
        if (dir >= 0) m.facing = dir;
        startBlow(m);
        thunderPictures(m, tx, ty);
        if (breathFlies(m) && (m.ability & 0x801000) != 0) {
            // eight frames gathering, then the breath flies two frames a tile from its mouth (0x40d740)
            long fly = m.attackedAt + 8 * FRAME_MS;
            int dist = Math.max(Math.abs(tx - m.x), Math.abs(ty - m.y));
            landing = fly + 2L * dist * FRAME_MS;
            // the glow while it gathers grows (0x40d7c1: radius 11 - (6-k)/2, level min((8-k)/2, 3) + 2),
            // then the shot carries a bright light, flares where it lands and glows through the hurt frames
            for (int k = 0; k < 8; k++) {
                int r = k < 7 ? 11 - (6 - k) / 2 : 12, lv = k < 7 ? Math.min((8 - k) / 2, 3) + 2 : 1;
                flash(m.x, m.y, r, lv, m.attackedAt + k * FRAME_MS, m.attackedAt + (k + 1) * FRAME_MS);
            }
            for (int k = 0; k < 2 * dist; k++) {
                float f = (k + 0.5f) / (2 * dist);
                flash(m.x + (tx - m.x) * f, m.y + (ty - m.y) * f, 12, 1, fly + k * FRAME_MS, fly + (k + 1) * FRAME_MS);
            }
            flash(tx, ty, 14, 0, landing, landing + FRAME_MS);
            flash(tx, ty, 12, 1, landing + FRAME_MS, landing + REACT_MS);
            if (m.kind.sheet.count() >= 352) {
                shots.add(new Shot(2, m.x, m.y, tx, ty, fly, landing, m.facing, m.kind.sheet, 320,
                        m.kind.number == 8 ? 1f : m.kind.number == 0x2b ? 3f : 3.5f, 38));
            }
        }
        specialAttack(m, t);
        endBlow();
    }

    /** A monster's blow at the hero (1), the companion (2) or an adventurer (3) beside it. */
    private void strike(Monster m, int who, boolean special) {
        int tx = who == 1 ? px : who == 2 ? squire.x : npc.x, ty = who == 1 ? py : who == 2 ? squire.y : npc.y;
        int dir = directionTo(tx - m.x, ty - m.y);
        if (dir >= 0) m.facing = dir;
        startBlow(m);
        if (special) thunderPictures(m, tx, ty);
        if (who == 3 && special && (m.ability & 0x8100c0) != 0) specialAttack(m, 3);
        else if (who == 3) monsterHitsAdventurer(m);
        else if (special) specialAttack(m, who);
        else ordinaryAttack(m, who == 1);
        endBlow();
    }

    private Scene beforeBlow;

    private void startBlow(Monster m) {
        beforeBlow = scene();
        long start = Math.max(clock, blowCursor);
        m.attackedAt = start;
        landing = start + SWING_MS;
        landed = false;
        monsterCritical = false;
        blowSaying = true;
    }

    /** The next monster starts once this one's swing, and any hurt frames it caused, have played. */
    private void endBlow() {
        if (beforeBlow != null) unveil(beforeBlow, landing);
        beforeBlow = null;
        blowCursor = landing + (landed ? REACT_MS : 0);
        landing = -1;
        blowSaying = false;
    }

    /** The sound a monster's blow makes as it shows (0x40ffce): se42 for a critical, else 0x41d0e0 by the damage. */
    private void blowSound(int damage) {
        soundWhen(damage > 0 && monsterCritical ? "hit_hard" : damage < 0 ? "miss" : damage == 0 ? "no_damage" : "hurt", at());
    }

    /** Who a monster beside someone goes for (0x426b60): 0 nobody, 1 the hero, 2 the companion. */
    private int adjacentTarget(Monster m) {
        boolean hero = status != ST_INVISIBLE && beside(m.x, m.y, px, py);
        // nobody strikes one that cannot be seen (0x426cae tests 0x8000 on whoever it is)
        boolean mate = squire != null && squire.dyingAt < 0 && (this.mate.flags & Companion.UNSEEN) == 0 && beside(m.x, m.y, squire.x, squire.y);
        boolean other = npc != null && npc.dyingAt < 0 && npcType != KEEPER && beside(m.x, m.y, npc.x, npc.y);
        int[] who = new int[3];
        int count = 0;
        if (hero) who[count++] = 1;
        if (mate) who[count++] = 2;
        if (other) who[count++] = 3;
        if (count == 0) return 0;
        int pick = who[rnd(count)];
        if (pick != 2) return pick;
        // the companion is only attacked now and then, and not by a monster that is nearly dead
        if (rnd(5) == 0 && m.hp >= m.kind.hp / 10) return 2;
        return count == 2 && hero ? 1 : 0;
    }

    /** A monster's blow at the adventurer on the floor; one that falls this way is not held against the hero. */
    private void monsterHitsAdventurer(Monster m) {
        int damage = monsterBlow(m, npcDef, npcAgl, LUCK, npc.facing, npc.x, npc.y, 0, 0, false, 0, false, -1, -1, false);
        blowSound(damage);
        if (damage < 0) return;
        landed = true;
        npc.hp -= damage;
        pop(npc.x, npc.y, damage, false, true, at());
        npc.hurtAt = at();
        if (npc.hp > 0) return;
        npc.dyingAt = at();
        soundWhen(npcType == FEI ? "cry_fei" : "cry", at() + REACT_MS);
        npcFalls();
        // an escort lost on the way is held against the hero a little
        if (npcEscort) people[npcType].liking -= people[npcType].liking / 3;
        npcEscort = false;
    }

    /**
     * Whom a breath or spell can reach (0x425de0): the hero, then the
     * companion, then the adventurer on the floor, the first in a straight
     * or diagonal line with nothing in between. One in any of the states
     * 0x2038077 is passed over: the hero in any timed state but haste and
     * the leg trap, the companion asleep, frozen or confused. 0 nobody,
     * 1 the hero, 2 the companion, 3 the adventurer.
     */
    private int rangedTarget(Monster m) {
        int reach = m.kind.number == 3 || m.kind.number == 0x1d ? 5 : 7;
        // nobody in one of the states that replace one another is shot at (0x425e7b, mask 0x2038077)
        if (status == ST_NORMAL && clearLine(m, px, py, reach)) return 1;
        if (squire != null && squire.dyingAt < 0 && (mate.flags & Companion.TIMED) == 0
                && clearLine(m, squire.x, squire.y, reach)) return 2;
        if (npc != null && npc.dyingAt < 0 && npcType != KEEPER && clearLine(m, npc.x, npc.y, reach)) return 3;
        return 0;
    }

    /**
     * The clear-line test of 0x425de0: the column limit is the reach, the
     * row and diagonal limits the literal 7. The diagonal walk always starts
     * at the smaller x and y and steps both up (0x425ff1), so on a NE-SW
     * diagonal it tests the cells of the other one, as in the original.
     */
    private boolean clearLine(Monster m, int tx, int ty, int reach) {
        int dx = tx - m.x, dy = ty - m.y;
        boolean ok = (dx == 0 && Math.abs(dy) < reach) || (dy == 0 && Math.abs(dx) < 7) || (Math.abs(dx) == Math.abs(dy) && Math.abs(dx) < 7);
        if (!ok || (dx == 0 && dy == 0)) return false;
        if (dx != 0 && dy != 0) {
            int x0 = Math.min(m.x, tx), y0 = Math.min(m.y, ty), x1 = Math.max(m.x, tx);
            for (int x = x0 + 1, y = y0 + 1; x < x1; x++, y++) if (lineBlocked(x, y)) return false;
            return true;
        }
        int sx = Integer.signum(dx), sy = Integer.signum(dy);
        for (int x = m.x + sx, y = m.y + sy; x != tx || y != ty; x += sx, y += sy) if (lineBlocked(x, y)) return false;
        return true;
    }

    /** A cell a breath or spell cannot pass: a wall or object, a monster or a character. */
    private boolean lineBlocked(int x, int y) {
        return !map.walkable(x, y) || map.decor[x][y] != 0 || monsterAt(x, y) != null || squireAt(x, y)
                || (x == px && y == py) || npcAt(x, y);
    }

    /** An ordinary blow at the hero or the companion (0x402cbe). */
    private void ordinaryAttack(Monster m, boolean atHero) {
        String name = m.kind.name[lang];
        if (!atHero) {
            // its defence with the stance counted (0x402761): more careful with the slider high, safer at the hero's side
            // (0x402761, byte sums): half its DEF again when told to defend, then 2 less the x gap plus the y gap
            // to the hero (as compiled), then the stance; under floor + 2, or from 128 up, it is floor + 2
            int guard = mate.def();
            if (mate.order == 1) guard += guard >> 1;
            guard += 2 - Math.abs(px - squire.x) + Math.abs(py - squire.y) + (mate.slider - 44) / 6;
            guard &= 0xff;
            if (guard < floor + 2 || (guard & 0x80) != 0) guard = (floor + 2) & 0xff;
            // told to defend, its AGL counts a fourth time against the chance (0x4026c1); held, asleep or
            // confused it cannot dodge (status 0x257)
            int damage = monsterBlow(m, guard, mate.def(), mate.order == 1 ? mate.agl() : 0, mate.agl(), LUCK, squire.facing,
                    squire.x, squire.y, 0, 0, false, 0,
                    (mate.flags & 0x47) != 0 || mateHeldBy != null, -1, -1, false);
            blowSound(damage);
            if (damage >= 0) {
                landed = true;
                squire.barHp = clock < squire.barUntil ? squire.barHp : squire.hp;
                squire.barUntil = at();
                squire.hp -= damage;
                pop(squire.x, squire.y, damage, false, true, at());
                squire.hurtAt = at();
                if (squire.hp <= 0) {
                    squire.dyingAt = at();
                    mateBeaten(m);
                }
            }
            return;
        }
        boolean easy = helpless() || status == ST_CONFUSED || heldBy != null;
        int damage = dodgeAll ? -1 : monsterBlow(m, heroDef(), heroAgl(), luckNow(), facing, px, py,
                armour == null ? 0 : armour.kind.def + armour.plus, shield == null ? 0 : shield.kind.def + shield.plus,
                weapon != null && weapon.kind.twoHanded(), heroAtk(), easy,
                armour == null ? -1 : armour.element, shield == null ? -1 : shield.element, shield != null && shield.kind.id == 47);
        if (damage < 0) {
            blowSound(-1);
            return;
        }
        if (onForceField()) {
            say(Lang.get(lang, Lang.SCROLL_SAFE));
            return;
        }
        if (monsterCritical) knockBack(m);
        // a blow that lands wears the shield when it comes at the shield side, otherwise the armour (0x4048d0)
        int side = landsOn(facing, m.x - px, m.y - py);
        wear(side >= 1 && side <= 3 && shield != null ? shield : armour, 2);
        if (damage == 0) {
            // a blow that does nothing still shows: the hurt pose and a 0 (0x402dcf sets the flag first)
            blowSound(0);
            landed = true;
            pop(px, py, 0, false, true, at());
            heroHurtAt = at();
            return;
        }
        hurtHero(damage, null);
    }

    /**
     * A critical blow at a hero who has a wall behind them with nothing beyond it (the edge of the floor)
     * knocks them through it (0x410020: the cell behind blocked, cell[0] & 1, and the next one void,
     * cell[9] == 0), and once the monsters have done they fall to the floor below (0x40fd8d, 0x433690).
     * Not while held by a flytrap, and never by the King Dragon. Anywhere else a critical only hurts.
     */
    private void knockBack(Monster m) {
        if (heldBy != null || m.kind.number == 0x2b) return;
        int dx = Dungeon.DX[m.facing], dy = Dungeon.DY[m.facing], nx = px + dx, ny = py + dy;
        boolean wall = nx >= 0 && ny >= 0 && nx < Dungeon.SIZE && ny < Dungeon.SIZE && map.hasTile(nx, ny) && !map.walkable(nx, ny);
        if (!wall || map.hasTile(nx + dx, ny + dy)) return;
        px = nx;
        py = ny;
        knockDX = dx;
        knockDY = dy;
        knockUntil = at();
        fallAt = at() + REACT_MS;
    }

    /** When a knocked-off hero drops to the floor below; -1 for none. */
    private long fallAt = -1;

    private void fallBelow() {
        fallAt = -1;
        sound("trapdoor");
        floor = floorBelow();
        if (!hasBlaze() && floor < SHOP) runDepth = Math.max(runDepth, floor);
        enterFloor();
        save();
        say(Lang.get(lang, Lang.FELL_BELOW));
    }

    private void hurtHero(int damage, String text) {
        long at = at();
        if (neverHurt) damage = 0;
        heroHp -= damage;
        if (at > clock) heroLoss.add(new long[]{at, damage});
        pop(px, py, damage, false, true, at);
        heroHurtAt = at;
        landed = true;
        if (landing >= 0) blowSound(damage);
        else sound("hurt");
        say(text);
        // nothing here wakes a sleeper: a monster's blow, a trap and breath leave the hero asleep; only another
        // character's blow clears the flag (0x4021ae, see npcActOnce)
        if (heroHp <= 0) {
            // the hero falls once the blow, and the hurt frames after it, have been seen
            if (at > clock) dieAt = dieAt >= 0 ? Math.min(dieAt, at + REACT_MS) : at + REACT_MS;
            else die();
        }
    }

    /** True when a monster's attack comes at the hero's shield side (relative directions 0..3). */
    private boolean shieldSide(Monster m) { return landsOn(facing, m.x - px, m.y - py) <= 3; }

    /**
     * A special attack in place of the ordinary one (dispatcher 0x435030;
     * one handler per ability bit). A success sets the monster recharging.
     */
    /** A monster's special attack (0x435030) at the hero (1), the companion (2) or the adventurer (3). */
    private void specialAttack(Monster m, int who) {
        String name = m.kind.name[lang];
        int a = m.ability;
        boolean atHero = who == 1;
        // whoever it is aimed at, a force field under them stops it (0x435056), and so does the HERO's dodge
        // scroll (0x4350af tests the hero's flags, not the victim's); either way the miss sound plays (slot 8)
        int vx = who == 1 ? px : who == 2 && squire != null ? squire.x : npc != null ? npc.x : -1;
        int vy = who == 1 ? py : who == 2 && squire != null ? squire.y : npc != null ? npc.y : -1;
        if (forceFieldAt(vx, vy)) {
            say(Lang.get(lang, Lang.SCROLL_SAFE));
            sound("miss");
            return;
        }
        if (dodgeAll) {
            sound("miss");
            return;
        }
        if (who == 3 && (a & 0x8000c0) == 0) {
            adventurerSpecial(m);
            return;
        }
        boolean done = false, recharge = true;
        int agl = heroAgl();
        if ((a & 0xc0) != 0) {
            // Imp and Demon: thunder on the target's cell, the Demon's also on the four cells around it (0x436810)
            int tx = who == 1 ? px : who == 2 ? squire.x : npc.x, ty = who == 1 ? py : who == 2 ? squire.y : npc.y;
            int power = m.magic();
            boolean cross = (a & 0x80) != 0;
            soundWhen(cross ? "spell_demon" : "spell", m.attackedAt);
            sayAt(String.format(Lang.get(lang, Lang.SPELL), name), m.attackedAt);
            // the target's hurt frames and number first, then each one standing west, north, east and south
            // of it in turn, every one after the last has played (0x410377, 0x4103d4)
            long base = at();
            int shown = 0;
            int[][] order = {{0, 0}, {-1, 0}, {0, -1}, {1, 0}, {0, 1}};
            // As compiled, a tile with an adventurer on it does not change who is struck (0x436956 only tells the
            // hero and the companion apart): the blow falls again on whoever was struck last. That is the
            // adventurer itself only when the spell was aimed at it.
            int last = who;
            for (int i = 0; i < (cross ? 5 : 1); i++) {
                int cx = tx + order[i][0], cy = ty + order[i][1];
                boolean mateThere = squire != null && squire.dyingAt < 0 && squireAt(cx, cy);
                int victim = mateThere ? 2 : px == cx && py == cy ? 1 : npcAt(cx, cy) ? last : 0;
                if (victim == 0 || (victim == 2 && (squire == null || squire.dyingAt >= 0))
                        || (victim == 3 && (npc == null || npc.dyingAt >= 0)) || (victim == 1 && heroHp <= 0)) continue;
                last = victim;
                if (landing >= 0) landing = base + (long) shown * REACT_MS;
                shown++;
                int d = rr(power / 2, power);
                if (victim == 2) {
                    squire.hp -= d + d / 3;
                    landed = true;
                    soundWhen("hurt", at());
                    pop(squire.x, squire.y, d + d / 3, false, true, at());
                    squire.hurtAt = at();
                    if (squire.hp <= 0) {
                        squire.dyingAt = at();
                        mateBeaten(m);
                    }
                } else if (victim == 1) {
                    int r = Item.ELEM[4][armour == null ? 3 : armour.element];
                    d = r == -1 ? d / 3 : r == 1 || r == 2 ? d + d / 3 : r == 3 ? 2 * (d / 3) : d;
                    hurtHero(d, null);
                } else {
                    // an adventurer wears no armour, so it takes the unarmoured third more, as the companion does
                    soundWhen("hurt", at());
                    hurtNpc(d + d / 3);
                }
            }
            // the spell's result is not kept (0x4352ea), so it never starts a recharge and the dispatcher ends
            // as for a failure: with the miss sound
            sound("miss");
            return;
        }
        if ((a & 0x800000) != 0) {
            // dragon breath (0x4358c0)
            boolean king = m.kind.number == 0x2b;
            if (!king && atHero && shield != null && shield.kind.id == 48 && shieldSide(m)) {
                say(Lang.get(lang, Lang.WARDED));
                sound("miss");
                return;
            }
            if (!king && m.recharging) {
                sound("miss");
                return;
            }
            int d = king ? rr(30, 50) : m.kind.number == 3 ? rr(14, 20) : rr(20, 30);
            soundWhen(king ? "breath_king" : "breath", m.attackedAt);
            if (atHero) {
                hurtHero(d, null);   // the original shows no line for the breath, only the number
            } else if (who == 3) {
                hurtNpc(d);
            } else {
                squire.hp -= d;
                landed = true;
                pop(squire.x, squire.y, d, false, true, at());
                squire.hurtAt = at();
                if (squire.hp <= 0) {
                    squire.dyingAt = at();
                    mateBeaten(m);
                }
            }
            m.recharging = true;
            return;
        }
        if (!atHero) {
            mateSpecial(m);
            return;
        }
        if ((a & 0x1) != 0) {
            // Poison Spider (0x435b90)
            if (rr(0, 100) > level && rr(0, 100) > agl) {
                ch = Math.max(0, ch - 20);
                say(Lang.get(lang, Lang.POISON_CH));
                done = true;
            }
        } else if ((a & 0x2) != 0) {
            // Zombie (0x436750): no natural recovery for a while
            if (!m.recharging && rr(0, 100) > level && rr(0, 100) > agl) {
                timed(ST_SICK, 2 * rr(10, 20));
                say(Lang.get(lang, Lang.SICK));
                done = true;
            }
        } else if ((a & 0x10) != 0) {
            // Black Bat (0x435c00)
            if (!m.recharging && rr(0, 100) > level && rr(0, 100) > agl) {
                hng = Math.max(0, hng - 100);
                say(String.format(Lang.get(lang, Lang.HNG_SUCKED), name));
                done = true;
            }
        } else if ((a & 0x400) != 0) {
            // Acid Vapor, Red Jelly: rust (0x435650)
            if (armour != null) {
                int sub = armour.kind.id - 26;
                Item.Thing guard = ring1 != null && ring1.kind.id == 58 ? ring1 : ring2 != null && ring2.kind.id == 58 ? ring2 : null;
                String piece = describe(armour);
                // a kind that cannot rust; one that has been oiled; one already rusted as far as it goes; the ring
                if (sub < 2 || (sub >= 0x0b && sub <= 0x10)) {
                    say(said(Lang.RUST_IMMUNE, piece));
                } else if (armour.rustProof) {
                    say(said(Lang.RUST_PROOFED, piece));
                } else if (armour.plus < 0 && -armour.plus == armour.kind.def) {
                    say(said(Lang.RUST_FLOOR, piece));
                } else if (guard != null) {
                    say(String.format(Lang.get(lang, Lang.RING_BOUNCED), describe(guard)));
                } else if (!m.recharging) {
                    // 96 times in 101 it rusts, with SE08; otherwise a near thing, which still counts (0x4357fa)
                    if (rr(0, 100) <= 95) {
                        armour.plus--;
                        sound("rust");
                        say(Lang.get(lang, Lang.RUSTED));
                    } else {
                        say(Lang.get(lang, Lang.RUST_NEAR));
                    }
                    done = true;
                }
            }
        } else if ((a & 0x800) != 0) {
            // Venus Flytrap: hold (0x4350e6), unless it already holds the companion
            if (heldBy == null && mateHeldBy != m) {
                heldBy = m;
                say(String.format(Lang.get(lang, Lang.CAUGHT), name));
                done = true;
            }
        } else if ((a & 0x1000) != 0) {
            // Ice Monster: freeze (0x4364c0)
            if (status != ST_FROZEN && !m.recharging) {
                sound("ice");
                if (floor + 142 - 4 * agl - heroMaxHp / 2 <= rr(0, 100)) {
                    say(Lang.get(lang, Lang.DODGED));
                } else if (wearing(61) == 0) {
                    timed(ST_FROZEN, 5);
                    say(Lang.get(lang, Lang.FROZEN));
                    done = true;
                } else {
                    say(String.format(Lang.get(lang, Lang.RING_BOUNCED), items.get(61).name[lang]));
                }
            }
        } else if ((a & 0x2000) != 0) {
            // Leprechaun: steals gold and vanishes (0x436090)
            if (rr(0, 100) >= 10 && gold >= 100 && !m.recharging && m.carried == null) {
                int n = Math.min(gold, rr(7 * level + 1, 20 * level + 2));
                gold -= n;
                m.carried = new Item.Thing(items.get(Item.GOLD_ID));
                m.carried.count = n;
                m.carried.known = true;
                sound("stolen");
                say(Lang.get(lang, Lang.GOLD_STOLEN));
                m.moveWord = 0xc;
                teleportMonster(m);
                done = true;
            }
        } else if ((a & 0x4000) != 0) {
            // Nymph: steals an item and vanishes (0x4361b0)
            if (rr(0, 100) >= 10 && !pack.isEmpty()) {
                Item.Thing it = pack.get(rr(0, pack.size() - 1));
                if (!m.recharging && m.carried == null) {
                    done = true;
                    if (!worn(it) && it.kind.category != Item.ELDER_BLAZE) {
                        pack.remove(it);
                        m.carried = it;
                        sound("stolen");
                        say(String.format(Lang.get(lang, Lang.ITEM_STOLEN), describe(it)));
                        m.moveWord = 0xc;
                        teleportMonster(m);
                    } else {
                        // something worn, or the Elder Blaze: a near thing (0x436373)
                        say(Lang.get(lang, Lang.THEFT_NEAR));
                    }
                }
            }
        } else if ((a & 0x8000) != 0) {
            // Rattlesnake: poison lowers attack (0x435a20)
            if (wearing(54) == 0 && !m.recharging && START_ATK[heroClass] + atkMod > 1 && rr(0, 5 * (floor + 20)) > 10 * level) {
                atkMod--;
                say(Lang.get(lang, Lang.ATK_DOWN));
                done = true;
            }
        } else if ((a & 0x10000) != 0) {
            // Vampire: drains maximum HP (0x435cc0)
            if (heroMaxHp >= 4 * level && heroHp >= 10 && rr(0, 100) <= 70 && !m.recharging) {
                rr(1, 3);
                int n = rr(3, 6);
                heroMaxHp -= n;
                done = true;
                hurtHero(n, Lang.get(lang, Lang.MAXHP_DOWN));
                if (state != DUNGEON) return;
            }
        } else if ((a & 0x20000) != 0) {
            // Wraith, Life Stealer: drains a level (0x4363a0). As compiled it tests bit 1 of the monster's STATUS
            // word where the others test the recharge bit: it never waits to recharge, and fails while hasted.
            if (!m.hasted && level > 2 && wearing(61) == 0) {
                exp = EXP_FOR[level - 1] - 1;
                level--;
                int n = rr(2, level / 5 + 2);
                heroMaxHp = Math.max(1, heroMaxHp - n);
                heroHp = Math.max(1, Math.min(heroMaxHp, heroHp - n));
                heroHurtAt = at();
                landed = true;
                say(Lang.get(lang, Lang.LEVEL_DOWN));
                done = true;
            }
        } else if ((a & 0x80000) != 0) {
            // Blood Sucker: drains one ability (0x435d70)
            if (!m.recharging) {
                drainStat();
                done = true;
            }
        } else if ((a & 0x8000000) != 0) {
            // Centaur, Troll, Minotaur, Mimic (0x436660): sixteen draws among weapon, armour and shield; if any
            // was worn the last such is named as worn down. As compiled nothing is taken off it: only the line.
            // (The planner's mask 0xabfcd3 leaves this bit out, so in play these four never choose a special:
            // the routine is there but not reached.)
            Item.Thing hit = null;
            if (!m.recharging) {
                for (int k = 0; k < 16; k++) {
                    int r = rnd(3);
                    Item.Thing t = r == 0 ? weapon : r == 1 ? armour : shield;
                    if (t != null) hit = t;
                }
            }
            if (hit != null) {
                say(String.format(Lang.get(lang, Lang.WEAR_DOWN), hit.kind.name[lang]));
                done = true;
            } else {
                say(Lang.get(lang, Lang.DODGED_IT));
            }
        } else if ((a & 0x200000) != 0) {
            // Medusa, Euryale: the confusing gaze, tried two times in three (0x4353f0)
            if (rr(0, 100) < 66) {
                if (shield != null && shield.kind.id == 46 && shieldSide(m)) {
                    confuse(m, 10);
                    say(String.format(Lang.get(lang, Lang.REFLECTED), name));
                } else if (wearing(61) == 0 && rr(0, 100) < 70 && !m.recharging && status != ST_CONFUSED) {
                    timed(ST_CONFUSED, 6);
                    say(String.format(Lang.get(lang, Lang.GAZE), name));
                    done = true;
                }
            }
        }
        if (done && recharge) m.recharging = true;
        else if (!done) sound("miss");
    }

    private void teleportMonster(Monster m) {
        m.marked = false;
        if (heldBy == m) heldBy = null;
        if (mateHeldBy == m) mateHeldBy = null;
        for (int tries = 0; tries < 2000; tries++) {
            int x = rnd.nextInt(Dungeon.SIZE), y = rnd.nextInt(Dungeon.SIZE);
            if (!freeFor(m, x, y)) continue;
            m.x = m.fromX = x;
            m.y = m.fromY = y;
            return;
        }
    }

    /** The Phantom's and Specter's jump to some other room (0x427420). */
    private void blink(Monster m) {
        if (map.roomCount() == 0) return;
        for (int tries = 0; tries < 200; tries++) {
            int[] room = map.room(rnd(map.roomCount()));
            if (m.x >= room[0] && m.x < room[0] + room[2] && m.y >= room[1] && m.y < room[1] + room[3]) continue;
            int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
            if (!freeFor(m, x, y) || plannedFor(x, y)) continue;
            m.x = m.fromX = x;
            m.y = m.fromY = y;
            return;
        }
    }

    private boolean plannedFor(int x, int y) {
        for (Monster o : monsters) if ((o.planX == x && o.planY == y) || (o.plan2X == x && o.plan2Y == y)) return true;
        return false;
    }

    private boolean moveMonster(Monster m, int step) {
        int nx = m.x + Dungeon.DX[step], ny = m.y + Dungeon.DY[step];
        if (planning) {
            // the planner only marks the step on its grid; everyone steps once all have planned
            if (gridOccupant(nx, ny) != 0) return false;
            if (secondPass) {
                m.plan2X = nx;
                m.plan2Y = ny;
                m.plan2Step = step;
            } else {
                m.planX = nx;
                m.planY = ny;
                m.planStep = step;
            }
            return true;
        }
        // only the cell stepped onto counts (0x4087a0): a monster may pass a wall's corner diagonally
        if (!freeFor(m, nx, ny)) return false;
        m.fromX = m.x;
        m.fromY = m.y;
        m.x = nx;
        m.y = ny;
        m.facing = step;
        m.movedAt = clock;
        itemEater(m);
        return true;
    }

    /**
     * An awake monster's action counts down the shared timer; at exactly 0 its conditions end (0x426431). The
     * timer is a byte and is counted down whether or not any condition is on, so it goes round every 256 actions. The
     * lines for it ("can act normally", "can move", "back to its usual speed") are written into a buffer there
     * and in the random walk (0x42645d..0x4264b4, 0x4259ea..0x425a43) and neither routine ever shows it.
     */
    private void tickTimer(Monster m) {
        m.tick();
        if (m.timer != 0) return;
        m.hasted = m.slowed = m.confused = m.numb = false;
    }

    /** Put to sleep for a while (0x2000008): it stops waking to noise, and the timer restarts. */
    private void sleepFor(Monster m, int t) {
        m.asleep = false;
        m.timedSleep = true;
        m.timer = t;
    }

    /** Confused (0x200), the timer restarted. */
    private void confuse(Monster m, int t) {
        m.confused = true;
        m.timer = t;
    }

    /**
     * A step in a random open direction, or none 15 times in 101 (0x4259a0). It counts the timer down a
     * second time, and at 0 or below the conditions end, so a confused monster stays so half as many turns.
     */
    private void randomWalk(Monster m) {
        if (!m.sleeping()) {
            m.tick();
            if (m.timerOut()) m.hasted = m.slowed = m.confused = m.numb = false;
        }
        if (rr(0, 100) < 15 || m.rooted()) return;
        // one still numb stands where it is (0x425a7f); on the action that ends it, it takes this one random step
        if (m.numb) return;
        int[] open = new int[8];
        int n = 0;
        for (int d = 0; d < 8; d++) {
            if (gridOccupant(m.x + Dungeon.DX[d], m.y + Dungeon.DY[d]) == 0) open[n++] = d;
        }
        if (n > 0) moveMonster(m, open[rnd(n)]);
    }

    // ----- routes: the original's route builder (0x424270), step (0x4250d0) with its detour (0x418580),
    // flight (0x4239d0) and wandering (0x423f20), shared by the monsters and the companion -----

    /** What stands on a cell, as 0x442c20 tells it: 0 nothing, 1 wall, rock or furniture, 2 a character, 3 a monster. */
    private int occupant(int x, int y) {
        if (!map.walkable(x, y)) return 1;
        if (monsterAt(x, y) != null) return 3;
        if ((x == px && y == py) || squireAt(x, y) || npcAt(x, y)) return 2;
        return 0;
    }

    private boolean wallAt(int x, int y) { return !map.walkable(x, y); }

    /** The obvious direction from one cell to another (0x4250d0): straight when a line is shared, else the diagonal; 5 when there already. */
    private static int towards(int x, int y, int wx, int wy) {
        if (x == wx) return y <= wy ? 5 : 1;
        if (y == wy) return x <= wx ? 3 : 7;
        if (y > wy) return x <= wx ? 2 : 0;
        return x <= wx ? 4 : 6;
    }

    /**
     * The way round when the straight step is blocked (0x418580): it looks at
     * the walls beside the blocked direction only, prefers the direction the
     * mover took last (or the one toward its waypoint's region), and slides
     * along the wall. Copied case by case.
     */
    private int detour(int x, int y, int dir, int pref) {
        int b;
        switch (dir) {
            case 0:
                b = 0;
                if (!wallAt(x, y - 1)) b = 1;
                if (!wallAt(x - 1, y)) b += 7;
                if (b == 8) return pref < 3 || pref == 5 ? 7 : 1;
                if (occupant(x + Dungeon.DX[pref], y + Dungeon.DY[pref]) == 0) return pref;
                if (b != 0) return b;
                if (!wallAt(x + 1, y)) b = 3;
                if (!wallAt(x, y + 1)) b += 5;
                if (b != 8) return b;
                return pref == 7 ? 5 : 3;
            case 2:
                b = 0;
                if (!wallAt(x, y - 1)) b = 1;
                if (!wallAt(x + 1, y)) b += 3;
                if (b == 4) return pref < 3 || pref == 5 ? 3 : 1;
                if (occupant(x + Dungeon.DX[pref], y + Dungeon.DY[pref]) == 0) return pref;
                if (b != 0) return b;
                if (!wallAt(x - 1, y)) b = 7;
                if (!wallAt(x, y + 1)) b += 5;
                if (b != 12) return b;
                return pref == 3 ? 5 : 7;
            case 4:
                b = 0;
                if (!wallAt(x + 1, y)) b = 3;
                if (!wallAt(x, y + 1)) b += 5;
                if (b == 8) return (pref > 1 && pref < 5) || pref == 7 ? 5 : 3;
                if (occupant(x + Dungeon.DX[pref], y + Dungeon.DY[pref]) == 0) return pref;
                if (b != 0) return b;
                if (!wallAt(x, y - 1)) b = 1;
                if (!wallAt(x - 1, y)) b += 7;
                if (b != 8) return b;
                return pref == 5 ? 7 : 1;
            case 6:
                b = 0;
                if (!wallAt(x - 1, y)) b = 7;
                if (!wallAt(x, y + 1)) b += 5;
                if (b == 12) return pref > 1 && pref < 5 ? 5 : 7;
                if (occupant(x + Dungeon.DX[pref], y + Dungeon.DY[pref]) == 0) return pref;
                if (b != 0) return b;
                if (!wallAt(x, y - 1)) b = 1;
                if (!wallAt(x + 1, y)) b += 3;
                if (b != 4) return b;
                return pref == 5 ? 3 : 1;
            case 1:
                if (!wallAt(x - 1, y - 1) && pref != 4) return 0;
                if (!wallAt(x + 1, y - 1) && pref != 6) return 2;
                if (!wallAt(x - 1, y) && pref != 3) return 7;
                if (!wallAt(x + 1, y) && pref != 7) return 3;
                break;
            case 3:
                if (!wallAt(x + 1, y + 1) && pref != 0) return 4;
                if (!wallAt(x + 1, y - 1) && pref != 6) return 2;
                if (!wallAt(x, y + 1) && pref != 1) return 5;
                if (!wallAt(x, y - 1) && pref != 5) return 1;
                break;
            case 5:
                if (!wallAt(x + 1, y + 1) && pref != 0) return 4;
                if (!wallAt(x - 1, y + 1) && pref != 2) return 6;
                if (!wallAt(x + 1, y) && pref != 7) return 3;
                if (!wallAt(x - 1, y) && pref != 3) return 7;
                break;
            default:
                if (!wallAt(x - 1, y - 1) && pref != 4) return 0;
                if (!wallAt(x - 1, y + 1) && pref != 2) return 6;
                if (!wallAt(x, y - 1) && pref != 5) return 1;
                if (!wallAt(x, y + 1) && pref != 1) return 5;
                break;
        }
        // nothing open beside: the preferred way, or its opposite when that is a wall (table 0x46d624)
        return occupant(x + Dungeon.DX[pref], y + Dungeon.DY[pref]) == 1 ? (pref + 4) % 8 : pref;
    }

    /**
     * One step toward a waypoint (0x4250d0): 0-7 a step, 8 + d stand facing
     * d, 0x10 + d strike whoever stands that way. Straight when the cell is
     * free; else round by the detour; else a monster in the way swaps goals
     * with it, and a character in the way is struck. The companion just waits.
     * An adventurer turns about, slides round and makes for a cell ten steps
     * that way (0x4254b2); an escort waits.
     */
    private static final int MOVER_MONSTER = 0, MOVER_MATE = 1, MOVER_ADVENTURER = 2;

    private int routeStep(Monster w, int mover, int x, int y, int wx, int wy) {
        int dir = towards(x, y, wx, wy), pref = dir;
        if (w.cacheX == wx && w.cacheY == wy) pref = w.cacheDir;
        else {
            w.cacheX = wx;
            w.cacheY = wy;
            w.cacheNew = true;
        }
        // the step's own tests read the planner's grid (0x4251fa, 0x42535a); what stands in the way, the map
        if (gridOccupant(x + Dungeon.DX[dir], y + Dungeon.DY[dir]) == 0) {
            w.cacheDir = dir;
            return dir;
        }
        int first = dir;
        if (w.cacheNew) {
            int[] n = map.nearest(x, y, map.region(wx, wy));
            pref = towards(x, y, n[0], n[1]);
            w.cacheNew = false;
        }
        dir = detour(x, y, dir, pref & 7);
        if (gridOccupant(x + Dungeon.DX[dir], y + Dungeon.DY[dir]) == 0) {
            w.cacheDir = dir;
            return dir;
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) dir = first;
            int nx = x + Dungeon.DX[dir], ny = y + Dungeon.DY[dir];
            if (mover == MOVER_MATE || wallAt(nx, ny)) continue;
            if (mover == MOVER_ADVENTURER) {
                if (npcEscort) return 8 + dir;
                dir = detour(x, y, (dir + 4) % 8, facing);
                if (occupant(x + Dungeon.DX[dir], y + Dungeon.DY[dir]) != 0) return 8 + dir;
                int[] n = map.nearest(Math.max(0, Math.min(Dungeon.SIZE - 1, x + 10 * Dungeon.DX[dir])),
                        Math.max(0, Math.min(Dungeon.SIZE - 1, y + 10 * Dungeon.DY[dir])), Dungeon.ANY);
                w.targetX = w.wayX = n[0];
                w.targetY = w.wayY = n[1];
                return dir;
            }
            Monster other = monsterAt(nx, ny);
            if (other != null) {
                // the two monsters trade where they are going (0x425620)
                int t;
                t = w.targetX; w.targetX = other.targetX; other.targetX = t;
                t = w.targetY; w.targetY = other.targetY; other.targetY = t;
                t = w.wayX; w.wayX = other.wayX; other.wayX = t;
                t = w.wayY; w.wayY = other.wayY; other.wayY = t;
                return 8 + dir;
            }
            if (occupant(nx, ny) == 2) return (nx == px && ny == py && status == ST_INVISIBLE) ? 8 + dir : 0x10 + dir;
        }
        return 8 + dir;
    }

    /** The room a target in a passage seems bound for (0x426df0): the nearest room to the point twelve cells ahead of it. */
    private int roomAhead(int x, int y, int facing) {
        int x0 = x + 12 * Dungeon.DX[facing & 7], y0 = y + 12 * Dungeon.DY[facing & 7];
        for (int r = 0; r < 255; r++) {
            for (int cx = x0 - r; cx <= x0 + r; cx++) {
                if (cx < 0 || cx >= Dungeon.SIZE) continue;
                for (int cy = y0 - r; cy <= y0 + r; cy++) {
                    if (cy >= 0 && cy < Dungeon.SIZE && map.region(cx, cy) >= 100) return map.region(cx, cy) - 100;
                }
            }
        }
        return 0;
    }

    /**
     * The waypoint toward a target (0x424270), with w.wayX, w.wayY at the
     * mover's cell on entry. Within one region, or between a room and a
     * passage that touches it, or two passages that meet, the waypoint is the
     * target itself. Otherwise the route runs by rooms: from a room, the mouth
     * of the passage with the fewest rooms between it and the target's room;
     * from a passage, the middle of the room it leads to on the way. A
     * target in a passage counts as bound for the room ahead of it. The
     * waypoint is kept until reached, and once in twenty turns given up.
     */
    private void route(Monster w, int tx, int ty, int ahead) {
        int t = map.region(tx, ty), c = map.region(w.wayX, w.wayY);
        if (t == c || t < 0 || c < 0 || (t < 100 && c < 100 && (map.passageLinks(t) >> c & 1) != 0)
                || (c >= 100 && t < 100 && (map.passageRooms(t) >> (c - 100) & 1) != 0)
                || (c < 100 && t >= 100 && (map.roomPassages(t - 100) >> c & 1) != 0)) {
            w.wayX = w.cacheX = tx;
            w.wayY = w.cacheY = ty;
            return;
        }
        int k = t >= 100 ? t - 100 : roomAhead(tx, ty, ahead);
        if ((w.cacheX != w.wayX || w.cacheY != w.wayY) && w.cacheRoom == k) {
            if (rnd(20) == 0) w.cacheRoom++;
            w.wayX = w.cacheX;
            w.wayY = w.cacheY;
            return;
        }
        int rooms = map.roomCount();
        long[] near = new long[rooms];
        for (int i = 0; i < rooms; i++)
            for (int q = 0; q < 30; q++) if ((map.passageRooms(q) >> i & 1) != 0) near[i] |= map.passageRooms(q);
        boolean inRoom = c >= 100;
        int via;
        if (inRoom) {
            // the passage out of this room with the fewest rooms between it and the target's room;
            // rooms are reached without passing back through this one while that can be done
            int here = c - 100, best = 999;
            long mine = map.roomPassages(here);
            via = 0;
            for (int j = 0; j < 30; j++) {
                if ((mine >> j & 1) == 0) continue;
                long acc = map.passageRooms(j);
                if ((acc >> k & 1) != 0) {
                    via = j;
                    break;
                }
                int depth = 1;
                while (depth < 200) {
                    long f = acc;
                    for (int i = 0; i < rooms; i++) if ((depth >= 100 || i != here) && (f >> i & 1) != 0) acc |= near[i];
                    if ((acc >> k & 1) != 0) break;
                    depth++;
                }
                if (depth < best) {
                    best = depth;
                    via = j;
                }
            }
        } else {
            via = c;
        }
        if (map.roomPassages(k) == 0) return;
        long ends = map.passageRooms(via), reach = near[k];
        for (int n = 0; n < 40 && (reach & ends) == 0; n++) {
            long f = reach;
            for (int i = 0; i < rooms; i++) if ((f >> i & 1) != 0) reach |= near[i];
        }
        int r;
        if ((ends >> k & 1) != 0) {
            r = k;
        } else {
            long cand = reach & ends;
            int best = 999;
            r = 0;
            for (int i = 0; i < rooms; i++) {
                if ((cand >> i & 1) == 0) continue;
                int[] rm = map.room(i);
                int d = Math.abs(rm[3] / 2 + rm[1] - ty) + Math.abs(rm[2] / 2 - tx + rm[0]);
                if (d < best) {
                    best = d;
                    r = i;
                }
            }
        }
        int[] rm = map.room(r);
        int cx = rm[2] / 2 + rm[0], cy = rm[3] / 2 + rm[1];
        if (inRoom) {
            int[] n = map.nearest(cx, cy, via);
            w.wayX = n[0];
            w.wayY = n[1];
        } else {
            w.wayX = cx;
            w.wayY = cy;
        }
        if (w.cacheRoom == k) {
            w.cacheX = w.wayX;
            w.cacheY = w.wayY;
        } else {
            w.cacheRoom = k;
        }
    }

    /**
     * A new goal for a wandering monster (0x423f20). In a passage: a random
     * free neighbour, or else the cell the step from ahead of it points to.
     * In a room: the near mouth of one of its passages picked at random, bound
     * for another room that passage joins.
     */
    private void wanderTarget(Monster m) {
        int wx = m.wayX, wy = m.wayY, reg = map.region(wx, wy);
        if (reg < 100) {
            int d = rnd(8);
            if (gridOccupant(wx + Dungeon.DX[d], wy + Dungeon.DY[d]) == 0) {
                m.wayX = m.targetX = wx + Dungeon.DX[d];
                m.wayY = m.targetY = wy + Dungeon.DY[d];
                return;
            }
            // as compiled, the x step is added to both coordinates
            m.targetX = wx + Dungeon.DX[m.facing];
            m.targetY = wy + Dungeon.DX[m.facing];
            int a = routeStep(m, m == npc ? MOVER_ADVENTURER : m == squire ? MOVER_MATE : MOVER_MONSTER, m.targetX, m.targetY, wx, wy);
            if (a < 8) {
                m.wayX = m.targetX = wx + Dungeon.DX[a];
                m.wayY = m.targetY = wy + Dungeon.DY[a];
            }
            return;
        }
        int r = reg - 100;
        if (map.roomCount() < 2) {
            int[] rm = map.room(r);
            m.wayX = m.targetX = rm[2] / 2 + rm[0] + 1;
            m.wayY = m.targetY = rm[3] / 2 + rm[1] + 1;
            return;
        }
        int[] list = new int[30];
        int n = 0;
        for (int j = 0; j < 30; j++) if ((map.roomPassages(r) >> j & 1) != 0) list[n++] = j;
        int via = n == 0 ? 0 : list[rnd(n)];
        int[] e = map.passageEnds(via);
        if (Math.abs(e[0] - wx) + Math.abs(e[1] - wy) < Math.abs(e[2] - wx) + Math.abs(e[3] - wy)) {
            m.wayX = e[0];
            m.wayY = e[1];
        } else {
            m.wayX = e[2];
            m.wayY = e[3];
        }
        n = 0;
        for (int s = 0; s < map.roomCount(); s++) if (s != r && (map.passageRooms(via) >> s & 1) != 0) list[n++] = s;
        int[] rm = map.room(n == 0 ? r : list[rnd(n)]);
        m.targetX = rm[2] / 2 + rm[0] + 1;
        m.targetY = rm[3] / 2 + rm[1] + 1;
    }

    /**
     * Where a fleeing monster makes for (0x4239d0). In a room: the mouth of
     * one of its passages nearer to it than to the one it runs from, the
     * nearest such. In a passage, or with no such mouth: ten cells off its
     * old goal the way that most widens the gap, and the next cell that way.
     * The original adds the x step to both coordinates there; so does this.
     */
    private void fleeRoute(Monster m, int hx, int hy) {
        int x = m.x, y = m.y, reg = map.region(x, y);
        if (m.targetX < 0) {
            m.targetX = x;
            m.targetY = y;
        }
        if (reg >= 100) {
            int r = reg - 100, best = 999, last = r;
            boolean found = false;
            for (int j = 0; j < 30; j++) {
                if ((map.roomPassages(r) >> j & 1) == 0) continue;
                int[] e = map.passageEnds(j);
                boolean first = Math.abs(e[1] - y) + Math.abs(e[0] - x) < Math.abs(e[3] - y) + Math.abs(e[2] - x);
                int ex = first ? e[0] : e[2], ey = first ? e[1] : e[3];
                int mine = Math.abs(ex - x) + Math.abs(ey - y), theirs = Math.abs(ey - hy) + Math.abs(ex - hx);
                if (mine >= theirs || mine > best) continue;
                best = mine;
                found = true;
                m.wayX = ex;
                m.wayY = ey;
                // as compiled: every room up to the first other room the passage joins becomes the goal in turn, the
                // walk running over all 30 slots of the room table (0x423c42); past the floor's rooms the slots are
                // the zeros the floor builder left (0x4537f4), whose middle is (1, 1)
                for (int s = 0; s < 30; s++) {
                    if (s == last) continue;
                    if (s < map.roomCount() && (map.passageRooms(j) >> s & 1) != 0) break;
                    last = s;
                    int[] rm = s < map.roomCount() ? map.room(s) : new int[4];
                    m.targetX = rm[2] / 2 + rm[0] + 1;
                    m.targetY = rm[3] / 2 + rm[1] + 1;
                }
            }
            if (found) return;
        }
        int bestD = -1, bestDir = -1;
        for (int d = 0; d < 8; d++) {
            int nx = x + Dungeon.DX[d], ny = y + Dungeon.DY[d];
            if (gridOccupant(nx, ny) != 0) continue;
            int dist = Math.abs(ny - hy) + Math.abs(nx - hx);
            if (bestD < dist) {
                bestD = dist;
                bestDir = d;
            }
        }
        if (bestDir < 0) {
            m.targetX = m.wayX = x;
            m.targetY = m.wayY = y;
            return;
        }
        int gx = Math.max(0, Math.min(Dungeon.SIZE - 1, m.targetX + 10 * Dungeon.DX[bestDir]));
        int gy = Math.max(0, Math.min(Dungeon.SIZE - 1, m.targetY + 10 * Dungeon.DX[bestDir]));
        int[] n = map.nearest(gx, gy, Dungeon.ANY);
        m.targetX = n[0];
        m.targetY = n[1];
        m.wayX = x + Dungeon.DX[bestDir];
        m.wayY = y + Dungeon.DX[bestDir];
    }

    /** Carry out what a monster's step chose: a step, a turn, or a blow at whoever stands in the way. */
    private void monsterActs(Monster m, int a) {
        if (a < 8) {
            moveMonster(m, a);
        } else if (a < 16) {
            m.facing = a - 8;
        } else {
            int d = a - 16, tx = m.x + Dungeon.DX[d], ty = m.y + Dungeon.DY[d];
            int who = tx == px && ty == py ? 1 : squireAt(tx, ty) ? 2 : npcAt(tx, ty) ? 3 : 0;
            if (who != 0 && planning) plannedBlows.add(new PlannedBlow(m, 0, who, false));
            else if (who != 0) strike(m, who, false);
        }
    }

    /**
     * Where a monster that is not attacking goes (0x424bb0). Every awake
     * monster knows where the hero is, anywhere on the floor; only an
     * invisible hero is lost, and then they wander from room to room. The
     * way there is the original's: a waypoint from the route builder, then a
     * step toward it with the detour (see route and routeStep).
     */
    private void chooseMove(Monster m) {
        if (m.disguised || m.rooted()) return;
        if (m.targetX < 0) {
            m.targetX = m.wayX = m.x;
            m.targetY = m.wayY = m.y;
        }
        if (m.firstMoveRandom) {
            m.firstMoveRandom = false;
            randomWalk(m);
            return;
        }
        if (m.erratic()) {
            int[] open = new int[8];
            int n = 0;
            for (int d = 0; d < 8; d++) {
                if (gridOccupant(m.x + Dungeon.DX[d], m.y + Dungeon.DY[d]) == 0) open[n++] = d;
            }
            if (n > 0) moveMonster(m, open[rnd(n)]);
            return;
        }
        boolean lost = status == ST_INVISIBLE;
        int mv = m.moveWord;
        if ((mv & 0x100) != 0 && !lost) {
            // item seekers: the Orc wants gold, the worms meat, the bull-men axes, the Quagga scrolls
            int k = m.kind.number;
            boolean orcNearPrey = k == 14 && ((Math.abs(m.x - px) < 6 && Math.abs(m.y - py) < 6)
                    || (squire != null && Math.abs(m.x - squire.x) < 6 && Math.abs(m.y - squire.y) < 6));
            if (!orcNearPrey) {
                int best = -1, bestD = 1 << 30;
                for (int i = 0; i < lying.size(); i++) {
                    Item it = lying.get(i).kind;
                    boolean wants = k == 14 ? it.category == Item.GOLD
                            : k == 27 || k == 35 ? it.id == Item.MEAT || it.id == Item.MONSTER_MEAT
                            : k == 28 || k == 37 ? it.id == 12 || it.id == 22
                            : k == 16 && it.category == Item.SCROLL;
                    int[] at = lyingAt.get(i);
                    int d = Math.abs(at[0] - m.x) + Math.abs(at[1] - m.y);
                    if (wants && d < bestD) {
                        bestD = d;
                        best = i;
                    }
                }
                if (best >= 0) {
                    int[] at = lyingAt.get(best);
                    if (bestD > 0) {
                        m.targetX = at[0];
                        m.targetY = at[1];
                        m.wayX = m.x;
                        m.wayY = m.y;
                        route(m, at[0], at[1], 0);
                        monsterActs(m, routeStep(m, MOVER_MONSTER, m.x, m.y, m.wayX, m.wayY));
                    }
                    return;
                }
            }
        }
        if (lost) {
            // wandering (0x424fb0): idle now and then; a new goal on reaching the last, a new waypoint on reaching that
            if ((mv & 0x80) != 0) return;
            if (rr(0, 100) < 15) return;
            if (m.x == m.targetX && m.y == m.targetY) {
                m.wayX = m.x;
                m.wayY = m.y;
                wanderTarget(m);
            } else if (m.x == m.wayX && m.y == m.wayY) {
                route(m, m.targetX, m.targetY, m.facing);
            }
            monsterActs(m, routeStep(m, MOVER_MONSTER, m.x, m.y, m.wayX, m.wayY));
            return;
        }
        if ((mv & 0x40) != 0) return;
        if ((mv & 0x4) != 0 || ((mv & 0x10) != 0 && m.hp < m.kind.hp / 3)) {
            // keeps away: the Emu, the Imp, a thief with its loot, a badly hurt Unicorn
            fleeRoute(m, px, py);
            monsterActs(m, routeStep(m, MOVER_MONSTER, m.x, m.y, m.wayX, m.wayY));
            return;
        }
        m.moveWord |= 0x200;   // it has given chase (0x424dec); adventurers run from such monsters
        m.targetX = px;
        m.targetY = py;
        m.wayX = m.x;
        m.wayY = m.y;
        route(m, px, py, facing);
        monsterActs(m, routeStep(m, MOVER_MONSTER, m.x, m.y, m.wayX, m.wayY));
    }

    /** What some monsters do with an item they are standing on (0x427170). */
    private void itemEater(Monster m) {
        int k = m.kind.number;
        if (k != 16 && k != 27 && k != 28 && k != 35 && k != 37) return;
        for (int i = 0; i < lying.size(); i++) {
            int[] at = lyingAt.get(i);
            if (at[0] != m.x || at[1] != m.y) continue;
            Item it = lying.get(i).kind;
            String name = m.kind.name[lang];
            if (k == 16 && it.category == Item.SCROLL) {
                say(String.format(Lang.get(lang, Lang.ATE_SCROLL), name));
            } else if ((k == 28 || k == 37) && (it.id == 12 || it.id == 22) && m.atk < 99) {
                m.atk++;
                say(String.format(Lang.get(lang, Lang.TOOK_AXE), name));
            } else if ((k == 27 || k == 35) && (it.id == Item.MEAT || it.id == Item.MONSTER_MEAT)) {
                // one that is hurt is said to get its strength back; its HP is not touched (0x4273ba..0x42740c)
                say(String.format(Lang.get(lang, m.hp == m.kind.hp ? Lang.ATE_MEAT : Lang.ATE_MEAT_WELL), name));
            } else {
                return;
            }
            lying.remove(i);
            lyingAt.remove(i);
            return;
        }
    }

    /** A Slime or Red Jelly that survives a blow may split in two (0x40388b). */
    private void maybeSplit(Monster m, long at) {
        if ((m.kind.number != 0x12 && m.kind.number != 0x22) || m.hp <= 0 || rnd(5) == 0 || monsters.size() >= 64) return;
        int d = rnd(8), x = m.x + Dungeon.DX[d], y = m.y + Dungeon.DY[d];
        if (!freeFor(m, x, y)) return;
        Monster twin = new Monster(m.kind, x, y, m.level);
        twin.hp = m.hp;
        // it faces whoever struck (0x404dce)
        int toward = directionTo(Integer.signum(px - x), Integer.signum(py - y));
        twin.facing = toward >= 0 ? toward : (d + 4) % 8;
        // it stands on its tile at once, with no movement, from the moment the blow is shown (0x404cb0)
        twin.appearAt = at;
        monsters.add(twin);
        say(String.format(Lang.get(lang, Lang.SPLIT), m.kind.name[lang]));
    }

    /** A newcomer while the floor is being played (0x422a20 with its third argument set): not in sight of the hero. */
    private void spawnWanderer() {
        if (floorKinds.isEmpty() || map.roomCount() == 0) return;
        for (int tries = 0; tries < 400; tries++) {
            int[] room = map.room(rnd(map.roomCount()));
            if (px >= room[0] && px < room[0] + room[2] && py >= room[1] && py < room[1] + room[3]) continue;
            int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
            if (tries < 10 && (Math.abs(x - px) < 10 || Math.abs(y - py) < 10)) continue;
            if (!map.walkable(x, y) || monsterAt(x, y) != null || itemAt(x, y) || squireAt(x, y) || (x == px && y == py)) continue;
            monsters.add(newMonster(x, y));
            return;
        }
    }

    /** Things that happen once a turn after the hero's own upkeep (0x432880). */
    private void afterTurn() {
        mateUpkeep();
        npcUpkeep();
        npcRests();
        for (Monster m : monsters) if (m.recharging && rnd(15) == 0) m.recharging = false;
        if (mateHeldBy != null && (mateHeldBy.dyingAt >= 0 || !monsters.contains(mateHeldBy) || !squireAlive()
                || !beside(mateHeldBy.x, mateHeldBy.y, squire.x, squire.y))) {
            mateHeldBy = null;
            if (squireAlive()) say(String.format(Lang.get(lang, Lang.MATE_FREED), mateName()));
        }
        if (heldBy != null) {
            if (heldBy.dyingAt >= 0 || !monsters.contains(heldBy) || !beside(heldBy.x, heldBy.y, px, py)) {
                heldBy = null;
                say(Lang.get(lang, Lang.FREED));
            } else if (heroHp > 2 && !neverHurt) {
                heroHp -= 2;
                pop(px, py, 2, false, true, clock);
                say(Lang.get(lang, Lang.DRAINING));
            }
        }
        // every 70 turns, up to 12 times a floor, a monster arrives if fewer than 4 are left
        if (houseRoom >= 0 && !houseSprung && inRoom(houseRoom, px, py)) {
            houseSprung = true;
            say(Lang.get(lang, Lang.MONSTER_HOUSE));
            for (Monster m : monsters) if (inRoom(houseRoom, m.x, m.y)) m.moveWord = 2;
        }
        if (turns % 70 == 0 && arrivals < 12 && floor != 61 && floor < SHOP) {
            arrivals++;
            int alive = 0;
            for (Monster m : monsters) if (m.dyingAt < 0) alive++;
            if (alive < 4) spawnWanderer();
        }
    }

    // ----- traps and searching (docs/monsters/monster_behaviour.md section 5) -----

    /** Which floor-sheet frame shows each kind of trap, counted from frame 40 (0x468674). */
    private static final int[] TRAP_FRAME = {3, 2, 1, 0, 1, 0, 0};

    private void placeTraps() {
        for (int[] col : trap) java.util.Arrays.fill(col, -1);
        int n = floor <= 2 ? 0 : floor <= 7 ? rr(0, 2) : floor <= 11 ? rr(1, 2) : floor <= 16 ? rr(2, 3)
                : floor <= 21 ? rr(2, 4) : floor <= 28 ? rr(3, 5) : rr(5, 10);
        if (hasBlaze()) n = rr(3, 5);
        if (floor == 61 || floor >= SHOP) n = 0;
        if (map.roomCount() == 0) return;
        for (int tries = 0; tries < 2000 && n > 0; tries++) {
            int[] room = map.room(rnd(map.roomCount()));
            int x = room[0] + rr(1, room[2] - 1), y = room[1] + rr(1, room[3] - 1);
            if (!map.walkable(x, y) || itemAt(x, y) || trap[x][y] >= 0 || (x == map.exitX && y == map.exitY)) continue;
            trap[x][y] = rr(0, 6);
            trapHidden[x][y] = true;
            n--;
        }
    }

    public int trapAt(int x, int y) { return trap[x][y]; }
    public boolean trapHiddenAt(int x, int y) { return trapHidden[x][y]; }
    /** Test hook: put a trap of a kind on a tile. */
    public void setTrap(int x, int y, int kind) {
        trap[x][y] = kind;
        trapHidden[x][y] = true;
    }

    /**
     * The hero has stepped onto a trap, hidden or not (0x407bf6, 0x44ee70, 0x43b950). True when it took them to
     * the next floor. The trap stays where it is, now in plain sight.
     */
    private boolean springTrap() {
        int kind = trap[px][py];
        if (kind < 0) return false;
        hurtBy = 100 + kind;
        trapHidden[px][py] = false;
        stopWalking();
        // 0 sprung, 1 dodged, 2 the ring carried the hero over, 3 afloat
        int result = 0;
        if (wearing(62) > 0) {
            say(Lang.get(lang, Lang.TRAP_SEEN));
            result = 2;
        } else if (status == ST_LEVITATE) {
            result = 3;
        } else if (rr(0, 100) < 2 * heroAgl() + (heroClass == ARCHER ? 20 : 0)) {
            say(Lang.get(lang, Lang.TRAP_SEEN));
            result = 1;
        }
        // the sounds are the wrapper's (0x44ee70): the trap door's, the leg irons' and the fog's play whether the
        // trap caught the hero or not; a dart's is a hit or a miss; the teleport has none
        if (kind == 0) sound("trapdoor");
        else if (kind == 1) sound("legtrap");
        else if (kind == 4) sound("fog");
        else if (kind != 2) sound(result == 0 ? "hit_weapon" : "miss");
        if (result != 0) return false;
        int slip = START_AGL[heroClass] + aglMod;
        switch (kind) {
            case 0:
                sound("fall");
                floor = floorBelow();
                if (!hasBlaze() && floor < SHOP) runDepth = Math.max(runDepth, floor);
                enterFloor();
                save();
                say(Lang.get(lang, Lang.TRAP_DOOR));
                return true;
            case 1:
                // the other states go, haste stays (0x43baa0: mask 0xfdfc7f88, then 0x400)
                status = ST_NORMAL;
                legTrap = true;
                statusTimer = Math.min(255, statusTimer + (slip < 20 ? rr(4, 24 - slip) : rr(2, 4)));
                say(Lang.get(lang, Lang.TRAP_LEG));
                break;
            case 2:
                teleportHero();
                say(Lang.get(lang, Lang.TRAP_TELEPORT));
                break;
            case 4: {
                // the stubbornness ring keeps the hero awake, and says so (0x43bc2c)
                Item.Thing ward = ring1 != null && ring1.kind.id == 61 ? ring1 : ring2 != null && ring2.kind.id == 61 ? ring2 : null;
                if (ward != null) {
                    say(String.format(Lang.get(lang, Lang.TRAP_NO_SLEEP), describe(ward)));
                    break;
                }
                say(Lang.get(lang, Lang.TRAP_FOG));
                status = ST_ASLEEP;
                statusTimer = Math.min(255, statusTimer + (slip < 20 ? rr(4, 24 - slip) : rr(2, 4)));
                break;
            }
            default: {
                int d = kind == 3 ? rr(floor + 1, floor + 5) : kind == 5 ? rr(floor + 1, floor / 2 + 10) : rr(floor + 1, floor + 10);
                if (kind == 6 && START_ATK[heroClass] + atkMod > 1 && wearing(54) == 0) atkMod--;
                hurtHero(d, Lang.get(lang, kind == 3 ? Lang.TRAP_DART : kind == 5 ? Lang.TRAP_ARROW : Lang.TRAP_POISON));
                break;
            }
        }
        return false;
    }

    /**
     * The Search command (0x432370): hidden traps, disguised monsters, and a feeling for unseen ones nearby. Each
     * thing found has its own line; with nothing found one of two lines is said, evenly. It always costs the turn,
     * blind or not (0x415b9a). Every tile in reach draws three rolls, whatever stands on it. The feeling is for a
     * monster of an unseen kind (its flag 0x4) and comes only to one who does not already sense the floor's
     * monsters (the hero's flag 0x2000, 0x432591); the wizard's eye is not asked.
     */
    public void search() {
        if (busy()) return;
        if (status == ST_BLIND) {
            say(Lang.get(lang, Lang.SEARCH_BLIND));
            searched();
            return;
        }
        int chance = 2 * (luckNow() + 2 * heroDex()), reach = (heroClass == THIEF ? 2 : 1) + wearing(59);
        boolean foundTrap = false, foundMonster = false, sensed = false;
        for (int x = Math.max(0, px - reach); x <= Math.min(Dungeon.SIZE - 1, px + reach); x++) {
            for (int y = Math.max(0, py - reach); y <= Math.min(Dungeon.SIZE - 1, py + reach); y++) {
                Monster m = monsterAt(x, y);
                if (rr(0, 200) < chance && trap[x][y] >= 0 && trapHidden[x][y]) {
                    trapHidden[x][y] = false;
                    foundTrap = true;
                }
                if (rr(0, 200) < chance && m != null && m.disguised) {
                    m.disguised = false;
                    foundMonster = true;
                }
                if (rr(0, 200) < chance && m != null && !detectMonsters && m.invisible) sensed = true;
            }
        }
        if (foundTrap) say(Lang.get(lang, Lang.FOUND_TRAP));
        if (foundMonster) say(Lang.get(lang, Lang.FOUND_MONSTER));
        if (sensed) say(Lang.get(lang, Lang.SENSE_NEAR));
        if (!foundTrap && !foundMonster && !sensed) say(Lang.get(lang, rr(0, 100) < 50 ? Lang.NOTHING_HERE : Lang.SEARCH_PLAIN));
        searched();
    }

    /** The turn a search takes, and then the hero's own tile, as after a step but for its trap (0x407ac8). */
    private void searched() {
        arrivalPending = true;
        arrivalMoved = false;
        endTurn();
        if (state == DUNGEON) monstersAct();
        arriveIfIdle();
    }

    // ----- the five classes (docs/classes_and_world.md sections 1-3) -----

    public static final int NOVICE = 0, FIGHTER = 1, THIEF = 2, ARCHER = 3, WIZARD = 4;
    /** Starting numbers by class, from the exe's tables at 0x47ea00. */
    private static final int[] START_HP = {14, 19, 17, 15, 13}, START_ATK = {9, 10, 7, 9, 4}, START_DEF = {9, 9, 7, 8, 5},
            START_DEX = {9, 8, 12, 10, 9}, START_INT = {9, 3, 9, 9, 12}, START_AGL = {9, 8, 15, 11, 5};
    /** How each number grows with level, by class (0x404f00): 0 = L, 1 = L + L/3, 2 = L - L/3, 3 = L + L/2. Rows: HP, ATK, DEF, DEX, AGL, INT. */
    private static final int[][] GROWTH = {{0, 1, 0, 0, 2}, {0, 1, 0, 0, 2}, {0, 0, 0, 2, 2}, {0, 0, 1, 0, 1}, {0, 2, 1, 1, 2}, {0, 2, 2, 2, 3}};
    private static final String[] SHEET_PREFIX = {"P_M", "P_F", "P_T", "P_A", "P_W"};
    /** The outfits each class has a sheet for. */
    private static final int[][] SHEETS = {
            {0, 1, 10, 11, 20, 21, 100, 101, 110, 111, 120, 121, 200, 210, 220, 300, 301, 310, 311, 320, 321, 400, 410, 420},
            {0, 1, 10, 11, 20, 21, 100, 101, 110, 111, 120, 121, 200, 210, 220, 300, 301, 310, 311, 320, 321, 400, 410, 420},
            {0, 1, 10, 11, 100, 101, 110, 111}, {0, 10, 100, 110, 400, 410}, {0, 30}};
    /** One time in this many the identify scroll identifies everything; otherwise one item is picked (0x4131dc). */
    private static final int[] IDENTIFY_ODDS = {5, 5, 2, 4, 3};
    /** What a spell costs before the caster's level is counted (0x47f4d4). */
    private static final int[] SPELL_COST = {210, 210, 30, 30, 30, 30, 60, 60, 60, 60, 75, 75, 75, 105, 105, 390, 330};
    /** The classes a temple gem has opened (bit = class), spells known, the spell chosen, and Lost Spells learned from scrolls. */
    private int unlocked, spells, spell = -1, lostSpells;

    public int heroClass() { return heroClass; }
    public int spellsKnown() { return spells; }
    public int spellChosen() { return spell; }
    public boolean classOpen(int c) { return c == NOVICE || (unlocked & (1 << c)) != 0; }
    /** An arrow or the chosen spell at a tile, as a tap on a monster there does. */
    public void rangedAt(int tx, int ty) {
        if (busy() || walking) return;
        Monster m = monsterAt(tx, ty);
        if (heroClass == WIZARD) castAt(tx, ty);
        else if (canShoot() && m != null) attack(m);
        else if (hand != null && m != null) throwKnife(m);
    }

    /** Test hook: the held thing used toward a tile, as a tap there does. */
    public void handAt(int tx, int ty) { useHand(tx, ty); }
    /** Test hook: turn the hero. */
    public void face(int dir) { facing = dir; }
    public int heroFacing() { return facing; }
    public int heroStepFrame() { return walking ? heroFrame() % FRAMES_PER_DIR : -1; }
    public void confuseHero(int turns) { timed(ST_CONFUSED, turns); }
    public void freezeHero(int turns) { timed(ST_FROZEN, turns); }
    public void paralyseHero(int turns) { timed(ST_PARALYSED, turns); }
    public void dazeAdventurer(boolean still, boolean asleep, int turns) {
        npcStill = still;
        npcSleeping = still && asleep;
        npcDazedTurns = !still;
        npcDazed = turns;
    }
    public void ironHero(int turns) {
        status = ST_NORMAL;
        legTrap = true;
        statusTimer = turns;
    }
    public void untilGrown() { sureHit = dodgeAll = noWear = doubleExp = true; }
    public void eatLying(Monster m) { itemEater(m); }
    public void spellAt(int n, int tx, int ty) { spellLands(n, tx, ty); }
    public boolean heroIsWanted() { return heroWanted; }

    /** Test hook: choose the class before NEW GAME. */
    public void setClass(int c) {
        heroClass = c;
        unlocked |= 1 << c;
    }
    public void chooseSpell(int n) { if ((spells & (1 << n)) != 0) spell = n; }

    private int bonus(int stat) {
        int form = GROWTH[stat][heroClass];
        int v = form == 1 ? level + level / 3 : form == 2 ? level - level / 3 : form == 3 ? level + level / 2 : level;
        return Math.min(99, v);
    }

    /** A wizard's spells come with level, in three groups, plus any learned from a Lost Spell scroll (0x43a2b0). */
    private void learnSpells() {
        if (heroClass != WIZARD) return;
        if ((lostSpells & 1) != 0) spells |= 0x2000;
        if ((lostSpells & 2) != 0) spells |= 0x8000;
        if ((lostSpells & 4) != 0) spells |= 0x10000;
        int group = (level - 1) / 4;
        if (group == 0) spells |= 0x3f;
        else if (group == 1) spells |= 0x3c0;
        else if (group == 2) spells |= 0x1c00;
        else if (group == 3 && (lostSpells & 1) != 0) spells |= 0x4000;
    }

    private boolean canShoot() { return heroClass == ARCHER && weapon != null && weapon.kind.icon == 4; }

    private static boolean undead(Monster m) {
        int k = m.kind.number;   // the kinds whose record has bit 2 in the word at +0x28
        return k == 15 || k == 21 || k == 22 || k == 25 || k == 30 || k == 39 || k == 40 || k == 41 || k == 42;
    }

    /** A spell's damage roll for its tier (0x44e110). */
    private int spellDamage(int tier) {
        int i = heroInt();
        if (tier <= 1) {
            if (i > 10) {
                if (i > 20) i = (i - 20) / 2 + 20;
                i = (i - 10) / 3 + 10;
            }
            return rr(4 * i / 10, 6 * i / 10) + rr(0, 2);
        }
        if (i > 10) i = (i - 10) / 3 + 10;
        return tier <= 3 ? rr(6 * i / 10, 13 * i / 10) : tier == 4 ? rr(11 * i / 10, 15 * i / 10) : rr(12 * i / 10, 17 * i / 10);
    }

    private static int spellElement(int dmg, int r) {
        return r == -1 ? dmg / 3 : r == 1 || r == 2 ? dmg + dmg / 3 : r == 3 ? 2 * dmg / 3 : dmg;
    }

    /** What a spell does where it lands (0x43a5c0). Returns the line to show. */
    private String spellLands(int n, int tx, int ty) {
        String shown = Lang.get(lang, Lang.NOTHING);
        if (n <= 1 || n >= 15) {
            Monster m = monsterAt(tx, ty);
            if (m == null && npcAt(tx, ty)) return spellOnPerson(n);
            if (m == null) return shown;
            String name = m.kind.name[lang];
            if (n == 0 || n == 1) {
                int t = Math.max(3, rr(heroInt() / 2, heroInt()) - floor / 2);
                if (n == 0) {
                    sleepFor(m, t);
                } else {
                    m.asleep = false;
                    confuse(m, t);
                }
                return String.format(Lang.get(lang, Lang.STAFF_WORKS), name);
            }
            if (n == 15 && undead(m)) return Lang.get(lang, Lang.NO_UNDEAD);
            if (n == 16 && !undead(m)) return Lang.get(lang, Lang.ONLY_UNDEAD);
            if (m.kind.number == 0x2b) return shown;
            hurtMonster(m, m.hp);
            return String.format(Lang.get(lang, Lang.STAFF_WORKS), name);
        }
        // arrows hit one cell, bursts the cell and its four neighbours, blasts everything within two steps
        int reach = n <= 5 ? 0 : n <= 9 || n == 13 ? 1 : 2;
        int element = n == 13 || n == 14 ? -1 : n <= 5 ? n - 2 : n <= 9 ? n - 6 : n - 9;
        int tier = n <= 5 ? 1 : n == 13 ? 4 : n == 14 ? 5 : 2;
        // An adventurer in the way of it is hurt too (0x43a7e8, 0x43aa9c), the hero and the companion never. As
        // compiled an area spell makes no roll of its own for a person: it takes the number left from the last
        // monster struck, or the one rolled at the start, and the two thunders count as thunder only here.
        int left = spellDamage(n <= 5 ? 1 : n <= 9 || n == 13 ? 2 : 3);
        boolean person = false;
        int cells = n <= 5 ? 1 : AREA_CELLS[SPELL_AREA[n]];
        for (int i = 0; i < cells; i++) {
            int x = tx + AREA_DX[i], y = ty + AREA_DY[i];
            Monster m = monsterAt(x, y);
            if (m != null) {
                int dmg = spellDamage(tier);
                if (element >= 0) dmg = spellElement(dmg, Item.ELEM[element][Math.min(4, m.kind.element)]);
                left = dmg;
                hurtMonster(m, Math.min(99, Math.max(0, dmg)));
            } else if (npcAt(x, y)) {
                person = true;
                // it wears no armour, which counts as element 3
                left = spellElement(left, Item.ELEM[element >= 0 ? element : 4][3]);
                Person who = people[npcType];
                who.liking -= who.liking / 5;
                npc.barHp = clock < npc.barUntil ? npc.barHp : npc.hp;
                npc.barUntil = at();
                npc.hp -= Math.max(0, left);
                pop(npc.x, npc.y, Math.max(0, left), false, true, at());
                npc.hurtAt = at();
            }
        }
        if (person) spellProtest(n);
        return shown;
    }

    /** Sleep, confusion and death at an adventurer (0x43ad3e, 0x43af1e, 0x43b082); the hammer is for monsters alone. */
    private String spellOnPerson(int n) {
        Person who = people[npcType];
        String shown = "";
        if (n == 0) {
            npcDazedTurns = false;
            npcStill = npcSleeping = true;
            npcDazed = heroInt() / 3;
            shown = String.format(Lang.get(lang, Lang.SPELL_SLEEP), npcName());
        } else if (n == 1) {
            npcStill = npcSleeping = false;
            npcDazedTurns = true;
            npcDazed = heroInt() / 5;
            shown = String.format(Lang.get(lang, Lang.SPELL_CONFUSED), npcName());
        } else if (n == 15) {
            if (rr(0, 100) > heroInt()) return Lang.get(lang, Lang.NOTHING);
            pop(npc.x, npc.y, npc.hp, false, true, at());
            npc.hurtAt = at();
            npc.hp = 0;
        } else {
            return Lang.get(lang, Lang.NOTHING);
        }
        who.liking -= who.liking / 5;
        spellProtest(n);
        return shown;
    }

    /**
     * What one caught by a spell has to say (0x43abe9), unless the hero is wanted already: one line for a spell
     * aimed at it, another for being caught in a wide one. Its regard under rnd(1000), or rnd(1100) for a wide
     * one, turns it on the hero; the keeper always does. Then whoever is at 0 HP falls (0x4050b0).
     */
    private void spellProtest(int n) {
        if (!heroWanted) {
            boolean wide = n >= 6 && n <= 14;
            tell((wide ? Lang.NPC_DRAGGED : Lang.NPC_AIMED)[lang][Math.min(5, npcType)]);
            if (npcType == KEEPER || people[npcType].liking < rnd(wide ? 1100 : 1000)) turnHostile();
        }
        if (npc.hp <= 0) npcSlain();
    }

    /** The wizard's attack: the chosen spell at a tile (0x43a460 for whether it works). */
    private void castAt(int tx, int ty) {
        if (busy()) return;
        if (spell < 0 || (spells & (1 << spell)) == 0) {
            say(Lang.get(lang, Lang.NO_SPELL));
            return;
        }
        // how sure the spell is at this level: 1 always, 2 may fail, 0 cannot be cast yet
        int sure = spell <= 2 ? 1 : spell <= 5 ? (level < 5 ? 2 : 1)
                : spell <= 9 || spell == 13 ? (level < 5 ? 0 : level < 9 ? 2 : 1)
                : spell <= 12 || spell == 14 ? (level < 9 ? 0 : level < 13 ? 2 : 1) : 2;
        if (sure == 0) {
            say(Lang.get(lang, Lang.NO_SPELL));
            return;
        }
        int cost = SPELL_COST[spell] / (level / 2 + 4) + 1;
        if (status != ST_NO_FATIGUE) {
            if (ch < cost) {
                say(Lang.get(lang, Lang.NEED_CH));
                return;
            }
            ch -= cost;
        }
        int dir = directionTo(Integer.signum(tx - px), Integer.signum(ty - py));
        if (dir >= 0) facing = dir;
        heroAttackedAt = clock;
        String name = Lang.SPELLS[lang][spell];
        if (sure == 2 && rnd(100) >= heroInt() + 2 * (25 - spell)) {
            say(String.format(Lang.get(lang, Lang.CAST), name) + " " + Lang.get(lang, Lang.CAST_FAIL));
        } else {
            // its sound, then its picture on the tile and the tiles around, one a frame and eight frames each;
            // the blow is worked out when the last has played (0x44dcc0, 0x44dd50), then the wizard's hit sound
            int cells = AREA_CELLS[SPELL_AREA[spell]];
            long land = clock + (cells + 7) * FRAME_MS;
            sound("cast_" + spell);
            for (int i = 0; i < cells; i++) {
                int x = tx + AREA_DX[i], y = ty + AREA_DY[i];
                if (x < 0 || y < 0 || x >= Dungeon.SIZE || y >= Dungeon.SIZE) continue;
                shots.add(new Shot(1, x, y, x, y, clock + i * FRAME_MS, clock + (i + 8) * FRAME_MS, 0, efct(),
                        8 * (SPELL_FX[spell] + 9), 1f, 0));
            }
            spellLight(tx, ty, cells, clock, land);
            soundAt("hit_wizard", land);
            say(String.format(Lang.get(lang, Lang.CAST), name));
            Scene before = scene();
            landing = land;
            blowSaying = true;
            String did = spellLands(spell, tx, ty);
            if (!did.isEmpty()) say(did);
            unveil(before, land);
            landing = -1;
            blowSaying = false;
            reactUntil = Math.max(reactUntil, land);
        }
        endTurn();
        if (state == DUNGEON) monsterTurnAt = Math.max(clock + ATTACK_MS, reactUntil);
    }

    /** The class's own command (0x417643): heal, strong strike, steal, or choosing a spell. */
    public void special() {
        if (busy() || state != DUNGEON) return;
        int fx = px + Dungeon.DX[facing], fy = py + Dungeon.DY[facing];
        Monster m = monsterAt(fx, fy);
        switch (heroClass) {
            case NOVICE: {
                // miracle heal (0x43a1af): half the fullness goes, a tenth of that comes back as HP
                int half = hng >> 1;
                hng -= half;
                int amount = Math.min(half / 10, heroMaxHp - heroHp);
                heroHp += amount;
                pop(px, py, amount, true, true, clock);
                say(amount == 0 ? Lang.get(lang, Lang.NOTHING) : String.format(Lang.get(lang, Lang.MIRACLE), amount));
                return;
            }
            case FIGHTER: {
                // KILLBRAID (0x439fe6): the weapon's durability is added to the blow, which cannot miss, and the weapon is lost
                if (weapon == null) {
                    say(Lang.get(lang, Lang.NEED_WEAPON));
                    return;
                }
                if (ch < 10) {
                    say(Lang.get(lang, Lang.NEED_CH));
                    return;
                }
                if (m == null && !npcAt(fx, fy)) return;
                // the cry comes first (0x439fef)
                say(String.format(Lang.get(lang, Lang.STRIKE_CRY), heroDisplayName()));
                if (m == null) {
                    // at an adventurer in front (0x43a0ea..0x43a19f): the blow between two characters, the weapon's
                    // durability added, ten CH flat; it wakes a sleeper, and nothing there makes an enemy of it
                    int harm = duelDamage(withWeapon(heroAtk()) + weapon.durability, heroAtk(), npcDef, npc.facing, px - npc.x, py - npc.y);
                    if (harm >= 0) {
                        ch -= 10;
                        if (ch < 0) {
                            ch = 0;
                            harm = 0;
                        }
                        if (npcSleeping) npcStill = npcSleeping = false;
                        harm = Math.min(99, rr(2 * (harm / 3), harm));
                    } else {
                        harm = 0;
                    }
                    heroAttackedAt = clock;
                    Scene before = scene();
                    landing = clock + SWING_MS;
                    blowSaying = true;
                    breakGear(weapon);
                    sound("hit_weapon");
                    npc.hp -= harm;
                    pop(npc.x, npc.y, harm, false, true, landing);
                    npc.hurtAt = landing;
                    reactUntil = Math.max(reactUntil, landing + REACT_MS);
                    if (npc.hp <= 0) npcSlain(false);
                    unveil(before, landing);
                    landing = -1;
                    blowSaying = false;
                    break;
                }
                int damage = Math.max(0, blowAt(m, withWeapon(heroAtk()) + weapon.durability, heroAtk(), px, py, weapon.element));
                ch -= 10;
                damage = Math.min(99, rr(2 * (damage / 3), damage));
                heroAttackedAt = clock;
                Scene before = scene();
                landing = clock + SWING_MS;
                blowSaying = true;
                Item.Thing lost = weapon;
                breakGear(lost);
                sound("hit_weapon");
                hurtByBlow(m, damage);
                unveil(before, landing);
                landing = -1;
                blowSaying = false;
                break;
            }
            case THIEF: {
                // steal from the monster in front (0x439a2d)
                if (m == null) return;
                String name = m.kind.name[lang];
                if (pack.size() >= PACK_SIZE) {
                    say(Lang.get(lang, Lang.PACK_FULL));
                    return;
                }
                if (m.carried == null) {
                    say(String.format(Lang.get(lang, Lang.HAS_NOTHING), name));
                    return;
                }
                if (rr(0, 100) > Math.max(0, m.eva - luckNow() - heroDex() + 30)) {
                    if (m.carried.kind.category == Item.GOLD) {
                        gold += m.carried.count;
                        say(String.format(Lang.get(lang, Lang.STOLE_GOLD), m.carried.count));
                    } else {
                        pack.add(m.carried);
                        say(String.format(Lang.get(lang, Lang.STOLE), describe(m.carried)));
                    }
                    m.carried = null;
                } else {
                    say(String.format(Lang.get(lang, Lang.STEAL_FAIL), name));
                }
                break;
            }
            case WIZARD:
                state = SPELLS;
                return;
            default:
                // the archer alone can give the companion its orders (0x417814): each press moves to the next
                if (!squireAlive()) {
                    say(Lang.get(lang, Lang.NOTHING));
                    return;
                }
                mate.order = mate.order >= 4 ? -1 : mate.order + 1;
                say(String.format(Lang.get(lang, Lang.MATE_ORDER), mateName(), Lang.ORDERS[lang][mate.order + 1]));
                return;
        }
        endTurn();
        if (state == DUNGEON) monsterTurnAt = Math.max(clock + ATTACK_MS, reactUntil);
    }

    private void renderSpells() {
        // the list under the class-command slot (0x416b00): the spells known, the chosen one on the blue row;
        // red cannot be cast yet, blue-grey may fail (0x43a3b0)
        int left = (vw - 360) / 2, row = 0;
        p.drawImage("ui/WND_ITEM_00", 0, 0, 160, 2, left, 58, 360, 4);
        for (int n = 0; n < 17; n++) {
            if ((spells & (1 << n)) == 0) continue;
            int y = 62 + row * 20;
            p.drawImage(n == spell ? "ui/WND_ITEM_13" : "ui/WND_ITEM_01", 0, 0, 160, 14, left, y, 360, 20);
            int sure = n <= 2 ? 1 : n <= 5 ? (level < 5 ? 2 : 1) : n <= 9 || n == 13 ? (level < 5 ? 0 : level < 9 ? 2 : 1)
                    : n <= 12 || n == 14 ? (level < 9 ? 0 : level < 13 ? 2 : 1) : 2;
            int colour = sure == 1 ? INK : sure == 2 ? INK_DIM : INK_RED;
            ink(Lang.SPELLS[lang][n], left + 12, y + 15, 13, colour);
            ink("CH " + (SPELL_COST[n] / (level / 2 + 4) + 1), left + 290, y + 15, 12, colour);
            row++;
        }
        p.drawImage("ui/WND_ITEM_03", 0, 0, 160, 2, left, 62 + row * 20, 360, 4);
    }

    private void tapSpells(int x, int y) {
        int left = (vw - 360) / 2, row = (y - 62) / 20, seen = 0;
        if (x >= left && x < left + 360 && y >= 62) {
            for (int n = 0; n < 17; n++) {
                if ((spells & (1 << n)) == 0) continue;
                if (seen++ == row) spell = n;
            }
        }
        state = DUNGEON;
    }

    // ----- the other adventurers (docs/adventurers.md) -----

    public static final int BAIAN = 0, FEI = 1, TAMER = 2, WINO = 3, WANDERER = 4, KEEPER = 5;
    private static final int ASK_NPC = 3;
    /** What is remembered of each of the six people between adventures: how well they like the hero (0..1000) and so on. */
    public static final class Person {
        public int liking = 500, met;
        public boolean grudge, holdsStaff;
    }
    private final Person[] people = {new Person(), new Person(), new Person(), new Person(), new Person(), new Person()};
    /** The adventurer on this floor, if any: its body (for drawing and hit points) and its own state. */
    private Monster npc;
    private int npcType = -1, npcLevel, npcAtk, npcDef, npcDex, npcAgl, npcGold, npcWait, npcTopic, npcPrice, npcHaggles, npcNameIndex;
    private boolean npcHostile, npcTalked, heroWanted;
    /** Calling out and coming to the rescue (0x429a50, 0x42a090): called this floor, turns left waiting, rescuing. */
    private boolean npcCalled, npcRescuing;
    /**
     * The rescue as the original keeps it: the helping mode (+0x124 bit 0x100), which stays on once set; the
     * rescue declared and not yet over (+0x134 bit 2, npcRescuing); the thanks owed once it is (bit 8); and the
     * count of turns it has had something to say from a distance (0x488348), which spaces a repeated shout.
     */
    private boolean npcHelping, npcThanks;
    private int npcShouts;
    /**
     * Whether a marked monster was left when everyone had last acted. The original's adventurers plan before the
     * turn's talking is done (0x408668, then 0x432b2a); here the talking comes first, so it goes by how things
     * stood before the hero's own action, and a rescue the hero ends with a blow is still closed by the plan.
     */
    private boolean marksLeft;

    /** With no marked monster left the plan closes the rescue (0x428792): the thanks are owed, and its regard rises by the hero's own charm. */
    private void closeRescue() {
        if (!npcRescuing) return;
        npcRescuing = false;
        npcThanks = true;
        people[npcType].liking += 16 + chrMod;
    }

    private boolean anyMarked() {
        for (Monster m : monsters) if (m.marked && m.dyingAt < 0) return true;
        return false;
    }
    /** Whether one that turned on the hero has said why on this floor (0x48c314, cleared with the floor's block at 0x4537f4). */
    private boolean npcDeclared;
    /** Test hook: whether the hostile adventurer's word has been said on this floor. */
    public boolean adventurerDeclared() { return npcDeclared; }
    /** Test hook: the word is out that the hero fights adventurers. */
    public void setWanted(boolean on) { heroWanted = on; }
    private int npcHoldTurns;
    private final List<Item.Thing> npcPack = new ArrayList<>();
    /**
     * Into the adventurer's pack (+0x8c, 24 places): each of the original's routines takes the first free place,
     * and since the pack closes up after every talk (0x41f6e0 at 0x42a527) that is always the one after the last
     * thing held. False with all 24 taken.
     */
    private boolean npcTake(Item.Thing t) {
        if (npcPack.size() >= PACK_SIZE) return false;
        npcPack.add(t);
        return true;
    }

    private void npcDrop(Item.Thing t) { npcPack.remove(t); }
    private Item.Thing npcItem, npcWants;
    private String npcText = "";
    private boolean npcThree;
    private Sheet npcSheet;

    public Monster adventurer() { return npc; }
    public String lastMessage() { return message; }
    public int askedNpcPrice() { return npcPrice; }
    /** Test hooks: what the adventurer is asking for, and whether Fei holds the hero's wand. */
    public Item.Thing askedFor() { return npcWants; }
    public int askedTopic() { return npcTopic; }
    /** Test hooks: the one-in-ten roll for the walk always comes up; Baian's parting gift for a depth; a step of the adventurer's. */
    private boolean escortAlways;
    public void setEscortAlways(boolean on) { escortAlways = on; }
    public Item.Thing baianGiftFor(int depth) {
        baianDepth = depth;
        return baianGift();
    }
    public void adventurerStep(int dir) { npcStep(dir); }
    public Item.Thing askedThing() { return npcWants; }
    public Item.Thing offeredThing() { return npcItem; }
    public boolean heroWears(Item.Thing t) { return worn(t); }
    public String companionName() { return mateName(); }
    public boolean rescueOn() { return npcRescuing; }
    public boolean thanksOwed() { return npcThanks; }
    public boolean adventurerHelping() { return npcHelping; }
    public String shownName(Item.Thing t) { return describe(t); }
    public void takeHere() { pickUp(); }
    public String adventurerName() { return npcName(); }
    public void learn(Item.Thing t) { identify(t); }
    /** Test hook: a monster dies by a hand with this LUCK, the hero's side's or not. */
    public void fell(Monster m, int killerLuck, boolean ours) { dropFrom(m, killerLuck, ours); }
    public int killsOf(int kind) { return kills[kind]; }
    public void clearLying(int x, int y) {
        for (int i = lying.size() - 1; i >= 0; i--) {
            if (lyingAt.get(i)[0] != x || lyingAt.get(i)[1] != y) continue;
            lying.remove(i);
            lyingAt.remove(i);
        }
    }
    public void layAt(Item.Thing t, int x, int y) {
        lying.add(t);
        lyingAt.add(new int[]{x, y});
    }
    public boolean escortOffered() { return npcEscortOffer; }
    public void learnKind(int id) { kindKnown[id] = true; }
    /** Test hook: one of Wino's workings, gone well or badly. */
    public void winoWorks(int r, boolean works) { wino(r, works); }
    public void setAtkMod(int v) { atkMod = v; }
    public int atkMod() { return atkMod; }
    public int baseAtk() { return START_ATK[heroClass]; }
    public void keepOnly(Item.Thing keep) {
        for (Item.Thing t : new ArrayList<>(pack)) if (t != keep) pack.remove(t);
        if (armour != keep) armour = null;
        if (shield != keep) shield = null;
        if (weapon != keep) weapon = null;
        ring1 = ring2 = hand = null;
    }
    public int luck() { return luck; }
    public int adventurerType() { return npcType; }
    public Person person(int type) { return people[type]; }
    public boolean adventurerHostile() { return npcHostile; }
    public List<Item.Thing> adventurerPack() { return npcPack; }
    public String question() { return state == ASK_STAIRS && askKind == ASK_NPC ? npcText : ""; }

    private boolean npcAt(int x, int y) { return npc != null && npc.dyingAt < 0 && npc.x == x && npc.y == y; }
    private String npcName() { return npcType == WANDERER ? Lang.WANDERERS[lang][npcNameIndex] : Lang.PEOPLE[lang][npcType]; }

    /** Test hook: put an adventurer of a type on a tile. */
    /** For the checks: the adventurer's turn alone, nobody else's. */
    public void letAdventurerAct() { npcAct(); }

    public void putAdventurer(int type, int x, int y) { makeAdventurer(type, x, y); }

    /** Who turns up on a new floor (0x4281d0): one time in five above floor 26, never with the Elder Blaze. */
    private void maybeAdventurer() {
        if (npcEscort && npc != null && npc.dyingAt < 0 && !heroWanted) {
            // an escort comes along to every new floor, beside the hero; no one else turns up (0x428258)
            npcForgetsWay();
            for (int d = 0; d < 8; d++) {
                int x = px + Dungeon.DX[d], y = py + Dungeon.DY[d];
                if (!map.walkable(x, y) || squireAt(x, y) || monsterAt(x, y) != null) continue;
                npc.x = npc.fromX = x;
                npc.y = npc.fromY = y;
                break;
            }
            if (floor != SHOP) return;
            escortArrives();
        }
        npcEscort = false;
        npc = null;
        npcType = -1;
        npcPack.clear();
        if (floor == SHOP) {
            // the shopkeeper stands behind his counter
            int[] room = map.room(map.shopRoom);
            for (int tries = 0; tries < 40 && npc == null; tries++) {
                int x = room[0] + 1, y = rnd(4) + room[3] / 2 + room[1] - 2;
                if (map.walkable(x, y) && !(x == px && y == py)) makeAdventurer(KEEPER, x, y);
            }
            return;
        }
        if (floor >= 26 || hasBlaze() || rnd(5) != 0 || map.roomCount() == 0) return;
        int t = rnd(6);
        if (t == 5) t = WANDERER;
        // in the room the hero starts in
        for (int k = 0; k < map.roomCount(); k++) {
            if (!inRoom(k, px, py)) continue;
            int[] room = map.room(k);
            for (int tries = 0; tries < 200; tries++) {
                int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
                if (!freeFor(null, x, y) || itemAt(x, y) || (x == map.exitX && y == map.exitY)) continue;
                makeAdventurer(t, x, y);
                return;
            }
        }
    }

    /** Build one (0x427c70): a few levels above the hero, carrying things to trade, wearing nothing. */
    private void makeAdventurer(int type, int x, int y) {
        npcType = type;
        npcNameIndex = rnd(Lang.WANDERERS[0].length);
        npcLevel = Math.min(29, level + 3 + rnd(2));
        npcCh = 102;
        int hp = 22;
        for (int l = 2; l <= npcLevel; l++) hp = Math.min(MAX_HP, hp + rr((l + 3) / 5, l / 3 + 2));
        npc = new Monster(monsterTable.kinds.get(SQUIRE_KIND), x, y, 1);
        npc.maxHp = npc.hp = hp;
        // as read, its fighting numbers are a copy of the companion's at that moment
        npcAtk = mate.atk();
        npcDef = mate.def();
        npcDex = mate.dex();
        npcAgl = mate.agl();
        if (type == WANDERER && people[type].grudge) npcAtk += level / 4;
        npcGold = rnd(Math.max(1, level)) * 100;
        npcPack.clear();
        for (int n = 0; n < level / 2 + 4; n++) {
            Item.Thing t = items.roll(rnd, Math.max(1, floor), luckNow());
            if (t.kind.category == Item.GOLD) npcGold += t.count;
            else if (t.kind.category != Item.CHEST) npcTake(t);
        }
        // the pack is tidied as it is filled (0x42801a): like things start in one pile
        tidy(npcPack);
        if (type == KEEPER) {
            // how the keeper takes to the hero's title (0x428588)
            Person k = people[KEEPER];
            int g = title / 10;
            k.liking = Math.max(0, Math.min(1000, k.liking + (g == 0 ? title % 10 * 15 : g == 5 || g == 6 ? -200 : g == 9 ? 120 : 50)));
            keeperGreeted = false;
        }
        npcHostile = type != KEEPER && (heroWanted || people[type].grudge || (type <= TAMER && people[type].liking < 100));
        if (npcHostile) heroWanted = true;
        npcTalked = false;
        npcDazed = 0;
        npcStill = npcDazedTurns = false;
        npcSpeed = 0;
        npcInt = mate.intl();
        npcWait = 0;
        npcSheet = new Sheet(p, "N00" + type);
        npcForgetsWay();
    }

    private void npcForgetsWay() {
        java.util.Arrays.fill(npcBeen, 0);
        npcWalked = npcSure = 0;
    }

    /** What it is on its way to: a cell, or -1 for the hero, who moves. Where it has been counts for one goal only. */
    private int npcGoal = -1;

    private void npcMakesFor(int goal) {
        if (goal != npcGoal) npcForgetsWay();
        npcGoal = goal;
    }

    private void npcStep(int dir) {
        int nx = npc.x + Dungeon.DX[dir], ny = npc.y + Dungeon.DY[dir];
        if (occupant(nx, ny) != 0) return;
        npc.fromX = npc.x;
        npc.fromY = npc.y;
        npc.x = nx;
        npc.y = ny;
        npc.facing = dir;
        npc.movedAt = clock;
        // it takes what it walks over, except chests (0x41dc80); the magician takes nothing, the scholar only scrolls
        for (int i = 0; i < lying.size(); i++) {
            int[] at = lyingAt.get(i);
            Item.Thing t = lying.get(i);
            if (at[0] != nx || at[1] != ny || t.forSale || t.stuck || t.kind.category == Item.CHEST || t.kind.category == Item.ELDER_BLAZE) continue;
            if (npcType == WINO || (npcType == TAMER && t.kind.category != Item.SCROLL)) continue;
            if (t.kind.category == Item.GOLD) npcGold += t.count;
            // it joins a pile of its kind if there is one (0x41df4e); otherwise, with all 24 places taken, the
            // thing is left lying (0x41e093); gold is always taken
            else if (!joinPile(npcPack, t) && !npcTake(t)) break;
            lying.remove(i);
            lyingAt.remove(i);
            break;
        }
    }

    /**
     * The adventurer heads for a cell: straight, the cell its waypoint, or by the route builder (0x428640). With the
     * hero for goal, ahead is the way the planner takes the goal to be bound: the adventurer's own facing when it
     * comes for the hero (0x42875c), the hero's for an escort (0x428e4c). For a thing or a monster it is -1.
     */
    private void npcToward(int tx, int ty, boolean straight, int ahead) {
        npc.targetX = tx;
        npc.targetY = ty;
        if (straight) {
            npc.wayX = tx;
            npc.wayY = ty;
        } else {
            npc.wayX = npc.x;
            npc.wayY = npc.y;
            route(npc, tx, ty, ahead & 7);
        }
        if (ahead >= 0) {
            npcMakesFor(-1);
            if (npcCircles(tx, ty) && npcShortest(tx, ty)) return;
        }
        npcGo();
    }

    /**
     * One step toward its waypoint, by the original's step and detour. That detour can lead round and round a wall, a
     * fire or a sign for ever, in the original too; here somebody who has come no nearer to the same waypoint for
     * PATIENCE turns takes the shortest way to it instead. Ours, not the original's.
     */
    private void npcGo() {
        int far = Math.max(Math.abs(npc.wayX - npc.x), Math.abs(npc.wayY - npc.y));
        if (npc.wayX != npcLegX || npc.wayY != npcLegY) {
            npcLegX = npc.wayX;
            npcLegY = npc.wayY;
            npcNearest = far;
            npcLost = 0;
        } else if (far < npcNearest && npcLost < PATIENCE) {
            npcNearest = far;
            npcLost = 0;
        } else {
            npcLost++;
        }
        if (npcLost >= PATIENCE && far > 1 && npcShortest(npc.wayX, npc.wayY)) return;
        npcActs(routeStep(npc, MOVER_ADVENTURER, npc.x, npc.y, npc.wayX, npc.wayY));
    }

    /** One step of the shortest way to a cell, round whoever stands in it; false when there is none. */
    private boolean npcShortest(int tx, int ty) {
        boolean[][] taken = new boolean[Dungeon.SIZE][Dungeon.SIZE];
        taken[px][py] = true;
        if (squire != null && squire.dyingAt < 0) taken[squire.x][squire.y] = true;
        for (Monster m : monsters) if (m.dyingAt < 0) taken[m.x][m.y] = true;
        List<Integer> way = map.path(npc.x, npc.y, tx, ty, taken);
        if (way.isEmpty() || occupant(npc.x + Dungeon.DX[way.get(0)], npc.y + Dungeon.DY[way.get(0)]) != 0) return false;
        npcStep(way.get(0));
        return true;
    }

    /**
     * Whether somebody on the way to the hero or to a wanderer's goal goes round in circles: back on a cell it left within the last LOOP turns
     * and no nearer than it was there. The original's planner can swing between two waypoints for ever (its own code
     * never arrives on 9 of 120 floors); from here on it takes the shortest way until it should have arrived. Ours.
     */
    private boolean npcCircles(int tx, int ty) {
        int cell = npc.x * Dungeon.SIZE + npc.y, far = map.path(npc.x, npc.y, tx, ty).size();
        int ago = ++npcWalked - npcBeen[cell];
        if (npcSure > 0) npcSure--;
        else if (npcBeen[cell] > 0 && ago > 1 && ago <= LOOP && far >= npcBeenFar[cell]) npcSure = far + 5;
        npcBeen[cell] = npcWalked;
        npcBeenFar[cell] = far;
        return npcSure > 0;
    }

    private static final int LOOP = 100;
    private final int[] npcBeen = new int[Dungeon.SIZE * Dungeon.SIZE], npcBeenFar = new int[Dungeon.SIZE * Dungeon.SIZE];
    private int npcWalked, npcSure;

    private static final int PATIENCE = 12;
    private int npcLegX = -1, npcLegY = -1, npcNearest, npcLost;

    /** A wanderer's goal or waypoint with a fire, a sign or a wall on it moves to the nearest cell one can stand on (ours). */
    private void npcSettle() {
        if (!map.walkable(npc.targetX, npc.targetY)) {
            int[] n = map.nearest(npc.targetX, npc.targetY, Dungeon.ANY);
            npc.targetX = n[0];
            npc.targetY = n[1];
        }
        if (!map.walkable(npc.wayX, npc.wayY)) {
            int[] n = map.nearest(npc.wayX, npc.wayY, Dungeon.ANY);
            npc.wayX = n[0];
            npc.wayY = n[1];
        }
    }

    private void npcActs(int a) {
        if (a < 8) npcStep(a);
        else npc.facing = a & 7;
    }

    /**
     * Wandering (0x428e80): on to the waypoint, a new waypoint on reaching it,
     * and on reaching the goal the nearest thing lying in the same room or
     * passage, or else a new goal as a wandering monster picks one.
     */
    private void npcWander() {
        if (npc.targetX < 0) {
            npc.targetX = npc.wayX = npc.x;
            npc.targetY = npc.wayY = npc.y;
        }
        // a goal somebody stands on is as good as reached from beside it: there is no getting onto it, and the
        // original's walker goes round and round it until they move (ours)
        boolean there = Math.max(Math.abs(npc.x - npc.targetX), Math.abs(npc.y - npc.targetY)) == 1 && someoneOn(npc.targetX, npc.targetY);
        if (!there && (npc.x != npc.targetX || npc.y != npc.targetY)) {
            // bound the way it last went itself (0x428ee6 passes its own +0x120)
            if (npc.x == npc.wayX && npc.y == npc.wayY) route(npc, npc.targetX, npc.targetY, npc.facing & 7);
            npcSettle();
            npcMakesFor(npc.targetX * Dungeon.SIZE + npc.targetY);
            if (npcCircles(npc.targetX, npc.targetY) && npcShortest(npc.targetX, npc.targetY)) return;
            npcGo();
            return;
        }
        // the nearest thing in growing squares round it, taken only in its own region (0x4291a0)
        int region = map.region(npc.x, npc.y);
        if (npcType != WINO) {
            for (int r = 0; r < 40; r++) {
                for (int cx = npc.x - r; cx <= npc.x + r; cx++) {
                    for (int cy = npc.y - r; cy <= npc.y + r; cy++) {
                        int i = lyingIndex(cx, cy);
                        if (i < 0) continue;
                        Item.Thing t = lying.get(i);
                        if (map.region(cx, cy) != region) continue;
                        if (t.kind.category == Item.CHEST || t.kind.category == Item.ELDER_BLAZE || t.forSale || t.stuck) continue;
                        if (npcType == TAMER && t.kind.category != Item.SCROLL) continue;
                        if (cx == npc.x && cy == npc.y) continue;
                        // a full pack leaves it lying: walking to it would only lead back and forth (ours)
                        if (t.kind.category != Item.GOLD && npcPack.size() >= PACK_SIZE) continue;
                        // nor can one with somebody standing on it be had (ours)
                        if (someoneOn(cx, cy)) continue;
                        npcToward(cx, cy, true, -1);
                        return;
                    }
                }
            }
        }
        npc.wayX = npc.x;
        npc.wayY = npc.y;
        npc.facing = npc.facing & 7;
        wanderTarget(npc);
        npcSettle();
        npcGo();
    }

    /** The hero, the companion or a monster on a cell. */
    private boolean someoneOn(int x, int y) { return x == px && y == py || squireAt(x, y) || monsterAt(x, y) != null; }

    private int lyingIndex(int x, int y) {
        for (int i = 0; i < lyingAt.size(); i++) if (lyingAt.get(i)[0] == x && lyingAt.get(i)[1] == y) return i;
        return -1;
    }

    /** The shopkeeper shuffles along behind his counter or stands facing the shop (0x4287f1). */
    private void keeperShuffles() {
        int d = rnd(8);
        d = detour(npc.x, npc.y, d, d);
        int cx = npc.x + Dungeon.DX[d], cy = npc.y + Dungeon.DY[d];
        int behind = cx + 1 < Dungeon.SIZE && cx + 1 >= 0 && cy >= 0 && cy < Dungeon.SIZE ? map.decor[cx + 1][cy] : 0;
        if (behind >= 0x46 && behind <= 0x48 && occupant(cx, cy) == 0) npcStep(d);
        else npc.facing = 3;
    }

    /**
     * One blow between two characters. The chance (0x401de0): CH (halved blind or confused), luck and twice DEX,
     * less a quarter two-handed and an eighth with the great axe, less the target's luck and twice its AGL; below
     * 0 is 1; a target that cannot move (status 0x257) makes it 100; the dodge scroll always saves the target, and
     * failing that the sure-hit scroll always lands. The damage (0x401f00): ATK with the weapon counted, less the
     * target's DEF cut by where the blow lands (table 0x4021ec), a critical weighed by the plain totals. Returns
     * -1 for a miss, else the damage before the attacker's CH is charged and the roll made.
     */
    private int duel(int chv, boolean dazed, int dex, int luckA, Item.Thing wpn, int atk, boolean sure,
                     int defence, int agl, int luckT, boolean targetStill, boolean targetDodges,
                     int targetFacing, int fromDx, int fromDy) {
        return duelWith(chv, dazed, dex, luckA, wpn, atk, atk, 0, sure, defence, agl, luckT, targetStill, targetDodges,
                targetFacing, fromDx, fromDy);
    }

    /**
     * The same with the power given apart from the plain ATK the critical weighs, and something more taken off the
     * chance: a knife from the hand has its own power (0x401f6f) and, for anyone but an archer, loses the thrower's
     * own luck and twice their own AGL (0x401e94, as compiled).
     */
    private int duelWith(int chv, boolean dazed, int dex, int luckA, Item.Thing wpn, int power, int atk, int less, boolean sure,
                         int defence, int agl, int luckT, boolean targetStill, boolean targetDodges,
                         int targetFacing, int fromDx, int fromDy) {
        boolean two = wpn != null && wpn.kind.twoHanded(), axe = wpn != null && wpn.kind.icon == Item.ICON_GREAT_AXE;
        int chance = (dazed ? chv / 2 : chv) + luckA + 2 * dex;
        if (two) chance -= chance / 4;
        if (axe) chance -= chance / 8;
        chance += -luckT - 2 * agl - less;
        if (chance < 0) chance = 1;
        if (targetStill) chance = 100;
        if (targetDodges) return -1;
        if (!sure && rr(0, 100) > chance) return -1;
        if (two) power += power / 3;
        if (axe) power += power / 8;
        return Math.max(0, duelDamage(power, atk, defence, targetFacing, fromDx, fromDy));
    }

    /** The harm of a blow between two characters before CH is charged and the roll made (0x402043..0x402168). */
    private int duelDamage(int power, int atk, int defence, int targetFacing, int fromDx, int fromDy) {
        int rel = landsOn(targetFacing, fromDx, fromDy);
        int damage = power - (CHAR_FACING_CUT[rel] == 0 ? defence : defence - defence / CHAR_FACING_CUT[rel]);
        if (rnd(110) > defence / 5 - atk / 5 + 100) damage = damage < 0 ? rr(1, 5) : damage + damage / 5;
        return damage;
    }

    /** An adventurer's CH (+0x3c): 102 as it is made (0x427d01), spent by its blows and won back a turn at a time like anyone's. */
    private int npcCh = 102;

    /** The adventurer's turn (0x427710, 0x428640), before the monsters'. */
    /** Test hook: the adventurer stands still. */
    private boolean npcPinned;
    public void pinAdventurer(boolean on) { npcPinned = on; }
    /** Test hook: the adventurer turns on the hero. */
    public void angerAdventurer() { turnHostile(); }
    /** Test hooks: 1 hasted, 2 slowed; paralysed or asleep. */
    public int adventurerSpeed() { return npcSpeed; }
    public boolean adventurerStill() { return npcStill; }
    public boolean unknown(Item.Thing t) { return unidentified(t); }
    public int floorKindCount() { return floorKinds.size(); }

    private void npcAct() {
        // each turn, before it plans, the regard of whoever is on the floor is brought back within 0 and 1000 (0x4276bf)
        if (npc != null && npcType >= 0) people[npcType].liking = Math.max(0, Math.min(1000, people[npcType].liking));
        if (npc == null || npc.dyingAt >= 0 || npcPinned) return;
        // one action a turn, two when hasted; slowed, none on the turns its timer is even (0x427819..0x427843)
        int acts = npcSpeed == 1 ? 2 : 1;
        if (npcSpeed == 2 && npcDazed % 2 == 0) acts--;
        for (int a = 0; a < acts && npc != null && npc.dyingAt < 0; a++) npcActOnce();
        // haste is spent with the second action, for an adventurer as for a monster (0x40fb94)
        if (npcSpeed == 1) npcSpeed = 0;
    }

    /** The weakest monster on a tile beside the adventurer that is not passing for something else (0x426890). */
    private Monster weakestBeside() {
        Monster weakest = null;
        for (int d = 0; d < 8; d++) {
            Monster m = monsterAt(npc.x + Dungeon.DX[d], npc.y + Dungeon.DY[d]);
            if (m != null && !m.disguised && (weakest == null || m.hp < weakest.hp)) weakest = m;
        }
        return weakest;
    }

    /** The adventurer's blow at a monster beside it. */
    private void npcStrikes(Monster target) {
        int d = directionTo(target.x - npc.x, target.y - npc.y);
        if (d >= 0) npc.facing = d;
        long t0 = Math.max(clock, blowCursor), lands = t0 + HIT_MS;
        npc.attackedAt = t0;
        blowCursor = t0 + ATTACK_MS;
        // as compiled (0x4044c9, 0x404514): the chance is worked out for the HERO and the damage for the
        // COMPANION, stance, place and CH and all, whoever the adventurer is
        if (!heroHits(target, false)) return;
        Scene before = scene();
        int damage = mateBlow(target);
        target.barHp = clock < target.barUntil ? target.barHp : target.hp;
        target.barUntil = lands;
        target.hp -= damage;
        pop(target.x, target.y, damage, false, false, lands);
        blowCursor = lands + REACT_MS;
        if (target.hp <= 0) {
            // a monster an adventurer defeats gives nobody experience
            target.dyingAt = lands;
            blowCursor = lands + DIE_MS;
            spoils(target, LUCK, false, false, false);
        } else {
            target.hurtAt = lands;
        }
        unveil(before, lands);
    }

    private void npcActOnce() {
        if (npcStill || npcDazedTurns) {
            // paralysed or asleep it does nothing; confused it only turns about (0x427a3b: the step it picks is
            // overwritten by a turn, as compiled)
            if (!npcStill) {
                for (int k = 0; k < 8; k++) rnd(8);
                npc.facing = rnd(8);
            }
            return;
        }
        if (npcType == KEEPER && !npcHostile) {
            keeperShuffles();
            return;
        }
        if (npcHostile) {
            // it comes straight for the hero from anywhere and never runs
            if (status == ST_INVISIBLE) return;
            if (beside(npc.x, npc.y, px, py)) {
                int d = directionTo(px - npc.x, py - npc.y);
                if (d >= 0) npc.facing = d;
                Scene before = scene();
                npc.attackedAt = Math.max(clock, blowCursor);
                landing = npc.attackedAt + HIT_MS;
                landed = false;
                blowSaying = true;
                monsterCritical = false;
                int damage = duel(npcCh, false, npcDex, LUCK, null, npcAtk, false, heroDef(), heroAgl(), luckNow(),
                        helpless() || status == ST_CONFUSED || heldBy != null, dodgeAll, facing, npc.x - px, npc.y - py);
                if (damage >= 0) {
                    // the blow costs the striker CH, and one that empties it does nothing (0x4021a1)
                    npcCh -= damage / (npcLevel + 1);
                    if (npcCh < 0) {
                        npcCh = 0;
                        damage = 0;
                    }
                    damage = Math.min(99, rr(2 * (damage / 3), damage));
                    // a blow that lands wakes a sleeper, whatever harm it goes on to do (0x4021ae clears flag 0x40
                    // of the one struck; the timer runs on)
                    if (status == ST_ASLEEP) status = ST_NORMAL;
                }
                if (damage < 0) {
                    sound("miss");
                } else if (damage == 0 || onForceField()) {
                    sound("no_damage");
                } else {
                    hurtHero(damage, null);
                }
                unveil(before, landing);
                blowCursor = Math.max(npc.attackedAt + ATTACK_MS, landing + (landed ? REACT_MS : 0));
                landing = -1;
                blowSaying = false;
            } else {
                npcToward(px, py, false, npc.facing);
            }
            return;
        }
        // Helping the hero (0x4286ba): while any monster of the rescue lives it strikes the weakest beside it, or
        // else runs to the hero, however hurt it is itself. With none left the rescue is over: the thanks are
        // owed and its regard rises by the hero's own charm. The mode itself stays on.
        if (npcHelping) {
            if (anyMarked()) {
                Monster beside = weakestBeside();
                if (beside != null) npcStrikes(beside);
                else npcToward(px, py, false, npc.facing);
                return;
            }
            closeRescue();
        }
        // running from a monster when badly hurt; the scholar always runs
        if (npc.hp < npc.maxHp / 3 || npcType == TAMER) {
            // from the nearest monster within 15 that has given chase (move word 0x200), by the flight route
            Monster threat = null;
            int bestD = 1 << 30;
            for (Monster m : monsters) {
                if (m.dyingAt >= 0 || (m.moveWord & 0x200) == 0 || Math.abs(m.x - npc.x) > 15 || Math.abs(m.y - npc.y) > 15) continue;
                int d = Math.abs(m.x - npc.x) + Math.abs(m.y - npc.y);
                if (d < bestD) {
                    bestD = d;
                    threat = m;
                }
            }
            if (threat != null) {
                fleeRoute(npc, threat.x, threat.y);
                npcActs(routeStep(npc, MOVER_ADVENTURER, npc.x, npc.y, npc.wayX, npc.wayY));
                return;
            }
        }
        // near the hero and in good shape it fights at the hero's side
        if (npc.hp >= npc.maxHp / 10 * 8 && Math.abs(npc.x - px) < 10 && Math.abs(npc.y - py) < 10) {
            Monster weakest = weakestBeside();
            if (weakest != null) {
                npcStrikes(weakest);
                return;
            }
            for (int k = 0; k < 10; k++) {
                for (int cx = px - k; cx <= px + k; cx++) {
                    for (int cy = py - k; cy <= py + k; cy++) {
                        Monster m = monsterAt(cx, cy);
                        if (m == null || m.disguised) continue;
                        npcToward(cx, cy, true, -1);
                        return;
                    }
                }
            }
        }
        if (npcEscort) {
            // an escort keeps to the tile behind the hero
            int back = (facing + 4) % 8, bx = px + Dungeon.DX[back], by = py + Dungeon.DY[back];
            if (!map.walkable(bx, by) || monsterAt(bx, by) != null || squireAt(bx, by)) {
                if (beside(npc.x, npc.y, px, py)) return;
                bx = px;
                by = py;
            }
            if (npc.x != bx || npc.y != by) npcToward(bx, by, Math.abs(px - npc.x) < 8 && Math.abs(py - npc.y) < 8, facing);
            return;
        }
        // one that has called out stands facing the hero until they come or it gives up (0x429a50)
        if (npcHoldTurns > 0) {
            int d = directionTo(Integer.signum(px - npc.x), Integer.signum(py - npc.y));
            if (d >= 0) npc.facing = d;
            return;
        }
        // otherwise it wanders from room to room, going for things lying where it is
        npcWander();
    }

    /** Once a turn: the wait between talks runs down, and it speaks when the hero stands beside it with no monster near (0x429930). */
    private void npcUpkeep() {
        if (npc == null || npc.dyingAt >= 0 || npcType == KEEPER || state != DUNGEON) return;
        Person regard = people[npcType];
        // What it will speak of is chosen afresh every turn (0x429560, called from 0x432b66): unless the hero is
        // wanted, its dealings on this floor are done, it is being escorted or it bears a grudge, one turn in ten
        // the subject is the walk to the next shop, for one who has met the hero before and likes them above 500;
        // the nameless adventurer never asks. On every other turn its usual subject takes the place of that, so
        // the walk is offered only when it speaks on such a turn, and never once the floor's dealing is over.
        npcEscortOffer = false;
        if (!heroWanted && !npcHostile && !npcTalked && !npcEscort && !regard.grudge) {
            boolean tenth = rnd(10) == 0 || escortAlways;
            npcEscortOffer = tenth && regard.liking > 500 && npcType != WANDERER && regard.met > 0;
        }
        // under ten cells either way: the caller lets it speak from a distance only then (0x4299d4, 0x4299e7)
        boolean near = Math.abs(npc.x - px) < 10 && Math.abs(npc.y - py) < 10;
        // one that has turned on the hero says why, once a floor (0x429b91, 0x429cd9, 0x429deb, 0x429ed8, 0x429fd7;
        // marker 0x48c314): from a distance, never from beside the hero, with no monster by it, and not when its
        // dealings are done (0x429a6a). A grudge comes first, and is Baian's line whoever speaks (each of the four
        // has one, 0x471120..0x471148, never used); the nameless adventurer is not asked about a grudge. Then the
        // bounty for a hero with a killer's title, else "your things are mine", each by who speaks.
        if (npcHostile && !npcDeclared && near && !beside(npc.x, npc.y, px, py) && nearestTo(npc.x, npc.y, 2) == null
                && !(npcTalked && npcType != WANDERER) && heroHp > 0) {
            npcDeclared = true;
            int w = npcType == FEI ? 1 : npcType == TAMER ? 2 : npcType == WINO ? 3 : 0;
            tell(npcType <= WINO && regard.grudge ? Lang.NPC_GRUDGE[lang] : title / 10 == 5 ? Lang.NPC_BOUNTY[lang][w] : Lang.NPC_ROB[lang][w]);
        }
        // Coming to the rescue (0x42a090, from 0x429a50). It is weighed only on a turn the adventurer may speak
        // from a distance: its wait run out, itself able to act, not beside the hero but under ten cells off,
        // no monster within two cells of it, its dealings on this floor not done. Then, itself at half its HP
        // or more and liking the hero above 200, with the hero below a third of theirs: every monster within
        // two cells of the hero is marked and set to give chase, and with any marked it is helping. This is
        // weighed again each such turn, so monsters that close in later are marked too. It says so the turn the
        // rescue begins, and after that only on every 28th turn it has something to say (0x429b0a).
        boolean dealt = npcTalked && npcType != WANDERER;
        // the hero's own action has just ended the rescue: the original's plan, which comes before this, closes it
        if (npcHelping && marksLeft && !anyMarked() && !npcStill && !npcDazedTurns && !npcHostile) closeRescue();
        boolean over = npcRescuing && !marksLeft;
        boolean able = !(npcStill && !npcSleeping) && !npcDazedTurns;
        boolean fromAfar = (npcWait == 0 || over) && able && near && !beside(npc.x, npc.y, px, py) && nearestTo(npc.x, npc.y, 2) == null;
        boolean rescuing = false;
        if (fromAfar) {
            npcShouts++;
            if (!dealt && !npcHostile && heroHp > 0 && npc.hp >= npc.maxHp / 2 && heroHp < heroMaxHp / 3 && regard.liking > 200) {
                for (Monster m : monsters) {
                    if (m.dyingAt >= 0 || Math.abs(m.x - px) > 2 || Math.abs(m.y - py) > 2) continue;
                    m.marked = true;
                    m.moveWord |= 0x200;
                    rescuing = true;
                }
                if (rescuing) {
                    boolean begins = !npcRescuing;
                    npcHelping = npcRescuing = true;
                    if (begins || npcShouts % 28 == 0) tell(Lang.NPC_RESCUE[lang][Math.min(3, npcType)]);
                }
            }
        }
        // calling out (0x429a50): one with something to say calls once from up to 10 cells away, then waits
        // facing the hero for 27 turns
        if (!rescuing && !npcHostile && !npcEscort && !npcCalled && !npcTalked && near && !beside(npc.x, npc.y, px, py)
                && nearestTo(npc.x, npc.y, 2) == null) {
            npcCalled = true;
            npcShouts = 0;
            npcHoldTurns = 27;
            tell(Lang.NPC_CALL[lang][npcType == FEI ? 1 : npcType == TAMER ? 2 : npcType == WINO ? 3 : 0]);
        }
        if (npcHoldTurns > 0) npcHoldTurns--;
        // a rescue just over does not wait for the count to run down (0x432ba4)
        if (npcWait > 0 && !over) {
            npcWait--;
            return;
        }
        if (npcHostile || !beside(npc.x, npc.y, px, py) || nearestTo(npc.x, npc.y, 2) != null) return;
        int d = directionTo(px - npc.x, py - npc.y);
        if (d >= 0) npc.facing = d;
        npcWait = 12;
        stopWalking();
        talk();
    }

    private String said(int id, Object... args) { return String.format(Lang.SAID[id][lang], args); }

    /** A line the adventurer on the floor, or the keeper, speaks: in the box with the one OK button (0x40f470 mode 0). */
    private void npcSays(int id, Object... args) { tell(said(id, args)); }

    /** The same in the box with YES and NO, where the original asks nothing and does not look at the answer. */
    private void npcSaysTwo(int id, Object... args) { tell(said(id, args), true); }

    /** The first of four lines that differ by who speaks: Baian, Fei, Tamer, Wino (anyone else speaks as Baian). */
    private int byWho(int first) { return first + (npcType >= BAIAN && npcType <= WINO ? npcType : 0); }

    private void npcAsk(int topic, String text, boolean three) {
        text = bare(text);
        if (state == ASK_STAIRS) {
            waiting.addLast(new Waiting(BOX_ASK, text, topic, three));
            return;
        }
        // the prices of Fei and Tamer show what the hero carries (0x42b6eb, 0x42dcba, 0x42dfc6, 0x430d28)
        if (topic >= 4 && topic <= 7) text += goldLine();
        npcTopic = topic;
        npcText = text;
        npcThree = three;
        askKind = ASK_NPC;
        state = ASK_STAIRS;
    }

    /**
     * A thing of the hero's as Baian draws one: one of the 24 places up to 72 times (0x42a9c0, 0x42acaa). For a
     * request it must be neither worn nor cursed; for a swap only what is both worn and cursed is passed over, so
     * a worn thing or a cursed one can be named. The Elder Blaze is drawn like anything else. With a thin pack
     * the draws can all miss, and then he says nothing.
     */
    private Item.Thing drawnFromPack(boolean swap) {
        for (int tries = 0; tries < 72; tries++) {
            int slot = rnd(PACK_SIZE);
            if (slot >= pack.size()) continue;
            Item.Thing t = pack.get(slot);
            if (swap ? worn(t) && t.cursed : worn(t) || t.cursed) continue;
            return t;
        }
        return null;
    }

    /** A thing of his own to give away (0x42a63f): one of his 24 places up to 72 times, nothing cursed. */
    private Item.Thing drawnFromNpc() {
        for (int tries = 0; tries < 72; tries++) {
            int at = rnd(PACK_SIZE);
            if (at >= npcPack.size() || npcPack.get(at).cursed) continue;
            return npcPack.get(at);
        }
        return null;
    }

    /** A worn thing comes off as it leaves the hero's hands (0x405510). */
    private void takeOff(Item.Thing t) {
        if (t == weapon) weapon = null;
        if (t == armour) armour = null;
        if (t == shield) shield = null;
        if (t == ring1) ring1 = null;
        if (t == ring2) ring2 = null;
        if (t == hand) hand = null;
    }

    private void liked(int by) {
        Person who = people[npcType];
        who.liking = Math.max(0, Math.min(1000, who.liking + by));
    }

    /** Small talk by speaker (the nameless adventurer, Baian, Fei, Tamer, Wino): rows of Lang.TALK. */
    private static final int[] TALK_FLOOR = {5, 49, 93, 137, 181}, TALK_MID = {30, 74, 118, 162, 204};
    /** The nine lines for one who has never been below the fourth floor. Wino's seventh says nothing (0x42d824). */
    private static final int[][] TALK_NINE = {{11, 12, 13, 14, 15, 16, 17, 18, 19}, {55, 56, 57, 58, 59, 60, 61, 62, 63},
            {99, 100, 101, 102, 103, 104, 105, 106, 107}, {143, 144, 145, 146, 147, 148, 149, 150, 151},
            {187, 188, 189, 190, 191, 192, -1, 193, 194}};
    /** The five lines drawn after them. Wino's second says nothing, which lets one of his nine through (0x42d848). */
    private static final int[][] TALK_FIVE = {{20, 21, 22, 23, 24}, {64, 65, 66, 67, 68}, {108, 109, 110, 111, 112},
            {152, 153, 154, 155, 156}, {195, -1, 196, 197, 198}};
    /** On the classes, by class number. Baian and Wino have a line about the temple that their tables never reach. */
    private static final int[][] TALK_CLASS = {{25, 26, 27, 28, 29}, {70, 70, 71, 72, 73}, {113, 114, 115, 116, 117},
            {157, 158, 159, 160, 161}, {200, 200, 201, 202, 203}};
    /**
     * From the tenth floor down. Rolls 4 and 5 are only for the 26th floor and below, and 5 is the nameless adventurer's
     * line whoever speaks; three rolls share one line; Wino's table stops at ten of the fourteen rolls.
     */
    private static final int[][] TALK_DEEP = {{37, 38, 39, 40, 41, 42, 44, 43, 44, 44, 45, 46, 47, 48},
            {81, 82, 83, 84, 85, 42, 88, 87, 88, 88, 89, 90, 91, 92}, {125, 126, 127, 128, 129, 42, 132, 131, 132, 132, 133, 134, 135, 136},
            {169, 170, 171, 172, 173, 42, 176, 175, 176, 176, 177, 178, 179, 180}, {211, 212, 213, 214, 215, 42, 218, 217, 218, 218}};

    /**
     * Which line of small talk comes (0x42c2d0 the nameless adventurer, 0x42c730 Baian, 0x42cb90 Fei, 0x42cff0 Tamer,
     * 0x42d450 Wino): one roll of four picks rumours, advice for the floor, or how far the hero has been.
     */
    private int smallTalk() {
        int w = npcType == BAIAN ? 1 : npcType == FEI ? 2 : npcType == TAMER ? 3 : npcType == WINO ? 4 : 0;
        int parting = npcType == FEI ? 1 : npcType == TAMER ? 2 : npcType == WINO ? 3 : 0;
        int regard = people[npcType].liking / 100;
        if (regard < 0 || regard > 10) return parting;
        int line = -1;
        for (;;) {
            int r = rnd(4);
            if (r == 1) {
                // rumours: the nine are drawn first and the five straight after, so the five always win (0x42c5cd)
                if (bestDepth / 5 == 0) line = TALK_NINE[w][rnd(9)];
                int five = TALK_FIVE[w][rnd(5)];
                if (five >= 0) line = five;
                break;
            }
            if (r == 2) {
                if (floor / 5 == 0) {
                    // the classes: never the hero's own, unless still a novice
                    int c = rnd(5);
                    if (heroClass != NOVICE) {
                        do {
                            c = rnd(5);
                        } while (c == heroClass);
                    }
                    line = TALK_CLASS[w][c];
                } else if (floor / 5 == 1) {
                    line = TALK_MID[w] + rnd(7);
                } else {
                    int[] deep = TALK_DEEP[w];
                    for (;;) {
                        int k = rnd(14);
                        if (k >= deep.length) break;
                        if ((k == 4 || k == 5) && floor < 26) continue;
                        line = deep[k];
                        break;
                    }
                }
                break;
            }
            // how far the hero has been before this adventure; deeper than that now, the roll is made again
            if (bestDepth < floor) continue;
            int zone = (bestDepth - 1) / 5;
            // past the 30th floor one home with the Elder Blaze gets the parting line; Wino's test is of a flag
            // that is never set (0x42d510)
            if (zone > 5 && w != 4 && title == 90) break;
            line = TALK_FLOOR[w] + Math.min(zone, 5);
            break;
        }
        return line < 0 ? parting : line;
    }

    /** What an adventurer has to say, by who it is (0x42a320 and the handlers after it). */
    private void talk() {
        Person who = people[npcType];
        String name = npcName();
        npcHoldTurns = 0;
        if (npcEscort) return;
        // The thanks for a rescue open a talk that is not small talk (0x430930, called at 0x42a47e): with no
        // marked monster left the rescue is over here too; the hero's luck rises by one, up to 20; and then
        // the talk goes on to whatever it was going to be.
        if (!(npcTalked && npcType != WANDERER) && !npcHostile) {
            if (npcRescuing && !marksLeft) {
                npcRescuing = false;
                npcThanks = true;
            }
            if (npcThanks) {
                npcThanks = false;
                luck = Math.min(20, luck + 1);
                npcSays(byWho(Lang.R_CLOSE_0));
            }
        }
        if (npcEscortOffer) {
            npcEscortOffer = false;
            npcAsk(9, said(byWho(Lang.E_ASK_0)), false);
            return;
        }
        if (npcTalked) {
            // already dealt with on this floor: small talk, and a long wait before the next (0x42a388). The nameless
            // adventurer has only small talk, and comes back to it after the usual twelve turns (0x4297f1, 0x42a49d)
            if (npcType != WANDERER) npcWait = 100;
            tell(Lang.TALK[smallTalk()][lang]);
            return;
        }
        who.met++;
        switch (npcType) {
            case BAIAN: {
                // he compares how deep each has been, then gives, asks or swaps
                // how deep he says he has been: the low byte of the count of adventures, or this floor if deeper, to 61 (0x42fd0a)
                int mine = Math.max(bestDepth, floor), his = Math.min(61, Math.max((byte) adventures, floor));
                baianDepth = his;
                // he names himself at the first meeting, then one of five lines by who has been deeper, each in a
                // box of its own before anything is offered (0x42fcef, 0x42fd5d, 0x42fdcb)
                if (who.met == 1) npcSays(Lang.B_INTRO, name);
                tell(mine < his ? (his == 61 ? said(Lang.B_DRAGON, his, mine) : said(Lang.B_DEEPER, mine, his))
                        : mine == his ? (floor == mine ? said(Lang.B_SAME_HERE, his) : said(Lang.B_SAME_OTHER, mine))
                        : said(Lang.B_SHALLOWER, bestDepth, his));
                if (mine == his) {
                    // the swap (0x42ac90): the hero's thing is drawn first, and with none drawn he says nothing;
                    // his own is the first thing he holds, and only with none does he say there is nothing to swap
                    npcWants = drawnFromPack(true);
                    npcItem = npcPack.isEmpty() ? null : npcPack.get(0);
                    if (npcWants != null && npcItem == null) npcSays(Lang.B_SWAP_NONE);
                    else if (npcWants != null) npcAsk(3, said(Lang.B_SWAP, describe(npcItem), describe(npcWants)), false);
                } else if (his > bestDepth) {
                    npcItem = drawnFromNpc();
                    if (npcItem != null) {
                        // "Oh well", the offer, and a word when the hero's class cannot use it (0x42a6f9..0x42a7c1)
                        boolean cant = (npcItem.kind.equipment() || npcItem.kind.category == Item.RING)
                                && (npcItem.kind.flags & (1 << Math.max(heroClass - 1, 0))) == 0;
                        npcAsk(1, said(Lang.B_GIVE_PRE) + said(Lang.B_GIVE, describe(npcItem)) + (cant ? said(Lang.B_GIVE_CANT) : ""), false);
                    }
                } else {
                    // the request (0x42a990): nothing worn, nothing cursed; the code that would take a worn
                    // thing off (0x42ab14) is never reached
                    npcWants = drawnFromPack(false);
                    if (npcWants != null) npcAsk(2, said(Lang.B_ASK, describe(npcWants)), false);
                }
                npcTalked = true;
                break;
            }
            case FEI: {
                npcTalked = true;
                Item.Thing oak = null;
                for (Item.Thing t : pack) if (t.kind.id == 93 && named(t)) oak = t;
                if (who.holdsStaff) {
                    // she hands back the wand she took, now a real staff with 20 charges; with no room for it
                    // she says so and keeps it for another day, in a box with YES and NO that asks nothing (0x430b67)
                    if (pack.size() >= PACK_SIZE) {
                        tell(String.format(Lang.get(lang, Lang.STAFF_PACK_FULL), name), true);
                        break;
                    }
                    Item.Thing staff;
                    do {
                        staff = new Item.Thing(items.get(rr(84, 96)));
                    } while (staff.kind.id == 93);
                    staff.charges = 20;
                    // this one staff is marked identified; its kind is not learnt by it (0x430be2)
                    staff.known = true;
                    pack.add(staff);
                    who.holdsStaff = false;
                    saveMeta();
                    tell(String.format(Lang.get(lang, Lang.NPC_STAFF_BACK), name, describe(staff)));
                    after(String.format(Lang.get(lang, Lang.STAFF_GOT), describe(staff)));
                } else if (who.liking > 500 && oak != null) {
                    npcWants = oak;
                    npcPrice = Math.max(1, 1000 - 5 * charm());
                    npcAsk(6, String.format(Lang.get(lang, Lang.NPC_STAFF_ASK), name, npcPrice), false);
                } else if (rnd(4) != 0) {
                    // she offers the dearest thing she has (0x42b070)
                    npcItem = null;
                    int top = 0, regardNow = who.liking;
                    // what a customer is quoted ignores wear, curses and plus values once she likes them well enough
                    int ignore = regardNow >= 600 ? 7 : regardNow >= 400 ? 6 : regardNow >= 200 ? 2 : 0;
                    for (Item.Thing t : npcPack) {
                        if (rnd(1400) > regardNow) {
                            // she passes off worn goods
                            if (t.kind.equipment()) t.durability = 2 * rr(1, 50);
                            else if (t.kind.category == Item.STAFF) t.charges = 2 * rr(1, 4);
                        }
                        if (regardNow > 900 && !t.cursed) {
                            // for a favourite she brings her best
                            if (t.kind.equipment()) {
                                t.durability = 100;
                                t.plus += 2;
                            } else if (t.kind.category == Item.RING && t.plus != 0) {
                                t.plus += 2;
                            } else if (t.kind.category == Item.STAFF) {
                                t.charges = 14;
                            }
                        }
                        int v = price(t, 0x28 | ignore);
                        if ((ignore & 4) != 0) v = v / 2 + v / 2 / 3;
                        if (v > top) {
                            top = v;
                            npcItem = t;
                        }
                    }
                    // her name at the first meeting, one time in three a word on how she deals with this customer
                    // (table 0x42b910 by regard / 100), then the market, before she looks at her stock (0x42b0ed..0x42b205)
                    if (who.met == 1) npcSays(Lang.F_INTRO, name);
                    if (rnd(3) == 0) {
                        int band = who.liking / 100;
                        tell(Lang.FEI_HONESTY[lang][band == 1 ? 1 : band == 4 ? 2 : band == 6 ? 3 : band == 8 ? 4 : 0]);
                    }
                    marketRemark(true);
                    if (npcItem == null) {
                        npcSays(Lang.F_SOLD_OUT);
                        break;
                    }
                    if (pack.size() >= PACK_SIZE) {
                        npcSays(Lang.F_FULL);
                        break;
                    }
                    int f = who.liking, k = f <= 500 ? (f - 500) / 100 : -((f - 500) / 100);
                    npcPrice = top + top / 3;
                    npcPrice += k * (npcPrice / 20);
                    // the offer at the full price; on her whim the half price follows it in the same box
                    // (0x42b5ed, then "%s%s" with the second line at 0x42b6b3..0x42b6d8)
                    String offer = said(Lang.F_OFFER, describe(npcItem), npcPrice);
                    boolean half = rnd(200) < charm();
                    if (half) npcPrice = (npcPrice + 2) / 2;
                    npcPrice = Math.max(1, npcPrice);
                    npcHaggles = rnd(f / 200) + 1;
                    npcAsk(4, half ? offer + gap() + said(Lang.F_HALF, npcPrice) : offer, true);
                } else {
                    // She values everything the hero carries but what is both worn and cursed, at half its
                    // worth, then draws a pack slot up to 48 times until one holds something of value
                    // (0x42d9b5..0x42da35): worn things and cursed things can be asked for, the Elder Blaze too.
                    // with all 24 of her own places taken she first throws away what is in the last (0x42d990),
                    // whether or not anything is then bought
                    if (npcPack.size() >= PACK_SIZE) npcDrop(npcPack.get(PACK_SIZE - 1));
                    npcWants = null;
                    for (int tries = 0; tries < 48 && npcWants == null; tries++) {
                        int slot = rnd(PACK_SIZE);
                        if (slot >= pack.size()) continue;
                        Item.Thing t = pack.get(slot);
                        if ((worn(t) && t.cursed) || price(t, 8) / 2 == 0) continue;
                        npcWants = t;
                    }
                    // her name at the first meeting and the market first (0x42d8dd..0x42d96d)
                    if (who.met == 1) npcSays(Lang.F_INTRO, name);
                    marketRemark(false);
                    if (npcWants == null) {
                        npcSays(Lang.F_BUY_NONE);
                        break;
                    }
                    int f = who.liking, k = f > 500 ? (f - 500) / 100 : -(f / 100);
                    npcPrice = price(npcWants, 8) / 2;
                    npcPrice += npcPrice / 3;
                    npcPrice = Math.max(1, npcPrice + k * (npcPrice / 10));
                    npcHaggles = rnd(f / 200) + 1;
                    // one box: the offer, a word on the piece when its kind of goods is the dear or the cheap one
                    // (the cheap word is written over the dear one, 0x42db8b, 0x42dbc3), and on her whim the
                    // better price after them (0x42dc7a..0x42dc9f)
                    String bid = said(Lang.F_BUY_OFFER, describe(npcWants), npcPrice);
                    if (npcWants.kind.category == cheapCategory) bid += gap() + Lang.get(lang, Lang.MARKET_CHEAP_NOW);
                    else if (npcWants.kind.category == dearCategory) bid += gap() + Lang.get(lang, Lang.MARKET_DEAR_NOW);
                    boolean whim = rnd(200) < charm();
                    if (whim) {
                        npcPrice *= 3;
                        npcHaggles = 1;
                        bid += gap() + said(Lang.F_BUY_WHIM, npcPrice);
                    }
                    npcAsk(5, bid, true);
                }
                break;
            }
            case TAMER: {
                npcTalked = true;
                if (who.met == 1) npcSays(Lang.T_INTRO, name);
                if (who.met > 1 && rnd(1000) < who.liking) {
                    // the fruit of his research: a word that turns blank paper into a scroll that is never found
                    int k = rnd(6);
                    secret[k] = true;
                    npcSays(Lang.T_RESULT);
                    // the Chinese build alone has a box between the two (0x42e085); the Japanese strings have no such line
                    if (lang == 2) tell(Lang.T_KNOW_ZH[0]);
                    tell(String.format(Lang.get(lang, Lang.SECRET_WORD), secretWord(k), items.get(124 + k).name[lang]));
                    break;
                }
                npcWants = null;
                for (Item.Thing t : pack) if (t.kind.category == Item.SCROLL && npcWants == null) npcWants = t;
                if (npcWants != null) {
                    npcAsk(2, said(Lang.T_ASK, describe(npcWants)), false);
                } else if (gold > 3) {
                    npcPrice = gold / 3;
                    npcAsk(7, said(Lang.T_FUND, npcPrice), false);
                }
                break;
            }
            case WINO: {
                if (who.met == 1) npcSays(Lang.W_INTRO, name);
                // one of his workings, the shallower the hero has been the more likely a low-numbered one
                int deepest = Math.max(floor, bestDepth), r = rnd(18);
                if (r >= deepest) r = rnd(18);
                if (r >= deepest) r = rnd(18);
                npcPrice = r;
                boolean fodder = false;
                for (Item.Thing t : pack) fodder |= breadFodder(t);
                // the bread working needs something to turn (0x42f3fc), as the others need their piece or the companion
                boolean can = !((r == 5 || r == 12) && !squireAlive()) && !((r == 6 || r == 9 || r == 14) && weapon == null)
                        && !((r == 7 || r == 10) && armour == null) && !((r == 8 || r == 11) && shield == null)
                        && !(r == 13 && !fodder);
                if (!can) {
                    liked(-who.liking / 5);
                    npcSays(Lang.W_NO_USE);
                } else {
                    npcAsk(8, winoOffer(r), false);
                }
                break;
            }
            default:
                npcTalked = true;
                tell(Lang.TALK[smallTalk()][lang]);
                break;
        }
        saveMeta();
    }

    private void npcAnswer(int choice) {
        Person who = people[npcType];
        String name = npcName();
        boolean yes = choice == 0;
        switch (npcTopic) {
            case 0:
                // "Fight?": a yes strikes there and then (0x4073c4 on into 0x40759c)
                if (yes) {
                    if (npc != null && npc.dyingAt < 0 && !busy()) attackAdventurer();
                    else turnHostile();
                }
                return;
            case 23:
                // the bounty bought off: the title goes, grudges are dropped and everyone thinks a little better
                if (!yes) {
                    tell(String.format(Lang.get(lang, Lang.BOUNTY_NO), name));
                } else if (gold < npcPrice) {
                    npcSays(Lang.C_NO_MONEY_A);
                } else {
                    gold -= npcPrice;
                    title = 0;
                    for (Person one : people) {
                        one.grudge = false;
                        one.liking = Math.min(1000, one.liking + 200);
                    }
                    tell(String.format(Lang.get(lang, Lang.BOUNTY_PAID), name));
                    saveMeta();
                }
                if (serviceAfterBounty) {
                    serviceAfterBounty = false;
                    offerService();
                }
                return;
            case 9:
                // the walk to the next shop, and each one's own word for yes and for no (0x42b9a1, 0x42b9f1)
                if (yes) npcEscort = true;
                npcSays(byWho(yes ? Lang.E_YES_0 : Lang.E_NO_0));
                return;
            case 20:
            case 21:
            case 22:
                if (!yes) return;
                if (gold < npcPrice) {
                    // the weapon's refusal is worded apart from the others' (0x43022b)
                    npcSays(npcTopic == 20 && npcWants == weapon ? Lang.C_NO_MONEY_A : Lang.C_NO_MONEY_B);
                    return;
                }
                gold -= npcPrice;
                if (npcTopic == 20) npcSays(Lang.C_DONE);
                serve(npcTopic);
                return;
            case 1:
                if (yes) {
                    if (pack.size() >= PACK_SIZE) {
                        npcSays(Lang.B_GIVE_FULL);
                        break;
                    }
                    npcDrop(npcItem);
                    pack.add(npcItem);
                    liked(2 * charm());
                    say(said(Lang.GOT, describe(npcItem)));
                    npcSays(Lang.B_GIVE_BYE);
                } else {
                    // a gift turned down costs a seventh of his regard, as a request or a swap refused does; then
                    // he is put out when what is left is under 500, and shrugs otherwise (0x42a8e5, table 0x42a978)
                    liked(-who.liking / 7);
                    npcSays(who.liking / 100 < 5 ? Lang.B_GIVE_NO_B : Lang.B_GIVE_NO_A);
                }
                break;
            case 2:
                if (yes) {
                    // Baian with no room for it says so and that is all (0x42aad8: all 24 of his places taken)
                    if (npcType != TAMER && npcPack.size() >= PACK_SIZE) {
                        npcSays(Lang.B_ASK_FULL);
                        break;
                    }
                    pack.remove(npcWants);
                    npcTake(npcWants);
                    liked(2 * charm());
                    say(said(npcType == TAMER ? Lang.T_GAVE : Lang.GAVE, describe(npcWants)));
                    npcSays(npcType == TAMER ? Lang.T_THANKS : Lang.B_THANKS);
                } else if (npcType == TAMER) {
                    npcSays(Lang.T_REFUSE);
                    liked(-who.liking / 5);
                } else {
                    // "stingy" while his regard is under 600, a plain goodbye above (0x42ac03)
                    npcSays(who.liking / 100 <= 5 ? Lang.B_STINGY : Lang.B_BYE);
                    liked(-who.liking / 7);
                }
                break;
            case 3:
                if (yes) {
                    // each thing goes into the place the other came out of, and a worn one comes off first
                    // (0x42aebf, 0x42af83)
                    takeOff(npcWants);
                    pack.set(pack.indexOf(npcWants), npcItem);
                    npcPack.set(npcPack.indexOf(npcItem), npcWants);
                    liked(2 * charm());
                    say(said(Lang.GAVE, describe(npcWants)));
                    say(said(Lang.TOOK, describe(npcItem)));
                    npcSays(Lang.B_THANKS);
                } else {
                    npcSays(Lang.B_BYE);
                    liked(-who.liking / 7);
                }
                break;
            case 4:
                if (yes) {
                    if (gold < npcPrice) {
                        // with what the hero carries under it (0x42b7a7)
                        tell(said(Lang.F_NO_MONEY) + goldLine());
                    } else {
                        gold -= npcPrice;
                        npcGold += npcPrice;
                        npcDrop(npcItem);
                        pack.add(npcItem);
                        liked(2 * charm());
                        say(said(Lang.BOUGHT_IT, describe(npcItem)));
                        npcSays(Lang.F_BYE);
                    }
                } else if (choice == 2) {
                    liked(-20);
                    npcPrice -= rr(npcPrice / 20, npcPrice / 5);
                    if (--npcHaggles <= 0 || npcPrice < 1) {
                        npcSays(Lang.F_NO_LOWER);
                    } else {
                        npcAsk(4, said(Lang.F_HAGGLE, describe(npcItem), npcPrice), true);
                        return;
                    }
                } else {
                    liked(-20);
                    npcSays(Lang.F_DECLINE);
                }
                break;
            case 5:
                if (yes) {
                    gold += npcPrice;
                    // a worn thing comes off as it is sold (0x42dd7a)
                    takeOff(npcWants);
                    pack.remove(npcWants);
                    npcTake(npcWants);
                    liked(2 * charm());
                    say(said(Lang.SOLD_IT, describe(npcWants)));
                    npcSays(Lang.F_BYE);
                } else if (choice == 2) {
                    if (--npcHaggles <= 0) {
                        npcSays(Lang.F_BUY_DEAR);
                        liked(-who.liking / 5);
                    } else {
                        npcPrice += rnd(Math.max(1, npcPrice / Math.max(1, (1200 - who.liking) / 100))) + 1;
                        liked(-20);
                        npcAsk(5, said(Lang.F_BUY_HAGGLE, describe(npcWants), npcPrice), true);
                        return;
                    }
                } else {
                    npcSays(Lang.F_BUY_DECLINE);
                    liked(-who.liking / 5);
                }
                break;
            case 6:
                // the staff service's own lines (0x430d30..0x430e80)
                if (!yes) {
                    tell(String.format(Lang.get(lang, Lang.STAFF_SORRY), name));
                } else if (gold < npcPrice) {
                    // YES and NO under it, and neither does anything (0x430d56)
                    tell(String.format(Lang.get(lang, Lang.FEI_NO_MONEY), name), true);
                } else {
                    gold -= npcPrice;
                    if (npcWants == hand) hand = null;
                    pack.remove(npcWants);
                    who.holdsStaff = true;
                    say(Lang.get(lang, Lang.STAFF_GIVEN));
                    tell(String.format(Lang.get(lang, Lang.STAFF_KEPT), name));
                }
                break;
            case 7:
                if (yes) {
                    int paid = Math.min(gold, npcPrice);
                    gold -= paid;
                    liked(2 * charm());
                    say(said(Lang.T_PAID, paid));
                    npcSays(Lang.T_THANKS);
                } else {
                    npcSays(Lang.T_REFUSE);
                    liked(-who.liking / 5);
                }
                break;
            default:
                if (!yes) {
                    // he will offer again
                    npcSays(Lang.W_DECLINE);
                    liked(-who.liking / 5);
                    break;
                }
                npcTalked = true;
                boolean works = who.liking + 200 > rnd(1500);
                liked(charm());
                wino(npcPrice, works);
                break;
        }
        saveMeta();
    }

    /** Something Wino would turn to bread: not worn, and of no use to the hero's class (0x42f3b0). */
    private boolean breadFodder(Item.Thing t) {
        return !worn(t) && (t.kind.equipment() || t.kind.category == Item.RING) && (t.kind.flags & (1 << Math.max(heroClass - 1, 0))) == 0;
    }

    /** What Wino offers, in his own words, naming the piece where there is one (0x42e330..0x42fa8d). */
    private String winoOffer(int r) {
        Item.Thing piece = r == 6 || r == 9 || r == 14 ? weapon : r == 7 || r == 10 ? armour : r == 8 || r == 11 ? shield : null;
        if (r == 13) for (Item.Thing t : pack) if (piece == null && breadFodder(t)) piece = t;
        String what = piece == null ? "" : describe(piece);
        switch (r) {
            case 1: return said(Lang.W_CH);
            case 3: return said(Lang.W_ATK);
            case 4: return said(Lang.W_LEVEL);
            case 5: return said(Lang.W_MATE_LEVEL);
            case 6: case 7: case 8: return said(Lang.W_REPAIR, what);
            case 9: case 10: case 11: return said(Lang.W_ENCHANT, what);
            case 12: return said(Lang.W_LOYALTY);
            case 13: return said(Lang.W_BREAD, what);
            case 14: return said(Lang.W_FORGE, what);
            case 15: return said(Lang.W_TRAPS);
            case 17: return said(Lang.W_FRIENDS);
            default: return said(Lang.W_HP);
        }
    }

    /**
     * Wino's sixteen workings, each with a good and a bad way to go (0x42e280). He calls out how it went, then a
     * line says what came of it.
     */
    private void wino(int r, boolean works) {
        Item.Thing piece = r == 6 || r == 9 || r == 14 ? weapon : r == 7 || r == 10 ? armour : shield;
        String what = piece == null ? "" : describe(piece);
        int atkNow = START_ATK[heroClass] + atkMod;
        // as compiled, the ATK working at 99 goes down on a success and at 1 goes up on a failure (0x42e520)
        boolean atkUp = works ? atkNow != 99 : atkNow == 1;
        // what he calls out goes by what in fact happened: the level working at the top level is a failure
        boolean good = r == 3 ? atkUp : r == 4 ? works && level < MAX_LEVEL : works;
        npcSays(r == 17 ? (good ? Lang.W_OK_FRIENDS : Lang.W_FAIL_FRIENDS) : good ? Lang.W_OK : Lang.W_FAIL);
        switch (r) {
            case 0: case 2: case 16:
                heroHp = works ? heroMaxHp : 1;
                after(said(works ? Lang.WR_HP_OK : Lang.WR_HP_BAD));
                break;
            case 1:
                ch = works ? 100 : 1;
                after(said(works ? Lang.WR_CH_OK : Lang.WR_CH_BAD));
                break;
            case 3:
                // up or down a point, and the best it can be restored to moves with it
                atkMod += atkUp ? 1 : -1;
                atkMax += atkUp ? 1 : -1;
                after(said(atkUp ? Lang.WR_ATK_UP : Lang.WR_ATK_DOWN));
                break;
            case 4:
                if (good) {
                    after(said(Lang.WR_LEVEL));
                    // a point short of the next level, then one point earned the usual way (0x42e693..0x42e6a7)
                    exp = EXP_FOR[level] - 1;
                    gainExp(1);
                } else {
                    after(said(Lang.WR_HUNGRY));
                    hng = 1;
                }
                break;
            case 5:
                if (works) {
                    after(said(Lang.WR_MATE_LEVEL));
                    int before = exp;
                    mate.exp = Math.max(mate.exp, EXP_FOR[Math.min(28, mate.level)] - 1);
                    shareExp(1, true);
                    exp = before;
                } else {
                    after(said(Lang.WR_MATE_FORGOT, mateName()));
                    mate.abilities = 0;
                }
                break;
            case 6: case 7: case 8:
                if (works) {
                    piece.durability = Math.min(99, piece.durability + 30);
                    after(said(Lang.WR_REPAIRED, what));
                } else {
                    after(said(Lang.WR_BROKE, what));
                    sound("broken");
                    breakGear(piece);
                }
                break;
            case 9: case 10: case 11:
                if (works) {
                    piece.plus = Math.min(99, piece.plus + 1);
                    after(said(Lang.WR_GLOW, what));
                } else {
                    piece.cursed = true;
                    after(said(Lang.WR_CURSED, what));
                }
                break;
            case 12:
                mate.loyalty = works ? 1000 : 0;
                after(works ? said(Lang.WR_LOYAL) : said(Lang.WR_DISLOYAL, mateName()));
                break;
            case 13: {
                // something the hero's class cannot use becomes bread; gone wrong, everything not worn does
                List<Item.Thing> turned = new ArrayList<>();
                for (Item.Thing t : pack) {
                    if (worn(t) || t.kind.category == Item.ELDER_BLAZE) continue;
                    if (!works || (breadFodder(t) && turned.isEmpty())) turned.add(t);
                }
                after(works ? said(Lang.WR_BREAD, turned.isEmpty() ? "" : describe(turned.get(0))) : said(Lang.WR_ALL_BREAD));
                for (Item.Thing t : turned) {
                    pack.remove(t);
                    pack.add(new Item.Thing(items.get(Item.BREAD)));
                }
                break;
            }
            case 14:
                if (works) {
                    weapon.plus = Math.min(99, weapon.plus + 3);
                    weapon.durability = Math.min(99, weapon.durability + 30);
                    after(said(Lang.WR_FORGED, what));
                } else {
                    after(said(Lang.WR_ALL_BROKE));
                    sound("broken");
                    // the weapon, the armour, the shield and whatever is held in the hand (0x42f7d5)
                    for (Item.Thing t : new Item.Thing[]{weapon, armour, shield, hand}) if (t != null) breakGear(t);
                }
                break;
            case 15:
                if (works) {
                    for (int[] col : trap) java.util.Arrays.fill(col, -1);
                } else if (map.roomCount() > 0) {
                    for (int n = 0, tries = 0; n < 8 && tries < 800; tries++) {
                        int[] room = map.room(rnd(map.roomCount()));
                        int x = room[0] + rr(1, room[2] - 1), y = room[1] + rr(1, room[3] - 1);
                        if (!map.walkable(x, y) || itemAt(x, y) || trap[x][y] >= 0) continue;
                        trap[x][y] = rr(0, 6);
                        trapHidden[x][y] = true;
                        n++;
                    }
                }
                after(said(works ? Lang.WR_NO_TRAPS : Lang.WR_MORE_TRAPS));
                break;
            default:
                for (Person one : people) one.liking = Math.max(0, Math.min(1000, one.liking + (works ? 500 : -500)));
                after(said(works ? Lang.WR_FRIENDS : Lang.WR_ENEMIES));
                break;
        }
        if (heroHp <= 0) die();
    }

    /**
     * The hero picks a fight, or gives cause for one (docs/adventurers.md 4.3): the word spreads and is not taken back.
     * Nothing is said at that moment; the adventurer has its say from a distance (npcUpkeep, 0x429b91).
     */
    private void turnHostile() {
        npcHostile = heroWanted = true;
    }

    /** An adventurer dies by the hero's doing (docs/adventurers.md 5.3). */
    private void npcSlain() { npcSlain(false); }

    /**
     * The same, saying whether the hero's own hand did it. Every kill is found by the sweep that ends an action
     * (0x4050b0, first part): regard to nothing, the grudge, a point of luck, the title, and what the others
     * think halved. A blow by hand has already done all but the title itself (0x403712..0x403758) and the sweep
     * then does it again, so by hand it costs two points of luck and leaves the others a quarter; a staff, a
     * thrown thing or an arrow costs it once.
     */
    private void npcSlain(boolean byHand) {
        // 5.3: no experience; it is not forgotten, by the one or by the others; what it carried falls
        long was = landing;
        boolean saying = blowSaying;
        npc.dyingAt = at();
        reactUntil = Math.max(reactUntil, npc.dyingAt + DIE_MS);
        soundAt(npcType == FEI ? "cry_fei" : "cry", npc.dyingAt + REACT_MS);
        Scene before = scene();
        landing = npc.dyingAt + DIE_MS;
        blowSaying = true;
        Person who = people[npcType];
        who.liking = 0;
        who.grudge = true;
        newTitle(npcType == KEEPER ? 59 : title >= 50 && title <= 58 ? title : 50);
        for (int times = byHand ? 2 : 1; times > 0; times--) {
            luck = Math.max(0, luck - 1);
            for (Person one : people) if (one != who) one.liking /= 2;
        }
        int dropped = 0;
        for (Item.Thing t : npcPack) {
            for (int d = -1; d < 8 && dropped < 9; d++) {
                int x = npc.x + (d < 0 ? 0 : Dungeon.DX[d]), y = npc.y + (d < 0 ? 0 : Dungeon.DY[d]);
                if (!map.walkable(x, y) || itemAt(x, y) || (x == map.exitX && y == map.exitY)) continue;
                lying.add(t);
                lyingAt.add(new int[]{x, y});
                dropped++;
                break;
            }
        }
        npcPack.clear();
        say(String.format(Lang.get(lang, Lang.NPC_EXPIRED), npcName()));
        unveil(before, landing);
        landing = was;
        blowSaying = saying;
        saveMeta();
    }

    private void attackAdventurer() {
        int toward = directionTo(Integer.signum(npc.x - px), Integer.signum(npc.y - py));
        if (toward >= 0) facing = toward;
        if (heroClass == WIZARD) {
            // a wizard's attack is the chosen spell, on a person as on a monster; the one attacked is an enemy at
            // once, the hero a wanted one from the next turn on (0x4073c4, then 0x427710)
            npcHostile = true;
            castAt(npc.x, npc.y);
            if (npc != null && npc.dyingAt < 0) heroWanted = true;
            return;
        }
        // the blow shows four frames into the swing, as at a monster (0x44f740)
        long land = clock + HIT_MS;
        boolean melee = beside(px, py, npc.x, npc.y);
        if (!beside(px, py, npc.x, npc.y)) {
            // an arrow, stopped by the first monster in its way like any other
            Monster in = firstInLine(npc.x, npc.y, null);
            if (in != null) {
                attack(in);
                return;
            }
            land = clock + Math.max(1, lineSteps) * FRAME_MS;
            shots.add(new Shot(0, px, py, npc.x, npc.y, clock, land, facing, efct(), 64, 1f, 0));
        }
        heroAttackedAt = clock;
        Scene before = scene();
        landing = land;
        blowSaying = true;
        if (!npcHostile) turnHostile();
        // one that cannot move or is confused is always hit (0x401eb9, flags 0x257)
        int damage = duel(ch, status == ST_BLIND || status == ST_CONFUSED, heroDex(), luckNow(), weapon, heroAtk(), sureHit,
                npcDef, npcAgl, LUCK, npcStill || npcDazedTurns, false, npc.facing, px - npc.x, py - npc.y);
        if (damage >= 0) {
            if (status != ST_NO_FATIGUE) ch -= damage / (level + 1);
            if (ch < 0) {
                ch = 0;
                damage = 0;
            }
            damage = Math.min(99, rr(2 * (damage / 3), damage));
            // a blow that lands wakes a sleeping adventurer, without a word (0x4021ae)
            if (npcSleeping) npcStill = npcSleeping = false;
            // a blow that lands wears the weapon by 2 (0x403669)
            wear(weapon, 2);
        }
        if (damage < 0) {
            sound("miss");
        } else {
            sound(damage == 0 ? "no_damage" : "hit");
            if (melee) heroHoldUntil = land + REACT_MS;
            npc.hp -= damage;
            pop(npc.x, npc.y, damage, false, true, land);
            npc.hurtAt = land;
            if (npc.hp <= 0) {
                npcSlain(true);
            }
        }
        unveil(before, land);
        landing = -1;
        blowSaying = false;
        endTurn();
        if (state == DUNGEON) monsterTurnAt = Math.max(land + ATTACK_MS, reactUntil);
    }

    // ----- titles, the held knife, the escort (docs/adventurers.md 3.9, 4.4; docs/shop_and_throwing.md 1, 6.2) -----

    /** The hero's title: 0 none, 1-7 slayer of a kind of monster, 50-58 murderer, 59 burglar (killed the shopkeeper), 60-69 robber, 90 home with the Elder Blaze. Kept between adventures. */
    private int title, adventures;
    /** A throwing knife held ready in the hand (the original's sixth equipment slot). */
    private Item.Thing hand;
    /** An adventurer who has asked to be walked to the next shop, and whether the offer is waiting to be made. */
    private boolean npcEscort, npcEscortOffer, keeperGreeted;
    /** The depth Baian last boasted of; his escort gift goes by it. */
    private int baianDepth;
    /** Words learned from the scroll scholar this adventure: blank paper becomes scroll 124 + n. */
    private final boolean[] secret = new boolean[6];

    public int title() { return title; }
    public Item.Thing hand() { return hand; }
    public boolean escorting() { return npcEscort; }
    public void learnSecret(int n) { secret[n] = true; }

    private String titleName() {
        return Lang.TITLES[lang][title >= 1 && title <= 7 ? title : title >= 50 && title <= 58 ? 8 : title == 59 ? 9
                : title >= 60 && title <= 69 ? 10 : title == 90 ? 11 : 0];
    }

    /** Which monster earns each slayer title, and how many of it (0x43329b..0x4333cf). */
    private static final int[] SLAYER_KIND = {18, 12, 19, 6, 21, 29, 38}, SLAYER_COUNT = {50, 25, 20, 15, 10, 5, 3};

    /**
     * A kill by the hero or the companion (0x4018ed, title code 0): when the count of that kind, kept for good,
     * reaches a multiple of its number, the title rises to that kind's. A higher title, a bad one or the
     * homecomer's is never replaced.
     */
    private void slayerTitle(int kind) {
        for (int n = 0; n < 7; n++) {
            if (kind == SLAYER_KIND[n] && kills[kind] % SLAYER_COUNT[n] == 0 && title < n + 1) newTitle(n + 1);
        }
    }

    /** Test hooks. */
    public void setTitle(int value) { title = value; }
    public void setKills(int kind, int n) { kills[kind] = n; }

    private void newTitle(int value) {
        if (value == title) return;
        title = value;
        say(String.format(Lang.get(lang, Lang.TITLE_IS), heroDisplayName(), titleName()));
        sound(value / 10 == 5 || value / 10 == 6 ? "cursed" : "title");
        saveMeta();
    }

    /** A knife from the hand at a monster (0x41f2b0): one knife goes whether it hits or not. */
    private void throwKnife(Monster m) {
        int toward = directionTo(Integer.signum(m.x - px), Integer.signum(m.y - py));
        if (toward >= 0) facing = toward;
        heroAttackedAt = clock;
        sound("throw");
        // a thrown knife flies like an arrow (0x40cef0 to 0x44f010, EFCT 0-7)
        m = firstInLine(m.x, m.y, m);
        long land = clock + Math.max(1, lineSteps) * FRAME_MS;
        shots.add(new Shot(0, px, py, m.x, m.y, clock, land, facing, efct(), 0, 1f, 0));
        String name = m.kind.name[lang];
        Scene before = scene();
        landing = land;
        blowSaying = true;
        // (0x41f341, mode 1: anyone but an archer loses the monster's evasion a second time)
        if (heroHits(m, true)) {
            // the base ATK, the knife's own and its plus, the level and 2 (a third of the level more for an archer),
            // then the weapon in hand counted as for any blow; its element too (0x40245e)
            int power = START_ATK[heroClass] + atkMod + hand.kind.atk + plusByte(hand, 0) + level + 2 + (heroClass == ARCHER ? level / 3 : 0);
            int damage = Math.max(0, blowAt(m, withWeapon(power), heroAtk(), px, py, weapon == null ? -1 : weapon.element));
            if (status != ST_NO_FATIGUE) ch -= damage / (level + 1);
            if (ch < 0) {
                ch = 0;
                damage = 0;
            }
            damage = Math.min(99, rr(2 * (damage / 3), damage)) + 1;
            soundAt("hit", land);
            // the thrower and the harm are both said (0x41f3d8, 0x41f3f8)
            say(String.format(Lang.get(lang, Lang.KNIFE_THROWN), heroDisplayName()));
            say(String.format(Lang.get(lang, Lang.KNIFE_HURT), name, damage));
            hurtByBlow(m, damage);
            maybeSplit(m, land);
        } else {
            soundAt("miss", land);
            say(String.format(Lang.get(lang, Lang.KNIFE_THROWN), heroDisplayName()));
            say(String.format(Lang.get(lang, Lang.KNIFE_DODGED), name));
        }
        unveil(before, land);
        landing = -1;
        blowSaying = false;
        if (--hand.count <= 0) {
            pack.remove(hand);
            hand = null;
        }
        endTurn();
        if (state == DUNGEON) monsterTurnAt = Math.max(clock + ATTACK_MS, Math.max(land + REACT_MS, reactUntil));
    }

    /**
     * A knife from the hand at an adventurer (0x41f56e..0x41f6d3): a blow between two characters with the knife's
     * own power, one point more than the roll, and it makes an enemy of the one it hits. Like any such blow it
     * wakes a sleeper (0x4021ae).
     */
    private void throwKnifeAtNpc() {
        int toward = directionTo(Integer.signum(npc.x - px), Integer.signum(npc.y - py));
        if (toward >= 0) facing = toward;
        heroAttackedAt = clock;
        sound("throw");
        long land = clock + Math.max(1, 2 * Math.max(Math.abs(npc.x - px), Math.abs(npc.y - py))) * FRAME_MS;
        shots.add(new Shot(0, px, py, npc.x, npc.y, clock, land, facing, efct(), 0, 1f, 0));
        int power = START_ATK[heroClass] + atkMod + hand.kind.atk + plusByte(hand, 0) + level + 2 + (heroClass == ARCHER ? level / 3 : 0);
        int damage = duelWith(ch, status == ST_BLIND || status == ST_CONFUSED, heroDex(), luckNow(), weapon, power, heroAtk(),
                heroClass == ARCHER ? 0 : luckNow() + 2 * heroAgl(), sureHit, npcDef, npcAgl, LUCK, npcStill || npcDazedTurns, false,
                npc.facing, px - npc.x, py - npc.y);
        Scene before = scene();
        landing = land;
        blowSaying = true;
        say(String.format(Lang.get(lang, Lang.KNIFE_THROWN), heroDisplayName()));
        if (damage < 0) {
            soundAt("miss", land);
            say(String.format(Lang.get(lang, Lang.KNIFE_DODGED), npcName()));
        } else {
            if (status != ST_NO_FATIGUE) ch -= damage / (level + 1);
            if (ch < 0) {
                ch = 0;
                damage = 0;
            }
            if (npcSleeping) npcStill = npcSleeping = false;
            damage = Math.min(99, rr(2 * (damage / 3), damage)) + 1;
            // it and the word of it turn on the hero, without a line of their own (0x41f645..0x41f684)
            npcHostile = heroWanted = true;
            soundAt("hit", land);
            say(String.format(Lang.get(lang, Lang.KNIFE_HURT), npcName(), damage));
            npc.hp -= damage;
            pop(npc.x, npc.y, damage, false, true, land);
            npc.hurtAt = land;
            if (npc.hp <= 0) npcSlain(false);
        }
        unveil(before, land);
        landing = -1;
        blowSaying = false;
        if (--hand.count <= 0) {
            pack.remove(hand);
            hand = null;
        }
        endTurn();
        if (state == DUNGEON) monsterTurnAt = Math.max(clock + ATTACK_MS, Math.max(land + REACT_MS, reactUntil));
    }

    /**
     * Baian's parting gift (0x42bb8f): by the depth he last boasted of (+0x101), in fives. The place is wiped
     * (0x420d20) and the weapon, armour or shield generator rolls a piece into it (0x420430, 0x4201f0, 0x420320);
     * then the gift's own kind is written over that piece's, so the gift keeps the roll's plus or its curse. Then
     * its element and magic name are rolled as for found gear (0x420ec0, 0x420f80).
     */
    private Item.Thing baianGift() {
        int k = baianDepth / 5;
        int id = k == 0 ? 27 : k == 1 ? 46 + rnd(2) : k == 2 ? (rnd(2) == 0 ? 40 : 25)
                : k == 3 || k == 4 ? new int[]{42, 24, 41}[rnd(3)] : rnd(2) == 0 ? 48 : 23;
        Item.Thing rolled = items.rollGear(rnd, id <= 25 ? Item.WEAPON : id >= 46 ? Item.SHIELD : Item.ARMOUR, SHOP, luckNow());
        Item.Thing gift = rolled == null ? new Item.Thing(items.get(id)) : inPlaceOf(rolled, items.get(id));
        items.rollMagic(rnd, gift);
        return gift;
    }

    /** The escort reaches a shop (0x42ba50): thanks, a present by who it was, a little luck, and it goes its way. */
    private void escortArrives() {
        Person who = people[npcType];
        // no limit here (0x42ba79): the regard can stand above 1000 until the adventurer is next on a floor
        who.liking += 400;
        who.met++;
        npcSays(npcType == BAIAN ? Lang.E_PART_0 : npcType == WINO ? Lang.E_PART_3 : Lang.E_PART_1);
        Item.Thing gift = null;
        boolean full = pack.size() >= PACK_SIZE;
        int k = baianDepth / 5;
        if (npcType == BAIAN) {
            // A thing as a monster would carry is rolled first (0x42bae9), then again up to regard / 100 times until
            // one comes of it (0x42bb3b); only its place in the item table is used, and with none there is no gift.
            // With no room in the hero's pack he stops at the first and says so. The shop's floor number is 100.
            boolean place = items.rollCarried(rnd, SHOP, luckNow()) != null;
            if (!full) {
                int tries = who.liking / 100;
                if (tries > 0) place = false;
                for (int i = 0; i < tries && !place; i++) place = items.rollCarried(rnd, SHOP, luckNow()) != null;
                if (place) gift = baianGift();
            }
        } else if (npcType == FEI) {
            // a +5 ring to suit the hero's class
            gift = new Item.Thing(items.get(heroClass == THIEF ? 55 : heroClass == ARCHER ? 60 : heroClass == WIZARD ? 63 : 53));
            gift.plus = 5;
            // this one ring is marked identified; its kind is not learnt by it (0x42c167)
            gift.known = true;
        } else if (npcType == TAMER) {
            int word = rnd(6);
            secret[word] = true;
            if (lang == 2) tell(Lang.T_KNOW_ZH[1]);
            tell(String.format(Lang.get(lang, Lang.SECRET_WORD), secretWord(word), items.get(124 + word).name[lang]));
        } else if (npcType == WINO) {
            npcSays(Lang.E_WINO);
            // The experience is set a point short of the next level and one point is earned in the usual way,
            // the companion's share with it (0x42bf0a..0x42bf21). Nothing stops this at the top level: there
            // the table's next entry is its end mark, the count passes its limit and falls to 0 (0x4010b3).
            if (level < MAX_LEVEL) {
                exp = EXP_FOR[level] - 1;
                gainExp(1);
            } else {
                gainExp(1);
                exp = 0;
            }
        }
        if (full && (npcType == BAIAN || gift != null)) {
            // YES and NO under it, and neither does anything (0x42bb11, 0x42c077)
            npcSaysTwo(npcType == FEI ? Lang.E_FULL_1 : Lang.E_FULL_0);
        } else if (gift != null) {
            pack.add(gift);
            npcSays(npcType == FEI ? Lang.E_GIFT_RING : k == 0 ? Lang.E_GIFT_PLAIN : Lang.E_GIFT_WON, describe(gift));
        }
        if (luck < 18) luck += 2;
        npc = null;
        npcType = -1;
        npcEscort = false;
        npcPack.clear();
        saveMeta();
    }

    // ----- the shop and the temple, the floors between every fifth floor (docs/classes_and_world.md section 6) -----

    public static final int SHOP = 100, TEMPLE = 101;
    private static final int ASK_DOWN = 0, ASK_GEM = 1, ASK_BUY = 2;
    /** What the question box is asking, the item or class it is about, and the price being haggled. */
    private int askKind, askIndex, askPrice, haggles;
    /** The floor the stairs of a shop or temple lead on to. */
    private int savedFloor;
    private boolean selling;
    private static final int ASK_BLAZE = 11;
    private static final int ASK_SELL = 4, ASK_START = 6, ASK_CLASS = 7;
    /** Buying or selling: 0 the first question, 1 the price; how many times the keeper will still give way; what is being sold. */
    private int dealStage, dealSteps;
    private Item.Thing sellItem;

    public int askedPrice() { return askPrice; }
    public boolean asking() { return state == ASK_STAIRS; }
    public boolean sellingNow() { return selling; }

    /** Which floor comes after going down from this one (0x454f30). */
    private int floorBelow() {
        if (floor >= SHOP) return savedFloor;
        int f = Math.min(61, floor + 1);
        if (hasBlaze() || f > 35 || f % 5 != 1 || f <= 5) return f;
        savedFloor = f;
        int q = f / 5;
        boolean allOpen = unlocked == 0x1e;
        if (q != 1 && q != 2) return SHOP;
        if (heroClass == NOVICE && q == 2 && !allOpen) return TEMPLE;
        if (rnd(2) != 0 && !allOpen) return q == 1 && heroClass == NOVICE ? SHOP : TEMPLE;
        return SHOP;
    }

    private String floorName() {
        return floor == SHOP ? Lang.get(lang, Lang.SHOP_NAME) : floor == TEMPLE ? Lang.get(lang, Lang.TEMPLE_NAME)
                : String.format(Lang.get(lang, Lang.FLOOR), floor);
    }

    /** What something is worth (0x4215c0). flags: 1 ignore wear, 2 ignore a curse, 4 ignore plus values, 8 the day's market, 0x20 a third more. */
    private int price(Item.Thing t, int flags) {
        long v = (long) t.kind.price * Math.max(1, t.count);
        int cat = t.kind.category;
        if (cat != Item.FOOD) {
            if ((flags & 4) == 0) v += 100L * (t.plus + t.atkBonus + t.defBonus + t.dexBonus + t.intBonus + t.aglBonus);
            if ((flags & 1) == 0) {
                if (t.kind.equipment()) {
                    long q = v / 100 * 100;
                    v += t.durability * (q / 100) - q;
                } else if (cat == Item.STAFF) {
                    v += v / 40 * Math.min(t.charges, 20);
                }
            }
            if ((flags & 8) != 0) {
                // the day's market: dear and cheap goods
                if (cat == dearCategory) v *= 2;
                if (t.kind.id == dearKind) v += v / 2;
                if (cat == cheapCategory) v /= 2;
                if (t.kind.id == cheapKind) v -= v / 2;
            }
            if ((flags & 2) == 0 && t.cursed) v /= 2;
        }
        if ((flags & 0x20) != 0) v += v / 3;
        return (int) Math.max(1, Math.min(9999999, v / 2));
    }

    private int randomKindOf(int category) {
        for (int tries = 0; tries < 400; tries++) {
            Item k = items.get(rnd(137));
            if (k != null && k.category == category) return k.id;
        }
        return -1;
    }

    /** The sixth number, charm: what a shopkeeper warms to. */
    /** What the Blood Sucker has taken off the sixth number (its base is 16). */
    private int chrMod;

    private int charm() {
        int v = 16 + chrMod + level;
        for (Item.Thing r : new Item.Thing[]{ring1, ring2}) if (r != null && r.kind.id == 56) v += 5 + r.plus;
        return v;
    }

    /** Set out a shop: nine things for sale on its carpet (0x433870). */
    private void stockShop() {
        haggles = charm() / 3;
        for (int[] cell : map.shopCarpet()) {
            Item.Thing t = items.rollForChest(rnd, Math.max(1, savedFloor), luckNow());
            t.forSale = true;
            lying.add(t);
            lyingAt.add(cell);
        }
    }

    /** Whether the hero stands in a working shop: in the shop's room with its keeper alive and not turned against them. */
    private boolean inShop() {
        return floor == SHOP && npc != null && npc.dyingAt < 0 && npcType == KEEPER && !npcHostile && inRoom(map.shopRoom, px, py);
    }

    /** Something for sale underfoot (0x41dc80 -> 0x434050): "Buy?" with Yes, Steal and No. With no keeper to mind it, it is free. */
    private boolean offerSale() {
        for (int i = 0; i < lying.size(); i++) {
            int[] at = lyingAt.get(i);
            if (at[0] != px || at[1] != py || !lying.get(i).forSale) continue;
            if (!inShop()) {
                for (Item.Thing t : lying) t.forSale = false;
                return false;
            }
            stopWalking();
            askKind = ASK_BUY;
            askIndex = i;
            dealStage = 0;
            state = ASK_STAIRS;
            return true;
        }
        return false;
    }

    /** How many times the keeper will give way on this price: a draw from his patience, which is shared by the whole visit. */
    private int haggleSteps() {
        int n = rnd(Math.max(1, charm() / 4));
        if (haggles < 0) return 0;
        haggles -= n;
        return n;
    }

    /** Stealing from the shop (0x434437): luck and dexterity against the hero's own level. Caught, the keeper turns on them. */
    private void steal(Item.Thing t) {
        if (pack.size() >= PACK_SIZE) {
            say(Lang.get(lang, Lang.STEAL_FULL));
            return;
        }
        boolean away = rnd(100) < Math.max(0, luckNow() + heroDex() - level / 2);
        // the hero keeps it either way
        int at = lying.indexOf(t);
        lying.remove(at);
        lyingAt.remove(at);
        t.forSale = false;
        pack.add(t);
        if (away) {
            luck = Math.max(0, luck - 1);
            say(String.format(Lang.get(lang, Lang.STOLE), describe(t)));
            return;
        }
        npcHostile = heroWanted = true;
        newTitle(title / 10 == 6 ? Math.min(69, title + 1) : 60);
        for (Item.Thing left : lying) left.forSale = false;
        // the keeper's shout, then the word that he saw (0x4345ba, 0x4345ca)
        tell(Lang.get(lang, Lang.SHOP_WHAT));
        after(Lang.get(lang, Lang.SHOP_NOTICED));
        if (rnd(3) == 0) {
            // thirty-six traps to catch a thief
            for (int n = 0, tries = 0; n < 36 && tries < 4000; tries++) {
                int[] room = map.room(rnd(map.roomCount()));
                int x = rr(1, room[2] - 1) + room[0], y = rr(1, room[3] - 1) + room[1];
                if (!map.walkable(x, y) || itemAt(x, y)) continue;
                trap[x][y] = rr(0, 6);
                trapHidden[x][y] = true;
                n++;
            }
            tell(Lang.get(lang, Lang.SHOP_TRAPS));
            after(Lang.get(lang, Lang.SHOP_TRAPS_ON));
        } else {
            // or a monster he keeps for the purpose, from ten floors deeper
            monsters.clear();
            floorKinds = monsterTable.pickForFloor(rnd, Math.min(61, savedFloor + 10));
            spawnWanderer();
            for (Monster m : monsters) m.asleep = false;
            tell(Lang.get(lang, Lang.SHOP_MONSTER));
            if (!monsters.isEmpty()) after(String.format(Lang.get(lang, Lang.SHOP_APPEARS), monsters.get(0).kind.name[lang]));
        }
    }

    /** Putting something down in the shop offers it for sale (0x41e320 -> 0x434840). */
    private void offerToSell(int index) {
        if (itemAt(px, py)) {
            say(Lang.get(lang, Lang.SHOP_OCCUPIED));
            return;
        }
        sellItem = pack.get(index);
        askKind = ASK_SELL;
        dealStage = 0;
        invSelected = -1;
        state = ASK_STAIRS;
    }

    /**
     * The keeper's welcome (0x42fe74): half the time a jibe at Fei, otherwise by the hero's title: none yet, a
     * beginner's or (past floor 15 ever) a safety warning; a slayer's title by name; a bad name coolly; the
     * hero of the Elder Blaze warmly. The other title groups have no words (the original shows a stale buffer).
     */
    private String greeting(String keeperName) {
        if (rnd(2) == 1) {
            rnd(1);
            return String.format(Lang.get(lang, Lang.GREET_FEI), keeperName);
        }
        String name = heroDisplayName();
        switch (title / 10) {
            case 0:
                if (title == 0) return String.format(Lang.get(lang, bestDepth > 15 ? Lang.GREET_SAFE : Lang.GREET_BEGINNER), keeperName);
                return String.format(Lang.get(lang, Lang.GREET_TITLED), keeperName, titleName(), name);
            case 5:
            case 6:
                return String.format(Lang.get(lang, Lang.GREETING_BAD), keeperName, titleName());
            case 9:
                return String.format(Lang.get(lang, Lang.GREET_HONOURED), keeperName, titleName(), name);
            default:
                return null;
        }
    }

    /** The counter (0x42fe20): no menu, just the one service that the hero's maximum HP happens to select. */
    private void counterService() {
        stopWalking();
        sound("stairs");
        String keeperName = npcName();
        boolean bad = title / 10 == 5 || title / 10 == 6;
        // the counter does three things in a row (0x42fe20): the welcome once a visit, the bounty offer for a bad
        // name every time, then the one service
        if (!keeperGreeted) {
            keeperGreeted = true;
            String welcome = greeting(keeperName);
            if (welcome != null) tell(welcome);
        }
        // free for a hero of good name on the shallower shops (0x42ff8f), settled before any bounty is paid
        counterFree = (title / 10 == 0 || title / 10 == 9) && savedFloor < 4 * (title % 10);
        if (bad) {
            // the offer to buy off the bounty (0x42ffec); the service follows whatever the answer
            npcPrice = level * 200;
            serviceAfterBounty = true;
            npcAsk(23, String.format(Lang.get(lang, Lang.BOUNTY_ASK), keeperName, titleName(), npcPrice), false);
            return;
        }
        offerService();
    }

    private boolean counterFree, serviceAfterBounty;

    /**
     * The one service the hero's maximum HP selects (0x4300e8): repair, identify all, or a meal, each in the
     * keeper's own words. To a hero he will not charge he says so and does it there and then.
     */
    private void offerService() {
        boolean free = counterFree;
        int service = heroMaxHp % 5;
        if (service == 0 && heroClass == WIZARD) service = 1;
        if (service == 2 && heroClass >= THIEF) service = 1;
        String keeper = npcName();
        if (service <= 2) {
            Item.Thing piece = service == 0 ? weapon : service == 1 ? armour : shield;
            if (piece == null) {
                npcSays(service == 0 ? Lang.C_NO_WEAPON : service == 1 ? Lang.C_NO_ARMOUR : Lang.C_NO_SHIELD);
                return;
            }
            if (piece.durability >= 100) {
                npcSays(service == 0 ? Lang.C_FINE_WEAPON : service == 1 ? Lang.C_FINE_ARMOUR : Lang.C_FINE_SHIELD, describe(piece));
                return;
            }
            npcWants = piece;
            if (free) {
                // free: the box has YES and NO, and he does it whichever is pressed (0x4301e1, 0x43033d)
                npcSaysTwo(service == 0 ? Lang.C_FREE_WEAPON : service == 1 ? Lang.C_FREE_ARMOUR : Lang.C_FREE_SHIELD, titleName());
                serve(20);
                return;
            }
            // half the worth it has lost by wear, plus one
            npcPrice = price(piece, 1) - price(piece, 0) + 1;
            npcAsk(20, said(service == 0 ? Lang.C_ASK_WEAPON : service == 1 ? Lang.C_ASK_ARMOUR : Lang.C_ASK_SHIELD,
                    describe(piece), npcPrice), false);
        } else if (service == 3) {
            boolean any = false;
            for (Item.Thing t : pack) any |= unidentified(t);
            if (!any) {
                npcSays(Lang.C_ID_NONE);
                return;
            }
            if (free) {
                npcSaysTwo(Lang.C_ID_FREE, titleName());
                serve(21);
                return;
            }
            npcPrice = 10 * ((1000 - people[KEEPER].liking) / 50 + 1);
            npcAsk(21, said(Lang.C_ID_ASK, npcPrice), false);
        } else {
            if (free) {
                npcSaysTwo(Lang.C_MEAL_FREE, titleName());
                serve(22);
                return;
            }
            npcPrice = 100;
            npcAsk(22, said(Lang.C_MEAL_ASK, npcPrice), false);
        }
    }

    /** The service itself: 20 the repair, 21 the identifying, thing by thing, 22 the meal (0x4301e9, 0x43069f, 0x4308af). */
    private void serve(int topic) {
        if (topic == 20) {
            npcWants.durability = 100;
            after(said(Lang.C_RESTORED, describe(npcWants)));
        } else if (topic == 21) {
            for (Item.Thing t : new ArrayList<>(pack)) {
                if (!unidentified(t)) continue;
                String before = describe(t);
                // gear, and a ring whose kind was known already, get the shorter word (0x430711..0x430733)
                boolean gear = t.kind.equipment() || (t.kind.category == Item.RING && kindKnown[t.kind.id]);
                identify(t);
                if (gear) npcSays(Lang.C_ID_GEAR, describe(t));
                else npcSays(Lang.C_ID_IS, before, describe(t));
            }
            after(said(Lang.C_ID_DONE));
        } else {
            hng = 1000;
            heroHp = heroMaxHp;
            ch = 100;
            after(said(Lang.C_MEAL_DONE));
        }
    }

    /** Throw something the way the hero faces (0x412ee0, 0x40d020, 0x41ef80): up to four tiles, stopping at the first figure. */
    public void throwItem(int index) {
        if (index < 0 || index >= pack.size() || busy() || floor == SHOP) return;
        Item.Thing it = pack.get(index);
        if (worn(it)) {
            say(String.format(Lang.get(lang, Lang.THROW_EQUIPPED), describe(it)));
            return;
        }
        if (it.kind.category == Item.ELDER_BLAZE) {
            say(Lang.get(lang, Lang.THROW_NO));
            return;
        }
        invSelected = -1;
        state = DUNGEON;
        sound("throw");
        heroAttackedAt = clock;
        int x = px, y = py, flown = 0;
        Monster m = null;
        boolean atMate = false, atNpc = false;
        for (int step = 0; step < 4; step++) {
            int nx = x + Dungeon.DX[facing], ny = y + Dungeon.DY[facing];
            if (nx < 0 || ny < 0 || nx >= Dungeon.SIZE || ny >= Dungeon.SIZE) break;
            // an object in the way stops it short; a bare wall does not, and it flies on into the rock for the
            // rest of its four tiles (0x418421..0x418443)
            if (!map.walkable(nx, ny) && map.decor[nx][ny] != 0) break;
            x = nx;
            y = ny;
            flown++;
            m = monsterAt(x, y);
            atMate = squireAt(x, y);
            atNpc = npcAt(x, y);
            if (m != null || atMate || atNpc) break;
        }
        if (atMate) {
            // thrown to the companion, it is fed; with no room in its bag it says so and the thing drops (0x41eedd)
            int c = it.kind.category;
            if (c == Item.POTION || c == Item.FOOD || mate.bag.size() < mate.bagSize) {
                // it flies to the companion like anything else, and is taken when it gets there (0x40d08f, then 0x41f106)
                long reach = clock + 2L * Math.max(1, flown) * FRAME_MS;
                shots.add(new Shot(4, px, py, x, y, clock, reach, 0, floorItems, it.kind.floorFrame, 1f, 44));
                landing = reach;
                blowSaying = true;
                turnWaits = reach;
                Scene before = scene();
                handOver(index);
                if (state == DUNGEON) unveil(before, reach);
                landing = -1;
                blowSaying = false;
                turnWaits = -1;
                return;
            }
            say(String.format(Lang.get(lang, Lang.MATE_FULL), mateName()));
        }
        pack.remove(it);
        // it is seen to fly, two frames a tile, and what it does is worked out when it has come down (0x40d08f..0x40d222)
        long land = clock + 2L * Math.max(1, flown) * FRAME_MS;
        shots.add(new Shot(4, px, py, x, y, clock, land, 0, floorItems, it.kind.floorFrame, 1f, 44));
        flying = it;
        flyUntil = land;
        if (it.kind.category == Item.STAFF && (m != null || atNpc)) {
            // a staff that comes down on a monster or an adventurer bursts there first, hit or not (0x40d1a0..0x40d201)
            burst(it.kind.id - Item.FIRST_STAFF, x, y, land);
            land += 8L * FRAME_MS;
        }
        landing = land;
        blowSaying = true;
        Scene before = scene();
        String what = describe(it);
        boolean used = false;
        int cat = it.kind.category;
        int damage = rr(1, 4);
        if (cat == Item.WEAPON) {
            int v = rr(1, it.count + 1);
            if (it.kind.id == 6 || it.kind.id == 10) v = v * 3 / 2;
            damage = it.kind.atk + v + it.plus;
        } else if (cat == Item.ARMOUR || cat == Item.SHIELD) {
            damage += it.kind.def + it.plus;
        }
        if (m != null && rr(0, 100) <= 90) {
            // a hit, 91 times in 101 whoever throws; it uses the thing up
            used = true;
            String name = m.kind.name[lang];
            if (cat == Item.STAFF) {
                m.asleep = false;
                m.disguised = false;
                int staff = it.kind.id - Item.FIRST_STAFF;
                staffOn(m, staff, true);
                thrownStaffKnown(staff);
            } else if (cat == Item.POTION) {
                potionOn(m, it.kind.id - Item.FIRST_POTION, name);
            } else {
                // it wakes a sleeper only while the monster's timer is at 0, as a blow does (0x41eb63)
                soundWhen("hit", land);
                say(String.format(Lang.get(lang, Lang.THROW_HURT), theName(m), damage));
                hurtByBlow(m, damage);
            }
        } else if (atNpc && rr(0, 100) <= 90) {
            // one roll decides the hit, 91 in 101, whatever is thrown (0x41ecf1)
            used = true;
            if (cat == Item.POTION) {
                // a potion thrown at an adventurer is drunk by it: its effect, no harm and no quarrel (0x41ed6f)
                npcDrinks(it.kind.id - Item.FIRST_POTION);
            } else if (cat == Item.STAFF) {
                // a thrown staff does to an adventurer what it does waved, the bolts twice the harm, and makes an
                // enemy of it without a word (0x41ed28..0x41ed67)
                int staff = it.kind.id - Item.FIRST_STAFF;
                staffOnNpc(staff, true);
                thrownStaffKnown(staff);
                npcHostile = heroWanted = true;
                if (npc.hp <= 0) npcSlain();
            } else {
                // a plain thing only takes hit points (0x41ed88): nothing there makes an enemy of it, and it can
                // fall to it; the sweep that ends the throw then finds it dead (0x41f277)
                npc.hp -= damage;
                pop(npc.x, npc.y, damage, false, true, land);
                npc.hurtAt = land;
                if (npc.hp <= 0) npcSlain(false);
            }
        }
        if (!used) {
            // a miss, or nothing there: it lies where it fell, or beside that; with no room it is lost
            int[] order = {-1, 7, 3, 5, 1, 0, 2, 6, 4};
            boolean landed = false;
            for (int d : order) {
                int lx = x + (d < 0 ? 0 : Dungeon.DX[d]), ly = y + (d < 0 ? 0 : Dungeon.DY[d]);
                if (lx < 1 || ly < 1 || lx >= Dungeon.SIZE || ly >= Dungeon.SIZE) continue;
                if (!map.walkable(lx, ly) || itemAt(lx, ly) || (lx == map.exitX && ly == map.exitY)) continue;
                lying.add(it);
                lyingAt.add(new int[]{lx, ly});
                landed = true;
                break;
            }
            // it lands without a word; with no room on the tile or around it, it is destroyed, or, where it came
            // down inside the rock, it vanishes (0x421400, 0x41f211, 0x41f1cd)
            if (!landed) say(String.format(Lang.get(lang, map.walkable(x, y) ? Lang.THROW_BROKEN : Lang.THROWN_LOST), what));
        }
        unveil(before, land);
        landing = -1;
        blowSaying = false;
        endTurn();
        // the others wait for it, and for the hurt or the fall it caused
        if (state == DUNGEON) monsterTurnAt = Math.max(clock + ATTACK_MS, Math.max(land, reactUntil));
    }

    /** Test hook: how many pictures are in the air or playing on a tile. */
    public int shotsInAir() { return shots.size(); }
    /** Test hook: whether a thrown thing is still in the air. */
    public boolean thingInFlight() { return clock < flyUntil; }
    /** The thing in the air, which is not drawn where it will lie until it has come down. */
    private Item.Thing flying;
    private long flyUntil = -10_000;


    /**
     * What a thrown potion does to a monster (0x41e760, table 0x41ea1c): not what it does to a drinker. The
     * last four do nothing. Whether it wakes a sleeper goes kind by kind: only those that mark the monster as
     * struck do, and then only while its timer is at 0 (0x4050b0).
     */
    private void potionOn(Monster m, int kind, String name) {
        String who = theName(m);
        switch (kind) {
            case 0: case 2: case 3:
                // strength, heal and greater heal give nothing: a healing 0 rises over it, and it counts as struck,
                // which wakes a sleeper whose timer is at 0 and ends a hold or a disguise (0x41e831, 0x41e80d, 0x4050b0)
                pop(m.x, m.y, 0, true, false, at());
                struck(m);
                break;
            case 1: case 7: case 11:
                // numb, the timer at ten; confusion goes; a draw is made and dropped (0x41e78c..0x41e7ad). The
                // sweep after the throw ends a hold (0x4051b1)
                rr(4, 10);
                m.confused = false;
                m.held = false;
                m.disguised = false;
                m.numb = true;
                m.timer = 10;
                say(String.format(Lang.get(lang, Lang.TP_TIRED), who));
                break;
            case 4: {
                int d = rnd(5);
                m.atk = Math.max(0, m.atk - 1);
                say(String.format(Lang.get(lang, Lang.TP_ATK_DOWN), who));
                hurtByBlow(m, d);
                break;
            }
            case 5:
                // the level potion raises a monster's level, unless it is at 1 (0x41e850)
                if (m.level > 1) {
                    m.level++;
                    say(String.format(Lang.get(lang, Lang.TP_LEVEL), who));
                }
                break;
            case 6:
                // asleep, and noise can wake it; not a word
                m.asleep = true;
                m.deaf = false;
                break;
            case 8: case 9: case 13:
                hurtByBlow(m, rr(1, 5));
                break;
            case 10:
                confuse(m, rr(13, 24));
                say(String.format(Lang.get(lang, Lang.TP_CONFUSED), who));
                break;
            case 12:
                if (m.slowed) {
                    m.slowed = false;
                    m.timer = 0;
                    say(String.format(Lang.get(lang, Lang.TP_NORMAL), who));
                } else {
                    m.hasted = true;
                    m.timer = 2 * rr(5, 7);
                    say(String.format(Lang.get(lang, Lang.TP_FAST), who));
                }
                break;
            default:
                break;
        }
    }

    private void sayOf(int which, String who) { say(String.format(Lang.POTION_OF[which][lang], who)); }

    /**
     * An adventurer drinks a potion thrown at it (0x41ed6f -> 0x43c1d0 with the adventurer drinking). The states
     * the port keeps for it are set; invisibility is not one of them.
     */
    private void npcDrinks(int kind) {
        String who = npcName();
        switch (kind) {
            case 0:
                npcAtk++;
                sayOf(Lang.P_POWER, who);
                sayOf(Lang.P_ATK_UP, who);
                break;
            case 1:
                sayOf(Lang.P_HOT, who);
                break;
            case 2:
            case 3: {
                int amount = Math.min(npcInt + 2, npc.maxHp - npc.hp);
                npc.hp += amount;
                if (amount != 0) say(String.format(Lang.POTION_OF[Lang.P_HP][lang], who, amount));
                else if (kind == 2) sayOf(Lang.P_HP_FEEL, who);
                if (kind == 3) {
                    npc.hp = Math.min(MAX_HP, npc.hp + 1);
                    if (npc.maxHp < MAX_HP) {
                        npc.maxHp++;
                        sayOf(Lang.P_MAXHP, who);
                    }
                }
                break;
            }
            case 4:
                npcAtk = Math.max(1, npcAtk - 1);
                sayOf(Lang.P_HEAVY, who);
                sayOf(Lang.P_ATK_DOWN, who);
                break;
            case 5:
                if (npcLevel < MAX_LEVEL) {
                    sayOf(Lang.P_LEVEL, who);
                    npcLevel++;
                    int more = rr((npcLevel + 3) / 5, npcLevel / 3 + 2);
                    npc.maxHp = Math.min(MAX_HP, npc.maxHp + more);
                    npc.hp = Math.min(npc.maxHp, npc.hp + more);
                }
                break;
            case 6:
                // blind, it blunders about as a confused one does
                npcStill = false;
                npcDazedTurns = true;
                npcDazed = rr(0, 10) + 15;
                sayOf(Lang.P_BLIND, who);
                break;
            case 7:
                npcDazedTurns = false;
                npcStill = true;
                npcDazed = 4;
                break;
            case 10:
                npcStill = false;
                npcDazedTurns = true;
                npcDazed = Math.min(255, npcDazed + npcInt / 2);
                sayOf(Lang.P_CONF, who);
                break;
            case 11:
                npcCh = 100;
                sayOf(Lang.P_TASTY, who);
                break;
            case 12:
                npcStill = npcDazedTurns = false;
                npcSpeed = 1;
                npcDazed = 2 * rr(5, npcInt / 5 + 5);
                sayOf(Lang.P_FAST, who);
                break;
            case 17:
                npcCh = 100;
                sayOf(Lang.P_TIRELESS, who);
                break;
            default:
                break;
        }
    }

    private void answer(int choice) {
        answered(choice);
        // both packs are tidied when a talk is over (0x42a521, 0x42a527)
        tidy(pack);
        tidy(npcPack);
        nextBox();
        arriveIfIdle();
    }

    private void answered(int choice) {
        // choice: 0 yes, 1 no, 2 the middle button (haggle)
        if (askKind == ASK_CD) {
            cdMusic = choice == 0;
            sound("menu");
            state = TITLE;
            music("audio/eb01.mid");
            return;
        }
        if (askKind == ASK_OVERWRITE) {
            if (choice == 0) {
                sound("menu");
                beginNames(slotAsked);
            } else {
                sound("menu_back");
                state = TITLE;
            }
            return;
        }
        if (askKind == ASK_START || askKind == ASK_CLASS) {
            state = PREP;
            if (choice != 0) return;
            if (askKind == ASK_START) {
                startAdventure();
            } else {
                // the original never lets anyone be a novice again; here every class stays open and one can
                heroClass = askIndex;
                buildKit();
                saveMeta();
            }
            return;
        }
        state = DUNGEON;
        if (askKind == ASK_NPC) {
            npcAnswer(choice);
            return;
        }
        if (askKind == ASK_TOLD) {
            state = DUNGEON;
            return;
        }
        if (askKind == ASK_BLAZE) {
            if (choice == 0) pickUp();
            blazeAnswered = true;
        } else if (askKind == ASK_DOWN) {
            if (choice == 0) descend();
        } else if (askKind == ASK_GEM) {
            if (choice != 0) return;
            // the gem opens its class for good, and taking it ends the adventure alive (0x434f10)
            unlocked |= 1 << askIndex;
            finishRun(RUN_RETURNED);
        } else if (askKind == ASK_SELL) {
            Person keeper = people[KEEPER];
            if (sellItem == null || !pack.contains(sellItem)) return;
            if (dealStage == 0) {
                if (choice != 0) return;
                askPrice = price(sellItem, 8);
                dealSteps = haggleSteps();
                dealStage = 1;
                state = ASK_STAIRS;
            } else if (choice == 0) {
                // sold: it stays where the hero stands, as the shop's stock (0x434ac5)
                gold += askPrice;
                pack.remove(sellItem);
                sellItem.forSale = true;
                lying.add(sellItem);
                lyingAt.add(new int[]{px, py});
                tell(Lang.get(lang, Lang.SHOP_THANKS));
            } else if (dealSteps == 0) {
                tell(String.format(Lang.get(lang, Lang.NO_DEARER), describe(sellItem)));
            } else {
                // no to the price asks for more (0x434840): he gives way a little and thinks less of the hero
                dealSteps--;
                keeper.liking = Math.max(0, keeper.liking - 40);
                askPrice += rnd(Math.max(1, askPrice / Math.max(1, (1500 - keeper.liking) / 100))) + 1;
                dealStage = 2;
                state = ASK_STAIRS;
            }
        } else if (askIndex < lying.size()) {
            Item.Thing t = lying.get(askIndex);
            Person keeper = people[KEEPER];
            if (dealStage == 0) {
                if (choice == 1) return;
                if (choice == 2) {
                    steal(t);
                    return;
                }
                // with no room for it the keeper says so before any price is named (0x434139..0x4341b1)
                if (pack.size() >= PACK_SIZE) {
                    tell(Lang.get(lang, Lang.SHOP_FULL));
                    return;
                }
                // the price (0x4341d2): its worth with the mark-up; as read, a keeper who dislikes the hero asks LESS
                askPrice = price(t, 0x28);
                if (keeper.liking <= 500) askPrice += (keeper.liking - 500) / 100 * (askPrice / 20);
                askPrice = Math.max(1, askPrice);
                dealSteps = haggleSteps();
                dealStage = 1;
                state = ASK_STAIRS;
            } else if (choice == 0) {
                if (gold < askPrice) {
                    tell(Lang.get(lang, Lang.SHOP_NO_MONEY));
                } else if (pack.size() >= PACK_SIZE) {
                    tell(Lang.get(lang, Lang.SHOP_FULL));
                } else {
                    gold -= askPrice;
                    t.forSale = false;
                    lying.remove(askIndex);
                    lyingAt.remove(askIndex);
                    pack.add(t);
                    tell(Lang.get(lang, Lang.SHOP_THANKS));
                }
            } else if (dealSteps == 0) {
                // no to the price is the haggle (0x434050); one no too many and the sale is off
                tell(String.format(Lang.get(lang, Lang.NO_CHEAPER), describe(t)));
            } else {
                dealSteps--;
                keeper.liking = Math.max(0, keeper.liking - 40);
                askPrice -= rnd(Math.max(1, askPrice / Math.max(1, (1200 - keeper.liking) / 100))) + 1;
                if (askPrice < 1) tell(String.format(Lang.get(lang, Lang.NO_CHEAPER), describe(t)));
                else {
                    dealStage = 2;
                    state = ASK_STAIRS;
                }
            }
        }
    }

    /** What the open question says; a deal in the shop adds what the hero carries (0x40fa10). */
    private String questionText() {
        if (askKind == ASK_OVERWRITE) return Lang.get(lang, Lang.OVERWRITE);
        if (askKind == ASK_CD) return Lang.get(lang, Lang.CD_ASK);
        if (askKind == ASK_START) return Lang.get(lang, Lang.START_ASK);
        if (askKind == ASK_CLASS) return "";
        if (askKind == ASK_TOLD) return toldText;
        String ask = askKind == ASK_NPC ? npcText : askKind == ASK_DOWN ? Lang.get(lang, Lang.STAIRS_ASK)
                : askKind == ASK_BLAZE ? Lang.get(lang, Lang.BLAZE_ASK)
                : askKind == ASK_GEM ? String.format(Lang.get(lang, Lang.GEM_ASK), Lang.CLASSES[lang][askIndex])
                : askKind == ASK_SELL ? (sellItem == null ? "" : dealStage == 0 ? String.format(Lang.get(lang, Lang.SELL_FIRST), describe(sellItem))
                        : dealStage == 2 ? String.format(Lang.get(lang, Lang.SELL_HIGHER), askPrice)
                        : String.format(Lang.get(lang, Lang.SELL_ASK), describe(sellItem), askPrice))
                : askIndex >= lying.size() ? "" : dealStage == 0 ? String.format(Lang.get(lang, Lang.BUY_FIRST), describe(lying.get(askIndex)))
                        : dealStage == 2 ? String.format(Lang.get(lang, Lang.BUY_LOWER), askPrice)
                        : String.format(Lang.get(lang, Lang.BUY_ASK), describe(lying.get(askIndex)), askPrice);
        if (askKind == ASK_BUY || askKind == ASK_SELL) ask += "\n[ " + Lang.get(lang, Lang.GOLD) + " " + gold + " ]";
        return ask;
    }

    private boolean threeWay() {
        return askKind == ASK_NPC && npcThree;
    }

    // ----- the stock: what is kept between adventures (docs/classes_and_world.md 2.3, 7.2) -----

    private static final int STOCK_SIZE = 24;
    /** Kept items, and which of them are marked to go along on the next adventure. */
    private final List<Item.Thing> stock = new ArrayList<>();
    private final List<Item.Thing> taking = new ArrayList<>();
    /** The points the last adventure earned, so the rows can be emptied back into the pool. */
    private int matePoolFull;

    public List<Item.Thing> stock() { return Collections.unmodifiableList(stock); }
    public List<Item.Thing> taking() { return Collections.unmodifiableList(taking); }

    private static String pack(Item.Thing t) {
        return t.kind.id + ":" + t.count + ":" + t.plus + ":" + (t.cursed ? 1 : 0) + ":" + t.charges + ":" + t.durability + ":" + t.element
                + ":" + t.atkBonus + ":" + t.defBonus + ":" + t.dexBonus + ":" + t.intBonus + ":" + t.aglBonus + ":" + (t.rustProof ? 1 : 0)
                + ":" + t.prefix;
    }

    /** Saves from before the magic name was kept: a +5 bonus is taken to be the name's. */
    private static int prefixOfOldSave(Item.Thing t) {
        return t.atkBonus >= 5 ? 0 : t.defBonus >= 5 ? 1 : t.intBonus >= 5 ? 2 : t.aglBonus >= 5 ? 3 : t.dexBonus >= 5 ? 5 : -1;
    }

    private Item.Thing unpack(String text) {
        String[] e = text.split(":");
        Item kind = items.get(Integer.parseInt(e[0]));
        if (kind == null) return null;
        Item.Thing t = new Item.Thing(kind);
        t.count = Integer.parseInt(e[1]);
        t.plus = Integer.parseInt(e[2]);
        t.cursed = e[3].equals("1");
        t.charges = Integer.parseInt(e[4]);
        t.durability = Integer.parseInt(e[5]);
        t.element = Integer.parseInt(e[6]);
        t.atkBonus = Integer.parseInt(e[7]);
        t.defBonus = Integer.parseInt(e[8]);
        t.dexBonus = Integer.parseInt(e[9]);
        t.intBonus = Integer.parseInt(e[10]);
        t.aglBonus = Integer.parseInt(e[11]);
        t.rustProof = e[12].equals("1");
        t.prefix = e.length > 13 ? Integer.parseInt(e[13]) : prefixOfOldSave(t);
        return t;
    }

    /**
     * The end of an adventure (0x433012): what a living companion swallowed goes into the stock, whether or not the
     * hero lives (0x433023 asks only for the companion's HP); what the hero is wearing only when the hero lives too
     * (0x43305e). Gear is mended.
     */
    private void keepForNextTime(boolean heroAlive) {
        List<Item.Thing> home = new ArrayList<>();
        if (squireAlive()) home.addAll(mate.bag);
        if (heroAlive) for (Item.Thing t : pack) if (worn(t)) home.add(t);
        for (Item.Thing t : home) {
            if (stock.size() >= STOCK_SIZE) break;
            if (t.kind.equipment()) t.durability = 100;
            stock.add(t);
        }
    }

    private void renderStock() {
        int artX = (vw - W) / 2, bx = (vw - 460) / 2;
        art.title(artX);
        p.fillRect(bx, 40, 460, 352, 0xE0181410);
        p.drawText(Lang.get(lang, Lang.STOCK) + " " + stock.size() + "/" + STOCK_SIZE + "   " + Lang.get(lang, Lang.STOCK_HINT), bx + 12, 62, 13, 0xFFFFE9A8);
        for (int i = 0; i < stock.size(); i++) {
            Item.Thing t = stock.get(i);
            int x = bx + 8 + (i / 12) * 226, y = 74 + (i % 12) * 26;
            boolean go = taking.contains(t);
            p.fillRect(x, y, 220, 24, go ? 0xFF6A5A30 : 0xFF2A2420);
            p.drawImage(String.format("icon_%02d", t.kind.icon), 0, 0, 32, 32, x + 1, y + 1, 22, 22);
            String name = t.kind.name[lang] + (t.plus != 0 ? (t.plus > 0 ? " +" : " ") + t.plus : "");
            p.drawText(name, x + 28, y + 17, p.textWidth(name, 13) <= 186 ? 13 : 10, 0xFFFFFFFF);
        }
        if (stock.isEmpty()) p.drawText(Lang.get(lang, Lang.EMPTY), bx + 12, 100, 14, 0xFFC0C0C0);
    }

    private void tapStock(int x, int y) {
        int bx = (vw - 460) / 2;
        int col = (x - bx - 8) / 226, row = (y - 74) / 26, i = col * 12 + row;
        if (x < bx + 8 || y < 74 || col > 1 || row > 11 || i >= stock.size()) {
            sound("menu_back");
            state = TITLE;
            return;
        }
        Item.Thing t = stock.get(i);
        // the pack holds 24 and three places are the starting kit
        if (!taking.remove(t) && taking.size() < PACK_SIZE - 3) taking.add(t);
        sound("menu_move");
    }

    // ----- the run: stairs, circles, the Elder Blaze, leaving, score (docs/classes_and_world.md 6-8) -----

    /** Test switch: with this off, stepping on the stairs goes straight down. */
    public static boolean askAtStairs = true;
    private static final int RUN_DEAD = 0, RUN_RETURNED = 1, RUN_HOME = 2;
    /** What the title screen keeps between adventures: the deepest floor ever reached and the ranking. */
    private int bestDepth, runDepth = 1;
    private final List<int[]> ranking = new ArrayList<>();   // {score, level, floor, how}
    private int lastScore, lastRank, lastHow;
    private boolean holyUsed, houseSprung;
    private int houseRoom = -1;
    private long endingAt;

    public boolean hasBlaze() {
        for (Item.Thing t : pack) if (t.kind.category == Item.ELDER_BLAZE) return true;
        return false;
    }

    public int score() { return lastScore; }
    public int bestDepth() { return bestDepth; }
    public List<int[]> ranking() { return Collections.unmodifiableList(ranking); }
    public boolean askingStairs() { return state == ASK_STAIRS && askKind == ASK_DOWN; }
    public boolean showingResult() { return state == ENDING || (state == RANKING && showLast); }
    /** Test hook: the companion is gone, as after its death. */
    public void leaveSquire() { squire = null; }
    public boolean squireAlive() { return squire != null && squire.dyingAt < 0; }

    private void loadMeta() {
        ranking.clear();
        bestDepth = 0;
        neverHurt = neverTired = false;
        String data = p.fetch(metaKey());
        if (data == null || !(data.startsWith("m1|") || data.startsWith("m2|"))) return;
        try {
            String[] f = data.split("\\|", -1);
            bestDepth = Integer.parseInt(f[1]);
            if (data.startsWith("m2|")) {
                heroClass = Integer.parseInt(f[3]);
                unlocked = Integer.parseInt(f[4]);
                lostSpells = Integer.parseInt(f[5]);
                if (f.length > 9) {
                    matePool = Integer.parseInt(f[6]);
                    mate.b0 = Integer.parseInt(f[7]);
                    mate.b1 = Integer.parseInt(f[8]);
                    mate.b2 = Integer.parseInt(f[9]);
                    matePoolFull = matePool + mate.b0 + mate.b1 + mate.b2;
                    stock.clear();
                    if (f.length > 13) {
                        title = Integer.parseInt(f[12]);
                        adventures = Integer.parseInt(f[13]);
                        if (f.length > 16) {
                            heroName = unhex(f[15]);
                            squireName = unhex(f[16]);
                            int on = f.length > 17 ? Integer.parseInt(f[17]) : 0;
                            neverHurt = (on & 1) != 0;
                            neverTired = (on & 2) != 0;
                        }
                        if (f.length > 14 && !f[14].isEmpty()) {
                            String[] k = f[14].split(",");
                            for (int i = 0; i < k.length && i < kills.length; i++) kills[i] = Integer.parseInt(k[i]);
                        }
                    }
                    if (f.length > 11 && !f[11].isEmpty()) {
                        String[] rows = f[11].split(";");
                        for (int i = 0; i < people.length && i < rows.length; i++) {
                            String[] v = rows[i].split(":");
                            people[i].liking = Integer.parseInt(v[0]);
                            people[i].met = Integer.parseInt(v[1]);
                            people[i].grudge = v[2].equals("1");
                            people[i].holdsStaff = v[3].equals("1");
                        }
                    }
                    if (f.length > 10 && !f[10].isEmpty()) {
                        for (String one : f[10].split(";")) {
                            Item.Thing t = unpack(one);
                            if (t != null && stock.size() < STOCK_SIZE) stock.add(t);
                        }
                    }
                }
            }
            if (!f[2].isEmpty()) {
                for (String row : f[2].split(";")) {
                    String[] v = row.split(":");
                    ranking.add(new int[]{Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2]), Integer.parseInt(v[3]),
                            v.length > 5 ? Integer.parseInt(v[4]) : -1, v.length > 5 ? Integer.parseInt(v[5]) : 0});
                }
            }
        } catch (RuntimeException e) {
            ranking.clear();
        }
    }

    /** What is remembered between adventures, as it is written down. */
    private String metaText() {
        StringBuilder sb = new StringBuilder("m2|").append(bestDepth).append('|');
        for (int i = 0; i < ranking.size(); i++) {
            int[] r = ranking.get(i);
            sb.append(i == 0 ? "" : ";").append(r[0]).append(':').append(r[1]).append(':').append(r[2]).append(':').append(r[3]).append(':').append(r[4]).append(':').append(r[5]);
        }
        sb.append('|').append(heroClass).append('|').append(unlocked).append('|').append(lostSpells)
                .append('|').append(matePool).append('|').append(mate.b0).append('|').append(mate.b1).append('|').append(mate.b2).append('|');
        for (int i = 0; i < stock.size(); i++) {
            Item.Thing t = stock.get(i);
            int keep = t.count;
            for (Map.Entry<Item.Thing, Item.Thing> e : unitOf.entrySet()) if (e.getValue() == t) t.count += e.getKey().count;
            sb.append(i == 0 ? "" : ";").append(pack(t));
            t.count = keep;
        }
        sb.append('|');
        for (int i = 0; i < people.length; i++) {
            Person one = people[i];
            sb.append(i == 0 ? "" : ";").append(one.liking).append(':').append(one.met).append(':').append(one.grudge ? 1 : 0).append(':').append(one.holdsStaff ? 1 : 0);
        }
        sb.append('|').append(title).append('|').append(adventures).append('|');
        for (int i = 0; i < 44; i++) sb.append(i == 0 ? "" : ",").append(kills[i]);
        // the names given on the name entry screen
        sb.append('|').append(hex(heroName)).append('|').append(hex(squireName));
        // the two codes that stay on, only when one is
        if (neverHurt || neverTired) sb.append('|').append((neverHurt ? 1 : 0) + (neverTired ? 2 : 0));
        return sb.toString();
    }

    private void saveMeta() {
        p.store(metaKey(), metaText());
        slotMask |= 1 << (slot - 1);
        saveConfig();
    }

    /** Down the stairs (0x40dde0). Floor 61 is the bottom. */
    private void descend() {
        state = DUNGEON;
        floor = floorBelow();
        if (!hasBlaze() && floor < SHOP) runDepth = Math.max(runDepth, floor);
        enterFloor();
        save();
        sound("descend");
        say(floor == SHOP ? Lang.get(lang, Lang.WELCOME) : floorName());
    }

    /**
     * A holy circle (0x407d1b): it brings a fallen companion back, or else restores the hero fully. One use: the
     * line, SE99, and eight frames of light (0x44dd50, EFCT row 17) on the hero, or on the companion brought back;
     * then the nine tiles are plain floor again (0x444710).
     */
    private void holyCircle() {
        holyUsed = true;
        // the panels are drawn again only when the light has gone (0x416000 after 0x44dd50)
        Scene before = scene();
        if (!squireAlive()) {
            Monster.Kind kind = monsterTable.kinds.get(SQUIRE_KIND);
            for (int d = 0; d < 8 && kind != null; d++) {
                int x = px + Dungeon.DX[d], y = py + Dungeon.DY[d];
                if (!map.walkable(x, y) || monsterAt(x, y) != null) continue;
                standMate(x, y, mate.maxHp);
                mate.ch = 100;
                mate.flags = 0;
                mate.timer = 0;
                say(String.format(Lang.get(lang, Lang.REVIVED), kind.name[lang]));
                holyLight(x, y);
                unveil(before, holyFadesAt);
                return;
            }
        }
        heroHp = heroMaxHp;
        ch = 100;
        hng = 1000;
        if (squireAlive() && Math.abs(squire.x - px) < 2 && Math.abs(squire.y - py) < 2) {
            squire.hp = squire.maxHp;
            mate.ch = 100;
        }
        say(Lang.get(lang, Lang.HOLY));
        holyLight(px, py);
        unveil(before, holyFadesAt);
    }

    /** When the used circle's tiles turn back to plain floor; -1 when none is waiting to. */
    private long holyFadesAt = -1;

    private void holyLight(int x, int y) {
        // nobody acts until it has played; a held pad carries on then
        stopWalking();
        long until = clock + 8L * FRAME_MS;
        sound("holy");
        shots.add(new Shot(1, x, y, x, y, clock, until, 0, efct(), 8 * 17, 1f, 0));
        spellLight(x, y, 1, clock, until);
        blowsUntil = Math.max(blowsUntil, until);
        holyFadesAt = until;
    }

    /** A return circle (0x407ee9): up exactly one floor, or home from floor 1. */
    private void returnCircle() {
        stopWalking();
        if (floor == 1) {
            finishRun(RUN_HOME);
            return;
        }
        floor--;
        enterFloor();
        save();
        sound("descend");
        say(String.format(Lang.get(lang, Lang.CIRCLE_UP), floor));
    }

    /**
     * The adventure is over (0x432d00): work out the score, enter it in the
     * ranking, and show the result.
     */
    private void finishRun(int how) {
        waiting.clear();
        boolean blaze = hasBlaze();
        long score = gold;
        for (Item.Thing t : pack) if (how == RUN_DEAD || worn(t)) score += price(t, 0);
        if (how != RUN_DEAD) score += 500L * level;
        if (squireAlive()) score += 500L * mate.level;
        int d = runDepth;
        score += 500L * d;
        if (d > 30) score += 500L * (30 - d);
        if (blaze) score += 500L * Math.max(0, d - floor);
        if (d == 61 && floor < 61) score += 30000;
        if (how == RUN_HOME) title = 90;
        if (title / 10 == 0) score += (title % 10) * (score / 100);
        else if (title / 10 == 9) score += score / 10;
        lastScore = (int) Math.min(score, 9999999);
        lastHow = how;
        bestDepth = Math.max(bestDepth, d);
        // the next companion's points are the depth this adventure reached, and its rows start empty again
        matePool = matePoolFull = Math.min(99, d);
        mate.b0 = mate.b1 = mate.b2 = 0;
        keepForNextTime(how != RUN_DEAD);
        taking.clear();
        // how the six think of the hero after an adventure (0x432fa5): charm and depth both count
        for (Person one : people) {
            one.liking += charm() / 5 * 4;
            if (one.liking > 100) one.grudge = false;
            else if (title / 10 == 5 || title / 10 == 6) one.liking = Math.max(0, one.liking - charm());
            one.liking = Math.min(1000, one.liking + d);
        }
        npcEscort = false;
        npc = null;
        npcType = -1;
        int[] row = {lastScore, level, floor, how == RUN_HOME ? 2 : how == RUN_RETURNED ? 1 : blaze ? 3 : 0, how == RUN_DEAD ? hurtBy : -1, heroClass};
        lastRank = 0;
        while (lastRank < ranking.size() && ranking.get(lastRank)[0] >= lastScore) lastRank++;
        ranking.add(lastRank, row);
        while (ranking.size() > 100) ranking.remove(ranking.size() - 1);
        saveMeta();
        p.store(gameKey(), null);
        letGo();
        monsterTurnAt = -1;
        clearBlows();
        aiming = null;
        stopWalking();
        messageUntil = 0;
        // death and a plain return show the ranking at once (0x44e680, 0x40b9d0); there is no score sheet
        state = how == RUN_HOME ? ENDING : RANKING;
        if (how == RUN_HOME) beginEnding();
        showLast = true;
        afterRanking = quickStart ? TITLE : PREP;
        endingAt = clock;
        music(how == RUN_HOME ? "audio/eb12.mid" : "audio/eb01.mid");
    }

    /** The hero falls (0x44e680): the death sheet plays where they stood, then the result. */
    private void die() {
        waiting.clear();
        arrivalPending = blazeAnswered = false;
        if (state == DYING) return;
        stopWalking();
        letGo();
        monsterTurnAt = -1;
        aiming = null;
        heroHp = 0;
        deathAt = clock;
        deathSaidAt = -1;
        state = DYING;
        sound("death");
    }

    private Sheet deathSheet;

    /** A room packed with monsters, traps and items (0x422bc7): only on floors shallower than an earlier best. */
    private void maybeMonsterHouse() {
        houseRoom = -1;
        houseSprung = false;
        if (floor <= 2 || rnd(22) != 0 || floor >= 0x63 || floor >= bestDepth || floor == 61 || map.roomCount() == 0) return;
        int k = rnd(map.roomCount());
        int[] room = map.room(k);
        if (room[2] * room[3] < 9) return;
        for (int x = room[0]; x < room[0] + room[2]; x++) {
            for (int y = room[1]; y < room[1] + room[3]; y++) {
                if (!map.walkable(x, y) || monsterAt(x, y) != null || (x == px && y == py) || squireAt(x, y) || itemAt(x, y)) continue;
                if (x == map.exitX && y == map.exitY) continue;
                int r = rnd(10);
                if (r <= 2 || r == 7 || r == 8) {
                    if (rnd(3) != 0) {
                        if (monsters.size() < 64) monsters.add(newMonster(x, y));
                    } else {
                        trap[x][y] = rr(0, 6);
                        trapHidden[x][y] = true;
                    }
                } else if (r == 3 || r == 4) {
                    lying.add(items.roll(rnd, floor, luckNow()));
                    lyingAt.add(new int[]{x, y});
                }
            }
        }
        houseRoom = k;
        // everything standing in the room waits there until the hero walks in
        for (Monster m : monsters) if (inRoom(k, m.x, m.y)) m.moveWord = 0xc0;
    }

    private boolean inRoom(int k, int x, int y) {
        int[] room = map.room(k);
        return x >= room[0] && x < room[0] + room[2] && y >= room[1] && y < room[1] + room[3];
    }

    private void renderResult() {
        int artX = (vw - W) / 2;
        if (state == ENDING) {
            // the ending picture is taller than the screen: it rolls slowly upwards, as a scroll would
            int roll = (int) Math.min(1150 - H, (clock - endingAt) / 40);
            p.drawImage("ending", 0, roll, W, H, artX, 0, W, H);
        } else {
            art.title(artX);
        }
        int bx = (vw - 360) / 2, by = state == ENDING ? 250 : 150;
        p.fillRect(bx, by, 360, 150, 0xD0181410);
        String head = lastHow == RUN_HOME ? Lang.get(lang, Lang.HOME)
                : String.format(Lang.get(lang, lastHow == RUN_RETURNED ? Lang.RETURNED : Lang.FELL), floor);
        p.drawText(head, bx + (360 - p.textWidth(head, 15)) / 2, by + 32, 15, 0xFFFFE9A8);
        String line = String.format(Lang.get(lang, Lang.SCORE), lastScore) + "   Lv " + level;
        p.drawText(line, bx + (360 - p.textWidth(line, 15)) / 2, by + 66, 15, 0xFFFFFFFF);
        String rank = Lang.get(lang, Lang.RANKING) + " " + (lastRank + 1) + " / " + ranking.size();
        p.drawText(rank, bx + (360 - p.textWidth(rank, 13)) / 2, by + 96, 13, 0xFFE0E0E0);
        int total = 0;
        for (int k : kills) total += k;
        String felled = String.format(Lang.get(lang, Lang.DEFEATED_COUNT), total);
        p.drawText(felled, bx + (360 - p.textWidth(felled, 12)) / 2, by + 114, 12, 0xFFE0E0E0);
        if (state == ENDING) {
            // the ending lists every kind defeated, as the original's does (0x406dc0)
            int row = 0;
            for (int k = 0; k < 44; k++) {
                if (kills[k] == 0) continue;
                p.drawText(monsterTable.kinds.get(k).name[lang] + "  " + kills[k], artX + 14 + (row / 14) * 210, 24 + (row % 14) * 15, 11, 0xFFFFFFFF);
                row++;
            }
        }
        String on = Lang.get(lang, Lang.TAP_ON);
        p.drawText(on, bx + (360 - p.textWidth(on, 12)) / 2, by + 136, 12, 0xFFB0B0B0);
    }

    // ----- the preparation screen (docs/screen_menus.md 1): STARTUP frame 0 with the STATUS and SQUIRE panels, or
    // the STARTUP ITEM and STOCK ITEM lists. The original reaches it after the name entry and after every
    // adventure; here NEW GAME opens it. -----

    /** Test switch: with this on, NEW GAME starts the adventure at once and a finished one returns to the title. */
    public static boolean quickStart;
    private boolean prepItems;
    /** The list row touched once: 0.. in the left list, 100.. in the right; a second touch moves it. */
    private int prepPick = -1;
    private final List<Item.Thing> prepKit = new ArrayList<>();
    private Sheet classSheet;
    /** Where the ranking leads when it closes, and the first row it shows when opened from the title. */
    private int afterRanking = TITLE, rankTop;
    /** What last hurt the hero: a monster's number, 100 a trap, 200 hunger, 300 another adventurer. */
    private int hurtBy = -1;

    private String heroDisplayName() { return heroName.isEmpty() ? Lang.get(lang, Lang.HERO_NAME) : heroName; }

    /** Open the preparation screen. */
    public void openPreparation() {
        if (!classOpen(heroClass)) heroClass = NOVICE;
        prepItems = false;
        prepPick = -1;
        buildKit();
        state = PREP;
    }

    public boolean preparing() { return state == PREP; }
    public boolean listOpen() { return listSlot >= 0; }
    public int turns() { return turns; }

    /** What a new hero of this class is handed (0x4313b3): shown in the first rows of the STARTUP ITEM list. */
    private void buildKit() {
        prepKit.clear();
        prepKit.add(new Item.Thing(items.get(Item.BREAD)));
        if (heroClass == WIZARD) {
            prepKit.add(new Item.Thing(items.get(77)));
            prepKit.add(new Item.Thing(items.get(37)));
        } else {
            prepKit.add(new Item.Thing(items.get(heroClass == ARCHER ? 1 : 21)));
            prepKit.add(new Item.Thing(items.get(26)));
        }
    }

    private List<Item.Thing> prepRight() {
        List<Item.Thing> rest = new ArrayList<>();
        for (Item.Thing t : stock) if (!taking.contains(t) && t.count > 0) rest.add(t);
        return rest;
    }

    /** Units taken from a stock stack on the preparation screen: the unit row, and the stack it came from. */
    private final Map<Item.Thing, Item.Thing> unitOf = new java.util.HashMap<>();

    private Item.Thing sameThing(Item.Thing t) {
        Item.Thing u = new Item.Thing(t.kind);
        u.plus = t.plus;
        u.cursed = t.cursed;
        u.known = t.known;
        u.charges = t.charges;
        u.durability = t.durability;
        u.element = t.element;
        u.atkBonus = t.atkBonus;
        u.defBonus = t.defBonus;
        u.dexBonus = t.dexBonus;
        u.intBonus = t.intBonus;
        u.aglBonus = t.aglBonus;
        u.prefix = t.prefix;
        u.rustProof = t.rustProof;
        return u;
    }

    /** DUNGEON: a new hero sets out with what was moved to the STARTUP ITEM list (0x409dec). */
    private void startAdventure() {
        if (!classOpen(heroClass)) heroClass = NOVICE;
        newHero();
        adventures = Math.min(99999, adventures + 1);
        // what comes from the stock has its nature forgotten except for what the identify and return scrolls
        // are (0x409e58); it leaves the stock for good
        for (Item.Thing t : taking) {
            if (pack.size() >= PACK_SIZE) {
                // what does not fit goes back to its stack
                Item.Thing from = unitOf.get(t);
                if (from != null) from.count += t.count;
                continue;
            }
            t.known = false;
            stock.remove(t);
            pack.add(t);
        }
        // a stack taken down to nothing leaves the stock
        for (int i = stock.size() - 1; i >= 0; i--) if (stock.get(i).count <= 0) stock.remove(i);
        unitOf.clear();
        saveMeta();
        taking.clear();
        startPlaying();
    }

    private void prepRow(int x, int y, Item.Thing t, boolean blue, boolean picked) {
        art.draw("WND_ITEM", picked ? (blue ? 8 : 6) : blue ? 4 : 5, x, y);
        if (t == null) return;
        int icon = t.kind.floorFrame >= 15 ? 0 : t.kind.floorFrame + 5;
        p.drawImage("SICON", (icon % 16) * 12, (icon / 16) * 12, 12, 12, x + 2, y + 2, 12, 12);
        String name = t.kind.name[lang] + (t.plus != 0 ? (t.plus > 0 ? " +" : " ") + t.plus : "");
        p.drawText(name, x + 21, y + 12, 11, SHADOW);
        p.drawText(name, x + 20, y + 11, p.textWidth(name, 11) <= 150 ? 11 : 9, t.prefix >= 0 ? INK_GOLD : t.cursed ? INK_RED : INK);
        if (!blue) smallDigits(t.count, x + 190, y + 2, 1);
    }

    private void portrait(Sheet sheet, int x, int y) {
        art.draw("STARTUP", 28, x, y);
        // the walk toward the viewer, as the original's portraits show (row 12 of the sheet)
        int frame = 96 + (int) (clock / 120 % 8);
        if (frame < sheet.count()) sheet.drawCentred(p, frame, x + 40 + CENTRE_X, y + 40 + CENTRE_Y + 16);
    }

    private void renderPrep() {
        int ax = (vw - W) / 2;
        art.draw("STARTUP", 0, ax, 0);
        // OPTION, from the original's toolbar, on the stone above the name
        art.drawState("BTNSYS", 1, 0, 3, ax + 290, 24);
        String name = heroDisplayName();
        ink(name, ax + 258 + (128 - p.textWidth(name, 14)) / 2, 97, 14, INK);
        art.draw("STARTUP", 3 + heroClass, ax + 280, 127);
        art.drawState("STARTUP", 8, 0, 3, ax + 268, 352);
        art.drawState("STARTUP", 9, 0, 3, ax + 268, 292);
        if (prepItems) {
            art.drawState("STARTUP", 11, 0, 3, ax + 268, 160);
            List<Item.Thing> right = prepRight();
            for (int r = 0; r < 24; r++) {
                Item.Thing l = r < prepKit.size() ? prepKit.get(r) : r - prepKit.size() < taking.size() ? taking.get(r - prepKit.size()) : null;
                prepRow(ax + 48, 60 + 14 * r, l, r > 0 && r < prepKit.size() && l.kind.equipment(), prepPick == r);
                prepRow(ax + 404, 60 + 14 * r, r < right.size() ? right.get(r) : null, false, prepPick == 100 + r);
            }
            art.draw("WND_ITEM", 7, ax + 48, 396);
            art.draw("WND_ITEM", 7, ax + 404, 396);
            renderPrepInfo();
            return;
        }
        art.drawState("STARTUP", 10, 0, 3, ax + 268, 220);
        // STATUS: the title where a name would be, then the hero's record
        int px = ax + 40, py = 28;
        art.draw("STARTUP", 1, px, py);
        portrait(heroSheet(), px + 64, py + 44);
        String rank = title == 0 ? Lang.get(lang, Lang.NO_TITLE) : titleName();
        ink(rank, px + 39 + (130 - p.textWidth(rank, 13)) / 2, py + 153, 13, title / 10 == 5 || title / 10 == 6 ? 0xFFFF9080 : INK);
        int killed = 0;
        for (int k : kills) killed += k;
        smallDigits(adventures, px + 188, py + 168, 1);
        smallDigits(Math.min(99999, killed), px + 188, py + 188, 1);
        smallDigits(bestDepth, px + 180, py + 208, 1);
        smallDigits(matePoolFull, px + 180, py + 240, 1);
        for (int i = 0; i < 4; i++) {
            if (classOpen(i + 1)) art.drawState("STARTUP", 15 + i, heroClass == i + 1 ? 2 : 0, 3, px + 32, py + 284 + 20 * i);
        }
        // not in the original, where nobody can be a novice again (0x46c580)
        if (heroClass != NOVICE) {
            // the heading makes room for it: clean stone from the same picture, and the word at the left
            p.drawImage("ui/STARTUP_01_zh", 31, 264, 148, 19, px + 31, py + 264, 148, 19);
            p.drawText(Lang.CLASS_HEAD[lang], px + 41, py + 280, 15, 0x90FFFFFF);
            p.drawText(Lang.CLASS_HEAD[lang], px + 40, py + 279, 15, 0xFF101010);
            art.drawBlank("STARTUP", 12, 3, px + NOVICE_X, py + NOVICE_Y);
            String back = Lang.NOVICE_AGAIN[lang];
            p.drawText(back, px + NOVICE_X + 32 - p.textWidth(back, 12) / 2, py + NOVICE_Y + 15, 12, 0xFF181408);
        }
        // SQUIRE: the points the last adventure earned, spent on three rows, and what they do to its growth
        int sx = ax + 396, sy = 28;
        art.draw("STARTUP", 2, sx, sy);
        portrait(mateSheet(), sx + 64, sy + 44);
        String mateIs = squireName.isEmpty() ? mateName() : squireName;
        ink(mateIs, sx + 39 + (130 - p.textWidth(mateIs, 13)) / 2, sy + 153, 13, INK);
        smallDigits(mate.b0, sx + 100, sy + 168, 3);
        smallDigits(mate.b1, sx + 100, sy + 188, 2);
        smallDigits(mate.b2, sx + 100, sy + 208, 1);
        smallDigits(matePool, sx + 100, sy + 232, 1);
        for (int i = 0; i < 3; i++) {
            art.drawState("STARTUP", 13, 0, 3, sx + 120, sy + 164 + 20 * i);
            art.drawState("STARTUP", 14, 0, 3, sx + 156, sy + 164 + 20 * i);
        }
        art.drawState("STARTUP", 12, 0, 3, sx + 120, sy + 228);
        // Growing line (0x40b040): three |sin| curves, half a pixel taller for each point in the row
        p.fillRect(sx + 29, sy + 253, 152, 92, 0xFF000000);
        int[] b = {mate.b0, mate.b1, mate.b2}, colour = {0xFF23CBF5, 0xFFEA5B17, 0xFFFFEF63}, yoff = {1, 4, 6};
        double[] amp = {50, 55, 40}, period = {100, 90, 120};
        for (int i = 2; i >= 0; i--) {
            for (int x = 0; x < 152; x++) {
                int v = (int) (Math.sin(x / period[i]) * (b[i] * 0.5 + amp[i]));
                int y = Math.max(0, Math.min(91, 91 - yoff[i] - Math.abs(v)));
                p.fillRect(sx + 29 + x, sy + 253 + y, 1, 1, colour[i]);
            }
        }
    }

    /** The button beside the heading of the four classes, inside the STATUS panel. */
    private static final int NOVICE_X = 118, NOVICE_Y = 263;

    private void askClass(int c) {
        sound("menu");
        askKind = ASK_CLASS;
        askIndex = c;
        classSheet = new Sheet(p, SHEET_PREFIX[c] + "000");
        state = ASK_STAIRS;
    }

    private void tapPrep(int tx, int ty) {
        if (tapPrepBox(tx - (vw - W) / 2, ty)) return;
        if (tx >= (vw - W) / 2 + 286 && tx < (vw - W) / 2 + 354 && ty >= 20 && ty < 50) {
            openOptions();
            return;
        }
        int x = tx - (vw - W) / 2, y = ty;
        if (x >= 268 && x < 380 && y >= 352 && y < 400) {
            // DUNGEON asks first (0x409dec)
            sound("menu");
            askKind = ASK_START;
            state = ASK_STAIRS;
        } else if (x >= 268 && x < 380 && y >= 292 && y < 340) {
            sound("menu_back");
            saveMeta();
            state = TITLE;
        } else if (x >= 268 && x < 380 && y >= (prepItems ? 160 : 220) && y < (prepItems ? 208 : 268)) {
            sound("menu");
            prepItems = !prepItems;
            prepPick = -1;
        } else if (prepItems) {
            tapPrepLists(x, y);
        } else if (heroClass != NOVICE && x >= 40 + NOVICE_X - 6 && x < 40 + NOVICE_X + 70 && y >= 28 + NOVICE_Y - 6 && y < 312) {
            askClass(NOVICE);
        } else if (x >= 72 && x < 220 && y >= 312 && y < 392) {
            int c = (y - 312) / 20 + 1;
            if (classOpen(c) && c != heroClass) askClass(c);
        } else if (x >= 512 && x < 584 && y >= 190 && y < 252) {
            int row = Math.min(2, (y - 192) / 20);
            int[] b = {mate.b0, mate.b1, mate.b2};
            if (x < 548 && matePool > 0) {
                matePool--;
                b[row]++;
            } else if (x >= 548 && b[row] > 0) {
                b[row]--;
                matePool++;
            } else {
                return;
            }
            mate.b0 = b[0];
            mate.b1 = b[1];
            mate.b2 = b[2];
            saveMeta();
        } else if (x >= 512 && x < 584 && y >= 254 && y < 280) {
            // RESET empties the rows back into the pool
            sound("menu");
            matePool = matePoolFull;
            mate.b0 = mate.b1 = mate.b2 = 0;
            saveMeta();
        }
    }

    /**
     * One touch marks a row and shows what the thing is, a second one, or the button beside the box, moves it across.
     * The original moves at one click and tells about a thing at the right button (0x411f80); a finger has only one.
     */
    private void tapPrepLists(int x, int y) {
        if (y < 60 || y >= 396) return;
        int r = (y - 60) / 14, now;
        if (x >= 48 && x < 240 && r < prepKit.size() + taking.size()) now = r;
        else if (x >= 404 && x < 596 && r < prepRight().size()) now = 100 + r;
        else {
            prepPick = -1;
            return;
        }
        if (now != prepPick) {
            prepPick = now;
            sound("menu_move");
        } else if (prepMovable()) {
            movePicked();
        } else {
            // the starting items cannot be changed (0x46c55c)
            say(Lang.get(lang, Lang.KIT_FIXED));
        }
    }


    /** The thing whose row is marked on the preparation screen, or null. */
    private Item.Thing prepShown() {
        if (!prepItems || prepPick < 0) return null;
        List<Item.Thing> l = new ArrayList<>(prepKit);
        l.addAll(taking);
        int i = prepPick;
        if (prepPick >= 100) {
            l = prepRight();
            i -= 100;
        }
        return i < l.size() ? l.get(i) : null;
    }

    private boolean prepMovable() { return prepPick >= prepKit.size(); }

    /** Left and top of the box in the original's picture (0x40efc6..0x40f06d): under the row, or over it, and shifted toward the middle. */
    private int[] prepBox() {
        int list = prepPick >= 100 ? 404 : 48, y = 60 + 14 * (prepPick % 100 + 1);
        if (y + 196 > H) y -= 196 + 14;
        return new int[]{list < W / 2 - 102 ? list + 102 : list - 102, y};
    }

    /** Left, top, width and height of the button that moves the thing: beside the box and next to the row, for the original has none. */
    private int[] prepMove() {
        int[] b = prepBox();
        boolean under = b[1] > 60 + 14 * (prepPick % 100);
        return new int[]{prepPick >= 100 ? b[0] + 206 : b[0] - 106, under ? b[1] + 2 : b[1] + 154, 104, 40};
    }

    /** A touch on the box or its button, which lie over the other buttons of the screen; false when it is on neither. */
    private boolean tapPrepBox(int x, int y) {
        if (prepShown() == null) return false;
        int[] b = prepBox(), m = prepMove();
        if (prepMovable() && x >= m[0] && x < m[0] + m[2] && y >= m[1] && y < m[1] + m[3]) {
            movePicked();
            return true;
        }
        if (x < b[0] || x >= b[0] + 204 || y < b[1] || y >= b[1] + 196) return false;
        prepPick = -1;
        sound("menu_back");
        return true;
    }

    private void renderPrepInfo() {
        Item.Thing t = prepShown();
        if (t == null) return;
        int ax = (vw - W) / 2, x = ax + prepBox()[0], y = prepBox()[1], m[] = prepMove();
        // everything is known on this screen (0x40a68b), whatever the last adventure knew
        allKnown = true;
        renderInfo(t, x, y);
        allKnown = false;
        art.drawState("BOTTUN", 5, 0, 3, x + 168, y + 8);
        if (prepMovable()) button(ax + m[0], m[1], m[2], m[3], Lang.TAKE_ALONG[lang][prepPick >= 100 ? 0 : 1]);
    }

    /** The marked thing goes across, a stack one unit at a time (0x411f80). */
    private void movePicked() {
        if (prepPick < 100) {
            Item.Thing u = taking.get(prepPick - prepKit.size()), from = unitOf.get(u);
            if (from != null) {
                from.count++;
                if (--u.count <= 0) {
                    taking.remove(u);
                    unitOf.remove(u);
                    prepPick = -1;
                }
            } else {
                taking.remove(u);
                prepPick = -1;
            }
        } else {
            Item.Thing t = prepShown();
            boolean room = prepKit.size() + taking.size() < PACK_SIZE;
            if (t.count > 1) {
                // gathered into one row on the left
                Item.Thing u = null;
                for (Map.Entry<Item.Thing, Item.Thing> e : unitOf.entrySet()) if (e.getValue() == t) u = e.getKey();
                if (u == null && room) {
                    u = sameThing(t);
                    u.count = 0;
                    unitOf.put(u, t);
                    taking.add(u);
                }
                if (u != null) {
                    u.count++;
                    t.count--;
                }
            } else {
                if (room) taking.add(t);
                prepPick = -1;
            }
        }
        sound("menu");
    }

    /** The class-change question (0x40b1e0): the class's own panel, STARTUP frames 23-26, with YES and NO. */
    private void renderClassQuestion() {
        int x = (vw - 440) / 2, y = 114;
        // the novice's panel is the one of the name entry, with a box for the name
        art.draw("STARTUP", askIndex == NOVICE ? 19 : 22 + askIndex, x, y);
        if (askIndex == NOVICE) ink(heroDisplayName(), x + 151, y + 41, 14, INK);
        if (classSheet != null) portrait(classSheet, x + 30, y + 32);
        int line = 0;
        for (String part : Lang.CLASS_ABOUT[lang][askIndex].split("\n")) {
            for (String one : wrap(part, 262, 12)) {
                if (line < 4) ink(one, x + 150, y + 68 + 16 * line + 12, 12, INK);
                line++;
            }
        }
        String ask = String.format(Lang.get(lang, askIndex == NOVICE ? Lang.CLASS_ASK_NOVICE : Lang.CLASS_ASK), Lang.CLASSES[lang][askIndex]);
        ink(ask, x + (440 - p.textWidth(ask, 13)) / 2, y + 163, 13, INK);
        art.drawState("BOTTUN", 8, 0, 3, x + 146, y + 172);
        art.drawState("BOTTUN", 9, 0, 3, x + 246, y + 172);
    }

    // ----- the ranking panel (docs/screen_menus.md 4): RANK frame 0, six rows of two lines, EXIT -----

    /** Ranking rows: score, level, floor, how it ended (0 fell, 1 came back, 2 home with the Elder Blaze, 3 fell carrying it), cause, class. */
    private void renderRanking() {
        int x = (vw - 512) / 2, y = 16;
        if (!showLast) art.title((vw - W) / 2);
        art.draw("RANK", 0, x, y);
        int first = showLast ? Math.max(lastRank - 5, 0) : rankTop;
        String who = heroDisplayName();
        for (int k = 0; k < 6 && first + k < ranking.size(); k++) {
            int i = first + k, ry = y + 60 + 50 * k;
            int[] r = ranking.get(i);
            // the row this adventure made is lit
            if (showLast && i == lastRank) p.fillRect(x + 44, ry, 392, 48, 0x40FFFFFF);
            String n = (i + 1) + ":", sc = String.valueOf(r[0]), lv = String.valueOf(r[1]);
            ink(n, x + 76 - p.textWidth(n, 14), ry + 14, 14, 0xFFFFFFFF);
            ink("SC", x + 78, ry + 14, 14, 0xFFFFFFFF);
            ink(sc + ":", x + 150 - p.textWidth(sc, 14), ry + 14, 14, 0xFFFFFFFF);
            p.drawText(who, x + 161, ry + 15, 14, 0xFF000000);
            p.drawText(who, x + 160, ry + 14, 14, 0xFFFFE763);
            ink(":LV", x + 284, ry + 14, 14, 0xFFFFFFFF);
            ink(lv + ":" + Lang.CLASSES[0][r[5]].toUpperCase(), x + 336 - p.textWidth(lv, 14), ry + 14, 14, 0xFFFFFFFF);
            String line = rankLine(r);
            int colour = r[3] == 2 ? 0xFFFFFF6B : r[3] == 1 ? 0xFFEEEEEE : r[3] == 0 ? 0xFFDF2020 : 0xFFEA6C1A;
            int size = p.textWidth(line, 13) <= 350 ? 13 : 10;
            p.drawText(line, x + 77, ry + 32, size, 0xFF000000);
            p.drawText(line, x + 76, ry + 31, size, colour);
        }
        art.drawState("BOTTUN", 10, 0, 3, x + 228, y + 364);
        if (!showLast) for (int i = 0; i < 4; i++) art.drawState("RANK", 1 + i, 0, 3, x + 452, y + new int[]{84, 144, 208, 268}[i]);
    }

    private void tapRanking(int tx, int ty) {
        int x = tx - (vw - 512) / 2, y = ty - 16;
        if (!showLast && x >= 444 && x < 484 && y >= 84 && y < 324) {
            rankTop += y < 142 ? -6 : y < 206 ? -1 : y < 266 ? 1 : 6;
            rankTop = Math.max(0, Math.min(ranking.size() - 6, rankTop));
            sound("menu_move");
            return;
        }
        sound("menu");
        if (afterRanking == PREP) openPreparation();
        else state = TITLE;
    }

    // ----- input -----

    // The walking stick, in place of the original's direction pad (sub-window 2, 0x4137c0). It has the pad's eight ways
    // and SEARCH in its middle (0x4996d8), at a size and a place the player chooses. The touch area is larger than the
    // picture; a thumb that lands on the knob steers from where it landed, one that lands on the ring walks that way
    // at once; and a way once taken is kept until the thumb is well into the next, so it does not flicker between two.
    private static final int[] STICK_R = {44, 54, 68};
    /** The size chosen, and the middle's place: thousandths of the screen's width, and down from the top; -1 at home. */
    private int stickSize = 1;
    /** The three pieces that can be put anywhere: the stick, ATTACK and MOVE. */
    private static final int STICK = 0, HIT = 1, MOVE = 2;
    private final int[] placeX = {-1, -1, -1}, placeY = {-1, -1, -1};
    private static final int[] HIT_R = {36, 43, 54}, MOVE_R = {32, 38, 48};
    /** The stick only turns the hero, and MOVE and ATTACK do the rest; else the stick walks, as the original's pad did. */
    private boolean stickAims = true;
    /** Which set of pictures it has (tools/MakeStick.java), and for each: the knob's half size and how far it leans, in radii. */
    private int stickStyle = 2;
    private static final float[] STICK_KNOB = {0.54f, 0.42f, 0.54f, 0.46f, 0.54f, 0.46f}, STICK_LEAN = {0.38f, 0.3f, 0.42f, 0.2f, 0.38f, 0.12f};
    /** Where the thumb steers from, and where the knob is drawn from the middle. */
    private int steerX, steerY, knobX, knobY;
    /** A finger that went down on the knob and has not steered: SEARCH when it is let go. */
    private boolean padSearch;

    private int stickR() { return pieceR(STICK); }
    private int stickCX() { return pieceCX(STICK); }
    private int stickCY() { return pieceCY(STICK); }

    private int pieceR(int i) { return (i == STICK ? STICK_R : i == HIT ? HIT_R : MOVE_R)[stickSize]; }

    private int pieceCX(int i) {
        int r = pieceR(i), x = Math.round(placeX[i] * vw / 1000f);
        if (placeX[i] < 0 && i == STICK) x = r + 20;
        else if (placeX[i] < 0) {
            // at home the two buttons lie under the thumb the stick leaves free, MOVE up and inward from ATTACK
            x = pieceR(HIT) + 22 + (i == MOVE ? (pieceR(HIT) + pieceR(MOVE) + 8) * 45 / 100 : 0);
            if (stickCX() <= vw / 2) x = vw - x;
        }
        return Math.max(r + 4, Math.min(vw - r - 4, x));
    }

    private int pieceCY(int i) {
        int r = pieceR(i), y = placeY[i];
        if (y < 0) y = H - 18 - pieceR(i == MOVE ? HIT : i) - (i == MOVE ? (pieceR(HIT) + pieceR(MOVE) + 8) * 9 / 10 : 0);
        return Math.max(MATE_Y + 54 + r + 2, Math.min(H - r - 4, y));
    }

    private void loadStick() {
        String data = p.fetch("stick");
        if (data == null) return;
        try {
            String[] f = data.split(",");
            stickSize = Math.max(0, Math.min(STICK_R.length - 1, Integer.parseInt(f[0])));
            placeX[STICK] = Integer.parseInt(f[1]);
            placeY[STICK] = Integer.parseInt(f[2]);
            // four fields: written before Glass became the game's own stick, so the style in it was not chosen against it
            if (f.length > 4) stickStyle = Math.max(0, Math.min(STICK_KNOB.length - 1, Integer.parseInt(f[3])));
            // five fields: written when there was only the stick
            if (f.length < 10) return;
            stickAims = !f[5].equals("0");
            for (int i = HIT; i <= MOVE; i++) {
                placeX[i] = Integer.parseInt(f[4 + 2 * i]);
                placeY[i] = Integer.parseInt(f[5 + 2 * i]);
            }
        } catch (RuntimeException e) {
            stickSize = 1;
            sendHome();
        }
    }

    private void saveStick() {
        p.store("stick", stickSize + "," + placeX[STICK] + "," + placeY[STICK] + "," + stickStyle + ",1," + (stickAims ? 1 : 0)
                + "," + placeX[HIT] + "," + placeY[HIT] + "," + placeX[MOVE] + "," + placeY[MOVE]);
    }

    private void sendHome() {
        java.util.Arrays.fill(placeX, -1);
        java.util.Arrays.fill(placeY, -1);
    }

    private static double far(int dx, int dy) { return Math.sqrt((double) dx * dx + (double) dy * dy); }

    /** Direction being held (0 = up the screen, then clockwise), or -1. */
    private int pad = -1;
    private boolean padTouch;

    /**
     * Hold or release a direction, as the original's arrow and number-pad
     * keys do. 0 is up the screen, 2 right, 4 down, 6 left; odd numbers are
     * the diagonals. -1 releases.
     */
    public void setPad(int dir) {
        walkOnly = false;
        hold(dir);
    }

    private void hold(int dir) {
        if (dir >= 0) aiming = null;
        if (dir >= 0 && state == MAPVIEW) state = DUNGEON;
        pad = dir;
        if (dir < 0 || state != DUNGEON) return;
        if (walking) {
            // finish the step in progress, then follow the pad
            int current = route.get(0);
            route.clear();
            route.add(current);
        } else if (!busy()) {
            startNextStep();
        }
    }

    // With the stick that only turns: the way it is pushed, the way the hero has yet to be turned to (a step or a blow
    // is seen out first), and the two buttons. A press that comes while something plays out is kept for a moment.
    // Turning on the spot costs no turn (0x4137c8).
    private int aim = -1, turnTo = -1;
    private boolean moveHeld, hitHeld, hitWanted;
    /** The way held is MOVE's, which never strikes a monster the player can see. */
    private boolean walkOnly;
    private long moveUntil = -1, hitUntil = -1, hitDownAt, hitAgainAt;
    private static final int KEEP_MS = 600, REPEAT_MS = 500;
    /** Which finger is on which piece, and the one that came down first; -1 for none. */
    private int mainFinger = -1, stickFinger = -1, moveFinger = -1, hitFinger = -1;

    /** Everything held is let go of, whatever the fingers still do. */
    private void letGo() {
        pad = aim = turnTo = -1;
        padTouch = padSearch = moveHeld = hitHeld = hitWanted = walkOnly = false;
        moveUntil = hitUntil = -1;
        stickFinger = moveFinger = hitFinger = -1;
    }

    /** The way MOVE would walk. */
    private int wayNow() { return aim >= 0 ? aim : turnTo >= 0 ? turnTo : facing; }

    /** Whether MOVE and ATTACK take touches just now. */
    private boolean buttonsLive() { return stickAims && state == DUNGEON && !helpShown && listSlot < 0; }

    /** The button under a touch, HIT or MOVE, or -1. A second thumb is given more room, so a near miss is no other command. */
    private int buttonAt(int x, int y, boolean second) {
        double best = second ? 1.6 : 1.15;
        int which = -1;
        if (y < topEnd() || onMatePanel(x, y)) return -1;
        for (int i = HIT; i <= MOVE; i++) {
            double d = far(x - pieceCX(i), y - pieceCY(i)) / pieceR(i);
            if (d > best) continue;
            best = d;
            which = i;
        }
        return which;
    }

    /** What is seen of a monster: not one unseen, or taken for a thing on the floor. */
    private boolean inSight(Monster m) { return clock >= m.appearAt && (!(m.invisible || m.disguised) || canSeeInvisible()); }

    /** An enemy within the hero's reach one step that way; one that cannot be seen only when it may be told. */
    private Monster foeBeside(int dir, boolean unseenToo) {
        if (!map.canStep(px, py, dir)) return null;
        int x = px + Dungeon.DX[dir], y = py + Dungeon.DY[dir];
        Monster m = monsterAt(x, y);
        if (m != null) return unseenToo || inSight(m) ? m : null;
        return npcHostile && npcAt(x, y) ? npc : null;
    }

    private boolean clearLine(int tx, int ty) {
        int n = Math.max(Math.abs(tx - px), Math.abs(ty - py));
        for (int s = 1; s < n; s++) if (!map.walkable(px + Math.round((tx - px) * (float) s / n), py + Math.round((ty - py) * (float) s / n))) return false;
        return true;
    }

    /**
     * Whom ATTACK would strike: the one the hero faces, else the one beside with the least turning; and for one who
     * strikes from afar the first along the way faced, else the nearest in plain sight, the awake before the sleeping.
     */
    private Monster foe(boolean unseenToo) {
        Monster m = foeBeside(wayNow(), unseenToo);
        for (int k = 1; k <= 7 && m == null; k++) m = foeBeside(wayNow() + (k % 2 == 1 ? (k + 1) / 2 : 8 - k / 2) & 7, false);
        if (m != null || !(aiming != null || heroClass == WIZARD || canShoot())) return m;
        List<Monster> all = new ArrayList<>(monsters);
        if (npc != null && npcHostile) all.add(npc);
        int least = Integer.MAX_VALUE, way = wayNow();
        for (Monster one : all) {
            if (!targetable(one) || !inSight(one) || !clearLine(one.x, one.y)) continue;
            int dx = one.x - px, dy = one.y - py, n = Math.max(Math.abs(dx), Math.abs(dy));
            // those beside the hero were looked at above
            if (n < 2) continue;
            boolean ahead = dx == n * Dungeon.DX[way] && dy == n * Dungeon.DY[way];
            int far = n + (ahead ? 0 : one.sleeping() ? 200 : 100);
            if (far >= least) continue;
            least = far;
            m = one;
        }
        return m;
    }

    /** ATTACK, once nothing is playing out. A fresh press may also pick a quarrel with a friend in front, who is asked about first. */
    private void strike(boolean fresh) {
        hitAgainAt = clock + ATTACK_MS;
        if (aiming != null && !fresh) return;
        Monster m = foe(true);
        if (aiming != null) {
            // a staff or scroll waiting for its mark
            if (m != null) target(m.x, m.y);
            return;
        }
        if (m != null) {
            stopWalking();
            if (m == npc) attackAdventurer();
            else attack(m);
            return;
        }
        int way = wayNow();
        if (fresh && npc != null && !npcHostile && !npcEscort && map.canStep(px, py, way) && npcAt(px + Dungeon.DX[way], py + Dungeon.DY[way])) {
            letGo();
            npcAsk(0, String.format(Lang.get(lang, Lang.NPC_FIGHT), npcName()), false);
        }
    }

    /** The stick that only turns and its buttons, each time the hero is free to act. */
    private void act() {
        if (!stickAims || walking || busy()) return;
        if (turnTo >= 0) {
            facing = turnTo;
            if (aim < 0) turnTo = -1;
        }
        if (hitWanted) {
            hitWanted = false;
            if (hitHeld || clock <= hitUntil) strike(true);
        } else if (hitHeld && clock - hitDownAt >= REPEAT_MS && clock >= hitAgainAt) strike(false);
        if (state != DUNGEON || busy() || walking) return;
        if (pad < 0 && moveUntil >= 0) {
            // a tap on MOVE that came a little early: its one step
            boolean now = clock <= moveUntil;
            moveUntil = -1;
            if (!now) return;
            walkOnly = true;
            pad = wayNow();
            startNextStep();
            pad = -1;
        }
    }

    private void press(int which, int id) {
        if (which == HIT) {
            hitFinger = id;
            hitHeld = hitWanted = true;
            hitDownAt = clock;
            hitUntil = clock + KEEP_MS;
            if (!walking && !busy()) act();
            return;
        }
        moveFinger = id;
        moveHeld = walkOnly = true;
        moveUntil = walking || busy() ? clock + KEEP_MS : -1;
        hold(wayNow());
    }

    /** A finger came down: the first one, or another beside it. */
    public void fingerDown(int id, int x, int y, boolean first) {
        if (first) {
            if (padTouch || moveHeld || hitHeld) letGo();
            mainFinger = id;
        }
        if (buttonsLive()) {
            int which = buttonAt(x, y, !first);
            if (which >= 0) {
                // a finger still on that button keeps it
                if ((which == HIT ? hitFinger : moveFinger) < 0) press(which, id);
                return;
            }
            if (!first && onPad(x, y)) {
                if (!padTouch) {
                    stickFinger = id;
                    stickDown(x, y);
                }
                return;
            }
        }
        if (!first) {
            rightTap(x, y);
            return;
        }
        mainDown(x, y);
        if (padTouch) stickFinger = id;
    }

    public void fingerMove(int id, int x, int y) {
        if (id == stickFinger) {
            if (padTouch) steer(x, y, stickAims ? aim : pad);
        } else if (id == mainFinger && id != hitFinger && id != moveFinger) mainMove(x, y);
    }

    public void fingerUp(int id) {
        if (id == hitFinger) {
            hitFinger = -1;
            hitHeld = false;
        }
        if (id == moveFinger) {
            moveFinger = -1;
            moveHeld = false;
            hold(-1);
        }
        if (id == mainFinger) {
            mainFinger = -1;
            mainUp();
        }
        if (id == stickFinger) {
            stickFinger = -1;
            stickUp();
        }
    }

    /** The system took the touch away: nothing is held any more, and nothing is done about it. */
    public void fingersGone() {
        letGo();
        if (mainFinger >= 0) mainUp();
        mainFinger = -1;
    }

    private boolean onPad(int x, int y) { return y >= topEnd() && far(x - stickCX(), y - stickCY()) <= stickR() * 1.3; }

    /** The way from (ax, ay) to a touch, or -1 close by. The way already held keeps 30 degrees each side, not 22.5. */
    private int padDirection(int x, int y, int ax, int ay, int now) {
        int dx = x - ax, dy = y - ay;
        if (far(dx, dy) < stickR() * 0.3) return -1;
        double turn = Math.atan2(dx, -dy) / (Math.PI / 4);
        if (now >= 0) {
            double off = Math.abs(turn - now) % 8;
            if (Math.min(off, 8 - off) < 30 / 45.0) return now;
        }
        return ((int) Math.round(turn) + 8) % 8;
    }

    private void stickDown(int x, int y) {
        padTouch = true;
        int cx = stickCX(), cy = stickCY();
        boolean knob = far(x - cx, y - cy) <= stickR() * 0.45;
        steerX = knob ? x : cx;
        steerY = knob ? y : cy;
        padSearch = knob;
        steer(x, y, -1);
    }

    private void steer(int x, int y, int now) {
        int dx = x - steerX, dy = y - steerY;
        double k = Math.min(1, stickR() * STICK_LEAN[stickStyle] / Math.max(1, far(dx, dy)));
        knobX = (int) Math.round(dx * k);
        knobY = (int) Math.round(dy * k);
        int dir = padDirection(x, y, steerX, steerY, now);
        padSearch &= dir < 0;
        if (!stickAims) {
            setPad(dir);
            return;
        }
        aim = dir;
        if (dir < 0) return;
        turnTo = dir;
        if (!walking && !busy() && state == DUNGEON) facing = dir;
        if (moveHeld && dir != pad) hold(dir);
    }

    /** A finger went down. On the pad it starts walking; anywhere else it is a tap. */
    public void touchDown(int x, int y) { fingerDown(0, x, y, true); }
    public void touchMove(int x, int y) { fingerMove(0, x, y); }
    public void touchUp() { fingerUp(0); }

    private void mainDown(int x, int y) {
        art.press(x, y);
        // the code box: the original opens it for P with Esc and Space held (0x40a365); here two seconds on the
        // hero's portrait of the preparation screen's status panel
        int qx = x - (vw - W) / 2;
        if (state == PREP && !prepItems && qx >= 104 && qx < 184 && y >= 72 && y < 152) codeHoldAt = clock;
        if (state == PROLOGUE) {
            prologueHeld = true;
            prologueDownAt = clock;
            return;
        }
        if (state == STICK_SET) {
            stickSettingDown(x, y);
        } else if (state == DUNGEON && !helpShown && onPad(x, y) && !onList(x, y)) {
            stickDown(x, y);
        } else {
            tap(x, y);
        }
    }

    private void mainMove(int x, int y) {
        if (state == STICK_SET) stickSettingMove(x, y);
        // a finger held on the stance track drags the knob; off the track it stays where it was (0x41bdf0)
        if (state == SQUIRE_WND && sliderHeld && onSlider(x, y)) slideTo(x);
        if (state == OPTIONS && dragging >= 0) touchOptions(x, y, false);
    }

    private void mainUp() {
        art.release();
        if (stickHeld) {
            stickHeld = false;
            saveStick();
        }
        dragging = -1;
        sliderHeld = false;
        codeHoldAt = -1;
        endHeld = false;
        if (state == PROLOGUE && prologueHeld) {
            prologueHeld = false;
            // a short tap skips it (the right button in the original); a held finger only speeds it up
            if (clock - prologueDownAt < 250) {
                sound("menu_back");
                endPrologue();
            }
        }
    }

    private void stickUp() {
        if (padTouch) {
            padTouch = false;
            aim = -1;
            if (!stickAims) setPad(-1);
            if (padSearch && state == DUNGEON && !walking) search();
            padSearch = false;
        }
    }

    public void tap(int x, int y) {
        if (state == MAPVIEW) {
            // any touch closes the map (0x4503bb)
            state = DUNGEON;
            return;
        }
        if (state == DUNGEON && helpShown) {
            // and any touch closes HELP, but for its own buttons: the companion's pages, which the original does not have
            for (int i = 0; i < (helpPage == 0 ? 1 : 3); i++) {
                int[] b = helpButton(i);
                if (x < b[0] || x >= b[0] + b[2] || y < b[1] - 4 || y >= b[1] + b[3] + 4 || i == 2) continue;
                sound("menu_move");
                helpPage = helpPage == 0 ? 1 : (helpPage + (i == 0 ? HELP_PAGES - 1 : 1)) % HELP_PAGES;
                return;
            }
            sound("menu_back");
            helpShown = false;
            helpPage = 0;
            return;
        }
        if (state == STICK_SET) {
            stickSettingDown(x, y);
            mainUp();
            return;
        }
        if (state == MENU_WND) {
            tapMenu(x, y);
            return;
        }
        if (state == CHEAT_WND) {
            tapCheats(x, y);
            return;
        }
        if (state == TITLE) tapTitle(x, y);
        else if (state == SLOTS) tapSlots(x, y);
        else if (state == NAME_ENTRY) tapNameEntry(x, y);
        else if (state == OPTIONS) touchOptions(x, y, true);
        else if (state == PROLOGUE) return;
        else if (state == INVENTORY) tapInventory(x, y);
        else if (state == ENDING) touchEnding();
        else if (state == RESULT) {
            showLast = true;
            afterRanking = TITLE;
            state = RANKING;
            music("audio/eb01.mid");
        } else if (state == RANKING) tapRanking(x, y);
        else if (state == PREP) tapPrep(x, y);
        else if (state == SPELLS) tapSpells(x, y);
        else if (state == STOCK) tapStock(x, y);
        else if (state == STATUS_WND) {
            sound("menu_back");
            state = DUNGEON;
        } else if (state == SQUIRE_WND) tapSquireWindow(x, y);
        else if (state == ASK_STAIRS) {
            tapQuestion(x, y);
        } else if (state == DYING) {
            if (deathSaidAt >= 0) finishRun(RUN_DEAD);
        } else tapDungeon(x, y);
    }

    private void tapTitle(int x, int y) {
        x -= (vw - W) / 2;
        if (x < 215 || x > 430) return;
        // four lines where the original has its four; the options its buttons along the top gave way to stand where CREDIT did
        int line = y < 232 ? -1 : (y - 232) / 32;
        if (line == 0) {
            // NEW GAME: the slot panel, then name entry and the prologue (0x40c377)
            if (quickStart) {
                sound("menu");
                startAdventure();
            } else {
                openSlots(1);
            }
        } else if (line == 1) {
            if (!quickStart) openSlots(2);
            else if (load()) startPlaying();
            else say(Lang.get(lang, Lang.NO_SAVE));
        } else if (line == 2) {
            openOptions();
        } else if (line == 3) {
            p.quit();
        }
    }

    private boolean npcNearTap(int x, int y) {
        if (npc == null || npc.dyingAt >= 0) return false;
        float nx = vw / 2f + (npc.x - cameraX() - (npc.y - cameraY())) * (TILE_W / 2f);
        float ny = H / 2f + 20 + (npc.x - cameraX() + (npc.y - cameraY())) * (TILE_H / 2f) - 24;
        return (nx - x) * (nx - x) + (ny - y) * (ny - y) < 30 * 30;
    }

    private void tapDungeon(int x, int y) {
        if (tapControls(x, y)) return;
        if (aiming != null) {
            Monster best = monsterNearTap(x, y);
            if (best != null) target(best.x, best.y);
            else if (npcNearTap(x, y)) target(npc.x, npc.y);
            else target(-1, -1);
            return;
        }
        if (npc != null && npc.dyingAt < 0 && !npcHostile && !npcEscort && beside(px, py, npc.x, npc.y) && !busy() && !walking) {
            // a tap on a friendly adventurer beside the hero asks whether to fight it (0x4073b3)
            float nx = vw / 2f + (npc.x - cameraX() - (npc.y - cameraY())) * (TILE_W / 2f);
            float ny = H / 2f + 20 + (npc.x - cameraX() + (npc.y - cameraY())) * (TILE_H / 2f) - 24;
            if ((nx - x) * (nx - x) + (ny - y) * (ny - y) < 30 * 30) {
                npcAsk(0, String.format(Lang.get(lang, Lang.NPC_FIGHT), npcName()), false);
                return;
            }
        }
        if ((heroClass == WIZARD || canShoot()) && npc != null && npc.dyingAt < 0 && !beside(px, py, npc.x, npc.y)
                && onOriginalView(npc.x, npc.y) && npcNearTap(x, y) && monsterNearTap(x, y) == null && !busy() && !walking) {
            // one who can strike from afar may click a person at any distance in view: a friend is asked about
            // first, never an escort (0x410caa's range test, 0x40738d..0x4073c4)
            if (npcHostile) attackAdventurer();
            else if (!npcEscort) npcAsk(0, String.format(Lang.get(lang, Lang.NPC_FIGHT), npcName()), false);
            return;
        }
        if (hand != null && (hand.kind.id == 6 || hand.kind.category == Item.STAFF) && !(heroClass == WIZARD || canShoot())) {
            // a held knife or staff goes at the monster tapped, from where the hero stands (0x4130f0)
            Monster mark = monsterNearTap(x, y);
            if (mark != null && !beside(px, py, mark.x, mark.y)) {
                if (!busy() && !walking) useHand(mark.x, mark.y);
                return;
            }
            // or at an adventurer tapped from a distance (the same routine takes whoever is on the tile, 0x41f57a)
            if (mark == null && npc != null && npc.dyingAt < 0 && !beside(px, py, npc.x, npc.y)) {
                float nx = vw / 2f + (npc.x - cameraX() - (npc.y - cameraY())) * (TILE_W / 2f);
                float ny = H / 2f + 20 + (npc.x - cameraX() + (npc.y - cameraY())) * (TILE_H / 2f) - 24;
                if ((nx - x) * (nx - x) + (ny - y) * (ny - y) < 30 * 30) {
                    if (!busy() && !walking) useHand(npc.x, npc.y);
                    return;
                }
            }
        }
        if (heroClass == WIZARD || canShoot()) {
            // an arrow or a spell at the monster tapped, from where the hero stands (0x4033a0)
            Monster shot = monsterNearTap(x, y);
            if (shot != null && (heroClass == WIZARD || !beside(px, py, shot.x, shot.y))) {
                if (!busy() && !walking) {
                    if (heroClass == WIZARD) castAt(shot.x, shot.y);
                    else attack(shot);
                }
                return;
            }
        }
        // screen -> tile, measured from the tile the camera is centred on
        float wx = x - vw / 2f, wy = y - (H / 2f + 20);
        float fx = cameraX() + (wx / (TILE_W / 2f) + wy / (TILE_H / 2f)) / 2f;
        float fy = cameraY() + (wy / (TILE_H / 2f) - wx / (TILE_W / 2f)) / 2f;
        if (!walking && Math.round(fx) == px && Math.round(fy) == py) {
            // a click on the hero's own tile is Search (0x415b54)
            search();
            return;
        }
        walkTo(Math.round(fx), Math.round(fy));
    }

    /** The monster in sight whose body is nearest a tap, so tall figures are easy to hit; null if none is close. */
    private Monster monsterNearTap(int x, int y) {
        Monster best = null;
        float bestD = 44 * 44;
        for (Monster m : monsters) {
            if (!targetable(m) || clock < m.appearAt || ((m.invisible || m.disguised) && !canSeeInvisible())) continue;
            float mx = vw / 2f + (m.x - cameraX() - (m.y - cameraY())) * (TILE_W / 2f);
            float my = H / 2f + 20 + (m.x - cameraX() + (m.y - cameraY())) * (TILE_H / 2f) - 24;
            float d = (mx - x) * (mx - x) + (my - y) * (my - y);
            if (d < bestD) {
                bestD = d;
                best = m;
            }
        }
        return best;
    }

    /**
     * Head for a tile, like a left-click in the original: walk there, and
     * attack if a monster is standing on it. If already walking, the new
     * route starts after the current step.
     */
    public void walkTo(int tx, int ty) {
        if (map == null || busy()) return;
        int fromX = px, fromY = py;
        if (walking) {
            fromX += Dungeon.DX[facing];
            fromY += Dungeon.DY[facing];
        }
        List<Integer> path = map.path(fromX, fromY, tx, ty);
        if (walking) {
            int current = route.get(0);
            route.clear();
            route.add(current);
            route.addAll(path);
        } else {
            route.clear();
            route.addAll(path);
            if (!route.isEmpty()) startNextStep();
        }
    }

    // ----- drawing -----

    private float cameraX() { return px + (walking ? Dungeon.DX[facing] * stepProgress : 0f) - (clock < knockUntil ? knockDX : 0); }
    private float cameraY() { return py + (walking ? Dungeon.DY[facing] * stepProgress : 0f) - (clock < knockUntil ? knockDY : 0); }

    public void render() {
        art.chinese = lang == Lang.ZH;
        if (state == OPTIONS) {
            // the panel sits over whatever it was opened from
            state = optFrom;
            render();
            state = OPTIONS;
            renderOptions();
            return;
        }
        if (state == STICK_SET || state == MENU_WND || state == CHEAT_WND) {
            int over = state;
            state = DUNGEON;
            render();
            state = over;
            if (over == STICK_SET) renderStickSetting();
            else if (over == CHEAT_WND) renderCheats();
            else renderMenu();
            return;
        }
        p.fillRect(0, 0, vw, H, 0xFF000000);
        // where the original's window has wallpaper, the title's own fire goes on to both edges (tools/MakeBackdrop.java)
        if (onBackdrop()) p.drawImage("backdrop", (1100 - vw) / 2, 0, vw, H, 0, 0, vw, H);
        int artX = (vw - W) / 2;
        if (state == TITLE || state == SLOTS || (state == ASK_STAIRS && (askKind == ASK_OVERWRITE || askKind == ASK_CD))) {
            art.title(artX);
            if (state != TITLE) renderSlots();
            if (state == ASK_STAIRS) renderQuestion();
        } else if (state == MAPVIEW) {
            renderFloorMap();
        } else if (state == NAME_ENTRY) {
            renderNameEntry();
        } else if (state == PROLOGUE) {
            renderPrologue();
        } else if (state == PREP) {
            renderPrep();
        } else if (state == INVENTORY) {
            renderDungeon();
            renderInventory();
        } else if (state == ENDING) {
            renderEnding();
        } else if (state == RESULT) {
            renderResult();
        } else if (state == RANKING) {
            renderRanking();
        } else if (state == SPELLS) {
            renderDungeon();
            renderSpells();
        } else if (state == STOCK) {
            renderStock();
        } else if (state == STATUS_WND) {
            renderDungeon();
            renderStatusWindow();
        } else if (state == SQUIRE_WND) {
            renderDungeon();
            renderSquireWindow();
        } else if (state == ASK_STAIRS && (askKind == ASK_START || askKind == ASK_CLASS)) {
            renderPrep();
            if (askKind == ASK_CLASS) renderClassQuestion();
            else renderQuestion();
        } else {
            renderDungeon();
            if (state == ASK_STAIRS) renderQuestion();
        }
        if (state == TITLE || state == PREP) {
            if (clock < messageUntil) ink(message, (vw - p.textWidth(message, 15)) / 2, state == PREP ? H - 8 : H - 40, 15, INK);
        } else if (state != ASK_STAIRS && state != RANKING) {
            // the HELP tables lie where the messages are written
            if (!helpShown || state != DUNGEON) renderMessages();
        }
        // CONTRAST adds its amount to every colour (0x414c20); a white veil of that strength comes close
        if (contrast > 0) p.fillRect(0, 0, vw, H, (contrast << 24) | 0xFFFFFF);
    }

    private void renderDungeon() {
        float cx = cameraX(), cy = cameraY();
        float sqx = -100, sqy = -100;
        if (squireAlive()) {
            float t = Math.max(0f, Math.min(1f, (clock - squire.movedAt) / STEP_MS));
            sqx = squire.fromX + (squire.x - squire.fromX) * t;
            sqy = squire.fromY + (squire.y - squire.fromY) * t;
        }
        lightPass(cx, cy, sqx, sqy);
        int originX = vw / 2, originY = H / 2 + 20;
        int range = 22;
        int x0 = Math.max(0, (int) cx - range), x1 = Math.min(Dungeon.SIZE - 1, (int) cx + range);
        int y0 = Math.max(0, (int) cy - range), y1 = Math.min(Dungeon.SIZE - 1, (int) cy + range);

        List<Standing> standing = new ArrayList<>();
        for (int sum = x0 + y0; sum <= x1 + y1; sum++) {
            for (int x = x0; x <= x1; x++) {
                int y = sum - x;
                if (y < y0 || y > y1 || !map.hasTile(x, y)) continue;
                int sx = originX + Math.round((x - cx - (y - cy)) * (TILE_W / 2f));
                int sy = originY + Math.round((x - cx + (y - cy)) * (TILE_H / 2f));
                // the tile number is the frame: floor, a wall piece or part of the stairs patch, darkened by the
                // light map's shade for the cell (0x44ac0c: shade table cell[6])
                p.setShade(shade[x][y]);
                tiles.draw(p, map.tile[x][y], sx - TILE_W / 2, sy - TILE_H / 2);
                int there = goneTrap != null && goneTrap[0] == x && goneTrap[1] == y && clock < goneTrap[3] ? (int) goneTrap[2]
                        : trapHidden[x][y] ? -1 : trap[x][y];
                if (there >= 0) {
                    int frame = 40 + TRAP_FRAME[there];
                    tiles.draw(p, frame, sx - TILE_W / 2, sy + TILE_H / 2 - tiles.height(frame));
                }
                if (map.decor[x][y] != 0) {
                    Standing s = new Standing();
                    s.decor = map.decor[x][y];
                    s.x = x;
                    s.y = y;
                    s.depth = x + y;
                    standing.add(s);
                }
            }
        }
        // items lie flat, so they go on top of the floor and under everyone
        for (int i = 0; i < lying.size(); i++) {
            int[] at = lyingAt.get(i);
            p.setShade(shadeAt(at[0], at[1]));
            if ((lying.get(i) == flying && clock < flyUntil) || veiled(lying.get(i))) continue;
            int frame = lying.get(i).kind.floorFrame;
            int sx = originX + Math.round((at[0] - cx - (at[1] - cy)) * (TILE_W / 2f));
            int sy = originY + Math.round((at[0] - cx + (at[1] - cy)) * (TILE_H / 2f));
            floorItems.draw(p, frame, sx - TILE_W / 2, sy + 8 - floorItems.height(frame));
        }
        for (int i = goneThings.size() - 1; i >= 0; i--) {
            Object[] t = goneThings.get(i);
            if (clock >= (Long) t[3]) {
                goneThings.remove(i);
                continue;
            }
            int x = (Integer) t[1], y = (Integer) t[2], frame = ((Item.Thing) t[0]).kind.floorFrame;
            p.setShade(shadeAt(x, y));
            floorItems.draw(p, frame, originX + Math.round((x - cx - (y - cy)) * (TILE_W / 2f)) - TILE_W / 2,
                    originY + Math.round((x - cx + (y - cy)) * (TILE_H / 2f)) + 8 - floorItems.height(frame));
        }
        drawMarks(cx, cy, originX, originY);
        Standing h = new Standing();
        h.hero = true;
        h.x = cx;
        h.y = cy;
        h.depth = cx + cy + 0.01f;
        standing.add(h);
        List<Monster> figures = new ArrayList<>(monsters);
        if (squire != null) figures.add(squire);
        if (npc != null) figures.add(npc);
        for (Monster m : figures) {
            if (clock < m.appearAt) continue;
            float t = Math.max(0f, Math.min(1f, (clock - m.movedAt) / STEP_MS));
            Standing s = new Standing();
            s.monster = m;
            s.look = m.look(clock);
            s.x = m.fromX + (m.x - m.fromX) * t;
            s.y = m.fromY + (m.y - m.fromY) * t;
            if (s.look != null && (s.look.x != m.x || s.look.y != m.y)) {
                s.x = s.look.x;
                s.y = s.look.y;
            }
            s.depth = s.x + s.y;
            standing.add(s);
        }
        for (int i = ghosts.size() - 1; i >= 0; i--) {
            Monster.Look l = ghosts.get(i);
            if (clock >= l.until) {
                ghosts.remove(i);
                continue;
            }
            Standing s = new Standing();
            s.monster = l.who;
            s.look = l;
            s.x = l.x;
            s.y = l.y;
            s.depth = s.x + s.y;
            standing.add(s);
        }
        // back to front; a simple insertion sort is plenty for a screenful
        for (int i = 1; i < standing.size(); i++) {
            Standing s = standing.get(i);
            int j = i - 1;
            while (j >= 0 && standing.get(j).depth > s.depth) {
                standing.set(j + 1, standing.get(j));
                j--;
            }
            standing.set(j + 1, s);
        }
        for (Standing s : standing) {
            int sx = originX + Math.round((s.x - cx - (s.y - cy)) * (TILE_W / 2f));
            int sy = originY + Math.round((s.x - cx + (s.y - cy)) * (TILE_H / 2f));
            // the light of the figure's own cell (0x44ae8a): for one on the move, the cell it is stepping onto, the
            // whole step through (it is entered there on the map as it sets off); the hero is drawn unshaded (0x44b496)
            p.setShade(s.hero ? 1 : s.look != null ? shadeAt(s.look.x, s.look.y) : s.monster != null ? shadeAt(s.monster.x, s.monster.y) : shadeAt(Math.round(s.x), Math.round(s.y)));
            if (s.decor != 0) {
                int frame = s.decor;
                if (frame >= Dungeon.FIXTURE_FIRST && frame < Dungeon.FIXTURE_FIRST + FIXTURE_FRAMES) {
                    // an animated fixture: its number is the frame it starts on
                    frame = Dungeon.FIXTURE_FIRST + (int) ((frame - Dungeon.FIXTURE_FIRST + clock / 100) % fixtureFrames);
                }
                tiles.draw(p, frame, sx - tiles.width(frame) / 2, sy + decorTop(frame));
            } else if (s.hero) {
                if (state == DYING) {
                    // DEAD00<class>: twelve frames for each of no armour, cloth or leather, and metal mail (0x4153a0)
                    if (deathSheet == null || !deathSheet.name.equals("DEAD00" + heroClass)) deathSheet = new Sheet(p, "DEAD00" + heroClass);
                    int first = armour == null ? 0 : armour.kind.icon == 8 ? 24 : 12;
                    if (first >= deathSheet.count()) first -= 12;
                    int frame = first + (int) Math.min(11, (clock - deathAt) * 12 / (DEATH_MS - 300));
                    deathSheet.drawCentred(p, frame, sx + CENTRE_X, sy + CENTRE_Y);
                    continue;
                }
                drawPerson(heroSheet(), heroFrame(), facing, heroLooksNow(), true, sx, sy, 1);
            } else {
                Monster m = s.monster;
                if (m.invisible && !canSeeInvisible() && m.dyingAt < 0) continue;
                if ((s.look != null ? s.look.disguised : m.disguised) && !canSeeInvisible()) {
                    // the Mimic sits there as a chest, the Xeroc as a statue
                    if (m.kind.number == 31) floorItems.draw(p, 0x0d, sx - TILE_W / 2, sy + 8 - floorItems.height(0x0d));
                    else tiles.draw(p, 0x47, sx - TILE_W / 2, sy + TILE_H / 2 - tiles.height(0x47));
                    continue;
                }
                Sheet look = m == squire ? mateSheet() : m == npc ? npcSheet : m.kind.sheet;
                if (m.dyingAt >= 0 && clock - m.dyingAt >= REACT_MS) {
                    // squeezed narrower each frame, the height kept (0x44af4d: 0.8 - 0.175 a frame)
                    int step = (int) Math.min(4, (clock - m.dyingAt - REACT_MS) / FRAME_MS);
                    look.drawCentredSquashed(p, monsterFrame(m), sx + CENTRE_X, sy + CENTRE_Y, 0.8f - 0.175f * step);
                } else {
                    drawPerson(look, monsterFrame(m), m.facing, looksOf(m), false, sx, sy,
                            s.look != null ? shadeAt(s.look.x, s.look.y) : shadeAt(m.x, m.y));
                }
                // the original's marks beside a monster asleep (0x44b068) or confused (0x44b0d7)
                if (m != squire && m != npc && m.dyingAt < 0) {
                    if (s.look != null ? s.look.asleep : m.sleeping()) mark(0, 12, sx - 8, sy - 60);
                    if (s.look != null ? s.look.confused : m.confused) mark(3, 6, sx - 16, sy - 60);
                }
                // hit points bar: full for an untouched monster of its level
                int max = Math.max(1, m.maxHp);
                int bar = Math.max(1, Math.min(28, 28 * Math.max(0, clock < m.barUntil ? m.barHp : s.look != null ? s.look.hp : m.hp) / max));
                int barY = sy - (m == squire ? 40 : FOOT_Y + 8);   // the companion is short
                p.fillRect(sx - 15, barY, 30, 4, 0xA0000000);
                p.fillRect(sx - 14, barY + 1, bar, 2, m == squire ? 0xFF40C040 : m == npc ? (panelShown().npcHostile ? 0xFFE04030 : 0xFF60A0FF) : 0xFFE04030);
                if (m == npc) p.drawText(npcName(), sx - p.textWidth(npcName(), 10) / 2, barY - 3, 10, 0xFFFFFFFF);
            }
        }

        p.setShade(1);
        renderShots(cx, cy, originX, originY);
        renderPops(cx, cy, originX, originY);
        // HELP.V10 lies over the scene; the bar, the panel and the buttons stay on top of it
        if (helpShown && state == DUNGEON && helpPage == 0) renderHelp();
        renderFrame();
        renderMiniMap();
        renderBar();
        renderButtons();
        // a weapon, armour or shield list brings the status sheet down with it, to preview the marked row (0x415ad2)
        if (listSlot >= 1 && listSlot <= 3 && state == DUNGEON) renderStatusWindow();
        renderList();
        // the HELP tables reach under them on a narrow screen
        if (!helpShown || state != DUNGEON) drawPad();
        else renderHelpPages();
    }

    // ----- the original's play screen (docs/screen_play.md): frame, map button, floor box, equipment bar, panel -----
    // The original is an 800x600 window holding a 512x400 play view and separate item, pad and squire windows.
    // Here the play view fills the screen: the pieces keep their own places from the left edge (map button, floor
    // box, bar) and from the right edge (Lv/Hng/HP/CH panel); the other windows open over it.

    private static final int BAND = 16, BAR_Y = BAND, BAR_X = 88, SLOT_Y = BAR_Y + 2;
    /** Slot x inside the bar (table 0x468644); the last is the port's own, the bag that opens the items. */
    private static final int[] SLOT_AT = {2, 38, 74, 110, 146, 194, 234, 274};
    private static final int BAG = 7, BAR_W = 308;
    /** Palette colours the interface text uses: 0x1d, its shadow 0xa4, cursed 0xba, prefixed 0x6f, unknown 0xa9. */
    private static final int INK = 0xFFDDDDDD, SHADOW = 0xFF2B2E6B, INK_RED = 0xFFCB1212, INK_GOLD = 0xFFF8DC78, INK_DIM = 0xFF7A7CBA;
    private final Art art;
    private final Sheet font, mapButton, squireBar, smallIcons, labels;
    /** The hero's and the companion's names, from the name entry; empty until one is given. */
    private String heroName = "", squireName = "";

    private static int slotX(int i) { return BAR_X + SLOT_AT[i]; }

    /** The class command's number (0x417cb0): the class, the archer's order + 4, or the wizard's spell + 9. */
    private int commandIcon() {
        return 22 + (heroClass < ARCHER ? heroClass : heroClass == ARCHER ? mate.order + 4 : 9 + Math.max(0, spell));
    }

    /** DrawNum (0x41ca20) with the large white digits, 12 wide, ending at `right`. */
    private void bigDigits(int n, int right, int y) {
        String s = String.valueOf(Math.max(0, n));
        for (int i = 0; i < s.length(); i++) font.draw(p, s.charAt(i) - '0', right - 12 * (s.length() - i), y);
    }

    /** The 8x12 digits: set 1 white, 2 red, 3 light blue, 4 white with a grey edge. */
    private void smallDigits(int n, int right, int y, int set) {
        String s = String.valueOf(Math.max(0, n));
        for (int i = 0; i < s.length(); i++) font.draw(p, 10 * set + s.charAt(i) - '0', right - 8 * (s.length() - i), y);
    }

    /** The game's text: light grey with a one-pixel dark blue shadow (0x41cb20). */
    private void ink(String text, int x, int y, int size, int colour) {
        p.drawText(text, x + 1, y + 1, size, SHADOW);
        p.drawText(text, x, y, size, colour);
    }

    /**
     * The stone chrome of one of the game's windows round a client area (0x451f80): a caption band cut from a
     * FRAME.RX2 frame (1 main, squire and pad; 2 item; 3 question) and 4-pixel edges.
     */
    private void chrome(int frame, int x, int y, int w, int h) {
        int fw = art.w("FRAME", frame), band = (art.h("FRAME", frame) - 20) / 2;
        for (int at = -4; at < w + 4; at += fw) art.drawPart("FRAME", frame, 0, 20, Math.min(fw, w + 4 - at), band, x + at, y - band);
        for (int at = 0; at < h; at += 16) {
            art.drawPart("FRAME", frame, 0, 0, 4, Math.min(16, h - at), x - 4, y + at);
            art.drawPart("FRAME", frame, 4, 0, 4, Math.min(16, h - at), x + w, y + at);
        }
        for (int at = -4; at < w + 4; at += fw) art.drawPart("FRAME", frame, 0, 16, Math.min(fw, w + 4 - at), 4, x + at, y + h);
    }

    private void renderFrame() { chrome(1, 4, BAND, vw - 8, H - BAND - 4); }

    /** One slot of the bar (0x415d00). */
    private void slot(int i, Item.Thing t) {
        int x = slotX(i), y = SLOT_Y;
        if ((heroClass == ARCHER && i == 3) || (heroClass == WIZARD && (i == 1 || i == 3))) {
            // the archer has no shield hand; the wizard neither weapon nor shield
            art.draw("MN_MAT", heroClass == ARCHER ? 3 : 4, x, y);
            return;
        }
        art.draw("MN_MAT", i == BAG && state == INVENTORY ? 1 : 0, x, y);
        if (i == BAG) {
            art.draw("MN_ICON", 97, x, y);
        } else if (i == 6) {
            art.draw("MN_ICON", commandIcon(), x, y);
        } else if (t == null) {
            art.draw("MN_ICON", i == 0 ? 20 : 16 + i, x, y);
        } else if (i == 5) {
            art.draw("MN_ICON", t.kind.icon == 5 ? 12 : Math.min(16, t.kind.icon), x, y);
            smallDigits(t.kind.category == Item.STAFF ? t.charges : t.count, x + 32, y + 20, 4);
        } else {
            art.draw("MN_ICON", i == 0 || i == 4 ? 10 : 48 + t.kind.id, x, y);
            if (i >= 1 && i <= 3) {
                int w = 28 * Math.max(0, Math.min(100, t.durability)) / 100;
                bars.drawPart(p, 3, x + 2, y + 26, w == 0 && t.durability > 0 ? 1 : w);
                bars.draw(p, 0, x, y + 24);
            }
            if (t.cursed && t.known) bars.draw(p, 4, x, y);
        }
        if (listSlot == i) {
            p.fillRect(x, y, 32, 1, INK_RED);
            p.fillRect(x, y + 31, 32, 1, INK_RED);
            p.fillRect(x, y, 1, 32, INK_RED);
            p.fillRect(x + 31, y, 1, 32, INK_RED);
        }
    }

    private void renderBar() {
        // the map button and the floor's number in its box (0x416910): the shop shows none
        mapButton.draw(p, state == MAPVIEW ? 1 : 0, 8, BAR_Y + 4);
        art.draw("MN_MAT", 2, 44, BAR_Y + 4);
        if (floor < SHOP) bigDigits(floor, 44 + 28, BAR_Y + 11);
        // the bar's stone, 268 wide, longer by the bag's slot
        art.drawPart("WND_ETC", 0, 0, 0, 220, 36, BAR_X, BAR_Y);
        art.drawPart("WND_ETC", 0, 268 - (BAR_W - 220), 0, BAR_W - 220, 36, BAR_X + 220, BAR_Y);
        slot(0, ring1);
        slot(1, weapon);
        slot(2, armour);
        slot(3, shield);
        slot(4, ring2);
        slot(5, aiming != null ? aiming : hand);
        slot(6, null);
        slot(BAG, null);

        // the Lv/Hng/HP/CH panel (0x416000): no numbers for HP or CH, they are on the status sheet
        int x = vw - 136, y = BAR_Y;
        art.draw("WND_ETC", state == STATUS_WND ? 2 : 1, x, y);
        Panel shown = panelShown();
        smallDigits(shown.level, x + 36, y + 8, 1);
        smallDigits(shown.hng / 10, x + 84, y + 8, 1);
        // the red behind the HP bar flickers when a quarter or less is left, faster as it falls
        int pct = shown.maxHp == 0 ? 100 : Math.max(0, shownHeroHp()) * 100 / shown.maxHp;
        int[] reds = {0xFFCB1212, 0xFFDA1414, 0xFFE23314, 0xFFEA5015};
        int flick = pct <= 10 ? (int) (clock / 33) & 3 : pct <= 20 ? (int) (clock / 66) & 3 : pct <= 25 ? (int) (clock / 100) & 3 : 0;
        p.fillRect(x + 28, y + 24, 84, 8, reds[flick]);
        bars.drawPart(p, 1, x + 28, y + 24, 84 * pct / 100);
        p.fillRect(x + 28, y + 36, 84, 8, reds[0]);
        bars.drawPart(p, 2, x + 28, y + 36, 84 * shown.ch / 100);
        condition(shown.badge, x + 96, y + 4);
        if (!shown.mark.isEmpty()) p.drawText(shown.mark, x + 100, y + 20, 10, 0xFFFFE080);
    }

    /** The touch controls, in the original's art: MENU between the bar and the panel, the companion under the panel. */
    /** Left, top, width and height of the MENU button. */
    private int[] topButton() { return new int[]{vw - 144 - 56, BAR_Y + 8, 56, 24}; }

    /** The way to the list of cheat codes, under MENU. */
    private int[] cheatButton() { return new int[]{vw - 144 - 56, BAR_Y + 50, 56, 22}; }

    private boolean onCheatButton(int x, int y) {
        int[] b = cheatButton();
        return x >= b[0] - 8 && x < b[0] + b[2] + 4 && y >= topEnd() && y < b[1] + b[3] + 6;
    }

    /** Where the controls along the top end. */
    private static int topEnd() { return BAR_Y + 46; }

    /** Small to look at, but it takes touches all round it up to the screen's edge. */
    private boolean onMenuButton(int x, int y) { return y < topEnd() && x >= topButton()[0] - 24 && x < vw - 138; }

    private void renderButtons() {
        int[] b = topButton();
        art.drawState("BTNSYS", 11, state == MENU_WND ? 2 : 0, 3, b[0], b[1]);
        int[] c = cheatButton();
        button(c[0], c[1], c[2], c[3], Lang.CHEAT[lang]);
        renderMatePanel();
    }

    // ----- the companion under the hero's panel: level, name, condition, HP and CH; a tap opens its window and what it has eaten -----

    private static final int MATE_Y = BAND + 54;

    private boolean onMatePanel(int x, int y) { return x >= vw - 138 && y >= topEnd() && y < MATE_Y + 56; }

    private void renderMatePanel() {
        int x = vw - 136, y = MATE_Y;
        // the hero's panel again (WND_ETC 1); its fullness and condition boxes give way to the name
        art.draw("WND_ETC", 1, x, y);
        p.drawImage("stone", 4, 4, 88, 18, x + 38, y + 2, 88, 18);
        p.fillRect(x + 38, y + 5, 87, 15, 0xFF000000);
        Panel shown = panelShown();
        smallDigits(shown.mateLevel, x + 36, y + 8, 1);
        boolean alive = shown.mateAlive && squire != null;
        int cond = alive ? shown.mateCond : 0;
        String mark = alive ? shown.mateMark : Lang.MARKS[lang][6];
        int room = cond != 0 ? 56 : mark.isEmpty() ? 83 : 81 - p.textWidth(mark, 10);
        String name = squireName.isEmpty() ? mateName() : squireName;
        int size = 11;
        while (size > 8 && p.textWidth(name, size) > room) size--;
        p.clip(x + 38, y + 5, room + 2, 15);
        p.drawText(name, x + 41, y + 16, size, alive ? INK : INK_DIM);
        p.unclip();
        if (cond != 0) condition(cond, x + 96, y + 5);
        else if (!mark.isEmpty()) p.drawText(mark, x + 123 - p.textWidth(mark, 10), y + 16, 10, alive ? 0xFFFFE080 : INK_RED);
        p.fillRect(x + 28, y + 24, 84, 8, alive ? 0xFFCB1212 : 0xFF202020);
        p.fillRect(x + 28, y + 36, 84, 8, alive ? 0xFFCB1212 : 0xFF202020);
        if (!alive) return;
        Monster.Look look = squire.look(clock);
        int hp = clock < squire.barUntil ? squire.barHp : look != null ? look.hp : squire.hp;
        bars.drawPart(p, 1, x + 28, y + 24, 84 * Math.max(0, Math.min(shown.mateMax, hp)) / Math.max(1, shown.mateMax));
        bars.drawPart(p, 2, x + 28, y + 36, 84 * Math.max(0, Math.min(100, shown.mateCh)) / 100);
    }

    /** The companion's condition as a frame of ST_CON, 0 when it is well. */
    private int mateCondition() {
        int mf = mate.flags;
        return (mf & Companion.CONFUSED) != 0 ? 1 : (mf & Companion.ASLEEP) != 0 ? 2 : (mf & Companion.PARALYSED) != 0 ? 3
                : (mf & Companion.FROZEN) != 0 ? 4 : (mf & Companion.BLIND) != 0 ? 5 : mateHeldBy != null ? 3 : 0;
    }

    // ----- the menu: options, the stick, help, back to the title -----

    private static final int MENU_WND = 21, CHEAT_WND = 22;
    private static final int MENU_OPTION = 0, MENU_STICK = 1, MENU_HELP = 2, MENU_CODE = 3, MENU_TITLE = 4, MENU_BACK = 5;

    public boolean menuOpen() { return state == MENU_WND; }

    private int[] menuButton(int i) { return new int[]{(vw - 200) / 2, 82 + 46 * i, 200, 38}; }

    private void renderMenu() {
        p.fillRect(0, 0, vw, H, 0x70000000);
        int[] a = menuButton(0), z = menuButton(MENU_BACK);
        int x = a[0] - 14, y = a[1] - 14, w = a[2] + 28, h = z[1] + z[3] + 14 - y;
        p.fillRect(x, y, w, h, 0xF0141210);
        chrome(1, x, y, w, h);
        for (int i = 0; i <= MENU_BACK; i++) {
            int[] b = menuButton(i);
            button(b[0], b[1], b[2], b[3], Lang.MENU_ITEMS[lang][i]);
        }
    }

    private void tapMenu(int x, int y) {
        state = DUNGEON;
        for (int i = 0; i < MENU_BACK; i++) {
            int[] b = menuButton(i);
            if (x < b[0] || x >= b[0] + b[2] || y < b[1] - 4 || y >= b[1] + b[3] + 4) continue;
            if (i == MENU_OPTION) {
                openOptions();
                return;
            }
            sound("menu");
            if (i == MENU_TITLE) {
                // the original's SAVE asks and writes (0x4117a0); here the game keeps itself and CONTINUE takes it up as it was
                save();
                state = TITLE;
                letGo();
                music("audio/eb01.mid");
            } else if (i == MENU_STICK) state = STICK_SET;
            else if (i == MENU_CODE) openCheats();
            else openHelp(0);
            return;
        }
        sound("menu_back");
    }

    /** The lines being shown (0x41c580): what was said at one moment stacks, up to three lines. */
    private final List<String> block = new ArrayList<>();
    private long blockClock = -1;

    private void renderMessages() {
        if (clock >= messageUntil || block.isEmpty()) return;
        // beside the stick and the buttons where they stand in the band's way
        int left = 16, right = vw - 16;
        for (int i = STICK; i <= (stickAims ? MOVE : STICK); i++) {
            int r = pieceR(i), cx = pieceCX(i), cy = pieceCY(i);
            if (cy + r <= H - 82 || cy - r >= H - 24) continue;
            if (cx <= vw / 2) left = Math.max(left, cx + r + 14);
            else right = Math.min(right, cx - r - 14);
        }
        int width = right - left;
        List<String> lines = new ArrayList<>();
        for (String one : block) lines.addAll(wrap(one, width, 15));
        while (lines.size() > 3) lines.remove(0);
        // a band 54 high near the bottom of the view; fewer lines sit in its middle
        int top = H - 80 + (54 - 18 * lines.size()) / 2;
        for (int i = 0; i < lines.size(); i++) ink(lines.get(i), left, top + 18 * i + 14, 15, INK);
    }

    /**
     * Where a control is on the screen just now, for the tests and for nothing else: its middle.
     * Names: map, slot0..slot6, status, option, leave, squire, item, help, movestick, padsearch; squire-, squire+, eaten;
     * yes, no, mid (the question's buttons, by what they answer); row0..row23, sort, page, cmd0.. (the item
     * window); list0.. (a drop-down's rows).
     */
    public int[] spot(String name) {
        if (name.startsWith("cheat:") && Character.isDigit(name.charAt(6))) return middle(cheatEntry(Integer.parseInt(name.substring(6))));
        if (name.length() == 4 && name.startsWith("pad")) {
            // the ring at one of the stick's ways
            double a = (name.charAt(3) - '0') * Math.PI / 4;
            return new int[]{stickCX() + (int) Math.round(stickR() * 0.85 * Math.sin(a)), stickCY() - (int) Math.round(stickR() * 0.85 * Math.cos(a))};
        }
        if (name.startsWith("slot")) return new int[]{slotX(name.charAt(4) - '0') + 16, SLOT_Y + 16};
        if (name.startsWith("row")) {
            int r = Integer.parseInt(name.substring(3));
            return new int[]{itemLeft() + 100, ITEM_TOP + (r % ITEM_ROWS) * 28 + 14};
        }
        if (name.startsWith("cmd")) {
            int[] m = menuBox();
            return new int[]{m[0] + 60, m[1] + 4 + 40 * Integer.parseInt(name.substring(3)) + 20};
        }
        if (name.startsWith("stick")) return middle(stickButton(Integer.parseInt(name.substring(5))));
        if (name.startsWith("list")) {
            int[] m = listBox();
            return new int[]{m[0] + 100, m[1] + 4 + 28 * Integer.parseInt(name.substring(4)) + 14};
        }
        int qx = (vw - 320) / 2, ax = (vw - W) / 2;
        if (state == ASK_STAIRS && askKind == ASK_CLASS && (name.equals("yes") || name.equals("no"))) {
            return new int[]{(vw - 440) / 2 + (name.equals("yes") ? 174 : 274), 114 + 184};
        }
        if (name.startsWith("prep:")) {
            String what = name.substring(5);
            if (what.equals("novice")) return new int[]{ax + 40 + NOVICE_X + 32, 28 + NOVICE_Y + 10};
            if (what.equals("move")) return new int[]{ax + prepMove()[0] + 52, prepMove()[1] + 20};
            if (what.equals("ok")) return new int[]{ax + prepBox()[0] + 184, prepBox()[1] + 22};
            if (what.startsWith("class")) return new int[]{ax + 146, 28 + 284 + 20 * (what.charAt(5) - '1') + 10};
            if (what.startsWith("plus")) return new int[]{ax + 530, 28 + 164 + 20 * (what.charAt(4) - '0') + 10};
            if (what.startsWith("minus")) return new int[]{ax + 566, 28 + 164 + 20 * (what.charAt(5) - '0') + 10};
            if (what.startsWith("left")) return new int[]{ax + 140, 60 + 14 * Integer.parseInt(what.substring(4)) + 7};
            if (what.startsWith("right")) return new int[]{ax + 500, 60 + 14 * Integer.parseInt(what.substring(5)) + 7};
            switch (what) {
                case "dungeon": return new int[]{ax + 324, 376};
                case "title": return new int[]{ax + 324, 316};
                case "mode": return new int[]{ax + 324, prepItems ? 184 : 244};
                case "reset": return new int[]{ax + 548, 28 + 238};
                default: throw new IllegalArgumentException(name);
            }
        }
        if (name.startsWith("lang")) return middle(langButton(name.charAt(4) - '0'));
        if (name.startsWith("title")) return new int[]{ax + 324, 232 + 32 * (name.charAt(5) - '0') + 16};
        if (name.equals("ok")) return new int[]{optLeft() + 150, optTop() + 293};
        if (name.equals("cancel")) return new int[]{optLeft() + 250, optTop() + 293};
        switch (name) {
            case "map": return new int[]{26, BAR_Y + 20};
            case "status": return new int[]{vw - 72, BAR_Y + 26};
            case "menu": return middle(topButton());
            case "cheats": return middle(cheatButton());
            case "cheat:type": return middle(cheatEnd(0));
            case "cheat:close": return middle(cheatEnd(1));
            case "help:0": case "help:1": case "help:2": return middle(helpButton(name.charAt(5) - '0'));
            case "squire:help": return middle(mateHelpButton());
            case "leave": return middle(menuButton(MENU_TITLE));
            case "option": return middle(menuButton(MENU_OPTION));
            case "code": return middle(menuButton(MENU_CODE));
            case "squire": return new int[]{vw - 72, MATE_Y + 26};
            case "item": return new int[]{slotX(BAG) + 16, SLOT_Y + 16};
            case "help": return middle(menuButton(MENU_HELP));
            case "movestick": return middle(menuButton(MENU_STICK));
            case "attack": return new int[]{pieceCX(HIT), pieceCY(HIT)};
            case "move": return new int[]{pieceCX(MOVE), pieceCY(MOVE)};
            case "padsearch": return new int[]{stickCX(), stickCY()};
            case "squire-": return new int[]{squireLeft() + 124, squireTop() + 64};
            case "squire+": return new int[]{squireLeft() + 236, squireTop() + 64};
            case "eaten": return new int[]{squireLeft() + 152, squireTop() + 94};
            case "sort": return new int[]{itemLeft() + 60, ITEM_TOP - 22};
            case "page": return new int[]{itemLeft() + 340, ITEM_TOP - 22};
            case "yes": return new int[]{qx + questionX(0) + 28, questionY() + 12};
            case "no": return new int[]{qx + questionX(questionButtons().length < 4 ? 0 : questionButtons()[3] == 1 ? 1 : 2) + 28, questionY() + 12};
            case "mid": return new int[]{qx + questionX(questionButtons()[3] == 2 ? 1 : 2) + 28, questionY() + 12};
            default: throw new IllegalArgumentException(name);
        }
    }

    private static int[] middle(int[] b) { return new int[]{b[0] + b[2] / 2, b[1] + b[3] / 2}; }

    private void openBag() {
        if (busy() || walking) return;
        sound("menu");
        menuRow = -1;
        state = INVENTORY;
    }

    /** A tap on the bar or the touch controls; false if it fell on none of them. */
    private boolean tapControls(int x, int y) {
        if (listSlot >= 0) {
            tapList(x, y);
            return true;
        }
        if (onMenuButton(x, y)) {
            sound("menu");
            stopWalking();
            state = MENU_WND;
            return true;
        }
        if (onCheatButton(x, y)) {
            stopWalking();
            openCheats();
            return true;
        }
        if (onMatePanel(x, y)) {
            // a fallen companion has nothing to show
            if (!squireAlive()) return true;
            sound("menu");
            eatenShown = true;
            state = SQUIRE_WND;
            return true;
        }
        if (y >= BAR_Y && y < BAR_Y + 40) {
            if (x < 80) {
                // the map button and the floor box open the whole floor (0x415a45: game state 0xd)
                sound("menu_move");
                stopWalking();
                letGo();
                state = MAPVIEW;
                return true;
            }
            if (x >= vw - 136) {
                sound("menu");
                state = STATUS_WND;
                return true;
            }
            for (int i = 0; i <= BAG; i++) {
                if (x < slotX(i) - 2 || x >= slotX(i) + 34) continue;
                if (i == BAG) {
                    openBag();
                } else if (i == 6) {
                    if (aiming == null) command();
                } else if (!busy() && !walking) {
                    openList(i);
                }
                return true;
            }
            return x >= BAR_X && x < BAR_X + BAR_W;
        }
        return false;
    }

    /** The class command from its slot: the archer picks an order and the wizard a spell from a list; the others act. */
    private void command() {
        if (heroClass == ARCHER) {
            if (!busy() && !walking) openList(6);
        } else {
            special();
        }
    }

    // ----- the drop-down under a slot (0x416b00): rows of WND_ITEM frames 0-3 and 13, drawn twice the size for fingers -----

    private int listSlot = -1;
    private boolean listHeader;
    private final List<Item.Thing> listItems = new ArrayList<>();

    private Item.Thing inSlot(int i) { return i == 0 ? ring1 : i == 1 ? weapon : i == 2 ? armour : i == 3 ? shield : i == 4 ? ring2 : hand; }

    private void openList(int slot) {
        sound("menu");
        listSlot = slot;
        listMarked = -1;
        listItems.clear();
        listHeader = false;
        if (slot == 6) return;
        boolean barred = (heroClass == ARCHER && slot == 3) || (heroClass == WIZARD && (slot == 1 || slot == 3));
        int category = slot == 1 ? Item.WEAPON : slot == 2 ? Item.ARMOUR : slot == 3 ? Item.SHIELD : Item.RING;
        for (Item.Thing t : pack) {
            if (barred || worn(t) || t == hand) continue;
            // the hand takes throwing knives and anything of categories 5-9: potions, staffs, scrolls, food
            // (0x417a80, filter 10); knives are no weapon for the weapon slot
            if (slot == 5 ? holdable(t) : t.kind.category == category && t.kind.id != 6) listItems.add(t);
        }
        listHeader = listItems.isEmpty() || inSlot(slot) != null;
    }

    private int listRows() { return listSlot == 6 ? 6 : listItems.size() + (listHeader ? 1 : 0); }

    private boolean onList(int x, int y) {
        if (listSlot < 0) return false;
        int[] b = listBox();
        return x >= b[0] && x < b[0] + b[2] && y >= b[1] && y < b[1] + b[3];
    }

    /** Left, top, width and height of the open list on the screen. */
    private int[] listBox() {
        int w = 320, h = 4 + 28 * listRows() + 4;
        int x = Math.max(8, Math.min(vw - w - 8, slotX(Math.max(0, listSlot)) + 16 - w / 2));
        return new int[]{x, BAR_Y + 38, w, h};
    }

    private void renderList() {
        if (listSlot < 0) return;
        int[] b = listBox();
        double2("WND_ITEM", 0, b[0], b[1]);
        for (int r = 0; r < listRows(); r++) {
            int y = b[1] + 4 + 28 * r;
            String text;
            int colour = INK;
            boolean current = false;
            if (listSlot == 6) {
                text = Lang.ORDERS[lang][r];
                current = r == mate.order + 1;
            } else if (listHeader && r == 0) {
                boolean barred = (heroClass == ARCHER && listSlot == 3) || (heroClass == WIZARD && (listSlot == 1 || listSlot == 3));
                text = Lang.get(lang, barred ? Lang.CANNOT_EQUIP : inSlot(listSlot) != null ? Lang.TAKE_OFF : Lang.NOTHING_TO_EQUIP);
            } else {
                Item.Thing t = listItems.get(r - (listHeader ? 1 : 0));
                text = describe(t);
                colour = nameColour(t);
            }
            double2("WND_ITEM", current ? 13 : r == listMarked ? 2 : 1, b[0], y);
            ink(text, b[0] + 14, y + 20, 15, colour);
        }
        double2("WND_ITEM", 3, b[0], b[1] + 4 + 28 * listRows());
    }

    /** A frame drawn at twice its size. */
    private void double2(String file, int frame, int x, int y) {
        int w = art.w(file, frame), h = art.h(file, frame);
        p.drawImage("ui/" + Art.name(file, frame), 0, 0, w, h, x, y, 2 * w, 2 * h);
    }

    private void tapList(int x, int y) {
        int[] b = listBox();
        int slot = listSlot, row = y < b[1] + 4 ? -1 : (y - b[1] - 4) / 28;
        listSlot = -1;
        if (x < b[0] || x >= b[0] + b[2] || row < 0 || row >= (slot == 6 ? 6 : listItems.size() + (listHeader ? 1 : 0))) {
            sound("menu_back");
            return;
        }
        sound("menu");
        if (slot == 6) {
            // the archer's order to the companion (0x417814): no turn is spent
            mate.order = row - 1;
            say(squireAlive() ? String.format(Lang.get(lang, Lang.MATE_ORDER), mateName(), Lang.ORDERS[lang][row])
                    : String.format(Lang.get(lang, Lang.MATE_GONE), mateName()));
            return;
        }
        Item.Thing t = listHeader && row == 0 ? inSlot(slot) : listItems.get(row - (listHeader ? 1 : 0));
        if (t == null) return;
        if (slot >= 1 && slot <= 3 && row != listMarked) {
            // weapon, armour, shield: the first touch marks the row and the status sheet previews it (the
            // original previews the row under the pointer, 0x4171d0); a second touch puts it on
            listMarked = row;
            listSlot = slot;
            return;
        }
        // putting on or taking off from the bar spends no turn (0x417a09)
        if (slot == 5) {
            hand = hand == t ? null : t;
            say(String.format(Lang.get(lang, hand == null ? Lang.UNEQUIPPED : Lang.HELD), describe(t)));
        } else if (t.kind.category == Item.RING) {
            wearRing(t, slot == 0 ? 0 : 1);
        } else {
            equip(t);
        }
    }

    // ----- the status sheet (0x4162b0): WND_ETC frame 3, dropped under the panel -----

    private static final int SQUIRE_TOP = 150;

    private void renderStatusWindow() {
        int x = Math.min(vw - 136 - 22, vw - 172 - 4), y = BAR_Y + 52;
        art.draw("WND_ETC", 3, x, y);
        p.drawText(heroName.isEmpty() ? Lang.CLASSES[lang][heroClass] : heroName, x + 13, y + 36, 11, INK);
        condition(18 + heroClass, x + 120, y + 26);
        condition(8 + badge(), x + 24, y + 50);
        smallDigits(Math.min(9999999, exp), x + 160, y + 50, 1);
        smallDigits(level >= MAX_LEVEL ? 0 : EXP_FOR[level] - exp, x + 160, y + 74, 1);
        smallDigits(Math.min(9999999, gold), x + 80, y + 74, 1);
        smallDigits(heroHp, x + 52, y + 98, 1);
        smallDigits(heroMaxHp, x + 80, y + 98, 1);
        smallDigits(ch, x + 128, y + 98, 1);
        // Base is what class, level and potions give; Plus is the total the fighting uses, gear included
        int[] base = {START_ATK[heroClass] + bonus(1) + atkMod, START_DEF[heroClass] + bonus(2) + defMod, START_DEX[heroClass] + bonus(3) + dexMod,
                START_AGL[heroClass] + bonus(4) + aglMod, START_INT[heroClass] + bonus(5) + intMod, 16 + level};
        int[] total = {heroAtk(), heroDef(), heroDex(), heroAgl(), heroInt(), charm()};
        int[] would = previewTotals();
        for (int r = 0; r < 6; r++) {
            smallDigits(base[r], x + 72, y + 134 + 20 * r, 1);
            // the preview: a total that would fall in red with a down arrow, one that would rise in blue with an up arrow (0x416840)
            int set = would == null || would[r] == total[r] ? 1 : would[r] < total[r] ? 2 : 3;
            smallDigits(set == 1 ? total[r] : would[r], x + 116, y + 134 + 20 * r, set);
            if (set != 1) statusLabels.draw(p, set == 2 ? 16 : 17, x + 132, y + 134 + 20 * r);
        }
    }

    /** The row marked in a weapon, armour or shield list, as it would leave the totals; null when there is nothing to show. */
    private int listMarked = -1;

    private int[] previewTotals() {
        if (listSlot < 1 || listSlot > 3 || listMarked < 0) return null;
        boolean off = listHeader && listMarked == 0;
        Item.Thing t = off ? inSlot(listSlot) : listMarked - (listHeader ? 1 : 0) < listItems.size() ? listItems.get(listMarked - (listHeader ? 1 : 0)) : null;
        // only an identified or worn piece is previewed (0x4162b0: inst.flags & 6)
        if (t == null || !(t.known || worn(t))) return null;
        Item.Thing w = weapon, a = armour, sh = shield;
        if (listSlot == 1) weapon = off ? null : t;
        else if (listSlot == 2) armour = off ? null : t;
        else shield = off ? null : t;
        int[] would = {heroAtk(), heroDef(), heroDex(), heroAgl(), heroInt(), charm()};
        weapon = w;
        armour = a;
        shield = sh;
        return would;
    }

    // ----- the squire window (WND_SQU frame 0, 240x108; 0x41bba0, 0x44b800): portrait, name, stance, EatenList -----

    private boolean eatenShown;

    /** Higher when the companion holds so much that the list would leave the screen. */
    private int squireTop() { return Math.min(SQUIRE_TOP, H - 8 - 108 - (8 + 28 * eatenRows())); }

    private int squireLeft() { return (vw - 240) / 2; }

    private void renderSquireWindow() {
        int x = squireLeft(), y = squireTop();
        chrome(1, x, y, 240, 108);
        art.draw("WND_SQU", 0, x, y);
        p.fillRect(x + 132, y + 18, 96, 12, 0xFF000000);
        p.drawText(squireName.isEmpty() ? mateName() : squireName, x + 133, y + 28, 11, INK);
        p.fillRect(x + 20, y + 12, 80, 80, 0xFF000000);
        if (squireAlive()) {
            matePortrait(x, y);
            int cond = mateCondition();
            if (cond != 0) condition(8 + cond, x + 20, y + 12);
            // the port's own small mark, as on the hero's panel, for a state with no label
            String mark = mateMark();
            if (!mark.isEmpty()) p.drawText(mark, x + 22, y + 82, 10, 0xFFFFE080);
            bars.drawPart(p, 5, x + 20, y + 85, 80 * Math.max(0, squire.hp) / Math.max(1, squire.maxHp));
            bars.draw(p, 6, x + 20, y + 84);
        } else {
            ink(Lang.MARKS[lang][6], x + 24, y + 23, 11, INK_RED);
        }
        // the stance (0x41bba0): the colour ramp slides behind the knob; left is bold, right careful
        p.drawImage("WND_SQU", 92 - mate.slider, 0, 104, 16, x + 128, y + 56, 104, 16);
        squireBar.draw(p, 1, x + 126, y + 56);
        squireBar.draw(p, 2, x + 128 + mate.slider, y + 56);
        art.drawState("BOTTUN", 4, eatenShown ? 2 : 0, 3, x + 124, y + 84);
        int[] hb = mateHelpButton();
        button(hb[0], hb[1], hb[2], hb[3], Lang.HELP_WORD[lang]);
        if (eatenShown) {
            // EatenList (0x41bf70): the companion's bag, under the button. The original leaves a blank row for every
            // free place; here only what is there has a row, with how many of its places are taken, or a line saying why it is empty
            int[] at = eatenBox();
            int n = eatenRows(), lx = at[0], ly = at[1];
            String places = mate.bag.size() + "/" + Math.max(1, mate.bagSize);
            int room = EATEN_W - 26 - p.textWidth(places, 13);
            eatenPiece(0, lx, ly);
            for (int i = 0; i < n; i++) {
                eatenPiece(1, lx, ly + 4 + 28 * i);
                if (i < mate.bag.size()) fitted(describe(mate.bag.get(i)), lx + 12, ly + 24 + 28 * i, 15, i == 0 ? room - 8 : EATEN_W - 26, nameColour(mate.bag.get(i)));
            }
            eatenPiece(3, lx, ly + 4 + 28 * n);
            if (mate.bag.isEmpty()) fitted(Lang.EATEN_NONE[lang], lx + 12, ly + 23, 13, room - 8, INK);
            ink(places, lx + EATEN_W - 14 - p.textWidth(places, 13), ly + 23, 13, INK_GOLD);
        }
    }

    /** The list is as wide as the window with its edges: the item window's row, its two ends moved together. */
    private static final int EATEN_W = 248;

    private void eatenPiece(int frame, int x, int y) {
        int w = art.w("WND_ITEM", frame), h = art.h("WND_ITEM", frame), half = EATEN_W / 4;
        String name = "ui/" + Art.name("WND_ITEM", frame);
        p.drawImage(name, 0, 0, half, h, x, y, 2 * half, 2 * h);
        p.drawImage(name, w - half, 0, half, h, x + 2 * half, y, 2 * half, 2 * h);
    }

    /** A line written smaller when it is too wide for its place. */
    private void fitted(String text, int x, int y, int size, int room, int colour) {
        while (size > 8 && p.textWidth(text, size) > room) size--;
        ink(text, x, y, size, colour);
    }

    private int eatenRows() { return Math.max(1, mate.bag.size()); }

    private boolean sliderHeld;

    /** The stance track as the original tests it (0x41bba0): its 108 x 16 frame at (128, 56) and 8 pixels round. */
    private boolean onSlider(int tx, int ty) {
        int x = squireLeft() + 128, y = squireTop() + 56;
        return tx >= x - 8 && tx <= x + 116 && ty >= y - 8 && ty <= y + 24;
    }

    /** The knob's left edge under the finger less 8, kept between 0 (bold) and 88 (careful); no sound, as in the original. */
    private void slideTo(int tx) {
        mate.slider = Math.max(0, Math.min(88, tx - (squireLeft() + 128) - 8));
    }

    /** dx, dy of the original's direction table 0x468390 (8 is the cell itself), and the order the portrait draws them (0x480640). */
    private static final int[] PORTRAIT_DX = {-1, 0, 1, 1, 1, 0, -1, -1, 0}, PORTRAIT_DY = {-1, -1, -1, 0, 1, 1, 1, 0, 0};
    private static final int[] PORTRAIT_ORDER = {0, 7, 1, 6, 8, 2, 5, 4, 3};

    /**
     * The companion's portrait (0x44b800): the play scene in small round the companion, clipped to the 80 x 80
     * box at (20, 12): two cells behind first, then the nine about it back to front, each with its floor, its
     * furniture, a thing lying there, a monster and a person, all in the cell's light; dark cells are left out.
     */
    private void matePortrait(int wx, int wy) {
        p.clip(wx + 20, wy + 12, 80, 80);
        int cx = squire.x, cy = squire.y;
        portraitCell(wx, wy, cx - 2, cy - 1, -2, -1);
        portraitCell(wx, wy, cx - 1, cy - 2, -1, -2);
        for (int d : PORTRAIT_ORDER) portraitCell(wx, wy, cx + PORTRAIT_DX[d], cy + PORTRAIT_DY[d], PORTRAIT_DX[d], PORTRAIT_DY[d]);
        p.setShade(1);
        p.unclip();
    }

    private void portraitCell(int wx, int wy, int x, int y, int dx, int dy) {
        if (x < 0 || y < 0 || x >= Dungeon.SIZE || y >= Dungeon.SIZE || !map.hasTile(x, y) || shade[x][y] >= 15) return;
        // the floor tile's corner at (28 + (dx - dy) * 32, 44 + (dx + dy) * 16), so the cell's middle is 32, 16 on
        int sx = wx + 60 + (dx - dy) * (TILE_W / 2), sy = wy + 60 + (dx + dy) * (TILE_H / 2);
        p.setShade(shade[x][y]);
        tiles.draw(p, map.tile[x][y], sx - TILE_W / 2, sy - TILE_H / 2);
        if (map.decor[x][y] != 0) {
            int frame = map.decor[x][y];
            tiles.draw(p, frame, sx - tiles.width(frame) / 2, sy + decorTop(frame));
        }
        for (int i = 0; i < lying.size(); i++) {
            int[] at = lyingAt.get(i);
            if (at[0] != x || at[1] != y) continue;
            if ((lying.get(i) == flying && clock < flyUntil) || veiled(lying.get(i))) continue;
            int frame = lying.get(i).kind.floorFrame;
            floorItems.draw(p, frame, sx - TILE_W / 2, sy + 8 - floorItems.height(frame));
        }
        Monster m = monsterAt(x, y);
        if (m != null && !(m.invisible && !canSeeInvisible())) {
            if (m.disguised && !canSeeInvisible()) {
                if (m.kind.number == 31) floorItems.draw(p, 0x0d, sx - TILE_W / 2, sy + 8 - floorItems.height(0x0d));
                else tiles.draw(p, 0x47, sx - TILE_W / 2, sy + TILE_H / 2 - tiles.height(0x47));
            } else {
                m.kind.sheet.drawCentred(p, monsterFrame(m), sx + CENTRE_X, sy + CENTRE_Y);
            }
        }
        if (x == px && y == py) {
            p.setShade(1);
            // here one who cannot act stands in its own colours, on the first frame of its walk (0x44bb3d)
            heroSheet().drawCentred(p, (heroLooksNow() & LOOKS_STILL) != 0 ? facing * FRAMES_PER_DIR : heroFrame(), sx + CENTRE_X, sy + CENTRE_Y);
            p.setShade(shade[x][y]);
        }
        if (npc != null && npc.dyingAt < 0 && npc.x == x && npc.y == y)
            npcSheet.drawCentred(p, (looksOf(npc) & LOOKS_STILL) != 0 ? npc.facing * FRAMES_PER_DIR : monsterFrame(npc), sx + CENTRE_X, sy + CENTRE_Y);
        // the companion itself is blue here too, but no other state shows (0x44bbd9)
        if (dx == 0 && dy == 0) drawPerson(mateSheet(), monsterFrame(squire), squire.facing, looksOf(squire) & (LOOKS_STILL | LOOKS_FROZEN), false, sx, sy, shade[x][y]);
    }

    /** Left, top, width and height of the list of what the companion has eaten. */
    private int[] eatenBox() {
        return new int[]{squireLeft() - 4, squireTop() + 108, EATEN_W, 8 + 28 * eatenRows()};
    }

    private boolean onEaten(int x, int y) {
        int[] b = eatenBox();
        return x >= b[0] && x < b[0] + b[2] && y >= b[1] && y < b[1] + b[3];
    }

    private int[] mateHelpButton() { return new int[]{squireLeft() + 188, squireTop() + 84, 44, 20}; }

    private void tapSquireWindow(int tx, int ty) {
        int x = squireLeft(), y = squireTop();
        // the list is open from the start here, so the window works with it open; a touch on the list itself does nothing
        if (eatenShown && onEaten(tx, ty)) return;
        if (onSlider(tx, ty)) {
            // the knob goes where the finger is, and follows it while it stays on the track
            sliderHeld = true;
            slideTo(tx);
        } else if (tx >= mateHelpButton()[0] && tx < x + 240 && ty >= y + 80 && ty < y + 108) {
            sound("menu");
            state = DUNGEON;
            openHelp(1);
        } else if (tx >= x + 120 && tx < x + 184 && ty >= y + 80 && ty < y + 108) {
            eatenShown = !eatenShown;
            sound("menu");
        } else if (tx < x || tx >= x + 240 || ty < y || ty >= y + 108) {
            sound("menu_back");
            state = DUNGEON;
        }
    }

    // ----- the question box (0x40f470): MESBOX frames 4, 5, 6 in the chrome of FRAME 3, buttons from BOTTUN -----

    /** The buttons of the question now asked: BOTTUN frames, and which answer each gives (0 yes, 1 no, 2 the third way). */
    private int[] questionButtons() {
        // buying asks YES / NO / STEAL (mode 4), selling YES / NO / CANCEL (mode 3); a price is only YES / NO,
        // and no to it is the haggle
        if (askKind == ASK_BUY && dealStage == 0) return new int[]{8, 0, 9, 1, 11, 2};
        if (askKind == ASK_SELL && dealStage == 0) return new int[]{8, 0, 9, 1, 7, 1};
        if (threeWay()) return new int[]{8, 0, 9, 2, 7, 1};
        if (askKind == ASK_TOLD) return toldTwo ? new int[]{8, 0, 9, 1} : new int[]{6, 0};
        return new int[]{8, 0, 9, 1};
    }

    private List<String> questionLines() {
        List<String> lines = new ArrayList<>();
        for (String part : questionText().split("\n")) lines.addAll(wrap(part, 256, 13));
        return lines;
    }

    private int questionTop() { return Math.max(BAND + 24, (H - (36 + 16 * questionLines().size() + 112) - 28) / 2 + 24); }

    private int questionY() { return questionTop() + 36 + 16 * questionLines().size() + 64; }

    private int questionX(int i) {
        int n = questionButtons().length / 2;
        return n == 1 ? 132 : n == 2 ? (i == 0 ? 78 : 186) : 64 + 68 * i;
    }

    private void renderQuestion() {
        int x = (vw - 320) / 2, y = questionTop();
        List<String> lines = questionLines();
        chrome(3, x, y, 320, 36 + 16 * lines.size() + 112);
        art.draw("MESBOX", 4, x, y);
        for (int k = 0; k < lines.size(); k++) {
            art.draw("MESBOX", 5, x, y + 36 + 16 * k);
            ink(lines.get(k), x + 32, y + 36 + 16 * k + 13, 13, INK);
        }
        art.draw("MESBOX", 6, x, y + 36 + 16 * lines.size());
        int[] b = questionButtons();
        for (int i = 0; i < b.length / 2; i++) art.drawState("BOTTUN", b[2 * i], 0, 3, x + questionX(i), questionY());
    }

    private void tapQuestion(int tx, int ty) {
        if (askKind == ASK_CLASS) {
            int cx = (vw - 440) / 2, cy = 114 + 172;
            if (ty < cy - 10 || ty >= cy + 34) return;
            if (tx >= cx + 140 && tx < cx + 208) answer(0);
            else if (tx >= cx + 240 && tx < cx + 308) answer(1);
            return;
        }
        int x = (vw - 320) / 2, y = questionY();
        if (ty < y - 12 || ty >= y + 36) return;
        int[] b = questionButtons();
        for (int i = 0; i < b.length / 2; i++) {
            if (tx >= x + questionX(i) - 5 && tx < x + questionX(i) + 61) {
                sound(b[2 * i] == 7 ? "menu_back" : "menu");
                answer(b[2 * i + 1]);
                return;
            }
        }
    }

    // Inventory: a panel over the dungeon, a page of rows, one row per item.
    private static final int INV_W = 320, INV_ROW = 36, INV_TOP = 58, INV_ROWS = 6, INV_DETAIL = 70;

    private static final int MAP_TOP = 60;

    /**
     * The mini-map, drawn as a diamond so it lines up with the view. NOT the
     * original's art: its mini-map is drawn by code that has not been decoded.
     */
    private void renderMiniMap() {
        if (status == ST_BLIND) return;
        // 0x44fd80: a cell the light has reached is a light green dot; the hero is white; things and monsters
        // show, blinking in turn, only to one who can sense them. Twice the original's size: it draws one pixel a cell.
        int cx = 128, top = BAR_Y + 44;
        boolean phase = (clock / 250) % 2 == 0;
        for (int x = 0; x < Dungeon.SIZE; x++) {
            for (int y = 0; y < Dungeon.SIZE; y++) {
                if (seen[x][y] && map.walkable(x, y)) p.fillRect(cx + (x - y) * 2, top + x + y, 2, 2, 0xFFA2D152);
            }
        }
        for (int i = 0; i < lying.size() && phase; i++) {
            int[] at = lyingAt.get(i);
            if (detectItems || (detectFood && lying.get(i).kind.category == Item.FOOD)) mapDot(cx, top, at[0], at[1], 0xFFFFEF63);
        }
        for (Monster m : monsters) {
            if (phase || !detectMonsters || m.dyingAt >= 0 || ((m.invisible || m.disguised) && !canSeeInvisible())) continue;
            int[] at = shownAt(m);
            if (clock >= m.appearAt) mapDot(cx, top, at[0], at[1], 0xFFDA1414);
        }
        mapDot(cx, top, px, py, 0xFFFFFFFF);
    }

    private void mapDot(int cx, int top, int x, int y, int argb) {
        p.fillRect(cx + (x - y) * 2 - 2, top + x + y - 2, 6, 6, argb);
    }

    /** Test hook: how many lines a text takes in a box this wide. */
    public int linesIn(String text, int width, int size) {
        int n = 0;
        for (String part : text.split("\n")) n += wrap(part, width, size).size();
        return n;
    }

    /** Break a line of text to a width; Japanese and Chinese break anywhere, English at spaces. */
    public List<String> wrap(String text, int width, int size) {
        List<String> lines = new ArrayList<>();
        String rest = text;
        while (p.textWidth(rest, size) > width) {
            int n = rest.length() - 1;
            while (n > 1 && p.textWidth(rest.substring(0, n), size) > width) n--;
            int space = rest.lastIndexOf(' ', n);
            if (space > n / 2) n = space;
            lines.add(rest.substring(0, n).trim());
            rest = rest.substring(n).trim();
        }
        lines.add(rest);
        return lines;
    }

    // ----- the item window (docs/screen_play.md 2): the original's 24 rows of 192x14, drawn twice the size for
    // fingers and so twelve to a page; a touch on a row opens its command menu and its information box -----

    private static final int ITEM_TOP = 62, ITEM_ROWS = 12;
    /** The row whose menu is open, or -1. */
    private int menuRow = -1;
    private final List<int[]> menu = new ArrayList<>();

    private int itemLeft() { return Math.max(8, (vw - 624) / 2); }

    /** The name as a row shows it: the bare kind, no count and no bonus (0x417d50). */
    private String bareName(Item.Thing t) {
        int count = t.count, plus = t.plus;
        t.count = 1;
        t.plus = 0;
        String name = describe(t);
        t.count = count;
        t.plus = plus;
        return name;
    }

    /** Row colours (0x417d50): unidentified blue-grey, a piece with a magic name gold (cursed or not), a known cursed one red. */
    private int nameColour(Item.Thing t) {
        if (unidentified(t)) return INK_DIM;
        if (t.prefix >= 0) return INK_GOLD;
        return t.cursed ? INK_RED : INK;
    }

    /** SORT (0x421120): worn things first, then known ones by category and kind, then the unidentified, each the same way. */
    private void sortPack() {
        // a stable insertion sort: equal keys keep their order, as the lowest slot wins a tie in the original
        for (int i = 1; i < pack.size(); i++) {
            Item.Thing t = pack.get(i);
            int j = i;
            while (j > 0 && sortKey(pack.get(j - 1)) > sortKey(t)) j--;
            if (j != i) {
                pack.remove(i);
                pack.add(j, t);
            }
        }
    }

    private long sortKey(Item.Thing t) {
        Item.Thing[] wornOrder = {weapon, armour, shield, ring1, ring2, hand};
        for (int i = 0; i < wornOrder.length; i++) if (wornOrder[i] == t) return i - 10;
        long k = (t.kind.category * 100L + t.kind.id) * 10000;
        if (unidentified(t)) return k * 100;
        int atk = plusByte(t, 0), def = plusByte(t, 1);
        return k + 1000 - (t.prefix >= 0 ? 100 * t.prefix : 0) + (t.cursed ? 50 : 0) + (atk > 0 ? 100 + atk : 0) + (def > 0 ? 100 + def : 0);
    }

    /** The commands a row offers (0x412790): label and what it does (0 use or wear, 1 right hand, 2 left hand, 3 throw, 4 put down or sell, 5 feed). */
    private void buildMenu(Item.Thing t) {
        menu.clear();
        int cat = t.kind.category;
        if (cat == Item.ELDER_BLAZE) return;
        if (worn(t)) menu.add(new int[]{Lang.TAKE_OFF, 0});
        else if (cat == Item.RING) {
            menu.add(new int[]{Lang.EQUIP_RIGHT, 1});
            menu.add(new int[]{Lang.EQUIP_LEFT, 2});
        } else if (t.kind.id == 6) menu.add(new int[]{Lang.HOLD, 0});
        else if (t.kind.equipment()) menu.add(new int[]{Lang.EQUIP, 0});
        else menu.add(new int[]{cat == Item.FOOD ? Lang.EAT : Lang.USE, 0});
        // an unidentified thing can be given a name of the player's own (the original's right click)
        if (unidentified(t)) menu.add(new int[]{Lang.RENAME, 6});
        if (floor != SHOP) {
            menu.add(new int[]{Lang.THROW, 3});
            menu.add(new int[]{Lang.DROP, 4});
            if (squireAlive()) menu.add(new int[]{Lang.GIVE, 5});
        } else {
            menu.add(new int[]{inShop() ? Lang.SELL : Lang.DROP, 4});
        }
    }

    /** Left and top of the open menu: under its row, or over it for the lower rows. */
    private int[] menuBox() {
        int r = menuRow % ITEM_ROWS, h = 8 + 40 * menu.size();
        int y = ITEM_TOP + 28 * (r + 1);
        if (y + h > H - 6) y = ITEM_TOP + 28 * r - h;
        return new int[]{itemLeft() + 32, Math.max(BAND, y)};
    }

    private void renderInventory() {
        int left = itemLeft(), pages = pack.size() > ITEM_ROWS ? 2 : 1;
        if (invPage >= pages) invPage = 0;
        if (menuRow >= pack.size()) menuRow = -1;
        chrome(2, left, ITEM_TOP, 384, 28 * ITEM_ROWS + 4);
        if (pickingIdentify || selling) ink(Lang.get(lang, selling ? Lang.SELL_WHICH : Lang.PICK_ITEM), left + 8, ITEM_TOP - 6, 13, INK);
        else art.drawState("BOTTUN", 2, 0, 3, left, ITEM_TOP - 19);
        for (int row = 0; row < ITEM_ROWS; row++) {
            int i = invPage * ITEM_ROWS + row, y = ITEM_TOP + 28 * row;
            Item.Thing it = i < pack.size() ? pack.get(i) : null;
            boolean on = it != null && worn(it);
            double2("WND_ITEM", i == menuRow ? (on ? 8 : 6) : on ? 4 : 5, left, y);
            if (it == null) continue;
            int icon = it.kind.floorFrame >= 15 ? 0 : it.kind.floorFrame + 5;
            p.drawImage("SICON", (icon % 16) * 12, (icon / 16) * 12, 12, 12, left + 4, y + 2, 24, 24);
            if (on) {
                p.fillRect(left + 4, y + 2, 24, 2, INK_RED);
                p.fillRect(left + 4, y + 24, 24, 2, INK_RED);
                p.fillRect(left + 4, y + 2, 2, 24, INK_RED);
                p.fillRect(left + 26, y + 2, 2, 24, INK_RED);
            }
            String name = bareName(it);
            ink(name, left + 40, y + 20, p.textWidth(name, 15) <= 296 ? 15 : 12, nameColour(it));
            if (!on) {
                String n = String.valueOf(it.kind.category == Item.STAFF && named(it) ? it.charges : it.count);
                p.drawText(n, left + 378 - p.textWidth(n, 14), y + 20, 14, 0xFFFFFFFF);
            }
        }
        double2("WND_ITEM", 7, left, ITEM_TOP + 28 * ITEM_ROWS);
        // the other twelve rows: the ranking screen's arrow buttons, beside the list
        if (pages > 1 || invPage > 0) {
            art.drawState("RANK", 2, invPage == 0 ? 2 : 0, 3, left + 390, ITEM_TOP);
            art.drawState("RANK", 3, invPage == 1 ? 2 : 0, 3, left + 390, ITEM_TOP + 28 * ITEM_ROWS - 52);
        }
        if (menuRow < 0 || pickingIdentify || selling) return;
        Item.Thing it = pack.get(menuRow);
        renderInfo(it, left + 420, ITEM_TOP - 22);
        if (menu.isEmpty()) return;
        int[] m = menuBox();
        double2("WND_ITEM", 9, m[0], m[1]);
        for (int i = 0; i < menu.size(); i++) {
            double2("WND_ITEM", 10, m[0], m[1] + 4 + 40 * i);
            String label = Lang.get(lang, menu.get(i)[0]);
            // light on light stone at this size: drawn twice, a pixel apart, to stand out as the original's bold does
            ink(label, m[0] + 17, m[1] + 4 + 40 * i + 27, 16, 0xFFFFFFFF);
            p.drawText(label, m[0] + 16, m[1] + 4 + 40 * i + 27, 16, 0xFFFFFFFF);
        }
        double2("WND_ITEM", 12, m[0], m[1] + 4 + 40 * menu.size());
    }

    /** The information box (0x40e800): MESBOX frame 1, six strips of frame 2 and frame 3 below. */
    private void renderInfo(Item.Thing it, int x, int y) {
        art.draw("MESBOX", 1, x, y);
        for (int k = 0; k < 6; k++) art.draw("MESBOX", 2, x, y + 88 + 16 * k);
        art.draw("MESBOX", 3, x, y + 184);
        boolean unknown = unidentified(it);
        String name = bareName(it);
        p.drawText(name, x + 12, y + 27, p.textWidth(name, 12) <= 144 ? 12 : 10, nameColour(it));
        boolean prefixed = it.prefix >= 0;
        int cat = it.kind.category;
        // UNKNOWN, NORMAL, MAGIC or CURSED, then the category
        int sort = 9 + (unknown ? 0 : it.cursed ? 3 : prefixed ? 2 : 1), what = cat >= 1 && cat <= 8 ? cat - 1 : 8;
        if (!art.word("IT_IC", sort, x + 14, y + 50, 60, 16)) p.drawImage("IT_IC", sort * 60, 0, 60, 16, x + 14, y + 50, 60, 16);
        if (!art.word("IT_IC", what, x + 74, y + 50, 56, 16)) p.drawImage("IT_IC", what * 60, 0, 56, 16, x + 74, y + 50, 56, 16);
        smallDigits(it.count, x + 176, y + 52, 1);
        List<String> lines = new ArrayList<>();
        List<Integer> colours = new ArrayList<>();
        // weapons, armour and shields (0x40ea29..0x40ed73): the ATK or DEF byte and the wear; the element, always
        // named (none is Earth); and a known magic name with its correction, the LUCK name only saying LUCK UP
        int row = 0;
        if (it.kind.equipment()) {
            int y0 = y + 88 + 12;
            int value = plusByte(it, cat == Item.WEAPON ? 0 : 1);
            // the kind's own value stands after the word in the Japanese build ("%s" at 0x4679b8); the Chinese one lost
            // the %s in translation (0x46c7d0) and never shows it, which is mended here
            String own = Lang.get(lang, cat == Item.WEAPON ? Lang.INFO_ATK : Lang.INFO_DEF) + " " + (cat == Item.WEAPON ? it.kind.atk : it.kind.def);
            ink(own, x + 13, y0, 11, INK);
            if (!unknown) ink(String.format("%+d", value), x + Math.max(60, 13 + p.textWidth(own, 11) + 5), y0, 11, INK_GOLD);
            ink(String.format(Lang.get(lang, Lang.INFO_WEAR), it.durability), x + 115, y0, 11, INK);
            String elem = String.format(Lang.get(lang, Lang.INFO_ELEMENT), Lang.ELEMENT_NAMES[lang][Math.max(0, Math.min(4, it.element))]);
            ink(elem, x + 13, y0 + 16, 11, INK);
            row = 2;
            if (prefixed && !unknown) {
                // at x 71 as in the original, or past a longer English element
                int mx = Math.max(71, 13 + p.textWidth(elem, 11) + 6);
                ink(String.format(Lang.get(lang, Lang.MAGIC_OF), Lang.MAGIC_NAMES[lang][it.prefix]), x + mx, y0 + 16, 11, INK_GOLD);
                ink(Lang.get(lang, Lang.MAGIC_CORRECTION), x + 13, y0 + 32, 11, INK);
                ink(magicCorrection(it), x + 83, y0 + 32, 11, INK_GOLD);
                row = 3;
            }
        }
        boolean kindSeen = cat == Item.POTION ? potionKnown[it.kind.id - Item.FIRST_POTION]
                : !(cat == Item.SCROLL || cat == Item.STAFF || cat == Item.RING) || named(it);
        if (unknown && !kindSeen) {
            lines.add(Lang.get(lang, Lang.UNIDENTIFIED));
            colours.add(INK_DIM);
        } else {
            if (it.kind.equipment()) {
                boolean can = (it.kind.flags & (1 << Math.max(heroClass - 1, 0))) != 0;
                // not on what is shot or thrown, which the original calls a one-handed sword (0x40ee89)
                if (cat == Item.WEAPON && (it.kind.id < 2 || it.kind.id > 4)) {
                    lines.add(String.format(Lang.HANDS[lang][it.kind.twoHanded() ? 1 : 0], Lang.WEAPON_SORTS[lang][it.kind.floorFrame == 1 ? 1 : it.kind.floorFrame == 3 ? 2 : 0]));
                    colours.add(INK);
                }
                lines.add(Lang.CLASSES[lang][heroClass] + ": " + Lang.get(lang, can ? Lang.CAN_EQUIP : Lang.CANNOT_EQUIP));
                colours.add(INK);
            }
            if (cat == Item.STAFF) {
                lines.add(String.format(Lang.get(lang, Lang.CHARGES_LEFT), it.charges));
                colours.add(INK);
            }
            if (it.kind.desc[lang] != null) {
                for (String one : wrap(it.kind.desc[lang], 180, 11)) {
                    lines.add(one);
                    colours.add(INK);
                }
            }
        }
        // a longer English description takes the place of the sort of weapon, which the pictures show too
        if (cat == Item.WEAPON && !unknown && row + lines.size() > 6) {
            lines.remove(0);
            colours.remove(0);
        }
        infoCut = Math.max(0, row + lines.size() - 6);
        for (int i = 0; i < lines.size() && row + i < 6; i++) ink(lines.get(i), x + 13, y + 88 + 16 * (row + i) + 12, 11, colours.get(i));
    }

    private int infoCut;
    /** Test hook: how many lines the last information box had no room for. */
    public int infoCut() { return infoCut; }

    /** The magic correction's text (jump table 0x40f354): the stat and its byte, CHR a flat +5, LUCK (or a byte of 0) "LUCK UP". */
    private String magicCorrection(Item.Thing it) {
        int[] byteOf = {0, 1, 3, 4, -1, 2, -2};
        int b = byteOf[it.prefix], v = b >= 0 ? plusByte(it, b) : b == -1 ? 5 : 0;
        if (it.prefix == 6 || v == 0) return "LUCK UP";
        return String.format("%s%+d", (lang == Lang.ZH ? Lang.STAT_LABELS_ZH : Lang.STAT_LABELS)[it.prefix], v);
    }

    private void tapInventory(int x, int y) {
        int left = itemLeft();
        if (menuRow >= 0 && !menu.isEmpty() && !pickingIdentify && !selling) {
            int[] m = menuBox();
            if (x >= m[0] && x < m[0] + 168 && y >= m[1] && y < m[1] + 8 + 40 * menu.size()) {
                int n = Math.max(0, Math.min(menu.size() - 1, (y - m[1] - 4) / 40)), row = menuRow, what = menu.get(n)[1];
                Item.Thing t = pack.get(row);
                menuRow = -1;
                sound("menu");
                if (what == 0) useItem(row);
                else if (what == 1 || what == 2) {
                    if (wearRing(t, what - 1)) passTurn();
                } else if (what == 3) throwItem(row);
                else if (what == 4) drop(row);
                else if (what == 6) {
                    renaming = t;
                    codeAsked = false;
                    p.askText(Lang.get(lang, Lang.RENAME_ASK), describe(t), 18);
                } else give(row);
                return;
            }
        }
        if (x >= left + 386 && x < left + 420 && y >= ITEM_TOP - 8 && y < ITEM_TOP + 28 * ITEM_ROWS + 8 && (pack.size() > ITEM_ROWS || invPage > 0)) {
            invPage = y < ITEM_TOP + 14 * ITEM_ROWS ? 0 : 1;
            menuRow = -1;
            sound("menu_move");
            return;
        }
        if (!pickingIdentify && !selling && x >= left && x < left + 120 && y >= ITEM_TOP - 30 && y < ITEM_TOP) {
            sortPack();
            menuRow = -1;
            sound("menu");
            return;
        }
        if (x < left || x >= left + 384 || y < ITEM_TOP || y >= ITEM_TOP + 28 * ITEM_ROWS) {
            if (menuRow >= 0) menuRow = -1;
            else closeInventory();
            return;
        }
        int i = invPage * ITEM_ROWS + (y - ITEM_TOP) / 28;
        if (i >= pack.size()) {
            if (menuRow >= 0) menuRow = -1;
            else closeInventory();
        } else if (selling) {
            // selling at the counter (0x434937): the keeper pays the item's worth
            Item.Thing t = pack.get(i);
            if (worn(t)) {
                say(Lang.get(lang, Lang.REMOVE_FIRST));
            } else {
                int paid = price(t, 8);
                gold += paid;
                pack.remove(t);
                say(String.format(Lang.get(lang, Lang.SOLD), describe(t), paid));
            }
        } else if (pickingIdentify) {
            Item.Thing t = pack.get(i);
            identify(t);
            pickingIdentify = false;
            say(String.format(Lang.get(lang, Lang.NOW_KNOWN), describe(t)));
            passTurn();
        } else if (i == menuRow) {
            menuRow = -1;
        } else {
            menuRow = i;
            buildMenu(pack.get(i));
            sound("menu_move");
        }
    }

    /** A ring onto the right hand (0) or the left (1); what was there comes off. False when nothing changed. */
    private boolean wearRing(Item.Thing it, int side) {
        if (it == ring1 || it == ring2) return wearRing(it);
        Item.Thing there = side == 0 ? ring1 : ring2;
        if (there != null && there.cursed) {
            sound("cursed");
            say(String.format(Lang.get(lang, Lang.CANT_REMOVE), describe(there)));
            return false;
        }
        if (side == 0) ring1 = it;
        else ring2 = it;
        if (it.cursed) {
            sound("cursed");
            say(String.format(Lang.get(lang, Lang.IS_CURSED), describe(it)));
        } else {
            say(String.format(Lang.get(lang, Lang.EQUIPPED), describe(it)));
        }
        return true;
    }

    private void closeInventory() {
        sound("menu_back");
        invSelected = -1;
        state = DUNGEON;
        selling = false;
        if (pickingIdentify) {
            // the scroll is spent even if nothing was chosen
            pickingIdentify = false;
            passTurn();
        }
    }

    /**
     * Which sheet shows the hero (0x415280): weapon x100 + armour x10 +
     * shield. 100 a one-handed sword, 200 two-handed, 300 a one-handed axe,
     * mace or spear, 400 a bow or a two-handed axe; 10 leather or cloth, 20
     * metal mail; 1 a shield.
     */
    public String heroSheetName() {
        int n = 0;
        if (weapon != null) {
            n = 100;
            if (weapon.kind.icon == 4) {
                n = 400;
            } else {
                if (weapon.kind.twoHanded()) n = 200;
                if (weapon.kind.floorFrame == 1) n += 200;
            }
        }
        if (armour != null) n += heroClass == WIZARD ? 30 : armour.kind.icon == 8 ? 20 : 10;
        if (shield != null) n += 1;
        // a class has sheets only for what it can wear; fall back to the nearest it has
        int[] have = SHEETS[heroClass];
        for (int tryN : new int[]{n, n - n % 10, n / 100 * 100, 0}) {
            for (int h : have) if (h == tryN) return String.format("%s%03d", SHEET_PREFIX[heroClass], tryN);
        }
        return SHEET_PREFIX[heroClass] + "000";
    }

    private Sheet heroSheet() {
        String name = heroSheetName();
        if (hero != null && hero.name.equals(name)) return hero;
        Sheet sheet = heroSheets.get(name);
        if (sheet == null) heroSheets.put(name, sheet = new Sheet(p, name));
        if (hero != null) p.unloadImage(hero.name);
        return hero = sheet;
    }

    private int heroFrame() {
        int anim = ANIM_STAND, step = 0;
        if (attacking() || (clock < heroHoldUntil && !walking)) {
            anim = ANIM_ATTACK;
            step = (int) Math.min(FRAMES_PER_DIR - 1, (clock - heroAttackedAt) * FRAMES_PER_DIR / ATTACK_MS);
        } else if (clock >= heroHurtAt && clock - heroHurtAt < HURT_MS && !walking) {
            anim = ANIM_HURT;
            step = (int) Math.min(FRAMES_PER_DIR - 1, (clock - heroHurtAt) * FRAMES_PER_DIR / HURT_MS);
        } else if (walking) {
            // the walk's eight frames are the tile's eight sub-steps (0x483dfc, drawn at 0x44bf00)
            anim = ANIM_WALK;
            step = (int) Math.min(FRAMES_PER_DIR - 1, stepProgress * FRAMES_PER_DIR);
        }
        return anim * FRAMES_PER_ANIM + facing * FRAMES_PER_DIR + step;
    }

    private int monsterFrame(Monster m) {
        int anim = ANIM_STAND, step = 0;
        if (m.dyingAt >= 0 && clock >= m.dyingAt) {
            // the hurt row's eight frames, as for any blow; then its first frames again, squeezed (0x40db90)
            anim = ANIM_HURT;
            long t = clock - m.dyingAt;
            step = t < REACT_MS ? (int) (t * FRAMES_PER_DIR / REACT_MS) : (int) Math.min(4, (t - REACT_MS) / FRAME_MS);
        } else if (clock >= m.hurtAt && clock - m.hurtAt < HURT_MS) {
            anim = ANIM_HURT;
            // all eight frames of the hurt row, one a frame (0x44f96b: the counter starts at 0 and runs round)
            step = (int) Math.min(FRAMES_PER_DIR - 1, (clock - m.hurtAt) * FRAMES_PER_DIR / HURT_MS);
        } else if (clock >= m.attackedAt && clock - m.attackedAt < ATTACK_MS) {
            anim = ANIM_ATTACK;
            step = (int) Math.min(FRAMES_PER_DIR - 1, (clock - m.attackedAt) * FRAMES_PER_DIR / ATTACK_MS);
        } else if (clock - m.movedAt < STEP_MS) {
            anim = ANIM_WALK;
            step = (int) Math.max(0, Math.min(FRAMES_PER_DIR - 1, (clock - m.movedAt) * FRAMES_PER_DIR / STEP_MS));
        }
        return anim * FRAMES_PER_ANIM + m.facing * FRAMES_PER_DIR + step;
    }

    /** The stick (tools/MakeStick.java): the ring, the way held lit green as on the original's pad, and the knob with SEARCH. */
    private void drawPad() {
        int r = stickR(), cx = stickCX(), cy = stickCY(), way = aim >= 0 ? aim : walkOnly ? -1 : pad;
        p.drawImage("stick_base_" + stickStyle, 0, 0, 396, 396, cx - r, cy - r, 2 * r, 2 * r);
        int kx = 0, ky = 0, k = Math.round(r * STICK_KNOB[stickStyle]);
        if (padTouch) {
            kx = knobX;
            ky = knobY;
        } else if (way >= 0) {
            kx = (int) Math.round(r * STICK_LEAN[stickStyle] * Math.sin(way * Math.PI / 4));
            ky = -(int) Math.round(r * STICK_LEAN[stickStyle] * Math.cos(way * Math.PI / 4));
        }
        p.drawImage("stick_knob_" + stickStyle, padTouch ? 192 : 0, 0, 192, 192, cx + kx - k, cy + ky - k, 2 * k, 2 * k);
        // over the knob, which would hide it when pushed
        if (way >= 0) p.drawImage("stick_lit_" + stickStyle, way % 4 * 396, way / 4 * 396, 396, 396, cx - r, cy - r, 2 * r, 2 * r);
        String word = Lang.STICK_SEARCH[lang];
        int size = Math.max(8, r / (lang == Lang.ZH ? 4 : 5));
        while (size > 7 && p.textWidth(word, size) > k * 1.2f) size--;
        ink(word, cx + kx - p.textWidth(word, size) / 2, cy + ky + size * 2 / 5, size, 0xFFFFFFFF);
        if (stickAims) {
            boolean ready = state != DUNGEON || foe(false) != null;
            drawButton(HIT, hitHeld, (heroClass == WIZARD ? 10 : canShoot() ? 9 : 8) + (ready ? 0 : 3), ready ? 0xFFFFFFFF : 0xFFA8A8A8);
            drawButton(MOVE, moveHeld, wayNow(), 0xFFFFFFFF);
        }
    }

    /** MOVE or ATTACK: the face of the stick's own knob, a picture (tools/MakeStick.java, act_icons) and its word. */
    private void drawButton(int which, boolean held, int icon, int colour) {
        int r = pieceR(which), cx = pieceCX(which), cy = pieceCY(which), k = r * 96 / 84, half = r * 58 / 100;
        p.drawImage("stick_knob_" + stickStyle, held ? 192 : 0, 0, 192, 192, cx - k, cy - k, 2 * k, 2 * k);
        p.drawImage("act_icons", icon % 7 * 96, icon / 7 * 96, 96, 96, cx - half, cy - half - r / 5, 2 * half, 2 * half);
        String word = Lang.ACTIONS[lang][which - 1];
        int size = Math.max(9, r * 3 / 10);
        while (size > 7 && p.textWidth(word, size) > r * 1.35f) size--;
        ink(word, cx - p.textWidth(word, size) / 2, cy + r * 62 / 100, size, colour);
    }

    /** On the floor, under everyone: the tile the hero faces, and the one ATTACK would strike. */
    private void drawMarks(float cx, float cy, int originX, int originY) {
        if (!stickAims || state != DUNGEON || walking || takenOver()) return;
        Monster m = foe(false);
        int x = px + Dungeon.DX[wayNow()], y = py + Dungeon.DY[wayNow()];
        p.setShade(1);
        if ((m == null || m.x != x || m.y != y) && map.walkable(x, y)) mark(0, x, y, cx, cy, originX, originY);
        if (m != null) mark(1, m.x, m.y, cx, cy, originX, originY);
    }

    private void mark(int frame, int x, int y, float cx, float cy, int originX, int originY) {
        int sx = originX + Math.round((x - cx - (y - cy)) * (TILE_W / 2f)), sy = originY + Math.round((x - cx + (y - cy)) * (TILE_H / 2f));
        p.drawImage("aim_mark", frame * 128, 0, 128, 64, sx - TILE_W / 2, sy - TILE_H / 2, TILE_W, TILE_H);
    }

    // ----- the stick's place and size, chosen from OPTION -----

    private static final int STICK_SET = 20;
    /** The finger's place on the stick while it is dragged. */
    private int gripX, gripY;
    private boolean stickHeld;

    /** Test hooks: whether the stick is being placed, the way held, and the buttons along the top. */
    public boolean stickSetting() { return state == STICK_SET; }
    public int heldWay() { return pad; }
    public int stickStyleNow() { return stickStyle; }
    public boolean stickAims() { return stickAims; }
    public void setStickAims(boolean on) { stickAims = on; }
    public Monster wouldStrike() { return foe(false); }
    public int buttonRadius(int which) { return pieceR(which); }
    public int[] eatenPlace() { return eatenBox(); }
    public int eatenHeight() { return eatenBox()[3]; }
    public boolean eatenOpen() { return state == SQUIRE_WND && eatenShown; }
    public void sayFor(String text) { say(text); }
    public int[][] topBoxes() { return new int[][]{{BAR_X, BAR_Y, BAR_W, 36}, topButton()}; }

    /** The settings' buttons: small, middle, large, back home, done; the six styles; the stick walks, the stick turns. */
    private static final int STICK_BUTTONS = 13;

    private int[] stickButton(int i) {
        if (i >= 11) return new int[]{vw / 2 - 156 + (i - 11) * 160, 246, 152, 32};
        // below them the six styles
        if (i >= 5) return new int[]{(vw - 6 * 74 + 10) / 2 + (i - 5) * 74, 152, 64, 64};
        int w = Math.min(88, (vw - 60) / 5), gap = 6, left = (vw - 5 * w - 4 * gap) / 2;
        return new int[]{left + i * (w + gap), 98, w, 36};
    }

    private void renderStickSetting() {
        p.fillRect(0, 0, vw, H, 0x90000000);
        for (int i = STICK; i <= (stickAims ? MOVE : STICK); i++) {
            int r = pieceR(i), cx = pieceCX(i), cy = pieceCY(i);
            p.fillRect(cx - r - 3, cy - r - 3, 2 * r + 6, 1, 0xFFF8DC78);
            p.fillRect(cx - r - 3, cy + r + 2, 2 * r + 6, 1, 0xFFF8DC78);
            p.fillRect(cx - r - 3, cy - r - 3, 1, 2 * r + 6, 0xFFF8DC78);
            p.fillRect(cx + r + 2, cy - r - 3, 1, 2 * r + 6, 0xFFF8DC78);
        }
        String how = Lang.STICK_SET[lang][5];
        ink(how, (vw - p.textWidth(how, 17)) / 2, 84, 17, INK_GOLD);
        for (int i = 0; i < 5; i++) {
            int[] b = stickButton(i);
            if (i == stickSize) p.fillRect(b[0] - 3, b[1] - 3, b[2] + 6, b[3] + 6, 0xFFF8DC78);
            button(b[0], b[1], b[2], b[3], Lang.STICK_SET[lang][i]);
        }
        for (int i = 0; i < STICK_KNOB.length; i++) {
            int[] b = stickButton(5 + i);
            boolean on = i == stickStyle;
            p.fillRect(b[0] - 3, b[1] - 3, 70, 84, on ? 0xFFF8DC78 : 0xFF605C50);
            p.fillRect(b[0] - 1, b[1] - 1, 66, 80, 0xFF302C28);
            int k = Math.round(30 * STICK_KNOB[i]);
            p.drawImage("stick_base_" + i, 0, 0, 396, 396, b[0] + 2, b[1] + 2, 60, 60);
            p.drawImage("stick_knob_" + i, 0, 0, 192, 192, b[0] + 32 - k, b[1] + 32 - k, 2 * k, 2 * k);
            String name = Lang.STICK_STYLES[lang][i];
            ink(name, b[0] + 32 - p.textWidth(name, 11) / 2, b[1] + 76, 11, on ? INK_GOLD : INK);
        }
        for (int i = 0; i < 2; i++) {
            int[] b = stickButton(11 + i);
            if (stickAims == (i == 1)) p.fillRect(b[0] - 3, b[1] - 3, b[2] + 6, b[3] + 6, 0xFFF8DC78);
            button(b[0], b[1], b[2], b[3], Lang.STICK_MODES[lang][i]);
        }
        drawPad();
    }

    /** The piece being dragged. */
    private int gripped;

    private void stickSettingDown(int x, int y) {
        gripped = -1;
        stickHeld = false;
        for (int i = stickAims ? MOVE : STICK; i >= STICK && gripped < 0; i--) if (far(x - pieceCX(i), y - pieceCY(i)) <= pieceR(i)) gripped = i;
        if (gripped < 0) {
            for (int i = 0; i < STICK_BUTTONS; i++) {
                int[] b = stickButton(i);
                if (x < b[0] - 3 || x >= b[0] + b[2] + 3 || y < b[1] - 3 || y >= b[1] + b[3] + (i >= 5 && i < 11 ? 17 : 3)) continue;
                sound("menu_move");
                if (i >= 11) stickAims = i == 12;
                else if (i >= 5) {
                    // the glow's sheet is the large one: only the style in use keeps it
                    if (stickStyle != i - 5) p.unloadImage("stick_lit_" + stickStyle);
                    stickStyle = i - 5;
                } else if (i < 3) stickSize = i;
                else if (i == 3) {
                    stickSize = 1;
                    sendHome();
                } else state = DUNGEON;
                saveStick();
                return;
            }
            // anywhere else: the stick comes to the finger
            gripX = gripY = 0;
            gripped = STICK;
        } else {
            gripX = pieceCX(gripped) - x;
            gripY = pieceCY(gripped) - y;
        }
        stickHeld = true;
        stickSettingMove(x, y);
    }

    private void stickSettingMove(int x, int y) {
        if (!stickHeld) return;
        placeX[gripped] = Math.max(0, Math.round((x + gripX) * 1000f / vw));
        placeY[gripped] = Math.max(0, y + gripY);
        // held inside the screen from the start, so the stick follows at once when the finger comes back
        placeX[gripped] = Math.round(pieceCX(gripped) * 1000f / vw);
        placeY[gripped] = pieceCY(gripped);
    }

    private void button(int x, int y, int w, int h, String label) {
        // a piece of the original's blank stone bar (268x36) as the face
        p.drawImage("stone", 0, 0, Math.min(w, 268), Math.min(h, 36), x, y, w, h);
        p.fillRect(x, y, w, 1, 0xFFE8E0C0);
        p.fillRect(x, y, 1, h, 0xFFE8E0C0);
        p.fillRect(x, y + h - 1, w, 1, 0xFF403828);
        p.fillRect(x + w - 1, y, 1, h, 0xFF403828);
        int tw = p.textWidth(label, 15);
        p.drawText(label, x + (w - tw) / 2, y + h / 2 + 5, 15, 0xFF181008);
    }

    // ----- save slots, name entry, prologue, options, help (docs/screen_menus.md 2.1-2.4 and 6) -----

    private static final int NAME_ENTRY = 15, PROLOGUE = 16, OPTIONS = 17, SLOTS = 18;
    private static final int ASK_OVERWRITE = 8, ASK_CD = 9;
    /** Something said in the box with the one OK button (0x40f470 mode 0). */
    private static final int ASK_TOLD = 10;
    private String toldText = "";

    /** The box has YES and NO though nothing is asked: a few lines come that way, and the answer is not looked at. */
    private boolean toldTwo;

    /** A box, or a line for the message band, waiting until the box before it is closed. */
    private static final class Waiting {
        final int kind, topic;
        final String text;
        final boolean three;

        Waiting(int kind, String text, int topic, boolean three) {
            this.kind = kind;
            this.text = text;
            this.topic = topic;
            this.three = three;
        }
    }

    private static final int BOX_OK = 0, BOX_YES_NO = 1, BOX_ASK = 2, BOX_LINE = 3;
    /** The original puts its boxes up one after another, each when the last is closed; here they wait in a line. */
    private final java.util.ArrayDeque<Waiting> waiting = new java.util.ArrayDeque<>();

    private void tell(String text) { tell(text, false); }

    private void tell(String text, boolean two) {
        if (blowSaying && landing > clock && !two) {
            // what someone has to say about a spell comes when it has struck
            sayAt(new String[]{text}, landing);
            return;
        }
        text = bare(text);
        lastTold = text;
        if (boxesCloseThemselves) {
            said.addLast(text);
            while (said.size() > 12) said.removeFirst();
            return;
        }
        if (state == ASK_STAIRS) {
            waiting.addLast(new Waiting(two ? BOX_YES_NO : BOX_OK, text, 0, false));
            return;
        }
        if (state != DUNGEON) {
            say(text);
            return;
        }
        // the box stops everything until it is closed
        stopWalking();
        toldText = text;
        toldTwo = two;
        askKind = ASK_TOLD;
        state = ASK_STAIRS;
        said.addLast(text);
        while (said.size() > 12) said.removeFirst();
    }

    /** A line for the message band that belongs after the boxes now up or waiting (0x41c580 called after 0x40f470 returns). */
    private void after(String text) {
        if (state == ASK_STAIRS || !waiting.isEmpty()) waiting.addLast(new Waiting(BOX_LINE, text, 0, false));
        else say(text);
    }

    /** The next thing waiting comes up once the box before it is closed. */
    private void nextBox() {
        while (state == DUNGEON && !waiting.isEmpty()) {
            Waiting w = waiting.removeFirst();
            if (w.kind == BOX_LINE) say(w.text);
            else if (w.kind == BOX_ASK) npcAsk(w.topic, w.text, w.three);
            else tell(w.text, w.kind == BOX_YES_NO);
        }
        if (state != DUNGEON && state != ASK_STAIRS) waiting.clear();
    }

    /** The words alone: the original's box never names who speaks (0x40f470; 0x40fa10 is never handed a name). */
    private String bare(String text) {
        if (npc == null || npcType < 0) return text;
        String name = npcName();
        if (text.startsWith(name + ": ")) return text.substring(name.length() + 2);
        if (text.startsWith(name + "\uff1a")) return text.substring(name.length() + 1);
        return text;
    }

    /** What the hero carries, added under a price (0x40fa10 with its fourth argument set). */
    private String goldLine() { return "\n[ " + Lang.get(lang, Lang.GOLD) + " " + gold + " ]"; }

    /** A space between two sentences put in one box, in English only (the original joins them with "%s%s"). */
    private String gap() { return lang == 0 ? " " : ""; }

    /**
     * Test hook: the boxes that only say something are taken as closed the moment they come up, so that checks of
     * other things are not stopped by an adventurer calling out. Questions still come up. Off in the game itself.
     */
    public static boolean boxesCloseThemselves;
    private String lastTold = "";
    /** Test hook: the last thing said in a box, whether or not it is still up. */
    public String lastTold() { return lastTold; }

    /** How many boxes and lines are waiting behind the one that is up. */
    public int boxesWaiting() { return waiting.size(); }
    /** Whether the box that is up has YES and NO. */
    public boolean toldYesNo() { return state == ASK_STAIRS && askKind == ASK_TOLD && toldTwo; }

    /** What the box with the one button says, while it is up. */
    public String told() { return state == ASK_STAIRS && askKind == ASK_TOLD ? toldText : ""; }

    /** Test hooks for small talk: the best depth before this adventure, the floor's number alone, the line that would come. */
    public void setBestDepth(int d) { bestDepth = d; }
    public void setFloorNumber(int n) { floor = n; }
    public void setTalked(boolean on) { npcTalked = on; }
    public void setWaitOver() { npcWait = 0; }
    public int smallTalkLine() { return smallTalk(); }
    /** The slot in use, 1 to 4 (byte 0x485351); which slots hold a hero (mask 0x485350); each one's class and name. */
    private int slot = 1, slotMask;
    private final int[] slotClass = new int[4];
    private final String[] slotName = {"", "", "", ""};
    /** The slot panel: 1 for NEW GAME, 2 for CONTINUE (0x40c810); the slot a used row asks to overwrite. */
    private int slotMode, slotAsked;
    /** The ranking from the shared config, parsed after a slot's own data; null before there is a config. */
    private String configRanking;
    /** Options (config eb.se): SPEED 0-9, MUSIC, SOUND 0-15, CONTRAST 0-39. The original's WALL is left out: no screen here has wallpaper. */
    private int speed = 6, soundLevel = 15, contrast;
    private boolean musicOn = true;
    private String musicNow;
    /** The options panel's own copies until OK, the screen it opened over, the hint shown, a slider being dragged. */
    private int optSpeed, optSound, optContrast, optFrom, hint, dragging = -1;
    private boolean optMusic, helpShown;
    /** Name entry: the step (0 hero, 1 squire, 2 confirm), and which name the keyboard is filling. */
    private int nameStep, nameAsked = -1;
    /** The prologue: where the text's top is, whether a finger is held, when it went down, time left over. */
    private float prologueY;
    private boolean prologueHeld;
    private long prologueDownAt, prologueCarry;
    private float speedCarry;
    /** Milliseconds a frame for each SPEED setting (0x41a6e0); the game's timings are written for 50. */
    private static final int[] SPEED_MS = {110, 100, 90, 80, 70, 60, 50, 40, 30, 1};

    private String metaKey() { return "meta" + slot; }

    private String gameKey() { return "game" + slot; }

    private static String hex(String s) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(java.nio.charset.StandardCharsets.UTF_8)) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private static String unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return new String(b, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** The shared config: slots, options and the ranking. An earlier build's single save becomes slot 1. */
    private void loadConfig() {
        String data = p.fetch("config");
        if (data == null) {
            String old = p.fetch("meta");
            if (old != null && p.fetch("meta1") == null) {
                p.store("meta1", old);
                String game = p.fetch("game");
                if (game != null) p.store("game1", game);
                p.store("meta", null);
                p.store("game", null);
            }
            if (p.fetch("meta1") != null) slotMask |= 1;
            return;
        }
        try {
            String[] f = data.split("\\|", -1);
            slotMask = Integer.parseInt(f[1]);
            slot = Math.max(1, Math.min(4, Integer.parseInt(f[2])));
            String[] c = f[3].split(","), n = f[4].split(",", -1);
            for (int i = 0; i < 4; i++) {
                slotClass[i] = Integer.parseInt(c[i]);
                slotName[i] = unhex(n[i]);
            }
            speed = Integer.parseInt(f[5]);
            musicOn = f[6].equals("1");
            soundLevel = Integer.parseInt(f[7]);
            contrast = Integer.parseInt(f[8]);
            // the original's WALL was kept here, as a number
            if (f[9].startsWith("L")) lang = langKept = Math.max(0, Math.min(2, Integer.parseInt(f[9].substring(1))));
            configRanking = f[10];
        } catch (RuntimeException e) {
            slotMask = 0;
        }
        p.setSoundVolume(soundLevel / 15f);
    }

    private void saveConfig() {
        if ((slotMask & (1 << (slot - 1))) != 0) {
            slotClass[slot - 1] = heroClass;
            slotName[slot - 1] = heroName;
        }
        StringBuilder sb = new StringBuilder("c1|").append(slotMask).append('|').append(slot).append('|');
        for (int i = 0; i < 4; i++) sb.append(i == 0 ? "" : ",").append(slotClass[i]);
        sb.append('|');
        for (int i = 0; i < 4; i++) sb.append(i == 0 ? "" : ",").append(hex(slotName[i]));
        sb.append('|').append(speed).append('|').append(musicOn ? 1 : 0).append('|').append(soundLevel).append('|')
                .append(contrast).append('|').append(langKept < 0 ? "0" : "L" + langKept).append('|');
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < ranking.size(); i++) {
            int[] r = ranking.get(i);
            rows.append(i == 0 ? "" : ";").append(r[0]).append(':').append(r[1]).append(':').append(r[2]).append(':').append(r[3])
                    .append(':').append(r[4]).append(':').append(r[5]);
        }
        configRanking = rows.toString();
        p.store("config", sb.append(configRanking).toString());
    }

    /** After a slot's own data is read, the ranking shared by all slots takes the place of the one it held. */
    private void sharedRanking() {
        if (configRanking == null) return;
        ranking.clear();
        if (configRanking.isEmpty()) return;
        try {
            for (String row : configRanking.split(";")) {
                String[] v = row.split(":");
                ranking.add(new int[]{Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2]), Integer.parseInt(v[3]),
                        Integer.parseInt(v[4]), Integer.parseInt(v[5])});
            }
        } catch (RuntimeException e) {
            ranking.clear();
        }
    }

    /** A fresh hero for a new slot (0x4331f0): everything kept between adventures starts again. */
    private void resetCharacter() {
        bestDepth = 0;
        heroClass = NOVICE;
        unlocked = 0;
        lostSpells = 0;
        matePool = 0;
        matePoolFull = 0;
        mate = new Companion();
        stock.clear();
        for (int i = 0; i < people.length; i++) people[i] = new Person();
        title = 0;
        adventures = 0;
        java.util.Arrays.fill(kills, 0);
        neverHurt = neverTired = false;
    }

    // --- the music, as the options set it ---

    /** The CD track the original plays for tune n, eb01..eb12 (0x4682d8): tunes 3 to 6 are not in disc order. */
    private static final int[] CD_TRACK = {0, 2, 3, 5, 6, 7, 4, 8, 9, 10, 11, 12, 13};
    /** Music from the CD's tracks this session (0x484a74), as answered at start-up. */
    private boolean cdMusic;

    /** Where tune n's CD track is in this build: an AAC file (what macOS can make), else an Ogg one; null when neither. */
    private String cdTrack(int tune) {
        for (String ext : new String[]{"m4a", "ogg"}) {
            String path = String.format("audio/cd/track%02d.%s", CD_TRACK[tune], ext);
            if (p.hasAsset(path)) return path;
        }
        return null;
    }

    private void music(String path) {
        // ebNN.mid becomes its CD track when that was chosen; should the track not play, the MIDI does
        if (cdMusic && path != null && path.matches("audio/eb\\d\\d\\.mid")) {
            int n = Integer.parseInt(path.substring(8, 10));
            String track = n >= 1 && n < CD_TRACK.length ? cdTrack(n) : null;
            if (track != null) {
                musicNow = track;
                if (!musicOn || p.playMusic(musicNow)) return;
            }
        }
        musicNow = path;
        if (musicOn) p.playMusic(path);
    }

    // --- the slot panel (0x40c810): EXPLORER DATA, four rows ---

    private void openSlots(int mode) {
        sound("menu");
        if (mode == 2 && slotMask == 0) {
            say(Lang.get(lang, Lang.NO_SAVE));
            return;
        }
        slotMode = mode;
        state = SLOTS;
    }

    private void renderSlots() {
        int ax = (vw - W) / 2;
        art.draw("TITLE", 6, ax + 200, 216);
        for (int i = 0; i < 4; i++) {
            int x = ax + 200, y = 216 + 30 + 32 * i;
            boolean used = (slotMask & (1 << i)) != 0;
            if (!used && slotMode == 2) continue;
            art.drawState("TITLE", 7, 0, 3, x, y);
            if (used) {
                art.draw("TITLE", 1 + Math.max(0, Math.min(4, slotClass[i])), x + 8, y + 7);
                String name = slotName[i].isEmpty() ? Lang.get(lang, Lang.HERO_NAME) : slotName[i];
                ink(name, x + 96, y + 22, 15, INK);
            } else {
                ink(Lang.get(lang, Lang.NEW_DATA), x + 52, y + 22, 15, INK);
            }
        }
    }

    private void tapSlots(int x, int y) {
        int ax = (vw - W) / 2, row = (y - 246) / 32;
        if (x < ax + 200 || x >= ax + 440 || y < 246 || row > 3) {
            // a tap off the panel closes it (0x40c512)
            sound("menu_back");
            state = TITLE;
            return;
        }
        int n = row + 1;
        boolean used = (slotMask & (1 << row)) != 0;
        if (slotMode == 2) {
            if (!used) return;
            sound("menu");
            slot = n;
            loadMeta();
            sharedRanking();
            saveConfig();
            if (load()) startPlaying();
            else {
                state = TITLE;
                openPreparation();
            }
            return;
        }
        if (used) {
            // writing over a used slot asks first (0x46c5ec)
            sound("menu_start");
            slotAsked = n;
            askKind = ASK_OVERWRITE;
            state = ASK_STAIRS;
            return;
        }
        sound("menu");
        beginNames(n);
    }

    // --- name entry (state 4, 0x408c20) ---

    private void beginNames(int n) {
        slot = n;
        resetCharacter();
        newHero();
        heroName = Lang.get(lang, Lang.HERO_NAME);
        squireName = Lang.get(lang, Lang.SQUIRE_NAME);
        nameStep = 0;
        messageUntil = 0;
        state = NAME_ENTRY;
    }

    /** What the keyboard brought back for the name being entered; leading spaces go, an empty answer keeps the name. */
    public void textEntered(String text) {
        if (codeAsked && (state == PREP || state == DUNGEON)) {
            codeAsked = false;
            // in the dungeon it waits until everything on the way has played out
            if (text != null && state == DUNGEON) codeDue = text;
            else if (text != null) enterCode(text);
            return;
        }
        if (text != null && renaming != null) {
            Item.Thing t = renaming;
            renaming = null;
            String s = text.trim();
            if (!s.isEmpty() && pack.contains(t)) {
                t.alias = s;
                writeOnBlank(t);
            }
            return;
        }
        if (text == null || state != NAME_ENTRY || nameAsked < 0) return;
        String s = text.replaceAll("^\\s+", "");
        if (s.length() > 16) s = s.substring(0, 16);
        if (!s.isEmpty()) {
            if (nameAsked == 0) heroName = s;
            else squireName = s;
        }
        nameAsked = -1;
    }

    private void renderNameEntry() {
        int ax = (vw - W) / 2;
        // the original's is black; the fire stays, dimmed, to both edges
        p.fillRect(0, 0, vw, H, 0xA0000000);
        art.draw("STARTUP", 27, ax + 220, 0);
        art.draw("STARTUP", nameStep == 0 ? 19 : 20, ax + 100, 50);
        portraitStill(heroSheet(), ax + 130, 82, nameStep == 0);
        nameBox(heroName, ax + 251, 78, nameStep == 0);
        about(Lang.CLASS_ABOUT[lang][NOVICE], ax + 256, 131);
        if (nameStep >= 1) {
            art.draw("STARTUP", nameStep == 1 ? 21 : 22, ax + 100, 188);
            portraitStill(mateSheet(), ax + 130, 220, nameStep == 1);
            nameBox(squireName, ax + 251, 216, nameStep == 1);
            about(Lang.get(lang, Lang.SQUIRE_ABOUT), ax + 256, 269);
        }
        String prompt = nameStep == 0 ? String.format(Lang.get(lang, Lang.ENTER_NAME), Lang.get(lang, Lang.PLAYER_CHARACTER))
                : nameStep == 1 ? String.format(Lang.get(lang, Lang.ENTER_NAME), Lang.get(lang, Lang.SQUIRE_NAME))
                : Lang.get(lang, Lang.NAMES_OK);
        int py0 = nameStep == 0 ? 200 : 336, by = nameStep == 0 ? 222 : 360;
        ink(prompt, ax + (W - p.textWidth(prompt, 15)) / 2, py0 + 14, 15, INK);
        art.drawState("BOTTUN", nameStep == 2 ? 8 : 6, 0, 3, ax + 242, by);
        art.drawState("BOTTUN", nameStep == 2 ? 9 : 7, 0, 3, ax + 342, by);
    }

    /** The name field: while it is the one being entered it is the white edit box (0x441420), otherwise plain text. */
    private void nameBox(String name, int x, int y, boolean editing) {
        if (editing) {
            p.fillRect(x, y, 128, 16, 0xFFFFFFFF);
            p.drawText(name, x + 2, y + 13, 14, 0xFF000000);
        } else {
            ink(name, x, y + 13, 14, INK);
        }
    }

    private void about(String text, int x, int y) {
        int line = 0;
        for (String part : text.split("\n")) {
            for (String one : wrap(part, 262, 10)) {
                // the black box below the name holds four lines (0x4091c0 writes at 16 a line, 38 bytes wide)
                if (line < 4) ink(one, x, y + 15 * line, 10, INK);
                line++;
            }
        }
    }

    /** A portrait on its floor tile; only the one being named walks (0x408c76). */
    private void portraitStill(Sheet sheet, int x, int y, boolean moving) {
        art.draw("STARTUP", 28, x, y);
        int frame = 96 + (moving ? (int) (clock / 120 % 8) : 0);
        if (frame < sheet.count()) sheet.drawCentred(p, frame, x + 40 + CENTRE_X, y + 40 + CENTRE_Y + 16);
    }

    private void tapNameEntry(int x, int y) {
        int ax = (vw - W) / 2, by = nameStep == 0 ? 222 : 360;
        x -= ax;
        if (nameStep < 2) {
            int boxY = nameStep == 0 ? 78 : 216;
            if (x >= 240 && x < 400 && y >= boxY - 10 && y < boxY + 26) {
                nameAsked = nameStep;
                String prompt = String.format(Lang.get(lang, Lang.ENTER_NAME),
                        Lang.get(lang, nameStep == 0 ? Lang.PLAYER_CHARACTER : Lang.SQUIRE_NAME));
                codeAsked = false;
                p.askText(prompt, nameStep == 0 ? heroName : squireName, 16);
                return;
            }
        }
        if (y < by - 4 || y >= by + 28) return;
        boolean first = x >= 238 && x < 302, second = x >= 338 && x < 402;
        if (first) {
            sound("menu");
            if (nameStep < 2) nameStep++;
            else confirmNames();
        } else if (second) {
            sound("menu_back");
            if (nameStep == 0) state = TITLE;
            else nameStep = 0;
        }
    }

    /** YES on the names: the slot is this hero's from now on, and the prologue plays (state 3). */
    private void confirmNames() {
        slotMask |= 1 << (slot - 1);
        p.store(gameKey(), null);
        saveMeta();
        prologueY = H;
        prologueHeld = false;
        prologueCarry = 0;
        state = PROLOGUE;
    }

    // --- the prologue (state 3, 0x44a050) ---

    private String prologueImage() { return lang == 0 ? "prologue_en" : lang == 1 ? "prologue_jp" : "prologue_zh"; }

    private int prologueHeight() { return lang == 0 ? 816 : 879; }

    private void tickPrologue(int ms) {
        prologueCarry += ms;
        while (prologueCarry >= 42) {
            // a line a tick, eight more while a finger is held (42 ms ticks)
            prologueCarry -= 42;
            prologueY -= prologueHeld ? 9 : 1;
        }
        if (prologueY <= -prologueHeight()) endPrologue();
    }

    private void endPrologue() {
        state = TITLE;
        openPreparation();
    }

    private void renderPrologue() {
        int ax = (vw - W) / 2;
        p.drawImage("ui/ST_BG_00", 0, 0, W, H, ax, 0, W, H);
        int y = Math.round(prologueY), hgt = prologueHeight();
        int top = Math.max(0, -y), bottom = Math.min(hgt, H - y);
        if (bottom > top) p.drawImage(prologueImage(), 0, top, W, bottom - top, ax, y + top, W, bottom - top);
        // the top and bottom 42 rows darken toward the edge, three rows a step (0x44a3e0)
        for (int k = 0; k < 14; k++) {
            int a = (15 - k) * 255 / 16, b = (2 + k) * 255 / 16;
            p.fillRect(ax, 3 * k, W, 3, a << 24);
            p.fillRect(ax, H - 42 + 3 * k, W, 3, b << 24);
        }
    }

    // --- options (0x4191f0) ---

    private void openOptions() {
        sound("menu_start");
        optFrom = state;
        langBefore = lang;
        optSpeed = speed;
        optMusic = musicOn;
        optSound = soundLevel;
        optContrast = contrast;
        dragging = -1;
        state = OPTIONS;
    }

    private int optLeft() { return (vw - 400) / 2; }

    private int optTop() { return (H - 320) / 2; }

    private int[] langButton(int i) { return new int[]{optLeft() + 162 + 72 * i, optTop() + 179, 66, 22}; }

    private void renderOptions() {
        int x0 = optLeft(), y0 = optTop();
        art.draw("OPTION", 0, x0, y0);
        // the panel without WALL: its name, its frame, and the two places where that frame joins the edge
        boolean zh = lang == Lang.ZH;
        p.fillRect(x0 + 12, y0 + (zh ? 203 : 176), 134, zh ? 105 : 132, 0xFF000000);
        // in WALL's row the language, not one of the original's options
        if (!zh) p.drawImage("option_lang", 0, 0, 130, 24, x0 + 12, y0 + 179, 130, 24);
        for (int i = 0; i < 3; i++) {
            int[] b = langButton(i);
            if (i == lang) p.fillRect(b[0] - 2, b[1] - 2, b[2] + 4, b[3] + 4, 0xFFF8DC78);
            button(b[0], b[1], b[2], b[3], Lang.NAMES[i]);
        }
        art.drawPart("OPTION", 0, 0, 100, 12, 20, x0, y0 + 228);
        art.drawPart("OPTION", 0, 200, 308, 20, 12, x0 + 84, y0 + 308);
        ink(Lang.get(lang, Lang.VERSION), x0 + 320, y0 + 24, 11, INK);
        slider(x0, y0 + 52, optSpeed, 9);
        art.drawState("OPTION", optMusic ? 2 : 3, 0, 3, x0 + 192, y0 + 80);
        art.drawState("OPTION", optMusic ? 5 : 4, 0, 3, x0 + 292, y0 + 80);
        slider(x0, y0 + 116, optSound, 15);
        slider(x0, y0 + 148, optContrast, 39);
        // the hint box (0x41a7c0), over the place of the original's WALL as well
        int hx = x0 + 28, hy = y0 + 207;
        String[] hints = Lang.HINTS[lang];
        int n = hint % hints.length;
        ink(String.format(Lang.get(lang, Lang.HINT_HEAD), n + 1, hints.length), hx, hy + 12, 13, INK_GOLD);
        int line = 0;
        for (String part : (n == 1 && stickAims ? Lang.HINT_AIM[lang] : hints[n]).split("\n")) {
            for (String one : wrap(part, 344, 13)) {
                if (line < 4) ink(one, hx, hy + 28 + 15 * line, 13, INK);
                line++;
            }
        }
        art.drawState("BOTTUN", 6, 0, 3, x0 + 122, y0 + 281);
        art.drawState("BOTTUN", 7, 0, 3, x0 + 222, y0 + 281);
    }

    /** A slider and its knob (OPTION 1, knob OPTION.V8 0 at value * 200 / max, 0x41a630). */
    private void slider(int x0, int y, int value, int max) {
        art.draw("OPTION", 1, x0 + 160, y);
        optionKnob().draw(p, 0, x0 + 160 + value * 200 / max, y);
    }

    private Sheet knob;

    private Sheet optionKnob() {
        if (knob == null) knob = new Sheet(p, "OPTION");
        return knob;
    }

    /** A finger on the options panel; on a slider it sets the value and keeps setting it while it moves (0x419eb8). */
    private void touchOptions(int x, int y, boolean down) {
        int x0 = optLeft(), y0 = optTop(), rx = x - x0, ry = y - y0;
        if (!down && dragging < 0) return;
        int which = dragging;
        if (down) {
            which = rx >= 150 && rx < 400 && ry >= 48 && ry < 80 ? 0 : rx >= 150 && rx < 400 && ry >= 112 && ry < 140 ? 1
                    : rx >= 150 && rx < 400 && ry >= 144 && ry < 176 ? 2 : -1;
        }
        if (which >= 0) {
            dragging = which;
            int max = which == 0 ? 9 : which == 1 ? 15 : 39;
            int v = Math.max(0, Math.min(max, (int) ((rx - 160 - 12) / (200f / max) + 0.5f)));
            if (which == 0) optSpeed = v;
            else if (which == 1) optSound = v;
            else optContrast = v;
            return;
        }
        if (!down) return;
        if (ry >= 80 && ry < 112 && rx >= 192 && rx < 248) {
            sound("menu_move");
            optMusic = true;
        } else if (ry >= 80 && ry < 112 && rx >= 292 && rx < 348) {
            sound("menu_move");
            optMusic = false;
        } else if (rx >= 158 && rx < 376 && ry >= 176 && ry < 206) {
            // shown at once, kept on OK
            sound("menu_move");
            lang = Math.min(2, (rx - 158) / 72);
        } else if (rx >= 16 && rx < 384 && ry >= 206 && ry < 276) {
            // the hint box, below: the left part goes back a hint, the rest forward (left / right button in the original)
            int count = Lang.HINTS[lang].length;
            if (rx < 130) {
                sound("menu_back");
                hint = (hint + count - 1) % count;
            } else {
                sound("menu_move");
                hint = (hint + 1) % count;
            }
        } else if (ry >= 276 && ry < 312 && rx >= 116 && rx < 184) {
            applyOptions();
        } else if (ry >= 276 && ry < 312 && rx >= 216 && rx < 284) {
            sound("menu_back");
            lang = langBefore;
            state = optFrom;
        }
    }

    /** OK (0x419f1b): the options take effect and the config is written. */
    private void applyOptions() {
        sound("menu");
        speed = optSpeed;
        contrast = optContrast;
        if (lang != langBefore) langKept = lang;
        if (optSound != soundLevel) {
            soundLevel = optSound;
            p.setSoundVolume(soundLevel / 15f);
        }
        if (optMusic != musicOn) {
            musicOn = optMusic;
            p.playMusic(musicOn ? musicNow : null);
        }
        saveConfig();
        state = optFrom;
    }

    /** How much faster the game runs than at the default SPEED 6 (50 ms frames); 9 is held to four times. */
    private float speedFactor() { return Math.min(4f, 50f / SPEED_MS[Math.max(0, Math.min(9, speed))]); }

    /** The screens outside the dungeon, 640 wide in the middle of the phone's. */
    private boolean onBackdrop() {
        return state == TITLE || state == SLOTS || state == NAME_ENTRY || state == PROLOGUE || state == PREP
                || state == STOCK || (state == ASK_STAIRS && (askKind == ASK_START || askKind == ASK_CLASS || askKind == ASK_OVERWRITE || askKind == ASK_CD));
    }

    /**
     * HELP.V10 over the play view (0x408143): the bar's labels, the status label moved with the panel, the two
     * tables. The original's tables are for a mouse and a keyboard; here they say what to touch.
     */
    private void renderHelp() {
        p.drawImage("help_plate", 0, 0, 360, 140, 0, BAND, 360, 140);
        // this label stands below the companion's panel, for both
        p.drawImage("help_plate", 360, 50, 152, 90, vw - 504 + 360, BAND + 104, 152, 90);
        int left = (vw - 512) / 2;
        p.fillRect(left + 27, BAND + 154, 463, 248, 0xB0000000);
        p.drawImage("help_plate", 0, 140, 512, 260, left, BAND + 140, 512, 260);
        int[][] box = {{11, 145, 68}, {86, 271, 90}, {183, 301, 112}, {251, 331, 134}, {366 + vw - 504, 484 + vw - 504, 153}};
        for (int i = 0; i < 5; i++) {
            String s = Lang.HELP_LABELS[lang][i];
            int size = p.textWidth(s, 13) <= box[i][1] - box[i][0] - 6 ? 13 : 11;
            ink(s, (box[i][0] + box[i][1] - p.textWidth(s, size)) / 2, BAND + box[i][2], size, INK);
        }
        // the bag's own label, in the plate's lines
        String bag = Lang.HELP_LABELS[lang][5];
        int bx = slotX(BAG) + 16, bw = Math.max(48, p.textWidth(bag, 13) + 16), line = 0xFFB4A878;
        p.fillRect(bx - 13, BAND + 38, 26, 1, line);
        p.fillRect(bx - 13, BAND + 40, 26, 1, line);
        p.fillRect(bx, BAND + 41, 2, 12, line);
        p.fillRect(bx - bw / 2, BAND + 53, bw, 21, line);
        p.fillRect(bx - bw / 2 + 1, BAND + 56, bw - 2, 17, 0xFF000000);
        ink(bag, bx - p.textWidth(bag, 13) / 2, BAND + 69, 13, INK);
        helpTable((stickAims ? Lang.HELP_MOVES_AIM : Lang.HELP_MOVES)[lang], left, BAND + 168, new int[]{194, 214, 234});
        helpTable(Lang.HELP_BUTTONS[lang], left, BAND + 262, new int[]{285, 304, 324, 343, 363, 383});
    }

    /** Which page of HELP is open: 0 the original's overlay, 1 to 3 about the companion (ours, asked for). */
    private int helpPage;
    private static final int HELP_PAGES = 4;

    private void openHelp(int page) {
        helpShown = true;
        helpPage = page;
    }

    public int helpPage() { return helpShown ? helpPage : -1; }

    /** On the overlay the one button to the companion's pages; on those back, on and close. */
    private int[] helpButton(int i) {
        if (helpPage == 0) return new int[]{vw - 232, BAR_Y + 80, 88, 26};
        return new int[]{(vw - 600) / 2 + 90 + 145 * i, H - 48, 130, 30};
    }

    private void renderHelpPages() {
        int[] b = helpButton(0);
        if (helpPage == 0) {
            button(b[0], b[1], b[2], b[3], Lang.HELP_MATE[lang]);
            return;
        }
        int x = (vw - 600) / 2, y = 34, w = 600, h = H - 34 - 14;
        p.fillRect(0, 0, vw, H, 0x80000000);
        p.fillRect(x, y, w, h, 0xF4100E0C);
        chrome(1, x, y, w, h);
        String title = Lang.MATE_PAGES[lang][helpPage - 1] + "  " + helpPage + "/" + (HELP_PAGES - 1);
        ink(title, x + (w - p.textWidth(title, 15)) / 2, y + 18, 15, INK_GOLD);
        helpY = y + 38;
        helpLeft = x + 14;
        if (helpPage == 1) {
            String now = squireAlive() ? String.format(Lang.MATE_NOW[lang], mate.level, Lang.MATE_FORMS[lang][mate.form + 1], mate.loyalty, mate.ch)
                    : codeLine(CODE_MATE_GONE);
            helpLine(now, 0xFF90E0FF);
            helpY += 4;
            for (int f = 0; f < 4; f++) {
                helpLine(Lang.MATE_FORMS[lang][f + 1] + Lang.MATE_FORM_HOW[lang][f], mate.form == f ? INK_GOLD : INK);
                StringBuilder all = new StringBuilder();
                for (int k = 0; k < 5; k++) {
                    all.append(k == 0 ? "" : lang == 0 ? ", " : "　").append(String.format(Lang.MATE_AT[lang], Companion.LEARN_AT[k])).append(Lang.ABILITIES[lang][5 * f + k]);
                }
                helpLine(all.toString(), 0xFFB8B0A0);
                helpY += 5;
            }
            for (String one : Lang.MATE_FORM_NOTES[lang]) helpLine(one, INK);
        } else if (helpPage == 2) {
            // two forms beside each other, five skills each; what it has learned is gold
            for (int f = 0; f < 4; f++) {
                int cx = x + 14 + f % 2 * 290, cy = y + 38 + f / 2 * 142;
                ink(Lang.MATE_FORMS[lang][f + 1], cx, cy, 14, 0xFF90E0FF);
                for (int k = 0; k < 5; k++) {
                    int i = 5 * f + k;
                    boolean has = (mate.abilities & Companion.ABILITY[f][k]) != 0;
                    fitted(Lang.ABILITIES[lang][i] + (lang == 0 ? ": " : "：") + Lang.ABILITY_ABOUT[lang][i], cx, cy + 21 + 22 * k, 13, 282, has ? INK_GOLD : INK);
                }
            }
            helpY = y + 38 + 284;
            helpLine(Lang.MATE_SKILL_NOTE[lang], 0xFFB8B0A0);
        } else {
            for (String one : Lang.MATE_RULES[lang]) {
                boolean head = one.startsWith("#");
                if (head) helpY += 3;
                helpLine(head ? one.substring(1) : one, head ? 0xFF90E0FF : INK);
            }
        }
        for (int i = 0; i < 3; i++) {
            b = helpButton(i);
            button(b[0], b[1], b[2], b[3], Lang.HELP_TURN[lang][i]);
        }
    }

    private int helpY, helpLeft;
    /** Test hook: how far down the last page's words reached; the buttons start at H - 48. */
    public int helpBottom() { return helpY - 17; }

    private void helpLine(String text, int colour) {
        for (String one : wrap(text, 572, 13)) {
            ink(one, helpLeft, helpY, 13, colour);
            helpY += 17;
        }
    }

    // ----- the cheat codes as a list to pick from (ours, asked for) -----

    /** What each entry gives, in the order of Lang.CHEATS; "*" ones are worked out when touched. */
    private static final String[] CHEAT_CODES = {"UP", "*PET", "LV29", "PET11", "HEAL", "REVIVE", "BREAD", "GOLD", "DROP", "GEAR",
            "KNOW", "MAP", "KILL", "FTAWON", "*GO1", "*GO5", "GOD", "FULL", "LOVE", "SKILL"};
    /** These change the scene, so the list goes away to let it be seen. */
    private static final String CHEATS_SEEN = " REVIVE DROP MAP KILL *GO1 *GO5 ";
    private String cheatSaid = "";

    public boolean cheatsOpen() { return state == CHEAT_WND; }

    private void openCheats() {
        sound("menu");
        cheatSaid = "";
        state = CHEAT_WND;
    }

    private int[] cheatEntry(int i) { return new int[]{(vw - 420) / 2 + 8 + 206 * (i % 2), 62 + 28 * (i / 2), 198, 25}; }

    private int[] cheatEnd(int i) { return new int[]{(vw - 420) / 2 + 8 + 206 * i, 374, 198, 30}; }

    private void renderCheats() {
        int x = (vw - 420) / 2, y = 36, w = 420, h = 376;
        p.fillRect(0, 0, vw, H, 0x70000000);
        p.fillRect(x, y, w, h, 0xF0141210);
        chrome(1, x, y, w, h);
        String title = Lang.MENU_ITEMS[lang][MENU_CODE];
        ink(title, (vw - p.textWidth(title, 15)) / 2, y + 18, 15, INK_GOLD);
        for (int i = 0; i < CHEAT_CODES.length; i++) {
            int[] b = cheatEntry(i);
            String code = CHEAT_CODES[i], label = Lang.CHEATS[lang][i];
            boolean lasts = code.equals("GOD") || code.equals("FULL") || code.equals("SKILL");
            boolean on = code.equals("GOD") ? neverHurt : code.equals("FULL") ? neverTired : mate.order == 2;
            if (lasts) label += Lang.ON_OFF[lang][on ? 0 : 1];
            button(b[0], b[1], b[2], b[3], label);
            if (lasts && on) p.fillRect(b[0], b[1], b[2], b[3], 0x40FFD040);
        }
        fitted(cheatSaid, x + 10, 361, 14, w - 20, INK_GOLD);
        for (int i = 0; i < 2; i++) {
            int[] b = cheatEnd(i);
            button(b[0], b[1], b[2], b[3], Lang.CHEAT_ENDS[lang][i]);
        }
    }

    private void tapCheats(int x, int y) {
        for (int i = 0; i < CHEAT_CODES.length; i++) {
            int[] b = cheatEntry(i);
            if (x < b[0] || x >= b[0] + b[2] || y < b[1] - 1 || y >= b[1] + b[3] + 2) continue;
            String code = CHEAT_CODES[i];
            int below = floor >= SHOP ? savedFloor : floor + 1;
            boolean seen = CHEATS_SEEN.contains(" " + code + " ");
            if (code.equals("*PET")) code = "PET" + Math.min(Companion.MAX_LEVEL, mate.level + 1);
            else if (code.startsWith("*GO")) {
                if (below > 61) {
                    sound("menu_back");
                    cheatSaid = codeLine(CODE_BOTTOM);
                    return;
                }
                code = "GO" + Math.min(61, below + (code.equals("*GO5") ? 4 : 0));
            }
            state = DUNGEON;
            if (busy() || dieAt >= 0 || fallAt >= 0) {
                // something is still playing out: it is done as soon as that is over
                codeDue = code;
                return;
            }
            enterCode(code);
            List<String> all = recentMessages();
            cheatSaid = all.isEmpty() ? "" : all.get(all.size() - 1);
            if (!seen && state == DUNGEON) state = CHEAT_WND;
            return;
        }
        int[] type = cheatEnd(0), box = {(vw - 420) / 2, 36 - 20, 420, 396};
        state = DUNGEON;
        if (x >= type[0] && x < type[0] + type[2] && y >= type[1] - 3 && y < type[1] + type[3] + 4) {
            sound("menu");
            askCode();
        } else if (x >= box[0] && x < box[0] + box[2] && y >= box[1] && y < type[1] - 3) {
            // between two entries: nothing
            state = CHEAT_WND;
        } else {
            sound("menu_back");
        }
    }

    private void helpTable(String[] text, int left, int top, int[] rows) {
        ink(text[0], left + (512 - p.textWidth(text[0], 13)) / 2, top, 13, INK);
        for (int i = 0; i < rows.length; i++) {
            String what = text[1 + 2 * i], how = text[2 + 2 * i];
            ink(what, left + 232 - p.textWidth(what, 13), BAND + rows[i], 13, INK);
            ink(how, left + 264, BAND + rows[i], 13, INK);
        }
    }

    /** Test hooks for these screens. */
    public int slotsUsed() { return slotMask; }
    public int currentSlot() { return slot; }
    public String heroNameNow() { return heroName; }
    public String squireNameNow() { return squireName; }
    public int speedSetting() { return speed; }
    public boolean musicSetting() { return musicOn; }
    public boolean helpShown() { return helpShown; }
    public boolean namingOpen() { return state == NAME_ENTRY; }
    public boolean prologueOpen() { return state == PROLOGUE; }
    public boolean optionsOpen() { return state == OPTIONS; }
    public boolean slotsOpen() { return state == SLOTS; }

    // ----- the whole floor (map mode, game state 0xd, 0x450330; docs/screen_play.md 5.3) -----

    private static final int MAPVIEW = 19;

    /**
     * The play view repainted as the whole floor at an eighth of its size (0x450500): every tile the hero has
     * seen; things and monsters only to one who can sense them; the hero, the companion and an adventurer always,
     * a quarter size and walking on the spot. The bar, the mini-map and the buttons stay.
     */
    private void renderFloorMap() {
        int ox = (vw - 512) / 2, oy = BAND;
        for (int sum = 0; sum <= 2 * (Dungeon.SIZE - 1); sum++) {
            for (int x = 0; x < Dungeon.SIZE; x++) {
                int y = sum - x;
                if (y < 0 || y >= Dungeon.SIZE || !seen[x][y] || !map.hasTile(x, y)) continue;
                int frame = map.tile[x][y];
                int w = Math.max(1, tiles.width(frame) / 8), h = Math.max(1, tiles.height(frame) / 8);
                tiles.drawScaled(p, frame, ox + 250 + 4 * (x - y) - 4, oy + 80 + 2 * (x + y) - 2 + 4 - h, w, h);
            }
        }
        for (int i = 0; i < lying.size(); i++) {
            Item.Thing t = lying.get(i);
            if (!(detectItems || (detectFood && t.kind.category == Item.FOOD))) continue;
            int[] at = lyingAt.get(i);
            floorItems.drawCentredScaled(p, t.kind.floorFrame, mapX(ox, at[0], at[1]), mapY(oy, at[0], at[1]), 0.25f);
        }
        int step = (int) (clock / FRAME_MS % 8);
        for (Monster m : monsters) {
            if (!detectMonsters || m.dyingAt >= 0 || ((m.invisible || m.disguised) && !canSeeInvisible())) continue;
            m.kind.sheet.drawCentredScaled(p, (ANIM_STAND * FRAMES_PER_ANIM + m.facing * FRAMES_PER_DIR + step) % m.kind.sheet.count(),
                    mapX(ox, m.x, m.y), mapY(oy, m.x, m.y) - 3, 0.25f);
        }
        // the people always show; all of them face the way the hero faces (0x450720)
        int frame = ANIM_STAND * FRAMES_PER_ANIM + facing * FRAMES_PER_DIR + step;
        if (squireAlive()) mateSheet().drawCentredScaled(p, frame % mateSheet().count(), mapX(ox, squire.x, squire.y), mapY(oy, squire.x, squire.y) - 3, 0.25f);
        if (npc != null && npc.dyingAt < 0 && npcSheet != null) {
            npcSheet.drawCentredScaled(p, frame % npcSheet.count(), mapX(ox, npc.x, npc.y), mapY(oy, npc.x, npc.y) - 3, 0.25f);
        }
        heroSheet().drawCentredScaled(p, frame % heroSheet().count(), mapX(ox, px, py), mapY(oy, px, py) - 3, 0.25f);
        renderFrame();
        renderMiniMap();
        renderBar();
        renderButtons();
    }

    private static int mapX(int ox, int x, int y) { return ox + 250 + 4 * (x - y); }

    private static int mapY(int oy, int x, int y) { return oy + 80 + 2 * (x + y); }

    public boolean floorMapOpen() { return state == MAPVIEW; }

    /** A ranking row's second line: how the adventure ended, and where. */
    private String rankLine(int[] r) {
        String place = r[2] < SHOP ? String.format(Lang.get(lang, Lang.RANK_FLOOR), r[2]) : Lang.get(lang, r[2] == SHOP ? Lang.RANK_SHOP : Lang.RANK_TEMPLE);
        String pre = r[3] == 3 ? Lang.get(lang, Lang.RANK_BACK) : "";
        if (r[3] == 2) return Lang.get(lang, Lang.RANK_BLAZE);
        if (r[3] == 1) return String.format(Lang.get(lang, Lang.RANK_HOME), place);
        return r[4] < 0 ? String.format(Lang.get(lang, Lang.RANK_FELL), pre, place)
                : r[4] < 100 ? String.format(Lang.get(lang, Lang.RANK_MONSTER), pre, place, monsterTable.kinds.get(Math.min(43, r[4])).name[lang])
                : r[4] < 200 ? String.format(Lang.get(lang, Lang.RANK_TRAP), pre, place)
                : r[4] < 300 ? String.format(Lang.get(lang, Lang.RANK_STARVED), pre, place)
                : String.format(Lang.get(lang, Lang.RANK_ADVENTURER), pre, place);
    }

    // ----- the death sentence (0x44e680) and the ending (state 0x16, 0x406820) -----

    /** When the death sentence was printed; the ranking follows 11 s later or at a touch (0x40f3c0(11000)). */
    private long deathSaidAt = -1;

    private void deathSentence() {
        deathSaidAt = clock;
        if (hurtBy == 103 || hurtBy == 105 || hurtBy == 106) {
            // a dart, an arrow or a poisoned dart is named in the sentence; the ranking keeps the plain line
            String place = floor < SHOP ? String.format(Lang.get(lang, Lang.RANK_FLOOR), floor) : Lang.get(lang, floor == SHOP ? Lang.RANK_SHOP : Lang.RANK_TEMPLE);
            say(String.format(Lang.get(lang, hurtBy == 103 ? Lang.DEATH_DART : hurtBy == 105 ? Lang.DEATH_ARROW : Lang.DEATH_POISON),
                    hasBlaze() ? Lang.get(lang, Lang.RANK_BACK) : "", place));
        } else {
            say(rankLine(new int[]{0, level, floor, hasBlaze() ? 3 : 0, hurtBy, heroClass}));
        }
        messageUntil = clock + 11000;
    }

    /** The ending: 0 the picture rolls up, 1 the text rolls over its foot, 2 the kill list; ticks of 42 ms. */
    private int endPhase, endPos, endTextY, endCounter;
    private long endCarry;
    private boolean endHeld;

    private void beginEnding() {
        endPhase = 0;
        endPos = 0;
        endTextY = H;
        endCounter = 0;
        endCarry = 0;
        endHeld = false;
    }

    private int endingTextHeight() { return lang == 0 ? 704 : 774; }

    private void tickEnding(int ms) {
        endCarry += ms;
        while (endCarry >= 42) {
            endCarry -= 42;
            int step = endHeld ? 9 : 1;
            if (endPhase == 0) {
                endPos = Math.min(1150 - H, endPos + step);
                if (endPos >= 1150 - H) endPhase = 1;
            } else if (endPhase == 1) {
                endTextY -= step;
                if (endTextY <= -endingTextHeight()) endPhase = 2;
            } else {
                endCounter = Math.min(1000, endCounter + 1);
            }
        }
    }

    private void renderEnding() {
        int ax = (vw - W) / 2;
        p.drawImage("ending", 0, endPos, W, H, ax, 0, W, H);
        if (endPhase == 1) {
            String img = lang == 0 ? "ending_text_en" : lang == 1 ? "ending_text_jp" : "ending_text_zh";
            int hgt = endingTextHeight(), top = Math.max(0, -endTextY), bottom = Math.min(hgt, H - endTextY);
            if (bottom > top) p.drawImage(img, 0, top, W, bottom - top, ax, endTextY + top, W, bottom - top);
        } else if (endPhase == 2) {
            // "...KILL MONSTER ...", then every kind with the hero's count, two to a row; the list turns
            // yellow a line a tick from the top (0x406dc0)
            String head = "...KILL MONSTER ...";
            ink(head, ax + 320 - p.textWidth(head, 15) / 2, 22, 15, INK);
            for (int j = 0; j < 44; j++) {
                int cx = ax + (j % 2 == 0 ? 168 : 468), y = 48 + 16 * (j / 2) + 12;
                int colour = endCounter > 26 + j ? 0xFFFFFF00 : INK;
                String name = monsterTable.kinds.get(j).name[lang];
                ink(name, cx - 110, y, 12, colour);
                String n = String.format("%5d", kills[j]);
                ink(n, cx + 110 - p.textWidth(n, 12), y, 12, colour);
            }
        }
    }

    /** A touch on the ending: held, it speeds the rolls; once the list has stood a while it leads to the ranking. */
    private void touchEnding() {
        endHeld = true;
        if (endPhase == 2 && endCounter > 100) {
            sound("menu_back");
            showLast = true;
            afterRanking = TITLE;
            state = RANKING;
            music("audio/eb01.mid");
        }
    }

    public boolean endingListShown() { return state == ENDING && endPhase == 2; }

    // ----- the hand slot (slot 5): anything held is used toward a spot (0x407068 -> 0x4130f0) -----

    /** What the hand slot may hold (0x417a80, filter 10): a throwing knife, or a potion, staff, scroll or food. */
    private boolean holdable(Item.Thing t) {
        int c = t.kind.category;
        return t.kind.id == 6 || c == Item.POTION || c == Item.STAFF || c == Item.SCROLL || c == Item.FOOD;
    }

    /**
     * The original's right button on the play view, here a second finger: the held thing is used toward the
     * tile touched; with nothing held the hand slot's list opens (0x407076..0x40718e).
     */
    private int[] late;
    private long lateUntil;

    public void searchKey() { if (state == DUNGEON && !walking) search(); }

    public void rightTap(int x, int y) {
        if (state != DUNGEON) return;
        if (y < topEnd() || onMatePanel(x, y)) {
            // a button at the top pressed while the thumb is still on the stick: it works once the step is done
            letGo();
            late = new int[]{x, y};
            lateUntil = clock + 1500;
            return;
        }
        if (busy()) return;
        stopWalking();
        letGo();
        if (onPad(x, y)) {
            // the right button on the pad turns the hero on the spot, no turn spent (0x4137c8)
            int d = padDirection(x, y, stickCX(), stickCY(), -1);
            if (d >= 0) facing = d;
            return;
        }
        if (hand == null) {
            openList(5);
            return;
        }
        Monster mark = monsterNearTap(x, y);
        int tx, ty;
        if (mark != null) {
            tx = mark.x;
            ty = mark.y;
        } else {
            float wx = x - vw / 2f, wy = y - (H / 2f + 20);
            tx = Math.round(cameraX() + (wx / (TILE_W / 2f) + wy / (TILE_H / 2f)) / 2f);
            ty = Math.round(cameraY() + (wy / (TILE_H / 2f) - wx / (TILE_W / 2f)) / 2f);
        }
        useHand(tx, ty);
    }

    /** Use the held thing toward (tx, ty): the hero turns that way; a knife flies, a staff is waved, the rest is used. */
    private void useHand(int tx, int ty) {
        if (hand == null || busy() || walking) return;
        int dir = directionTo(Integer.signum(tx - px), Integer.signum(ty - py));
        if (dir >= 0) facing = dir;
        Item.Thing it = hand;
        if (it.kind.id == 6) {
            Monster m = firstInLine(tx, ty, null);
            if (m != null) {
                throwKnife(m);
                return;
            }
            if (npcAt(tx, ty)) {
                throwKnifeAtNpc();
                return;
            }
            // nothing on the line: the knife flies to the tile and is lost (0x43d7c6)
            heroAttackedAt = clock;
            sound("throw");
            long land = clock + Math.max(1, lineSteps) * FRAME_MS;
            shots.add(new Shot(0, px, py, tx, ty, clock, land, facing, efct(), 0, 1f, 0));
            if (--it.count <= 0) {
                pack.remove(it);
                hand = null;
            }
            endTurn();
            if (state == DUNGEON) monsterTurnAt = Math.max(clock + ATTACK_MS, land);
            return;
        }
        int index = pack.indexOf(it);
        if (index < 0) {
            hand = null;
            return;
        }
        if (it.count <= 1 && it.kind.category != Item.STAFF) hand = null;
        useItem(index);
        if (aiming == it) target(tx, ty);
        if (!pack.contains(it)) hand = null;
    }

    // ----- the floor kept by a save (the original's save file holds the whole floor: 0x17608 bytes) -----

    /** A saved floor waiting for enterFloor to lay it back; whether this floor has a holy circle. */
    private String pendingFloor;
    private boolean holyHere;

    /**
     * The floor as it stands: how it was built, where the hero is, what has been seen, its traps, the things
     * lying on it, every monster with its state and the adventurer met here. Shops and the temple are kept too: the
     * original's save holds the whole floor and the adventurer records (0x4110d0 copies 0x4899e0).
     */
    private String floorState() {
        if (map == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(holyHere ? 1 : 0).append(',').append(holyUsed ? 1 : 0).append(',').append(px).append(',').append(py)
                .append(',').append(facing).append(',').append(houseRoom).append(',').append(houseSprung ? 1 : 0)
                .append(',').append(arrivals).append(',').append(detectMonsters ? 1 : 0).append(',').append(detectItems ? 1 : 0)
                .append(',').append(detectFood ? 1 : 0).append(',').append(seeInvisible ? 1 : 0)
                .append(',').append(squireAlive() ? squire.x : -1).append(',').append(squireAlive() ? squire.y : -1)
                .append(',').append(builtFrom).append(',').append(builtBlaze ? 1 : 0)
                // the circle that came with the Elder Blaze, which the seed knows nothing of
                .append(',').append(map.circleX).append(',').append(map.circleY).append(',').append(map.circleWhole() ? 1 : 0).append('~');
        // the seen tiles, four to a hex digit
        for (int i = 0; i < Dungeon.SIZE * Dungeon.SIZE; i += 4) {
            int v = 0;
            for (int b = 0; b < 4; b++) {
                int k = i + b;
                if (seen[k / Dungeon.SIZE][k % Dungeon.SIZE]) v |= 1 << b;
            }
            sb.append(Character.forDigit(v, 16));
        }
        sb.append('~');
        boolean first = true;
        for (int x = 0; x < Dungeon.SIZE; x++) {
            for (int y = 0; y < Dungeon.SIZE; y++) {
                if (trap[x][y] < 0) continue;
                sb.append(first ? "" : ";").append(x).append(',').append(y).append(',').append(trap[x][y]).append(',').append(trapHidden[x][y] ? 1 : 0);
                first = false;
            }
        }
        sb.append('~');
        for (int i = 0; i < lying.size(); i++) {
            int[] at = lyingAt.get(i);
            Item.Thing t = lying.get(i);
            int flags = (t.known ? 1 : 0) | (t.forSale ? 2 : 0) | (t.stuck ? 4 : 0);
            sb.append(i == 0 ? "" : ";").append(at[0]).append(',').append(at[1]).append(',').append(flags).append(',').append(pack(t));
        }
        sb.append('~');
        first = true;
        for (Monster m : monsters) {
            if (m.dyingAt >= 0) continue;
            sb.append(first ? "" : ";").append(m.kind.number).append(',').append(m.x).append(',').append(m.y).append(',').append(m.hp)
                    .append(',').append(m.maxHp).append(',').append(m.facing).append(',').append((m.timedSleep ? 2 : m.asleep ? 1 : 0) + (m.deaf ? 4 : 0) + (m.numb ? 8 : 0) + (m.marked ? 16 : 0)).append(',').append(m.timer)
                    .append(',').append(m.held ? 1 : 0).append(',').append(m.confused ? 1 : 0).append(',').append(m.slowed ? 1 : 0).append(',').append(m.hasted ? 1 : 0)
                    .append(',').append(m.recharging ? 1 : 0).append(',').append(m.disguised ? 1 : 0).append(',').append(m.ability)
                    .append(',').append(m.moveWord).append(',').append(m.atk).append(',').append(m.firstMoveRandom ? 1 : 0).append(',').append(m.level)
                    .append(',').append(m.carried == null ? "" : pack(m.carried));
            first = false;
        }
        sb.append('~');
        for (int i = 0; i < floorKinds.size(); i++) sb.append(i == 0 ? "" : ",").append(floorKinds.get(i).number);
        sb.append('~').append(heroWanted ? 1 : 0).append(',').append(keeperGreeted ? 1 : 0).append(',').append(haggles).append(',').append(npcDeclared ? 1 : 0);
        if (npc != null && npc.dyingAt < 0) {
            int[] v = {npcType, npcNameIndex, npcLevel, npcAtk, npcDef, npcDex, npcAgl, npcGold, npcWait, npcHostile ? 1 : 0,
                    npcTalked ? 1 : 0, npcCalled ? 1 : 0, npcRescuing ? 1 : 0, npcHoldTurns, npcEscort ? 1 : 0, npcEscortOffer ? 1 : 0,
                    npc.x, npc.y, npc.hp, npc.maxHp, npc.facing, npcCh,
                    npcDazed, (npcStill ? 1 : 0) | (npcDazedTurns ? 2 : 0), npcSpeed, npcInt, baianDepth,
                    (npcHelping ? 1 : 0) | (npcThanks ? 2 : 0), npcShouts};
            sb.append('/').append(join(v)).append('/');
            for (int i = 0; i < npcPack.size(); i++) sb.append(i == 0 ? "" : ";").append(pack(npcPack.get(i)));
        }
        return sb.toString();
    }

    private void restoreFloor(String data) {
        String[] part = data.split("~", -1);
        String[] h = part[0].split(",");
        holyUsed = h[1].equals("1");
        if (holyUsed) map.clearHoly();
        if (h.length > 18 && map.circleX < 0 && !h[16].equals("-1")) {
            int cx = Integer.parseInt(h[16]), cy = Integer.parseInt(h[17]);
            if (h[18].equals("1")) map.circleOver(cx, cy);
            else map.circleAt(cx, cy);
        }
        px = Integer.parseInt(h[2]);
        py = Integer.parseInt(h[3]);
        facing = Integer.parseInt(h[4]);
        houseRoom = Integer.parseInt(h[5]);
        houseSprung = h[6].equals("1");
        arrivals = Integer.parseInt(h[7]);
        detectMonsters = h[8].equals("1");
        detectItems = h[9].equals("1");
        detectFood = h[10].equals("1");
        seeInvisible = h[11].equals("1");
        if (squire != null) {
            int sx = Integer.parseInt(h[12]), sy = Integer.parseInt(h[13]);
            if (sx >= 0 && map.walkable(sx, sy)) {
                squire.x = squire.fromX = sx;
                squire.y = squire.fromY = sy;
            }
        }
        for (int i = 0; i < Dungeon.SIZE * Dungeon.SIZE; i += 4) {
            int v = Character.digit(part[1].charAt(i / 4), 16);
            for (int b = 0; b < 4; b++) {
                int k = i + b;
                seen[k / Dungeon.SIZE][k % Dungeon.SIZE] = (v & (1 << b)) != 0;
            }
        }
        for (int[] col : trap) java.util.Arrays.fill(col, -1);
        if (!part[2].isEmpty()) {
            for (String one : part[2].split(";")) {
                String[] v = one.split(",");
                int x = Integer.parseInt(v[0]), y = Integer.parseInt(v[1]);
                trap[x][y] = Integer.parseInt(v[2]);
                trapHidden[x][y] = v[3].equals("1");
            }
        }
        lying.clear();
        lyingAt.clear();
        if (!part[3].isEmpty()) {
            for (String one : part[3].split(";")) {
                String[] v = one.split(",", 4);
                Item.Thing t = unpack(v[3]);
                if (t == null) continue;
                int flags = Integer.parseInt(v[2]);
                t.known = (flags & 1) != 0;
                t.forSale = (flags & 2) != 0;
                t.stuck = (flags & 4) != 0;
                lying.add(t);
                lyingAt.add(new int[]{Integer.parseInt(v[0]), Integer.parseInt(v[1])});
            }
        }
        floorKinds = new ArrayList<>();
        if (part.length > 5 && !part[5].isEmpty()) {
            for (String k : part[5].split(",")) {
                Monster.Kind kind = monsterTable.kinds.get(Integer.parseInt(k));
                if (kind != null) floorKinds.add(kind);
            }
        }
        monsters.clear();
        if (!part[4].isEmpty()) {
            for (String one : part[4].split(";")) {
                String[] v = one.split(",", 20);
                Monster.Kind kind = monsterTable.kinds.get(Integer.parseInt(v[0]));
                if (kind == null) continue;
                Monster m = new Monster(kind, Integer.parseInt(v[1]), Integer.parseInt(v[2]), Integer.parseInt(v[18]));
                m.hp = Integer.parseInt(v[3]);
                m.maxHp = Integer.parseInt(v[4]);
                m.facing = Integer.parseInt(v[5]);
                int sleep = Integer.parseInt(v[6]);
                m.asleep = (sleep & 3) == 1;
                m.timedSleep = (sleep & 3) == 2;
                m.deaf = (sleep & 4) != 0;
                m.numb = (sleep & 8) != 0;
                m.marked = (sleep & 16) != 0;
                marksLeft |= m.marked;
                m.timer = Integer.parseInt(v[7]) & 0xff;
                m.held = v[8].equals("1");
                m.confused = !v[9].equals("0");
                m.slowed = !v[10].equals("0");
                m.hasted = !v[11].equals("0");
                m.recharging = v[12].equals("1");
                m.disguised = v[13].equals("1");
                m.ability = Integer.parseInt(v[14]);
                m.moveWord = Integer.parseInt(v[15]);
                m.atk = Integer.parseInt(v[16]);
                m.firstMoveRandom = v[17].equals("1");
                m.carried = v[19].isEmpty() ? null : unpack(v[19]);
                monsters.add(m);
            }
        }
        // the adventurer met on this floor, as it was (the shopkeeper too)
        npc = null;
        npcType = -1;
        npcPack.clear();
        npcEscort = npcEscortOffer = false;
        if (part.length > 6) {
            String[] w = part[6].split("/", -1);
            String[] g = w[0].split(",");
            heroWanted = g[0].equals("1");
            keeperGreeted = g[1].equals("1");
            haggles = Integer.parseInt(g[2]);
            npcDeclared = g.length > 3 && g[3].equals("1");
            if (w.length > 2) {
                String[] v = w[1].split(",");
                int[] n = new int[v.length];
                for (int i = 0; i < v.length; i++) n[i] = Integer.parseInt(v[i]);
                npcType = n[0];
                npcNameIndex = n[1];
                npcLevel = n[2];
                npcAtk = n[3];
                npcDef = n[4];
                npcDex = n[5];
                npcAgl = n[6];
                npcGold = n[7];
                npcWait = n[8];
                npcHostile = n[9] == 1;
                npcTalked = n[10] == 1;
                npcCalled = n[11] == 1;
                npcRescuing = n[12] == 1;
                npcHoldTurns = n[13];
                npcEscort = n[14] == 1;
                npcEscortOffer = n[15] == 1;
                npc = new Monster(monsterTable.kinds.get(SQUIRE_KIND), n[16], n[17], 1);
                npc.maxHp = n[19];
                npc.hp = n[18];
                npc.facing = n[20];
                npcCh = n.length > 21 ? n[21] : 100;
                npcDazed = n.length > 25 ? n[22] : 0;
                npcStill = n.length > 25 && (n[23] & 1) != 0;
                npcDazedTurns = n.length > 25 && (n[23] & 2) != 0;
                npcSpeed = n.length > 25 ? n[24] : 0;
                npcInt = n.length > 25 ? n[25] : mate.intl();
                baianDepth = n.length > 26 ? n[26] : 0;
                npcHelping = n.length > 28 && (n[27] & 1) != 0;
                npcThanks = n.length > 28 && (n[27] & 2) != 0;
                npcShouts = n.length > 28 ? n[28] : 0;
                npcSheet = new Sheet(p, "N00" + npcType);
                if (!w[2].isEmpty()) {
                    for (String one : w[2].split(";")) {
                        Item.Thing t = unpack(one);
                        if (t != null) npcPack.add(t);
                    }
                }
            }
        }
        if (savedHeld >= 0 && savedHeld < monsters.size()) heldBy = monsters.get(savedHeld);
        if (savedMateHeld >= 0 && savedMateHeld < monsters.size()) mateHeldBy = monsters.get(savedMateHeld);
        savedHeld = savedMateHeld = -1;
        stopWalking();
    }

    /** Test hook: save and take the game up again, as leaving the app and CONTINUE would. */
    public boolean saveAndContinue() {
        save();
        if (!load()) return false;
        startPlaying();
        return true;
    }

    /** Test hooks: every monster blow a critical; put the hero on a tile. */
    private boolean forceCritical;
    public void setForceCritical(boolean on) { forceCritical = on; }
    public void lookTo(int d) { facing = d; }
    public void placeHero(int x, int y) {
        stopWalking();
        px = x;
        py = y;
        reveal();
    }

    /** Test hook: put a stack of a kind in the stock. */
    public Item.Thing addToStock(int id, int count) {
        Item.Thing t = new Item.Thing(items.get(id));
        t.count = count;
        stock.add(t);
        return t;
    }

    /** Blood Sucker (0x435d70): one of the hero's abilities drops, if it is above 5; it writes the hero's record whoever was bitten. */
    private void drainStat() {
        int k = rr(3, 8) - 3;
        boolean dropped = false;
        if (k == 0) {
            if (wearing(54) == 0 && START_ATK[heroClass] + atkMod > 5) {
                atkMod--;
                dropped = true;
            }
        } else if (k == 1 && START_DEF[heroClass] + defMod > 5) {
            defMod--;
            dropped = true;
        } else if (k == 2 && START_DEX[heroClass] + dexMod > 5) {
            dexMod--;
            dropped = true;
        } else if (k == 3 && START_AGL[heroClass] + aglMod > 5) {
            aglMod--;
            dropped = true;
        } else if (k == 4 && START_INT[heroClass] + intMod > 5) {
            intMod--;
            dropped = true;
        } else if (k == 5 && 16 + chrMod > 5) {
            // the sixth number, which the shops read as charm (+0x40, 0x435fe6)
            chrMod--;
            dropped = true;
        }
        if (dropped) {
            say(Lang.get(lang, Lang.WEAK_KNEES));
            say(Lang.get(lang, Lang.STAT_DOWN));
        }
    }

    /**
     * A special attack at the companion (0x435030 with the squire as the victim, monster_behaviour.md 2.2): the
     * same handlers with its own level, agility and numbers. Rust never touches it, the bat's hunger drain is
     * for the hero only, thieves find nothing on it; a flytrap's hold and a level drain are not done for it here.
     */
    private void mateSpecial(Monster m) {
        int a = m.ability, mlv = mate.level, magl = mate.agl();
        String who = mateName();
        boolean done = false;
        if ((a & 0x1) != 0) {
            if (rr(0, 100) > mlv && rr(0, 100) > magl) {
                mate.ch = Math.max(0, mate.ch - 20);
                say(String.format(Lang.get(lang, Lang.MATE_POISONED), who));
                done = true;
            }
        } else if ((a & 0x1000) != 0) {
            if (!m.recharging && !mate.cannotAct()) {
                sound("ice");
                if (floor + 142 - 4 * magl - squire.maxHp / 2 > rr(0, 100)) {
                    // frozen stiff: it can do nothing for five turns
                    mate.put(Companion.FROZEN, 5);
                    say(String.format(Lang.get(lang, Lang.MATE_FROZEN), who));
                    done = true;
                }
            }
        } else if ((a & 0x200000) != 0) {
            if (rr(0, 100) < 66 && rr(0, 100) < 70 && !m.recharging && (mate.flags & Companion.CONFUSED) == 0) {
                mate.put(Companion.CONFUSED, 6);
                say(String.format(Lang.get(lang, Lang.MATE_CONFUSED), who));
                done = true;
            }
        } else if ((a & 0x10000) != 0) {
            if (squire.maxHp >= 4 * mlv && squire.hp >= 10 && rr(0, 100) <= 70 && !m.recharging) {
                rr(1, 3);
                int n = rr(3, 6);
                squire.maxHp = Math.max(1, squire.maxHp - n);
                mate.maxHp = squire.maxHp;
                squire.hp = Math.max(1, squire.hp - n);
                landed = true;
                pop(squire.x, squire.y, n, false, true, at());
                squire.hurtAt = at();
                say(String.format(Lang.get(lang, Lang.MATE_MAXHP), who));
                done = true;
            }
        } else if ((a & 0x80000) != 0) {
            if (!m.recharging) {
                drainStat();
                done = true;
            }
        } else if ((a & 0x800) != 0) {
            // Venus Flytrap: it holds the companion as it would the hero (0x43514f, m[+0x45] = 1)
            if (mateHeldBy == null && heldBy != m) {
                mateHeldBy = m;
                say(String.format(Lang.get(lang, Lang.CAUGHT), m.kind.name[lang]));
                done = true;
            }
        } else if ((a & 0x20000) != 0) {
            // Wraith, Life Stealer: the hero's level drain run on the companion's record (0x4363a0)
            if (mate.level > 2) {
                mate.level--;
                mate.exp = EXP_FOR[mate.level - 1] - 1;
                int n = rr(2, mate.level / 5 + 2);
                mate.maxHp = Math.max(1, mate.maxHp - n);
                squire.maxHp = mate.maxHp;
                squire.hp = Math.max(1, Math.min(squire.maxHp, squire.hp - n));
                landed = true;
                pop(squire.x, squire.y, n, false, true, at());
                squire.hurtAt = at();
                say(Lang.get(lang, Lang.LEVEL_DOWN));
                done = true;
            }
        }
        if (done) m.recharging = true;
        else soundWhen("miss", at());
    }

    /**
     * Fei's word on the market as a trade begins, in a box of its own (0x42b205, 0x42d96d): one time in two the dear goods of this
     * adventure and the dearest kind among them, otherwise the cheap ones.
     */
    private void marketRemark(boolean selling) {
        boolean dear = rnd(2) == 0;
        int cat = dear ? dearCategory : cheapCategory, kind = dear ? dearKind : cheapKind;
        if (cat < 1 || cat > 8 || items.get(kind) == null) return;
        int line = selling ? (dear ? Lang.MARKET_SELL_DEAR : Lang.MARKET_SELL_CHEAP) : (dear ? Lang.MARKET_BUY_DEAR : Lang.MARKET_BUY_CHEAP);
        tell(String.format(Lang.get(lang, line), Lang.GOODS[lang][cat - 1], items.get(kind).name[lang]));
    }

    // ----- the light map (cell[6], 0 brightest to 15 black; lighting pass 0x44bdc0) -----

    private final byte[][] shade = new byte[Dungeon.SIZE][Dungeon.SIZE];
    /** The room light (0x4807a4): a 17x17 stamp centred on the hero, used in rooms while standing. */
    private static final byte[] CORRIDOR_LIGHT = {
            8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8,
            8, 8, 8, 8, 8, 7, 7, 7, 7, 7, 7, 7, 8, 8, 8, 8, 8,
            8, 8, 8, 7, 7, 6, 6, 6, 6, 6, 6, 6, 7, 7, 8, 8, 8,
            8, 8, 7, 6, 6, 5, 5, 5, 5, 5, 5, 5, 6, 6, 7, 8, 8,
            8, 8, 7, 6, 5, 5, 4, 4, 4, 4, 4, 5, 5, 6, 7, 8, 8,
            8, 7, 6, 5, 5, 4, 3, 3, 3, 3, 3, 4, 5, 5, 6, 7, 8,
            8, 7, 6, 5, 4, 3, 3, 2, 2, 2, 3, 3, 4, 5, 6, 7, 8,
            8, 7, 6, 5, 4, 3, 2, 2, 2, 2, 2, 3, 4, 5, 6, 7, 8,
            8, 7, 6, 5, 4, 3, 2, 2, 2, 2, 2, 3, 4, 5, 6, 7, 8,
            8, 7, 6, 5, 4, 3, 2, 2, 2, 2, 2, 3, 4, 5, 6, 7, 8,
            8, 7, 6, 5, 4, 3, 3, 2, 2, 2, 3, 3, 4, 5, 6, 7, 8,
            8, 7, 6, 5, 5, 4, 3, 3, 3, 3, 3, 4, 5, 5, 6, 7, 8,
            8, 8, 7, 6, 5, 5, 4, 4, 4, 4, 4, 5, 5, 6, 7, 8, 8,
            8, 8, 7, 6, 6, 5, 5, 5, 5, 5, 5, 5, 6, 6, 7, 8, 8,
            8, 8, 8, 7, 7, 6, 6, 6, 6, 6, 6, 6, 7, 7, 8, 8, 8,
            8, 8, 8, 8, 8, 7, 7, 7, 7, 7, 7, 7, 8, 8, 8, 8, 8,
            8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8};

    /** Lights that come and go (breath, spells): where, how big, how bright, and when. */
    private final List<double[]> flashes = new ArrayList<>();

    private int shadeAt(int x, int y) {
        return x < 0 || y < 0 || x >= Dungeon.SIZE || y >= Dungeon.SIZE ? 15 : shade[x][y];
    }

    /**
     * The walking stamps (0x4808c8, 0x4811d0, 0x481ad8): 17x17 shades for each facing, for frames 0-2, 3-4
     * and 5-6 of a step through a room. The exe holds facings 0 and 1 and fills the rest at start-up by
     * mirroring (0x40bb04); these are the filled tables, one hex digit a cell.
     */
    private static final String WALK_LIGHT = ""
            + "8888888888888888888888888888888888888888777777788888888776666666778888876654555556678888765444344556788876543333334556888764432222334568887654322222345688876533222223456888765432222234568887654332223445688876554333344557888876554444455688888766555555567888888776666667888888888888888888888"
            + "8888888888888888888888888888888888888887777777888888887766666667788888766555555566788887655443445567888765543332345567887654332223345678876543222223456788765432222234567887654322223345678876544323234456788865554333455568888766544444566788888766555556678888888777666777888888888887778888888"
            + "8888888888888888888888888888888888888877777778888888877666666677888887665555545667888876554434445678888655433333345678886543322223446788865432222234567888654322222335678886543222223456788865443222334567888755443333455678888655444445567888887655555556678888888766666677888888888888888888888"
            + "8888888888888888888888777777888888888766666667788888876555555566788887665444445567888876554333345567888754432223345678876543222223456788765433222233567887654322222245678887544332233456788876554333345567888766544444556788888765555555667888888766666667788888888877777788888888888888888888888"
            + "8888888888888888888887666666778888887655555556678888865544444556788887554433334556788865443222334567888654322222345678886543222223356788865432222234567888654332222344678886554333333456788876554434445678888766555554566788888776666666778888888877777778888888888888888888888888888888888888888"
            + "8888888777888888888887776667778888888766555556678888876654444456678888655543334555688876544323234456788765432222334567887654322222345678876543222223456788765433222334567887655433323455678887655443445567888876655555556678888877666666677888888887777777888888888888888888888888888888888888888"
            + "8888888888888888888887766666678888888766555555567888887655444445568888765543333445578887654332223445688876543222223456888765332222234568887654322222345688876443222233456888765433333345568888765444344556788887665455555667888887766666667788888888777777788888888888888888888888888888888888888"
            + "8888888888888888888888877777788888888877666666678888887665555555678888876554444456678887655433334556788876543322334457888765422222234567887653322223345678876543222223456788765433222344578887655433334556788887655444445667888876655555556788888877666666678888888887777778888888888888888888888"
            + "8888888888888888888888877778888888888777666667788888877665555566778888776544444556788887654333334556788765433232334557887654332222335678876543222223445788765433222223467888654432222344578887654333333456788876554343444567888876555445556788888776666666678888888877777777888888888888888888888"
            + "8888888888888888888888877777888888888877767677788888887766555667788888766554445566788887655433345567888765543322345567887654322223345678876543222223456788765432222234567887654322223345678876544333234456788876554343455678888766544444566788888776555556778888888877777778888888888888888888888"
            + "8888888888888888888888887777888888888877666667778888877665555566778888765544444567788876554333334567888755433232334567887653322223345678875443222223456788764322222334567887544322223445688876543333334567888765444343455678888765554455567888888766666666778888888777777778888888888888888888888"
            + "8888888888888888888888777777888888888776666667788888876655555566788888765444445567788876554333345567888754432222345677887543322223345678875443222223457788754322222234567887544332233456778876554333345567888876544444556778888766555555667888888776666667788888888877777788888888888888888888888"
            + "8888888888888888888887777777788888888766666666778888876555445556788887654443434556788876543333334567888754432222344568887643222223345678875443222223456788765332222334567887554332323345678876554333334567888876554444456778888776655555667788888877666667778888888888777788888888888888888888888"
            + "8888888888888888888888777777788888888776555556778888876654444456678888765543434556788876544333234456788765432222334567887654322222345678876543222223456788765432222334567887655433223455678887655433345567888876655444556678888877665556677888888877767677788888888887777788888888888888888888888"
            + "8888888888888888888888777777778888888776666666678888887655544555678888765543434445678887654333333456788865443222234457887654332222234678876543222223445788765433222233567887654332323345578887654333334556788877654444455678888776655555667788888777666667788888888887777888888888888888888888888"
            + "8888888888888888888888877777788888888877666666778888887665555556678888776554444456788887655433334556788776543322334457887654322222234578877543222223445788765433222233457887765432222344578887655433334556788877655444445678888876655555566788888877666666778888888887777778888888888888888888888"
            + "8888888888888888888888777777888888888776666667788888877665555566778888766544444556788876654333334556788765433222334557887654322222345678876543222223455788765433222234567887654432223345678876554333334456788876554344445678888876555555566788888776666666778888888877777778888888888888888888888"
            + "8888888888888888888888777777788888888776666666778888877665555566778888766554445566788876554433334556788765543222345567887654322223345678876543222223456788765432222234567887654332223345678876544333334456788876554444455678888766555545566788888776655566778888888877777778888888888888888888888"
            + "8888888888888888888888877777788888888877666666778888877665555566778888765544444566788876554333334566788755433222334567887654322222345678875543222223456788765432222334567887654332223445678876544333334556788876544443455678888766555555567888888776666666778888888877777778888888888888888888888"
            + "8888888888888888888888777777788888888776666666778888876655555556778888765444445566788876554333344566788765433222345567887554322222345678875543222223456788754432222234567887654332233355678876554333344566788876544444556678888766555555567788888776666666778888888877777778888888888888888888888"
            + "8888888888888888888888777777788888888776666666778888876655555556788888765444434556788876544333334556788765433222344567887654322223345678875543222223456788765432222234567887554332223345678876554333334566788876554444456678888776655555667788888877666666778888888887777778888888888888888888888"
            + "8888888888888888888888777777788888888776655566778888876655554556678888765544444556788876544333334456788765433222334567887654322222345678876543222223456788765432222334567887655432223455678876554433334556788876655444556678888776655555667788888776666666778888888877777778888888888888888888888"
            + "8888888888888888888888777777788888888776666666778888887655555556678888765543444456788876554333334456788765443222334567887654332222345678876543222223455788765432222234567887654332223345578876654333334556788876654444455678888776655555667788888776666667788888888877777788888888888888888888888"
            + "8888888888888888888888777777788888888776666666778888877655555556678888766554444456788876654433334556788765533322334567887654322222344578876543222223455788765432222234557887655432223345678876654433334556788876655444445678888776555555566788888776666666778888888877777778888888888888888888888";

    private boolean roomCell(int x, int y) {
        for (int k = 0; k < map.roomCount(); k++) if (inRoom(k, x, y)) return true;
        return false;
    }

    private void stampLight(int cx, int cy, int set, int dir) {
        for (int j = 0; j < 17; j++) {
            for (int i = 0; i < 17; i++) {
                int x = cx - 8 + i, y = cy - 8 + j;
                if (x < 0 || y < 0 || x >= Dungeon.SIZE || y >= Dungeon.SIZE) continue;
                int v = set < 0 ? CORRIDOR_LIGHT[j * 17 + i] : Character.digit(WALK_LIGHT.charAt((set * 8 + dir) * 289 + j * 17 + i), 16);
                if (v < shade[x][y]) shade[x][y] = (byte) v;
            }
        }
    }

    /**
     * The lighting pass (0x44bdc0): everything round the hero dims to 9; the companion carries a circle of
     * light (radius 8, never brighter than 4). In a room the hero lights the wide 17x17 stamp (0x4807a4, 2 at
     * the middle to 8 at the edge), or while walking the stamp for the step's frame and facing; in a passage
     * a circle of radius 8 brightest 4. The step between a room and a passage blends: a growing circle on
     * coming into a room, a shrinking one on leaving it. Then the flashes of breath and spells. The bottom
     * floor is lit throughout (0x443910).
     */
    private void lightPass(float hx, float hy, float sqx, float sqy) {
        if (map == null) return;
        int x0 = Math.max(0, (int) hx - 24), x1 = Math.min(Dungeon.SIZE - 1, (int) hx + 24);
        int y0 = Math.max(0, (int) hy - 24), y1 = Math.min(Dungeon.SIZE - 1, (int) hy + 24);
        int base = floor == 61 ? 1 : 9;
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) shade[x][y] = (byte) base;
        if (sqx > -50) lightCircle(sqx, sqy, 8, 4);
        // the hero's cell is the one being stepped into; the frame counts the step's eight frames (0x483dfc)
        boolean moving = walking && stepProgress > 0f;
        int frame = moving ? Math.min(7, (int) (stepProgress * 8)) : 0, dir = facing & 7;
        int cellX = moving ? px + Dungeon.DX[dir] : px, cellY = moving ? py + Dungeon.DY[dir] : py;
        boolean behindRoom = roomCell(cellX - Dungeon.DX[dir], cellY - Dungeon.DY[dir]);
        if (roomCell(cellX, cellY)) {
            if (moving && !behindRoom && frame < 7) {
                // coming in from a passage: the circle widens as the step goes on
                lightCircle(hx, hy, 11 - Math.max(0, (6 - frame) / 2), Math.min((8 - frame) / 2, 3) + 2);
            } else if (moving && frame <= 6) {
                stampLight(cellX, cellY, frame <= 2 ? 0 : frame <= 4 ? 1 : 2, dir);
            } else {
                stampLight(cellX, cellY, -1, 0);
            }
        } else if (moving && behindRoom) {
            // leaving a room: the circle narrows as the step goes on
            lightCircle(hx, hy, 11 - (frame - 1) / 2, Math.min(frame / 2, 3) + 2);
        } else {
            lightCircle(hx, hy, 8, 4);
        }
        for (int i = flashes.size() - 1; i >= 0; i--) {
            double[] f = flashes.get(i);
            if (clock >= f[5]) {
                flashes.remove(i);
                continue;
            }
            if (clock >= f[4]) lightCircle((float) f[0], (float) f[1], (int) f[2], (int) f[3]);
        }
    }

    /**
     * A circle of light (0x4530d0): rings from radius r inwards, 0.72 a ring; a ring of radius R lights to
     * round(R) + 11 - r (when round(R) > 1), never brighter than level; each cell keeps its brightest.
     */
    private void lightCircle(float cx, float cy, int r, int level) {
        int lo = Math.max(0, (int) (cx - r - 1)), hi = Math.min(Dungeon.SIZE - 1, (int) (cx + r + 1));
        int top = Math.max(0, (int) (cy - r - 1)), bottom = Math.min(Dungeon.SIZE - 1, (int) (cy + r + 1));
        for (int x = lo; x <= hi; x++) {
            for (int y = top; y <= bottom; y++) {
                float d = (float) Math.hypot(x - cx, y - cy);
                if (d > r) continue;
                // the smallest ring that still reaches the cell sets its shade
                float ring = r;
                while (ring - 0.72f >= d && ring - 0.72f > 0.3f) ring -= 0.72f;
                int v = Math.round(ring);
                if (v > 1) v += 11 - r;
                if (v < level) v = level;
                if (v < shade[x][y]) shade[x][y] = (byte) v;
            }
        }
    }

    /** A light that shows for a while: at (x, y), radius r, brightest level, from when to when. */
    private void flash(float x, float y, int r, int level, long from, long until) {
        flashes.add(new double[]{x, y, r, level, from, until});
    }

    /**
     * The light a spell's pictures throw (0x44dd50): from the first frame a light of radius 10 at the target, and
     * brighter, larger ones added as it plays (frame 1; 5 for a spread of five or more; 9, 11 and 12 for thirteen),
     * all lasting until the blow is worked out.
     */
    private void spellLight(int tx, int ty, int cells, long t0, long until) {
        flash(tx, ty, 10, 3, t0, until);
        flash(tx, ty, 11, 2, t0 + FRAME_MS, until);
        if (cells >= 5) flash(tx, ty, 12, 1, t0 + 5 * FRAME_MS, until);
        if (cells >= 13) {
            flash(tx, ty, 13, 1, t0 + 9 * FRAME_MS, until);
            flash(tx, ty, 14, 0, t0 + 11 * FRAME_MS, until);
        }
    }

    // ----- the scholar's words (0x430ed0) and blank paper renamed with one (0x430f60) -----

    /** Seed of this adventure's words (player +0x110, 0x48b780). */
    private int wordSeed;
    /** The thing waiting for the name the keyboard brings back. */
    private Item.Thing renaming;
    private long codeHoldAt = -1;
    private boolean codeAsked;

    /**
     * The original's leftover codes (0x40a391, compared after its own upper-casing of a to z, 0x4455c0): FON, TON,
     * AON and WON open the fighter, thief, archer and wizard, FTAWON all four, and B20 makes the last depth and
     * the companion's points 20 with its rows emptied. The original says nothing either way; here each says what it did,
     * and there are more of our own (`ownCode`).
     */
    public void enterCode(String text) {
        StringBuilder up = new StringBuilder();
        for (char c : text.toCharArray()) up.append(c >= 'a' && c <= 'z' ? (char) (c - 32) : c);
        String code = up.toString();
        int open = code.equals("FON") ? 2 : code.equals("TON") ? 4 : code.equals("AON") ? 8 : code.equals("WON") ? 0x10
                : code.equals("FTAWON") ? 0x1e : 0;
        String said;
        if (open != 0) {
            unlocked |= open;
            said = codeLine(CODE_CLASSES);
        } else {
            int cut = 0;
            while (cut < code.length() && code.charAt(cut) >= 'A' && code.charAt(cut) <= 'Z') cut++;
            int n = 0;
            for (int i = cut; i < code.length(); i++) {
                char c = code.charAt(i);
                if (c < '0' || c > '9' || i - cut > 2) n = -1;
                if (n >= 0) n = 10 * n + c - '0';
            }
            said = ownCode(code.substring(0, cut), cut == code.length() ? -1 : n);
        }
        if (said == null) {
            sound("menu_back");
            say(codeLine(CODE_UNKNOWN));
            return;
        }
        sound("menu");
        if (!said.isEmpty()) say(said);
        saveMeta();
        if (state == DUNGEON) save();
    }

    /** Never hurt and never hungry or tired: on until the code is given again, for this hero, and kept with it. */
    private boolean neverHurt, neverTired;
    /** A code given in the dungeon, waiting for its moment. */
    private String codeDue;

    private static final int CODE_UNKNOWN = 0, CODE_CLASSES = 1, CODE_POINTS = 2, CODE_DUNGEON = 3, CODE_PREP = 4, CODE_GOD = 5, CODE_GOD_OFF = 6,
            CODE_FULL = 7, CODE_FULL_OFF = 8, CODE_HEAL = 9, CODE_LEVEL = 10, CODE_MATE_GONE = 11, CODE_MATE_LEVEL = 12, CODE_MAP = 13, CODE_KILL = 14,
            CODE_BREAD = 15, CODE_PACK_FULL = 16, CODE_GEAR = 17, CODE_NO_GEAR = 18, CODE_GOLD = 19, CODE_REVIVED = 20, CODE_MATE_HERE = 21, CODE_DROP = 22, CODE_NO_ROOM = 23, CODE_BOTTOM = 24, CODE_LOVE = 25, CODE_SKILL = 26,
            CODE_SKILL_OFF = 27;

    /** For the tests: no code is waiting; and which of the two lasting ones are on. */
    public boolean codeDone() { return codeDue == null; }
    public int codesOn() { return (neverHurt ? 1 : 0) + (neverTired ? 2 : 0); }

    private void mateWell() {
        squire.hp = squire.maxHp;
        mate.ch = 100;
        mate.flags = 0;
        mate.timer = 0;
        mateHeldBy = null;
    }

    private String codeLine(int i, Object... with) { return String.format(Lang.CODE_LINES[i][lang], with); }

    private void askCode() {
        codeAsked = true;
        p.askText(Lang.get(lang, Lang.CODE_ASK), "", 16);
    }

    /**
     * Codes the original does not have. `n` is the number behind the word, -1 for none. Null when there is no such
     * code, else what to say, "" when what happened has said it already.
     */
    private String ownCode(String word, int n) {
        boolean bare = n == -1, inside = state == DUNGEON;
        if (word.equals("B") && n >= 0 && n <= 99) {
            // only before setting out: the rows are what the companion's numbers are worked out from
            if (inside) return codeLine(CODE_PREP);
            matePool = matePoolFull = n;
            mate.b0 = mate.b1 = mate.b2 = 0;
            return codeLine(CODE_POINTS, n);
        }
        if (word.equals("GOD") && bare) {
            neverHurt = !neverHurt;
            return codeLine(neverHurt ? CODE_GOD : CODE_GOD_OFF);
        }
        if (word.equals("FULL") && bare) {
            neverTired = !neverTired;
            if (neverTired && inside) hng = 1000;
            if (neverTired && inside) ch = mate.ch = 100;
            return codeLine(neverTired ? CODE_FULL : CODE_FULL_OFF);
        }
        boolean numbered = word.equals("LV") && n >= 2 && n <= MAX_LEVEL || word.equals("PET") && n >= 2 && n <= Companion.MAX_LEVEL
                || word.equals("GO") && n >= 1 && n <= 61;
        boolean plain = bare && (word.equals("HEAL") || word.equals("MAP") || word.equals("KNOW") || word.equals("KILL")
                || word.equals("BREAD") || word.equals("UP") || word.equals("REVIVE") || word.equals("DROP") || word.equals("LOVE") || word.equals("SKILL") || word.equals("GEAR") || word.equals("GOLD"));
        if (!numbered && !plain) return null;
        if (!inside) return codeLine(CODE_DUNGEON);
        switch (word) {
            case "UP":
                n = Math.min(MAX_LEVEL, level + 1);
                // as LV with the next level
            case "LV":
                while (level < n) {
                    exp = Math.max(exp, EXP_FOR[level]);
                    levelUp();
                }
                return codeLine(CODE_LEVEL, level);
            case "PET":
                if (!squireAlive()) return codeLine(CODE_MATE_GONE);
                if (mate.level < n) {
                    mate.exp = Math.max(mate.exp, EXP_FOR[n - 1]);
                    mateGrows();
                }
                return codeLine(CODE_MATE_LEVEL, mate.level);
            case "GO":
                stopWalking();
                heldBy = mateHeldBy = null;
                goToFloor(n);
                sound("descend");
                return floorName();
            case "HEAL":
                heroHp = heroMaxHp;
                ch = 100;
                hng = 1000;
                status = ST_NORMAL;
                statusTimer = 0;
                legTrap = false;
                if (squireAlive()) mateWell();
                return codeLine(CODE_HEAL);
            case "REVIVE":
                if (squireAlive()) return codeLine(CODE_MATE_HERE);
                for (int d = 0; d < 8; d++) {
                    int x = px + Dungeon.DX[d], y = py + Dungeon.DY[d];
                    if (!freeFor(null, x, y)) continue;
                    standMate(x, y, mate.maxHp);
                    mateWell();
                    holyLight(x, y);
                    holyFadesAt = -1;
                    return codeLine(CODE_REVIVED);
                }
                return codeLine(CODE_NO_ROOM);
            case "DROP": {
                // what lies in the shop is the keeper's
                if (floor >= SHOP) return codeLine(CODE_DUNGEON);
                // three pieces as this floor would give them, on the tiles around the hero
                int laid = 0;
                for (int d = 0; d < 8 && laid < 3; d++) {
                    int x = px + Dungeon.DX[d], y = py + Dungeon.DY[d];
                    if (!map.walkable(x, y) || itemAt(x, y)) continue;
                    Item.Thing t = null;
                    for (int tries = 0; tries < 500 && (t == null || !t.kind.equipment() || t.cursed); tries++) t = items.roll(rnd, floor, luckNow());
                    if (t == null || !t.kind.equipment() || t.cursed) break;
                    lying.add(t);
                    lyingAt.add(new int[]{x, y});
                    laid++;
                }
                return codeLine(laid > 0 ? CODE_DROP : CODE_NO_ROOM, laid);
            }
            case "LOVE":
                if (!squireAlive()) return codeLine(CODE_MATE_GONE);
                mate.loyalty = 1000;
                return codeLine(CODE_LOVE);
            case "SKILL":
                // the order "special ability", which only an archer can give otherwise, and "on its own" again
                mate.order = mate.order == 2 ? -1 : 2;
                return codeLine(mate.order == 2 ? CODE_SKILL : CODE_SKILL_OFF);
            case "MAP":
                for (int x = 0; x < Dungeon.SIZE; x++) {
                    for (int y = 0; y < Dungeon.SIZE; y++) {
                        if (map.hasTile(x, y)) seen[x][y] = true;
                        trapHidden[x][y] = false;
                    }
                }
                detectMonsters = detectItems = detectFood = showMap = true;
                return codeLine(CODE_MAP);
            case "KNOW":
                for (Item.Thing t : pack) identify(t);
                return Lang.get(lang, Lang.ALL_KNOWN);
            case "KILL":
                // not the King Dragon, as with the scroll that does the like (0x43e9d2)
                for (Monster m : new ArrayList<>(monsters)) if (m.dyingAt < 0 && m.kind.number != 0x2b) hurtMonster(m, m.hp);
                return codeLine(CODE_KILL);
            case "BREAD": {
                if (pack.size() >= PACK_SIZE) return codeLine(CODE_PACK_FULL);
                Item.Thing bread = new Item.Thing(items.get(Item.BREAD));
                bread.count = 5;
                identify(bread);
                pack.add(bread);
                return codeLine(CODE_BREAD);
            }
            case "GEAR": {
                boolean any = false;
                for (Item.Thing t : new Item.Thing[]{weapon, armour, shield}) {
                    if (t == null) continue;
                    any = true;
                    t.plus = Math.min(99, t.plus + 5);
                    t.durability = 100;
                    t.cursed = false;
                }
                return codeLine(any ? CODE_GEAR : CODE_NO_GEAR);
            }
            default:
                gold = Math.min(99999, gold + 10000);
                return codeLine(CODE_GOLD);
        }
    }

    /**
     * The word that turns blank paper into scroll 124 + k (0x430ed0): four syllables, each the first sound of one of
     * the 33 made-up scroll names, chosen by stepping seed + 1 by x289 for every syllable of words 0..k; then the
     * suffix the made-up names have.
     */
    private String secretWord(int k) {
        long v = (wordSeed + 1L) & 0xffffffffL;
        StringBuilder word = new StringBuilder();
        for (int w = 0; w <= k; w++) {
            word.setLength(0);
            for (int i = 0; i < 4; i++) {
                v = (v * 289) & 0xffffffffL;
                String look = items.scrollLooks.get((int) (v % 33) % items.scrollLooks.size())[lang];
                if (lang == 0) {
                    String part = look.substring(0, Math.min(2, look.length())).toLowerCase();
                    word.append(i == 0 ? Character.toUpperCase(part.charAt(0)) + part.substring(1) : part);
                } else {
                    word.append(look.charAt(0));
                }
            }
        }
        return word + (lang == 0 ? " Scroll" : lang == 1 ? "の巻き物" : "的卷軸");
    }

    private static String plain(String s) {
        return s.replaceAll("[\\s　]", "").toLowerCase();
    }

    /** Blank paper given one of this adventure's words becomes that scroll (0x430f60: "written on the blank scroll"). */
    private void writeOnBlank(Item.Thing t) {
        if (t.kind.id != 109) return;
        for (int k = 0; k < 6; k++) {
            String full = plain(secretWord(k)), bare = full.replace("scroll", "").replace("の巻き物", "").replace("的卷軸", "");
            String given = plain(t.alias);
            if (!given.equals(full) && !given.equals(bare)) continue;
            Item.Thing made = new Item.Thing(items.get(124 + k));
            made.count = t.count;
            kindKnown[made.kind.id] = true;
            pack.set(pack.indexOf(t), made);
            sound("menu_start");
            say(String.format(Lang.get(lang, Lang.BLANK_BECOMES), made.kind.name[lang]));
            return;
        }
    }

    /** Test hooks: this adventure's k-th word, and naming a pack item as the keyboard would. */
    public String wordFor(int k) { return secretWord(k); }
    public void nameItem(Item.Thing t, String name) {
        renaming = t;
        textEntered(name);
    }

    /**
     * A special attack at an adventurer beside it (0x435030 with an adventurer as the victim), other than the
     * breath and the spells, which specialAttack aims at it as at anyone: the Vampire lowers its maximum HP. The
     * rest (poison, sickness, hold, freezing, gaze, drains) change numbers adventurers do not have here, so they miss.
     */
    private void adventurerSpecial(Monster m) {
        if ((m.ability & 0x10000) != 0 && npc.maxHp >= 4 * npcLevel && npc.hp >= 10 && rr(0, 100) <= 70 && !m.recharging) {
            rr(1, 3);
            int d = rr(3, 6);
            npc.maxHp = Math.max(1, npc.maxHp - d);
            m.recharging = true;
            hurtNpc(d);
            return;
        }
        soundWhen("miss", at());
    }

    /** Harm to the adventurer on the floor; one that falls this way is not held against the hero. */
    private void hurtNpc(int d) {
        landed = true;
        npc.barHp = clock < npc.barUntil ? npc.barHp : npc.hp;
        npc.barUntil = at();
        npc.hp -= d;
        pop(npc.x, npc.y, d, false, true, at());
        npc.hurtAt = at();
        if (npc.hp > 0) return;
        npc.dyingAt = at();
        soundWhen(npcType == FEI ? "cry_fei" : "cry", at() + REACT_MS);
        long was = landing;
        Scene before = scene();
        landing = npc.dyingAt + DIE_MS;
        npcFalls();
        unveil(before, landing);
        landing = was;
        // an escort lost on the way is held against the hero a little
        if (npcEscort) people[npcType].liking -= people[npcType].liking / 3;
        npcEscort = false;
    }
}
