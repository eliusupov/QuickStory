package server.bot.shop;

import org.junit.jupiter.api.Test;
import server.bot.shop.BotGear.Piece;
import server.bot.shop.BotGear.Stats;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotGoalTest {
    static final int WORN = 1472001, SMALL = 1472002, BIG = 1472003, DROPPED = 1472004;
    static final long PERFECT = 0; // seed 0 takes the best: any other bot rolls buy or save anew every ten minutes of the real clock

    static BotGear.Me thief(int level) {
        var mob = new BotGear.Mob(70, 20, 20, 0, 100, 100, 0);
        return new BotGear.Me(410, level, 0, WORN, 10, 10, new Stats(30, 80, 4, 120, 60, 0, 0, 0, 0, 0), List.of(mob));
    }

    static Piece claw(int id, int watk, long price) {
        return new Piece(id, -11, new Stats(0, 0, 0, 0, watk, 0, 0, 0, 0, 0), 0, 0, 0, price, false, null);
    }

    static final Piece WORN_PIECE = claw(WORN, 20, 0);

    static double gain(BotGear.Me me, Piece p) {
        return BotGear.worth(BotGear.score(me), BotGear.score(me.swap(BotGear.displaced(List.of(WORN_PIECE), p), p)));
    }

    /** What the costs table says per item, -1 for the ways it lacks. */
    static BotGoal.Costs costs(Map<Integer, Long> npc, Map<Integer, Long> market, Map<Integer, Long> craft, Map<Integer, Long> farm) {
        return new BotGoal.Costs() {
            public long npc(int id) {
                return npc.getOrDefault(id, -1L);
            }

            public long market(int id) {
                return market.getOrDefault(id, -1L);
            }

            public long craft(int id) {
                return craft.getOrDefault(id, -1L);
            }

            public long farm(int id) {
                return farm.getOrDefault(id, -1L);
            }
        };
    }

    static BotPlan.Ranked ranked(BotGoal.Pick p) {
        long limit = (long) p.gain();
        var want = new BotMarket.Want(new BotOrders.Target(Set.of(p.piece().id()), BotOrders.Cat.NONE, 0, 0, 0, ""), 1, limit * 8 / 10, limit);
        return new BotPlan.Ranked(want, p.path().cost(), p.gain() / limit, false, p.path().source());
    }

    static List<Integer> ids(List<BotMarket.Want> wants) {
        return wants.stream().flatMap(w -> w.target().ids().stream()).toList();
    }

    @Test
    void theCheapestWayWinsAndTiesGoToTheSureOne() {
        var k = costs(Map.of(1, 500L, 2, 500L, 3, 500L), Map.of(1, 400L, 2, 500L, 4, 900L), Map.of(3, 300L, 5, 800L), Map.of(3, 900L, 5, 1_000L, 6, 70L));
        assertEquals(new BotGoal.Path(BotGoal.Source.MARKET, 400), BotGoal.cheapest(k, 1), "the market is under the NPC");
        assertEquals(new BotGoal.Path(BotGoal.Source.NPC, 500), BotGoal.cheapest(k, 2), "a tie goes to the NPC");
        assertEquals(new BotGoal.Path(BotGoal.Source.CRAFT, 300), BotGoal.cheapest(k, 3));
        assertEquals(BotGoal.Source.MARKET, BotGoal.cheapest(k, 4).source());
        assertEquals(BotGoal.Source.CRAFT, BotGoal.cheapest(k, 5).source(), "the craft is under the farm");
        assertEquals(new BotGoal.Path(BotGoal.Source.DROP, 70), BotGoal.cheapest(k, 6), "a drop-only item is farmed");
        assertNull(BotGoal.cheapest(k, 7));
    }

    @Test
    void anNpcSoldItemIsBoughtFromTheNpcAndNeverAskedForInAds() {
        var me = thief(70);
        double g = gain(me, claw(SMALL, 24, 0));
        long price = (long) (g / 2);
        var k = costs(Map.of(SMALL, price), Map.of(), Map.of(), Map.of());
        var cand = new BotGoal.Cand(claw(SMALL, 24, price), BotGoal.cheapest(k, SMALL));
        List<BotGoal.Pick> picks = BotGoal.picks(me, List.of(WORN_PIECE), List.of(cand), 10 * price, PERFECT);
        assertEquals(1, picks.size());
        assertEquals(BotGoal.Source.NPC, picks.get(0).path().source());
        BotPlan plan = new BotPlan(10 * price, 0, List.of(ranked(picks.get(0))));
        assertEquals(List.of(SMALL), plan.npcBuys(), "bought at the shop");
        assertEquals(List.of(), plan.wants(), "no WTB for what an NPC sells");

        var cheaper = costs(Map.of(SMALL, price), Map.of(SMALL, price / 2), Map.of(), Map.of());
        var cand2 = new BotGoal.Cand(claw(SMALL, 24, price / 2), BotGoal.cheapest(cheaper, SMALL));
        BotPlan plan2 = new BotPlan(10 * price, 0, List.of(ranked(BotGoal.picks(me, List.of(WORN_PIECE), List.of(cand2), 10 * price, PERFECT).get(0))));
        assertEquals(List.of(SMALL), ids(plan2.wants()), "a market price under the NPC's is asked for");
        assertEquals(List.of(), plan2.npcBuys());
    }

    @Test
    void aBrokeBotTakesASubstituteAndKeepsSavingForTheGoal() {
        var me = thief(70);
        long small = (long) (gain(me, claw(SMALL, 24, 0)) / 2), big = (long) (gain(me, claw(BIG, 40, 0)) / 2);
        long spendable = 2 * small;
        assertTrue(big > spendable && big <= 10 * spendable);
        var k = costs(Map.of(SMALL, small), Map.of(BIG, big), Map.of(), Map.of());
        List<BotGoal.Cand> cands = List.of(new BotGoal.Cand(claw(SMALL, 24, small), BotGoal.cheapest(k, SMALL)), new BotGoal.Cand(claw(BIG, 40, big), BotGoal.cheapest(k, BIG)));
        List<BotGoal.Pick> picks = BotGoal.picks(me, List.of(WORN_PIECE), cands, spendable, PERFECT);
        assertEquals(List.of(BIG, SMALL), picks.stream().map(p -> p.piece().id()).toList(), "the goal, then the substitute within his mesos");
        BotPlan plan = new BotPlan(spendable, 0, picks.stream().map(BotGoalTest::ranked).toList());
        assertEquals(List.of(SMALL), plan.npcBuys(), "the substitute is bought now");
        assertEquals(List.of(BIG), ids(plan.wants()), "the goal is asked for and saved toward");
        assertEquals(spendable / 2, plan.allowance(), "half of what he has is kept for it");
    }

    @Test
    void aDropOnlyGoalIsFarmedNotPaidForAndStaysWantedWhileBroke() {
        var me = thief(70);
        long cost = (long) (gain(me, claw(DROPPED, 40, 0)) / 2);
        var k = costs(Map.of(), Map.of(), Map.of(), Map.of(DROPPED, cost));
        var cand = new BotGoal.Cand(claw(DROPPED, 40, cost), BotGoal.cheapest(k, DROPPED));
        List<BotGoal.Pick> picks = BotGoal.picks(me, List.of(WORN_PIECE), List.of(cand), 0, PERFECT);
        assertEquals(1, picks.size(), "no mesos, still a goal");
        assertEquals(BotGoal.Source.DROP, picks.get(0).path().source());
        BotPlan plan = new BotPlan(0, 0, List.of(ranked(picks.get(0))));
        assertEquals(List.of(DROPPED), ids(plan.wants()), "BotMapMarket.of turns a wanted item no shop sells into the farm goal of a map that drops it");
        assertEquals(0, plan.allowance(), "nothing is saved for a drop");
        assertTrue(plan.wants().get(0).target().fits(DROPPED));
    }

    @Test
    void aLevelUpAndAWindfallEndThePlanBeforeItsTime() {
        long at = 1_000, now = at + 1_000;
        assertFalse(BotPlan.outdated(at, 50, 1_000_000, now, 50, 1_100_000));
        assertTrue(BotPlan.outdated(at, 50, 1_000_000, now, 51, 1_000_000), "a level-up");
        assertTrue(BotPlan.outdated(at, 50, 1_000_000, now, 50, 2_000_000), "his mesos doubled");
        assertTrue(BotPlan.outdated(at, 50, 1_000_000, at + BotPlan.REBUILD_MS + 1, 50, 1_000_000), "the market moves on");
    }

    @Test
    void theWantsChangeWithTheWalletAndTheLevel() {
        long small = (long) (gain(thief(70), claw(SMALL, 24, 0)) / 2), big = (long) (gain(thief(70), claw(BIG, 40, 0)) / 2);
        var k = costs(Map.of(SMALL, small), Map.of(BIG, big), Map.of(), Map.of());
        List<BotGoal.Cand> cands = List.of(new BotGoal.Cand(claw(SMALL, 24, small), BotGoal.cheapest(k, SMALL)), new BotGoal.Cand(claw(BIG, 40, big), BotGoal.cheapest(k, BIG)));
        BotGear.Me me = thief(70);
        long broke = 2 * small, rich = 4 * big;
        BotPlan before = new BotPlan(broke, 0, BotGoal.picks(me, List.of(WORN_PIECE), cands, broke, PERFECT).stream().map(BotGoalTest::ranked).toList());
        BotPlan after = new BotPlan(rich, 0, BotGoal.picks(me, List.of(WORN_PIECE), cands, rich, PERFECT).stream().map(BotGoalTest::ranked).toList());
        assertEquals(broke / 2, before.allowance(), "saving");
        assertEquals(rich, after.allowance(), "the goal is affordable: nothing to save for");
        assertEquals(List.of(BIG), ids(before.wants()));
        assertEquals(List.of(BIG), ids(after.wants()));
        assertEquals(List.of(SMALL), before.npcBuys());
        assertEquals(List.of(), after.npcBuys(), "the substitute is no longer needed");

        List<Integer> atLevel = new ArrayList<>();
        for (int level : new int[]{20, 70}) { // the claw asks level 50: only the higher level can wear it
            BotGear.Req r = new BotGear.Req(8, 50, 0, 0, 0, 100, 0);
            atLevel.add(BotGear.canWear(thief(level), r, BIG) ? 1 : 0);
        }
        assertEquals(List.of(0, 1), atLevel);
        assertNotNull(before);
    }
}
