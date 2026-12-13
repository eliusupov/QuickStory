package server.life;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotClient;
import server.maps.MapleMap;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MonsterLootOwnerTest {
    private static void put(MapleMap map, int id, client.Client c) {
        Character chr = Mockito.mock(Character.class);
        Mockito.when(chr.getClient()).thenReturn(c);
        Mockito.when(map.getCharacterById(id)).thenReturn(chr);
    }

    @Test
    void aBotYieldsTheDropsToAPlayerWhoHitTheMob() {
        MapleMap map = Mockito.mock(MapleMap.class);
        put(map, 1, Mockito.mock(BotClient.class));
        put(map, 2, Mockito.mock(client.Client.class));
        put(map, 3, Mockito.mock(BotClient.class));
        Map<Integer, AtomicLong> dmg = new LinkedHashMap<>();
        dmg.put(1, new AtomicLong(900));
        dmg.put(2, new AtomicLong(10));
        dmg.put(3, new AtomicLong(500));
        assertEquals(2, Monster.lootOwnerId(map, dmg, 1));
    }

    @Test
    void otherwiseTheTopDamagerKeepsThem() {
        MapleMap map = Mockito.mock(MapleMap.class);
        put(map, 1, Mockito.mock(BotClient.class));
        put(map, 3, Mockito.mock(BotClient.class));
        put(map, 4, Mockito.mock(client.Client.class));
        Map<Integer, AtomicLong> botsOnly = new LinkedHashMap<>();
        botsOnly.put(1, new AtomicLong(900));
        botsOnly.put(3, new AtomicLong(500));
        assertEquals(1, Monster.lootOwnerId(map, botsOnly, 1));
        Map<Integer, AtomicLong> playerTop = new LinkedHashMap<>();
        playerTop.put(4, new AtomicLong(900));
        playerTop.put(1, new AtomicLong(100));
        assertEquals(4, Monster.lootOwnerId(map, playerTop, 4));
    }
}
