package server.bot.life;

import java.util.Map;

/**
 * The Cygnus lines (keys 111 Dawn Warrior, 121 Blaze Wizard, 131 Wind Archer, 141 Night Walker, 151 Thunder Breaker), merged into BotBuild's maps.
 * Skill ids and max levels are Skill.wz 11xx-15xx (the constants.skills classes carry some v83 ids). A row {skill, level, minLevel} is spent only from
 * minLevel on and holds back the rows after it: the guides save SP for these 3rd-job skills; neither Skill.wz nor the server gates them.
 */
final class BotBuildCygnus {
    private static final int STR = 64, DEX = 128, INT = 256, LUK = 512;
    private static final int[][] NO_SP = {};

    private BotBuildCygnus() {
    }

    // xtreme702 hidden-street.net/forum/threads/41316 , Lionheart .../40186 (Dawn Warrior); AP Normal / Low / Dexless as in WARRIOR_V
    private static final int[][] DW1_A = {{11000000, 10}, {11001002, 1}, {11001003, 20}, {11001002, 20}, {11001004, 10}, {11001001, 1}};
    private static final int[][] DW1_B = {{11000000, 10}, {11001001, 10}, {11001004, 1}, {11001002, 1}, {11001003, 20}, {11001002, 20}};
    private static final int[][] DW1_C = {{11000000, 10}, {11001002, 5}, {11001004, 1}, {11001003, 20}, {11001002, 20}, {11001004, 11}};
    private static final int[][] DW2_A = {{11101005, 1}, {11100000, 19}, {11101001, 12}, {11101004, 21}, {11101003, 20}, {11101002, 30}, {11101005, 10},
            {11101001, 20}, {11100000, 20}};
    private static final int[][] DW2_B = {{11100000, 3}, {11101004, 30}, {11101003, 20}, {11101002, 30}, {11101005, 10}, {11100000, 20}, {11101001, 11}};
    private static final int[][] DW2_C = {{11101005, 10}, {11100000, 20}, {11101004, 30}, {11101003, 20}, {11101001, 20}, {11101002, 21}};
    private static final int[][] DW3_A = {{11111006, 21}, {11111001, 20}, {11111007, 20}, {11111004, 30, 100}, {11111006, 30}, {11110005, 20, 110}, {11111003, 20}, {11111002, 11}};
    private static final int[][] DW3_B = {{11111007, 20}, {11111006, 30}, {11111001, 20}, {11111004, 30, 100}, {11110005, 20, 110}, {11111003, 20}, {11111002, 11}};
    private static final int[][] DW3_C = {{11111006, 30}, {11111007, 20}, {11111001, 20}, {11111004, 30, 100}, {11110005, 20, 110}, {11111003, 20}, {11111002, 11}};
    private static final BotBuild.Branch DAWN_WARRIOR = new BotBuild.Branch(STR, DEX, 60, BotBuild.WARRIOR, new int[]{},
            new int[][][][]{{DW1_A, DW1_B, DW1_C}, {DW2_A, DW2_B, DW2_C}, {DW3_A, DW3_B, DW3_C}}, null);

    // AyumiLove 2008/10/31/maplestory-knights-of-cygnus-flame-wizard-skill-build-guide-oz/ (Magic Guard before Magic Armor: it requires it; resetStats gives a Blaze Wizard 6 SP more, spent on Magic Armor)
    private static final int[][] BW1 = {{12001003, 20}, {12001004, 20}, {12001001, 10}, {12001002, 1}, {12000000, 10}, {12001002, 10}};
    private static final int[][] BW2 = {{12101003, 1}, {12101006, 20}, {12101005, 20}, {12101004, 20}, {12101003, 20}, {12101002, 1}, {12101001, 20}, {12101000, 20}};
    private static final int[][] BW3_A = {{12111005, 30}, {12111006, 30}, {12110001, 20}, {12111004, 20}, {12110000, 11}, {12111002, 20}, {12111003, 20}};
    private static final int[][] BW3_B = {{12111006, 30}, {12111005, 30}, {12110001, 20}, {12111004, 20}, {12110000, 11}, {12111002, 20}, {12111003, 20}};
    private static final BotBuild.Branch BLAZE_WIZARD = new BotBuild.Branch(INT, LUK, 0, 3, new int[]{},
            new int[][][][]{{BW1}, {BW2}, {BW3_A, BW3_B}}, null);

    // SienZ hidden-street.net/forum/threads/38597 (Mastery-first from its replies for variant B); the bow needs no STR until about level 65 (it gives no numbers: the Hunter rule)
    private static final int[][] WA1 = {{13001004, 1}, {13000001, 8}, {13001003, 20}, {13000000, 20}, {13001004, 20}};
    private static final int[][] WA2_A = {{13101005, 20}, {13100000, 19}, {13101006, 10}, {13101001, 6}, {13100004, 20}, {13101003, 1}, {13101001, 20},
            {13101003, 20}, {13101002, 1}, {13100000, 20}, {13001002, 10}};
    private static final int[][] WA2_B = {{13100000, 20}, {13101005, 20}, {13101006, 10}, {13101001, 6}, {13100004, 20}, {13101003, 1}, {13101001, 20},
            {13101003, 20}, {13101002, 1}, {13001002, 10}};
    private static final int[][] WA3 = {{13111005, 1}, {13111006, 20}, {13111005, 10}, {13111007, 20}, {13111001, 30}, {13111004, 20}, {13111002, 20, 100},
            {13110003, 20, 110}, {13111000, 20}};
    private static final BotBuild.Branch WIND_ARCHER = new BotBuild.Branch(DEX, STR, 0, 5, new int[]{},
            new int[][][][]{{WA1}, {WA2_A, WA2_B}, {WA3}}, null);

    // Ratatosk hidden-street.net/forum/threads/39291 , CaiStiify .../43848 (Night Walker); the thief rule of ASSASSIN
    private static final int[][] NW1_A = {{14001004, 20}, {14000000, 10}, {14000001, 8}, {14001002, 3}, {14001003, 10}, {14001005, 10}};
    private static final int[][] NW1_B = {{14001004, 20}, {14000000, 10}, {14000001, 8}, {14001002, 3}, {14001005, 7}, {14001003, 10}, {14001005, 20}};
    private static final int[][] NW2 = {{14101004, 20}, {14100000, 20}, {14100001, 30}, {14101002, 11}, {14101003, 20}, {14101006, 20}};
    private static final int[][] NW3 = {{14111006, 30}, {14111000, 30}, {14111002, 30}, {14111005, 20, 100}, {14110004, 20, 110}, {14110003, 20}, {14111001, 1}};
    private static final BotBuild.Branch NIGHT_WALKER = new BotBuild.Branch(LUK, DEX, 70, BotBuild.RATIO, new int[]{},
            new int[][][][]{{NW1_A, NW1_B}, {NW2}, {NW3}}, null);

    // AyumiLove 2008/10/20/maplestory-knights-of-cygnus-hawkeye-pirate-lightning-striker/ , Philo hidden-street.net/forum/threads/41407 (Booster and Charge builds); Knuckle Booster 20 first: Speed Infusion requires it
    private static final int[][] TB1_A = {{15001004, 20}, {15001002, 20}, {15001003, 10}, {15000000, 10}, {15001001, 1}};
    private static final int[][] TB1_B = {{15000000, 10}, {15001001, 20}, {15001002, 20}, {15001003, 10}, {15001004, 1}};
    private static final int[][] TB2_A = {{15101003, 20}, {15100000, 10}, {15100001, 20}, {15101002, 20}, {15100004, 20}, {15101005, 20}, {15101006, 11}};
    private static final int[][] TB2_B = {{15100000, 10}, {15100001, 20}, {15101003, 20}, {15100004, 20}, {15101002, 20}, {15101005, 20}, {15101006, 11}};
    private static final int[][] TB2_C = {{15100000, 10}, {15100001, 20}, {15101003, 20}, {15100004, 20}, {15101005, 20}, {15101006, 20}, {15101002, 11}};
    private static final int[][] TB3_A = {{15101002, 20}, {15111007, 30}, {15110000, 20}, {15111001, 20}, {15111006, 20}, {15111002, 10}, {15111003, 20},
            {15111004, 20, 100}, {15111005, 11, 110}};
    private static final int[][] TB3_B = {{15101002, 20}, {15110000, 20}, {15111007, 30}, {15111001, 20}, {15111002, 10}, {15111003, 20}, {15111004, 20, 100},
            {15111005, 20, 110}, {15111006, 11}};
    private static final BotBuild.Branch THUNDER_BREAKER = new BotBuild.Branch(STR, DEX, 0, 5, new int[]{},
            new int[][][][]{{TB1_A, TB1_B}, {TB2_A, TB2_B, TB2_C}, {TB3_A, TB3_B}}, null);

    // xtreme702's four Dawn Warrior AP builds: normal (DEX cap 60, the Branch's), high (80), low (50), dexless (DEX 4)
    private static final BotBuild.Variant[] DAWN_V = {new BotBuild.Variant("standard", 45, -1, NO_SP), new BotBuild.Variant("high", 15, 80, NO_SP),
            new BotBuild.Variant("lowdex", 30, 50, NO_SP), new BotBuild.Variant("dexless", 10, 4, NO_SP)};
    private static final BotBuild.Variant[] BLAZE_V = {new BotBuild.Variant("standard", 75, -1, NO_SP), new BotBuild.Variant("lukless", 25, 4, NO_SP)}; // guides: LUK 4, all INT
    private static final BotBuild.Variant[] ARCHER_V = {new BotBuild.Variant("standard", 75, -1, NO_SP), new BotBuild.Variant("pure", 25, 25, NO_SP)};
    private static final BotBuild.Variant[] SIN_V = {new BotBuild.Variant("standard", 50, -1, NO_SP), new BotBuild.Variant("lowdex", 20, 50, NO_SP), new BotBuild.Variant("dexless", 30, 25, NO_SP)};
    private static final BotBuild.Variant[] PIRATE_V = {new BotBuild.Variant("standard", 80, -1, NO_SP), new BotBuild.Variant("pure", 20, 25, NO_SP)};

    static final Map<Integer, BotBuild.Variant[]> VARIANTS = Map.of(111, DAWN_V, 121, BLAZE_V, 131, ARCHER_V, 141, SIN_V, 151, PIRATE_V);
    static final Map<Integer, BotBuild.Branch> LINES = Map.of(111, DAWN_WARRIOR, 121, BLAZE_WIZARD, 131, WIND_ARCHER, 141, NIGHT_WALKER, 151, THUNDER_BREAKER);
    static final Map<Integer, BotBuild.Gear> GEAR = Map.of(
            111, new BotBuild.Gear(1, new int[]{140, 130}, 0),
            121, new BotBuild.Gear(2, new int[]{137, 138}, 0),
            131, new BotBuild.Gear(4, new int[]{145}, 2060),
            141, new BotBuild.Gear(8, new int[]{147}, 2070),
            151, new BotBuild.Gear(16, new int[]{148}, 0));
}
