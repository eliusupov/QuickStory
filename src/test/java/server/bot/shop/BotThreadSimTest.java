package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.Equip;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import net.packet.Packet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotSim;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.brain.BotRelation;
import server.bot.brain.BotVoice;
import server.bot.shop.BotDealFsm.Act;
import server.bot.shop.BotDealFsm.ActType;
import server.bot.shop.BotDealFsm.Event;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.Line;
import server.bot.shop.BotDealFsm.Phase;
import server.bot.shop.BotDealFsm.Place;
import server.bot.shop.BotDealFsm.Role;
import server.bot.shop.BotDealFsm.SayKey;
import server.bot.shop.BotDealFsm.Session;
import server.bot.shop.BotDealFsm.Slots;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T1: one thread per bot and player, one price: the number a bot said in a shop is the number he continues from by whisper, never lower; it comes from his limit. */
class BotThreadSimTest {
    private static final int TOWN = 100000000, POLE_ARM = 1442000;
    private static Executor was;
    private BotSim s;
    private Character bot, me;

    @BeforeAll
    static void init() {
        BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = false;
        BotTradeText.words = false;
    }

    @AfterAll
    static void done() {
        BotVoice.live = true;
        BotDeal.run = was;
        BotTradeChat.words = true;
        BotTradeText.words = true;
        Bot.rng = null;
    }

    @BeforeEach
    void setUp() throws Exception {
        BotRelation.clear();
        BotDeal.clear();
        BotClock.advance(0);
        s = new BotSim(true, TOWN, new Point(0, 274), new Point(50, 274), null, 0);
        s.self.leader = null;
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        me = s.player(2, new Point(20, 274));
        me.setName("LongBoi");
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        me.setLevel(50);
    }

    @AfterEach
    void tearDown() throws Exception {
        me.setPlayerShop(null);
        bot.setPlayerShop(null);
        s.close();
        BotRelation.clear();
        BotDeal.clear();
        Bot.rng = null;
    }

    private PlayerShop stall(Item it, int price) {
        PlayerShop shop = new PlayerShop(me, "s", 5140000);
        shop.addItem(new PlayerShopItem(it, (short) 1, price));
        shop.setOpen(true);
        me.setPlayerShop(shop);
        s.map.addMapObject(shop);
        return shop;
    }

    private List<String> told() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        List<String> out = new ArrayList<>();
        for (Packet p : got.getAllValues()) {
            int op = BotSim.opcode(p.getBytes());
            if (op == SendOpcode.WHISPER.getValue() || op == SendOpcode.CHATTEXT.getValue() || op == SendOpcode.PLAYER_INTERACTION.getValue()) {
                String t = new String(p.getBytes(), StandardCharsets.ISO_8859_1).replaceAll("[^\\x20-\\x7e]", " ").replaceAll("\\s+", " ").strip();
                int i = t.indexOf("SimBot");
                if (i >= 0) {
                    out.add(t.substring(i));
                }
            }
        }
        return out;
    }

    private static final Pattern MONEY = Pattern.compile("(?<![\\w.])(\\d+(?:\\.\\d+)?)\\s?([km])\\b");

    private static List<Long> prices(String line) {
        List<Long> out = new ArrayList<>();
        Matcher m = MONEY.matcher(line.toLowerCase());
        while (m.find()) {
            out.add(Math.round(Double.parseDouble(m.group(1)) * (m.group(2).equals("k") ? 1_000 : 1_000_000)));
        }
        return out;
    }

    private BotThread.Topic askAt(long limit, long listing) {
        PlayerShop shop = stall(ItemInformationProvider.getInstance().getEquipById(POLE_ARM), (int) listing);
        assertTrue(shop.visitShop(bot));
        PlayerShopItem it = shop.getItems().get(0);
        long open = BotPlan.opening(bot, listing, limit);
        assertTrue(open > 0 && open <= limit, "an offer within his limit");
        assertTrue(BotDeal.shopLooked(bot, shop, it, open, limit));
        BotThread th = BotThread.live(bot.getId(), me.getId());
        assertNotNull(th, "the ask opened a thread");
        return th.topic;
    }

    /** judge: USE up to the limit at any price. */
    private static MockedStatic<BotPlan> limit(long limit) {
        MockedStatic<BotPlan> m = Mockito.mockStatic(BotPlan.class, Mockito.CALLS_REAL_METHODS);
        m.when(() -> BotPlan.judge(Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyLong(), Mockito.anyInt(), Mockito.anyDouble()))
                .thenAnswer(i -> new BotPlan.Verdict(BotPlan.Kind.USE, limit));
        return m;
    }

    /** The owner's case: a 149,999 listing. A bot whose limit is within the stretch buys it; a bot at 100k offers his walker's opening, under his limit, once. */
    @Test
    void aListingWithinTheStretchIsBoughtOneFarAboveGetsHisWalkersOpening() {
        Item pole = ItemInformationProvider.getInstance().getEquipById(POLE_ARM);
        long ask = 149_999;
        try (MockedStatic<BotPlan> m = limit(142_499)) {
            BotPlan.Cap cap = BotPlan.limit(bot, pole, 1, ask, me.getId(), 0);
            assertEquals(142_499, cap.limit());
            assertTrue(BotPlan.stretches(cap, ask, 10_000_000), "within 10% of what it is worth to him: he pays the ask");
        }
        try (MockedStatic<BotPlan> m = limit(100_000)) {
            BotPlan.Cap cap = BotPlan.limit(bot, pole, 1, ask, me.getId(), 0);
            assertEquals(100_000, cap.limit());
            assertFalse(BotPlan.stretches(cap, ask, 10_000_000), "1.5x his value: no stretch");
            BotThread.Topic t = askAt(100_000, ask);
            assertEquals(new BotTrade.Haggler(true, BotPlan.opening(bot, ask, 100_000), 100_000, 3, 0.35).mine, t.myOffer, "his walker's opening");
            assertTrue(t.myOffer <= 100_000 && t.myOffer % 1_000 == 0 && t.myOffer * 100 < ask * 95, "a round player amount under his limit, not a nibble: " + t.myOffer);
            assertEquals(1, told().stream().filter(l -> prices(l).contains(t.myOffer)).count(), "said once: " + told());
            PlayerShopItem it = me.getPlayerShop().getItems().get(0);
            assertFalse(BotDeal.shopLooked(bot, me.getPlayerShop(), it, t.myOffer, 100_000), "not twice");
            assertEquals(0, BotPlan.opening(bot, ask, 60_000), "under half: no insulting offer");
            Item lionheart = ItemInformationProvider.getInstance().getEquipById(1402006);
            long worth = 400_000;
            MockedStatic<BotPrices> pr = Mockito.mockStatic(BotPrices.class, Mockito.CALLS_REAL_METHODS);
            pr.when(() -> BotPrices.fair(lionheart)).thenReturn(worth);
            for (int i = 0; i < 20; i++) {
                long o = BotPlan.opening(bot, lionheart, 2 * worth, worth);
                assertTrue(o >= worth * 0.84 && o <= worth, "near what it is worth (" + worth + "): " + o);
            }
            assertEquals(0, BotPlan.opening(bot, lionheart, 2 * worth, worth / 2), "he wants it at half its worth: no lowball, no offer");
            assertEquals(0, BotPlan.opening(bot, lionheart, 3 * worth, worth), "an ask over twice its worth: he walks on");
            bot.gainMeso(-bot.getMeso() + 1_000, false);
            assertEquals(0, BotPlan.opening(bot, lionheart, 2 * worth, worth), "no mesos to pay: no offer");
            pr.close();
        }
    }

    private void shopGone() {
        me.getPlayerShop().removeVisitor(bot);
        bot.setPlayerShop(null);
        me.setPlayerShop(null);
    }

    @Test
    void aWhisperAfterTheShopOfferContinuesFromItNeverLower() {
        BotThread.Topic t = askAt(3_000_000, 4_000_000);
        long n = t.myOffer;
        assertTrue(told().stream().anyMatch(l -> prices(l).contains(n)), "he said it in the shop: " + told());
        int before = told().size();
        me.getPlayerShop().removeVisitor(bot);
        bot.setPlayerShop(null);
        BotDeal.shopLeft(me, bot);
        BotHooks.onChat(me, "want the " + ItemInformationProvider.getInstance().getName(POLE_ARM).toLowerCase() + " still?", BotBrain.Chat.WHISPER, bot);
        List<String> after = told().subList(before, told().size());
        assertFalse(after.isEmpty(), "he answers");
        List<Long> said = after.stream().flatMap(l -> prices(l).stream()).toList();
        assertFalse(said.isEmpty(), "with a number: " + after);
        assertTrue(said.stream().allMatch(x -> x >= n && x <= 4_000_000), "never lower than the shop offer " + n + ": " + after);
    }

    @Test
    void youOfferedInMyShopIsNotAWorthCorrection() {
        Session s = new Session(1, 2);
        s.role = Role.BUYER;
        s.place = Place.APART;
        Line l = new Line();
        l.itemId = POLE_ARM;
        l.name = "pole arm";
        l.qty = 1;
        l.unitOpen = 72_000;
        l.unitLimit = 108_000;
        s.lines.add(l);
        s.fair = 130_000;
        s.fairLow = 108_000;
        s.tellsWorth = true;
        s.phase = Phase.HAGGLE;
        s.walker = new BotTrade.Haggler(true, 72_000, 108_000, 3, 0.35);
        Slots offer = new Slots(null, 0, false, 94_999, false, false, false, false, 0, null, null);
        Session fresh = copy(s);
        assertTrue(said(BotDealFsm.step(fresh, Event.text(1_000_000, Intent.OFFER, offer, BotTalk.Chan.WHISPER)), SayKey.WORTH_MORE), "control: with no number on the table he tells the worth");
        s.fair = s.fairLow = 0; // a seeded shop offer carries no worth to correct
        assertFalse(said(BotDealFsm.step(s, Event.text(1_000_000, Intent.OFFER, offer, BotTalk.Chan.WHISPER)), SayKey.WORTH_MORE), "after his own offer: no correction");
        assertEquals(Intent.OFFER, BotDealIntent.read("you offered 94999 in my shop", BotDealIntent.Ctx.NONE).intent());
    }

    private static Session copy(Session s) {
        Session c = new Session(s.bot, s.partner);
        c.role = s.role;
        c.place = s.place;
        c.lines.addAll(s.lines);
        c.fair = s.fair;
        c.fairLow = s.fairLow;
        c.tellsWorth = s.tellsWorth;
        c.phase = s.phase;
        c.walker = new BotTrade.Haggler(true, 72_000, 108_000, 3, 0.35);
        return c;
    }

    private static boolean said(List<Act> acts, SayKey k) {
        return acts.stream().anyMatch(a -> a.type() == ActType.SAY && a.key() == k);
    }

    /** A seller's last number carries over too: he comes back by whisper and hears the same ask or lower, never higher. */
    @Test
    void aSellersLastAskCarriesOverNeverHigher() {
        Item pole = ItemInformationProvider.getInstance().getEquipById(POLE_ARM);
        bot.getInventory(client.inventory.InventoryType.EQUIP).addItemFromDB(pole);
        BotMarket real = BotMarket.impl.get(), spy = Mockito.spy(real);
        Mockito.doReturn(List.of(new BotMarket.Offer(pole, 1, 3_000_000, 2_000_000))).when(spy).sells(bot);
        BotMarket.impl.set(spy);
        try {
            BotThread.Topic t = BotThread.topic(bot.getId(), me.getId(), POLE_ARM, 1, BotDeal.sigOf(pole), BotThread.Side.SELL);
            BotThread.offered(t, 2_600_000, server.bot.BotTalk.Chan.WHISPER, false);
            t.limit = 2_000_000;
            BotHooks.onChat(me, "is the " + ItemInformationProvider.getInstance().getName(POLE_ARM).toLowerCase() + " still for sale?", BotBrain.Chat.WHISPER, bot);
            List<Long> said = told().stream().flatMap(l -> prices(l).stream()).toList();
            assertFalse(said.isEmpty(), "he answers with a number: " + told());
            assertTrue(said.stream().allMatch(x -> x >= 2_000_000 && x <= 2_600_000), "never above his last ask: " + told());
        } finally {
            BotMarket.impl.set(real);
        }
    }

    @Test
    void comeShopAndAskPayAreRead() {
        assertEquals(Intent.COME_SHOP, BotDealIntent.read("come buy it at my shop", BotDealIntent.Ctx.NONE).intent());
        assertEquals(Intent.COME_SHOP, BotDealIntent.read("i have a shop open fm1 ch1", BotDealIntent.Ctx.NONE).intent());
        assertEquals(Intent.ASK_PAY, BotDealIntent.read("where is the money", BotDealIntent.Ctx.NONE).intent());
        assertEquals(Intent.ASK_PAY, BotDealIntent.read("u gonna pay?", BotDealIntent.Ctx.NONE).intent());
    }
}
