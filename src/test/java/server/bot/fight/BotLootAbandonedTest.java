package server.bot.fight;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotClient;
import server.bot.BotHooks;
import server.maps.MapItem;
import server.maps.MapleMap;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotLootAbandonedTest {
    private static MapItem drop(boolean ffa) {
        MapItem it = Mockito.mock(MapItem.class);
        Mockito.when(it.getOwnerId()).thenReturn(5);
        Mockito.when(it.isFFADrop()).thenReturn(ffa);
        Mockito.when(it.getPosition()).thenReturn(new Point(0, 0));
        return it;
    }

    private static MapleMap mapWith(client.Client client, int ownerX) {
        Character owner = Mockito.mock(Character.class);
        Mockito.when(owner.getClient()).thenReturn(client);
        Mockito.when(owner.getPosition()).thenReturn(new Point(ownerX, 0));
        MapleMap map = Mockito.mock(MapleMap.class);
        Mockito.when(map.getCharacterById(5)).thenReturn(owner);
        return map;
    }

    @Test
    void aRealPlayersDropIsNeverTakenWhileHeIsOnTheMap() {
        MapleMap map = mapWith(Mockito.mock(client.Client.class), BotHooks.SCREEN_W * 3);
        assertFalse(BotLoot.abandoned(map, drop(true)));
    }

    @Test
    void aRealPlayersDropIsAbandonedOnceHeLeftTheMap() {
        assertTrue(BotLoot.abandoned(Mockito.mock(MapleMap.class), drop(true)));
        assertFalse(BotLoot.abandoned(Mockito.mock(MapleMap.class), drop(false)));
    }

    @Test
    void aBotsFreeForAllDropFarFromItsOwnerKeepsTheOldRule() {
        MapleMap map = mapWith(Mockito.mock(BotClient.class), BotHooks.SCREEN_W * 3);
        assertTrue(BotLoot.abandoned(map, drop(true)));
        assertFalse(BotLoot.abandoned(map, drop(false)));
    }
}
