#!/usr/bin/env python3
"""Build the art, music and data files the Android app needs into assets/.

Run by setup.py, which makes the work folder it reads: prepare_assets.py <work folder>

Writes:
  assets/img/<SHEET>.png   sprite sheet, 16 frames per row
  assets/img/<SHEET>.txt   line 1: cols cellW cellH scale offsetX offsetY
                           then one "width height" line per frame
  assets/img/title.png, credit.png
  assets/audio/eb01.mid .. eb12.mid
  assets/data/monsters.txt
  assets/audio/se/se01.wav ..   sound effects (see convert_sounds.py)
  assets/data/sounds.txt        which sound plays for which event

Character sheets (hero and monsters) are packed tight: each frame is cut
down to its own drawn area. Their .txt starts with "atlas <scale>" and has
one line per frame: where the piece is in the picture (x y w h), where its
corner sat in the original frame (x y), and that frame's own size (w h).

"scale" is 1 for the original art. If you replace a sheet with an upscaled
version (2x, 4x), set scale to match and the game draws it at the same
on-screen size.

Monster data comes from tools/monsters_from_exe.json, which
tools/read_monsters.py reads out of the two exes: all 44 monsters with
their names, hit points, attack, defence, evasion, hit bonus and
experience, and which monsters each of the 30 floors draws from. A
monster's sprite file is M<number>.V8. English names are the ones the
Japanese build itself uses (it shows monster names in English capitals).

Every floor tile set is copied; which floor uses which is decided in the
game code (Game.tileSetFor, from the exe's 0x415170).
"""
import json, os, shutil, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
FLOOR_SETS = ['BGA0', 'BGA1', 'BGA2', 'BGB0', 'BGB1', 'BGB2', 'BGC0', 'BGC1', 'BGD0', 'BGD1', 'BGD2',
              'BGE0', 'BGE1', 'BGF0', 'BGF1', 'BGF2', 'BGSP', 'BGSD']
TILE_SHEETS = FLOOR_SETS + ['BAR_FRM', 'BGITEM', 'ST_CON', 'IT_IC', 'SICON', 'MINI_MAP', 'FONT', 'WND_SQU', 'OPTION',
                           'CURSOR', 'MA_K']
# The original's interface art (RX2 files): every frame is copied as img/ui/NAME_NN.png.
UI_KEY = {'MN_ICON': 239}
UI_GROUPS = ['BOTTUN', 'BTNSYS', 'CAPTION', 'FRAME', 'MESBOX', 'MN_ICON', 'MN_MAT', 'OPTION', 'RANK', 'STARTUP', 'ST_BG',
             'TITLE', 'WND_CTL', 'WND_ETC', 'WND_ITEM', 'WND_SQU', 'WALL_S', 'WALL']
# the trainee in every outfit: weapon x100 + armour x10 + shield (see docs/classes_and_world.md 1.1)
_FULL = (0, 1, 10, 11, 20, 21, 100, 101, 110, 111, 120, 121, 200, 210, 220, 300, 301, 310, 311, 320, 321, 400, 410, 420)
HERO_SHEETS = (['P_M%03d' % n for n in _FULL] + ['P_F%03d' % n for n in _FULL]
               + ['P_T%03d' % n for n in (0, 1, 10, 11, 100, 101, 110, 111)]
               + ['P_A%03d' % n for n in (0, 10, 100, 110, 400, 410)] + ['P_W000', 'P_W030'])
# every monster in the exe's table
MONSTERS = list(range(44))

# English names for the item kinds the app uses. These are new translations
# of the game's Japanese names; the game itself has no English text.
ITEM_ENGLISH = {
    0: 'Elder Blaze', 1: 'Short Bow', 2: 'Dart', 3: 'Arrow', 4: 'Crossbow Bolt', 5: 'Crossbow',
    6: 'Dagger', 7: 'Spear', 8: 'Mace', 9: 'Long Sword', 10: 'Two-Handed Sword', 11: 'Katana', 12: 'Axe',
    13: 'Scimitar', 14: 'Falchion', 15: 'Silver Sabre', 16: 'Broadsword', 17: 'Ninja Sword', 18: 'Masamune',
    19: 'Gladius', 20: 'Excalibur', 21: 'Short Sword', 22: 'Great Axe', 23: 'Diabolic Blade',
    24: 'Shooting Star', 25: 'Critical Bow',
    26: 'Soft Leather Armour', 27: 'Hard Leather Armour', 28: 'Bronze Mail', 29: 'Ring Mail',
    30: 'Banded Mail', 31: 'Chain Mail', 32: 'Scale Mail', 33: 'Splint Mail', 34: 'Plate Mail',
    35: 'Crystal Plate Mail', 36: 'Dragon Scale Mail', 37: 'Cloak', 38: 'Mantle', 39: 'Robe',
    40: 'Guardian Armour', 41: 'Beast Leather Armour', 42: 'Crimson Mantle',
    43: 'Small Shield', 44: 'Kite Shield', 45: 'Large Shield', 46: 'Panic Deflection', 47: 'Frost Shield',
    48: 'Pyro Guard',
    66: 'Physical Force Potion', 67: 'Cure Force Potion', 68: 'Healing Potion', 69: 'Recovery Potion',
    70: 'Weakness Potion', 71: 'Maturity Potion', 72: 'Midnight Potion', 73: 'Hold Potion',
    74: 'Sense Enemy Potion', 75: 'Seek Item Potion', 76: 'Panic Potion', 77: 'Herb Potion',
    78: 'Lightning Speed Potion', 79: "Wizard's Eye Potion", 80: 'Invisibility Potion', 81: "Witch's Potion",
    82: 'Herb Potion', 83: 'Health Potion',
    130: 'Bread', 131: 'Meat', 132: 'Monster Meat', 134: 'Gold', 135: 'Large Chest', 136: 'Small Chest',
    49: 'Camouflage Ring', 50: 'Teleport Ring', 51: 'Regeneration Ring', 52: 'Satiety Ring', 53: 'Power Ring',
    54: 'Force Protection Ring', 55: 'Sonic Ring', 56: 'Gorgeous Ring', 57: "Wizard's Eye Ring",
    58: 'Rust Protection Ring', 59: 'Seeing Ring', 60: 'Protect Ring', 61: 'Stubbornness Ring',
    62: 'Levitation Ring', 63: 'Wise Man Ring', 64: "Rabbit's Foot Ring", 65: 'Relax Ring',
    84: 'Blink Wand', 85: 'Snail Wand', 86: 'Screaming Wand', 87: 'Volcanic Wand', 88: 'Polymorph Wand',
    89: 'Idaten Wand', 90: 'Drowsiness Wand', 91: 'Wind Bullet Wand', 92: 'Absorption Wand', 93: 'Oak Wand',
    94: 'Glacier Wand', 95: 'Cumulonimbus Wand', 96: 'Death Bring Wand',
    97: 'Survival Scroll', 98: 'Gorgon Gaze Scroll', 99: 'Sharpness Scroll', 100: 'Hard Shell Scroll',
    101: 'True Sight Scroll', 102: 'Teleport Scroll', 103: 'Dreaming Cradle Scroll', 104: 'Force Field Scroll',
    105: 'Blessing Scroll', 106: 'Alarm Scroll', 107: 'Rousing Scroll', 108: 'Map Scroll',
    109: 'Blank Paper', 110: 'Confusion Scroll', 111: 'Temper Scroll', 112: 'Repair Armour Scroll',
    113: 'Repair Shield Scroll', 114: 'Dreadnought Scroll', 115: 'War Maiden Scroll', 116: 'Heartlock Scroll',
    117: 'Trickster Scroll', 118: 'Shield Scroll', 119: 'Break Scroll', 120: 'Returning Scroll',
    121: 'Plasma Blast Scroll', 122: 'Critical Venom Scroll', 123: 'Purify Curse Scroll',
    124: 'Excellent Hit Scroll', 125: 'Dodge Scroll', 126: 'Durability Scroll', 127: 'Efficiency Scroll',
    128: 'Oil Coating Scroll', 129: 'Fortune Scroll',
}
# English for the game's own item descriptions (new translations of the Japanese).
ITEM_DESC_EN = {
    0: 'The mark of a great explorer.', 23: 'Hunger falls faster while you hold it.', 24: 'Wears out quickly.',
    25: 'Its attacks always hit.', 46: "Turns back the Medusa's special attack.", 47: 'Strong defence against fire.',
    48: 'Makes fire attacks harmless.',
    49: 'Sleeping enemies are less likely to wake.', 50: 'Teleports you whenever it likes.',
    51: 'HP comes back faster.', 52: 'Hunger falls more slowly.', 53: 'Raises attack (ATK).',
    54: 'Stops attack (ATK) from being lowered.', 55: 'Raises agility (AGL).', 56: 'A pretty ring.',
    57: 'Lets you see what cannot be seen.', 58: 'Protects you from rust.', 59: 'Helps you search.',
    60: 'Raises defence (DEF).', 61: 'Stops changes of condition.',
    62: 'Lifts you a little so traps do not catch you.', 63: 'Raises knowledge (INT).', 64: 'Brings good luck.',
    65: 'Fatigue (CH) recovers faster.',
    66: 'Raises attack (ATK).', 67: 'Restores attack (ATK) that was lost.', 68: 'Restores HP.',
    69: 'Restores a lot of HP and raises maximum HP by 1.', 70: 'Lowers attack (ATK).', 71: 'Raises your level by 1.',
    72: 'You cannot see around you for a while.', 73: 'You are paralysed for a while.',
    74: 'Shows where the monsters on this floor are.', 75: 'Shows where the items on this floor are.',
    76: 'You are confused for a while.', 77: 'Restores fatigue (CH).', 78: 'You act faster.',
    79: 'Lets you see what cannot be seen.', 80: 'Enemies cannot see you for a while.',
    81: 'You float a little for a while and traps do not catch you.', 82: 'Restores fatigue (CH).',
    83: 'You do not feel fatigue (CH) for a while.',
    84: 'Teleports an enemy.', 85: 'Slows an enemy.', 86: 'Confuses an enemy.', 87: 'Hurts an enemy with a bolt of fire.',
    88: 'Changes an enemy into another.', 89: 'Speeds an enemy up.', 90: 'Puts an enemy to sleep.',
    91: 'Hurts an enemy with a bolt of wind.', 92: "Takes away a monster's special attack.",
    93: 'A wooden wand. It does nothing.', 94: 'Hurts an enemy with a bolt of ice.',
    95: 'Hurts an enemy with a bolt of thunder.', 96: 'Kills an enemy at once.',
    97: 'Shows where the food on this floor is.', 98: 'Stops enemies from moving.', 99: 'Strengthens your weapon.',
    100: 'Strengthens your armour.', 101: 'Identifies an unidentified item.',
    102: 'Teleports you somewhere on this floor.', 103: 'Puts enemies to sleep.',
    104: 'Laid on the floor, it makes enemy attacks harmless.', 105: 'Lifts the curse on your equipment.',
    106: 'Brings a monster to this floor.', 107: 'Wakes sleeping enemies.', 108: 'A map of this floor.',
    109: 'Just a scrap of paper. It does nothing.', 110: 'Confuses enemies.',
    111: "Restores your weapon's durability.", 112: "Restores your armour's durability.",
    113: "Restores your shield's durability.", 114: 'Summons the demon Dreadnought to deal deadly damage.',
    115: "Summons the demon War Maiden to halve enemies' HP.", 116: 'Summons the demon Heartlock to kill at once.',
    117: 'Summons the demon Trickster to turn an enemy into an item.', 118: 'Strengthens your shield.',
    119: 'Destroys everything you have equipped.', 120: 'Escapes from the dungeon to the surface.',
    121: 'Deals thunder damage. A wizard also learns the spell.',
    122: 'Kills with deadly poison. A wizard also learns the spell.',
    123: 'Purifies the undead. A wizard also learns the spell.',
    124: 'Every weapon attack hits, until your level rises.', 125: 'Every enemy attack misses, until your level rises.',
    126: 'Weapon, armour and shield do not wear, until your level rises.',
    127: 'Doubles the experience you gain, until your level rises.', 128: 'Your armour will no longer rust.',
    129: 'Brings good luck.',
    130: 'Restores 50% of hunger (Hng) and fatigue (CH).', 131: 'Restores 100% of hunger (Hng) and fatigue (CH).',
    132: 'Restores hunger (Hng) and fatigue (CH) fully. May upset your stomach.',
}
# Two Chinese descriptions hold a character the Big5 decoder could not read; these are the repaired lines.
ITEM_DESC_ZH_FIX = {58: '保護身體不生鏽的戒指', 128: '所裝備的鎧甲不會生鏽。'}
# What staffs and rings are called until identified (the exe's lists are woods and
# gems; these are translations in the same order).
STAFF_LOOKS_EN = ['Avocado', 'Cherry', 'Eucalyptus', 'Bamboo', 'Poplar', 'Cedar', 'Kukui', 'Pine', 'Maple',
                  'Juniper', 'Birch', 'Pecan', 'Teak', 'Walnut']
RING_LOOKS_EN = ['Garnet', "Tiger's Eye", 'Lapis', 'Opal', 'Topaz', 'Emerald', 'Ruby', 'Black Agate', 'Sapphire',
                 'Jade', 'Diamond', 'Moonstone', 'Pearl', 'Zircon', 'Limestone', 'Marble', 'Lava Stone',
                 'Black Onyx', 'Fire Crystal']
# Scrolls go by made-up words; the English is the Japanese name spelled out in Latin letters.
KANA = {'ア': 'a', 'イ': 'i', 'ウ': 'u', 'エ': 'e', 'オ': 'o', 'カ': 'ka', 'キ': 'ki', 'ク': 'ku', 'ケ': 'ke', 'コ': 'ko',
        'サ': 'sa', 'シ': 'shi', 'ス': 'su', 'セ': 'se', 'ソ': 'so', 'タ': 'ta', 'チ': 'chi', 'ツ': 'tsu', 'テ': 'te',
        'ト': 'to', 'ナ': 'na', 'ニ': 'ni', 'ヌ': 'nu', 'ネ': 'ne', 'ノ': 'no', 'ハ': 'ha', 'ヒ': 'hi', 'フ': 'fu',
        'ヘ': 'he', 'ホ': 'ho', 'マ': 'ma', 'ミ': 'mi', 'ム': 'mu', 'メ': 'me', 'モ': 'mo', 'ヤ': 'ya', 'ユ': 'yu',
        'ヨ': 'yo', 'ラ': 'ra', 'リ': 'ri', 'ル': 'ru', 'レ': 're', 'ロ': 'ro', 'ワ': 'wa', 'ヲ': 'o', 'ン': 'n',
        'ガ': 'ga', 'ギ': 'gi', 'グ': 'gu', 'ゲ': 'ge', 'ゴ': 'go', 'ザ': 'za', 'ジ': 'ji', 'ズ': 'zu', 'ゼ': 'ze',
        'ゾ': 'zo', 'ダ': 'da', 'ヂ': 'ji', 'ヅ': 'zu', 'デ': 'de', 'ド': 'do', 'バ': 'ba', 'ビ': 'bi', 'ブ': 'bu',
        'ベ': 'be', 'ボ': 'bo', 'パ': 'pa', 'ピ': 'pi', 'プ': 'pu', 'ペ': 'pe', 'ポ': 'po', 'ヴ': 'vu',
        'ァ': 'a', 'ィ': 'i', 'ゥ': 'u', 'ェ': 'e', 'ォ': 'o', 'ャ': 'ya', 'ュ': 'yu', 'ョ': 'yo', 'ッ': '', 'ー': ''}


def romaji(text):
    out = ''.join(KANA.get(c, '') for c in text)
    return out.capitalize() if out else text


def look_table(md, title):
    """Rows of an appearance-name table in docs/items/items_tables.md: (number, Japanese, Chinese)."""
    start = md.index(title)
    end = len(md)
    for mark in ('\n### ', '\n## '):
        k = md.find(mark, start + 5)
        if k > 0:
            end = min(end, k)
    rows = []
    for line in md[start:end].splitlines():
        cells = [c.strip() for c in line.split('|')]
        if len(cells) >= 4 and cells[1].isdigit():
            rows.append((int(cells[1]), cells[2], cells[3]))
    return rows

# (English, Japanese, Chinese). Japanese and Chinese are the exe's tables
# at 0x46F7E8 / 0x46E784.
POTION_LOOKS = [
    ('Crimson Potion', '深紅色の薬', '深紅色的藥'), ('Blue Potion', '青色の薬', '藍色的藥'),
    ('Brown Potion', '茶褐色の薬', '茶褐色的藥'), ('Golden Potion', '金色の薬', '金色的藥'),
    ('Purple Potion', '紫色の薬', '紫色的藥'), ('Grey Potion', '灰色の薬', '灰色的藥'),
    ('Green Potion', '緑色の薬', '綠色的藥'), ('Flaxen Potion', 'アマ色の薬', '紅鐵色的藥'),
    ('Orange Potion', 'オレンジ色の薬', '橘色的藥'), ('Black Potion', '黒色の薬', '黑色的藥'),
    ('White Potion', '白色の薬', '白色的藥'), ('Clear Potion', '透明色の薬', '透明色的藥'),
    ('Pink Potion', 'ピンク色の薬', '粉紅色的藥'), ('Chequered Potion', '格子の薬', '格子的藥'),
    ('Silver Potion', '銀色の薬', '銀色的藥'), ('Bronze Potion', '青銅色の薬', '青銅色的藥'),
    ('Dark Green Potion', '深緑色の薬', '深綠色的藥'), ('Yellow-Green Potion', '黄緑色の薬', '黃綠色的藥'),
]

# Event -> sound effect, traced in E_Blaze1.exe (Chinese 1.00 build).
#
# How the exe plays sounds: PlaySound on a table of 28 preloaded slots
# (player at 0x450a60, table at 0x49a5a0). 0x41cdc0 fills the slots:
#   slots 1-7 = se01-se07, 8 = se39, 9 = se40, 10 = se48, 11-16 = se52-se57,
#   17-21 = se13-se17, 22 = se25, 23 = se82, 24 = se42.
# 0x41cd70(n) loads seNN into slot 0 and plays it, for everything else.
#
# Confirmed by the code around each call:
#   0x41cf40  an attack's sound, by who strikes (re-read 2026-12-18): se07 miss, se39 no damage;
#             novice, fighter, thief: se01, or se82 for a critical hit, with or without a weapon;
#             archer: se02 with a bow, else se01; wizard: se03; the companion: se48
#   0x41d0e0  a monster's attack: se06 hit, se07 no damage, se39 miss; se42 for a critical (0x40ffdd)
#   0x41d1a0  menu sounds se13-se17; se15 is the one menus use most
#   se43      as the "Go downstairs?" prompt appears
#   se26 status ailment, se09 hunger, se59 item breaks, se28 curse,
#   se81 something stolen or not enough CH, se98 title awarded,
#   se46c / se46d the hero's death cry, se60-se63 long jingles
# A monster dying: a killing blow sounds like any other hit; then the sweep
# that takes the dead away (0x40db90) plays each kind's cry through 0x41d120
# (table 0x46dd38: slots 11-16, se52-se57). Found 2026-12-18.
SOUND_EVENTS = [('menu', 'se15'), ('hit', 'se01'), ('hit_weapon', 'se02'), ('hungry', 'se09'), ('broken', 'se59'),
                ('no_damage', 'se07'), ('ailment', 'se26'), ('cursed', 'se28'), ('miss', 'se39'), ('rust', 'se08'), ('hurt', 'se06'),
                ('stairs', 'se43'),
                # monsters' specials and traps, from the calls beside each handler (docs/monsters/monster_behaviour.md):
                # 0x41cd70(0x21) Imp, (0x17) Drake and Dragon breath, (0x18) Ice Monster, (0x51) theft,
                # (0x39) trap door, slot 5 leg trap, (0x12) sleeping fog, (0x4e) the Demon's spell,
                # (0x56) the King Dragon's breath.
                ('spell', 'se33'), ('breath', 'se23'), ('ice', 'se24'), ('stolen', 'se81'), ('trapdoor', 'se57'), ('fall', 'se44'),
                ('legtrap', 'se05'), ('fog', 'se18'), ('spell_demon', 'se78'), ('breath_king', 'se86'),
                ('hit_critical', 'se82'), ('hit_wizard', 'se03'), ('hit_mate', 'se48'),
                # a monster's critical blow (0x40ffdd: slot 24) and each kind's death cry (0x41d120: slots 11-16)
                ('hit_hard', 'se42'), ('die_11', 'se52'), ('die_12', 'se53'), ('die_13', 'se54'), ('die_14', 'se55'),
                ('die_15', 'se56'), ('die_16', 'se57'),
                # each of the wizard's 17 spells as it is cast (0x44dcc0, table 0x480738, played through 0x41cd70)
                ('cast_0', 'se84'), ('cast_1', 'se83'), ('cast_2', 'se66'), ('cast_3', 'se69'), ('cast_4', 'se72'),
                ('cast_5', 'se75'), ('cast_6', 'se67'), ('cast_7', 'se70'), ('cast_8', 'se73'), ('cast_9', 'se76'),
                ('cast_10', 'se71'), ('cast_11', 'se74'), ('cast_12', 'se77'), ('cast_13', 'se78'), ('cast_14', 'se79'),
                ('cast_15', 'se38'), ('cast_16', 'se80'),
                # a holy circle used: sound 0x63 (0x407de5)
                ('holy', 'se99'),
                # Menu sounds: 0x41d1a0(n) plays se13 + n. From the title menu's code (0x40c377..0x40c71f): n = 0
                # as the cursor moves, 4 on choosing an entry, 1 on the way back; 2 is used most (25 of 60 calls),
                # for ordinary presses. Which is which is read from those few places only: UNCERTAIN.
                ('menu_move', 'se13'), ('menu_back', 'se14'), ('menu_start', 'se17'),
                # the hero's death: sound 0x2d (0x44e680)
                ('death', 'se45'),
                # an adventurer's death cry: SE46C, or SE46D for Fei (docs/adventurers.md 5.3)
                ('cry', 'se46c'), ('cry_fei', 'se46d'),
                # a thrown item leaving the hand: 0x41cd70(0x1b) (0x41d1c0)
                ('throw', 'se27'),
                # a new title that is not a bad one: 0x41cd70(0x62) (a bad one plays SE28, the curse sound)
                ('title', 'se98'),
                # the companion's abilities (0x44e010): 0x3a as it casts; on landing earth 0x42, fire 0x20,
                # ice 0x22, wind 0x23, thunder 0x21, anything else 0x12
                ('mate_cast', 'se58'), ('bolt_0', 'se66'), ('bolt_1', 'se32'), ('bolt_2', 'se34'), ('bolt_3', 'se35'),
                ('bolt_4', 'se33'), ('mate_spell', 'se18'),
                # stairs: 0x2b as the question appears, 0x0c on going down; 0x55 on picking up the Elder Blaze
                ('descend', 'se12'), ('blaze', 'se85'),
                # a chest opens with 0x31; picking up is preloaded slot 0x16, which is se25 (0x41d230, 0x41cf04)
                ('chest', 'se49'), ('pickup', 'se25')]

def write_plain(v8, src, img, name):
    frames = v8.read_v8(os.path.join(src, 'game', 'GRP', name + '.V8'))
    cw = max(f[0] for f in frames)
    ch = max(f[1] for f in frames)
    with open(os.path.join(img, name + '.txt'), 'w') as f:
        f.write('%d %d %d 1 0 0\n' % (min(16, len(frames)), cw, ch))
        for fr in frames:
            f.write('%d %d\n' % (fr[0], fr[1]))
    shutil.copyfile(os.path.join(src, 'png', name + '.png'), os.path.join(img, name + '.png'))
    print(name, len(frames), 'frames')


def write_still(v8, src, img, name, lut):
    """How a person looks who cannot act (0x44b23b): the first standing frame of each direction, then the first hurt
    frame of each, which is for the frozen; every colour goes to the same step of the blue ramp (table 0x493a0c)."""
    blue = [lut[0x30 + (i & 15)] for i in range(256)]
    write_trimmed(v8, src, img, 'STILL_' + name, blue, source=name,
                  pick=[64 + 8 * d for d in range(8)] + [192 + 8 * d for d in range(8)])


def write_trimmed(v8, src, img, name, lut, source=None, pick=None):
    """A character sheet packed tight: every frame is cut down to its own
    drawn area and the pieces are laid out in rows. The .txt lists, for each
    frame, where its piece is in the picture and where it sat in the frame."""
    v8_path = os.path.join(src, 'game', 'GRP', (source or name) + '.V8')
    png_path = os.path.join(img, name + '.png')
    if os.path.exists(png_path) and os.path.exists(os.path.join(img, name + '.txt')) \
            and os.path.getmtime(png_path) > max(os.path.getmtime(v8_path), os.path.getmtime(__file__)):
        return
    frames = [(w, h, bytes(pix), bytes(mask)) for w, h, pix, mask in v8.read_v8(v8_path)]
    if pick:
        frames = [frames[i] for i in pick]
    boxes = []
    for w, h, pix, mask in frames:
        x0 = y0 = 1 << 30
        x1 = y1 = -1
        for y in range(h):
            row = mask[y * w:(y + 1) * w]
            left = len(row) - len(row.lstrip(b'\0'))
            if left == len(row):
                continue
            y0 = min(y0, y); y1 = max(y1, y)
            x0 = min(x0, left)
            x1 = max(x1, len(row.rstrip(b'\0')) - 1)
        boxes.append((x0, y0, x1 - x0 + 1, y1 - y0 + 1) if x1 >= 0 else (0, 0, 0, 0))
    area = sum(b[2] * b[3] for b in boxes)
    W = 512
    while W < 4096 and W * W < area * 1.15:
        W *= 2
    # rows of pieces, each row as tall as its tallest piece
    place, x, y, row_h = [], 0, 0, 0
    for bx, by, bw, bh in boxes:
        if x + bw > W:
            x, y, row_h = 0, y + row_h, 0
        place.append((x, y))
        x += bw
        row_h = max(row_h, bh)
    H = y + row_h
    out = bytearray(W * H * 4)
    channel = [bytes(lut[i][c] for i in range(256)) for c in range(3)]
    opaque = bytes([0] + [255] * 255)
    for (w, h, pix, mask), (bx, by, bw, bh), (ox, oy) in zip(frames, boxes, place):
        for y in range(bh):
            a = (by + y) * w + bx
            shown = mask[a:a + bw].translate(opaque)
            o = ((oy + y) * W + ox) * 4
            end = o + 4 * bw
            # colour only where the mask is set, so the rest stays zero and packs well
            for c in range(3):
                plane = pix[a:a + bw].translate(channel[c])
                out[o + c:end:4] = bytes(p & m for p, m in zip(plane, shown))
            out[o + 3:end:4] = shown
    v8.write_png(png_path, W, H, bytes(out))
    with open(os.path.join(img, name + '.txt'), 'w') as f:
        f.write('atlas 1\n')
        for (w, h, _, _), (bx, by, bw, bh), (ox, oy) in zip(frames, boxes, place):
            # the original frame's size comes last: the game hangs a figure by the centre of its frame
            f.write('%d %d %d %d %d %d %d %d\n' % (ox, oy, bw, bh, bx, by, w, h))
    print(name, len(frames), 'frames packed into %dx%d' % (W, H))


def write_pad(v8, src, img):
    """The direction pad's stone face (WND_CTL.RX2 frame 0) cut out along the stone: the sand between its points
    belongs to the original's little window and is made see-through, so the pad lies on the play view as a star.
    Its gems (WND_CTL.V8: 0 at rest, 1-8 pointed at, 9-16 held) go beside it as an ordinary sheet."""
    import rx2_v10_to_png as rxk
    base = v8.read_wpp(os.path.join(src, 'game', 'GRP', 'WR2_PDAT.WPP'))
    own, frames = rxk.read_rx2(open(os.path.join(src, 'game', 'GRP', 'WND_CTL.RX2'), 'rb').read())
    pal = list(base)
    if own:
        for k in range(own[0], own[1] + 1):
            pal[k] = tuple(own[2][(k - own[0]) * 3:(k - own[0]) * 3 + 3])
    w, h, _, packed = frames[0]
    pix = rxk.decode_rx2_frame(packed, w * h)
    # sand is yellow, stone is grey: walk in from the picture's edge over the sand only
    sand = [pal[c][0] - pal[c][2] >= 24 for c in pix]
    out, todo = set(), []
    for k in range(w):
        todo += [k, (h - 1) * w + k]
    for k in range(h):
        todo += [k * w, k * w + w - 1]
    while todo:
        k = todo.pop()
        if k in out or not sand[k]:
            continue
        out.add(k)
        x, y = k % w, k // w
        if x: todo.append(k - 1)
        if x < w - 1: todo.append(k + 1)
        if y: todo.append(k - w)
        if y < h - 1: todo.append(k + w)
    rgba = b''.join(b'\0\0\0\0' if k in out else bytes(pal[c]) + b'\xff' for k, c in enumerate(pix))
    v8.write_png(os.path.join(img, 'pad.png'), w, h, rgba)
    write_plain(v8, src, img, 'WND_CTL')
    print('pad', len(out), 'of', w * h, 'made see-through')


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    src = sys.argv[1]
    import v8_to_png as v8

    img = os.path.join(ROOT, 'assets', 'img')
    audio = os.path.join(ROOT, 'assets', 'audio')
    data = os.path.join(ROOT, 'assets', 'data')
    for d in (img, audio, data):
        os.makedirs(d, exist_ok=True)

    lut = [bytes(c) + b'\xff' for c in v8.read_wpp(os.path.join(src, 'game', 'GRP', 'WR2_PDAT.WPP'))]
    for name in TILE_SHEETS:
        write_plain(v8, src, img, name)
    for name in HERO_SHEETS + ['M%03d' % i for i in MONSTERS]:
        write_trimmed(v8, src, img, name, lut)
    # arrows, knives and the wizard's spell pictures (0x44b75e draws them, centred like the figures)
    write_trimmed(v8, src, img, 'EFCT', lut)
    # the companion's sheet is stored as monster 900 so the game can treat it alike
    write_trimmed(v8, src, img, 'M900', lut, source='SQU000')
    # the companion's five shapes (it starts as SQU000)
    for n in range(5):
        write_trimmed(v8, src, img, 'SQU00%d' % n, lut)
    # the hero's death, one sheet per class
    for n in range(5):
        write_trimmed(v8, src, img, 'DEAD00%d' % n, lut)
    # the other adventurers: rival, merchant, scholar, magician, wanderer, shopkeeper
    for n in range(6):
        write_trimmed(v8, src, img, 'N00%d' % n, lut)
    # the same people paralysed, frozen, asleep or in a leg trap
    for name in HERO_SHEETS + ['SQU00%d' % n for n in range(5)] + ['N00%d' % n for n in range(6)]:
        write_still(v8, src, img, name, lut)
    # small marks beside a figure: 0-2 asleep, 3-5 confused
    write_plain(v8, src, img, 'EF_NM')

    shutil.copyfile(os.path.join(src, 'decoded', 'rx2', 'TITLE_00.png'), os.path.join(img, 'title.png'))
    shutil.copyfile(os.path.join(src, 'decoded', 'rx2', 'CREDIT_00.png'), os.path.join(img, 'credit.png'))
    shutil.copyfile(os.path.join(src, 'decoded', 'rx2', 'ED_00.png'), os.path.join(img, 'ending.png'))
    # Interface art: the control panel, status panel, message box, blank stone bar.
    for rx2, name in (('WND_ETC_01', 'status'), ('MESBOX_00', 'msgbox'), ('WND_ETC_00', 'stone'),
                      ('BTNSYS_04', 'btn_item')):
        shutil.copyfile(os.path.join(src, 'decoded', 'rx2', rx2 + '.png'), os.path.join(img, name + '.png'))
    write_pad(v8, src, img)
    # pictures of text: the HELP overlay (HELP.V10) and the prologue scroll (ST_TEXT.V10), one per build's
    # language; the English ones are made by tools/MakeEnglishPictures.java
    # (HELP's text and the Chinese words on the buttons and panels: run tools/MakeChinesePictures.java after this)
    shutil.copyfile(os.path.join(src, 'decoded', 'v10', 'ST_TEXT_00.png'), os.path.join(img, 'prologue_zh.png'))
    shutil.copyfile(os.path.join(src, 'decoded', 'v10', 'ED_00.png'), os.path.join(img, 'ending_text_zh.png'))
    import rx2_v10_to_png as rxv
    for stem, out in (('ST_TEXT', 'prologue_jp'), ('ED', 'ending_text_jp')):
        d = open(os.path.join(src, 'game-jp', 'GRP', stem + '.V10'), 'rb').read()
        if d[:2] == b'D1':
            d = rxv.unpack_d1(d)
        pal, frames = rxv.read_v10(d)[0]
        w, h, packed = frames[0]
        rxv.write_png(os.path.join(img, out + '.png'), w, h, rxv.decode_v10_frame(w, h, packed, pal))
    ui = os.path.join(img, 'ui')
    os.makedirs(ui, exist_ok=True)
    copied = 0
    for name in sorted(os.listdir(os.path.join(src, 'decoded', 'rx2'))):
        if name.endswith('.png') and name.rsplit('_', 1)[0] in UI_GROUPS and name != 'TITLE_00.png':
            shutil.copyfile(os.path.join(src, 'decoded', 'rx2', name), os.path.join(ui, name))
            copied += 1
    # pieces the game draws with a see-through colour that the file itself does not declare:
    # palette index 239, pure green, behind the equipment icons
    import rx2_v10_to_png as rxk
    base = v8.read_wpp(os.path.join(src, 'game', 'GRP', 'WR2_PDAT.WPP'))
    for stem, key in UI_KEY.items():
        own, frames = rxk.read_rx2(open(os.path.join(src, 'game', 'GRP', stem + '.RX2'), 'rb').read())
        pal = list(base)
        if own:
            for k in range(own[0], own[1] + 1):
                pal[k] = tuple(own[2][(k - own[0]) * 3:(k - own[0]) * 3 + 3])
        for n, (w, h, _, packed) in enumerate(frames):
            pix = rxk.decode_rx2_frame(packed, w * h)
            rgba = bytearray(w * h * 4)
            for k, c in enumerate(pix):
                if c != key:
                    rgba[k * 4:k * 4 + 4] = bytes(pal[c]) + b'\xff'
            v8.write_png(os.path.join(ui, '%s_%02d.png' % (stem, n)), w, h, bytes(rgba))
    # sizes of the pieces, read from each PNG header, so the game can place them without loading them
    import struct
    with open(os.path.join(ui, 'sizes.txt'), 'w') as f:
        for name in sorted(os.listdir(ui)):
            if name.endswith('.png'):
                head = open(os.path.join(ui, name), 'rb').read(24)
                f.write('%s %d %d\n' % ((name[:-4],) + struct.unpack('>II', head[16:24])))
    print('interface pieces', copied)

    # Launcher icon: the hero, twice life size, on a piece of the title
    # screen's red background.
    import rx2_v10_to_png as rx
    pal = v8.read_wpp(os.path.join(src, 'game', 'GRP', 'WR2_PDAT.WPP'))
    _, title_frames = rx.read_rx2(open(os.path.join(src, 'game', 'GRP', 'TITLE.RX2'), 'rb').read())
    tw, th, _, tdata = title_frames[0]
    pix = rx.decode_rx2_frame(tdata, tw * th)
    size, bx, by = 144, 484, 196
    icon = bytearray()
    for y in range(size):
        for x in range(size):
            icon += bytes(pal[pix[(by + y) * tw + bx + x]]) + b'\xff'
    fw, fh, fpix, fmask = v8.read_v8(os.path.join(src, 'game', 'GRP', 'P_M000.V8'))[64 + 32]
    for y in range(fh):
        for x in range(fw):
            if not fmask[y * fw + x]:
                continue
            colour = bytes(pal[fpix[y * fw + x]]) + b'\xff'
            for dy in range(2):
                for dx in range(2):
                    ix, iy = (x - 120) * 2 + size // 2 + dx, y * 2 + 8 + dy
                    if 0 <= ix < size and 0 <= iy < size:
                        icon[(iy * size + ix) * 4:(iy * size + ix) * 4 + 4] = colour
    res = os.path.join(ROOT, 'android', 'res', 'mipmap-xxhdpi')
    os.makedirs(res, exist_ok=True)
    v8.write_png(os.path.join(res, 'ic_launcher.png'), size, size, bytes(icon))

    bgm = os.path.join(src, 'game', 'BGM')
    for name in sorted(os.listdir(bgm)):
        if name.upper().endswith('.MID'):
            shutil.copyfile(os.path.join(bgm, name), os.path.join(audio, name.lower()))

    table = json.load(open(os.path.join(src, 'text', 'monsters_from_exe.json'), encoding='utf-8'))
    with open(os.path.join(data, 'monsters.txt'), 'w', encoding='utf-8') as f:
        f.write('# All from the exe (tools/read_monsters.py).\n')
        f.write('# monster|number|HP|ATK|DEF|evasion|hit bonus|EXP|element|flags (hex)|English|Japanese build|Chinese build|flags2 (hex)|move (hex)|b3a\n')
        for m in table['monsters']:
            f.write('monster|%d|%d|%d|%d|%d|%d|%d|%d|%x|%s|%s|%s|%x|%x|%d\n' % (
                m['id'], m['hp'], m['atk'], m['def'], m['eva'], m['hit'], m['exp'], m['element'], m['flags'],
                m['en'], m['ja'], m['zh'], m['flags2'], m['move'], m['b3a']))
        f.write('# The companion is not in that table: its numbers come from its own record and curves (Companion.java).\n')
        f.write('monster|900|20|9|11|11|0|0|0|0|Squire|スクワイヤ|伙伴|0|0|1\n')
        f.write('# floor|number|the monsters that floor draws from\n')
        for n, row in enumerate(table['spawn']):
            f.write('floor|%d|%s\n' % (n + 1, ','.join(str(i) for i in row if i != 255)))
    print('monsters:', len(table['monsters']))

    # Items: every kind from the exe's master table (docs/items/items.json),
    # with English names added here. The potions' unidentified names follow.
    kinds = json.load(open(os.path.join(src, 'text', 'items.json'), encoding='utf-8'))
    with open(os.path.join(data, 'items.txt'), 'w', encoding='utf-8') as f:
        f.write('# kind|id|category|floor frame|icon|ATK|DEF|flags (hex)|price|English (new)|Japanese (exe)|Chinese (exe)|DEX|INT|AGL|element (255 = rolled)\n')
        for k in kinds:
            fl = k['fields']
            en = ITEM_ENGLISH.get(k['index'], k['ja'])
            f.write('kind|%d|%d|%d|%d|%d|%d|%x|%d|%s|%s|%s|%d|%d|%d|%d\n' % (
                k['index'], k['category_id'], fl['floor_pic_0x32'], fl['icon_subtype_0x33'], fl['atk_0x34'],
                fl['def_0x35'], fl['flags_0x40'] & 0xffffffff, fl['price_0x44'], en, k['ja'], k['zh'],
                fl['dex_0x36'], fl['int_0x37'], fl['agl_0x38'], fl['element_0x3e']))
        f.write('# desc|id|English (new)|Japanese (exe)|Chinese (exe): the description shown in the item list\n')
        for k in kinds:
            if k['index'] in ITEM_DESC_EN:
                f.write('desc|%d|%s|%s|%s\n' % (k['index'], ITEM_DESC_EN[k['index']], k['ja_desc'],
                                              ITEM_DESC_ZH_FIX.get(k['index'], k['zh_desc'])))
        f.write('# look|group|number|English (new)|Japanese (exe)|Chinese (exe): what a thing is called until identified\n')
        for n, (en, ja, zh) in enumerate(POTION_LOOKS):
            f.write('look|potion|%d|%s|%s|%s\n' % (n, en, ja, zh))
        md = open(os.path.join(src, 'text', 'looks.md'), encoding='utf-8').read()
        for n, ja, zh in look_table(md, '### scroll appearance names'):
            f.write('look|scroll|%d|%s Scroll|%s|%s\n' % (n, romaji(ja.replace('の巻き物', '')), ja, zh))
        for n, ja, zh in look_table(md, '### staff/wand appearance names'):
            f.write('look|staff|%d|%s Staff|%s|%s\n' % (n, STAFF_LOOKS_EN[n], ja, zh))
        for n, ja, zh in look_table(md, '### ring appearance names'):
            f.write('look|ring|%d|%s Ring|%s|%s\n' % (n, RING_LOOKS_EN[n], ja, zh))

    # The Chinese build's names and descriptions that were gone over against the Japanese (docs/chinese_wording.md)
    words = json.load(open(os.path.join(src, 'text', 'chinese_wording.json'), encoding='utf-8'))
    for name, tag, col, new in (('items.txt', 'kind', 11, words['items']), ('items.txt', 'desc', 4, words['descriptions']),
                                ('items.txt', 'look', 5, words['looks']), ('monsters.txt', 'monster', 12, words['monsters'])):
        with open(os.path.join(data, name), encoding='utf-8') as f:
            rows = [r.split('|') for r in f.read().split('\n')]
        for r in rows:
            if r[0] == tag:
                r[col] = new.get(r[col] if tag == 'look' else r[1], r[col])
        with open(os.path.join(data, name), 'w', encoding='utf-8') as f:
            f.write('\n'.join('|'.join(r) for r in rows))

    # Inventory icons: MN_ICON frames 0-16. Their pure green background is
    # the transparent colour.
    _, icon_frames = rx.read_rx2(open(os.path.join(src, 'game', 'GRP', 'MN_ICON.RX2'), 'rb').read())
    for n in range(17):
        w, h, _, fdata = icon_frames[n]
        px = rx.decode_rx2_frame(fdata, w * h)
        rgba = bytearray()
        for c in px:
            col = tuple(pal[c])
            rgba += bytes(col) + (b'\x00' if col == (0, 255, 0) else b'\xff')
        v8.write_png(os.path.join(img, 'icon_%02d.png' % n), w, h, bytes(rgba))

    # Sound effects, decoded to plain WAV, and which one plays for which event.
    sys.argv = [sys.argv[0], os.path.join(src, 'game', 'SE'), os.path.join(audio, 'se')]
    sys.path.insert(0, HERE)
    import convert_sounds
    names = [n for n, _ in convert_sounds.main()]
    with open(os.path.join(data, 'sounds.txt'), 'w', encoding='utf-8') as f:
        f.write('# use|event|sound. Traced from the exe; see tools/prepare_assets.py.\n')
        for event, name in SOUND_EVENTS:
            f.write('use|%s|%s\n' % (event, name))
        f.write('list|%s\n' % ','.join(names))
    print('sounds:', len(names))


if __name__ == '__main__':
    main()
