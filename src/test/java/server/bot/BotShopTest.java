package server.bot;

import org.junit.jupiter.api.Test;
import server.bot.BotShop.Kind;
import server.bot.BotShop.Use;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotShopTest {
    @Test
    void triggersWhenEitherPotionKindIsLow() {
        assertTrue(BotShop.needed(List.of(new Use((short) 1, 50, Kind.HP), new Use((short) 2, 5, Kind.MP))));
        assertTrue(BotShop.needed(List.of(new Use((short) 1, 50, Kind.HP))));
        assertFalse(BotShop.needed(List.of(new Use((short) 1, 50, Kind.HP), new Use((short) 2, 20, Kind.MP))));
    }

    @Test
    void sellsOtherThenScrollsAndKeepsPotions() {
        List<Use> uses = List.of(new Use((short) 1, 5, Kind.SCROLL), new Use((short) 2, 50, Kind.HP),
                new Use((short) 3, 1, Kind.OTHER), new Use((short) 4, 9, Kind.MP), new Use((short) 5, 1, Kind.OTHER));
        assertEquals(List.of((short) 3, (short) 5, (short) 1), BotShop.sellOrder(uses));
        assertEquals(List.of(), BotShop.sellOrder(List.of(new Use((short) 1, 5, Kind.MIXED))));
    }
}
