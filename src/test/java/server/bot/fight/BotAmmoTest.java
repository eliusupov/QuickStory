package server.bot.fight;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotAmmoTest {
    private static final int BOW = 1452000, XBOW = 1462000, CLAW = 1472000, GUN = 1492000, MITTEN = 1472063;
    private static final int ARROW = 2060000, BOLT = 2061000, STAR = 2070000, HWABI = 2070007, ILBI = 2070016, FURY = 2070018, BULLET = 2330000, BULLET_L30 = 2330001, CAPSULE = 2331000;

    @Test
    void whichProjectileFitsWhichWeaponAndLevel() {
        assertTrue(BotAmmo.fits(BOW, ARROW, 10));
        assertFalse(BotAmmo.fits(BOW, BOLT, 10));
        assertTrue(BotAmmo.fits(XBOW, BOLT, 10));
        assertFalse(BotAmmo.fits(XBOW, ARROW, 10));
        assertTrue(BotAmmo.fits(MITTEN, ARROW, 10) && BotAmmo.fits(MITTEN, BOLT, 10));
        assertFalse(BotAmmo.fits(MITTEN, STAR, 99), "the Mitten shoots arrows, not stars");
        assertTrue(BotAmmo.fits(CLAW, STAR, 10));
        assertFalse(BotAmmo.fits(CLAW, ARROW, 99));
        assertFalse(BotAmmo.fits(CLAW, BULLET, 99));
    }

    @Test
    void levelGates() {
        assertFalse(BotAmmo.fits(CLAW, HWABI, 69));
        assertTrue(BotAmmo.fits(CLAW, HWABI, 70));
        assertFalse(BotAmmo.fits(CLAW, FURY, 69));
        assertTrue(BotAmmo.fits(CLAW, FURY, 70));
        assertFalse(BotAmmo.fits(CLAW, ILBI, 49));
        assertTrue(BotAmmo.fits(CLAW, ILBI, 50));
        assertFalse(BotAmmo.fits(GUN, BULLET, 9), "bullet 0: level > 9");
        assertTrue(BotAmmo.fits(GUN, BULLET, 10));
        assertFalse(BotAmmo.fits(GUN, BULLET_L30, 29));
        assertTrue(BotAmmo.fits(GUN, BULLET_L30, 30));
        assertFalse(BotAmmo.fits(GUN, CAPSULE, 69));
        assertTrue(BotAmmo.fits(GUN, CAPSULE, 70));
    }

    @Test
    void theServerTakesTheFirstSlotWithEnoughQuantity() {
        List<BotAmmo.Stack> bag = List.of(new BotAmmo.Stack((short) 1, BOLT, 500), new BotAmmo.Stack((short) 2, ARROW, 1), new BotAmmo.Stack((short) 5, ARROW, 900));
        assertEquals(2, BotAmmo.stack(BOW, 30, bag, 1).slot());
        assertEquals(5, BotAmmo.stack(BOW, 30, bag, 2).slot(), "Shadow Partner doubles a skill's two bullets to four: the 1-arrow stack no longer qualifies");
        assertNull(BotAmmo.stack(BOW, 30, bag, 901));
        assertEquals(1, BotAmmo.stack(XBOW, 30, bag, 1).slot());
        assertEquals(901, BotAmmo.count(BOW, 30, bag));
        assertEquals(2, BotAmmo.counted(BOW, bag).slot());
    }

    @Test
    void carryAndRestockThresholds() {
        assertEquals(2000, BotAmmo.carry(800, 2000));
        assertEquals(800, BotAmmo.carry(600, 800));
        assertEquals(1600, BotAmmo.carry(800, 800));
        assertTrue(BotAmmo.low(800, 800));
        assertFalse(BotAmmo.low(801, 800));
        assertTrue(BotAmmo.low(0, 0));
        assertEquals(250, BotAmmo.shots(500, 2));
    }

    private static final IntFunction<BotAmmo.Info> INFO = id -> switch (id) {
        case ARROW, BOLT -> new BotAmmo.Info(0, 0, 2000, 1);
        case STAR -> new BotAmmo.Info(15, 0, 800, 1);
        case HWABI -> new BotAmmo.Info(30, 70, 800, 3);
        case BULLET -> new BotAmmo.Info(10, 0, 800, 1);
        default -> new BotAmmo.Info(0, 0, 1, 1);
    };

    @Test
    void shopRunBuysArrowsByThePieceUpToTheCarryTarget() {
        List<BotAmmo.Row> rows = List.of(new BotAmmo.Row(0, BOLT, 1), new BotAmmo.Row(1, ARROW, 1), new BotAmmo.Row(2, STAR, 500));
        List<BotAmmo.Step> plan = BotAmmo.plan(BOW, 31, 5000, 800, List.of(new BotAmmo.Stack((short) 1, ARROW, 100)), rows, INFO);
        assertEquals(1, plan.size());
        assertEquals(BotAmmo.Act.BUY, plan.get(0).act());
        assertEquals(ARROW, plan.get(0).itemId());
        assertEquals(1, plan.get(0).index());
        assertEquals(1900, plan.get(0).qty());
        assertEquals(1900, plan.get(0).cost());
        assertEquals(500, BotAmmo.plan(BOW, 31, 500, 800, List.of(), rows, INFO).get(0).qty(), "poor: as many as the mesos pay");
    }

    @Test
    void aFreshClawBuysFourSetsOfStarsAndAPoorOneWhatHeCanPay() {
        List<BotAmmo.Row> rows = List.of(new BotAmmo.Row(0, STAR, 500));
        assertEquals(4, BotAmmo.plan(CLAW, 31, 5000, 600, List.of(), rows, INFO).stream().filter(st -> st.act() == BotAmmo.Act.BUY).count());
        assertEquals(1, BotAmmo.plan(CLAW, 31, 700, 600, List.of(), rows, INFO).size());
    }

    @Test
    void shopRunRechargesStarsAndSkipsWhatTheLevelForbids() {
        List<BotAmmo.Row> rows = List.of(new BotAmmo.Row(0, STAR, 500), new BotAmmo.Row(1, HWABI, 900));
        List<BotAmmo.Step> plan = BotAmmo.plan(CLAW, 31, 5000, 600, List.of(new BotAmmo.Stack((short) 3, STAR, 100)), rows, INFO);
        assertEquals(4, plan.size());
        assertEquals(BotAmmo.Act.RECHARGE, plan.get(0).act());
        assertEquals(3, plan.get(0).slot());
        assertEquals(700, plan.get(0).cost());
        assertEquals(BotAmmo.Act.BUY, plan.get(1).act());
        assertEquals(3, BotAmmo.plan(CLAW, 31, 5000, 600, List.of(new BotAmmo.Stack((short) 3, STAR, 800)), rows, INFO).size(), "full stack: three more sets of four");
        List<BotAmmo.Step> fresh = BotAmmo.plan(CLAW, 31, 5000, 600, List.of(), rows, INFO);
        assertEquals(STAR, fresh.get(0).itemId(), "Hwabi needs level 70");
        assertEquals(BotAmmo.Act.BUY, fresh.get(0).act());
        assertEquals(800, fresh.get(0).qty());
        assertEquals(HWABI, BotAmmo.plan(CLAW, 75, 5000, 600, List.of(), rows, INFO).get(0).itemId(), "level 70: the stronger star per meso (30 x 800 / 900)");
    }

    private static final IntFunction<BotAmmo.Info> STARS = id -> new BotAmmo.Info(id == STAR ? 15 : id == ILBI ? 25 : 30, id == HWABI ? 70 : id == ILBI ? 50 : 0, 1000, 1);
    private static final List<BotAmmo.Cand> MARKET = List.of(new BotAmmo.Cand(STAR, 15, 500), new BotAmmo.Cand(ILBI, 25, 2_300_000), new BotAmmo.Cand(HWABI, 30, 66_000_000));

    @Test
    void starTargetMovesWithMoneyInsideAndBelowTheBand() {
        BotAmmo.Aim poor = BotAmmo.aim(3000, 600, MARKET, STARS);
        BotAmmo.Aim mid = BotAmmo.aim(10_000, 600, MARKET, STARS);
        BotAmmo.Aim comfy = BotAmmo.aim(5_000_000, 600, MARKET, STARS);
        BotAmmo.Aim rich = BotAmmo.aim(60_000_000, 600, MARKET, STARS);
        BotAmmo.Aim richest = BotAmmo.aim(300_000_000, 600, MARKET, STARS);
        assertEquals(2, poor.sets(), "poor: under the band, cheap stars");
        assertEquals(STAR, poor.itemId());
        assertEquals(8, mid.sets(), "mid: the band's floor");
        assertEquals(16, comfy.sets(), "cheap stars only: the band's top");
        assertEquals(STAR, comfy.itemId());
        assertEquals(ILBI, rich.itemId(), "rich: better stars whose 8 stacks he pays");
        assertEquals(10, rich.sets());
        assertEquals(ILBI, richest.itemId());
        assertEquals(16, richest.sets());
        assertNull(BotAmmo.aim(100, 600, MARKET, STARS), "cannot pay one stack");
        assertEquals(1, BotAmmo.aim(600, 600, MARKET, STARS).sets(), "never under the restock floor");
    }

    @Test
    void nightWalkerGetsTheSameRuleWithHisBiggerStacks() {
        assertEquals(600, BotRanged.Spacing.of(1411).restockAtAmmo(), "a Night Walker restocks like an Assassin");
        IntFunction<BotAmmo.Info> nw = id -> new BotAmmo.Info(15, 0, 1200, 1);
        assertEquals(12, BotAmmo.aim(15_000, 600, List.of(new BotAmmo.Cand(STAR, 15, 500)), nw).sets());
        assertEquals(8, BotAmmo.aim(15_000, 600, List.of(new BotAmmo.Cand(STAR, 15, 500)), nw).low());
    }

    @Test
    void shopRunFillsTheAimNotAFixedFour() {
        List<BotAmmo.Row> rows = List.of(new BotAmmo.Row(0, STAR, 500));
        BotAmmo.Aim aim = new BotAmmo.Aim(STAR, 10, 800);
        assertEquals(10, BotAmmo.plan(CLAW, 31, 100_000, 600, List.of(), rows, INFO, aim).stream().filter(st -> st.act() == BotAmmo.Act.BUY).count());
        List<BotAmmo.Stack> six = List.of(new BotAmmo.Stack((short) 1, STAR, 800), new BotAmmo.Stack((short) 2, STAR, 800), new BotAmmo.Stack((short) 3, STAR, 800),
                new BotAmmo.Stack((short) 4, STAR, 800), new BotAmmo.Stack((short) 5, STAR, 800), new BotAmmo.Stack((short) 6, STAR, 800));
        assertEquals(4, BotAmmo.plan(CLAW, 31, 100_000, 600, six, rows, INFO, aim).size(), "six full stacks: four more");
        assertEquals(0, BotAmmo.plan(CLAW, 31, 100_000, 600, six, rows, INFO, new BotAmmo.Aim(STAR, 6, 800)).size());
    }

    @Test
    void restockFiresUnderTheBandNotOnlyWhenNearlyEmpty() {
        assertTrue(new BotAmmo.Aim(STAR, 12, 800).low() == 8 && new BotAmmo.Aim(STAR, 4, 800).low() == 2 && new BotAmmo.Aim(STAR, 1, 800).low() == 1);
    }
}
