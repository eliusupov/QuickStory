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
import server.life.MonsterDropEntry;
import server.life.MonsterInformationProvider;
import server.quest.Quest;
import tools.HexTool;

import java.awt.Point;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

    @BeforeAll
    static void init() throws Exception {
        BotSim.initOnce();
        try (var db = Mockito.mockStatic(tools.DatabaseConnection.class, Mockito.withSettings().stubOnly())) {
            db.when(tools.DatabaseConnection::getConnection).thenAnswer(i -> Mockito.mock(java.sql.Connection.class, Mockito.withSettings().stubOnly().defaultAnswer(Mockito.RETURNS_DEEP_STUBS)));
            loadDrops();
            BotQuestChain.get();
        }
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

    @Test
    void theClientsQuestPacketIsWhatTheBuilderWrites() {
        byte[] seen = HexTool.toBytes("013C085D3810007DFF3D01"); // logs/client-truth.log: QUEST_ACTION start of quest 2108 at NPC 1063005, standing at (-131, 317)
        assertEquals(HexTool.toHexString(seen), HexTool.toHexString(BotActs.questAction(1, 2108, 1063005, new Point(-131, 317)).getBytes()));
    }

    @Test
    void theChainIsReadFromTheWzAndStartsAtMushroomTown() {
        BotQuestChain.Chain ch = BotQuestChain.get();
        System.out.println("exit " + ch.exit() + " entries " + ch.entries().stream().map(e -> e.id()).toList());
        assertEquals(10, ch.exit());
        assertTrue(ch.entries().stream().anyMatch(e -> e.id() == 1031 && e.startNpc() == 2101 && e.endNpc() == 2100), "Heena and Sera");
        assertTrue(ch.entries().stream().anyMatch(e -> e.id() == 1035 && e.mobs().get(0).id() == 9300018), "Todd's Hunting Method asks for the Tutorial Jr. Sentinel");
    }

    @Test
    void aBeginnerWalksThroughTheChain() throws Exception {
        try (BotSim s = new BotSim(true, 10000, new Point(0, 0), new Point(0, 0), Job.BEGINNER, 1)) {
            s.self.leader = null;
            Character c = s.bot;
            BotQuestChain.Chain ch = BotQuestChain.get();
            List<Integer> done = new ArrayList<>();
            long[] killAt = {0};
            boolean finished = s.run(6 * 3_600_000L, () -> {
                long now = BotClock.now();
                if (now >= killAt[0] && s.self.quest.owns()) { // a kill or a drop a second, on the maps that have it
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
                            if (ch.itemMaps().get(o.id()).contains(c.getMapId()) && c.getItemQuantity(o.id(), false) < o.count()) {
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
                return !s.self.quest.holds() && !s.self.quest.owns();
            });
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            System.out.println("finished " + finished + " level " + c.getLevel() + " exp " + c.getExp() + " mesos " + c.getMeso() + " done " + done);
            assertTrue(done.contains(1031) && done.contains(1032) && done.contains(1036) && done.contains(1009), "the talk quests are done: " + done);
            assertTrue(done.contains(1037) && done.contains(1035) && done.contains(1039), "the kill quests are done: " + done);
            assertTrue(c.getLevel() > 1 && c.getMeso() > 0);
            assertFalse(done.isEmpty());
        }
    }

    @Test
    void theIslandHoldsABotWithQuestsLeftAndLetsALevelTenGo() throws Exception {
        try (BotSim s = new BotSim(true, 1000000, new Point(0, 0), new Point(0, 0), Job.BEGINNER, 9)) {
            s.self.leader = null;
            Character c = s.bot;
            c.gainMeso(1000 - c.getMeso(), false);
            s.run(5_000, () -> false);
            assertTrue(s.self.quest.holds(), "quests are left for level 9");
            assertFalse(BotTravel.sails(c), "Shanks does not take him yet");
            c.setLevel(BotQuestChain.get().exit());
            s.run(5_000, () -> false);
            assertFalse(s.self.quest.holds(), "level 10 is out of the chain");
            assertTrue(BotTravel.sails(c), "a level 10 with the fare may leave");
        }
    }
}
