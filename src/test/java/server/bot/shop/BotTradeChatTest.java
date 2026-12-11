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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.bot.BotActs;
import server.bot.BotClock;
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

/** Scripted whisper conversations with a stub market in Henesys; the model is off (templates), so the outcomes are the LLM-off ones. */
class BotTradeChatTest {
    private static final int TOWN = 100000000, MARKET = 100000100, FAR = 101010103; // 1 and 6 legs from Henesys, both without mobs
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
    private MockedStatic<BotTradeParse> parse;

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
        // the parser is phase A's: "wts star [N]" whispered is a SELL order of the star
        parse = Mockito.mockStatic(BotTradeParse.class);
        parse.when(() -> BotTradeParse.parse(Mockito.anyString(), Mockito.anyBoolean())).thenAnswer(i -> {
            String t = i.getArgument(0);
            if (!t.startsWith("wts star")) {
                return List.of();
            }
            long price = t.length() > 9 ? BotTradeText.mesosIn(t.substring(9)) : 0;
            return List.of(new Order(0, 0, null, false, Side.SELL, STARS, 1, price, false, false, 0, 0, 0, t));
        });
    }

    @AfterEach
    void tearDown() {
        parse.close();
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

    private static void say(Character me, Character bot, String text) {
        assertTrue(BotTradeChat.heard(me, text, BotBrain.Chat.WHISPER, bot), "a trade whisper never reaches the brain: " + text);
    }

    /** The bot's whispers to this player, as raw packet text. */
    private static List<String> whispers(Character me) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().map(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1)).filter(p -> p.contains("SimBot")).toList();
    }

    private static boolean heardLine(Character me, String part) {
        return whispers(me).stream().anyMatch(w -> w.contains(part));
    }

    /** Resident ticks over this much time. */
    private static void scans(BotSim s, long ms) {
        for (long t = 0; t <= ms; t += 5_000) {
            BotTradeChat.scan(s.self, s.bot, BotClock.now());
            BotClock.advance(5_000);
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
        assertTrue(BotDeal.free(s.bot));
    }

    @Test
    void fullDeal() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2);
            me.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
            int botMeso = bot.getMeso();
            assertFalse(BotTradeChat.heard(me, "hi there", BotBrain.Chat.MAP, null), "ordinary chat is the brain's");
            post(me, 0);

            BotTradeChat.scan(s.self, bot, BotClock.now());
            BotClock.advance(BotTradeChat.DELAY_MIN - 1);
            BotTradeChat.scan(s.self, bot, BotClock.now());
            assertTrue(whispers(me).isEmpty(), "no answer in the first 5 s");
            scans(s, BotTradeChat.DELAY_MAX);
            assertFalse(heardLine(me, "6,000,000") || heardLine(me, "ping me"), "same map: no whisper first " + whispers(me));
            for (int i = 0; i < 200 && me.getTrade() == null; i++) {
                BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
                BotClock.advance(1000);
            }
            assertNotNull(me.getTrade(), "he invited me");

            send(me, BotActs.tradeAccept());
            for (int i = 0; i < 2; i++) {
                BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
                BotClock.advance(BotDeal.STEP_MS);
            }
            Item star = me.getInventory(InventoryType.USE).findById(STAR);
            send(me, BotActs.tradeItem(InventoryType.USE, star.getPosition(), (short) 1, 1));
            send(me, BotActs.tradeChat("ok"));
            for (int i = 0; i < 3; i++) {
                BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
                BotClock.advance(BotDeal.STEP_MS);
            }
            long price = bot.getTrade().getMeso();
            assertTrue(price >= OPEN && price <= LIMIT, "the agreed price, inside his band: " + price);
            send(me, BotActs.tradeConfirm());
            assertNull(bot.getTrade());
            assertNotNull(bot.getInventory(InventoryType.USE).findById(STAR), "he got the item");
            assertEquals(botMeso - price, bot.getMeso());
            finish(s, me);
        }
    }

    @Test
    void genericPostIsAnsweredByAnInvite() throws Exception {
        try (BotSim s = town()) {
            Character me = player(s, 2);
            market.wants = List.of(new BotMarket.Want(new Target(Set.of(), Cat.SCROLL, 0, 0, 0, null), 1, 100_000, 200_000));
            BotOrders.post(new Order(0, me.getId(), me.getName(), false, Side.SELL, new Target(Set.of(), Cat.SCROLL, 0, 0, 0, null),
                    0, 0, false, false, 1, TOWN, 0, "selling scrolls"));
            scans(s, BotTradeChat.DELAY_MAX + 5_000);
            assertFalse(heardLine(me, "which ones") || heardLine(me, "ping me"), "same map: no whisper first");
            assertFalse(BotDeal.free(s.bot), "he is on his way to invite");
        }
    }

    @Test
    void repeatPostOneWhisper() throws Exception {
        try (BotSim s = town()) {
            Character me = player(s, 2);
            post(me, 0);
            scans(s, 20_000);
            post(me, 0);
            scans(s, 3 * BotTradeChat.TIMEOUT_MS);
            post(me, 0);
            scans(s, 60_000);
            assertTrue(whispers(me).size() <= 1, "the board keeps one order id; each bot answers it once");
        }
    }

    @Test
    void secondWhispererWaits() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2), other = player(s, 3);
            say(me, bot, "wts star");
            assertTrue(heardLine(me, "6,000,000"));
            say(other, bot, "wts star 7m");
            assertTrue(heardLine(other, "1 sec, trading"));
            say(other, bot, "wts star 7m");
            assertEquals(1, whispers(other).size(), "told once");
            say(me, bot, "nevermind");
            assertTrue(whispers(other).size() >= 2, "answered when the first ends");
            assertTrue(heardLine(other, "how about") || heardLine(other, "deal"), "his 7m ask is answered, a small gap is split");
        }
    }

    @Test
    void typoAskedBack() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2);
            say(me, bot, "wts star");
            say(me, bot, "5");
            assertTrue(heardLine(me, "5m?"), "a bare 5 is asked back");
            say(me, bot, "yes");
            assertTrue(heardLine(me, "deal, 5,000,000"), "taken at 5m, under his bid");
            assertNotNull(me.getTrade());
            finish(s, me);
        }
    }

    @Test
    void crazyPriceStillAnswered() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2);
            say(me, bot, "wts star 50m");
            assertTrue(heardLine(me, "too much"), "never silent on first contact " + whispers(me));
            assertTrue(heardLine(me, "6,000,000"));
        }
    }

    @Test
    void lowballSpamBacksOff() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2);
            say(me, bot, "wts star");
            for (int i = 0; i < 10 && !heardLine(me, "no deal"); i++) {
                say(me, bot, "20m");
            }
            assertTrue(heardLine(me, "no deal"), "declined at his max rounds");
            int n = whispers(me).size();
            say(me, bot, "20m");
            assertTrue(heardLine(me, "no"));
            say(me, bot, "wts star 20m");
            assertEquals(n + 1, whispers(me).size(), "one more no, then silence");
            assertNull(me.getTrade());
        }
    }

    @Test
    void botInPqRefuses() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2);
            bot.setEventInstance(Mockito.mock(EventInstanceManager.class));
            try {
                post(me, 0);
                scans(s, 60_000);
                assertTrue(whispers(me).isEmpty(), "no answers to orders in a pq");
                say(me, bot, "wts star");
                assertTrue(heardLine(me, "in pq, after"));
            } finally {
                bot.setEventInstance(null);
            }
        }
    }

    @Test
    void shortTripTakenLongOneNot() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = player(s, 2);
            s.warp(me, s.mapOf(MARKET), new Point(0, 0));
            say(me, bot, "wts star 6m");
            assertTrue(heardLine(me, "omw"), "a 1-leg trip to a town map");
            assertTrue(s.self.travel.active());
            s.self.travel.cancel();
            say(me, bot, "nevermind");

            s.warp(me, s.mapOf(FAR), new Point(0, 0));
            say(me, bot, "wts star 6m");
            assertTrue(heardLine(me, "im in"), "too far: he names his place");
            assertFalse(s.self.travel.active());
        }
    }
}
