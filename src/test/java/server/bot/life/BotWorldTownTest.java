package server.bot.life;

import constants.id.MapId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotWorldTownTest {
    @Test
    void aBotInTheFreeMarketOffChannelOneMovesThereUnlessHeKeepsAStallOrChannelOneIsPacked() {
        assertTrue(BotWorldTown.offChannelFm(MapId.FM_ENTRANCE, 3, false, false), "owner: 147 bots hung out in the Free Market of channels 2-5");
        assertTrue(BotWorldTown.offChannelFm(910000005, 2, false, false));
        assertFalse(BotWorldTown.offChannelFm(MapId.FM_ENTRANCE, 1, false, false));
        assertFalse(BotWorldTown.offChannelFm(910000005, 2, true, false), "his stall spilled over from a full channel 1");
        assertFalse(BotWorldTown.offChannelFm(MapId.FM_ENTRANCE, 4, false, true), "channel 1 is packed");
        assertFalse(BotWorldTown.offChannelFm(100000000, 4, false, false));
    }
}
