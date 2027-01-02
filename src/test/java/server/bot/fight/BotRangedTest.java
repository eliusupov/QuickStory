package server.bot.fight;

import client.Character;
import client.Client;
import client.Job;
import client.Skill;
import client.SkillFactory;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.channel.handlers.RangedAttackHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import tools.DatabaseConnection;
import server.bot.Bot;
import server.bot.BotPackets;
import server.ItemInformationProvider;
import server.life.LifeFactory;
import server.life.Monster;
import server.life.MonsterStats;
import server.maps.MapleMap;

import java.awt.Point;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;

class BotRangedTest {
    private static final int CROSSBOW = 1462000, BOW = 1452000, ARROW = 2060000, ARROW_BLOW = 3001004, HURRICANE = 3121004;
    private static final String TRUTH = "/client-truth-ranged.log"; // fixed sample of the owner's recorded shots

    private static MockedStatic<DatabaseConnection> db;

    @BeforeAll
    static void load() {
        db = Mockito.mockStatic(DatabaseConnection.class);
        db.when(DatabaseConnection::getConnection).thenAnswer(i -> Mockito.mock(java.sql.Connection.class, Mockito.RETURNS_DEEP_STUBS));
        server.TimerManager.getInstance().start();
        SkillFactory.loadAllSkills();
    }

    @org.junit.jupiter.api.AfterAll
    static void unload() {
        db.close();
    }

    private record Shooter(Character chr, MapleMap map, Client client) {
    }

    private static Shooter shooter(int weaponId, int level, int... useItemAndQty) {
        Client client = Mockito.mock(Client.class);
        Character chr = Mockito.spy(Character.getDefault(client));
        Mockito.doReturn(Mockito.mock(client.autoban.AutobanManager.class)).when(chr).getAutobanManager();
        Mockito.when(client.getPlayer()).thenReturn(chr);
        MapleMap map = Mockito.mock(MapleMap.class);
        chr.setMap(map);
        chr.setJob(Job.HUNTER);
        chr.setLevel(level);
        chr.setPosition(new Point(0, 0));
        Equip weapon = (Equip) ItemInformationProvider.getInstance().getEquipById(weaponId);
        weapon.setPosition((short) -11);
        chr.getInventory(InventoryType.EQUIPPED).addItemFromDB(weapon);
        for (int i = 0; i < useItemAndQty.length; i += 2) {
            chr.getInventory(InventoryType.USE).addItem(new Item(useItemAndQty[i], (short) 0, (short) useItemAndQty[i + 1]));
        }
        chr.changeSkillLevel(SkillFactory.getSkill(ARROW_BLOW), (byte) 20, 20, -1);
        chr.updateMaxHpMaxMp(2000, 2000);
        chr.updateHpMp(2000, 2000);
        chr.equipChanged();
        return new Shooter(chr, map, client);
    }

    private static Monster liveMob(MapleMap map, int oid, int x) {
        Monster m = LifeFactory.getMonster(100100);
        m.setPosition(new Point(x, 0));
        m.setObjectId(oid);
        m.setMap(map);
        Mockito.when(map.getAggroCoordinator()).thenReturn(Mockito.mock(net.server.coordinator.world.MonsterAggroCoordinator.class));
        Mockito.when(map.getMonsterByOid(oid)).thenReturn(m);
        return m;
    }

    /** Builds the packet the way BotRanged.send does, from the shot's own pieces. */
    private static byte[] packet(Shooter s, Monster mob, int skill) {
        Character chr = s.chr();
        List<BotAmmo.Stack> bag = BotAmmo.bag(chr);
        BotAmmo.Stack used = BotAmmo.stack(BOW, chr.getLevel(), bag, 1);
        BotFight.Attacker att = BotFight.attacker(chr, BOW, 5, 0, 0);
        BotTiming.Move mv = BotTiming.move(skill, BOW, chr.getLevel(), 5, false, 0);
        BotAttack.Swing sw = new BotAttack.Swing(skill, skill == 0 ? null : SkillFactory.getSkill(skill).getEffect(20), List.of(mob), false);
        List<BotPackets.Hit> hits = BotRanged.hits(chr, sw, BOW, used, att, mv, bag, false);
        byte[] raw = BotPackets.ranged(new BotPackets.Attack(skill, 0, 0, mv.code(), false, 5, 0, hits)).getBytes();
        return BotRanged.finish(raw, 12345, used == null ? 0 : used.slot(), chr.getPosition());
    }

    @Test
    void aBotShotLandsThroughTheRealHandlerAndSpendsAnArrow() {
        Bot.rng = new Random(7);
        Shooter s = shooter(BOW, 31, ARROW, 500);
        Monster mob = liveMob(s.map(), 77, 150);
        for (int i = 0; i < 30; i++) {
            new RangedAttackHandler().handlePacket(BotRanged.wrap(packet(s, mob, 0)), s.client());
        }
        ArgumentCaptor<Integer> dmg = ArgumentCaptor.forClass(Integer.class);
        Mockito.verify(s.map(), Mockito.atLeastOnce()).damageMonster(any(), eq(mob), dmg.capture(), anyShort());
        assertTrue(dmg.getAllValues().stream().allMatch(d -> d > 0));
        assertEquals(470, s.chr().getInventory(InventoryType.USE).getItem((short) 1).getQuantity());
    }

    @Test
    void withoutAProjectileTheServerDropsTheShotAndTheBotDoesNotPickIt() {
        Bot.rng = new Random(7);
        Shooter s = shooter(BOW, 31);
        Monster mob = liveMob(s.map(), 77, 150);
        new RangedAttackHandler().handlePacket(BotRanged.wrap(packet(s, mob, 0)), s.client());
        Mockito.verify(s.map(), Mockito.never()).damageMonster(any(), any(), anyInt(), anyShort());
        assertTrue(!BotAmmo.canShoot(s.chr(), BOW, BotAmmo.bag(s.chr()), 0, null));
        assertNull(BotRanged.swing(s.chr(), BotStyle.DEFAULT, new Point(0, 0), BotRanged.Spacing.of(310), BOW, BotFight.attacker(s.chr(), BOW, 5, 0, 0), List.of(),
                (box, cap) -> List.of(mob), 0, new Random(1), null, why -> { }));
    }

    @Test
    void aSkillBeatsTheBasicShotWhenPayableAndNoAmmoMeansNoShot() {
        Character chr = Mockito.mock(Character.class);
        Skill blow = SkillFactory.getSkill(ARROW_BLOW);
        Map<Skill, Character.SkillEntry> skills = new LinkedHashMap<>();
        skills.put(blow, new Character.SkillEntry((byte) 20, 0, -1));
        Mockito.when(chr.getSkills()).thenReturn(skills);
        Mockito.when(chr.getSkillLevel(blow)).thenReturn((byte) 20);
        Mockito.when(chr.getJob()).thenReturn(Job.HUNTER);
        Mockito.when(chr.getLevel()).thenReturn(31);
        Mockito.when(chr.getBuffedValue(any(client.BuffStat.class))).thenReturn(null);
        Mockito.when(chr.getMp()).thenReturn(500);
        Mockito.when(chr.getHp()).thenReturn(1000);
        Mockito.when(chr.getCurrentMaxHp()).thenReturn(1000);
        Monster mob = Mockito.mock(Monster.class);
        MonsterStats stats = Mockito.mock(MonsterStats.class);
        Mockito.when(stats.getPDDamage()).thenReturn(30);
        Mockito.when(mob.getStats()).thenReturn(stats);
        Mockito.when(mob.getId()).thenReturn(100100);
        Mockito.when(mob.getLevel()).thenReturn(30);
        Mockito.when(mob.getHp()).thenReturn(5000);
        BotFight.Attacker a = new BotFight.Attacker(100, 50, 3.4, 60, 0, 100, 31, BOW, 5, 0.5, 0.2);
        List<BotAmmo.Stack> bag = List.of(new BotAmmo.Stack((short) 1, ARROW, 500));
        BotAttack.Swing sw = BotRanged.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotRanged.Spacing.of(310), BOW, a, bag, (box, cap) -> List.of(mob), 0, new Random(1), false, why -> { });
        assertNotNull(sw);
        assertEquals(ARROW_BLOW, sw.skill());
        assertNull(BotRanged.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotRanged.Spacing.of(310), BOW, a, List.of(), (box, cap) -> List.of(mob), 0, new Random(1), false, why -> { }));
    }

    @Test
    void aLearnedHurricaneThatOutDamagesTheRestIsPickedAndSentThroughBotKeydown() throws Exception {
        Bot.rng = new Random(7);
        Shooter s = shooter(BOW, 70, ARROW, 500);
        Character chr = s.chr();
        chr.changeSkillLevel(SkillFactory.getSkill(ARROW_BLOW), (byte) 0, 0, -1);
        chr.changeSkillLevel(SkillFactory.getSkill(HURRICANE), (byte) 10, 10, -1);
        java.lang.reflect.Field max = client.AbstractCharacterObject.class.getDeclaredField("localmaxmp");
        max.setAccessible(true);
        max.setInt(chr, 2000);
        chr.updateMp(2000);
        Monster mob = liveMob(s.map(), 77, 150);
        BotAttack.Swing sw = BotRanged.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotRanged.Spacing.of(312), BOW, BotFight.attacker(chr, BOW, 5, 0, 0), BotAmmo.bag(chr),
                (box, cap) -> List.of(mob), 0, new Random(1), false, why -> { });
        assertNotNull(sw);
        assertEquals(HURRICANE, sw.skill());
        Bot b = new Bot();
        b.bot = chr;
        BotRanged.INSTANCE.send(b, sw);
        Mockito.verify(s.map(), Mockito.timeout(3000).atLeastOnce()).damageMonster(any(), eq(mob), Mockito.intThat(d -> d > 0), anyShort());
    }

    private record Row(byte[] b, String map) {
    }

    private static List<Row> recorded() throws IOException {
        List<Row> rows = new ArrayList<>();
        String text;
        try (java.io.InputStream in = BotRangedTest.class.getResourceAsStream(TRUTH)) {
            text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        for (String line : text.split("\n")) {
            String[] p = line.split("\t");
            if (p.length >= 5 && p[1].equals("RANGED_ATTACK") && p[3].length() / 2 == Integer.parseInt(p[2]) && p[3].length() / 2 == 86) {
                rows.add(new Row(HexFormat.of().parseHex(p[3]), p[4]));
            }
        }
        assumeTrue(!rows.isEmpty(), "no full recorded rows");
        return rows;
    }

    @Test
    void headAndBodyEqualTheOwnersRecordedArrowBlowEveryKnowableByte() throws IOException {
        for (Row r : recorded()) {
            ByteBuffer b = ByteBuffer.wrap(r.b()).order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt(18) != ARROW_BLOW) {
                continue;
            }
            Point mobPos = new Point(b.getShort(60), b.getShort(62));
            Point player = new Point(b.getShort(78), b.getShort(80));
            BotPackets.Hit h = new BotPackets.Hit(b.getInt(52), mobPos, b.getShort(68), new int[]{b.getInt(70)}, b.get(56), b.get(57) & 0xFF, b.get(58), 1);
            byte[] mine = BotRanged.finish(BotPackets.ranged(new BotPackets.Attack(ARROW_BLOW, 0, b.get(38), b.get(39), (b.get(40) & 0x80) != 0, b.get(42), b.get(0), List.of(h))).getBytes(),
                    b.getInt(43), b.getShort(47), player);
            assertEquals(r.b().length, mine.length);
            for (int i = 0; i < mine.length; i++) {
                boolean unknowable = i >= 22 && i < 30 || i >= 64 && i < 68 || i >= 74 && i < 78; // random bytes, the mob's second position, the per-hit crc
                unknowable |= i == 59 && r.b()[i] == 0; // the client's calc-damage stat index of that mob: 0 in a few recorded shots
                if (!unknowable) {
                    assertEquals(r.b()[i], mine[i], "byte " + i + " on map " + r.map());
                }
            }
        }
    }

    @Test
    void theBallDelayFollowsTheRecordedRowsWithinAFewMs() throws IOException {
        BotTiming.Move[] mv = {BotTiming.move(ARROW_BLOW, BOW, 31, 5, false, 0), BotTiming.move(ARROW_BLOW, CROSSBOW, 31, 5, false, 0)};
        assertEquals(22, mv[0].code(), "the recorded action byte of a bow shot, 23 for a crossbow");
        assertEquals(23, mv[1].code());
        int rows = 0, close = 0;
        for (Row r : recorded()) {
            ByteBuffer b = ByteBuffer.wrap(r.b()).order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt(18) != ARROW_BLOW) {
                continue;
            }
            int predicted = mv[b.get(39) - 22].hitMs() + BotRanged.BALL_LEAD_MS + (int) Math.round(BotRanged.TRAVEL_MS_PER_PX * Math.abs(b.getShort(60) - b.getShort(78)));
            close += Math.abs(b.getShort(68) - predicted) <= 25 ? 1 : 0;
            rows++;
        }
        assertTrue(rows > 0);
        assertTrue(close >= rows * 0.95, close + " of " + rows + " recorded delays within 25 ms"); // a moving mob shifts a few rows
    }

    @Test
    void onlyThievesAndMeleeClassesMayAttackInTheAir() {
        for (int job : new int[]{200, 211, 222, 232, 1200, 2200, 300, 312, 321, 1300}) {
            assertFalse(BotEngage.airborneAttacks(job), "job " + job);
        }
        for (int job : new int[]{0, 100, 112, 400, 412, 422, 500, 522, 1100, 1412}) {
            assertTrue(BotEngage.airborneAttacks(job), "job " + job);
        }
    }

    @Test
    void spacingFollowsThePlaystyleTable() {
        assertEquals(120, BotRanged.Spacing.of(311).engageMinPx());
        assertEquals(800, BotRanged.Spacing.of(321).restockAtAmmo());
        assertEquals(0.35, BotRanged.Spacing.of(412).jumpAttackRate());
        assertEquals(0, BotRanged.Spacing.of(0).jumpAttackRate());
        assertEquals(0, BotRanged.Spacing.of(220).jumpAttackRate());
        assertEquals(0, BotRanged.Spacing.of(310).jumpAttackRate());
        assertEquals(0, BotRanged.Spacing.of(421).jumpAttackRate());
        assertEquals(0, BotRanged.Spacing.of(521).jumpAttackRate());
    }

    @Test
    void basicRangeIsTheWeaponBaseAndGrowsWithTheLearnedRangePassive() {
        Character chr = shooter(BOW, 31).chr();
        assertEquals(300, BotRanged.basicRangePx(chr, 45));
        chr.changeSkillLevel(SkillFactory.getSkill(3000002), (byte) 8, 8, -1);
        assertEquals(420, BotRanged.basicRangePx(chr, 45));
        assertEquals(200, BotRanged.basicRangePx(chr, 49));
        chr.changeSkillLevel(SkillFactory.getSkill(4000001), (byte) 8, 8, -1);
        assertEquals(400, BotRanged.basicRangePx(chr, 47));
        assertEquals(0, BotRanged.basicRangePx(chr, 30));
    }

    @Test
    void aShotReachesTheMobsTheOwnersShotsHit() {
        int[][] hits = {{4230118, 225, -48, 4001344}, {4230118, 275, -46, 4001344}, {4230117, 288, 110, 4001344}, {4230117, -128, -42, 4001344}, // client-truth.log: mob, its place from the shooter's, skill
                {1210100, 234, 60, 3001004}, {9300005, 231, 66, 3001004}, {2230131, -235, -43, 3001004}, {1210100, 356, -53, 3001004}};
        for (int[] h : hits) {
            Point mob = new Point(h[1], h[2]);
            java.awt.Rectangle body = BotHit.bounds(h[0]);
            assertTrue(BotHit.reaches(mob, BotRanged.reach(new Point(0, 0), h[1] < 0, h[3], null, 420, BotRanged.Spacing.DEFAULTS.full()), body), java.util.Arrays.toString(h));
            assertTrue(!BotHit.reaches(new Point(h[1], 3 * h[2]), BotRanged.reach(new Point(0, 0), h[1] < 0, h[3], null, 420, BotRanged.Spacing.DEFAULTS.full()), body), "too steep " + java.util.Arrays.toString(h));
        }
    }

    @Test
    void basicShotReachIsTheClientsLineAtBodyHeight() {
        java.awt.Rectangle r = BotRanged.reach(new Point(0, 0), true, 3201005, null, 420, BotRanged.Spacing.of(310));
        assertTrue(r.contains(-300, 0) && r.contains(-300, -30));
        assertTrue(!r.contains(-300, -60) && !r.contains(-300, 40) && !r.contains(-400, 0) && !r.contains(30, 0));
    }
}
