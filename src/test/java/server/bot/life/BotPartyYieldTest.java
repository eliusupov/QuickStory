package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.life.BotPartyYield.Member;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** I2: real players first. A full bot party gives him a seat (its loosest member leaves), a camping bot gives up the map. */
class BotPartyYieldTest {
    @Test
    void roomQuestionsAreRead() {
        for (String s : new String[]{"open to party?", "can i join", "any room?", "party open?", "room for one?", "need 1 more?"}) {
            assertTrue(BotPartyYield.open(s), s);
        }
        for (String s : new String[]{"hi", "open the door", "wanna party", "can i have 1k"}) {
            assertFalse(BotPartyYield.open(s), s);
        }
    }

    @Test
    void bossQuestionsAreRead() {
        assertTrue(BotPartyYield.bossAsk("can i have this boss"));
        assertTrue(BotPartyYield.bossAsk("boss?"));
        assertTrue(BotPartyYield.bossAsk("mind if i take it"));
        assertFalse(BotPartyYield.bossAsk("this boss is hard lol"));
    }

    @Test
    void theMemberWithTheFewestTiesLeavesAndNeverTheLeader() {
        List<Member> party = List.of(new Member(1, true, 0, 60), new Member(2, false, 3, 55), new Member(3, false, 1, 58), new Member(4, false, 1, 50), new Member(5, false, 2, 52), new Member(6, false, 3, 61));
        assertEquals(4, BotPartyYield.lowestTie(party), "ties 1 and 1: the lower level goes");
        assertEquals(-1, BotPartyYield.lowestTie(List.of(new Member(1, true, 0, 60))));
        assertEquals(3, BotPartyYield.lowestTie(List.of(new Member(1, true, 0, 60), new Member(3, false, 0, 50), new Member(9, false, 0, 50))), "then the lower id");
    }

    @Test
    void theKickedBotLeavesInHisOwnVoice() {
        int joker = SocialFixture.idOf(BotPersona.Archetype.JOKER, 0), vet = SocialFixture.idOf(BotPersona.Archetype.VET, 0);
        assertTrue(BotPartyYield.leaveLine(joker, SocialFixture.YES).contains("gl"));
        assertEquals("np kid, have fun", BotPartyYield.leaveLine(vet, SocialFixture.YES));
    }

    @Test
    void givingUpAMapPutsItOnTheAvoidListForHalfAnHour() {
        Map<Integer, Long> avoid = new HashMap<>();
        BotPartyYield.giveUp(avoid, 240040611, 1_000);
        assertEquals(1_000 + BotPartyYield.YIELD_MS, avoid.get(240040611));
        BotPartyYield.giveUp(avoid, 240040611, 500);
        assertEquals(1_000 + BotPartyYield.YIELD_MS, avoid.get(240040611), "never shortened");
    }
}
