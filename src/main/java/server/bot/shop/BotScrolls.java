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

import java.util.ArrayList;
import java.util.HashMap;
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

    record Step(int scroll, int slot, boolean white) {
    }

    /** What he can use: scrolls owned (id -> count), shop prices (id -> mesos; also the opportunity price of an owned one), his mesos, the server's chaos stat range, scroll data, fit test (scroll id, equip id). */
    record Market(Map<Integer, Integer> owned, Map<Integer, Long> price, long mesos, int chaosRange, IntFunction<Scroll> info, BiPredicate<Integer, Integer> fits) {
    }

    private static boolean damageSlot(int slot) {
        return slot == -11 || slot == -8;
    }

    private static int rank(int slot) {
        return slot == -11 ? 0 : slot == -8 ? 1 : 2;
    }

    /**
     * Ordered scrolls to use on worn items with slots left: weapon, gloves, then the rest. Per item, best expected value first (success x gain in mesos, minus price,
     * minus the failure cost: the slot (kept with a white scroll, which is spent either way) and the curse chance x the item's value), assuming each one succeeds.
     * A slot's worth is what a safe 100% scroll would net there. Chaos (no gain of its own, +-range on every stat above 0, stats at 0 never move) goes only into
     * weapon / glove slots nothing better wants, and never while the attack stat is 0.
     */
    static List<Step> plan(Me me, List<Piece> worn, Market mk, Play play) {
        List<Step> out = new ArrayList<>();
        Map<Integer, Integer> owned = new HashMap<>(mk.owned());
        long mesos = mk.mesos();
        // owner: a lv20 bot bought six 100k scrolls for a 5k claw: a gain is worth its share of what he owns (all of it for double damage), not a flat sum at every level
        double means = Math.max(1e-3, Math.min(1, mesos / (double) BotGear.MESOS_PER_FULL_DAMAGE));
        List<Piece> order = new ArrayList<>(worn);
        order.sort((x, y) -> Integer.compare(rank(x.slot()), rank(y.slot())));
        Set<Integer> ids = new TreeSet<>(mk.owned().keySet());
        ids.addAll(mk.price().keySet());
        ids.remove(ItemId.WHITE_SCROLL);
        for (Piece p : order) {
            int chaosUsed = 0;
            while (p.slots() > 0) {
                Score now = score(me);
                double slotWorth = 0;
                for (int id : ids) {
                    Scroll s = usable(mk, owned, mesos, id, p, play);
                    if (s != null && s.success() == 100 && s.cursed() == 0) {
                        slotWorth = Math.max(slotWorth, means * worth(now, score(me, p, p.scrolled(s.gain()))) - mk.price().getOrDefault(id, 0L));
                    }
                }
                double bestEv = 0;
                int bestId = 0;
                boolean bestWhite = false;
                for (int id : ids) {
                    Scroll s = usable(mk, owned, mesos, id, p, play);
                    if (s == null) {
                        continue;
                    }
                    long cost = mk.price().getOrDefault(id, 0L);
                    long cash = owned.getOrDefault(id, 0) > 0 ? 0 : cost;
                    double succ = s.success() / 100.0;
                    double ev = succ * means * worth(now, score(me, p, p.scrolled(s.gain()))) - cost - (1 - succ) * s.cursed() / 100.0 * p.value();
                    double plain = ev - (1 - succ) * slotWorth;
                    long wp = mk.price().getOrDefault(ItemId.WHITE_SCROLL, 0L);
                    boolean haveWhite = owned.getOrDefault(ItemId.WHITE_SCROLL, 0) > 0;
                    boolean white = play.white && succ < 1 && p.level() >= WHITE_MIN_LEVEL
                            && (haveWhite || mk.price().containsKey(ItemId.WHITE_SCROLL) && cash + wp <= mesos) && ev - wp > plain;
                    double v = white ? ev - wp : plain;
                    if (v > bestEv) {
                        bestEv = v;
                        bestId = id;
                        bestWhite = white;
                    }
                }
                int chaos = bestId == 0 ? chaosFor(mk, owned, p, me, play, chaosUsed) : 0;
                if (bestId == 0 && chaos == 0) {
                    break;
                }
                int use = bestId != 0 ? bestId : chaos;
                Scroll s = mk.info().apply(use);
                if (owned.getOrDefault(use, 0) > 0) {
                    owned.merge(use, -1, Integer::sum);
                } else {
                    mesos -= mk.price().get(use);
                }
                if (bestWhite) {
                    if (owned.getOrDefault(ItemId.WHITE_SCROLL, 0) > 0) {
                        owned.merge(ItemId.WHITE_SCROLL, -1, Integer::sum);
                    } else {
                        mesos -= mk.price().get(ItemId.WHITE_SCROLL);
                    }
                }
                out.add(new Step(use, p.slot(), bestWhite));
                chaosUsed += bestId == 0 ? 1 : 0;
                Piece next = p.scrolled(s.gain());
                me = me.swap(p, next);
                p = next;
            }
        }
        return out;
    }

    /** The scroll if he would consider it on this item (fits, has or can buy it, within his risk appetite, not chaos), else null. */
    private static Scroll usable(Market mk, Map<Integer, Integer> owned, long mesos, int id, Piece p, Play play) {
        Scroll s = mk.info().apply(id);
        if (s == null || s.chaos() || !mk.fits().test(id, p.id()) || s.success() < play.minSuccess || s.cursed() > 0 && !play.cursed) {
            return null;
        }
        boolean has = owned.getOrDefault(id, 0) > 0;
        return has || mk.price().containsKey(id) && mk.price().get(id) <= mesos ? s : null;
    }

    /** An owned chaos scroll for this item, or 0. */
    private static int chaosFor(Market mk, Map<Integer, Integer> owned, Piece p, Me me, Play play, int used) {
        int attack = me.mage() ? p.stats().matk() : p.stats().watk();
        if (!damageSlot(p.slot()) || attack <= 0 || used > 0 && !play.dumpChaos
                || play.waryChaos && (p.chaosWorse() || attack <= mk.chaosRange())) {
            return 0;
        }
        for (var e : new TreeSet<>(owned.keySet())) {
            Scroll s = mk.info().apply(e);
            if (s != null && s.chaos() && owned.get(e) > 0 && mk.fits().test(e, p.id())) {
                return e;
            }
        }
        return 0;
    }

    /** Scroll data from Item.wz, null for anything that is not a plain stat or chaos scroll with known odds. */
    static Scroll scroll(int id) {
        Map<String, Integer> m = id / 10000 == 204 && BotItems.exists(id) && !ItemConstants.isCleanSlate(id) && !ItemConstants.isModifierScroll(id)
                ? ItemInformationProvider.getInstance().getEquipStats(id) : null;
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

    /** Scrolls to use now, paid from what is left over his supplies reserve: prices = Tulcus / Inkwell stock (id -> mesos). chaosWorse = worn slots where his last chaos made the item worse. */
    static List<Step> plan(Character c, List<Mob> mobs, Play play, Map<Integer, Long> prices, Set<Integer> chaosWorse) {
        Me me = me(c, mobs);
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(piece((Equip) it, it.getPosition(), me, 0, chaosWorse.contains((int) it.getPosition())));
        }
        Map<Integer, Integer> owned = new HashMap<>();
        for (Item it : c.getInventory(InventoryType.USE)) {
            owned.merge(it.getItemId(), (int) it.getQuantity(), Integer::sum);
        }
        owned.keySet().removeIf(id -> id / 10000 != 204 && id != ItemId.WHITE_SCROLL);
        Market mk = new Market(owned, prices, Math.max(0, c.getMeso() - BotPlan.reserve(c)), YamlConfig.config.server.CHSCROLL_STAT_RANGE, BotScrolls::scroll, BotScrolls::scrollFits);
        return plan(me, worn, mk, play);
    }
}
