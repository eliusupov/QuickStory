package server.bot.shop;

import client.inventory.Item;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotValueCapTest {
    private static final int BWG = 1082149, SCROLL = 2040001;
    private static final Map<Integer, Long> CAP = Map.of(BWG, 100_000L, SCROLL, 500_000L);

    @BeforeEach
    void stub() {
        BotPrices.reset();
        BotPrices.src = new BotPrices.Source() {
            public int shopPrice(int id) {
                return -1;
            }

            public long npcSell(int id) {
                return 100;
            }

            public long farm(int id) {
                return 5_000_000;
            }

            public double quality(Item item) {
                return 1;
            }

            public long now() {
                return 1_000_000_000L;
            }

            public long cap(int id) {
                return CAP.getOrDefault(id, -1L);
            }
        };
    }

    @AfterEach
    void restore() {
        BotPrices.reset();
    }

    @Test
    void aCleanItemIsNeverWorthMoreThanTheNpcAsksEvenWhenFarmingItCostsMillions() {
        assertTrue(BotPrices.fair(new Item(BWG, (short) 0, (short) 1)) < 100_000);
        assertTrue(BotPrices.fair(new Item(SCROLL, (short) 0, (short) 1)) < 500_000);
        assertEquals(5_000_000, BotPrices.fair(new Item(2040002, (short) 0, (short) 1)), "no NPC source: the farm value stands");
    }

    @Test
    void cheapestTakesAnyShopAboveOneMeso() {
        Map<Integer, Integer> c = BotValue.cheapest(Map.of(1, List.of(new int[]{1082002, 100_000}, new int[]{5, 1}), 2, List.of(new int[]{1082002, 90_000}, new int[]{6, 1})));
        assertEquals(Map.of(1082002, 90_000), c);
    }

    @Test
    void recipesAreReadFromTheCraftingScripts() {
        String js = "var itemSet = [1082002, 1082003];\nvar matSet = [[4011000, 4003000], 4000003];\nvar matQtySet = [[1, 5], 10];\nvar costSet = [1000, 2000];";
        List<BotRecipes.Recipe> r = BotRecipes.parse(js);
        assertEquals(2, r.size());
        assertEquals(1082002, r.get(0).item());
        assertEquals(1000, r.get(0).fee());
        assertEquals(Map.of(4011000, 1, 4003000, 5), r.get(0).mats());
        assertEquals(Map.of(4000003, 10), r.get(1).mats());
    }
}
