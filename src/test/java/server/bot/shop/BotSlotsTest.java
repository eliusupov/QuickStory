package server.bot.shop;

import client.inventory.Equip;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import tools.DatabaseConnection;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The slot business on injected item data: hammered slots in the value, the crafter's hammer rule, clean slate, karma, chaos and white. */
class BotSlotsTest {
    private static final int WORK = 1082002, SEAL = 1022073, HT = 1122000;
    private static final List<BotWorth.Opt> GLOVE_ATT = List.of(
            new BotWorth.Opt(2040803, 500_000, 100, Map.of("PAD", 1)),
            new BotWorth.Opt(2040804, 1_000_000, 60, Map.of("PAD", 2)));
    private long hammer = 40_000;

    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
    }

    @BeforeEach
    void inject() {
        BotWorth.data = new BotWorth.Data() {
            public long npcSell(int id) {
                return id == WORK ? 2_000 : 100;
            }

            public long shopPrice(int id) {
                return id == WORK ? 100_000 : -1;
            }

            public BotWorth.Sub substitute(int id) {
                return null;
            }

            public long farm(int id) {
                return id == SEAL ? 3_000_000 : -1;
            }

            public Map<String, Integer> base(int id) {
                return id == WORK ? Map.of("tuc", 5, "reqLevel", 10) : id == SEAL ? Map.of("tuc", 3) : Map.of();
            }

            public List<BotWorth.Opt> scrolls(int id) {
                return id == WORK ? GLOVE_ATT : List.of();
            }

            public long ledger(int id) {
                return -1;
            }

            public double confidence(int id) {
                return 0;
            }

            public long hammer() {
                return hammer;
            }
        };
    }

    @AfterEach
    void restore() {
        BotWorth.data = BotWorth.REAL;
    }

    private static Equip glove(int slotsLeft, int landed, int vicious) {
        Equip e = new Equip(WORK, (short) 0);
        e.setUpgradeSlots(slotsLeft);
        e.setLevel((byte) landed);
        e.setWatk((short) (2 * landed));
        e.setVicious((short) vicious);
        return e;
    }

    @Test
    void aHammeredSlotIsWorthWhatTheHammerCostAndIsNeverCountedAgainOnceUsed() {
        long plain = BotWorth.instance(glove(5, 0, 0));
        assertEquals(plain + hammer, BotWorth.instance(glove(6, 0, 1)), 1, "one hammer in, slot unused: the item is worth the hammer more");
        assertEquals(plain + 2 * hammer, BotWorth.instance(glove(7, 0, 2)), 1, "two hammers");
        assertEquals(BotWorth.instance(glove(4, 1, 0)) + hammer, BotWorth.instance(glove(5, 1, 1)), 1, "one scroll landed on a base slot: the unused hammered slot still adds just the hammer");
        hammer = -1;
        assertTrue(BotWorth.instance(glove(6, 0, 1)) > plain, "no hammer price known: the slot is still worth a slot");
    }

    @Test
    void theHorntailNecklaceIsNeverHammeredAndTwoIsTheCap() {
        assertFalse(BotSlots.hammerable(new Equip(HT, (short) 0)));
        assertTrue(BotSlots.hammerable(glove(5, 0, 1)));
        assertFalse(BotSlots.hammerable(glove(7, 0, 2)));
    }

    @Test
    void theCrafterHammersOnlyWhenTheExpectedSalePaysTheHammer() {
        BotScrolls.Scroll s60 = new BotScrolls.Scroll(2040804, 60, 0, false, new BotGear.Stats(0, 0, 0, 0, 2, 0, 0, 0, 0, 0));
        Equip clean = new Equip(WORK, (short) 0);
        clean.setUpgradeSlots(5);
        BotCraft.Plan free = BotCraft.evaluate(clean, s60, 300_000, 100_000, Long.MAX_VALUE / 4, 2, 0);
        BotCraft.Plan dear = BotCraft.evaluate(clean, s60, 300_000, 100_000, Long.MAX_VALUE / 4, 2, 50_000_000);
        assertNotNull(free);
        assertTrue(free.hammers() > 0, "a free hammer adds slots to a project that pays");
        assertTrue(dear == null || dear.hammers() == 0, "a hammer dearer than the slot never goes in");
    }

    @Test
    void aCleanSlatePaysOnlyWhenTheRestoredSlotBeatsTheSlateAndTheCurse() {
        Equip failed = glove(0, 3, 0);
        double cheap = BotSlots.slateEv(failed, new BotSlots.Slate(2049003, 20, 0), 1_000);
        double cursing = BotSlots.slateEv(failed, new BotSlots.Slate(2049003, 20, 50), 1_000);
        double dear = BotSlots.slateEv(failed, new BotSlots.Slate(2049003, 20, 0), 10_000_000);
        
        assertTrue(BotSlots.pays(cheap));
        assertFalse(BotSlots.pays(cursing), "a failure that destroys the item costs more than the slot gains");
        assertFalse(BotSlots.pays(dear));
        assertEquals(Double.NEGATIVE_INFINITY, BotSlots.slateEv(glove(0, 5, 0), new BotSlots.Slate(2049003, 20, 0), 1), "no failed slot: the server refuses");
    }

    @Test
    void karmaIsUsedOnlyOnAnUntradeableKarmaAbleItemWorthSelling() {
        Equip seal = new Equip(SEAL, (short) 0);
        seal.setUpgradeSlots(3);
        assertTrue(seal.isUntradeable());
        assertTrue(BotSlots.karmaPays(seal, 5_000));
        assertFalse(BotSlots.karmaPays(seal, 100_000_000L), "worth less than the scissors cost");
        assertFalse(BotSlots.karmaPays(seal, -1), "no price for the scissors");
        assertFalse(BotSlots.karmaPays(glove(5, 0, 0), 1), "a tradeable item needs none");
    }

    @Test
    void whiteAndChaosFollowTheirExpectedValue() {
        Equip e = glove(1, 4, 0);
        e.setWatk((short) 8);
        double plain = BotSlots.chaosEv(e, 60, 5, 1_000_000, 2_500_000, false);
        double white = BotSlots.chaosEv(e, 60, 5, 1_000_000, 2_500_000, true);
        double slot = BotWorth.instance(e) - BotWorth.instance(glove(0, 4, 0));
        assertEquals(0.4 * slot - 2_500_000, white - plain, 2, "white keeps the failed slot and costs its price");
        assertFalse(BotSlots.whiteWorth(e, 60, 2_500_000), "a slot worth less than the white scroll never uses one");
        assertTrue(BotSlots.whiteWorth(e, 60, 1));
        assertFalse(BotSlots.pays(plain), "a 1m chaos on a cheap glove loses");
        BotScrolled.Typical none = new BotScrolled.Typical(null, 0);
        assertNull(BotCraft.next(e, none, Map.of(2049100, 1_000_000L, 2340000, 2_500_000L)), "no scroll and a chaos that loses: nothing is used");
    }
}
