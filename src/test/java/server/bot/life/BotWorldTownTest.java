package server.bot.life;

import constants.id.MapId;
import org.junit.jupiter.api.Test;

import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotWorldTownTest {
    @Test
    void freeMarketBotsBelongOnChannelOneAndSpillOnlyWhenEveryRoomIsFull() {
        IntUnaryOperator calm = id -> 10;
        assertEquals(MapId.FM_ENTRANCE, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 3, calm), "owner: 147 bots hung out in the Free Market of channels 2-5");
        assertEquals(910000005, BotWorldTown.fmTarget(910000005, 2, calm));
        assertEquals(0, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 1, calm), "already where he belongs");
        assertEquals(0, BotWorldTown.fmTarget(100000000, 4, calm), "not in the Free Market");

        IntUnaryOperator packedEntrance = id -> id == MapId.FM_ENTRANCE ? 178 : id == 910000007 ? 5 : 40;
        assertEquals(910000007, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 4, packedEntrance), "the entrance is packed but a room has space: the emptiest room on channel 1");
        assertEquals(910000007, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 1, packedEntrance), "an over-full entrance on channel 1 thins into the rooms");

        IntUnaryOperator allFull = id -> id == MapId.FM_ENTRANCE ? BotLife.FM_CAP : BotLife.TOWN_CAP;
        assertEquals(0, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 4, allFull), "every room full: he may stay on his channel");
        assertEquals(0, BotWorldTown.fmTarget(MapId.FM_ENTRANCE, 1, id -> id == MapId.FM_ENTRANCE ? BotLife.FM_CAP : 1), "counting himself, the entrance is at its cap, not over");
    }
}
