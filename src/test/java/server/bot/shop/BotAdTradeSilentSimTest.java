package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.Equip;
import client.inventory.InventoryType;
import net.packet.Packet;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.shop.BotOrders.Cat;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import server.bot.shop.BotOrders.Target;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A seller's ad with no price: the bot claims it and opens a window; every line the seller types there gets an answer. */
class BotAdTradeSilentSimTest {
    private static final int TOWN = 100000000;
    private static final int GLOVES = 1082002;
    private static final Target TARGET = new Target(Set.of(GLOVES), Cat.NONE, 0, 0, 0, null);
    private static Executor was;

    private static final class Stub implements BotMarket {
        public Interest interest(Character bot, Order o) {
            return o.side() == Side.SELL && o.target().fits(GLOVES) ? new Interest(Side.BUY, new client.inventory.Item(GLOVES, (short) 0, (short) 1), GLOVES, 1, 5_000, 11_000) : null;
        }

        public List<Offer> sells(Character bot) {
            return List.of();
        }

        public List<Want> wants(Character bot) {
            return List.of();
        }

        public BotTrade.Band price(Character bot, client.inventory.Item item, Side side) {
            return new BotTrade.Band(5_000, 11_000);
        }

        public boolean acceptable(Character bot, List<client.inventory.Item> give, long giveMesos, List<client.inventory.Item> get, long getMesosNet) {
            return true;
        }

        public void done(Character bot, int partnerId, List<client.inventory.Item> gave, long gaveMesos, List<client.inventory.Item> got, long gotMesosNet, boolean ok) {
        }
    }

    @BeforeAll
    static void init() {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = false;
        BotTradeText.words = false;
    }

    @AfterAll
    static void done() {
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
        BotTradeChat.words = true;
        BotTradeText.words = true;
    }

    @BeforeEach
    void setUp() {
        BotMarket.impl.set(new Stub());
        BotOrders.clear();
        BotTradeChat.clear();
        BotDeal.clear();
    }

    @AfterEach
    void tearDown() {
        BotMarket.impl.set(BotMarket.BASIC);
        BotOrders.clear();
        BotTradeChat.clear();
        BotDeal.clear();
    }

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private static long botLines(Character me, String bot) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().filter(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1).contains(bot + " : ")).count();
    }

    private static String lastLine(Character me, String bot) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().map(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1)).filter(t -> t.contains(bot + " : "))
                .map(t -> t.substring(t.indexOf(bot + " : ") + bot.length() + 3)).reduce((a, b) -> b).orElse("");
    }

    private static boolean await(java.util.function.BooleanSupplier c) throws Exception {
        for (int i = 0; i < 100 && !c.getAsBoolean(); i++) {
            Thread.sleep(30);
        }
        return c.getAsBoolean();
    }

    private static void ticks(BotSim s, int n) {
        for (int i = 0; i < n; i++) {
            BotDeal.owns(s.self, s.map, s.bot.getPosition(), BotClock.now());
            BotClock.advance(BotDeal.STEP_MS);
        }
    }

    /** Real timing: typing and model delays on, the real deal executor, short real sleeps. Every row of the run, in order (the bot is liveBot); each typed line is sent about 2.4 s after the last. */
    private static List<server.bot.BotTalk.Row> live(String... typed) throws Exception {
        List<server.bot.BotTalk.Row> rows = new java.util.concurrent.CopyOnWriteArrayList<>();
        server.bot.BotTalk.capture(rows::addAll);
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
        try (BotSim s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274))) {
            s.self.leader = null;
            s.bot.gainMeso(10_000_000, false);
            Character bot = s.bot, me = s.player(2, new Point(20, 274));
            Client c = me.getClient();
            Mockito.when(c.tryacquireClient()).thenReturn(true);
            Mockito.when(c.getPlayer()).thenReturn(me);
            Mockito.when(c.getChannel()).thenReturn(1);
            me.setLevel(50);
            Equip gloves = new Equip(GLOVES, (short) 1);
            me.getInventory(InventoryType.EQUIP).addItem(gloves);
            BotOrders.post(new Order(0, me.getId(), me.getName(), false, Side.SELL, TARGET, 1, 0, false, false, 1, TOWN, 0, "S > work gloves"));
            for (long t = 0; t <= BotTradeChat.DELAY_MAX && me.getTrade() == null; t += 1_000) {
                BotTradeChat.scan(s.self, bot, BotClock.now());
                BotClock.advance(1_000);
            }
            assertNotNull(me.getTrade(), "he invited me");
            send(me, BotActs.tradeAccept());
            liveTicks(s, 3, 300);
            send(me, BotActs.tradeItem(InventoryType.EQUIP, gloves.getPosition(), (short) 1, 1));
            liveTicks(s, 3, 300);
            liveSent.clear();
            for (String line : typed) {
                liveSent.add(System.currentTimeMillis());
                send(me, BotActs.tradeChat(line));
                liveTicks(s, 8, 300);
            }
            liveTicks(s, 30, 100);
            server.bot.BotTalk.flush();
            liveBot = bot.getId();
            return rows;
        } finally {
            server.bot.BotTalk.capture(null);
            server.bot.brain.BotVoice.live = false;
            BotDeal.run = Runnable::run;
        }
    }

    private static int liveBot;
    private static final List<Long> liveSent = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static void liveTicks(BotSim s, int n, long sleepMs) throws Exception {
        for (int i = 0; i < n; i++) {
            ticks(s, 1);
            Thread.sleep(sleepMs);
        }
    }

    @Test
    void liveHeDoesNotRepeatHimselfWhenISayNothing() throws Exception {
        List<String> said = live().stream().filter(r -> r.charId() == liveBot && r.kind().equalsIgnoreCase("SAY") && r.chan().equalsIgnoreCase("TRADE")).map(server.bot.BotTalk.Row::txt).toList();
        org.junit.jupiter.api.Assertions.assertEquals(1, said.stream().filter(l -> l.matches(".*\\d.*")).count(), "one bid, then quiet until I talk: " + said);
    }

    @Test
    void liveEachOfferAskGetsTheNumber() throws Exception {
        List<server.bot.BotTalk.Row> rows = live("offer", "offer for gloves");
        for (int i = 0; i < liveSent.size(); i++) {
            long from = liveSent.get(i), to = from + 2_500;
            assertTrue(rows.stream().anyMatch(r -> r.charId() == liveBot && r.kind().equalsIgnoreCase("SAY") && r.chan().equalsIgnoreCase("TRADE") && r.at() >= from && r.at() <= to && r.txt().matches(".*\\d.*")),
                    "'" + (i == 0 ? "offer" : "offer for gloves") + "' got the number in trade chat: " + rows.stream().map(r -> r.charId() + ":" + r.txt()).toList());
        }
    }

    @Test
    void liveBidLandsInTradeChatNotMap() throws Exception {
        List<server.bot.BotTalk.Row> rows = live("offer");
        boolean opened = false;
        boolean bid = false;
        for (server.bot.BotTalk.Row r : rows) {
            opened |= r.kind().equalsIgnoreCase("TRADE_ANSWER");
            if (r.kind().equalsIgnoreCase("SAY") && r.charId() == liveBot) {
                assertTrue(!opened || r.chan().equalsIgnoreCase("TRADE"), "a line after the window opened went to " + r.chan() + ": " + r.txt());
                bid |= r.chan().equalsIgnoreCase("TRADE") && r.txt().matches(".*\\d.*");
            }
        }
        assertTrue(bid, "the bid is in trade chat: " + rows.stream().map(server.bot.BotTalk.Row::txt).toList());
    }

    @Test
    void everyLineInTheWindowIsAnswered() throws Exception {
        window(null);
    }

    @Test
    void theModelWordsTheLinesWhenItIsUp() throws Exception {
        java.util.List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
        BotTradeText.words = true;
        try {
            window(asked);
        } finally {
            BotTradeText.words = false;
            backend(null);
        }
        assertTrue(asked.stream().anyMatch(u -> u.contains("hello?")), "the trade lane asked the model about 'hello?': " + asked);
    }

    private static Object brainReal;

    /** asked null = the real backend back; else a fake model that records what it is asked. */
    private static void backend(java.util.List<String> asked) throws Exception {
        Class<?> type = Class.forName("server.bot.brain.BotBrainLlm$Backend");
        java.lang.reflect.Field f = server.bot.brain.BotBrainLlm.class.getDeclaredField("backend");
        f.setAccessible(true);
        if (asked == null) {
            f.set(null, brainReal);
            return;
        }
        brainReal = f.get(null);
        f.set(null, java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            asked.add((String) a[1]);
            return a[1].toString().contains("Your move") ? "yeah still here" : "CHAT";
        }));
    }

    /** A fake model: answers the trade turn (the chat JSON) with `turn`, every other call with "CHAT". null turn = the model throws. */
    private static void turnBackend(String turn) throws Exception {
        Class<?> type = Class.forName("server.bot.brain.BotBrainLlm$Backend");
        java.lang.reflect.Field f = server.bot.brain.BotBrainLlm.class.getDeclaredField("backend");
        f.setAccessible(true);
        if (brainReal == null) {
            brainReal = f.get(null);
        }
        f.set(null, java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            if (a[0].toString().contains("ONE JSON object")) {
                if (turn == null) {
                    throw new java.io.IOException("model down");
                }
                return turn;
            }
            return "CHAT";
        }));
    }

    /** A window with his gloves in and the bot's bid standing, then the bot's rows for `line` typed there under a fake model. */
    private List<server.bot.BotTalk.Row> unplacedLine(String turn, String line) throws Exception {
        List<server.bot.BotTalk.Row> rows = new java.util.concurrent.CopyOnWriteArrayList<>();
        server.bot.BotTalk.capture(rows::addAll);
        BotTradeText.words = true;
        turnBackend(turn);
        try (BotSim s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274))) {
            s.self.leader = null;
            s.bot.gainMeso(10_000_000, false);
            Character bot = s.bot, me = s.player(2, new Point(20, 274));
            Client c = me.getClient();
            Mockito.when(c.tryacquireClient()).thenReturn(true);
            Mockito.when(c.getPlayer()).thenReturn(me);
            Mockito.when(c.getChannel()).thenReturn(1);
            me.setLevel(50);
            Equip gloves = new Equip(GLOVES, (short) 1);
            me.getInventory(InventoryType.EQUIP).addItem(gloves);
            BotOrders.post(new Order(0, me.getId(), me.getName(), false, Side.SELL, TARGET, 1, 0, false, false, 1, TOWN, 0, "S > work gloves"));
            for (long t = 0; t <= BotTradeChat.DELAY_MAX && me.getTrade() == null; t += 1_000) {
                BotTradeChat.scan(s.self, bot, BotClock.now());
                BotClock.advance(1_000);
            }
            send(me, BotActs.tradeAccept());
            ticks(s, 2);
            send(me, BotActs.tradeItem(InventoryType.EQUIP, gloves.getPosition(), (short) 1, 1));
            ticks(s, 3);
            Thread.sleep(300);
            server.bot.BotTalk.flush();
            int before = (int) rows.stream().filter(r -> r.charId() == bot.getId() && r.kind().equalsIgnoreCase("SAY")).count();
            send(me, BotActs.tradeChat(line));
            ticks(s, 2);
            for (int i = 0; i < 100 && rows.stream().filter(r -> r.charId() == bot.getId() && r.kind().equalsIgnoreCase("SAY")).count() <= before; i++) {
                Thread.sleep(30);
                server.bot.BotTalk.flush();
            }
            server.bot.BotTalk.flush();
            return rows.stream().filter(r -> r.charId() == bot.getId() && r.kind().equalsIgnoreCase("SAY")).skip(before).toList();
        } finally {
            server.bot.BotTalk.capture(null);
            BotTradeText.words = false;
            brainReal = null;
        }
    }

    @Test
    void anUnplacedLineIsChattedByTheModelAndLogged() throws Exception {
        List<server.bot.BotTalk.Row> rows = unplacedLine("{\"tool\":\"say\",\"args\":{},\"say\":\"yeah still here\"}", "hello?");
        assertTrue(rows.stream().anyMatch(r -> r.txt().contains("yeah still here") && "unplaced: say".equals(r.note())), "model chat, noted: " + rows.stream().map(r -> r.txt() + "|" + r.note()).toList());
    }

    @Test
    void anUnplacedLineRunsTheModelsToolThroughTheDriver() throws Exception {
        List<server.bot.BotTalk.Row> rows = unplacedLine("{\"tool\":\"counter\",\"args\":{\"price\":\"5k\"},\"say\":\"\"}", "hello?");
        assertTrue(rows.stream().anyMatch(r -> r.txt().matches(".*5k.*") && "unplaced: counter".equals(r.note())), "the standing number restated by the driver: " + rows.stream().map(r -> r.txt() + "|" + r.note()).toList());
    }

    @Test
    void aNumberTheCodeDidNotGiveFallsBackToThePool() throws Exception {
        for (String turn : new String[]{"{\"tool\":\"counter\",\"args\":{\"price\":\"999k\"},\"say\":\"\"}", "{\"tool\":\"say\",\"args\":{},\"say\":\"ill take 9999\"}", null}) {
            List<server.bot.BotTalk.Row> rows = unplacedLine(turn, "hello?");
            assertTrue(rows.stream().anyMatch(r -> "unplaced: pool".equals(r.note()) && !r.txt().matches(".*\\d{3,}.*")), "pool line for " + turn + ": " + rows.stream().map(r -> r.txt() + "|" + r.note()).toList());
            BotDeal.clear();
            BotOrders.clear();
            BotTradeChat.clear();
        }
    }

    private void window(java.util.List<String> asked) throws Exception {
        if (asked != null) {
            backend(asked);
        }
        try (BotSim s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274))) {
            s.self.leader = null;
            s.bot.gainMeso(10_000_000, false);
            Character bot = s.bot, me = s.player(2, new Point(20, 274));
            Client c = me.getClient();
            Mockito.when(c.tryacquireClient()).thenReturn(true);
            Mockito.when(c.getPlayer()).thenReturn(me);
            Mockito.when(c.getChannel()).thenReturn(1);
            me.setLevel(50);
            Equip gloves = new Equip(GLOVES, (short) 1);
            me.getInventory(InventoryType.EQUIP).addItem(gloves);

            BotOrders.post(new Order(0, me.getId(), me.getName(), false, Side.SELL, TARGET, 1, 0, false, false, 1, TOWN, 0, "S > work gloves"));
            for (long t = 0; t <= BotTradeChat.DELAY_MAX && me.getTrade() == null; t += 1_000) {
                BotTradeChat.scan(s.self, bot, BotClock.now());
                BotClock.advance(1_000);
            }
            assertNotNull(me.getTrade(), "he invited me");
            send(me, BotActs.tradeAccept());
            ticks(s, 2);
            send(me, BotActs.tradeItem(InventoryType.EQUIP, gloves.getPosition(), (short) 1, 1));
            ticks(s, 3);

            String name = bot.getName();
            long before = botLines(me, name);
            send(me, BotActs.tradeChat("offer"));
            ticks(s, 3);
            assertTrue(await(() -> botLines(me, name) > before), "answers 'offer' in trade chat; session=" + BotDeal.hasSession(bot, me));
            String bid = lastLine(me, name);
            assertTrue(bid.matches(".*\\d.*"), "asked for an offer, the buyer bids: " + bid);
            long afterOffer = botLines(me, name);
            send(me, BotActs.tradeChat("hello?"));
            assertTrue(await(() -> botLines(me, name) > afterOffer), "answers 'hello?' in trade chat");
            long afterHello = botLines(me, name);
            BotDeal.clear();
            send(me, BotActs.tradeChat("anyone there?"));
            assertTrue(await(() -> botLines(me, name) > afterHello), "an orphan window (no session) is answered too");
        }
    }
}
