package local.elderblaze.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The game's item kinds and the rules for rolling a floor's items.
 *
 * The kinds come from the master table in E_Blaze1.exe (0x477ca0, 137
 * records) by way of assets/data/items.txt; see docs/items/. The rolling
 * rules follow 0x4205f0 and the per-category routines it calls. English
 * names are new translations; Japanese and Chinese are the game's own.
 */
public final class Item {
    // categories, numbered as in the game
    public static final int ELDER_BLAZE = 0, WEAPON = 1, ARMOUR = 2, SHIELD = 3, RING = 4, POTION = 5, STAFF = 6,
            SCROLL = 7, FOOD = 8, GOLD = 10, CHEST = 11;
    public static final int FLAG_TWO_HANDED = 0x80000000;
    /** Icon sub-type 3 marks the great axe, which the combat rules treat specially. */
    public static final int ICON_GREAT_AXE = 3;
    public static final int BREAD = 130, MEAT = 131, MONSTER_MEAT = 132, GOLD_ID = 134, FIRST_POTION = 66;
    public static final int FIRST_RING = 49, FIRST_STAFF = 84, FIRST_SCROLL = 97, BIG_CHEST = 135, SMALL_CHEST = 136;

    public final int id, category, floorFrame, icon, atk, def, flags, price;
    /** What the kind adds to DEX, INT and AGL, and its element (255 = rolled for each piece). */
    public final int dex, intl, agl, element;
    /** How an attacking element fares against a defending one (0x46b8ec): -1 weak, 1 and 2 strong, 3 a little weak. */
    public static final int[][] ELEM = {{0, 3, 3, 3, -1}, {3, 0, -1, 1, -1}, {3, 1, 0, -1, -1}, {3, -1, 1, 0, -1}, {2, 2, 2, 2, 0}};
    public final String[] name = new String[3];
    /** The game's own description, or nulls for the kinds that have none. */
    public final String[] desc = new String[3];

    private Item(String[] f) {
        id = Integer.parseInt(f[1]);
        category = Integer.parseInt(f[2]);
        floorFrame = Integer.parseInt(f[3]);
        icon = Integer.parseInt(f[4]);
        atk = Integer.parseInt(f[5]);
        def = Integer.parseInt(f[6]);
        flags = (int) Long.parseLong(f[7], 16);
        price = Integer.parseInt(f[8]);
        name[Lang.EN] = f[9];
        name[Lang.JA] = f[10];
        name[Lang.ZH] = f[11];
        dex = (byte) Integer.parseInt(f[12]);
        intl = (byte) Integer.parseInt(f[13]);
        agl = (byte) Integer.parseInt(f[14]);
        element = Integer.parseInt(f[15]);
    }

    public boolean twoHanded() { return (flags & FLAG_TWO_HANDED) != 0; }
    public boolean equipment() { return category == WEAPON || category == ARMOUR || category == SHIELD; }

    /** One item in the world or the pack. */
    public static final class Thing {
        public final Item kind;
        /** plus: the enchantment on gear or a ring. charges: uses left in a staff. */
        public int count = 1, plus, charges;
        public boolean cursed, known;
        /** A force field scroll laid on the floor: it stays there and blunts enemy blows. */
        public boolean stuck;
        /** Lying on a shop's carpet: it has to be bought, not picked up. */
        public boolean forSale;
        /** A name the player gave an unidentified thing (the original renames with the right button). */
        public String alias;
        /** Armour treated by the oil coating scroll: it no longer rusts. */
        public boolean rustProof;

        /** Weapons, armour and shields: wear from 100 down to breaking, an element, and a name-prefix bonus. */
        public int durability, element, atkBonus, defBonus, dexBonus, intBonus, aglBonus;
        /**
         * The magic name the piece goes by (item +0x15): 0 ATK, 1 DEF, 2 INT, 3 AGL, 4 CHR, 5 DEX, 6 LUCK, -1 none.
         * It is what makes a name gold; a bonus given any other way (a reward, an enchantment) leaves it plain.
         */
        public int prefix = -1;

        public Thing(Item kind) {
            this.kind = kind;
            if (kind.equipment()) durability = 100;
            if (kind.element != 255) element = kind.element;
        }
    }

    /** Every kind, the potions' unidentified names, and the dice for a floor's items. */
    public static final class Table {
        private final Item[] byId = new Item[200];
        /** Names a potion goes by until its kind is known: [appearance][language]. */
        public final List<String[]> potionLooks = new ArrayList<>();
        /** The same for scrolls, staffs and rings. */
        public final List<String[]> scrollLooks = new ArrayList<>(), staffLooks = new ArrayList<>(), ringLooks = new ArrayList<>();

        public Table(Platform p) {
            for (String line : p.readLines("data/items.txt")) {
                String[] f = line.split("\\|", -1);
                if (f[0].equals("kind")) {
                    Item it = new Item(f);
                    byId[it.id] = it;
                } else if (f[0].equals("desc")) {
                    Item it = get(Integer.parseInt(f[1]));
                    if (it != null) for (int i = 0; i < 3; i++) it.desc[i] = f[2 + i];
                } else if (f[0].equals("look")) {
                    List<String[]> list = f[1].equals("potion") ? potionLooks : f[1].equals("scroll") ? scrollLooks
                            : f[1].equals("staff") ? staffLooks : ringLooks;
                    list.add(new String[]{f[3], f[4], f[5]});
                }
            }
        }

        public Item get(int id) { return id >= 0 && id < byId.length ? byId[id] : null; }

        private static int rr(Random r, int lo, int hi) {
            if (lo > hi) {
                int t = lo;
                lo = hi;
                hi = t;
            }
            return lo + (r.nextInt(32768) % (hi - lo + 1));
        }

        private static int rnd(Random r, int n) { return n <= 0 ? 0 : r.nextInt(32768) % n; }

        /** "Too strong for this floor": such gear is nearly always rolled again. */
        private static boolean deep(Random r, int stat, int floor, int luck) {
            return stat > floor / 2 + 5 && rr(r, 0, 100) < 105 - luck;
        }

        /** How many items a floor gets (0x41fa30). */
        public int countForFloor(Random r, int luck) {
            return rr(r, 3, 5) + luck / 6 - (luck < 3 ? 1 : 0);
        }

        /** Roll one floor item (0x4205f0). */
        public Thing roll(Random r, int floor, int luck) {
            for (int guard = 0; guard < 1000; guard++) {
                Thing t = make(r, category(r), floor, luck);
                if (t != null) return t;
            }
            return new Thing(get(BREAD));
        }

        /** What a monster is given to carry (0x4205f0 with mode 1): no chests, and food means nothing at all. */
        public Thing rollCarried(Random r, int floor, int luck) {
            for (int guard = 0; guard < 1000; guard++) {
                int cat = category(r, false);
                if (cat == FOOD) return null;
                Thing t = make(r, cat, floor, luck);
                if (t != null) return t;
            }
            return null;
        }

        /** Roll what a big chest holds: anything but gold or another chest. */
        public Thing rollForChest(Random r, int floor, int luck) {
            for (int guard = 0; guard < 1000; guard++) {
                int cat = category(r);
                if (cat == GOLD || cat == CHEST) continue;
                Thing t = make(r, cat, floor, luck);
                if (t != null) return t;
            }
            return new Thing(get(BREAD));
        }

        /** A ring's bonus: usually +1 to +n+3, sometimes -1 or -2 and cursed (0x41fac0). */
        private static void ringBonus(Random r, Thing t, int n) {
            if (rr(r, 0, n + 2) != 0) {
                t.plus = rr(r, 1, n + 3);
            } else {
                t.plus = rr(r, 0, 1) - 2;
                t.cursed = true;
            }
        }

        private int category(Random r) { return category(r, true); }

        private int category(Random r, boolean chests) {
            int cat;
            if (rr(r, 0, 99) < 20) {
                cat = GOLD;
            } else {
                while (true) {
                    if (rr(r, 0, 100) >= 70) {
                        int i = rr(r, 0, 99) / 10;
                        cat = i < 4 ? WEAPON : i < 9 ? ARMOUR : SHIELD;
                        break;
                    } else if (rr(r, 0, 100) < 60) {
                        cat = rr(r, 0, 100) >= 60 ? POTION : SCROLL;
                        break;
                    } else {
                        int v = rr(r, 0, 100);
                        if (v >= 45) {
                            cat = rr(r, 0, 100) >= 50 ? STAFF : RING;
                            break;
                        } else if (v < 35) {
                            cat = FOOD;
                            break;
                        } else if (rr(r, 0, 99) < 20) {
                            cat = GOLD;
                            break;
                        }
                    }
                }
            }
            if (rnd(r, 15) == 0 && chests) cat = CHEST;
            return cat;
        }

        /**
         * A weapon, armour or shield as its generator leaves it (0x420430, 0x4201f0, 0x420320): the kind, and its
         * plus or curse, with no element or magic name yet.
         */
        public Thing rollGear(Random r, int cat, int floor, int luck) { return makeRaw(r, cat, floor, luck); }

        private Thing make(Random r, int cat, int floor, int luck) {
            Thing t = makeRaw(r, cat, floor, luck);
            if (t != null) rollMagic(r, t);
            return t;
        }

        /**
         * The prefix roll's table (0x420f80): built two to a name with a slip that writes every second byte, so
         * of 40 draws one each gives ATK, DEF, INT, AGL and DEX, two give LUCK, and the rest nothing.
         */
        private static final int[] PREFIX_DRAW = new int[40];
        static {
            java.util.Arrays.fill(PREFIX_DRAW, -1);
            int[] names = {0, 1, 2, 3, 5, 6, 6};
            for (int i = 0; i < names.length; i++) PREFIX_DRAW[2 * i] = names[i];
        }

        /**
         * Element (0x420ec0) and magic name (0x420f80) for a weapon, armour or shield; a monster's carried piece
         * has both rolled a second time, so its +5 can be doubled or stand with no name.
         */
        public void rollMagic(Random r, Thing t) {
            if (!t.kind.equipment() || t.kind.id == 6) return;
            // element: none 72%, fire, water and wind 8% each, thunder 4%, unless the kind has its own
            if (t.kind.element == 255) {
                int e = rnd(r, 25);
                t.element = e < 2 ? 1 : e < 4 ? 2 : e < 6 ? 3 : e == 6 ? 4 : 0;
            }
            // a cursed piece loses its name and keeps any bonus; otherwise the draw names it, or clears the name
            if (t.cursed) {
                t.prefix = -1;
                return;
            }
            int v = PREFIX_DRAW[rnd(r, 40)];
            t.prefix = v;
            if (v == 0) t.atkBonus += 5;
            else if (v == 1) t.defBonus += 5;
            else if (v == 2) t.intBonus += 5;
            else if (v == 3) t.aglBonus += 5;
            else if (v == 5) t.dexBonus += 5;
        }

        private Thing makeRaw(Random r, int cat, int floor, int luck) {
            if (cat == GOLD) {
                Thing t = new Thing(get(GOLD_ID));
                t.count = rr(r, 4 * floor, 32 * floor);
                t.known = true;
                return t;
            }
            if (cat == FOOD) {
                Thing t = new Thing(get(rr(r, BREAD, MEAT)));
                t.count = rr(r, 0, 5) == 0 ? rr(r, 1, 3) : 1;
                t.known = true;
                return t;
            }
            if (cat == POTION) {
                int id;
                do {
                    id = 0;
                    for (int i = 0; i < 4 && id != 68; i++) id = rr(r, 66, 83);
                } while (id == 82);
                return new Thing(get(id));
            }
            if (cat == SCROLL) {
                int id;
                do {
                    id = rr(r, 97, 129);
                    if (rnd(r, 8) == 0) id = 101;
                } while (id >= 124);
                return new Thing(get(id));
            }
            if (cat == STAFF) {
                Thing t = new Thing(get(rr(r, 84, 96)));
                t.charges = rr(r, 1, 15);
                return t;
            }
            if (cat == CHEST) {
                Thing t = new Thing(get(rr(r, BIG_CHEST, SMALL_CHEST)));
                t.known = true;
                return t;
            }
            if (cat == RING) {
                Thing t = new Thing(get(rr(r, 49, 65)));
                int kind = t.kind.id - FIRST_RING, n = luck / 10;
                if (kind == 1) t.cursed = rr(r, 0, n + 4) < 2;
                else if (kind == 4 || kind == 6 || kind == 7 || kind == 11 || kind == 14 || kind == 15) ringBonus(r, t, n);
                else if (kind == 16) {
                    boolean bad = rr(r, 0, n + 3) == 0;
                    ringBonus(r, t, n);
                    t.cursed |= bad;
                }
                return t;
            }
            if (cat == WEAPON) {
                for (int guard = 0; guard < 1000; guard++) {
                    int id = rr(r, 1, 25);
                    if (id >= 23) continue;
                    Item k = get(id);
                    if (deep(r, k.atk, floor, luck)) continue;
                    if (id == 2 || id == 3 || id == 4 || id == 7 || id == 8) continue;
                    if (rnd(r, 14) == 0) id = 6;
                    if (rnd(r, 7) == 0 && (get(id).flags & 4) == 0) continue;
                    if (id == 6) {
                        // throwing knives come in a handful or a bundle
                        Thing knives = new Thing(get(6));
                        knives.count = rr(r, 0, 1) != 0 ? rr(r, 10, 20) : rr(r, 1, 10);
                        knives.known = true;
                        return knives;
                    }
                    Thing t = new Thing(get(id));
                    int v = rr(r, 0, 100);
                    if (v <= 16) {
                        for (int i = 0; i < 10; i++) if (rr(r, 0, 1) == 0) t.plus++;
                    } else if (v <= 32) {
                        t.plus = -1;
                        t.cursed = true;
                    }
                    return t;
                }
                return null;
            }
            if (cat == ARMOUR) {
                for (int guard = 0; guard < 1000; guard++) {
                    int id = rr(r, 26, 42);
                    if (deep(r, get(id).def, floor, luck)) continue;
                    int v = rr(r, 1, 100);
                    rr(r, 1, 4);
                    if (id >= 40) continue;
                    Thing t = new Thing(get(id));
                    if (id != 26 && id != 27) {
                        if (v <= 20) {
                            t.plus = -1;
                            t.cursed = true;
                        } else if (v <= 40) {
                            t.plus += rr(r, 0, 7);
                        }
                    }
                    return t;
                }
                return null;
            }
            if (cat == SHIELD) {
                rr(r, 43, 48);
                for (int guard = 0; guard < 1000; guard++) {
                    int id = rr(r, 43, 48);
                    if (deep(r, get(id).def, floor, luck)) continue;
                    if (id >= 46) continue;
                    Thing t = new Thing(get(id));
                    int v = rr(r, 0, 100);
                    if (v <= 20) {
                        t.plus = -1;
                        t.cursed = true;
                    } else if (v <= 40) {
                        t.plus += rr(r, 0, 7);
                    }
                    return t;
                }
                return null;
            }
            return null;
        }
    }
}
