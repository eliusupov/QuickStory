package server.bot.fight;

import server.bot.BotCache;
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
 * Attack animation timing and action codes from the WZ data, the way the v84 client derives them
 * (bot-client-formulas.md section L: 0x406b93 body loader, 0x4556df frame scaling, 0x453dde 30 ms frame tick, 0x787373 attack speed).
 */
public final class BotTiming {
    /** One swing: body action name, its wire code, ms until the hit frame, ms until the animation ends. */
    public record Move(String action, int code, int hitMs, int totalMs) {
    }

    // Stances per weapon info/attack family; the v84 client plays only the codes of its own per-family tables (0x7887b9 / 0x7888dc: melee rows at 0xc34088, ranged rows at 0xc34238; the F rows are final attacks), the rest of a remote swing is dropped.
    private static final String[][] FAMILY = {
            null,
            {"stabO1", "stabO2", "swingO1", "swingO2", "swingO3"},
            {"swingT2", "swingP1", "swingP2", "stabT1", "stabT2"}, // spear and polearm: the client row 0xc340b8 in its order
            {"shoot1"},
            {"shoot2"},
            {"stabO1", "stabO2", "swingT1", "swingT2", "swingT3"},
            {"swingO2"},
            {"swingO1#24", "swingO2#25", "swingO3#26"}, // claw: the client's shoot-set aliases of swingO1..3
            {"stabO1", "stabO2"},
            {"shot"},
    };

    private record MoveKey(int skillId, int weaponId, int level10, int speed) {
    }

    private record TimeKey(String action, int skillId, String after, int level10, int speed) {
    }

    /** A body action's frame delays as the client loads them (|delay|), and for a composite the first frame with a positive delay (the hit); -1 for a plain one. */
    private record Frames(int[] delay, int composeHit) {
    }

    private static final int TICK = 30; // CAvatar::Update advances frames in 30 ms steps
    private static final int DOUBLE_STAB = 4001334; // the client takes 2 off its attack speed
    private static final Map<MoveKey, Move> AT_ZERO = new ConcurrentHashMap<>();
    private static final Map<String, Frames> BODY = new ConcurrentHashMap<>();
    private static final Map<String, Integer> FIRST = new ConcurrentHashMap<>();
    private static final Map<TimeKey, int[]> TIMED = new ConcurrentHashMap<>(); // action, speed -> {hitMs, totalMs}
    private static final Map<Integer, List<String>> ACTIONS = new ConcurrentHashMap<>(); // skill id -> Skill.wz action names (empty: none)
    private static final Map<Integer, Integer> PREPARE = new ConcurrentHashMap<>();
    private static final Map<Integer, Object[]> WEAPONS = new ConcurrentHashMap<>(); // {speed, family, afterimage}
    private static final List<String> CODES = List.of((
            "walk1 walk2 stand1 stand2 alert swingO1 swingO2 swingO3 swingOF swingT1 swingT2 swingT3 swingTF swingP1 swingP2 swingPF "
            + "stabO1 stabO2 stabOF stabT1 stabT2 stabTF shoot1 shoot2 swingO1 swingO2 swingO3 shootF swingO1 swingO3 stabO1 heal "
            + "proneStab prone fly jump ladder rope dead sit tired alert2 alert3 alert4 alert5 alert6 ladder2 rope2 shoot6 magic1 "
            + "magic2 magic3 magic5 burster1 burster2 savage avenger assaulter prone2 assassination assassinationS rush rush2 "
            + "brandish1 brandish2 sanctuary meteor paralyze blizzard genesis ninjastorm blast holyshield showdown resurrection "
            + "chainlightning smokeshell handgun somersault straight eburster backspin eorb screw doubleupper dragonstrike doublefire "
            + "triplefire fake airstrike edrain octopus backstep shot recovery fireburner coolingeffect fist timeleap rapidfire homing "
            + "ghostwalk ghoststand ghostjump ghostproneStab ghostfly ghostladder ghostrope ghostsit cannon torpedo darksight bamboo "
            + "pyramid wave blade souldriver firestrike flamegear stormbreak vampire float swingT2PoleArm swingP1PoleArm swingP2PoleArm "
            + "doubleSwing tripleSwing fullSwingDouble fullSwingTriple overSwingDouble overSwingTriple rollingSpin comboSmash comboFenrir "
            + "comboTempest finalCharge combatStep finalBlow finalToss magicmissile lightingBolt dragonBreathe breathe_prepare "
            + "dragonIceBreathe icebreathe_prepare blaze fireCircle illusion magicFlare elementalReset magicRegistance recoveryAura "
            + "magicBooster magicShield flameWheel killingWing OnixBlessing Earthquake soulStone dragonThrust ghostLettering darkFog slow "
            + "mapleHero Awakening shockwave demolition snatch windspear windshot fly2 fly2Move fly2Skill").split(" "));

    private static final Map<String, Integer> CODE_OF = new java.util.HashMap<>();

    static {
        for (int i = 0; i < CODES.size(); i++) {
            CODE_OF.putIfAbsent(CODES.get(i), i);
        }
    }

    private BotTiming() {
    }

    /** The client's integer attack speed (0x787373): weapon attackSpeed plus the booster and Speed Infusion (negative in the buff), 2..10. */
    public static int speed(int weaponSpeed, Integer booster) {
        return speed(weaponSpeed, booster, null);
    }

    public static int speed(int weaponSpeed, Integer booster, Integer infusion) {
        int s = weaponSpeed - (booster == null ? 0 : Math.abs(booster)) - (infusion == null ? 0 : Math.abs(infusion));
        return Math.max(2, Math.min(10, s));
    }

    /** Animation playback rate = 16 / (speed + 10): the client plays each frame in (speed + 10) / 16 of its WZ delay (0x45637f). */
    public static double rate(int speed) {
        return 16.0 / (Math.max(2, Math.min(10, speed)) + 10);
    }

    private static int frame(int delay, int speed) {
        return (Math.max(2, Math.min(10, speed)) + 10) * delay / 16;
    }

    public static int weaponSpeed(int weaponId) {
        return (int) weapon(weaponId)[0];
    }

    /** Wire action code: index in the client's own hard-coded action table (v84 binary, 0x4a8b24), the first slot holding the name; -1 if unknown. */
    static int code(String action) {
        return CODE_OF.getOrDefault(action, -1);
    }

    /**
     * Picks and times one swing. A skill's Skill.wz action wins; a skill without one, or a basic attack, uses the weapon's
     * stances (proneStab while lying down). `rnd` in [0,1) picks among alternatives.
     */
    public static Move move(int skillId, int weaponId, int charLevel, int speed, boolean prone, double rnd) {
        if (rnd == 0 && !prone) { // the pick prices every option at rnd 0 each tick
            return BotCache.get(AT_ZERO, new MoveKey(skillId, weaponId, charLevel / 10, speed), k -> compute(skillId, weaponId, charLevel, speed, false, 0));
        }
        return compute(skillId, weaponId, charLevel, speed, prone, rnd);
    }

    private static final String[] ARAN_BASIC = {"swingT2PoleArm", "swingP1PoleArm", "swingP2PoleArm"};

    /** An Aran's plain attack: the client plays action 0x7a + rnd % 3 (0x98927a..0x9892f2), not the polearm family row. */
    public static Move aranBasic(int weaponId, int charLevel, int speed, double rnd) {
        String action = ARAN_BASIC[(int) (rnd * ARAN_BASIC.length)];
        int[] t = timed(action, 0, (String) weapon(weaponId)[2], charLevel, speed);
        return new Move(action, code(action), t[0], t[1]);
    }

    static Move compute(int skillId, int weaponId, int charLevel, int speed, boolean prone, double rnd) {
        String action = skillId > 0 ? skillAction(skillId, rnd) : null;
        if (skillId == DOUBLE_STAB) {
            speed = Math.max(2, speed - 2);
        }
        if (action == null) {
            action = prone ? "proneStab" : regular(weaponId, rnd);
        }
        int alias = action.indexOf('#');
        int code = alias > 0 ? Integer.parseInt(action.substring(alias + 1)) : code(action);
        action = alias > 0 ? action.substring(0, alias) : action;
        if (action.equals("shot")) {
            action = "handgun"; // the client sends code 93 but plays the gun shot as this composite action
        }
        int[] t = timed(action, skillId, (String) weapon(weaponId)[2], charLevel, speed);
        return new Move(action, code, t[0], t[1]);
    }

    /** A buff cast plays its Skill.wz action when it has one; null when the skill has none (he keeps his stance). */
    public static Move cast(int skillId, int weaponId, int charLevel, int speed) {
        return skillAction(skillId, 0) == null ? null : move(skillId, weaponId, charLevel, speed, false, 0);
    }

    /** Ticked playing time of a body action at an attack speed, whatever skill started it. */
    public static int totalMs(String action, int speed) {
        return timed(action, 0, "", 0, speed)[1];
    }

    /** The action code a keydown press carries: Skill.wz prepare/action through the client table (0x4ae28a, loader 0x77f8d7, written at 0x9a9f2c); -1 when absent or unknown ("dash"). */
    public static int prepareCode(int skillId) {
        return BotCache.get(PREPARE, skillId, id -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
            String name = job == null ? null : DataTool.getString(job.getChildByPath("skill/" + id + "/prepare/action"), null);
            return name == null ? -1 : code(name);
        });
    }

    private static String regular(int weaponId, double rnd) {
        String[] list = regularStances(weaponId);
        return list[(int) (rnd * list.length)];
    }

    /** The stances a regular swing of this weapon may play, one picked at random per swing. */
    static String[] regularStances(int weaponId) {
        int family = (int) weapon(weaponId)[1];
        String[] list = family > 0 && family < FAMILY.length ? FAMILY[family] : null;
        if (list == null) {
            List<String> l = afterimageStances((String) weapon(weaponId)[2]);
            list = l.isEmpty() ? new String[]{"swingO1"} : l.toArray(new String[0]);
        }
        return list;
    }

    private static final java.util.Map<String, List<String>> STANCES = new java.util.concurrent.ConcurrentHashMap<>();

    private static List<String> afterimageStances(String after) {
        return BotCache.get(STANCES, after, BotTiming::readStances);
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
        List<String> list = BotCache.get(ACTIONS, skillId, id -> {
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

    /**
     * {hitMs, totalMs} of a body action at an attack speed. Every frame plays (speed + 10) / 16 of its delay (0x45637f) and frames advance in
     * 30 ms ticks (0x453dde), so the total is the tick count until the last frame ends. The hit is the scaled time before the first positive
     * composite frame, or before the afterimage's first frame (the recorded bow ball delays pin that, not the 0x98a567 effect time).
     */
    private static int[] timed(String action, int skillId, String after, int charLevel, int speed) {
        return BotCache.get(TIMED, new TimeKey(action, skillId, after, charLevel / 10, Math.max(2, Math.min(10, speed))), k -> {
            int[] raw = frames(action).delay();
            int hitFrame = frames(action).composeHit() >= 0 ? frames(action).composeHit() : firstFrame(skillId, after, action, charLevel);
            int hit = 0;
            for (int i = 0; i < Math.min(hitFrame, raw.length); i++) {
                hit += frame(raw[i], k.speed());
            }
            int played = 0;
            int left = raw.length == 0 ? 0 : frame(raw[0], k.speed());
            for (int i = 0; raw.length > 0; ) {
                played += TICK;
                left -= TICK;
                if (left <= 0) {
                    if (++i >= raw.length) {
                        break;
                    }
                    left += frame(raw[i], k.speed());
                }
            }
            return new int[]{hit, played};
        });
    }

    /** Body loader 0x406b93: a missing delay is 150 and a negative one counts by its size (a negative frame is before the hit of a composite). */
    private static Frames frames(String action) {
        return BotCache.get(BODY, action, k -> {
            Data a = DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("00002000.img").getChildByPath(k);
            List<Integer> delays = new ArrayList<>();
            int hit = -1;
            boolean composite = false;
            for (Data f : a == null ? List.<Data>of() : a) {
                if (!f.getName().chars().allMatch(Character::isDigit)) {
                    continue;
                }
                int d = DataTool.getIntConvert("delay", f, 150);
                composite |= f.getChildByPath("action") != null;
                if (hit < 0 && d >= 0) {
                    hit = delays.size();
                }
                delays.add(Math.abs(d));
            }
            int[] d = delays.stream().mapToInt(Integer::intValue).toArray();
            return new Frames(d, composite ? (hit < 0 ? d.length : hit) : -1);
        });
    }

    /** Frame the weapon swing starts on, from the afterimage (skill's own first, else the weapon's at char level / 10). */
    private static int firstFrame(int skillId, String after, String action, int charLevel) {
        return BotCache.get(FIRST, skillId + "/" + after + "/" + action + "/" + charLevel / 10, k -> readFirstFrame(skillId, after, action, charLevel));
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
        return BotCache.get(WEAPONS, weaponId, id -> {
            Data w = id == 0 ? null : DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("Weapon/" + String.format("%08d.img", id));
            if (w == null) {
                return new Object[]{6, 0, "barehands"};
            }
            return new Object[]{DataTool.getIntConvert("info/attackSpeed", w, 6), DataTool.getIntConvert("info/attack", w, 0),
                    DataTool.getString("info/afterImage", w, "")};
        });
    }
}
