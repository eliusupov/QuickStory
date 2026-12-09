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
        assertEquals(1.0, BotTiming.rate(6), 1e-9);
        assertEquals(1000, BotTiming.scale(1000, 6));
        assertTrue(BotTiming.scale(1000, 2) < BotTiming.scale(1000, 9));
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
    void basicSwordSwingHitsAtTheAfterimageFrame() {
        int sword = 1302000; // 1h sword: stabO1 stabO2 swingO1 swingO2 swingO3, swingOL afterimage
        BotTiming.Move m = BotTiming.move(0, sword, 1, 4, false, 0.5); // 0.5 -> swingO1
        assertEquals("swingO1", m.action());
        assertEquals(5, m.code());
        Data body = DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("00002000.img").getChildByPath("swingO1");
        int before = 0;
        int total = 0;
        for (int f = 0; body.getChildByPath(String.valueOf(f)) != null; f++) {
            int d = DataTool.getIntConvert("delay", body.getChildByPath(String.valueOf(f)), 0);
            d = d <= 0 ? 100 : d;
            total += d;
            before += f < 2 ? d : 0; // swordOL swingO1 swings from frame 2
        }
        assertEquals(BotTiming.scale(before, 4), m.hitMs());
        assertEquals(BotTiming.scale(total, 4), m.totalMs());
        assertTrue(m.hitMs() > 0 && m.hitMs() < m.totalMs());
        assertTrue(BotTiming.move(0, sword, 1, 2, false, 0.5).totalMs() < m.totalMs());
    }

    @Test
    void skillActionAndProneAndWeaponFamilies() {
        BotTiming.Move blast = BotTiming.move(1221009, 1302000, 100, 4, false, 0); // composite: -540 then +300
        assertEquals("blast", blast.action());
        assertEquals(BotTiming.scale(540, 4), blast.hitMs());
        assertEquals(BotTiming.scale(840, 4), blast.totalMs());
        assertEquals("proneStab", BotTiming.move(0, 1302000, 1, 4, true, 0).action());
        assertEquals("shoot1", BotTiming.move(0, 1452000, 1, 4, false, 0.9).action()); // bow
        assertEquals("stabT1", BotTiming.move(0, 1432000, 1, 4, false, 0).action()); // spear
        assertEquals("brandish2", BotTiming.move(1121008, 1402000, 100, 4, false, 0.9).action());
        assertEquals(4, BotTiming.weaponSpeed(1302000));
        assertEquals(6, BotTiming.weaponSpeed(0));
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
}
