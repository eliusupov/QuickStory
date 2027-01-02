package server.bot.life;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.brain.BotData;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Short breaks on the rotation: a brb line, off for 3 to about 45 minutes, a back line, and the online count stays flat. */
class BotBreakTest {
    private static final long MIN = BotWorld.MINUTE_MS;

    @BeforeEach
    @AfterEach
    void clean() {
        BotWorld.RES.keySet().forEach(BotData.CACHE::remove);
        BotWorld.RES.clear();
    }

    private static final class Fake implements BotWorld.Port {
        long now;
        final Map<Integer, Long> out = new HashMap<>();
        final List<Long> gaps = new ArrayList<>();
        final List<String> lines = new ArrayList<>();

        @Override
        public boolean login(BotWorld.Res r, long t) {
            if (r.back) {
                gaps.add(t - out.get(r.charId));
            }
            return true;
        }

        @Override
        public boolean leashed(BotWorld.Res r) {
            return false;
        }

        @Override
        public boolean busy(BotWorld.Res r) {
            return false;
        }

        @Override
        public int logout(BotWorld.Res r, boolean alt) {
            out.put(r.charId, now);
            return 0;
        }

        @Override
        public int newcomer(boolean fill) {
            return 0;
        }

        @Override
        public void save(BotWorld.Res r) {
            r.savedAt = now;
        }

        @Override
        public void say(BotWorld.Res r, String line) {
            lines.add(line);
        }
    }

    @Test
    void botsTakeShortBreaksAndComeBackWhileTheOnlineCountStaysFlat() {
        Random rng = new Random(11);
        for (int i = 0; i < BotCreate.ONLINE_MAX + 500; i++) {
            int id = 2_000_000 + i;
            BotData.CACHE.put(id, new String[2]);
            BotWorld.Res r = new BotWorld.Res(id, i + 1, "r" + id, 100);
            r.lastLevel = 30;
            BotWorld.RES.put(id, r);
        }
        Fake f = new Fake();
        LocalDate today = LocalDate.of(2031, 1, 1);
        long start = 1_800_000_000_000L;
        BotWorld.boot(start, today, 0);
        for (int m = 1; m <= 150; m++) {
            f.now = start + m * MIN;
            BotWorld.rotate(f, f.now, today, rng);
            if (m > BotCreate.ONLINE_MAX / 500) { // the boot fill is over by then
                assertEquals(BotCreate.ONLINE_MAX, BotWorld.RES.values().stream().filter(r -> r.on).count(), "online at minute " + m);
            }
        }
        assertTrue(f.gaps.size() > 50, "returns " + f.gaps.size());
        assertTrue(f.gaps.stream().allMatch(g -> g >= BotBreak.MIN_MIN * MIN && g <= (BotBreak.MAX_MIN + 15) * MIN), "gaps " + f.gaps.stream().mapToLong(g -> g / MIN).summaryStatistics());
        assertTrue(f.lines.stream().anyMatch(l -> l.contains("brb")) && f.lines.stream().anyMatch(l -> l.startsWith("back") || l.contains("bk")), "both lines said");
        assertTrue(BotWorld.RES.values().stream().noneMatch(r -> r.on && r.back), "nobody online is still marked as returning");
    }
}
