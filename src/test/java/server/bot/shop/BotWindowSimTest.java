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

    private static class Stub implements BotMarket {
        public Interest interest(Character bot, Order o) {
            return o.side() == Side.SELL && o.target().fits(WHITE) ? new Interest(Side.BUY, new Item(WHITE, (short) 0, (short) 1), WHITE, 1, OPEN, LIMIT) : null;
        }

        public List<Offer> sells(Character bot) {
            Item it = bot.getInventory(InventoryType.USE).findById(2070006);
            return it == null ? List.of() : List.of(new Offer(it, it.getQuantity(), 60_000_000, 50_000_000));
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
        s.self.lead(null);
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

    /** A price said the way players write it: 4.5m, 58k, or the digits. */
    private boolean heardPrice(long n) {
        String m = n % 1_000_000 == 0 ? n / 1_000_000 + "m" : String.format("%.1fm", n / 1e6), k = n / 1000 + "k";
        return heard().stream().anyMatch(w -> w.contains(m) || w.contains(k) || w.contains(String.valueOf(n)) || w.contains(String.format("%,d", n)));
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
        assertTrue(heardPrice(4_500_000), "a price for the scroll: " + heard());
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
        assertTrue(heardPrice(4_500_000), "he reacts to the item alone: " + heard());
        tell("k");
        ticks(2);
        assertEquals(4_500_000, bot.getTrade().getMeso(), heard().toString());
    }

    @Test
    void wordFirstThenItem() {
        open();
        tell("selling white scroll");
        put(WHITE);
        assertTrue(heardPrice(4_500_000), heard().toString());
    }

    @Test
    void wrongItemIsNoticed() {
        open();
        put(STAR);
        tell("selling white scroll");
        assertTrue(heard("SimBot : "), heard().toString());
        tell("ok");
        ticks(3);
        assertEquals(0, bot.getTrade() == null ? 0 : bot.getTrade().getMeso(), "no mesos for the wrong item");
    }

    @Test
    void trustTradeIsRefused() {
        open();
        tell("u go first i trust u");
        assertTrue(heard("SimBot : "), heard().toString());
        assertEquals(0, bot.getTrade().getMeso());
    }

    @Test
    void emptyWindowIsAskedWhatHeSells() {
        open();
        BotClock.advance(20_000);
        BotDeal.sweep(BotClock.now());
        assertTrue(heard("SimBot : "), heard().toString());
    }

    @Test
    void walkAwayAfterAMinute() {
        open();
        BotClock.advance(76_000);
        BotDeal.sweep(BotClock.now());
        assertNull(bot.getTrade(), "he left");
    }

    @Test
    void cantAffordSaysSo() {
        bot.gainMeso(-9_000_000, false);
        open();
        put(WHITE);
        assertTrue(heardPrice(1_000_000), "he offers what he has: " + heard());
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
        assertTrue(heard("SimBot : "), heard().toString());
        assertTrue(bot.getTrade() == null || bot.getTrade().getMeso() <= 1_000_000, "never over the cap");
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
        ticks(2);
        assertNull(bot.getTrade(), "he cancelled on the change " + heard());
        assertEquals(0, bot.getInventory(InventoryType.USE).countById(WHITE));
        assertEquals(10_000_000, bot.getMeso(), "nothing paid");
    }

    /** An ad with no price: the bot walks over, invites, the haggle runs in the window and the trade completes. */
    @Test
    void anAdWithNoPriceIsAnsweredByWalkingOverAndInviting() {
        BotClock.advance(15 * 60_000L);
        BotOrders.clear();
        BotTradeChat.clear();
        Mockito.when(me.getClient().getChannel()).thenReturn(1);
        me.setPosition(new Point(500, 274));
        me.setName("Seller");
        server.bot.BotHooks.onChat(me, "S> white scroll", server.bot.brain.BotBrain.Chat.MAP, null);
        for (int i = 0; i < 200 && bot.getTrade() == null; i++) {
            BotTradeChat.scan(s.self, bot, BotClock.now());
            ticks(1);
            BotClock.advance(1000);
        }
        assertNotNull(bot.getTrade(), "he walked over and invited");
        send(me, BotActs.tradeAccept());
        put(WHITE);
        assertTrue(heard("white scroll") || heard("000"), "he answered in the window: " + heard());
        tell("5m");
        ticks(2);
        tell("ok");
        ticks(3);
        assertTrue(bot.getTrade().getMeso() > 0 && bot.getTrade().getMeso() <= LIMIT, "he put mesos in: " + bot.getTrade().getMeso());
        long paid = bot.getTrade().getMeso();
        tell("ok");
        ticks(3);
        assertTrue(bot.getTrade().isLocked(), "he confirmed");
        send(me, BotActs.tradeConfirm());
        assertNull(bot.getTrade());
        assertNull(me.getTrade());
        assertNotNull(bot.getInventory(InventoryType.USE).findById(WHITE), "he got the scroll");
        assertEquals(10_000_000 - paid, bot.getMeso(), "he paid what he put in");
    }

    /** The owner's exchange: bot 300k, player 900k then 900k final twice. One clean final, then out, never a loop. */
    @Test
    void aRepeatedFinalPriceEndsTheHaggle() {
        BotMarket.impl.set(new Stub() {
            public BotTrade.Band price(Character b, Item item, Side side) {
                return new BotTrade.Band(300_000, 600_000);
            }

            public Interest interest(Character b, Order o) {
                return new Interest(Side.BUY, new Item(WHITE, (short) 0, (short) 1), WHITE, 1, 300_000, 600_000);
            }
        });
        open();
        put(WHITE);
        tell("900k");
        ticks(1);
        tell("900k final");
        ticks(1);
        tell("900k");
        ticks(1);
        assertEquals(1, heard().stream().filter(w -> w.contains("SimBot : ") && w.contains("600k")).count(), "the final said once: " + heard());
        assertEquals(10_000_000, bot.getMeso());
    }

    @SuppressWarnings("unchecked")
    private void advertising(boolean sell, int id, long price) throws Exception {
        Class<?> hangout = Class.forName("server.bot.life.BotHangout");
        Class<?> ad = Class.forName("server.bot.life.BotHangout$Ad");
        var make = ad.getDeclaredConstructors()[0];
        make.setAccessible(true);
        var last = hangout.getDeclaredField("LAST");
        last.setAccessible(true);
        ((java.util.Map<Integer, Object[]>) last.get(null)).put(bot.getId(), new Object[]{make.newInstance("B> white scroll", sell, id, 1, price, false), BotClock.now() + 600_000});
    }

    /** An advertising bot: "trade me" and "ill buy that" in map chat get an invite, the window opens with his deal, and every line stays in the channel it came in on. */
    @Test
    void anAdvertisingBotInvitesOnMapChatAndDealsInTheWindow() throws Exception {
        advertising(false, WHITE, OPEN);
        me.setName("Seller");
        assertTrue(server.bot.shop.BotTradeChat.heard(s.self, me, "ill buy that", server.bot.brain.BotBrain.Chat.MAP, false, java.util.List.of()));
        assertNotNull(bot.getTrade(), "an invite, not a pm");
        assertFalse(heard("pm me") || heard("whisper"), heard().toString());
        send(me, BotActs.tradeAccept());
        ticks(2);
        assertTrue(heard("white scroll"), "he says what he advertised: " + heard());
        put(WHITE);
        assertTrue(heardPrice(4_500_000), "he bids for what he advertised: " + heard());
        tell("ok");
        ticks(2);
        assertEquals(4_500_000, bot.getTrade().getMeso());
        tell("ok");
        ticks(3);
        send(me, BotActs.tradeConfirm());
        assertNull(bot.getTrade());
        assertEquals(5_500_000, bot.getMeso());
    }

    @Test
    void aMapChatOrderIsAnsweredInMapChatAddressedByName() {
        me.setName("Seller");
        server.bot.BotHooks.onChat(me, bot.getName() + " wts ws", server.bot.brain.BotBrain.Chat.MAP, null);
        assertTrue(heard("Seller "), "addressed by name in map chat: " + heard());
        assertFalse(heard().stream().anyMatch(w -> w.contains("Seller") && w.contains("Qz")), "no whisper");
    }

    @Test
    void theBotsOwnAdsSayTradeMeMostlyAndPmSometimes() throws Exception {
        var trade = Class.forName("server.bot.life.BotSpam").getDeclaredMethod("trade", java.util.List.class, boolean.class, int.class, java.util.Random.class, String.class);
        trade.setAccessible(true);
        var ad = Class.forName("server.bot.life.BotHangout$Ad").getDeclaredConstructors()[0];
        ad.setAccessible(true);
        var ads = java.util.List.of(ad.newInstance("S> white scroll 4m", true, WHITE, 1, 4_000_000L, false));
        java.util.Random rng = new java.util.Random(7);
        int pm = 0, trades = 0, room = 0;
        for (int i = 0; i < 400; i++) {
            String t = (String) trade.invoke(null, ads, true, 1, rng, "@ room 3 ch1");
            pm += t.contains("pm") ? 1 : 0;
            trades += t.contains("trade") ? 1 : 0;
            room += t.contains("@ room 3 ch1") ? 1 : 0;
        }
        assertTrue(trades + room > 3 * pm, "pm " + pm + " trade " + trades + " room " + room);
        assertTrue(pm > 0 && room > 0);
    }

    /** The bot sells: "show" puts the item in the window and states the price once; a repeated "show" never repeats a line; the mesos go in, he confirms, the swap completes. */
    @Test
    void sellerPutsTheItemInAndNeverRepeatsALine() {
        int ilbi = 2070006;
        bot.getInventory(InventoryType.USE).addItem(new Item(ilbi, (short) 0, (short) 200));
        me.gainMeso(60_000_000, false);
        open();
        tell("show ilbi");
        assertEquals(1, bot.getTrade().getItems().size(), "he put it in right away: " + heard());
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            int before = heard().size();
            tell("show");
            lines.addAll(heard().subList(before, heard().size()).stream().filter(w -> w.contains("SimBot : ")).toList());
        }
        assertEquals(lines.size(), lines.stream().distinct().count(), "a repeated show never repeats a line: " + lines);
        assertEquals(1, bot.getTrade().getItems().size(), "still one item in the window");
        assertTrue(heard().stream().noneMatch(w -> w.contains("MESOS FOR IT")), "no shouting in the window");
        tell("ok");
        ticks(2);
        send(me, BotActs.tradeMeso(60_000_000));
        ticks(3);
        assertTrue(bot.getTrade().isLocked(), "he confirmed on the mesos: " + heard());
        send(me, BotActs.tradeConfirm());
        assertNull(bot.getTrade());
        assertEquals(200, me.getInventory(InventoryType.USE).countById(ilbi), "he got the stars");
        assertTrue(bot.getMeso() > 10_000_000);
    }

    @Test
    void sellerWhoSoldItSaysSoAndLeaves() {
        int ilbi = 2070006;
        bot.getInventory(InventoryType.USE).addItem(new Item(ilbi, (short) 0, (short) 200));
        open();
        Item held = bot.getInventory(InventoryType.USE).findById(ilbi);
        client.inventory.manipulator.InventoryManipulator.removeFromSlot(bot.getClient(), InventoryType.USE, held.getPosition(), held.getQuantity(), false);
        tell("show ilbi");
        assertTrue(heard("SimBot : "), heard().toString());
    }

    /** The live failure: "deal" said and no mesos in the window. The mesos go in the moment he agrees (no waiting for a tick), and he confirms once the item is right. */
    @Test
    void buyerPlacesTheAgreedMesosAtOnceAndConfirms() {
        open();
        put(WHITE);
        tell("ok");
        assertEquals(4_500_000, bot.getTrade().getMeso(), "mesos in right after the deal: " + heard());
        ticks(2);
        assertTrue(bot.getTrade().isLocked(), "he confirmed, the item is right");
        assertFalse(heard("mesos") && heard("Accept"), "2005 phrasing, not 'Accept N mesos'");
    }

    @Test
    void pricesAndAcceptanceWordsParse() {
        assertEquals(4_500_000, BotDealIntent.mesosIn("4.5m"));
        assertEquals(4_500_000, BotDealIntent.mesosIn("4m5"));
        assertEquals(4_500_000, BotDealIntent.mesosIn("4,500k"));
        assertEquals(4_500_000, BotDealIntent.mesosIn("4500k"));
        assertEquals(4_500_000, BotDealIntent.mesosIn("4.5mil"));
        assertEquals(4_500_000, BotDealIntent.mesosIn("4,500,000"));
        assertEquals(450_000, BotDealIntent.mesosIn("450k"));
        var ctx = new BotDealIntent.Ctx(BotDealFsm.Phase.HAGGLE, BotDealFsm.Role.BUYER, new BotDealFsm.Standing(true, 4_500_000, false), 0, 0, "SimBot");
        for (String w : new String[]{"ok", "k", "kk", "deal", "sure", "fine", "ya", "yes", "alright", "done", "sold"}) {
            assertEquals(BotDealFsm.Intent.ACCEPT, BotDealIntent.read(w, ctx).intent(), w);
        }
    }
}
