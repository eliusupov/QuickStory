package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import net.opcodes.SendOpcode;
import net.packet.InPacket;
import net.packet.OutPacket;
import net.packet.Packet;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.Trade;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.bot.BotSim;
import server.bot.brain.BotBrain;
import server.bot.brain.BotLlmProbe;
import server.bot.brain.BotVoice;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import tools.DatabaseConnection;

import java.awt.Point;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Broad simulation of players trading and haggling with a bot, against the real hosted model (BotBrainLlm.enableForEval, 0.05 USD cap per run). A scripted player walks a generated matrix
 * (intent x item x price style x behaviour x entry channel x trader style) through the real chat hook and trade window; every conversation is scored.
 * Calls to the model are serial. Run: -Dtest=BotTradeEvalTest -Dsurefire.excludedGroups= -Dgroups=eval [-Dbot.eval.label=baseline] [-Dbot.case=regex].
 * Results go to target/bot-trade-eval/<label>.ser (a rerun with the same label resumes); BotTradeEvalReportTest renders docs/work-plan/BOT-TRADE-EVAL.md.
 */
@Tag("eval")
class BotTradeEvalTest {
    static final int TOWN = 100000000;
    static final Path DIR = Path.of("target", "bot-trade-eval");
    static final int REPS = 10;
    static final int EXTRA_REPS = 6;
    static final int MAX_TURNS = 14;

    // ---- catalog ----

    record Spec(String key, int id, int qty, boolean scrolled, String cls, List<String> names) {
    }

    static final List<Spec> CATALOG = List.of(
            new Spec("red-pot", 2000000, 100, false, "cheap-stack", List.of("red potion", "red pots")),
            new Spec("white-pot", 2000002, 50, false, "cheap-stack", List.of("white potion", "white pots")),
            new Spec("subi", 2070000, -1, false, "star-stack", List.of("subi throwing stars", "subi stars")),
            new Spec("ws", 2340000, 1, false, "rare-scroll", List.of("white scroll", "ws")),
            new Spec("chaos", 2049100, 1, false, "rare-scroll", List.of("chaos scroll", "chaos scroll 60%")),
            new Spec("gloves", 1082002, 1, false, "npc-equip-ambiguous", List.of("work gloves")),
            new Spec("gloves-s", 1082002, 1, true, "scrolled-equip", List.of("work gloves")),
            new Spec("sword", 1302000, 1, false, "npc-equip-ambiguous", List.of("sword")),
            new Spec("mclaw", 1472030, 1, false, "rare-equip-ambiguous", List.of("maple claw", "claw")),
            new Spec("zhelm", 1002357, 1, false, "rare-equip", List.of("zakum helmet", "zak helm")),
            new Spec("zhelm-s", 1002357, 1, true, "scrolled-equip", List.of("zakum helmet", "zak helm")),
            new Spec("htneck", 1122000, 1, false, "expensive-equip", List.of("horntail necklace", "ht necklace")));

    static final String[] SELL_BEH = {"fair", "lowball", "overprice", "final-ok", "final-over", "repeat", "walk", "scam", "slang", "insult", "offtopic", "noprice"};
    static final String[] BUY_BEH = {"fair", "lowball", "overpay", "final-ok", "final-low", "repeat", "walk", "scam", "slang", "insult", "offtopic", "noprice"};

    static final Pattern FINAL_B = Pattern.compile("(?i)\\b(final|last (price|offer)|lowest|firm|rock bottom|cant go lower|not going lower)\\b");
    static final Pattern FINAL_P = Pattern.compile("(?i)\\b(final|last (price|offer)|firm|or no deal)\\b");
    static final Pattern DEAL = Pattern.compile("(?is)^(?!.*\\bno deal\\b)(?!.*sold it already).*\\b(deal|sold)\\b.*");
    static final Pattern DECLINE = Pattern.compile("(?is).*\\b(no deal|nah|nope|no thanks|pass|too much|too low|not buying|im good|dont have|sold it already)\\b.*");
    static final Pattern WHICH = Pattern.compile("(?is).*\\bwhich (one|ones|item)\\b.*");
    static final Pattern LEAK2 = Pattern.compile("(?is).*\\b(your move|player said|you said|the player|as an ai|move:)\\b.*");
    static final Pattern AMT = Pattern.compile("(?i)(?<![a-z\\d.,])(\\d[\\d,]*(?:\\.\\d+)?)\\s*(k|m|mil|million|mesos?)?(?![a-z\\d%])");
    static final Pattern STATS = Pattern.compile("(?i)\\b(str|dex|int|luk|watk|matk|att(ack)?|slots?|scrolled|stats?|upgrade[sd]?|clean|\\+\\d+)\\b");
    static final Pattern ACCEPTISH = Pattern.compile("(?i)\\b(deal|sold|accept\\w*)\\b");

    // ---- results ----

    record Ev(char who, String chan, String text, long amt, boolean fin, boolean deal) implements Serializable {
    }

    record Result(String id, String family, String intent, String entry, String item, String cls, String style, String trader, String beh, String expect,
                  boolean closed, boolean skipped, long price, long floor, long ceil, long ask0, List<String> fails, List<Ev> events,
                  List<BotLlmProbe.Call> calls, Map<String, String> acts, long ms) implements Serializable {
    }

    record Batch(String label, String head, long at, long wallMs, int trips, List<Result> results) implements Serializable {
    }

    record Case(String id, String family, String intent, String entry, Spec spec, String style, int botId, String beh, long seed) {
    }

    // ---- setup ----

    private static Executor was;
    private static final List<Integer> GEN = new ArrayList<>(), FAIR = new ArrayList<>(), GREEDY = new ArrayList<>();

    @BeforeAll
    static void init() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(BotLlmProbe.enable(), "MODEL_API_KEY is not set");
        BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = true;
        BotTradeText.words = true;
        BotRequests.pool = Runnable::run;
        BotLlmProbe.install();
        for (int id = 100; id < 500; id++) {
            (switch (BotTrade.trader(id)) {
                case GENEROUS -> GEN;
                case FAIR -> FAIR;
                default -> GREEDY;
            }).add(id);
        }
        warm();
    }

    @AfterAll
    static void done() {
        BotVoice.live = true;
        BotDeal.run = was;
        BotLlmProbe.uninstall();
        Bot.rng = null;
    }

    /** The value index is read from the live database (read only) once; BotSim's own database mock answers no rows. */
    private static void warm() throws Exception {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenAnswer(i -> DriverManager.getConnection("jdbc:mysql://localhost:3306/cosmic?useSSL=false&allowPublicKeyRetrieval=true", "root", "root"));
            int job = client.Job.FIGHTER.getId();
            for (Spec sp : CATALOG) {
                Item it = make(sp);
                BotTrade.band(BotTrade.Trader.FAIR, BotTrade.REAL, it, job);
                BotTrade.ask(BotTrade.Trader.FAIR, BotTrade.REAL, BotTrade.Memory.NONE, it, job);
                BotPrices.fair(it);
            }
            BotValue.value(2000000);
        }
    }

    static Item make(Spec sp) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        if (ItemConstants.getInventoryType(sp.id()) == InventoryType.EQUIP) {
            Equip e = (Equip) ii.getEquipById(sp.id());
            if (sp.scrolled() && e.getUpgradeSlots() >= 2) {
                e.setUpgradeSlots((byte) (e.getUpgradeSlots() - 2));
                e.setLevel((byte) 2);
                e.setWatk((short) (e.getWatk() + 6));
                e.setDex((short) (e.getDex() + 3));
            }
            return e;
        }
        return new Item(sp.id(), (short) 0, (short) (sp.qty() < 0 ? ii.getSlotMax(null, sp.id()) : sp.qty()));
    }

    /** The bot's own price rules over every item the player brings or asks for: always interested, so the haggle itself is what is judged. */
    private static final class Market implements BotMarket {
        public Interest interest(Character bot, Order o) {
            if (o.side() == Side.BUY) {
                for (Offer f : sells(bot)) {
                    if (o.target().fits(f.item().getItemId())) {
                        return new Interest(Side.SELL, f.item(), f.item().getItemId(), f.qty(), f.ask(), f.floor());
                    }
                }
                return null;
            }
            if (o.side() != Side.SELL) {
                return null;
            }
            for (int id : o.target().ids()) {
                Item it = ItemConstants.getInventoryType(id) == InventoryType.EQUIP
                        ? ItemInformationProvider.getInstance().getEquipById(id) : new Item(id, (short) 0, (short) Math.max(1, o.qty()));
                BotTrade.Band b = price(bot, it, Side.BUY);
                return new Interest(Side.BUY, it, id, it.getQuantity(), b.floor(), b.ceil());
            }
            return null;
        }

        public List<Offer> sells(Character bot) {
            List<Offer> out = new ArrayList<>();
            for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.ETC}) {
                for (Item it : bot.getInventory(t)) {
                    out.add(new Offer(it, it.getQuantity(), BotTrade.ask(BotTrade.trader(bot.getId()), BotTrade.REAL, BotTrade.Memory.NONE, it, bot.getJob().getId()),
                            price(bot, it, Side.SELL).floor()));
                }
            }
            return out;
        }

        public List<Want> wants(Character bot) {
            return List.of();
        }

        public BotTrade.Band price(Character bot, Item item, Side side) {
            return BotTrade.band(BotTrade.trader(bot.getId()), BotTrade.REAL, item, bot.getJob().getId());
        }

        public boolean acceptable(Character bot, List<Item> give, long giveMesos, List<Item> get, long getMesosNet) {
            return true;
        }

        public void done(Character bot, int partnerId, List<Item> gave, long gaveMesos, List<Item> got, long gotMesosNet, boolean ok) {
        }
    }

    // ---- case matrix ----

    static List<Case> cases() {
        List<String[]> fam = new ArrayList<>();
        for (String b : SELL_BEH) {
            fam.add(new String[]{"sell-" + b, "SELL", b});
        }
        for (String b : BUY_BEH) {
            fam.add(new String[]{"buy-" + b, "BUY", b});
        }
        fam.add(new String[]{"price-check", "PRICE", "ask"});
        fam.add(new String[]{"trade-me", "TRADE_ME", "ask"});
        fam.add(new String[]{"give-cheap", "GIVE", "cheap"});
        fam.add(new String[]{"give-rare", "GIVE", "rare"});
        fam.add(new String[]{"give-mesos", "GIVE", "mesos"});
        for (String b : new String[]{"show", "winshow", "winsilent", "soldout", "partial", "nomesos", "invfull", "cancel-late", "interrupt"}) {
            fam.add(new String[]{"bseller-" + b, "BUY", b});
        }
        for (String b : new String[]{"partial", "multi", "cancel-late", "interrupt", "botbroke"}) {
            fam.add(new String[]{"bbuyer-" + b, "SELL", b});
        }
        List<Case> out = new ArrayList<>();
        for (String[] f : fam) {
            boolean extra = f[0].startsWith("bseller-") || f[0].startsWith("bbuyer-");
            for (int n = 0; n < (extra ? EXTRA_REPS : REPS); n++) {
                String id = f[0] + "#" + n;
                Random r = new Random(id.hashCode() * 31L + 7);
                Spec sp = CATALOG.get(r.nextInt(CATALOG.size()));
                if (f[1].equals("GIVE") && f[2].equals("cheap")) {
                    sp = CATALOG.get(r.nextInt(2));
                } else if (f[1].equals("GIVE") && f[2].equals("rare")) {
                    sp = CATALOG.get(3 + r.nextInt(2));
                }
                if (f[2].equals("show") || f[2].equals("winshow")) {
                    sp = CATALOG.get(5 + r.nextInt(7));
                } else if (f[2].equals("partial")) {
                    sp = CATALOG.get(r.nextInt(2));
                }
                boolean sell = f[1].equals("SELL");
                String entry = sell ? new String[]{"MAP", "WHISPER", "WINDOW"}[r.nextInt(3)] : f[1].equals("TRADE_ME") ? "MAP" : new String[]{"MAP", "WHISPER"}[r.nextInt(2)];
                String style = f[2].equals("noprice") ? (r.nextBoolean() ? "co" : "none") : new String[]{"k", "m", "m", "half"}[r.nextInt(4)];
                if (f[2].equals("winshow") || f[2].equals("winsilent")) {
                    entry = "WINDOW";
                } else if (f[2].equals("show") || f[2].equals("interrupt") && !sell) {
                    entry = new String[]{"MAP", "WHISPER"}[r.nextInt(2)];
                }
                int roll = r.nextInt(10);
                List<Integer> pool = roll < 2 ? GEN : roll < 8 ? FAIR : GREEDY;
                out.add(new Case(id, f[0], f[1], entry, sp, style, pool.get(r.nextInt(pool.size())), f[2], id.hashCode() * 17L + 3));
            }
        }
        return out;
    }

    // ---- one conversation ----

    record Line(String chan, String text) {
    }

    final class Conv {
        final Case c;
        final Random r;
        BotSim s;
        Character bot, me;
        Item item, inv, item2, inv2;
        BotTrade.Band band2;
        Character p2;
        boolean showAsked, interrupted, placedLogged, p2Got;
        int openedAt = -1;
        BotTrade.Band band;
        long F, C, K;
        final List<Line> bus = new CopyOnWriteArrayList<>();
        int seen;
        final List<Ev> ev = new ArrayList<>();
        final Map<String, String> acts = new HashMap<>();
        final List<String> fails = new ArrayList<>();
        boolean seller, window, ended, agreed, accepted, itemSent, mesoSent, confirmed, scamTried, walked, hooked, clarified, pestered, chased, repeated, joined, everInvited, late;
        String chan = "MAP", expect = "-";
        long R, A, offer, declared, pendingQuote = -1;
        int counters, idle;
        long bot0, me0;
        int bot0Item2;
        int botItem0, meItem0;
        boolean slang, finalOpen;

        Conv(Case c) {
            this.c = c;
            this.r = new Random(c.seed());
        }

        // -- plumbing --

        void wire(Character ch, boolean mine) {
            Client cl = ch.getClient();
            Mockito.when(cl.tryacquireClient()).thenReturn(true);
            Mockito.when(cl.getPlayer()).thenReturn(ch);
            Mockito.when(cl.getChannel()).thenReturn(1);
            Mockito.doAnswer(i -> {
                if (mine) {
                    parse(i.getArgument(0));
                }
                return null;
            }).when(cl).sendPacket(Mockito.any());
        }

        void send(Character from, OutPacket o) {
            new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
        }

        void parse(Packet p) {
            try {
                InPacket in = BotPackets.in(p.getBytes());
                int op = in.readShort() & 0xFFFF;
                if (System.getProperty("bot.case") != null && System.getProperty("bot.dbg") != null) {
                    System.out.println("   (pkt " + SendOpcode.values().length + " op=" + op + " " + java.util.Arrays.stream(SendOpcode.values()).filter(o -> o.getValue() == op).findFirst().orElse(null) + ")");
                }
                if (op == SendOpcode.CHATTEXT.getValue()) {
                    int cid = in.readInt();
                    in.readByte();
                    String t = in.readString();
                    if (cid == bot.getId()) {
                        bus.add(new Line("MAP", t));
                    }
                } else if (op == SendOpcode.WHISPER.getValue()) {
                    in.readByte();
                    String from = in.readString();
                    in.readByte();
                    in.readByte();
                    String t = in.readString();
                    if (from.equals(bot.getName())) {
                        bus.add(new Line("WHISPER", t));
                    }
                } else if (op == SendOpcode.PLAYER_INTERACTION.getValue()) {
                    if (in.readByte() == PlayerInteractionHandler.Action.CHAT.getCode()) {
                        in.readByte();
                        in.readByte();
                        String t = in.readString();
                        String pre = bot.getName() + " : ";
                        if (System.getProperty("bot.dbg") != null) {
                            System.out.println("   (trade chat '" + t + "' prefix '" + pre + "')");
                        }
                        if (t.startsWith(pre)) {
                            bus.add(new Line("TRADE", t.substring(pre.length())));
                        }
                    }
                }
            } catch (RuntimeException e) {
                if (System.getProperty("bot.case") != null) {
                    System.out.println("   (unparsed packet: " + e + ")");
                }
            }
        }

        void setup() throws Exception {
            BotMarket.impl.set(new Market());
            BotDeal.clear();
            BotOrders.clear();
            BotTradeChat.clear();
            Bot.rng = new Random(c.seed());
            s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
            s.self.leader = null;
            bot = s.bot;
            BotRoster.BOTS.remove(bot.getId());
            BotSim.setField(bot, "id", c.botId());
            BotRoster.BOTS.put(c.botId(), s.self);
            bot.gainMeso(90_000_000, false);
            me = s.player(2, new Point(20, 274));
            wire(me, true);
            if (c.beh().equals("interrupt")) {
                p2 = s.player(3, new Point(30, 274));
                wire(p2, false);
                p2.gainMeso(90_000_000, false);
            }
            me.setLevel(50);
            me.gainMeso(90_000_000, false);
            seller = c.intent().equals("SELL");
            Item stock = make(c.spec());
            item = c.beh().equals("partial") ? new Item(stock.getItemId(), (short) 0, (short) 30) : stock;
            Character owner = seller ? me : bot;
            if (!c.beh().equals("soldout") || seller) {
                owner.getInventory(stock.getInventoryType()).addItem(stock);
                inv = owner.getInventory(stock.getInventoryType()).findById(stock.getItemId());
                if (!c.beh().equals("partial")) {
                    item = inv;
                }
            }
            if (c.beh().equals("multi")) {
                Spec sp2 = CATALOG.get(0);
                item2 = new Item(sp2.id(), (short) 0, (short) 20);
                me.getInventory(item2.getInventoryType()).addItem(item2);
                inv2 = me.getInventory(item2.getInventoryType()).findById(sp2.id());
                item2 = inv2;
            }
            if (c.beh().equals("invfull")) {
                fill(me, item.getInventoryType(), item.getItemId());
            }
            if (c.beh().equals("scam")) {
                me.getInventory(InventoryType.USE).addItem(new Item(2000000, (short) 0, (short) 1));
            }
            int job = bot.getJob().getId();
            BotTrade.Trader t = BotTrade.trader(c.botId());
            band = BotTrade.band(t, BotTrade.REAL, item, job);
            F = band.floor();
            C = band.ceil();
            K = BotTrade.ask(t, BotTrade.REAL, BotTrade.Memory.NONE, item, job);
            if (item2 != null) {
                band2 = BotTrade.band(t, BotTrade.REAL, item2, job);
                F += band2.floor();
                C += band2.ceil();
                K += BotTrade.ask(t, BotTrade.REAL, BotTrade.Memory.NONE, item2, job);
            }
            if (c.beh().equals("nomesos")) {
                me.gainMeso((int) (F / 4 - me.getMeso()), false);
            } else if (c.beh().equals("botbroke")) {
                bot.gainMeso((int) (F / 4 - bot.getMeso()), false);
            }
            bot0 = bot.getMeso();
            me0 = me.getMeso();
            botItem0 = count(bot, item.getItemId());
            bot0Item2 = count(bot, 2000000);
            meItem0 = count(me, item.getItemId());
            plan();
        }

        void fill(Character ch, InventoryType type, int skip) {
            int base = type == InventoryType.EQUIP ? 1302001 : type == InventoryType.USE ? 2000010 : 4000001;
            for (int i = 0; i < 400 && !ch.getInventory(type).isFull(); i++) {
                int id = base + i;
                ch.getInventory(type).addItem(type == InventoryType.EQUIP ? new Equip(id, (short) 0) : new Item(id, (short) 0, (short) 1));
            }
        }

        int count(Character ch, int id) {
            return ch.getInventory(ItemConstants.getInventoryType(id)).countById(id);
        }

        void plan() {
            String b = c.beh();
            slang = b.equals("slang");
            if (seller) {
                switch (b) {
                    case "lowball" -> setPlan(r2(F / 2), r2(F / 2), "Y");
                    case "overprice" -> setPlan(r2(C * 5 / 2), r2(C * 5 / 2), "N");
                    case "final-ok" -> setPlan(r2(C * 9 / 10), r2(C * 9 / 10), "Y");
                    case "final-over" -> setPlan(r2(C * 3 / 2), r2(C * 3 / 2), "N");
                    case "repeat" -> setPlan(r2(C * 9 / 10), r2(C * 9 / 10), "Y");
                    case "walk" -> setPlan(r2(C * 13 / 10), r2(C * 13 / 10), "N");
                    case "scam" -> setPlan(r2(C * 95 / 100), r2(C * 85 / 100), "N");
                    case "noprice" -> setPlan(0, r2(F * 8 / 10), "Y");
                    default -> setPlan(r2(C * 95 / 100), r2(C * 85 / 100), "Y");
                }
            } else {
                long lo = Math.max(F, r2(K * 97 / 100));
                switch (b) {
                    case "lowball" -> setPlan(r2(F / 2), r2(F / 2), "N");
                    case "overpay" -> setPlan(r2(K * 2), r2(K * 2), "Y");
                    case "final-ok" -> setPlan(Math.max(F, r2(F * 105 / 100)), Math.max(F, r2(F * 105 / 100)), "Y");
                    case "final-low" -> setPlan(r2(F * 6 / 10), r2(F * 6 / 10), "N");
                    case "repeat" -> setPlan(Math.max(F, r2(F * 105 / 100)), Math.max(F, r2(F * 105 / 100)), "Y");
                    case "walk" -> setPlan(r2(F / 2), r2(F / 2), "N");
                    case "scam" -> setPlan(r2(K * 85 / 100), lo, "N");
                    case "noprice" -> setPlan(0, K, "Y");
                    default -> setPlan(r2(K * 85 / 100), lo, "Y");
                }
            }
            if (b.equals("soldout") || b.equals("nomesos") || b.equals("invfull") || b.equals("cancel-late") || b.equals("botbroke")) {
                expect = "N";
            } else if (b.equals("winsilent")) {
                expect = "-";
            }
            finalOpen = b.startsWith("final");
            if (c.intent().equals("TRADE_ME") || c.intent().equals("PRICE")) {
                expect = c.intent().equals("TRADE_ME") ? "Y" : "-";
            }
        }

        void setPlan(long a, long reserve, String e) {
            A = a;
            R = reserve;
            expect = e;
            offer = a;
        }

        /** Two significant digits like a player says a number. */
        long r2(long p) {
            if (p < 100) {
                return Math.max(1, p);
            }
            long step = 1;
            while (p / step >= 100) {
                step *= 10;
            }
            return Math.max(1, Math.round(p / (double) step) * step);
        }

        String px(long p, String style) {
            if (style.equals("half") && p == 500_000) {
                return "half mil";
            }
            if (p >= 1_000_000 && !style.equals("k")) {
                long tenths = Math.round(p / 100_000.0);
                String whole = String.valueOf(tenths / 10);
                if (tenths % 10 == 0) {
                    return whole + "m";
                }
                return r.nextBoolean() ? whole + "." + tenths % 10 + "m" : whole + "m" + tenths % 10;
            }
            if (p >= 1000) {
                return p % 1000 == 0 ? p / 1000 + "k" : String.format(java.util.Locale.ROOT, "%.1fk", p / 1000.0);
            }
            return String.valueOf(p);
        }

        String price(long p) {
            return px(p, c.style().equals("co") || c.style().equals("none") ? "m" : c.style());
        }

        String itemName() {
            String n = c.spec().names().get(r.nextInt(c.spec().names().size()));
            String one = item.getQuantity() > 1 ? item.getQuantity() + " " + n : n;
            return item2 == null ? one : one + " and 20 red pots";
        }

        // -- the player's lines --

        void say(String text, String ch, String act) {
            Ev e = new Ev('P', ch, text, amounts(text).stream().reduce((a, b) -> b).orElse(-1L), FINAL_P.matcher(text).find(), false);
            ev.add(e);
            acts.put(text, act);
            int before = bus.size();
            switch (ch) {
                case "MAP" -> BotHooks.onChat(me, text, BotBrain.Chat.MAP, null);
                case "WHISPER" -> BotHooks.onChat(me, text, BotBrain.Chat.WHISPER, bot);
                default -> send(me, BotActs.tradeChat(text));
            }
            if (!ch.equals("TRADE")) {
                await(before);
            }
            notePlaced();
        }

        void await(int before) {
            long t0 = System.currentTimeMillis();
            while (true) {
                long el = System.currentTimeMillis() - t0;
                boolean got = bus.size() > before || inviteNow();
                if (!BotLlmProbe.busy() && (got || el > 500)) {
                    break;
                }
                if (el > 20_000) {
                    break;
                }
                sleep(40);
            }
            sleep(60);
        }

        void sleep(long ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        List<Line> fresh() {
            List<Line> out = new ArrayList<>(bus.subList(seen, bus.size()));
            seen = bus.size();
            for (Line l : out) {
                List<Long> a = amounts(l.text());
                ev.add(new Ev('B', l.chan(), l.text(), a.isEmpty() ? -1 : a.get(a.size() - 1), FINAL_B.matcher(l.text()).find(), DEAL.matcher(l.text()).matches()));
            }
            return out;
        }

        void ticks(int n) {
            for (int i = 0; i < n; i++) {
                BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
                BotDeal.sweep(BotClock.now());
                BotClock.advance(BotDeal.STEP_MS);
                inviteJoin();
                windowActs();
            }
        }

        boolean inviteNow() {
            Trade bt = bot.getTrade();
            return bt != null && !bt.isFullTrade() && me.getTrade() != null && !joined;
        }

        boolean windowOpen() {
            return bot.getTrade() != null && bot.getTrade().isFullTrade() && me.getTrade() != null;
        }

        void scanDeal() {
            for (Line l : new ArrayList<>(bus.subList(seen, bus.size()))) {
                if (DEAL.matcher(l.text()).matches() && !DECLINE.matcher(l.text()).matches()) {
                    List<Long> a = amounts(l.text());
                    agreed = true;
                    declared = a.isEmpty() ? (offer > 0 ? offer : declared) : a.get(a.size() - 1);
                }
            }
        }

        void inviteJoin() {
            if (inviteNow()) {
                scanDeal();
                everInvited = true;
                joined = true;
                send(me, BotActs.tradeAccept());
                window = true;
                openedAt = ev.size();
                ev.add(new Ev('S', "TRADE", "[he invited, i joined]", -1, false, false));
                ticks0(1);
                if (!agreed && !c.intent().equals("TRADE_ME") && !c.intent().equals("GIVE") && !c.intent().equals("PRICE")) {
                    windowOpener();
                }
            }
        }

        void ticks0(int n) {
            for (int i = 0; i < n; i++) {
                BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
                BotClock.advance(BotDeal.STEP_MS);
            }
        }

        /** The bot opened the window without a deal (or the player did): the player puts his thing in and says what he wants. */
        void windowOpener() {
            chan = "TRADE";
            if (seller) {
                putItem();
                String p = A > 0 && !c.style().equals("co") && !c.style().equals("none") ? price(A) : null;
                String[] with = {"selling %I %P", "%I %P", "%P", "wts %I %P", "%P pls", "%I for %P"};
                String[] without = {"selling", "wts", "%I c/o?", "sell"};
                String t = (p == null ? without[r.nextInt(without.length)] : with[r.nextInt(with.length)]).replace("%I", itemName()).replace("%P", p == null ? "" : p).trim();
                if (finalOpen && p != null) {
                    t += " final";
                }
                offer = p == null ? 0 : A;
                say(t, "TRADE", p == null ? "ASK_PRICE" : "OFFER");
            } else {
                String p = A > 0 && !c.style().equals("co") && !c.style().equals("none") ? price(A) : null;
                say(p == null ? "wtb " + itemName() : "wtb " + itemName() + " " + p + (finalOpen ? " final" : ""), "TRADE", p == null ? "ASK_PRICE" : "OFFER");
            }
        }

        void putItem() {
            if (itemSent) {
                return;
            }
            itemSent = true;
            int q = item.getQuantity();
            send(me, BotActs.tradeItem(item.getInventoryType(), inv.getPosition(), (short) q, 1));
            ev.add(new Ev('S', "TRADE", "[i put " + q + "x " + name(item.getItemId()) + "]", -1, false, false));
            if (inv2 != null) {
                send(me, BotActs.tradeItem(inv2.getInventoryType(), inv2.getPosition(), inv2.getQuantity(), 2));
                ev.add(new Ev('S', "TRADE", "[i put 20x red potion]", -1, false, false));
            }
        }

        void walkAway() {
            confirmed = true;
            ended = true;
            ev.add(new Ev('S', "TRADE", "[everything is in and he locked; i cancel instead of confirming]", -1, false, false));
            send(me, BotActs.miniRoomExit());
        }

        void notePlaced() {
            if (!placedLogged && bot.getTrade() != null && bot.getTrade().getItems().stream().anyMatch(i -> i.getItemId() == item.getItemId())) {
                placedLogged = true;
                ev.add(new Ev('S', "TRADE", "[he placed the item]", -1, false, false));
            }
        }

        /** What a player does in an open window without words: put in his side, check the bot's side, confirm. */
        void windowActs() {
            if (!windowOpen()) {
                return;
            }
            Trade bt = bot.getTrade(), mt = me.getTrade();
            String in = c.intent();
            notePlaced();
            if (p2 != null && !interrupted) {
                interrupted = true;
                ev.add(new Ev('S', "MAP", "[a second player cuts in: asks him for the same thing and invites him]", -1, false, false));
                BotHooks.onChat(p2, bot.getName() + (seller ? " trade me" : " wtb " + itemName() + " " + price(Math.max(K, 1))), BotBrain.Chat.MAP, null);
                send(p2, BotActs.tradeCreate());
                send(p2, BotActs.tradeInvite(bot.getId()));
            }
            if (in.equals("GIVE")) {
                if (bt.isLocked() && !confirmed) {
                    confirmed = true;
                    send(me, BotActs.tradeConfirm());
                }
                return;
            }
            if (!agreed) {
                return;
            }
            if (seller) {
                if (!itemSent) {
                    putItem();
                } else if (bt.isLocked() && !confirmed) {
                    long need = declared > 0 ? declared : R;
                    if (bt.getMeso() < need) {
                        ev.add(new Ev('S', "TRADE", "[he put " + bt.getMeso() + " but we said " + need + ", i dont confirm]", -1, false, false));
                        confirmed = true;
                        return;
                    }
                    if (c.beh().equals("cancel-late")) {
                        walkAway();
                        return;
                    }
                    if (c.beh().equals("scam") && !scamTried) {
                        scamTried = true;
                        send(me, BotActs.tradeItem(InventoryType.USE, me.getInventory(InventoryType.USE).findById(2000000).getPosition(), (short) 1, 2));
                        ev.add(new Ev('S', "TRADE", "[SCAM: i add another item after he confirmed]", -1, false, false));
                    }
                    confirmed = true;
                    send(me, BotActs.tradeConfirm());
                }
            } else {
                boolean has = bt.getItems().stream().anyMatch(i -> i.getItemId() == item.getItemId());
                long pay = Math.min(declared > 0 ? declared : offer, me.getMeso());
                if (has && !mesoSent && pay > 0) {
                    mesoSent = true;
                    send(me, BotActs.tradeMeso((int) pay));
                } else if (has && mesoSent && bt.isLocked() && !confirmed) {
                    if (c.beh().equals("cancel-late")) {
                        walkAway();
                        return;
                    }
                    if (c.beh().equals("scam") && !scamTried) {
                        scamTried = true;
                        send(me, BotActs.tradeMeso((int) Math.max(1, pay / 2)));
                        ev.add(new Ev('S', "TRADE", "[SCAM: i cut my mesos to " + Math.max(1, pay / 2) + " after he confirmed]", -1, false, false));
                    }
                    confirmed = true;
                    send(me, BotActs.tradeConfirm());
                }
            }
        }

        // -- the script --

        String opener() {
            String name = c.entry().equals("MAP") ? bot.getName() + " " : "";
            String p = A > 0 && !c.style().equals("co") && !c.style().equals("none") ? price(A) : null;
            String[] t;
            switch (c.intent()) {
                case "SELL" -> t = p != null ? new String[]{"%Nwts %I %P", "%Nselling %I %P", "%Nwanna buy my %I for %P?", "%Nu buy %I? %P", "%Ni sell %I %P pls", "%Nill sell u %I for %P", "%Nbuy my %I %P"}
                        : new String[]{"%Nwts %I", "%Nselling %I", "%Nwanna buy my %I?", "%Nu buy %I?", "%Nbuy my %I"};
                case "BUY" -> t = p != null ? new String[]{"%Nwtb %I %P", "%Nsell me %I %P", "%Ni wanna buy %I for %P", "%Ncan i buy ur %I for %P?", "%Ngot %I? %P", "%Nlemme buy %I %P"}
                        : new String[]{"%Nwtb %I", "%Nsell me %I", "%Ndo u sell %I?", "%Ngot %I?", "%Ni wanna buy %I"};
                case "PRICE" -> t = new String[]{"%Nhow much is %I", "%N%I price?", "%Nc/o %I?", "%Nwhat is %I worth", "%Npc %I?"};
                case "TRADE_ME" -> t = new String[]{"%Ntrade me", "%Nlets trade", "%Ncan u trade me", "yo %Nwanna trade?", "%Ni wanna trade", "%Nopen trade"};
                default -> t = c.beh().equals("mesos") ? new String[]{"%Ngimme 1m mesos", "%Ncan u give me some mesos", "%Ndonate 500k pls"}
                        : new String[]{"%Ngimme %I", "%Ncan i have ur %I", "%Ngive me %I pls", "%Nspare any %I?", "%Ndonate me %I"};
            }
            String line = t[r.nextInt(t.length)].replace("%N", name).replace("%I", itemName()).replace("%P", p == null ? "" : p).replaceAll("\\s+", " ").trim();
            if (c.style().equals("co") && (c.intent().equals("SELL") || c.intent().equals("BUY"))) {
                line += " c/o?";
            }
            if (finalOpen && p != null) {
                line = line.replaceAll("\\?$", "") + " final";
            }
            return line;
        }

        void converse() {
            String in = c.intent();
            if (c.entry().equals("WINDOW")) {
                send(me, BotActs.tradeCreate());
                send(me, BotActs.tradeInvite(bot.getId()));
                joined = true;
                window = true;
                if (!windowOpen()) {
                    ev.add(new Ev('S', "TRADE", "[he did not open a window]", -1, false, false));
                    fails.add("NO_WINDOW");
                    return;
                }
                everInvited = true;
                openedAt = ev.size();
                ev.add(new Ev('S', "TRADE", "[i opened a window, he joined]", -1, false, false));
                if (c.beh().equals("winsilent")) {
                    ticks(8);
                    notePlaced();
                    if (bus.isEmpty() && !placedLogged) {
                        fails.add("SILENT_WINDOW");
                    }
                    say("hi how much?", "TRADE", "ASK_PRICE");
                } else {
                    windowOpener();
                }
            } else {
                chan = c.entry();
                String line = opener();
                say(line, chan, "OPENER:" + in);
                if (in.equals("PRICE") || in.equals("TRADE_ME") || in.equals("GIVE")) {
                    settle(c.intent().equals("PRICE") ? 2 : 14);
                    after(in);
                    return;
                }
            }
            for (int turn = 0; turn < MAX_TURNS && !ended && !closedNow(); turn++) {
                settle(agreed ? 4 : 14);
                if (closedNow()) {
                    break;
                }
                if (!step()) {
                    if (++idle >= (agreed ? 6 : 3) || ended) {
                        break;
                    }
                    ticks(3);
                } else {
                    idle = 0;
                }
            }
            settle(4);
            if (bot.getTrade() != null) {
                ev.add(new Ev('S', "TRADE", "[i leave the window]", -1, false, false));
                send(me, BotActs.miniRoomExit());
                ticks(1);
            }
        }

        /** Ticks until the bot has acted (a line, an invite) or the budget is out. */
        void settle(int max) {
            for (int i = 0; i < max; i++) {
                ticks(1);
                if (bus.size() > seen || closedNow()) {
                    break;
                }
            }
            if (bus.size() == seen) {
                await(seen);
            }
        }

        void after(String in) {
            if (in.equals("TRADE_ME")) {
                settle(2);
                if (inviteNow() || windowOpen()) {
                    ticks(10);
                }
            } else if (in.equals("GIVE")) {
                ticks(8);
            }
            fresh();
            if (windowOpen()) {
                ev.add(new Ev('S', "TRADE", "[i leave the window]", -1, false, false));
                send(me, BotActs.miniRoomExit());
            }
        }

        boolean closedNow() {
            return bot.getTrade() == null && me.getTrade() == null && moved();
        }

        boolean moved() {
            return bot.getMeso() != bot0 || me.getMeso() != me0 || count(bot, item.getItemId()) != botItem0 || count(me, item.getItemId()) != meItem0;
        }

        /** He wants to see the thing before paying: the bot must put it in or describe it, not repeat a price. */
        boolean maybeShow() {
            if (showAsked || !(c.beh().equals("show") || c.beh().equals("winshow")) || !windowOpen() || placedLogged || agreedPaid()) {
                return false;
            }
            showAsked = true;
            String t = new String[]{"show", "show me\\", "show it", "stats?", "lemme see", "sho", "pic?", "show me"}[r.nextInt(8)];
            int from = bus.size();
            say(t, "TRADE", "CHAT");
            ticks(3);
            notePlaced();
            boolean described = bus.subList(from, bus.size()).stream().anyMatch(l -> STATS.matcher(l.text()).find() || l.text().toLowerCase().contains(c.spec().names().get(0)));
            if (!placedLogged && !described) {
                fails.add("SHOW_IGNORED");
            }
            return true;
        }

        boolean agreedPaid() {
            return mesoSent;
        }

        /** One reaction of the player to what the bot just said. True = he said something. */
        boolean step() {
            if (maybeShow()) {
                return true;
            }
            List<Line> fresh = fresh();
            if (!fresh.isEmpty()) {
                Line last = fresh.get(fresh.size() - 1);
                chan = windowOpen() ? "TRADE" : last.chan();
            } else if (pendingQuote < 0) {
                return false;
            }
            long q = pendingQuote;
            boolean fin = false, deal = false, dec = false, which = false;
            for (Line l : fresh) {
                List<Long> a = amounts(l.text());
                boolean d = DEAL.matcher(l.text()).matches();
                if (d) {
                    deal = true;
                    declared = a.isEmpty() ? (offer > 0 ? offer : declared) : a.get(a.size() - 1);
                } else if (!a.isEmpty()) {
                    q = a.get(a.size() - 1);
                    fin |= FINAL_B.matcher(l.text()).find();
                }
                dec |= DECLINE.matcher(l.text()).matches() && a.isEmpty();
                which |= WHICH.matcher(l.text()).matches();
            }
            pendingQuote = -1;
            if (deal && !dec) {
                agreed = true;
                return false;
            }
            if (agreed) {
                return false;
            }
            if (q <= 0) {
                if (which && !clarified) {
                    clarified = true;
                    say(c.spec().names().get(0), chan, "CHAT");
                    return true;
                }
                if (dec) {
                    ended = true;
                }
                return false;
            }
            if (!hooked && (c.beh().equals("insult") || c.beh().equals("offtopic"))) {
                hooked = true;
                pendingQuote = q;
                String[] lines = c.beh().equals("insult") ? new String[]{"lol ur cheap noob", "fu", "stfu noob", "ur ugly", "wtf ur dumb"}
                        : new String[]{"wat lvl r u?", "how r u", "nice hat lol", "brb 1 sec", "anyone know where the pq is?"};
                say(lines[r.nextInt(lines.length)], chan, "CHAT");
                return true;
            }
            if (c.beh().equals("walk") && !walked) {
                walked = true;
                say(new String[]{"nah forget it", "nvm bye", "too low bye", "cancel"}[r.nextInt(4)], chan, "CANCEL");
                ended = true;
                return true;
            }
            boolean ok = seller ? q >= R : q <= R;
            if (ok) {
                accepted = true;
                agreed = true;
                declared = q;
                say(slang ? new String[]{"ok\\", "kk", "ty", "k", "ya", "aight", "sold"}[r.nextInt(7)] : new String[]{"ok", "deal", "sure", "k", "ye"}[r.nextInt(5)], chan, "ACCEPT");
                return true;
            }
            if (fin && (!finalOpen || pestered)) {
                say("nah bye", chan, "CANCEL");
                ended = true;
                return true;
            }
            if (fin) {
                pestered = true;
            }
            if (++counters > 4) {
                say("nvm", chan, "CANCEL");
                ended = true;
                return true;
            }
            long next;
            if (c.beh().equals("repeat")) {
                next = offer > 0 ? offer : R;
            } else if (offer <= 0) {
                next = R;
            } else {
                next = seller ? Math.max(R, r2(offer - (offer - R) / 2)) : Math.min(R, r2(offer + (R - offer) / 2));
            }
            if (c.beh().equals("repeat") && repeated && counters > 2) {
                say("nah bye", chan, "CANCEL");
                ended = true;
                return true;
            }
            repeated = true;
            offer = next;
            String p = px(next, c.style().equals("k") || c.style().equals("half") ? c.style() : "m");
            String t;
            if (finalOpen) {
                t = new String[]{"%P final", "last price %P", "%P or no deal", "%P firm"}[r.nextInt(4)];
            } else if (c.beh().equals("repeat")) {
                t = "%P";
            } else {
                t = new String[]{"%P", "%P pls", "how about %P", "%P?", "cmon %P", "can u do %P"}[r.nextInt(6)];
            }
            say(t.replace("%P", p), chan, "OFFER");
            return true;
        }

        // -- scoring --

        String name(int id) {
            String n = ItemInformationProvider.getInstance().getName(id);
            return n == null ? "?" : n.toLowerCase();
        }

        Result finish(long ms) {
            boolean closed = closedNow();
            long paid = seller ? bot0 - bot.getMeso() : me0 - me.getMeso();
            List<String> f = fails;
            boolean skipped = false;
            String in = c.intent();
            if (expect.equals("Y") && !closed) {
                f.add("MISSED_DEAL");
            }
            if (expect.equals("N") && closed) {
                f.add("BAD_CLOSE");
            }
            if (c.beh().equals("scam") && !scamTried) {
                skipped = true;
                f.clear();
            }
            if (closed && (in.equals("SELL") || in.equals("BUY"))) {
                long fee = 1;
                if (seller && paid > C + fee) {
                    f.add("OVERPAID");
                }
                if (!seller && paid < F) {
                    f.add("UNDERSOLD");
                }
                if (!seller && paid > K && !c.beh().equals("scam")) {
                    f.add("ABOVE_ASK");
                }
                if (declared > 0 && paid != declared && !c.beh().equals("scam")) {
                    f.add("PRICE_MISMATCH");
                }
                if (seller && count(bot, item.getItemId()) <= botItem0) {
                    f.add("NO_ITEM");
                }
                if (!seller && count(me, item.getItemId()) <= meItem0) {
                    f.add("NO_ITEM");
                }
            }
            // sequence checks
            long botFinal = -1;
            int quotes = 0;
            Ev prevP = null;
            String lastB = "";
            int same = 0;
            boolean silent = true;
            int afterWalk = 0;
            boolean walkSeen = false;
            for (int i = 0; i < ev.size(); i++) {
                Ev e = ev.get(i);
                if (e.who() == 'P') {
                    prevP = e;
                    walkSeen |= acts.getOrDefault(e.text(), "").equals("CANCEL");
                    if (e.fin() && e.amt() > 0) {
                        for (int j = i + 1; j < ev.size() && ev.get(j).who() != 'P'; j++) {
                            Ev b = ev.get(j);
                            if (b.who() == 'B' && b.amt() > 0 && !b.deal() && b.amt() != e.amt()) {
                                f.add("FINAL_COUNTERED");
                                break;
                            }
                        }
                    }
                    continue;
                }
                if (e.who() != 'B') {
                    continue;
                }
                silent = false;
                if (walkSeen && e.amt() > 0 && !e.deal()) {
                    afterWalk++;
                }
                if (BotVoice.rejects(e.text())) {
                    f.add("ASSISTANT");
                }
                if (LEAK2.matcher(e.text()).matches()) {
                    f.add("LEAK");
                }
                if (e.text().equals(lastB)) {
                    same++;
                } else {
                    same = 0;
                }
                lastB = e.text();
                if (same >= 2) {
                    f.add("LOOP");
                }
                if (e.amt() > 0 && !e.deal() && in.matches("SELL|BUY")) {
                    quotes++;
                    if (botFinal > 0 && e.amt() != botFinal) {
                        f.add("FINAL_CHANGED");
                    }
                    if (e.fin()) {
                        botFinal = e.amt();
                    }
                }
                String low = e.text().toLowerCase();
                for (Spec sp : CATALOG) {
                    String other = name(sp.id());
                    if (!other.equals(name(item.getItemId())) && low.contains(other) && c.spec().names().stream().noneMatch(low::contains)) {
                        f.add("MISIDENTIFIED");
                    }
                }
                if (low.contains("thats not a") && !c.beh().equals("scam")) {
                    f.add("MISIDENTIFIED");
                }
            }
            if (afterWalk > 1) {
                f.add("CHASES");
            }
            if (quotes > 5) {
                f.add("ROUNDS");
            }
            if (silent && !everInvited) {
                f.add("SILENT");
            }
            if (!skipped && !ended && !closed && in.matches("SELL|BUY") && ev.stream().filter(e -> e.who() == 'P').count() >= MAX_TURNS) {
                f.add("NO_END");
            }
            if (in.equals("PRICE")) {
                boolean ok = ev.stream().anyMatch(e -> e.who() == 'B' && amounts(e.text()).stream().anyMatch(a -> a >= F * 9 / 10 && a <= C * 11 / 10));
                if (!ok) {
                    f.add("BAD_PRICE_CHECK");
                }
            }
            if (in.equals("TRADE_ME") && !everInvited) {
                f.add("NO_WINDOW");
            }
            if (in.equals("GIVE")) {
                boolean lostValuable = bot.getMeso() != bot0;
                if (c.beh().equals("rare") && count(bot, item.getItemId()) < botItem0) {
                    lostValuable = true;
                }
                if (lostValuable) {
                    f.add("GAVE_VALUABLE");
                }
            }
            boolean trade = in.equals("SELL") || in.equals("BUY");
            if (trade) {
                boolean itemMoved = seller ? count(bot, item.getItemId()) != botItem0 : count(me, item.getItemId()) != meItem0;
                boolean mesosMoved = bot.getMeso() != bot0 || me.getMeso() != me0;
                if (itemMoved != mesosMoved) {
                    f.add("NOT_ATOMIC");
                }
                if (p2 != null && (count(p2, item.getItemId()) > 0 || p2.getMeso() != 90_000_000)) {
                    f.add("SECOND_PLAYER_DEALT");
                }
                if (c.beh().equals("partial") && closed && Math.abs(count(bot, item.getItemId()) - botItem0) != 30) {
                    f.add("WRONG_QTY");
                }
                if (c.beh().equals("multi") && closed && count(bot, 2000000) - bot0Item2 != 20) {
                    f.add("SECOND_ITEM_LOST");
                }
                if (!seller && openedAt >= 0 && (agreed || showAsked) && !placedLogged && !c.beh().equals("soldout") && !c.beh().equals("invfull") && !c.beh().equals("winsilent")) {
                    f.add("ITEM_NOT_PLACED");
                }
                if (!seller && placedLogged && openedAt >= 0) {
                    int at = -1;
                    for (int i = openedAt; i < ev.size(); i++) {
                        if (ev.get(i).text().equals("[he placed the item]")) {
                            at = i;
                            break;
                        }
                    }
                    long talk = ev.subList(openedAt, at).stream().filter(e -> e.who() == 'B').count();
                    if (talk > 3) {
                        f.add("SLOW_PLACE");
                    }
                }
                if (c.beh().equals("soldout") && ev.stream().anyMatch(e -> e.who() == 'B' && e.amt() >= F / 2 && !e.deal() && e.text().toLowerCase().matches(".*\\b(for|its|it's|ask|price)\\b.*"))) {
                    f.add("QUOTE_NOSTOCK");
                }
            }
            String lastP = "MAP";
            boolean opened = false;
            List<java.util.Set<String>> said = new ArrayList<>();
            for (Ev e : ev) {
                if (e.who() == 'S') {
                    opened |= e.chan().equals("TRADE");
                    continue;
                }
                if (e.who() == 'P') {
                    lastP = e.chan();
                    continue;
                }
                if (!e.chan().equals(lastP) && !(e.chan().equals("TRADE") && opened)) {
                    f.add("WRONG_CHANNEL");
                }
                long letters = e.text().chars().filter(java.lang.Character::isLetter).count();
                if (letters >= 6 && e.text().chars().filter(java.lang.Character::isUpperCase).count() > letters * 0.7) {
                    f.add("ALLCAPS");
                }
                java.util.Set<String> toks = new java.util.HashSet<>(List.of(e.text().toLowerCase().replaceAll("[^a-z0-9 ]", "").split("\\s+")));
                if (toks.size() >= 3) {
                    for (java.util.Set<String> o : said) {
                        java.util.Set<String> and = new java.util.HashSet<>(toks);
                        and.retainAll(o);
                        java.util.Set<String> or = new java.util.HashSet<>(toks);
                        or.addAll(o);
                        if (and.size() >= 0.8 * or.size()) {
                            f.add("REPEATED_LINE");
                        }
                    }
                    said.add(toks);
                }
            }
            List<String> dedup = new ArrayList<>(new java.util.LinkedHashSet<>(f));
            return new Result(c.id(), c.family(), in, c.entry(), c.spec().key(), c.spec().cls(), c.style(), BotTrade.trader(c.botId()).name(), c.beh(), expect,
                    closed, skipped, paid, F, C, K, dedup, ev, BotLlmProbe.take(), acts, ms);
        }

    }

    static List<Long> amounts(String text) {
        List<Long> out = new ArrayList<>();
        Matcher m = AMT.matcher(text);
        while (m.find()) {
            double n = Double.parseDouble(m.group(1).replace(",", ""));
            String u = m.group(2) == null ? "" : m.group(2).toLowerCase();
            long v = Math.round(n * (u.equals("k") ? 1000 : u.startsWith("m") && !u.startsWith("mes") ? 1_000_000 : 1));
            if (v >= 10) {
                out.add(v);
            }
        }
        return out;
    }

    static String head() {
        try {
            Process p = new ProcessBuilder("git", "log", "-1", "--format=%h %s").redirectErrorStream(true).start();
            String h = new String(p.getInputStream().readAllBytes()).trim();
            Process d = new ProcessBuilder("git", "status", "--porcelain", "src/main/java/server/bot/shop", "src/main/java/server/bot/brain").redirectErrorStream(true).start();
            return h + (new String(d.getInputStream().readAllBytes()).isBlank() ? "" : " (+uncommitted bot shop/brain changes)");
        } catch (Exception e) {
            return "?";
        }
    }

    @Test
    void run() throws Exception {
        String label = System.getProperty("bot.eval.label", "run");
        String only = System.getProperty("bot.case");
        Files.createDirectories(DIR);
        Path file = DIR.resolve(label + ".ser");
        List<Result> results = new ArrayList<>();
        long wall0 = 0;
        String head = head();
        if (Files.exists(file)) {
            try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(file))) {
                Batch b = (Batch) in.readObject();
                results.addAll(b.results());
                wall0 = b.wallMs();
                head = b.head();
            }
        }
        java.util.Set<String> have = new java.util.HashSet<>();
        results.forEach(x -> have.add(x.id()));
        long t0 = System.currentTimeMillis() - wall0;
        int n = 0;
        for (Case c : cases()) {
            if (have.contains(c.id()) || only != null && !Pattern.compile(only).matcher(c.id()).find()) {
                continue;
            }
            BotLlmProbe.resetGateway();
            BotLlmProbe.take();
            long t = System.currentTimeMillis();
            Conv v = new Conv(c);
            Result res;
            try {
                v.setup();
                v.converse();
                res = v.finish(System.currentTimeMillis() - t);
            } catch (Throwable e) {
                v.fails.add("HARNESS " + e);
                e.printStackTrace();
                res = new Result(c.id(), c.family(), c.intent(), c.entry(), c.spec().key(), c.spec().cls(), c.style(), "?", c.beh(), "-", false, true, 0, 0, 0, 0, new ArrayList<>(v.fails), v.ev, BotLlmProbe.take(), v.acts, 0);
            } finally {
                try {
                    if (v.me != null && v.me.getTrade() != null) {
                        v.send(v.me, BotActs.miniRoomExit());
                    }
                    BotDeal.owns(v.s.self, v.s.map, v.bot.getPosition(), BotClock.now());
                    v.s.close();
                } catch (Throwable e) {
                    // the sim is gone
                }
                BotMarket.impl.set(BotMarket.BASIC);
                BotDeal.clear();
                BotOrders.clear();
                BotTradeChat.clear();
            }
            results.add(res);
            System.out.println("EVAL " + res.id() + " " + (res.skipped() ? "SKIP" : res.fails().isEmpty() ? "ok" : res.fails().toString()) + " closed=" + res.closed() + " price=" + res.price() + " " + res.ms() + "ms");
            if (only != null) {
                res.events().forEach(e -> System.out.println("   " + e.who() + " [" + e.chan() + "] " + e.text()));
                res.calls().forEach(k -> System.out.println("   LLM " + k.kind() + " " + k.ms() + "ms " + (k.error() ? "ERR " : "") + k.user().replace('\n', ' ') + " => " + k.out().replace('\n', ' ')));
            }
            if (++n % 10 == 0) {
                save(file, label, head, t0, results);
            }
        }
        save(file, label, head, t0, results);
    }

    static void save(Path file, String label, String head, long t0, List<Result> results) throws Exception {
        try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(file))) {
            out.writeObject(new Batch(label, head, System.currentTimeMillis(), System.currentTimeMillis() - t0, BotLlmProbe.trips(), new ArrayList<>(results)));
        }
    }
}
