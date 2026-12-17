package server.bot.life;

import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotRoster;
import server.bot.JobFamily;
import server.bot.brain.BotData;
import server.maps.MapleMap;

import client.Character;
import client.Job;
import client.JobAdvance;
import client.QuestGrants;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;

/**
 * Solo life: with no leader and no order he decides where he is, nothing else (fighting is the farm-map code). He trains on the map
 * BotTravelMap.trainingMap picks for his numbers (chosen on a background thread), walks there, takes his job when it is due, and after a
 * death in town sometimes rests a while before he trains again.
 */
public final class BotSolo {
    // Behaviour constants, not game formulas:
    static final double REST_CHANCE = 0.25; // share of respawns after which he rests in town instead of going straight back
    static final long REST_MS = 60_000;
    static final long RETRY_MS = 30_000; // wait before choosing again when no map suits him
    static final long AFK_MIN_MS = 120_000, AFK_MAX_MS = 600_000; // how long he sits when no spot is free
    static final long AVOID_MS = 300_000; // a map he could not reach is skipped this long
    static final long LOST_MS = 1_800_000; // a map that beat him (potions burning, no kills, stuck over and over) is skipped this long
    static final long JOB_CHECK_MS = 10_000;
    public static final int CLASSIC_HITS = 3; // on a classic map of his level he need only survive this many hits of the hardest mob (BotTravel.SURVIVE_HITS elsewhere)
    public static final double STAY_SHARE = 0.5; // after a level-up he stays on a map that still suits and scores at least this share of the best one
    static final double MIN_WORTH = 0.01; // pull floor of a map worth little (or that he only survives), so it can still be drawn
    static final int FAR_LEGS = 3 * BotTravel.WALK_LEGS; // a map he can only warp to counts as this many legs away
    static final long LOOK_MS = 180_000, SNAP_MS = 5_000; // he looks for an emptier map every 3 to 6 minutes; the crowd count is shared and at most SNAP_MS old
    static final int CROWD = 2, GAIN = 2; // he leaves a map holding this many others for one holding this many fewer
    static final int WARP_ONLY = Integer.MAX_VALUE / 2; // a map with no walk from his town lies beyond every walkable one
    static final long BORED_MIN_MS = 1_200_000, BORED_MAX_MS = 2_400_000; // he picks his training map afresh every 20 to 40 minutes
    static final long CROWD_HOP_MS = 20_000; // behaviour: tries to change channel for a free spot this often
    static final long HOP_MS = 600_000; // after changing channel he stays on it at least this long
    static final int STRETCH = 10; // owner: when every map of his band is full he takes one this many levels off it (mobs he can kill and survive), not a town
    private static final Map<Long, Long> FULL = new ConcurrentHashMap<>(); // channel << 32 | map -> until when a bot's finding it crowded keeps it full for the others
    private static final ThreadLocal<Integer> OPEN = new ThreadLocal<>(); // size of the last `open` pool a choice on this thread drew from
    /** The planned job path per bot (Warrior -> Fighter -> Crusader -> Hero): the one place the default is named. */
    static final List<Integer> DEFAULT_PLAN = List.of(100, 110, 111, 112);

    private static final ExecutorService CHOOSER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-training-map");
        t.setDaemon(true);
        return t;
    });

    /** Returns once every training-map choice started so far is done (tests: no real-time waiting). */
    public static void awaitChoices() throws Exception {
        CHOOSER.submit(() -> { }).get();
    }

    private final Bot b;
    private int choice = -1; // the training map
    private int choiceLevel; // the level it was chosen for
    private Future<Integer> pending;
    private volatile int claim = -1; // the map his pending choice took, so the next to choose sees it filled
    private int pendingLevel;
    private String why; // what made him look for a map, logged with the pick
    private long retryAt, boredAt, bookAt, capAt, lookAt;
    private BotBook.Goal pendingGoal;
    private BotMapMarket.Market pendingMarket;
    private final BotMapLearn.Meter meter = new BotMapLearn.Meter();
    private long outSince; // when his map first showed as outleveled while he still lacks its cards
    private boolean collecting; // his training map still has mobs whose card he holds fewer than 5 of
    private volatile long hopAt; // earliest next channel change (or check for room on the other channels)
    private volatile int wide; // the slack he took a channel change for: his next choice (on that channel) allows it too
    private volatile int pool; // maps his pending choice could draw from
    private volatile int hopTo; // the channel his pending choice found room on, 0 for none
    private int ourDest = -1; // the trip he started himself; any other active trip is an order
    private int orderDest = -1;
    private int lastMap = -1;
    private long restUntil;
    private long jobAt;
    private int claimedLevel;
    private List<Integer> plan;
    public volatile boolean off; // BotWorld has him in town: he does not train

    public BotSolo(Bot b) {
        this.b = b;
    }

    /** True when he is resting and the rest of his thinking must wait. */
    public boolean tick(long now) {
        Character c = b.bot;
        int map = c.getMapId();
        int was = lastMap;
        lastMap = map;
        BotTravel t = b.travel;
        if (b.leader() != null || b.stay || b.farmSpot != null || off) {
            lastMap = -1;
            meter.map = -1;
            return false;
        }
        if (t.active() && t.dest() != ourDest) { // a trip somebody ordered: his own is gone with it, and its end is no failure of his map
            meter.map = -1;
            orderDest = t.dest();
            ourDest = -1;
            return false;
        }
        if (orderDest >= 0 && !t.active()) { // he trains where the order took him until his next level
            if (map == orderDest && BotZones.trainable(map, BotTravelMap.node(map).mobs())) { // a town he was sent through is no map to train on
                choice = orderDest;
                choiceLevel = c.getLevel();
                outSince = 0;
            }
            orderDest = -1;
            return false;
        }
        if (ourDest >= 0 && !t.active()) {
            if (map != ourDest) {
                b.avoid.put(ourDest, now + AVOID_MS); // no route: pick another map
            }
            ourDest = -1;
        }
        if (was != -1 && map != was && map != choice && ourDest < 0) { // moved without his own trip: the death respawn
            restUntil = Bot.rng().nextDouble() < REST_CHANCE ? now + REST_MS : 0;
        }
        BotMapLearn.watch(c.getId(), meter, map == choice ? choice : -1, b.stats, () -> perSwing(meter.map(), BotTravel.Fighter.of(c), pendingMarket));
        pick(c, now);
        if (now < restUntil && !t.active() && c.getMap().isTown()) { // not on a trip (its walk comes after this) and not in a field among mobs
            b.note("mode", "rest in town");
            BotChair.sit(c);
            return true;
        }
        if (ourDest == choice && t.active() && b.rest.resting()) { // low HP, no potion (a death respawn): rest first, do not walk the trip on into the mobs
            t.cancel();
            ourDest = -1;
        }
        if (choice >= 0 && map != choice && ourDest < 0 && !t.active() && !b.rest.resting() && !b.shopper.running() && !b.shopper.holdsTraining() && b.avoid.getOrDefault(choice, 0L) <= now) {
            t.to(choice, blocked(now));
            ourDest = choice;
            b.note("mode", "travel to training map " + choice);
        }
        return false;
    }

    /** No calm platform to rest on: his own trip to the town; he trains again once he has recovered. */
    public void toTown(int town) {
        if (orderDest < 0) {
            b.travel.to(town, blocked(BotClock.now()));
            ourDest = town;
        }
    }

    /** Takes a finished choice, and starts a new one at level-up, when the map must be left or when he has none. */
    static final int BROKE_EASIER = 5; // owner: no HP potion and no mesos for one, he trains this many levels under his band until he can buy some
    private boolean poor;
    private long brokeAt;

    /** No HP potion left and none he can pay for. */
    static boolean broke(Character c) {
        return c.getInventory(client.inventory.InventoryType.USE) != null && server.bot.shop.BotShopData.count(server.bot.shop.BotShopData.uses(c), server.bot.shop.BotShopData.Kind.HP) == 0 && !server.bot.shop.BotShop.affordable(c);
    }

    private void pick(Character c, long now) {
        if (pending != null && pending.isDone()) {
            int m = -1;
            try {
                m = pending.get();
            } catch (Exception e) {
                Bot.log.error("[bot] training map choice failed", e);
            }
            pending = null;
            outSince = m >= 0 && m == choice && pendingGoal != null && pendingGoal.outleveled()[0] ? outSince > 0 ? outSince : now : 0;
            choiceLevel = pendingLevel;
            if (!"crowd".equals(why)) {
                boredAt = now + BORED_MIN_MS + (long) (Bot.rng().nextDouble() * (BORED_MAX_MS - BORED_MIN_MS));
            }
            if (m >= 0) {
                if (m != choice) {
                    BotEvents.emit(c, BotEvents.Kind.TRAIN_PICK, m, 0, pool, 0, why);
                    int item = pendingMarket == null ? 0 : BotMapMarket.target(m, pendingMarket);
                    if (item > 0) {
                        BotEvents.emit(c, BotEvents.Kind.FARM, 0, 0, 0, 0, "target " + item);
                    }
                    BotMapMarket.camp(m, c.getId(), pendingMarket, now);
                }
                choice = m;
                if (!b.shopper.running()) { // a shop trip goes on: he trains after it
                    ourDest = -1;
                    b.travel.cancel();
                }
                if (hopTo > 0) { // the same map has fewer bots on another channel (back from the Free Market on channel 1, say)
                    b.changeChannel(hopTo);
                }
            } else {
                retryAt = now + RETRY_MS;
                if (hopTo > 0) { // every map of his channel is full: he changes channel like a player
                    b.changeChannel(hopTo);
                    retryAt = now;
                } else if (BotWorld.resident(c.getId())) {
                    full = true;
                } else {
                    afk(c, now);
                }
            }
            claim = -1;
        }
        if (now >= bookAt) {
            bookAt = now + JOB_CHECK_MS;
            BotBook.Goal g = choice >= 0 ? BotBook.of(c) : null;
            collecting = g != null && g.missing(choice) > 0;
        }
        if (choice >= 0 && c.getMapId() == choice && now >= capAt) {
            capAt = now + CROWD_HOP_MS;
            if (over(c.getClient().getChannel())) {
                crowded(now);
            }
        }
        boolean crowd = false;
        if (pending == null && choice >= 0 && c.getMapId() == choice && now >= lookAt && c.getClient() != null) {
            lookAt = now + LOOK_MS + (long) (Bot.rng().nextDouble() * LOOK_MS);
            crowd = alongside(c.getClient().getChannel(), choice, now) >= CROWD;
        }
        boolean bored = boredAt > 0 && now >= boredAt;
        boolean giveUp = collecting && outSince > 0 && now - outSince >= BotBook.GIVE_UP_MS;
        boolean leave = choice >= 0 && (b.avoid.getOrDefault(choice, 0L) > now || giveUp || bored && !collecting);
        boolean broke = false;
        if (choice >= 0 && now >= brokeAt) {
            brokeAt = now + 30_000;
            broke = broke(c) != poor;
        }
        if (pending == null && now >= retryAt && (choice < 0 || c.getLevel() != choiceLevel || leave || bored || crowd || broke)) {
            poor = broke(c);
            Set<Integer> skip = new HashSet<>();
            b.avoid.forEach((m, until) -> {
                if (until > now) {
                    skip.add(m);
                }
            });
            BotTravel.Fighter f = BotTravel.Fighter.of(c);
            int from = c.getMapId();
            boolean boat = BotTravel.sails(c);
            int ch = c.getClient().getChannel();
            Set<Integer> invited = BotWorld.invitedMaps(c.getId());
            pendingLevel = c.getLevel();
            int level = poor ? Math.max(1, c.getLevel() - BROKE_EASIER) : c.getLevel();
            int current = leave || broke ? -1 : choice;
            why = broke ? (poor ? "broke" : "restocked") : choice < 0 ? "new" : b.avoid.getOrDefault(choice, 0L) > now ? "avoid" : giveUp ? "cards" : choiceLevel < 0 ? "town" : c.getLevel() != choiceLevel ? "level" : bored ? "bored" : "crowd";
            hopTo = 0;
            BotBook.Goal goal = BotBook.of(c);
            pendingGoal = goal;
            BotMapMarket.Market market = BotMapMarket.of(c);
            pendingMarket = market;
            boolean home = BotBuild.perma(c) != 0; // a perma-beginner stays on Victoria Island while it has room
            pending = CHOOSER.submit(() -> {
                Map<Integer, Map<Integer, Integer>> loads = loads();
                IntFunction<Map<Integer, Integer>> load = o -> loads.getOrDefault(o, Map.of());
                int slack = wide;
                wide = 0;
                boolean makesDo = true; // owner: every bot makes do with a map off his band before town
                Settle r = settle(from, level, f, boat, home ? offVictoria(from, boat, skip) : skip, invited, b.bot.getId() * 31L, current, goal, slack, ch, BotWorld.channels(), load, BotWorld::playerMaps,
                        now >= hopAt, makesDo, market); // counted here, one choice at a time, so each sees the claims of those before it
                if (home && r.map() < 0) { // nothing left in Victoria: anywhere
                    r = settle(from, level, f, boat, skip, invited, b.bot.getId() * 31L, current, goal, slack, ch, BotWorld.channels(), load, BotWorld::playerMaps,
                            now >= hopAt, makesDo, market);
                }
                int m = r.map();
                pool = OPEN.get() == null ? 0 : OPEN.get();
                claim = m;
                hopTo = r.hop();
                wide = r.wide();
                if (r.looked()) {
                    hopAt = now + (hopTo > 0 ? HOP_MS : 4 * RETRY_MS);
                }
                if (m >= 0 && m != current) {
                    hopTo = roomier(m, ch, load);
                }
                return m;
            });
        }
    }

    /** `skip` plus every reachable map off Victoria Island (map ids 1xxxxxxxx). */
    static Set<Integer> offVictoria(int from, boolean boat, Set<Integer> skip) {
        Set<Integer> all = new HashSet<>(skip);
        BotTravelMap.reach(from, boat, true).keySet().stream().filter(m -> m / 100_000_000 != 1).forEach(all::add);
        return all;
    }

    /** `hop` is the channel to change to (0 for none), `wide` the slack his next choice keeps; `looked` when he checked the other channels. */
    record Settle(int map, int hop, int wide, boolean looked) {
    }

    /**
     * His choice on channel `ch` and, when his band is full there, what a player does next: the same maps on another channel, else (if he is the kind to
     * make do) a map STRETCH levels off his band here, else the same on another channel. Nothing: he does something else in town.
     */
    static Settle settle(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> invited, long taste, int current, BotBook.Goal goal, int slack,
                         int ch, List<Integer> channels, IntFunction<Map<Integer, Integer>> load, IntFunction<Set<Integer>> players, boolean look, boolean makeDo) {
        return settle(from, level, f, boat, skip, invited, taste, current, goal, slack, ch, channels, load, players, look, makeDo, null);
    }

    static Settle settle(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> invited, long taste, int current, BotBook.Goal goal, int slack,
                         int ch, List<Integer> channels, IntFunction<Map<Integer, Integer>> load, IntFunction<Set<Integer>> players, boolean look, boolean makeDo, BotMapMarket.Market market) {
        int m = choose(from, level, f, boat, skip, players.apply(ch), invited, load.apply(ch), taste, current, goal, slack, market);
        if (m >= 0 || !look) {
            return new Settle(m, 0, 0, false);
        }
        int hop = elsewhere(from, level, f, boat, skip, invited, taste, ch, channels, load, players, 0);
        if (hop > 0 || !makeDo) {
            return new Settle(-1, hop, 0, true);
        }
        m = choose(from, level, f, boat, skip, players.apply(ch), invited, load.apply(ch), taste, -1, null, STRETCH, market);
        hop = m < 0 ? elsewhere(from, level, f, boat, skip, invited, taste, ch, channels, load, players, STRETCH) : 0;
        return new Settle(m, hop, hop > 0 ? STRETCH : 0, true);
    }

    private static int elsewhere(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> invited, long taste, int ch, List<Integer> channels,
                                 IntFunction<Map<Integer, Integer>> load, IntFunction<Set<Integer>> players, int slack) {
        for (int o : channels) {
            if (o != ch && choose(from, level, f, boat, skip, players.apply(o), invited, load.apply(o), taste, -1, null, slack) >= 0) {
                return o;
            }
        }
        return 0;
    }

    /** Set when every map and channel is full for a resident: BotWorld gives him something else to do and he tries again after it. */
    private volatile boolean full;

    boolean full() {
        return full;
    }

    boolean takeFull() {
        boolean f = full;
        full = false;
        return f;
    }

    /** Every map and channel is full: he goes to a town and sits on his chair a while, as a player does, then tries again. */
    void afk(Character c, long now) {
        restUntil = retryAt = now + AFK_MIN_MS + (long) (Bot.rng().nextDouble() * (AFK_MAX_MS - AFK_MIN_MS));
        if (!c.getMap().isTown()) {
            toTown(c.getMap().getReturnMap().getId());
        }
    }

    /** Maps he keeps out of on the way: a real player's and the ones he was sent away from. */
    private Set<Integer> blocked(long now) {
        Set<Integer> out = new HashSet<>(BotWorld.playerMaps(b.bot.getClient().getChannel()));
        b.avoid.forEach((m, until) -> {
            if (until > now) {
                out.add(m);
            }
        });
        out.remove(choice);
        return out;
    }

    /** No free stretch on this map: the same map on another channel that has room (a pause between tries, as a real change takes), else another map. */
    public void crowded(long now) {
        int map = b.bot.getMapId(), ch = b.bot.getClient().getChannel();
        if (now >= hopAt) {
            hopAt = now + CROWD_HOP_MS;
            Map<Integer, Map<Integer, Integer>> loads = loads();
            int o = roomier(map, ch, x -> loads.getOrDefault(x, Map.of()));
            if (o > 0) {
                b.changeChannel(o);
                return;
            }
        }
        leave(now);
    }

    /** The channel with the fewest bots on `map`, below its cap and below this one's, with no real player on it; 0 for none. */
    private static int roomier(int map, int ch, IntFunction<Map<Integer, Integer>> load) {
        int here = load.apply(ch).getOrDefault(map, 0), best = 0, fewest = Math.min(here, BotZones.capOf(map));
        for (int o : BotWorld.channels()) {
            int n = o == ch ? here : load.apply(o).getOrDefault(map, 0);
            if (o != ch && n < fewest && !BotWorld.playerMaps(o).contains(map)) {
                best = o;
                fewest = n;
            }
        }
        return best;
    }

    /** Over the cap of his map: as many bots ahead of him (by a hash of id and map, so the same ones are not always sent away) as it takes. */
    private boolean over(int ch) {
        int map = b.bot.getMapId(), ahead = 0;
        long mine = rank(b.bot.getId(), map);
        for (Bot o : BotRoster.bots()) {
            Character c = o.bot; // a bot logging out clears it mid-tick
            int slot = o.solo.slot();
            if (o != b && c != null && (slot == map || c.getMapId() == map) && c.getClient().getChannel() == ch && rank(c.getId(), map) < mine) {
                ahead++;
            }
        }
        return ahead >= BotZones.capOf(map);
    }

    private static volatile Map<Long, Integer> crowds = Map.of();
    private static volatile long crowdsAt;

    /** The others on `map` of channel `ch`, standing there or heading there: one count of all bots, shared and at most SNAP_MS old. */
    private static int alongside(int ch, int map, long now) {
        if (now - crowdsAt > SNAP_MS) {
            Map<Long, Integer> n = new HashMap<>();
            for (Bot o : BotRoster.bots()) {
                Character c = o.bot;
                if (c != null && c.getClient() != null) {
                    long k = (long) c.getClient().getChannel() << 32;
                    int m = o.solo.slot();
                    n.merge(k | (m >= 0 ? m : c.getMapId()), 1, Integer::sum);
                    if (m >= 0 && m != c.getMapId()) {
                        n.merge(k | c.getMapId(), 1, Integer::sum);
                    }
                }
            }
            crowds = n;
            crowdsAt = now;
        }
        return crowds.getOrDefault((long) ch << 32 | map, 0) - 1;
    }

    private static long rank(int id, int map) {
        return (id ^ (long) map << 32) * 0x9E3779B97F4A7C15L;
    }

    /** Crowded (no free mob for a while) or too hard (potions burning): he gives up his training map, even on the way to it, and picks another. */
    public void leave(long now) {
        if (b.bot != null && b.bot.getMapId() == choice) { // no free mob or stretch says something only on his training map
            if (!off && orderDest < 0 && b.bot.getClient() != null) {
                FULL.put((long) b.bot.getClient().getChannel() << 32 | choice, now + AVOID_MS);
            }
            leave(now, AVOID_MS);
        }
    }

    /** As `leave` for a map he cannot work: he does not come back to it soon. */
    public void lost(long now) {
        leave(now, LOST_MS);
    }

    /** Dead on the way to his training map: the route is too hard for him, so he drops that map and picks another. */
    public void died(long now) {
        if (b.bot.getMapId() != choice) {
            lost(now);
        }
    }

    private void leave(long now, long ms) {
        if (!off && choice >= 0 && orderDest < 0) {
            b.avoid.put(choice, Math.max(b.avoid.getOrDefault(choice, 0L), now + ms));
        }
    }

    /** The bots on each map, per channel (the cap is per map instance): where the others are, and where they are headed. One pass over all bots. */
    Map<Integer, Map<Integer, Integer>> loads() {
        Map<Integer, Map<Integer, Integer>> all = new HashMap<>();
        for (Bot o : BotRoster.bots()) {
            Character c = o.bot; // a bot logging out clears it mid-tick
            if (o.solo == this || c == null) {
                continue;
            }
            Map<Integer, Integer> out = all.computeIfAbsent(c.getClient().getChannel(), k -> new HashMap<>());
            int m = o.solo.slot();
            if (m >= 0) {
                out.merge(m, 1, Integer::sum); // the map he trains on or is heading for
            }
            if (m != c.getMapId()) {
                out.merge(c.getMapId(), 1, Integer::sum); // the map he stands on, passing through or not
            }
        }
        long now = BotClock.now();
        FULL.entrySet().removeIf(e -> e.getValue() <= now);
        FULL.forEach((k, until) -> { // a bot found it crowded though its count is under the cap: it holds no more than that, for now
            int m = (int) (long) k;
            if (m != choice) { // the ones already there stay
                all.computeIfAbsent((int) (k >> 32), x -> new HashMap<>()).merge(m, BotZones.capOf(m), Math::max);
            }
        });
        return all;
    }

    private int slot() {
        return off ? -1 : claim >= 0 ? claim : choice;
    }

    /** The map, with the route's maps parsed too so the tick thread never meets a cold one. `load` is the bots per training map. */
    public static int choose(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> playerMaps, Set<Integer> invited, Map<Integer, Integer> load) {
        return choose(from, level, f, boat, skip, playerMaps, invited, load, 0);
    }

    /** `taste` is his own seed: it nudges the weight of every map the same way each time, so bots of one level and class do not all choose alike. */
    public static int choose(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> playerMaps, Set<Integer> invited, Map<Integer, Integer> load, long taste) {
        return choose(from, level, f, boat, skip, playerMaps, invited, load, taste, -1);
    }

    /** `load` counts the other bots per map; `current` is the map he trains on now (-1 for none): he keeps it while it suits, is worth STAY_SHARE of the best and has room for him (else he moves if a fitting map has room). */
    public static int choose(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> playerMaps, Set<Integer> invited, Map<Integer, Integer> load,
                      long taste, int current) {
        return choose(from, level, f, boat, skip, playerMaps, invited, load, taste, current, null);
    }

    /**
     * `book` is his Monster Book goal (null for none). A map is outleveled when it is worth less than STAY_SHARE of the best (exp per swing); he keeps his own only
     * while it still misses cards (BotBook.GIVE_UP_MS is BotSolo's clock) and draws such a map less the less it pays. Among the maps worth the floor he draws one that misses cards first.
     */
    public static int choose(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> playerMaps, Set<Integer> invited, Map<Integer, Integer> load,
                      long taste, int current, BotBook.Goal book) {
        return choose(from, level, f, boat, skip, playerMaps, invited, load, taste, current, book, 0);
    }

    /** `slack` widens the band of the maps he may pick (BotZones.fits). */
    public static int choose(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> playerMaps, Set<Integer> invited, Map<Integer, Integer> load,
                      long taste, int current, BotBook.Goal book, int slack) {
        return choose(from, level, f, boat, skip, playerMaps, invited, load, taste, current, book, slack, null);
    }

    /**
     * `market` (null for exp alone) adds what a map's drops pay at ledger prices: worth = (1 - w) x exp share of the best + w x drop mesos share of the best, per swing,
     * w by persona (BotMapMarket.weight). Maps that drop an item of his plan that no NPC sells are drawn first (a farm goal), within the same caps and room.
     */
    public static int choose(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> playerMaps, Set<Integer> invited, Map<Integer, Integer> load,
                      long taste, int current, BotBook.Goal book, int slack, BotMapMarket.Market market) {
        BotTravel.Fighter tough = f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / CLASSIC_HITS);
        List<Integer> open = BotTravelMap.reach(from, boat, true).entrySet().stream().filter(e -> BotTravel.rideLevel(e.getValue()) <= level).map(Map.Entry::getKey)
                .filter(m -> !skip.contains(m) && (!playerMaps.contains(m) || invited.contains(m)) && BotZones.trainable(m, BotTravelMap.node(m).mobs()) && (suits(m, level, f, tough, slack) || camps(m, f, market)))
                .toList();
        OPEN.set(open.size());
        Map<Integer, double[]> raw = new HashMap<>(); // exp and drop mesos per swing of one spawn: a big map is not worth more per bot
        double bestExp = 0, bestDrop = 0;
        for (int m : open) {
            double[] r = perSwing(m, f, market);
            raw.put(m, r);
            bestExp = Math.max(bestExp, r[0]);
            bestDrop = Math.max(bestDrop, r[1]);
        }
        Map<Integer, Double> worth = new HashMap<>();
        double best = 0;
        for (int m : open) {
            double s = market == null ? raw.get(m)[0] : BotMapMarket.worth(raw.get(m)[0], raw.get(m)[1], bestExp, bestDrop, market.weight()) * market.learned().applyAsDouble(m);
            worth.put(m, s);
            best = Math.max(best, s);
        }
        double[] cur = current < 0 ? new double[2] : raw.containsKey(current) ? raw.get(current) : perSwing(current, f, market); // not in `open` once his level is past its band
        double here = market == null ? cur[0] : BotMapMarket.worth(cur[0], cur[1], bestExp, bestDrop, market.weight()) * market.learned().applyAsDouble(current);
        boolean outleveled = current >= 0 && here < STAY_SHARE * best;
        boolean allowed = current >= 0 && !skip.contains(current) && (!playerMaps.contains(current) || invited.contains(current));
        boolean stays = allowed && here > 0 && (BotZones.fits(level, current) && !outleveled || book != null && book.missing(current) > 0);
        if (book != null) {
            book.outleveled()[0] = outleveled;
        }
        Map<Integer, Integer> legs = new HashMap<>();
        BotTravelMap.reach(from, boat, false).forEach((m, path) -> legs.put(m, path.size()));
        double floor = STAY_SHARE * best;
        Map<Integer, Double> pull = new HashMap<>();
        double top = best;
        double richest = bestDrop;
        worth.forEach((x, w) -> pull.put(x, pull(w, top) * (market == null || richest <= 0 ? 1 : 1 + market.weight() * raw.get(x)[1] / richest))); // the pull saturates at 1: the richest drops draw a persona's share more
        int others = load.getOrDefault(current, 0);
        int emptier = open.stream().filter(x -> x != current && load.getOrDefault(x, 0) < BotZones.capOf(x) && pull.getOrDefault(x, 0.0) >= STAY_SHARE).mapToInt(x -> load.getOrDefault(x, 0)).min().orElse(Integer.MAX_VALUE);
        if (stays && others < BotZones.capOf(current) && (others < CROWD || emptier > others - GAIN)) { // he moves only from a crowd and to a map that holds fewer by GAIN: no back and forth
            return current;
        }
        List<Integer> pool = stays ? open : open.stream().filter(x -> x != current).toList(); // he does not draw the map he is leaving
        List<Integer> wanted = book == null ? List.of() : pool.stream().filter(x -> worth.get(x) >= floor && worth.get(x) > 0 && book.missing(x) > 0).toList();
        BotMapMarket.Market once = market == null ? null : market.memo();
        List<Integer> farm = market == null ? List.of() : pool.stream().filter(x -> worth.get(x) > 0 && BotMapMarket.target(x, once) > 0).toList();
        int m = draw(farm, load, pull, legs, taste);
        m = m >= 0 ? m : draw(wanted, load, pull, legs, taste);
        m = m >= 0 ? m : draw(pool, load, pull, legs, taste); // none: every map is full and he does something else, then tries again
        if (m < 0 && stays) {
            return current;
        }
        if (m >= 0) {
            for (BotTravel.Link l : BotTravelMap.route(from, m, boat)) {
                BotTravelMap.route(l.to(), m, boat);
            }
        }
        return m;
    }

    /** A boss map outside his level band that he may camp: its boss pays him (level, damage and survival as BotTravelMap.score reads them) and nobody else holds it. */
    private static boolean camps(int map, BotTravel.Fighter f, BotMapMarket.Market market) {
        return market != null && BotMapMarket.boss(map)[0] > 0 && perSwing(map, f, market)[1] > 0;
    }

    static double[] perSwing(int map, BotTravel.Fighter f, BotMapMarket.Market market) {
        BotTravel.Node n = BotTravelMap.node(map);
        int spawns = n.mobs().size();
        return new double[]{BotTravelMap.score(n, f, BotTravelMap::mob) / spawns,
                market == null ? 0 : BotTravelMap.score(n, f, BotTravelMap::mob, (id, mb) -> market.kill().applyAsDouble(map, id)) / spawns};
    }

    /** How strongly a map worth `worth` is drawn, of the best's `best`: 1 from the STAY_SHARE floor up, falling with the root of the share below it (a tie-breaker, the free room decides). */
    static double pull(double worth, double best) {
        return best > 0 ? Math.sqrt(Math.min(1, worth / (STAY_SHARE * best))) : 0;
    }

    /** A map he can train on: his level is in its band (BotZones.fits) and he kills its mobs (BotTravelMap.score), or at least survives CLASSIC_HITS hits of the hardest. */
    public static boolean suits(int map, int level, BotTravel.Fighter f, BotTravel.Fighter tough) {
        return suits(map, level, f, tough, 0);
    }

    static boolean suits(int map, int level, BotTravel.Fighter f, BotTravel.Fighter tough, int slack) {
        BotTravel.Node n = BotTravelMap.node(map);
        if (n.mobs().isEmpty()) {
            return false;
        }
        boolean kills = BotTravelMap.score(n, tough, BotTravelMap::mob) > 0; // owner: any map whose mobs he can kill (and live through CLASSIC_HITS of) is his to farm, above his band too
        return kills && BotZones.notTooEasy(level, map, slack) && (slack == 0 || BotZones.fits(level, map, slack)) // live: making do above his band, lv 12-17 died ~500 an hour on Moon Bunny and Hodori maps they 'kill'
                || BotZones.fits(level, map, slack) && n.mobs().stream().allMatch(id -> BotTravelMap.survives(tough, BotTravelMap.mob(id)));
    }

    private static double taste(long seed, int map) {
        long h = (seed ^ map) * 0x9E3779B97F4A7C15L;
        return 0.5 + ((h ^ h >>> 32) & 0xFF) / 255.0;
    }

    /**
     * One map at random among the emptiest: of the maps with room (below their cap) that are worth a visit (`pull` at least STAY_SHARE, else all with room), those holding the fewest
     * people (alone is best), and of those the ones within WALK_LEGS of the nearest, weighted by `pull`, nearness and (HOT_WEIGHT times) a hotspot: every empty map fills before any gets a second.
     */
    static int draw(List<Integer> maps, Map<Integer, Integer> load, Map<Integer, Double> pull, Map<Integer, Integer> legs, long taste) {
        List<Integer> room = maps.stream().filter(m -> load.getOrDefault(m, 0) < BotZones.capOf(m)).toList();
        List<Integer> worth = room.stream().filter(m -> pull.getOrDefault(m, 0.0) >= STAY_SHARE).toList();
        List<Integer> from = worth.isEmpty() ? room : worth;
        int fewest = from.stream().mapToInt(m -> load.getOrDefault(m, 0)).min().orElse(0);
        List<Integer> tier = from.stream().filter(m -> load.getOrDefault(m, 0) == fewest).toList();
        long nearest = tier.stream().mapToLong(m -> legs.getOrDefault(m, WARP_ONLY)).min().orElse(0);
        double[] w = new double[tier.size()];
        double total = 0;
        for (int i = 0; i < w.length; i++) {
            int m = tier.get(i);
            int away = legs.getOrDefault(m, WARP_ONLY);
            double near = 1 / (1 + Math.min(away, FAR_LEGS) / (double) BotTravel.WALK_LEGS);
            w[i] = away > nearest + BotTravel.WALK_LEGS ? 0 : Math.max(MIN_WORTH, pull.getOrDefault(m, 0.0)) * near * taste(taste, m) * (BotZones.hot(m) ? BotZones.HOT_WEIGHT : 1);
            total += w[i];
        }
        if (total <= 0) {
            return -1;
        }
        double x = Bot.rng().nextDouble() * total;
        int last = -1;
        for (int i = 0; i < w.length; i++) {
            if (w[i] > 0) {
                last = tier.get(i);
                x -= w[i];
                if (x < 0) {
                    break;
                }
            }
        }
        return last;
    }

    /** Back from town life: forget the trips of the last activity and pick his training map afresh. */
    void resume() {
        if (ourDest >= 0 && ourDest == choice) { // else the trip, no longer his own, reads as an order: a death on it avoids nothing and he walks on
            b.travel.cancel();
        }
        off = false;
        choiceLevel = -1;
        ourDest = -1;
        orderDest = -1;
        restUntil = 0;
        lastMap = -1;
    }

    public int map() {
        return choice;
    }

    /** On a map other than the training map he has: he is passing through. */
    public boolean passing(MapleMap map) {
        return !off && choice >= 0 && map.getId() != choice && b.leader() == null && b.farmSpot == null && !b.stay;
    }

    /** Takes the next job of his plan as soon as JobAdvance allows it, then spends the AP / SP it leaves. */
    public void job(Character c, long now) {
        int job = c.getJob().getId();
        if (now < jobAt) {
            return;
        }
        jobAt = now + JOB_CHECK_MS;
        if (c.getLevel() != claimedLevel) { // login, then each level-up: the Aran / Evan quest rewards of his level
            claimedLevel = c.getLevel();
            if (!QuestGrants.claim(c).isEmpty()) {
                BotBuild.spend(c);
            }
        }
        if (JobAdvance.options(c).isEmpty()) {
            return;
        }
        if (plan == null) {
            plan = plan(c.getId());
        }
        boolean beginner = JobFamily.beginner(job);
        int i = beginner ? 0 : plan.indexOf(job) + 1;
        if (i == 0 && !beginner || i >= plan.size()) {
            return;
        }
        Job target = Job.getById(plan.get(i));
        if (target == null || !JobAdvance.options(c).contains(target)) {
            return;
        }
        if (JobFamily.of(job) != JobFamily.Family.EXPLORER) {
            BotBuild.spend(c); // the Knight quests refuse an advance with SP left
        }
        String no = JobAdvance.advance(c, target);
        if (no != null) {
            Bot.log.info("[bot] job {}: {}", target, no);
            return;
        }
        BotBuild.spend(c);
        choiceLevel = -1; // new job, new numbers
    }

    /** The `plan: 100 110 111 112` line of his notes (job ids); written with the default when missing. */
    static List<Integer> plan(int charId) {
        String notes = BotData.notes(charId);
        try {
            if (notes != null) {
                for (String l : notes.split("\n")) {
                    if (l.startsWith("plan:")) {
                        return Arrays.stream(l.substring(5).trim().split("\\s+")).map(Integer::valueOf).toList();
                    }
                }
            }
        } catch (NumberFormatException e) {
            Bot.log.error("[bot] plan line unreadable, using the default", e);
            return DEFAULT_PLAN;
        }
        BotData.notes(charId, (notes == null ? "" : notes) + "plan: " + String.join(" ", DEFAULT_PLAN.stream().map(String::valueOf).toList()) + "\n");
        return DEFAULT_PLAN;
    }
}
