package server.bot.life;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BotLifeShareSimTest {
    private static final int BOTS = 2000, HOURS = 4;

    private static double[] share(double needChance, Random r) {
        double[] minutes = new double[BotLife.Activity.values().length];
        for (int id = 1; id <= BOTS; id++) {
            BotLife.Type t = BotLife.type(id);
            boolean merchant = id % 12 == 0; // about 8%
            boolean worthy = r.nextDouble() < 0.6;
            for (double now = 0; now < HOURS * 60; ) {
                boolean need = r.nextDouble() < needChance;
                BotLife.Activity a = BotLife.next(t, new BotLife.State(need && r.nextBoolean(), need, worthy, merchant), r);
                int lo = a == BotLife.Activity.FMSHOP ? BotWorld.FMSHOP_MIN_MIN : BotLife.ACTIVITY_MIN_MIN;
                int hi = a == BotLife.Activity.FMSHOP ? BotWorld.FMSHOP_MAX_MIN : BotLife.ACTIVITY_MAX_MIN;
                int d = lo + r.nextInt(hi - lo + 1);
                minutes[a.ordinal()] += d;
                now += d;
            }
        }
        double total = 0;
        for (double m : minutes) {
            total += m;
        }
        for (int i = 0; i < minutes.length; i++) {
            minutes[i] /= total;
        }
        return minutes;
    }

    @Test
    void residentsTrainMostOfTheTimeWhenNeedsAreRare() {
        double[] s = share(0.10, new Random(7));
        double train = s[BotLife.Activity.TRAIN.ordinal()];
        assertTrue(train >= 0.50, "train " + train);
        assertTrue(s[BotLife.Activity.TOWN.ordinal()] + s[BotLife.Activity.AFK.ordinal()] + s[BotLife.Activity.FMSHOP.ordinal()] >= 0.15, "towns and the Free Market stay lively");
    }
}
