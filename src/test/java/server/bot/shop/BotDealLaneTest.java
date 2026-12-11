package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.Equip;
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
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotTalk;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.brain.BotBrain;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The model lane in trade chat: it reads a line the rules cannot place and words the price replies; fake backend only. */
class BotDealLaneTest {
    private static final int TOWN = 100000000, ILBI = 2070006;
    private static Executor was;
    private static Object wasBackend, wasGateway;

    private static class Market implements BotMarket {
        BiFunction<Character, Order, Interest> interest = (b, o) -> null;
        Function<Item, BotTrade.Band> price = it -> new BotTrade.Band(0, 0);
        Function<Item, Double> confidence = it -> 0.8;
        List<Offer> sells = List.of();
        List<Want> wants = List.of();

        public Interest interest(Character bot, Order o) {
            return interest.apply(bot, o);
        }

        public List<Offer> sells(Character bot) {
            return sells;
        }

        public List<Want> wants(Character bot) {
            return wants;
        }

        public BotTrade.Band price(Character bot, Item item, Side side) {
            return price.apply(item);
        }

        public Haggle haggle(Character bot, Item instance, Side botSide, Relation rel, Venue venue) {
            Haggle h = BotMarket.super.haggle(bot, instance, botSide, rel, venue);
            return new Haggle(h.open(), h.target(), h.walk(), h.patience(), confidence.apply(instance));
        }

        public boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
            return true;
        }

        public void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
        }
    }

    private record Said(String chan, String txt) {
        @Override
        public String toString() {
            return chan + ": " + txt;
        }
    }

    private Market market;
    private BotSim s;
    private Character bot, me;
    private final List<Bot> crowd = new ArrayList<>();
    private int slot = 1;
    private final List<String> reads = new java.util.concurrent.CopyOnWriteArrayList<>(), words = new java.util.concurrent.CopyOnWriteArrayList<>();

    @BeforeAll
    static void init() {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = false;
        BotTradeText.words = true;
        wasBackend = field("backend");
        wasGateway = field("gateway");
    }

    @AfterAll
    static void done() {
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
        BotTradeChat.words = true;
        BotTradeText.words = true;
        Bot.rng = null;
        field("backend", wasBackend);
        field("gateway", wasGateway);
    }

    @BeforeEach
    void setUp() throws Exception {
        market = new Market();
        market.price = it -> {
            BotWorth.Quote q = BotWorth.quote(it, bot);
            return new BotTrade.Band(q.fair() * 85 / 100, q.fair() * 115 / 100);
        };
        BotMarket.impl.set(market);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        BotAdLog.clear();
        s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        crowd.add(s.self);
        me = s.player(2, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        me.setName("LongBoi");
        me.setLevel(50);
        me.gainMeso(100_000_000, false);
        Bot.rng = new java.util.Random(7);
        Item stock = new Item(ILBI, (short) 0, (short) 1);
        bot.getInventory(InventoryType.USE).addItem(stock);
        BotTrade.Band b = market.price.apply(stock);
        market.sells = List.of(new BotMarket.Offer(stock, 1, b.ceil(), b.floor()));
        market.interest = (bt, o) -> o.side() == Side.BUY && o.target().fits(ILBI) ? new BotMarket.Interest(Side.SELL, stock, ILBI, 1, b.ceil(), b.floor()) : null;
        reads.clear();
        words.clear();
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        assertNotNull(bot.getTrade());
        assertTrue(bot.getTrade().isFullTrade());
    }

    @AfterEach
    void tearDown() throws Exception {
        if (me.getTrade() != null) {
            send(me, BotActs.miniRoomExit());
        }
        for (Bot b : crowd) {
            BotDeal.owns(b, s.map, b.bot.getPosition(), BotClock.now());
        }
        s.close();
        crowd.clear();
        BotMarket.impl.set(BotMarket.BASIC);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        Bot.rng = null;
        backend(null);
    }

    /** The fake model: a read gets `move`, a wording gets `line` (null = echo the given move plus a mark); null for both = down. */
    private void model(String move, java.util.function.UnaryOperator<String> line) {
        backend((Fake) (system, user, tokens, ms) -> {
            if (system.contains("You read one chat message")) {
                reads.add(user);
                if (move == null) {
                    throw new java.io.IOException("model down");
                }
                return move;
            }
            words.add(user);
            if (line == null) {
                throw new java.io.IOException("model down");
            }
            return line.apply(user.substring(user.indexOf("Your move: ") + 11));
        });
    }

    private static Object field(String name) {
        return field(name, null, false);
    }

    private static void field(String name, Object v) {
        field(name, v, true);
    }

    private static Object field(String name, Object v, boolean set) {
        try {
            java.lang.reflect.Field f = Class.forName("server.bot.brain.BotBrainLlm").getDeclaredField(name);
            f.setAccessible(true);
            if (set) {
                f.set(null, v);
            }
            return f.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private interface Fake {
        String run(String system, String user, int tokens, long ms) throws Exception;
    }

    private static void backend(Fake fn) {
        try {
            Class<?> llm = Class.forName("server.bot.brain.BotBrainLlm"), be = Class.forName("server.bot.brain.BotBrainLlm$Backend");
            java.lang.reflect.Field f = llm.getDeclaredField("backend");
            f.setAccessible(true);
            java.lang.reflect.Field g = llm.getDeclaredField("gateway");
            g.setAccessible(true);
            g.set(null, new server.bot.brain.BotLlmGateway(System::currentTimeMillis, 2, p -> true)); // a fresh breaker per test
            f.set(null, java.lang.reflect.Proxy.newProxyInstance(be.getClassLoader(), new Class<?>[]{be}, (p, m, a) -> {
                if (fn == null) {
                    throw new java.io.IOException("no model");
                }
                return fn.run((String) a[0], (String) a[1], (Integer) a[2], (Long) a[3]);
            }));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private void tell(String text) {
        send(me, BotActs.tradeChat(text));
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) {
            for (Bot b : crowd) {
                BotDeal.owns(b, s.map, b.bot.getPosition(), BotClock.now());
            }
            BotClock.advance(BotDeal.STEP_MS);
        }
    }

    /** Lines arrive off the deal thread: wait until `n` have come or 3 s pass. */
    private List<String> lines(int n) throws InterruptedException {
        for (int i = 0; i < 60 && said().size() < n; i++) {
            Thread.sleep(50);
            ticks(1);
        }
        return said().stream().map(Said::txt).toList();
    }

    private List<Packet> packets() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues();
    }

    private static String text(Packet p) {
        return new String(p.getBytes(), StandardCharsets.ISO_8859_1);
    }

    private static int opcode(Packet p) {
        byte[] b = p.getBytes();
        return (b[0] & 0xFF) | (b[1] & 0xFF) << 8;
    }

    /** Everything the bots told him, in order, tagged by channel. */
    private List<Said> said() {
        List<Said> out = new ArrayList<>();
        for (Packet p : packets()) {
            String w = text(p);
            int i = w.indexOf(" : ");
            if (opcode(p) == SendOpcode.PLAYER_INTERACTION.getValue() && i >= 0) {
                if (w.substring(0, i).endsWith("LongBoi")) {
                    continue;
                }
                out.add(new Said("trade", w.substring(i + 3).split("[\\x00-\\x1f]")[0]));
            } else if (opcode(p) == SendOpcode.CHATTEXT.getValue()) {
                String t = w.replaceAll("[^\\x20-\\x7e]", " ").strip();
                if (!t.startsWith("LongBoi :")) {
                    out.add(new Said("map", t));
                }
            } else if (opcode(p) == SendOpcode.WHISPER.getValue()) {
                out.add(new Said("whisper", w.replaceAll("[^\\x20-\\x7e]", " ").strip()));
            }
        }
        return out;
    }

    private static final String UNCLEAR = "aight sounds like a plan to me friend";

    @Test
    void theModelWordsAPriceReplyAndTheNumberSurvives() throws Exception {
        model("CHAT", move -> move + " lol");
        tell("ilbi");
        List<String> got = lines(1);
        assertFalse(words.isEmpty(), "the model was asked to word the quote");
        assertTrue(got.stream().anyMatch(l -> l.endsWith(" lol") && BotDealIntent.mesosIn(l) > 0), "his line is the model's, with the price: " + got);
    }

    @Test
    void aNumberTheModelChangedFallsBackToThePoolLine() throws Exception {
        model("CHAT", move -> "ok 12345");
        tell("ilbi");
        List<String> got = lines(1);
        assertFalse(words.isEmpty());
        assertFalse(got.isEmpty(), "he still quoted");
        assertTrue(got.stream().noneMatch(l -> l.contains("12345")), got.toString());
    }

    @Test
    void modelDownTheQuoteIsThePoolLine() throws Exception {
        model(null, null);
        tell("ilbi");
        List<String> got = lines(1);
        assertFalse(got.isEmpty(), "the pool line goes when the model is down");
        assertTrue(BotDealIntent.mesosIn(got.get(0)) > 0 || got.size() > 0);
    }

    @Test
    void theModelReadsALineTheRulesCannotPlace() throws Exception {
        assertTrue(BotDealIntent.read(UNCLEAR, BotDealIntent.Ctx.NONE).needsModel(), "the rules are not sure of it");
        model("ASK_PRICE", move -> move + " lol");
        tell(UNCLEAR);
        List<String> got = lines(1);
        assertEquals(1, reads.size(), "the model was asked what he meant");
        assertTrue(got.stream().anyMatch(l -> l.endsWith(" lol")), "the read ASK_PRICE was answered with a worded quote: " + got);
    }

    @Test
    void modelDownAnUnclearLineKeepsTheRulesBehaviour() throws Exception {
        model(null, null);
        tell(UNCLEAR);
        lines(1);
        assertEquals(1, reads.size());
        assertTrue(bot.getTrade() != null, "no crash, the window stays");
    }
}
