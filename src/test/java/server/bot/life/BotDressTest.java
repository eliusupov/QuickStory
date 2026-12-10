package server.bot.life;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotDressTest {
    private static int slot(int id, boolean cash, Integer... filled) {
        Set<Integer> f = Set.of(filled);
        return BotPet.slotOf(id, cash, s -> !f.contains(s));
    }

    @Test
    void cashEquipsGoToTheirCashSlot() {
        assertEquals(-101, slot(1000001, true));
        assertEquals(-105, slot(1050001, true));
        assertEquals(0, slot(1050001, true, -106), "cash overall needs the cash bottom slot empty");
        assertEquals(-109, slot(1102000, true));
        assertEquals(0, slot(1702000, true), "weapon cover needs a weapon");
        assertEquals(-111, slot(1702000, true, -11));
        assertEquals(-113, slot(1112100, true, -112));
        assertEquals(0, slot(1000001, true, -101));
    }

    @Test
    void regularGearStaysAndPetItemsKeepTheirSlot() {
        assertEquals(0, slot(1002001, false));
        assertEquals(-123, slot(1812000, false));
    }
}
