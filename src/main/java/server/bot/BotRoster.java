package server.bot;

import client.Character;
import net.server.Server;
import net.server.channel.Channel;
import net.server.world.World;
import server.bot.life.BotBuild;
import server.bot.life.BotSeed;
import server.TimerManager;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/** The live bots: registry, spawn and despawn, and the per-map tick pool. */
public final class BotRoster {
    public static final int BOT_CHAR_ID = 53;
    private static final int BOT_ACCOUNT_ID = 18;
    private static final java.util.concurrent.atomic.AtomicInteger CHANGES = new java.util.concurrent.atomic.AtomicInteger();
    public static final Map<Integer, Bot> BOTS = new ConcurrentHashMap<>() { // by character id
        @Override
        public Bot put(Integer k, Bot v) {
            Bot old = super.put(k, v);
            CHANGES.incrementAndGet();
            return old;
        }

        @Override
        public Bot remove(Object k) {
            Bot old = super.remove(k);
            CHANGES.incrementAndGet();
            return old;
        }

        @Override
        public void clear() {
            super.clear();
            CHANGES.incrementAndGet();
        }
    };

    private record Snap(int at, Bot[] bots) {
    }

    private static volatile Snap snap;

    /** Every bot, read-only: one array shared until the registry changes, so a 16 ms beat does not walk the map. */
    static Bot[] all() {
        Snap s = snap;
        int at = CHANGES.get();
        if (s == null || s.at != at) {
            s = new Snap(at, BOTS.values().toArray(new Bot[0]));
            snap = s;
        }
        return s.bots;
    }
    private static ScheduledFuture<?> task;
    private static volatile boolean halted; // the server is shutting down: no more ticks
    private static final int TICK_MS = 16; // the client's frame rate; decisions and physics run per tick
    static final int SLOW_BEATS = 6; // a map no real player is on steps every 6th beat: nobody sees it, and a hop's keys still follow the body every 30 ms physics step (behaviour)
    public static final int SLOW_MS = SLOW_BEATS * TICK_MS;
    private static long beat;
    private static long overAt; // last over-budget check, one a minute
    static final TickStats TICKS = new TickStats();
    static final Map<Integer, Long> MAP_NS = new ConcurrentHashMap<>(); // map id -> its bots' job time, smoothed: the dearest start first
    private static final long FIRST_BOT_NS = 50_000; // a map not seen yet: its bot count times this
    private static final Map<Integer, java.util.concurrent.Future<?>> RUNNING = new java.util.HashMap<>(); // map id -> its bots' last tick job
    private static final int POOL_THREADS = Math.max(2, Runtime.getRuntime().availableProcessors() - 2);
    private static final java.util.concurrent.ExecutorService POOL = java.util.concurrent.Executors.newFixedThreadPool(POOL_THREADS, r -> {
        Thread t = new Thread(r, "bot-tick");
        t.setDaemon(true);
        return t;
    });
    public static final ThreadLocal<List<Bot>> GROUP = new ThreadLocal<>(); // on a bot-tick thread: the bots of the map being ticked

    private BotRoster() {
    }

    /** True while a bot is online on `accId`: a real login would put the character in the game twice. */
    public static boolean blocksLogin(int accId) {
        return BOTS.values().stream().anyMatch(b -> b.accountId == accId);
    }

    /** Returns an error message, or null when the bot is up. */
    public static String spawn(Character summoner) {
        return spawn(summoner, BOT_CHAR_ID, BOT_ACCOUNT_ID);
    }

    /** The summoner is his first leader; he appears beside them. */
    public static String spawn(Character summoner, int charId, int accountId) {
        return spawn(summoner, charId, accountId, -1, -1);
    }

    /** No summoner (a resident): he logs in where he was saved and plays on his own. */
    public static String spawn(int charId, int accountId, int world, int channel) {
        return spawn(null, charId, accountId, world, channel);
    }

    private static String spawn(Character summoner, int charId, int accountId, int world, int channel) {
        if (BOTS.containsKey(charId)) {
            return "The bot is already running.";
        }
        BotClient bc;
        Character loaded;
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT loggedin FROM accounts WHERE id = ?")) {
            ps.setInt(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || rs.getInt("loggedin") != 0) {
                    return "The bot's account is logged in (or missing).";
                }
            }
            bc = summoner == null ? new BotClient(world, channel)
                    : new BotClient(summoner.getClient().getWorld(), summoner.getClient().getChannel());
            bc.setAccID(accountId);
            Server.getInstance().loadAccountCharacters(bc);
            loaded = Character.loadCharFromDB(charId, bc, true); // the DB reads stay outside the tick lock
            if (loaded == null) {
                return "Bot spawn failed: character " + charId + " did not load";
            }
            server.bot.brain.BotData.warm(charId); // his first notes / life read happens here, not in a tick under the lock
            server.bot.life.BotSeed.shopOnly(); // BotSeed.clean's table read, likewise
        } catch (Exception e) {
            return "Bot spawn failed: " + e;
        }
        synchronized (Bot.class) {
            if (BOTS.containsKey(charId)) {
                return "The bot is already running.";
            }
            Bot b = new Bot();
            b.accountId = accountId;
            try {
                Character chr = loaded;
                b.bot = chr;
                boolean own = summoner == null;
                b.lead(summoner);
                BOTS.put(charId, b);
                bc.setPlayer(chr);
                Channel cserv = bc.getChannelServer();
                World wserv = bc.getWorldServer();
                cserv.addPlayer(chr);
                wserv.addPlayer(chr);
                chr.setEnteredChannelWorld();
                chr.changeMap(own ? chr.getMap() : summoner.getMap(), own ? chr.getPosition() : summoner.getPosition());
                b.keyMap = chr.getMapId();
                chr.setMapTransitionComplete();
                if (constants.game.GameConstants.hasSPTable(chr.getJob()) && chr.getJob().getId() != 2001) {
                    chr.createDragon(); // PlayerLoggedinHandler: Mir with every Evan who has one
                }
                BotSeed.clean(chr);
                BotSeed.redress(chr);
                for (client.inventory.Item it : chr.getInventory(client.inventory.InventoryType.EQUIPPED).list()) {
                    chr.equippedItem((client.inventory.Equip) it); // PlayerLoggedinHandler: the Meso Magnet and Item Pouch flags
                }
                wserv.loggedOn(chr.getName(), chr.getId(), bc.getChannel(), chr.getBuddylist().getBuddyIds()); // PlayerLoggedinHandler: buddies, party, rates
                if (chr.getParty() != null) {
                    net.server.world.PartyCharacter pc = chr.getMPC();
                    pc.setChannel(bc.getChannel());
                    pc.setMapId(chr.getMapId());
                    pc.setOnline(true);
                    wserv.updateParty(chr.getParty().getId(), net.server.world.PartyOperation.LOG_ONOFF, pc);
                }
                chr.resetPlayerRates();
                if (config.YamlConfig.config.server.USE_ADD_RATES_BY_LEVEL) {
                    chr.setPlayerRates();
                }
                if (config.YamlConfig.config.server.USE_ADD_RATES_BY_ELI) {
                    chr.setPlayerExpRateByLevel();
                } else {
                    chr.setWorldRates();
                    chr.updateCouponRates();
                }
                BotBuild.spend(chr);
                BotEvents.emit(chr, BotEvents.Kind.LOGIN, chr.getLevel(), chr.getJob().getId(), chr.getMeso(), chr.getCashShop().getCash(1));
                if (task == null) {
                    task = TimerManager.getInstance().register(() -> {
                        if (!halted) {
                            tickAll(false);
                        }
                    }, TICK_MS);
                }
                return null;
            } catch (Exception e) {
                b.stop();
                Bot.log.warn("bot spawn failed", e);
                return "Bot spawn failed: " + e;
            }
        }
    }

    public static Character character(int charId) {
        Bot b = BOTS.get(charId);
        return b == null ? null : b.bot;
    }

    /** Takes the bot with this character id offline; harmless when he is not running. */
    public static void despawn(int charId) {
        Bot b = BOTS.get(charId);
        if (b != null) {
            if (b.ticking.compareAndSet(false, true)) {
                b.stop();
            } else {
                b.quit = true; // mid-tick on a pool thread: tickAll stops him when the tick ends
            }
        }
    }

    /** Server shutdown: ends the tick task and waits for the running ticks, so the bots' state is still while the channels save them. */
    public static void halt() {
        List<java.util.concurrent.Future<?>> jobs;
        synchronized (Bot.class) {
            halted = true;
            if (task != null) {
                task.cancel(false);
                task = null;
            }
            jobs = new ArrayList<>(RUNNING.values());
        }
        for (java.util.concurrent.Future<?> j : jobs) {
            try {
                j.get(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                Bot.log.warn("[bot] tick still running at shutdown: {}", e.toString());
            }
        }
        server.bot.brain.BotData.drain();
    }

    /** Puts a bot built by hand (tests) in the registry, with no tick task. */
    static void register(Bot b) {
        BOTS.put(b.bot.getId(), b);
    }

    static void unregister(Bot b) {
        BOTS.values().remove(b);
        CHANGES.incrementAndGet();
    }

    private static final Map<Integer, java.util.Set<Bot>> LED = new ConcurrentHashMap<>();

    /** The bots that took this character as leader outside a party (Bot.lead). */
    static java.util.Set<Bot> led(int charId) {
        return LED.computeIfAbsent(charId, k -> ConcurrentHashMap.newKeySet());
    }

    /** The bots that follow this character now: the bots of the party he leads, and those that took him as leader. */
    public static List<Bot> followers(Character chr) {
        List<Bot> out = new java.util.ArrayList<>();
        net.server.world.Party party = chr.getParty();
        if (party != null && party.getLeaderId() == chr.getId()) {
            for (net.server.world.PartyCharacter m : party.getMembers()) {
                Bot b = BOTS.get(m.getId());
                if (b != null && b.leader() == chr) {
                    out.add(b);
                }
            }
        }
        java.util.Set<Bot> led = LED.get(chr.getId());
        if (led != null) {
            for (Bot b : led) {
                if (b.leader() == chr && !out.contains(b)) {
                    out.add(b);
                }
            }
        }
        return out;
    }

    /** The bots on this map: its players looked up, not every bot in the world. */
    public static List<Bot> on(server.maps.MapleMap map) {
        List<Bot> out = new java.util.ArrayList<>();
        for (Character c : map.getAllPlayers()) {
            Bot b = BOTS.get(c.getId());
            if (b != null) {
                out.add(b);
            }
        }
        return out;
    }

    public static List<Bot> bots() {
        return new ArrayList<>(java.util.Arrays.asList(all()));
    }

    /** Takes `b` out of the registry; the tick task ends with the last bot. */
    static void remove(Bot b) {
        BOTS.values().remove(b);
        CHANGES.incrementAndGet();
        if (BOTS.isEmpty() && task != null) {
            task.cancel(false);
            task = null;
        }
    }

    /** Some bot follows `chr`: the movement hook only reads the packet then. */
    public static boolean isLeader(Character chr) {
        return BOTS.values().stream().anyMatch(b -> b.leader() == chr);
    }

    /** One tick of every bot, spread over the pool: the bots of one map go in one task (they share that map's driven mobs), so a bot and a map's mobs are only ever on one thread at a time. The dearest maps start first, so a crowded map never waits behind cheap ones. */
    static void tickAll() {
        tickAll(true);
    }

    /** `wait`: return only when every map's job is done (sims); live ticks never wait on a slow map. */
    static void tickAll(boolean wait) {
        List<java.util.concurrent.Future<?>> jobs = new ArrayList<>();
        Bot[] all;
        synchronized (Bot.class) {
            long start = System.nanoTime();
            long[] worst = {0};
            Bot[] slow = {null};
            all = all();
            Map<Integer, List<Bot>> byMap = new java.util.HashMap<>();
            for (Bot b : all) {
                Character c = b.bot;
                if (c != null) {
                    byMap.computeIfAbsent(c.getMapId(), k -> new ArrayList<>()).add(b);
                }
            }
            List<Map.Entry<Integer, List<Bot>>> order = new ArrayList<>(byMap.entrySet());
            long at = beat++;
            if (!wait) {
                order.removeIf(e -> !due(e.getKey(), at) && !watched(e.getValue()));
            }
            Map<Integer, Long> cost = new java.util.HashMap<>(); // read once: running map jobs update MAP_NS while we sort
            for (Map.Entry<Integer, List<Bot>> e : order) {
                cost.put(e.getKey(), MAP_NS.getOrDefault(e.getKey(), e.getValue().size() * FIRST_BOT_NS));
            }
            order.sort(Comparator.comparingLong((Map.Entry<Integer, List<Bot>> e) -> cost.get(e.getKey())).reversed());
            Round round = new Round(start);
            round.left.set(order.size() + 1);
            for (Map.Entry<Integer, List<Bot>> e : order) {
                java.util.concurrent.Future<?> running = RUNNING.get(e.getKey());
                if (running != null && !running.isDone()) {
                    TICKS.skipped++; // a slow map (first-visit route build) skips a beat; the other maps go on
                    round.done(TICKS);
                    continue;
                }
                List<Bot> group = e.getValue();
                int mapId = e.getKey();
                java.util.concurrent.Future<?> job = POOL.submit(() -> {
                    long t0 = System.nanoTime();
                    try {
                        GROUP.set(group);
                        for (Bot b : group) {
                            if (!b.ticking.compareAndSet(false, true)) {
                                continue; // still ticking on his old map's job
                            }
                            long t = System.nanoTime();
                            try {
                                b.tick();
                            } finally {
                                b.ticking.set(false);
                            }
                            t = System.nanoTime() - t;
                            if (t > worst[0]) {
                                synchronized (worst) {
                                    if (t > worst[0]) {
                                        worst[0] = t;
                                        slow[0] = b;
                                    }
                                }
                            }
                        }
                    } finally {
                        long ns = System.nanoTime() - t0;
                        MAP_NS.merge(mapId, ns, (old, now) -> old + (now - old) / 8);
                        round.done(TICKS);
                    }
                    return null;
                });
                RUNNING.put(e.getKey(), job);
                jobs.add(job);
            }
            RUNNING.keySet().retainAll(byMap.keySet());
            MAP_NS.keySet().retainAll(byMap.keySet());
            round.done(TICKS); // the submit loop's own share: a round with no job at all still ends
            if (wait) {
                for (java.util.concurrent.Future<?> j : jobs) {
                    try {
                        j.get();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } catch (java.util.concurrent.ExecutionException ex) {
                        Bot.log.error("[bot] tick job failed", ex);
                    }
                }
            }
            if (System.currentTimeMillis() - overAt > 60_000) {
                overAt = System.currentTimeMillis();
                TICKS.report(all.length, POOL_THREADS, slow[0] == null ? null : slow[0].bot, worst[0], byMap);
            }
        }
        for (Bot b : all) { // a stop saves him to the DB: after the roster lock
            if (b.quit && b.ticking.compareAndSet(false, true)) {
                b.stop();
            }
        }
    }

    /** A real player is on one of the bots' maps: more characters there than bots. The group is one map id, so one map per channel or instance. */
    static boolean watched(List<Bot> group) {
        Map<server.maps.MapleMap, Integer> here = new java.util.IdentityHashMap<>();
        for (Bot b : group) {
            Character c = b.bot;
            server.maps.MapleMap m = c == null ? null : c.getMap();
            if (m == null) {
                return true;
            }
            here.merge(m, 1, Integer::sum);
        }
        for (Map.Entry<server.maps.MapleMap, Integer> e : here.entrySet()) {
            if (e.getKey().getCharacters().size() > e.getValue()) {
                return true;
            }
        }
        return false;
    }

    /** The beat an unwatched map's bots step on: every SLOW_BEATS-th, the maps spread over the beats. */
    static boolean due(int mapId, long beat) {
        return Math.floorMod(mapId + beat, SLOW_BEATS) == 0;
    }

    /** One beat: its wall time is from the timer firing to the last map job ending. */
    private static final class Round {
        final long start;
        final java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger();
        volatile long end;

        Round(long start) {
            this.start = start;
        }

        void done(TickStats stats) {
            long now = System.nanoTime();
            if (now > end) {
                end = now;
            }
            if (left.decrementAndGet() == 0) {
                stats.add(end - start);
            }
        }
    }

    /** The last few thousand beats' wall times, for the p95 in the over-budget line. */
    static final class TickStats {
        private final long[] ring = new long[4096];
        private int n;
        long skipped;

        synchronized void add(long ns) {
            ring[n++ & (ring.length - 1)] = ns;
        }

        synchronized long[] sorted() {
            long[] out = java.util.Arrays.copyOf(ring, Math.min(n, ring.length));
            java.util.Arrays.sort(out);
            return out;
        }

        void report(int bots, int threads, Character worstBot, long worstNs, Map<Integer, List<Bot>> byMap) {
            long[] s = sorted();
            long late = skipped;
            skipped = 0;
            if (s.length == 0) {
                return;
            }
            long p95 = s[(int) (s.length * 0.95)];
            if (p95 <= TICK_MS * 1_000_000L && late == 0) {
                return;
            }
            Map.Entry<Integer, List<Bot>> big = byMap.entrySet().stream().max(Comparator.comparingInt(e -> e.getValue().size())).orElse(null);
            Bot.log.warn("[bot] tick over budget: p95 {} ms, mean {} ms, max {} ms over {} beats, {} map beats skipped, {} bots on {} threads, biggest map {} with {} bots (job {} ms), worst bot {} {} ms",
                    p95 / 1_000_000, java.util.Arrays.stream(s).sum() / s.length / 1_000_000, s[s.length - 1] / 1_000_000, s.length, late, bots, threads,
                    big == null ? "?" : big.getKey(), big == null ? 0 : big.getValue().size(), big == null ? 0 : MAP_NS.getOrDefault(big.getKey(), 0L) / 1_000_000,
                    worstBot == null ? "?" : worstBot.getName(), worstNs / 1_000_000);
        }
    }
}
