package server.bot.shop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.bot.fight.BotHit;
import server.bot.shop.BotGear.Me;
import server.bot.shop.BotGear.Piece;
import server.bot.shop.BotGear.Sec;
import server.bot.shop.BotGear.Stats;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A dexless thief puts everything into LUK and counts DEX for nothing; a low-DEX one counts DEX only up to what the next piece asks. Real Item.wz and mobs. */
@Tag("sim")
class BotVariantGearSimTest {
    private static final int STARTER = 1472061, EARRING = 1032004, THIEF = 410, DEX = 128, LUK = 512;

    private server.bot.BotSim sim;

    @BeforeAll
    static void init() {
        server.bot.BotSim.initOnce();
    }

    @BeforeEach
    void open() throws Exception {
        sim = new server.bot.BotSim(true, 103000000, new java.awt.Point(0, 0), new java.awt.Point(0, 0), client.Job.THIEF, 25);
    }

    @AfterEach
    void close() throws Exception {
        sim.close();
    }

    private static Me thief(int dex, Sec sec) {
        return new Me(THIEF, 25, 0, STARTER, 0, BotHit.standardPdd(THIEF, 25), new Stats(4, dex, 4, 130, 18, 0, 0, 0, 0, 0), BotGear.atLevel(25), THIEF, 0, sec);
    }

    private static Piece gloves(Stats st) {
        return new Piece(1082002, -8, st, 0, 0, 0, 0, false, null);
    }

    private static Stats stat(int dex, int luk) {
        return new Stats(0, dex, 0, luk, 0, 0, 0, 0, 0, 0);
    }

    private static double gain(Me me, Piece p) {
        return BotGear.damage(me.swap((Piece) null, p)) / BotGear.damage(me) - 1;
    }

    @Test
    void dexlessCountsLukGearAndNotDexGear() {
        Me dexless = thief(25, new Sec(DEX, 25, 25));
        assertEquals(0, gain(dexless, gloves(stat(8, 0))), 1e-12, "DEX on gear is worth nothing to him");
        assertTrue(gain(dexless, gloves(stat(0, 5))) > 0, "LUK on gear is");
        assertTrue(gain(thief(25, null), gloves(stat(8, 0))) > 0, "a standard build still counts DEX");
        var picked = BotGear.best(dexless, List.of(), List.of(gloves(stat(20, 0)), gloves(stat(0, 4))), 0, 1);
        assertEquals(4, picked.get(-8).stats().luk(), "the LUK glove, not the bigger DEX one");
    }

    @Test
    void lowDexCountsDexUpToTheGapThenLuk() {
        Sec gap = new Sec(DEX, Integer.MIN_VALUE, 50);
        assertTrue(gain(thief(40, gap), gloves(stat(8, 0))) > 0, "short of the requirement a DEX glove counts");
        assertEquals(gain(thief(40, gap), gloves(stat(10, 0))), gain(thief(40, gap), gloves(stat(14, 0))), 1e-12, "and not past the gap");
        assertEquals(0, gain(thief(50, gap), gloves(stat(8, 0))), 1e-12, "gap closed: DEX is worth nothing");
        assertTrue(gain(thief(50, gap), gloves(stat(0, 5))) > 0, "LUK still is");
    }

    @Test
    void theScrollHeWantsFollowsHisBuild() {
        Map<Integer, Integer> prices = new HashMap<>();
        int dexScroll = 0, lukScroll = 0;
        for (int id = 2040300; id < 2040340; id++) {
            BotScrolls.Scroll s = BotScrolls.scroll(id);
            if (s != null && !s.chaos() && s.cursed() == 0 && s.success() == 60 && BotScrolls.scrollFits(id, EARRING) && s.gain().watk() == 0 && s.gain().matk() == 0) {
                if (s.gain().dex() > 0 && s.gain().luk() == 0) {
                    dexScroll = id;
                } else if (s.gain().luk() > 0 && s.gain().dex() == 0) {
                    lukScroll = id;
                }
            }
        }
        assertTrue(dexScroll > 0 && lukScroll > 0, "earring scrolls for DEX and LUK exist");
        prices.put(dexScroll, 100_000);
        prices.put(lukScroll, 100_000);
        try (MockedStatic<BotValue> v = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS)) {
            v.when(BotValue::shopPrices).thenReturn(prices);
            var chosen = BotGear.scrollFor(EARRING, THIEF, false);
            assertNotNull(chosen.scroll());
            assertEquals(lukScroll, chosen.scroll().id(), "dexless: the LUK scroll");
            assertTrue(BotGear.scrollFor(EARRING, THIEF, true).scroll().gain().luk() + BotGear.scrollFor(EARRING, THIEF, true).scroll().gain().dex() > 0, "standard counts either");
        }
    }
}
