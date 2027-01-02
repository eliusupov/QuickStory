"""QuickStory Library web server: static/, data/ and the rankings API (contract: README.md)."""
import functools
import gzip
import importlib
import json
import mimetypes
import re
import subprocess
import sys
import threading
import time
import traceback
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlsplit

import avatar
import build

HOST, PORT = "0.0.0.0", 8090
ALLOWED = ("127.", "25.")  # this PC and Hamachi
REBUILD_EVERY = 600
TTL = 60
PAGE = 50
STATIC, DATA = build.WEB / "static", build.DATA
STATS = ("str", "dex", "int", "luk", "hp", "mp", "watk", "matk", "wdef", "mdef", "acc", "avoid", "hands", "speed", "jump")
TYPES = {".js": "text/javascript", ".css": "text/css", ".json": "application/json", ".html": "text/html",
         ".png": "image/png", ".svg": "image/svg+xml", ".ico": "image/x-icon", ".woff2": "font/woff2"}

JOBS = {0: "Beginner", 800: "Maple Leaf Brigadier", 900: "GM", 910: "Super GM", 1000: "Noblesse", 2000: "Legend", 2001: "Evan"}
for first, names in (
        (100, "Warrior"), (110, "Fighter,Crusader,Hero"), (120, "Page,White Knight,Paladin"),
        (130, "Spearman,Dragon Knight,Dark Knight"), (200, "Magician"), (210, "F/P Wizard,F/P Mage,F/P Arch Mage"),
        (220, "I/L Wizard,I/L Mage,I/L Arch Mage"), (230, "Cleric,Priest,Bishop"), (300, "Bowman"),
        (310, "Hunter,Ranger,Bowmaster"), (320, "Crossbowman,Sniper,Marksman"), (400, "Thief"),
        (410, "Assassin,Hermit,Night Lord"), (420, "Bandit,Chief Bandit,Shadower"), (500, "Pirate"),
        (510, "Brawler,Marauder,Buccaneer"), (520, "Gunslinger,Outlaw,Corsair")):
    JOBS.update((first + n, name) for n, name in enumerate(names.split(",")))
for base, name in ((1100, "Dawn Warrior"), (1200, "Blaze Wizard"), (1300, "Wind Archer"), (1400, "Night Walker"),
                   (1500, "Thunder Breaker")):
    JOBS.update({base: name, base + 10: name, base + 11: name, base + 12: name})
JOBS.update({j: "Aran" for j in (2100, 2110, 2111, 2112)})
JOBS.update({j: "Evan" for j in (2200, *range(2210, 2219))})

GROUPS = {
    "beginner": lambda j: j == 0, "warrior": lambda j: 100 <= j < 200, "magician": lambda j: 200 <= j < 300,
    "bowman": lambda j: 300 <= j < 400, "thief": lambda j: 400 <= j < 500, "pirate": lambda j: 500 <= j < 600,
    "cygnus": lambda j: 1000 <= j < 2000, "aran": lambda j: j == 2000 or 2100 <= j < 2200,
    "evan": lambda j: j == 2001 or 2200 <= j < 2300,
}
EXP = [int(x) for x in re.search(r"int\[\] exp = \{(.*?)\}", build.read(build.JAVA / "constants/game/ExpTable.java"),
                                 re.S)[1].split(",") if x.strip()]


class Cached:
    """load() at most every TTL, one refresh at a time; the old value survives a failed refresh."""

    def __init__(self, load):
        self.load, self.value, self.next, self.lock = load, None, 0, threading.Lock()

    def get(self):
        if time.monotonic() < self.next or not self.lock.acquire(blocking=self.value is None):
            return self.value
        try:
            if time.monotonic() >= self.next:
                try:
                    self.value, self.next = self.load(), time.monotonic() + TTL
                except Exception as e:
                    print(f"mysql refresh failed: {e}", flush=True)
                    self.next = time.monotonic() + 5
            return self.value
        finally:
            self.lock.release()


def load_rankings():
    rows = {}
    for cid, name, level, job, exp, fame, guild, bot, *face in build.query(
            "SELECT c.id,c.name,c.level,c.job,c.exp,c.fame,COALESCE(g.name,''),a.name LIKE 'bot%',c.skincolor,c.face,c.hair "
            "FROM characters c JOIN accounts a ON a.id=c.accountid LEFT JOIN guilds g ON g.guildid=c.guildid",
            timeout=20):
        cid, level, job, exp = int(cid), int(level), int(job), int(exp)
        need = EXP[level] if level < min(200, len(EXP)) else 0
        rows[cid] = {"id": cid, "name": name, "level": level, "job": job, "jobName": JOBS.get(job, f"Job {job}"),
                     "expPct": round(min(100, max(0, exp * 100 / need)), 2) if need else 0, "fame": int(fame),
                     "guild": guild, "bot": bot == "1", "exp": exp, "face": face}
    return {
        "updated": int(time.time() * 1000),
        "ranked": {},
        "byId": rows,
        "level": sorted(rows.values(), key=lambda r: (-r["level"], -r["exp"], r["id"])),
        "fame": sorted(rows.values(), key=lambda r: (-r["fame"], -r["level"], -r["exp"], r["id"])),
    }


RANKINGS = Cached(load_rankings)
PUBLIC = ("id", "name", "level", "job", "jobName", "expPct", "fame", "guild", "bot")


LOOKS = {}


def looks(rows):
    """{id: {look, pets}}, empty if unknown; one query for all the characters that aren't fresh in the cache."""
    now = time.monotonic()
    stale = [r["id"] for r in rows if LOOKS.get(r["id"], (0,))[0] < now]
    if stale:
        ids = ",".join(map(str, stale))
        try:
            found = build.query(
                f"SELECT 'e',characterid,position,itemid,'',0 FROM inventoryitems WHERE characterid IN ({ids}) AND inventorytype=-1;"
                f"SELECT 'p',i.characterid,i.position,i.itemid,COALESCE(p.name,''),p.level FROM inventoryitems i "
                f"JOIN pets p ON p.petid=i.petid WHERE i.characterid IN ({ids}) AND i.inventorytype=5 AND p.summoned=1 ORDER BY 3", timeout=20)
        except Exception as e:
            print(f"looks failed: {e}", flush=True)
            found = None
        if found is not None:
            worn, pets = {i: {} for i in stale}, {i: [] for i in stale}
            for kind, cid, position, item, name, level in found:
                if kind == "e":
                    worn[int(cid)][-int(position)] = int(item)
                else:
                    pets[int(cid)].append({"id": int(item), "name": name, "level": int(level)})
            for i in stale:
                w = worn[i]
                items = [w.get(100 + s) or w.get(s) for s in range(1, 12)]
                if 111 in w and 11 in w:
                    items.append(w[11])  # a cash weapon is drawn in the real weapon's pose
                LOOKS[i] = (now + TTL, [x for x in items if x], pets[i])
    out = {r["id"]: {} for r in rows}
    for r in rows:
        if r["id"] in LOOKS:
            _, items, pets = LOOKS[r["id"]]
            look = "-".join(map(str, [*r["face"], *items])) + "".join(f"~{p['id']}" for p in pets[:3])
            out[r["id"]] = {"look": look, "pets": pets}
    return out


@functools.lru_cache(4096)
def portrait(look):
    look, *pets = look.split("~")
    skin, face, hair, *items = map(int, look.split("-"))
    kinds, female = {i // 10000 for i in items}, face // 1000 % 10 == 1
    if 105 not in kinds:  # no overall: the game's own undershirt and boxers fill an empty top or bottom
        if 104 not in kinds:
            items.append(1041046 if female else 1040036)
        if 106 not in kinds:
            items.append(1061039 if female else 1060026)
    return avatar.render(skin, face, hair, tuple(items), tuple(map(int, pets)))


def rankings(params):
    data = RANKINGS.get()
    if data is None:
        return 503, {"error": "database unavailable"}
    kind, job, sort = params.get("kind", "all"), params.get("job", ""), params.get("sort", "level")
    if kind not in ("all", "player", "bot") or sort not in ("level", "fame") or (job and job not in GROUPS):
        return 400, {"error": "bad parameter"}
    try:
        page = int(params.get("page", 1))
    except ValueError:
        return 400, {"error": "bad page"}
    ranked = data["ranked"].get((sort, kind, job))
    if ranked is None:
        ranked = data["ranked"][sort, kind, job] = [
            r for r in data[sort] if kind in ("all", "bot" if r["bot"] else "player") and (not job or GROUPS[job](r["job"]))]
    q = params.get("q", "").casefold()
    found = [(rank, r) for rank, r in enumerate(ranked, 1) if q in r["name"].casefold()]
    pages = max(1, -(-len(found) // PAGE))
    page = min(max(page, 1), pages)
    shown = found[(page - 1) * PAGE:page * PAGE]
    look = looks([r for _, r in shown])
    return 200, {"updated": data["updated"], "total": len(found), "pages": pages, "page": page,
                 "rows": [{"rank": rank, **{k: r[k] for k in PUBLIC}, **look[r["id"]]} for rank, r in shown]}


def load_char(cid):
    columns = "e.upgradeslots,e.level," + ",".join(f"e.`{s}`" for s in STATS)
    rows = build.query(
        f"SELECT 'c',str,dex,`int`,luk,maxhp,maxmp,map FROM characters WHERE id={cid:d};"
        f"SELECT 'e',i.position,i.itemid,{columns} FROM inventoryitems i "
        f"JOIN inventoryequipment e ON e.inventoryitemid=i.inventoryitemid "
        f"WHERE i.characterid={cid:d} AND i.inventorytype=-1 ORDER BY i.position DESC", timeout=20)
    char, equips = {}, []
    for row in rows:
        values = [int(x) for x in row[1:]]
        if row[0] == "c":
            char = dict(zip(("str", "dex", "int", "luk", "maxhp", "maxmp", "map"), values))
            continue
        position, item, slots, scrolled, *stats = values
        slot = -position
        cash = 100 < slot < 200
        equip = {"slot": slot - 100 if cash else slot, "itemId": item, "cash": cash, "slots": slots,
                 "scrolled": scrolled, "stats": {k: v for k, v in zip(STATS, stats) if v}}
        equips.append({k: v for k, v in equip.items() if k == "slot" or v})
    return {**char, "equips": equips}


CHARS = {}


def character(cid):
    data = RANKINGS.get()
    if data is None:
        return 503, {"error": "database unavailable"}
    if not re.fullmatch(r"[0-9]{1,10}", cid):
        return 400, {"error": "bad id"}
    row = data["byId"].get(int(cid))
    if row is None:
        return 404, {"error": "no such character"}
    cid = row["id"]
    detail = CHARS.setdefault(cid, Cached(lambda: load_char(cid))).get()
    if detail is None:
        return 503, {"error": "database unavailable"}
    return 200, {**{k: row[k] for k in PUBLIC}, **looks([row])[cid], **detail}


def safe_path(base, relative):
    """The file under base, or None for anything that tries to leave it."""
    if any(c in relative for c in "\\:\0") or ".." in relative.split("/"):
        return None
    path = (base / relative.lstrip("/")).resolve()
    return path if path.is_relative_to(base.resolve()) else None


ZIPPED = {}


def zipped(path, stamp, body):
    hit = ZIPPED.get(path)
    if not hit or hit[0] != stamp:
        hit = ZIPPED[path] = (stamp, gzip.compress(body, 6))
    return hit[1]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = 60

    def log_request(self, code="-", size="-"):
        pass

    def log_error(self, format, *args):
        pass  # only ever a client's mistake: an idle connection, or https sent to this http port

    def send(self, status, body, content_type, headers=(), gz=None):
        self.send_response(status)
        if status not in (204, 304):
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body if gz is None else gz)))
            if gz is not None:
                self.send_header("Content-Encoding", "gzip")
        self.send_header("X-Content-Type-Options", "nosniff")
        for name, value in headers:
            self.send_header(name, value)
        self.end_headers()
        if self.command != "HEAD" and status not in (204, 304):
            self.wfile.write(body if gz is None else gz)

    def accepts_gzip(self):
        return "gzip" in self.headers.get("Accept-Encoding", "")

    def json(self, status, obj):
        body = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode()
        gz = gzip.compress(body, 5) if self.accepts_gzip() and len(body) > 1000 else None
        self.send(status, body, "application/json; charset=utf-8", [("Cache-Control", "no-store")], gz)

    def file(self, path):
        stat = path.stat()
        stamp = (stat.st_mtime_ns, stat.st_size)
        etag = f'"{stamp[0]:x}-{stamp[1]:x}"'
        suffix = path.suffix.lower()
        image = path.is_relative_to((STATIC / "img").resolve())
        headers = [("ETag", etag), ("Cache-Control", "max-age=86400" if image else "no-cache"), ("Vary", "Accept-Encoding")]
        content_type = TYPES.get(suffix) or mimetypes.guess_type(path.name)[0] or "application/octet-stream"
        if content_type.startswith("text/") or suffix == ".json":
            content_type += "; charset=utf-8"
        if self.headers.get("If-None-Match") == etag:
            return self.send(304, b"", content_type, headers)
        body = path.read_bytes()
        gz = zipped(path, stamp, body) if suffix in (".json", ".js", ".css", ".html") and self.accepts_gzip() else None
        self.send(200, body, content_type, headers, gz)

    def route(self):
        if self.headers.get("Content-Length") or self.headers.get("Transfer-Encoding"):
            self.close_connection = True  # the body is never read, so the connection can't be reused
        if len(self.path) > 500 or not self.path.startswith("/"):
            return self.send(404, b"Not found", "text/plain")
        url = urlsplit(self.path)
        path = unquote(url.path)
        if path == "/api/rankings":
            return self.json(*rankings({k: v[0] for k, v in parse_qs(url.query).items()}))
        if path.startswith("/portrait/"):
            if not re.fullmatch(r"/portrait/\d{1,2}(-\d{1,7}){2,14}(~\d{7}){0,3}\.png", path):
                return self.send(404, b"Not found", "text/plain")
            return self.send(200, portrait(path[10:-4]), "image/png", [("Cache-Control", "max-age=86400")])
        if path.startswith("/api/char/"):
            return self.json(*character(path[len("/api/char/"):]))
        if path.startswith("/api/"):
            return self.json(404, {"error": "not found"})
        if path.startswith("/data/"):
            target = safe_path(DATA, path[len("/data/"):])
            if target and target.suffix != ".json":
                target = None
        else:
            target = safe_path(STATIC, path)
            if target and not target.is_file() and not path.startswith("/img/") and "." not in path.rsplit("/", 1)[-1]:
                target = STATIC / "index.html"  # client-side route
        if target and target.is_file():
            return self.file(target)
        # the client has no art for it: an empty answer shows the placeholder without an error in the browser's console
        self.send(204 if path.startswith("/img/") and path.endswith(".png") else 404, b"", "text/plain")

    def do_GET(self):
        try:
            self.route()
        except (ConnectionError, TimeoutError):
            self.close_connection = True
        except Exception:
            traceback.print_exc()
            self.close_connection = True
            self.send(500, b"Server error", "text/plain")

    do_HEAD = do_GET


def refresh_data():
    while True:
        try:
            importlib.reload(build)  # so the signature matches the build.py that will run
            stamp = build.DATA / "signature.txt"
            if not stamp.exists() or stamp.read_text() != build.signature():
                print("source data changed: rebuilding", flush=True)
                subprocess.run([sys.executable, str(build.WEB / "build.py")], check=True, timeout=600)
        except Exception as e:
            print(f"rebuild check failed: {e}", flush=True)
        time.sleep(REBUILD_EVERY)


class Server(ThreadingHTTPServer):
    request_queue_size = 128
    allow_reuse_address = False  # Windows would let a second server share the port

    def handle_error(self, request, client_address):
        if not isinstance(sys.exception(), ConnectionError):  # a browser that dropped its connection
            super().handle_error(request, client_address)

    def verify_request(self, request, client_address):
        return client_address[0].startswith(ALLOWED)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    server = Server((HOST, PORT), Handler)
    threading.Thread(target=refresh_data, daemon=True).start()
    print(f"http://127.0.0.1:{PORT}", flush=True)
    server.serve_forever()
