package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.id.ItemId;
import constants.inventory.ItemConstants;
import net.server.channel.handlers.ScrollHandler;
import server.ItemInformationProvider;
import server.bot.BotClock;
import server.bot.BotEvents;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * owner: one desire for every whim: what an item does for him x how soon he uses it x his appetite, against what mesos are worth to him (his allowance).
 * Appetite = love (BotGear.Dials) x (1 + spending mood) x (1 + herd). Mood: his luck lately (windfalls, levels, scroll luck, deaths), fading with a half-life.
 * Herd: buys of the item across the market lately, fading the same way. All O(1) per event and per look; nothing runs per tick.
 */
public final class BotDesire {
    /** Mood and herd fade to half in this much play time: what happened in the last hour or so is what moves him. */
    static final long HALF_LIFE_MS = 30L * 60_000;

    private record Decay(double v, long at) {
        double now(long t) {
            return v * Math.pow(0.5, Math.max(0, t - at) / (double) HALF_LIFE_MS);
        }
    }

    private static final Map<Integer, Decay> MOOD = new ConcurrentHashMap<>();
    private static final Map<Integer, Decay> HERD = new ConcurrentHashMap<>();

    private BotDesire() {
    }

    /** From BotEvents.emit: what moves his mood or the herd; a, b, c2, d as BotEvents.Kind documents them. */
    public static void onEvent(Character c, BotEvents.Kind k, int a, int b, int c2, int d) {
        if (c == null) {
            return;
        }
        double fortune = switch (k) {
            case LEVEL -> 0.5;
            case DEATH -> -0.5;
            case SCROLL -> c2 == 1 ? 0.25 : c2 == 2 ? -0.5 : -0.1;
            case LOOT_RARE -> windfall(c2, c.getMeso());
            case SELL -> windfall(c2, c.getMeso());
            case SHOP_SALE -> windfall(d, c.getMeso());
            default -> 0;
        };
        if (fortune != 0) {
            feel(c.getId(), fortune);
        }
        switch (k) {
            case BUY -> herd(a);
            case SHOP_SALE -> herd(b);
            case TRADE -> herd(b);
            default -> {
            }
        }
    }

    /** A windfall's share of what he then holds: 0..1, so 1M is a fortune to a poor bot and nothing to a rich one. */
    static double windfall(long gained, long mesos) {
        return gained <= 0 ? 0 : gained / (double) (gained + Math.max(0, mesos));
    }

    static void feel(int id, double fortune) {
        long t = BotClock.now();
        MOOD.merge(id, new Decay(fortune, t), (o, n) -> new Decay(Math.max(-1, Math.min(1, o.now(t) + n.v())), t));
    }

    static void herd(int itemId) {
        if (itemId <= 0) {
            return;
        }
        long t = BotClock.now();
        HERD.merge(itemId, new Decay(1, t), (o, n) -> new Decay(o.now(t) + 1, t));
    }

    /** -1 (shaken) .. 1 (on a roll). */
    static double mood(int id) {
        Decay d = MOOD.get(id);
        return d == null ? 0 : d.now(BotClock.now());
    }

    /** 0..1: how much the market is buying the item lately (n / (n + 1)). */
    static double herdShare(int itemId) {
        Decay d = HERD.get(itemId);
        double n = d == null ? 0 : d.now(BotClock.now());
        return n / (n + 1);
    }

    /** owner: his appetite for a whim on this item: love x (1 + mood) x (1 + herd), 0..4. */
    static double appetite(double love, double mood, double herd) {
        return Math.max(0, love * (1 + mood) * (1 + herd));
    }

    static double appetite(Character c, int itemId) {
        return appetite(BotGear.dials(c.getId()).love(), mood(c.getId()), herdShare(itemId));
    }

    /** Most he pays on a whim: what it does for him (use, the item's worth to him) x (1 + up to HI-1 over it as appetite rises), within appetite x allowance. */
    static long limit(long use, double appetite, long allowance, long spendable) {
        if (use <= 0 || appetite <= 0) {
            return 0;
        }
        long over = Math.round(use * (1 + (BotPlan.HI - 1) * Math.min(1, appetite)));
        return Math.min(Math.min(over, Math.round(appetite * allowance)), spendable);
    }

    /** What the item does for him on a whim, in mesos (seen = its worth to him): a finer chair, gear he grows into, scrolls for later, white scrolls and slates to stock; 0 = none. */
    static long use(Character c, Item item, long seen) {
        int id = item.getItemId();
        if (id / 10000 == 301) {
            int fav = server.bot.life.BotChair.favourite(c);
            return c.getItemQuantity(id, false) == 0 && (fav == 0 || BotPrices.fair(new Item(fav, (short) 0, (short) 1)) < seen) ? seen : 0;
        }
        if (item instanceof Equip) {
            double share = BotGear.aheadShare(c, id);
            return share >= 0.5 ? Math.round(seen * share) : 0; // a piece further off is one he would sell again (BotValue.fate), so no whim buys it
        }
        if (stock(c, id) > c.getItemQuantity(id, false)) {
            return id == ItemId.WHITE_SCROLL || ItemConstants.isCleanSlate(id) ? seen : Math.round(seen * later(c, id));
        }
        return 0;
    }

    /** How many he keeps for later (0 = not one he stocks): a stat scroll for a worn piece's class up to its WZ slot count, a white scroll or clean slate up to the slots of his weapon. */
    static int stock(Character c, int id) {
        if (id / 10000 != 204 && id != ItemId.WHITE_SCROLL || ItemConstants.isChaosScroll(id)) {
            return 0;
        }
        boolean spare = id == ItemId.WHITE_SCROLL || ItemConstants.isCleanSlate(id);
        BotScrolls.Scroll sc = spare ? null : BotScrolls.scroll(id);
        if (!spare && (sc == null || sc.chaos() || !scored(sc.gain()))) {
            return 0;
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        java.util.List<Integer> reqs = spare ? java.util.List.of() : ii.getScrollReqs(id);
        int most = 0;
        for (Item w : c.getInventory(InventoryType.EQUIPPED)) {
            boolean fits = spare ? BotGear.slotOf(w.getItemId()) == -11 : ScrollHandler.canScroll(id, w.getItemId()) && (reqs.isEmpty() || reqs.contains(w.getItemId()));
            if (fits) {
                Map<String, Integer> st = ii.getEquipStats(w.getItemId());
                most = Math.max(most, st == null ? 0 : st.getOrDefault("tuc", 0));
            }
        }
        return most;
    }

    /** A gain his scroll plan scores (damage stats, accuracy, avoid); defense, speed, jump and HP scrolls are not, so they are sold, not stocked. */
    private static boolean scored(BotGear.Stats g) {
        return g.str() + g.dex() + g.intl() + g.luk() + g.watk() + g.matk() + g.acc() + g.avoid() > 0;
    }

    /** Share of a later scroll's worth to him now: the sooner the next piece of a slot it fits, the more (BotGear.aheadShare's horizon). */
    private static double later(Character c, int scrollId) {
        double best = 0;
        for (Item w : c.getInventory(InventoryType.EQUIPPED)) {
            if (ScrollHandler.canScroll(scrollId, w.getItemId())) {
                best = Math.max(best, BotGear.nextShare(c, BotGear.slotOf(w.getItemId())));
            }
        }
        return best;
    }

    /** True for an item he keeps for later rather than sells: his favourite chair, or scrolls / whites / slates within his stock. */
    public static boolean keeps(Character c, Item item) {
        int id = item.getItemId();
        if (id / 10000 == 301) {
            return id == server.bot.life.BotChair.favourite(c);
        }
        int s = stock(c, id);
        return s > 0 && c.getItemQuantity(id, false) <= s;
    }

    static void reset() {
        MOOD.clear();
        HERD.clear();
    }
}
