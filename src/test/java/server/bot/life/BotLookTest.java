package server.bot.life;

import client.Character;
import client.inventory.Pet;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.life.BotLook.Offer;
import server.bot.life.BotLook.Taste;
import server.bot.life.BotStyle.Spender;
import server.maps.MapItem;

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
            new Offer(4, 1812000, 2400, 2), new Offer(5, 1812001, 2400, 2), new Offer(6, 5140000, 1800, 2), new Offer(7, 1812004, 1000, 2),
            new Offer(10, 1000001, 1800, 0), new Offer(11, 1000002, 1800, 1), new Offer(12, 1000003, 1900, 2),
            new Offer(13, 1040001, 1500, 2), new Offer(14, 1040002, 1600, 2), new Offer(15, 1060001, 900, 2),
            new Offer(16, 1070001, 1000, 2), new Offer(17, 1070002, 1100, 2),
            new Offer(20, 1802001, 2000, 2), new Offer(21, 1802002, 2100, 2));
    private static final java.util.function.BiPredicate<Integer, Integer> WEARS = (equip, pet) -> equip == 1802001 && pet == 5000002;

    private static int next(int nx, Set<Integer> owned, int level, int gender, long seed) {
        return next(nx, owned, level, gender, seed, new Taste(Spender.PET, BotStyle.Theme.CUTE, 1));
    }

    private static int next(int nx, Set<Integer> owned, int level, int gender, long seed, Taste taste) {
        return BotLook.nextBuy(CATALOG, id -> 0, WEARS, nx, owned, level, gender, seed, taste);
    }

    private static final Set<Integer> PET_DONE = Set.of(5000002, 1812000, 1812001, 1812004, 1802001);

    @Test
    void buysPetThenMagnetPouchPetEquipThenPermitAndClothing() {
        assertEquals(2, next(12_500, Set.of(), 30, 0, 1), "only the 4,900 pet leaves room for magnet, pouch, wing boots and the permit");
        assertEquals(-1, next(12_499, Set.of(), 30, 0, 1), "saves up for the pet");
        java.util.Set<Integer> picked = new java.util.HashSet<>();
        for (long seed = 0; seed < 20; seed++) {
            picked.add(next(20_000, Set.of(), 30, 0, seed));
        }
        assertEquals(Set.of(1, 2), picked, "any pet by seed, never the evolving egg");
        assertEquals(4, next(9999, Set.of(5000002), 30, 0, 1));
        assertEquals(-1, next(3000, Set.of(5000002), 30, 0, 1), "the permit's 1,800 stays back");
        assertEquals(5, next(9999, Set.of(5000002, 1812000), 30, 0, 1));
        assertEquals(7, next(9999, Set.of(5000002, 1812000, 1812001), 30, 0, 1), "wing boots with the magnet and pouch");
        assertEquals(20, next(9999, Set.of(5000002, 1812000, 1812001, 1812004), 30, 0, 1), "the equip made for his pet");
        assertEquals(6, next(9999, PET_DONE, 30, 0, 1));
        assertEquals(-1, next(9999, PET_DONE, 15, 0, 1), "permit needs level 16, and the CUTE theme has nothing in this catalog");
    }

    @Test
    void spenderOrdersPermitPetAndLook() {
        Set<Integer> petDone = new java.util.HashSet<>(PET_DONE);
        Set<Integer> noPermit = Set.of();
        assertEquals(6, next(20_000, noPermit, 30, 0, 1, new Taste(Spender.TRADER, null, 0)), "permit before the pet");
        assertTrue(Set.of(1, 2).contains(next(20_000, noPermit, 30, 0, 1, new Taste(Spender.PET, null, 0))), "pet before the permit");
        assertEquals(6, next(20_000, petDone, 30, 0, 1, new Taste(Spender.PET, null, 0)));
        petDone.add(5140000);
        assertEquals(-1, next(20_000, petDone, 30, 0, 1, new Taste(Spender.PET, null, 0)), "zeal 0 never buys look pieces");
    }

    @Test
    void aTraderSavesForThePermitAndSkipsWhatHeOnlyLikes() {
        Taste pet = new Taste(Spender.PET, null, 0);
        assertTrue(Set.of(1, 2).contains(next(20_000, Set.of(), 30, 0, 1, pet)), "a bot who does not trade buys the pet first");
        assertEquals(6, next(20_000, Set.of(), 30, 0, 1, pet.saving()), "wanting a permit puts it first");
        assertEquals(-1, next(1799, Set.of(), 30, 0, 1, pet.saving()), "saves up, buys no pet meanwhile");
        assertEquals(1200, BotLook.left(3000, true, CATALOG), "the permit's 1,800 stays back from tickets and coupons");
        assertEquals(3000, BotLook.left(3000, false, CATALOG));
    }

    @Test
    void themedLookStaysInThemeAndGenderAndCashOnlyHoldsASlot() {
        List<Offer> catalog = new java.util.ArrayList<>(CATALOG);
        catalog.add(new Offer(30, 1003050, 900, 2));
        catalog.add(new Offer(31, 1002885, 900, 1));
        catalog.add(new Offer(32, 1002999, 100, 2)); // not in the theme
        catalog.add(new Offer(33, 1072189, 800, 2));
        Taste fashion = new Taste(Spender.FASHION, BotStyle.Theme.CUTE, 1);
        for (long seed = 0; seed < 20; seed++) {
            int sn = BotLook.nextBuy(catalog, id -> 0, WEARS, 9999, Set.of(), 30, 0, seed, fashion);
            assertTrue(sn == 30 || sn == 33, "male: only a themed piece he can wear, got " + sn);
        }
        assertEquals(33, BotLook.nextBuy(catalog, id -> 0, WEARS, 9999, Set.of(1003050, 1002000), 30, 0, 1, fashion), "owned cash hat holds the slot");
        assertEquals(30, BotLook.nextBuy(catalog, id -> 0, WEARS, 9999, Set.of(1002000, 1072000), 30, 0, 1, fashion), "regular hat does not hold the cash slot");
        assertEquals(-1, BotLook.nextBuy(catalog, id -> 0, WEARS, 800, Set.of(), 30, 0, 1, fashion), "saves for the hat (900) first");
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
    void petFollowsToWithinEightyAndSnapsWhenLeashed() {
        assertEquals(new Point(10, 0), BotPet.follow(new Point(10, 0), new Point(80, 0), null, 162), "owner 70 away: stands");
        assertEquals(new Point(92, 0), BotPet.follow(new Point(10, 0), new Point(300, 0), null, 162), "walks 162 px/s for 510 ms: 82 px");
        assertEquals(new Point(11, 0), BotPet.follow(new Point(10, 0), new Point(90, 0), null, 162), "owner 80 away: one px, then 79 stands");
        assertEquals(new Point(600, 0), BotPet.follow(new Point(10, 0), new Point(600, 0), null, 162), "owner 590 away: snaps");
        assertEquals(new Point(10, 300), BotPet.follow(new Point(10, 0), new Point(10, 300), null, 162), "200 above/below: snaps");
        assertEquals(new Point(60, 0), BotPet.follow(new Point(10, 0), new Point(0, 0), new Point(60, 0), 162), "goes for the drop, not the owner");
    }

    private static MapItem meso(int owner, boolean playerDrop, long age, Point at) {
        MapItem m = Mockito.mock(MapItem.class);
        Mockito.when(m.getMeso()).thenReturn(500);
        Mockito.when(m.isPlayerDrop()).thenReturn(playerDrop);
        Mockito.when(m.age()).thenReturn(age);
        Mockito.when(m.canBePickedBy(Mockito.any())).thenReturn(true);
        Mockito.when(m.getOwnerId()).thenReturn(owner);
        Mockito.when(m.getPartyOwnerId()).thenReturn(owner == 1 ? -1 : 5);
        Mockito.when(m.getPosition()).thenReturn(at);
        return m;
    }

    @Test
    void petSkipsPlayerDropsOthersOwnedDropsAndDropsOutsideItsBox() {
        Character chr = Mockito.mock(Character.class);
        Mockito.when(chr.isEquippedMesoMagnet()).thenReturn(true);
        Mockito.when(chr.getId()).thenReturn(1);
        Mockito.when(chr.getPartyId()).thenReturn(-1);
        Mockito.when(chr.getInventory(client.inventory.InventoryType.EQUIPPED)).thenReturn(Mockito.mock(client.inventory.Inventory.class));
        Point pet = new Point(0, 0);
        MapItem ok = meso(1, false, 1000, new Point(99, -128));
        assertEquals(ok, BotPet.nextLoot(chr, pet, List.of(ok), m -> false));
        assertEquals(null, BotPet.nextLoot(chr, pet, List.of(meso(1, true, 1000, new Point(0, 0))), m -> false), "dropped by a player (the owner's own too)");
        assertEquals(null, BotPet.nextLoot(chr, pet, List.of(meso(2, false, 1000, new Point(0, 0))), m -> false), "someone else's");
        assertEquals(null, BotPet.nextLoot(chr, pet, List.of(meso(2, false, 20_000, new Point(0, 0))), m -> false), "someone else's, expired: only Magic Scales");
        assertEquals(null, BotPet.nextLoot(chr, pet, List.of(meso(1, false, 999, new Point(0, 0))), m -> false), "younger than 1000 ms");
        assertEquals(null, BotPet.nextLoot(chr, pet, List.of(meso(1, false, 1000, new Point(100, 0))), m -> false), "box is 100 right, exclusive");
        assertEquals(null, BotPet.nextLoot(chr, pet, List.of(meso(1, false, 1000, new Point(0, 40))), m -> false), "box is 40 below, exclusive");
        assertEquals(null, BotPet.nextLoot(chr, pet, List.of(ok), m -> true), "sent less than 1000 ms ago");
    }

    // v84 Commodity.img OnSale=1: plain 5140000 1,800 NX and Holiday 5140006 3,600 NX; hired merchants (503xxxx) are on sale too
    private static final List<Offer> PERMITS = List.of(new Offer(50100000, 5140000, 1800, 2), new Offer(50100012, 5140006, 3600, 2),
            new Offer(50100009, 5030000, 5900, 2));

    private static int permitSn(int nx, int level, Taste taste, long seed) {
        Offer o = BotLook.choosePermit(PERMITS, nx, level, taste, seed);
        return o == null ? -1 : o.price() <= nx ? o.sn() : -1;
    }

    @Test
    void permitIsAPersonalStoreOneOfTheCatalogNeverAHiredMerchantNeverAboveHisNx() {
        Taste frugal = new Taste(Spender.PET, null, 0), showy = new Taste(Spender.FASHION, BotStyle.Theme.CUTE, 2);
        for (long seed = 0; seed < 200; seed++) {
            for (int nx : new int[]{0, 1799, 1800, 3599, 3600, 6000, 100_000}) {
                for (Taste taste : List.of(frugal, showy)) {
                    Offer o = BotLook.choosePermit(PERMITS, nx, 30, taste, seed);
                    assertTrue(o != null && o.itemId() / 10000 == 514, "personal store only");
                    int sn = permitSn(nx, 30, taste, seed);
                    assertTrue(sn == -1 || (nx >= o.price() && o.sn() == sn), "never above his NX");
                }
            }
        }
        assertEquals(-1, permitSn(1799, 30, showy, 1), "saves up for the plain one");
        assertEquals(-1, permitSn(100_000, 15, showy, 1), "cash store needs level 16");
    }

    @Test
    void frugalKeepsThePlainPermitAndShowyOrRichSometimesTakeTheDecoratedOne() {
        Taste frugal = new Taste(Spender.PET, null, 0), showy = new Taste(Spender.FASHION, BotStyle.Theme.CUTE, 2);
        int plain = 50100000, holiday = 50100012;
        for (long seed = 0; seed < 100; seed++) {
            assertEquals(plain, permitSn(3600, 30, frugal, seed), "frugal with 3,600 NX is not rich enough to splash");
            assertEquals(holiday, permitSn(3600, 30, showy, seed), "showy takes the decorated he can pay");
            assertEquals(plain, permitSn(3599, 30, showy, seed), "decorated beyond his NX stays plain");
        }
        java.util.Set<Integer> rich = new java.util.HashSet<>();
        for (long seed = 0; seed < 100; seed++) {
            rich.add(permitSn(50_000, 30, frugal, seed));
        }
        assertEquals(Set.of(plain, holiday), rich, "a rich frugal bot splashes out about half of the time");
    }

    @Test
    void realCatalogSellsOnlyTheTwoPersonalStorePermits() {
        try (var db = Mockito.mockStatic(tools.DatabaseConnection.class)) {
            db.when(tools.DatabaseConnection::getConnection).thenAnswer(i -> Mockito.mock(java.sql.Connection.class, Mockito.RETURNS_DEEP_STUBS));
            server.CashShop.CashItemFactory.loadAllCashItems();
        }
        java.util.Set<Integer> items = new java.util.HashSet<>();
        for (long seed = 0; seed < 100; seed++) {
            int sn = BotLook.permit(100_000, 30, seed);
            items.add(server.CashShop.CashItemFactory.getItem(sn).getItemId());
        }
        assertEquals(Set.of(5140000, 5140006), items);
    }
}
