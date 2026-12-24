package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import config.YamlConfig;
import constants.id.ItemId;
import constants.inventory.ItemConstants;
import net.server.channel.handlers.ScrollHandler;
import server.ItemInformationProvider;
import server.bot.Bot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiPredicate;
import java.util.function.IntFunction;

import static server.bot.shop.BotGear.*;

/** Scroll policy: which scrolls to use on the worn gear, from the market, his mesos and his risk appetite. */
final class BotScrolls {
    private BotScrolls() {
    }

    // ---- scrolls ----

    /** Item.wz info: success %, cursed % on failure, chaos (randstat), the flat stats a success adds. */
    record Scroll(int id, int success, int cursed, boolean chaos, Stats gain) {
    }

    /** value: what the step is worth to him in mesos, as he feels it. */
    record Step(int scroll, int slot, boolean white, double value) {
        Step(int scroll, int slot, boolean white) {
            this(scroll, slot, white, 0);
        }
    }

    /**
     * What he can use: scrolls owned (id -> count), prices (id -> mesos; shop stock, and the market value of an owned scroll no shop sells: what using it gives up),
     * his stake, the server's chaos stat range, scroll data, fit test (scroll id, equip id); shop = what he can buy; reWeapon = mesos he must keep to buy another weapon
     * he can wear (0: he has a spare); span = per slot, how long its piece lasts and what comes after it (BotGear.Span; missing: he looks no further than now).
     */
    record Market(Map<Integer, Integer> owned, Map<Integer, Long> price, long mesos, int chaosRange, IntFunction<Scroll> info, BiPredicate<Integer, Integer> fits,
                  Set<Integer> shop, long reWeapon, Map<Integer, Span> span, Map<Integer, Integer> failed, IntFunction<BotSlots.Slate> slates) {
        Market(Map<Integer, Integer> owned, Map<Integer, Long> price, long mesos, int chaosRange, IntFunction<Scroll> info, BiPredicate<Integer, Integer> fits) {
            this(owned, price, mesos, chaosRange, info, fits, price.keySet(), 0, Map.of());
        }

        Market(Map<Integer, Integer> owned, Map<Integer, Long> price, long mesos, int chaosRange, IntFunction<Scroll> info, BiPredicate<Integer, Integer> fits,
               Set<Integer> shop, long reWeapon, Map<Integer, Span> span) {
            this(owned, price, mesos, chaosRange, info, fits, shop, reWeapon, span, Map.of(), id -> null);
        }
    }

    private static boolean damageSlot(int slot) {
        return slot == -11 || slot == -8;
    }

    private static int rank(int slot) {
        return slot == -11 ? 0 : slot == -8 ? 1 : 2;
    }

    /**
     * owner: what +100% damage is worth to him: SCROLL_WEALTH_X times the mesos he can still put into scrolls, read again after every planned buy, so a rich player
     * scrolls on (60% / 10%, white scrolls, clean slates) and each buy makes the next weigh less, a poor one stops at the cheap 100% ones. Was capped at 20M, so a
     * 50M bot felt as poor as a 20M one and filled his slots with 100% scrolls and stopped.
     */
    static double means(long mesos) {
        return Math.max(1e-3, SCROLL_WEALTH_X * (double) Math.max(0, mesos) / BotGear.MESOS_PER_FULL_DAMAGE);
    }

    /** owner's nami2 case (BotGearTest: 700k must not buy 100k scrolls for a 5k claw) caps it under ~5.7; at 5 a 13M bot takes 60% scrolls, a 50M one 10% (sim). */
    static final double SCROLL_WEALTH_X = 5;

    /** One choice on one piece: the scroll (0 none), white scroll on top, its felt value; hold: keep the scroll for the piece that comes next. */
    private record Choice(int id, boolean white, double value, boolean hold) {
        static final Choice NONE = new Choice(0, false, 0, false);

        Choice(int id, boolean white, double value) {
            this(id, white, value, false);
        }
    }

    /** One scroll on one piece as he feels it: what it is worth to him (g) against what it costs and risks (k), both in mesos. */
    private record Opt(int id, boolean white, double g, double k) {
        double value() {
            return g - k;
        }

        double score() {
            return g / Math.max(k, 1e-9);
        }
    }

    /**
     * Ordered scrolls to use on worn items: weapon, gloves, then the rest. Per free slot his options are each scroll he could use now, each scroll he owns held for the
     * piece that comes next, and saving; each scores felt chance x gain weight x gain in mesos x how long he enjoys it (BotGear.Span) over what it costs: its price (an owned
     * one at its market value), felt failure x loss weight x (curse chance x the item's value + the slot, unless a white scroll keeps it), more the more slots on the piece
     * already failed. The pick is rolled (BotGear.roll), assuming each one succeeds. A slot's worth is what a safe 100% scroll would net there. Chaos (owned only,
     * weapon / glove, attack above 0) as +-half its range. A piece out of slots with failed ones (mk.failed) takes a clean slate when its odds times what the slot back would
     * net beat its price and the felt risk.
     */
    static List<Step> plan(Me me, List<Piece> worn, Market mk, Dials d) {
        List<Step> out = new ArrayList<>();
        Map<Integer, Integer> owned = new HashMap<>(mk.owned());
        long mesos = mk.mesos();
        List<Piece> order = new ArrayList<>(worn);
        order.sort((x, y) -> Integer.compare(rank(x.slot()), rank(y.slot())));
        Set<Integer> ids = new TreeSet<>(mk.owned().keySet());
        ids.addAll(mk.price().keySet());
        ids.remove(ItemId.WHITE_SCROLL);
        for (Piece p : order) {
            if (BotGear.outgrown(p, me.level())) {
                continue; // clean starter clothes are replaced first
            }
            Span span = mk.span().get(p.slot());
            int failed = mk.failed().getOrDefault(p.slot(), 0);
            Set<Integer> held = new HashSet<>();
            while (true) {
                double means = means(mesos);
                double h = span == null ? 1 : d.hours(mesos, struggle(me));
                int slate = 0;
                Choice c;
                if (p.slots() > 0) {
                    c = choose(me, p, mk, d, owned, mesos, ids, held, means, span, h, failed, true);
                } else if (failed > 0) {
                    Piece back = p.withSlots(1);
                    double slotNet = choose(me, back, mk, d, owned, mesos, ids, held, means, span, h, 0, false).value();
                    c = slate(mk, owned, mesos, p, d, slotNet);
                    slate = c.id();
                } else {
                    break;
                }
                if (c.id() == 0) {
                    break;
                }
                if (c.hold()) {
                    held.add(c.id());
                    continue;
                }
                int use = c.id();
                if (owned.getOrDefault(use, 0) > 0) {
                    owned.merge(use, -1, Integer::sum);
                } else {
                    mesos -= mk.price().get(use);
                }
                if (c.white()) {
                    if (owned.getOrDefault(ItemId.WHITE_SCROLL, 0) > 0) {
                        owned.merge(ItemId.WHITE_SCROLL, -1, Integer::sum);
                    } else {
                        mesos -= mk.price().get(ItemId.WHITE_SCROLL);
                    }
                }
                out.add(new Step(use, p.slot(), c.white(), c.value()));
                if (slate != 0) {
                    failed--;
                    p = p.withSlots(1);
                    continue;
                }
                Piece next = p.scrolled(mk.info().apply(use).gain());
                me = me.swap(p, next);
                p = next;
            }
        }
        return out;
    }

    /** The scroll for the piece's next free slot: rolled among what is worth using now and what is worth keeping for its next piece (no roll: the best now), chaos when no plain one pays. */
    private static Choice choose(Me me, Piece p, Market mk, Dials d, Map<Integer, Integer> owned, long mesos, Set<Integer> ids, Set<Integer> held, double means, Span span,
                                 double h, int failed, boolean roll) {
        Set<Integer> avail = new TreeSet<>(ids);
        avail.removeAll(held);
        List<Opt> now = options(me, p, mk, d, owned, mesos, avail, means * (span == null ? 1 : span.use(h)), failed).stream().filter(o -> o.value() > 0).toList();
        List<Opt> later = List.of();
        if (roll && span != null && span.next() != null) {
            avail.removeIf(id -> owned.getOrDefault(id, 0) == 0);
            later = options(me.swap(p, span.next()), span.next(), mk, d, owned, mesos, avail, means * span.hold(h), failed).stream().filter(o -> o.value() > 0).toList();
        }
        if (now.isEmpty()) {
            int chaos = chaosFor(mk, owned, p, me, d, means);
            if (chaos != 0) {
                return new Choice(chaos, false, chaosValue(mk, p, me, d, means, chaos));
            }
        }
        if (!roll) {
            Opt best = now.stream().max(java.util.Comparator.comparingDouble(Opt::value)).orElse(null);
            return best == null ? Choice.NONE : new Choice(best.id(), best.white(), best.value());
        }
        double[] score = new double[now.size() + later.size()];
        for (int i = 0; i < score.length; i++) {
            score[i] = (i < now.size() ? now.get(i) : later.get(i - now.size())).score();
        }
        int at = BotGear.roll(Bot.rng().nextDouble(), true, score);
        if (at < 0) {
            return Choice.NONE;
        }
        Opt o = at < now.size() ? now.get(at) : later.get(at - now.size());
        return new Choice(o.id(), o.white(), o.value(), at >= now.size());
    }

    /** Every scroll he could put on this piece's next slot with what it is worth and costs him. */
    private static List<Opt> options(Me me, Piece p, Market mk, Dials d, Map<Integer, Integer> owned, long mesos, Set<Integer> ids, double means, int failed) {
        Score now = score(me);
        double slotWorth = 0;
        for (int id : ids) {
            Scroll s = usable(mk, owned, mesos, id, p);
            if (s != null && s.success() == 100 && s.cursed() == 0) {
                slotWorth = Math.max(slotWorth, means * worth(now, score(me, p, p.scrolled(s.gain()))) - mk.price().getOrDefault(id, 0L));
            }
        }
        List<Opt> out = new ArrayList<>();
        for (int id : ids) {
            Scroll s = usable(mk, owned, mesos, id, p);
            if (s == null) {
                continue;
            }
            long cost = mk.price().getOrDefault(id, 0L);
            long cash = owned.getOrDefault(id, 0) > 0 ? 0 : cost;
            if (s.cursed() > 0 && p.slot() == -11 && mesos - cash < mk.reWeapon()) {
                continue; // owner: never blow up his only weapon with no money for another
            }
            double f = d.felt(s.success() / 100.0);
            double lose = (1 - f) * d.lossW() * (1 + failed);
            double gain = f * d.gainW() * means * worth(now, score(me, p, p.scrolled(s.gain())));
            double curse = lose * s.cursed() / 100.0 * p.value();
            double slot = lose * Math.min(slotWorth, p.value());
            long wp = mk.price().getOrDefault(ItemId.WHITE_SCROLL, 0L);
            boolean haveWhite = owned.getOrDefault(ItemId.WHITE_SCROLL, 0) > 0;
            boolean white = s.success() < 100 && (haveWhite || mk.shop().contains(ItemId.WHITE_SCROLL) && cash + wp <= mesos) && slot > wp;
            out.add(new Opt(id, white, gain, cost + curse + (white ? wp : slot)));
        }
        return out;
    }

    /** owner: the clean slate (owned, or for sale within his mesos) that nets most: felt odds x what the slot back nets - its price - felt failure x loss weight x curse x the item. */
    private static Choice slate(Market mk, Map<Integer, Integer> owned, long mesos, Piece p, Dials d, double slotNet) {
        if (slotNet <= 0) {
            return Choice.NONE;
        }
        Choice best = Choice.NONE;
        Set<Integer> ids = new TreeSet<>(owned.keySet());
        ids.addAll(mk.price().keySet());
        for (int id : ids) {
            BotSlots.Slate s = mk.slates().apply(id);
            boolean has = owned.getOrDefault(id, 0) > 0;
            if (s == null || !has && mk.price().getOrDefault(id, Long.MAX_VALUE) > mesos) { // not held: bought at a shop or from players at its market price
                continue;
            }
            double f = d.felt(s.success() / 100.0);
            double v = f * slotNet - mk.price().getOrDefault(id, 0L) - (1 - f) * d.lossW() * s.cursed() / 100.0 * p.value();
            if (v > best.value()) {
                best = new Choice(id, false, v);
            }
        }
        return best;
    }

    /** The scroll if he would consider it on this item (fits, has or can buy it, not chaos), else null. */
    private static Scroll usable(Market mk, Map<Integer, Integer> owned, long mesos, int id, Piece p) {
        Scroll s = mk.info().apply(id);
        if (s == null || s.chaos() || !mk.fits().test(id, p.id())) {
            return null;
        }
        boolean has = owned.getOrDefault(id, 0) > 0;
        return has || mk.shop().contains(id) && mk.price().containsKey(id) && mk.price().get(id) <= mesos ? s : null;
    }

    /** An owned chaos scroll for this item that feels worth using, or 0. */
    private static int chaosFor(Market mk, Map<Integer, Integer> owned, Piece p, Me me, Dials d, double means) {
        int attack = me.mage() ? p.stats().matk() : p.stats().watk();
        if (!damageSlot(p.slot()) || attack <= 0) {
            return 0;
        }
        for (var e : new TreeSet<>(owned.keySet())) {
            Scroll s = mk.info().apply(e);
            if (s != null && s.chaos() && owned.get(e) > 0 && mk.fits().test(e, p.id()) && chaosValue(mk, p, me, d, means, e) > 0) {
                return e;
            }
        }
        return 0;
    }

    /** owner: chaos moves the attack stat up or down by about half its range, equally often: felt x (half the gain, weighted, less half the loss, weighted) - price. */
    private static double chaosValue(Market mk, Piece p, Me me, Dials d, double means, int id) {
        int a = Math.max(1, mk.chaosRange() / 2);
        boolean mage = me.mage();
        int attack = mage ? p.stats().matk() : p.stats().watk();
        int down = Math.min(a, attack);
        Score now = score(me);
        double up = means * worth(now, score(me, p, p.scrolled(mage ? new Stats(0, 0, 0, 0, 0, a, 0, 0, 0, 0) : new Stats(0, 0, 0, 0, a, 0, 0, 0, 0, 0))));
        double lose = Math.abs(means * worth(now, score(me, p, p.scrolled(mage ? new Stats(0, 0, 0, 0, 0, -down, 0, 0, 0, 0) : new Stats(0, 0, 0, 0, -down, 0, 0, 0, 0, 0)))));
        return d.felt(mk.info().apply(id).success() / 100.0) * (0.5 * d.gainW() * up - 0.5 * d.lossW() * lose) - mk.price().getOrDefault(id, 0L);
    }

    /** Scroll data from Item.wz, null for anything that is not a plain stat or chaos scroll with known odds. */
    private static final Map<Integer, java.util.Optional<Scroll>> SCROLLS = new java.util.concurrent.ConcurrentHashMap<>();

    static Scroll scroll(int id) {
        return id / 10000 == 204 && BotItems.exists(id) ? SCROLLS.computeIfAbsent(id, k -> java.util.Optional.ofNullable(read(k))).orElse(null) : null;
    }

    /** Item.wz data only, so kept per id. */
    private static Scroll read(int id) {
        Map<String, Integer> m = !ItemConstants.isCleanSlate(id) && !ItemConstants.isModifierScroll(id) ? ItemInformationProvider.getInstance().getEquipStats(id) : null;
        if (m == null || m.get("success") == 0) {
            return null;
        }
        Stats g = new Stats(m.getOrDefault("STR", 0), m.getOrDefault("DEX", 0), m.getOrDefault("INT", 0), m.getOrDefault("LUK", 0), m.getOrDefault("PAD", 0),
                m.getOrDefault("MAD", 0), m.getOrDefault("PDD", 0), m.getOrDefault("MDD", 0), m.getOrDefault("ACC", 0), m.getOrDefault("EVA", 0));
        return new Scroll(id, m.get("success"), m.get("cursed"), m.get("randstat") > 0, g);
    }

    /** The server's own checks: the scroll's item list when it has one, the scroll class vs the equip class (chaos fits anything). */
    static boolean scrollFits(int scrollId, int equipId) {
        List<Integer> reqs = ItemInformationProvider.getInstance().getScrollReqs(scrollId);
        return (reqs.isEmpty() || reqs.contains(equipId)) && (ItemConstants.isChaosScroll(scrollId) || ScrollHandler.canScroll(scrollId, equipId));
    }

    /** Scrolls to use now, paid from his stake of what is left over his supplies reserve: prices = Tulcus / Inkwell stock (id -> mesos). */
    static List<Step> plan(Character c, List<Mob> mobs, Dials d, Map<Integer, Long> prices) {
        Me me = me(c, mobs);
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(piece((Equip) it, it.getPosition(), me, 0, false));
        }
        Map<Integer, Integer> owned = new HashMap<>();
        for (Item it : c.getInventory(InventoryType.USE)) {
            owned.merge(it.getItemId(), (int) it.getQuantity(), Integer::sum);
        }
        owned.keySet().removeIf(id -> id / 10000 != 204 && id != ItemId.WHITE_SCROLL);
        Map<Integer, Integer> failed = new HashMap<>();
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            Equip e = (Equip) it;
            Map<String, Integer> st = ii.getEquipStats(e.getItemId());
            int f = st == null ? 0 : st.getOrDefault("tuc", 0) + e.getVicious() - e.getUpgradeSlots() - e.getLevel();
            if (f > 0) {
                failed.put((int) e.getPosition(), f);
            }
        }
        Map<Integer, Long> price = new HashMap<>(prices);
        for (int id : owned.keySet()) {
            price.merge(id, market(id), Math::min); // using his own gives up what players pay for it, not the store's price
        }
        if (!failed.isEmpty()) {
            for (int id : new int[]{ItemId.CLEAN_SLATE_1, ItemId.CLEAN_SLATE_3, ItemId.CLEAN_SLATE_5, ItemId.CLEAN_SLATE_20}) {
                if (BotItems.exists(id)) {
                    price.computeIfAbsent(id, BotScrolls::market);
                }
            }
        }
        long stake = d.stake(Math.max(0, c.getMeso() - BotPlan.reserve(c)));
        Map<Integer, Span> span = new HashMap<>();
        if (savvy(c.getId()) != Savvy.CARELESS) { // careless: scrolls what he drops next level, his mistake
            span.putAll(BotGear.spans(c, me));
        }
        try { // owner: no scroll on a piece while a better base is on sale to him (an overall with 5 STR over his starter top): he buys that first
            BotGear.best(c, mobs, BotGoal.shopEquips(c)).forEach((slot, better) -> {
                if (better.price() > 0) {
                    span.put(slot, Span.BLOCKED);
                }
            });
        } catch (RuntimeException e) {
            // no channel (headless sim): no shop data
        }
        Market mk = new Market(owned, price, stake, YamlConfig.config.server.CHSCROLL_STAT_RANGE, BotScrolls::scroll, BotScrolls::scrollFits,
                new java.util.HashSet<>(prices.keySet()), reWeapon(c, me, worn), span, failed, BotSlots::slate);
        return plan(me, worn, mk, d);
    }

    /** What using an owned scroll gives up: what it sells for (trades seen, else its value). */
    static long market(int id) {
        BotWorth.Quote q = BotWorth.quote(new Item(id, (short) 0, (short) 1), null);
        return q != null && q.basis() == BotWorth.Basis.TRADES ? q.low() : BotValue.value(id);
    }

    /** What he can get it for: players' price when it trades under the store's, else the store's. */
    static long cost(int id, long store) {
        BotWorth.Quote q = BotWorth.quote(new Item(id, (short) 0, (short) 1), null);
        return q != null && q.basis() == BotWorth.Basis.TRADES ? Math.min(store, q.low()) : store;
    }

    /** Mesos he must keep to buy another weapon he can wear: 0 with a spare in his bag (or no weapon on), the cheapest one the shops he reaches sell, else everything. */
    private static long reWeapon(Character c, Me me, List<Piece> worn) {
        if (worn.stream().noneMatch(p -> p.slot() == -11)) {
            return 0;
        }
        for (Item it : c.getInventory(InventoryType.EQUIP)) {
            if (slotOf(it.getItemId()) == -11 && weaponFits(me.line(), it.getItemId() / 10000) && canWear(c, it.getItemId())) {
                return 0;
            }
        }
        long low = Long.MAX_VALUE;
        for (var e : BotGoal.shopEquips(c).entrySet()) {
            if (slotOf(e.getKey()) == -11 && weaponFits(me.line(), e.getKey() / 10000) && canWear(c, e.getKey())) {
                low = Math.min(low, e.getValue());
            }
        }
        return low;
    }
}
