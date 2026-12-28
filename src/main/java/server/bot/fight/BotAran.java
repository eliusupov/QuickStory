package server.bot.fight;

import client.BuffStat;
import client.Character;
import client.SkillFactory;
import client.inventory.Item;
import net.server.channel.handlers.AranComboHandler;
import net.server.channel.handlers.RangedAttackHandler;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import net.server.Server;
import server.StatEffect;
import server.bot.Bot;
import server.bot.BotCache;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Aran on a polearm, as the v84 client plays him (bot-client-formulas.md K): one ARAN_COMBO_COUNTER per landed damage line, the 3 s combo decay, the 30 / 100 / 200 combo skills
 * sent as ranged attacks, Double / Triple Swing swapped for the hidden Full / Over Swing skills, Final Charge / Cross / Blow only right after a Triple Swing, and the Combo Ability
 * and Combo Critical terms of PDamage. Per-tick cost: one job compare per bot, one map get for an Aran.
 */
public final class BotAran implements BotAttack {
    public static final BotAran INSTANCE = new BotAran();
    private static final AranComboHandler COMBO = new AranComboHandler();
    private static final RangedAttackHandler RANGED = new RangedAttackHandler();

    static final int COMBO_ABILITY = 21000000, BEGINNER_ABILITY = 20000017, COMBO_CRITICAL = 21110000, BEGINNER_CRITICAL = 20000018;
    static final int DOUBLE_SWING = 21000002, TRIPLE_SWING = 21100001, FULL_SWING = 21110002, OVER_SWING = 21120002;
    static final int FULL_DOUBLE = 21110007, FULL_TRIPLE = 21110008, OVER_DOUBLE = 21120009, OVER_TRIPLE = 21120010;
    static final int COMBO_SMASH = 21100004, COMBO_FENRIR = 21110004, COMBO_TEMPEST = 21120006;
    static final int FINAL_CHARGE = 21100002, FINAL_TOSS = 21110003, FINAL_BLOW = 21120005, BEGINNER_FINAL_BLOW = 20000016, BEGINNER_DOUBLE = 20000014, BEGINNER_TRIPLE = 20000015;
    static final int ROLLING_SPIN = 21110006;
    private static final int POLEARM = 44;
    /** Client timeout (0x983930..0x98395f): the combo resets once its last hit is over 3000 ms old. */
    static final long DECAY_MS = 3000;
    /** Client action of an Aran basic swing: 0x7a + rnd % 3 (0x98927a..0x9892f2), all stabs to the formula; BotTiming still plays the weapon's family code. */
    static final int BASIC_ACTION = 0x7a;

    private BotAran() {
    }

    private static final class State {
        final ArrayList<long[]> due = new ArrayList<>(); // {send at ms, packets}
        boolean chain; // the last swing was a Triple Swing
    }

    private static final Map<Integer, State> STATE = new ConcurrentHashMap<>();

    private static State state(Character c) {
        return STATE.computeIfAbsent(c.getId(), k -> new State());
    }

    // ---- client rules (pure) ----

    public static boolean aran(int job) {
        return job == 2000 || job / 100 == 21;
    }

    /** Combo count a skill needs, the client's table 0x788dc6: Smash and Drain 30, Fenrir 100, Tempest and Barrier 200, 0 for any other skill. */
    static int comboNeeded(int skill) {
        return skill == COMBO_SMASH || skill == 21100005 ? 30 : skill == COMBO_FENRIR ? 100 : skill == COMBO_TEMPEST || skill == 21120007 ? 200 : 0;
    }

    /** The ranged-path ones (Smash, Fenrir, Tempest); Drain and Barrier are buffs. */
    static boolean comboAttack(int skill) {
        return skill == COMBO_SMASH || skill == COMBO_FENRIR || skill == COMBO_TEMPEST;
    }

    /** Combo Ability's skill id: the Aran beginner's stand-in for job 2000 (0x67ecca, 0x983924, 0x99ff9c), Combo Ability itself otherwise. */
    static int abilityId(int job) {
        return job == 2000 ? BEGINNER_ABILITY : COMBO_ABILITY;
    }

    /** Combo Critical's skill id, same rule (0x7b2d3f). */
    static int criticalId(int job) {
        return job == 2000 ? BEGINNER_CRITICAL : COMBO_CRITICAL;
    }

    /** The skill id the client sends for Double / Triple Swing (0x9a6727..0x9a67d9): Over Swing's hidden skill when Over Swing is learned, else Full Swing's, else the skill itself. */
    static int swapped(int skill, int overLevel, int fullLevel) {
        if (skill != DOUBLE_SWING && skill != TRIPLE_SWING) {
            return skill;
        }
        boolean dbl = skill == DOUBLE_SWING;
        return overLevel > 0 ? dbl ? OVER_DOUBLE : OVER_TRIPLE : fullLevel > 0 ? dbl ? FULL_DOUBLE : FULL_TRIPLE : skill;
    }

    private static final Map<Integer, int[]> SWING_BOX = new ConcurrentHashMap<>();

    /** The hidden Full / Over Swing skills carry their box in their own afterimage (Skill.wz), not in the level data: {left, top, right, bottom}; null for any other skill. */
    static int[] swingBox(int skill) {
        if (skill != FULL_DOUBLE && skill != FULL_TRIPLE && skill != OVER_DOUBLE && skill != OVER_TRIPLE) {
            return null;
        }
        return BotCache.get(SWING_BOX, skill, id -> {
            Data box = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(id / 10000 + ".img").getChildByPath("skill/" + id + "/afterimage/poleArm").getChildren().get(0);
            Point lt = DataTool.getPoint("lt", box), rb = DataTool.getPoint("rb", box);
            return new int[]{lt.x, lt.y, rb.x, rb.y};
        });
    }

    /** How a swing that hit moves him (0x98d2ee..0x98d75f), for BotBody.dash: a 15 px step in the swing, Final Charge's run of an eighth of its reach per 30 ms; null for any other skill. */
    public static int[][] steps(int skill, boolean left, boolean immobile) {
        int step = immobile ? 0 : left ? -15 : 15, run = (left ? -1 : 1) * 250 / 8;
        return switch (skill) {
            case DOUBLE_SWING, BEGINNER_DOUBLE -> new int[][]{{0, 0, 240}, {0, step, 30}};
            case TRIPLE_SWING, BEGINNER_TRIPLE, FULL_TRIPLE, OVER_TRIPLE -> new int[][]{{0, 0, 150}, {0, step, 30}};
            case FULL_DOUBLE, OVER_DOUBLE -> new int[][]{{0, step, 30}};
            case FINAL_CHARGE -> new int[][]{{0, 0, 60}, {0, run, 90}, {2, run, 180}};
            default -> null;
        };
    }

    /** His last swing was a Triple Swing: a finisher can follow. */
    static boolean chained(Character c) {
        State s = STATE.get(c.getId());
        return s != null && s.chain;
    }

    static boolean triple(int skill) {
        return skill == TRIPLE_SWING || skill == FULL_TRIPLE || skill == OVER_TRIPLE || skill == BEGINNER_TRIPLE;
    }

    /** The strongest finisher he has, as damage % times its hits; 0 with none. */
    static int finisherDamage(Character c) {
        int best = 0;
        for (int id : new int[]{FINAL_CHARGE, FINAL_TOSS, FINAL_BLOW, BEGINNER_FINAL_BLOW}) {
            int lv = c.getSkillLevel(id);
            server.StatEffect e = lv > 0 ? client.SkillFactory.getSkill(id).getEffect(lv) : null;
            best = e == null ? best : Math.max(best, e.getDamage() * Math.max(1, e.getAttackCount()));
        }
        return best;
    }

    static boolean finisher(int skill) {
        return skill == FINAL_CHARGE || skill == FINAL_TOSS || skill == FINAL_BLOW || skill == BEGINNER_FINAL_BLOW;
    }

    /** The combo the client shows: 0 once the last hit is over DECAY_MS old (strictly), the counter otherwise. */
    static int effective(int combo, long lastAt, long now) {
        return combo > 0 && lastAt + DECAY_MS < now ? 0 : combo;
    }

    /** The combo buff the server holds: it applies one at every 10 up to 100, and not past the Combo Ability level (a job 2000 has no level cap). 0 below 10 hits. */
    static int tier(int combo, int job, int abilityLevel) {
        int t = Math.min(10, combo / 10);
        return job == 2000 ? t : Math.min(t, abilityLevel);
    }

    /** Combo Ability's attack in the client's WATK getter (0x7a0add, 0x788dfe): 1 per tier, tiers capped by the skill level. */
    static int watkBonus(int tier, int abilityLevel) {
        return Math.max(0, Math.min(tier, abilityLevel));
    }

    /**
     * Combo Critical in PDamage (0x7b2d04..0x7b2e14), level data x / y / damage: n = min(tier, x), rate = clamp(y n + 10, 0, 100), crit damage + `damage` n percent.
     * Unchanged without the buff (tier 0) or the skill.
     */
    static BotFightPhys.Crit critical(BotFightPhys.Crit base, int tier, int level, int x, int y, int damage) {
        if (tier < 1 || level <= 0) {
            return base;
        }
        int n = Math.min(tier, x);
        return new BotFightPhys.Crit(base.level(), base.rate(), base.dmg(), base.sharpEyes(), base.stun(), base.stunRate(), base.stunDmg(), true,
                Math.min(100, Math.max(0, y * n + 10)), damage * n);
    }

    /** Aran mastery (0x786aa2 at 0x786da1): High Mastery's step when it has one, else Polearm Mastery's; both give their accuracy {step, accuracy}. */
    static int[] mastery(Character c) {
        int pm = c.getSkillLevel(21100000);
        int hm = c.getSkillLevel(21120001);
        int[] p = pm > 0 ? new int[]{levelInt(21100000, pm, "mastery"), levelInt(21100000, pm, "x")} : new int[2];
        int[] h = hm > 0 ? new int[]{levelInt(21120001, hm, "mastery"), levelInt(21120001, hm, "x")} : new int[2];
        return new int[]{h[0] != 0 ? h[0] : p[0], p[1] + h[1]};
    }

    private record LevelKey(int skill, int level, String key) {
    }

    private static final Map<LevelKey, Integer> LEVEL = new ConcurrentHashMap<>();

    static int levelInt(int skill, int level, String key) {
        return BotCache.get(LEVEL, new LevelKey(skill, level, key), k -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", skill / 10000));
            Data node = job == null ? null : job.getChildByPath("skill/" + skill + "/level/" + level);
            return node == null ? 0 : DataTool.getIntConvert(key, node, 0);
        });
    }

    // ---- the bot's side ----

    static int abilityLevel(Character c) {
        return c.getSkillLevel(abilityId(c.getJob().getId()));
    }

    private static boolean polearm(Character c) {
        Item w = c.getInventory(client.inventory.InventoryType.EQUIPPED).getItem((short) -11);
        return w != null && BotFight.weaponType(w.getItemId()) == POLEARM;
    }

    /** The combo as the client counts it now. */
    static int combo(Character c) {
        return effective(c.getCombo(), c.getLastCombo(), Server.getInstance().getCurrentTime());
    }

    /** Melee skills he does not have: Double / Triple Swing once a hidden swing replaces them, a finisher outside the chain. */
    static boolean allows(Character c, int skill) {
        if (skill / 1000000 != 21 && skill != BEGINNER_FINAL_BLOW) {
            return true;
        }
        if (comboAttack(skill)) {
            return false; // the ranged path, comboSwing
        }
        if (finisher(skill)) {
            return chained(c);
        }
        if (skill == FULL_DOUBLE || skill == FULL_TRIPLE) {
            return c.getSkillLevel(OVER_SWING) <= 0; // Over Swing's hidden skills take their place
        }
        int swapped = swapped(skill, c.getSkillLevel(OVER_SWING), c.getSkillLevel(FULL_SWING));
        return swapped == skill || c.getSkillLevel(swapped) <= 0;
    }

    /** One line of one mob: the real physical formula with Combo Ability's attack and Combo Critical, Darkness as in melee and ranged. */
    static BotKeydown.Line roll(Character bot, int skill, int pct, int wid, BotFight.Attacker att, int code, boolean ranged) {
        int job = bot.getJob().getId();
        int abLv = abilityLevel(bot);
        int tier = tier(combo(bot), job, job == 2000 ? 10 : bot.getSkillLevel(COMBO_ABILITY));
        StatEffect buff = bot.getBuffEffect(BuffStat.ARAN_COMBO);
        int watk = bot.getTotalWatk() - (buff == null ? 0 : buff.getX()) + watkBonus(tier, abLv);
        int[] m = mastery(bot);
        BotFightPhys.Striker st = new BotFightPhys.Striker(job, bot.getLevel(), bot.getTotalStr(), bot.getTotalDex(), bot.getTotalInt(), bot.getTotalLuk(),
                watk, m[0], BotFight.accuracy(bot, m[1]), wid, 0);
        int lv = bot.getSkillLevel(skill);
        BotFightPhys.Move move = new BotFightPhys.Move(skill, skill == 0 ? BASIC_ACTION : code, ranged, pct, levelInt(skill, lv, "prop"), 0, 0);
        int cid = criticalId(job);
        int cl = bot.getSkillLevel(cid);
        BotFightPhys.Crit crit = critical(new BotFightPhys.Crit(0, 0, 0, 0, false, 0, 0), tier, cl, levelInt(cid, cl, "x"), levelInt(cid, cl, "y"), levelInt(cid, cl, "damage"));
        boolean dark = bot.hasDisease(client.Disease.DARKNESS);
        return (mob, line, charge) -> {
            double chance = BotFight.hitChance(att.acc(), BotFight.mob(mob.getId())[0], mob.getLevel() - bot.getLevel());
            BotFightPhys.PhysMob pm = new BotFightPhys.PhysMob(mob.getLevel(), mob.getStats().getPDDamage(), dark ? 0 : BotFight.mob(mob.getId())[0], new int[8]);
            boolean lands = !dark || Bot.rng().nextDouble() < BotEngage.lineChance(true, chance);
            return lands ? BotFightPhys.physLine(st, move, pm, null, crit, line, () -> Bot.rng().nextInt(BotFight.ROLL)).damage() : 0;
        };
    }

    /**
     * A swing went out: the next finisher is open only after a Triple Swing, and every mob's landed damage lines each owe one ARAN_COMBO_COUNTER when that mob's damage shows
     * (the client sends it from the damage record, 0x67ed01), only with Combo Ability learned and a polearm in hand.
     */
    static void swung(Bot b, int skill, List<BotPackets.Hit> hits, long now) {
        Character bot = b.bot;
        State s = state(bot);
        s.chain = triple(skill);
        if (abilityLevel(bot) <= 0 || !polearm(bot)) {
            return;
        }
        for (BotPackets.Hit h : hits) {
            long n = java.util.Arrays.stream(h.damage()).filter(d -> d > 0).count();
            if (n > 0) {
                s.due.add(new long[]{now + h.delayMs(), n});
            }
        }
    }

    /** Sends the counters whose damage has shown. */
    public static void tick(Character bot, long now) {
        State s = STATE.get(bot.getId()); // only an Aran's swings put one here
        if (s == null || s.due.isEmpty()) {
            return;
        }
        for (int i = s.due.size() - 1; i >= 0; i--) {
            long[] d = s.due.get(i);
            if (d[0] <= now) {
                s.due.remove(i);
                for (long k = 0; k < d[1]; k++) {
                    COMBO.handlePacket(BotPackets.in(BotPackets.aranCombo()), bot.getClient());
                }
            }
        }
    }

    // ---- picking and sending ----

    @Override
    public Swing pick(Bot b, MapleMap map, Point pos, Boolean left) {
        Swing melee = BotMelee.INSTANCE.pick(b, map, pos, left);
        Swing out = comboSwing(b, map, pos, left, melee);
        if (out == null) {
            state(b.bot).chain = false; // nothing to swing at: the chain is lost
        }
        return out;
    }

    /** The highest combo skill he has the count for (the client's Down + Right + attack picks it so), weighed against the melee pick by damage per second. */
    private Swing comboSwing(Bot b, MapleMap map, Point pos, Boolean left, Swing melee) {
        Character bot = b.bot;
        int combo = combo(bot);
        int id = combo >= 200 && bot.getSkillLevel(COMBO_TEMPEST) > 0 ? COMBO_TEMPEST : combo >= 100 && bot.getSkillLevel(COMBO_FENRIR) > 0 ? COMBO_FENRIR
                : combo >= 30 && bot.getSkillLevel(COMBO_SMASH) > 0 ? COMBO_SMASH : 0;
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        if (id == 0 || BotFight.weaponType(wid) != POLEARM || !BotGate.can(BotGate.Action.SKILL, bot::hasDisease) || b.style.excludes(bot, id)) {
            return melee;
        }
        int lv = bot.getSkillLevel(id);
        StatEffect e = SkillFactory.getSkill(id).getEffect(lv);
        if (e == null || e.getDamage() <= 0) {
            return melee;
        }
        BotFight.Attacker a = BotFight.attacker(bot, wid, b.attackSpeed(w), server.bot.shop.BotShopData.mesoPerPoint(bot, server.bot.shop.BotShopData.Kind.MP),
                server.bot.shop.BotShopData.mesoPerPoint(bot, server.bot.shop.BotShopData.Kind.HP));
        BotRanged.Spacing sp = BotRanged.Spacing.of(bot.getJob().getId());
        BotFight.Cand meleeCand = null;
        if (melee != null) {
            StatEffect mf = melee.fx();
            meleeCand = BotFight.cand(a, melee.mobs(), melee.skill(), mf == null ? 100 : mf.getDamage(), mf == null ? 1 : mf.getAttackCount(), mf == null ? 0 : mf.getMpCon(), mf == null ? 0 : mf.getHpCon());
        }
        Swing best = null;
        double bestDps = meleeCand == null ? 0 : meleeCand.dps(); // the combo skill wins only on damage per second: no `human` detour, or Smash would eat the combo at 30
        int range = levelInt(id, lv, "range");
        for (boolean l : left == null ? new boolean[]{true, false} : new boolean[]{left}) {
            List<Monster> hit = b.target.inBox(map, BotRanged.reach(pos, l, id, e, range, sp), pos, Math.max(1, e.getMobCount()));
            double dps = BotFight.cand(a, hit, id, e.getDamage(), BotRanged.lines(e), 0, 0).dps();
            if (dps > bestDps) {
                best = new Swing(id, e, hit, l);
                bestDps = dps;
            }
        }
        return best == null ? melee : best;
    }

    @Override
    public void send(Bot b, Swing sw) {
        if (comboAttack(sw.skill())) {
            sendCombo(b, sw);
        } else {
            BotMelee.INSTANCE.send(b, sw);
        }
    }

    /** Smash, Fenrir or Tempest: a ranged-path attack with no projectile, the server takes the combo (RangedAttackHandler). */
    private void sendCombo(Bot b, Swing sw) {
        Character bot = b.bot;
        long now = BotClock.now();
        if (!b.can(BotGate.Action.ATTACK) || !BotEngage.swung(now, b.swingUntil) || combo(bot) < comboNeeded(sw.skill())) {
            return;
        }
        StatEffect fx = sw.fx();
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        int speed = b.attackSpeed(w);
        BotFight.Attacker att = BotFight.attacker(bot, wid, speed, 0, 0);
        BotTiming.Move mv = sw.skill() == 0 ? BotTiming.aranBasic(wid, bot.getLevel(), speed, Bot.rng().nextDouble())
                : BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        if (mv.code() < 0) {
            mv = BotTiming.aranBasic(wid, bot.getLevel(), speed, Bot.rng().nextDouble());
        }
        int lines = BotRanged.lines(fx);
        BotKeydown.Line roll = roll(bot, sw.skill(), fx.getDamage(), wid, att, mv.code(), true);
        List<BotPackets.Hit> hits = new ArrayList<>();
        for (Monster mob : sw.mobs()) {
            int[] damage = new int[lines];
            for (int i = 0; i < lines; i++) {
                damage[i] = roll.roll(mob, i, 0);
            }
            int n = mob.getStats().hitAnimations();
            int dx = Math.abs(mob.getPosition().x - bot.getPosition().x);
            int delay = Math.min(Short.MAX_VALUE, mv.hitMs() + BotRanged.BALL_LEAD_MS + (int) Math.round(BotRanged.TRAVEL_MS_PER_PX * dx));
            hits.add(new BotPackets.Hit(mob.getObjectId(), mob.getPosition(), delay, damage, n <= 0 ? 0xFF : 6 + Bot.rng().nextInt(n),
                    BotPackets.foreAction(mob.getStance(), mob.getStats().getFixedStance() != 0), 0, 1));
        }
        List<Monster> led = sw.mobs().stream().filter(BotMobs::drives).toList();
        byte[] raw = BotPackets.ranged(new BotPackets.Attack(sw.skill(), 0, 0, mv.code(), sw.left(), speed, b.fieldKey(), hits)).getBytes();
        RANGED.handlePacket(BotRanged.wrap(BotRanged.finish(raw, (int) now, 0, bot.getPosition())), bot.getClient());
        for (BotPackets.Hit h : hits) {
            Monster m = led.stream().filter(l -> l.getObjectId() == h.oid()).findFirst().orElse(null);
            if (m != null && java.util.Arrays.stream(h.damage()).sum() > 0) {
                BotMobs.hit(m, h.hitAction(), java.util.Arrays.stream(h.damage()).max().getAsInt(), BotMobs.push(bot, sw.skill(), wid, sw.left(), m, Bot.rng()), now, h.delayMs());
            }
        }
        swung(b, sw.skill(), hits, now);
        b.swingUntil = now + mv.totalMs();
        if (b.body != null) {
            b.body.alert(now);
        }
        b.planSeed = Bot.rng().nextLong();
        Bot.log.info("[bot] aran combo skill {} on {} mob(s), {} ms", sw.skill(), sw.mobs().size(), mv.totalMs());
    }
}
