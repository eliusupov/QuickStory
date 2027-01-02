package server.bot.move;

import client.Character;
import client.Skill;
import client.SkillFactory;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import server.bot.BotPackets;
import server.bot.shop.BotPotion;
import server.StatEffect;

import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Movement skills as the v84 client uses them. Teleport (CUserLocal 0x995c92) and Flash Jump (0x9ab9d2) send SPECIAL_MOVE (0x5b: tick, skill id,
 * level, a short; no position, they are not in 0x9ad4e4's list) and a movement fragment: type 4 at the landing, type 6 with the velocity before the
 * impulse. Rush (1121006 / 1221007 / 1321003) is a close-range attack with a type 9 fragment: open, it needs BotMelee.
 */
public final class BotSkillMove {
    static final int[] TELEPORT = {2101002, 2201002, 2301001, 12101003, 22101001};
    static final int FLASH_JUMP = 4111006;
    static final int TELEPORT_MIN_LEG = 400; // bot-playstyles.md travel_skill_min_leg_px, first profile
    static final int FLASH_MIN_LEG = 250;
    private static final int GROUND_TOL = 80; // the client's Teleport looks 0x50 px above and below for the floor
    private static final long REFUSED_MS = 5000; // a refused cast (map limit, cooldown) is not retried every tick: the server reads that as SpecialMove spam
    private static final Map<Integer, Long> refusedAt = new ConcurrentHashMap<>();
    static final long TELEPORT_GAP_MS = 600; // v84 0x9863f5: the next Teleport is refused until 600 ms after the last one landed
    private static final Map<Integer, Long> teleportAt = new ConcurrentHashMap<>();

    private BotSkillMove() {
    }

    /** SPECIAL_MOVE body for a skill without a position. The trailing short's value is unconfirmed (0x9ad31a computes it). */
    static OutPacket cast(int skill, int level) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0);
        o.writeInt(skill);
        o.writeByte(level);
        o.writeShort(0);
        return o;
    }

    /** Skill.wz: range 130 up to level 10, then +2 a level (150 at 20). */
    static int teleportRange(int level) {
        return 130 + 2 * Math.max(0, level - 10);
    }

    private static final Map<Long, Integer> RANGE = new ConcurrentHashMap<>();

    /** Skill.wz `range` of the level; Evan's runs 131..150, the other Teleports 130 up to level 10, then +2 a level. */
    static int teleportRange(int skillId, int level) {
        return server.bot.BotCache.get(RANGE, skillId * 100L + level, k -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", skillId / 10000));
            Data node = job == null ? null : job.getChildByPath("skill/" + skillId + "/level/" + level);
            return node == null ? teleportRange(level) : DataTool.getIntConvert("range", node, teleportRange(level));
        });
    }

    /** Flash Jump's impulse in px/s (v84 0x9abb9c: 350 + 40 * (level / 4) sideways, 250 + 20 * (level / 4) up). */
    static int[] flashImpulse(int level, boolean right) {
        int q = level / 4;
        return new int[]{(right ? 1 : -1) * (350 + 40 * q), -(250 + 20 * q)};
    }

    /** Where a Teleport hop from `from` toward `goal` lands: a full range hop sideways onto a floor, null when the leg is short or no floor is there. */
    static Point hop(BotNav nav, Point from, Point goal, int range, int minLeg) {
        int dx = goal.x - from.x;
        return nav == null || Math.abs(dx) < minLeg ? null : teleportSideTo(nav, from, Integer.signum(dx), range);
    }

    static final int[] HASTE = {4101004, 4201003, 14101003}; // Assassin, Bandit, Night Walker: Skill.wz 410 / 420 / 1410, a speed + jump buff

    public static boolean hasHaste(Character chr) {
        return learned(chr, HASTE) != null;
    }

    /** Haste before a walk of `leg` px or more (the Teleport's minimum leg) when he has it and it is off. True when he cast it. */
    static boolean tryHaste(Character chr, int castMp, int leg) {
        Skill sk = leg < TELEPORT_MIN_LEG ? null : learned(chr, HASTE);
        if (sk == null || chr.hasBuffFromSourceid(sk.getId())) {
            return false;
        }
        int lv = chr.getSkillLevel(sk);
        return pays(chr, sk.getEffect(lv), castMp) && send(chr, sk, lv);
    }

    /** On the floor, walking to the takeoff of `plan`: Haste first, then hops of Teleport. True when he cast. */
    static boolean alongWalk(Character chr, BotBody body, BotNav nav, BotNav.Edge plan, int castMp) {
        int leg = Math.abs(plan.x() - body.phys.xi());
        return body.phys.onGround() && (tryHaste(chr, castMp, leg) || tryTeleportUpDown(chr, body, nav, plan, castMp)
                || tryTeleport(chr, body, nav, new Point(plan.x(), body.phys.yi()), castMp));
    }

    static boolean hasFlashJump(Character chr) {
        return learned(chr, FLASH_JUMP) != null && (chr.getMap() == null || !chr.getMap().isTown());
    }

    private static Skill learned(Character chr, int... ids) {
        for (int id : ids) {
            Skill sk = SkillFactory.getSkill(id);
            if (sk != null && chr.getSkillLevel(sk) > 0) {
                return sk;
            }
        }
        return null;
    }

    private static boolean pays(Character chr, StatEffect e, int castMp) {
        return chr.getMp() - e.getMpCon() >= BotPotion.mpLine(castMp, chr.getCurrentMaxMp());
    }

    /** Casts through the real handler; true when MP was spent. */
    private static boolean send(Character chr, Skill sk, int lv) {
        long now = server.bot.BotClock.now();
        if (chr.getMap() != null && chr.getMap().isTown() || now - refusedAt.getOrDefault(chr.getId(), 0L) < REFUSED_MS || !server.bot.BotCast.ready(chr, now)) { // owner: no Teleport, Flash Jump or Haste in towns and the Free Market, so a player can catch him
            return false;
        }
        int mp = chr.getMp();
        server.bot.BotCast.send(chr, cast(sk.getId(), lv), now);
        if (chr.getMp() < mp) {
            return true;
        }
        refusedAt.put(chr.getId(), now);
        return false;
    }

    /** One Teleport hop toward `goal` from the ground. True when he hopped. */
    static boolean tryTeleport(Character chr, BotBody body, BotNav nav, Point goal, int castMp) {
        Skill sk = teleportReady(chr, body);
        if (sk == null) {
            return false;
        }
        int lv = chr.getSkillLevel(sk);
        return land(chr, body, sk, lv, hop(nav, new Point(body.phys.xi(), body.phys.yi()), goal, teleportRange(sk.getId(), lv), TELEPORT_MIN_LEG), castMp);
    }

    /** Teleport with up or down held (v84 0x9960a8): straight up onto the first floor under the point `range` px above, or down onto the lowest floor within `range`, else the next one within twice that. Only onto the platform `plan` leads to. */
    static boolean tryTeleportUpDown(Character chr, BotBody body, BotNav nav, BotNav.Edge plan, int castMp) {
        Skill sk = nav == null || plan.kind() == BotNav.Kind.PORTAL ? null : teleportReady(chr, body);
        BotNav.Plat dest = sk == null ? null : nav.plats.get(plan.to());
        if (dest == null) {
            return false;
        }
        int lv = chr.getSkillLevel(sk), range = teleportRange(sk.getId(), lv), x = body.phys.xi(), y = body.phys.yi();
        Point to = updown(nav, x, y, dest, range);
        return to != null && nav.platformAt(to) == plan.to() && land(chr, body, sk, lv, to, castMp);
    }

    /** Teleport straight up (up held) onto platform `dest` above him when it is in range; true when he hopped. */
    public static boolean teleportUp(Character chr, BotBody body, BotNav nav, int dest, int castMp) {
        Skill sk = nav == null ? null : teleportReady(chr, body);
        BotNav.Plat d = sk == null ? null : nav.plats.get(dest);
        if (d == null) {
            return false;
        }
        int lv = chr.getSkillLevel(sk);
        Point to = updown(nav, body.phys.xi(), body.phys.yi(), d, teleportRange(sk.getId(), lv));
        return to != null && nav.platformAt(to) == dest && land(chr, body, sk, lv, to, castMp);
    }

    /** Teleport sideways over a gap onto `dest`. */
    public static boolean teleportSide(Character chr, BotBody body, BotNav nav, int dir, int dest, int castMp) {
        Skill sk = teleportReady(chr, body);
        if (sk == null) {
            return false;
        }
        int lv = chr.getSkillLevel(sk);
        Point to = teleportSideTo(nav, new Point(body.phys.xi(), body.phys.yi()), dir, teleportRange(sk.getId(), lv));
        return to != null && nav.platformAt(to) == dest && land(chr, body, sk, lv, to, castMp);
    }

    /** Where Teleport toward `dir` from this floor point lands: the floor nearest his height within 80 px, the lower of two as near (v84 0x996043); null when none is there. */
    public static Point teleportSideTo(BotNav nav, Point from, int dir, int range) {
        int x = from.x + dir * range;
        Point best = null;
        for (Point p : floors(nav, x, from.y - GROUND_TOL + 1, from.y + GROUND_TOL - 1)) {
            if (best == null || Math.abs(p.y - from.y) <= Math.abs(best.y - from.y)) {
                best = p;
            }
        }
        return best;
    }

    /** The floors at x from height y1 down to y2, top first. */
    private static List<Point> floors(BotNav nav, int x, int y1, int y2) {
        List<Point> out = new ArrayList<>(2);
        int y = y1;
        for (Point p = nav.floorBelow(x, y); p != null && y <= y2 && p.y <= y2; p = nav.floorBelow(x, y)) {
            out.add(p);
            y = Math.max(y, p.y) + 1; // on a slope the lookup may give the same floor again
        }
        return out;
    }

    /** His Teleport's reach in px, 0 without it. */
    public static int teleportRange(Character chr) {
        Skill sk = learned(chr, TELEPORT);
        return sk == null ? 0 : teleportRange(sk.getId(), chr.getSkillLevel(sk));
    }

    /** Where Teleport up from (x, y) lands on `dest` with this reach, or null. */
    public static Point teleportUpTo(BotNav nav, int x, int y, BotNav.Plat dest, int range) {
        Point to = dest.y() < y ? updown(nav, x, y, dest, range) : null;
        return to != null && nav.platformAt(to) == dest.id() ? to : null;
    }

    static Point updown(BotNav nav, int x, int y, BotNav.Plat dest, int range) {
        if (x < dest.x1() || x > dest.x2() || dest.y() == y) {
            return null;
        }
        if (dest.y() < y) {
            Point to = nav.floorBelow(x, y - range);
            return to == null || to.y >= y ? null : to;
        }
        List<Point> in = floors(nav, x, y + 2, y + range);
        Point to = in.isEmpty() ? nav.floorBelow(x, y + range) : in.get(in.size() - 1);
        return to == null || to.y >= y + 2 * range ? null : to;
    }

    /** Only from a floor: in the air or on a rope the client refuses the cast (v84 0x995db8, no foothold under him). */
    private static Skill teleportReady(Character chr, BotBody body) {
        Skill sk = learned(chr, TELEPORT);
        return sk == null || body.busy() || cooling(chr) ? null : sk;
    }

    private static boolean cooling(Character chr) {
        long since = server.bot.BotClock.now() - teleportAt.getOrDefault(chr.getId(), Long.MIN_VALUE / 2);
        return since >= 0 && since < TELEPORT_GAP_MS; // a clock that went back is another sim
    }

    private static boolean land(Character chr, BotBody body, Skill sk, int lv, Point to, int castMp) {
        if (to == null || !pays(chr, sk.getEffect(lv), castMp) || !send(chr, sk, lv)) {
            return false;
        }
        body.hop(to.x, to.y - 1); // recorded: the landing fragment is 1 px over the floor
        teleportAt.put(chr.getId(), server.bot.BotClock.now());
        return true;
    }

    /** Flash Jump in mid-air, facing the way of a long horizontal leg to `goal`. True when he flashed. */
    static boolean tryFlashJump(Character chr, BotBody body, Point goal, int castMp) {
        Skill sk = learned(chr, FLASH_JUMP);
        int dx = goal.x - body.phys.xi();
        if (sk == null || body.phys.onGround() || body.phys.climbing() || Math.abs(dx) < FLASH_MIN_LEG || (dx > 0) != body.phys.facingRight()) {
            return false;
        }
        int lv = chr.getSkillLevel(sk);
        if (!pays(chr, sk.getEffect(lv), castMp) || !send(chr, sk, lv)) {
            return false;
        }
        int[] v = flashImpulse(lv, dx > 0);
        body.flashJump(v[0], v[1]);
        return true;
    }
}
