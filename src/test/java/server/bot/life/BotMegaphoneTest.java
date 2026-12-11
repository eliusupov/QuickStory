package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.life.BotMegaphone.Kind;
import server.bot.life.BotMegaphone.Limiter;
import server.bot.life.BotMegaphone.Purpose;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotMegaphoneTest {
    private static final int N = 20_000;

    @Test
    void kindShoutsAreFifteenToThirtyMinutesApart() {
        Limiter kind = new Limiter(BotMegaphone.KIND_MIN_MS, BotMegaphone.KIND_SPAN_MS);
        Random r = new Random(3);
        long now = 0, min = Long.MAX_VALUE, max = 0, last = -1;
        for (int i = 0; i < 2_000; ) {
            if (kind.claim(now, r)) {
                if (last >= 0) {
                    min = Math.min(min, now - last);
                    max = Math.max(max, now - last);
                }
                last = now;
                i++;
            }
            now += 1_000;
        }
        assertTrue(min >= 15 * 60_000L && max <= 30 * 60_000L + 1_000, min + ".." + max);
    }

    private static Map<Purpose, Integer> mix() {
        Random r = new Random(5);
        Map<Purpose, Integer> m = new EnumMap<>(Purpose.class);
        for (int i = 0; i < N; i++) {
            m.merge(BotMegaphone.purpose(r), 1, Integer::sum);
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
    void mostlySellingAndNowAndThenAKindWordNothingElse() {
        Map<Purpose, Integer> m = mix();
        assertEquals(Purpose.values().length, m.size(), m.toString());
        assertTrue(m.get(Purpose.SELL) > N * 0.83 && m.get(Purpose.SELL) < N * 0.87, m.toString());
        assertTrue(m.get(Purpose.KIND) > N * 0.13 && m.get(Purpose.KIND) < N * 0.17, m.toString());
    }

    @Test
    void everyKindFollowsItsPurpose() {
        Random r = new Random(1);
        for (int i = 0; i < 200; i++) {
            assertEquals(Kind.ITEM, BotMegaphone.kind(Purpose.SELL, r));
            Kind k = BotMegaphone.kind(Purpose.KIND, r);
            assertTrue(k != Kind.ITEM && k != Kind.TRIPLE, k.toString());
        }
    }

    @Test
    void theSpecialMegaphonesAreRareButPicked() {
        Random r = new Random(7);
        Map<Kind, Integer> n = new EnumMap<>(Kind.class);
        int avatars = 0, total = 0;
        for (Purpose p : new Purpose[]{Purpose.KIND}) {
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
