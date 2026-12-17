package server.bot.shop;

import client.Character;
import client.Job;
import client.inventory.Equip;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.BotClock;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** Maple Claw (no DEX or LUK asked, no NPC sells it) is the only claw a dexless assassin of level 35 to 42 can wear: a spare of it goes to a stall while a plan wants it, not to an NPC. */
@Tag("sim")
class BotWantedClawSimTest {
    private static final int MAPLE_CLAW = 1472030;

    @Test
    void aSpareClawSomePlanAsksPlayersForIsKeptForTheStall() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0))) {
            Mockito.when(net.server.Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Character c = s.bot;
            c.gainMeso(50_000_000, false);
            Equip spare = (Equip) ItemInformationProvider.getInstance().getEquipById(MAPLE_CLAW);
            BotPlan.WANTED.remove(MAPLE_CLAW);
            BotPrices.seen(c.getId() + 1, MAPLE_CLAW);
            assertNotEquals(BotValue.Fate.KEEP, BotValue.fate(c, spare), "no one wants it and another stall lists it: the NPC buys it");
            BotPlan.WANTED.put(MAPLE_CLAW, BotClock.now());
            assertEquals(BotValue.Fate.KEEP, BotValue.fate(c, spare));
        }
    }
}
