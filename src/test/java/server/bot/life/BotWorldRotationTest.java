package server.bot.life;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.brain.BotData;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rotation on a fake clock with no server: the flat fill, the budget and session logouts, the 36 h rule, one character per account, keepers. */
class BotWorldRotationTest {
    private static final long MIN = BotWorld.MINUTE_MS, HOUR = 60 * MIN;
    private static final int RESIDENTS = BotCreate.ONLINE_MAX * 24 / 23; // the 2400:2300 spare ratio the rotation was built for
    private int nextId = 1_000_000;

    @BeforeEach
    @AfterEach
    void clean() {
        BotWorld.RES.keySet().forEach(BotData.CACHE::remove);
        BotWorld.RES.clear();
    }

    private BotWorld.Res add(int acc, int level) {
        int id = nextId++;
        BotData.CACHE.put(id, new String[2]);
        BotWorld.Res r = new BotWorld.Res(id, acc, "r" + id, 100);
        r.lastLevel = level;
        BotWorld.RES.put(id, r);
        return r;
    }

    /** No server: logins and logouts only flip flags; busy and leashed are fixed per character and minute. */
    private final class Fake implements BotWorld.Port {
        long maxGap, firstCreateAt = Long.MAX_VALUE;
        int logouts, created, alts;
        boolean allSafe;
        long now;
        final Map<Long, Integer> born = new HashMap<>();

        int bornAt(long t) {
            return born.getOrDefault(t, Integer.MAX_VALUE);
        }

        boolean leashedAt(BotWorld.Res r, long t) {
            return !allSafe && Math.floorMod(r.charId * 31L + t / MIN, 50) == 0;
        }

        boolean busyAt(BotWorld.Res r, long t) {
            return !allSafe && Math.floorMod(r.charId * 17L + t / MIN, 20) == 0;
        }

        @Override
        public boolean login(BotWorld.Res r, long t) {
            if (r.pace.offAt > 0) {
                maxGap = Math.max(maxGap, t - r.pace.offAt);
            }
            return true;
        }

        @Override
        public boolean leashed(BotWorld.Res r) {
            return leashedAt(r, now);
        }

        @Override
        public boolean busy(BotWorld.Res r) {
            return busyAt(r, now);
        }

        @Override
        public int logout(BotWorld.Res r, boolean alt) {
            logouts++;
            if (!alt) {
                return 0;
            }
            alts++;
            created++;
            firstCreateAt = Math.min(firstCreateAt, now);
            return add(r.accId, 1).charId;
        }

        @Override
        public int newcomer(boolean fill) {
            created++;
            firstCreateAt = Math.min(firstCreateAt, now);
            born.putIfAbsent(now, nextId);
            return add(nextId, 1).charId;
        }

        @Override
        public void save(BotWorld.Res r) {
            r.savedAt = now;
        }
    }

    @Test
    void fiveShortServerRunsKeepTheWorldFlat() {
        Random rng = new Random(7);
        for (int i = 0; i < RESIDENTS; i++) {
            add(i + 1, 2 + rng.nextInt(58));
        }
        Fake f = new Fake();
        long t0 = 1_800_000_000_000L;
        int[] createdToday = new int[5];
        for (int day = 0; day < 5; day++) {
            LocalDate today = LocalDate.of(2031, 1, 1).plusDays(day);
            long start = t0 + day * 24 * HOUR;
            BotWorld.RES.values().forEach(r -> r.on = false);
            BotWorld.boot(start, today, 0);
            int before = f.created;
            for (int m = 1; m <= 120; m++) {
                f.now = start + m * MIN;
                int out0 = f.logouts;
                BotWorld.rotate(f, f.now, today, rng);
                Map<Integer, Integer> online = new HashMap<>(), played = new HashMap<>();
                Set<Integer> spare = new HashSet<>(), left = new HashSet<>();
                int on = 0;
                for (BotWorld.Res r : BotWorld.RES.values()) {
                    played.merge(r.accId, today.equals(r.pace.day) ? r.pace.playedToday : 0, Integer::sum);
                    if (r.on) {
                        on++;
                        assertEquals(1, online.merge(r.accId, 1, Integer::sum), "two characters of account " + r.accId + " online");
                    }
                }
                if (m > BotCreate.ONLINE_MAX / 500 + 1) { // the boot fill is over by then
                    assertEquals(BotCreate.ONLINE_MAX, on, "online on day " + day + " minute " + m);
                }
                boolean overSafe = false;
                for (BotWorld.Res r : BotWorld.RES.values()) {
                    boolean over = played.get(r.accId) >= BotLife.budgetMin(r.accId, today);
                    if (r.on && r.onSince != f.now && over && r.keepers.isEmpty() && !f.leashedAt(r, f.now) && !f.busyAt(r, f.now) && f.now - r.leashedAt >= 5 * MIN) {
                        overSafe = true;
                    }
                    if (!r.on && !online.containsKey(r.accId) && !over && r.pace.offAt != f.now && r.holdUntil <= f.now && r.charId < f.bornAt(f.now) && !BotWorld.absent(r, today)) {
                        spare.add(r.accId);
                    }
                    if (!r.on && r.pace.offAt == f.now) {
                        left.add(r.accId);
                    }
                }
                spare.removeAll(left);
                if (overSafe && f.logouts - out0 < 40) {
                    assertTrue(spare.isEmpty(), "over budget online while " + spare.size() + " accounts with budget left are offline, day " + day + " minute " + m);
                }
            }
            createdToday[day] = f.created - before;
            assertTrue(createdToday[day] <= BotCreate.DAILY_MAX, "quota");
            BotWorld.RES.values().forEach(r -> assertTrue(f.now - r.pace.offAt <= 48 * HOUR || r.pace.offAt == 0 || r.on, "offline too long"));
        }
        assertTrue(f.maxGap <= 48 * HOUR, "longest offline before a login: " + f.maxGap / HOUR + " h");
        assertTrue(f.firstCreateAt - t0 >= 10 * MIN);
        assertTrue(f.created > 0, "a shortfall should have made characters");
    }

    @Test
    void jobsOnlineKeepTheirShareOfTheRoster() {
        Random rng = new Random(5);
        int[] jobs = {100, 100, 110, 110, 110, 110, 200, 200, 210, 210, 410, 410, 410, 410, 410, 410, 410, 2110, 1310, 0};
        int pool = BotCreate.ONLINE_MAX * 7 / 4;
        for (int i = 0; i < pool; i++) {
            int job = jobs[i % jobs.length];
            add(i + 1, job % 100 == 0 ? 10 + rng.nextInt(20) : 30 + rng.nextInt(40)).job = job;
        }
        Fake f = new Fake();
        LocalDate today = LocalDate.of(2031, 1, 1);
        long start = 1_800_000_000_000L;
        BotWorld.RES.values().forEach(r -> r.pace.offAt = start); // a restart: everyone left just now
        BotWorld.boot(start, today, BotCreate.DAILY_MAX);
        for (int m = 1; m <= 6 * 60; m++) {
            f.now = start + m * MIN;
            BotWorld.rotate(f, f.now, today, rng);
            if (m <= BotCreate.ONLINE_MAX / 500 + 1) {
                continue;
            }
            Map<Integer, Integer> on = new HashMap<>(), all = new HashMap<>();
            BotWorld.RES.values().forEach(r -> {
                all.merge(r.job, 1, Integer::sum);
                on.merge(r.job, r.on ? 1 : 0, Integer::sum);
            });
            int minute = m;
            assertEquals(BotCreate.ONLINE_MAX, on.values().stream().mapToInt(n -> n).sum(), "online at minute " + m);
            all.forEach((job, n) -> assertEquals((double) n / BotWorld.RES.size(), (double) on.get(job) / BotCreate.ONLINE_MAX, 0.02, "job " + job + " at minute " + minute));
        }
    }

    @Test
    void sessionsEndOnlyWhenSafe() {
        BotWorld.Res r = add(1, 50);
        BotWorld.Res spare = add(2, 50);
        Fake f = new Fake();
        LocalDate today = LocalDate.of(2031, 1, 1);
        long t = 1_800_000_000_000L;
        BotWorld.boot(t - HOUR, today, BotCreate.DAILY_MAX);
        f.now = t;
        BotWorld.enter(f, r, t, new Random(1));
        r.sessionEnd = t;
        r.first = false;
        f.allSafe = false;
        int tries = 0;
        while (r.on && tries++ < 100) {
            f.now += MIN;
            BotWorld.rotate(f, f.now, today, new Random(2));
            assertFalse(!r.on && (f.leashedAt(r, f.now) || f.busyAt(r, f.now) || f.now - r.leashedAt < 5 * MIN), "left while leashed or busy");
        }
        assertFalse(r.on);
        assertEquals(f.now, r.pace.offAt);
    }

    @Test
    void keeperStaysSixHoursThenBreaks() {
        BotWorld.Res r = add(1, 50);
        add(2, 50);
        Fake f = new Fake();
        f.allSafe = true;
        LocalDate today = LocalDate.of(2031, 1, 1);
        long t = 1_800_000_000_000L;
        BotWorld.boot(t - HOUR, today, BotCreate.DAILY_MAX);
        r.first = false;
        BotWorld.enter(f, r, t, new Random(1));
        r.keepers.add(99);
        r.sessionEnd = t;
        f.now = t + 5 * HOUR;
        BotWorld.rotate(f, f.now, today, new Random(2));
        assertTrue(r.on);
        f.now = t + 6 * HOUR;
        BotWorld.rotate(f, f.now, today, new Random(2));
        assertFalse(r.on);
        long off = r.holdUntil - f.now;
        assertTrue(off >= 30 * MIN && off <= 60 * MIN, "break " + off / MIN);
    }

    @Test
    void tradesCountTowardFavourite() {
        BotWorld.Res r = add(1, 50);
        BotWorld.traded(r.charId, 5);
        BotWorld.traded(r.charId, 5);
        assertEquals(2, r.pace.trades);
        assertTrue(BotLife.favourite(false, 0, r.pace.trades));
    }
}
