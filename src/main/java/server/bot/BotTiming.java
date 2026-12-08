package server.bot;

import provider.Data;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Attack animation timing and action codes from the WZ data, the way the client derives them
 * (HeavenClient: BodyDrawInfo, Char.get_attackdelay, Player.get_integer_attackspeed).
 */
final class BotTiming {
    /** One swing: body action name, its wire code, ms until the hit frame, ms until the animation ends. */
    record Move(String action, int code, int hitMs, int totalMs) {
    }

    // Stances per weapon info/attack family (HeavenClient CharLook.getattackstance); 0 and 8 come from the afterimage.
    private static final String[][] FAMILY = {
            null,
            {"stabO1", "stabO2", "swingO1", "swingO2", "swingO3"},
            {"stabT1", "swingP1"},
            {"shoot1"},
            {"shoot2"},
            {"stabO1", "stabO2", "swingT1", "swingT2", "swingT3"},
            {"swingO1", "swingO2"},
            {"swingO1", "swingO2"},
            null,
            {"handgun"},
    };

    private static final Map<String, int[]> BODY = new ConcurrentHashMap<>(); // action -> {hitMs, totalMs}
    private static final Map<Integer, List<String>> ACTIONS = new ConcurrentHashMap<>(); // skill id -> Skill.wz action names (empty: none)
    private static final Map<Integer, Object[]> WEAPONS = new ConcurrentHashMap<>(); // {speed, family, afterimage}
    private static volatile List<String> codes;

    private BotTiming() {
    }

    /** The client's integer attack speed: weapon attackSpeed plus the booster (a negative value in the buff), never below 2. */
    static int speed(int weaponSpeed, Integer booster) {
        return Math.max(2, weaponSpeed - (booster == null ? 0 : Math.abs(booster)));
    }

    /** Animation playback rate, speed 6 = 1.0x, 0.1 per step (v84 recordings: bow shoot1 800 ms and gun doublefire 550 ms at speed 5 repeat every ~730 and ~500 ms). */
    static double rate(int speed) {
        return 1.6 - speed / 10.0;
    }

    static int scale(int ms, int speed) {
        return (int) (ms / rate(speed));
    }

    static int weaponSpeed(int weaponId) {
        return (int) weapon(weaponId)[0];
    }

    /** Wire action code: position of the action in Character.wz 00002000.img, counted from walk1 (same order as the client's table, 0..33 match it exactly), -1 if unknown. */
    static int code(String action) {
        if (codes == null) {
            List<String> names = new ArrayList<>();
            Data body = DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("00002000.img");
            boolean on = false;
            for (Data d : body) {
                on |= d.getName().equals("walk1");
                if (on) {
                    names.add(d.getName());
                }
            }
            codes = names;
        }
        return codes.indexOf(action);
    }

    /**
     * Picks and times one swing. A skill's Skill.wz action wins; a skill without one, or a basic attack, uses the weapon's
     * stances (proneStab while lying down). `rnd` in [0,1) picks among alternatives.
     */
    static Move move(int skillId, int weaponId, int charLevel, int speed, boolean prone, double rnd) {
        String action = skillId > 0 ? skillAction(skillId, rnd) : null;
        String after = (String) weapon(weaponId)[2];
        if (action == null) {
            action = prone ? "proneStab" : regular(weaponId, rnd);
        }
        if (action.equals("shot")) {
            action = "handgun"; // the client plays the gun shot as this composite action
        }
        int[] t = body(action, skillId, after, charLevel);
        return new Move(action, code(action), scale(t[0], speed), scale(t[1], speed));
    }

    /** A buff cast plays its Skill.wz action when it has one; null when the skill has none (he keeps his stance). */
    static Move cast(int skillId, int weaponId, int charLevel, int speed) {
        return skillAction(skillId, 0) == null ? null : move(skillId, weaponId, charLevel, speed, false, 0);
    }

    private static String regular(int weaponId, double rnd) {
        int family = (int) weapon(weaponId)[1];
        String[] list = family > 0 && family < FAMILY.length ? FAMILY[family] : null;
        if (list == null) {
            List<String> l = afterimageStances((String) weapon(weaponId)[2]);
            list = l.isEmpty() ? new String[]{"swingO1"} : l.toArray(new String[0]);
        }
        return list[(int) (rnd * list.length)];
    }

    private static final java.util.Map<String, List<String>> STANCES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Integer> FIRST = new java.util.concurrent.ConcurrentHashMap<>();

    private static List<String> afterimageStances(String after) {
        return STANCES.computeIfAbsent(after, BotTiming::readStances);
    }

    private static List<String> readStances(String after) {
        List<String> out = new ArrayList<>();
        Data lvl = after.isEmpty() ? null : DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("Afterimage/" + after + ".img");
        lvl = lvl == null ? null : lvl.getChildByPath("0");
        if (lvl != null) {
            for (Data s : lvl) {
                String n = s.getName();
                if ((n.startsWith("swing") || n.startsWith("stab")) && !n.endsWith("F")) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    private static String skillAction(int skillId, double rnd) {
        List<String> list = ACTIONS.computeIfAbsent(skillId, id -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
            Data acts = job == null ? null : job.getChildByPath("skill/" + id + "/action");
            List<String> out = new ArrayList<>();
            for (Data a : acts == null ? List.<Data>of() : acts.getChildren()) {
                out.add(DataTool.getString(a, null));
            }
            return out;
        });
        return list.isEmpty() ? null : list.get((int) (rnd * list.size()));
    }

    /** {hitMs, totalMs} at playback rate 1 for a body action; skills with their own afterimage override the weapon's. */
    private static int[] body(String action, int skillId, String after, int charLevel) {
        return BODY.computeIfAbsent(action + "/" + skillId + "/" + after + "/" + charLevel / 10, k -> {
            Data a = DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("00002000.img").getChildByPath(action);
            if (a == null) {
                return new int[]{0, 0};
            }
            int total = 0;
            int hit = -1;
            int first = firstFrame(skillId, after, action, charLevel);
            int i = 0;
            for (Data f : a) {
                if (!f.getName().chars().allMatch(Character::isDigit)) {
                    continue;
                }
                int d = DataTool.getIntConvert("delay", f, 0);
                if (f.getChildByPath("action") != null) { // composite: sign marks the hit frame, 0 means 100 and hits
                    d = d == 0 ? 100 : d;
                    if (hit < 0 && d > 0) {
                        hit = total;
                    }
                    total += Math.abs(d);
                } else {
                    if (hit < 0 && i >= first) {
                        hit = total;
                    }
                    total += d <= 0 ? 100 : d;
                }
                i++;
            }
            return new int[]{hit < 0 ? total : hit, total};
        });
    }

    /** Frame the weapon swing starts on, from the afterimage (skill's own first, else the weapon's at char level / 10). */
    private static int firstFrame(int skillId, String after, String action, int charLevel) {
        return FIRST.computeIfAbsent(skillId + "/" + after + "/" + action + "/" + charLevel / 10, k -> readFirstFrame(skillId, after, action, charLevel));
    }

    private static int readFirstFrame(int skillId, String after, String action, int charLevel) {
        DataProvider chr = DataProviderFactory.getDataProvider(WZFiles.CHARACTER);
        Data node = null;
        if (skillId > 0) {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", skillId / 10000));
            Data sk = job == null ? null : job.getChildByPath("skill/" + skillId + "/afterimage");
            if (sk != null && !sk.getChildren().isEmpty()) {
                node = sk.getChildren().get(0).getChildByPath(action);
            }
        }
        if (node == null && !after.isEmpty()) {
            Data img = chr.getData("Afterimage/" + after + ".img");
            for (int lv = charLevel / 10; img != null && node == null && lv >= 0; lv--) {
                Data l = img.getChildByPath(String.valueOf(lv));
                node = l == null ? null : l.getChildByPath(action);
            }
        }
        int first = 0;
        for (Data n : node == null ? List.<Data>of() : node.getChildren()) {
            if (n.getName().chars().allMatch(Character::isDigit)) {
                first = Integer.parseInt(n.getName());
            }
        }
        return first;
    }

    /** {attackSpeed, info/attack family, afterImage name}; barehanded = 6, family 0. */
    private static Object[] weapon(int weaponId) {
        return WEAPONS.computeIfAbsent(weaponId, id -> {
            Data w = id == 0 ? null : DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("Weapon/" + String.format("%08d.img", id));
            if (w == null) {
                return new Object[]{6, 0, "barehands"};
            }
            return new Object[]{DataTool.getIntConvert("info/attackSpeed", w, 6), DataTool.getIntConvert("info/attack", w, 0),
                    DataTool.getString("info/afterImage", w, "")};
        });
    }
}
