package server.bot;

import client.Character;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.TimerManager;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * What the residents do, one row per rare thing and one summary row per minute, in the bot_event table. Ticks only enqueue; a timer
 * writes the queue in multi-row inserts. The meaning of a, b, c, d is per kind (see the comment on each).
 */
public final class BotEvents {
    /** Append only: the table stores the ordinal. */
    public enum Kind {
        LOGIN, // a level, b job, c mesos, d nx
        LOGOUT, // a reason
        ACTIVITY, // a from, b to, c reason, d pace x1000
        MAP, // a from map, b via (Via)
        TRAIN_PICK, // a map, b score, c candidates
        STUCK, // a x, b y, c ms, d platform
        NAV_FAIL, // a from platform, b to platform
        LEVEL, // a level, b minutes since the last level, c exp/h
        JOB, // a job
        AP, // a stat, b value
        SP, // a skill, b level
        DEATH, // a killer mob, b max hp, c hp pots left, d mp pots left
        BIG_HIT, // a mob, b damage, c percent of max hp
        LOOT_RARE, // a item, b qty, c value
        BUY, // a item, b qty, c total
        SELL, // a item, b qty, c total
        SCROLL, // a scroll, b equip, c result (0 fail, 1 ok, 2 boom), d slots left
        EQUIP, // a new item, b old item, c slot
        TRADE, // a partner, b item, c qty, d mesos; txt the haggle
        SHOP_OPEN,
        SHOP_SALE, // a buyer, b item, c qty, d price
        CASH_BUY, // a item, b nx
        CHAT_IN, // a speaker, b channel; txt the text
        CHAT_OUT, // a channel; txt the text
        PARTY, // a 1 join / 0 leave, b leader
        BUDDY, // a 1 add / 0 remove, b char
        SOCIAL, // a player, b intent, c answered
        ERROR, // txt exception class:line
        FARM, // per minute: a kills, b exp, c mesos looted, d items looted
        COMBAT, // per minute: a dealt, b taken, c hp pots used, d mp pots used; txt mode | plan | target when he dealt 0 but was hit
        SKILL, // per minute and skill: a skill, b casts, c mp spent, d hits
        SNAPSHOT, // per 10 minutes: a level, b mesos, c pots left (hp << 16 | mp), d free slots (equip, use, setup, etc one byte each)
        MOVE, // per 5 minutes (not per minute): a jumps; b climbs, c direction flips, d portal uses are not counted yet
        IDLE, // a ms, b mode
        REJECT, // a opcode, b reason
        AUTOBAN, // a type, b points
        KS, // a mob, b other player
        NEAR, // a player, b map, c minutes, d fought
        WANT, // a item, b price, c mesos
        OUT, // a kind (0 hp pots, 1 mp pots, 2 ammo, 3 space)
        LLM, // a latency ms, b retries, c usable
        PERF, // per minute: a tick ms total, b worst tick ms
        ERRAND, // a 0 gacha / 1 taxi / 2 pet / 3 salon, b item or map (salon: coupon), c cost (salon: new hair/face/skin id), d npc
        SHOP_LIST, // per listed item: a item, b qty, c ask, d fair; txt "mistake" when one
        SHOP_LOOK, // a stall owner, b item bought or 0, c reason, d channel
        AD // a real player, b item, c 0 ignore / 1 whisper / 2 walk / 3 invite / 4 unparsed, d price; txt the reason or the ad
    }

    public enum Via { PORTAL, GOTO, BOAT, FOLLOW, DEATH, WARP }

    public record Row(int charId, long at, int kind, int map, int a, int b, int c, int d, String txt) { }

    static final long RETAIN_MS = 14L * 24 * 3600 * 1000;
    private static final int QUEUE_MAX = 200_000;
    private static final int BATCH = 500;
    private static final Logger log = LoggerFactory.getLogger(BotEvents.class);
    private static final ConcurrentLinkedQueue<Row> QUEUE = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger SIZE = new AtomicInteger();
    private static volatile boolean on;
    private static volatile Consumer<List<Row>> writer = BotEvents::insert;

    private BotEvents() { }

    /** Starts the flush every second and the daily purge; before this (and in the sim) events are dropped. */
    public static void start() {
        on = true;
        TimerManager.getInstance().register(BotEvents::flush, 1000);
        TimerManager.getInstance().register(BotEvents::purge, 24L * 3600 * 1000, 60_000);
        BotTalk.start();
        server.bot.life.BotSocialLife.start();
        BotUptime.start();
        server.bot.shop.BotLedger.start();
        server.bot.shop.PriceTooltip.start(); // after the saved prices: before them the first table is starting guesses
        server.bot.shop.BotLearn.start();
    }

    /** Sim seam: events go to `out` and are written on flush(). */
    public static void capture(Consumer<List<Row>> out) {
        writer = out;
        on = out != null;
    }

    public static void emit(Character c, Kind k, int a, int b, int c2, int d) {
        emit(c, k, a, b, c2, d, null);
    }

    public static void emit(Character c, Kind k, int a, int b, int c2, int d, String txt) {
        BotMood.onEvent(c, k, a, c2);
        server.bot.shop.BotDesire.onEvent(c, k, a, b, c2, d);
        server.bot.life.BotSocialLife.event(c, k, a, b, c2, d);
        if (!on || c == null || SIZE.get() >= QUEUE_MAX) {
            return;
        }
        SIZE.incrementAndGet();
        QUEUE.add(new Row(c.getId(), System.currentTimeMillis(), k.ordinal(), c.getMapId(), a, b, c2, d,
                txt == null || txt.length() <= 255 ? txt : txt.substring(0, 255)));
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
                log.warn("bot_event write failed, {} rows dropped: {}", rows.size(), e.toString());
            }
        }
    }

    private static void insert(List<Row> rows) {
        String one = "(?,?,?,?,?,?,?,?,?)";
        try (Connection con = DatabaseConnection.getConnection()) {
            for (int i = 0; i < rows.size(); i += BATCH) {
                List<Row> part = rows.subList(i, Math.min(rows.size(), i + BATCH));
                String sql = "INSERT INTO bot_event (char_id, at, kind, map, a, b, c, d, txt) VALUES " + String.join(",", java.util.Collections.nCopies(part.size(), one));
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    int n = 1;
                    for (Row x : part) {
                        ps.setInt(n++, x.charId());
                        ps.setLong(n++, x.at());
                        ps.setInt(n++, x.kind());
                        ps.setInt(n++, x.map());
                        ps.setInt(n++, x.a());
                        ps.setInt(n++, x.b());
                        ps.setInt(n++, x.c());
                        ps.setInt(n++, x.d());
                        ps.setString(n++, x.txt());
                    }
                    for (int tries = 1; ; tries++) {
                        try {
                            ps.executeUpdate();
                            break;
                        } catch (java.sql.SQLTransactionRollbackException e) { // MySQL: a deadlock with a parallel flush or the purge; restart the statement
                            if (tries == 3) {
                                throw e;
                            }
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Rows older than the retention go, oldest first in slices (ids grow with time, so the first row inside the window bounds them). */
    static void purge() {
        long cutoff = System.currentTimeMillis() - RETAIN_MS;
        try (Connection con = DatabaseConnection.getConnection()) {
            long firstKept = Long.MAX_VALUE;
            try (PreparedStatement ps = con.prepareStatement("SELECT id FROM bot_event WHERE at >= ? ORDER BY id LIMIT 1")) {
                ps.setLong(1, cutoff);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        firstKept = rs.getLong(1);
                    }
                }
            }
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM bot_event WHERE id < ? LIMIT 10000")) {
                ps.setLong(1, firstKept);
                while (ps.executeUpdate() == 10000) {
                    Thread.sleep(200);
                }
            }
        } catch (SQLException e) {
            log.warn("bot_event purge failed: {}", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
