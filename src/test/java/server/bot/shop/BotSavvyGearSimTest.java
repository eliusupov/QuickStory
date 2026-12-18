package server.bot.shop;

import client.inventory.Equip;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.ItemInformationProvider;
import server.bot.fight.BotHit;
import server.bot.shop.BotGear.Lift;
import server.bot.shop.BotGear.Piece;
import server.bot.shop.BotGear.Stats;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Owner: gear choices weigh his own money, defense counts nothing, and players differ: 25% perfect, 65% normal, 10% careless (at most ~10% damage off the best). */
@Tag("sim")
class BotSavvyGearSimTest {
    private static final int CLAW = 1472007, BANDANA = 1002018, BAMBOO = 1002026;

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

    private static Piece clean(int id, long price) {
        Equip e = (Equip) ItemInformationProvider.getInstance().getEquipById(id);
        return new Piece(id, BotGear.slotOf(id), Stats.of(e), e.getUpgradeSlots(), 0, 0, price, false, e, Lift.NONE);
    }

    /** A level 35 dexless assassin: DEX 25, LUK 170, 30 attack, a bandana on. */
    private static BotGear.Me assassin() {
        return new BotGear.Me(410, 35, 0, CLAW, 0, BotHit.standardPdd(410, 35), new Stats(4, 25, 4, 170, 30, 0, 0, 0, 0, 0), BotGear.atLevel(35));
    }

    /** A perfect player who is no cheapskate (a normal one rolls between buying and saving). */
    private static final int PLAIN = java.util.stream.IntStream.range(1, 1000).filter(i -> !BotGear.cheapskate(i) && BotGear.savvy(i) == BotGear.Savvy.PERFECT).findFirst().orElseThrow();

    private static Piece bandana() {
        return new Piece(BANDANA, -1, Stats.of((Equip) ItemInformationProvider.getInstance().getEquipById(BANDANA)), 0, 0, 0, 0, false, null);
    }

    @Test
    void aDexlessAssassinWithTheMoneyBuysTheBambooHatForItsLuk() {
        Piece hat = clean(BAMBOO, 500_000);
        assertEquals(BAMBOO, BotGear.best(assassin(), List.of(bandana()), List.of(hat), 5_000_000, PLAIN).get(-1).id(), "5M to spend: +3 LUK is worth 500k to him");
        assertTrue(BotGear.best(assassin(), List.of(bandana()), List.of(hat), 600_000, PLAIN).isEmpty(), "600k to spend: not most of it on a hat");
    }

    @Test
    void defenseIsWorthNothing() {
        var me = assassin();
        var hat = clean(BAMBOO, 1);
        var noDef = new Piece(BAMBOO, -1, new Stats(0, 0, 0, 3, 0, 0, 0, 0, 0, 0), 0, 0, 0, 0, false, null);
        assertEquals(BotGear.score(me.swap(bandana(), hat)), BotGear.score(me.swap(bandana(), noDef)), "its 15 WDEF changes nothing");
    }

    @Test
    void playersSplitIntoPerfectNormalAndCareless() {
        int[] n = new int[3];
        for (int id = 1; id <= 20_000; id++) {
            n[BotGear.savvy(id).ordinal()]++;
        }
        assertEquals(25, Math.round(n[0] / 200.0), "perfect %");
        assertEquals(65, Math.round(n[1] / 200.0), "normal %");
        assertEquals(10, Math.round(n[2] / 200.0), "careless %");
    }

    @Test
    void everyPlayerIsWithinTenPercentOfTheBestAndTheyDoNotAllPickTheSame() {
        var me = assassin();
        List<Piece> worn = List.of(bandana(), new Piece(CLAW, -11, new Stats(0, 0, 0, 0, 30, 0, 0, 0, 0, 0), 0, 0, 0, 0, false, null));
        List<Piece> offers = new ArrayList<>();
        for (Map.Entry<Integer, Integer> p : shopEquips().entrySet()) {
            int slot = BotGear.slotOf(p.getKey());
            BotGear.Req r = slot == 0 || p.getKey() / 1000000 != 1 ? null : BotGear.Req.of(p.getKey());
            if (r != null && BotGear.genderFits(p.getKey(), 0) && BotGear.canWear(me, r, p.getKey())) {
                offers.add(clean(p.getKey(), p.getValue()));
            }
        }
        long mesos = 20_000_000;
        double best = total(me, worn, BotGear.best(me, worn, offers, mesos, 0));
        Set<String> outfits = new HashSet<>();
        for (int id = 1; id <= 300; id++) {
            var pick = BotGear.best(me, worn, offers, mesos, id);
            double d = total(me, worn, pick);
            assertTrue(d >= 0.9 * best, "id " + id + " (" + BotGear.savvy(id) + "): " + d + " vs best " + best);
            if (BotGear.savvy(id) == BotGear.Savvy.PERFECT && !BotGear.cheapskate(id)) { // a cheapskate passes on small upgrades whatever he knows
                assertTrue(d >= 0.99 * best, "a perfect player takes the best: " + d + " vs " + best);
            }
            outfits.add(pick.toString().replaceAll("ref=[^,]*,", ""));
        }
        assertTrue(outfits.size() >= 5, "outfits vary: " + outfits.size() + " of " + offers.size() + " offers: " + outfits);
    }

    /** Every non-cash hat, top, overall, bottom, shoe, glove and claw in Item.wz, priced by its level (the sim has no shop rows). */
    private static Map<Integer, Integer> shopEquips() {
        Map<Integer, Integer> out = new java.util.HashMap<>();
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (int type : new int[]{100, 104, 105, 106, 107, 108, 147}) {
            for (int id = type * 10000; id < type * 10000 + 2000; id++) {
                BotGear.Req r = BotItems.exists(id) && !ii.isCash(id) ? BotGear.Req.of(id) : null;
                if (r != null) {
                    out.put(id, 1_000 + 2_000 * r.level() * r.level());
                }
            }
        }
        return out;
    }

    /** His damage wearing what he picked. */
    private static double total(BotGear.Me me, List<Piece> worn, Map<Integer, Piece> pick) {
        List<Piece> now = new ArrayList<>(worn);
        for (Map.Entry<Integer, Piece> e : pick.entrySet()) {
            Piece in = e.getValue().on(e.getKey());
            List<Piece> out = BotGear.displaced(now, in);
            me = me.swap(out, in);
            now.removeAll(out);
            now.add(in);
        }
        return BotGear.score(me).damage();
    }

    @Test
    void aCheapskateBuysOnlyBigUpgradesAndSavesLonger() {
        int cheap = 0, n = 20_000, one = 0;
        for (int id = 1; id <= n; id++) {
            if (BotGear.cheapskate(id)) {
                cheap++;
                one = id;
            }
        }
        assertEquals(10, Math.round(cheap * 100.0 / n), "cheapskates %");
        Piece hat = clean(BAMBOO, 500_000);
        assertTrue(BotGear.best(assassin(), List.of(bandana()), List.of(hat), 5_000_000, one).isEmpty(), "+3 LUK is not worth 500k to him");
        assertTrue(BotGear.best(assassin(), List.of(), List.of(clean(BANDANA, 1_000)), 5_000_000, one).isEmpty(), "and he pays nothing for looks");
        assertEquals(BotGear.CHEAP_TARGET_X, BotGear.targetX(one));
        assertEquals(BotPlan.TARGET_X, BotGear.targetX(0));
    }

    @Test
    void anEmptyArmourSlotGetsACheapPieceForLooks() {
        var me = assassin();
        var pick = BotGear.best(me, List.of(), List.of(clean(1002018, 1_000)), 5_000_000, PLAIN);
        assertEquals(BANDANA, pick.get(-1).id(), "bare head: a cheap hat");
        assertTrue(BotGear.best(me, List.of(), List.of(clean(1002018, 1_000)), 5_000, PLAIN).isEmpty(), "not with nearly no money");
    }
}
