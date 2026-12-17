package server.bot;

import client.Character;
import client.Client;
import client.Job;
import client.inventory.InventoryType;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.bot.life.BotSeed;
import server.maps.MapleMap;
import tools.Randomizer;

import java.awt.Point;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests only, a thin wrapper on BotSeed: a new level-1 beginner (gm 0, 96 slots per tab) seeded to a level. The shops'
 * stock comes from shop-stock.tsv (a SELECT of shopitems: item id, lowest price) because the sims have no database.
 * The server's random HP/MP gain is fixed at the middle of its range while seeding, so a case replays exactly.
 */
final class BotSimBuild {
    private static Map<Integer, Integer> stock;

    private BotSimBuild() {
    }

    /** A character of this job (the last of its path that its level reaches) and level, in `map`, not yet in its player list. */
    static Character make(Client c, MapleMap map, int id, String name, Job job, int level) throws Exception {
        Character ch = Character.getDefault(c);
        ch.setGMLevel(0);
        c.setPlayer(ch);
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC, InventoryType.CASH}) {
            assertEquals(96, ch.getInventory(t).getSlotLimit(), "new characters start with 96 slots per tab");
        }
        assertEquals(0, ch.gmLevel());
        BotSim.setField(ch, "id", id);
        ch.setName(name);
        ch.setMap(map);
        ch.setMapId(map.getId());
        ch.setPosition(new Point(0, 0));
        BotSim.setField(ch, "loggedIn", true);
        ch.setMGC(new net.server.guild.GuildCharacter(ch)); // what a loaded character has
        BotSim.setField(ch, "canRecvPartySearchInvite", false); // no world server in the sim
        BotSim.setField(ch, "dataString", ""); // the column default of a stored character
        try (MockedStatic<Randomizer> r = Mockito.mockStatic(Randomizer.class, Mockito.CALLS_REAL_METHODS)) {
            r.when(() -> Randomizer.rand(Mockito.anyInt(), Mockito.anyInt())).thenAnswer(i -> ((int) i.getArgument(0) + (int) i.getArgument(1)) / 2);
            BotSeed.seed(ch, level, path(job), stock());
        }
        assertEquals(job, ch.getJob(), "level " + level + " does not reach " + job);
        return ch;
    }

    /** The job's tiers in order, e.g. Hero: 100, 110, 111, 112. */
    static int[] path(Job job) {
        int id = job.getId();
        if (id == 0) {
            return new int[0];
        }
        if (id / 100 == 22) { // Evan: 2200, then one job per growth
            return java.util.stream.IntStream.concat(java.util.stream.IntStream.of(2200), java.util.stream.IntStream.rangeClosed(2210, id)).toArray();
        }
        if (id % 100 == 0) {
            return new int[]{id};
        }
        int[] out = new int[2 + id % 10];
        out[0] = id / 100 * 100;
        for (int i = 0; i <= id % 10; i++) {
            out[1 + i] = id / 10 * 10 + i;
        }
        return out;
    }

    private static synchronized Map<Integer, Integer> stock() throws Exception {
        if (stock == null) {
            stock = new HashMap<>();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(BotSimBuild.class.getResourceAsStream("shop-stock.tsv")))) {
                for (String line; (line = in.readLine()) != null; ) {
                    String[] f = line.split("\t");
                    stock.put(Integer.parseInt(f[0]), Integer.parseInt(f[1]));
                }
            }
        }
        return stock;
    }
}
