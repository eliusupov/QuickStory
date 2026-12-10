package server.bot.life;

import client.Character;
import client.Client;
import client.inventory.Item;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotClient;
import server.maps.MapItem;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot's pet never fetches what belongs to a real player, even a drop of his party or one past its ownership time. */
class BotPetPlayerDropTest {
    private static Character chr(int id, int party, Client c, MapleMap map) {
        Character ch = Mockito.mock(Character.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(ch.getId()).thenReturn(id);
        Mockito.when(ch.getPartyId()).thenReturn(party);
        Mockito.when(ch.getClient()).thenReturn(c);
        Mockito.when(ch.getMap()).thenReturn(map);
        Mockito.when(ch.isEquippedItemPouch()).thenReturn(true);
        Mockito.when(ch.isPartyMember(Mockito.anyInt())).thenAnswer(i -> party > 0 && i.<Integer>getArgument(0) < 100);
        return ch;
    }

    private static MapItem drop(Character owner, Point at) {
        MapItem it = new MapItem(new Item(4000000, (short) 0, (short) 1), at, owner, owner, owner.getClient(), (byte) 0, false);
        it.setDropTime(0);
        return it;
    }

    @Test
    void thePetLeavesAPlayersDropsAndTakesTheBotsOwn() {
        MapleMap map = Mockito.mock(MapleMap.class);
        Character human = chr(7, 3, Mockito.mock(Client.class), map);
        Character bot = chr(53, 3, Mockito.mock(BotClient.class), map);
        Character other = chr(54, 3, Mockito.mock(BotClient.class), map);
        Mockito.when(map.getCharacters()).thenReturn(List.of(human, bot, other));
        Mockito.when(map.getCharacterById(7)).thenReturn(human);
        Mockito.when(map.getCharacterById(53)).thenReturn(bot);
        Mockito.when(map.getCharacterById(54)).thenReturn(other);
        Point at = new Point(0, 0);
        MapItem his = drop(human, at), theirs = drop(other, at), mine = drop(bot, at);
        assertNull(BotPet.nextLoot(bot, at, List.of(his, theirs), i -> false));
        try (var inv = Mockito.mockStatic(client.inventory.manipulator.InventoryManipulator.class)) {
            inv.when(() -> client.inventory.manipulator.InventoryManipulator.checkSpace(Mockito.any(), Mockito.anyInt(), Mockito.anyInt(), Mockito.any())).thenReturn(true);
            assertSame(mine, BotPet.nextLoot(bot, at, List.of(his, theirs, mine), i -> false));
        }
    }

    @Test
    void thePetLeavesWhatABotDroppedForThePlayers() {
        MapleMap map = Mockito.mock(MapleMap.class);
        Character bot = chr(53, 3, Mockito.mock(BotClient.class), map);
        Character other = chr(54, 3, Mockito.mock(BotClient.class), map);
        Mockito.when(map.getCharacters()).thenReturn(List.of(bot, other));
        Point at = new Point(0, 0);
        MapItem dropped = new MapItem(new Item(4001008, (short) 0, (short) 1), at, other, other, other.getClient(), (byte) 2, true);
        dropped.setDropTime(0);
        assertNull(BotPet.nextLoot(bot, at, List.of(dropped), i -> false));
        assertTrue(server.bot.fight.BotLoot.belongsToPlayer(map, bot, dropped) && server.bot.fight.BotLoot.droppedByBot(dropped));
    }
}
