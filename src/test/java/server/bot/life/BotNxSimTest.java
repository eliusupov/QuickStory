package server.bot.life;

import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;

import client.Character;
import client.Job;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.id.ItemId;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.CashShop;
import server.CashShop.CashItemFactory;
import server.maps.MapItem;

import java.awt.Point;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot's NX comes from NX cards he picks up and goes only to the cash shop's own prices; nothing about him grows without an earn event or a purchase. */
@Tag("sim")
class BotNxSimTest {
    private static final int HENESYS = 100000000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static void world(BotSim s) throws Exception {
        Server srv = Server.getInstance();
        Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
        CashItemFactory.loadAllCashItems();
        BotSim.setField(s.bot, "cashshop", new CashShop(1, s.bot.getId(), 0));
    }

    private static int nx(Character c) {
        return c.getCashShop().getCash(CashShop.NX_CREDIT);
    }

    /** What an NX card drop does to the picker, through the real pick-up. */
    private static void earnCard(BotSim s) {
        Item card = new Item(ItemId.NX_CARD_100, (short) 0, (short) 1);
        s.map.spawnItemDrop(s.bot, s.bot, card, s.bot.getPosition(), (byte) 0, false);
        for (var o : s.map.getMapObjectsInRange(s.bot.getPosition(), Double.POSITIVE_INFINITY, java.util.List.of(server.maps.MapObjectType.ITEM))) {
            MapItem m = (MapItem) o;
            if (m.getItemId() == ItemId.NX_CARD_100 && !m.isPickedUp()) {
                m.setDropTime(BotClock.now() - 2000);
                s.bot.pickupItem(m);
            }
        }
    }

    private static Map<Integer, Integer> held(Character c) {
        Map<Integer, Integer> m = new HashMap<>();
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.EQUIPPED, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC, InventoryType.CASH}) {
            Inventory inv = c.getInventory(t);
            for (Item it : inv.list()) {
                m.merge(it.getItemId(), (int) it.getQuantity(), Integer::sum);
            }
        }
        return m;
    }

    @Test
    void aPurchaseDebitsEarnedNxAndIsRefusedWithoutIt() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            world(s);
            int sn = BotLook.food(Integer.MAX_VALUE, id -> true);
            int price = CashItemFactory.getItem(sn).getPrice();
            assertEquals(0, nx(s.bot));
            Map<Integer, Integer> before = held(s.bot);
            assertNull(BotLook.buy(s.bot, sn), "no NX, no purchase");
            assertEquals(0, nx(s.bot));
            assertEquals(before, held(s.bot));

            int earned = 0;
            while (nx(s.bot) < price) {
                int was = nx(s.bot);
                earnCard(s);
                assertEquals(was + 1000, nx(s.bot), "an NX card is worth its NX");
                earned += 1000;
            }
            int cash = nx(s.bot);
            assertEquals(earned, cash);
            assertNotNull(BotLook.buy(s.bot, sn));
            assertEquals(cash - price, nx(s.bot), "exactly the shop's price, from earned NX");
            while (nx(s.bot) >= price) {
                assertNotNull(BotLook.buy(s.bot, sn));
            }
            int left = nx(s.bot);
            assertTrue(left >= 0 && left < price);
            Map<Integer, Integer> now = held(s.bot);
            assertNull(BotLook.buy(s.bot, sn), "short of the price: refused");
            assertEquals(left, nx(s.bot));
            assertEquals(now, held(s.bot));
            int food = CashItemFactory.getItem(sn).getItemId();
            assertEquals(earned - left, (now.getOrDefault(food, 0) - before.getOrDefault(food, 0)) * price, "every unit bought is paid in full out of the earned NX");
        }
    }

    @Test
    void nothingGrowsWithoutAnEarnEventOrAPurchase() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            world(s);
            Bot.rng = new Random(11);
            try {
                s.stepMs = 250;
                for (int i = 0; i < 40; i++) {
                    earnCard(s);
                }
                int[] last = {nx(s.bot), s.bot.getMeso(), s.bot.getItemQuantity(BotLook.TICKET, false)};
                Map<Integer, Integer>[] items = new Map[]{held(s.bot)};
                String[] broke = {null};
                s.run(60 * 60_000, () -> {
                    int nx = nx(s.bot), meso = s.bot.getMeso(), ticket = s.bot.getItemQuantity(BotLook.TICKET, false);
                    Map<Integer, Integer> now = held(s.bot);
                    boolean paid = nx < last[0] || ticket < last[2];
                    if (nx > last[0] || meso > last[1]) {
                        broke[0] = "nx " + last[0] + "->" + nx + " mesos " + last[1] + "->" + meso;
                    }
                    for (var e : now.entrySet()) {
                        if (e.getValue() > items[0].getOrDefault(e.getKey(), 0) && !paid) {
                            broke[0] = "item " + e.getKey() + " appeared";
                        }
                    }
                    last[0] = nx;
                    last[1] = meso;
                    last[2] = ticket;
                    items[0] = now;
                    return broke[0] != null;
                });
                assertNull(broke[0], "a free lunch");
                assertTrue(nx(s.bot) < 40_000, "he spent some NX: " + nx(s.bot));
            } finally {
                Bot.rng = null;
            }
        }
    }

    @Test
    void aBotWithNothingEarnedGetsNothing() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            world(s);
            Bot.rng = new Random(3);
            try {
                s.stepMs = 250;
                Map<Integer, Integer> before = held(s.bot);
                int meso = s.bot.getMeso();
                s.run(30 * 60_000, () -> false);
                assertEquals(0, nx(s.bot));
                assertTrue(s.bot.getMeso() <= meso);
                for (var e : held(s.bot).entrySet()) {
                    assertTrue(e.getValue() <= before.getOrDefault(e.getKey(), 0), "item appeared: " + e.getKey());
                }
            } finally {
                Bot.rng = null;
            }
        }
    }
}
