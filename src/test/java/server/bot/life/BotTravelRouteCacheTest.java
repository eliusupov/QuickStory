package server.bot.life;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The packed-key route cache answers what the search does: a call with no blocked map (cached) equals one with a blocked map that is on no route (searched). */
class BotTravelRouteCacheTest {
    private static final int[] MAPS = {10000, 20000, 30000, 40000, 100000000, 101000000, 102000000, 103000000, 104000000, 120000000, 200000000, 211000000, 220000000, 910000000, 0};

    @Test
    void cachedRoutesEqualSearchedRoutes() {
        for (int from : MAPS) {
            for (int to : MAPS) {
                for (int variant : new int[]{0, 3, 7}) {
                    for (boolean boat : new boolean[]{false, true}) {
                        List<BotTravel.Link> cached = BotTravelMap.route(from, to, boat, Set.of(), Set.of(), variant);
                        List<BotTravel.Link> again = BotTravelMap.route(from, to, boat, Set.of(), Set.of(), variant);
                        List<BotTravel.Link> searched = BotTravelMap.route(from, to, boat, Set.of(-5), Set.of(), variant);
                        assertEquals(searched, cached, from + " -> " + to + " v" + variant + " boat " + boat);
                        assertEquals(cached, again);
                    }
                }
            }
        }
    }
}
