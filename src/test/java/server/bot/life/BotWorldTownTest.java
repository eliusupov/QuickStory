package server.bot.life;

import constants.id.MapId;
import org.junit.jupiter.api.Test;

import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotWorldTownTest {
    @Test
    void idleFreeMarketBotsStandAtTheChannelOneEntranceNeverInTheRooms() {
        IntUnaryOperator calm = id -> 10;
        assertEquals(MapId.FM_ENTRANCE, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 3, calm), "owner: 147 bots hung out in the Free Market of channels 2-5");
        assertEquals(MapId.FM_ENTRANCE, BotWorldTown.fmTarget(910000005, 1, calm), "owner: the rooms are for shops and buyers");
        assertEquals(MapId.FM_ENTRANCE, BotWorldTown.fmTarget(910000005, 2, calm));
        assertEquals(0, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 1, calm), "already where he belongs");
        assertEquals(0, BotWorldTown.fmTarget(100000000, 4, calm), "not in the Free Market");

        IntUnaryOperator packed = id -> id == MapId.FM_ENTRANCE ? BotLife.FM_CAP : 1;
        assertEquals(0, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 1, packed), "counting himself, the entrance is at its cap, not over");
        assertEquals(-1, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 4, packed), "the entrance is full: he leaves, never into a room or another channel");
        assertEquals(-1, BotWorldTown.fmTarget(910000007, 1, packed));
    }
}
