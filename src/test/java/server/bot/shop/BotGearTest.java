package server.bot.shop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotGearTest {
    private static final BotGear.Stats Z = BotGear.Stats.ZERO;
    private static final int GLOVE_ATT = 2040807;
    private static final int CHAOS = 2049100;
    private static final int CLAW_ATT_100 = 2044700;
    private static final int DARK_GLOVE = 2040808;

    @BeforeEach
    void rollsTheTopOption() { // the scroll roll takes the last option whenever it pays at all: these tests ask what pays, not what the dice give
        server.bot.Bot.rng = new java.util.Random() {
            @Override
            public double nextDouble() {
                return 0.9999;
            }
        };
    }

    @AfterEach
    void unseed() {
        server.bot.Bot.rng = null;
    }

    private static BotGear.Stats s(int luk, int watk, int wdef) {
        return new BotGear.Stats(0, 0, 0, luk, watk, 0, wdef, 0, 0, 0);
    }

    /** Assassin level 70 (claw, mastery step 10) against one mob he always hits. */
    private static BotGear.Me thief() {
        var mob = new BotGear.Mob(70, 20, 20, 0, 100, 100, 0);
        return new BotGear.Me(410, 70, 0, 1472000, 10, 10, new BotGear.Stats(30, 80, 4, 120, 60, 0, 0, 0, 0, 0), List.of(mob));
    }

    private static BotGear.Piece piece(int id, int slot, BotGear.Stats st, int slots, long value) {
        return new BotGear.Piece(id, slot, st, slots, 0, value, 0, false, null);
    }

    @Test
    void reqJobAndWeaponTypeBlockWhatHisClassCannotWear() {
        var me = thief();
        assertFalse(BotGear.canWear(me, new BotGear.Req(2, 0, 0, 0, 0, 0, 0), 1372000), "mage wand, reqJob mage");
        assertFalse(BotGear.canWear(me, new BotGear.Req(0, 0, 0, 0, 0, 0, 0), 1372000), "a wand is not a thief weapon");
        assertTrue(BotGear.canWear(me, new BotGear.Req(8, 50, 0, 0, 0, 100, 0), 1472000));
        assertFalse(BotGear.canWear(me, new BotGear.Req(8, 50, 0, 0, 0, 121, 0), 1472000), "needs 121 LUK");
        assertFalse(BotGear.canWear(me, new BotGear.Req(-1, 0, 0, 0, 0, 0, 0), 1002001), "beginner only");
        assertTrue(BotGear.canWear(me, new BotGear.Req(0, 0, 0, 0, 0, 0, 0), 1002001));
    }

    @Test
    void anAssassinWithADaggerSwapsToAnyClawEvenAWeakerOne() {
        var mob = new BotGear.Mob(70, 20, 20, 0, 100, 100, 0);
        var dagger = new BotGear.Me(410, 70, 0, 1332001, 10, 10, new BotGear.Stats(30, 80, 4, 120, 60, 0, 0, 0, 0, 0), List.of(mob));
        var worn = piece(1332001, -11, s(0, 40, 0), 0, 0);
        var claw = piece(1472000, -11, s(0, 5, 0), 0, 0);
        assertEquals(claw, BotGear.best(dagger, List.of(worn), List.of(claw), 0).get(-11));
        assertTrue(BotGear.best(thief(), List.of(piece(1472001, -11, s(0, 40, 0), 0, 0)), List.of(claw), 0).isEmpty(), "a claw he likes stays");
    }

    @Test
    void aBareHandedBotTakesAnyWeaponEvenWithNoMobsToScoreAgainst() {
        var bare = new BotGear.Me(410, 40, 0, 0, 0, 10, new BotGear.Stats(4, 44, 4, 170, 0, 0, 0, 0, 0, 0), List.of());
        var claw = piece(1472004, -11, s(0, 5, 0), 0, 0);
        assertEquals(claw, BotGear.best(bare, List.of(), List.of(claw), 0).get(-11));
    }

    @Test
    void noShieldWithATwoHandedWeapon() {
        var any = new BotGear.Req(0, 0, 0, 0, 0, 0, 0);
        var st = new BotGear.Stats(30, 80, 4, 30, 60, 0, 0, 0, 0, 0);
        assertFalse(BotGear.canWear(new BotGear.Me(300, 20, 0, 1452002, 0, 10, st, List.of()), any, 1092030), "bow");
        assertTrue(BotGear.canWear(new BotGear.Me(100, 20, 0, 1302000, 0, 10, st, List.of()), any, 1092030), "one-handed sword");
    }

    @Test
    void whatASwapTakesOffCountsAndNothingLoopsOverOverallAndBottom() {
        var me = thief();
        var overall = piece(1050000, -5, s(0, 0, 10), 0, 0);
        var bottom = piece(1060000, -6, s(0, 0, 5), 0, 0);
        assertTrue(BotGear.best(me, List.of(overall), List.of(bottom), 0).isEmpty(), "a bottom would take the overall off");
        var top = piece(1040000, -5, s(0, 0, 6), 0, 0);
        assertTrue(BotGear.best(me, List.of(top, bottom), List.of(overall), 0).isEmpty(), "an overall must beat top and bottom together");
        var shield = piece(1092030, -10, s(0, 0, 20), 0, 0);
        assertEquals(List.of(shield), BotGear.displaced(List.of(shield), piece(1402000, -11, Z, 0, 0)), "two-handed sword");
        assertTrue(BotGear.displaced(List.of(shield), piece(1302000, -11, Z, 0, 0)).isEmpty(), "one-handed sword");
    }

    @Test
    void attackBeatsLukWhenTheNumbersSayAndDefenseIsWorthNothing() {
        var me = thief();
        var worn = piece(1472001, -11, s(0, 20, 0), 0, 0);
        var strong = piece(1472002, -11, s(0, 30, 0), 0, 0);
        var lucky = piece(1472003, -11, s(10, 24, 0), 0, 0);
        assertEquals(strong, BotGear.best(me, List.of(worn), List.of(lucky, strong), 0).get(-11));
        assertTrue(BotGear.damage(me.swap(worn, strong)) > BotGear.damage(me.swap(worn, lucky)));
        var hat = piece(1002001, -1, s(0, 0, 5), 0, 0);
        var tough = piece(1002002, -1, s(0, 0, 40), 0, 0);
        var plain = piece(1002003, -1, Z, 0, 0);
        assertTrue(BotGear.best(me, List.of(hat), List.of(plain, tough), 0).isEmpty(), "owner: defense does nothing in old-school MapleStory");
    }

    private static BotScrolls.Market market(Map<Integer, Integer> owned) {
        Map<Integer, BotScrolls.Scroll> info = Map.of(
                GLOVE_ATT, new BotScrolls.Scroll(GLOVE_ATT, 100, 0, false, s(0, 2, 0)),
                DARK_GLOVE, new BotScrolls.Scroll(DARK_GLOVE, 30, 50, false, s(0, 5, 0)),
                CHAOS, new BotScrolls.Scroll(CHAOS, 60, 0, true, Z));
        return new BotScrolls.Market(owned, Map.of(), 0, 5, info::get, (sc, eq) -> true);
    }

    @Test
    void attackScrollComesBeforeChaosOnAGloveWithNoAttack() {
        var me = thief();
        var glove = piece(1082002, -8, Z, 2, 1000);
        var both = BotScrolls.plan(me, List.of(glove), market(Map.of(GLOVE_ATT, 1, CHAOS, 1)), BotGear.Dials.BOLD);
        assertEquals(List.of(GLOVE_ATT, CHAOS), both.stream().map(BotScrolls.Step::scroll).toList());
        assertTrue(BotScrolls.plan(me, List.of(glove), market(Map.of(CHAOS, 1)), BotGear.Dials.BOLD).isEmpty(), "chaos cannot raise a 0 stat");
    }

    @Test
    void aPoorBotDoesNotBuyDearScrollsForACheapClawARichOneMay() {
        var me = thief();
        var claw = piece(me.weaponId(), -11, s(0, 12, 0), 7, 5_000); // the claw he wields
        IntFunction<BotScrolls.Scroll> info = id -> id == CLAW_ATT_100 ? new BotScrolls.Scroll(CLAW_ATT_100, 100, 0, false, s(0, 1, 0)) : null;
        var poor = new BotScrolls.Market(Map.of(), Map.of(CLAW_ATT_100, 100_000L), 700_000, 5, info, (sc, eq) -> true);
        var planned = BotScrolls.plan(me, List.of(claw), poor, BotGear.Dials.BOLD);
        assertTrue(planned.isEmpty(), "owner: nami2 spent 600k of scrolls on a 5k claw: " + planned + " worth " + BotGear.worth(BotGear.score(me), BotGear.score(me, claw, claw.scrolled(s(0, 1, 0)))));
        var rich = new BotScrolls.Market(Map.of(), Map.of(CLAW_ATT_100, 100_000L), 200_000_000, 5, info, (sc, eq) -> true);
        assertFalse(BotScrolls.plan(me, List.of(claw), rich, BotGear.Dials.CAREFUL).isEmpty());
    }

    @Test
    void carefulSkipsTheDarkScrollOnADearGloveBoldTakesIt() { // owner: styles replaced by two dials (nerve, love)
        var me = thief();
        var glove = piece(1082002, -8, s(0, 3, 0), 1, 5000);
        var mk = market(Map.of(DARK_GLOVE, 1));
        assertTrue(BotScrolls.plan(me, List.of(glove), mk, BotGear.Dials.CAREFUL).isEmpty());
        assertEquals(List.of(DARK_GLOVE), BotScrolls.plan(me, List.of(glove), mk, BotGear.Dials.BOLD).stream().map(BotScrolls.Step::scroll).toList());
    }

    @Test
    void aScrolledClawInTheBagBeatsACleanOneHeWearsEvenWhenItsSlotsCouldCatchUp() {
        var mob = new BotGear.Mob(20, 20, 20, 0, 100, 60, 0);
        var me = new BotGear.Me(400, 20, 0, 1472006, 0, 10, new BotGear.Stats(4, 25, 4, 60, 15, 0, 0, 0, 0, 0), List.of(mob));
        var lift = new BotGear.Lift(s(0, 8, 0), 700_000);
        var cleanWorn = new BotGear.Piece(1472006, -11, s(0, 15, 0), 7, 0, 0, 0, false, null, lift);
        var scrolled = piece(1472001, -11, s(0, 21, 0), 0, 0);
        assertEquals(scrolled, BotGear.best(me, List.of(cleanWorn), List.of(scrolled), 0).get(-11));
        var worn = scrolled;
        var back = new BotGear.Piece(1472006, -11, s(0, 15, 0), 7, 0, 0, 0, false, null, lift);
        assertTrue(BotGear.best(me.swap(cleanWorn, scrolled), List.of(worn), List.of(back), 0).isEmpty(), "and he does not swap back for scrolls he never bought");
    }

    /** Live 2026-12-13: 546 bots sold a clean shop weapon back and bought it again every visit (37.9M mesos in 30 minutes): better only once scrolled, never worn, never scrolled. */
    @Test
    void heBuysOnlyWhatHeWouldWearNotWhatOnlyScrollsWouldMakeBetter() {
        var mob = new BotGear.Mob(20, 20, 20, 0, 100, 60, 0);
        var me = new BotGear.Me(400, 20, 0, 1472006, 0, 10, new BotGear.Stats(4, 25, 4, 60, 15, 0, 0, 0, 0, 0), List.of(mob));
        var lift = new BotGear.Lift(s(0, 8, 0), 1_000);
        var cleanWorn = new BotGear.Piece(1472006, -11, s(0, 15, 0), 7, 0, 0, 0, false, null, lift);
        var scrolled = piece(1472001, -11, s(0, 21, 0), 0, 0);
        var wearing = me.swap(cleanWorn, scrolled);
        var shopClean = new BotGear.Piece(1472006, -11, s(0, 15, 0), 7, 0, 0, 5_000, false, null, lift);
        assertTrue(BotGear.best(wearing, List.of(scrolled), List.of(shopClean), 10_000_000).isEmpty(), "15 + 8 x scrolls beats 21, but he would never wear it unscrolled");
        var shopBetter = new BotGear.Piece(1472006, -11, s(0, 25, 0), 7, 0, 0, 5_000, false, null, lift);
        assertEquals(shopBetter, BotGear.best(wearing, List.of(scrolled), List.of(shopBetter), 10_000_000).get(-11), "better as it is: bought");
    }

    /** owner: one hit less to kill is worth more than the same damage past a kill, and more damage is never worth less. */
    @Test
    void oneHitLessToKillCountsMoreAndMoreDamageNeverCountsLess() {
        assertEquals(1, BotGear.attacks(100, 100, 120));
        assertEquals(2, BotGear.attacks(100, 60, 80));
        assertEquals(1.5, BotGear.attacks(100, 80, 120), 1e-9, "half his hits kill");
        for (double spread : new double[]{0, 0.1, 0.3, 0.6}) {
            double last = 0;
            for (double d = 1; d < 3_000; d *= 1.0005) {
                double lands = 0.5 * d + 0.5 * 1_000 / BotGear.attacks(1_000, d * (1 - spread), d * (1 + spread));
                assertTrue(lands >= last, "damage " + d + " spread " + spread + ": " + lands + " < " + last);
                last = lands;
            }
        }
        assertEquals(1_000_000 / 100.0, BotGear.attacks(1_000_000, 80, 120), 1, "a boss: plain damage");
    }

    @Test
    void anyWeaponTypeOfHisBranchMayReplaceTheOneHeWieldsCountingHisMasteryOfIt() {
        var mob = new BotGear.Mob(40, 20, 20, 0, 100, 100, 0);
        var mage = new BotGear.Me(210, 37, 0, 1372003, 10, 10, new BotGear.Stats(4, 4, 200, 40, 27, 43, 0, 0, 0, 0), List.of(mob));
        assertTrue(BotGear.canWear(mage, new BotGear.Req(2, 35, 0, 0, 0, 0, 0), 1382009), "owner: a mage with a wand takes a better Maple Staff");
        var fighter = new BotGear.Me(110, 40, 0, 1302000, 10, 10, new BotGear.Stats(150, 40, 4, 4, 50, 0, 0, 0, 0, 0), List.of(mob));
        assertTrue(BotGear.canWear(fighter, new BotGear.Req(1, 25, 0, 0, 0, 0, 0), 1312004), "a Fighter's axe");
        assertFalse(BotGear.canWear(fighter, new BotGear.Req(0, 10, 0, 0, 0, 0, 0), 1442039), "a Frozen Tuna is a polearm: no Fighter skill fits it");
        var spearman = new BotGear.Me(130, 50, 0, 1442004, 15, 10, new BotGear.Stats(200, 50, 4, 4, 60, 0, 0, 0, 20, 0), List.of(mob), 130, 0, null,
                id -> id / 10000 == 144 ? new int[]{15, 20} : new int[2]);
        assertTrue(BotGear.canWear(spearman, new BotGear.Req(0, 10, 0, 0, 0, 0, 0), 1442039), "a Spearman's Frozen Tuna");
        var then = spearman.swap(piece(1442004, -11, s(0, 47, 0), 0, 0), piece(1432004, -11, s(0, 72, 0), 0, 0));
        assertEquals(0, then.step(), "no spear mastery");
        assertEquals(0, then.total().acc(), "nor its accuracy");
    }

    /** owner: same job, same level, same claw: bots do not all choose the same, the rich scroll more, and the far-sighted keep their 60% scrolls for the next claw. */
    @Test
    void botsInTheSameSpotChooseDifferentlyAndWealthAndSightShiftIt() {
        var me = thief();
        int s60 = 2044701;
        IntFunction<BotScrolls.Scroll> info = id -> id == CLAW_ATT_100 ? new BotScrolls.Scroll(id, 100, 0, false, s(0, 1, 0)) : id == s60 ? new BotScrolls.Scroll(id, 60, 0, false, s(0, 2, 0)) : null;
        var claw = piece(me.weaponId(), -11, s(0, 20, 0), 7, 50_000);
        var next = piece(me.weaponId(), -11, s(0, 27, 0), 7, 300_000);
        var span = Map.of(-11, new BotGear.Span(8, 8, next, 40, 100)); // the next claw is 8 hours of play away and lasts 40
        long[] wealth = {5_000_000, 20_000_000, 200_000_000};
        double[] scrolling = new double[3], nearNow = new double[1], farNow = new double[1];
        int[] near = new int[1], far = new int[1];
        for (int w = 0; w < 3; w++) {
            java.util.Map<String, Integer> seen = new java.util.TreeMap<>();
            for (int id = 1; id <= 300; id++) {
                server.bot.Bot.rng = new java.util.Random(id);
                var d = BotGear.dials(id);
                var mk = new BotScrolls.Market(Map.of(s60, 3), Map.of(CLAW_ATT_100, 350_000L, s60, 1_000_000L), wealth[w], 5, info, (sc, eq) -> true, java.util.Set.of(CLAW_ATT_100), 0, span);
                var plan = BotScrolls.plan(me, List.of(claw), mk, d).stream().map(BotScrolls.Step::scroll).toList();
                long sure = plan.stream().filter(x -> x == CLAW_ATT_100).count(), gamble = plan.size() - sure;
                seen.merge((gamble > 0 ? "60% now" : "60% kept") + (sure > 0 ? " + 100%" : ""), 1, Integer::sum);
                scrolling[w] += plan.size() / 300.0;
                if (w == 1 && d.sight() < 0.5) {
                    near[0]++;
                    nearNow[0] += gamble;
                } else if (w == 1 && d.sight() > 2) {
                    far[0]++;
                    farNow[0] += gamble;
                }
            }
            System.out.println("gear spread, " + wealth[w] + " mesos: " + seen);
            assertTrue(seen.size() > 1, "one choice for all at " + wealth[w] + ": " + seen);
        }
        assertTrue(scrolling[0] < scrolling[1] && scrolling[1] < scrolling[2], "scrolls per bot by wealth " + java.util.Arrays.toString(scrolling));
        assertTrue(nearNow[0] / near[0] > farNow[0] / far[0], "60% used now: short-sighted " + nearNow[0] / near[0] + ", far-sighted " + farNow[0] / far[0]);
    }
}
