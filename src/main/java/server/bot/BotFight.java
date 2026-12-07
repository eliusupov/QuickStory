package server.bot;

import client.BuffStat;
import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.WeaponType;
import constants.skills.Fighter;
import constants.skills.Page;
import constants.skills.Spearman;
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
import java.util.concurrent.ConcurrentHashMap;

/** Numbers behind believable fighting: accuracy vs avoid, swing speed, reach, skill value. Mostly pure and unit-tested. */
final class BotFight {
    private static final Map<Integer, int[]> MOBS = new ConcurrentHashMap<>(); // {avoid, invincible}
    private static final Map<Integer, int[]> WEAPONS = new ConcurrentHashMap<>(); // {attackSpeed, lt.x, lt.y, rb.x, rb.y}
    private BotFight() {
    }
    private static final Map<Integer, Boolean> MELEE = new ConcurrentHashMap<>();

    /** Skill.wz lists the skill with a mob-hit animation and no projectile: a melee attack (passives, buffs, heals and ranged skills have none). */
    static boolean melee(int skillId) {
        return MELEE.computeIfAbsent(skillId, id -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
            Data sk = job == null ? null : job.getChildByPath("skill/" + id);
            return sk != null && sk.getChildByPath("hit") != null && sk.getChildByPath("ball") == null;
        });
    }


    /**
     * Player physical hit on a mob, v84 client (bot-client-formulas.md D): p = 100 acc / (255 + 10 gap), gap = max(0, mob level - level),
     * per hit x ~ U(0.7p, 1.3p), miss iff x < mob avoid; acc and avoid capped 0..999. Returns P(hit).
     */
    static double hitChance(int acc, double avoid, int levelGap) {
        double eva = Math.min(999, avoid);
        if (eva <= 0) {
            return 1;
        }
        double p = 100.0 * Math.max(0, Math.min(999, acc)) / (255 + 10 * Math.max(0, levelGap));
        return p <= 0 ? 0 : Math.max(0, Math.min(1, (1.3 * p - eva) / (0.6 * p)));
    }

    /** Base accuracy by class, v84 client (C, 0x7a24ac): g = job/100%10; bowman/thief/pirate 0.6 DEX + 0.3 LUK, Brawler 0.9 DEX + 0.3 LUK, others 0.8 DEX + 0.5 LUK. */
    static int baseAccuracy(int job, int dex, int luk) {
        int g = job % 1000 / 100;
        if (job % 1000 / 10 == 51) {
            return (int) (dex * 0.9 + luk * 0.3);
        }
        return g >= 3 && g <= 5 ? (int) (dex * 0.6 + luk * 0.3) : (int) (dex * 0.8 + luk * 0.5);
    }

    /** Base avoid by class, v84 client (C, 0x7a22cc): LUK/2 + DEX/4 (int division); Brawler line DEX x 1.5, Gunslinger line DEX/8 instead. */
    static int baseAvoid(int job, int dex, int luk) {
        int line = job % 1000 / 10;
        return luk / 2 + (line == 51 ? (int) (dex * 1.5) : line == 52 ? dex / 8 : dex / 4);
    }

    /** Behavior, not a game formula: chance per decision that he picks another affordable attack instead of the best. */
    static final double HUMAN_CHANCE = 0.10;

    /** What he swings with: main / secondary stat, weapon multiplier, attack, mastery step, accuracy, level, weapon, swing speed, mesos per MP / HP point of his potions. */
    record Attacker(int main, int sec, double mult, int watk, int step, int acc, int level, int weaponId, int speed, double mesoPerMp, double mesoPerHp) {
    }

    static Attacker attacker(Character c, int weaponId, int speed, double mesoPerMp, double mesoPerHp) {
        WeaponType type = weaponId == 0 ? WeaponType.NOT_A_WEAPON : ItemInformationProvider.getInstance().getWeaponType(weaponId);
        boolean dex = type == WeaponType.BOW || type == WeaponType.CROSSBOW || type == WeaponType.GUN;
        int[] m = masterySkill(c, weaponId);
        return new Attacker(dex ? c.getTotalDex() : c.getTotalStr(), dex ? c.getTotalStr() : c.getTotalDex(), type.getMaxDamageMultiplier(),
                c.getTotalWatk(), m[0], accuracy(c, m[1]), c.getLevel(), weaponId, speed, mesoPerMp, mesoPerHp);
    }

    /**
     * Weapon multiplier per swing, v84 client (PDamage 0x7b2a06, jump table 0x7b52a6, run in Unicorn per weapon type and action): 1H axe / BW / wand / staff
     * 4.4 swing, 3.2 stab; 2H axe / BW 4.8 / 3.4; spear 3.0 / 5.0; polearm 5.0 / 3.0; swords 4.0 and 4.6 either way. Action codes 5..15 swing, 16.. stab.
     */
    static double mult(int weaponId, int action, double dflt) {
        boolean swing = action >= 5 && action <= 15;
        return switch (weaponId / 10000) {
            case 131, 132, 137, 138 -> swing ? 4.4 : 3.2;
            case 141, 142 -> swing ? 4.8 : 3.4;
            case 143 -> swing ? 3.0 : 5.0;
            case 144 -> swing ? 5.0 : 3.0;
            default -> dflt;
        };
    }

    static final int ROLL = 10_000_000;

    /**
     * One line that hit, v84 client PDamage 0x7b2a06 (closed form equal to the real function on 400 random inputs, 0 mismatches): stat roll
     * U(main x f, main) x mult + sec, f = (step x 5 + 10) x 0.009, x attack / 100; x (100 - gap) / 100 for a mob above his level; minus a separate
     * roll U(0.5, 0.6) x PDD (PDD capped 1999); then x skill % (when above 0); clamped 1..199999. rs and rp are the client's rnd % 10^7.
     */
    static int damage(Attacker a, double mult, int gap, int pdd, int pct, int rs, int rp) {
        double lo = a.main() * ((a.step() * 5 + 10) * 0.009);
        double hi = a.main();
        if (lo > hi) {
            double t = lo;
            lo = hi;
            hi = t;
        }
        double u = lo == hi ? lo : lo + (hi - lo) * rs * 1e-7;
        double d = (u * mult + a.sec()) * a.watk() * 0.01;
        if (gap > 0) {
            d = (100.0 - gap) * d * 0.01;
        }
        double p = Math.min(1999, Math.max(0, pdd));
        double r0 = p * 0.5;
        double r1 = p * 0.6;
        d -= r0 == r1 ? r0 : r0 + (r1 - r0) * rp * 1e-7;
        if (pct > 0) {
            d = pct * 0.01 * d;
        }
        return (int) Math.min(199999, Math.max(1, d));
    }

    /** One way to swing: expected damage, its time, its cost in mesos, and the relative std dev of its damage roll. */
    record Cand(double damage, double ms, double mesos, double noise) {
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
        return new Cand(dmg, Math.max(1, mv.totalMs()), mpCon * a.mesoPerMp() + hpCon * a.mesoPerHp(), noise);
    }

    /**
     * Index of the pick: the highest damage per second; options within the damage roll's relative std dev of it tie, and the cheapest
     * in mesos wins. With chance `human` he takes another option instead. -1 when no option does damage.
     */
    static int pick(List<Cand> c, double human, Random rnd) {
        int best = -1;
        for (int i = 0; i < c.size(); i++) {
            if (c.get(i).damage() > 0 && (best < 0 || c.get(i).dps() > c.get(best).dps())) {
                best = i;
            }
        }
        if (best < 0) {
            return -1;
        }
        double floor = c.get(best).dps() * (1 - c.get(best).noise());
        int pick = best;
        for (int i = 0; i < c.size(); i++) {
            Cand o = c.get(i);
            if (o.damage() > 0 && o.dps() >= floor && (o.mesos() < c.get(pick).mesos() || o.mesos() == c.get(pick).mesos() && o.dps() > c.get(pick).dps())) {
                pick = i;
            }
        }
        List<Integer> others = new ArrayList<>();
        for (int i = 0; i < c.size(); i++) {
            if (i != pick && c.get(i).damage() > 0) {
                others.add(i);
            }
        }
        return !others.isEmpty() && rnd.nextDouble() < human ? others.get(rnd.nextInt(others.size())) : pick;
    }

    /** Lowest stat roll as a share of the top one: f = (Skill.wz "mastery" step x 5 + 10) x 0.009, v84 client PDamage 0x7b2a2b..0x7b2b72 (10% base, 5% per step, x 0.9). */
    static double mastery(int step) {
        return (step * 5 + 10) * 0.009;
    }

    /** Lowest hit for a given top hit before defense: (main x f x mult + sec) / (main x mult + sec). */
    static int minDamage(int max, double mult, int main, int sec, double mastery) {
        return (int) (max * (mastery * mult * main + sec) / (mult * main + sec));
    }

    /** Weapon-mastery skills (warrior line) by weapon item class; other classes join when they are built. */
    private static int[] masterySkills(int weaponId) {
        return switch (weaponId / 10000) {
            case 130, 140 -> new int[]{Fighter.SWORD_MASTERY, Page.SWORD_MASTERY};
            case 131, 141 -> new int[]{Fighter.AXE_MASTERY};
            case 132, 142 -> new int[]{Page.BW_MASTERY};
            case 143 -> new int[]{Spearman.SPEAR_MASTERY};
            case 144 -> new int[]{Spearman.POLEARM_MASTERY};
            default -> new int[0];
        };
    }

    /** {mastery step, accuracy} of the learned mastery skill for this weapon (Skill.wz level mastery / x), {0, 0} when none. */
    static int[] masterySkill(Character c, int weaponId) {
        for (int id : masterySkills(weaponId)) {
            int lv = c.getSkillLevel(id);
            Data job = lv <= 0 ? null : DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
            Data node = job == null ? null : job.getChildByPath("skill/" + id + "/level/" + lv);
            if (node != null) {
                return new int[]{DataTool.getIntConvert("mastery", node, 0), DataTool.getIntConvert("x", node, 0)};
            }
        }
        return new int[2];
    }

    /** Reach box in front of `pos` from a left-facing lt/rb, widened to include the body so adjacent mobs count. */
    static Rectangle box(Point pos, boolean left, Point lt, Point rb) {
        Rectangle r = left ? new Rectangle(pos.x + lt.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y)
                : new Rectangle(pos.x - rb.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y);
        r.add(pos);
        r.grow(10, 10);
        return r;
    }

    /** Accuracy = class base (baseAccuracy) + worn acc + ACC buff + mastery skill acc. */
    static int accuracy(Character c, int masteryAcc) {
        int acc = baseAccuracy(c.getJob().getId(), c.getTotalDex(), c.getTotalLuk()) + masteryAcc;
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            acc += ((Equip) it).getAcc();
        }
        Integer buff = c.getBuffedValue(BuffStat.ACC);
        return buff == null ? acc : acc + buff;
    }

    static int[] mob(int mobId) {
        return MOBS.computeIfAbsent(mobId, id -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(id + ".img", '0', 11));
            return d == null ? new int[2] : new int[]{DataTool.getIntConvert("info/eva", d, 0), DataTool.getIntConvert("info/invincible", d, 0)};
        });
    }

    /** Speed and the first afterimage swing box (barehanded default when unknown). */
    static int[] weapon(int itemId) {
        return WEAPONS.computeIfAbsent(itemId, id -> {
            int[] out = {6, -60, -40, -10, 0};
            DataProvider wz = DataProviderFactory.getDataProvider(WZFiles.CHARACTER);
            Data w = id == 0 ? null : wz.getData("Weapon/" + String.format("%08d.img", id));
            if (w == null) {
                return out;
            }
            out[0] = DataTool.getIntConvert("info/attackSpeed", w, 6);
            Data after = wz.getData("Afterimage/" + DataTool.getString("info/afterImage", w, "") + ".img");
            Data swings = after == null ? null : after.getChildByPath("0");
            if (swings != null) {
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
