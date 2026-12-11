package server.bot.shop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;
import server.bot.fight.BotHit;
import server.bot.life.BotBuild;
import server.bot.shop.BotGear.Piece;
import server.bot.shop.BotGear.Stats;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A standard assassin spends just the DEX the shop gear of his level asks and with it buys the claw and clothes of that level; a dexless one stays at 25. Real Item.wz requirements. */
@Tag("sim")
class BotGearApSimTest {
    private static final int DEX = 128;
    private static final int[] SHOP = {1472000, 1472001, 1472004, 1472007, 1472008, 1472011, 1472014,
            1002107, 1002127, 1002146, 1002171, 1002176, 1040031, 1040034, 1040042, 1040048, 1040057, 1040061, 1040082,
            1060021, 1060024, 1060031, 1060037, 1060043, 1060050, 1060071, 1072070, 1072028, 1072022};
    private static List<BotGear.Cand> cands;
    private BotSim sim;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @BeforeEach
    void open() throws Exception {
        sim = new BotSim(true, 103000000, new java.awt.Point(0, 0), new java.awt.Point(0, 0), client.Job.THIEF, 25);
        cands = new ArrayList<>();
        for (int id : SHOP) {
            BotGear.Req r = BotGear.Req.of(id);
            cands.add(new BotGear.Cand(BotGear.slotOf(id), r.level(), r.str(), r.dex(), r.intl(), r.luk()));
        }
    }

    @AfterEach
    void close() throws Exception {
        sim.close();
    }

    /** From level 10 (DEX 25, LUK 30) five AP a level, the way spend() hands them out; gear false = the build's own 1-in-5 rule. */
    private static int[] walk(int to, int cap, boolean gear) {
        var b = BotBuild.branch(410, 0);
        int dex = 25, luk = 30;
        for (int level = 11; level <= to; level++) {
            int need = gear ? BotGear.secNeed(cands, level, 512, DEX, luk, cap) : -1;
            for (int ap = 0; ap < 5; ap++) {
                if (BotBuild.nextAp(b, luk, dex, level, cap, need) == DEX) {
                    dex++;
                } else {
                    luk++;
                }
            }
        }
        return new int[]{dex, luk};
    }

    @Test
    void aStandardAssassinHasTheDexOfTheClawAndClothesOfHisLevel() {
        for (int level : new int[]{20, 25, 30, 35}) {
            assertTrue(walk(level, 70, true)[0] >= Math.min(70, 2 * level), "DEX 2 x level for the claw and clothes of level " + level + ": " + walk(level, 70, true)[0]);
        }
        assertEquals(70, walk(35, 70, true)[0]);
        assertEquals(70, walk(45, 70, true)[0], "the build's cap holds");
        assertTrue(walk(25, 70, false)[0] < 40, "the 1-in-5 rule left him under the level 20 claw: " + walk(25, 70, false)[0]);
    }

    @Test
    void aDexlessAssassinStaysAtTheAdvanceMinimum() {
        assertEquals(25, walk(35, 25, true)[0]);
    }

    @Test
    void withThatDexHeBuysTheClawAndTheClothesOfHisLevel() {
        for (int[] at : new int[][]{{25, 1472007}, {30, 1472008}, {35, 1472011}}) {
            int[] st = walk(at[0], 70, true);
            var me = new BotGear.Me(410, at[0], 0, 1472061, 0, BotHit.standardPdd(410, at[0]), new Stats(4, st[0], 4, st[1], 11, 0, 0, 0, 0, 0), BotGear.atLevel(at[0]));
            List<Piece> offers = new ArrayList<>();
            for (int id : SHOP) {
                BotGear.Req r = BotGear.Req.of(id);
                var e = (client.inventory.Equip) server.ItemInformationProvider.getInstance().getEquipById(id);
                var p = new Piece(id, BotGear.slotOf(id), Stats.of(e), e.getUpgradeSlots(), 0, 0, 10_000, false, e);
                if (BotGear.canWear(me, r, id)) {
                    offers.add(p);
                }
            }
            var pick = BotGear.best(me, List.of(new Piece(1472061, -11, new Stats(0, 0, 0, 0, 11, 0, 0, 0, 0, 0), 7, 0, 0, 0, false, null)), offers, 1_000_000);
            assertEquals(at[1], pick.get(-11).id(), "claw at " + at[0] + " with DEX " + st[0]);
            assertTrue(pick.containsKey(-5) && pick.containsKey(-6) && pick.containsKey(-7), "a top, bottom and shoes of his level: " + pick.keySet());
        }
    }
}
