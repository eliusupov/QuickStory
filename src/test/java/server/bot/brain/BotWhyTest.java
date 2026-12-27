package server.bot.brain;

import client.Character;
import client.Job;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.BotTalk;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot that started something with a real player knows why, for a few minutes, with and without the model. */
class BotWhyTest {
    BotSim s;
    Character bot, him;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        BotVoice.live = false;
    }

    @AfterAll
    static void done() {
        BotVoice.live = true;
    }

    @BeforeEach
    void setUp() throws Exception {
        s = new BotSim(true, 100000000, new Point(100, 274), new Point(0, 274), Job.BOWMAN, 25);
        bot = s.self.bot();
        him = s.player(2, new Point(0, 274));
        BotWhy.clear();
    }

    @AfterEach
    void tearDown() throws Exception {
        s.close();
    }

    private String ask(String line, boolean loose) {
        return BotWhy.answer(bot.getId(), him.getId(), line, loose);
    }

    @Test
    void tradeInviteReasonAnswersWhyAndIsInThePrompt() {
        assertNull(ask("why did you trade me", false), "nothing started yet");
        BotTalk.emit(bot, him, BotTalk.Kind.TRADE_INVITE, BotTalk.Chan.TRADE, 0, 0, 0, "wants to trade", "his own offer");
        for (String q : new String[]{"why did you trade me", "what do you need?", "you traded me", "why?", "who are you", "?"}) {
            String a = ask(q, false);
            assertNotNull(a, q);
            assertFalse(a.matches("(?i)lol what|huh|sup buying or selling"), a);
        }
        assertNull(ask("what lvl are you", false), "an ordinary question is not about it");
        assertTrue(BotWhy.fact(bot.getId(), him.getId()).contains("trade invite") && BotWhy.fact(bot.getId(), him.getId()).contains("deal of your own"));
    }

    @Test
    void partyInviteKeepsTheReasonOfTheLineThatAnnouncedIt() {
        BotTalk.emit(bot, him, BotTalk.Kind.SAY, BotTalk.Chan.MAP, 0, 0, 0, "ok inv sent", "party recruit: invited");
        BotTalk.emit(bot, him, BotTalk.Kind.PARTY_INVITE, BotTalk.Chan.PARTY, 0, 0, 0, "invites to the party", null);
        assertTrue(BotWhy.fact(bot.getId(), him.getId()).contains("asked for a party"));
        String a = ask("why did u invite me", false); // one random answer, asked once
        assertTrue(a.contains("pq") || a.contains("party"), a);
    }

    @Test
    void whisperNamesWhatItAsked() {
        BotTalk.emit(bot, him, BotTalk.Kind.SAY, BotTalk.Chan.WHISPER, 0, 0, 0, "yo nightmare, hunt w me? im at free market", "buddy whisper");
        assertTrue(BotWhy.fact(bot.getId(), him.getId()).contains("hunt"));
        assertTrue(ask("who are u", false).contains("hunt"));
    }

    @Test
    void ordinaryRepliesAndRefusedInvitesStartNothing() {
        BotTalk.emit(bot, him, BotTalk.Kind.SAY, BotTalk.Chan.MAP, 0, 0, 0, "yo", "llm intent=say");
        BotTalk.emit(bot, him, BotTalk.Kind.PARTY_INVITE, BotTalk.Chan.PARTY, 0, 0, 0, "party invite refused", "party is full");
        assertEquals("", BotWhy.fact(bot.getId(), him.getId()));
    }

    @Test
    void looseMatchAnswersAnyQuestionAndItExpires() {
        BotTalk.emit(bot, him, BotTalk.Kind.BUDDY_INVITE, BotTalk.Chan.BUDDY, 0, 0, 0, "asks to be buddies", null);
        assertNull(ask("lol k whatever", true));
        assertNotNull(ask("hm is that so?", true));
        BotClock.useManual(System.currentTimeMillis());
        BotClock.advance(BotWhy.TTL_MS + 1);
        try {
            assertNull(ask("why did you add me", false));
            assertEquals("", BotWhy.fact(bot.getId(), him.getId()));
        } finally {
            BotClock.useSystem();
        }
    }
}
