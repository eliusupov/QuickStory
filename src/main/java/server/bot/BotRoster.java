package server.bot;

import client.Character;
import net.server.Server;
import net.server.channel.Channel;
import net.server.world.World;
import server.bot.life.BotBuild;
import server.bot.life.BotChair;
import server.bot.life.BotSeed;
import server.TimerManager;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/** The live bots: registry, spawn and despawn, and the per-map tick pool. */
public final class BotRoster {
    public static final int BOT_CHAR_ID = 53;
    private static final int BOT_ACCOUNT_ID = 18;
    public static final Map<Integer, Bot> BOTS = new ConcurrentHashMap<>(); // by character id
    private static ScheduledFuture<?> task;
    private static volatile boolean halted; // the server is shutting down: no more ticks
    private static final int TICK_MS = 16; // the client's frame rate; decisions and physics run per tick
    private static long overAt; // last over-budget log, rate-limited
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
                b.leader = summoner;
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
                BotSeed.clean(chr);
                BotChair.give(chr);
                for (client.inventory.Item it : chr.getInventory(client.inventory.InventoryType.EQUIPPED).list()) {
                    chr.equippedItem((client.inventory.Equip) it); // PlayerLoggedinHandler: the Meso Magnet and Item Pouch flags
                }
                chr.buffExpireTask(); // what a real login starts: without them buffs and cooldowns never end
                chr.diseaseExpireTask();
                chr.skillCooldownTask();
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
    }

    /** Puts a bot built by hand (tests) in the registry, with no tick task. */
    static void register(Bot b) {
        BOTS.put(b.bot.getId(), b);
    }

    static void unregister(Bot b) {
        BOTS.values().remove(b);
    }

    public static List<Bot> bots() {
        return new ArrayList<>(BOTS.values());
    }

    /** Takes `b` out of the registry; the tick task ends with the last bot. */
    static void remove(Bot b) {
        BOTS.values().remove(b);
        if (BOTS.isEmpty() && task != null) {
            task.cancel(false);
            task = null;
        }
    }

    /** Some bot follows `chr`: the movement hook only reads the packet then. */
    public static boolean isLeader(Character chr) {
        return BOTS.values().stream().anyMatch(b -> b.leader() == chr);
    }

    /** One tick of every bot, spread over the pool: the bots of one map go in one task (they share that map's driven mobs), so a bot and a map's mobs are only ever on one thread at a time. */
    static void tickAll() {
        tickAll(true);
    }

    /** `wait`: return only when every map's job is done (sims); live ticks never wait on a slow map. */
    static void tickAll(boolean wait) {
        List<java.util.concurrent.Future<?>> jobs = new ArrayList<>();
        synchronized (Bot.class) {
            long start = System.nanoTime();
            long[] worst = {0};
            Bot[] slow = {null};
            List<Bot> all = bots();
            Map<Integer, List<Bot>> byMap = new java.util.HashMap<>();
            for (Bot b : all) {
                Character c = b.bot;
                if (c != null) {
                    byMap.computeIfAbsent(c.getMapId(), k -> new ArrayList<>()).add(b);
                }
            }
            for (Map.Entry<Integer, List<Bot>> e : byMap.entrySet()) {
                java.util.concurrent.Future<?> running = RUNNING.get(e.getKey());
                if (running != null && !running.isDone()) {
                    continue; // a slow map (first-visit route build) skips a beat; the other maps go on
                }
                List<Bot> group = e.getValue();
                java.util.concurrent.Future<?> job = POOL.submit(() -> {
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
                    return null;
                });
                RUNNING.put(e.getKey(), job);
                jobs.add(job);
            }
            RUNNING.keySet().retainAll(byMap.keySet());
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
            for (Bot b : all) {
                if (b.quit && b.ticking.compareAndSet(false, true)) {
                    b.stop();
                }
            }
            long ms = (System.nanoTime() - start) / 1_000_000;
            if (ms > TICK_MS && System.currentTimeMillis() - overAt > 60_000) {
                overAt = System.currentTimeMillis();
                Character c = slow[0] == null ? null : slow[0].bot;
                Bot.log.warn("[bot] tick over budget: {} ms for {} bots on {} threads, worst {} {} ms", ms, all.size(), POOL_THREADS, c == null ? "?" : c.getName(), worst[0] / 1_000_000);
            }
        }
    }
}
