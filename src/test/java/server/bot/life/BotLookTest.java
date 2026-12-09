package server.bot.life;

import client.Character;
import client.inventory.Pet;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.life.BotLook.Offer;

import java.awt.Point;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotLookTest {
    private static final List<Offer> CATALOG = List.of(
            new Offer(1, 5000001, 5000, 2), new Offer(2, 5000002, 4900, 2), new Offer(3, 5000028, 100, 2),
            new Offer(4, 1812000, 2400, 2), new Offer(5, 1812001, 2400, 2), new Offer(6, 5140000, 1800, 2),
            new Offer(10, 1000001, 1800, 0), new Offer(11, 1000002, 1800, 1), new Offer(12, 1000003, 1900, 2),
            new Offer(13, 1040001, 1500, 2), new Offer(14, 1040002, 1600, 2), new Offer(15, 1060001, 900, 2),
            new Offer(16, 1070001, 1000, 2), new Offer(17, 1070002, 1100, 2));

    private static int next(int nx, Set<Integer> owned, int level, int gender, long seed) {
        return BotLook.nextBuy(CATALOG, id -> 0, nx, owned, level, gender, seed);
    }

    @Test
    void buysPetThenMagnetPouchPermitThenClothing() {
        assertEquals(2, next(9999, Set.of(), 30, 0, 1), "cheapest pet, evolving egg skipped");
        assertEquals(-1, next(4000, Set.of(), 30, 0, 1), "saves up for the pet");
        assertEquals(4, next(9999, Set.of(5000002), 30, 0, 1));
        assertEquals(5, next(9999, Set.of(5000002, 1812000), 30, 0, 1));
        assertEquals(6, next(9999, Set.of(5000002, 1812000, 1812001), 30, 0, 1));
        int clothing = next(9999, Set.of(5000002, 1812000, 1812001), 15, 0, 1);
        assertTrue(clothing >= 10, "permit needs level 16, so clothing at 15");
    }

    @Test
    void sameSeedSameLookAndGenderFits() {
        Set<Integer> done = Set.of(5000002, 1812000, 1812001, 5140000);
        assertEquals(next(9999, done, 30, 0, 7), next(9999, done, 30, 0, 7));
        assertNotEquals(BotLook.slotOrder(1), BotLook.slotOrder(2));
        for (long seed = 0; seed < 20; seed++) {
            assertNotEquals(11, next(9999, Set.of(5000002, 1812000, 1812001, 5140000, 1040001, 1060001, 1070001), 30, 0, seed), "female hat for a male");
        }
    }

    @Test
    void hungryBelowFeedAtAndPetNeedsPouchForItems() {
        Pet pet = Mockito.mock(Pet.class);
        Mockito.when(pet.getFullness()).thenReturn(BotPet.FEED_AT - 1, BotPet.FEED_AT);
        assertTrue(BotPet.hungry(pet));
        assertFalse(BotPet.hungry(pet));

        Character chr = Mockito.mock(Character.class);
        Mockito.when(chr.isEquippedMesoMagnet()).thenReturn(true);
        assertEquals(new BotPet.Rights(false, true), BotPet.lootRights(chr));
    }

    @Test
    void petTrailsTheOwnerAndStandsWhenHeStands() {
        List<Point> walk = List.of(new Point(0, 0), new Point(100, 0), new Point(200, 0), new Point(300, 0), new Point(400, 0), new Point(500, 0));
        assertEquals(new Point(200, 0), BotPet.follow(new Point(100, 0), walk), "lag 3: target (200,0), within one step");
        assertEquals(new Point(140, 0), BotPet.follow(new Point(0, 0), List.of(new Point(0, 0), new Point(900, 0), new Point(900, 0), new Point(900, 0), new Point(900, 0))));
        assertEquals(new Point(10, 0), BotPet.follow(new Point(10, 0), List.of(new Point(20, 0))), "owner standing: pet stays");
    }
}
