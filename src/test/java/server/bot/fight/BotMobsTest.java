package server.bot.fight;

import client.Character;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.physics.BotPhysics;
import server.bot.physics.VecCtrlMob;
import server.life.Monster;

import java.awt.Point;
import java.util.List;
import java.util.Random;
import server.life.LifeFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
            Monster m = s.mob(PIG, 40, 215); // no real player on the map: the server drives what a bot leads
            m.aggroMonsterDamage(s.bot, 10);
            assertNull(m.getController());
            assertTrue(m.isBotDriven());
            assertTrue(BotMobs.drives(m));

            BotMobs.tick(s.bot, BotClock.now());
            int x0 = m.getPosition().x;
            int anim = m.getStats().getAnimationTime("hit1");
            BotMobs.hit(m, 6, s.bot.getPosition().x, 1000, 1, BotClock.now());
            int steps = 0;
            double v = BotMobs.KB_VX;
            double expect = 0;
            double decel = BotMobs.KB_PARAM / 100.0 * BotMobs.STEP_MS / 1000.0;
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
            BotMobs.hit(m, 6, 0, 1000, 1, BotClock.now());
            ticks(s, 40);
            assertSame(owner, m.getController());
            assertFalse(m.isBotDriven());
            assertEquals(at, m.getPosition());
            assertTrue(moves(s).isEmpty());
        }
    }

    @Test
    void aBotHitTakesControlFromARealPlayerAndTheRealPlayersHitTakesItBack() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Character owner = s.player(2, new Point(150, 215));
            Monster m = s.mob(PIG, 40, 215);
            m.aggroSwitchController(owner, false);
            assertSame(owner, m.getController());

            m.aggroMonsterDamage(s.bot, 10);
            assertTrue(m.isBotDriven());
            assertTrue(BotMobs.drives(m));
            assertNull(m.getController());
            assertEquals(0, owner.getNumControlledMonsters());

            BotMobs.tick(s.bot, BotClock.now());
            int x0 = m.getPosition().x;
            BotMobs.hit(m, 6, s.bot.getPosition().x, 1000, 1, BotClock.now());
            ticks(s, 10);
            assertTrue(m.getPosition().x > x0, "knocked away from the bot while the owner is on the map");

            m.aggroMonsterDamage(owner, 1);
            assertFalse(m.isBotDriven());
            assertFalse(BotMobs.drives(m));
            assertSame(owner, m.getController());
        }
    }

    @Test
    void aMobNobodyDamagesKeepsItsRealPlayerController() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Character owner = s.player(2, new Point(150, 215));
            Monster m = s.mob(PIG, 40, 215);
            m.aggroSwitchController(owner, false);
            ticks(s, 20);
            assertSame(owner, m.getController());
            assertFalse(m.isBotDriven());
        }
    }

    private static Monster led(BotSim s, int id, int x, int y) throws Exception {
        Monster m = s.mob(id, x, y);
        m.aggroMonsterDamage(s.bot, 10);
        assertTrue(BotMobs.drives(m));
        BotMobs.tick(s.bot, BotClock.now());
        return m;
    }

    @Test
    void mobKnockedBackOnlyByAHitAtOrAboveItsPushedValue() throws Exception { // Mob.wz info/pushed, 0x687769
        int mob = 2100105;
        int pushed = BotMobs.info(mob, "pushed", 0);
        assertEquals(250, pushed);
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Monster m = led(s, mob, 40, 215);
            BotMobs.hit(m, 6, s.bot.getPosition().x, pushed - 1, 1, BotClock.now());
            assertEquals(0, BotMobs.drive(m).kbMs);
            assertEquals(0, BotMobs.drive(m).hitUntil);
            BotMobs.hit(m, 6, s.bot.getPosition().x, pushed, 1, BotClock.now());
            assertTrue(BotMobs.drive(m).kbMs > 0);
        }
    }

    @Test
    void bossTheBotLeadsIsServerDrivenAndFollowsTheSamePushedRule() throws Exception {
        int boss = 3300008;
        Monster probe = LifeFactory.getMonster(boss);
        assertTrue(probe.isBoss());
        int pushed = BotMobs.info(boss, "pushed", 0);
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Monster m = led(s, boss, 40, 215);
            assertTrue(m.isBotDriven());
            BotMobs.hit(m, 6, s.bot.getPosition().x, pushed - 1, 1, BotClock.now());
            assertEquals(0, BotMobs.drive(m).kbMs);
        }
    }

    @Test
    void knockbackKindFollowsTheAttackerAndTwoThrowsHarder() throws Exception { // 0x98b520..0x98bd8d, 0x681c61
        Random never = new Random() {
            @Override
            public int nextInt(int n) {
                return n - 1;
            }
        };
        Random always = new Random() {
            @Override
            public int nextInt(int n) {
                return 0;
            }
        };
        assertEquals(1, BotMobs.kind(1001004, 1302000, always));
        assertEquals(2, BotMobs.kind(3101003, 0, never));
        assertEquals(2, BotMobs.kind(3201003, 0, never));
        assertEquals(2, BotMobs.kind(0, 1452000, always)); // bow, knockback 36 %
        assertEquals(1, BotMobs.kind(0, 1452000, never));
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Monster m = led(s, PIG, 40, 215);
            BotMobs.hit(m, 6, s.bot.getPosition().x, 1000, 2, BotClock.now());
            assertEquals(BotMobs.KB2_VX, BotMobs.drive(m).kbV);
            assertEquals(BotMobs.KB2_PARAM, BotMobs.drive(m).kbParam);
        }
    }

    @Test
    void walkSpeedIsTheClientSpeedSumClampedAndFlyersUseFlySpeed() {
        assertEquals(100, BotMobs.speedSum(LifeFactory.getMonster(PIG)));
        assertEquals(500, BotMobs.speedSum(LifeFactory.getMonster(8120105))); // speed 400, the engine clamps to 140
        assertEquals(20, BotMobs.speedSum(LifeFactory.getMonster(9300367))); // speed -80
        Monster bat = LifeFactory.getMonster(2300100); // flySpeed 5, no speed
        assertTrue(BotMobs.flies(bat));
        assertEquals(105, BotMobs.speedSum(bat));
        assertEquals(1.05 * BotPhysics.WALK_PX_S, BotMobs.flyPxS(bat), 1e-9);
        VecCtrlMob vc = new VecCtrlMob(BotPhysics.Field.of(new int[][]{{1, -500, 0, 500, 0, 0, 0}}, new int[0][], false, 1.0, null).space);
        vc.setSpeed(500, true);
        assertEquals(1.4, vc.shoe.walkSpeed, 1e-9);
        vc.setSpeed(-5, true);
        assertEquals(0.1, vc.shoe.walkSpeed, 1e-9);
        vc.setSpeed(100, false);
        assertEquals(0, vc.shoe.walkSpeed, 0);
    }

    @Test
    void groundMobWalksAtTheEngineSpeedInNinetyMsSteps() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Monster m = led(s, PIG, 40, 215);
            BotMobDrive d = BotMobs.drive(m);
            assertNotNull(d.vc);
            d.walking = true;
            d.until = Long.MAX_VALUE;
            double max = 0;
            for (int i = 0; i < 40; i++) {
                ticks(s, 1);
                max = Math.max(max, Math.abs(d.vc.apVx));
            }
            assertEquals(BotPhysics.WALK_PX_S * Math.min(140, Math.max(10, BotMobs.speedSum(m))) / 100.0, max, 1.0);
        }
    }

    @Test
    void flyerClosesInOnTheBotInBothAxesAtItsFlySpeed() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Monster m = s.mob(2300100, 300, 215);
            s.map.moveMonster(m, new Point(300, 60));
            m.aggroMonsterDamage(s.bot, 10);
            assertTrue(BotMobs.drives(m));
            BotMobs.tick(s.bot, BotClock.now());
            Point from = new Point(m.getPosition());
            ticks(s, 20);
            Point to = m.getPosition();
            double flown = from.distance(to);
            assertEquals(20 * BotMobs.STEP_MS / 1000.0 * BotMobs.flyPxS(m), flown, 2.0);
            assertTrue(to.x < from.x && to.y > from.y, "toward the bot, down and left: " + from + " -> " + to);
        }
    }

    @Test
    void mobPicksRandomlyAmongTheAttacksThatReachTheBot() throws Exception { // 0x680655: every candidate in range, rand() % count
        boolean[] seen = new boolean[2];
        for (int n = 0; n < 24 && !(seen[0] && seen[1]); n++) {
            try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
                Monster m = led(s, 3400003, 40, 215);
                ticks(s, 2);
                int action = m.getStance() >> 1;
                assertTrue(action == BotMobs.ATTACK1 || action == BotMobs.ATTACK1 + 1, "attack, got action " + action);
                seen[action - BotMobs.ATTACK1] = true;
            }
        }
        assertTrue(seen[0] && seen[1]);
    }

    @Test
    void mobSkillGoesOffAsAReportAnswerAndNotAtOnce() throws Exception { // 0x684b6f: action = WZ action + 0x15
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(900, 215))) {
            Monster m = led(s, 4240000, 800, 215);
            m.addHp(-5_000_000 - m.getMaxHp() / 2); // BotSim pads mob HP; the summon (hp 75) is for a mob under 75 %
            int cast = -1;
            for (int i = 0; i < 90 * 1000 / BotMobs.STEP_MS && cast < 0; i++) {
                ticks(s, 1);
                if (m.getStance() >> 1 == 1 + BotMobs.SKILL_ACTION) {
                    cast = i;
                }
            }
            assertTrue(cast >= BotMobs.REPORT_MS / BotMobs.STEP_MS - 2, "the skill comes with a report's answer, not at once: step " + cast);
        }
    }

    /** Real controller's hit report (client-truth.log, MOVE_LIFE after the owner's hits): activity byte 12 / 13 = hit1 (action 6) << 1 | facing, sent as the hit lands. */
    private static List<byte[]> toPlayer(Character player) {
        org.mockito.ArgumentCaptor<net.packet.Packet> cap = org.mockito.ArgumentCaptor.forClass(net.packet.Packet.class);
        org.mockito.Mockito.verify(player.getClient(), org.mockito.Mockito.atLeast(0)).sendPacket(cap.capture());
        return cap.getAllValues().stream().map(net.packet.Packet::getBytes).filter(p -> BotSim.opcode(p) == SendOpcode.MOVE_MONSTER.getValue()).toList();
    }

    private static boolean hitReport(byte[] p) {
        return (p[8] & 0xFF) == 12 || (p[8] & 0xFF) == 13;
    }

    @Test
    void botHitShowsTheHitReactionToARealPlayerLikeARealControllersReport() throws Exception {
        int mob = 2100105;
        int pushed = BotMobs.info(mob, "pushed", 0);
        for (int damage : new int[]{pushed - 1, pushed}) {
            try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
                Character real = s.player(2, new Point(150, 215));
                Monster m = s.mob(mob, 40, 215);
                m.aggroSwitchController(real, false);
                m.aggroMonsterDamage(s.bot, 10);
                assertTrue(BotMobs.drives(m));
                BotMobs.tick(s.bot, BotClock.now());
                org.mockito.Mockito.clearInvocations(real.getClient());
                int x0 = m.getPosition().x;
                BotMobs.hit(m, 6, s.bot.getPosition().x, damage, 1, BotClock.now());
                List<byte[]> now = toPlayer(real);
                ticks(s, 4);
                int knocked = m.getPosition().x;
                ticks(s, 3 * BotMobs.REPORT_MS / BotMobs.STEP_MS);
                List<byte[]> all = toPlayer(real);
                if (damage < pushed) {
                    assertTrue(now.stream().noneMatch(BotMobsTest::hitReport), "no hit state below pushed");
                    assertEquals(0, BotMobs.drive(m).hitUntil);
                    continue;
                }
                assertEquals(1, now.stream().filter(BotMobsTest::hitReport).count(), "the hit report goes out at once");
                byte[] r = now.get(0);
                assertEquals(0, r[7], "skillPossible false, like a report with nibbles 0x11");
                assertTrue(hitReport(r), "activity 12 or 13, got " + (r[8] & 0xFF));
                assertTrue(knocked > x0, "knocked away from the bot");
                boolean slid = false;
                for (byte[] p : all) {
                    for (int i = 0; i < p[25]; i++) {
                        int at = 26 + 14 * i;
                        slid |= (p[at + 11] & 0xFF) >> 1 == 6 && (p[at + 5] != 0 || p[at + 6] != 0);
                    }
                }
                assertTrue(slid, "a hit-stance fragment carries the knockback velocity");
            }
        }
    }

    /** The end of the last MOVE_MONSTER the client got: where it last saw the mob (fragment y is the mob y + 2). */
    private static Point told(Character player, Point none) {
        List<byte[]> all = toPlayer(player);
        if (all.isEmpty()) {
            return none;
        }
        byte[] p = all.get(all.size() - 1);
        int at = 26 + 14 * (p[25] - 1);
        return new Point((short) ((p[at + 1] & 0xFF) | p[at + 2] << 8), (short) ((p[at + 3] & 0xFF) | p[at + 4] << 8) - 2);
    }

    private static Monster walker(BotSim s, Character real, int x) throws Exception {
        Monster m = s.mob(PIG, x, 215);
        m.aggroSwitchController(real, false);
        m.aggroMonsterDamage(s.bot, 10);
        BotMobs.tick(s.bot, BotClock.now());
        BotMobDrive d = BotMobs.drive(m);
        d.walking = true;
        d.until = Long.MAX_VALUE;
        return m;
    }

    @Test
    void controlLeavingTheBotStartsWhereTheClientLastSawTheMob() throws Exception {
        int[] phases = {5, 12, 20, 28, 35};
        int worst = 0, left = 0;
        for (int phase : phases) {
            try (BotSim s = new BotSim(true, MAP, new Point(-300, 215), new Point(150, 215))) {
                Character real = s.player(2, new Point(150, 215));
                Monster m = walker(s, real, 40);
                ticks(s, 3 * BotMobs.REPORT_MS / BotMobs.STEP_MS + phase);
                Point seen = told(real, m.getPosition());
                int gap = Math.abs(m.getPosition().x - seen.x);
                m.aggroMonsterDamage(real, 1);
                assertSame(real, m.getController());
                Point after = told(real, m.getPosition());
                System.out.println("handover bot->real phase " + phase + " ticks: client saw x " + seen.x + ", server x " + m.getPosition().x + ", gap " + gap + " px, after " + Math.abs(m.getPosition().x - after.x) + " px");
                worst = Math.max(worst, gap);
                left = Math.max(left, Math.abs(m.getPosition().x - after.x));
            }
        }
        System.out.println("handover bot->real worst gap before the handover " + worst + " px, left after " + left + " px");
        assertEquals(0, left, "the client's last path ends where the server has the mob");
    }

    @Test
    void botAttackGapToWhatTheClientWasToldStaysWithinOneReportLikeARealController() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-300, 215), new Point(150, 215))) {
            Character real = s.player(2, new Point(150, 215));
            Monster m = walker(s, real, 40);
            double sum = 0;
            int max = 0, n = 0;
            for (int i = 0; i < 6 * BotMobs.REPORT_MS / BotMobs.STEP_MS; i++) {
                ticks(s, 1);
                if (i < BotMobs.REPORT_MS / BotMobs.STEP_MS) {
                    continue;
                }
                int gap = Math.abs(m.getPosition().x - told(real, m.getPosition()).x);
                sum += gap;
                max = Math.max(max, gap);
                n++;
            }
            System.out.println("attack gap (server vs last told) mean " + Math.round(sum / n) + " px, max " + max + " px over " + n + " samples");
            assertTrue(max <= BotPhysics.WALK_PX_S * BotMobs.REPORT_MS / 1000.0 + 15);
        }
    }
}
