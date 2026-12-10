package server.bot.fight;

import client.inventory.Item;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** A quest drop only shows to players who need it: another player's quest drop is no loot for him, he would walk to it forever and the pick-up refuses. */
@Tag("sim")
class BotLootQuestDropSimTest {
    @Test
    void aQuestDropHeDoesNotNeedIsNoLoot() throws Exception {
        BotSim.initOnce();
        Point at = new Point(-60, 215);
        try (BotSim s = new BotSim(true, 100020000, at, new Point(0, 215)).live(7)) {
            s.bot.setMapTransitionComplete();
            Monster from = s.mob(100100, at.x - 40, 215);
            s.map.spawnItemDrop(from, s.bot, new Item(4032390, (short) 0, (short) 1), new Point(at.x + 40, 215), (byte) 0, false);
            MapItem drop = s.map.getMapObjectsInRange(at, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM)).stream()
                    .map(o -> (MapItem) o).findFirst().orElseThrow();
            drop.setDropTime(BotClock.now() - 5000);
            assertNotNull(s.self.loot.nearestLoot(s.map, at, false));
            BotSim.setField(drop, "questid", 2248);
            assertNull(s.self.loot.nearestLoot(s.map, at, false));
        }
    }
}
