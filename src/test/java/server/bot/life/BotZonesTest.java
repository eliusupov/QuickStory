package server.bot.life;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotZonesTest {
    @Test
    void crowdsFollowTheOwnersLevelBands() {
        assertEquals(1.0, BotZones.training(40, 220010000), 0); // Ludibrium peak 35-45
        assertEquals(1.0, BotZones.training(25, 103010000), 0); // Kerning 21-30
        assertEquals(1.0, BotZones.training(90, 240010000), 0); // Leafre 70-120
        assertTrue(BotZones.training(90, 100010000) < 0.1, "a level 90 is rare on Victoria Island");
        assertEquals(BotZones.OTHER, BotZones.training(50, 540010000), 0);
    }

    @Test
    void townsFavourTheFreeMarketThenHenesysAndKerningThenTheLevelTown() {
        Random r = new Random(1);
        Map<Integer, Integer> picks = new HashMap<>();
        for (int i = 0; i < 20_000; i++) {
            picks.merge(BotLife.pickTown(40, Map.of(), r), 1, Integer::sum);
        }
        int fm = picks.get(BotZones.FREE_MARKET), henesys = picks.get(BotZones.HENESYS), ludi = picks.get(220000000);
        assertTrue(fm > henesys && henesys > ludi, picks.toString());
        assertFalse(picks.containsKey(240000000), "a level 40 is never in Leafre, below its zone: " + picks);
        Map<Integer, Integer> fresh = new HashMap<>();
        for (int i = 0; i < 5_000; i++) {
            fresh.merge(BotLife.pickTown(1, Map.of(), r), 1, Integer::sum);
        }
        assertTrue(fresh.keySet().stream().allMatch(t -> t / 1_000_000 <= 120 || t == BotZones.FREE_MARKET), "a level 1 stays on Victoria Island: " + fresh);
        assertTrue(fresh.containsKey(120000000), "Nautilus is a starting town: " + fresh);
    }

    @Test
    void aFullTownTakesNoMore() {
        Random r = new Random(2);
        Map<Integer, Integer> here = Map.of(BotZones.FREE_MARKET, 400);
        for (int i = 0; i < 2000; i++) {
            assertTrue(BotLife.pickTown(60, here, r) != BotZones.FREE_MARKET);
        }
    }

    @Test
    void capFollowsMobsStandingAndPlatformLength() {
        int antTunnel3 = BotZones.roomOf(105050200), henesys1 = BotZones.roomOf(104040000), toyFactory = BotZones.roomOf(220020000), rainForest = BotZones.roomOf(100020000);
        assertTrue(antTunnel3 > henesys1, "100 spawns on a long map beat 39: " + antTunnel3 + " vs " + henesys1);
        assertTrue(henesys1 >= toyFactory, "39 spawns on 8000 px are no fewer than 22 on 4500: " + henesys1 + " vs " + toyFactory);
        assertTrue(toyFactory >= rainForest);
        assertTrue(antTunnel3 <= 8, "a corridor of 100 spawns takes a few bots, not a crowd: " + antTunnel3);
        assertEquals(BotZones.CAP_MIN, rainForest);
        assertTrue(BotZones.roomOf(104010001) <= BotZones.roomOf(104040001), "Pig Beach, 22 spawns, is no bigger than Henesys Hunting Ground II");
        for (int m : new int[]{105050200, 104040000, 220020000, 100020000}) {
            assertEquals(BotZones.roomOf(m), BotZones.capOf(m), "a hotspot holds its crowd on top of its room: " + m);
        }
    }

    @Test
    void loginChannelIsTheQuietestOfAnyNumberOfChannels() {
        org.junit.jupiter.api.Assertions.assertEquals(2, BotWorld.quietest(java.util.Map.of(1, 5, 2, 3)));
        org.junit.jupiter.api.Assertions.assertEquals(3, BotWorld.quietest(java.util.Map.of(1, 5, 2, 4, 3, 1)));
        org.junit.jupiter.api.Assertions.assertEquals(1, BotWorld.quietest(java.util.Map.of(1, 0, 2, 0, 3, 0)));
    }

    @Test
    void aKnightOfCygnusHangsOutInEreveAndAnExplorerDoesNot() {
        assertEquals(BotZones.EREVE, BotZones.home(1100));
        assertEquals(BotZones.EREVE, BotZones.home(1000));
        assertEquals(BotZones.RIEN, BotZones.home(2110));
        assertEquals(0, BotZones.home(112));
        Random r = new Random(5);
        int ereve = 0;
        for (int i = 0; i < 20_000; i++) {
            ereve += BotLife.pickTown(40, BotZones.EREVE, Map.of(), r) == BotZones.EREVE ? 1 : 0;
            assertTrue(BotLife.pickTown(40, 0, Map.of(), r) != BotZones.EREVE);
        }
        assertTrue(ereve > 1_000, "Ereve weighs like Henesys: " + ereve);
    }
}
