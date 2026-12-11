package server.bot.shop;

import client.Disease;
import org.junit.jupiter.api.Test;
import server.bot.shop.BotSupply.Cure;
import server.bot.shop.BotSupply.Offer;
import server.bot.shop.BotSupply.Want;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotSupplyTest {
    @Test
    void cheapestCureThatCoversAllDiseases() {
        Cure allCure = new Cure((short) 1, 2050004, 400, EnumSet.of(Disease.POISON, Disease.SEAL, Disease.CURSE, Disease.WEAKEN, Disease.DARKNESS));
        Cure holy = new Cure((short) 2, 2050003, 300, EnumSet.of(Disease.SEAL, Disease.CURSE));
        Cure antidote = new Cure((short) 3, 2050000, 50, EnumSet.of(Disease.POISON));
        assertEquals(holy, BotSupply.cure(Set.of(Disease.SEAL, Disease.CURSE), List.of(allCure, holy, antidote)));
        assertEquals(allCure, BotSupply.cure(Set.of(Disease.SEAL, Disease.POISON), List.of(allCure, holy, antidote)));
    }

    @Test
    void percentPotionWinsOnABigPoolOnly() {
        Offer flat = new Offer(1, 0, 2000002, 310, 300, 0);
        Offer pct = new Offer(2, 0, 2000005, 10000, 0, 100);
        assertEquals(pct, BotSupply.bestRestore(List.of(flat, pct), 30000));
        assertEquals(flat, BotSupply.bestRestore(List.of(flat, pct), 500));
    }

    @Test
    void potionsBeforeScrollsWhenMesosAreShort() {
        BotSupply.Needs n = new BotSupply.Needs(List.of(new Want(1, 0, 2000002, 50, 10)), List.of(), List.of(),
                List.of(new Want(1, 1, 2040000, 100, 1)), List.of());
        assertEquals(List.of(new Want(1, 0, 2000002, 50, 10), new Want(1, 1, 2040000, 100, 1)), BotSupply.plan(600, n).get(1));
        assertEquals(List.of(new Want(1, 0, 2000002, 50, 8)), BotSupply.plan(400, n).get(1));
    }

    @Test
    void hoardBeyondTheCarryIsSoldWeakestFirst() {
        client.inventory.Item weak = new client.inventory.Item(2000000, (short) 1, (short) 300);
        client.inventory.Item strong = new client.inventory.Item(2000002, (short) 2, (short) 250);
        client.inventory.Item stray = new client.inventory.Item(2000000, (short) 3, (short) 1);
        List<BotSupply.Sale> sales = BotSupply.excess(List.of(strong, weak, stray), 250, it -> it.getItemId());
        assertEquals(List.of(new BotSupply.Sale(client.inventory.InventoryType.USE, (short) 1, (short) 300),
                new BotSupply.Sale(client.inventory.InventoryType.USE, (short) 3, (short) 1)), sales);
        assertEquals(List.of(new BotSupply.Sale(client.inventory.InventoryType.USE, (short) 1, (short) 50)),
                BotSupply.excess(List.of(weak), 250, it -> 0));
        assertEquals(List.of(), BotSupply.excess(List.of(weak), 300, it -> 0));
    }

    @Test
    void strayOffClassAmmoIsWorthLessThanAStall() {
        assertTrue(BotValue.ammoWorth(5000, 2070006, 1, 800, 0.8) < BotValue.VALUABLE_MIN);
        assertTrue(BotValue.ammoWorth(5_000_000, 2070006, 800, 800, 0.8) >= BotValue.VALUABLE_MIN);
        assertTrue(BotValue.ammoWorth(10, 2060000, 1, 1000, 0) < BotValue.VALUABLE_MIN);
    }

    @Test
    void pillThatDoesNotPayIsNotBought() {
        assertTrue(BotSupply.paysOff(1000, 20, 10, 100, 50, 600_000));
        assertFalse(BotSupply.paysOff(1000, 20, 10, 100, 1, 600_000));
        assertFalse(BotSupply.paysOff(1000, 10, 10, 100, 50, 600_000));
    }
}
