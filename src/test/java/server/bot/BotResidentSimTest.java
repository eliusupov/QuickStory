package server.bot;

import client.Character;
import client.Job;
import client.SkillFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.life.BotTown;
import server.bot.move.BotNav;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sim")
class BotResidentSimTest {
    private static final int[] MAPS = {100000000, 101000000, 102000000, 103000000, 104000000, 200000000, 220000000, 600000000};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    /** New Leaf City: residents walk to their town spots; no step is a warp (an in-map portal hop is a walk) and they do not all end up in one place. */
    @Test
    void nlcBotsWalkAndSpread() throws Exception {
        try (BotSim s = new BotSim(true, 600000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            Job[] jobs = {Job.FIGHTER, Job.CLERIC, Job.HUNTER, Job.ASSASSIN, Job.BRAWLER, Job.FP_WIZARD};
            List<Bot> bots = new ArrayList<>();
            s.self.leader = null;
            bots.add(s.self);
            for (int i = 1; i < jobs.length; i++) {
                Bot b = s.addBot(100 + i, "B" + i, new Point(0, 0), jobs[i], 50);
                b.leader = null;
                bots.add(b);
            }
            List<BotTown.Spot> all = BotTown.spots(600000000);
            for (Bot b : bots) {
                b.bot.setPosition(new Point(s.map.getRandomPlayerSpawnpoint().getPosition()));
                BotTown.Spot f = BotTown.favourites(b.bot.getId(), all).get(0);
                b.farmSpot = new Point(f.x(), f.y());
            }
            Point[] last = new Point[bots.size()];
            int[] mp = new int[bots.size()];
            for (int t = 0; t < 120_000 / BotSim.STEP_MS; t++) {
                for (int i = 0; i < bots.size(); i++) {
                    mp[i] = bots.get(i).bot.getMp();
                }
                s.run(BotSim.STEP_MS, () -> false);
                for (int i = 0; i < bots.size(); i++) {
                    final int idx = i;
                    Point p = new Point(bots.get(i).bot.getPosition());
                    if (last[i] != null) {
                        boolean hop = s.map.getPortals().stream().anyMatch(q -> q.getTargetMapId() == s.map.getId() && q.getPosition().distance(last[idx]) < 40
                                && s.map.getPortal(q.getTarget()).getPosition().distance(p) < 80);
                        assertTrue(hop || p.distance(last[i]) < 80 || teleported(bots.get(i), mp[i], last[i], p), "bot " + i + " warped " + last[i] + " -> " + p + " mode=" + bots.get(i).mode());
                    }
                    last[i] = p;
                }
            }
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            long cells = bots.stream().map(b -> b.bot.getPosition().x / 150 * 1000 + b.bot.getPosition().y / 150).distinct().count();
            assertTrue(cells >= 3, "bots pooled in " + cells + " cells");
            bots.forEach(b -> assertEquals(600000000, b.bot.getMapId()));
        }
    }

    /** A mage's Teleport is a legal jump: he has the skill, a hop of its range, and the cast cost him MP this step. */
    private static boolean teleported(Bot b, int mpBefore, Point from, Point to) {
        for (int id : new int[]{2101002, 2201002, 2301001}) {
            var sk = SkillFactory.getSkill(id);
            int lv = b.bot.getSkillLevel(sk);
            if (lv > 0 && b.bot.getMp() < mpBefore && Math.abs(to.x - from.x) <= 130 + 2 * Math.max(0, lv - 10) + 1) {
                return true;
            }
        }
        return false;
    }

    /** One hunting bot for ten sim minutes: how many event rows per bot-hour, by kind. */
    @Test
    void eventRowsPerBotHour() throws Exception {
        List<BotEvents.Row> rows = new ArrayList<>();
        BotEvents.capture(rows::addAll);
        try (BotSim s = BotCpuTest.hunt()) {
            s.run(10 * 60_000, () -> false);
            BotEvents.flush();
            Map<BotEvents.Kind, Integer> by = new EnumMap<>(BotEvents.Kind.class);
            rows.forEach(r -> by.merge(BotEvents.Kind.values()[r.kind()], 1, Integer::sum));
            System.out.println("EVENTS in 10 sim minutes: " + rows.size() + " " + by + " errors=" + s.tickErrors.size());
            assertTrue(rows.size() > 0);
        } finally {
            BotEvents.capture(null);
        }
    }

    /** 40 bots over 8 towns: heap per bot after a warm-up, and the pooled tick against the serial one. */
    @Test
    void heapAndPool() throws Exception {
        int n = 40;
        try (BotSim s = new BotSim(true, 600000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            MapleMap[] maps = new MapleMap[MAPS.length];
            for (int i = 0; i < maps.length; i++) {
                maps[i] = s.mapOf(MAPS[i]);
                BotNav.of(maps[i]);
            }
            gc();
            long before = used();
            Job[] jobs = {Job.FIGHTER, Job.CLERIC, Job.HUNTER, Job.ASSASSIN, Job.BRAWLER, Job.FP_WIZARD, Job.PAGE, Job.CROSSBOWMAN, Job.BANDIT, Job.GUNSLINGER, Job.IL_WIZARD, Job.SPEARMAN};
            Random rnd = new Random(7);
            List<Bot> bots = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Bot b = s.addBot(2000 + i, "H" + i, new Point(0, 0), jobs[i % jobs.length], 30 + rnd.nextInt(90));
                b.leader = null;
                MapleMap m = maps[i % maps.length];
                s.warp(b.bot, m, new Point(m.getRandomPlayerSpawnpoint().getPosition()));
                List<BotTown.Spot> spots = BotTown.spots(m.getId());
                BotTown.Spot f = BotTown.favourites(b.bot.getId(), spots).get(0);
                b.farmSpot = new Point(f.x(), f.y());
                bots.add(b);
            }
            for (int t = 0; t < 500; t++) {
                for (Bot b : bots) {
                    b.step();
                }
                BotClock.advance(BotSim.STEP_MS);
            }
            for (Bot b : bots) {
                ((BotSim.CapClient) b.bot.getClient()).got.clear();
            }
            gc();
            long after = used();
            System.out.println("HEAP per bot " + (after - before) / n / 1024 + " KB (" + (after - before) / 1024 / 1024 + " MB for " + n + "), projected 1000: " + (after - before) * 1000 / n / 1024 / 1024 + " MB");

            int ticks = 100;
            Map<String, Integer> hot = new java.util.concurrent.ConcurrentHashMap<>();
            Thread sampler = new Thread(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    Thread.getAllStackTraces().forEach((th, st) -> {
                        if ((th.getName().equals("bot-tick") || th.getName().equals("main")) && st.length > 0) {
                            StringBuilder k = new StringBuilder(th.getName() + " " + th.getState());
                            for (int i = 0; i < Math.min(st.length, 4); i++) {
                                k.append(" < ").append(st[i].getClassName().substring(st[i].getClassName().lastIndexOf('.') + 1)).append('.').append(st[i].getMethodName()).append(':').append(st[i].getLineNumber());
                            }
                            hot.merge(k.toString(), 1, Integer::sum);
                        }
                    });
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
            sampler.setDaemon(true);
            long t0 = System.nanoTime();
            for (int t = 0; t < ticks; t++) {
                for (Bot b : bots) {
                    b.step();
                }
                BotClock.advance(BotSim.STEP_MS);
            }
            long serial = System.nanoTime() - t0;
            sampler.start();
            t0 = System.nanoTime();
            for (int t = 0; t < ticks; t++) {
                BotRoster.tickAll();
                BotClock.advance(BotSim.STEP_MS);
            }
            long pooled = System.nanoTime() - t0;
            sampler.interrupt();
            hot.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(14).forEach(e -> System.out.println("HOT " + e.getValue() + " " + e.getKey()));
            System.out.println("TICK serial " + serial / ticks / 1000 + " us/tick (" + serial / ticks / n + " ns/bot), pooled " + pooled / ticks / 1000 + " us/tick on "
                    + Runtime.getRuntime().availableProcessors() + " cpus, " + bots.stream().filter(b -> b.bot != null).count() + " bots still online");
            assertTrue(s.tickErrors.isEmpty());
        }
    }

    private static void gc() throws InterruptedException {
        for (int i = 0; i < 4; i++) {
            System.gc();
            Thread.sleep(100);
        }
    }

    private static long used() {
        Runtime r = Runtime.getRuntime();
        return r.totalMemory() - r.freeMemory();
    }
}
