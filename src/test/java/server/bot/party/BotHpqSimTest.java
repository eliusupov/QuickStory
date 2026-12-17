package server.bot.party;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import scripting.reactor.ReactorScriptManager;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.Reactor;
import server.maps.ReactorDropEntry;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Henesys PQ on the real stage map: the bushes beaten for the seeds, each seed down on its flower; the cakes to a bot leader, who takes ten to Growlie. */
@Tag("sim")
class BotHpqSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void clear() {
        BotHpqLead.reset();
    }

    private static EventInstanceManager eim(BotSim s, Map<String, String> props, Character lead, List<Character> players) {
        EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
        Mockito.when(eim.getProperty(Mockito.anyString())).thenAnswer(i -> props.get(i.<String>getArgument(0)));
        Mockito.when(eim.isEventLeader(Mockito.any())).thenAnswer(i -> i.<Character>getArgument(0) == lead);
        Mockito.when(eim.getPlayers()).thenReturn(players);
        Mockito.when(eim.getPlayerCount()).thenReturn(players.size());
        Mockito.when(eim.getMapInstance(Mockito.anyInt())).thenAnswer(i -> s.mapOf(i.<Integer>getArgument(0)));
        Mockito.when(eim.gridCheck(Mockito.any())).thenReturn(-1);
        return eim;
    }

    /** Four bots of every class under a real leader: they beat the bushes (each drops its seed, as reactordrops, every time here: the sim has no respawn) and plant all six. */
    @Test
    void theBotsBeatTheBushesAndPlantEverySeed() throws Exception {
        seeds(Job.WARRIOR, Job.MAGICIAN, Job.BOWMAN, Job.THIEF);
    }

    /** The same with Cygnus, Aran and Evan bots of the party's levels. */
    @Test
    void newClassBotsBeatTheBushesAndPlantEverySeed() throws Exception {
        seeds(Job.THUNDERBREAKER1, Job.BLAZEWIZARD1, Job.ARAN1, Job.EVAN1);
        seeds(Job.NIGHTWALKER1, Job.WINDARCHER1, Job.DAWNWARRIOR1, Job.WARRIOR);
    }

    @SuppressWarnings("unchecked")
    private void seeds(Job... jobs) throws Exception {
        try (BotSim s = new BotSim(false, BotHpq.STAGE, new Point(0, 210), new Point(0, 210), jobs[0], 22)) {
            Map<Integer, List<ReactorDropEntry>> drops = (Map<Integer, List<ReactorDropEntry>>) drops();
            for (int i = 0; i < BotHpq.FLOWERS; i++) {
                drops.put(BotHpq.BUSH + i, List.of(new ReactorDropEntry(BotHpq.SEED + i, 1, -1)));
            }
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            Character lead = BotKpqTest.lead(s, new Point(0, 210));
            List<Bot> bots = List.of(s.self, s.addBot(54, "SimMage", new Point(0, 210), jobs[1], 20),
                    s.addBot(55, "SimBowman", new Point(0, 210), jobs[2], 21), s.addBot(56, "SimThief", new Point(0, 210), jobs[3], 19));
            List<Character> players = new ArrayList<>(List.of(lead));
            bots.forEach(b -> players.add(b.bot));
            EventInstanceManager eim = eim(s, new HashMap<>(Map.of("stage", "0")), lead, players);
            for (Bot b : bots) {
                b.lead(lead);
                b.bot.setMapTransitionComplete();
                BotKpqTest.online(b.bot);
                b.bot.setEventInstance(eim);
            }
            boolean planted = PqWatch.run(s, "HPQ seeds", bots, 8 * 60_000, () -> plantedAll(s));
            StringBuilder why = new StringBuilder();
            for (Bot b : bots) {
                why.append("\n ").append(b.bot.getName()).append(" at ").append(b.bot.getPosition()).append(" mode ").append(b.mode()).append(" noWay ").append(b.move.noWay);
                for (int i = 0; i < BotHpq.FLOWERS; i++) {
                    why.append(b.bot.getItemQuantity(BotHpq.SEED + i, false) > 0 ? " seed" + i : "");
                }
            }
            for (int i = 0; i < BotHpq.FLOWERS; i++) {
                why.append("\n flower ").append(i).append(" planted ").append(planted(s, i));
            }
            assertTrue(planted, why + " " + s.tickErrors);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, List<ReactorDropEntry>> drops() throws Exception {
        java.lang.reflect.Field f = ReactorScriptManager.class.getDeclaredField("drops");
        f.setAccessible(true);
        return (Map<Integer, List<ReactorDropEntry>>) f.get(ReactorScriptManager.getInstance());
    }

    private static boolean plantedAll(BotSim s) {
        for (int i = 0; i < BotHpq.FLOWERS; i++) {
            if (!planted(s, i)) {
                return false;
            }
        }
        return true;
    }

    /** A seed of its colour lies where the flower takes it (its reactor area; the flower blooms from it 5 s later). */
    private static boolean planted(BotSim s, int i) {
        Reactor f = BotHpq.flower(s.map, i);
        for (MapObject o : s.map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == BotHpq.SEED + i && f.getArea().contains(it.getPosition())) {
                return true;
            }
        }
        return false;
    }

    /** The bunny is out: three bots bring their cakes to a bot leader, who picks them up and hands ten to Growlie (the real script). */
    @Test
    void theCakesGoToABotLeaderWhoFeedsGrowlie() throws Exception {
        Point at = new Point(-183, -433);
        try (BotSim s = new BotSim(false, BotHpq.STAGE, at, at, Job.WARRIOR, 22)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            Bot lead = s.addBot(60, "SimLead", new Point(at), Job.THIEF, 20);
            List<Bot> members = List.of(s.self, s.addBot(54, "SimMage", new Point(0, 210), Job.MAGICIAN, 20), s.addBot(55, "SimBowman", new Point(400, 210), Job.BOWMAN, 21));
            List<Character> players = new ArrayList<>(List.of(lead.bot));
            members.forEach(b -> players.add(b.bot));
            AtomicBoolean cleared = new AtomicBoolean();
            EventInstanceManager eim = eim(s, new HashMap<>(Map.of("stage", "6")), lead.bot, players);
            Mockito.doAnswer(i -> {
                cleared.set(true);
                return null;
            }).when(eim).clearPQ();
            lead.lead(null);
            lead.bot.setMapTransitionComplete();
            BotKpqTest.online(lead.bot);
            lead.bot.setEventInstance(eim);
            int[] cakes = {4, 3, 3};
            for (int k = 0; k < members.size(); k++) {
                Bot b = members.get(k);
                b.lead(lead.bot);
                b.bot.setMapTransitionComplete();
                BotKpqTest.online(b.bot);
                b.bot.setEventInstance(eim);
                b.bot.getInventory(InventoryType.ETC).addItem(new Item(BotHpq.CAKE, (short) 0, (short) cakes[k]));
            }
            BotHpqLead.begin(List.of(lead.bot.getId(), s.bot.getId()), BotClock.now()).entered = true;
            boolean fed = PqWatch.run(s, "HPQ cakes", List.of(lead, members.get(0), members.get(1), members.get(2)), 4 * 60_000, cleared::get);
            StringBuilder why = new StringBuilder();
            for (Bot b : players.stream().map(c -> server.bot.BotRoster.BOTS.get(c.getId())).toList()) {
                why.append("\n ").append(b.bot.getName()).append(" cakes ").append(b.bot.getItemQuantity(BotHpq.CAKE, false)).append(" at ").append(b.bot.getPosition()).append(" mode ").append(b.mode());
            }
            assertTrue(fed, why + " " + s.tickErrors);
            assertTrue(lead.bot.getItemQuantity(BotHpq.CAKE, false) == 0, "Growlie took the ten" + why);
        }
    }
}
