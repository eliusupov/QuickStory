package server.bot.party;

import org.junit.jupiter.api.Test;
import server.bot.party.BotParty.Order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BotPartyReadTest {
    private static Order of(String s) {
        BotParty.Req r = BotParty.read(s);
        return r == null ? null : r.order();
    }

    @Test
    void phrasesMapToOrders() {
        for (String s : new String[]{"farm", "lets train here", "kill", "go kill them", "hunt pls"}) {
            assertEquals(Order.FARM, of(s), s);
        }
        for (String s : new String[]{"follow", "come", "come here", "follow me pls", "come over"}) {
            assertEquals(Order.FOLLOW, of(s), s);
        }
        for (String s : new String[]{"give passes", "give me the passes", "gimme ur coupons", "drop the passes pls", "passes"}) { // the owner's words in a Ludi PQ
            assertEquals(Order.GIVE, of(s), s);
        }
        for (String s : new String[]{"dont follow me", "don't follow me", "stopfollow me", "stop follow me", "stop following me", "do not follow", "leave me alone"}) { // the owner's words in a Ludi PQ
            assertEquals(Order.UNFOLLOW, of(s), s);
        }
        for (String s : new String[]{"stay", "wait", "hold on", "pls wait"}) {
            assertEquals(Order.STAY, of(s), s);
        }
        for (String s : new String[]{"go henesys", "lets go to kerning city", "go to ellinia"}) {
            assertEquals(Order.GO, of(s), s);
        }
        for (String s : new String[]{"buff", "heal pls", "bless me"}) {
            assertEquals(Order.BUFF, of(s), s);
        }
        for (String s : new String[]{"go sell", "brb"}) {
            assertEquals(Order.ERRAND, of(s), s);
        }
        for (String s : new String[]{"leave party", "bye", "gtg"}) {
            assertEquals(Order.LEAVE, of(s), s);
        }
        assertEquals(Order.WHERE, of("where are you"));
        assertEquals(Order.LEVEL, of("what lvl r u"));
        assertEquals(Order.LEVEL, of("whats your level"));
    }

    @Test
    void otherTalkIsNotAnOrder() {
        for (String s : new String[]{"nice", "lol that was close", "wow so many drops", "i like this map"}) {
            assertNull(of(s), s);
        }
    }
}
