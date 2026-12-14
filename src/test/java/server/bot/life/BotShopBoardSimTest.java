package server.bot.life;

import client.Character;
import client.Client;
import client.Job;
import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import net.opcodes.SendOpcode;
import net.packet.Packet;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.brain.BotVoice;
import server.bot.shop.BotDeal;
import server.bot.shop.BotDealIntent;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotPlan;
import server.bot.shop.BotThread;
import server.bot.shop.BotTradeChat;
import server.maps.MapleMap;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.awt.Point;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T4: the owner's shop chat reaches the visiting bot, "come buy it" sends him to the shop to buy at the agreed price, and he says why when he cannot. */
@Tag("sim")
class BotShopBoardSimTest {
    private static final int ROOM = BotStall.FIRST_ROOM, TOWN = 100000000, WAND = 1302000, STARS = 2070000;
    private Object wasRun;
    private BotSim s;
    private Character owner;
    private final List<BotTalk.Row> talk = new ArrayList<>();

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @BeforeEach
    void setUp() throws Exception {
        java.lang.reflect.Field run = BotDeal.class.getDeclaredField("run");
        run.setAccessible(true);
        wasRun = run.get(null);
        run.set(null, (Executor) Runnable::run);
        BotVoice.live = false;
        flag(BotTradeChat.class, "words", false);
        BotTalk.capture(talk::addAll);
        clear();
        BotClock.advance(0);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (s != null) {
            BotWorld.RES.remove(s.bot.getId());
            BotThread.live(s.bot.getId(), owner == null ? 0 : owner.getId());
            s.close();
            s = null;
        }
        java.lang.reflect.Field run = BotDeal.class.getDeclaredField("run");
        run.setAccessible(true);
        run.set(null, wasRun);
        BotVoice.live = true;
        flag(BotTradeChat.class, "words", true);
        BotTalk.capture(null);
        clear();
        Bot.rng = null;
    }

    private static void flag(Class<?> c, String name, boolean v) throws Exception {
        java.lang.reflect.Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        f.setBoolean(null, v);
    }

    private static void clear() throws Exception {
        java.lang.reflect.Method m = BotDeal.class.getDeclaredMethod("clear");
        m.setAccessible(true);
        m.invoke(null);
    }

    private static MockedStatic<BotPlan> judge(int item, long limit) {
        MockedStatic<BotPlan> m = Mockito.mockStatic(BotPlan.class, Mockito.CALLS_REAL_METHODS);
        BotPlan p = Mockito.mock(BotPlan.class);
        Mockito.when(p.allowance()).thenReturn(10_000_000L);
        Mockito.when(p.spendable()).thenReturn(10_000_000L);
        m.when(() -> BotPlan.of(Mockito.any())).thenReturn(p);
        m.when(() -> BotPlan.judge(Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyLong(), Mockito.anyInt(), Mockito.anyDouble())).thenAnswer(i ->
                ((Item) i.getArgument(1)).getItemId() == item ? new BotPlan.Verdict(BotPlan.Kind.USE, limit) : BotPlan.Verdict.SKIP);
        return m;
    }

    private PlayerShop stall(MapleMap room, int id, String name, Object... itemsAndPrices) throws Exception {
        Point at = BotStall.spot(room);
        Character seller = s.player(id, at);
        seller.setName(name);
        Client c = seller.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(seller);
        Mockito.when(c.getChannel()).thenReturn(1);
        if (room != s.map) {
            s.warp(seller, room, at);
        }
        PlayerShop shop = new PlayerShop(seller, "s", 5140000);
        for (int i = 0; i < itemsAndPrices.length; i += 2) {
            shop.addItem(new PlayerShopItem((Item) itemsAndPrices[i], (short) 1, (Integer) itemsAndPrices[i + 1]));
            BotBrowse.LISTED.put(((long) id << 32) | ((Item) itemsAndPrices[i]).getItemId(), Long.MIN_VALUE / 2);
        }
        seller.setPlayerShop(shop);
        shop.setOpen(true);
        room.addMapObject(shop);
        owner = seller;
        return shop;
    }

    private Item wand() {
        return ItemInformationProvider.getInstance().getEquipById(WAND);
    }

    private BotWorld.Res resident() {
        BotWorld.Res r = new BotWorld.Res(s.bot.getId(), 1, s.bot.getName(), s.bot.getJob().getId());
        r.on = true;
        BotWorld.RES.put(r.charId, r);
        return r;
    }

    private BotThread.Topic thread(long myOffer, long agreed, int item) {
        return thread(myOffer, agreed, item, 150_000);
    }

    private BotThread.Topic thread(long myOffer, long agreed, int item, long limit) {
        BotThread.Topic t = BotThread.topic(s.bot.getId(), owner.getId(), item, 1, null, BotThread.Side.BUY);
        t.limit = limit;
        BotThread.offered(t, myOffer, BotTalk.Chan.SHOP, false);
        t.agreed = agreed;
        t.status = agreed > 0 ? BotThread.Status.AGREED : BotThread.Status.OPEN;
        return t;
    }

    private List<String> toOwner() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(owner.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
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

    /** A bot on channel 3 in Henesys, the owner's stall in room 1 on channel 1. */
    private void world(java.util.function.Supplier<Item> item, int price) throws Exception {
        s = new BotSim(true, TOWN, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
        Server srv = Server.getInstance();
        net.server.channel.Channel ch1 = srv.getWorld(0).getChannel(1);
        Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch1);
        s.self.lead(null);
        s.bot.setMapTransitionComplete();
        s.bot.gainMeso(1_000_000 - s.bot.getMeso(), false);
        stall(s.mapOf(ROOM), 9701, "LongBoi", item.get(), price);
        s.self.changeChannel(3);
        warm(TOWN, MapIdFm(), ROOM);
        assertNotNull(BotTravelMap.route(TOWN, MapIdFm(), true), "a way to the Free Market");
        assertNotNull(BotTravelMap.route(MapIdFm(), ROOM, true), "a way into room 1");
    }

    /** The nav graphs are built on another thread; a bot waits for them in real time while the sim clock runs on. */
    private void warm(int... ids) throws Exception {
        java.util.Set<Integer> all = new java.util.LinkedHashSet<>();
        for (int i = 0; i + 1 < ids.length; i++) {
            all.add(ids[i]);
            BotTravelMap.route(ids[i], ids[i + 1], true).forEach(l -> all.add(l.to()));
        }
        all.add(ids[ids.length - 1]);
        for (int id : all) {
            server.bot.move.BotNav.request(s.mapOf(id));
            long end = System.currentTimeMillis() + 20_000;
            while (!server.bot.move.BotNav.ready(id) && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
        }
    }

    private static int MapIdFm() {
        return constants.id.MapId.FM_ENTRANCE;
    }

    private void whisper(String line) {
        server.bot.BotHooks.onChat(owner, line, BotBrain.Chat.WHISPER, s.bot);
    }

    @Test
    void comeBuyLinesAreComeShop() {
        for (String l : new String[]{"ok come buy wand", "come buy it", "ok come and buy it from my shop", "come ch1 fm1 and buy", "come ch1 fm 1 and buy it", "ok come buy it in my shop fm1 ch1"}) {
            assertEquals(Intent.COME_SHOP, BotDealIntent.read(l, BotDealIntent.Ctx.NONE).intent(), l);
        }
    }

    /** iiAegyo: "142499 on the crystal wand ok" in the shop, "ok come buy wand" by whisper, then "142499". */
    @Test
    void theWandBotComesAndBuysAtTheListing() throws Exception {
        world(this::wand, 142_499);
        try (MockedStatic<BotPlan> ignored = judge(WAND, 142_499)) {
            BotWorld.Res r = resident();
            thread(142_499, 0, WAND);
            whisper("ok come buy wand");
            BotThread th = BotThread.live(s.bot.getId(), owner.getId());
            assertNotNull(th.promise, "he promised the visit");
            assertEquals(BotThread.Kind.VISIT_SHOP, th.promise.kind);
            assertNotNull(r.visit);
            whisper("142499");
            assertTrue(toOwner().stream().noneMatch(l -> l.contains("None of those") || l.toLowerCase().contains("mesos for")), "the brain did not answer the number: " + toOwner());
            PlayerShop shop = owner.getPlayerShop();
            assertTrue(s.run(300_000, () -> !shop.getSold().isEmpty() && r.visit == null), "bought; at " + s.bot.getMapId() + " ch " + s.bot.getClient().getChannel() + " " + s.self.mode());
            assertEquals(142_499 - server.Trade.getFee(142_499), shop.getSold().get(0).getMesos()); // the seller's take after the fee; his own restock on the way may cost him more
            assertEquals(1, s.bot.getClient().getChannel());
            assertEquals(ROOM, s.bot.getMapId());
            assertEquals(1, s.bot.getInventory(client.inventory.InventoryType.EQUIP).countById(WAND));
            assertNull(th.promise);
            assertEquals(BotThread.Status.DONE, th.topic.status);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            BotWorld.RES.remove(r.charId);
        }
    }

    /** xImBeetlex: shop ask 94999 for stars, agreed 110k by whisper, "come ch1 fm 1 and buy it": he pays the listing, 94999. */
    @Test
    void theStarsBotBuysAtTheListingWhenItIsUnderTheAgreedPrice() throws Exception {
        world(() -> new Item(STARS, (short) 0, (short) 1), 94_999);
        try (MockedStatic<BotPlan> ignored = judge(STARS, 100_000)) {
            BotWorld.Res r = resident();
            thread(72_000, 110_000, STARS);
            whisper("come ch1 fm 1 and buy it");
            assertNotNull(r.visit);
            PlayerShop shop = owner.getPlayerShop();
            assertTrue(s.run(300_000, () -> !shop.getSold().isEmpty() && r.visit == null), "bought; at " + s.bot.getMapId() + " " + s.self.mode());
            assertEquals(94_999 - server.Trade.getFee(94_999), shop.getSold().get(0).getMesos(), "the listing, not the agreed 110k");
            BotWorld.RES.remove(r.charId);
        }
    }

    @Test
    void aListingOverTheAgreedPriceIsNotBoughtAndSaidOnce() throws Exception {
        world(this::wand, 149_999);
        try (MockedStatic<BotPlan> ignored = judge(WAND, 100_000)) {
            BotWorld.Res r = resident();
            thread(90_000, 120_000, WAND, 100_000);
            whisper("ok come buy it");
            int meso = s.bot.getMeso();
            assertTrue(s.run(300_000, () -> r.visit == null), "visit over");
            assertEquals(meso, s.bot.getMeso(), "nothing bought");
            assertEquals(ROOM, s.bot.getMapId(), "he got there: " + s.self.mode() + " ch " + s.bot.getClient().getChannel() + " " + toOwner());
            List<String> said = toOwner().stream().filter(l -> l.contains("149999")).toList();
            assertEquals(1, said.size(), "said once in the shop: " + toOwner());
            assertTrue(said.get(0).contains("120000"), said.get(0));
            BotThread th = BotThread.live(s.bot.getId(), owner.getId());
            assertEquals(BotThread.Status.OPEN, th.topic.status);
            assertNull(th.promise);
            BotWorld.RES.remove(r.charId);
        }
    }

    @Test
    void aClosedShopANoShowAndAGoneItemEachGetOneWhisperAndNoPurchase() throws Exception {
        world(this::wand, 120_000);
        try (MockedStatic<BotPlan> ignored = judge(WAND, 130_000)) {
            BotWorld.Res r = resident();
            thread(100_000, 0, WAND);
            PlayerShop shop = owner.getPlayerShop();
            shop.getItems().get(0).setDoesExist(false);
            whisper("come buy it");
            assertNull(r.visit, "item gone: he does not go");
            assertTrue(toOwner().stream().anyMatch(l -> l.contains("not in ur shop")), toOwner().toString());
            shop.getItems().get(0).setDoesExist(true);
            whisper("come buy it");
            assertNotNull(r.visit);
            shop.setOpen(false); // closes while he is on his way
            int meso = s.bot.getMeso();
            assertTrue(s.run(300_000, () -> r.visit == null), "visit over");
            assertEquals(meso, s.bot.getMeso());
            assertTrue(toOwner().stream().anyMatch(l -> l.contains("closed or full") || l.contains("cant make it")), toOwner().toString());
            assertEquals(BotThread.Status.OPEN, BotThread.live(s.bot.getId(), owner.getId()).topic.status);
            BotWorld.RES.remove(r.charId);
        }
    }

    @Test
    void inAPartyQuestHeSaysSoAndStays() throws Exception {
        world(this::wand, 120_000);
        try (MockedStatic<BotPlan> ignored = judge(WAND, 130_000)) {
            BotWorld.Res r = resident();
            thread(100_000, 0, WAND);
            s.bot.setEventInstance(Mockito.mock(scripting.event.EventInstanceManager.class));
            whisper("come buy it");
            assertNull(r.visit);
            assertTrue(toOwner().stream().anyMatch(l -> l.contains("pq")), toOwner().toString());
            assertNull(BotThread.live(s.bot.getId(), owner.getId()).promise);
            s.bot.setEventInstance(null);
            BotWorld.RES.remove(r.charId);
        }
    }

    private String said(Character from) {
        BotTalk.flush();
        return talk.stream().filter(r -> r.charId() == from.getId() && r.kind().equals("SAY")).map(BotTalk.Row::txt).toList().toString();
    }

    /** The owner's shop chat is logged and reaches the asker only; "120k" is agreed in the shop, then "come buy" buys at the new listing. */
    @Test
    void shopChatReachesTheAskerAndAnAgreedPriceBuysAtTheRelisting() throws Exception {
        s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
        Server srv = Server.getInstance();
        net.server.channel.Channel ch1 = srv.getWorld(0).getChannel(1);
        Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch1);
        s.self.lead(null);
        s.bot.setMapTransitionComplete();
        s.bot.gainMeso(1_000_000 - s.bot.getMeso(), false);
        Bot other = s.addBot(77, "Other", new Point(0, 0), Job.FIGHTER, 40);
        PlayerShop shop = stall(s.map, 9701, "LongBoi", wand(), 150_000);
        try (MockedStatic<BotPlan> ignored = judge(WAND, 125_000)) {
            assertTrue(shop.visitShop(s.bot));
            assertTrue(shop.visitShop(other.bot));
            PlayerShopItem it = shop.getItems().get(0);
            long open = BotPlan.opening(s.bot, 150_000, 125_000);
            assertTrue(open > 0);
            assertTrue(BotDeal.shopLooked(s.bot, shop, it, open, 125_000));
            shop.chat(owner.getClient(), "120k");
            assertTrue(said(s.bot).matches(".*1[01]\\d?k? ?(last|final|lowest).*|.*11\\dk.*|.*1[01]\\d,?\\d{3}.*"), "a counter within his 125k limit: " + said(s.bot));
            shop.chat(owner.getClient(), "ok");
            String bot1 = said(s.bot);
            assertTrue(talk.stream().anyMatch(r -> r.charId() == owner.getId() && "120k".equals(r.txt())), "the owner's line is in bot_talk");
            assertTrue(talk.stream().filter(r -> r.charId() == owner.getId() && "120k".equals(r.txt())).allMatch(r -> r.partner() == s.bot.getId()), "addressed to the asker");
            assertEquals("[]", said(other.bot), "the other visitor heard nothing");
            BotThread th = BotThread.live(s.bot.getId(), owner.getId());
            assertEquals(BotThread.Status.AGREED, th.topic.status, bot1);
            assertEquals(110_000, th.topic.agreed, bot1);
            assertEquals(1_000_000, s.bot.getMeso(), "the listing is 150k: nothing bought yet");
            shop.removeVisitor(s.bot);
            s.bot.setPlayerShop(null);
            BotDeal.shopLeft(owner, s.bot);
            owner.setPlayerShop(null);
            shop.setOpen(false);
            s.map.removeMapObject(shop);
            BotWorld.Res r = resident();
            s.self.changeChannel(3);
            warm(ROOM, ROOM + 1);
            stall(s.mapOf(ROOM + 1), 9701, "LongBoi", wand(), 110_000);
            assertNotNull(BotTravelMap.route(ROOM, ROOM + 1, true));
            whisper("ok come buy it");
            assertNotNull(r.visit, toOwner().toString());
            PlayerShop relisted = owner.getPlayerShop();
            assertTrue(s.run(300_000, () -> !relisted.getSold().isEmpty() && r.visit == null), "bought; at " + s.bot.getMapId() + " " + s.self.mode());
            assertEquals(110_000 - server.Trade.getFee(110_000), relisted.getSold().get(0).getMesos());
            assertEquals(1, s.bot.getClient().getChannel());
            assertEquals(ROOM + 1, s.bot.getMapId());
        }
    }

    @Test
    void anItemHeHasNoUseForGetsOnePlainNoAndThenSilence() throws Exception {
        s = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
        s.self.lead(null);
        PlayerShop shop = stall(s.map, 9701, "LongBoi", wand(), 150_000);
        try (MockedStatic<BotPlan> ignored = judge(-1, 0)) {
            assertTrue(shop.visitShop(s.bot));
            int before = toOwner().size();
            String name = ItemInformationProvider.getInstance().getName(WAND).toLowerCase();
            shop.chat(owner.getClient(), s.bot.getName() + " want my " + name + "?");
            List<String> first = toOwner().subList(before, toOwner().size()).stream().filter(l -> !l.contains("want my")).toList();
            shop.chat(owner.getClient(), s.bot.getName() + " want my " + name + "?");
            List<String> both = toOwner().subList(before, toOwner().size()).stream().filter(l -> !l.contains("want my")).toList();
            assertEquals(1, first.size(), "one plain no: " + first);
            assertEquals(1, both.size(), "asked again: silence: " + both);
        }
    }

    @Test
    void everyBotWhisperToAPlayerGoesThroughTheGate() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/server/bot"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String src = Files.readString(f);
                if (src.contains("getWhisperReceive")) {
                    assertTrue(src.contains("mayWhisper"), f + " sends a whisper without BotVoice.mayWhisper");
                }
            }
        }
    }
}
