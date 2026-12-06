package server.bot;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotBuildTest {
    @Test
    void apKeepsDexAtQuarterOfStr() {
        assertEquals(128, BotBuild.nextAp(40, 4));
        assertEquals(64, BotBuild.nextAp(40, 10));
    }

    @Test
    void skillOrderRespectsJobAndTargets() {
        Map<Integer, Integer> lv = new java.util.HashMap<>();
        assertEquals(1000001, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 100, false));
        lv.put(1000001, 10);
        assertEquals(1001004, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 100, false));
        lv.put(1001004, 20);
        lv.put(1001005, 20);
        lv.put(1000001, 10);
        lv.put(1001003, 20);
        assertEquals(0, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 100, false));
        assertEquals(1100000, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 110, false));
        assertEquals(1100001, BotBuild.nextSkill(s -> lv.getOrDefault(s, 0), 110, true));
    }
}
