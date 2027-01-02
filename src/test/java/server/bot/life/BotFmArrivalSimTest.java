package server.bot.life;

import client.Job;
import constants.id.MapId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;
import server.maps.MapleMap;
import server.maps.Portal;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot that warps in arrives on the floor under the spawn point, not in the air where the map's 'sp' portal hangs. */
@Tag("sim")
class BotFmArrivalSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void everySpawnPointOfTheFreeMarketHasTheFloorUnderIt() throws Exception {
        try (BotSim s = new BotSim(true, 102000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 90)) { // past every PQ band
            MapleMap fm = s.mapOf(MapId.FM_ENTRANCE);
            int n = 0;
            for (Portal sp : fm.getPortals()) {
                if (sp.getName().equals("sp")) {
                    Point at = fm.groundUnder(sp.getPosition());
                    assertEquals(sp.getPosition().x, at.x);
                    assertTrue(at.y - sp.getPosition().y > 40, "hangs in the air: " + sp.getPosition() + " floor " + at);
                    assertEquals(at, fm.groundUnder(at), "already on a floor");
                    n++;
                }
            }
            assertEquals(3, n);
        }
    }

    @Test
    void aBotLoggingInInsideTheFreeMarketKeepsItAsHisTown() throws Exception {
        for (int at : new int[]{MapId.FM_ENTRANCE, BotStall.FIRST_ROOM}) {
            try (BotSim s = new BotSim(true, at, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 90)) { // past every PQ band
                s.self.lead(null);
                s.bot.setMapTransitionComplete();
                java.lang.reflect.Method decide = BotWorld.class.getDeclaredMethod("decide", server.bot.Bot.class, BotWorld.Res.class, client.Character.class, long.class);
                decide.setAccessible(true);
                for (int i = 0; i < 40; i++) {
                    BotWorld.Res r = new BotWorld.Res(s.bot.getId(), 1, s.bot.getName(), s.bot.getJob().getId());
                    r.on = true;
                    decide.invoke(null, s.self, r, s.bot, server.bot.BotClock.now());
                    assertTrue(r.act != BotLife.Activity.TRAIN, "left at once from " + at);
                    assertEquals(at, s.bot.getMapId());
                }
            }
        }
    }
}
