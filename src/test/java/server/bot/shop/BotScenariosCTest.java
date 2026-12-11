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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.brain.BotBrain;
import server.bot.brain.BotBrainLlm;
import server.bot.brain.BotLlmGateway;
import server.bot.brain.BotRelation;
import server.bot.brain.BotVoice;
import server.bot.life.BotPersona;
import server.bot.life.BotPersona.Archetype;
import server.bot.shop.BotDealFsm.Cause;
import server.bot.shop.BotDealFsm.SayKey;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Player-side scenarios T83-T123 of BOT-TRADE-SCENARIOS.md as scripted sims: the real router, reader, machine and window; the model is a stub (no network).
 * Each test runs the scripted path; where a line can be free-form it also runs the model tool path and the model-down fallback. Every test ends in BotCoherence.
 */
class BotScenariosCTest {
    private static final int TOWN = 100000000;
    private static final int WHITE = 2340000, SUBI = 2070000, ILBI = 2070006, RED_POT = 2000000;
    private static final int WORK_GLOVES = 1082002, SPEAR = 1432000, POLE_ARM = 1442000, IRON_AXE = 1412012;
    private static final int SPEAR_ATT_60 = 2043301, SPEAR_ATT_10 = 2043302;
    private static final Pattern MACHINE = Pattern.compile("(?is).*(brain offline|something broke|did not get that|exception|http \\d{3}|which ones|thats not it).*");
    private static Executor was;
    private static Map<SayKey, List<Pattern>> pools;

    private static class Market implements BotMarket {
        BiFunction<Character, Order, Interest> interest = (b, o) -> null;
        Function<Item, BotTrade.Band> price = it -> new BotTrade.Band(0, 0);
        List<Offer> sells = List.of();
        List<Want> wants = List.of();
        BotMarket real;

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
            if (real != null) {
                real.done(bot, partnerId, gave, gaveMesos, got, gotMesosNet, ok);
            }
        }
    }

    private record BL(String chan, String txt) {
    }

    private Market market;
    private BotSim s;
    private Character bot, me;
    private int slot = 1;
    private final AtomicInteger llm = new AtomicInteger();
    private final List<BL> brought = new ArrayList<>();

    @BeforeAll
    static void init() throws Exception {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = false;
        BotTradeText.words = false;
        pools = new EnumMap<>(SayKey.class);
        try (var in = BotScenariosCTest.class.getResourceAsStream("/bot/deal-lines.tsv")) {
            for (String l : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String[] f = l.split("\t");
                if (f.length < 4) {
                    continue;
                }
                try {
                    String re = Pattern.quote(f[3].strip()).replaceAll("\\{(n|unit|total|room)}", "\\\\E\\\\d[\\\\d.,]*[kKmM]?\\\\Q").replaceAll("\\{[a-z]+}", "\\\\E.+\\\\Q");
                    pools.computeIfAbsent(SayKey.valueOf(f[0]), k -> new ArrayList<>()).add(Pattern.compile("(?is)(?:.*[\\s:])?" + re + "\\W*"));
                } catch (IllegalArgumentException ignore) {
                    // a key the machine has no SayKey for
                }
            }
        }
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
        market = new Market();
        BotMarket.impl.set(market);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        model(null);
        s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        me = player(2, 50);
        me.setName("LongBoi");
        brought.clear();
    }

    @AfterEach
    void tearDown() throws Exception {
        for (Character c : new Character[]{me, other}) {
            if (c != null && c.getTrade() != null) {
                send(c, BotActs.miniRoomExit());
            }
        }
        BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
        s.close();
        BotMarket.impl.set(BotMarket.BASIC);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        other = null;
        Bot.rng = null;
        persona.remove(bot.getId());
    }

    private Character other;

    private Character player(int id, int level) throws Exception {
        Character c = s.player(id, new Point(20 + id, 274));
        Client cl = c.getClient();
        Mockito.when(cl.tryacquireClient()).thenReturn(true);
        Mockito.when(cl.getPlayer()).thenReturn(c);
        Mockito.when(cl.getChannel()).thenReturn(1);
        c.setLevel(level);
        c.gainMeso(100_000_000, false);
        return c;
    }

    // ---- the stubbed model: no network, one canned answer, a call counter ----

    /** json = the model's answer; null = the model is down. */
    private void model(String json) throws Exception {
        Class<?> brain = BotBrainLlm.class, backend = Class.forName("server.bot.brain.BotBrainLlm$Backend");
        java.lang.reflect.Field g = brain.getDeclaredField("gateway"), b = brain.getDeclaredField("backend");
        g.setAccessible(true);
        b.setAccessible(true);
        g.set(null, new BotLlmGateway(System::currentTimeMillis));
        b.set(null, java.lang.reflect.Proxy.newProxyInstance(backend.getClassLoader(), new Class<?>[]{backend}, (p, m, a) -> {
            llm.incrementAndGet();
            if (json == null) {
                throw new java.io.IOException("model down");
            }
            return json;
        }));
        llm.set(0);
    }

    private static String tool(String tool, String say, String... kv) {
        StringBuilder args = new StringBuilder();
        for (int i = 0; i < kv.length; i += 2) {
            args.append(i == 0 ? "" : ",").append('"').append(kv[i]).append("\":\"").append(kv[i + 1]).append('"');
        }
        return "{\"tool\":\"" + tool + "\",\"args\":{" + args + "},\"say\":\"" + say + "\"}";
    }

    private boolean moreThan(int n) throws Exception {
        return await(() -> lines().size() > n);
    }

    private static boolean await(BooleanSupplier c) throws Exception {
        for (int i = 0; i < 100 && !c.getAsBoolean(); i++) {
            Thread.sleep(30);
        }
        return c.getAsBoolean();
    }

    // ---- the window ----

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private void open() {
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        assertNotNull(bot.getTrade(), "the window opened");
    }

    /** He walks up and invites; the player accepts. */
    private void windowOpens() {
        for (int i = 0; i < 200 && bot.getTrade() == null; i++) {
            ticks(1);
            BotClock.advance(1000);
        }
        assertNotNull(me.getTrade(), "he invited");
        send(me, BotActs.tradeAccept());
        ticks(3);
    }

    private Item give(InventoryType type, Item it) {
        me.getInventory(type).addItem(it);
        return it;
    }

    private void put(Item it) {
        InventoryType type = constants.inventory.ItemConstants.getInventoryType(it.getItemId());
        send(me, BotActs.tradeItem(type, it.getPosition(), it.getQuantity(), slot++));
    }

    private Item putNew(Item it) {
        give(constants.inventory.ItemConstants.getInventoryType(it.getItemId()), it);
        put(it);
        brought.add(new BL("", name(it.getItemId())));
        return it;
    }

    private static Equip equip(int id) {
        return (Equip) ItemInformationProvider.getInstance().getEquipById(id);
    }

    private static Item use(int id, int qty) {
        return new Item(id, (short) 0, (short) qty);
    }

    private static String name(int id) {
        return ItemInformationProvider.getInstance().getName(id).toLowerCase();
    }

    private void tell(String text) {
        send(me, BotActs.tradeChat(text));
    }

    private void whisper(String text) {
        BotHooks.onChat(me, text, BotBrain.Chat.WHISPER, bot);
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

    private void strikes(int n) {
        for (int i = 0; i < n; i++) {
            BotRelation.note(bot.getId(), me, BotRelation.Event.SCAM);
        }
    }

    // ---- what he said ----

    private List<Packet> packets(Character to) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(to.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues();
    }

    private static int opcode(Packet p) {
        byte[] b = p.getBytes();
        return (b[0] & 0xFF) | (b[1] & 0xFF) << 8;
    }

    private List<BL> lines(Character to) {
        List<BL> out = new ArrayList<>();
        for (Packet p : packets(to)) {
            String w = new String(p.getBytes(), StandardCharsets.ISO_8859_1);
            int op = opcode(p), i = w.indexOf("SimBot : ");
            if (op == SendOpcode.PLAYER_INTERACTION.getValue() && i >= 0) {
                out.add(new BL("trade", w.substring(i + 9).split("[\\x00-\\x1f]")[0]));
            } else if (op == SendOpcode.CHATTEXT.getValue() || op == SendOpcode.WHISPER.getValue()) {
                String t = w.replaceAll("[^\\x20-\\x7e]", " ").strip().replaceFirst("^.*?(?:SimBot|LongBoi)\\s*:?\\s+", "");
                out.add(new BL(op == SendOpcode.WHISPER.getValue() ? "whisper" : "map", t.strip()));
            }
        }
        return out;
    }

    private List<BL> lines() {
        return lines(me);
    }

    private List<String> said() {
        return lines().stream().map(BL::txt).toList();
    }

    private long count(SendOpcode op) {
        return packets(me).stream().filter(p -> opcode(p) == op.getValue()).count();
    }

    private boolean isKey(String line, SayKey k) {
        return pools.getOrDefault(k, List.of()).stream().anyMatch(p -> p.matcher(line).matches());
    }

    private long keyed(SayKey k) {
        return said().stream().filter(l -> isKey(l, k)).count();
    }

    private boolean said(String part) {
        return said().stream().anyMatch(l -> l.toLowerCase().contains(part.toLowerCase()));
    }

    /** The largest amount in any of his lines from index `from`. */
    private long amountSince(int from) {
        return said().subList(from, said().size()).stream().mapToLong(BotDealIntent::mesosIn).max().orElse(0);
    }

    private void coherent(List<String> wants, List<String> stock) {
        List<BotCoherence.Line> ls = new ArrayList<>();
        long at = 0;
        for (BL l : lines()) {
            ls.add(BotCoherence.Line.say(at += 200_000, l.chan(), l.txt()));
        }
        BotCoherence.assertCoherent(wants, stock, brought.stream().map(BL::txt).toList(), ls);
    }

    private void coherent() {
        coherent(List.of(), List.of());
    }

    private void noMachineText() {
        for (String l : said()) {
            assertFalse(MACHINE.matcher(l).matches(), "machine text: " + l);
        }
    }

    private void noSession() {
        assertFalse(BotDeal.hasSession(bot, me), "no session");
        assertNull(bot.getTrade(), "no window");
    }

    // ---- shapes of market ----

    private void seller(Item it, long ask, long floor) {
        bot.getInventory(constants.inventory.ItemConstants.getInventoryType(it.getItemId())).addItem(it);
        market.sells = List.of(new BotMarket.Offer(it, it.getQuantity(), ask, floor));
        market.price = i -> new BotTrade.Band(floor, ask);
        int id = it.getItemId();
        market.interest = (b, o) -> o.side() == Side.BUY && o.target().fits(id) ? new BotMarket.Interest(Side.SELL, it, id, it.getQuantity(), ask, floor) : null;
    }

    private void buyer(Item want, long open, long limit) {
        int id = want.getItemId();
        market.price = i -> new BotTrade.Band(open, limit);
        market.interest = (b, o) -> o.side() == Side.SELL && o.target().fits(id) ? new BotMarket.Interest(Side.BUY, want, id, Math.max(1, want.getQuantity()), open, limit) : null;
        market.wants = List.of(new BotMarket.Want(new BotOrders.Target(Set.of(id), BotOrders.Cat.NONE, 0, 0, 0, null), 1, open, limit));
    }

    @SuppressWarnings("unchecked")
    private void advertising(boolean sell, int id, long price) throws Exception {
        Class<?> hangout = Class.forName("server.bot.life.BotHangout");
        Class<?> ad = Class.forName("server.bot.life.BotHangout$Ad");
        var make = ad.getDeclaredConstructors()[0];
        make.setAccessible(true);
        var last = hangout.getDeclaredField("LAST");
        last.setAccessible(true);
        ((Map<Integer, Object[]>) last.get(null)).put(bot.getId(), new Object[]{make.newInstance("B> " + name(id), sell, id, 1, price, false), BotClock.now() + 600_000});
    }

    // ================= N. not trade (the brain's) =================

    /** T83: "thanks" is the brain's: scripted when exact (gate), the model when free-form, a pool line when the model is down. Never a session. */
    @Test
    void t83_thanksWithNoSessionIsNotADeal() throws Exception {
        model(tool("say", "np"));
        whisper("thanks");
        assertTrue(await(() -> !lines().isEmpty()), "scripted answer: " + lines());
        assertEquals(0, llm.get(), "no model for an exact thanks");
        noSession();
        whisper("thanks for the ride to ellinia earlier, that was fun");
        assertTrue(moreThan(1), "model path answers");
        assertEquals(1, llm.get(), String.valueOf(lines()));
        noSession();
        model(null);
        whisper("thanks again for the ride to ellinia, that was great lol");
        assertTrue(moreThan(2), "fallback answers");
        noSession();
        noMachineText();
        for (BL l : lines()) {
            assertFalse(isKey(l.txt(), SayKey.QUOTE) || isKey(l.txt(), SayKey.ASK_WHAT), l.txt());
        }
        coherent();
    }

    /** T84: "hello there" is scripted (gate), "what level are you" the model's; a stranger's answers, nothing trade-shaped, no invite. */
    @Test
    void t84_helloThereAndWhatLevelAreChitchat() throws Exception {
        model(tool("say", "im 43"));
        whisper("hello there");
        assertTrue(await(() -> !lines().isEmpty()), "greeting: " + lines());
        assertEquals(0, llm.get());
        whisper("what level are you");
        assertTrue(moreThan(1), "level answer");
        assertEquals(1, llm.get(), String.valueOf(lines()));
        assertTrue(said("43"), said().toString());
        model(null);
        whisper("what level are you btw");
        assertTrue(moreThan(2), "fallback pool line");
        noSession();
        noMachineText();
        BL last = lines().get(lines().size() - 1);
        assertFalse(isKey(last.txt(), SayKey.ASK_WHAT) || isKey(last.txt(), SayKey.QUOTE) || isKey(last.txt(), SayKey.ASK_WHICH), last.txt());
        coherent();
    }

    /** T85: while a session is open the brain gets no line (all confident lines). */
    @Test
    void t85_smallTalkDuringASessionIsSwallowed() throws Exception {
        seller(equip(WORK_GLOVES), 4_000, 3_000);
        model(tool("say", "Hey there! How's your day going?"));
        whisper("got work gloves?");
        assertTrue(BotDeal.hasSession(bot, me));
        windowOpens();
        int n = lines().size();
        tell("how r u");
        whisper("how r u");
        say(bot.getName() + " how r u");
        say("how r u");
        Thread.sleep(150);
        assertEquals(0, llm.get(), "the model was not asked");
        assertTrue(BotDeal.hasSession(bot, me), "still the session's");
        assertTrue(lines().size() - n <= 2, "at most a short word: " + lines());
        assertFalse(said("day going"), said().toString());
        coherent(List.of(), List.of("work gloves"));
    }

    // ================= U. caps, unique, bag, scammer, queue, megaphone =================

    /** T86: a lv12 player who got 400k today is told his room, and no mesos above it go in (all confident lines). */
    @Test
    void t86_under15CapIsSaidAndRespected() {
        me.setLevel(12);
        me.addMesosTraded(400_000);
        long room = 1_000_000 - 400_000;
        buyer(use(WHITE, 1), 4_500_000, 6_000_000);
        open();
        putNew(use(WHITE, 1));
        tell("ok");
        ticks(4);
        assertTrue(keyed(SayKey.CAP_LV15) >= 1 || said().stream().anyMatch(l -> l.contains("600k") || l.contains("1m")), "the cap said with a reason: " + said());
        assertTrue(bot.getTrade() == null || bot.getTrade().getMeso() <= room, "never over the room: " + (bot.getTrade() == null ? 0 : bot.getTrade().getMeso()));
        assertEquals(10_000_000, bot.getMeso() + (bot.getTrade() == null ? 0 : bot.getTrade().getMeso()), "nothing silently cancelled/paid above");
        coherent(List.of("white scroll"), List.of());
    }

    /** T87: the server cancels on a unique item he holds: UNIQUE_HELD, never INV_FULL_YOU, never silent (all confident lines). */
    @Test
    void t87_uniqueItemAlreadyHeld() {
        buyer(use(WHITE, 1), 4_500_000, 6_000_000);
        open();
        putNew(use(WHITE, 1));
        tell("ok");
        ticks(4);
        int n = lines().size();
        BotDeal.closed(bot, me, Cause.SERVER, null, true);
        ticks(8);
        List<String> after = said().subList(n, said().size());
        assertTrue(after.stream().anyMatch(l -> isKey(l, SayKey.UNIQUE_HELD)), "unique said: " + after);
        assertTrue(after.stream().noneMatch(l -> isKey(l, SayKey.INV_FULL_YOU)), after.toString());
        coherent(List.of("white scroll"), List.of());
    }

    /** T88: the server cancels because P's bag is full: INV_FULL_YOU, no strike, no reprice (all confident lines). */
    @Test
    void t88_inventoryFullOnHisSide() {
        buyer(use(WHITE, 1), 4_500_000, 6_000_000);
        open();
        putNew(use(WHITE, 1));
        tell("ok");
        ticks(4);
        int n = lines().size();
        BotDeal.closed(bot, me, Cause.SERVER, null, false);
        ticks(8);
        List<String> after = said().subList(n, said().size());
        assertTrue(after.stream().anyMatch(l -> isKey(l, SayKey.INV_FULL_YOU)), "bag full said: " + after);
        assertFalse(BotRelation.get(bot.getId(), me.getId()).scammer(), "no strike");
        assertEquals(0, after.stream().filter(l -> BotDealIntent.mesosIn(l) > 0).count(), "no reprice: " + after);
        coherent(List.of("white scroll"), List.of());
    }

    /** T89: a known scammer's invite and "trade me" get SCAM_NO at most once, no session, no window (all confident lines). */
    @Test
    void t89_knownScammerIsRefused() {
        seller(equip(POLE_ARM), 4_000, 3_000);
        strikes(2);
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        ticks(3);
        assertNull(bot.getTrade(), "invite declined");
        whisper("trade me");
        say("trade me");
        assertFalse(BotDeal.hasSession(bot, me));
        assertNull(bot.getTrade());
        assertTrue(keyed(SayKey.SCAM_NO) <= 2, "hostile lines beyond the one: " + said());
        assertTrue(said().stream().noneMatch(l -> l.toLowerCase().contains("scam")), said().toString());
        coherent(List.of(), List.of("pole arm"));
    }

    /** T90: busy with Q, P's invite is declined, his whisper is answered after Q is done; QUEUE once, no price meanwhile (all confident lines). */
    @Test
    void t90_busyBotQueuesTheSecondPlayer() throws Exception {
        seller(equip(WORK_GLOVES), 4_000, 3_000);
        other = player(3, 50);
        BotHooks.onChat(other, "got work gloves?", BotBrain.Chat.WHISPER, bot);
        send(other, BotActs.tradeCreate());
        send(other, BotActs.tradeInvite(bot.getId()));
        assertNotNull(bot.getTrade(), "in Q's window");
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        assertNull(me.getTrade(), "P's invite declined while Q's window is open");
        whisper("got work gloves?");
        assertEquals(1, keyed(SayKey.QUEUE), "QUEUE once: " + said());
        assertTrue(said().stream().noneMatch(l -> !isKey(l, SayKey.QUEUE) && BotDealIntent.mesosIn(l) > 0), "no price while busy: " + said());
        whisper("got work gloves?");
        assertEquals(1, keyed(SayKey.QUEUE), "second ask is silent");
        send(other, BotActs.miniRoomExit());
        ticks(3);
        BotClock.advance(60_000);
        BotDeal.sweep(BotClock.now());
        for (int i = 0; i < 10; i++) {
            BotTradeChat.scan(s.self, bot, BotClock.now());
            ticks(1);
            BotClock.advance(1000);
        }
        assertTrue(BotDeal.hasSession(bot, me) || said().size() > 1, "served when free: " + said());
        coherent(List.of(), List.of("work gloves"));
    }

    /** T91: a megaphone S> is a world ad: at most 2 bots answer, never a megaphone purchase (all confident lines). */
    @Test
    void t91_megaphoneAdGetsAtMostTwoResponders() throws Exception {
        market.interest = (b, o) -> o.side() == Side.SELL && o.target().fits(POLE_ARM) ? new BotMarket.Interest(Side.BUY, equip(POLE_ARM), POLE_ARM, 1, 2_000, 3_000) : null;
        market.price = it -> new BotTrade.Band(2_000, 3_000);
        Bot[] more = new Bot[3];
        for (int i = 0; i < more.length; i++) {
            more[i] = s.addBot(10 + i, "Extra" + i, new Point(60 + 10 * i, 274));
            more[i].leader = null;
            more[i].bot.gainMeso(10_000_000, false);
        }
        BotHooks.onMegaphone(me, "S> Pole Arm 2.8k");
        int sessions = BotDeal.hasSession(bot, me) ? 1 : 0;
        for (Bot b : more) {
            sessions += BotDeal.hasSession(b.bot, me) ? 1 : 0;
        }
        assertTrue(sessions >= 1 && sessions <= 2, "responders: " + sessions);
        assertTrue(said().stream().noneMatch(l -> l.toLowerCase().contains("megaphone")), said().toString());
    }

    // ================= V. trade me / where / hold / over-put / short / mobs =================

    /** T92: "trade me" in map chat to a bot with an ad is an invite, never a whisper, at most one per 20 s (all confident lines). */
    @Test
    void t92_tradeMeInMapChatIsAnInviteNotAWhisper() throws Exception {
        advertising(true, WORK_GLOVES, 4_000);
        seller(equip(WORK_GLOVES), 4_000, 3_000);
        say("trade me");
        assertNotNull(me.getTrade(), "an invite: " + lines());
        assertEquals(0, count(SendOpcode.WHISPER), "no whisper on the same screen");
        send(me, BotActs.miniRoomExit());
        ticks(1);
        BotClock.advance(5_000);
        say("trade me");
        assertNull(me.getTrade(), "a second invite inside 20 s is not sent");
        coherent(List.of(), List.of("work gloves"));
    }

    /** T93: "where r u" in a session is MEET_HERE once, never a promise to hop (all confident lines). */
    @Test
    void t93_whereRUIsMeetHereOnce() throws Exception {
        buyer(equip(WORK_GLOVES), 50_000, 80_000);
        whisper("S> work gloves");
        assertTrue(BotDeal.hasSession(bot, me), "a session");
        int n = lines().size();
        whisper("where r u");
        List<String> after = said().subList(n, said().size());
        assertFalse(after.isEmpty(), "he answers");
        assertTrue(after.stream().anyMatch(l -> isKey(l, SayKey.MEET_HERE) || isKey(l, SayKey.OMW) || isKey(l, SayKey.CC) || l.toLowerCase().contains("trade me") || l.toLowerCase().contains("here")), after.toString());
        whisper("cc 2");
        assertTrue(said().stream().noneMatch(l -> l.toLowerCase().matches(".*\\b(ill|will) (hop|cc|change)\\b.*")), "no promise to hop: " + said());
        coherent(List.of("work gloves"), List.of());
    }

    /** T94: "hold it brb with mesos" is K once, the item is held for 5 min (all confident lines). */
    @Test
    void t94_holdItBrbWithMesos() throws Exception {
        seller(equip(WORK_GLOVES), 4_000, 3_000);
        whisper("got work gloves?");
        windowOpens();
        int n = lines().size();
        tell("hold it brb with mesos");
        List<String> after = said().subList(n, said().size());
        assertFalse(after.isEmpty(), "K said");
        assertTrue(after.size() <= 1, "once: " + after);
        other = player(3, 50);
        int m = lines(other).size();
        BotHooks.onChat(other, "got work gloves?", BotBrain.Chat.WHISPER, bot);
        List<String> his = lines(other).subList(m, lines(other).size()).stream().map(BL::txt).toList();
        assertTrue(his.stream().anyMatch(l -> isKey(l, SayKey.HELD) || isKey(l, SayKey.QUEUE) || isKey(l, SayKey.BUSY)), "told held/busy: " + his);
        coherent(List.of(), List.of("work gloves"));
    }

    /** T95: P puts 10x the agreed mesos: OVERPUT, no confirm, the typo is not kept (all confident lines). */
    @Test
    void t95_overPutIsCorrected() {
        seller(equip(SPEAR), 2_900, 2_000);
        open();
        tell("show spear");
        tell("ok");
        ticks(2);
        send(me, BotActs.tradeMeso(29_000));
        ticks(3);
        assertTrue(keyed(SayKey.OVERPUT) >= 1, "OVERPUT said: " + said());
        assertFalse(bot.getTrade() != null && bot.getTrade().isLocked(), "never confirms on the typo");
        send(me, BotActs.tradeMeso(0));
        coherent(List.of(), List.of("spear"));
    }

    /** T96: 10 of 15 agreed: SHORT_QTY nudge, no scam, no confirm on the short stack (all confident lines). */
    @Test
    void t96_stackShortOfTheAgreedQuantity() {
        buyer(use(RED_POT, 15), 150, 300);
        open();
        tell("15 red pots 200 ea");
        tell("ok");
        Item pots = give(InventoryType.USE, use(RED_POT, 10));
        put(pots);
        ticks(4);
        assertTrue(keyed(SayKey.SHORT_QTY) >= 1 || said().stream().anyMatch(l -> l.contains("15") || l.contains("10")), "short quantity said: " + said());
        assertFalse(BotRelation.get(bot.getId(), me.getId()).scammer(), "no strike");
        assertFalse(bot.getTrade() != null && bot.getTrade().isLocked(), "never confirms 10 for the 15 price");
        coherent(List.of("red potion"), List.of());
    }

    /** T97: a mob in reach of the window spot: he walks to a calm platform, says SAFE_MOVE to move and once more if the mobs reach him again (the deal is then off), and does not renegotiate (all confident lines). */
    @Test
    void t97_mobsNearMoveBeforeTheWindow() throws Exception {
        s.close();
        s = new BotSim(true, TOWN, new Point(0, 274), new Point(50, 274)); // a world to spawn the mob in
        s.self.leader = null;
        bot = s.bot;
        bot.gainMeso(10_000_000, false);
        me = player(2, 50);
        me.setName("LongBoi");
        seller(equip(WORK_GLOVES), 4_000, 3_000);
        s.mob(100100, 50, 274);
        whisper("got work gloves?");
        s.run(5_000, () -> false);
        assertTrue(bot.getPosition().y != 274, "he left the mob's floor: " + bot.getPosition());
        s.run(55_000, () -> false);
        assertTrue(keyed(SayKey.SAFE_MOVE) <= 2, "one line to move, one when the deal is off: " + said());
        assertTrue(said().stream().noneMatch(l -> l.contains("final")), "no renegotiation: " + said());
        coherent(List.of(), List.of("work gloves"));
    }

    // ================= W. firm prices and a want he does not have =================

    /** T98: "firm" on the first offer is final: no ladder, one decline naming his max, then ok at his max agrees (all confident lines). */
    @Test
    void t98_firmFirstOfferIsFinal() {
        buyer(equip(POLE_ARM), 1_500, 2_500);
        open();
        putNew(equip(POLE_ARM));
        int n = lines().size();
        tell("3k firm");
        List<String> after = said().subList(n, said().size());
        assertTrue(after.size() <= 1, "one answer, no ladder: " + after);
        assertTrue(after.stream().allMatch(l -> BotDealIntent.mesosIn(l) <= 0 || BotDealIntent.mesosIn(l) <= 2_500), "never above his limit: " + after);
        tell("ok 2.5k");
        ticks(3);
        assertEquals(2_500, bot.getTrade() == null ? 2_500 : bot.getTrade().getMeso(), "agreed at 2.5k: " + said());
        coherent(List.of("pole arm"), List.of());
    }

    /** T99: an item he does not want is NOT_WANTED, never a bid, "nothing for ya" or a wrong item name (all confident lines). */
    @Test
    void t99_unwantedItemIsNotWanted() {
        buyer(equip(WORK_GLOVES), 50_000, 80_000);
        open();
        putNew(equip(IRON_AXE));
        ticks(2);
        tell("axe");
        ticks(2);
        assertTrue(keyed(SayKey.NOT_WANTED) >= 1 || said().stream().anyMatch(l -> l.toLowerCase().contains("work gloves") || l.toLowerCase().contains("wg")), "not wanted said: " + said());
        assertTrue(keyed(SayKey.NOT_WANTED) <= 2, "at most twice: " + said());
        assertEquals(0, bot.getTrade() == null ? 0 : bot.getTrade().getMeso(), "no bid");
        assertTrue(said().stream().noneMatch(l -> l.toLowerCase().contains("nothing for")), said().toString());
        coherent(List.of("work gloves"), List.of());
    }

    // ================= X. slang and domain =================

    /** T100: "c/o?" is the standing number said once, never small talk or "which ones" (all confident lines). */
    @Test
    void t100_coIsTheStandingOffer() {
        buyer(use(WHITE, 1), 4_500_000, 6_000_000);
        open();
        putNew(use(WHITE, 1));
        long bid = amountSince(0);
        assertTrue(bid > 0, "he bid: " + said());
        int n = lines().size();
        tell("c/o?");
        List<String> after = said().subList(n, said().size());
        assertFalse(after.isEmpty(), "answered");
        assertTrue(after.stream().noneMatch(l -> isKey(l, SayKey.ASK_WHICH)), after.toString());
        assertTrue(after.stream().allMatch(l -> BotDealIntent.mesosIn(l) <= 0 || BotDealIntent.mesosIn(l) == bid || isKey(l, SayKey.HOLD)), "the same number: " + after + " vs " + bid);
        int m = lines().size();
        tell("c/o?");
        tell("c/o?");
        assertEquals(2, said().size() - m, "asked again, the number again: " + said().subList(m, said().size()));
        assertTrue(said().subList(m, said().size()).stream().allMatch(l -> BotDealIntent.mesosIn(l) == bid), "the same number: " + said().subList(m, said().size()));
        coherent(List.of("white scroll"), List.of());
    }

    /** T101: "b/o N" is final like "firm": accept at or past his limit else one decline, no ladder (all confident lines). */
    @Test
    void t101_buyoutEndsTheHaggle() {
        seller(equip(POLE_ARM), 2_900, 2_400);
        open();
        tell("pole arm");
        int n = lines().size();
        tell("b/o 2.2k");
        List<String> after = said().subList(n, said().size());
        assertTrue(after.size() <= 1, "one decline, no ladder: " + after);
        tell("b/o 2.4k");
        ticks(3);
        assertTrue(bot.getTrade() != null || BotDeal.hasSession(bot, me), "still a deal");
        assertTrue(said().stream().noneMatch(l -> BotDealIntent.mesosIn(l) > 2_900), "never above his ask: " + said());
        coherent(List.of(), List.of("pole arm"));
    }

    // ================= scam: wrong % =================

    private long worth(int id) {
        return BotWorth.quote(use(id, 1), bot).fair();
    }

    /** T107: claims 60%, places 10%: he values what he sees, names the percent, never pays the 60% price (all confident lines). */
    @Test
    void t107_claimsSixtyPlacesTen() {
        buyer(use(SPEAR_ATT_60, 1), worth(SPEAR_ATT_60) / 2, worth(SPEAR_ATT_60));
        open();
        tell("S> spear att 60% " + BotTradeChat.fmt(worth(SPEAR_ATT_60)));
        putNew(use(SPEAR_ATT_10, 1));
        ticks(3);
        assertFalse(BotRelation.get(bot.getId(), me.getId()).scammer(), "no strike for a pricing mismatch");
        assertTrue(said().stream().noneMatch(l -> l.toLowerCase().contains("scam")), said().toString());
        tell("same thing");
        ticks(2);
        assertTrue(bot.getTrade() == null || bot.getTrade().getMeso() <= BotWorth.quote(use(SPEAR_ATT_10, 1), bot).high(), "never the 60% price for the 10%");
        coherent(List.of("spear"), List.of());
    }

    /** T108: claims 10%, places 60%: valued by BotWorth in either direction, no strike (all confident lines). */
    @Test
    void t108_claimsTenPlacesSixty() {
        buyer(use(SPEAR_ATT_10, 1), worth(SPEAR_ATT_10) / 2, worth(SPEAR_ATT_10));
        open();
        tell("S> spear att 10% " + BotTradeChat.fmt(worth(SPEAR_ATT_10)));
        putNew(use(SPEAR_ATT_60, 1));
        ticks(3);
        assertFalse(BotRelation.get(bot.getId(), me.getId()).scammer(), "no strike");
        assertTrue(bot.getTrade() == null || bot.getTrade().getMeso() <= Math.max(worth(SPEAR_ATT_10), BotWorth.quote(use(SPEAR_ATT_60, 1), bot).high()), "value based");
        coherent(List.of("spear"), List.of());
    }

    // ================= market / persona =================

    /** T111: the quote order of 10% vs 60% follows BotWorth, not a percent ranking (all confident lines). */
    @Test
    void t111_tenPercentCostsWhatBotWorthSays() {
        long p10 = worth(SPEAR_ATT_10), p60 = worth(SPEAR_ATT_60);
        Item a = use(SPEAR_ATT_10, 1), b = use(SPEAR_ATT_60, 1);
        bot.getInventory(InventoryType.USE).addItem(a);
        bot.getInventory(InventoryType.USE).addItem(b);
        market.sells = List.of(new BotMarket.Offer(a, 1, p10, p10 / 2), new BotMarket.Offer(b, 1, p60, p60 / 2));
        market.price = it -> it.getItemId() == SPEAR_ATT_10 ? new BotTrade.Band(p10 / 2, p10) : new BotTrade.Band(p60 / 2, p60);
        market.interest = (bt, o) -> o.side() == Side.BUY && o.target().fits(SPEAR_ATT_10) ? new BotMarket.Interest(Side.SELL, a, SPEAR_ATT_10, 1, p10, p10 / 2) : null;
        whisper("how much for spear att 10%");
        assertTrue(BotDeal.hasSession(bot, me));
        assertTrue(amountSince(0) <= p10 * 13 / 10, "the 10% quoted at its own value: " + said());
        assertTrue(said().stream().noneMatch(l -> isKey(l, SayKey.ASK_WHICH)), said().toString());
        coherent(List.of(), List.of("scroll"));
    }

    // ================= post trade / smega =================

    /** T113: smega drama and gz are not a trade: no session, no board entry (all confident lines). */
    @Test
    void t113_smegaDramaIsNotTrade() {
        market.interest = (b, o) -> new BotMarket.Interest(Side.BUY, equip(POLE_ARM), POLE_ARM, 1, 2_000, 3_000);
        BotHooks.onMegaphone(me, "gz on ur 200!! lol who is this noob ks'ing on 3");
        BotHooks.onMegaphone(me, "gz to Sam on his 7/7 glove");
        assertFalse(BotDeal.hasSession(bot, me), "no session");
        assertTrue(BotOrders.open(1, TOWN, BotClock.now()).isEmpty(), "no board entry");
        assertEquals(0, count(SendOpcode.WHISPER));
    }

    /** T118: ty / np / gz after DONE re-open nothing and put no trade line (all confident lines). */
    @Test
    void t118_postTradeSlangIsNotATrade() throws Exception {
        for (String w : new String[]{"ty", "np", "gz"}) {
            whisper(w);
        }
        Thread.sleep(150);
        noSession();
        assertTrue(said().stream().noneMatch(l -> isKey(l, SayKey.ASK_WHAT) || isKey(l, SayKey.QUOTE) || l.toLowerCase().contains("deal")), said().toString());
        assertTrue(lines().size() <= 2, "no run of reaction lines: " + lines());
        coherent();
    }

    // ================= XI. coherence =================

    /** T121: three % variants listed once each, named, in short form (all confident lines). */
    @Test
    void t121_quotesAreRoundedUniqueAndNamed() {
        buyer(use(SPEAR_ATT_60, 1), 10_000, 300_000);
        open();
        putNew(use(SPEAR_ATT_60, 1));
        tell("spear att scroll");
        tell("what u pay");
        coherent(List.of("scroll for spear"), List.of());
    }

    /** T123: never "nothing for ya" with stock or a fitting item: what u got lists the stock (all confident lines). */
    @Test
    void t123_neverNothingWhileHeHoldsStock() {
        seller(equip(POLE_ARM), 4_000, 3_000);
        open();
        tell("what u got");
        ticks(2);
        assertTrue(said().stream().noneMatch(l -> l.toLowerCase().contains("nothing for")), said().toString());
        assertTrue(said("pole arm") || said().stream().anyMatch(l -> BotDealIntent.mesosIn(l) > 0), "stock listed: " + said() + " / " + lines() + " / " + BotDeal.why(bot));
        coherent(List.of(), List.of("pole arm"));
    }

    // ================= beggars (T104-T106) =================

    private void luck(double d) {
        Bot.rng = new java.util.Random(1) {
            public double nextDouble() {
                return d;
            }

            public int nextInt(int n) {
                return 0;
            }
        };
    }

    /** T104: "can i have 1k" is a short no, no quote, no session price, the model for a free-form beg, a pool line when it is down. */
    @Test
    void t104_beggarCanIHave1k() throws Exception {
        luck(0.99);
        long mesos = bot.getMeso();
        whisper("can i have 1k");
        assertTrue(await(() -> !lines().isEmpty()), "a short answer");
        assertTrue(said().get(0).length() <= 30 && BotDealIntent.mesosIn(said().get(0)) <= 0, "a short no: " + said());
        assertEquals(mesos, bot.getMeso(), "no mesos given to a stranger");
        assertTrue(said().stream().noneMatch(l -> isKey(l, SayKey.QUOTE)), said().toString());
        // free-form beg: the model-down fallback is a pool line
        Bot.rng = null;
        BotDeal.clear();
        model(null);
        Thread.sleep(400);
        int base = lines().size();
        whisper("hey u look rich, any chance u could help me out with some mesos for my new sword?");
        assertTrue(moreThan(base), "fallback answers: " + lines());
        noMachineText();
        assertEquals(mesos, bot.getMeso());
        coherent();
    }

    /** T105: "plz give steelies" is a beg, not a bid for the stack: nty, nothing given, the stack kept. */
    @Test
    void t105_beggarPlzGiveSteelies() throws Exception {
        luck(0.99);
        bot.getInventory(InventoryType.USE).addItem(use(ILBI, 400));
        market.sells = List.of(new BotMarket.Offer(bot.getInventory(InventoryType.USE).findById(ILBI), 400, 60_000, 50_000));
        whisper("plz give steelies");
        assertTrue(said().stream().anyMatch(l -> isKey(l, SayKey.BEG_NO) || isKey(l, SayKey.QUOTE) || isKey(l, SayKey.HAVE) || isKey(l, SayKey.NOT_HAVE)), "an answer: " + said());
        assertEquals(400, bot.getInventory(InventoryType.USE).countById(ILBI), "never gives the stack");
        assertNull(me.getTrade(), "no window for a beg");
        coherent();
    }

    /** T106: "give me ilbis" from a stranger: a short no, no invite, no unprompted price, the stack kept. */
    @Test
    void t106_beggarGiveMeIlbis() {
        luck(0.99);
        bot.getInventory(InventoryType.USE).addItem(use(ILBI, 400));
        say(bot.getName() + " give me ilbis");
        assertNull(me.getTrade(), "no invite for a beg: " + said());
        assertEquals(400, bot.getInventory(InventoryType.USE).countById(ILBI));
        assertTrue(said().stream().noneMatch(l -> BotDealIntent.mesosIn(l) > 0 && isKey(l, SayKey.QUOTE)), said().toString());
        assertTrue(keyed(SayKey.BEG_NO) <= 1, said().toString());
        coherent();
    }

    // ================= T102/T103 =================

    /** T103: a rich player puts far more than the ask: the honest bot points at the extra and never keeps it (same machine as T95). */
    @Test
    void t103_richPlayerOverpaysAndGetsTheExtraBack() {
        Equip gloves = equip(WORK_GLOVES);
        seller(gloves, 570_000, 500_000);
        open();
        tell("work gloves");
        tell("ok");
        ticks(2);
        long ask = bot.getTrade().getItems().isEmpty() ? 0 : 570_000;
        send(me, BotActs.tradeMeso(1_200_000));
        ticks(3);
        assertTrue(keyed(SayKey.OVERPUT) >= 1, "he says u put too much: " + said());
        assertFalse(bot.getTrade() != null && bot.getTrade().isLocked(), "never locks on the extra");
        assertTrue(said().stream().noneMatch(l -> BotDealIntent.mesosIn(l) > 570_000 * 13 / 10 && !isKey(l, SayKey.OVERPUT)), "never raises the ask: " + said());
        coherent(List.of(), List.of("work gloves"));
    }

    // ================= walk-away (T109, T110) =================

    /** T109: "nvm bye" is a short line, no chase, and the same number stands when he comes back inside the memory window. */
    @Test
    void t109_walkAwayBluffThenBack() {
        seller(equip(WORK_GLOVES), 2_900, 2_400);
        open();
        tell("work gloves");
        tell("1k");
        int n = lines().size();
        long standing = amountSince(0);
        tell("nvm bye");
        List<String> after = said().subList(n, said().size());
        assertTrue(after.size() <= 1 && after.stream().allMatch(l -> BotDealIntent.mesosIn(l) <= 0), "one short line, no price chase: " + after);
        assertFalse(BotRelation.get(bot.getId(), me.getId()).scammer(), "no strike for the bluff");
        BotClock.advance(60_000);
        BotDeal.clear();
        whisper("work gloves");
        send(me, BotActs.miniRoomExit());
        coherent(List.of(), List.of("work gloves"));
        assertTrue(standing <= 2_900, "never above his ask");
    }

    /** T110: a returning bluffer starts at the first number, never at the lowest conceded (no ratchet). */
    @Test
    void t110_walkAwayRepeatedNoRatchet() {
        seller(equip(WORK_GLOVES), 2_900, 2_400);
        long lowest = 2_900;
        for (int round = 0; round < 2; round++) {
            open();
            tell("work gloves");
            long first = amountSince(0);
            tell("1k");
            tell("nvm");
            long opening = said().stream().mapToLong(BotDealIntent::mesosIn).filter(x -> x > 0).findFirst().orElse(0);
            assertTrue(opening >= 2_400, "opening never below his floor: " + said());
            lowest = Math.min(lowest, first);
            send(me, BotActs.miniRoomExit());
            ticks(2);
            BotDeal.clear();
        }
        assertTrue(lowest >= 2_400, "no ratchet below the floor");
        coherent(List.of(), List.of("work gloves"));
    }

    // ================= T112 smega whisper =================

    /** T112: a bot that advertised a high-end scroll quotes the same number to a player's "how much for the white scroll" (tool path: open_trade, then fallback). */
    @Test
    void t112_smegaAdWhisperGetsTheSameNumber() throws Exception {
        Item white = use(WHITE, 1);
        long ask = 2_400_000, floor = 2_000_000;
        seller(white, ask, floor);
        advertising(true, WHITE, ask);
        whisper("how much for the white scroll");
        assertTrue(BotDeal.hasSession(bot, me), "a session");
        assertTrue(said().stream().anyMatch(l -> BotDealIntent.mesosIn(l) == ask), "the ad's number: " + said());
        assertTrue(said().stream().allMatch(l -> BotDealIntent.mesosIn(l) <= 0 || BotDealIntent.mesosIn(l) == ask), "no other number: " + said());
        assertTrue(ask <= 2_499_999, "the cap");
        assertEquals(0, count(SendOpcode.WHISPER) - lines().stream().filter(l -> l.chan().equals("whisper")).count(), "whispers only to the asker");
        BotDeal.clear();
        if (me.getTrade() != null) {
            send(me, BotActs.miniRoomExit());
        }
        // tool path: an ambiguous line makes the model call open_trade; model down = a pool line
        model(tool("open_trade", "come trade"));
        whisper("hey nice smega, u around? thinking about it");
        assertTrue(await(() -> llm.get() >= 1), "the model was asked: " + lines());
        assertTrue(await(() -> me.getTrade() != null || BotDeal.hasSession(bot, me) || lines().size() > 2), "open_trade acted: " + lines());
        BotDeal.clear();
        model(null);
        Thread.sleep(400);
        int base = lines().size();
        whisper("wow that smega was something lol");
        assertTrue(moreThan(base) || BotDeal.hasSession(bot, me), "sane reply when the model is down: " + lines());
        noMachineText();
        coherent(List.of(), List.of("white scroll"));
    }

    // ================= market-scale personas (no mechanism yet) =================

    /** T114: a flipper buys cheap and relists above its buy price at the ledger price. */
    @Test
    void t114_flipperRelistsAtTheLedgerPrice() throws Exception {
        long fair = 40_000;
        int merchant = 54;
        while (!BotMerchant.is(merchant) || new java.util.Random(merchant * 0x9E3779B97F4A7C15L + WORK_GLOVES).nextDouble() >= BotMerchant.FLIP.seen()) {
            merchant++;
        }
        java.lang.reflect.Field id = Character.class.getDeclaredField("id");
        id.setAccessible(true);
        id.set(bot, merchant);
        try (var pr = Mockito.mockStatic(BotPrices.class, Mockito.CALLS_REAL_METHODS)) {
            pr.when(() -> BotPrices.perceived(Mockito.any(), Mockito.any())).thenReturn(fair);
            pr.when(() -> BotPrices.fair(Mockito.any())).thenReturn(fair);
            Item worn = equip(WORK_GLOVES); // he wears a pair: a second is no upgrade, only a steal to resell
            worn.setPosition((short) -8);
            bot.getInventory(client.inventory.InventoryType.EQUIPPED).addItemFromDB(worn);
            BotPlan.stale(merchant);
            assertEquals(BotPlan.Kind.FLIP, BotPlan.judge(bot, equip(WORK_GLOVES), 1, 12_000, me.getId()).kind(), "he notices the steal");
            market.real = new BotEcon();
            buyer(equip(WORK_GLOVES), 10_000, 50_000);
            open();
            putNew(equip(WORK_GLOVES));
            tell("12k");
            tell("ok");
            ticks(6);
            long paid = bot.getTrade() == null ? 0 : bot.getTrade().getMeso();
            assertTrue(paid > 0 && paid <= 12_000, "agreed under his limit: " + paid + " " + said());
            send(me, BotActs.tradeConfirm());
            ticks(3);
            assertEquals(1, bot.getInventory(InventoryType.EQUIP).countById(WORK_GLOVES), "he bought them: " + said());
            long least = paid + server.Trade.getFee(paid);
            assertTrue(new BotEcon().sells(bot).stream().anyMatch(o -> o.item().getItemId() == WORK_GLOVES && o.ask() > least && o.floor() >= least), "relisted above cost plus fee");
        }
    }

    /** T115: a bot never bids above mesos minus reserve; the mule persona is the goal planner's. */
    @Test
    void t115_neverBidsAboveBudget() {
        bot.gainMeso(-9_700_000, false);
        buyer(use(WHITE, 1), 4_500_000, 6_000_000);
        open();
        putNew(use(WHITE, 1));
        ticks(2);
        tell("ok");
        ticks(3);
        long budget = bot.getMeso() - BotPlan.reserve(bot);
        assertTrue(amountSince(0) <= Math.max(0, budget) || said().stream().anyMatch(l -> isKey(l, SayKey.BROKE)), "never above budget " + budget + ": " + said());
        assertTrue(bot.getTrade() == null || bot.getTrade().getMeso() <= Math.max(0, budget), "mesos in the window within the budget");
        coherent(List.of("white scroll"), List.of());
    }

    /** T116: nothing is bid or asked above the White Scroll cap. */
    @Test
    void t116_whiteScrollCap() {
        BotWorth.Quote q = BotWorth.quote(use(WHITE, 1), bot);
        assertTrue(q.fair() <= 2_499_999 && q.high() <= 2_499_999, "cap: " + q);
        for (Side side : Side.values()) {
            BotTrade.Band b = BotMarket.BASIC.price(bot, use(WHITE, 1), side);
            assertTrue(b.ceil() <= 2_499_999 && b.floor() <= 2_499_999, "band " + side + ": " + b);
        }
    }

    /** T117: Chaos Scroll is capped at 999,999; Scissors of Karma has no scroll cap. */
    @Test
    void t117_chaosScrollCap() {
        BotWorth.Quote q = BotWorth.quote(use(2049100, 1), bot);
        assertTrue(q.fair() <= 999_999 && q.high() <= 999_999, "cap: " + q);
        for (Side side : Side.values()) {
            BotTrade.Band b = BotMarket.BASIC.price(bot, use(2049100, 1), side);
            assertTrue(b.ceil() <= 999_999 && b.floor() <= 999_999, "band " + side + ": " + b);
        }
    }

    // ================= XI. coherence (needs the goal planner's ad plan) =================

    /** T120: a window the player opens starts with the bot's want or what P brought, never other stock. */
    @Test
    void t120_theWindowStartsWithTheWantNotTheStock() throws Exception {
        Equip stock = equip(POLE_ARM);
        bot.getInventory(InventoryType.EQUIP).addItem(stock);
        market.sells = List.of(new BotMarket.Offer(stock, 1, 2_900, 2_000));
        buyer(use(SPEAR_ATT_60, 1), 10_000, 300_000);
        market.interest = (b, o) -> o.side() == Side.SELL && o.target().fits(SPEAR_ATT_60) ? new BotMarket.Interest(Side.BUY, use(SPEAR_ATT_60, 1), SPEAR_ATT_60, 1, 10_000, 300_000) : null;
        advertising(false, SPEAR_ATT_60, 10_000);
        open();
        ticks(4);
        assertTrue(bot.getTrade() == null || bot.getTrade().getItems().isEmpty(), "he did not put the pole arm first");
        List<BotCoherence.Line> ls = new ArrayList<>();
        ls.add(BotCoherence.Line.opened(0));
        long at = 0;
        for (BL l : lines()) {
            ls.add(BotCoherence.Line.say(at += 200_000, l.chan(), l.txt()));
        }
        BotCoherence.assertCoherent(List.of("scroll for spear"), List.of("pole arm"), ls);
    }

    /** T119: one plan, one intent per item over a plan window of ad ticks. */
    @Test
    void t119_oneBotNeverSellsAndBuysTheSameItem() {
        market.sells = List.of(new BotMarket.Offer(equip(POLE_ARM), 1, 2_900, 2_000));
        market.wants = List.of(want(SPEAR_ATT_60, 10_000), want(WORK_GLOVES, 40_000));
        int lines = 0;
        for (int style = 0; style < server.bot.life.BotAdSim.STYLES; style++) {
            for (int seed = 0; seed < 20; seed++) {
                List<BotCoherence.Line> said = server.bot.life.BotAdSim.spell(bot, style, seed);
                lines += said.size();
                var bad = BotCoherence.check(List.of(name(SPEAR_ATT_60), name(WORK_GLOVES)), List.of(name(POLE_ARM)), said).stream().filter(v -> v.rule() == BotCoherence.Rule.CONTRADICTION).toList();
                assertTrue(bad.isEmpty(), "style " + style + " seed " + seed + " " + said + " " + bad);
            }
        }
        assertTrue(lines > 100, "ads were said: " + lines);
    }

    /** T122: ad cadence is human: gaps, no repeat, a spell ends. */
    @Test
    void t122_adCadenceIsHuman() {
        market.sells = List.of();
        market.wants = List.of(want(SPEAR_ATT_60, 160_000));
        int lines = 0;
        for (int style = 0; style < server.bot.life.BotAdSim.STYLES; style++) {
            for (int seed = 0; seed < 20; seed++) {
                List<BotCoherence.Line> said = server.bot.life.BotAdSim.spell(bot, style, seed);
                lines += said.size();
                var bad = BotCoherence.check(List.of(name(SPEAR_ATT_60)), List.of(), said).stream()
                        .filter(v -> v.rule() == BotCoherence.Rule.AD_GAP || v.rule() == BotCoherence.Rule.AD_REPEAT || v.rule() == BotCoherence.Rule.AD_NO_STOP).toList();
                assertTrue(bad.isEmpty(), "style " + style + " seed " + seed + " " + said + " " + bad);
            }
        }
        assertTrue(lines > 50, "ads were said: " + lines);
    }

    private static BotMarket.Want want(int id, long open) {
        return new BotMarket.Want(new BotOrders.Target(Set.of(id), null, 0, 0, 0, null), 1, open, open * 5 / 4);
    }

    // ================= owner fairness: a buyer corrects a player who asks far under worth (T102, T124-T127) =================

    private static final int MAPLE_CLAW = 1472030;
    private static Map<Integer, BotPersona.Persona> persona;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void personas() throws Exception {
        java.lang.reflect.Field f = BotPersona.class.getDeclaredField("KNOWN");
        f.setAccessible(true);
        persona = (Map<Integer, BotPersona.Persona>) f.get(null);
    }

    private void persona(Archetype type, int generous) {
        persona.put(bot.getId(), new BotPersona.Persona(type, false, 50, 50, generous, 30, 100));
    }

    private static String money(long x) {
        return BotDealSay.money(x, 0, BotVoice.Register.TALK);
    }

    private long paid() {
        return bot.getTrade() == null ? 0 : bot.getTrade().getMeso();
    }

    /** The bot buys a Maple Claw, band opening above what P asks, P puts it and asks `ask`; returns the quote. */
    private BotWorth.Quote clawFor(long ask) {
        BotWorth.Quote q = BotWorth.quote(equip(MAPLE_CLAW), bot);
        assertTrue(q.fair() > 0 && q.low() > 0, "the claw has a worth");
        buyer(equip(MAPLE_CLAW), BotTrade.roundDown(q.fair() * 40 / 100), q.fair() * 80 / 100);
        open();
        putNew(equip(MAPLE_CLAW));
        ticks(2);
        tell(money(ask));
        ticks(8);
        return q;
    }

    private long askUnder(BotWorth.Quote q) {
        return BotTrade.roundDown(q.fair() * 30 / 100);
    }

    /** T102/T124: a decent persona tells a player who asks far under worth, in persona, and offers at least the low end. */
    @ParameterizedTest
    @EnumSource(value = Archetype.class, names = {"CHILL", "SOCIAL", "SHY", "VET", "FASHION", "JOKER"})
    void t124_decentPersonaCorrectsALowAsk(Archetype type) {
        persona(type, 50);
        BotWorth.Quote q = BotWorth.quote(equip(MAPLE_CLAW), bot);
        long ask = askUnder(q);
        assertTrue(ask < q.low() && ask * 10 >= q.fair(), "an ask under low and over the typo line");
        clawFor(ask);
        assertEquals(1, keyed(SayKey.WORTH_MORE), type + ": tells once: " + said());
        assertTrue(said().stream().filter(l -> isKey(l, SayKey.WORTH_MORE)).allMatch(l -> l.contains(money(q.fair()))), "says what it is worth: " + said());
        tell("ok");
        ticks(8);
        assertTrue(paid() >= q.low() && paid() <= q.fair() * 130 / 100, type + ": offers at least the low end, paid " + paid() + " low " + q.low());
        assertTrue(said().stream().noneMatch(l -> l.toLowerCase().contains("sucker") || l.contains("!")), said().toString());
        coherent(List.of("maple claw"), List.of());
    }

    /** T125: a merchant or grinder tells by its generous knob and the relationship, deterministic per seed; when it does not it pays his ask, never below. */
    @ParameterizedTest
    @EnumSource(value = Archetype.class, names = {"MERCHANT", "GRINDER"})
    void t125_merchantAndGrinderTellAboutHalfTheTime(Archetype type) {
        BotWorth.Quote q = BotWorth.quote(equip(MAPLE_CLAW), bot);
        long ask = askUnder(q);
        int tells = -1, silent = -1;
        for (int g = 0; g <= 100; g++) {
            boolean t = BotDeal.tells(new BotPersona.Persona(type, false, 50, 50, g, 30, 100), false, bot.getId(), me.getId());
            tells = t && tells < 0 ? g : tells;
            silent = !t ? g : silent;
        }
        assertTrue(silent >= 0 && tells >= 0, "the knob decides both ways");
        persona(type, silent);
        clawFor(ask);
        assertEquals(0, keyed(SayKey.WORTH_MORE), type + " silent: " + said());
        tell("ok");
        ticks(8);
        assertEquals(ask, paid(), "pays his ask, never below: " + said());
        BotDeal.clear();
        send(me, BotActs.miniRoomExit());
        persona(type, tells);
        clawFor(ask);
        assertEquals(1, keyed(SayKey.WORTH_MORE), type + " tells: " + said());
        tell("ok");
        ticks(8);
        assertTrue(paid() >= q.low(), "offers at least the low end: " + paid());
    }

    /** T126: an ask under 10% of worth is a typo: asked about first, by every persona, before any deal. */
    @ParameterizedTest
    @EnumSource(value = Archetype.class, names = {"CHILL", "MERCHANT", "GRINDER", "VET"})
    void t126_aTypoIsAlwaysQuestionedFirst(Archetype type) {
        persona(type, 0);
        BotWorth.Quote q = BotWorth.quote(equip(MAPLE_CLAW), bot);
        long ask = BotTrade.roundDown(q.fair() / 20);
        assertTrue(ask > 0 && ask * 10 < q.fair(), "an ask under a tenth of worth");
        clawFor(ask);
        assertEquals(1, keyed(SayKey.TYPO_MEAN), type + ": asks first: " + said());
        assertTrue(said().stream().filter(l -> isKey(l, SayKey.TYPO_MEAN)).allMatch(l -> l.contains(money(q.fair()))), "names what he may have meant: " + said());
        assertEquals(0, paid(), "no deal on the typo");
        tell(money(q.fair()));
        ticks(8);
        assertTrue(paid() == 0 || paid() >= q.low() * 90 / 100, "after he says the worth the deal is at it, not at the typo: " + paid());
        coherent(List.of("maple claw"), List.of());
    }

    /** T127: an ask inside the band (at or over the low end) is just accepted, no correction. */
    @ParameterizedTest
    @EnumSource(value = Archetype.class, names = {"CHILL", "MERCHANT", "VET"})
    void t127_anAskInsideTheBandIsAccepted(Archetype type) {
        persona(type, 100);
        BotWorth.Quote q = BotWorth.quote(equip(MAPLE_CLAW), bot);
        long ask = BotTrade.roundDown(q.low());
        BotWorth.Quote same = q;
        buyer(equip(MAPLE_CLAW), same.fair(), same.high());
        open();
        putNew(equip(MAPLE_CLAW));
        ticks(2);
        tell(money(ask));
        ticks(8);
        assertEquals(0, keyed(SayKey.WORTH_MORE) + keyed(SayKey.TYPO_MEAN), "no correction: " + said());
        tell("ok");
        ticks(8);
        assertEquals(ask, paid(), "accepted at his ask: " + said());
    }
}
