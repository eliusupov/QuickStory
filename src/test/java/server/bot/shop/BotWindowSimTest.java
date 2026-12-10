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

/** A player opens a trade with a bot and sells him an item in the window: the bot reads the window from the server, haggles in short lines, puts the mesos in and swaps. */
class BotWindowSimTest {
    private static final int TOWN = 100000000;
    private static final int WHITE = 2340000, STAR = 2070000;
    private static final long OPEN = 4_500_000, LIMIT = 6_000_000;
    private static Executor was;

    private static final class Stub implements BotMarket {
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

    @BeforeAll
    static void init() {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeText.words = false;
        BotTradeChat.words = false;
    }

    @AfterAll
    static void done() {
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
        BotTradeText.words = true;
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

    /** LongBoi's live conversation: selling a white scroll; ok; give; ok\ ends with the mesos in, both confirmed and the swap. */
    @Test
    void longBoisWhiteScroll() {
        open();
        put(WHITE);
        tell("selling white scroll");
        assertTrue(heard("4,500,000"), "a price for the scroll: " + heard());
        tell("ok");
        ticks(1);
        assertEquals(4_500_000, bot.getTrade().getMeso(), "he put the agreed mesos in");
        tell("give");
        tell("ok\\");
        ticks(3);
        assertEquals(4_500_000, bot.getTrade().getMeso(), "never undercut after he agreed");
        assertTrue(bot.getTrade().isLocked(), "he confirmed");
        send(me, BotActs.tradeConfirm());
        assertNull(bot.getTrade());
        assertNull(me.getTrade());
        assertNotNull(bot.getInventory(InventoryType.USE).findById(WHITE), "he got the scroll");
        assertEquals(0, me.getInventory(InventoryType.USE).countById(WHITE));
        assertEquals(5_500_000, bot.getMeso(), "he paid 4.5m");
        noAssistantSpeak();
    }

    @Test
    void itemWithNoWordGetsAPriceAndOkTakesIt() {
        open();
        put(WHITE);
        assertTrue(heard("4,500,000"), "he reacts to the item alone: " + heard());
        tell("k");
        ticks(2);
        assertEquals(4_500_000, bot.getTrade().getMeso(), heard().toString());
    }

    @Test
    void wordFirstThenItem() {
        open();
        tell("selling white scroll");
        put(WHITE);
        assertTrue(heard("4,500,000"), heard().toString());
    }

    @Test
    void wrongItemIsNoticed() {
        open();
        put(STAR);
        tell("selling white scroll");
        assertTrue(heard("not a white scroll"), heard().toString());
        tell("ok");
        ticks(3);
        assertEquals(0, bot.getTrade() == null ? 0 : bot.getTrade().getMeso(), "no mesos for the wrong item");
    }

    @Test
    void trustTradeIsRefused() {
        open();
        tell("u go first i trust u");
        assertTrue(heard("use trade"), heard().toString());
        assertEquals(0, bot.getTrade().getMeso());
    }

    @Test
    void emptyWindowIsAskedWhatHeSells() {
        open();
        BotClock.advance(20_000);
        BotDeal.sweep(BotClock.now());
        assertTrue(heard("wat u selling"), heard().toString());
    }

    @Test
    void walkAwayAfterAMinute() {
        open();
        BotClock.advance(61_000);
        BotDeal.sweep(BotClock.now());
        assertNull(bot.getTrade(), "he left");
    }

    @Test
    void cantAffordSaysSo() {
        bot.gainMeso(-9_000_000, false);
        open();
        put(WHITE);
        assertTrue(heard("cant afford"), heard().toString());
        tell("ok");
        ticks(3);
        assertEquals(0, bot.getTrade() == null ? 0 : bot.getTrade().getMeso());
    }

    /** The server cancels a trade of over 1m mesos for a player under level 15 (LongBoi, lv12): he says so and never locks on it. */
    @Test
    void underLevel15CannotTakeBigMesos() {
        me.setLevel(12);
        open();
        put(WHITE);
        tell("ok");
        ticks(3);
        assertTrue(heard("lv15"), heard().toString());
        assertNull(bot.getTrade());
        assertEquals(10_000_000, bot.getMeso());
    }

    @Test
    void swapAfterHeConfirmedCancels() {
        open();
        put(WHITE);
        tell("ok");
        ticks(3);
        assertTrue(bot.getTrade().isLocked(), "he confirmed on the white scroll");
        put(STAR);
        assertNull(bot.getTrade(), "he cancelled on the change " + heard());
        assertEquals(0, bot.getInventory(InventoryType.USE).countById(WHITE));
        assertEquals(10_000_000, bot.getMeso(), "nothing paid");
    }

    @Test
    void pricesAndAcceptanceWordsParse() {
        assertEquals(4_500_000, BotTradeText.mesosIn("4.5m"));
        assertEquals(4_500_000, BotTradeText.mesosIn("4m5"));
        assertEquals(4_500_000, BotTradeText.mesosIn("4,500k"));
        assertEquals(4_500_000, BotTradeText.mesosIn("4500k"));
        assertEquals(4_500_000, BotTradeText.mesosIn("4.5mil"));
        assertEquals(4_500_000, BotTradeText.mesosIn("4,500,000"));
        assertEquals(500_000, BotTradeText.mesosIn("half mil"));
        assertEquals(450_000, BotTradeText.mesosIn("450k"));
        for (String w : new String[]{"ok", "k", "kk", "ok\\", "deal", "sure", "fine", "ya", "ye", "yes", "alright", "done", "sold", "ty"}) {
            assertEquals(BotTrade.In.ACCEPT, BotTradeText.readKeywords(w), w);
        }
        assertEquals(BotTrade.In.ASK_PRICE, BotTradeText.readKeywords("c/o?"));
        assertEquals(BotTrade.In.ASK_PRICE, BotTradeText.readKeywords("obo"));
        assertTrue(BotTradeText.trust("ill pay after"));
        assertTrue(BotTradeText.trust("you give first"));
    }
}
