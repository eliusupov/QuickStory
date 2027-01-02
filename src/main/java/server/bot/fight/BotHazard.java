package server.bot.fight;

import server.bot.BotCache;
import server.bot.physics.BotPhysics;

import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the client damages a player with besides mobs: falling and Map.wz obstacles. Both are sent as TAKE_DAMAGE with
 * damagefrom -3. Fall: docs/work-plan/bot-client-formulas.md item 1; obstacles: v84 GetCollideObstacleRect 0x657f85, UpdateObstacleInfo 0x657ad9,
 * MakeObstacle 0x651fa7, CUserLocal::Update 0x98314f, SetDamaged 0x99634d.
 */
public final class BotHazard {
    static final int INVINCIBLE_MS = 1500;
    private static final int KNOCK = 270, TRAP_KNOCK = 400;
    // CVecCtrl body rect 0xb424f8 = (-22, -65, 22, 0) around the feet
    private static final int BODY_HALF_WIDTH = 22, BODY_HEIGHT = 65;
    private static final int CLIENT_TICK_MS = BotPhysics.TICK_MS;
    // client: S_NFREEFALLTICK = ftol(600000 / fallSpeed / 30), the same 600 px of terminal-speed fall; the engine tick is 30 ms too
    static final int FREE_FALL_TICKS = (int) (600000.0 / BotPhysics.FALL_PX_S / CLIENT_TICK_MS);
    private static final ConcurrentHashMap<Integer, Boolean> FALL_FREE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, List<Obstacle>> CACHE = new ConcurrentHashMap<>();

    private BotHazard() {
    }

    /** vx / vy in px/s for the physics knockback. */
    record Hit(int damage, int data, double vx, double vy) {
    }

    /** One animation frame: shown from `from` ms of the cycle until `to`, its box in map px (null when not armed). */
    record Frame(int from, int to, int[] box) {
    }

    record Obstacle(List<Frame> frames, int cycle, int damage, int forceHp, int skill, int level, int fx, int fy) {
        int[] box(long now) {
            long t = cycle <= 0 ? 0 : now % cycle;
            for (Frame f : frames) {
                if (t >= f.from() && t < f.to()) {
                    return f.box();
                }
            }
            return null;
        }
    }

    /** Fall damage when the landing followed more than the threshold of terminal-speed fall, else null. */
    static Hit fall(int terminalMs, boolean facingRight) {
        int ticks = terminalMs / CLIENT_TICK_MS;
        if (ticks <= FREE_FALL_TICKS) {
            return null;
        }
        return new Hit(Math.max(1, 36 - 336 / (ticks - 18)), 0, facingRight ? KNOCK : -KNOCK, -KNOCK);
    }

    /**
     * v84 GetCollideObstacleRect 0x657f85 + CUserLocal::Update 0x98314f: the last obstacle in the list whose box overlaps the player rect
     * (IntersectRect, strict) decides; it hurts only when its damage is above 0. px, py = the previous position (0x4b7be2), x, y = feet.
     */
    static Hit trap(List<Obstacle> obstacles, int x, int y, int px, int py, int hp, long now, Random rnd) {
        for (int i = obstacles.size() - 1; i >= 0; i--) {
            Obstacle o = obstacles.get(i);
            int[] b = o.box(now);
            if (b == null || x - BODY_HALF_WIDTH >= b[2] || x + BODY_HALF_WIDTH <= b[0] || y - BODY_HEIGHT >= b[3] || y <= b[1]) {
                continue;
            }
            int dmg = o.damage();
            if (dmg > 10) {
                dmg = dmg - dmg / 10 + rnd.nextInt(2 * (dmg / 10) + 1);
            }
            if (dmg <= 0) {
                return null;
            }
            int data = o.skill() != 0 && o.level() != 0 ? ((o.skill() & 0xff) << 8) | (o.level() & 0xff) : 0;
            if (o.forceHp() >= 0) {
                dmg = hp > o.forceHp() ? hp - o.forceHp() : hp;
            }
            if (o.fx() == 0 && o.fy() == 0) { // 0x983165: pushed along the last move, up unless falling
                return new Hit(dmg, data, Integer.signum(x - px) * KNOCK, y - py > 0 ? 0 : -KNOCK);
            }
            return new Hit(dmg, data, o.fx(), o.fy());
        }
        return null;
    }

    private static final int NEAR_PX = 8; // behaviour: how near a trap he dares
    private static final int GAP_MS = 700; // behaviour: a trap off at least this long at a stretch is one a player waits out
    private static final ConcurrentHashMap<Integer, List<Obstacle>> TIMED = new ConcurrentHashMap<>();

    /** The map has traps that go on and off slowly enough to wait for the gap. */
    public static boolean timed(int mapId) {
        return !gaps(mapId).isEmpty();
    }

    private static List<Obstacle> gaps(int mapId) {
        return TIMED.computeIfAbsent(mapId, id -> obstacles(id).stream().filter(o -> {
            int off = 0, best = 0;
            for (int turn = 0; turn < 2; turn++) { // the gap may run over the cycle's end
                for (Frame f : o.frames()) {
                    off = f.box() == null ? off + f.to() - f.from() : 0;
                    best = Math.max(best, off);
                }
            }
            return o.damage() > 0 && best >= GAP_MS && best < 2 * o.cycle();
        }).toList());
    }

    /** One of those traps hits, or nearly, feet at x, y at the time `at`; at < 0: at any time. */
    public static boolean trapped(int mapId, int x, int y, long at) {
        for (Obstacle o : gaps(mapId)) {
            for (Frame f : o.frames()) {
                int[] b = f.box();
                long t = at < 0 ? f.from() : at % o.cycle();
                if (b != null && t >= f.from() && t < f.to() && x - BODY_HALF_WIDTH - NEAR_PX < b[2] && x + BODY_HALF_WIDTH + NEAR_PX > b[0] && y - BODY_HEIGHT < b[3] && y + NEAR_PX > b[1]) {
                    return true;
                }
            }
        }
        return false;
    }

    /** UpdateObstacleInfo 0x657dd2: dir 0 = none; else the angle 90 - 30 * dir goes to cos / sin as RADIANS (no degree conversion in the client), x400, truncated; a flipped Obj negates x. */
    static int[] force(int dir, boolean flip) {
        if (dir == 0) {
            return new int[]{0, 0};
        }
        double a = 90 - 30 * dir;
        int fx = (int) (Math.cos(a) * TRAP_KNOCK);
        return new int[]{flip ? -fx : fx, (int) (Math.sin(a) * -TRAP_KNOCK)};
    }

    /** Map.wz info/damageCheckFree = 1: no fall damage on this map. */
    static boolean fallFree(int mapId) {
        return BotCache.get(FALL_FREE, mapId, id -> {
            try {
                return DataTool.getIntConvert("info/damageCheckFree", DataProviderFactory.getDataProvider(WZFiles.MAP).getData(mapName(id)), 0) == 1;
            } catch (Exception e) {
                return false;
            }
        });
    }

    /** The map's armed-obstacle list, read once; empty for the many maps without any. */
    static List<Obstacle> obstacles(int mapId) {
        return BotCache.get(CACHE, mapId, id -> {
            try {
                return load(id);
            } catch (Exception e) {
                return List.of();
            }
        });
    }

    static List<Obstacle> load(int mapId) {
        var wz = DataProviderFactory.getDataProvider(WZFiles.MAP);
        Data img = wz.getData(mapName(mapId));
        String link = DataTool.getString(img.getChildByPath("info/link"), "");
        if (!link.isEmpty()) {
            img = wz.getData(mapName(Integer.parseInt(link)));
        }
        List<Obstacle> out = new ArrayList<>();
        Map<String, Data> objImgs = new HashMap<>();
        for (Data layer : img) {
            Data objs = layer.getChildByPath("obj");
            if (objs == null) {
                continue;
            }
            for (Data o : objs) {
                Data src = objImgs.computeIfAbsent(DataTool.getString("oS", o, ""), oS -> wz.getData("Obj/" + oS + ".img"));
                Data node = src == null ? null : src.getChildByPath(DataTool.getString("l0", o, "") + "/" + DataTool.getString("l1", o, "") + "/" + DataTool.getString("l2", o, ""));
                if (node != null && DataTool.getIntConvert("obstacle", node, 0) > 0) {
                    obstacle(node, DataTool.getInt("x", o, 0), DataTool.getInt("y", o, 0), DataTool.getInt("f", o, 0) == 1, out);
                }
            }
        }
        return out;
    }

    private static void obstacle(Data node, int x, int y, boolean flip, List<Obstacle> out) {
        List<Frame> frames = new ArrayList<>();
        int t = 0;
        for (Data f : node) {
            if (!f.getName().matches("\\d+") || f.getChildByPath("origin") == null) {
                continue;
            }
            int end = t + DataTool.getIntConvert("delay", f, 100);
            int[] box = null;
            Data lt = f.getChildByPath("lt"), rb = f.getChildByPath("rb");
            if (DataTool.getIntConvert("moveType", f, 0) != 0) { // ponytail: the client moves this one's layer (moveW, moveH, moveP), its path is not decoded: left out, as it is not where it hangs
                return;
            }
            if (lt != null && rb != null && DataTool.getIntConvert("a0", f, 255) >= 126) {
                Point a = DataTool.getPoint(lt), b = DataTool.getPoint(rb);
                int x1 = flip ? x - b.x : x + a.x, x2 = flip ? x - a.x : x + b.x;
                if (x2 - x1 >= 5 && b.y - a.y >= 5) {
                    box = new int[]{x1, y + a.y, x2, y + b.y};
                }
            }
            frames.add(new Frame(t, end, box));
            t = end;
        }
        if (!frames.isEmpty()) {
            int[] f = force(DataTool.getIntConvert("dir", node, 0), flip);
            out.add(new Obstacle(frames, t, DataTool.getIntConvert("damage", node, 10), DataTool.getIntConvert("forceHP", node, -1),
                    DataTool.getIntConvert("disease", node, 0), DataTool.getIntConvert("level", node, 0), f[0], f[1]));
        }
    }

    /** TAKE_DAMAGE body for damagefrom -3: tick, from, element, damage, obstacle data (0 for a fall), stance. */
    static OutPacket packet(int tick, int damage, int data) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(tick);
        o.writeByte(-3);
        o.writeByte(0);
        o.writeInt(damage);
        o.writeShort(data);
        o.writeByte(0);
        return o;
    }

    private static String mapName(int id) {
        return "Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img";
    }
}
