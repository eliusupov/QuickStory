package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import server.Trade;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** What an item instance is worth: one door for value, band and traits (BOT-MARKET-DESIGN 2.1-2.7). */
public final class BotWorth {
    public enum Basis { NPC, CRAFT, SUBSTITUTE, FARM, TRADES }

    public enum Tier { BELOW, AVG, ABOVE, PERFECT_CLEAN, SCROLLED, GODLY }

    public enum Track { NONE, SURE, P60, P10, CHAOS }

    /** Totals for the instance's quantity. fair in low..high; npcSell what an NPC pays; npcBuy the cheapest NPC or craft route (-1 none); useValue what it is worth to the viewer in use (0 none). */
    public record Quote(long fair, long low, long high, double confidence, long npcSell, long npcBuy, Basis basis, long useValue) {
    }

    public record Traits(int slotsTotal, int slotsLeft, int scrollsUsed, int successes, Map<String, Integer> overClean, int points, Track track, Tier tier, String priceStat) {
    }

    /** The cheapest NPC equip no worse in any useful stat: its price and scroll slots. */
    record Sub(long price, int tuc) {
    }

    /** An NPC-sold stat scroll that fits: price, success percent, useful stat gains by Item.wz name. */
    record Opt(int id, long price, int success, Map<String, Integer> gain) {
    }

    /** Item data the value needs; tests inject their own. */
    interface Data {
        long npcSell(int id);

        /** Cheapest NPC or craft price per piece (per full stack for stars), -1 none. */
        long shopPrice(int id);

        /** Cheapest equip an NPC provides that is no worse in any useful stat, slots aside; null none. */
        Sub substitute(int id);

        /** Mesos of kills to farm one, -1 no drop source. */
        long farm(int id);

        Map<String, Integer> base(int id);

        List<Opt> scrolls(int id);

        long ledger(int id);

        double confidence(int id);

        /** Mesos one Vicious' Hammer costs to make (its NX price at what the NX costs to farm), -1 unknown. */
        default long hammer() {
            return -1;
        }

        /** Starting price of a party quest prize with no other source, -1 none. */
        default long pq(int id) {
            return -1;
        }

        /** What the median bot has: the most any item's price starts at. */
        default long wealth() {
            return Long.MAX_VALUE;
        }

        /** scrolls(id) never changes for an id: what is derived from it may be cached. */
        default boolean stable() {
            return false;
        }
    }

    static final Data REAL = new Data() {
        private final Map<Integer, List<Opt>> scrolls = new ConcurrentHashMap<>();

        public long npcSell(int id) {
            return Math.max(0, ItemInformationProvider.getInstance().getPrice(id, 1));
        }

        public long shopPrice(int id) {
            return BotValue.direct(id);
        }

        public Sub substitute(int id) {
            return BotValue.substitute(id);
        }

        public long farm(int id) {
            return BotValue.farmCost(id);
        }

        public long pq(int id) {
            return BotValue.pqCost(id);
        }

        public Map<String, Integer> base(int id) {
            Map<String, Integer> m = ItemInformationProvider.getInstance().getEquipStats(id);
            return m == null ? Map.of() : m;
        }

        public List<Opt> scrolls(int id) {
            return scrolls.computeIfAbsent(id, k -> {
                List<Opt> out = new ArrayList<>();
                for (Map.Entry<Integer, Integer> p : BotValue.shopPrices().entrySet()) {
                    BotScrolls.Scroll s = p.getKey() / 10000 == 204 ? BotScrolls.scroll(p.getKey()) : null;
                    if (s == null || s.chaos() || !BotScrolls.scrollFits(s.id(), id)) {
                        continue;
                    }
                    Map<String, Integer> m = ItemInformationProvider.getInstance().getEquipStats(s.id());
                    Map<String, Integer> gain = new LinkedHashMap<>();
                    for (String key : KEYS) {
                        if (m.getOrDefault(key, 0) > 0) {
                            gain.put(key, m.get(key));
                        }
                    }
                    if (!gain.isEmpty()) {
                        out.add(new Opt(s.id(), p.getValue(), s.success(), gain));
                    }
                }
                return out;
            });
        }

        public long ledger(int id) {
            return BotLedger.price(id);
        }

        public double confidence(int id) {
            return BotLedger.confidence(id);
        }

        public long hammer() {
            return BotSlots.hammerMesos();
        }

        public long wealth() {
            return BotLedger.median();
        }

        public boolean stable() {
            return true;
        }
    };

    static volatile Data data = REAL;

    // behaviour, not game data
    /** Half-width of a fully trusted quote's band. */
    static final double SPREAD = 0.2;
    /** Nobody lists under what an NPC pays. */
    static final double FLOOR_OVER_NPC = 1.1;
    /** A store item's resale price before trades: what a buyer saves by not going to the store. */
    static final double SHOP_SHARE = 0.75;
    /** owner: the harder a roll is to get, the pricier the copy: x (1 + this x ln(P(average or better) / P(this good or better))); +3 points with a 5% chance is about x1.6, a below-average roll under x1. */
    static final double ROLL_PREMIUM = 0.25;

    /** Useful stats by Item.wz name, attack first: what adds damage, the rest counts zero (BotItems.useless). */
    static final String[] KEYS = {"PAD", "MAD", "STR", "DEX", "INT", "LUK", "ACC"};

    private BotWorth() {
    }

    /** The three anchors and the ledger blend of one clean item, per piece. */
    record Clean(long floor, long ceiling, long subLow, long prior, long fair, double confidence, long shop, long ledger) {
    }

    static double withSlots(long price, int tucHave, int tucNeed, double slotPrice) {
        return price + Math.max(0, tucNeed - tucHave) * slotPrice;
    }

    private static long clamp(double v, long lo, long hi) {
        return Math.round(Math.max(lo, hi > 0 ? Math.min(hi, v) : v));
    }

    static Clean clean(Data d, int id) {
        boolean star = ItemConstants.isThrowingStar(id);
        long sell = d.npcSell(id);
        long shop = d.shopPrice(id);
        long farm = d.farm(id);
        long floor = Math.max(BotPrices.least(id), Math.round(sell * FLOOR_OVER_NPC));
        long subLow = -1;
        long subCeil = -1;
        Sub sub = id / 1000000 == 1 ? d.substitute(id) : null;
        if (sub != null) {
            int tuc = d.base(id).getOrDefault("tuc", 0);
            double slot = sub.price() / (double) Math.max(1, sub.tuc());
            long scroll = d.scrolls(id).stream().filter(o -> o.success() < 100 && (o.gain().containsKey("PAD") || o.gain().containsKey("MAD"))).mapToLong(Opt::price).min().orElse(-1);
            subLow = Math.round(withSlots(sub.price(), sub.tuc(), tuc, slot));
            subCeil = Math.round(withSlots(sub.price(), sub.tuc(), tuc, scroll > 0 ? Math.max(slot, scroll) : slot));
        }
        long ceiling = -1;
        boolean equip = id / 1000000 == 1;
        boolean route = shop > 0 || subCeil > 0;
        // the farm cost bounds only what no NPC route reaches, and no equip: a drop is a by-product of training, not a price
        for (long c : new long[]{shop > 0 ? shop - 1 : -1, subCeil, star || route || equip ? -1 : farm}) {
            ceiling = c > 0 && (ceiling < 0 || c < ceiling) ? c : ceiling;
        }
        if (equip && shop <= 0 && ceiling <= floor) {
            ceiling = -1; // a cap at or under what an NPC pays froze every Maple weapon at the NPC price: sales and demand set it
        }
        if (ceiling > 0) {
            ceiling = Math.max(ceiling, sell);
            floor = Math.min(floor, ceiling);
        }
        double prior;
        if (star && shop <= 0) {
            prior = farm > 0 ? farm : floor;
        } else if (subLow > 0 && ceiling > subLow) {
            prior = Math.sqrt((double) subLow * ceiling);
        } else if (shop > 0) {
            prior = SHOP_SHARE * (shop - 1); // owner: a store item resells between what the NPC pays and the store's price, never at it
        } else if (farm <= 0 && d.pq(id) > 0) {
            prior = d.pq(id); // owner: a PQ prize is worth the effort of its runs, never the 1 meso an NPC pays
        } else if (farm > 0) {
            prior = Math.sqrt((double) Math.max(1, floor) * farm);
        } else {
            prior = floor;
        }
        prior = Math.min(prior, d.wealth()); // owner: nobody opens a white scroll at a million when the median bot has 100k; sales raise it from there
        long p = clamp(prior, floor, ceiling);
        long led = d.ledger(id);
        double c = led > 0 ? Math.max(0, Math.min(1, d.confidence(id))) : 0;
        long fair = clamp((1 - c) * p + c * led, floor, ceiling);
        return new Clean(floor, ceiling, subLow, p, fair, c, shop, led);
    }

    /** {floor, ceiling (-1 none), starting estimate} of a clean item: the market's limits and where its price starts (BotLedger). */
    static long[] limits(int id) {
        Clean c = clean(data, id);
        return new long[]{c.floor(), c.ceiling(), c.prior()};
    }

    /** low and high of a clean item at its confidence: the anchors' full band with no trades, fair +- SPREAD with plenty. */
    private static long[] band(Clean c) {
        long l0 = c.subLow() > 0 ? Math.max(c.floor(), c.subLow()) : Math.max(c.floor(), Math.round(c.prior() * (1 - SPREAD)));
        long h0 = c.ceiling() > 0 ? c.ceiling() : Math.round(c.prior() * (1 + SPREAD));
        double w = c.confidence();
        long low = Math.round((1 - w) * l0 + w * c.fair() * (1 - SPREAD));
        long high = Math.round((1 - w) * h0 + w * c.fair() * (1 + SPREAD));
        low = Math.min(c.fair(), Math.max(c.floor(), low));
        high = Math.max(c.fair(), c.ceiling() > 0 ? Math.min(c.ceiling(), high) : high);
        return new long[]{low, high};
    }

    /** Per piece: fair, low, high and the traits (equips only). */
    private record Priced(long fair, long low, long high, Clean clean, Traits traits) {
    }

    private static Priced price(Data d, Item item) {
        Clean c = clean(d, item.getItemId());
        long[] b = band(c);
        if (!(item instanceof Equip e)) {
            return new Priced(c.fair(), b[0], b[1], c, traits(d, item));
        }
        Traits t = traits(d, e);
        long fair = instance(d, e, c, t);
        boolean capped = c.shop() > 0 && c.ceiling() > 0 && !overStore(e, t);
        if (capped) {
            fair = Math.min(fair, c.ceiling());
        }
        fair = Math.min(fair, Math.max(c.fair(), d.wealth())); // owner: a scrolled or godly copy is still sold to people with the money they have (a 12M pair of pants when the median bot has 100k)
        double lo = c.fair() == 0 ? 1 : b[0] / (double) c.fair();
        double hi = c.fair() == 0 ? 1 : b[1] / (double) c.fair();
        long low = Math.min(fair, Math.max(Math.min(c.floor(), fair), Math.round(fair * lo)));
        long high = Math.max(fair, capped ? Math.min(c.ceiling(), Math.round(fair * hi)) : Math.round(fair * hi));
        return new Priced(fair, low, high, c, t);
    }

    /**
     * Pieces of the item the price is for: qty, or for stars and bullets the share of the full set's worth a short stack keeps. A rechargeable is the item itself;
     * recharging refills it for the WZ unit price per missing piece, so a stack is worth the full set less that.
     */
    static double share(long full, int id, int qty, int slotMax, double unitPrice) {
        if (!ItemConstants.isRechargeable(id)) {
            return Math.max(1, qty);
        }
        return Math.max(1, full - recharge(qty, slotMax, unitPrice)) / (double) Math.max(1, full);
    }

    /** What an NPC charges to refill a short stack of stars or bullets. */
    static long recharge(int qty, int slotMax, double unitPrice) {
        return (long) Math.ceil(unitPrice * Math.max(0, slotMax - Math.max(1, qty)));
    }

    /** Above average, scrolled or hammered: a copy the store does not sell (it sells the base stats), so it may cost more than the store's price. */
    static boolean overStore(Item item) {
        return item instanceof Equip e && overStore(e, traits(data, e));
    }

    private static boolean overStore(Equip e, Traits t) {
        return e.getVicious() > 0 || t.points() > 0 || t.tier() == Tier.SCROLLED;
    }

    /** Most one piece (one full stack for stars and bullets) of an average-or-worse copy is worth: the store's price less 1 (less still when a cheaper shop item is no worse); Long.MAX_VALUE when no store sells it or the copy is above average. */
    static long storeCap(Item item) {
        if (overStore(item)) {
            return Long.MAX_VALUE;
        }
        Clean c = clean(data, item.getItemId());
        return c.shop() > 0 && c.ceiling() > 0 ? c.ceiling() : Long.MAX_VALUE;
    }

    /** {fair, low, high} per piece (per full stack for stars and bullets), the market's own view. */
    static long[] unit(Item item) {
        Priced p = price(data, item);
        return new long[]{p.fair(), p.low(), p.high()};
    }

    /** viewer null = the market's own view. */
    public static Quote quote(Item item, Character viewer) {
        Data d = data;
        int id = item.getItemId();
        Priced p = price(d, item);
        double u = share(p.fair(), id, item.getQuantity(), BotTrade.REAL.slotMax(id), BotTrade.REAL.unitPrice(id));
        long sell = Math.round(d.npcSell(id) * u);
        long fair = Math.round(p.fair() * u);
        long low = Math.min(fair, Math.max(sell, Math.round(p.low() * u)));
        long high = Math.max(fair, Math.round(p.high() * u));
        Clean c = p.clean();
        Basis basis = c.confidence() >= 0.5 ? Basis.TRADES : c.subLow() > 0 && c.ceiling() > c.subLow() ? Basis.SUBSTITUTE : c.shop() > 0 ? Basis.NPC : Basis.FARM;
        long use = viewer == null ? 0 : Math.round(BotValue.value(item, viewer.getJob().getId()) * u);
        return new Quote(fair, low, high, c.confidence(), sell, c.shop() > 0 ? Math.round(c.shop() * u) : -1, basis, use);
    }

    /** Unit value of one equip: the market's price for its stats, slots and luck (2.4). */
    static long instance(Equip e) {
        Data d = data;
        return instance(d, e, clean(d, e.getItemId()), traits(d, e));
    }

    /** What a clean copy goes for today, per piece: the market's price inside its limits. */
    static long fair(int id) {
        return clean(data, id).fair();
    }

    /** Prior value of a clean item before any trade history, per piece. */
    static long prior(int id) {
        return prior(id, false);
    }

    /** The prior, or with ceiling the most any clean copy can be worth (-1 none). */
    static long prior(int id, boolean ceiling) {
        Clean c = clean(data, id);
        return ceiling ? c.ceiling() : c.prior();
    }

    public static Traits traits(Item item) {
        return traits(data, item);
    }

    static int stat(Equip e, String key) {
        return switch (key) {
            case "PAD" -> e.getWatk();
            case "MAD" -> e.getMatk();
            case "STR" -> e.getStr();
            case "DEX" -> e.getDex();
            case "INT" -> e.getInt();
            case "LUK" -> e.getLuk();
            case "ACC" -> e.getAcc();
            default -> 0;
        };
    }

    private static Traits traits(Data d, Item item) {
        if (!(item instanceof Equip e)) {
            return new Traits(0, 0, 0, 0, Map.of(), 0, Track.NONE, Tier.AVG, null);
        }
        Map<String, Integer> base = d.base(e.getItemId());
        int total = base.getOrDefault("tuc", 0) + e.getVicious();
        int k = e.getLevel();
        int used = Math.max(k, total - e.getUpgradeSlots());
        Map<String, Integer> over = new LinkedHashMap<>();
        int points = 0;
        String best = null;
        int bestPts = 0;
        boolean allUp = true;
        boolean atMax = false;
        for (String key : KEYS) {
            int dl = stat(e, key) - base.getOrDefault(key, 0);
            if (dl == 0) {
                continue;
            }
            over.put(key, dl);
            points += dl;
            if (dl > bestPts) {
                best = key;
                bestPts = dl;
            }
            allUp &= dl > 0;
            atMax |= dl >= range(base.getOrDefault(key, 0));
        }
        Tier tier = k > 0 || used > 0 ? Tier.SCROLLED : points < 0 ? Tier.BELOW : points == 0 ? Tier.AVG : allUp && atMax ? Tier.GODLY : Tier.ABOVE;
        Track track = Track.NONE;
        if (k > 0 && points > 0) {
            Mix m = mix(d, e.getItemId(), best, bestPts, k, used, clean(d, e.getItemId()).fair(), base.getOrDefault("tuc", 0));
            track = m == null ? Track.NONE : m.riskiest() >= 100 ? Track.SURE : m.riskiest() >= 50 ? Track.P60 : Track.P10;
        }
        return new Traits(total, e.getUpgradeSlots(), used, k, Map.copyOf(over), points, track, tier, best);
    }

    /** One scroll track: chance percent, useful points per success, what a point costs a crafter. */
    record Best(int success, int gain, double perPoint) {
    }

    /** 1 + ROLL_PREMIUM x ln(P(points >= 0) / P(points >= this)) over the stats the item rolls (ItemInformationProvider.getRandStat). */
    static double rollPremium(Map<String, Integer> base, int points) {
        List<Integer> r = new ArrayList<>();
        for (String key : KEYS) {
            int b = base.getOrDefault(key, 0);
            if (b > 0) {
                r.add(range(b));
            }
        }
        int[] ranges = r.stream().mapToInt(Integer::intValue).toArray();
        return 1 + ROLL_PREMIUM * Math.log(BotScrolled.rollTail(ranges, 0) / BotScrolled.rollTail(ranges, points));
    }

    private static int range(int base) {
        return base <= 0 ? 0 : (int) Math.min(Math.ceil(base * 0.1), 5);
    }

    /** The cheapest scroll of each success chance that gives the priced stat, most reliable first. */
    static List<Best> tracks(Data d, int id, String stat, long clean, int tuc) {
        if (!d.stable()) {
            return tracksUncached(d, id, stat, clean, tuc);
        }
        TrackKey k = new TrackKey(d, id, stat, clean, tuc);
        List<Best> hit = TRACKS.get(k);
        if (hit == null) {
            if (TRACKS.size() > 20_000) {
                TRACKS.clear();
            }
            hit = List.copyOf(tracksUncached(d, id, stat, clean, tuc));
            TRACKS.put(k, hit);
        }
        return hit;
    }

    private record TrackKey(Data d, int id, String stat, long clean, int tuc) {
    }

    private static final Map<TrackKey, List<Best>> TRACKS = new ConcurrentHashMap<>();

    static List<Best> tracksUncached(Data d, int id, String stat, long clean, int tuc) {
        TreeMap<Integer, Best> by = new TreeMap<>(Comparator.reverseOrder());
        for (Opt o : d.scrolls(id)) {
            if (stat != null && !o.gain().containsKey(stat)) {
                continue;
            }
            int g = o.gain().values().stream().mapToInt(Integer::intValue).sum();
            Best b = new Best(o.success(), g, BotScrolled.perPoint(clean, tuc, o.price(), o.success(), g));
            by.merge(o.success(), b, (x, y) -> x.perPoint() <= y.perPoint() ? x : y);
        }
        return new ArrayList<>(by.values());
    }

    /** The scrolls a copy's stats show: what a crafter must get for their points (the luck of the risky ones in it), the odds of that luck, the chance of the riskiest one, the points they gave. */
    record Mix(double value, double tail, int riskiest, int points) {
    }

    private record MixKey(TrackKey track, int k, int used, int points) {
    }

    private static final Map<MixKey, Mix> MIXES = new ConcurrentHashMap<>();

    /** owner: slots used, scrolls landed and points gained tell which scrolls it took: +6 from 5 of 5 is one 60% (+2) and four 100% (+1), not five 60%. Null when no scroll fits. */
    private static Mix mix(Data d, int id, String stat, int points, int k, int used, long clean, int tuc) {
        if (k <= 0 || points <= 0) {
            return null;
        }
        List<Best> t = tracks(d, id, stat, clean, tuc);
        if (t.isEmpty()) {
            return null;
        }
        if (!d.stable()) {
            return mix(t, k, used, points);
        }
        if (MIXES.size() > 20_000) {
            MIXES.clear();
        }
        return MIXES.computeIfAbsent(new MixKey(new TrackKey(d, id, stat, clean, tuc), k, used, points), x -> mix(t, k, used, points));
    }

    /** The cheapest k successes whose gains add up to the points, or to the nearest sum over them; points past what k scrolls can give are a base roll. */
    static Mix mix(List<Best> t, int k, int used, int points) {
        int most = t.stream().mapToInt(Best::gain).max().orElse(0) * k;
        int[] sum = {Integer.MAX_VALUE};
        Mix[] best = {null};
        mix(t, new int[t.size()], 0, k, Math.min(points, most), used - k, sum, best);
        return best[0];
    }

    private static void mix(List<Best> t, int[] n, int i, int left, int points, int failed, int[] sum, Mix[] best) {
        if (i < t.size() - 1) {
            for (n[i] = 0; n[i] <= left; n[i]++) {
                mix(t, n, i + 1, left - n[i], points, failed, sum, best);
            }
            return;
        }
        n[i] = left;
        int gives = 0;
        for (int j = 0; j < n.length; j++) {
            gives += n[j] * t.get(j).gain();
        }
        if (gives < points || gives > sum[0]) {
            return;
        }
        double sure = 0, risky = 0, all = 1, tail = 0;
        int riskiest = 100;
        for (int j = 0; j < n.length; j++) {
            Best b = t.get(j);
            double cost = n[j] * b.gain() * b.perPoint();
            if (n[j] == 0 || b.success() >= 100) {
                sure += cost;
                continue;
            }
            risky += cost;
            riskiest = Math.min(riskiest, b.success());
            all *= BotScrolled.atLeast(n[j], n[j], b.success() / 100.0);
        }
        for (int j = 0; j < n.length; j++) { // the failed slots were tries of one of the risky scrolls
            double p = t.get(j).success() / 100.0;
            if (n[j] > 0 && p < 1) {
                tail = Math.max(tail, all / BotScrolled.atLeast(n[j], n[j], p) * BotScrolled.atLeast(n[j], n[j] + failed, p));
            }
        }
        tail = risky > 0 ? tail : 1;
        double value = (sure + risky * BotScrolled.rarity(tail)) * points / gives;
        if (gives < sum[0] || value < best[0].value()) {
            sum[0] = gives;
            best[0] = new Mix(value, tail, riskiest, points);
        }
    }

    /** Worth a megaphone: the luck premium is 3+ (tail under about 5%) or the quote is 20x a clean one; no megaphone price is reachable from here. */
    public static boolean highEnd(Item item) {
        Data d = data;
        long clean = clean(d, item.getItemId()).fair();
        Traits t = traits(d, item);
        int statPts = t.priceStat() == null ? 0 : t.overClean().getOrDefault(t.priceStat(), 0);
        Mix on = item instanceof Equip e ? mix(d, e.getItemId(), t.priceStat(), statPts, t.successes(), t.scrollsUsed(), clean, d.base(e.getItemId()).getOrDefault("tuc", 0)) : null;
        boolean rare = on != null && BotScrolled.rarity(on.tail()) >= 3;
        return rare || price(d, item).fair() >= 20 * clean;
    }

    /**
     * body + slots left x slot + the cheapest scroll mix that gives the points (mix); a rolled point costs what the scroll route costs, with no premium for the odds of the roll. A hammered slot (Vicious' Hammer, at most 2) is worth what the hammer cost to make while unused, and once
     * scrolled its hammer joins the clean item's cost basis and its scroll the count, so the points it gave are priced once, by perPoint.
     */
    private static long instance(Data d, Equip e, Clean c, Traits t) {
        int id = e.getItemId();
        Map<String, Integer> base = d.base(id);
        int vic = Math.max(0, Math.min(e.getVicious(), t.slotsTotal()));
        int tuc = t.slotsTotal() - vic;
        long clean = c.fair();
        long body = Math.min(c.floor(), clean);
        double slot = tuc > 0 ? (clean - body) / (double) tuc : 0;
        long hammer = vic > 0 ? Math.max(0, d.hammer()) : 0;
        int usedHammered = Math.max(0, t.scrollsUsed() - tuc);
        int hammeredLeft = Math.min(vic, Math.max(0, t.slotsLeft() - Math.max(0, tuc - t.scrollsUsed())));
        double v = body + (t.slotsLeft() - hammeredLeft) * slot + hammeredLeft * (hammer > 0 ? hammer : slot);
        int points = t.points();
        long basis = clean + usedHammered * hammer;
        int n = tuc + usedHammered;
        List<Best> tracks = tracks(d, id, t.priceStat(), basis, n);
        int k = t.successes();
        int statPts = t.priceStat() == null ? 0 : t.overClean().getOrDefault(t.priceStat(), 0); // the scrolls are read from the stat they give; other stats over clean are base rolls
        Mix on = mix(d, id, t.priceStat(), statPts, k, t.scrollsUsed(), basis, n);
        double scrollPts = on == null ? 0 : on.points();
        double rest = points - scrollPts;
        if (rest != 0) { // owner: a rolled point is priced by its odds, not by what scrolling it would cost (a +1 Wooden Sword with a failed scroll asked 220k)
            v *= rollPremium(base, (int) Math.round(rest));
        }
        if (on != null) {
            v += on.value();
        }
        return Math.round(Math.max(body, v));
    }

    private static boolean contains(String key) {
        for (String k : KEYS) {
            if (k.equals(key)) {
                return true;
            }
        }
        return false;
    }
}
