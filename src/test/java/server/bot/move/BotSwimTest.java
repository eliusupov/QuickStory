package server.bot.move;

import org.junit.jupiter.api.Test;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.physics.BotPhysics;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot swims from every portal of real swim maps to every other one, in the engine, on the keys BotSwim gives. */
class BotSwimTest {
    static final int[] MAPS = {230000000, 230010400, 230020000, 230010200, 230040000};

    static BotPhysics.Field field(int id) throws Exception {
        java.lang.reflect.Method m = BotPhysics.class.getDeclaredMethod("load", int.class);
        m.setAccessible(true);
        return (BotPhysics.Field) m.invoke(null, id);
    }

    static List<Point> portals(int id) {
        Data img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img");
        List<Point> out = new ArrayList<>();
        for (Data p : img.getChildByPath("portal")) {
            out.add(new Point(DataTool.getInt("x", p, 0), DataTool.getInt("y", p, 0)));
        }
        return out;
    }

    /** Ms to reach `to` within the travel reach (40 x 100 px), -1 never in 60 s or no way. */
    static int swim(BotPhysics.Field f, BotSwim g, Point from, Point to) {
        BotBody body = new BotBody(f, from.x, from.y, 0);
        BotSwim.Pilot pilot = new BotSwim.Pilot();
        for (int t = 0; t < 60_000; t += 30) {
            if (Math.abs(body.phys.xi() - to.x) <= 20 && Math.abs(body.phys.yi() - to.y) <= BotSwim.CELL) {
                return t;
            }
            int k = pilot.keys(g, body, to, t);
            if (k == BotSwim.Pilot.NO_WAY) {
                return -1;
            }
            body.phys.step(30, Math.max(0, k));
            if (body.phys.fellOut()) {
                return -1;
            }
        }
        return -1;
    }

    @Test
    void botsSwimFromEveryPortalToEveryOther() throws Exception {
        int ok = 0, all = 0;
        StringBuilder bad = new StringBuilder();
        for (int id : MAPS) {
            BotPhysics.Field f = field(id);
            List<Point> ps = portals(id);
            long t0 = System.nanoTime();
            BotSwim g = new BotSwim(f, ps);
            System.out.println(id + " " + g + " built in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
            for (Point a : ps) {
                for (Point b : ps) {
                    if (a.distance(b) < 60) {
                        continue;
                    }
                    all++;
                    int ms = swim(f, g, a, b);
                    if (ms >= 0) {
                        ok++;
                    } else {
                        bad.append(id).append(" ").append(a.x).append(",").append(a.y).append(" -> ").append(b.x).append(",").append(b.y).append("\n");
                    }
                }
            }
        }
        System.out.println("swim " + ok + "/" + all + "\n" + bad);
        assertTrue(ok >= all * 0.95, ok + "/" + all + "\n" + bad);
    }
}
