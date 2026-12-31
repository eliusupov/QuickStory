package server.bot.life;

import client.Character;
import client.Client;
import client.Skill;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.ChangeMapHandler;
import constants.game.GameConstants;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import scripting.event.EventManager;
import scripting.npc.NPCScriptManager;
import server.bot.BotClock;
import server.bot.fight.BotAttack;
import server.bot.fight.BotFight;
import server.bot.fight.BotFightMagic;
import server.bot.fight.BotHit;
import server.bot.fight.BotMagic;
import server.bot.fight.BotRanged;
import server.bot.move.BotNav;
import server.StatEffect;
import server.life.NPC;
import server.maps.FieldLimit;
import server.maps.MapleMap;
import server.maps.MiniDungeonInfo;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.Portal;
import tools.StringUtil;

import java.awt.Point;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Travel between maps on foot, like a client: walk to the portal and press up (CHANGE_MAP through the real handler), or to
 * Shanks and run his conversation through the real NPC script path. The map graph comes lazily from Map.wz and is cached.
 * One instance per bot; Bot walks inside the map (`go`), this only says where to and does the transition.
 */
public final class BotTravel {
    enum Kind {PORTAL, BOAT, GOTO, NPC}

    /** A way out of a map to map `to`: a portal (named), the boat NPC, an NPC ride (`portal` is the NPC id) or the player command @goto. */
    public record Link(int to, Kind kind, String portal) {
    }

    public record Node(List<Link> links, Set<Integer> npcs, List<Integer> mobs, boolean gotoOk, boolean walkable, boolean swim) { // walkable: no fly map; a swim map is swum (BotSwim)
    }

    /** A mob's Mob.wz numbers: what it gives (exp) and takes (hp, pdd, eva) and how hard it hits (pad / mad). */
    public record Mob(int level, int hp, int exp, int pad, int mad, int pdd, int eva) {
    }

    /**
     * The numbers of him a training-map choice needs: how he swings, how much he takes (worn defence, his stats for the damage formula) and his max HP.
     * `pct` is his best attack skill's damage percent over all its lines (100 = the basic attack); a caster has `caster` and his best bolt `spell` instead.
     */
    public record Fighter(BotFight.Attacker att, int maxHp, int wdef, int mdef, int standardPdd, BotHit.Body body, int pct, BotFightMagic.Caster caster, BotFightMagic.MagicSkill spell) {
        public Fighter(BotFight.Attacker att, int maxHp, int wdef, int mdef, int standardPdd, BotHit.Body body) {
            this(att, maxHp, wdef, mdef, standardPdd, body, 100, null, null);
        }

        public Fighter withMaxHp(int hp) {
            return new Fighter(att, hp, wdef, mdef, standardPdd, body, pct, caster, spell);
        }

        static java.util.function.Function<Character, Fighter> test; // a sim's stand-in: a static mock would slow every Fighter call

        public static Fighter of(Character c) {
            if (test != null) {
                return test.apply(c);
            }
            int wdef = 0;
            int mdef = 0;
            for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
                if (it instanceof Equip e) {
                    wdef += e.getWdef();
                    mdef += e.getMdef();
                }
            }
            Item w = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
            int wid = w == null ? 0 : w.getItemId();
            BotFight.Attacker a = BotFight.attacker(c, wid, 0, 0, 0); // getTotalWatk already counts the ammo he carries
            boolean magic = BotAttack.family(c.getJob().getId(), wid) == BotMagic.INSTANCE;
            int wt = BotFight.weaponType(wid);
            int pct = 100;
            BotFightMagic.MagicSkill spell = null;
            for (Skill sk : magic ? List.<Skill>of() : c.getSkills().keySet()) {
                int id = sk.getId();
                StatEffect e = c.getSkillLevel(sk) > 0 && !BotRanged.SKIP.contains(id) && (BotFight.melee(id) || BotRanged.ranged(id, wt)) ? sk.getEffect(c.getSkillLevel(sk)) : null;
                if (e != null && e.getDamage() > 0 && e.getStatups().isEmpty() && e.getHp() == 0) {
                    pct = Math.max(pct, e.getDamage() * BotRanged.lines(e));
                }
            }
            for (Skill sk : magic ? c.getSkills().keySet() : List.<Skill>of()) {
                StatEffect e = c.getSkillLevel(sk) > 0 && BotMagic.attackShape(sk.getId()) ? sk.getEffect(c.getSkillLevel(sk)) : null;
                if (e != null && e.getMatk() > 0 && e.getStatups().isEmpty() && (spell == null || e.getMatk() * BotRanged.lines(e) > spell.damage())) {
                    BotFightMagic.MagicSkill d = BotMagic.data(c, sk);
                    spell = new BotFightMagic.MagicSkill(d.id(), d.damage() * BotRanged.lines(e), d.mastery(), 0, 0, d.element(), 0);
                }
            }
            return new Fighter(a, c.getCurrentMaxHp(), wdef, mdef, BotHit.standardPdd(c.getJob().getId(), c.getLevel()),
                    new BotHit.Body(c.getLevel(), c.getJob().getId(), c.getTotalStr(), c.getTotalDex(), c.getTotalInt(), c.getTotalLuk()),
                    pct, spell == null ? null : BotMagic.caster(c, wid), spell);
        }
    }

    /** scripts/npc/22000.js: Shanks at Southperry, level 7+, 150 mesos, one way to Lith Harbor. */
    record Boat(int npc, int dest, int fee, int minLevel) {
    }

    static final Boat SHANKS = new Boat(22000, 104000000, 150, 7);

    /** An NPC on `map` whose conversation (Next, Yes) takes a player of `minLevel` who pays `fee` mesos to `dest`; `pick` is the menu line it opens with (-1: none). */
    record Ride(int npc, int map, int dest, int minLevel, int fee, int pick) {
    }

    /**
     * scripts/npc/2030000.js: Jeff in Ice Valley II lets level 50+ through to Sharp Cliff, the way to El Nath's Wolf Territory, Dead Trees and Dead Mine.
     * scripts/npc/1002002.js: Pison in Lith Harbor, line 0: 1500 mesos to Florina Beach. scripts/npc/1081001.js: Pison at Florina Beach back to where he saved (Lith Harbor).
     * scripts/npc/1052007.js: the ticket reader in Kerning Subway Station, line 0: free, the KerningTrain event rides him to Kerning Square Station.
     * The PQ exit rooms have no portal out (a run that ends early puts the party there): 2040047.js Sgt. Anderson to Ludibrium's lobby, 9020002.js Nella to Kerning City, 1012113.js Tommy to Henesys Park.
     */
    static final List<Ride> RIDES = List.of(new Ride(2030000, 211040200, 211040300, 50, 0, -1),
            new Ride(1002002, 104000000, 110000000, 0, 1500, 0),
            new Ride(1081001, 110000000, 104000000, 0, 0, -1),
            new Ride(1052007, 103000100, 103000310, 0, 0, 0),
            new Ride(2040047, 922010000, 221024500, 0, 0, -1), new Ride(9020002, 103000890, 103000000, 0, 0, -1), new Ride(1012113, 910010300, 100000200, 0, 0, -1));

    /** Portal scripts that start a timed ride (KerningTrain, Elevator events) instead of warping to the portal's map. */
    private static final String ELEVATOR = "elevator";
    private static final Set<String> RIDE_PORTALS = Set.of(ELEVATOR, "Depart_ToKerning");
    private static final int HELIOS_BOTTOM = 222020100;

    /** scripts/portal/elevator.js lets him in only while the Elevator event's goingUp (from the bottom) or goingDown property is "false". */
    private static boolean elevatorOpen(Character bot) {
        EventManager em = bot.getClient().getChannelServer().getEventSM().getEventManager("Elevator");
        return em != null && "false".equals(em.getProperty(bot.getMapId() == HELIOS_BOTTOM ? "goingUp" : "goingDown"));
    }

    private static boolean canRide(Character bot, int npc) {
        for (Ride r : RIDES) {
            if (r.npc() == npc) {
                return bot.getLevel() >= r.minLevel() && bot.getMeso() >= r.fee();
            }
        }
        return true;
    }

    private static int pick(int npc) {
        return RIDES.stream().filter(r -> r.npc() == npc).mapToInt(Ride::pick).findFirst().orElse(-1);
    }

    /** The level the NPC rides on `route` ask for. */
    public static int rideLevel(List<Link> route) {
        int level = 0;
        for (Link l : route) {
            for (Ride r : RIDES) {
                if (l.kind() == Kind.NPC && l.portal().equals(Integer.toString(r.npc()))) {
                    level = Math.max(level, r.minLevel());
                }
            }
        }
        return level;
    }
    /** Stand this close (px) to the portal / NPC before pressing up / talking. */
    public static final int STOP = 20;
    // Behaviour constants, not game formulas:
    public static final int WALK_LEGS = 3; // a target this many portal legs away or fewer is walked to even when @goto is shorter
    static final int MAX_MAPS = 1000; // a route search or training-map search visits at most this many maps
    public static final int SURVIVE_HITS = 10; // and a map is safe when he takes the hardest hit of every mob on it this many times before dying
    public static final int REACH_X = 40, REACH_Y = 100;
    public static final int CLICK_X = 650, CLICK_Y = 380; // owner: a bot clicks an NPC once it is on an HD client's screen (1366x768); the server takes 1200 x 800

    /** An NPC at `npc` is on his screen: he clicks it from where he stands. */
    public static boolean clickable(Point at, Point npc) {
        return Math.abs(at.x - npc.x) <= CLICK_X && Math.abs(at.y - npc.y) <= CLICK_Y;
    }
    private static final int MAX_TRIES = 5;
    private static final ChangeMapHandler CHANGE_MAP = new ChangeMapHandler();

    /** What he does about a mob on his walking line: jump over it, kill it, or walk into it. */
    enum Plan {JUMP, KILL, WALK}

    static final int AHEAD_PX = 140; // a mob this close ahead on his platform is met
    int meetOid;
    Plan meetPlan;
    private int dest = -1;
    private int routeMap = -1;
    private List<Link> route;
    private int tries;
    private Set<Integer> blocked = Set.of();
    private boolean riding; // the Kerning train or the Helios elevator carries him: he waits for it to set him down
    private long ridingSince;
    static final long RIDE_MAX_MS = 5 * 60_000L; // behaviour: a ride that has not set him down by then is broken, he drops the trip
    private final Set<String> dead = new HashSet<>(); // portals of this trip he found he cannot walk to: every later map of the trip routes round them too

    /** Start (or redirect) a trip to map `mapId`. */
    public void to(int mapId) {
        to(mapId, Set.of());
    }

    /** As `to`, but through none of the `blocked` maps (a real player's, one he was told to leave) unless there is no other way. */
    public void to(int mapId, Set<Integer> blocked) {
        this.blocked = blocked;
        dest = mapId;
        routeMap = -1;
        tries = 0;
        dead.clear();
        riding = false;
    }

    public boolean active() {
        return dest >= 0;
    }

    public int dest() {
        return dest;
    }

    /** The next leg is a teleport (@goto). */
    boolean warpLeg() {
        return route != null && !route.isEmpty() && route.get(0).kind() == Kind.GOTO;
    }

    /** Carried, or at the door of his next leg (a boat, elevator or train he waits for): standing still is the trip, not a stall. */
    boolean waiting(Character bot) {
        if (riding || boatLeg()) {
            return true;
        }
        Point at = next(bot);
        return at != null && Math.abs(at.x - bot.getPosition().x) <= REACH_X && Math.abs(at.y - bot.getPosition().y) <= REACH_Y;
    }

    boolean boatLeg() {
        return route != null && !route.isEmpty() && route.get(0).kind() == Kind.BOAT;
    }

    public void cancel() {
        dest = -1;
        meetOid = 0;
    }

    /**
     * Roll for one mob ahead, weighted by his level against the mob's: walking into it grows with the gap (a high level takes weak mobs'
     * hits), killing it likewise and with every other mob in the way, jumping suits a small mob that stands alone and has room to land.
     */
    static Plan pick(int level, int mobLevel, int mobs, boolean small, boolean room, boolean killable, double roll) {
        int gap = level - mobLevel;
        double walk = Math.max(0.05, Math.min(0.6, 0.05 + 0.02 * gap));
        double kill = killable ? Math.min(0.9, Math.max(0.05, 0.15 + 0.02 * gap) + 0.25 * (mobs - 1)) : 0;
        double jump = small && room ? (mobs == 1 ? 0.7 : 0.25) : 0;
        double at = roll * (walk + kill + jump);
        return at < jump ? Plan.JUMP : at < jump + kill ? Plan.KILL : Plan.WALK;
    }

    /** The point to walk to on his current map for the next leg, or null when he is there (trip over) or has no route (trip dropped). */
    Point next(Character bot) {
        if (dest < 0) {
            return null;
        }
        if (bot.getMapId() == dest) {
            dest = -1;
            return null;
        }
        if (riding) {
            if (bot.getMapId() != route.get(0).to() && bot.getMapId() != routeMap) {
                if (BotClock.now() - ridingSince > RIDE_MAX_MS) {
                    riding = false;
                    dest = -1;
                }
                return null;
            }
            riding = false;
        }
        if (routeMap != bot.getMapId()) {
            routeMap = bot.getMapId();
            tries = 0;
            route = onFoot(bot, BotTravelMap.route(routeMap, dest, sails(bot), blocked, dead, BotTravelMap.variantOf(bot.getId())));
        }
        if (route == null || route.isEmpty()) {
            dest = -1;
            return null;
        }
        Link l = route.get(0);
        switch (l.kind()) {
            case PORTAL -> {
                Portal p = bot.getMap().getPortal(l.portal());
                return p == null ? drop() : p.getPosition();
            }
            case BOAT, NPC -> {
                NPC n = npc(bot, l.kind() == Kind.BOAT ? SHANKS.npc() : Integer.parseInt(l.portal()));
                boolean climbing = bot.getStance() >= 14 && bot.getStance() <= 17; // he climbs on to a floor before he clicks: his own spot on a rope is over the floor below
                return n == null ? drop() : !climbing && clickable(bot.getPosition(), n.getPosition()) ? new Point(bot.getPosition()) : n.getPosition();
            }
            default -> {
                return new Point(bot.getPosition()); // @goto works anywhere
            }
        }
    }

    /** The route round every first leg he cannot take from where he stands (a portal on an island or a ledge the graph does not link, an NPC ride whose level or fee he lacks): another way when there is one, else as it was (he warps, logged as NAV_FAIL). */
    private List<Link> onFoot(Character bot, List<Link> first) {
        BotNav nav = BotNav.of(bot.getMap());
        List<Link> r = first;
        while (r != null && !r.isEmpty()) {
            Link l = r.get(0);
            boolean no = false;
            if (l.kind() == Kind.PORTAL) {
                Portal p = bot.getMap().getPortal(l.portal());
                no = nav != null && p != null && !nav.reaches(nav.platformAt(bot.getPosition()), p.getPosition());
            } else if (l.kind() == Kind.NPC) {
                no = !canRide(bot, Integer.parseInt(l.portal()));
            }
            if (!no) {
                return rightDoor(bot, nav, r);
            }
            Link out = l.kind() == Kind.PORTAL ? wayRound(bot, nav, l) : null;
            if (out != null) {
                List<Link> round = new ArrayList<>(r);
                round.add(0, out);
                return round;
            }
            dead.add(routeMap + ">" + l.portal());
            r = BotTravelMap.route(routeMap, dest, sails(bot), blocked, dead, BotTravelMap.variantOf(bot.getId()));
        }
        return r == null ? first : r;
    }

    /** Two doors to one map can open on halves of it that do not join (Drake cave 105090200): the leg through the one his next leg can be walked from. */
    private static List<Link> rightDoor(Character bot, BotNav nav, List<Link> r) {
        Link l = r.get(0);
        if (nav == null || r.size() < 2 || l.kind() != Kind.PORTAL || r.get(1).kind() != Kind.PORTAL) {
            return r;
        }
        List<Portal> doors = doors(bot.getMap(), l.to());
        Portal first = bot.getMap().getPortal(l.portal());
        if (doors.size() < 2 || first == null || !BotNav.ready(l.to())) {
            return r;
        }
        MapleMap next = bot.getClient().getChannelServer().getMapFactory().getMap(l.to());
        if (joined(next, first.getTarget(), r.get(1).portal())) {
            return r;
        }
        int here = nav.platformAt(bot.getPosition());
        for (Portal p : doors) {
            if (nav.reaches(here, p.getPosition()) && joined(next, p.getTarget(), r.get(1).portal())) {
                List<Link> other = new ArrayList<>(r);
                other.set(0, new Link(l.to(), Kind.PORTAL, p.getName()));
                return other;
            }
        }
        return r;
    }

    /** He stands on the half of the map `l` cannot be walked to from: the door out to a neighbour whose other door leads back in on the right half, or null. */
    private static Link wayRound(Character bot, BotNav nav, Link l) {
        MapleMap map = bot.getMap();
        int here = nav.platformAt(bot.getPosition());
        for (Portal out : map.getPortals()) {
            int m = out.getTargetMapId();
            if (m == map.getId() || !BotNav.ready(m) || doors(map, m).size() < 2 || !doors(map, m).contains(out) || !nav.reaches(here, out.getPosition())) {
                continue;
            }
            MapleMap beside = bot.getClient().getChannelServer().getMapFactory().getMap(m);
            for (Portal back : doors(beside, map.getId())) {
                if (joined(beside, out.getTarget(), back.getName()) && joined(map, back.getTarget(), l.portal())) {
                    return new Link(m, Kind.PORTAL, out.getName());
                }
            }
        }
        return null;
    }

    /** The plain portals from `map` to `to`. */
    private static List<Portal> doors(MapleMap map, int to) {
        return map.getPortals().stream().filter(p -> p.getTargetMapId() == to && (p.getScriptName() == null || p.getScriptName().isEmpty())).toList();
    }

    /** On `map` one can walk from portal `in` to portal `out`. */
    private static boolean joined(MapleMap map, String in, String out) {
        BotNav nav = BotNav.of(map);
        Portal a = map.getPortal(in), b = map.getPortal(out);
        return nav != null && a != null && b != null && nav.reaches(nav.platformAt(a.getPosition()), b.getPosition());
    }

    private Point drop() {
        dest = -1;
        return null;
    }

    /** At the point `next` gave: does the transition. True when the map changed. Gives up the trip after a few fruitless tries. */
    boolean enter(Character bot) {
        Point at = next(bot);
        if (at == null || Math.abs(at.x - bot.getPosition().x) > REACH_X || Math.abs(at.y - bot.getPosition().y) > REACH_Y) {
            return false;
        }
        int from = bot.getMapId();
        Link l = route.get(0);
        Portal pt = l.kind() == Kind.PORTAL ? bot.getMap().getPortal(l.portal()) : null;
        String script = pt == null || pt.getScriptName() == null ? "" : pt.getScriptName();
        boolean carried = l.kind() == Kind.NPC || RIDE_PORTALS.contains(script);
        if (ELEVATOR.equals(script) && !elevatorOpen(bot)) {
            return false;
        }
        switch (l.kind()) {
            case PORTAL -> changeMap(bot, l.portal());
            case BOAT -> boat(bot);
            case NPC -> talk(bot, Integer.parseInt(l.portal()), pick(Integer.parseInt(l.portal())));
            default -> gotoTown(bot, l.to());
        }
        if (bot.getMapId() != from) {
            riding = carried && bot.getMapId() != l.to();
            ridingSince = BotClock.now();
            return true;
        }
        if (++tries >= MAX_TRIES) {
            dest = -1;
        }
        return false;
    }

    /** The client pressing up at a portal. */
    public static void changeMap(Character bot, String portal) {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(0);
        o.writeInt(-1);
        o.writeString(portal);
        o.writeByte(0);
        o.writeByte(0);
        o.writeByte(0);
        CHANGE_MAP.handlePacket(new ByteBufInPacket(Unpooled.wrappedBuffer(o.getBytes())), bot.getClient());
        bot.setMapTransitionComplete();
    }

    /** What GotoCommand does for a player (no GM): same refusals, then a random spawn point of the town. */
    private static void gotoTown(Character bot, int town) {
        if (!bot.isAlive() || bot.getEventInstance() != null || !gotoOk(bot.getMapId(), bot.getMap().getFieldLimit())) {
            return;
        }
        MapleMap target = bot.getClient().getChannelServer().getMapFactory().getMap(town);
        Portal at = target.getRandomPlayerSpawnpoint();
        bot.saveLocationOnWarp();
        bot.changeMap(target, at);
        bot.setMapTransitionComplete();
    }

    static boolean gotoOk(int mapId, int fieldLimit) {
        return !MiniDungeonInfo.isDungeonMap(mapId) && !FieldLimit.CANNOTMIGRATE.check(fieldLimit);
    }

    /** Talk to Shanks as the handlers do: click (start), then Yes and each Next (action). */
    static void boat(Character bot) {
        talk(bot, SHANKS.npc(), -1);
    }

    /** `pick`: the menu line the first answer chooses, -1 when the NPC offers none. */
    static void talk(Character bot, int npc, int pick) {
        NPC n = npc(bot, npc);
        Client c = bot.getClient();
        NPCScriptManager nsm = NPCScriptManager.getInstance();
        if (n == null || !nsm.start(c, npc, n.getObjectId(), bot)) {
            return;
        }
        for (int i = 0; i < 4 && c.getCM() != null; i++) {
            nsm.action(c, (byte) 1, (byte) (i == 0 ? 1 : 0), i == 0 ? pick : -1);
        }
        nsm.dispose(c);
        bot.setMapTransitionComplete();
    }

    public static NPC npc(Character bot, int id) {
        for (MapObject o : bot.getMap().getMapObjects()) {
            if (o.getType() == MapObjectType.NPC && o instanceof NPC n && n.getId() == id) {
                return n;
            }
        }
        return null;
    }

    /** He may take Shanks' boat: he has the level and the fare. */
    static boolean sails(Character c) {
        return boat(c.getLevel(), c.getMeso());
    }

    static boolean boat(int level, long mesos) {
        return level >= SHANKS.minLevel() && mesos >= SHANKS.fee();
    }
}
