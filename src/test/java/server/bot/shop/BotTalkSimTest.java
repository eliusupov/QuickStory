package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A player whispers a bot, trades with him (chat in the window) and completes; then two bots trade. The rows are asserted, and the documented transcript query is run on them. */
class BotTalkSimTest {
    private static final int TOWN = 100000000;
    private static final int WHITE = 2340000, STAR = 2070000;
    private static final long OPEN = 4_500_000, LIMIT = 6_000_000;
    private static Executor was;

    private static class Stub implements BotMarket {
        public Interest interest(Character bot, Order o) {
            return o.side() == Side.SELL && o.target().fits(WHITE) ? new Interest(Side.BUY, new Item(WHITE, (short) 0, (short) 1), WHITE, 1, OPEN, LIMIT) : null;
        }

        public List<Offer> sells(Character bot) {
            return List.of();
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

    private final List<BotTalk.Row> rows = new CopyOnWriteArrayList<>();
    private BotSim s;
    private Character bot, me;

    @BeforeAll
    static void init() {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeText.words = false;
        BotTradeChat.words = false;
    }

    @AfterAll
    static void done() {
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
        BotTradeText.words = true;
        BotTradeChat.words = true;
    }

    @BeforeEach
    void setUp() throws Exception {
        BotMarket.impl.set(new Stub());
        BotDeal.clear();
        BotTalk.capture(rows::addAll);
        s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        bot = s.bot;
        bot.setName("bSenpai");
        bot.gainMeso(10_000_000, false);
    }

    private void player() throws Exception {
        me = s.player(2, new Point(20, 274));
        me.setName("LongBoi");
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        me.setLevel(30);
        me.getInventory(InventoryType.USE).addItem(new Item(WHITE, (short) 0, (short) 1));
    }

    @AfterEach
    void tearDown() throws Exception {
        BotTalk.capture(null);
        s.close();
        BotMarket.impl.set(BotMarket.BASIC);
        BotDeal.clear();
    }

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) {
            BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
            BotClock.advance(BotDeal.STEP_MS);
        }
    }

    private List<BotTalk.Row> of(String kind) {
        BotTalk.flush();
        return rows.stream().filter(r -> r.kind().equals(kind)).toList();
    }

    private boolean said(String chan, int from, int to, String text) {
        return of("SAY").stream().anyMatch(r -> r.chan().equals(chan) && r.charId() == from && r.partner() == to && r.txt().equals(text));
    }

    @Test
    void whisperTradeWithChatAndComplete() throws Exception {
        player();
        BotHooks.onChat(me, "wts white scroll", BotBrain.Chat.WHISPER, bot);
        assertTrue(said("whisper", me.getId(), bot.getId(), "wts white scroll"), "his whisper to the bot: " + of("SAY"));

        assertNotNull(me.getTrade(), "on the same map he opens the window himself: " + of("SAY"));
        send(me, BotActs.tradeAccept());
        Item it = me.getInventory(InventoryType.USE).findById(WHITE);
        send(me, BotActs.tradeItem(InventoryType.USE, it.getPosition(), (short) 1, 1));
        send(me, BotActs.tradeChat("selling white scroll"));
        send(me, BotActs.tradeChat("ok"));
        ticks(1);
        send(me, BotActs.tradeChat("ok\\"));
        ticks(3);
        send(me, BotActs.tradeConfirm());
        assertNull(bot.getTrade());

        assertEquals(1, of("TRADE_INVITE").size());
        assertEquals(bot.getId(), of("TRADE_INVITE").get(0).charId(), "same map: he invites");
        assertEquals(1, of("TRADE_ANSWER").stream().filter(r -> r.charId() == me.getId() && r.a() == 1).count(), "the player accepted");
        BotTalk.Row item = of("TRADE_ITEM").get(0);
        assertEquals(WHITE, item.a());
        assertTrue(item.txt().contains("White Scroll"), item.txt());
        assertTrue(said("trade", me.getId(), bot.getId(), "selling white scroll"));
        assertTrue(of("SAY").stream().anyMatch(r -> r.charId() == bot.getId() && r.partner() == me.getId() && r.chan().equals("trade") && r.note().startsWith("template")), "his window line is tagged: " + of("SAY"));
        assertTrue(of("TRADE_MESO").stream().anyMatch(r -> r.charId() == bot.getId() && r.a() == 4_500_000));
        assertEquals(2, of("TRADE_CONFIRM").size(), "both locked");
        List<BotTalk.Row> done = of("TRADE_DONE");
        assertEquals(1, done.size(), "one row per trade");
        assertTrue(done.get(0).txt().contains("White Scroll") && done.get(0).txt().contains("4,500,000 mesos"), done.get(0).txt());
        assertTrue(done.get(0).map() == TOWN && done.get(0).at() > 0);

        transcript(done.get(0));
    }

    @Test
    void aCancelledTradeSaysWhy() throws Exception {
        player();
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        BotClock.advance(76_000);
        BotDeal.sweep(BotClock.now());
        assertNull(bot.getTrade());
        List<BotTalk.Row> c = of("TRADE_CANCEL");
        assertEquals(1, c.size(), c.toString());
        assertEquals(bot.getId(), c.get(0).charId());
        assertEquals("idle 75s", c.get(0).note());
    }

    @Test
    void aWindowClosedByAMapChangeSaysSo() throws Exception {
        player();
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        me.closeTrade();
        List<BotTalk.Row> c = of("TRADE_CANCEL");
        assertEquals(1, c.size(), c.toString());
        assertEquals("left the map or logged out", c.get(0).note());
    }

    @Test
    void aScamSwapIsLogged() throws Exception {
        player();
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        Item it = me.getInventory(InventoryType.USE).findById(WHITE);
        send(me, BotActs.tradeItem(InventoryType.USE, it.getPosition(), (short) 1, 1));
        send(me, BotActs.tradeChat("ok"));
        ticks(3);
        me.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
        send(me, BotActs.tradeItem(InventoryType.USE, me.getInventory(InventoryType.USE).findById(STAR).getPosition(), (short) 1, 2));
        assertTrue(of("TRADE_CANCEL").stream().anyMatch(r -> r.charId() == bot.getId() && r.note().startsWith("scam check")), of("TRADE_CANCEL").toString());
    }

    @Test
    void twoBotsTradeInOneRow() throws Exception {
        Bot other = s.addBot(54, "bTwo", new Point(30, 274));
        Character a = bot, b = other.bot();
        a.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
        b.gainMeso(1_000_000, false);
        rows.clear();
        assertTrue(BotDeal.between(a, b, new BotDeal.Terms(Side.SELL, STAR, 1, 200_000)));
        List<BotTalk.Row> all = new ArrayList<>(of("TRADE_DONE"));
        BotTalk.flush();
        assertEquals(1, all.size(), "one row for the trade");
        assertEquals(rows.size(), 1, "nothing else between two bots: " + rows);
        assertTrue(all.get(0).txt().contains("bSenpai gave") && all.get(0).txt().contains("bTwo gave"), all.get(0).txt());
    }

    private void transcript(BotTalk.Row last) throws Exception {
        String doc = Files.readString(Path.of("docs/work-plan/BOT-LOGS.md"));
        String sql = doc.substring(doc.indexOf("-- transcript"));
        sql = sql.substring(0, sql.indexOf("```"));
        List<String> parts = new ArrayList<>();
        for (String p : sql.split(";\\s*\n")) {
            if (!p.isBlank()) {
                parts.add(p.replaceAll("(?m)^--.*$", "").trim());
            }
        }
        StringBuilder talk = new StringBuilder("WITH bot_talk AS (");
        boolean first = true;
        int id = 1;
        for (BotTalk.Row r : rows) {
            talk.append(first ? "" : " UNION ALL ").append(String.format("SELECT %d AS id, %d AS at, %d AS char_id, %d AS partner, %s AS kind, %s AS chan, %d AS map, %d AS gch, %d AS a, %d AS b, %d AS c, %s AS txt, %s AS note",
                    id++, r.at(), r.charId(), r.partner(), q(r.kind()), q(r.chan()), r.map(), r.gch(), r.a(), r.b(), r.c(), q(r.txt()), q(r.note())));
            first = false;
        }
        talk.append("), characters AS (SELECT ").append(me.getId()).append(" AS id, 'LongBoi' AS name UNION ALL SELECT ").append(bot.getId()).append(", 'bSenpai') ");
        try (Connection con = DriverManager.getConnection("jdbc:mysql://localhost:3306/cosmic", "root", "root"); Statement st = con.createStatement()) {
            st.execute("SET @pid = " + me.getId() + ", @bid = " + bot.getId());
            st.execute("SET @from_ms = " + (rows.get(0).at() - 1000) + ", @to_ms = " + (last.at() + 1000));
            ResultSet rs = st.executeQuery(talk + parts.get(parts.size() - 1));
            List<String> lines = new ArrayList<>();
            while (rs.next()) {
                lines.add(rs.getString(1));
            }
            System.out.println("TRANSCRIPT\n" + String.join("\n", lines));
            assertTrue(lines.stream().anyMatch(l -> l.matches("\\d\\d:\\d\\d:\\d\\d \\[whisper] LongBoi -> bSenpai: wts white scroll")), lines.toString());
            assertTrue(lines.stream().anyMatch(l -> l.matches("\\d\\d:\\d\\d:\\d\\d \\[trade] LongBoi -> bSenpai: selling white scroll")), lines.toString());
            assertTrue(lines.stream().anyMatch(l -> l.matches("\\d\\d:\\d\\d:\\d\\d \\[trade] bSenpai -> LongBoi: .*   \\{template.*}")), lines.toString());
            assertTrue(lines.stream().anyMatch(l -> l.contains("[trade] LongBoi -> bSenpai: * trade item put 1x White Scroll")), lines.toString());
            int doneAt = -1;
            for (int i = 0; i < lines.size(); i++) {
                doneAt = lines.get(i).contains("* trade done LongBoi gave 1x White Scroll") ? i : doneAt;
            }
            assertTrue(doneAt > 0 && lines.get(doneAt - 1).contains("* trade confirm"), lines.toString());
            List<String> sorted = new ArrayList<>(lines);
            sorted.sort(java.util.Comparator.comparing(l -> l.substring(0, 8)));
            assertEquals(sorted, lines, "time order");
        } catch (SQLException e) {
            org.junit.jupiter.api.Assumptions.abort("no MySQL: " + e.getMessage());
        }
    }

    private static String q(String s) {
        return s == null ? "NULL" : "'" + s.replace("\\", "\\\\").replace("'", "''") + "'";
    }
}
