package server.bot.life;

import provider.Data;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.BotActs;
import server.bot.move.BotNav;
import server.ShopFactory;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Town "look alive" decisions for a resident bot; the caller executes each Act (SIT = cancelChair(seat), CHAIR = BotChair.sit, STAND_UP = cancelChair(-1), EMOTE = emote(id)). */
public final class BotTown {
    public enum Kind {SEAT, NPC, PORTAL, SPAWN}

    enum Do {WALK, STAND, HOP, EMOTE, SIT, CHAIR, STAND_UP, AFK, ERRAND}

    public record Spot(int x, int y, Kind kind, int seat) {
    }

    record Act(Do kind, Point to, int arg) {
    }

    // Behaviour constants, not game formulas:
    private static final int NEAR_PX = 8, NEAR_Y_PX = 60;
    private static final long STAND_MIN_MS = 20_000, STAND_MAX_MS = 150_000;
    private static final long AFK_MIN_MS = 120_000, AFK_MAX_MS = 600_000;
    private static final long EMOTE_GAP_MS = 60_000, WALK_GIVE_UP_MS = 180_000;
    private static final int HOP_ONE_IN = 25, CHAIR_ONE_IN = 400, EMOTE_ONE_IN = 40, AFK_ONE_IN = 600;
    private static final int FAVOURITES_MIN = 2, FAVOURITES_MAX = 3;
    private static final int SPREAD_TRIES = 8, INTEREST_PCT = 60, SHOP_PCT = 30, JITTER_PX = 150, SHOP_JITTER_PX = 60, MIN_PLAT_PX = 60, GROUND_TOL = 40;

    private static final Map<Integer, List<Spot>> CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, List<Integer>> BUILDINGS = new ConcurrentHashMap<>();

    private final List<Spot> favs;
    private final Function<Random, Spot> pick;
    private final ToIntFunction<Random> errand;
    private Spot cur;
    private int idx;
    private boolean walking = true, afk, sat;
    private long until, walkStart = -1, lastEmote = -EMOTE_GAP_MS;

    BotTown(List<Spot> favs) {
        this(favs, null, null);
    }

    /** `pick` chooses each next spot over the whole town (null: none found, or the favourites in turn); `errand` is the map of a trip to take instead of the next spot, 0 for none (the caller walks him there and back). */
    BotTown(List<Spot> favs, Function<Random, Spot> pick, ToIntFunction<Random> errand) {
        this.favs = favs;
        this.pick = pick;
        this.errand = errand;
    }

    /** The maps with an NPC shop behind the town's portals, two hops, same town prefix, no fields (BotShopData.npcs' rule): Henesys sells potions in 100000102, behind the Market. */
    static List<Integer> buildings(int town) {
        return BUILDINGS.computeIfAbsent(town, t -> {
            List<Integer> out = new ArrayList<>();
            Set<Integer> seen = new HashSet<>(Set.of(t));
            List<Integer> level = List.of(t);
            for (int hop = 0; hop < 2; hop++) {
                List<Integer> next = new ArrayList<>();
                for (int m : level) {
                    for (BotTravel.Link l : BotTravelMap.node(m).links()) {
                        BotTravel.Node n = BotTravelMap.node(l.to());
                        if (l.kind() == BotTravel.Kind.PORTAL && l.to() / 1_000_000 == t / 1_000_000 && l.to() % 10_000 != 0 && n.mobs().isEmpty() && seen.add(l.to())) {
                            next.add(l.to());
                            if (n.npcs().stream().anyMatch(id -> ShopFactory.getInstance().getShopForNPC(id) != null)) {
                                out.add(l.to());
                            }
                        }
                    }
                }
                level = next;
            }
            return List.copyOf(out);
        });
    }

    /** A spot anywhere in town: mostly beside a seat / NPC / portal (along its platform), else a random point on a platform; the first of a few tries `free` accepts, else the last. */
    static Spot spread(BotNav nav, List<Spot> all, Random r, Predicate<Point> free) {
        return spread(nav, all, r, free, id -> id >= 0);
    }

    /** As above, on platforms `ok` accepts only (the ones he can walk to). */
    static Spot spread(BotNav nav, List<Spot> all, Random r, Predicate<Point> free, IntPredicate ok) {
        List<BotNav.Plat> plats = nav.plats.values().stream().filter(p -> p.x2() - p.x1() >= MIN_PLAT_PX && ok.test(p.id())).toList();
        int width = plats.stream().mapToInt(p -> p.x2() - p.x1()).sum();
        Spot last = null;
        for (int i = 0; i < SPREAD_TRIES && width > 0; i++) {
            Spot s = null;
            if (!all.isEmpty() && r.nextInt(100) < INTEREST_PCT) {
                List<Spot> shops = all.stream().filter(BotTown::shop).toList();
                Spot b = !shops.isEmpty() && r.nextInt(100) < SHOP_PCT ? shops.get(r.nextInt(shops.size())) : all.get(r.nextInt(all.size()));
                int reach = shop(b) ? SHOP_JITTER_PX : JITTER_PX;
                int jitter = b.kind() == Kind.SEAT ? 0 : r.nextInt(2 * reach + 1) - reach;
                Point g = nav.groundNear(b.x() + jitter, b.y(), GROUND_TOL);
                s = g == null ? null : new Spot(g.x, g.y, jitter == 0 ? b.kind() : Kind.SPAWN, jitter == 0 ? b.seat() : -1);
            } else {
                int t = r.nextInt(width);
                for (BotNav.Plat p : plats) {
                    if (t < p.x2() - p.x1()) {
                        Point g = nav.groundNear(p.x1() + t, p.y(), GROUND_TOL);
                        s = g == null ? null : new Spot(g.x, g.y, Kind.SPAWN, -1);
                        break;
                    }
                    t -= p.x2() - p.x1();
                }
            }
            if (s != null && ok.test(nav.platformAt(new Point(s.x(), s.y())))) {
                last = s;
                if (free.test(new Point(s.x(), s.y()))) {
                    return s;
                }
            }
        }
        return last;
    }

    /** An NPC who runs a shop (the NPC spot's `seat` holds his id): he is walked up to and browsed at. */
    private static boolean shop(Spot s) {
        return s.kind() == Kind.NPC && ShopFactory.getInstance().getShopForNPC(s.seat()) != null;
    }

    private Spot spot(Random r) {
        if (cur == null && pick != null) {
            cur = pick.apply(r);
        }
        return cur != null ? cur : favs.isEmpty() ? null : favs.get(idx);
    }

    public static List<Spot> spots(int mapId) {
        return CACHE.computeIfAbsent(mapId, BotTown::load);
    }

    public static List<Spot> favourites(int charId, List<Spot> all) {
        Random r = new Random(charId);
        List<Spot> pool = new ArrayList<>(all);
        Collections.shuffle(pool, r);
        int n = FAVOURITES_MIN + r.nextInt(FAVOURITES_MAX - FAVOURITES_MIN + 1);
        return List.copyOf(pool.subList(0, Math.min(n, pool.size())));
    }

    Act tick(long now, Point pos, boolean seatTaken, Random r) {
        Spot s = spot(r);
        if (s == null) {
            return new Act(Do.STAND, null, 0);
        }
        Point to = new Point(s.x(), s.y());
        if (afk) {
            return now < until ? new Act(Do.AFK, null, 0) : depart(r);
        }
        if (walking) {
            if (walkStart < 0) {
                walkStart = now;
            }
            if (near(pos, to)) {
                walking = false;
                until = now + range(r, STAND_MIN_MS, STAND_MAX_MS);
            } else if (now - walkStart > WALK_GIVE_UP_MS) {
                return depart(r);
            } else {
                return new Act(Do.WALK, to, 0);
            }
        }
        if (now >= until) {
            return depart(r);
        }
        if (s.kind() == Kind.SEAT && !sat && !seatTaken && near(pos, to)) {
            sat = true;
            return new Act(Do.SIT, null, s.seat());
        }
        if (!sat && r.nextInt(CHAIR_ONE_IN) == 0) {
            sat = true;
            return new Act(Do.CHAIR, null, 0);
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

    private Act depart(Random r) {
        afk = false;
        walking = true;
        walkStart = -1;
        int trip = errand == null ? 0 : errand.applyAsInt(r);
        if (trip > 0) {
            sat = false;
            return new Act(Do.ERRAND, null, trip);
        }
        Spot next = pick == null ? null : pick.apply(r);
        if (next != null) {
            cur = next;
        } else if (pick == null) {
            idx = (idx + 1) % favs.size();
        }
        if (sat) {
            sat = false;
            return new Act(Do.STAND_UP, null, 0);
        }
        Spot s = spot(r);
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
                    out.add(new Spot(DataTool.getInt(d.getChildByPath("x")), y, Kind.NPC, Integer.parseInt(DataTool.getString(d.getChildByPath("id")))));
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
