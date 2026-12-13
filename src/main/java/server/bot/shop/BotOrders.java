package server.bot.shop;

import client.Character;

import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import server.bot.BotClock;
import server.bot.BotRoster;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** Trade orders read from chat (or posted by bots as adverts), in memory, per channel and map. */
public final class BotOrders {
    public enum Side { BUY, SELL, TRADE, PRICE_CHECK }

    public enum Cat { NONE, POTION, ELIXIR, SCROLL, STAR, BULLET, ARROW, ORE, BOOK, EQUIP, WEAPON, ARMOR, UNKNOWN }

    /** ids non-empty = those items; else the category with its filters (0 = any). */
    public record Target(Set<Integer> ids, Cat cat, int job, int level, int percent, String spec) {
        public boolean fits(int itemId) {
            if (!BotItems.exists(itemId)) {
                return false;
            }
            if (!ids.isEmpty()) {
                return ids.contains(itemId);
            }
            Integer slot = spec == null ? null : Arrays.stream(spec.split(" ")).map(SLOTS::get).filter(Objects::nonNull).findFirst().orElse(null);
            if (slot != null ? itemId / 10000 != slot : !inCat(itemId)) {
                return false;
            }
            boolean equip = itemId / 1000000 == 1;
            if (!equip && percent == 0) {
                return true;
            }
            Map<String, Integer> st = ItemInformationProvider.getInstance().getEquipStats(itemId);
            if (st == null) {
                return false;
            }
            if (percent > 0 && st.get("success") != percent) {
                return false;
            }
            if (equip) {
                int branch = job >= 100 ? job / 100 % 10 : job; // 1 warrior .. 5 pirate
                int req = st.get("reqJob");
                if (branch > 0 && req > 0 && (req & 1 << (branch - 1)) == 0) {
                    return false;
                }
                int lv = st.get("reqLevel");
                return level == 0 || lv <= level && lv >= level - LEVEL_WINDOW;
            }
            return true;
        }

        private boolean inCat(int id) {
            return switch (cat) {
                case STAR -> ItemConstants.isThrowingStar(id);
                case BULLET -> ItemConstants.isBullet(id);
                case ARROW -> ItemConstants.isArrow(id);
                case SCROLL -> id / 10000 == 204;
                case ELIXIR -> ItemConstants.isPotion(id) && elixir(id);
                case POTION -> ItemConstants.isPotion(id) && !elixir(id);
                case ORE -> id / 1000 >= 4010 && id / 1000 <= 4021;
                case BOOK -> ItemConstants.isMasteryBook(id) || id / 10000 == 228;
                case WEAPON -> ItemConstants.isWeapon(id);
                case ARMOR -> id / 1000000 == 1 && !ItemConstants.isWeapon(id) && (id / 10000 == 100 || id / 10000 >= 104 && id / 10000 <= 110);
                case EQUIP -> id / 1000000 == 1;
                default -> false;
            };
        }

        private static boolean elixir(int id) {
            String n = ItemInformationProvider.getInstance().getName(id);
            return n != null && n.toLowerCase().contains("elixir");
        }
    }

    public record Order(long id, int posterId, String posterName, boolean bot, Side side, Target target,
                        int qty, long price, boolean each, boolean openToOffers, int channel, int mapId, long at, String raw) {
    }

    static final int LEVEL_WINDOW = 10;
    /** Slot word in Target.spec -> equip id / 10000. */
    static final Map<String, Integer> SLOTS = Map.ofEntries(
            Map.entry("helmet", 100), Map.entry("face", 101), Map.entry("eye", 102), Map.entry("earring", 103),
            Map.entry("topwear", 104), Map.entry("overall", 105), Map.entry("bottomwear", 106), Map.entry("shoe", 107),
            Map.entry("glove", 108), Map.entry("shield", 109), Map.entry("cape", 110), Map.entry("ring", 111),
            Map.entry("pendant", 112), Map.entry("belt", 113),
            Map.entry("onehandedsword", 130), Map.entry("onehandedaxe", 131), Map.entry("onehandedbw", 132), Map.entry("dagger", 133),
            Map.entry("wand", 137), Map.entry("staff", 138), Map.entry("twohandedsword", 140), Map.entry("twohandedaxe", 141),
            Map.entry("twohandedbw", 142), Map.entry("spear", 143), Map.entry("polearm", 144), Map.entry("bow", 145),
            Map.entry("crossbow", 146), Map.entry("claw", 147), Map.entry("knuckle", 148), Map.entry("gun", 149));
    static final long EXPIRY_MS = 10 * 60_000L;
    static final int PER_POSTER = 5, PER_MAP = 200;

    private static final AtomicLong IDS = new AtomicLong();
    // insertion order = oldest first; every access is under the lock
    private static final Map<Long, Order> BOARD = new LinkedHashMap<>();
    // open() answers of one clock reading, dropped at any board change: a second's residents share one scan per map
    private static final Map<Long, List<Order>> OPEN = new java.util.HashMap<>();
    private static long openAt = -1;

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
        OPEN.clear();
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
        for (var it = BOARD.values().iterator(); it.hasNext() && now - it.next().at() >= EXPIRY_MS; ) { // oldest first: store() re-inserts
            it.remove();
            OPEN.clear();
        }
    }

    /** What someone on that map can read. */
    public static synchronized List<Order> open(int channel, int mapId, long now) {
        purge(now);
        if (now != openAt) {
            OPEN.clear();
            openAt = now;
        }
        return OPEN.computeIfAbsent((long) channel << 32 | mapId & 0xffffffffL, k -> {
            List<Order> out = new ArrayList<>();
            for (Order e : BOARD.values()) {
                if (e.channel() == channel && e.mapId() == mapId && now - e.at() < EXPIRY_MS) {
                    out.add(e);
                }
            }
            return java.util.Collections.unmodifiableList(out);
        });
    }

    public static synchronized void close(long id) {
        OPEN.clear();
        BOARD.remove(id);
    }

    static synchronized void clear() {
        OPEN.clear();
        BOARD.clear();
    }
}
