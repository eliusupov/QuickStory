package server.bot.shop;

import client.Character;
import client.Job;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.fight.BotRanged;

import java.awt.Point;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cygnus, Aran and Evan in the economy: each buys, wears, scrolls and values what its class uses, through the same code as an Explorer.
 * Real Item.wz; the sims give a real character whose job and gear are set directly (the bots of these classes advance elsewhere).
 */
class BotEconomyNewClassesTest {
    private static final BotGear.Mob MOB = new BotGear.Mob(70, 20, 20, 0, 100, 100, 100);
    private static final int WATK_SCROLL = 2044000, MATK_SCROLL = 2043700;

    private static BotGear.Stats att(int watk, int matk) {
        return new BotGear.Stats(0, 0, 0, 0, watk, matk, 0, 0, 0, 0);
    }

    private static BotGear.Me me(int job, int weaponId) {
        return new BotGear.Me(job, 70, 0, weaponId, 0, 10, new BotGear.Stats(200, 200, 200, 200, 60, 60, 0, 0, 0, 0), List.of(MOB));
    }

    /** The scrolls his plan puts on a 7-slot weapon when a pure attack and a pure magic attack scroll cost the same. */
    private static List<Integer> scrollsFor(BotGear.Me me, int weaponId) {
        BotGear.Piece weapon = new BotGear.Piece(weaponId, -11, att(40, 40), 7, 0, 1_000_000, 0, false, null);
        Map<Integer, BotScrolls.Scroll> info = Map.of(
                WATK_SCROLL, new BotScrolls.Scroll(WATK_SCROLL, 100, 0, false, att(2, 0)),
                MATK_SCROLL, new BotScrolls.Scroll(MATK_SCROLL, 100, 0, false, att(0, 2)));
        var mk = new BotScrolls.Market(Map.of(), Map.of(WATK_SCROLL, 100_000L, MATK_SCROLL, 100_000L), 500_000_000L, 5, info::get, (sc, eq) -> true);
        return BotScrolls.plan(me, List.of(weapon), mk, BotGear.Dials.BOLD).stream().map(BotScrolls.Step::scroll).distinct().toList();
    }

    private static final Map<String, Integer> BEST = new java.util.HashMap<>();

    /** The weapon ids of a type, from the files Character.wz carries. */
    private static List<Integer> weaponIds(int type) {
        try (var files = java.nio.file.Files.list(java.nio.file.Path.of("wz/Character.wz/Weapon"))) {
            return files.map(p -> p.getFileName().toString()).filter(n -> n.startsWith("0" + type)).map(n -> Integer.parseInt(n.substring(0, n.indexOf('.')))).sorted().toList();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The strongest shop-grade weapon of this type that job bit `bit` (0 = any class) may wield at this level: attack, or magic for a mage. */
    private static int bestWeapon(int type, int bit, int level, boolean magic) {
        return BEST.computeIfAbsent(type + "/" + bit + "/" + level + "/" + magic, k -> {
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            int best = 0, bestAtt = -1;
            for (int id : weaponIds(type)) {
                Map<String, Integer> st = ii.getEquipStats(id);
                if (st == null || st.get("cash") != 0 || st.get("reqLevel") > level || st.get("reqPOP") > 0 || st.get("reqJob") < 0 || bit != 0 && bit != 0 && st.get("reqJob") != 0 && (st.get("reqJob") & bit) == 0
                        || st.get("reqSTR") > 250 || st.get("reqDEX") > 250 || st.get("reqINT") > 250 || st.get("reqLUK") > 250) {
                    continue;
                }
                int a = st.getOrDefault(magic ? "MAD" : "PAD", 0);
                if (a > bestAtt) {
                    bestAtt = a;
                    best = id;
                }
            }
            assertTrue(best != 0, "no weapon of type " + type + " for bit " + bit);
            return best;
        });
    }

    /** The weakest early weapon of this type the class may wield. */
    private static int lowest(int type, int bit) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (int id : weaponIds(type)) {
            Map<String, Integer> st = ii.getEquipStats(id);
            if (st != null && st.get("cash") == 0 && st.get("reqLevel") <= 10 && st.get("reqJob") != 0 && (st.get("reqJob") & bit) != 0 && st.get("reqSTR") <= 60
                    && st.get("reqDEX") <= 60 && st.get("reqINT") <= 60 && st.get("reqLUK") <= 60) {
                return id;
            }
        }
        throw new AssertionError("no starter of type " + type);
    }

    /** What the gear chooser asks: the job bit, the stats and the weapon types of his branch (the Character overload skips the types). */
    private static boolean canWear(Character c, int itemId) {
        return BotGear.canWear(BotGear.me(c, List.of()), BotGear.Req.of(itemId), itemId);
    }

    private static void wear(Character c, int itemId) {
        c.getInventory(InventoryType.EQUIPPED).removeSlot((short) -11);
        Item w = ItemInformationProvider.getInstance().getEquipById(itemId);
        w.setPosition((short) -11);
        c.getInventory(InventoryType.EQUIPPED).addItemFromDB(w);
    }

    private static Character become(BotSim s, Job job, int weaponId) throws Exception {
        Character c = s.bot;
        c.setJob(job);
        c.setLevel(120);
        for (String stat : new String[]{"str", "dex", "int_", "luk"}) {
            BotSim.setField(c, stat, 300);
        }
        wear(c, weaponId);
        c.gainMeso(100_000_000, false);
        c.equipChanged();
        return c;
    }

    private static void giveUse(Character c, int itemId, int qty) {
        c.getInventory(InventoryType.USE).addItem(new Item(itemId, (short) 0, (short) qty));
    }

    /** Wears what it may, refuses what only another class uses even when the job bit would let it. */
    private static void wearsOnlyItsOwn(Character c, int own, int... foreignTypes) {
        int bit = server.bot.JobFamily.reqBit(c.getJob().getId());
        int ownId = bestWeapon(own, bit, 120, c.getJob().getId() % 1000 / 100 == 2);
        assertTrue(canWear(c, ownId), c.getJob() + " takes a " + own + " weapon " + ownId + " " + BotGear.Req.of(ownId) + " " + BotGear.me(c, List.of()).total() + " line " + BotGear.me(c, List.of()).line());
        for (int t : foreignTypes) {
            assertFalse(canWear(c, bestWeapon(t, 0, 120, false)), c.getJob() + " refuses a " + t + " weapon");
        }
    }

    /** From a shop that sells his best and a foreign weapon, he picks his own type. */
    private static void upgradesToHisOwnType(Character c, int ownType, int foreignType, boolean magic) {
        int bit = server.bot.JobFamily.reqBit(c.getJob().getId());
        int own = bestWeapon(ownType, bit, 120, magic), foreign = bestWeapon(foreignType, 0, 120, magic);
        wear(c, lowest(ownType, bit));
        c.equipChanged();
        BotGear.Piece weapon = BotGear.best(c, BotGear.atLevel(c.getLevel()), Map.of(own, 500_000L, foreign, 500_000L)).get(-11);
        assertTrue(weapon != null && weapon.id() == own, c.getJob() + " should upgrade to " + own + " but picked " + (weapon == null ? "nothing" : weapon.id()));
    }

    // ---- pure: the numbers every family's economy reads ----

    @Test
    void potionsAndRestocksFollowTheExplorerBranch() {
        for (int job : new int[]{1111, 2111, 2112}) {
            assertEquals(400, server.bot.shop.BotPotion.hpLine(job, 1000, 0), job + " drinks at 40% like a warrior");
            assertEquals(0.7, BotShopData.hpShare(job), job + " spends 70% on HP");
        }
        for (int job : new int[]{1211, 2214, 2218}) {
            assertEquals(550, server.bot.shop.BotPotion.hpLine(job, 1000, 0));
            assertEquals(0.3, BotShopData.hpShare(job), job + " lives on MP");
        }
        for (int job : new int[]{1311, 1411, 1511}) {
            assertEquals(550, server.bot.shop.BotPotion.hpLine(job, 1000, 0));
            assertEquals(0.5, BotShopData.hpShare(job));
        }
        assertEquals(BotRanged.Spacing.of(311).restockAtAmmo(), BotRanged.Spacing.of(1311).restockAtAmmo(), "Wind Archers restock arrows like Bowmasters");
        assertEquals(BotRanged.Spacing.of(411).restockAtAmmo(), BotRanged.Spacing.of(1411).restockAtAmmo(), "Night Walkers restock stars like Hermits");
        assertTrue(BotRanged.Spacing.of(1311).restockAtAmmo() > 0 && BotRanged.Spacing.of(1411).restockAtAmmo() > 0, "not only when out");
    }

    @Test
    void theMainStatPicksTheScrollAndNoClassBuysAnother() {
        int dwSword = 1302000, bwWand = 1372000, evanStaff = 1382000, aranPolearm = 1442000;
        assertEquals(List.of(WATK_SCROLL), scrollsFor(me(1111, dwSword), dwSword), "Dawn Warrior: attack");
        assertEquals(List.of(MATK_SCROLL), scrollsFor(me(1211, bwWand), bwWand), "Blaze Wizard: magic attack");
        assertEquals(List.of(WATK_SCROLL), scrollsFor(me(2111, aranPolearm), aranPolearm), "Aran: attack");
        assertEquals(List.of(MATK_SCROLL), scrollsFor(me(2214, evanStaff), evanStaff), "Evan: magic attack");
        assertEquals(List.of(MATK_SCROLL), scrollsFor(me(2218, bwWand), bwWand), "Evan 10: magic attack");
    }

    @Test
    @Tag("sim")
    void everyCygnusLineBuysWearsAndAmmosItsOwnKind() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0))) {
            Mockito.when(net.server.Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);

            Character c = become(s, Job.WINDARCHER3, 1452002);
            assertEquals(2060, BotSupply.ammoGroup(c), "a Wind Archer's ammo is arrows");
            giveUse(c, 2060000, 100);
            giveUse(c, 2061000, 5000);
            assertTrue(BotShop.lowAmmo(c), "100 arrows is low");
            assertTrue(BotShop.lowOnSupplies(c));
            Mockito.when(shop.getItems()).thenReturn(List.of(new ShopItem((short) 1, 2060000, 1, 0), new ShopItem((short) 1, 2061000, 1, 0), new ShopItem((short) 1, 2070000, 500, 0)));
            var wants = BotShop.ammo(c, shop);
            assertTrue(wants.stream().anyMatch(w -> w.itemId() == 2060000 && w.qty() > 0), "he restocks arrows: " + wants);
            assertTrue(wants.stream().noneMatch(w -> w.itemId() / 1000 != 2060), "no bolts or stars: " + wants);
            wearsOnlyItsOwn(c, 145, 146, 130);
            upgradesToHisOwnType(c, 145, 146, false);
            assertEquals(BotValue.Fate.USE, BotValue.fate(c, c.getInventory(InventoryType.USE).findById(2060000)), "arrows are his supplies");

            c = become(s, Job.NIGHTWALKER3, 1472000);
            assertEquals(2070, BotSupply.ammoGroup(c), "a Night Walker's ammo is stars");
            giveUse(c, 2070000, 300);
            assertTrue(BotShop.lowAmmo(c), "300 stars is low");
            Mockito.when(shop.getItems()).thenReturn(List.of(new ShopItem((short) 1, 2070000, 500, 0), new ShopItem((short) 1, 2060000, 1, 0)));
            wants = BotShop.ammo(c, shop);
            assertTrue(wants.stream().anyMatch(w -> w.itemId() == 2070000), "he restocks stars: " + wants);
            assertTrue(wants.stream().noneMatch(w -> w.itemId() == 2060000), "not arrows");
            wearsOnlyItsOwn(c, 147, 133, 145);
            upgradesToHisOwnType(c, 147, 133, false);

            c = become(s, Job.DAWNWARRIOR3, 1302000);
            assertEquals(0, BotSupply.ammoGroup(c), "a sword needs no ammo");
            assertFalse(BotShop.lowAmmo(c));
            wearsOnlyItsOwn(c, 130, 131, 143, 144, 132);
            upgradesToHisOwnType(c, 130, 131, false);

            c = become(s, Job.BLAZEWIZARD3, 1372000);
            wearsOnlyItsOwn(c, 137, 145, 132);
            upgradesToHisOwnType(c, 137, 145, true);

            c = become(s, Job.THUNDERBREAKER3, 1482000);
            assertEquals(0, BotSupply.ammoGroup(c), "a knuckle needs no ammo");
            wearsOnlyItsOwn(c, 148, 149, 147);
            upgradesToHisOwnType(c, 148, 149, false);
        }
    }

    @Test
    @Tag("sim")
    void aWindArcherWalksAShopRunAndComesBackWithPotionsAndArrowsOnItsMesos() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0))) {
            Mockito.when(net.server.Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Shop shop = ShopFactory.getInstance().getShopForNPC(1);
            Character c = become(s, Job.WINDARCHER3, 1452002);
            c.gainMeso(-c.getMeso() + 50_000, false);
            giveUse(c, 2060000, 50);
            long before = c.getMeso();
            BotShop shopper = s.self.shopper;
            assertTrue(shopper.start(c, s.owner, BotClock.now(), shop, new Point(0, 0), false));
            shopper.arrived(BotClock.now());
            for (int i = 0; i < 600 && shopper.running(); i++) {
                BotClock.advance(100);
                shopper.tick(c, s.owner, BotClock.now());
            }
            assertTrue(c.getMeso() < before, "he spent mesos");
            assertTrue(c.getInventory(InventoryType.USE).list().stream().anyMatch(it -> it.getItemId() / 1000 == 2000), "he bought HP potions");
        }
    }

    // ---- Aran ----

    @Test
    @Tag("sim")
    void anAranWearsOnlyPolearmsAndScrollsAndValuesThemAsAWarrior() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0))) {
            Mockito.when(net.server.Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Character c = become(s, Job.ARAN3, 1442000);
            assertEquals(0, BotSupply.ammoGroup(c));
            assertFalse(BotShop.lowAmmo(c));
            wearsOnlyItsOwn(c, 144, 130, 131, 140, 143, 145);
            upgradesToHisOwnType(c, 144, 143, false);
            int polearm = bestWeapon(144, 1, 120, false);
            Equip rolled = (Equip) ItemInformationProvider.getInstance().getEquipById(polearm);
            Equip plain = (Equip) rolled.copy();
            rolled.setWatk((short) (rolled.getWatk() + 4));
            assertTrue(BotValue.rollQuality(rolled, c.getJob().getId()) > BotValue.rollQuality(plain, c.getJob().getId()), "a polearm rolled above its base is worth more to him");
            Item mage = ItemInformationProvider.getInstance().getEquipById(bestWeapon(137, 2, 120, true));
            assertNotEquals(BotValue.Fate.USE, BotValue.fate(c, mage), "a mage's wand is not his");
        }
    }

    // ---- Evan ----

    @Test
    @Tag("sim")
    void anEvanWearsWandsAndStaffsScrollsMagicAndValuesMagicRolls() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0))) {
            Mockito.when(net.server.Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Character c = become(s, Job.EVAN6, 1372000);
            assertEquals(0, BotSupply.ammoGroup(c));
            assertFalse(BotShop.lowAmmo(c));
            wearsOnlyItsOwn(c, 137, 144, 145, 130);
            wearsOnlyItsOwn(c, 138, 146);
            upgradesToHisOwnType(c, 138, 144, true);
            int staff = bestWeapon(138, 2, 120, true);
            Equip rolled = (Equip) ItemInformationProvider.getInstance().getEquipById(staff);
            Equip plain = (Equip) rolled.copy();
            rolled.setMatk((short) (rolled.getMatk() + 4));
            assertTrue(BotValue.rollQuality(rolled, c.getJob().getId()) > BotValue.rollQuality(plain, c.getJob().getId()), "a staff rolled above its base magic is worth more to him");
            Equip fighterSword = (Equip) ItemInformationProvider.getInstance().getEquipById(bestWeapon(130, 1, 120, false));
            assertNotEquals(BotValue.Fate.USE, BotValue.fate(c, fighterSword), "a sword is not his");
        }
    }

    @Test
    @Tag("sim")
    void anEvanBuysAndWearsDragonEquipsForHisLevelAndNoOtherClassDoes() throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0))) {
            Mockito.when(net.server.Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Character c = become(s, Job.EVAN6, 1372000);
            c.setLevel(55);
            c.equipChanged();
            int[] mask = {1942000, 1942001, 1942002};
            assertEquals(-1000, BotGear.slotOf(1942000));
            assertEquals(-1001, BotGear.slotOf(1952001));
            assertEquals(-1002, BotGear.slotOf(1962002));
            assertEquals(-1003, BotGear.slotOf(1972000));
            Map<Integer, BotGear.Piece> pick = BotGear.best(c, BotGear.atLevel(55), Map.of(mask[1], 1_000L, mask[2], 1_000L));
            assertTrue(pick.containsKey(-1000), "pick " + pick);
            assertEquals(1942001, pick.get(-1000).id(), "level 55: the level 50 mask, never the level 120 one");
            assertTrue(canWear(c, 1942001) && !canWear(c, 1942002));
            for (Job other : new Job[]{Job.MAGICIAN, Job.FP_MAGE, Job.BLAZEWIZARD3, Job.ARAN3, Job.FIGHTER}) {
                c.setJob(other);
                c.setLevel(120);
                c.equipChanged();
                assertFalse(canWear(c, 1942002), other + " has no dragon");
                assertTrue(BotGear.best(c, BotGear.atLevel(120), Map.of(1942002, 60_000L)).isEmpty(), other + " buys no dragon equip");
            }
            c.setJob(Job.EVAN6);
            c.setLevel(55);
            c.equipChanged();
            for (int sc = 2040000; sc < 2050000; sc++) {
                assertFalse(ItemInformationProvider.getInstance().getName(sc) != null && net.server.channel.handlers.ScrollHandler.canScroll(sc, 1942000), "v84 has no dragon scroll, yet " + sc + " fits");
            }
            Item spare = ItemInformationProvider.getInstance().getEquipById(1942000);
            assertEquals(BotValue.Fate.KEEP, BotValue.fate(c, spare), "a spare mask no stall lists goes to the market, not an NPC");
        }
    }
}
