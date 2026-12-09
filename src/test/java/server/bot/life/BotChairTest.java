package server.bot.life;

import server.bot.BotSim;

import client.Job;
import constants.id.ItemId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sim")
class BotChairTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aBotGetsTheRelaxerOnceSitsOnItAndStandsUp() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            org.mockito.Mockito.doReturn(true).when(s.bot).isLoggedinWorld();
            BotChair.give(s.bot);
            BotChair.give(s.bot);
            assertEquals(1, s.bot.getInventory(client.inventory.InventoryType.SETUP).countById(ItemId.RELAXER));
            assertEquals(0, BotChair.recovery(s.bot));
            BotChair.sit(s.bot);
            assertEquals(ItemId.RELAXER, s.bot.getChair());
            assertTrue(BotChair.recovery(s.bot) > 0);
            BotChair.stand(s.bot);
            assertEquals(-1, s.bot.getChair());
        }
    }
}
