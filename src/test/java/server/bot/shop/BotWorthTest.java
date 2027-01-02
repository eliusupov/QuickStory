package server.bot.shop;

import client.inventory.Equip;
import client.inventory.Item;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import tools.DatabaseConnection;

import java.sql.SQLException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The market value of items on injected item data: the numbers of BOT-MARKET-DESIGN 11.3 (value rows). */
class BotWorthTest {
    private static final int WORK = 1082002, BWG = 1082149, CLAW = 1472054, WOOD = 1402001, SUBI = 2070000, CHAOS = 2049100, WHITE = 2340000, DROP_A = 2040999, DROP_B = 2040998, MAPLE_AXE = 1412011;
    private static final List<BotWorth.Opt> GLOVE_ATT = List.of(
            new BotWorth.Opt(2040803, 500_000, 100, Map.of("PAD", 1)),
            new BotWorth.Opt(2040804, 1_000_000, 60, Map.of("PAD", 2)),
            new BotWorth.Opt(2040805, 1_500_000, 10, Map.of("PAD", 3)),
            new BotWorth.Opt(2040801, 500_000, 60, Map.of("ACC", 2, "DEX", 1)));
    private final Map<Integer, Long> ledger = new HashMap<>();
    private final Map<Integer, Double> confidence = new HashMap<>();

    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
    }

    @BeforeEach
    void inject() {
        BotWorth.data = new BotWorth.Data() {
            public long npcSell(int id) {
                return switch (id) {
                    case WORK -> 2_000;
                    case BWG -> 3_000;
                    case CLAW -> 5_000;
                    case WOOD -> 1_500;
                    case CHAOS -> 100_000;
                    case WHITE -> 1_000;
                    case MAPLE_AXE -> 100_000;
                    default -> 100;
                };
            }

            public long shopPrice(int id) {
                return switch (id) {
                    case WORK -> 100_000;
                    case BWG -> 5_000_000;
                    case CLAW -> 3_000_000;
                    case WOOD -> 3_000;
                    case CHAOS -> 1_000_000;
                    case WHITE -> 2_500_000;
                    case SUBI -> 500;
                    default -> -1;
                };
            }

            public BotWorth.Sub substitute(int id) {
                return id == BWG ? new BotWorth.Sub(100_000, 5) : null;
            }

            public long farm(int id) {
                return switch (id) {
                    case BWG -> 3_800_000;
                    case CHAOS -> 160_000;
                    case WHITE -> 60_000_000;
                    case DROP_A, DROP_B -> 800_000;
                    case SUBI -> 500;
                    case MAPLE_AXE -> 100_000;
                    default -> -1;
                };
            }

            public Map<String, Integer> base(int id) {
                return switch (id) {
                    case WORK -> Map.of("tuc", 5, "reqLevel", 10, "PDD", 2);
                    case BWG -> Map.of("tuc", 7, "reqLevel", 10);
                    case CLAW -> Map.of("tuc", 7, "reqLevel", 50, "PAD", 28);
                    case WOOD -> Map.of("tuc", 7, "reqLevel", 10, "PAD", 30);
                    case MAPLE_AXE -> Map.of("tuc", 7, "reqLevel", 35, "PAD", 63);
                    default -> Map.of();
                };
            }

            public List<BotWorth.Opt> scrolls(int id) {
                return id == WORK || id == BWG || id == CLAW || id == WOOD ? GLOVE_ATT : List.of();
            }

            public long ledger(int id) {
                return ledger.getOrDefault(id, -1L);
            }

            public double confidence(int id) {
                return confidence.getOrDefault(id, 0.0);
            }
        };
    }

    @AfterEach
    void restore() {
        BotWorth.data = BotWorth.REAL;
    }

    /** owner (2027-01-01): a scrolled copy sold at its own worth is a sale at the price, wherever the price has moved to; sold at half of it, it is a bargain. Before, it was measured against the starting estimate and never raised a price that had risen. */
    @Test
    void aScrolledCopySoldAtItsWorthIsASaleAtThePrice() {
        BotPrices.reset();
        try {
            confidence.put(MAPLE_AXE, 1.0);
            Equip clean = equip(MAPLE_AXE, 63, 7, 0);
            int buyer = 1_000;
            for (int i = 0; i < 10; i++) { // the market takes it well over its estimate
                for (int j = 0; j < 3; j++) {
                    BotPrices.close(clean, 1, BotPrices.fair(clean), ++buyer, "stall");
                }
                BotLedger.tick();
                ledger.put(MAPLE_AXE, BotLedger.price(MAPLE_AXE));
            }
            long price = BotLedger.price(MAPLE_AXE);
            assertTrue(price > 2 * BotWorth.prior(MAPLE_AXE), price + " over " + BotWorth.prior(MAPLE_AXE));
            Equip failed = equip(MAPLE_AXE, 63, 4, 0); // three slots burnt: worth less than a clean one
            long worth = BotPrices.fair(failed);
            assertTrue(worth < price && worth > 0, worth + " of " + price);
            for (int j = 0; j < 3; j++) {
                BotPrices.close(failed, 1, worth / 2, ++buyer, "stall");
            }
            BotLedger.tick();
            assertEquals(price, BotLedger.price(MAPLE_AXE), "at half its worth it is a bargain, not demand");
            for (int j = 0; j < 3; j++) {
                BotPrices.close(failed, 1, worth, ++buyer, "stall");
            }
            BotLedger.tick();
            assertTrue(BotLedger.price(MAPLE_AXE) > price, "sold at its own worth: " + BotLedger.price(MAPLE_AXE) + " from " + price);
        } finally {
            BotPrices.reset();
        }
    }

    private static Equip equip(int id, int watk, int slotsLeft, int successes) {
        Equip e = new Equip(id, (short) 0);
        e.setWatk((short) watk);
        e.setUpgradeSlots(slotsLeft);
        e.setLevel((byte) successes);
        return e;
    }

    private static BotWorth.Quote quote(Item i) {
        return BotWorth.quote(i, null);
    }

    private static long fair(Item e) {
        return quote(e).fair();
    }

    private static void assertOrdered(BotWorth.Quote q) {
        assertTrue(q.npcSell() <= q.low() && q.low() <= q.fair() && q.fair() <= q.high(), q.toString());
    }

    @Test
    void aCleanBrownWorkGloveIsBetweenItsSubstituteAndTheScrollCeilingNeverTheFarmCost() {
        BotWorth.Quote q = quote(equip(BWG, 0, 7, 0));
        assertTrue(q.low() >= 140_000, q.toString());
        assertTrue(q.high() <= 2_300_000, q.toString());
        assertEquals(570_000, q.fair(), 570_000 * 0.05, q.toString());
        assertOrdered(q);
        assertEquals(BotWorth.Basis.SUBSTITUTE, q.basis());
    }

    @Test
    void cleanWorkGlovesAreNeverAboveTheirNpcPrice() {
        BotWorth.Quote q = quote(equip(WORK, 0, 5, 0));
        assertTrue(q.high() <= 99_999, q.toString());
        assertOrdered(q);
        assertEquals(100_000, q.npcBuy());
    }

    @Test
    void attackOnABrownWorkGloveIsWorthItsPointsLuckAndFreeSlots() {
        long clean = fair(equip(BWG, 0, 7, 0));
        double perPoint = (clean + 7_000_000) / 8.4;
        double slot = (clean - 3_300) / 7.0;
        assertEquals(4 * perPoint * 1.18 + 5 * slot, fair(equip(BWG, 4, 5, 2)), 0.05 * 4_700_000, "2 of 2, 5 left");
        assertEquals(10 * perPoint * 1.14, fair(equip(BWG, 10, 0, 5)), 0.05 * 10_300_000, "5 of 7");
        assertEquals(12 * perPoint * 1.53, fair(equip(BWG, 12, 0, 6)), 0.05 * 16_500_000, "6 of 7");
        assertEquals(14 * perPoint * 4.47, fair(equip(BWG, 14, 0, 7)), 0.05 * 56_000_000, "7 of 7");
        long v10 = fair(equip(BWG, 10, 0, 5));
        long v12 = fair(equip(BWG, 12, 0, 6));
        long v14 = fair(equip(BWG, 14, 0, 7));
        assertTrue(v10 < v12 && v12 < v14 && v12 - v10 < v14 - v12, "increasing and convex");
    }

    /** owner: his Ragged Yellow Cape, +6 STR on 5 of 5, was 11m before the wealth cap as if five 60% scrolls had all landed. */
    @Test
    void mixedScrollsArePricedAsTheCheapestMixThatGivesThePoints() {
        List<BotWorth.Best> str = List.of(new BotWorth.Best(100, 1, BotScrolled.perPoint(104_000, 5, 350_000, 100, 1)),
                new BotWorth.Best(60, 2, BotScrolled.perPoint(104_000, 5, 1_000_000, 60, 2)), new BotWorth.Best(10, 3, BotScrolled.perPoint(104_000, 5, 2_000_000, 10, 3)));
        BotWorth.Mix five = BotWorth.mix(str, 5, 5, 5), six = BotWorth.mix(str, 5, 5, 6), ten = BotWorth.mix(str, 5, 5, 10);
        assertEquals(104_000 + 5 * 350_000, five.value(), 1, "five sure scrolls on a clean cape");
        assertEquals(4 * str.get(0).perPoint() + 2 * str.get(1).perPoint() * BotScrolled.rarity(0.6), six.value(), 1, "one 60% and four 100%");
        assertEquals(3_300_000, six.value(), 100_000);
        assertEquals(60, six.riskiest());
        assertEquals(10 * str.get(1).perPoint() * BotScrolled.rarity(5, 5, 0.6), ten.value(), 1, "five 60% that all landed keep their luck");
        assertTrue(five.value() < six.value() && six.value() < ten.value());
    }

    @Test
    void aDeadZeroSlotZeroAttackGloveIsWorthWhatTheNpcPaysPlusTenPercent() {
        BotWorth.Quote q = quote(equip(BWG, 0, 0, 0));
        assertEquals(3_300, q.fair());
        assertOrdered(q);
    }

    @Test
    void oneMoreFailedSlotNeverRaisesTheValueAndOneMoreSuccessDoes() {
        for (int k = 0; k <= 6; k++) {
            for (int used = Math.max(k, 1); used < 7; used++) {
                long now = fair(equip(BWG, 2 * k, 7 - used, k));
                long failed = fair(equip(BWG, 2 * k, 7 - used - 1, k));
                assertTrue(failed <= now, "k " + k + " used " + used + ": " + failed + " > " + now);
            }
        }
        for (int used = 2; used <= 7; used++) {
            assertTrue(fair(equip(BWG, 2 * (used - 1), 7 - used, used - 1)) > fair(equip(BWG, 2 * (used - 2), 7 - used, used - 2)), "used " + used);
        }
    }

    @Test
    void aBetterRollOfACheapStoreWeaponCostsALittleMoreNotTheScrollRoute() {
        long clean = fair(equip(WOOD, 30, 7, 0)), one = fair(equip(WOOD, 31, 7, 0)), three = fair(equip(WOOD, 33, 7, 0));
        assertTrue(clean < 3_000, "" + clean);
        assertTrue(one > clean && one <= clean * 1.3, "owner: a +1 Wooden Sword (store 3k) sold for 80k: " + one);
        assertTrue(three > one && three <= clean * 2, "" + three);
        long failed = fair(equip(WOOD, 31, 6, 0));
        assertTrue(failed <= clean * 1.3, "a +1 Wooden Sword with a failed scroll asked 220k: " + failed);
    }

    @Test
    void aRarerRollCostsMoreThanItsPointsAlone() {
        long clean = fair(equip(CLAW, 28, 7, 0));
        long one = fair(equip(CLAW, 29, 7, 0)), three = fair(equip(CLAW, 31, 7, 0));
        assertTrue(clean < one && one < three);
        assertTrue(three - clean > 3 * (one - clean), "owner: the odds of the roll price it, not only its points");
        double pBetter = BotWorth.rollPremium(java.util.Map.of("PAD", 28), 3);
        assertTrue(pBetter > 1.2 && pBetter < 2, "" + pBetter);
        assertEquals(1.0, BotWorth.rollPremium(java.util.Map.of("PAD", 28), 0), 1e-9);
    }

    @Test
    void aGodlyCleanItemIsWorthMoreThanAnAverageOneAndABelowAverageRollLess() {
        Equip godly = equip(CLAW, 31, 7, 0);
        Equip scrolled = equip(CLAW, 31, 4, 3);
        assertEquals(BotWorth.Tier.GODLY, BotWorth.traits(godly).tier());
        assertEquals(BotWorth.Tier.SCROLLED, BotWorth.traits(scrolled).tier());
        assertTrue(fair(godly) > fair(equip(CLAW, 28, 7, 0)));
        long clean = fair(equip(CLAW, 28, 7, 0));
        long below = fair(equip(CLAW, 25, 7, 0));
        assertEquals(BotWorth.Tier.BELOW, BotWorth.traits(equip(CLAW, 25, 7, 0)).tier());
        assertTrue(below < clean && below >= quote(equip(CLAW, 25, 7, 0)).npcSell());
        assertTrue(quote(equip(CLAW, 25, 7, 0)).high() <= quote(equip(CLAW, 28, 7, 0)).high());
    }

    @Test
    void traitsTellPointsTrackAndPriceStat() {
        BotWorth.Traits t = BotWorth.traits(equip(BWG, 4, 5, 2));
        assertEquals(7, t.slotsTotal());
        assertEquals(5, t.slotsLeft());
        assertEquals(2, t.scrollsUsed());
        assertEquals(4, t.points());
        assertEquals(BotWorth.Track.P60, t.track());
        assertEquals("PAD", t.priceStat());
        assertEquals(BotWorth.Track.SURE, BotWorth.traits(equip(BWG, 3, 4, 3)).track());
        assertEquals(BotWorth.Track.P10, BotWorth.traits(equip(BWG, 9, 4, 3)).track());
    }

    @Test
    void defHpAndMpNeverChangeAValue() {
        Equip plain = equip(BWG, 4, 5, 2);
        Equip tank = equip(BWG, 4, 5, 2);
        tank.setWdef((short) 9);
        tank.setMdef((short) 9);
        tank.setHp((short) 50);
        tank.setMp((short) 50);
        assertEquals(quote(plain), quote(tank));
        assertEquals(BotWorth.traits(plain).points(), BotWorth.traits(tank).points());
    }

    @Test
    void chaosAndWhiteScrollsStayUnderWhatInkwellSells() {
        BotWorth.Quote chaos = quote(new Item(CHAOS, (short) 0, (short) 1));
        BotWorth.Quote white = quote(new Item(WHITE, (short) 0, (short) 1));
        assertTrue(chaos.fair() <= 999_999 && chaos.high() <= 999_999, chaos.toString());
        assertTrue(white.fair() <= 2_499_999 && white.high() <= 2_499_999, white.toString());
        assertTrue(chaos.npcSell() < chaos.low() / 2, "never an NPC sale: " + chaos);
        assertTrue(chaos.fair() >= 999_999 * BotWorth.SHOP_SHARE - 1, "a low farm cost is no price: " + chaos);
        assertOrdered(chaos);
        assertOrdered(white);
    }

    @Test
    void aScrollIsPricedAtTheLedgerBlendWhenItHasOneAndAtThePriorWhenNotWhateverItsPercent() {
        Item a = new Item(DROP_A, (short) 0, (short) 1);
        Item b = new Item(DROP_B, (short) 0, (short) 1);
        long prior = fair(a);
        assertEquals(prior, quote(b).fair(), "no history: one prior for a 10% and a 60%");
        assertEquals(Math.round(Math.sqrt(110.0 * 800_000)), prior, 1);
        ledger.put(DROP_A, 600_000L);
        confidence.put(DROP_A, 0.5);
        assertEquals((prior + 600_000) / 2.0, fair(a), 1);
        assertEquals(prior, quote(b).fair(), "another variant is untouched by it");
        assertOrdered(quote(a));
        ledger.put(DROP_A, 5_000_000L);
        confidence.put(DROP_A, 1.0);
        assertEquals(800_000, quote(a).fair(), "clamped to the farm ceiling");
    }

    @Test
    void aSevenOfSevenSixtyPercentGloveIsRarerThanItsPointsSay() {
        long full = fair(equip(BWG, 14, 0, 7));
        long part = fair(equip(BWG, 6, 4, 3));
        assertTrue(full / (double) part > 14 / 6.0 * 3, full + " vs " + part);
    }

    @Test
    void fivePointsFromOneTenPercentScrollBeatFiveFromSixtyPercentOnes() {
        long ten = fair(equip(BWG, 3, 6, 1));
        long sixty = fair(equip(BWG, 2, 6, 1));
        assertTrue(ten > sixty, ten + " vs " + sixty);
        assertTrue(fair(equip(BWG, 5, 4, 3)) > fair(equip(BWG, 4, 4, 2)));
    }

    @Test
    void theScrollsUsedMoveTheValue() {
        long cheap = fair(equip(BWG, 14, 0, 7));
        List<BotWorth.Opt> dear = List.of(new BotWorth.Opt(2040804, 2_000_000, 60, Map.of("PAD", 2)));
        BotWorth.Data base = BotWorth.data;
        BotWorth.data = new BotWorth.Data() {
            public long npcSell(int id) { return base.npcSell(id); }
            public long shopPrice(int id) { return base.shopPrice(id); }
            public BotWorth.Sub substitute(int id) { return base.substitute(id); }
            public long farm(int id) { return base.farm(id); }
            public Map<String, Integer> base(int id) { return base.base(id); }
            public List<BotWorth.Opt> scrolls(int id) { return dear; }
            public long ledger(int id) { return base.ledger(id); }
            public double confidence(int id) { return base.confidence(id); }
        };
        assertTrue(fair(equip(BWG, 14, 0, 7)) > cheap * 1.5);
    }

    @Test
    void theLuckOfAScrolledCopyIsPricedWhateverTheBotsHave() {
        long clean = fair(equip(BWG, 0, 7, 0));
        long glove = fair(equip(BWG, 14, 0, 7)), claw = fair(equip(CLAW, 24, 0, 7));
        BotWorth.Data base = BotWorth.data;
        BotWorth.data = new BotWorth.Data() {
            public long npcSell(int id) { return base.npcSell(id); }
            public long shopPrice(int id) { return base.shopPrice(id); }
            public BotWorth.Sub substitute(int id) { return base.substitute(id); }
            public long farm(int id) { return base.farm(id); }
            public Map<String, Integer> base(int id) { return base.base(id); }
            public List<BotWorth.Opt> scrolls(int id) { return base.scrolls(id); }
            public long ledger(int id) { return base.ledger(id); }
            public double confidence(int id) { return base.confidence(id); }
            public long wealth() { return clean + 1_000; }
        };
        assertEquals(glove, fair(equip(BWG, 14, 0, 7)), "7 of 7 at 60% (1 in 36) with poor bots around");
        assertEquals(claw, fair(equip(CLAW, 24, 0, 7)));
        assertTrue(glove > 20 * clean, glove + " clean " + clean);
    }

    @Test
    void aWhiteScrollIsWorthAtLeastItsFloor() {
        ledger.put(WHITE, 1_873L);
        confidence.put(WHITE, 1.0);
        assertEquals(500_000, fair(new Item(WHITE, (short) 0, (short) 1)));
        assertTrue(quote(new Item(WHITE, (short) 0, (short) 1)).low() >= 500_000);
        ledger.put(WHITE, 900_000L);
        assertEquals(900_000, fair(new Item(WHITE, (short) 0, (short) 1)), "sales lift it");
    }

    @Test
    void anEquipNoStoreSellsMovesPastTheNpcPriceAndFailedSlotsLowerIt() {
        ledger.put(MAPLE_AXE, 200_000L);
        confidence.put(MAPLE_AXE, 1.0);
        assertEquals(200_000, fair(equip(MAPLE_AXE, 63, 7, 0)), "was frozen at the 100k an NPC pays");
        assertEquals(110_000 + 5 * 90_000 / 7.0, fair(equip(MAPLE_AXE, 63, 5, 0)), 1, "2 failed scrolls");
        assertEquals(110_000, fair(equip(MAPLE_AXE, 63, 0, 0)), "no slots left: the NPC price plus 10%");
    }

    @Test
    void onlyARareScrolledItemIsHighEnd() {
        assertTrue(!BotWorth.highEnd(equip(BWG, 0, 7, 0)));
        assertTrue(BotWorth.highEnd(equip(BWG, 14, 0, 7)));
    }

    @Test
    void anAverageOrWorseCopyOfAShopItemNeverCostsMoreThanTheShopButABetterOneMay() {
        assertEquals(2_999_999, BotWorth.storeCap(equip(CLAW, 28, 7, 0)), "average roll: the shop price less 1");
        assertEquals(2_999_999, BotPrices.storeCap(equip(CLAW, 26, 7, 0)), "worse than average");
        assertEquals(Long.MAX_VALUE, BotWorth.storeCap(equip(CLAW, 29, 7, 0)), "owner: above average is priced higher; the store sells only the base roll");
        assertEquals(Long.MAX_VALUE, BotWorth.storeCap(equip(CLAW, 31, 7, 0)), "godly: no cap");
        assertEquals(Long.MAX_VALUE, BotWorth.storeCap(equip(CLAW, 30, 6, 1)), "scrolled: no cap");
        assertEquals(Long.MAX_VALUE, BotWorth.storeCap(equip(2000000, 0, 0, 0)), "no shop sells it");
        assertTrue(fair(equip(CLAW, 28, 7, 0)) < 3_000_000 && fair(equip(CLAW, 30, 7, 0)) > fair(equip(CLAW, 28, 7, 0)));
        assertTrue(fair(equip(CLAW, 28, 7, 0)) < 2_999_999 * 0.8, "owner: a store item resells below the store, or nobody buys it from a player");
    }

    @Test
    void aStarThePriceOfWhichTheShopSetsIsNeverAboveIt() {
        long full = fair(new Item(SUBI, (short) 0, (short) 500));
        assertTrue(full <= 499 * BotWorth.SHOP_SHARE && full > 300, "the full set: under the shop's 500, was 1.5x: " + full);
        assertEquals(full - 156, fair(new Item(SUBI, (short) 0, (short) 1)), 2, "one star: the set less the recharge of 499 stars at the WZ unitPrice");
    }
}
