package server.bot;

import client.Character;
import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.fight.BotMobDrive;
import server.life.LifeFactory;
import server.life.Monster;
import server.maps.MapFactory;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tick cost of a crowd shaped like the live server (fields 39%, towns 19%, Free Market 17%, FM rooms 22%), serial on one thread
 * so a profiler sees one clean stack. Run with `main` under JFR; the test form is a short smoke run.
 */
@Tag("sim")
public class BotPerfSimTest {
    private static final int[] FIELDS = {100020000, 101030000, 102020000, 103010000, 104010000, 105040300, 106000000, 200010000, 105050200, 211000200, 101020000, 220010500, 101040000, 103000101, 105050100, 102040000, 221030000, 220040200, 106000101, 100000102};
    private static final int[] TOWNS = {100000000, 101000000, 102000000, 103000000, 104000000, 220000000, 200000000, 600000000};
    private static final Job[] JOBS = {Job.FIGHTER, Job.CLERIC, Job.HUNTER, Job.ASSASSIN, Job.BRAWLER, Job.FP_WIZARD, Job.PAGE, Job.CROSSBOWMAN, Job.BANDIT, Job.GUNSLINGER, Job.IL_WIZARD, Job.SPEARMAN};

    private record Life(MapleMap map, int id, Point home, Monster[] mob, BotMobDrive[] drive, long[] respawn) { }

    private static final int STEP = Integer.getInteger("perf.step", BotSim.STEP_MS); // sim ms per bot step: what a slower beat costs and kills
    private final List<Life> lives = new ArrayList<>();
    private final List<Bot> bots = new ArrayList<>();
    private BotSim sim;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void smoke() throws Exception {
        long[] r = run(12, 20, 20);
        assertTrue(r[0] > 0);
    }

    public static void main(String[] a) throws Exception {
        init();
        int[] seen = new int[BotEvents.Kind.values().length];
        BotEvents.capture(rows -> rows.forEach(r -> seen[r.kind()]++));
        int scale = Integer.parseInt(a.length > 0 ? a[0] : "1000");
        int warm = Integer.parseInt(a.length > 1 ? a[1] : "500");
        int ticks = Integer.parseInt(a.length > 2 ? a[2] : "1500");
        long[] r = new BotPerfSimTest().run(scale, warm, ticks);
        System.out.printf("RESULT bots=%d mean=%.1f us/bot-tick, p95tick=%.2f ms/%d bots => per 1000 bots mean %.2f ms/tick, p95 %.2f ms/tick; checksum %d%n",
                r[1], r[0] / 1000.0, r[2] / 1e6, r[1], r[0] * 1000.0 / 1e6, r[2] * 1000.0 / r[1] / 1e6, r[3]);
        System.out.printf("RATE step=%d ms: %.0f us CPU per bot per sim-second, %.1f kills per field bot per sim-minute%n",
                STEP, r[0] / 1000.0 * 1000 / STEP, r[4] * 60_000.0 / ((long) ticks * STEP) / Math.max(1, r[1] * 39 / 100));
        BotEvents.flush();
        System.out.printf("EVENTS stuck %d, nav fail %d, deaths %d%n", seen[BotEvents.Kind.STUCK.ordinal()], seen[BotEvents.Kind.NAV_FAIL.ordinal()], seen[BotEvents.Kind.DEATH.ordinal()]);
        System.exit(0);
    }

    /** Returns {mean ns per bot-tick, bots, p95 ns per tick (all bots), state checksum, kills measured}. */
    long[] run(int n, int warm, int ticks) throws Exception {
        boolean fmOnly = Boolean.getBoolean("perf.fm"); // the Free Market alone: what a crowded FM costs one thread
        int nf = fmOnly ? 0 : n * 39 / 100, nt = fmOnly ? 0 : n * 19 / 100, nm = fmOnly ? n : n * 17 / 100, nr = n - nf - nt - nm;
        sim = new BotSim(true, 600000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50);
        try {
            Random rnd = new Random(7);
            Bot.rng = new Random(7);
            java.lang.reflect.Field rf = tools.Randomizer.class.getDeclaredField("rand");
            rf.setAccessible(true);
            ((Random) rf.get(null)).setSeed(7); // damage rolls and drops replay too
            sim.self.lead(null);
            int id = 5000;
            for (int i = 0; i < nf + nt + nm + nr; i++) {
                Bot b = i == 0 ? sim.self : sim.addBot(id++, "P" + i, new Point(0, 0), JOBS[i % JOBS.length], 30 + rnd.nextInt(65));
                b.lead(null);
                b.planSeed = i;
                bots.add(b);
                int[] pool = i < nf ? FIELDS : i < nf + nt ? TOWNS : null;
                int mapId = pool != null ? pool[i % pool.length] : i < nf + nt + nm ? 910000000 : 910000001 + i % 22;
                MapleMap m = sim.mapOf(mapId);
                if (pool == FIELDS && lives.stream().noneMatch(l -> l.map == m)) {
                    populate(m);
                }
                b.solo.off = pool == FIELDS || Boolean.getBoolean("perf.stay"); // a field bot keeps hunting where he stands: the sim has no world to send him anywhere
                sim.warp(b.bot, m, new Point(m.getRandomPlayerSpawnpoint().getPosition()));
            }
            long[] tick = new long[ticks];
            java.lang.management.ThreadMXBean mx = java.lang.management.ManagementFactory.getThreadMXBean();
            long cpu0 = 0, kills0 = 0;
            for (int t = 0; t < warm + ticks; t++) {
                if (t == warm) {
                    cpu0 = mx.getCurrentThreadCpuTime();
                    kills0 = kills();
                    System.out.println("MEASURE_START " + java.time.Instant.now());
                }
                long now = BotClock.now();
                for (Life l : lives) {
                    advance(l, now);
                }
                long t0 = System.nanoTime();
                java.util.Map<MapleMap, List<Bot>> groups = new java.util.HashMap<>();
                for (Bot b : bots) {
                    groups.computeIfAbsent(b.bot.getMap(), k -> new ArrayList<>()).add(b);
                }
                for (Bot b : bots) {
                    BotRoster.GROUP.set(groups.get(b.bot.getMap())); // what the pool's per-map job sets
                    try {
                        b.step();
                    } catch (Throwable e) {
                        sim.tickErrors.add(e);
                    }
                }
                BotRoster.GROUP.remove();
                long dt = System.nanoTime() - t0;
                if (t >= warm) {
                    tick[t - warm] = dt;
                }
                for (Bot b : bots) {
                    ((BotSim.CapClient) b.bot.getClient()).got.clear();
                }
                BotEvents.flush();
                BotClock.advance(STEP);
                if (t % 500 == 0) {
                    System.out.println("t=" + t + " modes " + modes());
                }
            }
            System.out.println("modes " + modes() + " errors " + sim.tickErrors.size());
            if (!sim.tickErrors.isEmpty()) {
                sim.tickErrors.get(0).printStackTrace(System.out);
            }
            long sum = mx.getCurrentThreadCpuTime() - cpu0;
            Arrays.sort(tick);
            return new long[]{sum / ticks / bots.size(), bots.size(), tick[(int) (ticks * 0.95)], checksum(), kills() - kills0};
        } finally {
            sim.close();
        }
    }

    private String modes() {
        TreeMap<String, Integer> m = new TreeMap<>();
        for (Bot b : bots) {
            m.merge(b.bot.getMap().isTown() ? "town" : b.bot.getMapId() > 900000000 ? "fm" : "field", 1, Integer::sum);
        }
        return m + " kills " + kills();
    }

    private long kills() {
        return bots.stream().mapToLong(b -> b.stats.killsEver).sum();
    }

    /** Positions, kills and loot of every bot: the same seed must give the same value before and after a change. */
    long checksum() {
        long h = 17;
        for (Bot b : bots) {
            Character c = b.bot;
            h = h * 31 + c.getPosition().x;
            h = h * 31 + c.getPosition().y;
            h = h * 31 + c.getMapId();
            h = h * 31 + b.stats.killsEver;
            h = h * 31 + c.getMeso();
            h = h * 31 + c.getExp();
            h = h * 31 + c.getInventory(client.inventory.InventoryType.ETC).list().size();
        }
        return h;
    }

    private void populate(MapleMap m) throws Exception {
        MapleMap raw = MapFactory.loadMapFromWz(m.getId(), 0, 1, null);
        List<int[]> natives = new ArrayList<>();
        for (Monster mob : raw.getAllMonsters()) {
            natives.add(new int[]{mob.getId(), mob.getPosition().x, mob.getPosition().y});
        }
        for (int[] nat : natives) {
            Monster mob = LifeFactory.getMonster(nat[0]);
            m.spawnMonsterOnGroundBelow(mob, new Point(nat[1], nat[2]));
            lives.add(new Life(m, nat[0], new Point(nat[1], nat[2]), new Monster[]{mob}, new BotMobDrive[]{new BotMobDrive(mob, false)}, new long[1]));
        }
    }

    private void advance(Life l, long now) {
        if (l.respawn[0] > 0) {
            if (now >= l.respawn[0]) {
                l.respawn[0] = 0;
                Monster m = LifeFactory.getMonster(l.id);
                l.map.spawnMonsterOnGroundBelow(m, l.home);
                l.mob[0] = m;
                l.drive[0] = new BotMobDrive(m, false);
            }
            return;
        }
        Monster m = l.mob[0];
        if (!m.isAlive()) {
            l.respawn[0] = now + BotSimMobs.RESPAWN_MS;
        } else if (!m.isBotDriven()) {
            Character any = l.map.getAllPlayers().stream().findFirst().orElse(null);
            if (any != null) {
                l.drive[0].advance(any, now);
            }
        }
    }
}
