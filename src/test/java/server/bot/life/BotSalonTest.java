package server.bot.life;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BotSalonTest {
    private static BotSalon.Change first(BotStyle.Theme t, int zeal, int hair, int face, int skin, long seed, boolean cut, boolean faced) {
        java.util.List<BotSalon.Change> l = BotSalon.wants(t, zeal, hair, face, skin, seed, cut, faced);
        return l.isEmpty() ? null : l.get(0);
    }

    private static final BotStyle.Theme T = BotStyle.Theme.SCHOOL;

    @Test
    void nextChangeFollowsTheOrder() {
        long seed = 7;
        int hair = 30000 + BotStyle.pick(T.hair, seed), face = 20000 + BotStyle.pick(T.lens, seed) * 100 + 5, skin = BotStyle.pick(T.skin, seed);
        assertNull(first(T, 1, hair, face, skin, seed, false, false));
        assertEquals(BotSalon.Change.CUT, first(T, 2, hair, face, skin, seed, false, false));
        assertEquals(BotSalon.Change.FACE, first(T, 2, hair, face, skin, seed, true, false));
        assertNull(first(T, 2, hair, face, skin, seed, true, true));
        assertEquals(BotSalon.Change.SKIN, first(T, 2, hair, face, skin + 1, seed, false, false));
        assertNull(first(T, 1, hair, face, skin + 1, seed, false, false));
        assertEquals(BotSalon.Change.LENS, first(T, 1, hair, face + 100, skin + 1, seed, false, false));
        assertEquals(BotSalon.Change.DYE, first(T, 1, hair + 1, face + 100, skin + 1, seed, false, false));
    }

    @Test
    void chooseTakesTheTargetOnlyWhenOffered() {
        long seed = 7;
        int colour = BotStyle.pick(T.hair, seed), lens = BotStyle.pick(T.lens, seed), skin = BotStyle.pick(T.skin, seed);
        int hair = 30000 + (colour + 1) % 8, face = 20005;
        int[] dyes = {30000, 30001, 30002, 30003, 30004, 30005, 30006, 30007};
        assertEquals(30000 + colour, BotSalon.choose(BotSalon.Change.DYE, T, dyes, hair, face, seed));
        assertEquals(-1, BotSalon.choose(BotSalon.Change.DYE, T, new int[]{}, hair, face, seed));
        assertEquals(20005 + lens * 100, BotSalon.choose(BotSalon.Change.LENS, T, new int[]{20005 + lens * 100, 29905}, hair, face, seed));
        assertEquals(-1, BotSalon.choose(BotSalon.Change.LENS, T, new int[]{29905}, hair, face, seed));
        assertEquals(skin, BotSalon.choose(BotSalon.Change.SKIN, T, new int[]{0, 1, 2, 3, 4}, hair, face, seed));
        int[] cuts = {30060, 30140, 30200};
        int cut = BotSalon.choose(BotSalon.Change.CUT, T, cuts, hair, face, seed);
        assertEquals(cut, BotSalon.choose(BotSalon.Change.CUT, T, cuts, hair, face, seed));
        assertEquals(true, cut >= 30060);
    }
}
