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
    static final int MAX_SESSIONS = 7;          // owner: unsold this many sessions (0.85^6, ~40%) and it goes to the NPC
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

        };
    }

    record Line(Item item, long ask, long fair, boolean mistake) {
    }

    private static final class Entry {
        long last;
        int sessions;
        boolean npc;
        long at, up;
    }

    private record Seen(long unit, long at) {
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
        SEEN.merge(key(charId, item.getItemId()), new Seen(unit, now),
                (o, n) -> now - o.at > SEEN_MS || n.unit < o.unit ? n : o);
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

    private static boolean stackPriced(int id) {
        return id / 10000 == 207 || id / 10000 == 233;
    }

    /** Stars and bullets are priced per full stack (BotWorth.share), the rest per piece. */
    private static double scale(Item it, Env env) {
        int id = it.getItemId();
        return stackPriced(id) ? BotWorth.share(env.fair(it), id, it.getQuantity(), env.slotMax(id), env.unitPrice(id)) : Math.max(1, it.getQuantity());
    }


    public static List<BotTrade.Priced> list(Character c, List<Item> keep, BotTrade.Values v, Random rng) {
        List<BotTrade.Priced> out = new ArrayList<>();
        boolean fm = constants.game.GameConstants.isFreeMarketRoom(c.getMapId());
        for (Line l : plan(c.getId(), keep, BotTrade.trader(c.getId()), v, c.getJob().getId(), fm, rng, real(c), server.bot.BotClock.now())) {
            out.add(new BotTrade.Priced(l.item(), l.ask()));
            BotEvents.emit(c, BotEvents.Kind.SHOP_LIST, l.item().getItemId(), l.item().getQuantity(),
                    (int) Math.min(l.ask(), Integer.MAX_VALUE), (int) Math.min(l.fair(), Integer.MAX_VALUE), l.mistake() ? "mistake" : "");
        }
        return out;
    }

    static List<Line> plan(int charId, List<Item> keep, BotTrade.Trader t, BotTrade.Values v, int job, boolean fmRoom,
                           Random rng, Env env, long now) {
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
            if (e != null && now - e.at > ENTRY_MS) {
                ASKS.remove(key(charId, id));
                e = null;
            }
            if (e != null) {
                if (!e.npc) {
                    BotLearn.unsold(charId, BotPlan.cat(id));
                }
                ask = Math.max(cost, BotTrade.roundDown(Math.round(e.last * CUT)));
                if ((e.npc || e.sessions >= MAX_SESSIONS || ask < floor) && !BotValue.rare(it)) {
                    e.npc = true;
                    continue;
                }
                ask = Math.max(ask, floor); // a rare one is never handed to an NPC: it waits at the floor
                e.sessions++;
                e.last = ask;
            } else {
                boolean scarce = BotPrices.wanted(id) > 0 && !BotPrices.othersList(id, charId); // owner: wanted and nobody else sells it: it starts high, markdowns find the price
                long base = scarce ? Math.max(Math.round(fair * factor(t, rng)), Math.round(env.high(it) * scale)) : Math.round(fair * factor(t, rng));
                ask = Math.max(BotLearn.ask(charId, BotPlan.cat(id), base, Math.round(env.high(it) * scale), floor), Math.round(fair * BotLearn.LO)); // the persona spread rides above the learned floor, never under it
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
                n.sessions = 1;
                n.at = now;
                n.up = server.bot.BotUptime.now();
                ASKS.put(key(charId, id), n);
            }
            priced.put(id, new long[]{ask, fair});
            boolean mistake = false;
            long due = MISTAKE_AT.get();
            if (!mistaken && BotPrices.least(id) == 0 && fmRoom && ask > 1 && !worked(it) && now >= due && MISTAKE_AT.compareAndSet(due, now + MISTAKE_EVERY_MS / 2 + (long) (rng.nextDouble() * MISTAKE_EVERY_MS))) {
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

    static void reset() {
        MISTAKE_AT.set(Long.MAX_VALUE);
        ASKS.clear();
        SEEN.clear();
        BotMerchant.reset();
        BotLearn.reset();
    }
}
