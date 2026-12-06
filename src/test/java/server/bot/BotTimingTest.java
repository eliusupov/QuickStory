package server.bot;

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
        assertEquals(1.1, BotTiming.rate(6), 1e-9);
        assertEquals(1000, BotTiming.scale(1300, 4));
        assertTrue(BotTiming.scale(1000, 2) < BotTiming.scale(1000, 9));
    }

    @Test
    void actionCodesMatchTheClientTable() {
        assertEquals(0, BotTiming.code("walk1"));
        assertEquals(2, BotTiming.code("stand1"));
        assertEquals(5, BotTiming.code("swingO1"));
        assertEquals(16, BotTiming.code("stabO1"));
        assertEquals(25, BotTiming.code("proneStab"));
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
}
