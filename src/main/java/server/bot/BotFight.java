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


    /** Hit chance = acc / ((1.84 + 0.07 D) avoid) - 1, D = mob level - level (>= 0); ayumilovemaple.wordpress.com/2009/09/06/maplestory-formula-compilation */
    static double hitChance(int acc, double avoid, int levelGap) {
        if (avoid <= 0) {
            return 1;
        }
        return Math.max(0, Math.min(1, acc / ((1.84 + 0.07 * Math.max(0, levelGap)) * avoid) - 1));
    }

    /** Behavior, not a game formula: chance per decision that he picks another affordable attack instead of the best. */
    static final double HUMAN_CHANCE = 0.10;

    /** What he swings with: top / lowest hit, accuracy, level, weapon, swing speed, mesos per MP / HP point of his potions. */
    record Attacker(int max, int low, int acc, int level, int weaponId, int speed, double mesoPerMp, double mesoPerHp) {
    }

    static Attacker attacker(Character c, int weaponId, int speed, double mesoPerMp, double mesoPerHp) {
        WeaponType type = weaponId == 0 ? WeaponType.NOT_A_WEAPON : ItemInformationProvider.getInstance().getWeaponType(weaponId);
        int max = c.calculateMaxBaseDamage(c.getTotalWatk());
        int[] m = masterySkill(c, weaponId);
        return new Attacker(max, minDamage(max, type.getMaxDamageMultiplier(), c.getTotalStr(), c.getTotalDex(), mastery(m[0])),
                accuracy(c, m[1]), c.getLevel(), weaponId, speed, mesoPerMp, mesoPerHp);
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
        for (Monster m : mobs) {
            int gap = m.getLevel() - a.level();
            int pdd = m.getStats().getPDDamage();
            double lo = afterDefense(a.low() * pct / 100.0, gap, pdd, 0.6);
            double hi = Math.max(lo, afterDefense(a.max() * pct / 100.0, gap, pdd, 0.5));
            dmg += Math.min(hitChance(a.acc(), mob(m.getId())[0], gap) * (lo + hi) / 2 * lines, m.getHp());
            noise += (hi - lo) / (hi + lo) / Math.sqrt(3) / mobs.size(); // std dev of a uniform roll over its mean
        }
        int ms = BotTiming.move(skill, a.weaponId(), a.level(), a.speed(), false, 0).totalMs();
        return new Cand(dmg, Math.max(1, ms), mpCon * a.mesoPerMp() + hpCon * a.mesoPerHp(), noise);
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

    /** Mastery as a fraction: 10% base + 5% per Skill.wz "mastery" step (String.wz Sword Mastery: 15% at lv1 .. 60% at lv20). */
    static double mastery(int step) {
        return 0.1 + 0.05 * step;
    }

    /** Lowest hit for a given top hit: (main*mult*0.9*mastery + sec) / (main*mult + sec); same source as hitChance. */
    static int minDamage(int max, double mult, int main, int sec, double mastery) {
        return (int) (max * (0.9 * mastery * mult * main + sec) / (mult * main + sec));
    }

    /** Defense step, same source: top hit k = 0.5, lowest hit k = 0.6; D = attacker's level disadvantage (>= 0); never below 1. */
    static double afterDefense(double dmg, int levelGap, int def, double k) {
        return Math.max(1, dmg * (1 - 0.01 * Math.max(0, levelGap)) - def * k);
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

    /** Warrior accuracy = DEX*0.8 + LUK*0.5 + worn acc + ACC buff + mastery skill acc; same source as hitChance. */
    static int accuracy(Character c, int masteryAcc) {
        int acc = (int) (c.getTotalDex() * 0.8 + c.getTotalLuk() * 0.5) + masteryAcc;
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
