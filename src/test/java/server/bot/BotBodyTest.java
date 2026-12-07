package server.bot;

import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import net.packet.InPacket;
import net.server.channel.handlers.AbstractMovementPacketHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import server.maps.AnimatedMapObject;
import server.movement.AbsoluteLifeMovement;
import server.movement.LifeMovementFragment;
import tools.exceptions.EmptyMovementException;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    @Test
    void movementPacketRoundTripsThroughTheServersParser() throws Exception {
        BotBody b = body(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, NO_LADDERS, 0, 0);
        assertNull(b.advance(50, 0), "nothing is sent while standing still");
        byte[] mv = b.advance(150, BotPhysics.RIGHT | BotPhysics.JUMP);
        List<LifeMovementFragment> frags = new Parse().parse(mv);
        assertEquals(1 + 14 * frags.size(), mv.length);
        assertTrue(frags.size() > 5);
        AbsoluteLifeMovement last = (AbsoluteLifeMovement) frags.get(frags.size() - 1);
        assertEquals(0, last.getType());
        assertEquals(new Point(b.phys.xi(), b.phys.yi()), last.getPosition());
        assertEquals(b.stance(), last.getNewstate());
        assertEquals(6, b.stance(), "airborne facing right = fall state");
        assertEquals(1, last.getFh());
        assertEquals(BotPhysics.TICK_MS, last.getDuration());
        AnimatedMapObject target = mock(AnimatedMapObject.class);
        new Parse().update(mv, target);
        ArgumentCaptor<Point> pos = ArgumentCaptor.forClass(Point.class);
        ArgumentCaptor<Integer> st = ArgumentCaptor.forClass(Integer.class);
        verify(target, atLeastOnce()).setPosition(pos.capture());
        verify(target, atLeastOnce()).setStance(st.capture());
        assertEquals(last.getPosition(), pos.getValue());
        assertEquals(last.getNewstate(), st.getValue());
    }

    @Test
    void downJumpDropsToTheLowerPlatformWithKeys() {
        BotBody b = body(new int[][]{{1, -400, 0, 400, 0, 0, 0}, {2, -400, 120, 400, 120, 0, 0}}, NO_LADDERS, 0, 0);
        BotNav.Edge drop = new BotNav.Edge(1, 2, BotNav.Kind.DROP, 0, 0, 120);
        for (int i = 0; i < 40 && b.phys.yi() < 120; i++) {
            hold(b, 50, b.keys(drop, null));
        }
        assertEquals(120, b.phys.yi());
    }

    @Test
    void runsUpAndJumpsOntoAHigherPlatform() {
        BotBody b = body(new int[][]{{1, -400, 0, 400, 0, 0, 0}, {2, 100, -50, 400, -50, 0, 0}}, NO_LADDERS, 0, 0);
        BotNav.Plat from = new BotNav.Plat(1, -400, 400, 0, 0);
        BotNav.Edge jump = new BotNav.Edge(1, 2, BotNav.Kind.JUMP, 40, 120, -50);
        for (int i = 0; i < 60 && b.phys.yi() != -50; i++) {
            hold(b, 50, b.keys(jump, from));
        }
        assertEquals(-50, b.phys.yi());
        assertTrue(b.phys.xi() >= 100);
    }

    @Test
    void climbsARopeUpAndBackDown() {
        int[][] fhs = {{1, -400, 0, 400, 0, 0, 0}, {2, -400, -120, 400, -120, 0, 0}};
        int[][] rope = {{50, -118, -30, 0}};
        BotBody b = body(fhs, rope, 0, 0);
        BotNav.Edge up = new BotNav.Edge(1, 2, BotNav.Kind.ROPE, 50, 50, -120);
        for (int i = 0; i < 80 && b.phys.yi() != -120; i++) {
            hold(b, 50, b.keys(up, null));
        }
        assertEquals(-120, b.phys.yi());
        BotNav.Edge down = new BotNav.Edge(2, 1, BotNav.Kind.ROPE, 50, 50, 0);
        for (int i = 0; i < 80 && b.phys.yi() != 0; i++) {
            hold(b, 50, b.keys(down, null));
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
            byte[] mv = b.advance(t, b.keys(up, null));
            if (mv != null && b.phys.climbing()) {
                List<LifeMovementFragment> frags = new Parse().parse(mv);
                onRope = (AbsoluteLifeMovement) frags.get(frags.size() - 1);
            }
        }
        assertTrue(onRope != null, "a rope fragment was sent");
        assertEquals(-2, onRope.getFh(), "second ladderRope entry: client sends -dwSN, not a foothold id");
        assertTrue(onRope.getNewstate() == 16 || onRope.getNewstate() == 17);
    }
}
