package server.bot.shop;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.shop.BotOrders.Cat;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import server.bot.shop.BotOrders.Target;

import java.awt.Point;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotOrdersTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @BeforeEach
    void reset() {
        BotOrders.clear();
        BotClock.useManual(1_000_000);
    }

    private static Order order(int poster, int item, long price, int map) {
        return new Order(0, poster, "p" + poster, true, Side.SELL, new Target(Set.of(item), Cat.NONE, 0, 0, 0, null),
                1, price, false, false, 1, map, 0, "s> x");
    }

    @Test
    void repeatKeepsIdAndRefreshes() {
        BotOrders.post(order(1, 100, 5, 10));
        long id = BotOrders.open(1, 10, BotClock.now()).get(0).id();
        BotClock.advance(60_000);
        BotOrders.post(order(1, 100, 9, 10));
        List<Order> o = BotOrders.open(1, 10, BotClock.now());
        assertEquals(1, o.size());
        assertEquals(id, o.get(0).id());
        assertEquals(9, o.get(0).price());
        assertEquals(BotClock.now(), o.get(0).at());
    }

    @Test
    void sameInstantSeesEveryBoardChange() {
        long now = BotClock.now();
        assertTrue(BotOrders.open(1, 10, now).isEmpty());
        BotOrders.post(order(1, 100, 5, 10));
        List<Order> o = BotOrders.open(1, 10, now);
        assertEquals(1, o.size());
        BotOrders.close(o.get(0).id());
        assertTrue(BotOrders.open(1, 10, now).isEmpty());
        assertEquals(1, o.size());
    }

    @Test
    void expiresAfterTenMinutesAndOtherMapsAreSeparate() {
        BotOrders.post(order(1, 100, 5, 10));
        assertTrue(BotOrders.open(1, 11, BotClock.now()).isEmpty());
        assertTrue(BotOrders.open(2, 10, BotClock.now()).isEmpty());
        BotClock.advance(BotOrders.EXPIRY_MS - 1);
        assertEquals(1, BotOrders.open(1, 10, BotClock.now()).size());
        BotClock.advance(1);
        assertTrue(BotOrders.open(1, 10, BotClock.now()).isEmpty());
    }

    @Test
    void capsPerPosterAndPerMap() {
        for (int i = 0; i < 8; i++) {
            BotOrders.post(order(1, 100 + i, 5, 10));
        }
        List<Order> o = BotOrders.open(1, 10, BotClock.now());
        assertEquals(BotOrders.PER_POSTER, o.size());
        assertTrue(o.stream().allMatch(e -> e.target().ids().iterator().next() >= 103));
        for (int p = 2; p < 2 + BotOrders.PER_MAP / BotOrders.PER_POSTER + 5; p++) {
            for (int i = 0; i < BotOrders.PER_POSTER; i++) {
                BotOrders.post(order(p, 100 + i, 5, 10));
            }
        }
        assertEquals(BotOrders.PER_MAP, BotOrders.open(1, 10, BotClock.now()).size());
    }

    @Test
    void closeRemoves() {
        BotOrders.post(order(1, 100, 5, 10));
        BotOrders.close(BotOrders.open(1, 10, BotClock.now()).get(0).id());
        assertTrue(BotOrders.open(1, 10, BotClock.now()).isEmpty());
    }

    @Test
    void categoryFits() {
        Target stars = new Target(Set.of(), Cat.STAR, 0, 0, 0, null);
        assertTrue(stars.fits(2070000));
        assertFalse(stars.fits(2000000));
    }

    @Test
    void categoryFiltersUseWz() {
        var ii = server.ItemInformationProvider.getInstance();
        int war = ii.getAllItems().stream().map(p -> p.getLeft()).filter(id -> id / 1000000 == 1
                && ii.getEquipStats(id) != null && ii.getEquipStats(id).get("reqJob") == 1).findFirst().orElseThrow();
        assertTrue(new Target(Set.of(), Cat.EQUIP, 1, 0, 0, null).fits(war));
        assertTrue(new Target(Set.of(), Cat.EQUIP, 100, 0, 0, null).fits(war));
        assertFalse(new Target(Set.of(), Cat.EQUIP, 3, 0, 0, null).fits(war));
        assertTrue(new Target(Set.of(), Cat.WEAPON, 100, 0, 0, null).fits(1302000));
        assertFalse(new Target(Set.of(), Cat.ARMOR, 0, 0, 0, null).fits(1302000));
        assertTrue(new Target(Set.of(), Cat.ARMOR, 0, 0, 0, null).fits(1082002));
        int lv = ii.getEquipLevelReq(1302000) + 5;
        assertTrue(new Target(Set.of(), Cat.WEAPON, 1, lv, 0, null).fits(1302000));
        assertFalse(new Target(Set.of(), Cat.WEAPON, 1, lv + 20, 0, null).fits(1302000));
        int pct = ii.getEquipStats(2043001).get("success");
        assertTrue(new Target(Set.of(), Cat.SCROLL, 0, 0, pct, null).fits(2043001));
        assertFalse(new Target(Set.of(), Cat.SCROLL, 0, 0, pct + 1, null).fits(2043001));
        assertTrue(new Target(Set.of(), Cat.ELIXIR, 0, 0, 0, null).fits(2000004));
        assertFalse(new Target(Set.of(), Cat.ELIXIR, 0, 0, 0, null).fits(2000000));
        assertTrue(new Target(Set.of(), Cat.POTION, 0, 0, 0, null).fits(2000000));
        assertFalse(new Target(Set.of(), Cat.POTION, 0, 0, 0, null).fits(2000004));
        assertTrue(new Target(Set.of(), Cat.BOOK, 0, 0, 0, null).fits(2290000));
    }

    @Test
    void basicSellsPricedAndAcceptable() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(0, 215), new Point(50, 215))) {
            Character bot = s.bot;
            Item star = new Item(2070000, (short) 0, (short) 1);
            bot.getInventory(InventoryType.USE).addItem(star);
            BotMarket m = BotMarket.BASIC;
            BotMarket.Offer f = m.sells(bot).stream().filter(e -> e.item().getItemId() == 2070000).findFirst().orElseThrow();
            BotTrade.Band b = m.price(bot, star, Side.SELL);
            assertEquals(b.floor(), f.floor());
            assertTrue(f.ask() >= f.floor());
            assertTrue(m.acceptable(bot, List.of(star), 0, List.of(), f.ask() * 10));
            assertFalse(m.acceptable(bot, List.of(star), 0, List.of(), 0));
            Order want = new Order(1, 7, "x", false, Side.BUY, new Target(Set.of(2070000), Cat.NONE, 0, 0, 0, null),
                    1, 0, false, false, 1, 100020000, 0, "b> x");
            BotMarket.Interest i = m.interest(bot, want);
            assertEquals(Side.SELL, i.side());
            assertEquals(f.ask(), i.open());
        }
    }
}
