package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.id.ItemId;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import server.Shop;
import server.Trade;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.fight.BotAmmo;
import server.bot.life.BotLife;
import server.life.Monster;
import server.maps.PlayerShopItem;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A bot's budget and ranked wants. */
public final class BotPlan {
    public enum Kind { SKIP, USE, FLIP }

    public record Verdict(Kind kind, long limit) {
        public static final Verdict SKIP = new Verdict(Kind.SKIP, 0);
    }

    // behaviour, not game data
    static final long REBUILD_MS = 600_000;
    /** A saving target costs at most this many times what he can spend. */
    static final int TARGET_X = 10;
    static final double OPEN = 0.8;
    static final double LO = 0.8;
    static final double HI = 1.2;
    /** A price at or under this share of fair is a deal: it may use all of spendable. */
    static final double DEAL = 0.7;
    /** Most he pays for an equip an NPC sells: this share of the NPC price. */
    static final double SHOP_CAP = 0.95;
    /** Most he pays over fair for an upgrade no store sells, tired of looking: keen, never a scam's price. */
    static final double NEED_MAX = 1.5;
    /** Share of his money he is happy to keep in a piece he wears, because he can sell it again. */
    static final double PARKED = 0.25;
    static final double POTION_CAP = 0.85;
    static final double FLIP_BUY = 0.6;
    static final double FLIP_SHARE = 0.25;

    /** How a reseller buys: items held at most, how often he spots a bargain, his limit as a share of what he perceives. */
    record Flip(int max, double seen, double buy) {
    }

    static final long NO_BUYBACK_MS = 24 * 3_600_000L;

    /** A want, what he would pay for it, its gain per meso, how he gets it; stars rank first. */
    record Ranked(BotMarket.Want want, long price, double gainPerMeso, boolean star, BotGoal.Source source) {
        Ranked(BotMarket.Want want, long price, double gainPerMeso, boolean star) {
            this(want, price, gainPerMeso, star, BotGoal.Source.MARKET);
        }
    }

    private record Cached(long at, int level, long mesos, List<Ranked> ranked, long starPoint) {
    }

    /** A new level or a windfall (his mesos doubled) ends the plan before its time. */
    static boolean outdated(long at, int level, long mesos, long now, int levelNow, long mesosNow) {
        return now - at > REBUILD_MS || levelNow != level || mesosNow >= 2 * Math.max(1, mesos);
    }

    /** The plan built from one ranked list at one purse and reserve: the same inputs build the same plan. */
    private record Memo(Cached cached, long meso, long reserve, BotPlan plan) {
    }

    private static final Map<Integer, Memo> MEMO = new ConcurrentHashMap<>();
    private static final Map<Integer, Cached> PLANS = new ConcurrentHashMap<>();
    private static final Map<Integer, Set<Integer>> FLIPS = new ConcurrentHashMap<>();
    private static final Map<Long, Long> SOLD = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> ACCOUNTS = new ConcurrentHashMap<>();

    private final long spendable;
    private final long allowance;
    private final Ranked target;
    private final List<BotMarket.Want> wants;
    private final List<Integer> npc;

    BotPlan(long mesos, long reserve, List<Ranked> ranked) {
        this(mesos, reserve, ranked, TARGET_X);
    }

    BotPlan(long mesos, long reserve, List<Ranked> ranked, long targetX) {
        spendable = Math.max(0, mesos - reserve);
        List<Ranked> sorted = new ArrayList<>(ranked);
        sorted.sort(Comparator.comparing((Ranked r) -> !r.star()).thenComparing(Ranked::gainPerMeso, Comparator.reverseOrder()));
        target = sorted.stream().filter(r -> r.source() != BotGoal.Source.DROP && r.price() > spendable && r.price() <= targetX * spendable).findFirst().orElse(null);
        allowance = target != null ? spendable / 2 : spendable;
        List<BotMarket.Want> out = new ArrayList<>();
        List<Integer> shop = new ArrayList<>();
        for (Ranked r : sorted) {
            long limit = Math.min(r.want().limit(), spendable);
            BotMarket.Want w = new BotMarket.Want(r.want().target(), r.want().qty(), Math.round(OPEN * limit), limit);
            if (r.source() == BotGoal.Source.NPC) { // an NPC sells it: he buys it there, he does not ask players for it
                if (r.price() <= spendable) {
                    shop.addAll(r.want().target().ids());
                }
            } else if (r.price() <= spendable || r == target || r.source() == BotGoal.Source.DROP) {
                out.add(w);
            }
        }
        wants = out;
        npc = shop;
    }

    public static BotPlan of(Character bot) {
        Cached c = PLANS.get(bot.getId());
        long now = BotClock.now();
        boolean rebuilt = c == null || outdated(c.at(), c.level(), c.mesos(), now, bot.getLevel(), bot.getMeso());
        if (rebuilt) {
            long point = BotShopData.weaponId(bot) / 10000 == 147 ? Math.round(BotGear.attackPoint(bot, mobs(bot), Math.max(0, bot.getMeso() - reserve(bot))) / BotAmmo.sets(bot.getId())) : 0;
            c = new Cached(now, bot.getLevel(), bot.getMeso(), build(bot, point), point);
            PLANS.put(bot.getId(), c);
        }
        long meso = bot.getMeso(), reserve = reserve(bot);
        Memo m = MEMO.get(bot.getId());
        if (!rebuilt && m != null && m.cached() == c && m.meso() == meso && m.reserve() == reserve) {
            return m.plan();
        }
        BotPlan plan = new BotPlan(meso, reserve, c.ranked(), BotGear.targetX(bot.getId()));
        MEMO.put(bot.getId(), new Memo(c, meso, reserve, plan));
        if (rebuilt) {
            Set<Integer> ids = new HashSet<>();
            plan.wants().forEach(w -> ids.addAll(w.target().ids())); // demand is what he can pay: wanting what he cannot afford does not lift a price
            BotPrices.want(bot.getId(), ids);
        }
        return plan;
    }

    /** What one more attack on one of his sets of stars is worth to him: he throws each set an equal part of the time. */
    static long starPoint(Character bot) {
        of(bot);
        Cached c = PLANS.get(bot.getId());
        return c == null ? 0 : c.starPoint();
    }

    /** The plan is rebuilt at the next look. */
    static void stale(int charId) {
        PLANS.remove(charId);
        MEMO.remove(charId);
    }

    public long spendable() {
        return spendable;
    }

    public long allowance() {
        return allowance;
    }

    /** What he can spend now without building a plan: the last plan's allowance, else his mesos over the reserve. */
    static long allowanceNow(Character bot) {
        Memo m = MEMO.get(bot.getId());
        return m != null ? m.plan().allowance() : Math.max(0, bot.getMeso() - reserve(bot));
    }

    /** He is saving for an item he cannot pay yet: mesos come first. */
    public boolean saving() {
        return target != null;
    }

    /** What he asks players for: affordable or farmed or saved-for, best gain per meso first; never what an NPC sells at or under the market's price. */
    public List<BotMarket.Want> wants() {
        return wants;
    }

    /** Item ids an NPC sells that he can pay now: bought there. */
    public List<Integer> npcBuys() {
        return npc;
    }

    /** What the next restock needs: ten minutes of his own burn of his best HP and MP potion (what BotShop buys first), plus one ammo refill. The rest of his mesos is his to spend. */
    public static long reserve(Character c) {
        long r = BotBudget.held(c.getId());
        Shop s = BotShopData.townShop(c);
        Bot b = BotRoster.BOTS.get(c.getId());
        for (BotShopData.Kind k : s == null ? new BotShopData.Kind[0] : new BotShopData.Kind[]{BotShopData.Kind.HP, BotShopData.Kind.MP}) {
            BotShopData.Option o = BotShopData.best(c, s, k);
            int held = b == null ? BotShop.LOW : k == BotShopData.Kind.HP ? b.shopper.reserve() : b.shopper.mpReserve();
            r += o == null ? 0 : (long) o.price() * 2 * held;
        }
        int group = BotSupply.ammoGroup(c);
        for (Item it : group > 0 ? BotShopData.useItems(c) : new Item[0]) {
            int shop = it.getItemId() / 1000 == group ? BotValue.shopPrice(it.getItemId()) : -1;
            if (shop > 0) {
                r += ItemConstants.isRechargeable(it.getItemId()) ? shop : (long) shop * slotMax(c, it.getItemId());
                break;
            }
        }
        return r;
    }

    /** A listing he wants at its price, and what the most he would pay leaves over. */
    public record Buy(PlayerShopItem it, long price, long surplus) {
    }

    /** What he wants of a stall's listings, the biggest surplus first. tired: 0 fresh in the market .. 1 he has looked a whole round and just wants it. */
    public static List<Buy> read(Character bot, List<PlayerShopItem> stock, int sellerId, double tired) {
        List<Buy> want = new ArrayList<>();
        Map<PlayerShopItem, Integer> wear = new java.util.IdentityHashMap<>();
        for (PlayerShopItem it : stock) {
            if (!it.isExist() || it.getBundles() <= 0) {
                continue;
            }
            Item item = it.getItem();
            Verdict v = judge(bot, item, Math.max(1, item.getQuantity()), it.getPrice(), sellerId, tired);
            if (v.kind() != Kind.SKIP && it.getPrice() <= v.limit()) {
                want.add(new Buy(it, it.getPrice(), v.limit() - it.getPrice()));
                if (v.kind() == Kind.USE && item instanceof Equip e && BotGear.gain(bot, mobs(bot), e) > 0) {
                    wear.put(it, BotGear.slotOf(item.getItemId()));
                }
            } else {
                tooDear(bot, it, sellerId, tired);
            }
        }
        want.sort(Comparator.comparingLong(Buy::surplus).reversed());
        Set<Integer> slots = new HashSet<>();
        want.removeIf(b -> wear.getOrDefault(b.it(), 0) != 0 && wear.get(b.it()) != BotGear.RING_SLOTS[0] && !slots.add(wear.get(b.it()))); // two gloves on one stall: he takes the better buy, not both
        return want;
    }

    /**
     * The market hears a listing at or under its worth that he left for its price: he would use it today and it is worth at least half the ask to him, or he cannot pay it.
     * Gear for later, a whim and a flip are bargain hunting, not demand.
     */
    private static void tooDear(Character bot, PlayerShopItem it, int sellerId, double tired) {
        Item item = it.getItem();
        int id = item.getItemId(), qty = Math.max(1, item.getQuantity());
        long ask = it.getPrice(), worth = Math.round(BotPrices.fair(item) * units(bot, id, qty));
        if (ask <= 0 || ask > worth || !BotItems.exists(id) || !tradeable(item) || sameAccount(bot, sellerId) || bot.getInventory(ItemConstants.getInventoryType(id)).getNumFreeSlot() == 0) {
            return;
        }
        Long sold = SOLD.get(key(bot.getId(), id));
        if (sold != null && BotClock.now() - sold < NO_BUYBACK_MS) {
            return;
        }
        BotPlan plan = of(bot);
        long seen = Math.round(BotPrices.perceived(bot, item) * units(bot, id, qty));
        long pays = Math.min(plan.spendable, Math.min(useLimit(bot, item, qty, ask, seen, plan, tired, false), elsewhere(bot, item, seen, ask, tired)));
        if (pays < ask && 2 * pays >= ask) {
            BotPrices.dear(sellerId, id, ask, worth);
        }
    }

    public enum Why { OK, NO_USE, CANT_AFFORD, NO_SLOT, SOLD_IT }

    /** why OK: he has a use for it and limit is the most he pays (0 when no price in the probe range passes). */
    public record Cap(Why why, long limit) {
    }

    // Owner rule: a player stretches ~10% over his value for what he wants, so he buys it; an offer is only for an ask really above it, and a real opening, never a few-percent shave.
    public static final double STRETCH = 1.10;

    /** He buys at the ask: he can pay it and it is no more than STRETCH over his limit. */
    public static boolean stretches(Cap cap, long ask, long spendable) {
        return cap.why() == Why.OK && cap.limit() > 0 && cap.limit() < ask && ask <= STRETCH * cap.limit() && ask <= spendable;
    }

    /** His offer on an ask he will not stretch to: the walker's opening from his limit (what a want opens with), within his purse; 0 = none, he would pay under half. */
    public static long opening(Character bot, long ask, long limit) {
        return limit * 2 >= ask ? Math.min(BotTrade.roundDown(Math.round(OPEN * limit)), of(bot).spendable()) : 0;
    }

    static final double OFFER_LO = 0.85, OFFER_HI = 0.97, OFFER_FLOOR = 0.75;

    /** owner: his offer on a listing above his limit is near what it is worth to him (OFFER_LO-OFFER_HI of it), and only when he wants it that much (no lowball under OFFER_FLOOR of its worth) and has the mesos; never under what an NPC pays, nor on an ask over twice its worth. 0 = no offer. */
    public static long opening(Character bot, Item item, long ask, long limit) {
        int qty = Math.max(1, item.getQuantity());
        long worth = Math.round(BotPrices.fair(item) * units(bot, item.getItemId(), qty));
        long open = BotTrade.roundDown(Math.round(Math.min(worth, limit) * (OFFER_LO + server.bot.Bot.rng().nextDouble() * (OFFER_HI - OFFER_LO)))); // near what it is worth to him: a future piece is worth less
        long npc = server.ItemInformationProvider.getInstance().getPrice(item.getItemId(), qty);
        return ask <= 2 * worth && open < ask && open >= OFFER_FLOOR * worth && open <= of(bot).spendable() && open >= npc ? open : 0;
    }

    /** What the listing goes for in his eyes: fair times its units. */
    public static long worth(Character bot, Item item) {
        long fair = BotPrices.fair(item);
        if (fair <= BotPrices.floor(item.getItemId()) && BotPrices.least(item.getItemId()) == 0) {
            return 0; // the market knows no price past what an NPC pays: no "id do 1 max"
        }
        return Math.round(fair * units(bot, item.getItemId(), Math.max(1, item.getQuantity())));
    }

    /** owner: a real player's shop learns its price range. An ask past STRETCH of its worth that he made no offer on: one line naming the item (its game name, null = no line) and what it goes for; else null. */
    public static String dearLine(String name, long ask, long worth, int pick) {
        if (name == null || name.isBlank() || worth <= 0 || ask <= STRETCH * worth) {
            return null;
        }
        String a = BotTradeChat.fmt(ask), w = BotTradeChat.fmt(BotTrade.roundDown(worth));
        return switch (Math.floorMod(pick, 3)) {
            case 0 -> name + " for " + a + "? id do " + w + " max";
            case 1 -> name + " is way too much, goes for like " + w;
            default -> a + " for " + name + " is a lot, i see it around " + w;
        };
    }

    /** The most he would pay for a listing, or why none. judge has no verdict above his limit, so a listing he does not take at its price is read at 95% down to 77% of it (what the price gates let through). */
    public static Cap limit(Character bot, Item item, int qty, long price, int sellerId, double tired) {
        if (price <= 0) {
            return new Cap(Why.NO_USE, 0);
        }
        long step = Math.max(1, price / 20);
        for (long p = price; p * 13 >= price * 10; p = p == price ? price * 95 / 100 : p - step) {
            Verdict v = judge(bot, item, qty, p, sellerId, tired);
            if (v.kind() != Kind.SKIP && p <= v.limit()) {
                return new Cap(Why.OK, Math.min(p == price || v.limit() < price ? v.limit() : p, elsewhere(bot, item, Math.round(BotPrices.perceived(bot, item) * units(bot, item.getItemId(), qty)), price, tired))); // a gate that binds under the price caps him at the probe that passed
            }
        }
        if (item == null || bot.getInventory(ItemConstants.getInventoryType(item.getItemId())).getNumFreeSlot() == 0) {
            return new Cap(Why.NO_SLOT, 0);
        }
        Long sold = SOLD.get(key(bot.getId(), item.getItemId()));
        if (sold != null && BotClock.now() - sold < NO_BUYBACK_MS) {
            return new Cap(Why.SOLD_IT, 0);
        }
        boolean broke = price > of(bot).spendable();
        Verdict use = broke ? judge(bot, item, qty, 1, sellerId, tired, false) : judge(bot, item, qty, 1, sellerId, tired);
        if (use.kind() == Kind.SKIP) {
            return new Cap(Why.NO_USE, 0);
        }
        return broke ? new Cap(Why.CANT_AFFORD, 0) : new Cap(Why.OK, Math.min(use.limit(), elsewhere(bot, item, Math.round(BotPrices.perceived(bot, item) * units(bot, item.getItemId(), qty)), price, tired)));
    }

    /** A player offering it in a trade: he cannot shop around from there, so he pays what a tired shopper would. */
    public static Verdict judge(Character bot, Item item, int qty, long price, int sellerId) {
        return judge(bot, item, qty, price, sellerId, 1);
    }

    /** price is the total for qty. */
    public static Verdict judge(Character bot, Item item, int qty, long price, int sellerId, double tired) {
        return judge(bot, item, qty, price, sellerId, tired, true);
    }

    /** afford false: what he would use at this price whatever he can spend. */
    private static Verdict judge(Character bot, Item item, int qty, long price, int sellerId, double tired, boolean afford) {
        if (item == null || !BotItems.exists(item.getItemId()) || qty <= 0 || price <= 0 || !tradeable(item) || sameAccount(bot, sellerId)
                || bot.getInventory(ItemConstants.getInventoryType(item.getItemId())).getNumFreeSlot() == 0) { // ponytail: a free slot, stacking ignored
            return Verdict.SKIP;
        }
        int id = item.getItemId();
        long set = server.bot.life.BotSet.limit(bot, item, qty);
        if (set > 0) {
            return new Verdict(Kind.USE, set);
        }
        Long sold = SOLD.get(key(bot.getId(), id));
        BotPlan plan = of(bot);
        if (sold != null && BotClock.now() - sold < NO_BUYBACK_MS || afford && price > plan.spendable) {
            return Verdict.SKIP;
        }
        double units = units(bot, id, qty);
        long seen = Math.round(BotPrices.perceived(bot, item) * units);
        long limit = Math.min(useLimit(bot, item, qty, price, seen, plan, tired, true), elsewhere(bot, item, seen, price, tired));
        boolean deal = price <= DEAL * BotPrices.fair(item) * units;
        boolean target = plan.target != null && plan.target.want().target().fits(id);
        if (limit > 0 && price <= limit && (price <= plan.allowance || deal || target || item instanceof Equip)) { // gear that makes him stronger is worth all of spendable, not just today's allowance
            return new Verdict(Kind.USE, limit);
        }
        long flip = flipLimit(bot, id, seen, price, plan);
        if (flip > 0) {
            FLIPS.computeIfAbsent(bot.getId(), k -> ConcurrentHashMap.newKeySet()).add(id);
            return new Verdict(Kind.FLIP, flip);
        }
        long craft = qty == 1 ? Math.min(BotCraft.fmLimit(bot, item, price, plan.spendable), hi(bot, item)) : 0; // the scrolling profit is his, not the seller's
        if (craft > 0 && price <= craft) {
            return new Verdict(Kind.USE, craft);
        }
        long whim = BotDesire.limit(BotDesire.use(bot, item, seen), BotDesire.appetite(bot, id), plan.allowance, plan.spendable); // owner: a whim, from one desire for every item
        return whim > 0 && price <= whim ? new Verdict(Kind.USE, whim) : Verdict.SKIP;
    }

    /** Most he pays when he lately saw the item for less at another stall, its worth counted (a scrolled copy against a clean one): that price, more the longer he has looked. `seen` is this copy's worth to him. */
    private static long elsewhere(Character c, Item item, long seen, long ask, double tired) {
        double rate = BotAsk.seenRate(c.getId(), item.getItemId());
        long there = Math.round(rate * seen);
        return rate <= 0 || there >= ask * (1 - BotAsk.UNDERCUT_MAX) ? Long.MAX_VALUE : Math.round(there * (1 + (NEED_MAX - 1) * tired));
    }

    /** What selling his item leaves him: a quick sale less the fee, or the NPC's price when that is more or no player may have it. */
    static long resale(Character c, Item it) {
        int qty = Math.max(1, it.getQuantity());
        long npc = ItemInformationProvider.getInstance().getPrice(it.getItemId(), qty);
        if (!tradeable(it)) {
            return Math.max(0, npc);
        }
        long quick = Math.round(LO * BotPrices.perceived(c, it) * units(c, it.getItemId(), qty));
        if (it instanceof Equip && quick > BotLedger.median()) { // a lucky copy's price finds few buyers: a quick sale brings what the median bot has, or he would strip to sell
            quick = Math.min(quick, Math.round(LO * Math.max(BotLedger.median(), BotWorth.fair(it.getItemId()))));
        }
        return Math.max(quick - Trade.getFee(quick), npc);
    }

    static long resale(Character c, java.util.Collection<BotGear.Piece> pieces) {
        return pieces.stream().filter(p -> p.ref() != null).mapToLong(p -> resale(c, p.ref())).sum();
    }

    /** Most he pays to use it, 0 when he has no use for it. ahead: gear he grows into counts too. */
    private static long useLimit(Character c, Item item, int qty, long price, long seen, BotPlan plan, double tired, boolean ahead) {
        int id = item.getItemId();
        long hi = Math.min(Math.round(HI * seen), storeTotal(c, item, qty));
        long shop = BotValue.shopPrice(id);
        if (ItemConstants.isRechargeable(id)) {
            Item stack = item.copy();
            stack.setQuantity((short) qty);
            return Math.min(hi, BotSupply.starLimit(c, stack));
        }
        if (item instanceof Equip e) {
            long gain = BotGear.gain(c, mobs(c), e, plan.spendable); // what it does for him now, in mesos, by what he has
            if (gain > 0) {
                // owner: he also asks what it is worth: he can sell it again, so that much is not spent; as far as a part of his money and what the piece it replaces brings go
                gain += Math.min(resale(c, item), Math.round(PARKED * plan.spendable) + BotGear.replaced(c, e).stream().mapToLong(it -> resale(c, it)).sum());
                long ceiling = shop > 0 && !BotWorth.overStore(item) ? Math.min(storeTotal(c, item, qty), Math.round((SHOP_CAP + (1 - SHOP_CAP) * tired) * shop)) // fresh he wants a saving on the store, tired the store's price will do
                        : Math.round((HI + (NEED_MAX - HI) * tired) * seen); // no store has it: over fair the more he has looked
                return Math.min(gain, ceiling);
            }
            double share = ahead ? BotGear.aheadShare(c, id) : 0;
            return share >= 0.5 ? Math.round(share * seen) : 0; // owner: he buys to progress: a piece too far off to keep (BotValue.fate sells it) is not bought, so nobody buys gear to list it again
        }
        if (id / 10000 == 204 || id == ItemId.WHITE_SCROLL) {
            long steps = scrollSteps(c, id, price / qty);
            boolean planned = steps > c.getItemQuantity(id, false); // the plan uses what he holds first: chaos is planned only from his own stock, so it is never bought for use
            return planned ? (shop > 0 ? Math.min((shop - 1) * qty, hi) : hi) : 0;
        }
        BotShopData.Kind k = BotShopData.kind(id);
        boolean potion = (k == BotShopData.Kind.HP || k == BotShopData.Kind.MP || k == BotShopData.Kind.MIXED) && qty <= BotShopData.room(c, id);
        boolean arrow = ItemConstants.isArrow(id) && id / 1000 == BotSupply.ammoGroup(c);
        return shop > 0 && (potion || arrow) ? Math.round(POTION_CAP * shop * qty) : 0;
    }

    /** A steal he resells. owner: only a merchant flips (BotMerchant, 8% of the bots), the rest buy what they use: a FAIR or GREEDY trader, a quarter of spendable, within his stock budget, and he has to notice it.
     * Before, any bot with NX took whatever stood under 48% of its price and listed it again: two of three stall sales were bots reselling to each other. */
    static long flipLimit(Character c, int id, long seen, long price, BotPlan plan) {
        boolean merchant = BotMerchant.is(c.getId());
        if (BotValue.junkEtc(id) || BotTrade.trader(c.getId()) == BotTrade.Trader.GENEROUS || !merchant || price > FLIP_SHARE * plan.spendable
                || !BotMerchant.room(c, price)) {
            return 0;
        }
        Flip flip = BotMerchant.FLIP;
        Set<Integer> held = FLIPS.computeIfAbsent(c.getId(), k -> ConcurrentHashMap.newKeySet());
        held.removeIf(f -> c.getItemQuantity(f, false) == 0);
        if (held.size() >= flip.max() || new Random(c.getId() * 0x9E3779B97F4A7C15L + id).nextDouble() >= flip.seen()) {
            return 0;
        }
        long limit = Math.round(flip.buy() * seen) - Trade.getFee(seen);
        return price <= limit ? limit : 0;
    }

    static final Map<Integer, Long> WANTED = new ConcurrentHashMap<>();

    /** Some bot's plan asked players for this equip within two rebuilds: no NPC sells it to him, so a spare copy belongs in a stall, not with an NPC. */
    static boolean wanted(int itemId) {
        Long at = WANTED.get(itemId);
        return at != null && BotClock.now() - at <= 2 * REBUILD_MS;
    }

    /** Bought to resell: kept for the stall. */
    static boolean flipping(Character c, int itemId) {
        return FLIPS.getOrDefault(c.getId(), Set.of()).contains(itemId);
    }

    /** He sold it: not bought back for NO_BUYBACK_MS. */
    static void sold(int charId, int itemId) {
        SOLD.put(key(charId, itemId), BotClock.now());
    }

    private static long key(int charId, int itemId) {
        return (long) charId << 32 | itemId;
    }

    /** An item offered that no order of his names, priced through BotWorth: the larger of its use toward his goals and its resale at a ledger-backed margin, within what he can spend. null = it cannot serve what he wants. */
    static BotMarket.Interest offered(Character bot, Item item, int qty) {
        int id = item.getItemId();
        if (!tradeable(item) || BotValue.junkEtc(id)) {
            return null;
        }
        BotWorth.Quote q = BotWorth.quote(item instanceof Equip ? item : BotEcon.item(id, qty), bot);
        double margin = BotMerchant.is(bot.getId()) ? BotMerchant.FLIP.buy() : FLIP_BUY;
        long value = Math.max(q.useValue(), q.basis() == BotWorth.Basis.TRADES ? Math.round(margin * q.fair()) : 0);
        long limit = Math.min(BotTrade.roundDown(Math.max(1, value)), of(bot).spendable());
        if (limit <= Math.max(q.npcSell(), 0)) {
            return null;
        }
        return new BotMarket.Interest(BotOrders.Side.BUY, item, id, qty, Math.min(BotMerchant.bid(value), limit), limit);
    }

    public static boolean tradeable(Item item) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        int id = item.getItemId();
        return !item.isUntradeable() && !ii.isCash(id) && !ii.isQuestItem(id) && !ii.isPartyQuestItem(id);
    }

    /** His own stall or one of a character on his account. */
    static boolean sameAccount(Character c, int sellerId) {
        if (sellerId == c.getId()) {
            return true;
        }
        if (sellerId <= 0) {
            return false;
        }
        Character s = null;
        try {
            s = c.getWorldServer().getPlayerStorage().getCharacterById(sellerId);
        } catch (RuntimeException e) {
            // no world (sim)
        }
        int acc = s != null ? s.getAccountID() : ACCOUNTS.computeIfAbsent(sellerId, BotPlan::accountOf);
        return acc == c.getAccountID();
    }

    private static int accountOf(int charId) {
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT accountid FROM characters WHERE id = ?")) {
            ps.setInt(1, charId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        } catch (SQLException | RuntimeException e) {
            return -1;
        }
    }

    /** Units of qty: pieces, or for stars and bullets the share of the full set's worth the stack keeps (BotWorth.share). */
    static double units(Character c, int id, int qty) {
        if (!ItemConstants.isRechargeable(id)) {
            return qty;
        }
        return BotWorth.share(BotPrices.fair(new Item(id, (short) 0, (short) 1)), id, qty, slotMax(c, id), ItemInformationProvider.getInstance().getUnitPrice(id));
    }

    /** What an average-or-worse copy of qty can cost at most: the store's price for it, MAX when no store sells it. */
    static long storeTotal(Character c, Item item, int qty) {
        long cap = BotPrices.storeCap(item);
        return cap == Long.MAX_VALUE ? cap : Math.round(cap * units(c, item.getItemId(), qty));
    }

    private static int slotMax(Character c, int id) {
        return ItemInformationProvider.getInstance().getSlotMax(c.getClient(), id);
    }

    static List<BotGear.Mob> mobs(Character c) {
        Bot b = BotRoster.BOTS.get(c.getId());
        List<BotGear.Mob> m = b != null ? b.shopper.mobs(c) : c.getMap() == null ? List.of() : BotGear.mobs(c.getMap().getAllMonsters().stream().mapToInt(Monster::getId).distinct().toArray());
        return m.isEmpty() ? BotGear.atLevel(c.getLevel()) : m; // in town, fought nothing yet: the mobs of his level
    }

    private record Base(Map<Integer, Integer> src, Map<Integer, Long> out) {
    }

    private static volatile Base base;

    private static Map<Integer, Long> scrollPrices() {
        Map<Integer, Integer> src = BotValue.shopPrices();
        Base b = base;
        if (b == null || b.src != src) {
            Map<Integer, Long> out = new HashMap<>();
            src.forEach((id, p) -> {
                if ((id / 10000 == 204 || id == ItemId.WHITE_SCROLL) && BotItems.exists(id)) {
                    out.put(id, (long) p);
                }
            });
            base = b = new Base(src, Map.copyOf(out));
        }
        return new HashMap<>(b.out);
    }

    private record Players(Map<Integer, Integer> src, long at, Map<Integer, Long> out) {
    }

    private static volatile Players players;

    /** The store's scroll prices with players' price where they sell for less: a plan at the store's price alone never asks players for what they sell at a quarter of it. Shared by all bots, a minute old at most. */
    private static Map<Integer, Long> playerPrices(Map<Integer, Long> store) {
        Map<Integer, Integer> src = BotValue.shopPrices();
        Players p = players;
        if (p == null || p.src != src || BotClock.now() - p.at > STEP_MEMO_MS || BotClock.now() < p.at) {
            Map<Integer, Long> out = new HashMap<>(store);
            out.replaceAll(BotScrolls::cost);
            players = p = new Players(src, BotClock.now(), out);
        }
        return new HashMap<>(p.out);
    }

    private static List<BotScrolls.Step> scrollPlan(Character c, List<BotGear.Mob> mobs, Map<Integer, Long> prices) {
        return BotScrolls.plan(c, mobs, BotGear.dials(c.getId()), prices);
    }

    private record Key(int id, long unit) {
    }

    private static final class StepMemo {
        final Object[] fingerprint;
        final Map<Key, Long> steps = new ConcurrentHashMap<>();
        final long at = BotClock.now();

        StepMemo(Object[] fingerprint) {
            this.fingerprint = fingerprint;
        }
    }

    private static final Map<Integer, StepMemo> STEP_MEMO = new ConcurrentHashMap<>();
    private static final int STEP_MEMO_MAX = 256;
    private static final long STEP_MEMO_MS = 60_000; // market values the plan reads (BotWorth) drift: a minute at most

    static void reset() {
        STEP_MEMO.clear();
        players = null;
    }

    /** Steps the scroll plan spends on scroll id when it costs unit: the same plan for the same him, so kept until anything BotScrolls.plan reads about him changes. */
    static long scrollSteps(Character c, int id, long unit) {
        List<BotGear.Mob> mobs = mobs(c);
        int[] worn = new int[0];
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            Equip e = (Equip) it;
            int n = worn.length;
            worn = java.util.Arrays.copyOf(worn, n + 17);
            int[] v = {e.getPosition(), e.getItemId(), e.getUpgradeSlots(), e.getLevel(), e.getStr(), e.getDex(), e.getInt(), e.getLuk(), e.getWatk(), e.getMatk(),
                    e.getWdef(), e.getMdef(), e.getAcc(), e.getAvoid(), e.getSpeed(), e.getJump(), e.getVicious()};
            System.arraycopy(v, 0, worn, n, 17);
        }
        Map<Integer, Integer> owned = new HashMap<>();
        for (Item it : c.getInventory(InventoryType.USE)) {
            if (it.getItemId() / 10000 == 204 || it.getItemId() == ItemId.WHITE_SCROLL) {
                owned.merge(it.getItemId(), (int) it.getQuantity(), Integer::sum);
            }
        }
        Object[] fp = {BotGear.me(c, mobs), BotGear.dials(c.getId()), Math.max(0, c.getMeso() - reserve(c)), worn, owned};
        StepMemo m = STEP_MEMO.get(c.getId());
        if (m == null || BotClock.now() - m.at > STEP_MEMO_MS || !java.util.Arrays.deepEquals(m.fingerprint, fp)) {
            STEP_MEMO.put(c.getId(), m = new StepMemo(fp));
        }
        Key k = new Key(id, unit);
        Long steps = m.steps.get(k);
        if (steps == null) {
            Map<Integer, Long> prices = playerPrices(scrollPrices());
            prices.merge(id, unit, Math::min);
            steps = scrollPlan(c, mobs, prices).stream().filter(s -> s.scroll() == id || s.white() && id == ItemId.WHITE_SCROLL).count();
            if (m.steps.size() >= STEP_MEMO_MAX) {
                m.steps.clear();
            }
            m.steps.put(k, steps);
        }
        return steps;
    }

    /** Order category of an item id. */
    static BotOrders.Cat cat(int id) {
        int cls = id / 10000;
        if (ItemConstants.isThrowingStar(id)) {
            return BotOrders.Cat.STAR;
        }
        if (ItemConstants.isBullet(id)) {
            return BotOrders.Cat.BULLET;
        }
        if (ItemConstants.isArrow(id)) {
            return BotOrders.Cat.ARROW;
        }
        if (cls == 204) {
            return BotOrders.Cat.SCROLL;
        }
        if (cls >= 130 && cls <= 149) {
            return BotOrders.Cat.WEAPON;
        }
        if (ItemConstants.getInventoryType(id) == InventoryType.EQUIP) {
            return BotOrders.Cat.ARMOR;
        }
        BotShopData.Kind k = BotShopData.kind(id);
        return k == BotShopData.Kind.HP || k == BotShopData.Kind.MP || k == BotShopData.Kind.MIXED ? BotOrders.Cat.POTION : BotOrders.Cat.UNKNOWN;
    }

    private static BotMarket.Want want(int id, long limit) {
        return new BotMarket.Want(new BotOrders.Target(Set.of(id), cat(id), 0, 0, 0, ""), 1, Math.round(OPEN * limit), limit);
    }

    /** An item an NPC sells is got there, unless trades on the market are under the NPC's price. */
    private static BotGoal.Source source(Character c, int id) {
        long npc = BotValue.shopPrice(id);
        try {
            Item it = new Item(id, (short) 0, (short) (ItemConstants.isRechargeable(id) ? slotMax(c, id) : 1));
            BotWorth.Quote q = BotWorth.quote(it, null);
            return npc <= 0 || q.basis() == BotWorth.Basis.TRADES && q.low() < npc ? BotGoal.Source.MARKET : BotGoal.Source.NPC;
        } catch (RuntimeException e) {
            return npc > 0 ? BotGoal.Source.NPC : BotGoal.Source.MARKET; // no item data (sim)
        }
    }

    static long hi(Character c, Item item) {
        int qty = Math.max(1, item.getQuantity());
        return Math.min(Math.round(HI * BotPrices.perceived(c, item) * units(c, item.getItemId(), qty)), storeTotal(c, item, qty));
    }

    /** Stars (claw users), NPC-shop gear now and as a saving target, the scrolls of his plan. starPoint: see starPoint(). */
    private static List<Ranked> build(Character c, long starPoint) {
        List<Ranked> out = new ArrayList<>();
        int wid = BotShopData.weaponId(c);
        if (wid / 10000 == 147) {
            long spendable = Math.max(0, c.getMeso() - reserve(c));
            for (BotAmmo.Cand s : BotShop.starCands(c, wid)) { // every set better than his weakest that he can pay, while the damage is worth its price
                long limit = BotSupply.starLimit(c, new Item(s.itemId(), (short) 0, (short) slotMax(c, s.itemId())), starPoint);
                if (limit > 0 && limit <= spendable && (limit >= s.price() || BotValue.shopPrice(s.itemId()) > 0)) {
                    out.add(new Ranked(want(s.itemId(), limit), limit, s.pad(), true, source(c, s.itemId()))); // the strongest first
                }
            }
        }
        gear(c, out);
        Set<Integer> scrolls = new HashSet<>();
        try {
            Map<Integer, Long> prices = scrollPrices();
            for (BotScrolls.Step s : scrollPlan(c, mobs(c), playerPrices(prices))) {
                for (int id : s.white() ? new int[]{s.scroll(), ItemId.WHITE_SCROLL} : new int[]{s.scroll()}) {
                    boolean shop = prices.containsKey(id);
                    if (c.getItemQuantity(id, false) == 0 && (shop || BotSlots.slate(id) != null) && scrolls.add(id)) {
                        long hi = hi(c, new Item(id, (short) 0, (short) 1));
                        long limit = shop ? Math.min(prices.get(id) - 1, hi) : hi;
                        out.add(new Ranked(want(id, limit), limit, limit <= 0 ? 0 : s.value() / limit, false, source(c, id)));
                    }
                }
            }
        } catch (RuntimeException e) {
            // no WZ / game data (sim)
        }
        return out;
    }

    /** Per slot, the goal piece that beats what he wears over every source (BotGoal), its substitute within his mesos and the best drop to farm. */
    private static void gear(Character c, List<Ranked> out) {
        Map<Integer, Long> shop;
        try {
            shop = BotGoal.shopEquips(c);
        } catch (RuntimeException e) {
            return; // no channel (sim)
        }
        BotGear.Me me = BotGear.me(c, mobs(c));
        List<BotGear.Piece> worn = BotGoal.worn(c, me);
        long spendable = Math.max(0, c.getMeso() - reserve(c));
        BotGoal.Costs k = BotGoal.costs(c, shop);
        for (BotGoal.Pick p : BotGoal.picks(me, worn, BotGoal.cands(c, me, k, shop, BotGear.targetX(c.getId()) * spendable), spendable, c.getId())) {
            long cap = p.path().source() == BotGoal.Source.NPC ? Math.round(SHOP_CAP * p.piece().price()) : Long.MAX_VALUE;
            long limit = Math.min(Math.min((long) p.gain(), cap), hi(c, p.piece().ref()));
            if (limit > 0) {
                if (p.path().source() != BotGoal.Source.NPC) {
                    WANTED.put(p.piece().id(), BotClock.now());
                }
                out.add(new Ranked(want(p.piece().id(), limit), p.path().cost(), p.gain() / limit, false, p.path().source()));
            }
        }
    }
}
