package server.bot.shop;

import client.Character;
import client.Job;
import client.inventory.Equip;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.BotClock;
import server.bot.BotSim;
import server.maps.PlayerShopItem;

import java.awt.Point;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

/** owner: a bot also asks what a piece is worth, not only how much harder he hits: what he pays, what he wears or sells, and nothing bought only to be sold again. */
@Tag("sim")
class BotGearMoneySimTest {
    private static final int CAPE = 1102081, SWORD = 1302000, GLOVE = 1082002;
    private final Map<Item, Long> fair = new IdentityHashMap<>();
    private BotSim sim;
    private Character c;
    private MockedStatic<BotPrices> prices;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @BeforeEach
    void open() throws Exception {
        sim = new BotSim(true, 103000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
        c = sim.bot;
        Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
        prices = Mockito.mockStatic(BotPrices.class, Mockito.CALLS_REAL_METHODS);
        prices.when(() -> BotPrices.fair(any())).thenAnswer(i -> fair.getOrDefault(i.<Item>getArgument(0), 100L));
        prices.when(() -> BotPrices.perceived(any(), any())).thenAnswer(i -> fair.getOrDefault(i.<Item>getArgument(1), 100L));
        prices.when(() -> BotPrices.storeCap(any())).thenReturn(Long.MAX_VALUE);
        BotAsk.reset();
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.EQUIPPED}) {
            for (Item it : List.copyOf(c.getInventory(t).list())) {
                if (t == InventoryType.EQUIP || it.getPosition() != -11) {
                    c.getInventory(t).removeSlot(it.getPosition());
                }
            }
        }
    }

    @AfterEach
    void close() throws Exception {
        prices.close();
        sim.close();
    }

    private Equip equip(int id, int str, long worth) {
        Equip e = (Equip) ItemInformationProvider.getInstance().getEquipById(id);
        e.setStr((short) str);
        e.setUpgradeSlots(0);
        e.setLevel((byte) 5);
        fair.put(e, worth);
        return e;
    }

    private void mesos(long n) {
        c.gainMeso((int) (n + BotPlan.reserve(c) - c.getMeso()), false);
        BotPlan.stale(c.getId());
    }

    private void wear(Equip e, int slot) {
        Inventory on = c.getInventory(InventoryType.EQUIPPED);
        if (on.getItem((short) slot) != null) {
            on.removeSlot((short) slot);
        }
        e.setPosition((short) slot);
        on.addItemFromDB(e);
        c.equipChanged();
    }

    private void drop(InventoryType t, Item it) {
        c.getInventory(t).removeSlot(it.getPosition());
        c.equipChanged();
    }

    private Item best(int slot) {
        BotGear.Piece p = BotGear.best(c, BotPlan.mobs(c), Map.of()).get(slot);
        return p == null ? null : p.ref();
    }

    @Test
    void aDearPieceThatDoesLittleIsSoldByAPoorBotAndWornByARichOne() {
        Equip cape = equip(CAPE, 2, 3_300_000);
        wear(cape, -9);
        mesos(300_000);
        BotGear.Shed s = BotGear.shed(c, BotPlan.mobs(c));
        assertNotNull(s, "3.3m on his back, 300k in his purse, a few STR");
        assertSame(cape, s.off());
        drop(InventoryType.EQUIPPED, cape);
        c.getInventory(InventoryType.EQUIP).addItem(cape);
        assertNull(best(-9), "he does not put it back on");
        assertTrue(BotEcon.forSale(c).contains(cape), "it is for sale");
        mesos(20_000_000);
        assertSame(cape, best(-9), "a rich one wears it");
        drop(InventoryType.EQUIP, cape);
        wear(cape, -9);
        assertNull(BotGear.shed(c, BotPlan.mobs(c)));
    }

    /** Through the real move handler, on his own in town: the cape comes off into the bag, the dear sword gives way to the plain one at once. */
    @Test
    void inTownHeTakesItOffAndIsNeverWithoutAWeapon() {
        Equip cape = equip(CAPE, 1, 3_300_000), dear = equip(SWORD, 1, 9_000_000), plain = equip(SWORD, 0, 100);
        wear(cape, -9);
        wear(dear, -11);
        c.getInventory(InventoryType.EQUIP).addItem(plain);
        mesos(200_000);
        Inventory on = c.getInventory(InventoryType.EQUIPPED);
        for (int i = 0; i < 3_000 && (on.getItem((short) -9) != null || on.getItem((short) -11) != plain); i++) {
            BotClock.advance(100);
            sim.self.shopper.tick(c, sim.owner, BotClock.now());
            assertNotNull(on.getItem((short) -11), "bare hands");
        }
        assertNull(on.getItem((short) -9));
        assertSame(plain, on.getItem((short) -11));
        assertTrue(BotEcon.forSale(c).containsAll(List.of(cape, dear)), "both are for sale");
    }

    @Test
    void shortOfPotionMoneyHisStallAsksLess() {
        Equip cape = equip(CAPE, 6, 3_300_000);
        mesos(5_000_000);
        long calm = BotAsk.stall(c, List.of(cape), BotTrade.REAL, new java.util.Random(1)).get(0).price();
        BotAsk.reset();
        c.gainMeso(-c.getMeso(), false);
        BotPlan.stale(c.getId());
        long broke = BotAsk.stall(c, List.of(cape), BotTrade.REAL, new java.util.Random(1)).get(0).price();
        assertTrue(broke >= 0.84 * calm && broke <= 0.89 * calm, broke + " vs " + calm);
    }

    @Test
    void whatNobodyBoughtACheapPieceAndHisOnlyWeaponStayOn() {
        mesos(100_000);
        Item sword = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        assertNotNull(sword);
        fair.put(sword, 9_000_000L);
        assertNull(BotGear.shed(c, BotPlan.mobs(c)), "nothing else to hold");
        fair.put(sword, 100L);
        Equip cape = equip(CAPE, 1, 60_000);
        wear(cape, -9);
        assertNull(BotGear.shed(c, BotPlan.mobs(c)), "not worth a stall");
        fair.put(cape, 3_000_000L);
        assertNotNull(BotGear.shed(c, BotPlan.mobs(c)));
        cape.setFlag((short) constants.inventory.ItemConstants.UNTRADEABLE);
        assertNull(BotGear.shed(c, BotPlan.mobs(c)), "no player may have it");
        cape.setFlag((short) 0);
        for (int i = 0; i < BotAsk.MAX_SESSIONS + 2; i++) {
            BotAsk.plan(c.getId(), List.of(cape), BotTrade.Trader.FAIR, BotTrade.REAL, 110, false, new java.util.Random(i), BotAsk.real(c), BotClock.now());
        }
        assertNull(BotGear.shed(c, BotPlan.mobs(c)), "seven asks and no buyer: he wears it");
    }

    @Test
    void heBuysWhatHeCanSellAgainByWhatHeHasAndWhatItReplaces() {
        Equip cape = equip(CAPE, 6, 3_300_000);
        mesos(4_000_000);
        assertEquals(BotPlan.Kind.SKIP, BotPlan.judge(c, cape, 1, 3_000_000, 0, 0).kind(), "most of his mesos on a few STR");
        long poor = BotPlan.limit(c, cape, 1, 3_000_000, 0, 0).limit();
        wear(equip(CAPE, 4, 3_000_000), -9);
        long trade = BotPlan.limit(c, cape, 1, 3_000_000, 0, 0).limit();
        assertTrue(trade > poor, "his old cape pays part of it: " + trade + " vs " + poor);
        wear(equip(CAPE, 7, 100), -9);
        assertEquals(BotPlan.Why.NO_USE, BotPlan.limit(c, cape, 1, 3_000_000, 0, 0).why(), "no upgrade: worth nothing to him, however dear");
        drop(InventoryType.EQUIPPED, c.getInventory(InventoryType.EQUIPPED).getItem((short) -9));
        mesos(40_000_000);
        assertEquals(BotPlan.Kind.USE, BotPlan.judge(c, cape, 1, 3_000_000, 0, 0).kind(), "a rich one takes it");
        assertEquals(BotPlan.Kind.SKIP, BotPlan.judge(c, cape, 1, 6_000_000, 0, 1).kind(), "never far over its worth");
    }

    /** What he buys to wear he wears, and does not take off again: any purse, any worth, any gain, with and without a piece it replaces. */
    @Test
    void nothingIsBoughtToBeSoldAgain() {
        int bought = 0;
        for (long purse : new long[]{400_000, 1_500_000, 5_000_000, 20_000_000, 90_000_000}) {
            for (long worth : new long[]{200_000, 900_000, 3_300_000, 12_000_000, 40_000_000}) {
                for (int str : new int[]{2, 6, 15, 40}) {
                    for (long old : new long[]{0, 150_000, 2_500_000}) {
                        Inventory on = c.getInventory(InventoryType.EQUIPPED), bag = c.getInventory(InventoryType.EQUIP);
                        for (Inventory inv : List.of(on, bag)) {
                            List.copyOf(inv.list()).stream().filter(it -> it.getPosition() != -11).forEach(it -> inv.removeSlot(it.getPosition()));
                        }
                        Equip was = equip(CAPE, 1, old), cape = equip(CAPE, str, worth);
                        if (old > 0) {
                            wear(was, -9);
                        }
                        c.equipChanged();
                        mesos(purse);
                        BotPlan.Cap cap = BotPlan.limit(c, cape, 1, worth, 0, 0);
                        long price = Math.min(Math.min(cap.limit(), worth), purse);
                        if (price < worth * 7 / 10) {
                            continue; // refused, or a bargain he may well resell
                        }
                        bought++;
                        String at = "purse " + purse + " worth " + worth + " str " + str + " old " + old + " paid " + price;
                        mesos(purse - price);
                        bag.addItem(cape);
                        assertSame(cape, best(-9), "wears it: " + at);
                        drop(InventoryType.EQUIP, cape);
                        if (old > 0) {
                            drop(InventoryType.EQUIPPED, was);
                            bag.addItem(was);
                        }
                        wear(cape, -9);
                        assertNull(BotGear.shed(c, BotPlan.mobs(c)), "keeps it on: " + at);
                    }
                }
            }
        }
        assertTrue(bought > 40, "deals made: " + bought);
    }

    @Test
    void heRemembersACheaperOneElsewhereUntilHeIsTiredOfLooking() {
        mesos(60_000_000);
        Equip here = equip(CAPE, 6, 2_000_000), there = equip(CAPE, 5, 1_500_000);
        assertEquals(BotPlan.Kind.USE, BotPlan.judge(c, here, 1, 2_000_000, 0, 0).kind());
        BotAsk.seen(c, here, 2_000_000);
        assertEquals(BotPlan.Kind.USE, BotPlan.judge(c, here, 1, 2_000_000, 0, 0).kind(), "this very stall is no cheaper one");
        BotAsk.seen(c, there, 300_000);
        assertEquals(BotPlan.Kind.USE, BotPlan.judge(c, here, 1, 2_000_000, 0, 0).kind(), "a one-off bargain is no price");
        BotAsk.seen(c, there, 1_050_000);
        assertEquals(BotPlan.Kind.SKIP, BotPlan.judge(c, here, 1, 2_000_000, 0, 0).kind(), "70% of its worth at the other stall, 100% here");
        assertEquals(1_400_000, BotPlan.limit(c, here, 1, 2_000_000, 0, 0).limit(), 1, "he would pay the same rate here");
        assertEquals(BotPlan.Kind.USE, BotPlan.judge(c, here, 1, 2_000_000, 0, 1).kind(), "tired: he takes it");
    }

    @Test
    void ofTwoCapesOnOneStallHeTakesTheBetterBuyOnly() {
        mesos(60_000_000);
        PlayerShopItem dear = new PlayerShopItem(equip(CAPE, 6, 2_000_000), (short) 1, 2_000_000), cheap = new PlayerShopItem(equip(CAPE, 6, 2_000_000), (short) 1, 1_000_000);
        assertEquals(List.of(cheap), BotPlan.read(c, List.of(dear, cheap), 0, 0).stream().map(BotPlan.Buy::it).toList());
    }

    @Test
    void aFullBagWithoutStorageKeepsItsPrizesUntilTheLastSlot() throws Exception {
        Inventory bag = c.getInventory(InventoryType.EQUIP);
        Equip prize = equip(GLOVE, 1, 3_000_000), less = equip(CAPE, 1, 500_000);
        bag.addItem(prize);
        bag.addItem(less);
        assertSame(less, BotSupply.least(c, InventoryType.EQUIP, java.util.Set.of()), "the least by what players pay");
        var sell = BotShop.class.getDeclaredMethod("sellLeast", Character.class, InventoryType.class, java.util.Set.class);
        sell.setAccessible(true);
        assertFalse((boolean) sell.invoke(sim.self.shopper, c, InventoryType.EQUIP, java.util.Set.of()), "room left: nothing worth a stall goes to the NPC");
        assertTrue(bag.list().contains(prize) && bag.list().contains(less));
    }
}
