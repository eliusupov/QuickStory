package server.bot.fight;

import client.Character;
import client.Job;
import client.Skill;
import client.SkillFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.StatEffect;
import server.life.Monster;
import server.life.MonsterStats;

import java.awt.Point;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

/** Fast sim: per class sample, N picks at the default human chance with MP to spare; the pick must be the best expected damage per second almost always, never a basic attack. */
@org.junit.jupiter.api.Tag("sim")
class BotSkillPickSimTest {
    private static final int N = 2000;
    private static final int MAGIC_CLAW = 2001005, ENERGY_BOLT = 2001004, POWER_STRIKE = 1001004, SLASH_BLAST = 1001005, LUCKY_SEVEN = 4001344, ARROW_BLOW = 3001004,
            DOUBLE_SHOT = 3001005, FLASH_FIST = 5001001, SOMERSAULT_KICK = 5001002, PIRATE_DOUBLE_SHOT = 5001003;
    private static final int WAND = 1372000, SWORD = 1302000, CLAW = 1472000, BOW = 1452000, KNUCKLE = 1482000, GUN = 1492000;
    private static final int ARROW = 2060000, STAR = 2070000, BULLET = 2330000;
    
    @BeforeAll
    static void load() {
        server.TimerManager.getInstance().start();
        SkillFactory.loadAllSkills();
    }

    /** Subclass mock: an inline mock looks its method up by reflection on every call. */
    private static org.mockito.MockSettings fast() {
        return Mockito.withSettings().mockMaker(org.mockito.MockMakers.SUBCLASS);
    }

    private static void set(Object o, String field, Object v) {
        try {
            java.lang.reflect.Field f = Character.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(o, v);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Character chr(Job job, int level, int mp, int[]... learned) {
        Character chr = Mockito.mock(Character.class, fast());
        set(chr, "chrLock", new java.util.concurrent.locks.ReentrantLock()); // hasDisease is final: it runs for real on the subclass mock
        set(chr, "diseases", new java.util.EnumMap<>(client.Disease.class));
        Map<Skill, Character.SkillEntry> skills = new LinkedHashMap<>();
        Map<Integer, Integer> levels = new LinkedHashMap<>();
        for (int[] s : learned) {
            Skill sk = SkillFactory.getSkill(s[0]);
            skills.put(sk, new Character.SkillEntry((byte) s[1], 0, -1));
            levels.put(s[0], s[1]);
            Mockito.when(chr.getSkillLevel(sk)).thenReturn((byte) s[1]);
        }
        Mockito.when(chr.getSkillLevel(anyInt())).thenAnswer(i -> levels.getOrDefault(i.getArgument(0, Integer.class), 0));
        Mockito.when(chr.getSkills()).thenReturn(skills);
        Mockito.when(chr.getJob()).thenReturn(job);
        Mockito.when(chr.getBuffedValue(any(client.BuffStat.class))).thenReturn(null);
        Mockito.when(chr.getLevel()).thenReturn(level);
        Mockito.when(chr.getTotalInt()).thenReturn(300);
        Mockito.when(chr.getTotalLuk()).thenReturn(100);
        Mockito.when(chr.getTotalMagic()).thenReturn(200);
        Mockito.when(chr.getHp()).thenReturn(2000);
        Mockito.when(chr.getCurrentMaxHp()).thenReturn(2000);
        Mockito.when(chr.getMp()).thenReturn(mp);
        Mockito.when(chr.getCurrentMaxMp()).thenReturn(mp);
        return chr;
    }

    private static Monster mob(int oid, int level) {
        Monster m = Mockito.mock(Monster.class, fast());
        MonsterStats stats = Mockito.mock(MonsterStats.class, fast());
        Mockito.when(stats.getPDDamage()).thenReturn(30);
        Mockito.when(stats.getMDDamage()).thenReturn(30);
        Mockito.when(stats.hitAnimations()).thenReturn(1);
        Mockito.when(m.getStats()).thenReturn(stats);
        Mockito.when(m.getId()).thenReturn(100100);
        Mockito.when(m.getLevel()).thenReturn(level);
        Mockito.when(m.getHp()).thenReturn(500_000);
        Mockito.when(m.getObjectId()).thenReturn(oid);
        Mockito.when(m.getPosition()).thenReturn(new Point(40 + oid, 0));
        Mockito.when(m.getElementalEffectiveness(any())).thenReturn(server.life.ElementalEffectiveness.NORMAL);
        return m;
    }

    private static List<Monster> mobs(int n, int level) {
        List<Monster> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            l.add(mob(i + 1, level));
        }
        return l;
    }

    private static BiFunction<java.awt.Rectangle, Integer, List<Monster>> in(List<Monster> l) {
        return (box, cap) -> l.subList(0, Math.min(cap, l.size()));
    }

    interface Picker {
        BotAttack.Swing pick(List<Monster> in, double human, Random rnd);
    }

    /** Expected damage per second of each skill id by the same formulas the picker uses; 0 = the basic attack. */
    interface Truth {
        double dps(int skill, List<Monster> in);
    }

    private static void check(String name, Picker picker, Truth truth, int mobLevel, int[] skills, int... mobCounts) {
        for (int n : mobCounts) {
            List<Monster> in = mobs(n, mobLevel);
            double best = 0;
            for (int id : skills) {
                best = Math.max(best, truth.dps(id, in));
            }
            StringBuilder t = new StringBuilder();
            for (int id : skills) {
                t.append(id).append('=').append((int) (truth.dps(id, in) * 1000)).append(' ');
            }
            System.out.println("[pick-sim] dps/s " + t);
            Random rnd = new Random(42);
            Map<Integer, Integer> dist = new TreeMap<>();
            int good = 0;
            for (int i = 0; i < N; i++) {
                BotAttack.Swing sw = picker.pick(in, BotStyle.DEFAULT.humanChance(), rnd);
                int id = sw == null ? -1 : sw.skill();
                dist.merge(id, 1, Integer::sum);
                if (id != 0 && id != -1 && truth.dps(id, in) >= best * 0.99) {
                    good++;
                }
            }
            System.out.println("[pick-sim] " + name + " x" + n + " mobs: " + dist + " best-dps " + good * 100 / N + "%");
            assertTrue(good >= N * 0.95, name + " x" + n + ": " + dist + ", " + good * 100 / N + "% best");
        }
    }

    private static Truth melee(Character chr, BotFight.Attacker a) {
        return (id, in) -> {
            StatEffect e = SkillFactory.getSkill(id).getEffect(chr.getSkillLevel(id));
            List<Monster> hit = in.subList(0, Math.min(Math.max(1, e.getMobCount()), in.size()));
            return BotFight.cand(a, hit, id, e.getDamage(), e.getAttackCount(), e.getMpCon(), e.getHpCon()).dps();
        };
    }

    private static Truth ranged(Character chr, BotFight.Attacker a) {
        return (id, in) -> {
            StatEffect e = SkillFactory.getSkill(id).getEffect(chr.getSkillLevel(id));
            List<Monster> hit = in.subList(0, Math.min(Math.max(1, e.getMobCount()), in.size()));
            BotFight.Cand c = BotFight.cand(a, hit, id, e.getDamage(), BotRanged.lines(e), e.getMpCon(), e.getHpCon());
            return (c.damage() / (c.ms() + BotKeydown.holdMs(id)));
        };
    }

    @Test
    void mageEnergyBoltAndMagicClaw() {
        Character chr = chr(Job.MAGICIAN, 30, 600, new int[]{ENERGY_BOLT, 1}, new int[]{MAGIC_CLAW, 20});
        BotFightMagic.Caster caster = BotMagic.caster(chr, WAND);
        Truth truth = (id, in) -> {
            Skill sk = SkillFactory.getSkill(id);
            StatEffect e = sk.getEffect(chr.getSkillLevel(sk));
            List<Monster> hit = in.subList(0, Math.min(Math.max(1, e.getMobCount()), in.size()));
            BotTiming.Move mv = BotTiming.move(id, WAND, chr.getLevel(), 4, false, 0);
            BotFight.Cand c = BotMagic.cand(caster, BotMagic.data(chr, sk), hit, Math.max(1, e.getAttackCount()), BotMagic.mpCost(chr, e), 0.5, mv.totalMs() + BotKeydown.holdMs(id));
            return c.dps();
        };
        BotAttack.Swing wand = new BotAttack.Swing(0, null, List.of(), true);
        check("mage", (in, human, rnd) -> BotMagic.pick(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(WAND), WAND, 4, 0.5, in(in), human, rnd, true, why -> { }, () -> wand),
                truth, 28, new int[]{ENERGY_BOLT, MAGIC_CLAW}, 1, 3);
    }

    @Test
    void fighterPowerStrikeAndSlashBlast() {
        Character chr = chr(Job.FIGHTER, 40, 500, new int[]{POWER_STRIKE, 20}, new int[]{SLASH_BLAST, 20});
        BotFight.Attacker a = new BotFight.Attacker(170, 20, 4.4, 100, 3, 100, 40, SWORD, 4, 0.5, 0.2);
        check("fighter", (in, human, rnd) -> BotMelee.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(SWORD), a, in(in), human, rnd, true, why -> { }),
                melee(chr, a), 38, new int[]{POWER_STRIKE, SLASH_BLAST}, 1, 4);
    }

    @Test
    void pirateKnuckleFlashFistAndSomersaultKick() {
        Character chr = chr(Job.PIRATE, 30, 500, new int[]{FLASH_FIST, 20}, new int[]{SOMERSAULT_KICK, 20});
        BotFight.Attacker a = BotFight.attacker(500, KNUCKLE, 100, 60, 4, 4, 80, 2, 100, 30, 5, 0.5, 0.2);
        check("pirate-knuckle", (in, human, rnd) -> BotMelee.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(KNUCKLE), a, in(in), human, rnd, true, why -> { }),
                melee(chr, a), 28, new int[]{FLASH_FIST, SOMERSAULT_KICK}, 1, 3);
    }

    @Test
    void assassinLuckySeven() {
        Character chr = chr(Job.ASSASSIN, 40, 500, new int[]{LUCKY_SEVEN, 20});
        BotFight.Attacker a = BotFight.attacker(410, CLAW, 30, 100, 4, 150, 70, 5, 120, 40, 4, 0.5, 0.2);
        List<BotAmmo.Stack> bag = List.of(new BotAmmo.Stack((short) 1, STAR, 800));
        check("assassin", (in, human, rnd) -> BotRanged.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotRanged.Spacing.of(410), CLAW, a, bag, in(in), human, rnd, true, why -> { }),
                ranged(chr, a), 38, new int[]{LUCKY_SEVEN}, 1, 3);
    }

    @Test
    void archerArrowBlowAndDoubleShot() {
        Character chr = chr(Job.HUNTER, 35, 500, new int[]{ARROW_BLOW, 20}, new int[]{DOUBLE_SHOT, 20});
        BotFight.Attacker a = BotFight.attacker(310, BOW, 30, 150, 4, 30, 70, 5, 120, 35, 5, 0.5, 0.2);
        List<BotAmmo.Stack> bag = List.of(new BotAmmo.Stack((short) 1, ARROW, 800));
        check("archer", (in, human, rnd) -> BotRanged.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotRanged.Spacing.of(310), BOW, a, bag, in(in), human, rnd, true, why -> { }),
                ranged(chr, a), 33, new int[]{ARROW_BLOW, DOUBLE_SHOT}, 1, 3);
    }

    @Test
    void pirateGunDoubleShot() {
        Character chr = chr(Job.PIRATE, 30, 500, new int[]{PIRATE_DOUBLE_SHOT, 20});
        BotFight.Attacker a = BotFight.attacker(500, GUN, 30, 100, 4, 4, 80, 2, 100, 30, 5, 0.5, 0.2);
        List<BotAmmo.Stack> bag = List.of(new BotAmmo.Stack((short) 1, BULLET, 800));
        check("pirate-gun", (in, human, rnd) -> BotRanged.swing(chr, BotStyle.DEFAULT, new Point(0, 0), BotRanged.Spacing.of(500), GUN, a, bag, in(in), human, rnd, true, why -> { }),
                ranged(chr, a), 28, new int[]{PIRATE_DOUBLE_SHOT}, 1, 3);
    }
}
