"""Standing character portrait from static/img/char (written by extract/)."""
import io
import json
from functools import lru_cache
from pathlib import Path

from PIL import Image

CHAR = Path(__file__).resolve().parent / "static" / "img" / "char"
# Who wins a vslot code, by id // 10000: cap, accessories, cape, overall, coat, shoes, pants, glove, shield.
PRIORITY = (100, 101, 102, 103, 110, 105, 104, 107, 106, 108, 109)


@lru_cache(1)
def meta():
    data = json.loads((CHAR / "meta.json").read_text(encoding="utf-8"))
    data["rank"] = {name: i for i, name in enumerate(data["zmap"])}
    return data


@lru_cache(4096)
def parts(item, pose):
    """[(name, z, image, origin, map)] of one item in one pose."""
    rows = meta()["items"][str(item)]["p"].get(pose)
    if not rows:
        return ()
    with Image.open(CHAR / f"{item}.png") as sheet:
        sheet = sheet.convert("RGBA")
    return tuple((name, z, sheet.crop((x, 0, x + w, h)), (ox, oy), anchors or {})
                 for name, z, x, w, h, ox, oy, anchors in rows)


def codes(slots):
    return [slots[i:i + 2] for i in range(0, len(slots or ""), 2)]


def depth(z):
    """Larger is further back."""
    if isinstance(z, str):
        return meta()["rank"].get(z, len(meta()["zmap"]))
    return len(meta()["zmap"]) - z if z < 0 else -1 - z


def render(skin: int, face: int, hair: int, items: tuple[int, ...], pets: tuple[int, ...] = ()) -> bytes:
    known, smap = meta()["items"], meta()["smap"]
    if str(2000 + skin) not in known:
        skin = 0
    worn = [i for i in items if str(i) in known]
    weapon = next((i for i in worn if 130 <= i // 10000 < 160), None)
    cash = next((i for i in worn if i // 10000 == 170), None)

    stands = known[str(weapon)]["p"] if weapon else {}
    pose = "stand2" if "stand2" in stands and "stand1" not in stands else "stand1"
    other = "stand1" if pose == "stand2" else "stand2"

    held, prefix = weapon, ""
    if cash and weapon:
        kind = f"{weapon // 10000 % 100}/"
        if any(k.startswith(kind) for k in known[str(cash)]["p"]):
            held, prefix = cash, kind

    # Body and head come first: they define the anchors everything else hangs on.
    wear = sorted((i for i in worn if i // 10000 in PRIORITY), key=lambda i: PRIORITY.index(i // 10000))
    drawn = [2000 + skin, 12000 + skin, face, hair, *wear, *([held] if held else [])]
    drawn = [i for i in drawn if str(i) in known]

    owner = {}
    for item in sorted(drawn, key=lambda i: (i // 10000 not in PRIORITY, i in (2000 + skin, 12000 + skin))):
        for code in codes(known[str(item)]["v"]):
            owner.setdefault(code, item)

    anchors, layers = {}, []
    for item in drawn:
        pre = prefix if item == held else ""
        found = parts(item, pre + pose) or parts(item, pre + "default") or parts(item, pre + other)
        own = set(codes(known[str(item)]["v"]))
        shades = {name.partition(":")[2] for name, *_ in found if name.startswith("hairShade:")}
        shade = f"hairShade:{skin if str(skin) in shades else 0}"
        for name, z, image, (ox, oy), joints in found:
            if name.startswith("hairShade:") and name != shade:
                continue
            spot = next(((anchors[k][0] - v[0], anchors[k][1] - v[1]) for k, v in joints.items() if k in anchors), None)
            if spot is None and anchors:
                continue  # nothing to hang it on
            x, y = spot or (0, 0)
            for k, v in joints.items():
                anchors.setdefault(k, (x + v[0], y + v[1]))
            slots = codes(smap.get(z)) if isinstance(z, str) else ()
            if all(owner[c] == item for c in slots if c in own):
                layers.append((depth(z), image, x - ox, y - oy))

    for pet in pets:  # beside the character, on the ground it stands on (y = 0)
        file = CHAR.parent / "pet" / f"{pet}.png"
        if file.exists():
            image = Image.open(file).convert("RGBA")
            layers.append((0, image, max(x + i.width for _, i, x, _ in layers) + 3, -image.height))

    left, top = min(x for _, _, x, _ in layers), min(y for _, _, _, y in layers)
    out = Image.new("RGBA", (max(x + i.width for _, i, x, _ in layers) - left, max(y + i.height for _, i, _, y in layers) - top))
    for _, image, x, y in sorted(layers, key=lambda layer: -layer[0]):
        out.alpha_composite(image, (x - left, y - top))
    out = out.crop(out.getbbox())
    png = io.BytesIO()
    out.save(png, "PNG")
    return png.getvalue()
