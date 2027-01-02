package server.partyquest;

import client.Character;
import scripting.AbstractPlayerInteraction;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Minerva's prize at the end of Orbis PQ (owner's pool): one roll, two 30% of the time. A roll is mostly a 60% or 30% attack scroll of any weapon
 * type, else a level 50, 60 or 70 weapon of any class (the lower the likelier), and 2% of the prizes hold a Pink Adventurer Cape.
 */
public final class OrbisPqReward {
    static final int PINK_CAPE = 1102041;
    static final double TWO_ROLLS = 0.30;

    /** Chance per roll in hundredths of a percent (sum 10000). The cape's: 2% of the prizes over 1.3 rolls each. */
    static final int SCROLL_60 = 4000, SCROLL_30 = 2646, WEAPON_50 = 1800, WEAPON_60 = 950, WEAPON_70 = 450, CAPE = 154;

    /** The ordinary weapons of each type at 50, 60 and 70 (Character.wz reqLevel; no Maple, event or quest ones). No staff and no common wand has just these levels: theirs are the nearest (55, 65; 68). */
    static final int[][][] WEAPONS = {
            {{1302010}, {1312008}, {1322017}, {1332003, 1332016}, {1372011}, {1382006}, {1402003}, {1412003}, {1422005}, {1432004}, {1442005}, {1452008}, {1462007},
                    {1472018, 1472019, 1472020, 1472021}, {1482007}, {1492007}},
            {{1302011}, {1312009}, {1322018}, {1332015, 1332017}, {1372008}, {1382007}, {1402011}, {1412007}, {1422009}, {1432006}, {1442010}, {1452004}, {1462008},
                    {1472022, 1472023, 1472024, 1472025}, {1482008}, {1492008}},
            {{1302012}, {1312010}, {1322019}, {1332018, 1332019}, {1372015}, {1402012}, {1412008}, {1422010}, {1432007}, {1442008}, {1452009, 1452010, 1452011}, {1462009},
                    {1472026, 1472027, 1472028, 1472029}, {1482009}, {1492009}}};

    private OrbisPqReward() {
    }

    /** The 30% attack scroll of a weapon type: 4 after its 60% one, a knuckle's and a gun's 3 after. */
    static int scroll30(int type) {
        return LudiPqReward.scroll(type) + (type >= 48 ? 3 : 4);
    }

    static List<Integer> roll(Random rnd) {
        int n = rnd.nextDouble() < TWO_ROLLS ? 2 : 1;
        List<Integer> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(pick(rnd, out.contains(PINK_CAPE)));
        }
        return out;
    }

    private static int pick(Random rnd, boolean noCape) {
        int r = rnd.nextInt(10000 - (noCape ? CAPE : 0));
        if (r < SCROLL_60 + SCROLL_30) {
            int type = LudiPqReward.WEAPONS[rnd.nextInt(LudiPqReward.WEAPONS.length)];
            return r < SCROLL_60 ? LudiPqReward.scroll(type) : scroll30(type);
        }
        r -= SCROLL_60 + SCROLL_30;
        if (r >= WEAPON_50 + WEAPON_60 + WEAPON_70) {
            return PINK_CAPE;
        }
        int[][] tier = WEAPONS[r < WEAPON_50 ? 0 : r < WEAPON_50 + WEAPON_60 ? 1 : 2];
        int[] type = tier[rnd.nextInt(tier.length)];
        return type[rnd.nextInt(type.length)];
    }

    /** False when his inventory has no room for what he rolled (Minerva asks him to make room). */
    public static boolean give(Character c) {
        List<Integer> items = roll(ThreadLocalRandom.current());
        AbstractPlayerInteraction api = c.getAbstractPlayerInteraction();
        if (!api.canHoldAll(new ArrayList<>(items))) {
            return false;
        }
        for (int id : items) {
            api.gainItem(id, (short) 1);
        }
        return true;
    }
}
