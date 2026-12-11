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
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The owner's case: he shows the bot other items (it only wants the one the deal is about), says "trade me again", quits the window, and the bot invites him again. */
class BotReTradeSimTest {
    private static final int TOWN = 100000000, WORK_GLOVES = 1082002, RED_POTION = 2000000, SNAIL_SHELL = 4000019;
    private static Executor was;

    private BotSim s;
    private Character bot, me;
    private int slot = 1;

    private static final class Market implements BotMarket {
        BotTrade.Band band;

        public Interest interest(Character b, Order o) {
            return o.side() == Side.SELL && o.target().fits(WORK_GLOVES) ? new Interest(Side.BUY, equip(), WORK_GLOVES, 1, band.floor(), band.ceil()) : null;
        }

        public List<Offer> sells(Character b) {
            return List.of();
        }

        public List<Want> wants(Character b) {
            return List.of();
        }

        public BotTrade.Band price(Character b, Item item, Side side) {
            return item.getItemId() == WORK_GLOVES ? band : new BotTrade.Band(0, 0);
        }

        public boolean acceptable(Character b, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
            return true;
        }

        public void done(Character b, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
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
        Bot.rng = null;
    }

    @BeforeEach
    void setUp() throws Exception {
        Market m = new Market();
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        m.band = new BotTrade.Band(8_000, 12_000);
        BotMarket.impl.set(m);
        me = s.player(2, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        me.setName("LongBoi");
        me.setLevel(50);
        Bot.rng = new java.util.Random(7);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (me.getTrade() != null) {
            send(me, BotActs.miniRoomExit());
        }
        s.close();
        BotMarket.impl.set(BotMarket.BASIC);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        Bot.rng = null;
    }

    private static Equip equip() {
        return (Equip) ItemInformationProvider.getInstance().getEquipById(WORK_GLOVES);
    }

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private void put(InventoryType type, Item it) {
        send(me, BotActs.tradeItem(type, it.getPosition(), (short) Math.max(1, it.getQuantity()), slot++));
    }

    private void tell(String text) {
        send(me, BotActs.tradeChat(text));
    }

    private void say(String text) {
        BotHooks.onChat(me, text, BotBrain.Chat.MAP, null);
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) {
            BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
            BotClock.advance(BotDeal.STEP_MS);
        }
    }

    /** Waits up to `seconds` for the bot's invite, the board scanned each second. */
    private boolean invited(int seconds) {
        for (int i = 0; i < seconds && me.getTrade() == null; i++) {
            BotTradeChat.scan(s.self, bot, BotClock.now());
            ticks(1);
            BotClock.advance(1000);
        }
        return me.getTrade() != null;
    }

    private void accept() {
        send(me, BotActs.tradeAccept());
        ticks(3);
        slot = 1;
    }

    private List<String> lines() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        List<String> out = new ArrayList<>();
        for (Packet p : got.getAllValues()) {
            byte[] b = p.getBytes();
            int op = (b[0] & 0xFF) | (b[1] & 0xFF) << 8;
            String w = new String(b, StandardCharsets.ISO_8859_1);
            int i = w.indexOf(" : ");
            if (op == SendOpcode.PLAYER_INTERACTION.getValue() && i >= 0 && !w.substring(0, i).endsWith("LongBoi")) {
                out.add("trade: " + w.substring(i + 3).split("[\\x00-\\x1f]")[0]);
            } else if (op == SendOpcode.CHATTEXT.getValue()) {
                String t = w.replaceAll("[^\\x20-\\x7e]", " ").strip();
                if (!t.startsWith("LongBoi :")) {
                    out.add("map: " + t);
                }
            } else if (op == SendOpcode.WHISPER.getValue()) {
                out.add("whisper: " + w.replaceAll("[^\\x20-\\x7e]", " ").strip());
            }
        }
        return out;
    }

    private String state() {
        try {
            java.lang.reflect.Field f = BotDeal.class.getDeclaredField("DEALS");
            f.setAccessible(true);
            Object d = ((java.util.Map<?, ?>) f.get(null)).get(bot.getId());
            if (d == null) {
                return "no deal";
            }
            java.lang.reflect.Field sf = d.getClass().getDeclaredField("s");
            sf.setAccessible(true);
            BotDealFsm.Session ss = (BotDealFsm.Session) sf.get(d);
            return ss.phase + " " + ss.place + " note=" + ss.note + " lines=" + ss.lines.size() + " his=" + ss.hisItems.size() + " standing=" + ss.standing;
        } catch (ReflectiveOperationException e) {
            return e.toString();
        }
    }

    private List<String> since(int n) {
        List<String> all = lines();
        return all.subList(Math.min(n, all.size()), all.size());
    }

    /** His ad, the bot's invite, the gloves in the window and the bot's bid. */
    private Equip windowWithGloves() {
        Equip gloves = equip();
        me.getInventory(InventoryType.EQUIP).addItem(gloves);
        say("S > work gloves");
        assertTrue(invited(60), "he invited: " + lines());
        accept();
        put(InventoryType.EQUIP, gloves);
        ticks(3);
        return gloves;
    }

    @Test
    void theGlovesInTheWindowGetTheBidInTheWindow() {
        windowWithGloves();
        assertTrue(lines().stream().anyMatch(l -> l.startsWith("trade: ") && BotDealIntent.mesosIn(l) > 0), "the bid in the window: " + lines());
    }

    @Test
    void aBareNumberIsThousands() {
        windowWithGloves();
        int n = lines().size();
        tell("more please 15 at least");
        ticks(3);
        List<String> a = since(n);
        assertTrue(a.stream().anyMatch(l -> l.startsWith("trade: ") && BotDealIntent.mesosIn(l) >= 1000) && a.stream().noneMatch(l -> l.matches("trade: (what|\\?+|huh)\\??")), "a counter in k: " + a + " " + state());
    }

    @Test
    void anotherItemHeDoesNotWantNamesTheOneHeDoes() {
        windowWithGloves();
        Item shells = new Item(SNAIL_SHELL, (short) 0, (short) 20);
        me.getInventory(InventoryType.ETC).addItem(shells);
        int n = lines().size();
        put(InventoryType.ETC, shells);
        ticks(3);
        List<String> a = since(n);
        assertTrue(a.stream().anyMatch(l -> l.startsWith("trade: ") && l.toLowerCase(Locale.ROOT).contains("glove")), "he names the gloves he wants: " + a + " " + state());
        assertTrue(BotDeal.hasSession(bot, me), "the gloves deal goes on");
    }

    @Test
    void anotherItemHeWantsGetsANewTotal() {
        windowWithGloves();
        Item pots = new Item(RED_POTION, (short) 0, (short) 50);
        me.getInventory(InventoryType.USE).addItem(pots);
        int n = lines().size();
        put(InventoryType.USE, pots);
        ticks(3);
        List<String> a = since(n);
        assertTrue(!a.isEmpty() && a.stream().allMatch(l -> l.startsWith("trade: ")), "an answer in the window: " + a + " " + state());
    }

    @Test
    void tradeMeAgainThenClosedWindowIsInvitedAgain() {
        windowWithGloves();
        tell("ok trade me again");
        ticks(1);
        send(me, BotActs.miniRoomExit());
        ticks(1);
        assertTrue(invited(30), "invited again after 'trade me again' and closing: " + lines() + " why=" + BotDeal.why(bot));
    }

    @Test
    void closedWindowThenTradeMeOnTheMapIsInvitedAgain() {
        windowWithGloves();
        send(me, BotActs.miniRoomExit());
        ticks(2);
        say("trade me again");
        assertTrue(invited(30), "invited again after closing and 'trade me again': " + lines() + " why=" + BotDeal.why(bot));
    }
}
