package server.bot.shop;

import client.Character;

import java.util.List;
import java.util.Set;

/** Trade orders read from chat (or posted by bots as adverts), in memory, per channel and map. */
public final class BotOrders {
    public enum Side { BUY, SELL, TRADE, PRICE_CHECK }

    public enum Cat { NONE, POTION, ELIXIR, SCROLL, STAR, BULLET, ARROW, ORE, BOOK, EQUIP, WEAPON, ARMOR, UNKNOWN }

    /** ids non-empty = those items; else the category with its filters (0 = any). */
    public record Target(Set<Integer> ids, Cat cat, int job, int level, int percent, String spec) {
        public boolean fits(int itemId) {
            return ids.contains(itemId);
        }
    }

    public record Order(long id, int posterId, String posterName, boolean bot, Side side, Target target,
                        int qty, long price, boolean each, boolean openToOffers, int channel, int mapId, long at, String raw) {
    }

    private BotOrders() {
    }

    /** Parse + store; empty = not a trade line. */
    public static List<Order> post(Character poster, String text) {
        return List.of();
    }

    /** A bot's advert. */
    public static void post(Order o) {
    }

    /** What someone on that map can read. */
    public static List<Order> open(int channel, int mapId, long now) {
        return List.of();
    }

    public static void close(long id) {
    }
}
