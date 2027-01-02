package server.bot.party;

import server.bot.Bot;
import server.bot.BotClock;

import java.awt.Point;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Watches a PQ sim tick by tick: the stage's time, and per bot how long it worked (moved, swung, changed map) and its longest stand-still. */
final class PqWatch {
    static final Path OUT = Path.of("target", "pq-report.txt");
    final String name;
    final List<Bot> bots;
    final long start = BotClock.now();
    final Point[] last;
    final int[] map;
    final long[] still, stillFrom, longest, active, swing, hopAt;
    final Point[] hopFrom;
    final int[] bounces; // portal hops straight back to where the last one came from
    static final int HOP_PX = 300, BACK_PX = 40, BACK_MS = 2000;
    private static PqWatch latest;
    final String[] longestAt, stillAt;
    final StringBuilder spells = new StringBuilder();
    long prev = BotClock.now();

    PqWatch(String name, List<Bot> bots) {
        this.name = name;
        this.bots = bots;
        int n = bots.size();
        last = new Point[n];
        map = new int[n];
        still = new long[n];
        stillFrom = new long[n];
        longest = new long[n];
        active = new long[n];
        swing = new long[n];
        hopAt = new long[n];
        hopFrom = new Point[n];
        bounces = new int[n];
        longestAt = new String[n];
        stillAt = new String[n];
        for (int i = 0; i < n; i++) {
            server.bot.BotSim.nimbleFeet(bots.get(i).bot);
            last[i] = new Point(bots.get(i).bot.getPosition());
            map[i] = bots.get(i).bot.getMapId();
            stillFrom[i] = start;
        }
    }

    /** Wraps a sim's stop condition: samples every bot each tick. */
    BooleanSupplier until(BooleanSupplier done) {
        return () -> {
            long now = BotClock.now(), dt = now - prev;
            prev = now;
            for (int i = 0; i < bots.size(); i++) {
                Bot b = bots.get(i);
                Point p = b.bot.getPosition();
                boolean busy = !p.equals(last[i]) || b.bot.getMapId() != map[i] || b.swingUntil > now;
                swing[i] += b.swingUntil > now ? dt : 0;
                if (b.bot.getMapId() == map[i] && p.distance(last[i]) > HOP_PX) {
                    bounces[i] += hopFrom[i] != null && now - hopAt[i] < BACK_MS && p.distance(hopFrom[i]) < BACK_PX ? 1 : 0;
                    hopFrom[i] = last[i];
                    hopAt[i] = now;
                }
                last[i] = new Point(p);
                map[i] = b.bot.getMapId();
                if (busy) {
                    active[i] += dt;
                    spell(i, now);
                    stillFrom[i] = now;
                    stillAt[i] = null;
                } else if (stillAt[i] == null) {
                    stillAt[i] = b.bot.getMapId() + " " + p.x + "," + p.y + " " + b.mode() + " | mobs " + b.bot.getMap().getAllMonsters().stream().filter(server.life.Monster::isAlive).map(m -> m.getId() + "@" + m.getPosition().x + "," + m.getPosition().y).toList();
                }
                if (!busy && now - stillFrom[i] > longest[i]) {
                    longest[i] = now - stillFrom[i];
                    longestAt[i] = b.bot.getMapId() + " " + p.x + "," + p.y + " " + b.mode();
                }
            }
            return done.getAsBoolean();
        };
    }

    /** A stand-still of 15 s or more, in the report's timeline. */
    private void spell(int i, long now) {
        if (now - stillFrom[i] >= 15_000) {
            spells.append(String.format("    %-10s still %5.1f-%5.1f s at %s%n", bots.get(i).bot.getName(), (stillFrom[i] - start) / 1000.0, (now - start) / 1000.0, stillAt[i]));
        }
    }

    /** s.run under a watch; the report goes to target/pq-report.txt. */
    static boolean run(server.bot.BotSim s, String name, List<Bot> bots, long maxMs, BooleanSupplier done) throws Exception {
        PqWatch w = latest = new PqWatch(name, bots);
        boolean ok = s.run(maxMs, w.until(done));
        w.report(ok);
        return ok;
    }

    /** Nobody is caught in a portal, up and down it. */
    static void nobodyBounced() {
        org.junit.jupiter.api.Assertions.assertEquals(0, java.util.Arrays.stream(latest.bounces).sum(), latest.name + ": portal hops straight back, per bot " + java.util.Arrays.toString(latest.bounces));
    }

    /** Seconds this bot swung or cast in the last run, and the most any other bot did. */
    static long[] fought(Bot b) {
        long mine = 0, best = 0;
        for (int i = 0; i < latest.bots.size(); i++) {
            if (latest.bots.get(i) == b) {
                mine = latest.swing[i];
            } else {
                best = Math.max(best, latest.swing[i]);
            }
        }
        return new long[]{mine / 1000, best / 1000};
    }

    /** Owner: a bot that leads fights like the others, he does not stand and watch. */
    static void leaderHelped(Bot lead) {
        long[] f = fought(lead);
        org.junit.jupiter.api.Assertions.assertTrue(f[0] * 5 >= f[1], latest.name + ": the leader fought " + f[0] + " s, the busiest member " + f[1] + " s");
    }

    long ms() {
        return BotClock.now() - start;
    }

    /** The longest stand-still of any bot, ms. */
    long worstStill() {
        long w = 0;
        for (long l : longest) {
            w = Math.max(w, l);
        }
        return w;
    }

    String report(boolean done) {
        long t = Math.max(1, ms());
        StringBuilder r = new StringBuilder(String.format("%s %s in %.1f s%n", name, done ? "done" : "NOT DONE", t / 1000.0));
        for (int i = 0; i < bots.size(); i++) {
            Bot b = bots.get(i);
            r.append(String.format("  %-10s %-12s active %3d%% swing %4d s  bounces %d  longest still %5.1f s%s%n", b.bot.getName(), b.bot.getJob(), 100 * active[i] / t, swing[i] / 1000, bounces[i], longest[i] / 1000.0,
                    longestAt[i] == null ? "" : " at " + longestAt[i]));
        }
        for (int i = 0; i < bots.size(); i++) {
            spell(i, BotClock.now());
        }
        r.append(spells);
        try {
            Files.createDirectories(OUT.getParent());
            Files.writeString(OUT, r, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return r.toString();
    }
}
