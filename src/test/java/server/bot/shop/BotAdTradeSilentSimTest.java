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
