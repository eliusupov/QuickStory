package server.bot.life;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotMapLearnTest {
    @Test
    void aMapThatUnderdeliveredScoresBelowOneAndTrustGrowsWithSamples() {
        Map<Integer, BotMapLearn.Row> rows = new HashMap<>();
        double[] same = {10, 0}; // both maps were predicted to pay the same exp per swing
        rows.put(1, new BotMapLearn.Row(1, 1000, 0, same[0], 0)); // paid 1000 exp an hour
        rows.put(2, new BotMapLearn.Row(1, 100, 0, same[0], 0)); // crowded: a tenth of it
        assertEquals(1, BotMapLearn.factor(rows, 3, 0.2), "a map he never trained on keeps its prediction");
        double good = BotMapLearn.factor(rows, 1, 0), bad = BotMapLearn.factor(rows, 2, 0);
        assertTrue(good > 1 && bad < 1, good + " vs " + bad);
        rows.put(2, new BotMapLearn.Row(9, 100, 0, same[0], 0));
        assertTrue(BotMapLearn.factor(rows, 2, 0) < bad, "more samples, more trust");
        assertEquals(1, BotMapLearn.factor(Map.of(7, new BotMapLearn.Row(5, 50, 0, 10, 0)), 7, 0), 1e-9, "one map alone has nothing to be compared with");
    }

    @Test
    void anEwmaMovesTowardTheNewRateAndTheRowsSurviveTheNotesLine() {
        BotMapLearn.Row r = BotMapLearn.update(new BotMapLearn.Row(1, 100, 10, 5, 1), 200, 30, new double[]{7, 3});
        assertEquals(2, r.n());
        assertEquals(150, r.exp(), 1e-9);
        Map<Integer, BotMapLearn.Row> back = BotMapLearn.decode(BotMapLearn.encode(Map.of(104040000, r)));
        assertEquals(r, back.get(104040000));
    }
}
