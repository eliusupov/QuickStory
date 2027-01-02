package server.bot.life;

import client.Character;
import client.Job;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.brain.BotVoice;
import server.bot.party.BotKpq;
import server.bot.party.BotLpq;

import java.awt.Point;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Owner: a service that never lapses. 3 full parties with every job in a party quest's lobby, on channel 1, whoever leaves. */
@Tag("sim")
class BotLobbyServiceSimTest {
    private static final int EOS = 221024500, FIELD = 221024400;
    private static final Job[] JOBS = {Job.FIGHTER, Job.CLERIC, Job.HUNTER, Job.ASSASSIN, Job.GUNSLINGER};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        BotVoice.live = false;
    }

    @AfterEach
    void clear() {
        BotWorld.RES.values().stream().filter(r -> r.lobby != null).forEach(r -> r.lobby.leave());
        BotWorld.RES.clear();
        BotLpq.LOBBY.members().clear();
    }

    /** All, then by job, of those a player finds there on channel 1. */
    private static int[] there(List<Bot> bots) {
        int[] n = new int[6];
        for (Bot b : bots) {
            BotWorld.Res r = BotWorld.RES.get(b.bot.getId());
            if (r.lobby != null && b.bot.getMapId() == EOS && b.bot.getParty() == null && b.bot.getClient().getChannel() == 1) {
                n[0]++;
                n[BotKpq.branch(b.bot.getJob().getId())]++;
            }
        }
        return n;
    }

    private static boolean full(int[] n, int all, int each) {
        return n[0] >= all && n[1] >= each && n[2] >= each && n[3] >= each && n[4] >= each && n[5] >= each;
    }

    @Test
    void threeFullPartiesAlwaysStandThere() throws Exception {
        try (BotSim s = new BotSim(true, FIELD, new Point(0, 0), new Point(0, 0), JOBS[0], 40)) {
            Point at = new Point(s.map.getPortals().stream().filter(d -> d.getTargetMapId() == EOS).findFirst().orElseThrow().getPosition()); // at the door up
            s.bot.setPosition(new Point(at));
            List<Bot> bots = new ArrayList<>(List.of(s.self));
            for (int k = 1; k < 45; k++) {
                bots.add(s.addBot(7000 + k, "Serve" + k, new Point(at), JOBS[k % 5], 38 + k % 12));
            }
            Map<Integer, Bot> byId = new HashMap<>();
            for (Bot b : bots) {
                Character c = b.bot;
                BotSim.setField(c, "awayFromWorld", new AtomicBoolean(false));
                b.lead(null);
                BotWorld.Res r = new BotWorld.Res(c.getId(), c.getId(), c.getName(), c.getJob().getId());
                r.on = true;
                r.decided = true;
                r.act = BotLife.Activity.TRAIN; // all of them busy training for an hour: nobody would come by himself
                r.actEnd = BotClock.now() + 3_600_000;
                r.lastLevel = c.getLevel();
                BotWorld.RES.put(c.getId(), r);
                byId.put(c.getId(), b);
            }
            long[] next = {0};
            Runnable director = () -> {
                if (BotClock.now() >= next[0]) {
                    next[0] = BotClock.now() + BotWorld.TICK_MS;
                    BotWorld.lobbies(byId, LocalDate.now(), BotClock.now(), new Random(next[0]));
                }
            };
            assertTrue(s.run(4_000, () -> {
                director.run();
                return full(there(bots), 18, 3);
            }), "3 parties from nothing in seconds: " + java.util.Arrays.toString(there(bots)) + s.tickErrors);
            assertTrue(s.run(120_000, () -> {
                director.run();
                return full(there(bots), 24, 4);
            }), "the fourth walks in: " + java.util.Arrays.toString(there(bots)) + s.tickErrors.stream().limit(1).toList() + bots.stream().filter(b -> BotWorld.RES.get(b.bot.getId()).lobby != null && b.bot.getMapId() != EOS)
                    .map(b -> "\n" + b.bot.getJob() + " in " + b.bot.getMapId() + " at " + b.bot.getPosition() + " to " + b.travel.dest() + " " + b.notes()).toList());

            List<Bot> gone = new ArrayList<>(); // a player takes a party of six
            for (int br = 1; br <= 5; br++) {
                int want = br;
                gone.add(bots.stream().filter(b -> b.bot.getMapId() == EOS && !gone.contains(b) && BotKpq.branch(b.bot.getJob().getId()) == want).findFirst().orElseThrow());
            }
            gone.add(bots.stream().filter(b -> b.bot.getMapId() == EOS && !gone.contains(b)).findFirst().orElseThrow());
            Party party = new Party(1, new PartyCharacter(gone.get(0).bot));
            for (Bot b : gone) {
                b.bot.setParty(party);
                b.stay = true;
            }
            int[] low = there(bots);
            assertTrue(full(low, 18, 3), "3 parties are left at once: " + java.util.Arrays.toString(low));
            BotWorld.RES.values().forEach(r -> r.actEnd = r.lobby != null ? BotClock.now() : r.actEnd); // and everyone else's time is up
            boolean[] always = {true};
            int[] worst = there(bots);
            s.run(90_000, () -> {
                director.run();
                int[] n = there(bots);
                always[0] &= full(n, 18, 3);
                for (int k = 0; k < n.length; k++) {
                    worst[k] = Math.min(worst[k], n[k]);
                }
                return false;
            });
            System.out.println("##LOBBY left " + java.util.Arrays.toString(low) + " worst " + java.util.Arrays.toString(worst) + " end " + java.util.Arrays.toString(there(bots)));
            assertTrue(always[0], "never under 3 parties: " + java.util.Arrays.toString(worst));
            assertTrue(full(there(bots), 24, 4), "full again: " + java.util.Arrays.toString(there(bots)));
            assertEquals(List.of(), s.tickErrors);
        }
    }

    /** Live 2027-01-02: a line every 1.5 s was the map's limit and the first bots of the tick always took it, 4 of 10 never said a word. */
    @Test
    void everyoneInTheLobbyGetsHisTurnToCallOut() throws Exception {
        try (BotSim s = new BotSim(true, EOS, new Point(0, 0), new Point(0, 0), JOBS[0], 40)) {
            List<BotKpq.Lobby> lobbies = new ArrayList<>();
            List<Character> who = new ArrayList<>();
            for (int k = 0; k < 24; k++) {
                Character c = k == 0 ? s.bot : s.addBot(7100 + k, "Call" + k, new Point(0, 0), JOBS[k % 5], 40).bot;
                lobbies.add(BotKpq.wanted(c, BotLpq.LOBBY));
                lobbies.get(k).spot(s.map);
                who.add(c);
            }
            Random rnd = new Random(5);
            Set<Integer> heard = new HashSet<>();
            long gap = 0;
            for (long now = 1_000_000; now < 1_000_000 + 4 * 60_000; now += 16) {
                for (int k = 0; k < 24; k++) {
                    long at = now, open = gap;
                    if (lobbies.get(k).chat(who.get(k), now, rnd, () -> at >= open) != null) {
                        heard.add(k);
                        gap = now + 1500;
                    }
                }
            }
            lobbies.forEach(BotKpq.Lobby::leave);
            assertEquals(24, heard.size(), "heard: " + heard);
        }
    }
}
