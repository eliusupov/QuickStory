package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BotAranGearTest {
    @Test
    void anAranWearsPolearmsOnlyAndNoOtherClassBuysThemButTheSpearman() {
        for (int job : new int[]{2100, 2110, 2111, 2112}) {
            assertTrue(BotGear.weaponFits(job, 144), "Aran " + job + " polearm");
            for (int type : new int[]{130, 131, 132, 133, 137, 140, 141, 142, 143, 145, 146, 147, 148, 149}) {
                assertTrue(!BotGear.weaponFits(job, type), "Aran " + job + " weapon type " + type);
            }
            assertTrue(BotGear.weaponFits(job, 109) && BotGear.weaponFits(job, 104), "armor and shields are free");
        }
        for (int job : new int[]{110, 120, 111, 1110, 1100, 410, 210}) {
            assertTrue(!BotGear.weaponFits(job, 144), "job " + job + " does not take a polearm");
        }
        assertTrue(BotGear.weaponFits(130, 144) && BotGear.weaponFits(132, 144));
    }

    @Test
    void polearmBoosterOfAnAranSpeedsAPolearm() {
        assertTrue(java.util.Arrays.stream(BotGear.boosters(144)).anyMatch(id -> id == 21001003));
    }
}
