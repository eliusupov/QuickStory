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

    private static BotNav.Plat widest(BotNav nav) {
        return nav.plats.values().stream().max(Comparator.comparingInt(p -> p.x2() - p.x1())).get();
    }

    @Test
    void teleportMovesThroughTheRealHandlersAndSpendsMp() throws Exception {
        MapleMap map = BotMaps.real(HENESYS);
        BotNav nav = BotNav.of(map);
        BotNav.Plat p = widest(nav);
        Character chr = caster(Job.FP_WIZARD, 2101002, 10, map);
        BotBody body = new BotBody(BotPhysics.forMap(map), p.cx(), p.y(), 0);
        int mp = chr.getMp();
        assertTrue(BotSkillMove.tryTeleport(chr, body, nav, new Point(p.cx() + 700, p.y()), 0));
        assertEquals(mp - SkillFactory.getSkill(2101002).getEffect(10).getMpCon(), chr.getMp());
        assertEquals(p.cx() + BotSkillMove.teleportRange(10), body.phys.xi());
        send(chr, body.advance(100, 0));
        assertEquals(body.phys.xi(), chr.getPosition().x);
        assertEquals(body.phys.yi(), chr.getPosition().y);
        assertNull(BotSkillMove.hop(nav, new Point(p.cx(), p.y()), new Point(p.cx() + 100, p.y()), 130, BotSkillMove.TELEPORT_MIN_LEG), "a short leg is walked");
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
