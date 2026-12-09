package server.bot.shop;

import client.Character;

import server.bot.BotClock;
import server.bot.BotRoster;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** Trade orders read from chat (or posted by bots as adverts), in memory, per channel and map. */
public final class BotOrders {
    public enum Side { BUY, SELL, TRADE, PRICE_CHECK }

    public enum Cat { NONE, POTION, ELIXIR, SCROLL, STAR, BULLET, ARROW, ORE, BOOK, EQUIP, WEAPON, ARMOR, UNKNOWN }

    /** ids non-empty = those items; else the category with its filters (0 = any). */
    /** ids non-empty = those items; else the category with its filters (0 = any). */
    public record Target(Set<Integer> ids, Cat cat, int job, int level, int percent, String spec) {
        public boolean fits(int itemId) {
            if (!ids.isEmpty()) {
                return ids.contains(itemId);
            }
            return switch (cat) {
                case STAR -> constants.inventory.ItemConstants.isThrowingStar(itemId);
                case BULLET -> constants.inventory.ItemConstants.isBullet(itemId);
                case ARROW -> constants.inventory.ItemConstants.isArrow(itemId);
                case SCROLL -> itemId / 10000 == 204;
                case POTION -> itemId / 10000 == 200;
                case ORE -> itemId / 1000 >= 4010 && itemId / 1000 <= 4021;
                case EQUIP -> itemId / 1000000 == 1;
                default -> false;
            };
        }
    }

    public record Order(long id, int posterId, String posterName, boolean bot, Side side, Target target,
                        int qty, long price, boolean each, boolean openToOffers, int channel, int mapId, long at, String raw) {
    }

    static final long EXPIRY_MS = 10 * 60_000L;
    static final int PER_POSTER = 5, PER_MAP = 200;

    private static final AtomicLong IDS = new AtomicLong();
    // insertion order = oldest first; every access is under the lock
    private static final Map<Long, Order> BOARD = new LinkedHashMap<>();

    private BotOrders() {
    }

    /** Parse + store; empty = not a trade line. */
    public static List<Order> post(Character poster, String text) {
        List<Order> out = new ArrayList<>();
        for (Order o : BotTradeParse.parse(text, true)) {
            Order p = new Order(0, poster.getId(), poster.getName(), BotRoster.BOTS.containsKey(poster.getId()), o.side(), o.target(),
                    o.qty(), o.price(), o.each(), o.openToOffers(), poster.getClient().getChannel(), poster.getMapId(), 0, o.raw());
            out.add(store(p));
        }
        return out;
    }

    /** A bot's advert. */
    public static void post(Order o) {
        store(o);
    }

    private static synchronized Order store(Order o) {
        long now = BotClock.now();
        purge(now);
        Order same = null;
        for (Order e : BOARD.values()) {
            if (e.posterId() == o.posterId() && e.side() == o.side() && e.target().equals(o.target())
                    && e.channel() == o.channel() && e.mapId() == o.mapId()) {
                same = e;
                break;
            }
        }
        long id = same != null ? same.id() : IDS.incrementAndGet();
        Order n = new Order(id, o.posterId(), o.posterName(), o.bot(), o.side(), o.target(), o.qty(), o.price(), o.each(),
                o.openToOffers(), o.channel(), o.mapId(), now, o.raw());
        BOARD.remove(id);
        BOARD.put(id, n);
        trim(n.posterId(), -1, -1, PER_POSTER);
        trim(-1, n.channel(), n.mapId(), PER_MAP);
        return n;
    }

    private static void trim(int poster, int channel, int map, int cap) {
        List<Long> mine = new ArrayList<>();
        for (Order e : BOARD.values()) {
            if (poster >= 0 ? e.posterId() == poster : e.channel() == channel && e.mapId() == map) {
                mine.add(e.id());
            }
        }
        for (int i = 0; i < mine.size() - cap; i++) {
            BOARD.remove(mine.get(i));
        }
    }

    private static void purge(long now) {
        BOARD.values().removeIf(e -> now - e.at() >= EXPIRY_MS);
    }

    /** What someone on that map can read. */
    public static synchronized List<Order> open(int channel, int mapId, long now) {
        purge(now);
        List<Order> out = new ArrayList<>();
        for (Order e : BOARD.values()) {
            if (e.channel() == channel && e.mapId() == mapId) {
                out.add(e);
            }
        }
        return out;
    }

    public static synchronized void close(long id) {
        BOARD.remove(id);
    }

    static synchronized void clear() {
        BOARD.clear();
    }
}
