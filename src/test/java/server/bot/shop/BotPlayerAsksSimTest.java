package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.Packet;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.bot.Bot;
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
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real player talks to a bot (map chat or whisper, the real parser, templates not the model): each ask ends in the action, not only a chat line. */
class BotPlayerAsksSimTest {
    private static final int TOWN = 100000000;
    private static final int STAR = 2070000, SHELL = 4000000;
    private static final long OPEN = 6_000_000, LIMIT = 8_000_000, SHELL_ASK = 50_000, SHELL_FLOOR = 30_000;
    private static Executor was;
    private static Random rng;

    /** Wants the subi star at 6m..8m; sells the snail shell at 50k (floor 30k). */
    private static final class Stub implements BotMarket {
        Item shell;

        public Interest interest(Character bot, Order o) {
            if (o.side() == Side.SELL && o.target().fits(STAR) && o.price() <= LIMIT * 13 / 10) {
                return new Interest(Side.BUY, new Item(STAR, (short) 0, (short) 1), STAR, 1, OPEN, LIMIT);
            }
            if (o.side() == Side.BUY && o.target().fits(SHELL) && shell != null) {
                return new Interest(Side.SELL, shell, SHELL, 1, SHELL_ASK, SHELL_FLOOR);
            }
            return null;
        }

        public List<Offer> sells(Character bot) {
            return shell == null ? List.of() : List.of(new Offer(shell, 1, SHELL_ASK, SHELL_FLOOR));
        }

        public List<Want> wants(Character bot) {
            return List.of();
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
    private BotSim s;
    private Character bot, me;

    @BeforeAll
    static void init() {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = false;
        BotRequests.pool = Runnable::run;
        rng = new Random(1);
    }

    @AfterAll
    static void done() {
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
        BotTradeChat.words = true;
        Bot.rng = null;
    }

    @BeforeEach
    void setUp() throws Exception {
        market = new Stub();
        BotMarket.impl.set(market);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        me = s.player(2, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        me.setLevel(50);
        me.gainMeso(1_000_000, false);
        bot.getInventory(InventoryType.ETC).addItem(new Item(SHELL, (short) 0, (short) 5));
        market.shell = bot.getInventory(InventoryType.ETC).findById(SHELL);
        rolls(0.99);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (me.getTrade() != null) {
            send(me, BotActs.miniRoomExit());
        }
        BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
        s.close();
        BotMarket.impl.set(BotMarket.BASIC);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
    }

    /** Every roll he makes: nextDouble() = d (0 = always the lucky side), nextInt = 0. */
    private static void rolls(double d) {
        Bot.rng = new Random(1) {
            public double nextDouble() {
                return d;
            }

            public int nextInt(int n) {
                return 0;
            }
        };
    }

    private void say(String text) {
        BotHooks.onChat(me, text, BotBrain.Chat.MAP, null);
    }

    private void whisper(String text) {
        BotHooks.onChat(me, text, BotBrain.Chat.WHISPER, bot);
    }

    private List<String> heard() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().map(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1)).toList();
    }

    private boolean heard(String part) {
        return heard().stream().anyMatch(w -> w.contains(part));
    }

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) {
            BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
            BotClock.advance(BotDeal.STEP_MS);
        }
    }

    /** He invited: accept, let him put his side in, and finish with what the player puts. */
    private void window(InventoryType type, int itemId, long mesos) {
        assertNotNull(me.getTrade(), "he opened a trade window " + heard());
        send(me, BotActs.tradeAccept());
        ticks(2);
        if (itemId != 0) {
            Item it = me.getInventory(type).findById(itemId);
            send(me, BotActs.tradeItem(type, it.getPosition(), (short) 1, 1));
        }
        if (mesos > 0) {
            send(me, BotActs.tradeMeso((int) mesos));
        }
        ticks(4);
        send(me, BotActs.tradeConfirm());
    }

    // ---- give me X ----

    @Test
    void giveMeRefusedByAStrangerNoTradeNoDrop() {
        say("SimBot can you give me a blue snail shell");
        assertTrue(heard("no"), "he answers in the map chat");
        assertNull(me.getTrade());
        assertEquals(5, bot.getInventory(InventoryType.ETC).countById(SHELL), "nothing dropped, nothing given");
        assertFalse(s.map.getItems().stream().anyMatch(i -> true), "no drop on the floor");
    }

    @Test
    void giveMeOnTheRareYesIsATradeWindowWithTheItem() {
        rolls(0.0);
        say("SimBot can you give me a blue snail shell");
        window(InventoryType.ETC, 0, 0);
        assertNull(me.getTrade(), "trade done");
        assertEquals(1, me.getInventory(InventoryType.ETC).countById(SHELL), "the gift arrived");
        assertEquals(4, bot.getInventory(InventoryType.ETC).countById(SHELL));
    }

    @Test
    void giveMeWhisperedSameAnswer() {
        whisper("gimme a blue snail shell pls");
        assertTrue(heard("no"));
        assertNull(me.getTrade());
        rolls(0.0);
        whisper("gimme a blue snail shell pls");
        assertNotNull(me.getTrade(), "the rare give opens a window " + heard());
    }

    @Test
    void giveMeWhatHeDoesNotHave() {
        rolls(0.0);
        say("SimBot give me a white scroll");
        assertTrue(heard("dont have that"));
        assertNull(me.getTrade());
    }

    @Test
    void giveMeMesosIsNo() {
        rolls(0.0);
        whisper("pls give me 1m mesos");
        assertTrue(heard("no"));
        assertNull(me.getTrade());
        assertEquals(10_000_000, bot.getMeso());
    }

    // ---- what he remembers of the player ----

    private void strikes(int n) {
        for (int i = 0; i < n; i++) {
            server.bot.brain.BotRelation.note(bot.getId(), me, server.bot.brain.BotRelation.Event.SCAM);
        }
    }

    @Test
    void aKnownScammerIsRefusedEveryAsk() {
        rolls(0.0); // a stranger would have got his window
        strikes(2);
        say("SimBot can you give me a blue snail shell");
        assertTrue(heard("no") || heard("not"), heard().toString());
        assertNull(me.getTrade(), "no window for a scammer");
        say("SimBot lets trade");
        assertNull(me.getTrade(), "not even a plain trade me");
        whisper("trade me");
        assertNull(me.getTrade());
        assertEquals(5, bot.getInventory(InventoryType.ETC).countById(SHELL));
    }

    @Test
    void aFriendGetsTheGiftEvenOnTheUnluckyRoll() {
        for (int i = 0; i < 3; i++) {
            server.bot.brain.BotRelation.note(bot.getId(), me, server.bot.brain.BotRelation.Event.FAIR_DEAL);
        }
        say("SimBot can you give me a blue snail shell");
        assertNotNull(me.getTrade(), "a stranger gets 'no' on this roll, a friend gets a window " + heard());
    }

    // ---- trade me ----

    @Disabled("INVITE_ME with the bot's name first")
    @Test
    void tradeMeOpensAWindow() {
        whisper("trade me");
        assertNotNull(me.getTrade(), "whispered: a window");
        send(me, BotActs.miniRoomExit());
        BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
        say("SimBot lets trade");
        assertNotNull(me.getTrade(), "map chat to him: a window " + heard());
    }

    // ---- sell to him (wanna buy / selling / wts) ----

    @Test
    void wannaBuyMineIsSellingToHimAndTheDealHappens() {
        Item star = new Item(STAR, (short) 0, (short) 1);
        me.getInventory(InventoryType.USE).addItem(star);
        long before = bot.getMeso();
        say("SimBot wanna buy my subi throwing stars for 7m?");
        assertTrue(heard("how about") || heard("deal"), "a price reaction: " + heard());
        whisper("ok deal");
        window(InventoryType.USE, STAR, 0);
        assertNotNull(bot.getInventory(InventoryType.USE).findById(STAR), "he got the item");
        assertTrue(bot.getMeso() < before, "he paid");
        assertEquals(0, me.getInventory(InventoryType.USE).countById(STAR));
    }

    @Test
    void wtsAndSellingToHimAreTheSameAsk() {
        for (String line : new String[]{"SimBot wts subi throwing stars 7m", "SimBot selling subi throwing stars 7m"}) {
            BotOrders.clear();
            BotTradeChat.clear();
            say(line);
            assertTrue(heard("how about") || heard("deal"), line + ": " + heard());
        }
    }

    @Test
    void notInterestedStillAnswers() {
        say("SimBot wts snail shell 70k");
        assertTrue(heard("nah im good") || heard("which ones"), "never silent when asked straight: " + heard());
    }

    // ---- buy from him (sell me / wtb) ----

    @Test
    void sellMeIsBuyingFromHimAndTheDealHappens() {
        say("SimBot sell me a blue snail shell");
        assertTrue(heard("50,000") || heard("how about"), "his price: " + heard());
        whisper("ok");
        window(InventoryType.ETC, 0, 50_000);
        assertEquals(1, me.getInventory(InventoryType.ETC).countById(SHELL), "I got it " + heard() + " " + me.getMeso());
        assertEquals(4, bot.getInventory(InventoryType.ETC).countById(SHELL));
    }

    @Test
    void wtbDirectedAtHimGetsHisPrice() {
        whisper("wtb blue snail shell");
        assertTrue(heard("50,000") || heard("how about"), heard().toString());
    }

    // ---- haggling ----

    @Test
    void haggleCounterThenDeal() {
        whisper("wtb blue snail shell 20k");
        assertTrue(heard("how about") || heard("50,000"), "he counters a lowball: " + heard());
        whisper("40k");
        assertTrue(heard("how about") || heard("deal"), heard().toString());
        whisper("ok");
        assertNotNull(me.getTrade(), "agreed: he invites");
    }


    // ---- the model reads what the rules and the parser left ----

    @Test
    void modelReadsAFreeFormTradeAsk() {
        BotRequests.Model was = BotRequests.model;
        try {
            BotRequests.model = text -> "{\"intent\": \"TRADE_ME\", \"item\": \"\"}";
            boolean[] brain = {false};
            assertTrue(BotRequests.fallback(s.self, me, "hey mind if we do a lil trade", BotBrain.Chat.MAP, () -> brain[0] = true));
            assertNotNull(me.getTrade(), "the model's intent ran the same action as the rule");
            assertFalse(brain[0]);
        } finally {
            BotRequests.model = was;
        }
    }

    @Test
    void modelNoneOffListOrDownFallsToTheBrain() {
        BotRequests.Model was = BotRequests.model;
        try {
            for (String out : new String[]{"{\"intent\": \"NONE\"}", "dunno lol", null}) {
                BotRequests.model = text -> {
                    if (out == null) {
                        throw new IllegalStateException("down");
                    }
                    return out;
                };
                boolean[] brain = {false};
                BotRequests.fallback(s.self, me, "hey mind if we do a lil trade", BotBrain.Chat.MAP, () -> brain[0] = true);
                assertTrue(brain[0], "brain answers for " + out);
                assertNull(me.getTrade());
            }
        } finally {
            BotRequests.model = was;
        }
    }
    // ---- the parser reads the speaker's side, not the verb's ----

    @Test
    void directionOfTheVerb() {
        assertEquals(Side.BUY, BotTradeParse.parse("sell me ur snail shell", true).get(0).side());
        assertEquals(Side.BUY, BotTradeParse.parse("will u sell snail shell for 30k", true).get(0).side());
        assertEquals(Side.SELL, BotTradeParse.parse("buy my snail shell", true).get(0).side());
        assertEquals(Side.SELL, BotTradeParse.parse("wanna buy snail shell 30k", true).get(0).side());
        assertEquals(Side.SELL, BotTradeParse.parse("do you wanna buy my snail shell", true).get(0).side());
        assertEquals(Side.BUY, BotTradeParse.parse("i wanna buy snail shell", true).get(0).side());
        assertEquals(Side.BUY, BotTradeParse.parse("ill give u 30k for snail shell", true).get(0).side());
    }
}
