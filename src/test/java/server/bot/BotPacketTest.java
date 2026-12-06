package server.bot;

import client.Character;
import client.Client;
import client.Job;
import client.SkillFactory;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import net.packet.InPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.TakeDamageHandler;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.life.Monster;
import server.life.MonsterStats;
import server.maps.MapleMap;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BotPacketTest {
    private static InPacket in(OutPacket o) {
        return new ByteBufInPacket(Unpooled.wrappedBuffer(o.getBytes()));
    }

    private static Monster mob(int oid, int id, int x) {
        Monster m = mock(Monster.class);
        when(m.getObjectId()).thenReturn(oid);
        when(m.getId()).thenReturn(id);
        when(m.getPosition()).thenReturn(new Point(x, 100));
        return m;
    }

    private static Character chr(MapleMap map) {
        Character c = mock(Character.class);
        when(c.getMap()).thenReturn(map);
        when(c.getJob()).thenReturn(Job.FIGHTER);
        when(c.getPosition()).thenReturn(new Point(500, 100));
        when(c.getBuffedValue(any(client.BuffStat.class))).thenReturn(null);
        when(c.getAutobanManager()).thenReturn(mock(client.autoban.AutobanManager.class));
        when(c.calculateMaxBaseDamage(anyInt())).thenReturn(1000);
        return c;
    }

    @Test
    void hitPacketLandsOnTheCharacter() {
        MapleMap map = mock(MapleMap.class);
        Character c = chr(map);
        Client cl = mock(Client.class);
        when(cl.getPlayer()).thenReturn(c);
        Monster m = mob(7001, 100100, 450);
        when(m.getStats()).thenReturn(mock(MonsterStats.class));
        when(map.getMapObject(7001)).thenReturn(m);
        try (MockedStatic<SkillFactory> f = Mockito.mockStatic(SkillFactory.class)) {
            new TakeDamageHandler().handlePacket(in(Bot.hitPacket(m, 37, 480)), cl);
        }
        verify(c).addMPHP(-37, 0);
    }
}
