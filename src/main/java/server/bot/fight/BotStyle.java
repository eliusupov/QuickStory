package server.bot.fight;

import client.Character;

import java.util.Set;

/** The playstyle constants of a bot (behaviour, not game formulas); a class that plays differently gets its own profile from `of`. */
public record BotStyle(double hopChance, int hopMinPx, int reactMinMs, int reactSpreadMs, int keepTargetPx, int keepNearPx,
                int lootWaitsPx, int lootDropsPx, int followDist, double humanChance, Set<Integer> excludedSkills) {
    public static final BotStyle DEFAULT = new BotStyle(
            0.12, // share of approaches closed with a jump and an air swing
            160, // only worth a jump when the mob is this far away
            150, // human reaction time before the first swing at a new target
            150,
            60, // another mob must be this much nearer before he switches
            60, // a target this close is kept whoever else is nearer
            200, // a mob this close is fought before loot off its path (owner: loot ~50% more between fights)
            100, // ... and a pile he is already walking to is left for a mob this close
            60,
            BotFight.HUMAN_CHANCE,
            BotFight.NOT_AUTO_BUFF);

    public static BotStyle of(Character chr) {
        return DEFAULT;
    }

    /** Skills he never casts on his own: beginner skills (Recovery, Three Snails, ...) are for beginners, Nimble Feet is everyone's speed buff; plus the profile's own list. */
    boolean excludes(Character chr, int skillId) {
        return excludedSkills.contains(skillId)
                || server.bot.JobFamily.beginner(skillId / 10_000) && skillId % 10_000 != 1002 && chr.getJob() != null && !server.bot.JobFamily.beginner(chr.getJob().getId());
    }
}
