package server.bot.party;

import client.Character;
import client.Client;
import client.Job;
import client.SkillFactory;
import net.server.channel.handlers.SummonDamageHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.Bot;
import server.bot.BotPackets;
import server.life.Monster;
import server.life.MonsterStats;
import server.maps.MapObject;
import server.maps.MapleMap;
import server.maps.Summon;
import server.maps.SummonMovementType;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

class BotSummonTest {
    private static final int PUPPET = 3111002, SILVER_HAWK = 3111005;

    @BeforeAll
    static void load() {
        server.TimerManager.getInstance().start();
        SkillFactory.loadAllSkills();
    }

    private static Monster mobAt(int oid, int x) {
        Monster m = Mockito.mock(Monster.class);
        MonsterStats stats = Mockito.mock(MonsterStats.class);
        Mockito.when(m.getStats()).thenReturn(stats);
        Mockito.when(m.getId()).thenReturn(100100);
        Mockito.when(m.getLevel()).thenReturn(1);
        Mockito.when(m.getExp()).thenReturn(10);
        Mockito.when(m.isAlive()).thenReturn(true);
        Mockito.when(m.getObjectId()).thenReturn(oid);
        Mockito.when(m.getPosition()).thenReturn(new Point(x, 300));
        return m;
    }

    private static Character ranger(MapleMap map) throws Exception {
        Client client = Mockito.mock(Client.class);
        Character chr = Mockito.spy(Character.getDefault(client));
        Mockito.doReturn(Mockito.mock(client.autoban.AutobanManager.class)).when(chr).getAutobanManager();
        Mockito.when(client.getPlayer()).thenReturn(chr);
        net.server.channel.Channel channel = Mockito.mock(net.server.channel.Channel.class);
        Mockito.when(channel.getPlayerStorage()).thenReturn(Mockito.mock(net.server.PlayerStorage.class));
        Mockito.when(client.getChannelServer()).thenReturn(channel);
        chr.setJob(Job.RANGER);
        chr.setMap(map);
        chr.setPosition(new Point(500, 300));
        for (int[] s : new int[][]{{PUPPET, 5}, {SILVER_HAWK, 10}}) {
            chr.changeSkillLevel(SkillFactory.getSkill(s[0]), (byte) s[1], s[1], -1);
        }
        java.lang.reflect.Field max = client.AbstractCharacterObject.class.getDeclaredField("localmaxmp");
        max.setAccessible(true);
        max.setInt(chr, 441);
        chr.updateMp(441);
        return chr;
    }

    private static MapleMap mapWith(List<Monster> mobs) {
        MapleMap map = Mockito.mock(MapleMap.class);
        Mockito.when(map.getId()).thenReturn(999_999_999);
        Mockito.when(map.getMapObjectsInRect(any(Rectangle.class), any())).thenReturn(List.<MapObject>copyOf(mobs));
        Mockito.when(map.getAllMonsters()).thenReturn(mobs);
        Mockito.when(map.monsters()).thenReturn(mobs);
        return map;
    }

    @Test
    void theCastGoesThroughTheRealHandlerAndTheSummonStandsWhereThePacketSaidIt() throws Exception {
        Bot b = new Bot();
        b.bot = ranger(mapWith(List.of(mobAt(1, 650), mobAt(2, 660))));
        assertFalse(BotSummon.tick(b, 1000), "2 mobs: no Puppet yet");
        assertNull(b.bot.getSummonByKey(PUPPET));
        b = new Bot();
        b.bot = ranger(mapWith(List.of(mobAt(1, 650), mobAt(2, 660), mobAt(3, 670), mobAt(4, 680))));
        assertTrue(BotSummon.tick(b, 1000));
        Summon puppet = b.bot.getSummonByKey(PUPPET);
        assertNotNull(puppet);
        assertEquals(new Point(600, 300), puppet.getPosition(), "100 px toward the mobs");
        assertTrue(b.bot.getMp() < 441);
        assertNull(b.bot.getSummonByKey(SILVER_HAWK), "no reagent in the bag: no Silver Hawk");
        assertTrue(BotSummon.isSummon(SILVER_HAWK) && BotSummon.isSummon(PUPPET) && BotSummon.isSummon(1321007) && !BotSummon.isSummon(1001004));
    }

    @Test
    void theAttackPacketIsReadBackByTheRealHandler() throws Exception {
        MapleMap map = Mockito.mock(MapleMap.class);
        Character chr = ranger(map);
        Monster mob = mobAt(41, 600);
        Mockito.when(map.getMonsterByOid(41)).thenReturn(mob);
        for (String f : new String[]{"localstr", "localdex"}) {
            java.lang.reflect.Field stat = Character.class.getDeclaredField(f);
            stat.setAccessible(true);
            stat.setInt(chr, 100);
        }
        Summon hawk = new Summon(chr, SILVER_HAWK, new Point(500, 300), SummonMovementType.CIRCLE_FOLLOW);
        hawk.setObjectId(77);
        chr.addSummon(SILVER_HAWK, hawk);
        List<BotSummon.Target> hits = List.of(new BotSummon.Target(41, 100100, new Point(600, 300), 100, 7, 6, 1, 0, 0));
        new SummonDamageHandler().handlePacket(BotPackets.in(BotSummon.packet(77, 5000, true, new Point(500, 300), new Point(500, 300), hits)), chr.getClient());
        Mockito.verify(map).damageMonster(chr, mob, 7, (short) 100);
    }

    @Test
    void summonDamageEqualsTheClientFunctionOnGoldenRows() {
        long[][] phys = { // job, level, str, dex, acc, pct, mob level, avoid, element state, rolls hit / - / stat, client damage
                {311, 100, 60, 300, 190, 80, 100, 10, 0, 1234567, 0, 7654321, 605},
                {312, 120, 90, 420, 260, 110, 125, 40, 2, 5000000, 0, 9999999, 627},
                {1311, 80, 200, 260, 150, 95, 85, 25, 3, 9876543, 0, 123456, 936},
                {1411, 70, 40, 180, 120, 70, 70, 0, 0, 4000000, 0, 5555555, 186},
                {111, 60, 150, 30, 100, 60, 90, 500, 0, 100000, 0, 9000000, 0},
                {1211, 90, 120, 50, 140, 100, 70, 5, 1, 7000000, 0, 3000000, 0}};
        for (long[] g : phys) {
            assertEquals((int) g[12], BotSummon.physical((int) g[0], (int) g[1], (int) g[2], (int) g[3], 40, (int) g[4], (int) g[5], (int) g[6], (int) g[7], (int) g[8],
                    new int[]{(int) g[9], (int) g[10], (int) g[11]}), "physical " + g[0]);
        }
        long[][] mag = { // job, level, int, luk, mad, mastery, pct, mob level, avoid, element state, rolls, client damage
                {212, 120, 300, 60, 330, 4, 120, 118, 30, 0, 3000000, 0, 5000000, 1449},
                {222, 130, 420, 80, 420, 5, 140, 140, 12, 3, 6500000, 0, 8000000, 4199},
                {232, 150, 500, 90, 500, 6, 150, 160, 60, 2, 2500000, 0, 100000, 0},
                {232, 100, 200, 40, 250, 1, 100, 110, 20, 1, 8000000, 0, 4000000, 0},
                {231, 70, 150, 30, 180, 2, 90, 120, 600, 0, 100000, 0, 4000000, 0},
                {1211, 60, 180, 30, 140, 3, 110, 60, 0, 0, 9999999, 0, 9999999, 679}};
        for (long[] g : mag) {
            assertEquals((int) g[13], BotSummon.magic((int) g[1], (int) g[2], (int) g[3], (int) g[4], (int) g[5], (int) g[6], (int) g[7], (int) g[8], (int) g[9],
                    new int[]{(int) g[10], (int) g[11], (int) g[12]}), "magic " + g[0]);
        }
    }

    @Test
    void theRangeBoxMirrorsWithTheFacing() {
        Point lt = new Point(-200, -150);
        Point rb = new Point(0, 30);
        assertEquals(new Rectangle(300, 150, 200, 180), BotSummon.box(new Point(500, 300), true, lt, rb));
        assertEquals(new Rectangle(500, 150, 200, 180), BotSummon.box(new Point(500, 300), false, lt, rb));
    }
}
