package server.partyquest;

import client.Character;
import client.QuestStatus;
import scripting.AbstractPlayerInteraction;
import server.quest.Quest;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Arturo's prize at the end of Ludibrium PQ (owner's pool): one roll, two 30% of the time. A roll is a 60% scroll of any weapon type, a
 * 10% one, a 60% armor scroll of any main stat (never by his class), or (once per prize) Altair Earrings. Every 10th clear adds Broken Glasses.
 */
public final class LudiPqReward {
    static final int ALTAIR = 1032060, BROKEN_GLASSES = 1022073;
    static final double TWO_ROLLS = 0.30;
    public static final int GLASSES_EVERY = 10;
    /** Per-character clear counter: the progress string of a quest id Quest.wz does not have, saved with the other quest progress. */
    static final int COUNTER_QUEST = 30113;

    /** Chance per roll in hundredths of a percent (sum 10000): weapon 60%, weapon 10%, armor 60%, Altair. */
    static final int WEAPON_60 = 4500, WEAPON_10 = 900, ARMOR_60 = 4500, JACKPOT = 100;

    /** 60% armor scrolls for STR, DEX, INT and LUK (the Tulcus scroll shop's; no capes, rings or belts). */
    static final int[] ARMOR = {
            2040418, 2040532, 2040931,
            2040029, 2040317, 2040501, 2040625, 2040801,
            2040025, 2040206, 2040301, 2040513, 2040817, 2040919,
            2040321, 2040425, 2040516, 2040924};
    /** Weapon item categories ((id / 10000) % 100): 30-33 1H sword, axe, BW, dagger; 37 wand; 38 staff; 40-44 2H sword, axe, BW, spear, polearm; 45 bow; 46 crossbow; 47 claw; 48 knuckle; 49 gun. */
    static final int[] WEAPONS = {30, 31, 32, 33, 37, 38, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49};

    private LudiPqReward() {
    }

    /** The weapon scroll (60%) of an item category; +1 is its 10% one. */
    static int scroll(int cat) {
        return cat < 40 ? 2043001 + (cat - 30) * 100 : 2044001 + (cat - 40) * 100;
    }

    static List<Integer> roll(Random rnd) {
        int n = rnd.nextDouble() < TWO_ROLLS ? 2 : 1;
        List<Integer> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(pick(rnd, out.contains(ALTAIR)));
        }
        return out;
    }

    private static int pick(Random rnd, boolean noJackpot) {
        int r = rnd.nextInt(10000 - (noJackpot ? JACKPOT : 0));
        if (r < WEAPON_60 + WEAPON_10) {
            return scroll(WEAPONS[rnd.nextInt(WEAPONS.length)]) + (r < WEAPON_60 ? 0 : 1);
        }
        if (r < WEAPON_60 + WEAPON_10 + ARMOR_60) {
            return ARMOR[rnd.nextInt(ARMOR.length)];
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
        List<Integer> items = roll(ThreadLocalRandom.current());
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
