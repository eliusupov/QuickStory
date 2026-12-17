package server.bot.shop;

import client.inventory.Item;
import org.junit.jupiter.api.Test;
import server.bot.shop.BotTrade.Asker;
import server.bot.shop.BotTrade.In;
import server.bot.shop.BotTrade.Memory;
import server.bot.shop.BotTrade.Move;
import server.bot.shop.BotTrade.Out;
import server.bot.shop.BotTrade.Priced;
import server.bot.shop.BotTrade.Reply;
import server.bot.shop.BotTrade.Talk;
import server.bot.shop.BotTrade.Trader;
import server.bot.shop.BotTrade.Values;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotTradeTest {
    static final int SCROLL = 2040001;   // sold in a shop, 10,000
    static final int RARE = 1472000;     // no shop, value 100,000
    static final int POTION = 2000000;   // junk, 50
    static final int STAR = 2070006;
    static final int GEM = 4020000;      // valuable, never a gift

    static final Values V = new Values() {
        public int shopPrice(int id) {
            return id == SCROLL ? 10_000 : -1;
        }

        public long value(Item it, int job) {
            return switch (it.getItemId()) {
                case SCROLL -> 10_000;
                case RARE -> 100_000;
                case GEM -> 50_000;
                case STAR -> 4_000_000;
                default -> 50;
            };
        }

        public boolean valuable(int id) {
            return id == SCROLL || id == RARE || id == GEM;
        }

        public int reqJob(int id) {
            return 0;
        }

        public int reqLevel(int id) {
            return 0;
        }

        public int slotMax(int id) {
            return 800;
        }

        public double unitPrice(int id) {
            return 0.8125;
        }
    };

    @Test
    void aShortStackOfStarsIsTheFullSetLessTheRechargeOfTheMissingOnes() {
        Trader t = Trader.values()[0];
        Item full = new Item(STAR, (short) 0, (short) 800);
        Item half = new Item(STAR, (short) 0, (short) 400);
        assertEquals(BotTrade.band(t, V, full, 0).ceil() - 325, BotTrade.band(t, V, half, 0).ceil(), "400 missing x 0.8125");
        assertTrue(BotTrade.band(t, V, new Item(STAR, (short) 0, (short) 1), 0).ceil() > 0.99 * BotTrade.band(t, V, full, 0).ceil(), "one rare star is nearly the whole set");
        assertTrue(BotTrade.band(t, V, full, 0).ceil() <= Math.round(4_000_000 * t.ceil) + 1);
    }

    static Item item(int id) {
        return new Item(id, (short) 0, (short) 1);
    }

    static Talk talk(Trader t, Memory m) {
        return new Talk(t, V, m, 410, new Asker(110, 50, null), List.of(item(SCROLL), item(RARE)), List.of(item(POTION), item(GEM)));
    }

    @Test
    void pricesAreRoundAndDesperateBotTakesHalf() {
        assertEquals(120_000, BotTrade.roundDown(123_457));
        assertEquals(130_000, BotTrade.roundUp(123_457));
        assertEquals(15_000, BotTrade.roundDown(15_230));
        for (Trader t : Trader.values()) {
            Talk talk = talk(t, Memory.NONE);
            talk.desperate = true;
            Reply q = talk.move(Move.item(In.ASK_PRICE, item(RARE)));
            assertEquals(q.price(), BotTrade.roundDown(q.price()));
            assertEquals(BotTrade.roundUp(q.price() / 2), talk.floor);
            assertEquals(Out.COUNTER, talk.move(Move.offer(q.price() / 2 - 1)).kind());
            assertEquals(BotTrade.roundDown(talk.ask), talk.ask);
        }
    }

    @Test
    void shopSoldItemIsAlwaysUnderShopPriceAndNoLowballIsAccepted() {
        for (Trader t : Trader.values()) {
            Talk talk = talk(t, Memory.NONE);
            Reply q = talk.move(Move.item(In.ASK_PRICE, item(SCROLL)));
            assertEquals(Out.QUOTE, q.kind());
            assertTrue(q.price() < 10_000, t + " quote " + q.price());
            long floor = talk.floor;
            assertTrue(floor <= q.price());
            for (long offer = 1; offer < floor; offer += Math.max(1, floor / 7)) {
                Reply r = talk.move(Move.offer(offer));
                assertNotEquals(Out.ACCEPT, r.kind(), t + " accepted " + offer + " under floor " + floor);
                assertTrue(talk.ask >= floor);
            }
            Talk fresh = talk(t, Memory.NONE);
            fresh.move(Move.item(In.ASK_PRICE, item(SCROLL)));
            assertEquals(Out.ACCEPT, fresh.move(Move.offer(9_999)).kind(), "offer at or over his ask is taken");
        }
    }

    @Test
    void regularsPayLessButNeverUnderFloor() {
        long first = 0, regular = 0, floor = 0, loyal = 0;
        for (int deals : new int[]{0, 2, 50}) {
            Talk talk = talk(Trader.FAIR, new Memory(deals, 0, 0, 0, false, false));
            long p = talk.move(Move.item(In.ASK_PRICE, item(RARE))).price();
            floor = talk.floor;
            if (deals == 0) first = p;
            if (deals == 2) regular = p;
            if (deals == 50) loyal = p;
        }
        assertTrue(regular < first);
        assertTrue(loyal <= regular && loyal >= floor);
        Talk t = talk(Trader.FAIR, Memory.NONE);
        t.move(Move.item(In.ASK_PRICE, item(RARE)));
        long price = t.move(Move.of(In.ACCEPT)).price();
        assertEquals(1, t.mem.deals());
        assertEquals(price, t.mem.mesos());
    }

    @Test
    void askGiftNeverGivesAValuableOnlySmallThings() {
        for (Trader t : Trader.values()) {
            Talk talk = talk(t, new Memory(0, 0, 0, 0, true, true));
            assertEquals(Out.DECLINE, talk.move(Move.item(In.ASK_GIFT, item(GEM))).kind());
            Reply r = talk.move(Move.of(In.ASK_GIFT));
            if (r.kind() == Out.GIFT) {
                assertEquals(POTION, r.items().get(0).item().getItemId());
            }
        }
        assertEquals(Out.DECLINE, talk(Trader.GREEDY, Memory.NONE).move(Move.of(In.ASK_GIFT)).kind(), "greedy gives only to buddies");
        assertEquals(Out.GIFT, talk(Trader.FAIR, Memory.NONE).move(Move.of(In.ASK_GIFT)).kind());
    }

    @Test
    void freeMarketPricesStayInTheTypesBandUnderShopPrice() {
        List<Item> keep = List.of(item(SCROLL));
        for (Trader t : Trader.values()) {
            for (int i = 0; i < 200; i++) {
                Priced p = BotTrade.shopList(keep, t, V, 410, new Random(i)).get(0);
                assertTrue(p.price() < 10_000, t + " " + p.price());
                assertTrue(p.price() >= Math.round(t.floor * 10_000));
                assertTrue(p.price() >= Math.round(t.fmLo * 10_000) - 1 && p.price() <= Math.round(t.fmHi * 10_000), t + " " + p.price());
            }
        }
        assertTrue(BotTrade.shouldOpenShop(BotTrade.OPEN_MIN, Trader.FAIR));
    }

    @Test
    void swapAndOffers() {
        Talk talk = talk(Trader.FAIR, Memory.NONE);
        talk.move(Move.item(In.ASK_PRICE, item(RARE)));
        assertEquals(Out.COUNTER, talk.move(Move.item(In.SWAP, item(POTION))).kind());
        Talk talk2 = talk(Trader.FAIR, Memory.NONE);
        talk2.move(Move.item(In.ASK_PRICE, item(SCROLL)));
        assertEquals(Out.ACCEPT, talk2.move(Move.item(In.SWAP, item(RARE))).kind());
        Reply list = talk(Trader.FAIR, Memory.NONE).move(Move.of(In.WANT_OFFERS));
        assertEquals(Out.OFFER_LIST, list.kind());
        assertEquals(List.of(RARE), list.items().stream().map(p -> p.item().getItemId()).toList().subList(0, 1), "dearest first; scrolls fit by weapon type");
        assertEquals(30_000L, BotTradeText.mesosIn("how about 30k?"));
        assertEquals(In.OFFER, BotTradeText.readKeywords("i offer 5000"));
    }

    @Test
    void bidNeverAboveLimitAndEndsByMaxRounds() {
        for (Trader t : Trader.values()) {
            Talk talk = talk(t, Memory.NONE);
            talk.buy(80_000, 100_000);
            assertEquals(80_000, talk.ask);
            Reply r = null;
            int n = 0;
            while (!talk.done) {
                r = talk.move(Move.offer(150_000));
                assertTrue(talk.ask <= 100_000, t + " bid " + talk.ask);
                n++;
            }
            assertEquals(Out.DECLINE, r.kind(), t + ": the seller never came under his limit");
            assertTrue(n <= BotTrade.HAGGLE_ROUNDS + 1, t + " rounds " + n);

            talk = talk(t, Memory.NONE);
            talk.buy(80_000, 100_000);
            assertEquals(Out.COUNTER, talk.move(Move.of(In.REJECT)).kind());
            assertTrue(talk.ask > 80_000 && talk.ask <= 100_000);
            assertEquals(Out.ACCEPT, talk.move(Move.offer(talk.ask)).kind(), "the seller meets his bid");
            assertEquals(Out.SMALLTALK, talk.move(Move.offer(1)).kind(), "done");
        }
    }

    @Test
    void classWeaponsFollowTheBranchBitForEveryFamily() {
        assertFalse(BotTrade.classWeapons(110).isEmpty());
        assertEquals(BotTrade.classWeapons(110), BotTrade.classWeapons(1111), "Dawn Warrior asks for warrior weapons");
        assertEquals(BotTrade.classWeapons(110), BotTrade.classWeapons(2112), "Aran too");
        assertEquals(BotTrade.classWeapons(210), BotTrade.classWeapons(2200), "Evan wears mage gear");
        assertEquals(BotTrade.classWeapons(410), BotTrade.classWeapons(1412));
        assertTrue(BotTrade.classWeapons(0).isEmpty());
        assertTrue(BotTrade.classWeapons(1000).isEmpty());
        assertTrue(BotTrade.classWeapons(2001).isEmpty());
    }
}
