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
import org.mockito.Mockito;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.brain.BotVoice;
import server.bot.shop.BotDealFsm.Act;
import server.bot.shop.BotDealFsm.ActType;
import server.bot.shop.BotDealFsm.Origin;
import server.bot.shop.BotDealFsm.SayKey;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T2: one inbound line, at most one bot line, worded from the thread (fake model, never the paid API); a timer never talks over an unanswered player. */
class BotOneVoiceSimTest {
    private static final int TOWN = 100000000;
    private static final int WHITE = 2340000;
    private static final long OPEN = 4_500_000, LIMIT = 6_000_000;
    private static Executor was;
    private static Object realBackend;

    private static class Stub implements BotMarket {
        public Interest interest(Character bot, Order o) {
            return o.side() == Side.SELL && o.target().fits(WHITE) ? new Interest(Side.BUY, new Item(WHITE, (short) 0, (short) 1), WHITE, 1, OPEN, LIMIT) : null;
        }

        public List<Offer> sells(Character bot) {
            return List.of();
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

    private BotSim s;
    private Character bot, me;
    private int slot = 1;
    private final List<String> systems = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void init() throws Exception {
        BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = false;
        java.lang.reflect.Field f = server.bot.brain.BotBrainLlm.class.getDeclaredField("backend");
        f.setAccessible(true);
        realBackend = f.get(null);
    }

    @AfterAll
    static void done() throws Exception {
        BotVoice.live = true;
        BotDeal.run = was;
        BotTradeChat.words = true;
        BotTradeText.words = true;
        backend(realBackend);
    }

    /** answer: what the fake model says to a wording call (null = down); the chat JSON for the brain's own calls. */
    private void model(java.util.function.Function<String, String> answer, String chatJson) throws Exception {
        Class<?> type = Class.forName("server.bot.brain.BotBrainLlm$Backend");
        backend(java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            String sys = (String) a[0], user = (String) a[1];
            systems.add(sys);
            if (!user.startsWith("Player said")) {
                if (chatJson == null) {
                    throw new java.io.IOException("model down");
                }
                return chatJson;
            }
            String r = answer == null ? null : answer.apply(user);
            if (r == null) {
                throw new java.io.IOException("model down");
            }
            return r;
        }));
    }

    private static void backend(Object b) throws Exception {
        java.lang.reflect.Field f = server.bot.brain.BotBrainLlm.class.getDeclaredField("backend");
        f.setAccessible(true);
        f.set(null, b);
    }

    @BeforeEach
    void setUp() throws Exception {
        BotMarket.impl.set(new Stub());
        BotDeal.clear();
        BotThread.clear();
        BotTradeText.words = false;
        systems.clear();
        s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        me = s.player(2, new Point(20, 274));
        me.setName("TheTaco");
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        me.setLevel(30);
        me.getInventory(InventoryType.USE).addItem(new Item(WHITE, (short) 0, (short) 2));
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
        BotThread.clear();
        BotTradeText.words = false;
        backend(realBackend);
    }

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private void open() {
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        assertNotNull(bot.getTrade());
    }

    private void put() {
        Item it = me.getInventory(InventoryType.USE).findById(WHITE);
        send(me, BotActs.tradeItem(InventoryType.USE, it.getPosition(), (short) 1, slot++));
    }

    private void tell(String text) {
        send(me, BotActs.tradeChat(text));
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) {
            BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
            BotClock.advance(BotDeal.STEP_MS);
        }
    }

    /** Every line the bot sent him so far, in any channel. */
    private List<String> heard() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        List<String> out = new ArrayList<>();
        for (Packet p : got.getAllValues()) {
            String t = new String(p.getBytes(), StandardCharsets.ISO_8859_1).replaceAll("[^\\x20-\\x7e]", " ").replaceAll("\\s+", " ").strip();
            int i = t.indexOf("SimBot");
            if (i >= 0) {
                out.add(t.substring(i));
            }
        }
        return out;
    }

    private boolean heardPrice(long n) {
        String m = n % 1_000_000 == 0 ? n / 1_000_000 + "m" : String.format("%.1fm", n / 1e6), k = n / 1000 + "k";
        return heard().stream().anyMatch(w -> w.contains(m) || w.contains(k) || w.contains(String.valueOf(n)) || w.contains(String.format("%,d", n)));
    }

    private static void waitFor(BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 100 && !ok.getAsBoolean(); i++) {
            Thread.sleep(30);
        }
    }

    /** How many lines the bot sent while `run` ran (the model's wording is async: wait for it to settle). */
    private int lines(Runnable run) throws Exception {
        int before = heard().size();
        run.run();
        Thread.sleep(150);
        return heard().size() - before;
    }

    @Test
    void theTacoWindowEveryLineOfHisGetsAtMostOneAnswer() throws Exception {
        BotTradeText.words = true;
        model(u -> u.contains("Your move") ? "4.5m for it" : null, null);
        open();
        assertTrue(lines(this::put) <= 1, "first stack");
        assertTrue(lines(this::put) <= 1, "the second stack of the same item");
        assertTrue(lines(() -> tell("120k")) <= 1);
        assertTrue(lines(() -> tell("ok")) <= 1);
        assertTrue(lines(() -> tell("ok")) <= 1);
        assertTrue(lines(() -> tell("where is the money")) <= 1);
    }

    @Test
    void anAcceptAndABlockerOfOneStepAreOneLineWithBoth() {
        Act accept = Act.say(SayKey.ACCEPT, BotTalk.Chan.TRADE, Map.of("n", 114_215L));
        Act over = Act.say(SayKey.OVERPUT, BotTalk.Chan.TRADE, Map.of("n", 2));
        Act put = Act.of(ActType.PUT_MESOS);
        List<Act> one = BotReply.merge(List.of(accept, put, over));
        assertEquals(2, one.size(), "the put stays, the two lines become one");
        Act say = one.stream().filter(a -> a.type() == ActType.SAY).findFirst().orElseThrow();
        assertEquals(SayKey.OVERPUT, say.key(), "the blocker leads");
        assertEquals(SayKey.ACCEPT, say.vars().get("alsoKey"), "the decision rides along");
        assertEquals(1, BotReply.merge(List.of(accept)).stream().filter(a -> a.type() == ActType.SAY).count());
    }

    @Test
    void aChangedNumberFromTheModelSendsThePoolLineAndADownModelSendsTheSame() throws Exception {
        BotTradeText.words = true;
        model(u -> "7m ok", null);
        open();
        put();
        waitFor(() -> heardPrice(OPEN));
        assertTrue(heardPrice(OPEN), "the pool's own number: " + heard());
        assertFalse(heard().stream().anyMatch(w -> w.contains("7m")), "the model's number never goes out: " + heard());
        BotDeal.clear();
        model(u -> null, null);
        send(me, BotActs.miniRoomExit());
        int n = heard().size();
        open();
        put();
        waitFor(() -> heard().stream().filter(w -> w.contains("4.5m")).count() > 1);
        List<String> now = heard();
        assertTrue(now.subList(Math.min(n, now.size()), now.size()).stream().anyMatch(w -> w.contains("4.5m") || w.contains("4500k") || w.contains("4,500,000")), "model down: the same move from the pool: " + heard());
    }

    @Test
    void theWordingPromptHasWhoWhereTheDealAndTheLastLinesAndNeverTheLimit() throws Exception {
        BotTradeText.words = true;
        model(u -> "4.5m for it", null);
        open();
        put();
        tell("ill take 4.4m");
        Thread.sleep(200);
        BotThread th = BotThread.live(bot.getId(), me.getId());
        assertNotNull(th, "the deal is in a thread");
        String all = String.join("\n", systems);
        String ctx = systems.stream().filter(x -> x.contains("DEAL:")).reduce((a, b) -> b).orElse("");
        assertTrue(ctx.contains(bot.getMap().getMapName()) && ctx.contains("ch 1") && ctx.contains(bot.getJob().name()) && ctx.contains("lv " + bot.getLevel()), ctx);
        assertTrue(ctx.contains("DEAL:") && ctx.contains("SAID:") && ctx.contains("him:"), ctx);
        assertFalse(java.util.regex.Pattern.compile("(?<![\\d.,])(6000000|6m|6,000,000)\\b").matcher(all).find(), "the limit is never in a prompt: " + all);
    }

    @Test
    void anIdlePingIsNotSentWhileHisLastLineIsUnanswered() throws Exception {
        BotTradeText.words = false;
        assertTrue(BotDeal.open(bot, me, null, BotTalk.Chan.WHISPER, Origin.WHISPER));
        BotThread.said(bot, me, BotTalk.Chan.WHISPER, false, "i have a shop open there");
        assertTrue(BotReply.held(bot, me, SayKey.IDLE_PING), "he spoke last: no ping");
        assertTrue(BotReply.held(bot, me, SayKey.STILL_WANT));
        assertFalse(BotReply.held(bot, me, SayKey.ACCEPT), "a reply is never held");
        BotThread.said(bot, me, BotTalk.Chan.WHISPER, true, "ok one sec");
        assertFalse(BotReply.held(bot, me, SayKey.IDLE_PING), "answered: the clock may speak again");
        int n = heard().size();
        BotThread.said(bot, me, BotTalk.Chan.WHISPER, false, "fm 1 ch 1");
        for (int i = 0; i < 60; i++) {
            BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
            BotClock.advance(2_000);
        }
        assertEquals(0, heard().size() - n, "two minutes of ticks, no ping over his unanswered line: " + heard());
    }

    @Test
    void aLineTheDealHasNoMoveForGoesToTheBrainOnceAndThePriceAskedOnTheMapWithNoSessionIsAQuote() throws Exception {
        BotTradeText.words = false;
        // a session with him; "come buy it at my shop" has no move in the machine: one brain answer
        assertTrue(BotDeal.open(bot, me, null, BotTalk.Chan.WHISPER, Origin.WHISPER));
        String say = "{\"tool\":\"say\",\"args\":{},\"say\":\"on my way soon\"}";
        model(null, say);
        int n = heard().size();
        BotHooks.onChat(me, "come buy it at my shop fm1 ch1", BotBrain.Chat.WHISPER, bot);
        waitFor(() -> heard().size() > n);
        Thread.sleep(150);
        assertEquals(1, heard().size() - n, "one answer: " + heard());
        assertTrue(heard().get(heard().size() - 1).contains("on my way soon"), heard().toString());
        // no session: the model picks quote
        BotDeal.clear();
        BotThread.clear();
        model(null, "{\"tool\":\"quote\",\"args\":{\"item\":\"white scroll\"},\"say\":\"\"}");
        int m = heard().size();
        BotHooks.onChat(me, "whats the price of white scroll", BotBrain.Chat.WHISPER, bot);
        waitFor(() -> heard().size() > m);
        Thread.sleep(150);
        List<String> got = heard().subList(m, heard().size());
        assertFalse(got.isEmpty(), "he answered");
        assertFalse(got.stream().anyMatch(w -> w.contains("what do u mean")), "a quote, not a shrug: " + got);
    }

    @Test
    void aFreeChatPriceThatIsNotTheThreadsIsReplacedByTheThreadsNumber() {
        BotThread.Topic t = BotThread.topic(bot.getId(), me.getId(), WHITE, 1, null, BotThread.Side.BUY);
        BotThread.offered(t, 4_000_000, BotTalk.Chan.SHOP, false);
        t.hisAsk = 5_000_000;
        assertEquals("ok 4m", BotReply.vet(bot, me, "ok 4m"));
        assertEquals("my offer is 4m", BotReply.vet(bot, me, "ill do 3.5m"));
        assertEquals("im lv 120 lol", BotReply.vet(bot, me, "im lv 120 lol"));
    }
}
