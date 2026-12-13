package server.bot.shop;

import client.Character;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotRoster;
import server.bot.shop.BotOrders.Order;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** What the bots decided about a real player's ad: a bot_event AD row per decision, one console line per ad once the bots had their say. */
public final class BotAdLog {
    public static final int IGNORE = 0, WHISPER = 1, WALK = 2, INVITE = 3, UNPARSED = 4;
    static final long SUMMARY_MS = 45_000;
    private static final Pattern LOOKS_LIKE_AD = Pattern.compile("(?i)^\\W*(?:[sbt]\\s*[>)]|(?:wts|wtb|wtt|selling|buying|trading|lf|pc)\\b).*");
    private static final Logger log = LoggerFactory.getLogger("ad");

    private static final class Tally {
        final Order order;
        final String player, parsed;
        final long at, value;
        final int heard;
        boolean printed;
        final Map<Integer, String> by = new ConcurrentHashMap<>(); // bot id -> reaction or ignore reason
        final Map<Integer, String> names = new ConcurrentHashMap<>();

        Tally(Order order, String player, String parsed, long value, int heard, long at) {
            this.order = order;
            this.player = player;
            this.parsed = parsed;
            this.value = value;
            this.heard = heard;
            this.at = at;
        }
    }

    private static final Map<Long, Tally> TALLIES = new ConcurrentHashMap<>();

    private BotAdLog() {
    }

    /** A player's map-chat line: `posted` is what it parsed to (empty = not understood). */
    static void posted(Character player, String text, List<Order> posted) {
        long now = BotClock.now();
        int heard = 0;
        for (server.bot.Bot b : BotRoster.bots()) {
            heard += b.bot != null && b.bot != player && b.bot.getMap() == player.getMap() ? 1 : 0;
        }
        if (posted.isEmpty()) {
            if (heard > 0 && looksLikeAd(text)) {
                BotEvents.emit(player, BotEvents.Kind.AD, player.getId(), 0, UNPARSED, 0, "unparsed: " + text);
                log.info("[ad] {} \"{}\": unparsed, heard {}", player.getName(), text, heard);
            }
            return;
        }
        for (Order o : posted) {
            long value = value(player, o);
            String parsed = (o.target().ids().isEmpty() ? o.target().cat().name().toLowerCase() : item(o.target().ids().iterator().next()))
                    + " x" + Math.max(1, o.qty()) + (o.price() > 0 ? " @" + BotTradeChat.fmt(o.price()) + (o.each() ? " ea" : "") : " no price");
            TALLIES.put(o.id(), new Tally(o, player.getName(), parsed, value, heard, now));
            BotEvents.emit(player, BotEvents.Kind.AD, player.getId(), firstId(o), IGNORE, (int) Math.min(Integer.MAX_VALUE, o.price()),
                    "posted " + o.side() + " " + parsed + " heard " + heard + " value " + BotTradeChat.fmt(value));
        }
    }

    /** Every megaphone a real player sends, word for word, and what the bots made of it. o null = not an ad. */
    static void megaphone(Character player, String text, Order o, int able, int answered) {
        if (o == null) {
            log.info("[mega] {} \"{}\": not an ad", player.getName(), text);
            return;
        }
        String parsed = (o.target().ids().isEmpty() ? o.target().cat().name().toLowerCase() : item(o.target().ids().iterator().next()))
                + " x" + Math.max(1, o.qty()) + (o.price() > 0 ? " @" + BotTradeChat.fmt(o.price()) : " no price");
        log.info("[mega] {} \"{}\": {} {}, {} bots could fill it, {} answered", player.getName(), text, o.side(), parsed, able, answered);
        BotEvents.emit(player, BotEvents.Kind.AD, player.getId(), firstId(o), IGNORE, (int) Math.min(Integer.MAX_VALUE, o.price()),
                "megaphone " + o.side() + " " + parsed + " able " + able + " answered " + answered);
    }

    static boolean looksLikeAd(String text) {
        return LOOKS_LIKE_AD.matcher(text).matches();
    }

    /** The summary line of every ad on the board now, printed or not. */
    static List<String> lines() {
        return TALLIES.values().stream().map(BotAdLog::line).toList();
    }

    static boolean live() {
        return !TALLIES.isEmpty();
    }

    /** `bot` reacted (WHISPER, WALK, INVITE) to a board order. */
    static void reacted(Order o, Character bot, int what, String note) {
        decide(o, bot, what, note);
    }

    /** `bot` let a board order pass. */
    static void ignored(Order o, Character bot, String why) {
        decide(o, bot, IGNORE, why);
    }

    /** Orders he cannot look at now. */
    static void busy(Character bot, List<Order> open, String why) {
        for (Order o : open) {
            Tally t = TALLIES.get(o.id());
            if (t != null && !t.by.containsKey(bot.getId())) {
                decide(o, bot, IGNORE, "busy: " + why);
            }
        }
    }

    private static void decide(Order o, Character bot, int what, String note) {
        Tally t = TALLIES.get(o.id());
        if (t == null) {
            return;
        }
        String now = what == IGNORE ? "ignored:" + note : note;
        if (now.equals(t.by.put(bot.getId(), now))) {
            return;
        }
        t.names.put(bot.getId(), bot.getName());
        BotEvents.emit(bot, BotEvents.Kind.AD, o.posterId(), firstId(o), what, (int) Math.min(Integer.MAX_VALUE, o.price()), note);
    }

    /** Prints the line of every ad whose bots had their say, drops the old ones. */
    static void flush(long now) {
        for (Tally t : TALLIES.values()) {
            if (!t.printed && now - t.at >= SUMMARY_MS) {
                t.printed = true;
                log.info(line(t));
            }
            if (now - t.at >= BotOrders.EXPIRY_MS) {
                TALLIES.remove(t.order.id());
            }
        }
    }

    static String line(Tally t) {
        List<String> did = new ArrayList<>();
        Map<String, Integer> why = new TreeMap<>();
        int ignored = 0;
        for (Map.Entry<Integer, String> e : t.by.entrySet()) {
            if (e.getValue().startsWith("ignored:")) {
                why.merge(e.getValue().substring(8), 1, Integer::sum);
                ignored++;
            } else {
                did.add(t.names.get(e.getKey()) + " " + e.getValue());
            }
        }
        StringBuilder sb = new StringBuilder("[ad] ").append(t.player).append(" \"").append(t.order.raw()).append("\": parsed ").append(t.parsed)
                .append(", value ").append(BotTradeChat.fmt(t.value)).append(", heard ").append(t.heard)
                .append(", reacted ").append(did.size()).append(did.isEmpty() ? "" : " (" + String.join(", ", did) + ")");
        if (ignored > 0) {
            sb.append(", ignored ").append(ignored).append(": ");
            sb.append(String.join(", ", why.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).toList()));
        }
        int rest = t.heard - did.size() - ignored;
        return sb.append(rest > 0 ? ", " + rest + " not looking" : "").toString();
    }

    private static int firstId(Order o) {
        return o.target().ids().isEmpty() ? 0 : o.target().ids().iterator().next();
    }

    private static String item(int itemId) {
        String n = server.ItemInformationProvider.getInstance().getName(itemId);
        return n == null ? "item " + itemId : n.toLowerCase();
    }

    /** What the item is worth by the market (fair), for the whole quantity; 0 for a generic order. */
    private static long value(Character player, Order o) {
        int id = firstId(o);
        if (id == 0) {
            return 0;
        }
        int qty = Math.max(1, o.qty());
        client.inventory.Item it = BotEcon.item(id, qty);
        return Math.round(BotPrices.fair(it) * BotPlan.units(player, id, qty));
    }

    static void clear() {
        TALLIES.clear();
    }
}
