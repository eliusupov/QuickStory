package server.bot.shop;

import client.Character;
import client.Client;
import client.Job;
import client.inventory.Item;
import net.packet.Packet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotSim;
import server.bot.brain.BotBrain;
import server.maps.PlayerShop;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real player says ads in a Free Market room with 21 resident bots (real jobs, levels, gear; 3 merchants): who answers, how fast, and what the log says. */
@Tag("sim")
class BotPlayerAdSimTest {
    private static final int ROOM = 910000001, OTHER_ROOM = 910000012;
    private static final int ILBI = 2070006, STEELY = 2070005, WIZARD_STAFF = 1382002, CHAOS = 2049100, ELIXIR = 2000006;
    private static Executor was;
    private static BotSim sim;
    private static final List<Bot> bots = new ArrayList<>();
    private static final List<Integer> merchants = new ArrayList<>();
    private static Character me;
    private static Client cl;

    static final Object[][] CAST = {
            {Job.HERMIT, 75}, {Job.NIGHTLORD, 125}, {Job.ASSASSIN, 35}, {Job.BANDIT, 40}, {Job.FIGHTER, 45}, {Job.PAGE, 50}, {Job.CRUSADER, 75},
            {Job.FP_WIZARD, 40}, {Job.CLERIC, 35}, {Job.MAGICIAN, 20}, {Job.HUNTER, 40}, {Job.CROSSBOWMAN, 35}, {Job.BOWMAN, 15}, {Job.BRAWLER, 45},
            {Job.GUNSLINGER, 40}, {Job.CHIEFBANDIT, 80}, {Job.SPEARMAN, 33}, {Job.PRIEST, 75}, {Job.RANGER, 80}, {Job.MARAUDER, 80}};
    static final long[] MESOS = {300_000, 1_500_000, 8_000_000, 40_000, 3_000_000};

    @BeforeAll
    static void init() throws Exception {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = false;
        BotMarket.impl.set(new BotEcon());
        for (int id = 7100; merchants.size() < 3; id++) {
            if (BotMerchant.is(id)) {
                merchants.add(id);
            }
        }
        sim = new BotSim(true, ROOM, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
        sim.self.leader = null;
        bots.add(sim.self);
        for (int i = 0; i < CAST.length; i++) {
            int id = i % 7 == 3 ? merchants.get(i / 7) : 7000 + i;
            Bot b = sim.addBot(id, "Qz" + (char) ('A' + i) + "q", new Point(20 * i, 0), (Job) CAST[i][0], (Integer) CAST[i][1]);
            b.leader = null;
            bots.add(b);
        }
        for (int i = 0; i < bots.size(); i++) {
            Character c = bots.get(i).bot;
            c.gainMeso((int) (merchants.contains(c.getId()) ? 6_000_000 : MESOS[i % MESOS.length]), false);
        }
        me = sim.player(59, new Point(100, 0));
        cl = me.getClient();
        Mockito.when(cl.getChannel()).thenReturn(1);
        Mockito.when(cl.getPlayer()).thenReturn(me);
        Mockito.when(cl.tryacquireClient()).thenReturn(true);
        me.setName("Xpower");
        me.setLevel(50);
    }

    @AfterAll
    static void done() throws Exception {
        server.bot.brain.BotVoice.live = true;
        sim.close();
        BotDeal.run = was;
        BotTradeChat.words = true;
        BotMarket.impl.set(BotMarket.BASIC);
    }

    @BeforeEach
    void reset() {
        BotClock.advance(15 * 60_000L);
        me.closeTrade();
        me.setPlayerShop(null);
        for (Bot b : bots) {
            BotDeal.owns(b, sim.map, b.bot.getPosition(), BotClock.now());
        }
        BotOrders.clear();
        BotTradeChat.clear();
        BotAdLog.clear();
        Mockito.clearInvocations(cl);
    }

    private static String ad(int id, int qty, double share) {
        Item item = new Item(id, (short) 0, (short) qty);
        long price = Math.round(fair(id, qty) * share);
        String name = ItemInformationProvider.getInstance().getName(id);
        return "S> " + (qty > 1 ? qty + " " : "") + name + " " + BotTradeChat.fmt(price);
    }

    private static long fair(int id, int qty) {
        return Math.round(BotPrices.fair(new Item(id, (short) 0, (short) qty)) * BotPlan.units(me, id, qty));
    }

    /** What happened in the seconds after the player said `text`. */
    private record Seen(List<String> whispers, int firstWhisperS, int inviteS) {
    }

    private static List<String> whispers() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(cl, Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().map(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1).replaceAll("[^ -~]", "")).filter(w -> w.contains("Qz")).toList();
    }

    private static Seen say(String text, int seconds) {
        BotHooks.onChat(me, text, BotBrain.Chat.MAP, null);
        return watch(seconds);
    }

    private static Seen watch(int seconds) {
        int first = -1, invite = -1;
        for (int t = 0; t < seconds; t++) {
            for (Bot b : bots) {
                BotTradeChat.scan(b, b.bot, BotClock.now());
                BotDeal.owns(b, sim.map, b.bot.getPosition(), BotClock.now());
            }
            BotClock.advance(1000);
            first = first < 0 && !whispers().isEmpty() ? t + 1 : first;
            invite = invite < 0 && me.getTrade() != null ? t + 1 : invite;
        }
        return new Seen(whispers(), first, invite);
    }

    private static Set<String> senders(List<String> w) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : w) {
            for (Bot b : bots) {
                if (s.contains(b.bot.getName())) {
                    out.add(b.bot.getName());
                }
            }
        }
        return out;
    }

    @Test
    void thirtyPercentUnderIsAnsweredWithATradeInviteAfterAHumanDelay() {
        for (int[] it : new int[][]{{WIZARD_STAFF, 1}, {STEELY, 1}, {ELIXIR, 20}, {CHAOS, 1}}) {
            reset();
            String text = ad(it[0], it[1], 0.7);
            Seen s = say(text, 20);
            assertTrue(s.inviteS() > 0, "no trade invite for " + text + ": " + s.whispers());
            assertTrue(s.inviteS() >= 5, "faster than a person reads: " + s.inviteS() + " s");
        }
    }

    @Test
    void aFairPriceForWhatSomeoneUsesGetsAnAnswer() {
        String text = ad(STEELY, 1, 1.0);
        Seen s = say(text, 30);
        assertTrue(s.inviteS() > 0 && s.inviteS() <= 30, "no invite for " + text);
        assertTrue(s.inviteS() >= 5, "too quick: " + s.inviteS());
    }

    @Test
    void anAbsurdPriceGetsALowballOrNothingNeverATrade() {
        for (int[] it : new int[][]{{ILBI, 1}, {WIZARD_STAFF, 1}, {STEELY, 1}}) {
            reset();
            Seen s = say(ad(it[0], it[1], 6), 60);
            assertTrue(me.getTrade() == null || me.getTrade().getPartner().getMeso() <= fair(it[0], it[1]), "bid six times the price");
            for (String w : s.whispers()) {
                assertFalse(w.contains("deal"), "agreed to an absurd price: " + w);
            }
        }
    }

    @Test
    void onlyAFewBotsReactNotASwarm() {
        Seen s = say(ad(WIZARD_STAFF, 1, 0.6), 90);
        assertTrue(senders(s.whispers()).size() <= BotTradeChat.ORDER_MAX, "swarm: " + senders(s.whispers()));
    }

    @Test
    void nobodyReactsToWhatNobodyWants() {
        Seen s = say("S> Zakum Helmet 90m", 60);
        assertTrue(s.whispers().isEmpty(), "answered " + s.whispers());
    }

    private static int reacted() {
        BotAdLog.flush(BotClock.now() + 60_000);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("reacted (\\d+)").matcher(String.join(" ", BotAdLog.lines()));
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    @Test
    void theSameAdSpammedDoesNotStartWithTheSameBotAgain() {
        String text = ad(WIZARD_STAFF, 1, 0.9);
        say(text, 40);
        int first = reacted();
        assertTrue(first > 0 && first <= BotTradeChat.ORDER_MAX, "first " + first);
        me.closeTrade();
        for (int i = 0; i < 4; i++) {
            say(text, 30);
        }
        assertEquals(first, reacted(), "someone started over for the same ad");
    }

    @Test
    void aBuyAdGetsAnOfferFromABotThatHasTheItem() {
        Bot holder = bots.get(5);
        holder.bot.getInventory(client.inventory.InventoryType.USE).addItem(new Item(CHAOS, (short) 0, (short) 2));
        Seen s = say("B> " + ItemInformationProvider.getInstance().getName(CHAOS), 60);
        assertTrue(senders(s.whispers()).contains(holder.bot.getName()), "the holder said nothing: " + s.whispers());
    }

    @Test
    void aBotInAnotherRoomNeverHearsHim() throws Exception {
        sim.warp(me, sim.mapOf(OTHER_ROOM), new Point(0, 0));
        try {
            Seen s = say(ad(WIZARD_STAFF, 1, 0.5), 60);
            assertTrue(s.whispers().isEmpty(), "heard through the wall: " + s.whispers());
        } finally {
            sim.warp(me, sim.map, new Point(100, 0));
        }
    }

    @Test
    void aPlayerAtHisShopIsWhisperedNotInvited() {
        me.setPlayerShop(Mockito.mock(PlayerShop.class));
        for (Bot b : bots) {
            me.getBuddylist().put(new client.BuddylistEntry(b.bot.getName(), "g", b.bot.getId(), 1, true)); // an ad is answered by whisper only for a buddy
        }
        Seen s = say(ad(WIZARD_STAFF, 1, 0.5), 40);
        assertTrue(s.firstWhisperS() > 0, "no whisper");
        assertEquals(-1, s.inviteS(), "invited into a trade while at his shop");
        assertNull(me.getTrade());
    }

    @Test
    void everyBotDecisionIsInTheAdLine() {
        say(ad(WIZARD_STAFF, 1, 0.6), 50);
        BotAdLog.flush(BotClock.now() + 60_000);
        List<String> lines = BotAdLog.lines();
        assertEquals(1, lines.size(), "" + lines);
        String l = lines.get(0);
        System.out.println(l);
        assertTrue(l.startsWith("[ad] Xpower \"S> "), l);
        assertTrue(l.contains("parsed wizard staff x1 @") && l.contains("value ") && l.contains("heard 21"), l);
        assertTrue(l.contains("reacted ") && l.contains("ignored "), l);
        assertTrue(l.contains("not wanted") || l.contains("overpriced") || l.contains("cant afford"), l);
    }

    @Test
    void anAdThatDoesNotParseIsLoggedAsSuch() {
        assertTrue(BotAdLog.looksLikeAd("S> blarghfoo 3m"));
        assertTrue(BotAdLog.looksLikeAd("wtb ws"));
        assertFalse(BotAdLog.looksLikeAd("hi everyone, what a nice day"));
        assertNotNull(me);
        assertTrue(say("S> blarghfoo 3m", 5).whispers().isEmpty());
    }
}
