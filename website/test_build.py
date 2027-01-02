"""Self-check: python website/test_build.py"""
import build
import serve

rates = {"exp": 1, "meso": 2, "drop": 1, "boss": 10, "quest": 1}
sets = build.java_sets()


def drop(item, chance, lo=1, hi=1, boss=False, multi=True):
    return build.mob_drop(item, chance, lo, hi, boss, rates, sets, multi)


# equip: x1.5; boss: int(2000 * 0.15f) = 300, x10
assert drop(1302000, 2000) == (1, 1, build.pct(3000 / 999999))
assert drop(1302000, 2000, boss=True) == (1, 1, build.pct(3000 / 999999))
# arrows and filtered scrolls never drop
assert drop(2060000, 30000, 1, 5) is None
assert drop(2040000, 300) is None
# scroll x2.5, x0.25 on a boss
assert drop(2040702, 300)[2] == build.pct(750 / 999999)
assert drop(2040702, 300, boss=True)[2] == build.pct(750 / 999999)
# capped
assert drop(4000019, 900000)[2] == 100.0
# quantity: max exclusive when min != max, mesos carry the meso rate
assert drop(2000000, 20000, 2, 5)[:2] == (2, 4)
assert drop(0, 400000, 14, 21)[:2] == (28, 40)
assert drop(2000000, 20000)[:2] == (1, 1)
# several rolls of one equip: rand(1, 2) rolls
p = build.roll(300000)
assert drop(1002357, 200000, 1, 2)[1:] == (2, build.pct(1 - ((1 - p) + (1 - p) ** 2) / 2))
# global drop: no multiplier, only the world rate
assert build.pct(build.roll(2000 * rates["drop"])) == build.pct(2000 / 999999)
assert build.pct(build.roll(2000000)) == 100.0

resolve = build.resolver({"p": {1: "Sera"}, "t": {4000000: "Shell"}, "o": {100100: "Snail"}, "m": {1: "Town"},
                          "q": {1001004: "Power Strike"}})
assert resolve("#b#p1##k at #m1#: #r#t4000000##k #c4000000#/5 #o 100100##s1001004#") == "Sera at Town: Shell Snail"
assert resolve("Hi #h #!\\r\\n#L0##e#q1001004##l#i4000000:#") == "Hi adventurer!\nPower Strike"
assert resolve("#Yeti# #cNote# #fUI/UIWindow.img/QuestIcon/4/0#") == "Yeti Note"

# quest progress counters go, and so does a block that only repeats the needed items and mobs
hunt = "Hunt.\\n\\n#t4000000# #b#c4000000##k / 1 \\n#o100100# #r#a21731##k"
assert resolve(hunt, {"shell", "snail"}) == "Hunt."
assert resolve(hunt, {"shell"}) == "Hunt.\n\nSnail"

# revive chain with a cycle; a mob located by itself keeps its own maps
got = build.revive_maps({1: {10}, 5: {50}}, {1: [2], 2: [3], 3: [2, 5]})
assert got == {1: {10}, 2: {10}, 3: {10}, 5: {50}}

# script rewards: dead and branch-only gains stay out, literals and same-file vars count
js = """var n = 3;
function start() { qm.gainItem(2010007, 1); qm.forceStartQuest(); }
function end() {
    if (qm.isQuestCompleted(7)) { qm.gainExp(999); }
    // qm.gainExp(5);
    qm.gainExp(10); qm.gainItem(2010000, n); qm.gainItem(4000000, -2);
    if (x) { qm.gainItem(1, 1); } else { qm.gainItem(pick, 1); }
    qm.forceCompleteQuest();
}"""
got = build.script_rewards(js, 7, True, True)
assert got["completes"] == "end" and got["start"] == ([("gainItem", (2010007, 1))], False)
assert got["end"] == ([("gainExp", 10), ("gainItem", (2010000, 3)), ("gainItem", (4000000, -2))], True)

# a required count of 0 or less means the item must not be held
assert build.required_items([{"id": "1", "count": "2"}, {"id": "2"}, {"id": "3", "count": "-1"}]) == ([[1, 2]], [2, 3])

# job / gender limits
assert build.item_label({"job": "2099202"}) == "Warrior / Dawn Warrior / Aran"
assert build.item_label({"gender": "0"}) == "Male" and build.item_label({}) == ""

for bad in ("../build.py", "a/../../config.yaml", "..\\config.yaml", "C:/Windows/win.ini", "//server/share/x"):
    got = serve.safe_path(serve.STATIC, bad)
    assert got is None or got.is_relative_to(serve.STATIC.resolve()), bad
assert serve.safe_path(serve.STATIC, "../build.py") is None
assert serve.safe_path(serve.STATIC, "/app.js") == (serve.STATIC / "app.js").resolve()
print("ok")
