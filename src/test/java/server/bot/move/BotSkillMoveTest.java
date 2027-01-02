package server.bot.move;

import client.Character;
import client.Client;
import client.Job;
import client.SkillFactory;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.MovePlayerHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotMaps;
import server.bot.BotPackets;
import server.bot.physics.BotPhysics;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotSkillMoveTest {
    private static final int HENESYS = 100000000;

    @BeforeAll
    static void load() {
        server.TimerManager.getInstance().start();
        SkillFactory.loadAllSkills();
    }

    private static Character caster(Job job, int skill, int level, MapleMap map) throws Exception {
        Client client = Mockito.mock(Client.class);
        Character chr = Mockito.spy(Character.getDefault(client));
        Mockito.doReturn(Mockito.mock(client.autoban.AutobanManager.class)).when(chr).getAutobanManager();
        Mockito.doReturn(900_000 + job.getId() + skill).when(chr).getId();
        Mockito.when(client.getPlayer()).thenReturn(chr);
        chr.setJob(job);
        chr.setMap(map);
        chr.changeSkillLevel(SkillFactory.getSkill(skill), (byte) level, level, -1);
        java.lang.reflect.Field max = client.AbstractCharacterObject.class.getDeclaredField("localmaxmp");
        max.setAccessible(true);
        max.setInt(chr, 2000);
        chr.updateMp(2000);
        return chr;
    }

    /** The movement data through the real MOVE_PLAYER handler: the v84 header, then the fragments. */
    private static void send(Character chr, byte[] move) {
        OutPacket o = new ByteBufOutPacket();
        for (int i = 0; i < 33; i++) {
            o.writeByte(0);
        }
        for (byte b : move) {
            o.writeByte(b);
        }
        new MovePlayerHandler().handlePacket(BotPackets.in(o), chr.getClient());
    }

    /** The hop ends a physics step after the cast, as recorded. */
    private static byte[] landed(BotBody body, long t) {
        return body.advance(t, 0);
    }

    private static BotNav.Plat widest(BotNav nav) {
        return nav.plats.values().stream().max(Comparator.comparingInt(p -> p.x2() - p.x1())).get();
    }

    @Test
    void teleportMovesThroughTheRealHandlersAndSpendsMp() throws Exception {
        MapleMap map = BotMaps.real(HENESYS);
        BotNav nav = BotNav.of(map);
        BotNav.Plat p = widest(nav);
        Character chr = caster(Job.FP_WIZARD, 2101002, 10, map);
        server.bot.BotClock.useManual(System.currentTimeMillis());
        try {
        BotBody body = new BotBody(BotPhysics.forMap(map), p.cx(), p.y(), 0);
        int mp = chr.getMp();
        assertTrue(BotSkillMove.tryTeleport(chr, body, nav, new Point(p.cx() + 700, p.y()), 0));
        assertEquals(mp - SkillFactory.getSkill(2101002).getEffect(10).getMpCon(), chr.getMp());
        send(chr, landed(body, 100));
        assertEquals(p.cx() + BotSkillMove.teleportRange(10), body.phys.xi());
        assertEquals(body.phys.xi(), chr.getPosition().x);
        assertEquals(body.phys.yi(), chr.getPosition().y);
        assertNull(BotSkillMove.hop(nav, new Point(p.cx(), p.y()), new Point(p.cx() + 100, p.y()), 130, BotSkillMove.TELEPORT_MIN_LEG), "a short leg is walked");
        server.bot.BotClock.advance(400);
        assertFalse(BotSkillMove.tryTeleport(chr, body, nav, new Point(p.cx() + 1400, p.y()), 0), "the client refuses a Teleport within 600 ms of the last landing");
        server.bot.BotClock.advance(300);
        assertTrue(BotSkillMove.tryTeleport(chr, body, nav, new Point(p.cx() + 1400, p.y()), 0));
        landed(body, 200);
        MapleMap town = Mockito.mock(MapleMap.class); // BotMaps.real carries no town flag
        Mockito.when(town.isTown()).thenReturn(true);
        Mockito.doReturn(town).when(chr).getMap();
        server.bot.BotClock.advance(5000);
        int at = body.phys.xi();
        assertFalse(BotSkillMove.tryTeleport(chr, body, nav, new Point(at - 700, p.y()), 0), "owner: no Teleport in towns");
        assertEquals(at, body.phys.xi());
        } finally {
            server.bot.BotClock.useSystem();
        }
    }

    @Test
    void teleportRangeIsTheSkillWzRangeOfEachTeleport() {
        for (int id : new int[]{2101002, 2201002, 2301001, 12101003}) {
            for (int lv = 1; lv <= 20; lv++) {
                assertEquals(BotSkillMove.teleportRange(lv), BotSkillMove.teleportRange(id, lv), id + " level " + lv);
            }
        }
        for (int lv = 1; lv <= 20; lv++) {
            assertEquals(130 + lv, BotSkillMove.teleportRange(22101001, lv), "Evan level " + lv);
        }
        assertTrue(java.util.stream.IntStream.of(BotSkillMove.TELEPORT).anyMatch(i -> i == 12101003) && java.util.stream.IntStream.of(BotSkillMove.TELEPORT).anyMatch(i -> i == 22101001));
        assertTrue(java.util.stream.IntStream.of(BotSkillMove.HASTE).anyMatch(i -> i == 14101003));
    }

    @Test
    void evanTeleportsItsOwnRange() throws Exception {
        MapleMap map = BotMaps.real(HENESYS);
        BotNav nav = BotNav.of(map);
        BotNav.Plat p = widest(nav);
        Character chr = caster(Job.EVAN2, 22101001, 10, map);
        server.bot.BotClock.useManual(System.currentTimeMillis());
        try {
            BotBody body = new BotBody(BotPhysics.forMap(map), p.cx(), p.y(), 0);
            assertEquals(140, BotSkillMove.teleportRange(chr));
            assertTrue(BotSkillMove.tryTeleport(chr, body, nav, new Point(p.cx() + 700, p.y()), 0));
            landed(body, 100);
            assertEquals(p.cx() + 140, body.phys.xi());
        } finally {
            server.bot.BotClock.useSystem();
        }
    }

    /** v84 0x995c92: sideways onto the floor nearest his height, down onto the lowest floor in reach, never from the air. */
    @Test
    void teleportLandsWhereTheClientLandsIt() throws Exception {
        BotNav nav = Mockito.mock(BotNav.class);
        int[] floors = {20, 100, 160, 330}; // he stands on 100
        Mockito.when(nav.floorBelow(Mockito.anyInt(), Mockito.anyInt())).thenAnswer(i -> java.util.Arrays.stream(floors).filter(y -> y >= i.<Integer>getArgument(1))
                .mapToObj(y -> new Point(i.getArgument(0), y)).findFirst().orElse(null));
        Point at = new Point(0, 100);
        assertEquals(new Point(150, 100), BotSkillMove.teleportSideTo(nav, at, 1, 150), "his own height, not the ledge above");
        assertEquals(new Point(150, 160), BotSkillMove.teleportSideTo(nav, new Point(0, 180), 1, 150));
        assertNull(BotSkillMove.teleportSideTo(nav, new Point(0, 245), 1, 150), "80 px is too far");
        BotNav slope = Mockito.mock(BotNav.class);
        Mockito.when(slope.floorBelow(Mockito.anyInt(), Mockito.anyInt())).thenReturn(new Point(150, 100));
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> assertEquals(100, BotSkillMove.teleportSideTo(slope, at, 1, 150).y));
        BotNav.Plat under = new BotNav.Plat(1, -500, 500, 160, 160);
        assertEquals(160, BotSkillMove.updown(nav, 0, 100, under, 150).y);
        assertEquals(330, BotSkillMove.updown(nav, 0, 100, under, 230).y, "the lowest floor in reach");
        MapleMap map = BotMaps.real(HENESYS);
        BotNav real = BotNav.of(map);
        BotNav.Plat p = widest(real);
        Character chr = caster(Job.FP_WIZARD, 2101002, 20, map);
        BotBody body = new BotBody(BotPhysics.forMap(map), p.cx(), p.y() - 60, 0);
        assertFalse(body.phys.onGround());
        int mp = chr.getMp();
        assertFalse(BotSkillMove.tryTeleport(chr, body, real, new Point(p.cx() + 700, p.y()), 0), "the client refuses it in the air");
        assertEquals(mp, chr.getMp());
    }

    @Test
    void teleportGoesUpAndDownOntoTheNextPlatformWithinRange() throws Exception {
        BotNav nav = BotNav.of(BotMaps.real(221023700));
        int ups = 0, downs = 0;
        for (BotNav.Plat lo : nav.plats.values()) {
            for (BotNav.Plat hi : nav.plats.values()) {
                int x = Math.max(lo.x1(), hi.x1()) + 5;
                if (hi.y() >= lo.y() || x > Math.min(lo.x2(), hi.x2()) - 5 || nav.floorBelow(x, hi.y() + 2) == null || nav.floorBelow(x, hi.y() + 2).y != lo.y()) {
                    continue; // hi straight over lo, nothing between
                }
                Point up = BotSkillMove.updown(nav, x, lo.y(), hi, 150);
                Point down = BotSkillMove.updown(nav, x, hi.y(), lo, 150);
                boolean near = lo.y() - hi.y() <= 150;
                Point first = nav.floorBelow(x, lo.y() - 150); // the client lands on the first floor under the point range px up
                assertEquals(near && first != null && first.y == hi.y(), up != null && up.y == hi.y(), "up from " + lo + " to " + hi);
                Point next = nav.floorBelow(x, lo.y() + 1); // down he lands on the lowest floor in range, else on the next one within twice the range
                boolean lowest = near ? next == null || next.y > hi.y() + 150 : lo.y() < hi.y() + 300;
                assertEquals(lowest, down != null && down.y == lo.y(), "down from " + hi + " to " + lo);
                ups += up != null ? 1 : 0;
                downs += down != null ? 1 : 0;
            }
        }
        assertTrue(ups > 0 && downs > 0, "no stacked pair in range on Eos 37F");
    }
    @Test
    void flashJumpCarriesFartherThroughTheRealHandlersAndSpendsMp() throws Exception {
        MapleMap map = BotMaps.real(HENESYS);
        BotNav nav = BotNav.of(map);
        BotNav.Plat p = widest(nav);
        Character chr = caster(Job.HERMIT, 4111006, 20, map);
        BotBody plain = new BotBody(BotPhysics.forMap(map), p.cx(), p.y(), 0);
        BotBody flash = new BotBody(BotPhysics.forMap(map), p.cx(), p.y(), 0);
        long t = 0;
        for (BotBody b : new BotBody[]{plain, flash}) {
            for (t = 50; t <= 300; t += 50) {
                b.advance(t, BotPhysics.RIGHT | BotPhysics.JUMP);
            }
        }
        assertTrue(!flash.phys.onGround());
        int mp = chr.getMp();
        assertTrue(BotSkillMove.tryFlashJump(chr, flash, new Point(p.cx() + 900, p.y()), 0));
        assertEquals(mp - SkillFactory.getSkill(4111006).getEffect(20).getMpCon(), chr.getMp());
        for (long u = t; u <= t + 600; u += 50) {
            plain.advance(u, BotPhysics.RIGHT);
            byte[] m = flash.advance(u, BotPhysics.RIGHT);
            if (m != null) {
                send(chr, m);
            }
        }
        assertTrue(flash.phys.xi() > plain.phys.xi() + 100, "the impulse carries him past a plain jump");
        assertTrue(chr.getPosition().x > p.cx() + 100);
    }

    @Test
    void fragmentBytesFollowTheClientsEncode() {
        assertEquals("0104" + "6400" + "C800" + "0700" + "04" + "1E00", hex(BotBody.encode(List.of(new int[]{4, 100, 200, 0, 0, 7, 4, 30, 0}))));
        assertEquals("0106" + "2C01" + "06FF" + "06" + "1E00", hex(BotBody.encode(List.of(new int[]{6, 300, -250, 0, 0, 0, 6, 30, 0}))));
    }

    private static String hex(byte[] b) {
        StringBuilder h = new StringBuilder();
        for (byte x : b) {
            h.append(String.format("%02X", x));
        }
        return h.toString();
    }
}
