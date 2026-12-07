package server.bot;

import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the client damages a player with besides mobs: falling and Map.wz obstacles. Both are sent as TAKE_DAMAGE with
 * damagefrom -3. Formulas: docs/work-plan/bot-client-formulas.md items 1 and 2 (v95 decompile, `CVecCtrlUser::OnAttachedObjectChanged`,
 * `CMapLoadable::GetCollideObstacleRect`, `CUserLocal::SetDamaged`).
 */
final class BotHazard {
    static final int INVINCIBLE_MS = 1500;
    private static final int KNOCK = 270, TRAP_KNOCK = 400;
    private static final int CLIENT_TICK_MS = 30;
    // client: S_NFREEFALLTICK = ftol(600000 / fallSpeed / 30), the same 600 px of terminal-speed fall; its tick is 30 ms, ours 8 ms (BotPhysics.TICK_MS)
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

    record Obstacle(List<Frame> frames, int cycle, int damage, int forceHp, int skill, int level, int dir) {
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

    /** The map's obstacles the player box (x, y = feet, 50 px tall) overlaps right now; the last one in the list wins, like the client. */
    static Hit trap(List<Obstacle> obstacles, int x, int y, int hp, long now, Random rnd) {
        for (int i = obstacles.size() - 1; i >= 0; i--) {
            Obstacle o = obstacles.get(i);
            int[] b = o.box(now);
            if (b == null || x < b[0] || x > b[2] || y < b[1] || y - BotHit.BODY_HEIGHT > b[3]) {
                continue;
            }
            int dmg = o.damage();
            if (dmg > 10) {
                dmg = dmg - dmg / 10 + rnd.nextInt(2 * (dmg / 10) + 1);
            }
            if (o.forceHp() >= 0) {
                dmg = hp > o.forceHp() ? hp - o.forceHp() : hp;
            }
            if (dmg <= 0) {
                continue;
            }
            int data = o.skill() != 0 && o.level() != 0 ? (o.skill() << 8) | o.level() : 0;
            // dir is a clock hour (Map.wz has 3, 6, 9, 12): angle = 90 - 30 * dir degrees; no dir: pushed away from the box centre
            double vx, vy;
            if (o.dir() >= 0) {
                double a = Math.toRadians(90 - 30 * o.dir());
                vx = Math.cos(a) * TRAP_KNOCK;
                vy = -Math.sin(a) * TRAP_KNOCK;
            } else {
                vx = x < (b[0] + b[2]) / 2 ? -KNOCK : x > (b[0] + b[2]) / 2 ? KNOCK : 0;
                vy = -KNOCK;
            }
            return new Hit(dmg, data, vx, vy);
        }
        return null;
    }

    /** Map.wz info/damageCheckFree = 1: no fall damage on this map. */
    static boolean fallFree(int mapId) {
        return FALL_FREE.computeIfAbsent(mapId, id -> {
            try {
                return DataTool.getIntConvert("info/damageCheckFree", DataProviderFactory.getDataProvider(WZFiles.MAP).getData(mapName(id)), 0) == 1;
            } catch (Exception e) {
                return false;
            }
        });
    }

    /** The map's armed-obstacle list, read once; empty for the many maps without any. */
    static List<Obstacle> obstacles(int mapId) {
        return CACHE.computeIfAbsent(mapId, id -> {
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
        for (Data layer : img) {
            Data objs = layer.getChildByPath("obj");
            if (objs == null) {
                continue;
            }
            for (Data o : objs) {
                Data src = wz.getData("Obj/" + DataTool.getString("oS", o, "") + ".img");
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
            out.add(new Obstacle(frames, t, DataTool.getIntConvert("damage", node, 0), DataTool.getIntConvert("forceHP", node, -1),
                    DataTool.getIntConvert("disease", node, 0), DataTool.getIntConvert("level", node, 0), DataTool.getIntConvert("dir", node, -1)));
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
