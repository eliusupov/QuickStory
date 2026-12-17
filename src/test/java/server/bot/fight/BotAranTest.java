package server.bot.fight;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Aran combo rules decoded from the v84 client (bot-client-formulas.md K) and the Skill.wz numbers they read. */
class BotAranTest {
    @Test
    void counterIsAnEmptyPacketOnOpcode0xA9() throws Exception {
        assertEquals(0, server.bot.BotPackets.aranCombo().getBytes().length);
        assertTrue(Files.readAllLines(Path.of("src/main/resources/opcodes/recvops-84.properties")).stream().anyMatch(l -> l.replace(" ", "").equals("ARAN_COMBO_COUNTER=0xA9")));
    }

    @Test
    void comboSkillsNeedTheirCount() { // client table 0x788dc6
        assertEquals(30, BotAran.comboNeeded(21100004));
        assertEquals(30, BotAran.comboNeeded(21100005));
        assertEquals(100, BotAran.comboNeeded(21110004));
        assertEquals(200, BotAran.comboNeeded(21120006));
        assertEquals(200, BotAran.comboNeeded(21120007));
        assertEquals(0, BotAran.comboNeeded(21100001));
        assertEquals(0, BotAran.comboNeeded(0));
    }

    @Test
    void comboFallsAfterMoreThanThreeSeconds() { // client 0x983930: last + 0xbb8 < now
        assertEquals(40, BotAran.effective(40, 1000, 4000));
        assertEquals(0, BotAran.effective(40, 1000, 4001));
        assertEquals(0, BotAran.effective(0, 1000, 99999));
    }

    @Test
    void doubleAndTripleSwingGiveWayToTheHiddenSwings() { // client 0x9a6727..0x9a67d9
        assertEquals(21120009, BotAran.swapped(21000002, 1, 1));
        assertEquals(21120010, BotAran.swapped(21100001, 1, 0));
        assertEquals(21110007, BotAran.swapped(21000002, 0, 1));
        assertEquals(21110008, BotAran.swapped(21100001, 0, 1));
        assertEquals(21000002, BotAran.swapped(21000002, 0, 0));
        assertEquals(21100002, BotAran.swapped(21100002, 1, 1));
    }

    @Test
    void comboAbilityTiersFollowTheBuffAndTheSkillLevel() { // client 0x7a0add / 0x788dfe
        assertEquals(0, BotAran.tier(9, 2110, 10));
        assertEquals(3, BotAran.tier(39, 2110, 10));
        assertEquals(10, BotAran.tier(250, 2110, 10));
        assertEquals(2, BotAran.tier(250, 2110, 2));
        assertEquals(10, BotAran.tier(250, 2000, 0));
        assertEquals(7, BotAran.watkBonus(7, 10));
        assertEquals(1, BotAran.watkBonus(7, 1));
        assertEquals(10, BotAran.levelInt(21000000, 10, "x"));
        assertEquals(1, BotAran.levelInt(21000000, 10, "y"));
        assertEquals(5, BotAran.levelInt(21000000, 10, "z"));
    }

    @Test
    void comboCriticalReadsItsLevelData() { // client 0x7b2d04..0x7b2e14; Skill.wz 21110000: x and damage 1,1,2,2,...,10 (levels 1..20), y 1,1,1,1,2,2,...,6
        int x = BotAran.levelInt(21110000, 20, "x"), y = BotAran.levelInt(21110000, 20, "y"), dmg = BotAran.levelInt(21110000, 20, "damage");
        assertEquals(10, x);
        assertEquals(6, y);
        assertEquals(10, dmg);
        BotFightPhys.Crit none = new BotFightPhys.Crit(0, 0, 0, 0, false, 0, 0);
        assertEquals(none, BotAran.critical(none, 0, 20, x, y, dmg), "no combo buff: no critical");
        assertEquals(none, BotAran.critical(none, 5, 0, x, y, dmg), "skill not learned");
        BotFightPhys.Crit c = BotAran.critical(none, 10, 20, x, y, dmg);
        assertEquals(70, c.comboRate()); // y n + 10
        assertEquals(100, c.comboDmg()); // damage n
        assertEquals(11, BotAran.critical(none, 3, 1, 1, 1, 1).comboRate(), "n is capped by x: tier 3 on a level 1 skill counts 1");
    }

    @Test
    void criticalHitIsTwoHundredPlusDamageTimesTierPercent() {
        var s = new BotFightPhys.Striker(2112, 150, 1000, 100, 4, 4, 200, 14, 999, 1442000, 0);
        var m = new BotFightPhys.Move(21000002, 0x7d, false, 100, 0, 0, 0);
        var mob = new BotFightPhys.PhysMob(100, 0, 0, new int[8]);
        var plain = BotFightPhys.physLine(s, m, mob, null, null, 0, () -> 0);
        var crit = BotFightPhys.physLine(s, m, mob, null, BotAran.critical(new BotFightPhys.Crit(0, 0, 0, 0, false, 0, 0), 10, 20, 10, 6, 10), 0, () -> 0);
        assertTrue(crit.crit());
        assertFalse(plain.crit());
        assertEquals(3.0, crit.damage() / (double) plain.damage(), 0.01, "200 + 10 x 10 = 300 percent");
    }

    @Test
    void polearmSwingsOfAranAreStabs() { // action codes 0x7a.. are outside the client's swing range 5..15: polearm stab 3.0
        for (int action = 0x7a; action <= 0x8a; action++) {
            assertEquals(3.0, BotFight.mult(1442000, action, 1.0));
        }
        assertEquals(5.0, BotFight.mult(1442000, 5, 1.0));
    }

    @Test
    void chainStepsAreTheTripleSwingsAndTheirFinishers() { // client skill ids 0x98b151..0x98b1ee
        for (int id : new int[]{21100001, 21110008, 21120010, 20000015}) {
            assertTrue(BotAran.triple(id));
        }
        for (int id : new int[]{21100002, 21110003, 21120005, 20000016}) {
            assertTrue(BotAran.finisher(id));
        }
        assertFalse(BotAran.triple(21000002));
        assertFalse(BotAran.finisher(21100001));
    }

    @Test
    void masteryStepIsHighMasterysOtherwisePolearmMasterys() { // Skill.wz mastery / x
        assertEquals(10, BotAran.levelInt(21100000, 20, "mastery"));
        assertEquals(20, BotAran.levelInt(21100000, 20, "x"));
        assertEquals(16, BotAran.levelInt(21120001, 30, "mastery"));
        assertEquals(10, BotAran.levelInt(21120001, 30, "x"));
    }

    @Test
    void plainAttackPlaysTheThreePolearmStancesOfTheAranFunction() { // client 0x98927a..0x9892f2: action 0x7a + rnd % 3
        assertEquals(0x7a, BotTiming.aranBasic(1442000, 30, 6, 0.0).code());
        assertEquals(0x7b, BotTiming.aranBasic(1442000, 30, 6, 0.5).code());
        assertEquals(0x7c, BotTiming.aranBasic(1442000, 30, 6, 0.99).code());
        assertTrue(BotTiming.aranBasic(1442000, 30, 6, 0.0).totalMs() > 0);
    }
}
