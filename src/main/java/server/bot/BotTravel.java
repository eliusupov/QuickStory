package server.bot;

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
final class BotTravel {
    enum Kind {PORTAL, BOAT, GOTO}

    /** A way out of a map to map `to`: a portal (named), the boat NPC, or the player command @goto. */
    record Link(int to, Kind kind, String portal) {
    }

    record Node(List<Link> links, Set<Integer> npcs, List<Integer> mobs, boolean gotoOk) {
    }

    /** A mob's Mob.wz numbers: what it gives (exp) and takes (hp, pdd, eva) and how hard it hits (pad / mad). */
    record Mob(int level, int hp, int exp, int pad, int mad, int pdd, int eva) {
    }

    /**
     * The numbers of him a training-map choice needs: how he swings, how much he takes (worn defence, his stats for the damage formula) and his max HP.
     * `pct` is his best attack skill's damage percent over all its lines (100 = the basic attack); a caster has `caster` and his best bolt `spell` instead.
     */
    record Fighter(BotFight.Attacker att, int maxHp, int wdef, int mdef, int standardPdd, BotHit.Body body, int pct, BotFightMagic.Caster caster, BotFightMagic.MagicSkill spell) {
        Fighter(BotFight.Attacker att, int maxHp, int wdef, int mdef, int standardPdd, BotHit.Body body) {
            this(att, maxHp, wdef, mdef, standardPdd, body, 100, null, null);
        }

        Fighter withMaxHp(int hp) {
            return new Fighter(att, hp, wdef, mdef, standardPdd, body, pct, caster, spell);
        }

        static Fighter of(Character c) {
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
    /** Stand this close (px) to the portal / NPC before pressing up / talking. */
    static final int STOP = 20;
    // Behaviour constants, not game formulas:
    static final int WALK_LEGS = 3; // a target this many portal legs away or fewer is walked to even when @goto is shorter
    static final int MAX_MAPS = 1000; // a route search or training-map search visits at most this many maps
    static final int KILL_HITS = 6; // a mob suits him when he kills it in at most this many swings
    static final int SURVIVE_HITS = 10; // and a map is safe when he takes the hardest hit of every mob on it this many times before dying
    static final int REACH_X = 40, REACH_Y = 100;
    private static final int MAX_TRIES = 5;
    private static final int MAINLAND = 100_000_000; // Maple Island (continent 0) has a one-way boat out: no @goto into it from the mainland
    private static final int EVENT_MAPS = 900000000; // instance / event maps: never walked into
    private static final Pattern WARP = Pattern.compile("functionenter\\(pi\\)\\{(?:pi\\.playPortalSound\\(\\);)?pi\\.warp\\((\\d+)(?:,[^)]*)?\\);returntrue;\\}");
    private static final List<Integer> GOTO_TOWNS = GameConstants.GOTO_TOWNS.values().stream().distinct().sorted().toList();
    private static final Map<Integer, Node> NODES = new ConcurrentHashMap<>();
    private static final Map<Integer, Mob> MOBS = new ConcurrentHashMap<>();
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

    /** Start (or redirect) a trip to map `mapId`. */
    void to(int mapId) {
        to(mapId, Set.of());
    }

    /** As `to`, but through none of the `blocked` maps (a real player's, one he was told to leave) unless there is no other way. */
    void to(int mapId, Set<Integer> blocked) {
        this.blocked = blocked;
        dest = mapId;
        routeMap = -1;
        tries = 0;
    }

    boolean active() {
        return dest >= 0;
    }

    int dest() {
        return dest;
    }

    void cancel() {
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
            route = route(routeMap, dest, boat(bot.getLevel(), bot.getMeso()), blocked);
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
            case BOAT -> {
                NPC n = npc(bot, SHANKS.npc());
                return n == null ? drop() : n.getPosition();
            }
            default -> {
                return new Point(bot.getPosition()); // @goto works anywhere
            }
        }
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
    static void changeMap(Character bot, String portal) {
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

    private static boolean gotoOk(int mapId, int fieldLimit) {
        return !MiniDungeonInfo.isDungeonMap(mapId) && !FieldLimit.CANNOTMIGRATE.check(fieldLimit);
    }

    /** Talk to Shanks as the handlers do: click (start), then Yes and each Next (action). */
    static void boat(Character bot) {
        NPC n = npc(bot, SHANKS.npc());
        Client c = bot.getClient();
        NPCScriptManager nsm = NPCScriptManager.getInstance();
        if (n == null || !nsm.start(c, SHANKS.npc(), n.getObjectId(), bot)) {
            return;
        }
        for (int i = 0; i < 4 && c.getCM() != null; i++) {
            nsm.action(c, (byte) 1, (byte) (i == 0 ? 1 : 0), -1);
        }
        nsm.dispose(c);
        bot.setMapTransitionComplete();
    }

    static NPC npc(Character bot, int id) {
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

    // ---- map graph (pure over WZ data) ----

    /** Maps in the order a breadth-first walk from `from` meets them, with the leg that first led to each. */
    static Map<Integer, List<Link>> reach(int from, boolean boat, boolean warp) {
        return reach(from, boat, warp, Set.of());
    }

    static Map<Integer, List<Link>> reach(int from, boolean boat, boolean warp, Set<Integer> blocked) {
        Map<Integer, List<Link>> seen = new LinkedHashMap<>();
        seen.put(from, List.of());
        ArrayDeque<Integer> q = new ArrayDeque<>(List.of(from));
        while (!q.isEmpty() && seen.size() < MAX_MAPS) {
            int m = q.poll();
            for (Link l : links(m, boat, warp)) {
                if (seen.size() < MAX_MAPS && !seen.containsKey(l.to()) && !blocked.contains(l.to())) {
                    List<Link> path = new ArrayList<>(seen.get(m));
                    path.add(l);
                    seen.put(l.to(), path);
                    q.add(l.to());
                }
            }
        }
        return seen;
    }

    /**
     * Legs from `from` to `to` (empty when equal), null when the search finds no way. A target within WALK_LEGS portal legs
     * is walked to; otherwise the fewest legs win, where @goto to any town counts as one: so he gotos the town nearest the target by hops, then walks.
     */
    static List<Link> route(int from, int to, boolean boat) {
        return route(from, to, boat, Set.of());
    }

    static List<Link> route(int from, int to, boolean boat, Set<Integer> blocked) {
        if (!blocked.isEmpty()) {
            List<Link> clear = search(from, to, boat, blocked);
            if (clear != null) {
                return clear;
            }
        }
        return search(from, to, boat, Set.of());
    }

    private static List<Link> search(int from, int to, boolean boat, Set<Integer> blocked) {
        List<Link> walk = reach(from, boat, false, blocked).get(to);
        if (walk != null && walk.size() <= WALK_LEGS) {
            return walk;
        }
        List<Link> any = reach(from, boat, true, blocked).get(to);
        return any != null ? any : walk;
    }

    private static List<Link> links(int map, boolean boat, boolean warp) {
        Node n = node(map);
        List<Link> out = new ArrayList<>(n.links());
        if (warp && n.gotoOk()) {
            GOTO_TOWNS.stream().filter(t -> t != map && (t >= MAINLAND || map < MAINLAND)).forEach(t -> out.add(new Link(t, Kind.GOTO, null)));
        }
        if (boat && n.npcs().contains(SHANKS.npc())) {
            out.add(new Link(SHANKS.dest(), Kind.BOAT, null));
        }
        return out;
    }

    /**
     * The map he should train on: among maps he can walk to (and the boat's when he can pay) and not in `skip`, the one with the highest
     * `score`; ties go to fewer hops. -1 when none has mobs for him (towns are never picked). Slow on a cold cache: not for the tick thread.
     */
    static int trainingMap(int from, Fighter f, boolean boat, IntPredicate skip) {
        List<Integer> best = trainingMaps(from, f, boat, skip, 1);
        return best.isEmpty() ? -1 : best.get(0);
    }

    /** The `n` best training maps, best first (same ranking as trainingMap). */
    static List<Integer> trainingMaps(int from, Fighter f, boolean boat, IntPredicate skip, int n) {
        Map<Integer, Double> scored = new LinkedHashMap<>();
        for (int m : reach(from, boat, true).keySet()) {
            double s = skip.test(m) ? 0 : score(node(m), f, BotTravel::mob);
            if (s > 0) {
                scored.put(m, s);
            }
        }
        return scored.entrySet().stream().sorted(Map.Entry.<Integer, Double>comparingByValue().reversed()).limit(n).map(Map.Entry::getKey).toList();
    }

    /** Sum over the map's respawning spawn points of EXP per swing to kill (more EXP in less time) for the mobs he kills in KILL_HITS swings; 0 when he would not survive SURVIVE_HITS hits of any mob there. */
    static double score(Node n, Fighter f, IntFunction<Mob> mobs) {
        double sum = 0;
        for (int id : n.mobs()) {
            Mob m = mobs.apply(id);
            if (!survives(f, m)) {
                return 0;
            }
            int swings = swings(f, m);
            if (swings <= KILL_HITS && m.level() <= f.att().level() + 10) { // Bot.farmable never fights a mob more than 10 levels above him
                sum += (double) m.exp() / swings;
            }
        }
        return sum;
    }

    static boolean survives(Fighter f, Mob m) {
        int hit = Math.max(BotPotion.reduced(m.pad(), f.wdef(), f.standardPdd(), m.level(), f.body(), false),
                BotPotion.reduced(m.mad(), f.mdef(), f.standardPdd(), m.level(), f.body(), true));
        return (long) hit * SURVIVE_HITS < f.maxHp();
    }

    /** Swings to kill the mob at his expected damage per swing (hit chance x a mid roll); MAX_VALUE when he cannot hurt it. */
    static int swings(Fighter f, Mob m) {
        BotFight.Attacker a = f.att();
        int gap = m.level() - a.level();
        double dmg;
        if (f.caster() != null) { // the mob's magic defence is taken as its PDD
            BotFightMagic.Caster c = f.caster();
            int hit = BotFightMagic.magicLine(c, f.spell(), new BotFightMagic.MagicMob(m.level(), m.pdd(), m.eva(), new int[8]), 1, 0, new int[]{0, BotFight.ROLL - 1, BotFight.ROLL / 2, BotFight.ROLL / 2, BotFight.ROLL - 1});
            dmg = BotFightMagic.magicHitChance(c.intl(), c.luk(), Math.max(0, gap), m.eva()) * hit;
        } else {
            dmg = BotFight.hitChance(a.acc(), m.eva(), gap) * BotFight.damage(a, a.mult(), gap, m.pdd(), f.pct(), BotFight.ROLL / 2, BotFight.ROLL / 2);
        }
        return dmg > 0 ? (int) Math.min(Integer.MAX_VALUE, Math.ceil(m.hp() / dmg)) : Integer.MAX_VALUE;
    }

    static Node node(int mapId) {
        return NODES.computeIfAbsent(mapId, BotTravel::load);
    }

    private static Node load(int mapId) {
        Data img = map(mapId);
        if (img == null) {
            return new Node(List.of(), Set.of(), List.of(), false);
        }
        String link = DataTool.getString(img.getChildByPath("info/link"), "");
        if (!link.isEmpty()) {
            img = map(Integer.parseInt(link)); // linked maps share portals and life, like MapFactory
        }
        List<Link> links = new ArrayList<>();
        Set<Integer> npcs = new HashSet<>();
        List<Integer> mobs = new ArrayList<>();
        Data portals = img.getChildByPath("portal");
        for (Data p : portals == null ? List.<Data>of() : portals) {
            String script = DataTool.getString("script", p, "");
            int to = script.isEmpty() ? DataTool.getInt(p.getChildByPath("tm")) : warpOf(script);
            if (to > 0 && to != mapId && to < EVENT_MAPS) { // 999999999 = no target
                links.add(new Link(to, Kind.PORTAL, DataTool.getString(p.getChildByPath("pn"))));
            }
        }
        Data life = img.getChildByPath("life");
        for (Data l : life == null ? List.<Data>of() : life) {
            int id = Integer.parseInt(DataTool.getString(l.getChildByPath("id")));
            switch (DataTool.getString(l.getChildByPath("type"))) {
                case "n" -> npcs.add(id);
                case "m" -> {
                    if (DataTool.getInt("mobTime", l, 0) != -1) { // -1 = spawns once, never again
                        mobs.add(id);
                    }
                }
                default -> {
                }
            }
        }
        return new Node(links, npcs, mobs, gotoOk(mapId, DataTool.getInt("info/fieldLimit", map(mapId), 0)));
    }

    /** Target map of a portal script that does nothing but warp, else 0 (quest / event gated scripts are not walkable). */
    private static int warpOf(String script) {
        if (script.matches("market\\d+")) { // scripts/portal/marketNN.js: saveLocation then warp(910000000), the Free Market entrance
            return 910000000;
        }
        try {
            String src = Files.readString(Path.of("scripts", "portal", script + ".js"))
                    .replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\n]*", "").replaceAll("\\s+", "");
            Matcher m = WARP.matcher(src);
            return m.matches() ? Integer.parseInt(m.group(1)) : 0;
        } catch (IOException e) {
            return 0;
        }
    }

    static Data map(int id) {
        return DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Map/Map" + id / 100000000 + "/" + StringUtil.getLeftPaddedStr(Integer.toString(id), '0', 9) + ".img");
    }

    static Mob mob(int id) {
        return MOBS.computeIfAbsent(id, i -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(i + ".img", '0', 11));
            Data info = d == null ? null : d.getChildByPath("info");
            return info == null ? new Mob(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 1999, 1999, 0, 0) // unknown mob: treated as unsurvivable
                    : new Mob(DataTool.getIntConvert("level", info, 0), DataTool.getIntConvert("maxHP", info, 1), DataTool.getIntConvert("exp", info, 0),
                    DataTool.getIntConvert("PADamage", info, 0), DataTool.getIntConvert("MADamage", info, 0), DataTool.getIntConvert("PDDamage", info, 0), DataTool.getIntConvert("eva", info, 0));
        });
    }
}
