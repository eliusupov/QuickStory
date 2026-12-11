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
import server.bot.BotHooks;
import server.bot.BotSim;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real player whispers a bot while the model is down, late or fine: never an error text in chat, never a stale answer. */
class BotChatLeakSimTest {
    private static BotLlmGateway was;
    private static BotBrainLlm.Backend wasBackend;
    private BotSim s;
    private Character me;
    private BotLlmGateway gw;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        was = BotBrainLlm.gateway;
        wasBackend = BotBrainLlm.backend;
        BotVoice.live = false;
    }

    @AfterAll
    static void done() {
        BotBrainLlm.gateway = was;
        BotBrainLlm.backend = wasBackend;
        BotVoice.live = true;
    }

    @BeforeEach
    void setUp() throws Exception {
        s = new BotSim(100000000, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        me = s.player(2, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        BotConvo.clear();
        gw = new BotLlmGateway(System::currentTimeMillis);
        BotBrainLlm.gateway = gw;
    }

    @AfterEach
    void tearDown() throws Exception {
        s.close();
    }

    private List<String> heard() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().map(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1)).toList();
    }

    private void whisper(String text) {
        BotHooks.onChat(me, text, BotBrain.Chat.WHISPER, s.bot);
    }

    private static void settle() throws Exception {
        Thread.sleep(700);
    }

    private void assertNoMachineText() {
        for (String w : heard()) {
            assertFalse(w.matches("(?is).*(brain offline|something broke|did not get that|exception|http \\d{3}).*"), w);
        }
    }

    @Test
    void modelDownNeverPutsAnErrorInChat() throws Exception {
        BotBrainLlm.backend = (sys, user, tokens, ms) -> {
            throw new java.io.IOException("Connection refused");
        };
        for (int i = 0; i < 6; i++) { // past the breaker: the first fail on the model, the rest at the gate
            whisper("hello there " + i);
            settle();
        }
        assertNoMachineText();
    }

    @Test
    void junkFromTheModelNeverPutsAnErrorInChat() throws Exception {
        BotBrainLlm.backend = (sys, user, tokens, ms) -> "I cannot comply {{ not json";
        whisper("what are you up to");
        settle();
        assertNoMachineText();
    }

    @Test
    void goodAnswerIsDeliveredInTheSameChat() throws Exception {
        BotBrainLlm.backend = (sys, user, tokens, ms) -> "{\"action\":\"say\",\"arg\":\"\",\"say\":\"yo wassup\"}";
        whisper("what are you up to");
        settle();
        assertTrue(heard().stream().anyMatch(w -> w.contains("yo wassup")), heard().toString());
    }

    @Test
    void assistantSpeakFromTheModelIsNotSent() throws Exception {
        BotBrainLlm.backend = (sys, user, tokens, ms) -> "{\"action\":\"say\",\"arg\":\"\",\"say\":\"Hey there! How's your day going?\"}";
        whisper("what are you up to");
        settle();
        assertFalse(heard().stream().anyMatch(w -> w.contains("day going")), heard().toString());
    }

    @Test
    void aBotsLineNeverReachesTheModel() throws Exception {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        BotBrainLlm.backend = (sys, user, tokens, ms) -> {
            calls.incrementAndGet();
            return "{\"action\":\"say\",\"arg\":\"\",\"say\":\"yo\"}";
        };
        s.self.brain.onChat(s.bot, "hello bot", BotBrain.Chat.MAP);
        settle();
        assertTrue(calls.get() == 0 && gw.queued() == 0);
    }

    @Test
    void historyIsPerPlayer() {
        BotConvo.add(1, 2, "him: hi");
        BotConvo.add(1, 3, "him: sell?");
        assertTrue(BotConvo.lines(1, 2).equals(List.of("him: hi")));
        for (int i = 0; i < 10; i++) {
            BotConvo.add(1, 2, "me: " + i);
        }
        assertTrue(BotConvo.lines(1, 2).size() == BotConvo.LINES && BotConvo.lines(1, 3).size() == 1);
    }
}
