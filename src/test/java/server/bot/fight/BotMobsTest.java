package server.bot.fight;

import client.Character;
import client.status.MonsterStatus;
import client.status.MonsterStatusEffect;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.physics.BotPhysics;
import server.bot.physics.VecCtrlMob;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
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
            assertEquals(0, BotMobs.drive(m).hitUntil);
            BotMobs.hit(m, 6, s.bot.getPosition().x, pushed, 1, BotClock.now());
            assertTrue(BotMobs.drive(m).hitUntil > 0);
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
            assertEquals(0, BotMobs.drive(m).hitUntil);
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
            s.ownerClient.got.clear();
            BotMobs.hit(m, 6, s.bot.getPosition().x, 1000, 2, BotClock.now());
            double lost = BotMobs.KB2_PARAM / 100.0 * BotMobs.FRAG_MS / 1000;
            assertEquals(BotMobs.KB2_VX - lost, frags(moves(s).get(0)).get(0)[3], 1.0, "the first 90 ms of the harder throw");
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
        assertEquals(1.05 * BotPhysics.WALK_PX_S, BotMobs.pxS(BotMobs.speedSum(bat)), 1e-9);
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
            d.dir = 1;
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
            assertEquals(20 * BotMobs.STEP_MS / 1000.0 * BotMobs.pxS(BotMobs.speedSum(m)), flown, 2.0);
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
                List<byte[]> sent = moves(s);
                int action = sent.stream().mapToInt(p -> p[8] >> 1).filter(a -> a >= BotMobs.ATTACK1).findFirst().orElse(-1);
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
                if (moves(s).stream().anyMatch(p -> p[8] >> 1 == 1 + BotMobs.SKILL_ACTION)) {
                    cast = i;
                }
            }
            assertTrue(cast >= 0, "the skill goes off");
            assertFalse(moves(s).get(0)[8] >> 1 == 1 + BotMobs.SKILL_ACTION, "only after a report, as its answer");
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
                int thrown = 0, ms = 0;
                for (int[] f : frags(r)) {
                    thrown += ms < m.getStats().getAnimationTime("hit1") && f[3] > 0 ? 1 : 0;
                    ms += f[6];
                }
                assertTrue(thrown > 0, "the hit report carries the whole knockback");
                assertTrue(ms >= BotMobs.REPORT_MS, "and the walk after it: " + ms);
            }
        }
    }

    /** The fragments of a MOVE_MONSTER: x, y (server's), stance, vx, vy, foothold, ms. */
    private static List<int[]> frags(byte[] p) {
        List<int[]> out = new ArrayList<>();
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(p).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < p[25]; i++) {
            int at = 26 + 14 * i;
            out.add(new int[]{b.getShort(at + 1), b.getShort(at + 3) - 2, b.get(at + 11), b.getShort(at + 5), b.getShort(at + 7), b.getShort(at + 9), b.getShort(at + 12)});
        }
        return out;
    }

    /** The other player's client (0x6822a2, 0x6a1e3d): a report with activity -1 is played after the ones before it, one with an action at once from where the mob is drawn. */
    private static final class Viewer {
        final Character player;
        final java.util.ArrayDeque<double[]> path = new java.util.ArrayDeque<>(); // x, y, stance per 30 ms
        double x, y, endX, endY;
        int stance, read, dry;

        Viewer(Character player, Monster m) {
            this.player = player;
            x = endX = m.getPosition().x;
            y = endY = m.getPosition().y;
            stance = m.getStance();
            read = toPlayer(player).size();
        }

        void step() {
            List<byte[]> all = toPlayer(player);
            for (; read < all.size(); read++) {
                byte[] p = all.get(read);
                if (p[8] >= 0) {
                    path.clear();
                    endX = x;
                    endY = y;
                }
                for (int[] f : frags(p)) {
                    int n = Math.max(1, Math.round(f[6] / 30f));
                    for (int i = 1; i <= n; i++) {
                        path.add(new double[]{endX + (f[0] - endX) * i / n, endY + (f[1] - endY) * i / n, f[2]});
                    }
                    endX = f[0];
                    endY = f[1];
                }
            }
            double[] s = path.poll();
            if (s == null) {
                dry++;
                return;
            }
            x = s[0];
            y = s[1];
            stance = (int) s[2];
        }
    }

    @Test
    void aViewerSeesTheMobWhereTheServerHasItAndNeverSlidingFrozen() throws Exception {
        for (int id : new int[]{PIG, 2300100}) {
            try (BotSim s = new BotSim(true, MAP, new Point(-300, 215), new Point(150, 215))) {
                Character real = s.player(2, new Point(150, 215));
                boolean bat = id != PIG;
                Monster m = s.mob(id, 150, 215);
                m.aggroSwitchController(real, false);
                m.aggroMonsterDamage(s.bot, 10);
                ticks(s, 1); // sets his clock
                Viewer v = new Viewer(real, m);
                int moved = 0;
                for (int i = 0; i < 400; i++) {
                    if (i % 77 == 50) {
                        BotMobs.hit(m, 6, s.bot.getPosition().x, 100000, 1, BotClock.now());
                    }
                    double x = v.x, y = v.y;
                    ticks(s, 1);
                    v.step();
                    assertEquals(0, v.dry, "step " + i + ": a report always arrives before the last one is played");
                    assertEquals(m.getPosition().x, v.x, 1.5, "step " + i);
                    assertEquals(m.getPosition().y, v.y, 1.5, "step " + i);
                    int act = v.stance >> 1;
                    assertTrue(bat ? act == BotMobs.FLY : act == BotMobs.MOVE || act == BotMobs.STAND, "a picture the mob has, not a frozen one: " + act);
                    if (act == BotMobs.MOVE) {
                        moved++;
                        assertTrue(Math.hypot(v.x - x, v.y - y) > 0 || i == 0, "step " + i + ": walks on the spot");
                    }
                }
                assertTrue(bat || moved > 100, "walked " + moved);
                m.aggroMonsterDamage(real, 1);
                assertSame(real, m.getController());
                assertEquals(v.x, m.getPosition().x, 1.5, "a new controller takes it over where he sees it");
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<MonsterStatus, MonsterStatusEffect> stati(Monster m) throws Exception {
        java.lang.reflect.Field f = Monster.class.getDeclaredField("stati");
        f.setAccessible(true);
        return (java.util.Map<MonsterStatus, MonsterStatusEffect>) f.get(m);
    }

    @Test
    void aStunnedFrozenOrWebbedMobStopsAtOnceAndDoesNotAttack() throws Exception {
        for (MonsterStatus held : List.of(MonsterStatus.STUN, MonsterStatus.FREEZE, MonsterStatus.SHADOW_WEB)) {
            try (BotSim s = new BotSim(true, MAP, new Point(-300, 215), new Point(150, 215))) {
                Character real = s.player(2, new Point(150, 215));
                Monster m = s.mob(PIG, 150, 215);
                m.aggroMonsterDamage(s.bot, 10);
                Viewer v = new Viewer(real, m);
                for (int i = 0; i < 20; i++) {
                    ticks(s, 1);
                    v.step();
                }
                java.util.Map<MonsterStatus, MonsterStatusEffect> stati = stati(m);
                stati.put(held, new MonsterStatusEffect(java.util.Map.of(held, 1), null, null, false));
                ticks(s, 1);
                v.step();
                double x = v.x;
                for (int i = 0; i < 60; i++) {
                    ticks(s, 1);
                    v.step();
                    assertEquals(x, v.x, 1, held + " step " + i);
                    assertEquals(BotMobs.STAND, v.stance >> 1);
                }
                stati.remove(held);
                BotMobs.drive(m).dir = 1;
                BotMobs.drive(m).until = Long.MAX_VALUE;
                for (int i = 0; i < 60; i++) {
                    ticks(s, 1);
                    v.step();
                }
                assertTrue(Math.abs(v.x - x) > 10, "walks on when it is over");
            }
            try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
                Monster m = s.mob(3400003, 40, 215); // attacks him within two steps, see mobPicksRandomly...
                stati(m).put(held, new MonsterStatusEffect(java.util.Map.of(held, 1), null, null, false));
                m.aggroMonsterDamage(s.bot, 10);
                ticks(s, 60);
                assertFalse(moves(s).isEmpty());
                assertTrue(moves(s).stream().allMatch(p -> p[8] >> 1 < BotMobs.ATTACK1), "no attack while " + held);
            }
        }
    }

    @Test
    void aChasingMobWalksThroughHimAndTurnsOnlyAHundredPxBehindHim() throws Exception { // 0xa048b8..0xa04970
        try (BotSim s = new BotSim(true, MAP, new Point(400, 215), new Point(150, 215))) {
            Monster m = led(s, PIG, 280, 215);
            int far = 0, turnedAt = 0;
            for (int i = 0; i < 400 && turnedAt == 0; i++) {
                int x = m.getPosition().x;
                ticks(s, 1);
                far = Math.max(far, m.getPosition().x);
                turnedAt = m.getPosition().x < x && x > 400 ? x : 0;
            }
            assertTrue(turnedAt >= 400 + BotMobs.PASS_PX, "goes on behind him: turned at " + turnedAt);
        }
    }

    @Test
    void aSweepSetsTheMobOnItsLineAndATossThrowsItUpAndDown() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(300, 215), new Point(150, 215))) {
            for (int kind : new int[]{BotMobs.KB_THRUST, BotMobs.KB_CHARGE, BotMobs.KB_SPIN}) {
                Monster m = led(s, PIG, 340, 215);
                ticks(s, 1);
                BotMobs.hit(m, 6, 1000, new BotMobs.Push(kind, 300, 420, false), BotClock.now(), 0);
                ticks(s, m.getStats().getAnimationTime("hit1") / BotMobs.STEP_MS);
                assertEquals(420, m.getPosition().x, BotMobs.SWEEP_ON, "kind " + kind);
            }
            Monster m = led(s, PIG, 340, 215);
            ticks(s, 1);
            Point at = new Point(m.getPosition());
            BotMobs.hit(m, 6, 1000, new BotMobs.Push(BotMobs.KB_TOSS, 300, 0, true), BotClock.now(), 0);
            int top = at.y;
            for (int i = 0; i < 60; i++) {
                ticks(s, 1);
                top = Math.min(top, m.getPosition().y);
            }
            assertEquals(BotMobs.TOSS_VY * BotMobs.TOSS_VY / (2 * BotPhysics.GRAVITY_PX_S2), at.y - top, 12, "as high as 650 px/s throws it");
            assertEquals(at.y, m.getPosition().y, 2, "and back on its ground");
        }
    }

    @Test
    void theMobStaggersWhenTheBlowShowsNotWhenThePacketLeaves() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(300, 215), new Point(150, 215))) {
            Monster m = led(s, PIG, 340, 215);
            ticks(s, 1);
            BotMobs.hit(m, 6, 1000, new BotMobs.Push(BotMobs.KB_AWAY, 300, 0, false), BotClock.now(), 300);
            ticks(s, 9);
            assertTrue(moves(s).stream().noneMatch(p -> p[8] >> 1 == BotMobs.HIT1), "not yet");
            ticks(s, 3);
            assertTrue(moves(s).stream().anyMatch(p -> p[8] >> 1 == BotMobs.HIT1), "now");
        }
    }
}
