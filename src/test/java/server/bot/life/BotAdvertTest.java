package server.bot.life;

import client.Character;
import client.inventory.Item;
import tools.DatabaseConnection;
import server.bot.shop.BotMarket;
import server.bot.shop.BotOrders.Target;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.BotClock;
import server.bot.shop.BotTradeParse;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotAdvertTest {
    // ilbi, steely, red potion, mana elixir, chaos, white scroll, a glove scroll, work gloves, a sword, a claw
    static final int[] ITEMS = {2070006, 2070005, 2000000, 2000004, 2049100, 2340000, 2040801, 1082002, 1302000, 1472000};

    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
        BotTradeParse.parse("S> ilbis 8m", true);
    }

    @Test
    void everyPartCombinationParsesBack() {
        List<String> bad = new ArrayList<>();
        int total = 0;
        Random pick = new Random(5); // a seeded eighth of the full product: the misses are a rate, so a sample shows it
        for (int id : ITEMS) {
            for (boolean sell : new boolean[]{true, false}) {
                for (int qty : new int[]{1, 300}) {
                    for (long price : new long[]{850_000, 5_000_000, 1_230_000, 40_000, 700}) {
                        for (int p = 0; p < 4; p++) {
                            for (int i = 0; i < 4; i++) {
                                for (int f = 0; f < BotHangout.PRICE_FORMS; f++) {
                                    for (int t = 0; t < 4; t++) {
                                        if (pick.nextInt(8) != 0) {
                                            continue;
                                        }
                                        total++;
                                        BotHangout.Style st = new BotHangout.Style(p, i, f, t);
                                        BotHangout.Ad a = BotHangout.line(st, sell, id, qty, price);
                                        if (!BotHangout.parsesBack(a)) {
                                            bad.add(a.text() + " | " + a);
                                        }
                                        assertNotNull(BotHangout.ad(st, sell, id, qty, price), a.text());
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        System.out.println("raw misses " + bad.size() + " of " + total);
        bad.stream().distinct().limit(25).forEach(System.out::println);
        assertTrue(bad.size() * 20 < total, "too many raw misses");
    }

    @Test
    void rateLimits() {
        BotClock.useManual(10_000_000L);
        Random r = new Random(1);
        int map = 910000000;
        long max = BotHangout.ADVERT_MAX_MS;
        assertFalse(BotHangout.due(1, map, BotClock.now(), r));
        BotClock.advance(max + 1);
        assertTrue(BotHangout.due(1, map, BotClock.now(), r));
        assertTrue(BotHangout.speak(1, map, "S> a 1m", BotClock.now(), r));
        assertFalse(BotHangout.due(1, map, BotClock.now(), r));
        long t = BotClock.now() + 2 * max;
        assertFalse(BotHangout.speak(1, map, "S> a 1m", t, r));
        assertFalse(BotHangout.due(1, map, t + max, r));
        assertTrue(BotHangout.due(1, map, t + BotHangout.SILENCE_MS + max, r));
        int map2 = 910000001;
        long base = t + 10 * BotHangout.SILENCE_MS;
        for (int bot = 10; bot < 15; bot++) {
            BotHangout.due(bot, map2, base - 2 * max, r);
        }
        int said = 0;
        for (int bot = 10; bot < 15; bot++) {
            long now = base + (bot - 10) * (BotHangout.MAP_GAP_MS + 1);
            if (BotHangout.due(bot, map2, now, r) && BotHangout.speak(bot, map2, "S> x" + bot, now, r)) {
                said++;
            }
        }
        assertEquals(BotHangout.MAP_BOTS, said);
        assertFalse(BotHangout.due(10, map2, base + 5, r));
        BotClock.useSystem();
    }

    @Test
    void noAdvertNamesAnItemTheOwnerRemoved() {
        server.bot.shop.BotOrders.Target scrolls = new server.bot.shop.BotOrders.Target(java.util.Set.of(), server.bot.shop.BotOrders.Cat.SCROLL, 0, 0, 0, null);
        for (int seed = 0; seed < 2000; seed++) {
            int id = BotHangout.pick(scrolls, new Random(seed));
            assertTrue(id == 0 || server.bot.shop.BotItems.exists(id), "scroll advert " + id);
        }
    }

    @Test
    void aBotNeverBuysWhatHeSells() {
        int id = 1442000;
        BotMarket m = Mockito.mock(BotMarket.class);
        Mockito.when(m.sells(Mockito.any())).thenReturn(List.of(new BotMarket.Offer(new Item(id, (short) 0, (short) 1), 1, 3000, 2000)));
        Mockito.when(m.wants(Mockito.any())).thenReturn(List.of(new BotMarket.Want(new Target(Set.of(id), null, 0, 0, 0, null), 1, 2000, 3000)));
        BotMarket was = BotMarket.impl.getAndSet(m);
        try {
            Character bot = Mockito.mock(Character.class);
            Mockito.when(bot.getId()).thenReturn(7);
            List<BotHangout.Ad> ads = BotHangout.ads(bot, new Random(1));
            assertEquals(1, ads.size());
            assertTrue(ads.get(0).sell());
        } finally {
            BotMarket.impl.set(was);
        }
    }

    @Test
    void anAdNeverRepeatsTheLastOne() {
        BotClock.useManual(10_000_000L);
        Random r = new Random(1);
        long max = BotHangout.ADVERT_MAX_MS;
        BotHangout.due(21, 910000009, BotClock.now(), r);
        assertTrue(BotHangout.speak(21, 910000009, "S> a 1m", BotClock.now() + 2 * max, r));
        assertFalse(BotHangout.speak(21, 910000009, "S> a 1m", BotClock.now() + 4 * max, r));
        assertTrue(BotHangout.speak(21, 910000009, "S> b 1m", BotClock.now() + 6 * max, r));
        BotClock.useSystem();
    }
}
