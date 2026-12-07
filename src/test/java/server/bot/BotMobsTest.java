package server.bot;

import client.Character;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.life.Monster;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The server plays the controller client for mobs the bot leads aggro on (v84: only the attacker's client knocks a mob back). Map 100020000 ground platform, Pig. */
class BotMobsTest {
    private static final int MAP = 100020000;
    private static final int PIG = 1210100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static void ticks(BotSim s, int n) {
        for (int i = 0; i < n; i++) {
            BotClock.advance(BotMobs.STEP_MS);
            BotMobs.tick(s.bot, BotClock.now());
        }
    }

    private static List<byte[]> moves(BotSim s) {
        synchronized (s.ownerClient) {
            return s.ownerClient.got.stream().filter(p -> BotSim.opcode(p) == SendOpcode.MOVE_MONSTER.getValue()).toList();
        }
    }

    @Test
    void botLedMobIsServerDrivenAndKnockedBackTheClientDistance() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Character owner = s.player(2, new Point(150, 215));
            Monster m = s.mob(PIG, 40, 215);
            m.aggroSwitchController(owner, false);
            assertSame(owner, m.getController());
            m.aggroMonsterDamage(s.bot, 10);
            assertNull(m.getController());
            assertTrue(m.isBotDriven());
            assertTrue(BotMobs.drives(m));

            BotMobs.tick(s.bot, BotClock.now());
            int x0 = m.getPosition().x;
            int anim = m.getStats().getAnimationTime("hit1");
            BotMobs.hit(m, 6, s.bot.getPosition().x, BotClock.now());
            int steps = 0;
            double v = BotMobs.KB_VX;
            double expect = 0;
            double decel = BotMobs.KB_PARAM / BotMobs.DECEL_DIV * BotMobs.STEP_MS / 1000.0;
            for (long left = anim; left > 0 && v > 0; left -= BotMobs.STEP_MS, steps++) {
                double nv = Math.max(0, v - decel);
                expect += (v + nv) * BotMobs.STEP_MS * 0.0005;
                v = nv;
            }
            ticks(s, steps);
            assertEquals(expect, m.getPosition().x - x0, 1.5, "knockback px (v 130, decel 40000/100, 30 ms chunks, hit1 " + anim + " ms)");
            assertTrue(m.getPosition().x > x0, "thrown away from the bot");

            ticks(s, 2 * BotMobs.REPORT_MS / BotMobs.STEP_MS);
            List<byte[]> sent = moves(s);
            assertFalse(sent.isEmpty(), "the server reports the path like a controller would");
            for (byte[] p : sent) {
                int body = p.length - 25; // opcode, oid, 5 flag bytes, option, 8 extras, start pos
                assertEquals(0, (body - 1) % 14);
                assertEquals((body - 1) / 14, p[25]);
            }
        }
    }

    @Test
    void ownerLedMobStaysClientControlledUntilTheBotLeads() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Character owner = s.player(2, new Point(150, 215));
            Monster m = s.mob(PIG, 40, 215);
            m.aggroSwitchController(owner, false);
            Point at = new Point(m.getPosition());
            BotMobs.hit(m, 6, 0, BotClock.now());
            ticks(s, 40);
            assertSame(owner, m.getController());
            assertFalse(m.isBotDriven());
            assertEquals(at, m.getPosition());
            assertTrue(moves(s).isEmpty());
        }
    }

    @Test
    void controlReturnsToARealPlayerWhenTheBotLetsGo() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Character owner = s.player(2, new Point(150, 215));
            Monster m = s.mob(PIG, 40, 215);
            m.aggroSwitchController(owner, false);
            m.aggroMonsterDamage(s.bot, 10);
            assertTrue(BotMobs.drives(m));

            BotMobs.releaseAll();

            assertFalse(m.isBotDriven());
            assertFalse(BotMobs.drives(m));
            assertSame(owner, m.getController());
        }
    }
}
