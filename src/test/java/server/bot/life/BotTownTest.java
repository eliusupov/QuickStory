package server.bot.life;

import server.bot.BotActs;
import server.bot.BotSim;
import server.bot.move.BotNav;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotTownTest {
    private static final int HENESYS = 100000000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    @Tag("sim")
    void thirtyIdleBotsSpreadOverHenesys() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            BotNav nav = BotNav.of(s.mapOf(HENESYS));
            List<BotTown.Spot> all = BotTown.spots(HENESYS);
            Random r = new Random(3);
            List<Point> taken = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                BotTown.Spot p = BotTown.spread(nav, all, r, at -> taken.stream().allMatch(o -> o.distance(at) >= 40));
                taken.add(new Point(p.x(), p.y()));
            }
            System.out.println("BUILDINGS " + BotTown.buildings(HENESYS) + " " + BotTown.buildings(103000000) + " " + BotTown.buildings(101000000));
            assertTrue(BotTown.buildings(HENESYS).size() >= 2);
            assertTrue(taken.stream().distinct().count() >= 15, "spots " + taken);
            for (int i = 0; i < taken.size(); i++) {
                for (int j = 0; j < i; j++) {
                    assertTrue(taken.get(i).distance(taken.get(j)) >= 40, taken.get(i) + " near " + taken.get(j));
                }
            }
        }
    }

    @Test
    void henesysSpotsComeFromMapWz() {
        List<BotTown.Spot> all = BotTown.spots(HENESYS);
        assertTrue(all.contains(new BotTown.Spot(4909, -120, BotTown.Kind.SEAT, 0)));
        assertTrue(all.stream().anyMatch(s -> s.kind() == BotTown.Kind.NPC));
        assertTrue(all.stream().anyMatch(s -> s.kind() == BotTown.Kind.PORTAL));
        List<BotTown.Spot> f = BotTown.favourites(7, all);
        assertEquals(f, BotTown.favourites(7, all));
        assertTrue(f.size() >= 2 && f.size() <= 3);
    }

    @Test
    void anHourOfTicksObeysTheRules() {
        List<BotTown.Spot> all = BotTown.spots(HENESYS);
        List<BotTown.Spot> f = new ArrayList<>();
        f.add(all.stream().filter(s -> s.kind() == BotTown.Kind.SEAT).findFirst().orElseThrow());
        f.add(all.stream().filter(s -> s.kind() == BotTown.Kind.NPC).findFirst().orElseThrow());
        f.add(all.stream().filter(s -> s.kind() == BotTown.Kind.PORTAL).findFirst().orElseThrow());
        BotTown t = new BotTown(f);
        Random r = new Random(1);
        Point pos = new Point(0, 0), target = null;
        long lastEmote = -1;
        int sits = 0, emotes = 0;
        boolean sat = false;
        for (long now = 0; now < 3_600_000; now += 1000) {
            if (target != null) {
                pos = target;
            }
            BotTown.Act a = t.tick(now, pos, false, r);
            switch (a.kind()) {
                case SIT -> {
                    Point p = pos;
                    assertTrue(f.stream().anyMatch(s -> s.kind() == BotTown.Kind.SEAT && s.seat() == a.arg() && s.x() == p.x));
                    sat = true;
                    sits++;
                }
                case STAND_UP -> sat = false;
                case WALK -> {
                    assertFalse(sat, "walked while seated");
                    target = a.to();
                }
                case EMOTE -> {
                    assertTrue(lastEmote < 0 || now - lastEmote >= 60_000);
                    assertTrue(a.arg() >= BotActs.EMOTE_FIRST && a.arg() <= BotActs.EMOTE_LAST_FREE);
                    lastEmote = now;
                    emotes++;
                }
                default -> {
                }
            }
        }
        assertTrue(sits > 0 && emotes > 0);
    }
}
