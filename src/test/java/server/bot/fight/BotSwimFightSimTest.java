package server.bot.fight;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.move.BotSwim;
import client.inventory.Item;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Bots hunt in a swim map (Aqua Road 230020000, its level 32 fish): they swim to a mob, face it and hit it, from each portal, per class. */
@Tag("sim")
class BotSwimFightSimTest {
    private static final int MAP = 230020000, FISH = 3230104;
    private static final Point[] STARTS = {new Point(-2160, 410), new Point(-169, 630), new Point(-182, 0)};
    private static final Point[] SPAWNS = {new Point(-1412, 490), new Point(-1158, 362), new Point(-813, 381), new Point(-513, 523), new Point(-158, 574), new Point(-422, 0), new Point(-771, 18)};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static void waitGraph(BotSim s) throws InterruptedException {
        for (int i = 0; i < 600 && BotSwim.of(s.map) == null; i++) {
            Thread.sleep(100);
        }
        assertTrue(BotSwim.of(s.map) != null, "swim graph built");
    }

    @Test
    void botsSwimToFishAndHitThem() throws Exception {
        int ok = 0, all = 0;
        StringBuilder bad = new StringBuilder();
        for (Job job : new Job[]{Job.FIGHTER, Job.HUNTER, Job.MAGICIAN}) {
            for (Point at : STARTS) {
                all++;
                try (BotSim s = new BotSim(false, MAP, at, at, job, 40).live(3)) {
                    waitGraph(s);
                    for (Point p : SPAWNS) {
                        s.mob(FISH, p.x, p.y);
                    }
                    boolean hit = s.run(60_000, () -> s.self.stats.dealt > 0);
                    if (hit && s.tickErrors.isEmpty()) {
                        ok++;
                    } else {
                        bad.append(job).append(" from ").append(at.x).append(",").append(at.y).append(" at ").append(s.bot.getPosition()).append(" mode ").append(s.self.mode())
                                .append(" errors ").append(s.tickErrors.isEmpty() ? "-" : s.tickErrors.get(0)).append("\n");
                    }
                }
            }
        }
        System.out.println("swim fight " + ok + "/" + all + "\n" + bad);
        assertEquals(all, ok, bad.toString());
    }

    /** Live: on these maps bots logged ~40 NAV_FAIL "no swim way" each in 20 min. Every spawn point of the map holds its mob; he keeps killing and always finds a way. */
    @Test
    void botsKillAcrossWholeSwimMapsWithoutLosingTheWay() throws Exception {
        int[][] spawns230030100 = {{2230108, -2039, 280}, {2230108, -442, 280}, {2230108, -114, 580}, {2230108, -1507, 460}, {2230108, -478, 888}, {2230105, -1446, 888}, {2230105, -840, 889}, {2230105, -141, 890},
                {2230105, -303, 280}, {2230105, -952, 460}, {2230105, -1339, 460}, {2230105, -2031, 280}, {2230105, -1732, -20}, {2230107, -1925, 882}, {2230107, -1473, 888}, {2230107, -1037, 887}, {2230107, -514, 887},
                {2230107, -156, 890}, {2230107, -381, 626}, {2230107, -1222, 460}, {2230107, -1015, 460}, {2230107, -1963, 640}, {2230107, -1896, -20}, {2230107, -1210, 133}, {2230107, -1094, 160}, {2230107, -592, -20},
                {2230107, -227, -20}, {2230107, -521, 328}, {2230107, -1752, 312}, {2230108, -1919, 882}, {2230108, -1385, 885}, {2230105, -2082, 887}, {2230108, -517, -20}, {2230105, -1558, 891}, {2230105, -1113, 882},
                {2230105, -1117, 160}, {2230107, -1280, 887}, {2230107, -823, 890}, {2230107, -941, 460}, {2230107, -1685, -20}};
        int[][] spawns230030000 = {{2230106, -1464, -20}, {2230106, -1131, 40}, {2230106, -1554, 204}, {2230106, -687, 160}, {2230106, -247, 640}, {2230106, -349, 640}, {2230106, 611, 580}, {2230106, 375, 893},
                {2230106, -32, 893}, {2230106, -411, 894}, {2230106, -820, 894}, {2230106, -1231, 893}, {2230106, -1804, 894}, {2230107, -1428, 892}, {2230107, -596, 889}, {2230107, 241, 888}, {2230107, 300, 520},
                {2230107, -666, 580}, {2230107, -1660, 520}, {2230107, -1724, 160}, {2230107, 393, 160}, {2230107, -916, 220}, {2230107, -359, 640}, {2230106, -2066, 892}, {2230106, -972, 640}, {2230106, -1218, 460},
                {2230106, -1875, 570}, {2230106, -11, 460}, {2230106, -523, -140}, {2230106, 202, 206}, {2230107, -152, 22}, {2230107, 34, -20}, {2230107, 462, 152}, {2230107, 460, 526}, {2230107, 606, 894},
                {2230107, -260, 889}, {2230107, -998, 894}, {2230107, -1830, 892}, {2230107, -1842, 548}, {2230107, -1946, 100}};
        StringBuilder out = new StringBuilder();
        boolean bad = false;
        for (Object[] c : new Object[][]{{230030100, new Point(-1102, 882), spawns230030100}, {230030000, new Point(-698, 893), spawns230030000}}) {
            int map = (Integer) c[0];
            Point at = (Point) c[1];
            for (Job job : new Job[]{Job.FIGHTER, Job.HUNTER, Job.MAGICIAN}) {
                try (BotSim s = new BotSim(false, map, at, at, job, 30).live(11)) {
                    waitGraph(s);
                    for (int[] m : (int[][]) c[2]) {
                        s.mob(m[0], m[1], m[2]);
                    }
                    int[] lost = {0};
                    boolean[] was = {false};
                    s.run(180_000, () -> {
                        if (s.self.move.noWay && !was[0]) {
                            lost[0]++;
                        }
                        was[0] = s.self.move.noWay;
                        return false;
                    });
                    out.append(map).append(" ").append(job).append(" kills ").append(s.self.stats.kills).append(" no-way ").append(lost[0]).append(" errors ").append(s.tickErrors.size()).append("\n");
                    bad |= s.self.stats.kills < 10 || lost[0] > 0 || !s.tickErrors.isEmpty();
                }
            }
        }
        System.out.println("swim maps\n" + out);
        assertTrue(!bad, out.toString());
    }

    @Test
    void anIgnoredFishIsLeftAlone() throws Exception {
        try (BotSim s = new BotSim(false, MAP, STARTS[1], STARTS[1], Job.FIGHTER, 40).live(5)) {
            waitGraph(s);
            Monster near = s.mob(FISH, -158, 574), far = s.mob(FISH, -513, 523);
            s.self.target.ignored.put(near.getObjectId(), BotClock.now() + 600_000);
            assertTrue(s.run(10_000, () -> s.self.target.targetId != 0), "a target is picked; mode " + s.self.mode());
            assertEquals(far.getObjectId(), s.self.target.targetId, "the nearer, ignored fish is passed over");
            assertTrue(s.tickErrors.isEmpty(), String.valueOf(s.tickErrors));
        }
    }

    @Test
    void noProgressOnASwimMapDropsTheTarget() throws Exception {
        try (BotSim s = new BotSim(false, MAP, STARTS[1], STARTS[1], Job.FIGHTER, 40)) {
            Monster m = s.mob(FISH, -513, 523);
            Point pos = s.bot.getPosition();
            long t0 = BotClock.now();
            s.self.target.stuck(m.getObjectId(), pos, m.getPosition(), false, t0);
            s.self.target.stuck(m.getObjectId(), pos, m.getPosition(), false, t0 + 5_001);
            assertTrue(s.self.target.ignores(m.getObjectId()), "dropped after 5 s without progress");
        }
    }

    /** A stuck clock from the last map is not carried in: a party bot arriving here is not 'stuck for 2 minutes' at his first target. */
    @Test
    void theStuckClockStartsOverOnANewMap() throws Exception {
        try (BotSim s = new BotSim(false, MAP, STARTS[1], STARTS[1], Job.FIGHTER, 40).live(5)) {
            Monster m = s.mob(FISH, -513, 523);
            long t0 = BotClock.now();
            s.self.target.stuckSince = t0 - 116_000;
            s.self.target.stuck(m.getObjectId(), s.bot.getPosition(), m.getPosition(), false, t0);
            assertEquals(t0, s.self.target.stuckSince);
        }
    }

    @Test
    void aDropInTheWaterIsFoundAndTaken() throws Exception {
        try (BotSim s = new BotSim(false, MAP, STARTS[1], STARTS[1], Job.FIGHTER, 40).live(5)) {
            waitGraph(s);
            Point at = new Point(STARTS[1].x - 150, STARTS[1].y);
            s.map.spawnItemDrop(s.bot, s.bot, new Item(4000000, (short) 0, (short) 1), at, (byte) 0, false);
            MapItem it = (MapItem) s.map.getMapObjectsInRange(at, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM)).get(0);
            it.setDropTime(BotClock.now() - 60_000);
            assertTrue(s.self.loot.hasLoot(s.map, s.bot.getPosition()), "the drop is his to take");
            assertTrue(s.run(30_000, it::isPickedUp), "picked up; at " + s.bot.getPosition() + " mode " + s.self.mode());
            assertTrue(s.tickErrors.isEmpty(), String.valueOf(s.tickErrors));
        }
    }
}
