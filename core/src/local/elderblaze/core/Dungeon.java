package local.elderblaze.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * One dungeon floor, built the way the original builds it.
 *
 * This follows the floor generator in E_Blaze1.exe (0x4537c0), as written up
 * in docs/floor-generator/: rooms in a grid of slots (0x45c1d0), passages
 * (0x45c690 digging with 0x4549d0), border and width fixes (0x454b40), wall
 * pieces (0x453f90), floor pattern (0x454ea0), decorations (0x444280), stairs
 * and the hero's start (0x43b4f0 and the end of 0x4537c0).
 *
 * The special floors follow their own branches: the bottom floor (type 0x3d)
 * has two rooms and no stairs; the shop (0x64) two rooms side by side or
 * stacked, joined to the nearest room, furnished by 0x433870; the temple
 * (0x65) a fixed plan (0x45ed30) joined by five fixed passages (0x45d5c0),
 * furnished by 0x434ae0. A floor built while the Elder Blaze is carried has
 * no stairs either (0x43b4f0).
 *
 * Difference from the original: the random numbers come from Java, so a
 * given floor will not be the same floor the original would roll.
 */
public final class Dungeon {
    public static final int SIZE = 60;
    /** Tile numbers, which are also frames in the tile sheet. */
    public static final int VOID = 0, FLOOR = 1, FLOOR_LAST = 4, WALL_FIRST = 5, WALL_LAST = 0x10,
            STAIRS_FIRST = 0x14, STAIRS_LAST = 0x1c;
    /** Decoration frames: two kinds of blocking object, and the first frame of an animated fixture. */
    public static final int DECOR_A = 0x46, DECOR_B = 0x47, FIXTURE_FIRST = 0x1e;

    /** Offsets for the 8 directions, clockwise from "up the screen". */
    public static final int[] DX = {-1, 0, 1, 1, 1, 0, -1, -1};
    public static final int[] DY = {-1, -1, -1, 0, 1, 1, 1, 0};

    /** Tile number of each cell: 0 nothing, 1-4 floor, 5-16 wall pieces, 20-28 the stairs patch. */
    public final int[][] tile = new int[SIZE][SIZE];
    /** Decoration standing on a cell (a frame number), or 0. */
    public final int[][] decor = new int[SIZE][SIZE];
    private final boolean[][] blocked = new boolean[SIZE][SIZE];
    public int startX, startY, exitX, exitY;

    // ----- generation state -----
    private final Random rnd;
    private final int[][] grid = new int[SIZE][SIZE];      // region id per cell, first writer wins, -1 none
    private final int[][] last = new int[SIZE][SIZE];      // region id per cell, last writer wins, 0 none
    private final int[] roomX = new int[20], roomY = new int[20], roomW = new int[20], roomH = new int[20];
    private int rooms;
    private final long[] passRooms = new long[64], passLinks = new long[64], roomPass = new long[20];
    /** Each passage's dig start and end, then (after the floor is done) its two mouths: the nearest open cells of it (0x45ebf0). */
    private final int[][] passDug = new int[64][4], passEnd = new int[64][4];
    private int passCount;
    private int digging = -1;
    private boolean diggingAcross;

    public int roomCount() { return rooms; }

    /** A room as the generator laid it out: {x, y, width, height}. */
    public int[] room(int r) { return new int[]{roomX[r], roomY[r], roomW[r], roomH[r]}; }

    public static final int HOLY_FIRST = 0x32, CIRCLE_FIRST = 0x3c;
    /** The middle of the holy circle and of the return circle, or -1 when the floor has none. */
    public int holyX = -1, holyY = -1, circleX = -1, circleY = -1;
    public static final int NORMAL = 0, TWO_ROOMS = 1, TEMPLE_LAYOUT = 2, SHOP_LAYOUT = 3, CARPET_FIRST = 0x50;
    private final int layout;
    private final boolean twoRooms;
    /** The shop's room (the hero starts in the other one), or -1. */
    public int shopRoom = -1;
    /** Temple: the pedestal of each small room, the class its gem opens, and the first of its two pictures. */
    public final int[] gemX = new int[4], gemY = new int[4];
    public static final int[] GEM_CLASS = {4, 2, 3, 1}, GEM_TILE = {0x4c, 0x48, 0x4a, 0x46};

    public Dungeon(long seed) { this(seed, NORMAL); }

    /** twoRooms: the bottom floor's layout, two big rooms (floor type 0x3d). */
    public Dungeon(long seed, boolean twoRooms) { this(seed, twoRooms ? TWO_ROOMS : NORMAL); }

    public Dungeon(long seed, int layout) { this(seed, layout, layout != TWO_ROOMS); }

    /** stairs: false on the bottom floor and on any floor built while the Elder Blaze is carried (0x43b4f0). */
    public Dungeon(long seed, int layout, boolean stairs) {
        this.layout = layout;
        this.twoRooms = layout == TWO_ROOMS || layout == SHOP_LAYOUT;
        rnd = new Random(seed);
        for (int[] row : grid) java.util.Arrays.fill(row, -1);
        if (layout == TEMPLE_LAYOUT) {
            templeRooms();
            templePassages();
        } else {
            placeRooms();
            connectRooms();
        }
        for (int x = 0; x < SIZE; x++)
            for (int y = 0; y < SIZE; y++) tile[x][y] = grid[x][y] != -1 ? 1 : 0;
        trimAndWiden();
        buildWalls();
        for (int y = 0; y < SIZE; y++)
            for (int x = 0; x < SIZE; x++) if (tile[x][y] == 1) tile[x][y] = 1 + (x % 2) + 2 * (y % 2);
        if (layout == NORMAL || layout == TWO_ROOMS) decorate();
        if (layout == SHOP_LAYOUT) shopRoom = rand(2);
        if (stairs) placeStairs();
        else exitX = exitY = -1;
        if (layout == SHOP_LAYOUT) furnishShop();
        if (layout == TEMPLE_LAYOUT) templeLamps();
        placeStart();
        // the mouths of each passage, as the end of 0x4537c0 finds them; one that was dug through other passages and
        // rooms only has no cell of its own, and takes the mouths of the last passage it is joined to (0x453d6b)
        for (int p = 0; p < passCount; p++) {
            int[] a = nearest(passDug[p][0], passDug[p][1], p), b = nearest(passDug[p][2], passDug[p][3], p);
            passEnd[p] = new int[]{a[0], a[1], b[0], b[1]};
        }
        for (int p = 0; p < passCount; p++) {
            if (hasCell(p)) continue;
            for (int k = 0; k < passCount; k++) if ((passLinks[k] >> p & 1) != 0) passEnd[p] = passEnd[k].clone();
        }
    }

    private boolean hasCell(int region) {
        for (int x = 0; x < SIZE; x++)
            for (int y = 0; y < SIZE; y++) if (grid[x][y] == region && tile[x][y] != 0 && !blocked[x][y]) return true;
        return false;
    }

    /** nearest() looks for any open cell, not one of a given region. */
    public static final int ANY = 1000;

    /**
     * The open cell of a region nearest to a point (0x45ebf0): squares of
     * growing radius, x outer and y inner, the first found wins. With ANY,
     * any cell one can stand on. The point itself when nothing is found.
     */
    public int[] nearest(int x, int y, int id) {
        for (int rad = 0; rad < SIZE; rad++) {
            for (int cx = x - rad; cx <= x + rad; cx++) {
                if (cx < 0 || cx >= SIZE) continue;
                for (int cy = y - rad; cy <= y + rad; cy++) {
                    if (cy < 0 || cy >= SIZE || blocked[cx][cy]) continue;
                    if (id == ANY ? walkable(cx, cy) : grid[cx][cy] == id && tile[cx][cy] != 0) return new int[]{cx, cy};
                }
            }
        }
        return new int[]{x, y};
    }

    // ----- what the route builders read (0x424270): regions, and how rooms and passages join -----

    /** The region a cell belongs to: 100 + room, a passage's number, or -1 (rock, or floor added by the width fix). */
    public int region(int x, int y) { return x >= 0 && y >= 0 && x < SIZE && y < SIZE ? grid[x][y] : -1; }

    public int passageCount() { return passCount; }

    /** The rooms a passage joins (merged through the passages it crosses). */
    public long passageRooms(int p) { return p >= 0 && p < 64 ? passRooms[p] : 0; }

    /** The passages a passage meets, itself included. */
    public long passageLinks(int p) { return p >= 0 && p < 64 ? passLinks[p] : 0; }

    /** The passages that touch a room. */
    public long roomPassages(int r) { return r >= 0 && r < 20 ? roomPass[r] : 0; }

    /** A passage's two mouths {x1, y1, x2, y2}. */
    public int[] passageEnds(int p) { return passEnd[p]; }

    /**
     * The temple's passages (0x45d5c0): the original still casts its rays, then
     * joins the rooms in a fixed ring, 0 right to 1, 1 down to 3, 2 up to 0,
     * 3 left to 2, and 3 down to the hall, each from the middle of a side.
     */
    private void templePassages() {
        int[][] plan = {{0, 1, 1}, {1, 3, 2}, {2, 0, 0}, {3, 2, 3}, {3, 4, 2}};
        for (int p = 0; p < plan.length; p++) {
            int r = plan[p][0], t = plan[p][1], d = plan[p][2], sx, sy, ex, ey;
            if (d == 0) {
                sx = roomW[r] / 2 + roomX[r] - 2;
                sy = roomY[r];
                ex = sx;
                ey = roomH[t] + roomY[t] - 3;
            } else if (d == 1) {
                sx = roomW[r] + roomX[r];
                sy = roomH[r] / 2 + roomY[r] - 2;
                ex = roomX[t] + 2;
                ey = sy;
            } else if (d == 2) {
                sx = roomW[r] / 2 + roomX[r] - 2;
                sy = roomH[r] + roomY[r] - 3;
                ex = sx;
                ey = roomY[t];
            } else {
                sx = roomX[r];
                sy = roomH[r] / 2 + roomY[r] - 2;
                ex = roomW[t] + roomX[t] - 2;
                ey = sy;
            }
            digPassage(p, new int[]{sx, sy, ex, ey});
            passRooms[p] |= (1L << r) | (1L << t);
            roomPass[r] |= 1L << p;
            roomPass[t] |= 1L << p;
        }
    }

    private int fixtures;

    /** An animated fixture (0x444360): blocks its cell, frames 0x1e, 0x20, 0x22, 0x24 in turn. */
    private void fixture(int x, int y) {
        if (x < 0 || y < 0 || x >= SIZE || y >= SIZE) return;
        blocked[x][y] = true;
        decor[x][y] = FIXTURE_FIRST + (2 * fixtures++) % 8;
    }

    /** The temple's lamps (0x434ae0): two corners of each gem room. */
    private void templeLamps() {
        for (int i = 0; i < 4; i++) {
            fixture(roomX[i] + roomW[i] - 2, roomY[i] + 1);
            fixture(roomX[i] + 1, roomY[i] + roomH[i] - 2);
        }
    }

    /** The temple's fixed plan (0x45ed30): four small rooms for the gems and a hall below them. */
    private void templeRooms() {
        int[][] plan = {{1, 1, 8, 8}, {11, 1, 8, 8}, {1, 11, 8, 8}, {11, 11, 8, 8}, {6, 21, 20, 10}};
        rooms = plan.length;
        for (int i = 0; i < rooms; i++) {
            roomX[i] = plan[i][0];
            roomY[i] = plan[i][1];
            roomW[i] = plan[i][2];
            roomH[i] = plan[i][3];
            fill(roomX[i], roomY[i], roomW[i], roomH[i], 100 + i);
            for (int x = roomX[i]; x < roomX[i] + roomW[i]; x++)
                for (int y = roomY[i]; y < roomY[i] + roomH[i]; y++) grid[x][y] = 100 + i;
        }
    }

    /** Lay the temple's carpets and pedestals; a gem still shows for each class in the bit set given (0x434ae0). */
    public void setGems(int stillThere) {
        for (int i = 0; i < 4; i++) {
            int cx = roomX[i] + 3, cy = roomY[i] + 3;
            gemX[i] = cx;
            gemY[i] = cy;
            for (int dy = -1; dy <= 1; dy++)
                for (int dx = -1; dx <= 1; dx++) tile[cx + dx][cy + dy] = CARPET_FIRST + (dy + 1) * 3 + (dx + 1);
            blocked[cx][cy] = true;
            decor[cx][cy] = GEM_TILE[i] + ((stillThere & (1 << GEM_CLASS[i])) != 0 ? 1 : 0);
        }
    }

    /** Which gem a cell touches (the four cells straight beside a pedestal), or -1. */
    public int gemBeside(int x, int y) {
        if (layout != TEMPLE_LAYOUT) return -1;
        for (int i = 0; i < 4; i++) if (Math.abs(x - gemX[i]) + Math.abs(y - gemY[i]) == 1) return i;
        return -1;
    }

    private final List<int[]> carpet = new ArrayList<>(), counter = new ArrayList<>();

    /** The shop's lamps, its carpet for the goods, its counter and a sign in the other room (0x433870). */
    private void furnishShop() {
        int r = shopRoom, cx = roomX[r] + roomW[r] - 4, cy = roomY[r] + roomH[r] / 2;
        fixture(roomX[r] + 1, roomY[r] + 1);
        fixture(roomX[r] + roomW[r] - 2, roomY[r] + 1);
        fixture(roomX[r] + 1, roomY[r] + roomH[r] - 2);
        fixture(roomX[r] + roomW[r] - 2, roomY[r] + roomH[r] - 2);
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                int x = cx + dx, y = cy + dy;
                if (!plainFloor(x, y) || blocked[x][y] || (x == exitX && y == exitY)) continue;
                tile[x][y] = CARPET_FIRST + (dy + 1) * 3 + (dx + 1);
                carpet.add(new int[]{x, y});
            }
        }
        for (int k = 0; k < 4; k++) {
            int x = roomX[r] + 2, y = cy - 2 + k;
            if (!plainFloor(x, y) || blocked[x][y] || !plainFloor(x + 1, y)) continue;
            blocked[x][y] = true;
            decor[x][y] = 0x46 + k;
            counter.add(new int[]{x + 1, y});
        }
        int[] sign = signSpot(1 - r);
        if (sign != null && !(sign[0] == exitX && sign[1] == exitY)) {
            blocked[sign[0]][sign[1]] = true;
            decor[sign[0]][sign[1]] = SIGN;
        }
    }

    /** The sign beside the door of the hero's room in the shop (frame 0x4a). */
    public static final int SIGN = 0x4a;

    private boolean onMap(int x, int y) { return x >= 0 && y >= 0 && x < SIZE && y < SIZE; }

    private int regionAt(int x, int y) { return onMap(x, y) ? grid[x][y] : -1; }

    /**
     * Where 0x433870 puts the sign: it walks each side of the room (top right
     * to left, bottom, left, right) for a passage cell just outside, then
     * looks two cells further for the room. The walk is copied as compiled,
     * the step that drifts on each passage cell included; with no door found,
     * the room's first open cell.
     */
    private int[] signSpot(int o) {
        int ox = roomX[o], oy = roomY[o], right = ox + roomW[o], bottom = oy + roomH[o];
        int j = oy - 1;
        for (int i = right; i != ox; i--) {
            if (onMap(i, j) && grid[i][j] != -1) {
                j += 2;
                i++;
                if (regionAt(i, j) >= 100) return new int[]{i, j};
            }
        }
        j = bottom;
        for (int i = ox - 1; i < right; i++) {
            if (onMap(i, j) && grid[i][j] != -1) {
                j -= 2;
                if (regionAt(i, j) >= 100) return new int[]{i, j};
            }
        }
        int i = ox - 1;
        for (j = oy; j != bottom; j++) {
            if (onMap(i, j) && grid[i][j] != -1) {
                i += 2;
                if (regionAt(i, j) >= 100) return new int[]{i, j};
            }
        }
        i = right;
        for (j = oy; j < bottom; j++) {
            if (onMap(i, j) && grid[i][j] != -1) {
                i -= 2;
                if (regionAt(i, j) >= 100) return new int[]{i, j};
            }
        }
        for (int x = ox; x < right; x++)
            for (int y = oy; y < bottom; y++) if (onMap(x, y) && !blocked[x][y] && tile[x][y] != 0) return new int[]{x, y};
        return null;
    }

    public List<int[]> shopCarpet() { return carpet; }

    public boolean atCounter(int x, int y) {
        for (int[] c : counter) if (c[0] == x && c[1] == y) return true;
        return false;
    }

    /** The original's rand() % n. */
    private int rand(int n) { return n == 0 ? 0 : rnd.nextInt(32768) % Math.abs(n); }

    private int randRange(int lo, int hi) {
        if (lo > hi) {
            int t = lo;
            lo = hi;
            hi = t;
        }
        return rand(hi - lo + 1) + lo;
    }

    private int gridAt(int x, int y) { return x >= 0 && y >= 0 && x < SIZE && y < SIZE ? grid[x][y] : -2; }

    // ----- rooms: 0x45c1d0 -----

    private void placeRooms() {
        int n;
        while (true) {
            n = rand(10);
            if (n < 4) continue;
            if (n == 4 && rand(3) == 0) continue;
            break;
        }
        if (twoRooms) n = 2;
        rooms = n;
        int bands = 1;
        while (bands * bands < n) bands++;
        int[] inBand = new int[bands];
        for (int b = 0; b < bands; b++) inBand[b] = n / bands + (b < n % bands ? 1 : 0);
        if (layout == SHOP_LAYOUT) {
            // the shop's two rooms are stacked or side by side (0x45c2a0)
            if (rand(2) != 0) {
                bands = 2;
                inBand = new int[]{1, 1};
            } else {
                bands = 1;
                inBand = new int[]{2};
            }
        }
        int idx = 0;
        for (int b = 0; b < bands; b++) {
            if (inBand[b] == 0) continue;
            int bandH = SIZE / bands, slotW = SIZE / inBand[b];
            for (int k = 0; k < inBand[b]; k++, idx++) {
                roomX[idx] = k * slotW;
                roomY[idx] = b * bandH;
                roomW[idx] = slotW - 2;
                roomH[idx] = bandH - 2;
                if (layout == SHOP_LAYOUT) {
                    // a shop's slots are no more than 24 across
                    roomW[idx] = Math.min(roomW[idx], 0x18);
                    roomH[idx] = Math.min(roomH[idx], 0x18);
                }
            }
        }
        for (int i = 0; i < n; i++) {
            int a = rand(roomW[i] / 2), b = rand(roomH[i] / 2);
            roomX[i] = Math.min(Math.max(roomX[i] + a, 1), 0x3a);
            roomY[i] = Math.min(Math.max(roomY[i] + b, 1), 0x3a);
            roomW[i] -= a;
            roomH[i] -= b;
            roomW[i] -= rand(roomW[i] / 2);
            roomH[i] -= rand(roomH[i] / 2);
            fill(roomX[i], roomY[i], roomW[i], roomH[i], 100 + i);
            for (int x = roomX[i]; x < roomX[i] + roomW[i] && x < SIZE; x++)
                for (int y = roomY[i]; y < roomY[i] + roomH[i] && y < SIZE; y++) grid[x][y] = 100 + i;
        }
    }

    // ----- carving: 0x443020 and 0x4549d0 -----

    private void link(int passage, int other) {
        if (other >= 100) {
            passRooms[passage] |= 1L << (other % 100);
            roomPass[other % 100] |= 1L << passage;
        } else {
            passRooms[passage] |= passRooms[other];
            passRooms[other] = passRooms[passage];
            passLinks[passage] |= 1L << other;
            passLinks[other] |= 1L << passage;
            passLinks[passage] |= passLinks[other];
            passLinks[other] |= passLinks[passage];
        }
    }

    /** Mark a rectangle as carved. While a passage is being dug, note what it runs into. */
    private void fill(int x, int y, int w, int h, int id) {
        if (w < 0) {
            x += w;
            w = -w;
        }
        if (h < 0) {
            y += h;
            h = -h;
        }
        x = Math.min(Math.max(x, 0), SIZE - 1);
        y = Math.min(Math.max(y, 0), SIZE - 1);
        if (x + w > SIZE) w = SIZE - x;
        if (y + h > SIZE) h = SIZE - y;
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                int cx = x + i, cy = y + j;
                if (digging != -1 && diggingAcross && j == 1) {
                    int c = gridAt(cx, y + 1);
                    if (c != -1 && gridAt(cx, y) == c && gridAt(cx, y + 2) == c) link(id, c);
                }
                if (digging != -1 && !diggingAcross && i == 1) {
                    int c = gridAt(x + 1, cy);
                    if (c != -1 && gridAt(x + 2, cy) == c && gridAt(x, cy) == c) link(id, c);
                }
                last[cx][cy] = id & 0xff;
                if (grid[cx][cy] == -1) grid[cx][cy] = id;
            }
        }
    }

    /** Dig a 3-wide passage in alternating straight runs of random length. */
    private void dig(int x1, int y1, int x2, int y2, int id) {
        if (x1 > x2) {
            int t = x1;
            x1 = x2;
            x2 = t;
            t = y1;
            y1 = y2;
            y2 = t;
        }
        rand(2);
        boolean across = Math.abs(x1 - x2) > Math.abs(y1 - y2);
        across = !across;
        while (x1 != x2 || y1 != y2) {
            across = !across;
            if (across) {
                int d = Math.abs(x1 - x2);
                if (d == 0) continue;
                if (d > 16) d -= 15;
                int n = rand(d) + 1;
                diggingAcross = true;
                fill(x1, y1, n, 3, id);
                x1 += n;
            } else {
                int d = Math.abs(y1 - y2);
                if (d == 0) continue;
                if (d > 16) d -= 15;
                int n = rand(d) + 1;
                diggingAcross = false;
                if (y1 < y2) {
                    fill(x1, y1, 3, n, id);
                    y1 += n;
                } else {
                    fill(x1, y1 - n + 3, 3, n, id);
                    y1 -= n;
                }
            }
        }
    }

    // ----- passages: 0x45c690 -----

    private int lastAt(int x, int y) { return x >= 0 && y >= 0 && x < SIZE && y < SIZE ? last[x][y] : 0; }

    /**
     * A cell a searching ray can stop at: marked by another region, with two
     * more marked cells beside it. The tests are the original's, quirks
     * included: passage 0 is marked with 0 and so is invisible to rays, and a
     * passage id is compared with a room number.
     */
    private boolean rayHit(int room, int x, int y, int dx, int dy) {
        int c = lastAt(x, y);
        if (c == 0 || c % 100 == room) return false;
        return lastAt(x + dx, y + dy) != 0 && lastAt(x + 2 * dx, y + 2 * dy) != 0;
    }

    private int[] ends(int d, int r, int t, int hx, int hy) {
        int sx, sy;
        if (d == 0) {
            sx = roomW[r] / 2 + roomX[r];
            sy = roomY[r];
        } else if (d == 1) {
            sx = roomW[r] + roomX[r] - 3;
            sy = roomH[r] / 2 + roomY[r];
        } else if (d == 2) {
            sx = roomW[r] / 2 + roomX[r];
            sy = roomH[r] + roomY[r] - 3;
        } else {
            sx = roomX[r];
            sy = roomH[r] / 2 + roomY[r];
        }
        if (t == -1) return new int[]{sx, sy, hx, hy};
        int ex, ey;
        if (d == 0) {
            ex = roomW[t] / 2 + roomX[t];
            ey = roomH[t] + roomY[t] - 3;
        } else if (d == 1) {
            ex = roomX[t];
            ey = roomH[t] / 2 + roomY[t];
        } else if (d == 2) {
            ex = roomW[t] / 2 + roomX[t];
            ey = roomY[t];
        } else {
            ex = roomW[t] + roomX[t] - 3;
            ey = roomH[t] / 2 + roomY[t];
        }
        return new int[]{sx, sy, ex, ey};
    }

    private int directionBetween(int u, int v) {
        if (Math.abs(roomX[u] - roomX[v]) < Math.abs(roomY[u] - roomY[v])) {
            return roomH[u] / 2 + roomY[u] >= roomH[v] / 2 + roomY[v] ? 0 : 2;
        }
        return roomW[u] / 2 + roomX[u] >= roomW[v] / 2 + roomX[v] ? 3 : 1;
    }

    private void digPassage(int passage, int[] e) {
        passDug[passage] = e.clone();
        passCount = Math.max(passCount, passage + 1);
        digging = passage;
        dig(e[0], e[1], e[2], e[3], passage);
        digging = -1;
        passLinks[passage] |= 1L << passage;
    }

    private void connectRooms() {
        int passages = 0;
        long done = 0;
        // phase 1: every room not yet linked looks for something to join
        for (int r = 0; r < rooms; r++) {
            if ((done & (1L << r)) != 0) continue;
            done |= 1L << r;
            int tried = 0, d = 0, hx = 0, hy = 0;
            boolean found = false;
            for (int attempt = 0; attempt < 4 && !found; attempt++) {
                d = rand(4);
                if ((tried & d) != 0) continue;     // as the original tests it
                tried |= d;
                int sx = roomW[r] / 2 + roomX[r], sy = roomH[r] / 2 + roomY[r];
                if (d == 0) {
                    for (; sy != 0 && !found; sy--) found = rayHit(r, sx, sy, 1, 0);
                    if (found) sy++;
                } else if (d == 1) {
                    for (; sx < SIZE && !found; sx++) found = rayHit(r, sx, sy, 0, 1);
                    if (found) sx--;
                } else if (d == 2) {
                    for (; sy < SIZE && !found; sy++) found = rayHit(r, sx, sy, 1, 0);
                    if (found) sy--;
                } else {
                    for (; sx != 0 && !found; sx--) found = rayHit(r, sx, sy, 0, 1);
                    if (found) sx++;
                }
                if (found) {
                    hx = sx;
                    hy = sy;
                }
            }
            int target;
            if (!found || layout == SHOP_LAYOUT) {
                // the shop always joins the nearest room, whatever the rays found
                int best = 999;
                target = r == 0 ? 1 : 0;
                for (int j = 0; j < rooms; j++) {
                    if (j == r) continue;
                    int dist = Math.abs(roomW[r] / 2 - roomX[r] + roomW[j] / 2 + roomX[j])
                            + Math.abs(roomH[r] / 2 - roomY[r] + roomH[j] / 2 + roomY[j]);
                    if (dist < best) {
                        best = dist;
                        target = j;
                    }
                }
                d = directionBetween(r, target);
            } else if (last[hx][hy] >= 100) {
                target = last[hx][hy] % 100;
            } else {
                target = -1;
                if (d == 0) hy -= 3;
                else if (d == 1) hx += 3;
                else if (d == 2) hy += 3;
                else hx -= 3;
            }
            digPassage(passages, ends(d, r, target, hx, hy));
            passRooms[passages] |= 1L << r;
            roomPass[r] |= 1L << passages;
            if (target != -1) {
                passRooms[passages] |= 1L << target;
                roomPass[target] |= 1L << passages;
                done |= 1L << target;
            }
            passages++;
        }
        // phase 2: join whatever is still cut off
        for (int pass = 0; pass < 4; pass++) {
            while (passages < 60) {
                long[] reach = new long[rooms];
                for (int i = 0; i < rooms; i++)
                    for (int k = 0; k < passages; k++) if ((passRooms[k] & (1L << i)) != 0) reach[i] |= passRooms[k];
                long seen = pass % 2 == 1 ? reach[0] : reach[rand(rooms)];
                for (int i = 0; i < rooms; i++) if ((seen & (1L << i)) != 0) seen |= reach[i];
                int cutOff = -1;
                for (int i = 0; i < rooms && cutOff < 0; i++) if ((seen & (1L << i)) == 0) cutOff = i;
                if (cutOff < 0) break;
                int other;
                do {
                    other = rand(rooms);
                } while (other == cutOff);
                digPassage(passages, ends(directionBetween(cutOff, other), cutOff, other, 0, 0));
                passRooms[passages] |= (1L << cutOff) | (1L << other);
                roomPass[cutOff] |= 1L << passages;
                roomPass[other] |= 1L << passages;
                passages++;
            }
        }
    }

    // ----- 0x454b40: keep off the border, and make every strip at least 3 wide -----

    private void trimAndWiden() {
        int[][] t = tile;
        for (int x = 0; x < SIZE; x++) {
            if (t[x][0] != 0) {
                t[x][0] = 0;
                t[x][1] = t[x][2] = t[x][3] = 1;
            }
            if (t[x][SIZE - 1] != 0) {
                t[x][SIZE - 1] = 0;
                t[x][SIZE - 2] = t[x][SIZE - 3] = t[x][SIZE - 4] = 1;
            }
        }
        for (int y = 0; y < SIZE; y++) {
            if (t[0][y] != 0) {
                t[0][y] = 0;
                t[1][y] = t[2][y] = t[3][y] = 1;
            }
            if (t[SIZE - 1][y] != 0) {
                t[SIZE - 1][y] = 0;
                t[SIZE - 2][y] = t[SIZE - 3][y] = t[SIZE - 4][y] = 1;
            }
        }
        for (int y = 1; y < SIZE - 1; y++)
            for (int x = 1; x < SIZE - 1; x++)
                if (t[x][y] != 0 && t[x - 1][y] == 0 && t[x + 1][y] == 0) t[x - 1][y] = t[x + 1][y] = 1;
        for (int y = 1; y < SIZE - 1; y++)
            for (int x = 1; x < SIZE - 1; x++)
                if (t[x][y] != 0 && t[x][y - 1] == 0 && t[x][y + 1] == 0) t[x][y - 1] = t[x][y + 1] = 1;
    }

    // ----- 0x453f90: the outer ring of everything carved becomes wall pieces -----

    private void wall(int x, int y, int piece) {
        tile[x][y] = piece;
        blocked[x][y] = true;
    }

    private int at(int x, int y) { return x >= 0 && y >= 0 && x < SIZE && y < SIZE ? tile[x][y] : 0; }

    private void buildWalls() {
        int[][] t = tile;
        for (int y = 1; y < SIZE; y++) {
            for (int x = 0; x < SIZE - 1; x++) {
                int a = t[x][y], b = t[x + 1][y];
                if (a == 0 && b == 1) wall(x + 1, y, 0xa);
                else if (a == 1 && b == 0) wall(x, y, 5);
            }
        }
        for (int x = 1; x < SIZE; x++) {
            for (int y = 1; y < SIZE; y++) {
                int up = t[x][y - 1], c = t[x][y];
                if ((up == 0 && c == 0) || (up == 1 && c == 1)) continue;
                if (up == 0 && c == 1) wall(x, y, 9);
                else if (up == 1 && c == 0) wall(x, y - 1, 6);
                else if (up == 0xa && c == 0) wall(x, y - 1, 0xd);
                else if (up == 0 && c == 0xa) wall(x, y, 0xb);
                else if (up == 0 && c == 5) wall(x, y, 0xe);
                else if (up == 5 && c == 0) wall(x, y - 1, 8);
                else if (up == 1 && c == 5) wall(x, y - 1, 7);
                else if (up == 1 && c == 0xa) wall(x, y - 1, 0xf);
                else if (up == 5 && c == 1) wall(x, y, 0x10);
                else if (up == 0xa && c == 1) wall(x, y, 0xc);
            }
        }
        for (int y = 1; y < SIZE; y++) {
            for (int x = 1; x < SIZE; x++) {
                if (t[x - 1][y] == 9 && t[x][y] == 1) wall(x, y, 0xc);
                else if (t[x - 1][y] == 1 && t[x][y] == 9) wall(x - 1, y, 0x10);
                int l = t[x - 1][y];
                if (l == 9 && t[x][y] == 5) t[x][y] = 0xe;
                else if (l == 0xa && t[x][y] == 6) t[x - 1][y] = 0xd;
                else if (l == 0xa && t[x][y] == 9) t[x - 1][y] = 0xb;
                else if (l == 6 && t[x][y] == 5) t[x][y] = 8;
                if (t[x - 1][y] == 0xf && t[x][y] == 5) {
                    t[x - 1][y] = 6;
                    t[x][y] = 8;
                }
                if (t[x - 1][y] == 0xa) {
                    if (t[x][y] == 0x10) {
                        t[x - 1][y] = 0xb;
                        t[x][y] = 9;
                    }
                    if (t[x - 1][y] == 0xa && t[x][y] == 7) {
                        t[x - 1][y] = 0xd;
                        t[x][y] = 6;
                    }
                }
                if (t[x - 1][y] == 0xc && t[x][y] == 5) {
                    t[x - 1][y] = 9;
                    t[x][y] = 0xe;
                }
                if (t[x - 1][y] == 6 && t[x][y] == 0x10 && at(x + 1, y) == 9) {
                    t[x][y] = 8;
                    t[x + 1][y] = 0xb;
                }
                if (t[x - 1][y] == 9 && t[x][y] == 0xc && at(x + 1, y) == 6) {
                    t[x - 1][y] = 0xe;
                    t[x][y] = 0xd;
                }
                if (y + 1 < SIZE) {
                    if (t[x][y] == 0x10 && t[x][y + 1] == 6) {
                        t[x][y] = 5;
                        t[x][y + 1] = 8;
                    }
                    if (t[x][y] == 9 && t[x][y + 1] == 0xf) {
                        t[x][y] = 0xb;
                        t[x][y + 1] = 0xa;
                    }
                    if (t[x][y] == 9 && t[x][y + 1] == 7) {
                        t[x][y] = 0xe;
                        t[x][y + 1] = 5;
                    }
                    if (t[x][y] == 0xc && t[x][y + 1] == 6) {
                        t[x][y] = 0xa;
                        t[x][y + 1] = 0xd;
                    }
                }
                if (t[x - 1][y] == 1 && t[x][y] == 0xe && t[x - 1][y - 1] == 0xe) wall(x - 1, y, 0x10);
                if (t[x - 1][y] == 0xb && t[x][y] == 1 && t[x][y - 1] == 0xb) wall(x, y, 0xc);
            }
        }
    }

    // ----- decorations (0x444280), stairs (0x43b4f0), start -----

    private boolean plainFloor(int x, int y) {
        return x >= 0 && y >= 0 && x < SIZE && y < SIZE && tile[x][y] >= FLOOR && tile[x][y] <= FLOOR_LAST;
    }

    /** A random floor cell with open floor on at least 7 of its 8 sides (0x444400), or null. */
    private int[] openCell() {
        for (int attempt = 0; attempt < 1000; attempt++) {
            int x = randRange(2, SIZE - 3), y = randRange(2, SIZE - 3);
            if (!plainFloor(x, y) || decor[x][y] != 0) continue;
            int open = 0;
            for (int k = 0; k < 8; k++) {
                int nx = x + DX[k], ny = y + DY[k];
                if (plainFloor(nx, ny) && !blocked[nx][ny]) open++;
            }
            if (open >= 7) return new int[]{x, y};
        }
        return null;
    }

    private void decorate() {
        int objects = randRange(5, 0xf);
        for (int i = 0; i < objects; i++) {
            int[] c = openCell();
            if (c == null) continue;
            blocked[c[0]][c[1]] = true;
            decor[c[0]][c[1]] = rand(5) == 0 ? DECOR_A : DECOR_B;
        }
        int fixtures = rand(5);
        for (int i = 0, placed = 0; i < fixtures; i++) {
            int[] c = openCell();
            if (c == null) continue;
            blocked[c[0]][c[1]] = true;
            decor[c[0]][c[1]] = FIXTURE_FIRST + (2 * placed) % 8;
            placed++;
        }
    }

    private void placeStairs() {
        for (int guard = 0; guard < 100000; guard++) {
            int r = layout == TEMPLE_LAYOUT ? 4 : layout == SHOP_LAYOUT ? 1 - shopRoom : rand(rooms);
            if (roomW[r] < 5 || roomH[r] < 5) {
                if (layout >= TEMPLE_LAYOUT && guard > 200) r = rand(rooms);
                else continue;
            }
            int x = roomX[r] + randRange(3, roomW[r] - 3), y = roomY[r] + randRange(3, roomH[r] - 3);
            if (x < 1 || y < 1 || x >= SIZE - 1 || y >= SIZE - 1 || blocked[x][y]) continue;
            exitX = x;
            exitY = y;
            for (int dy = -1; dy <= 1; dy++)
                for (int dx = -1; dx <= 1; dx++) tile[x + dx][y + dy] = STAIRS_FIRST + (dy + 1) * 3 + (dx + 1);
            return;
        }
    }

    /**
     * Lay a 3x3 circle of tiles base..base+8 on open floor (0x444530). The
     * original's test forces the corner onto even coordinates and plain
     * floor; this asks the same of all nine cells. False when no place is found.
     */
    public boolean stamp(int base) {
        if (rooms == 0) return false;
        for (int attempt = 0; attempt < 600; attempt++) {
            int r = rand(rooms);
            if (roomW[r] < 5 || roomH[r] < 5) continue;
            int x = (roomX[r] + randRange(1, roomW[r] - 4)) & ~1, y = (roomY[r] + randRange(1, roomH[r] - 4)) & ~1;
            boolean ok = x >= 1 && y >= 1 && x + 2 < SIZE - 1 && y + 2 < SIZE - 1;
            for (int dy = 0; dy < 3 && ok; dy++) {
                for (int dx = 0; dx < 3 && ok; dx++) {
                    int cx = x + dx, cy = y + dy;
                    ok = plainFloor(cx, cy) && !blocked[cx][cy] && decor[cx][cy] == 0 && !(cx == startX && cy == startY);
                }
            }
            if (!ok) continue;
            for (int dy = 0; dy < 3; dy++)
                for (int dx = 0; dx < 3; dx++) tile[x + dx][y + dy] = base + dy * 3 + dx;
            if (base == HOLY_FIRST) {
                holyX = x + 1;
                holyY = y + 1;
            } else {
                circleX = x + 1;
                circleY = y + 1;
            }
            return true;
        }
        return false;
    }

    /** A used holy circle: its nine tiles become plain floor again, in the floor's own pattern (0x444710). */
    public void clearHoly() {
        if (holyX < 0) return;
        for (int y = holyY - 1; y <= holyY + 1; y++)
            for (int x = holyX - 1; x <= holyX + 1; x++) tile[x][y] = FLOOR + (x % 2) + 2 * (y % 2);
        holyX = holyY = -1;
    }

    /** Whether the return circle is the full nine tiles. */
    public boolean circleWhole() { return circleX > 0 && tile[circleX - 1][circleY - 1] == CIRCLE_FIRST; }

    /** The full return circle again round a given middle, as a save has it. */
    public void circleOver(int x, int y) {
        for (int dy = 0; dy < 3; dy++)
            for (int dx = 0; dx < 3; dx++) tile[x - 1 + dx][y - 1 + dy] = CIRCLE_FIRST + dy * 3 + dx;
        circleX = x;
        circleY = y;
    }

    /** When there is no room for the full circle: just its middle tile, on a given cell. */
    public void circleAt(int x, int y) {
        tile[x][y] = CIRCLE_FIRST + 4;
        circleX = x;
        circleY = y;
    }

    private void placeStart() {
        for (int guard = 0; guard < 100000; guard++) {
            int k = layout == TEMPLE_LAYOUT ? 4 : layout == SHOP_LAYOUT ? 1 - shopRoom : rand(rooms);
            int x = roomX[k] + randRange(1, roomW[k] - 1), y = roomY[k] + randRange(1, roomH[k] - 1);
            if (!walkable(x, y) || (x == exitX && y == exitY) || Math.max(Math.abs(x - exitX), Math.abs(y - exitY)) <= 1) continue;
            startX = x;
            startY = y;
            return;
        }
    }

    // ----- what the game asks of a floor -----

    /** True for any cell that has ground to draw: floor, wall pieces or the stairs patch. */
    public boolean hasTile(int x, int y) { return at(x, y) != 0; }

    public boolean walkable(int x, int y) {
        if (x < 0 || y < 0 || x >= SIZE || y >= SIZE || blocked[x][y]) return false;
        int t = tile[x][y];
        return (t >= FLOOR && t <= FLOOR_LAST) || (t >= STAIRS_FIRST && t <= STAIRS_LAST)
                || (t >= HOLY_FIRST && t <= HOLY_FIRST + 8) || (t >= CIRCLE_FIRST && t <= CIRCLE_FIRST + 8)
                || (t >= CARPET_FIRST && t <= CARPET_FIRST + 8);
    }

    /** True when a single step from (x, y) in direction d is allowed. */
    public boolean canStep(int x, int y, int d) {
        // only the tile stepped onto counts, for the hero as for everyone (0x4087a0 with one bit a direction,
        // table 0x4682b0): the corners of rock on either side of a diagonal step stop nobody
        return walkable(x + DX[d], y + DY[d]);
    }

    /**
     * Shortest path as a list of directions, or an empty list when the
     * target cannot be reached.
     */
    public List<Integer> path(int fx, int fy, int tx, int ty) { return path(fx, fy, tx, ty, null); }

    /** The same going round the cells marked as taken, the last one excepted. */
    public List<Integer> path(int fx, int fy, int tx, int ty, boolean[][] taken) {
        List<Integer> out = new ArrayList<>();
        if (!walkable(tx, ty) || (fx == tx && fy == ty)) return out;
        int[][] from = new int[SIZE][SIZE];
        for (int[] row : from) java.util.Arrays.fill(row, -1);
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{fx, fy});
        from[fx][fy] = 8;
        while (!queue.isEmpty()) {
            int[] c = queue.poll();
            if (c[0] == tx && c[1] == ty) break;
            for (int d = 0; d < 8; d++) {
                int nx = c[0] + DX[d], ny = c[1] + DY[d];
                if (canStep(c[0], c[1], d) && from[nx][ny] < 0 && (taken == null || !taken[nx][ny] || (nx == tx && ny == ty))) {
                    from[nx][ny] = d;
                    queue.add(new int[]{nx, ny});
                }
            }
        }
        if (from[tx][ty] < 0) return out;
        int x = tx, y = ty;
        while (from[x][y] != 8) {
            int d = from[x][y];
            out.add(0, d);
            x -= DX[d];
            y -= DY[d];
        }
        return out;
    }
}
