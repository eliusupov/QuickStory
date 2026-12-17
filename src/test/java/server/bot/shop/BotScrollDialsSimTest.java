package server.bot.shop;

import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.id.ItemId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.ItemInformationProvider;
import server.bot.fight.BotHit;
import server.bot.shop.BotGear.Dials;
import server.bot.shop.BotGear.Lift;
import server.bot.shop.BotGear.Piece;
import server.bot.shop.BotGear.Stats;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Owner: everyone loves scrolling, some more, some less: two dials per bot (nerve, love), one formula, no fixed styles. */
@Tag("sim")
class BotScrollDialsSimTest {
    private static final int CLAW = 1472007;

    private server.bot.BotSim sim;

    @BeforeAll
    static void init() {
        server.bot.BotSim.initOnce();
    }

    @BeforeEach
    void open() throws Exception {
        sim = new server.bot.BotSim(true, 103000000, new java.awt.Point(0, 0), new java.awt.Point(0, 0), client.Job.THIEF, 25);
    }

    @AfterEach
    void close() throws Exception {
        sim.close();
    }

    private static BotGear.Me assassin() {
        return new BotGear.Me(410, 35, 0, CLAW, 0, BotHit.standardPdd(410, 35), new Stats(4, 25, 4, 170, 30, 0, 0, 0, 0, 0), BotGear.atLevel(35));
    }

    private static Piece claw(int slots, int extraAtt, long value, long price, Lift lift) {
        Equip e = (Equip) ItemInformationProvider.getInstance().getEquipById(CLAW);
        Stats st = Stats.of(e).plus(new Stats(0, 0, 0, 0, extraAtt, 0, 0, 0, 0, 0));
        return new Piece(CLAW, -11, st, slots, 7 - slots, value, price, false, e, lift);
    }

    /** Claw attack scrolls from Item.wz by success %. */
    private static Map<Integer, Integer> clawScrolls() {
        Map<Integer, Integer> bySuccess = new HashMap<>();
        for (int id = 2044700; id < 2044800; id++) {
            BotScrolls.Scroll s = BotScrolls.scroll(id);
            if (s != null && !s.chaos() && s.gain().watk() > 0 && BotScrolls.scrollFits(id, CLAW)) {
                bySuccess.putIfAbsent(s.success(), id);
            }
        }
        return bySuccess;
    }

    private static Map<Integer, Long> prices(Map<Integer, Integer> sc) {
        Map<Integer, Long> p = new HashMap<>();
        Map<Integer, Long> by = Map.of(100, 15_000L, 60, 12_000L, 10, 1_000L, 30, 45_000L, 70, 60_000L);
        by.forEach((succ, price) -> p.put(sc.get(succ), price));
        p.put(ItemId.WHITE_SCROLL, 100_000L);
        return p;
    }

    private static BotScrolls.Market market(Map<Integer, Long> price, long mesos, long reWeapon) {
        return new BotScrolls.Market(Map.of(), price, mesos, 5, BotScrolls::scroll, BotScrolls::scrollFits, price.keySet(), reWeapon, Map.of());
    }

    private static Integer first(List<BotScrolls.Step> plan) {
        return plan.isEmpty() ? null : plan.get(0).scroll();
    }

    @Test
    void stylesComeOutOfTheDialsAndTheItem() {
        Map<Integer, Integer> sc = clawScrolls();
        assertTrue(sc.keySet().containsAll(Set.of(100, 60, 10, 30, 70)), "claw scrolls in Item.wz: " + sc);
        Map<Integer, Long> price = prices(sc);
        Set<Integer> cursed = new HashSet<>();
        sc.values().forEach(id -> {
            if (BotScrolls.scroll(id).cursed() > 0) {
                cursed.add(id);
            }
        });
        Map<Integer, Integer> picks = new HashMap<>();
        int cursedClean = 0, cursedGood = 0, whiteClean = 0, whiteGood = 0;
        for (int id = 1; id <= 1000; id++) {
            Dials d = BotGear.dials(id);
            long stake = d.stake(200_000L * (1 + id % 200)); // players differ in money too
            List<BotScrolls.Step> clean = BotScrolls.plan(assassin(), List.of(claw(7, 0, 5_000, 0, Lift.NONE)), market(price, stake, 0), d);
            List<BotScrolls.Step> good = BotScrolls.plan(assassin(), List.of(claw(4, 6, 6_000_000, 0, Lift.NONE)), market(price, stake, 0), d);
            clean.forEach(st -> picks.merge(st.scroll(), 1, Integer::sum)); // every slot's pick: a careful bot opens with a cheap 60% on a 5k claw, then a 100%
            cursedClean += cursed.contains(first(clean)) ? 1 : 0;
            cursedGood += cursed.contains(first(good)) ? 1 : 0;
            whiteClean += !clean.isEmpty() && clean.get(0).white() ? 1 : 0;
            whiteGood += !good.isEmpty() && good.get(0).white() ? 1 : 0;
        }
        System.out.println("picks " + picks + " by success " + sc + " cursed clean/good " + cursedClean + "/" + cursedGood + " white clean/good " + whiteClean + "/" + whiteGood);
        assertTrue(picks.size() > 1, "not everyone scrolls alike: " + picks);
        for (int succ : List.of(100, 60, 10, 30, 70)) {
            assertTrue(picks.getOrDefault(sc.get(succ), 0) > 0, succ + "% is somebody's pick: " + picks);
        }
        assertTrue(cursedGood < cursedClean, "a good claw is risked less than a clean one");
        assertEquals(0, whiteClean, "no white scroll on a cheap clean claw");
        assertTrue(whiteGood > 0, "a white scroll on a good claw");
    }

    @Test
    void neverBlowsUpHisOnlyWeaponWithoutMoneyForAnother() {
        Map<Integer, Integer> sc = clawScrolls();
        Map<Integer, Long> price = new HashMap<>();
        for (int succ : List.of(30, 70)) {
            price.put(sc.get(succ), 1_000L);
        }
        Piece c = claw(7, 0, 5_000, 0, Lift.NONE);
        assertTrue(BotScrolls.plan(assassin(), List.of(c), market(price, 500_000, Long.MAX_VALUE), Dials.BOLD).isEmpty(), "no spare and no shop weapon");
        assertTrue(BotScrolls.plan(assassin(), List.of(c), market(price, 500_000, 2_000_000), Dials.BOLD).isEmpty(), "not the money for another");
        assertTrue(!BotScrolls.plan(assassin(), List.of(c), market(price, 500_000, 0), Dials.BOLD).isEmpty(), "with a spare he dares");
    }

    @Test
    void aFailedTenPercentOnACheapBaseIsReplacedByACleanCopyNotOnADearOne() {
        BotScrolls.Scroll s60 = BotScrolls.scroll(clawScrolls().get(60));
        Piece failed = claw(6, 0, 5_000, 0, BotGear.lift(6, s60, 1));
        List<Piece> worn = List.of(failed);
        Piece cheap = claw(7, 0, 5_000, 5_000, BotGear.lift(7, s60, 1));
        Piece dear = claw(7, 0, 5_000, 4_000_000, BotGear.lift(7, s60, 1));
        assertEquals(CLAW, BotGear.best(assassin(), worn, List.of(cheap), 5_000_000, 1).get(-11).id(), "a clean copy of a cheap base");
        assertEquals(7, BotGear.best(assassin(), worn, List.of(cheap), 5_000_000, 1).get(-11).slots());
        assertNull(BotGear.best(assassin(), worn, List.of(dear), 5_000_000, 1).get(-11), "a dear base is not bought again for one slot");
        assertEquals(7, BotGear.best(assassin(), worn, List.of(claw(7, 0, 5_000, 0, BotGear.lift(7, s60, 1))), 5_000_000, 1).get(-11).slots(), "his own clean copy goes on");
    }

    @Test
    void neverSpendsMoreThanTheStakeAndTheReserveStays() {
        var c = sim.bot;
        int weapon = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId();
        Map<Integer, Long> price = new HashMap<>();
        for (int id = 2043000; id < 2049000; id++) {
            BotScrolls.Scroll s = BotScrolls.scroll(id);
            if (s != null && !s.chaos() && BotScrolls.scrollFits(id, weapon)) {
                price.put(id, 20_000L);
            }
        }
        assertTrue(!price.isEmpty(), "scrolls fit his weapon");
        c.gainMeso(3_000_000 - c.getMeso(), false);
        for (Dials d : List.of(Dials.CAREFUL, Dials.MID, Dials.BOLD)) {
            List<BotScrolls.Step> plan = BotScrolls.plan(c, BotGear.mobs(2220100), d, price);
            long spent = plan.stream().mapToLong(st -> price.get(st.scroll()) + (st.white() ? price.getOrDefault(ItemId.WHITE_SCROLL, 0L) : 0)).sum();
            long spendable = Math.max(0, c.getMeso() - BotPlan.reserve(c));
            assertTrue(spent <= d.stake(spendable), d + " spent " + spent + " of stake " + d.stake(spendable));
            assertTrue(d.stake(spendable) <= spendable, "the potion reserve is never touched");
        }
    }

    @Test
    void aScrollThatDoesNothingForHimIsNotUsed() {
        var c = sim.bot;
        int useless = 0;
        for (Item w : c.getInventory(InventoryType.EQUIPPED)) {
            if (w instanceof Equip e && e.getUpgradeSlots() > 0) {
                for (int id = 2040000; id < 2049000 && useless == 0; id++) {
                    BotScrolls.Scroll s = BotScrolls.scroll(id);
                    if (s != null && !s.chaos() && BotScrolls.scrollFits(id, e.getItemId()) && s.gain().watk() == 0 && s.gain().luk() == 0 && s.gain().dex() == 0
                            && s.gain().str() == 0 && (s.gain().intl() > 0 || s.gain().wdef() > 0)) {
                        useless = id;
                    }
                }
            }
        }
        assertTrue(useless != 0, "an INT or defense scroll fits something he wears");
        BotPlan.reset();
        assertNotEquals(BotValue.Fate.USE, BotValue.fate(c, new Item(useless, (short) 0, (short) 1)), "a thief keeps no INT / defense scroll for use: " + useless);
    }

    @Test
    void dialsAreStableSpreadAndTheMeanBotPlansAsBefore() {
        double nLo = 1, nHi = 0, lLo = 1, lHi = 0;
        for (int id = 1; id <= 1000; id++) {
            Dials d = BotGear.dials(id);
            assertEquals(d, BotGear.dials(id));
            double lo = switch (server.bot.life.BotLife.type(id)) {
                case CAREFUL -> 0;
                case LAZY -> 0.25;
                case AGGRESSIVE -> 0.5;
            };
            assertTrue(d.nerve() >= lo && d.nerve() <= lo + 0.5, "nerve inside his temper's range");
            nLo = Math.min(nLo, d.nerve());
            nHi = Math.max(nHi, d.nerve());
            lLo = Math.min(lLo, d.love());
            lHi = Math.max(lHi, d.love());
        }
        assertTrue(nLo < 0.05 && nHi > 0.95 && lLo < 0.05 && lHi > 0.95, "spread " + nLo + ".." + nHi + " / " + lLo + ".." + lHi);
        int sure = clawScrolls().get(100);
        Piece c = claw(7, 0, 5_000, 0, Lift.NONE);
        var cheap = BotScrolls.plan(assassin(), List.of(c), market(Map.of(sure, 1_000L), 5_000_000, 0), Dials.MID);
        assertEquals(7, cheap.size(), "a cheap sure scroll goes on every slot, as before");
        assertTrue(BotScrolls.plan(assassin(), List.of(c), market(Map.of(sure, 4_000_000L), 5_000_000, 0), Dials.MID).isEmpty(), "a dear one on none, as before");
    }
}
