package server.bot.move;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.BotMaps;
import server.bot.physics.BotPhysics;
import server.maps.Foothold;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static server.bot.physics.BotPhysics.*;

/**
 * Stress test: random walk / jump / down-jump / knockback / rope / placement actions on real maps; the body must never end
 * below the lowest foothold under its x, outside the footholds' x range, or fall out of a map position that had ground below.
 */
@Tag("sim")
class BotFallThroughTest {
    private static final int[] MAPS = {100000000, 100010000, 100020000, 100040000, 101000000, 101010100, 101030100, 102000000, 102010000,
            102020000, 103000000, 103010000, 103000101, 104000000, 105040300, 105070001};
    private static final int RUNS = Integer.getInteger("bot.fall.runs", 150);
    private static final int ACTIONS = 25;
    private static final String[] NAMES = {"walk", "jump", "downjump", "knock-bool", "knock-vec", "rope", "place-air", "place-portal", "place-below"};

    private record Seg(int x1, int y1, int x2, int y2) {
        boolean covers(double x) {
            return Math.min(x1, x2) <= x && x <= Math.max(x1, x2);
        }

        double at(double x) {
            return x1 == x2 ? y1 : y1 + (double) (y2 - y1) * (x - x1) / (x2 - x1);
        }
    }

    /** The segments touching each 1 px column [x, x + 1] from x0, so check() reads a few, not the whole map. */
    private record Cols(int x0, Seg[][] at) {
        static Cols of(List<Seg> segs) {
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (Seg s : segs) {
                lo = Math.min(lo, Math.min(s.x1, s.x2));
                hi = Math.max(hi, Math.max(s.x1, s.x2));
            }
            List<List<Seg>> cols = new ArrayList<>();
            for (int x = lo - 1; x <= hi; x++) {
                cols.add(new ArrayList<>());
            }
            for (Seg s : segs) {
                for (int x = Math.min(s.x1, s.x2) - 1; x <= Math.max(s.x1, s.x2); x++) {
                    cols.get(x - lo + 1).add(s);
                }
            }
            return new Cols(lo - 1, cols.stream().map(c -> c.toArray(Seg[]::new)).toArray(Seg[][]::new));
        }

        Seg[] near(double x) {
            long i = (long) Math.floor(x) - x0;
            return i < 0 || i >= at.length ? new Seg[0] : at[(int) i];
        }
    }

    private static List<Seg> segs(List<Foothold> all) {
        List<Seg> out = new ArrayList<>();
        for (Foothold f : all) {
            if (f.getX1() != f.getX2()) {
                out.add(new Seg(f.getX1(), f.getY1(), f.getX2(), f.getY2()));
            }
        }
        return out;
    }

    private static List<int[]> portals(int id) {
        List<int[]> out = new ArrayList<>();
        Data img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img");
        Data p = img.getChildByPath("portal");
        if (p != null) {
            for (Data d : p) {
                out.add(new int[]{DataTool.getInt(d.getChildByPath("x")), DataTool.getInt(d.getChildByPath("y"))});
            }
        }
        return out;
    }

    /** Null when fine, else the violation kind. */
    private static String check(BotPhysics ph, Cols cols, int minX, int maxX, double prevY, boolean placed) {
        double x = ph.x(), y = ph.y();
        double low = Double.NEGATIVE_INFINITY;
        boolean covered = false;
        for (Seg s : cols.near(x)) {
            if (s.covers(x)) {
                covered = true;
                low = Math.max(low, s.at(x));
            }
        }
        if (x < minX - 1 || x > maxX + 1) {
            return "OUT_X";
        }
        if (covered && low >= prevY - 0.5 && y > low + 4) { // was above the lowest floor here, now under it
            return "BELOW_FLOOR";
        }
        if (placed && ph.fellOut()) {
            return "FELL_OUT_ON_PLACE";
        }
        if (!covered && ph.fellOut()) {
            return "HOLE";
        }
        return null;
    }

    @Test
    void neverFallsThroughTheMap() {
        Random rnd = new Random(12345);
        Map<String, Integer> counts = new TreeMap<>();
        List<String> samples = new ArrayList<>();
        int total = 0;
        for (int mapId : MAPS) {
            BotPhysics.Field field = BotPhysics.forMap(BotMaps.real(mapId));
            if (field == null) {
                continue;
            }
            List<Foothold> all = BotMaps.all(mapId);
            List<Seg> segs = segs(all);
            Cols cols = Cols.of(segs);
            List<int[]> ropes = BotMaps.ropes(mapId);
            List<int[]> portals = portals(mapId);
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
            for (Foothold f : all) {
                minX = Math.min(minX, Math.min(f.getX1(), f.getX2()));
                maxX = Math.max(maxX, Math.max(f.getX1(), f.getX2()));
            }
            for (int run = 0; run < RUNS; run++) {
                Seg start = segs.get(rnd.nextInt(segs.size()));
                int sx = start.x1 + rnd.nextInt(Math.abs(start.x2 - start.x1) + 1) * Integer.signum(start.x2 - start.x1);
                BotBody body = new BotBody(field, sx, (int) Math.round(start.at(sx)), 0);
                long now = 0;
                String last = "start";
                double[] prev = snap(body.phys);
                for (int a = 0; a < ACTIONS; a++) {
                    int kind = rnd.nextInt(NAMES.length);
                    last = NAMES[kind];
                    int keys = 0;
                    int ms = 100 + rnd.nextInt(1400);
                    int side = rnd.nextBoolean() ? LEFT : RIGHT;
                    switch (kind) {
                        case 0 -> keys = side;
                        case 1 -> keys = JUMP | (rnd.nextInt(3) == 0 ? 0 : side);
                        case 2 -> {
                            now = run(body, now, 80, DOWN);
                            keys = DOWN | JUMP;
                            ms = 60;
                        }
                        case 3 -> {
                            body.phys.knockback(rnd.nextBoolean() ? -270 : 270, -270);
                            keys = rnd.nextBoolean() ? side : 0;
                        }
                        case 4 -> {
                            double[][] v = {{270, -270}, {-270, -270}, {400, 0}, {-400, 0}, {0, -400}, {0, 400}, {282, 282}, {-282, 282}, {0, 270}};
                            double[] pick = v[rnd.nextInt(v.length)];
                            body.phys.knockback(pick[0], pick[1]);
                            keys = rnd.nextBoolean() ? side : 0;
                        }
                        case 5 -> {
                            if (!ropes.isEmpty()) {
                                int[] r = ropes.get(rnd.nextInt(ropes.size()));
                                body.teleport(r[0] + rnd.nextInt(7) - 3, r[1] + rnd.nextInt(Math.max(1, r[2] - r[1])));
                                keys = rnd.nextBoolean() ? UP : DOWN;
                                if (rnd.nextInt(3) == 0) {
                                    keys = JUMP | side;
                                }
                            }
                        }
                        case 6 -> {
                            Seg s = segs.get(rnd.nextInt(segs.size()));
                            int x = s.x1 + rnd.nextInt(Math.abs(s.x2 - s.x1) + 1) * Integer.signum(s.x2 - s.x1);
                            body.teleport(x, (int) s.at(x) - rnd.nextInt(300));
                        }
                        case 7 -> {
                            if (!portals.isEmpty()) {
                                int[] p = portals.get(rnd.nextInt(portals.size()));
                                body.teleport(p[0], p[1]);
                            }
                        }
                        default -> {
                            Seg s = segs.get(rnd.nextInt(segs.size()));
                            int x = s.x1 + rnd.nextInt(Math.abs(s.x2 - s.x1) + 1) * Integer.signum(s.x2 - s.x1);
                            body.teleport(x, (int) s.at(x) + rnd.nextInt(25)); // spawned a little under the floor
                        }
                    }
                    prev = snap(body.phys);
                    String bad = null;
                    for (long end = now + ms; now < end && bad == null; ) {
                        now += 8 + rnd.nextInt(43);
                        body.advance(now, keys);
                        bad = check(body.phys, cols, minX, maxX, prev[1], kind >= 6);
                        if (bad == null) {
                            prev = snap(body.phys);
                        }
                    }
                    total++;
                    if (bad != null) {
                        counts.merge(bad + " after " + last, 1, Integer::sum);
                        if (samples.size() < 400 && !bad.equals("HOLE") && !last.equals("place-below")) {
                            samples.add(mapId + " min/max " + minX + "/" + maxX + " " + bad + " after " + last + " keys=" + keys + " prev(x,y,vx,vy,fh,st)=" + java.util.Arrays.toString(prev)
                                    + " now=" + java.util.Arrays.toString(snap(body.phys)) + " segsAtX=" + segs.stream().filter(sg -> sg.covers(body.phys.x())).toList());
                        }
                        break;
                    }
                }
            }
        }
        System.out.println("[fall] actions=" + total + " violations=" + counts);
        samples.forEach(s -> System.out.println("[fall] " + s));
        long real = counts.entrySet().stream().filter(e -> !e.getKey().startsWith("HOLE")).mapToInt(Map.Entry::getValue).sum();
        assertTrue(real == 0, "fell through / out: " + counts);
    }

    @Test
    void everyPortalSpawnsStandingOnTheFloor() {
        List<String> bad = new ArrayList<>();
        for (int mapId : MAPS) {
            BotPhysics.Field field = BotPhysics.forMap(BotMaps.real(mapId));
            for (int[] p : portals(mapId)) {
                BotPhysics ph = new BotPhysics(field);
                ph.place(p[0], p[1]);
                for (int t = 0; t < 1500; t += TICK_MS) {
                    ph.step(TICK_MS, 0);
                }
                if (ph.fellOut()) {
                    bad.add(mapId + " portal " + p[0] + "," + p[1]);
                }
            }
        }
        assertTrue(bad.isEmpty(), "spawn falls out of the map at " + bad);
    }

    private static long run(BotBody b, long now, int ms, int keys) {
        for (int t = 0; t < ms; t += 16) {
            now += 16;
            b.advance(now, keys);
        }
        return now;
    }

    private static double[] snap(BotPhysics p) {
        return new double[]{p.x(), p.y(), p.hspeedPxPerSec(), p.vspeedPxPerSec(), p.foothold(), p.state()};
    }
}
