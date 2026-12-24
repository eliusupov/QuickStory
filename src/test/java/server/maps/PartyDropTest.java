package server.maps;

import client.Character;
import client.Client;
import client.inventory.Item;
import net.server.world.Party;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.bot.BotClient;
import server.life.Monster;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PartyDropTest {
    private static Character chr(Client client, boolean party, boolean event) {
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getClient()).thenReturn(client);
        Mockito.when(c.getParty()).thenReturn(party ? Mockito.mock(Party.class) : null);
        Mockito.when(c.getEventInstance()).thenReturn(event ? Mockito.mock(EventInstanceManager.class) : null);
        return c;
    }

    @Test
    void aPlayersKillIsHisAloneOutsidePartyQuests() {
        assertFalse(MapleMap.partyDrop(chr(Mockito.mock(Client.class), true, false)));
        assertTrue(MapleMap.partyDrop(chr(Mockito.mock(Client.class), true, true)));
        assertTrue(MapleMap.partyDrop(chr(Mockito.mock(BotClient.class), true, false)));
        assertFalse(MapleMap.partyDrop(chr(Mockito.mock(BotClient.class), false, false)));
    }

    @Test
    void aPartyMembersPetCannotTakeAPlayersKill() {
        Character me = chr(Mockito.mock(Client.class), true, false), friend = chr(Mockito.mock(Client.class), true, false);
        Mockito.when(me.getId()).thenReturn(1);
        Mockito.when(friend.getId()).thenReturn(2);
        Mockito.when(me.getPartyId()).thenReturn(5);
        Mockito.when(friend.getPartyId()).thenReturn(5);
        Mockito.when(friend.isPartyMember(1)).thenReturn(true);
        MapItem mine = new MapItem(new Item(4000000, (short) 0, (short) 1), new Point(), Mockito.mock(Monster.class), me, me.getClient(), (byte) 0, false);
        mine.setDropTime(server.bot.BotClock.now());
        assertFalse(mine.canBePickedBy(friend));
        assertTrue(mine.canBePickedBy(me));
        MapItem shared = new MapItem(new Item(4000000, (short) 0, (short) 1), new Point(), Mockito.mock(Monster.class), me, me.getClient(), (byte) 1, false);
        shared.setDropTime(server.bot.BotClock.now());
        assertTrue(shared.canBePickedBy(friend));
    }

    @Test
    void theEtcToggleNeverStopsPartyQuestPasses() {
        Character off = chr(Mockito.mock(Client.class), true, true); // isEtcDropEnabled() is false on the mock
        MapleMap map = Mockito.mock(MapleMap.class, Mockito.CALLS_REAL_METHODS);
        assertFalse(map.etcDrops(off), "outside an event the toggle holds");
        map.setEventInstance(Mockito.mock(EventInstanceManager.class));
        assertTrue(map.etcDrops(off));
    }
}
