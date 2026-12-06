package server.bot;

import client.Character;
import client.Client;
import client.Job;
import client.Skill;
import client.SkillFactory;
import server.life.Element;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import net.packet.InPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.AbstractDealDamageHandler.AttackInfo;
import net.server.channel.handlers.AbstractDealDamageHandler;
import net.server.channel.handlers.TakeDamageHandler;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.StatEffect;
import server.life.Monster;
import server.life.MonsterStats;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BotPacketTest {
    static class Parse extends AbstractDealDamageHandler {
        @Override
        public void handlePacket(InPacket p, Client c) {
        }

        AttackInfo parse(InPacket p, Character c) {
            return parseDamage(p, c, false, false);
        }
    }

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
    void attackPacketParsesToTargetsAndDamage() {
        Character c = chr(mock(MapleMap.class));
        Bot.Swing sw = new Bot.Swing(0, null, List.of(mob(7001, 100100, 450), mob(7002, 100101, 430)), true);
        AttackInfo a = new Parse().parse(in(Bot.attackPacket(sw, 9, 2, m -> m.getObjectId() - 6000)), c);
        assertEquals(0, a.skill);
        assertEquals(2, a.numAttacked);
        assertEquals(2, a.numDamage);
        assertEquals(List.of(1001, 1001), a.targets.get(7001).damageLines());
        assertEquals(List.of(1002, 1002), a.targets.get(7002).damageLines());
        assertEquals(9, a.direction, "action index is the low byte of the action short");
        assertEquals(0x80, a.stance & 0xFF, "facing left is bit 15 of the action short");
    }

    @Test
    void skillAttackParsesSkillId() {
        Character c = chr(mock(MapleMap.class));
        Skill sk = mock(Skill.class);
        StatEffect fx = mock(StatEffect.class);
        when(sk.getId()).thenReturn(1111004);
        when(sk.getEffect(anyInt())).thenReturn(fx);
        when(sk.getElement()).thenReturn(Element.NEUTRAL);
        when(fx.getDamage()).thenReturn(300);
        when(fx.getAttackCount()).thenReturn(3);
        when(c.getSkillLevel(1111004)).thenReturn(5);
        when(c.getSkillLevel(any(Skill.class))).thenReturn((byte) 5);
        try (MockedStatic<SkillFactory> f = Mockito.mockStatic(SkillFactory.class)) {
            f.when(() -> SkillFactory.getSkill(1111004)).thenReturn(sk);
            Bot.Swing sw = new Bot.Swing(1111004, fx, List.of(mob(7001, 100100, 450)), false);
            AttackInfo a = new Parse().parse(in(Bot.attackPacket(sw, 9, 3, m -> 500)), c);
            assertEquals(1111004, a.skill);
            assertEquals(1, a.numAttacked);
            assertEquals(List.of(500, 500, 500), a.targets.get(7001).damageLines());
            assertEquals(0, a.stance & 0xFF);
        }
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

    @Test
    void weaponActionIsOneTheWeaponHas() {
        assertEquals(9, BotFight.weapon(1402000)[5], "2H sword swings swingT1; it has no swingO1");
        assertEquals(5, BotFight.weapon(0)[5]);
    }
}
