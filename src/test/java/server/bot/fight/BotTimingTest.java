package server.bot.fight;

import org.junit.jupiter.api.Test;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotTimingTest {
    @Test
    void speedAndRateFollowTheClientFormula() {
        assertEquals(4, BotTiming.speed(6, -2));
        assertEquals(4, BotTiming.speed(6, 2));
        assertEquals(2, BotTiming.speed(3, -2));
        assertEquals(6, BotTiming.speed(6, null));
        assertEquals(3, BotTiming.speed(6, -2, -1)); // Thunder Breaker Speed Infusion adds one step on a boosted weapon
        assertEquals(10, BotTiming.speed(12, null)); // 0x787373 caps at 10
        assertEquals(1.0, BotTiming.rate(6), 1e-9);
        assertEquals(16.0 / 12, BotTiming.rate(2), 1e-9); // frame delay x (speed + 10) / 16
        assertEquals(16.0 / 20, BotTiming.rate(10), 1e-9);
    }

    @Test
    void doubleStabSwingsTwoStepsFasterThanItsWeaponSpeed() {
        int dagger = 1332000;
        assertEquals(BotTiming.move(4001334, dagger, 20, 2, false, 0).totalMs(), BotTiming.move(4001334, dagger, 20, 4, false, 0).totalMs());
        assertTrue(BotTiming.move(4001334, dagger, 20, 6, false, 0).totalMs() < BotTiming.move(4001334, dagger, 20, 7, false, 0).totalMs());
    }

    @Test
    void actionCodesMatchTheClientTable() {
        assertEquals(0, BotTiming.code("walk1"));
        assertEquals(2, BotTiming.code("stand1"));
        assertEquals(5, BotTiming.code("swingO1"));
        assertEquals(16, BotTiming.code("stabO1"));
        assertEquals(32, BotTiming.code("proneStab"));
        assertEquals(22, BotTiming.code("shoot1")); // recorded bow Arrow Blow
        assertEquals(11, BotTiming.code("swingT3")); // recorded melee
        assertEquals(86, BotTiming.code("doublefire")); // recorded gun 5001003
        assertEquals(86, BotTiming.move(5001003, 1492002, 30, 5, false, 0).code());
        assertEquals(-1, BotTiming.code("noSuchAction"));
    }

    @Test
    void basicSwordSwingTimesLikeTheClient() {
        BotTiming.Move m = BotTiming.move(0, 1302000, 1, 4, false, 0.5); // 0.5 -> swingO1: frames 300 150 350
        assertEquals("swingO1", m.action());
        assertEquals(5, m.code());
        assertEquals(393, m.hitMs()); // swordOL swings from frame 2: scaled 262 + 131
        assertEquals(720, m.totalMs()); // the client steps frames in 30 ms ticks
        assertTrue(BotTiming.move(0, 1302000, 1, 2, false, 0.5).totalMs() < m.totalMs());
    }

    @Test
    void blastIsACompositeWhoseNegativeFrameIsTheHit() {
        BotTiming.Move blast = BotTiming.move(1221009, 1302000, 100, 4, false, 0); // frames -540, 300: the hit follows the negative frame
        assertEquals("blast", blast.action());
        assertEquals(472, blast.hitMs());
        assertEquals(750, blast.totalMs());
    }

    @Test
    void castHoldsOnlyForSkillsWithAnAction() {
        assertEquals("alert2", BotTiming.cast(1101006, 1302000, 100, 4).action()); // Rage
        assertEquals(null, BotTiming.cast(1000000, 1302000, 100, 4)); // passive: no action
    }

    @Test
    void doubleStabWithADaggerSendsACodeTheClientAccepts() {
        int dagger = 1332000;
        for (double rnd : new double[]{0, 0.9}) {
            int code = BotTiming.move(4001334, dagger, 20, 4, false, rnd).code();
            assertTrue(code == 16 || code == 17, "stabO1 / stabO2 are the only codes in the client's list for Double Stab, got " + code);
        }
        assertTrue(BotRanged.wields(4001334, 33));
        assertTrue(!BotRanged.wields(4001334, 47), "the client refuses Double Stab without a dagger");
        assertTrue(!BotRanged.wields(4001334, 0));
    }

    // Client per-family action codes (v84 tables 0xc34088 / 0xc34238 / 0xc34358 read from the memory dump), index = weapon info/attack.
    private static final int[][] CLIENT_FAMILY = {
            null, {5, 6, 7, 16, 17, 28, 29}, {10, 13, 14, 19, 20}, {9, 11, 22}, {9, 19, 23}, {9, 10, 11, 16, 17},
            {6, 28, 29}, {16, 17, 24, 25, 26}, {16, 17}, {9, 10, 93}};
    private static final int[] FAMILY_WEAPON = {0, 1302000, 1432000, 1452000, 1462000, 1402000, 1372000, 1472000, 1482000, 1492000};

    @Test
    void everyWeaponFamilyBasicAttackIsACodeTheClientHas() {
        for (int family = 1; family < CLIENT_FAMILY.length; family++) {
            for (double rnd : new double[]{0, 0.2, 0.4, 0.6, 0.8, 0.99}) {
                int code = BotTiming.move(0, FAMILY_WEAPON[family], 20, 4, false, rnd).code();
                final int f = family;
                assertTrue(java.util.Arrays.stream(CLIENT_FAMILY[f]).anyMatch(c -> c == code), "family " + f + " sends " + code);
            }
        }
    }

    @Test
    void noAttackSkillMapsToAnActionTheClientLacks() {
        java.io.File[] jobs = WZFiles.SKILL.getFile().toFile().listFiles((d, n) -> n.matches("\\d+\\.img(\\.xml)?"));
        assertTrue(jobs != null && jobs.length > 0);
        int checked = 0;
        for (java.io.File f : jobs) {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(f.getName().replace(".xml", ""));
            Data skills = job == null ? null : job.getChildByPath("skill");
            for (Data sk : skills == null ? java.util.List.<Data>of() : skills.getChildren()) {
                Data acts = sk.getChildByPath("action");
                for (Data a : acts == null ? java.util.List.<Data>of() : acts.getChildren()) {
                    String name = DataTool.getString(a, null);
                    assertTrue(BotTiming.code(name) >= 0, "skill " + sk.getName() + " plays action " + name + " the client's table lacks");
                    checked++;
                }
            }
        }
        assertTrue(checked > 250, "checked " + checked);
    }

    /** Shortest real gap between two consecutive recorded shots of one skill (client-truth.log, gaps under 1.5 s; the lower quartile skips receive jitter). */
    private static int recordedGapMs(int skill) throws java.io.IOException {
        java.nio.file.Path log = java.nio.file.Path.of("D:/games/MapleStory/Server/Cosmic/logs/client-truth.log");
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.exists(log), "client-truth.log not on this machine");
        java.util.List<Long> gaps = new java.util.ArrayList<>();
        long prev = 0;
        for (String line : java.nio.file.Files.readAllLines(log)) {
            String[] p = line.split("	");
            if (p.length < 4 || !p[1].equals("RANGED_ATTACK")) {
                continue;
            }
            java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(java.util.HexFormat.of().parseHex(p[3])).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            long ts = Long.parseLong(p[0]);
            if (b.limit() > 22 && b.getInt(18) == skill && prev > 0 && ts - prev < 1500) {
                gaps.add(ts - prev);
            }
            prev = b.limit() > 22 && b.getInt(18) == skill ? ts : 0;
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(gaps.size() >= 20, "no recorded shots of " + skill);
        java.util.Collections.sort(gaps);
        return (int) (long) gaps.get(gaps.size() / 4);
    }

    @Test
    void botCadenceEqualsTheRecordedClientCadence() throws java.io.IOException {
        assertEquals(recordedGapMs(3001004), BotTiming.move(3001004, 1452000, 31, 5, false, 0).totalMs(), 30, "bow Arrow Blow, attack speed 5");
        assertEquals(recordedGapMs(5001003), BotTiming.move(5001003, 1492002, 31, 5, false, 0).totalMs(), 30, "gun 5001003, attack speed 5");
    }

    @Test
    void aranPolearmAndSpearPlayExactlyTheClientRowOfFamilyTwo() {
        for (int weapon : new int[]{1442000, 1432000}) { // both info/attack 2 -> row 0xc340b8 = {10, 13, 14, 19, 20}
            java.util.Set<Integer> codes = new java.util.TreeSet<>();
            for (int i = 0; i < 100; i++) {
                codes.add(BotTiming.move(0, weapon, 100, 6, false, i / 100.0).code());
            }
            assertEquals(java.util.Set.of(10, 13, 14, 19, 20), codes, "weapon " + weapon);
        }
    }

    @Test
    void keydownPressCarriesThePrepareActionCode() {
        assertEquals(142, BotTiming.prepareCode(22151001)); // Evan Fire Breath: breathe_prepare
        assertEquals(144, BotTiming.prepareCode(22121000)); // Ice Breath: icebreathe_prepare
        assertEquals(22, BotTiming.prepareCode(13111002)); // Wind Archer Hurricane: shoot1, like 3121004
        assertEquals(22, BotTiming.prepareCode(3121004));
        assertEquals(-1, BotTiming.prepareCode(15101003)); // Thunder Breaker Corkscrew: "dash", not in the 173 entry table
        assertEquals(-1, BotTiming.prepareCode(14111006)); // Poison Bomb
        assertEquals(-1, BotTiming.prepareCode(5101004)); // the Explorer Corkscrew has the same data
        assertEquals(-1, BotTiming.prepareCode(1001005)); // no prepare node
    }

    @Test
    void keyUpHoldFollowsTheClient() {
        BotTiming.Move fast = BotTiming.move(3121004, 1452000, 100, 3, false, 0); // Hurricane: no Skill.wz action, the bow's shoot1
        assertEquals("shoot1", fast.action());
        assertEquals(810, BotKeydown.endMs(3121004, fast)); // released: the action restarts at speed 6 whatever the attack speed
        assertEquals(810, BotKeydown.endMs(13111002, BotTiming.move(13111002, 1452000, 100, 9, false, 0)));
        BotTiming.Move breath = BotTiming.move(22151001, 1372000, 100, 5, false, 0); // a charged skill attacks on release: its own animation at the attack speed
        assertEquals(1260, breath.totalMs());
        assertEquals(1260, BotKeydown.endMs(22151001, breath));
        assertEquals(BotTiming.move(15101003, 1482000, 100, 5, false, 0).totalMs(), BotKeydown.endMs(15101003, BotTiming.move(15101003, 1482000, 100, 5, false, 0)));
        assertEquals(480, BotTiming.totalMs("doublefire", 6));
    }

    // {skill, action, wire code, then hit and total ms at attack speed 2, 5, 10}, computed from Character.wz 00002000.img with the client's rules (0x406b93, 0x4556df, 0x453dde, 0x98a567).
    private static final Object[][] NEW_CLASS = {
            {11101004, "blade", 115, 425, 750, 532, 930, 710, 1260},
            {11111004, "brandish1", 63, 270, 630, 336, 810, 450, 1050},
            {11111006, "souldriver", 116, 1200, 1230, 1500, 1530, 2000, 2040},
            {12101002, "shoot1", 22, 337, 600, 421, 750, 562, 1020},
            {12111005, "flamegear", 118, 944, 1080, 1180, 1350, 1574, 1800},
            {12111006, "firestrike", 117, 405, 630, 506, 810, 675, 1050},
            {13101005, "stormbreak", 119, 134, 360, 168, 420, 224, 570},
            {13111006, "windspear", 168, 495, 900, 618, 1140, 825, 1500},
            {13111007, "windshot", 169, 450, 960, 562, 1200, 750, 1590},
            {14101006, "vampire", 120, 1011, 1020, 1263, 1290, 1686, 1710},
            {14111002, "avenger", 56, 540, 630, 675, 810, 900, 1050},
            {15001001, "straight", 79, 180, 450, 225, 570, 300, 750},
            {15001002, "somersault", 78, 0, 660, 0, 840, 0, 1080},
            {15101003, "screw", 83, 0, 630, 0, 810, 0, 1050},
            {15101005, "eburster", 80, 0, 570, 0, 720, 0, 930},
            {15111001, "edrain", 90, 0, 450, 0, 570, 0, 750},
            {15111003, "shockwave", 165, 1035, 1500, 1293, 1860, 1725, 2490},
            {15111004, "fist", 97, 336, 1830, 421, 2280, 561, 3030},
            {15111007, "wave", 114, 405, 810, 505, 990, 675, 1320},
            {21000002, "doubleSwing", 125, 67, 330, 84, 420, 112, 540},
            {21100001, "tripleSwing", 126, 247, 510, 308, 630, 412, 840},
            {21100002, "finalCharge", 135, 90, 810, 112, 1020, 150, 1350},
            {21100004, "comboSmash", 132, 270, 900, 336, 1140, 450, 1500},
            {21110003, "finalToss", 138, 67, 330, 84, 420, 112, 540},
            {21110004, "comboFenrir", 133, 672, 1170, 841, 1440, 1122, 1920},
            {21110006, "rollingSpin", 131, 270, 630, 336, 810, 450, 1050},
            {21110007, "fullSwingDouble", 127, 67, 330, 84, 420, 112, 540},
            {21110008, "fullSwingTriple", 128, 247, 510, 308, 630, 412, 840},
            {21120005, "finalBlow", 137, 402, 630, 504, 780, 672, 1020},
            {21120006, "comboTempest", 134, 1800, 2250, 2250, 2820, 3000, 3750},
            {21120009, "overSwingDouble", 129, 67, 330, 84, 420, 112, 540},
            {21120010, "overSwingTriple", 130, 247, 510, 308, 630, 412, 840},
            {22001001, "magicmissile", 139, 360, 630, 448, 780, 600, 1020},
            {22101000, "fireCircle", 146, 180, 720, 224, 870, 300, 1170},
            {22111000, "lightingBolt", 140, 450, 900, 561, 1140, 750, 1500},
            {22121000, "dragonIceBreathe", 143, 0, 900, 0, 1140, 0, 1500},
            {22131000, "magicFlare", 148, 449, 1170, 561, 1470, 749, 1950},
            {22141001, "dragonThrust", 159, 606, 1290, 758, 1620, 1011, 2160},
            {22151001, "dragonBreathe", 141, 0, 990, 0, 1260, 0, 1650},
            {22151002, "killingWing", 155, 470, 1080, 589, 1350, 785, 1800},
            {22161001, "Earthquake", 157, 876, 1290, 1094, 1620, 1461, 2160},
            {22161002, "ghostLettering", 160, 674, 1230, 842, 1530, 1124, 2040},
            {22171002, "illusion", 147, 875, 1830, 1095, 2280, 1460, 3060},
            {22171003, "flameWheel", 154, 739, 1350, 925, 1710, 1234, 2250},
            {22181001, "blaze", 145, 360, 990, 448, 1260, 600, 1650},
            {22181002, "darkFog", 161, 1754, 2310, 2192, 2880, 2924, 3840},
    };

    @Test
    void cygnusAranEvanSkillsTimeLikeTheClient() {
        for (Object[] r : NEW_CLASS) {
            int skill = (Integer) r[0];
            for (int i = 0; i < 3; i++) {
                int speed = new int[]{2, 5, 10}[i];
                BotTiming.Move m = BotTiming.move(skill, skill == 12101002 ? 1452000 : 1442000, 100, speed, false, 0); // the one plain action hits at its bow afterimage frame 2
                String what = skill + " at speed " + speed;
                assertEquals(r[1], m.action(), what);
                assertEquals(r[2], m.code(), what);
                assertEquals(r[3 + 2 * i], m.hitMs(), what + " hit");
                assertEquals(r[4 + 2 * i], m.totalMs(), what + " total");
            }
        }
    }
}
