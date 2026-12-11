package server.bot.life;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.life.BotSocialLife.Act;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** I5: stable circles of bots that talk to each other where a player can see. */
class BotCirclesTest {
    @BeforeEach
    void clear() {
        BotCircles.clear();
    }

    private static int[] pair() {
        Map<Long, Integer> seen = new HashMap<>();
        for (int id = 1; id < 400; id++) {
            Integer o = seen.putIfAbsent(BotCircles.circle(id, 50), id);
            if (o != null) {
                return new int[]{o, id};
            }
        }
        throw new IllegalStateException("no circle of two");
    }

    @Test
    void aCircleIsStableAndSmall() {
        assertEquals(BotCircles.circle(77, 50), BotCircles.circle(77, 50));
        Map<Long, Integer> sizes = new HashMap<>();
        for (int id = 1; id <= 300; id++) {
            sizes.merge(BotCircles.circle(id, 50), 1, Integer::sum);
        }
        assertTrue(sizes.size() >= 40 && sizes.values().stream().allMatch(n -> n <= 30), sizes.toString());
        int[] p = pair();
        assertTrue(BotCircles.mates(p[0], 50, p[1], 50));
        assertFalse(BotCircles.mates(p[0], 50, p[0], 50), "not his own mate");
        assertFalse(BotCircles.mates(p[0], 50, p[1], 90), "another level band is another circle");
    }

    @Test
    void tieCountsTheCircleMatesInAParty() {
        BotCircles.levels = (id, party) -> (int) party.stream().filter(o -> BotCircles.mates(id, 50, o, 50)).count();
        int[] p = pair();
        assertEquals(1, BotCircles.tie(p[0], List.of(p[0], p[1])));
        assertEquals(0, BotCircles.tie(p[0], List.of(p[0])));
    }

    @Test
    void twoMatesOnHisScreenChatOnceInSixMinutes() {
        int[] p = pair();
        BotSocialLife.Who player = SocialFixture.who(9000, "Eli", 45, 1, 0, true);
        List<BotSocialLife.Who> screen = List.of(new BotSocialLife.Who(p[0], "A", 50, 1, 10, 0, true), new BotSocialLife.Who(p[1], "B", 50, 1, 20, 0, true));
        List<Act> out = new ArrayList<>();
        BotCircles.chat(player, screen, SocialFixture.YES, 0, out);
        assertEquals(1, out.size());
        assertFalse(out.get(0).whisper());
        assertEquals("circle chat", out.get(0).why());
        BotCircles.chat(player, screen, SocialFixture.YES, 60_000, out);
        assertEquals(1, out.size(), "not again inside six minutes");
        BotCircles.chat(player, screen, SocialFixture.YES, BotCircles.CHAT_GAP_MS + 1, out);
        assertEquals(2, out.size());
    }

    @Test
    void strangersAndBusyBotsDoNotChat() {
        int[] p = pair();
        int other = -1;
        for (int id = 1; id < 400 && other < 0; id++) {
            other = BotCircles.mates(p[0], 50, id, 50) ? -1 : id;
        }
        BotSocialLife.Who player = SocialFixture.who(9000, "Eli", 45, 1, 0, true);
        List<Act> out = new ArrayList<>();
        BotCircles.chat(player, List.of(new BotSocialLife.Who(p[0], "A", 50, 1, 10, 0, true), new BotSocialLife.Who(other, "C", 50, 1, 20, 0, true)), SocialFixture.YES, 0, out);
        BotCircles.chat(player, List.of(new BotSocialLife.Who(p[0], "A", 50, 1, 10, 0, true), new BotSocialLife.Who(p[1], "B", 50, 1, 20, 0, false)), SocialFixture.YES, 0, out);
        assertTrue(out.isEmpty());
        assertNotEquals(-1, other);
    }
}
