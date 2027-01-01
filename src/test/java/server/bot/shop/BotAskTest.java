package server.bot.shop;

import client.inventory.Item;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.shop.BotAsk.Env;
import server.bot.shop.BotTrade.Trader;
import server.bot.shop.BotTrade.Values;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotAskTest {
    static final int SHOPPED = 2040001, RARE = 1472000;
    static final long NOW = System.currentTimeMillis();

    static final Values V = new Values() {
        public int shopPrice(int id) {
            return id == SHOPPED ? 10_000 : -1;
        }

        public long value(Item it, int job) {
            return 1_000_000;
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

    static final Env E = new Env() {
        public long fair(Item it) {
            return it.getItemId() == SHOPPED ? 9_000 : 1_000_000;
        }

        public long floor(int id) {
            return id == SHOPPED ? 3_000 : 500_000;
        }

        public int slotMax(int id) {
            return 100;
        }
    };

    static Item item(int id) {
        return new Item(id, (short) 0, (short) 1);
    }

    static List<BotAsk.Line> plan(int ch, int id, boolean fm, Random r, long now) {
        return BotAsk.plan(ch, List.of(item(id)), Trader.FAIR, V, 0, fm, r, E, now);
    }

    @BeforeEach
    void clear() {
        BotAsk.reset();
    }

    /** owner: a white scroll never goes under 500k, nor to an NPC however long it sits unsold, nor as a mispriced bargain. */
    @Test
    void aWhiteScrollWaitsAtItsFloor() throws Exception {
        server.bot.BotSim.initOnce();
        try (server.bot.BotSim sim = new server.bot.BotSim(true, 910000001, new java.awt.Point(0, 0), new java.awt.Point(0, 0), client.Job.FIGHTER, 40)) {
            int white = constants.id.ItemId.WHITE_SCROLL;
            for (int i = 0; i < 20; i++) {
                List<BotAsk.Line> l = plan(5, white, true, new Random(i), NOW + i);
                assertEquals(1, l.size(), "session " + i);
                assertTrue(l.get(0).ask() >= 500_000, "session " + i + " asks " + l.get(0).ask());
            }
            assertFalse(BotAsk.npc(5, white));
            assertTrue(BotValue.rare(item(white)), "never sold to an NPC");
            assertTrue(BotMerchant.hold(5, white, 500_000, 2) >= 1_000_000, "a merchant holds it too, per piece");
        }
    }

    @Test
    void twoCopiesInOneStallAskTheSame() {
        List<BotAsk.Line> l = BotAsk.plan(4, List.of(item(RARE), item(RARE)), Trader.FAIR, V, 0, false, new Random(3), E, NOW);
        assertEquals(2, l.size());
        assertEquals(l.get(0).ask(), l.get(1).ask());
    }

    @Test
    void askInsideFloorAndCeiling() {
        Random r = new Random(1);
        for (int i = 0; i < 200; i++) {
            BotAsk.reset();
            long a = plan(1, SHOPPED, false, r, NOW).get(0).ask();
            assertTrue(a >= 3_000 && a <= 9_999, "" + a);
            long b = plan(1, RARE, false, r, NOW).get(0).ask();
            assertTrue(b >= 500_000, "" + b);
        }
    }

    @Test
    void undercutsSeenAskNeverUnderFloor() {
        Random r = new Random(2);
        BotAsk.seen(7, item(RARE), 900_000, E);
        long a = plan(7, RARE, false, r, System.currentTimeMillis()).get(0).ask();
        assertTrue(a <= 900_000 * 0.99 && a >= BotTrade.roundDown(Math.round(900_000 * 0.95)) - 1, "" + a);
        BotAsk.reset();
        BotAsk.seen(7, item(RARE), 600_000, E);
        a = plan(7, RARE, false, r, System.currentTimeMillis()).get(0).ask();
        assertTrue(a >= 500_000, "" + a);
        BotAsk.reset();
        BotAsk.seen(7, item(RARE), 100_000, E); // under 0.6 x fair: ignored
        assertTrue(plan(7, RARE, false, r, System.currentTimeMillis()).get(0).ask() >= 1_000_000 * 0.99);
    }

    @Test
    void repriceThenNpc() {
        try (var db = BotPlanTest.noRows()) {
        Random r = new Random(3);
        long first = plan(9, RARE, false, r, NOW).get(0).ask();
        assertEquals(first, plan(9, RARE, false, r, NOW).get(0).ask(), "his first price stands BotAsk.HOLD sessions");
        long third = plan(9, RARE, false, r, NOW).get(0).ask();
        assertTrue(third <= first * 0.86, first + " " + third);
        assertFalse(BotAsk.npc(9, RARE));
        int sessions = 3;
        while (!plan(9, RARE, false, r, NOW).isEmpty()) {
            sessions++;
        }
        assertTrue(sessions <= BotAsk.MAX_SESSIONS, "listed " + sessions + " sessions");
        assertTrue(BotAsk.npc(9, RARE));
        }
    }

    /** owner: valuables went to an NPC after seven unsold asks. */
    @Test
    void whatIsWorthAStallOfItsOwnIsHeldNotThrownToAnNpcAndABetterCopyStartsAfresh() {
        long[] worth = {1_000_000};
        Env rich = new Env() {
            public long fair(Item it) {
                return worth[0];
            }

            public long floor(int id) {
                return 5_000;
            }

            public int slotMax(int id) {
                return 1;
            }
        };
        try (var db = BotPlanTest.noRows()) {
            Random r = new Random(4);
            long[] ask = new long[12];
            for (int i = 0; i < ask.length; i++) {
                ask[i] = BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, rich, NOW).get(0).ask();
            }
            assertTrue(ask[1] == ask[0] && ask[2] < ask[1] && ask[6] < ask[5], "held once, then marked down each time");
            assertEquals(ask[6], ask[11], "then held");
            assertFalse(BotAsk.npc(9, RARE));
            assertTrue(BotAsk.stale(9, RARE), "a merchant gives way on it");
            worth[0] = 3_000_000;
            assertTrue(BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, rich, NOW).get(0).ask() > 2_000_000, "a better copy is not the one nobody bought");
            assertFalse(BotAsk.prized(90_000, 1) || BotAsk.prized(300_000, 160_000), "cheap, or the NPC pays near it");
        }
    }

    @Test
    void floorSendsToNpc() {
        Env tight = new Env() {
            public long fair(Item it) {
                return 1_000_000;
            }

            public long floor(int id) {
                return 1_000_000;
            }

            public int slotMax(int id) {
                return 1;
            }
        };
        try (var db = BotPlanTest.noRows()) {
        Random r = new Random(4);
        assertFalse(BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, tight, NOW).isEmpty());
        assertFalse(BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, tight, NOW).isEmpty(), "his first price stands a second session");
        assertTrue(BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, tight, NOW).isEmpty());
        assertTrue(BotAsk.npc(9, RARE));
        }
    }

    /** owner (2027-01-01): naming a price in chat, an advert or a deal is no unsold stall session. Before, each one cut the price 15% and the seventh handed the item to the NPC: more than half of all markdowns. */
    @Test
    void namingAPriceMarksNothingDownAndOnlyAStallSessionDoes() {
        try (var db = BotPlanTest.noRows()) {
            Random r = new Random(3);
            long quoted = BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, true, r, E, NOW, true).get(0).ask();
            for (int i = 1; i <= 20; i++) {
                List<BotAsk.Line> l = BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, true, r, E, NOW + i * 60_000L, true);
                assertEquals(quoted, l.get(0).ask(), "quote " + i);
            }
            assertFalse(BotAsk.npc(9, RARE) || BotAsk.stale(9, RARE), "twenty offers in chat are no unsold session");
            long first = plan(9, RARE, false, r, NOW).get(0).ask();
            assertTrue(first >= 850_000, "the stall opens at the market's price: " + first);
            assertEquals(first, BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, E, NOW, true).get(0).ask(), "in chat he names his stall's price");
            assertEquals(first, plan(9, RARE, false, r, NOW).get(0).ask(), "his first price stands a second session");
            long third = plan(9, RARE, false, r, NOW).get(0).ask();
            assertTrue(third < first && third >= BotTrade.roundDown(Math.round(first * BotAsk.CUT)) - 1, "then one markdown a session: " + first + " " + third);
            assertEquals(third, BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, E, NOW, true).get(0).ask());
        }
    }

    /** What he cannot fill a stall with still leaves his bag: offered in chat for hours with no taker, the NPC has it. */
    @Test
    void offeredInChatForHoursWithNoTakerItGoesToTheNpc() {
        try (var db = BotPlanTest.noRows()) {
            Random r = new Random(3);
            long now = server.bot.BotClock.now();
            assertFalse(BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, E, now, true).isEmpty());
            assertFalse(BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, E, now + BotAsk.QUOTED_MS, true).isEmpty());
            assertTrue(BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, E, now + BotAsk.QUOTED_MS + 1, true).isEmpty());
            assertTrue(BotAsk.npc(9, RARE));
        }
    }

    @Test
    void saleClearsEntry() {
        Random r = new Random(5);
        plan(9, RARE, false, r, NOW);
        plan(9, RARE, false, r, NOW);
        plan(9, RARE, false, r, NOW);
        BotAsk.sold(9, RARE);
        BotLearn.reset(); // the markdown taught him; this checks the entry only
        long a = plan(9, RARE, false, r, NOW).get(0).ask();
        assertTrue(a >= 940_000, "" + a);
    }

    /** Owner: a surprise bargain about every 20 minutes, in any Free Market room, on any item. */
    @Test
    void oneBargainAboutEveryTwentyMinutes() {
        Random r = new Random(6);
        BotAsk.reset();
        BotAsk.MISTAKE_AT.set(0);
        int hits = 0, seller = 0;
        long hour = 3_600_000, hours = 100;
        for (long t = NOW; t < NOW + hours * hour; t += 10_000) {
            BotAsk.Line l = plan(++seller, SHOPPED, true, r, t).get(0);
            if (l.mistake()) {
                hits++;
                assertTrue(l.ask() <= Math.max(1, l.fair() * 0.32), l.ask() + " of " + l.fair()); // a quarter or less of an ask up to 1.25x fair
            }
            assertFalse(plan(++seller, SHOPPED, false, r, t).get(0).mistake(), "outside the Free Market rooms");
        }
        assertTrue(hits >= hours * 2.5 && hits <= hours * 3.5, hits + " in " + hours + " h");
    }

    @Test
    void oneMistakePerStall() {
        Random r = new Random(8);
        List<Item> many = new java.util.ArrayList<>();
        for (int i = 0; i < 50; i++) {
            many.add(item(1472000 + i));
        }
        for (int i = 0; i < 2_000; i++) {
            BotAsk.reset();
            BotAsk.MISTAKE_AT.set(0);
            long m = BotAsk.plan(1, many, Trader.FAIR, V, 0, true, r, E, NOW).stream().filter(BotAsk.Line::mistake).count();
            assertEquals(1, m);
        }
    }

    @Test
    void noBargainOnAGodlyOrScrolledEquip() throws Exception {
        server.bot.BotSim.initOnce();
        try (server.bot.BotSim sim = new server.bot.BotSim(true, 910000001, new java.awt.Point(0, 0), new java.awt.Point(0, 0), client.Job.FIGHTER, 40)) {
            bargains();
        }
    }

    private void bargains() {
        server.ItemInformationProvider ii = server.ItemInformationProvider.getInstance();
        client.inventory.Equip plain = (client.inventory.Equip) ii.getEquipById(1302000);
        assertFalse(BotAsk.worked(plain));
        client.inventory.Equip above = (client.inventory.Equip) ii.getEquipById(1302000);
        above.setWatk((short) (above.getWatk() + 1));
        assertFalse(BotAsk.worked(above), "merely above average");
        client.inventory.Equip godly = (client.inventory.Equip) ii.getEquipById(1302000);
        godly.setWatk((short) (godly.getWatk() + 20));
        assertTrue(BotAsk.worked(godly), BotWorth.traits(godly).tier().toString());
        client.inventory.Equip failed = (client.inventory.Equip) ii.getEquipById(1302000);
        failed.setUpgradeSlots((byte) (failed.getUpgradeSlots() - 1));
        assertTrue(BotAsk.worked(failed));
        BotAsk.reset();
        BotAsk.MISTAKE_AT.set(0);
        assertFalse(BotAsk.plan(1, List.of(godly), Trader.FAIR, V, 0, true, new Random(1), E, NOW).get(0).mistake());
        assertTrue(BotAsk.plan(2, List.of(plain), Trader.FAIR, V, 0, true, new Random(1), E, NOW).get(0).mistake());
    }

    @Test
    void thePersonaDiscountNeverStacksUnderTheLearnedFloor() {
        BotLearn.store = new BotLearn.Store() {
            public java.util.Map<Integer, java.util.Map<String, BotLearn.Row>> load() {
                return java.util.Map.of();
            }

            public void save(int botId, java.util.Map<String, BotLearn.Row> rows) {
            }
        };
        BotLearn.level = id -> 50;
        Env open = new Env() {
            public long fair(Item it) {
                return 1_000_000;
            }

            public long floor(int id) {
                return 1;
            }

            public int slotMax(int id) {
                return 100;
            }
        };
        for (int i = 0; i < 200; i++) {
            BotLearn.unsold(5, server.bot.shop.BotPlan.cat(RARE));
        }
        Random r = new Random(9);
        for (int i = 0; i < 100; i++) {
            long a = BotAsk.plan(5, List.of(item(RARE + i)), Trader.GENEROUS, V, 0, false, r, open, NOW).get(0).ask();
            assertTrue(a >= BotTrade.roundDown(Math.round(1_000_000 * 0.75 * BotLearn.LO)), "under a generous seller's lowest at the learned floor: " + a);
        }
    }
}
