package server.bot.life;

import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.shop.BotTrade;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot with a permit and spare valuables in a Free Market room: an open player shop listing them at BotTrade prices, closed at the end. */
@Tag("sim")
class BotStallSimTest {
    private static final BotTrade.Values V = new BotTrade.Values() {
        public int shopPrice(int id) {
            return -1;
        }

        public long value(Item item, int job) {
            return 150_000;
        }

        public boolean valuable(int id) {
            return true;
        }

        public int reqJob(int id) {
            return 0;
        }

        public int reqLevel(int id) {
            return 0;
        }
    };

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void opensAndClosesAShop() throws Exception {
        try (BotSim s = new BotSim(true, 910000001, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            s.bot.getInventory(InventoryType.CASH).addItem(new Item(5140000, (short) 0, (short) 1));
            s.bot.getInventory(InventoryType.USE).addItem(new Item(2070000, (short) 0, (short) 300));
            s.bot.getInventory(InventoryType.USE).addItem(new Item(2070001, (short) 0, (short) 300));
            assertTrue(BotStall.worthy(s.bot, V));
            assertTrue(BotStall.room(Bot.rng(), s.bot.getClient().getChannel()) > 0);

            Point spot = BotStall.spot(s.map, s.bot.getPosition());
            assertNotNull(spot);
            s.bot.setPosition(spot);
            BotStall stall = new BotStall(V);
            assertTrue(stall.tick(s.self, s.bot, s.map, spot, BotClock.now()));

            PlayerShop shop = s.bot.getPlayerShop();
            assertNotNull(shop);
            assertTrue(shop.isOpen());
            assertEquals(2, shop.getItems().size());
            BotTrade.Trader t = BotTrade.trader(s.bot.getId());
            for (PlayerShopItem it : shop.getItems()) {
                long floor = BotTrade.band(t, V, it.getItem(), s.bot.getJob().getId()).floor();
                assertTrue(it.getPrice() >= floor, "priced inside the trader's band");
            }
            assertEquals(0, s.bot.getInventory(InventoryType.USE).countById(2070000), "stars moved into the shop");

            BotStall.close(s.bot);
            assertNull(s.bot.getPlayerShop());
            assertTrue(s.bot.getInventory(InventoryType.USE).countById(2070000) > 0, "unsold stars came back");
        }
    }
}
