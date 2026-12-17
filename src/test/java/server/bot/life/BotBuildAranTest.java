package server.bot.life;

import client.creator.MakeCharInfo;
import client.creator.MakeCharInfoValidator;
import org.junit.jupiter.api.Test;
import provider.Data;
import provider.DataProviderFactory;
import provider.wz.WZFiles;
import server.bot.JobFamily;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotBuildAranTest {
    private static final int STR = 64, DEX = 128;

    private static Data skill(int id) {
        return DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000)).getChildByPath("skill/" + id);
    }

    private static int max(int id) {
        return skill(id).getChildByPath("level").getChildren().size();
    }

    /** Skill.wz `req`: every row, in order and across the four jobs, comes after the skills the client asks for it. */
    @Test
    void everyRowFollowsTheSkillsItRequiresAndStaysWithinItsMaxLevel() {
        var b = BotBuild.LINES.get(211);
        for (int v = 0; v < 4; v++) {
            Map<Integer, Integer> have = new HashMap<>();
            for (int st = 0; st < b.sp().length; st++) {
                for (int[] row : b.sp()[st][Math.min(v, b.sp()[st].length - 1)]) {
                    assertTrue(row[1] <= max(row[0]), "skill " + row[0] + " target " + row[1]);
                    Data req = skill(row[0]).getChildByPath("req");
                    if (req != null) {
                        for (Data r : req.getChildren()) {
                            int need = provider.DataTool.getInt(r);
                            int id = Integer.parseInt(r.getName());
                            assertTrue(have.getOrDefault(id, 0) >= need || id / 10000 < 2100, "variant " + v + " stage " + st + ": " + row[0] + " before " + id + " " + need);
                        }
                    }
                    have.merge(row[0], row[1], Math::max);
                }
            }
        }
    }

    @Test
    void sp1stJob61_2nd121_3rd151_AndEveryVariantSpendsAll() {
        var b = BotBuild.LINES.get(211);
        int[] need = {61, 121, 151};
        for (int st = 0; st < 3; st++) {
            for (int[][] rows : b.sp()[st]) {
                Map<Integer, Integer> level = new HashMap<>();
                for (int[] r : rows) {
                    level.merge(r[0], r[1], Math::max);
                }
                assertEquals(need[st], level.values().stream().mapToInt(Integer::intValue).sum(), "stage " + st);
            }
        }
        assertEquals(new int[]{2, 3, 4, 2}.length, b.sp().length);
        for (int st = 0; st < 4; st++) {
            assertEquals(new int[]{2, 3, 4, 2}[st], b.sp()[st].length, "variants of stage " + st);
        }
    }

    @Test
    void fourthJobRowsAreTheBookSkillsAndTheyReachThirty() {
        var rows = BotBuild.LINES.get(211).sp()[3][0];
        Map<Integer, Integer> level = new HashMap<>();
        for (int[] r : rows) {
            level.merge(r[0], r[1], Math::max);
        }
        assertEquals(java.util.Set.of(21120001, 21120002, 21121003, 21120005, 21120004, 21120006, 21120007, 21121000, 21121008), level.keySet());
        level.forEach((id, lv) -> assertEquals(id == 21121008 ? 5 : 30, lv.intValue(), "skill " + id));
    }

    @Test
    void apIsStrWithDexToItsCapAndDexlessIsAllStr() {
        var b = BotBuild.branch(2110, 144);
        assertEquals(STR, b.main());
        assertEquals(DEX, b.sec());
        var v = BotBuild.VARIANTS.get(211);
        assertEquals(100, v[0].percent() + v[1].percent() + v[2].percent());
        assertEquals(STR, BotBuild.nextAp(b, 400, 80, 100, 80), "regular build stops DEX at 80");
        assertEquals(DEX, BotBuild.nextAp(b, 400, 60, 100, 80));
        assertEquals(STR, BotBuild.nextAp(b, 400, 50, 100, v[1].cap()), "low DEX stops at 50");
        for (int ap = 0, str = 12, dex = 5; ap < 400; ap++) {
            int pick = BotBuild.nextAp(b, str, dex, 1 + ap / 5, v[2].cap());
            assertEquals(STR, pick, "dexless never takes DEX");
            str++;
        }
    }

    @Test
    void theCreatorsLookIsOneTheValidatorAccepts() {
        Random r = new Random(5);
        for (boolean male : new boolean[]{true, false}) {
            MakeCharInfo pool = MakeCharInfoValidator.orient(male);
            for (int i = 0; i < 200; i++) {
                int[] l = pool.randomLook(r);
                assertTrue(pool.verifyFaceId(l[0]) && pool.verifyHairId(l[1]) && pool.verifyHairColorId(l[1]) && pool.verifyTopId(l[3]) && pool.verifyBottomId(l[4])
                        && pool.verifyShoeId(l[5]) && pool.verifyWeaponId(l[6]), "look " + java.util.Arrays.toString(l));
                assertTrue(pool.verifySkinId(BotCreate.skin(r.nextInt(100))));
                assertEquals(1442079, l[6], "an Aran starts with the polearm");
            }
        }
    }

    @Test
    void aranPathsAreTheOnlyAranLineWithItsFourJobsEvenForAnAranAlt() {
        Random r = new Random(6);
        for (int i = 0; i < 100; i++) {
            for (int avoid : new int[]{0, 21}) {
                int[] p = BotCreate.path(r, JobFamily.Family.ARAN, avoid);
                assertEquals(java.util.List.of(2100, 2110, 2111, 2112), java.util.Arrays.stream(p).boxed().toList());
            }
        }
    }
}
