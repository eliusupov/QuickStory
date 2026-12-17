package server.bot;

import client.autoban.AutobanManager;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every bot SpecialMove goes through BotCast: one per cast animation, so the handler's same-timestamp autoban counter never builds up. */
class BotCastTest {
    private static final int MAGIC_GUARD = 2001002;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static OutPacket cast() {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0);
        o.writeInt(MAGIC_GUARD);
        o.writeByte(1);
        return o;
    }

    @Test
    void aBurstInOneMsSendsOneCastAndNeverBuildsTheAutobanCounter() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(-60, 215), new Point(400, 215), MAGIC_GUARD, 1)) {
            s.kit(4000, 1500, 0, 0);
            Field f = AutobanManager.class.getDeclaredField("timestampcounter");
            f.setAccessible(true);
            byte[] counter = (byte[]) f.get(s.bot.getAutobanManager());
            long t0 = BotClock.now() + 10_000;
            assertTrue(BotCast.send(s.bot, cast(), t0));
            assertFalse(BotCast.send(s.bot, cast(), t0), "second cast in the same ms");
            int sent = 1;
            for (long t = t0 + 1; t < t0 + 3_000; t++) {
                assertFalse(BotCast.ready(s.bot, t) && t - t0 < BotCast.GAP_MS);
                sent += BotCast.send(s.bot, cast(), t) ? 1 : 0;
            }
            assertEquals(3_000 / BotCast.GAP_MS, sent);
            assertTrue(counter[4] < 28, "SpecialMove same-timestamp count " + counter[4]);
        }
    }

    @Test
    void aWarriorKeepsNimbleFeetUp() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(-60, 215), new Point(400, 215), 1002, 3)) {
            s.kit(4000, 1500, 0, 0);
            assertTrue(s.run(20_000, () -> s.bot.hasBuffFromSourceid(1002)), "Nimble Feet never cast: " + s.bot.getJob());
        }
    }

    @Test
    void nimbleFeetGoesUpEvenWithMpUnderThePotionLine() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(-60, 215), new Point(400, 215), 1002, 3)) {
            s.kit(4000, 100, 0, 0);
            s.bot.updateHpMp(4000, 20); // a warrior who spent his MP on Power Strike: 10 MP pays for it
            assertTrue(s.run(20_000, () -> s.bot.hasBuffFromSourceid(1002)), "owner: Nimble Feet unless Haste or more speed");
        }
    }
}
