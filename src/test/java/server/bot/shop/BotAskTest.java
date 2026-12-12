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
        Random r = new Random(3);
        long first = plan(9, RARE, false, r, NOW).get(0).ask();
        long second = plan(9, RARE, false, r, NOW).get(0).ask();
        assertTrue(second <= first * 0.86, first + " " + second);
        assertFalse(BotAsk.npc(9, RARE));
        int sessions = 2;
        while (!plan(9, RARE, false, r, NOW).isEmpty()) {
            sessions++;
        }
        assertTrue(sessions <= BotAsk.MAX_SESSIONS, "listed " + sessions + " sessions");
        assertTrue(BotAsk.npc(9, RARE));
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
        Random r = new Random(4);
        assertFalse(BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, tight, NOW).isEmpty());
        assertTrue(BotAsk.plan(9, List.of(item(RARE)), Trader.FAIR, V, 0, false, r, tight, NOW).isEmpty());
        assertTrue(BotAsk.npc(9, RARE));
    }

    @Test
    void saleClearsEntry() {
        Random r = new Random(5);
        plan(9, RARE, false, r, NOW);
        plan(9, RARE, false, r, NOW);
        BotAsk.sold(9, RARE);
        BotLearn.reset(); // the markdown taught him; this checks the entry only
        long a = plan(9, RARE, false, r, NOW).get(0).ask();
        assertTrue(a >= 990_000, "" + a);
    }

    @Test
    void mistakeRate() {
        Random r = new Random(6);
        int n = 100_000, hits = 0;
        for (int i = 0; i < n; i++) {
            BotAsk.reset();
            BotAsk.Line l = plan(1, RARE, true, r, NOW).get(0);
            if (l.mistake()) {
                hits++;
                assertTrue(l.ask() <= 260_000 || l.ask() <= 1_300_000 / 10, "" + l.ask());
            }
        }
        double rate = hits / (double) n;
        assertTrue(rate > 0.003 && rate < 0.005, "" + rate);
    }

    @Test
    void mistakeGuards() {
        Random r = new Random(7);
        for (int i = 0; i < 20_000; i++) {
            BotAsk.reset();
            assertFalse(plan(1, RARE, false, r, NOW).get(0).mistake());
            assertFalse(plan(1, SHOPPED, true, r, NOW).get(0).mistake()); // ask under 300k
        }
        assertTrue(BotAsk.mistakeRoom(1, 910000006));
        assertFalse(BotAsk.mistakeRoom(1, 910000007));
        assertFalse(BotAsk.mistakeRoom(2, 910000001));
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
            long m = BotAsk.plan(1, many, Trader.FAIR, V, 0, true, r, E, NOW).stream().filter(BotAsk.Line::mistake).count();
            assertTrue(m <= 1);
        }
    }

    @Test
    void fairOverTenMillionNeverMistaken() {
        Env big = new Env() {
            public long fair(Item it) {
                return 20_000_000;
            }

            public long floor(int id) {
                return 1;
            }

            public int slotMax(int id) {
                return 1;
            }
        };
        Random r = new Random(9);
        for (int i = 0; i < 20_000; i++) {
            BotAsk.reset();
            assertFalse(BotAsk.plan(1, List.of(item(RARE)), Trader.FAIR, V, 0, true, r, big, NOW).get(0).mistake());
        }
        assertEquals(0, BotAsk.plan(2, List.of(), Trader.FAIR, V, 0, true, r, big, NOW).size());
    }
}
