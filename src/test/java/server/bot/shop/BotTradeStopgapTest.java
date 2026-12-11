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
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Live failures: a named item not in the window is a bid; a same-map want opens a trade, never a whisper; another variant than the wanted one is judged by value. */
class BotTradeStopgapTest {
    private static final int TOWN = 100000000;
    private static final int WHITE = 2340000, STAR = 2070000;
    private static final long OPEN = 4_500_000, LIMIT = 6_000_000;
    private static Executor was;

    private static final int SHOE_10 = 2040758, SHOE_60 = 2040759, SHOE_30 = 2040760, GLOVE = 1082002;

    /** Wants the 60% shoe scroll and the 30% one, the gloves; nothing else is in his plan. */
    private static class Stub implements BotMarket {
        public Interest interest(Character bot, Order o) {
            if (o.side() != Side.SELL) {
                return null;
            }
            if (o.target().fits(SHOE_60)) {
                return new Interest(Side.BUY, new Item(SHOE_60, (short) 0, (short) 1), SHOE_60, 1, 1_100_000, 1_300_000);
            }
            if (o.target().fits(SHOE_30)) {
                return new Interest(Side.BUY, new Item(SHOE_30, (short) 0, (short) 1), SHOE_30, 1, 2_500_000, 2_800_000);
            }
            return o.target().fits(GLOVE) ? new Interest(Side.BUY, new Item(GLOVE, (short) 0, (short) 1), GLOVE, 1, 50_000, 80_000) : null;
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

    /** Every price the market data gives is the ledger's: 1m for any item, fully trusted. */
    private static BotWorth.Data ledgerOf(long price) {
        return (BotWorth.Data) java.lang.reflect.Proxy.newProxyInstance(BotWorth.Data.class.getClassLoader(), new Class<?>[]{BotWorth.Data.class}, (p, m, a) -> switch (m.getName()) {
            case "npcSell" -> 100L;
            case "ledger" -> price;
            case "confidence" -> 1.0;
            case "base" -> java.util.Map.of();
            case "scrolls" -> List.of();
            case "substitute" -> null;
            default -> -1L;
        });
    }

    private BotSim s;
    private Character bot, me;
    private int slot = 1;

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
    void setUp() throws Exception {
        BotMarket.impl.set(new Stub());
        BotDeal.clear();
        s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        me = s.player(2, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        me.setLevel(30);
        me.getInventory(InventoryType.USE).addItem(new Item(WHITE, (short) 0, (short) 1));
        me.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
    }

    @AfterEach
    void tearDown() throws Exception {
        if (me.getTrade() != null) {
            send(me.getClient().getPlayer(), BotActs.miniRoomExit());
        }
        BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
        s.close();
        BotMarket.impl.set(BotMarket.BASIC);
        BotDeal.clear();
    }

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private void open() {
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        assertNotNull(bot.getTrade());
        assertTrue(bot.getTrade().isFullTrade());
    }

    private void put(int id) {
        Item it = me.getInventory(InventoryType.USE).findById(id);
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

    private List<String> heard() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().map(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1)).toList();
    }

    private boolean heard(String part) {
        return heard().stream().anyMatch(w -> w.contains(part));
    }

    private void noAssistantSpeak() {
        for (String w : heard()) {
            if (w.contains("SimBot : ")) {
                assertFalse(w.contains("Hey there") || w.contains("how's it") || w.contains("How's"), w);
            }
        }
    }

    /** (a) "offer for shoe attack scrll" with nothing in the window: a bid on the named scroll, a price per variant when they differ, never "nothing for you". */
    @Test
    void aNamedItemNotInTheWindowIsABid() {
        open();
        tell("offer for shoe attack scrll");
        assertFalse(heard("nothing for"), heard().toString());
        assertTrue(heard("1.1m") && heard("2.5m") && heard().stream().filter(w -> w.contains("SimBot : ")).count() >= 3, "a price per variant: " + heard());
        tell("offer for shoe attack scroll 60%");
        assertTrue(heard("1.1m"), "the 60% alone is quoted: " + heard());
    }

    /** (b) An ad on his own map: he invites and talks in the window, no whisper first. */
    @Test
    void aSameMapAdIsAnsweredWithAnInviteNotAWhisper() {
        BotClock.advance(15 * 60_000L);
        BotOrders.clear();
        BotTradeChat.clear();
        Mockito.when(me.getClient().getChannel()).thenReturn(1);
        me.setName("Seller");
        server.bot.BotHooks.onChat(me, "S> work gloves 100k", server.bot.brain.BotBrain.Chat.MAP, null);
        for (int i = 0; i < 200 && bot.getTrade() == null; i++) {
            BotTradeChat.scan(s.self, bot, BotClock.now());
            ticks(1);
            BotClock.advance(1000);
        }
        assertNotNull(bot.getTrade(), "he invited");
        assertFalse(heard("which ones") || heard("ping me"), "no whisper: " + heard());
        send(me, BotActs.tradeAccept());
        tell("ok");
        assertTrue(heard("work gloves") || heard("55k"), "he talks in the window: " + heard());
    }

    /** (c) He agreed to buy the 60%; the player puts in the other one: priced by its value, not "thats not it". */
    @Test
    void anotherVariantIsJudgedByValue() {
        BotWorth.data = ledgerOf(1_000_000);
        try {
            me.getInventory(InventoryType.USE).addItem(new Item(SHOE_10, (short) 0, (short) 1));
            BotDeal.meet(bot, me, new BotDeal.Terms(Side.BUY, SHOE_60, 1, 1_000_000));
            send(me, BotActs.tradeAccept());
            put(SHOE_10);
            ticks(3);
            assertFalse(heard("thats not it"), heard().toString());
            assertTrue(bot.getTrade().getMeso() > 0 && bot.getTrade().getMeso() <= 1_000_000, "he priced it at its value: " + bot.getTrade().getMeso() + " " + heard());
        } finally {
            BotWorth.data = BotWorth.REAL;
        }
    }

    /** The value judge prices a substitute (Subi for Ilbi, the 10% scroll for the 60%) from the ledger, inside what he can spend, never from a per-item list. */
    @Test
    void anOfferedSubstituteIsPricedFromTheLedgerWithinTheBudget() {
        BotWorth.data = ledgerOf(1_000_000);
        try {
            for (int id : new int[]{STAR, SHOE_10}) {
                BotMarket.Interest in = BotPlan.offered(bot, new Item(id, (short) 0, (short) 1), 1);
                assertNotNull(in, "priced: " + id);
                assertTrue(in.limit() > 0 && in.limit() <= BotPlan.of(bot).spendable() && in.open() <= in.limit(), id + " " + in);
            }
        } finally {
            BotWorth.data = BotWorth.REAL;
        }
    }
}
