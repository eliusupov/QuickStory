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
