package server.bot.life;

import client.Character;
import server.bot.shop.BotCoherence;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** A whole spam spell of one bot's real ads as bot_talk lines, for the scenario sims in other packages. */
public final class BotAdSim {
    public static final int STYLES = BotSpam.Style.values().length;

    private BotAdSim() {
    }

    public static List<BotCoherence.Line> spell(Character bot, int style, long seed) {
        Random rng = new Random(seed);
        BotSpam.Spammer s = new BotSpam.Spammer(true, BotSpam.Style.values()[style], 0, rng);
        s.setAds(BotHangout.ads(bot, rng), Long.MAX_VALUE);
        List<BotCoherence.Line> said = new ArrayList<>();
        for (long now = 0; now < s.endAt; now += 500) {
            String say = s.due(now) ? s.say(now, rng) : null;
            if (say != null) {
                said.add(BotCoherence.Line.say(now, "map", say));
            }
        }
        return said;
    }
}
