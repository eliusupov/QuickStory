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
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.shop.BotDealFsm.Act;
import server.bot.shop.BotDealFsm.ActType;
import server.bot.shop.BotDealFsm.Cause;
import server.bot.shop.BotDealFsm.Event;
import server.bot.shop.BotDealFsm.Fail;
import server.bot.shop.BotDealFsm.Kind;
import server.bot.shop.BotDealFsm.Phase;
import server.bot.shop.BotDealFsm.Place;
import server.bot.shop.BotDealFsm.Role;
import server.bot.shop.BotDealFsm.SayKey;
import server.bot.shop.BotDealFsm.Session;
import server.bot.shop.BotDealFsm.Slots;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One test per failure the owner hit live (docs/work-plan/BOT-TRADE-INTERACTION-DESIGN.md section 1 and 12, BOT-TRADE-GAPS.md). Each states the invariant that fixes it;
 * the worker that makes it hold removes the @Disabled. The sims need the real wz data. The b and f value tests are in BotWorthFailuresTest: they read the live database (select only) and cannot share a BotSim.
 */
class BotTradeFailuresTest {
    private static final int TOWN = 100000000;
    private static final int WHITE = 2340000, SUBI = 2070000, ILBI = 2070006;
    private static final int WORK_GLOVES = 1082002, BROWN_WORK_GLOVES = 1082149, SPEAR = 1432000;
    private static final int GLOVE_ATT_60 = 2040804, GLOVE_ATT_10 = 2040805;
    private static final Pattern LONG_FORM = Pattern.compile("(?i)\\d[\\d,]{3,}\\s*mesos|\\d{1,3}(,\\d{3})+");
    private static Executor was;

    private static class Market implements BotMarket {
        BiFunction<Character, Order, Interest> interest = (b, o) -> null;
        Function<Item, BotTrade.Band> price = it -> new BotTrade.Band(0, 0);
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

        public boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
            return true;
        }

        public void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
        }
    }

    private Market market;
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
        market = new Market();
        BotMarket.impl.set(market);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.lead(null);
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        me = s.player(2, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        me.setLevel(50);
        me.gainMeso(100_000_000, false);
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
        BotOrders.clear();
        BotTradeChat.clear();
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

    private Item give(InventoryType type, Item it) {
        (type == InventoryType.EQUIP ? me.getInventory(type) : me.getInventory(type)).addItem(it);
        return it;
    }

    private void put(InventoryType type, Item it) {
        send(me, BotActs.tradeItem(type, it.getPosition(), (short) 1, slot++));
    }

    private static Equip equip(int id) {
        return (Equip) ItemInformationProvider.getInstance().getEquipById(id);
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

    /** What the bot said to him, in any channel: trade-window lines, map chat and whispers. */
    private List<String> botLines() {
        List<String> out = new ArrayList<>();
        for (Packet p : packets()) {
            String w = text(p);
            int i = w.indexOf("SimBot : ");
            if (opcode(p) == SendOpcode.PLAYER_INTERACTION.getValue() && i >= 0) {
                out.add(w.substring(i + 9).split("[\\x00-\\x1f]")[0]);
            } else if (opcode(p) == SendOpcode.CHATTEXT.getValue() || opcode(p) == SendOpcode.WHISPER.getValue()) {
                out.add(w.replaceAll("[^\\x20-\\x7e]", " ").strip());
            }
        }
        return out;
    }

    private int count(SendOpcode op) {
        return (int) packets().stream().filter(p -> opcode(p) == op.getValue()).count();
    }

    // ---- a. Pianiajia: bot buying work gloves ----

    /** The player says ok to 58k with the real glove in the window: the mesos are in within 6 s, in short form, and the glove is priced as the window instance, not as the words' item. */
    @Test
    void buyerPutsTheAgreedMesosInWithinSixSecondsAndNeverSaysThatsNotIt() {
        market.interest = (b, o) -> o.side() == Side.SELL && (o.target().fits(WORK_GLOVES) || o.target().fits(BROWN_WORK_GLOVES))
                ? new BotMarket.Interest(Side.BUY, equip(o.target().fits(WORK_GLOVES) ? WORK_GLOVES : BROWN_WORK_GLOVES), WORK_GLOVES, 1, 10_000, 12_000) : null;
        market.price = it -> it.getItemId() == WORK_GLOVES ? new BotTrade.Band(58_000, 60_000) : new BotTrade.Band(10_000, 12_000);
        open();
        Item glove = give(InventoryType.EQUIP, equip(WORK_GLOVES));
        put(InventoryType.EQUIP, glove);
        tell("work gloves");
        tell("ok 58000");
        ticks(3);
        assertEquals(58_000, bot.getTrade().getMeso(), "the agreed mesos are in within 6 s: " + botLines());
        assertTrue(botLines().stream().anyMatch(l -> l.contains("58k")), "TALK form is 58k: " + botLines());
        for (String l : botLines()) {
            assertFalse(l.toLowerCase().contains("accept"), l);
            assertFalse(LONG_FORM.matcher(l).find(), "no long mesos form: " + l);
            assertFalse(l.toLowerCase().contains("not it"), l);
        }
    }

    /** Bots never scam a player: no lock while the agreed item is missing, and the mesos once in stay in until the deal ends. */
    @Test
    void aBotNeverLocksBeforeTheAgreedItemIsInAndNeverTakesItsMesosBack() {
        market.interest = (b, o) -> o.side() == Side.SELL && (o.target().fits(WORK_GLOVES) || o.target().fits(BROWN_WORK_GLOVES))
                ? new BotMarket.Interest(Side.BUY, equip(o.target().fits(WORK_GLOVES) ? WORK_GLOVES : BROWN_WORK_GLOVES), WORK_GLOVES, 1, 10_000, 12_000) : null;
        market.price = it -> it.getItemId() == WORK_GLOVES ? new BotTrade.Band(58_000, 60_000) : new BotTrade.Band(10_000, 12_000);
        open();
        tell("work gloves");
        tell("ok 11000");
        for (int i = 0; i < 20; i++) {
            ticks(1);
            assertFalse(bot.getTrade() != null && bot.getTrade().isLocked(), "locked with nothing of his in the window");
        }
        Item glove = give(InventoryType.EQUIP, equip(WORK_GLOVES));
        put(InventoryType.EQUIP, glove);
        tell("work gloves");
        tell("ok 11000");
        int in = 0;
        for (int i = 0; i < 10 && bot.getTrade() != null; i++) {
            ticks(1);
            if (bot.getTrade() != null) {
                assertTrue(bot.getTrade().getMeso() >= in, "took mesos back: " + in + " -> " + bot.getTrade().getMeso());
                in = bot.getTrade().getMeso();
            }
        }
        assertTrue(in > 0 && in <= 12_000 || bot.getTrade() == null, "the agreed mesos went in: " + in + " " + botLines());
    }

    // ---- c. "show spear" ----

    /** The seller bot puts the spear in on the first ask, says three different lines for show / show / show me\, and the price once. */
    @Test
    void showPlacesTheItemOnTheFirstAskAndNeverRepeatsALineOrThePrice() {
        Equip spear = equip(SPEAR);
        bot.getInventory(InventoryType.EQUIP).addItem(spear);
        market.sells = List.of(new BotMarket.Offer(spear, 1, 2_900, 2_000));
        market.price = it -> new BotTrade.Band(2_000, 2_900);
        market.interest = (b, o) -> o.side() == Side.BUY && o.target().fits(SPEAR) ? new BotMarket.Interest(Side.SELL, spear, SPEAR, 1, 2_900, 2_000) : null;
        open();
        tell("show spear");
        assertEquals(1, bot.getTrade().getItems().size(), "placed on the first ask: " + botLines());
        tell("show");
        tell("show me\\");
        List<String> lines = botLines();
        assertEquals(lines.size(), lines.stream().distinct().count(), "no line twice: " + lines);
        assertTrue(lines.stream().filter(l -> l.matches(".*2(,?900|\\.9k).*")).count() <= 1, "price said once: " + lines);
        assertEquals(1, bot.getTrade().getItems().size());
        assertTrue(lines.stream().noneMatch(l -> l.equals(l.toUpperCase()) && l.matches(".*[A-Z]{4,}.*")), "no shouting in the window: " + lines);
    }

    // ---- d. "pm me" ----

    /** A free bot next to the player answers his map-chat ad in map chat (never a whisper, never "pm me"), and a whisper in the whisper. */
    @Test
    void aBotNextToTheAdvertiserNeverWhispersFirstAndRepliesInHisChannel() {
        market.interest = (b, o) -> o.side() == Side.SELL && o.target().fits(WHITE)
                ? new BotMarket.Interest(Side.BUY, new Item(WHITE, (short) 0, (short) 1), WHITE, 1, 1_000_000, 2_000_000) : null;
        me.setName("Seller");
        BotHooks.onChat(me, "S> white scroll 1m", BotBrain.Chat.MAP, null);
        for (int i = 0; i < 40; i++) {
            BotTradeChat.scan(s.self, bot, BotClock.now());
            ticks(1);
            BotClock.advance(1000);
        }
        assertEquals(0, count(SendOpcode.WHISPER), "nothing whispered to someone in the same screen: " + botLines());
        assertTrue(botLines().stream().noneMatch(l -> l.toLowerCase().contains("pm me")), botLines().toString());
        assertTrue(count(SendOpcode.CHATTEXT) > 0 || bot.getTrade() != null, "he answered in map chat or by an invite");
        int whispersBefore = count(SendOpcode.WHISPER), mapBefore = count(SendOpcode.CHATTEXT);
        BotHooks.onChat(me, "wts white scroll 1m", BotBrain.Chat.WHISPER, bot);
        assertTrue(count(SendOpcode.WHISPER) > whispersBefore, "a whisper is answered by a whisper: " + botLines());
        assertEquals(mapBefore, count(SendOpcode.CHATTEXT), "and not in the map chat");
    }

    // ---- e. final price ----

    /** Bot limit 600k, bid 300k: "900k final" gets his one final at 600k and nothing more; 300k, 550k, 600k never happens. */
    @Test
    void aFinalAboveTheLimitIsAnsweredOnceAtTheLimit() {
        market.interest = (b, o) -> new BotMarket.Interest(Side.BUY, new Item(WHITE, (short) 0, (short) 1), WHITE, 1, 300_000, 600_000);
        market.price = it -> new BotTrade.Band(300_000, 600_000);
        open();
        give(InventoryType.USE, new Item(WHITE, (short) 0, (short) 1));
        put(InventoryType.USE, me.getInventory(InventoryType.USE).findById(WHITE));
        int before = botLines().size();
        tell("900k final");
        List<String> after = botLines().subList(before, botLines().size());
        assertEquals(1, after.size(), "one answer: " + after);
        assertTrue(after.get(0).matches(".*\\b600(k|,000|000)\\b.*"), "his final is the limit: " + after);
        tell("900k");
        tell("900k final");
        ticks(2);
        assertEquals(after.size(), botLines().subList(before, botLines().size()).stream().filter(l -> l.matches(".*\\d.*")).count(), "no number after his final: " + botLines());
        assertTrue(botLines().stream().noneMatch(l -> l.matches(".*\\b55(k|,000|000)\\b.*")), "never a step in between: " + botLines());
        tell("ok");
        ticks(3);
        assertEquals(600_000, bot.getTrade() == null ? 600_000 : bot.getTrade().getMeso(), "an agreement is at 600k");
    }

    // ---- g, h. variants and substitutes ----

    /** A want with no % reads as spec "any". */
    @Test
    void aWantWithNoPercentMeansAnyVariant() {
        BotDealIntent.Reading r = BotDealIntent.read("B> scroll for gloves for att", BotDealIntent.Ctx.NONE);
        assertEquals(Slots.ANY, r.slots().spec());
    }

    /** The bot wants any glove-att scroll; the owner offers the 10% one: he prices that scroll by its own worth, never "not it". */
    @Test
    void anOfferedVariantIsCounteredAtItsOwnValue() {
        BotWorth.Quote q = BotWorth.quote(new Item(GLOVE_ATT_10, (short) 0, (short) 1), bot);
        market.interest = (b, o) -> o.side() == Side.SELL && (o.target().fits(GLOVE_ATT_10) || o.target().fits(GLOVE_ATT_60))
                ? new BotMarket.Interest(Side.BUY, new Item(GLOVE_ATT_10, (short) 0, (short) 1), GLOVE_ATT_10, 1, q.low(), q.fair()) : null;
        open();
        Item scroll = give(InventoryType.USE, new Item(GLOVE_ATT_10, (short) 0, (short) 1));
        put(InventoryType.USE, scroll);
        tell("scroll for gloves att");
        List<String> lines = botLines();
        assertTrue(lines.stream().noneMatch(l -> l.toLowerCase().contains("not it") || l.toLowerCase().contains("not buying")), "he did not refuse it: " + lines);
        long said = lines.stream().mapToLong(BotDealIntent::mesosIn).max().orElse(0);
        assertTrue(said > 0 && said <= q.high(), "a bid at that scroll's own value (" + q + "): " + lines);
        tell("ok");
        ticks(3);
        assertTrue(bot.getTrade().getMeso() > 0 && bot.getTrade().getMeso() <= q.high(), "mesos in, within its value");
    }

    /** Wanted Ilbi, offered Subi: he judges it, counters at its value or says what he wants. */
    @Test
    void anOfferedSubstituteIsPricedOrTheWantIsNamed() {
        Item subi = new Item(SUBI, (short) 0, (short) 1);
        BotWorth.Quote q = BotWorth.quote(subi, bot);
        market.wants = List.of(new BotMarket.Want(new BotOrders.Target(Set.of(ILBI), BotOrders.Cat.NONE, 0, 0, 0, null), 1, 1_000_000, 2_000_000));
        market.interest = (b, o) -> null;
        open();
        put(InventoryType.USE, give(InventoryType.USE, subi));
        tell("i got subis");
        counteredOrNamed(q, "ilbi");
    }

    /** Wanted a 60% glove att scroll, offered the 10%: same rule. */
    @Test
    void aWeakerScrollIsPricedOrTheWantIsNamed() {
        BotWorth.Quote q = BotWorth.quote(new Item(GLOVE_ATT_10, (short) 0, (short) 1), bot);
        market.wants = List.of(new BotMarket.Want(new BotOrders.Target(Set.of(GLOVE_ATT_60), BotOrders.Cat.NONE, 0, 0, 0, null), 1, 100_000, 200_000));
        market.interest = (b, o) -> null;
        open();
        put(InventoryType.USE, give(InventoryType.USE, new Item(GLOVE_ATT_10, (short) 0, (short) 1)));
        tell("got the 10% one");
        counteredOrNamed(q, "60");
    }

    private void counteredOrNamed(BotWorth.Quote offered, String wanted) {
        List<String> lines = botLines();
        assertTrue(lines.stream().noneMatch(l -> l.toLowerCase().contains("not it")), lines.toString());
        boolean named = lines.stream().anyMatch(l -> l.toLowerCase().contains(wanted));
        long said = lines.stream().mapToLong(BotDealIntent::mesosIn).max().orElse(0);
        assertTrue(named || said > 0 && said <= offered.high(), "a counter at its value (" + offered + ") or the want named: " + lines);
    }

    // ---- i. INVITE_ME is BotPlayerAsksSimTest.tradeMeOpensAWindow (disabled there) ----

    // ---- j. channel change in a deal ----

    /** His window closes by a channel change: the session lives 2 minutes, one whisper "u cc'd? still want it?", then FAILED(LEFT). */
    @Test
    void aChannelChangeKeepsTheSessionTwoMinutesThenFailsAsLeft() {
        BotDealFsm.Line line = new BotDealFsm.Line();
        line.itemId = WHITE;
        line.qty = 1;
        Session ses = new Session(1, 2);
        ses.role = Role.SELLER;
        ses.phase = Phase.SETTLE;
        ses.place = Place.WINDOW;
        ses.chan = BotTalk.Chan.TRADE;
        ses.terms = new BotDealFsm.Terms(List.of(line), 60_000, false);
        long t0 = 1_000_000;
        BotDealFsm.step(ses, Event.windowClosed(t0, Cause.CC));
        assertFalse(ses.phase == Phase.FAILED || ses.phase == Phase.DONE, "still alive after the close");
        List<Act> asked = new ArrayList<>();
        for (long t = t0 + 5_000; t < t0 + 119_000; t += 5_000) {
            asked.addAll(BotDealFsm.step(ses, Event.of(Kind.TICK, t)));
            assertFalse(ses.phase == Phase.FAILED, "alive at " + (t - t0) / 1000 + " s");
        }
        List<Act> said = asked.stream().filter(a -> a.type() == ActType.SAY && a.key() == SayKey.STILL_WANT).toList();
        assertEquals(1, said.size(), "one question");
        assertEquals(BotTalk.Chan.WHISPER, said.get(0).chan());
        BotDealFsm.step(ses, Event.of(Kind.TICK, t0 + 121_000));
        assertEquals(Phase.FAILED, ses.phase);
        assertEquals(Fail.LEFT, ses.failed);
    }
}
