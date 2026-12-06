package server.bot;

import server.StatEffect;
import server.life.Monster;

import java.awt.Point;
import java.util.List;
import java.util.Random;

/** When and what the bot drinks: HP line from the hardest hit nearby, MP line from his next casts, the potion that fits the gap. */
final class BotPotion {
    /** HP floor in percent per job branch (job / 100); smaller pools drink earlier. */
    private static final int WARRIOR_FLOOR = 40;
    private static final int OTHER_FLOOR = 55;
    private static final int MAX_LINE_PCT = 85;
    private static final int PLANNED_CASTS = 3;
    private static final int NEAR_X = 300;
    private static final int NEAR_Y = 150;

    /** A potion in a USE slot: what it restores at his current max HP / MP. */
    record Cand(short slot, int hp, int mp) {
    }

    private BotPotion() {
    }

    static int floorPct(int job) {
        return job / 100 == 1 ? WARRIOR_FLOOR : OTHER_FLOOR;
    }

    /** Drink below this HP: the class floor or twice the hardest hit, never above 85% so a weak pool does not chug. */
    static int hpLine(int job, int maxHp, int strongestHit) {
        return (int) Math.min(Math.max(maxHp * (long) floorPct(job) / 100, 2L * strongestHit), maxHp * (long) MAX_LINE_PCT / 100);
    }

    /** Drink below this MP: what his next few planned casts cost (0 when he plans none). */
    static int mpLine(int castCost, int maxMp) {
        return Math.min(PLANNED_CASTS * castCost, maxMp);
    }

    /** The hardest hit a mob near the bot can land on him after defense, from the mob's physical / magic attack. */
    static int strongestHit(Iterable<Monster> mobs, Point pos, int wdef, int mdef) {
        int top = 0;
        for (Monster m : mobs) {
            if (m.isAlive() && !m.getStats().isFriendly() && Math.abs(m.getPosition().x - pos.x) <= NEAR_X && Math.abs(m.getPosition().y - pos.y) <= NEAR_Y) {
                top = Math.max(top, Math.max(reduced(m.getPADamage(), wdef), reduced(m.getStats().getMADamage(), mdef)));
            }
        }
        return top;
    }

    static int reduced(int atk, int def) {
        return atk <= 0 ? 0 : new BotHit.Hit(-1, atk, atk, false, 0).damage(def, null);
    }

    static Cand cand(short slot, StatEffect e, int maxHp, int maxMp) {
        return new Cand(slot, Math.max(e.getHp(), (int) (e.getHpRate() * maxHp / 100)), Math.max(e.getMp(), (int) (e.getMpRate() * maxMp / 100)));
    }

    /**
     * The potion to drink for the gaps, or null: the biggest that wastes nothing, else the smallest.
     * Only potions that restore what is needed; an Elixir (both) only when both are.
     */
    static Cand pick(List<Cand> have, boolean needHp, boolean needMp, int hpGap, int mpGap) {
        Cand fit = null;
        Cand small = null;
        for (Cand c : have) {
            boolean useful = needHp && needMp ? c.hp > 0 || c.mp > 0 : needHp ? c.hp > 0 && c.mp == 0 : needMp && c.mp > 0 && c.hp == 0;
            if (!useful) {
                continue;
            }
            if (c.hp <= hpGap && c.mp <= mpGap && (fit == null || c.hp + c.mp > fit.hp + fit.mp)) {
                fit = c;
            }
            if (small == null || c.hp + c.mp < small.hp + small.mp) {
                small = c;
            }
        }
        return fit != null ? fit : small;
    }

    /** Reaction time before the next drink, 0.5-1 s. */
    static long cooldownMs(Random rnd) {
        return 500 + rnd.nextInt(501);
    }
}
