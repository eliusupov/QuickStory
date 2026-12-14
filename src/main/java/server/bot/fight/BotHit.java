package server.bot.fight;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * When the client reports a mob hit on the bot, ported from HeavenClient (github.com/ryantpayton/HeavenClient, AGPL-3.0):
 * Gameplay/Stage.cpp (touch check), MapMobs.cpp find_colliding (player box), Mob.cpp is_in_range / create_touch_attack,
 * Player.cpp damage (knockback side). Damage taken: see Hit.damage. Mob boxes come from Mob.wz stand/move frame
 * lt/rb (mirrored by facing), attack ranges from Mob.wz attackN/info/range (lt/rb, or sp + r).
 */
public final class BotHit {
    static final int MAX_DAMAGE = 199_999;

    /** The client's player box: x is the point itself, 50 px tall above the feet. */
    static final int BODY_HEIGHT = 50;

    /** The player side of the damage formula: level, job (g = job/100%10) and the stats the client reads. */
    public record Body(int level, int job, int str, int dex, int intel, int luk) {
    }

    /** attack is the 0-based damagefrom index (-1 = body touch); pad is the mob's PAD (MAD when magic); direction is the packet byte (1 = knocked left, i.e. the mob is on his right or faces left). */
    public record Hit(int attack, int pad, boolean magic, int direction) {
        /**
         * v84 client, bot-client-formulas.md A (CalcDamage mob_phys 0x7b79f6, magic 0x7b7db5). Physical: base = rand(0.8 P, 0.85 P) x P / 100, P = PAD capped 1999;
         * S = stat term (warrior (LUK+DEX)/4 + INT/9 + 2 STR/7, others LUK/4 + INT/9 + 2 DEX/7 + 0.4 STR), d = def - StandardPDD;
         * def >= table: sub = (L/1300 + S/900 + 0.28) d 0.7; below it: (L/550 + 0.00125 S + 0.28) d x (1.3 if L < mob level else 13/(13 + L - mob level)); both
         * plus (0.00125 S + 0.28) def, so below the table the term ADDS damage. Magic: rand(0.75 M, 0.8 M) M / 100 - (0.2 LUK + STR/7 + DEX/6 + mdef) x 0.3 (mage) or 0.25.
         * Clamped 1..199999. The client's percent cuts (mob multiplier, stance) are not applied here.
         */
        public int damage(int def, int standardPdd, int mobLevel, Body b, Random rnd) {
            double p = Math.min(1999, pad);
            double d = Math.min(1999, def);
            double roll = (magic ? 0.75 : 0.80) + 0.05 * rnd.nextDouble();
            double sub;
            if (magic) {
                sub = (b.luk * 0.2 + b.str / 7.0 + b.dex / 6.0 + d) * (b.job % 1000 / 100 == 2 ? 0.3 : 0.25);
            } else {
                int s = b.job % 1000 / 100 == 1 ? (int) ((b.luk + b.dex) * 0.25 + b.intel / 9.0 + b.str * 2 / 7.0)
                        : (int) (b.luk * 0.25 + b.intel / 9.0 + b.dex * 2 / 7.0 + b.str * 0.4);
                double k = s * 0.00125 + 0.28;
                double gap = d - standardPdd;
                double term;
                if (d >= standardPdd) {
                    term = (b.level / 1300.0 + s / 900.0 + 0.28) * gap * 0.7;
                } else {
                    double c = b.level / 550.0 + k;
                    term = b.level < mobLevel ? c * gap * 1.3 : c * gap * 13 / (13 + b.level - mobLevel);
                }
                sub = term + k * d;
            }
            return (int) Math.min(MAX_DAMAGE, Math.max(1, roll * p * p / 100 - sub));
        }
    }

    private record Atk(Rectangle range, int pad, boolean magic, int after, int type) {
    }

    private record Info(boolean noFlip, boolean body, int acc, Rectangle bounds, List<Atk> attacks, boolean moves, boolean flies) {
    }

    private static final server.bot.BotIntCache<Info> CACHE = new server.bot.BotIntCache<>();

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
        return new Hit(-1, pa, false, mob.x > botX ? 1 : 0);
    }

    /** The mob's body box (what touches him), or null when the mob has no body attack. */
    public static Rectangle body(Monster m) {
        Info i = info(m.getId());
        return i.body ? box(i, m.getPosition(), m.isFacingLeft(), i.bounds) : null;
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
        return new Hit(attack, dmg, a.magic, left ? 1 : 0);
    }

    static int attackCount(int mobId) {
        return info(mobId).attacks.size();
    }

    /** ms from the controller's attack report until the hit frame (Mob.wz attackN/info/attackAfter). */
    public static int delay(Monster m, int attack) {
        List<Atk> a = info(m.getId()).attacks;
        return attack >= 0 && attack < a.size() ? a.get(attack).after : 0;
    }

    /** Mob.wz attackN/info/type (3 and 4 are throttled by the client, bot-client-formulas.md H). */
    static int type(int mobId, int attack) {
        List<Atk> a = info(mobId).attacks;
        return attack >= 0 && attack < a.size() ? a.get(attack).type : 0;
    }

    /** Mob.wz info/acc. */
    public static int acc(int mobId) {
        return info(mobId).acc;
    }

    /**
     * Mob hit miss chance in percent, v84 client, see bot-client-formulas.md B: 100 x avoid / (4.5 x mobAcc) clamped 2..80 (thieves 5..95),
     * avoid lowered by half the level gap when the player is the lower level.
     */
    public static double missPercent(int acc, double avoid, int mobLevel, int playerLevel, int job) {
        boolean thief = job % 1000 / 100 == 4;
        double y = 100 * effectiveAvoid(avoid, mobLevel, playerLevel) / (4.5 * Math.max(1, Math.min(999, acc)));
        return Math.max(thief ? 5 : 2, Math.min(thief ? 95 : 80, y));
    }

    private static double effectiveAvoid(double avoid, int mobLevel, int playerLevel) {
        return Math.max(0, Math.min(999, avoid) - (playerLevel < mobLevel ? Math.floorDiv(mobLevel - playerLevel, 2) : 0));
    }

    /** The client's dodge roll: a miss lands as 0 damage. Magic (v84, B): roll U(0.1 A', A'), a miss when it exceeds the mob's acc. */
    static boolean dodged(int mobId, double avoid, int mobLevel, int playerLevel, int job, boolean magic, Random rnd) {
        int acc = acc(mobId);
        if (!magic) {
            return rnd.nextDouble() * 100 < missPercent(acc, avoid, mobLevel, playerLevel, job);
        }
        return effectiveAvoid(avoid, mobLevel, playerLevel) * (0.1 + 0.9 * rnd.nextDouble()) > Math.min(999, acc);
    }

    private static volatile Map<Integer, TreeMap<Integer, Integer>> standard;

    /** Base.wz StandardPDD.img, v84 client, see bot-client-formulas.md A: group job/100%10, then the entry at or below the level. Value = last defined key <= level, 0 before the first. */
    public static int standardPdd(int job, int level) {
        Map<Integer, TreeMap<Integer, Integer>> t = standard;
        if (t == null) {
            t = new HashMap<>();
            Data d = DataProviderFactory.getDataProvider(WZFiles.BASE).getData("StandardPDD.img");
            for (Data g : d.getChildren()) {
                TreeMap<Integer, Integer> m = new TreeMap<>();
                for (Data e : g.getChildren()) {
                    m.put(Integer.parseInt(e.getName()), DataTool.getIntConvert(e));
                }
                t.put(Integer.parseInt(g.getName()), m);
            }
            standard = t;
        }
        TreeMap<Integer, Integer> m = t.get(job / 100 % 10);
        Map.Entry<Integer, Integer> e = m == null ? null : m.floorEntry(Math.min(200, level));
        return e == null ? 0 : e.getValue();
    }

    /** The client's shot test on a mob: its feet column inside the box and the box over its body (stand / move / fly frame 0 lt / rb above the feet). */
    static boolean reaches(server.life.Monster m, Rectangle box) {
        return reaches(m, box, bounds(m.getId()));
    }

    /** It walks or flies: its own art, or its link's (the client draws a linked mob with the link's frames; the server's stats keep only its own). */
    public static boolean mobile(int mobId) {
        return info(mobId).moves();
    }

    public static boolean flying(int mobId) {
        return info(mobId).flies();
    }

    static Rectangle bounds(int mobId) {
        return info(mobId).bounds();
    }

    static boolean reaches(server.life.Monster m, Rectangle box, Rectangle b) {
        Point p = m.getPosition();
        return p.x >= box.x && p.x <= box.x + box.width && p.y + b.y <= box.y + box.height && p.y + b.y + b.height >= box.y;
    }

    /** How far above its feet the mob's body ends (stand / move / fly frame 0 rb): a hanging mob's body floats this high, 0 for one standing on the ground. */
    public static int liftPx(server.life.Monster m) {
        Rectangle b = info(m.getId()).bounds();
        return Math.max(0, -(b.y + b.height));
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
        return CACHE.get(mobId, id -> {
            DataProvider wz = DataProviderFactory.getDataProvider(WZFiles.MOB);
            Data d = wz.getData(StringUtil.getLeftPaddedStr(id + ".img", '0', 11));
            if (d == null) {
                return new Info(false, false, 0, new Rectangle(), List.of(), false, false);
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
                        DataTool.getIntConvert("magic", a, 0) == 1, DataTool.getIntConvert("attackAfter", a, 0), DataTool.getIntConvert("type", a, 0)));
            }
            return new Info(noFlip, body, DataTool.getIntConvert("info/acc", d, 0), bounds == null ? new Rectangle() : bounds, attacks,
                    src.getChildByPath("move") != null || src.getChildByPath("fly") != null, src.getChildByPath("fly") != null);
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
