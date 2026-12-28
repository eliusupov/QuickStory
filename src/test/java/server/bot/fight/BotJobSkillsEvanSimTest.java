package server.bot.fight;

import client.Job;
import client.Skill;
import client.SkillFactory;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import constants.skills.Evan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.StatEffect;
import server.bot.BotSim;
import server.bot.life.BotBuild;
import server.bot.party.BotSummon;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An Evan of each growth, built as his SP table says (every master level as the books give it) and training on pigs: every buff he levels gets cast (Magic Booster,
 * Magic Guard, Blessing of the Onyx, Maple Warrior ...) and his attacks are listed; the attacks that the picks offer are asserted to be used in BotJobSkillsEvanSimTest.attacks.
 */
@Tag("sim")
class BotJobSkillsEvanSimTest {
    private static final int PIG = 1210100;
    private static final int[] LEVEL = {15, 25, 35, 45, 55, 70, 90, 110, 140, 180};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @ParameterizedTest
    @EnumSource(value = Job.class, names = {"EVAN1", "EVAN2", "EVAN3", "EVAN4", "EVAN5", "EVAN6", "EVAN7", "EVAN8", "EVAN9", "EVAN10"})
    void castsHisBuffs(Job job) throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), job, LEVEL[job == Job.EVAN1 ? 0 : job.getId() - 2209])) {
            build(s, job);
            int wid = s.self.weapon().getItemId();
            assertTrue(wid / 10000 == 137 || wid / 10000 == 138, "a wand or staff");
            Set<Integer> attacks = new TreeSet<>(), casts = new TreeSet<>();
            for (Skill sk : new ArrayList<>(s.bot.getSkills().keySet())) {
                int lv = s.bot.getSkillLevel(sk);
                if (lv <= 0 || server.bot.JobFamily.beginner(sk.getId() / 10000) || !active(sk.getId(), sk.getEffect(lv))) {
                    continue;
                }
                StatEffect e = sk.getEffect(lv);
                if (!BotSummon.isSummon(sk.getId()) && pickable(s, sk, wid)) {
                    attacks.add(sk.getId());
                } else if (BotSummon.isSummon(sk.getId()) || !e.getStatups().isEmpty() || e.getDuration() > 0) {
                    casts.add(sk.getId());
                }
            }
            List<server.life.Monster> pigs = new ArrayList<>();
            Map<server.life.Monster, Integer> start = new java.util.HashMap<>();
            for (int x = 300; x <= 600; x += 50) {
                pigs.add(s.mob(PIG, x, 215));
                start.put(pigs.get(pigs.size() - 1), pigs.get(pigs.size() - 1).getHp());
            }
            Set<Integer> used = new TreeSet<>();
            s.run(600_000, () -> {
                used.addAll(used(s));
                if (!s.bot.getMap().getMapObjectsInRange(new Point(0, 0), Double.POSITIVE_INFINITY, List.of(server.maps.MapObjectType.MIST)).isEmpty()) {
                    used.add(22161003); // a mist has no foreign effect packet: it stands on the map
                }
                return used.containsAll(casts) && used.stream().anyMatch(attacks::contains) && pigs.stream().anyMatch(m -> m.getHp() < start.get(m)); // a swing can miss: wait for a hit
            });
            Set<Integer> notCast = new TreeSet<>(casts);
            notCast.removeAll(used);
            notCast.removeIf(id -> replaced(s, id, used) || id == 22171004 || id == 22181003); // Hero's Will: BotHeal casts it on a status no item cures; Soul Stone: BotAlly on a dead party member
            System.out.println("[evan " + job + "] attacks " + attacks + " casts " + casts + " used " + used + " not cast " + notCast);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(pigs.stream().anyMatch(m -> m.getHp() < start.get(m)), job + " hurt no pig");
            assertTrue(used.stream().anyMatch(attacks::contains), job + " cast none of his attacks " + attacks);
            assertEquals(Set.of(), notCast, job + ": buffs never cast");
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
            s.bot.changeSkillLevel(sk, (byte) Math.min(lv, sk.getMaxLevel()), sk.isFourthJob() ? sk.getMaxLevel() : 0, -1);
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

    /** A breath hits what stands before him when he lets the key go; nobody there: the attack still goes out, or the viewers keep him charging. */
    @Test
    void aBreathHitsWhoIsInFrontOfHimAtTheRelease() throws Exception {
        for (boolean gone : new boolean[]{false, true}) {
            try (BotSim s = new BotSim(false, 100020000, new Point(450, 215), new Point(150, 215), Job.EVAN4, 45)) {
                build(s, Job.EVAN4);
                server.life.Monster pig = s.mob(PIG, 520, 215);
                int hp = pig.getHp();
                StatEffect fx = SkillFactory.getSkill(Evan.ICE_BREATH).getEffect(Math.max(1, s.bot.getSkillLevel(Evan.ICE_BREATH)));
                BotKeydown.send(s.self, new BotAttack.Swing(Evan.ICE_BREATH, fx, List.of(pig), false), (m, l, c) -> 7);
                if (gone) {
                    pig.setPosition(new Point(300, 215));
                }
                byte[][] sent = {null};
                s.run(1_500, () -> {
                    synchronized (s.ownerClient) {
                        sent[0] = s.ownerClient.got.stream().filter(p -> BotSim.opcode(p) == net.opcodes.SendOpcode.MAGIC_ATTACK.getValue()).findFirst().orElse(null);
                    }
                    return sent[0] != null;
                });
                assertTrue(sent[0] != null, "the attack goes out, gone " + gone);
                assertEquals(gone ? 0 : 1, (sent[0][6] & 0xF0) >> 4, "mobs in it, gone " + gone);
                assertEquals(gone, pig.getHp() == hp);
            }
        }
    }

    /** Skill.wz gives Blaze neither a chance nor a duration: no status (it used to stun for good). */
    @Test
    void blazeStunsNobody() {
        assertTrue(SkillFactory.getSkill(Evan.BLAZE).getEffect(30).getMonsterStati().isEmpty());
        assertTrue(SkillFactory.getSkill(Evan.FIRE_BREATH).getEffect(20).getMonsterStati().containsKey(client.status.MonsterStatus.STUN));
    }
}
