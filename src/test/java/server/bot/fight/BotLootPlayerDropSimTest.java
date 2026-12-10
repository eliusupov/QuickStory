package server.bot.fight;

import client.Character;
import client.inventory.Item;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real player in a party with two bots: the bots take their own drops and never his, nor each other's while he is on the map. */
@Tag("sim")
class BotLootPlayerDropSimTest {
    private static final int MAP = 100020000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static MapItem drop(BotSim s, MapObject from, Character owner, Point at) {
        s.map.spawnItemDrop(from, owner, new Item(4000000, (short) 0, (short) 1), at, (byte) 0, false);
        MapItem it = null;
        for (MapObject o : s.map.getMapObjectsInRange(at, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
            if (it == null || o.getObjectId() > it.getObjectId()) {
                it = (MapItem) o;
            }
        }
        it.setDropTime(BotClock.now() - 60_000);
        return it;
    }

    @Test
    void botsNeverTakeARealPlayersDropsInHisParty() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215)).live(7)) {
            s.self.leader = null;
            s.kit(4000, 1500, 100, 100);
            Bot second = s.addBot(54, "SimBot2", new Point(-20, 215));
            second.leader = null;
            Character human = s.player(77, new Point(150, 215));
            Mockito.when(human.getClient().getPlayer()).thenReturn(human);
            Party party = new Party(1, new PartyCharacter(human));
            party.addMember(new PartyCharacter(s.bot));
            party.addMember(new PartyCharacter(second.bot));
            human.setParty(party);
            s.bot.setParty(party);
            second.bot.setParty(party);

            MapItem his = drop(s, human, human, new Point(-60, 215));
            MapItem hisByBot = drop(s, s.bot, human, new Point(-20, 215));
            MapItem byBot = drop(s, second.bot, second.bot, new Point(-70, 215));
            assertTrue(BotLoot.belongsToPlayer(s.map, s.bot, byBot) && BotLoot.belongsToPlayer(s.map, s.bot, his));
            assertFalse(BotLoot.belongsToPlayer(s.map, second.bot, byBot));
            s.mob(1210100, -90, 210);
            s.mob(1210100, 10, 210);
            int meso = s.bot.getMeso();
            assertTrue(s.run(90_000, () -> s.live.kills > 1 && s.bot.getMeso() > meso), "the bots keep killing and looting their own");
            assertFalse(his.isPickedUp(), "the player's own drop");
            assertFalse(hisByBot.isPickedUp(), "the player's drop lying at a bot's feet");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
