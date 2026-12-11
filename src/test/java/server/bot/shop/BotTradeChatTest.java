package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import net.packet.Packet;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.brain.BotBrain;
import server.bot.shop.BotOrders.Cat;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import server.bot.shop.BotOrders.Target;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The router and the crowd in Henesys with a stub market: who hears a line, who answers a board order and when. The model is off. */
class BotTradeChatTest {
    private static final int TOWN = 100000000;
    private static final int STAR = 2070000;
    private static final long OPEN = 6_000_000, LIMIT = 8_000_000;
    private static final BotOrders.Target STARS = new Target(Set.of(STAR), Cat.NONE, 0, 0, 0, null);
    private static Executor was;

    /** Wants the star at 6m..8m, sells nothing; a named price over 1.3 x the limit is not interesting (B's rule). */
    private static final class Stub implements BotMarket {
        List<Want> wants = List.of();

        public Interest interest(Character bot, Order o) {
            if (o.side() != Side.SELL || !o.target().fits(STAR) || o.price() > LIMIT * 13 / 10) {
                return null;
            }
            return new Interest(Side.BUY, new Item(STAR, (short) 0, (short) 1), STAR, 1, OPEN, LIMIT);
        }

        public List<Offer> sells(Character bot) {
            return List.of();
        }

        public List<Want> wants(Character bot) {
            return wants;
        }

        public BotTrade.Band price(Character bot, Item item, Side side) {
            return new BotTrade.Band(OPEN, LIMIT);
        }

        public boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
            return true;
        }

        public void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
        }
    }

    private Stub market;

    @BeforeAll
    static void init() {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = false;
    }

    @AfterAll
    static void done() {
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
        BotTradeChat.words = true;
    }

    @BeforeEach
    void setUp() {
        market = new Stub();
        BotMarket.impl.set(market);
        BotOrders.clear();
        BotTradeChat.clear();
        BotDeal.clear();
    }

    @AfterEach
    void tearDown() {
        BotMarket.impl.set(BotMarket.BASIC);
        BotOrders.clear();
        BotTradeChat.clear();
    }

    private static BotSim town() throws Exception {
        BotSim s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.leader = null; // a resident, not a companion
        s.bot.gainMeso(10_000_000, false);
        return s;
    }

    private static Character player(BotSim s, int id) throws Exception {
        Character me = s.player(id, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        me.setLevel(50);
        return me;
    }

    private static void post(Character me, long price) {
        BotOrders.post(new Order(0, me.getId(), me.getName(), false, Side.SELL, STARS, 1, price, false, false, 1, me.getMapId(), 0, "S> star"));
    }

    private static void whisper(Character me, Character bot, String text) {
        BotHooks.onChat(me, text, BotBrain.Chat.WHISPER, bot);
    }

    /** The bot's whispers to this player, as raw packet text. */
    private static List<String> lines(Character me) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().filter(p -> BotSim.opcode(p.getBytes()) == SendOpcode.WHISPER.getValue())
                .map(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1)).toList();
    }

    /** Resident ticks over this much time. */
    private static void scans(BotSim s, long ms) {
        for (long t = 0; t <= ms; t += 1_000) {
            BotTradeChat.scan(s.self, s.bot, BotClock.now());
            BotClock.advance(1_000);
        }
    }

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    /** The deal over: his tick is his again, so the next test starts free. */
    private static void finish(BotSim s, Character me) {
        if (me.getTrade() != null) {
            send(me, BotActs.miniRoomExit());
        }
        BotDeal.owns(s.self, s.map, s.bot.getPosition(), BotClock.now());
        BotDeal.clear();
    }

    @Test
    void ordinaryChatIsTheBrainsAndATradeWhisperIsNot() throws Exception {
        try (BotSim s = town()) {
            Character me = player(s, 2);
            BotHooks.onChat(me, "hi there", BotBrain.Chat.MAP, null);
            assertFalse(BotDeal.hasSession(s.bot, me), "no session from small talk");
            assertFalse(BotTradeChat.heard(s.self, me, "how are you doing today", BotBrain.Chat.WHISPER, true, List.of()));
            assertTrue(BotTradeChat.heard(s.self, me, "S> subi throwing stars 7m", BotBrain.Chat.WHISPER, true, List.of()), "a trade line is taken");
            assertTrue(BotDeal.hasSession(s.bot, me));
            finish(s, me);
        }
    }

    @Test
    void anOrderIsAnsweredAfterTheTableDelayWithAnInviteNotAWhisper() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2);
            post(me, 0);
            BotTradeChat.scan(s.self, bot, BotClock.now());
            BotClock.advance(BotTradeChat.DELAY_MIN - 1);
            BotTradeChat.scan(s.self, bot, BotClock.now());
            assertFalse(BotDeal.hasSession(bot, me), "nothing before the shortest delay of the table");
            scans(s, BotTradeChat.DELAY_MAX);
            assertTrue(BotDeal.hasSession(bot, me), "he answered the order");
            assertTrue(lines(me).isEmpty(), "same map: no whisper first " + lines(me));
            finish(s, me);
        }
    }

    @Test
    void genericPostIsAnsweredToo() throws Exception {
        try (BotSim s = town()) {
            Character me = player(s, 2);
            market.wants = List.of(new BotMarket.Want(new Target(Set.of(), Cat.SCROLL, 0, 0, 0, null), 1, 100_000, 200_000));
            BotOrders.post(new Order(0, me.getId(), me.getName(), false, Side.SELL, new Target(Set.of(), Cat.SCROLL, 0, 0, 0, null),
                    0, 0, false, false, 1, TOWN, 0, "selling scrolls"));
            scans(s, BotTradeChat.DELAY_MAX);
            assertTrue(BotDeal.hasSession(s.bot, me));
            finish(s, me);
        }
    }

    @Test
    void repeatPostIsOneOrder() throws Exception {
        try (BotSim s = town()) {
            Character me = player(s, 2);
            post(me, 0);
            scans(s, BotTradeChat.DELAY_MAX);
            finish(s, me);
            post(me, 0);
            scans(s, BotTradeChat.DELAY_MAX);
            assertFalse(BotDeal.hasSession(s.bot, me), "the board keeps one order id; each bot answers it once");
        }
    }

    @Test
    void aSecondPlayerGetsQueueOnceAndIsServedWhenTheFirstEnds() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2), other = player(s, 3);
            whisper(me, bot, "S> subi throwing stars 7m");
            assertTrue(BotDeal.hasSession(bot, me));
            whisper(other, bot, "S> subi throwing stars 7m");
            assertEquals(1, lines(other).size(), "told to wait");
            whisper(other, bot, "hello? S> subi throwing stars 7m");
            assertEquals(1, lines(other).size(), "told once");
            assertFalse(BotDeal.hasSession(bot, other));
            finish(s, me);
            BotTradeChat.scan(s.self, bot, BotClock.now());
            assertTrue(BotDeal.hasSession(bot, other), "answered when the first ends");
            finish(s, other);
        }
    }

    @Test
    void botInPqSaysBusyAndAnswersNoOrders() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2);
            bot.setEventInstance(Mockito.mock(EventInstanceManager.class));
            try {
                post(me, 0);
                scans(s, 60_000);
                assertFalse(BotDeal.hasSession(bot, me), "no answers to orders in a pq");
                whisper(me, bot, "S> subi throwing stars 7m");
                assertEquals(1, lines(me).size(), "one busy line");
                assertFalse(BotDeal.hasSession(bot, me));
            } finally {
                bot.setEventInstance(null);
            }
        }
    }

    @Test
    void aMutedPairGetsSilence() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2);
            BotTradeChat.mute(bot, me);
            assertTrue(BotTradeChat.heard(s.self, me, "S> subi throwing stars 7m", BotBrain.Chat.WHISPER, true, List.of()));
            assertFalse(BotDeal.hasSession(bot, me));
            assertTrue(lines(me).isEmpty());
            post(me, 0);
            scans(s, BotTradeChat.DELAY_MAX);
            assertFalse(BotDeal.hasSession(bot, me), "nor does he start one");
        }
    }
}
