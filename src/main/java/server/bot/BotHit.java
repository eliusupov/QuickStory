package server.bot;

import provider.Data;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.life.Monster;
import tools.StringUtil;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * When the client reports a mob hit on the bot, ported from HeavenClient (github.com/ryantpayton/HeavenClient, AGPL-3.0):
 * Gameplay/Stage.cpp (touch check), MapMobs.cpp find_colliding (player box), Mob.cpp is_in_range / create_touch_attack,
 * Player.cpp damage (knockback side). Damage taken uses BotFight.afterDefense. Mob boxes come from Mob.wz stand/move frame
 * lt/rb (mirrored by facing), attack ranges from Mob.wz attackN/info/range (lt/rb, or sp + r).
 */
final class BotHit {
    /** The client's player box: x is the point itself, 50 px tall above the feet. */
    static final int BODY_HEIGHT = 50;

    /** attack is the 0-based damagefrom index (-1 = body touch); direction is the packet byte (0 = mob on the right of the bot). */
    record Hit(int attack, int min, int max, boolean magic, int direction) {
        /** Defense lowers the top hit by def*0.5 and the lowest by def*0.6 (physical and magic alike), never below 1. */
        int damage(int def, Random rnd) {
            double lo = BotFight.afterDefense(min, 0, def, 0.6);
            double hi = Math.max(lo, BotFight.afterDefense(max, 0, def, 0.5));
            return (int) (lo + (hi - lo) * rnd.nextDouble());
        }
    }

    private record Atk(Rectangle range, int pad, boolean magic, int after) {
    }

    private record Info(boolean noFlip, boolean body, int acc, Rectangle bounds, List<Atk> attacks) {
    }

    private static final Map<Integer, Info> CACHE = new ConcurrentHashMap<>();

    private BotHit() {
    }

    /** Body touch: the hit the client would send, or null. */
    static Hit touching(Monster m, int botX, int botY) {
        return m.isAlive() ? touching(m.getId(), m.getPosition(), m.isFacingLeft(), m.getPADamage(), botX, botY) : null;
    }

    static Hit touching(int mobId, Point mob, boolean left, int pa, int botX, int botY) {
        Info i = info(mobId);
        if (!i.body || pa <= 0 || !overlaps(box(i, mob, left, i.bounds), botX, botY)) {
            return null;
        }
        return new Hit(-1, minAtk(pa), pa, false, dir(mob, botX));
    }

    /** The mob's attack (0-based index) is going off: the hit if the bot is inside its range, or null. */
    static Hit attacking(Monster m, int attack, int botX, int botY) {
        if (!m.isAlive()) {
            return null;
        }
        boolean magic = attack >= 0 && attack < info(m.getId()).attacks.size() && info(m.getId()).attacks.get(attack).magic;
        return attacking(m.getId(), m.getPosition(), m.isFacingLeft(), magic ? m.getStats().getMADamage() : m.getPADamage(), attack, botX, botY);
    }

    /** pa is the mob's own attack value, used when the attack node carries no PADamage. */
    static Hit attacking(int mobId, Point mob, boolean left, int pa, int attack, int botX, int botY) {
        Info i = info(mobId);
        if (attack < 0 || attack >= i.attacks.size()) {
            return null;
        }
        Atk a = i.attacks.get(attack);
        int dmg = a.pad > 0 ? a.pad : pa;
        if (dmg <= 0 || !overlaps(box(i, mob, left, a.range), botX, botY)) {
            return null;
        }
        return new Hit(attack, minAtk(dmg), dmg, a.magic, dir(mob, botX));
    }

    /** Mob hit range is 85%..100% of its PAD/MAD (ayumilove.net/maplestory-formula, "Monster damage"; Big Bang page, ponytail: pre-BB range unsourced). */
    private static int minAtk(int atk) {
        return (int) (atk * 0.85);
    }

    /** ms from the controller's attack report until the hit frame (Mob.wz attackN/info/attackAfter). */
    static int delay(Monster m, int attack) {
        List<Atk> a = info(m.getId()).attacks;
        return attack >= 0 && attack < a.size() ? a.get(attack).after : 0;
    }

    /** Mob.wz info/acc. */
    static int acc(int mobId) {
        return info(mobId).acc;
    }

    /** Chance the mob's hit lands: BotFight's curve mirrored, mob acc vs bot avoid, levelGap = bot level - mob level. ponytail: mirror unsourced. */
    static double hitChance(int acc, double avoid, int levelGap) {
        return BotFight.hitChance(acc, avoid, levelGap);
    }

    /** The client's dodge roll: a miss lands as 0 damage. */
    static boolean dodged(int mobId, double avoid, int levelGap, Random rnd) {
        return rnd.nextDouble() >= hitChance(acc(mobId), avoid, levelGap);
    }

    private static int dir(Point mob, int botX) {
        return mob.x > botX ? 0 : 1;
    }

    /** Mob.wz art faces left; facing right mirrors x around the mob. */
    private static Rectangle box(Info i, Point p, boolean left, Rectangle r) {
        boolean mirror = !left && !i.noFlip;
        return new Rectangle(mirror ? p.x - (r.x + r.width) : p.x + r.x, p.y + r.y, r.width, r.height);
    }

    /** Inclusive on both edges, like the client's Range.overlaps. */
    private static boolean overlaps(Rectangle r, int x, int y) {
        return x >= r.x && x <= r.x + r.width && y >= r.y && y - BODY_HEIGHT <= r.y + r.height;
    }

    private static Info info(int mobId) {
        return CACHE.computeIfAbsent(mobId, id -> {
            DataProvider wz = DataProviderFactory.getDataProvider(WZFiles.MOB);
            Data d = wz.getData(StringUtil.getLeftPaddedStr(id + ".img", '0', 11));
            if (d == null) {
                return new Info(false, false, 0, new Rectangle(), List.of());
            }
            boolean body = DataTool.getIntConvert("info/bodyAttack", d, 0) == 1;
            boolean noFlip = DataTool.getIntConvert("info/noFlip", d, 0) == 1;
            String link = DataTool.getString("info/link", d, "");
            Data src = link.isEmpty() ? null : wz.getData(StringUtil.getLeftPaddedStr(link + ".img", '0', 11));
            src = src == null ? d : src;
            Rectangle bounds = null;
            for (String stance : new String[]{"stand", "move", "fly"}) {
                Rectangle f = frame(src.getChildByPath(stance + "/0"));
                if (f != null) {
                    bounds = bounds == null ? f : bounds.union(f);
                }
            }
            List<Atk> attacks = new ArrayList<>();
            for (int n = 1; src.getChildByPath("attack" + n + "/info") != null; n++) {
                Data a = src.getChildByPath("attack" + n + "/info");
                attacks.add(new Atk(range(a.getChildByPath("range")), DataTool.getIntConvert("PADamage", a, 0),
                        DataTool.getIntConvert("magic", a, 0) == 1, DataTool.getIntConvert("attackAfter", a, 0)));
            }
            return new Info(noFlip, body, DataTool.getIntConvert("info/acc", d, 0), bounds == null ? new Rectangle() : bounds, attacks);
        });
    }

    private static Rectangle frame(Data f) {
        if (f == null || f.getChildByPath("lt") == null) {
            return null;
        }
        Point lt = (Point) f.getChildByPath("lt").getData();
        Point rb = (Point) f.getChildByPath("rb").getData();
        return new Rectangle(lt.x, lt.y, rb.x - lt.x, rb.y - lt.y);
    }

    private static Rectangle range(Data r) {
        if (r == null) {
            return new Rectangle();
        }
        Rectangle box = frame(r);
        if (box != null) {
            return box;
        }
        Data sp = r.getChildByPath("sp");
        if (sp == null) {
            return new Rectangle();
        }
        int rad = DataTool.getIntConvert("r", r, 0);
        Point p = (Point) sp.getData();
        return new Rectangle(p.x - rad, p.y - rad, 2 * rad, 2 * rad); // ponytail: circle as its bounding square
    }
}
