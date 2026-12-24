package server.bot.fight;

import client.BuffStat;
import client.Character;
import client.Client;
import client.Job;
import client.Skill;

import client.SkillFactory;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.Server;
import net.server.channel.handlers.SpecialMoveHandler;
import net.server.world.Party;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.bot.BotPackets;
import server.life.Monster;
import server.life.MonsterStats;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

/** Basher (Fighter, level 33): Power Strike 1001004 and Slash Blast 1001005 at 20, Nimble Feet 1002, Sword Booster 1101004 at 5. */
class BotSkillsTest {
    private static final int POWER_STRIKE = 1001004, SLASH_BLAST = 1001005, NIMBLE_FEET = 1002, SWORD_BOOSTER = 1101004, IRON_BODY = 1001003, RAGE = 1101006;

    @BeforeAll
    static void load() {
        server.TimerManager.getInstance().start();
        SkillFactory.loadAllSkills();
    }

    private static Character basher(int hp, int mp) {
        Character chr = Mockito.mock(Character.class);
        Map<Skill, Character.SkillEntry> skills = new LinkedHashMap<>();
        int[][] learned = {{1000, 3}, {NIMBLE_FEET, 1}, {POWER_STRIKE, 20}, {SLASH_BLAST, 20}, {IRON_BODY, 5}, {SWORD_BOOSTER, 5}, {1100000, 10}};
        for (int[] s : learned) {
            Skill sk = SkillFactory.getSkill(s[0]);
            skills.put(sk, new Character.SkillEntry((byte) s[1], 0, -1));
            Mockito.when(chr.getSkillLevel(sk)).thenReturn((byte) s[1]);
        }
        Mockito.when(chr.getSkills()).thenReturn(skills);
        Mockito.when(chr.getJob()).thenReturn(Job.FIGHTER);
        Mockito.when(chr.getHp()).thenReturn(hp);
        Mockito.when(chr.getCurrentMaxHp()).thenReturn(1000);
        Mockito.when(chr.getMp()).thenReturn(mp);
        Mockito.when(chr.getCurrentMaxMp()).thenReturn(441);
        Mockito.when(chr.getBuffedValue(Mockito.any())).thenReturn(null); // no buff up, as the real one says (a mock's 0 reads as a Booster already on)
        return chr;
    }

    private static final BotFight.Attacker ATTACKER = new BotFight.Attacker(170, 20, 4.0, 100, 0, 100, 33, 1302000, 4, 0.5, 0.2);

    private static Monster mob(long hp) {
        Monster m = Mockito.mock(Monster.class);
        MonsterStats stats = Mockito.mock(MonsterStats.class);
        Mockito.when(stats.getPDDamage()).thenReturn(30);
        Mockito.when(m.getStats()).thenReturn(stats);
        Mockito.when(m.getId()).thenReturn(100100);
        Mockito.when(m.getLevel()).thenReturn(30);
        Mockito.when(m.getHp()).thenReturn((int) hp);
        return m;
    }

    private static BotAttack.Swing swing(Character chr, double human, Random rnd, Monster... mobs) {
        List<Monster> in = List.of(mobs);
        return BotMelee.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(1302000), ATTACKER, (box, cap) -> in.subList(0, Math.min(cap, in.size())), human, rnd, null, why -> { });
    }

    private static BotAttack.Swing swing(Character chr, int mobsInBox, long hp) {
        Monster[] mobs = new Monster[mobsInBox];
        Arrays.setAll(mobs, i -> mob(hp));
        return swing(chr, 0, new Random(1), mobs);
    }

    @Test
    void powerStrikeForOneMobSlashBlastForSeveralSkillEvenForAWeakOne() {
        Character chr = basher(1000, 164);
        assertEquals(POWER_STRIKE, swing(chr, 1, 5000).skill(), "one mob: Power Strike");
        assertEquals(SLASH_BLAST, swing(chr, 4, 5000).skill(), "four mobs in the box: Slash Blast");
        assertEquals(4, swing(chr, 4, 5000).mobs().size());
        assertTrue(swing(chr, 1, 20).skill() != 0, "owner rule: a payable skill over the basic attack, even on a weak mob");
        assertNull(swing(chr, 0, 5000));
    }

    @Test
    void sometimesHeTakesAnotherAffordableOption() {
        Character chr = basher(1000, 164);
        Set<Integer> picked = new HashSet<>();
        Random rnd = new Random(7);
        for (int i = 0; i < 200; i++) {
            picked.add(swing(chr, 0.1, rnd, mob(5000)).skill());
        }
        assertTrue(picked.size() > 1 && picked.contains(POWER_STRIKE), picked.toString());
        picked.clear();
        for (int i = 0; i < 200; i++) {
            picked.add(swing(chr, 0, rnd, mob(5000)).skill());
        }
        assertEquals(Set.of(POWER_STRIKE), picked);
        Set<Integer> broke = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            broke.add(swing(basher(1000, 5), 1, rnd, mob(5000)).skill());
        }
        assertEquals(Set.of(0), broke, "never an option he cannot pay");
    }

    @Test
    void withoutMpOrHpHeFallsBackToTheBasicAttackAndSaysWhy() {
        List<String> why = new ArrayList<>();
        Character broke = basher(1000, 5);
        assertEquals(0, swing(broke, 1, 5000).skill());
        assertNull(BotMelee.attackEffect(broke, BotStyle.DEFAULT, SkillFactory.getSkill(POWER_STRIKE), 1302000, why::add));
        assertTrue(why.get(0).contains("no MP"), why.toString());
        Character weak = basher(100, 164); // Slash Blast costs 16 HP and would drop him under 30%
        assertNull(BotMelee.attackEffect(weak, BotStyle.DEFAULT, SkillFactory.getSkill(SLASH_BLAST), 1302000, why::add));
        assertNotNull(BotMelee.attackEffect(basher(1000, 164), BotStyle.DEFAULT, SkillFactory.getSkill(SLASH_BLAST), 1302000, why::add));
    }

    @Test
    void passivesBuffsAndBoostersAreNotAttacks() {
        Character chr = basher(1000, 441);
        for (int id : new int[]{1000, NIMBLE_FEET, IRON_BODY, SWORD_BOOSTER, 1100000}) {
            assertNull(BotMelee.attackEffect(chr, BotStyle.DEFAULT, SkillFactory.getSkill(id), 1302000, s -> { }), "skill " + id);
        }
    }

    @Test
    void everyLearnedSelfBuffComesFromTheDataNotAList() {
        Character chr = basher(1000, 441);
        Set<Integer> up = new java.util.HashSet<>();
        List<Integer> order = new ArrayList<>();
        Skill sk;
        while ((sk = BotBuff.nextBuff(chr, BotStyle.DEFAULT, 0, up::contains, s -> { })) != null) {
            up.add(sk.getId());
            order.add(sk.getId());
            Mockito.when(chr.hasBuffFromSourceid(sk.getId())).thenReturn(true);
        }
        assertEquals(Set.of(NIMBLE_FEET, IRON_BODY, SWORD_BOOSTER), Set.copyOf(order), order.toString());
        Mockito.when(chr.hasBuffFromSourceid(NIMBLE_FEET)).thenReturn(false); // expired: recast
        assertEquals(NIMBLE_FEET, BotBuff.nextBuff(chr, BotStyle.DEFAULT, 0, id -> false, s -> { }).getId());
    }

    @Test
    void noSpeedBuffInATown() {
        Character chr = basher(1000, 441);
        server.maps.MapleMap town = Mockito.mock(server.maps.MapleMap.class);
        Mockito.when(town.isTown()).thenReturn(true);
        Mockito.when(chr.getMap()).thenReturn(town);
        Skill sk;
        while ((sk = BotBuff.nextBuff(chr, BotStyle.DEFAULT, 0, id -> false, s -> { })) != null) {
            assertNotEquals(NIMBLE_FEET, sk.getId(), "owner: no Nimble Feet in towns and the Free Market");
            Mockito.when(chr.hasBuffFromSourceid(sk.getId())).thenReturn(true);
        }
    }

    @Test
    void buffsWaitForMpAboveThePotionLine() {
        List<String> why = new ArrayList<>();
        Character low = basher(1000, 120); // 441 * 30% = 132
        assertEquals(NIMBLE_FEET, BotBuff.nextBuff(low, BotStyle.DEFAULT, 0, id -> false, s -> { }).getId(), "owner: Nimble Feet (10 MP) does not wait for the line");
        Mockito.when(low.hasBuffFromSourceid(NIMBLE_FEET)).thenReturn(true);
        assertNull(BotBuff.nextBuff(low, BotStyle.DEFAULT, 0, id -> false, why::add));
        assertTrue(why.get(0).contains("potion line"));
    }

    private static OutPacket cast(int skill, int level) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0);
        o.writeInt(skill);
        o.writeByte(level);
        return o;
    }

    /** Stat recalculation (every buff change) drops the bare test character back to 5 MP. */
    private static void fullMp(Character chr) throws Exception {
        java.lang.reflect.Field max = client.AbstractCharacterObject.class.getDeclaredField("localmaxmp");
        max.setAccessible(true);
        max.setInt(chr, 441);
        chr.updateMp(441);
    }

    private static Character realBasher(MapleMap map) throws Exception {
        Client client = Mockito.mock(Client.class);
        Character chr = Mockito.spy(Character.getDefault(client));
        Mockito.doReturn(Mockito.mock(client.autoban.AutobanManager.class)).when(chr).getAutobanManager();
        Mockito.when(client.getPlayer()).thenReturn(chr);
        chr.setJob(Job.FIGHTER);
        chr.setMap(map);
        for (int[] s : new int[][]{{NIMBLE_FEET, 1}, {SWORD_BOOSTER, 5}, {RAGE, 10}, {1001, 2}}) {
            chr.changeSkillLevel(SkillFactory.getSkill(s[0]), (byte) s[1], s[1], -1);
        }
        fullMp(chr);
        return chr;
    }

    @Test
    void castGoesThroughTheRealSpecialMoveHandler() throws Exception {
        Character chr = realBasher(Mockito.mock(MapleMap.class));
        new SpecialMoveHandler().handlePacket(BotPackets.in(cast(NIMBLE_FEET, 1)), chr.getClient());
        assertTrue(chr.hasBuffFromSourceid(NIMBLE_FEET));
        assertEquals(10, chr.getBuffedValue(BuffStat.SPEED));
        new SpecialMoveHandler().handlePacket(BotPackets.in(cast(SWORD_BOOSTER, 5)), chr.getClient());
        assertTrue(chr.hasBuffFromSourceid(SWORD_BOOSTER));
        assertNotNull(chr.getBuffedValue(BuffStat.BOOSTER));
        assertTrue(chr.getMp() < 441);
    }

    @Test
    void nonBeginnersNeverUseBeginnerSkillsExceptNimbleFeet() {
        Character chr = basher(1000, 441);
        Skill recovery = SkillFactory.getSkill(1001);
        chr.getSkills().put(recovery, new Character.SkillEntry((byte) 2, 0, -1));
        Mockito.when(chr.getSkillLevel(recovery)).thenReturn((byte) 2);
        List<Integer> order = new ArrayList<>();
        BotBuff.nextBuff(chr, BotStyle.DEFAULT, 0, id -> { order.add(id); return false; }, s -> { });
        Set<Integer> picked = new HashSet<>();
        Character c2 = chr;
        for (int i = 0; i < 6; i++) {
            Skill sk = BotBuff.nextBuff(c2, BotStyle.DEFAULT, 0, picked::contains, s -> { });
            if (sk == null) {
                break;
            }
            picked.add(sk.getId());
        }
        assertTrue(picked.contains(NIMBLE_FEET), picked.toString());
        assertTrue(!picked.contains(1001), picked.toString());
        Mockito.when(chr.getJob()).thenReturn(Job.BEGINNER);
        assertEquals(1001, BotBuff.nextBuff(chr, BotStyle.DEFAULT, 0, id -> id != 1001, s -> { }).getId(), "a real beginner still casts Recovery");
    }

    @Test
    void recoveryRecastsOnlyAfterItsOwnCooldownNotAfterTheBuffEnds() throws Exception {
        Character chr = realBasher(Mockito.mock(MapleMap.class));
        Skill recovery = SkillFactory.getSkill(1001);
        chr.setJob(Job.BEGINNER);
        Server server = Server.getInstance();
        server.forceUpdateCurrentTime();
        java.util.function.IntPredicate onlyRecovery = id -> id != 1001;
        assertEquals(1001, BotBuff.nextBuff(chr, BotStyle.DEFAULT, 0, onlyRecovery, s -> { }).getId());
        new SpecialMoveHandler().handlePacket(BotPackets.in(cast(1001, 2)), chr.getClient());
        assertTrue(chr.hasBuffFromSourceid(1001) && chr.skillIsCooling(1001));
        long first = server.getCurrentTime();

        while (server.getCurrentTime() - first < 31_000) {
            server.updateCurrentTime();
        }
        chr.cancelEffect(recovery.getEffect(2), false, -1); // the buff is off, the 120 s cooldown is not over
        chr.expireCooldowns();
        fullMp(chr);
        assertTrue(!chr.hasBuffFromSourceid(1001), "buff ended");
        assertTrue(chr.skillIsCooling(1001));
        assertNull(BotBuff.nextBuff(chr, BotStyle.DEFAULT, 0, onlyRecovery, s -> { }), "no recast while cooling");
        new SpecialMoveHandler().handlePacket(BotPackets.in(cast(1001, 2)), chr.getClient());
        assertTrue(!chr.hasBuffFromSourceid(1001), "the handler refuses a cast on cooldown");

        while (server.getCurrentTime() - first < 121_000) {
            server.updateCurrentTime();
        }
        chr.expireCooldowns();
        assertEquals(1001, BotBuff.nextBuff(chr, BotStyle.DEFAULT, 0, onlyRecovery, s -> { }).getId(), "cooldown over: recast");
    }

    @Test
    void partyBuffReachesMembersAnywhereOnTheMap() throws Exception {
        MapleMap map = Mockito.mock(MapleMap.class);
        Character caster = realBasher(map);
        Party party = Mockito.mock(Party.class);
        caster.setParty(party);
        Character far = Mockito.mock(Character.class);
        Mockito.when(far.getParty()).thenReturn(party);
        Mockito.when(far.isAlive()).thenReturn(true);
        Mockito.when(far.getMap()).thenReturn(map);
        Mockito.when(far.applyHpMpChange(Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt())).thenReturn(true);
        Client casterClient = caster.getClient();
        Mockito.when(far.getClient()).thenReturn(casterClient);
        Mockito.when(map.getMapObjectsInRect(any(Rectangle.class), any())).thenReturn(List.<MapObject>of(far));
        new SpecialMoveHandler().handlePacket(BotPackets.in(cast(RAGE, 10)), caster.getClient());
        ArgumentCaptor<Rectangle> box = ArgumentCaptor.forClass(Rectangle.class);
        Mockito.verify(map).getMapObjectsInRect(box.capture(), any());
        assertTrue(box.getValue().contains(new Point(4000, 900)), "full-map range, not Rage's 250 px box");
        Mockito.verify(far).registerEffect(any(), Mockito.anyLong(), Mockito.anyLong(), Mockito.eq(false));
    }

    private static Monster mobAt(int oid, int x) {
        Monster m = mob(5000);
        Mockito.when(m.getObjectId()).thenReturn(oid);
        Mockito.when(m.getPosition()).thenReturn(new Point(x, 0));
        return m;
    }

    @Test
    void aNewSwingWaitsForThePreviousAnimation() {
        assertTrue(!BotEngage.swung(1000, 1600));
        assertTrue(BotEngage.swung(1600, 1600));
    }

    @Test
    void heKeepsHisTargetUntilAnotherIsClearlyNearer() {
        Monster a = mobAt(5, 100), b = mobAt(27, 90);
        assertEquals(5, BotTarget.nearest(BotStyle.DEFAULT, List.of(a, b), new Point(0, 0), 5).getObjectId(), "10 px nearer is not clearly better");
        assertEquals(27, BotTarget.nearest(BotStyle.DEFAULT, List.of(a, b), new Point(0, 0), 0).getObjectId(), "no current target: the nearest");
        Monster far = mobAt(5, 400);
        assertEquals(27, BotTarget.nearest(BotStyle.DEFAULT, List.of(far, b), new Point(0, 0), 5).getObjectId(), "clearly nearer: switch");
        assertEquals(27, BotTarget.nearest(BotStyle.DEFAULT, List.of(b), new Point(0, 0), 5).getObjectId(), "current one gone");
        assertEquals(27, BotTarget.nearest(BotStyle.DEFAULT, List.of(mobAt(5, 280), mobAt(27, 20)), new Point(0, 0), 5).getObjectId(), "a far target is dropped for the one next to him");
    }

    @Test
    void lootWaitsForANearMobUnlessItIsOnTheWay() {
        Point me = new Point(0, 0);
        assertTrue(!BotLoot.lootFirst(BotStyle.DEFAULT, me, mobAt(5, 200), new Point(-50, 0), false), "pile behind, mob near: mob first");
        assertTrue(BotLoot.lootFirst(BotStyle.DEFAULT, me, mobAt(5, 200), new Point(100, 0), false), "pile on the way to the mob");
        assertTrue(BotLoot.lootFirst(BotStyle.DEFAULT, me, null, new Point(-50, 0), false), "no mob: loot");
        assertTrue(BotLoot.lootFirst(BotStyle.DEFAULT, me, mobAt(5, 400), new Point(-50, 0), false), "mob far off: loot");
        assertTrue(BotLoot.lootFirst(BotStyle.DEFAULT, me, mobAt(5, 200), new Point(-50, 0), true), "already walking to the pile: kept until the mob is close");
        assertTrue(!BotLoot.lootFirst(BotStyle.DEFAULT, me, mobAt(5, 100), new Point(-50, 0), true), "mob close: mob first");
    }

    @Test
    void heFacesTheSideOfHisTargetAndKeepsIt() {
        Character chr = basher(1000, 164);
        Monster m = mob(5000);
        List<Monster> in = List.of(m);
        for (boolean left : new boolean[]{true, false}) {
            BotAttack.Swing s = BotMelee.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(1302000), ATTACKER, (box, cap) -> in, 0.1, new Random(3), left, why -> { });
            assertEquals(left, s.left());
        }
    }

    @Test
    void theHumanRollIsTheSameOnEveryTickUntilTheSwingIsThrown() {
        Character chr = basher(1000, 164);
        List<Monster> in = List.of(mob(5000));
        for (long seed = 0; seed < 50; seed++) {
            int first = BotMelee.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(1302000), ATTACKER, (box, cap) -> in, 0.5, new Random(seed), true, why -> { }).skill();
            for (int tick = 0; tick < 5; tick++) {
                assertEquals(first, BotMelee.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(1302000), ATTACKER, (box, cap) -> in, 0.5, new Random(seed), true, why -> { }).skill());
            }
        }
    }
}
