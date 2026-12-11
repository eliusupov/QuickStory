package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.life.BotLook.Offer;
import server.bot.life.BotLook.Taste;
import server.bot.life.BotStyle.Spender;
import server.bot.life.BotStyle.Theme;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a bot dresses in is one matching set of his theme, by how much he cares, for the NX he has. */
class BotOutfitTest {
    private static final int[] PET_GEAR = {5000001, 1812000, 1812001, 1812004, 1802001, 5140000};
    private static final Set<Integer> EXTRAS = Set.of(101, 103, 108, 170, 111);

    private static List<Offer> shop(Theme t) {
        List<Offer> offers = new ArrayList<>();
        for (int id : t.items) {
            offers.add(new Offer(id, id, 1000 + id % 7 * 100, 2));
        }
        for (int id : PET_GEAR) {
            offers.add(new Offer(id, id, 1000, 2));
        }
        return offers;
    }

    private static Set<Integer> dress(Theme t, int zeal, int nx, int gender, long seed) {
        Set<Integer> owned = new HashSet<>();
        List<Offer> offers = shop(t);
        Taste taste = new Taste(Spender.FASHION, t, zeal);
        for (int i = 0; i < 40; i++) {
            int sn = BotLook.nextBuy(offers, id -> 0, (a, b) -> true, nx, owned, 120, gender, seed, taste);
            if (sn < 0) {
                break;
            }
            Offer o = offers.stream().filter(x -> x.sn() == sn).findFirst().orElseThrow();
            nx -= o.price();
            assertTrue(owned.add(o.itemId()));
        }
        Arrays.stream(PET_GEAR).forEach(owned::remove);
        return owned;
    }

    @Test
    void aRichFashionLoverWearsOneMatchingSet() {
        for (Theme t : Theme.values()) {
            for (int gender = 0; gender < 2; gender++) {
                for (long seed = 0; seed < 25; seed++) {
                    final int g = gender;
                    Set<Integer> worn = dress(t, 2, 1_000_000, gender, seed);
                    Set<Integer> themed = new HashSet<>(Arrays.stream(t.items).boxed().toList());
                    assertTrue(themed.containsAll(worn), t + " clutter: " + worn);
                    Set<Integer> slots = new HashSet<>();
                    for (int id : worn) {
                        assertTrue(slots.add(id / 10000), t + " two pieces in one slot: " + worn);
                        assertTrue(BotStyle.suits(id, gender), t + " wrong gender: " + id);
                    }
                    assertFalse(slots.contains(105) && (slots.contains(104) || slots.contains(106)), t + " overall and top: " + worn);
                    assertTrue(slots.contains(100) || shop(t).stream().noneMatch(o -> o.itemId() / 10000 == 100 && BotStyle.suits(o.itemId(), g)), t + " no hat");
                    assertTrue(slots.size() >= 4, t + " a full set, not a hat: " + worn);
                }
            }
        }
    }

    @Test
    void whoCaresLessWearsLess() {
        for (Theme t : Theme.values()) {
            for (long seed = 0; seed < 25; seed++) {
                assertEquals(Set.of(), dress(t, 0, 1_000_000, 0, seed), "no zeal, no NX look");
                Set<Integer> some = dress(t, 1, 1_000_000, 0, seed);
                Set<Integer> all = dress(t, 2, 1_000_000, 0, seed);
                assertTrue(some.stream().noneMatch(id -> EXTRAS.contains(id / 10000)), t + " casual wears the all-out extras: " + some);
                assertTrue(all.size() >= some.size());
                assertTrue(all.containsAll(some), "the all-out set grows the casual one: " + some + " vs " + all);
            }
        }
    }

    @Test
    void aPoorBotWearsLittleAndANewcomerBelowTheLevelsNothing() {
        for (Theme t : Theme.values()) {
            assertEquals(Set.of(), dress(t, 2, 900, 0, 1), "under the cheapest piece");
            assertTrue(dress(t, 2, 4000, 0, 1).size() <= 4, "a few pieces for a few thousand NX");
            assertTrue(dress(t, 2, 4000, 0, 1).size() < dress(t, 2, 1_000_000, 0, 1).size());
        }
    }
}
