package server.bot.shop;

import client.inventory.Equip;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.ItemInformationProvider;
import server.bot.fight.BotHit;
import server.bot.shop.BotGear.Lift;
import server.bot.shop.BotGear.Piece;
import server.bot.shop.BotGear.Stats;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real Item.wz stats and scrolls, real mobs of his level: what a thief or mage buys and wears when every slot counts for what it can become. */
@Tag("sim")
class BotThiefGearSimTest {
    private static final int STARTER = 1472061, CLAW_LV25 = 1472007, CLAW_ATT_60 = 2044701, EARRING_INT_60 = 2040301, EARRING = 1032004, AVENGER = 1051007;
    private static final long CLAW_SCROLL = 70_000, EARRING_SCROLL = 100_000;

    private server.bot.BotSim sim;

    @BeforeAll
    static void init() {
        server.bot.BotSim.initOnce();
    }

    @org.junit.jupiter.api.BeforeEach
    void open() throws Exception {
        sim = new server.bot.BotSim(true, 103000000, new java.awt.Point(0, 0), new java.awt.Point(0, 0), client.Job.THIEF, 25);
    }

    @org.junit.jupiter.api.AfterEach
    void close() throws Exception {
        sim.close();
    }

    private static Piece clean(int id, long price, Lift lift) {
        Equip e = (Equip) ItemInformationProvider.getInstance().getEquipById(id);
        return new Piece(id, BotGear.slotOf(id), Stats.of(e), e.getUpgradeSlots(), 0, 0, price, false, e, lift);
    }

    private static Piece worn(int id, int slot, Stats st, int slots) {
        return new Piece(id, slot, st, slots, 0, 0, 0, false, null);
    }

    private static Stats att(int watk) {
        return new Stats(0, 0, 0, 0, watk, 0, 0, 0, 0, 0);
    }

    /** A level 25 rogue: STR 4, DEX 50 (a claw of his level asks 50), LUK 130, the starter claw 7/7 scrolled to 22 (it swings at speed 6, the level 25 claw at 3). */
    private static BotGear.Me rogue() {
        return new BotGear.Me(400, 25, 0, STARTER, 0, BotHit.standardPdd(400, 25), new Stats(4, 50, 4, 130, 22, 0, 0, 0, 0, 0), BotGear.atLevel(25));
    }

    @Test
    void aCleanClawIsBoughtOnlyWhenItBeatsTheScrolledStarterAsItIs() {
        Piece starter = worn(STARTER, -11, att(22), 0);
        Piece claw = clean(CLAW_LV25, 21_000, Lift.NONE);
        assertEquals(7, claw.slots());
        assertTrue(BotGear.best(rogue(), List.of(starter), List.of(claw), 1_000_000).isEmpty(), "a faster 16 attack against 22: no upgrade");

        BotScrolls.Scroll s = BotScrolls.scroll(CLAW_ATT_60);
        assertNotNull(s);
        Lift lift = BotGear.lift(claw.slots(), s, CLAW_SCROLL);
        assertTrue(lift.gain().watk() >= 8, "7 slots x 60% x +2 attack, rounded: " + lift);
        Piece ready = clean(CLAW_LV25, 21_000, lift);
        assertTrue(BotGear.best(rogue(), List.of(starter), List.of(ready), 1_000_000).isEmpty(), "better only once scrolled: not bought, it would sit in his bag");
        var lessScrolled = new BotGear.Me(400, 25, 0, STARTER, 0, BotHit.standardPdd(400, 25), new Stats(4, 50, 4, 130, 18, 0, 0, 0, 0, 0), BotGear.atLevel(25));
        assertEquals(claw, BotGear.best(lessScrolled, List.of(worn(STARTER, -11, att(18), 0)), List.of(claw), 1_000_000).get(-11), "owner: the speed 3 claw at 16 out-damages the speed 6 starter at 18");
        assertTrue(BotGear.best(lessScrolled, List.of(worn(STARTER, -11, att(18), 0)), List.of(claw), 20_000).isEmpty(), "and he must be able to pay the claw");
    }

    @Test
    void anUnscrolledStarterIsReplacedByTheNextClawWithTheSameSlots() {
        Piece starter = worn(STARTER, -11, att(11), 7);
        Piece claw = clean(CLAW_LV25, 21_000, Lift.NONE);
        var me = new BotGear.Me(400, 25, 0, STARTER, 0, BotHit.standardPdd(400, 25), new Stats(4, 50, 4, 130, 11, 0, 0, 0, 0, 0), BotGear.atLevel(25));
        assertEquals(claw, BotGear.best(me, List.of(starter), List.of(claw), 1_000_000).get(-11));
    }

    @Test
    void aCleanEarringIsWorthItsScrollsToAMage() {
        assertEquals(-4, BotGear.slotOf(EARRING));
        assertEquals(-2, BotGear.slotOf(1012000));
        assertEquals(-3, BotGear.slotOf(1022000));
        assertEquals(-17, BotGear.slotOf(1122001));
        assertEquals(-50, BotGear.slotOf(1132012));
        var mage = new BotGear.Me(210, 30, 0, 1372000, 0, BotHit.standardPdd(210, 30), new Stats(4, 20, 150, 30, 0, 60, 0, 0, 0, 0), BotGear.atLevel(30));
        Piece bare = clean(EARRING, 7_000, Lift.NONE);
        assertTrue(BotGear.best(mage, List.of(), List.of(bare), 1_000_000).isEmpty(), "no stats and no scroll: nothing to gain");
        BotScrolls.Scroll s = BotScrolls.scroll(EARRING_INT_60);
        assertNotNull(s);
        assertEquals(5, bare.slots());
        Piece earring = clean(EARRING, 7_000, BotGear.lift(bare.slots(), s, EARRING_SCROLL));
        assertEquals(earring, BotGear.best(mage, List.of(), List.of(earring), 1_000_000).get(-4));
    }

    @Test
    void beltPendantAndMedalWithOnlyDefenseAreNotWorn() {
        var thief = new BotGear.Me(410, 40, 0, STARTER, 0, BotHit.standardPdd(410, 40), new Stats(4, 80, 4, 200, 30, 0, 60, 30, 0, 0), BotGear.atLevel(40));
        Piece medal = clean(1142000, 1, Lift.NONE);
        assertEquals(medal, BotGear.best(thief, List.of(), List.of(medal), 1_000_000).get(-49), "the medal's +1 all stats count");
        for (int id : new int[]{1132012, 1122001}) {
            Piece p = clean(id, 1, Lift.NONE);
            assertNull(BotGear.best(thief, List.of(), List.of(p), 1_000_000).get(BotGear.slotOf(id)), "owner: defense is worth nothing: " + id);
        }
    }

    @Test
    void ringsFillTheFourRingSlotsWithTheBestDistinctOnes() {
        var thief = new BotGear.Me(410, 40, 0, STARTER, 0, BotHit.standardPdd(410, 40), new Stats(4, 80, 4, 200, 30, 0, 60, 30, 0, 0), BotGear.atLevel(40));
        List<Piece> offers = List.of(clean(1112405, 1, Lift.NONE), clean(1112414, 1, Lift.NONE), clean(1112408, 1, Lift.NONE), clean(1112407, 1, Lift.NONE), clean(1112413, 1, Lift.NONE));
        var pick = BotGear.best(thief, List.of(), offers, 1_000_000);
        assertEquals(4, pick.size(), "four rings: " + pick.keySet());
        assertTrue(pick.keySet().containsAll(java.util.Arrays.stream(BotGear.RING_SLOTS).boxed().toList()));
        assertEquals(4, pick.values().stream().map(Piece::id).distinct().count(), "no ring twice");
        assertTrue(pick.values().stream().anyMatch(p -> p.id() == 1112405), "the best ring is in");
        var worn = List.of(new Piece(1112405, -12, Stats.of((Equip) ItemInformationProvider.getInstance().getEquipById(1112405)), 0, 0, 0, 0, false, null));
        var next = BotGear.best(thief, worn, offers, 1_000_000);
        assertTrue(!next.containsKey(-12) && next.size() == 3, "the worn ring stays, three free slots fill: " + next.keySet());
    }

    @Test
    void aThiefWithTheStatsBuysTheAvengerOverallForItsDefence() {
        var thief = new BotGear.Me(410, 35, 0, STARTER, 0, BotHit.standardPdd(410, 35), new Stats(4, 70, 4, 180, 25, 0, 14 + 12, 0, 0, 0), BotGear.atLevel(35));
        List<Piece> worn = List.of(worn(1040034, -5, new Stats(0, 0, 0, 0, 0, 0, 14, 0, 0, 0), 0), worn(1060024, -6, new Stats(0, 0, 0, 0, 0, 0, 12, 0, 0, 0), 0));
        Piece overall = clean(AVENGER, 111_000, Lift.NONE);
        assertEquals(-5, overall.slot());
        assertEquals(overall, BotGear.best(thief, worn, List.of(overall), 1_000_000).get(-5));
        assertNull(BotGear.best(thief, worn, List.of(overall), 50_000).get(-5), "not at 111k with 50k");
    }
}
