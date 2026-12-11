package server.bot.fight;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotRoster;
import server.bot.BotSim;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The claim check reads the other bots once a step and still answers what the old per-mob scan answered, for every state the group goes through. */
@Tag("sim")
class BotClaimSimTest {
    private static final int PIG = 4240000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static boolean scan(Bot b, List<Bot> group, Monster m) {
        for (Bot o : group) {
            if (o != b && o.bot() != null && o.bot().getMap() == b.bot().getMap() && o.engage.fighting && o.target.targetId == m.getObjectId()) {
                return true;
            }
        }
        BotMobDrive d = BotMobs.drive(m);
        return d != null && d.by != null && d.by != b.bot();
    }

    @Test
    void cachedClaimsEqualTheScan() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.FIGHTER, 40).live(7)) {
            List<Monster> mobs = new ArrayList<>();
            for (int x = 100; x < 900; x += 100) {
                mobs.add(s.mob(PIG, x, 215));
            }
            List<Bot> bots = new ArrayList<>(List.of(s.self));
            for (int i = 1; i < 5; i++) {
                bots.add(s.addBot(900 + i, "C" + i, new Point(300 + 40 * i, 215), Job.FIGHTER, 40));
            }
            BotRoster.GROUP.set(bots);
            try {
                Random r = new Random(5);
                for (int round = 0; round < 200; round++) {
                    for (Bot o : bots) {
                        o.engage.fighting = r.nextBoolean();
                        o.target.targetId = r.nextInt(4) == 0 ? 0 : mobs.get(r.nextInt(mobs.size())).getObjectId();
                    }
                    for (Bot b : bots) {
                        b.steps++; // a new step of his: the cache is read again
                        for (Monster m : mobs) {
                            assertEquals(scan(b, bots, m), b.target.claimed(m), "round " + round + " bot " + b.bot().getId() + " mob " + m.getObjectId());
                        }
                    }
                }
            } finally {
                BotRoster.GROUP.remove();
            }
        }
    }
}
