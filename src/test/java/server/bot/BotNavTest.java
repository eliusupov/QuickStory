package server.bot;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotNavTest {
    @Test
    void routesOverShortestHopsAndReportsUnreachable() {
        BotNav.Edge ab = new BotNav.Edge(1, 2, BotNav.Kind.JUMP, 0, 50, 0);
        BotNav.Edge bc = new BotNav.Edge(2, 3, BotNav.Kind.LADDER, 0, 0, 0);
        BotNav.Edge ac = new BotNav.Edge(1, 3, BotNav.Kind.DROP, 0, 0, 0);
        BotNav.Edge cd = new BotNav.Edge(3, 4, BotNav.Kind.DROP, 0, 0, 0);
        Map<Integer, List<BotNav.Edge>> g = Map.of(1, List.of(ab, ac), 2, List.of(bc), 3, List.of(cd));
        assertEquals(List.of(ac, cd), BotNav.path(BotNav.bfs(g, 1), 1, 4));
        assertEquals(List.of(), BotNav.path(BotNav.bfs(g, 1), 1, 1));
        assertNull(BotNav.path(BotNav.bfs(g, 4), 4, 1));
        assertTrue(BotNav.airtime(70) < BotNav.airtime(10));
    }
}
