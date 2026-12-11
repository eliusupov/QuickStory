package server.bot.life;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.brain.BotMemory;
import server.bot.brain.BotRelation.Event;
import server.bot.life.BotSocialLife.Act;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** I6: deeds travel from bot to bot, fade over days, and a stranger may mention them. */
class BotRepTest {
    private static final long DAY = 86_400_000L;
    private final List<String> saved = new ArrayList<>();

    @BeforeEach
    void stubs() {
        BotSocialLife.clear();
        saved.clear();
        BotRep.remember = (bot, player, kind, text, imp) -> saved.add(bot + ":" + kind + ":" + text);
    }

    @Test
    void aDeedReachesFourBotsNearestFirstNeverTheWitness() {
        List<Integer> aud = BotRep.audience(1, List.of(1, 2, 3), List.of(1, 2, 3, 4, 5, 6, 7), SocialFixture.YES);
        assertEquals(BotRep.SPREAD, aud.size());
        assertFalse(aud.contains(1));
        assertTrue(aud.containsAll(List.of(2, 3)), "same map first: " + aud);
    }

    @Test
    void theStoryIsKeptAsAMemoryOfEachListener() {
        BotRep.spread(1, 9000, Event.KS, List.of(2), List.of(3), 0, SocialFixture.YES);
        assertEquals(2, saved.size());
        assertTrue(saved.get(0).contains(BotMemory.Kind.FACT.name()) && saved.get(0).contains("heard: he steals kills"), saved.toString());
    }

    @Test
    void reputationFadesInAboutTwoWeeksAndBadDeedsWeighDouble() {
        BotRep.spread(1, 9000, Event.GIFT, List.of(2), List.of(), 0, SocialFixture.YES);
        assertEquals(Event.GIFT, BotRep.reputation(2, 9000, DAY));
        assertNull(BotRep.reputation(2, 9000, 14 * DAY), "two weeks later nobody remembers");
        BotRep.spread(1, 9000, Event.LOWBALL, List.of(2), List.of(), 0, SocialFixture.YES);
        assertEquals(Event.LOWBALL, BotRep.reputation(2, 9000, DAY), "the bad one is louder");
    }

    @Test
    void aStrangerWhoHeardSaysItOncePerSixHours() {
        BotRep.spread(1, 9000, Event.FAIR_DEAL, List.of(2), List.of(), 0, SocialFixture.YES);
        SocialFixture env = new SocialFixture();
        BotSocialLife.Who player = SocialFixture.who(9000, "Eli", 45, 1, 0, true);
        List<BotSocialLife.Who> screen = List.of(SocialFixture.who(2, "Stranger", 40, 1, 30, true), SocialFixture.who(5, "Nobody", 40, 1, 30, true));
        List<Act> out = new ArrayList<>();
        BotRep.stranger(player, screen, env, SocialFixture.YES, DAY, out);
        assertEquals(1, out.size());
        assertEquals(2, out.get(0).bot());
        assertFalse(out.get(0).whisper());
        assertTrue(List.of(BotRep.LINES.get(Event.FAIR_DEAL)).contains(out.get(0).line()));
        BotRep.stranger(player, screen, env, SocialFixture.YES, DAY + 60_000, out);
        assertEquals(1, out.size());
        BotRep.stranger(player, screen, env, SocialFixture.YES, DAY + BotRep.SAY_GAP_MS + 1, out);
        assertEquals(2, out.size());
    }

    @Test
    void aBotThatAlreadyKnowsHimHasNoNeedToHearsay() {
        BotRep.spread(1, 9000, Event.GIFT, List.of(2), List.of(), 0, SocialFixture.YES);
        SocialFixture env = new SocialFixture().know(2, 9000, true);
        List<Act> out = new ArrayList<>();
        BotRep.stranger(SocialFixture.who(9000, "Eli", 45, 1, 0, true), List.of(SocialFixture.who(2, "Pal", 40, 1, 30, true)), env, SocialFixture.YES, DAY, out);
        assertTrue(out.isEmpty());
    }

    @Test
    void afterARestartTheMemoryAloneStillBringsItBack() {
        assertEquals(Event.SCAM, BotRep.fromMemory(List.of("FACT:heard: he gave a bot a gift", "FACT:heard: he tried to scam a bot")));
        assertNull(BotRep.fromMemory(List.of("MET:first met him")));
    }
}
