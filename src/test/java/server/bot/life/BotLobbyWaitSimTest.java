package server.bot.life;

import client.Character;
import client.Job;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.brain.BotVoice;
import server.bot.move.BotNav;
import server.bot.party.BotKpq;
import server.bot.party.BotLpq;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Ludi PQ lobby (Eos Tower 101st floor: three floors joined by box steps). Owner: short, smart paths; no rounds of the stairs, no dropping onto the boxes. */
@Tag("sim")
class BotLobbyWaitSimTest {
    private static final Job[] JOBS = {Job.FIGHTER, Job.HUNTER, Job.FP_WIZARD, Job.ASSASSIN, Job.CLERIC, Job.BANDIT, Job.SPEARMAN, Job.GUNSLINGER};
    private static final Point LEFT = new Point(-206, 2001), RIGHT = new Point(173, 2005), SIGN = new Point(189, 1670);

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        BotVoice.live = false;
    }

    @AfterEach
    void clear() {
        BotWorld.RES.clear();
        BotLpq.LOBBY.members().clear();
    }

    /** `n` bots at the doors, each with a lobby spot of his own. */
    private static List<Bot> lobby(BotSim s, int n, int ids, Point... doors) throws Exception {
        List<Bot> bots = new ArrayList<>(List.of(s.self));
        for (int k = 1; k < n; k++) {
            bots.add(s.addBot(ids + k, "Wait" + ids + "x" + k, new Point(doors[k % doors.length]), JOBS[k % JOBS.length], 38 + k % 12));
        }
        for (Bot b : bots) {
            Character c = b.bot;
            BotSim.setField(c, "awayFromWorld", new AtomicBoolean(false));
            b.lead(null);
            BotWorld.Res r = new BotWorld.Res(c.getId(), 1, c.getName(), c.getJob().getId());
            r.on = true;
            r.act = BotLife.Activity.TOWN;
            r.actEnd = BotClock.now() + 3_600_000;
            r.townMap = 221024500;
            r.lobby = BotKpq.wanted(c, BotLpq.LOBBY);
            b.solo.off = true;
            BotWorld.RES.put(c.getId(), r);
        }
        return bots;
    }

    @Test
    void everyJobClimbsToTheSignWithoutGettingStuck() throws Exception {
        for (Point door : new Point[]{RIGHT, LEFT}) {
            try (BotSim s = new BotSim(true, 221024500, door, door, JOBS[0], 38)) {
                List<Bot> bots = lobby(s, 8, 1000, door);
                bots.forEach(b -> BotWorld.RES.get(b.bot.getId()).lobby.shift(SIGN));
                BotNav nav = BotNav.of(s.map);
                List<Bot> climbing = new ArrayList<>(bots);
                s.run(25_000, () -> climbing.removeIf(b -> b.body.phys.onGround() && nav.platformAt(b.bot.getPosition()) == nav.platformAt(SIGN)) && climbing.isEmpty());
                assertEquals(List.of(), climbing.stream().map(b -> b.bot.getJob() + " at " + b.bot.getPosition() + " " + b.notes()).toList());
            }
            clear();
        }
    }

    @Test
    void waitingBotsStayOnTheirFloorAndDoNotPace() throws Exception {
        try (BotSim s = new BotSim(true, 221024500, LEFT, LEFT, JOBS[1], 45)) {
            List<Bot> bots = lobby(s, 18, 60, LEFT, RIGHT);
            BotNav nav = BotNav.of(s.map);
            s.run(30_000, () -> false); // all up on their floors
            Map<Integer, Integer> floor = new HashMap<>(), moves = new HashMap<>();
            Map<Integer, Point> spot = new HashMap<>();
            List<String> fell = new ArrayList<>();
            s.run(5 * 60_000, () -> {
                for (Bot b : bots) {
                    int id = b.bot.getId();
                    Point p = b.bot.getPosition(), to = BotWorld.RES.get(id).lobby.spot(s.map);
                    if (!to.equals(spot.put(id, new Point(to)))) {
                        moves.merge(id, 1, Integer::sum);
                    }
                    if (b.body.phys.onGround()) {
                        int now = nav.platformAt(p);
                        Integer was = floor.put(id, now);
                        if (was != null && was != now) {
                            fell.add(id + " " + was + " -> " + now + " at " + p + ", spot " + to);
                        }
                    }
                }
                return false;
            });
            assertEquals(List.of(), fell);
            assertTrue(moves.values().stream().allMatch(n -> n <= 12), "spot changes in 5 minutes: " + moves);
        }
    }
}
