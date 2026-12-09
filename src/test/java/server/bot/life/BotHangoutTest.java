package server.bot.life;

import server.bot.BotSim;
import server.bot.move.BotNav;

import client.Job;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotHangoutTest {
    private static BotHangout.Site site(int plat, int x) {
        List<Point> slots = new ArrayList<>();
        for (int k = 0; k < BotHangout.MAX_SIZE; k++) {
            slots.add(new Point(x + k * BotHangout.GAP_PX, 100));
        }
        return new BotHangout.Site(plat, slots);
    }

    @Test
    void botsFillOneHangoutThenStartAnother() {
        List<BotHangout.Site> sites = List.of(site(1, 0), site(2, 1000), site(3, 2000));
        Random r = new Random(5);
        List<BotHangout.Seat> seats = new ArrayList<>();
        for (int id = 1; id <= 12; id++) {
            seats.add(BotHangout.join(1, id, r, sites, p -> true));
        }
        List<BotHangout.Group> groups = seats.stream().map(BotHangout.Seat::group).distinct().toList();
        assertTrue(groups.size() >= 2 && groups.size() <= 3, "groups " + groups.size());
        for (int i = 0; i < groups.size(); i++) {
            BotHangout.Group g = groups.get(i);
            assertTrue(g.cap >= 2 && g.cap <= 6);
            assertTrue(i == groups.size() - 1 || g.seated.size() == g.cap, "a new hangout started before the old one was full");
        }
        Set<Point> places = new HashSet<>();
        seats.forEach(s -> assertTrue(places.add(s.at()), "two bots on one seat"));
        BotHangout.Group first = groups.get(0);
        BotHangout.leave(first.seated.keySet().iterator().next());
        assertEquals(first, BotHangout.join(1, 99, r, sites, p -> true).group());
        for (int id = 1; id <= 12; id++) {
            BotHangout.leave(id);
        }
        BotHangout.leave(99);
        assertNull(BotHangout.join(2, 1, r, List.of(), p -> true));
        assertNotNull(BotHangout.join(2, 1, r, sites, p -> p == 3));
        BotHangout.leave(1);
    }

    @Test
    @Tag("sim")
    void everyHangoutTownHasSeatsFromItsNpcs() throws Exception {
        BotSim.initOnce();
        for (int map : new int[]{100000000, 100000100, 100000200, 101000000, 103000000, 104000000, 910000000}) {
            try (BotSim s = new BotSim(true, map, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
                List<BotHangout.Site> sites = BotHangout.sites(map, BotNav.of(s.mapOf(map)), BotTown.spots(map));
                System.out.println("HANGOUT " + map + " " + sites);
                assertTrue(!sites.isEmpty() && sites.stream().allMatch(x -> x.slots().size() >= 2), "map " + map);
            }
        }
    }

    @Test
    void chatAndEmoteStayUnderTheRate() {
        Random r = new Random(7);
        long lastChat = -1, lastEmote = -1;
        int chats = 0;
        BotHangout.Talk t = new BotHangout.Talk(0, r);
        for (long now = 0; now < 3_600_000; now += 1000) {
            if (t.chat(now, r) != null) {
                assertTrue(lastChat < 0 || now - lastChat >= BotHangout.CHAT_MIN_MS);
                lastChat = now;
                chats++;
            }
            if (t.emote(now, r) > 0) {
                assertTrue(lastEmote < 0 || now - lastEmote >= BotHangout.EMOTE_MIN_MS);
                lastEmote = now;
            }
        }
        assertTrue(chats >= 8 && chats <= 30, "chats an hour " + chats);
    }
}
