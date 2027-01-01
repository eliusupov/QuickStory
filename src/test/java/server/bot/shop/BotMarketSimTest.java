package server.bot.shop;

import client.Character;
import client.inventory.Item;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.Trade;
import server.bot.BotClock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;

/** Deterministic market simulation: a population of traders drives the real BotPrices, BotAsk, BotTrade and BotPlan.judge on a manual clock. */
@org.junit.jupiter.api.Tag("sim")
class BotMarketSimTest {
    static final long HOUR = 3_600_000L;
    static final double STAR_UNIT = 0.8125; // Ilbi's WZ unitPrice
    static final int N = 200;

    record Kind(int id, int shop, long npc, long farm, int slotMax) {
        double model() {
            return shop > 0 ? shop * 0.75 : farm;
        }

        Item item(int qty) {
            return new Item(id, (short) 0, (short) qty);
        }
    }

    static final Kind POTION = new Kind(2000000, 50, 10, 0, 1);
    static final Kind SCROLL = new Kind(2043001, 10_000, 2_000, 0, 1);
    static final Kind EQUIP = new Kind(1302000, -1, 5_000, 200_000, 1);
    static final Kind MID_STAR = new Kind(2070006, -1, 100, 4_000_000, 800);
    static final Kind RARE_STAR = new Kind(2070011, -1, 100, 100_000_000, 800);
    static final List<Kind> KINDS = List.of(POTION, SCROLL, EQUIP, MID_STAR, RARE_STAR);
    static final Map<Integer, Kind> BY_ID = new HashMap<>();

    static {
        KINDS.forEach(k -> BY_ID.put(k.id(), k));
    }

    private final Map<Integer, Set<Integer>> held = new HashMap<>();

    @BeforeAll
    static void loadItemData() {
        try (MockedStatic<tools.DatabaseConnection> db = BotPlanTest.noRows()) {
            server.ItemInformationProvider.getInstance();
        }
    }

    @BeforeEach
    void setUp() {
        BotClock.useManual(1_000_000_000_000L);
        fresh();
    }

    @AfterEach
    void tearDown() {
        BotPrices.reset();
        BotAsk.reset();
        BotClock.useSystem();
    }

    /** What a JVM restart does: all market memory gone, our item data back. */
    void fresh() {
        BotPrices.reset();
        BotAsk.reset();
        held.clear();
        BotPrices.src = new BotPrices.Source() {
            public int shopPrice(int id) {
                return BY_ID.containsKey(id) ? BY_ID.get(id).shop() : -1;
            }

            public long npcSell(int id) {
                return BY_ID.containsKey(id) ? BY_ID.get(id).npc() : 0;
            }

            public long farm(int id) {
                return BY_ID.containsKey(id) ? BY_ID.get(id).farm() : 0;
            }

            public double quality(Item item) {
                return 1;
            }

            public long now() {
                return BotClock.now();
            }

            public int slotMax(int id) {
                return BY_ID.containsKey(id) ? BY_ID.get(id).slotMax() : 1;
            }

            public double unitPrice(int id) {
                return BY_ID.containsKey(id) && BY_ID.get(id).slotMax() > 1 ? STAR_UNIT : 0;
            }
        };
    }

    /** Sets or clears one trader's want of one kind, keeping the rest of his plan. */
    void want(int trader, Kind k, boolean on) {
        Set<Integer> s = held.computeIfAbsent(trader, t -> new HashSet<>());
        if (on ? s.add(k.id()) : s.remove(k.id())) {
            BotPrices.want(trader, new HashSet<>(s));
        }
    }

    void wantAll(Kind k, boolean on) {
        for (int t = 0; t < N; t++) {
            want(t, k, on);
        }
    }

    static void listAll(Kind k) {
        for (int o = 0; o < N; o++) {
            BotPrices.seen(o, k.id());
        }
    }

    /** Play time: the market moves every 10 minutes. */
    static void hours(double h) {
        long left = Math.round(h * HOUR);
        for (; left >= BotLedger.TICK_MS; left -= BotLedger.TICK_MS) {
            BotClock.advance(BotLedger.TICK_MS);
            BotLedger.tick();
        }
        BotClock.advance(left);
    }

    static long fair(Kind k) {
        return BotPrices.fair(k.item(1));
    }

    /** Owner: the market's only limits are the NPC's floor and the store's price. */
    static long lowest(Kind k) {
        return BotPrices.floor(k.id());
    }

    static long highest(Kind k) {
        return k.shop() > 0 ? k.shop() - 1 : Long.MAX_VALUE;
    }

    static void inBounds(Kind k, long f, String when) {
        assertTrue(f >= lowest(k) && f <= highest(k), k.id() + " " + when + ": fair " + f + " outside [" + lowest(k) + ", " + highest(k) + "], model " + k.model());
    }

    @Test
    void steadyStateStaysFinitePositiveAndWithinHalfToTripleBase() {
        Random rng = new Random(1);
        for (int hour = 0; hour < 7 * 24; hour++) {
            for (Kind k : KINDS) {
                double wantP = rng.nextDouble() * 0.3, listP = rng.nextDouble() * 0.3;
                for (int t = 0; t < N; t++) {
                    want(t, k, rng.nextDouble() < wantP);
                    if (rng.nextDouble() < listP) {
                        BotPrices.seen(t, k.id());
                    }
                }
                int qty = k.slotMax() > 1 ? k.slotMax() : 1 + rng.nextInt(50);
                BotPrices.close(k.item(qty), qty, Math.round(fair(k) * qty * (0.6 + rng.nextDouble() * 0.8)), 1 + rng.nextInt(N), "trade");
                long f = fair(k);
                inBounds(k, f, "hour " + hour);
                long total = Math.multiplyExact(f, 30_000L);
                assertTrue(total > 0, k.id() + " price x quantity overflowed: " + total);
                BotTrade.Band b = BotPrices.range(k.item(1));
                assertTrue(b.floor() > 0 && b.floor() <= f && f <= b.ceil(), k.id() + " band " + b + " around " + f);
            }
            hours(1);
        }
    }

    @Test
    void starValueIsFinitePositiveAndCapped() {
        long prev = 0;
        for (int watk = 0; watk <= 400; watk += 5) {
            long v = BotValue.starValue(-1, watk, 200);
            assertTrue(v > 0 && v <= BotValue.CAP && v >= prev, "watk " + watk + " value " + v + " after " + prev);
            prev = v;
        }
        assertEquals(BotValue.CAP, BotValue.starValue(-1, Integer.MAX_VALUE / 2, Integer.MAX_VALUE));
    }

    /** 48 hours of four closes an hour at the price from new buyers (factor > 1), or of four buyers an hour who wanted it and had factor x the price; returns the last fair, checking the way there. */
    long closesAt(Kind k, double factor, long base) {
        long prev = base;
        for (int h = 1; h <= 48; h++) {
            for (int i = 0; i < 4; i++) {
                if (factor > 1) {
                    BotPrices.close(k.item(1), 1, fair(k), h * 10 + i, "trade");
                } else {
                    BotLedger.wanted(k.id(), Math.round(fair(k) * factor));
                }
                hours(0.25);
            }
            long f = fair(k);
            inBounds(k, f, "hour " + h);
            assertTrue(factor > 1 ? f >= prev : f <= prev, k.id() + " hour " + h + ": " + prev + " -> " + f);
            prev = f;
        }
        return prev;
    }

    @Test
    void salesRaiseItUpToTheStoreAndItHoldsWhenTradingStops() {
        for (Kind k : KINDS) {
            fresh();
            long base = fair(k);
            long top = closesAt(k, 1.5, base);
            assertTrue(top > 1.2 * base || k.shop() > 0 && top >= k.shop() - 2, k.id() + " sales did not lift the price: " + base + " -> " + top);
            assertTrue(k.shop() <= 0 || top < k.shop(), k.id() + " over the store: " + top);
            hours(24 * 10);
            assertEquals(top, fair(k), k.id() + " owner: nobody looking leaves the price");
        }
    }

    @Test
    void buyersWhoCouldNotPaySinkItButNotUnderTheNpcFloor() {
        for (Kind k : KINDS) {
            fresh();
            long base = fair(k);
            long low = closesAt(k, 0.6, base);
            assertTrue(low <= Math.max(0.8 * base, BotPrices.floor(k.id())) + 1, k.id() + " broke buyers did not sink the price: " + base + " -> " + low);
            assertTrue(low >= BotPrices.floor(k.id()), k.id() + " under the NPC floor: " + low);
        }
    }

    /** Heterogeneous traders: each wants an item only while fair is within his limit, each lists only while fair covers his reserve. */
    @Test
    void priceFeedbackIntoDemandAndSupplySettlesWithoutOscillation() {
        Random rng = new Random(4);
        int ticks = 7 * 24 * 4, settled = 3 * 24 * 4;
        int n = KINDS.size();
        double[][] limit = new double[N][n], reserve = new double[N][n];
        boolean[][] wish = new boolean[N][n], stock = new boolean[N][n];
        for (int t = 0; t < N; t++) {
            for (int i = 0; i < n; i++) {
                double m = KINDS.get(i).model();
                limit[t][i] = m * (0.7 + rng.nextDouble() * 1.5);
                reserve[t][i] = m * (0.4 + rng.nextDouble() * 1.2);
                wish[t][i] = rng.nextBoolean();
                stock[t][i] = rng.nextDouble() < 0.3;
            }
        }
        double[][] series = new double[n][ticks];
        for (int tick = 0; tick < ticks; tick++) {
            for (int i = 0; i < n; i++) {
                Kind k = KINDS.get(i);
                long f = fair(k);
                series[i][tick] = f;
                inBounds(k, f, "tick " + tick);
                boolean traded = false;
                for (int t = 0; t < N; t++) {
                    want(t, k, wish[t][i] && f <= limit[t][i]);
                    if (stock[t][i] && f >= reserve[t][i]) {
                        BotPrices.seen(t, k.id());
                        traded |= wish[t][i] && f <= limit[t][i];
                    }
                }
                if (traded) {
                    BotPrices.sold(k.item(1), 1, f);
                }
            }
            hours(0.25);
        }
        for (int i = 0; i < n; i++) {
            Kind k = KINDS.get(i);
            double lo = Double.MAX_VALUE, hi = 0, last = series[i][settled];
            int reversals = 0, dir = 0;
            for (int tick = settled; tick < ticks; tick++) {
                lo = Math.min(lo, series[i][tick]);
                hi = Math.max(hi, series[i][tick]);
                double d = series[i][tick] - last;
                if (Math.abs(d) > 0.005 * k.model() + 1) {
                    int s = d > 0 ? 1 : -1;
                    reversals += dir != 0 && s != dir ? 1 : 0;
                    dir = s;
                    last = series[i][tick];
                }
            }
            double tol = 0.1 * k.model() + 2;
            assertTrue(hi - lo <= tol, k.id() + " still swings " + lo + ".." + hi + " over the last 4 days (tolerance " + tol + ")");
            assertTrue(reversals <= 4, k.id() + " reversed direction " + reversals + " times over the last 4 days, range " + lo + ".." + hi);
        }
    }

    /** Worst case: everyone shares one limit, so demand switches on and off at once. It may chatter around the limit but never leaves the bounds. */
    @Test
    void identicalBuyersStayInBoundsAndNearTheirLimit() {
        Kind k = EQUIP;
        double limit = 1.5 * k.model();
        for (int tick = 0; tick < 7 * 24 * 4; tick++) {
            long f = fair(k);
            inBounds(k, f, "tick " + tick);
            wantAll(k, f <= limit);
            BotClock.advance(HOUR / 4);
        }
        long f = fair(k);
        assertTrue(Math.abs(f - limit) <= 0.5 * k.model(), "chatter ended at " + f + ", limit " + limit);
    }

    @Test
    void noAskUnderTheFloorAndNoFlipAboveHisOwnAsk() {
        Random rng = new Random(5);
        for (Kind k : KINDS) {
            fresh();
            for (int phase = 0; phase < 3; phase++) {
                if (phase == 1) {
                    wantAll(k, true);
                } else if (phase == 2) {
                    wantAll(k, false);
                    listAll(k);
                }
                hours(30);
                long fair = fair(k);
                for (int bot = 1; bot <= 300; bot++) {
                    BotTrade.Trader tr = BotTrade.trader(bot);
                    BotAsk.reset();
                    int qty = k.slotMax() > 1 ? k.slotMax() : 1 + rng.nextInt(20);
                    double scale = k.slotMax() > 1 ? qty / (double) k.slotMax() : qty;
                    long ask = BotAsk.plan(bot, List.of(k.item(qty)), tr, values(), 0, false, new Random(bot), env(), BotClock.now()).get(0).ask();
                    long ceil = k.shop() > 0 ? Math.round((k.shop() - 1) * scale) : Long.MAX_VALUE;
                    long floor = Math.min(Math.max(1, Math.round(BotPrices.floor(k.id()) * scale)), ceil);
                    assertTrue(ask >= floor, k.id() + " " + tr + " asks " + ask + " under the floor " + floor + " (fair " + fair + " x " + scale + ")");
                    assertTrue(ask <= ceil, k.id() + " " + tr + " asks " + ask + " over the shop ceiling " + ceil);
                    long seen = BotPrices.perceived(bot(bot), k.item(1));
                    assertTrue(Math.abs(seen - fair) <= 0.1 * fair + 1, k.id() + " bot " + bot + " perceives " + seen + " of fair " + fair);
                    long flip = Math.round(BotPlan.FLIP_BUY * BotPlan.LO * seen) - Trade.getFee(seen);
                    if (BotMerchant.is(bot)) {
                        long buy = Math.round(BotMerchant.FLIP.buy() * seen) - Trade.getFee(seen);
                        assertTrue(buy * scale <= ask, k.id() + " merchant " + bot + " would buy at " + buy * scale + " but asks " + ask + " himself");
                    }
                    if (tr != BotTrade.Trader.GENEROUS) {
                        assertTrue(flip * scale <= ask, k.id() + " bot " + bot + " would flip-buy at " + flip * scale + " but asks " + ask + " himself");
                    }
                }
            }
        }
    }

    @Test
    void judgeFlipsOnlyInsideTheMarginAcrossMarketPhases() {
        try (MockedStatic<tools.DatabaseConnection> db = BotPlanTest.noRows();
             MockedStatic<BotValue> bv = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<BotScrolls> sc = Mockito.mockStatic(BotScrolls.class)) {
            bv.when(BotValue::shopPrices).thenReturn(Map.of(SCROLL.id(), SCROLL.shop()));
            bv.when(() -> BotValue.shopPrice(anyInt())).thenAnswer(i -> (int) i.getArgument(0) == SCROLL.id() ? SCROLL.shop() : -1);
            sc.when(() -> BotScrolls.plan(any(Character.class), any(), any(), anyMap())).thenReturn(List.of());
            int flips = 0;
            Item s = SCROLL.item(1);
            for (int phase = 0; phase < 3; phase++) {
                if (phase == 1) {
                    wantAll(SCROLL, true);
                } else if (phase == 2) {
                    wantAll(SCROLL, false);
                    listAll(SCROLL);
                }
                hours(30);
                for (int id = 1000; id < 1300; id++) {
                    Character c = BotPlanTest.bot(id, id, 2_000_000_000L, true);
                    BotPlan.stale(id);
                    long seen = BotPrices.perceived(c, s);
                    if (!BotMerchant.is(id)) { // owner: only a merchant flips; the rest buy what they use
                        assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, s, 1, Math.max(1, Math.round(BotPlan.FLIP_BUY * BotPlan.LO * seen) - Trade.getFee(seen)), 0), "bot " + id + " is no merchant and takes a steal to resell");
                        continue;
                    }
                    long max = Math.round(BotMerchant.FLIP.buy() * seen) - Trade.getFee(seen);
                    BotPlan.Verdict ok = BotPlan.judge(c, s, 1, Math.max(1, max), 0);
                    BotPlan.Verdict over = BotPlan.judge(c, s, 1, max + 1, 0);
                    assertEquals(BotPlan.Verdict.SKIP, over, "bot " + id + " takes " + (max + 1) + " over the flip margin " + max);
                    if (ok.kind() == BotPlan.Kind.FLIP) {
                        flips++;
                        assertTrue(ok.limit() <= max && ok.limit() < seen, "flip limit " + ok.limit() + " vs margin " + max + ", seen " + seen);
                    }
                }
            }
            assertTrue(flips > 0, "no bot ever flipped, the check proved nothing");
        }
    }

    /** Merchants buy underpriced listings and relist: prices stay in bounds, and each cycle earns at most what the seller gave away. */
    @Test
    void merchantsBuyingAndRelistingKeepPricesBoundedAndEarnOnlyTheSellersGap() {
        Random rng = new Random(6);
        for (Kind k : KINDS) {
            fresh();
            long stolen = 0, profit = 0;
            Item stack = k.item(k.slotMax());
            for (int hour = 0; hour < 7 * 24; hour++) {
                long fair = fair(k);
                long listed = Math.round(fair * (0.3 + rng.nextDouble() * 0.9));
                for (int bot = 1; bot <= 300; bot++) {
                    long seen = BotPrices.perceived(bot(bot), k.item(1));
                    long limit = Math.round(BotMerchant.FLIP.buy() * seen) - Trade.getFee(seen);
                    if (!BotMerchant.is(bot) || listed > limit) {
                        continue;
                    }
                    BotAsk.reset();
                    long ask = BotAsk.plan(bot, List.of(stack), BotTrade.trader(bot), values(), 0, false, new Random(bot), env(), BotClock.now()).get(0).ask();
                    assertTrue(listed + Trade.getFee(ask) <= ask, k.id() + " merchant " + bot + " buys at " + listed + " and asks " + ask);
                    profit += ask - Trade.getFee(ask) - listed;
                    stolen += fair - listed;
                    BotPrices.sold(stack, stack.getQuantity(), ask);
                    break;
                }
                inBounds(k, fair(k), "merchants hour " + hour);
                hours(1);
            }
            assertTrue(profit <= stolen + 0.25 * 7 * 24 * fair(k), k.id() + " merchants made " + profit + " from a gap of " + stolen);
        }
    }

    @Test
    void starsAndBulletsPriceByStackTheRestByPiece() {
        BotTrade.Values v = values();
        BotTrade.Trader t = BotTrade.Trader.FAIR;
        for (Kind k : KINDS) {
            BotPrices.reset();
            fresh();
            BotTrade.Band one = BotTrade.band(t, v, k.item(1), 0);
            if (k.slotMax() > 1) {
                int half = k.slotMax() / 2;
                BotTrade.Band full = BotTrade.band(t, v, k.item(k.slotMax()), 0), part = BotTrade.band(t, v, k.item(half), 0);
                assertEquals(1.0, BotTrade.units(v, k.item(k.slotMax())), 1e-9);
                assertEquals(full.ceil() - Math.ceil(STAR_UNIT * (k.slotMax() - half)), part.ceil(), 1, k.id() + " half stack: the set less the recharge of the missing half");
                assertEquals(full.ceil() - Math.ceil(STAR_UNIT * (k.slotMax() - 1)), one.ceil(), 1, k.id() + " one star: the set less the recharge of the rest");
            } else {
                assertEquals(5.0, BotTrade.units(v, k.item(5)), 1e-9);
                assertEquals(one.ceil() * 5.0, BotTrade.band(t, v, k.item(5), 0).ceil(), 5, k.id() + " per piece");
            }
        }
    }

    @Test
    void restartReloadsTheLedger() {
        Kind k = EQUIP;
        List<BotLedger.Row> disk = new ArrayList<>();
        BotLedger.Source mem = new BotLedger.Source() {
            public long now() {
                return BotClock.now();
            }

            public long[] limits(int id) {
                return BotLedger.REAL.limits(id);
            }

            public List<BotLedger.Row> load() {
                return List.copyOf(disk);
            }

            public void save(List<BotLedger.Row> rows) {
                disk.clear();
                disk.addAll(rows);
            }
        };
        BotLedger.src = mem;
        long base = fair(k);
        for (int i = 0; i < 8; i++) {
            BotPrices.close(k.item(1), 1, fair(k), 100 + i, "trade");
            BotLedger.tick();
        }
        long hot = fair(k);
        assertTrue(hot > 1.1 * base, "closes did not lift the price: " + base + " -> " + hot);
        BotLedger.flush();
        fresh();
        assertEquals(base, fair(k), "a fresh state without the table starts at the model");
        BotLedger.src = mem;
        BotLedger.load();
        assertEquals(hot, fair(k), "the table brings the learned price back");
    }

    private String trace;

    /**
     * One closed loop of the real code: sellers price by BotAsk (persona, learned multiplier, undercut, a markdown per unsold session, the NPC after BotAsk.MAX_SESSIONS),
     * buyers know what the item is worth to them (0.6 to 1.4 of value) and take the cheapest of four stalls they pass. junk: unsold sessions of his other listings of the class, per session.
     * Returns {fair at the end, lowest fair of the last day, median sale price as % of fair over the last day}; trace says how it went.
     */
    long[] loop(Kind k, double value, int lotsPerSession, int buyersPerSession, int hours, long seed, int junk) {
        BotLearn.Store was = BotLearn.store;
        BotLearn.store = new BotLearn.Store() {
            public Map<Integer, Map<String, BotLearn.Row>> load() {
                return Map.of();
            }

            public void save(int botId, Map<String, BotLearn.Row> rows) {
            }
        };
        try (MockedStatic<tools.DatabaseConnection> db = BotPlanTest.noRows();
             MockedStatic<BotValue> bv = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS)) {
            bv.when(() -> BotValue.rare(any())).thenReturn(false); // a common drop: unsold too long, the NPC takes it
            Random rng = new Random(seed);
            Item item = k.item(1);
            Map<Integer, Long> asks = new java.util.LinkedHashMap<>();
            List<Double> ratio = new java.util.ArrayList<>();
            StringBuilder log = new StringBuilder();
            int buyer = 1_000_000, ticks = hours * 6;
            long low = Long.MAX_VALUE;
            for (int tick = 0; tick < ticks; tick++) {
                long fair = fair(k);
                if (tick % 72 == 0) {
                    log.append(' ').append(tick / 6).append("h=").append(Math.round(100 * fair / value)).append('%');
                }
                low = tick >= ticks - 144 ? Math.min(low, fair) : low;
                for (int n = 0; n < lotsPerSession; n++) {
                    asks.putIfAbsent(rng.nextInt(N), 0L); // a seller holds one copy at a time
                }
                for (java.util.Iterator<Map.Entry<Integer, Long>> it = asks.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<Integer, Long> e = it.next();
                    int s = e.getKey();
                    List<BotAsk.Line> l = BotAsk.plan(s, List.of(item), BotTrade.trader(s), values(), 0, false, new Random(s * 31L + tick), env(), BotClock.now());
                    if (l.isEmpty()) { // unsold too long: the NPC has it
                        it.remove();
                        continue;
                    }
                    e.setValue(l.get(0).ask());
                    BotPrices.seen(s, k.id());
                    for (int j = 0; j < junk; j++) {
                        BotLearn.unsold(s, BotPlan.cat(k.id()));
                    }
                }
                List<Integer> open = new java.util.ArrayList<>(asks.keySet());
                for (int s : open) { // now and then a seller sees a neighbour's stall: he undercuts what he saw
                    int o = open.get(rng.nextInt(open.size()));
                    if (rng.nextInt(3) == 0 && o != s) {
                        BotAsk.seen(s, item, asks.get(o), env());
                    }
                }
                for (int b = 0; b < buyersPerSession && !asks.isEmpty(); b++) {
                    double worth = value * (0.6 + 0.8 * rng.nextDouble());
                    List<Integer> stalls = new java.util.ArrayList<>(asks.keySet());
                    int best = stalls.get(rng.nextInt(stalls.size()));
                    for (int j = 1; j < 4; j++) {
                        int s = stalls.get(rng.nextInt(stalls.size()));
                        best = asks.get(s) < asks.get(best) ? s : best;
                    }
                    long ask = asks.get(best);
                    if (ask > worth && 2 * worth >= ask) { // he wanted it, not at that price
                        BotPrices.dear(best, k.id(), ask, fair);
                    }
                    if (ask <= worth) {
                        do {
                            buyer++;
                        } while (BotMerchant.is(buyer));
                        BotPrices.close(item, 1, ask, buyer, "stall");
                        BotAsk.sold(best, k.id());
                        asks.remove(best);
                        if (tick >= ticks - 144) {
                            ratio.add(ask / (double) fair);
                        }
                    }
                }
                hours(1 / 6.0);
            }
            ratio.sort(null);
            long[] out = {fair(k), low, ratio.isEmpty() ? 0 : Math.round(100 * ratio.get(ratio.size() / 2))};
            trace = lotsPerSession + " lots and " + buyersPerSession + " buyers a session, seed " + seed + ", fair as % of what buyers pay:" + log + " end=" + Math.round(100 * out[0] / value)
                    + "%, last day: low " + Math.round(100 * out[1] / value) + "%, median sale " + out[2] + "% of fair over " + ratio.size() + " sales";
            return out;
        } finally {
            BotLearn.store = was;
        }
    }

    /** owner (2027-01-01): the price follows what buyers pay and sales go near it, though the rest of what a seller lists sits unsold. With the learned multiplier down to 0.9^7 the same loop sold at 72% of the price. */
    @Test
    void aWantedItemSettlesAtWhatBuyersPayAndSellsNearThePrice() {
        for (long seed = 1; seed <= 3; seed++) {
            for (double start : new double[]{0.5, 3}) { // the market starts at twice, then at a third of what buyers pay
                fresh();
                double value = start * fair(EQUIP);
                long[] r = loop(EQUIP, value, 3, 6, 72, seed, 3);
                assertTrue(r[0] >= 0.7 * value && r[0] <= 1.4 * value && r[1] >= 0.7 * value, trace);
                assertTrue(r[2] >= 85, trace);
            }
        }
    }

    /** More dropped than anyone wants: it ends at what the NPC pays, whatever the few buyers would give. */
    @Test
    void aGlutEndsAtTheNpcFloor() {
        long[] r = loop(EQUIP, 0.5 * fair(EQUIP), 6, 1, 96, 1, 3);
        assertTrue(r[0] <= 2 * lowest(EQUIP), trace);
    }

    static int poisson(Random rng, double mean) {
        double l = Math.exp(-mean), p = 1;
        int n = 0;
        do {
            n++;
            p *= rng.nextDouble();
        } while (p > l);
        return n - 1;
    }

    /**
     * A thin market of the real code, as the live one is: buyers do not search, a listing waits for one who wants it to walk past. lots copies drop a session and are listed while a stall beats the NPC;
     * each listed copy meets Poisson(wanters) buyers a session; a buyer pays up to what it is worth to him (value x 0.6..1.4), never over 1.2 x the price he perceives, and one who would pay half the ask or more says it is too dear.
     * Returns, over the last day: {lowest price, highest price (% of value), % of drops listed, % of listed copies sold, % of sales at the price, median sale as % of the price}; trace says how it went.
     */
    double[] market(Kind k, double value, int lots, double wanters, int hours, long seed) {
        BotLearn.Store was = BotLearn.store;
        BotLearn.store = new BotLearn.Store() {
            public Map<Integer, Map<String, BotLearn.Row>> load() {
                return Map.of();
            }

            public void save(int botId, Map<String, BotLearn.Row> rows) {
            }
        };
        BotAsk.Env env = env();
        try (MockedStatic<tools.DatabaseConnection> db = BotPlanTest.noRows();
             MockedStatic<BotValue> bv = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS)) {
            bv.when(() -> BotValue.rare(any())).thenReturn(false);
            Random rng = new Random(seed);
            Item item = k.item(1);
            Map<Integer, Long> asks = new java.util.LinkedHashMap<>();
            List<Double> ratio = new java.util.ArrayList<>();
            StringBuilder log = new StringBuilder();
            int seller = 1, buyer = 1_000_000, ticks = hours * 6, sold = 0, gone = 0, atPrice = 0, arrived = 0, skipped = 0;
            long low = Long.MAX_VALUE, high = 0;
            for (int tick = 0; tick < ticks; tick++) {
                long fair = fair(k);
                if (tick % 36 == 0) {
                    log.append(' ').append(Math.round(100 * fair / value));
                }
                boolean late = tick >= ticks - 144;
                if (late) {
                    low = Math.min(low, fair);
                    high = Math.max(high, fair);
                }
                for (int n = 0; n < lots; n++) {
                    arrived += late ? 1 : 0;
                    if (fair * BotAsk.CUT > lowest(k)) { // BotValue.beatsNpc: under that the NPC has it at once
                        asks.put(seller++, 0L);
                    } else {
                        skipped += late ? 1 : 0;
                    }
                }
                for (java.util.Iterator<Map.Entry<Integer, Long>> it = asks.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<Integer, Long> e = it.next();
                    int s = e.getKey();
                    List<BotAsk.Line> l = BotAsk.plan(s, List.of(item), BotTrade.trader(s), values(), 0, false, new Random(s * 31L + tick), env, BotClock.now());
                    if (l.isEmpty()) {
                        it.remove();
                        gone += late ? 1 : 0;
                        continue;
                    }
                    e.setValue(l.get(0).ask());
                    BotPrices.seen(s, k.id());
                }
                for (int s : new java.util.ArrayList<>(asks.keySet())) {
                    long ask = asks.get(s);
                    for (int w = poisson(rng, wanters); w > 0; w--) {
                        double worth = value * (0.6 + 0.8 * rng.nextDouble()), cap = 1.2 * fair * (0.9 + 0.2 * rng.nextDouble());
                        if (ask > Math.min(worth, cap) && 2 * Math.min(worth, cap) >= ask) { // he wanted it, not at that price
                            BotPrices.dear(s, k.id(), ask, fair);
                        }
                        if (ask <= Math.min(worth, cap)) {
                            BotPrices.close(item, 1, ask, ++buyer, "stall");
                            BotAsk.sold(s, k.id());
                            asks.remove(s);
                            if (late) {
                                sold++;
                                atPrice += ask >= BotLedger.SALE_SHARE * fair ? 1 : 0;
                                ratio.add(ask / (double) fair);
                            }
                            break;
                        }
                    }
                }
                hours(1 / 6.0);
            }
            ratio.sort(null);
            double[] out = {100.0 * low / value, 100.0 * high / value, arrived == 0 ? 0 : 100.0 * (arrived - skipped) / arrived, sold + gone == 0 ? 0 : 100.0 * sold / (sold + gone),
                    sold == 0 ? 0 : 100.0 * atPrice / sold, ratio.isEmpty() ? 0 : 100 * ratio.get(ratio.size() / 2)};
            trace = String.format("%d lots a session, %.2f buyers per listing and session, seed %d, price as %% of what buyers pay every 6h:%s | last day %.0f..%.0f%% | listed %.0f%% of drops, sold %.0f%% of listed, at the price %.0f%% of sales, median sale %.0f%% of price",
                    lots, wanters, seed, log, out[0], out[1], out[2], out[3], out[4], out[5]);
            return out;
        } finally {
            BotLearn.store = was;
        }
    }

    /**
     * owner (2027-01-01): a price is what buyers pay for it, however few walk past. It moves by what happened to the copies on sale (sold at the price, left for their price, given up on),
     * never by how long one waited. Under the rule before (any listing unsold ten minutes lowered it 10%, a sale raised it by a sixth of that) every one of these markets ended at the NPC floor within half a day.
     */
    @Test
    void aPriceSettlesAtWhatBuyersPayHoweverFewWalkPast() {
        for (long seed = 1; seed <= 2; seed++) {
            for (double wanters : new double[]{0.30, 0.16, 0.12}) {
                fresh();
                double[] r = market(EQUIP, 0.3 * fair(EQUIP), 3, wanters, 96, seed); // it starts at over three times what it is worth to them
                assertTrue(r[0] >= 50 && r[1] <= 140 && r[5] >= 60, trace);
            }
            fresh();
            double[] hot = market(EQUIP, 3 * fair(EQUIP), 3, 0.30, 96, seed); // it starts at a third of it
            assertTrue(hot[0] >= 55 && hot[1] <= 130 && hot[3] >= 90 && hot[5] >= 60, trace);
        }
    }

    /** Few buyers, each glad to pay the price: it holds, it does not melt because copies wait. Next to nobody wanting it: it ends at the NPC floor and leaves the stalls. */
    @Test
    void aThinMarketHoldsItsPriceAndWhatNobodyWantsLeavesTheStalls() {
        for (long seed = 1; seed <= 2; seed++) {
            fresh();
            long start = fair(EQUIP);
            double[] thin = market(EQUIP, 3 * start, 3, 0.12, 96, seed);
            assertTrue(thin[0] * 3 >= 50 && thin[2] == 100 && thin[5] >= 60, "never under half of where it started: " + trace);
            fresh();
            double[] dead = market(EQUIP, 3 * start, 3, 0.04, 96, seed);
            assertTrue(fair(EQUIP) <= 2 * lowest(EQUIP) && dead[2] == 0, trace);
        }
    }

    static BotTrade.Values values() {
        return new BotTrade.Values() {
            public int shopPrice(int id) {
                return BY_ID.containsKey(id) ? BY_ID.get(id).shop() : -1;
            }

            public long value(Item it, int job) {
                return BotPrices.fair(it);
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

            public int slotMax(int id) {
                return BY_ID.get(id).slotMax();
            }

            public double unitPrice(int id) {
                return BY_ID.get(id).slotMax() > 1 ? STAR_UNIT : 0;
            }
        };
    }

    static BotAsk.Env env() {
        return new BotAsk.Env() {
            public long fair(Item it) {
                return BotPrices.fair(it);
            }

            public long floor(int id) {
                return BotPrices.floor(id);
            }

            public int slotMax(int id) {
                return BY_ID.get(id).slotMax();
            }

            public double unitPrice(int id) {
                return BY_ID.get(id).slotMax() > 1 ? STAR_UNIT : 0;
            }

            public void gaveUp(int id) {
                BotLedger.gaveUp(id);
            }
        };
    }

    private static final Map<Integer, Character> BOT = new HashMap<>();

    /** A real character holding only the id: perceived() asks it a quarter million times, slow on an inline mock of Character. */
    static Character bot(int id) {
        return BOT.computeIfAbsent(id, k -> {
            Character c = Character.getDefault(Mockito.mock(client.Client.class));
            try {
                java.lang.reflect.Field f = Character.class.getDeclaredField("id");
                f.setAccessible(true);
                f.setInt(c, k);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            c.setLevel(50);
            return c;
        });
    }
}
