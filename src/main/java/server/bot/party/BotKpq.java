package server.bot.party;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import net.server.channel.handlers.ItemMoveHandler;
import net.server.channel.handlers.NPCTalkHandler;
import scripting.event.EventInstanceManager;
import scripting.npc.NPCScriptManager;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.bot.life.BotTown;
import server.bot.life.BotTravel;
import server.bot.move.BotNav;
import server.life.Monster;
import server.life.NPC;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;

import java.awt.Point;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kerning Party Quest for a bot whose party leader is a real player or a bot (BotKpqLead): the lobby phrase in Kerning City, then the stages he plays himself
 * (1: coupons from Ligators, pass from Cloto, pass to the leader; 5: the passes to the leader; bonus: hunt and loot). Stages 2-4 are the
 * puzzles; the other stages follow the leader like any party member. Level range, maps, answers and pass count are read from the scripts.
 */
public final class BotKpq {
    static final int LAKELIS = 9020000, CLOTO = 9020001;
    public static final int COUPON = 4001007, PASS = 4001008;

    // Behaviour constants, not game formulas:
    public static final int PARTIES = 3, EACH = PARTIES + 1; // owner: every lobby always holds 3 full parties with every job; it keeps a fourth, so 3 are left when one goes in
    private static final int PARTY = 6, BRANCHES = 5, BRANCH_SHARE = 4; // the PQ scripts' largest maxPlayers; one branch fills at most a quarter (owner: varied jobs)
    static final int LOBBY_CAP = EACH * PARTY;
    private static final int LOBBY_GAP_PX = 44, SPOT_STEP_PX = LOBBY_GAP_PX / 2, LOBBY_PLATS = 6, MAX_LEVEL = 35;
    private static final int TALKERS = 4; // bursts at once: a line every 3-6 s each keeps the map's one line per 1.5 s in use
    private static final long IDLE_MIN_MS = 20_000, IDLE_MAX_MS = 90_000;
    private static final long SAY_MIN_MS = 60_000;
    private static final int TALK_STOP_X = 60;
    private static final int HANDOVER = 5; // behavior: a helper brings his coupons over in batches this big
    private static final int WAIT_EDGE_X = 30; // where he waits as near as he gets: a walk stops short of the edge by more than its slide
    private static final int LIGATOR = 9300001; // stage 1's mob (Mob.wz)
    private static final int DROP_NEAR_X = 20, DROP_NEAR_Y = 50, DROP_STOP_X = 10; // he drops at the leader's feet from this near
    private static final long TALK_GAP_MS = 2000, DROP_GAP_MS = 500;
    private static final long RESPAWN_MS = 15_000; // KerningPQ.js respawnStages: the stage's mobs respawn every 15 s
    private static final long LOOT_WAIT_MS = 60_000; // behavior: a coupon off his platform waits this long for someone nearer before he leaves his mobs for it
    private static final int DETOUR_PX = 800; // behavior: a platform nobody holds is passed over when the nearest one is this much nearer by walk (a bot knocked off must not trek the whole stage to the last free ledge)
    private static final long SHUN_MS = 30_000; // behavior: a platform he was knocked off is not his home again this long
    private static final String SAY = "J > pq %s %d";

    /** Lobby spelling of a job (its second-job branch for the later jobs). */
    private static final Map<Integer, String> JOBS = Map.ofEntries(
            Map.entry(100, "warrior"), Map.entry(110, "fighter"), Map.entry(120, "page"), Map.entry(130, "spear"),
            Map.entry(200, "mage"), Map.entry(210, "fp"), Map.entry(220, "il"), Map.entry(230, "cleric"),
            Map.entry(300, "archer"), Map.entry(310, "hunter"), Map.entry(320, "xbow"),
            Map.entry(400, "thief"), Map.entry(410, "sin"), Map.entry(420, "dit"),
            Map.entry(500, "pirate"), Map.entry(510, "brawler"), Map.entry(520, "gs"));

    private static final Set<Integer> LOBBY = ConcurrentHashMap.newKeySet();
    private static final Map<Integer, Point> SPOTS = new ConcurrentHashMap<>(); // lobby bot -> where he stands
    private static final Map<Integer, Integer> TOWNS = new ConcurrentHashMap<>(); // lobby bot -> the town of that spot
    private static final Set<Integer> OVER = ConcurrentHashMap.newKeySet(); // lobby bots whose time is up: they wait for the one who takes their place
    private static final Map<Integer, Long> TURNS = new HashMap<>(); // lobby bot -> since when he waits to call out, or TALKING
    private static final long TALKING = -1;
    private static final Map<Integer, List<Point>> CANDIDATES = new ConcurrentHashMap<>();
    private static final ItemMoveHandler ITEM_MOVE = new ItemMoveHandler();
    private static final NPCTalkHandler NPC_TALK = new NPCTalkHandler();
    private static volatile Script script;

    private BotKpq() {
    }

    /** What the scripts say: KerningPQ.js (levels, maps) and 9020001.js (stage 1 answers, passes of stage 5). */
    record Script(int minLevel, int minPlayers, int maxPlayers, int recruitMap, int firstMap, int bonusMap, int[] answers, int passes) {
    }

    static Script script() {
        Script s = script;
        if (s == null) {
            try {
                String pq = Files.readString(Path.of("scripts", "event", "KerningPQ.js"));
                String cloto = Files.readString(Path.of("scripts", "npc", CLOTO + ".js"));
                Matcher a = Pattern.compile("stage1Answers = Array\\(([^)]*)\\)").matcher(cloto);
                if (!a.find()) {
                    throw new IllegalStateException("no stage1Answers");
                }
                s = new Script(num(pq, "minLevel"), num(pq, "minPlayers"), num(pq, "maxPlayers"), num(pq, "recruitMap"), num(pq, "minMapId"), num(pq, "clearMap"),
                        Arrays.stream(a.group(1).split(",")).mapToInt(x -> Integer.parseInt(x.trim())).toArray(),
                        num(cloto, "haveItem\\(" + PASS + ", ", ""));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            script = s;
        }
        return s;
    }

    private static int num(String src, String name) {
        return num(src, "\\b" + name + " = ", "");
    }

    private static int num(String src, String before, String after) {
        Matcher m = Pattern.compile(before + "(\\d+)" + after).matcher(src);
        if (!m.find()) {
            throw new IllegalStateException("no " + before);
        }
        return Integer.parseInt(m.group(1));
    }

    // ---- lobby ----

    /** The bots in the lobby now (character ids). */
    static Set<Integer> lobby() {
        return LOBBY;
    }

    /** A party quest's lobby: its town and the NPC its bots stand by, a mob they must hit, the levels that go, its word in their calls. */
    public record Pq(String tag, int town, int npc, int mob, int minLevel, int maxLevel, Set<Integer> members) {
    }

    private static volatile Pq kpq;

    static Pq kpqLobby() {
        Pq p = kpq;
        if (p == null) {
            p = kpq = new Pq("kpq", kerning(), LAKELIS, LIGATOR, script().minLevel(), MAX_LEVEL, LOBBY);
        }
        return p;
    }

    public static List<Pq> lobbies() {
        return List.of(kpqLobby(), BotHpq.LOBBY, BotLpq.LOBBY, BotOpq.LOBBY);
    }

    /** A town whose sign starts a party quest. */
    public static boolean lobbyTown(int mapId) {
        return mapId == kerning() || mapId == BotHpq.LOBBY.town() || mapId == BotLpq.LOBBY.town() || mapId == BotOpq.LOBBY.town();
    }

    /** The stages whose event script brings the mobs back every RESPAWN_MS: on any other, an empty platform stays empty. */
    private static boolean respawns(int mapId) {
        return mapId == script().firstMap() || mapId == script().bonusMap() || mapId == BotHpq.STAGE || mapId == BotHpq.BONUS;
    }

    public static int kerning() {
        return script().recruitMap();
    }

    /** "J > pq <job> <level>"; null for a job with no lobby spelling. */
    static String phrase(int job, int level) {
        String j = jobName(job);
        return j == null ? null : String.format(SAY, j, level);
    }

    static String jobName(int job) {
        int j = server.bot.JobFamily.asExplorer(job);
        return JOBS.get(j % 100 == 0 ? j : j - j % 10);
    }

    /** Every swing of his would miss the mob (client hit formula, BotFight.hitChance); spells are not judged here. */
    static boolean neverHits(Character c, int mobId, int mobLevel) {
        return server.bot.fight.BotFight.neverHits(server.bot.fight.BotFight.swingAcc(c), mobId, mobLevel - c.getLevel());
    }

    /** He cannot hit the quest's mob at all: a player like that does not go. */
    private static boolean blind(Character c, int mob) {
        return neverHits(c, mob, server.life.LifeFactory.getMonster(mob).getLevel());
    }

    /** 1-5 warrior, mage, archer, thief, pirate (Cygnus, Aran and Evan with theirs); 0 = none of them. */
    public static int branch(int job) {
        int b = BotLpq.branch(job);
        return b > BRANCHES ? 0 : b;
    }

    /**
     * A lobby's bots by branch, and all of them last. `standing`: those a player finds there now. Else those who hold a place, on their way too,
     * without the ones whose time is up. `but` is left out.
     */
    public static int[] waiting(Pq pq, boolean standing, int but) {
        int[] n = new int[BRANCHES + 2];
        for (int id : pq.members()) {
            Bot o = BotRoster.BOTS.get(id);
            Character c = o == null ? null : o.bot;
            if (c == null || id == but || (standing ? !there(pq, c) : OVER.contains(id))) {
                continue;
            }
            n[branch(c.getJob().getId())]++;
            n[BRANCHES + 1]++;
        }
        return n;
    }

    private static boolean there(Pq pq, Character c) {
        return c.getMapId() == pq.town() && c.getClient().getChannel() == 1 && c.getParty() == null && c.isAlive();
    }

    /** With these in it the lobby still wants one of this branch: every branch its four first, then up to the cap, no branch over its share. */
    public static boolean needs(int[] n, int branch) {
        int owed = 0;
        for (int b = 1; b <= BRANCHES; b++) {
            owed += Math.max(0, EACH - n[b]);
        }
        return branch > 0 && n[branch] < EACH || n[BRANCHES + 1] + owed < LOBBY_CAP && n[branch] * BRANCH_SHARE < LOBBY_CAP;
    }

    /** His level, a job with a lobby spelling, and he can hit the quest's mob. */
    public static boolean fits(Character c, Pq pq) {
        return c.getLevel() >= pq.minLevel() && c.getLevel() <= pq.maxLevel() && phrase(c.getJob().getId(), c.getLevel()) != null && !blind(c, pq.mob());
    }

    /** The lobby of his levels when it wants him, his place in it taken; else null. */
    public static Lobby wanted(Character c) {
        for (Pq pq : lobbies()) {
            Lobby l = wanted(c, pq);
            if (l != null) {
                return l;
            }
        }
        return null;
    }

    public static Lobby wanted(Character c, Pq pq) {
        if (c.getLevel() < pq.minLevel() || c.getLevel() > pq.maxLevel()) {
            return null;
        }
        synchronized (pq.members()) {
            return needs(waiting(pq, false, c.getId()), branch(c.getJob().getId())) && fits(c, pq) && pq.members().add(c.getId()) ? new Lobby(c.getId(), pq) : null;
        }
    }

    public static final class Lobby {
        private final int charId;
        private final Pq pq;
        private long idleAt;
        private Point at;
        private final BotKpqLobbySpam spam = new BotKpqLobbySpam();

        public Lobby(int charId) {
            this(charId, null);
        }

        Lobby(int charId, Pq pq) {
            this.charId = charId;
            this.pq = pq;
        }

        private Pq pq() {
            return pq != null ? pq : kpqLobby();
        }

        /** The town of his lobby. */
        public int town() {
            return pq().town();
        }

        public String tag() {
            return pq().tag();
        }

        public void leave() {
            pq().members().remove(charId);
            SPOTS.remove(charId);
            TOWNS.remove(charId);
            OVER.remove(charId);
            synchronized (TURNS) {
                TURNS.remove(charId);
            }
        }

        /** His time is up, but without him a party or a job would be missing: he waits for the one who takes his place. */
        public boolean holds(Character c) {
            if (!there(pq(), c)) {
                return false;
            }
            OVER.add(charId);
            return lacks(c, EACH);
        }

        /** Without him fewer than 3 full parties stand there: he is put there at once, not left to walk. */
        public boolean lacks(Character c) {
            return lacks(c, PARTIES);
        }

        private boolean lacks(Character c, int parties) {
            int[] n = waiting(pq(), true, charId);
            int b = branch(c.getJob().getId());
            return n[BRANCHES + 1] < parties * PARTY || b > 0 && n[b] < parties;
        }

        /** Each calls out in turn, the one who has waited longest next; a burst once begun goes on. */
        private boolean turn(long now) {
            if (!spam.starts()) {
                return true;
            }
            synchronized (TURNS) {
                TURNS.putIfAbsent(charId, now);
                long mine = TURNS.get(charId);
                int talking = 0;
                for (Map.Entry<Integer, Long> e : TURNS.entrySet()) {
                    if (e.getKey() != charId && TOWNS.getOrDefault(e.getKey(), 0) == town()) {
                        if (e.getValue() != TALKING && e.getValue() < mine) {
                            return false;
                        }
                        talking += e.getValue() == TALKING ? 1 : 0;
                    }
                }
                return talking < TALKERS;
            }
        }

        public String chat(Character c, long now, Random rnd) {
            return chat(c, now, rnd, () -> true);
        }

        /** His next line of the burst when it is due, he stands in Kerning City on channel 1 (where the lobby is) and `ready` agrees (a free spot, map line cap); else null. */
        public String chat(Character c, long now, Random rnd, BooleanSupplier ready) {
            if (c.getClient().getChannel() != 1 || c.getMapId() != pq().town() || c.getLevel() < pq().minLevel()) {
                return null;
            }
            if (!spam.due(now, rnd) || !turn(now) || !ready.getAsBoolean()) {
                return null;
            }
            String line = spam.say(c.getLevel(), jobName(c.getJob().getId()), now, rnd);
            synchronized (TURNS) {
                if (spam.starts()) {
                    TURNS.remove(charId);
                } else {
                    TURNS.put(charId, TALKING);
                }
            }
            return pq().tag().equals("kpq") ? line : line.replace("kpq", pq().tag()).replace("KPQ", pq().tag().toUpperCase());
        }

        /** He stands at `to` from now on (a slot clear of another's chat balloon). */
        public void shift(Point to) {
            at = to;
            SPOTS.put(charId, to);
            TOWNS.put(charId, town());
        }

        /** Where he stands: beside Lakelis, each bot at a spot of his own (no two within a click's width). */
        public Point spot(MapleMap map) {
            if (at == null) {
                at = claim(map, null, Integer.MAX_VALUE);
            }
            return at;
        }

        /** Now and then a small thing real players do while they wait; a shift moves his spot to a free one close by. */
        public Idle idle(MapleMap map, long now, Random rnd) {
            if (idleAt == 0) {
                idleAt = now + IDLE_MIN_MS / 2 + (long) (rnd.nextDouble() * IDLE_MIN_MS);
            }
            if (now < idleAt || at == null) {
                return Idle.NONE;
            }
            idleAt = now + IDLE_MIN_MS + (long) (rnd.nextDouble() * (IDLE_MAX_MS - IDLE_MIN_MS));
            return switch (rnd.nextInt(2)) {
                case 0 -> Idle.TURN;
                default -> {
                    Point to = claim(map, at, LOBBY_GAP_PX * 3);
                    at = to == null ? at : to;
                    yield Idle.SHIFT;
                }
            };
        }

        /** The free candidate nearest Lakelis (within `reach` of `from` when given); a spot he already holds is skipped. */
        private Point claim(MapleMap map, Point from, int reach) {
            synchronized (SPOTS) {
                for (int gap = LOBBY_GAP_PX; gap >= (from == null ? SPOT_STEP_PX : LOBBY_GAP_PX); gap -= SPOT_STEP_PX) { // no room left by the sign (Eos Tower: 19 spots): he squeezes in between two
                    for (Point p : candidates(map, pq().npc())) {
                        if ((from == null || p.distance(from) <= reach && p.distance(from) > 0) && free(p, gap)) {
                            SPOTS.put(charId, p);
                            TOWNS.put(charId, town());
                            return p;
                        }
                    }
                }
            }
            return null;
        }

        private boolean free(Point p, int gap) {
            return SPOTS.entrySet().stream().noneMatch(e -> e.getKey() != charId && TOWNS.getOrDefault(e.getKey(), 0) == town() && e.getValue().distance(p) < gap);
        }
    }

    public enum Idle { NONE, TURN, SHIFT }

    /** Ground points around Lakelis, nearest first: the ground on both sides, then the platforms near it. */
    static List<Point> candidates(MapleMap map) {
        return candidates(map, LAKELIS);
    }

    static List<Point> candidates(MapleMap map, int npc) {
        return CANDIDATES.computeIfAbsent(map.getId(), id -> {
            BotNav nav = BotNav.of(map);
            List<Point> out = new ArrayList<>();
            for (BotTown.Spot s : BotTown.spots(id)) {
                if (s.kind() == BotTown.Kind.NPC && s.seat() == npc && nav != null) {
                    Point g = nav.groundNear(s.x(), s.y(), 40);
                    g = g != null ? g : new Point(s.x(), s.y());
                    for (int x = -LOBBY_CAP * LOBBY_GAP_PX; x <= LOBBY_CAP * LOBBY_GAP_PX; x += SPOT_STEP_PX) {
                        Point p = nav.groundNear(g.x + x, g.y, 40);
                        if (p != null && nav.standable(nav.platformAt(p), p.x)) {
                            out.add(p);
                        }
                    }
                    for (BotNav.Plat pl : nav.platformAt(g) < 0 ? List.<BotNav.Plat>of() : nav.near(nav.platformAt(g), g, LOBBY_PLATS)) {
                        if (pl.x2() - pl.x1() < 2 * LOBBY_GAP_PX) { // a stair step (Eos Tower 101st floor): players wait on the floors, not on the steps up
                            continue;
                        }
                        for (int x = pl.x1() + LOBBY_GAP_PX; x <= pl.x2(); x += SPOT_STEP_PX) {
                            Point p = nav.groundNear(x, pl.y(), 10);
                            if (p != null && nav.standable(pl.id(), x)) {
                                out.add(p);
                            }
                        }
                    }
                    Point at = g;
                    out.sort(java.util.Comparator.comparingDouble(p -> p.distance(at)));
                }
            }
            return List.copyOf(out);
        });
    }

    // ---- the quest ----

    /** The bot's own state in the quest. */
    public static final class Run {
        public boolean waits; // set while he stands on his platform for its respawn: the fight does not pull him off to another
        public boolean hunt; // set while he hunts: BotKpq's targets are fair game whoever hit them first
        public boolean snipe; // Ludi PQ: a shot at a mob on a ledge no walk reaches, at the weapon's whole range (BotLpq)
        int map;
        long talkAt, dropAt;
        boolean rewardTried;
        int targetOid, lootOid;
        Character giveTo; // a party member asked for the run's items: he brings them all to him
        int home = -1; // the spawn platform he hunts on
        long homeEmptyAt;
        int stood = -1, shunned = -1; // the platform he last stood on; the one he was last knocked off
        long stoodAt, shunnedUntil;
        int bushOid; // Henesys PQ: the bush he beats for a seed (BotHpq)
        long since; // when he came to this map
        int toldLeft = -1; // the coupons still missing he last told the party
        long toldAt;
    }

    /** True when he is busy with the quest this tick; false: he plays on as a party member who follows the leader. */
    public static boolean tick(Bot b, Point pos, long now) {
        Run run = b.kpq;
        run.hunt = run.waits = false;
        Character c = b.bot;
        MapleMap map = c.getMap();
        EventInstanceManager eim = c.getEventInstance();
        Script s = script();
        Character lead = b.leader();
        int stage = map.getId() - s.firstMap() + 1;
        if (eim == null || stage < 1 || map.getId() > s.bonusMap() || lead == null || eim.isEventLeader(c)
                || !c.isAlive() || b.body == null) {
            return false;
        }
        arrived(run, map.getId());
        int last = s.bonusMap() - s.firstMap();
        boolean cleared = eim.getProperty(stage + "stageclear") != null;
        if (stage == last && cleared) {
            return reward(b, run, map, pos, now);
        }
        if (cleared || lead.getMap() != map) {
            return false;
        }
        if (map.getId() == s.bonusMap()) {
            return hunt(b, run, map, pos, now, id -> true, false);
        }
        return switch (stage) {
            case 1 -> stage1(b, run, eim, lead, map, pos, now);
            case 5 -> stage5(b, run, lead, map, pos, now);
            default -> false;
        };
    }

    /** A new stage: what he held on the last one is not his here. */
    static void arrived(Run run, int mapId) {
        if (run.map != mapId) {
            run.map = mapId;
            run.since = server.bot.BotClock.now();
            run.bushOid = 0;
            run.rewardTried = false;
            run.targetOid = run.lootOid = 0;
            run.home = -1;
            run.homeEmptyAt = 0;
        }
    }

    /** Cloto's question (his number is in the event's grid after the first talk), the coupons, the pass, the leader. */
    private static boolean stage1(Bot b, Run run, EventInstanceManager eim, Character lead, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        int q = eim.gridCheck(c);
        if (q == 0) { // his pass is the leader's; then he helps kill and leaves the coupons to the others
            boolean holding = c.getItemQuantity(PASS, false) > 0 && gathered(b, lead, map, PASS, eim.getPlayerCount() - 1);
            if (holding && reachable(b, map, pos, lead.getPosition()) && deliver(b, run, lead, map, pos, PASS, Integer.MAX_VALUE, now)) {
                if (c.getItemQuantity(PASS, false) == 0) {
                    say(c, "pass is at ur feet");
                }
                return true;
            }
            int left = c.getItemQuantity(COUPON, false);
            Character mate = shortest(b, eim, map); // his coupons go to the teammate nearest his count, once they cover what he lacks
            boolean toMate = mate != null && reachable(b, map, pos, mate.getPosition());
            if (left > 0 && (mate == null || toMate && left >= Math.min(left(mate, eim), HANDOVER)) && (mate != null ? deliver(b, run, mate, map, pos, COUPON, left, now) : drop(b, run, COUPON, left, now))) {
                return true;
            }
            if (!hunt(b, run, map, pos, now, id -> mate != null && id == COUPON, true)) { // nothing to kill or loot: he waits near who he owes his pass or coupons
                if (holding) {
                    deliver(b, run, lead, map, pos, PASS, Integer.MAX_VALUE, now);
                } else if (left > 0 && toMate) {
                    deliver(b, run, mate, map, pos, COUPON, left, now);
                }
            }
            return true;
        }
        int[] answers = script().answers();
        if (q < 0 || q > answers.length) {
            return talk(b, run, CLOTO, map, pos, now);
        }
        int have = c.getItemQuantity(COUPON, false);
        int missing = answers[q - 1] - have;
        if (missing > 0 && missing != run.toldLeft && (run.toldLeft < 0 || now - run.toldAt >= SAY_MIN_MS)) { // his count in party chat: when he gets the question, then now and then
            say(c, run.toldLeft < 0 ? "need " + missing + " coupons" : missing + " more");
            run.toldLeft = missing;
            run.toldAt = now;
        }
        if (missing < 0) { // the extras go to the teammate nearest to his count, else down where he stands
            Character mate = shortest(b, eim, map);
            return mate != null && reachable(b, map, pos, mate.getPosition()) ? deliver(b, run, mate, map, pos, COUPON, -missing, now) : drop(b, run, COUPON, -missing, now);
        }
        if (have == answers[q - 1]) {
            return talk(b, run, CLOTO, map, pos, now);
        }
        Character mate = shortest(b, eim, map);
        int mateLeft = mate == null ? 0 : left(mate, eim);
        if (mate != null && mateLeft < missing && mateLeft <= have && reachable(b, map, pos, mate.getPosition())) { // the team's coupons finish the nearest pass first
            return deliver(b, run, mate, map, pos, COUPON, mateLeft, now);
        }
        hunt(b, run, map, pos, now, id -> id == COUPON, false); // nothing in reach: he waits for the respawn where he is, not back at the leader
        return true;
    }

    /** The passes the slimes drop go to the leader's feet until he has what Cloto asks for. */
    private static boolean stage5(Bot b, Run run, Character lead, MapleMap map, Point pos, long now) {
        int need = script().passes();
        int has = lead.getItemQuantity(PASS, false);
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == PASS && it.isPlayerDrop()) {
                has += it.getItem().getQuantity();
            }
        }
        boolean holding = b.bot.getItemQuantity(PASS, false) > 0 && has < need && gathered(b, lead, map, PASS, need);
        if (holding && reachable(b, map, pos, lead.getPosition()) && deliver(b, run, lead, map, pos, PASS, Integer.MAX_VALUE, now)) {
            return true;
        }
        if (lead.getItemQuantity(PASS, false) < need && hunt(b, run, map, pos, now, id -> id == PASS, false)) {
            return true;
        }
        return holding && deliver(b, run, lead, map, pos, PASS, Integer.MAX_VALUE, now); // no way up to him (the spawn ledge): the hunt done, he waits as near as he gets
    }

    /**
     * The party has `need` of the item here: the leader's, what lies dropped, what the run's others on the map hold. Bots hand them over all
     * together once it does, not one at a time as each is found (the leader's "give passes" still brings them at once).
     */
    static boolean gathered(Bot b, Character lead, MapleMap map, int item, int need) {
        int n = lead.getItemQuantity(item, false);
        for (MapObject o : map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == item && it.isPlayerDrop()) {
                n += it.getItem().getQuantity();
            }
        }
        for (Character p : map.getAllPlayers()) {
            if (p != lead && p.getEventInstance() != null && p.getEventInstance() == b.bot.getEventInstance()) {
                n += p.getItemQuantity(item, false);
            }
        }
        return n >= need;
    }

    static boolean reachable(Bot b, MapleMap map, Point pos, Point to) {
        BotNav nav = BotNav.of(map);
        if (nav == null || b.body == null) {
            return true;
        }
        int here = nav.platformOf(b.body.phys, pos), there = nav.platformAt(to);
        return here < 0 || there < 0 || here == there || nav.bfs(here).containsKey(there);
    }

    /** The party's last stage is cleared: Cloto gives him his prize and warps him to the bonus stage. */
    static boolean reward(Bot b, Run run, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        if (c.getClient().getCM() != null) {
            if (now >= run.talkAt) {
                run.talkAt = now + TALK_GAP_MS;
                run.rewardTried = true;
                NPCScriptManager.getInstance().action(c.getClient(), (byte) 1, (byte) 0, -1);
            }
            return true;
        }
        return !run.rewardTried && talk(b, run, CLOTO, map, pos, now);
    }

    /** Walks to the NPC and clicks him (the client's talk packet); true while that is under way. */
    static boolean talk(Bot b, Run run, int npcId, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        NPC n = BotTravel.npc(c, npcId);
        if (n == null) {
            return false;
        }
        Point at = n.getPosition();
        if (!server.bot.life.BotTravel.clickable(pos, at)) {
            return b.move.inMotion() || b.move.go(map, pos, at, TALK_STOP_X);
        }
        if (now >= run.talkAt) {
            run.talkAt = now + TALK_GAP_MS;
            if (c.getClient().getCM() != null) {
                NPCScriptManager.getInstance().dispose(c.getClient());
            }
            NPC_TALK.handlePacket(BotPackets.in(BotActs.npcTalk(n.getObjectId())), c.getClient());
        }
        return true;
    }

    /** Walks to the leader and drops all he holds of the item at his feet. */
    /** Asked for the passes (coupons, keys): every one of the run's items he holds goes to who asked, then he plays on. */
    public static boolean handOver(Bot b, Point pos, long now) {
        Run run = b.kpq;
        Character to = run.giveTo;
        EventInstanceManager eim = b.bot.getEventInstance();
        if (to == null) {
            return false;
        }
        if (eim == null || to.getEventInstance() != eim || to.getMap() != b.bot.getMap() || !b.bot.isAlive()) {
            run.giveTo = null;
            return false;
        }
        for (int id : eim.getExclusiveItems()) {
            int n = b.bot.getItemQuantity(id, false);
            if (n > 0) {
                return deliver(b, run, to, b.bot.getMap(), pos, id, n, now);
            }
        }
        run.giveTo = null;
        return false;
    }

    /** How many of the run's items he holds. */
    public static int runItems(Character c) {
        EventInstanceManager eim = c.getEventInstance();
        int n = 0;
        for (int id : eim == null ? java.util.Set.<Integer>of() : eim.getExclusiveItems()) {
            n += c.getItemQuantity(id, false);
        }
        return n;
    }

    static boolean deliver(Bot b, Run run, Character lead, MapleMap map, Point pos, int itemId, int qty, long now) {
        Point to = lead.getPosition();
        if (Math.abs(pos.x - to.x) > DROP_NEAR_X || Math.abs(pos.y - to.y) > DROP_NEAR_Y) {
            if (b.move.inMotion() || b.move.go(map, pos, to, DROP_STOP_X) || !b.move.noWay) {
                return true;
            }
            Point near = nearest(b, map, pos, to); // no way to him: as near as he gets, and he waits there
            if (near != null && (Math.abs(near.x - pos.x) > DROP_STOP_X || Math.abs(near.y - pos.y) > DROP_NEAR_Y)) {
                b.move.go(map, pos, near, DROP_STOP_X);
            }
            return true;
        }
        return drop(b, run, itemId, qty, now);
    }

    /** The spot he can walk to that is nearest `to`, or null. */
    private static Point nearest(Bot b, MapleMap map, Point pos, Point to) {
        BotNav nav = BotNav.of(map);
        int here = nav == null || b.body == null ? -1 : nav.platformOf(b.body.phys, pos);
        if (here < 0) {
            return null;
        }
        Point best = null;
        for (BotNav.Plat p : nav.plats.values()) {
            if (p.id() == here || nav.bfs(here).containsKey(p.id())) {
                Point at = new Point(Math.max(p.x1() + WAIT_EDGE_X, Math.min(p.x2() - WAIT_EDGE_X, to.x)), p.y());
                if (best == null || at.distance(to) < best.distance(to)) {
                    best = at;
                }
            }
        }
        return best;
    }

    /** The bot of his party on this map still short of coupons who needs the fewest, or null. */
    private static Character shortest(Bot b, EventInstanceManager eim, MapleMap map) {
        Character best = null;
        int bestLeft = Integer.MAX_VALUE;
        for (Bot o : server.bot.BotRoster.on(map)) {
            Character m = o.bot;
            int left = m == null || o == b || m.getMap() != map ? 0 : left(m, eim);
            if (left > 0 && left < bestLeft) {
                best = m;
                bestLeft = left;
            }
        }
        return best;
    }

    /** His answer in chat to "how many more?" in stage 1: his own count from Cloto's question, not the model's guess; null when it is not that question or he has none. */
    public static String couponReply(Character c, String text) {
        EventInstanceManager eim = c.getEventInstance();
        if (eim == null || c.getMapId() != script().firstMap() || !text.matches("(?is).*\\b(how (many|much)|coupons?|tickets?)\\b.*")) {
            return null;
        }
        int q = eim.gridCheck(c), have = c.getItemQuantity(COUPON, false);
        if (q == 0) {
            return "got my pass";
        }
        if (q < 1 || q > script().answers().length) {
            return null;
        }
        int missing = script().answers()[q - 1] - have;
        return missing > 0 ? missing + " more" : missing == 0 ? "got all of them" : "got all, " + -missing + " spare";
    }

    /** Coupons he still lacks for his question (0 without one). */
    private static int left(Character m, EventInstanceManager eim) {
        int[] answers = script().answers();
        int q = eim.gridCheck(m);
        return q >= 1 && q <= answers.length ? answers[q - 1] - m.getItemQuantity(COUPON, false) : 0;
    }

    /** One line in party chat, the way the client sends it. */
    static void say(Character c, String text) {
        if (c.getParty() != null) {
            c.getWorldServer().partyChat(c.getParty(), text, c.getName());
            server.bot.BotTalk.emit(c, null, server.bot.BotTalk.Kind.SAY, server.bot.BotTalk.Chan.PARTY, 0, 0, 0, text, "template");
        }
    }

    /** The client's drop: the item-move packet to the ground. */
    static boolean drop(Bot b, Run run, int itemId, int qty, long now) {
        if (now < run.dropAt) {
            return true;
        }
        Character c = b.bot;
        for (Item it : c.getInventory(InventoryType.ETC).list()) {
            if (it.getItemId() == itemId) {
                ITEM_MOVE.handlePacket(BotPackets.in(BotActs.drop(0, InventoryType.ETC, it.getPosition(), (short) Math.min(qty, it.getQuantity()))), c.getClient());
                run.dropAt = now + DROP_GAP_MS;
                return true;
            }
        }
        return false;
    }

    /** Kills the nearest mob of the map and loots what `want` accepts (and mesos), through the bot's own fight; `collect`: any wanted drop he can reach comes before his mobs. */
    static boolean hunt(Bot b, Run run, MapleMap map, Point pos, long now, IntPredicate want, boolean collect) {
        run.hunt = true;
        if (b.move.inMotion()) { // on a rope or in the air the hop in progress keeps its keys, like talk and deliver
            return true;
        }
        BotNav nav = BotNav.of(map);
        int here = nav == null || b.body == null ? -1 : nav.platformOf(b.body.phys, pos);
        Map<Integer, BotNav.Edge> reach = here < 0 ? Map.of() : nav.bfs(here);
        IntPredicate reachable = p -> p == here || reach.containsKey(p);
        if (here >= 0 && b.body.phys.onGround()) {
            if (here != run.stood && b.hurt.knockedAt > run.stoodAt) { // knocked off his platform (also one he had just reached, before a tick saw him on it): he fights where he landed and leaves that one alone a while
                run.shunned = run.home;
                run.shunnedUntil = now + SHUN_MS;
                run.home = nav.mobPlatforms(map).contains(here) ? here : -1;
                run.targetOid = 0;
            }
            run.stood = here;
            run.stoodAt = now;
        }
        Monster mob = mob(b, run, map, pos, nav, here, reach, now);
        MapItem loot = loot(b, run, map, pos, want, nav, reachable, here, reach, collect || mob == null);
        if (mob == null && loot == null) {
            run.waits = run.home >= 0 && run.home == here;
            return run.home >= 0 && run.home != here && nav.plats.containsKey(run.home) && b.move.go(map, pos, nav.plats.get(run.home).centre(), TALK_STOP_X); // back to his platform for the respawn
        }
        b.engage.fight(map, pos, now, mob, loot, loot != null && loot.getMeso() == 0); // a wanted drop (coupon, pass) before walking to the next mob: it may lie far off, from someone else's kill
        return true;
    }

    /** His own spawn platform, one no other bot of the map holds while there is one: the mob nearest by walk there; with that platform empty he waits there up to one respawn of the stage, then takes the nearest mob elsewhere and holds its platform. Never a mob he cannot reach or gave up on. */
    private static Monster mob(Bot b, Run run, MapleMap map, Point pos, BotNav nav, int here, Map<Integer, BotNav.Edge> reach, long now) {
        Monster cur = run.targetOid == 0 ? null : map.getMonsterByOid(run.targetOid);
        if (cur != null && cur.isAlive() && !b.target.ignores(cur.getObjectId()) && walk(nav, here, reach, pos, cur.getPosition()) < Long.MAX_VALUE) {
            return cur;
        }
        Set<Integer> held = new java.util.HashSet<>(), taken = new java.util.HashSet<>();
        for (Bot o : server.bot.BotRoster.on(map)) {
            if (o != b && o.bot != null && o.bot.getMap() == map && o.kpq.map == map.getId()) {
                held.add(o.kpq.home);
                taken.add(o.kpq.targetOid);
            }
        }
        if (now < run.shunnedUntil) {
            held.add(run.shunned);
        }
        Monster home = null, free = null, near = null, any = null;
        long homeD = Long.MAX_VALUE, freeD = Long.MAX_VALUE, nearD = Long.MAX_VALUE, anyD = Long.MAX_VALUE;
        int shunned = now < run.shunnedUntil ? run.shunned : -2;
        for (Monster m : map.getAllMonsters()) {
            if (!m.isAlive() || m.getStats().isFriendly() || b.target.ignores(m.getObjectId()) || neverHits(b.bot, m.getId(), m.getLevel())
                    || !m.isBoss() && m.getLevel() > b.bot.getLevel() + 10) { // owner: no swinging at an Iron Hog (lv 42) he can never kill on a bonus stage
                continue;
            }
            long d = walk(nav, here, reach, pos, m.getPosition());
            if (taken.contains(m.getObjectId()) && d < Long.MAX_VALUE) { // a teammate's mob only when nothing else is left
                d += 1_000_000;
            }
            int p = nav == null ? -1 : nav.platformAt(m.getPosition());
            if (p == run.home && p >= 0 && d < homeD) {
                home = m;
                homeD = d;
            }
            if (!held.contains(p) && !taken.contains(m.getObjectId()) && d < freeD) {
                free = m;
                freeD = d;
            }
            if (p != shunned && d < nearD) {
                near = m;
                nearD = d;
            }
            if (d < anyD) {
                any = m;
                anyD = d;
            }
        }
        Monster best = home;
        if (home != null) {
            run.homeEmptyAt = now;
        } else if (run.home < 0 || !respawns(map.getId()) || now - run.homeEmptyAt >= RESPAWN_MS) {
            best = free != null && (near == null || freeD <= nearD + DETOUR_PX) ? free : near != null ? near : any;
            run.home = best == null || nav == null ? -1 : nav.platformAt(best.getPosition());
            run.homeEmptyAt = now;
        }
        run.targetOid = best == null ? 0 : best.getObjectId();
        return best;
    }

    /** Length of his walk to `to` along the route's hops (MAX_VALUE: no route). */
    private static long walk(BotNav nav, int here, Map<Integer, BotNav.Edge> reach, Point pos, Point to) {
        if (nav == null) {
            return Math.abs(to.x - pos.x) + 2L * Math.abs(to.y - pos.y);
        }
        int dest = nav.platformAt(to);
        java.util.List<BotNav.Edge> hops = here < 0 ? null : dest == here ? java.util.List.of() : BotNav.path(reach, here, dest);
        if (hops == null) {
            return Long.MAX_VALUE;
        }
        long d = 0;
        int x = pos.x, y = pos.y;
        for (BotNav.Edge e : hops) {
            d += Math.abs(e.x() - x) + Math.abs(e.toY() - y);
            x = e.landX();
            y = e.toY();
        }
        return d + Math.abs(to.x - x) + Math.abs(to.y - y);
    }

    /** The nearest wanted drop he can reach: on his platform, else (idle, or the drop lay there long enough that no one nearer took it) anywhere. */
    private static MapItem loot(Bot b, Run run, MapleMap map, Point pos, IntPredicate want, BotNav nav, IntPredicate reachable, int here, Map<Integer, BotNav.Edge> reach, boolean idle) {
        Character c = b.bot;
        MapItem best = null;
        long bestD = Long.MAX_VALUE;
        Set<Integer> claimed = new java.util.HashSet<>();
        for (Bot o : server.bot.BotRoster.on(map)) {
            if (o != b && o.bot != null && o.bot.getMap() == map && o.kpq.map == map.getId()) {
                claimed.add(o.kpq.lootOid);
            }
        }
        for (MapObject o : map.getMapObjects()) {
            if (o.getType() == MapObjectType.ITEM && o instanceof MapItem it && !it.isPickedUp() && it.getDropper() != c && it.canBePickedBy(c) && !server.bot.fight.BotLoot.belongsToPlayer(map, c, it)
                    && !b.target.ignores(it.getObjectId()) && !(it.isPlayerDrop() && c.getEventInstance() != null && c.getEventInstance().gridCheck(c) == 0) && (nav == null || reachable.test(nav.platformAt(it.getPosition())) && (idle || it.isPlayerDrop() || it.age() >= LOOT_WAIT_MS || it.getObjectId() == run.lootOid || nav.platformAt(it.getPosition()) == here))
                    && (it.getMeso() > 0 ? nav == null || nav.platformAt(it.getPosition()) == here : want.test(it.getItemId()) && InventoryManipulator.checkSpace(c.getClient(), it.getItemId(), it.getItem().getQuantity(), ""))) {
                long d = walk(nav, here, reach, pos, it.getPosition());
                if (it.getObjectId() == run.lootOid) {
                    d = -1;
                } else if (claimed.contains(it.getObjectId())) { // a teammate is on his way to it: his only when it lies at his feet
                    d = nav != null && nav.platformAt(it.getPosition()) == here && d < Long.MAX_VALUE ? d + 1_000_000 : Long.MAX_VALUE;
                }
                if (d < bestD) {
                    best = it;
                    bestD = d;
                }
            }
        }
        run.lootOid = best == null ? 0 : best.getObjectId();
        return best;
    }
}
