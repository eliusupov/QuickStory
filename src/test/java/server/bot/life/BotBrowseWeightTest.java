package server.bot.life;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.maps.MapObject;
import server.maps.PlayerShop;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A player's shop, and a room holding one, is chosen about 2.5 times as often as a bot's. */
class BotBrowseWeightTest {
    private static final int BOT = 91001, REAL = 91002;

    private static PlayerShop shop(int owner) {
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getId()).thenReturn(owner);
        PlayerShop s = Mockito.mock(PlayerShop.class);
        Mockito.when(s.getOwner()).thenReturn(c);
        return s;
    }

    @Test
    void realShopAndItsRoomAreChosenAboutTwoAndAHalfTimesAsOften() {
        BotWorld.RES.put(BOT, Mockito.mock(BotWorld.Res.class));
        try {
            PlayerShop bot = shop(BOT), real = shop(REAL);
            assertEquals(1, BotBrowse.weight(bot));
            assertEquals(2.5, BotBrowse.weight(real));
            Random rng = new Random(1);
            int first = BotStall.FIRST_ROOM, rooms = BotStall.LAST_ROOM - first + 1;
            int realPicked = 0, realRoom = 0, n = 20_000;
            for (int i = 0; i < n; i++) {
                realPicked += BotBrowse.draw(List.<MapObject>of(bot, real), BotBrowse::weight, rng) == real ? 1 : 0;
                realRoom += BotBrowse.pickRoom(first, id -> List.of(id == first ? real : bot), rng) == first ? 1 : 0;
            }
            double shopRatio = (double) realPicked / (n - realPicked);
            double roomRatio = (double) realRoom / (n - realRoom) * (rooms - 1);
            assertTrue(Math.abs(shopRatio - 2.5) < 0.2, "shop ratio " + shopRatio);
            assertTrue(Math.abs(roomRatio - 2.5) < 0.3, "room ratio " + roomRatio);
        } finally {
            BotWorld.RES.remove(BOT);
        }
    }
}
