package server.bot.party;

import org.junit.jupiter.api.Test;

import server.bot.life.BotBurst;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotKpqLobbySpamTest {
    @Test
    void burstsOfThreeToSixLinesThenAPauseWithTheRealLevelAndJob() {
        for (int seed = 0; seed < 20; seed++) {
            Random rnd = new Random(seed);
            BotKpqLobbySpam s = new BotKpqLobbySpam();
            List<Long> at = new ArrayList<>();
            List<String> lines = new ArrayList<>();
            for (long now = 0; now < 900_000; now += 500) {
                if (s.due(now, rnd)) {
                    lines.add(s.say(23, "sin", now, rnd));
                    at.add(now);
                }
            }
            int run = 1, bursts = 0;
            for (int i = 1; i < at.size(); i++) {
                long gap = at.get(i) - at.get(i - 1);
                if (gap < BotBurst.PAUSE_MIN_MS) {
                    run++;
                    assertTrue(run <= BotBurst.MAX_LINES, "seed " + seed + " run " + run);
                } else {
                    assertTrue(run >= BotBurst.MIN_LINES, "seed " + seed + " run " + run);
                    run = 1;
                    bursts++;
                }
            }
            assertTrue(bursts >= 5, "bursts " + bursts);
            for (String l : lines) {
                assertTrue(l.length() <= 40 && !l.contains("%"), l);
            }
            assertTrue(lines.stream().anyMatch(l -> l.contains("23") && l.contains("sin")) || lines.stream().anyMatch(l -> l.contains("21-30")), lines.toString());
        }
    }

    @Test
    void beginnerSaysSo() {
        BotKpqLobbySpam s = new BotKpqLobbySpam();
        Random rnd = new Random(1);
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            all.append(s.say(21, null, i * 100_000L, rnd)).append('|');
        }
        assertTrue(all.indexOf("beginner") >= 0 || all.indexOf("noob") >= 0);
        assertEquals(-1, all.indexOf("null"));
    }
}
