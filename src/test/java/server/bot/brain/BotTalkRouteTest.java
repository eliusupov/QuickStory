package server.bot.brain;

import client.BuddylistEntry;
import client.Character;
import client.Job;
import net.opcodes.SendOpcode;
import net.packet.Packet;
import net.server.Server;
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
import server.bot.shop.BotDeal;
import server.bot.shop.BotDealFsm.Origin;
import server.bot.shop.BotTradeChat;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real player talking to a bot: whispers and deal chat reach the model with the bot's real context; unprompted whispers go to buddies only. The model is a fake. */
class BotTalkRouteTest {
    static final int TOWN = 100000000;
    private static BotLlmGateway wasGw;
    private static BotBrainLlm.Backend wasBackend;
    BotSim s;
    Character me;
    final List<String> systems = new CopyOnWriteArrayList<>();
    final List<String> users = new CopyOnWriteArrayList<>();
    volatile String answer = "{\"tool\":\"say\",\"args\":{},\"say\":\"in fm ch1 hbu\"}";

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        wasGw = BotBrainLlm.gateway;
        wasBackend = BotBrainLlm.backend;
        BotVoice.live = false;
    }

    @AfterAll
    static void done() {
        BotBrainLlm.gateway = wasGw;
        BotBrainLlm.backend = wasBackend;
        BotVoice.live = true;
    }

    @BeforeEach
    void setUp() throws Exception {
        clearDeals();
        s = new BotSim(true, TOWN, new Point(100, 274), new Point(0, 274), Job.BOWMAN, 25);
        s.self.leader = null;
        me = s.player(2, new Point(0, 274));
        me.setLevel(25);
        var c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        BotConvo.clear();
        BotBrainLlm.gateway = new BotLlmGateway(System::currentTimeMillis);
        BotBrainLlm.backend = (sys, user, tokens, ms) -> {
            systems.add(sys);
            users.add(user);
            return answer;
        };
    }

    @AfterEach
    void tearDown() throws Exception {
        clearDeals();
        if (s != null) {
            s.close();
        }
    }

    List<String> packets(int opcode) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        List<String> out = new ArrayList<>();
        for (Packet p : got.getAllValues()) {
            if (BotSim.opcode(p.getBytes()) == opcode) {
                out.add(new String(p.getBytes(), java.nio.charset.StandardCharsets.ISO_8859_1));
            }
        }
        return out;
    }

    boolean whispered(String part) {
        return packets(SendOpcode.WHISPER.getValue()).stream().anyMatch(t -> t.contains(part));
    }

    void waitFor(java.util.function.BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 100 && !ok.getAsBoolean(); i++) {
            Thread.sleep(30);
        }
    }

    @Test
    void whisperInAnOpenDealChatIsAnsweredByTheModelWithTheBotsContext() throws Exception {
        assertTrue(BotDeal.open(s.bot, me, null, server.bot.BotTalk.Chan.WHISPER, Origin.WHISPER));
        assertTrue(BotDeal.hasSession(s.bot, me));
        BotHooks.onChat(me, "where are you?", BotBrain.Chat.WHISPER, s.bot);
        waitFor(() -> whispered("in fm ch1 hbu"));
        assertTrue(whispered("in fm ch1 hbu"), "the model's line came back in the whisper");
        assertEquals(1, systems.size());
        String sys = systems.get(0);
        assertTrue(sys.contains(s.bot.getMap().getMapName()) && sys.contains(", channel "), "map and channel are in the prompt");
        assertTrue(sys.contains("level 25") && sys.contains("deal chat"), "level, job and the open deal are in the prompt");
        assertEquals("where are you?", users.get(0));
    }

    @Test
    void aTradeLineInTheSessionStaysWithTheDealMachine() throws Exception {
        assertTrue(BotDeal.open(s.bot, me, null, server.bot.BotTalk.Chan.WHISPER, Origin.WHISPER));
        assertFalse(BotTradeChat.talk(s.bot, me, "58k?", BotBrain.Chat.WHISPER));
        assertFalse(BotTradeChat.talk(s.bot, me, "how much for the claw", BotBrain.Chat.WHISPER));
        assertTrue(BotTradeChat.talk(s.bot, me, "where are you?", BotBrain.Chat.WHISPER));
        assertTrue(BotTradeChat.talk(s.bot, me, "lol what level are you", BotBrain.Chat.WHISPER));
    }

    @Test
    void aBotWhispersAStrangerOnlyAfterHeIsSpokenToAndABuddyAlways() throws Exception {
        BotVoice.whisper(s.bot, me, "come ch1 fm1", 0);
        Thread.sleep(150);
        assertFalse(whispered("come ch1 fm1"), "unprompted whisper to a stranger is dropped");
        me.getBuddylist().put(buddy());
        BotVoice.whisper(s.bot, me, "yo long time", 0);
        waitFor(() -> whispered("yo long time"));
        assertTrue(whispered("yo long time"), "a buddy gets it");
        me.getBuddylist().remove(s.bot.getId());
        BotVoice.whisper(s.bot, me, "second one", 0);
        Thread.sleep(150);
        assertFalse(whispered("second one"));
        BotHooks.onChat(me, "hey", BotBrain.Chat.WHISPER, s.bot);
        BotVoice.whisper(s.bot, me, "after he wrote", 0);
        waitFor(() -> whispered("after he wrote"));
        assertTrue(whispered("after he wrote"), "he whispered first: the bot may whisper back");
    }

    @Test
    void aLineABotSaysIsInTheHistoryHisAnswerIsRead() throws Exception {
        me.getBuddylist().put(buddy());
        BotVoice.whisper(s.bot, me, "come ch1 fm1", 0);
        waitFor(() -> whispered("come ch1 fm1"));
        BotHooks.onChat(me, "wgere are you?", BotBrain.Chat.WHISPER, s.bot);
        waitFor(() -> !systems.isEmpty());
        assertTrue(systems.get(0).contains("me: come ch1 fm1"), "what the bot said earlier is in the recent chat");
    }

    @Test
    void anOpenerIsOneModelLineSaidOnTheMapAndHisAnswerGoesToThatBot() throws Exception {
        Bot other = s.addBot(11, "NearBot", new Point(10, 274), Job.BOWMAN, 25);
        other.leader = null;
        answer = "im a bowman farming here lol";
        BotChatter.open(s.self, me);
        waitFor(() -> BotChatter.recent(me, List.of(s.self, other)) != null);
        assertEquals(s.self, BotChatter.recent(me, List.of(s.self, other)));
        assertTrue(systems.get(0).contains("level 25") && systems.get(0).contains(s.bot.getMap().getMapName()), "his persona, level and map are in the prompt");
        waitFor(() -> BotConvo.lines(s.bot.getId(), me.getId()).stream().anyMatch(l -> l.contains("im a bowman farming here lol")));
        assertTrue(BotConvo.lines(s.bot.getId(), me.getId()).stream().anyMatch(l -> l.contains("im a bowman farming here lol")));
    }

    @Test
    void anOpenerWithANumberOrAssistantWordsIsDropped() throws Exception {
        answer = "i am at 5000 exp lol";
        BotChatter.open(s.self, me);
        Thread.sleep(300);
        assertEquals(null, BotChatter.recent(me, List.of(s.self)));
        answer = "how can i help you today";
        BotChatter.open(s.self, me);
        Thread.sleep(300);
        assertEquals(null, BotChatter.recent(me, List.of(s.self)));
    }

    BuddylistEntry buddy() {
        return new BuddylistEntry(s.bot.getName(), "Default Group", s.bot.getId(), 1, true);
    }

    static void clearDeals() throws Exception {
        var m = BotDeal.class.getDeclaredMethod("clear");
        m.setAccessible(true);
        m.invoke(null);
    }
}
