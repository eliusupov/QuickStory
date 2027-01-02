package server.bot.party;

import client.Character;
import client.inventory.Item;
import net.server.channel.handlers.ReactorHitHandler;
import scripting.event.EventInstanceManager;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClient;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.bot.fight.BotAttack;
import server.bot.fight.BotEngage;
import server.bot.fight.BotFight;
import server.bot.life.BotTravel;
import server.bot.move.BotNav;
import server.bot.move.BotSkillMove;
import server.bot.physics.BotPhysics;
import server.life.Monster;
import server.life.NPC;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapleMap;
import server.maps.Portal;
import server.maps.Reactor;
import server.maps.ReactorFactory;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * Orbis PQ (Tower of Goddess, OrbisPQ.js) for a bot of the party, under a real leader or a bot one (BotPqLead). The party does one room at a time,
 * the room its leader is in: the clouds, the six pieces of the statue, the garden, Minerva. Maps, items, reactors and counts are the scripts'.
 * A bot leader walks the rooms in the order of their doors and talks to Eak; whoever holds a piece sets it on the statue.
 */
public final class BotOpq {
    static final int TOWN = 200080101, WONKY = 2013000, EAK = 2013001, MINERVA = 2013002; // OrbisPQ.js, scripts/npc
    static final int CLOUDS = 920010000, CENTRE = 920010100, WALKWAY = 920010200, STORAGE = 920010300, MUSIC = 920010400, SEALED = 920010500, LOUNGE = 920010600,
            WAY_UP = 920010700, GARDEN = 920010800, EXIT = 920011200, PRIZE = 920011300;
    static final int PIECE = 4001044, CLOUD = 4001063, SHARD = 4001050, LOUNGE_SHARD = 4001052, SEED = 4001053, ROOT = 4001054, GRASS = 4001055, LP = 4001056; // PIECE + n: room n+1's
    static final int FUSE = 4001074; // no one's item: where it falls a hidden reactor goes off (the next Cellion, Papa Pixie)
    static final int CLOUD_BOX = 2002001, LOUNGE_BOX = 2002002, POT = 2002003, LP_BOX = 2002004, MUSIC_BOX = 2002011, SEALED_BOX = 2002012, UP_BOX = 2002013, CLOUD_SPOT = 2006000,
            STATUE = 2006001, PLAYER = 2008006, LEVER = 2008007, SCAR = 2008000, SEED_POT = 2001000, SEED_POT2 = 2001001; // scripts/reactor
    static final int CLOUDS_NEEDED = 20, SHARDS = 30, LOUNGE_SHARDS = 40, PIECES = 6, ROWS = 16; // 2006000's item count, 2013001.js, party3_r6pt.js
    private static final int PAPA_PIXIE = 9300039, NEPENDEATH = 9300049;
    static final int MIN_LEVEL = 51, MAX_LEVEL = 70; // OrbisPQ.js minLevel; owner: who waits for it are the levels it was made for (51-70)
    // Behaviour constants, not game formulas:
    private static final int LOBBY_PCT = 10, LOBBY_CAP = 24; // as Ludi PQ's lobby
    private static final int EDGE = 6, STOP_X = 6, OVERLAP = 6, STRIKE_Y = 200, PRESS_X = 15, NPC_STOP_X = 60;
    private static final long PRESS_GAP_MS = 1500, SETTLE_MS = 1500, HELP_MS = 60_000;
    private static final int PRIZE_TRIES = 3;
    private static final int THERE = 0, UNDER_WAY = 1, NO_WAY = 2;

    public static final BotKpq.Pq LOBBY = new BotKpq.Pq("opq", TOWN, WONKY, NEPENDEATH, MIN_LEVEL, MAX_LEVEL, LOBBY_PCT, LOBBY_CAP, ConcurrentHashMap.newKeySet());
    /** OrbisPQ.js: minPlayers 5, maxPlayers 6, eventTime 45 min and the way home. A mage's Teleport and a thief's Haste get the party onto every ledge. */
    public static final BotPqLead RUN = new BotPqLead(new BotPqLead.Quest(LOBBY, 6, 5, 55 * 60_000L, BotOpq::tick,
            List.of(o -> BotSkillMove.teleportRange(o.bot) > 0, o -> BotSkillMove.hasHaste(o.bot))));

    private BotOpq() {
    }

    /** The bot's own state in the tower (beside BotKpq.Run, which hunts, talks and delivers, and BotLpq.Run, which leaps). */
    public static final class Run {
        int map, room;          // the side room of the lounge he took
        int target;             // the reactor he beats, and from where
        Spot spot;
        int col;                // the portal of his row he goes for (1..)
        int prizeTries;
        long helpAt;
    }

    record Spot(Point at, boolean left, boolean jump) {
    }

    /** What the party learns in one run. */
    static final class Shared {
        final Map<Integer, Integer> answer = new HashMap<>();     // portal row -> its column that leads up
        final Map<Integer, Set<Integer>> wrong = new HashMap<>(); // portal row -> columns that sent someone down
        final BotOpqGuess sealed = BotOpqGuess.sealed(), levers = BotOpqGuess.levers();
        int[] seated;                                             // the sealed room's try his seats below are for
        final Map<Integer, Integer> seats = new HashMap<>();      // bot -> its platform
        int wrongs = -1;
        long readyAt;
        boolean told;                                             // "levers set" said for this try
    }

    private static final Map<EventInstanceManager, Shared> SHARED = Collections.synchronizedMap(new WeakHashMap<>());

    static Shared shared(EventInstanceManager eim) {
        synchronized (SHARED) {
            return SHARED.computeIfAbsent(eim, k -> new Shared());
        }
    }

    public static BotKpq.Lobby wanted(Character c, Random rnd) {
        return BotLpq.wanted(c, rnd, LOBBY);
    }

    static boolean pqMap(int mapId) {
        return mapId >= CLOUDS && mapId <= PRIZE;
    }

    /** A side room of the lounge: a bot walks into the one he took, never after the leader. */
    public static boolean room(int mapId) {
        return mapId > LOUNGE && mapId <= LOUNGE + 4;
    }

    /** An item of the tower: the party's, not one player's. */
    public static boolean pqItem(int itemId) {
        return itemId >= PIECE && itemId <= CLOUD;
    }

    /** An item the members lay at the leader's feet: his to pick up, a bot leader's too. */
    public static boolean handed(int itemId) {
        return itemId == CLOUD || itemId == SHARD || itemId == LOUNGE_SHARD || itemId == GRASS;
    }

    /** No one picks this up: the quest goes on from where it lies. */
    public static boolean fuse(int itemId) {
        return itemId == FUSE;
    }

    private static int flag(EventInstanceManager eim, int stage) {
        String s = eim.getProperty("statusStg" + stage);
        return s == null ? -1 : (int) Double.parseDouble(s);
    }

    /** True when he is busy with the quest this tick; false: he plays on as a party member who follows the leader. */
    public static boolean tick(Bot b, Point pos, long now) {
        Character c = b.bot;
        MapleMap map = c.getMap();
        int id = map.getId();
        if (!pqMap(id) || !c.isAlive() || b.body == null) {
            return false;
        }
        BotKpq.Run run = b.kpq;
        EventInstanceManager eim = c.getEventInstance();
        if (id == EXIT) { // the run failed: Eak sends him home
            return BotKpq.talk(b, run, EAK, map, pos, now);
        }
        if (eim == null) {
            return false;
        }
        run.hunt = false;
        BotKpq.arrived(run, id);
        BotLpq.arrived(b.lpq, id);
        if (b.opq.map != id) {
            b.opq.map = id;
            b.opq.target = b.opq.col = 0;
        }
        if (BotLpqReach.hopping(b, now)) {
            return true;
        }
        if (id == PRIZE) {
            return prize(b, map, pos, now);
        }
        if (b.opq.target != 0 && b.opq.spot.jump() && !b.body.phys.onGround() && map.getMapObject(b.opq.target) instanceof Reactor r && stands(r, x -> true)) {
            return strike(b, map, pos, r, now); // in the jump to it: nothing else takes this tick
        }
        Character lead = eim.getLeader();
        boolean boss = eim.isEventLeader(c);
        if (flag(eim, 8) == 1) {
            return saved(b, lead, map, pos, now);
        }
        if (!boss && (lead == null || lead.getMap() != map && !(id >= LOUNGE && id <= LOUNGE + 4 && lead.getMapId() >= LOUNGE && lead.getMapId() <= LOUNGE + 4))) {
            return false;
        }
        if (!b.body.busy()) { // the thief's Haste and the rest: the work here leaves no other tick for it
            b.buff.tick(now);
            if (BotAlly.tick(b, now)) {
                return true;
            }
        }
        if (id == CENTRE) {
            return centre(b, eim, boss, map, pos, now);
        }
        if (id == CLOUDS) {
            return clouds(b, eim, lead, boss, map, pos, now);
        }
        if (id == GARDEN) {
            return garden(b, lead, boss, map, pos, now);
        }
        if (room(id)) {
            return sideRoom(b, map, pos, now);
        }
        int n = (id - CENTRE) / 100;
        if (n < 1 || n > PIECES) {
            return false;
        }
        if (lies(map, PIECE + n - 1)) {
            return BotKpq.hunt(b, run, map, pos, now, i -> i == PIECE + n - 1, true);
        }
        if (found(eim, n)) {
            return boss && press(b, map, pos, map.getPortal("st00"), now);
        }
        return switch (n) {
            case 1 -> collect(b, lead, boss, map, pos, now, SHARD, SHARDS, () -> BotKpq.hunt(b, run, map, pos, now, i -> i == SHARD, false));
            case 2 -> BotKpq.hunt(b, run, map, pos, now, i -> false, false) || boss && (map.countMonsters() == 0 && map.countItems() == 0 ? talk(b, map, pos, now) : byEak(b, map, pos));
            case 3 -> music(b, eim, boss, map, pos, now);
            case 4 -> sealed(b, eim, boss, map, pos, now);
            case 5 -> collect(b, lead, boss, map, pos, now, LOUNGE_SHARD, LOUNGE_SHARDS, () -> lounge(b, eim, map, pos, now));
            default -> wayUp(b, eim, boss, map, pos, now);
        };
    }

    // ---- what every room shares ----

    /** The piece is out: on the statue, or in someone's bag. */
    static boolean found(EventInstanceManager eim, int n) {
        int item = PIECE + n - 1;
        for (Character p : eim.getPlayers()) {
            if (p.getItemQuantity(item, false) > 0) {
                return true;
            }
        }
        MapleMap centre = eim.getMapInstance(CENTRE);
        Reactor r = scar(centre, item);
        return r != null && (r.getState() > 0 || lies(centre, item));
    }

    private static final Map<Integer, Integer> SCARS = new ConcurrentHashMap<>(); // piece -> the scar that takes it (Reactor.wz)

    static Reactor scar(MapleMap centre, int item) {
        if (SCARS.isEmpty()) {
            for (int id = SCAR; id < SCAR + PIECES; id++) {
                SCARS.put(ReactorFactory.getReactor(id).getReactItem((byte) 0, (byte) 0).getLeft(), id);
            }
        }
        return centre.getReactorById(SCARS.get(item));
    }

    static boolean lies(MapleMap map, int item) {
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == item) {
                return true;
            }
        }
        return false;
    }

    /** Items the leader hands to Eak: a member gathers and lays them at his feet; a bot leader gathers too, then takes them to Eak. */
    private static boolean collect(Bot b, Character lead, boolean boss, MapleMap map, Point pos, long now, int item, int need, BooleanSupplier source) {
        if (!boss) {
            NPC eak = BotTravel.npc(b.bot, EAK);
            return lead.getMap() == map ? bring(b, lead, map, pos, now, item, need, source, eak == null ? lead.getPosition() : eak.getPosition()) : source.getAsBoolean();
        }
        return b.bot.getItemQuantity(item, false) >= need ? talk(b, map, pos, now) : takes(b, map, pos, now, item, need, source) || byEak(b, map, pos);
    }

    /** A member gathers, then lays what he has at the leader's feet; a bot leader's only once he is back at the meeting place: on his way there he would leave it behind on a ledge. */
    private static boolean bring(Bot b, Character lead, MapleMap map, Point pos, long now, int item, int need, BooleanSupplier source, Point meet) {
        Point at = lead.getPosition();
        if (lead.getClient() instanceof BotClient && (Math.abs(at.x - meet.x) > 2 * NPC_STOP_X || Math.abs(at.y - meet.y) > BotTravel.REACH_Y)) {
            return source.getAsBoolean() || go(b, map, pos, meet, NPC_STOP_X, now) == UNDER_WAY;
        }
        return BotLpq.bring(b, lead, map, pos, now, item, need, source);
    }

    private static boolean takes(Bot b, MapleMap map, Point pos, long now, int item, int need, BooleanSupplier source) {
        MapItem drop = BotLpq.dropped(b, map, pos, item);
        if (drop != null) {
            b.engage.fight(map, pos, now, null, drop, true);
            return true;
        }
        return !BotKpq.gathered(b, b.bot, map, item, need) && source.getAsBoolean();
    }

    private static boolean talk(Bot b, MapleMap map, Point pos, long now) {
        return BotLpq.dialog(b.bot, EAK) ? BotHpq.next(b, now) : BotKpq.talk(b, b.kpq, EAK, map, pos, now);
    }

    private static boolean byEak(Bot b, MapleMap map, Point pos) {
        return BotLpq.byNpc(b, map, pos, EAK);
    }

    /** One step toward a floor point, over hops too. */
    private static int go(Bot b, MapleMap map, Point pos, Point to, int stop, long now) {
        if (b.move.inMotion()) {
            return UNDER_WAY;
        }
        BotNav nav = BotNav.of(map);
        if (Math.abs(pos.x - to.x) <= stop && (nav == null ? Math.abs(pos.y - to.y) <= BotTravel.REACH_Y : nav.platformOf(b.body.phys, pos) == nav.platformAt(to))) { // a step above or below is not there yet
            return THERE;
        }
        return BotLpqReach.toward(b, map, pos, to, now) || b.move.go(map, pos, to, stop / 2) ? UNDER_WAY : b.move.noWay ? NO_WAY : THERE;
    }

    private static boolean press(Bot b, MapleMap map, Point pos, Portal p, long now) {
        return p != null && BotLpq.press(b, map, pos, p, now);
    }

    private static boolean reaches(Bot b, MapleMap map, BotNav nav, int here, int plat) {
        return plat >= 0 && here >= 0 && (plat == here || nav.bfs(here).containsKey(plat) || BotLpqReach.can(b, map, here, plat));
    }

    /** A floor point inside the area he can get to, as far into it as `share` of its width; null when there is none. */
    private static Point floorIn(Bot b, MapleMap map, Point pos, Rectangle area, double share) {
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformOf(b.body.phys, pos);
        Point best = null;
        for (BotNav.Plat p : nav == null ? List.<BotNav.Plat>of() : nav.plats.values()) {
            int x1 = Math.max(area.x + 2, p.x1() + EDGE), x2 = Math.min(area.x + area.width - 2, p.x2() - EDGE);
            if (x1 > x2) {
                continue;
            }
            Point g = nav.groundNear(x1 + (int) ((x2 - x1) * share), p.y(), 40);
            if (g != null && area.contains(g) && nav.platformAt(g) == p.id() && (here < 0 || reaches(b, map, nav, here, p.id())) && (best == null || g.distance(pos) < best.distance(pos))) {
                best = g;
            }
        }
        return best;
    }

    /** Lays `qty` of the item where the reactor takes it. False when he cannot get there. */
    private static boolean lay(Bot b, MapleMap map, Point pos, Reactor r, int item, int qty, long now) {
        Point at = r == null ? null : floorIn(b, map, pos, r.getArea(), 0.5);
        if (at == null) {
            return b.move.inMotion();
        }
        return switch (go(b, map, pos, at, STOP_X, now)) {
            case UNDER_WAY -> true;
            case THERE -> BotKpq.drop(b, b.kpq, item, qty, now);
            default -> false;
        };
    }

    // ---- beating reactors ----

    /** What a reactor looks like, relative to where it stands (Reactor.wz, state 0's sprite): the client hits it where a swing's box meets this. */
    static Rectangle sprite(int id) {
        return switch (id) {
            case CLOUD_BOX -> new Rectangle(-53, -36, 106, 72);
            case LEVER -> new Rectangle(-43, -47, 86, 94);
            case POT -> new Rectangle(-53, 9, 106, 54);
            default -> new Rectangle(-24, -17, 48, 34);
        };
    }

    /** Where he beats it from: the nearest floor his weapon's swing reaches it from, standing if it can, else at the top of a jump; null when there is none. */
    static Spot spot(Bot b, MapleMap map, Point pos, Reactor r) {
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformOf(b.body.phys, pos);
        if (here < 0) {
            return null;
        }
        Rectangle at = body(r);
        int[] w = swing(b);
        int apex = BotLpq.apex(map, nav, here, b.body.phys.speedStat(), b.body.phys.jumpStat());
        Spot best = null;
        double bestD = Double.MAX_VALUE;
        for (BotNav.Plat p : nav.plats.values()) {
            if (Math.abs(p.y() - at.y) > STRIKE_Y || p.x2() < at.x - STRIKE_Y || p.x1() > at.x + at.width + STRIKE_Y) {
                continue;
            }
            for (boolean left : new boolean[]{true, false}) {
                int mid = (w[1] + w[3]) / 2, x = (int) at.getCenterX() + (left ? -mid : mid);
                Point g = nav.groundNear(Math.max(p.x1() + EDGE, Math.min(p.x2() - EDGE, x)), p.y(), 40);
                if (g == null || nav.platformAt(g) != p.id()) {
                    continue;
                }
                int rise = Math.max(0, g.y + w[2] + OVERLAP - (at.y + at.height));
                if (rise > (BotEngage.airborneAttacks(b.bot.getJob().getId()) ? apex - OVERLAP : 0) || !meets(at, new Point(g.x, g.y - rise), left, w)) {
                    continue;
                }
                double d = g.distance(pos) + (rise > 0 ? STRIKE_Y : 0);
                if (d < bestD && reaches(b, map, nav, here, p.id())) {
                    best = new Spot(g, left, rise > 0);
                    bestD = d;
                }
            }
        }
        return best;
    }

    private static Rectangle body(Reactor r) {
        Rectangle at = new Rectangle(sprite(r.getId()));
        at.translate(r.getPosition().x, r.getPosition().y);
        return at;
    }

    private static int[] swing(Bot b) {
        Item w = b.weapon();
        return BotFight.weapon(w == null ? 0 : w.getItemId());
    }

    private static boolean meets(Rectangle at, Point from, boolean left, int[] w) {
        Rectangle box = BotFight.box(from, left, new Point(w[1], w[2]), new Point(w[3], w[4])).intersection(at);
        return box.width >= OVERLAP && box.height >= OVERLAP - 1;
    }

    /** Beats the reactor: from the floor, or in a jump when it hangs too high. False when he has no spot for it. */
    static boolean strike(Bot b, MapleMap map, Point pos, Reactor r, long now) {
        Run run = b.opq;
        BotPhysics ph = b.body.phys;
        if (run.target != r.getObjectId()) {
            run.spot = b.body.busy() ? null : spot(b, map, pos, r);
            run.target = run.spot == null ? 0 : r.getObjectId();
            if (run.spot == null) {
                return b.move.inMotion();
            }
        }
        boolean up = !ph.onGround() && !ph.climbing();
        if (up && run.spot.jump() && meets(body(r), pos, run.spot.left(), swing(b))) {
            hit(b, r, run.spot.left(), now);
            b.move.inMotion();
            return true;
        }
        int k = go(b, map, pos, run.spot.at(), STOP_X, now);
        if (k != THERE) {
            if (k == NO_WAY) {
                run.target = 0;
            }
            return k == UNDER_WAY;
        }
        if (run.spot.jump()) {
            if (ph.hspeedPxPerSec() == 0) { // straight up, not on with the walk
                b.move.jump();
            }
        } else if (meets(body(r), pos, run.spot.left(), swing(b))) {
            hit(b, r, run.spot.left(), now);
        } else {
            run.target = 0; // knocked off his spot's height: looked for again
        }
        return true;
    }

    private static void hit(Bot b, Reactor r, boolean left, long now) {
        Item w = b.weapon();
        long before = b.swingUntil; // the swing's own animation paces the hits
        BotAttack.family(b.bot.getJob().getId(), w == null ? 0 : w.getItemId()).send(b, new BotAttack.Swing(0, null, List.of(), left));
        if (b.swingUntil != before) {
            new ReactorHitHandler().handlePacket(BotPackets.in(BotActs.reactorHit(r.getObjectId(), left ? 1 : 0, (int) Math.max(0, b.swingUntil - now))), b.bot.getClient());
        }
    }

    private static boolean stands(MapObject o, Predicate<Reactor> which) {
        return o instanceof Reactor r && which.test(r) && r.isAlive() && r.isActive();
    }

    /** The nearest standing reactor of these that he can beat and no teammate does (`alone`: none at all while one does); he beats it. */
    static boolean beat(Bot b, MapleMap map, Point pos, long now, boolean alone, Predicate<Reactor> which) {
        Run run = b.opq;
        List<Reactor> all = new ArrayList<>();
        for (MapObject o : map.getReactors()) {
            if (stands(o, which)) {
                all.add((Reactor) o);
            }
        }
        for (Reactor r : all) {
            if (r.getObjectId() == run.target) {
                return strike(b, map, pos, r, now);
            }
        }
        run.target = 0;
        Set<Integer> taken = new HashSet<>();
        for (Bot o : BotRoster.on(map)) {
            if (o != b && o.bot != null && o.bot.getMap() == map && o.bot.isAlive()) {
                taken.add(o.opq.target);
            }
        }
        all.sort(Comparator.comparingDouble(r -> r.getPosition().distance(pos) + (taken.contains(r.getObjectId()) ? 1_000_000 : 0)));
        for (Reactor r : all) {
            if (!(alone && taken.contains(r.getObjectId())) && strike(b, map, pos, r, now)) {
                return true;
            }
        }
        return false;
    }

    /** He beats the reactor alone; with no bot here able to, one asks the party for a way up there. */
    private static boolean beatOne(Bot b, MapleMap map, Point pos, long now, int id) {
        if (beat(b, map, pos, now, true, r -> r.getId() == id && r.getState() >= (id >= MUSIC_BOX && id <= UP_BOX ? 1 : 0))) {
            return true;
        }
        for (Bot o : BotRoster.on(map)) {
            if (o.bot != null && (o.opq.target != 0 || o.bot.getId() < b.bot.getId())) {
                return false;
            }
        }
        if (now >= b.opq.helpAt) {
            b.opq.helpAt = now + HELP_MS;
            BotKpq.say(b.bot, "cant reach that one, need haste or a tele mage");
        }
        return false;
    }

    // ---- the clouds, and the statue ----

    /** Twenty clouds beaten, their pieces laid in one pile before the light: Eak appears and lifts the party to the top, where the door is. */
    private static boolean clouds(Bot b, EventInstanceManager eim, Character lead, boolean boss, MapleMap map, Point pos, long now) {
        if (flag(eim, 0) == 1) {
            return boss && press(b, map, pos, map.getPortal("in00"), now);
        }
        if (BotTravel.npc(b.bot, EAK) != null) {
            return boss && talk(b, map, pos, now);
        }
        Reactor light = map.getReactorById(CLOUD_SPOT);
        BooleanSupplier source = () -> BotKpq.hunt(b, b.kpq, map, pos, now, i -> i == CLOUD, true) || beat(b, map, pos, now, false, r -> r.getId() == CLOUD_BOX);
        if (!boss) {
            return bring(b, lead, map, pos, now, CLOUD, CLOUDS_NEEDED, source, light.getPosition());
        }
        if (b.bot.getItemQuantity(CLOUD, false) >= CLOUDS_NEEDED) {
            return lay(b, map, pos, light, CLOUD, CLOUDS_NEEDED, now);
        }
        Point by = floorIn(b, map, pos, light.getArea(), 0.5);
        return takes(b, map, pos, now, CLOUD, CLOUDS_NEEDED, source) || by != null && go(b, map, pos, by, NPC_STOP_X, now) == UNDER_WAY || by != null;
    }

    /** The centre tower: a piece goes on its scar, the Grass of Life to the statue's foot; a bot leader then takes the next door, or with the statue whole Eak's way to the garden. */
    private static boolean centre(Bot b, EventInstanceManager eim, boolean boss, MapleMap map, Point pos, long now) {
        for (int item = PIECE; item < PIECE + PIECES; item++) {
            if (b.bot.getItemQuantity(item, false) > 0 && scar(map, item).getState() == 0) {
                return lay(b, map, pos, scar(map, item), item, 1, now);
            }
        }
        if (b.bot.getItemQuantity(GRASS, false) > 0) {
            return lay(b, map, pos, map.getReactorById(STATUE), GRASS, 1, now);
        }
        if (!boss) {
            return false;
        }
        boolean whole = true;
        for (int n = 1; n <= PIECES; n++) {
            if (!found(eim, n)) {
                return press(b, map, pos, map.getPortal("in0" + (n - 1)), now);
            }
            whole &= scar(map, PIECE + n - 1).getState() > 0;
        }
        return whole && flag(eim, 7) == -1 ? talk(b, map, pos, now) : byEak(b, map, pos);
    }

    // ---- the music hall ----

    /** The record of the day from its box up on a ledge, onto the player; then Eak's box. */
    private static boolean music(Bot b, EventInstanceManager eim, boolean boss, MapleMap map, Point pos, long now) {
        int st = flag(eim, 3);
        if (st == 0) {
            return boss && talk(b, map, pos, now);
        }
        if (st > 0) {
            return beatOne(b, map, pos, now, MUSIC_BOX) || boss && byEak(b, map, pos);
        }
        Reactor player = map.getReactorById(PLAYER);
        int day = player.getEventState(), lp = LP + day;
        if (b.bot.getItemQuantity(lp, false) > 0) {
            return lay(b, map, pos, player, lp, 1, now);
        }
        for (Character p : eim.getPlayers()) {
            if (p.getItemQuantity(lp, false) > 0) {
                return boss && byEak(b, map, pos);
            }
        }
        if (lies(map, lp)) {
            return BotKpq.hunt(b, b.kpq, map, pos, now, i -> i == lp, true) || boss && byEak(b, map, pos);
        }
        return beatOne(b, map, pos, now, LP_BOX + day) || boss && byEak(b, map, pos);
    }

    // ---- the sealed room ----

    private static int[] placed(EventInstanceManager eim, MapleMap map, boolean players) {
        int[] n = new int[map.getAreas().size()];
        for (Character p : eim.getPlayers()) {
            for (int a = 0; a < n.length; a++) {
                if (p.getMap() == map && (!players || !(p.getClient() instanceof BotClient)) && map.getArea(a).contains(p.getPosition())) {
                    n[a]++;
                }
            }
        }
        return n;
    }

    /** Three of the party spread over three platforms until Eak says it is right; the players already standing on one count, the bots fill up the rest. */
    private static boolean sealed(Bot b, EventInstanceManager eim, boolean boss, MapleMap map, Point pos, long now) {
        if (flag(eim, 4) == 1) {
            return beatOne(b, map, pos, now, SEALED_BOX) || boss && byEak(b, map, pos);
        }
        Shared sh = shared(eim);
        Integer mine;
        int[] want;
        boolean ready;
        synchronized (sh) {
            int[] on = placed(eim, map, false), fixed = placed(eim, map, true);
            if (sh.wrongs != eim.wrongEffects()) {
                if (sh.wrongs >= 0) {
                    boolean one = false;
                    for (int a = 0; a < on.length; a++) {
                        one |= Integer.toString(on[a]).equals(eim.getProperty("stage4_" + a)); // what Eak told the leader
                    }
                    sh.sealed.wrong(on, one);
                }
                sh.wrongs = eim.wrongEffects();
                sh.readyAt = 0;
            }
            want = sh.sealed.next(fixed);
            seat(sh, eim, map, want, fixed);
            mine = sh.seats.get(b.bot.getId());
            ready = want != null && java.util.Arrays.equals(on, want);
            sh.readyAt = !ready ? 0 : sh.readyAt == 0 ? now : sh.readyAt;
            ready &= now - sh.readyAt >= SETTLE_MS;
        }
        if (mine != null) {
            long same = sh.seats.entrySet().stream().filter(e -> e.getValue().equals(mine)).count(), before = sh.seats.entrySet().stream().filter(e -> e.getValue().equals(mine) && e.getKey() < b.bot.getId()).count();
            Point at = floorIn(b, map, pos, map.getArea(mine), (before + 1.0) / (same + 1));
            return at != null && (go(b, map, pos, at, STOP_X, now) != NO_WAY);
        }
        if (boss) {
            return ready || BotLpq.dialog(b.bot, EAK) ? talk(b, map, pos, now) : byEak(b, map, pos);
        }
        Portal door = map.getPortal("st00");
        return door != null && go(b, map, pos, door.getPosition(), NPC_STOP_X, now) != NO_WAY; // out of the way: one too many on a platform spoils the try
    }

    /** The bots' platforms for this try, the nearest to each; the leader only when the others are too few. Kept until the try or who is here changes. */
    private static void seat(Shared sh, EventInstanceManager eim, MapleMap map, int[] want, int[] fixed) {
        if (want == null) {
            sh.seats.clear();
            sh.seated = null;
            return;
        }
        int[] open = new int[want.length];
        int need = 0;
        for (int a = 0; a < want.length; a++) {
            need += open[a] = want[a] - fixed[a];
        }
        List<Character> bots = new ArrayList<>();
        for (Character p : eim.getPlayers()) {
            if (p.getClient() instanceof BotClient && p.getMap() == map && p.isAlive()) {
                bots.add(p);
            }
        }
        Character chief = eim.getLeader();
        if (bots.size() > need) {
            bots.remove(chief);
        }
        Set<Integer> ids = new HashSet<>();
        bots.forEach(p -> ids.add(p.getId()));
        if (java.util.Arrays.equals(sh.seated, open) && ids.containsAll(sh.seats.keySet())) {
            return;
        }
        sh.seated = open.clone();
        sh.seats.keySet().retainAll(ids);
        sh.seats.values().removeIf(a -> --open[a] < 0); // who stands right already stays
        for (int a = 0; a < open.length; a++) {
            Point mid = new Point((int) map.getArea(a).getCenterX(), (int) map.getArea(a).getCenterY());
            for (; open[a] > 0; open[a]--) {
                Character best = bots.stream().filter(p -> !sh.seats.containsKey(p.getId())).min(Comparator.comparingDouble(p -> p.getPosition().distance(mid))).orElse(null);
                if (best == null) {
                    return;
                }
                sh.seats.put(best.getId(), a);
            }
        }
    }

    // ---- portals that lead up or down ----

    private static final Map<Integer, Map<Integer, List<Portal>>> PORTAL_ROWS = new ConcurrentHashMap<>();

    /** The guessing portals of the map by row (the lounge's r4rp11.., the way up's rp011..), a row's from its first column. */
    static Map<Integer, List<Portal>> rows(MapleMap map) {
        return PORTAL_ROWS.computeIfAbsent(map.getId(), id -> {
            Map<Integer, List<Portal>> out = new TreeMap<>();
            for (Portal p : map.getPortals()) {
                int[] at = at(p.getName());
                if (at != null) {
                    out.computeIfAbsent(at[0], k -> new ArrayList<>()).add(p);
                }
            }
            out.values().forEach(l -> l.sort(Comparator.comparing(Portal::getName)));
            return out;
        });
    }

    /** {row, column} of a guessing portal, null for another portal. */
    static int[] at(String name) {
        if (!name.matches("rp\\d{3}|r4rp[12][123]")) {
            return null;
        }
        int n = Integer.parseInt(name.substring(name.startsWith("rp") ? 2 : 4));
        return new int[]{n / 10, n % 10};
    }

    /** One of these portals was used, by a bot or a player (party3_r4pt.js, party3_r6pt.js): the party saw whether it went up. */
    public static void portalUsed(EventInstanceManager eim, String name, boolean up) {
        int[] at = at(name);
        if (eim == null || at == null) {
            return;
        }
        Shared sh = shared(eim);
        synchronized (sh) {
            if (up) {
                sh.answer.put(key(name, at[0]), at[1]);
            } else {
                sh.wrong.computeIfAbsent(key(name, at[0]), k -> new HashSet<>()).add(at[1]);
            }
        }
    }

    private static int key(String name, int row) {
        return name.startsWith("rp") ? row : 100 + row;
    }

    /** The next row of guessing portals above him (or under his feet): through the column the party knows, else one no one tried yet. False when he cannot get to it. */
    private static boolean riddle(Bot b, EventInstanceManager eim, MapleMap map, Point pos, long now) {
        List<Portal> row = null;
        for (List<Portal> r : rows(map).values()) {
            if (r.get(0).getPosition().y <= pos.y + BotTravel.REACH_Y) {
                row = r;
                break;
            }
        }
        if (row == null) {
            return false;
        }
        String first = row.get(0).getName();
        int key = key(first, at(first)[0]), col = b.opq.col;
        Shared sh = shared(eim);
        synchronized (sh) {
            Integer known = sh.answer.get(key);
            Set<Integer> bad = sh.wrong.getOrDefault(key, Set.of());
            if (known != null) {
                col = known;
            } else if (col < 1 || col > row.size() || bad.contains(col) || b.opq.room != -key) {
                int[] tries = new int[row.size() + 1];
                for (Bot o : BotRoster.on(map)) {
                    if (o != b && o.opq.room == -key && o.opq.col <= row.size()) {
                        tries[Math.max(0, o.opq.col)]++;
                    }
                }
                col = 0;
                for (int j = 0; j < row.size(); j++) {
                    int i = (b.bot.getId() + j) % row.size() + 1;
                    if (!bad.contains(i) && (col == 0 || tries[i] < tries[col])) {
                        col = i;
                    }
                }
                col = Math.max(1, col);
            }
            b.opq.room = -key;
            b.opq.col = col;
        }
        if (b.move.inMotion()) {
            return true;
        }
        Portal p = row.get(col - 1);
        Point at = p.getPosition(), floor = BotNav.of(map).groundNear(at.x, at.y, BotTravel.REACH_Y);
        int k = go(b, map, pos, floor == null ? at : floor, PRESS_X, now);
        if (k == THERE && now >= b.lpq.pressAt) {
            b.lpq.pressAt = now + PRESS_GAP_MS;
            b.move.enter(p);
        }
        return k != NO_WAY;
    }

    // ---- the lounge ----

    private static boolean done(MapleMap m) {
        if (lies(m, LOUNGE_SHARD) || m.getAllMonsters().stream().anyMatch(Monster::isAlive)) {
            return false;
        }
        for (MapObject o : m.getReactors()) {
            if (stands(o, r -> r.getId() == LOUNGE_BOX)) {
                return false;
            }
        }
        return true;
    }

    /** He gets to this door: on foot and by leaps, or to the guessing portals and on from where they lead. */
    private static boolean opens(Bot b, MapleMap map, BotNav nav, int here, Portal door) {
        int at = nav.platformAt(door.getPosition());
        Portal over = map.getPortal("success"); // where the guessing portals lead (party3_r4pt.js)
        return reaches(b, map, nav, here, at) || over != null && reaches(b, map, nav, here, nav.platformAt(rows(map).get(1).get(0).getPosition()))
                && reaches(b, map, nav, nav.platformAt(over.getPosition()), at);
    }

    /** In the lounge: to the side room that is not done yet and has the fewest of the party in it, the high ones first for who gets up there. */
    private static boolean lounge(Bot b, EventInstanceManager eim, MapleMap map, Point pos, long now) {
        if (b.move.inMotion()) {
            return true;
        }
        BotNav nav = BotNav.of(map);
        int here = nav.platformOf(b.body.phys, pos);
        if (here < 0) {
            return true;
        }
        Run run = b.opq;
        if (run.room <= 0 || done(eim.getMapInstance(run.room))) {
            int held = run.room, best = 0, bestN = Integer.MAX_VALUE;
            for (int i = 0; i < 4; i++) {
                int id = LOUNGE + 1 + i, n = i == 3 ? 1 : 0;
                if (done(eim.getMapInstance(id))) {
                    continue;
                }
                for (Character p : eim.getPlayers()) {
                    Bot o = BotRoster.BOTS.get(p.getId());
                    n += o != b && (o != null ? o.opq.room == id : p.getMapId() == id) ? 2 : 0;
                }
                if (n < bestN && opens(b, map, nav, here, map.getPortal("in0" + i))) {
                    best = id;
                    bestN = n;
                }
            }
            if (best == 0) {
                run.room = Math.min(held, 0);
                return false;
            }
            run.room = best;
        }
        int room = run.room;
        Portal door = map.getPortal("in0" + (room - LOUNGE - 1));
        if (reaches(b, map, nav, here, nav.platformAt(door.getPosition()))) {
            return press(b, map, pos, door, now);
        }
        boolean on = riddle(b, eim, map, pos, now);
        run.room = room;
        if (!on) {
            run.room = 0;
        }
        return on;
    }

    private static boolean sideRoom(Bot b, MapleMap map, Point pos, long now) {
        return BotKpq.hunt(b, b.kpq, map, pos, now, i -> i == LOUNGE_SHARD, true) || beat(b, map, pos, now, false, r -> r.getId() == LOUNGE_BOX) || press(b, map, pos, map.getPortal("out00"), now);
    }

    // ---- on the way up ----

    private static int[] levers(MapleMap map) {
        int[] on = new int[5];
        for (int i = 0; i < 5; i++) {
            Reactor r = map.getReactorByName("" + (i + 1));
            on[i] = r != null && r.getState() > 0 ? 1 : 0;
        }
        return on;
    }

    /** Up the sixteen rows of portals, two of the five levers pushed at the top, Eak's word at the bottom; a bot leader waits down there, with a real one a bot does, for the box. */
    private static boolean wayUp(Bot b, EventInstanceManager eim, boolean boss, MapleMap map, Point pos, long now) {
        if (flag(eim, 6) == 1) {
            return beatOne(b, map, pos, now, UP_BOX) || boss && byEak(b, map, pos);
        }
        Shared sh = shared(eim);
        int[] want;
        boolean set, ready;
        synchronized (sh) {
            int[] on = levers(map);
            if (sh.wrongs != eim.wrongEffects()) {
                if (sh.wrongs >= 0 && eim.getProperty("stage6_c") != null) {
                    String answer = eim.getProperty("stage6_c");
                    boolean one = false;
                    for (int i = 0; i < 5; i++) {
                        one |= on[i] == 1 && answer.charAt(i) == '1'; // what Eak told the leader
                    }
                    sh.levers.wrong(on, one);
                }
                sh.wrongs = eim.wrongEffects();
                sh.told = false;
            }
            want = sh.levers.next(new int[5]);
            set = java.util.Arrays.equals(on, want);
            sh.readyAt = !set ? 0 : sh.readyAt == 0 ? now : sh.readyAt;
            ready = set && now - sh.readyAt >= SETTLE_MS;
        }
        if (boss) {
            return ready || BotLpq.dialog(b.bot, EAK) ? talk(b, map, pos, now) : byEak(b, map, pos);
        }
        if (!(eim.getLeader().getClient() instanceof BotClient) && BotRoster.on(map).stream().filter(o -> o.bot != null && o.bot.getEventInstance() == eim).count() > 1
                && BotRoster.on(map).stream().filter(o -> o.bot != null && o.bot.getEventInstance() == eim).noneMatch(o -> o.bot.getId() < b.bot.getId())) {
            return byEak(b, map, pos);
        }
        if (b.move.inMotion()) {
            return true;
        }
        BotNav nav = BotNav.of(map);
        int here = nav.platformOf(b.body.phys, pos), top = nav.platformAt(nav.floorBelow(map.getPortal("sp") == null ? 0 : map.getPortal("pt03").getPosition().x, map.getReactorByName("1").getPosition().y));
        if (here < 0) {
            return true;
        }
        if (here != top && !nav.bfs(here).containsKey(top)) {
            return BotLpqReach.can(b, map, here, top) ? go(b, map, pos, nav.plats.get(top).centre(), NPC_STOP_X, now) == UNDER_WAY : riddle(b, eim, map, pos, now);
        }
        if (!set) {
            int[] w = want;
            return beat(b, map, pos, now, true, r -> r.getId() == LEVER && (r.getState() > 0 ? 1 : 0) != w[Integer.parseInt(r.getName()) - 1]) || here == top
                    || go(b, map, pos, nav.plats.get(top).centre(), NPC_STOP_X, now) == UNDER_WAY;
        }
        synchronized (sh) {
            if (ready && !sh.told) {
                sh.told = true;
                BotKpq.say(b.bot, "levers set, check");
            }
        }
        return true;
    }

    // ---- the garden ----

    private static boolean pot(Reactor r) {
        return r.getId() == SEED_POT || r.getId() == SEED_POT2;
    }

    /** The pots nothing grows in and no seed lies at, the nearest first. */
    private static List<Reactor> openPots(MapleMap map, Point pos) {
        List<Reactor> pots = new ArrayList<>();
        for (MapObject o : map.getReactors()) {
            if (stands(o, r -> pot(r) && r.getState() == 0)) {
                pots.add((Reactor) o);
            }
        }
        pots.removeIf(r -> {
            Rectangle area = r.getArea();
            for (MapObject o : map.getMapObjects()) {
                if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == SEED && it.isPlayerDrop() && area.contains(it.getPosition())) {
                    return true;
                }
            }
            return false;
        });
        pots.sort(Comparator.comparingDouble(r -> r.getPosition().distance(pos)));
        return pots;
    }

    /** What the hunt leaves, for it only walks: the nearest mob or wanted item on a floor he gets to by a hop. He goes there. */
    private static boolean further(Bot b, MapleMap map, Point pos, long now, IntPredicate want) {
        if (b.move.inMotion()) {
            return true;
        }
        BotNav nav = BotNav.of(map);
        int here = nav.platformOf(b.body.phys, pos);
        List<Point> spots = new ArrayList<>();
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof Monster m && m.isAlive() || o instanceof MapItem it && !it.isPickedUp() && it.getDropper() != b.bot && want.test(it.getItemId())) {
                spots.add(o.getPosition());
            }
        }
        spots.sort(Comparator.comparingDouble(p -> p.distance(pos)));
        for (Point p : spots) {
            int plat = nav.platformAt(p);
            if (plat != here && reaches(b, map, nav, here, plat)) {
                Point g = nav.groundNear(p.x, nav.plats.get(plat).y(), 40);
                return go(b, map, pos, g == null ? nav.plats.get(plat).centre() : g, NPC_STOP_X, now) == UNDER_WAY;
            }
        }
        return false;
    }

    /** Seeds into the pots until Papa Pixie comes; his root into the blooming pot, that broken, and the Grass of Life with the leader through the door. */
    private static boolean garden(Bot b, Character lead, boolean boss, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (c.getItemQuantity(GRASS, false) > 0) {
            return boss ? press(b, map, pos, map.getPortal("in00"), now) : BotKpq.deliver(b, b.kpq, lead, map, pos, GRASS, 1, now);
        }
        Reactor bloom = map.getReactorById(POT);
        if (c.getItemQuantity(ROOT, false) > 0 && bloom.getState() == 0) {
            return lay(b, map, pos, bloom, ROOT, 1, now);
        }
        boolean pixie = bloom.getState() > 0 || lies(map, ROOT) || map.getAllMonsters().stream().anyMatch(m -> m.getId() == PAPA_PIXIE && m.isAlive())
                || b.bot.getEventInstance().getPlayers().stream().anyMatch(p -> p.getItemQuantity(ROOT, false) > 0);
        if (boss) {
            MapItem grass = BotLpq.dropped(b, map, pos, GRASS);
            if (grass != null) {
                b.engage.fight(map, pos, now, null, grass, true);
                return true;
            }
        }
        List<Reactor> open = b.move.inMotion() || pixie || lies(map, FUSE) ? List.of() : openPots(map, pos);
        Reactor at = open.stream().filter(r -> floorIn(b, map, pos, r.getArea(), 0.5) != null).findFirst().orElse(null);
        if (!open.isEmpty() && c.getItemQuantity(SEED, false) > 0) {
            return at != null ? lay(b, map, pos, at, SEED, 1, now) : BotKpq.drop(b, b.kpq, SEED, 1, now); // none he gets to: the seed for who does
        }
        if (bloom.getState() > 0 && beat(b, map, pos, now, false, r -> r.getId() == POT && r.getState() > 0)) {
            return true;
        }
        IntPredicate want = i -> i == ROOT || i == GRASS || i == SEED && at != null;
        return BotKpq.hunt(b, b.kpq, map, pos, now, want, true) || further(b, map, pos, now, want) || boss && byEak(b, map, pos);
    }

    // ---- Minerva ----

    /** She is free. With a real leader still in the tower he stays with them (the bonus rooms); else "yes, I want to leave". */
    private static boolean saved(Bot b, Character lead, MapleMap map, Point pos, long now) {
        if (lead != null && lead != b.bot && !(lead.getClient() instanceof BotClient) && pqMap(lead.getMapId()) && lead.getMapId() != PRIZE) {
            return false;
        }
        if (map.getId() != CENTRE) {
            return press(b, map, pos, map.getPortal("st00"), now);
        }
        return BotLpq.dialog(b.bot, MINERVA) ? BotHpq.next(b, now) : BotKpq.talk(b, b.kpq, MINERVA, map, pos, now);
    }

    /** Her thanks (OrbisPqReward), then home to the lobby. A bag too full for it: he gives up after a few tries. */
    private static boolean prize(Bot b, MapleMap map, Point pos, long now) {
        if (BotLpq.dialog(b.bot, MINERVA)) {
            return BotHpq.next(b, now);
        }
        if (b.opq.prizeTries >= PRIZE_TRIES) {
            return false;
        }
        long was = b.kpq.talkAt;
        boolean talking = BotKpq.talk(b, b.kpq, MINERVA, map, pos, now);
        if (b.kpq.talkAt != was) {
            b.opq.prizeTries++;
        }
        return talking;
    }
}
