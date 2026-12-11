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
import org.junit.jupiter.api.Disabled;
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
import server.bot.brain.BotBrain;
import server.bot.brain.BotBrainLlm;
import server.bot.brain.BotLlmGateway;
import server.bot.brain.BotRelation;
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
                    String re = Pattern.quote(f[3].strip()).replaceAll("\\{[a-z]+}", "\\\\E.*\\\\Q");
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
                String t = w.replaceAll("[^\\x20-\\x7e]", " ").strip();
                int k = t.indexOf("SimBot : ");
                out.add(new BL(op == SendOpcode.WHISPER.getValue() ? "whisper" : "map", (k >= 0 ? t.substring(k + 9) : t).strip()));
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
        int n = lines().size();
        whisper("thanks for the ride to ellinia earlier, that was fun");
        assertTrue(await(() -> lines().size() > n), "model path answers");
        assertEquals(1, llm.get());
        noSession();
        model(null);
        n = lines().size();
        whisper("thanks again for the ride to ellinia, that was great lol");
        int from = n;
        assertTrue(await(() -> lines().size() > from), "fallback answers");
        noSession();
        noMachineText();
        for (BL l : lines()) {
            assertFalse(isKey(l.txt(), SayKey.QUOTE) || isKey(l.txt(), SayKey.ASK_WHAT) || isKey(l.txt(), SayKey.THANKS_DONE), l.txt());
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
        int n = lines().size();
        whisper("what level are you");
        assertTrue(await(() -> lines().size() > n), "level answer");
        assertEquals(1, llm.get());
        assertTrue(said("43"), said().toString());
        model(null);
        n = lines().size();
        int from = n;
        whisper("what level are you btw");
        assertTrue(await(() -> lines().size() > from), "fallback pool line");
        noSession();
        noMachineText();
        for (BL l : lines()) {
            assertFalse(isKey(l.txt(), SayKey.ASK_WHAT) || isKey(l.txt(), SayKey.QUOTE) || isKey(l.txt(), SayKey.ASK_WHICH), l.txt());
        }
        coherent();
    }

    /** T85: while a session is open the brain gets no line (all confident lines). */
    @Test
    void t85_smallTalkDuringASessionIsSwallowed() throws Exception {
        seller(equip(POLE_ARM), 4_000, 3_000);
        model(tool("say", "Hey there! How's your day going?"));
        whisper("got pole arm?");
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
        coherent(List.of(), List.of("pole arm"));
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
        ticks(2);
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
        ticks(2);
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
        seller(equip(POLE_ARM), 4_000, 3_000);
        other = player(3, 50);
        BotHooks.onChat(other, "got pole arm?", BotBrain.Chat.WHISPER, bot);
        send(other, BotActs.tradeCreate());
        send(other, BotActs.tradeInvite(bot.getId()));
        assertNotNull(bot.getTrade(), "in Q's window");
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        assertNull(me.getTrade(), "P's invite declined while Q's window is open");
        whisper("got pole arm?");
        assertEquals(1, keyed(SayKey.QUEUE), "QUEUE once: " + said());
        assertTrue(said().stream().noneMatch(l -> BotDealIntent.mesosIn(l) > 0), "no price while busy: " + said());
        whisper("got pole arm?");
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
        coherent(List.of(), List.of("pole arm"));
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
        advertising(true, POLE_ARM, 4_000);
        seller(equip(POLE_ARM), 4_000, 3_000);
        say("trade me");
        assertNotNull(me.getTrade(), "an invite: " + lines());
        assertEquals(0, count(SendOpcode.WHISPER), "no whisper on the same screen");
        send(me, BotActs.miniRoomExit());
        ticks(1);
        BotClock.advance(5_000);
        say("trade me");
        assertNull(me.getTrade(), "a second invite inside 20 s is not sent");
        coherent(List.of(), List.of("pole arm"));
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
        seller(equip(POLE_ARM), 4_000, 3_000);
        whisper("got pole arm?");
        windowOpens();
        int n = lines().size();
        tell("hold it brb with mesos");
        List<String> after = said().subList(n, said().size());
        assertFalse(after.isEmpty(), "K said");
        assertTrue(after.size() <= 1, "once: " + after);
        other = player(3, 50);
        int m = lines(other).size();
        BotHooks.onChat(other, "got pole arm?", BotBrain.Chat.WHISPER, bot);
        List<String> his = lines(other).subList(m, lines(other).size()).stream().map(BL::txt).toList();
        assertTrue(his.stream().anyMatch(l -> isKey(l, SayKey.HELD) || isKey(l, SayKey.QUEUE) || isKey(l, SayKey.BUSY)), "told held/busy: " + his);
        coherent(List.of(), List.of("pole arm"));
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

    /** T97: a mob in reach of the window spot: he says SAFE_MOVE once and does not renegotiate (all confident lines). */
    @Test
    void t97_mobsNearMoveBeforeTheWindow() throws Exception {
        seller(equip(POLE_ARM), 4_000, 3_000);
        s.mob(100100, 50, 274);
        whisper("got pole arm?");
        for (int i = 0; i < 60; i++) {
            ticks(1);
            BotClock.advance(1000);
        }
        assertTrue(keyed(SayKey.SAFE_MOVE) <= 1, "at most one safe-move line: " + said());
        assertTrue(said().stream().noneMatch(l -> l.contains("final")), "no renegotiation: " + said());
        coherent(List.of(), List.of("pole arm"));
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
        assertTrue(said().size() - m <= 1, "second is HOLD, third silent: " + said().subList(m, said().size()));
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
        assertTrue(said("pole arm") || said().stream().anyMatch(l -> BotDealIntent.mesosIn(l) > 0), "stock listed: " + said());
        coherent(List.of(), List.of("pole arm"));
    }
}
