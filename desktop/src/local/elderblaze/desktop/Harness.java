package local.elderblaze.desktop;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

import local.elderblaze.core.Companion;
import local.elderblaze.core.Dungeon;
import local.elderblaze.core.Game;
import local.elderblaze.core.Lang;
import local.elderblaze.core.Item;
import local.elderblaze.core.Monster;
import local.elderblaze.core.Platform;

/**
 * Runs the game core on a computer without Android and saves frames as PNG,
 * so drawing and movement can be checked without a phone.
 *
 * Usage: Harness <assets folder> <output folder>
 */
public class Harness implements Platform {
    private final File assets;
    private final Map<String, BufferedImage> images = new HashMap<>();
    /** HARNESS_ZOOM=3 draws the frames as large as a phone does, to judge the lettering by. */
    private static final int ZOOM = System.getenv("HARNESS_ZOOM") == null ? 1 : Integer.parseInt(System.getenv("HARNESS_ZOOM"));
    private BufferedImage frame = new BufferedImage(Game.W * ZOOM, Game.H * ZOOM, BufferedImage.TYPE_INT_ARGB);
    private Graphics2D g = zoomed(frame);

    private static Graphics2D zoomed(BufferedImage b) {
        Graphics2D g = b.createGraphics();
        g.scale(ZOOM, ZOOM);
        return g;
    }

    String music;
    boolean quit;

    Harness(File assets) { this.assets = assets; }

    private BufferedImage image(String name) {
        return images.computeIfAbsent(name, n -> {
            try {
                return ImageIO.read(new File(assets, "img/" + n + ".png"));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    private int shade = 1;

    @Override public void setShade(int level) { shade = level == GHOST ? GHOST : Math.max(0, Math.min(15, level)); }

    /** A darkened copy of a picture, made once per level (the device does this with a colour filter). */
    private BufferedImage shaded(String name) {
        if (shade == 1) return image(name);
        BufferedImage src = image(name);
        return images.computeIfAbsent(name + "#" + shade, n -> {
            boolean ghost = shade == GHOST;
            float k = ghost ? 0 : SHADE_SCALE[shade], o = ghost ? GHOST_GREY : SHADE_OFFSET[shade];
            java.awt.image.RescaleOp op = new java.awt.image.RescaleOp(new float[]{k, k, k, ghost ? 0.5f : 1f}, new float[]{o, o, o, 0}, null);
            BufferedImage argb = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
            argb.getGraphics().drawImage(src, 0, 0, null);
            return op.filter(argb, null);
        });
    }

    @Override public void drawImage(String name, int sx, int sy, int sw, int sh, int dx, int dy, int dw, int dh) {
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, name.startsWith("stick_")
                ? java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR : java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(shaded(name), dx, dy, dx + dw, dy + dh, sx, sy, sx + sw, sy + sh, null);
    }

    private java.awt.Shape oldClip;

    @Override public void clip(int x, int y, int w, int h) {
        oldClip = g.getClip();
        g.clipRect(x, y, w, h);
    }

    @Override public void unclip() { g.setClip(oldClip); }

    @Override public void fillRect(int x, int y, int w, int h, int argb) {
        g.setColor(new Color(argb, true));
        g.fillRect(x, y, w, h);
    }

    @Override public void drawText(String text, int x, int y, int size, int argb) {
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, size));
        g.setColor(new Color(argb, true));
        g.drawString(text, x, y);
    }

    @Override public int textWidth(String text, int size) {
        return g.getFontMetrics(new Font(Font.SANS_SERIF, Font.PLAIN, size)).stringWidth(text);
    }

    @Override public List<String> readLines(String assetPath) {
        try {
            return Files.readAllLines(new File(assets, assetPath).toPath(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** Whether this run lets the game see the CD tracks (off unless a check turns it on). */
    boolean cdTracks;
    /** Tracks a check pretends the build carries, so the CD question can be tried without the files. */
    final java.util.Set<String> fakeAssets = new java.util.HashSet<>();

    @Override public boolean playMusic(String assetPath) {
        if (assetPath != null && !fakeAssets.contains(assetPath) && !new File(assets, assetPath).isFile())
            throw new RuntimeException("missing music file " + assetPath);
        music = assetPath;
        return true;
    }

    @Override public boolean hasAsset(String assetPath) {
        return cdTracks && (fakeAssets.contains(assetPath) || new File(assets, assetPath).isFile());
    }

    final java.util.List<String> sounds = new java.util.ArrayList<>();

    @Override public void playSound(String name) {
        if (!new File(assets, "audio/se/" + name + ".wav").isFile())
            throw new RuntimeException("missing sound file " + name);
        sounds.add(name);
    }

    String saved;

    String meta;
    /** Other stored pieces; slot 1's two live in the fields the checks look at. */
    final java.util.Map<String, String> stored = new java.util.HashMap<>();
    String asked;
    float volume = 1f;

    @Override public void store(String key, String data) {
        if (key.equals("meta1")) meta = data;
        else if (key.equals("game1")) saved = data;
        else if (data == null) stored.remove(key);
        else stored.put(key, data);
    }

    @Override public String fetch(String key) {
        return key.equals("meta1") ? meta : key.equals("game1") ? saved : stored.get(key);
    }

    @Override public void askText(String title, String initial, int maxLength) { asked = title; }

    @Override public void setSoundVolume(float v) { volume = v; }

    final List<String> unloaded = new java.util.ArrayList<>();
    @Override public void unloadImage(String name) {
        unloaded.add(name);
        images.remove(name);
    }
    @Override public void quit() { quit = true; }

    void save(Game game, File out, String name) throws Exception {
        game.render();
        ImageIO.write(frame, "png", new File(out, name));
    }

    /** A direction in which two steps in a row are possible from a cell, or -1. */
    private static int twoOpenSteps(Dungeon d, int x, int y) {
        for (int k = 0; k < 8; k++) {
            if (d.canStep(x, y, k) && d.canStep(x + Dungeon.DX[k], y + Dungeon.DY[k], k)) return k;
        }
        return -1;
    }

    /** Cells reached from the start by straight steps, and all walkable cells. */
    static int[] reach(Dungeon d) {
        int tiles = 0, reached = 0;
        boolean[][] seen = new boolean[Dungeon.SIZE][Dungeon.SIZE];
        java.util.ArrayDeque<int[]> todo = new java.util.ArrayDeque<>();
        todo.add(new int[]{d.startX, d.startY});
        seen[d.startX][d.startY] = true;
        while (!todo.isEmpty()) {
            int[] c = todo.poll();
            reached++;
            for (int k = 1; k < 8; k += 2) {
                int nx = c[0] + Dungeon.DX[k], ny = c[1] + Dungeon.DY[k];
                if (d.walkable(nx, ny) && !seen[nx][ny]) {
                    seen[nx][ny] = true;
                    todo.add(new int[]{nx, ny});
                }
            }
        }
        for (int x = 0; x < Dungeon.SIZE; x++)
            for (int y = 0; y < Dungeon.SIZE; y++) if (d.walkable(x, y)) tiles++;
        return new int[]{reached, tiles};
    }

    static int fixturesIn(Dungeon d, int[] r) {
        int n = 0;
        for (int x = r[0]; x < r[0] + r[2]; x++)
            for (int y = r[1]; y < r[1] + r[3]; y++)
                if (d.decor[x][y] >= Dungeon.FIXTURE_FIRST && d.decor[x][y] < Dungeon.FIXTURE_FIRST + 8) n++;
        return n;
    }

    static boolean inside(int[] r, int x, int y) { return x >= r[0] && y >= r[1] && x < r[0] + r[2] && y < r[1] + r[3]; }

    /** The temple, the shop and the bottom floor are built by their own branches of the generator. */
    static void layoutChecks() {
        int templeBad = 0, shopBad = 0, sideBySide = 0, stacked = 0, signs = 0, kingBad = 0;
        for (long seed = 1; seed <= 200; seed++) {
            Dungeon t = new Dungeon(seed, Dungeon.TEMPLE_LAYOUT);
            t.setGems(0x1e);
            int[] tr = reach(t);
            boolean ok = tr[0] == tr[1] && t.roomCount() == 5 && inside(t.room(4), t.startX, t.startY) && inside(t.room(4), t.exitX, t.exitY);
            // the five fixed passages: 0-1 along row 4, 1-3 down column 14, 2-0 up column 4, 3-2 along row 14, 3-hall down column 14
            ok &= t.walkable(10, 4) && t.walkable(14, 9) && t.walkable(4, 9) && t.walkable(9, 14) && t.walkable(14, 20);
            for (int i = 0; i < 4; i++) ok &= fixturesIn(t, t.room(i)) == 2;
            ok &= fixturesIn(t, t.room(4)) == 0;
            for (int i = 0; i < 4; i++) ok &= t.walkable(t.gemX[i], t.gemY[i] + 1);
            if (!ok) templeBad++;
            Dungeon s = new Dungeon(seed, Dungeon.SHOP_LAYOUT);
            int[] a = s.room(0), b = s.room(1), home = s.room(1 - s.shopRoom);
            if (b[0] >= 30) sideBySide++;
            else if (b[1] >= 30) stacked++;
            boolean sok = s.roomCount() == 2 && a[2] <= 24 && a[3] <= 24 && b[2] <= 24 && b[3] <= 24
                    && fixturesIn(s, s.room(s.shopRoom)) == 4 && fixturesIn(s, home) == 0
                    && inside(home, s.startX, s.startY) && inside(home, s.exitX, s.exitY) && s.shopCarpet().size() == 9;
            boolean sign = false;
            for (int x = home[0]; x < home[0] + home[2]; x++)
                for (int y = home[1]; y < home[1] + home[3]; y++) sign |= s.decor[x][y] == Dungeon.SIGN;
            if (sign) signs++;
            if (!sok || s.path(s.startX, s.startY, s.exitX, s.exitY).isEmpty()) shopBad++;
            Dungeon k = new Dungeon(seed, Dungeon.TWO_ROOMS);
            int[] kr = reach(k);
            if (k.roomCount() != 2 || k.exitX != -1 || kr[0] != kr[1]) kingBad++;
        }
        check(templeBad == 0, "the temple: its fixed plan joined by the five fixed passages, two lamps in each gem room, hero and stairs in the hall ("
                + templeBad + " of 200 wrong)");
        check(shopBad == 0 && sideBySide > 40 && stacked > 40 && signs == 200,
                "the shop: two rooms of at most 24, side by side " + sideBySide + " times and stacked " + stacked
                        + ", four lamps, nine carpet cells, a sign in the hero's room " + signs + " times (" + shopBad + " of 200 wrong)");
        check(kingBad == 0, "the bottom floor: two rooms, no stairs, one piece (" + kingBad + " of 200 wrong)");
    }


    /** A walkable cell of a region nearest its middle, away from the hero, or null. */
    static int[] cellOf(Game g, int region) {
        Dungeon d = g.dungeon();
        int[] best = null;
        int bestD = 1 << 30, sx = 0, sy = 0, n = 0;
        for (int x = 0; x < Dungeon.SIZE; x++)
            for (int y = 0; y < Dungeon.SIZE; y++)
                if (d.region(x, y) == region && d.walkable(x, y)) { sx += x; sy += y; n++; }
        if (n == 0) return null;
        sx /= n;
        sy /= n;
        for (int x = 0; x < Dungeon.SIZE; x++) {
            for (int y = 0; y < Dungeon.SIZE; y++) {
                if (d.region(x, y) != region || !d.walkable(x, y) || (x == g.playerX() && y == g.playerY())) continue;
                if (Math.max(Math.abs(x - g.playerX()), Math.abs(y - g.playerY())) < 3) continue;
                int dd = Math.abs(x - sx) + Math.abs(y - sy);
                if (dd < bestD) { bestD = dd; best = new int[]{x, y}; }
            }
        }
        return best;
    }

    /** Monsters go by the original's route builder: waypoints at passage mouths and room middles; wandering; fleeing. */
    static void routeChecks(String[] args) {
        int fromRoom = 0, roomTries = 0, fromPassage = 0, passageTries = 0, wandered = 0, ignored = 0, fled = 0, fleeTries = 0;
        Monster.Table table = new Monster.Table(new Harness(new File(args[0])));
        // a plain walker: no flutter, no flight, no item hunt, no random first move, no disguise, never rooted
        int walker = -1;
        for (Monster.Kind k : table.kinds.values()) {
            if ((k.flags & 0x400200a0) != 0 || (k.flags & 0x1000000) != 0 || (k.move & 0x1c4) != 0) continue;
            if (walker < 0 || k.number < walker) walker = k.number;
        }
        for (long seed = 1; seed <= 20; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.clearMonsters();
            Dungeon d = g.dungeon();
            int heroRegion = d.region(g.playerX(), g.playerY());
            // a monster in another room heads for the mouth of one of that room's passages
            for (int r = 0; r < d.roomCount(); r++) {
                if (100 + r == heroRegion) continue;
                int[] c = cellOf(g, 100 + r);
                if (c == null) continue;
                Monster m = g.putMonster(walker, c[0], c[1]);
                m.asleep = false;
                passTurns(g, 1);
                roomTries++;
                int wr = d.region(m.wayX, m.wayY);
                if (wr >= 0 && wr < 100 && (d.roomPassages(r) >> wr & 1) != 0) fromRoom++;
                g.clearMonsters();
                break;
            }
            // a monster in a passage that does not touch the hero's region heads for the middle of a room
            for (int p = 0; p < d.passageCount(); p++) {
                if (heroRegion >= 100 && (d.passageRooms(p) >> (heroRegion - 100) & 1) != 0) continue;
                if (heroRegion >= 0 && heroRegion < 100 && (d.passageLinks(p) >> heroRegion & 1) != 0) continue;
                int[] c = cellOf(g, p);
                if (c == null) continue;
                Monster m = g.putMonster(walker, c[0], c[1]);
                m.asleep = false;
                passTurns(g, 1);
                passageTries++;
                boolean middle = false;
                for (int r = 0; r < d.roomCount(); r++) {
                    int[] rm = d.room(r);
                    if (m.wayX == rm[2] / 2 + rm[0] && m.wayY == rm[3] / 2 + rm[1]) middle = true;
                }
                if (middle || (m.wayX == g.playerX() && m.wayY == g.playerY())) fromPassage++;
                g.clearMonsters();
                break;
            }
            // an invisible hero is lost: monsters wander from room to room instead
            int far = -1;
            for (int r = 0; r < d.roomCount() && far < 0; r++) if (100 + r != heroRegion) far = r;
            if (far >= 0) {
                int[] c = cellOf(g, 100 + far);
                if (c != null) {
                    Monster m = g.putMonster(walker, c[0], c[1]);
                    m.asleep = false;
                    g.goInvisible(60);
                    int sx = m.x, sy = m.y;
                    boolean sought = false;
                    for (int t = 0; t < 20 && g.inDungeon(); t++) {
                        passTurns(g, 1);
                        sought |= m.targetX == g.playerX() && m.targetY == g.playerY();
                    }
                    if (m.x != sx || m.y != sy) wandered++;
                    if (!sought) ignored++;
                    g.clearMonsters();
                }
            }
        }
        // a monster that keeps away (movement word 0x4, the Emu) gets farther from the hero
        int keeper = -1;
        for (Monster.Kind k : table.kinds.values()) if ((k.move & 0x4) != 0 && (k.flags & 0x80) == 0 && (keeper < 0 || k.number < keeper)) keeper = k.number;
        for (long seed = 1; seed <= 10 && keeper >= 0; seed++) {
            Game g = arena(args, seed, keeper, 2, null);
            if (g == null) continue;
            fleeTries++;
            Monster m = g.monsters().get(0);
            m.asleep = false;
            int before = Math.max(Math.abs(m.x - g.playerX()), Math.abs(m.y - g.playerY()));
            int most = before;
            for (int t = 0; t < 10 && g.inDungeon(); t++) {
                passTurns(g, 1);
                most = Math.max(most, Math.max(Math.abs(m.x - g.playerX()), Math.abs(m.y - g.playerY())));
            }
            if (most > before + 2) fled++;
        }
        // the shopkeeper shuffles along behind his counter (0x4287f1)
        int behind = 0, shops = 0, shuffled = 0;
        for (long seed = 1; seed <= 6; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.goToFloor(5);
            downStairs(g);
            if (g.floor() != Game.SHOP || g.adventurer() == null) continue;
            shops++;
            int col = g.dungeon().room(g.dungeon().shopRoom)[0] + 1;
            Monster k = g.adventurer();
            boolean stayed = true;
            int ky = k.y;
            for (int t = 0; t < 40 && g.inDungeon(); t++) {
                passTurns(g, 1);
                stayed &= k.x == col;
                if (k.y != ky) shuffled++;
                ky = k.y;
            }
            if (stayed) behind++;
        }
        check(shops >= 4 && behind == shops && shuffled > shops, "the shopkeeper shuffles along behind his counter and never leaves it: "
                + behind + " of " + shops + " shops, " + shuffled + " moves");
        // an ordinary fight shows no lines (the original formats them, 0x402cdd..0x404545, but never shows them):
        // the rising numbers say it all
        int talky = 0, fights = 0;
        for (long seed = 1; seed <= 6; seed++) {
            Game g = arena(args, seed, walker, 1, null);
            if (g == null) continue;
            fights++;
            Monster m = g.monsters().get(0);
            m.asleep = false;
            for (int t = 0; t < 30 && g.inDungeon() && m.dyingAt < 0; t++) {
                g.setHp(g.heroMaxHp());
                settle(g);
                g.walkTo(m.x, m.y);
                for (int i = 0; i < 30; i++) g.tick(16);
                String said = String.valueOf(g.lastMessage());
                if (said.contains("You hit") || said.contains("You miss") || said.contains("hits you") || said.contains("misses you")
                        || said.contains("You defeated")) talky++;
            }
        }
        check(fights >= 4 && talky == 0, "an ordinary fight puts no lines up, only the numbers: " + talky + " lines in " + fights + " fights");
        check(roomTries >= 15 && fromRoom == roomTries, "a monster (kind " + walker + ") in another room makes for the mouth of one of its passages: " + fromRoom + " of " + roomTries);
        check(passageTries >= 10 && fromPassage == passageTries, "a monster in a passage makes for the middle of a room on the way: " + fromPassage + " of " + passageTries);
        check(wandered >= 15 && ignored >= 15, "with the hero invisible, monsters wander without seeking him: moved in " + wandered + ", never sought him in " + ignored + " of 20");
        check(fleeTries >= 8 && fled >= fleeTries * 2 / 3, "a monster that keeps away (kind " + keeper + ") gets farther from the hero: " + fled + " of " + fleeTries);
    }

    /** A cell beside the companion that is not beside the hero, or null. */
    static int[] besideMateOnly(Game g) {
        Monster s = g.squire();
        if (s == null) return null;
        for (int d = 0; d < 8; d++) {
            int x = s.x + Dungeon.DX[d], y = s.y + Dungeon.DY[d];
            if (!g.dungeon().walkable(x, y) || (x == g.playerX() && y == g.playerY())) continue;
            if (Math.max(Math.abs(x - g.playerX()), Math.abs(y - g.playerY())) <= 1) continue;
            boolean taken = false;
            for (Monster m : g.monsters()) taken |= m.x == x && m.y == y;
            if (!taken) return new int[]{x, y};
        }
        return null;
    }

    /** A flytrap holds the companion, the hero can take its place; a Wraith drains the companion's level. */
    static void mateHoldChecks(String[] args) {
        int shared = 0;
        int held = 0, tries = 0, standIn = 0, drained = 0, drainTries = 0;
        for (long seed = 1; seed <= 10; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.addExp(400);
            g.clearMonsters();
            int[] c = besideMateOnly(g);
            if (c == null) continue;
            tries++;
            Monster trap = g.putMonster(5, c[0], c[1]);
            trap.asleep = false;
            for (int t = 0; t < 80 && !g.mateHeld() && g.inDungeon() && g.squireAlive(); t++) {
                g.setHp(g.heroMaxHp());
                g.squire().hp = g.squire().maxHp;
                passTurns(g, 1);
            }
            if (!g.mateHeld()) continue;
            held++;
            // the companion cannot leave it; the hero walks into it and is held instead
            int sx = g.squire().x, sy = g.squire().y;
            passTurns(g, 2);
            boolean stayed = g.squire() != null && g.squire().x == sx && g.squire().y == sy;
            if (Math.max(Math.abs(sx - g.playerX()), Math.abs(sy - g.playerY())) == 1) {
                settleReady(g);
                int way = -1;
                for (int d = 0; d < 8; d++) if (g.playerX() + Dungeon.DX[d] == sx && g.playerY() + Dungeon.DY[d] == sy) way = d;
                g.setPad(way);
                // let go once they have changed places: freed, the hero would walk on
                for (int i = 0; i < 16 && (g.playerX() != sx || g.playerY() != sy); i++) g.tick(16);
                g.setPad(-1);
                for (int i = 0; i < 30; i++) g.tick(16);
                settleReady(g);
                boolean told = false;
                for (String line : g.recentMessages()) told |= line.contains("stand-in");
                // (the hero may be let go again at once if the companion's blow then kills the flytrap)
                if (stayed && told && g.playerX() == sx && g.playerY() == sy && !g.mateHeld()) standIn++;
                // held in turn, the hero changes places with nobody: each try leaves them on tiles of their own
                for (int t = 0; t < 6 && g.inDungeon() && g.squireAlive(); t++) {
                    int back = -1;
                    for (int d = 0; d < 8; d++) if (g.playerX() + Dungeon.DX[d] == g.squire().x && g.playerY() + Dungeon.DY[d] == g.squire().y) back = d;
                    if (back < 0) break;
                    g.setPad(back);
                    for (int i = 0; i < 4; i++) g.tick(16);
                    g.setPad(-1);
                    settleReady(g);
                    if (g.playerX() == g.squire().x && g.playerY() == g.squire().y) shared++;
                }
            } else if (stayed) {
                standIn++;   // not beside the hero: the swap cannot be tried, the hold itself held
            }
        }
        for (long seed = 1; seed <= 10; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.addExp(400);
            g.clearMonsters();
            if (g.squire() == null) continue;
            g.mate().level = 8;
            int[] c = besideMateOnly(g);
            if (c == null) continue;
            drainTries++;
            Monster w = g.putMonster(22, c[0], c[1]);
            w.asleep = false;
            for (int t = 0; t < 200 && g.mate().level == 8 && g.inDungeon() && g.squireAlive() && w.dyingAt < 0; t++) {
                w.hp = 9999;   // it must live long enough to try
                g.setHp(g.heroMaxHp());
                g.squire().hp = g.squire().maxHp;
                passTurns(g, 1);
            }
            if (g.mate().level == 7) drained++;
        }
        check(tries >= 6 && held >= tries / 2 && standIn >= held * 8 / 10, "a flytrap holds the companion, which stays put; the hero walking into it becomes the stand-in: held "
                + held + " of " + tries + ", " + standIn + " right");
        check(shared == 0, "the hero and the companion never stand on one tile about a flytrap: " + shared);
        check(drainTries >= 6 && drained >= drainTries / 3, "a Wraith drains the companion a level: " + drained + " of " + drainTries);
    }

    /** Monster conditions share one timer (0x426431, 0x4259a0, 0x426192). */
    /**
     * A game with no monsters and an adventurer of a type standing far from the hero, with a monster of a kind
     * dist cells east of it in the same row and the cells between clear; null if no such row is found.
     */
    private static Game rangedSetup(String[] args, long seed, int kind, int dist, Harness[] platform) {
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, seed);
        g.tap(320, 245);
        g.clearMonsters();
        if (platform != null) platform[0] = h;
        Dungeon d = g.dungeon();
        for (int y = 1; y < Dungeon.SIZE - 1; y++) {
            for (int x = 1; x + dist < Dungeon.SIZE - 1; x++) {
                if (Math.abs(x - g.playerX()) < 14 && Math.abs(y - g.playerY()) < 14) continue;
                boolean open = true;
                for (int i = 0; i <= dist && open; i++) open = d.walkable(x + i, y) && d.decor[x + i][y] == 0;
                if (!open) continue;
                g.putAdventurer(Game.WANDERER, x, y);
                g.adventurer().hp = g.adventurer().maxHp = 999;
                g.pinAdventurer(true);
                g.putMonster(kind, x + dist, y);
                return g;
            }
        }
        return null;
    }

    /** Breath and spells reach an adventurer from afar (0x425de0 lists the adventurers after the hero and companion). */
    static void rangedAdventurerChecks(String[] args) {
        int tried = 0, breathed = 0, cast = 0, spellTried = 0;
        for (long seed = 7100; seed < 7108; seed++) {
            Harness[] bh = new Harness[1];
            Game g = rangedSetup(args, seed, 38, 4, bh);
            if (g == null) continue;
            tried++;
            Monster a = g.adventurer();
            int hp = a.hp;
            // a heavy monster walks on half its turns (0x4264e0), so it is put back in line before each
            Monster dragon = g.monsters().get(0);
            int dx = dragon.x, dy = dragon.y;
            for (int t = 0; t < 8 && a.hp == hp && g.inDungeon(); t++) {
                dragon.x = dx;
                dragon.y = dy;
                passTurns(g, 1);
            }
            int lost = hp - a.hp;
            if (bh[0].sounds.contains("se23") && lost >= 20 && lost <= 30) breathed++;
            Game s = rangedSetup(args, seed, 0x1d, 4, null);
            if (s == null) continue;
            spellTried++;
            Monster b = s.adventurer();
            int was = b.hp;
            for (int t = 0; t < 8 && b.hp == was && s.inDungeon(); t++) passTurns(s, 1);
            if (b.hp < was) cast++;
        }
        check(tried >= 4 && breathed * 4 >= tried * 3,
                "a Dragon four cells off breathes on an adventurer for 20 to 30: " + breathed + " of " + tried);
        check(spellTried >= 4 && cast * 4 >= spellTried * 3,
                "a Demon four cells off casts its spell on an adventurer: " + cast + " of " + spellTried);
    }

    private static String npcSummary(Game g) {
        Monster a = g.adventurer();
        if (a == null) return "none";
        StringBuilder sb = new StringBuilder();
        sb.append(g.adventurerType()).append('@').append(a.x).append(',').append(a.y).append(" hp ").append(a.hp).append('/').append(a.maxHp)
                .append(g.adventurerHostile() ? " hostile" : "").append(" pack");
        for (Item.Thing t : g.adventurerPack()) sb.append(' ').append(t.kind.id).append('x').append(t.count);
        return sb.toString();
    }

    /** CONTINUE keeps the adventurer on the floor, and a shop or the temple, as the original's save does (0x4110d0). */
    static void saveKeepChecks(String[] args) {
        // an adventurer, hurt a little, with what it carries
        int kept = 0, tried = 0;
        for (long seed = 7200; seed < 7206; seed++) {
            Game g = meet(args, seed, (int) (seed % 5), null, null);
            if (g == null) continue;
            tried++;
            g.adventurer().hp -= 3;
            String before = npcSummary(g);
            boolean ok = g.saveAndContinue();
            String after = npcSummary(g);
            if (ok && before.equals(after) && g.inDungeon()) kept++;
            else System.out.println("  kept? " + before + " / " + after);
        }
        check(tried >= 5 && kept == tried, "CONTINUE keeps the adventurer on the floor, its place, HP and pack: " + kept + " of " + tried);

        // a shop: still the shop, the keeper behind his counter, the goods still for sale
        int shops = 0, shopKept = 0;
        for (long seed = 1; seed <= 6; seed++) {
            Game g = new Game(new Harness(new File(args[0])), seed);
            g.tap(320, 245);
            g.goToFloor(5);
            downStairs(g);
            if (g.floor() != Game.SHOP || g.adventurer() == null) continue;
            shops++;
            passTurns(g, 3);
            StringBuilder goods = new StringBuilder();
            for (Item.Thing t : g.lyingItems()) goods.append(t.kind.id).append(t.forSale ? "$ " : " ");
            String keeper = npcSummary(g);
            int x = g.playerX(), y = g.playerY();
            boolean ok = g.saveAndContinue();
            StringBuilder goods2 = new StringBuilder();
            for (Item.Thing t : g.lyingItems()) goods2.append(t.kind.id).append(t.forSale ? "$ " : " ");
            if (ok && g.floor() == Game.SHOP && g.playerX() == x && g.playerY() == y && keeper.equals(npcSummary(g))
                    && goods.toString().equals(goods2.toString()) && goods.indexOf("$") >= 0) shopKept++;
            else System.out.println("  shop? " + keeper + " " + goods + " / " + npcSummary(g) + " " + goods2 + " floor " + g.floor());
            // and its stairs still lead on below
            downStairs(g);
            if (g.floor() != 6) shopKept--;
        }
        check(shops >= 2 && shopKept == shops, "CONTINUE in a shop stays in the shop, keeper and goods as they were, stairs to floor 6: " + shopKept + " of " + shops);

        // the temple
        int temples = 0, templeKept = 0;
        for (long seed = 1; seed <= 8; seed++) {
            Game g = new Game(new Harness(new File(args[0])), seed);
            g.tap(320, 245);
            g.goToFloor(10);
            downStairs(g);
            if (g.floor() != Game.TEMPLE) continue;
            temples++;
            int x = g.playerX(), y = g.playerY();
            boolean ok = g.saveAndContinue();
            if (ok && g.floor() == Game.TEMPLE && g.playerX() == x && g.playerY() == y && g.dungeon().roomCount() == 5) templeKept++;
        }
        check(temples >= 1 && templeKept == temples, "CONTINUE in the temple stays in the temple: " + templeKept + " of " + temples);
    }

    /** What can be aimed at is what the original's 512x400 view shows; the scrolls' reach is a 12-tile box. */
    /** The monsters' planner: all plan, then all step together, then the blows land; never two on one cell. */
    static void planChecks(String[] args) {
        int turnsWithBoth = 0, together = 0, blowsAfter = 0, shared = 0, turns = 0;
        Monster.Table table = new Monster.Table(new Harness(new File(args[0])));
        // a plain walker with no breath or spell, so that it walks up rather than shooting
        int walker = -1;
        for (Monster.Kind k : table.kinds.values()) {
            if ((k.flags & 0x400200a0) != 0 || (k.flags & 0x1000000) != 0 || (k.move & 0x1c4) != 0 || (k.flags2 & 0x8010c0) != 0) continue;
            if (walker < 0 || k.number < walker) walker = k.number;
        }
        for (long seed = 7600; seed < 7606; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.addExp(700000);
            g.clearMonsters();
            int x0 = g.playerX(), y0 = g.playerY(), placed = 0;
            for (int r = 2; r <= 6 && placed < 8; r++) {
                for (int dx = -r; dx <= r && placed < 8; dx++) {
                    for (int dy = -r; dy <= r && placed < 8; dy += 2 * r) {
                        int x = x0 + dx, y = y0 + dy;
                        if (x < 0 || y < 0 || x >= Dungeon.SIZE || y >= Dungeon.SIZE || !g.dungeon().walkable(x, y)) continue;
                        boolean taken = false;
                        for (Monster o : g.monsters()) taken |= o.x == x && o.y == y;
                        if (taken) continue;
                        Monster m = g.putMonster(walker, x, y);
                        m.asleep = false;
                        placed++;
                    }
                }
            }
            for (int t = 0; t < 12 && g.inDungeon(); t++) {
                settle(g);
                g.setHp(g.heroMaxHp());
                long before = g.clock();
                g.search();
                for (int i = 0; i < 40; i++) g.tick(16);
                long moved = -1, firstBlow = Long.MAX_VALUE;
                boolean same = true;
                for (Monster m : g.monsters()) {
                    if (m.movedAt >= before) {
                        if (moved >= 0 && m.movedAt != moved) same = false;
                        moved = m.movedAt;
                    }
                    if (m.attackedAt >= before) firstBlow = Math.min(firstBlow, m.attackedAt);
                }
                for (Monster a : g.monsters()) {
                    for (Monster b : g.monsters()) if (a != b && a.dyingAt < 0 && b.dyingAt < 0 && a.x == b.x && a.y == b.y) shared++;
                    if (a.dyingAt < 0 && a.x == g.playerX() && a.y == g.playerY()) shared++;
                }
                turns++;
                if (moved >= 0 && same) together++;
                else if (moved < 0) together++;
                if (moved >= 0 && firstBlow != Long.MAX_VALUE) {
                    turnsWithBoth++;
                    if (firstBlow >= moved) blowsAfter++;
                }
            }
        }
        // a hasted monster plans its second step from where the first leaves it: two cells nearer, then one
        int twoSteps = 0, thenOne = 0, tries = 0;
        for (long seed = 7610; seed < 7622; seed++) {
            Game g = arena(args, seed, walker, 5, null);
            // somebody met on the floor may stop everything with a question
            if (g == null || g.adventurer() != null) continue;
            Monster m = g.monsters().get(0);
            m.asleep = false;
            m.hasted = true;
            tries++;
            int d0 = Math.max(Math.abs(m.x - g.playerX()), Math.abs(m.y - g.playerY()));
            g.search();
            for (int i = 0; i < 40; i++) g.tick(16);
            int d1 = Math.max(Math.abs(m.x - g.playerX()), Math.abs(m.y - g.playerY()));
            settle(g);
            g.search();
            for (int i = 0; i < 40; i++) g.tick(16);
            int d2 = Math.max(Math.abs(m.x - g.playerX()), Math.abs(m.y - g.playerY()));
            if (d1 == d0 - 2) twoSteps++;
            if (d2 >= d1 - 1) thenOne++;
        }
        check(tries > 0 && twoSteps == tries && thenOne == tries, "a hasted monster takes two steps in its turn, the second planned from"
                + " where the first leaves it, and no more than one the next: " + twoSteps + " and " + thenOne + " of " + tries);
        check(together == turns && turnsWithBoth > 0 && blowsAfter == turnsWithBoth && shared == 0,
                "the monsters plan together and step together, their blows coming after the steps, never two on one cell: steps together "
                        + together + " of " + turns + " turns, blows after the steps " + blowsAfter + " of " + turnsWithBoth);
    }

    /** Checks for what the accuracy review of 2026-12-20 changed. */
    static void reviewChecks(String[] args) {
        // a monster put to sleep for a time sleeps on when the hero's blow lands (0x40259d: it wakes only at timer 0)
        int sleptOn = 0, struck = 0;
        for (long seed = 7800; seed < 7806; seed++) {
            Game g = arena(args, seed, 18, 1, null);
            if (g == null) continue;
            Monster m = g.monsters().get(0);
            m.asleep = false;
            m.timedSleep = true;
            m.timer = 60;
            m.maxHp = m.hp = 5000;
            for (int t = 0; t < 4 && g.inDungeon(); t++) {
                settle(g);
                g.walkTo(m.x, m.y);
                for (int i = 0; i < 60; i++) g.tick(16);
            }
            if (m.hp < 5000) {
                struck++;
                if (m.timedSleep) sleptOn++;
            }
        }
        check(struck >= 4 && sleptOn == struck, "a monster put to sleep for a time sleeps on under the hero's blows: " + sleptOn + " of " + struck);

        // CONTINUE keeps the hero's timed state (the original writes the whole record, 0x4110d0)
        Game s = new Game(new Harness(new File(args[0])), 7810);
        s.tap(320, 245);
        s.clearMonsters();
        s.goInvisible(40);
        boolean back = s.saveAndContinue();
        check(back && s.statusName().equals("invisible"), "CONTINUE keeps the hero's timed state: " + s.statusName());

        // the companion wins back a point of HP every 20 - level / 3 - level turns: 19 at level 1 (0x4320e0)
        Game c = new Game(new Harness(new File(args[0])), 7811);
        c.tap(320, 245);
        c.clearMonsters();
        Monster sq = c.squire();
        sq.hp = sq.maxHp - 6;
        int h0 = sq.hp;
        for (int t = 0; t < 57 && c.inDungeon(); t++) {
            settle(c);
            c.search();
            for (int i = 0; i < 4; i++) c.tick(16);
            c.clearMonsters();
        }
        check(sq.hp == h0 + 3, "the companion's HP comes back a point every 19 turns at level 1: +" + (sq.hp - h0) + " in 57 turns");
    }

    /** A walkable tile eight to eleven tiles from the hero: in a scroll's reach, out of the companion's way. */
    private static int[] farTile(Game g) {
        for (int x = 0; x < Dungeon.SIZE; x++) {
            for (int y = 0; y < Dungeon.SIZE; y++) {
                int d = Math.max(Math.abs(x - g.playerX()), Math.abs(y - g.playerY()));
                if (d >= 8 && d <= 11 && g.dungeon().walkable(x, y)) return new int[]{x, y};
            }
        }
        return null;
    }

    /** Wave a staff of a kind at a tile; the staff, with a charge to spare. */
    private static Item.Thing waveAt(Game g, int id, int x, int y) {
        settleReady(g);
        Item.Thing staff = g.giveItem(id);
        staff.charges = 5;
        g.useItem(g.pack().indexOf(staff));
        g.target(x, y);
        return staff;
    }

    private static Game plain(String[] args, long seed) {
        Game g = new Game(new Harness(new File(args[0])), seed);
        g.tap(320, 245);
        g.clearMonsters();
        settleReady(g);
        return g;
    }

    private static Item.Thing drinkOne(Game g, int id) {
        settleReady(g);
        Item.Thing potion = g.giveItem(id);
        potion.count = 2;
        g.useItem(g.pack().indexOf(potion));
        g.clearMonsters();
        return potion;
    }

    /** Step the hero onto a trap of a kind laid beside them; false when there was no room. */
    private static boolean stepOnTrap(Game g, int kind) {
        settleReady(g);
        int dir = -1;
        for (int d = 0; d < 8; d++) {
            int nx = g.playerX() + Dungeon.DX[d], ny = g.playerY() + Dungeon.DY[d];
            if (g.dungeon().canStep(g.playerX(), g.playerY(), d) && (g.squire() == null || g.squire().x != nx || g.squire().y != ny)) dir = d;
        }
        if (dir < 0) return false;
        g.setTrap(g.playerX() + Dungeon.DX[dir], g.playerY() + Dungeon.DY[dir], kind);
        g.setPad(dir);
        for (int i = 0; i < 16; i++) g.tick(16);
        g.setPad(-1);
        for (int i = 0; i < 6; i++) g.tick(16);
        g.clearMonsters();
        return true;
    }

    /** Traps and searching, re-read from 0x43b950, 0x44ee70 and 0x432370 on 2026-12-21. */
    static void trapChecks(String[] args) {
        // a dart trap sounds as a hit when it wounds and as a miss when it is avoided; the fog cannot put a hero
        // with the stubbornness ring to sleep; a blind search still costs the turn
        int n = 0, rightSound = 0, awake = 0, paid = 0, held = 0;
        for (long seed = 8200; seed < 8212; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.clearMonsters();
            settleReady(g);
            int hp = g.heroHp();
            h.sounds.clear();
            if (!stepOnTrap(g, 3)) continue;
            // (the dart comes once everyone else has acted, and once an adventurer who came up has been answered)
            settleReady(g);
            if (g.asking()) on(g, "no");
            settleReady(g);
            n++;
            boolean hurt = g.heroHp() < hp;
            if (h.sounds.contains(hurt ? "se02" : "se39") && !h.sounds.contains(hurt ? "se39" : "se02")) rightSound++;
            // the fog, with the ring on
            Game f = plain(args, seed);
            f.useItem(f.pack().indexOf(f.giveItem(61)));
            boolean laid = false;
            for (int t = 0; t < 6 && !laid; t++) {
                int x = f.playerX(), y = f.playerY();
                laid = stepOnTrap(f, 4) && (f.playerX() != x || f.playerY() != y);
            }
            if (!laid || !"asleep".equals(f.statusName())) awake++;
            // blind, a search is a turn spent
            Game b = plain(args, seed);
            drinkOne(b, 72);
            settleReady(b);
            int turns = b.turns();
            if ("blind".equals(b.statusName())) {
                b.search();
                if (b.turns() == turns + 1) paid++;
            }
            // leg irons: the turns go by by themselves until they let go, the hero on the spot (0x406f88)
            Game l = plain(args, seed);
            boolean caught = false;
            for (int t = 0; t < 12 && !caught; t++) {
                l.setHp(l.heroMaxHp());
                stepOnTrap(l, 1);
                caught = "leg trap".equals(l.statusName());
            }
            if (caught) {
                int lx = l.playerX(), ly = l.playerY(), began = l.turns();
                boolean shut = !l.ready();
                for (int t = 0; t < 1500 && l.heroInLegTrap(); t++) {
                    l.setHp(l.heroMaxHp());
                    // (an adventurer may come up and ask something; the turns wait for the answer)
                    if (l.asking()) on(l, "no");
                    l.tick(16);
                    l.clearMonsters();
                }
                if (shut && !l.heroInLegTrap() && l.turns() > began && l.playerX() == lx && l.playerY() == ly) held++;
            } else {
                held++;
            }
        }
        check(n >= 8 && rightSound == n && awake == n && paid == n && held == n, "traps: a dart sounds as a hit or as a miss by what it did ("
                + rightSound + "), the stubbornness ring keeps the fog from putting the hero to sleep (" + awake + "), a blind search costs"
                + " the turn (" + paid + "), in leg irons the turns pass by themselves (" + held + ") of " + n);
    }

    /** The adventurers' dealings, re-read on 2026-12-21: a gift turned down costs Baian a seventh of his regard (0x42a8e5). */
    static void dealingChecks(String[] args) {
        int n = 0, offered = 0, cut = 0;
        for (long seed = 8300; seed < 8312; seed++) {
            Game g = meet(args, seed, Game.BAIAN, null, null);
            if (g == null) continue;
            n++;
            // he has been deeper than the hero, so he has something to give
            g.person(Game.BAIAN).met = 9;
            int before = g.person(Game.BAIAN).liking;
            g.search();
            if (!g.asking() || g.question().isEmpty()) continue;
            offered++;
            int had = g.pack().size();
            on(g, "no");
            if (g.pack().size() == had && g.person(Game.BAIAN).liking == before - before / 7) cut++;
        }
        check(n >= 8 && offered >= n / 2 && cut == offered, "Baian's gift turned down costs a seventh of his regard: " + cut + " of " + offered
                + " offers in " + n + " meetings");
    }

    /** Throwing, re-read from 0x41ef80, 0x41ea60, 0x41ec30 and 0x41e760 on 2026-12-21. */
    static void throwChecks(String[] args) {
        // a haste potion thrown at a monster speeds it up for 10 to 14 turns; a level potion raises a monster's
        // level unless that is 1
        int hits = 0, sped = 0, raised = 0, kept = 0, n = 0;
        for (long seed = 8400; seed < 8420; seed++) {
            Game g = plain(args, seed);
            Monster m = setTarget(g, 18, 2);
            if (m == null) continue;
            n++;
            m.maxHp = m.hp = 500;
            g.throwItem(g.pack().indexOf(g.giveItem(78)));
            if (m.hasted) {
                hits++;
                if (m.timer >= 8 && m.timer <= 14) sped++;
            }
            Game l = plain(args, seed);
            Monster one = setTarget(l, 18, 2);
            if (one == null) continue;
            one.maxHp = one.hp = 500;
            int level = one.level;
            l.throwItem(l.pack().indexOf(l.giveItem(71)));
            if (one.level == level) kept++;
            Game d = plain(args, seed);
            Monster deep = setTarget(d, 18, 2);
            if (deep == null) continue;
            deep.maxHp = deep.hp = 500;
            deep.level = 3;
            Item.Thing potion = d.giveItem(71);
            d.throwItem(d.pack().indexOf(potion));
            if (deep.level == 4 || d.lyingItems().contains(potion)) raised++;
        }
        check(n >= 12 && hits >= n / 2 && sped == hits && kept == n && raised == n, "thrown potions: haste speeds a monster for 10 to 14 turns ("
                + sped + " of " + hits + " hits), the level potion leaves a level-1 monster alone (" + kept + ") and raises another's ("
                + raised + ") of " + n);

        // a potion thrown at an adventurer is drunk: healed, and no quarrel
        int met = 0, drank = 0;
        for (long seed = 8420; seed < 8432; seed++) {
            Game g = meet(args, seed, (int) (seed % 4), null, null);
            if (g == null) continue;
            g.pinAdventurer(true);
            Monster who = g.adventurer();
            int dir = -1;
            for (int k = 0; k < 8; k++) if (g.playerX() + Dungeon.DX[k] == who.x && g.playerY() + Dungeon.DY[k] == who.y) dir = k;
            if (dir < 0 || g.adventurerHostile()) continue;
            met++;
            g.face(dir);
            who.hp = 1;
            Item.Thing potion = g.giveItem(68);
            settleReady(g);
            g.throwItem(g.pack().indexOf(potion));
            if (!g.adventurerHostile() && (who.hp > 1 || g.lyingItems().contains(potion))) drank++;
        }
        check(met >= 6 && drank == met, "a heal potion thrown at an adventurer heals it and starts no quarrel: " + drank + " of " + met);
    }

    /** {turns a monster of a kind began beside the hero, turns of those on which it struck}, over 30 turns. */
    private static int[] strikes(String[] args, long seed, int kind) {
        Game g = plain(args, seed);
        Monster m = setTarget(g, kind, 1);
        if (m == null) return null;
        m.asleep = false;
        m.maxHp = m.hp = 5000;
        int floor = g.floor(), beside = 0, struck = 0;
        for (int t = 0; t < 30 && g.inDungeon() && g.floor() == floor; t++) {
            g.setHp(999);
            settleReady(g);
            boolean near = Math.max(Math.abs(m.x - g.playerX()), Math.abs(m.y - g.playerY())) == 1;
            long before = m.attackedAt;
            g.search();
            settleReady(g);
            if (near) {
                beside++;
                if (m.attackedAt != before) struck++;
            }
        }
        return new int[]{beside, struck};
    }

    /** The planner, second read of 0x426090 on 2026-12-21. */
    static void plannerChecks(String[] args) {
        // beside the hero, the Troll (ability bit 4) strikes on nearly every turn; the Emu (movement word bit 4)
        // moves off instead on about one turn in two
        int[] troll = new int[2], emu = new int[2];
        for (long seed = 8500; seed < 8512; seed++) {
            int[] a = strikes(args, seed, 19), b = strikes(args, seed, 4);
            if (a != null) {
                troll[0] += a[0];
                troll[1] += a[1];
            }
            if (b != null) {
                emu[0] += b[0];
                emu[1] += b[1];
            }
        }
        check(troll[0] >= 10 && troll[1] * 10 >= troll[0] * 8 && emu[0] >= 10 && emu[1] * 10 <= emu[0] * 7,
                "the planner: beside the hero a Troll strikes on " + troll[1] + " of " + troll[0] + " turns, an Emu, which keeps away, on "
                        + emu[1] + " of " + emu[0]);

        // an adventurer's haste is spent with its second action (0x40fb94)
        int met = 0, spent = 0;
        for (long seed = 8510; seed < 8518; seed++) {
            Game g = meet(args, seed, (int) (seed % 4), null, null);
            if (g == null) continue;
            met++;
            Monster who = g.adventurer();
            waveAt(g, 89, who.x, who.y);
            for (int t = 0; t < 2; t++) {
                settleReady(g);
                if (g.asking()) on(g, "no");
                settleReady(g);
                g.search();
            }
            if (g.adventurerSpeed() == 0) spent++;
        }
        check(met >= 5 && spent == met, "an adventurer's haste is gone within two turns, spent on its second action: " + spent + " of " + met);
    }

    /** Fei buying and her staff service, re-read from 0x42d860, 0x430b00 and 0x4296a2 on 2026-12-21. */
    static void feiChecks(String[] args) {
        // when she buys she may ask for the very thing the hero is wearing: with nothing else in the pack it is that
        // or nothing; sold, it comes off
        int buys = 0, worn = 0, off = 0;
        for (long seed = 8600; seed < 8660 && buys < 8; seed++) {
            Game g = meet(args, seed, Game.FEI, null, null);
            if (g == null || g.weapon() == null) continue;
            Item.Thing blade = g.weapon();
            g.keepOnly(blade);
            g.search();
            if (!g.asking() || g.askedTopic() != 5) continue;
            buys++;
            if (g.askedFor() == blade) worn++;
            int gold = g.gold();
            on(g, "yes");
            if (g.weapon() == null && !g.pack().contains(blade) && g.gold() > gold) off++;
        }
        check(buys >= 3 && worn == buys && off == buys, "Fei may ask to buy what the hero is wearing, and it comes off when sold: " + worn
                + " and " + off + " of " + buys + " offers");

        // an identified oak wand and her good regard bring the staff service: 1000 - 5 x charm, the wand taken, a
        // 20-charge staff handed back at the next meeting
        int n = 0, asked = 0, taken = 0;
        for (long seed = 8660; seed < 8672; seed++) {
            Game g = meet(args, seed, Game.FEI, null, null);
            if (g == null) continue;
            n++;
            g.person(Game.FEI).liking = 800;
            Item.Thing oak = g.giveItem(93);
            g.learnKind(93);
            g.addGold(5000);
            g.search();
            if (!g.asking() || g.askedTopic() != 6) continue;
            asked++;
            int gold = g.gold(), price = g.askedNpcPrice();
            on(g, "yes");
            if (!g.pack().contains(oak) && g.gold() == gold - price && g.person(Game.FEI).holdsStaff) taken++;
        }
        check(n >= 6 && asked == n && taken == n, "Fei's staff service: offered to a hero she likes who carries a known oak wand (" + asked
                + "), and the wand and the fee are taken (" + taken + ") of " + n);
    }

    /** How often each row of small talk comes in so many draws. */
    private static int[] talkTally(Game g, int draws) {
        int[] seen = new int[Lang.TALK.length];
        for (int i = 0; i < draws; i++) seen[g.smallTalkLine()]++;
        return seen;
    }

    private static int among(int[] seen, int from, int to) {
        int n = 0;
        for (int i = from; i <= to; i++) n += seen[i];
        return n;
    }

    private static int kinds(int[] seen, int from, int to) {
        int n = 0;
        for (int i = from; i <= to; i++) if (seen[i] > 0) n++;
        return n;
    }

    /** The adventurers' small talk (0x42c2d0..0x42d7a0), read on 2026-12-22. */
    static void talkChecks(String[] args, File out) throws Exception {
        check(Lang.TALK.length == 219, "the game's 219 lines of small talk are all there: " + Lang.TALK.length);
        boolean whole = true;
        for (String[] row : Lang.TALK) whole &= row.length == 3 && !row[0].isEmpty() && !row[1].isEmpty() && !row[2].isEmpty() && !row[2].contains("\ufffd");
        check(whole, "every line of small talk has its English, Japanese and Chinese");

        // the nameless adventurer, to a novice on the third floor who has been no deeper: the caves line, the five
        // rumours and the five lines on the classes; the nine lines drawn before the five are never heard
        Harness[] ph = new Harness[1];
        Game g = meet(args, 9100, Game.WANDERER, ph, null);
        g.setClass(Game.NOVICE);
        g.setFloorNumber(3);
        g.setBestDepth(3);
        int[] seen = talkTally(g, 4000);
        check(seen[5] > 0 && kinds(seen, 20, 24) == 5 && kinds(seen, 25, 29) == 5 && among(seen, 5, 5) + among(seen, 20, 29) == 4000,
                "a nameless adventurer on the third floor speaks of the caves, the five rumours and the classes: " + seen[5] + ", "
                        + among(seen, 20, 24) + ", " + among(seen, 25, 29) + " of 4000");
        check(among(seen, 11, 19) == 0, "the nine lines drawn before the five rumours are never heard, as in the original: " + among(seen, 11, 19));

        // a Fighter is never told about being a Fighter
        g.setClass(Game.FIGHTER);
        seen = talkTally(g, 2000);
        check(seen[26] == 0 && seen[25] > 0 && seen[27] > 0 && seen[28] > 0 && seen[29] > 0, "a Fighter hears of the temple and the other classes, never their own: "
                + seen[26] + " times in 2000");

        // deeper now than ever before, nothing is said about how far the hero has been; floors 5 to 9 have their seven lines
        g.setFloorNumber(7);
        seen = talkTally(g, 2000);
        check(among(seen, 5, 10) == 0 && kinds(seen, 30, 36) == 7 && among(seen, 20, 24) + among(seen, 30, 36) == 2000,
                "deeper than ever before, no word on how far the hero has been; the seven lines of floors 5 to 9 come: "
                        + among(seen, 5, 10) + ", " + among(seen, 30, 36));

        // from the tenth floor: the two lines kept for the 26th floor and below stay away until then
        g.setFloorNumber(12);
        g.setBestDepth(12);
        seen = talkTally(g, 3000);
        boolean early = seen[41] == 0 && seen[42] == 0 && seen[7] > 0 && kinds(seen, 37, 48) == 10;
        g.setFloorNumber(27);
        g.setBestDepth(27);
        seen = talkTally(g, 3000);
        check(early && seen[41] > 0 && seen[42] > 0 && seen[10] > 0, "the two lines for the 26th floor and below wait until then: " + seen[41] + " and "
                + seen[42] + " on the 27th");

        // Baian in his own voice; the magic circle line is the nameless adventurer's whoever speaks, and his own is never used
        Game b = meet(args, 9101, Game.BAIAN, ph, null);
        b.setFloorNumber(27);
        b.setBestDepth(27);
        seen = talkTally(b, 3000);
        check(seen[42] > 0 && seen[86] == 0 && seen[85] > 0 && seen[54] > 0 && among(seen, 0, 41) + among(seen, 43, 48) + among(seen, 93, 218) == 0,
                "Baian speaks his own lines, but for the one line all five share: " + seen[42] + " times, his own " + seen[86]);

        // home with the Elder Blaze and past the 30th floor: the others give their parting line where Wino still
        // speaks of the demon floors
        Game t = meet(args, 9102, Game.TAMER, ph, null);
        t.setFloorNumber(30);
        t.setBestDepth(35);
        t.setTitle(90);
        seen = talkTally(t, 2000);
        Game w = meet(args, 9103, Game.WINO, ph, null);
        w.setFloorNumber(30);
        w.setBestDepth(35);
        w.setTitle(90);
        int[] his = talkTally(w, 2000);
        check(seen[142] == 0 && seen[2] > 0 && his[186] > 0 && his[3] > 0, "to one home with the Elder Blaze Tamer has only his parting line for how far they have been; Wino still names the demon floors: "
                + seen[2] + ", " + his[186] + "; four of Wino's fourteen rolls leave him his parting line: " + his[3]);

        // Wino on a shallow floor: one roll in five lets one of his nine lines through, and his temple line is never used
        w.setFloorNumber(3);
        w.setBestDepth(3);
        w.setTitle(0);
        w.setClass(Game.NOVICE);
        his = talkTally(w, 4000);
        check(among(his, 187, 194) > 0 && his[199] == 0 && his[200] > 0 && among(his, 0, 180) == his[3],
                "Wino's nine lines can be heard, one roll in five: " + among(his, 187, 194) + " of 4000; his temple line never: " + his[199]);

        // it is said in the box with the one button, and the nameless adventurer is back after twelve turns
        Game.boxesCloseThemselves = false;
        Game m = meet(args, 9104, Game.WANDERER, ph, null);
        m.pinAdventurer(true);
        m.search();
        boolean boxed = m.asking() && !m.told().isEmpty() && !m.told().contains(": ");
        on(m, "yes");
        boolean shut = !m.asking();
        int again = 0;
        for (int i = 1; i <= 40 && again == 0; i++) {
            m.clearMonsters();
            m.search();
            if (m.asking()) again = i;
        }
        check(boxed && shut && again >= 12 && again <= 13, "small talk comes in the box with one button, and a nameless adventurer speaks again after twelve turns: " + again);

        // one who has had their dealings waits a hundred
        Game f = meet(args, 9105, Game.FEI, ph, null);
        f.pinAdventurer(true);
        f.setTalked(true);
        f.search();
        boolean hers = !f.told().isEmpty() && !f.told().contains(Lang.PEOPLE[0][1] + ": ");
        on(f, "yes");
        again = 0;
        for (int i = 1; i <= 140 && again == 0; i++) {
            f.clearMonsters();
            f.search();
            if (f.asking()) again = i;
        }
        check(hers && again >= 100 && again <= 101, "after their dealings an adventurer has small talk, then a hundred turns of quiet: " + again);

        // the longest lines, in each language, for the eye
        for (int lang = 0; lang < 3; lang++) {
            Game p = meet(args, 9106, Game.TAMER, ph, null);
            p.setLanguage(lang);
            p.setTalked(true);
            p.setFloorNumber(3);
            p.setBestDepth(3);
            p.setClass(Game.FIGHTER);
            for (int i = 0; i < 400 && !p.told().contains(Lang.TALK[157][lang]); i++) {
                if (p.asking()) on(p, "yes");
                p.setTalked(true);
                p.clearMonsters();
                p.setWaitOver();
                p.search();
            }
            ph[0].save(p, out, "49-small-talk-" + lang + ".png");
            check(p.told().equals(Lang.TALK[157][lang]), "Tamer's longest line shows whole in its box, with no name in front, language " + lang);
        }
        Game.boxesCloseThemselves = true;
    }

    /** Closes boxes that only say something, and returns what each said. */
    private static List<String> okAll(Game g) {
        List<String> heard = new java.util.ArrayList<>();
        for (int n = 0; n < 12 && !g.told().isEmpty(); n++) {
            heard.add(g.told());
            on(g, "yes");
        }
        return heard;
    }

    /**
     * Everything an adventurer or the keeper speaks comes in the original's box (0x40f470): one OK button, or YES and
     * NO, the words alone with no name in front; what happened goes to the message band (0x41c580) after the box.
     */
    static void boxChecks(String[] args, File out) throws Exception {
        Game.boxesCloseThemselves = false;
        Harness[] ph = new Harness[1];
        // Baian at a first meeting with a hero who has been deeper: his name, his word on the depths, then the request
        Game b = meet(args, 4, Game.BAIAN, ph, "m2|30||0|0|0|0|0|0|0||");
        b.giveItem(68);
        b.search();
        String intro = b.told();
        int behind = b.boxesWaiting();
        ph[0].save(b, out, "50-box-baian.png");
        yes(b);
        String boast = b.told();
        yes(b);
        String ask = b.question();
        boolean asked = b.asking() && b.told().isEmpty() && ask.startsWith(Lang.SAID[Lang.B_ASK][0].substring(0, 18));
        yes(b);
        String thanks = b.told(), band = b.lastMessage();
        yes(b);
        check(intro.equals(String.format(Lang.SAID[Lang.B_INTRO][0], Lang.PEOPLE[0][0])) && behind == 2 && boast.contains("floor")
                        && !boast.equals(intro) && asked && thanks.equals(Lang.SAID[Lang.B_THANKS][0]) && band.contains("handed over") && !b.asking(),
                "Baian: his name, his word on the depths and his request each have a box, and his thanks come after \"" + band + "\"");

        // Fei: her name and the market before the price, which shows what the hero carries
        int sales = 0, named = 0, market = 0, purse = 0, plain = 0, short1 = 0;
        for (long seed = 1; seed <= 40; seed++) {
            Game f = meet(args, seed, Game.FEI, null, null);
            if (f == null) continue;
            f.search();
            List<String> heard = okAll(f);
            if (!f.asking() || f.askedTopic() != 4) continue;
            sales++;
            if (!heard.isEmpty() && heard.get(0).equals(String.format(Lang.SAID[Lang.F_INTRO][0], Lang.PEOPLE[0][1]))) named++;
            boolean lately = false;
            for (String line : heard) lately |= line.contains("lately");
            if (lately) market++;
            if (f.question().endsWith("[ " + Lang.get(0, Lang.GOLD) + " " + f.gold() + " ]")) purse++;
            if (!f.question().contains(Lang.PEOPLE[0][1] + ": ") && f.question().startsWith(Lang.SAID[Lang.F_OFFER][0].substring(0, 14))) plain++;
            // with too little gold she says so in a box, with the gold under it (0x42b7a7)
            f.addGold(-f.gold());
            yes3(f);
            if (f.told().equals(Lang.SAID[Lang.F_NO_MONEY][0] + "\n[ " + Lang.get(0, Lang.GOLD) + " 0 ]")) short1++;
        }
        check(sales >= 5 && named == sales && market >= sales - 1 && purse == sales && plain == sales && short1 == sales,
                "Fei: her name and the market come in boxes before the price; the price opens with the plain offer and shows the gold carried: "
                        + sales + " sales, " + named + " named, " + market + " market, " + purse + " gold, " + plain + " plain, " + short1 + " short");

        // her whim: the half price follows the plain offer in the same box (0x42b6b3..0x42b6d8); when she buys, the
        // offer comes first, then a word when that kind of goods is dear or cheap, then on a whim the better price
        int halves = 0, halfAfter = 0, bids = 0, bidFirst = 0, whims = 0, whimAfter = 0;
        String bidSeen = "";
        for (long seed = 100; seed < 700 && (halves < 3 || whims < 3); seed++) {
            Game f = meet(args, seed, Game.FEI, null, null);
            if (f == null) continue;
            f.search();
            okAll(f);
            if (!f.asking()) continue;
            String q = f.question();
            if (f.askedTopic() == 4) {
                int at = q.indexOf(Lang.SAID[Lang.F_HALF][0].substring(0, 20));
                if (at < 0) continue;
                halves++;
                if (at > 0 && q.startsWith(Lang.SAID[Lang.F_OFFER][0].substring(0, 14))) halfAfter++;
            } else if (f.askedTopic() == 5) {
                bids++;
                if (q.startsWith(Lang.SAID[Lang.F_BUY_OFFER][0].substring(0, 16))) bidFirst++;
                int at = q.indexOf(Lang.SAID[Lang.F_BUY_WHIM][0].substring(0, 20));
                if (at < 0) continue;
                whims++;
                if (at > 0) whimAfter++;
                bidSeen = q;
            }
        }
        check(halves >= 3 && halfAfter == halves, "Fei's half price follows her plain offer in the same box: " + halfAfter + " of " + halves);
        check(bids >= 5 && bidFirst == bids && whims >= 1 && whimAfter == whims, "when she buys, her offer comes first and a whim's better price after it: "
                + bidFirst + " of " + bids + " offers, " + whimAfter + " of " + whims + " whims: \"" + bidSeen.replace("\n", " ") + "\"");

        // Tamer: his name, the request, and after the scroll changes hands (in the band) his thanks
        Game t = meet(args, 6, Game.TAMER, null, null);
        Item.Thing scroll = t.giveItem(109);
        t.search();
        List<String> first = okAll(t);
        boolean wants = t.asking() && t.question().startsWith(Lang.SAID[Lang.T_ASK][0].substring(0, 16));
        yes(t);
        check(first.size() == 1 && first.get(0).equals(String.format(Lang.SAID[Lang.T_INTRO][0], Lang.PEOPLE[0][2])) && wants
                        && t.lastMessage().contains("handed over") && t.told().equals(Lang.SAID[Lang.T_THANKS][0]) && !t.pack().contains(scroll),
                "Tamer: his name in a box, his request, then \"" + t.lastMessage() + "\" and his thanks in a box");

        // Wino: "It worked!" or "It failed!" in a box, and what came of it in the band once the box is closed
        int worked = 0, held = 0, came = 0;
        for (long seed = 1; seed <= 30 && worked < 8; seed++) {
            Game w = meet(args, seed, Game.WINO, null, "m2|30||0|0|0|0|0|0|0||1000:1:0:0;1000:1:0:0;1000:1:0:0;1000:1:0:0;1000:1:0:0;1000:1:0:0");
            if (w == null) continue;
            w.addExp(700000);
            for (int n = 0; n < 4 && !w.asking() && w.inDungeon(); n++) w.search();
            okAll(w);
            if (!w.asking() || w.askedTopic() != 8) continue;
            yes(w);
            String called = w.told(), before = w.lastMessage();
            boolean his = false;
            for (int id : new int[]{Lang.W_OK, Lang.W_FAIL, Lang.W_OK_FRIENDS, Lang.W_FAIL_FRIENDS}) his |= called.equals(Lang.SAID[id][0]);
            if (!his) continue;
            worked++;
            if (w.boxesWaiting() >= 1) held++;
            okAll(w);
            if (!w.asking() && !w.lastMessage().equals(before) && !w.lastMessage().equals(called)) came++;
        }
        check(worked >= 5 && held == worked && came == worked, "Wino calls out how it went in a box, and what came of it is said once the box is closed: "
                + worked + " workings, " + held + " held back, " + came + " said after");

        // calling out from a distance is a box too, and it stops the hero's walk (0x429c03)
        Game ng = new Game(new Harness(new File(args[0])), 94);
        ng.tap(320, 245);
        ng.clearMonsters();
        int ax = -1, ay = -1;
        for (int r = 4; r <= 7 && ax < 0; r++) {
            for (int e = 0; e < 8 && ax < 0; e++) {
                int cx = ng.playerX() + Dungeon.DX[e] * r, cy = ng.playerY() + Dungeon.DY[e] * r;
                if (ng.dungeon().walkable(cx, cy)) {
                    ax = cx;
                    ay = cy;
                }
            }
        }
        String call = "";
        if (ax >= 0) {
            ng.putAdventurer(Game.FEI, ax, ay);
            for (int n = 0; n < 3 && call.isEmpty(); n++) {
                ng.search();
                for (int i = 0; i < 40; i++) ng.tick(16);
                call = ng.told();
            }
            yes(ng);
        }
        check(call.equals(Lang.NPC_CALL[0][1]) && !ng.asking(), "an adventurer calling out is heard in a box: \"" + call + "\"");

        // a bolt from a staff: the "Ouch!" the original writes and never shows (0x43f598) is not said
        Game og = meet(args, 9201, Game.BAIAN, null, null);
        Monster who = og.adventurer();
        int hp = who.hp;
        waveAt(og, 87, who.x, who.y);
        for (int i = 0; i < 80; i++) og.tick(16);
        boolean ouch = og.lastTold().contains("Ouch") || og.told().contains("Ouch");
        for (String line : og.recentMessages()) ouch |= line.contains("Ouch");
        check(who.hp < hp && !ouch, "an adventurer burnt by a staff says nothing (the original's \"Ouch!\" is never shown)");

        // caught in the hero's sleep scroll, it says so in a box (0x43ee48)
        Game cg = meet(args, 9202, Game.FEI, null, null);
        cg.setTalked(true);
        cg.useItem(cg.pack().indexOf(cg.giveItem(Item.FIRST_SCROLL + 6)));
        for (int i = 0; i < 10; i++) cg.tick(16);
        String cried = cg.told();
        okAll(cg);
        check(cried.equals(Lang.NPC_DRAGGED[0][1]) && cg.adventurerStill(), "an adventurer caught in the hero's sleep scroll says so in a box: \"" + cried + "\"");

        // one that turns on the hero says why from a distance, once a floor (0x429b91..0x42a033, marker 0x48c314)
        String[] why = new String[5];
        boolean[] once = new boolean[5];
        // 0: Fei with a grudge says Baian's line; 1: Tamer who dislikes a hero with no bad name wants their things;
        // 2: Wino with a wanted hero who has a killer's title is after the bounty; 3: the nameless adventurer is not
        // asked about a grudge; 4: Baian with a killer hero and no grudge
        int[] types = {Game.FEI, Game.TAMER, Game.WINO, Game.WANDERER, Game.BAIAN};
        for (int c = 0; c < 5; c++) {
            Game hg = new Game(new Harness(new File(args[0])), 94);
            hg.tap(320, 245);
            hg.clearMonsters();
            int hx = -1, hy = -1;
            for (int r = 4; r <= 7 && hx < 0; r++) {
                for (int e = 0; e < 8 && hx < 0; e++) {
                    int cx = hg.playerX() + Dungeon.DX[e] * r, cy = hg.playerY() + Dungeon.DY[e] * r;
                    if (hg.dungeon().walkable(cx, cy)) {
                        hx = cx;
                        hy = cy;
                    }
                }
            }
            if (hx < 0) continue;
            if (c == 0 || c == 3) hg.person(types[c]).grudge = true;
            if (c == 1) hg.person(types[c]).liking = 50;
            if (c == 2 || c == 4) {
                hg.setTitle(50);
                hg.setWanted(true);
            }
            hg.putAdventurer(types[c], hx, hy);
            hg.pinAdventurer(true);
            hg.search();
            why[c] = hg.told();
            okAll(hg);
            // and not again on this floor
            boolean again = false;
            for (int n = 0; n < 6; n++) {
                hg.clearMonsters();
                hg.search();
                again |= !hg.told().isEmpty();
                okAll(hg);
            }
            once[c] = hg.adventurerHostile() && hg.adventurerDeclared() && !again;
        }
        check(Lang.NPC_GRUDGE[0].equals(why[0]) && once[0], "Fei with a grudge says so from a distance, in Baian's words, once: \"" + why[0] + "\"");
        check(Lang.NPC_ROB[0][2].equals(why[1]) && once[1], "Tamer, disliking a hero with no bad name, is after their things: \"" + why[1] + "\"");
        check(Lang.NPC_BOUNTY[0][3].equals(why[2]) && once[2], "Wino is after the bounty on a hero with a killer's title: \"" + why[2] + "\"");
        check(Lang.NPC_ROB[0][0].equals(why[3]) && once[3], "the nameless adventurer is not asked about a grudge: \"" + why[3] + "\"");
        check(Lang.NPC_BOUNTY[0][0].equals(why[4]) && once[4], "Baian is after the bounty too: \"" + why[4] + "\"");

        // from beside the hero it says nothing, and picking a fight draws no line of its own
        Game ag = meet(args, 9203, Game.FEI, null, null);
        ag.pinAdventurer(true);
        ag.setWanted(true);
        ag.putAdventurer(Game.FEI, ag.adventurer().x, ag.adventurer().y);
        boolean quiet = true;
        for (int n = 0; n < 4 && ag.inDungeon(); n++) {
            ag.clearMonsters();
            ag.search();
            quiet &= ag.told().isEmpty();
        }
        boolean line = false;
        for (String m : ag.recentMessages()) line |= m.contains("turns on you");
        check(ag.adventurerHostile() && quiet && !ag.adventurerDeclared() && !line, "a hostile adventurer beside the hero says nothing");

        // Baian asked for something and given a yes, but with all 24 of his places taken (0x42aad8)
        Game fb = meet(args, 4, Game.BAIAN, null, "m2|30||0|0|0|0|0|0|0||");
        Item.Thing wanted = fb.giveItem(68);
        while (fb.adventurerPack().size() < 24) fb.adventurerPack().add(new Item.Thing(wanted.kind));
        int regardWas = fb.person(Game.BAIAN).liking, carried = fb.pack().size();
        fb.search();
        okAll(fb);
        boolean request = fb.asking() && fb.askedTopic() == 2;
        yes(fb);
        String sorry = fb.told();
        okAll(fb);
        check(request && sorry.equals(Lang.SAID[Lang.B_ASK_FULL][0]) && fb.pack().size() == carried && fb.adventurerPack().size() == 24
                && fb.person(Game.BAIAN).liking == regardWas, "Baian with full hands turns the thing down after asking for it: \"" + sorry + "\"");
        Game.boxesCloseThemselves = true;
    }

    /**
     * Who wakes whom (0x4021ae, 0x4050b0): only another character's blow wakes a sleeping hero or adventurer; a
     * monster's blow does not. The companion's bolt ends with the same sweep as any blow: it wakes a monster
     * asleep on its own, not one put to sleep for a time, and ends a hold.
     */
    static void sleepChecks(String[] args) {
        // a monster's blows leave the hero asleep
        int hurt = 0, sleptOn = 0;
        for (long seed = 9300; seed < 9348; seed++) {
            // kinds strong enough to hurt a new hero
            Game g = arena(args, seed, new int[]{5, 13, 18, 21}[(int) (seed % 4)], 1, null);
            if (g == null) continue;
            for (Monster m : g.monsters()) m.asleep = false;
            g.setHp(90);
            g.sleepHero(60);
            for (int t = 0; t < 12 && g.heroHp() == 90; t++) for (int i = 0; i < 60; i++) g.tick(16);
            if (g.heroHp() >= 90 || g.heroHp() <= 0) continue;
            hurt++;
            if (g.statusName().equals("asleep")) sleptOn++;
        }
        check(hurt >= 5 && sleptOn == hurt, "a monster's blow does not wake a sleeping hero: asleep after it " + sleptOn + " of " + hurt);

        // an adventurer's blow does
        int struck = 0, woke = 0;
        for (long seed = 9320; seed < 9340; seed++) {
            Game g = meet(args, seed, Game.BAIAN, null, null);
            if (g == null) continue;
            g.setWanted(true);
            g.putAdventurer(Game.BAIAN, g.adventurer().x, g.adventurer().y);
            g.setHp(90);
            g.sleepHero(60);
            for (int t = 0; t < 8 && g.heroHp() == 90; t++) for (int i = 0; i < 60; i++) g.tick(16);
            if (g.heroHp() >= 90 || g.heroHp() <= 0) continue;
            struck++;
            if (!g.statusName().equals("asleep")) woke++;
        }
        check(struck >= 5 && woke == struck, "an adventurer's blow wakes a sleeping hero: awake after it " + woke + " of " + struck);

        // the hero's blow wakes an adventurer put to sleep by a scroll
        int blows = 0, roused = 0;
        for (long seed = 9340; seed < 9360 && blows < 6; seed++) {
            Game g = meet(args, seed, Game.FEI, null, null);
            if (g == null) continue;
            g.addExp(3000000);
            g.setTalked(true);
            g.useItem(g.pack().indexOf(g.giveItem(Item.FIRST_SCROLL + 6)));
            for (int i = 0; i < 40; i++) g.tick(16);
            Monster foe = g.adventurer();
            if (foe == null || !g.adventurerStill() || !g.inDungeon()) continue;
            int hp = foe.hp;
            g.tap(g.viewWidth() / 2 + (foe.x - g.playerX() - (foe.y - g.playerY())) * 32,
                    Game.H / 2 + 20 + (foe.x - g.playerX() + (foe.y - g.playerY())) * 16 - 24);
            if (g.asking()) yes(g);
            if (foe.hp == hp && g.inDungeon()) g.walkTo(foe.x, foe.y);
            for (int i = 0; i < 6; i++) g.tick(16);
            if (foe.hp >= hp) continue;
            blows++;
            if (!g.adventurerStill()) roused++;
        }
        check(blows >= 3 && roused == blows, "the hero's blow wakes a sleeping adventurer: " + roused + " of " + blows);

        // the companion's bolt
        int bolts = 0, timedKept = 0, ownWoken = 0, freed = 0, said = 0;
        for (long seed = 9360; seed < 9372; seed++) {
            Game g = arena(args, seed, 1, 2, null);
            if (g == null || g.squire() == null) continue;
            Monster m = g.monsters().get(0);
            bolts++;
            m.hp = 900;
            m.timedSleep = true;
            m.timer = 9;
            g.mateBolt(1, m);
            if (m.timedSleep && m.hp < 900) timedKept++;
            if (g.lastMessage().equals(String.format(Lang.get(0, Lang.MATE_DAMAGE), m.kind.name[0], 900 - m.hp))) said++;
            m.timedSleep = false;
            m.timer = 0;
            m.asleep = true;
            m.held = true;
            g.mateBolt(1, m);
            if (!m.asleep) ownWoken++;
            if (!m.held) freed++;
        }
        check(bolts >= 5 && timedKept == bolts && ownWoken == bolts && freed == bolts && said == bolts,
                "the companion's bolt leaves one put to sleep for a time asleep (" + timedKept + "), wakes one asleep on its own (" + ownWoken
                        + "), ends a hold (" + freed + ") and says the harm done (" + said + ") of " + bolts);
    }

    /** Gives the companion one of something and lets the turn play out. */
    private static void feed(Game g, int id) {
        settleReady(g);
        g.clearMonsters();
        g.give(g.pack().indexOf(g.giveItem(id)));
        for (int i = 0; i < 30; i++) g.tick(16);
        settleReady(g);
    }

    private static boolean heard(Game g, String part) {
        for (String line : g.recentMessages()) if (line.contains(part)) return true;
        return false;
    }

    /**
     * The timed states (0x431ed1, the potions at 0x43c1d0): haste rides along with any other state and all of them
     * end together; the companion has the hero's states on its own flags and timer; an adventurer killed by
     * anything but the hero's hand costs the penalties once (0x4050b0).
     */
    static void stateChecks(String[] args) {
        // haste, then confusion: both; the badge shows confusion
        Game g = plain(args, 9400);
        drinkOne(g, Item.FIRST_POTION + 12);
        boolean onlyFast = g.heroFast() && g.statusName().equals("fast") && g.heroBadge() == 0;
        drinkOne(g, Item.FIRST_POTION + 10);
        check(onlyFast && g.heroFast() && g.statusName().equals("confused") && g.heroBadge() == 1,
                "a hasted hero who is then confused is both; alone, haste shows NORMAL on the badge (0x416203)");
        // they end together, each with its line
        for (int t = 0; t < 4000 && (g.heroFast() || !g.statusName().equals("normal")); t++) {
            g.clearMonsters();
            g.setHp(g.heroMaxHp());
            g.tick(16);
        }
        check(!g.heroFast() && g.statusName().equals("normal") && heard(g, Lang.SAID[Lang.OFF_CLEAR][0].substring(2))
                        && heard(g, Lang.SAID[Lang.OFF_SPEED][0].substring(2)),
                "when the one timer runs out both end, and each says so");
        // confusion, then haste: haste takes confusion's place
        Game h = plain(args, 9401);
        drinkOne(h, Item.FIRST_POTION + 10);
        drinkOne(h, Item.FIRST_POTION + 12);
        check(h.heroFast() && h.statusName().equals("fast"), "haste drunk while confused clears the confusion: " + h.statusName());
        // with another state on, the badge can show FAST; the wizard's eye leaves the flag and stops the timer
        Game v = plain(args, 9402);
        drinkOne(v, Item.FIRST_POTION + 12);
        drinkOne(v, Item.FIRST_POTION + 14);
        boolean badgeFast = v.heroFast() && v.statusName().equals("invisible") && v.heroBadge() == 6;
        drinkOne(v, Item.FIRST_POTION + 13);
        passTurns(v, 40);
        check(badgeFast && v.heroFast() && v.statusName().equals("fast"),
                "fast and invisible shows FAST; the wizard's eye clears the rest and leaves the hero marked fast for good");

        // the companion: its own ATK up, down and back
        Game c = plain(args, 9403);
        if (c.squire() != null) {
            int atk = c.mateAtk();
            feed(c, Item.FIRST_POTION);
            int up = c.mateAtk();
            feed(c, Item.FIRST_POTION + 4);
            feed(c, Item.FIRST_POTION + 4);
            int down = c.mateAtk();
            feed(c, Item.FIRST_POTION + 1);
            check(up == atk + 1 && down == atk - 1 && c.mateAtk() == atk + 1, "the companion's ATK goes up, down and back with the three potions: "
                    + atk + ", " + up + ", " + down + ", " + c.mateAtk());
            // blind: it only turns about, and a healing potion cures it
            feed(c, Item.FIRST_POTION + 6);
            boolean blind = (c.mateFlags() & Companion.BLIND) != 0 && c.mateTimer() >= 14;
            feed(c, Item.FIRST_POTION + 2);
            check(blind && (c.mateFlags() & Companion.BLIND) == 0 && c.mateTimer() == 0, "the companion goes blind from the potion and a healing potion cures it");
            // haste: one more action, then it is gone
            feed(c, Item.FIRST_POTION + 12);
            check((c.mateFlags() & Companion.FAST) == 0 && c.mateTimer() > 0, "the companion's haste is spent on one extra action (0x40fb70)");
            // invisible, then the timer runs out and it says so
            feed(c, Item.FIRST_POTION + 14);
            boolean unseen = (c.mateFlags() & Companion.UNSEEN) != 0;
            for (int t = 0; t < 80 && c.mateFlags() != 0; t++) passTurns(c, 1);
            check(unseen && c.mateFlags() == 0 && heard(c, Lang.SAID[Lang.OFF_SHOWN][0].substring(2)),
                    "the companion turns invisible, and is seen again when its timer runs out");
            // confusion adds to the timer that was running; paralysis is four turns
            feed(c, Item.FIRST_POTION + 7);
            int four = c.mateTimer();
            boolean still = c.mateSleepTurns() > 0;
            feed(c, Item.FIRST_POTION + 10);
            check(still && four >= 3 && four <= 4 && (c.mateFlags() & Companion.CONFUSED) != 0 && (c.mateFlags() & Companion.PARALYSED) == 0
                    && c.mateTimer() > four, "a new state takes the old one's place on the companion and confusion adds to the timer: " + four + " -> " + c.mateTimer());
        }
        // nothing strikes a companion that cannot be seen
        int tried = 0, untouched = 0;
        for (long seed = 9410; seed < 9422; seed++) {
            Game u = plain(args, seed);
            if (u.squire() == null) continue;
            Monster sq = u.squire();
            int mx = -1, my = -1;
            for (int d = 0; d < 8 && mx < 0; d++) {
                int x = sq.x + Dungeon.DX[d], y = sq.y + Dungeon.DY[d];
                if (!u.dungeon().walkable(x, y) || (x == u.playerX() && y == u.playerY())) continue;
                if (Math.max(Math.abs(x - u.playerX()), Math.abs(y - u.playerY())) <= 1) continue;
                mx = x;
                my = y;
            }
            if (mx < 0) continue;
            tried++;
            u.setMateState(Companion.UNSEEN, 200);
            int hp = sq.hp;
            for (int t = 0; t < 12; t++) {
                u.clearMonsters();
                u.putMonster(18, mx, my);
                for (Monster m : u.monsters()) m.asleep = false;
                u.setMateState(Companion.UNSEEN, 200);
                passTurns(u, 1);
            }
            if (sq.hp >= hp) untouched++;
        }
        check(tried >= 3 && untouched == tried, "no monster strikes a companion that cannot be seen: " + untouched + " of " + tried);

        // an adventurer killed by a staff: the penalties once
        Game k = meet(args, 9430, Game.BAIAN, null, null);
        Monster foe = k.adventurer();
        int luck = k.luck(), others = k.person(Game.FEI).liking;
        foe.hp = 1;
        foe.maxHp = 1;
        for (int n = 0; n < 6 && foe.dyingAt < 0; n++) {
            waveAt(k, 87, foe.x, foe.y);
            for (int i = 0; i < 80; i++) k.tick(16);
        }
        check(foe.dyingAt >= 0 && k.luck() == Math.max(0, luck - 1) && k.person(Game.FEI).liking == others / 2 && k.person(Game.BAIAN).grudge
                && k.title() == 50, "an adventurer killed by a staff costs one point of luck and half of everyone's regard: luck " + luck + " -> " + k.luck());
    }

    /** A game with an adventurer of a type some tiles from the hero in a straight open line, the hero facing it; or null. */
    private static Game facing(String[] args, long seed, int type, int distance) {
        Game g = new Game(new Harness(new File(args[0])), seed);
        g.tap(320, 245);
        g.clearMonsters();
        for (int d = 0; d < 8; d++) {
            boolean open = true;
            int x = g.playerX(), y = g.playerY();
            for (int n = 0; n < distance && open; n++) {
                open = g.dungeon().canStep(x, y, d);
                x += Dungeon.DX[d];
                y += Dungeon.DY[d];
                if (open && g.squire() != null && g.squire().x == x && g.squire().y == y) open = false;
            }
            if (!open) continue;
            g.putAdventurer(type, x, y);
            g.pinAdventurer(true);
            g.face(d);
            return g;
        }
        return null;
    }

    /**
     * Things sent at an adventurer (0x41ec30, 0x41f56e, 0x43a0ea) and the numb state (0x41e78c, 0x4264d5, 0x425a7f).
     */
    static void hurlChecks(String[] args) {
        // a plain thing thrown: it hurts, starts no quarrel, and can kill, at the price of a kill not by hand
        int hits = 0, calm = 0, killed = 0, once = 0;
        for (long seed = 9500; seed < 9520; seed++) {
            Game g = facing(args, seed, Game.BAIAN, 2);
            if (g == null) continue;
            Monster foe = g.adventurer();
            foe.hp = foe.maxHp = 90;
            int dir = -1;
            for (int d = 0; d < 8; d++) if (g.playerX() + 2 * Dungeon.DX[d] == foe.x && g.playerY() + 2 * Dungeon.DY[d] == foe.y) dir = d;
            g.throwItem(g.pack().indexOf(g.giveItem(9)));
            for (int i = 0; i < 40; i++) g.tick(16);
            if (foe.hp >= 90) continue;
            hits++;
            if (!g.adventurerHostile() && g.adventurer() == foe) calm++;
            int luck = g.luck();
            for (int n = 0; n < 8 && foe.dyingAt < 0; n++) {
                foe.hp = 1;
                settleReady(g);
                g.clearMonsters();
                g.face(dir);
                g.throwItem(g.pack().indexOf(g.giveItem(9)));
                for (int i = 0; i < 40; i++) g.tick(16);
            }
            if (foe.dyingAt < 0) continue;
            killed++;
            if (g.luck() == Math.max(0, luck - 1) && g.person(Game.BAIAN).grudge && g.title() == 50) once++;
        }
        check(hits >= 5 && calm == hits && killed == hits && once == killed, "a plain thing thrown at an adventurer hurts it and starts no quarrel ("
                + calm + " of " + hits + "); it can kill it, at the price of one point of luck (" + once + " of " + killed + ")");

        // a knife from the hand: it makes an enemy, says its lines, and wakes a sleeper it hits
        int thrown = 0, struck = 0, enemy = 0, lines = 0, dodged = 0, dodgeLine = 0, asleep = 0, woken = 0;
        for (long seed = 9520; seed < 9560; seed++) {
            Game g = facing(args, seed, Game.FEI, 2);
            if (g == null) continue;
            g.addExp(5200);
            Monster foe = g.adventurer();
            foe.hp = foe.maxHp = 90;
            boolean slept = false;
            if (seed % 2 == 0) {
                // every other one is put to sleep first
                g.setTalked(true);
                g.useItem(g.pack().indexOf(g.giveItem(Item.FIRST_SCROLL + 6)));
                for (int i = 0; i < 40; i++) g.tick(16);
                settleReady(g);
                slept = g.adventurerStill();
                if (!slept || g.adventurerHostile()) continue;
            }
            Item.Thing knives = g.giveItem(6);
            knives.count = 5;
            g.useItem(g.pack().indexOf(knives));
            if (g.hand() != knives) continue;
            settleReady(g);
            g.handAt(foe.x, foe.y);
            for (int i = 0; i < 40; i++) g.tick(16);
            if (knives.count != 4) continue;
            thrown++;
            boolean said = heard(g, String.format(Lang.get(0, Lang.KNIFE_THROWN), "").trim());
            if (foe.hp < 90) {
                struck++;
                if (g.adventurerHostile()) enemy++;
                if (said && heard(g, "takes")) lines++;
                if (slept) {
                    asleep++;
                    if (!g.adventurerStill()) woken++;
                }
            } else {
                dodged++;
                if (said && heard(g, "dodges the dagger")) dodgeLine++;
            }
        }
        check(thrown >= 10 && struck >= 5 && enemy == struck && lines == struck && dodgeLine == dodged && asleep >= 2 && woken == asleep,
                "a knife thrown from the hand at an adventurer: " + struck + " of " + thrown + " hit, each making an enemy (" + enemy + ") and saying its lines ("
                        + lines + "); " + dodgeLine + " of " + dodged + " dodges said; " + woken + " of " + asleep + " sleepers woken");

        // the Fighter's command at an adventurer in front: the cry, the weapon gone, no quarrel
        int cries = 0, plain = 0;
        for (long seed = 9560; seed < 9566; seed++) {
            Game g = facing(args, seed, Game.TAMER, 1);
            if (g == null) continue;
            g.setClass(Game.FIGHTER);
            if (g.weapon() == null) g.useItem(g.pack().indexOf(g.giveItem(9)));
            settleReady(g);
            if (g.weapon() == null) continue;
            Monster foe = g.adventurer();
            foe.hp = foe.maxHp = 90;
            g.special();
            for (int i = 0; i < 40; i++) g.tick(16);
            if (!heard(g, String.format(Lang.get(0, Lang.STRIKE_CRY), "").trim())) continue;
            cries++;
            if (g.weapon() == null && foe.hp < 90 && !g.adventurerHostile()) plain++;
        }
        check(cries >= 3 && plain == cries, "the Fighter's command strikes an adventurer in front: the cry, the weapon gone, no quarrel: " + plain + " of " + cries);

        // numb is not sleep: it stands for four actions, then moves again
        int numbed = 0, awake = 0, stood = 0, over = 0;
        for (long seed = 9570; seed < 9590; seed++) {
            Game g = plain(args, seed);
            Monster m = setTarget(g, 18, 2);
            if (m == null || g.adventurer() != null) continue;
            m.asleep = false;
            m.maxHp = m.hp = 500;
            g.setHp(99);
            g.throwItem(g.pack().indexOf(g.giveItem(Item.FIRST_POTION + 1)));
            if (!m.numb) continue;
            numbed++;
            if (!m.sleeping() && m.timer <= 10 && m.timer >= 8) awake++;
            int x = m.x, y = m.y, hp = g.heroHp();
            for (int i = 0; i < 40; i++) g.tick(16);
            passTurns(g, 3);
            if (m.numb && m.x == x && m.y == y && g.heroHp() >= hp) stood++;
            passTurns(g, 3);
            if (!m.numb) over++;
        }
        check(numbed >= 5 && awake == numbed && stood == numbed && over == numbed, "a monster made numb by a thrown potion is awake but stands still for four actions, then it is over: "
                + numbed + " numb, " + stood + " stood, " + over + " over");
    }

    /**
     * The thrown thing's flight (0x40d020), what the potions that give a monster nothing do (0x41e831, 0x41e80d),
     * who a throw wakes (0x41eb63, 0x4050b0), and the silence when a monster's state ends (0x426431).
     */
    /** Whether the monster is still seen just as it was: there, on its tile, awake or asleep as before, and nobody new. */
    private static boolean asBefore(Game g, Monster m, int x, int y, boolean asleep) {
        if (!g.shownThere(m) || g.shownAt(m)[0] != x || g.shownAt(m)[1] != y || g.shownAsleep(m) != asleep) return false;
        for (Monster o : g.monsters()) if (o != m && g.shownThere(o)) return false;
        return true;
    }

    /** Runs to `until`, counting the moments before it at which something already showed. */
    private static int early(Game g, Monster m, int x, int y, boolean asleep, long until, int lines) {
        int early = 0;
        while (g.clock() < until) {
            if (!asBefore(g, m, x, y, asleep) || g.recentMessages().size() > lines) early++;
            g.tick(10);
        }
        return early;
    }

    /**
     * Nothing is seen to change before its cause has played: the original shows the picture to its end and only then
     * works out what it did. Staffs, spells, the companion's lights, knives, blows, thieves and what the dead leave.
     */
    /** The scene round the middle of the screen (the hero stands there), without the panels: what a state changes. */
    private static int[] round(Harness h, Game g) {
        h.g.setColor(Color.BLACK);
        h.g.fillRect(0, 0, Game.W, Game.H);
        g.render();
        int[] all = new int[140 * 110];
        for (int i = 0; i < all.length; i++) all[i] = h.frame.getRGB((250 + i % 140) * ZOOM, (140 + i / 140) * ZOOM);
        return all;
    }

    private static int bluer(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            int r = a[i] >> 16 & 255, gr = a[i] >> 8 & 255, bl = a[i] & 255;
            if (a[i] != b[i] && bl > r + 40 && bl >= gr) n++;
        }
        return n;
    }

    private static int differ(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) n++;
        return n;
    }

    /** Every state the original shows on a figure shows here: on the hero in every class, the companion, an adventurer and monsters. */
    private static void stateLooksChecks(String[] args, File out) throws Exception {
        int hero = 0, heroes = 0;
        String bad = "";
        for (int c = 0; c < 5; c++) {
            for (int s = 0; s < 7; s++) {
                Harness h = new Harness(new File(args[0]));
                Game g = new Game(h, 60 + c);
                g.tap(320, 245);
                g.clearMonsters();
                g.leaveSquire();
                g.setClass(c);
                settleReady(g);
                int[] before = round(h, g);
                if (s == 0) g.freezeHero(5);
                if (s == 1) g.paralyseHero(5);
                if (s == 2) g.sleepHero(5);
                if (s == 3) g.ironHero(5);
                if (s == 4) g.confuseHero(5);
                if (s == 5) g.goInvisible(5);
                int[] now = round(h, g);
                int blue = bluer(now, before), all = differ(now, before);
                boolean ok = s < 4 ? blue > 250 : s == 6 ? all == 0 : all > 250 && blue < all / 2;
                heroes++;
                if (ok) hero++;
                else bad += " class " + c + " state " + s + ": " + blue + " blue of " + all;
                if (c == 1) h.save(g, out, "91-looks-hero-" + s + ".png");
            }
        }
        check(hero == heroes, "the hero frozen, paralysed, asleep or in irons is a blue figure; confused it sways, unseen it is glass, and well again as ever: "
                + hero + " of " + heroes + bad);

        // the companion and an adventurer beside the hero, and a monster asleep or confused
        int others = 0;
        bad = "";
        for (int s = 0; s < 9; s++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, 71);
            g.tap(320, 245);
            g.clearMonsters();
            settleReady(g);
            Monster m = null;
            if (s >= 4) {
                g.leaveSquire();
                m = setTarget(g, 18, 1);
                if (s >= 6) {
                    int x = m.x, y = m.y;
                    g.clearMonsters();
                    g.putAdventurer(Game.BAIAN, x, y);
                    g.pinAdventurer(true);
                } else {
                    m.asleep = false;
                }
            }
            for (int i = 0; i < 30; i++) g.tick(16);
            int[] before = round(h, g);
            if (s == 0) g.setMateState(local.elderblaze.core.Companion.FROZEN, 5);
            if (s == 1) g.setMateState(local.elderblaze.core.Companion.ASLEEP, 5);
            if (s == 2) g.setMateState(local.elderblaze.core.Companion.CONFUSED, 5);
            if (s == 3) g.setMateState(local.elderblaze.core.Companion.UNSEEN, 5);
            if (s == 4) m.asleep = true;
            if (s == 5) m.confused = true;
            if (s == 6) g.dazeAdventurer(true, false, 5);
            if (s == 7) g.dazeAdventurer(true, true, 5);
            if (s == 8) g.dazeAdventurer(false, false, 5);
            // the first Z is tiny; the second picture of a mark is there after four ticks
            int[] now = round(h, g);
            int blue = bluer(now, before), all = differ(now, before);
            boolean ok = s <= 1 || s == 6 || s == 7 ? blue > 150 : all > 5 && blue < 150;
            if (ok) others++;
            else bad += " case " + s + ": " + blue + " blue of " + all;
            h.save(g, out, "92-looks-other-" + s + ".png");
        }
        check(others == 9, "the companion, an adventurer and monsters show their states too: " + others + " of 9" + bad);

        // a real Ice Monster: the blue comes when its blow has landed, not before, and goes when the hero can move again
        int frozen = 0, early = 0, thawed = 0;
        for (long seed = 1; seed < 60 && frozen < 8; seed++) {
            Game g = plain(args, 4100 + seed);
            g.leaveSquire();
            Monster m = setTarget(g, 8, 1);
            if (m == null) continue;
            m.asleep = false;
            m.maxHp = m.hp = 500;
            for (int t = 0; t < 12 && !g.statusName().equals("frozen") && g.inDungeon(); t++) {
                settleReady(g);
                g.setHp(90);
                g.search();
                if (!g.statusName().equals("frozen")) continue;
                frozen++;
                if (g.heroLooks() != 0) early++;
                g.clearMonsters();
                boolean blue = false;
                int late = 0;
                for (int i = 0; i < 3000 && g.inDungeon() && (g.statusName().equals("frozen") || i - late < 60); i++) {
                    if (g.statusName().equals("frozen")) late = i;
                    if ((g.heroLooks() & Game.LOOKS_FROZEN) != 0) blue = true;
                    g.tick(16);
                }
                if (blue && g.heroLooks() == 0) thawed++;
                else System.out.println("  seed " + seed + " blue " + blue + " then " + g.heroLooks() + " " + g.statusName() + " " + g.inDungeon());
            }
        }
        check(frozen >= 5 && early == 0 && thawed == frozen, "an Ice Monster's blow: the hero turns to ice when it has landed and is itself again after: "
                + thawed + " of " + frozen + ", " + early + " too early");

        // a weapon given to the companion by touch alone: item window, its row, the last command
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 71);
        g.tap(320, 245);
        g.clearMonsters();
        settleReady(g);
        Item.Thing sword = g.giveItem(1);
        int row = g.pack().indexOf(sword);
        on(g, "item");
        on(g, "row" + row);
        h.save(g, out, "93-feed-weapon.png");
        on(g, "cmd" + (g.menuSize() - 1));
        settleReady(g);
        check(!g.pack().contains(sword) && g.mate().bag.contains(sword), "a spare weapon goes to the companion by touch: item, its row, the last command");
        h.save(g, out, "94-fed-weapon.png");
    }

    /**
     * Everybody walks alone: a person met in the dungeon is let wander for a long time on many floors, and has to
     * keep reaching what it makes for. One that goes round a fire, a sign or a corner for ever shows up here.
     */
    private static void walkAloneChecks(String[] args) throws Exception {
        int[] types = {Game.BAIAN, Game.FEI, Game.TAMER, Game.WINO, Game.WANDERER};
        int walks = 0, stuck = 0, still = 0, goals = 0;
        String first = "";
        for (int seed = 0; seed < 120; seed++) {
            Game g = new Game(new Harness(new File(args[0])), seed);
            g.tap(320, 245);
            g.goToFloor(1 + seed % 24);
            g.clearMonsters();
            Dungeon d = g.dungeon();
            java.util.Random r = new java.util.Random(seed);
            int x, y;
            do {
                x = r.nextInt(Dungeon.SIZE);
                y = r.nextInt(Dungeon.SIZE);
            } while (!d.walkable(x, y) || d.region(x, y) < 100 || (x == g.playerX() && y == g.playerY()));
            g.putAdventurer(types[seed / 24], x, y);
            g.setWanted(false);
            Monster n = g.adventurer();
            walks++;
            int since = 0, tx = -9, ty = -9, stood = 0;
            for (int t = 0; t < 1000; t++) {
                int ox = n.x, oy = n.y;
                g.letAdventurerAct();
                if (g.adventurer() != n) break;
                stood = n.x == ox && n.y == oy ? stood + 1 : 0;
                if (n.targetX != tx || n.targetY != ty) {
                    tx = n.targetX;
                    ty = n.targetY;
                    since = 0;
                    goals++;
                } else {
                    since++;
                }
                if (stood == 30) {
                    still++;
                    break;
                }
                if (since == 250) {
                    stuck++;
                    if (first.isEmpty()) first = ", first: seed " + seed + " at " + n.x + "," + n.y + " for " + tx + "," + ty;
                    break;
                }
            }
        }
        check(stuck == 0 && still == 0 && goals > walks * 10, "people left to walk alone for 1000 turns keep getting where they are going: "
                + walks + " walks, " + goals + " goals, " + stuck + " went round in circles, " + still + " stood still" + first);
        // (a passage with no cell of its own takes another's mouths; the few joined only to others like it have none, as in the original)
        int wall = 0, mouths = 0, none = 0;
        for (long seed = 1; seed <= 1000; seed++) {
            Dungeon d = new Dungeon(seed);
            for (int p = 0; p < d.passageCount(); p++) {
                int[] e = d.passageEnds(p);
                mouths += 2;
                int bad = (d.walkable(e[0], e[1]) ? 0 : 1) + (d.walkable(e[2], e[3]) ? 0 : 1);
                if (bad == 0) continue;
                if (cellIn(d, p)) wall += bad;
                else none += bad;
            }
        }
        check(wall == 0 && none < mouths / 100, "the mouths of a passage are cells one can stand on: " + wall + " of " + mouths
                + " in a wall, and " + none + " more of passages that have no floor of their own");
    }

    /** Somebody after the hero, or in their company, finds the way to them on any floor, and by their own facing. */
    private static void findHeroChecks(String[] args) throws Exception {
        int walks = 0, lost = 0, slow = 0, turned = 0;
        String first = "";
        for (int seed = 1; seed <= 100; seed++) {
            Game g = new Game(new Harness(new File(args[0])), seed);
            g.tap(320, 245);
            g.goToFloor(1 + seed % 25);
            g.clearMonsters();
            g.leaveSquire();
            Dungeon d = g.dungeon();
            java.util.Random r = new java.util.Random(seed);
            for (int k = 0; k < 4; k++) {
                int[] c = new int[4];
                for (int i = 0; i < 4; i += 2) {
                    do {
                        c[i] = r.nextInt(Dungeon.SIZE);
                        c[i + 1] = r.nextInt(Dungeon.SIZE);
                    } while (!d.walkable(c[i], c[i + 1]));
                }
                int need = d.path(c[0], c[1], c[2], c[3]).size();
                if (need < 5) continue;
                g.placeHero(c[2], c[3]);
                g.clearMonsters();
                g.putAdventurer(k % 2 == 0 ? Game.BAIAN : Game.WANDERER, c[0], c[1]);
                g.angerAdventurer();
                Monster n = g.adventurer();
                walks++;
                int t = 0;
                while (t < 4 * need + 100 && Math.max(Math.abs(n.x - c[2]), Math.abs(n.y - c[3])) > 1) {
                    g.setHp(90);
                    g.letAdventurerAct();
                    t++;
                }
                if (t == 4 * need + 100) {
                    lost++;
                    if (first.isEmpty()) first = ", first: seed " + seed + " " + java.util.Arrays.toString(c);
                } else if (t > 3 * need + 20) slow++;
            }
        }
        check(walks > 300 && lost == 0 && slow < walks / 20, "somebody after the hero finds the way to them on every floor: "
                + walks + " walks, " + lost + " never arrived, " + slow + " took very long" + first);
        // the first steps toward a hero in a passage do not hang on where the hero looks (0x42875c)
        int asked = 0;
        for (int seed = 1; seed <= 60; seed++) {
            String was = null;
            for (int look = 0; look < 8; look += 2) {
                Game g = new Game(new Harness(new File(args[0])), seed);
                g.tap(320, 245);
                g.goToFloor(1 + seed % 25);
                g.clearMonsters();
                g.leaveSquire();
                Dungeon d = g.dungeon();
                java.util.Random r = new java.util.Random(seed);
                int x, y, hx, hy;
                do {
                    x = r.nextInt(Dungeon.SIZE);
                    y = r.nextInt(Dungeon.SIZE);
                } while (!d.walkable(x, y) || d.region(x, y) < 100);
                do {
                    hx = r.nextInt(Dungeon.SIZE);
                    hy = r.nextInt(Dungeon.SIZE);
                } while (!d.walkable(hx, hy) || d.region(hx, hy) >= 100 || d.region(hx, hy) < 0);
                g.placeHero(hx, hy);
                g.lookTo(look);
                g.clearMonsters();
                g.putAdventurer(Game.BAIAN, x, y);
                g.angerAdventurer();
                g.letAdventurerAct();
                String now = g.adventurer().wayX + "," + g.adventurer().wayY;
                if (was == null) was = now;
                else {
                    asked++;
                    if (!was.equals(now)) turned++;
                }
            }
        }
        check(asked == 180 && turned == 0, "which way somebody takes to the hero does not hang on where the hero looks: " + turned + " of " + asked + " changed");
    }

    private static boolean cellIn(Dungeon d, int region) {
        for (int x = 0; x < Dungeon.SIZE; x++)
            for (int y = 0; y < Dungeon.SIZE; y++) if (d.region(x, y) == region && d.walkable(x, y)) return true;
        return false;
    }

    private static void causeFirstChecks(String[] args, File out) throws Exception {
        int[] waved = new int[13], thrown = new int[13];
        int early = 0, wrong = 0, sets = 0, changed = 0, gone = 0, slept = 0;
        for (int staff = 0; staff < 13; staff++) {
            for (long seed = 9800; seed < 9804; seed++) {
                for (int way = 0; way < 2; way++) {
                    Game g = plain(args, seed);
                    g.leaveSquire(); // nobody to make small talk while the lines are counted
                    Monster m = setTarget(g, 18, 3);
                    if (m == null) continue;
                    m.maxHp = m.hp = 500;
                    m.asleep = staff != 6;
                    int x = m.x, y = m.y;
                    boolean asleep = m.asleep;
                    Item.Thing it = g.giveItem(Item.FIRST_STAFF + staff);
                    it.charges = 5;
                    int lines = g.recentMessages().size();
                    long land;
                    if (way == 0) {
                        g.useItem(g.pack().indexOf(it));
                        lines = g.recentMessages().size();
                        g.target(x, y);
                        land = g.clock() + (8 + 6 + 8) * 50;
                        // an adventurer about may call out at any time
                        if (g.adventurer() != null) lines = 99;
                    } else {
                        g.throwItem(g.pack().indexOf(it));
                        land = g.clock() + (6 + 8) * 50;
                        // the line that it is thrown is said at once
                        lines = 99;
                    }
                    boolean replaced = !g.monsters().contains(m), moved = m.x != x || m.y != y, asleepNow = m.sleeping();
                    sets++;
                    int e = early(g, m, x, y, asleep, land - 60, lines);
                    if (e > 0) {
                        early++;
                        (way == 0 ? waved : thrown)[staff]++;
                    }
                    for (int i = 0; i < 10; i++) g.tick(10);
                    if (g.clock() < land + 700 && replaced) {
                        boolean seen = !g.shownThere(m) && g.monsters().size() == 1 && g.shownThere(g.monsters().get(0));
                        if (seen) changed++;
                        else wrong++;
                    } else if (moved) {
                        if (g.shownAt(m)[0] == m.x && g.shownAt(m)[1] == m.y) gone++;
                        else wrong++;
                    } else if (staff == 6 && asleepNow) {
                        if (g.shownAsleep(m)) slept++;
                        else wrong++;
                    }
                }
            }
        }
        check(sets > 60 && early == 0 && wrong == 0 && changed >= 3 && gone >= 3 && slept >= 3,
                "staffs: a monster looks as it did until the staff's light has struck it, then the change shows: " + early + " of " + sets + " early (waved "
                        + java.util.Arrays.toString(waved) + ", thrown " + java.util.Arrays.toString(thrown) + "), " + changed + " changed, " + gone + " sent away, " + slept + " asleep, " + wrong + " wrong after");

        // the transforming staff frame by frame, to look at
        Harness sh = new Harness(new File(args[0]));
        Game s = new Game(sh, 9801);
        s.tap(320, 245);
        s.clearMonsters();
        settleReady(s);
        Monster sm = setTarget(s, 18, 3);
        if (sm != null) {
            Item.Thing it = s.giveItem(Item.FIRST_STAFF + 4);
            it.charges = 5;
            s.useItem(s.pack().indexOf(it));
            s.target(sm.x, sm.y);
            long from = s.clock();
            int n = 0;
            for (int at : new int[]{200, 550, 900, 1050, 1200}) {
                while (s.clock() < from + at) s.tick(10);
                sh.save(s, out, "90-transform-" + n++ + ".png");
            }
        }

        // an adventurer sent away, and one beaten by a bolt: it stands until then, and what it carried falls after it has fallen
        int sent = 0, sentEarly = 0, beaten = 0, dropEarly = 0;
        for (long seed = 9810; seed < 9818; seed++) {
            Game g = facing(args, seed, Game.BAIAN, 3);
            if (g == null) continue;
            Monster foe = g.adventurer();
            int x = foe.x, y = foe.y;
            Item.Thing it = g.giveItem(Item.FIRST_STAFF);
            it.charges = 5;
            g.useItem(g.pack().indexOf(it));
            g.target(x, y);
            long land = g.clock() + 22 * 50;
            if (foe.x != x || foe.y != y) {
                sent++;
                if (early(g, foe, x, y, false, land - 60, 99) > 0) sentEarly++;
            }
            g = facing(args, seed, Game.BAIAN, 3);
            foe = g.adventurer();
            foe.hp = 1;
            it = g.giveItem(Item.FIRST_STAFF + 3);
            it.charges = 5;
            java.util.List<Item.Thing> before = new java.util.ArrayList<>(g.lyingItems());
            g.useItem(g.pack().indexOf(it));
            g.target(foe.x, foe.y);
            land = g.clock() + 22 * 50;
            if (foe.dyingAt < 0) continue;
            beaten++;
            boolean soon = foe.dyingAt < land - 1;
            while (g.clock() < land + 580) {
                for (Item.Thing t : g.lyingItems()) if (!before.contains(t) && g.thingShown(t)) soon = true;
                g.tick(10);
            }
            if (soon) dropEarly++;
        }
        check(sent >= 3 && sentEarly == 0 && beaten >= 4 && dropEarly == 0, "staffs at an adventurer: gone (" + sent + ", " + sentEarly
                + " early) or fallen (" + beaten + ", " + dropEarly + " early) only when the light has struck");

        // the wizard's sleep, and the companion's lights
        int put = 0, putEarly = 0, lights = 0, lightEarly = 0, healed = 0, healEarly = 0;
        for (long seed = 9820; seed < 9830; seed++) {
            Game w = classGame(args, seed, Game.WIZARD, null);
            w.addExp(1300);
            settleReady(w);
            Monster m = setTarget(w, 19, 3);
            if (m != null) {
                m.maxHp = m.hp = 300;
                m.asleep = false;
                w.chooseSpell(0);
                long from = w.clock();
                w.rangedAt(m.x, m.y);
                if (m.sleeping()) {
                    put++;
                    if (early(w, m, m.x, m.y, false, from + 340, 99) > 0) putEarly++;
                    for (int i = 0; i < 12; i++) w.tick(10);
                    if (!w.shownAsleep(m)) putEarly++;
                }
            }
            for (int ability = 13; ability < 15; ability++) {
                Game g = plain(args, seed);
                m = setTarget(g, 18, 3);
                if (m == null || !g.squireAlive()) continue;
                m.asleep = false;
                int x = m.x, y = m.y, dist = Math.max(Math.abs(x - g.squire().x), Math.abs(y - g.squire().y));
                g.mateCastAt(ability, m);
                lights++;
                if (early(g, m, x, y, false, g.clock() + (2 * dist + 8) * 50 - 30, g.recentMessages().size()) > 0) lightEarly++;
            }
            Game g = plain(args, seed);
            if (!g.squireAlive()) continue;
            g.setCh(20);
            int shown = g.shownCh();
            g.mateCastAt(6, null);
            if (g.ch() > 20) {
                healed++;
                if (g.shownCh() != shown) healEarly++;
                for (int i = 0; i < 60; i++) g.tick(16);
                if (g.shownCh() != g.ch()) healEarly++;
            }
        }
        check(put >= 6 && putEarly == 0, "the wizard's sleep spell: the sleeper's mark comes when the spell has played (" + put + " put to sleep, " + putEarly + " wrong)");
        check(lights >= 10 && lightEarly == 0 && healed >= 3 && healEarly == 0, "the companion's lights: what they do shows when they arrive (" + lights + " at monsters, "
                + lightEarly + " early; " + healed + " at the hero, " + healEarly + " wrong)");

        // a kill: the blow, the fall, and only then the experience and what it leaves
        int kills = 0, killEarly = 0;
        for (long seed = 9840; seed < 9860; seed++) {
            Game g = plain(args, seed);
            Monster m = setTarget(g, 40, 1);
            if (m == null) continue;
            m.hp = 1;
            Item.Thing it = g.giveItem(68);
            m.carried = new Item.Thing(it.kind);
            int level = g.level();
            java.util.List<Item.Thing> before = new java.util.ArrayList<>(g.lyingItems());
            long from = g.clock();
            g.walkTo(m.x, m.y);
            for (int i = 0; i < 40 && m.dyingAt < 0; i++) g.tick(10);
            if (m.dyingAt < 0 || g.level() == level) continue;
            kills++;
            boolean soon = m.dyingAt - from < 150;
            while (g.clock() < m.dyingAt + 580) {
                if (g.shownLevel() != level) soon = true;
                for (Item.Thing t : g.lyingItems()) if (!before.contains(t) && g.thingShown(t)) soon = true;
                g.tick(10);
            }
            for (int i = 0; i < 6; i++) g.tick(10);
            if (g.shownLevel() != g.level()) soon = true;
            for (Item.Thing t : g.lyingItems()) if (!g.thingShown(t)) soon = true;
            if (soon) killEarly++;
        }
        check(kills >= 8 && killEarly == 0, "a kill: the level and what the monster leaves show after it has fallen (" + kills + " kills, " + killEarly + " wrong)");

        // a thief is still beside the hero while its hand is out, and gone after
        int thefts = 0, theftEarly = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Game g = arena(args, seed, 11, 1, null);
            if (g == null) continue;
            g.addGold(5000);
            Monster m = g.monsters().get(0);
            int x = m.x, y = m.y;
            for (int i = 0; i < 4000 && g.gold() >= 5000; i++) {
                x = m.x;
                y = m.y;
                if (g.ready()) g.search();
                if (g.gold() >= 5000) g.tick(10);
            }
            if (g.gold() >= 5000 || (m.x == x && m.y == y)) continue;
            thefts++;
            long seen = m.attackedAt + 400;
            if (g.clock() < seen - 100 && Math.max(Math.abs(g.shownAt(m)[0] - g.playerX()), Math.abs(g.shownAt(m)[1] - g.playerY())) > 1) theftEarly++;
            while (g.clock() < seen + 30) g.tick(10);
            if (g.shownAt(m)[0] != m.x || g.shownAt(m)[1] != m.y) theftEarly++;
        }
        check(thefts >= 6 && theftEarly == 0, "a thief vanishes with the gold after its hand has gone out, not before (" + thefts + " thefts, " + theftEarly + " wrong)");
    }
    static void flightChecks(String[] args) {
        // a heal potion: no hit points, but it counts as struck; a level potion does not
        int heals = 0, same = 0, freed = 0, woke = 0, sleptOn = 0, levels = 0, undisturbed = 0, rocks = 0, rockSlept = 0, flew = 0, landed = 0;
        for (long seed = 9600; seed < 9640; seed++) {
            Game g = plain(args, seed);
            Monster m = setTarget(g, 18, 3);
            if (m == null) continue;
            m.maxHp = m.hp = 500;
            m.held = true;
            g.throwItem(g.pack().indexOf(g.giveItem(Item.FIRST_POTION + 2 + (int) (seed % 2))));
            boolean air = g.thingInFlight();
            int hpAfter = m.hp;
            for (int i = 0; i < 40; i++) g.tick(16);
            if (!m.held) {
                // it hit
                heals++;
                if (hpAfter == 500) same++;
                freed++;
                if (!m.asleep) woke++;
                if (air) flew++;
                if (!g.thingInFlight()) landed++;
            }
            // put to sleep for a time, the same potion leaves it asleep
            Game t = plain(args, seed);
            Monster ts = setTarget(t, 18, 2);
            if (ts != null) {
                ts.maxHp = ts.hp = 500;
                ts.asleep = false;
                ts.timedSleep = true;
                ts.timer = 9;
                ts.held = true;
                t.throwItem(t.pack().indexOf(t.giveItem(Item.FIRST_POTION + 3)));
                if (!ts.held && ts.timedSleep) sleptOn++;
                else if (!ts.held) sleptOn -= 100;
            }
            // the level potion leaves a sleeper asleep
            Game l = plain(args, seed);
            Monster ls = setTarget(l, 18, 2);
            if (ls != null) {
                ls.maxHp = ls.hp = 500;
                ls.level = 5;
                int level = ls.level;
                l.throwItem(l.pack().indexOf(l.giveItem(Item.FIRST_POTION + 5)));
                if (ls.level > level) {
                    levels++;
                    if (ls.asleep) undisturbed++;
                }
            }
            // a plain thing at one put to sleep for a time hurts and leaves it asleep
            Game r = plain(args, seed);
            Monster rs = setTarget(r, 18, 2);
            if (rs != null) {
                rs.maxHp = rs.hp = 500;
                rs.asleep = false;
                rs.timedSleep = true;
                rs.timer = 9;
                r.throwItem(r.pack().indexOf(r.giveItem(9)));
                if (rs.hp < 500) {
                    rocks++;
                    if (rs.timedSleep) rockSlept++;
                }
            }
        }
        check(heals >= 10 && same == heals && woke == heals && flew == heals && landed == heals,
                "a heal potion thrown at a monster gives no hit points but counts as struck: " + heals + " hits, " + woke + " woken, hold ended " + freed
                        + "; the thing is in the air first (" + flew + ") and down within a second (" + landed + ")");
        check(sleptOn >= 10, "the same potion leaves one put to sleep for a time asleep: " + sleptOn);
        check(levels >= 3 && undisturbed == levels, "a level potion thrown at a sleeper does not wake it: " + undisturbed + " of " + levels);
        check(rocks >= 10 && rockSlept == rocks, "a plain thing thrown at one put to sleep for a time leaves it asleep: " + rockSlept + " of " + rocks);

        // a monster's confusion ends without a word
        Game c = plain(args, 9650);
        Monster cm = setTarget(c, 18, 4);
        boolean quiet = cm != null;
        if (cm != null) {
            cm.asleep = false;
            cm.confused = true;
            cm.timer = 4;
            c.setHp(99);
            passTurns(c, 6);
            quiet = !cm.confused && !heard(c, String.format(Lang.get(0, Lang.TIMER_CLEAR), "").trim());
        }
        check(quiet, "a monster's confusion runs out without a line (the original writes one and never shows it)");
    }

    /**
     * Fei's 24 places (0x42d990, 0x41e093), Baian's parting gift (0x42bb8f) and when the walk to the next shop is
     * offered (0x429560), read on 2026-12-22.
     */
    static void packAndEscortChecks(String[] args) {
        // Fei come to buy with all 24 places taken throws away what is in the last, sale or no sale; come to sell she keeps it
        int buys = 0, thrown = 0, refilled = 0, sells = 0, keptAll = 0;
        for (long seed = 100; seed < 500 && (buys < 4 || sells < 4); seed++) {
            Game f = meet(args, seed, Game.FEI, null, null);
            if (f == null) continue;
            Item.Thing filler = f.giveItem(68);
            while (f.adventurerPack().size() < 24) f.adventurerPack().add(new Item.Thing(filler.kind));
            Item.Thing last = f.adventurerPack().get(23);
            f.search();
            okAll(f);
            if (!f.asking()) continue;
            if (f.askedTopic() == 4) {
                sells++;
                if (f.adventurerPack().size() == 24 && f.adventurerPack().contains(last)) keptAll++;
            } else if (f.askedTopic() == 5) {
                buys++;
                if (f.adventurerPack().size() == 23 && !f.adventurerPack().contains(last)) thrown++;
                yes3(f);
                okAll(f);
                if (f.adventurerPack().size() == 24 && !f.adventurerPack().contains(last)) refilled++;
            }
        }
        check(buys >= 4 && thrown == buys && refilled == buys && sells >= 4 && keptAll == sells,
                "Fei with full hands throws away her last thing when she comes to buy, and what she buys takes its place: " + thrown + " and "
                        + refilled + " of " + buys + "; selling she keeps it: " + keptAll + " of " + sells);

        // a thing given or sold leaves its place empty, and the next thing taken goes into the first empty place
        Game g = meet(args, 100, Game.FEI, null, null);
        Item.Thing fill = g.giveItem(68);
        while (g.adventurerPack().size() < 24) g.adventurerPack().add(new Item.Thing(fill.kind));
        Monster fei = g.adventurer();
        int way = -1;
        for (int d = 0; d < 8 && way < 0; d++) {
            int x = fei.x + Dungeon.DX[d], y = fei.y + Dungeon.DY[d];
            if (g.dungeon().walkable(x, y) && !(x == g.playerX() && y == g.playerY()) && (g.squire() == null || g.squire().x != x || g.squire().y != y)) way = d;
        }
        boolean left = false, taken = false, gold = false;
        if (way >= 0) {
            int fx = fei.x, fy = fei.y, tx = fx + Dungeon.DX[way], ty = fy + Dungeon.DY[way];
            Item.Thing lies = new Item.Thing(fill.kind);
            g.layAt(lies, tx, ty);
            g.adventurerStep(way);
            // all 24 taken: she walks over it and it stays where it lies (0x41e093)
            left = fei.x == tx && fei.y == ty && g.lyingItems().contains(lies) && g.adventurerPack().size() == 24;
            g.adventurerStep((way + 4) % 8);
            g.adventurerPack().remove(5);
            g.adventurerStep(way);
            taken = !g.lyingItems().contains(lies) && g.adventurerPack().size() == 24 && g.adventurerPack().contains(lies);
        }
        check(way >= 0 && left && taken, "an adventurer with all 24 places taken leaves a thing lying, and takes it once a place is free: " + left + taken);

        // Baian's parting gift carries the plus or the curse of the piece its generator rolled (0x42bbba..0x42be19)
        Game b = plain(args, 8800);
        int cursed = 0, better = 0, bare = 0, wrong = 0, lowCursed = 0, lowWrong = 0, top = 0;
        for (int i = 0; i < 600; i++) {
            Item.Thing gift = b.baianGiftFor(12);
            if (gift.kind.id != 40 && gift.kind.id != 25) wrong++;
            if (gift.cursed && gift.plus == -1) cursed++;
            else if (gift.plus > 0) better++;
            else if (gift.plus == 0 && !gift.cursed) bare++;
            else wrong++;
            top = Math.max(top, gift.plus);
        }
        for (int i = 0; i < 300; i++) {
            Item.Thing gift = b.baianGiftFor(2);
            if (gift.kind.id != 27) lowWrong++;
            if (gift.cursed && gift.plus == -1) lowCursed++;
        }
        check(wrong == 0 && cursed >= 60 && cursed <= 180 && better >= 50 && better <= 180 && bare >= 300 && lowWrong == 0 && lowCursed >= 20 && lowCursed <= 100,
                "Baian's gift keeps the plus or curse its generator rolled: of 600 at depth 12, " + cursed + " cursed -1, " + better + " with a plus (to +" + top
                        + "), " + bare + " plain; of 300 hard leather armours, " + lowCursed + " cursed");

        // the walk to the next shop is his subject one turn in ten, chosen afresh each turn, and never once the
        // floor's dealing is done (0x429560 at 0x432b66)
        String liked = "900:2:0:0;900:2:0:0;900:2:0:0;900:2:0:0;900:2:0:0;500:0:0:0";
        int turns = 0, walk = 0, after = 0, games = 0;
        for (long seed = 1; seed <= 8; seed++) {
            Game eg = meet(args, seed, Game.BAIAN, null, "m2|4||0|0|0|0|0|0|0||" + liked + "|0|1");
            if (eg == null) continue;
            games++;
            for (int t = 0; t < 100 && eg.inDungeon(); t++) {
                eg.setTalked(false);
                eg.clearMonsters();
                eg.search();
                turns++;
                if (eg.escortOffered() || (eg.asking() && eg.askedTopic() == 9)) walk++;
                if (eg.asking()) on(eg, "no");
            }
            eg.setTalked(true);
            for (int t = 0; t < 60 && eg.inDungeon(); t++) {
                eg.clearMonsters();
                eg.search();
                if (eg.escortOffered() || (eg.asking() && eg.askedTopic() == 9)) after++;
                if (eg.asking()) on(eg, "no");
            }
        }
        check(games >= 6 && walk >= turns / 25 && walk <= turns / 5 && after == 0,
                "the walk to the next shop is the subject about one turn in ten (" + walk + " of " + turns + "), and never after the floor's dealing (" + after + ")");
    }

    /** What Baian asks for (0x42a990, 0x42ac90) and the companion's ability lines (0x4388b0, 0x438c30, 0x439140), read on 2026-12-22. */
    static void baianAndMateChecks(String[] args) {
        // his request: never a worn thing, never a cursed one
        int requests = 0, clean = 0;
        for (long seed = 1; seed <= 40; seed++) {
            Game g = meet(args, seed, Game.BAIAN, null, "m2|30||0|0|0|0|0|0|0||");
            if (g == null) continue;
            g.giveItem(68).cursed = true;
            g.giveItem(69);
            g.search();
            okAll(g);
            if (!g.asking() || g.askedTopic() != 2) continue;
            requests++;
            Item.Thing t = g.askedThing();
            if (!g.heroWears(t) && !t.cursed) clean++;
        }
        check(requests >= 10 && clean == requests, "Baian never asks for a worn thing or a cursed one: " + clean + " of " + requests);

        // the Elder Blaze is asked for like anything else: here it is the only thing he may name
        int bladeAsked = 0, asks = 0;
        for (long seed = 41; seed <= 70; seed++) {
            Game g = meet(args, seed, Game.BAIAN, null, "m2|30||0|0|0|0|0|0|0||");
            if (g == null) continue;
            for (Item.Thing t : g.pack()) if (!g.heroWears(t)) t.cursed = true;
            Item.Thing blade = g.giveItem(0);
            g.search();
            okAll(g);
            if (!g.asking() || g.askedTopic() != 2) continue;
            asks++;
            if (g.askedThing() == blade) bladeAsked++;
        }
        check(asks >= 10 && bladeAsked == asks, "Baian can ask for the Elder Blaze: " + bladeAsked + " of " + asks);

        // his swap can name a thing the hero is wearing: it comes off, and each thing takes the other's place
        int swaps = 0, wornNamed = 0, cameOff = 0;
        for (long seed = 1; seed <= 80; seed++) {
            Game g = meet(args, seed, Game.BAIAN, null, null);
            if (g == null) continue;
            g.search();
            okAll(g);
            if (!g.asking() || g.askedTopic() != 3) continue;
            swaps++;
            Item.Thing mine = g.askedThing(), his = g.offeredThing();
            if (!g.heroWears(mine)) continue;
            wornNamed++;
            int at = g.pack().indexOf(mine), place = g.adventurerPack().indexOf(his);
            yes(g);
            okAll(g);
            // (a thing of a kind that piles may have gone into a pile the hero already had, when the packs were tidied)
            boolean inPlace = g.pack().indexOf(his) == at || !g.pack().contains(his);
            if (!g.heroWears(mine) && g.weapon() != mine && g.armour() != mine && inPlace && g.adventurerPack().indexOf(mine) == place) cameOff++;
        }
        check(swaps >= 10 && wornNamed >= 2 && cameOff == wornNamed, "Baian's swap can name a worn thing, which comes off and changes places with his: "
                + cameOff + " of " + wornNamed + " worn, in " + swaps + " swaps");

        // the companion's abilities each say their own line, and one with nothing to work on says nothing
        Game c = plain(args, 8900);
        String mate = c.companionName();
        c.setHp(1);
        c.mateAbility(5, null, -1, -1);
        boolean heal = heard(c, String.format(Lang.get(0, Lang.MA_HEAL_CAST), mate)) && heard(c, " recovers ") && c.heroHp() > 1;
        int said = c.recentMessages().size();
        c.mateAbility(8, null, -1, -1);
        c.mateAbility(9, null, c.playerX(), c.playerY());
        c.mateAbility(17, null, -1, -1);
        boolean silent = c.recentMessages().size() == said;
        Item.Thing potion = c.giveItem(68), sword = c.giveItem(9);
        for (Item.Thing t : c.pack()) if (t != potion && t != sword) c.learn(t);
        c.mateAbility(15, null, -1, -1);
        c.mateAbility(15, null, -1, -1);
        boolean known = !c.unknown(potion) && !c.unknown(sword) && heard(c, String.format(Lang.get(0, Lang.MA_ID_CAST), mate))
                && heard(c, " is identified as ") && heard(c, String.format(Lang.get(0, Lang.MA_ID_WAS), sword.kind.name[0]));
        int sealed = 0, nothing = 0, wrong = 0;
        for (int kind = 1; kind <= 40; kind++) {
            Monster m = c.putMonster(kind, c.playerX() + 2, c.playerY());
            boolean special = (m.ability & 0xabfcd3) != 0;
            c.mateAbility(12, m, -1, -1);
            String line = c.lastMessage();
            if (special && line.equals(String.format(Lang.get(0, Lang.MA_SEAL), m.kind.name[0])) && (m.ability & 0xabfcd3) == 0) sealed++;
            else if (!special && line.equals(Lang.get(0, Lang.MA_NOTHING))) nothing++;
            else wrong++;
            c.clearMonsters();
        }
        boolean old = false;
        for (String line : c.recentMessages()) old |= line.contains(" uses ");
        check(heal && silent && known && sealed >= 3 && nothing >= 3 && wrong == 0 && !old,
                "the companion's abilities say their own lines: heal " + heal + ", nothing to do says nothing " + silent + ", identify " + known
                        + ", seal " + sealed + " sealed and " + nothing + " \"Nothing happens!\"");
    }

    /**
     * The smaller notes, read on 2026-12-22: an adventurer's state ending (0x431ee7), the monsters' one-byte timer
     * (0x426431), piles and the pack tidy (0x41df4e, 0x41f6e0), the regard brought back within 1000 each turn (0x4276bf).
     */
    static void smallNoteChecks(String[] args) {
        // an adventurer's state ends with its own line, named
        Game cg = meet(args, 9202, Game.FEI, null, null);
        cg.setTalked(true);
        cg.leaveSquire();   // the companion's blow would wake them first, now that they are an enemy
        cg.useItem(cg.pack().indexOf(cg.giveItem(Item.FIRST_SCROLL + 6)));
        for (int i = 0; i < 10; i++) cg.tick(16);
        okAll(cg);
        boolean was = cg.adventurerStill();
        String name = cg.adventurerName();
        for (int t = 0; t < 120 && cg.adventurerStill() && cg.inDungeon(); t++) {
            cg.clearMonsters();
            cg.setHp(cg.heroMaxHp());
            cg.search();
            settleReady(cg);
            okAll(cg);
        }
        boolean line = heard(cg, String.format(Lang.SAID[Lang.OFF_WAKE][0], name)) || heard(cg, String.format(Lang.SAID[Lang.OFF_MOVE][0], name));
        check(was && !cg.adventurerStill() && line, "an adventurer's state ends with its own line: \"" + cg.lastMessage() + "\"");

        // a monster's timer is one byte: counted down from 0 it stands at 255, and is back at 0 after 256 turns
        Game tg = plain(args, 9000);
        // (out in the rock at the map's corner, where nothing can reach it; held, it only counts)
        Monster held = tg.putMonster(13, 1, 1);
        held.held = true;
        held.hp = held.maxHp = 9999;
        tg.search();
        settleReady(tg);
        int afterOne = held.timer, low = 255, turnsRound = 1;
        boolean down = true;
        while (held.timer != 0 && turnsRound < 400 && tg.inDungeon()) {
            int stood = held.timer;
            tg.setHp(tg.heroMaxHp());
            tg.search();
            settleReady(tg);
            turnsRound++;
            down &= held.timer == stood || held.timer == stood - 1;
            low = Math.min(low, held.timer);
        }
        check(afterOne == 255 && held.timer == 0 && down, "a monster's timer goes round: " + afterOne + " after its first count, down one at a time to "
                + low + ", never below");

        // piles: daggers, scrolls and food join a pile of their kind when picked up, while the two stay under 100
        Game pg = plain(args, 9001);
        Item.Thing scroll = pg.giveItem(108), potion = pg.giveItem(68), knives = pg.giveItem(6);
        knives.count = 60;
        int places = pg.pack().size();
        pg.layAt(new Item.Thing(scroll.kind), pg.playerX(), pg.playerY());
        pg.takeHere();
        boolean scrolls = scroll.count == 2 && pg.pack().size() == places;
        pg.layAt(new Item.Thing(potion.kind), pg.playerX(), pg.playerY());
        pg.takeHere();
        boolean potions = potion.count == 1 && pg.pack().size() == places + 1;
        Item.Thing more = new Item.Thing(knives.kind);
        more.count = 50;
        pg.layAt(more, pg.playerX(), pg.playerY());
        pg.takeHere();
        boolean tooMany = knives.count == 60 && pg.pack().contains(more);
        Item.Thing few = new Item.Thing(knives.kind);
        few.count = 30;
        pg.layAt(few, pg.playerX(), pg.playerY());
        pg.takeHere();
        boolean joined = knives.count == 90 && more.count == 50 && !pg.pack().contains(few);
        // a full pack still takes what joins a pile
        while (pg.pack().size() < 24) pg.giveItem(69);
        Item.Thing third = new Item.Thing(scroll.kind);
        pg.layAt(third, pg.playerX(), pg.playerY());
        pg.takeHere();
        boolean whenFull = scroll.count == 3 && pg.pack().size() == 24 && !pg.lyingItems().contains(third);
        check(scrolls && potions && tooMany && joined && whenFull, "things picked up join a pile of their kind under 100: scrolls " + scrolls
                + ", potions apart " + potions + ", 60 + 50 kept apart " + tooMany + ", 60 + 30 joined " + joined + ", into a full pack " + whenFull);

        // the tidy gathers two piles of one kind that came some other way, at the end of the turn
        Game dg = plain(args, 9002);
        Item.Thing one = dg.giveItem(110), two = dg.giveItem(110), three = dg.giveItem(69), four = dg.giveItem(69);
        int before = dg.pack().size();
        dg.search();
        settleReady(dg);
        check(one.count == 2 && !dg.pack().contains(two) && dg.pack().contains(three) && dg.pack().contains(four) && dg.pack().size() == before - 1,
                "the pack is tidied each turn: two scrolls of a kind become one pile, two potions stay apart");

        // an adventurer walking over a thing of a kind it holds adds it to that pile, even with every place taken
        Game ag = meet(args, 100, Game.FEI, null, null);
        Item.Thing filler = ag.giveItem(68);
        ag.adventurerPack().clear();
        Item.Thing hers = new Item.Thing(ag.giveItem(108).kind);
        ag.adventurerPack().add(hers);
        while (ag.adventurerPack().size() < 24) ag.adventurerPack().add(new Item.Thing(filler.kind));
        Monster fei = ag.adventurer();
        int way = -1;
        for (int d = 0; d < 8 && way < 0; d++) {
            int x = fei.x + Dungeon.DX[d], y = fei.y + Dungeon.DY[d];
            if (ag.dungeon().walkable(x, y) && !(x == ag.playerX() && y == ag.playerY()) && (ag.squire() == null || ag.squire().x != x || ag.squire().y != y)) way = d;
        }
        boolean piled = false;
        if (way >= 0) {
            Item.Thing lies = new Item.Thing(hers.kind);
            ag.layAt(lies, fei.x + Dungeon.DX[way], fei.y + Dungeon.DY[way]);
            ag.adventurerStep(way);
            piled = hers.count == 2 && ag.adventurerPack().size() == 24 && !ag.lyingItems().contains(lies);
        }
        check(way >= 0 && piled, "an adventurer adds what it walks over to a pile of that kind, full hands or not");

        // each turn the regard of the one on the floor is brought back within 1000
        Game rg = meet(args, 101, Game.FEI, null, null);
        rg.setTalked(true);
        rg.person(Game.FEI).liking = 1300;
        rg.search();
        settleReady(rg);
        check(rg.person(Game.FEI).liking == 1000, "regard above 1000 is cut back the turn its owner is on a floor: " + rg.person(Game.FEI).liking);
    }

    /** A game with Fei some cells off, the hero at 1 HP and a sleeping monster beside them; null if no room. */
    private static Game inTrouble(String[] args, long seed, Monster[] foe) {
        Game g = new Game(new Harness(new File(args[0])), seed);
        g.tap(320, 245);
        g.clearMonsters();
        for (int r = 4; r <= 7; r++) {
            for (int e = 0; e < 8; e++) {
                int cx = g.playerX() + Dungeon.DX[e] * r, cy = g.playerY() + Dungeon.DY[e] * r;
                if (!g.dungeon().walkable(cx, cy)) continue;
                g.putAdventurer(Game.FEI, cx, cy);
                g.setHp(1);
                foe[0] = setTarget(g, 1, 1);
                if (foe[0] == null) return null;
                foe[0].hp = foe[0].maxHp = 9999;
                return g;
            }
        }
        return null;
    }

    /** The rescue as the original runs it (0x42a090, 0x4286ba, 0x430930), read on 2026-12-22. */
    static void rescueChecks(String[] args) {
        int games = 0, begun = 0, heldOn = 0, ended = 0, thanked = 0, wentOn = 0, notDealt = 0, cleared = 0;
        for (long seed = 9300; seed < 9340 && games < 8; seed++) {
            Monster[] foe = new Monster[1];
            Game g = inTrouble(args, seed, foe);
            if (g == null) continue;
            games++;
            Monster m = foe[0];
            g.search();
            settleReady(g);
            // the monster beside the hero is marked and set to give chase; Fei is helping and says so
            boolean began = g.rescueOn() && g.adventurerHelping() && m.marked && (m.moveWord & 0x200) != 0 && heard(g, Lang.NPC_RESCUE[0][1]);
            if (began) begun++;
            // the rescue lasts while a marked monster lives, wherever it is and however well the hero now is
            g.setHp(g.heroMaxHp());
            m.x = 1;
            m.y = 1;
            m.asleep = true;
            g.search();
            settleReady(g);
            boolean held = g.rescueOn() && !g.thanksOwed();
            if (held) heldOn++;
            // (should she reach the hero and open her dealing mid-rescue, the thanks are never said: not this case)
            if (g.asking()) {
                games--;
                if (began) begun--;
                if (held) heldOn--;
                continue;
            }
            // the marked monster gone, it is over: her regard rises by the hero's own charm, and the thanks open
            // her next talk, a point of luck with them; then the talk goes on to her wares
            int regard = g.person(Game.FEI).liking, luck = g.luck();
            String close = Lang.SAID[Lang.R_CLOSE_1][0];
            Monster fei = g.adventurer();
            for (int t = 0; t < 40 && !heard(g, close) && !g.asking() && g.inDungeon(); t++) {
                // (the monster goes as the hero acts, with no pause between: as when the hero's own blow ends it)
                settleReady(g);
                g.clearMonsters();
                if (Math.max(Math.abs(fei.x - g.playerX()), Math.abs(fei.y - g.playerY())) > 1) {
                    for (int k = 0; k < 8; k++) {
                        int hx = fei.x + Dungeon.DX[k], hy = fei.y + Dungeon.DY[k];
                        if (g.dungeon().walkable(hx, hy) && (g.squire() == null || g.squire().x != hx || g.squire().y != hy)) {
                            g.placeHero(hx, hy);
                            break;
                        }
                    }
                }
                g.search();
                settleReady(g);
            }
            if (!g.rescueOn() && g.person(Game.FEI).liking == regard + 16) ended++;
            if (!g.thanksOwed() && g.luck() == luck + 1 && heard(g, close)) thanked++;
            if (g.asking() || !g.lastTold().equals(close)) wentOn++;
        }
        check(games >= 5 && begun == games && heldOn == games && ended == games, "a rescue marks the monsters by the hero, lasts while one of them lives, and ends with them: "
                + begun + ", " + heldOn + " and " + ended + " of " + games);
        check(thanked == games && wentOn == games, "the thanks open the next talk with a point of luck, and the talk goes on: " + thanked + " and " + wentOn + " of " + games);

        // none from one whose dealings on this floor are done, and a teleport takes the mark off
        for (long seed = 9340; seed < 9360 && notDealt + cleared < 8; seed++) {
            Monster[] foe = new Monster[1];
            Game g = inTrouble(args, seed, foe);
            if (g == null) continue;
            g.setTalked(true);
            for (int t = 0; t < 3; t++) {
                g.setHp(1);
                g.search();
                settleReady(g);
            }
            if (!g.rescueOn() && !foe[0].marked) notDealt++;
            Game h = inTrouble(args, seed, foe);
            if (h == null) continue;
            h.search();
            settleReady(h);
            boolean was = foe[0].marked;
            h.mateAbility(13, foe[0], -1, -1);
            if (was && !foe[0].marked) cleared++;
        }
        check(notDealt >= 3 && cleared >= 3, "no rescue from one already dealt with on the floor (" + notDealt + "); a teleport takes the mark off (" + cleared + ")");
    }

    /** A tile from which a diagonal step is open but has rock at one side (or at both): {x, y, direction}, or null. */
    private static int[] corner(Dungeon d, int sides) {
        for (int x = 2; x < Dungeon.SIZE - 2; x++) {
            for (int y = 2; y < Dungeon.SIZE - 2; y++) {
                for (int k = 0; k < 8; k += 2) {
                    if (!d.walkable(x, y) || !d.walkable(x + Dungeon.DX[k], y + Dungeon.DY[k])) continue;
                    int rock = (d.walkable(x + Dungeon.DX[k], y) ? 0 : 1) + (d.walkable(x, y + Dungeon.DY[k]) ? 0 : 1);
                    if (rock == sides && !(x == d.exitX && y == d.exitY)) return new int[]{x, y, k};
                }
            }
        }
        return null;
    }

    /**
     * Who can reach whom, the pad, and turns taken from the hero, read on 2026-12-22: 0x408250, 0x4087a0, 0x418580,
     * 0x406f88, 0x4137c0, 0x40842c, 0x4012be.
     */
    static void reachChecks(String[] args, File out) throws Exception {
        int corners = 0, struckBack = 0, struckAt = 0, passed = 0;
        for (long seed = 9500; seed < 9560 && corners < 12; seed++) {
            Game g = plain(args, seed);
            int[] c = corner(g.dungeon(), 1);
            if (c == null) continue;
            corners++;
            int mx = c[0] + Dungeon.DX[c[2]], my = c[1] + Dungeon.DY[c[2]];
            // round a corner of rock the hero can strike a monster...
            g.placeHero(c[0], c[1]);
            Monster m = g.putMonster(5, mx, my);
            m.hp = m.maxHp = 9999;
            m.asleep = true;
            int turn = g.turns();
            g.setPad(c[2]);
            g.tick(16);
            g.setPad(-1);
            settleReady(g);
            if (g.turns() > turn && g.playerX() == c[0] && g.playerY() == c[1] && g.heroFacing() == c[2]) struckBack++;
            // ...as the monster can strike the hero
            m.asleep = false;
            int hp = 60;
            for (int t = 0; t < 30 && hp == 60; t++) {
                m.x = m.fromX = mx;
                m.y = m.fromY = my;
                g.setHp(60);
                g.search();
                settleReady(g);
                hp = g.heroHp();
            }
            if (hp < 60) struckAt++;
            // and with nobody there the hero walks past the corner
            Game free = plain(args, seed);
            free.placeHero(c[0], c[1]);
            free.setPad(c[2]);
            boolean there = false;
            for (int i = 0; i < 20 && !there; i++) {
                free.tick(16);
                free.setPad(-1);
                there = free.playerX() == mx && free.playerY() == my;
            }
            if (there) passed++;
        }
        check(corners >= 8 && struckBack == corners && struckAt >= corners - 1 && passed >= corners - 1, "round a corner of rock the hero strikes a monster ("
                + struckBack + ") that can strike the hero (" + struckAt + "), and walks past it when nobody is there (" + passed + ") of " + corners);

        // SEARCH in the pad's middle: a turn on the spot; leaving it before letting go is no search; so is the hero's own tile
        Game p = plain(args, 9561);
        int[] mid = p.spot("padsearch"), up = p.spot("pad0");
        int turn = p.turns(), x = p.playerX(), y = p.playerY();
        p.touchDown(mid[0], mid[1]);
        boolean waits = p.turns() == turn;
        p.touchUp();
        boolean once = p.turns() == turn + 1 && p.playerX() == x && p.playerY() == y;
        settleReady(p);
        p.clearMonsters();
        turn = p.turns();
        p.touchDown(p.viewWidth() / 2, Game.H / 2 + 20);
        p.touchUp();
        boolean own = p.turns() == turn + 1 && p.playerX() == x && p.playerY() == y;
        settleReady(p);
        turn = p.turns();
        p.rightTap(p.spot("pad6")[0], p.spot("pad6")[1]);
        boolean turned = p.heroFacing() == 6 && p.turns() == turn;
        check(waits && once && own && turned, "SEARCH in the pad's middle lets a turn go by on the spot (" + once + "), so does a tap on the hero (" + own
                + "); a second finger on the pad only turns the hero (" + turned + ")");
        Harness ph = new Harness(new File(args[0]));
        Game pg = new Game(ph, 9562);
        pg.tap(320, 245);
        settleReady(pg);
        ph.save(pg, out, "71-pad-idle.png");
        for (int d = 0; d < 8; d++) {
            pg.setPad(d);
            if (d == 2) ph.save(pg, out, "72-pad-held.png");
        }
        pg.setPad(-1);

        // the walk's eight frames are played once over each tile, first to last (0x483dfc)
        Game f = plain(args, 9563);
        int from = twoOpenSteps(f.dungeon(), f.playerX(), f.playerY());
        f.setPad(from);
        StringBuilder frames = new StringBuilder();
        for (int i = 0, last = -1; i < 14; i++) {
            int now = f.heroStepFrame();
            if (now != last && now >= 0) frames.append(now);
            last = now;
            f.tick(16);
        }
        f.setPad(-1);
        check(frames.toString().equals("01234567"), "a step plays the walk's eight frames once, in order: " + frames);

        // walking at a flat wall slides along it, a turn a tile; the hero is never in the rock
        int walls = 0, slid = 0;
        for (long seed = 9570; seed < 9582; seed++) {
            Game g = plain(args, seed);
            int dir = -1;
            for (int d = 0; d < 8 && dir < 0; d++) if (!g.dungeon().canStep(g.playerX(), g.playerY(), d)) dir = d;
            for (int t = 0; t < 40 && dir < 0; t++) {
                int before = g.turns();
                g.setPad(1);
                g.tick(16);
                g.setPad(-1);
                for (int i = 0; i < 20; i++) g.tick(16);
                settleReady(g);
                g.clearMonsters();
                if (!g.dungeon().canStep(g.playerX(), g.playerY(), 1)) dir = 1;
                if (g.turns() == before) break;
            }
            if (dir < 0) continue;
            walls++;
            int wx = g.playerX(), wy = g.playerY();
            g.setPad(dir);
            g.tick(16);
            g.setPad(-1);
            for (int i = 0; i < 20; i++) g.tick(16);
            if (g.dungeon().walkable(g.playerX(), g.playerY()) && (g.playerX() != wx || g.playerY() != wy)) slid++;
        }
        check(walls >= 6 && slid >= walls - 2, "walking at rock slides along it: " + slid + " of " + walls);

        // confused, the hero acts without being asked, on one step in four or so, and no key does anything
        int acted = 0, moved = 0, games = 0;
        for (long seed = 9590; seed < 9600; seed++) {
            Game g = plain(args, seed);
            games++;
            g.confuseHero(20);
            int began = g.turns(), hx = g.playerX(), hy = g.playerY(), steps = 0;
            for (int i = 0; i < 1500 && g.statusName().equals("confused"); i++) {
                g.tick(16);
                g.clearMonsters();
                if (g.playerX() != hx || g.playerY() != hy) steps++;
                hx = g.playerX();
                hy = g.playerY();
            }
            if (g.turns() - began >= 18 && heard(g, Lang.get(0, Lang.STUCK_CONFUSED))) acted++;
            moved += steps;
        }
        check(acted == games && moved >= games && moved <= games * 12, "a confused hero's turns go by by themselves (" + acted + " of " + games + "), with a step now and then ("
                + moved + " steps in " + 20 * games + " turns)");

        // the scroll stuck to the floor goes when the hero steps off it
        int laid = 0, gone = 0;
        for (long seed = 9600; seed < 9606; seed++) {
            Game g = plain(args, seed);
            Item.Thing field = g.giveItem(104);
            g.drop(g.pack().indexOf(field));
            settleReady(g);
            g.clearMonsters();
            if (!g.lyingItems().contains(field)) continue;
            laid++;
            boolean felt = heard(g, Lang.get(0, Lang.FEET_POWER));
            g.search();
            settleReady(g);
            g.clearMonsters();
            boolean stays = g.lyingItems().contains(field);
            for (int d = 0; d < 8; d++) {
                if (!g.dungeon().canStep(g.playerX(), g.playerY(), d)) continue;
                g.setPad(d);
                g.tick(16);
                g.setPad(-1);
                break;
            }
            if (felt && stays && !g.lyingItems().contains(field) && heard(g, " disappears.")) gone++;
        }
        check(laid >= 4 && gone == laid, "the force field scroll holds while stood on and disappears when stepped off: " + gone + " of " + laid);

        // what the "until you grow" scrolls gave ends at the next level, a line for each
        Game l = plain(args, 9610);
        l.untilGrown();
        l.addExp(8);
        String hero = Lang.get(0, Lang.HERO_NAME);
        check(l.level() == 2 && heard(l, "usual speed again") && heard(l, "reflexes are back") && heard(l, Lang.get(0, Lang.END_GLOW)) && heard(l, Lang.get(0, Lang.END_GROWTH)),
                "a new level ends the four scrolls that last until then, each with its line");

        // a worm that is hurt is said to get its strength back from the meat, and does not
        Game w = plain(args, 9611);
        Monster worm = w.putMonster(27, w.playerX() + 1, w.playerY());
        worm.hp = 3;
        w.layAt(new Item.Thing(w.giveItem(Item.MONSTER_MEAT).kind), worm.x, worm.y);
        w.eatLying(worm);
        check(heard(w, "got its strength back") && worm.hp == 3, "a hurt worm is said to get its strength back from meat, its HP untouched");
    }

    /** A free direction from the hero with an open tile and nobody on it, or -1. */
    private static int openWay(Game g) {
        for (int d = 0; d < 8; d++) {
            int x = g.playerX() + Dungeon.DX[d], y = g.playerY() + Dungeon.DY[d];
            boolean thing = false;
            for (int[] at : g.itemPositions()) thing |= at[0] == x && at[1] == y;
            if (g.dungeon().canStep(g.playerX(), g.playerY(), d) && !thing && !(x == g.dungeon().exitX && y == g.dungeon().exitY)
                    && (g.squire() == null || g.squire().x != x || g.squire().y != y)) return d;
        }
        return -1;
    }

    private static void stepOnce(Game g, int dir) {
        g.setPad(dir);
        g.tick(16);
        g.setPad(-1);
        for (int i = 0; i < 14; i++) g.tick(16);
    }

    /** The arguments a format takes, by position: "1s2d". */
    private static String slots(String s) {
        java.util.TreeMap<Integer, String> at = new java.util.TreeMap<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("%(?:(\\d+)\\$)?\\d*([sd%])").matcher(s);
        int k = 0;
        while (m.find()) {
            if (m.group(2).equals("%")) continue;
            at.put(m.group(1) != null ? Integer.parseInt(m.group(1)) : ++k, m.group(2));
        }
        return at.toString();
    }

    /** Every line stands in all three languages and takes the same names and numbers; the Chinese fits its boxes. */
    static void wordingChecks(String[] args, File out) throws Exception {
        int lines = 0;
        StringBuilder bad = new StringBuilder();
        for (java.lang.reflect.Field f : Lang.class.getDeclaredFields()) {
            if (f.getType() != String[][].class) continue;
            f.setAccessible(true);
            for (String[] row : (String[][]) f.get(null)) {
                if (row == null || row.length != 3) continue;
                lines++;
                if (row[2].isEmpty() != row[1].isEmpty() || !slots(row[0]).equals(slots(row[1])) || !slots(row[1]).equals(slots(row[2])))
                    bad.append(' ').append(f.getName()).append(": ").append(row[2]);
            }
        }
        check(lines > 750 && bad.length() == 0, lines + " lines take the same names and numbers in all three languages" + bad);

        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 9970);
        int over = 0;
        for (String s : Lang.HINTS[Lang.ZH]) if (g.linesIn(s, 228, 11) > 4) over++;
        for (String s : Lang.CLASS_ABOUT[Lang.ZH]) if (g.linesIn(s, 262, 12) > 4) over++;
        check(over == 0, "the Chinese hints and class descriptions fit the four lines of their boxes: " + over + " run over");

        // the game opens in Chinese, and no English is left on a picture it shows then
        check(opensIn == Lang.ZH, "the game opens in Chinese: " + Lang.NAMES[opensIn]);
        local.elderblaze.core.Art art = new local.elderblaze.core.Art(h);
        StringBuilder none = new StringBuilder();
        for (int f : new int[]{2, 3, 4, 6, 7, 8, 9, 10, 11}) for (int s = 0; s < 3; s++) if (!art.written(local.elderblaze.core.Art.name("BOTTUN", f), s)) none.append(" BOTTUN ").append(f);
        for (int f : new int[]{0, 1, 2, 4, 6, 10}) for (int s = 0; s < 3; s++) if (!art.written(local.elderblaze.core.Art.name("BTNSYS", f), s)) none.append(" BTNSYS ").append(f);
        for (int f : new int[]{8, 9, 10, 11, 12, 15, 16, 17, 18}) for (int s = 0; s < 3; s++) if (!art.written(local.elderblaze.core.Art.name("STARTUP", f), s)) none.append(" STARTUP ").append(f);
        for (int f = 2; f <= 5; f++) for (int s = 0; s < 3; s++) if (!art.written(local.elderblaze.core.Art.name("OPTION", f), s)) none.append(" OPTION ").append(f);
        for (String n : new String[]{"STARTUP_00", "STARTUP_01", "STARTUP_02", "STARTUP_03", "STARTUP_04", "STARTUP_05", "STARTUP_06", "STARTUP_07", "STARTUP_19",
                "STARTUP_20", "STARTUP_21", "STARTUP_22", "STARTUP_23", "STARTUP_24", "STARTUP_25", "STARTUP_26", "STARTUP_27", "TITLE_01", "TITLE_02", "TITLE_03",
                "TITLE_04", "TITLE_05", "TITLE_06", "OPTION_00", "RANK_00", "MESBOX_01", "WND_ETC_01", "WND_ETC_02", "WND_ETC_03", "WND_SQU_00", "title"})
            if (!art.written(n, 0) || !art.cleaned().contains(n)) none.append(' ').append(n);
        for (int f = 0; f < 23; f++) if (f != 16 && f != 17 && !art.written(local.elderblaze.core.Art.name("ST_CON", f), 0)) none.append(" ST_CON ").append(f);
        for (int f = 0; f < 14; f++) if (!art.written(local.elderblaze.core.Art.name("IT_IC", f), 0)) none.append(" IT_IC ").append(f);
        check(none.length() == 0, "every picture with English words has Chinese ones:" + none);
        StringBuilder desk = new StringBuilder();
        String[] mouse = {"click", "mouse", "keyboard", "256", "クリック", "マウス", "キーボード", "２５６", "右鍵", "左鍵", "鍵盤", "滑鼠"};
        for (String[][] of : new String[][][]{Lang.HINTS, {Lang.HINT_AIM}, Lang.HELP_LABELS, Lang.HELP_MOVES, Lang.HELP_MOVES_AIM, Lang.HELP_BUTTONS})
            for (String[] row : of) for (String s : row) for (String m : mouse) if (s.contains(m)) desk.append(' ').append(s);
        for (int l = 0; l < 3; l++) for (String s : Lang.HINTS[l]) if (g.linesIn(s, 228, 11) > 4) desk.append(" too long: ").append(s);
        for (String s : Lang.HINT_AIM) if (g.linesIn(s, 228, 11) > 4) desk.append(" too long: ").append(s);
        for (String[][] of : new String[][][]{Lang.HELP_MOVES, Lang.HELP_MOVES_AIM, Lang.HELP_BUTTONS})
            for (String[] row : of) for (int i = 2; i < row.length; i += 2) if (h.textWidth(row[i], 13) > 226) desk.append(" too wide: ").append(row[i]);
        check(desk.length() == 0, "the hints and HELP speak of touches, not of a mouse or a keyboard:" + desk);

        // for the eye: the item window, a class change, the options, a talk and the play view in Chinese
        g.setLanguage(Lang.ZH);
        h.save(g, out, "74-zh-title.png");
        g.openPreparation();
        h.save(g, out, "74-zh-prep.png");
        on(g, "prep:mode");
        h.save(g, out, "74-zh-stock.png");
        on(g, "prep:mode");
        g.enterCode("FON");
        on(g, "prep:class1");
        h.save(g, out, "73-zh-class.png");
        g = new Game(h, 9971);
        g.setLanguage(Lang.ZH);
        on(g, "title2");
        h.save(g, out, "73-zh-options.png");
        g = new Game(h, 9972);
        g.tap(320, 245);
        g.clearMonsters();
        settleReady(g);
        g.setLanguage(Lang.ZH);
        for (int id : new int[]{132, 131, 33, 39, 52, 70, 94, 98, 114, 118}) g.learn(g.giveItem(id));
        g.search();
        settleReady(g);
        h.save(g, out, "73-zh-play.png");
        for (int l = 0; l < 3; l++) {
            g.setLanguage(l);
            on(g, "menu");
            h.save(g, out, "74-menu-" + l + ".png");
            g.tap(5, 300);
            menu(g, "help");
            h.save(g, out, "74-help-" + l + ".png");
            g.tap(594, 212);
        }
        g.setLanguage(Lang.ZH);
        on(g, "status");
        h.save(g, out, "74-zh-status.png");
        on(g, "status");
        on(g, "squire");
        h.save(g, out, "74-zh-squire.png");
        g.tap(5, 300);
        on(g, "item");
        on(g, "row0");
        h.save(g, out, "73-zh-items.png");
        for (int i = 0; i < 3 && !g.inDungeon(); i++) g.tap(5, 300);
        settleReady(g);
        Game.quickStart = false;
        Harness h2 = new Harness(new File(args[0]));
        Game n = new Game(h2, 9973);
        n.setLanguage(Lang.ZH);
        n.tap(294, 15);
        n.tap(358, 15);
        n.tap(580, 15);
        check(!n.showingResult() && !n.optionsOpen() && n.language() == Lang.ZH, "nothing is left along the title's top: no ranking, no buttons");
        n = new Game(h2, 9974);
        n.setLanguage(Lang.ZH);
        n.tap(320, 245);
        h2.save(n, out, "75-zh-slots.png");
        n.tap(320, 246 + 16);
        h2.save(n, out, "75-zh-names.png");
        Game.quickStart = true;
    }

    /** Where food comes from: floors (0x41fa30, 0x4205f0) and kills (0x40194c), read again on 2026-12-22. */
    static void foodChecks(String[] args) {
        // the original's own odds, worked out from its code: 7.4% of a floor's things are food
        int floors = 0, things = 0, outside = 0, onFloor = 0;
        for (long seed = 9900; seed < 9960; seed++) {
            Game g = new Game(new Harness(new File(args[0])), seed);
            g.tap(320, 245);
            floors++;
            Dungeon d = g.dungeon();
            for (int[] at : g.itemPositions()) {
                things++;
                boolean in = false;
                for (int r = 0; r < d.roomCount(); r++) {
                    int[] q = d.room(r);
                    in |= at[0] > q[0] && at[0] < q[0] + q[2] && at[1] > q[1] && at[1] < q[1] + q[3];
                }
                if (!in) outside++;
            }
        }
        check(things > 200 && outside == 0, "a floor's things lie in its rooms, never in a passage: " + outside + " of " + things + " outside");

        Item.Table table = new Item.Table(new Harness(new File(args[0])));
        java.util.Random r = new java.util.Random(5);
        int food = 0, meals = 0, rolled = 200000;
        for (int i = 0; i < rolled; i++) {
            Item.Thing t = table.roll(r, 5, 9);
            if (t.kind.category != Item.FOOD) continue;
            food++;
            meals += (t.kind.id == Item.BREAD ? 500 : 1000) * t.count;
        }
        double share = 100.0 * food / rolled, perFloor = 5.0 * meals / rolled;
        check(share > 7.1 && share < 7.7, String.format("food is 7.4%% of what lies about, as in the original (%.2f%%, %.0f fullness a floor)", share, perFloor));

        // kills: one in 2 * (25 - LUCK) leaves something, by the LUCK of whoever struck; meat if it had nothing
        Game g = plain(args, 9961);
        int x = g.playerX() + 1, y = g.playerY(), nine = 0, twenty = 0, meat = 0, n = 6000;
        Item.Thing under = new Item.Thing(g.giveItem(68).kind);
        boolean replaced = true;
        int before = g.killsOf(1);
        for (int i = 0; i < 2 * n; i++) {
            Monster m = g.putMonster(1, x, y);
            m.carried = null;
            g.layAt(under, x, y);
            g.fell(m, i < n ? 9 : 20, i < n);
            g.clearMonsters();
            int here = 0;
            boolean left = false;
            for (int k = 0; k < g.lyingItems().size(); k++) {
                if (g.itemPositions().get(k)[0] != x || g.itemPositions().get(k)[1] != y) continue;
                here++;
                left |= g.lyingItems().get(k).kind.id == Item.MONSTER_MEAT;
            }
            if (left) {
                if (i < n) nine++; else twenty++;
                replaced &= here == 1;
            }
            g.clearLying(x, y);
        }
        check(nine > n / 32 * 0.75 && nine < n / 32 * 1.25 && twenty > n / 10 * 0.8 && twenty < n / 10 * 1.2,
                "a kill leaves something 1 time in 32 at LUCK 9 and 1 in 10 at LUCK 20: " + nine + " and " + twenty + " of " + n);
        check(replaced, "what a monster leaves takes the place of what lay on its tile");
        check(g.killsOf(1) == before + n, "an adventurer's kills are not counted as the hero's");
    }

    /** The order of a turn's end and what a search does with the hero's own tile (0x407ac3..0x407f95), read on 2026-12-22. */
    static void arrivalChecks(String[] args) {
        // stepping onto the stairs is a turn, in which a monster beside strikes, and only then comes the question;
        // after a no, a search asks again
        int n = 0, turnFirst = 0, again = 0, stay = 0;
        Game.askAtStairs = true;
        for (long seed = 9800; seed < 9812; seed++) {
            Game g = plain(args, seed);
            Dungeon d = g.dungeon();
            int from = -1;
            for (int k = 0; k < 8 && from < 0; k++) if (d.walkable(d.exitX + Dungeon.DX[k], d.exitY + Dungeon.DY[k])) from = k;
            if (from < 0) continue;
            n++;
            g.placeHero(d.exitX + Dungeon.DX[from], d.exitY + Dungeon.DY[from]);
            int turn = g.turns();
            stepOnce(g, (from + 4) % 8);
            settleReady(g);
            if (g.askingStairs() && g.turns() == turn + 1) turnFirst++;
            on(g, "no");
            settleReady(g);
            g.clearMonsters();
            boolean quiet = !g.askingStairs();
            for (int i = 0; i < 40; i++) g.tick(16);
            if (quiet && !g.askingStairs()) stay++;
            g.search();
            settleReady(g);
            if (g.askingStairs() && g.turns() == turn + 2) again++;
        }
        check(n >= 8 && turnFirst == n && stay == n && again == n, "stepping onto the stairs is a turn, then comes the question (" + turnFirst + "); after a no it is quiet ("
                + stay + ") until a search asks again (" + again + ") of " + n);

        // a search picks up what lies under the hero, with the sound of it
        int things = 0, got = 0;
        for (long seed = 9812; seed < 9820; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.clearMonsters();
            settleReady(g);
            Item.Thing potion = new Item.Thing(g.giveItem(68).kind);
            g.layAt(potion, g.playerX(), g.playerY());
            things++;
            h.sounds.clear();
            g.search();
            settleReady(g);
            if (g.pack().contains(potion) && !g.lyingItems().contains(potion) && h.sounds.contains("se25")) got++;
        }
        check(got == things, "a search picks up what lies under the hero, with its sound: " + got + " of " + things);

        // the Elder Blaze is asked about: a no leaves it, a search asks again, a yes takes it
        Game b = plain(args, 9821);
        int way = openWay(b);
        Item.Thing blade = new Item.Thing(b.giveItem(0).kind);
        Game e = plain(args, 9821);
        e.layAt(blade, e.playerX() + Dungeon.DX[way], e.playerY() + Dungeon.DY[way]);
        stepOnce(e, way);
        settleReady(e);
        boolean asks = e.asking();
        on(e, "no");
        settleReady(e);
        boolean left = e.lyingItems().contains(blade) && !e.pack().contains(blade);
        e.clearMonsters();
        e.search();
        settleReady(e);
        boolean asksAgain = e.asking();
        on(e, "yes");
        settleReady(e);
        check(asks && left && asksAgain && e.pack().contains(blade), "the Elder Blaze is asked about before it is taken: asked " + asks + ", left on a no " + left
                + ", asked again by a search " + asksAgain + ", taken on a yes " + e.pack().contains(blade));
        Game.askAtStairs = false;

        // a trap goes off after everyone has acted, and never by searching on it
        int traps = 0, spared = 0;
        for (long seed = 9822; seed < 9834; seed++) {
            Game g = plain(args, seed);
            if (!stepOnTrap(g, 3)) continue;
            settleReady(g);
            traps++;
            int hp = g.heroMaxHp();
            boolean safe = true;
            for (int t = 0; t < 6; t++) {
                g.clearMonsters();
                g.setHp(hp);
                g.search();
                settleReady(g);
                safe &= g.heroHp() == hp;
            }
            if (safe) spared++;
        }
        check(traps >= 6 && spared == traps, "a search on a trap does not set it off: " + spared + " of " + traps);

        // chests: opened by walking into them, a line for each thing, gone and empty when nothing more can be carried
        int chests = 0, opened = 0, empty = 0;
        for (long seed = 9840; seed < 9850; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.clearMonsters();
            settleReady(g);
            int dir = openWay(g);
            if (dir < 0) continue;
            chests++;
            Item.Thing chest = new Item.Thing(g.giveItem(Item.BIG_CHEST).kind);
            int had = g.pack().size();
            g.layAt(chest, g.playerX() + Dungeon.DX[dir], g.playerY() + Dungeon.DY[dir]);
            h.sounds.clear();
            g.setPad(dir);
            g.tick(16);
            g.setPad(-1);
            boolean atOnce = !g.lyingItems().contains(chest) && g.pack().size() > had;
            for (int i = 0; i < 30; i++) g.tick(16);
            if (atOnce && h.sounds.contains("se49") && h.sounds.contains("se25") && heard(g, "You got the ")) opened++;
            settleReady(g);
            g.clearMonsters();
            while (g.pack().size() < 24) g.giveItem(69);
            dir = openWay(g);
            if (dir < 0) {
                chests--;
                if (atOnce) opened--;
                continue;
            }
            Item.Thing second = new Item.Thing(chest.kind);
            g.layAt(second, g.playerX() + Dungeon.DX[dir], g.playerY() + Dungeon.DY[dir]);
            stepOnce(g, dir);
            if (!g.lyingItems().contains(second) && g.pack().size() == 24 && heard(g, Lang.get(0, Lang.CHEST_EMPTY))) empty++;
        }
        check(chests >= 6 && opened == chests && empty == chests, "a chest opens as the hero walks into it, with its sounds and a line a thing (" + opened
                + "); with no room left it is empty and gone (" + empty + ") of " + chests);
    }

    /** The wizard's spells at an adventurer (0x43a5c0), a person struck from afar, and YES to "Fight?" (0x4073c4). */
    static void spellPersonChecks(String[] args) {
        int n = 0, hurt = 0, dearer = 0, said = 0, wide = 0, slept = 0, muddled = 0, turnedOn = 0;
        for (long seed = 9700; seed < 9730 && n < 12; seed++) {
            Game g = meet(args, seed, Game.FEI, null, null);
            if (g == null) continue;
            n++;
            g.setTalked(true);
            Monster fei = g.adventurer();
            fei.hp = fei.maxHp = 90;
            int regard = g.person(Game.FEI).liking;
            g.spellAt(3, fei.x, fei.y);
            if (fei.hp < 90) hurt++;
            if (g.person(Game.FEI).liking == regard - regard / 5) dearer++;
            if (g.lastTold().equals(Lang.NPC_AIMED[0][1])) said++;
            if (g.adventurerHostile() && g.heroIsWanted()) turnedOn++;
            Game a = meet(args, seed, Game.FEI, null, null);
            Monster by = a.adventurer();
            by.hp = by.maxHp = 90;
            a.spellAt(7, by.x + 1, by.y);
            if (by.hp < 90 && a.lastTold().equals(Lang.NPC_DRAGGED[0][1])) wide++;
            Game s = meet(args, seed, Game.FEI, null, null);
            s.spellAt(0, s.adventurer().x, s.adventurer().y);
            if (s.adventurerStill()) slept++;
            Game c = meet(args, seed, Game.FEI, null, null);
            c.spellAt(1, c.adventurer().x, c.adventurer().y);
            if (!c.adventurerStill() && c.person(Game.FEI).liking == regard - regard / 5) muddled++;
        }
        check(n >= 8 && hurt == n && dearer == n && said == n && turnedOn >= 1 && turnedOn < n, "a spell aimed at an adventurer hurts (" + hurt + "), costs a fifth of the regard ("
                + dearer + "), is answered (" + said + ") and sometimes makes an enemy (" + turnedOn + ") of " + n);
        check(wide == n && slept == n && muddled == n, "caught in a wide spell it is hurt and says so (" + wide + "); sleep (" + slept + ") and confusion (" + muddled + ") take hold of it, of " + n);

        // YES to "Fight?" strikes there and then
        int asked = 0, struck = 0, far = 0, shot = 0;
        for (long seed = 9740; seed < 9752; seed++) {
            Game g = meet(args, seed, Game.FEI, null, null);
            if (g == null) continue;
            g.setTalked(true);
            Monster fei = g.adventurer();
            int[] at = {g.viewWidth() / 2 + ((fei.x - g.playerX()) - (fei.y - g.playerY())) * 32, Game.H / 2 + 20 + ((fei.x - g.playerX()) + (fei.y - g.playerY())) * 16 - 24};
            g.tap(at[0], at[1]);
            if (!g.asking() || g.askedTopic() != 0) continue;
            asked++;
            int turn = g.turns();
            yes(g);
            if (g.adventurerHostile() && g.turns() == turn + 1) struck++;
            // an archer with a bow may do the same from a distance
            Game b = classGame(args, seed, Game.ARCHER, null);
            settleReady(b);
            b.clearMonsters();
            if (b.weapon() == null || b.weapon().kind.icon != 4) b.useItem(b.pack().indexOf(b.giveItem(1)));
            settleReady(b);
            for (int d = 0; d < 8; d++) {
                int fx = b.playerX() + 3 * Dungeon.DX[d], fy = b.playerY() + 3 * Dungeon.DY[d];
                if (!b.dungeon().walkable(fx, fy) || !b.dungeon().walkable(b.playerX() + 2 * Dungeon.DX[d], b.playerY() + 2 * Dungeon.DY[d])) continue;
                b.putAdventurer(Game.FEI, fx, fy);
                b.setTalked(true);
                b.tap(b.viewWidth() / 2 + ((fx - b.playerX()) - (fy - b.playerY())) * 32, Game.H / 2 + 20 + ((fx - b.playerX()) + (fy - b.playerY())) * 16 - 24);
                if (!b.asking() || b.askedTopic() != 0) break;
                far++;
                turn = b.turns();
                yes(b);
                if (b.adventurerHostile() && b.turns() == turn + 1 && b.shotsInAir() > 0) shot++;
                break;
            }
        }
        check(asked >= 6 && struck == asked, "a yes to \"Fight?\" strikes at once: " + struck + " of " + asked);
        check(far >= 4 && shot == far, "an archer may shoot an adventurer from a distance, asked first: " + shot + " of " + far);
    }

    /** A well-liked adventurer walked to the next shop: the game as it stands once the parting is over, or null. */
    private static Game escorted(String[] args, long seed, int type, int expFirst) {
        String liked = "900:2:0:0;900:2:0:0;900:2:0:0;900:2:0:0;900:2:0:0;500:0:0:0";
        Game eg = meet(args, seed, type, null, "m2|4||0|0|0|0|0|0|0||" + liked + "|0|1");
        if (eg == null) return null;
        eg.addExp(expFirst);
        eg.setEscortAlways(true);
        for (int t = 0; t < 200 && !eg.escorting() && eg.inDungeon(); t++) {
            eg.clearMonsters();
            Monster adv = eg.adventurer();
            if (adv != null && Math.max(Math.abs(adv.x - eg.playerX()), Math.abs(adv.y - eg.playerY())) > 1) {
                for (int k = 0; k < 8; k++) {
                    int hx = adv.x + Dungeon.DX[k], hy = adv.y + Dungeon.DY[k];
                    if (eg.dungeon().walkable(hx, hy) && (eg.squire() == null || eg.squire().x != hx || eg.squire().y != hy)) {
                        eg.placeHero(hx, hy);
                        break;
                    }
                }
            }
            eg.search();
            if (eg.asking()) {
                if (eg.askedTopic() == 9) yes(eg);
                else on(eg, "no");
            }
        }
        if (!eg.escorting()) return null;
        return eg;
    }

    /**
     * Fei's ring and staff are known as single pieces (0x42c167, 0x430be2), and Wino's present at the top level
     * (0x42bf0a, 0x4010b3), read on 2026-12-22.
     */
    static void pieceAndPresentChecks(String[] args) {
        // the staff Fei hands back goes by its real name; another of its kind does not
        int staffs = 0, pieceOnly = 0;
        for (long seed = 8660; seed < 8672; seed++) {
            Game g = meet(args, seed, Game.FEI, null, null);
            if (g == null) continue;
            g.person(Game.FEI).holdsStaff = true;
            int had = g.pack().size();
            g.search();
            okAll(g);
            if (g.pack().size() != had + 1) continue;
            Item.Thing staff = g.pack().get(had);
            if (staff.kind.category != Item.STAFF) continue;
            staffs++;
            Item.Thing other = g.giveItem(staff.kind.id);
            if (!g.unknown(staff) && g.shownName(staff).equals(staff.kind.name[0]) && g.unknown(other) && !g.shownName(other).equals(other.kind.name[0])) pieceOnly++;
        }
        check(staffs >= 6 && pieceOnly == staffs, "the staff Fei hands back is known for what it is, and its kind is not learnt by it: " + pieceOnly + " of " + staffs);

        // her parting ring the same
        int rings = 0, ringOnly = 0;
        for (long seed = 1; seed <= 6; seed++) {
            Game g = escorted(args, seed, Game.FEI, 0);
            if (g == null) continue;
            int had = g.pack().size();
            g.goToFloor(5);
            downStairs(g);
            okAll(g);
            if (g.pack().size() != had + 1) continue;
            Item.Thing ring = g.pack().get(had);
            if (ring.kind.category != Item.RING || ring.plus != 5) continue;
            rings++;
            Item.Thing other = g.giveItem(ring.kind.id);
            if (!g.unknown(ring) && g.shownName(ring).startsWith(ring.kind.name[0]) && g.unknown(other) && !g.shownName(other).startsWith(other.kind.name[0])) ringOnly++;
        }
        check(rings >= 3 && ringOnly == rings, "Fei's parting ring is known for what it is, and its kind is not learnt by it: " + ringOnly + " of " + rings);

        // Wino's present: the next level; at the top level nothing stops it and the experience falls to 0
        int walked = 0, grown = 0, topped = 0, emptied = 0;
        for (long seed = 1; seed <= 4; seed++) {
            Game low = escorted(args, seed, Game.WINO, 3000);
            if (low != null) {
                walked++;
                int level = low.level();
                low.goToFloor(5);
                downStairs(low);
                okAll(low);
                if (low.level() == level + 1) grown++;
            }
            Game top = escorted(args, seed, Game.WINO, 4000000);
            if (top != null && top.level() == 29) {
                topped++;
                top.goToFloor(5);
                downStairs(top);
                okAll(top);
                if (top.level() == 29 && top.exp() == 0) emptied++;
            }
        }
        check(walked >= 2 && grown == walked && topped >= 2 && emptied == topped, "Wino's parting present is the next level (" + grown + " of " + walked
                + "); at level 29 the experience falls to 0 (" + emptied + " of " + topped + ")");
    }

    /** Wino's workings, the escort and throw travel, re-read on 2026-12-21. */
    static void lastReadChecks(String[] args) {
        // a thing thrown at a bare wall flies on into the rock: it does not drop at the hero's feet
        int n = 0, flew = 0;
        for (long seed = 8700; seed < 8740 && n < 10; seed++) {
            Game g = plain(args, seed);
            int dir = -1;
            for (int d = 0; d < 8 && dir < 0; d++) {
                int x = g.playerX() + Dungeon.DX[d], y = g.playerY() + Dungeon.DY[d];
                if (x < 1 || y < 1 || x >= Dungeon.SIZE - 1 || y >= Dungeon.SIZE - 1) continue;
                if (!g.dungeon().walkable(x, y) && g.dungeon().decor[x][y] == 0) dir = d;
            }
            if (dir < 0) continue;
            n++;
            g.face(dir);
            Item.Thing potion = g.giveItem(68);
            int hx = g.playerX(), hy = g.playerY();
            g.throwItem(g.pack().indexOf(potion));
            int at = g.lyingItems().indexOf(potion);
            boolean atFeet = at >= 0 && Math.max(Math.abs(g.itemPositions().get(at)[0] - hx), Math.abs(g.itemPositions().get(at)[1] - hy)) <= 1;
            if (!g.pack().contains(potion) && !atFeet) flew++;
        }
        check(n >= 5 && flew == n, "a thing thrown at a bare wall flies into the rock and lands beyond or vanishes: " + flew + " of " + n);

        // Wino's ATK working: a failure costs a point of ATK and of its best; at 1 a failure adds one instead, as compiled
        Game w = plain(args, 8750);
        int atk = w.heroAtkTotal();
        w.winoWorks(3, false);
        boolean down = w.heroAtkTotal() == atk - 1;
        w.setAtkMod(1 - w.baseAtk());
        int low = w.atkMod();
        w.winoWorks(3, false);
        boolean up = w.atkMod() == low + 1;
        check(down && up, "Wino's ATK working gone wrong takes a point, but adds one when ATK stands at 1: " + down + up);
    }

    /** Potions, re-read from 0x43c1d0 on 2026-12-21. */
    static void potionChecks(String[] args) {
        int n = 0, blank = 0, grown = 0, warded = 0, weaker = 0, stuck = 0, ends = 0;
        for (long seed = 8100; seed < 8106; seed++) {
            n++;
            Game g = plain(args, seed);
            // the seventeenth potion does nothing and is never learnt; the eighteenth is
            Item.Thing none = drinkOne(g, 82), tireless = drinkOne(g, 83);
            if (g.unknown(none) && !g.unknown(tireless) && none.count == 1) blank++;
            // the level potion: exactly the next level, the experience standing at its threshold
            Game l = plain(args, seed);
            int level = l.level();
            drinkOne(l, 71);
            if (l.level() == level + 1 && l.exp() == (level == 1 ? 8 : l.exp())) grown++;
            // weakness: a point of ATK, or none with the force protection ring on
            Game w = plain(args, seed);
            int atk = w.heroAtkTotal();
            drinkOne(w, 70);
            if (w.heroAtkTotal() == atk - 1) weaker++;
            Game r = plain(args, seed);
            r.useItem(r.pack().indexOf(r.giveItem(54)));
            settleReady(r);
            atk = r.heroAtkTotal();
            drinkOne(r, 70);
            if (r.heroAtkTotal() == atk) warded++;
            // the wizard's eye stops the timer: a hero who was fast stays fast, as compiled
            Game f = plain(args, seed);
            drinkOne(f, 78);
            drinkOne(f, 79);
            Game c = plain(args, seed);
            drinkOne(c, 78);
            for (int t = 0; t < 90; t++) {
                settleReady(f);
                f.search();
                f.clearMonsters();
                settleReady(c);
                c.search();
                c.clearMonsters();
            }
            if ("fast".equals(f.statusName())) stuck++;
            if (!"fast".equals(c.statusName())) ends++;
        }
        check(blank == n && grown == n && weaker == n && warded == n && stuck == n && ends == n, "potions: the seventeenth does nothing and"
                + " stays unknown (" + blank + "), the level potion gives exactly one level (" + grown + "), weakness costs a point of ATK ("
                + weaker + ") unless the ring wards it off (" + warded + "), haste runs out (" + ends + ") but not after a wizard's eye ("
                + stuck + ") of " + n);

        // given to the companion: haste and the seventeenth change no loyalty, and the greater heal is INT + 2, not a full cure
        int m = 0, same = 0, part = 0;
        for (long seed = 8110; seed < 8116; seed++) {
            int[] loyalty = new int[3];
            int[] give = {75, 78, 82};
            boolean ok = true;
            for (int k = 0; k < 3; k++) {
                Game g = plain(args, seed);
                if (g.squire() == null) {
                    ok = false;
                    break;
                }
                g.give(g.pack().indexOf(g.giveItem(give[k])));
                loyalty[k] = g.mate().loyalty;
            }
            if (!ok) continue;
            m++;
            if (loyalty[0] == loyalty[1] && loyalty[0] == loyalty[2]) same++;
            Game g = plain(args, seed);
            Monster squire = g.squire();
            int max = squire.maxHp;
            squire.hp = 1;
            g.give(g.pack().indexOf(g.giveItem(69)));
            int most = 1 + g.mate().intl() + 2 + 1 + 1;
            if (squire.maxHp == Math.min(99, max + 1) && squire.hp <= Math.min(squire.maxHp, most) && squire.hp >= Math.min(squire.maxHp, most - 1) - 0
                    && (most > squire.maxHp || squire.hp < squire.maxHp)) part++;
        }
        check(m >= 4 && same == m && part == m, "potions given to the companion: haste and the seventeenth change no loyalty (" + same
                + "), the greater heal restores INT + 2 and a point of maximum, not everything (" + part + ") of " + m);
    }

    /** Staffs, re-read from 0x43f220, 0x43f6e0 and 0x440900 on 2026-12-21. */
    static void staffChecks(String[] args) {
        // on an adventurer: slow and sleep cost two fifths of its regard in turn and leave it slowed or asleep; the oak
        // staff does nothing but still costs a fifth; a fire staff hurts it; and each staff is known afterwards
        int met = 0, slowed = 0, slept = 0, oak = 0, burnt = 0;
        for (long seed = 8000; seed < 8008; seed++) {
            Game g = meet(args, seed, (int) (seed % 4), null, null);
            if (g == null) continue;
            met++;
            g.pinAdventurer(true);
            int type = g.adventurerType();
            Monster who = g.adventurer();
            int x = who.x, y = who.y;
            int before = g.person(type).liking, once = before - before / 5, twice = once - once / 5;
            Item.Thing staff = waveAt(g, 85, x, y);
            if (g.adventurerSpeed() == 2 && g.person(type).liking == twice && staff.charges == 4 && !g.unknown(staff)) slowed++;
            before = g.person(type).liking;
            once = before - before / 5;
            twice = once - once / 5;
            staff = waveAt(g, 90, who.x, who.y);
            if (g.adventurerStill() && g.adventurerSpeed() == 2 && g.person(type).liking == twice) slept++;
            before = g.person(type).liking;
            staff = waveAt(g, 93, who.x, who.y);
            if (g.person(type).liking == before - before / 5 && !g.unknown(staff)) oak++;
            int hp = who.hp;
            waveAt(g, 87, who.x, who.y);
            if (who.hp < hp || who.dyingAt >= 0) burnt++;
        }
        check(met >= 5 && slowed == met && slept == met && oak == met && burnt == met, "staffs on an adventurer: slow slows it for two fifths"
                + " of its regard (" + slowed + "), sleep likewise (" + slept + "), the oak staff still costs a fifth (" + oak
                + "), fire hurts it (" + burnt + ") of " + met);

        // on monsters: the death and transforming staffs stop at the King Dragon; a bolt harms a sleeper without waking it;
        // a transformed monster is another kind with the same thing in its claws; an empty tile costs a charge and teaches nothing
        int n = 0, spared = 0, quiet = 0, other = 0, kinds = 0, wasted = 0, known = 0;
        for (long seed = 8010; seed < 8018; seed++) {
            Game g = arena(args, seed, 0x2b, 2, null);
            if (g == null) continue;
            n++;
            Monster king = g.monsters().get(0);
            waveAt(g, 96, king.x, king.y);
            waveAt(g, 88, king.x, king.y);
            if (g.monsters().size() == 1 && g.monsters().get(0) == king && king.hp > 0 && king.dyingAt < 0) spared++;
            g.clearMonsters();
            int[] spot = farTile(g);
            if (spot == null) spot = new int[]{king.x, king.y};
            Monster sleeper = g.putMonster(18, spot[0], spot[1]);
            sleeper.asleep = true;
            sleeper.deaf = true;
            sleeper.maxHp = sleeper.hp = 5000;
            Item.Thing fire = waveAt(g, 87, sleeper.x, sleeper.y);
            if (sleeper.asleep && sleeper.hp < 5000 && !g.unknown(fire)) quiet++;
            Item.Thing oakStaff = waveAt(g, 93, sleeper.x, sleeper.y);
            if (!g.unknown(oakStaff)) known++;
            if (g.floorKindCount() > 1) {
                kinds++;
                Item.Thing prize = new Item.Thing(g.pack().get(0).kind);
                sleeper.carried = prize;
                waveAt(g, 88, sleeper.x, sleeper.y);
                Monster now = g.monsters().size() == 1 ? g.monsters().get(0) : null;
                if (now != null && now != sleeper && now.kind != sleeper.kind && now.carried == prize && !now.asleep) other++;
            }
            g.clearMonsters();
            int[] empty = farTile(g);
            if (empty != null) {
                Item.Thing sleep = waveAt(g, 90, empty[0], empty[1]);
                if (sleep.charges == 4 && g.unknown(sleep)) wasted++;
            } else {
                wasted++;
            }
        }
        check(n >= 5 && spared == n && quiet == n && known == n && other == kinds && wasted == n, "staffs on monsters: the King Dragon shrugs"
                + " off death and transforming (" + spared + "), a bolt harms a sleeper without waking it (" + quiet + "), the oak staff"
                + " is known once waved at one (" + known + "), a transformed monster is another kind carrying the same thing (" + other
                + " of " + kinds + "), an empty tile costs a charge and teaches nothing (" + wasted + ") of " + n);
    }

    /** Scrolls, re-read from 0x43db40 on 2026-12-21. */
    static void scrollChecks(String[] args) {
        // the hold scroll holds every monster, leaves it deaf to noise, and costs an adventurer a fifth of its regard
        int held = 0, cut = 0, met = 0;
        for (long seed = 7900; seed < 7906; seed++) {
            Game g = meet(args, seed, (int) (seed % 4), null, null);
            if (g == null) continue;
            met++;
            int type = g.adventurerType(), before = g.person(type).liking;
            int[] far = farTile(g);
            if (far == null) {
                met--;
                continue;
            }
            Monster m = g.putMonster(18, far[0], far[1]);
            settleReady(g);
            g.useItem(g.pack().indexOf(g.giveItem(98)));
            if (m.held && m.deaf) held++;
            if (g.person(type).liking == before - before / 5) cut++;
        }
        check(met >= 4 && held == met && cut == met, "the hold scroll holds and deafens every monster and costs an adventurer on the"
                + " floor a fifth of its regard: " + held + " and " + cut + " of " + met);

        // the kill scroll stops at the King Dragon; a read force field scroll is only used up; the summoning harms without waking
        int spared = 0, gone = 0, quiet = 0, far = 0, n = 0;
        for (long seed = 7910; seed < 7916; seed++) {
            Game g = arena(args, seed, 0x2b, 2, null);
            if (g == null) continue;
            n++;
            Monster king = g.monsters().get(0);
            int hp = king.hp;
            g.useItem(g.pack().indexOf(g.giveItem(116)));
            if (king.hp == hp && king.dyingAt < 0) spared++;
            g.clearMonsters();
            settleReady(g);
            Item.Thing field = g.giveItem(104);
            g.useItem(g.pack().indexOf(field));
            if (!g.pack().contains(field)) gone++;
            settleReady(g);
            int[] spot = farTile(g);
            if (spot == null) spot = new int[]{king.x, king.y};
            Monster sleeper = g.putMonster(18, spot[0], spot[1]);
            sleeper.asleep = true;
            sleeper.deaf = true;
            sleeper.maxHp = sleeper.hp = 5000;
            g.useItem(g.pack().indexOf(g.giveItem(114)));
            if (sleeper.asleep && sleeper.hp < 5000) quiet++;
            g.clearMonsters();
            settleReady(g);
            g.useItem(g.pack().indexOf(g.giveItem(106)));
            if (g.monsters().size() == 1) {
                Monster c = g.monsters().get(0);
                if (Math.max(Math.abs(c.x - g.playerX()), Math.abs(c.y - g.playerY())) > 4) far++;
            }
        }
        check(n >= 4 && spared == n && gone == n && quiet == n && far >= n - 1, "scrolls: the kill scroll spares the King Dragon ("
                + spared + "), a read force field scroll is used up (" + gone + "), the summoning harms a sleeper without waking it ("
                + quiet + "), the monster scroll's newcomer arrives well away (" + far + ") of " + n);
    }

    /** The CD question at start-up and the original's tune-to-track table (0x40bc8d, 0x4682d8). */
    static void cdChecks(String[] args) {
        Harness h = new Harness(new File(args[0]));
        h.cdTracks = true;
        for (int t = 2; t <= 13; t++) h.fakeAssets.add(String.format("audio/cd/track%02d.ogg", t));
        Game g = new Game(h, 7700);
        boolean asked = g.asking() && !g.inDungeon() && h.music == null;
        on(g, "yes");
        String title = h.music;
        g.tap(320, 245);
        String dungeon = h.music;
        Harness m = new Harness(new File(args[0]));
        m.cdTracks = true;
        m.fakeAssets.addAll(h.fakeAssets);
        Game n = new Game(m, 7701);
        on(n, "no");
        Harness none = new Harness(new File(args[0]));
        Game q = new Game(none, 7702);
        check(asked && title != null && title.startsWith("audio/cd/track02.") && dungeon != null && dungeon.startsWith("audio/cd/track03.")
                        && "audio/eb01.mid".equals(m.music) && "audio/eb01.mid".equals(none.music) && !q.asking(),
                "with the CD tracks in the build the game asks at start-up; yes plays tune 1 as track 2 and tune 2 as track 3, no the"
                        + " MIDI, and without them it does not ask: " + title + ", " + dungeon + ", " + m.music);
    }

    /** The original's leftover codes, typed into the box that two seconds on the hero's portrait opens. */
    static void codeChecks(String[] args) {
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 7500);
        g.tap(320, 245);
        g.openPreparation();
        int ax = (g.viewWidth() - Game.W) / 2;
        h.asked = null;
        g.touchDown(ax + 140, 110);
        for (int i = 0; i < 60; i++) g.tick(16);
        boolean early = h.asked == null;
        for (int i = 0; i < 80; i++) g.tick(16);
        g.touchUp();
        boolean opened = h.asked != null && h.asked.equals(Lang.get(0, Lang.CODE_ASK));
        boolean shut = !g.classOpen(1) && !g.classOpen(4);
        g.textEntered("fon");
        boolean fighter = g.classOpen(1) && !g.classOpen(2);
        g.enterCode("WON ");
        boolean spaced = !g.classOpen(4);
        g.enterCode("ftawon");
        boolean all = g.classOpen(2) && g.classOpen(3) && g.classOpen(4);
        g.enterCode("B20");
        boolean points = g.matePoints() == 20 && g.mate().b0 == 0 && g.mate().b1 == 0 && g.mate().b2 == 0;
        check(early && opened && shut && fighter && spaced && all && points,
                "two seconds on the portrait opens the code box; FON opens the fighter, FTAWON every class, B20 gives the companion 20"
                        + " points, small letters count and a stray space spoils a code (" + early + opened + shut + fighter + spaced + all + points + ")");
    }

    /** The +5 magic names, the potions' borrowed looks, the keeper's welcomes and haggling by answering no. */
    static void magicNameChecks(String[] args) throws Exception {
        Harness h = new Harness(new File(args[0]));
        Item.Table table = new Item.Table(h);
        Game g = new Game(h, 7400);
        g.tap(320, 245);
        Item.Thing sword = new Item.Thing(table.get(21));
        sword.known = true;
        sword.prefix = 0;
        sword.atkBonus = 5;
        sword.plus = 2;
        String demon = g.magicText(sword);
        Item.Thing mail = new Item.Thing(table.get(26));
        mail.known = true;
        mail.prefix = 5;
        mail.dexBonus = 5;
        String mystic = g.magicText(mail);
        mail.prefix = 6;
        mail.dexBonus = 0;
        String miracle = g.magicText(mail);
        sword.plus = -5;
        String zero = g.magicText(sword);
        check(demon.equals("/ Demonbane magic ATK+7") && mystic.equals("/ Mystic magic DEX+5") && miracle.endsWith("Miracle magic LUCK UP")
                        && zero.endsWith("LUCK UP"),
                "each +5 has its own magic name, with the weapon's plus counted in: " + demon + "; " + mystic + "; " + miracle + "; at 0 " + zero);
        // a look at the box: a Guardian long sword, in English and in Japanese
        Item.Thing shown = g.giveItem(9);
        shown.known = true;
        shown.prefix = 1;
        shown.defBonus = 5;
        shown.plus = 3;
        shown.element = 4;
        on(g, "item");
        on(g, "row" + g.pack().indexOf(shown));
        h.save(g, new File(args[1]), "24b-item-magic.png");
        g.setLanguage(Lang.JA);
        h.save(g, new File(args[1]), "24c-item-magic-ja.png");
        g.setLanguage(Lang.EN);

        int borrowed = 0, lastFixed = 0;
        for (long seed = 7400; seed < 7410; seed++) {
            Game n = new Game(new Harness(new File(args[0])), seed);
            n.tap(320, 245);
            boolean same = true;
            for (int k = 0; k < 17; k++) same &= n.potionLookOf(k) == n.lookOfKind(Item.FIRST_RING + k);
            if (same) borrowed++;
            if (n.potionLookOf(17) == 17) lastFixed++;
        }
        check(borrowed == 10 && lastFixed == 10, "the potions take the rings' deal of looks and the last potion always the last look, as the"
                + " original's slip has it: " + borrowed + " and " + lastFixed + " of 10 games");

        java.util.Set<String> plain = new java.util.HashSet<>();
        for (int i = 0; i < 60; i++) plain.add(g.welcomeFor(0));
        String slayer = g.welcomeFor(3), killer = g.welcomeFor(55), hero = g.welcomeFor(90), none = g.welcomeFor(20);
        for (int i = 0; i < 20 && slayer.equals(String.format(Lang.get(0, Lang.GREET_FEI), "K")); i++) slayer = g.welcomeFor(3);
        for (int i = 0; i < 20 && hero.equals(String.format(Lang.get(0, Lang.GREET_FEI), "K")); i++) hero = g.welcomeFor(90);
        for (int i = 0; i < 20 && none != null; i++) none = g.welcomeFor(20);
        check(plain.size() == 2 && plain.contains(String.format(Lang.get(0, Lang.GREET_FEI), "K"))
                        && (plain.contains(String.format(Lang.get(0, Lang.GREET_BEGINNER), "K")) || plain.contains(String.format(Lang.get(0, Lang.GREET_SAFE), "K")))
                        && slayer.contains("TROLL KILLER") && hero.contains("most welcome") && none == null
                        && (killer.contains("MURDERER") || killer.contains("Fei")),
                "the keeper welcomes as the original: a jibe at Fei or a word for a beginner; a slayer by title; the hero warmly;"
                        + " " + plain.size() + " plain wordings, slayer \"" + slayer + "\"");
    }

    static void aimChecks(String[] args) {
        Game g = new Game(new Harness(new File(args[0])), 7300);
        g.tap(320, 245);
        int px = g.playerX(), py = g.playerY();
        // across the screen (east on the map is down-right, so a tile both east and north is straight right)
        boolean across = g.aimable(px + 4, py - 4) && !g.aimable(px + 5, py - 4) && g.aimable(px - 4, py + 4) && !g.aimable(px - 5, py + 4);
        // along a map axis: eight tiles, the ninth off the edge
        boolean axis = g.aimable(px + 8, py) && !g.aimable(px + 9, py) && g.aimable(px, py + 8) && !g.aimable(px, py + 9);
        // down the screen six diagonal steps, up it seven: the hero stands below the middle of the view
        boolean down = g.aimable(px + 6, py + 6) && !g.aimable(px + 7, py + 7);
        boolean up = g.aimable(px - 7, py - 7) && !g.aimable(px - 8, py - 8);
        check(across && axis && down && up, "aiming reaches the tiles the original's play view shows: across " + across
                + ", along an axis " + axis + ", down " + down + ", up " + up);

        // the confuse monsters scroll reaches 11 tiles off, not 12 (0x426850)
        int near = 0, far = 0, tried = 0;
        for (long seed = 7300; seed < 7306; seed++) {
            Game s = new Game(new Harness(new File(args[0])), seed);
            s.tap(320, 245);
            s.clearMonsters();
            int x = s.playerX(), y = s.playerY();
            Monster a = null, b = null;
            for (int i = 0; i < Dungeon.SIZE && (a == null || b == null); i++) {
                for (int j = 0; j < Dungeon.SIZE && (a == null || b == null); j++) {
                    int d = Math.max(Math.abs(i - x), Math.abs(j - y));
                    if (!s.dungeon().walkable(i, j)) continue;
                    if (a == null && d == 11) a = s.putMonster(1, i, j);
                    else if (b == null && d == 12) b = s.putMonster(1, i, j);
                }
            }
            if (a == null || b == null) continue;
            tried++;
            a.timedSleep = b.timedSleep = true;
            a.timer = b.timer = 999;
            s.useItem(s.pack().indexOf(s.giveItem(110)));
            if (a.confused) near++;
            if (b.confused) far++;
        }
        check(tried >= 3 && near == tried && far == 0, "the confuse monsters scroll reaches 11 tiles off and not 12: " + near + " and " + far + " of " + tried);
    }

    static void conditionChecks(String[] args) {
        Monster.Table table = new Monster.Table(new Harness(new File(args[0])));
        int walker = -1;
        for (Monster.Kind k : table.kinds.values()) {
            if ((k.flags & 0x400200a0) != 0 || (k.flags & 0x1000000) != 0 || (k.move & 0x1c4) != 0 || (k.flags2 & 0x4) != 0) continue;
            if (walker < 0 || k.number < walker) walker = k.number;
        }
        int together = 0, half = 0, everyOther = 0, woke = 0, games = 0;
        for (long seed = 1; seed <= 8; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.clearMonsters();
            Dungeon d = g.dungeon();
            int heroRegion = d.region(g.playerX(), g.playerY());
            int[] c = null;
            for (int r = 0; r < d.roomCount() && c == null; r++) if (100 + r != heroRegion) c = cellOf(g, 100 + r);
            if (c == null) continue;
            games++;
            // slowed, then confused: one timer, so both end on the same turn
            Monster m = g.putMonster(walker, c[0], c[1]);
            m.asleep = false;
            m.slowed = true;
            m.confused = true;
            m.timer = 9;
            boolean same = true;
            for (int t = 0; t < 20 && (m.confused || m.slowed); t++) {
                passTurns(g, 1);
                same &= m.confused == m.slowed;
            }
            if (same && !m.confused && !m.slowed) together++;
            // confused with a timer of 20: the random walk counts it twice, so about ten turns
            m.confused = true;
            m.timer = 20;
            int turns = 0;
            for (; turns < 30 && m.confused; turns++) passTurns(g, 1);
            if (turns >= 9 && turns <= 11) half++;
            // slowed for a long while: it acts on every other turn
            m.x = m.fromX = c[0];
            m.y = m.fromY = c[1];
            m.slowed = true;
            m.timer = 60;
            int moved = 0;
            for (int t = 0; t < 20; t++) {
                int x = m.x, y = m.y;
                passTurns(g, 1);
                if (m.x != x || m.y != y) moved++;
            }
            if (moved >= 8 && moved <= 11) everyOther++;
            m.slowed = false;
            // put to sleep for 6: it sleeps that many turns, whoever stands by, then wakes
            m.timedSleep = true;
            m.timer = 6;
            int slept = 0;
            for (; slept < 12 && m.timedSleep; slept++) passTurns(g, 1);
            if (slept == 6) woke++;
        }
        check(games >= 6 && together == games, "slowed and confused share one timer and end together: " + together + " of " + games);
        check(half == games, "a confused monster's timer runs twice a turn: 20 lasts about ten turns in " + half + " of " + games);
        check(everyOther == games, "a slowed monster acts every other turn: " + everyOther + " of " + games);
        check(woke == games, "a monster put to sleep wakes when its timer runs out, not before: " + woke + " of " + games);
    }

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
        if (!ok) failures++;
    }

    private static int failures;

    /** Checks for the item list, mini-map, identify and the force field scroll, kept apart from main's many locals. */
    private static void itemListChecks(String[] args, File out) throws Exception {
        // the item list: select, description, drop; the mini-map; aiming; pick-one identify
        Harness uh = new Harness(new File(args[0]));
        Game ug = new Game(uh, 41);
        ug.tap(320, 245);
        ug.clearMonsters();
        Item.Thing potion = ug.giveItem(68), field = ug.giveItem(104), mapScroll = ug.giveItem(108);
        on(ug, "item");
        on(ug, "row0");
        check(!ug.inDungeon() && ug.pack().size() == 6, "one tap on a row selects it without using it");
        uh.save(ug, out, "24-item-selected.png");
        on(ug, "cmd2");
        check(ug.inDungeon() && ug.pack().size() == 5 && ug.itemPositions().size() > 0
                        && ug.itemPositions().get(ug.itemPositions().size() - 1)[0] == ug.playerX(),
                "Drop puts the selected item on the hero's tile: " + ug.pack().size() + " left in the pack");
        int before = ug.pack().size();
        ug.drop(ug.pack().indexOf(potion));
        check(ug.pack().size() == before, "a second item cannot be dropped on the same tile");
        int seenBefore = 0, seenAfter = 0;
        for (int x = 0; x < Dungeon.SIZE; x++) for (int y = 0; y < Dungeon.SIZE; y++) if (ug.seenAt(x, y)) seenBefore++;
        ug.useItem(ug.pack().indexOf(mapScroll));
        for (int x = 0; x < Dungeon.SIZE; x++) for (int y = 0; y < Dungeon.SIZE; y++) if (ug.seenAt(x, y)) seenAfter++;
        check(seenBefore > 0 && seenBefore < 3600 && seenAfter == 3600, "the mini-map knows what has been seen, and the map scroll shows it all: "
                + seenBefore + " then " + seenAfter + " tiles");
        for (int i = 0; i < 10; i++) ug.tick(16);
        uh.save(ug, out, "25-mini-map.png");
        // identify: sometimes one item is picked, sometimes everything is identified
        int picked = 0, allKnown = 0;
        for (long seed = 1; seed <= 30; seed++) {
            Harness ih2 = new Harness(new File(args[0]));
            Game ig2 = new Game(ih2, seed);
            ig2.tap(320, 245);
            ig2.clearMonsters();
            Item.Thing unknownPotion = ig2.giveItem(70), scroll = ig2.giveItem(101);
            ig2.giveItem(72);
            ig2.useItem(ig2.pack().indexOf(scroll));
            if (ig2.choosingItem()) {
                String was = ig2.nameOf(unknownPotion);
                int row = ig2.pack().indexOf(unknownPotion);
                on(ig2, "row" + row);
                if (ig2.inDungeon() && !ig2.choosingItem() && !ig2.nameOf(unknownPotion).equals(was)) picked++;
            } else if (ig2.nameOf(unknownPotion).contains("Weakness")) {
                allKnown++;
            }
        }
        check(picked + allKnown == 30 && picked > allKnown && allKnown > 0,
                "the identify scroll lets you pick one item (" + picked + " of 30) or identifies everything (" + allKnown + ")");
        // the hero's look follows what they have on
        Harness oh = new Harness(new File(args[0]));
        Game og = new Game(oh, 51);
        og.tap(320, 245);
        og.clearMonsters();
        String start = og.heroSheetName();
        og.useItem(og.pack().indexOf(og.giveItem(43)));
        for (int i = 0; i < 40; i++) og.tick(16);
        String withShield = og.heroSheetName();
        og.useItem(og.pack().indexOf(og.giveItem(34)));
        for (int i = 0; i < 40; i++) og.tick(16);
        String inPlate = og.heroSheetName();
        og.useItem(og.pack().indexOf(og.giveItem(22)));
        for (int i = 0; i < 40; i++) og.tick(16);
        String withAxe = og.heroSheetName();
        oh.save(og, out, "26-hero-great-axe.png");
        int missing = 0;
        for (int wv : new int[]{0, 100, 200, 300, 400}) for (int av : new int[]{0, 10, 20}) for (int sv : new int[]{0, 1}) {
            if (sv == 1 && (wv == 200 || wv == 400)) continue;
            if (!new File(args[0], String.format("img/P_M%03d.png", wv + av + sv)).exists()) missing++;
        }
        check(start.equals("P_M110") && withShield.equals("P_M111") && inPlate.equals("P_M121") && withAxe.equals("P_M420") && missing == 0,
                "the hero's sprite follows sword, armour and shield: " + start + ", " + withShield + ", " + inPlate + ", " + withAxe);

        // what monsters carry and leave behind
        int carriers = 0, total = 0, withFood = 0, drakeShields = 0, drakes = 0, drakesBare = 0;
        Harness dh = new Harness(new File(args[0]));
        Game dg = new Game(dh, 47);
        dg.tap(320, 245);
        for (int f = 1; f <= 30; f++) {
            for (int rep = 0; rep < 6; rep++) {
                dg.goToFloor(f);
                for (Monster m : dg.monsters()) {
                    total++;
                    if (m.carried != null) {
                        carriers++;
                        if (m.carried.kind.category == Item.FOOD || m.carried.kind.category == Item.CHEST) withFood++;
                    }
                    if (m.kind.number == 3) {
                        drakes++;
                        if (m.carried != null && m.carried.kind.id == 48) drakeShields++;
                        if (m.carried == null) drakesBare++;
                    }
                }
            }
        }
        check(carriers > total * 8 / 10 && carriers < total && withFood == 0,
                "most monsters carry an item, never food or a chest: " + carriers + " of " + total);
        check(drakes > 0 && drakes == drakeShields + drakesBare && drakeShields > drakes * 8 / 10,
                "a drake carries the Pyro Guard unless its throw-away roll gave nothing: " + drakeShields + " of " + drakes);
        int drops = 0, slain = 0;
        for (long seed = 1; seed <= 40; seed++) {
            Harness kh = new Harness(new File(args[0]));
            Game kg = new Game(kh, seed);
            kg.tap(320, 245);
            kg.addExp(100000);
            int lyingBefore = kg.itemPositions().size(), alive = kg.monsters().size();
            for (int round = 0; round < 150 && kg.inDungeon() && kg.floor() == 1 && !kg.monsters().isEmpty(); round++) {
                Monster near = kg.monsters().get(0);
                kg.walkTo(near.x, near.y);
                for (int i = 0; i < 40; i++) kg.tick(16);
            }
            if (!kg.inDungeon() || kg.floor() != 1) continue;
            slain += alive - kg.monsters().size();
            drops += Math.max(0, kg.itemPositions().size() + kg.pack().size() - 3 - lyingBefore);
        }
        check(slain > 100 && drops > 0 && drops < slain / 4, "a defeated monster now and then leaves something: " + drops + " drops from " + slain + " monsters");

        // the force field scroll, laid down, takes the harm out of blows
        Harness ffh = new Harness(new File(args[0]));
        Game ffg = new Game(ffh, 43);
        ffg.tap(320, 245);
        ffg.goToFloor(9);
        ffg.drop(ffg.pack().indexOf(ffg.giveItem(104)));
        int hpStart = ffg.heroHp(), blows = 0;
        ffg.addGold(0);
        for (int t = 0; t < 150 && ffg.inDungeon(); t++) {
            ffg.search();
            for (int i = 0; i < 4; i++) ffg.tick(16);
        }
        for (String snd : ffh.sounds) if (snd.equals("se39") || snd.equals("se07")) blows++;
        check(ffg.inDungeon() && ffg.heroHp() >= hpStart, "standing on a laid force field scroll, floor 9's monsters do no harm: HP "
                + ffg.heroHp() + "/" + hpStart + " after " + blows + " blows and misses");
    }

    /** A game with a strong hero, no monsters, and one awake monster of a kind put beside the hero (or at a distance in a line). */
    private static Game arena(String[] args, long seed, int kind, int distance, Harness[] platform) {
        return arena(args, seed, kind, distance, platform, 700000);
    }

    private static Game arena(String[] args, long seed, int kind, int distance, Harness[] platform, int exp) {
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, seed);
        g.tap(320, 245);
        g.addExp(exp);
        g.clearMonsters();
        if (platform != null) platform[0] = h;
        // a direction with room for the monster and the cells between
        for (int d = 0; d < 8; d++) {
            boolean open = true;
            int x = g.playerX(), y = g.playerY();
            for (int n = 0; n < distance && open; n++) {
                open = g.dungeon().canStep(x, y, d);
                x += Dungeon.DX[d];
                y += Dungeon.DY[d];
                if (open && g.squire() != null && g.squire().x == x && g.squire().y == y) open = false;
            }
            if (open) {
                g.putMonster(kind, x, y);
                return g;
            }
        }
        return null;
    }

    private static void passTurns(Game g, int turns) {
        for (int t = 0; t < turns && g.inDungeon(); t++) {
            settle(g);
            g.search();
            for (int i = 0; i < 4; i++) g.tick(16);
        }
        settle(g);
    }

    /** Ticks until the blows of the last turn have played out and the hero can act again. */
    private static void settle(Game g) {
        for (int i = 0; i < 400 && g.inDungeon() && g.blowsPending(); i++) g.tick(16);
    }

    /** Ticks until the hero could act again: the last turn's shots, blows and hurt frames all played. */
    private static void settleReady(Game g) {
        for (int i = 0; i < 400 && g.inDungeon() && !g.ready(); i++) g.tick(16);
    }

    /** Checks for the monsters' own rules: chasing, special attacks, traps, searching, newcomers. */
    private static void monsterChecks(String[] args, File out) throws Exception {
        // every awake monster comes for the hero, from anywhere on the floor
        int arrived = 0;
        for (long seed = 1; seed <= 10; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.addExp(700000);
            for (int t = 0; t < 250 && g.inDungeon(); t++) {
                g.search();
                boolean near = false;
                // within five tiles: the companion goes out that far to meet them
                for (Monster m : g.monsters()) if (Math.max(Math.abs(m.x - g.playerX()), Math.abs(m.y - g.playerY())) <= 5) near = true;
                for (int i = 0; i < 4; i++) g.tick(16);
                if (near) {
                    arrived++;
                    break;
                }
            }
        }
        check(arrived >= 9, "monsters wake and come for a hero who stays put: reached him in " + arrived + " of 10 games");

        // special attacks, one kind at a time
        int stolenGold = 0, goldBack = 0, stolenItems = 0, atkDown = 0, frozen = 0, breathed = 0, drained = 0, levelDown = 0,
                heldCount = 0, splits = 0, rusted = 0, spelled = 0, hungry = 0, tired = 0, confusedBy = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Game g = arena(args, seed, 11, 1, null);
            if (g != null) {
                g.addGold(5000);
                passTurns(g, 40);
                if (g.gold() < 5000) {
                    stolenGold++;
                    Monster thief = g.monsters().isEmpty() ? null : g.monsters().get(0);
                    if (thief != null && thief.carried != null && thief.carried.count == 5000 - g.gold()
                            && Math.max(Math.abs(thief.x - g.playerX()), Math.abs(thief.y - g.playerY())) > 1) goldBack++;
                }
            }
            g = arena(args, seed, 13, 1, null);
            if (g != null) {
                for (int i = 0; i < 6; i++) g.giveItem(68);
                int had = g.pack().size();
                passTurns(g, 40);
                if (g.pack().size() < had) stolenItems++;
            }
            g = arena(args, seed, 17, 1, null, 400);
            if (g != null) {
                int was = g.heroAtkTotal();
                passTurns(g, 60);
                if (g.heroAtkTotal() < was) atkDown++;
            }
            g = arena(args, seed, 8, 3, null, 400);
            if (g != null) {
                // it breathes from where it stands, then closes in (it no longer waits behind the companion)
                int startFloor = g.floor();
                for (int t = 0; t < 120 && g.inDungeon() && g.floor() == startFloor && !g.statusName().equals("frozen"); t++) {
                    g.setHp(g.heroMaxHp());
                    passTurns(g, 1);
                    if (g.mateSleepTurns() > 0) break;
                }
                if (g.statusName().equals("frozen") || g.mateSleepTurns() > 0) frozen++;
            }
            Harness[] bh = new Harness[1];
            g = arena(args, seed, 38, 4, bh);
            if (g != null) {
                // the first breath, if it comes before the dragon has walked up: 20 to 30 from four tiles away
                int hp = g.heroHp();
                for (int t = 0; t < 8 && g.heroHp() == hp; t++) passTurns(g, 1);
                int lost = hp - g.heroHp();
                if (bh[0].sounds.contains("se23") && lost >= 20 && lost <= 30) breathed++;
            }
            g = arena(args, seed, 21, 1, null);
            if (g != null) {
                int max = g.heroMaxHp();
                passTurns(g, 60);
                if (g.heroMaxHp() < max) drained++;
            }
            g = arena(args, seed, 22, 1, null);
            if (g != null) {
                // the lowest level seen: defeating the Wraith afterwards can win the level back
                int lv = g.level(), lowestLevel = lv;
                for (int t = 0; t < 30 && g.inDungeon(); t++) {
                    passTurns(g, 1);
                    lowestLevel = Math.min(lowestLevel, g.level());
                }
                if (lowestLevel < lv) levelDown++;
            }
            g = arena(args, seed, 5, 1, null);
            if (g != null) {
                passTurns(g, 30);
                if (g.heldFast()) {
                    int x = g.playerX(), y = g.playerY();
                    Monster trap = g.monsters().get(0);
                    int away = -1;
                    for (int d = 0; d < 8; d++) {
                        int nx = x + Dungeon.DX[d], ny = y + Dungeon.DY[d];
                        if (g.dungeon().canStep(x, y, d) && !(nx == trap.x && ny == trap.y) && (g.squire() == null || g.squire().x != nx || g.squire().y != ny)) away = d;
                    }
                    if (away >= 0) {
                        g.setPad(away);
                        for (int i = 0; i < 60; i++) g.tick(16);
                        g.setPad(-1);
                    }
                    if (g.playerX() == x && g.playerY() == y) heldCount++;
                }
            }
            g = arena(args, seed, 18, 1, null);
            if (g != null) {
                Monster slime = g.monsters().get(0);
                slime.hp = 5000;
                for (int t = 0; t < 12 && g.inDungeon(); t++) {
                    g.walkTo(slime.x, slime.y);
                    for (int i = 0; i < 60; i++) g.tick(16);
                }
                if (g.monsters().size() > 1) splits++;
            }
            g = arena(args, seed, 0, 1, null);
            if (g != null) {
                Item.Thing mail = g.giveItem(31);
                g.useItem(g.pack().indexOf(mail));
                for (int i = 0; i < 40; i++) g.tick(16);
                passTurns(g, 40);
                if (mail.plus < 0) rusted++;
            }
            Harness[] dh = new Harness[1];
            g = arena(args, seed, 29, 3, dh);
            if (g != null) {
                int hp = g.heroHp();
                passTurns(g, 3);
                // the Demon's spell has its own sound (se78)
                if (g.heroHp() < hp && dh[0].sounds.contains("se78")) spelled++;
            }
            g = arena(args, seed, 33, 1, null);
            if (g != null) {
                int was = g.hunger();
                passTurns(g, 80);
                if (g.hunger() < was - 9) hungry++;
            }
            g = arena(args, seed, 32, 1, null, 400);
            if (g != null) {
                int lowest = 100;
                for (int t = 0; t < 40 && g.inDungeon(); t++) {
                    passTurns(g, 1);
                    lowest = Math.min(lowest, g.ch());
                }
                if (lowest <= 81) tired++;
            }
            g = arena(args, seed, 12, 1, null);
            if (g != null) {
                for (int t = 0; t < 40 && g.inDungeon() && !g.statusName().equals("confused"); t++) passTurns(g, 1);
                if (g.statusName().equals("confused")) confusedBy++;
            }
        }
        check(stolenGold >= 8 && goldBack == stolenGold, "the Leprechaun steals gold, vanishes with it and carries it: " + stolenGold + " of 12");
        check(stolenItems >= 8, "the Nymph steals an item: " + stolenItems + " of 12");
        check(atkDown >= 6, "the Rattlesnake's poison lowers attack: " + atkDown + " of 12");
        check(frozen >= 6, "the Ice Monster freezes the hero or the companion, from a distance or beside them: " + frozen + " of 12");
        check(breathed >= 5, "the Dragon breathes fire from a distance for 20 to 30: " + breathed + " of 12");
        check(drained >= 8, "the Vampire lowers maximum HP: " + drained + " of 12");
        check(levelDown >= 8, "the Wraith takes a level: " + levelDown + " of 12");
        check(heldCount >= 8, "the Venus Flytrap holds the hero in place: " + heldCount + " of 12");
        check(splits >= 8, "a Slime that survives a blow splits: " + splits + " of 12");
        check(rusted >= 8, "the Acid Vapor rusts chain mail: " + rusted + " of 12");
        check(spelled >= 8, "the Demon's spell reaches three tiles: " + spelled + " of 12");
        check(hungry >= 6, "the Black Bat drains fullness: " + hungry + " of 12");
        check(tired >= 6, "the Poison Spider drains CH: " + tired + " of 12");
        check(confusedBy >= 8, "the Medusa's gaze confuses: " + confusedBy + " of 12");

        // disguise and invisibility
        Harness[] hp = new Harness[1];
        Game mimicGame = arena(args, 3, 31, 3, hp);
        Monster mimic = mimicGame.monsters().get(0);
        boolean hiddenAtFirst = mimic.disguised;
        for (int i = 0; i < 10; i++) mimicGame.tick(16);
        hp[0].save(mimicGame, out, "27-mimic-as-chest.png");
        mimicGame.walkTo(mimic.x, mimic.y);
        for (int i = 0; i < 200; i++) mimicGame.tick(16);
        check(hiddenAtFirst && (!mimic.disguised || mimic.dyingAt >= 0), "the Mimic sits as a chest until the hero comes up to it");
        Game ghost = arena(args, 4, 15, 2, hp);
        check(ghost.monsters().get(0).invisible, "the Phantom cannot be seen");

        // traps
        int darts = 0, dodges = 0, fell = 0, moved = 0, stuck = 0, slept = 0, wrongDamage = 0;
        for (long seed = 1; seed <= 40; seed++) {
            for (int kind = 0; kind <= 4; kind++) {
                Harness h = new Harness(new File(args[0]));
                Game g = new Game(h, seed);
                g.tap(320, 245);
                g.clearMonsters();
                int dir = -1;
                for (int d = 0; d < 8; d++) {
                    int nx = g.playerX() + Dungeon.DX[d], ny = g.playerY() + Dungeon.DY[d];
                    if (g.dungeon().canStep(g.playerX(), g.playerY(), d) && (g.squire() == null || g.squire().x != nx || g.squire().y != ny)) dir = d;
                }
                if (dir < 0) continue;
                int tx = g.playerX() + Dungeon.DX[dir], ty = g.playerY() + Dungeon.DY[dir];
                g.setTrap(tx, ty, kind);
                int hpBefore = g.heroHp(), floorBefore = g.floor();
                g.setPad(dir);
                for (int i = 0; i < 16; i++) g.tick(16);
                g.setPad(-1);
                for (int i = 0; i < 6; i++) g.tick(16);
                boolean sprung = g.floor() != floorBefore || !g.statusName().equals("normal") || g.heroHp() < hpBefore
                        || g.playerX() != tx || g.playerY() != ty;
                if (!sprung) {
                    dodges++;
                    continue;
                }
                if (kind == 0 && g.floor() == floorBefore + 1) fell++;
                if (kind == 1 && g.statusName().equals("leg trap")) stuck++;
                if (kind == 2 && (g.playerX() != tx || g.playerY() != ty)) moved++;
                if (kind == 3) {
                    darts++;
                    int lost = hpBefore - g.heroHp();
                    // 2 to 6, less the point of HP that may come back in the same turn
                    if (lost < 1 || lost > 6) wrongDamage++;
                }
                if (kind == 4 && g.statusName().equals("asleep")) slept++;
            }
        }
        check(fell >= 20 && stuck >= 20 && moved >= 20 && darts >= 20 && slept >= 20 && wrongDamage == 0,
                "traps: trap door " + fell + ", leg irons " + stuck + ", teleport " + moved + ", dart " + darts + " (2 to 6 damage, " + wrongDamage + " outside), sleeping fog "
                        + slept + " of 40 each");
        check(dodges >= 15 && dodges <= 70, "a level 1 trainee dodges about one trap in five: " + dodges + " of 200");
        int badFloors = 0, deepTraps = 0;
        Harness th = new Harness(new File(args[0]));
        Game tg = new Game(th, 77);
        tg.tap(320, 245);
        for (int f = 1; f <= 30; f++) {
            tg.goToFloor(f);
            int count = 0;
            for (int x = 0; x < Dungeon.SIZE; x++) for (int y = 0; y < Dungeon.SIZE; y++) {
                if (tg.trapAt(x, y) < 0) continue;
                count++;
                if (tg.trapAt(x, y) > 6 || !tg.trapHiddenAt(x, y) || !tg.dungeon().walkable(x, y)) badFloors++;
            }
            int lo = f <= 2 ? 0 : f <= 7 ? 0 : f <= 11 ? 1 : f <= 16 ? 2 : f <= 21 ? 2 : f <= 28 ? 3 : 5;
            int hi = f <= 2 ? 0 : f <= 7 ? 2 : f <= 11 ? 2 : f <= 16 ? 3 : f <= 21 ? 4 : f <= 28 ? 5 : 10;
            if (count < lo || count > hi) badFloors++;
            if (f == 30) deepTraps = count;
        }
        check(badFloors == 0, "every floor has the original's number of hidden traps (none on floors 1-2, " + deepTraps + " on floor 30)");
        // searching finds a hidden trap beside the hero
        int found = 0;
        for (long seed = 1; seed <= 10; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.clearMonsters();
            int dir = twoOpenSteps(g.dungeon(), g.playerX(), g.playerY());
            if (dir < 0) continue;
            int tx = g.playerX() + Dungeon.DX[dir], ty = g.playerY() + Dungeon.DY[dir];
            g.setTrap(tx, ty, 3);
            for (int t = 0; t < 12; t++) g.search();
            if (!g.trapHiddenAt(tx, ty)) found++;
            if (seed == 1) {
                for (int i = 0; i < 6; i++) g.tick(16);
                h.save(g, out, "28-trap-found.png");
            }
        }
        check(found >= 8, "Search finds a hidden trap next to the hero: " + found + " of 10");
        // newcomers
        Harness wh = new Harness(new File(args[0]));
        Game wgame = new Game(wh, 81);
        wgame.tap(320, 245);
        wgame.addExp(700000);
        wgame.clearMonsters();
        int most = 0;
        for (int t = 0; t < 300; t++) {
            // an adventurer who comes up to talk is sent away
            if (!wgame.inDungeon() && wgame.asking()) on(wgame, "no");
            if (!wgame.inDungeon()) break;
            wgame.search();
            most = Math.max(most, wgame.monsters().size());
            if (!wgame.monsters().isEmpty()) wgame.clearMonsters();
        }
        check(most == 1, "on an emptied floor a newcomer arrives every 70 turns, one at a time");
    }

    private static Game stickGame(Harness h, long seed, int width) {
        h.frame = new BufferedImage(width * ZOOM, Game.H * ZOOM, BufferedImage.TYPE_INT_ARGB);
        h.g = zoomed(h.frame);
        Game g = new Game(h, seed);
        g.setViewWidth(width);
        g.tap(width / 2, 245);
        g.setViewWidth(width);
        g.setStickAims(false);
        g.clearMonsters();
        return g;
    }

    private static void rest(Game g, int ticks) { for (int i = 0; i < ticks; i++) g.tick(16); }

    /** The walking stick: its eight ways, its middle, its place and size; the buttons along the top. */
    private static void stickChecks(String[] args, File out) throws Exception {
        Harness h = new Harness(new File(args[0]));
        Game g = stickGame(h, 9561, 936);
        int[] mid = g.spot("padsearch");
        // each way from the ring at once, and by pushing the knob from wherever on it the thumb landed
        int ring = 0, pushed = 0;
        for (int d = 0; d < 8; d++) {
            int[] at = g.spot("pad" + d);
            g.touchDown(at[0], at[1]);
            if (g.heldWay() == d) ring++;
            g.touchUp();
            rest(g, 60);
            g.clearMonsters();
            int sx = mid[0] + 9, sy = mid[1] - 7, turn = g.turns();
            g.touchDown(sx, sy);
            boolean none = g.heldWay() < 0;
            double a = d * Math.PI / 4;
            g.touchMove(sx + (int) Math.round(30 * Math.sin(a)), sy - (int) Math.round(30 * Math.cos(a)));
            if (none && g.heldWay() == d) pushed++;
            g.touchUp();
            rest(g, 60);
            g.clearMonsters();
        }
        check(ring == 8 && pushed == 8, "stick: all eight ways, from the ring (" + ring + ") and by pushing the knob (" + pushed + ")");
        // a thumb wavering on the edge between two ways keeps the one it has, and one well into the next takes it
        int changes = 0, last = 0;
        g.touchDown(g.spot("pad0")[0], g.spot("pad0")[1]);
        for (int i = 0; i < 40; i++) {
            double a = Math.toRadians(22.5 + (i % 2 == 0 ? 5 : -5));
            g.touchMove(mid[0] + (int) Math.round(60 * Math.sin(a)), mid[1] - (int) Math.round(60 * Math.cos(a)));
            if (g.heldWay() != last) changes++;
            last = g.heldWay();
        }
        double b = Math.toRadians(34);
        g.touchMove(mid[0] + (int) Math.round(60 * Math.sin(b)), mid[1] - (int) Math.round(60 * Math.cos(b)));
        boolean next = g.heldWay() == 1;
        // far outside the ring it still steers; back in the middle it stops, and that is no search
        g.touchMove(mid[0] + 300, mid[1]);
        boolean outside = g.heldWay() == 2;
        g.touchMove(mid[0], mid[1]);
        boolean stops = g.heldWay() < 0;
        rest(g, 60);
        int turn = g.turns();
        g.touchUp();
        rest(g, 10);
        check(changes == 0 && next && outside && stops && g.turns() == turn, "stick: no flicker between two ways (" + changes + "), steers past its edge, stops in the middle: "
                + next + outside + stops);
        // the place of the old class command and ITEM is floor again; HELP is gone from the screen
        g.tap(936 - 40, Game.H - 24);
        boolean clear = g.inDungeon();
        rest(g, 200);
        g.clearMonsters();
        h.save(g, out, "91-stick-play.png");
        int opened = 0;
        on(g, "item");
        if (!g.inDungeon()) opened++;
        h.save(g, out, "91-stick-items.png");
        g.tap(5, 300);
        on(g, "menu");
        if (g.menuOpen()) opened++;
        h.save(g, out, "91-menu.png");
        g.tap(5, 300);
        if (g.inDungeon()) opened++;
        menu(g, "option");
        if (g.optionsOpen()) opened++;
        g.tap((936 - 400) / 2 + 250, (Game.H - 320) / 2 + 286);
        menu(g, "help");
        if (g.helpShown()) opened++;
        g.tap(5, 300);
        check(clear && opened == 5 && g.inDungeon(), "ITEM and MENU work from the top, and OPTION and HELP from the menu (" + opened + "); the bottom right corner is floor");
        // the companion's panel: a tap opens its window with what it has eaten; the stance still works, a touch outside closes it
        g.mate().bagSize = 3;
        on(g, "squire");
        h.save(g, out, "95-mate-empty.png");
        boolean oneRow = g.mate().bag.isEmpty() && g.eatenHeight() == 36;
        g.tap(5, 300);
        g.mate().bag.add(g.giveItem(Item.BREAD));
        g.mate().ch = 60;
        g.squire().hp = g.squire().maxHp / 2;
        g.setMateState(local.elderblaze.core.Companion.CONFUSED, 5);
        h.save(g, out, "95-mate-panel.png");
        on(g, "squire");
        boolean list = g.eatenOpen();
        h.save(g, out, "95-mate-eaten.png");
        on(g, "squire+");
        boolean stance = g.mate().slider == 88 && g.eatenOpen();
        on(g, "eaten");
        boolean shut = !g.eatenOpen() && !g.inDungeon();
        g.tap(5, 300);
        g.setMateState(local.elderblaze.core.Companion.CONFUSED, 0);
        g.mate().flags = 0;
        // as wide as the window and on the screen however full it is, with the longest names there are
        Item.Table table = new Item.Table(h);
        List<Item.Thing> before = new java.util.ArrayList<>(g.mate().bag);
        boolean fits = true;
        for (int l = 0; l < 3; l++) {
            g.setLanguage(l);
            g.mate().bag.clear();
            g.mate().bagSize = 7;
            List<Item> kinds = new java.util.ArrayList<>();
            for (int id = 0; id < 200; id++) if (table.get(id) != null) kinds.add(table.get(id));
            final int by = l;
            for (int n = 0; n < 7; n++) {
                Item longest = null;
                for (Item k : kinds) if (k.equipment() && (longest == null || k.name[by].length() > longest.name[by].length())) longest = k;
                kinds.remove(longest);
                Item.Thing t = new Item.Thing(longest);
                t.plus = 10;
                t.known = true;
                g.mate().bag.add(t);
            }
            on(g, "squire");
            h.save(g, out, "95-mate-full-" + l + ".png");
            int[] box = g.eatenPlace();
            fits &= box[2] == 248 && box[0] == (936 - 248) / 2 && box[1] + box[3] <= Game.H - 8;
            on(g, "squire+");
            fits &= g.mate().slider == 88 && g.eatenOpen();
            g.tap(5, 300);
        }
        g.setLanguage(0);
        g.mate().bagSize = 3;
        g.mate().bag.clear();
        g.mate().bag.addAll(before);
        check(fits, "the eaten list is as wide as the companion's window, and stays on the screen when it is full");
        check(oneRow && list && stance && shut && g.eatenHeight() == 36 && g.inDungeon(), "the companion's panel opens its window and its list, with no blank rows: " + oneRow + list + stance + shut);
        rest(g, 5);
        // a second finger on a button at the top while the thumb walks: it opens once the step is done
        int way = twoOpenSteps(g.dungeon(), g.playerX(), g.playerY());
        g.touchDown(g.spot("pad" + way)[0], g.spot("pad" + way)[1]);
        rest(g, 4);
        g.rightTap(g.spot("item")[0], g.spot("item")[1]);
        rest(g, 80);
        boolean bag = !g.inDungeon();
        g.touchUp();
        g.tap(5, 300);
        check(bag && g.inDungeon(), "stick: a second finger opens ITEM while the thumb is on the stick");

        // moved from OPTION: dragged, kept on the screen, sized, remembered, put back
        menu(g, "movestick");
        boolean setting = g.stickSetting();
        h.save(g, out, "92-stick-setting.png");
        turn = g.turns();
        int[] from = g.spot("padsearch");
        g.touchDown(from[0] + 10, from[1] + 5);
        g.touchMove(710, 305);
        g.touchUp();
        int[] to = g.spot("padsearch");
        boolean moved = Math.abs(to[0] - 700) <= 1 && to[1] == 300;
        g.touchDown(to[0], to[1]);
        g.touchMove(2000, 2000);
        int[] corner = g.spot("padsearch");
        g.touchMove(-500, -500);
        int[] other = g.spot("padsearch");
        boolean kept = corner[0] < 936 - 50 && corner[1] < Game.H - 50 && other[0] > 50 && other[1] > 100;
        g.touchMove(800, 340);
        g.touchUp();
        on(g, "stick0");
        int small = g.spot("padsearch")[1] - g.spot("pad0")[1];
        on(g, "stick2");
        int large = g.spot("padsearch")[1] - g.spot("pad0")[1];
        on(g, "stick1");
        h.save(g, out, "92-stick-moved.png");
        on(g, "stick4");
        rest(g, 30);
        boolean done = g.inDungeon() && !g.stickSetting() && g.turns() == turn;
        g.sayFor("The message band moves out of the way of the stick, wherever it has been put on the screen by the player.");
        h.save(g, out, "92-stick-right.png");
        int[] now = g.spot("padsearch"), p2 = g.spot("pad2");
        g.touchDown(p2[0], p2[1]);
        boolean steers = g.heldWay() == 2;
        g.touchUp();
        rest(g, 60);
        Game again = new Game(h, 9);
        again.setViewWidth(936);
        boolean remembered = again.spot("padsearch")[0] == now[0] && again.spot("padsearch")[1] == now[1];
        check(setting && moved && kept && large > small && done && steers && remembered,
                "stick: dragged to another place, never off the screen, three sizes, remembered: " + setting + moved + kept + (large > small) + done + steers + remembered);
        menu(g, "movestick");
        on(g, "stick3");
        boolean home = g.spot("padsearch")[0] == mid[0] && g.spot("padsearch")[1] == mid[1];
        on(g, "stick4");
        check(home && g.inDungeon(), "stick: Reset puts it back");

        // pushed, and a squarer screen, in the three languages
        for (int l = 0; l < 3; l++) {
            int width = l == 1 ? 640 : l == 2 ? 936 : 800;
            Harness h2 = new Harness(new File(args[0]));
            Game q = stickGame(h2, 9561, width);
            q.setLanguage(l);
            q.touchDown(q.spot("pad1")[0], q.spot("pad1")[1]);
            rest(q, 3);
            q.sayFor("Slime takes 7 damage.");
            h2.save(q, out, "93-stick-" + width + "-" + l + ".png");
            q.touchUp();
            rest(q, 60);
            q.clearMonsters();
            menu(q, "help");
            h2.save(q, out, "94-stick-help-" + l + ".png");
            q.tap(400, 200);
            menu(q, "movestick");
            h2.save(q, out, "94-stick-set-" + l + ".png");
            check(q.stickSetting(), "stick: its settings open at width " + width);
            if (l != 2) continue;
            // Glass unless another was chosen, also over what the version before wrote; the stick's place and size stay
            boolean glass = q.stickStyleNow() == 2;
            h2.store("stick", "2,500,300,0");
            Game old = new Game(h2, 5);
            old.setViewWidth(width);
            glass &= old.stickStyleNow() == 2 && old.spot("padsearch")[0] == 468;
            check(glass, "stick: Glass is the game's own style, and an older setting keeps its place");
            // every style can be picked, is remembered, and has its pictures
            int styles = 0;
            for (int k = 0; k < 6; k++) {
                on(q, "stick" + (5 + k));
                on(q, "stick4");
                int[] at = q.spot("pad3");
                q.touchDown(at[0], at[1]);
                rest(q, 2);
                h2.save(q, out, "96-style-" + k + ".png");
                q.touchUp();
                rest(q, 60);
                q.clearMonsters();
                if (new Game(h2, 5).stickStyleNow() == k && q.inDungeon()) styles++;
                menu(q, "movestick");
            }
            check(styles == 6, "stick: six styles, each remembered: " + styles);
        }

        // no width puts one control over another
        int over = 0;
        for (int width = Game.W; width <= 1100; width += 5) {
            g.setViewWidth(width);
            int end = 0;
            int[][] c = g.topBoxes();
            for (int i = 0; i < c.length; i++) {
                if (c[i][0] < 88 || c[i][0] + c[i][2] > width - 138 || c[i][1] < 16) over++;
                for (int k = 0; k < i; k++)
                    if (c[i][0] < c[k][0] + c[k][2] && c[k][0] < c[i][0] + c[i][2] && c[i][1] < c[k][1] + c[k][3] && c[k][1] < c[i][1] + c[i][3]) over++;
            }
        }
        check(over == 0, "the buttons along the top fit between the bar and the panel at every width: " + over);

        // fingers anywhere, in any order, for a long while
        String broke = "";
        int walking = 0;
        for (long seed = 1; seed <= 8 && broke.isEmpty(); seed++) {
            java.util.Random dice = new java.util.Random(seed);
            Game f = stickGame(new Harness(new File(args[0])), 8000 + seed, seed % 2 == 0 ? 936 : 640);
            try {
                for (int n = 0; n < 2500; n++) {
                    int x = dice.nextInt(f.viewWidth()), y = dice.nextInt(Game.H), what = dice.nextInt(10);
                    if (what < 4) f.touchDown(x, y);
                    else if (what < 6) f.touchMove(x, y);
                    else if (what < 9) f.touchUp();
                    else f.rightTap(x, y);
                    rest(f, dice.nextInt(12) == 0 ? 40 : 2);
                    if (n % 200 == 0) f.render();
                    if (f.heroHp() < 5) f.setHp(14);
                }
                f.touchUp();
                rest(f, 400);
                if (f.heldWay() >= 0) walking++;
            } catch (RuntimeException ex) {
                java.io.StringWriter sw = new java.io.StringWriter();
                ex.printStackTrace(new java.io.PrintWriter(sw));
                broke = " seed " + seed + ": " + sw;
            }
        }
        check(broke.isEmpty() && walking == 0, "stick: 20000 random touches break nothing and leave no way held (" + walking + ")" + broke);
    }

    private static void down(Game g, int id, String name, boolean first) {
        int[] at = g.spot(name);
        g.fingerDown(id, at[0], at[1], first);
    }

    /** A game with the stick that only turns, the hero alone in a room with floor all round for two steps. */
    private static Game aimGame(Harness h, long seed, int width) { return roomy(stickGame(h, seed, width)); }

    private static Game roomy(Game g) {
        g.setStickAims(true);
        g.leaveSquire();
        for (int f = 1; f < 200; f++) {
            Dungeon d = g.dungeon();
            boolean open = true;
            for (int k = 0; k < 8; k++) for (int n = 1; n <= 2; n++) open &= d.walkable(g.playerX() + n * Dungeon.DX[k], g.playerY() + n * Dungeon.DY[k]);
            if (open && g.adventurer() == null) break;
            g.goToFloor(1 + f % 20);
        }
        g.clearMonsters();
        rest(g, 30);
        return g;
    }

    /** The stick that only turns the hero, with MOVE and ATTACK beside it. */
    /** The fires stay where they stand, and the companion fights an adventurer who has turned on the hero. */
    private static void partnerFoeChecks(String[] args, File out) throws Exception {
        Harness h = new Harness(new File(args[0]));
        int still = 0, sets = 0;
        for (int floor : new int[]{1, 3, 5, 6, 8, 10, 11, 13, 16, 18, 20, 21, 23, 26, 28, 30, 61, Game.SHOP, Game.TEMPLE}) {
            Game g = new Game(h, 9700);
            g.goToFloor(floor);
            sets++;
            boolean same = true;
            for (int f = 0; f < 8; f++) same &= g.decorMiddle(Dungeon.FIXTURE_FIRST + f) == g.decorMiddle(Dungeon.FIXTURE_FIRST);
            if (same) still++;
        }
        check(still == sets, "fires: every picture of a fire hangs on the same spot, on all kinds of floor (" + still + " of " + sets + ")");

        int games = 0, fought = 0, died = 0, calm = 0, held = 0;
        for (long seed = 9710; seed < 9722; seed++) {
            for (int kind = 0; kind < 3; kind++) {
                Game g = facing(args, seed, Game.BAIAN, 2);
                if (g == null || !g.squireAlive()) continue;
                Monster foe = g.adventurer();
                foe.hp = foe.maxHp = 90;
                g.mate().order = kind == 2 ? 1 : -1;
                g.mate().slider = 20;
                if (kind != 1) g.angerAdventurer();
                for (int turn = 0; turn < 14; turn++) {
                    g.clearMonsters();
                    g.squire().hp = g.squire().maxHp;
                    g.search();
                    for (int i = 0; i < 60; i++) g.tick(16);
                }
                if (kind == 0) {
                    games++;
                    if (foe.hp < 90) fought++;
                    foe.hp = 1;
                    for (int turn = 0; turn < 20 && g.adventurer() == foe && foe.dyingAt < 0; turn++) {
                        g.clearMonsters();
                        g.search();
                        for (int i = 0; i < 60; i++) g.tick(16);
                    }
                    if (g.adventurer() != foe || foe.dyingAt >= 0) died++;
                } else if (foe.hp == 90) {
                    if (kind == 1) calm++;
                    else held++;
                }
            }
        }
        check(games > 5 && fought == games && died == games, "companion: it goes for an adventurer who has turned on the hero, hurts and beats them (" + fought + ", " + died + " of " + games + ")");
        check(calm == games && held == games, "companion: it leaves a friendly one alone, and strikes nobody when told to defend (" + calm + ", " + held + " of " + games + ")");
    }

    private static void aimStickChecks(String[] args, File out) throws Exception {
        Harness h = new Harness(new File(args[0]));
        Game fresh = new Game(h, 3);
        check(fresh.stickAims(), "stick: a new game has the stick that only turns, with MOVE and ATTACK");
        Game g = aimGame(h, 9561, 936);
        int x = g.playerX(), y = g.playerY(), turn = g.turns(), faced = 0;
        for (int d = 0; d < 8; d++) {
            down(g, 0, "pad" + d, true);
            rest(g, 40);
            if (g.heroFacing() == d) faced++;
            g.fingerUp(0);
            rest(g, 5);
            if (g.heroFacing() == d) faced++;
        }
        check(faced == 16 && g.turns() == turn && g.playerX() == x && g.playerY() == y, "stick: it turns the hero all eight ways, held or let go, and no turn goes by (" + faced + ")");
        down(g, 0, "padsearch", true);
        g.fingerUp(0);
        check(g.turns() == turn + 1, "stick: a tap on its middle still searches");
        rest(g, 60);
        g.clearMonsters();

        // MOVE: a tap is one step the way faced; held it goes on, and the stick steers it, whichever thumb came first
        x = g.playerX();
        y = g.playerY();
        g.face(2);
        down(g, 0, "move", true);
        rest(g, 4);
        g.fingerUp(0);
        rest(g, 60);
        boolean one = g.playerX() == x + Dungeon.DX[2] && g.playerY() == y + Dungeon.DY[2];
        int ways = 0;
        for (int order = 0; order < 2; order++) {
            g = aimGame(h, 9561, 936);
            x = g.playerX();
            y = g.playerY();
            down(g, order, order == 0 ? "move" : "pad6", true);
            down(g, 1 - order, order == 0 ? "pad6" : "move", false);
            for (int i = 0; i < 200 && g.playerX() == x && g.playerY() == y; i++) rest(g, 1);
            // the first step of the first order had set off the way the hero stood; the next goes where the stick points
            int x1 = g.playerX(), y1 = g.playerY();
            for (int i = 0; i < 200 && g.playerX() == x1 && g.playerY() == y1; i++) rest(g, 1);
            if (g.playerX() == x1 + Dungeon.DX[6] && g.playerY() == y1 + Dungeon.DY[6]) ways++;
            // the stick let go: MOVE goes on; MOVE let go: the hero stands
            g.fingerUp(1);
            boolean on = g.heldWay() == 6;
            g.fingerUp(0);
            if (on && g.heldWay() < 0) ways++;
            rest(g, 60);
            x1 = g.playerX();
            y1 = g.playerY();
            turn = g.turns();
            rest(g, 60);
            if (g.playerX() == x1 && g.playerY() == y1 && g.turns() == turn) ways++;
        }
        check(one && ways == 6, "MOVE: a tap is one step (" + one + "); held it goes on and the stick steers it, in either order (" + ways + ")");

        // MOVE never strikes one who is seen; ATTACK does, and turns to one beside when nobody is in front
        g = aimGame(h, 9561, 936);
        x = g.playerX();
        y = g.playerY();
        g.setHp(14);
        local.elderblaze.core.Monster m = g.putMonster(1, x + Dungeon.DX[2], y + Dungeon.DY[2]);
        m.asleep = true;
        m.hp = m.maxHp = 90;
        g.face(2);
        turn = g.turns();
        down(g, 0, "move", true);
        rest(g, 80);
        h.save(g, out, "97-aim-foe.png");
        g.fingerUp(0);
        boolean spared = m.hp == 90 && g.turns() == turn && g.playerX() == x && g.playerY() == y;
        g.face(7);
        boolean seen = g.wouldStrike() == m;
        down(g, 0, "attack", true);
        g.fingerUp(0);
        boolean struck = g.turns() == turn + 1 && g.heroFacing() == 2;
        rest(g, 120);
        boolean once = g.turns() == turn + 1;
        check(spared && seen && struck && once, "MOVE never strikes a monster in sight (" + spared + "); a tap on ATTACK is one blow, turning to the one beside (" + seen + struck + once + ")");
        // the one in front goes before the others beside
        local.elderblaze.core.Monster other = g.putMonster(1, x + Dungeon.DX[5], y + Dungeon.DY[5]);
        other.asleep = true;
        g.face(5);
        boolean front = g.wouldStrike() == other;
        g.face(3);
        boolean near = g.wouldStrike() == m;
        check(front && near, "ATTACK takes the one in front, else the one with the least turning (" + front + near + ")");
        // held, it strikes again and again
        turn = g.turns();
        m.hp = m.maxHp = 99;
        other.hp = other.maxHp = 99;
        down(g, 0, "attack", true);
        for (int i = 0; i < 250; i++) {
            g.setHp(14);
            rest(g, 1);
        }
        g.fingerUp(0);
        int blows = g.turns() - turn;
        g.setHp(14);
        rest(g, 100);
        int after = g.turns() - turn;
        check(blows >= 3 && after <= blows + 1, "ATTACK held strikes on (" + blows + "), and stops when it is let go (" + after + ")");
        // nobody there: no turn goes by; one that is not seen is struck only where the hero looks, and not told of
        g.clearMonsters();
        rest(g, 60);
        turn = g.turns();
        down(g, 0, "attack", true);
        rest(g, 100);
        g.fingerUp(0);
        boolean idle = g.turns() == turn && g.wouldStrike() == null;
        for (int kind = 1; kind < 40; kind++) {
            g.clearMonsters();
            m = g.putMonster(kind, g.playerX() + Dungeon.DX[2], g.playerY() + Dungeon.DY[2]);
            if (m.invisible) break;
        }
        m.asleep = true;
        m.hp = m.maxHp = 90;
        g.face(3);
        boolean untold = g.wouldStrike() == null;
        down(g, 0, "attack", true);
        g.fingerUp(0);
        untold &= g.turns() == turn;
        g.face(2);
        untold &= g.wouldStrike() == null;
        down(g, 0, "attack", true);
        g.fingerUp(0);
        check(idle && untold && g.turns() == turn + 1, "ATTACK with nobody there takes no turn (" + idle + "), and gives no unseen monster away (" + untold + ")");

        // a press during the hero's own step waits its turn
        g = aimGame(h, 9561, 936);
        x = g.playerX();
        y = g.playerY();
        m = g.putMonster(1, x + 2 * Dungeon.DX[2], y + 2 * Dungeon.DY[2]);
        m.asleep = true;
        m.hp = m.maxHp = 90;
        g.face(2);
        turn = g.turns();
        down(g, 0, "move", true);
        rest(g, 4);
        g.fingerUp(0);
        down(g, 0, "attack", true);
        g.fingerUp(0);
        rest(g, 100);
        check(g.playerX() == x + Dungeon.DX[2] && g.turns() == turn + 2 && g.heroFacing() == 2,
                "ATTACK pressed during a step comes after it");

        // an archer and a wizard strike from afar: along the way faced first, else the nearest in plain sight
        for (int c = Game.ARCHER; c <= Game.WIZARD; c++) {
            Harness[] own = new Harness[1];
            Game a = roomy(classGame(args, 74, c, own));
            check(a.wouldStrike() == null, "ATTACK of class " + c + " has nobody to strike on an emptied floor");
            x = a.playerX();
            y = a.playerY();
            local.elderblaze.core.Monster far = a.putMonster(1, x + 2 * Dungeon.DX[2], y + 2 * Dungeon.DY[2]);
            far.asleep = true;
            far.hp = far.maxHp = 90;
            local.elderblaze.core.Monster side = a.putMonster(1, x + 2 * Dungeon.DX[5], y + 2 * Dungeon.DY[5]);
            side.hp = side.maxHp = 90;
            side.asleep = true;
            a.face(2);
            boolean ahead = a.wouldStrike() == far;
            a.face(5);
            ahead &= a.wouldStrike() == side;
            own[0].save(a, out, "97-aim-far-" + c + ".png");
            turn = a.turns();
            down(a, 0, "attack", true);
            a.fingerUp(0);
            check(ahead && a.turns() == turn + 1 && a.heroFacing() == 5 && a.playerX() == x && a.playerY() == y, "ATTACK of class " + c + " strikes from afar, the way the hero faces");
        }

        // a friend in front is asked about first, and never walked into by mistake
        g = aimGame(h, 9561, 936);
        x = g.playerX();
        y = g.playerY();
        g.putAdventurer(0, x + Dungeon.DX[2], y + Dungeon.DY[2]);
        g.face(2);
        turn = g.turns();
        boolean friend = g.adventurer() != null && !g.adventurerHostile() && g.wouldStrike() == null;
        down(g, 0, "attack", true);
        g.fingerUp(0);
        check(friend && g.asking() && g.turns() == turn, "ATTACK at a friendly adventurer asks first");

        // the buttons: apart from each other, the stick and the panels at every size, width and side; moved, remembered, put back
        int over = 0;
        for (int width : new int[]{640, 800, 936, 1100}) for (int size = 0; size < 3; size++) for (int side = 0; side < 2; side++) {
            h.store("stick", size + "," + (side == 0 ? -1 : 900) + ",-1,2,1");
            Game b = new Game(h, 5);
            b.setViewWidth(width);
            int[][] at = {b.spot("padsearch"), b.spot("attack"), b.spot("move")};
            for (int i = 0; i < 3; i++) {
                int ri = b.buttonRadius(i);
                if (!b.stickAims() || at[i][0] < ri || at[i][0] > width - ri || at[i][1] > Game.H - ri || at[i][1] < 124 + ri) over++;
                for (int k = 0; k < i; k++) if (Math.hypot(at[i][0] - at[k][0], at[i][1] - at[k][1]) < ri + b.buttonRadius(k) + 4) over++;
            }
            if (at[1][0] > width / 2 != (side == 0)) over++;
        }
        check(over == 0, "MOVE and ATTACK stand clear of each other and the stick, on the side it leaves free: " + over);
        h.store("stick", null);
        g = aimGame(h, 9561, 936);
        menu(g, "movestick");
        int[] home = g.spot("attack"), stick = g.spot("padsearch"), first = g.spot("move");
        g.touchDown(home[0] + 5, home[1] - 5);
        g.touchMove(605, 295);
        g.touchUp();
        int[] to = g.spot("attack");
        boolean moved = Math.abs(to[0] - 600) <= 1 && to[1] == 300 && g.spot("padsearch")[0] == stick[0] && g.spot("move")[0] == first[0];
        on(g, "stick11");
        boolean walks = !g.stickAims() && !new Game(h, 5).stickAims();
        on(g, "stick12");
        Game again = new Game(h, 5);
        again.setViewWidth(936);
        boolean kept = again.stickAims() && again.spot("attack")[0] == to[0] && again.spot("attack")[1] == 300;
        on(g, "stick3");
        boolean back = g.spot("attack")[0] == home[0] && g.spot("attack")[1] == home[1];
        on(g, "stick4");
        check(moved && walks && kept && back && g.inDungeon(), "the buttons can be dragged, are remembered and go home; the walking stick can be had back: " + moved + walks + kept + back);

        // a touch the system takes away leaves nothing held and does nothing
        turn = g.turns();
        down(g, 0, "padsearch", true);
        down(g, 1, "move", false);
        rest(g, 2);
        g.fingersGone();
        rest(g, 80);
        int stood = g.turns();
        rest(g, 80);
        check(g.heldWay() < 0 && g.turns() == stood && stood <= turn + 1, "a touch taken away by the system leaves nothing held");

        for (int l = 0; l < 3; l++) {
            int width = l == 1 ? 640 : l == 2 ? 936 : 800;
            Harness h2 = new Harness(new File(args[0]));
            Game q = aimGame(h2, 9561, width);
            q.setLanguage(l);
            down(q, 0, "pad1", true);
            rest(q, 3);
            q.sayFor("The message band keeps out of the way of the stick and of both buttons, wherever they have been put.");
            h2.save(q, out, "97-aim-" + width + "-" + l + ".png");
            down(q, 1, "move", false);
            rest(q, 6);
            h2.save(q, out, "97-aim-move-" + l + ".png");
            q.fingerUp(1);
            q.fingerUp(0);
            rest(q, 60);
            q.clearMonsters();
            menu(q, "help");
            h2.save(q, out, "97-aim-help-" + l + ".png");
            q.tap(400, 200);
            menu(q, "movestick");
            h2.save(q, out, "97-aim-set-" + l + ".png");
        }
        // three fingers anywhere, in any order, for a long while
        String broke = "";
        int held = 0;
        for (long seed = 1; seed <= 8 && broke.isEmpty(); seed++) {
            java.util.Random dice = new java.util.Random(seed);
            Game f = aimGame(new Harness(new File(args[0])), 8100 + seed, seed % 2 == 0 ? 936 : 640);
            if (seed % 4 > 1) f.setClass(seed % 4 == 2 ? Game.ARCHER : Game.WIZARD);
            boolean[] on = new boolean[3];
            try {
                for (int n = 0; n < 2500; n++) {
                    int id = dice.nextInt(3), fx = dice.nextInt(f.viewWidth()), fy = dice.nextInt(Game.H);
                    // half the touches fall on the three pieces
                    if (dice.nextInt(2) == 0) {
                        int[] at = f.spot(new String[]{"pad" + dice.nextInt(8), "attack", "move"}[dice.nextInt(3)]);
                        fx = at[0];
                        fy = at[1];
                    }
                    if (!on[id]) f.fingerDown(id, fx, fy, !on[0] && !on[1] && !on[2]);
                    else if (dice.nextInt(3) == 0) f.fingerMove(id, fx, fy);
                    else f.fingerUp(id);
                    if (!on[id]) on[id] = true;
                    else if (dice.nextInt(2) == 0) {
                        f.fingerUp(id);
                        on[id] = false;
                    }
                    rest(f, dice.nextInt(12) == 0 ? 40 : 2);
                    if (n % 200 == 0) f.render();
                    if (f.heroHp() < 5) f.setHp(14);
                }
                for (int id = 0; id < 3; id++) f.fingerUp(id);
                rest(f, 400);
                if (f.heldWay() >= 0) held++;
            } catch (RuntimeException ex) {
                java.io.StringWriter sw = new java.io.StringWriter();
                ex.printStackTrace(new java.io.PrintWriter(sw));
                broke = " seed " + seed + ": " + sw;
            }
        }
        check(broke.isEmpty() && held == 0, "three fingers at random on the stick, the buttons and all else break nothing and leave nothing held (" + held + ")" + broke);
    }

    /** A holy circle's one use: its sound, its light, and then plain floor (0x407d1b, 0x44dd50, 0x444710). */
    private static void holyLightChecks(String[] args, File out) throws Exception {
        for (int revive = 0; revive < 2; revive++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, 77);
            g.tap(320, 245);
            if (revive == 1) g.leaveSquire();
            for (int f = 1; f < 400 && g.dungeon().holyX < 0; f++) g.goToFloor(1 + f % 25);
            g.addExp(700000);
            int cx = g.dungeon().holyX, cy = g.dungeon().holyY;
            boolean before = true;
            for (int k = 0; k < 9; k++) before &= g.dungeon().tile[cx - 1 + k % 3][cy - 1 + k / 3] == Dungeon.HOLY_FIRST + k;
            g.setHp(3);
            g.walkTo(cx, cy);
            boolean used = false;
            for (int i = 0; i < 9000 && !used; i++) {
                g.clearMonsters();
                if (g.playerX() != cx || g.playerY() != cy) g.setHp(3);
                if (i % 200 == 199 && g.ready()) g.walkTo(cx, cy);
                h.sounds.clear();
                g.tick(16);
                used = h.sounds.contains("se99");
            }
            int lit = 0, still = 0, full = 0;
            boolean waits = used && !g.ready();
            for (int i = 0; i < 200 && used && g.dungeon().holyX >= 0; i++) {
                if (g.shotsShown() == 1) lit++;
                if (g.dungeon().tile[cx][cy] == Dungeon.HOLY_FIRST + 4) still++;
                if (revive == 0 && g.shownHp() >= g.heroMaxHp()) full++;
                if (i == 14) h.save(g, out, "35-holy-light-" + revive + ".png");
                g.tick(16);
            }
            boolean plain = true;
            for (int k = 0; k < 9; k++) {
                int x = cx - 1 + k % 3, y = cy - 1 + k / 3;
                plain &= g.dungeon().tile[x][y] == 1 + (x % 2) + 2 * (y % 2);
            }
            for (int i = 0; i < 60; i++) g.tick(16);
            h.save(g, out, "35-holy-after-" + revive + ".png");
            check(full <= 1 && (revive == 1 || g.shownHp() == g.heroMaxHp()), "a holy circle: the panel shows what it gave when the light has gone (" + full + " moments early)");
            g.setHp(3);
            h.sounds.clear();
            int[] off = {cx, cy};
            for (int d = 0; d < 8; d++) {
                int x = cx + Dungeon.DX[d], y = cy + Dungeon.DY[d];
                if (g.dungeon().walkable(x, y) && !(g.squireAlive() && g.squire().x == x && g.squire().y == y)) off = new int[]{x, y};
            }
            g.clearMonsters();
            walkOnto(g, off[0], off[1], 400);
            g.clearMonsters();
            walkOnto(g, cx, cy, 400);
            boolean once = !h.sounds.contains("se99") && g.heroHp() < g.heroMaxHp();
            // left and taken up again, it stays gone
            boolean kept = g.saveAndContinue() && g.inDungeon() && g.dungeon().holyX < 0 && g.dungeon().tile[cx][cy] == 1 + (cx % 2) + 2 * (cy % 2);
            check(before && used && waits && lit > 10 && still == lit && plain && once && kept && (revive == 0 || g.squireAlive()),
                    "a holy circle " + (revive == 1 ? "bringing the companion back" : "healing the hero") + " sounds, shines for eight frames, then is plain floor for good: "
                            + before + used + waits + " " + lit + "/" + still + " " + plain + once + kept);
        }
    }

    private static void walkOnto(Game g, int x, int y, int ticks) {
        g.walkTo(x, y);
        for (int i = 0; i < ticks && g.inDungeon() && (g.playerX() != x || g.playerY() != y); i++) {
            g.tick(16);
            if (g.asking() && !g.askingStairs() && g.told().isEmpty() && (g.playerX() != x || g.playerY() != y)) {
                // a ware or a gem on the way: say no and walk on
                on(g, "no");
                g.walkTo(x, y);
            }
        }
        for (int i = 0; i < 20; i++) g.tick(16);
    }

    /** Checks for the shape of an adventure: stairs, circles, the Elder Blaze, the bottom floor, leaving and dying. */
    private static void worldChecks(String[] args, File out) throws Exception {
        // the stairs ask first
        Game.askAtStairs = true;
        Harness sh = new Harness(new File(args[0]));
        Game sg = new Game(sh, 5);
        sg.tap(320, 245);
        sg.clearMonsters();
        sg.walkTo(sg.dungeon().exitX, sg.dungeon().exitY);
        for (int i = 0; i < 3000 && !sg.askingStairs() && sg.floor() == 1; i++) {
            if (i % 200 == 0) sg.clearMonsters();
            sg.tick(16);
        }
        boolean asked = sg.askingStairs() && sg.floor() == 1;
        sh.save(sg, out, "29-stairs-question.png");
        int bx = (sg.viewWidth() - 320) / 2, by = Game.H - 82;
        on(sg, "no");
        boolean stayed = sg.inDungeon() && sg.floor() == 1 && !sg.askingStairs();
        Game.askAtStairs = false;
        check(asked && stayed, "the stairs ask before going down, and No stays on the floor");

        // the bottom floor
        Harness kh = new Harness(new File(args[0]));
        Game kg = new Game(kh, 6);
        kg.tap(320, 245);
        kg.goToFloor(61);
        check(kg.monsters().size() == 1 && kg.monsters().get(0).kind.number == 43 && kg.dungeon().roomCount() == 2
                        && kg.tileSet().equals("BGF2") && kg.seenAt(3, 3),
                "floor 61 is two rooms, mapped, with the King Dragon alone: " + kg.monsters().size() + " monster, "
                        + kg.dungeon().roomCount() + " rooms, " + kg.tileSet());
        for (int i = 0; i < 6; i++) kg.tick(16);
        kh.save(kg, out, "30-floor-61.png");

        // the Elder Blaze, the circles home and the ending
        Harness eh = new Harness(new File(args[0]));
        Game eg = new Game(eh, 7);
        eg.tap(320, 245);
        eg.addExp(3000000);
        int blazeFloors = 0;
        for (int f = 24; f <= 30; f++) {
            eg.goToFloor(f);
            boolean lies = false;
            for (Item.Thing t : eg.lyingItems()) if (t.kind.id == 0) lies = true;
            if (lies == (f >= 26)) blazeFloors++;
        }
        check(blazeFloors == 7, "the Elder Blaze lies on every floor from 26 down and on none above");
        eg.goToFloor(26);
        eg.clearMonsters();
        int at = -1;
        for (int i = 0; i < eg.lyingItems().size(); i++) if (eg.lyingItems().get(i).kind.id == 0) at = i;
        int[] where = eg.itemPositions().get(at);
        for (int tries = 0; tries < 6 && !eg.hasBlaze(); tries++) {
            eg.clearMonsters();
            walkOnto(eg, where[0], where[1], 4000);
        }
        boolean circleHere = eg.hasBlaze() && eg.dungeon().circleX >= 0;
        eh.save(eg, out, "31-elder-blaze.png");
        eg.useItem(eg.pack().indexOf(eg.giveItem(120)));
        boolean sealed = eg.inDungeon();
        for (int tries = 0; tries < 6 && eg.floor() == 26 && eg.inDungeon(); tries++) {
            eg.clearMonsters();
            walkOnto(eg, eg.dungeon().circleX, eg.dungeon().circleY, 4000);
        }
        check(circleHere && sealed && eg.floor() == 25 && eg.dungeon().circleX >= 0 && eg.dungeon().exitX == -1,
                "taking the Elder Blaze opens a circle that lifts the hero one floor, where another waits and no stairs; the return scroll is sealed");
        eg.goToFloor(1);
        for (int tries = 0; tries < 6 && eg.inDungeon(); tries++) {
            eg.clearMonsters();
            walkOnto(eg, eg.dungeon().circleX, eg.dungeon().circleY, 4000);
        }
        boolean ended = eg.showingResult() && eg.ranking().size() == 1 && eg.ranking().get(0)[3] == 2 && eh.saved == null && eg.bestDepth() >= 1;
        for (int i = 0; i < 400; i++) eg.tick(16);
        eh.save(eg, out, "32-ending.png");
        // the picture rolls up, then the text over its foot, then the kill list (0x406820)
        boolean early = eg.showingResult();
        eg.tap(320, 200);
        early = early && eg.showingResult() && !eg.endingListShown();
        eg.touchUp();
        for (int i = 0; i < 8000 && !eg.endingListShown(); i++) {
            eg.tick(16);
            if (i == 3000) eh.save(eg, out, "32a-ending-text.png");
        }
        boolean list = eg.endingListShown();
        for (int i = 0; i < 400; i++) eg.tick(16);
        eh.save(eg, out, "32b-kill-list.png");
        eg.tap(320, 200);
        eh.save(eg, out, "33-ranking.png");
        eg.tap(320, 200);
        check(early && list, "the ending rolls its picture and text, then lists the kills; only then does a touch move on");
        check(ended && !eg.inDungeon() && !eg.showingResult(), "the circle on floor 1 ends the adventure: ending, score " + eg.score() + ", ranking, title");

        // dying and returning are entered in the ranking, which outlives the hero
        Harness dh = new Harness(new File(args[0]));
        Game dg = new Game(dh, 8);
        dg.tap(320, 245);
        dg.goToFloor(30);
        for (int t = 0; t < 400 && dg.inDungeon(); t++) {
            dg.search();
            for (int i = 0; i < 4; i++) dg.tick(16);
        }
        boolean dying = !dg.inDungeon() && !dg.showingResult();
        for (int i = 0; i < 40; i++) dg.tick(16);
        dh.save(dg, out, "34a-dying.png");
        for (int i = 0; i < 100; i++) dg.tick(16);
        // the death sentence waits in the log until a touch or 11 s (0x44e680)
        boolean waits = !dg.showingResult();
        dh.save(dg, out, "34b-death-sentence.png");
        dg.tap(320, 200);
        boolean fell = dying && waits && dg.showingResult() && dg.ranking().size() == 1 && dh.saved == null;
        dh.save(dg, out, "34-fell.png");
        Harness rh = new Harness(new File(args[0]));
        rh.meta = dh.meta;
        Game rg = new Game(rh, 9);
        rg.tap(320, 245);
        rg.goToFloor(4);
        rg.addGold(777);
        rg.useItem(rg.pack().indexOf(rg.giveItem(120)));
        check(fell && rg.showingResult() && rg.ranking().size() == 2 && rg.score() >= 777 + 500 + 500,
                "a death and a return by scroll both enter the ranking, kept between games: scores " + dg.score() + " and " + rg.score());

        // the stock: what the hero wears home is kept, and can be taken on the next adventure
        Harness kh2 = new Harness(new File(args[0]));
        Game kg2 = new Game(kh2, 10);
        kg2.tap(320, 245);
        kg2.clearMonsters();
        Item.Thing swallowed = kg2.giveItem(9);
        kg2.give(kg2.pack().indexOf(swallowed));
        kg2.weapon().durability = 40;
        kg2.giveItem(68);
        kg2.useItem(kg2.pack().indexOf(kg2.giveItem(120)));
        boolean kept = kg2.stock().size() == 3 && kg2.stock().contains(swallowed) && kg2.stock().get(1).durability == 100;
        kg2.tap(320, 200);
        kg2.tap(320, 200);
        // the preparation screen's item lists: one touch marks a row of the stock, a second moves it across
        kg2.openPreparation();
        on(kg2, "prep:mode");
        on(kg2, "prep:left1");
        on(kg2, "prep:left1");
        boolean fixed = kg2.taking().isEmpty() && kg2.recentMessages().contains(Lang.get(kg2.language(), Lang.KIT_FIXED));
        on(kg2, "prep:ok");
        on(kg2, "prep:right0");
        boolean marked = kg2.taking().isEmpty();
        on(kg2, "prep:right0");
        kh2.save(kg2, out, "45-stock.png");
        boolean moved = fixed && marked && kg2.taking().size() == 1;
        on(kg2, "prep:dungeon");
        boolean startAsked = kg2.asking();
        kh2.save(kg2, out, "45a-start-question.png");
        on(kg2, "yes");
        kept &= moved && startAsked;
        boolean took = kg2.inDungeon() && kg2.pack().contains(swallowed) && kg2.pack().size() == 4 && kg2.stock().size() == 2;
        Harness kh3 = new Harness(new File(args[0]));
        kh3.meta = kh2.meta;
        Game kg3 = new Game(kh3, 11);
        boolean remembered = kg3.stock().size() == 2 && kg3.stock().get(0).kind.id == 21;
        kg3.tap(320, 245);
        kg3.goToFloor(30);
        for (int t = 0; t < 400 && kg3.inDungeon(); t++) {
            kg3.search();
            for (int i = 0; i < 4; i++) kg3.tick(16);
        }
        for (int i = 0; i < 140; i++) kg3.tick(16);
        kg3.tap(320, 200);
        check(kept && took && remembered && kg3.showingResult() && kg3.stock().size() == 2,
                "coming home keeps what the hero wears and the companion swallowed, mended; one is taken on the next adventure; a death with nothing swallowed adds nothing: "
                        + kg2.stock().size() + " left in stock");

        // the hero falls: what a living companion swallowed is kept all the same (0x433023, no question about the
        // hero there), what the hero wore is not (0x43305e); with the companion gone nothing is
        String fell2 = "";
        for (int alone = 0; alone < 2; alone++) {
            Harness kh4 = new Harness(new File(args[0]));
            Game kg4 = new Game(kh4, 12);
            kg4.tap(320, 245);
            kg4.clearMonsters();
            Item.Thing sunk = kg4.giveItem(9);
            sunk.durability = 30;
            kg4.give(kg4.pack().indexOf(sunk));
            settleReady(kg4);
            boolean inside = kg4.mate().bag.contains(sunk);
            if (alone == 1) kg4.leaveSquire();
            for (int t = 0; t < 400 && kg4.inDungeon(); t++) {
                kg4.clearMonsters();
                kg4.setFullness(0);
                kg4.setHp(1);
                kg4.search();
                for (int i2 = 0; i2 < 4; i2++) kg4.tick(16);
            }
            for (int i2 = 0; i2 < 800 && !kg4.showingResult(); i2++) kg4.tick(16);
            Harness kh5 = new Harness(new File(args[0]));
            kh5.meta = kh4.meta;
            Game kg5 = new Game(kh5, 13);
            boolean right = alone == 1 ? kg5.stock().isEmpty()
                    : kg5.stock().size() == 1 && kg5.stock().get(0).kind.id == 9 && kg5.stock().get(0).durability == 100;
            if (!inside || !kg4.showingResult() || !right) fell2 += (alone == 1 ? " companion gone: " : " companion alive: ") + inside + " " + kg4.showingResult() + " " + kg5.stock().size() + " kept";
        }
        check(fell2.isEmpty(), "when the hero falls, what a living companion swallowed is still there next time, and nothing else" + fell2);

        // holy circles
        int holy = 0, floors = 0, healed = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            for (int f = 1; f <= 30; f++) {
                g.goToFloor(f);
                floors++;
                if (g.dungeon().holyX < 0) continue;
                holy++;
                if (healed > 0) continue;
                g.addExp(700000);
                g.clearMonsters();
                g.setHp(3);
                for (int tries = 0; tries < 6 && g.heroHp() < g.heroMaxHp(); tries++) {
                    g.clearMonsters();
                    walkOnto(g, g.dungeon().holyX, g.dungeon().holyY, 4000);
                }
                if (g.inDungeon() && g.heroHp() == g.heroMaxHp()) healed++;
                h.save(g, out, "35-holy-circle.png");
            }
        }
        check(holy >= 12 && holy <= 60 && healed == 1, "about one floor in twelve has a holy circle, and it heals: " + holy + " of " + floors + " floors");

        // monster houses, only shallower than an earlier adventure's depth
        int houses = 0, rooted = 0, none = 0;
        for (long seed = 1; seed <= 20; seed++) {
            Harness h = new Harness(new File(args[0]));
            h.meta = "m1|40|";
            Game g = new Game(h, seed);
            g.tap(320, 245);
            Harness h0 = new Harness(new File(args[0]));
            Game g0 = new Game(h0, seed);
            g0.tap(320, 245);
            for (int f = 3; f <= 30; f++) {
                g.goToFloor(f);
                g0.goToFloor(f);
                if (g0.houseRoom() >= 0) none++;
                if (g.houseRoom() < 0) continue;
                houses++;
                int[] room = g.dungeon().room(g.houseRoom());
                boolean all = true;
                int inside = 0;
                for (Monster m : g.monsters()) {
                    if (m.x >= room[0] && m.x < room[0] + room[2] && m.y >= room[1] && m.y < room[1] + room[3]) {
                        inside++;
                        all &= m.moveWord == 0xc0;
                    }
                }
                if (all && inside >= 3) rooted++;
            }
        }
        check(houses >= 8 && houses <= 60 && rooted == houses && none == 0,
                "about one floor in 22 is a monster house once a deeper floor has been reached, never before: " + houses + " of 560");
    }

    /** Checks for wear, elements, name bonuses, class limits and the last item effects. */
    private static void gearChecks(String[] args, File out) throws Exception {
        // a weapon wears by 2 for every blow that lands, and breaks at nothing
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 61);
        g.tap(320, 245);
        g.addExp(700000);
        g.clearMonsters();
        Monster dummy = null;
        for (int d = 0; d < 8 && dummy == null; d++) {
            int x = g.playerX() + Dungeon.DX[d], y = g.playerY() + Dungeon.DY[d];
            if (g.dungeon().canStep(g.playerX(), g.playerY(), d) && (g.squire() == null || g.squire().x != x || g.squire().y != y)) dummy = g.putMonster(18, x, y);
        }
        dummy.asleep = true;
        Item.Thing sword = g.weapon();
        int hits = 0;
        for (int n = 0; n < 400 && g.weapon() == sword && g.inDungeon(); n++) {
            dummy.hp = 30000;
            dummy.asleep = true;
            dummy.timedSleep = true;
            dummy.timer = 999;   // a practice dummy: it never gets a turn
            // newcomers that wander in are sent away before they can knock the hero off the floor
            for (Monster m : g.monsters()) if (m != dummy && m.dyingAt < 0) m.dyingAt = g.clock();
            settleReady(g);
            int before = sword.durability;
            g.walkTo(dummy.x, dummy.y);
            for (int i = 0; i < 60; i++) g.tick(16);
            settleReady(g);
            if (sword.durability == before - 2) hits++;
            for (Monster m : new java.util.ArrayList<>(g.monsters())) if (m != dummy) m.hp = 0;
        }
        check(g.weapon() == null && !g.pack().contains(sword) && hits >= 49, "a sword loses 2 durability a hit and breaks after 50: " + hits + " hits counted");
        check(h.sounds.contains("se01") && h.sounds.contains("se82") && !h.sounds.contains("se02"),
                "a novice's sword blows play the plain hit sound, a critical its own, and never the bow's");
        // repair scroll, durability scroll, oil coating, restore attack
        Harness rh = new Harness(new File(args[0]));
        Game rg = new Game(rh, 62);
        rg.tap(320, 245);
        rg.clearMonsters();
        rg.weapon().durability = 10;
        rg.useItem(rg.pack().indexOf(rg.giveItem(111)));
        boolean mended = rg.weapon().durability == 50;
        rg.useItem(rg.pack().indexOf(rg.giveItem(128)));
        boolean oiled = rg.armour().rustProof;
        int atk = rg.heroAtkTotal();
        rg.useItem(rg.pack().indexOf(rg.giveItem(66)));
        rg.useItem(rg.pack().indexOf(rg.giveItem(70)));
        rg.useItem(rg.pack().indexOf(rg.giveItem(70)));
        int low = rg.heroAtkTotal();
        rg.useItem(rg.pack().indexOf(rg.giveItem(67)));
        check(mended && oiled && low == atk - 1 && rg.heroAtkTotal() == atk + 1,
                "repair adds 4 x INT durability, oil stops rust, and the restore potion brings attack back to its best: " + low + " -> " + rg.heroAtkTotal());
        // class limits: a trainee cannot use a bow or a cloak
        Item.Thing bow = rg.giveItem(1), cloak = rg.giveItem(37);
        Item.Thing hadWeapon = rg.weapon(), hadArmour = rg.armour();
        rg.useItem(rg.pack().indexOf(bow));
        rg.useItem(rg.pack().indexOf(cloak));
        check(rg.weapon() == hadWeapon && rg.armour() == hadArmour, "a trainee cannot equip the archer's bow or the mage's cloak");
        // rolled gear: elements and name bonuses in the original's proportions; rings that raise AGL and INT count
        int gear = 0, withElement = 0, withBonus = 0, thunder = 0, named = 0, lucky = 0, charming = 0, cursedNamed = 0, uncursed = 0;
        Harness ih = new Harness(new File(args[0]));
        Item.Table table = new Item.Table(ih);
        java.util.Random ir = new java.util.Random(11);
        for (int n = 0; n < 40000; n++) {
            Item.Thing t = table.roll(ir, 12, 9);
            if (!t.kind.equipment() || t.kind.element != 255) continue;
            gear++;
            if (t.element > 0) withElement++;
            if (t.element == 4) thunder++;
            if (t.atkBonus + t.defBonus + t.dexBonus + t.intBonus + t.aglBonus > 0) withBonus++;
            if (!t.cursed) uncursed++;
            if (t.prefix >= 0) named++;
            if (t.prefix == 6) lucky++;
            if (t.prefix == 4) charming++;
            if (t.prefix >= 0 && t.cursed) cursedNamed++;
        }
        double pe = 100.0 * withElement / gear, pb = 100.0 * withBonus / gear, pt = 100.0 * thunder / gear;
        // the name is drawn only for a piece that is not cursed
        double pn = 100.0 * named / uncursed, pl = 100.0 * lucky / uncursed;
        pb = 100.0 * withBonus / uncursed;
        check(Math.abs(pe - 28) < 2 && Math.abs(pt - 4) < 1 && Math.abs(pn - 17.5) < 1.5 && Math.abs(pl - 5) < 1
                        && pb > 10 && pb < 15 && charming == 0 && cursedNamed == 0,
                String.format("rolled gear: %.1f%% has an element (28%% in the original), %.1f%% thunder (4%%), %.1f%% a magic name"
                        + " (17.5%% of those not cursed), %.1f%% the LUCK one (5%%), %.1f%% a +5 bonus (12.5%%)", pe, pt, pn, pl, pb));
        // fire does more to a wind monster (the Griffin's element is 3, wind) and less to a water one (the Kestrel's is 2)
        long fireOnWind = 0, plainOnWind = 0, fireOnWater = 0, plainOnWater = 0;
        for (int element = 0; element <= 1; element++) {
            for (long seed = 1; seed <= 30; seed++) {
                for (int kind : new int[]{6, 10}) {
                    Game eg = arena(args, seed, kind, 1, null);
                    if (eg == null) continue;
                    Monster bird = eg.monsters().get(0);
                    bird.asleep = true;
                    bird.hp = 30000;
                    eg.weapon().element = element;
                    eg.walkTo(bird.x, bird.y);
                    for (int i = 0; i < 40; i++) eg.tick(16);
                    int dealt = 30000 - bird.hp;
                    if (kind == 6 && element == 1) fireOnWind += dealt;
                    else if (kind == 6) plainOnWind += dealt;
                    else if (element == 1) fireOnWater += dealt;
                    else plainOnWater += dealt;
                }
            }
        }
        check(fireOnWind > plainOnWind * 11 / 10 && fireOnWater < plainOnWater * 9 / 10,
                "a fire sword does more to a wind monster (" + fireOnWind + " against " + plainOnWind + ") and less to a water one ("
                        + fireOnWater + " against " + plainOnWater + ")");
    }

    private static Game classGame(String[] args, long seed, int heroClass, Harness[] platform) {
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, seed);
        g.setClass(heroClass);
        g.tap(320, 245);
        if (platform != null) platform[0] = h;
        return g;
    }

    /** A sleeping monster of a kind some tiles from the hero in a straight open line, or null. */
    private static Monster setTarget(Game g, int kind, int distance) {
        g.clearMonsters();
        for (int d = 0; d < 8; d++) {
            boolean open = true;
            int x = g.playerX(), y = g.playerY();
            for (int n = 0; n < distance && open; n++) {
                open = g.dungeon().canStep(x, y, d);
                x += Dungeon.DX[d];
                y += Dungeon.DY[d];
                if (open && g.squire() != null && g.squire().x == x && g.squire().y == y) open = false;
            }
            if (!open) continue;
            Monster m = g.putMonster(kind, x, y);
            m.asleep = true;
            g.face(d);
            return m;
        }
        return null;
    }

    /** Checks for the five classes. */
    private static void classChecks(String[] args, File out) throws Exception {
        // ATK: class number + level bonus + short sword 1 (the archer's short bow 3, the wizard nothing);
        // DEF: class number + level bonus + soft leather 1 (the wizard's cloak 2)
        int[] hp = {14, 19, 17, 15, 13}, atk = {11, 12, 9, 13, 5}, def = {11, 11, 9, 10, 8};
        String[] sheet = {"P_M110", "P_F110", "P_T110", "P_A410", "P_W030"};
        int right = 0, missing = 0;
        for (int c = 0; c < 5; c++) {
            Game g = classGame(args, 71, c, null);
            // ATK and DEF: the class's own number, its level bonus at level 1, and the starting weapon or armour
            if (g.heroMaxHp() == hp[c] && g.heroAtkTotal() == atk[c] && g.heroDefTotal() == def[c] && g.heroSheetName().equals(sheet[c])
                    && g.heroClass() == c) right++;
            else System.out.println("  class " + c + ": HP " + g.heroMaxHp() + " ATK " + g.heroAtkTotal() + " DEF " + g.heroDefTotal() + " " + g.heroSheetName());
            if (!new File(args[0], "img/" + g.heroSheetName() + ".png").exists()) missing++;
        }
        check(right == 5 && missing == 0, "each class starts with its own HP, attack, defence, kit and sprite: " + right + " of 5");
        Harness[] ph = new Harness[1];
        Game fighter = classGame(args, 72, Game.FIGHTER, ph);
        fighter.addExp(160);
        check(fighter.level() == 6 && fighter.heroAtkTotal() == 10 + 8 + 1, "a level 6 fighter adds 6 + 6/3 to attack: " + fighter.heroAtkTotal());
        // the fighter's strong strike spends the weapon
        Monster ogre = setTarget(fighter, 19, 1);
        int chBefore = fighter.ch(), ogreHp = ogre.hp;
        fighter.special();
        for (int i = 0; i < 40; i++) fighter.tick(16);
        check(fighter.weapon() == null && ogre.hp <= ogreHp - 40 && fighter.ch() <= chBefore - 9,
                "the fighter's strike adds the weapon's durability to the blow and loses the weapon: " + (ogreHp - ogre.hp) + " damage");
        ph[0].save(fighter, out, "36-fighter.png");
        // the novice's miracle heal
        Game novice = classGame(args, 73, Game.NOVICE, null);
        novice.addExp(700000);
        novice.setHp(5);
        novice.special();
        check(novice.hunger() == 50 && novice.heroHp() == 55, "the novice's heal halves fullness and gives a tenth of that as HP: HP " + novice.heroHp());
        // the thief steals what a monster carries
        int stolen = 0;
        for (long seed = 1; seed <= 10; seed++) {
            Game thief = classGame(args, seed, Game.THIEF, null);
            Monster mark = setTarget(thief, 14, 1);
            if (mark == null) continue;
            mark.carried = new Item.Thing(new Item.Table(new Harness(new File(args[0]))).get(68));
            int had = thief.pack().size();
            for (int t = 0; t < 6 && thief.pack().size() == had && thief.inDungeon(); t++) {
                mark.asleep = true;
                thief.special();
                for (int i = 0; i < 40; i++) thief.tick(16);
            }
            if (thief.pack().size() == had + 1 && mark.carried == null) stolen++;
        }
        check(stolen >= 8, "the thief steals the item a monster carries: " + stolen + " of 10");
        // the archer shoots from where they stand
        Game archer = classGame(args, 74, Game.ARCHER, ph);
        archer.addExp(5200);
        Monster far = setTarget(archer, 19, 4);
        int ax = archer.playerX(), ay = archer.playerY(), farHp = far.hp;
        boolean flew = false;
        for (int n = 0; n < 6 && far.hp == farHp; n++) {
            far.asleep = true;
            settleReady(archer);
            archer.rangedAt(far.x, far.y);
            for (int i = 0; i < 6; i++) archer.tick(16);
            if (!flew && archer.shotsShown() == 1) {
                flew = true;
                ph[0].save(archer, out, "54-arrow.png");
            }
            for (int i = 0; i < 40; i++) archer.tick(16);
        }
        check(flew, "an arrow is seen flying to its mark, two frames a tile");
        check(far.hp < farHp && archer.playerX() == ax && archer.playerY() == ay, "the archer's bow hits a monster four tiles away without moving");
        // the wizard: spells by level, a cost in CH, and bursts that strike a group
        Game wizard = classGame(args, 75, Game.WIZARD, ph);
        boolean firstSix = wizard.spellsKnown() == 0x3f && wizard.spellChosen() == 2;
        Monster victim = setTarget(wizard, 19, 3);
        int vHp = victim.hp, wCh = wizard.ch();
        wizard.rangedAt(victim.x, victim.y);
        for (int i = 0; i < 40; i++) wizard.tick(16);
        boolean arrow = victim.hp < vHp && wizard.ch() >= wCh - 9 && wizard.ch() < wCh;
        wizard.addExp(1300);
        boolean more = wizard.level() == 9 && (wizard.spellsKnown() & 0x1fff) == 0x1fff;
        wizard.clearMonsters();
        Monster centre = setTarget(wizard, 19, 3);
        Monster beside = null;
        for (int d = 1; d < 8 && beside == null; d += 2) {
            int x = centre.x + Dungeon.DX[d], y = centre.y + Dungeon.DY[d];
            if (wizard.dungeon().walkable(x, y) && !(x == wizard.playerX() && y == wizard.playerY())) beside = wizard.putMonster(19, x, y);
        }
        beside.asleep = true;
        int h1 = centre.hp, h2 = beside.hp;
        wizard.chooseSpell(7);
        settleReady(wizard);
        wizard.rangedAt(centre.x, centre.y);
        for (int i = 0; i < 12; i++) wizard.tick(16);
        boolean pictured = wizard.shotsShown() >= 3;
        ph[0].save(wizard, out, "37-wizard.png");
        for (int i = 0; i < 40; i++) wizard.tick(16);
        check(pictured, "a spread spell plays its picture on its target and the tiles around, one tile a frame later than the last");
        check(firstSix && arrow && more && centre.hp < h1 && beside.hp < h2,
                "the wizard knows six spells at level 1 and thirteen at level 9; an arrow costs CH; a burst strikes the monster beside its target");
        wizard.special();
        ph[0].save(wizard, out, "38-spell-list.png");
        wizard.tap(5, 5);
        // a Lost Spell scroll casts its spell for anyone, and a wizard keeps it
        Game ls = classGame(args, 77, Game.WIZARD, null);
        Monster zombie = setTarget(ls, 25, 2);
        Item.Thing hammer = ls.giveItem(123);
        ls.useItem(ls.pack().indexOf(hammer));
        boolean aimed = ls.aiming();
        ls.target(zombie.x, zombie.y);
        check(aimed && zombie.dyingAt >= 0 && !ls.pack().contains(hammer) && (ls.spellsKnown() & 0x10000) != 0,
                "the purify scroll destroys an undead monster and teaches a wizard Holy Hammer");
        // the other two Lost Spell scrolls, read by a fighter: thunder hurts, death kills the living but not the undead
        Game lf = classGame(args, 78, Game.FIGHTER, null);
        lf.addExp(700000);
        Monster struck = setTarget(lf, 19, 2);
        int struckHp = struck.hp;
        lf.useItem(lf.pack().indexOf(lf.giveItem(121)));
        lf.target(struck.x, struck.y);
        boolean thunder = struck.hp < struckHp;
        for (int i = 0; i < 60; i++) lf.tick(16);
        Monster living = setTarget(lf, 19, 2);
        lf.useItem(lf.pack().indexOf(lf.giveItem(122)));
        lf.target(living.x, living.y);
        boolean killed = living.dyingAt >= 0;
        for (int i = 0; i < 60; i++) lf.tick(16);
        Monster dead = setTarget(lf, 25, 2);
        lf.useItem(lf.pack().indexOf(lf.giveItem(122)));
        lf.target(dead.x, dead.y);
        check(thunder && killed && dead.dyingAt < 0 && lf.spellsKnown() == 0,
                "the thunder scroll hurts its target (" + (struckHp - struck.hp) + "), the death scroll kills a Troll but not a Zombie, and a fighter learns nothing");
        // the King Dragon's breath has its own sound (se86)
        int roared = 0;
        for (long seed = 1; seed <= 8; seed++) {
            Harness[] kh = new Harness[1];
            Game kg = arena(args, seed, 43, 4, kh);
            if (kg == null) continue;
            for (int t = 0; t < 12 && kg.inDungeon() && !kh[0].sounds.contains("se86"); t++) passTurns(kg, 1);
            if (kh[0].sounds.contains("se86") && !kh[0].sounds.contains("se23")) roared++;
        }
        check(roared >= 5, "the King Dragon's breath plays its own sound: " + roared + " of 8");
        // the class button: only opened classes (here the fighter opened by the original's code FON)
        Harness ch = new Harness(new File(args[0]));
        Game cg = new Game(ch, 79);
        cg.openPreparation();
        on(cg, "prep:class1");
        boolean locked = cg.heroClass() == Game.NOVICE && cg.preparing();
        cg.enterCode("FON");
        on(cg, "prep:class1");
        ch.save(cg, out, "44a-class-change.png");
        on(cg, "no");
        boolean saidNo = cg.heroClass() == Game.NOVICE && cg.preparing();
        on(cg, "prep:class1");
        on(cg, "yes");
        boolean aid = saidNo && cg.heroClass() == Game.FIGHTER;
        Harness ch2 = new Harness(new File(args[0]));
        ch2.meta = "m2|5||0|" + (1 << Game.THIEF) + "|0|0|0|0|0";
        Game cg2 = new Game(ch2, 80);
        cg2.openPreparation();
        on(cg2, "prep:class1");
        boolean stillLocked = cg2.preparing();
        on(cg2, "prep:class2");
        on(cg2, "yes");
        check(locked && aid && stillLocked && cg2.heroClass() == Game.THIEF,
                "the preparation screen offers only classes that are open, and asks before changing");
        // gear by class
        Game w2 = classGame(args, 76, Game.WIZARD, null);
        Item.Thing mail = w2.giveItem(31), robe = w2.giveItem(39);
        Item.Thing was = w2.armour();
        w2.useItem(w2.pack().indexOf(mail));
        boolean refused = w2.armour() == was;
        w2.useItem(w2.pack().indexOf(robe));
        check(refused && w2.armour() == robe, "a wizard can wear a robe but not chain mail");
    }

    private static void downStairs(Game g) {
        for (int tries = 0; tries < 30 && g.inDungeon(); tries++) {
            int was = g.floor();
            g.clearMonsters();
            walkOnto(g, g.dungeon().exitX, g.dungeon().exitY, 4000);
            if (g.floor() != was) return;
        }
    }

    /** Checks for the shop and the temple. */
    private static void specialFloorChecks(String[] args, File out) throws Exception {
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 91);
        g.tap(320, 245);
        g.addExp(700000);
        g.goToFloor(5);
        downStairs(g);
        int forSale = 0;
        for (Item.Thing t : g.lyingItems()) if (t.forSale) forSale++;
        boolean shop = g.floor() == Game.SHOP && g.tileSet().equals("BGSP") && g.monsters().isEmpty() && g.dungeon().roomCount() == 2 && forSale == 9;
        for (int i = 0; i < 6; i++) g.tick(16);
        check(shop, "a novice finds a shop between floors 5 and 6: two rooms, no monsters, " + forSale + " things for sale");
        {
            // pictures of the sign in the hero's room and of the shop's lamps (0x433870)
            int hx = g.playerX(), hy = g.playerY();
            for (int x = 0; x < Dungeon.SIZE; x++) {
                for (int y = 0; y < Dungeon.SIZE; y++) {
                    if (g.dungeon().decor[x][y] != Dungeon.SIGN) continue;
                    for (int k = 0; k < 8; k++) {
                        if (!g.dungeon().walkable(x + Dungeon.DX[k], y + Dungeon.DY[k])) continue;
                        g.placeHero(x + Dungeon.DX[k], y + Dungeon.DY[k]);
                        break;
                    }
                }
            }
            for (int i = 0; i < 6; i++) g.tick(16);
            h.save(g, out, "39b-shop-sign.png");
            int[] sr = g.dungeon().room(g.dungeon().shopRoom);
            g.placeHero(sr[0] + 2, sr[1] + 2);
            for (int i = 0; i < 6; i++) g.tick(16);
            h.save(g, out, "39c-shop-lamps.png");
            g.placeHero(hx, hy);
        }
        // buying: "Buy?" first, then the price; saying no to the price is the haggle
        g.addGold(200000);
        int[] at = null;
        Item.Thing ware = null;
        for (int i = 0; i < g.lyingItems().size(); i++) {
            if (g.lyingItems().get(i).forSale) {
                at = g.itemPositions().get(i);
                ware = g.lyingItems().get(i);
            }
        }
        int bx = (g.viewWidth() - 320) / 2, by = Game.H - 82;
        boolean asked = false;
        int first = 0, paid = 0, goldBefore = g.gold(), haggled = 0;
        for (int tries = 0; tries < 8 && !g.pack().contains(ware); tries++) {
            if (g.playerX() == at[0] && g.playerY() == at[1]) {
                // step off so that stepping back on asks again
                for (int d = 0; d < 8; d++) {
                    if (!g.dungeon().canStep(at[0], at[1], d)) continue;
                    g.setPad(d);
                    for (int i = 0; i < 16; i++) g.tick(16);
                    g.setPad(-1);
                    for (int i = 0; i < 20; i++) g.tick(16);
                    if (g.asking()) on(g, "no");
                    break;
                }
            }
            walkOnto(g, at[0], at[1], 4000);
            if (!g.asking()) continue;
            asked = true;
            if (tries == 0) h.save(g, out, "39-shop-buy.png");
            on(g, "yes");
            if (first == 0) first = g.askedPrice();
            if (tries == 0) {
                h.save(g, out, "39a-shop-price.png");
                int before = g.askedPrice();
                on(g, "no");
                if (g.asking() && g.askedPrice() < before) haggled++;
            }
            if (g.asking()) {
                paid = g.askedPrice();
                on(g, "yes");
            }
        }
        check(asked && first > 0 && paid > 0 && paid <= first && g.pack().contains(ware) && g.gold() == goldBefore - paid,
                "stepping on a ware asks Buy?, then its price (" + first + " G); it was bought for " + paid + " G"
                        + (haggled > 0 ? " after a haggle" : ""));
        // selling: put something down inside the shop
        Item.Thing spare = g.giveItem(9);
        int before = g.gold();
        g.drop(g.pack().indexOf(spare));
        boolean sellAsked = g.asking();
        on(g, "yes");
        int offered = g.askedPrice();
        h.save(g, out, "40-shop-sell.png");
        Game.boxesCloseThemselves = false;
        on(g, "yes");
        // the keeper's thanks come in the box with the one button, with no name in front (0x434ac8)
        boolean thanked = g.told().equals(Lang.get(0, Lang.SHOP_THANKS)) && !g.toldYesNo();
        on(g, "yes");
        boolean lies = false;
        for (int i = 0; i < g.lyingItems().size(); i++) if (g.lyingItems().get(i) == spare && spare.forSale) lies = true;
        check(sellAsked && offered > 0 && !g.pack().contains(spare) && g.gold() == before + offered && lies,
                "putting an item down in the shop sells it (a long sword for " + offered + " G) and it joins the shop's stock");
        check(thanked && !g.asking(), "the shopkeeper's thanks come in the box with the one OK button");
        // the counter gives the one service the hero's maximum HP selects: 99 HP means the meal; a visit of its own,
        // as the way to the wares may have led past it
        Game c = new Game(new Harness(new File(args[0])), 91);
        c.tap(320, 245);
        c.addExp(700000);
        c.goToFloor(5);
        downStairs(c);
        c.addGold(200000);
        Game.boxesCloseThemselves = false;
        int cx = -1, cy = -1;
        for (int x = 0; x < Dungeon.SIZE; x++) for (int y = 0; y < Dungeon.SIZE; y++) if (c.dungeon().atCounter(x, y)) {
            cx = x;
            cy = y;
        }
        // one visit: the keeper's welcome, then the service (0x42fe20)
        c.setHp(5);
        int purse = c.gold();
        walkOnto(c, cx, cy, 4000);
        // the welcome is a box of its own (0x42ff78); the offer waits behind it and comes when it is closed
        boolean greeted = false;
        for (int w : new int[]{Lang.GREET_FEI, Lang.GREET_SAFE, Lang.GREET_BEGINNER}) greeted |= c.told().equals(String.format(Lang.get(0, w), "").substring(2));
        greeted &= c.boxesWaiting() == 1 && c.question().isEmpty();
        yes(c);
        boolean service = greeted && c.asking() && c.question().contains("100") && !c.question().contains(": ");
        yes(c);
        Game.boxesCloseThemselves = true;
        check(service && c.heroHp() == c.heroMaxHp() && c.gold() == purse - 100, "the counter welcomes the hero in a box, then offers a meal for 100 G; it restores the hero");
        downStairs(g);
        check(g.floor() == 6, "the shop's stairs lead on to floor 6: floor " + g.floor());

        // the temple before floor 11, and a gem that opens a class for good
        g.goToFloor(10);
        downStairs(g);
        boolean temple = g.floor() == Game.TEMPLE && g.tileSet().equals("BGSD") && g.dungeon().roomCount() == 5 && g.monsters().isEmpty()
                && g.lyingItems().isEmpty();
        for (int i = 0; i < 6; i++) g.tick(16);
        h.save(g, out, "41-temple.png");
        {
            int hx = g.playerX(), hy = g.playerY();
            g.placeHero(14, 12);
            for (int i = 0; i < 6; i++) g.tick(16);
            h.save(g, out, "41a-temple-ring.png");
            g.placeHero(hx, hy);
        }
        int gx = g.dungeon().gemX[3], gy = g.dungeon().gemY[3];
        walkOnto(g, gx, gy + 1, 6000);
        boolean gemAsked = g.asking();
        h.save(g, out, "42-gem.png");
        on(g, "yes");
        Harness h2 = new Harness(new File(args[0]));
        h2.meta = h.meta;
        Game g2 = new Game(h2, 92);
        check(temple && gemAsked && g.showingResult() && g2.classOpen(Game.FIGHTER) && !g2.classOpen(Game.THIEF),
                "the temple before floor 11 has four gems; taking the fighter's opens that class for later games and ends the adventure");

        // stealing: the hero keeps the item either way; caught, the keeper turns on them and the goods are free
        int away = 0, caught = 0;
        for (long seed = 1; seed <= 16; seed++) {
            Harness th = new Harness(new File(args[0]));
            Game tg = new Game(th, seed);
            tg.tap(320, 245);
            tg.addExp(700000);
            tg.goToFloor(5);
            downStairs(tg);
            if (tg.floor() != Game.SHOP) continue;
            int[] spot = null;
            Item.Thing loot = null;
            for (int i = 0; i < tg.lyingItems().size(); i++) {
                if (tg.lyingItems().get(i).forSale) {
                    spot = tg.itemPositions().get(i);
                    loot = tg.lyingItems().get(i);
                }
            }
            int luckBefore = tg.luck();
            walkOnto(tg, spot[0], spot[1], 4000);
            if (!tg.asking()) continue;
            on(tg, "mid");
            if (!tg.pack().contains(loot)) continue;
            if (tg.adventurerHostile()) {
                boolean free = true;
                for (Item.Thing t : tg.lyingItems()) free &= !t.forSale;
                if (free) caught++;
            } else if (tg.luck() == luckBefore - 1) {
                away++;
            }
        }
        check(away + caught >= 12 && away >= 1 && caught >= 1, "stealing gets away at a cost in luck or is caught and makes an enemy of the keeper: "
                + away + " away, " + caught + " caught");
        // throwing: an axe thrown at a sleeping monster hits most times and is used up; a miss lies on the floor
        int hits = 0, misses = 0;
        for (long seed = 1; seed <= 20; seed++) {
            Game xg = classGame(args, seed, Game.FIGHTER, null);
            Monster mark = setTarget(xg, 19, 3);
            if (mark == null) continue;
            Item.Thing axe = xg.giveItem(12);
            int hp = mark.hp, lying = xg.lyingItems().size();
            xg.throwItem(xg.pack().indexOf(axe));
            if (xg.pack().contains(axe)) continue;
            if (mark.hp < hp && xg.lyingItems().size() == lying) hits++;
            else if (mark.hp == hp && xg.lyingItems().size() == lying + 1) misses++;
        }
        check(hits >= 14 && hits + misses == 20, "a thrown axe hits about nine times in ten and is used up; a miss lies on the floor: " + hits + " hits, " + misses + " misses");
        Game pg = classGame(args, 3, Game.NOVICE, null);
        Monster drinker = setTarget(pg, 19, 2);
        int confusedCount = 0;
        for (int n = 0; n < 6 && !drinker.confused; n++) {
            pg.throwItem(pg.pack().indexOf(pg.giveItem(76)));
            for (int i = 0; i < 40; i++) pg.tick(16);
            drinker.asleep = true;
        }
        check(drinker.confused, "a confusion potion thrown at a monster confuses it");

        // which special floor comes where
        int shops = 0, temples = 0, plain = 0, carrying = 0, fallen = 0, wrong = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Harness h3 = new Harness(new File(args[0]));
            Game g3 = new Game(h3, seed);
            g3.setClass(Game.THIEF);
            g3.tap(320, 245);
            g3.addExp(3000000);
            for (int f : new int[]{5, 10, 15, 20, 25, 30, 35, 40}) {
                g3.goToFloor(f);
                downStairs(g3);
                if (g3.hasBlaze()) {
                    // the hero walked over the Elder Blaze on the way: no shops while it is carried, so this case does not count
                    carrying++;
                } else if (f >= 35) {
                    if (g3.floor() == f + 1) plain++;
                } else if (g3.floor() == Game.SHOP) {
                    shops++;
                } else if (g3.floor() == Game.TEMPLE) {
                    temples++;
                } else if (!g3.inDungeon()) {
                    // the hero fell to a deep floor's monsters: this case and the rest of this game do not count
                    fallen++;
                    break;
                } else {
                    wrong++;
                }
            }
        }
        check(wrong == 0 && fallen <= 3 && shops + temples >= 60 && plain >= 18 && temples >= 4 && temples <= 20,
                "a thief finds a shop or temple before floors 6 and 11, a shop before 16 to 31, nothing after: " + shops + " shops, " + temples + " temples");
    }

    /** Checks for the companion's own record: numbers, growth, shapes, shared experience, feeding. */
    private static void companionChecks(String[] args, File out) throws Exception {
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 101);
        g.tap(320, 245);
        local.elderblaze.core.Companion mate = g.mate();
        check(mate.level == 1 && mate.maxHp == 20 && g.squire().hp == 20 && mate.loyalty == 500 && mate.atk() == 9 && mate.def() == 12
                        && mate.dex() == 11 && mate.agl() == 12 && mate.intl() == 11 && mate.sheetName().equals("SQU000"),
                "the companion starts at level 1 with 20 HP, loyalty 500, ATK 9 and DEF 12 (its own 8 and 10 plus the curve)");
        local.elderblaze.core.Companion c = new local.elderblaze.core.Companion();
        c.level = 10;
        c.b0 = 10;
        int plain = new local.elderblaze.core.Companion().atk();
        // 8 + |sin(10/52) * (10 * 1.428571 + 50)| + 1 = 8 + 12 + 1
        check(c.atk() == 21 && plain == 9, "its attack follows the sine curve of its level and bonus points: " + c.atk() + " at level 10 with 10 points");
        int[][] rows = {{8, 0, 0}, {0, 8, 0}, {0, 0, 8}, {4, 4, 2}, {7, 0, 0}, {3, 3, 3}, {9, 8, 0}};
        int[] want = {0, 1, 2, 3, -1, 3, 0};
        int formsRight = 0;
        for (int i = 0; i < rows.length; i++) {
            local.elderblaze.core.Companion f = new local.elderblaze.core.Companion();
            f.b0 = rows[i][0];
            f.b1 = rows[i][1];
            f.b2 = rows[i][2];
            f.decideForm();
            if (f.form == want[i]) formsRight++;
        }
        check(formsRight == rows.length, "the bonus rows decide its shape at level 2: " + formsRight + " of " + rows.length + " cases");
        // shared experience, the change of shape and the first ability
        Game ag = arena(args, 5, 19, 1, null);
        ag.mate().b0 = 8;
        Monster troll = ag.monsters().get(0);
        troll.asleep = true;
        troll.hp = 1;
        ag.walkTo(troll.x, troll.y);
        for (int i = 0; i < 120; i++) ag.tick(16);
        local.elderblaze.core.Companion am = ag.mate();
        check(am.exp == 450 / 4 + 1 && am.level == 5 && am.form == 0 && am.sheetName().equals("SQU002") && (am.abilities & 0x3) == 0x3
                        && ag.squire().maxHp > 20 && am.bagSize == 5,
                "the hero's kill gives the companion a quarter of the experience plus one; at level 2 it changes shape and then learns its bolts: level "
                        + am.level + ", shape " + am.form);
        for (int i = 0; i < 10; i++) ag.tick(16);
        // feeding and the bag
        g.clearMonsters();
        Item.Thing bread = g.pack().get(0), spare = g.giveItem(9), second = g.giveItem(12);
        g.give(g.pack().indexOf(bread));
        boolean fed = mate.loyalty >= 790 && !g.pack().contains(bread);
        g.give(g.pack().indexOf(spare));
        boolean kept = mate.bag.contains(spare) && !g.pack().contains(spare);
        g.give(g.pack().indexOf(second));
        check(fed && kept && g.pack().contains(second) && mate.bag.size() == 1,
                "the companion eats bread (loyalty +300), swallows one item at level 1 and refuses a second");
        int before = mate.loyalty;
        g.give(g.pack().indexOf(g.giveItem(76)));
        check(mate.loyalty == before - 100 + 2 || mate.loyalty == before - 100 - 20 + 2 || mate.loyalty <= before - 98,
                "a confusion potion given to it costs loyalty: " + before + " -> " + mate.loyalty);
        for (int i = 0; i < 10; i++) g.tick(16);
        h.save(g, out, "43-companion-strip.png");
        // bonus points: an adventure's depth becomes points, spent on the title screen
        Harness bh = new Harness(new File(args[0]));
        Game bg = new Game(bh, 102);
        bg.tap(320, 245);
        bg.goToFloor(12);
        bg.useItem(bg.pack().indexOf(bg.giveItem(120)));
        bg.tap(320, 200);
        bg.tap(320, 200);
        int earned = bg.matePoints();
        bg.openPreparation();
        for (int n = 0; n < 9; n++) on(bg, "prep:plus0");
        on(bg, "prep:minus0");
        on(bg, "prep:plus2");
        bh.save(bg, out, "44-companion-points.png");
        boolean spent = bg.matePoints() == earned - 9 && bg.mate().b0 == 8 && bg.mate().b2 == 1;
        Harness bh2 = new Harness(new File(args[0]));
        bh2.meta = bh.meta;
        Game bg2 = new Game(bh2, 103);
        bg2.tap(320, 245);
        check(earned == 12 && spent && bg2.mate().b0 == 8 && bg2.matePoints() == 3,
                "returning from floor 12 earns the companion 12 points; eight go into a row on the preparation screen and are kept: " + earned + " earned, " + bg2.matePoints() + " left");
        // the stance: the knob goes where the finger is and follows it along the track (0x41bba0, 0x41bdf0)
        on(g, "squire");
        int[] minus = g.spot("squire-");
        int trackX = minus[0] - 124 + 128, trackY = minus[1] - 64 + 56;
        g.touchDown(trackX + 8 + 30, trackY + 8);
        boolean set = mate.slider == 30;
        g.touchMove(trackX + 8 + 70, trackY + 8);
        boolean dragged = mate.slider == 70;
        g.touchMove(trackX + 8 + 20, trackY + 60);
        boolean offTrack = mate.slider == 70;
        g.touchMove(trackX + 200, trackY + 8);
        offTrack &= mate.slider == 70;
        g.touchUp();
        on(g, "squire+");
        boolean right = mate.slider == 88;
        on(g, "squire-");
        boolean left = mate.slider == 0;
        g.touchDown(trackX + 8 + 48, trackY + 8);
        g.touchUp();
        boolean careful = set && dragged && offTrack && right && left && mate.slider == 48;
        String how = mate.slider + " (set " + set + ", dragged " + dragged + ", off the track " + offTrack + ", ends " + right + left + ")";
        h.save(g, out, "43a-squire-window.png");
        g.tap(5, 200);
        on(g, "status");
        boolean statusOpen = !g.inDungeon();
        h.save(g, out, "43b-status-window.png");
        g.tap(5, 200);
        careful &= statusOpen && g.inDungeon();
        check(careful, "the stance knob goes where the finger is and is dragged along the track, 0 to 88: " + how);
    }

    /** Checks for the companion's own turn and its abilities. */
    private static void companionTurnChecks(String[] args, File out) throws Exception {
        // it takes its place behind the hero, and with loyalty high it will not fight once hurt
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 111);
        g.tap(320, 245);
        g.clearMonsters();
        int dir = twoOpenSteps(g.dungeon(), g.playerX(), g.playerY());
        g.setPad(dir);
        for (int i = 0; i < 60; i++) g.tick(16);
        g.setPad(-1);
        for (int t = 0; t < 4; t++) {
            g.search();
            for (int i = 0; i < 20; i++) g.tick(16);
        }
        // (sliding along a wall may have turned the hero)
        int bx = g.playerX() - Dungeon.DX[g.heroFacing()], by = g.playerY() - Dungeon.DY[g.heroFacing()];
        check(g.squire().x == bx && g.squire().y == by, "the companion settles on the tile behind the hero");
        // healer shape: with the order to use abilities, it heals a hurt hero
        int healed = 0, bolts = 0, slept = 0, mended = 0;
        for (long seed = 1; seed <= 10; seed++) {
            Game hg = classGame(args, seed, Game.ARCHER, null);
            hg.clearMonsters();
            local.elderblaze.core.Companion m = hg.mate();
            m.form = 1;
            m.level = 8;
            m.abilities = 0x3e0;
            m.order = 2;
            hg.addExp(5200);
            hg.setHp(3);
            // past 5, so a point of natural recovery is not mistaken for the heal
            for (int t = 0; t < 12 && hg.heroHp() <= 5; t++) hg.search();
            if (hg.heroHp() > 5 && m.ch < 100) healed++;

            Game bg = arena(args, seed, 10, 3, null);
            if (bg != null) {
                // a Kestrel (water) three tiles off: only the wind bolt fares well against it
                local.elderblaze.core.Companion b = bg.mate();
                b.form = 0;
                b.level = 9;
                b.abilities = 0x1f;
                b.order = 2;
                Monster bird = bg.monsters().get(0);
                bird.asleep = true;
                bird.hp = 5000;
                Harness[] none = null;
                for (int t = 0; t < 6 && bird.hp == 5000; t++) bg.search();
                if (bird.hp < 5000 && b.ch < 100) bolts++;
            }
            Game sg2 = arena(args, seed, 19, 2, null);
            if (sg2 != null) {
                local.elderblaze.core.Companion s = sg2.mate();
                s.form = 2;
                s.level = 11;
                s.abilities = 0x7c00;
                s.order = 2;
                Monster troll = sg2.monsters().get(0);
                troll.hp = 60;
                // a hex lands where the monster stood when it was cast (0x438c30): one still on its way
                // has often moved off, so this takes until it has come up
                for (int t = 0; t < 24 && !troll.timedSleep && !troll.confused && !troll.slowed
                        && sg2.monsters().contains(troll) && Math.max(Math.abs(troll.x - sg2.playerX()), Math.abs(troll.y - sg2.playerY())) < 9; t++) {
                    s.ch = 100;   // a hex that finds the spot empty still costs its CH: let it try again
                    passTurns(sg2, 1);
                }
                if (troll.timedSleep || troll.confused || troll.slowed
                        || Math.max(Math.abs(troll.x - sg2.playerX()), Math.abs(troll.y - sg2.playerY())) >= 9) slept++;
            }
            Game rg = classGame(args, seed, Game.NOVICE, null);
            rg.clearMonsters();
            local.elderblaze.core.Companion r = rg.mate();
            r.form = 3;
            r.level = 6;
            r.abilities = 0x18000;
            r.order = 2;
            r.loyalty = 1000;
            rg.weapon().durability = 5;
            rg.giveItem(70);
            String was = rg.nameOf(rg.pack().get(rg.pack().size() - 1));
            passTurns(rg, 30);
            if (rg.weapon().durability > 5 && !rg.nameOf(rg.pack().get(rg.pack().size() - 1)).equals(was)) mended++;
        }
        check(healed >= 8, "the healer shape heals a badly hurt hero when told to use its abilities: " + healed + " of 10");
        check(bolts >= 8, "the bolt shape casts the bolt a monster is weak to: " + bolts + " of 10");
        {
            // pictures: the ball of light on its way, then the burst where it lands (0x44ea00, 0x44ece0)
            Harness[] bp = new Harness[1];
            Game pg = null;
            for (long seed = 1; seed <= 6 && pg == null; seed++) pg = arena(args, seed, 10, 4, bp);
            boolean flew = false, burst = false;
            if (pg != null) {
                local.elderblaze.core.Companion b = pg.mate();
                b.form = 0;
                b.level = 9;
                b.abilities = 0x1f;
                b.order = 2;
                Monster bird = pg.monsters().get(0);
                bird.asleep = true;
                bird.timedSleep = true;
                bird.timer = 99;
                bird.hp = 5000;
                for (int t = 0; t < 6 && !burst; t++) {
                    settleReady(pg);
                    pg.search();
                    for (int i = 0; i < 80 && !burst; i++) {
                        pg.tick(16);
                        if (!flew && pg.shotsShown() > 0) {
                            for (int k = 0; k < 3; k++) pg.tick(16);
                            bp[0].save(pg, out, "57-mate-bolt.png");
                            flew = true;
                        } else if (flew && pg.shotsShown() > 0 && bird.hp == 5000) {
                            // still flying or bursting
                        }
                        if (flew && bird.hurtAt > 0 && pg.clock() >= bird.hurtAt - 200 && pg.clock() < bird.hurtAt) {
                            bp[0].save(pg, out, "57b-mate-burst.png");
                            burst = true;
                        }
                    }
                }
            }
            check(flew && burst, "the companion's bolt flies from it as a ball of light and bursts where it lands");
        }
        check(slept >= 8, "the hindering shape puts to sleep, slows, confuses or sends away a strong monster: " + slept + " of 10");
        check(mended >= 7, "the serving shape, at full loyalty, identifies a potion and mends a worn sword: " + mended + " of 10");
    }

    /** A game with no monsters and an adventurer of a type on a free tile beside the hero. */
    private static Game meet(String[] args, long seed, int type, Harness[] platform, String meta) {
        Harness h = new Harness(new File(args[0]));
        h.meta = meta;
        Game g = new Game(h, seed);
        g.tap(320, 245);
        g.clearMonsters();
        if (platform != null) platform[0] = h;
        for (int d = 0; d < 8; d++) {
            int x = g.playerX() + Dungeon.DX[d], y = g.playerY() + Dungeon.DY[d];
            if (!g.dungeon().canStep(g.playerX(), g.playerY(), d) || (g.squire() != null && g.squire().x == x && g.squire().y == y)) continue;
            g.putAdventurer(type, x, y);
            return g;
        }
        return null;
    }

    /** A tap on a named control (Game.spot). */
    /** An entry of the menu at the top. */
    private static void menu(Game g, String name) {
        on(g, "menu");
        on(g, name);
    }

    private static void on(Game g, String name) {
        int[] at = g.spot(name);
        g.tap(at[0], at[1]);
    }

    private static void yes(Game g) { on(g, "yes"); }
    private static void yes3(Game g) { on(g, "yes"); }
    private static void haggle(Game g) { on(g, "mid"); }

    /** Checks for the other adventurers. */
    private static void adventurerChecks(String[] args, File out) throws Exception {
        // who turns up, and where
        int floors = 0, met = 0, wanderers = 0, deep = 0, away = 0;
        for (long seed = 1; seed <= 16; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            for (int f = 1; f <= 30; f++) {
                g.goToFloor(f);
                if (g.adventurer() == null) continue;
                if (f >= 26) deep++;
                else {
                    met++;
                    if (g.adventurerType() == Game.WANDERER) wanderers++;
                    if (Math.max(Math.abs(g.adventurer().x - g.playerX()), Math.abs(g.adventurer().y - g.playerY())) > 30) away++;
                }
            }
            floors += 25;
        }
        check(met >= floors / 8 && met <= floors / 3 && deep == 0 && wanderers >= met / 6 && wanderers <= met * 6 / 10 && away == 0,
                "an adventurer is on about one floor in five above floor 26, in the hero's starting room: " + met + " of " + floors + ", " + wanderers + " of them wanderers");
        Harness sh = new Harness(new File(args[0]));
        Game sg = new Game(sh, 5);
        sg.tap(320, 245);
        sg.goToFloor(5);
        downStairs(sg);
        check(sg.floor() == Game.SHOP && sg.adventurerType() == Game.KEEPER, "the shopkeeper stands in his shop");
        for (int i = 0; i < 6; i++) sg.tick(16);
        sh.save(sg, out, "46-shopkeeper.png");

        // a wanderer speaks when the hero stands beside it
        Harness[] ph = new Harness[1];
        Game.boxesCloseThemselves = false;
        Game wg = meet(args, 3, Game.WANDERER, ph, null);
        wg.search();
        for (int i = 0; i < 6; i++) wg.tick(16);
        ph[0].save(wg, out, "47-adventurer.png");
        Game.boxesCloseThemselves = true;
        check(!wg.told().isEmpty() && !wg.told().contains(": "), "a wandering adventurer passes on a tip: " + wg.told());

        // Baian asks for something when the hero has been deeper; giving it pleases him
        Game bg = meet(args, 4, Game.BAIAN, ph, "m2|30||0|0|0|0|0|0|0||");
        bg.giveItem(68);
        int had = bg.pack().size(), liked = bg.person(Game.BAIAN).liking;
        bg.search();
        boolean asked = bg.asking() && !bg.question().isEmpty();
        ph[0].save(bg, out, "48-baian-asks.png");
        yes(bg);
        check(asked && bg.pack().size() == had - 1 && bg.person(Game.BAIAN).liking > liked && bg.adventurerPack().size() > 0,
                "Baian asks for an item and likes the hero better for giving it: " + liked + " -> " + bg.person(Game.BAIAN).liking);

        // Fei sells her dearest thing; haggling lowers the price and her regard
        int bought = 0, cheaper = 0;
        for (long seed = 1; seed <= 24; seed++) {
            Game fg = meet(args, seed, Game.FEI, null, null);
            if (fg == null) continue;
            fg.addGold(500000);
            for (int t = 0; t < 3 && !fg.asking(); t++) fg.search();
            if (!fg.asking() || !fg.question().contains("G")) continue;
            int first = fg.askedNpcPrice(), regard = fg.person(Game.FEI).liking, items = fg.pack().size(), gold = fg.gold();
            haggle(fg);
            if (fg.asking() && fg.askedNpcPrice() < first && fg.person(Game.FEI).liking == regard - 20) cheaper++;
            if (fg.asking()) {
                int price = fg.askedNpcPrice();
                boolean selling = fg.askedTopic() == 4;
                yes3(fg);
                if (fg.pack().size() == items + 1 && fg.gold() == gold - price) bought++;
                else if (fg.pack().size() == items - 1 && fg.gold() == gold + price) bought++;
            }
        }
        check(bought >= 4 && cheaper >= 2, "Fei trades at a price that haggling moves, at a cost to her regard: " + bought + " trades, " + cheaper + " haggled");

        // Tamer wants a scroll
        Game tg = meet(args, 6, Game.TAMER, null, null);
        Item.Thing scroll = tg.giveItem(109);
        tg.search();
        boolean wants = tg.asking();
        yes(tg);
        check(wants && !tg.pack().contains(scroll) && tg.adventurerPack().contains(scroll), "Tamer asks for a scroll and takes it");

        // Wino: with full regard his workings mostly go right, with none mostly wrong
        int right = 0, wrong = 0, tried = 0;
        for (long seed = 1; seed <= 40; seed++) {
            for (int regard : new int[]{1000, 0}) {
                Game g = meet(args, seed, Game.WINO, null, "m2|30||0|0|0|0|0|0|0||" + regard + ":1:0:0;" + regard + ":1:0:0;" + regard + ":1:0:0;" + regard + ":1:0:0;" + regard + ":1:0:0;" + regard + ":1:0:0");
                if (g == null) continue;
                g.addExp(700000);
                for (int t = 0; t < 4 && !g.asking() && g.inDungeon(); t++) g.search();
                if (!g.asking()) continue;
                yes(g);
                for (int i = 0; i < 120; i++) g.tick(16);
                // he calls out "It worked!" before the line that says what came of it
                boolean ok = false;
                for (String line : g.recentMessages()) ok |= line.contains(Lang.SAID[Lang.W_OK][0]);
                if (regard == 1000) {
                    tried++;
                    if (ok) right++;
                } else if (!ok) {
                    wrong++;
                }
            }
        }
        check(tried >= 20 && right >= tried * 6 / 10 && wrong >= tried * 6 / 10,
                "Wino's workings go right about 4 times in 5 when he likes the hero and wrong when he does not: " + right + " of " + tried + " right, " + wrong + " wrong");

        // picking a fight: it turns on the hero, and killing it is remembered
        Game hg = meet(args, 7, Game.BAIAN, ph, null);
        hg.addExp(3000000);
        Monster foe = hg.adventurer();
        int sx = hg.viewWidth() / 2 + (foe.x - hg.playerX() - (foe.y - hg.playerY())) * 32;
        int sy = Game.H / 2 + 20 + (foe.x - hg.playerX() + (foe.y - hg.playerY())) * 16 - 24;
        hg.tap(sx, sy);
        boolean fightAsked = hg.asking();
        yes(hg);
        boolean hostile = hg.adventurerHostile();
        int luck = hg.luck(), exp = hg.exp(), others = hg.person(Game.FEI).liking, lying = hg.lyingItems().size(), carried = hg.adventurerPack().size();
        for (int n = 0; n < 60 && hg.adventurer() != null && hg.adventurer().dyingAt < 0 && hg.inDungeon(); n++) {
            hg.setHp(99);
            hg.walkTo(foe.x, foe.y);
            for (int i = 0; i < 40; i++) hg.tick(16);
        }
        Harness again = new Harness(new File(args[0]));
        again.meta = ph[0].meta;
        Game ag = new Game(again, 8);
        ag.tap(320, 245);
        ag.putAdventurer(Game.BAIAN, ag.playerX(), ag.playerY());
        check(fightAsked && hostile && hg.person(Game.BAIAN).liking == 0 && hg.person(Game.BAIAN).grudge && hg.luck() == Math.max(0, luck - 2)
                        && hg.person(Game.FEI).liking == others / 2 / 2 && hg.exp() == exp && hg.lyingItems().size() >= lying + Math.min(1, carried)
                        && ag.person(Game.BAIAN).grudge && ag.adventurerHostile(),
                "killing an adventurer by hand gives no experience, costs two points of luck and three quarters of everyone's regard (0x403712, then 0x4050fe), drops what it carried, and is remembered next time");
    }

    /** Checks for titles, the thrown knife, the escort and the scholar's words. */
    private static void leftoverChecks(String[] args, File out) throws Exception {
        // a knife held in the hand is thrown at a monster some way off, one at a time
        int thrown = 0, hurt = 0;
        for (long seed = 1; seed <= 10; seed++) {
            Game g = classGame(args, seed, Game.NOVICE, null);
            g.addExp(5200);
            Monster mark = setTarget(g, 19, 3);
            if (mark == null) continue;
            Item.Thing knives = g.giveItem(6);
            knives.count = 5;
            g.useItem(g.pack().indexOf(knives));
            if (g.hand() != knives) continue;
            int x = g.playerX(), y = g.playerY(), hp = mark.hp;
            g.rangedAt(mark.x, mark.y);
            for (int i = 0; i < 40; i++) g.tick(16);
            if (knives.count == 4 && g.playerX() == x && g.playerY() == y) thrown++;
            if (mark.hp < hp) hurt++;
        }
        Harness ih = new Harness(new File(args[0]));
        Item.Table table = new Item.Table(ih);
        java.util.Random ir = new java.util.Random(5);
        int weapons = 0, bundles = 0;
        for (int n = 0; n < 30000; n++) {
            Item.Thing t = table.roll(ir, 8, 9);
            if (t.kind.category != Item.WEAPON) continue;
            weapons++;
            if (t.kind.id == 6 && t.count >= 1 && t.count <= 20) bundles++;
        }
        check(thrown == 10 && hurt >= 5 && bundles > weapons / 30 && bundles < weapons / 5,
                "a held knife is thrown one at a time from where the hero stands (" + hurt + " of 10 hit); knives turn up in bundles: " + bundles + " of " + weapons + " weapons");

        // titles: killing an adventurer makes a killer; the shop greets one coolly and offers to clear the name
        Harness[] ph = new Harness[1];
        Game kg = meet(args, 7, Game.WANDERER, ph, null);
        kg.addExp(3000000);
        Monster foe = kg.adventurer();
        kg.tap(kg.viewWidth() / 2 + (foe.x - kg.playerX() - (foe.y - kg.playerY())) * 32,
                Game.H / 2 + 20 + (foe.x - kg.playerX() + (foe.y - kg.playerY())) * 16 - 24);
        yes(kg);
        for (int n = 0; n < 60 && kg.adventurer() != null && kg.adventurer().dyingAt < 0 && kg.inDungeon(); n++) {
            kg.setHp(99);
            kg.walkTo(foe.x, foe.y);
            for (int i = 0; i < 40; i++) kg.tick(16);
        }
        boolean killer = kg.title() == 50;
        Harness bh = new Harness(new File(args[0]));
        bh.meta = ph[0].meta;
        Game bg = new Game(bh, 12);
        bg.tap(320, 245);
        bg.addExp(700000);
        bg.addGold(100000);
        bg.goToFloor(5);
        downStairs(bg);
        int cx = -1, cy = -1;
        for (int x = 0; x < Dungeon.SIZE; x++) for (int y = 0; y < Dungeon.SIZE; y++) if (bg.dungeon().atCounter(x, y)) {
            cx = x;
            cy = y;
        }
        int purse = bg.gold();
        walkOnto(bg, cx, cy, 4000);
        boolean offered = bg.asking() && bg.question().contains(String.valueOf(bg.level() * 200));
        bh.save(bg, out, "49-bounty.png");
        yes(bg);
        check(killer && bg.floor() == Game.SHOP && offered && bg.title() == 0 && bg.gold() == purse - bg.level() * 200 && !bg.person(Game.WANDERER).grudge,
                "killing an adventurer earns the Killer title; the shopkeeper offers to clear it for level x 200 G, and the grudge with it");

        // the escort: a well-liked adventurer asks to be walked to the next shop, comes along, and gives thanks there
        int asked = 0, arrived = 0, partedInBoxes = 0, pastLimit = 0;
        for (long seed = 1; seed <= 8; seed++) {
            String liked = "900:2:0:0;900:2:0:0;900:2:0:0;900:2:0:0;900:2:0:0;500:0:0:0";
            Game eg = meet(args, seed, Game.BAIAN, ph, "m2|4||0|0|0|0|0|0|0||" + liked + "|0|1");
            if (eg == null) continue;
            eg.addExp(3000000);
            // the walk is his subject one turn in ten (0x429611); here the roll always comes up
            eg.setEscortAlways(true);
            for (int t = 0; t < 200 && !eg.escorting() && eg.inDungeon(); t++) {
                eg.clearMonsters();
                // he wanders from room to room: the hero keeps by his side
                Monster adv = eg.adventurer();
                if (adv != null && Math.max(Math.abs(adv.x - eg.playerX()), Math.abs(adv.y - eg.playerY())) > 1) {
                    for (int k = 0; k < 8; k++) {
                        int hx = adv.x + Dungeon.DX[k], hy = adv.y + Dungeon.DY[k];
                        if (eg.dungeon().walkable(hx, hy) && (eg.squire() == null || eg.squire().x != hx || eg.squire().y != hy)) {
                            eg.placeHero(hx, hy);
                            break;
                        }
                    }
                }
                eg.search();
                if (eg.asking()) {
                    boolean escort = eg.askedTopic() == 9;
                    if (escort) yes(eg);
                    else on(eg, "no");
                }
            }
            if (!eg.escorting()) continue;
            asked++;
            int luck = eg.luck(), items = eg.pack().size(), regard = eg.person(Game.BAIAN).liking;
            eg.goToFloor(5);
            boolean came = eg.adventurer() != null && eg.adventurerType() == Game.BAIAN
                    && Math.max(Math.abs(eg.adventurer().x - eg.playerX()), Math.abs(eg.adventurer().y - eg.playerY())) == 1;
            Game.boxesCloseThemselves = false;
            downStairs(eg);
            // his parting word and his present are each said in a box, the first waiting to be closed (0x42bade, 0x42bda5)
            List<String> parting = okAll(eg);
            Game.boxesCloseThemselves = true;
            if (parting.size() == 2 && parting.get(0).equals(Lang.SAID[Lang.E_PART_0][0]) && parting.get(1).contains("thanks")) partedInBoxes++;
            if (came && eg.floor() == Game.SHOP && eg.adventurerType() == Game.KEEPER && !eg.escorting() && eg.luck() == luck + 2
                    && eg.pack().size() >= items + 1 && eg.person(Game.BAIAN).liking > regard) arrived++;
            // the 400 at parting has no limit (0x42ba79)
            if (eg.person(Game.BAIAN).liking == regard + 400 && regard + 400 > 1000) pastLimit++;
        }
        check(pastLimit == asked, "the regard an escort leaves can stand above 1000: " + pastLimit + " of " + asked);
        // in some games he wanders off before asking; every one that asks must arrive
        check(asked >= 4 && arrived == asked, "an escort follows the hero to the next shop and parts with a gift, luck and better regard: " + arrived + " of " + asked);
        check(partedInBoxes == asked, "the escort's parting word and present each come in a box: " + partedInBoxes + " of " + asked);

        // the scholar's word turns blank paper into a scroll that is never found
        Game tg = classGame(args, 9, Game.NOVICE, null);
        tg.clearMonsters();
        // the word is named on blank paper, as the original renames an unidentified scroll (0x430f60)
        Item.Thing blank = tg.giveItem(109);
        tg.nameItem(blank, "nothing much");
        boolean stillBlank = tg.pack().contains(blank) && tg.nameOf(blank).equals("nothing much");
        tg.nameItem(blank, tg.wordFor(5));
        boolean made = false;
        for (Item.Thing t : tg.pack()) made |= t.kind.id == 129;
        check(stillBlank && made && !tg.pack().contains(blank),
                "named with the scholar's word (" + tg.wordFor(5) + "), blank paper becomes the Fortune Scroll");
        slayerChecks(args, out);
        barChecks(args, out);
        blowChecks(args, out);
        screenChecks(args, out);
        continueChecks(args, out);
        // pictures of a slime splitting, to look at: the twin comes out of the one that was struck
        Harness[] sp = new Harness[1];
        Game sg = arena(args, 3, 18, 1, sp);
        if (sg != null) {
            sg.monsters().get(0).hp = 5000;
            int since = -1, shot = 0;
            boolean hidden = false, out2 = false;
            for (int t = 0; t < 12 && shot < 6; t++) {
                sg.walkTo(sg.monsters().get(0).x, sg.monsters().get(0).y);
                for (int i = 0; i < 60 && shot < 6; i++) {
                    out2 |= sg.popsShown() > 0;
                    if (since < 0 && sg.monsters().size() > 1) since = 0;
                    if (since >= 0) {
                        Monster twin = sg.monsters().get(1);
                        if (since == 0) hidden = twin.appearAt > 0;
                        if (since % 128 == 0) sp[0].save(sg, out, "51-split-" + shot++ + ".png");
                        since += 16;
                    }
                    sg.tick(16);
                }
            }
            check(since >= 0 && hidden && out2, "a blow's damage rises over the one struck, and a slime's twin shows only once the swing has landed");
        }
    }

    /** The lists under the equipment bar's slots: gear without a turn, and the archer's orders. */
    private static void barChecks(String[] args, File out) throws Exception {
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 61);
        g.tap(320, 245);
        g.clearMonsters();
        Item.Thing sword = g.giveItem(9);
        sword.known = true;
        int turns = g.turns();
        on(g, "slot1");
        boolean open = g.inDungeon() && g.listOpen();
        h.save(g, out, "50-slot-list.png");
        on(g, "list1");
        // the first touch marks the row and the status sheet previews it; the second puts it on
        boolean previewed = g.weapon() != sword && g.listOpen();
        h.save(g, out, "50a-gear-preview.png");
        on(g, "list1");
        boolean worn = previewed && g.weapon() == sword && g.turns() == turns && !g.listOpen();
        on(g, "slot1");
        on(g, "list0");
        on(g, "list0");
        boolean off = g.weapon() == null;
        Game ag = classGame(args, 62, Game.ARCHER, null);
        ag.clearMonsters();
        on(ag, "slot6");
        on(ag, "list2");
        boolean ordered = ag.mate().order == 1;
        on(ag, "slot6");
        on(ag, "list0");
        check(open && worn && off && ordered && ag.mate().order == -1,
                "a slot of the bar lists what could go there and changes gear without spending a turn; the archer's command picks the companion's order");
    }

    /** CONTINUE takes up the floor as it was left: the hero's place, what was seen, traps, things and monsters. */
    private static void continueChecks(String[] args, File out) throws Exception {
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 91);
        g.tap(320, 245);
        g.goToFloor(5);
        for (int i = 0; i < 8; i++) {
            g.walkTo(g.playerX() + 3, g.playerY() + 2);
            for (int t = 0; t < 80; t++) g.tick(16);
        }
        StringBuilder before = new StringBuilder();
        for (Monster m : g.monsters()) before.append(m.kind.number).append('@').append(m.x).append(',').append(m.y).append('/').append(m.hp).append(' ');
        int items = g.lyingItems().size(), x = g.playerX(), y = g.playerY(), fl = g.floor();
        int seen = 0;
        for (int a = 0; a < Dungeon.SIZE; a++) for (int b = 0; b < Dungeon.SIZE; b++) if (g.seenAt(a, b)) seen++;
        boolean ok = g.saveAndContinue();
        StringBuilder after = new StringBuilder();
        for (Monster m : g.monsters()) after.append(m.kind.number).append('@').append(m.x).append(',').append(m.y).append('/').append(m.hp).append(' ');
        int seen2 = 0;
        for (int a = 0; a < Dungeon.SIZE; a++) for (int b = 0; b < Dungeon.SIZE; b++) if (g.seenAt(a, b)) seen2++;
        check(ok && g.floor() == fl && g.playerX() == x && g.playerY() == y && before.toString().equals(after.toString())
                        && g.lyingItems().size() == items && seen == seen2,
                "CONTINUE takes up the floor as it was left: " + before + "/ " + after);
        // a critical at a hero with a wall behind and nothing beyond knocks them through, down a floor (0x410020)
        Game k = new Game(new Harness(new File(args[0])), 92);
        k.tap(320, 245);
        k.goToFloor(5);
        k.clearMonsters();
        Dungeon d = k.dungeon();
        int fx = -1, fy = -1, dir = -1;
        for (int a = 2; a < Dungeon.SIZE - 2 && dir < 0; a++) {
            for (int b = 2; b < Dungeon.SIZE - 2 && dir < 0; b++) {
                for (int e = 0; e < 8 && dir < 0; e += 2) {
                    int wx = a + Dungeon.DX[e], wy = b + Dungeon.DY[e], mx = a - Dungeon.DX[e], my = b - Dungeon.DY[e];
                    if (d.walkable(a, b) && d.walkable(mx, my) && d.hasTile(wx, wy) && !d.walkable(wx, wy)
                            && !d.hasTile(wx + Dungeon.DX[e], wy + Dungeon.DY[e])) {
                        fx = a;
                        fy = b;
                        dir = e;
                    }
                }
            }
        }
        boolean fell = false;
        if (dir >= 0) {
            k.placeHero(fx, fy);
            Monster brute = k.putMonster(1, fx - Dungeon.DX[dir], fy - Dungeon.DY[dir]);
            brute.asleep = false;
            brute.hp = 5000;
            brute.atk = 1;
            k.setForceCritical(true);
            for (int n = 0; n < 40 && k.floor() == 5 && k.inDungeon(); n++) {
                k.setHp(k.heroMaxHp());
                brute.facing = dir;
                settle(k);
                k.search();
                for (int i = 0; i < 80 && k.floor() == 5; i++) k.tick(16);
            }
            fell = k.floor() != 5 && k.recentMessages().size() > 0;
        }
        check(dir >= 0 && fell, "a critical at the edge of the floor knocks the hero down to the floor below");
        // the preparation screen moves one unit of a stack a touch (0x411f80)
        Game sg = new Game(new Harness(new File(args[0])), 93);
        Item.Thing stack = sg.addToStock(Item.FIRST_POTION, 3);
        sg.openPreparation();
        on(sg, "prep:mode");
        int row = sg.stock().indexOf(stack);
        on(sg, "prep:right" + row);
        on(sg, "prep:right" + row);
        on(sg, "prep:right" + row);
        int left = 0;
        for (Item.Thing t : sg.taking()) if (t.kind == stack.kind) left = t.count;
        check(left == 2 && stack.count == 1, "the preparation screen moves one unit of a stack a touch: " + left + " taken, " + stack.count + " left");
        // an adventurer calls out from a distance and waits (0x429a50); one comes to the rescue of a hero in trouble (0x42a090)
        Game ng = new Game(new Harness(new File(args[0])), 94);
        ng.tap(320, 245);
        ng.clearMonsters();
        int ax = -1, ay = -1;
        for (int r = 4; r <= 7 && ax < 0; r++) {
            for (int e = 0; e < 8 && ax < 0; e++) {
                int cx = ng.playerX() + Dungeon.DX[e] * r, cy = ng.playerY() + Dungeon.DY[e] * r;
                if (ng.dungeon().walkable(cx, cy)) {
                    ax = cx;
                    ay = cy;
                }
            }
        }
        boolean called = false, rescued = false;
        if (ax >= 0) {
            ng.putAdventurer(Game.FEI, ax, ay);
            for (int t = 0; t < 3 && !called; t++) {
                ng.search();
                for (int i = 0; i < 40; i++) ng.tick(16);
                for (String m : ng.recentMessages()) called |= m.contains("wares");
            }
            int stood = ng.adventurer().x * 100 + ng.adventurer().y;
            ng.search();
            for (int i = 0; i < 40; i++) ng.tick(16);
            called &= ng.adventurer().x * 100 + ng.adventurer().y == stood;
            ng.setHp(1);
            Monster bat = setTarget(ng, 1, 1);
            if (bat != null) {
                bat.asleep = true;
                ng.search();
                for (int i = 0; i < 40; i++) ng.tick(16);
                for (String m : ng.recentMessages()) rescued |= m.contains("save you");
            }
        }
        check(called && rescued, "an adventurer calls out from a distance and waits, and comes to the rescue of a hero in trouble");
        // the companion behind the hero goes round them to a monster in front instead of standing still
        Game pg = new Game(new Harness(new File(args[0])), 95);
        pg.tap(320, 245);
        boolean rounded = false;
        Dungeon pd = pg.dungeon();
        int hx = -1, hy = -1, hd = -1;
        for (int a1 = 3; a1 < Dungeon.SIZE - 3 && hd < 0; a1++) {
            for (int b1 = 3; b1 < Dungeon.SIZE - 3 && hd < 0; b1++) {
                boolean open = true;
                for (int i = -2; i <= 2 && open; i++) for (int j = -2; j <= 2 && open; j++) open = pd.walkable(a1 + i, b1 + j);
                if (open) {
                    hx = a1;
                    hy = b1;
                    hd = 2;
                }
            }
        }
        if (hd >= 0 && pg.squire() != null) {
            pg.clearMonsters();
            pg.placeHero(hx, hy);
            pg.squire().x = pg.squire().fromX = hx - Dungeon.DX[hd];
            pg.squire().y = pg.squire().fromY = hy - Dungeon.DY[hd];
            Monster foe = pg.putMonster(18, hx + Dungeon.DX[hd], hy + Dungeon.DY[hd]);
            foe.asleep = true;
            foe.hp = 5000;
            for (int t = 0; t < 6 && !rounded; t++) {
                pg.setHp(pg.heroMaxHp());
                settle(pg);
                pg.search();
                for (int i = 0; i < 60; i++) pg.tick(16);
                rounded = foe.hp < 5000;
            }
        }
        check(hd >= 0 && rounded, "a companion behind the hero goes round them to fight the monster in front");
    }

    /** The title's slot panel, name entry, prologue, options and help (docs/screen_menus.md 2 and 6). */
    private static void screenChecks(String[] args, File out) throws Exception {
        boolean quick = Game.quickStart;
        Game.quickStart = false;
        try {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, 81);
            int ax = (g.viewWidth() - Game.W) / 2;
            g.tap(ax + 320, 278);
            boolean none = !g.slotsOpen();
            g.tap(ax + 320, 245);
            boolean panel = g.slotsOpen();
            h.save(g, out, "60-slots.png");
            g.tap(ax + 320, 246 + 32 + 16);
            boolean naming = g.namingOpen() && g.currentSlot() == 2;
            g.tap(ax + 300, 86);
            boolean asked = h.asked != null;
            g.textEntered("  Aria");
            h.save(g, out, "61-name-entry.png");
            g.tap(ax + 270, 234);
            g.tap(ax + 300, 224);
            g.textEntered("Pip");
            g.tap(ax + 270, 372);
            h.save(g, out, "62-name-confirm.png");
            g.tap(ax + 270, 372);
            boolean prologue = g.prologueOpen();
            for (int i = 0; i < 120; i++) g.tick(16);
            h.save(g, out, "63-prologue.png");
            g.touchDown(ax + 300, 200);
            g.touchUp();
            boolean prep = !g.prologueOpen() && g.heroNameNow().equals("Aria") && g.squireNameNow().equals("Pip") && g.slotsUsed() == 2;
            check(none && panel && naming && asked && prologue && prep,
                    "NEW GAME: a slot, the two names typed in, the prologue (a short tap skips it), then the preparation screen");
            g.tap(ax + 320, 36);
            boolean prepOptions = g.optionsOpen();
            int px0 = (g.viewWidth() - 400) / 2, py0 = (Game.H - 320) / 2;
            g.tap(px0 + 250, py0 + 286);
            check(prepOptions && !g.optionsOpen(), "OPTION opens on the preparation screen too, and CANCEL closes it");
            // on a phone's wide screen the title's fire goes on to both edges, with no seam where the picture ends
            int seams = 0;
            for (int width : new int[]{700, 936, 1100}) {
                Harness wh = new Harness(new File(args[0]));
                wh.frame = new BufferedImage(width, Game.H, BufferedImage.TYPE_INT_ARGB);
                wh.g = wh.frame.createGraphics();
                Game wg = new Game(wh, 86);
                wg.setViewWidth(width);
                wg.setLanguage(2);
                wg.render();
                int left = (width - Game.W) / 2;
                for (int side : new int[]{left, left + Game.W}) {
                    long jump = 0, lit = 0;
                    for (int y = 40; y < Game.H; y++) jump += Math.abs((wh.frame.getRGB(side - 1, y) >> 16 & 255) - (wh.frame.getRGB(side, y) >> 16 & 255));
                    for (int y = 40; y < Game.H; y++) lit += wh.frame.getRGB(side == left ? 2 : width - 3, y) >> 16 & 255;
                    if (jump > 4 * Game.H || lit == 0) seams++;
                }
                if (width != 936) continue;
                wh.save(wg, out, "65-wide-title.png");
                on(wg, "title2");
                wh.save(wg, out, "65-wide-options.png");
                wg.tap((width - 400) / 2 + 250, (Game.H - 320) / 2 + 286);
                wg.tap(left + 320, 245);
                wh.save(wg, out, "65-wide-slots.png");
                wg.tap(left + 320, 246 + 16);
                wh.save(wg, out, "65-wide-name.png");
                wg.tap(left + 270, 234);
                wg.tap(left + 270, 372);
                wg.tap(left + 270, 372);
                boolean story = wg.prologueOpen();
                for (int i = 0; i < 120; i++) wg.tick(16);
                wh.save(wg, out, "65-wide-prologue.png");
                wg.touchDown(left + 300, 200);
                wg.touchUp();
                wh.save(wg, out, "65-wide-prep.png");
                if (!story || wg.prologueOpen()) seams += 10;
            }
            check(seams == 0, "the title's picture reaches both edges of a wide screen without a seam: " + seams);
            Game g2 = new Game(h, 82);
            g2.tap(ax + 320, 278);
            boolean listed = g2.slotsOpen();
            g2.tap(ax + 320, 246 + 32 + 16);
            check(listed && g2.heroNameNow().equals("Aria") && g2.currentSlot() == 2,
                    "CONTINUE lists the slots in use and takes up that slot's hero");
            Game g3 = new Game(h, 83);
            on(g3, "title2");
            boolean opened = g3.optionsOpen();
            int x0 = (g3.viewWidth() - 400) / 2, y0 = (Game.H - 320) / 2;
            g3.tap(x0 + 320, y0 + 96);
            g3.tap(x0 + 372, y0 + 60);
            for (int i = 0; i < 3; i++) g3.tap(x0 + 300, y0 + 220);
            h.save(g3, out, "64-options.png");
            g3.tap(x0 + 150, y0 + 286);
            check(opened && !g3.optionsOpen() && g3.speedSetting() == 9 && !g3.musicSetting() && h.music == null,
                    "OPTION: SPEED and MUSIC take effect on OK");
            Game g4 = new Game(h, 84);
            check(g4.speedSetting() == 9 && !g4.musicSetting(), "the options are kept in the config");
            Harness lh = new Harness(new File(args[0]));
            lh.stored.put("meta", "m2|7||1|0|0|0|0|0|0");
            Game g5 = new Game(lh, 85);
            check((g5.slotsUsed() & 1) == 1 && "m2|7||1|0|0|0|0|0|0".equals(lh.meta) && !lh.stored.containsKey("meta"),
                    "an earlier build's single save becomes slot 1");
        } finally {
            Game.quickStart = quick;
        }
        Harness hh = new Harness(new File(args[0]));
        Game hg = new Game(hh, 86);
        hg.tap(320, 245);
        menu(hg, "help");
        hh.save(hg, out, "65-help.png");
        boolean shown = hg.helpShown() && hg.inDungeon();
        hg.tap(hg.viewWidth() - 50, 210);
        check(shown && !hg.helpShown(), "HELP shows and hides the overlay");
        for (int i = 0; i < 6; i++) {
            hg.walkTo(hg.playerX() + 2, hg.playerY() + 1);
            for (int t = 0; t < 60; t++) hg.tick(16);
        }
        hg.tap(20, 36);
        boolean mapOpen = hg.floorMapOpen();
        hh.save(hg, out, "66-floor-map.png");
        hg.tap(300, 250);
        check(mapOpen && !hg.floorMapOpen() && hg.inDungeon(), "the map button opens the whole floor; a touch closes it");
        // the hand slot takes a potion and a second finger uses it (0x417a80, 0x4130f0)
        hg.clearMonsters();
        Item.Thing potion = hg.giveItem(Item.FIRST_POTION);
        potion.count = 2;
        on(hg, "slot5");
        int rowAt = -1;
        for (int r = 0; r < 6 && rowAt < 0; r++) {
            on(hg, "list" + r);
            if (hg.hand() == potion) rowAt = r;
            else if (!hg.listOpen()) on(hg, "slot5");
        }
        int hpBefore = potion.count;
        hg.rightTap(hg.viewWidth() / 2 + 40, 200);
        for (int i = 0; i < 40; i++) hg.tick(16);
        check(rowAt >= 0 && potion.count == hpBefore - 1 && hg.hand() == potion, "the hand slot holds a potion, and a second finger drinks one");
    }

    /** A monster's blow (0x40fe70): it shows only after the monster's whole swing, and the hero falls after it. */
    private static void blowChecks(String[] args, File out) throws Exception {
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 63);
        g.tap(320, 245);
        Monster m = setTarget(g, 1, 1);
        m.asleep = false;
        m.hp = 5000;
        m.atk = 80;
        boolean held = false, shown = false, swung = false, late = false, fell = false;
        for (int n = 0; n < 60 && !held && g.inDungeon(); n++) {
            g.setHp(g.heroMaxHp());
            int before = g.heroHp();
            g.search();
            int waited = 0;
            for (; waited < 60 && g.heroHp() == before; waited++) g.tick(16);
            if (g.heroHp() < before) {
                held = g.barHeroHp() == before && g.blowsPending();
                // this one is strong enough to kill: the hero stands until the blow has shown
                late = g.heroHp() <= 0 && g.inDungeon();
                // halfway through the monster's swing nothing has shown yet
                while (g.clock() < m.attackedAt + 200) g.tick(16);
                h.save(g, out, "52-monster-swing.png");
                swung = g.barHeroHp() == before && !g.ready();
                while (g.clock() < m.attackedAt + 500) g.tick(16);
                h.save(g, out, "52b-monster-blow-lands.png");
                shown = g.barHeroHp() == g.heroHp();
                late = late && g.inDungeon();
                settle(g);
                fell = !g.inDungeon();
            } else {
                for (int i = 0; i < 60; i++) g.tick(16);
            }
        }
        check(held && swung && shown, "a monster's blow shows (bar, number, sound) only once its swing has played, and input waits for it");
        check(late && fell, "the hero falls only after the killing blow has been seen to land");
        Harness kh = null;
        Game k = null;
        Monster v = null;
        boolean squeezed = false;
        // a critical blow can knock the hero off the floor before the fight is over: then another game
        for (long kseed = 64; kseed < 72 && (v == null || v.dyingAt < 0); kseed++) {
            kh = new Harness(new File(args[0]));
            k = new Game(kh, kseed);
            k.tap(320, 245);
            v = setTarget(k, 18, 1);
            int startFloor = k.floor();
            for (int n = 0; n < 80 && v.dyingAt < 0 && k.inDungeon() && k.floor() == startFloor; n++) {
                k.setHp(999);
                k.walkTo(v.x, v.y);
                for (int i = 0; i < 40 && v.dyingAt < 0; i++) k.tick(16);
            }
        }
        if (v.dyingAt >= 0) {
            while (k.clock() < v.dyingAt + 400 + 60) k.tick(16);
            squeezed = k.monsterCount() > 0;
            kh.save(k, out, "53-monster-dying.png");
            for (int i = 0; i < 20; i++) k.tick(16);
            squeezed = squeezed && v.cried;
        }
        check(squeezed, "a slain monster plays its hurt frames, then its cry as it is squeezed away");
        // a dragon's breath gathers for eight frames, then flies at the hero, growing (0x40d740)
        // (whether it breathes before it closes in is a matter of chance, so a few games are tried)
        boolean breath = false;
        for (long bseed = 66; bseed < 76 && !breath; bseed++) {
            Harness dh = new Harness(new File(args[0]));
            Game d = new Game(dh, bseed);
            d.tap(320, 245);
            Monster dragon = setTarget(d, 0x26, 4);
            for (int n = 0; dragon != null && n < 60 && !breath && d.inDungeon(); n++) {
                dragon.asleep = false;
                dragon.recharging = false;
                d.setHp(d.heroMaxHp());
                settle(d);
                d.search();
                for (int i = 0; i < 80 && !breath; i++) {
                    d.tick(16);
                    if (d.shotsShown() > 0 && d.clock() > dragon.attackedAt + 500) {
                        breath = true;
                        dh.save(d, out, "55-breath.png");
                    }
                }
            }
        }
        check(breath, "a dragon's breath is seen flying at the hero");
        // the Demon's spell: no swing, its picture on the hero's tile and the four around it (0x410250)
        Harness th = new Harness(new File(args[0]));
        Game td = new Game(th, 67);
        td.tap(320, 245);
        Monster demon = setTarget(td, 29, 2);
        boolean thunder = false;
        for (int n = 0; demon != null && n < 80 && !thunder && td.inDungeon(); n++) {
            demon.asleep = false;
            td.setHp(td.heroMaxHp());
            settle(td);
            td.search();
            for (int i = 0; i < 60 && !thunder; i++) {
                td.tick(16);
                if (td.shotsShown() >= 3) {
                    thunder = true;
                    th.save(td, out, "56-demon-spell.png");
                }
            }
        }
        check(thunder, "the Demon's spell plays its picture on the hero's tile and the tiles around it");
        // with the companion standing in the cross, its number comes one hurt animation after the hero's
        int staggered = 0, both = 0;
        for (long seed = 1; seed <= 12 && both < 4; seed++) {
            Harness sh = new Harness(new File(args[0]));
            Game sd = new Game(sh, seed);
            sd.tap(320, 245);
            sd.addExp(3000);
            Monster dm = setTarget(sd, 29, 2);
            Monster sq = sd.squire();
            if (dm == null || sq == null) continue;
            for (int n = 0; n < 60 && sd.inDungeon() && sd.squireAlive(); n++) {
                dm.asleep = false;
                dm.hp = 9999;
                sd.setHp(sd.heroMaxHp());
                sq.hp = sq.maxHp;
                // keep the companion straight beside the hero, inside the cross
                for (int kk = 1; kk < 8; kk += 2) {
                    int cx = sd.playerX() + Dungeon.DX[kk], cy = sd.playerY() + Dungeon.DY[kk];
                    if (sd.dungeon().walkable(cx, cy) && (cx != dm.x || cy != dm.y)) {
                        sq.x = sq.fromX = cx;
                        sq.y = sq.fromY = cy;
                        break;
                    }
                }
                settle(sd);
                long heroWas = sd.heroHurtTime(), mateWas = sq.hurtAt;
                sd.search();
                settle(sd);
                long heroAt = sd.heroHurtTime(), mateAt = sq.hurtAt;
                if (heroAt != heroWas && mateAt != mateWas && sd.shotsShown() >= 0) {
                    both++;
                    if (Math.abs(mateAt - heroAt) == 400) staggered++;   // the target first, whichever of the two it was
                    break;
                }
            }
        }
        check(both >= 2 && staggered == both, "the Demon's spell shows its target's number first, then the one beside it one hurt animation later: "
                + staggered + " of " + both);
    }

    /** Kills one monster of a kind standing beside the hero; false if it could not be placed or would not die. */
    private static boolean slay(Game g, int kind) {
        // a critical blow may knock the hero off the floor mid-fight: then a fresh one where they land
        for (int tries = 0; tries < 16; tries++) {
            int floor = g.floor();
            Monster m = slayOnce(g, kind);
            if (m == null) return false;
            if (m.dyingAt >= 0) return true;
            if (g.floor() == floor) return false;
        }
        return false;
    }

    private static Monster slayOnce(Game g, int kind) {
        Monster m = setTarget(g, kind, 1);
        if (m == null) return null;
        // these checks are about the count of kills, not the fight: one blow that lands is enough
        m.hp = 1;
        int floor = g.floor();
        for (int n = 0; n < 80 && m.dyingAt < 0 && g.inDungeon() && g.floor() == floor; n++) {
            g.setHp(999);
            settleReady(g);
            g.walkTo(m.x, m.y);
            for (int i = 0; i < 40; i++) g.tick(16);
        }
        for (int i = 0; i < 60; i++) g.tick(16);
        return m;
    }

    /** The seven monster-slayer titles (0x433270, code 0) and what they are good for. */
    private static void slayerChecks(String[] args, File out) throws Exception {
        Harness[] ph = new Harness[1];
        Game g = classGame(args, 3, Game.NOVICE, ph);
        g.addExp(3000000);
        boolean early = slay(g, 18) && g.title() == 0;
        g.setKills(18, 49);
        boolean first = slay(g, 18) && g.title() == 1 && ph[0].meta.contains("|1|");
        boolean told = false;
        for (String line : g.recentMessages()) told |= line.contains("SLIME KILLER");
        g.setKills(38, 2);
        boolean dragon = slay(g, 38) && g.title() == 7;
        g.setKills(18, 99);
        boolean kept = slay(g, 18) && g.title() == 7;
        g.setTitle(60);
        g.setKills(18, 149);
        boolean bad = slay(g, 18) && g.title() == 60;
        check(early && first && told && dragon && kept && bad,
                "the fiftieth slime makes a SLIME KILLER and the third dragon a DRAGON SLAYER; a higher or a bad title is never replaced"
                        + " (" + early + first + told + dragon + kept + bad + ")");

        // a slayer of good name is served free at the shallow shops: title 2 covers the shop before floor 6
        Harness h = new Harness(new File(args[0]));
        Game sg = new Game(h, 91);
        sg.tap(320, 245);
        sg.addExp(700000);
        sg.setTitle(2);
        sg.goToFloor(5);
        downStairs(sg);
        int cx = -1, cy = -1;
        for (int x = 0; x < Dungeon.SIZE; x++) for (int y = 0; y < Dungeon.SIZE; y++) if (sg.dungeon().atCounter(x, y)) {
            cx = x;
            cy = y;
        }
        walkOnto(sg, cx, cy, 4000);
        for (int d = 0; d < 8; d++) {
            if (!sg.dungeon().canStep(cx, cy, d)) continue;
            sg.setPad(d);
            for (int i = 0; i < 16; i++) sg.tick(16);
            sg.setPad(-1);
            for (int i = 0; i < 20; i++) sg.tick(16);
            break;
        }
        sg.setHp(5);
        int purse = sg.gold();
        walkOnto(sg, cx, cy, 4000);
        // to a hero he will not charge, the keeper says so and serves the meal there and then, without a question
        boolean asked = !sg.asking();
        if (sg.asking()) yes(sg);
        check(sg.floor() == Game.SHOP && asked && sg.heroHp() == sg.heroMaxHp() && sg.gold() == purse,
                "the shopkeeper feeds a MEDUSA KILLER for nothing at the first shop");
        // as the original shows it: his free offer has YES and NO under it, and NO feeds the hero just the same (0x43086a)
        for (int d = 0; d < 8; d++) {
            if (!sg.dungeon().canStep(cx, cy, d)) continue;
            sg.setPad(d);
            for (int i = 0; i < 16; i++) sg.tick(16);
            sg.setPad(-1);
            for (int i = 0; i < 20; i++) sg.tick(16);
            break;
        }
        sg.setHp(5);
        Game.boxesCloseThemselves = false;
        walkOnto(sg, cx, cy, 4000);
        for (int i = 0; i < 3 && sg.asking() && !sg.told().isEmpty() && !sg.toldYesNo(); i++) yes(sg);
        String free = sg.told();
        boolean two = sg.toldYesNo() && free.startsWith(Lang.SAID[23][0].substring(0, 20));
        on(sg, "no");
        Game.boxesCloseThemselves = true;
        check(two && !sg.asking() && sg.heroHp() == sg.heroMaxHp() && sg.gold() == purse && sg.lastMessage().equals(Lang.SAID[24][0]),
                "his free meal comes in a box with YES and NO, and NO feeds the hero just the same: \"" + free + "\"");
    }

    /** A floor as text: its tiles, what stands on it and its stairs. */
    private static String plan(Dungeon d) {
        StringBuilder sb = new StringBuilder();
        for (int x = 0; x < Dungeon.SIZE; x++) for (int y = 0; y < Dungeon.SIZE; y++) sb.append((char) ('0' + d.tile[x][y])).append((char) ('0' + d.decor[x][y]));
        return sb.append(d.exitX).append(',').append(d.exitY).toString();
    }

    /** Every adventure has floors of its own, and so has a floor gone back to (0x4428c0, 0x443790). */
    private static void newFloorChecks(String[] args) throws Exception {
        java.util.Set<String> plans = new java.util.HashSet<>();
        int floors = 0;
        // as the app starts it, with no seed given
        for (int k = 0; k < 6; k++) {
            Game g = new Game(new Harness(new File(args[0])));
            for (int again = 0; again < 2; again++) {
                if (again > 0) menu(g, "leave");
                g.tap(320, 245);
                for (int f : new int[]{1, 2, 3, 26, 61, Game.SHOP, 1}) {
                    if (f != 1 || g.floor() != 1) g.goToFloor(f);
                    plans.add(plan(g.dungeon()));
                    floors++;
                }
            }
        }
        check(floors == 84 && plans.size() == floors, "no two adventures share a floor, and one gone back to is another: " + plans.size() + " different of " + floors);
        int bad = 0, none = 0;
        for (long seed = 0; seed < 400; seed++) {
            Dungeon d = new Dungeon(new java.util.Random(seed).nextInt() & 0x7fffffffL);
            if (!d.walkable(d.startX, d.startY) || d.path(d.startX, d.startY, d.exitX, d.exitY).isEmpty()) bad++;
            if (!d.stamp(Dungeon.HOLY_FIRST)) none++;
        }
        check(bad == 0 && none < 40, "on 400 floors taken at random the stairs can be reached: " + bad + " where not");
    }

    /** What the last save holds, taken up by a new start of the app. */
    private static Game restart(String[] args, Harness was) throws Exception {
        Harness h = new Harness(new File(args[0]));
        h.saved = was.saved;
        h.meta = was.meta;
        h.stored.putAll(was.stored);
        Game g = new Game(h);
        g.tap(320, 278);
        return g;
    }

    /** Everything written on the screen since it was last emptied. */
    private static final class Reader extends Harness {
        final List<String> written = new java.util.ArrayList<>();

        Reader(File assets) throws Exception { super(assets); }

        @Override public void drawText(String text, int x, int y, int size, int argb) {
            written.add(text);
            super.drawText(text, x, y, size, argb);
        }

        String look(Game g) {
            written.clear();
            g.render();
            return String.join("|", written);
        }
    }

    /** The preparation screen tells what a thing in the lists is for (the original: right button, 0x411f80). */
    private static void stockInfoChecks(String[] args, File out) throws Exception {
        Reader h = new Reader(new File(args[0]));
        Item.Table table = new Item.Table(h);
        int kinds = 0, told = 0, cut = 0, named = 0;
        String first = "";
        for (int id = 1; id <= 132; id++) {
            Game g = new Game(h, 9100 + id);
            Item.Thing t = g.addToStock(id, 1);
            // the longest a box can get: a piece with a magic name
            if (t.kind.equipment()) t.prefix = id % 7;
            g.openPreparation();
            on(g, "prep:mode");
            for (int l = 0; l < 3; l++) {
                g.setLanguage(l);
                if (l > 0) on(g, "prep:ok");
                String before = h.look(g);
                on(g, "prep:right0");
                String after = h.look(g);
                kinds++;
                String about = table.get(id).desc[l];
                String start = about == null || about.isEmpty() ? null : g.wrap(about, 180, 11).get(0);
                boolean ok = start == null ? t.kind.equipment() : after.contains(start) && !before.contains(start);
                if (t.kind.equipment()) {
                    int own = t.kind.category == Item.WEAPON ? t.kind.atk : t.kind.def;
                    ok &= after.contains(Lang.get(l, t.kind.category == Item.WEAPON ? Lang.INFO_ATK : Lang.INFO_DEF) + " " + own);
                }
                if (ok) told++;
                else if (first.isEmpty()) first = " first: " + id + " in " + Lang.NAMES[l] + ": " + after;
                if (after.contains(table.get(id).name[l]) && !(after + "|").contains("|" + Lang.get(l, Lang.UNIDENTIFIED) + "|")) named++;
                else System.out.println("  " + id + " " + table.get(id).name[l] + ": " + after);
                if (g.infoCut() > 0) {
                    cut++;
                    System.out.println("  no room for " + g.infoCut() + " lines: " + id + " " + table.get(id).name[l]);
                }
            }
        }
        check(told == kinds, "a touch on a thing in the stock tells what it is for: " + told + " of " + kinds + first);
        check(named == kinds, "by its real name, as everything is known on that screen: " + named + " of " + kinds);
        check(cut == 0, "what is told fits the box in every language: " + cut + " run over");

        Game g = new Game(h, 9101);
        g.addToStock(10, 1);
        Item.Thing pile = g.addToStock(Item.FIRST_SCROLL, 3);
        g.setLanguage(Lang.ZH);
        g.openPreparation();
        on(g, "prep:mode");
        int row = g.stock().indexOf(pile);
        on(g, "prep:right" + row);
        h.save(g, out, "99-stock-info.png");
        on(g, "prep:move");
        on(g, "prep:move");
        boolean two = g.taking().size() == 1 && g.taking().get(0).count == 2 && pile.count == 1;
        on(g, "prep:ok");
        boolean shut = !h.look(g).contains(Lang.TAKE_ALONG[Lang.ZH][0]);
        on(g, "prep:left3");
        h.save(g, out, "99-stock-back.png");
        on(g, "prep:move");
        on(g, "prep:move");
        check(two && shut && g.taking().isEmpty() && pile.count == 3, "the button beside the box takes a thing along and puts it back, OK closes the box");
        int blade = row == 0 ? 1 : 0;
        on(g, "prep:right" + blade);
        h.save(g, out, "99-stock-weapon.png");
        on(g, "prep:right" + blade);
        check(g.taking().size() == 1 && h.look(g).indexOf(Lang.TAKE_ALONG[Lang.ZH][0]) < 0, "a second touch on the row moves it as before, and the box goes with it");

        // where the original puts the box: list 0 at 48, list 1 at 404, rows of 14 from 60, the box 204 x 196
        Game f = new Game(h, 9104);
        for (int i = 0; i < 24; i++) f.addToStock(9 + i, 1);
        f.setLanguage(Lang.ZH);
        f.openPreparation();
        on(f, "prep:mode");
        for (int i = 0; i < 9; i++) {
            on(f, "prep:right0");
            on(f, "prep:right0");
        }
        int placed = 0, kept = 0, tried = 0;
        String wrong = "";
        for (int[] at : new int[][]{{1, 14, 302, 60}, {0, 0, 150, 74}, {0, 11, 150, 228}, {1, 0, 302, 74}, {1, 11, 302, 228}, {1, 12, 302, 32}}) {
            String spot = "prep:" + (at[0] == 0 ? "left" : "right") + at[1];
            on(f, spot);
            int[] ok = f.spot("prep:ok");
            if (ok[0] - 184 == at[2] && ok[1] - 22 == at[3]) placed++;
            else wrong += " " + spot + " at " + (ok[0] - 184) + "," + (ok[1] - 22);
            h.save(f, out, "99-box-" + at[0] + "-" + at[1] + ".png");
            // over the buttons of the screen the box takes the touch: nothing but closing happens
            int had = f.taking().size();
            f.tap(at[2] + 60, at[3] + 120);
            tried++;
            if (f.preparing() && f.taking().size() == had && h.look(f).contains(Lang.get(Lang.ZH, Lang.HERO_NAME))
                    && !h.look(f).contains(Lang.TAKE_ALONG[Lang.ZH][0]) && !h.look(f).contains(Lang.TAKE_ALONG[Lang.ZH][1])) {
                // still the lists: the row can be marked again and moved by the button
                on(f, spot);
                on(f, at[0] == 0 && at[1] < 3 ? "prep:ok" : "prep:move");
                if (f.taking().size() == had + (at[0] == 1 ? 1 : at[1] < 3 ? 0 : -1)) kept++;
            }
        }
        check(placed == 6, "the box opens where the original puts it, under the row or over it: " + placed + " of 6" + wrong);
        check(kept == tried, "a touch on the box only closes it, also over the screen's buttons, and its own button works in every row: " + kept + " of " + tried);
        for (int w : new int[]{800, 960}) {
            g.setViewWidth(w);
            on(g, "prep:left1");
            h.save(g, out, "99-stock-" + w + ".png");
            on(g, "prep:ok");
        }
    }

    /** Whoever has taken a class can be a novice again, and take any open class once more. Ours, not the original's. */
    private static void noviceAgainChecks(String[] args, File out) throws Exception {
        Reader h = new Reader(new File(args[0]));
        Game g = new Game(h, 9102);
        g.openPreparation();
        for (int l = 0; l < 3; l++) {
            g.setLanguage(l);
            check(!h.look(g).contains(Lang.NOVICE_AGAIN[l]), "a novice is not offered to be one: " + Lang.NAMES[l]);
        }
        on(g, "prep:novice");
        boolean still = !g.asking();
        g.enterCode("FTAWON");
        int right = 0;
        for (int c = 1; c <= 4; c++) {
            on(g, "prep:class" + c);
            on(g, "yes");
            boolean took = g.heroClass() == c;
            on(g, "prep:novice");
            on(g, "no");
            took &= g.heroClass() == c;
            on(g, "prep:novice");
            on(g, "yes");
            boolean all = g.heroClass() == Game.NOVICE;
            for (int o = 1; o <= 4; o++) all &= g.classOpen(o);
            // it lasts when the app is closed
            Game again = new Game(h, 9103);
            if (took && all && again.heroClass() == Game.NOVICE && again.classOpen(c)) right++;
        }
        check(still && right == 4, "every class can go back to novice, keeps what it had opened and stays so after a restart: " + right + " of 4");
        on(g, "prep:class4");
        on(g, "yes");
        for (int l = 0; l < 3; l++) {
            g.setLanguage(l);
            h.save(g, out, "99-novice-" + l + ".png");
            on(g, "prep:novice");
            h.save(g, out, "99-novice-ask-" + l + ".png");
            on(g, "no");
        }
        on(g, "prep:novice");
        on(g, "yes");
        on(g, "prep:dungeon");
        on(g, "yes");
        settleReady(g);
        int full = g.hunger();
        g.setHp(1);
        g.special();
        check(g.inDungeon() && g.heroClass() == Game.NOVICE && g.weapon() != null && g.weapon().kind.id == 21 && g.heroHp() > 1 && g.hunger() < full,
                "and sets out with a novice's things and skill");
    }

    /** The game keeps itself: cut off after any turn, CONTINUE goes on from there; and nothing asks to save. */
    private static void keepChecks(String[] args) throws Exception {
        int cut = 0, same = 0;
        String first = "";
        for (long seed = 5300; seed < 5312; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.goToFloor(1 + (int) (seed % 9));
            g.addGold(77);
            g.learnSecret((int) (seed % 6));
            // the companion holds two things for the hero
            for (int id : new int[]{9, 33}) {
                g.mate().bagSize = 3;
                g.mate().bag.add(new Item.Thing(new Item.Table(h).get(id)));
            }
            for (int t = 0; t < 6 && g.inDungeon(); t++) {
                g.setHp(g.heroMaxHp());
                g.search();
                settleReady(g);
                g.tick(16);
            }
            if (!g.inDungeon() || !g.ready()) continue;
            cut++;
            // no pause, no menu: the app is simply gone
            Game c = restart(args, h);
            boolean ok = c.inDungeon() && plan(c.dungeon()).equals(plan(g.dungeon())) && c.playerX() == g.playerX() && c.playerY() == g.playerY()
                    && c.floor() == g.floor() && c.gold() == g.gold() && c.heroHp() == g.heroHp() && c.monsters().size() == g.monsters().size()
                    && c.mate().bag.size() == 2 && c.mate().bag.get(1).kind.id == 33;
            // and written down again it says the same, word for word
            Harness[] again = {new Harness(new File(args[0]))};
            again[0].saved = h.saved;
            again[0].meta = h.meta;
            again[0].stored.putAll(h.stored);
            String was = String.valueOf(h.saved) + h.stored;
            Game e = new Game(again[0]);
            e.tap(320, 278);
            e.save();
            ok &= was.equals(String.valueOf(again[0].saved) + again[0].stored);
            if (ok) same++;
            else if (first.isEmpty()) first = ", first: seed " + seed;
        }
        check(cut >= 6 && same == cut, "cut off without a pause, CONTINUE goes on from the last turn: the floor, the hero, the monsters, what the companion swallowed, the words and the market: "
                + same + " of " + cut + first);

        // the Elder Blaze taken on a floor that was built without it: the floor stays, and the circle it opened
        int taken = 0, stays = 0;
        for (long seed = 5320; seed < 5326; seed++) {
            Harness h = new Harness(new File(args[0]));
            Game g = new Game(h, seed);
            g.tap(320, 245);
            g.goToFloor(27);
            for (int tries = 0; tries < 6 && !g.hasBlaze(); tries++) {
                for (int i = 0; i < g.lyingItems().size(); i++) {
                    if (g.lyingItems().get(i).kind.id != 0) continue;
                    int[] at = g.itemPositions().get(i);
                    g.clearMonsters();
                    walkOnto(g, at[0], at[1], 4000);
                    break;
                }
            }
            settleReady(g);
            if (!g.hasBlaze() || !g.inDungeon() || g.floor() != 27) continue;
            g.save();
            taken++;
            Game c = restart(args, h);
            if (c.inDungeon() && c.hasBlaze() && plan(c.dungeon()).equals(plan(g.dungeon())) && c.dungeon().circleX == g.dungeon().circleX && c.dungeon().circleX > 0) stays++;
        }
        check(taken >= 3 && stays == taken, "after the Elder Blaze is taken CONTINUE comes back to the same floor with its circle home: " + stays + " of " + taken);

        // a save of an older build holds no seed: its floor came from its number
        Harness h = new Harness(new File(args[0]));
        Game g = new Game(h, 5330);
        g.tap(320, 245);
        String[] f = h.saved.split("\\|", -1);
        String state = f[7], head = state.substring(0, state.indexOf('~'));
        String[] v = head.split(",");
        Dungeon old = new Dungeon(1001L);
        v[0] = "0";
        v[2] = "" + old.startX;
        v[3] = "" + old.startY;
        StringBuilder sb = new StringBuilder(v[0]);
        for (int i = 1; i < 14; i++) sb.append(',').append(v[i]);
        f[7] = sb + state.substring(state.indexOf('~'));
        h.saved = String.join("|", java.util.Arrays.copyOf(f, 8));
        Game c = restart(args, h);
        check(c.inDungeon() && plan(c.dungeon()).equals(plan(old)) && c.playerX() == old.startX, "a game saved by an older build goes on, on the floor it was on");

        // a window over the dungeon is no hindrance to a save on leaving the app; a question is, as its answer is to come
        g = new Game(h = new Harness(new File(args[0])), 5331);
        g.tap(320, 245);
        g.clearMonsters();
        settleReady(g);
        int kept = 0;
        for (String window : new String[]{"menu", "status", "squire", "item", "map"}) {
            on(g, window);
            h.saved = null;
            boolean open = !g.inDungeon();
            g.save();
            if (open && h.saved != null) kept++;
            g.tap(5, 300);
            if (!g.inDungeon()) g.tap(5, 300);
        }
        check(kept == 5, "leaving the app with a window open saves too: " + kept + " of 5 windows");

        // back to the title: no question, no music left over, and CONTINUE takes it up
        g = new Game(h = new Harness(new File(args[0])), 5332);
        g.tap(320, 245);
        g.clearMonsters();
        settleReady(g);
        int x = g.playerX(), y = g.playerY();
        menu(g, "leave");
        boolean out = !g.inDungeon() && !g.asking() && "audio/eb01.mid".equals(h.music) && !g.menuOpen();
        g.save();
        g.tap(320, 278);
        check(out && g.inDungeon() && g.playerX() == x && g.playerY() == y, "the menu goes back to the title at once and CONTINUE takes the game up again");
        // the title's list: four lines, the last of them QUIT
        boolean words = Lang.MENU_ITEMS[0].length == 6;
        for (String[] row : Lang.MENU_ITEMS) for (String one : row) words &= !one.contains("Save") && !one.contains("セーブ") && !one.contains("存檔");
        g = new Game(h = new Harness(new File(args[0])), 5333);
        for (int py = 215; py < 232; py++) g.tap(320, py);
        boolean above = !g.inDungeon() && !h.quit;
        on(g, "title3");
        check(words && above && h.quit, "the title has four lines, the last of them QUIT, and the menu has no save");
    }

    /** A code through the menu, the way a player gives it; what the game says to it. */
    private static String code(Game g, Harness h, String text) {
        settleReady(g);
        h.asked = null;
        menu(g, "code");
        on(g, "cheat:type");
        if (h.asked == null) return "the box did not open";
        g.textEntered(text);
        for (int i = 0; i < 400 && !g.codeDone(); i++) g.tick(16);
        return last(g);
    }

    /** The list of codes to pick from, the companion's pages in HELP, and the skills a companion uses by itself. */
    private static void cheatListChecks(String[] args, File out) throws Exception {
        // the shortcut under MENU, and MENU's own entry, open the same list
        Harness h = new Harness(new File(args[0]));
        Game g = codeGame(h, 9300);
        on(g, "cheats");
        boolean opens = g.cheatsOpen();
        on(g, "cheat:close");
        opens &= !g.cheatsOpen() && g.inDungeon();
        menu(g, "code");
        opens &= g.cheatsOpen();
        on(g, "cheat:type");
        opens &= !g.cheatsOpen() && h.asked != null;
        check(opens, "the button under MENU and the entry in it open the list of codes; it closes, and leads to the box to type in");

        // what each entry does, in the order of the list
        g = codeGame(h, 9301);
        on(g, "cheats");
        on(g, "cheat:0");
        boolean ok = g.level() == 2 && g.cheatsOpen();
        on(g, "cheat:1");
        on(g, "cheat:1");
        ok &= g.mate().level == 3 && g.cheatsOpen();
        on(g, "cheat:2");
        ok &= g.level() == 29;
        on(g, "cheat:3");
        ok &= g.mate().level == 11;
        g.setHp(1);
        on(g, "cheat:4");
        ok &= g.heroHp() == g.heroMaxHp();
        int pack = g.pack().size();
        on(g, "cheat:6");
        ok &= g.pack().size() > pack && g.cheatsOpen();
        on(g, "cheat:16");
        on(g, "cheat:18");
        ok &= g.mate().loyalty == 1000;
        on(g, "cheat:19");
        ok &= g.mate().order == 2;
        on(g, "cheat:19");
        ok &= g.mate().order == -1 && g.cheatsOpen();
        String listed = ok ? "" : "level " + g.level() + " companion " + g.mate().level + " loyalty " + g.mate().loyalty + " order " + g.mate().order;
        on(g, "cheat:11");
        boolean seen = !g.cheatsOpen() && g.inDungeon();
        g.leaveSquire();
        settleReady(g);
        on(g, "cheats");
        on(g, "cheat:5");
        seen &= g.squireAlive() && !g.cheatsOpen();
        settleReady(g);
        on(g, "cheats");
        on(g, "cheat:14");
        for (int i = 0; i < 600 && !g.ready(); i++) g.tick(16);
        int one = g.floor();
        settleReady(g);
        on(g, "cheats");
        on(g, "cheat:15");
        for (int i = 0; i < 600 && !g.ready(); i++) g.tick(16);
        check(ok && seen && one == 2 && g.floor() == 7, "the entries of the list give what they say; those that change the scene close it: "
                + listed + " seen " + seen + " floors " + one + " " + g.floor());

        // the pages: from HELP, from the companion's window, round and out again, and all of it on the page
        int pages = 0, low = 0;
        String[] tongue = {"en", "ja", "zh"};
        for (int width : new int[]{640, 936}) for (int l = 0; l < 3; l++) {
            Harness hh = new Harness(new File(args[0]));
            hh.frame = new BufferedImage(width * ZOOM, Game.H * ZOOM, BufferedImage.TYPE_INT_ARGB);
            hh.g = zoomed(hh.frame);
            Game q = codeGame(hh, 9310);
            q.setViewWidth(width);
            q.setLanguage(l);
            q.mate().b0 = 2;
            q.mate().b1 = 4;
            q.mate().b2 = 4;
            q.enterCode("PET5");
            String end = "-" + width + "-" + tongue[l] + ".png";
            hh.save(q, out, "100-screen" + end);
            on(q, "squire");
            hh.save(q, out, "100-squire" + end);
            on(q, "squire:help");
            if (q.helpPage() == 1) pages++;
            q.tap(5, 300);
            if (q.helpPage() == -1) pages++;
            menu(q, "help");
            hh.save(q, out, "100-help0" + end);
            on(q, "help:0");
            for (int page = 1; page <= 3; page++) {
                if (q.helpPage() == page) pages++;
                hh.save(q, out, "100-help" + page + end);
                low = Math.max(low, q.helpBottom());
                on(q, "help:1");
            }
            on(q, "help:0");
            on(q, "help:2");
            if (q.helpPage() == -1 && q.inDungeon()) pages++;
            on(q, "cheats");
            on(q, "cheat:16");
            hh.save(q, out, "100-cheats" + end);
        }
        check(pages == 36 && low <= 432 - 50, "HELP has three pages about the companion, and their words end above the buttons: " + pages + " of 36, down to " + low);

        // an item companion with the order "special ability" tells what a thing is within a few turns; one that supports never does
        int told = 0, kept = 0;
        for (int n = 0; n < 20; n++) {
            for (int order = 0; order <= 2; order += 2) {
                Game q = codeGame(new Harness(new File(args[0])), 9330 + n);
                q.enterCode("GOD");
                q.mate().b0 = 2;
                q.mate().b1 = 4;
                q.mate().b2 = 4;
                q.enterCode("PET3");
                q.mate().order = order;
                Item.Thing t = q.giveItem(21);
                t.known = false;
                for (int turn = 0; turn < 12 && !t.known; turn++) {
                    q.searchKey();
                    for (int i = 0; i < 400 && !q.ready(); i++) q.tick(16);
                }
                if (order == 2 && t.known) told++;
                if (order == 0 && !t.known) kept++;
            }
        }
        check(told == 20 && kept == 20, "the item companion identifies when told to use its abilities, and never while it supports: " + told + " and " + kept + " of 20");
    }

    private static String last(Game g) {
        List<String> all = g.recentMessages();
        return all.isEmpty() ? "" : all.get(all.size() - 1);
    }

    private static Game codeGame(Harness h, int seed) {
        Game g = new Game(h, seed);
        g.tap(320, 245);
        g.setLanguage(Lang.ZH);
        g.clearMonsters();
        return g;
    }

    /** The codes the original does not have: each does what it says, says so, and is harmless in the wrong place. */
    private static void ownCodeChecks(String[] args, File out) throws Exception {
        Reader h = new Reader(new File(args[0]));
        Game g = codeGame(h, 9200);
        on(g, "menu");
        h.save(g, out, "99-code-menu.png");
        g.tap(5, 300);

        // growing
        String said = code(g, h, "up");
        boolean up = g.level() == 2;
        code(g, h, "LV12");
        boolean lv = g.level() == 12 && g.exp() >= 0 && g.heroMaxHp() > 14;
        code(g, h, "LV5");
        lv &= g.level() == 12;
        code(g, h, "LV29");
        lv &= g.level() == 29;
        String top = code(g, h, "UP");
        code(g, h, "PET11");
        check(up && lv && g.level() == 29 && g.mate().level == 11, "UP, LV and PET raise the hero and the companion, never lower them, and stop at 29: "
                + up + lv + g.level() + " " + g.mate().level + said + top);

        // form and skills come as they do from fighting
        int forms = 0;
        int[][] rows = {{8, 0, 0}, {0, 8, 0}, {0, 0, 8}, {2, 4, 4}};
        for (int f = 0; f < 4; f++) {
            Game q = codeGame(new Harness(new File(args[0])), 9210 + f);
            q.mate().b0 = rows[f][0];
            q.mate().b1 = rows[f][1];
            q.mate().b2 = rows[f][2];
            q.enterCode("PET11");
            if (q.mate().form == f && Integer.bitCount(q.mate().abilities) == 5) forms++;
        }
        check(forms == 4, "PET11 gives each of the four forms its five skills: " + forms + " of 4");

        // health, the companion's return
        g.setHp(1);
        g.setCh(3);
        g.setFullness(10);
        code(g, h, "HEAL");
        boolean heal = g.heroHp() == g.heroMaxHp() && g.hunger() == 100;
        code(g, h, "REVIVE");
        boolean there = last(g).equals(Lang.CODE_LINES[21][2]);
        g.leaveSquire();
        boolean gone = !g.squireAlive();
        code(g, h, "PET12");
        gone &= last(g).equals(Lang.CODE_LINES[11][2]) && g.mate().level == 11;
        code(g, h, "REVIVE");
        h.save(g, out, "99-code-revive.png");
        settleReady(g);
        check(heal && there && gone && g.squireAlive(), "HEAL makes both well, REVIVE brings a lost companion back and nothing else: " + heal + there + gone + g.squireAlive());

        // things
        int gold = g.gold(), had = g.pack().size(), lay = g.lyingItems().size();
        code(g, h, "GOLD");
        code(g, h, "BREAD");
        code(g, h, "DROP");
        h.save(g, out, "99-code-drop.png");
        int gear = 0;
        for (int i = lay; i < g.lyingItems().size(); i++) if (g.lyingItems().get(i).kind.equipment() && !g.lyingItems().get(i).cursed) gear++;
        check(g.gold() == gold + 10000 && g.pack().size() == had + 1 && gear == 3, "GOLD, BREAD and DROP: " + (g.gold() - gold) + " gold, " + (g.pack().size() - had) + " more in the pack, " + gear + " pieces of gear on the floor");
        for (int i = 0; i < 40; i++) g.enterCode("BREAD");
        check(g.pack().size() == 24, "BREAD stops when the pack is full: " + g.pack().size());

        // the floor
        Game m = codeGame(h, 9230);
        code(m, h, "GO20");
        boolean went = m.floor() == 20;
        code(m, h, "MAP");
        int missing = 0;
        for (int x = 0; x < Dungeon.SIZE; x++) for (int y = 0; y < Dungeon.SIZE; y++) if (m.dungeon().walkable(x, y) && !m.seenAt(x, y)) missing++;
        h.save(m, out, "99-code-map.png");
        int before = m.monsters().size();
        code(m, h, "KILL");
        for (int i = 0; i < 300; i++) m.tick(16);
        check(went && missing == 0 && before > 0 && m.monsters().isEmpty() && m.level() > 1, "GO20 goes there, MAP shows every tile, KILL empties the floor and counts as a win: "
                + went + missing + " " + before + "->" + m.monsters().size() + " level " + m.level());
        code(m, h, "GEAR");
        code(m, h, "KNOW");
        code(m, h, "GO61");
        boolean bottom = m.floor() == 61;
        int kings = m.monsters().size();
        code(m, h, "GO62");
        check(bottom && m.floor() == 61 && last(m).equals(Lang.CODE_LINES[0][2]), "GO stops at the bottom, 61: " + bottom + kings);

        // the two that stay on: 400 turns among monsters and without food, over a restart, and off again
        Harness k = new Harness(new File(args[0]));
        int[] hurt = new int[2];
        boolean kept = false, off = false;
        for (int on = 0; on < 2; on++) {
            Game q = codeGame(k, 9240);
            if (on == 1) {
                code(q, k, "GOD");
                code(q, k, "FULL");
                q.save();
                q = new Game(k, 9241);
                q.setLanguage(Lang.ZH);
                q.tap(320, 278);
                q.clearMonsters();
                kept = q.codesOn() == 3;
            }
            q.setFullness(0);
            for (int d = 0; d < 8; d++) {
                int x = q.playerX() + Dungeon.DX[d], y = q.playerY() + Dungeon.DY[d];
                if (q.dungeon().walkable(x, y)) q.putMonster(5, x, y);
            }
            for (int t = 0; t < 400 && q.inDungeon(); t++) {
                q.searchKey();
                for (int i = 0; i < 300 && !q.ready(); i++) q.tick(16);
            }
            hurt[on] = q.inDungeon() && q.heroHp() > 0 && (on == 0 || q.hunger() == 100) ? 0 : 1;
            if (on == 1) {
                q.enterCode("GOD");
                q.enterCode("FULL");
                off = q.codesOn() == 0;
            }
        }
        check(hurt[0] == 1 && hurt[1] == 0 && kept && off, "GOD and FULL: starving among monsters the hero falls without them and never with them; they last over a restart and end when given again: "
                + hurt[0] + hurt[1] + kept + off);

        // before setting out, and nonsense
        Game b = new Game(new Harness(new File(args[0])), 9250);
        b.setLanguage(Lang.ZH);
        b.openPreparation();
        b.enterCode("B35");
        boolean points = b.matePoints() == 35;
        int refused = 0;
        String[] inside = {"UP", "LV9", "PET5", "GO3", "HEAL", "REVIVE", "MAP", "KNOW", "KILL", "BREAD", "GEAR", "GOLD", "DROP"};
        for (String one : inside) {
            b.enterCode(one);
            if (last(b).equals(Lang.CODE_LINES[3][2]) && b.level() == 1 && b.preparing()) refused++;
        }
        int unknown = 0;
        String[] wrong = {"", " ", "B", "B100", "B-1", "LV", "LV0", "LV1", "LV30", "LV999999999999", "GO0", "GOD1", "HEAL2", "20B", "GO 5", "XYZ", "作弊", "UP3"};
        for (String one : wrong) {
            b.enterCode("B20");
            b.enterCode(one);
            if (last(b).equals(Lang.CODE_LINES[0][2]) && b.matePoints() == 20) unknown++;
        }
        int pool = m.matePoints();
        code(m, h, "B50");
        check(points && refused == inside.length && unknown == wrong.length && m.matePoints() == pool, "B35 before setting out, the dungeon's codes refused there, nonsense told so, B refused inside: "
                + points + refused + " of " + inside.length + ", " + unknown + " of " + wrong.length);
    }

    /** The groups of checks that need nothing from each other. SHARE deals them out when they run in parts. */
    private static final int GROUPS = 57;
    private static final int[] SHARE = {2, 2, 2, 1, 4, 1, 1, 0, 3, 1, 1, 0, 4, 1, 2, 0, 0, 4, 1, 2, 3, 2, 2, 4, 3, 4, 2, 2, 1, 3, 4, 3, 0, 1, 1, 3, 4, 0, 0, 2, 3, 4, 4, 3, 3, 0, 1, 3, 2, 1, 0, 2, 1, 1, 0, 1, 0};

    private static void group(int i, String[] args, File out) throws Exception {
        long began = System.currentTimeMillis();
        switch (i) {
            case 0: routeChecks(args); break;
            case 1: mateHoldChecks(args); break;
            case 2: conditionChecks(args); break;
            case 3: rangedAdventurerChecks(args); break;
            case 4: saveKeepChecks(args); break;
            case 5: aimChecks(args); break;
            case 6: magicNameChecks(args); break;
            case 7: codeChecks(args); break;
            case 8: planChecks(args); break;
            case 9: cdChecks(args); break;
            case 10: reviewChecks(args); break;
            case 11: scrollChecks(args); break;
            case 12: staffChecks(args); break;
            case 13: potionChecks(args); break;
            case 14: trapChecks(args); break;
            case 15: dealingChecks(args); break;
            case 16: throwChecks(args); break;
            case 17: plannerChecks(args); break;
            case 18: feiChecks(args); break;
            case 19: lastReadChecks(args); break;
            case 20: talkChecks(args, out); break;
            case 21: boxChecks(args, out); break;
            case 22: sleepChecks(args); break;
            case 23: stateChecks(args); break;
            case 24: hurlChecks(args); break;
            case 25: flightChecks(args); break;
            case 26: packAndEscortChecks(args); break;
            case 27: smallNoteChecks(args); break;
            case 28: pieceAndPresentChecks(args); break;
            case 29: rescueChecks(args); break;
            case 30: baianAndMateChecks(args); break;
            case 31: itemListChecks(args, out); break;
            case 32: monsterChecks(args, out); break;
            case 33: worldChecks(args, out); break;
            case 34: gearChecks(args, out); break;
            case 35: classChecks(args, out); break;
            case 36: specialFloorChecks(args, out); break;
            case 37: companionChecks(args, out); break;
            case 38: companionTurnChecks(args, out); break;
            case 39: adventurerChecks(args, out); break;
            case 40: leftoverChecks(args, out); break;
            case 41: reachChecks(args, out); break;
            case 42: spellPersonChecks(args); break;
            case 43: arrivalChecks(args); break;
            case 44: foodChecks(args); break;
            case 45: wordingChecks(args, out); break;
            case 46: holyLightChecks(args, out); break;
            case 47: stickChecks(args, out); break;
            case 48: aimStickChecks(args, out); break;
            case 49: partnerFoeChecks(args, out); break;
            case 50: causeFirstChecks(args, out); break;
            case 51: walkAloneChecks(args); findHeroChecks(args); break;
            case 52: stateLooksChecks(args, out); break;
            case 53: newFloorChecks(args); keepChecks(args); break;
            case 54: stockInfoChecks(args, out); noviceAgainChecks(args, out); break;
            case 55: ownCodeChecks(args, out); break;
            case 56: cheatListChecks(args, out); break;
            default: break;
        }
        if (System.getenv("HARNESS_TIMES") != null) System.out.println("TIME  group " + i + " " + (System.currentTimeMillis() - began) + " ms");
    }

    /** The language a player finds the game in. */
    private static int opensIn;

    public static void main(String[] args) throws Exception {
        opensIn = Game.openingLanguage;
        // most checks read English lines
        Game.openingLanguage = Lang.EN;
        // checks of other things do not stop for a box that only says something; the box checks turn this off
        Game.boxesCloseThemselves = true;
        // most checks walk down many floors: answer the stairs question for them
        Game.askAtStairs = false;
        // and start from NEW GAME at once; the preparation screen has its own checks
        Game.quickStart = true;
        System.setProperty("java.awt.headless", "true");
        File out = new File(args[1]);
        out.mkdirs();
        if (args.length > 2 && !args[2].equals("0")) {
            // one part of the groups and nothing else: "2/4" is every group whose turn it is for the second of four
            boolean single = args[2].startsWith("g");
            int part = Integer.parseInt(single ? args[2].substring(1) : args[2].substring(0, args[2].indexOf('/')));
            int of = single ? 1 : Integer.parseInt(args[2].substring(args[2].indexOf('/') + 1));
            // ("g41" instead runs that one group)
            if (args[2].startsWith("g")) group(part, args, out);
            else for (int i = 0; i < GROUPS; i++) if (SHARE[i] % of == part - 1) group(i, args, out);
            System.out.println(failures == 0 ? "PART PASSED" : failures + " FAILED");
            if (failures > 0) System.exit(1);
            return;
        }
        Harness h = new Harness(new File(args[0]));

        Game game = new Game(h, 1);
        check("audio/eb01.mid".equals(h.music), "title music starts");
        h.save(game, out, "1-title.png");

        on(game, "title2");
        on(game, "lang2");
        h.save(game, out, "98-options-zh.png");
        boolean shown = game.language() == 2;
        on(game, "cancel");
        shown &= game.language() == 0 && new Game(h, 1).language() == 0;
        on(game, "title2");
        on(game, "lang1");
        h.save(game, out, "98-options-ja.png");
        on(game, "ok");
        check(shown && game.language() == 1 && !game.optionsOpen() && new Game(h, 1).language() == 1,
                "the language is chosen in the options, shown at once, put back by Cancel, and kept by OK for the next start");
        h.save(game, out, "98-title-ja.png");
        game.tap(320, 280);
        h.save(game, out, "2-title-no-save.png");
        game.tap(320, 245);
        check(game.inDungeon(), "NEW GAME enters the dungeon");
        game.clearMonsters();   // the movement checks below want an empty floor
        check("audio/eb02.mid".equals(h.music), "dungeon music starts");
        h.save(game, out, "4-dungeon-start.png");

        // walk two tiles by tapping there, in whichever direction is open from the start
        int sx = game.playerX(), sy = game.playerY();
        int way = twoOpenSteps(game.dungeon(), sx, sy);
        int ddx = Dungeon.DX[way], ddy = Dungeon.DY[way];
        game.tap(Game.W / 2 + 2 * (ddx - ddy) * 32, Game.H / 2 + 20 + 2 * (ddx + ddy) * 16);
        for (int i = 0; i < 8; i++) game.tick(16);
        h.save(game, out, "5-walking.png");
        for (int i = 0; i < 120; i++) game.tick(16);
        check(way >= 0 && game.playerX() == sx + 2 * ddx && game.playerY() == sy + 2 * ddy,
                "tapping two tiles away walks there: " + sx + "," + sy + " -> " + game.playerX() + "," + game.playerY());
        h.save(game, out, "6-arrived.png");

        // walk to the exit and check the floor changes
        Dungeon probe = game.dungeon();
        check(!probe.path(probe.startX, probe.startY, probe.exitX, probe.exitY).isEmpty(), "exit is reachable on floor 1");
        game.walkTo(probe.exitX, probe.exitY);
        boolean changed = false;
        for (int i = 0; i < 4000 && !changed; i++) {
            game.tick(16);
            if (i == 60) h.save(game, out, "7-toward-exit.png");
            changed = game.floor() == 2 && game.playerX() == game.dungeon().startX && game.playerY() == game.dungeon().startY;
        }
        check(changed, "stepping on the exit starts floor 2");
        h.save(game, out, "8-floor-2.png");

        game.touchDown(game.spot("padsearch")[0], game.spot("padsearch")[1]);
        game.touchUp();
        h.save(game, out, "9-search-message.png");
        menu(game, "leave");
        check(!game.inDungeon(), "Menu returns to the title");
        on(game, "title3");
        check(h.quit, "QUIT asks the platform to quit");

        // direction pad: the original's star in the bottom-left corner
        Harness ph = new Harness(new File(args[0]));
        Game pg = new Game(ph, 1);
        pg.tap(320, 245);
        pg.setStickAims(false);   // the stick that walks; the other is looked at in aimStickChecks
        pg.clearMonsters();
        int bx = pg.playerX(), by = pg.playerY();
        int pway = twoOpenSteps(pg.dungeon(), bx, by);
        pg.touchDown(pg.spot("pad" + pway)[0], pg.spot("pad" + pway)[1]);   // the pad's gem for that direction
        check(pg.playerX() == bx && pg.playerY() == by, "pad: touching the pad is not treated as a tap on the map");
        for (int i = 0; i < 31; i++) pg.tick(16);             // about 500 ms: two steps done, third under way
        check(pg.playerX() == bx + 2 * Dungeon.DX[pway] && pg.playerY() == by + 2 * Dungeon.DY[pway],
                "pad: holding a direction walks that way: " + bx + "," + by + " -> " + pg.playerX() + "," + pg.playerY());
        ph.save(pg, out, "12-pad-held.png");
        int other = (pway + 2) % 8;
        pg.touchMove(pg.spot("pad" + other)[0], pg.spot("pad" + other)[1]);   // slide to another gem
        pg.touchUp();
        for (int i = 0; i < 60; i++) pg.tick(16);
        int rx = pg.playerX(), ry = pg.playerY();
        for (int i = 0; i < 60; i++) pg.tick(16);
        check(pg.playerX() == rx && pg.playerY() == ry, "pad: releasing stops the hero after the current step");
        // keyboard-style: press a direction briefly, in whichever way is open here
        int open = -1;
        for (int d = 0; d < 8 && open < 0; d++) if (probe.canStep(rx, ry, d)) open = d;
        pg.setPad(open);
        for (int i = 0; i < 8; i++) pg.tick(16);
        pg.setPad(-1);
        for (int i = 0; i < 60; i++) pg.tick(16);
        check(open >= 0 && pg.playerX() == rx + Dungeon.DX[open] && pg.playerY() == ry + Dungeon.DY[open],
                "pad: a short key press walks exactly one tile (direction " + open + "): "
                        + rx + "," + ry + " -> " + pg.playerX() + "," + pg.playerY());
        // pressing into a wall slides the hero along it, never into it (0x4074c7)
        int blocked = -1;
        for (int d = 0; d < 8 && blocked < 0; d++) if (!probe.canStep(pg.playerX(), pg.playerY(), d)) blocked = d;
        if (blocked >= 0) {
            int qx = pg.playerX(), qy = pg.playerY();
            pg.setPad(blocked);
            for (int i = 0; i < 40; i++) pg.tick(16);
            pg.setPad(-1);
            for (int i = 0; i < 40; i++) pg.tick(16);
            check(pg.dungeon().walkable(pg.playerX(), pg.playerY()) && (pg.playerX() != qx + Dungeon.DX[blocked] || pg.playerY() != qy + Dungeon.DY[blocked]),
                    "pad: pressing into a wall slides along it and never into it");
        }

        // a wide phone screen: 936 units across instead of 640
        int wide = 936;
        Harness w = new Harness(new File(args[0]));
        w.frame = new BufferedImage(wide, Game.H, BufferedImage.TYPE_INT_ARGB);
        w.g = w.frame.createGraphics();
        Game wideGame = new Game(w, 1);
        wideGame.setViewWidth(wide);
        w.save(wideGame, out, "10-wide-title.png");
        wideGame.tap((wide - Game.W) / 2 + 320, 245);
        check(wideGame.inDungeon(), "wide screen: NEW GAME is hit at its shifted position");
        wideGame.clearMonsters();
        int wx = wideGame.playerX(), wy = wideGame.playerY();
        wideGame.tap(wide / 2 + 64, Game.H / 2 + 20);
        for (int i = 0; i < 120; i++) wideGame.tick(16);
        check(wideGame.playerX() == wx + 1 && wideGame.playerY() == wy - 1,
                "wide screen: tap one tile to the right walks there: " + wx + "," + wy + " -> "
                        + wideGame.playerX() + "," + wideGame.playerY());
        w.save(wideGame, out, "11-wide-dungeon.png");
        menu(wideGame, "leave");
        check(!wideGame.inDungeon(), "wide screen: Menu button works");

        // items: rolled as the original does, picked up by walking over them
        Harness ih = new Harness(new File(args[0]));
        Game ig = new Game(ih, 3);
        ig.tap(320, 245);
        ig.clearMonsters();
        int placed = ig.itemPositions().size();
        check(placed >= 4 && placed <= 6, "floor 1 starts with 4 to 6 items: " + placed);
        // the stairs ask, so a route across them does not take the hero off the floor; newcomers are cleared away
        Game.askAtStairs = true;
        for (int n = 0; n < 20 && !ig.itemPositions().isEmpty(); n++) {
            int[] next = ig.itemPositions().get(0);
            int left = ig.itemPositions().size();
            ig.walkTo(next[0], next[1]);
            for (int i = 0; i < 9000 && ig.itemPositions().size() == left; i++) {
                ig.tick(16);
                if (i % 100 == 0) ig.clearMonsters();
                if (ig.asking()) {
                    on(ig, "no");
                    ig.walkTo(next[0], next[1]);
                }
            }
            for (int i = 0; i < 200; i++) ig.tick(16);
        }
        Game.askAtStairs = false;
        check(ig.itemPositions().isEmpty(), "every item on the floor can be reached and picked up");
        check(ig.pack().size() + (ig.gold() > 0 ? 1 : 0) >= 1, "what was picked up is in the pack or the purse: "
                + ig.pack().size() + " items, " + ig.gold() + " gold");
        ig.giveItem(9);
        ig.giveItem(68);
        ig.giveItem(130);
        ih.save(ig, out, "16-items-picked-up.png");
        on(ig, "item");
        check(!ig.inDungeon(), "the ITEM button opens the inventory");
        ih.save(ig, out, "17-inventory.png");
        ig.tap(5, 200);
        check(ig.inDungeon(), "tapping outside the list closes the inventory");

        // using items
        Harness uh = new Harness(new File(args[0]));
        Game ug = new Game(uh, 8);
        ug.tap(320, 245);
        ug.clearMonsters();
        Item.Thing sword = ug.giveItem(9), shieldItem = ug.giveItem(43), twoHander = ug.giveItem(10);
        ug.useItem(ug.pack().indexOf(sword));
        for (int i = 0; i < 40; i++) ug.tick(16);
        check(ug.weapon() == sword, "a sword is equipped by using it");
        ug.useItem(ug.pack().indexOf(shieldItem));
        for (int i = 0; i < 40; i++) ug.tick(16);
        check(ug.shield() == shieldItem, "a shield is equipped by using it");
        ug.useItem(ug.pack().indexOf(twoHander));
        for (int i = 0; i < 40; i++) ug.tick(16);
        check(ug.weapon() == twoHander && ug.shield() == null, "a two-handed sword takes the shield off");
        twoHander.cursed = true;
        ug.useItem(ug.pack().indexOf(twoHander));
        for (int i = 0; i < 40; i++) ug.tick(16);
        check(ug.weapon() == twoHander, "a cursed weapon cannot be taken off");
        check(uh.sounds.contains("se28"), "the curse sound plays");
        Item.Thing potion = ug.giveItem(68);
        String lookName = ug.nameOf(potion);
        ug.useItem(ug.pack().indexOf(potion));
        for (int i = 0; i < 40; i++) ug.tick(16);
        Item.Thing again = ug.giveItem(68);
        check(!lookName.equals("Healing Potion") && ug.nameOf(again).equals("Healing Potion"),
                "a potion is known by its look until one is drunk: \"" + lookName + "\" then \"" + ug.nameOf(again) + "\"");
        int packBefore = ug.pack().size();
        Item.Thing bread = ug.giveItem(130);
        ug.useItem(ug.pack().indexOf(bread));
        for (int i = 0; i < 40; i++) ug.tick(16);
        check(ug.pack().size() == packBefore && ug.hunger() == 100, "bread is eaten and used up");

        // scrolls, staffs, rings and chests
        Harness sh2 = new Harness(new File(args[0]));
        Game sg2 = new Game(sh2, 21);
        sg2.tap(320, 245);
        sg2.clearMonsters();   // these checks are about the items alone
        Item.Thing blade = sg2.giveItem(9);
        sg2.useItem(sg2.pack().indexOf(blade));
        for (int i = 0; i < 40; i++) sg2.tick(16);
        Item.Thing sharpen = sg2.giveItem(99);
        String scrollLook = sg2.nameOf(sharpen);
        sg2.useItem(sg2.pack().indexOf(sharpen));
        for (int i = 0; i < 40; i++) sg2.tick(16);
        check(blade.plus == 1 && !sg2.pack().contains(sharpen), "the sharpness scroll adds 1 to the weapon and is used up");
        check(!scrollLook.equals("Sharpness Scroll") && sg2.nameOf(sg2.giveItem(99)).equals("Sharpness Scroll"),
                "a scroll goes by a made-up name until one is read: \"" + scrollLook + "\"");
        blade.cursed = true;
        Item.Thing bless = sg2.giveItem(105);
        sg2.useItem(sg2.pack().indexOf(bless));
        for (int i = 0; i < 40; i++) sg2.tick(16);
        check(!blade.cursed, "the blessing scroll lifts a curse");
        int tx = sg2.playerX(), ty = sg2.playerY(), moved = 0;
        for (int n = 0; n < 5; n++) {
            Item.Thing port = sg2.giveItem(102);
            settle(sg2);
            sg2.useItem(sg2.pack().indexOf(port));
            for (int i = 0; i < 40; i++) sg2.tick(16);
            if (sg2.playerX() != tx || sg2.playerY() != ty) moved++;
            tx = sg2.playerX();
            ty = sg2.playerY();
        }
        check(moved >= 4, "the teleport scroll moves the hero: " + moved + " of 5 times");
        Item.Thing power = sg2.giveItem(53);
        power.plus = 2;
        sg2.useItem(sg2.pack().indexOf(power));
        for (int i = 0; i < 40; i++) sg2.tick(16);
        check(sg2.ring1() == power, "a ring goes on by using it");
        Item.Thing second = sg2.giveItem(60), third = sg2.giveItem(51);
        sg2.useItem(sg2.pack().indexOf(second));
        for (int i = 0; i < 40; i++) sg2.tick(16);
        sg2.useItem(sg2.pack().indexOf(third));
        for (int i = 0; i < 40; i++) sg2.tick(16);
        check(sg2.ring2() == second && sg2.ring1() == third, "two rings can be worn; a third replaces the first");
        // a staff of death on a floor with monsters
        int deaths2 = 0, charged = 0;
        for (long seed = 30; seed < 36; seed++) {
            Harness wh = new Harness(new File(args[0]));
            Game wg = new Game(wh, seed);
            wg.tap(320, 245);
            Item.Thing staff = wg.giveItem(96);
            staff.charges = 2;
            // bring a monster into sight, then wave
            Monster target = null;
            for (int round = 0; round < 200 && wg.inDungeon() && target == null; round++) {
                for (Monster m : wg.monsters()) {
                    if (Math.max(Math.abs(m.x - wg.playerX()), Math.abs(m.y - wg.playerY())) <= 6) target = m;
                }
                if (target == null && !wg.monsters().isEmpty()) {
                    Monster far = wg.monsters().get(0);
                    wg.walkTo(far.x, far.y);
                    for (int i = 0; i < 25; i++) wg.tick(16);
                }
            }
            if (target == null || !wg.inDungeon()) continue;
            int alive = wg.monsters().size();
            wg.useItem(wg.pack().indexOf(staff));
            if (!wg.aiming()) continue;
            wg.target(target.x, target.y);
            // the cast, the bolt's flight and its burst play out before the monster falls
            for (int i = 0; i < 240; i++) wg.tick(16);
            if (staff.charges == 1) charged++;
            if (wg.monsters().size() < alive) deaths2++;
        }
        check(deaths2 >= 3 && deaths2 == charged, "the death wand kills the monster it is aimed at and spends a charge: "
                + deaths2 + " kills, " + charged + " charges spent");
        // chests
        Harness ch2 = new Harness(new File(args[0]));
        Game cg2 = new Game(ch2, 40);
        cg2.tap(320, 245);
        cg2.clearMonsters();
        int packWas = cg2.pack().size(), goldWas = cg2.gold();
        cg2.dropNearHero(135);
        cg2.dropNearHero(136);
        for (int n = 0; n < 4 && !cg2.itemPositions().isEmpty(); n++) {
            int[] spot = null;
            for (int[] at : cg2.itemPositions()) {
                if (Math.max(Math.abs(at[0] - cg2.playerX()), Math.abs(at[1] - cg2.playerY())) <= 2) spot = at;
            }
            if (spot == null) break;
            cg2.walkTo(spot[0], spot[1]);
            for (int i = 0; i < 300; i++) cg2.tick(16);
        }
        check(cg2.pack().size() >= packWas + 1 && cg2.pack().size() <= packWas + 3 + 2 && cg2.gold() > goldWas,
                "a large chest gives items and a small chest gives gold: +" + (cg2.pack().size() - packWas) + " items, +"
                        + (cg2.gold() - goldWas) + " gold");

        // the item roller against the original's rules, over many rolls
        Item.Table table = new Item.Table(uh);
        java.util.Random dice = new java.util.Random(11);
        int[] byCategory = new int[12];
        int never = 0, tooStrong = 0;
        for (int i = 0; i < 20000; i++) {
            Item.Thing t = table.roll(dice, 1, 9);
            int id = t.kind.id;
            byCategory[t.kind.category]++;
            if (id == 82 || id == 132 || (id >= 23 && id <= 25) || (id >= 40 && id <= 42) || (id >= 46 && id <= 48)
                    || id == 2 || id == 3 || id == 4 || id == 7 || id == 8) never++;
            if (t.kind.category == Item.WEAPON && t.kind.atk > 5) tooStrong++;
        }
        check(never == 0, "the roller never makes the kinds the original never rolls");
        // the odds worked out from the original's code, in tenths of a percent
        int[][] odds = {{Item.GOLD, 191}, {Item.SCROLL, 187}, {Item.POTION, 128}, {Item.ARMOUR, 117}, {Item.WEAPON, 94},
                {Item.FOOD, 74}, {Item.CHEST, 67}, {Item.STAFF, 60}, {Item.RING, 59}, {Item.SHIELD, 23}};
        String shares = "";
        int offOdds = 0;
        for (int[] o : odds) {
            int tenths = byCategory[o[0]] * 1000 / 20000;
            if (Math.abs(tenths - o[1]) > 15) offOdds++;
            shares += (shares.isEmpty() ? "" : ", ") + tenths / 10 + "." + tenths % 10 + "%";
        }
        check(offOdds == 0, "each category comes up as often as in the original (within 1.5 points): " + shares);
        check(tooStrong * 20 < byCategory[Item.WEAPON], "strong weapons are rare on floor 1: " + tooStrong + " of "
                + byCategory[Item.WEAPON]);

        // the companion
        Harness qh = new Harness(new File(args[0]));
        Game qg = new Game(qh, 4);
        qg.tap(320, 245);
        qg.clearMonsters();
        Monster sq = qg.squire();
        check(sq != null && Math.max(Math.abs(sq.x - qg.playerX()), Math.abs(sq.y - qg.playerY())) == 1,
                "the companion starts next to the hero");
        Dungeon qd = qg.dungeon();
        // walk part of the way to the exit, then stand still
        qg.walkTo(qd.exitX, qd.exitY);
        int farthest = 0;
        for (int i = 0; i < 300; i++) {
            qg.tick(16);
            Monster s2 = qg.squire();
            if (s2 == null) break;
            farthest = Math.max(farthest, Math.max(Math.abs(s2.x - qg.playerX()), Math.abs(s2.y - qg.playerY())));
            if (i == 200) qh.save(qg, out, "18-companion.png");
        }
        check(farthest <= 3, "the companion keeps up with the hero: farthest " + farthest + " tiles");
        qg.walkTo(qg.playerX(), qg.playerY());
        qg.setPad(-1);
        for (int i = 0; i < 2000 && qg.floor() == 1; i++) qg.tick(16);
        Monster s3 = qg.squire();
        check(s3 == null || s3.x != qg.playerX() || s3.y != qg.playerY() || qg.floor() != 1,
                "the companion is not left standing on the hero's tile");

        // levels, hunger and saving
        Harness vh = new Harness(new File(args[0]));
        Game vg = new Game(vh, 5);
        vg.tap(320, 245);
        check(vh.saved != null && vh.saved.startsWith("v10|1,14,14,1,0,1000,100,0,0,0,9,"), "a new game is saved at once: " + vh.saved);
        int startLevel = vg.level();
        for (int round = 0; round < 3000 && vg.inDungeon() && vg.level() == startLevel; round++) {
            Monster near = null;
            for (Monster m : vg.monsters()) {
                int d = Math.max(Math.abs(m.x - vg.playerX()), Math.abs(m.y - vg.playerY()));
                if (near == null || d < Math.max(Math.abs(near.x - vg.playerX()), Math.abs(near.y - vg.playerY()))) near = m;
            }
            if (near == null) break;
            vg.walkTo(near.x, near.y);
            for (int i = 0; i < 25; i++) vg.tick(16);
        }
        check(!vg.inDungeon() || vg.exp() > 0, "defeating monsters gives experience: " + vg.exp());
        // hunger: walk back and forth for many turns on an empty floor
        Harness hh = new Harness(new File(args[0]));
        Game hg = new Game(hh, 6);
        hg.tap(320, 245);
        hg.clearMonsters();
        for (int i = 0; i < 400 && hg.inDungeon(); i++) {
            hg.setPad(i % 2 == 0 ? 4 : 0);
            for (int t = 0; t < 16; t++) hg.tick(16);
        }
        hg.setPad(-1);
        check(hg.hunger() < 100, "hunger falls as turns pass: " + hg.hunger() + "%");
        // save, then continue in a fresh game
        // let any fight under way finish, so the hero is free to change weapons
        hg.clearMonsters();
        for (int i = 0; i < 80; i++) hg.tick(16);
        Item.Thing carried = hg.giveItem(9);
        hg.useItem(hg.pack().indexOf(carried));
        for (int i = 0; i < 40; i++) hg.tick(16);
        menu(hg, "leave");
        String kept = hh.saved;
        check(kept != null, "leaving through Menu saves the game");
        Harness lh = new Harness(new File(args[0]));
        lh.saved = kept;
        Game lg = new Game(lh, 9);
        lg.tap(320, 280);
        check(lg.inDungeon() && lg.hunger() == hg.hunger() && lg.heroHp() == hg.heroHp() && lg.floor() == hg.floor(),
                "CONTINUE restores the saved hero: hunger " + lg.hunger() + "%, HP " + lg.heroHp() + ", floor " + lg.floor());
        check(lg.pack().size() == hg.pack().size() && lg.weapon() != null && lg.weapon().kind.id == 9,
                "CONTINUE restores the pack and what is equipped: " + lg.pack().size() + " items of " + hg.pack().size()
                        + ", weapon " + (lg.weapon() == null ? "none" : String.valueOf(lg.weapon().kind.id)) + " / " + (hg.weapon() == null ? "none" : String.valueOf(hg.weapon().kind.id)));
        Harness nh = new Harness(new File(args[0]));
        Game ng = new Game(nh, 9);
        ng.tap(320, 280);
        check(!ng.inDungeon(), "CONTINUE with no save stays on the title");

        // the floor generator, over many floors: the stairs can always be reached,
        // and the walkable area is one connected piece
        int unreachable = 0, split = 0, minOpen = 9999, maxOpen = 0;
        for (long seed = 1; seed <= 500; seed++) {
            Dungeon d = new Dungeon(seed);
            if (d.path(d.startX, d.startY, d.exitX, d.exitY).isEmpty()) unreachable++;
            int tiles = 0, reached = 0;
            boolean[][] seen = new boolean[Dungeon.SIZE][Dungeon.SIZE];
            java.util.ArrayDeque<int[]> todo = new java.util.ArrayDeque<>();
            todo.add(new int[]{d.startX, d.startY});
            seen[d.startX][d.startY] = true;
            while (!todo.isEmpty()) {
                int[] c = todo.poll();
                reached++;
                for (int k = 1; k < 8; k += 2) {
                    int nx = c[0] + Dungeon.DX[k], ny = c[1] + Dungeon.DY[k];
                    if (d.walkable(nx, ny) && !seen[nx][ny]) {
                        seen[nx][ny] = true;
                        todo.add(new int[]{nx, ny});
                    }
                }
            }
            for (int x = 0; x < Dungeon.SIZE; x++)
                for (int y = 0; y < Dungeon.SIZE; y++) if (d.walkable(x, y)) tiles++;
            if (reached != tiles) split++;
            minOpen = Math.min(minOpen, tiles);
            maxOpen = Math.max(maxOpen, tiles);
        }
        check(unreachable == 0, "floor generator: the stairs are reachable on all 500 floors (" + unreachable + " failed)");
        check(split == 0, "floor generator: every floor is one connected piece (" + split + " were split), "
                + minOpen + " to " + maxOpen + " walkable tiles");
        layoutChecks();
        // every group of checks that stands on its own; run in parts, the parts share them out (see build.sh)
        if (args.length < 3) for (int i = 0; i < GROUPS; i++) group(i, args, out);
        {
            // Search (0x432370): a feeling for an unseen monster in reach, never for one who senses the floor's
            // monsters already (0x432591); a monster that can be seen gives none
            int felt = 0, feltSensing = 0, feltSeen = 0;
            for (int who = 0; who < 3; who++) {
                Harness sh = new Harness(new File(args[0]));
                Game sg = new Game(sh, 70 + who);
                sg.tap(320, 245);
                sg.clearMonsters();
                sg.setSenseMonsters(who == 1);
                Monster beside = sg.putMonster(who == 2 ? 5 : 15, sg.playerX() + 1, sg.playerY());
                for (int n = 0; n < 40 && sg.inDungeon(); n++) {
                    beside.asleep = true;
                    sg.setHp(sg.heroMaxHp());
                    sg.search();
                    settleReady(sg);
                    if (sg.lastMessage().contains("nearby")) {
                        if (who == 0) felt++;
                        else if (who == 1) feltSensing++;
                        else feltSeen++;
                    }
                }
            }
            check(felt >= 2 && felt < 40 && feltSensing == 0 && feltSeen == 0, "Search feels an unseen monster beside the hero some of the time (" + felt
                    + " of 40), never when the floor's monsters are sensed (" + feltSensing + ") and never a monster in plain sight (" + feltSeen + ")");
        }
        {
            // the hunger warning last said is not in the save (0x48a468 lies outside the blocks written at 0x4111a1):
            // said once while the game runs, and once more after CONTINUE in a fresh program
            String hungry = Lang.get(0, Lang.HUNGRY);
            Harness wh = new Harness(new File(args[0]));
            Game wg = new Game(wh, 77);
            wg.tap(320, 245);
            wg.clearMonsters();
            wg.setFullness(305);
            wg.search();
            settleReady(wg);
            boolean saidOnce = heard(wg, hungry) && wg.hungerWarned() == 1;
            int lines = 0;
            wg.search();
            settleReady(wg);
            for (String line : wg.recentMessages()) if (line.contains(hungry)) lines++;
            wg.setFullness(305);
            menu(wg, "leave");
            Harness ch = new Harness(new File(args[0]));
            ch.saved = wh.saved;
            Game cg = new Game(ch, 78);
            cg.tap(320, 280);
            boolean forgotten = cg.inDungeon() && cg.hungerWarned() == 0 && !heard(cg, hungry);
            cg.clearMonsters();
            cg.search();
            settleReady(cg);
            check(saidOnce && lines == 1 && forgotten && heard(cg, hungry) && cg.hungerWarned() == 1,
                    "the hunger warning is said once, and once more after CONTINUE: said " + saidOnce + ", lines before saving " + lines
                            + ", forgotten on loading " + forgotten + ", said again " + heard(cg, hungry));
        }
        {
            // a staff waved: the cast on the hero, the ball of light, the burst; the others wait for it (0x44e840)
            int waves = 0, three = 0, waited = 0, done = 0;
            for (long seed = 9700; seed < 9712; seed++) {
                Harness sh = new Harness(new File(args[0]));
                Game g = new Game(sh, seed);
                g.tap(320, 245);
                g.clearMonsters();
                settleReady(g);
                Monster m = setTarget(g, 18, 3);
                if (m == null) continue;
                m.maxHp = m.hp = 500;
                Item.Thing staff = g.giveItem(87);
                staff.charges = 5;
                g.useItem(g.pack().indexOf(staff));
                if (!g.aiming()) continue;
                g.target(m.x, m.y);
                waves++;
                if (g.shotsInAir() == 3) three++;
                if (!g.ready() && m.asleep) waited++;
                if (seed == 9700) {
                    for (int i = 0; i < 12; i++) g.tick(16);
                    sh.save(g, new File(args[1]), "52-staff-cast.png");
                    for (int i = 0; i < 22; i++) g.tick(16);
                    sh.save(g, new File(args[1]), "53-staff-ball.png");
                    for (int i = 0; i < 16; i++) g.tick(16);
                    sh.save(g, new File(args[1]), "54-staff-burst.png");
                }
                for (int i = 0; i < 240; i++) g.tick(16);
                if (g.ready() && m.hp < 500 && staff.charges == 4) done++;
            }
            check(waves >= 5 && three == waves && waited == waves && done == waves, "a waved staff shows its cast, its ball of light and its burst, and the turn waits for them: "
                    + three + " of " + waves + " shown, " + done + " played out");

            // a staff thrown onto a monster bursts where it lands, before anything else
            int tossed = 0, burst = 0;
            for (long seed = 9712; seed < 9722; seed++) {
                Game g = plain(args, seed);
                Monster m = setTarget(g, 18, 2);
                if (m == null) continue;
                m.maxHp = m.hp = 500;
                g.throwItem(g.pack().indexOf(g.giveItem(87)));
                tossed++;
                if (g.shotsInAir() == 2 && g.thingInFlight()) burst++;
            }
            check(tossed >= 5 && burst == tossed, "a staff thrown onto a monster flies and then bursts there: " + burst + " of " + tossed);

            // a thing thrown to the companion is seen to fly to it, and is taken
            int fed = 0, seen = 0;
            for (long seed = 9722; seed < 9740 && fed < 6; seed++) {
                Game g = plain(args, seed);
                if (g.squire() == null) continue;
                Monster friend = g.squire();
                int dir = -1;
                for (int d = 0; d < 8; d++) {
                    for (int k = 1; k <= 3; k++) {
                        if (g.playerX() + k * Dungeon.DX[d] == friend.x && g.playerY() + k * Dungeon.DY[d] == friend.y) dir = d;
                    }
                }
                if (dir < 0) continue;
                g.face(dir);
                Item.Thing herb = g.giveItem(Item.FIRST_POTION + 11);
                int was = g.pack().size();
                g.throwItem(g.pack().indexOf(herb));
                if (g.pack().size() != was - 1) continue;
                fed++;
                if (g.shotsInAir() == 1) seen++;
            }
            check(fed >= 3 && seen == fed, "a thing thrown to the companion is seen to fly to it and is taken: " + seen + " of " + fed);

            // the companion's panel marks
            Game pm = plain(args, 9740);
            pm.setMateState(Companion.UNSEEN, 9);
            String hide = pm.companionMark();
            pm.setMateState(Companion.FAST, 9);
            String fast = pm.companionMark();
            Game pt = plain(args, 9741);
            pt.setMateState(Companion.TIRELESS, 9);
            check(hide.equals("HIDE") && fast.equals("FAST") && pt.companionMark().equals("FRESH"), "the companion's panel marks: " + hide + ", " + fast + ", " + pt.companionMark());
        }
        {
            // a picture of a thrown thing in the air, for the eye
            Harness fh = new Harness(new File(args[0]));
            Game fg = new Game(fh, 9600);
            fg.tap(320, 245);
            fg.clearMonsters();
            Monster far = setTarget(fg, 18, 4);
            if (far != null) {
                fg.clearMonsters();
                fg.throwItem(fg.pack().indexOf(fg.giveItem(9)));
                for (int i = 0; i < 12; i++) fg.tick(16);
                fh.save(fg, new File(args[1]), "51-thrown.png");
            }
        }
        if (args.length > 2) {
            Dungeon d = new Dungeon(Long.parseLong(args[2]), args.length > 3 ? Integer.parseInt(args[3]) : Dungeon.NORMAL);
            String glyph = " ....]_7J^[/cL\\fq";
            for (int y = 0; y < Dungeon.SIZE; y++) {
                StringBuilder row = new StringBuilder();
                for (int x = 0; x < Dungeon.SIZE; x++) {
                    int t = d.tile[x][y];
                    char ch = t < glyph.length() ? glyph.charAt(t) : '#';
                    if (x == d.startX && y == d.startY) ch = '@';
                    else if (x == d.exitX && y == d.exitY) ch = '>';
                    else if (d.decor[x][y] != 0) ch = d.decor[x][y] >= 0x46 ? 'o' : '*';
                    row.append(ch);
                }
                System.out.println(row);
            }
        }


        // ----- the full monster table, spawn rules, tile sets and the hero's real numbers -----
        Harness mh = new Harness(new File(args[0]));
        Game mg = new Game(mh, 21);
        Monster.Table kindTable = new Monster.Table(mh);
        int withArt = 0;
        for (int id = 0; id < 44; id++) {
            Monster.Kind k = kindTable.kinds.get(id);
            if (k != null && k.sheet.count() >= 256 && k.hp > 0 && !k.name[local.elderblaze.core.Lang.EN].isEmpty() && !k.name[local.elderblaze.core.Lang.ZH].isEmpty()) withArt++;
        }
        check(withArt == 44, "all 44 monsters have a name, numbers and a full sprite sheet: " + withArt);
        Monster.Kind bat = kindTable.kinds.get(1), king = kindTable.kinds.get(43);
        check(bat.hp == 10 && bat.atk == 11 && bat.def == 4 && bat.eva == 40 && bat.hit == 130 && bat.exp == 2,
                "the bat has the exe's numbers (HP 10, ATK 11, DEF 4, evasion 40, hit 130, EXP 2)");
        check(king.hp == 225 && king.atk == 118 && king.exp == 20000 && king.name[local.elderblaze.core.Lang.EN].equals("King Dragon"),
                "the King Dragon has the exe's numbers (HP 225, ATK 118, EXP 20000)");
        check(java.util.Arrays.equals(kindTable.candidates(1), new int[]{1, 18, 7})
                        && java.util.Arrays.equals(kindTable.candidates(3), new int[]{1, 18, 7, 32, 14})
                        && java.util.Arrays.equals(kindTable.candidates(31), kindTable.candidates(1)),
                "floors draw from the exe's lists, repeating after floor 30");
        java.util.Set<Integer> everSeen = new java.util.HashSet<>();
        int badPick = 0;
        java.util.Random pr = new java.util.Random(4);
        for (int f = 1; f <= 30; f++) {
            java.util.Set<Integer> allowed = new java.util.HashSet<>();
            for (int id : kindTable.candidates(f)) allowed.add(id);
            for (int n = 0; n < 200; n++) {
                List<Monster.Kind> got = kindTable.pickForFloor(pr, f);
                int places = 0;
                for (Monster.Kind k : got) {
                    everSeen.add(k.number);
                    if (!allowed.contains(k.number)) badPick++;
                    places += k.number == 8 ? 2 : k.number == 3 || k.number == 0x26 ? 3 : 1;
                }
                // five places, and the last kind taken may be a big one
                if (got.isEmpty() || places > 7 || got.size() > 5) badPick++;
            }
        }
        check(badPick == 0, "a floor's kinds always come from its own list and fit the five places");
        check(everSeen.size() == 43 && !everSeen.contains(43), "across 30 floors every monster but the King Dragon turns up: " + everSeen.size());
        String[][] wantSets = {{"1", "BGA0"}, {"2", "BGA0"}, {"3", "BGA2"}, {"5", "BGA1"}, {"6", "BGB0"}, {"10", "BGB2"},
                {"11", "BGC1"}, {"13", "BGC0"}, {"16", "BGD0"}, {"21", "BGE1"}, {"25", "BGE0"}, {"26", "BGF0"}, {"30", "BGF2"}, {"31", "BGA0"}};
        int wrongSet = 0;
        for (String[] want : wantSets) if (!Game.tileSetFor(Integer.parseInt(want[0])).equals(want[1])) wrongSet++;
        check(wrongSet == 0, "each floor uses the tile set the exe gives it");
        int thinSets = 0;
        for (int f = 1; f <= 30; f++) {
            local.elderblaze.core.Sheet set = new local.elderblaze.core.Sheet(mh, Game.tileSetFor(f));
            boolean ok = set.count() >= 72;
            for (int t = 1; t <= 0x10 && ok; t++) ok = set.height(t) > 0;
            for (int t = 0x14; t <= 0x1c && ok; t++) ok = set.height(t) > 0;
            ok = ok && set.height(0x1e) > 0 && set.height(0x46) > 0 && set.height(0x47) > 0;
            if (!ok) thinSets++;
        }
        check(thinSets == 0, "every floor's tile set has the floor, wall, stairs and fixture pictures: " + thinSets + " lacking");

        mg.tap(320, 245);
        check(mg.heroMaxHp() == 14 && mg.heroHp() == 14 && mg.weapon() != null && mg.weapon().kind.id == 21
                        && mg.armour() != null && mg.armour().kind.id == 26 && mg.pack().size() == 3,
                "a new trainee has 14 HP, bread, and a short sword and soft leather armour on");
        check(mg.heroAtkTotal() == 9 + 1 + mg.weapon().kind.atk && mg.heroDefTotal() == 9 + 1 + mg.armour().kind.def,
                "ATK and DEF are 9, plus the level, plus the gear: " + mg.heroAtkTotal() + " / " + mg.heroDefTotal());
        int asleep = 0;
        for (Monster m : mg.monsters()) if (m.asleep) asleep++;
        check(asleep == mg.monsters().size() && asleep > 0, "floor 1's monsters start asleep: " + asleep);
        mg.addExp(7);
        boolean stillOne = mg.level() == 1;
        mg.addExp(1);
        int hpAtTwo = mg.heroMaxHp();
        check(stillOne && mg.level() == 2 && hpAtTwo >= 15 && hpAtTwo <= 16, "8 experience makes level 2 with 1 or 2 more HP: max HP " + hpAtTwo);
        mg.addExp(12);
        check(mg.level() == 3 && mg.heroMaxHp() >= hpAtTwo + 1 && mg.heroMaxHp() <= hpAtTwo + 3, "20 experience makes level 3: max HP " + mg.heroMaxHp());
        mg.addExp(4_000_000);
        check(mg.level() == 29 && mg.heroMaxHp() <= 99, "levels stop at 29 and HP at 99: level " + mg.level() + ", max HP " + mg.heroMaxHp());
        int floorsOk = 0, levelTwo = 0;
        for (int f = 1; f <= 31; f++) {
            mh.unloaded.clear();
            mg.goToFloor(f);
            java.util.Set<Integer> allowed = new java.util.HashSet<>();
            for (int id : kindTable.candidates(f)) allowed.add(id);
            boolean ok = mg.tileSet().equals(Game.tileSetFor(f)) && mg.monsters().size() >= 4 && mg.monsters().size() <= 8;
            for (Monster m : mg.monsters()) {
                ok = ok && allowed.contains(m.kind.number) && mg.floorKinds().contains(m.kind) && m.hp == m.maxHp;
                if (f == 31 && m.level == 2 && m.maxHp > m.kind.hp) levelTwo++;
                if (f < 30 && (m.level != 1 || m.maxHp != m.kind.hp)) ok = false;
            }
            for (Monster.Kind k : mg.floorKinds()) ok = ok && !mh.unloaded.contains(k.sheet.name);
            ok = ok && mh.unloaded.size() >= 38;
            if (ok) floorsOk++;
            if (f == 6 || f == 8 || f == 11 || f == 13 || f == 16 || f == 21 || f == 26 || f == 30) {
                for (int i = 0; i < 10; i++) mg.tick(16);
                mh.save(mg, out, String.format("20-floor-%02d.png", f));
            }
        }
        check(floorsOk == 31, "floors 1 to 31 each have their tile set and 4 to 8 monsters of their own kinds: " + floorsOk + " of 31");
        check(levelTwo > 0, "past floor 30 the monsters come back at level 2 with more HP");

        // a picture of every monster, standing and facing the camera, for checking the art by eye
        for (int page = 0; page < 4; page++) {
            mh.fillRect(0, 0, 640, 432, 0xFF303840);
            for (int n = 0; n < 11; n++) {
                Monster.Kind k = kindTable.kinds.get(page * 11 + n);
                int cx = 60 + (n % 6) * 104, cy = 150 + (n / 6) * 200;
                k.sheet.draw(mh, 64 + 4 * 8, cx - 122, cy - 58);
                mh.drawText(k.number + " " + k.name[local.elderblaze.core.Lang.EN], cx - 50, cy + 30, 11, 0xFFFFFFFF);
            }
            ImageIO.write(mh.frame, "png", new File(out, "21-monsters-" + page + ".png"));
        }


        // floor 11, with a hero raised to suit it
        Harness fh = new Harness(new File(args[0]));
        Game fg = new Game(fh, 33);
        fg.tap(320, 245);
        fg.goToFloor(11);
        fg.addExp(20000);
        fg.setHp(fg.heroMaxHp());
        for (int i = 0; i < 10; i++) fg.tick(16);
        fh.save(fg, out, "23-start-floor-11.png");
        // a few hundred turns of fighting on a deep floor, to see that nothing breaks
        int deepRounds = 0;
        for (; deepRounds < 300 && fg.inDungeon() && !fg.monsters().isEmpty(); deepRounds++) {
            Monster near = null;
            for (Monster m : fg.monsters()) {
                int d = Math.max(Math.abs(m.x - fg.playerX()), Math.abs(m.y - fg.playerY()));
                if (near == null || d < Math.max(Math.abs(near.x - fg.playerX()), Math.abs(near.y - fg.playerY()))) near = m;
            }
            fg.walkTo(near.x, near.y);
            for (int i = 0; i < 25; i++) fg.tick(16);
        }
        check(true, "a fight through floor 11 runs to its end: " + (fg.inDungeon() ? "hero alive with " + fg.heroHp() + "/" + fg.heroMaxHp() + " HP, level " + fg.level() + ", "
                + fg.monsters().size() + " monsters left" : "hero died") + " after " + deepRounds + " rounds");

        // monsters and combat, over several different games
        int combatSounds = 0;
        int kills = 0, deaths = 0, falls = 0, overlaps = 0, strangers = 0, savedFight = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Harness ch = new Harness(new File(args[0]));
            Game cg = new Game(ch, seed);
            cg.tap(320, 245);
            if (seed == 1) {
                check(cg.monsters().size() >= 4 && cg.monsters().size() <= 8, "floor 1 starts with 4 to 8 monsters: " + cg.monsters().size());
                ch.save(cg, out, "13-monsters-far.png");
            }
            for (Monster m : cg.monsters()) {
                int n = m.kind.number;
                if (n != 1 && n != 7 && n != 18) strangers++;
            }
            int before = cg.monsters().size(), hpBefore = cg.heroHp();
            for (int round = 0; round < 400 && cg.inDungeon() && cg.floor() == 1 && cg.exp() == 0; round++) {
                Monster near = null;
                for (Monster m : cg.monsters()) {
                    int d = Math.max(Math.abs(m.x - cg.playerX()), Math.abs(m.y - cg.playerY()));
                    if (near == null || d < Math.max(Math.abs(near.x - cg.playerX()), Math.abs(near.y - cg.playerY()))) near = m;
                }
                if (near == null) break;
                cg.walkTo(near.x, near.y);
                for (int i = 0; i < 25; i++) {
                    cg.tick(16);
                    // a monster in its death animation is no longer standing there
                    for (Monster m : cg.monsters()) if (m.dyingAt < 0 && m.x == cg.playerX() && m.y == cg.playerY()) overlaps++;
                }
                if (savedFight == 0 && cg.inDungeon() && cg.heroHp() < hpBefore) {
                    ch.save(cg, out, "14-fight.png");
                    savedFight = 1;
                }
            }
            for (String snd : ch.sounds) if (snd.equals("se01") || snd.equals("se82") || snd.equals("se07") || snd.equals("se39")) combatSounds++;
            if (!cg.inDungeon()) deaths++;
            else if (cg.exp() > 0) kills++;
            else if (cg.floor() != 1) falls++;
        }
        check(strangers == 0, "floor 1 only has the original's floor-1 monsters (bat, slime, hobgoblin)");
        check(overlaps == 0, "a monster never stands on the hero's tile");
        check(kills + deaths + falls == 12 && falls <= 2, "every fight ends: " + kills + " monsters defeated, " + deaths + " hero deaths, "
                + falls + " falls to the next floor in 12 games");
        check(kills > 0, "the hero can defeat a monster");
        check(combatSounds >= kills, "attacks play the hit and miss sounds: " + combatSounds);

        System.out.println(failures == 0 ? (args.length < 3 ? "ALL PASSED" : "PART PASSED") : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
