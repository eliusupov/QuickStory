package server.bot;

import client.Character;
import client.Client;
import client.Job;
import client.Skill;
import client.SkillFactory;
import client.autoban.AutobanManager;
import constants.skills.Brawler;
import constants.skills.Bowmaster;
import constants.skills.Evan;
import net.packet.InPacket;
import net.packet.Packet;
import net.server.channel.handlers.AbstractDealDamageHandler;
import net.server.channel.handlers.TakeDamageHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.StatEffect;
import server.life.Element;
import server.life.Monster;
import server.life.MonsterStats;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;

/** Each builder's packet through the server's own parser (parseDamage / TakeDamageHandler) must give back every field. */
class BotPacketsTest {
    private static final class Parser extends AbstractDealDamageHandler {
        @Override
        public void handlePacket(InPacket p, Client c) {
        }

        AttackInfo parse(InPacket p, Character chr, boolean ranged, boolean magic) {
            return parseDamage(p, chr, ranged, magic);
        }
    }

    private static Character chr(int skill, int level) {
        Character chr = Mockito.mock(Character.class);
        Mockito.when(chr.getJob()).thenReturn(Job.FIGHTER);
        Mockito.when(chr.getSkillLevel(anyInt())).thenAnswer(i -> i.getArgument(0, Integer.class) == skill ? level : 0);
        Mockito.when(chr.getSkillLevel(any(Skill.class))).thenReturn((byte) level);
        Mockito.when(chr.getMap()).thenReturn(Mockito.mock(MapleMap.class));
        Mockito.when(chr.calculateMaxBaseDamage(anyInt())).thenReturn(1_000_000);
        Mockito.when(chr.getTotalMagic()).thenReturn(1000);
        Mockito.when(chr.getBuffedValue(any(client.BuffStat.class))).thenReturn(null);
        return chr;
    }

    private static Skill skill() {
        StatEffect fx = Mockito.mock(StatEffect.class);
        Mockito.when(fx.getDamage()).thenReturn(100);
        Mockito.when(fx.getMatk()).thenReturn((short) 1000);
        Mockito.when(fx.getBulletCount()).thenReturn((short) 10);
        Mockito.when(fx.getAttackCount()).thenReturn(10);
        Skill sk = Mockito.mock(Skill.class);
        Mockito.when(sk.getElement()).thenReturn(Element.NEUTRAL);
        Mockito.when(sk.getEffect(anyInt())).thenReturn(fx);
        return sk;
    }

    private static AbstractDealDamageHandler.AttackInfo roundTrip(BotPackets.Attack a, int kind, int level) {
        Skill sk = skill();
        try (MockedStatic<SkillFactory> sf = Mockito.mockStatic(SkillFactory.class)) {
            sf.when(() -> SkillFactory.getSkill(anyInt())).thenReturn(sk);
            InPacket in = BotPackets.in(kind == 0 ? BotPackets.closeRange(a) : kind == 1 ? BotPackets.ranged(a) : BotPackets.magic(a));
            AbstractDealDamageHandler.AttackInfo r = new Parser().parse(in, chr(a.skill(), level), kind == 1, kind == 2);
            assertEquals(0, in.available(), "parser must consume the whole packet");
            return r;
        }
    }

    private static void check(BotPackets.Attack a, int kind, int level) {
        AbstractDealDamageHandler.AttackInfo r = roundTrip(a, kind, level);
        int lines = a.hits().isEmpty() ? 1 : a.hits().get(0).damage().length;
        assertEquals(a.skill(), r.skill);
        assertEquals(a.skill() > 0 ? level : 0, r.skilllevel);
        assertEquals(a.option(), r.display);
        assertEquals(a.action(), r.direction);
        assertEquals(a.left() ? (byte) 0x80 : 0, (byte) r.stance);
        assertEquals(a.speed(), r.speed);
        assertEquals(a.hits().size(), r.numAttacked);
        assertEquals(lines, r.numDamage);
        assertEquals(a.hits().size() << 4 | lines, r.numAttackedAndDamage);
        assertEquals(a.hits().size(), r.targets.size());
        for (BotPackets.Hit h : a.hits()) {
            AbstractDealDamageHandler.AttackTarget t = r.targets.get(h.oid());
            assertEquals((short) h.delayMs(), t.delay());
            assertEquals(java.util.Arrays.stream(h.damage()).boxed().toList(), t.damageLines());
            assertEquals((byte) h.hitAction(), (byte) t.hitAction());
        }
        if (kind == 1) {
            assertEquals(a.left() ? (byte) 0x80 : 0, (byte) r.rangedirection);
        }
    }

    private static List<BotPackets.Hit> hits() {
        return List.of(new BotPackets.Hit(1001, new Point(100, 50), 540, new int[]{1200, 0, 1534}, 6, 0x85, 0, 0),
                new BotPackets.Hit(1002, new Point(-300, 50), 600, new int[]{99, 100, 101}, 0xFF, 0x02, 0, 0));
    }

    @Test
    void closeRangeBasicAndSkillLeftAndRight() {
        check(new BotPackets.Attack(0, 0, 0, 5, false, 4, 1, hits()), 0, 0);
        check(new BotPackets.Attack(0, 0, 0, 16, true, 2, 1, hits()), 0, 0);
        check(new BotPackets.Attack(1001005, 0, 8, 73, true, 9, 1, hits()), 0, 20);
        check(new BotPackets.Attack(0, 0, 0, 5, true, 4, 1, List.of()), 0, 0);
    }

    /** The real client's ranged head (client-truth.log, 429 packets): key, four 0xFFFFFFFF, count|lines, skill, two random ints, 1C 18. */
    @Test
    void headMatchesTheRealClient() {
        byte[] b = BotPackets.ranged(new BotPackets.Attack(0, 0, 0, 22, false, 5, 0, List.of(new BotPackets.Hit(1, new Point(), 0, new int[]{5}, 6, 1, 0, 0)))).getBytes();
        assertEquals(0, b[0]);
        for (int i : new int[]{1, 2, 3, 4, 5, 6, 7, 8, 10, 11, 12, 13, 14, 15, 16, 17}) {
            assertEquals(-1, b[i], "dr byte " + i);
        }
        assertEquals(0x11, b[9]);
        assertEquals(0x1C, b[30]);
        assertEquals(0x18, b[31]);
        assertEquals(1, BotPackets.ranged(new BotPackets.Attack(0, 0, 0, 22, false, 5, 1, List.of())).getBytes()[0]);
    }

    @Test
    void foreActionMapsTheMoveActionTheWayTheClientDoes() {
        assertEquals(1, BotPackets.foreAction(4, false)); // stand (raw 2 << 1), facing right
        assertEquals(0x80 | 2, BotPackets.foreAction(7, false)); // move, facing left
        assertEquals(3, BotPackets.foreAction(12, false));
        assertEquals(1, BotPackets.foreAction(24, false)); // an attack action falls to 1
        assertEquals(0x80 | 38, BotPackets.foreAction(32, true)); // noFlip forces the facing bit
    }

    @Test
    void closeRangeChargeSkillCarriesCharge() {
        BotPackets.Attack a = new BotPackets.Attack(Brawler.CORKSCREW_BLOW, 777, 0, 5, false, 4, 1, hits());
        assertEquals(777, roundTrip(a, 0, 10).charge);
    }

    @Test
    void rangedBasicSkillAndKeyDownFamily() {
        check(new BotPackets.Attack(0, 0, 0, 22, false, 5, 1, hits()), 1, 0);
        check(new BotPackets.Attack(3001004, 0, 8, 22, true, 5, 1, hits()), 1, 5);
        check(new BotPackets.Attack(Bowmaster.HURRICANE, 600, 0, 22, true, 5, 1, hits()), 1, 10);
    }

    @Test
    void magicBasicSkillAndCharge() {
        check(new BotPackets.Attack(2001004, 0, 0, 48, false, 4, 1, hits()), 2, 10);
        BotPackets.Attack a = new BotPackets.Attack(Evan.FIRE_BREATH, 1500, 0, 48, true, 4, 1, hits());
        check(a, 2, 10);
        assertEquals(1500, roundTrip(a, 2, 10).charge);
    }

    private static List<Object> hurt(int oid, int mobId, InPacket in) {
        Character chr = Mockito.mock(Character.class);
        Client c = Mockito.mock(Client.class);
        MapleMap map = Mockito.mock(MapleMap.class);
        Monster mob = Mockito.mock(Monster.class);
        MonsterStats stats = Mockito.mock(MonsterStats.class);
        Mockito.when(c.getPlayer()).thenReturn(chr);
        Mockito.when(chr.getMap()).thenReturn(map);
        Mockito.when(chr.getId()).thenReturn(77);
        Mockito.when(chr.getBuffedValue(any(client.BuffStat.class))).thenReturn(null);
        Mockito.when(chr.getJob()).thenReturn(Job.FIGHTER);
        Mockito.when(chr.getAutobanManager()).thenReturn(Mockito.mock(AutobanManager.class));
        Mockito.when(map.getMapObject(oid)).thenReturn(mob);
        Mockito.when(mob.getId()).thenReturn(mobId);
        Mockito.when(mob.getStats()).thenReturn(stats);
        Mockito.when(stats.loseItem()).thenReturn(null);
        new TakeDamageHandler().handlePacket(in, c);
        ArgumentCaptor<Packet> sent = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(map).broadcastMessage(eq(chr), sent.capture(), eq(false));
        InPacket p = new net.packet.ByteBufInPacket(io.netty.buffer.Unpooled.wrappedBuffer(sent.getValue().getBytes()));
        p.readShort(); // opcode
        int cid = p.readInt();
        byte from = p.readByte();
        int dmg = p.readInt();
        int mob2 = p.readInt();
        byte dir = p.readByte();
        p.readShort();
        int dmg2 = p.readInt();
        assertEquals(0, p.available());
        return List.of(cid, (int) from, dmg, mob2, (int) dir, dmg2);
    }

    @Test
    void touchAndMobAttackThroughTakeDamageHandler() {
        try (MockedStatic<SkillFactory> sf = Mockito.mockStatic(SkillFactory.class)) {
            assertEquals(List.of(77, -1, 345, 3000000, 1, 345),
                    hurt(4242, 3000000, BotPackets.in(BotPackets.touch(345, 3000000, 4242, true))));
            assertEquals(List.of(77, 0, 80, 3000000, 0, 80),
                    hurt(4242, 3000000, BotPackets.in(BotPackets.mobAttack(0, 80, 3000000, 4242, false))));
        }
    }
}
