package server.bot.shop;

import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.bot.BotSim;

import client.Character;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.OutPacket;
import net.packet.Packet;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.Trade;

import java.util.List;
import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Trades with a bot in Henesys (a town: safe where he stands), all through the real handler: the haggle as before, and deals with terms both ways. */
class BotDealTest {
    private static final int TOWN = 100000000;
    private static final int STAR = 2070000;
    private static final int RED_POTION = 2000000;
    private static Executor was;

    @BeforeAll
    static void init() {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
    }

    @BeforeEach
    void clean() {
        BotDeal.clear();
    }

    @AfterAll
    static void done() {
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
    }

    private static void send(Character from, OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private static long botLines(Client player, String bot) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(player, Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().filter(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1).contains(bot)).count();
    }

    private static Character me(BotSim s) throws Exception {
        Character me = s.player(2, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        me.setLevel(50);
        return me;
    }

    /** The bot ticks: one window step each, a step's time apart. */
    private static void ticks(Bot b, int n) {
        for (int i = 0; i < n; i++) {
            BotDeal.owns(b, b.bot().getMap(), b.bot().getPosition(), BotClock.now());
            BotClock.advance(BotDeal.STEP_MS);
        }
    }

    private static BotSim town() throws Exception {
        return new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
    }

    @Test
    void invitePriceDealAndSwap() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot;
            Character me = me(s);
            Client mine = me.getClient();
            me.gainMeso(1_000_000, false);
            bot.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
            String name = server.ItemInformationProvider.getInstance().getName(STAR);
            int botMeso = bot.getMeso();
            long ask = BotMarket.impl.get().sells(bot).get(0).ask();

            send(me, BotActs.tradeCreate());
            send(me, BotActs.tradeInvite(bot.getId()));
            assertNotNull(bot.getTrade());
            assertTrue(bot.getTrade().isFullTrade(), "in town the bot accepts the invite at once");
            long before = botLines(mine, "SimBot : ");
            send(me, BotActs.tradeChat("how much for " + name));
            assertTrue(botLines(mine, "SimBot : ") > before, "he answers in trade chat");

            send(me, BotActs.tradeChat("i offer " + ask));
            assertEquals(1, bot.getTrade().getItems().size(), "the item is in his window");
            send(me, BotActs.tradeMeso((int) ask));
            send(me, BotActs.tradeConfirm());
            ticks(s.self, 3);

            assertNull(bot.getTrade());
            assertNull(me.getTrade());
            assertNotNull(me.getInventory(InventoryType.USE).findById(STAR), "the player got the item");
            assertNull(bot.getInventory(InventoryType.USE).findById(STAR));
            assertTrue(bot.getMeso() > botMeso, "the bot got the mesos");
            assertFalse(BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now()), "the deal is over, his tick is his again");
        }
    }

    @Test
    void buysFromPlayer() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = me(s);
            bot.gainMeso(1_000_000, false);
            me.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
            int botMeso = bot.getMeso(), myMeso = me.getMeso();
            long price = 500_000;

            BotDeal.meet(bot, me, new BotDeal.Terms(BotOrders.Side.BUY, STAR, 1, price));
            assertNotNull(me.getTrade(), "he invited me");
            send(me, BotActs.tradeAccept());
            assertTrue(bot.getTrade().isFullTrade());
            ticks(s.self, 2);
            assertEquals(0, bot.getTrade().getMeso(), "no mesos before the item");

            Item star = me.getInventory(InventoryType.USE).findById(STAR);
            send(me, BotActs.tradeItem(InventoryType.USE, star.getPosition(), (short) 1, 1));
            ticks(s.self, 3);
            assertEquals(price, bot.getTrade().getMeso(), "the agreed price, once the item checked out");
            send(me, BotActs.tradeConfirm());

            assertNull(bot.getTrade());
            assertNotNull(bot.getInventory(InventoryType.USE).findById(STAR), "he got the item");
            assertEquals(botMeso - price, bot.getMeso());
            assertEquals(myMeso + price - Trade.getFee(price), me.getMeso(), "the fee comes off what I get");
            ticks(s.self, 1);
            assertFalse(BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now()));
        }
    }

    @Test
    void aMesoGiftGoesThroughTheWindowAndCompletesOnHisConfirm() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = me(s);
            bot.gainMeso(1_000_000, false);
            int botMeso = bot.getMeso(), myMeso = me.getMeso();

            BotDeal.Result open = BotDeal.openTrade(bot, me, server.bot.BotTalk.Chan.MAP);
            assertTrue(open.ok(), open.toString());
            assertFalse(BotDeal.giveMesos(bot, me, 5_000).ok(), "no window yet");
            send(me, BotActs.tradeAccept());
            ticks(s.self, 2);
            assertTrue(BotDeal.giveMesos(bot, me, 5_000).ok());
            assertEquals(5_000, bot.getTrade().getMeso());
            assertFalse(BotDeal.giveMesos(bot, me, 5_000).ok(), "once");
            send(me, BotActs.tradeConfirm());
            ticks(s.self, 2);

            assertNull(bot.getTrade());
            assertEquals(botMeso - 5_000, bot.getMeso());
            assertEquals(myMeso + 5_000 - Trade.getFee(5_000), me.getMeso());
        }
    }

    @Test
    void wrongItemNoMesos() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = me(s);
            bot.gainMeso(1_000_000, false);
            me.getInventory(InventoryType.USE).addItem(new Item(RED_POTION, (short) 0, (short) 1));
            int botMeso = bot.getMeso();

            BotDeal.meet(bot, me, new BotDeal.Terms(BotOrders.Side.BUY, STAR, 1, 500_000));
            send(me, BotActs.tradeAccept());
            Item pot = me.getInventory(InventoryType.USE).findById(RED_POTION);
            send(me, BotActs.tradeItem(InventoryType.USE, pot.getPosition(), (short) 1, 1));
            ticks(s.self, 3);
            assertNotNull(bot.getTrade());
            assertEquals(0, bot.getTrade().getMeso(), "a wrong item gets no mesos");
            ticks(s.self, (int) (BotDeal.WRONG_MS / BotDeal.STEP_MS) + 2);
            assertNull(bot.getTrade(), "he left the window");
            assertEquals(botMeso, bot.getMeso());
            assertNotNull(me.getInventory(InventoryType.USE).findById(RED_POTION), "I keep my item");
            assertNull(bot.getInventory(InventoryType.USE).findById(RED_POTION));
        }
    }

    @Test
    void fullBagDeclines() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = me(s);
            bot.gainMeso(1_000_000, false);
            while (!bot.getInventory(InventoryType.USE).isFull()) {
                bot.getInventory(InventoryType.USE).addItem(new Item(RED_POTION, (short) 0, (short) 1));
            }
            me.getBuddylist().put(new client.BuddylistEntry(bot.getName(), "g", bot.getId(), 1, true)); // a bot whispers first only to a buddy
            long before = botLines(me.getClient(), "SimBot");
            BotDeal.meet(bot, me, new BotDeal.Terms(BotOrders.Side.BUY, STAR, 1, 500_000));
            assertNull(me.getTrade(), "no invite with a full bag");
            assertNull(bot.getTrade());
            assertTrue(botLines(me.getClient(), "SimBot") > before, "he says why");
            assertFalse(BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now()));
        }
    }

    @Test
    void partnerLeaves() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = me(s);
            me.gainMeso(1_000_000, false);
            bot.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
            int botMeso = bot.getMeso();

            BotDeal.meet(bot, me, new BotDeal.Terms(BotOrders.Side.SELL, STAR, 1, 300_000));
            send(me, BotActs.tradeAccept());
            ticks(s.self, 1);
            assertEquals(1, bot.getTrade().getItems().size(), "his item is in");
            send(me, BotActs.miniRoomExit());
            ticks(s.self, 1);

            assertNull(bot.getTrade());
            assertNotNull(bot.getInventory(InventoryType.USE).findById(STAR), "the item came back");
            assertEquals(botMeso, bot.getMeso());
            assertFalse(BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now()), "deal over");
            BotDeal.offer(bot, me);
            assertNull(me.getTrade(), "no re-invite after a failed deal");
        }
    }

    @Test
    void aHitInTheWindowExitsAndReinvitesOnce() throws Exception {
        try (BotSim s = town()) {
            s.kit(4000, 1500, 10, 10);
            Character bot = s.bot, me = me(s);
            send(me, BotActs.tradeCreate());
            send(me, BotActs.tradeInvite(bot.getId()));
            assertTrue(bot.getTrade().isFullTrade());
            ticks(s.self, 1);
            s.self.hurt.invincibleUntil = BotClock.now() + 1500;
            BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
            assertNull(me.getTrade(), "hit: he left the window");
            ticks(s.self, 1);
            assertNotNull(me.getTrade(), "safe again, he invites me");
            send(me, BotActs.tradeAccept());
            assertTrue(bot.getTrade().isFullTrade());
            ticks(s.self, 1);
            s.self.hurt.invincibleUntil = BotClock.now() + 1500;
            ticks(s.self, 2);
            assertNull(bot.getTrade());
            assertNull(me.getTrade(), "the second hit ends it, no third invite");
        }
    }

    @Test
    void freeAgainOnceHeClosesAnUnagreedWindowAndNoInviteWithNothingToOffer() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = me(s);
            BotDeal.offer(bot, me);
            assertNull(me.getTrade(), "nothing to sell him: no invite");
            assertTrue(BotDeal.free(bot));
            send(me, BotActs.tradeCreate());
            send(me, BotActs.tradeInvite(bot.getId()));
            assertTrue(bot.getTrade().isFullTrade());
            assertFalse(BotDeal.free(bot), "window open");
            send(me, BotActs.miniRoomExit());
            assertNull(bot.getTrade());
            assertTrue(BotDeal.free(bot), "cancelled with nothing agreed: no lingering session");
        }
    }

    @Test
    void notFreeWhenLowWithNoPotionsDeadOrInPq() throws Exception {
        try (BotSim s = town()) {
            s.kit(4000, 1500, 0, 0);
            Character bot = s.bot;
            assertTrue(BotDeal.free(bot));
            bot.updateHpMp(1, bot.getMp());
            assertFalse(BotDeal.free(bot), "low HP, no potions");
            bot.getInventory(InventoryType.USE).addItem(new Item(2000002, (short) 0, (short) 10));
            assertTrue(BotDeal.free(bot), "low HP with potions is fine");
            bot.updateHpMp(0, bot.getMp());
            assertFalse(BotDeal.free(bot), "dead");
            bot.updateHpMp(bot.getCurrentMaxHp(), bot.getMp());
            bot.setEventInstance(Mockito.mock(scripting.event.EventInstanceManager.class));
            assertFalse(BotDeal.free(bot), "in a PQ");
            bot.setEventInstance(null);
            assertTrue(BotDeal.free(bot));
        }
    }

    @Test
    void betweenBotsInstantWhenNobodyWatches() throws Exception {
        try (BotSim s = town()) {
            Bot other = s.addBot(54, "SimBot2", new Point(30, 274));
            Character a = s.bot, b = other.bot();
            a.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
            b.gainMeso(1_000_000, false);
            int aMeso = a.getMeso(), bMeso = b.getMeso();
            long price = 200_000;

            assertTrue(BotDeal.between(a, b, new BotDeal.Terms(BotOrders.Side.SELL, STAR, 1, price)));
            assertNull(a.getTrade());
            assertNotNull(b.getInventory(InventoryType.USE).findById(STAR));
            assertEquals(aMeso + price - Trade.getFee(price), a.getMeso());
            assertEquals(bMeso - price, b.getMeso());
            assertFalse(BotDeal.owns(s.self, s.map, a.getPosition(), BotClock.now()));

            assertFalse(BotDeal.between(a, b, new BotDeal.Terms(BotOrders.Side.SELL, STAR, 1, price)), "nothing left to sell");
        }
    }

    @Test
    void betweenBotsPacedWhenAPlayerWatches() throws Exception {
        try (BotSim s = town()) {
            me(s);
            Bot other = s.addBot(54, "SimBot2", new Point(30, 274));
            Character a = s.bot, b = other.bot();
            a.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
            b.gainMeso(1_000_000, false);
            int aMeso = a.getMeso();

            assertTrue(BotDeal.between(a, b, new BotDeal.Terms(BotOrders.Side.SELL, STAR, 1, 200_000)));
            assertNull(b.getInventory(InventoryType.USE).findById(STAR), "nothing at once");
            for (int i = 0; i < 12 && b.getInventory(InventoryType.USE).findById(STAR) == null; i++) {
                ticks(s.self, 1);
                BotDeal.owns(other, s.map, b.getPosition(), BotClock.now());
            }
            assertNotNull(b.getInventory(InventoryType.USE).findById(STAR), "done over a few paced steps");
            assertTrue(a.getMeso() > aMeso);
            assertFalse(BotDeal.owns(s.self, s.map, a.getPosition(), BotClock.now()));
            assertFalse(BotDeal.owns(other, s.map, b.getPosition(), BotClock.now()));
        }
    }

    @Test
    void toolCallsAreValidatedAndNeverThrow() throws Exception {
        try (BotSim s = town()) {
            Character bot = s.bot, me = me(s);
            bot.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
            assertEquals("no_session", BotDeal.counter(bot, me, 1000).reason());
            assertEquals("no_session", BotDeal.acceptDeal(bot, me).reason());
            send(me, BotActs.tradeCreate());
            send(me, BotActs.tradeInvite(bot.getId()));
            assertTrue(BotDeal.hasSession(bot, me));
            BotDeal.Result q = BotDeal.quote(bot, me, STAR, null);
            assertTrue(q.ok() && q.line() != null, "he quotes through the pool: " + q);
            assertFalse(BotDeal.counter(bot, me, 1).ok(), "a number below his floor is refused");
            assertFalse(BotDeal.putMesos(bot, me, 1).ok(), "he pays nothing while he sells");
            assertFalse(BotDeal.putItem(bot, me, RED_POTION, 1).ok(), "only what he owns");
            assertTrue(BotDeal.decline(bot, me, "price").ok());
            assertFalse(BotDeal.hasSession(bot, me));
        }
    }

    /** Owner: his items count in a swap only as far as the bot wants them, can resell them, or else at what the NPC pays. */
    @Test
    void aSwapItemIsWorthWhatTheBotWouldDoWithIt() throws Exception {
        int wanted = 1472000, resale = 1302000, junk = 4000000;
        BotMarket real = BotMarket.impl.get();
        BotMarket fake = new BotMarket() {
            public Interest interest(Character bot, BotOrders.Order o) {
                return null;
            }

            public List<Offer> sells(Character bot) {
                return List.of();
            }

            public List<Want> wants(Character bot) {
                return List.of(new Want(new BotOrders.Target(java.util.Set.of(wanted), BotOrders.Cat.WEAPON, 0, 0, 0, ""), 1, 1000, 3000));
            }

            public BotTrade.Band price(Character bot, Item item, BotOrders.Side side) {
                return item.getItemId() == junk ? new BotTrade.Band(1, 2) : new BotTrade.Band(100_000, 200_000);
            }

            public boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
                return false;
            }

            public void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
            }
        };
        try (BotSim s = town()) {
            BotMarket.impl.set(fake);
            server.ItemInformationProvider ii = server.ItemInformationProvider.getInstance();
            assertEquals(150_000, BotDeal.swapWorth(s.bot, ii.getEquipById(wanted)), "wanted: its value");
            assertEquals(100_000, BotDeal.swapWorth(s.bot, ii.getEquipById(resale)), "resold: a bid with room to sell");
            long npc = BotPrices.floor(junk) * 50;
            assertEquals(npc, BotDeal.swapWorth(s.bot, new Item(junk, (short) 0, (short) 50)), "junk: what the NPC pays");
        } finally {
            BotMarket.impl.set(real);
        }
    }
}
