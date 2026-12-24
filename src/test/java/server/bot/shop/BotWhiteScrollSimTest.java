package server.bot.shop;

import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.id.ItemId;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.bot.BotSim;

import java.awt.Point;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A scroll he owns costs him what players pay for it (a white scroll 111 mesos, not the store's 2.5M), so he puts whites under risky scrolls. */
@Tag("sim")
class BotWhiteScrollSimTest {
    @Test
    void ownedWhiteScrollsAreUsedAtTheirMarketPrice() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 103000000, new Point(0, 0), new Point(0, 0), Job.THIEF, 25);
             MockedStatic<BotScrolls> sc = Mockito.mockStatic(BotScrolls.class, Mockito.CALLS_REAL_METHODS)) {
            sc.when(() -> BotScrolls.market(ItemId.WHITE_SCROLL)).thenReturn(111L);
            var c = s.bot;
            c.gainMeso(3_000_000 - c.getMeso(), false);
            int weapon = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId();
            Map<Integer, Long> price = new HashMap<>();
            for (int id = 2043000; id < 2049000; id++) {
                BotScrolls.Scroll x = BotScrolls.scroll(id);
                if (x != null && !x.chaos() && BotScrolls.scrollFits(id, weapon)) {
                    price.put(id, 20_000L);
                }
            }
            price.put(ItemId.WHITE_SCROLL, 2_500_000L);
            assertEquals(0, whites(c, price), "none owned: nobody pays the store's price");
            c.getInventory(InventoryType.USE).addItem(new Item(ItemId.WHITE_SCROLL, (short) 0, (short) 7));
            int used = whites(c, price);
            System.out.println("white steps over 300 plans: " + used);
            assertTrue(used > 30, "white steps over 300 plans: " + used);
        }
    }

    @Test
    void aScrollPlayersSellForLessThanTheStoreIsPlannedAtTheirPrice() {
        BotWorth.Quote cheap = new BotWorth.Quote(130, 110, 150, 1, 1, 1_000, BotWorth.Basis.TRADES, 0), untraded = new BotWorth.Quote(130, 110, 150, 0, 1, 1_000, BotWorth.Basis.NPC, 0);
        try (MockedStatic<BotWorth> w = Mockito.mockStatic(BotWorth.class)) {
            w.when(() -> BotWorth.quote(Mockito.any(), Mockito.any())).thenReturn(cheap);
            assertEquals(110, BotScrolls.cost(2040801, 1_000));
            assertEquals(50, BotScrolls.cost(2040801, 50), "the store is cheaper");
            w.when(() -> BotWorth.quote(Mockito.any(), Mockito.any())).thenReturn(untraded);
            assertEquals(1_000, BotScrolls.cost(2040801, 1_000), "no trades: the store's price");
        }
    }

    private static int whites(client.Character c, Map<Integer, Long> price) {
        int n = 0;
        for (int id = 1; id <= 300; id++) {
            List<BotScrolls.Step> plan = BotScrolls.plan(c, BotGear.mobs(2220100), BotGear.dials(id), price);
            n += (int) plan.stream().filter(BotScrolls.Step::white).count();
        }
        return n;
    }
}
