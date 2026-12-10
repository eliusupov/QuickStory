package server.bot.shop;

import client.Job;
import constants.id.MapId;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.Shop;
import server.ShopFactory;
import server.bot.BotClock;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A shop run whose trip another controller re-routed (an FM errand) does not send him home from where he was sent. */
@Tag("sim")
class BotShopReroutedSimTest {
    private static final int PERION = 102000000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aShopRunDropsWhenTheTripIsTakenOver() throws Exception {
        try (BotSim s = new BotSim(true, PERION, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            Mockito.when(shop.getNpcId()).thenReturn(1011100);
            s.self.leader = null;
            s.self.solo.off = true;
            BotShop shopper = s.self.shopper;
            assertTrue(shopper.start(s.bot, null, BotClock.now(), shop, new Point(0, 0), false));
            assertEquals(100000102, s.self.travel.dest());
            s.self.travel.to(MapId.FM_ENTRANCE);
            BotClock.advance(100);
            shopper.tick(s.bot, null, BotClock.now());
            assertFalse(shopper.running());
            assertEquals(MapId.FM_ENTRANCE, s.self.travel.dest());
        }
    }
}
