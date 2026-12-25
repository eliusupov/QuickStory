package server.bot;

import config.YamlConfig;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.maps.MapFactory;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real hunting map, emptied and refilled by its own respawn, holds MOB_DENSITY times the normal mobs. */
@Tag("sim")
class MobDensitySimTest {
    private static long clock;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aRefilledMapHoldsTheConfiguredShare() throws Exception {
        double was = YamlConfig.config.server.MOB_DENSITY;
        try (BotSim s = new BotSim(true, 100020000, new Point(-200, 215), new Point(-220, 215))) {
            int full = refill(s, 103000101, 1.0), less = refill(s, 103000101, 0.75), carnival = refill(s, 980000101, 0.75), carnivalFull = refill(s, 980000101, 1.0);
            System.out.println("[density] 1.0: " + full + " mobs, 0.75: " + less + " mobs; carnival " + carnivalFull + " / " + carnival);
            assertTrue(full > 20 && carnivalFull > 0, "setup: the maps refill: " + full + ", " + carnivalFull);
            assertEquals(full * 0.75, less, 1);
            assertEquals(carnivalFull, carnival, "Monster Carnival keeps its mobs");
        } finally {
            YamlConfig.config.server.MOB_DENSITY = was;
        }
    }

    private static int refill(BotSim s, int id, double density) throws Exception {
        YamlConfig.config.server.MOB_DENSITY = density;
        MapleMap m = MapFactory.loadMapFromWz(id, 0, 1, null);
        java.lang.reflect.Field f = MapleMap.class.getDeclaredField("characters");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        Collection<client.Character> here = (Collection<client.Character>) f.get(m);
        here.add(s.bot);
        m.killAllMonsters();
        assertEquals(0, m.getAllMonsters().size(), "emptied");
        m.restoreMapSpawnPoints();
        Mockito.when(Server.getInstance().getCurrentTime()).thenReturn(clock += 10_000_000L);
        for (int i = 0; i < 5; i++) {
            m.respawn();
        }
        return m.getAllMonsters().size();
    }
}
