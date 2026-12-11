package server.bot;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.bot.brain.BotData;

import java.awt.Point;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a tick no longer waits for: the roster lock on a no-op channel change, the database on a notes write. */
class BotTickIoTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void sameChannelChangeDoesNotTakeTheRosterLock() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(0, 215), new Point(0, 215))) {
            CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
            Thread holder = new Thread(() -> {
                synchronized (Bot.class) {
                    held.countDown();
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                }
            });
            holder.start();
            assertTrue(held.await(5, TimeUnit.SECONDS));
            long t0 = System.nanoTime();
            s.self.changeChannel(s.bot.getClient().getChannel());
            long ms = (System.nanoTime() - t0) / 1_000_000;
            release.countDown();
            holder.join();
            assertTrue(ms < 500, "waited " + ms + " ms for the lock");
        }
    }

    @Test
    void aTickThreadsNotesAreReadBackAtOnceAndWrittenInOrder() throws Exception {
        int id = 987654;
        BotData.CACHE.put(id, new String[2]); // no database in a unit test: the cached row stands in for a loaded one
        Thread t = new Thread(() -> {
            BotData.notes(id, "first");
            BotData.notes(id, "second");
            assertEquals("second", BotData.notes(id));
        }, "bot-tick");
        t.start();
        t.join();
        BotData.drain();
        assertEquals("second", BotData.notes(id));
    }

    @Test
    void relationReadOnATickThreadIsNotAWait() throws Exception {
        int[] got = new int[1];
        Thread t = new Thread(() -> got[0] = server.bot.brain.BotRelation.get(1, 424242).score(), "bot-tick");
        long t0 = System.nanoTime();
        t.start();
        t.join();
        assertEquals(0, got[0]);
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 2000);
    }
}
