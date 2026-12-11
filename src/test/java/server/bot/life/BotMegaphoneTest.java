package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.life.BotMegaphone.Kind;
import server.bot.life.BotMegaphone.Limiter;
import server.bot.life.BotMegaphone.Purpose;
import server.bot.life.BotPersona.Archetype;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotMegaphoneTest {
    private static final int N = 20_000;

    private static Map<Purpose, Integer> mix(Archetype a, boolean moment) {
        Random r = new Random(5);
        Map<Purpose, Integer> m = new EnumMap<>(Purpose.class);
        for (int i = 0; i < N; i++) {
            m.merge(BotMegaphone.purpose(a, moment, r), 1, Integer::sum);
        }
        return m;
    }

    @Test
    void theWorldRateIsAboutOneAMinuteOverASimHour() {
        Limiter world = new Limiter(BotMegaphone.WORLD_MEAN_MS);
        Random r = new Random(9);
        int shouts = 0;
        long last = -1, minGap = Long.MAX_VALUE, maxGap = 0;
        for (long t = 0; t < 3_600_000; t += 1000) {
            if (world.claim(t, r)) {
                shouts++;
                minGap = last < 0 ? minGap : Math.min(minGap, t - last);
                maxGap = last < 0 ? maxGap : Math.max(maxGap, t - last);
                last = t;
            }
        }
        assertTrue(shouts >= 52 && shouts <= 68, "super megaphones in an hour: " + shouts);
        assertTrue(minGap >= 30_000 && maxGap <= 91_000, minGap + ".." + maxGap);
        assertFalse(world.claim(last + 1000, r), "one at a time: the next one waits");
    }

    @Test
    void theRegularMegaphoneIsRarer() {
        Limiter reg = new Limiter(BotMegaphone.REGULAR_MEAN_MS);
        Random r = new Random(3);
        int n = 0;
        for (long t = 0; t < 3_600_000; t += 1000) {
            n += reg.claim(t, r) ? 1 : 0;
        }
        assertTrue(n >= 9 && n <= 16, "regular megaphones in an hour: " + n);
    }

    @Test
    void aMerchantSellsAndBuysAndNeverCelebrates() {
        Map<Purpose, Integer> m = mix(Archetype.MERCHANT, true);
        assertEquals(0, m.getOrDefault(Purpose.GZ, 0));
        assertEquals(0, m.getOrDefault(Purpose.DRAMA, 0));
        assertEquals(0, m.getOrDefault(Purpose.PARTY, 0));
        assertTrue(m.get(Purpose.SELL) > m.get(Purpose.BUY) && m.get(Purpose.BUY) > m.getOrDefault(Purpose.JOKE, 0), m.toString());
    }

    @Test
    void aJokerJokesAndASocialOneCongratulatesAndLooksForAParty() {
        Map<Purpose, Integer> joker = mix(Archetype.JOKER, true);
        for (Purpose p : Purpose.values()) {
            assertTrue(p == Purpose.JOKE || joker.getOrDefault(p, 0) < joker.get(Purpose.JOKE), joker.toString());
        }
        Map<Purpose, Integer> social = mix(Archetype.SOCIAL, true);
        assertTrue(social.get(Purpose.GZ) > social.get(Purpose.SELL) && social.get(Purpose.PARTY) > social.get(Purpose.BUY), social.toString());
    }

    @Test
    void noOneCongratulatesWithoutAMoment() {
        for (Archetype a : Archetype.values()) {
            assertEquals(0, mix(a, false).getOrDefault(Purpose.GZ, 0), a.toString());
        }
    }

    @Test
    void everyKindFollowsItsPurpose() {
        Random r = new Random(1);
        for (int i = 0; i < 200; i++) {
            assertEquals(Kind.ITEM, BotMegaphone.kind(Purpose.SELL, r));
            assertEquals(Kind.SUPER, BotMegaphone.kind(Purpose.BUY, r));
            assertTrue(BotMegaphone.kind(Purpose.DRAMA, r) != Kind.REGULAR && BotMegaphone.kind(Purpose.DRAMA, r) != Kind.ITEM);
        }
    }

    @Test
    void theSpecialMegaphonesAreRareButPicked() {
        Random r = new Random(7);
        Map<Kind, Integer> n = new EnumMap<>(Kind.class);
        int avatars = 0, total = 0;
        for (Purpose p : new Purpose[]{Purpose.GZ, Purpose.JOKE, Purpose.PARTY, Purpose.DRAMA}) {
            for (int i = 0; i < N; i++) {
                Kind k = BotMegaphone.kind(p, r);
                n.merge(k, 1, Integer::sum);
                total++;
                avatars += k.avatar() ? 1 : 0;
            }
        }
        for (Kind k : Kind.values()) {
            if (k.avatar()) {
                assertTrue(n.getOrDefault(k, 0) > 0, k + " is picked sometimes: " + n);
            }
        }
        assertTrue(avatars > total * 0.04 && avatars < total * 0.12, "avatar share " + avatars + "/" + total);
        assertTrue(n.getOrDefault(Kind.REGULAR, 0) > 0 && n.get(Kind.SUPER) > avatars, n.toString());
    }

    @Test
    void aShoutHoldsTheOtherLimiterBackSoTwoDoNotFireTogether() {
        Limiter other = new Limiter(BotMegaphone.REGULAR_MEAN_MS);
        other.hold(1_000 + BotMegaphone.SPACING_MS);
        assertFalse(other.open(1_000 + BotMegaphone.SPACING_MS - 1));
        assertTrue(other.open(1_000 + BotMegaphone.SPACING_MS));
    }

    @Test
    void theMegaphonesAreTheOnesTheCashShopSells() {
        for (Kind k : Kind.values()) {
            assertTrue(BotMegaphone.sells(k.id));
        }
        assertFalse(BotMegaphone.sells(5073000) || BotMegaphone.sells(5074000) || BotMegaphone.sells(5070000));
    }
}
