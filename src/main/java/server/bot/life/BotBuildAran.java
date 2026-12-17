package server.bot.life;

import client.Character;
import client.Skill;
import client.SkillFactory;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The Aran line (key 211), merged into BotBuild's maps. Skill ids and max levels are Skill.wz 2100-2112; the rows follow the pre-Big Bang guides:
 * AyumiLove 2009/08/16/maplestory-aran-skills-skill-build/ (variant 0), hidden-street.net/forum/threads/41172 (Decayding, Infection, 4th job beta)
 * and .../41448 (Doyo, dexless). The guides name Combo Ability, Polearm Booster, Polearm Mastery, Final Charge, Combo Smash, Combo Drain and
 * Full Swing in their rows; the server gives those only through quests, so a row is skipped until the skill has been granted (ungranted).
 */
final class BotBuildAran {
    private static final int STR = 64, DEX = 128;
    private static final int DOUBLE_SWING = 21000002, COMBO_ABILITY = 21000000, COMBAT_STEP = 21001001, POLEARM_BOOSTER = 21001003;
    private static final int TRIPLE_SWING = 21100001, POLEARM_MASTERY = 21100000, FINAL_CHARGE = 21100002, BODY_PRESSURE = 21101003,
            COMBO_SMASH = 21100004, COMBO_DRAIN = 21100005;
    private static final int FULL_SWING = 21110002, COMBO_CRITICAL = 21110000, FINAL_CROSS = 21110003, SNOW_CHARGE = 21111005,
            ROLLING_SPIN = 21110006, SMART_KNOCKBACK = 21111001, COMBO_FENRIR = 21110004;
    private static final int MAPLE_WARRIOR = 21121000, HIGH_MASTERY = 21120001, OVER_SWING = 21120002, HIGH_DEFENSE = 21120004, FINAL_BLOW = 21120005,
            COMBO_TEMPEST = 21120006, COMBO_BARRIER = 21120007, FREEZE_STANDING = 21121003, HEROS_WILL = 21121008;
    private static final int[] QUEST_ONLY = {COMBO_ABILITY, POLEARM_BOOSTER, POLEARM_MASTERY, FINAL_CHARGE, COMBO_SMASH, COMBO_DRAIN, FULL_SWING};
    private static final int[][] NO_SP = {};

    private BotBuildAran() {
    }

    /** The quest-only skills of his build he has not been given (no level and no master level yet): his SP rows leave them alone. */
    static Set<Integer> ungranted(Character chr, int job) {
        Set<Integer> out = new HashSet<>();
        if (job / 100 != 21) {
            return out;
        }
        for (int id : QUEST_ONLY) {
            Skill sk = SkillFactory.getSkill(id);
            if (sk != null && chr.getSkillLevel(sk) == 0 && chr.getMasterLevel(sk) == 0) {
                out.add(id);
            }
        }
        return out;
    }

    // 1st job, 61 SP: A is AyumiLove's totals in the order of 41172, B is Doyo's dexless order (41448) with Double Swing 5 first, which Combat Step requires
    private static final int[][] AR1_A = {{DOUBLE_SWING, 20}, {COMBAT_STEP, 1}, {COMBO_ABILITY, 4}, {COMBAT_STEP, 15}, {COMBO_ABILITY, 5},
            {POLEARM_BOOSTER, 15}, {COMBO_ABILITY, 10}, {POLEARM_BOOSTER, 16}};
    private static final int[][] AR1_B = {{DOUBLE_SWING, 5}, {COMBAT_STEP, 5}, {DOUBLE_SWING, 10}, {COMBO_ABILITY, 10}, {DOUBLE_SWING, 20}, {POLEARM_BOOSTER, 20}, {COMBAT_STEP, 11}};

    // 2nd job, 121 SP: A AyumiLove, B 41172 level order, C Doyo
    private static final int[][] AR2_A = {{TRIPLE_SWING, 20}, {POLEARM_MASTERY, 20}, {COMBO_SMASH, 20}, {COMBO_DRAIN, 20}, {FINAL_CHARGE, 21}, {BODY_PRESSURE, 20}};
    private static final int[][] AR2_B = {{TRIPLE_SWING, 3}, {POLEARM_MASTERY, 20}, {TRIPLE_SWING, 20}, {COMBO_SMASH, 20}, {COMBO_DRAIN, 20}, {BODY_PRESSURE, 20},
            {FINAL_CHARGE, 21}};
    private static final int[][] AR2_C = {{TRIPLE_SWING, 3}, {POLEARM_MASTERY, 20}, {TRIPLE_SWING, 5}, {TRIPLE_SWING, 20}, {COMBO_DRAIN, 1}, {COMBO_SMASH, 20},
            {BODY_PRESSURE, 8}, {FINAL_CHARGE, 1}, {COMBO_DRAIN, 20}, {BODY_PRESSURE, 13}, {BODY_PRESSURE, 20}, {FINAL_CHARGE, 21}};

    // 3rd job, 151 SP: A AyumiLove, B Infection, C Decayding (41172), D Doyo
    private static final int[][] AR3_A = {{FULL_SWING, 20}, {COMBO_CRITICAL, 20}, {SMART_KNOCKBACK, 20}, {FINAL_CROSS, 30}, {SNOW_CHARGE, 20}, {COMBO_FENRIR, 30},
            {ROLLING_SPIN, 11}};
    private static final int[][] AR3_B = {{FULL_SWING, 1}, {COMBO_CRITICAL, 20}, {FULL_SWING, 20}, {SMART_KNOCKBACK, 20}, {SNOW_CHARGE, 20}, {COMBO_FENRIR, 30},
            {FINAL_CROSS, 30}, {ROLLING_SPIN, 11}};
    private static final int[][] AR3_C = {{FULL_SWING, 20}, {COMBO_CRITICAL, 20}, {SNOW_CHARGE, 20}, {SMART_KNOCKBACK, 20}, {COMBO_FENRIR, 30}, {FINAL_CROSS, 30},
            {ROLLING_SPIN, 11}};
    private static final int[][] AR3_D = {{FULL_SWING, 20}, {COMBO_CRITICAL, 20}, {COMBO_FENRIR, 3}, {COMBO_FENRIR, 30}, {SNOW_CHARGE, 20}, {SMART_KNOCKBACK, 10},
            {SMART_KNOCKBACK, 20}, {FINAL_CROSS, 30}, {ROLLING_SPIN, 11}};

    // 4th job: A is the 41172 beta order, B the bossing one (Combo Barrier before Freeze Standing); the three book skills sit at master level 10 until their books
    private static final int[][] AR4_A = {{HIGH_MASTERY, 2}, {OVER_SWING, 30}, {HIGH_MASTERY, 30}, {FREEZE_STANDING, 30}, {COMBO_BARRIER, 30}, {COMBO_TEMPEST, 30},
            {HIGH_DEFENSE, 30}, {FINAL_BLOW, 30}, {MAPLE_WARRIOR, 30}, {HEROS_WILL, 5}};
    private static final int[][] AR4_B = {{HIGH_MASTERY, 2}, {OVER_SWING, 30}, {HIGH_MASTERY, 30}, {COMBO_BARRIER, 30}, {FREEZE_STANDING, 30}, {COMBO_TEMPEST, 30},
            {HIGH_DEFENSE, 30}, {FINAL_BLOW, 30}, {MAPLE_WARRIOR, 30}, {HEROS_WILL, 5}};

    // AP: 41172 auto-assign then 3 STR : 2 DEX (the warrior rule) to the DEX cap: regular about 80, low 40-60, dexless DEX 4 (41448; 41172 allows 30)
    private static final BotBuild.Branch ARAN = new BotBuild.Branch(STR, DEX, 80, BotBuild.WARRIOR, new int[]{},
            new int[][][][]{{AR1_A, AR1_B}, {AR2_A, AR2_B, AR2_C}, {AR3_A, AR3_B, AR3_C, AR3_D}, {AR4_A, AR4_B}}, null);

    private static final BotBuild.Variant[] ARAN_V = {new BotBuild.Variant("standard", 60, -1, NO_SP), new BotBuild.Variant("lowdex", 30, 50, NO_SP),
            new BotBuild.Variant("dexless", 10, 4, NO_SP)};

    static final Map<Integer, BotBuild.Variant[]> VARIANTS = Map.of(211, ARAN_V);
    static final Map<Integer, BotBuild.Branch> LINES = Map.of(211, ARAN);
    static final Map<Integer, BotBuild.Gear> GEAR = Map.of(211, new BotBuild.Gear(1, new int[]{144}, 0));
}
