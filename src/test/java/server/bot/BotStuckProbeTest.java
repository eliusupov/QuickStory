package server.bot;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.fight.BotMobDrive;
import server.bot.move.BotNav;
import server.life.LifeFactory;
import server.life.Monster;
import server.maps.MapFactory;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** Probe: hunting bots on the maps the live server logs STUCK on most; prints what the target was when each STUCK fired. Run with -Dprobe.maps=221023700,... */
@Tag("sim")
class BotStuckProbeTest {
    private static final Job[] JOBS = {Job.FIGHTER, Job.CLERIC, Job.HUNTER, Job.ASSASSIN, Job.BRAWLER, Job.FP_WIZARD, Job.PAGE, Job.CROSSBOWMAN, Job.BANDIT, Job.GUNSLINGER, Job.IL_WIZARD, Job.SPEARMAN};

    private static final Job[] FIRST = {Job.WARRIOR, Job.MAGICIAN, Job.BOWMAN, Job.THIEF, Job.PIRATE};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void probe() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("probe.maps") != null);
        String[] maps = System.getProperty("probe.maps").split(",");
        int level = Integer.getInteger("probe.level", 70);
        long ms = Long.getLong("probe.ms", 180_000);
        for (String m : maps) {
            run(Integer.parseInt(m.trim()), level, ms, Integer.getInteger("probe.bots", 8));
        }
    }

    /** The Trixter hangs 154 px above its feet, out of any jump's reach: a bot drops it for the map after one STUCK, where he used to stand under each respawn for 5 s again. */
    @Test
    void hangingMobCostsOneStuckPerBot() throws Exception {
        long rows = run(221023700, 70, 150_000, 4);
        org.junit.jupiter.api.Assertions.assertTrue(rows <= 4, "STUCK rows " + rows);
    }

    private long run(int mapId, int level, long ms, int botCount) throws Exception {
        List<BotEvents.Row> rows = new ArrayList<>();
        BotEvents.capture(rows::addAll);
        try (BotSim s = new BotSim(true, mapId, new Point(0, 0), new Point(0, 0), level < 30 ? Job.WARRIOR : Job.FIGHTER, level)) {
            MapleMap map = s.map;
            MapleMap raw = MapFactory.loadMapFromWz(mapId, 0, 1, null);
            List<int[]> nat = new ArrayList<>();
            for (Monster mob : raw.getAllMonsters()) {
                nat.add(new int[]{mob.getId(), mob.getPosition().x, mob.getPosition().y});
            }
            List<Object[]> lives = new ArrayList<>();
            for (int[] n : nat) {
                Monster mob = LifeFactory.getMonster(n[0]);
                map.spawnMonsterOnGroundBelow(mob, new Point(n[1], n[2]));
                lives.add(new Object[]{mob, new BotMobDrive(mob, false), new long[1], n});
            }
            List<Bot> bots = new ArrayList<>(List.of(s.self));
            for (int i = 1; i < botCount; i++) {
                bots.add(s.addBot(7000 + i, "S" + i, new Point(0, 0), level < 30 ? FIRST[i % FIRST.length] : JOBS[i % JOBS.length], level));
            }
            int k = 0;
            for (Bot b : bots) {
                b.leader = null;
                b.solo.off = true;
                s.warp(b.bot, map, new Point(map.getRandomPlayerSpawnpoint().getPosition()));
            }
            BotNav nav = BotNav.of(map);
            System.out.println("PROBE map " + mapId + " mobs " + nat.size() + " bots " + bots.size() + " plats " + (nav == null ? -1 : nav.plats.size()));
            int printed = 0;
            for (long t = 0; t < ms; t += BotSim.STEP_MS) {
                long now = BotClock.now();
                for (Object[] l : lives) {
                    long[] respawn = (long[]) l[2];
                    Monster mob = (Monster) l[0];
                    if (respawn[0] > 0) {
                        if (now >= respawn[0]) {
                            respawn[0] = 0;
                            int[] n = (int[]) l[3];
                            Monster m2 = LifeFactory.getMonster(n[0]);
                            map.spawnMonsterOnGroundBelow(m2, new Point(n[1], n[2]));
                            l[0] = m2;
                            l[1] = new BotMobDrive(m2, false);
                        }
                    } else if (!mob.isAlive()) {
                        respawn[0] = now + BotSimMobs.RESPAWN_MS;
                    } else if (!mob.isBotDriven()) {
                        ((BotMobDrive) l[1]).advance(bots.get(0).bot, now);
                    }
                }
                BotRoster.GROUP.set(bots);
                for (Bot b : bots) {
                    int before = rows.size();
                    b.step();
                    BotEvents.flush();
                    for (int i = before; i < rows.size(); i++) {
                        BotEvents.Row r = rows.get(i);
                        if (r.kind() == BotEvents.Kind.STUCK.ordinal() && printed++ < Integer.getInteger("probe.print", 12)) {
                            int oid = targetId(b);
                            Monster tm = map.getMonsterByOid(oid);
                            System.out.println("STUCK " + mapId + " bot@" + b.bot.getPosition() + " plat " + r.d() + " ms " + r.c() + " mode=" + b.mode() + " target=" + (tm == null ? "none" : tm.getId() + "@" + tm.getPosition() + " plat " + nav.platformAt(tm.getPosition()) + " reach=" + nav.reaches(r.d(), tm.getPosition()) + " hp " + tm.getHp() + " gap " + nav.floorGap(tm.getPosition().x, tm.getPosition().y)) + " notes=" + notesOf(b) + " state=" + b.body.phys.state() + " inMotion=" + b.move.inMotion() + " plan=" + b.move.route.plan);
                        }
                    }
                    ((BotSim.CapClient) b.bot.getClient()).got.clear();
                }
                BotRoster.GROUP.remove();
                BotClock.advance(BotSim.STEP_MS);
            }
            long stuck = rows.stream().filter(r -> r.kind() == BotEvents.Kind.STUCK.ordinal()).count();
            System.out.println("PROBE done map " + mapId + ": STUCK rows " + stuck + " in " + ms / 1000 + " sim s for " + bots.size() + " bots, kills " + bots.stream().mapToLong(b -> b.stats.killsEver).sum());
            return stuck;
        } finally {
            BotEvents.capture(null);
        }
    }

    private static Object notesOf(Bot b) throws Exception {
        java.lang.reflect.Field f = Bot.class.getDeclaredField("notes");
        f.setAccessible(true);
        return f.get(b);
    }

    private static int targetId(Bot b) throws Exception {
        java.lang.reflect.Field f = b.target.getClass().getDeclaredField("targetId");
        f.setAccessible(true);
        return f.getInt(b.target);
    }
}
