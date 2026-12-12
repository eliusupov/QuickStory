package server.bot.fight;

import client.Character;
import client.Client;
import client.Job;
import client.Skill;
import client.SkillFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.bot.Bot;
import server.bot.shop.BotPotion;
import server.StatEffect;
import server.life.Element;
import server.life.ElementalEffectiveness;
import server.life.Monster;
import server.life.MonsterStats;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

class BotMagicTest {
    private static final int WAND = 1372000;
    private static final int ENERGY_BOLT = 2001004, FIRE_ARROW = 2101004, EXPLOSION = 2111002, POISON_MIST = 2111003, COLD_BEAM = 2201004, THUNDER_BOLT = 2201005,
            HEAL = 2301002, BIG_BANG = 2321001, BIG_BANG_FP = 2121001, MAGIC_GUARD = 2001002, MEDITATION = 2101001, SPELL_BOOSTER = 2111005;

    @BeforeAll
    static void load() {
        server.TimerManager.getInstance().start();
        SkillFactory.loadAllSkills();
    }

    /** A mage with the given {skill, level} pairs; the stats make every line hit a level 20 mob. */
    private static Character mage(Job job, int mp, int[]... learned) {
        Character chr = Mockito.mock(Character.class);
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
        Mockito.when(chr.getLevel()).thenReturn(70);
        Mockito.when(chr.getTotalInt()).thenReturn(400);
        Mockito.when(chr.getTotalLuk()).thenReturn(100);
        Mockito.when(chr.getTotalMagic()).thenReturn(300);
        Mockito.when(chr.getHp()).thenReturn(1000);
        Mockito.when(chr.getCurrentMaxHp()).thenReturn(1000);
        Mockito.when(chr.getMp()).thenReturn(mp);
        Mockito.when(chr.getCurrentMaxMp()).thenReturn(1000);
        return chr;
    }

    private static Monster mob(int oid, int x, boolean undead, Map<Element, ElementalEffectiveness> elem) {
        Monster m = Mockito.mock(Monster.class);
        MonsterStats stats = Mockito.mock(MonsterStats.class);
        Mockito.when(stats.getMDDamage()).thenReturn(50);
        Mockito.when(stats.isUndead()).thenReturn(undead);
        Mockito.when(stats.hitAnimations()).thenReturn(1);
        Mockito.when(m.getStats()).thenReturn(stats);
        Mockito.when(m.getId()).thenReturn(100100);
        Mockito.when(m.getLevel()).thenReturn(20);
        Mockito.when(m.getHp()).thenReturn(50_000);
        Mockito.when(m.getObjectId()).thenReturn(oid);
        Mockito.when(m.getPosition()).thenReturn(new Point(x, 0));
        Mockito.when(m.getElementalEffectiveness(any())).thenAnswer(i -> elem.getOrDefault(i.getArgument(0, Element.class), ElementalEffectiveness.NORMAL));
        return m;
    }

    private static final BotAttack.Swing WAND_SWING = new BotAttack.Swing(0, null, List.of(), true);

    private static BotAttack.Swing pick(Character chr, Monster... mobs) {
        List<Monster> in = List.of(mobs);
        return BotMagic.pick(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(WAND), WAND, 4, 0.5,
                (box, cap) -> in.stream().filter(m -> box.intersects(new java.awt.Rectangle(m.getPosition().x - 20, m.getPosition().y - 40, 40, 40))).limit(cap).toList(), // a 40 px body
                0, new Random(1), null, why -> { }, () -> WAND_SWING);
    }

    @Test
    void theWeakElementSpellWinsWhenItIsTheBetterDps() {
        Character chr = mage(Job.IL_MAGE, 500, new int[]{COLD_BEAM, 20}, new int[]{THUNDER_BOLT, 20});
        assertEquals(COLD_BEAM, pick(chr, mob(1, 100, false, Map.of())).skill(), "normal mob: the harder spell");
        Map<Element, ElementalEffectiveness> iceStrongLightningWeak = Map.of(Element.ICE, ElementalEffectiveness.STRONG, Element.LIGHTING, ElementalEffectiveness.WEAK);
        assertEquals(THUNDER_BOLT, pick(chr, mob(1, 100, false, iceStrongLightningWeak)).skill(), "ice-strong, lightning-weak mob: Thunder Bolt");
    }

    @Test
    void aPayableSpellBeatsTheWandAndNoMpMeansTheWand() {
        assertEquals(ENERGY_BOLT, pick(mage(Job.MAGICIAN, 500, new int[]{ENERGY_BOLT, 20}), mob(1, 100, false, Map.of())).skill());
        assertEquals(WAND_SWING, pick(mage(Job.MAGICIAN, 3, new int[]{ENERGY_BOLT, 20}), mob(1, 100, false, Map.of())), "no MP: the wand swing");
        assertEquals(WAND_SWING, pick(mage(Job.MAGICIAN, 500, new int[]{ENERGY_BOLT, 20}), mob(1, 900, false, Map.of())), "out of bolt reach: the wand's");
        assertEquals(ENERGY_BOLT, pick(mage(Job.MAGICIAN, 500, new int[]{ENERGY_BOLT, 20}), mob(1, 290, false, Map.of())).skill(), "the client's bolt line reaches 300 px");
        assertEquals(WAND_SWING, pick(mage(Job.MAGICIAN, 500, new int[]{ENERGY_BOLT, 20}), mob(1, 320, false, Map.of())), "not the server's 632");
        List<java.awt.Rectangle> steps = BotMagic.boltSteps(new Point(0, 0), false);
        assertEquals(new java.awt.Rectangle(50, -40, 20, 25), steps.get(0), "first step: 50 px ahead, 28 above his feet, +-12");
        assertEquals(new java.awt.Rectangle(290, -100, 10, 145), steps.get(steps.size() - 1), "last step ends at 300, +-72");
        assertEquals(new java.awt.Rectangle(-70, -40, 20, 25), BotMagic.boltSteps(new Point(0, 0), true).get(0), "facing left");
        assertEquals(new java.awt.Rectangle(-120, -118, 240, 180), BotMagic.bigBangBox(new Point(0, 0), 1000), "Big Bang at a full 1 s charge: 120 each side, 90 up and down");
    }

    @Test
    void aMagicianWithTheBeginnersSwordStillCastsEnergyBolt() {
        int sword = 1302000;
        assertEquals(BotMagic.INSTANCE, BotAttack.family(Job.MAGICIAN.getId(), sword));
        assertEquals(BotMelee.INSTANCE, BotAttack.family(Job.WARRIOR.getId(), sword));
        Character chr = mage(Job.MAGICIAN, 500, new int[]{ENERGY_BOLT, 20});
        List<Monster> in = List.of(mob(1, 100, false, Map.of()));
        assertEquals(ENERGY_BOLT, BotMagic.pick(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(sword), sword, 4, 0.5, (box, cap) -> in, 0, new Random(1), true, why -> { },
                () -> WAND_SWING).skill());
    }

    @Test
    void whichSkillsAreCandidates() {
        Character chr = mage(Job.FP_MAGE, 900, new int[]{FIRE_ARROW, 20}, new int[]{EXPLOSION, 20}, new int[]{POISON_MIST, 20}, new int[]{MEDITATION, 20},
                new int[]{BIG_BANG, 5}, new int[]{HEAL, 10});
        Set<Integer> ok = new HashSet<>();
        for (Skill sk : chr.getSkills().keySet()) {
            if (BotMagic.spell(chr, BotStyle.DEFAULT, sk, why -> { }) != null) {
                ok.add(sk.getId());
            }
        }
        assertEquals(Set.of(FIRE_ARROW, EXPLOSION, HEAL, BIG_BANG), ok, "no mist or buff; Big Bang is BotKeydown's; Heal is a candidate only against undead");
        Character healer = mage(Job.CLERIC, 900, new int[]{HEAL, 10});
        assertEquals(WAND_SWING, pick(healer, mob(1, 100, false, Map.of())), "Heal never hits the living");
        assertEquals(HEAL, pick(healer, mob(1, 100, true, Map.of())).skill());
    }

    @Test
    void magicGuardSpellBoosterAndMeditationAreUpkeepBuffs() {
        Character chr = mage(Job.FP_MAGE, 900, new int[]{MAGIC_GUARD, 10}, new int[]{MEDITATION, 10}, new int[]{SPELL_BOOSTER, 10});
        Set<Integer> picked = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            Skill sk = BotBuff.nextBuff(chr, BotStyle.DEFAULT, 0, picked::contains, why -> { });
            if (sk != null) {
                picked.add(sk.getId());
            }
        }
        assertEquals(Set.of(MAGIC_GUARD, MEDITATION, SPELL_BOOSTER), picked);
    }

    @Test
    void magicGuardSplitsAHitLikeTheServer() {
        assertEquals(new BotPotion.Taken(20, 80), BotPotion.guarded(100, 80, 1000));
        assertEquals(new BotPotion.Taken(50, 50), BotPotion.guarded(100, 80, 50), "MP that cannot pay falls back on HP");
    }

    @AfterEach
    void unseed() {
        Bot.rng = null;
    }

    @Test
    void aCastGoesThroughTheRealMagicHandlerAndTheServerTakesTheMp() throws Exception {
        // the client's Heal roll tops the server's 1.5x damage alert on about one seed in ten; this one does not
        Bot.rng = new Random(0);
        Client client = Mockito.mock(Client.class);
        Character chr = Mockito.spy(Character.getDefault(client));
        Mockito.doReturn(Mockito.mock(client.autoban.AutobanManager.class)).when(chr).getAutobanManager();
        Mockito.when(client.getPlayer()).thenReturn(chr);
        MapleMap map = Mockito.mock(MapleMap.class);
        chr.setJob(Job.FP_MAGE);
        chr.setMap(map);
        Mockito.doReturn(70).when(chr).getLevel();
        Mockito.doReturn(400).when(chr).getTotalInt();
        Mockito.doReturn(100).when(chr).getTotalLuk();
        Mockito.doReturn(300).when(chr).getTotalMagic();
        chr.changeSkillLevel(SkillFactory.getSkill(FIRE_ARROW), (byte) 20, 20, -1);
        chr.changeSkillLevel(SkillFactory.getSkill(HEAL), (byte) 10, 10, -1);
        java.lang.reflect.Field max = client.AbstractCharacterObject.class.getDeclaredField("localmaxmp");
        max.setAccessible(true);
        max.setInt(chr, 1000);
        chr.updateMp(1000);

        Monster living = mob(77, 100, false, Map.of());
        Monster undead = mob(78, 100, true, Map.of());
        Mockito.when(map.getMonsterByOid(77)).thenReturn(living);
        Mockito.when(map.getMonsterByOid(78)).thenReturn(undead);

        StatEffect arrow = SkillFactory.getSkill(FIRE_ARROW).getEffect(20);
        BotMagic.cast(chr, 0, WAND, 4, new BotAttack.Swing(FIRE_ARROW, arrow, List.of(living), true));
        ArgumentCaptor<Integer> dmg = ArgumentCaptor.forClass(Integer.class);
        Mockito.verify(map).damageMonster(Mockito.eq(chr), Mockito.eq(living), dmg.capture(), Mockito.anyShort());
        assertTrue(dmg.getValue() > 0, "the damage lands: " + dmg.getValue());
        assertEquals(1000 - arrow.getMpCon(), chr.getMp(), "the server took the MP");

        StatEffect heal = SkillFactory.getSkill(HEAL).getEffect(10);
        BotMagic.cast(chr, 0, WAND, 4, new BotAttack.Swing(HEAL, heal, List.of(undead), true));
        Mockito.verify(map).damageMonster(Mockito.eq(chr), Mockito.eq(undead), Mockito.intThat(d -> d > 0), Mockito.anyShort());
        assertEquals(1000 - arrow.getMpCon() - heal.getMpCon(), chr.getMp(), "Heal's MP: the server skips it, the bot pays it");
    }

    @Test
    void aLearnedBigBangThatOutDamagesTheRestIsPickedAndSentThroughBotKeydown() throws Exception {
        Client client = Mockito.mock(Client.class);
        Character chr = Mockito.spy(Character.getDefault(client));
        Mockito.doReturn(Mockito.mock(client.autoban.AutobanManager.class)).when(chr).getAutobanManager();
        Mockito.when(client.getPlayer()).thenReturn(chr);
        MapleMap map = Mockito.mock(MapleMap.class);
        chr.setJob(Job.FP_ARCHMAGE);
        chr.setMap(map);
        Mockito.doReturn(120).when(chr).getLevel();
        Mockito.doReturn(900).when(chr).getTotalInt();
        Mockito.doReturn(100).when(chr).getTotalLuk();
        Mockito.doReturn(800).when(chr).getTotalMagic();
        chr.changeSkillLevel(SkillFactory.getSkill(BIG_BANG_FP), (byte) 20, 20, -1);
        java.lang.reflect.Field max = client.AbstractCharacterObject.class.getDeclaredField("localmaxmp");
        max.setAccessible(true);
        max.setInt(chr, 5000);
        chr.updateMp(5000);
        Monster mob = mob(77, 100, false, Map.of());
        Mockito.when(map.getMonsterByOid(77)).thenReturn(mob);
        Mockito.when(mob.isAlive()).thenReturn(true);

        BotAttack.Swing sw = BotMagic.pick(chr, BotStyle.DEFAULT, new Point(0, 0), BotFight.weapon(WAND), WAND, 4, 0.5, (box, cap) -> List.of(mob), 0, new Random(1), true,
                why -> { }, () -> WAND_SWING);
        assertEquals(BIG_BANG_FP, sw.skill());
        Bot b = new Bot();
        b.bot = chr;
        BotMagic.INSTANCE.send(b, sw);
        Mockito.verify(map, Mockito.timeout(4000).atLeastOnce()).damageMonster(Mockito.eq(chr), Mockito.eq(mob), Mockito.intThat(d -> d > 0), Mockito.anyShort());
    }

    /** The v84 client's Chain Lightning (0x68f3e7): each link the nearest new mob up to 150 px on, never 400 past the first. */
    @Test
    void chainLightningLinksLikeTheClient() {
        Monster a = mob(1, 100, false, Map.of()), b = mob(2, 230, false, Map.of()), c = mob(3, 370, false, Map.of()), far = mob(4, 700, false, Map.of());
        List<Monster> all = List.of(a, b, c, far);
        List<Monster> hit = new java.util.ArrayList<>(List.of(a));
        BotMagic.chain(hit, false, 6, (box, cap) -> all.stream().filter(m -> box.contains(m.getPosition())).toList());
        assertEquals(List.of(a, b, c), hit);
    }
}
