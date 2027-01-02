package server.bot.party;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import scripting.event.EventInstanceManager;
import scripting.reactor.ReactorScriptManager;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.maps.MapObject;
import server.maps.MapleMap;
import server.maps.Reactor;
import server.maps.ReactorDropEntry;

import java.awt.Point;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A party in one room of the Orbis PQ: the real maps, scripts, mobs and drop rows; the first bot leads, or a real player. */
final class BotOpqSim implements AutoCloseable {
    static final Job[] SIX = {Job.FIGHTER, Job.ASSASSIN, Job.FP_WIZARD, Job.HUNTER, Job.CLERIC, Job.BANDIT};
    final BotSim s;
    final List<Bot> bots;
    final Character lead;
    final EventInstanceManager eim;
    private final Runnable scheduler;

    BotOpqSim(int mapId, boolean player, Map<String, String> props, Job... jobs) throws Exception {
        Point at = BotLpqSimTest.spawn(mapId, 0);
        s = new BotSim(true, mapId, at, at, jobs[0], 55);
        bots = new ArrayList<>(List.of(s.self));
        for (int k = 1; k < jobs.length; k++) {
            bots.add(s.addBot(60 + k, "Sim" + k + jobs[k].name().charAt(0), new Point(at), jobs[k], 55 + k));
        }
        lead = player ? BotKpqTest.lead(s, at) : s.self.bot;
        scheduler = BotLpqSimTest.scheduler();
        eim = BotLpqSimTest.party(s, player ? lead : null, bots, new HashMap<>(props));
        lead.setEventInstance(eim);
        eim.setProperty("statusStg2_c", 0);
        eim.setProperty("statusStg7_c", 0);
        org.mockito.Mockito.when(net.server.Server.getInstance().getWorld(0).getBossDropRate()).thenReturn(10); // config.yaml boss_drop_rate: Papa Pixie's root row is 600000 of 1000000
        reactorDrops();
        BotKpqTest.realDrops(9300038, 9300039, 9300040, 9300041, 9300042, 9300043, 9300044, 9300045, 9300046, 9300047, 9300048, 9300049);
        s.live(7).live.fakeDrops = false;
        s.live.respawn = false; // the tower's mobs: mobTime -1
    }

    /** reactordrops as the server seeds it (131-reactordrops-data.sql). */
    @SuppressWarnings("unchecked")
    private static void reactorDrops() throws Exception {
        java.lang.reflect.Field f = ReactorScriptManager.class.getDeclaredField("drops");
        f.setAccessible(true);
        Map<Integer, List<ReactorDropEntry>> drops = (Map<Integer, List<ReactorDropEntry>>) f.get(ReactorScriptManager.getInstance());
        Matcher m = Pattern.compile("\\((?:\\d+, )?(200[12]\\d{3}), (\\d+), (\\d+), (-?\\d+)\\)").matcher(Files.readString(Path.of("src", "main", "resources", "db", "data", "131-reactordrops-data.sql")));
        drops.clear();
        while (m.find()) {
            drops.computeIfAbsent(Integer.parseInt(m.group(1)), k -> new ArrayList<>()).add(new ReactorDropEntry(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4))));
        }
        assertTrue(drops.size() > 20, "the reactor rows were read: " + drops.keySet());
    }

    void natives() {
        for (int[] n : s.natives) {
            s.mob(n[0], n[1], n[2]);
        }
    }

    static void give(Character c, int item, int n) {
        c.getInventory(InventoryType.ETC).addItem(new Item(item, (short) 0, (short) n));
    }

    /** The real leader clicks Eak every few seconds, as a player who waits by him does. */
    void talks(BooleanSupplier ready) {
        if (BotClock.now() >= talkAt && ready.getAsBoolean()) {
            talkAt = BotClock.now() + 4000;
            scripting.npc.NPCScriptManager.getInstance().dispose(lead.getClient());
            scripting.npc.NPCScriptManager.getInstance().start(lead.getClient(), BotOpq.EAK, null);
        }
    }

    private long talkAt;

    /** A real player in the bot leader's party. */
    Character joins(Point at) throws Exception {
        Character me = BotKpqTest.lead(s, at);
        @SuppressWarnings("unchecked")
        Map<Integer, Character> chars = (Map<Integer, Character>) BotKpqTest.field(eim, "chars");
        chars.put(me.getId(), me);
        me.setEventInstance(eim);
        me.setParty(lead.getParty());
        return me;
    }

    boolean holds(int item) {
        return eim.getPlayers().stream().anyMatch(p -> p.getItemQuantity(item, false) > 0);
    }

    void until(String name, int minutes, BooleanSupplier done) throws Exception {
        long t0 = BotClock.now(), w0 = System.nanoTime();
        boolean ok = PqWatch.run(s, "OPQ " + name, bots, minutes * 60_000L, () -> {
            scheduler.run();
            onTheMap();
            return !s.tickErrors.isEmpty() || done.getAsBoolean();
        });
        System.out.printf("##OPQ %s %s: %d s of the game in %d s%n", name, ok, (BotClock.now() - t0) / 1000, (System.nanoTime() - w0) / 1_000_000_000);
        s.tickErrors.stream().limit(1).forEach(e -> e.printStackTrace(System.out));
        assertTrue(ok && s.tickErrors.isEmpty(), name + why());
    }

    private final Map<Character, MapleMap> stood = new HashMap<>();

    /** The sim's maps know their players only as `characters`; a party buff (Haste) looks for them among the map's objects. */
    @SuppressWarnings("unchecked")
    private void onTheMap() {
        for (Character c : eim.getPlayers()) {
            MapleMap was = stood.put(c, c.getMap());
            if (was != c.getMap()) {
                try {
                    if (was != null) {
                        ((Map<Integer, MapObject>) BotKpqTest.field(was, "mapobjects")).remove(c.getObjectId());
                    }
                    ((Map<Integer, MapObject>) BotKpqTest.field(c.getMap(), "mapobjects")).put(c.getObjectId(), c);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    String why() {
        StringBuilder w = new StringBuilder(" status");
        for (int i = 0; i <= 8; i++) {
            w.append(' ').append(eim.getProperty("statusStg" + i));
        }
        for (MapleMap m : bots.stream().map(b -> b.bot.getMap()).distinct().toList()) {
            w.append("\n map ").append(m.getId()).append(" mobs ").append(m.countMonsters());
            for (MapObject o : m.getReactors()) {
                Reactor r = (Reactor) o;
                w.append(" r").append(r.getId()).append(r.getName()).append('@').append(r.getPosition().x).append(',').append(r.getPosition().y).append('=').append(r.getState()).append(r.isAlive() ? "" : "dead");
            }
        }
        for (Bot b : bots) {
            w.append("\n  target ").append(b.opq.target).append(" spot ").append(b.opq.spot).append(" room ").append(b.opq.room).append(" col ").append(b.opq.col);
        }
        return w + BotLpqSimTest.why(s, bots);
    }

    @Override
    public void close() throws Exception {
        BotOpq.RUN.reset();
        s.close();
    }
}
