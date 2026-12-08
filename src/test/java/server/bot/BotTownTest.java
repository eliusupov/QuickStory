package server.bot;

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
