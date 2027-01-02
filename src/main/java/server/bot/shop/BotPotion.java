package server.bot.shop;

import server.bot.fight.BotHit;
import server.StatEffect;
import server.life.Monster;

import java.util.List;
import java.util.Random;

/** When and what the bot drinks: HP line from the hardest hit nearby, MP line from his next casts, the potion that fits the gap. */
public final class BotPotion {
    /** HP floor in percent per job branch (job / 100); smaller pools drink earlier. */
    private static final int WARRIOR_FLOOR = 40;
    private static final int OTHER_FLOOR = 55;

    /** A potion in a USE slot: what it restores at his current max HP / MP. */
    public record Cand(short slot, int hp, int mp) {
    }

    private BotPotion() {
    }

    static int floorPct(int job) {
        return server.bot.JobFamily.branch(job) == 1 ? WARRIOR_FLOOR : OTHER_FLOOR;
    }

    /** Drink below this HP: the class floor, or two of the hardest hits (the one in flight plus the next), never above his max. */
    public static int hpLine(int job, int maxHp, int strongestHit) {
        return (int) Math.min(Math.max(maxHp * (long) floorPct(job) / 100, 2L * strongestHit), maxHp);
    }

    /** Drink below this MP: the cost of the next cast he plans (0 when none), never above his max. */
    public static int mpLine(int castCost, int maxMp) {
        return Math.min(castCost, maxMp);
    }

    /** What a hit takes from HP and MP. */
    public record Taken(int hp, int mp) {
    }

    /** A hit under Magic Guard (TakeDamageHandler.java:294-304): guardPct% comes off MP, what his MP cannot pay falls back on HP. */
    public static Taken guarded(int hit, int guardPct, int mp) {
        int mpLoss = Math.min((int) (hit * (guardPct / 100.0)), mp);
        return new Taken(hit - mpLoss, mpLoss);
    }

    /** The hardest hit one of these mobs (the ones he is fighting) can land on him after defense, from the mob's physical / magic attack. */
    public static int strongestHit(Iterable<Monster> mobs, int wdef, int mdef, int standardPdd, BotHit.Body self) {
        int top = 0;
        for (Monster m : mobs) {
            if (m.isAlive() && !m.getStats().isFriendly()) {
                top = Math.max(top, Math.max(reduced(m.getPADamage(), wdef, standardPdd, m.getLevel(), self, false), reduced(m.getStats().getMADamage(), mdef, standardPdd, m.getLevel(), self, true)));
            }
        }
        return top;
    }

    /** The top roll of BotHit.Hit.damage. */
    public static int reduced(int atk, int def, int standardPdd, int mobLevel, BotHit.Body self, boolean magic) {
        return atk <= 0 ? 0 : new BotHit.Hit(0, atk, magic, 0).damage(def, standardPdd, mobLevel, self, TOP);
    }

    private static final Random TOP = new Random() {
        @Override
        public double nextDouble() {
            return 1;
        }
    };

    public static Cand cand(short slot, StatEffect e, int maxHp, int maxMp) {
        return new Cand(slot, Math.max(e.getHp(), (int) (e.getHpRate() * maxHp)), Math.max(e.getMp(), (int) (e.getMpRate() * maxMp)));
    }

    /**
     * The potion to drink for the gaps, or null: the biggest that wastes nothing, else the smallest.
     * Only potions that restore what is needed; an Elixir (both) only when both are.
     */
    public static Cand pick(List<Cand> have, boolean needHp, boolean needMp, int hpGap, int mpGap) {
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

    /** In danger: the one that gives the most HP, an Elixir too; of equals the smallest. */
    public static Cand strongest(List<Cand> have, int hpGap) {
        Cand best = null;
        for (Cand c : have) {
            int d = best == null ? Math.min(c.hp, hpGap) : Math.min(c.hp, hpGap) - Math.min(best.hp, hpGap);
            if (d > 0 || d == 0 && best != null && c.hp + c.mp < best.hp + best.mp) {
                best = c;
            }
        }
        return best;
    }

    /** Reaction time before the next drink, 0.5-1 s. */
    public static long cooldownMs(Random rnd) {
        return 500 + rnd.nextInt(501);
    }
}
