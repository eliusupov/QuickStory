package server.bot.party;

import client.BuffStat;
import client.Character;
import net.server.channel.handlers.MesoDropHandler;
import scripting.event.EventInstanceManager;
import scripting.npc.NPCScriptManager;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.bot.fight.BotAttack;
import server.bot.fight.BotEngage;
import server.bot.fight.BotFight;
import server.bot.fight.BotRanged;
import server.bot.life.BotTravel;
import server.bot.move.BotBody;
import server.bot.move.BotNav;
import server.bot.physics.BotPhysics;
import server.bot.shop.BotPotion;
import server.life.Monster;
import server.life.NPC;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapleMap;
import server.maps.Portal;
import server.maps.Reactor;

import java.awt.Point;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ludibrium PQ (Dimensional Schism, LudiPQ.js) for a bot of the party, under a real leader or a bot one (BotLpqLead); a bot that is the event's
 * leader plays the leader's part (waits by the stage's balloon for the passes, hands them in). Maps, items, reactors and pass counts are the
 * scripts'; the job duties are the players' ones: magic for the Shadow Eyes, Teleport up to the high rooms, Dark Sight past the golems, a long
 * shot at the ledge Ratz. Stage 6's boxes and the rooms done are learnt in the run, by trying, by watching the others and by the coins they drop.
 */
public final class BotLpq {
    public static final int STAGE_SIX = 922010600;
    static final int TOWN = 221024500, FIRST = 922010100, TRAP = 922010201, BONUS = 922011000, PRIZE = 922011100; // LudiPQ.js, 2200002.js, 2040045.js
    static final int ENTRY = 2040034, ARTURO = 2040035, BONUS_EXIT = 2040045, STAGE_NPC = 2040036; // stage n's balloon: STAGE_NPC + n - 1 (scripts/npc)
    public static final int PASS = 4001022, KEY = 4001023, LURE = 4001156; // LudiPQ.js setEventExclusives; 4001156: the stage 7 Ratz drop, 2201002's item
    static final int BOX = 2202003, TRAP_BOX = 2200002, OCTO_BOX = 2201001, BONUS_BOX = 2202004; // scripts/reactor
    static final int MIN_LEVEL = 35, MAX_LEVEL = 50; // LudiPQ.js minLevel; owner: the bots who wait for it are the levels a run is made of
    static final int DARK_SIGHT = 4001003, NW_DARK_SIGHT = 14001003;
    private static final int RATZ = 9300006; // stage 1 and 9's mob (Mob.wz)
    // Behaviour constants, not game formulas:
    private static final int LOBBY_PCT = 10, LOBBY_CAP = 24, BRANCH_SHARE = 4; // owner: 2-3 parties of 6 always there (floor 18 of 24); one branch fills at most a quarter of it (owner: varied jobs)
    private static final int MARK_MESOS = 10; // MesoDropHandler: the least mesos a player can drop, the marker coin
    private static final int MARK_NEAR_X = 30, MARK_NEAR_Y = 60, PRESS_X = 15, EDGE = 6, SHOT_EDGE = 14; // SHOT_EDGE: he slides 11 px more once he lets the key go
    private static final int GOLEM_NEAR_PX = 300; // Dark Sight before an invincible mob is this near
    private static final long PRESS_GAP_MS = 1500, BONUS_STAY_MS = 40_000;
    private static final int PRIZE_TRIES = 3;
    public static final BotKpq.Pq LOBBY = new BotKpq.Pq("lpq", TOWN, ENTRY, RATZ, MIN_LEVEL, MAX_LEVEL, LOBBY_PCT, LOBBY_CAP, ConcurrentHashMap.newKeySet());

    private BotLpq() {
    }

    /** The bot's own state in the quest (beside BotKpq.Run, which hunts, talks and delivers). */
    public static final class Run {
        int map;
        int room;               // stage 4 / 5: the room he took
        BotLpqReach.Ctl hop;    // the leap under way
        long hopAt;
        int box = -1;           // stage 6: the box of his row he goes for
        long pressAt;
        int shot;               // the ledge mob he shoots
        Point shotSpot;
        boolean shotJump;
        final Map<Integer, Point> noShot = new HashMap<>(); // mob -> where it stood when no spot of his reached it
        int prizeTries;
        boolean said;
    }

    /** What the party learns in one run: rooms taken, stage 6's boxes. */
    static final class Shared {
        final Map<Integer, Integer> roomOf = new ConcurrentHashMap<>(); // bot -> the room he took
        final Map<Integer, Integer> answer = new HashMap<>();          // stage 6 row -> its box
        final Map<Integer, Set<Integer>> wrong = new HashMap<>();      // stage 6 row -> boxes that sent someone down
    }

    private static final Map<EventInstanceManager, Shared> SHARED = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile int[] need;

    static Shared shared(EventInstanceManager eim) {
        synchronized (SHARED) {
            return SHARED.computeIfAbsent(eim, k -> new Shared());
        }
    }

    /** Stage of a map of the quest: 1-9 (a room counts as its stage), 10 the bonus, 11 Arturo's; 0 none. */
    public static int stage(int mapId) {
        return mapId < FIRST || mapId > PRIZE ? 0 : (mapId - FIRST) / 100 + 1;
    }

    public static boolean room(int mapId) {
        return stage(mapId) > 0 && mapId % 100 != 0;
    }

    /** A pass, the key or the Ratz' lure: the party's, not one player's. */
    public static boolean pqItem(int itemId) {
        return itemId == PASS || itemId == KEY || itemId == LURE;
    }

    /** Passes the balloon of each stage asks for (scripts/npc: haveItem(4001022, n)); 0 where it asks for none. */
    static int need(int stage) {
        int[] n = need;
        if (n == null) {
            n = new int[10];
            for (int s = 1; s <= 9; s++) {
                try {
                    Matcher m = Pattern.compile("haveItem\\(" + PASS + ", (\\d+)\\)").matcher(Files.readString(Path.of("scripts", "npc", (STAGE_NPC + s - 1) + ".js")));
                    n[s] = m.find() ? Integer.parseInt(m.group(1)) : 0;
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
            need = n;
        }
        return stage >= 1 && stage <= 9 ? n[stage] : 0;
    }

    static int branch(int job) {
        return job % 1000 / 100;
    }

    static boolean magic(Character c) {
        return branch(c.getJob().getId()) == 2;
    }

    static boolean darkSight(Character c) {
        return darkSightId(c) != 0;
    }

    /** The Dark Sight he has (Rogue's or Night Walker's), 0 without. */
    static int darkSightId(Character c) {
        return c.getSkillLevel(DARK_SIGHT) > 0 ? DARK_SIGHT : c.getSkillLevel(NW_DARK_SIGHT) > 0 ? NW_DARK_SIGHT : 0;
    }

    /** Owner: the lobby's bots are of varied jobs so a player has a choice: one branch fills at most a quarter of it. */
    public static BotKpq.Lobby wanted(Character c, Random rnd) {
        return wanted(c, rnd, LOBBY);
    }

    static BotKpq.Lobby wanted(Character c, Random rnd, BotKpq.Pq pq) {
        int br = branch(c.getJob().getId()), same = 0;
        for (int id : pq.members()) {
            Bot o = BotRoster.BOTS.get(id);
            if (o != null && o.bot != null && branch(o.bot.getJob().getId()) == br) {
                same++;
            }
        }
        return same * BRANCH_SHARE >= pq.cap() ? null : BotKpq.wanted(c, rnd, pq);
    }

    static void arrived(Run run, int mapId) {
        if (run.map != mapId) {
            run.map = mapId;
            run.hop = null;
            run.box = -1;
            run.shot = 0;
            run.shotSpot = null;
            run.noShot.clear();
            run.said = false;
        }
    }

    /** True when he is busy with the quest this tick; false: he plays on as a party member who follows the leader. */
    public static boolean tick(Bot b, Point pos, long now) {
        Character c = b.bot;
        MapleMap map = c.getMap();
        int st = stage(map.getId());
        EventInstanceManager eim = c.getEventInstance();
        if (st == 0 || eim == null || !c.isAlive() || b.body == null || BotKpqPuzzle.of(map.getId()) != null && eim.getProperty("8stageclear") == null && !eim.isEventLeader(c)) {
            return false;
        }
        BotKpq.Run run = b.kpq;
        run.hunt = false;
        BotKpq.arrived(run, map.getId());
        arrived(b.lpq, map.getId());
        if (BotLpqReach.hopping(b, now)) {
            return true;
        }
        if (eim.isEventLeader(c)) {
            return lead(b, eim, map, pos, now, st);
        }
        return member(b, eim, eim.getLeader(), map, pos, now, st);
    }

    // ---- a member ----

    private static boolean member(Bot b, EventInstanceManager eim, Character lead, MapleMap map, Point pos, long now, int st) {
        BotKpq.Run run = b.kpq;
        int id = map.getId();
        if (st == 10) {
            return bonus(b, map, pos, now);
        }
        if (st == 11) {
            return prize(b, map, pos, now);
        }
        if (st == 6) {
            return climb(b, eim, map, pos, now);
        }
        if (id == TRAP) {
            return trap(b, map, pos, now);
        }
        if (room(id)) {
            return inRoom(b, map, pos, now, st);
        }
        if (eim.getProperty(st + "stageclear") != null) {
            return false;
        }
        boolean withLead = lead != null && lead.getMap() == map;
        return switch (st) {
            case 1, 2, 3, 7 -> bring(b, lead, map, pos, now, PASS, need(st), () -> gather(b, map, pos, now, st));
            case 4, 5 -> rooms(b, eim, lead, map, pos, now, st);
            case 9 -> withLead && (lead.getItemQuantity(KEY, false) > 0 || lying(map, KEY) > 0) ? false
                    : bring(b, lead, map, pos, now, KEY, 1, () -> gather(b, map, pos, now, st));
            default -> false;
        };
    }

    /** The stage's work, a member's and the leader's alike: its mobs, boxes and ledge Ratz. False: nothing to do now. */
    private static boolean gather(Bot b, MapleMap map, Point pos, long now, int st) {
        BotKpq.Run run = b.kpq;
        return switch (st) {
            case 1 -> BotKpq.hunt(b, run, map, pos, now, i -> i == PASS, false);
            case 2 -> BotKpq.hunt(b, run, map, pos, now, i -> i == PASS, true)
                    || boxes(b, map, pos, now, r -> r == BOX) || boxes(b, map, pos, now, r -> r == TRAP_BOX); // the trap box last: it sends the whole map into its room
            case 3 -> BotKpq.hunt(b, run, map, pos, now, i -> i == PASS, true) || boxes(b, map, pos, now, r -> r == OCTO_BOX);
            case 7 -> snipe(b, map, pos, now) || BotKpq.hunt(b, run, map, pos, now, i -> i == PASS, false);
            case 9 -> snipe(b, map, pos, now) || BotKpq.hunt(b, run, map, pos, now, i -> i == KEY, true);
            default -> false;
        };
    }

    /** The item goes to the leader's feet until he has what the balloon asks for; else `source` gets more; with nothing to get he waits by the leader holding it. */
    static boolean bring(Bot b, Character lead, MapleMap map, Point pos, long now, int item, int need, BooleanSupplier source) {
        boolean withLead = lead != null && lead.getMap() == map;
        int has = withLead ? lead.getItemQuantity(item, false) + lying(map, item) : 0;
        boolean holding = b.bot.getItemQuantity(item, false) > 0 && (!withLead || has < need && BotKpq.gathered(b, lead, map, item, need));
        if (holding && withLead && BotKpq.deliver(b, b.kpq, lead, map, pos, item, Integer.MAX_VALUE, now)) {
            return true;
        }
        if ((!withLead || has < need) && source.getAsBoolean()) {
            return true;
        }
        return holding && withLead && BotKpq.deliver(b, b.kpq, lead, map, pos, item, Integer.MAX_VALUE, now);
    }

    /** How many of the item players dropped lie on the map (at the leader's feet). */
    static int lying(MapleMap map, int item) {
        int n = 0;
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == item && it.isPlayerDrop()) {
                n += it.getItem().getQuantity();
            }
        }
        return n;
    }

    // ---- boxes ----

    /** The nearest standing box of these reactors no teammate beats, one he can get to; he goes and beats it. False when there is none. */
    static boolean boxes(Bot b, MapleMap map, Point pos, long now, IntPredicate ids) {
        BotNav nav = BotNav.of(map);
        if (nav == null) {
            return false;
        }
        Set<Integer> taken = new HashSet<>();
        for (Bot o : BotRoster.on(map)) {
            if (o != b && o.bot != null && o.bot.getMap() == map) {
                taken.add(o.kpq.bushOid);
            }
        }
        int here = nav.platformOf(b.body.phys, pos);
        Reactor best = null;
        double bestD = Double.MAX_VALUE;
        for (MapObject o : map.getReactors()) {
            if (o instanceof Reactor r && ids.test(r.getId()) && r.isAlive() && r.isActive()) {
                int p = nav.platformAt(r.getPosition());
                if (p < 0 || here < 0 || p != here && !nav.bfs(here).containsKey(p) && !BotLpqReach.can(b, map, here, p)) {
                    continue;
                }
                double d = r.getPosition().distance(pos) + (taken.contains(r.getObjectId()) ? 1_000_000 : 0);
                if (d < bestD) {
                    best = r;
                    bestD = d;
                }
            }
        }
        b.kpq.bushOid = best == null ? 0 : best.getObjectId();
        if (best == null) {
            return false;
        }
        if (nav.platformOf(b.body.phys, pos) != nav.platformAt(best.getPosition()) && BotLpqReach.toward(b, map, pos, best.getPosition(), now)) {
            return true;
        }
        return BotHpq.hit(b, b.kpq, map, pos, best, now);
    }

    /** Stage 2's trap room: its boxes and passes, then out at the top. */
    private static boolean trap(Bot b, MapleMap map, Point pos, long now) {
        return BotKpq.hunt(b, b.kpq, map, pos, now, i -> i == PASS, true) || boxes(b, map, pos, now, r -> r == BOX) || out(b, map, pos, now);
    }

    /** Through the room's way out he can get to (out00, out01). */
    private static boolean out(Bot b, MapleMap map, Point pos, long now) {
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformOf(b.body.phys, pos);
        Portal best = null;
        for (Portal p : map.getPortals()) {
            if (p.getName().startsWith("out") && here >= 0 && (nav.platformAt(p.getPosition()) == here || BotLpqReach.can(b, map, here, nav.platformAt(p.getPosition())))
                    && (best == null || p.getPosition().distance(pos) < best.getPosition().distance(pos))) {
                best = p;
            }
        }
        return best != null && press(b, map, pos, best, now);
    }

    /** Walks (leaps) to the portal and presses up at it. */
    static boolean press(Bot b, MapleMap map, Point pos, Portal p, long now) {
        Point at = p.getPosition();
        if (Math.abs(pos.x - at.x) > PRESS_X || Math.abs(pos.y - at.y) > BotTravel.REACH_Y) {
            BotNav nav = BotNav.of(map);
            Point g = nav == null ? at : nav.groundNear(at.x, at.y, BotTravel.REACH_Y);
            return BotLpqReach.toward(b, map, pos, g != null ? g : at, now) || b.move.inMotion() || b.move.go(map, pos, at, PRESS_X / 2) || !b.move.noWay;
        }
        if (b.move.inMotion()) {
            return true;
        }
        if (now >= b.lpq.pressAt) {
            b.lpq.pressAt = now + PRESS_GAP_MS;
            b.move.enter(p);
        }
        return true;
    }

    // ---- stages 4 and 5: the rooms ----

    record Room(String portal, Point at, int map) {
    }

    static List<Room> rooms(MapleMap stage) {
        List<Room> out = new ArrayList<>();
        for (Portal p : stage.getPortals()) {
            if (p.getName().matches("in0\\d") && p.getTargetMapId() != 999999999) {
                out.add(new Room(p.getName(), p.getPosition(), p.getTargetMapId()));
            }
        }
        out.sort(Comparator.comparing(Room::portal));
        return out;
    }

    /** Nothing left in the room: no mob of the stage alive (4), no box standing (5), no pass lying. */
    static boolean done(EventInstanceManager eim, int roomMap, int st) {
        MapleMap m = eim.getMapInstance(roomMap);
        if (anyPass(m)) {
            return false;
        }
        if (st == 4) {
            return m.getAllMonsters().stream().noneMatch(Monster::isAlive);
        }
        for (MapObject o : m.getReactors()) {
            if (o instanceof Reactor r && r.getId() == BOX && r.isAlive() && r.isActive()) {
                return false;
            }
        }
        return true;
    }

    private static boolean anyPass(MapleMap m) {
        for (MapObject o : m.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == PASS) {
                return true;
            }
        }
        return false;
    }

    /** Whether the room is one for him: stage 4 by the room mob's weaker defence (magic or weapon); stage 5 when he can get onto every box ledge and past its golems. */
    static boolean fits(Bot b, EventInstanceManager eim, Room room, int st) {
        MapleMap m = eim.getMapInstance(room.map());
        if (st == 4) {
            for (Monster mob : m.getAllMonsters()) {
                if (mob.isAlive()) {
                    return magic(b.bot) == mob.getStats().getMDDamage() < mob.getStats().getPDDamage();
                }
            }
            return false;
        }
        if (golems(m) && !darkSight(b.bot)) {
            return false;
        }
        BotNav nav = BotNav.of(m);
        Portal in = m.getPortal("st00");
        int start = nav == null || in == null ? -1 : nav.platformAt(in.getPosition());
        if (start < 0) {
            return false;
        }
        for (MapObject o : m.getReactors()) {
            if (o instanceof Reactor r && r.getId() == BOX && r.isAlive() && r.isActive()) {
                int p = nav.platformAt(r.getPosition());
                if (p != start && !nav.bfs(start).containsKey(p) && !BotLpqReach.can(b, m, start, p)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** A room only some can do (a mage's, a thief's): its takers go there first. */
    static int special(Bot b, EventInstanceManager eim, Room room, int st, MapleMap stage) {
        if (st == 4) {
            return 0;
        }
        MapleMap m = eim.getMapInstance(room.map());
        BotNav nav = BotNav.of(stage);
        int s = golems(m) ? 2 : 0;
        int p = nav == null ? -1 : nav.platformAt(room.at());
        Portal st00 = stage.getPortal("st00");
        int from = nav == null || st00 == null ? -1 : nav.platformAt(st00.getPosition());
        if (p >= 0 && from >= 0 && p != from && !nav.bfs(from).containsKey(p)) {
            s += 1; // the way in needs more than a walk (in01: Teleport up)
        }
        return s;
    }

    static boolean golems(MapleMap m) {
        for (Monster mob : m.getAllMonsters()) {
            if (mob.isAlive() && BotFight.mob(mob.getId())[1] != 0) {
                return true;
            }
        }
        return false;
    }

    /** Stages 4 and 5 on the stage map: the passes he holds to the leader, then a room nobody took that fits him, its number in party chat, in through its portal. */
    private static boolean rooms(Bot b, EventInstanceManager eim, Character lead, MapleMap map, Point pos, long now, int st) {
        Run lr = b.lpq;
        Shared sh = shared(eim);
        if (b.bot.getItemQuantity(PASS, false) > 0 && lead != null && lead.getMap() == map && BotKpq.gathered(b, lead, map, PASS, need(st))) {
            return BotKpq.deliver(b, b.kpq, lead, map, pos, PASS, Integer.MAX_VALUE, now);
        }
        List<Room> rooms = rooms(map);
        Room mine = null;
        for (Room r : rooms) {
            if (r.map() == lr.room && !done(eim, r.map(), st)) {
                mine = r;
            }
        }
        if (mine == null) {
            lr.room = 0;
            sh.roomOf.remove(b.bot.getId());
            Set<Integer> taken = new HashSet<>();
            sh.roomOf.forEach((bot, room) -> {
                Bot o = BotRoster.BOTS.get(bot);
                if (o != null && o.bot != null && o.bot.isAlive() && o.bot.getEventInstance() == eim) {
                    taken.add(room);
                }
            });
            int best = -1;
            for (Room r : rooms) {
                boolean fit = fits(b, eim, r, st);
                if (!taken.contains(r.map()) && !done(eim, r.map(), st) && !marked(map, r.at()) && (fit || st == 4)) { // stage 4: a room of the other damage type is slower, still better than standing by the leader
                    int s = special(b, eim, r, st, map) + (fit ? 1 : 0);
                    if (s > best) {
                        best = s;
                        mine = r;
                    }
                }
            }
            for (Room r : rooms) { // every room taken: he helps in one not done yet rather than trail the leader
                if (mine == null && taken.contains(r.map()) && !done(eim, r.map(), st) && (st == 4 || fits(b, eim, r, st))) {
                    mine = r;
                }
            }
            if (mine == null) {
                return false;
            }
            lr.room = mine.map();
            sh.roomOf.put(b.bot.getId(), mine.map());
            BotKpq.say(b.bot, mine.portal().substring(3).replaceFirst("^0", "")); // "1".."6": the room he takes, as players call it
        }
        golemGuard(b, map, pos, now);
        Portal p = map.getPortal(mine.portal());
        if (p != null && b.body.phys.onGround() && Math.abs(pos.x - p.getPosition().x) <= PRESS_X && Math.abs(pos.y - p.getPosition().y) <= BotTravel.REACH_Y
                && !marked(map, p.getPosition()) && b.bot.getMeso() >= MARK_MESOS && now >= lr.pressAt) { // going in he leaves the door's coin, as players mark a room taken
            lr.pressAt = now + PRESS_GAP_MS / 3;
            coin(b, now);
            return true;
        }
        return p != null && press(b, map, pos, p, now);
    }

    /** In a room: its mobs (4) or boxes (5), the passes, then out. */
    private static boolean inRoom(Bot b, MapleMap map, Point pos, long now, int st) {
        if (!boxHere(b, map, pos)) { // a swing ends Dark Sight: on a golem-free floor he breaks its boxes in the open, and hides again before he moves on
            golemGuard(b, map, pos, now);
        }
        if (BotKpq.hunt(b, b.kpq, map, pos, now, i -> i == PASS, true)) {
            return true;
        }
        if (st == 5 && boxes(b, map, pos, now, r -> r == BOX)) {
            return true;
        }
        return out(b, map, pos, now);
    }

    /** A standing box on his own floor, and no golem on it. */
    private static boolean boxHere(Bot b, MapleMap map, Point pos) {
        BotNav nav = BotNav.of(map);
        if (nav == null || b.body == null || !b.body.phys.onGround()) {
            return false;
        }
        int here = nav.platformOf(b.body.phys, pos);
        boolean box = false;
        for (MapObject o : map.getReactors()) {
            box |= o instanceof Reactor r && r.getId() == BOX && r.isAlive() && r.isActive() && nav.platformAt(r.getPosition()) == here;
        }
        if (!box) {
            return false;
        }
        for (Monster m : map.getAllMonsters()) {
            if (m.isAlive() && BotFight.mob(m.getId())[1] != 0 && nav.platformAt(m.getPosition()) == here) {
                return false;
            }
        }
        return true;
    }

    private static final int GUARD_AFTER_MS = 3000; // behaviour

    /** Dark Sight up while an invincible mob (the golems) is near and he has it: they cannot touch him then. */
    private static void golemGuard(Bot b, MapleMap map, Point pos, long now) {
        if (!darkSight(b.bot) || b.bot.getBuffedValue(BuffStat.DARKSIGHT) != null || now - b.stats.dealtAt < GUARD_AFTER_MS) { // fighting a mob he stays out of it: every swing would end it again
            return;
        }
        for (Monster m : map.getAllMonsters()) {
            if (m.isAlive() && BotFight.mob(m.getId())[1] != 0 && m.getPosition().distance(pos) < GOLEM_NEAR_PX) {
                b.buff.cast(darkSightId(b.bot), now);
                return;
            }
        }
    }

    /** A marker coin lies by this spot. */
    static boolean marked(MapleMap map, Point at) {
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getMeso() > 0 && it.isPlayerDrop()
                    && Math.abs(it.getPosition().x - at.x) <= MARK_NEAR_X && Math.abs(it.getPosition().y - at.y) <= MARK_NEAR_Y) {
                return true;
            }
        }
        return false;
    }

    /** The client's meso drop of the least amount: the PQ's marker. */
    static void coin(Bot b, long now) {
        new MesoDropHandler().handlePacket(BotPackets.in(BotActs.mesoDrop((int) now, MARK_MESOS)), b.bot.getClient());
    }

    // ---- stage 6: the boxes ----

    record Box(String name, Point at, int floor) { // floor: the y of the floor under it, where a player stands to press up at it
    }

    private static final Map<Integer, List<List<Box>>> ROWS = new ConcurrentHashMap<>();

    /** The map's hidden box portals by row, the bottom row first; in a row by name. */
    static List<List<Box>> rows(MapleMap map) {
        return ROWS.computeIfAbsent(map.getId(), id -> {
            Map<Integer, List<Box>> byY = new java.util.TreeMap<>(Comparator.reverseOrder());
            for (Portal p : map.getPortals()) {
                if (p.getName().matches("h\\d{3}")) {
                    int y = p.getPosition().y;
                    Integer key = byY.keySet().stream().filter(k -> Math.abs(k - y) <= 10).findFirst().orElse(y);
                    int floor = floorY(map, new Point(p.getPosition().x, floorY(map, p.getPosition()) + 4)); // the box top's foothold is skipped (floorY looks from 3 px up)
                    byY.computeIfAbsent(key, k -> new ArrayList<>()).add(new Box(p.getName(), p.getPosition(), floor == Integer.MAX_VALUE ? y : floor));
                }
            }
            List<List<Box>> out = new ArrayList<>();
            for (List<Box> row : byY.values()) {
                row.sort(Comparator.comparing(Box::name));
                out.add(List.copyOf(row));
            }
            return List.copyOf(out);
        });
    }

    /** The y of the floor under p (MAX_VALUE: none). */
    static int floorY(MapleMap map, Point p) {
        server.maps.Foothold f = map.getFootholds().findBelow(new Point(p.x, p.y - 3));
        if (f == null) {
            return Integer.MAX_VALUE;
        }
        return f.getX2() == f.getX1() ? f.getY1() : f.getY1() + (f.getY2() - f.getY1()) * (p.x - f.getX1()) / (f.getX2() - f.getX1());
    }

    /** His row by the floor under him, the box tops' or the floor below them (a jump never reads as a row up): 1.. the box rows, 0 below the first, rows + 1 above the last. */
    static int row(MapleMap map, List<List<Box>> rows, Point p) {
        int y = floorY(map, p);
        if (y == Integer.MAX_VALUE) {
            return 0;
        }
        for (int r = 0; r < rows.size(); r++) {
            Box b = rows.get(r).get(0);
            if (y > b.floor() + 3) {
                return r;
            }
            if (y >= b.at().y - 10) {
                return r + 1;
            }
        }
        return rows.size() + 1;
    }

    /** A hidden box portal of stage 6 was used (by a bot or a player): `to` is where he landed. Up a row is the row's answer, back at the start the box is wrong. */
    public static void boxUsed(EventInstanceManager eim, MapleMap map, Portal from, Portal to) {
        List<List<Box>> rows = rows(map);
        Shared sh = shared(eim);
        for (int r = 0; r < rows.size(); r++) {
            for (int i = 0; i < rows.get(r).size(); i++) {
                if (rows.get(r).get(i).name().equals(from.getName())) {
                    synchronized (sh) {
                        if (to.getPosition().y < from.getPosition().y) {
                            sh.answer.put(r + 1, i);
                        } else {
                            sh.wrong.computeIfAbsent(r + 1, k -> new HashSet<>()).add(i);
                        }
                    }
                    return;
                }
            }
        }
    }

    /** A box of the row the party saw fail, or (the answer being seen) any other. */
    private static boolean bad(Shared sh, int r, int i) {
        Integer a = sh.answer.get(r);
        return a != null ? a != i : sh.wrong.getOrDefault(r, Set.of()).contains(i);
    }

    /** The box of the row the party knows: seen up, all others seen wrong, or a coin by one not known wrong (the latest word of a player). -1: not known. */
    static int known(EventInstanceManager eim, MapleMap map, int r) {
        List<Box> row = rows(map).get(r - 1);
        Shared sh = shared(eim);
        synchronized (sh) {
            Integer a = sh.answer.get(r);
            if (a != null) {
                return a;
            }
            int left = -1, n = 0;
            for (int i = 0; i < row.size(); i++) {
                if (!bad(sh, r, i)) {
                    left = i;
                    n++;
                }
            }
            if (n == 1) {
                return left;
            }
            for (int i = 0; i < row.size(); i++) {
                if (!bad(sh, r, i) && marked(map, row.get(i).at())) {
                    return i;
                }
            }
            return -1;
        }
    }

    private static int seenUp(EventInstanceManager eim, int r) {
        Shared sh = shared(eim);
        synchronized (sh) {
            return sh.answer.getOrDefault(r, -1);
        }
    }

    /** Stage 6: up the stairs, then in each row the box the party knows, else one nobody is trying and no one saw fail; he walks to the box on the row's floor (or stands where he landed on top) and presses up there. A box seen to send someone up gets a coin if none lies there. Over the last row, out through the top portal. */
    static boolean climb(Bot b, EventInstanceManager eim, MapleMap map, Point pos, long now) {
        if (b.move.inMotion()) {
            return true;
        }
        List<List<Box>> rows = rows(map);
        int r = row(map, rows, pos);
        if (r == 0) {
            Box first = rows.get(0).get(rows.get(0).size() / 2);
            return b.move.go(map, pos, new Point(first.at().x, first.floor()), PRESS_X / 2) || !b.move.noWay;
        }
        if (r > rows.size()) {
            Portal top = map.getPortal("next00");
            return top != null && press(b, map, pos, top, now);
        }
        List<Box> row = rows.get(r - 1);
        int k = known(eim, map, r);
        if (k < 0) {
            Shared sh = shared(eim);
            Set<Integer> bad;
            synchronized (sh) {
                bad = new HashSet<>(sh.wrong.getOrDefault(r, Set.of()));
            }
            int[] trying = new int[row.size()];
            for (Character p : eim.getPlayers()) {
                Bot o = BotRoster.BOTS.get(p.getId());
                if (o != null && o != b && p.getMap() == map && o.lpq.box >= 0 && o.lpq.box < row.size() && row(map, rows, p.getPosition()) == r) {
                    trying[o.lpq.box]++;
                }
            }
            int start = Math.floorMod(b.bot.getId(), row.size());
            for (int j = 0; j < row.size(); j++) {
                int i = (start + j) % row.size();
                if (!bad.contains(i) && (k < 0 || trying[i] < trying[k])) {
                    k = i;
                }
            }
            if (k < 0) { // all three seen wrong: a fall misread, the row starts over
                synchronized (sh) {
                    sh.wrong.remove(r);
                }
                k = start;
            }
        }
        b.lpq.box = k;
        Box box = row.get(k);
        if (Math.abs(pos.x - box.at().x) > PRESS_X) {
            return b.move.go(map, pos, new Point(box.at().x, box.floor()), PRESS_X / 2) || !b.move.noWay;
        }
        if (seenUp(eim, r) == k && !marked(map, box.at()) && b.bot.getMeso() >= MARK_MESOS && now >= b.lpq.pressAt) {
            b.lpq.pressAt = now + PRESS_GAP_MS / 3;
            coin(b, now);
            return true;
        }
        if (now >= b.lpq.pressAt) {
            b.lpq.pressAt = now + PRESS_GAP_MS;
            b.move.enter(map.getPortal(box.name()));
        }
        return true;
    }

    // ---- stages 7 and 9: the ledge Ratz ----

    /** A mob on a ledge no walk reaches: from the nearest spot his attack reaches it from, standing or at the top of a jump, he shoots it. False when there is none he can shoot. */
    static boolean snipe(Bot b, MapleMap map, Point pos, long now) {
        BotNav nav = BotNav.of(map);
        Run lr = b.lpq;
        int here = nav == null ? -1 : nav.platformOf(b.body.phys, pos);
        if (here < 0 && lr.shot == 0) {
            return false;
        }
        Monster target = lr.shot == 0 ? null : map.getMonsterByOid(lr.shot);
        if (target == null || !target.isAlive()) {
            target = ledgeMob(b, map, nav, here, pos);
            lr.shot = target == null ? 0 : target.getObjectId();
            lr.shotSpot = null;
            if (target == null) {
                return false;
            }
        }
        if (lr.shotSpot == null) {
            if (!plan(b, map, nav, here, target)) {
                lr.noShot.put(target.getObjectId(), new Point(target.getPosition()));
                lr.shot = 0;
                return false;
            }
        }
        boolean left = target.getPosition().x < lr.shotSpot.x, shoots = ranged(b);
        BotPhysics ph = b.body.phys;
        if (ph.climbing() || !ph.onGround()) {
            if (lr.hop != null) {
                return BotLpqReach.toward(b, map, pos, lr.shotSpot, now);
            }
            BotAttack.Swing sw = aim(b, map, pos, left, target, true);
            if (sw == null && shoots && !ph.climbing() && nav.platformAt(lr.shotSpot) == nav.platformAt(pos) && BotRanged.meets(b, pos, target, nearEnd(nav, target, pos))) {
                sw = BotRanged.blank(left);
            }
            if (sw != null) {
                b.engage.attack(sw);
            }
            b.move.inMotion();
            return true;
        }
        if (nav.platformOf(ph, pos) != nav.platformAt(lr.shotSpot) || Math.abs(pos.x - lr.shotSpot.x) > BotBody.ARRIVE) {
            return BotLpqReach.toward(b, map, pos, lr.shotSpot, now) || b.move.go(map, pos, lr.shotSpot, BotBody.ARRIVE / 2) || !b.move.noWay;
        }
        BotAttack.Swing sw = aim(b, map, pos, left, target, true);
        if (sw != null) {
            b.engage.attack(sw);
        } else if (lr.shotJump) {
            b.move.idle(map, pos, target.getPosition());
            if (b.move.keys == 0 && ph.hspeedPxPerSec() == 0) { // turned to the ledge and at rest: straight up, any speed would carry him off the edge
                b.move.jump();
            }
        } else if (shoots) {
            b.engage.attack(BotRanged.blank(left));
        } else {
            b.move.idle(map, pos, target.getPosition());
        }
        return true;
    }

    /** The nearest live mob standing where he cannot walk (not one no attack hurts), that no teammate shoots and he did not give up on. */
    private static Monster ledgeMob(Bot b, MapleMap map, BotNav nav, int here, Point pos) {
        Set<Integer> taken = new HashSet<>();
        for (Character p : map.getAllPlayers()) {
            Bot o = BotRoster.BOTS.get(p.getId());
            if (o != null && o != b) {
                taken.add(o.lpq.shot);
            }
        }
        Monster best = null;
        for (Monster m : map.getAllMonsters()) {
            int p = nav.platformAt(m.getPosition());
            if (m.isAlive() && !m.getStats().isFriendly() && BotFight.mob(m.getId())[1] == 0 && p >= 0 && p != here && !nav.bfs(here).containsKey(p)
                    && !m.getPosition().equals(b.lpq.noShot.get(m.getObjectId())) && !taken.contains(m.getObjectId()) // one that walked since gets another look
                    && (best == null || m.getPosition().distance(pos) < best.getPosition().distance(pos))) {
                best = m;
            }
        }
        return best;
    }

    /** A spot he can get to from where his attack reaches the mob: standing, else at the top of a jump (when his weapon shoots in the air). */
    private static boolean plan(Bot b, MapleMap map, BotNav nav, int here, Monster m) {
        Point mp = m.getPosition();
        int[] rise = rise(map, nav, here, b.body.phys.speedStat(), b.body.phys.jumpStat());
        int job = b.bot.getJob().getId();
        boolean shoots = ranged(b);
        int best = Integer.MAX_VALUE;
        boolean air = BotEngage.airborneAttacks(job);
        List<BotNav.Plat> plats = new ArrayList<>(nav.plats.values());
        plats.sort(Comparator.comparingInt(p -> Math.abs(Math.max(p.x1(), Math.min(p.x2(), mp.x)) - mp.x) + Math.abs(p.y() - mp.y)));
        for (BotNav.Plat p : plats) {
            if (p.id() != here && !nav.bfs(here).containsKey(p.id()) && !BotLpqReach.can(b, map, here, p.id())) {
                continue;
            }
            for (int x : shoots ? new int[]{p.x1() + SHOT_EDGE, p.x2() - SHOT_EDGE} : new int[]{Math.max(p.x1() + EDGE, Math.min(p.x2() - EDGE, mp.x)), p.x1() + EDGE, p.x2() - EDGE}) {
                Point g = nav.groundNear(x, p.y(), 40);
                if (g == null || nav.platformAt(g) != p.id()) {
                    continue;
                }
                boolean left = mp.x < g.x;
                for (int h = 0; h < (air ? rise.length + 1 : 1); h++) { // standing, else at a height of his jump's rise (he throws when the line crosses it)
                    if (shoots) { // the spot nearest the end of the ledge the mob walks to, on his feet when he can
                        int end = nearEnd(nav, m, g), far = Math.abs(end - g.x) + (h > 0 ? 10_000 : 0);
                        if (far < best && BotRanged.meets(b, h == 0 ? g : new Point(g.x, g.y - rise[h - 1]), m, end)) {
                            best = far;
                            b.lpq.shotSpot = g;
                            b.lpq.shotJump = h > 0;
                        }
                        continue;
                    }
                    if (aim(b, map, h == 0 ? g : new Point(g.x, g.y - rise[h - 1]), left, m, false) != null) {
                        b.lpq.shotSpot = g;
                        b.lpq.shotJump = h > 0;
                        return true;
                    }
                }
            }
        }
        return best < Integer.MAX_VALUE;
    }

    private static boolean ranged(Bot b) {
        return BotAttack.family(b.bot.getJob().getId(), b.weapon() == null ? 0 : b.weapon().getItemId()) == BotRanged.INSTANCE;
    }

    /** The end of the mob's ledge nearest to `from`: it walks there sooner or later. */
    private static int nearEnd(BotNav nav, Monster m, Point from) {
        BotNav.Plat l = nav.plats.get(nav.platformAt(m.getPosition()));
        return l == null ? m.getPosition().x : Math.max(l.x1(), Math.min(l.x2(), from.x));
    }

    /** His swing from `from` that hits the mob, at the weapon's whole range; `real`: from where he is, the server's reach checked too. */
    private static BotAttack.Swing aim(Bot b, MapleMap map, Point from, boolean left, Monster m, boolean real) {
        b.kpq.snipe = true;
        b.kpq.hunt = true;
        try {
            BotAttack.Swing sw = real ? b.engage.swing(map, from, left) : b.engage.reach(map, from, left);
            return sw != null && sw.mobs().contains(m) ? sw : null;
        } finally {
            b.kpq.snipe = false;
        }
    }

    private static final Map<Integer, int[]> RISE = new ConcurrentHashMap<>();

    /** How high his jump lifts his feet. */
    static int apex(MapleMap map, BotNav nav, int plat, int speed, int jump) {
        int[] r = rise(map, nav, plat, speed, jump);
        return r.length == 0 ? 0 : r[r.length - 1];
    }

    /** His feet's height above the floor each tick of his jump's rise, to its top (his own physics on this map's floor). */
    static int[] rise(MapleMap map, BotNav nav, int plat, int speed, int jump) {
        return RISE.computeIfAbsent(jump, j -> {
            BotPhysics.Field f = BotPhysics.forMap(map);
            BotNav.Plat p = nav.plats.get(plat);
            Point g = p == null ? null : nav.groundNear(p.cx(), p.y(), 40);
            if (f == null || g == null) {
                return new int[0];
            }
            BotPhysics ph = new BotPhysics(f);
            ph.setStats(speed, j);
            ph.place(g.x, g.y);
            ph.step(BotPhysics.TICK_MS, 0);
            ph.step(BotPhysics.TICK_MS, BotPhysics.JUMP);
            List<Integer> up = new ArrayList<>();
            for (int i = 0; i < 100 && !ph.onGround() && (up.isEmpty() || g.y - ph.yi() > up.get(up.size() - 1)); i++) {
                up.add(g.y - ph.yi());
                ph.step(BotPhysics.TICK_MS, 0);
            }
            return up.stream().mapToInt(Integer::intValue).toArray();
        });
    }

    // ---- bonus and prize ----

    /** The bonus: every box broken and everything looted, then out through the balloon (the timer would send him anyway). */
    static boolean bonus(Bot b, MapleMap map, Point pos, long now) {
        if (!b.lpq.said) {
            b.lpq.said = true;
            if ((b.bot.getId() & 1) == 0) {
                BotKpq.say(b.bot, "gg");
            }
        }
        if (dialog(b.bot, BONUS_EXIT)) {
            return BotHpq.next(b, now);
        }
        if (BotKpq.hunt(b, b.kpq, map, pos, now, i -> true, true) || boxes(b, map, pos, now, r -> r == BONUS_BOX)) {
            return true;
        }
        return now - b.kpq.since >= BONUS_STAY_MS ? BotKpq.talk(b, b.kpq, BONUS_EXIT, map, pos, now) : false;
    }

    /** Arturo: his prize (LudiPqReward), then home to the lobby. A bag too full for it: he gives up after a few tries. */
    static boolean prize(Bot b, MapleMap map, Point pos, long now) {
        if (dialog(b.bot, ARTURO)) {
            return BotHpq.next(b, now);
        }
        if (b.lpq.prizeTries >= PRIZE_TRIES) {
            return false;
        }
        long was = b.kpq.talkAt;
        boolean talking = BotKpq.talk(b, b.kpq, ARTURO, map, pos, now);
        if (b.kpq.talkAt != was) {
            b.lpq.prizeTries++;
        }
        return talking;
    }

    static boolean dialog(Character c, int npcId) {
        return c.getClient().getCM() != null && c.getClient().getCM().getNpc() == npcId;
    }

    // ---- the leader ----

    /** No one else of the run is on his map. */
    static boolean alone(EventInstanceManager eim, Character c) {
        for (Character p : eim.getPlayers()) {
            if (p != c && p.getMap() == c.getMap() && p.isAlive()) {
                return false;
            }
        }
        return true;
    }

    /** A bot that leads the run: he works like a member (owner) until the party holds the stage's passes, then waits by the balloon and hands them in; the climb, the puzzle's check, the key, the bonus. */
    static boolean lead(Bot b, EventInstanceManager eim, MapleMap map, Point pos, long now, int st) {
        int id = map.getId();
        if (st == 10) {
            return bonus(b, map, pos, now);
        }
        if (st == 11) {
            return prize(b, map, pos, now);
        }
        if (id == TRAP) {
            return trap(b, map, pos, now);
        }
        if (room(id)) {
            return inRoom(b, map, pos, now, st);
        }
        if (eim.getProperty(st + "stageclear") != null) {
            if (st == 6) {
                return climb(b, eim, map, pos, now);
            }
            Portal next = map.getPortal("next00");
            return next != null && press(b, map, pos, next, now);
        }
        int npc = STAGE_NPC + st - 1;
        if (st == 6) {
            return climb(b, eim, map, pos, now);
        }
        if (dialog(b.bot, npc)) {
            return BotHpq.next(b, now);
        }
        if (eim.getIntProperty("statusStg" + st) == -1) { // the balloon's first word starts the stage
            return BotKpq.talk(b, b.kpq, npc, map, pos, now);
        }
        if (st == 8) {
            return puzzle(b, eim, map, pos, now, npc);
        }
        int item = st == 9 ? KEY : PASS, want = st == 9 ? 1 : need(st);
        if (b.bot.getItemQuantity(item, false) >= want) {
            return BotKpq.talk(b, b.kpq, npc, map, pos, now);
        }
        MapItem drop = dropped(b, map, pos, item);
        if (drop != null) {
            b.engage.fight(map, pos, now, null, drop, true);
            return true;
        }
        boolean hurt = st == 9 && b.bot.getHp() * 2 < BotPotion.hpLine(b.bot.getJob().getId(), b.bot.getCurrentMaxHp(), 0) && !alone(eim, b.bot); // the run ends if he dies: with potions not keeping up he leaves Alishar to the others
        if (!hurt && !BotKpq.gathered(b, b.bot, map, item, want) && (st == 4 || st == 5 ? rooms(b, eim, null, map, pos, now, st) : gather(b, map, pos, now, st))) {
            return true;
        }
        return byNpc(b, map, pos, npc);
    }

    /** Stage 8: the members stand on the boxes (BotKpqPuzzle); with them all on a try he checks with the balloon. */
    private static boolean puzzle(Bot b, EventInstanceManager eim, MapleMap map, Point pos, long now, int npc) {
        if (BotKpqPuzzle.ready(eim, map)) {
            if (b.kpq.toldAt == 0) {
                b.kpq.toldAt = now;
            }
            NPC n = BotTravel.npc(b.bot, npc);
            if (n != null && BotTravel.clickable(pos, n.getPosition()) && now - b.kpq.toldAt >= SETTLE_MS) {
                b.kpq.toldAt = 0;
                return BotKpq.talk(b, b.kpq, npc, map, pos, now);
            }
        } else {
            b.kpq.toldAt = 0;
        }
        if (BotKpqPuzzle.area(eim, map, b.bot.getId()) != null) { // the party is short: he stands on a box himself
            return false;
        }
        return byNpc(b, map, pos, npc);
    }

    private static final long SETTLE_MS = 1500; // as BotKpqLead: the party stands still a moment before the check

    /** The nearest item of this id a teammate dropped that he can walk to. */
    static MapItem dropped(Bot b, MapleMap map, Point pos, int item) {
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformOf(b.body.phys, pos);
        MapItem best = null;
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == item && it.getDropper() != b.bot && (it.isPlayerDrop() || item == KEY)) {
                int p = nav == null ? -1 : nav.platformAt(it.getPosition());
                if ((nav == null || p == here || here >= 0 && nav.bfs(here).containsKey(p)) && (best == null || it.getPosition().distance(pos) < best.getPosition().distance(pos))) {
                    best = it;
                }
            }
        }
        return best;
    }

    /** Stands within a click of the stage's balloon. */
    static boolean byNpc(Bot b, MapleMap map, Point pos, int npc) {
        NPC n = BotTravel.npc(b.bot, npc);
        if (n == null) {
            return false;
        }
        Point at = n.getPosition();
        if (!b.move.inMotion() && !b.move.go(map, pos, at, TALK_STOP_X)) {
            b.move.idle(map, pos, at);
        }
        return true;
    }

    private static final int TALK_STOP_X = 60;
}
