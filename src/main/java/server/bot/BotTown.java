package server.bot;

import provider.Data;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/** Town "look alive" decisions for a resident bot; the caller executes each Act (SIT = cancelChair(seat), STAND_UP = cancelChair(-1), EMOTE = emote(id)). */
final class BotTown {
    enum Kind {SEAT, NPC, PORTAL, SPAWN}

    enum Do {WALK, STAND, HOP, EMOTE, SIT, STAND_UP, AFK}

    record Spot(int x, int y, Kind kind, int seat) {
    }

    record Act(Do kind, Point to, int arg) {
    }

    // Behaviour constants, not game formulas:
    private static final int NEAR_PX = 8, NEAR_Y_PX = 60;
    private static final long STAND_MIN_MS = 20_000, STAND_MAX_MS = 90_000;
    private static final long AFK_MIN_MS = 120_000, AFK_MAX_MS = 600_000;
    private static final long EMOTE_GAP_MS = 60_000, WALK_GIVE_UP_MS = 180_000;
    private static final int HOP_ONE_IN = 25, EMOTE_ONE_IN = 40, AFK_ONE_IN = 600;
    private static final int FAVOURITES_MIN = 2, FAVOURITES_MAX = 3;

    private static final Map<Integer, List<Spot>> CACHE = new ConcurrentHashMap<>();

    private final List<Spot> favs;
    private int idx;
    private boolean walking = true, afk, sat;
    private long until, walkStart = -1, lastEmote = -EMOTE_GAP_MS;

    BotTown(List<Spot> favs) {
        this.favs = favs;
    }

    static List<Spot> spots(int mapId) {
        return CACHE.computeIfAbsent(mapId, BotTown::load);
    }

    static List<Spot> favourites(int charId, List<Spot> all) {
        Random r = new Random(charId);
        List<Spot> pool = new ArrayList<>(all);
        Collections.shuffle(pool, r);
        int n = FAVOURITES_MIN + r.nextInt(FAVOURITES_MAX - FAVOURITES_MIN + 1);
        return List.copyOf(pool.subList(0, Math.min(n, pool.size())));
    }

    Act tick(long now, Point pos, boolean seatTaken, Random r) {
        if (favs.isEmpty()) {
            return new Act(Do.STAND, null, 0);
        }
        Spot s = favs.get(idx);
        Point to = new Point(s.x(), s.y());
        if (afk) {
            return now < until ? new Act(Do.AFK, null, 0) : depart();
        }
        if (walking) {
            if (walkStart < 0) {
                walkStart = now;
            }
            if (near(pos, to)) {
                walking = false;
                until = now + range(r, STAND_MIN_MS, STAND_MAX_MS);
            } else if (now - walkStart > WALK_GIVE_UP_MS) {
                return depart();
            } else {
                return new Act(Do.WALK, to, 0);
            }
        }
        if (now >= until) {
            return depart();
        }
        if (s.kind() == Kind.SEAT && !sat && !seatTaken && near(pos, to)) {
            sat = true;
            return new Act(Do.SIT, null, s.seat());
        }
        if (r.nextInt(AFK_ONE_IN) == 0) {
            afk = true;
            until = now + range(r, AFK_MIN_MS, AFK_MAX_MS);
            return new Act(Do.AFK, null, 0);
        }
        if (now - lastEmote >= EMOTE_GAP_MS && r.nextInt(EMOTE_ONE_IN) == 0) {
            lastEmote = now;
            return new Act(Do.EMOTE, null, BotActs.EMOTE_FIRST + r.nextInt(BotActs.EMOTE_LAST_FREE - BotActs.EMOTE_FIRST + 1));
        }
        if (!sat && r.nextInt(HOP_ONE_IN) == 0) {
            return new Act(Do.HOP, null, 0);
        }
        return new Act(Do.STAND, null, 0);
    }

    private Act depart() {
        afk = false;
        walking = true;
        walkStart = -1;
        idx = (idx + 1) % favs.size();
        if (sat) {
            sat = false;
            return new Act(Do.STAND_UP, null, 0);
        }
        Spot s = favs.get(idx);
        return new Act(Do.WALK, new Point(s.x(), s.y()), 0);
    }

    private static boolean near(Point p, Point to) {
        return Math.abs(p.x - to.x) <= NEAR_PX && Math.abs(p.y - to.y) <= NEAR_Y_PX;
    }

    private static long range(Random r, long lo, long hi) {
        return lo + (long) (r.nextDouble() * (hi - lo));
    }

    private static List<Spot> load(int mapId) {
        DataProvider src = DataProviderFactory.getDataProvider(WZFiles.MAP);
        Data img = src.getData("Map/Map" + mapId / 100000000 + "/" + String.format("%09d", mapId) + ".img");
        if (img == null) {
            return List.of();
        }
        List<Spot> out = new ArrayList<>();
        Data seats = img.getChildByPath("seat");
        if (seats != null) {
            for (Data d : seats) {
                Point p = DataTool.getPoint(d);
                out.add(new Spot(p.x, p.y, Kind.SEAT, Integer.parseInt(d.getName())));
            }
        }
        Data life = img.getChildByPath("life");
        if (life != null) {
            for (Data d : life) {
                if ("n".equals(DataTool.getString(d.getChildByPath("type"))) && DataTool.getInt("hide", d, 0) == 0) {
                    int y = d.getChildByPath("cy") != null ? DataTool.getInt(d.getChildByPath("cy")) : DataTool.getInt(d.getChildByPath("y"));
                    out.add(new Spot(DataTool.getInt(d.getChildByPath("x")), y, Kind.NPC, -1));
                }
            }
        }
        Data portals = img.getChildByPath("portal");
        if (portals != null) {
            for (Data d : portals) {
                int pt = DataTool.getInt(d.getChildByPath("pt"));
                if (pt == 0 || pt == 2) {
                    out.add(new Spot(DataTool.getInt(d.getChildByPath("x")), DataTool.getInt(d.getChildByPath("y")), pt == 2 ? Kind.PORTAL : Kind.SPAWN, -1));
                }
            }
        }
        return List.copyOf(out);
    }
}
