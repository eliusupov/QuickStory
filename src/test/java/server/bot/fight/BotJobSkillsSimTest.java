package server.bot.fight;

import client.Disease;
import client.Job;
import client.Skill;
import client.SkillFactory;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.StatEffect;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.life.BotBuild;
import server.bot.party.BotSummon;
import server.life.MobSkill;
import server.life.MobSkillFactory;
import server.life.MobSkillType;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proof per Explorer job, 1st to 4th: a bot built as his SP table says, training on pigs.
 * Every attack his build levels is one his attack pick can choose (the damage formula then picks the best), and every other active skill
 * (buffs, summons, bursts) gets cast, except the ones in SITUATIONAL, each with the reason a training player does not cast it either.
 */
@Tag("sim")
class BotJobSkillsSimTest {
    private static final int PIG = 1210100;
    private static final int[] LEVEL = {25, 60, 100, 150}; // a level inside each tier: 1st job from 10, 2nd 30, 3rd 70, 4th 120

    /** Skills a training bot does not cast, and where or why. */
    static final Map<Integer, String> SITUATIONAL = new TreeMap<>(Map.ofEntries(
            Map.entry(2101002, "Teleport: long walks (BotMove / BotSkillMove)"), Map.entry(2201002, "Teleport: long walks"), Map.entry(2301001, "Teleport: long walks"),
            Map.entry(4111006, "Flash Jump: long walks (BotMove)"),
            Map.entry(4001003, "Dark Sight: Ludi PQ golem room (BotLpq); it hides him from the mobs he trains on"),
            Map.entry(2301002, "Heal: allies and himself when hurt (BotAlly, BotMagic)"), Map.entry(2311001, "Dispel: an ally's status (BotAlly)"),
            Map.entry(2321006, "Resurrection: a dead ally (BotAlly)"),
            Map.entry(1121011, "Hero's Will: a status no item cures (BotHeal, herosWillCuresSeduce)"), Map.entry(1221012, "Hero's Will"), Map.entry(1321010, "Hero's Will"),
            Map.entry(2121008, "Hero's Will"), Map.entry(2221008, "Hero's Will"), Map.entry(2321009, "Hero's Will"), Map.entry(3121009, "Hero's Will"),
            Map.entry(3221008, "Hero's Will"), Map.entry(4121009, "Hero's Will"), Map.entry(4221008, "Hero's Will"),
            Map.entry(2311002, "Mystic Door: travel to town; bots walk or take the boats"), Map.entry(2311005, "Doom: turns a mob into a snail, no use while training"),
            Map.entry(1201006, "Threaten: a debuff players skip while training"), Map.entry(1111007, "Armor Crash: a debuff"), Map.entry(1311007, "Power Crash: a debuff"),
            Map.entry(1211009, "Magic Crash: a debuff"), Map.entry(2101003, "Slow: a debuff"), Map.entry(2201003, "Slow: a debuff"), Map.entry(2111004, "Seal: a debuff"),
            Map.entry(2211004, "Seal: a debuff"), Map.entry(4001002, "Disorder: a debuff"), Map.entry(4111003, "Shadow Web: a debuff"), Map.entry(5221009, "Hypnotize: a debuff"),
            Map.entry(1121001, "Monster Magnet: pulls one mob, a boss tool"), Map.entry(4201004, "Steal: one item per mob, a boss tool"),
            Map.entry(4211005, "Meso Guard: pays mesos for every hit taken"), Map.entry(4221006, "Smokescreen: a party mist for bosses"),
            Map.entry(4211001, "Chakra: heals on its own, bots drink potions"), Map.entry(5101005, "MP Recovery: HP for MP, bots drink potions"),
            Map.entry(5121010, "Time Leap: resets party cooldowns, a boss tool"),
            Map.entry(5001005, "Dash: a movement burst"), Map.entry(5201005, "Wings: slow fall"), Map.entry(5201006, "Recoil Shot: an escape jump"),
            Map.entry(5211006, "Homing Beacon: marks one mob, a boss tool"), Map.entry(5220011, "Bullseye: marks one mob, a boss tool"),
            Map.entry(4121004, "Ninja Ambush: damage over time, BotRanged.SKIP"), Map.entry(4221004, "Ninja Ambush: damage over time"),
            Map.entry(4111004, "Shadow Meso: pays mesos per throw"),
            Map.entry(5101007, "Oak Barrel: a morph that blocks attacks"), Map.entry(5111005, "Transformation: a morph"), Map.entry(5121003, "Super Transformation: a morph"),
            Map.entry(5221006, "Battleship: which skills the v84 client allows aboard is unconfirmed"), Map.entry(5221007, "Battleship Cannon: aboard only"),
            Map.entry(5221008, "Battleship Torpedo: aboard only"), Map.entry(5221003, "Aerial Strike: Battleship family, unconfirmed"),
            Map.entry(3101005, "Arrow Bomb: BotRanged.SKIP"), Map.entry(1311005, "Sacrifice: pays HP"),
            Map.entry(2111003, "Poison Mist: a lingering poison cloud, a boss tool"),
            Map.entry(11101005, "Soul Rush: Skill.wz gives it a mana cost only, no action, damage or effect"),
            Map.entry(12101003, "Teleport: long walks"), Map.entry(14001003, "Dark Sight: Ludi PQ golem room, it hides him from the mobs he trains on"),
            Map.entry(14001002, "Disorder: a debuff"), Map.entry(14111001, "Shadow Web: a debuff"), Map.entry(12101001, "Slow: a debuff"), Map.entry(12111002, "Seal: a debuff"),
            Map.entry(14101004, "Flash Jump: long walks"), Map.entry(14100005, "Vanish: leaves Dark Sight for a hit, a boss tool"),
            Map.entry(15001003, "Dash: a movement burst"), Map.entry(15111002, "Transformation: a morph"),
            Map.entry(13101006, "Wind Walk: invisible to mobs, no use while training"), Map.entry(13111004, "Puppet: a decoy for bosses")));

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static int tier(Job job) {
        int id = job.getId() % 100;
        return id == 0 ? 0 : id % 10 + 1;
    }

    private static int level(Job job) {
        return job.getId() >= 1000 ? new int[]{25, 60, 100}[tier(job)] : LEVEL[tier(job)]; // Cygnus stops at 120
    }

    @ParameterizedTest
    @EnumSource(value = Job.class, names = {"WARRIOR", "FIGHTER", "CRUSADER", "HERO", "PAGE", "WHITEKNIGHT", "PALADIN", "SPEARMAN", "DRAGONKNIGHT", "DARKKNIGHT",
            "MAGICIAN", "FP_WIZARD", "FP_MAGE", "FP_ARCHMAGE", "IL_WIZARD", "IL_MAGE", "IL_ARCHMAGE", "CLERIC", "PRIEST", "BISHOP",
            "BOWMAN", "HUNTER", "RANGER", "BOWMASTER", "CROSSBOWMAN", "SNIPER", "MARKSMAN",
            "THIEF", "ASSASSIN", "HERMIT", "NIGHTLORD", "BANDIT", "CHIEFBANDIT", "SHADOWER",
            "PIRATE", "BRAWLER", "MARAUDER", "BUCCANEER", "GUNSLINGER", "OUTLAW", "CORSAIR",
            "DAWNWARRIOR1", "DAWNWARRIOR2", "DAWNWARRIOR3", "BLAZEWIZARD1", "BLAZEWIZARD2", "BLAZEWIZARD3", "WINDARCHER1", "WINDARCHER2", "WINDARCHER3",
            "NIGHTWALKER1", "NIGHTWALKER2", "NIGHTWALKER3", "THUNDERBREAKER1", "THUNDERBREAKER2", "THUNDERBREAKER3"})
    void usesHisSkills(Job job) throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), job, level(job))) {
            build(s, job);
            int wid = s.self.weapon().getItemId();
            Set<Integer> attacks = new TreeSet<>(), casts = new TreeSet<>(), notPickable = new TreeSet<>();
            for (Skill sk : new ArrayList<>(s.bot.getSkills().keySet())) {
                int lv = s.bot.getSkillLevel(sk);
                if (lv <= 0 || server.bot.JobFamily.beginner(sk.getId() / 10000) || !active(sk.getId(), sk.getEffect(lv)) || SITUATIONAL.containsKey(sk.getId())) {
                    continue;
                }
                StatEffect e = sk.getEffect(lv);
                if (!BotSummon.isSummon(sk.getId()) && pickable(s, sk, wid)) {
                    attacks.add(sk.getId());
                } else if (BotSummon.isSummon(sk.getId()) || !e.getStatups().isEmpty() || e.getDuration() > 0) {
                    casts.add(sk.getId());
                } else {
                    notPickable.add(sk.getId());
                }
            }
            for (int x = 300; x <= 600; x += 50) {
                s.mob(PIG, x, 215);
            }
            Set<Integer> used = new TreeSet<>();
            s.run(600_000, () -> {
                used.addAll(used(s));
                return used.containsAll(casts) && (attacks.isEmpty() || used.stream().anyMatch(attacks::contains));
            });
            Set<Integer> notCast = new TreeSet<>(casts);
            notCast.removeAll(used);
            notCast.removeIf(id -> replaced(s, id, used)); // a charge or a booster: one of them is up at a time
            System.out.println("[job " + job + "] weapon " + wid + " attacks " + attacks + " used " + used + " not pickable " + notPickable + " not cast " + notCast);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertEquals(Set.of(), notPickable, job + ": attacks his pick never offers");
            assertEquals(Set.of(), notCast, job + ": skills never cast");
            assertTrue(attacks.isEmpty() || used.stream().anyMatch(attacks::contains), job + ": never attacked with a skill");
        }
    }

    @Test
    void herosWillCuresSeduce() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.HERO, 150)) {
            build(s, Job.HERO);
            Skill will = SkillFactory.getSkill(1121011);
            s.bot.changeSkillLevel(will, (byte) will.getMaxLevel(), will.getMaxLevel(), -1);
            MobSkill seduce = MobSkillFactory.getMobSkillOrThrow(MobSkillType.SEDUCE, 1);
            s.bot.giveDebuff(Disease.SEDUCE, seduce);
            assertTrue(s.bot.hasDisease(Disease.SEDUCE), "setup: seduced");
            s.run(10_000, () -> !s.bot.hasDisease(Disease.SEDUCE));
            assertTrue(!s.bot.hasDisease(Disease.SEDUCE), "BUG: Hero's Will never cured Seduce");
        }
    }

    /** A PQ boss hunt (BotKpq.hunt sets kpq.hunt) as BotEngage.fight runs it: he drops 50k stacks while short of a full explosion, then his pick takes Meso Explosion. */
    @Test
    void shadowerStacksMesosForABossThenExplodes() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.SHADOWER, 150)) {
            build(s, Job.SHADOWER);
            s.bot.gainMeso(5_000_000, false);
            int before = s.bot.getMeso();
            s.mob(8130100, (int) s.bot.getPosition().getX(), 215); // Jr. Balrog, a boss, at his feet
            s.self.kpq.hunt = true;
            Point pos = s.bot.getPosition();
            BotAttack.Swing sw = null;
            int drops = 0;
            for (int i = 0; i < 40; i++) {
                sw = BotMelee.INSTANCE.pick(s.self, s.bot.getMap(), pos, true);
                if (sw == null || !BotMesoExplosion.prep(s.self, sw)) {
                    break;
                }
                drops++;
            }
            int full = Math.min(15, SkillFactory.getSkill(constants.skills.ChiefBandit.MESO_EXPLOSION).getEffect(s.bot.getSkillLevel(constants.skills.ChiefBandit.MESO_EXPLOSION)).getAttackCount());
            System.out.println("[shadower] drops " + drops + " full " + full + " spent " + (before - s.bot.getMeso()) + " then " + (sw == null ? null : sw.skill()));
            assertEquals(full, drops, "stacks dropped before exploding");
            assertEquals((long) full * BotMesoExplosion.STACK, before - s.bot.getMeso(), "mesos spent");
            assertEquals(constants.skills.ChiefBandit.MESO_EXPLOSION, sw.skill(), "explodes the full set");
        }
    }

    @Test
    void aBrokeShadowerDropsNothing() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.SHADOWER, 150)) {
            build(s, Job.SHADOWER);
            s.bot.gainMeso(-s.bot.getMeso(), false);
            s.mob(8130100, (int) s.bot.getPosition().getX(), 215);
            s.self.kpq.hunt = true;
            BotAttack.Swing sw = BotMelee.INSTANCE.pick(s.self, s.bot.getMap(), s.bot.getPosition(), true);
            assertTrue(sw != null && !BotMesoExplosion.prep(s.self, sw), "no swing at the boss, or dropped mesos he does not have");
        }
    }

    /** His SP table spent to the end: every row's level, the 4th-job master levels as the books give them, a stack of Summoning Rocks when a skill uses them. */
    private static void build(BotSim s, Job job) {
        for (Item spare : new ArrayList<>(s.bot.getInventory(InventoryType.EQUIP).list())) {
            s.bot.getInventory(InventoryType.EQUIP).removeSlot(spare.getPosition());
        }
        Map<Integer, Integer> built = new TreeMap<>();
        for (int[] row : BotBuild.tableOf(s.bot)) {
            if (row[0] / 10000 <= job.getId()) {
                built.merge(row[0], row[1], Math::max);
            }
        }
        built.forEach((id, lv) -> {
            Skill sk = SkillFactory.getSkill(id);
            s.bot.changeSkillLevel(sk, (byte) Math.min(lv, sk.getMaxLevel()), sk.getMaxLevel(), -1);
        });
        if (BotSummon.consumes(s.bot, 4006001)) {
            s.bot.getInventory(InventoryType.ETC).addItem(new Item(4006001, (short) 0, (short) 100));
        }
    }

    /** Every stat the buff gives came from a buff he did cast (BotBuff.covered: they replace each other). */
    private static boolean replaced(BotSim s, int id, Set<Integer> used) {
        Set<client.BuffStat> given = new java.util.HashSet<>();
        for (int u : used) {
            Skill sk = SkillFactory.getSkill(u);
            if (sk != null && s.bot.getSkillLevel(sk) > 0) {
                sk.getEffect(s.bot.getSkillLevel(sk)).getStatups().forEach(p -> given.add(p.getLeft()));
            }
        }
        List<client.BuffStat> mine = SkillFactory.getSkill(id).getEffect(s.bot.getSkillLevel(id)).getStatups().stream().map(p -> p.getLeft()).toList();
        return !mine.isEmpty() && given.containsAll(mine);
    }

    /** Skill.wz gives it an action (or a prepare / keydown) or it costs something to use: not a passive. */
    private static boolean active(int id, StatEffect e) {
        Data sk = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000)).getChildByPath("skill/" + id);
        boolean moves = sk != null && (sk.getChildByPath("action") != null || sk.getChildByPath("prepare") != null || sk.getChildByPath("keydown") != null);
        return moves || e.getMpCon() > 0 || e.getHpCon() > 0 || e.getMoneyCon() > 0 || DataTool.getInt("level/1/itemConNo", sk, 0) > 0;
    }

    /** One of the attack picks (melee, ranged, magic, or Meso Explosion's own) offers it with a full bar. */
    private static boolean pickable(BotSim s, Skill sk, int wid) {
        if (sk.getId() == constants.skills.ChiefBandit.MESO_EXPLOSION) {
            return !s.self.style.excludes(s.bot, sk.getId());
        }
        s.bot.updateHpMp(s.bot.getCurrentMaxHp(), s.bot.getCurrentMaxMp());
        return BotMelee.attackEffect(s.bot, s.self.style, sk, wid, w -> { }) != null
                || BotRanged.attackEffect(s.bot, s.self.style, sk, BotFight.weaponType(wid), w -> { }) != null
                || BotMagic.spell(s.bot, s.self.style, sk, w -> { }) != null;
    }

    /** Every skill the bot showed the map: attacks (close, ranged, magic), skill effects (buffs), keydown starts and summons. */
    private static Set<Integer> used(BotSim s) {
        Set<Integer> out = new TreeSet<>();
        int close = SendOpcode.CLOSE_RANGE_ATTACK.getValue(), ranged = SendOpcode.RANGED_ATTACK.getValue(), magic = SendOpcode.MAGIC_ATTACK.getValue();
        int effect = SendOpcode.SHOW_FOREIGN_EFFECT.getValue(), keydown = SendOpcode.SKILL_EFFECT.getValue(), summon = SendOpcode.SPAWN_SPECIAL_MAPOBJECT.getValue();
        int me = s.bot.getId();
        synchronized (s.ownerClient) {
            for (byte[] p : s.ownerClient.got) {
                int op = (p[0] & 0xFF) | (p[1] & 0xFF) << 8;
                if (p.length < 11 || i32(p, 2) != me) {
                    continue;
                }
                if (op == close || op == ranged || op == magic) {
                    out.add((p[8] & 0xFF) > 0 ? i32(p, 9) : 0);
                } else if (op == effect && p[6] == 1) {
                    out.add(i32(p, 7));
                } else if (op == keydown) {
                    out.add(i32(p, 6));
                } else if (op == summon) {
                    out.add(i32(p, 10));
                }
            }
        }
        return out;
    }

    private static int i32(byte[] p, int at) {
        return (p[at] & 0xFF) | (p[at + 1] & 0xFF) << 8 | (p[at + 2] & 0xFF) << 16 | (p[at + 3] & 0xFF) << 24;
    }
}
