package server.bot.life;

import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotSim;

import client.Character;
import client.Job;
import client.QuestStatus.Status;
import client.inventory.manipulator.InventoryManipulator;
import net.server.channel.handlers.QuestActionHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.reactor.ReactorScriptManager;
import server.life.MonsterDropEntry;
import server.maps.ReactorDropEntry;
import server.life.MonsterInformationProvider;
import server.quest.Quest;
import tools.HexTool;

import java.awt.Point;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A fresh beginner on Maple Island works the quest chain through the real quest handler on the real Quest.wz and island maps; the kills and drops are simulated. */
@Tag("sim")
class BotQuestSimTest {
    private static final Pattern ROW = Pattern.compile("\\((\\d+), (\\d+), (\\d+), (\\d+), (\\d+), (\\d+)\\)");
    private static final Pattern BOX = Pattern.compile("\\((\\d+), (\\d+), (\\d+), (-?\\d+)\\)");

    @BeforeAll
    static void init() throws Exception {
        BotSim.initOnce();
        try (var db = Mockito.mockStatic(tools.DatabaseConnection.class, Mockito.withSettings().stubOnly())) {
            db.when(tools.DatabaseConnection::getConnection).thenAnswer(i -> Mockito.mock(java.sql.Connection.class, Mockito.withSettings().stubOnly().defaultAnswer(Mockito.RETURNS_DEEP_STUBS)));
            loadDrops();
            loadBoxDrops();
            BotQuestChain.get();
        }
        BotTravelMap.route(2000000, 104000000, true);
    }

    /** The shipped drop table stands in for the database the sims do not have. */
    @SuppressWarnings("unchecked")
    private static void loadDrops() throws Exception {
        java.lang.reflect.Field f = MonsterInformationProvider.class.getDeclaredField("drops");
        f.setAccessible(true);
        Map<Integer, List<MonsterDropEntry>> drops = (Map<Integer, List<MonsterDropEntry>>) f.get(MonsterInformationProvider.getInstance());
        Matcher m = ROW.matcher(Files.readString(Path.of("src/main/resources/db/data/152-drop-data.sql")));
        while (m.find()) {
            drops.computeIfAbsent(Integer.parseInt(m.group(1)), k -> new ArrayList<>())
                    .add(new MonsterDropEntry(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(6)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Short.parseShort(m.group(5))));
        }
    }

    @SuppressWarnings("unchecked")
    private static void loadBoxDrops() throws Exception {
        java.lang.reflect.Field f = ReactorScriptManager.class.getDeclaredField("drops");
        f.setAccessible(true);
        Map<Integer, List<ReactorDropEntry>> drops = (Map<Integer, List<ReactorDropEntry>>) f.get(ReactorScriptManager.getInstance());
        Matcher m = BOX.matcher(Files.readString(Path.of("src/main/resources/db/data/131-reactordrops-data.sql")));
        while (m.find()) {
            drops.computeIfAbsent(Integer.parseInt(m.group(1)), k -> new ArrayList<>())
                    .add(new ReactorDropEntry(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4))));
        }
    }

    @Test
    void theClientsPacketsAreWhatTheBuilderWrites() {
        byte[] seen = HexTool.toBytes("013C085D3810007DFF3D01"); // logs/client-truth.log: QUEST_ACTION start of quest 2108 at NPC 1063005, standing at (-131, 317)
        assertEquals(HexTool.toHexString(seen), HexTool.toHexString(BotActs.questAction(1, 2108, 1063005, new Point(-131, 317)).getBytes()));
        byte[] hit = HexTool.toBytes("09CA9A3B0000000003000000060100000000"); // DAMAGE_REACTOR in Amherst: object 0x3B9ACA09, stance 3, hit delay 262 ms
        assertEquals(HexTool.toHexString(hit), HexTool.toHexString(BotActs.reactorHit(0x3B9ACA09, 3, 262).getBytes()));
    }

    @Test
    void theChainIsTheRealPlayersSetInTheirOrder() {
        BotQuestChain.Chain ch = BotQuestChain.get();
        assertEquals(Arrays.stream(BotQuestChain.IDS).boxed().toList(), ch.entries().stream().map(BotQuestChain.Entry::id).toList());
        assertEquals(List.of(1010100, 1010200, 1010300, 1010400), ch.training().keySet().stream().sorted().toList());
        assertTrue(ch.boxes().containsKey(4031161), "Pio's boxes");
    }

    @Test
    void everyClickOfTheRecordedClientOnTheIslandIsWithinTheBotsReach() throws Exception {
        Path log = Path.of("logs/client-truth.log");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(log));
        int worst = 0;
        try (var lines = Files.lines(log, java.nio.charset.StandardCharsets.ISO_8859_1)) {
            for (String l : (Iterable<String>) lines.filter(x -> x.contains("\tQUEST_ACTION\t"))::iterator) {
                String[] p = l.split("\t");
                byte[] h = HexTool.toBytes(p[3]);
                int map = Integer.parseInt(p[4]);
                if (map > 3_000_000 || h.length < 11 || h[0] < 1 || h[0] > 2) {
                    continue;
                }
                int npc = (h[3] & 0xFF) | (h[4] & 0xFF) << 8 | (h[5] & 0xFF) << 16 | (h[6] & 0xFF) << 24, y = (short) ((h[9] & 0xFF) | (h[10] & 0xFF) << 8);
                var n = server.bot.life.BotTravelMap.node(map).npcs();
                if (n.contains(npc)) {
                    worst = Math.max(worst, Math.abs(y - npcY(map, npc)));
                }
            }
        }
        assertTrue(worst <= BotQuest.TALK_FAR_Y, "the client clicked from " + worst + " px above or below an island NPC");
    }

    private static int npcY(int map, int npc) {
        provider.Data life = server.bot.life.BotTravelMap.map(map).getChildByPath("life");
        for (provider.Data d : life) {
            if ("n".equals(provider.DataTool.getString("type", d, "")) && Integer.parseInt(provider.DataTool.getString("id", d, "0")) == npc) {
                return provider.DataTool.getInt("y", d, 0);
            }
        }
        throw new IllegalStateException();
    }

    @Test
    void noTripOffTheIslandWhileItsQuestsAreLeft() throws Exception {
        try (BotSim s = new BotSim(true, 10000, new Point(0, 0), new Point(0, 0), Job.BEGINNER, 1)) {
            s.self.leader = null;
            server.bot.BotRoster.BOTS.put(s.bot.getId(), s.self);
            try {
                s.self.travel.to(100000102); // a shop trip to Henesys: @goto would take him
                s.run(60_000L, () -> false);
                assertTrue(BotQuestChain.island(s.bot.getMapId()), "left for " + s.bot.getMapId());
                assertFalse(s.self.travel.active() && s.self.travel.dest() == 100000102);
            } finally {
                server.bot.BotRoster.BOTS.remove(s.bot.getId());
            }
        }
    }

    @Test
    void aBeginnerDoesTheWholeChainAndIsFreeToSail() throws Exception {
        try (BotSim s = new BotSim(true, 10000, new Point(0, 0), new Point(0, 0), Job.BEGINNER, 1)) {
            s.self.leader = null;
            Mockito.when(net.server.Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Character c = s.bot;
            BotQuestChain.Chain ch = BotQuestChain.get();
            List<Integer> done = new ArrayList<>();
            long[] killAt = {0};
            boolean finished = s.run(3 * 3_600_000L, () -> {
                long now = BotClock.now();
                if (now >= killAt[0]) { // a kill or a drop a second, on the maps that have it
                    killAt[0] = now + 1000;
                    for (BotQuestChain.Entry e : ch.entries()) {
                        if (c.getQuest(e.id()).getStatus() != Status.STARTED) {
                            continue;
                        }
                        for (BotQuestChain.Obj o : e.mobs()) {
                            if (ch.mobMaps().get(o.id()).contains(c.getMapId())) {
                                c.raiseQuestMobCount(o.id());
                            }
                        }
                        for (BotQuestChain.Obj o : e.items()) {
                            if (ch.itemMaps().containsKey(o.id()) && ch.itemMaps().get(o.id()).contains(c.getMapId()) && c.getItemQuantity(o.id(), false) < o.count()) {
                                InventoryManipulator.addById(c.getClient(), o.id(), (short) 1);
                            }
                        }
                    }
                }
                for (BotQuestChain.Entry e : ch.entries()) {
                    if (c.getQuest(e.id()).getStatus() == Status.COMPLETED && !done.contains(e.id())) {
                        done.add(e.id());
                        System.out.println("done " + e.id() + " at level " + c.getLevel() + " map " + c.getMapId());
                    }
                }
                return done.size() == ch.entries().size() && !s.self.quest.owns();
            });
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            System.out.println("finished " + finished + " level " + c.getLevel() + " exp " + c.getExp() + " mesos " + c.getMeso() + " map " + c.getMapId() + " done " + done);
            assertEquals(BotQuestChain.IDS.length, done.size(), "done " + done);
            assertTrue(finished);
            assertEquals(1, c.getInventory(client.inventory.InventoryType.SETUP).countById(3010000), "one Relaxer from 1020");
            s.run(2 * BotQuest.PLAN_MS, () -> false); // his next plan finds nothing left
            assertFalse(s.self.quest.holds(), "the chain is done: Shanks may take him");
        }
    }

    @Test
    void theIslandHoldsABotWithQuestsLeftAndLetsOneWithNoneGo() throws Exception {
        try (BotSim s = new BotSim(true, 1000000, new Point(0, 0), new Point(0, 0), Job.BEGINNER, 9)) {
            s.self.leader = null;
            Character c = s.bot;
            c.gainMeso(1000 - c.getMeso(), false);
            s.run(5_000, () -> false);
            assertTrue(s.self.quest.holds(), "quests are left at level 9");
            assertFalse(BotTravel.sails(c), "Shanks does not take him yet");
            for (int id : BotQuestChain.IDS) {
                c.updateQuestStatus(new client.QuestStatus(server.quest.Quest.getInstance(id), Status.COMPLETED));
            }
            s.run(400_000, () -> false);
            assertFalse(s.self.quest.holds(), "the chain is done");
            assertTrue(BotTravel.sails(c), "he may take the boat");
        }
    }
}
