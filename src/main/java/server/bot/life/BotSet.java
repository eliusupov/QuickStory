package server.bot.life;

import client.Character;
import client.inventory.Item;
import server.bot.BotClock;
import server.bot.shop.BotBudget;
import server.bot.shop.BotPrices;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/** A social bot's minigame set: the cheapest of Casey's recipes by market price, its missing materials farmed or bought inside a held budget, then crafted at Casey through his script. */
public final class BotSet {
    // behaviour, not game data
    /** Share of the social, joker and fashion bots who go for a set. */
    static final double RATE = 0.2;
    /** Most of his mesos (less other holds) the missing materials may be set aside at. */
    static final double BUDGET = 0.2;
    static final long HOLD_MS = 60 * 60_000L;

    private record Goal(int recipe, Map<Integer, Integer> needs, long cap) {
    }

    private static final Object KEY = new Object();
    private static final Map<Integer, Goal> GOALS = new ConcurrentHashMap<>();
    private static final Map<Integer, Boolean> FIT = new ConcurrentHashMap<>();

    private BotSet() {
    }

    static boolean fits(Character c) {
        return FIT.computeIfAbsent(c.getId(), id -> fit.test(c));
    }

    /** Who goes for a set; tests swap it. */
    static volatile Predicate<Character> fit = c -> fit(c.getId(), BotPersona.of(c).type());

    static boolean fit(int charId, BotPersona.Archetype type) {
        return switch (type) {
            case SOCIAL, JOKER, FASHION -> new Random(charId * 0xC2B2AE3D27D4EB4FL).nextDouble() < RATE;
            default -> false;
        };
    }

    private static Map<Integer, Integer> needs(int recipe) {
        Map<Integer, Integer> m = new LinkedHashMap<>();
        if (recipe < 0) {
            m.put(BotMiniGame.MONSTER_CARD, BotMiniGame.CRAFT_CARDS);
        } else {
            m.merge(BotMiniGame.OMOK_A[recipe], BotMiniGame.CRAFT_PIECES, Integer::sum);
            m.merge(BotMiniGame.OMOK_B[recipe], BotMiniGame.CRAFT_PIECES, Integer::sum);
            m.put(BotMiniGame.ROOT, 1);
        }
        return m;
    }

    private static long price(int id) {
        return BotPrices.fair(new Item(id, (short) 0, (short) 1));
    }

    private static Map<Integer, Integer> missing(Character c, Map<Integer, Integer> needs) {
        Map<Integer, Integer> m = new HashMap<>();
        needs.forEach((id, q) -> {
            int n = q - c.getItemQuantity(id, false);
            if (n > 0) {
                m.put(id, n);
            }
        });
        return m;
    }

    private static long cost(Map<Integer, Integer> m) {
        return m.entrySet().stream().mapToLong(e -> price(e.getKey()) * e.getValue()).sum();
    }

    private static boolean hasSet(Character c) {
        return BotMiniGame.omokSet(c) >= 0 || c.haveItem(BotMiniGame.CARDS);
    }

    /** His goal, set aside at what its missing materials cost (capped at BUDGET of his free mesos); null when he is no fit, has a set already, or the goal is done. */
    private static synchronized Goal goal(Character c) {
        int id = c.getId();
        Goal g = GOALS.get(id);
        if (g == null && (hasSet(c) || !fits(c))) {
            return null;
        }
        if (g != null && hasSet(c)) {
            end(c);
            return null;
        }
        if (g == null) {
            int best = -1;
            long low = cost(needs(-1));
            for (int i = 0; i < BotMiniGame.OMOK_A.length; i++) {
                long k = cost(needs(i));
                if (k < low) {
                    best = i;
                    low = k;
                }
            }
            long free = c.getMeso() - (BotBudget.held(id) - BotBudget.held(id, KEY));
            g = new Goal(best, needs(best), Math.round(BUDGET * Math.max(0, free)));
            GOALS.put(id, g);
        }
        BotBudget.hold(id, KEY, Math.min(cost(missing(c, g.needs())), g.cap()), BotClock.now() + HOLD_MS);
        return g;
    }

    private static void end(Character c) {
        GOALS.remove(c.getId());
        BotBudget.release(c.getId(), KEY);
    }

    /** His goal as last set; a bot who is no fit costs one map lookup. */
    private static Goal active(Character c) {
        Goal g = GOALS.get(c.getId());
        return g != null || !fits(c) ? g : goal(c);
    }

    /** A material of his goal is kept, not sold to an NPC. */
    public static boolean holds(Character c, Item item) {
        Goal g = active(c);
        return g != null && g.needs().containsKey(item.getItemId());
    }

    /** Most he pays for this stall listing (total for qty) when it is a material he still lacks: the market's top of the band, inside what is set aside and his mesos; 0 otherwise. */
    public static long limit(Character c, Item item, int qty) {
        Goal g = active(c) == null ? null : goal(c);
        if (g == null || !g.needs().containsKey(item.getItemId()) || missing(c, g.needs()).getOrDefault(item.getItemId(), 0) < qty) {
            return 0;
        }
        return Math.min(Math.min(BotBudget.held(c.getId(), KEY), c.getMeso()), BotPrices.range(item).ceil() * qty);
    }

    /** He holds every material of his goal. */
    public static boolean ready(Character c) {
        Goal g = goal(c);
        return g != null && missing(c, g.needs()).isEmpty();
    }

    /** Ready, in the Henesys area and not yet at Casey's map. */
    static boolean due(Character c) {
        return c.getMapId() / 1_000_000 == BotMiniGame.TABLE_MAP / 1_000_000 && c.getMapId() != BotMiniGame.TABLE_MAP && ready(c);
    }

    /** Crafts the goal's set through Casey's script; true when the set is in the bag. The mesos for the materials were set aside until now. */
    public static boolean craft(Character c) {
        Goal g = goal(c);
        if (g == null || !missing(c, g.needs()).isEmpty() || !BotMiniGame.craft(c, g.recipe()) || !hasSet(c)) {
            return false;
        }
        end(c);
        return true;
    }

    public static void reset() {
        GOALS.clear();
        FIT.clear();
    }
}
