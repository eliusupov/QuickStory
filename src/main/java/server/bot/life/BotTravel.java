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
import scripting.npc.NPCScriptManager;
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

    public record Node(List<Link> links, Set<Integer> npcs, List<Integer> mobs, boolean gotoOk, boolean walkable) { // walkable: not a swim or fly map, which BotNav cannot walk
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

    /** An NPC on `map` whose conversation (Next, Yes) warps a player of `minLevel` up to `dest`. */
    record Ride(int npc, int map, int dest, int minLevel) {
    }

    /** scripts/npc/2030000.js: Jeff in Ice Valley II lets level 50+ through to Sharp Cliff, the way to El Nath's Wolf Territory, Dead Trees and Dead Mine. */
    static final List<Ride> RIDES = List.of(new Ride(2030000, 211040200, 211040300, 50));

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
        if (routeMap != bot.getMapId()) {
            routeMap = bot.getMapId();
            tries = 0;
            route = onFoot(bot, BotTravelMap.route(routeMap, dest, boat(bot.getLevel(), bot.getMeso()), blocked, dead, BotTravelMap.variantOf(bot.getId())));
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
                return n == null ? drop() : n.getPosition();
            }
            default -> {
                return new Point(bot.getPosition()); // @goto works anywhere
            }
        }
    }

    /** The route round every first-leg portal he cannot walk to from where he stands (on an island or a ledge the graph does not link): another way when there is one, else as it was (he warps, logged as NAV_FAIL). */
    private List<Link> onFoot(Character bot, List<Link> first) {
        BotNav nav = BotNav.of(bot.getMap());
        List<Link> r = first;
        while (nav != null && r != null && !r.isEmpty() && r.get(0).kind() == Kind.PORTAL) {
            Portal p = bot.getMap().getPortal(r.get(0).portal());
            if (p == null || nav.reaches(nav.platformAt(bot.getPosition()), p.getPosition())) {
                return r;
            }
            dead.add(routeMap + ">" + r.get(0).portal());
            r = BotTravelMap.route(routeMap, dest, boat(bot.getLevel(), bot.getMeso()), blocked, dead, BotTravelMap.variantOf(bot.getId()));
        }
        return r == null ? first : r;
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
        switch (l.kind()) {
            case PORTAL -> changeMap(bot, l.portal());
            case BOAT -> boat(bot);
            case NPC -> talk(bot, Integer.parseInt(l.portal()));
            default -> gotoTown(bot, l.to());
        }
        if (bot.getMapId() != from) {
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
        talk(bot, SHANKS.npc());
    }

    static void talk(Character bot, int npc) {
        NPC n = npc(bot, npc);
        Client c = bot.getClient();
        NPCScriptManager nsm = NPCScriptManager.getInstance();
        if (n == null || !nsm.start(c, npc, n.getObjectId(), bot)) {
            return;
        }
        for (int i = 0; i < 4 && c.getCM() != null; i++) {
            nsm.action(c, (byte) 1, (byte) (i == 0 ? 1 : 0), -1);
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

    static boolean boat(int level, long mesos) {
        return level >= SHANKS.minLevel() && mesos >= SHANKS.fee();
    }
}
