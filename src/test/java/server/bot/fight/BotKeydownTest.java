package server.bot.fight;

import client.Character;
import client.Client;
import client.Job;
import client.Skill;
import client.SkillFactory;
import constants.skills.Bowmaster;
import constants.skills.Brawler;
import constants.skills.ChiefBandit;
import constants.skills.FPArchMage;
import net.packet.InPacket;
import net.server.channel.handlers.AbstractDealDamageHandler;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.bot.BotPackets;
import server.StatEffect;
import server.life.Element;
import server.maps.MapItem;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

class BotKeydownTest {
    private static final class Parser extends AbstractDealDamageHandler {
        @Override
        public void handlePacket(InPacket p, Client c) {
        }

        AttackInfo parse(InPacket p, Character chr, boolean ranged, boolean magic) {
            return parseDamage(p, chr, ranged, magic);
        }
    }

    private static AbstractDealDamageHandler.AttackInfo parse(net.packet.OutPacket o, int skill, boolean ranged, boolean magic) {
        StatEffect fx = Mockito.mock(StatEffect.class);
        Mockito.when(fx.getDamage()).thenReturn(100);
        Mockito.when(fx.getMatk()).thenReturn((short) 1000);
        Mockito.when(fx.getBulletCount()).thenReturn((short) 10);
        Mockito.when(fx.getAttackCount()).thenReturn(10);
        Skill sk = Mockito.mock(Skill.class);
        Mockito.when(sk.getElement()).thenReturn(Element.NEUTRAL);
        Mockito.when(sk.getEffect(anyInt())).thenReturn(fx);
        Character chr = Mockito.mock(Character.class);
        Mockito.when(chr.getJob()).thenReturn(Job.FIGHTER);
        Mockito.when(chr.getSkillLevel(anyInt())).thenReturn(10);
        Mockito.when(chr.getSkillLevel(any(Skill.class))).thenReturn((byte) 10);
        Mockito.when(chr.getMap()).thenReturn(Mockito.mock(MapleMap.class));
        Mockito.when(chr.calculateMaxBaseDamage(anyInt())).thenReturn(1_000_000);
        Mockito.when(chr.getTotalMagic()).thenReturn(1000);
        try (MockedStatic<SkillFactory> sf = Mockito.mockStatic(SkillFactory.class)) {
            sf.when(() -> SkillFactory.getSkill(anyInt())).thenReturn(sk);
            InPacket in = BotPackets.in(o);
            AbstractDealDamageHandler.AttackInfo r = new Parser().parse(in, chr, ranged, magic);
            assertEquals(0, in.available(), "parser must consume the whole packet");
            assertEquals(skill, r.skill);
            return r;
        }
    }

    private static BotPackets.Hit hit(int oid, int... damage) {
        return new BotPackets.Hit(oid, new Point(100, 50), 540, damage, 6, 1, 0, 0);
    }

    @Test
    void theClientsKeydownSkillsAreHandled() {
        assertTrue(BotKeydown.handles(FPArchMage.BIG_BANG));
        assertTrue(BotKeydown.handles(Bowmaster.HURRICANE));
        assertTrue(BotKeydown.handles(ChiefBandit.MESO_EXPLOSION));
        assertFalse(BotKeydown.handles(1121001)); // Monster Magnet is a SPECIAL_MOVE
        assertFalse(BotKeydown.handles(0));
        assertEquals(2000, BotKeydown.maxChargeMs(Bowmaster.HURRICANE));
        assertEquals(1000, BotKeydown.maxChargeMs(FPArchMage.BIG_BANG));
    }

    @Test
    void physicalChargeScaleIsTenPercentUpToFull() {
        assertEquals(1000, BotKeydown.scale(1000, Brawler.CORKSCREW_BLOW, 1000));
        assertEquals(120, BotKeydown.scale(1000, Brawler.CORKSCREW_BLOW, 30)); // 30 x 90 / 1000 = 2, + 10 = 12 %
        assertEquals(0, BotKeydown.scale(0, Brawler.CORKSCREW_BLOW, 500));
    }

    @Test
    void bigBangAndHurricaneReleaseThroughTheServerParser() {
        AbstractDealDamageHandler.AttackInfo r = parse(BotKeydown.release(new BotPackets.Attack(FPArchMage.BIG_BANG, 1000, 0, 48, false, 4, 1, List.of(hit(7, 5, 6))), new Point()), FPArchMage.BIG_BANG, false, true);
        assertEquals(1000, r.charge);
        assertEquals(List.of(5, 6), r.targets.get(7).damageLines());
        r = parse(BotKeydown.release(new BotPackets.Attack(Bowmaster.HURRICANE, 0, 0, 22, true, 5, 1, List.of(hit(7, 5))), new Point()), Bowmaster.HURRICANE, true, false);
        assertEquals(List.of(5), r.targets.get(7).damageLines());
    }

    @Test
    void mesoExplosionPacketRoundTrips() {
        BotPackets.Attack a = new BotPackets.Attack(ChiefBandit.MESO_EXPLOSION, 0, 0, 5, false, 4, 1, List.of(hit(7, 11, 22, 33), hit(8, 44)));
        AbstractDealDamageHandler.AttackInfo r = parse(BotMesoExplosion.meso(a, List.of(1001, 1002, 1003), 540), ChiefBandit.MESO_EXPLOSION, false, false);
        assertEquals(2, r.numAttacked);
        assertEquals(List.of(11, 22, 33), r.targets.get(7).damageLines());
        assertEquals(List.of(44), r.targets.get(8).damageLines());
        assertEquals(List.of(1001, 1002, 1003), r.explodedMesos);
        assertEquals(540, (int) r.attackDelay);
    }

    @Test
    void mesoLineFollowsTheClientFormula() {
        assertEquals((int) (500 * 50 * 0.5 * 50000.0 / 55250.0), BotMesoExplosion.mesoLine(500, 50000, 0)); // meso > 1000: m / (m + 5250)
        assertEquals((int) (1000 * 50 * 0.5 * (0.82 * 100 + 28) / 5300.0), BotMesoExplosion.mesoLine(1000, 100, 0));
    }

    private static MapItem pile(int meso, int x) {
        MapItem m = Mockito.mock(MapItem.class);
        Mockito.when(m.getMeso()).thenReturn(meso);
        Mockito.when(m.getPosition()).thenReturn(new Point(x, 0));
        return m;
    }

    @Test
    void pilesAreTheNearestAttackCountLowestMesoFirst() {
        StatEffect fx = Mockito.mock(StatEffect.class);
        Mockito.when(fx.getLt()).thenReturn(new Point(-300, -100));
        Mockito.when(fx.getRb()).thenReturn(new Point(300, 100));
        Mockito.when(fx.getAttackCount()).thenReturn(2);
        MapleMap map = Mockito.mock(MapleMap.class);
        List<MapItem> all = List.of(pile(900, 250), pile(300, 40), pile(700, 10));
        Mockito.when(map.getMapObjectsInRect(any(), any())).thenReturn(new java.util.ArrayList<>(all));
        List<MapItem> got = BotMesoExplosion.piles(map, new Point(0, 0), true, fx);
        assertEquals(List.of(700, 300), got.stream().map(MapItem::getMeso).toList().reversed());
    }
}
