package server.bot.party;

import client.Character;
import scripting.event.EventInstanceManager;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.move.BotBody;
import server.bot.move.BotNav;
import server.bot.move.BotRoute;
import server.maps.MapleMap;
import server.maps.Portal;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Kerning PQ stages 2 to 4 (Cloto, scripts/npc/9020001.js): exactly 3 members stand in 3 of the areas (ropes, platforms, barrels),
 * the leader double-clicks Cloto, and a wrong answer plays the wrong effect. The bots of the party search the combinations one
 * after the other, counting whoever else stands in an area (the leader) the way the script's rectangleStages does.
 */
public final class BotKpqPuzzle {
    /** Script: "3 are connected to the portal", "3 party members". */
    static final int MEMBERS = 3;
    private static final int STAGE_MAP_BASE = 103000800; // script: stage = map - 103000800 + 1
    private static final String PARK_PORTAL = "st00"; // where the party arrives: outside every area
    private static final int GRAB_X = 10; // the client's rope grab reach, as BotNav.ropeTo

    /** The areas of one stage and the combinations the script knows (each area's count, 0 or 1). */
    static final class Stage {
        final int map;
        final List<Rectangle> rects;
        final List<int[]> combos;
        final boolean rope;
        private final Point[] spots;

        private Stage(int map, boolean rope, Rectangle... rects) {
            this.map = map;
            this.rope = rope;
            this.rects = List.of(rects);
            this.combos = combos(rects.length);
            this.spots = new Point[rects.length];
        }

        /** Script property set on the event instance when the stage is cleared. */
        String cleared() {
            return (map - STAGE_MAP_BASE + 1) + "stageclear";
        }

        /** Where to stand for area `a`: on a rope the middle of the rect; else the middle of the floor inside the rect. Null when no floor lies in it. */
        synchronized Point spot(BotNav nav, int a) {
            if (spots[a] == null) {
                spots[a] = rope ? new Point(rects.get(a).x + rects.get(a).width / 2, rects.get(a).y + rects.get(a).height / 2) : floorSpot(nav, rects.get(a));
            }
            return spots[a];
        }

        private static Point floorSpot(BotNav nav, Rectangle r) {
            Map<Integer, List<Point>> byPlatform = new HashMap<>();
            for (int x = r.x; x < r.x + r.width; x++) {
                Point g = nav.groundNear(x, r.y + r.height, r.height);
                if (g != null && r.contains(g)) {
                    byPlatform.computeIfAbsent(nav.platformAt(g), k -> new ArrayList<>()).add(g);
                }
            }
            List<Point> best = null;
            for (List<Point> ps : byPlatform.values()) {
                if (best == null || ps.size() > best.size()) {
                    best = ps;
                }
            }
            return best == null ? null : best.get(best.size() / 2);
        }

        int area(Point p) {
            for (int j = 0; j < rects.size(); j++) {
                if (rects.get(j).contains(p)) {
                    return j;
                }
            }
            return -1;
        }

        /** Players per area, counted as rectangleStages does: the first rect holding the position. */
        int[] placement(List<Point> players) {
            int[] counts = new int[rects.size()];
            for (Point p : players) {
                int a = area(p);
                if (a >= 0) {
                    counts[a]++;
                }
            }
            return counts;
        }

        /** The script's combo arrays: MEMBERS ones among the areas, in ascending order of the array read as binary. */
        private static List<int[]> combos(int areas) {
            List<int[]> out = new ArrayList<>();
            for (int m = 0; m < 1 << areas; m++) {
                if (Integer.bitCount(m) == MEMBERS) {
                    int[] c = new int[areas];
                    for (int a = 0; a < areas; a++) {
                        c[a] = m >> (areas - 1 - a) & 1;
                    }
                    out.add(c);
                }
            }
            return out;
        }
    }

    static final Stage ROPES = new Stage(103000801, true, new Rectangle(-755, -132, 4, 218), new Rectangle(-721, -340, 4, 166), new Rectangle(-586, -326, 4, 150), new Rectangle(-483, -181, 4, 222));
    static final Stage PLATFORMS = new Stage(103000802, false, new Rectangle(608, -180, 140, 50), new Rectangle(791, -117, 140, 45),
            new Rectangle(958, -180, 140, 50), new Rectangle(876, -238, 140, 45), new Rectangle(702, -238, 140, 45));
    static final Stage BARRELS = new Stage(103000803, false, new Rectangle(910, -236, 35, 5), new Rectangle(877, -184, 35, 5),
            new Rectangle(946, -184, 35, 5), new Rectangle(845, -132, 35, 5), new Rectangle(910, -132, 35, 5), new Rectangle(981, -132, 35, 5));

    static Stage of(int mapId) {
        return mapId == ROPES.map ? ROPES : mapId == PLATFORMS.map ? PLATFORMS : mapId == BARRELS.map ? BARRELS : null;
    }

    /** A member of the event instance: `free` is a bot of the party on this map who can take an area; the rest only count where they stand. */
    record Seat(int id, boolean free, Point at) {
    }

    /** The party's shared search of one stage: which combo is tried now, which were told wrong, who stands where. */
    static final class Search {
        private final Stage stage;
        private final boolean[] tried;
        private final Map<Integer, Integer> areaOf = new HashMap<>();
        private int current = -1;
        private int seenWrong;
        private String planned = "";

        Search(Stage stage, int wrongSoFar) {
            this.stage = stage;
            this.tried = new boolean[stage.combos.size()];
            this.seenWrong = wrongSoFar;
        }

        synchronized int current() {
            return current;
        }

        synchronized Integer area(int botId) {
            return areaOf.get(botId);
        }

        synchronized boolean standing(int wrongNow, int[] placement) {
            return current >= 0 && wrongNow == seenWrong && java.util.Arrays.equals(stage.combos.get(current), placement);
        }

        /** The same inputs give the same plan, so every bot of the party may call this on its own tick. */
        synchronized void update(int wrongNow, List<Seat> seats) {
            if (wrongNow != seenWrong) { // the leader checked and was told wrong: what stood there is no answer
                seenWrong = wrongNow;
                int k = indexOf(stage.placement(points(seats, false)));
                if (k >= 0) {
                    tried[k] = true;
                }
            }
            int[] fixed = stage.placement(points(seats, true));
            List<Seat> free = new ArrayList<>();
            for (Seat s : seats) {
                if (s.free()) {
                    free.add(s);
                }
            }
            if (current < 0 || tried[current] || !feasible(current, fixed, free.size())) {
                current = next(fixed, free.size());
            }
            StringBuilder key = new StringBuilder().append(current).append(java.util.Arrays.toString(fixed));
            free.forEach(s -> key.append(',').append(s.id()));
            if (!key.toString().equals(planned)) {
                planned = key.toString();
                assign(fixed, free);
            }
        }

        private List<Point> points(List<Seat> seats, boolean fixedOnly) {
            List<Point> out = new ArrayList<>();
            for (Seat s : seats) {
                if (!fixedOnly || !s.free()) {
                    out.add(s.at());
                }
            }
            return out;
        }

        private int indexOf(int[] counts) {
            for (int i = 0; i < stage.combos.size(); i++) {
                if (java.util.Arrays.equals(stage.combos.get(i), counts)) {
                    return i;
                }
            }
            return -1;
        }

        /** Whoever stands in an area already (the leader) fills it for the combo; the free bots take the rest. */
        private boolean feasible(int i, int[] fixed, int freeBots) {
            int need = 0;
            for (int a = 0; a < fixed.length; a++) {
                if (fixed[a] > stage.combos.get(i)[a]) {
                    return false;
                }
                need += stage.combos.get(i)[a] - fixed[a];
            }
            return need <= freeBots;
        }

        /** The first combo not yet told wrong that the party can stand in; when all of those were, the search starts over. */
        private int next(int[] fixed, int freeBots) {
            for (int round = 0; round < 2; round++) {
                for (int i = 0; i < tried.length; i++) {
                    if (!tried[i] && feasible(i, fixed, freeBots)) {
                        return i;
                    }
                }
                java.util.Arrays.fill(tried, false);
            }
            return -1;
        }

        private void assign(int[] fixed, List<Seat> free) {
            areaOf.clear();
            if (current < 0) {
                return;
            }
            List<Integer> open = new ArrayList<>();
            for (int a = 0; a < fixed.length; a++) {
                if (stage.combos.get(current)[a] > fixed[a]) {
                    open.add(a);
                }
            }
            int[] pick = new int[open.size()];
            int[] best = {Integer.MAX_VALUE};
            int[] bestPick = new int[open.size()];
            choose(open, free, 0, 0, 0, pick, best, bestPick);
            for (int i = 0; i < open.size(); i++) {
                areaOf.put(free.get(bestPick[i]).id(), open.get(i));
            }
        }

        /** The bots-to-areas pairing that walks the least in all (a few bots, a few areas). */
        private void choose(List<Integer> open, List<Seat> free, int i, int used, int cost, int[] pick, int[] best, int[] bestPick) {
            if (i == open.size()) {
                if (cost < best[0]) {
                    best[0] = cost;
                    System.arraycopy(pick, 0, bestPick, 0, pick.length);
                }
                return;
            }
            Rectangle r = stage.rects.get(open.get(i));
            for (int b = 0; b < free.size(); b++) {
                if ((used >> b & 1) == 0) {
                    pick[i] = b;
                    Point at = free.get(b).at();
                    choose(open, free, i + 1, used | 1 << b, cost + Math.abs(at.x - r.x - r.width / 2) + Math.abs(at.y - r.y - r.height / 2), pick, best, bestPick);
                }
            }
        }
    }

    private static final Map<EventInstanceManager, Map<Integer, Search>> SEARCHES = Collections.synchronizedMap(new WeakHashMap<>());

    private BotKpqPuzzle() {
    }

    /** One tick of a party bot on stage 2, 3 or 4: true while he owns it (walking or climbing to his area, standing in it, or parked out of the way). */
    public static boolean tick(Bot b, MapleMap map, Point pos) {
        Stage st = of(map.getId());
        Character me = b.bot;
        EventInstanceManager eim = me == null ? null : me.getEventInstance();
        if (st == null || eim == null) {
            return false;
        }
        if (eim.getProperty(st.cleared()) != null) { // the portal is open: off the rope, then he follows the leader
            return b.move.reachSpot(map, pos, null, false);
        }
        BotNav nav = BotNav.of(map);
        if (nav == null) {
            return false;
        }
        Search search;
        synchronized (SEARCHES) {
            search = SEARCHES.computeIfAbsent(eim, k -> new HashMap<>()).computeIfAbsent(st.map, k -> new Search(st, eim.wrongEffects()));
        }
        List<Seat> seats = seats(eim, map);
        search.update(eim.wrongEffects(), seats);
        Integer area = search.area(me.getId());
        if (area == null && eim.isEventLeader(me)) { // a bot leader with no area of his own checks with Cloto (BotKpqLead)
            return false;
        }
        Point spot = area == null ? park(map) : st.spot(nav, area);
        return spot != null && b.move.reachSpot(map, pos, spot, area != null && st.rope);
    }

    /** The party's bots on this map take the areas; a bot leader only when the others are too few, else he is the one who checks with Cloto. */
    static List<Seat> seats(EventInstanceManager eim, MapleMap map) {
        List<Character> players = eim.getPlayers();
        int others = 0;
        for (Character c : players) {
            if (able(c, map) && !eim.isEventLeader(c)) {
                others++;
            }
        }
        List<Seat> seats = new ArrayList<>(players.size());
        for (Character c : players) {
            seats.add(new Seat(c.getId(), able(c, map) && (others < MEMBERS || !eim.isEventLeader(c)), new Point(c.getPosition())));
        }
        return seats;
    }

    private static boolean able(Character c, MapleMap map) {
        return c.getClient() instanceof BotClient && c.isAlive() && c.getMap() == map;
    }

    /** The party stands in the combo the search tries now, and no wrong answer is still unread: the leader may check with Cloto. */
    static boolean ready(EventInstanceManager eim, MapleMap map) {
        Stage st = of(map.getId());
        Search search = search(eim, st);
        if (search == null) {
            return false;
        }
        List<Point> at = new ArrayList<>();
        for (Character c : eim.getPlayers()) {
            at.add(c.getPosition());
        }
        return search.standing(eim.wrongEffects(), st.placement(at));
    }

    /** His area in the current try, or null. */
    static Integer area(EventInstanceManager eim, MapleMap map, int charId) {
        Search search = search(eim, of(map.getId()));
        return search == null ? null : search.area(charId);
    }

    private static Search search(EventInstanceManager eim, Stage st) {
        synchronized (SEARCHES) {
            Map<Integer, Search> byMap = st == null ? null : SEARCHES.get(eim);
            return byMap == null ? null : byMap.get(st.map);
        }
    }

    /** A bot with no area stays out of all of them, where the party arrived. */
    private static Point park(MapleMap map) {
        Portal p = map.getPortal(PARK_PORTAL);
        return p == null ? null : new Point(p.getPosition());
    }

    /**
     * Keys this tick toward `spot` (on a rope: up to its height, then hanging): across platforms by BotNav, along the floor, up the rope.
     * With a null spot, or one on another rope, he climbs down off the rope he hangs on. -1: no way there (or nothing to do for a null spot).
     */
    public static int step(BotNav nav, BotBody body, BotRoute route, Point pos, Point spot, boolean rope) {
        if (body.phys.climbing() && route.rope != null && (spot == null || !rope || Math.abs(route.rope.x() - spot.x) > GRAB_X)) {
            return route.hang(nav, body, route.rope, 0, false);
        }
        if (body.busy()) {
            return rope && route.rope != null ? Math.max(0, route.hang(nav, body, route.rope, spot.y, true)) : route.busy(nav, body);
        }
        route.rope = null;
        if (spot == null) {
            return -1;
        }
        int here = nav.platformOf(body.phys, pos), dest = nav.platformAt(spot);
        if (here < 0 || dest < 0) {
            return -1;
        }
        route.landed(here);
        if (here != dest) {
            return route.toward(nav, body, here, dest, pos.x);
        }
        int d = spot.x - pos.x;
        if (Math.abs(d) > BotBody.ARRIVE) {
            return body.approach(d);
        }
        return rope ? route.toSpot(nav, body, here, spot) : 0;
    }
}
