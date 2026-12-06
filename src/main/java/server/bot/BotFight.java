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
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Numbers behind believable fighting: accuracy vs avoid, swing speed, reach, skill value. Mostly pure and unit-tested. */
final class BotFight {
    private static final Map<Integer, int[]> MOBS = new ConcurrentHashMap<>(); // {avoid, invincible}
    private static final Map<Integer, int[]> WEAPONS = new ConcurrentHashMap<>(); // {attackSpeed, lt.x, lt.y, rb.x, rb.y, action}
    /** The client's character-action table: an attack packet carries an index into it, and a weapon without that action's frames draws nothing. */
    private static final List<String> ACTIONS = List.of("walk1", "walk2", "stand1", "stand2", "alert", "swingO1", "swingO2", "swingO3", "swingOF",
            "swingT1", "swingT2", "swingT3", "swingTF", "swingP1", "swingP2", "swingPF", "stabO1", "stabO2", "stabOF", "stabT1", "stabT2", "stabTF",
            "swingD1", "swingD2", "stabD1", "swingDF", "shoot1", "shoot2", "shootF");

    private BotFight() {
    }

    /** The classic accuracy curve: a hit connects with this probability. */
    static double hitChance(int acc, int avoid, int levelGap) {
        if (avoid <= 0) {
            return 1;
        }
        return Math.max(0, Math.min(1, acc / ((1.84 + 0.07 * Math.max(0, levelGap)) * avoid) - 1));
    }

    /** Ms between swings: weapon attackSpeed (2 fastest .. 9 slowest), +-10%. ponytail: the client animation timing is not in data, this is an approximation. */
    static int interval(int speed, double rnd) {
        return (int) ((300 + 45 * speed) * (0.9 + 0.2 * rnd));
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

    /** Speed, the first afterimage swing box and that swing's action index (barehanded default when unknown). */
    static int[] weapon(int itemId) {
        return WEAPONS.computeIfAbsent(itemId, id -> {
            int[] out = {6, -60, -40, -10, 0, 5};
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
                        return new int[]{out[0], lt.x, lt.y, rb.x, rb.y, Math.max(5, ACTIONS.indexOf(swing.getName()))};
                    }
                }
            }
            return out;
        });
    }
}
