package server.bot;

import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.life.BotSolo;
import server.bot.life.BotTravelMap;
import server.bot.shop.BotShop;
import server.bot.shop.BotShopData;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A level-5 beginner of the live roster (208 mesos, 65 red potions, no MP potion) standing in a town's potion shop: a blue potion costs 200, the visit spends only 40% of his mesos, so it buys nothing; he must not stay for it. */
@Tag("sim")
class BotBeginnerShopHoldSimTest {
    private static final int[] SHOPS = {100000102, 200000002, 910000000}; // Henesys store, Orbis pharmacy, Free Market (the live roster's stuck ones)

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aBeginnerWhoseMesosBuyNoMpPotionTrainsInsteadOfStayingInTheShop() throws Exception {
        for (int shop : SHOPS) {
            beginnerLeaves(shop, 208);
        }
    }

    /** The live probe: 250-2000 mesos, 50-100 red potions, MP stack under 20; a beginner's only MP cost is Three Snails (3 MP), so he buys no MP potions and trains. */
    @Test
    void aBeginnerWithMesosForMpPotionsStillTrainsInsteadOfRestockingThemInTheShop() throws Exception {
        beginnerLeaves(100000102, 1000);
    }

    private static void beginnerLeaves(int shop, int mesos) throws Exception {
        BotShopData.SHOPS.clear();
        try (BotSim s = new BotSim(true, shop, new Point(0, 0), new Point(0, 0), Job.BEGINNER, 5)) {
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            use.addItem(new Item(2000000, (short) 0, (short) 65));
            use.addItem(new Item(2010003, (short) 0, (short) 4));
            s.bot.gainMeso(mesos - s.bot.getMeso(), false);
            s.self.lead(null);
            s.self.solo.off = false;
            assertFalse(BotShop.lowOnSupplies(s.bot), mesos + " mesos: nothing a beginner needs to run for");
            long t0 = BotClock.now();
            while (BotClock.now() - t0 < 120_000 && s.bot.getMapId() == shop) {
                s.run(1000, () -> false);
                BotSolo.awaitChoices();
            }
            assertTrue(s.bot.getMapId() != shop, "still in " + shop + ", mode " + s.self.mode());
            s.live(7);
            java.util.Set<Integer> stocked = new java.util.HashSet<>();
            long exp0 = s.bot.getExp();
            int lvl0 = s.bot.getLevel();
            BotSolo solo = s.self.solo;
            assertTrue(s.run(900_000, () -> {
                try {
                    BotSolo.awaitChoices(); // his map choice is made off-thread: on a busy machine sim time must not outrun it
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                int m = s.bot.getMapId();
                if (m == solo.map() && stocked.add(m)) { // he arrived on his training map: its mobs spawn around him
                    int mob = BotTravelMap.node(m).mobs().iterator().next();
                    for (int i = 0; i < 6; i++) {
                        Point at = new Point(s.bot.getPosition().x + (i - 3) * 20, s.bot.getPosition().y - 5);
                        if (s.bot.getMap().getFootholds().findBelow(new Point(at.x, at.y - 1)) != null) { // he may arrive near a ledge's end: no ground under some of the spots
                            s.bot.getMap().spawnMonsterOnGroundBelow(server.life.LifeFactory.getMonster(mob), at);
                        }
                    }
                    s.bot.getMap().getAllMonsters().forEach(s.live::add);
                }
                return s.bot.getLevel() > lvl0 || s.bot.getExp() > exp0;
            }), "no exp: map " + s.bot.getMapId() + ", choice " + solo.map() + ", mode " + s.self.mode() + " at " + s.bot.getPosition() + " notes " + s.self.notes());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
        BotShopData.SHOPS.clear();
    }
}
