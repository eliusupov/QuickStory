package server.bot.shop;

import client.Character;
import client.inventory.Item;
import server.ItemInformationProvider;
import server.bot.BotEvents;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/** Stall asks: fair x trader, undercut, reprice, mistakes. */
public final class BotAsk {
    private BotAsk() {
    }

    // behaviour constants
    static final double CEIL_SPREAD = 0.1;
    static final double MARKDOWN = 0.9;         // the market's step: a quick sale's next ask is about 1 / MARKDOWN (+10%) higher (BotLearn)
    static final double CUT = 0.85;             // owner: per unsold session, a stall reopened after BotStall.REPRICE_MS with no sale
    static final int MAX_SESSIONS = 7;          // owner: unsold this many sessions (0.85^5, ~44%) and it goes to the NPC
    static final int HOLD = 2;                  // his first price stands this many sessions before the markdowns start: ten minutes with no buyer walking past is no verdict on it
    static final long QUOTED_MS = 3 * 3_600_000L; // offered in chat this long, never in a stall, nobody took it: the NPC
    static final double UNDERCUT_MIN = 0.01, UNDERCUT_MAX = 0.05;
    static final double IGNORE_BELOW = 0.6;     // a seen ask under this x fair is ignored
    static final long SEEN_MS = 3 * 3_600_000L, ENTRY_MS = 24 * 3_600_000L;
    static final long MISTAKE_EVERY_MS = 20 * 60_000; // owner: a surprise bargain about every 20 minutes (10 to 30), any Free Market room on any channel, any item
    static final java.util.concurrent.atomic.AtomicLong MISTAKE_AT = new java.util.concurrent.atomic.AtomicLong();

    /** Prices and slot size, injected so tests need no game data. */
    interface Env {
        long fair(Item it);

        long floor(int id);

        int slotMax(int id);

        default double unitPrice(int id) {
            return 0;
        }

        /** The ledger's high for the item, per piece. */
        default long high(Item it) {
            return Math.round(fair(it) * 1.2);
        }

        /** He gave up on a copy nobody bought down its whole ladder. */
        default void gaveUp(int id) {
        }
    }

    static Env real(Character c) {
        return new Env() {
            public long fair(Item it) { // owner: nobody knows a price 1:1; each seller has his own guess of the market's (BotPrices.perceived)
                return BotPrices.perceived(c, it);
            }

            public long floor(int id) {
                return BotPrices.floor(id);
            }

            public int slotMax(int id) {
                return ItemInformationProvider.getInstance().getSlotMax(c.getClient(), id);
            }

            public double unitPrice(int id) {
                return ItemInformationProvider.getInstance().getUnitPrice(id);
            }

            public long high(Item it) {
                return BotPrices.range(it).ceil();
            }

            public void gaveUp(int id) {
                BotLedger.gaveUp(id);
            }
        };
    }

    record Line(Item item, long ask, long fair, boolean mistake) {
    }

    private static final class Entry {
        long last;
        long fair; // what the copy was worth: a clearly better one starts afresh
        int sessions;
        boolean npc;
        long at, up;
    }

    /** unit: the lowest ask; rate: the lowest ask over the copy's worth, bargains left out (0 = none). */
    private record Seen(long unit, double rate, long at) {
    }

    private static final Map<Long, Entry> ASKS = new ConcurrentHashMap<>();
    private static final Map<Long, Seen> SEEN = new ConcurrentHashMap<>();

    private static long key(int charId, int itemId) {
        return ((long) charId << 32) | itemId;
    }

    /** An ask this bot saw himself at a stall he walked up to; total is the stall's price for the item. */
    public static void seen(Character c, Item item, long total) {
        seen(c.getId(), item, total, real(c));
    }

    static void seen(int charId, Item item, long total, Env env) {
        long unit = Math.round(total / scale(item, env));
        long now = server.bot.BotClock.now();
        double r = unit / (double) Math.max(1, env.fair(item)), rate = r < IGNORE_BELOW ? 0 : r;
        SEEN.merge(key(charId, item.getItemId()), new Seen(unit, rate, now), (o, n) -> now - o.at > SEEN_MS ? n
                : new Seen(Math.min(o.unit, n.unit), o.rate == 0 || n.rate > 0 && n.rate < o.rate ? n.rate : o.rate, n.unit < o.unit ? n.at : o.at));
    }

    /** The cheapest he lately saw it at another stall, as a share of what that copy was worth; 0 = he has not. */
    static double seenRate(int charId, int itemId) {
        Seen s = SEEN.get(key(charId, itemId));
        return s == null || server.bot.BotClock.now() - s.at >= SEEN_MS ? 0 : s.rate;
    }

    /** The cheapest unit price this bot saw at a stall lately; where it was is not kept. */
    static BotMarket.Seen cheapest(int charId, int itemId) {
        Seen s = SEEN.get(key(charId, itemId));
        long age = s == null ? 0 : server.bot.BotClock.now() - s.at;
        return s == null || age >= SEEN_MS ? null : new BotMarket.Seen(s.unit, 0, 0, (int) (age / 60_000));
    }

    /** A sale clears the reprice entry. */
    public static void sold(int charId, int itemId) {
        Entry e = ASKS.remove(key(charId, itemId));
        if (e != null) {
            BotLearn.sold(charId, BotPlan.cat(itemId), e.up, e.sessions);
        }
        BotMerchant.sold(charId, itemId);
    }

    /** True once an item went unsold for too long: it belongs to the NPC now, not the stall. */
    public static boolean npc(int charId, int itemId) {
        Entry e = ASKS.get(key(charId, itemId));
        return e != null && e.npc && server.bot.BotClock.now() - e.at < ENTRY_MS;
    }

    /** The same for this copy: one clearly better than the copy nobody bought is another item. */
    static boolean npc(Character c, Item it) {
        return npc(c.getId(), it.getItemId()) && !better(ASKS.get(key(c.getId(), it.getItemId())), BotPrices.perceived(c, it));
    }

    /** Listed as long as he lists anything, or given up on, and nobody bought it. */
    static boolean stale(int charId, int itemId) {
        Entry e = ASKS.get(key(charId, itemId));
        return e != null && (e.npc || e.sessions >= MAX_SESSIONS) && server.bot.BotClock.now() - e.at < ENTRY_MS;
    }

    private static final double BETTER_COPY = 1.25;

    private static boolean better(Entry e, long fair) {
        return e != null && fair > BETTER_COPY * e.fair;
    }

    /** owner: worth a stall on its own and at least twice what an NPC pays: it is never thrown to one. */
    static boolean prized(long worth, long npc) {
        return worth >= BotTrade.OPEN_MIN && npc < BotValue.NPC_SHARE * worth;
    }

    private static boolean stackPriced(int id) {
        return id / 10000 == 207 || id / 10000 == 233;
    }

    /** Stars and bullets are priced per full stack (BotWorth.share), the rest per piece. */
    private static double scale(Item it, Env env) {
        int id = it.getItemId();
        return stackPriced(id) ? BotWorth.share(env.fair(it), id, it.getQuantity(), env.slotMax(id), env.unitPrice(id)) : Math.max(1, it.getQuantity());
    }


    /** His stall's prices: short of his potion money he asks half of what he takes off in chat (BotEcon.quickCut) less than usual; saving for an item is no hurry. */
    public static List<BotTrade.Priced> stall(Character c, List<Item> keep, BotTrade.Values v, Random rng) {
        return list(c, keep, v, rng, BotMerchant.is(c.getId()) ? 0 : BotEcon.quickCut(BotValue.shortOfMesos(c), false, c.getId()) / 2);
    }

    /** What he asks for each in chat, an advert or a deal: his stall's price when it stands in one, else the price he would open at. Naming a price marks nothing down and lists nothing. */
    static List<BotTrade.Priced> quote(Character c, List<Item> keep, BotTrade.Values v, Random rng) {
        List<BotTrade.Priced> out = new ArrayList<>();
        for (Line l : plan(c.getId(), keep, BotTrade.trader(c.getId()), v, c.getJob().getId(), false, rng, real(c), server.bot.BotClock.now(), true)) {
            out.add(new BotTrade.Priced(l.item(), l.ask()));
        }
        return out;
    }

    private static List<BotTrade.Priced> list(Character c, List<Item> keep, BotTrade.Values v, Random rng, double cut) {
        List<BotTrade.Priced> out = new ArrayList<>();
        boolean fm = constants.game.GameConstants.isFreeMarketRoom(c.getMapId());
        for (Line l : plan(c.getId(), keep, BotTrade.trader(c.getId()), v, c.getJob().getId(), fm, rng, real(c), server.bot.BotClock.now())) {
            int id = l.item().getItemId();
            long ask = cut <= 0 || l.mistake() ? l.ask() : BotEcon.quickAsk(l.ask(), cut, Math.round(BotPrices.floor(id) * BotPlan.units(c, id, Math.max(1, l.item().getQuantity()))));
            out.add(new BotTrade.Priced(l.item(), ask));
            BotEvents.emit(c, BotEvents.Kind.SHOP_LIST, id, l.item().getQuantity(),
                    (int) Math.min(ask, Integer.MAX_VALUE), (int) Math.min(l.fair(), Integer.MAX_VALUE), l.mistake() ? "mistake" : "");
        }
        return out;
    }

    /** A stall opened or reopened: what sat unsold walks down its ladder. */
    static List<Line> plan(int charId, List<Item> keep, BotTrade.Trader t, BotTrade.Values v, int job, boolean fmRoom,
                           Random rng, Env env, long now) {
        return plan(charId, keep, t, v, job, fmRoom, rng, env, now, false);
    }

    /** quote: he only names his prices (chat, adverts, deals): no markdown, no unsold session, no mistake. Before, every advert and chat offer cut each price 15% and handed the item to the NPC after seven. */
    static List<Line> plan(int charId, List<Item> keep, BotTrade.Trader t, BotTrade.Values v, int job, boolean fmRoom,
                           Random rng, Env env, long now, boolean quote) {
        List<Line> out = new ArrayList<>();
        boolean mistaken = false;
        Map<Integer, long[]> priced = new HashMap<>(); // item id -> {ask, fair} of the first copy listed in this call
        for (Item it : keep) {
            int id = it.getItemId();
            double scale = scale(it, env);
            long unitFair = env.fair(it) > 0 ? env.fair(it) : Math.max(1, v.value(it, job));
            long fair = Math.round(unitFair * scale);
            long shop = BotWorth.overStore(it) ? -1 : v.shopPrice(id);
            long ceil = shop > 0 ? Math.max(1, Math.round((shop - 1) * scale)) : Long.MAX_VALUE;
            long floor = Math.min(Math.max(1, Math.round(env.floor(id) * scale)), ceil);
            long cost = Math.min(ceil, Math.round(BotMerchant.floor(charId, id) * scale));
            long ask;
            long[] twin = priced.get(id);
            if (twin != null) { // owner: a second copy is not a stale listing; it costs what the first does, more or less by its worth
                ask = Math.max(Math.max(floor, cost), Math.min(ceil, BotTrade.roundDown(Math.round(twin[0] * (fair / (double) Math.max(1, twin[1]))))));
                out.add(new Line(it, ask, fair, false));
                continue;
            }
            Entry e = ASKS.get(key(charId, id));
            if (e != null && (now - e.at > ENTRY_MS || better(e, unitFair) || !quote && e.sessions == 0 && !e.npc)) { // only quoted so far: the stall prices it by today's market
                ASKS.remove(key(charId, id));
                e = null;
            }
            if (e != null && quote) {
                if (!e.npc && e.sessions == 0 && now - e.at > QUOTED_MS && !prized(e.last, floor) && !BotValue.rare(it)) {
                    e.npc = true;
                }
                if (e.npc) {
                    continue;
                }
                ask = e.last;
            } else if (e != null) {
                boolean held = e.sessions >= MAX_SESSIONS && prized(e.last, floor); // it keeps its last price until the entry ends, then starts over
                if (!e.npc && !held) {
                    BotLearn.unsold(charId, BotPlan.cat(id));
                }
                ask = held || e.sessions < HOLD ? e.last : Math.max(cost, BotTrade.roundDown(Math.round(e.last * CUT)));
                boolean over = e.sessions >= MAX_SESSIONS || ask < floor;
                if (!e.npc && over && e.last <= fair) { // the ladder ended and nobody bought it at or under its worth: the market hears it
                    env.gaveUp(id);
                }
                if (!held && (e.npc || over) && !BotValue.rare(it)) {
                    e.npc = true;
                    continue;
                }
                ask = Math.max(ask, floor); // a rare one is never handed to an NPC: it waits at the floor
                e.sessions += held ? 0 : 1;
                e.last = ask;
            } else {
                boolean scarce = BotPrices.wanted(id) > 0 && !BotPrices.othersList(id, charId); // owner: wanted and nobody else sells it: it starts high, markdowns find the price
                long base = scarce ? Math.max(Math.round(fair * factor(t, rng)), Math.round(env.high(it) * scale)) : Math.round(fair * factor(t, rng));
                ask = BotLearn.ask(charId, BotPlan.cat(id), base, Math.round(env.high(it) * scale), floor); // persona x what he learned: never under 0.75 x BotLearn.LO of its worth
                Seen s = SEEN.get(key(charId, id));
                if (s != null && now - s.at < SEEN_MS) {
                    long theirs = Math.round(s.unit * scale);
                    if (theirs < ask && theirs >= IGNORE_BELOW * fair) {
                        ask = Math.round(theirs * (1 - UNDERCUT_MIN - rng.nextDouble() * (UNDERCUT_MAX - UNDERCUT_MIN)));
                    }
                }
                ask = BotTrade.roundDown(ask);
                if (ask > ceil) { // owner: under the store's price in a range, not all at it
                    ask = BotTrade.roundDown(Math.round(ceil * (1 - CEIL_SPREAD * rng.nextDouble())));
                }
                long least = Math.max(floor, cost);
                if (ask <= least) { // owner: not every stall on the same price at the bottom either
                    ask = BotTrade.roundDown(Math.round(least * (1 + CEIL_SPREAD * rng.nextDouble())));
                }
                ask = Math.max(least, Math.min(ceil, ask));
                Entry n = new Entry();
                n.last = ask;
                n.fair = unitFair;
                n.sessions = quote ? 0 : 1;
                n.at = now;
                n.up = server.bot.BotUptime.now();
                ASKS.put(key(charId, id), n);
            }
            priced.put(id, new long[]{ask, fair});
            boolean mistake = false;
            long due = MISTAKE_AT.get();
            if (!quote && !mistaken && BotPrices.least(id) == 0 && fmRoom && ask > 1 && !worked(it) && now >= due && MISTAKE_AT.compareAndSet(due, now + MISTAKE_EVERY_MS / 2 + (long) (rng.nextDouble() * MISTAKE_EVERY_MS))) {
                mistake = mistaken = true;
                ask = Math.max(1, Math.round(rng.nextDouble() < 0.75 ? ask * (0.20 + rng.nextDouble() * 0.05) : ask / 10.0));
            }
            out.add(new Line(it, ask, fair, mistake));
        }
        return out;
    }

    private static double factor(BotTrade.Trader t, Random rng) {
        double lo = switch (t) {
            case GENEROUS -> 0.75; // owner: one who wants a quick sale prices it low, like a player
            case FAIR -> 0.95;
            case GREEDY -> 1.1;
        };
        double hi = switch (t) {
            case GENEROUS -> 0.95;
            case FAIR -> 1.1;
            case GREEDY -> 1.3;
        };
        return lo + rng.nextDouble() * (hi - lo);
    }

    /** Owner: never a bargain on a godly or scrolled equip, the bot worked for it; one merely above average can be. */
    static boolean worked(Item it) {
        BotWorth.Tier t = BotWorth.traits(it).tier();
        return t == BotWorth.Tier.GODLY || t == BotWorth.Tier.SCROLLED;
    }

    public static void reset() {
        MISTAKE_AT.set(Long.MAX_VALUE);
        ASKS.clear();
        SEEN.clear();
        BotMerchant.reset();
        BotLearn.reset();
    }
}
