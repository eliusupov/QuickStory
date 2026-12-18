package server.bot;

import client.Character;
import client.inventory.Equip;
import client.inventory.Item;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.ItemInformationProvider;
import server.TimerManager;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Every interaction of a real player with a bot, and of bots with bots, in bot_talk (read it with docs/work-plan/BOT-LOGS.md).
 * Same path as BotEvents: callers enqueue, a timer writes multi-row inserts. A row is one thing the actor (char_id) did to or with
 * the partner (0 = everyone in earshot). Bot to bot keeps only the kinds marked compact.
 */
public final class BotTalk {
    /** Append only. The table stores the name. */
    public enum Kind {
        SAY(true),          // txt the line; note who answered (llm <intent>, rules, template, pool)
        TRADE_INVITE(false), // note why
        TRADE_ANSWER(false), // a 1 accept / 0 decline; note why
        TRADE_ITEM(false),  // a item, b qty; txt the item with its key stats
        TRADE_MESO(false),  // a mesos now in the window
        TRADE_CONFIRM(false),
        TRADE_DONE(true),   // a mesos the actor gave, b mesos the partner gave; txt what each gave
        TRADE_CANCEL(true), // a result code; note the reason
        SHOP_VISIT(false),  // partner the owner; a 1 in / 0 refused; note why
        SHOP_BUY(true),     // a item, b qty, c price; partner the owner
        SHOP_FAIL(false),   // a item; note why (sold out, no mesos, no room, closed on him)
        PARTY_INVITE(false), // note why not when refused
        PARTY_ANSWER(false), // a 1 accept / 0 decline; note why
        PARTY_LEAVE(false), // a 0 left / 1 kicked / 2 disbanded; note why
        BUDDY_INVITE(false),
        BUDDY_ANSWER(false),
        BUDDY_REMOVE(false),
        GIFT(true),         // a item, b qty: dropped for the partner
        KS(false),          // a mob; txt the damage shares
        REACT(false),       // a reaction kind, b chance %, c 1 said / 0 chance / 2 cooldown / 3 cap
        RELATION(false);    // a score change, b new score; note the event

        final boolean compact;

        Kind(boolean compact) {
            this.compact = compact;
        }
    }

    public enum Chan { MAP, WHISPER, TRADE, PARTY, BUDDY, GUILD, SHOP, WORLD }

    public record Row(long at, int charId, int partner, String kind, String chan, int map, int gch, int a, int b, int c, String txt, String note) { }

    private static final long RETAIN_MS = 14L * 24 * 3600 * 1000;
    private static final int QUEUE_MAX = 200_000;
    private static final int BATCH = 500;
    private static final Logger log = LoggerFactory.getLogger(BotTalk.class);
    private static final ConcurrentLinkedQueue<Row> QUEUE = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger SIZE = new AtomicInteger();
    private static final ThreadLocal<String> WHY = new ThreadLocal<>();
    private static final ThreadLocal<String> HOW = new ThreadLocal<>();
    private static volatile boolean on;
    private static volatile Consumer<List<Row>> writer = BotTalk::insert;

    private BotTalk() { }

    static void start() {
        on = true;
        TimerManager.getInstance().register(BotTalk::flush, 1000);
        TimerManager.getInstance().register(BotTalk::purge, 24L * 3600 * 1000, 60_000);
    }

    /** Sim seam: rows go to `out` on flush(). */
    public static void capture(Consumer<List<Row>> out) {
        writer = out == null ? BotTalk::insert : out;
        on = out != null;
    }

    /** Why the next trade, party or invite step on this thread happens (null clears it). */
    public static void why(String reason) {
        WHY.set(reason);
    }

    public static String takeWhy(String fallback) {
        String w = WHY.get();
        WHY.remove();
        return w == null ? fallback : w;
    }

    /** Who worded the next line this thread sends: "llm give", "template ACCEPT", "rules". */
    public static void how(String how) {
        HOW.set(how);
    }

    public static String takeHow(String fallback) {
        String h = HOW.get();
        HOW.remove();
        return h == null ? fallback : h;
    }

    public static boolean bot(Character c) {
        return c != null && c.getClient() instanceof BotClient;
    }

    public static void emit(Character from, Character to, Kind k, Chan chan, int a, int b, int c, String txt, String note) {
        emit(from, to, k, chan, a, b, c, () -> txt, note);
    }

    /**
     * `to` null = everyone in earshot. Rows need a bot on one side; a player's map, party or buddy line is kept when nobody is named
     * (a bot may hear it). Bot to bot: compact kinds only. The text is built after those checks.
     */
    public static void emit(Character from, Character to, Kind k, Chan chan, int a, int b, int c, Supplier<String> txt, String note) {
        if (k == Kind.SAY && from != null && to != null && bot(from) != bot(to)) {
            server.bot.shop.BotThread.said(bot(from) ? from : to, bot(from) ? to : from, chan, bot(from), txt.get());
        }
        boolean fb = bot(from), tb = bot(to);
        if (fb && to != null && !tb) {
            server.bot.brain.BotWhy.emitted(from, to, k, note, txt);
        }
        if (!on || from == null || SIZE.get() >= QUEUE_MAX) {
            return;
        }
        if (!fb && !tb && !(to == null && k == Kind.SAY && chan != Chan.TRADE) || fb && (to == null || tb) && !k.compact) {
            return;
        }
        add(from.getId(), to == null ? 0 : to.getId(), k, chan, from.getMapId(), from.getClient() == null ? 0 : from.getClient().getChannel(), a, b, c, txt.get(), note);
    }

    /** For callers that hold ids only (a relation note, a reaction). */
    public static void emit(int charId, int partner, int map, Kind k, Chan chan, int a, int b, int c, String txt, String note) {
        if (on && SIZE.get() < QUEUE_MAX) {
            add(charId, partner, k, chan, map, 0, a, b, c, txt, note);
        }
    }

    private static void add(int charId, int partner, Kind k, Chan chan, int map, int gch, int a, int b, int c, String txt, String note) {
        SIZE.incrementAndGet();
        QUEUE.add(new Row(System.currentTimeMillis(), charId, partner, k.name(), chan.name().toLowerCase(), map, gch, a, b, c, cut(txt, 255), cut(note, 100)));
    }

    private static String cut(String s, int n) {
        return s == null || s.length() <= n ? s : s.substring(0, n);
    }

    /** "2x Warrior Helmet (1002001) str+5 watk+3 slots 2" */
    public static String describe(Item it) {
        StringBuilder b = new StringBuilder();
        b.append(it.getQuantity()).append("x ").append(ItemInformationProvider.getInstance().getName(it.getItemId())).append(" (").append(it.getItemId()).append(')');
        if (it instanceof Equip e) {
            stat(b, "str", e.getStr());
            stat(b, "dex", e.getDex());
            stat(b, "int", e.getInt());
            stat(b, "luk", e.getLuk());
            stat(b, "hp", e.getHp());
            stat(b, "mp", e.getMp());
            stat(b, "watk", e.getWatk());
            stat(b, "matk", e.getMatk());
            stat(b, "wdef", e.getWdef());
            stat(b, "mdef", e.getMdef());
            stat(b, "acc", e.getAcc());
            stat(b, "avoid", e.getAvoid());
            stat(b, "speed", e.getSpeed());
            stat(b, "jump", e.getJump());
            b.append(" slots ").append(e.getUpgradeSlots());
            if (e.getLevel() > 0) {
                b.append(" scrolled ").append(e.getLevel());
            }
        }
        return b.toString();
    }

    private static void stat(StringBuilder b, String name, int v) {
        if (v != 0) {
            b.append(' ').append(name).append('+').append(v);
        }
    }

    public static String describe(List<Item> items, int mesos) {
        List<String> parts = new ArrayList<>();
        for (Item it : items) {
            parts.add(describe(it));
        }
        if (mesos > 0) {
            parts.add(String.format("%,d mesos", mesos));
        }
        return parts.isEmpty() ? "nothing" : String.join(" + ", parts);
    }

    public static void flush() {
        List<Row> rows = new ArrayList<>();
        Row r;
        while (rows.size() < 20 * BATCH && (r = QUEUE.poll()) != null) {
            rows.add(r);
        }
        SIZE.addAndGet(-rows.size());
        if (!rows.isEmpty()) {
            try {
                writer.accept(rows);
            } catch (RuntimeException e) {
                log.warn("bot_talk write failed, {} rows dropped: {}", rows.size(), e.toString());
            }
        }
    }

    private static void insert(List<Row> rows) {
        String one = "(?,?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection con = DatabaseConnection.getConnection()) {
            for (int i = 0; i < rows.size(); i += BATCH) {
                List<Row> part = rows.subList(i, Math.min(rows.size(), i + BATCH));
                String sql = "INSERT INTO bot_talk (at, char_id, partner, kind, chan, map, gch, a, b, c, txt, note) VALUES " + String.join(",", Collections.nCopies(part.size(), one));
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    int n = 1;
                    for (Row x : part) {
                        ps.setLong(n++, x.at());
                        ps.setInt(n++, x.charId());
                        ps.setInt(n++, x.partner());
                        ps.setString(n++, x.kind());
                        ps.setString(n++, x.chan());
                        ps.setInt(n++, x.map());
                        ps.setInt(n++, x.gch());
                        ps.setInt(n++, x.a());
                        ps.setInt(n++, x.b());
                        ps.setInt(n++, x.c());
                        ps.setString(n++, x.txt());
                        ps.setString(n++, x.note());
                    }
                    ps.executeUpdate();
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Same slicing as BotEvents.purge: ids grow with time. */
    static void purge() {
        long cutoff = System.currentTimeMillis() - RETAIN_MS;
        try (Connection con = DatabaseConnection.getConnection()) {
            long firstKept = Long.MAX_VALUE;
            try (PreparedStatement ps = con.prepareStatement("SELECT id FROM bot_talk WHERE at >= ? ORDER BY id LIMIT 1")) {
                ps.setLong(1, cutoff);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        firstKept = rs.getLong(1);
                    }
                }
            }
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM bot_talk WHERE id < ? LIMIT 10000")) {
                ps.setLong(1, firstKept);
                while (ps.executeUpdate() == 10000) {
                    Thread.sleep(200);
                }
            }
        } catch (SQLException e) {
            log.warn("bot_talk purge failed: {}", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
