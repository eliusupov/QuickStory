package server.bot.life;

import constants.game.GameConstants;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.fight.BotFight;
import server.bot.fight.BotFightMagic;
import server.bot.shop.BotPotion;
import server.bot.life.BotTravel.Fighter;
import server.bot.life.BotTravel.Kind;
import server.bot.life.BotTravel.Link;
import server.bot.life.BotTravel.Mob;
import server.bot.life.BotTravel.Node;
import tools.StringUtil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.ToDoubleBiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static server.bot.life.BotTravel.MAX_MAPS;
import static server.bot.life.BotTravel.RIDES;
import static server.bot.life.BotTravel.SHANKS;
import static server.bot.life.BotTravel.SURVIVE_HITS;
import static server.bot.life.BotTravel.WALK_LEGS;
import static server.bot.life.BotTravel.gotoOk;

/** The map graph of BotTravel, pure over WZ data: reachable maps, routes, and which training map suits a fighter. */
public final class BotTravelMap {
    private static final int MAINLAND = 100_000_000; // Maple Island (continent 0) has a one-way boat out: no @goto into it from the mainland
    private static final int EVENT_MAPS = 900000000, FREE_MARKET_AREA = 910; // instance / event maps: never walked into; the Free Market and its rooms are walked to
    private static final Pattern WARP = Pattern.compile("functionenter\\(pi\\)\\{(?:pi\\.playPortalSound\\(\\);)?pi\\.warp\\((\\d+)(?:,[^)]*)?\\);returntrue;\\}");
    private static final List<Integer> GOTO_TOWNS = GameConstants.GOTO_TOWNS.values().stream().distinct().sorted().toList();
    private static final Map<Integer, Node> NODES = new ConcurrentHashMap<>();
    private static final Map<Integer, Mob> MOBS = new ConcurrentHashMap<>();
    private static final Map<Long, List<Link>> LINKS = new ConcurrentHashMap<>();
    private static final int ROUTES_MAX = 4096;
    private static final Map<Long, Optional<List<Link>>> ROUTES = new ConcurrentHashMap<>(); // key: from, to, boat, variant packed; emptied when full
    private static final Map<Long, Map<Integer, List<Link>>> REACH = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Map<Integer, List<Link>>> e) {
            return size() > 64; // ponytail: ~100 KB a walk; the maps bots set out from
        }
    });

    private BotTravelMap() {}

    /** Maps in the order a breadth-first walk from `from` meets them, with the leg that first led to each. */
    public static Map<Integer, List<Link>> reach(int from, boolean boat, boolean warp) {
        return reach(from, boat, warp, Set.of());
    }

    public static Map<Integer, List<Link>> reach(int from, boolean boat, boolean warp, Set<Integer> blocked) {
        return reach(from, boat, warp, blocked, Set.of());
    }

    /** `dead`: portals ("map>name") he cannot reach on foot, left out of the graph. */
    public static Map<Integer, List<Link>> reach(int from, boolean boat, boolean warp, Set<Integer> blocked, Set<String> dead) {
        if (!blocked.isEmpty() || !dead.isEmpty()) {
            return walk(from, boat, warp, blocked, dead);
        }
        long key = (long) from << 2 | (boat ? 2 : 0) | (warp ? 1 : 0);
        Map<Integer, List<Link>> r = REACH.get(key);
        if (r == null) { // the graph is fixed WZ data: the same walk gives the same answer
            r = Collections.unmodifiableMap(walk(from, boat, warp, blocked, dead));
            REACH.put(key, r);
        }
        return r;
    }

    private static Map<Integer, List<Link>> walk(int from, boolean boat, boolean warp, Set<Integer> blocked, Set<String> dead) {
        Map<Integer, Link> in = new LinkedHashMap<>();
        Map<Integer, Integer> prev = new HashMap<>();
        bfs(from, boat, warp, blocked, dead, -1, in, prev);
        Map<Integer, List<Link>> seen = new LinkedHashMap<>();
        for (Map.Entry<Integer, Link> e : in.entrySet()) {
            if (e.getValue() == null) {
                seen.put(e.getKey(), List.of());
            } else {
                List<Link> before = seen.get(prev.get(e.getKey()));
                List<Link> path = new ArrayList<>(before.size() + 1);
                path.addAll(before);
                path.add(e.getValue());
                seen.put(e.getKey(), Collections.unmodifiableList(path));
            }
        }
        return seen;
    }

    /** The legs of the walk to `to`, null when it does not get there. */
    private static List<Link> walkTo(int from, int to, boolean boat, boolean warp, Set<Integer> blocked, Set<String> dead) {
        Map<Integer, Link> in = new LinkedHashMap<>();
        Map<Integer, Integer> prev = new HashMap<>();
        bfs(from, boat, warp, blocked, dead, to, in, prev);
        if (!in.containsKey(to)) {
            return null;
        }
        List<Link> path = new ArrayList<>();
        for (int m = to; in.get(m) != null; m = prev.get(m)) {
            path.add(in.get(m));
        }
        Collections.reverse(path);
        return Collections.unmodifiableList(path);
    }

    /** Breadth-first: `in` gets each map met, in order, with the leg that first led there (null for `from`), `prev` the map that leg left; it stops at `to` (-1: never). */
    private static void bfs(int from, boolean boat, boolean warp, Set<Integer> blocked, Set<String> dead, int to, Map<Integer, Link> in, Map<Integer, Integer> prev) {
        in.put(from, null);
        if (from == to) {
            return;
        }
        List<Integer> level = List.of(from);
        while (!level.isEmpty() && in.size() < MAX_MAPS) {
            if (!NODES.keySet().containsAll(level)) {
                level.parallelStream().forEach(BotTravelMap::node); // a level's maps parse side by side; the walk below stays in order
            }
            List<Integer> next = new ArrayList<>();
            for (int m : level) {
                for (Link l : links(m, boat, warp, dead)) {
                    if (in.size() < MAX_MAPS && !in.containsKey(l.to()) && !blocked.contains(l.to())) {
                        in.put(l.to(), l);
                        prev.put(l.to(), m);
                        if (l.to() == to) {
                            return;
                        }
                        next.add(l.to());
                    }
                }
            }
            level = next;
        }
    }

    /**
     * Legs from `from` to `to` (empty when equal), null when the search finds no way. A target within WALK_LEGS portal legs
     * is walked to; otherwise the fewest legs win, where @goto to any town counts as one: so he gotos the town nearest the target by hops, then walks.
     */
    public static List<Link> route(int from, int to, boolean boat) {
        return route(from, to, boat, Set.of());
    }

    /** The plain route is already searched: asking for it costs no parse. */
    public static boolean cached(int from, int to, boolean boat) {
        return from >= 0 && to >= 0 && from >> 30 == 0 && to >> 30 == 0 && ROUTES.containsKey((long) from << 34 | (long) to << 4 | (boat ? 8 : 0));
    }

    public static List<Link> route(int from, int to, boolean boat, Set<Integer> blocked) {
        return route(from, to, boat, blocked, Set.of());
    }

    public static List<Link> route(int from, int to, boolean boat, Set<Integer> blocked, Set<String> dead) {
        return route(from, to, boat, blocked, dead, 0);
    }

    /** Bots differ in the way they take: 8 variants (see variantOf) each price every leg up to BotPath.TOL over its one, so a bot's route is at most that much longer than the fewest legs; 0 is the plain fewest legs. */
    public static int variantOf(int charId) {
        return (int) (server.bot.move.BotPath.mix(charId * 0x9E3779B97F4A7C15L + 7) & 7);
    }

    public static List<Link> route(int from, int to, boolean boat, Set<Integer> blocked, Set<String> dead, int variant) {
        if (blocked.isEmpty() && dead.isEmpty()) {
            if (from < 0 || to < 0 || from >> 30 != 0 || to >> 30 != 0 || variant < 0 || variant > 7) {
                return search(from, to, boat, blocked, dead, variant);
            }
            long key = (long) from << 34 | (long) to << 4 | (boat ? 8 : 0) | variant;
            Optional<List<Link>> r = ROUTES.get(key);
            if (r == null) {
                r = Optional.ofNullable(search(from, to, boat, blocked, dead, variant));
                if (ROUTES.size() >= ROUTES_MAX) {
                    ROUTES.clear();
                }
                ROUTES.put(key, r);
            }
            return r.orElse(null);
        }
        if (!blocked.isEmpty()) {
            List<Link> clear = search(from, to, boat, blocked, dead, variant);
            if (clear != null) {
                return clear;
            }
        }
        return search(from, to, boat, Set.of(), dead, variant);
    }

    private static List<Link> search(int from, int to, boolean boat, Set<Integer> blocked, Set<String> dead, int variant) {
        List<Link> walk = walkTo(from, to, boat, false, blocked, dead, variant);
        if (walk != null && walk.size() <= WALK_LEGS) {
            return walk;
        }
        List<Link> any = walkTo(from, to, boat, true, blocked, dead, variant);
        return any != null ? any : walk;
    }

    private static List<Link> walkTo(int from, int to, boolean boat, boolean warp, Set<Integer> blocked, Set<String> dead, int variant) {
        return variant == 0 ? walkTo(from, to, boat, warp, blocked, dead) : cheapest(from, to, boat, warp, blocked, dead, variant);
    }

    /** Cheapest walk where a leg costs 1 + TOL x a number fixed by the variant, the map and the leg. */
    private static List<Link> cheapest(int from, int to, boolean boat, boolean warp, Set<Integer> blocked, Set<String> dead, int variant) {
        Map<Integer, Double> dist = new HashMap<>();
        Map<Integer, Link> in = new HashMap<>();
        Map<Integer, Integer> prev = new HashMap<>();
        java.util.PriorityQueue<double[]> q = new java.util.PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        dist.put(from, 0.0);
        q.add(new double[]{0, from});
        while (!q.isEmpty() && dist.size() < MAX_MAPS) {
            double[] cur = q.poll();
            int m = (int) cur[1];
            if (cur[0] > dist.get(m)) {
                continue;
            }
            if (m == to) {
                break;
            }
            for (Link l : links(m, boat, warp, dead)) {
                long h = server.bot.move.BotPath.mix(variant * 0x9E3779B97F4A7C15L ^ (long) m << 32 ^ l.to() * 31L ^ (l.portal() == null ? 0 : l.portal().hashCode()));
                double c = cur[0] + 1 + server.bot.move.BotPath.TOL * ((h >>> 11) / (double) (1L << 53));
                if (!blocked.contains(l.to()) && c < dist.getOrDefault(l.to(), Double.MAX_VALUE)) {
                    dist.put(l.to(), c);
                    in.put(l.to(), l);
                    prev.put(l.to(), m);
                    q.add(new double[]{c, l.to()});
                }
            }
        }
        if (!in.containsKey(to)) {
            return from == to ? List.of() : null;
        }
        List<Link> path = new ArrayList<>();
        for (int m = to; m != from; m = prev.get(m)) {
            path.add(in.get(m));
        }
        Collections.reverse(path);
        return Collections.unmodifiableList(path);
    }

    private static List<Link> links(int map, boolean boat, boolean warp, Set<String> dead) {
        return dead.isEmpty() ? LINKS.computeIfAbsent((long) map << 2 | (boat ? 2 : 0) | (warp ? 1 : 0), k -> List.copyOf(linksOf(map, boat, warp, dead))) : linksOf(map, boat, warp, dead);
    }

    private static List<Link> linksOf(int map, boolean boat, boolean warp, Set<String> dead) {
        Node n = node(map);
        List<Link> out = new ArrayList<>(n.links());
        out.removeIf(l -> !dead.isEmpty() && l.kind() == Kind.PORTAL && dead.contains(map + ">" + l.portal()));
        RIDES.stream().filter(r -> r.map() == map && n.npcs().contains(r.npc())).forEach(r -> {
            if (!dead.contains(map + ">" + r.npc())) {
                out.add(new Link(r.dest(), Kind.NPC, Integer.toString(r.npc())));
            }
        });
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
    public static int trainingMap(int from, Fighter f, boolean boat, IntPredicate skip) {
        List<Integer> best = trainingMaps(from, f, boat, skip, 1);
        return best.isEmpty() ? -1 : best.get(0);
    }

    /** Walkable maps a bot can farm or visit from the mainland (with the boat and @goto): ones with mobs, and the @goto towns. */
    public static List<Integer> visitable() {
        List<Integer> out = new ArrayList<>();
        for (int m : reach(MAINLAND, true, true).keySet()) {
            Node n = node(m);
            if (n.walkable() && (!n.mobs().isEmpty() || GOTO_TOWNS.contains(m))) {
                out.add(m);
            }
        }
        return out;
    }

    /** The `n` best training maps, best first (same ranking as trainingMap). */
    public static List<Integer> trainingMaps(int from, Fighter f, boolean boat, IntPredicate skip, int n) {
        Map<Integer, Double> scored = new LinkedHashMap<>();
        for (int m : reach(from, boat, true).keySet()) {
            double s = skip.test(m) ? 0 : score(node(m), f, BotTravelMap::mob);
            if (s > 0) {
                scored.put(m, s);
            }
        }
        return scored.entrySet().stream().sorted(Map.Entry.<Integer, Double>comparingByValue().reversed()).limit(n).map(Map.Entry::getKey).toList();
    }

    /** Sum over the map's respawning spawn points of EXP per swing to kill (more EXP in less time) for the mobs he can hurt; 0 when he would not survive SURVIVE_HITS hits of any mob there. */
    public static double score(Node n, Fighter f, IntFunction<Mob> mobs) {
        return score(n, f, mobs, (id, m) -> m.exp());
    }

    /** As `score` with `value` in place of the mob's exp (its drops' mesos, say), over the same mobs he kills. */
    public static double score(Node n, Fighter f, IntFunction<Mob> mobs, ToDoubleBiFunction<Integer, Mob> value) {
        double sum = 0;
        for (int id : n.mobs()) {
            Mob m = mobs.apply(id);
            if (!survives(f, m)) {
                return 0;
            }
            int swings = swings(f, m);
            if (m.level() > f.att().level() + 10 && hit(f, m) > 1) {
                return 0; // live: Bot.farmable never fights it, yet it keeps hitting him (lv 12-15 died ~450 an hour among Korean Folk Town's lv 45-53 mobs)
            }
            if (m.exp() <= 0 || m.pad() <= 0 && m.mad() <= 0) { // BotTarget.fair never fights a no-exp mob; one with no attack at all is a display or event mob (Mob.wz: only 95002xx Aquarium Zoo and 93/94xxxxx event ids)
                continue;
            }
            if (m.level() <= f.att().level() + 10) { // Bot.farmable never fights a mob more than 10 levels above him; a harmless one may stay
                if (swings == Integer.MAX_VALUE) {
                    return 0; // all his swings miss it (his real accuracy): a map of mobs he survives but cannot hit
                }
                sum += value.applyAsDouble(id, m) / swings;
            }
        }
        return sum;
    }

    public static boolean survives(Fighter f, Mob m) {
        return (long) hit(f, m) * SURVIVE_HITS < f.maxHp();
    }

    private static int hit(Fighter f, Mob m) {
        return Math.max(BotPotion.reduced(m.pad(), f.wdef(), f.standardPdd(), m.level(), f.body(), false),
                BotPotion.reduced(m.mad(), f.mdef(), f.standardPdd(), m.level(), f.body(), true));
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

    public static Node node(int mapId) {
        return NODES.computeIfAbsent(mapId, BotTravelMap::load);
    }

    private static Node load(int mapId) {
        Data own = map(mapId), img = own;
        if (img == null) {
            return new Node(List.of(), Set.of(), List.of(), false, false, false);
        }
        String link = DataTool.getString(img.getChildByPath("info/link"), "");
        if (!link.isEmpty()) {
            img = map(Integer.parseInt(link)); // linked maps share portals and life, like MapFactory
        }
        BotZones.capOf(mapId, img); // from this parse: capOf would read the file again
        List<Link> links = new ArrayList<>();
        Set<Integer> npcs = new HashSet<>();
        List<Integer> mobs = new ArrayList<>();
        Data portals = img.getChildByPath("portal");
        for (Data p : portals == null ? List.<Data>of() : portals) {
            String script = DataTool.getString("script", p, "");
            int to = script.isEmpty() ? DataTool.getInt(p.getChildByPath("tm")) : warpOf(script, mapId);
            if (to > 0 && to != mapId && (to < EVENT_MAPS || to / 1_000_000 == FREE_MARKET_AREA)) { // 999999999 = no target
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
        return new Node(links, npcs, mobs, gotoOk(mapId, DataTool.getInt("info/fieldLimit", own, 0)),
                DataTool.getIntConvert("info/fly", own, 0) != 1, DataTool.getIntConvert("info/swim", own, 0) == 1);
    }

    /** Target map of a portal script that does nothing but warp, else 0 (quest / event gated scripts are not walkable). */
    private static int warpOf(String script, int mapId) {
        if (script.equals("Depart_ToKerning")) { // the Kerning Square station's train home: the KerningTrain event rides him to the subway station
            return 103000100;
        }
        if (script.equals("elevator")) { // scripts/portal/elevator.js: Helios Tower's bottom (222020100) to its top (222020200) and back, through the Elevator event
            return mapId == 222020100 ? 222020200 : 222020100;
        }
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

    public static Mob mob(int id) {
        return MOBS.computeIfAbsent(id, i -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(i + ".img", '0', 11));
            Data info = d == null ? null : d.getChildByPath("info");
            return info == null ? new Mob(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 1999, 1999, 0, 0) // unknown mob: treated as unsurvivable
                    : new Mob(DataTool.getIntConvert("level", info, 0), DataTool.getIntConvert("maxHP", info, 1), DataTool.getIntConvert("exp", info, 0),
                    DataTool.getIntConvert("PADamage", info, 0), DataTool.getIntConvert("MADamage", info, 0), DataTool.getIntConvert("PDDamage", info, 0), DataTool.getIntConvert("eva", info, 0));
        });
    }
}

