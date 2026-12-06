package server.bot;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import provider.Data;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import tools.StringUtil;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.Map;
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


    /** The classic accuracy curve: a hit connects with this probability. */
    static double hitChance(int acc, int avoid, int levelGap) {
        if (avoid <= 0) {
            return 1;
        }
        return Math.max(0, Math.min(1, acc / ((1.84 + 0.07 * Math.max(0, levelGap)) * avoid) - 1));
    }

    /** Value of one use: damage% x lines x mobs hit, weighed down by MP cost. */
    static double score(int damagePct, int lines, int mobs, int mpCon) {
        return damagePct * lines * mobs / (1.0 + mpCon / 20.0);
    }

    /** Lowest hit for a given top hit, with the 10% base mastery. ponytail: the server does not read mastery skills. */
    static int minDamage(int max, double mult, int main, int sec) {
        return (int) (max * (0.09 * mult * main + sec) / (mult * main + sec));
    }

    /** Reach box in front of `pos` from a left-facing lt/rb, widened to include the body so adjacent mobs count. */
    static Rectangle box(Point pos, boolean left, Point lt, Point rb) {
        Rectangle r = left ? new Rectangle(pos.x + lt.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y)
                : new Rectangle(pos.x - rb.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y);
        r.add(pos);
        r.grow(10, 10);
        return r;
    }

    static int accuracy(Character c) {
        int acc = (int) (c.getTotalDex() * 0.8 + c.getTotalLuk() * 0.5);
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            acc += ((Equip) it).getAcc();
        }
        return acc;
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
