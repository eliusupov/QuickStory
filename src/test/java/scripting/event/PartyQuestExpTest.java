package scripting.event;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PartyQuestExpTest {
    @Test
    @SuppressWarnings("unchecked")
    void aPartyQuestPaysDoubleAndIgnoresTheQuestRate() throws Exception {
        Character chr = mock(Character.class);
        when(chr.getExpRate()).thenReturn(6.5f);
        when(chr.getQuestExpRate()).thenReturn(4);
        EventInstanceManager eim = new EventInstanceManager(mock(EventManager.class, Mockito.RETURNS_DEEP_STUBS), "OrbisPQ");
        Field chars = EventInstanceManager.class.getDeclaredField("chars");
        chars.setAccessible(true);
        ((Map<Integer, Character>) chars.get(eim)).put(1, chr);

        eim.giveEventPlayersExp(1000);

        verify(chr).gainExp(13_000, true, true);
    }
}
