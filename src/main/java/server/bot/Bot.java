package server.bot;

import client.BuffStat;
import client.Character;
import client.Disease;
import client.Skill;
import client.inventory.Equip;
import client.inventory.Inventory;
import client.inventory.manipulator.InventoryManipulator;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.ByteBufOutPacket;
import net.packet.InPacket;
import net.packet.OutPacket;
import net.server.Server;
import net.server.channel.Channel;
import net.server.channel.handlers.ChangeMapHandler;
import net.server.channel.handlers.CloseRangeDamageHandler;
import net.server.channel.handlers.HealOvertimeHandler;
import net.server.channel.handlers.SpecialMoveHandler;
import net.server.channel.handlers.TakeDamageHandler;
import net.server.channel.handlers.UseItemHandler;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import client.command.commands.gm2.ReachCommand;
import net.server.world.World;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import server.StatEffect;
import server.TimerManager;
import server.life.Monster;
import server.maps.FieldLimit;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MiniDungeonInfo;
import server.maps.MapleMap;
import tools.DatabaseConnection;
import tools.PacketCreator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Point;
import java.awt.Rectangle;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ScheduledFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

public final class Bot {
    static final Logger log = LoggerFactory.getLogger(Bot.class);
    public static final int BOT_CHAR_ID = 53;
    private static final int BOT_ACCOUNT_ID = 18;
    private static final int SCREEN_W = 800; // behaviour: about one v84 800x600 screen picks the bot a map chat is meant for
    private static final int SCREEN_H = 600;

    private static final Map<Integer, Bot> BOTS = new ConcurrentHashMap<>(); // by character id
    private static ScheduledFuture<?> task;

    /** True while a bot is online on `accId`: a real login would put the character in the game twice. */
    public static boolean blocksLogin(int accId) {
        return BOTS.values().stream().anyMatch(b -> b.accountId == accId);
    }

    private static final int TICK_MS = 16; // the client's frame rate; decisions and physics run per tick
    static final int DELAY_MS = 1000;
    static final int IDLE_MS = 60_000;
    private static final double DARKNESS_HIT = 0.2; // client: darkness lets a line hit with 20% chance, else 0, whatever ACC
    private static final int INVINCIBLE_MS = 1500; // SetDamaged 0x9973cc: push 0x5dc after a hit with damage, -0x5dc after a miss
    private static final int DEATH_MS = 2000; // he lies this long before pressing OK on the death dialog
    private static final int FARM_RADIUS = 400;
    private static final long LOSE_WINDOW_MS = 120_000;
    private static final int LOSE_POTS = 10, LOSE_KILLS = 3; // behaviour: this many potions drunk for fewer kills in a window means the map is too hard, he moves on
    private static final long REST_MAX_MS = 30_000; // behaviour: resting on a rope or platform lasts this long, then he heals in town
    private static final int LOSE_RATIO = 3; // behaviour: potions burning while he takes this many times the damage he deals is a lost map whatever the kills
    private static final double RETREAT_HP = 0.8; // he goes back to fighting at this share of his HP
    private static final long NO_MOB_MS = 45_000; // behaviour: no free mob this long on his training map means it is crowded, he moves on
    static final int PICK_MS = 1500;
    static final int CLOSE_PX = 80;
    private static final long NO_SPOT_MS = 5000; // after finding no free stretch he roams this long before looking again
    private static final int BODY_PX = 10; // BotFight.box margin: a mob this close is inside the swing box on either side
    static final int LOOT_HOP_PX = 300;
    static final long LOOT_SWEEP_MS = 10_000; // behaviour: after the last swing he still collects for this long
    static final long LOOT_LATE_MS = 8000; // behaviour: a drop this old is taken before the next mob, on any ledge in hop
    private static final int ARRIVE_PX = 3; // closest he walks to a mob he cannot yet hit
    private static final int LOOT_MODE_MS = 800;
    private static final int STUCK_TARGET_MS = 5000;
    private static final int STUCK_LEAVE = 5; // this many dropped targets within STUCK_LEAVE_MS: he cannot work this map
    private static final long STUCK_LEAVE_MS = 60_000;
    private static final int STUCK_FOLLOW_MS = 20_000;
    private static final int REPLAY_QUIET_MS = 300; // after a replayed leader move the body stays out of the way
    private static final int SHY_IDLE_MS = 5000; // behaviour: arriving among strangers he waits this long, then moves on
    private static final long AVOID_MS = 1_800_000; // behaviour: a map he was told to leave (or found crowded) is skipped this long
    private static final long ROTATE_MS = 120_000; // behaviour: a party member thinks about changing platform this often
    private static final double ROTATE_CHANCE = 0.3; // behaviour: and does so with this chance, when the map has room
    private static final TakeDamageHandler HURT = new TakeDamageHandler();
    private static final UseItemHandler USE_ITEM = new UseItemHandler();
    private static final SpecialMoveHandler CAST = new SpecialMoveHandler();
    private static final HealOvertimeHandler HEAL = new HealOvertimeHandler();
    private static final ChangeMapHandler CHANGE_MAP = new ChangeMapHandler();
    static volatile java.util.Random rng; // tests seed it, shared by every bot

    static java.util.Random rng() {
        java.util.Random r = rng;
        return r != null ? r : ThreadLocalRandom.current();
    }

    /** One leader action; data is the raw movement packet body, null for a map change. */
    record Move(long at, int mapId, Point pos, int stance, byte[] data) {
    }

    private record Swipe(long due, Monster mob, int attack) {
    }

    int accountId;
    final Queue<Move> queue = new ConcurrentLinkedQueue<>();
    volatile Character bot;
    private volatile boolean quit;
    final BotStats stats = new BotStats();
    private long navFail;
    private boolean noWay; // the last go() found no route
    private int hitByOid;
    private long hitAt;
    private int lastLevel, lastJob, lastHitBy, via; // via: how he reached the map he is on (BotEvents.Via)
    private long levelAt;
    /** The player he follows when he is in nobody's party; null: he plays on his own. */
    volatile Character leader;
    /** Default true: he farms the map himself. */
    volatile boolean farm = true;
    final BotFarm circuit = new BotFarm();
    final BotShop shopper = new BotShop();
    final BotBrain brain = new BotBrain(this);
    final BotKpq.Run kpq = new BotKpq.Run();
    final BotTravel travel = new BotTravel();
    /** Map id -> BotClock ms until which he stays off that map (told to leave, or found crowded). */
    final Map<Integer, Long> avoid = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> avoidBy = new ConcurrentHashMap<>(); // map id -> player who told him to leave it
    private final java.util.Set<Integer> told = ConcurrentHashMap.newKeySet(); // real players who instructed him since he reached this map
    private int arrivedMap;
    private long arrivedAt;
    private boolean shyHere; // he arrived among real players who had not asked for him
    private String warmKey = "";
    private java.util.concurrent.CompletableFuture<Void> warm;
    int partyPlat = -1; // the platform he fights on while in a party
    private long rotateAt;
    final BotSolo solo = new BotSolo(this);
    private volatile long ownerHitAt;
    volatile boolean stay; // set by BotBrain: do not copy the leader's moves
    volatile Point farmSpot; // set by BotBrain farm_here: fight around this spot, not with the leader
    private int lootId;
    private final Map<String, Long> rejectAt = new java.util.HashMap<>();
    private final java.util.concurrent.atomic.AtomicBoolean ticking = new java.util.concurrent.atomic.AtomicBoolean();
    private boolean lootMode;
    private long lootModeAt;
    BotStyle style = BotStyle.DEFAULT; // read once per tick
    private boolean fighting;
    private boolean returning;
    long swingUntil; // body held still (no keys) until a swing or cast animation ends
    private long engageAt;
    private int targetId; // the mob he is working on; kept until it is gone or clearly worse than another
    long planSeed = rng().nextLong(); // one human-chance roll per swing, not per tick
    private static final int LAND_PX = 25, JUMP_AT_PX = 30, MEET_KILL_MS = 8000; // landing margin past a mob, take-off distance from its near edge, longest stop to kill one on a trip
    private long meetUntil;
    private long noMobAt, windowAt;
    private long windowKills, winDealt, winTaken, restSince;
    private int windowPots, drunk;
    private boolean retreat;
    private int passKeys; // direction held in the air of a hop over a mob
    private boolean aloft; // was in the air or on a rope last tick
    private boolean airSwing; // swing at the top of the current jump, when a mob is in reach by then
    private int hopRollId; // the target the hop chance was rolled for
    private boolean hop;
    boolean backstep; // a shooter steps back from a mob inside engage_min_px after this shot (BotRanged.away)
    private int engaged;
    private long followUntil;
    private long progressAt;
    private long stuckFrom;
    private int stuckDrops;
    private long stuckSince, idleSince, idleLast, outAt;
    private int progressId;
    private int bestDist;
    private int lastPlatform;
    private long lastFightAt;
    private final Map<Integer, Long> ignored = new ConcurrentHashMap<>();
    private long invincibleUntil;
    private int hazardX, hazardY;
    private int keyMap;
    private long deadAt;
    private long regenAt;
    private long hpRegenMs;
    private long mpRegenMs;
    private final Queue<Swipe> swipes = new ConcurrentLinkedQueue<>();
    private long drinkAt;
    private int castMp; // MP cost of the last attack he chose
    private String lastError;
    private int farmPlatform = -1;
    private MapleMap spotOn; // the map where he camps `spot`; null spot while he roams
    private BotFarm.Spot spot;
    private long noSpotUntil;
    private Point spotBack; // the way back to it when he is off it and nothing is left to fight
    BotBody body; // null on maps the physics cannot simulate: he only replays the leader's moves
    private MapleMap bodyMap;
    private Point bodyAt;
    private final BotRoute route = new BotRoute(this::note); // hop being crossed
    private int keys; // held this tick
    private long replayAt;
    private final Map<String, String> notes = new ConcurrentHashMap<>();
    private final Map<Integer, Long> buffRetryAt = new ConcurrentHashMap<>();

    Bot() {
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
        synchronized (Bot.class) {
            if (BOTS.containsKey(charId)) {
                return "The bot is already running.";
            }
            Bot b = new Bot();
            b.accountId = accountId;
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT loggedin FROM accounts WHERE id = ?")) {
                ps.setInt(1, accountId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next() || rs.getInt("loggedin") != 0) {
                        return "The bot's account is logged in (or missing).";
                    }
                }

                BotClient bc = summoner == null ? new BotClient(world, channel)
                        : new BotClient(summoner.getClient().getWorld(), summoner.getClient().getChannel());
                bc.setAccID(accountId);
                Server.getInstance().loadAccountCharacters(bc);
                Character chr = Character.loadCharFromDB(charId, bc, true);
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
                    task = TimerManager.getInstance().register(() -> tickAll(false), TICK_MS);
                }
                return null;
            } catch (Exception e) {
                b.stop();
                return "Bot spawn failed: " + e;
            }
        }
    }

    static Character character(int charId) {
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

    /** Safe to call any time, any number of times: state is reset first, so a failing disconnect cannot leave a half-dead bot behind. */
    void stop() {
        synchronized (Bot.class) {
            Character b = bot;
            BOTS.values().remove(this);
            if (BOTS.isEmpty() && task != null) {
                task.cancel(false);
                task = null;
            }
            if (b != null) {
                BotEvents.emit(b, BotEvents.Kind.LOGOUT, 0, 0, 0, 0);
                BotMobs.releaseAll(b);
            }
            bot = null;
            leader = null;
            travel.cancel();
            told.clear();
            fighting = false;
            returning = false;
            stay = false;
            farmSpot = null;
            followUntil = 0;
            ignored.clear();
            body = null;
            bodyMap = null;
            route.plan = null;
            farmPlatform = -1;
            airSwing = false;
            circuit.reset();
            swingUntil = 0;
            queue.clear();
            swipes.clear();
            deadAt = 0;
            invincibleUntil = 0;
            if (b != null) {
                try {
                    b.getClient().forceDisconnect();
                } catch (RuntimeException e) {
                    log.error("Bot disconnect failed, removing him by hand", e);
                    try {
                        b.getMap().removePlayer(b);
                        b.getClient().getWorldServer().removePlayer(b);
                    } catch (RuntimeException e2) {
                        log.error("Bot removal failed", e2);
                    }
                }
            }
        }
    }

    /** A player's channel change (Client.changeChannel, then PlayerLoggedinHandler on the other side) with no socket between; he stays where he stands. */
    void changeChannel(int channel) {
        synchronized (Bot.class) {
            Character c = bot;
            if (c == null || channel == c.getClient().getChannel() || Server.getInstance().getChannel(c.getWorld(), channel) == null || !c.isAlive()
                    || FieldLimit.CANNOTMIGRATE.check(c.getMap().getFieldLimit()) || MiniDungeonInfo.isDungeonMap(c.getMapId())) {
                return;
            }
            Point at = c.getPosition();
            BotMobs.releaseAll(c);
            c.closePlayerInteractions();
            c.getMap().removePlayer(c);
            c.getClient().getChannelServer().removePlayer(c);
            c.saveCharToDB();
            BotClient bc = new BotClient(c.getWorld(), channel);
            bc.setAccID(accountId);
            bc.setPlayer(c);
            c.newClient(bc);
            c.setPosition(at);
            bc.getChannelServer().addPlayer(c);
            bc.getWorldServer().addPlayer(c);
            c.getMap().addPlayer(c);
            bc.getWorldServer().loggedOn(c.getName(), c.getId(), channel, c.getBuddylist().getBuddyIds());
            if (c.getParty() != null) {
                PartyCharacter pc = c.getMPC();
                pc.setChannel(channel);
                pc.setMapId(c.getMapId());
                bc.getWorldServer().updateParty(c.getParty().getId(), net.server.world.PartyOperation.LOG_ONOFF, pc);
            }
            keyMap = c.getMapId();
        }
    }

    public Character bot() {
        return bot;
    }

    /** Who he follows now: his party's leader when that is someone else, else the player who last told him to follow; null when nobody. */
    Character leader() {
        Character b = bot;
        Party party = b == null ? null : b.getParty();
        if (party != null) {
            PartyCharacter pl = party.getLeader();
            Character c = pl == null ? null : pl.getPlayer();
            if (c != null && c != b && c.isLoggedin()) {
                return c;
            }
        }
        return leader;
    }

    /** Puts a bot built by hand (tests) in the registry, with no tick task. */
    static void register(Bot b) {
        BOTS.put(b.bot.getId(), b);
    }

    static void unregister(Bot b) {
        BOTS.values().remove(b);
    }

    static List<Bot> bots() {
        return new ArrayList<>(BOTS.values());
    }

    /** Some bot follows `chr`: the movement hook only reads the packet then. */
    public static boolean isLeader(Character chr) {
        return BOTS.values().stream().anyMatch(b -> b.leader() == chr);
    }

    /** data is the movement bytes exactly as rebroadcast; the player's position/stance are already updated. */
    public static void onPlayerMove(Character chr, byte[] data) {
        if (Math.abs(chr.getStance()) >> 1 == 4) { // alert (combat) stance 8/9: do not copy it
            return;
        }
        for (Bot b : bots()) {
            if (b.leader() == chr) {
                b.queue.add(new Move(BotClock.now(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), data));
            }
        }
    }

    public static void onMapChange(Character chr) {
        for (Bot b : bots()) {
            if (b.leader() == chr) {
                b.followMapChange(chr);
            }
        }
    }

    void followMapChange(Character chr) {
        queue.add(new Move(BotClock.now(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), null));
    }

    public static void onOwnerHit(Character chr) {
        boolean party = chr.getParty() != null; // only then can he lead a bot that did not take him as leader
        for (Bot b : BOTS.values()) {
            if ((party || b.leader == chr) && b.leader() == chr) {
                b.ownerHitAt = BotClock.now();
            }
        }
    }

    /** The mob's controlling client reported attackN (0-based): the hit is checked when its hit frame lands. */
    public static void onMobAttack(Monster m, int attack) {
        for (Bot b : bots()) {
            if (b.bot != null && m.getMap() == b.bot.getMap()) {
                b.swipes.add(new Swipe(BotClock.now() + BotHit.delay(m, attack), m, attack));
            }
        }
    }

    /** Auto-accepts a party invite, from anyone. */
    public static void acceptPartyInvite(Character invited, int partyId) {
        InviteCoordinator.answerInvite(InviteType.PARTY, invited.getId(), partyId, true);
        Party.joinParty(invited, partyId, false);
        Party party = invited.getParty();
        PartyCharacter lead = party == null ? null : party.getLeader();
        BotEvents.emit(invited, BotEvents.Kind.PARTY, 1, lead == null ? 0 : lead.getId(), 0, 0);
        if (lead != null && lead.getPlayer() != null && !(lead.getPlayer().getClient() instanceof BotClient)) {
            BotWorld.invitedBy(invited.getId(), lead.getId());
        }
    }

    /** `text` said by `speaker` in `chat` (target = whisper target, else null): to the bots it is meant for. */
    public static void onChat(Character speaker, String text, BotBrain.Chat chat, Character target) {
        if (speaker.getClient() instanceof BotClient) {
            return;
        }
        List<Bot> all = bots();
        List<Bot> to = new ArrayList<>();
        for (Bot b : all) {
            Character c = b.bot;
            if (c != null && c != speaker && (target != null ? c == target
                    : java.util.regex.Pattern.compile("(?i)\\b" + java.util.regex.Pattern.quote(c.getName()) + "\\b").matcher(text).find())) {
                to.add(b);
            }
        }
        if (to.isEmpty() && target == null) {
            for (Bot b : all) {
                Character c = b.bot;
                if (c == null || c == speaker) {
                    continue;
                }
                boolean heard = switch (chat) {
                    case PARTY -> c.getParty() != null && speaker.getParty() != null && c.getParty().getId() == speaker.getParty().getId();
                    case BUDDY, GUILD -> b.leader() == speaker;
                    case MAP -> c.getMap() == speaker.getMap() && b.leader() == speaker;
                    case WHISPER -> false;
                };
                if (heard) {
                    to.add(b);
                }
            }
            if (to.isEmpty() && chat == BotBrain.Chat.MAP) { // nobody follows him here: the nearest bot on this screen
                Bot best = null;
                for (Bot b : all) {
                    Character c = b.bot;
                    if (c != null && c != speaker && c.getMap() == speaker.getMap()
                            && Math.abs(c.getPosition().x - speaker.getPosition().x) <= SCREEN_W && Math.abs(c.getPosition().y - speaker.getPosition().y) <= SCREEN_H
                            && (best == null || c.getPosition().distanceSq(speaker.getPosition()) < best.bot.getPosition().distanceSq(speaker.getPosition()))) {
                        best = b;
                    }
                }
                if (best != null) {
                    to.add(best);
                }
            }
        }
        for (Bot b : to) {
            Character c = b.bot;
            if (c != null) {
                BotWorld.answered(c.getId(), speaker.getId());
            }
            b.told.add(speaker.getId());
            BotAlly.ask(b, speaker, text);
            b.brain.onChat(speaker, text, chat);
        }
    }

    static Move pollDue(Queue<Move> q, long now) {
        Move m = q.peek();
        return m != null && now - m.at() >= DELAY_MS ? q.poll() : null;
    }

    static boolean fighting(long now, long ownerHitAt, boolean sameMap, boolean hasTarget) {
        return sameMap && hasTarget && now - ownerHitAt < IDLE_MS;
    }

    static boolean low(int cur, int max, int pct) {
        return cur * 100L < (long) max * pct;
    }

    private static long overAt; // last over-budget log, rate-limited

    private static final Map<Integer, java.util.concurrent.Future<?>> RUNNING = new java.util.HashMap<>(); // map id -> its bots' last tick job
    private static final int POOL_THREADS = Math.max(2, Runtime.getRuntime().availableProcessors() - 2);
    private static final java.util.concurrent.ExecutorService POOL = java.util.concurrent.Executors.newFixedThreadPool(POOL_THREADS, r -> {
        Thread t = new Thread(r, "bot-tick");
        t.setDaemon(true);
        return t;
    });

    private static final ThreadLocal<List<Bot>> GROUP = new ThreadLocal<>(); // on a bot-tick thread: the bots of the map being ticked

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
                        log.error("[bot] tick job failed", ex);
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
                log.warn("[bot] tick over budget: {} ms for {} bots on {} threads, worst {} {} ms", ms, all.size(), POOL_THREADS, c == null ? "?" : c.getName(), worst[0] / 1_000_000);
            }
        }
    }

    private void tick() {
        Character c = bot;
        org.slf4j.MDC.put("bot", c == null ? "" : c.getName());
        long t0 = System.nanoTime();
        try {
            step();
        } catch (Exception e) {
            if (!String.valueOf(e).equals(lastError)) {
                lastError = String.valueOf(e);
                StackTraceElement at = e.getStackTrace().length > 0 ? e.getStackTrace()[0] : null;
                BotEvents.emit(c, BotEvents.Kind.ERROR, 0, 0, 0, 0, e.getClass().getSimpleName() + ":" + (at == null ? "?" : at.getClassName() + "." + at.getLineNumber()));
                log.error("Bot tick failed", e);
            }
        } finally {
            stats.tick(System.nanoTime() - t0);
            org.slf4j.MDC.remove("bot");
        }
    }

    void step() {
        if (bot == null) {
            return;
        }
        Character stored = leader;
        if (stored != null && !stored.isLoggedin()) {
            leader = null; // he stays online and plays on his own
        }
        Character follow = leader();
        if (follow != null && follow.getClient().getChannel() != bot.getClient().getChannel()) {
            changeChannel(follow.getClient().getChannel()); // he follows his leader's channel
        }
        if (!bot.isLoggedin()) {
            quit = true; // tickAll stops him once the pool is done
            return;
        }
        style = BotStyle.of(bot);
        long now = BotClock.now();
        stats.jumps += body == null ? 0 : body.takeJumps();
        stats.flush(bot, now);
        if (bot.getLevel() != lastLevel || bot.getJob().getId() != lastJob) {
            if (lastLevel > 0) {
                if (bot.getJob().getId() != lastJob) {
                    BotEvents.emit(bot, BotEvents.Kind.JOB, bot.getJob().getId(), 0, 0, 0);
                }
                if (bot.getLevel() != lastLevel) {
                    BotBuild.spend(bot);
                    int mins = (int) ((now - levelAt) / 60_000);
                    BotEvents.emit(bot, BotEvents.Kind.LEVEL, bot.getLevel(), mins, 0, 0);
                }
            }
            lastLevel = bot.getLevel();
            lastJob = bot.getJob().getId();
            levelAt = now;
        }
        if (!bot.isAlive()) {
            if (deadAt == 0) {
                deadAt = now;
                BotEvents.emit(bot, BotEvents.Kind.DEATH, lastHitBy, bot.getCurrentMaxHp(), BotStats.pots(bot) >> 16, BotStats.pots(bot) & 0xffff);
                BotMobs.releaseAll(bot);
                Character lead = leader();
                if (lead != null) {
                    lead.dropMessage(5, "Your bot died.");
                }
            } else if (now - deadAt >= DEATH_MS) {
                respawn();
            }
            return;
        }
        deadAt = 0;
        MapleMap map = bot.getMap();
        if (map.getId() != arrivedMap) {
            arrive(map, now);
        }
        if (!avoid.isEmpty()) {
            pruneAvoid(now);
        }
        BotMobs.tick(bot, now);
        Point pos = bot.getPosition();
        BotPhysics.Field field = BotPhysics.forMap(map);
        if (field == null) {
            body = null;
        } else if (body == null || bodyMap != map || !pos.equals(bodyAt)) {
            body = new BotBody(field, pos.x, pos.y, now);
            body.sendGapMs = BotBody.SEND_MS;
            bodyMap = map;
            bodyAt = new Point(pos);
            route.plan = null;
        }
        keys = 0;
        think(map, pos, now);
        if (bot.getMap() != map) { // think warped him: the old body would overwrite his new position with the old map's
            return;
        }
        if (keys != 0) {
            BotChair.stand(bot);
        }
        drive(map, now);
        hazards(map, now);
        regen(map, now);
    }

    private int weaponId() {
        Item w = weapon();
        return w == null ? 0 : w.getItemId();
    }

    private BotAttack.Swing swing(MapleMap map, Point pos, Boolean left) {
        return BotAttack.family(bot.getJob().getId(), weaponId()).pick(this, map, pos, left);
    }

    void attack(BotAttack.Swing sw) {
        long hp = 0;
        for (Monster m : sw.mobs()) {
            hp += m.getHp();
        }
        for (Monster m : sw.mobs()) {
            if (m.damagedByOtherThan(id -> id == bot.getId() || bot.isPartyMember(id) || bot.getMap().getCharacterById(id) instanceof Character o && o.getClient() instanceof BotClient)) {
                BotEvents.emit(bot, BotEvents.Kind.KS, m.getId(), 0, 0, 0);
            }
        }
        BotAttack.family(bot.getJob().getId(), weaponId()).send(this, sw);
        for (Monster m : sw.mobs()) {
            hp -= m.getHp();
            if (!m.isAlive()) {
                stats.kills++;
                stats.killsEver++;
            }
        }
        stats.dealt += hp;
        winDealt += hp;
        stats.skill(sw.skill(), sw.fx() == null ? 0 : sw.fx().getMpCon(), sw.mobs().size());
    }

    boolean can(BotGate.Action a) {
        return BotGate.can(a, bot::hasDisease);
    }

    /** The death dialog's OK: the client asks to change map to the return map and the server revives him there (EXP loss and buffs are the server's). */
    private void respawn() {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(1);
        o.writeInt(bot.getMap().getReturnMapId());
        o.writeString("");
        o.writeByte(0);
        o.writeByte(0);
        o.writeByte(0);
        via = BotEvents.Via.DEATH.ordinal();
        CHANGE_MAP.handlePacket(in(o), bot.getClient());
        bot.setMapTransitionComplete();
        deadAt = 0;
        invincibleUntil = 0;
        swipes.clear();
        BotWorld.respawned(bot.getId());
        Character lead = leader();
        if (lead != null) {
            followMapChange(lead);
        }
    }

    /** The client's recovery (v84 TryRecovery): the HP timer only runs while he stands still and is hurt, the MP timer runs in any pose (owner truth: MP ticks every 10 s while walking or hanging on a rope); stunned freezes both. At the interval HEAL_OVER_TIME goes through the real handler. */
    private void regen(MapleMap map, long now) {
        long dt = Math.min(now - regenAt, 200);
        regenAt = now;
        if (body == null || bot.hasDisease(Disease.STUN)) {
            return;
        }
        boolean still = body.phys.state() == BotPhysics.STAND && now >= swingUntil;
        java.util.function.IntUnaryOperator lvl = bot::getSkillLevel;
        if (still && bot.getHp() < bot.getCurrentMaxHp()) {
            hpRegenMs += dt;
        }
        if (bot.getMp() < bot.getCurrentMaxMp()) {
            mpRegenMs += dt;
        }
        int hp = 0;
        int mp = 0;
        if (hpRegenMs >= BotRegen.hpInterval(lvl)) {
            hpRegenMs = 0;
            hp = Math.max(BotRegen.hp(BotRegen.hpBonus(lvl), map.getRecovery()), BotChair.recovery(bot));
        }
        if (mpRegenMs >= BotRegen.INTERVAL_MS) {
            mpRegenMs = 0;
            mp = BotRegen.mp(BotRegen.mpBonus(lvl, bot.getLevel()), map.getRecovery());
        }
        for (int[] amounts : new int[][]{{hp, 0}, {0, mp}}) { // the client sends its HP and MP timers as separate packets
            if (amounts[0] > 0 || amounts[1] > 0) {
                HEAL.handlePacket(in(BotRegen.packet(Server.getInstance().getCurrentTimestamp(), amounts[0], amounts[1])), bot.getClient());
            }
        }
    }

    /** Fall landing and Map.wz obstacles, as TAKE_DAMAGE -3 through the real handler; one hit per invincibility window. */
    private void hazards(MapleMap map, long now) {
        if (body == null) {
            return;
        }
        int fallMs = body.phys.takeFallMs(), prevX = hazardX, prevY = hazardY;
        hazardX = body.phys.xi();
        hazardY = body.phys.yi();
        if (!vulnerable(now, invincibleUntil)) {
            return;
        }
        BotHazard.Hit h = BotHazard.fallFree(map.getId()) ? null : BotHazard.fall(fallMs, body.phys.facingRight());
        if (h == null) {
            h = BotHazard.trap(BotHazard.obstacles(map.getId()), hazardX, hazardY, prevX, prevY, bot.getHp(), now, rng());
        }
        if (h == null) {
            return;
        }
        HURT.handlePacket(in(BotHazard.packet(Server.getInstance().getCurrentTimestamp(), h.damage(), h.data())), bot.getClient());
        invincibleUntil = now + BotHazard.INVINCIBLE_MS;
        body.knocked(h.vx(), h.vy());
    }

    /** Runs the body with the keys decided this tick and sends the movement the way the client does. */
    private void drive(MapleMap map, long now) {
        if (bot == null || body == null || now - replayAt < REPLAY_QUIET_MS) {
            return;
        }
        Integer speed = bot.getBuffedValue(BuffStat.SPEED);
        Integer jump = bot.getBuffedValue(BuffStat.JUMP);
        int pct = 100 + (speed == null ? 0 : speed);
        if (bot.hasDisease(Disease.SLOW)) { // MobSkill.img slow: x is the speed percent he keeps
            pct = Math.min(pct, bot.getAllDiseases().get(Disease.SLOW).getRight().getX());
        }
        body.phys.setStats(pct, 100 + (jump == null ? 0 : jump));
        body.phys.setImmobile(!can(BotGate.Action.MOVE));
        keys = BotGate.keys(keys, BotPhysics.LEFT, BotPhysics.RIGHT, bot.hasDisease(Disease.CONFUSE));
        if (!can(BotGate.Action.JUMP)) {
            keys &= ~BotPhysics.JUMP;
        }
        byte[] move = body.advance(now, keys);
        Point at = new Point(body.phys.xi(), body.phys.yi());
        if (!at.equals(bodyAt) || bot.getStance() != body.stance()) { // the server's view follows every tick, the broadcast keeps the client's cadence
            bodyAt = at;
            bot.setStance(body.stance());
            map.movePlayer(bot, bodyAt);
        }
        broadcastMove(move);
        if (body.phys.fellOut()) { // like the client: back to the map's return point
            via = BotEvents.Via.WARP.ordinal();
            bot.changeMap(map.getReturnMap());
            bot.setMapTransitionComplete();
            Character lead = leader();
            if (lead != null) {
                followMapChange(lead);
            }
        }
    }

    private void broadcastMove(byte[] move) {
        if (move != null) {
            bot.getMap().broadcastMessage(bot, PacketCreator.movePlayer(bot.getId(), in(move), move.length), false);
        }
    }

    private static final long HANG_GRAB_MS = 20_000, NO_ROPE_MS = 120_000;
    private BotNav.Edge hangEdge;
    private int hangY;
    private long hangSince;
    private long noRopeUntil;

    /** Hanging on a rope to rest, until HP is back or he can buy potions; then down again. True while it owns the tick. */
    private boolean hang(MapleMap map, long now) {
        BotNav nav = BotNav.of(map);
        if (hangEdge == null || nav == null || body == null) {
            return false;
        }
        boolean stay = resting() && !tired(now) && (retreat || !BotShop.affordable(bot) && !shopper.running()) && leader() == null;
        if (stay && !body.phys.climbing() && now - hangSince > HANG_GRAB_MS) { // the rope would not take him
            hangEdge = null;
            noRopeUntil = now + NO_ROPE_MS;
            return false;
        }
        int k = route.hang(nav, body, hangEdge, hangY, stay);
        if (k < 0) {
            hangEdge = null;
            return false;
        }
        note("mode", stay ? "rest: hanging on a rope" : "rest over: down the rope");
        keys |= k;
        return true;
    }

    /** Low on HP with no HP potion, or retreating from a map that beats him: he stays out of fights until regen lifts him over the line (RETREAT_HP when retreating). */
    boolean resting() {
        int max = bot.getCurrentMaxHp();
        if (retreat && (bot.getHp() >= max * RETREAT_HP || BotShopData.count(BotShopData.uses(bot), BotShopData.Kind.HP) > 0 // potions: he drinks and goes on
                || tired(BotClock.now()) && bot.getMap().getAllMonsters().isEmpty())) { // safe in town: he heals and shops from there
            retreat = false;
        }
        boolean low = bot.getHp() < BotPotion.hpLine(bot.getJob().getId(), max, 0);
        boolean r = retreat && bot.getHp() < max * RETREAT_HP || low && BotShopData.count(BotShopData.uses(bot), BotShopData.Kind.HP) == 0;
        restSince = r ? (restSince == 0 ? BotClock.now() : restSince) : 0;
        return r;
    }

    private boolean tired(long now) {
        return restSince > 0 && now - restSince > REST_MAX_MS;
    }

    /** Every LOSE_WINDOW_MS: potions burning on a map that beats him (few kills, or he takes far more than he deals) means he retreats and picks another map, on the way to it too. */
    private void judge(long now) {
        if (now - windowAt < LOSE_WINDOW_MS) {
            return;
        }
        if (windowAt > 0 && farmSpot == null && leader() == null && !stay && drunk - windowPots >= LOSE_POTS
                && (stats.killsEver - windowKills < LOSE_KILLS || winTaken > LOSE_RATIO * winDealt)) {
            retreat = true;
            solo.lost(now);
        }
        winDealt = winTaken = 0;
        windowAt = now;
        windowKills = stats.killsEver;
        windowPots = drunk;
    }

    private void think(MapleMap map, Point pos, long now) {
        brain.expire(now);
        drink(map, pos, now);
        judge(now);
        touch(map, pos, now);
        if (now < swingUntil) {
            return;
        }
        if (stay) {
            queue.clear();
            returning = false;
            note("mode", "stay");
            return;
        }
        if (BotKpqPuzzle.tick(this, map, pos)) {
            note("mode", "kerning PQ puzzle");
            return;
        }
        if (hang(map, now)) {
            return;
        }
        Character lead = leader();
        Point shopSpot = shopper.tick(bot, lead, now);
        if (shopSpot != null) {
            note("mode", "shop run");
            if (inMotion()) {
                return;
            }
            if (!go(map, pos, shopSpot, 10)) {
                shopper.arrived(now);
                idle(map, pos, shopSpot);
            }
            return;
        }
        if (BotWorld.tick(this, map, pos, now)) {
            return;
        }
        if (solo.tick(now)) {
            return;
        }
        if (BotKpq.tick(this, pos, now)) {
            return;
        }
        if (followMap(lead, now)) {
            return;
        }
        boolean sameMap = lead != null && lead.getMap() == map;
        if (route.rope != null && (!travel.active() || body == null || !body.busy())) {
            route.rope = null; // on a floor again: the travel step below picks the rope anew
        }
        Point ropeSpot = route.rope == null ? null : travel.next(bot); // a portal in mid-rope: up to it, then press up
        if (ropeSpot != null) {
            if (body.phys.climbing() && pos.y <= ropeSpot.y && travel.enter(bot)) {
                mapChanged();
                return;
            }
            keys |= route.hang(BotNav.of(map), body, route.rope, ropeSpot.y, true);
            return;
        }
        if (inMotion()) {
            return;
        }
        if (shyHere && lead == null && !travel.active() && now - arrivedAt >= SHY_IDLE_MS && shy(map, lead)) {
            avoidMap(map, 0, now); // solo among strangers: BotSolo picks another map
        }
        if (travel.active() && warmed(map)) {
            Point to = travel.next(bot);
            if (to != null) {
                note("mode", "travel to map " + travel.dest());
                if (go(map, pos, to, BotTravel.STOP)) {
                    meet(map, pos, to, now);
                    return;
                }
                if (travel.enter(bot)) {
                    mapChanged();
                    return;
                }
                BotNav nav = BotNav.of(map);
                int up = noWay || body == null ? -1 : route.toSpot(nav, body, nav.platformOf(body.phys, pos), to);
                if (up >= 0) {
                    keys |= up;
                    return;
                }
                if (!noWay) {
                    return;
                }
                int dest = travel.dest(); // owner: no way on foot is an edge case to fix: he warps there and the case is logged (NAV_FAIL c=1)
                BotEvents.emit(bot, BotEvents.Kind.NAV_FAIL, map.getId(), dest, 1, 0);
                travel.cancel();
                bot.changeMap(dest);
                mapChanged();
                return;
            }
        }
        buff(now);
        if (BotAlly.tick(this, now) || BotSummon.tick(this, now)) {
            return;
        }
        if (resting()) { // out of HP potions and low: natural regen, on a platform no mob can reach, else in town
            queue.removeIf(m -> m.data() != null);
            returning = false;
            BotNav nav = BotNav.of(map);
            int on = nav == null ? -1 : nav.platformAt(pos);
            if (tired(now) && lead == null && farmSpot == null) { // regen is too slow to wait out: he heals and buys potions in town
                note("mode", "rest: to town");
                if (!travel.active()) {
                    solo.toTown(map.getReturnMap().getId());
                }
                return;
            }
            Point haven = on < 0 ? null : nav.calmSpot(map, on, pos);
            BotNav.Edge rope = on < 0 || now < noRopeUntil ? null : nav.hangRope(on, pos);
            if (rope != null && (haven == null || Math.abs(rope.x() - pos.x) < Math.abs(haven.x - pos.x) + Math.abs(haven.y - pos.y))) {
                hangEdge = rope; // a rope nearer than any calm platform: hang out of the mobs' reach
                hangY = BotNav.hangY(rope, nav.plats.get(on));
                hangSince = now;
                note("mode", "rest: to the rope");
            } else if (haven != null) {
                note("mode", "rest: low HP, no potions");
                if (!inMotion() && !go(map, pos, haven, 10)) {
                    BotChair.rest(bot);
                }
            } else {
                note("mode", "rest: no calm platform");
                if (on >= 0 && lead == null && farmSpot == null && !travel.active()) {
                    solo.toTown(map.getReturnMap().getId());
                }
            }
            return;
        }
        boolean here = sameMap || farmSpot != null || lead == null;
        boolean ready = BotNav.of(map) != null && now >= followUntil;
        boolean recent = ready && here && (farm || farmSpot != null || now - ownerHitAt < IDLE_MS) && !shy(map, lead);
        if (recent && awayFromSpot(BotNav.of(map), pos, farmSpot)) {
            note("mode", "travel to farm spot");
            if (go(map, pos, farmSpot, style.followDist())) {
                return;
            }
        }
        Monster mob = recent ? target(map, pos) : null;
        MapItem loot = recent && (fighting || now - lastFightAt < LOOT_SWEEP_MS) ? nearestLoot(map, pos, mob == null || awayFrom(map, pos, mob) || spot != null && Math.abs(mob.getPosition().x - pos.x) > style.lootWaitsPx() && BotNav.of(map).platformAt(pos) == spot.plat()) : null;
        if (recent && farmSpot == null && mob == null && loot == null && (circuit.active() || spotBack != null)) { // circuit: nothing to fight here yet
            Point trip = circuit.active() ? circuit.travel() : spotBack;
            BotAttack.Swing onTheWay = trip == null || circuit.leaving() ? null : swing(map, pos, null);
            if (onTheWay != null) {
                mob = onTheWay.mobs().get(0);
            } else {
                note("mode", trip == null ? "farm: wait on platform" : "farm: travel to next platform");
                returning = false;
                if (trip == null || go(map, pos, trip, style.followDist())) {
                    return;
                }
                circuit.blocked();
            }
        }
        if (fighting(now, farm || farmSpot != null ? now : ownerHitAt, here, mob != null || loot != null)) {
            if (!fighting) {
                progressAt = stuckSince = now;
            }
            fighting = true;
            lastFightAt = now;
            note("mode", "fight");
            queue.removeIf(m -> m.data() != null); // owner's walking is not replayed after a fight
            fight(map, pos, now, mob, loot);
            return;
        }
        if (fighting) {
            fighting = false;
            returning = here && (farmSpot != null || lead != null);
        }
        if (returning && here) {
            note("mode", "return to " + (farmSpot != null ? "farm spot" : "leader"));
            queue.clear();
            Point op = farmSpot != null ? farmSpot : lead.getPosition();
            if (go(map, pos, op, style.followDist())) {
                return;
            }
            idle(map, pos, op);
            returning = false;
            return;
        }
        returning = false;
        if (lead == null && farmSpot == null && !travel.active() && solo.map() < 0 && BotWorld.idleTown(this, map, pos, now)) {
            return;
        }
        note("mode", farmSpot != null ? "hold farm spot" : lead != null ? "follow leader" : "idle");
        if (farmSpot == null && lead == null) {
            if (now - idleLast > 2000) {
                idleSince = now;
            }
            idleLast = now;
            if (now - idleSince > 10_000) {
                BotEvents.emit(bot, BotEvents.Kind.IDLE, (int) (now - idleSince), 0, 0, 0);
                idleSince = now;
            }
        }
        if (farmSpot != null) {
            queue.clear();
            returning = BotNav.of(map) != null && BotNav.of(map).platformAt(pos) != BotNav.of(map).platformAt(farmSpot);
            return;
        }
        Move m;
        while ((m = pollDue(queue, now)) != null) {
            if (m.data() != null && m.mapId() == bot.getMapId()) {
                replayAt = now;
                bot.setStance(m.stance());
                map.movePlayer(bot, m.pos());
                map.broadcastMessage(bot, PacketCreator.movePlayer(bot.getId(),
                        new ByteBufInPacket(Unpooled.wrappedBuffer(m.data())), m.data().length), false);
            }
        }
    }

    /** The newest owner map change that is due, dropping it and every older move; null when none. */
    static Move dueMapChange(Queue<Move> q, long now) {
        Move last = null;
        for (Move m : q) {
            if (m.data() == null && now - m.at() >= DELAY_MS) {
                last = m;
            }
        }
        if (last != null) {
            Move cut = last;
            q.removeIf(m -> m.at() <= cut.at());
        }
        return last;
    }

    /** Like a party member the bot goes where the owner went, whatever else he is doing (farm spot, return trip); only `stay` keeps him. */
    private boolean followMap(Character lead, long now) {
        Move m = dueMapChange(queue, now);
        if (m == null) {
            return false;
        }
        replayAt = now;
        MapleMap dest = lead != null && lead.getMap().getId() == m.mapId() ? lead.getMap()
                : bot.getClient().getChannelServer().getMapFactory().getMap(m.mapId());
        via = BotEvents.Via.FOLLOW.ordinal();
        bot.changeMap(dest, m.pos());
        bot.setMapTransitionComplete();
        travel.cancel();
        mapChanged();
        return true;
    }

    /** A mob ahead on his walking line (same platform): per mob he jumps over it, stops and kills it, or walks into it; the trip goes on once it is behind him or dead. */
    private void meet(MapleMap map, Point pos, Point to, long now) {
        BotNav nav = BotNav.of(map);
        int dir = (keys & BotPhysics.RIGHT) != 0 ? 1 : (keys & BotPhysics.LEFT) != 0 ? -1 : 0;
        int plat = nav == null || body == null ? -1 : nav.platformOf(body.phys, pos);
        if (plat < 0 || dir == 0 || !body.phys.onGround()) {
            return;
        }
        Monster m = map.getMonsterByOid(travel.meetOid);
        if (travel.meetPlan == BotTravel.Plan.KILL && m != null && m.isAlive() && now < meetUntil && nav.platformAt(m.getPosition()) == plat) {
            keys = 0;
            note("mode", "travel: kill the mob on the way");
            fight(map, pos, now, m, null);
            return;
        }
        boolean toHere = nav.platformAt(to) == plat;
        int reach = toHere ? (to.x - pos.x) * dir + BotTravel.STOP : Integer.MAX_VALUE;
        BotNav.Plat p = nav.plats.get(plat);
        int room = toHere ? reach : dir > 0 ? p.x2() - pos.x : pos.x - p.x1();
        Monster first = null;
        Rectangle fb = null;
        int near = 0, mobs = 0;
        for (Monster c : map.getAllMonsters()) {
            Rectangle b = c.isAlive() && c.getPADamage() > 0 && !c.getStats().isFriendly() ? BotHit.body(c) : null;
            int ahead = (c.getPosition().x - pos.x) * dir;
            int n = b == null ? 0 : dir > 0 ? b.x - pos.x : pos.x - (b.x + b.width);
            if (b == null || ahead <= 0 || ahead > reach || n > 2 * BotTravel.AHEAD_PX || nav.platformAt(c.getPosition()) != plat) {
                continue;
            }
            mobs++;
            if (first == null || n < near) {
                first = c;
                fb = b;
                near = n;
            }
        }
        if (first == null || near > BotTravel.AHEAD_PX) {
            return;
        }
        if (first.getObjectId() != travel.meetOid) {
            int land = (dir > 0 ? fb.x + fb.width - pos.x : pos.x - fb.x) + LAND_PX;
            double rise = BotNav.JUMP_SPEED * BotNav.JUMP_SPEED / (2 * BotNav.GRAVITY) - (pos.y - fb.y); // apex above the mob's top
            boolean small = rise > 0 && 2 * Math.sqrt(2 * rise / BotNav.GRAVITY) * BotNav.WALK_SPEED * 1.3 >= fb.width + LAND_PX; // clears its width at 1.3 x walk speed in the air
            travel.meetOid = first.getObjectId();
            travel.meetPlan = BotTravel.pick(bot.getLevel(), first.getLevel(), mobs, small, land <= room && can(BotGate.Action.JUMP), farmable(first), rng().nextDouble());
            meetUntil = now + MEET_KILL_MS;
        }
        if (travel.meetPlan == BotTravel.Plan.JUMP && near <= JUMP_AT_PX) {
            passKeys = keys & (BotPhysics.LEFT | BotPhysics.RIGHT);
            jump();
        }
    }

    private void mapChanged() {
        farmSpot = null;
        boolean follow = circuit.follow;
        circuit.reset();
        circuit.follow = follow;
        fighting = false;
        returning = false;
    }

    /** The first route search parses many maps: it runs on another thread, and he goes on as before until it is done. */
    private boolean warmed(MapleMap map) {
        String key = map.getId() + ">" + travel.dest();
        if (!key.equals(warmKey)) {
            warmKey = key;
            int from = map.getId(), to = travel.dest(), level = bot.getLevel();
            long mesos = bot.getMeso();
            warm = java.util.concurrent.CompletableFuture.runAsync(() -> BotTravel.route(from, to, BotTravel.boat(level, mesos)));
        }
        return warm.isDone();
    }

    private void arrive(MapleMap map, long now) {
        BotEvents.emit(bot, BotEvents.Kind.MAP, arrivedMap, via, 0, 0);
        via = BotEvents.Via.PORTAL.ordinal();
        arrivedMap = map.getId();
        arrivedAt = now;
        told.clear();
        partyPlat = -1;
        shyHere = !strangers(map, true).isEmpty();
    }

    /** Real players (not bots) on the map who are not his leader or party: with `consent` false also those who instructed him. */
    private List<Character> strangers(MapleMap map, boolean consent) {
        Character lead = leader();
        List<Character> out = new ArrayList<>();
        for (Character p : map.getAllPlayers()) {
            if (p != bot && !(p.getClient() instanceof BotClient) && p != lead && !bot.isPartyMember(p) && !(consent && told.contains(p.getId()))) {
                out.add(p);
            }
        }
        return out;
    }

    /** He arrived among real players who have not asked for him, and they are still there: he does not fight (his leader on the map is who he plays for). */
    private boolean shy(MapleMap map, Character lead) {
        if (shyHere && strangers(map, true).isEmpty()) {
            shyHere = false;
        }
        return shyHere && !(lead != null && lead.getMap() == map);
    }

    private void avoidMap(MapleMap map, int by, long now) {
        avoid.put(map.getId(), now + AVOID_MS);
        if (by != 0) {
            avoidBy.put(map.getId(), by);
        }
        shyHere = false;
    }

    private void pruneAvoid(long now) {
        avoid.entrySet().removeIf(e -> {
            Integer by = avoidBy.get(e.getKey());
            Character who = by == null ? null : bot.getClient().getWorldServer().getPlayerStorage().getCharacterById(by);
            boolean done = e.getValue() <= now || by != null && (who == null || who.getMapId() != e.getKey());
            if (done) {
                avoidBy.remove(e.getKey());
            }
            return done;
        });
    }

    /** "Go away": this map is off limits for a while, the speaker's party and lead are given up, and he walks to the return town. */
    void leave(Character speaker) {
        synchronized (Bot.class) {
            if (bot == null) {
                return;
            }
            MapleMap map = bot.getMap();
            avoidMap(map, speaker == null ? 0 : speaker.getId(), BotClock.now());
            Party party = bot.getParty();
            if (party != null && speaker != null && speaker.getParty() != null && speaker.getParty().getId() == party.getId()) {
                BotEvents.emit(bot, BotEvents.Kind.PARTY, 0, party.getLeaderId(), 0, 0);
                Party.leaveParty(party, bot.getClient());
            }
            if (speaker != null && leader == speaker) {
                leader = null;
            }
            if (speaker != null) {
                told.remove(speaker.getId());
            }
            farmSpot = null;
            stay = false;
        }
    }

    /** The gm-2 warp-to-player command's function, no gm check: he appears on the speaker's map. */
    void bringTo(Character speaker) {
        synchronized (Bot.class) {
            if (bot != null) {
                BotWorld.invitedBy(bot.getId(), speaker.getId());
            }
            if (bot != null && speaker.getMap() != bot.getMap() && ReachCommand.reach(bot, speaker)) {
                bot.setMapTransitionComplete();
            }
        }
    }

    /** He gave up on this mob or drop for now (no way to it, no progress). */
    boolean ignores(int oid) {
        return ignored.getOrDefault(oid, 0L) > BotClock.now();
    }

    Item weapon() {
        return bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
    }

    private boolean farmable(Monster m) {
        if (kpq.hunt) {
            return m.isAlive() && !m.getStats().isFriendly();
        }
        return m.isAlive() && !m.getStats().isFriendly() && !m.isBoss() && m.getExp() > 0 && BotFight.mob(m.getId())[1] == 0
                && m.getLevel() <= bot.getLevel() + 10 && ignored.getOrDefault(m.getObjectId(), 0L) <= BotClock.now()
                && (m.getObjectId() == hitByOid && BotClock.now() - hitAt < 5000 // a mob hitting him he fights back, whoever's it is
                    || (farmSpot == null || Math.abs(m.getPosition().x - farmSpot.x) <= FARM_RADIUS) && !claimed(m) && !m.damagedByOtherThan(this::ours));
    }

    /** Him, his leader and his party: whose damage on a mob does not make it someone else's. */
    private boolean ours(int id) {
        Character lead = leader();
        return id == bot.getId() || lead != null && id == lead.getId() || bot.isPartyMember(id);
    }

    /** Another bot on this map fights it or drives its aggro. */
    private boolean claimed(Monster m) {
        List<Bot> group = GROUP.get();
        for (Bot o : group != null ? group : BOTS.values()) {
            if (o != this && o.bot != null && o.bot.getMap() == bot.getMap() && o.fighting && o.targetId == m.getObjectId()) {
                return true;
            }
        }
        BotMobs.Drive d = BotMobs.drive(m);
        return d != null && d.by != null && d.by != bot;
    }

    List<Monster> inBox(MapleMap map, Rectangle box, Point pos, int cap) {
        List<Monster> out = new ArrayList<>();
        for (MapObject o : map.getMapObjectsInRect(box, List.of(MapObjectType.MONSTER))) {
            if (o instanceof Monster m && farmable(m)) {
                out.add(m);
            }
        }
        out.sort(Comparator.comparingInt(m -> Math.abs(m.getPosition().x - pos.x)));
        return out.subList(0, Math.min(cap, out.size()));
    }

    void fight(MapleMap map, Point pos, long now, Monster mob, MapItem loot) {
        boolean leaving = circuit.leaving() && (mob == null || !onTop(pos, mob.getPosition())); // a mob on top of him is hit, whatever the platform he is leaving
        // a mob within the box's 10 px margin (BotFight.box) is hit facing either way: no turn for a ground mob's ~11 px 90 ms steps
        BotAttack.Swing sw = leaving ? null : swing(map, pos, mob == null || body == null ? null : Math.abs(mob.getPosition().x - pos.x) <= 10 ? (Boolean) !body.phys.facingRight() : mob.getPosition().x < pos.x);
        if (sw == null && mob != null && !leaving) { // a mob on his platform in reach on the other side is killed before he walks on
            BotAttack.Swing behind = swing(map, pos, null);
            sw = behind != null && !awayFrom(map, pos, behind.mobs().get(0)) ? behind : null;
        }
        boolean acted = false;
        int id;
        Point goal;
        boolean grab = loot != null && prized(loot) && bot.getHp() >= BotPotion.hpLine(bot.getJob().getId(), bot.getCurrentMaxHp(), 0); // a scroll, equip or star beats the fight unless he is in danger
        if (!grab && sw == null && mob != null && mob.getObjectId() == engaged && now < engageAt && !leaving) { // turned to it a moment ago: he waits for it, he does not walk off and turn back
            id = engaged;
            goal = mob.getPosition();
            idle(map, pos, goal);
        } else if (sw != null && !grab) {
            castMp = sw.fx() == null ? 0 : BotAttack.family(bot.getJob().getId(), weaponId()) == BotMagic.INSTANCE ? BotMagic.mpCost(bot, sw.fx()) : sw.fx().getMpCon();
            id = sw.mobs().get(0).getObjectId();
            note("plan", (sw.skill() == 0 ? "basic attack" : "skill " + sw.skill()) + " on " + sw.mobs().size() + " mob(s), facing " + (sw.left() ? "left" : "right"));
            goal = sw.mobs().get(0).getPosition();
            Point away = backstep && body != null ? BotRanged.away(bot, BotNav.of(map), body.phys, pos, sw) : null;
            backstep = away != null;
            if (away != null && walk(map, pos, away, 5)) {
                stuck(id, pos, away, true, now);
                return;
            }
            boolean facing = body != null && body.phys.state() == BotPhysics.STAND && body.phys.facingRight() != sw.left() // stood and turned on an earlier tick
                    && can(BotGate.Action.ATTACK);
            idle(map, pos, new Point(pos.x + (sw.left() ? -1 : 1), pos.y));
            if (sw.mobs().stream().noneMatch(m -> m.getObjectId() == engaged)) {
                engaged = id;
                engageAt = now + style.reactMinMs() + (long) (rng().nextDouble() * style.reactSpreadMs());
            }
            if (facing && now >= engageAt) {
                attack(sw);
                acted = true;
            }
        } else if (loot != null && (grab || mob == null || lootMode(now, awayFrom(map, pos, mob) || loot.age() >= LOOT_LATE_MS || lootFirst(style, pos, mob, loot.getPosition(), loot.getObjectId() == lootId)))) {
            id = loot.getObjectId();
            note("target", "loot " + id);
            lootId = id;
            goal = loot.getPosition();
            go(map, pos, goal, 10);
            if (noWay) {
                ignored.put(id, now + 3000);
            } else if (inPickupRange(pos, goal, loot)) { // like the client: only what lies in his pick-up box, never from afar
                bot.pickupItem(loot);
                if (loot.isPickedUp()) {
                    if (loot.getOwnerId() > 0 && loot.getOwnerId() != bot.getId() && !bot.isPartyMember(loot.getOwnerId())) {
                        BotEvents.emit(bot, BotEvents.Kind.KS, loot.getItemId(), loot.getOwnerId(), 0, 0);
                    }
                    if (loot.getMeso() > 0) {
                        stats.mesos += loot.getMeso();
                    } else {
                        stats.items++;
                        if (loot.getItemId() / 1_000_000 == 1) {
                            BotEvents.emit(bot, BotEvents.Kind.LOOT_RARE, loot.getItemId(), 1, 0, 0);
                        }
                    }
                }
                acted = true;
                if (!loot.isPickedUp() && loot.getMeso() == 0 && !bot.canHold(loot.getItemId()) && now - outAt > 60_000) {
                    outAt = now;
                    BotEvents.emit(bot, BotEvents.Kind.OUT, 3, 0, 0, 0);
                }
                if (!loot.isPickedUp()) { // refused (just dropped, not his): the mobs and the other piles first
                    ignored.put(id, now + 3000);
                }
            }
        } else {
            id = mob.getObjectId();
            lootId = 0;
            note("target", "mob " + mob.getId() + " oid " + id + " at " + mob.getPosition().x + "," + mob.getPosition().y);
            goal = mob.getPosition();
            Item w = weapon();
            if (hopRollId != id) {
                hopRollId = id;
                hop = rng().nextDouble() < style.hopChance();
            }
            if (!go(map, pos, goal, standOff(w == null ? 0 : w.getItemId()))) {
                // no swing reaches it from here (sw is null): on his own platform, close in until one does (mob on a lower step, body out of the box)
                if (!(BotNav.of(map).platformAt(goal) == BotNav.of(map).platformAt(pos) && walk(map, pos, goal, ARRIVE_PX))) {
                    idle(map, pos, goal);
                }
            } else if (hop && Math.abs(goal.x - pos.x) > style.hopMinPx() && BotNav.of(map).platformAt(goal) == BotNav.of(map).platformAt(pos) && can(BotGate.Action.JUMP)) { // an air swing needs the mob on his own platform
                hop = false;
                airSwing = true;
                jump();
            }
        }
        stuck(id, pos, goal, acted, now);
    }

    /** A mob inside the swing box's body margin (BotFight.box): hit from either side, even while he walks off a platform. */
    static boolean onTop(Point pos, Point mob) {
        return Math.abs(mob.x - pos.x) <= BODY_PX && Math.abs(mob.y - pos.y) <= BODY_PX;
    }

    /** The client's pick-up box (v84 CDropPool::TryPickUpDrop): 25 px either side, 50 above to 10 below his feet; a drop is his to take only PICK_MS after it fell. */
    private static boolean inPickupRange(Point pos, Point at, MapItem loot) {
        return Math.abs(at.x - pos.x) <= 25 && at.y >= pos.y - 50 && at.y <= pos.y + 10 && loot.age() >= PICK_MS;
    }

    /** How near he walks before a swing should reach: shooters and casters stop at their reach, melee at the weapon's. */
    private int standOff(int wid) { // ponytail: no back-off under engageMinPx yet
        BotAttack fam = BotAttack.family(bot.getJob().getId(), wid);
        BotRanged.Spacing sp = BotRanged.Spacing.of(bot.getJob().getId());
        return fam == BotRanged.INSTANCE ? Math.max(20, (int) (BotRanged.basicRangePx(bot, BotFight.weaponType(wid)) * sp.engageMaxFrac()) - 20)
                : fam == BotMagic.INSTANCE ? BotMagic.BOLT_REACH_PX - 40 : Math.max(20, -BotFight.weapon(wid)[1] - 20);
    }

    /** Loot or mob: a change of mind sticks for LOOT_MODE_MS, so a mob crossing the line does not turn him back and forth. */
    private boolean lootMode(long now, boolean want) {
        if (want != lootMode && (now - lootModeAt >= LOOT_MODE_MS || now < lootModeAt)) {
            lootMode = want;
            lootModeAt = now;
        }
        return lootMode;
    }

    /** Mobs first: loot waits while a mob is near, unless it lies on the way to that mob (a player loots in passing and when clear). A pile he already walks to is dropped only once a mob is really close (no flicker at the line). */
    static boolean lootFirst(BotStyle st, Point pos, Monster mob, Point loot, boolean walking) {
        if (mob == null) {
            return true;
        }
        int mx = mob.getPosition().x;
        return Math.abs(mx - pos.x) > (walking ? st.lootDropsPx() : st.lootWaitsPx()) || loot.x >= Math.min(pos.x, mx) && loot.x <= Math.max(pos.x, mx);
    }

    /** No progress toward the current target for 5 s: drop it for a while; for 20 s: give up fighting and follow. */
    private void stuck(int id, Point pos, Point goal, boolean acted, long now) {
        int dist = Math.abs(goal.x - pos.x) + Math.abs(goal.y - pos.y);
        int plat = BotNav.of(bot.getMap()).platformAt(pos);
        if (id != progressId || plat != lastPlatform) {
            progressId = id;
            lastPlatform = plat;
            bestDist = dist;
            progressAt = now;
            stuckSince = stuckSince == 0 ? now : stuckSince; // the first target: no 'stuck since the epoch'
        }
        if (acted || dist < bestDist - 5) {
            bestDist = Math.min(bestDist, dist);
            progressAt = stuckSince = now;
        } else if (now - stuckSince > STUCK_FOLLOW_MS && leader() != null) { // a solo bot has no one to follow: he only drops the target
            BotEvents.emit(bot, BotEvents.Kind.STUCK, pos.x, pos.y, (int) (now - stuckSince), plat);
            followUntil = now + 60_000;
            progressAt = stuckSince = now;
        } else if (now - progressAt > STUCK_TARGET_MS) {
            BotEvents.emit(bot, BotEvents.Kind.STUCK, pos.x, pos.y, (int) (now - progressAt), plat);
            ignored.put(id, now + 30_000);
            progressAt = now;
            if (now - stuckFrom > STUCK_LEAVE_MS) {
                stuckFrom = now;
                stuckDrops = 0;
            }
            if (++stuckDrops >= STUCK_LEAVE && leader() == null && farmSpot == null && !stay) {
                stuckDrops = 0;
                solo.lost(now);
            }
        }
    }

    /** Keeps his learned buff skills up through the real skill-use handler, without dipping MP below the potion line. */
    private void buff(long now) {
        if (!can(BotGate.Action.SKILL)) {
            return;
        }
        Skill sk = nextBuff(bot, style, castMp, id -> buffRetryAt.getOrDefault(id, 0L) > now, why -> note("buff", why));
        if (sk == null) {
            return;
        }
        int lv = bot.getSkillLevel(sk);
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0);
        o.writeInt(sk.getId());
        o.writeByte(lv);
        CAST.handlePacket(in(o), bot.getClient());
        boolean up = bot.hasBuffFromSourceid(sk.getId());
        stats.skill(sk.getId(), sk.getEffect(lv).getMpCon(), 0);
        log.info("[bot] buff: cast skill {} lv{}{}", sk.getId(), lv, up ? " ok" : " had no effect, retry in 30s"); // every cast, never deduplicated
        if (!up) {
            buffRetryAt.put(sk.getId(), now + 30_000);
        }
        Item w = weapon();
        BotTiming.Move mv = BotTiming.cast(sk.getId(), w == null ? 0 : w.getItemId(), bot.getLevel(), attackSpeed(w));
        swingUntil = mv == null ? 0 : now + mv.totalMs();
    }

    /** First learned self-buff (duration and buff stats in its data, any class) that is not up and that he can pay for without dipping under the potion line. */
    static Skill nextBuff(Character chr, BotStyle st, int castMp, IntPredicate skipped, Consumer<String> why) {
        for (Skill sk : new ArrayList<>(chr.getSkills().keySet())) {
            int lv = chr.getSkillLevel(sk);
            StatEffect e = lv > 0 ? sk.getEffect(lv) : null;
            if (e == null || st.excludes(chr, sk.getId()) || BotSummon.isSummon(sk.getId()) || e.getDuration() <= 0 || e.getStatups().isEmpty() || e.isMonsterRiding() || chr.hasBuffFromSourceid(sk.getId())
                    || chr.skillIsCooling(sk.getId()) || skipped.test(sk.getId())
                    || chr.getMp() - e.getMpCon() < BotPotion.mpLine(castMp, chr.getCurrentMaxMp())) {
                continue;
            }
            if (low(chr.getMp() - e.getMpCon(), chr.getCurrentMaxMp(), 30) || e.getHpCon() > 0 && low(chr.getHp() - e.getHpCon(), chr.getCurrentMaxHp(), 50)) {
                why.accept("buff " + sk.getId() + " waits: no MP/HP above the potion line");
                continue;
            }
            return sk;
        }
        return null;
    }

    /** One INFO line per change of a decision topic (mode, target, skill, buff, route), prefix [bot], for reading the owner's report from the log. */
    void note(String topic, String msg) {
        if (!msg.equals(notes.put(topic, msg))) {
            log.info("[bot] {}: {}", topic, msg);
            Long last = rejectAt.get(msg);
            long now = BotClock.now();
            if ((topic.equals("skill-skip") || topic.equals("buff")) && (last == null || now - last >= 60_000 || now < last)) {
                rejectAt.put(msg, now); // one row per reason a minute: the buff topic alternates between messages every tick
                BotEvents.emit(bot, BotEvents.Kind.REJECT, 1, msg.contains("cooling") ? 1 : msg.contains("no MP") ? 2 : msg.contains("no HP") ? 3 : msg.contains("ammo") ? 4 : 5, 0, 0, msg);
                if (msg.contains("no ammo")) {
                    BotEvents.emit(bot, BotEvents.Kind.OUT, 2, 0, 0, 0);
                }
            }
        }
    }

    String mode() {
        return notes.getOrDefault("mode", "");
    }

    int attackSpeed(Item w) {
        return BotTiming.speed(BotTiming.weaponSpeed(w == null ? 0 : w.getItemId()), bot.getBuffedValue(BuffStat.BOOSTER));
    }

    /** First byte of every attack: 1 until his first map change after login, 0 after (v84 client truth log: 150 of 429 attacks 1, the rest 0, flipping at CHANGE_MAP). */
    int fieldKey() {
        if (bot.getMapId() != keyMap) {
            keyMap = -1;
        }
        return keyMap < 0 ? 0 : 1;
    }

    /** A new attack waits for the previous swing's animation, whatever code path asks for it. */
    static boolean swung(long now, long swingUntil) {
        return now >= swingUntil;
    }

    static double lineChance(boolean darkness, double chance) {
        return darkness ? DARKNESS_HIT : chance;
    }

    static boolean vulnerable(long now, long invincibleUntil) {
        return now >= invincibleUntil;
    }

    /** Mob body or mob attack overlapping him, like the client's check; at most one hit per invincibility window. */
    private void touch(MapleMap map, Point pos, long now) {
        BotHit.Hit hit = null;
        Monster by = null;
        for (java.util.Iterator<Swipe> it = swipes.iterator(); it.hasNext(); ) {
            Swipe s = it.next();
            if (s.due() <= now) {
                it.remove();
                if (hit == null && vulnerable(now, invincibleUntil) && (hit = BotHit.attacking(s.mob(), s.attack(), pos.x, pos.y)) != null) {
                    by = s.mob();
                }
            }
        }
        if (hit == null && vulnerable(now, invincibleUntil)) {
            for (Monster m : map.getAllMonsters()) {
                if ((hit = BotHit.touching(m, pos.x, pos.y)) != null) {
                    by = m;
                    break;
                }
            }
        }
        if (hit == null) {
            return;
        }
        int job = bot.getJob().getId();
        boolean miss = BotHit.dodged(by.getId(), avoid(), by.getLevel(), bot.getLevel(), job, hit.magic(), rng());
        int damage = miss ? 0 : hit.damage(defense(hit.magic()), BotHit.standardPdd(job, bot.getLevel()), by.getLevel(), body(), rng());
        boolean knockedLeft = hit.direction() == 1;
        OutPacket p = hit.attack() < 0 ? BotPackets.touch(damage, by.getId(), by.getObjectId(), knockedLeft)
                : BotPackets.mobAttack(hit.attack(), damage, by.getId(), by.getObjectId(), knockedLeft);
        HURT.handlePacket(in(p), bot.getClient());
        lastHitBy = by.getId();
        hitByOid = by.getObjectId();
        hitAt = BotClock.now();
        if (!miss) {
            stats.taken += damage;
            winTaken += damage;
            if (damage * 10L >= bot.getCurrentMaxHp() * 3L) {
                BotEvents.emit(bot, BotEvents.Kind.BIG_HIT, by.getId(), damage, (int) (damage * 100L / bot.getCurrentMaxHp()), 0);
            }
        }
        invincibleUntil = now + INVINCIBLE_MS; // SetDamaged 0x9973a4: a miss opens the same 1500 ms window (counter -1500, counts up to 0)
        if (miss) {
            return;
        }
        if (body != null && !standsFirm()) {
            int v = bot.getBuffedValue(BuffStat.POWERGUARD) != null ? 200 : 270;
            body.knocked(knockedLeft ? -v : v, -v);
        }
    }

    /** Power Stance: SetDamaged 0x996d2f rolls rand % 100 against the stance percent; below it he takes the damage without the knockback. */
    private boolean standsFirm() {
        Integer stance = bot.getBuffedValue(BuffStat.STANCE);
        return stance != null && rng().nextInt(100) < Math.min(100, stance);
    }

    private BotHit.Body body() {
        return new BotHit.Body(bot.getLevel(), bot.getJob().getId(), bot.getTotalStr(), bot.getTotalDex(), bot.getTotalInt(), bot.getTotalLuk());
    }

    /** Class base avoid (BotFight.baseAvoid, v84 client) + worn avoid + AVOID buff. */
    private double avoid() {
        double sum = BotFight.baseAvoid(bot.getJob().getId(), bot.getTotalDex(), bot.getTotalLuk()) + buff(BuffStat.AVOID);
        for (Item it : bot.getInventory(InventoryType.EQUIPPED)) {
            if (it instanceof Equip e) {
                sum += e.getAvoid();
            }
        }
        return sum;
    }

    /** Worn weapon / magic defense plus the WDEF / MDEF buff (Iron Body etc.). Power Guard, Magic Guard etc. are applied by TakeDamageHandler. */
    private int defense(boolean magic) {
        int sum = buff(magic ? BuffStat.MDEF : BuffStat.WDEF);
        for (Item it : bot.getInventory(InventoryType.EQUIPPED)) {
            if (it instanceof Equip e) {
                sum += magic ? e.getMdef() : e.getWdef();
            }
        }
        return sum;
    }

    private int buff(BuffStat stat) {
        Integer v = bot.getBuffedValue(stat);
        return v == null ? 0 : v;
    }

    /** The mobs he fights: the ones on his platform. */
    private static List<Monster> fought(MapleMap map, Point pos) {
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformAt(pos);
        List<Monster> out = new ArrayList<>();
        for (Monster m : map.getAllMonsters()) {
            if (here >= 0 && nav.platformAt(m.getPosition()) == here) {
                out.add(m);
            }
        }
        return out;
    }

    /** Drinks by BotPotion's lines (hardest nearby hit, next casts), the potion that fits the gap, through the real item-use handler. */
    private void drink(MapleMap map, Point pos, long now) {
        if (now < drinkAt) {
            return;
        }
        java.util.Set<Disease> ill = BotSupply.curable(bot);
        BotSupply.Cure cure = ill.isEmpty() ? null : BotSupply.cure(ill, BotSupply.cures(bot));
        if (cure != null) {
            useItem(cure.slot(), cure.itemId());
            drinkAt = now + BotPotion.cooldownMs(rng());
            return;
        }
        int maxHp = bot.getCurrentMaxHp();
        int maxMp = bot.getCurrentMaxMp();
        Integer guard = bot.getBuffedValue(BuffStat.MAGIC_GUARD);
        // without Magic Guard the hit only moves the HP line between the class floor and his max HP
        boolean hitMatters = guard != null || bot.getHp() >= BotPotion.hpLine(bot.getJob().getId(), maxHp, 0) && bot.getHp() < maxHp;
        int hit = !hitMatters ? 0 : BotPotion.strongestHit(fought(map, pos), defense(false), defense(true), BotHit.standardPdd(bot.getJob().getId(), bot.getLevel()), body());
        BotPotion.Taken g = guard == null ? new BotPotion.Taken(hit, 0) : BotPotion.guarded(hit, guard, bot.getMp());
        boolean needHp = bot.getHp() < BotPotion.hpLine(bot.getJob().getId(), maxHp, g.hp());
        boolean needMp = bot.getMp() < Math.min(maxMp, BotPotion.mpLine(castMp, maxMp) + g.mp());
        if (!needHp && !needMp) {
            return;
        }
        Inventory inv = bot.getInventory(InventoryType.USE);
        List<BotPotion.Cand> have = new ArrayList<>();
        short limit = inv.getSlotLimit();
        for (short s = 1; s <= limit; s++) {
            Item it = inv.getItem(s);
            StatEffect e = it == null ? null : BotShopData.effect(it.getItemId());
            if (e != null && (e.getHp() > 0 || e.getHpRate() > 0 || e.getMp() > 0 || e.getMpRate() > 0)) {
                have.add(BotPotion.cand(s, e, maxHp, maxMp));
            }
        }
        BotPotion.Cand c = BotPotion.pick(have, needHp, needMp, maxHp - bot.getHp(), maxMp - bot.getMp());
        if (c == null && now - outAt > 60_000) {
            outAt = now;
            BotEvents.emit(bot, BotEvents.Kind.OUT, needHp ? 0 : 1, 0, 0, 0);
        }
        if (c != null) {
            useItem(c.slot(), inv.getItem(c.slot()).getItemId());
            stats.hpPots += c.hp() > 0 ? 1 : 0;
            drunk += c.hp() > 0 ? 1 : 0;
            stats.mpPots += c.mp() > 0 ? 1 : 0;
            shopper.drank(c.hp(), c.mp());
            drinkAt = now + BotPotion.cooldownMs(rng());
        }
    }

    private void useItem(short slot, int itemId) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0);
        o.writeShort(slot);
        o.writeInt(itemId);
        USE_ITEM.handlePacket(in(o), bot.getClient());
    }

    /** Nearest mob on the platform to farm: sticks to one until it is empty, then the busiest reachable one. */
    private Monster target(MapleMap map, Point pos) {
        circuit.off();
        BotNav nav = BotNav.of(map);
        int here = nav.platformAt(pos);
        if (here < 0) {
            return null;
        }
        Map<Integer, BotNav.Edge> reach = nav.bfs(here);
        Map<Integer, List<Monster>> byPlatform = new HashMap<>();
        for (Monster m : map.getAllMonsters()) {
            int p = farmable(m) ? nav.platformAt(m.getPosition()) : -1;
            if (p == here || reach.containsKey(p)) {
                byPlatform.computeIfAbsent(p, k -> new ArrayList<>()).add(m);
            }
        }
        for (Character p : strangers(map, false)) { // keeps off the platform another player stands on
            byPlatform.remove(nav.platformAt(p.getPosition()));
        }
        if (farmSpot == null && leader() == null && !stay) {
            long now = BotClock.now();
            if (!byPlatform.isEmpty()) {
                noMobAt = 0;
            } else if (noMobAt == 0) {
                noMobAt = now;
            } else if (now - noMobAt >= NO_MOB_MS) {
                noMobAt = 0;
                solo.leave(now);
            }
        }
        if (farmSpot != null) { // a given spot is farmed where it is: nothing on its platform means he waits there, not that he wanders off
            return keep(nearest(style, byPlatform.getOrDefault(nav.platformAt(farmSpot), List.of()), pos, targetId));
        }
        if (bot.getParty() != null && !circuit.follow) { // in a party each member holds one platform
            int plat = partyPlatform(nav, map, pos, byPlatform, BotClock.now());
            return keep(nearest(style, byPlatform.getOrDefault(plat, List.of()), pos, targetId));
        }
        spotBack = null;
        if (leader() == null && !circuit.follow && !circuit.ordered()) {
            List<Bot> mates = mates(map);
            if (crowded(map, mates)) {
                Monster m = camp(nav, map, mates, pos, here, reach, byPlatform);
                if (spot != null) {
                    return m;
                }
            }
        }
        spot = null;
        int dest = circuit.follow ? -1 : circuit.dest(nav, map, here, byPlatform.keySet(), BotClock.now());
        Monster close = dest == here ? null : nearest(style, byPlatform.getOrDefault(here, List.of()), pos, targetId);
        if (close != null && Math.abs(close.getPosition().x - pos.x) <= CLOSE_PX) { // a mob next to him on his way out is fought, not walked through
            return keep(close);
        }
        if (dest >= 0) {
            return keep(nearest(style, byPlatform.getOrDefault(dest, List.of()), pos, targetId));
        }
        if (byPlatform.containsKey(here)) { // what is on his own platform first, then the busiest
            farmPlatform = here;
        } else if (!byPlatform.containsKey(farmPlatform)) {
            farmPlatform = -1;
            for (int p : byPlatform.keySet()) {
                if (farmPlatform < 0 || byPlatform.get(p).size() > byPlatform.get(farmPlatform).size()) {
                    farmPlatform = p;
                }
            }
        }
        return keep(nearest(style, byPlatform.getOrDefault(farmPlatform, List.of()), pos, targetId));
    }

    /** The bots on this map instance. */
    private List<Bot> mates(MapleMap map) {
        List<Bot> group = GROUP.get();
        return (group != null ? group : bots()).stream().filter(o -> o.bot != null && o.bot.getMap() == map).toList();
    }

    /** Crowd on the map: he camps one stretch of his own instead of roaming. */
    private boolean crowded(MapleMap map, List<Bot> mates) {
        return BotClock.now() >= noSpotUntil && BotFarm.crowded(mates.size(), BotZones.capOf(map.getId()));
    }

    /** He camps a stretch nobody else holds and kills what spawns and walks in; with nothing in reach he goes back to it. No free stretch: he tries the map on another channel, then another map, and roams until then. */
    private Monster camp(BotNav nav, MapleMap map, List<Bot> mates, Point pos, int here, Map<Integer, BotNav.Edge> reach, Map<Integer, List<Monster>> byPlatform) {
        if (spotOn != map || spot == null || spot.plat() != here && !reach.containsKey(spot.plat())) {
            List<BotFarm.Spot> taken = new ArrayList<>();
            for (Bot o : mates) {
                if (o != this && o.spotOn == map && o.spot != null) {
                    taken.add(o.spot);
                }
            }
            spotOn = map;
            spot = BotFarm.free(nav, map, here, reach, taken, mates.size());
            if (spot == null) {
                noSpotUntil = BotClock.now() + NO_SPOT_MS;
                solo.crowded(BotClock.now());
                return null;
            }
        }
        int plat = spot.plat();
        Monster mob = nearest(style, byPlatform.getOrDefault(plat, List.of()).stream()
                .filter(m -> m.getPosition().x >= spot.x1() - BODY_PX * 10 && m.getPosition().x <= spot.x2() + BODY_PX * 10).toList(), pos, targetId);
        if (mob == null && here != plat) { // what is under his feet on the way
            mob = nearest(style, byPlatform.getOrDefault(here, List.of()), pos, targetId);
        }
        if (mob == null && (here != plat || pos.x < spot.x1() || pos.x > spot.x2())) {
            Point to = nav.groundNear((spot.x1() + spot.x2()) / 2, nav.plats.get(plat).y(), 80);
            spotBack = to != null ? to : nav.plats.get(plat).centre();
        }
        return keep(mob);
    }

    /** The nearest mob platform no other party member holds or stands on (shared when all are taken); now and then another free one when the map has room. */
    private int partyPlatform(BotNav nav, MapleMap map, Point pos, Map<Integer, List<Monster>> byPlatform, long now) {
        java.util.Set<Integer> held = new java.util.HashSet<>();
        int others = 0;
        for (PartyCharacter pc : bot.getParty().getMembers()) {
            Character c = pc.getPlayer();
            if (c != null && c != bot && c.getMap() == map) {
                others++;
                Bot b = BOTS.get(c.getId());
                held.add(b != null && b.partyPlat >= 0 ? b.partyPlat : nav.platformAt(c.getPosition()));
            }
        }
        List<Integer> free = new ArrayList<>(byPlatform.keySet());
        free.removeAll(held);
        Comparator<Integer> near = Comparator.comparingInt(p -> Math.abs(nav.plats.get(p).cx() - pos.x) + Math.abs(nav.plats.get(p).y() - pos.y));
        free.sort(near);
        if (byPlatform.containsKey(partyPlat)) {
            if (now >= rotateAt && byPlatform.size() > others + 1 && !free.isEmpty()) {
                rotateAt = now + ROTATE_MS;
                if (rng().nextDouble() < ROTATE_CHANCE) {
                    partyPlat = free.get(0);
                }
            }
            return partyPlat;
        }
        List<Integer> all = new ArrayList<>(byPlatform.keySet());
        all.sort(near);
        partyPlat = free.isEmpty() ? all.isEmpty() ? -1 : all.get(0) : free.get(0);
        rotateAt = now + ROTATE_MS;
        return partyPlat;
    }

    private Monster keep(Monster m) {
        targetId = m == null ? 0 : m.getObjectId();
        return m;
    }

    /** The nearest mob by walk (all of `ms` share a platform), but the current one (`keep` = its object id) stays while it is within KEEP_NEAR_PX or KEEP_TARGET_PX of the nearest: one that walked off is dropped for the nearer. */
    static Monster nearest(BotStyle st, List<Monster> ms, Point pos, int keep) {
        Monster best = null;
        Monster current = null;
        for (Monster m : ms) {
            if (best == null || Math.abs(m.getPosition().x - pos.x) < Math.abs(best.getPosition().x - pos.x)) {
                best = m;
            }
            if (m.getObjectId() == keep) {
                current = m;
            }
        }
        return current != null && Math.abs(current.getPosition().x - pos.x) <= Math.max(st.keepNearPx(), Math.abs(best.getPosition().x - pos.x) + st.keepTargetPx()) ? current : best;
    }

    /** The mob is on another platform: nothing left to fight here, so his loot comes first. */
    private static boolean awayFrom(MapleMap map, Point pos, Monster mob) {
        return BotNav.of(map).platformAt(mob.getPosition()) != BotNav.of(map).platformAt(pos);
    }

    /** A farm spot on another platform that he can reach: he goes there before fighting anything. */
    static boolean awayFromSpot(BotNav nav, Point pos, Point spot) {
        int here = nav == null || spot == null ? -1 : nav.platformAt(pos);
        int dest = here < 0 ? -1 : nav.platformAt(spot);
        return dest >= 0 && dest != here && nav.bfs(here).containsKey(dest);
    }

    /** Another player's drop that is free for all and whose owner is not within a screen of it: left behind, a real player takes it. */
    private static boolean abandoned(MapleMap map, MapItem it) {
        Character owner = map.getCharacterById(it.getOwnerId());
        return it.isFFADrop() && (owner == null || owner.getPosition().distance(it.getPosition()) > SCREEN_W);
    }

    /** Equips, scrolls and throwing stars. */
    static boolean prized(MapItem it) {
        int t = it.getItemId() / 10_000;
        return it.getMeso() == 0 && (t / 100 == 1 || t == 204 || t == 207);
    }

    private MapItem nearestLoot(MapleMap map, Point pos, boolean hop) {
        MapItem best = null;
        int bestCost = Integer.MAX_VALUE;
        int here = BotNav.of(map).platformAt(pos);
        for (MapObject o : map.getMapObjectsInRange(pos, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.canBePickedBy(bot) && it.age() >= PICK_MS / 2
                    && (it.getOwnerId() <= 0 || it.getOwnerId() == bot.getId() || bot.isPartyMember(it.getOwnerId()) || abandoned(map, it))
                    && ignored.getOrDefault(it.getObjectId(), 0L) <= BotClock.now()
                    && (it.getMeso() > 0 || InventoryManipulator.checkSpace(bot.getClient(), it.getItemId(), it.getItem().getQuantity(), ""))) {
                int dx = Math.abs(it.getPosition().x - pos.x), dy = Math.abs(it.getPosition().y - pos.y);
                boolean same = BotNav.of(map).platformAt(it.getPosition()) == here;
                boolean prize = prized(it);
                int cost = (same ? dx : dx + dy + 150) - (prize ? 100_000 : 0); // a drop on the next ledge is worth a hop, not a trek
                if ((same || (prize ? dx <= SCREEN_W / 2 && dy <= SCREEN_H / 2 && BotNav.of(map).bfs(here).containsKey(BotNav.of(map).platformAt(it.getPosition())) : (hop || it.age() >= LOOT_LATE_MS) && dx + dy <= LOOT_HOP_PX)) && cost < bestCost) { // the next ledge once nothing is left to fight on this one
                    best = it;
                    bestCost = cost;
                }
            }
        }
        return best;
    }

    /** Holds the keys of the hop in progress while he is in the air or on a rope; true when that took this tick. */
    boolean inMotion() {
        if (body == null || !body.busy()) {
            airSwing = false;
            passKeys = 0;
            if (aloft) { // landed: the hop is over, its air steering must not turn him again after a knockback or the next jump
                aloft = false;
                route.plan = null;
            }
            return false;
        }
        aloft = true;
        if (airSwing && !body.phys.climbing() && body.phys.vspeedPxPerSec() > -200) {
            BotAttack.Swing sw = swing(bot.getMap(), bot.getPosition(), !body.phys.facingRight());
            if (sw != null) {
                attack(sw);
                airSwing = false;
            }
        }
        keys |= route.busy(BotNav.of(bot.getMap()), body) | passKeys;
        return true;
    }

    /** The KPQ puzzle's walk or climb toward `spot` (null: down off the rope he hangs on); false when there is no way. */
    boolean reachSpot(MapleMap map, Point pos, Point spot, boolean rope) {
        BotNav nav = BotNav.of(map);
        if (nav == null || body == null) {
            return false;
        }
        int k = BotKpqPuzzle.step(nav, body, route, pos, spot, rope);
        keys |= Math.max(0, k);
        return k >= 0;
    }

    /** Holds a direction key toward `to`; false when already within `stop` px (or no body). */
    private boolean walk(MapleMap map, Point pos, Point to, int stop) {
        int dx = to.x - pos.x;
        if (body == null || Math.abs(dx) <= stop) {
            return false;
        }
        if (BotSkillMove.tryTeleport(bot, body, BotNav.of(map), to, castMp) || BotSkillMove.tryFlashJump(bot, body, to, castMp)) {
            return true;
        }
        keys |= dx < 0 ? BotPhysics.LEFT : BotPhysics.RIGHT;
        return true;
    }

    /** Keys toward `to`, across platforms when needed; false when within `stop` px or no way there. */
    boolean go(MapleMap map, Point pos, Point to, int stop) {
        noWay = false;
        BotNav nav = BotNav.of(map);
        if (nav == null || body == null) {
            return false;
        }
        int from = nav.platformOf(body.phys, pos);
        int dest = nav.platformAt(to);
        if (from < 0 || dest < 0) {
            return false;
        }
        if (from == dest) {
            route.plan = null;
            return walk(map, pos, to, stop);
        }
        int k = route.toward(nav, body, from, dest, pos.x);
        if (k < 0) {
            noWay = true;
            note("route", "no route from platform " + from + " to " + dest);
            if (navFail != from * 100_000L + dest) {
                navFail = from * 100_000L + dest;
                BotEvents.emit(bot, BotEvents.Kind.NAV_FAIL, from, dest, 0, 0);
            }
            return false;
        }
        if (route.plan.kind() == BotNav.Kind.PORTAL && body.phys.onGround() && Math.abs(pos.x - route.plan.x()) <= BotBody.ARRIVE) {
            map.getPortals().stream().filter(p -> p.getTargetMapId() == map.getId()).min(java.util.Comparator.comparingDouble(p -> p.getPosition().distance(pos)))
                    .ifPresent(p -> BotTravel.changeMap(bot, p.getName()));
            return true;
        }
        keys |= k;
        return true;
    }

    void jump() {
        keys |= BotPhysics.JUMP;
        route.plan = null;
    }

    /** Stands still, turning toward `toward` with a direction key when he faces the other way. */
    private void idle(MapleMap map, Point pos, Point toward) {
        if (body != null && body.phys.onGround() && toward.x != pos.x && body.phys.facingRight() == toward.x < pos.x) {
            keys |= toward.x < pos.x ? BotPhysics.LEFT : BotPhysics.RIGHT;
        }
    }

    private static InPacket in(byte[] b) {
        return new ByteBufInPacket(Unpooled.wrappedBuffer(b));
    }

    static InPacket in(OutPacket o) {
        return in(o.getBytes());
    }
}
