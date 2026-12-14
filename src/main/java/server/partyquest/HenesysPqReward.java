package server.partyquest;

import client.Character;
import scripting.AbstractPlayerInteraction;

import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Tory's prize at the end of Henesys PQ (owner's pool, as Kerning PQ's capes): a Rice Cake toward the hat every time and one roll of a level 10
 * glove or bandana, the plain ones common, the ones with a stat rare. Brown Work Gloves (7 slots) and the Green Bandana (10 slots) are left out.
 */
public final class HenesysPqReward {
    static final int RICE_CAKE = 4001158; // 10 trade for Tory's hat

    /** Item id and its chance in hundredths of a percent (sum 10000). */
    static final int[][] POOL = {
            {1082002, 2000},                                                    // Work Gloves 20%
            {1082150, 1000},                                                    // Grey Work Gloves (+3 DEF, +1 MDEF) 10%
            {1082146, 500}, {1082147, 500}, {1082145, 500}, {1082148, 500},     // Red STR, Blue DEX, Yellow INT, Purple LUK Work Gloves
            {1002019, 2000},                                                    // White Bandana 20%
            {1002393, 500}, {1002394, 500}, {1002080, 500},                     // Pink (speed), Grey (jump), Red (ACC +1) Bandanas
            {1002392, 300},                                                     // Brown Bandana (ACC +5)
            {1002081, 300}, {1002082, 300}, {1002083, 300}, {1002395, 300}};    // Blue STR, Yellow DEX, Black INT, Purple LUK Bandanas

    private HenesysPqReward() {
    }

    static int roll(Random rnd) {
        int r = rnd.nextInt(10000);
        for (int[] e : POOL) {
            if ((r -= e[1]) < 0) {
                return e[0];
            }
        }
        throw new IllegalStateException("pool does not sum to 10000");
    }

    /** False when his inventory has no room (Tory asks him to make room). */
    public static boolean give(Character c) {
        int item = roll(ThreadLocalRandom.current());
        AbstractPlayerInteraction api = c.getAbstractPlayerInteraction();
        if (!api.canHold(RICE_CAKE) || !api.canHold(item)) {
            return false;
        }
        api.gainItem(RICE_CAKE, (short) 1);
        api.gainItem(item, (short) 1);
        return true;
    }
}
