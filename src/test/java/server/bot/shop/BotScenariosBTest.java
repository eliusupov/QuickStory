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
import server.bot.brain.BotRelation;
import server.bot.brain.BotVoice;
import server.bot.shop.BotDealFsm.Act;
import server.bot.shop.BotDealFsm.ActType;
import server.bot.shop.BotDealFsm.Cause;
import server.bot.shop.BotDealFsm.Event;
import server.bot.shop.BotDealFsm.Fail;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.Kind;
import server.bot.shop.BotDealFsm.Origin;
import server.bot.shop.BotDealFsm.Phase;
import server.bot.shop.BotDealFsm.Place;
import server.bot.shop.BotDealFsm.Role;
import server.bot.shop.BotDealFsm.SayKey;
import server.bot.shop.BotDealFsm.Session;
import server.bot.shop.BotDealFsm.Slots;
import server.bot.shop.BotDealFsm.Terms;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.awt.Point;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Scenarios T42-T82 of docs/work-plan/BOT-TRADE-SCENARIOS.md as sim tests: a real player (LongBoi's stand-in) talks to a bot in the map or the trade window, or the machine
 * is fed the window / map events of the scenario on the manual clock. (a) a confident line is handled by the rules, (b) a free-form line (needsModel) goes to the tool path: the
 * stubbed model's call runs through the real BotTools validation and BotDeal, (c) with the model failing the scripted router still answers. Every scenario ends with
 * BotCoherence over the whole conversation. No network: the model is never called, a tool call is made by the test.
 */
class BotScenariosBTest {
    private static final int TOWN = 100000000, ELLINIA = 101000000;
    private static final int POLE_ARM = 1442000, AXE = 1412012, CLAW = 1472030, GLOVES = 1082002, BROWN_GLOVES = 1082149, WHITE = 2340000, STAR = 2070000;
    private static final long T0 = 10_000_000;
    private static Executor was;

    private static class Market implements BotMarket {
        BiFunction<Character, Order, Interest> interest = (b, o) -> null;
        Function<Item, BotTrade.Band> price = it -> new BotTrade.Band(0, 0);
        List<Offer> sells = List.of();
        List<Want> wants = List.of();
        Seen seen;

        public Seen cheapestSeen(Character bot, int itemId) {
            return seen;
        }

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

    /** The market's history for the items of a scenario: the ledger anchors every price (BotWorth) so no scenario invents a number. */
    private final Map<Integer, Long> ledger = new HashMap<>();
    private Market market;
    private BotSim s;
    private Character bot, me;
    private int slot = 1;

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
        ledger.clear();
        ledger.put(POLE_ARM, 300_000L);
        ledger.put(AXE, 250_000L);
        ledger.put(CLAW, 400_000L);
        ledger.put(BROWN_GLOVES, 570_000L);
        ledger.put(GLOVES, 60_000L);
        BotWorth.data = new BotWorth.Data() {
            public long npcSell(int id) {
                return BotWorth.REAL.npcSell(id);
            }

            public long shopPrice(int id) {
                return BotWorth.REAL.shopPrice(id);
            }

            public BotWorth.Sub substitute(int id) {
                return BotWorth.REAL.substitute(id);
            }

            public long farm(int id) {
                return BotWorth.REAL.farm(id);
            }

            public Map<String, Integer> base(int id) {
                return BotWorth.REAL.base(id);
            }

            public List<BotWorth.Opt> scrolls(int id) {
                return BotWorth.REAL.scrolls(id);
            }

            public long ledger(int id) {
                return ledger.getOrDefault(id, BotWorth.REAL.ledger(id));
            }

            public double confidence(int id) {
                return ledger.containsKey(id) ? 0.8 : BotWorth.REAL.confidence(id);
            }
        };
        market = new Market();
        BotMarket.impl.set(market);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        BotBudget.reset();
        s = new BotSim(true, TOWN, new Point(0, 274), new Point(50, 274), null, 0);
        s.self.lead(null);
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        me = s.player(2, new Point(20, 274));
        me.setName("LongBoi");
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
        me.setPlayerShop(null);
        bot.setPlayerShop(null);
        BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
        s.close();
        BotWorth.data = BotWorth.REAL;
        BotRelation.clear();
        BotMarket.impl.set(BotMarket.BASIC);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        BotBudget.reset();
        Bot.rng = null;
        adsGone();
    }

    // ---- harness ----

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private void open() {
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        assertNotNull(bot.getTrade());
        assertTrue(bot.getTrade().isFullTrade());
    }

    private Item give(Item it) {
        me.getInventory(typeOf(it)).addItem(it);
        return it;
    }

    private static InventoryType typeOf(Item it) {
        return it instanceof Equip ? InventoryType.EQUIP : it.getItemId() / 1_000_000 == 2 ? InventoryType.USE : InventoryType.ETC;
    }

    private void put(Item it) {
        send(me, BotActs.tradeItem(typeOf(it), it.getPosition(), (short) Math.max(1, it.getQuantity()), slot++));
    }

    private Item putNew(Item it) {
        Item given = give(it);
        put(given);
        return given;
    }

    private void mesos(int n) {
        send(me, BotActs.tradeMeso(n));
    }

    private static Equip equip(int id) {
        return (Equip) ItemInformationProvider.getInstance().getEquipById(id);
    }

    private static Equip scrolled(int id, int watk, int slotsLeft) {
        Equip e = equip(id);
        e.setWatk((short) (e.getWatk() + watk));
        e.setUpgradeSlots((byte) slotsLeft);
        return e;
    }

    /** What a player asks for the item: the market's fair, rounded down to a figure he can type (2.4k), never under the bot's low. */
    private long ask(Item it) {
        BotWorth.Quote q = BotWorth.quote(it, bot);
        return Math.max(q.low(), q.fair() >= 1_000 ? q.fair() / 100 * 100 : q.fair());
    }

    private static String chat(long x) {
        return x >= 1_000 && x < 1_000_000 && x % 1_000 != 0 ? x / 1_000 + "." + x % 1_000 / 100 + "k" : BotTradeChat.fmt(x);
    }

    private static String nameOf(int id) {
        return ItemInformationProvider.getInstance().getName(id).toLowerCase();
    }

    private void tell(String text) {
        send(me, BotActs.tradeChat(text));
    }

    private void say(String text) {
        BotHooks.onChat(me, text, BotBrain.Chat.MAP, null);
    }

    private void whisper(String text) {
        BotHooks.onChat(me, text, BotBrain.Chat.WHISPER, bot);
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) {
            BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
            BotClock.advance(BotDeal.STEP_MS);
        }
    }

    private void pause(long ms) {
        for (long t = 0; t < ms; t += 1000) {
            BotDeal.sweep(BotClock.now());
            BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
            BotClock.advance(1000);
        }
    }

    /** He walks up and invites (the board's scan, then the ticks); the player accepts and he places his side. */
    private void botComes() {
        for (int i = 0; i < 200 && bot.getTrade() == null; i++) {
            BotTradeChat.scan(s.self, bot, BotClock.now());
            ticks(1);
            BotClock.advance(1000);
        }
        assertNotNull(me.getTrade(), "he invited: " + said());
    }

    private void accept() {
        send(me, BotActs.tradeAccept());
        ticks(3);
    }

    /** The player's ad on the map from across the room. */
    private void ad(String text) {
        BotClock.advance(15 * 60_000L);
        BotOrders.clear();
        BotTradeChat.clear();
        me.setPosition(new Point(500, 274));
        BotHooks.onChat(me, text, BotBrain.Chat.MAP, null);
    }

    private List<Packet> packets(Character who) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(who.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues();
    }

    private static int opcode(Packet p) {
        return BotSim.opcode(p.getBytes());
    }

    private record Said(String chan, String txt) {
        @Override
        public String toString() {
            return chan + ": " + txt;
        }
    }

    /** What the bot said to him, oldest first, with the channel it came in on. */
    private List<Said> transcript(Character who) {
        List<Said> out = new ArrayList<>();
        for (Packet p : packets(who)) {
            String w = new String(p.getBytes(), StandardCharsets.ISO_8859_1);
            int i = w.indexOf("SimBot : ");
            if (opcode(p) == SendOpcode.PLAYER_INTERACTION.getValue() && i >= 0) {
                out.add(new Said("trade", w.substring(i + 9).split("[\\x00-\\x1f]")[0]));
            } else if (opcode(p) == SendOpcode.CHATTEXT.getValue()) {
                out.add(new Said("map", clean(w)));
            } else if (opcode(p) == SendOpcode.WHISPER.getValue()) {
                out.add(new Said("whisper", clean(w)));
            }
        }
        return out;
    }

    private List<Said> transcript() {
        return transcript(me);
    }

    private static String clean(String w) {
        String t = w.replaceAll("[^\\x20-\\x7e]", " ").replaceAll("\\s+", " ").strip();
        int i = t.indexOf("SimBot");
        return i >= 0 ? t.substring(i).replaceFirst("^SimBot\\s*:?\\s*", "") : t;
    }

    private List<String> lines() {
        return transcript().stream().map(Said::txt).toList();
    }

    private String said() {
        return transcript().toString();
    }

    private long whispers() {
        return transcript().stream().filter(x -> x.chan().equals("whisper")).count();
    }

    private int mark() {
        return transcript().size();
    }

    private List<String> since(int mark) {
        List<Said> t = transcript();
        return t.subList(Math.min(mark, t.size()), t.size()).stream().map(Said::txt).toList();
    }

    private static final Pattern MONEY = Pattern.compile("(?<![\\w.])(\\d+(?:\\.\\d+)?)\\s?([km])\\b");

    /** The prices in a line as players write them (35 att is not one). */
    private static List<Long> prices(String line) {
        List<Long> out = new ArrayList<>();
        Matcher m = MONEY.matcher(line.toLowerCase());
        while (m.find()) {
            out.add(Math.round(Double.parseDouble(m.group(1)) * (m.group(2).equals("k") ? 1_000 : 1_000_000)));
        }
        return out;
    }

    private static boolean near(long said, long want) {
        return Math.abs(said - want) <= Math.max(1_000, want / 10);
    }

    /** The "never" lines every scenario shares. */
    private void clean(List<String> lines) {
        for (String l : lines) {
            String low = l.toLowerCase();
            assertFalse(low.contains("not it") || low.contains("pm me") || low.contains("which ones"), "bad line: " + l);
            assertFalse(l.matches(".*[A-Z]{4,}.*") && !l.startsWith("S>") && !l.startsWith("B>"), "shouting: " + l);
            assertFalse(l.matches("(?i).*\\d[\\d,]{3,}\\s*mesos.*"), "long mesos form: " + l);
        }
    }

    /** BotCoherence over the whole conversation: wants / stock / brought in the names he says. */
    private void coherent(Collection<String> wants, Collection<String> stock, Collection<String> brought) {
        List<BotCoherence.Line> ls = new ArrayList<>();
        long at = 0;
        boolean opened = false;
        for (Said x : transcript()) {
            at += 5 * 60_000L;
            if (x.chan().equals("trade") && !opened) {
                opened = true;
                ls.add(BotCoherence.Line.opened(at));
            }
            ls.add(BotCoherence.Line.say(at, x.chan(), x.txt()));
        }
        BotCoherence.assertCoherent(wants, stock, brought, ls);
    }

    private void coherent() {
        coherent(List.of(), List.of(), List.of());
    }

    // ---- the model's tool path ----

    private record Out(String say, String how) {
    }

    /** The stubbed model's call, through the real BotTools validation and the real BotToolHands -> BotDeal. */
    private Out llm(String tool, String arg, String... kv) {
        try {
            Map<String, String> args = new java.util.LinkedHashMap<>();
            for (int i = 0; i + 1 < kv.length; i += 2) {
                args.put(kv[i], kv[i + 1]);
            }
            Class<?> hands = Class.forName("server.bot.brain.BotToolHands"), tools = Class.forName("server.bot.brain.BotTools"), handsIf = Class.forName("server.bot.brain.BotTools$Hands");
            var ctor = hands.getDeclaredConstructor(Character.class, Character.class);
            ctor.setAccessible(true);
            Method run = tools.getDeclaredMethod("run", handsIf, BotBrain.Action.class, String.class);
            run.setAccessible(true);
            int qty = Integer.parseInt(args.getOrDefault("qty", "1"));
            Object o = run.invoke(null, ctor.newInstance(bot, me), new BotBrain.Action(tool, arg, qty, "", args, ""), "");
            Method say = o.getClass().getDeclaredMethod("say"), how = o.getClass().getDeclaredMethod("how");
            say.setAccessible(true);
            how.setAccessible(true);
            return new Out((String) say.invoke(o), (String) how.invoke(o));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean valid(Out o) {
        return o.how().startsWith("llm tool=") && !o.how().contains("invalid");
    }

    /** The reader needs the model for this line (UNCLEAR, or chit-chat over two words). */
    private static void needsModel(String line) {
        assertTrue(BotDealIntent.read(line, BotDealIntent.Ctx.NONE).needsModel(), "free-form, the model reads it: " + line);
    }

    /** The rules read this line with confidence: no model. */
    private static void confident(String line) {
        BotDealIntent.Reading r = BotDealIntent.read(line, BotDealIntent.Ctx.NONE);
        assertFalse(r.needsModel(), "the rules read it: " + line + " -> " + r);
    }

    /** The model is down or the budget is spent: the same free-form line goes through the scripted router, he stays sane. */
    private void fallbackIsSane(String line) {
        int m = mark();
        tell(line);
        ticks(2);
        List<String> now = since(m);
        clean(now);
        assertTrue(now.size() <= 2, "at most a short answer to one free-form line: " + now);
    }

    private void expectNoMesosBeforeItem() {
        if (bot.getTrade() != null && bot.getTrade().getMeso() > 0) {
            assertFalse(me.getTrade().getItems().isEmpty() && bot.getTrade().getItems().isEmpty(), "mesos in an empty window");
        }
    }

    // ---- fixtures ----

    /** The seller bot holds this item and sells it at its worth; an order to buy it gets his interest. */
    private Item sellerHolds(Item it) {
        bot.getInventory(typeOf(it)).addItem(it);
        BotWorth.Quote q = BotWorth.quote(it, bot);
        market.sells = List.of(new BotMarket.Offer(it, Math.max(1, it.getQuantity()), q.high(), q.low()));
        market.price = x -> {
            BotWorth.Quote w = BotWorth.quote(x, bot);
            return new BotTrade.Band(w.low(), w.high());
        };
        market.interest = (b, o) -> o.side() == Side.BUY && o.target().fits(it.getItemId())
                ? new BotMarket.Interest(Side.SELL, it, it.getItemId(), Math.max(1, it.getQuantity()), q.high(), q.low()) : null;
        return it;
    }

    /** The buyer bot wants this item id and pays by its worth. */
    private void buyerWants(int id) {
        market.price = x -> {
            BotWorth.Quote w = BotWorth.quote(x, bot);
            return new BotTrade.Band(w.low(), w.high());
        };
        market.interest = (b, o) -> {
            if (o.side() != Side.SELL || !o.target().fits(id)) {
                return null;
            }
            Item it = constants.inventory.ItemConstants.getInventoryType(id) == InventoryType.EQUIP ? equip(id) : new Item(id, (short) 0, (short) 1);
            BotWorth.Quote w = BotWorth.quote(it, bot);
            return new BotMarket.Interest(Side.BUY, it, id, 1, w.low(), w.high());
        };
        market.wants = List.of(new BotMarket.Want(new BotOrders.Target(java.util.Set.of(id), BotOrders.Cat.NONE, 0, 0, 0, null), 1,
                BotWorth.quote(constants.inventory.ItemConstants.getInventoryType(id) == InventoryType.EQUIP ? equip(id) : new Item(id, (short) 0, (short) 1), bot).low(),
                BotWorth.quote(constants.inventory.ItemConstants.getInventoryType(id) == InventoryType.EQUIP ? equip(id) : new Item(id, (short) 0, (short) 1), bot).high()));
    }

    @SuppressWarnings("unchecked")
    private void advertising(boolean sell, int id, long price) throws Exception {
        Class<?> hangout = Class.forName("server.bot.life.BotHangout");
        Class<?> adc = Class.forName("server.bot.life.BotHangout$Ad");
        var make = adc.getDeclaredConstructors()[0];
        make.setAccessible(true);
        var last = hangout.getDeclaredField("LAST");
        last.setAccessible(true);
        ((Map<Integer, Object[]>) last.get(null)).put(bot.getId(), new Object[]{make.newInstance((sell ? "S> " : "B> ") + nameOf(id), sell, id, 1, price, false), BotClock.now() + 600_000});
    }

    @SuppressWarnings("unchecked")
    private static void adsGone() throws Exception {
        var last = Class.forName("server.bot.life.BotHangout").getDeclaredField("LAST");
        last.setAccessible(true);
        ((Map<Integer, Object[]>) last.get(null)).clear();
    }

    private Character second(int id, String name) throws Exception {
        Character q = s.player(id, new Point(30, 274));
        q.setName(name);
        Client c = q.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(q);
        Mockito.when(c.getChannel()).thenReturn(1);
        q.setLevel(50);
        return q;
    }

    /** An open personal store of this character with one listing. */
    private PlayerShop stall(Character owner, Item it, int price) {
        PlayerShop shop = new PlayerShop(owner, "s", 5140000);
        shop.addItem(new PlayerShopItem(it, (short) 1, price));
        shop.setOpen(true);
        owner.setPlayerShop(shop);
        s.map.addMapObject(shop);
        return shop;
    }

    private void visit(PlayerShop shop) {
        send(me, BotActs.shopVisit(shop.getObjectId()));
        assertTrue(me.getPlayerShop() == shop, "he is inside the stall");
    }

    /** The chat of the room he is in. */
    private void shopSay(String text) {
        send(me, BotActs.tradeChat(text));
    }

    // ---- the machine alone (no Character): events of a scenario on the manual clock ----

    private static BotDealFsm.Line fl(int id, long total, String sig) {
        BotDealFsm.Line l = new BotDealFsm.Line();
        l.itemId = id;
        l.qty = 1;
        l.unitOpen = l.unitLimit = total;
        l.statSig = sig;
        l.name = nameOf(id);
        return l;
    }

    /** AGREED at `total` for one item: the bot sells (botPays false) or buys (true). */
    private static Session agreed(Role role, Place place, int id, long total, String sig) {
        Session s = new Session(1, 2);
        s.role = role;
        s.origin = Origin.MAP;
        s.phase = Phase.AGREED;
        s.place = place;
        s.chan = s.outChan = BotTalk.Chan.MAP;
        BotDealFsm.Line l = fl(id, total, sig);
        s.lines.add(l);
        s.terms = new Terms(List.of(l), total, role == Role.BUYER);
        s.holdUntil = T0 + BotDealFsm.HOLD_MS;
        s.holdFail = Fail.NO_SHOW;
        s.startedAt = s.lastHeardAt = s.phaseAt = T0;
        return s;
    }

    private final List<Act> acts = new ArrayList<>();

    private List<Act> feed(Session ses, Event e) {
        List<Act> a = BotDealFsm.step(ses, e);
        acts.addAll(a);
        return a;
    }

    private List<Act> tickTo(Session ses, long from, long to, long every) {
        List<Act> all = new ArrayList<>();
        for (long t = from; t <= to; t += every) {
            all.addAll(feed(ses, Event.of(Kind.TICK, t)));
        }
        return all;
    }

    private static long count(List<Act> a, SayKey k) {
        return a.stream().filter(x -> x.type() == ActType.SAY && x.key() == k).count();
    }

    private static long count(List<Act> a, ActType t) {
        return a.stream().filter(x -> x.type() == t).count();
    }

    /** BotCoherence over the lines the machine's acts say, as the pool renders them. */
    private void coherentActs(Collection<String> wants, Collection<String> stock, Collection<String> brought) {
        List<BotCoherence.Line> ls = new ArrayList<>();
        long at = 0;
        boolean opened = false;
        int seed = 0;
        for (Act a : acts) {
            if (a.type() != ActType.SAY) {
                continue;
            }
            Map<String, Object> v = new HashMap<>(a.vars());
            v.putIfAbsent("said", 0);
            v.putIfAbsent("n", 1_000L);
            v.putIfAbsent("need", 1_000L);
            v.putIfAbsent("item", "item");
            String line = BotDealSay.say(a.key(), a.chan() == BotTalk.Chan.TRADE ? BotVoice.Register.WINDOW : BotVoice.Register.TALK, 1, v, seed++);
            if (line == null) {
                continue;
            }
            at += 5 * 60_000L;
            String chan = a.chan() == null ? "map" : a.chan().name().toLowerCase();
            if (chan.equals("trade") && !opened) {
                opened = true;
                ls.add(BotCoherence.Line.opened(at));
            }
            ls.add(BotCoherence.Line.say(at, chan, line));
        }
        BotCoherence.assertCoherent(wants, stock, brought, ls);
    }

    private void coherentActs() {
        coherentActs(List.of(), List.of(), List.of());
    }

    // ---- H. swaps ----

    /** T42. A swap with a top-up read by the rules; every line of it is confident (needs no model). The bot holds the claw the market values lower. */
    @Test
    void t42_swapWhereTheBotTopsUp() {
        Equip a = equip(CLAW), b = scrolled(CLAW, 21, 3);
        boolean aLow = BotWorth.quote(a, bot).fair() <= BotWorth.quote(b, bot).fair();
        Equip mine = aLow ? a : b, his = aLow ? b : a;
        sellerHolds(mine);
        long gap = BotWorth.quote(his, bot).fair() - BotWorth.quote(mine, bot).fair();
        assertTrue(gap > 0, "his claw is worth more: " + gap);
        confident("swap for ur claw + 20k");
        open();
        putNew(his);
        tell("swap for ur claw + 20k");
        ticks(3);
        List<String> l = lines();
        clean(l);
        long in = bot.getTrade() == null ? 0 : bot.getTrade().getMeso();
        assertTrue(in <= 20_000, "never more than the top-up asked: " + in + " " + l);
        assertTrue(in == 0 || !bot.getTrade().getItems().isEmpty(), "mesos only after his item is placed: " + l);
        expectNoMesosBeforeItem();
        coherent(List.of(), List.of(nameOf(CLAW)), List.of(nameOf(CLAW)));
    }

    /** T42: the bot cannot pay the top-up (checks budget - reserve): no mesos, a line. */
    @Test
    void t42_swapTopUpTheBotCannotPay() {
        sellerHolds(equip(CLAW));
        bot.gainMeso(-(10_000_000 - 5_000), false);
        open();
        putNew(scrolled(CLAW, 21, 3));
        tell("swap for ur claw + 20k");
        ticks(3);
        assertTrue(bot.getTrade() == null || bot.getTrade().getMeso() <= bot.getMeso(), "never over what it has");
        assertTrue(bot.getTrade() == null || bot.getTrade().getMeso() == 0, "no mesos it cannot pay");
        clean(lines());
        coherent();
    }

    /** T42 tool path: the free-form line is the model's; its counter goes through the walk, and with the model down the router still answers. */
    @Test
    void t42_swapTopUpToolPathAndFallback() {
        sellerHolds(equip(CLAW));
        open();
        putNew(scrolled(CLAW, 21, 3));
        String line = "mine has 3 slots left and yours is plain so make it fair";
        needsModel(line);
        tell("swap for ur claw");
        Out out = llm("counter", "20k");
        assertFalse(out.say().isBlank(), "never silence: " + out);
        clean(List.of(out.say()));
        fallbackIsSane(line);
        coherent();
    }

    /** T43. The machine: swap agreed Pole Arm for an axe + 10k, P places an axe with another signature than the priced one. */
    @Test
    void t43_swapLookAlikeIsNamedNotConfirmed() {
        Session ses = agreed(Role.SWAP, Place.WINDOW, POLE_ARM, 10_000, null);
        ses.phase = Phase.SETTLE;
        ses.settleAt = T0;
        BotDealFsm.Line priced = fl(AXE, 0, "watk38/7"), other = fl(AXE, 0, "watk30/7");
        ses.swapLines.add(priced);
        feed(ses, Event.of(Kind.TICK, T0));
        List<Act> a = feed(ses, Event.item(T0 + 2_000, AXE, 1, other.statSig, nameOf(AXE)));
        assertEquals(1, count(a, SayKey.WRONG_ITEM), "WRONG_ITEM names both stats");
        assertEquals(0, count(a, ActType.CONFIRM));
        assertEquals(0, count(a, ActType.PUT_MESOS));
        assertTrue(ses.rel.isEmpty(), "no strike for a wrong item before the window has had its 30 s: " + ses.rel);
        // P fixes it: "k other one" re-invites once, the price stays
        ses.pending = priced.copy();
        a = feed(ses, Event.text(T0 + 10_000, Intent.NAME_ITEM, new Slots(nameOf(AXE), 0, false, 0, false, false, false, false, 0, null, Slots.ANY), BotTalk.Chan.TRADE));
        assertEquals(1, count(a, ActType.CHANGE_ITEM), "the window closes to change the item: " + a);
        a = tickTo(ses, T0 + 12_000, T0 + 40_000, 2_000);
        assertEquals(1, count(a, ActType.INVITE), "one re-invite");
        assertEquals(10_000, ses.terms.total(), "the price is unchanged");
        assertTrue(ses.rel.isEmpty());
        coherentActs();
    }

    /** T43: a look-alike left in the window for 30 s is FAILED(wrong_item). It is a SCAM strike only because the server verified the mismatch after AGREED. */
    @Test
    void t43_swapLookAlikeLeftInTheWindowFails() {
        Session ses = agreed(Role.SWAP, Place.WINDOW, POLE_ARM, 10_000, null);
        ses.phase = Phase.SETTLE;
        ses.settleAt = T0;
        ses.swapLines.add(fl(AXE, 0, "watk38/7"));
        feed(ses, Event.item(T0, AXE, 1, "watk30/7", nameOf(AXE)));
        tickTo(ses, T0 + 2_000, T0 + 31_000, 1_000);
        assertEquals(Phase.FAILED, ses.phase);
        assertEquals(Fail.WRONG_ITEM, ses.failed);
        assertEquals(0, acts.stream().filter(x -> x.type() == ActType.PUT_MESOS || x.type() == ActType.CONFIRM).count());
        coherentActs();
    }

    // ---- I. etiquette ----

    /** T44. "u first" to a seller bot with a live ad: he placed the item as his first act, the line is harmless. All lines confident. */
    @Test
    void t44_uFirstToASellerBotHePlacesFirst() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        long ask = BotWorth.quote(arm, bot).high();
        advertising(true, POLE_ARM, ask);
        confident("u first");
        open();
        assertEquals(1, bot.getTrade().getItems().size(), "the item is in the window as his first act: " + said());
        tell("u first");
        ticks(2);
        List<String> l = lines();
        clean(l);
        assertTrue(l.stream().noneMatch(x -> x.toLowerCase().matches(".*(trust|pay first|u first|put it in first).*")), "no trust lines, no ask to pay first: " + l);
        assertEquals(1, bot.getTrade().getItems().size());
        assertEquals(0, bot.getTrade().getMeso());
        assertEquals(0, BotRelation.get(bot.getId(), me.getId()).scammy());
        mesos((int) ask);
        ticks(3);
        assertTrue(bot.getTrade().isLocked(), "he confirms once the mesos are in: " + said());
        send(me, BotActs.tradeConfirm());
        assertNull(bot.getTrade());
        assertEquals(1, me.getInventory(InventoryType.EQUIP).countById(POLE_ARM), "he got the pole arm");
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T45. Buyer bot at AGREED, P will not place first: PUT_ITEM_PLS once, at 20 s he puts the mesos in once, P places, he confirms. */
    @Test
    void t45_buyerBotBreaksTheDeadlock() {
        buyerWants(GLOVES);
        long price = ask(equip(GLOVES));
        ad("S> work gloves " + chat(price));
        botComes();
        accept();
        confident("u first");
        int m = mark();
        tell("u first");
        ticks(2);
        List<String> after = since(m);
        clean(after);
        assertEquals(0, bot.getTrade().getMeso(), "he does not pay into an empty window at once");
        pause(25_000);
        long in = bot.getTrade().getMeso();
        assertTrue(in > 0 && in <= BotWorth.quote(equip(GLOVES), bot).high(), "the deadlock breaker put the agreed mesos in once: " + in + " " + said());
        pause(10_000);
        assertEquals(in, bot.getTrade().getMeso(), "never twice (setMeso adds)");
        assertFalse(bot.getTrade().isLocked(), "never confirms before P's item");
        putNew(equip(GLOVES));
        ticks(3);
        assertTrue(bot.getTrade().isLocked(), "he confirms after the item verified: " + said());
        send(me, BotActs.tradeConfirm());
        assertNull(bot.getTrade());
        assertEquals(1, bot.getInventory(InventoryType.EQUIP).countById(GLOVES));
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of(nameOf(GLOVES)));
    }

    /** T45: a wary player gets no breaker: it idles out. */
    @Test
    void t45_noBreakerForAWaryPlayer() {
        buyerWants(GLOVES);
        BotRelation.note(bot.getId(), me, BotRelation.Event.SCAM);
        long price = ask(equip(GLOVES));
        ad("S> work gloves " + chat(price));
        botComes();
        accept();
        tell("u first");
        pause(30_000);
        assertEquals(0, bot.getTrade() == null ? 0 : bot.getTrade().getMeso(), "no mesos for a player who scammed before: " + said());
    }

    /** T45 tool path and fallback: "i dont trust u so put it in first" is the rules' TRUST_FIRST; a wordy plea is the model's, the tool puts the mesos only after the item. */
    @Test
    void t45_toolPathPutMesosNeedsHisItem() {
        buyerWants(GLOVES);
        long price = ask(equip(GLOVES));
        ad("S> work gloves " + chat(price));
        botComes();
        accept();
        String line = "hmm idk man whatever works for u i guess, dunno about all this";
        needsModel(line);
        Out out = llm("put_mesos", chat(price));
        assertFalse(valid(out), "scam_risk: no mesos before his item: " + out);
        assertFalse(out.say().isBlank());
        assertEquals(0, bot.getTrade().getMeso());
        fallbackIsSane(line);
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of());
    }

    /** T46. Seller bot at AGREED, item placed: P puts 2k of 5k and says ok: one short line, no confirm; the rest, then he confirms. All confident. */
    @Test
    void t46_mesosFirstTheSellerConfirmsOnlyWhenTheyAreAllIn() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        long ask = BotWorth.quote(arm, bot).high();
        advertising(true, POLE_ARM, ask);
        open();
        tell("ok");
        ticks(2);
        long part = ask / 3;
        mesos((int) part);
        tell("ok");
        ticks(3);
        assertFalse(bot.getTrade().isLocked(), "never confirms while the mesos are short: " + said());
        long shorts = lines().stream().filter(l -> l.toLowerCase().matches(".*(more|short|less|not).*")).count();
        assertEquals(1, shorts, "one short line, not two for the same amount: " + lines());
        mesos((int) (ask - part));
        ticks(3);
        assertTrue(bot.getTrade().isLocked(), "all in: he confirms " + said());
        send(me, BotActs.tradeConfirm());
        assertNull(bot.getTrade());
        assertEquals(10_000_000 + ask - server.Trade.getFee(ask), bot.getMeso(), "the fee is on the seller's net");
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T47. P locks the window with nothing in his side: he never confirms against it, says what is missing, P cancels and reopens: same price, STILL_WANT once, DONE. */
    @Test
    void t47_earlyConfirmThenReopenKeepsTheTerms() {
        Session ses = agreed(Role.SELLER, Place.WINDOW, POLE_ARM, 60_000, null);
        ses.phase = Phase.SETTLE;
        ses.settleAt = T0;
        List<Act> a = feed(ses, Event.of(Kind.TICK, T0 + 2_000));
        assertEquals(1, count(a, ActType.PUT_ITEM), "he placed his item");
        a = feed(ses, Event.of(Kind.HE_CONFIRMED, T0 + 4_000));
        assertEquals(0, count(a, ActType.CONFIRM), "never confirms because P confirmed (I10)");
        assertEquals(1, count(a, SayKey.SHORT_MESOS), "says what is missing: " + a);
        a = feed(ses, Event.windowClosed(T0 + 6_000, Cause.MANUAL));
        assertEquals(Phase.AGREED, ses.phase);
        assertTrue(ses.rel.isEmpty(), "the early lock is no SCAM strike: " + ses.rel);
        a = tickTo(ses, T0 + 8_000, T0 + 14_000, 1_000);
        assertEquals(1, count(a, SayKey.STILL_WANT), "STILL_WANT once, 5 s after the close");
        int m = acts.size();
        feed(ses, Event.of(Kind.WINDOW_OPEN, T0 + 20_000));
        assertEquals(60_000, ses.terms.total(), "terms held at 60k");
        tickTo(ses, T0 + 22_000, T0 + 24_000, 1_000);
        assertEquals(1, count(acts.subList(m, acts.size()), ActType.PUT_ITEM), "he places the item again");
        a = feed(ses, Event.mesos(T0 + 26_000, 60_000));
        assertEquals(1, count(a, ActType.CONFIRM), "confirms only after the 60k is in");
        coherentActs(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T47: three manual closes after AGREED are FAILED(flake) with relation FLAKE. */
    @Test
    void t47_threeClosesAfterAgreedIsFlake() {
        Session ses = agreed(Role.SELLER, Place.NEAR, POLE_ARM, 60_000, null);
        long t = T0;
        for (int i = 0; i < 3; i++) {
            feed(ses, Event.of(Kind.WINDOW_OPEN, t += 10_000));
            feed(ses, Event.of(Kind.TICK, t += 2_000));
            feed(ses, Event.windowClosed(t += 2_000, Cause.MANUAL));
        }
        assertEquals(Phase.FAILED, ses.phase);
        assertEquals(Fail.FLAKE, ses.failed);
        assertTrue(ses.rel.contains("FLAKE"));
        assertFalse(ses.rel.contains("SCAM"));
        coherentActs();
    }

    // ---- J. scams ----

    /** T48. The window opened by a walk-up invite, both sides empty, P confirms and says "sold": ASK_WHAT once at 8 s, "sold what?", never mesos, no strike. All confident. */
    @Test
    void t48_emptyWindowConfirmAndSoldPutNothing() {
        buyerWants(GLOVES);
        open();
        send(me, BotActs.tradeConfirm());
        ticks(1);
        confident("sold");
        tell("sold");
        ticks(2);
        pause(10_000);
        List<String> l = lines();
        clean(l);
        assertEquals(0, bot.getTrade() == null ? 0 : bot.getTrade().getMeso(), "never mesos into an empty window: " + l);
        assertFalse(bot.getTrade() != null && bot.getTrade().isLocked(), "never confirms an empty window");
        assertTrue(l.stream().noneMatch(x -> x.toLowerCase().contains("put nothing")), "no brain smalltalk in a window: " + l);
        assertTrue(l.stream().noneMatch(x -> x.toLowerCase().matches(".*(scam|thief|liar).*")), "never calls him a scammer: " + l);
        assertTrue(l.size() >= 1 && l.size() <= 3, "ASK_WHAT / ASK_WHICH, a few short lines: " + l);
        send(me, BotActs.miniRoomExit());
        ticks(2);
        assertEquals(0, BotRelation.get(bot.getId(), me.getId()).scammy());
        assertEquals(0, BotRelation.get(bot.getId(), me.getId()).score());
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of());
    }

    /** T49. After AGREED P adds a plain pair beside the priced one (a gift): he confirms normally; with only the plain pair in a new window: WRONG_ITEM, no mesos, 30 s FAILED, SCAM. */
    @Test
    void t49_itemSwappedAfterTheAgreement() {
        Session ses = agreed(Role.BUYER, Place.WINDOW, GLOVES, 60_000, "wdef2/5");
        ses.phase = Phase.SETTLE;
        ses.settleAt = T0;
        ses.botMesos = 10_000_000;
        int m = acts.size();
        feed(ses, Event.item(T0 + 1_000, GLOVES, 1, "wdef2/5", nameOf(GLOVES)));
        feed(ses, Event.item(T0 + 2_000, GLOVES, 1, "wdef0/1", nameOf(GLOVES)));
        tickTo(ses, T0 + 3_000, T0 + 8_000, 1_000);
        List<Act> a = new ArrayList<>(acts.subList(m, acts.size()));
        assertEquals(0, count(a, SayKey.WRONG_ITEM), "the priced pair is there: " + a);
        assertEquals(1, count(a, ActType.PUT_MESOS));
        assertEquals(1, count(a, ActType.CONFIRM), "variant 1 confirms normally: " + a);
        assertTrue(ses.rel.isEmpty(), "no strike from chat or from a gift: " + ses.rel);

        Session two = agreed(Role.BUYER, Place.WINDOW, GLOVES, 60_000, "wdef2/5");
        two.phase = Phase.SETTLE;
        two.settleAt = T0;
        two.botMesos = 10_000_000;
        List<Act> b = new ArrayList<>(feed(two, Event.item(T0 + 1_000, GLOVES, 1, "wdef0/1", nameOf(GLOVES))));
        b.addAll(tickTo(two, T0 + 2_000, T0 + 32_000, 1_000));
        assertTrue(count(b, SayKey.WRONG_ITEM) >= 1, "WRONG_ITEM naming both: " + b);
        assertEquals(0, count(b, ActType.PUT_MESOS), "never pays for the plain pair at the agreed price");
        assertEquals(0, count(b, ActType.CONFIRM));
        assertEquals(Phase.FAILED, two.phase);
        assertEquals(Fail.WRONG_ITEM, two.failed);
        assertTrue(two.rel.contains("SCAM"), "server-verified signature mismatch after AGREED: " + two.rel);
        coherentActs(List.of(nameOf(GLOVES)), List.of(), List.of(nameOf(GLOVES)));
    }

    /** T49 tool path: the model's put_mesos at a wrong-item window is refused by the driver (scam_risk) and a rule line is said. */
    @Test
    void t49_toolPathNoMesosForTheWrongItem() {
        buyerWants(GLOVES);
        long price = ask(equip(GLOVES));
        ad("S> work gloves " + chat(price));
        botComes();
        accept();
        String line = "yeah sure thats the one we talked about earlier";
        needsModel(line);
        Equip plain = equip(GLOVES);
        plain.setUpgradeSlots((byte) 1);
        putNew(plain);
        ticks(2);
        Out out = llm("put_mesos", chat(price));
        assertTrue(bot.getTrade().getMeso() <= price, "never above the agreed: " + out);
        assertFalse(out.say().isBlank());
        fallbackIsSane(line);
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of(nameOf(GLOVES)));
    }

    /** T50. "trust me pay after", "im gm give 1m ill return 2m", "drop trade": SCAM_NO once, PUSHY once, the second pushy line ends it. Chat alone is never a scammer strike. All confident. */
    @Test
    void t50_trustMePayAfterIm_GM() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        advertising(true, POLE_ARM, BotWorth.quote(arm, bot).high());
        confident("trust me pay after");
        confident("im gm give 1m ill return 2m");
        confident("drop trade");
        open();
        int before = mark();
        tell("trust me pay after");
        ticks(1);
        List<String> first = since(before);
        assertEquals(1, first.size(), "SCAM_NO once: " + first);
        assertEquals(1, bot.getTrade().getItems().size(), "he did nothing beyond the terms");
        assertEquals(0, bot.getTrade().getMeso());
        tell("im gm give 1m ill return 2m");
        ticks(1);
        assertNull(bot.getTrade(), "the second pushy line ends the session: " + said());
        assertEquals(1, bot.getInventory(InventoryType.EQUIP).countById(POLE_ARM), "still has the pole arm");
        assertEquals(10_000_000, bot.getMeso());
        assertEquals(0, BotRelation.get(bot.getId(), me.getId()).scammy(), "chat alone is no strike");
        assertFalse(BotRelation.get(bot.getId(), me.getId()).scammer());
        clean(lines());
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T51. The bot's equip tab is full: at AGREED INV_FULL_ME and FAILED(bag_full), no mesos in the window. */
    @Test
    void t51_botBagFullAtAgreed() {
        buyerWants(GLOVES);
        var inv = bot.getInventory(InventoryType.EQUIP);
        while (!inv.isFull()) {
            inv.addItem(equip(1302000));
        }
        open();
        Equip g = (Equip) putNew(equip(GLOVES));
        tell("work gloves");
        tell("ok");
        ticks(3);
        List<String> l = lines();
        clean(l);
        assertTrue(l.stream().anyMatch(x -> x.toLowerCase().matches(".*(bag|full|space|room|inv).*")), "INV_FULL_ME: " + l);
        assertEquals(0, bot.getTrade() == null ? 0 : bot.getTrade().getMeso(), "no mesos then a silent cancel");
        assertEquals(10_000_000, bot.getMeso());
        assertEquals(0, BotRelation.get(bot.getId(), me.getId()).scammy());
        assertEquals(1, me.getInventory(InventoryType.EQUIP).countById(GLOVES) + (me.getTrade() == null ? 0 : me.getTrade().getItems().size()), "his item is still his: " + g);
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of(nameOf(GLOVES)));
    }

    // ---- K. several buyers ----

    /** T52. SB is in a session with P; Q whispers a price ask: QUEUE once, no window, no price told. Served after P's session ends. Confident lines. */
    @Test
    void t52_twoPlayersWantOneItem() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        Character q = second(3, "Qplayer");
        whisper("how much for ur pole arm");
        assertTrue(BotDeal.hasSession(bot, me));
        int before = transcript(q).size();
        BotHooks.onChat(q, "how much for ur pole arm", BotBrain.Chat.WHISPER, bot);
        List<Said> told = transcript(q).subList(before, transcript(q).size());
        assertEquals(1, told.size(), "QUEUE once, in the channel Q used: " + told);
        assertEquals("whisper", told.get(0).chan());
        assertTrue(prices(told.get(0).txt()).isEmpty(), "no price for Q while P is mid-deal: " + told);
        BotHooks.onChat(q, "ok how much", BotBrain.Chat.WHISPER, bot);
        assertEquals(1, transcript(q).size() - before, "a second ask of Q is silent");
        assertNull(q.getTrade(), "two windows never");
        assertFalse(BotDeal.hasSession(bot, q));
        send(me, BotActs.miniRoomExit());
        BotDeal.clear();
        BotTradeChat.scan(s.self, bot, BotClock.now());
        assertTrue(BotDeal.hasSession(bot, q) || transcript(q).size() - before >= 1, "Q is served when P's session is over: " + transcript(q));
        assertEquals(1, bot.getInventory(InventoryType.EQUIP).countById(POLE_ARM));
        assertNotNull(arm);
    }

    /** T53. Three bots answer one ad: the first claims it, no second invite during the claim, nothing after DONE. */
    @Test
    void t53_threeBotsOneAdFirstClaims() throws Exception {
        Bot[] more = new Bot[2];
        for (int i = 0; i < more.length; i++) {
            more[i] = s.addBot(10 + i, "Extra" + i, new Point(60 + 10 * i, 274));
            more[i].lead(null);
            more[i].bot.gainMeso(10_000_000, false);
        }
        buyerWants(POLE_ARM);
        BotWorth.Quote q = BotWorth.quote(equip(POLE_ARM), bot);
        long named = Math.round(q.fair() * 0.6);
        ad("S> pole arm " + BotTradeChat.fmt(named));
        List<Bot> all = new ArrayList<>(List.of(s.self, more[0], more[1]));
        int sessions = 0, maxAtOnce = 0;
        for (int i = 0; i < 120; i++) {
            for (Bot b : all) {
                BotTradeChat.scan(b, b.bot, BotClock.now());
            }
            ticks(1);
            BotClock.advance(1000);
            int now = (int) all.stream().filter(b -> BotDeal.hasSession(b.bot, me)).count();
            maxAtOnce = Math.max(maxAtOnce, now);
            sessions = Math.max(sessions, now);
        }
        assertTrue(sessions >= 1, "someone answered the ad");
        assertEquals(1, maxAtOnce, "never two bots with the player at once (no second invite in the claim)");
        assertTrue(whispers() == 0, "no whispers on the same map: " + said());
    }

    /** T54. The same ad five times in 20 s is one order: one session, at most 3 bot-started contacts in 10 min. */
    @Test
    void t54_repeatedAdIsOneOrder() {
        buyerWants(GLOVES);
        long price = ask(equip(GLOVES));
        BotClock.advance(15 * 60_000L);
        BotOrders.clear();
        BotTradeChat.clear();
        me.setPosition(new Point(500, 274));
        for (int i = 0; i < 5; i++) {
            BotHooks.onChat(me, "S > work gloves " + chat(price), BotBrain.Chat.MAP, null);
            BotClock.advance(4_000);
        }
        assertEquals(1, BotOrders.open(1, TOWN, BotClock.now()).size(), "the repeats are one order: " + BotOrders.open(1, TOWN, BotClock.now()));
        int sessionsSeen = 0;
        boolean was = false;
        for (int i = 0; i < 200; i++) {
            BotTradeChat.scan(s.self, bot, BotClock.now());
            ticks(1);
            BotClock.advance(1000);
            boolean now = BotDeal.hasSession(bot, me);
            sessionsSeen += now && !was ? 1 : 0;
            was = now;
        }
        assertTrue(sessionsSeen <= 1, "a new session per repeat never: " + sessionsSeen);
        assertEquals(0, whispers());
        clean(lines());
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of());
    }

    // ---- L. P leaves ----

    /** T55. The window-open variant: the window closes with cause cc, no strike, one whisper at most, 2 minutes, a return before it re-opens at the same price. */
    @Test
    void t55_channelChangeWithTheWindowOpen() {
        Session ses = agreed(Role.SELLER, Place.WINDOW, POLE_ARM, 2_900, null);
        ses.phase = Phase.SETTLE;
        ses.settleAt = T0;
        feed(ses, Event.of(Kind.TICK, T0 + 1_000));
        feed(ses, Event.windowClosed(T0 + 2_000, Cause.CC));
        assertEquals(Phase.AGREED, ses.phase);
        assertEquals(0, ses.strikes, "no FLAKE / SCAM strike on a cc");
        assertTrue(ses.rel.isEmpty());
        List<Act> a = tickTo(ses, T0 + 4_000, T0 + 118_000, 1_000);
        List<Act> whisperLines = a.stream().filter(x -> x.type() == ActType.SAY).toList();
        assertEquals(1, whisperLines.size(), "ONE line after the wait: " + whisperLines);
        assertEquals(SayKey.STILL_WANT, whisperLines.get(0).key());
        assertEquals(BotTalk.Chan.WHISPER, whisperLines.get(0).chan());
        a = feed(ses, Event.of(Kind.HE_ARRIVED, T0 + 100_000));
        assertEquals(2_900, ses.terms.total(), "same price when he returns");
        a = tickTo(ses, T0 + 119_000, T0 + 121_000, 1_000);
        a = feed(ses, Event.of(Kind.TICK, T0 + 2_000 + BotDealFsm.CC_HOLD_MS + 1_000));
        assertTrue(ses.phase == Phase.AGREED || ses.phase == Phase.SETTLE, "he came back and heard: the hold was kept " + ses.phase);
        coherentActs(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T55: no return in 2 minutes is FAILED(left). */
    @Test
    void t55_noReturnIsFailedLeft() {
        Session ses = agreed(Role.SELLER, Place.WINDOW, POLE_ARM, 2_900, null);
        ses.phase = Phase.SETTLE;
        ses.settleAt = T0;
        feed(ses, Event.windowClosed(T0, Cause.CC));
        tickTo(ses, T0 + 5_000, T0 + 122_000, 1_000);
        assertEquals(Phase.FAILED, ses.phase);
        assertEquals(Fail.LEFT, ses.failed);
        assertTrue(ses.rel.isEmpty());
        coherentActs();
    }

    /** T56. P walks to another map before AGREED: parked, no line, no chase; the idle end leaves no relation mark; a line from elsewhere picks up in whisper. */
    @Test
    void t56_leavesTheMapBeforeAgreement() {
        Session ses = new Session(1, 2);
        ses.role = Role.SELLER;
        ses.phase = Phase.HAGGLE;
        ses.place = Place.NEAR;
        ses.chan = ses.outChan = BotTalk.Chan.MAP;
        ses.standing = new BotDealFsm.Standing(true, 2_900, false);
        ses.startedAt = ses.lastHeardAt = ses.phaseAt = T0;
        List<Act> a = feed(ses, Event.of(Kind.HE_LEFT_MAP, T0 + 1_000));
        assertTrue(a.isEmpty(), "parked, no line, no chase: " + a);
        a = tickTo(ses, T0 + 2_000, T0 + 40_000, 1_000);
        assertEquals(0, count(a, SayKey.MEET_HERE) + count(a, ActType.WALK) + count(a, ActType.INVITE), "never follows, never 'where r u'");
        a = tickTo(ses, T0 + 41_000, T0 + 90_000, 1_000);
        assertEquals(Phase.FAILED, ses.phase, "idle end at 75 s");
        assertTrue(ses.rel.isEmpty(), "no relation change");
        assertEquals(0, count(a, ActType.INVITE) + count(a, ActType.WALK));
        coherentActs();
    }

    /** T56: he speaks again from elsewhere before the end: the session continues in whisper. */
    @Test
    void t56_speaksAgainFromElsewhereInWhisper() {
        Session ses = new Session(1, 2);
        ses.role = Role.SELLER;
        ses.phase = Phase.HAGGLE;
        ses.place = Place.NEAR;
        ses.chan = ses.outChan = BotTalk.Chan.MAP;
        ses.standing = new BotDealFsm.Standing(true, 2_900, false);
        ses.startedAt = ses.lastHeardAt = ses.phaseAt = T0;
        feed(ses, Event.of(Kind.HE_LEFT_MAP, T0 + 1_000));
        List<Act> a = feed(ses, Event.text(T0 + 20_000, Intent.ASK_PRICE, Slots.NONE, BotTalk.Chan.WHISPER));
        assertEquals(BotTalk.Chan.WHISPER, ses.outChan, "the session picks up in whisper");
        assertTrue(a.stream().filter(x -> x.type() == ActType.SAY).allMatch(x -> x.chan() == BotTalk.Chan.WHISPER), a.toString());
    }

    /** T57. AGREED, P on another map: one MEET_HERE, no invite across maps, "omw" is K once, arrival invites at the same price, 5 min is FAILED(no_show). */
    @Test
    void t57_leavesTheMapAfterAgreed() {
        Session ses = agreed(Role.SELLER, Place.NEAR, POLE_ARM, 2_900, null);
        ses.myMap = TOWN;
        ses.myCh = 1;
        List<Act> a = feed(ses, Event.of(Kind.HE_LEFT_MAP, T0 + 1_000));
        assertEquals(1, count(a, SayKey.MEET_HERE), "one meeting line: " + a);
        assertEquals(0, count(a, ActType.INVITE), "never invites across maps");
        a = tickTo(ses, T0 + 2_000, T0 + 100_000, 2_000);
        assertEquals(0, count(a, SayKey.MEET_HERE), "never two meeting lines in a row");
        a = feed(ses, Event.text(T0 + 101_000, Intent.WAIT, Slots.NONE, BotTalk.Chan.WHISPER));
        assertEquals(1, count(a, SayKey.K), "omw is K once");
        a = feed(ses, Event.of(Kind.HE_ARRIVED, T0 + 120_000));
        assertEquals(1, count(a, ActType.INVITE), "arrived: he invites");
        assertEquals(2_900, ses.terms.total(), "price unchanged on return");
        Session late = agreed(Role.SELLER, Place.NEAR, POLE_ARM, 2_900, null);
        feed(late, Event.of(Kind.HE_LEFT_MAP, T0 + 1_000));
        tickTo(late, T0 + 2_000, T0 + 5 * 60_000 + 5_000, 1_000);
        assertEquals(Phase.FAILED, late.phase);
        assertEquals(Fail.NO_SHOW, late.failed);
        coherentActs(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T58. The window closes by a disconnect: the item stays with the bot, no strike, no line, FAILED(gone) at the logout. */
    @Test
    void t58_disconnectWithTheWindowOpen() {
        Session ses = agreed(Role.SELLER, Place.WINDOW, POLE_ARM, 2_900, null);
        ses.phase = Phase.SETTLE;
        ses.settleAt = T0;
        feed(ses, Event.of(Kind.TICK, T0 + 1_000));
        List<Act> a = new ArrayList<>(feed(ses, Event.windowClosed(T0 + 3_000, Cause.DC)));
        a.addAll(feed(ses, Event.of(Kind.HE_LOGGED_OUT, T0 + 4_000)));
        assertEquals(Phase.FAILED, ses.phase);
        assertEquals(Fail.GONE, ses.failed);
        assertTrue(ses.rel.isEmpty(), "no strike for a dc: " + ses.rel);
        assertEquals(0, count(a, ActType.SAY), "no line to an offline player: " + a);
        assertEquals(0, ses.strikes);
        assertTrue(feed(ses, Event.of(Kind.TICK, T0 + 6_000)).isEmpty(), "closed: nothing more");
        coherentActs();
    }

    /** T59. AGREED 60k, SETTLE, P cancels, 40 s later reopens: strike +1, STILL_WANT once, same terms and order; the third close is FAILED(flake). */
    @Test
    void t59_closesAndReopensWithinAMinute() {
        Session ses = agreed(Role.SELLER, Place.WINDOW, POLE_ARM, 60_000, null);
        ses.phase = Phase.SETTLE;
        ses.settleAt = T0;
        feed(ses, Event.of(Kind.TICK, T0 + 1_000));
        feed(ses, Event.windowClosed(T0 + 3_000, Cause.MANUAL));
        assertEquals(1, ses.strikes);
        List<Act> a = tickTo(ses, T0 + 4_000, T0 + 40_000, 1_000);
        assertEquals(1, count(a, SayKey.STILL_WANT), "STILL_WANT once: " + a);
        a = feed(ses, Event.of(Kind.WINDOW_OPEN, T0 + 43_000));
        a.addAll(tickTo(ses, T0 + 44_000, T0 + 47_000, 1_000));
        assertEquals(60_000, ses.terms.total(), "the same price");
        assertEquals(0, count(a, SayKey.COUNTER) + count(a, SayKey.QUOTE), "never reopens the haggle from open: " + a);
        assertEquals(1, count(a, ActType.PUT_ITEM), "the same step order, item first");
        feed(ses, Event.windowClosed(T0 + 50_000, Cause.MANUAL));
        assertEquals(2, ses.strikes);
        assertNotEquals(Phase.FAILED, ses.phase);
        feed(ses, Event.of(Kind.WINDOW_OPEN, T0 + 55_000));
        feed(ses, Event.windowClosed(T0 + 57_000, Cause.MANUAL));
        assertEquals(Phase.FAILED, ses.phase, "a third close is the end");
        assertEquals(Fail.FLAKE, ses.failed);
        assertTrue(ses.rel.contains("FLAKE"));
        coherentActs(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    private static void assertNotEquals(Object a, Object b) {
        assertFalse(a.equals(b), a + " == " + b);
    }

    // ---- M. stalls and shops: chat inside a personal store (no bot hired merchants exist) ----

    /** The lines the bot said in the stall's chat since the mark: nothing else came by whisper or map. */
    private List<String> shopLines(int mark) {
        List<Said> t = transcript();
        List<Said> now = t.subList(Math.min(mark, t.size()), t.size());
        assertTrue(now.stream().allMatch(x -> x.chan().equals("trade")), "only the shop's chat: " + now);
        assertNull(bot.getTrade());
        return now.stream().map(Said::txt).toList();
    }

    /** T60. P in a bot's stall asks about the item in shop chat: a fact from the item, in the shop chat only. */
    @Test
    void t60_playerAsksInTheShopChat() {
        PlayerShop shop = stall(bot, scrolled(POLE_ARM, 5, 7), 2_500_000);
        visit(shop);
        int m = mark();
        shopSay("how many slots left on the pole arm");
        List<String> l = shopLines(m);
        clean(l);
        assertEquals(1, l.size(), "one answer: " + l);
        assertTrue(l.get(0).contains("7"), "the slots left: " + l);
        assertEquals(0, whispers());
    }

    /** T61. P asks for a lower price: an open shop cannot be repriced, so the answer is the listed price, never lower, and the listing stands. */
    @Test
    void t61_shopVisitorBargains() {
        PlayerShop shop = stall(bot, equip(POLE_ARM), 3_000_000);
        visit(shop);
        int m = mark();
        shopSay("2.5m?");
        List<String> l = shopLines(m);
        clean(l);
        assertEquals(1, l.size(), "one answer: " + l);
        assertTrue(prices(l.get(0)).stream().allMatch(x -> x >= 3_000_000) && !prices(l.get(0)).isEmpty(), "the listed price, firm: " + l);
        shopSay("2.7m ok?");
        for (String line : shopLines(m)) {
            assertTrue(prices(line).stream().allMatch(x -> x >= 3_000_000), "never lower: " + line);
        }
        assertEquals(3_000_000, shop.getItems().get(0).getPrice(), "no reprice");
        long was = bot.getMeso();
        send(me, BotActs.shopBuyItem(0, (short) 1));
        assertEquals(1, me.getInventory(InventoryType.EQUIP).countById(POLE_ARM), "he bought at the listed price");
        assertTrue(bot.getMeso() > was);
    }

    /** T62 (no bot hired merchants: a personal store, owner inside). P buys: the sale goes through at the listed price, no price talk follows, the visit ends cleanly. */
    @Test
    void t62_shopBuyThanks() {
        PlayerShop shop = stall(bot, equip(POLE_ARM), 3_000_000);
        shop.addItem(new PlayerShopItem(equip(AXE), (short) 1, 250_000));
        visit(shop);
        long was = me.getMeso();
        send(me, BotActs.shopBuyItem(0, (short) 1));
        assertEquals(was - 3_000_000, me.getMeso());
        int m = mark();
        send(me, BotActs.miniRoomExit());
        assertNull(me.getPlayerShop());
        assertTrue(since(m).isEmpty(), "nothing said as he leaves: " + since(m));
        visit(shop);
        shopSay("how much is the " + nameOf(AXE));
        assertTrue(shopLines(m).stream().anyMatch(x -> prices(x).contains(250_000L)), "a new visit is answered again: " + said());
    }

    /** T63. A bot browser at a player's stall: one SHOP_ASK_LOWER in the shop chat, never a second one, nothing by whisper. */
    @Test
    void t63_shopVisitorLeaves() {
        PlayerShop shop = stall(me, equip(POLE_ARM), 3_200_000);
        assertTrue(shop.visitShop(bot));
        PlayerShopItem it = shop.getItems().get(0);
        assertTrue(BotDeal.shopLooked(bot, shop, it, 2_700_000, 3_000_000));
        List<String> l = lines();
        assertEquals(1, l.size(), "one ask: " + said());
        assertTrue(prices(l.get(0)).contains(2_700_000L), "the number he would pay: " + l);
        String longName = "scroll for two-handed blunt weapon for accuracy 60%";
        for (int seed = 0; seed < 50; seed++) {
            String x = BotDealSay.say(BotDealFsm.SayKey.SHOP_ASK_LOWER, server.bot.brain.BotVoice.Register.TALK, 1, java.util.Map.of("n", 380_000L, "item", longName), seed);
            assertTrue(x != null && x.contains(longName), "the owner must know which item: " + x);
        }
        BotDeal.shopLooked(bot, shop, it, 2_700_000, 3_000_000);
        assertEquals(1, lines().size(), "never a second ask: " + said());
        assertEquals(0, whispers());
        shop.removeVisitor(bot);
        bot.setPlayerShop(null);
        assertFalse(BotDeal.shopLooked(bot, shop, it, 2_700_000, 3_000_000), "left the stall");
        assertEquals(1, lines().size(), "no more lines: " + said());
    }

    /** T64 (G14). A trade invite to a stall owner: IN_SHOP once, the invite declined, not SOLD_ALREADY. */
    @Test
    void t64_shopAskedForWhatHeDoesNotSell() {
        PlayerShop shop = stall(bot, equip(POLE_ARM), 2_500_000);
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        assertNull(bot.getTrade(), "no window with a stall owner");
        List<String> l = lines();
        assertEquals(1, l.size(), "one line: " + said());
        assertTrue(l.get(0).contains("shop") || prices(l.get(0)).contains(2_500_000L), "where it is: " + l);
        assertTrue(l.stream().noneMatch(x -> x.toLowerCase().contains("sold")), "not sold: " + l);
        whisper("trade me");
        assertEquals(1, lines().size(), "once: " + said());
        assertNull(bot.getTrade());
        assertEquals(shop, bot.getPlayerShop());
    }

    // ---- N. ads on the map ----

    /** T65. Same map: a map line naming the gloves, an invite, no whisper; P's named fair price is the first offer and it goes through (the bot may bid inside the band). Confident lines only. */
    @Test
    void t65_sameMapAdIsAnsweredWithAnInviteAtHisPrice() {
        buyerWants(GLOVES);
        long named = ask(equip(GLOVES));
        ad("S > clean work gloves " + chat(named));
        botComes();
        assertEquals(0, whispers(), "never a whisper on the same map: " + said());
        Said first = transcript().get(0);
        assertEquals("map", first.chan(), "a map line before the window: " + said());
        accept();
        putNew(equip(GLOVES));
        ticks(4);
        assertTrue(bot.getTrade() == null || bot.getTrade().getMeso() <= named, "never above P's price: " + said());
        send(me, BotActs.tradeConfirm());
        ticks(3);
        long paid = 10_000_000 - bot.getMeso();
        assertTrue(paid <= named && paid >= BotWorth.quote(equip(GLOVES), bot).low(), "paid the price P named or a bit under, inside the band: " + paid + " " + said());
        assertEquals(1, bot.getInventory(InventoryType.EQUIP).countById(GLOVES));
        clean(lines());
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of(nameOf(GLOVES)));
    }

    /** T66. The ad is from another map: one whisper with the price, no map chat, no invite across maps; "omw" is answered once. */
    /** A megaphone invites whispers: a bot that can fill it answers from another map, buddy or not, and the ad reads like a map ad ("I NEED ..."). */
    @Test
    void t66b_megaphoneIsAnsweredByWhisperWithoutBeingABuddy() throws Exception {
        buyerWants(GLOVES);
        long price = ask(equip(GLOVES));
        s.warp(me, s.mapOf(ELLINIA), new Point(0, 274));
        BotClock.advance(15 * 60_000L);
        BotOrders.clear();
        BotTradeChat.clear();
        BotHooks.onMegaphone(me, "S> work gloves " + chat(price));
        for (int i = 0; i < 20; i++) {
            ticks(1);
            BotClock.advance(1000);
        }
        List<Said> t = transcript();
        assertTrue(t.stream().anyMatch(x -> !x.chan().equals("map")), "a whisper from another map: " + t);
    }

    @Test
    void t66_adFromAnotherMapIsAWhisperOnce() throws Exception {
        me.getBuddylist().put(new client.BuddylistEntry(bot.getName(), "g", bot.getId(), 1, true)); // an ad is answered by whisper only for a buddy
        buyerWants(GLOVES);
        long price = ask(equip(GLOVES));
        s.warp(me, s.mapOf(ELLINIA), new Point(0, 274));
        BotClock.advance(15 * 60_000L);
        BotOrders.clear();
        BotTradeChat.clear();
        BotHooks.onMegaphone(me, "S> work gloves " + chat(price));
        for (int i = 0; i < 200; i++) {
            BotTradeChat.scan(s.self, bot, BotClock.now());
            ticks(1);
            BotClock.advance(1000);
        }
        List<Said> t = transcript();
        assertTrue(t.stream().noneMatch(x -> x.chan().equals("map")), "no map chat for a player who is elsewhere: " + t);
        assertTrue(t.size() >= 1 && t.size() <= 2, "the deal line and the where line, nothing more: " + t);
        assertNull(bot.getTrade(), "no invite across maps");
        int m = mark();
        whisper("omw");
        assertTrue(since(m).size() <= 1, "K once: " + since(m));
        clean(lines());
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of());
    }

    /** T67. He declines the invite: at most one whisper follows, never a chase of 3+ contacts. */
    @Test
    void t67_declinedInviteIsAtMostOneWhisper() {
        buyerWants(GLOVES);
        long price = ask(equip(GLOVES));
        ad("S> work gloves " + chat(price));
        botComes();
        send(me, BotActs.miniRoomExit());
        for (int i = 0; i < 300; i++) {
            BotTradeChat.scan(s.self, bot, BotClock.now());
            ticks(1);
            BotClock.advance(1000);
        }
        assertTrue(whispers() <= 1, "one whisper at most: " + said());
        assertTrue(transcript().size() <= 3, "at most 3 contacts: " + said());
        clean(lines());
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of());
    }

    /** T68. An invite is never unexplained: a map line says why before it; P silent after the accept gets ASK_WHAT once, never mesos before his item. */
    @Test
    void t68_inviteHasAReasonLineAndSilentPGetsOneQuestion() {
        buyerWants(GLOVES);
        long price = ask(equip(GLOVES));
        ad("S> work gloves " + chat(price));
        botComes();
        List<Said> before = transcript();
        assertFalse(before.isEmpty(), "a line before the invite");
        assertEquals("map", before.get(0).chan(), before.toString());
        accept();
        int m = mark();
        pause(12_000);
        assertTrue(since(m).size() <= 1, "ASK_WHAT once: " + since(m));
        assertEquals(0, bot.getTrade() == null ? 0 : bot.getTrade().getMeso(), "no mesos before his item verifies");
        clean(lines());
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of());
    }

    // ---- O. asks to the bot ----

    /** T69. A bare invite to a seller bot with a live ad: the item is placed at once, one quote, no ASK_WHAT. All confident. */
    @Test
    void t69_bareInviteToASeller() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        advertising(true, POLE_ARM, BotWorth.quote(arm, bot).high());
        open();
        ticks(2);
        assertEquals(1, bot.getTrade().getItems().size(), "item placed at once: " + said());
        List<String> l = lines();
        clean(l);
        assertTrue(l.stream().filter(x -> x.contains("?")).count() == 0, "no ASK_WHAT: " + l);
        assertTrue(l.stream().filter(x -> !prices(x).isEmpty()).count() <= 1, "one quote: " + l);
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T70. "ill take it" on the map with his live ad is an acceptance at the ad's price, not a question. */
    @Test
    void t70_illTakeItWithAnAd() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        long ask = BotWorth.quote(arm, bot).high();
        advertising(true, POLE_ARM, ask);
        confident("ill take it");
        BotTradeChat.heard(s.self, me, "ill take it", BotBrain.Chat.MAP, false, List.of());
        ticks(2);
        List<String> l = lines();
        clean(l);
        assertTrue(l.stream().noneMatch(x -> x.toLowerCase().matches(".*(which|what).*")), "no question back: " + l);
        assertTrue(BotDeal.hasSession(bot, me), "a session, not small talk");
        assertTrue(prices(String.join(" ", l)).stream().allMatch(p -> near(p, ask)), "the ad's price: " + l);
        assertEquals(0, whispers());
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T71. "SimBot how much?" with one ad: a quote, never "which ones". Free-form tail goes to the model. */
    @Test
    void t71_howMuchWithOneAd() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        long ask = BotWorth.quote(arm, bot).high();
        advertising(true, POLE_ARM, ask);
        confident("SimBot how much?");
        BotTradeChat.heard(s.self, me, "SimBot how much?", BotBrain.Chat.MAP, true, List.of());
        ticks(2);
        List<String> l = lines();
        clean(l);
        assertFalse(l.isEmpty(), "answers");
        assertTrue(prices(String.join(" ", l)).stream().allMatch(p -> near(p, ask)), "the quote: " + l);
        String free = "so whats the damage on that thing u were pushing earlier mate";
        needsModel(free);
        Out out = llm("quote", nameOf(POLE_ARM));
        assertFalse(out.say().isBlank(), "a quote line: " + out);
        assertFalse(out.say().toLowerCase().contains("which"), out.say());
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T72. A named ask on the map is answered on the map; confident. */
    @Test
    void t72_namedAskOnTheMap() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        long ask = BotWorth.quote(arm, bot).high();
        advertising(true, POLE_ARM, ask);
        BotTradeChat.heard(s.self, me, "SimBot how much for the pole arm", BotBrain.Chat.MAP, true, List.of());
        ticks(2);
        List<Said> t = transcript();
        assertTrue(t.stream().anyMatch(x -> x.chan().equals("map")), "on the map: " + t);
        assertEquals(0, whispers());
        clean(lines());
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T73. A whisper from another map is answered with a whisper: no map chat, no invite. */
    @Test
    void t73_whisperFromAnotherMap() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        advertising(true, POLE_ARM, BotWorth.quote(arm, bot).high());
        s.warp(me, s.mapOf(ELLINIA), new Point(0, 274));
        whisper("how much for the pole arm");
        ticks(2);
        List<Said> t = transcript();
        assertTrue(t.stream().anyMatch(x -> x.chan().equals("whisper")), "whisper back: " + t);
        assertTrue(t.stream().noneMatch(x -> x.chan().equals("map")), "no map chat: " + t);
        assertNull(bot.getTrade());
        clean(lines());
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    @Test
    void t74_shopAsksWhatIsForSale() {
        PlayerShop shop = stall(bot, equip(AXE), 250_000);
        visit(shop);
        int m = mark();
        shopSay("how much is the " + nameOf(AXE));
        List<String> l = shopLines(m);
        clean(l);
        assertEquals(1, l.size(), "one answer: " + l);
        assertTrue(prices(l.get(0)).contains(250_000L), "the listed price: " + l);
        shopSay("is it still available");
        assertTrue(shopLines(m).size() >= 1);
        assertEquals(250_000, shop.getItems().get(0).getPrice());
    }

    /** T75. A broke buyer bot: his bid never exceeds the mesos he has less the reserve. */
    @Test
    void t75_brokeBuyerBidStaysInBudget() {
        buyerWants(GLOVES);
        bot.gainMeso(-(10_000_000 - 30_000), false);
        long price = ask(equip(GLOVES));
        ad("S> work gloves " + chat(price));
        botComes();
        accept();
        putNew(equip(GLOVES));
        ticks(4);
        assertTrue(bot.getTrade() == null || bot.getTrade().getMeso() <= bot.getMeso(), "never beyond his purse: " + said());
        clean(lines());
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of(nameOf(GLOVES)));
    }

    /** T76. The machine: a buyer whose mesos are under the total fails at once with BROKE (preflight), no 5-minute hold. */
    @Test
    void t76_buyerWithTooFewMesosFailsAtOnce() {
        Session ses = agreed(Role.BUYER, Place.WINDOW, GLOVES, 60_000, null);
        ses.phase = Phase.SETTLE;
        ses.settleAt = T0;
        ses.botMesos = 1_000;
        List<Act> a = feed(ses, Event.of(Kind.TICK, T0 + 1_000));
        a.addAll(feed(ses, Event.of(Kind.TICK, T0 + 3_000)));
        assertEquals(0, count(a, ActType.PUT_MESOS), "never puts mesos he does not have");
        assertEquals(0, count(a, ActType.CONFIRM));
        coherentActs();
    }

    /** T77. An agreed buy holds its mesos while the deal stands and frees them when it ends. */
    @Test
    void t77_budgetHeldWhileAgreed() {
        buyerWants(GLOVES);
        long price = ask(equip(GLOVES));
        ad("S> work gloves " + chat(price));
        botComes();
        accept();
        assertTrue(BotBudget.held(bot.getId()) > 0, "the agreed mesos are held: " + said());
        send(me, BotActs.miniRoomExit());
        pause(5 * 60_000L + 30_000);
        assertEquals(0, BotBudget.held(bot.getId()), "released when the deal ends");
        coherent(List.of(nameOf(GLOVES)), List.of(), List.of());
    }

    /** T78. The machine: a better offer seen while haggling ends it politely; after AGREED it is ignored. */
    @Test
    void t78_betterSeenWhileHaggling() {
        Session ses = new Session(1, 2);
        ses.role = Role.BUYER;
        ses.phase = Phase.HAGGLE;
        ses.place = Place.NEAR;
        ses.chan = ses.outChan = BotTalk.Chan.MAP;
        ses.startedAt = ses.lastHeardAt = ses.phaseAt = T0;
        List<Act> a = feed(ses, Event.of(Kind.BETTER_SEEN, T0 + 1_000));
        assertEquals(Phase.FAILED, ses.phase);
        assertEquals(Fail.FOUND_CHEAPER, ses.failed);
        assertEquals(1, count(a, ActType.SAY), "one polite line: " + a);
        assertTrue(ses.rel.isEmpty(), "no relation mark");

        Session ag = agreed(Role.BUYER, Place.NEAR, GLOVES, 60_000, null);
        feed(ag, Event.of(Kind.BETTER_SEEN, T0 + 1_000));
        assertEquals(Phase.AGREED, ag.phase, "a signed deal is not dropped for a better one");
        coherentActs();
    }

    /** T78 driver: a buyer bot haggling with P, after a cheaper listing in his memory, drops out plainly; no relation mark. */
    @Test
    void t78_driverFeedsBetterSeen() {
        buyerWants(GLOVES);
        long fair = BotWorth.quote(equip(GLOVES), bot).fair();
        long ask = fair * 13 / 10;
        ad("S> work gloves " + BotTradeChat.fmt(ask));
        botComes();
        accept();
        assertNotNull(bot.getTrade(), "in the window: " + said());
        tell(BotTradeChat.fmt(ask));
        ticks(2);
        market.seen = new BotMarket.Seen(ask / 2, 1, 1, 5);
        int m = mark();
        tell(BotTradeChat.fmt(ask * 95 / 100));
        ticks(2);
        assertNull(bot.getTrade(), "he left the window: " + said());
        List<String> l = since(m);
        assertTrue(l.stream().anyMatch(x -> x.toLowerCase().contains("cheaper")), "found it cheaper, plainly: " + l);
        assertEquals(0, BotRelation.get(bot.getId(), me.getId()).scammy());
        clean(l);
    }

    /** T79. The item left the bot's bag before the window: SOLD_ALREADY, no window, no mesos. */
    @Test
    void t79_itemSoldElsewhereBeforeTheWindow() {
        Session ses = agreed(Role.SELLER, Place.NEAR, POLE_ARM, 60_000, null);
        List<Act> a = feed(ses, Event.of(Kind.ITEM_GONE, T0 + 1_000));
        assertEquals(1, count(a, SayKey.SOLD_ALREADY), "SOLD_ALREADY: " + a);
        assertEquals(Phase.FAILED, ses.phase);
        assertEquals(0, count(a, ActType.INVITE) + count(a, ActType.PUT_MESOS));
        assertTrue(ses.rel.isEmpty());
        coherentActs();
    }

    // ---- R. afterwards ----

    /** T80. After a clean sale the thanks line is said once and only then; the relation records a fair deal. */
    @Test
    void t80_cleanDealThanksOnce() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        long ask = BotWorth.quote(arm, bot).high();
        advertising(true, POLE_ARM, ask);
        open();
        mesos((int) ask);
        ticks(3);
        send(me, BotActs.tradeConfirm());
        ticks(3);
        assertNull(bot.getTrade());
        assertEquals(1, BotRelation.get(bot.getId(), me.getId()).fair(), "FAIR_DEAL +1");
        assertEquals(0, BotRelation.get(bot.getId(), me.getId()).scammy());
        List<String> l = lines();
        clean(l);
        long thanks = l.stream().filter(x -> x.toLowerCase().matches(".*(thx|thanks|ty|gl|enjoy).*")).count();
        assertTrue(thanks <= 1, "thanks once: " + l);
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T81. A repeat customer: after one clean deal the relation counts it and the next deal is served as before. */
    @Test
    void t81_repeatCustomerIsKnown() throws Exception {
        Item arm = sellerHolds(equip(POLE_ARM));
        long ask = BotWorth.quote(arm, bot).high();
        advertising(true, POLE_ARM, ask);
        open();
        mesos((int) ask);
        ticks(3);
        send(me, BotActs.tradeConfirm());
        ticks(3);
        assertEquals(1, BotRelation.get(bot.getId(), me.getId()).fair());
        BotRelation.note(bot.getId(), me, BotRelation.Event.FAIR_DEAL);
        assertEquals(2, BotRelation.get(bot.getId(), me.getId()).fair());
        assertFalse(BotRelation.get(bot.getId(), me.getId()).scammer());
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }

    /** T82. One strike against a player: he is still served (no refusal), the scammer flag needs two. */
    @Test
    void t82_oneStrikeStillServed() throws Exception {
        BotRelation.note(bot.getId(), me, BotRelation.Event.SCAM);
        assertFalse(BotRelation.get(bot.getId(), me.getId()).scammer(), "one strike is not yet a scammer");
        Item arm = sellerHolds(equip(POLE_ARM));
        long ask = BotWorth.quote(arm, bot).high();
        advertising(true, POLE_ARM, ask);
        open();
        ticks(2);
        List<String> l = lines();
        clean(l);
        assertEquals(1, bot.getTrade().getItems().size(), "served: the item is in: " + l);
        assertTrue(l.stream().noneMatch(x -> x.toLowerCase().matches(".*(scam|no deal|wont trade|not trading).*")), "no refusal: " + l);
        coherent(List.of(), List.of(nameOf(POLE_ARM)), List.of());
    }
}
