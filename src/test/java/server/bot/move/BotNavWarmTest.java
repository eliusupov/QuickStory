package server.bot.move;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotSim;
import server.maps.MapFactory;

import java.awt.Point;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A graph built in the background from the WZ data is the graph a tick would have built from the channel's map; a tick never builds one. */
@Tag("sim")
class BotNavWarmTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static String shape(BotNavGraph g) {
        StringBuilder sb = new StringBuilder(g.plats.toString());
        new java.util.TreeMap<>(g.graph).forEach((p, es) -> {
            sb.append(p).append(':');
            es.forEach(e -> sb.append(e.from()).append('>').append(e.to()).append(e.kind()).append(e.x()).append(',').append(e.landX()).append(',').append(e.toY()).append(',')
                    .append(e.grabY()).append(',').append(e.hop()).append(',').append(e.grabX()).append(java.util.Arrays.toString(e.via())).append(';'));
        });
        return sb.toString();
    }

    @Test
    void warmGraphEqualsTheChannelMapsGraph() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(0, 215), new Point(0, 215))) {
            Runtime rt = Runtime.getRuntime();
            for (int id : new int[]{100020000, 101000000, 103000000}) {
                ((Map<?, ?>) fieldOf("CACHE")).remove(id);
                System.gc();
                long before = rt.totalMemory() - rt.freeMemory();
                BotNav built = BotNav.of(s.mapOf(id));
                System.gc();
                System.out.println("nav graph of map " + id + ": " + (rt.totalMemory() - rt.freeMemory() - before) / 1024 + " KiB, " + built.plats.size() + " platforms");
                String fromChannel = shape(built);
                ((Map<?, ?>) fieldOf("CACHE")).remove(id);
                ((java.util.Set<?>) fieldOf("ASKED")).remove(id);
                BotNav.warm(List.of(id));
                long end = System.currentTimeMillis() + 20_000;
                while (!BotNav.ready(id) && System.currentTimeMillis() < end) {
                    Thread.sleep(20);
                }
                assertEquals(fromChannel, shape(BotNav.of(s.mapOf(id))), "map " + id);
            }
        }
    }

    @Test
    void aTickThreadAsksAndTheNavThreadBuilds() throws Exception {
        int id = 100030000;
        try (BotSim s = new BotSim(id, new Point(0, 215), new Point(0, 215))) {
            Field f = BotNav.class.getDeclaredField("CACHE");
            f.setAccessible(true);
            ((Map<?, ?>) f.get(null)).remove(id);
            ((java.util.Set<?>) fieldOf("ASKED")).remove(id);
            assertFalse(BotNav.ready(id));
            Bot b = s.self;
            Thread t = new Thread(() -> BotSim.step(b), "bot-tick");
            t.start();
            t.join();
            long end = System.currentTimeMillis() + 120_000; // the nav thread can queue behind other warm maps on a loaded machine; it returns at once when ready
            while (!BotNav.ready(id) && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
            assertTrue(BotNav.ready(id));
        }
    }

    private static Object fieldOf(String name) throws Exception {
        Field f = BotNav.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }
}
