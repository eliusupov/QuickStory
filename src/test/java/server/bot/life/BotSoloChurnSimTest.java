package server.bot.life;

import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.BotTrainingSpreadTest;

import client.Character;
import client.Client;
import client.Job;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import server.maps.MapleMap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Real Map.wz routes and caps, real BotSolo ticks: bots of one level share a few maps while they go to town (BotWorld's off / resume), run an
 * errand of another controller on his trip, and pass through each other's maps. Each walks the real route one leg per second.
 */
@org.junit.jupiter.api.Tag("sim")
class BotSoloChurnSimTest {
    static final int HOME = 100000000, LEVEL = 14, STEP = 1000, MINUTES = 40, WARM_MINUTES = 10;

    static final class Sim {
        final Bot b = new Bot();
        final int[] at = {HOME};
        final Character c = mock(Character.class, org.mockito.Mockito.withSettings().stubOnly().mockMaker(org.mockito.MockMakers.SUBCLASS));
        int off; // seconds of town life left
        int level = LEVEL;
        long noMobAt, noMobUntil;
        int picks, onMap, ticks;
        int last = -1;
    }

    @Test
    void botsOfOneLevelSettleOnAMapAndStayThere() throws Exception {
        Random rnd = new Random(11);
        Bot.rng = new Random(5);
        BotClock.useManual(10_000_000L);
        Client client = mock(Client.class, org.mockito.Mockito.withSettings().stubOnly().mockMaker(org.mockito.MockMakers.SUBCLASS));
        when(client.getChannel()).thenReturn(1);
        MapleMap town = mock(MapleMap.class, org.mockito.Mockito.withSettings().stubOnly().mockMaker(org.mockito.MockMakers.SUBCLASS));
        when(town.isTown()).thenReturn(true);
        when(town.getReturnMap()).thenReturn(town);
        when(town.getId()).thenReturn(HOME);
        BotTravel.Fighter fighter = BotTrainingSpreadTest.fighter(LEVEL);
        Map<Integer, Integer> drawn = new HashMap<>();
        for (int i = 0; i < 300; i++) {
            drawn.merge(BotSolo.choose(HOME, LEVEL, fighter, true, Set.of(), Set.of(), Set.of(), Map.of(), i * 31L), 1, Integer::sum);
        }
        Set<Integer> maps = drawn.entrySet().stream().sorted(Map.Entry.<Integer, Integer>comparingByValue().reversed()).limit(15).map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet()); // a crowd the size of a few maps
        int capacity = maps.stream().filter(m -> m > 0).mapToInt(BotZones::capOf).sum();
        int n = capacity;
        List<Sim> sims = new ArrayList<>();
        Map<Integer, List<BotTravel.Link>> routes = new HashMap<>();
        try (MockedStatic<BotTravel.Fighter> f = mockStatic(BotTravel.Fighter.class, org.mockito.Mockito.withSettings().stubOnly())) {
            f.when(() -> BotTravel.Fighter.of(any())).thenAnswer(x -> BotTrainingSpreadTest.fighter(((Character) x.getArgument(0)).getLevel()));
            for (int i = 0; i < n; i++) {
                Sim s = new Sim();
                int id = 900_000 + i;
                when(s.c.getId()).thenReturn(id);
                when(s.c.getLevel()).thenAnswer(x -> s.level);
                s.level = LEVEL - 2 + i % 5;
                when(s.c.getJob()).thenReturn(Job.WARRIOR);
                when(s.c.getClient()).thenReturn(client);
                when(s.c.getMeso()).thenReturn(100_000);
                when(s.c.getMap()).thenReturn(town);
                when(s.c.getMapId()).thenAnswer(x -> s.at[0]);
                s.b.bot = s.c;
                BotRoster.BOTS.put(id, s.b);
                sims.add(s);
            }
            long start = BotClock.now();
            for (int sec = 0; sec < MINUTES * 60; sec++) {
                long now = start + sec * (long) STEP;
                for (Sim s : sims) {
                    step(s, now, rnd, routes);
                }
                BotSolo.awaitChoices();
                if (sec >= WARM_MINUTES * 60) {
                    for (Sim s : sims) {
                        int ch = s.b.solo.map();
                        s.picks += ch != s.last && s.last != -1 ? 1 : 0;
                        s.last = ch;
                        s.ticks++;
                        s.onMap += ch >= 0 && s.at[0] == ch ? 1 : 0;
                    }
                }
            }
        } finally {
            Bot.rng = null;
            sims.forEach(s -> BotRoster.BOTS.remove(s.c.getId()));
        }
        double minutes = MINUTES - WARM_MINUTES;
        double picks = sims.stream().mapToInt(s -> s.picks).sum() / (double) n / minutes * 10;
        double onMap = sims.stream().mapToInt(s -> s.onMap).sum() / (double) sims.stream().mapToInt(s -> s.ticks).sum();
        long four = sims.stream().filter(s -> s.picks / minutes * 10 >= 4).count();
        System.out.printf("CHURN bots=%d capacity=%d picks/bot/10min=%.2f onMapShare=%.2f botsWith4+=%d%n", n, capacity, picks, onMap, four);
        assertTrue(picks <= 2.5, "picks per bot per 10 min " + picks);
        assertTrue(onMap >= 0.6, "time on his training map " + onMap);
        assertTrue(four <= n / 10, "bots that picked 4+ times in 10 min: " + four);
    }

    /** One second of one bot: his own tick, the trip he walks (a leg per second), town life now and then, an errand now and then. */
    private static void step(Sim s, long now, Random rnd, Map<Integer, List<BotTravel.Link>> routes) {
        Bot b = s.b;
        s.level += rnd.nextInt(300) == 0 && s.level < 28 ? 1 : 0; // below the second job
        if (s.off > 0) {
            if (--s.off == 0) {
                b.travel.cancel();
                b.solo.resume();
            }
        } else if (rnd.nextInt(300) == 0 && !b.shopper.running()) { // town life: he goes to town and comes back some time later
            b.solo.off = true;
            b.travel.to(HOME);
            s.off = 60 + rnd.nextInt(120);
        } else if (rnd.nextInt(900) == 0) { // another controller's errand takes his trip
            b.travel.to(HOME);
        }
        b.solo.tick(now);
        if (s.off == 0) { // BotTarget's clock: 45 s without a mob to farm on his training map and he gives it up
            if (rnd.nextInt(600) == 0 && s.at[0] == b.solo.map()) {
                s.noMobUntil = now + 10_000 + rnd.nextInt(40_000); // the mobs of his map are all taken or out of reach for a while
            }
            boolean none = BotTravelMap.node(s.at[0]).mobs().isEmpty() || now < s.noMobUntil && s.at[0] == b.solo.map();
            if (!none || s.at[0] != b.solo.map()) {
                s.noMobAt = 0;
            } else if (s.noMobAt == 0) {
                s.noMobAt = now;
            } else if (now - s.noMobAt >= 45_000) {
                s.noMobAt = 0;
                b.solo.leave(now);
            }
        }
        if (b.travel.active()) {
            int dest = b.travel.dest();
            if (s.at[0] == dest) {
                b.travel.cancel();
            } else {
                List<BotTravel.Link> r = routes.computeIfAbsent(s.at[0] * 31 + dest, k -> BotTravelMap.route(s.at[0], dest, true));
                if (r == null || r.isEmpty()) {
                    b.travel.cancel();
                } else {
                    s.at[0] = r.get(0).to();
                }
            }
        }
    }
}
