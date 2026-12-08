package server.bot;

import client.Character;

import java.util.Set;

/** The playstyle constants of a bot (behaviour, not game formulas); a class that plays differently gets its own profile from `of`. */
record BotStyle(double hopChance, int hopMinPx, int reactMinMs, int reactSpreadMs, int keepTargetPx, int keepNearPx,
                int lootWaitsPx, int lootDropsPx, int followDist, double humanChance, Set<Integer> excludedSkills) {
    static final BotStyle DEFAULT = new BotStyle(
            0.12, // share of approaches closed with a jump and an air swing
            160, // only worth a jump when the mob is this far away
            150, // human reaction time before the first swing at a new target
            150,
            200, // another mob must be this much nearer before he switches (client mobs walk up to 175 px/s)
            300, // a target this close is kept whoever else is nearer (mobs mill about; swings at what is in reach happen anyway)
            300, // a mob this close is fought before loot off its path
            150, // ... and a pile he is already walking to is left for a mob this close
            60,
            BotFight.HUMAN_CHANCE,
            BotFight.NOT_AUTO_BUFF);

    static BotStyle of(Character chr) {
        return DEFAULT;
    }

    /** Skills he never casts on his own: beginner skills (Recovery, Three Snails, ...) are for beginners, Nimble Feet is everyone's speed buff; plus the profile's own list. */
    boolean excludes(Character chr, int skillId) {
        int base = skillId % 10_000_000;
        return excludedSkills.contains(skillId)
                || base / 10_000 == 0 && base != 1002 && chr.getJob() != null && chr.getJob().getId() % 1000 != 0;
    }
}
