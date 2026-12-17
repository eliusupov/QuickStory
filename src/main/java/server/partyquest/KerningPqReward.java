package server.partyquest;

import client.inventory.InventoryType;
import client.inventory.Item;

import client.Character;
import scripting.AbstractPlayerInteraction;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/** Cloto's prize at the end of Kerning PQ (owner's pool): one roll, two 30% of the time; the Ragged Black Cape comes at most once. */
public final class KerningPqReward {
    static final int BLACK_CAPE = 1102082;
    static final double TWO_ROLLS = 0.30;

    /** Item id and its chance per roll in hundredths of a percent (sum 10000). */
    static final int[][] POOL = {
            {BLACK_CAPE, 300},                                        // Ragged Black Cape 3%
            {1102053, 2000},                                          // Old Raggedy Cape 20%
            {1102079, 1000}, {1102080, 1000}, {1102081, 1000}, {1102083, 1000}, // Ragged red, blue, yellow, green capes
            {2041012, 600}, {2041015, 600}, {2041018, 600}, {2041021, 600},     // cape STR/INT/DEX/LUK 100%
            {2041013, 325}, {2041016, 325}, {2041019, 325}, {2041022, 325}};    // cape STR/INT/DEX/LUK 60%

    private KerningPqReward() {
    }

    /** Copies of `id` one run hands out on average, 0 when it is not a prize. */
    public static double perRun(int id) {
        for (int[] e : POOL) {
            if (e[0] == id) {
                return e[1] / 10000.0 * (1 + TWO_ROLLS);
            }
        }
        return 0;
    }

    static List<Integer> roll(Random rnd) {
        int n = rnd.nextDouble() < TWO_ROLLS ? 2 : 1;
        List<Integer> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(pick(rnd, out.contains(BLACK_CAPE)));
        }
        return out;
    }

    private static int pick(Random rnd, boolean noBlack) {
        int r = rnd.nextInt(10000 - (noBlack ? POOL[0][1] : 0));
        for (int[] e : POOL) {
            if (noBlack && e[0] == BLACK_CAPE) {
                continue;
            }
            if ((r -= e[1]) < 0) {
                return e[0];
            }
        }
        throw new IllegalStateException("pool does not sum to 10000");
    }

    static final int CAPE_SCROLL = 2041012; // STR 100%, then 60%, 10%; INT, DEX, LUK in steps of 3

    /** Owner: a rolled cape scroll is the one of his main stat, at the rate it rolled. */
    static int forStat(int id, int stat) {
        if (id < CAPE_SCROLL || id > CAPE_SCROLL + 11) {
            return id;
        }
        int off = stat == LudiPqReward.INT ? 3 : stat == LudiPqReward.DEX ? 6 : stat == LudiPqReward.LUK ? 9 : 0;
        return CAPE_SCROLL + off + (id - CAPE_SCROLL) % 3;
    }

    /** False when his inventory has no room for what he rolled (Cloto asks him to make room). */
    public static boolean give(Character c) {
        Item w = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        int stat = LudiPqReward.mainStat(c.getJob().getId(), w == null ? 0 : w.getItemId());
        List<Integer> items = roll(ThreadLocalRandom.current()).stream().map(id -> forStat(id, stat)).collect(java.util.stream.Collectors.toList());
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
