package server.bot.brain;

import client.Character;
import client.Client;
import net.packet.Packet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.bot.Bot;
import server.bot.BotHooks;
import server.bot.BotSim;
import server.life.Monster;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real player does something near twenty bots: one or two answer, once, and each bot writes what he saw into bot_player. */
@org.junit.jupiter.api.Tag("sim")
class BotReactSimTest {
    private BotSim s;
    private Character me;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        BotVoice.live = false;
    }

    @AfterAll
    static void done() {
        BotVoice.live = true;
        Bot.rng = null;
    }

    @BeforeEach
    void setUp() throws Exception {
        BotReact.clear();
        BotRelation.clear();
        BotRelation.writer = r -> { };
        s = new BotSim(100000000, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        Bot.rng = new Random(1) { // every chance comes up
            public int nextInt(int n) {
                return 0;
            }
        };
        me = s.player(2, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        for (int i = 0; i < 19; i++) {
            s.addBot(100 + i, "Crowd" + i, new Point(40 + i * 10, 274));
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        s.close();
    }

    /** Packets to the player carrying any line of the pools. */
    private long said(String[]... pools) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().map(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1))
                .filter(w -> java.util.Arrays.stream(pools).flatMap(java.util.Arrays::stream).anyMatch(w::contains)).count();
    }

    @Test
    void twentyBotsNearHisLevelUpSayGzOnceOrTwice() {
        BotReact.levelUp(me);
        long first = said(BotReact.GZ);
        assertTrue(first >= 1 && first <= BotReact.WINDOW_MAX, "gz lines: " + first);
        BotReact.levelUp(me);
        long second = said(BotReact.GZ);
        assertEquals(first, second, "the next level-up a moment later gets no more");
    }

    @Test
    void aSaleAtHisStallGetsOneThankYouAndIsRemembered() {
        int bot = s.bot.getId();
        server.bot.shop.BotDeal.sold(s.bot, me.getId(), 4000000, 1, 100);
        assertEquals(1, BotRelation.get(bot, me.getId()).fair());
        long n = said(BotReact.TY_SALE);
        assertEquals(1, n, "one thank you");
        server.bot.shop.BotDeal.sold(s.bot, me.getId(), 4000000, 1, 100);
        assertEquals(2, BotRelation.get(bot, me.getId()).fair(), "the second sale is remembered");
        assertEquals(n, said(BotReact.TY_SALE), "but not thanked again within five minutes");
    }

    @Test
    void aBotRobbedOfAKillComplainsAtMostOnceAndRemembers() {
        Monster m = Mockito.mock(Monster.class);
        Mockito.when(m.getMaxHp()).thenReturn(1000);
        Mockito.when(m.damageTaken()).thenReturn(Map.of(s.bot.getId(), 700L, me.getId(), 300L, 100, 10L));
        BotReact.killed(m, me);
        assertEquals(1, BotRelation.get(s.bot.getId(), me.getId()).ks());
        assertFalse(BotRelation.get(100, me.getId()).known(), "a bot that barely touched it is not robbed");
        assertEquals(1, said(BotReact.ANNOYED), "one grumble");
        BotReact.killed(m, me);
        assertEquals(1, BotRelation.get(s.bot.getId(), me.getId()).ks(), "one incident per pair per five minutes");
    }

    @Test
    void aKillTheBotDidNotWorkOnOrWonItselfIsNotAKs() {
        Monster m = Mockito.mock(Monster.class);
        Mockito.when(m.getMaxHp()).thenReturn(1000);
        Mockito.when(m.damageTaken()).thenReturn(Map.of(s.bot.getId(), 700L, me.getId(), 900L));
        BotReact.killed(m, me);
        assertFalse(BotRelation.get(s.bot.getId(), me.getId()).known(), "he did the lesser share");
    }

    @Test
    void whatHeKnowsReachesThePrompt() throws Exception {
        BotRelation.note(s.bot.getId(), me, BotRelation.Event.FAIR_DEAL);
        String[] prompt = {null};
        BotBrainLlm.Backend was = BotBrainLlm.backend;
        BotLlmGateway gwWas = BotBrainLlm.gateway;
        BotBrainLlm.gateway = new BotLlmGateway(System::currentTimeMillis);
        BotBrainLlm.backend = (sys, user, tokens, ms) -> {
            prompt[0] = sys;
            return "{\"action\":\"say\",\"arg\":\"\",\"say\":\"yo\"}";
        };
        try {
            BotHooks.onChat(me, "hi, how was the hunt?", BotBrain.Chat.WHISPER, s.bot);
            for (int i = 0; i < 50 && prompt[0] == null; i++) {
                Thread.sleep(50);
            }
        } finally {
            BotBrainLlm.backend = was;
            BotBrainLlm.gateway = gwWas;
        }
        assertTrue(prompt[0] != null && prompt[0].contains("You know him: Player2"), String.valueOf(prompt[0]));
        assertTrue(prompt[0].contains("1 fair trade"));
    }
}
