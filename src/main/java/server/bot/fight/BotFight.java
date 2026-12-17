package server.bot.fight;

import server.bot.BotCache;
import client.BuffStat;
import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.WeaponType;
import constants.skills.Aran;
import constants.skills.Assassin;
import constants.skills.Bandit;
import constants.skills.Bowmaster;
import constants.skills.Brawler;
import constants.skills.Crossbowman;
import constants.skills.DawnWarrior;
import constants.skills.Fighter;
import constants.skills.Gunslinger;
import constants.skills.Hunter;
import constants.skills.Marksman;
import constants.skills.NightWalker;
import constants.skills.Page;
import constants.skills.Spearman;
import constants.skills.ThunderBreaker;
import constants.skills.WindArcher;
import provider.Data;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.ItemInformationProvider;
import server.life.Monster;
import tools.StringUtil;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Numbers behind believable fighting: accuracy vs avoid, swing speed, reach, skill value. Mostly pure and unit-tested. */
public final class BotFight {
    private static final server.bot.BotIntCache<int[]> MOBS = new server.bot.BotIntCache<>(); // {avoid, invincible}
    private static final Map<Integer, int[]> WEAPONS = new ConcurrentHashMap<>(); // {attackSpeed, lt.x, lt.y, rb.x, rb.y}
    private BotFight() {
    }
    private static final Map<Integer, Boolean> MELEE = new ConcurrentHashMap<>();

    /** Timed Explorer and Cygnus skills a bot never casts as an upkeep buff. */
    static final Set<Integer> NOT_AUTO_BUFF = Set.of(
            4001003, 14001003, // Dark Sight: hides the bot from mobs it is meant to fight
            5001005, 15001003, // Dash: a movement burst, not an upkeep buff
            5101007, 5111005, 5121003, 15111002, // Oak Barrel, Transformation, Super Transformation: morphs that block normal attacks and skills
            5221006, // Battleship: mount with its own HP, no normal attacks
            5221010, // Speed Infusion (1 s duration, 360 s cooldown): not a real upkeep buff
            4211005, // Meso Guard: pays mesos on every hit
            4221006, // Smokescreen: area mist for a party, no buff
            2311002, 2311005); // Mystic Door, Doom: need the reagent item 4006000

    /** Skill.wz lists the skill with a mob-hit animation and no projectile: a melee attack (buffs, heals and ranged skills have none). skillType 3 is Final Attack: passive, it hits on its own. */
    public static boolean melee(int skillId) {
        return BotCache.get(MELEE, skillId, id -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
            Data sk = job == null ? null : job.getChildByPath("skill/" + id);
            return sk != null && sk.getChildByPath("hit") != null && sk.getChildByPath("ball") == null && DataTool.getIntConvert("skillType", sk, 0) != 3;
        });
    }


    /**
     * Player physical hit on a mob, v84 client (bot-client-formulas.md D): p = 100 acc / (255 + 10 gap), gap = max(0, mob level - level),
     * per hit x ~ U(0.7p, 1.3p), miss iff x < mob avoid; acc and avoid capped 0..999. Returns P(hit).
     */
    public static double hitChance(int acc, double avoid, int levelGap) {
        double eva = Math.min(999, avoid);
        if (eva <= 0) {
            return 1;
        }
        double p = 100.0 * Math.max(0, Math.min(999, acc)) / (255 + 10 * Math.max(0, levelGap));
        return p <= 0 ? 0 : Math.max(0, Math.min(1, (1.3 * p - eva) / (0.6 * p)));
    }

    /** Base accuracy by class, v84 client (C, 0x7a24ac): g = job % 1000 / 100; bowman/thief/pirate 0.6 DEX + 0.3 LUK, Brawler (raw job / 10 == 51, so not 15xx) 0.9 DEX + 0.3 LUK, others 0.8 DEX + 0.5 LUK. */
    public static int baseAccuracy(int job, int dex, int luk) {
        int g = job % 1000 / 100;
        if (job / 10 == 51) {
            return (int) (dex * 0.9 + luk * 0.3);
        }
        return g >= 3 && g <= 5 ? (int) (dex * 0.6 + luk * 0.3) : (int) (dex * 0.8 + luk * 0.5);
    }

    /** Base avoid by class, v84 client (C, 0x7a22cc): LUK/2 + DEX/4 (int division); Brawler line (raw job / 10 == 51) DEX x 1.5, Gunslinger line (== 52) DEX/8 instead; Cygnus jobs never match (bot-client-formulas.md N). */
    public static int baseAvoid(int job, int dex, int luk) {
        int line = job / 10;
        return luk / 2 + (line == 51 ? (int) (dex * 1.5) : line == 52 ? dex / 8 : dex / 4);
    }

    /** Behavior, not a game formula: chance per decision that he picks another affordable attack instead of the best. */
    static final double HUMAN_CHANCE = 0.03;

    /** Most damage per second he gives up to spend fewer mesos: only a real tie. */
    static final double TIE = 0.03;

    /** What he swings with: main / secondary stat, weapon multiplier, attack, mastery step, accuracy, level, weapon, swing speed, mesos per MP / HP point of his potions. */
    public record Attacker(int main, int sec, double mult, int watk, int step, int acc, int level, int weaponId, int speed, double mesoPerMp, double mesoPerHp) {
    }

    public static Attacker attacker(Character c, int weaponId, int speed, double mesoPerMp, double mesoPerHp) {
        int[] m = masterySkill(c, weaponId);
        return attacker(c.getJob().getId(), weaponId, c.getTotalStr(), c.getTotalDex(), c.getTotalInt(), c.getTotalLuk(), c.getTotalWatk(),
                m[0], accuracy(c, m[1]), c.getLevel(), speed, mesoPerMp, mesoPerHp);
    }

    /** Same from explicit totals: acc = the full accuracy, step = the mastery step. */
    public static Attacker attacker(int job, int weaponId, int str, int dex, int intl, int luk, int watk, int step, int acc, int level, int speed, double mesoPerMp, double mesoPerHp) {
        int wt = weaponType(weaponId);
        int[] stats = {str, dex, intl, luk};
        BotFightPhys.Formula f = BotFightPhys.formula(wt, job, wt == 45 || wt == 46 || wt == 47 || wt == 49 ? 0x16 : 5, 0, true);
        int main = str;
        int sec = dex;
        double mult;
        if (f != null) {
            main = stats[f.main()];
            sec = 0;
            for (int i = 0; i < 4; i++) {
                sec += (f.secBits() >> i & 1) != 0 ? stats[i] : 0;
            }
            mult = f.mult();
        } else {
            mult = (weaponId == 0 ? WeaponType.NOT_A_WEAPON : ItemInformationProvider.getInstance().getWeaponType(weaponId)).getMaxDamageMultiplier();
        }
        return new Attacker(main, sec, mult, watk, step, acc, level, weaponId, speed, mesoPerMp, mesoPerHp);
    }

    /**
     * Weapon multiplier per swing, v84 client (PDamage 0x7b2a06, jump table 0x7b52a6, run in Unicorn per weapon type and action): 1H axe / BW / wand / staff
     * 4.4 swing, 3.2 stab; 2H axe / BW 4.8 / 3.4; spear 3.0 / 5.0; polearm 5.0 / 3.0; swords 4.0 and 4.6 either way. Action codes 5..15 swing, 16.. stab.
     */
    public static double mult(int weaponId, int action, double dflt) {
        boolean swing = action >= 5 && action <= 15;
        return switch (weaponId / 10000) {
            case 131, 132, 137, 138 -> swing ? 4.4 : 3.2;
            case 141, 142 -> swing ? 4.8 : 3.4;
            case 143 -> swing ? 3.0 : 5.0;
            case 144 -> swing ? 5.0 : 3.0;
            default -> dflt;
        };
    }

    public static final int ROLL = 10_000_000;

    /**
     * One line that hit, v84 client PDamage 0x7b2a06 (closed form equal to the real function on 400 random inputs, 0 mismatches): stat roll
     * U(main x f, main) x mult + sec, f = (step x 5 + 10) x 0.009 (rolls: see `roll`), x attack / 100; x (100 - gap) / 100 for a mob above his level; minus a separate
     * roll U(0.5, 0.6) x PDD (PDD capped 1999); then x skill % (when above 0); clamped 1..199999. rs and rp are the client's rnd % 10^7.
     */
    public static int damage(Attacker a, double mult, int gap, int pdd, int pct, int rs, int rp) {
        double u = roll(a.main() * ((a.step() * 5 + 10) * MASTERY_K), a.main(), rs);
        double d = (u * mult + a.sec()) * a.watk() * 0.01;
        if (gap > 0) {
            d = (100.0 - gap) * d * 0.01;
        }
        double p = Math.min(1999, Math.max(0, pdd));
        d -= roll(p * 0.5, p * 0.6, rp);
        if (pct > 0) {
            d = pct * 0.01 * d;
        }
        return (int) Math.min(199999, Math.max(1, d));
    }

    /** Client roll scale: 1e-7 x 10^7/(10^7 - 1), so a roll of 10^7 - 1 gives exactly 1.0 (0xb502d0). */
    static final double ROLL_K = 1.00000010000001e-7;
    static final double PERCENT_K = 1.00000010000001e-5;
    static final double MASTERY_K = 0.009000000000000001;
    static final double FLOAT_PERCENT = 0.009999999776482582; // the float 0.01 the client widens (0xb4f494)

    /** Client get_rand(a, b) for a roll r = rnd % 10^7. */
    public static double roll(double a, double b, int r) {
        double lo = Math.min(a, b);
        double hi = Math.max(a, b);
        return lo == hi ? lo : lo + ((hi - lo) * r) * ROLL_K;
    }

    /** Weapon type as the client reads it: item id / 10000 % 100, 0 for anything that is not a weapon (valid 30..33 and 37..49). */
    public static int weaponType(int weaponId) {
        int t = weaponId / 10000 % 100;
        return t >= 30 && t <= 33 || t >= 37 && t <= 49 ? t : 0;
    }


    /** One way to swing: expected damage, its time, its cost in mesos, the relative std dev of its damage roll, and whether it is the basic attack. */
    record Cand(double damage, double ms, double mesos, double noise, boolean basic) {
        Cand(double damage, double ms, double mesos, double noise) {
            this(damage, ms, mesos, noise, false);
        }

        double dps() {
            return damage / ms;
        }
    }

    /** Expected damage on each mob = min(hit chance x average line x lines, the mob's remaining HP): overkill earns nothing. */
    static Cand cand(Attacker a, List<Monster> mobs, int skill, int pct, int lines, int mpCon, int hpCon) {
        double dmg = 0;
        double noise = 0;
        BotTiming.Move mv = BotTiming.move(skill, a.weaponId(), a.level(), a.speed(), false, 0);
        double mult = mult(a.weaponId(), mv.code(), a.mult());
        for (Monster m : mobs) {
            int gap = m.getLevel() - a.level();
            int pdd = m.getStats().getPDDamage();
            double lo = damage(a, mult, gap, pdd, pct, 0, ROLL - 1);
            double hi = damage(a, mult, gap, pdd, pct, ROLL - 1, 0);
            dmg += Math.min(hitChance(a.acc(), mob(m.getId())[0], gap) * (lo + hi) / 2 * lines, m.getHp());
            noise += (hi - lo) / (hi + lo) / Math.sqrt(3) / mobs.size(); // std dev of a uniform roll over its mean
        }
        return new Cand(dmg, Math.max(1, mv.totalMs()), mpCon * a.mesoPerMp() + hpCon * a.mesoPerHp(), noise, skill == 0);
    }

    /**
     * Index of the pick: the highest damage per second among the skills (the basic attack only when no skill does damage); options within the
     * damage roll's relative std dev of it (at most TIE) tie, and the cheapest in mesos wins. With chance `human` he takes another skill instead. -1 when no option does damage.
     */
    static int pick(List<Cand> c, double human, Random rnd) {
        boolean skills = c.stream().anyMatch(o -> o.damage() > 0 && !o.basic());
        int best = -1;
        for (int i = 0; i < c.size(); i++) {
            if (usable(c.get(i), skills) && (best < 0 || c.get(i).dps() > c.get(best).dps())) {
                best = i;
            }
        }
        if (best < 0) {
            return -1;
        }
        double floor = c.get(best).dps() * (1 - Math.min(TIE, c.get(best).noise()));
        int pick = best;
        for (int i = 0; i < c.size(); i++) {
            Cand o = c.get(i);
            if (usable(o, skills) && o.dps() >= floor && (o.mesos() < c.get(pick).mesos() || o.mesos() == c.get(pick).mesos() && o.dps() > c.get(pick).dps())) {
                pick = i;
            }
        }
        List<Integer> others = new ArrayList<>();
        for (int i = 0; i < c.size(); i++) {
            if (i != pick && usable(c.get(i), skills)) {
                others.add(i);
            }
        }
        return !others.isEmpty() && rnd.nextDouble() < human ? others.get(rnd.nextInt(others.size())) : pick;
    }

    private static boolean usable(Cand o, boolean skills) {
        return o.damage() > 0 && !(skills && o.basic());
    }

    /** Lowest stat roll as a share of the top one: f = (Skill.wz "mastery" step x 5 + 10) x 0.009, v84 client PDamage 0x7b2a2b..0x7b2b72 (10% base, 5% per step, x 0.9). */
    public static double mastery(int step) {
        return (step * 5 + 10) * 0.009;
    }

    /** Lowest hit for a given top hit before defense: (main x f x mult + sec) / (main x mult + sec). */
    public static int minDamage(int max, double mult, int main, int sec, double mastery) {
        return (int) (max * (mastery * mult * main + sec) / (mult * main + sec));
    }

    /** Weapon-mastery skills by weapon item class, 4th-job expert skill first (Bow Expert, Marksman Boost: mastery 11+). Mage spells carry their own Skill.wz `mastery`. */
    static int[] masterySkillIds(int weaponId) {
        return switch (weaponId / 10000) {
            case 130, 140 -> new int[]{Fighter.SWORD_MASTERY, Page.SWORD_MASTERY, DawnWarrior.SWORD_MASTERY};
            case 131, 141 -> new int[]{Fighter.AXE_MASTERY};
            case 132, 142 -> new int[]{Page.BW_MASTERY};
            case 143 -> new int[]{Spearman.SPEAR_MASTERY};
            case 144 -> new int[]{Spearman.POLEARM_MASTERY, Aran.HIGH_MASTERY, Aran.POLEARM_MASTERY};
            case 133 -> new int[]{Bandit.DAGGER_MASTERY};
            case 147 -> new int[]{Assassin.CLAW_MASTERY, NightWalker.CLAW_MASTERY};
            case 145 -> new int[]{Bowmaster.BOW_EXPERT, Hunter.BOW_MASTERY, WindArcher.BOW_EXPERT, WindArcher.BOW_MASTERY};
            case 146 -> new int[]{Marksman.MARKSMAN_BOOST, Crossbowman.CROSSBOW_MASTERY};
            case 148 -> new int[]{Brawler.KNUCKLER_MASTERY, ThunderBreaker.KNUCKLER_MASTERY};
            case 149 -> new int[]{Gunslinger.GUN_MASTERY};
            default -> new int[0];
        };
    }

    /** {mastery step, accuracy} of the learned mastery skill for this weapon (Skill.wz level mastery / x), {0, 0} when none. */
    private static final java.util.Map<Long, int[]> MASTERY_LV = new java.util.concurrent.ConcurrentHashMap<>();

    public static int[] masterySkill(Character c, int weaponId) {
        for (int id : masterySkillIds(weaponId)) {
            int lv = c.getSkillLevel(id);
            int[] m = lv <= 0 ? null : BotCache.get(MASTERY_LV, id * 1000L + lv, k -> {
                Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
                Data node = job == null ? null : job.getChildByPath("skill/" + id + "/level/" + lv);
                return node == null ? new int[0] : new int[]{DataTool.getIntConvert("mastery", node, 0), DataTool.getIntConvert("x", node, 0)};
            });
            if (m != null && m.length == 2) {
                return m.clone();
            }
        }
        return new int[2];
    }

    static final int BOX_MARGIN_PX = 10;

    /** Reach box in front of `pos` from a left-facing lt/rb, widened to include the body so adjacent mobs count. */
    public static Rectangle box(Point pos, boolean left, Point lt, Point rb) {
        Rectangle r = left ? new Rectangle(pos.x + lt.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y)
                : new Rectangle(pos.x - rb.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y);
        r.add(pos);
        r.grow(BOX_MARGIN_PX, BOX_MARGIN_PX);
        return r;
    }

    /** His swing accuracy as the client hit formula reads it; -1 for a mage (spells are judged elsewhere). */
    public static int swingAcc(Character c) {
        if (c.getJob().getId() / 100 % 10 == 2) {
            return -1;
        }
        Item w = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        return accuracy(c, masterySkill(c, w == null ? 0 : w.getItemId())[1]);
    }

    /** Every swing of his would miss this mob (hit chance 0): he cannot hurt it, whatever the reach. */
    public static boolean neverHits(int swingAcc, int mobId, int levelGap) {
        return swingAcc >= 0 && hitChance(swingAcc, mob(mobId)[0], levelGap) == 0;
    }

    /** Accuracy = class base (baseAccuracy) + worn acc + ACC buff + mastery skill acc. */
    public static int accuracy(Character c, int masteryAcc) {
        int acc = baseAccuracy(c.getJob().getId(), c.getTotalDex(), c.getTotalLuk()) + masteryAcc;
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            acc += ((Equip) it).getAcc();
        }
        Integer buff = c.getBuffedValue(BuffStat.ACC);
        return buff == null ? acc : acc + buff;
    }

    public static int[] mob(int mobId) {
        return MOBS.get(mobId, id -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(id + ".img", '0', 11));
            return d == null ? new int[2] : new int[]{DataTool.getIntConvert("info/eva", d, 0), DataTool.getIntConvert("info/invincible", d, 0)};
        });
    }

    /** Speed and the first afterimage swing box (barehanded default when unknown). */
    public static int[] weapon(int itemId) {
        return BotCache.get(WEAPONS, itemId, id -> {
            int[] out = {6, -60, -40, -10, 0};
            DataProvider wz = DataProviderFactory.getDataProvider(WZFiles.CHARACTER);
            Data w = id == 0 ? null : wz.getData("Weapon/" + String.format("%08d.img", id));
            if (w == null) {
                return out;
            }
            out[0] = DataTool.getIntConvert("info/attackSpeed", w, 6);
            Data after = wz.getData("Afterimage/" + DataTool.getString("info/afterImage", w, "") + ".img");
            Data swings = after == null ? null : after.getChildByPath("0");
            if (swings != null) { // the v84 client reaches with the box of the stance it rolls (0x414f01): he swings only where every stance it may roll reaches
                int[] box = null;
                for (String stance : BotTiming.regularStances(id)) {
                    Data swing = swings.getChildByPath(stance);
                    if (swing == null || swing.getChildByPath("lt") == null) {
                        continue;
                    }
                    Point lt = (Point) swing.getChildByPath("lt").getData();
                    Point rb = (Point) swing.getChildByPath("rb").getData();
                    box = box == null ? new int[]{out[0], lt.x, lt.y, rb.x, rb.y}
                            : new int[]{out[0], Math.max(box[1], lt.x), Math.max(box[2], lt.y), Math.min(box[3], rb.x), Math.min(box[4], rb.y)};
                }
                if (box != null && box[1] < box[3] && box[2] < box[4]) {
                    return box;
                }
                for (Data swing : swings) {
                    if (swing.getChildByPath("lt") != null) {
                        Point lt = (Point) swing.getChildByPath("lt").getData();
                        Point rb = (Point) swing.getChildByPath("rb").getData();
                        return new int[]{out[0], lt.x, lt.y, rb.x, rb.y};
                    }
                }
            }
            return out;
        });
    }
}
