package server.partyquest;

import client.Character;
import client.QuestStatus;
import client.inventory.InventoryType;
import client.inventory.Item;
import scripting.AbstractPlayerInteraction;
import server.quest.Quest;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Arturo's prize at the end of Ludibrium PQ (owner's pool): one roll, two 30% of the time. A roll is a 60% scroll for the player's weapon, the
 * 10% one of that weapon, a 60% armor scroll for his main stat, or (once per prize) Altair Earrings. Every 10th clear adds Broken Glasses.
 */
public final class LudiPqReward {
    static final int ALTAIR = 1032060, BROKEN_GLASSES = 1022073;
    static final double TWO_ROLLS = 0.30;
    public static final int GLASSES_EVERY = 10;
    /** Per-character clear counter: the progress string of a quest id Quest.wz does not have, saved with the other quest progress. */
    static final int COUNTER_QUEST = 30113;

    /** Chance per roll in hundredths of a percent (sum 10000): weapon 60%, weapon 10%, armor 60%, Altair. */
    static final int WEAPON_60 = 4500, WEAPON_10 = 900, ARMOR_60 = 4500, JACKPOT = 100;

    static final int STR = 0, DEX = 1, INT = 2, LUK = 3;
    /** 60% armor scrolls per main stat (the Tulcus scroll shop's; no capes, rings or belts). */
    static final int[][] ARMOR = {
            {2040418, 2040532, 2040931},
            {2040029, 2040317, 2040501, 2040625, 2040801},
            {2040025, 2040206, 2040301, 2040513, 2040817, 2040919},
            {2040321, 2040425, 2040516, 2040924}};

    private LudiPqReward() {
    }

    /** Weapon item categories ((id / 10000) % 100) of the jobs: 30-33 1H sword, axe, BW, dagger; 37 wand; 38 staff; 40-44 2H sword, axe, BW, spear, polearm; 45 bow; 46 crossbow; 47 claw; 48 knuckle; 49 gun. */
    static int[] weapons(int job) {
        switch (job / 100) {
            case 11: return new int[]{30, 40};   // Dawn Warrior: swords
            case 13: return new int[]{45};       // Wind Archer: bow
            case 14: return new int[]{47};       // Night Walker: claw
            case 15: return new int[]{48};       // Thunder Breaker: knuckle
            case 21: return new int[]{44};       // Aran: polearm
            default: break;
        }
        int niche = job % 1000 / 100, second = job % 1000 / 10;
        return switch (niche) {
            case 1 -> second == 11 ? new int[]{30, 31, 40, 41} : second == 12 ? new int[]{30, 32, 40, 42} : second == 13 ? new int[]{43, 44} : new int[]{30, 31, 32, 40, 41, 42, 43, 44};
            case 2 -> new int[]{37, 38};
            case 3 -> second == 31 ? new int[]{45} : second == 32 ? new int[]{46} : new int[]{45, 46};
            case 4 -> second == 41 ? new int[]{47} : second == 42 ? new int[]{33} : new int[]{47, 33};
            case 5 -> second == 51 ? new int[]{48} : second == 52 ? new int[]{49} : new int[]{48, 49};
            default -> new int[]{30, 31, 32, 33};
        };
    }

    /** His main stat: STR, DEX, INT or LUK; a first-job pirate by weapon (gun DEX, else STR). */
    static int mainStat(int job, int weaponId) {
        return switch (job % 1000 / 100) {
            case 2 -> INT;
            case 3 -> DEX;
            case 4 -> LUK;
            case 5 -> job % 1000 / 10 == 52 || job % 1000 / 10 == 50 && weaponCat(weaponId) == 49 ? DEX : STR;
            default -> STR;
        };
    }

    static int weaponCat(int itemId) {
        return itemId / 10000 % 100;
    }

    /** The weapon scroll (60%) of an item category; +1 is its 10% one. */
    static int scroll(int cat) {
        return cat < 40 ? 2043001 + (cat - 30) * 100 : 2044001 + (cat - 40) * 100;
    }

    /** The scrolls of one roll: `weaponId` is what he wields (0 for none). */
    static List<Integer> roll(Random rnd, int job, int weaponId) {
        int n = rnd.nextDouble() < TWO_ROLLS ? 2 : 1;
        List<Integer> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(pick(rnd, job, weaponId, out.contains(ALTAIR)));
        }
        return out;
    }

    private static int pick(Random rnd, int job, int weaponId, boolean noJackpot) {
        int r = rnd.nextInt(10000 - (noJackpot ? JACKPOT : 0));
        if (r < WEAPON_60 + WEAPON_10) {
            int[] types = weapons(job);
            int cat = weaponCat(weaponId);
            boolean wields = false;
            for (int t : types) {
                wields |= t == cat;
            }
            cat = wields ? cat : types[rnd.nextInt(types.length)];
            return scroll(cat) + (r < WEAPON_60 ? 0 : 1);
        }
        if (r < WEAPON_60 + WEAPON_10 + ARMOR_60) {
            int[] a = ARMOR[mainStat(job, weaponId)];
            return a[rnd.nextInt(a.length)];
        }
        return ALTAIR;
    }

    private static QuestStatus counter(Character c) {
        return c.getQuest(Quest.getInstance(COUNTER_QUEST));
    }

    /** Clears he has been paid for (0 for none). */
    public static int clears(Character c) {
        String s = counter(c).getProgress(0);
        return s.isEmpty() ? 0 : Integer.parseInt(s);
    }

    /** The clear he is about to be paid for, counted toward the next Broken Glasses: 1..GLASSES_EVERY. */
    public static int progress(Character c) {
        return clears(c) % GLASSES_EVERY + 1;
    }

    /** False when his inventory has no room for what he rolled (Arturo asks him to make room); the clear counts only once paid. */
    public static boolean give(Character c) {
        Item w = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        List<Integer> items = roll(ThreadLocalRandom.current(), c.getJob().getId(), w == null ? 0 : w.getItemId());
        int done = clears(c) + 1;
        if (done % GLASSES_EVERY == 0) {
            items.add(BROKEN_GLASSES);
        }
        AbstractPlayerInteraction api = c.getAbstractPlayerInteraction();
        if (!api.canHoldAll(new ArrayList<>(items))) {
            return false;
        }
        for (int id : items) {
            api.gainItem(id, (short) 1);
        }
        counter(c).setProgress(0, Integer.toString(done));
        return true;
    }
}
