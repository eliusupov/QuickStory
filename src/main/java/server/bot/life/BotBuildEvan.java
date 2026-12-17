package server.bot.life;

import java.util.Map;

/**
 * The Evan line (key 221: 2200, 2210..2218), merged into BotBuild's maps. Skill ids and max levels are Skill.wz 2200-2218; every growth has its own SP book
 * (GameConstants.getSkillBook), so a stage lists only the skills of its growth. Rows: Bright Hub gameyum.com/maplestory/109742-evan-guide (A, twice as
 * likely), MSprite hidden-street.net/forum/threads/42950 (B: the active skill to 18 first), hidden-street.net/forum/threads/47039 (C: masteries first).
 * The guides give orders, no numbers per level. Magic Guard, Critical Magic, Magic Booster and every skill of the last two growths with a master level stay
 * at it (5 / 10) until the mastery book (BotEvanBooks) raises it.
 */
final class BotBuildEvan {
    private static final int INT = 256, LUK = 512;
    private static final int[][] NO_SP = {};

    private BotBuildEvan() {
    }

    private static final int[][] G1_A = {{22001001, 1}, {22000000, 20}, {22001001, 20}};
    private static final int[][] G1_B = {{22001001, 18}, {22000000, 20}, {22001001, 20}};
    private static final int[][] G2_A = {{22101001, 1}, {22101000, 20}, {22101001, 20}};
    private static final int[][] G2_B = {{22101000, 18}, {22101001, 20}, {22101000, 20}};
    private static final int[][] G3_A = {{22111001, 1}, {22111000, 20}, {22111001, 20}};
    private static final int[][] G3_B = {{22111000, 18}, {22111001, 20}, {22111000, 20}};
    private static final int[][] G3_C = {{22111001, 20}, {22111000, 20}};
    private static final int[][] G4 = {{22121000, 20}, {22121001, 20}};
    private static final int[][] G5 = {{22131000, 20}, {22131001, 20}};
    private static final int[][] G6_A = {{22141002, 1}, {22140000, 1}, {22140000, 15}, {22141002, 15}, {22141001, 20}, {22141003, 15}};
    private static final int[][] G6_C = {{22140000, 15}, {22141002, 15}, {22141001, 20}, {22141003, 15}};
    private static final int[][] G7 = {{22151001, 1}, {22151002, 1}, {22150000, 15}, {22151001, 20}, {22151002, 20}, {22151003, 10}};
    private static final int[][] G8 = {{22161001, 20}, {22160000, 10}, {22161002, 20}, {22161003, 15}};
    private static final int[][] G9 = {{22170001, 30}, {22171003, 30}, {22171002, 30}, {22171000, 30}, {22171004, 5}};
    private static final int[][] G10 = {{22181002, 1}, {22181002, 30}, {22181001, 30}, {22181000, 30}, {22181003, 20}};
    private static final BotBuild.Branch EVAN = new BotBuild.Branch(INT, LUK, 0, 3, new int[]{},
            new int[][][][]{{G1_A, G1_B}, {G2_A, G2_B}, {G3_A, G3_B, G3_C}, {G4}, {G5}, {G6_A, G6_C}, {G7}, {G8}, {G9}, {G10}}, null);

    private static final BotBuild.Variant[] EVAN_V = {new BotBuild.Variant("standard", 75, -1, NO_SP), new BotBuild.Variant("lukless", 25, 4, NO_SP)};

    static final Map<Integer, BotBuild.Variant[]> VARIANTS = Map.of(221, EVAN_V);
    static final Map<Integer, BotBuild.Branch> LINES = Map.of(221, EVAN);
    static final Map<Integer, BotBuild.Gear> GEAR = Map.of(221, new BotBuild.Gear(2, new int[]{137, 138}, 0));
}
