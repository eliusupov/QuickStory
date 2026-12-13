package server.maps;

import client.Character;
import client.Client;
import net.server.world.Party;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.bot.BotClient;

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
}
