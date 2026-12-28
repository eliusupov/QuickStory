package server.bot.move;

import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import net.packet.InPacket;
import net.server.channel.handlers.AbstractMovementPacketHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import server.bot.physics.BotPhysics;
import server.maps.AnimatedMapObject;
import server.movement.AbsoluteLifeMovement;
import server.movement.JumpDownMovement;
import server.movement.RelativeLifeMovement;
import server.movement.LifeMovementFragment;
import tools.exceptions.EmptyMovementException;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class BotBodyTest {
    private static final int[][] NO_LADDERS = {};
    private static long t;

    static class Parse extends AbstractMovementPacketHandler {
        @Override
        public void handlePacket(InPacket p, client.Client c) {
        }

        List<LifeMovementFragment> parse(byte[] b) throws EmptyMovementException {
            return parseMovement(new ByteBufInPacket(Unpooled.wrappedBuffer(b)));
        }

        void update(byte[] b, AnimatedMapObject target) throws EmptyMovementException {
            updatePosition(new ByteBufInPacket(Unpooled.wrappedBuffer(b)), target, 0);
        }
    }

    private static BotBody body(int[][] fhs, int[][] ladders, int x, int y) {
        t = 0;
        return new BotBody(BotPhysics.Field.of(fhs, ladders, false, 1.0, null), x, y, 0);
    }

    /** Holds `keys` for ms, one 50 ms bot tick at a time. */
    private static void hold(BotBody b, int ms, int keys) {
        for (int i = 0; i < ms; i += 50) {
            t += 50;
            b.advance(t, keys);
        }
    }

    /** A packet every SEND_MS closed at the send time, a steady walk included. */
    @Test
    void everyPacketIsClosedAtTheSendTimeAndSumsToTheWindow() throws Exception {
        BotBody b = body(new int[][]{{1, -3000, 0, 3000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        b.sendGapMs = BotBody.SEND_MS;
        List<long[]> got = new ArrayList<>();
        for (int i = 0; i < 6000 / 16; i++) {
            t += 16;
            byte[] mv = b.advance(t, i * 16 < 600 || i * 16 >= 4500 ? 0 : BotPhysics.RIGHT);
            if (mv != null) {
                long sum = 0, max = 0;
                for (LifeMovementFragment f : new Parse().parse(mv)) {
                    long d = ((AbsoluteLifeMovement) f).getDuration();
                    sum += d;
                    max = Math.max(max, d);
                }
                got.add(new long[]{t, sum, max});
            }
        }
        assertTrue(got.size() >= 12, "a walk of 4 s sends every SEND_MS");
        for (int i = 0; i < got.size(); i++) {
            assertTrue(got.get(i)[1] >= BotBody.SEND_MS - 16 && got.get(i)[1] <= BotBody.QUEUE_MS, "durations of packet " + i + ": " + got.get(i)[1]);
            if (i > 0 && got.get(i)[0] - got.get(i - 1)[0] < 2 * BotBody.SEND_MS - 32) {
                assertEquals(BotBody.SEND_MS, got.get(i)[0] - got.get(i - 1)[0], 32);
            }
        }
        assertTrue(got.stream().anyMatch(g -> g[2] >= BotBody.SEND_MS - 16 && g[1] == g[2]), "a steady walk is one long fragment");
    }

    /** The viewer's CMovePath: 0x6a203f queues a packet's fragments and picks the step (30 ms, or 33 once 500 x 1.1 ms are queued), 0x6a1aa0 plays one step per 30 ms update and stands still on an empty queue. */
    private static final class Viewer {
        final java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        int total, cur, step = 30, fast, still, played;

        void arrive(List<Integer> durations) {
            for (int d : durations) {
                queue.add(d);
                total += d;
            }
            step = total < 550 ? 30 : 33;
        }

        void update() {
            if (queue.isEmpty()) {
                still++;
                return;
            }
            played++;
            fast += step == 33 ? 1 : 0;
            cur += step;
            while (!queue.isEmpty() && cur >= queue.peek()) {
                cur -= queue.poll();
            }
            total -= step;
            if (queue.isEmpty() || total <= 0) {
                queue.clear();
                cur = total = 0;
            }
        }
    }

    /** A held walk of `ms` as a viewer sees it; every `everyMs` the bot's tick comes `lateMs` late (negative: every tick up to that much late). Returns {updates standing still, updates played fast}. */
    private static int[] watch(int ms, int everyMs, int lateMs, int phase) throws Exception {
        BotBody b = body(new int[][]{{1, -90000, 0, 90000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        b.sendGapMs = BotBody.SEND_MS;
        hold(b, 600, 0);
        Viewer v = new Viewer();
        long start = t, next = t + phase, stallAt = t + everyMs;
        boolean seen = false;
        java.util.Random r = new java.util.Random(phase);
        while (t < start + ms) {
            t += lateMs < 0 ? 16 + r.nextInt(-lateMs) : 16;
            if (lateMs > 0 && t >= stallAt) {
                t += lateMs;
                stallAt += everyMs + 7; // drifts over the packet window
            }
            for (; next <= t; next += 30) {
                if (seen) {
                    v.update();
                }
            }
            byte[] mv = b.advance(t, BotPhysics.RIGHT);
            if (mv != null) {
                List<Integer> ds = new ArrayList<>();
                for (LifeMovementFragment f : new Parse().parse(mv)) {
                    AbsoluteLifeMovement a = (AbsoluteLifeMovement) f;
                    ds.add(a.getDuration());
                    assertFalse(seen && (a.getNewstate() & ~1) != 2, "stand frame in a held walk at " + t + " ms: stance " + a.getNewstate());
                }
                v.arrive(ds);
                seen = true;
            }
        }
        return new int[]{v.still, v.fast};
    }

    /** Live rounds ran 18 - 135 ms over budget (server log, 2000 bots) and ticks come unevenly under load: the viewer must neither stand still waiting for a packet nor play fast. */
    @Test
    void aWalkPlaysSmoothlyForAViewerWhenTicksComeLate() throws Exception {
        for (int late : new int[]{0, 34, 135, -48, -100}) {
            for (int phase = 0; phase < 30; phase += 3) {
                int[] r = watch(60_000, 1000, late, phase);
                assertEquals(0, r[0], "updates the viewer stood still, ticks late by " + late + ", phase " + phase);
                assertEquals(0, r[1], "updates the viewer played 10% fast, ticks late by " + late + ", phase " + phase);
            }
        }
    }

    /** The owner's packets: the standing time is a stand fragment before the walk one (dur 30), the walking time a walk fragment before the stand one. */
    @Test
    void aStanceChangeKeepsTheTimeBeforeItInTheOldStance() throws Exception {
        BotBody b = body(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        hold(b, 800, 0);
        List<AbsoluteLifeMovement> out = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            t += 50;
            byte[] mv = b.advance(t, i < 8 ? BotPhysics.RIGHT : 0);
            if (mv != null) {
                new Parse().parse(mv).forEach(f -> out.add((AbsoluteLifeMovement) f));
            }
        }
        int walk = out.stream().filter(f -> f.getNewstate() == 2).mapToInt(f -> out.indexOf(f)).findFirst().getAsInt();
        assertEquals(4, out.get(walk - 1).getNewstate());
        assertTrue(out.get(walk - 1).getDuration() >= 700, "the standing time stays a stand fragment");
        assertEquals(30, out.get(walk).getDuration());
        int stop = out.stream().filter(f -> f.getNewstate() == 4).mapToInt(f -> out.indexOf(f)).filter(i -> i > walk).findFirst().getAsInt();
        assertEquals(2, out.get(stop - 1).getNewstate());
        assertTrue(out.get(stop - 1).getDuration() >= 300 && out.get(stop - 1).getPosition().x > 40, "the walk spans the whole walk");
        assertEquals(30, out.get(stop).getDuration());
    }

    @Test
    void aJumpPressShorterThanAPhysicsTickStillJumps() {
        BotBody b = body(new int[][]{{1, -500, 0, 500, 0, 0, 0}}, NO_LADDERS, 0, 0);
        hold(b, 150, 0); // 5 whole physics ticks, nothing carried
        t += 16;
        b.advance(t, BotPhysics.JUMP); // 16 ms bot tick, no 30 ms physics tick crossed
        t += 16;
        b.advance(t, 0);
        t += 16;
        b.advance(t, 0);
        assertFalse(b.phys.onGround());
    }

    @Test
    void aBodyStandingFromTheStartStillReportsItsFootholdOnce() throws Exception {
        BotBody b = body(new int[][]{{7, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        List<LifeMovementFragment> frags = new Parse().parse(b.advance(50, 0));
        assertEquals(1, frags.size());
        assertEquals(7, ((AbsoluteLifeMovement) frags.get(0)).getFh());
        assertNull(b.advance(100, 0));
    }

    @Test
    void movementPacketRoundTripsThroughTheServersParser() throws Exception {
        BotBody b = body(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        b.advance(50, 0);
        assertNull(b.advance(100, 0), "nothing more is sent while standing still");
        byte[] mv = b.advance(350, BotPhysics.RIGHT | BotPhysics.JUMP);
        List<LifeMovementFragment> frags = new Parse().parse(mv);
        assertTrue(frags.size() >= 2);
        assertTrue(frags.get(0) instanceof AbsoluteLifeMovement && frags.get(1) instanceof RelativeLifeMovement, "the time before a jump is a fragment of the old state, then the relative one (the owner's packets never open with it)");
        AbsoluteLifeMovement last = (AbsoluteLifeMovement) frags.get(frags.size() - 1);
        assertEquals(0, last.getType());
        assertTrue(last.getPosition().y < 0 && last.getPosition().y >= b.phys.yi(), "a keyframe on the way up");
        assertEquals(b.stance(), last.getNewstate());
        assertEquals(6, b.stance(), "airborne facing right = fall state");
        assertEquals(0, last.getFh(), "no foothold in the air");
        assertTrue(last.getDuration() >= 120, "duration is the time since the previous fragment");
        AnimatedMapObject target = mock(AnimatedMapObject.class);
        new Parse().update(mv, target);
        ArgumentCaptor<Point> pos = ArgumentCaptor.forClass(Point.class);
        ArgumentCaptor<Integer> st = ArgumentCaptor.forClass(Integer.class);
        verify(target, atLeastOnce()).setPosition(pos.capture());
        verify(target, atLeastOnce()).setStance(st.capture());
        assertEquals(last.getPosition(), pos.getValue());
        assertEquals(last.getNewstate(), st.getValue());
    }

    private static String hex(byte[] b) {
        StringBuilder h = new StringBuilder();
        for (byte x : b) {
            h.append(String.format("%02X", x));
        }
        return h.toString();
    }

    /** Fragments cut from the owner's packets in logs/client-truth.log (map 106020300 jump, map 105050000 down-jump). */
    @Test
    void fragmentBytesEqualTheOwnersRecordedOnes() {
        assertEquals("02018900D5FD06000000510168FE8A00C5FE0000067800", hex(BotBody.encode(List.of(
                new int[]{1, 137, -555, 0, 0, 0, 6, 0, 0}, new int[]{0, 337, -408, 138, -315, 0, 6, 120, 0}))));
        assertEquals("050E000000009D010A00000FF4032D03000000009D019D010A00000FF4032D030000000000009D010600"
                        + "000FF40323030000F0FF00009D01065A000FF4032F030000DF0000009D01067800",
                hex(BotBody.encode(List.of(new int[]{14, 0, 0, 0, 0, 413, 10, 0, 0}, new int[]{15, 1012, 813, 0, 0, 413, 10, 0, 413},
                        new int[]{15, 1012, 813, 0, 0, 0, 6, 0, 413}, new int[]{15, 1012, 803, 0, -16, 0, 6, 90, 413},
                        new int[]{15, 1012, 815, 0, 223, 0, 6, 120, 413}))));
    }

    @Test
    void aJumpDownLeavesTheClientsFragmentSequence() throws Exception {
        BotBody b = body(new int[][]{{1, -400, 0, 400, 0, 0, 0}, {2, -400, 120, 400, 120, 0, 0}}, NO_LADDERS, 0, 0);
        hold(b, 100, BotPhysics.DOWN);
        List<LifeMovementFragment> all = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            t += 50;
            byte[] mv = b.advance(t, i == 0 ? BotPhysics.DOWN | BotPhysics.JUMP : BotPhysics.DOWN);
            if (mv != null) {
                all.addAll(new Parse().parse(mv));
            }
        }
        
        JumpDownMovement air = (JumpDownMovement) all.stream().filter(f -> f instanceof JumpDownMovement && ((JumpDownMovement) f).getFh() == 0).findFirst().get();
        assertEquals(1, air.getOriginFh(), "the foothold he left rides along");
        assertEquals(120, b.phys.yi());
    }

    @Test
    void standingIsTheAlertStanceFiveSecondsAfterASwing() {
        BotBody b = body(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        assertEquals(4, b.stance());
        b.alert(0);
        assertEquals(8, b.stance());
        hold(b, 5100, 0);
        assertEquals(4, b.stance());
    }

    @Test
    void sittingDownSendsTheSitStanceWhileStandingStill() throws Exception {
        BotBody b = body(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        b.advance(50, 0);
        assertNull(b.advance(100, 0));
        b.seated = true;
        byte[] mv = null;
        for (int ms = 150; mv == null && ms <= 2000; ms += 50) {
            mv = b.advance(ms, 0);
        }
        assertNotNull(mv, "the sit is sent though he does not move");
        List<LifeMovementFragment> frags = new Parse().parse(mv);
        assertEquals(20, ((AbsoluteLifeMovement) frags.get(frags.size() - 1)).getNewstate());
    }

    @Test
    void downJumpDropsToTheLowerPlatformWithKeys() {
        BotBody b = body(new int[][]{{1, -400, 0, 400, 0, 0, 0}, {2, -400, 120, 400, 120, 0, 0}}, NO_LADDERS, 0, 0);
        BotNav.Edge drop = new BotNav.Edge(1, 2, BotNav.Kind.DROP, 0, 0, 120);
        for (int i = 0; i < 40 && b.phys.yi() < 120; i++) {
            hold(b, 50, b.keys(drop, null, null));
        }
        assertEquals(120, b.phys.yi());
    }

    @Test
    void runsUpAndJumpsOntoAHigherPlatform() {
        BotBody b = body(new int[][]{{1, -400, 0, 400, 0, 0, 0}, {2, 100, -50, 400, -50, 0, 0}}, NO_LADDERS, 0, 0);
        BotNav.Plat from = new BotNav.Plat(1, -400, 400, 0, 0);
        BotNav.Edge jump = new BotNav.Edge(1, 2, BotNav.Kind.JUMP, 46, 120, -50);
        for (int i = 0; i < 60 && b.phys.yi() != -50; i++) {
            hold(b, 50, b.keys(jump, from, null));
        }
        assertEquals(-50, b.phys.yi());
        assertTrue(b.phys.xi() >= 100);
    }

    /** Live: bots hung at a rope's top (nothing above it) pressing UP for good. Stalled on a rope, he jumps off it. */
    @Test
    void stalledAtARopesTopHeJumpsOff() {
        int[][] fhs = {{1, -400, 0, 400, 0, 0, 0}};
        int[][] rope = {{50, -118, -30, 0}};
        BotBody b = body(fhs, rope, 50, 0);
        BotRoute r = new BotRoute();
        BotNav.Edge up = new BotNav.Edge(1, 1, BotNav.Kind.ROPE, 50, 50, -120);
        for (int i = 0; i < 40 && !b.phys.climbing(); i++) {
            hold(b, 50, b.keys(up, null, null));
        }
        assertTrue(b.phys.climbing(), "on the rope");
        boolean off = false;
        for (int i = 0; i < 200 && !off; i++) {
            hold(b, 50, r.busy(null, b));
            off = !b.phys.climbing();
        }
        assertTrue(off, "still on the rope at y " + b.phys.yi());
    }

    @Test
    void climbsARopeUpAndBackDown() {
        int[][] fhs = {{1, -400, 0, 400, 0, 0, 0}, {2, -400, -120, 400, -120, 0, 0}};
        int[][] rope = {{50, -118, -30, 0}};
        BotBody b = body(fhs, rope, 0, 0);
        BotNav.Edge up = new BotNav.Edge(1, 2, BotNav.Kind.ROPE, 50, 50, -120);
        for (int i = 0; i < 80 && b.phys.yi() != -120; i++) {
            hold(b, 50, b.keys(up, null, null));
        }
        assertEquals(-120, b.phys.yi());
        BotNav.Edge down = new BotNav.Edge(2, 1, BotNav.Kind.ROPE, 50, 50, 0);
        for (int i = 0; i < 80 && b.phys.yi() != 0; i++) {
            hold(b, 50, b.keys(down, null, null));
        }
        assertEquals(0, b.phys.yi());
    }

    @Test
    void fragmentsOnARopeCarryMinusTheRopeSerialAsFoothold() throws Exception {
        int[][] fhs = {{1, -400, 0, 400, 0, 0, 0}, {2, -400, -120, 400, -120, 0, 0}};
        int[][] ropes = {{300, -118, -30, 0}, {50, -118, -30, 0}};
        BotBody b = body(fhs, ropes, 50, 0);
        BotNav.Edge up = new BotNav.Edge(1, 2, BotNav.Kind.ROPE, 50, 50, -120);
        AbsoluteLifeMovement onRope = null;
        for (int i = 0; i < 40 && onRope == null; i++) {
            t += 50;
            byte[] mv = b.advance(t, b.keys(up, null, null));
            if (mv != null && b.phys.climbing()) {
                List<LifeMovementFragment> frags = new Parse().parse(mv);
                onRope = (AbsoluteLifeMovement) frags.get(frags.size() - 1);
            }
        }
        assertTrue(onRope != null, "a rope fragment was sent");
        assertEquals(-2, onRope.getFh(), "second ladderRope entry: client sends -dwSN, not a foothold id");
        assertTrue(onRope.getNewstate() == 16 || onRope.getNewstate() == 17);
    }

    /** logs/client-truth.log: `02 3EFF F2FE 06 0000` is the type 2 fragment of a hit taken walking right (vx 76 + -270, vy -270 on a slope). */
    @Test
    void knockbackFragmentBytesEqualTheOwnersRecordedOne() {
        assertEquals("023EFFF2FE060000", hex(BotBody.encode(List.of(new int[]{2, -194, -270, 0, 0, 0, 6, 0, 0}))).substring(2));
    }

    @Test
    void aHitStandingSendsTheStateThenTheImpulseAndLandsBack() throws Exception {
        BotBody b = body(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        assertTrue(b.knocked(-270, -270));
        List<LifeMovementFragment> f = new Parse().parse(b.advance(t, 0));
        assertEquals(2, f.size());
        assertTrue(f.get(0) instanceof AbsoluteLifeMovement && f.get(1) instanceof RelativeLifeMovement);
        assertEquals(4, ((AbsoluteLifeMovement) f.get(0)).getNewstate(), "the state he was in");
        RelativeLifeMovement k = (RelativeLifeMovement) f.get(1);
        assertEquals(2, k.getType());
        assertEquals(new Point(-270, -270), k.getPosition());
        assertEquals(6, k.getNewstate(), "fall stance, facing kept");
        hold(b, 3000, 0);
        assertTrue(b.phys.onGround() && b.phys.xi() < -60 && b.phys.xi() > -150, "x " + b.phys.xi());
    }

    @Test
    void theImpulseAddsToTheVelocityHeAlreadyHas() {
        BotBody b = body(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}, {2, -1000, 2000, 1000, 2000, 0, 0}}, NO_LADDERS, 0, -400);
        hold(b, 400, 0);
        double vy = b.phys.vspeedPxPerSec();
        assertTrue(vy > 400);
        assertTrue(b.knocked(270, -270));
        assertEquals(vy - 270, b.phys.vspeedPxPerSec(), 1e-6);
        assertEquals(270, b.phys.hspeedPxPerSec(), 1e-6);
    }

    @Test
    void aHitOnARopeDoesNotKnockHimOff() {
        int[][] fhs = {{1, -400, 0, 400, 0, 0, 0}, {2, -400, -120, 400, -120, 0, 0}};
        BotBody b = body(fhs, new int[][]{{50, -118, -30, 0}}, 50, 0);
        BotNav.Edge up = new BotNav.Edge(1, 2, BotNav.Kind.ROPE, 50, 50, -120);
        for (int i = 0; i < 40 && !b.phys.climbing(); i++) {
            hold(b, 50, b.keys(up, null, null));
        }
        assertTrue(b.phys.climbing());
        int x = b.phys.xi();
        assertFalse(b.knocked(-270, -270));
        hold(b, 150, 0); // 5 whole physics ticks, nothing carried
        assertTrue(b.phys.climbing() && b.phys.xi() == x);
        assertNull(b.advance(t + 50, 0), "no type 2 fragment either");
    }

    /** A good hop followed at once by the next planned hop is no miss: only being thrown off (no hop of his own, or one that missed) marks it. */
    @Test
    void takingTheNextHopOnPurposeDoesNotMarkTheLastOneMissed() throws Exception {
        BotNav.Edge a = new BotNav.Edge(1, 2, BotNav.Kind.JUMP, 0, 0, 0), b = new BotNav.Edge(2, 3, BotNav.Kind.JUMP, 0, 0, 0);
        BotRoute r = new BotRoute();
        server.bot.BotSim.setField(r, "flying", a);
        r.landed(2);
        server.bot.BotSim.setField(r, "flying", b);
        r.landed(3);
        java.lang.reflect.Field f = BotRoute.class.getDeclaredField("failed");
        f.setAccessible(true);
        assertTrue(((java.util.Map<?, ?>) f.get(r)).isEmpty(), "both hops landed where they meant to: " + f.get(r));
        server.bot.BotSim.setField(r, "flying", null);
        r.landed(1); // knocked off platform 3 at once
        assertTrue(((java.util.Map<?, ?>) f.get(r)).containsKey(b), "thrown off right after the hop: that one counts as missed");
    }

    @Test
    void anAransSwingStepsHimFifteenPxAndFinalChargeDashesHim() {
        int[][] ground = {{1, -1000, 0, 1000, 0, 0, 0}};
        int[][] want = {{21000002, 15}, {21100001, 15}, {21120009, 15}, {21100002, 3 * 31 + 24 + 19 + 15 + 12 + 9 + 7}, {21100004, 0}}; // 0x98d2ee..0x98d75f, 0x986447
        for (int[] w : want) {
            for (boolean left : new boolean[]{false, true}) {
                BotBody b = body(ground, NO_LADDERS, 0, 0);
                hold(b, 60, 0);
                int[][] steps = server.bot.fight.BotAran.steps(w[0], left, false);
                if (steps != null) {
                    b.dash(steps);
                }
                hold(b, 600, 0);
                assertEquals(left ? -w[1] : w[1], b.phys.xi(), "skill " + w[0]);
            }
        }
    }

    @Test
    void aDashStopsAtTheEdgeOfHisPlatform() {
        BotBody b = body(new int[][]{{1, -100, 0, 40, 0, 0, 0}}, NO_LADDERS, 0, 0);
        hold(b, 60, 0);
        b.dash(server.bot.fight.BotAran.steps(21100002, false, false));
        hold(b, 600, 0);
        assertTrue(b.phys.onGround() && b.phys.xi() <= 40, "still on it: " + b.phys.xi());
    }

    @Test
    void aTurnIsShownToIdleViewersAsSoonAsItIsSent() {
        BotBody b = body(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        hold(b, 2000, 0);
        int away = b.phys.facingRight() ? BotPhysics.LEFT : BotPhysics.RIGHT;
        assertTrue(b.turnShown());
        hold(b, 30, away);
        hold(b, 1000, 0);
        assertTrue(b.turnShown(), "played by now");
    }
}
