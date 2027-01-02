"""wz/ + MySQL + config.yaml -> website/data/*.json (contract: README.md)."""
import datetime
import hashlib
import html
import json
import math
import os
import re
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from functools import reduce
from itertools import count
from multiprocessing import Pool
from pathlib import Path

WEB = Path(__file__).resolve().parent
ROOT = WEB.parent
WZ = ROOT / "wz"
JAVA = ROOT / "src/main/java"
SCRIPTS = ROOT / "scripts"
DATA = WEB / "data"
MYSQL = r"C:\Program Files\MySQL\MySQL Server 9.4\bin\mysql.exe"
TABLES = ["drop_data", "drop_data_global", "reactordrops", "shops", "shopitems", "makercreatedata", "makerrecipedata"]
PARSED_JAVA = ["constants/inventory/ItemConstants.java", "constants/id/ItemId.java", "constants/game/GameConstants.java"]
WORKERS = 6


def read(path):
    return Path(path).read_text(encoding="utf-8", errors="replace")


# ---------- config + db ----------

def config():
    text = read(ROOT / "config.yaml")

    def get(key, default=""):
        m = re.search(rf'^[ \t-]*{key}:[ \t]*(?:"([^"]*)"|([^\s#]*))', text, re.M)
        return (m.group(1) if m.group(1) is not None else m.group(2)) if m else default

    # first occurrence = world 0
    rates = {k: int(get(f"{k}_rate", "1")) for k in ("exp", "meso", "drop", "quest")}
    rates["boss"] = int(get("boss_drop_rate", "1"))
    return {
        "rates": rates,
        "db": (get("DB_HOST"), get("DB_USER"), get("DB_PASS"),
               (re.search(r":3306/(\w+)", text) or [0, "cosmic"])[1]),
        "quest_rate_on": get("USE_QUEST_RATE") == "true",
        "multi_equip": get("USE_MULTIPLE_SAME_EQUIP_DROP") == "true",
    }


_ESCAPES = {"n": "\n", "t": "\t", "0": "\0", "\\": "\\"}


def query(sql, db=None, timeout=60):
    host, user, password, name = db or config()["db"]
    r = subprocess.run(
        [MYSQL, "-h", host, "-u", user, "--batch", "--skip-column-names", "--default-character-set=utf8mb4",
         "--connect-timeout=5", name, "-e", sql],
        capture_output=True, timeout=timeout, env={**os.environ, "MYSQL_PWD": password})
    if r.returncode:
        raise RuntimeError("mysql: " + r.stderr.decode("utf-8", "replace").strip()[:300])
    out = r.stdout.decode("utf-8", "replace").replace("\r\n", "\n")
    return [[re.sub(r"\\(.)", lambda m: _ESCAPES.get(m[1], m[1]), c) if "\\" in c else c for c in line.split("\t")]
            for line in out.split("\n") if line]


def ints(sql, db):
    return [[int(c) for c in row] for row in query(sql, db)]


def signature():
    """Changes whenever the source of data/ does."""
    newest, count = 0, 0
    dirs = [WZ / d for d in ("String.wz", "Mob.wz", "Item.wz", "Character.wz", "Map.wz/Map", "Quest.wz")]
    dirs += [SCRIPTS, JAVA / "server/gachapon"]
    while dirs:
        with os.scandir(dirs.pop()) as entries:
            for e in entries:
                if e.is_dir():
                    dirs.append(e.path)
                else:
                    count += 1
                    newest = max(newest, e.stat().st_mtime_ns)
    files = [ROOT / "config.yaml", Path(__file__)] + [JAVA / f for f in PARSED_JAVA]
    parts = [newest, count] + [f.stat().st_mtime_ns for f in files]
    parts += query("CHECKSUM TABLE " + ",".join(TABLES))
    return hashlib.sha1(repr(parts).encode()).hexdigest()


# ---------- wz parsing ----------

def tree(el):
    return {c.get("name"): tree(c) if c.tag == "imgdir" else c.get("value") for c in el}


def sections(text, names):
    """Top-level imgdirs of one .img.xml, without parsing the rest of the file."""
    found = {}
    for m in re.finditer(rf'^  <imgdir name="({names})">.*?^  </imgdir>', text, re.M | re.S):
        found[m[1]] = tree(ET.fromstring(m[0]))
    return found


def whole(path):
    return tree(ET.parse(path).getroot())


def num(d, key, default=0):
    try:
        return int(float(d.get(key, default)))
    except (TypeError, ValueError):
        return default


def parse_map(path):
    text = read(path)
    s = sections(text, "info")
    info = s.get("info", {})
    link = info.get("link")
    if link:
        i = int(link)
        text = read(WZ / f"Map.wz/Map/Map{i // 100000000}/{i:09d}.img.xml")
    s = sections(text, "life|portal|miniMap|reactor")
    mobs, npcs = Counter(), []
    for life in s.get("life", {}).values():
        if life.get("type") == "m":
            mobs[int(life["id"]), num(life, "mobTime")] += 1
        elif life.get("type") == "n" and not num(life, "hide"):
            npcs.append([int(life["id"]), num(life, "x"), num(life, "y")])
    map_id = int(Path(path).name[:9])
    mini = s.get("miniMap", {})
    return map_id, {
        "mark": info.get("mapMark") if info.get("mapMark") != "None" else None,
        "town": num(info, "town"),
        "ret": num(info, "returnMap", 999999999),
        "bgm": info.get("bgm"),
        "mini": {k: num(mini, n) for k, n in (("w", "width"), ("h", "height"), ("cx", "centerX"),
                                              ("cy", "centerY"), ("mag", "mag"))} if "width" in mini else None,
        "portals": [[num(p, "x"), num(p, "y"), num(p, "tm")] for p in s.get("portal", {}).values()
                    if num(p, "tm", 999999999) not in (999999999, map_id)],
        "npcs": npcs,
        "mobs": [[mob, n, t] for (mob, t), n in sorted(mobs.items(), key=lambda x: -x[1])],
        "reactors": sorted({int(r["id"]) for r in s.get("reactor", {}).values() if r.get("id")}),
    }


def parse_mob(path):
    return int(Path(path).name.split(".")[0]), sections(read(path), "info").get("info", {})


def parse_equip(path):
    name = Path(path).name.split(".")[0]
    return [(int(name), sections(read(path), "info").get("info", {}))]


def parse_item_group(path):
    root = ET.parse(path).getroot()
    if Path(path).parent.name == "Pet":
        return [(int(Path(path).name.split(".")[0]), tree(root).get("info", {}))]
    out = []
    for item in root:
        info = item.find("imgdir[@name='info']")
        out.append((int(item.get("name")), tree(info) if info is not None else {}))
    return out


# ---------- text codes ----------

def resolver(names):
    """names: {code letter: {id: name}}"""
    def code(m):
        kind, i = m[1], int(m[2])
        if kind in "ca":  # progress counters
            return "\0"
        if kind in "Rx":
            return "0"
        if kind in "ivsfw":
            return ""
        name = names.get(kind, {}).get(i, "")
        return f"\1{name}\2" if name and kind in "tzoM" else name

    def resolve(text, needed=frozenset()):
        if not text:
            return ""
        text = text.replace("\\r", "").replace("\\n", "\n").replace("\\t", " ").replace("\r", "")
        text = re.sub(r"#h[^#\n]{0,3}#", "adventurer", text)
        text = re.sub(r"#[fF][^#\n]*\.img[^#]*#", "", text)
        text = re.sub(r"#[QD](?:day|hour|min|sec)\w*#", "", text)
        text = re.sub(r"#L\d+#", "", text)
        text = re.sub(r"#([ptzomMqyuivsaRcx])[ \t]*(\d+):?#", code, text)
        text = re.sub(r"#([ivs])[ \t]*(\d+):?", "", text)
        text = re.sub(r"#[bkrgdenlc]|#", "", text)  # other letters are words: "#Yeti#"
        text = "\n".join(x for x in (progress(line, needed) for line in text.split("\n")) if x is not None)
        text = re.sub("[\1\2]", "", text)
        return re.sub(r"\n{3,}", "\n\n", re.sub(r"[ \t]+\n", "\n", re.sub(r"[ \t]{2,}", " ", text))).strip()

    def progress(line, needed):
        """Without its counters; None for a line that only repeats what the quest needs."""
        if "\0" not in line:
            return line
        found = re.findall("\1(.*?)\2", line)
        line = re.sub(r"\(\s*\)", "", re.sub(r"\0(?:[ \t]*/[ \t]*[\d,]+)?", "", line)).rstrip()
        rest = re.sub("\1.*?\2", "", line).strip(" \t:-*.,/[]")
        named = found + ([rest] if rest else [])
        return None if all(n.strip().lower() in needed for n in named) else line

    return resolve


# ---------- drop formula (MapleMap.dropMultiplier and friends) ----------

def f32(x):
    return struct.unpack("f", struct.pack("f", x))[0]


def java_sets():
    src = read(JAVA / PARSED_JAVA[0])

    def block(name, end):
        body = src[src.index(name):]
        body = re.sub(r"//.*", "", body[:body.index(end)])
        return {int(x) for x in re.findall(r"\b\d{7}\b", body)}

    scroll = src[src.index("SCROLL_SELL_PRICE ="):]
    scroll = scroll[:scroll.index(";")]
    return {
        "filtered": block("ITEMS_TO_FILTER_OUT =", ";"),
        "event_equips": block("MAPLE_EVENT_EQUIPS =", ";"),
        "gm_scrolls": block("GM_SCROLLS =", ";"),
        "gm_price": int(re.search(r"GM_SCROLL_PRICE = ([\d_]+)", src)[1]),
        "scroll_price": {int(a): int(b.replace("_", "")) for a, b in re.findall(r"entry\((\d+), ([\d_]+)\)", scroll)},
    }


def drop_multiplier(item_id, boss, sets):
    mult = 1.0
    kind = item_id // 1000000
    if kind == 1:
        mult = 0.15 if boss else 1.5
        if item_id in sets["event_equips"]:
            mult /= 2
    if kind == 4:
        mult = 1.5  # etc drops are enabled by default
    if item_id // 1000 in (2060, 2061):
        mult = 0.0
    if item_id // 10000 in (207, 233):
        mult = 0.2 if boss else 2.0
    if 2040000 < item_id < 2050000 and item_id != 2049100:
        mult = 0.25 if boss else 2.5
    if 2290000 <= item_id <= 2290152:
        mult = 0.5 if boss else 2.0
    if item_id // 10000 == 238:
        mult = 1.0 if boss else 4.0
    if item_id in sets["filtered"]:
        mult = 0.0
    if item_id == 0:
        mult = 1.0
    return f32(mult)


def roll(threshold):
    """P(Randomizer.nextInt(999999) < threshold)"""
    return min(max(math.ceil(threshold), 0), 999999) / 999999


def quantity(item_id, lo, hi, meso_rate):
    """Inclusive (min, max) of one drop; None when the server's nextInt(max - min) cannot produce it."""
    if item_id == 0:
        return (lo * meso_rate, (hi - 1) * meso_rate) if hi > lo and (hi - 1) * meso_rate > 0 else None
    if item_id < 2000000 or hi == 1:
        return 1, 1
    return (lo, hi - 1) if hi > lo else None


def mob_drop(item_id, chance, lo, hi, boss, rates, sets, multi_equip=True):
    """(min, max, pct) of one drop_data row, or None if it never drops."""
    ch_rate = rates["boss"] if boss else rates["drop"]
    modified = int(f32(chance * drop_multiplier(item_id, boss, sets)))
    p = roll(int(min(f32(f32(modified) * ch_rate), 2**31 - 1)))
    q = quantity(item_id, lo, hi, rates["meso"])
    if not p or not q:
        return None
    if multi_equip and 0 < item_id < 2000000 and hi > 1:
        # USE_MULTIPLE_SAME_EQUIP_DROP: rand(min, max) rolls (inclusive), at least one
        counts = range(lo, hi + 1)
        p = 1 - sum((1 - p) ** max(n, 1) for n in counts) / len(counts)
        q = (1, hi)
    return q[0], q[1], pct(p)


def exp_by_level(world_rate):
    """Character.setPlayerExpRateByLevel: world rate x GameConstants.getExpRateForLevel, parsed from the Java."""
    src = read(JAVA / "constants/game/GameConstants.java")
    src = re.sub(r"//[^\n]*", "", src)
    factor = float(re.search(r"getBaseExpRateForLevel\(level\) \* ([\d.]+)f", src)[1])
    body = src[src.index("float getBaseExpRateForLevel"):src.index("float interpolateRate")]
    steps = re.findall(r"level >= (\d+)\) \{\s*return (?:interpolateRate\(level, (\d+), ([\d.]+)f, (\d+), ([\d.]+)f\)"
                       r"|([\d.]+)f)\s*;", body)
    floor = float(re.search(r"else \{\s*return ([\d.]+)f", body)[1])

    def base(level):
        for at, a, ra, b, rb, flat in steps:
            if level >= int(at):
                return float(flat) if flat else \
                    float(ra) + (float(rb) - float(ra)) * (level - int(a)) / (int(b) - int(a))
        return floor

    return [[n, round(world_rate * base(n) * factor, 2)] for n in (1, 10, 14, 20, 25, 30, 40, 50, 70, 100, 120, 150)]


def pct(p):
    return float(f"{p * 100:.6g}")


# ---------- scripts + gachapon ----------

HORNTAIL_SPAWN = [8810026, 8810018, *range(8810002, 8810010)]  # MapleMap.spawnHorntailOnGroundBelow
_GETMAP = r"\.(?:getMap|getInstanceMap|getMapInstance|getWarpMap)\(\s*(\w*)\s*\)"
_GETMOB = r"(?:LifeFactory|eim|em)\.getMonster\("
_EXPR = r"(?:[^,;()\n]|\([^()\n]*\))*"
_TOKEN = re.compile(
    rf"(?P<mapvar>\w+)\s*=\s*[^;=\n]*{_GETMAP}"
    rf"|(?P<mobvar>\w+)\s*=\s*{_GETMOB}\s*(?P<mobarg>{_EXPR})\)"
    r"|(?P<alias>\w+)\s*=\s*(?P<source>[A-Za-z_]\w*)\s*;"
    rf"|(?:{_GETMAP}\s*|\b(?P<recv>\w+)\s*)?\.\s*"
    r"(?P<call>spawnHorntailOnGroundBelow|spawn(?:Fake)?Monster(?:OnGroundBelow|WithEffect)?|summonBossDelayed)\(\s*"
    rf"(?:{_GETMOB}\s*(?P<inl>{_EXPR})\)|(?P<expr>{_EXPR}))")


def spawn_calls(src):
    """(literal map ids, literal mob ids) of every spawn call in one script; nothing computed is guessed."""
    src = re.sub(r"/\*.*?\*/|//[^\n]*", "", src, flags=re.S)
    consts = {}
    for name, one, many in re.findall(r"\b(?:var|const|let)\s+(\w+)\s*=\s*(?:(\d+)\s*;|\[([\d,\s]+)\])", src):
        consts.setdefault(name, set()).update(int(x) for x in re.findall(r"\d+", one or many))
    for name, lo, eq, hi in re.findall(r"for\s*\(\s*(?:var |let )?(\w+)\s*=\s*(\d{7})\s*;\s*\1\s*<(=?)\s*(\d{7})", src):
        consts[name] = set(range(int(lo), int(hi) + bool(eq)))
    maps, mobs, used, calls = {}, {}, set(), []

    def values(expr):
        expr = expr.strip()
        if "?" in expr:
            return set().union(*(values(x) for x in expr.split("?", 1)[1].split(":")))
        if expr.isdigit():
            return {int(expr)}
        index = re.fullmatch(r"(\w+)\[[^\]]*\]", expr)
        name = index[1] if index else expr
        return mobs.get(name) or consts.get(name, set())

    for m in _TOKEN.finditer(src):
        if m["mapvar"]:
            maps[m["mapvar"]] = values(m[2])
        elif m["mobvar"]:
            name, new = m["mobvar"], values(m["mobarg"])
            # reassigned before any spawn = if/else branches: all of them can spawn
            mobs[name] = new | mobs.get(name, set()) if new and name not in used else new
            used.discard(name)
        elif m["alias"]:
            if m["source"] in maps:
                maps[m["alias"]] = maps[m["source"]]
        else:
            where = values(m[7]) if m[7] is not None else maps.get(m["recv"], set())
            if m["call"] == "spawnHorntailOnGroundBelow":
                what = set(HORNTAIL_SPAWN)
            else:
                what = values(m["inl"] if m["inl"] is not None else m["expr"])
                used.add((m["inl"] or m["expr"] or "").strip())
            calls.append((where, what))
    return calls


def script_spawns(reactor_maps):
    """{mobId: {mapId}}. A reactor script spawns where its reactor is placed, others on the literal map."""
    out = defaultdict(set)
    for path in sorted(SCRIPTS.rglob("*.js")):
        placed = reactor_maps.get(int(path.stem), ()) if path.parent.name == "reactor" and path.stem.isdigit() else None
        for where, what in spawn_calls(read(path)):
            for mob in what:
                out[mob].update(where if placed is None else placed)
    out[8800000] -= {240060000, 240060100}  # 2408003.js (Horntail heads) carries a line copied from Zakum's altar
    return out


def revive_maps(where, revives):
    """A mob only reachable as another's revive gets that mob's maps, down the whole chain."""
    out = {mob: set(maps) for mob, maps in where.items() if maps}
    direct = set(out)
    changed = True
    while changed:
        changed = False
        for parent, children in revives.items():
            for child in children:
                if child not in direct and not out.get(parent, set()) <= out.get(child, set()):
                    out.setdefault(child, set()).update(out[parent])
                    changed = True
    return out


def gachapon():
    item_ids = dict(re.findall(r"int (\w+) = (\d+);", read(JAVA / "constants/id/ItemId.java")))
    out = defaultdict(list)
    enum = read(JAVA / "server/gachapon/Gachapon.java")
    for cls in re.findall(r"new (\w+)\(\)\)", enum):
        src = re.sub(r"/\*.*?\*/|//[^\n]*", "", read(JAVA / f"server/gachapon/{cls}.java"), flags=re.S)
        town = "All towns" if cls == "Global" else re.sub(r"(?<=[a-z])(?=[A-Z])", " ", cls)
        items = set()
        for body in re.findall(r"new int\[\]\s*\{(.*?)\}", src, re.S):
            for tok in re.findall(r"ItemId\.(\w+)|\b(\d+)\b", body):
                items.add(int(item_ids[tok[0]]) if tok[0] else int(tok[1]))
        for i in items:
            out[i].append(town)
    return out


# ---------- regions and item types ----------

REGIONS = [  # name, group, map id prefixes (id // 1000000), main town
    ("Maple Island", "Maple World", range(0, 10), 1000000),
    ("Victoria Island", "Maple World", [*range(100, 111), 120], 100000000),
    ("El Nath Mts.", "Maple World", [200, 209, 211, 280], 211000000),
    ("Ludus Lake", "Maple World", [220, 221, 222], 220000000),
    ("Aqua Road", "Maple World", [230], 230000000),
    ("Minar Forest", "Maple World", [240], 240000000),
    ("Mu Lung Garden", "Maple World", [250, 251], 250000000),
    ("Nihal Desert", "Maple World", [260, 261], 260000000),
    ("Temple of Time", "Maple World", [270], 270000100),
    ("Ereve", "Maple World", [130], 130000000),
    ("Rien", "Maple World", [140], 140000000),
    ("Elin Forest", "Maple World", [300], 300000000),
    ("Zipangu", "World Tour", [800, 801], 800000000),
    ("Thailand", "World Tour", [500], 500000000),
    ("Singapore & Malaysia", "World Tour", [540, 541, 550, 551], 540000000),
    ("China", "World Tour", [701, 702], 701000000),
    ("Taiwan", "World Tour", [740, 741, 742], 740000000),
    ("Masteria", "More", [*range(600, 620), 682], 600000000),
    ("Amoria", "More", [670, 680, 681], 680000000),
    ("Events & Other", "More", [], 0),
]
PREFIX_REGION = {p: n for n, r in enumerate(REGIONS, 1) for p in r[2]}
OTHER = len(REGIONS)


def region_of(map_id):
    return PREFIX_REGION.get(map_id // 1000000, OTHER)


def main_region(weights):
    """weights: {mapId: n}; a normal region beats Events & Other."""
    c = Counter()
    for m, n in weights.items():
        c[region_of(m)] += n
    return max(c, key=lambda r: (r != OTHER, c[r])) if c else None


ITEM_TYPES = [  # id, name, group, icon
    (1, "Potions & Food", "Use Items", 2000000), (2, "Return Scrolls", "Use Items", 2030000),
    (3, "Scrolls", "Use Items", 2040000), (4, "Arrows Stars & Bullets", "Use Items", 2070000),
    (5, "Summoning Sacks", "Use Items", 2100000), (6, "Pet Food", "Use Items", 2120000),
    (7, "Skill Books", "Use Items", 2280000), (8, "Mastery Books", "Use Items", 2290000),
    (9, "Monster Cards", "Use Items", 2380000), (10, "Other Use", "Use Items", 2050000),
    (11, "Ores & Crystals", "Etc & Setup", 4010000), (12, "Monster Etc", "Etc & Setup", 4000000),
    (13, "Quest Items", "Etc & Setup", 4031013), (14, "Setup", "Etc & Setup", 3990000),
    (15, "Chairs", "Etc & Setup", 3010000), (16, "Pets", "Etc & Setup", 5000000),
    (17, "Cash Items", "Etc & Setup", 5010000), (18, "Other Etc", "Etc & Setup", 4080000),
]
# equip type id = itemId // 10000, 199 = everything else
EQUIP_TYPES = [(i, n, g, icon) for g, rows in (
    ("Weapons", [(130, "One-Handed Sword", 1302000), (131, "One-Handed Axe", 1312004), (132, "One-Handed BW", 1322005),
                 (133, "Dagger", 1332007), (134, "Katara", 1342000), (137, "Wand", 1372005), (138, "Staff", 1382000),
                 (140, "Two-Handed Sword", 1402001), (141, "Two-Handed Axe", 1412001), (142, "Two-Handed BW", 1422000),
                 (143, "Spear", 1432000), (144, "Pole Arm", 1442000), (145, "Bow", 1452002), (146, "Crossbow", 1462001),
                 (147, "Claw", 1472000), (148, "Knuckle", 1482000), (149, "Gun", 1492000)]),
    ("Armor", [(100, "Hat", 1002001), (104, "Top", 1040002), (105, "Overall", 1050018), (106, "Bottom", 1060002),
               (107, "Shoes", 1072001), (108, "Glove", 1082002), (109, "Shield", 1092003), (110, "Cape", 1102000)]),
    ("Accessories", [(101, "Face Accessory", 1012000), (102, "Eye Accessory", 1022000), (103, "Earrings", 1032000),
                     (111, "Ring", 1112000), (112, "Pendant", 1122000), (113, "Belt", 1132000), (114, "Medal", 1142000)]),
    ("Other", [(199, "Other Equips", 1902000)]),
) for i, n, icon in rows]


def item_type(i):
    if i < 2000000:
        t = i // 10000
        return t if any(t == e[0] for e in EQUIP_TYPES) else 199
    p = i // 10000
    if p // 100 == 2:
        if p in (200, 201, 202):
            return 1
        return {203: 2, 204: 3, 206: 4, 207: 4, 233: 4, 210: 5, 212: 6, 228: 7, 229: 8, 238: 9}.get(p, 10)
    if p // 100 == 3:
        return 15 if p == 301 else 14
    if p // 100 == 5:
        return 16 if p == 500 else 17
    if p in (401, 402) or i // 1000 in (4004, 4005, 4006):
        return 11
    return {400: 12, 403: 13}.get(p, 18)


# ---------- build ----------

def compact(d):
    return {k: v for k, v in d.items() if v not in (None, "", 0, [], {})}


def write(name, obj):
    tmp = DATA / f"{name}.{os.getpid()}.tmp"
    tmp.write_text(json.dumps(obj, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    for _ in range(50):
        try:
            return os.replace(tmp, DATA / f"{name}.json")
        except PermissionError:  # Windows: the server is reading the old one
            time.sleep(0.1)
    os.replace(tmp, DATA / f"{name}.json")


# ---------- quest requirements + rewards ----------

# AbstractQuestAction.getJobBy5ByteEncoding; ItemAction.canGetItem compares job / 100
JOB_BITS = {0x1: [0], 0x2: [100], 0x4: [200], 0x8: [300], 0x10: [400], 0x20: [500], 0x400: [1000], 0x800: [1100],
            0x1000: [1200], 0x2000: [1300], 0x4000: [1400], 0x8000: [1500], 0x20000: [2001, 2200],
            0x100000: [2000, 2001], 0x200000: [2100], 0x400000: [2001, 2200], 0x40000000: [3000, 3200, 3300, 3500]}
JOB_FAMILY = {0: "Beginner", 1: "Warrior", 2: "Magician", 3: "Bowman", 4: "Thief", 5: "Pirate", 10: "Noblesse",
              11: "Dawn Warrior", 12: "Blaze Wizard", 13: "Wind Archer", 14: "Night Walker", 15: "Thunder Breaker",
              20: "Legend", 21: "Aran", 22: "Evan", 30: "Citizen", 32: "Battle Mage", 33: "Wild Hunter", 35: "Mechanic"}


def item_label(row):
    """Who an Act.img item is limited to: "" for everyone, None for nobody."""
    job, gender = num(row, "job", -1), num(row, "gender", 2)
    parts = []
    if job > 0:
        families = dict.fromkeys(JOB_FAMILY[c // 100] for bit, codes in JOB_BITS.items() if job & bit for c in codes)
        if not families:
            return None
        parts.append(" / ".join(families))
    if gender != 2:
        parts.append(("Male", "Female")[gender])
    return ", ".join(parts)


def required_items(rows):
    """Check.img items -> ([[id, count]] to hold, [id] that must not be held). ItemRequirement: no count = 0."""
    pairs = [(num(r, "id"), num(r, "count")) for r in rows]
    return [[i, n] for i, n in pairs if n > 0], [i for i, n in pairs if n <= 0]


_JS_NOISE = re.compile(r"""("(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*')|//[^\n]*|/\*.*?\*/""", re.S)


def script_rewards(src, quest_id, has_start, has_end):
    """What a quest script itself gives. Script completion is forceComplete, which runs no Act.img.
    {"completes": "start"|"end"|None, "start"/"end": ([(kind, value)] every run gets, something was left out)}"""
    src = _JS_NOISE.sub(lambda m: '""' if m[1] else " ", src)
    funcs = {}
    for m in re.finditer(r"\bfunction\s+(\w+)\s*\([^)]*\)\s*\{", src):
        depth, i = 1, m.end()
        while depth and i < len(src):
            depth += {"{": 1, "}": -1}.get(src[i], 0)
            i += 1
        funcs[m[1]] = src[m.end():i - 1]
    assigned = Counter(re.findall(r"(?<![\w.])(\w+)\s*=(?!=)", src))
    consts = {n: int(v) for n, v in re.findall(r"\b(?:var|const|let)\s+(\w+)\s*=\s*(-?\d+)\s*;", src)
              if assigned[n] == 1}

    def literal(x):
        x = x.strip()
        return int(x) if re.fullmatch(r"-?\d+", x) else consts.get(x)

    def value(kind, args):
        if kind == "gainItem":
            one = len(args) == 1 or args[1].strip() in ("true", "false")
            item, n = literal(args[0]), 1 if one else literal(args[1])
            return None if item is None or n is None else (item, n)
        if kind == "teachSkill":
            skill, level = literal(args[0]), literal(args[1])
            return None if skill is None or level is None else (skill, level)
        return literal(args[0])

    token = re.compile(
        rf"(?P<dead>if\s*\(\s*qm\.isQuestCompleted\(\s*{quest_id}\s*\)\s*\)\s*\{{)"  # never true before completion
        r"|(?P<open>\{)|(?P<close>\})|(?P<case>\bcase\b|\bdefault\s*:)"
        r"|qm\s*\.\s*(?:forceCompleteQuest|completeQuest)\(\s*(?P<done>\w*)\s*\)"
        r"|qm\s*\.\s*(?P<gain>gainExp|gainMeso|gainFame|gainItem|teachSkill)\((?P<args>(?:[^()]|\([^()]*\))*)\)"
        r"|(?<![\w.])(?P<call>\w+)\(")

    def run(entry):
        gains, completes, serial = [], False, count()

        def walk(name, prefix, seen):
            nonlocal completes
            stack = []  # [block, case, dead]
            for m in token.finditer(funcs[name]):
                path = prefix + tuple((b, c) for b, c, _ in stack)
                if m["open"] or m["dead"]:
                    stack.append([next(serial), 0, bool(m["dead"])])
                    continue
                if m["close"]:
                    if stack:
                        stack.pop()
                    continue
                if m["case"]:
                    if stack:
                        stack[-1][1] += 1
                    continue
                if any(dead for *_, dead in stack):
                    continue
                before = funcs[name][:m.start()].rstrip()
                if before.endswith((")", "else")):  # braceless condition
                    path += (("if", next(serial)),)
                if m["done"] is not None:
                    completes |= m["done"] in ("", str(quest_id))
                elif m["gain"]:
                    gains.append((m["gain"], value(m["gain"], m["args"].split(",")), path))
                elif m["call"] in funcs and m["call"] not in seen:
                    walk(m["call"], path, seen | {m["call"]})

        walk(entry, (), {entry})
        paths = {p for *_, p in gains}
        sure, rest = [], []
        for kind, v, path in gains:
            (sure if all(q[:len(path)] == path for q in paths) else rest).append((kind, v, path))
        sure = [(k, v) for k, v, _ in sure]
        branches = [Counter((k, v) for k, v, q in rest if q == p) for p in {p for *_, p in rest}]
        common = reduce(Counter.__and__, branches) if len(branches) > 1 else Counter()  # every branch gives it
        sure += common.elements()
        left = [(k, v) for branch in branches for k, v in (branch - common)]
        vague = any(v is None for _, v, _ in gains) or any(k != "gainItem" or v is None or v[1] > 0 for k, v in left)
        return completes, [(k, v) for k, v in sure if v is not None], vague

    out = {"completes": None}
    for entry, reachable in (("start", has_start), ("end", has_end)):
        if reachable and entry in funcs:
            completes, gains, vague = run(entry)
            out[entry] = (gains, vague)
            if completes:
                out["completes"] = entry
    return out


def act_stage(d):
    rows = list((d.get("item") or {}).values())
    return {
        "exp": [num(d, "exp")], "money": [num(d, "money")], "fame": num(d, "pop"),
        "items": [(num(r, "id"), num(r, "count", 1), r.get("prop"), item_label(r)) for r in rows],
        "skills": [num(s, "id") for s in (d.get("skill") or {}).values()],
    }


def script_stage(gains):
    return {
        "exp": [v for k, v in gains if k == "gainExp"], "money": [v for k, v in gains if k == "gainMeso"],
        "fame": sum(v for k, v in gains if k == "gainFame"),
        "items": [(v[0], v[1], None, "") for k, v in gains if k == "gainItem"],
        "skills": [v[0] for k, v in gains if k == "teachSkill" and v[1] >= 0],
    }


def build_quests(quest_info, quest_names, check, act, resolve, cfg, item_names, mob_names, skill_names, npc_maps):

    def entries(d, key):
        return list((d.get(key) or {}).values())

    quests = {}
    for i, name in sorted(quest_names.items()):
        info = quest_info[str(i)]
        start, end = (check.get(str(i), {}).get(k, {}) for k in ("0", "1"))
        give, done = (act_stage(act.get(str(i), {}).get(k, {})) for k in ("0", "1"))

        path = SCRIPTS / f"quest/{i}.js"
        if not path.exists() and "viewMedalItem" in info:
            path = SCRIPTS / "quest/medalQuest.js"
        has_start, has_end = "startscript" in start, "endscript" in end
        script = script_rewards(read(path), i, has_start, has_end) if (has_start or has_end) and path.exists() else {}
        completes = script.get("completes")
        vague = False
        if has_start and "start" in script:  # a scripted start is forceStart: Act.img/0 does not run
            give, vague = script_stage(script["start"][0]), script["start"][1]
        if completes == "end":
            done, vague = script_stage(script["end"][0]), vague or script["end"][1]
        accept, final = (None, give) if completes == "start" else (give, done)

        reward_items, taken, given, returned = [], {}, {}, Counter()
        for stage in (accept, final):
            for item, n, prop, label in (stage or {}).get("items", []):
                if n < 0:
                    taken[item] = max(taken.get(item, 0), -n)
                    if stage is final:
                        returned[item] -= n
                elif n > 0 and prop != "0" and label is not None:  # ItemAction never gives prop 0
                    if stage is accept:
                        given[item] = max(given.get(item, 0), n)
                        continue
                    row = [item, n, 0 if prop is None else 1 if int(prop) < 0 else 2] + ([label] if label else [])
                    if row not in reward_items:
                        reward_items.append(row)
        held, without = required_items(entries(start, "item"))
        need_items = dict(required_items(entries(end, "item"))[0])
        for item, n in taken.items():
            need_items[item] = max(need_items.get(item, 0), n)

        stages = [x for x in (accept, final) if x]
        exp = sum(v for x in stages for v in x["exp"] if v > 0)
        if cfg["quest_rate_on"]:  # Character.getQuestExpRate, at the quest's minimum level
            lv = num(start, "lvmin")
            exp *= cfg["rates"]["quest"] * (1 if lv <= 10 else 2 if lv <= 20 else 3)
        else:
            exp *= cfg["rates"]["exp"]
        money = [v for x in stages for v in x["money"]]
        mesos = sum(v for v in money if v > 0) * cfg["rates"]["quest" if cfg["quest_rate_on"] else "meso"]
        pay = -sum(v for v in money if v < 0)
        skills = [[s, skill_names[s]] for s in dict.fromkeys(s for x in stages for s in x["skills"]) if s in skill_names]

        npc_start = num(start, "npc")
        where = npc_maps.get(npc_start, [])
        need_mobs = [[num(r, "id"), num(r, "count")] for r in entries(end, "mob")]
        needed = {names.get(x, "").strip().lower() for names, ids in (
            (item_names, need_items), (mob_names, [m for m, _ in need_mobs])) for x in ids} - {""}
        text = [resolve(info.get(k), needed) for k in ("0", "1", "2")]
        quests[i] = compact({
            "name": name.strip(), "parent": info.get("parent"), "area": num(info, "area"),
            "region": next((region_of(m) for m in where if region_of(m) != OTHER), OTHER if where else None),
            "text": text if any(text) else None,
            "auto": 1 if num(info, "autoStart") else 0,
            "repeat": 1 if "interval" in start else 0,
            "npcStart": npc_start, "npcEnd": num(end, "npc"),
            "req": compact({
                "lvmin": num(start, "lvmin"), "lvmax": num(start, "lvmax"),
                "jobs": [int(x) for x in entries(start, "job")],
                "quests": [[num(r, "id"), num(r, "state")] for r in entries(start, "quest")],
                "items": held, "without": without, "fame": num(start, "pop"),
            }),
            "given": [[item, n - returned[item]] for item, n in given.items() if n > returned[item]],
            "need": compact({
                "items": [list(x) for x in need_items.items()],
                "mobs": need_mobs,
                "mesos": max(num(end, "money"), num(end, "endmeso"), pay),
            }),
            "reward": compact({"exp": exp, "mesos": mesos, "fame": sum(x["fame"] for x in stages),
                               "items": reward_items, "skills": skills, "scripted": vague}),
            "next": num(act.get(str(i), {}).get("1", {}), "nextQuest"),
        })
    return quests


def build():
    started = time.time()
    DATA.mkdir(exist_ok=True)
    sig = signature()
    cfg = config()
    rates, db, sets = cfg["rates"], cfg["db"], java_sets()

    # strings
    strings = WZ / "String.wz"
    mob_str = whole(strings / "Mob.img.xml")
    npc_str = whole(strings / "Npc.img.xml")
    map_str = {int(k): v for cat in whole(strings / "Map.img.xml").values() for k, v in cat.items()}
    item_str = {}
    eqp = whole(strings / "Eqp.img.xml")["Eqp"]
    flat = [d for d in eqp.values()] + [whole(strings / "Etc.img.xml")["Etc"]]
    flat += [whole(strings / f"{n}.img.xml") for n in ("Consume", "Ins", "Cash", "Pet")]
    for group in flat:
        for k, v in group.items():
            if isinstance(v, dict) and v.get("name"):
                item_str[int(k)] = v
    skill_names = {int(k): v["name"] for k, v in whole(strings / "Skill.img.xml").items()
                   if isinstance(v, dict) and v.get("name")}
    mob_names = {int(k): v["name"] for k, v in mob_str.items() if v.get("name")}
    npc_names = {int(k): v["name"] for k, v in npc_str.items() if v.get("name")}
    map_names = {k: v["mapName"] for k, v in map_str.items() if v.get("mapName")}
    item_names = {k: v["name"] for k, v in item_str.items()}
    quest_info = whole(WZ / "Quest.wz/QuestInfo.img.xml")
    quest_names = {int(k): v["name"] for k, v in quest_info.items() if v.get("name")}
    resolve = resolver({"p": npc_names, "t": item_names, "z": item_names, "o": mob_names, "m": map_names,
                        "M": mob_names, "y": quest_names, "u": quest_names,
                        "q": {**quest_names, **skill_names}})

    # big trees
    item_wz = WZ / "Item.wz"
    char_dirs = [d for d in (WZ / "Character.wz").iterdir() if d.is_dir() and d.name not in ("Hair", "Face", "Afterimage")]
    with Pool(WORKERS) as pool:
        map_async = pool.map_async(parse_map, [str(p) for p in (WZ / "Map.wz/Map").glob("Map*/*.img.xml")
                                               if int(p.name[:9]) in map_names], chunksize=20)
        mob_async = pool.map_async(parse_mob, [str(p) for p in (WZ / "Mob.wz").glob("*.img.xml")
                                               if p.name.split(".")[0].isdigit()], chunksize=40)
        equip_async = pool.map_async(parse_equip, [str(p) for d in char_dirs for p in d.glob("0*.img.xml")], chunksize=80)
        group_async = pool.map_async(parse_item_group, [str(p) for d in ("Consume", "Etc", "Install", "Cash", "Pet")
                                                        for p in (item_wz / d).glob("*.img.xml")], chunksize=1)
        raw_maps = dict(map_async.get())
        mob_info = dict(mob_async.get())
        item_info = {i: info for res in (equip_async, group_async) for group in res.get() for i, info in group}

    # items
    items = {}
    for i in sorted(item_names):
        info = item_info.get(i)
        if info is None:
            continue
        price = num(info, "price")
        if i // 10000 == 204:  # the server's own scroll sell price
            success = num(info, "success", 70)
            prices = sets["scroll_price"]
            price = sets["gm_price"] if i in sets["gm_scrolls"] else \
                prices[min(sorted(prices), key=lambda k: abs(success - k))]
        items[i] = compact({
            "name": item_names[i].strip(), "desc": resolve(item_str[i].get("desc")), "type": item_type(i),
            "price": price, "slotMax": num(info, "slotMax"), "cash": num(info, "cash"), "quest": num(info, "quest"),
            "req": compact({k: num(info, w) for k, w in (
                ("lev", "reqLevel"), ("str", "reqSTR"), ("dex", "reqDEX"), ("int", "reqINT"), ("luk", "reqLUK"),
                ("pop", "reqPOP"), ("job", "reqJob"))}),
            "stats": compact({k: num(info, w) for k, w in (
                ("str", "incSTR"), ("dex", "incDEX"), ("int", "incINT"), ("luk", "incLUK"), ("hp", "incMHP"),
                ("mp", "incMMP"), ("watk", "incPAD"), ("matk", "incMAD"), ("wdef", "incPDD"), ("mdef", "incMDD"),
                ("acc", "incACC"), ("avoid", "incEVA"), ("speed", "incSpeed"), ("jump", "incJump"))}),
            "slots": num(info, "tuc"), "atkSpeed": num(info, "attackSpeed"),
            "grows": "case" in (info.get("level") or {}),  # the client's own growing gear; the server's wz gives a bare level table to all
        })

    # maps
    maps, spawns, npc_maps, reactor_maps = {}, defaultdict(Counter), defaultdict(list), defaultdict(list)
    for m in sorted(raw_maps):
        r = raw_maps[m]
        r["mobs"] = [x for x in r["mobs"] if x[0] in mob_names]
        r["npcs"] = [x for x in r["npcs"] if x[0] in npc_names]
        for mob, n, _ in r["mobs"]:
            spawns[mob][m] += n
        for npc in {x[0] for x in r["npcs"]}:
            npc_maps[npc].append(m)
        for reactor in r.pop("reactors"):
            reactor_maps[reactor].append(m)
        maps[m] = compact({
            "name": map_names[m].strip(), "street": (map_str[m].get("streetName") or "").strip(), "region": region_of(m), **r,
            "ret": None if r["ret"] in (999999999, m) or r["ret"] not in map_names else r["ret"],
            "portals": [p for p in r["portals"] if p[2] in map_names],
        })

    # mobs
    scripted = {mob: {m for m in found if m in maps} for mob, found in script_spawns(reactor_maps).items()}
    located = revive_maps(
        {i: set(spawns.get(i, ())) | scripted.get(i, set()) for i in {*spawns, *scripted}},
        {i: [int(x) for x in (info.get("revive") or {}).values()] for i, info in mob_info.items()})
    mobs = {}
    for i in sorted(mob_names):
        info = mob_info.get(i)
        if info is None:
            continue
        elem = info.get("elemAttr") or ""
        where = spawns.get(i, {})
        script_maps = sorted(scripted.get(i, ()) if where else located.get(i, ()))
        mobs[i] = compact({
            "name": mob_names[i].strip(),
            **{k: num(info, w) for k, w in (
                ("level", "level"), ("hp", "maxHP"), ("mp", "maxMP"), ("exp", "exp"), ("pad", "PADamage"),
                ("mad", "MADamage"), ("pdd", "PDDamage"), ("mdd", "MDDamage"), ("acc", "acc"), ("eva", "eva"),
                ("kb", "pushed"), ("boss", "boss"), ("undead", "undead"))},
            "elem": {elem[n]: int(elem[n + 1]) for n in range(0, len(elem) - 1, 2)},
            "region": main_region(where or dict.fromkeys(script_maps, 1)),
            "maps": [[m, n] for m, n in sorted(where.items(), key=lambda x: (-x[1], x[0]))],
            "summons": list(dict.fromkeys(int(x) for x in (info.get("revive") or {}).values() if int(x) in mob_names)),
            "scripted": script_maps,
        })

    # drops
    named = lambda item: item == 0 or item in items
    check, act = (whole(WZ / f"Quest.wz/{n}.img.xml") for n in ("Check", "Act"))
    quest_ids = {int(k) for d in (quest_info, check, act) for k in d if k.isdigit()}
    # a drop tied to a quest that does not exist is never visible (MapItem -> Character.needQuestItem)
    possible = lambda quest: quest <= 0 or quest in quest_ids
    mob_drops = []
    for mob, item, lo, hi, quest, chance in ints(
            "SELECT dropperid,itemid,minimum_quantity,maximum_quantity,questid,chance FROM drop_data "
            "ORDER BY dropperid,itemid,id", db):
        if mob in mobs and named(item) and possible(quest):
            d = mob_drop(item, chance, lo, hi, mobs[mob].get("boss", 0) > 0, rates, sets, cfg["multi_equip"])
            if d:
                mob_drops.append([mob, item, *d, max(quest, 0)])
    global_drops = []
    for continent, item, lo, hi, quest, chance in ints(
            "SELECT continent,itemid,minimum_quantity,maximum_quantity,questid,chance FROM drop_data_global "
            "WHERE chance > 0 ORDER BY id", db):
        q = quantity(item, lo, hi, rates["meso"])
        if item == 0 or not named(item) or not q or not possible(quest):
            continue
        normal, boss = (pct(roll(chance * rates[k])) for k in ("drop", "boss"))
        where = [-1] if continent < 0 else [n for n, r in enumerate(REGIONS, 1) if any(p // 100 == continent for p in r[2])]
        for region in where:
            global_drops.append([region, item, *q, normal, max(quest, 0)] + ([boss] if boss != normal else []))
    reactor_drops = []
    droppers = {p.stem for p in (SCRIPTS / "reactor").glob("*.js")
                if re.search(r"(?:dropItems|sprayItems)\s*\(", read(p))}
    for reactor, item, chance, quest in ints(
            "SELECT reactorid,itemid,chance,questid FROM reactordrops WHERE chance >= 0 ORDER BY reactorid,itemid", db):
        if str(reactor) in droppers and named(item) and possible(quest):
            p = 1.0 if chance == 0 else min(1.0, rates["drop"] / chance)
            reactor_drops.append([reactor, item, pct(p), max(quest, 0), reactor_maps.get(reactor, [])])

    # npcs + shops
    shop_of = {}
    for shop, npc in ints("SELECT shopid,npcid FROM shops ORDER BY shopid", db):
        shop_of.setdefault(npc, shop)  # Shop.createFromDB: first row of the npc
    for path in (SCRIPTS / "npc").glob("*.js"):
        opened = set(re.findall(r"(?:openShopNPC|getShop)\(\s*(\d+)\s*\)", _JS_NOISE.sub(" ", read(path))))
        if path.stem.isdigit() and len(opened) == 1:
            shop_of[int(path.stem)] = int(opened.pop())
    stock = defaultdict(list)
    for shop, item, price, pitch in ints("SELECT shopid,itemid,price,pitch FROM shopitems ORDER BY shopid,position DESC", db):
        if item in items:
            stock[shop].append([item, price, pitch])
    npcs = {i: compact({
        "name": name.strip(), "func": npc_str[str(i)].get("func"),
        "quote": resolve(npc_str[str(i)].get("n0") or npc_str[str(i)].get("d0")),
        "maps": npc_maps.get(i, []), "shop": stock.get(shop_of.get(i), []),
    }) for i, name in sorted(npc_names.items())}

    quests = build_quests(quest_info, quest_names, check, act, resolve, cfg, item_names, mob_names, skill_names,
                          npc_maps)
    for q in quests.values():  # referenced but without WZ data: name only
        for mob, _ in q.get("need", {}).get("mobs", []):
            if mob in mob_names:
                mobs.setdefault(mob, {"name": mob_names[mob].strip()})
        for npc in (q.get("npcStart"), q.get("npcEnd")):
            if npc:
                npcs.setdefault(npc, {"name": npc_names.get(npc, f"NPC {npc}")})

    # sources
    maker_items = defaultdict(list)
    for item, req, count in ints("SELECT itemid,req_item,count FROM makerrecipedata ORDER BY itemid,req_item", db):
        maker_items[item].append([req, count])
    maker = {}
    for item, level, maker_level, mesos, made in ints(
            "SELECT itemid,req_level,req_maker_level,req_meso,quantity FROM makercreatedata ORDER BY itemid,id", db):
        if item in items:
            maker[item] = compact({"level": level, "makerLevel": maker_level, "mesos": mesos,
                                   "count": made if made != 1 else 0, "items": maker_items.get(item, [])})
    sources = {"gachapon": {i: t for i, t in sorted(gachapon().items()) if i in items}, "maker": maker}

    # meta
    regions = []
    for n, (name, group, _, town) in enumerate(REGIONS, 1):
        here = [v for v in maps.values() if v["region"] == n]
        if not here:
            continue
        marks = Counter(v["mark"] for v in here if v.get("town") and v.get("mark")) or \
            Counter(v["mark"] for v in here if v.get("mark"))
        mark = maps.get(town, {}).get("mark") or (marks.most_common(1)[0][0] if marks else None)
        regions.append(compact({"id": n, "name": name, "group": group, "mark": mark}))

    def types(table):
        out = []
        for t, name, group, icon in table:
            have = icon if icon in items else next((i for i, v in items.items() if v["type"] == t), None)
            if have is not None and any(v["type"] == t for v in items.values()):
                out.append({"id": t, "name": name, "group": group, "icon": have})
        return out

    out = {
        "mobs": mobs, "items": items, "drops": {"mob": mob_drops, "global": global_drops, "reactor": reactor_drops},
        "maps": maps, "npcs": npcs, "quests": quests, "sources": sources,
    }
    for name, obj in out.items():
        write(name, obj)
    write("meta", {"built": datetime.datetime.now().astimezone().isoformat(timespec="seconds"), "regions": regions,
                   "rates": {**rates, "expByLevel": exp_by_level(rates["exp"])}, "itemTypes": types(ITEM_TYPES), "equipTypes": types(EQUIP_TYPES)})
    (DATA / "signature.txt").write_text(sig)

    for name in [*out, "meta"]:
        print(f"{name}.json {(DATA / f'{name}.json').stat().st_size / 1e6:.2f} MB")
    print(f"mobs {len(mobs)} items {len(items)} maps {len(maps)} npcs {len(npcs)} quests {len(quests)} "
          f"drops mob {len(mob_drops)} global {len(global_drops)} reactor {len(reactor_drops)} "
          f"gachapon {len(sources['gachapon'])} maker {len(maker)} regions {len(regions)} "
          f"scripted mobs {sum(1 for v in mobs.values() if 'scripted' in v)}")
    print(f"built in {time.time() - started:.1f} s")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    build()
