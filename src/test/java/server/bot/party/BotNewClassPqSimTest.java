package server.bot.party;

import server.bot.Bot;
import server.bot.BotSim;

import client.Character;
import client.Job;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import scripting.event.EventInstanceManager;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Cygnus, Aran and Evan bots in the party quests: they take the lobbies, and fight, clear stages and take the job duties beside Explorers. */
@Tag("sim")
class BotNewClassPqSimTest {
    private static final Job[] MIXED_LPQ = {Job.ARAN2, Job.NIGHTWALKER2, Job.BLAZEWIZARD2, Job.EVAN4, Job.THUNDERBREAKER2, Job.CLERIC};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void clear() {
        BotLpqLead.RUN.reset();
        BotHpqLead.reset();
    }

    /** The lobby join the town activity rolls: a class of every line takes the Kerning, Henesys and Ludibrium lobbies now and then. */
    @Test
    void everyNewClassJoinsTheLobbies() throws Exception {
        Object[][] cases = {{Job.DAWNWARRIOR1, 25}, {Job.BLAZEWIZARD1, 25}, {Job.WINDARCHER1, 25}, {Job.NIGHTWALKER1, 25}, {Job.THUNDERBREAKER1, 25},
                {Job.ARAN1, 25}, {Job.EVAN2, 25}, {Job.DAWNWARRIOR1, 15}, {Job.BLAZEWIZARD1, 15}, {Job.WINDARCHER1, 15}, {Job.NIGHTWALKER1, 15}, {Job.THUNDERBREAKER1, 15}, {Job.ARAN1, 15}, {Job.EVAN1, 15}, {Job.DAWNWARRIOR2, 40}, {Job.BLAZEWIZARD2, 40}, {Job.NIGHTWALKER2, 40}, {Job.ARAN2, 40}, {Job.EVAN4, 40}};
        StringBuilder fails = new StringBuilder();
        for (Object[] c : cases) {
            Job job = (Job) c[0];
            int level = (int) c[1];
            try (BotSim s = new BotSim(true, 103000000, new Point(0, 0), new Point(0, 0), job, level)) {
                Random rnd = new Random(7);
                int kpq = 0, hpq = 0, lpq = 0;
                for (int i = 0; i < 2000; i++) {
                    kpq += joined(BotKpq.join(s.bot, rnd));
                    hpq += joined(BotKpq.wanted(s.bot, rnd, BotHpq.LOBBY));
                    lpq += joined(BotLpq.wanted(s.bot, rnd));
                }
                String line = "\n " + job + " lv" + level + " kpq " + kpq + " hpq " + hpq + " lpq " + lpq;
                System.out.println("PQ lobbies" + line);
                if (level == 15 ? hpq == 0 : level == 25 ? kpq == 0 : lpq == 0) {
                    fails.append(line);
                }
            }
        }
        assertTrue(fails.isEmpty(), "never joined a lobby of his level:" + fails);
    }

    private static int joined(BotKpq.Lobby l) {
        if (l == null) {
            return 0;
        }
        l.leave();
        return 1;
    }

    /** Stage 4 with a Cygnus mage, an Evan and an Aran beside a Cleric: the dark rooms go to the right jobs, the six passes reach the leader. */
    @Test
    void lpqStageFourMixedParty() throws Exception {
        BotLpqSimTest.stageFour(MIXED_LPQ);
    }

    /** Stage 5 with the Night Walker past the golems in Dark Sight, the Blaze Wizard and the Evan Teleporting up. */
    @Test
    void lpqStageFiveMixedParty() throws Exception {
        BotLpqSimTest.stageFive(MIXED_LPQ);
    }

    /** The golem room alone: a Night Walker climbs past them in Dark Sight, breaks the four boxes and leaves. */
    @Test
    void nightWalkerPassesTheGolemsInDarkSight() throws Exception {
        int room = 922010506;
        Point st = BotLpqSimTest.spawn(room);
        StringBuilder fails = new StringBuilder();
        for (Job job : new Job[]{Job.NIGHTWALKER2, Job.NIGHTWALKER3}) {
            try (BotSim s = new BotSim(true, room, st, st, job, job == Job.NIGHTWALKER2 ? 45 : 75)) {
                Character lead = BotKpqTest.lead(s, new Point(-186, -267));
                EventInstanceManager eim = BotLpqSimTest.party(s, lead, List.of(s.self), new HashMap<>(Map.of("statusStg5", "0")));
                BotLpqSimTest.boxDrops(BotLpq.BOX);
                s.live(6);
                for (int[] n : s.natives) {
                    s.mob(n[0], n[1], n[2]);
                }
                boolean done = s.run(6 * 60_000, () -> s.self.bot.getMapId() != room || !s.self.bot.isAlive());
                long standing = s.map.getReactors().stream().filter(o -> o instanceof server.maps.Reactor x && x.getId() == BotLpq.BOX && x.isAlive() && x.isActive()).count();
                if (!done || !s.self.bot.isAlive() || standing > 0 || BotLpq.darkSightId(s.bot) == 0) {
                    fails.append("\n ").append(job).append(" dark sight ").append(BotLpq.darkSightId(s.bot)).append(" boxes standing ").append(standing).append(BotLpqSimTest.why(s, List.of(s.self)));
                }
                assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            }
        }
        assertTrue(fails.isEmpty(), fails.toString());
    }

    /** Each stage 5 room alone by a new class that can do it: the Blaze Wizard and the Evan reach room 1 by Teleport, an Aran and a Thunder Breaker take their boxes. */
    @Test
    void newClassesDoTheStageFiveRooms() throws Exception {
        Object[][] cases = {{922010501, Job.BLAZEWIZARD2, 45}, {922010501, Job.BLAZEWIZARD3, 75}, {922010501, Job.EVAN4, 45}, {922010501, Job.EVAN5, 55},
                {922010502, Job.ARAN2, 45}, {922010502, Job.WINDARCHER2, 45}, {922010503, Job.THUNDERBREAKER2, 45}, {922010503, Job.DAWNWARRIOR2, 45}};
        StringBuilder fails = new StringBuilder();
        for (Object[] c : cases) {
            int room = (int) c[0];
            Job job = (Job) c[1];
            Point st = BotLpqSimTest.spawn(room);
            try (BotSim s = new BotSim(true, room, st, st, job, (int) c[2])) {
                Character lead = BotKpqTest.lead(s, new Point(-186, -267));
                BotLpqSimTest.party(s, lead, List.of(s.self), new HashMap<>(Map.of("statusStg5", "0")));
                BotLpqSimTest.boxDrops(BotLpq.BOX);
                boolean done = s.run(6 * 60_000, () -> s.self.bot.getMapId() != room || !s.self.bot.isAlive());
                long standing = s.map.getReactors().stream().filter(o -> o instanceof server.maps.Reactor x && x.getId() == BotLpq.BOX && x.isAlive() && x.isActive()).count();
                if (!done || standing > 0 || s.self.bot.getItemQuantity(BotLpq.PASS, false) < 4 || !s.tickErrors.isEmpty()) {
                    fails.append("\n").append(room).append(" ").append(job).append(" boxes standing ").append(standing).append(" passes ").append(s.self.bot.getItemQuantity(BotLpq.PASS, false))
                            .append(" teleport range ").append(server.bot.move.BotSkillMove.teleportRange(s.bot)).append(" at ").append(s.self.bot.getPosition()).append(BotLpqSimTest.why(s, List.of(s.self)));
                }
            }
        }
        assertTrue(fails.isEmpty(), fails.toString());
    }
}
