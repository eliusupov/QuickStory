package server.bot.life;

import client.Character;
import constants.game.ExpTable;
import constants.game.GameConstants;
import constants.id.MapId;
import net.server.Server;
import net.server.world.Party;
import net.server.world.World;
import net.server.world.PartyCharacter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.JobFamily;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotRoster;
import server.bot.brain.BotBrain;
import server.bot.brain.BotData;
import server.bot.brain.BotReact;
import server.bot.brain.BotRelation;
import server.bot.brain.BotSocial;
import server.bot.brain.BotVoice;
import server.bot.fight.BotAttack;
import server.bot.party.BotKpq;
import server.bot.shop.BotDeal;
import server.bot.shop.BotMerchant;
import server.bot.shop.BotPlan;
import server.bot.shop.BotShop;
import server.bot.shop.BotSupply;
import server.bot.shop.BotTrade;
import server.TimerManager;
import server.maps.MapleMap;
import tools.DatabaseConnection;
import tools.PacketCreator;

import java.awt.Point;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.regex.Pattern;

/**
 * The living world: who of the residents is online (daily budget, sessions, favourites of the real players, newcomers) and what each
 * online one does (BotLife decides; training is BotSolo's, town life is run here).
 */
public final class BotWorld {
    /** A completed trade with a real player: it counts toward his being a favourite. */
    public static void traded(int botId, int playerId) {
        Res r = RES.get(botId);
        if (r != null) {
            r.pace.trades++;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(BotWorld.class);

    // Behaviour constants, not game formulas:
    static final long TICK_MS = 1000, MINUTE_MS = 60_000, SAVE_MS = 10 * MINUTE_MS;
    private static final int SCREEN_W = 800, SCREEN_H = 600; // one v84 screen: who a bot may talk to
    private static final int LOGINS_PER_MINUTE = 2500; // owner: residents come online 2500 at a time
    static final int FM_CHANNEL = 1; // owner: the Free Market crowd and its shops live on channel 1, as on a real server
    private static final Pattern RESIDENT = Pattern.compile("bot\\d+");
    private static final int FILL_PER_MINUTE = BotCreate.ONLINE_MAX / 250, FILL_TO = BotCreate.ONLINE_MAX * 43 / 50; // below this many living bots newcomers come at once, the rest trickle in
    private static final int LOGOUTS_PER_MINUTE = 40, PENDING_ALTS_MAX = 3, ALT_LEVEL = 30;
    private static final long KEEP_MAX_MS = 6 * 60 * MINUTE_MS, BREAK_MIN_MIN = 30, BREAK_MAX_MIN = 60;
    private static final long LEASH_QUIET_MS = 5 * MINUTE_MS, NO_CREATE_MS = 10 * MINUTE_MS, FAIL_HOLD_MS = 10 * MINUTE_MS, ALT_WAIT_MS = 30 * MINUTE_MS;
    private static final double FIRST_MIN = 0.3, FIRST_MAX = 1.5; // the first session after a start, so the boot crowd does not leave together

    static final Map<Integer, Res> RES = new ConcurrentHashMap<>();
    private static final BotSocial SOCIAL = new BotSocial();
    private static volatile ScheduledFuture<?> task;
    private static long minuteAt;
    private static Set<Integer> playerIds = new HashSet<>();

    static final class Res {
        final int charId, accId;
        final String name;
        final BotLife.Type type;
        int job;
        BotLife.Pace pace;
        volatile boolean on;
        long savedAt;
        long onSince, sessionEnd, holdUntil, leashedAt;
        boolean first = true, summoned, guard, back;
        int breakFor; // minutes: he said brb and leaves at the next rotation
        LocalDate born; // his account's first day
        final Set<Integer> keepers = ConcurrentHashMap.newKeySet();
        final Set<Integer> partied = new HashSet<>();
        int lastLevel, lastExp;
        Set<Integer> seen = new HashSet<>();
        final Map<Integer, long[]> metAt = new HashMap<>(); // player -> first seen ms, map, kills then
        // the tick thread's
        BotLife.Activity act;
        long actEnd;
        boolean decided; // his first activity since he logged in was chosen
        boolean ran, shopFailed;
        BotLife.Activity visited; // the shop or sell visit that just ended
        int townMap = -1;
        BotTown town;
        BotStall stall;
        volatile boolean called; // a party quest lobby is short of him: his next activity is that lobby
        boolean rerouted;
        boolean stallDue; // he claims a place when he reaches the Free Market
        List<BotTown.Spot> favs = List.of();
        Point walkTo;
        final BotSpam.Place place = new BotSpam.Place();
        long townAt;
        long fmAt; // next check that he stands in the Free Market map he belongs in
        int wantRoom; // a Free Market room whose player's shop sells something he wants (BotBrowse.wantedRoom)
        long wantAt, wantOpen; // his next look for one, and the last opening he heard of (BotBrowse.openedAt)
        int townNow = -1, fmRoll = -1; // the map r.town was made for; the map he last rolled the Free Market for
        int errandMap = -1, errandHome = -1; // a trip out of town (a shop, the Free Market, one of its rooms) and back
        long errandEnd;
        BotHangout.Seat seat; // his place in a town hangout, while he has one
        BotHangout.Talk talk;
        long seatStart, seatEnd;
        int hangRoll = -1; // the map he last rolled a hangout for
        BotKpq.Lobby lobby; // his party quest lobby visit (Kerning, Henesys), while he has one
        BotBrowse trip; // his Free Market shopping trip, while on one
        volatile BotVisit visit; // an agreed price at a player's shop: he goes there and buys, ahead of any activity
        long tripAt; // when his last one started
        final Map<Integer, Long> looked = new HashMap<>(); // stall owner -> when he last looked at that stall

        Res(int charId, int accId, String name, int job) {
            this.charId = charId;
            this.accId = accId;
            this.name = name;
            this.job = job;
            this.type = BotLife.type(charId);
            this.pace = BotLife.Pace.load(BotData.life(charId));
        }
    }

    private BotWorld() {}

    static synchronized void start() {
        if (task != null) {
            return;
        }
        try {
            load();
        } catch (SQLException e) {
            log.error("bots: residents not loaded", e);
            return;
        }
        minuteAt = BotClock.now() - MINUTE_MS;
        boot(BotClock.now(), LocalDate.now(), madeToday());
        BotEvents.start();
        server.bot.shop.BotMarket.impl.set(new server.bot.shop.BotEcon());
        server.bot.shop.BotTradeParse.warm();
        task = TimerManager.getInstance().register(BotWorld::run, TICK_MS);
    }

    private static void load() throws SQLException {
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT a.id AS acc, a.name AS acname, c.id AS cid, c.name AS cname, c.job AS job, c.level AS lvl, c.createdate AS born "
                     + "FROM accounts a JOIN characters c ON c.accountid = a.id WHERE a.name LIKE 'bot%'");
             ResultSet rs = ps.executeQuery()) {
            List<int[]> rows = new ArrayList<>();
            Map<Integer, LocalDate> born = new HashMap<>();
            while (rs.next()) {
                int cid = rs.getInt("cid");
                java.sql.Timestamp at = rs.getTimestamp("born");
                if (at != null) {
                    born.merge(rs.getInt("acc"), at.toLocalDateTime().toLocalDate(), (x, y) -> x.isBefore(y) ? x : y);
                }
                if (RESIDENT.matcher(rs.getString("acname")).matches()) {
                    rows.add(new int[]{rs.getInt("acc"), cid, rs.getInt("lvl"), rs.getInt("job")});
                }
                if (RESIDENT.matcher(rs.getString("acname")).matches() && !RES.containsKey(cid)) {
                    Res r = new Res(cid, rs.getInt("acc"), rs.getString("cname"), rs.getInt("job"));
                    r.lastLevel = rs.getInt("lvl");
                    RES.put(cid, r);
                }
            }
            BotLife.pickNolifers(rows);
            for (Res r : RES.values()) {
                r.born = born.get(r.accId);
            }
        }
    }

    /** Quit or days away: he does not log in (a real player's favourite, or one he called, still does). */
    static boolean absent(Res r, LocalDate today) {
        return !r.summoned && !isProtected(r) && BotLife.absent(r.accId, r.born, today);
    }

    private static void run() {
        try {
            long now = BotClock.now();
            List<Character> players = players();
            BotNotice.players = players;
            Map<Integer, Bot> bots = new HashMap<>();
            for (Bot b : BotRoster.bots()) {
                Character c = b.bot;
                if (c != null) {
                    bots.put(c.getId(), b);
                }
            }
            for (Res r : RES.values()) {
                if (r.on && !bots.containsKey(r.charId)) {
                    r.on = false; // the bot stopped by himself
                    BotHangout.leave(r.charId);
                    save(r);
                }
            }
            favourites(players, now);
            LocalDate today = LocalDate.now();
            lobbies(bots, today, now, Bot.rng());
            if (now - minuteAt >= MINUTE_MS) {
                minuteAt = now;
                minute(now, today, players, bots);
            }
            for (Res r : RES.values()) {
                Bot b = r.on ? bots.get(r.charId) : null;
                if (b != null) {
                    server.bot.shop.BotTradeChat.scan(b, b.bot, now);
                }
            }
        } catch (Throwable e) {
            log.error("bots: world tick failed", e);
        }
    }

    static final int SUPPLY = 10 * BotKpq.EACH; // behaviour: a lobby takes its bots from this many of each branch online at its levels
    static volatile int scarce; // the job branch (BotKpq.branch) new bots are made of while a party quest's levels run short of it, 0 = none

    /**
     * Owner: a service that never lapses, 3 full parties with every job in every party quest's lobby. Whoever is missing is called from what he does; with
     * nobody online to call, one logs in. A full lobby costs a count of its bots a second; the whole roster is only walked while one is short.
     */
    static void lobbies(Map<Integer, Bot> bots, LocalDate today, long now, Random rng) {
        List<Res> all = null;
        Set<Integer> busy = null;
        for (BotKpq.Pq pq : BotKpq.lobbies()) {
            int[] n = BotKpq.waiting(pq, false, 0);
            if (!shortOf(n)) {
                continue;
            }
            if (all == null) {
                all = new ArrayList<>(RES.values());
                Collections.shuffle(all, rng);
                busy = new HashSet<>();
                for (Res r : all) {
                    if (r.on || r.summoned) {
                        busy.add(r.accId);
                    }
                    if (r.on ? r.called : r.summoned && now >= r.holdUntil) { // on his way in already
                        count(n, pq, r);
                    }
                }
            }
            for (Res r : all) {
                Bot b = r.on ? bots.get(r.charId) : null;
                if (b != null && wants(n, pq, r) && callable(b, r) && BotKpq.fits(b.bot, pq)) {
                    r.called = true;
                    count(n, pq, r);
                }
            }
            for (Res r : all) {
                if (!r.on && wants(n, pq, r) && now >= r.holdUntil && BotAttack.playable(r.job) && !absent(r, today) && busy.add(r.accId)) {
                    r.summoned = true;
                    count(n, pq, r);
                }
            }
        }
    }

    private static boolean shortOf(int[] n) {
        for (int br = 1; br <= 5; br++) {
            if (BotKpq.needs(n, br)) {
                return true;
            }
        }
        return false;
    }

    private static boolean wants(int[] n, BotKpq.Pq pq, Res r) {
        return r.lastLevel >= pq.minLevel() && r.lastLevel <= pq.maxLevel() && !r.called && !r.summoned && BotKpq.needs(n, BotKpq.branch(r.job));
    }

    private static void count(int[] n, BotKpq.Pq pq, Res r) {
        if (r.lastLevel >= pq.minLevel() && r.lastLevel <= pq.maxLevel()) {
            n[BotKpq.branch(r.job)]++;
            n[n.length - 1]++;
        }
    }

    /** He trains or idles, with nobody and nothing that needs him. */
    private static boolean callable(Bot b, Res r) {
        Character c = b.bot;
        return (r.act == BotLife.Activity.TRAIN || r.act == BotLife.Activity.TOWN || r.act == BotLife.Activity.AFK) && !LIVE.busy(r) && !leashed(b) && c.getParty() == null
                && r.visit == null && r.trip == null && r.breakFor == 0 && !b.shopper.running() && !BotSupply.sellDue(c);
    }

    /** The branch with the fewest bots online at some party quest's levels, when they are too few to keep its lobby. */
    static int scarce(Collection<Res> all) {
        int least = SUPPLY, branch = 0;
        for (BotKpq.Pq pq : BotKpq.lobbies()) {
            int[] n = new int[7];
            for (Res r : all) {
                if (r.on) {
                    count(n, pq, r);
                }
            }
            for (int br = 1; br <= 5; br++) {
                if (n[br] < least) {
                    least = n[br];
                    branch = br;
                }
            }
        }
        return branch;
    }

    private static List<Character> players() {
        List<Character> out = new ArrayList<>();
        if (task == null) { // no director (headless sim): no server to ask
            return out;
        }
        World w = Server.getInstance().getWorld(BotCreate.WORLD);
        for (Character c : w == null ? List.<Character>of() : w.getPlayerStorage().getAllCharacters()) {
            if (!(c.getClient() instanceof BotClient) && c.isLoggedin()) {
                out.add(c);
            }
        }
        return out;
    }

    /** The channel ids of the world; none in a headless sim. */
    static List<Integer> channels() {
        World w = task == null ? null : Server.getInstance().getWorld(BotCreate.WORLD);
        return w == null ? List.of() : w.getChannels().stream().map(ch -> ch.getId()).toList();
    }

    /** Where a bot logs in, like a player picking the quieter channel. */
    static int lessCrowded() {
        Map<Integer, Integer> crowd = new HashMap<>();
        Server.getInstance().getWorld(BotCreate.WORLD).getChannels().stream().filter(ch -> ch.getPlayerStorage() != null) // a channel shutting down
                .forEach(ch -> crowd.put(ch.getId(), ch.getPlayerStorage().getAllCharacters().size()));
        return quietest(crowd);
    }

    /** The channel with the fewest players, whatever the number of channels. */
    static int quietest(Map<Integer, Integer> crowd) {
        return crowd.entrySet().stream().min(Map.Entry.<Integer, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey())).orElseThrow().getKey();
    }

    private static void favourites(List<Character> players, long now) {
        Set<Integer> ids = new HashSet<>();
        for (Character p : players) {
            ids.add(p.getId());
            if (playerIds.contains(p.getId())) {
                continue;
            }
            Set<Integer> buddies = new HashSet<>();
            for (int id : p.getBuddylist().getBuddyIds()) {
                buddies.add(id);
            }
            for (Res r : RES.values()) {
                if (!BotLife.favourite(buddies.contains(r.charId), r.pace.parties.getOrDefault(p.getId(), 0), r.pace.trades)) {
                    continue;
                }
                r.guard = true;
                if (BotLife.favouriteOnline(Bot.rng())) {
                    r.keepers.add(p.getId());
                    if (!r.on && BotAttack.playable(r.job) && now >= r.holdUntil) {
                        Res other = onlineOf(r.accId);
                        if (other == null) {
                            enter(LIVE, r, now, Bot.rng());
                        } else {
                            r.summoned = true; // the account's other character leaves at his next safe minute
                            other.sessionEnd = now;
                        }
                    }
                }
            }
        }
        playerIds = ids;
        for (Res r : RES.values()) {
            r.keepers.retainAll(ids);
        }
    }

    private static void minute(long now, LocalDate today, List<Character> players, Map<Integer, Bot> bots) {
        BotDeal.sweep(now);
        int[] online = new int[JobFamily.Family.values().length], roster = new int[online.length];
        for (Res r : RES.values()) {
            roster[JobFamily.of(r.job).ordinal()]++;
            Bot b = bots.get(r.charId);
            if (!r.on || b == null) {
                continue;
            }
            Character c = b.bot;
            if (c == null) {
                continue;
            }
            online[JobFamily.of(c.getJob().getId()).ordinal()]++;
            r.pace.gained(c.getLevel(), gained(r.lastLevel, r.lastExp, c.getLevel(), c.getExp()));
            r.lastLevel = c.getLevel();
            r.lastExp = c.getExp();
            r.job = c.getJob().getId();
            Party party = c.getParty();
            if (party != null) {
                for (PartyCharacter pc : party.getMembers()) {
                    Character m = pc.getPlayer();
                    if (m != null && !(m.getClient() instanceof BotClient) && r.partied.add(m.getId())) {
                        r.pace.parties.merge(m.getId(), 1, Integer::sum);
                    }
                }
            }
            if (!leashed(b)) {
                social(b, c, r, players, now);
            }
        }
        log.info("{}", census(online, roster));
        scarce = now - startedAt < NO_CREATE_MS ? 0 : scarce(RES.values());
        rotate(LIVE, now, today, Bot.rng());
        server.bot.party.BotKpqLead.minute(now, Bot.rng());
        server.bot.party.BotHpqLead.minute(now, Bot.rng());
        server.bot.party.BotLpqLead.RUN.minute(now, Bot.rng());
        server.bot.party.BotOpq.RUN.minute(now, Bot.rng());
    }

    /** "bots online/roster: explorer 3800/16000 cygnus ..." from the counts the minute pass already walks. */
    static String census(int[] online, int[] roster) {
        StringBuilder b = new StringBuilder("bots online/roster:");
        for (JobFamily.Family f : JobFamily.Family.values()) {
            b.append(' ').append(f.name().toLowerCase()).append(' ').append(online[f.ordinal()]).append('/').append(roster[f.ordinal()]);
        }
        return b.toString();
    }

    // ---- rotation ----

    /** What rotation does to the live world; a headless sim swaps it. */
    interface Port {
        boolean login(Res r, long now);

        boolean leashed(Res r);

        /** Not safe to log out: a deal, a stall, the KPQ lobby, an event, dead, or travelling. */
        boolean busy(Res r);

        /** Logs him out; with `alt` the account opens an alt first. Returns the alt's character id or 0. */
        int logout(Res r, boolean alt);

        int newcomer(boolean fill);

        void save(Res r);

        /** A line in his map; only when a real player is there to read it. */
        default void say(Res r, String line) {
        }
    }

    private static final Port LIVE = new Port() {
        @Override
        public boolean login(Res r, long now) {
            return BotWorld.login(r, now);
        }

        @Override
        public boolean leashed(Res r) {
            Bot b = BotRoster.BOTS.get(r.charId);
            return b == null || BotWorld.leashed(b);
        }

        @Override
        public boolean busy(Res r) {
            Bot b = BotRoster.BOTS.get(r.charId);
            Character c = b == null ? null : b.bot;
            return c == null || !BotDeal.free(c) || r.stall != null || r.lobby != null || c.getEventInstance() != null || !c.isAlive() || b.travel.active();
        }

        @Override
        public int logout(Res r, boolean alt) {
            Bot b = BotRoster.BOTS.get(r.charId);
            Character c = b == null ? null : b.bot;
            int made = 0;
            if (alt && c != null) {
                Character a = BotCreate.alt(r.accId, c);
                if (a != null) {
                    c.saveCharToDB(); // the gift left his purse
                    made = a.getId();
                    reload();
                }
            }
            BotHangout.leave(r.charId);
            BotRoster.despawn(r.charId);
            return made;
        }

        @Override
        public int newcomer(boolean fill) {
            try {
                int[] made = BotCreate.newcomer(fill);
                if (made == null) {
                    return 0;
                }
                load();
                return made[0];
            } catch (SQLException | RuntimeException e) {
                log.error("bots: newcomer not created", e);
                return 0;
            }
        }

        @Override
        public void save(Res r) {
            BotWorld.save(r);
        }

        @Override
        public void say(Res r, String line) {
            Bot b = BotRoster.BOTS.get(r.charId);
            Character c = b == null ? null : b.bot;
            if (c != null && c.getMap() != null && c.getMap().getAllPlayers().stream().anyMatch(m -> !(m.getClient() instanceof BotClient))) {
                BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, line);
                BotVoice.map(c, line);
            }
        }
    };

    private static long startedAt;
    private static LocalDate madeDay = LocalDate.MIN;
    private static int madeToday, pendingAlts;
    private static long pendingSince;

    /** A server start: first sessions are scaled, nothing is created for a while, and the day's creations so far are known. */
    static void boot(long now, LocalDate day, int made) {
        startedAt = now;
        madeDay = day;
        madeToday = made;
        pendingAlts = 0;
        for (Res r : RES.values()) {
            r.first = true;
        }
    }

    /** Today's growth only: alts and accounts past the RESIDENTS, not the first fill of an empty world. */
    private static int madeToday() {
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT COUNT(*) FROM characters c JOIN accounts a ON a.id = c.accountid WHERE a.name LIKE 'bot%' AND c.createdate >= ? "
                     + "AND (c.id <> (SELECT MIN(f.id) FROM characters f WHERE f.accountid = a.id) OR CAST(SUBSTRING(a.name, 4) AS UNSIGNED) > ?)")) {
            ps.setTimestamp(1, java.sql.Timestamp.valueOf(LocalDate.now().atStartOfDay()));
            ps.setInt(2, BotCreate.RESIDENTS);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            log.warn("bots: today's creations not counted", e);
            return 0;
        }
    }

    private static void reload() {
        try {
            load();
        } catch (SQLException e) {
            log.error("bots: residents not reloaded", e);
        }
    }

    private static Res onlineOf(int accId) {
        for (Res r : RES.values()) {
            if (r.on && r.accId == accId) {
                return r;
            }
        }
        return null;
    }

    private static int played(Res r, LocalDate today) {
        return today.equals(r.pace.day) ? r.pace.playedToday : 0;
    }

    private static boolean isProtected(Res r) {
        return r.guard || BotLife.favourite(false, r.pace.parties.values().stream().max(Integer::compare).orElse(0), r.pace.trades);
    }

    /** One minute of rotation: playtime accrues, the due and safe leave, then the fill brings the online count back to ONLINE_MAX. */
    static void rotate(Port p, long now, LocalDate today, Random rng) {
        if (!today.equals(madeDay)) {
            madeDay = today;
            madeToday = 0;
        }
        List<Res> on = new ArrayList<>();
        for (Res r : RES.values()) {
            if (r.on) {
                r.pace.online(1.0 / 60, today);
                r.pace.offAt = now;
                if (now - r.savedAt >= SAVE_MS) {
                    p.save(r);
                }
                on.add(r);
            }
        }
        Map<Integer, Integer> played = new HashMap<>(), budget = new HashMap<>(), main = new HashMap<>(), lowest = new HashMap<>();
        Set<Integer> busy = new HashSet<>();
        for (Res r : RES.values()) {
            played.merge(r.accId, played(r, today), Integer::sum);
            budget.computeIfAbsent(r.accId, a -> BotLife.budgetMin(a, today));
            main.merge(r.accId, r.charId, Math::min);
            lowest.merge(r.accId, r.lastLevel, Math::min);
            if (r.on) {
                busy.add(r.accId);
            }
        }
        Map<Integer, Set<Integer>> spare = new HashMap<>(); // job -> accounts that could send an under-budget character to replace an over-budget one
        for (Res r : RES.values()) {
            if (!r.on && !busy.contains(r.accId) && now >= r.holdUntil && BotAttack.playable(r.job) && played.get(r.accId) < budget.get(r.accId) && !absent(r, today)) {
                spare.computeIfAbsent(r.job, j -> new HashSet<>()).add(r.accId);
            }
        }
        Map<Integer, Integer> underFree = new HashMap<>();
        spare.forEach((job, accs) -> underFree.put(job, accs.size()));
        List<Res> due = new ArrayList<>();
        for (Res r : on) {
            if (p.leashed(r)) {
                r.leashedAt = now;
                continue;
            }
            boolean kept = !r.keepers.isEmpty() && now - r.onSince < KEEP_MAX_MS;
            boolean over = played.get(r.accId) >= budget.get(r.accId);
            if (!kept && now - r.leashedAt >= LEASH_QUIET_MS && (over || now >= r.sessionEnd)) {
                due.add(r);
            }
        }
        due.sort(Comparator.comparingInt((Res r) -> budget.get(r.accId) - played.get(r.accId)));
        int out = 0;
        for (Res r : due) {
            boolean over = played.get(r.accId) >= budget.get(r.accId) && now < r.sessionEnd;
            if (out >= LOGOUTS_PER_MINUTE) {
                break;
            }
            if (over && underFree.getOrDefault(r.job, 0) <= 0 || p.busy(r)) { // over budget alone leaves only while an under-budget one can take his place
                continue;
            }
            if (over) {
                underFree.merge(r.job, -1, Integer::sum);
            }
            boolean alt = pendingAlts > 0 && BotCreate.quotaLeft(madeToday) > 0 && r.charId == main.get(r.accId) && lowest.get(r.accId) >= ALT_LEVEL
                    && (BotLife.habit(r.accId).ordinal() >= BotLife.Habit.HARDCORE.ordinal() || now - pendingSince >= ALT_WAIT_MS); // owner: a no-lifer opens a new character too
            r.pace.offAt = now;
            int made = p.logout(r, alt);
            r.on = false;
            p.save(r);
            if (!r.keepers.isEmpty()) {
                r.holdUntil = now + (BREAK_MIN_MIN + rng.nextInt((int) (BREAK_MAX_MIN - BREAK_MIN_MIN) + 1)) * MINUTE_MS;
            }
            if (made != 0) {
                madeToday++;
                pendingAlts--;
                Res a = RES.get(made);
                if (a != null) {
                    a.holdUntil = now + MINUTE_MS; // he logs on a minute after the main leaves
                }
            }
            out++;
        }
        breaks(p, on, now, rng);
        fill(p, now, today, rng, played, budget);
    }

    /** Those who said brb last minute leave now; a few more say it. Only the free, unkept and unleashed take one. */
    private static void breaks(Port p, List<Res> on, long now, Random rng) {
        for (Res r : on) {
            boolean free = r.on && r.keepers.isEmpty() && now - r.leashedAt >= LEASH_QUIET_MS && !p.leashed(r);
            if (r.breakFor > 0) {
                int mins = r.breakFor;
                r.breakFor = 0;
                if (free && !p.busy(r)) {
                    r.pace.offAt = now;
                    p.logout(r, false);
                    r.on = false;
                    r.back = true;
                    r.holdUntil = now + mins * MINUTE_MS;
                    p.save(r);
                }
            } else if (free && now - r.onSince >= BotBreak.FRESH_MIN * MINUTE_MS && now + 2 * MINUTE_MS < r.sessionEnd
                    && rng.nextInt(10_000) < BotBreak.chance(BotPersona.of(r.charId)) / (BotLife.habit(r.accId) == BotLife.Habit.NOLIFE ? NOLIFE_BREAKS : 1)) {
                r.breakFor = BotBreak.minutes(BotPersona.of(r.charId), rng);
                p.say(r, BotBreak.leave(rng));
            }
        }
    }

    private static void fill(Port p, long now, LocalDate today, Random rng, Map<Integer, Integer> played, Map<Integer, Integer> budget) {
        int online = 0;
        Set<Integer> taken = new HashSet<>();
        for (Res r : RES.values()) {
            if (r.on || r.pace.offAt == now) { // online, or left this minute: the account is not free yet
                online += r.on ? 1 : 0;
                taken.add(r.accId);
            }
        }
        int need = Math.min(BotCreate.ONLINE_MAX - online, LOGINS_PER_MINUTE);
        if (need <= 0) {
            return;
        }
        List<Res> offline = new ArrayList<>();
        for (Res r : RES.values()) {
            if (!r.on && !taken.contains(r.accId) && now >= r.holdUntil && BotAttack.playable(r.job) && !absent(r, today)) {
                offline.add(r);
            }
        }
        Collections.shuffle(offline, rng);
        List<Res> picks = new ArrayList<>();
        Set<Integer> accs = new HashSet<>();
        offline.stream().filter(r -> r.summoned || r.back || BotLife.overdue(now - r.pace.offAt) || BotLife.nolifeChars.contains(r.charId))
                .sorted(Comparator.comparing((Res r) -> !r.summoned).thenComparing(r -> !r.back).thenComparingLong(r -> r.pace.offAt))
                .forEach(r -> {
                    if (picks.size() < need && accs.add(r.accId)) {
                        picks.add(r);
                    }
                });
        int urgent = picks.size();
        Map<Integer, Res> best = new HashMap<>(); // one character per account: the one he plays most
        Map<Integer, Double> weights = new HashMap<>();
        for (Res r : offline) {
            if (accs.contains(r.accId)) {
                continue;
            }
            double w = played.get(r.accId) >= budget.get(r.accId) || BotLife.benched(r.accId, r.charId) ? 0
                    : BotLife.weight(r.accId, now - r.pace.offAt, played.get(r.accId), isProtected(r), r.lastLevel);
            Res had = best.get(r.accId);
            if (had == null || w > weights.get(had.charId)) {
                best.put(r.accId, r);
                weights.put(r.charId, w);
            }
        }
        Map<Integer, List<Res>> byJob = new HashMap<>();
        for (Res r : best.values()) {
            byJob.computeIfAbsent(r.job, j -> new ArrayList<>()).add(r);
        }
        Map<Integer, Integer> here = new HashMap<>();
        RES.values().stream().filter(r -> r.on).forEach(r -> here.merge(r.job, 1, Integer::sum));
        picks.forEach(r -> here.merge(r.job, 1, Integer::sum));
        int short_ = Math.max(0, need - picks.size());
        Map<Integer, Integer> seats = seats(here, byJob, short_);
        int over = short_ - seats.values().stream().mapToInt(n -> n).sum();
        for (Map.Entry<Integer, Integer> e : seats.entrySet()) {
            Map<Integer, Res> byId = new HashMap<>();
            Map<Integer, Double> drawn = new HashMap<>();
            for (Res r : byJob.get(e.getKey())) {
                byId.put(r.charId, r);
                drawn.put(r.charId, weights.get(r.charId));
            }
            List<Integer> in = BotLife.logins(drawn, e.getValue(), rng);
            in.forEach(id -> picks.add(byId.remove(id)));
            List<Res> rest = new ArrayList<>(byId.values()); // too few with weight: the least overspent fill the gap
            rest.sort(Comparator.comparingInt((Res r) -> played.get(r.accId) - budget.get(r.accId)));
            for (Res r : rest.subList(0, e.getValue() - in.size())) {
                picks.add(r);
                over += played.get(r.accId) >= budget.get(r.accId) ? 1 : 0;
            }
        }
        for (Res r : picks) {
            enter(p, r, now, rng);
        }
        int living = 0;
        for (Res r : RES.values()) {
            living += r.born != null && BotLife.gone(r.accId, r.born, today) && BotLife.habit(r.accId) != BotLife.Habit.NOLIFE ? 0 : 1;
        }
        boolean due = madeToday + pendingAlts < BotCreate.DAILY_MAX * java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalTime().toSecondOfDay() / 86_400; // owner: a steady stream through the day, not only when short
        boolean fill = over > 0 && living < FILL_TO; // made now, outside the daily stream; past FILL_TO the rest come at DAILY_MAX
        if (fill && now - startedAt >= NO_CREATE_MS) {
            for (int i = 0; i < FILL_PER_MINUTE; i++) {
                p.newcomer(true);
            }
        } else if ((over > 0 || due) && living < BotCreate.LIVING_MAX && now - startedAt >= NO_CREATE_MS && BotCreate.quotaLeft(madeToday) > 0) {
            if (rng.nextInt(4) != 0 || pendingAlts >= PENDING_ALTS_MAX) { // mostly new accounts: they replace the ones that quit
                madeToday += p.newcomer(false) != 0 ? 1 : 0;
            } else {
                pendingSince = pendingAlts == 0 ? now : pendingSince;
                pendingAlts++;
            }
        }
    }

    /** How many of each job log in now, so the jobs online keep the shares they have among everyone who could be (owner). here: online by job. */
    private static Map<Integer, Integer> seats(Map<Integer, Integer> here, Map<Integer, List<Res>> offline, int need) {
        double all = here.values().stream().mapToInt(n -> n).sum() + offline.values().stream().mapToInt(List::size).sum();
        Map<Integer, Double> room = new HashMap<>();
        offline.forEach((job, l) -> room.put(job, BotCreate.ONLINE_MAX * (here.getOrDefault(job, 0) + l.size()) / all - here.getOrDefault(job, 0)));
        Map<Integer, Integer> out = new HashMap<>();
        for (int i = 0; i < need && !room.isEmpty(); i++) {
            int job = Collections.max(room.entrySet(), Map.Entry.comparingByValue()).getKey();
            room.merge(job, -1.0, Double::sum);
            if (out.merge(job, 1, Integer::sum) == offline.get(job).size()) {
                room.remove(job);
            }
        }
        return out;
    }

    /** Logs him in and starts his session. */
    static boolean enter(Port p, Res r, long now, Random rng) {
        if (!p.login(r, now)) {
            r.holdUntil = now + FAIL_HOLD_MS;
            return false;
        }
        double scale = r.first ? FIRST_MIN + (FIRST_MAX - FIRST_MIN) * rng.nextDouble() : 1;
        r.first = false;
        r.summoned = false;
        r.on = true;
        if (r.back) {
            r.back = false;
            p.say(r, BotBreak.back(rng));
        }
        r.onSince = now;
        r.pace.offAt = now;
        r.sessionEnd = now + (long) (BotLife.sessionMin(r.accId, rng) * scale * MINUTE_MS);
        return true;
    }

    private static boolean login(Res r, long now) {
        String err = BotRoster.spawn(r.charId, r.accId, BotCreate.WORLD, lessCrowded());
        Character c = err == null ? BotRoster.character(r.charId) : null;
        if (c == null) {
            log.warn("[bot {}] not logged in: {}", r.name, err);
            return false;
        }
        synchronized (Bot.class) { // no tick while he is moved
            BotSeed.place(c, BotSolo.plan(c.getId()).get(0));
        }
        r.pace = BotLife.Pace.load(BotData.life(r.charId));
        String kept = r.pace.persona;
        BotPersona.adopt(c, r.pace);
        if (!r.pace.persona.equals(kept)) {
            save(r);
        }
        r.partied.clear();
        r.seen = new HashSet<>();
        r.lastLevel = c.getLevel();
        r.lastExp = c.getExp();
        r.savedAt = now;
        r.act = null;
        r.called = false;
        r.decided = false;
        r.tripAt = now - (long) (Bot.rng().nextDouble() * TRIP_MAX_MIN * MINUTE_MS);
        return true;
    }

    private static void save(Res r) {
        r.savedAt = BotClock.now();
        BotData.life(r.charId, r.pace.text());
    }

    /** EXP gained from (level0, exp0) to (level1, exp1); 0 when he lost some. */
    static long gained(int level0, int exp0, int level1, int exp1) {
        if (level1 < level0 || level1 == level0 && exp1 < exp0) {
            return 0;
        }
        long d = (long) exp1 - exp0;
        for (int l = level0; l < level1; l++) {
            d += ExpTable.getExpNeededForLevel(l);
        }
        return d;
    }

    /** His town activity ends here (the lobby spot, a sit, a stall): someone else runs his life for now. */
    public static void release(Bot b) {
        Res r = b.bot == null ? null : RES.get(b.bot.getId());
        if (r != null) {
            release(b, r, b.bot);
        }
    }

    private static void release(Bot b, Res r, Character c) {
        if (r.act != null) {
            end(b, r, c);
            r.act = null;
        }
    }

    /** He stands in a party quest's lobby town for a party. */
    public static boolean waitsForPq(Bot b) {
        Res r = b.bot == null ? null : RES.get(b.bot.getId());
        return r != null && r.on && r.lobby != null && r.lobby.town() == b.bot.getMapId();
    }

    /** In a party quest, leader, order, a party with a real player, or leading a bot Kerning PQ: his life is not the director's. */
    static boolean leashed(Bot b) {
        Character c = b.bot;
        if (c == null || c.getEventInstance() != null || b.leader() != null || b.stay || b.farmSpot != null || server.bot.party.BotKpqLead.leads(b) || server.bot.party.BotHpqLead.leads(b) || server.bot.party.BotLpqLead.RUN.leads(b) || server.bot.party.BotOpq.RUN.leads(b)) {
            return true;
        }
        Party party = c.getParty();
        if (party != null) {
            for (PartyCharacter pc : party.getMembers()) {
                Character m = pc.getPlayer();
                if (m != null && m != c && !(m.getClient() instanceof BotClient)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- social ----

    private static void social(Bot b, Character c, Res r, List<Character> players, long now) {
        Set<Integer> near = new HashSet<>();
        String say = null;
        Character offerTo = null, sayTo = null;
        for (Character p : players) {
            if (p.getMap() != c.getMap() || Math.abs(p.getPosition().x - c.getPosition().x) > SCREEN_W
                    || Math.abs(p.getPosition().y - c.getPosition().y) > SCREEN_H) {
                continue;
            }
            near.add(p.getId());
            r.metAt.putIfAbsent(p.getId(), new long[]{now, c.getMapId(), b.stats.killsEver});
            if (say != null) {
                continue;
            }
            boolean arrived = !r.seen.contains(p.getId());
            BotRelation.Row rel = arrived ? BotRelation.peek(c.getId(), p.getId()) : BotRelation.Row.NONE;
            BotSocial.Context ctx = new BotSocial.Context(true, arrived && !rel.scammer(),
                    r.act == BotLife.Activity.TRAIN && b.solo.map() == c.getMapId(), c.getLevel() - p.getLevel(),
                    !arrived && BotDeal.offers(c, p), rel.known());
            BotSocial.Intent i;
            synchronized (SOCIAL) {
                i = SOCIAL.roll(c.getId(), p.getId(), now, ctx, Bot.rng());
            }
            if (i != null) {
                String known = i == BotSocial.Intent.GREET ? BotReact.greet(c, p, rel, Bot.rng()) : null;
                say = known != null ? known : BotSocial.text(i, Bot.rng());
                BotEvents.emit(c, BotEvents.Kind.SOCIAL, p.getId(), i.ordinal(), 0, 0);
                if (i == BotSocial.Intent.ASK_PARTY) {
                    server.bot.party.BotRecruit.offered(c.getId(), p.getId(), now);
                }
                sayTo = p;
                offerTo = i == BotSocial.Intent.OFFER_TRADE ? p : null;
            }
        }
        for (int id : r.seen) {
            long[] m = r.metAt.get(id);
            if (!near.contains(id) && m != null) {
                r.metAt.remove(id);
                BotEvents.emit(c, BotEvents.Kind.NEAR, id, (int) m[1], (int) ((now - m[0]) / 60_000), b.stats.killsEver > m[2] ? 1 : 0);
            }
        }
        r.seen = near;
        if (say != null) {
            BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, say);
            BotVoice.map(c, sayTo, say);
            if (offerTo != null) {
                BotDeal.offer(c, offerTo);
            }
        }
    }

    public static void answered(int botId, int playerId) {
        boolean was;
        synchronized (SOCIAL) {
            was = SOCIAL.answered(botId, playerId);
        }
        Character c = was ? Server.getInstance().getWorld(BotCreate.WORLD).getPlayerStorage().getCharacterById(botId) : null;
        BotEvents.emit(c, BotEvents.Kind.SOCIAL, playerId, -1, 1, 0);
    }

    // ---- activity (tick thread) ----

    /** A resident BotWorld runs: his idle time is its to fill. */
    static boolean resident(int charId) {
        Res r = RES.get(charId);
        return r != null && r.on;
    }

    public static void respawned(int charId) {
        Res r = RES.get(charId);
        if (r != null) {
            r.act = null;
        }
    }

    /** Called every bot tick before BotSolo; true while a town activity owns him. */
    public static boolean tick(Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        Res r = RES.get(c.getId());
        if (r == null || !r.on) {
            return false;
        }
        if (leashed(b)) {
            r.called = false;
            release(b, r, c);
            return false;
        }
        if (r.visit != null) {
            return r.visit.tick(b, r, c, map, pos, now);
        }
        if (r.act == BotLife.Activity.SHOP || r.act == BotLife.Activity.SELL) { // the visit is the activity: over when it is done
            if (b.shopper.running()) {
                r.ran = true;
            } else if (r.ran || !b.shopper.pending()) { // done, or nothing to do: back to training
                r.shopFailed = !r.ran;
                r.visited = r.act;
                r.actEnd = now;
            }
        }
        boolean atTown = r.act == BotLife.Activity.TOWN || r.act == BotLife.Activity.AFK || r.act == BotLife.Activity.FMSHOP;
        if (r.lobby != null && now >= r.actEnd && r.lobby.holds(c)) {
            r.actEnd = now + HOLD_MS;
        }
        if (r.act == null || r.called || now >= r.actEnd && !BotMiniGame.playing(c) || !atTown && b.solo.full()) {
            decide(b, r, c, now);
            if (c.getMap() != map) { // put in his lobby, or on another channel: this tick's map is not his any more
                return true;
            }
        }
        if (r.act != BotLife.Activity.TOWN && r.act != BotLife.Activity.AFK && r.act != BotLife.Activity.FMSHOP) {
            return false;
        }
        if (r.errandMap >= 0) {
            if (b.travel.active()) {
                return false;
            }
            if (BotWorldTown.errand(b, r, c, map, pos, now)) {
                return true;
            }
        }
        if (map.getId() != r.townMap) {
            if (!b.travel.active() && !r.rerouted) { // a gear visit on the way took his travel: on to the town once it is done
                r.rerouted = true;
                b.travel.to(r.townMap);
            }
            if (!b.travel.active()) { // no way there: train instead
                end(b, r, c);
                r.act = BotLife.Activity.TRAIN;
            }
            return false;
        }
        if (b.travel.dest() == map.getId()) {
            b.travel.cancel(); // arrived: only BotTrip clears a trip, and a town activity returns before it
        }
        if (r.stallDue) {
            r.stallDue = false;
            int open = BotStall.channel();
            if (open > 0) {
                b.changeChannel(open); // the channel switch on the decision fails in a map that forbids it
            }
            if (BotStall.claim(r, BotTrade.REAL, c.getClient().getChannel()) != null) {
                r.townMap = r.stall.room.getId();
                b.travel.to(r.townMap);
                return false;
            }
            BotStall.fail(c, "no free place");
        }
        if (r.stall != null) {
            if (r.stall.tick(b, c, map, pos, now)) {
                return true;
            }
            BotStall.close(c);
            r.stall = null;
            r.actEnd = now; // nothing left to sell: the session is over, not a stand at the entrance
            return false;
        }
        if (r.lobby != null) { // owner: on channel 1, and nothing takes him from there; the switch on the decision fails in a map that forbids it
            b.changeChannel(FM_CHANNEL);
            if (!r.ran) { // owner: he stocks up where he waits (the potion shop command), so neither the way there nor an invite sends him shopping
                r.ran = true;
                b.shopper.restock(c);
            }
            return c.getMap() != map || BotWorldTown.lobby(b, r, c, map, pos, now);
        }
        if (BotMiniGame.tick(b, c, map, now)) {
            return true;
        }
        r.townMap = BotErrand.run(b, c, map, r.townMap);
        return BotWorldTown.town(b, r, c, map, pos, now);
    }

    private static void decide(Bot b, Res r, Character c, long now) {
        end(b, r, c);
        boolean skip = r.shopFailed; // the last shop or sell visit found nothing to do: not again at once
        BotLife.Activity visited = r.visited; // a visit that ran but left him due again (no mesos, nothing sells) is not repeated at once either
        r.shopFailed = false;
        r.visited = null;
        BotLife.Activity a = BotLife.next(r.type, new BotLife.State(!skip && visited != BotLife.Activity.SHOP && b.shopper.lowOnSupplies(), !skip && visited != BotLife.Activity.SELL && BotSupply.sellDue(c), BotStall.worthy(c, BotTrade.REAL), BotMerchant.is(c.getId()), b.solo.takeFull()), Bot.rng());
        if (BotLife.habit(r.accId) == BotLife.Habit.NOLIFE && (a == BotLife.Activity.AFK || a == BotLife.Activity.TOWN && BotPlan.of(c).wants().isEmpty()) && Bot.rng().nextInt(100) >= NOLIFE_IDLE_PCT) {
            a = BotLife.Activity.TRAIN; // owner: a no-lifer plays nonstop and idles in town only rarely; town to upgrade or trade (a want of his plan), shops and stalls as anyone
        }
        if (r.called) {
            r.called = false;
            a = BotLife.Activity.TOWN;
        }
        boolean ready = a != BotLife.Activity.SHOP && a != BotLife.Activity.SELL && a != BotLife.Activity.FMSHOP; // a stall to open comes before a lobby
        BotKpq.Lobby kpq = ready ? BotKpq.wanted(c) : null;
        if (kpq != null) {
            a = BotLife.Activity.TOWN;
        }
        boolean fmLogin = r.act == null && a == BotLife.Activity.TRAIN && (c.getMapId() == MapId.FM_ENTRANCE || GameConstants.isFreeMarketRoom(c.getMapId())) && !BotWorldTown.fmFull(c); // logged in inside the Free Market: his town for a while, as a player's would be, unless it is packed
        if (fmLogin) {
            a = BotLife.Activity.TOWN;
        }
        BotEvents.emit(c, BotEvents.Kind.ACTIVITY, r.act == null ? 0 : r.act.ordinal(), a.ordinal(), 0, (int) (r.pace.ratio() * 1000));
        boolean login = !r.decided;
        r.decided = true;
        r.act = a;
        r.ran = false;
        r.rerouted = false;
        int lo = a == BotLife.Activity.FMSHOP ? FMSHOP_MIN_MIN : BotLife.ACTIVITY_MIN_MIN, hi = a == BotLife.Activity.FMSHOP ? FMSHOP_MAX_MIN : BotLife.ACTIVITY_MAX_MIN;
        r.actEnd = now + (lo + Bot.rng().nextInt(hi - lo + 1)) * MINUTE_MS;
        switch (a) {
            case SHOP, SELL -> b.shopper.restock(c);
            case TOWN, AFK, FMSHOP -> {
                BotErrand.begin(c, a);
                int town = fmLogin ? c.getMapId() : a == BotLife.Activity.FMSHOP ? MapId.FM_ENTRANCE : BotWorldTown.pickTown(c);
                int open = a == BotLife.Activity.FMSHOP ? BotStall.channel() : 0;
                int channel = open > 0 ? open : FM_CHANNEL;
                if (town == MapId.FM_ENTRANCE && !fmLogin) {
                    b.changeChannel(channel);
                }
                if (a == BotLife.Activity.FMSHOP && open == 0) {
                    BotStall.fail(c, "no free place");
                }
                r.stallDue = open > 0;
                r.townMap = town;
                r.lobby = kpq;
                if (r.lobby != null) {
                    r.townMap = r.lobby.town();
                    b.changeChannel(FM_CHANNEL);
                    if ((login || r.lobby.lacks(c)) && c.getMapId() != r.townMap && c.isAlive()) { // owner: at login, and while fewer than 3 parties stand there, he is put in his lobby: it is never short while they walk
                        MapleMap lobby = c.getClient().getChannelServer().getMapFactory().getMap(r.townMap);
                        b.travel.cancel();
                        b.via = BotEvents.Via.GOTO.ordinal();
                        c.changeMap(lobby, lobby.getRandomPlayerSpawnpoint());
                        c.setMapTransitionComplete();
                        b.mapChanged();
                    }
                }
                if (a != BotLife.Activity.FMSHOP && !fmLogin && r.lobby == null && tripDue(r, now) && (BotMerchant.is(c.getId()) || !BotPlan.of(c).wants().isEmpty())) {
                    b.changeChannel(FM_CHANNEL);
                    if (c.getClient().getChannel() == FM_CHANNEL) { // a shopping trip to the Free Market, then his town
                        r.errandHome = r.townMap;
                        r.errandMap = MapId.FM_ENTRANCE;
                        r.errandEnd = 0;
                    }
                }
                b.solo.off = true;
                if (r.lobby == null && gearVisit(a, Bot.rng().nextDouble())) {
                    b.shopper.gearVisit(true);
                }
                int to = r.errandMap >= 0 ? r.errandMap : r.townMap;
                if (c.getMapId() != to) {
                    b.travel.to(to);
                }
            }
            default -> { }
        }
    }

    static final int FMSHOP_MIN_MIN = 30, FMSHOP_MAX_MIN = 90; // behaviour: a stall session
    static final int TRIP_MIN_MIN = 30, TRIP_MAX_MIN = 90; // behaviour: per bot, his shopping trips are this far apart

    /** His last Free Market trip is older than his own gap (30-90 min, fixed per bot). */
    static boolean tripDue(Res r, long now) {
        return now - r.tripAt >= (TRIP_MIN_MIN + Math.floorMod(r.charId * 7919L, TRIP_MAX_MIN - TRIP_MIN_MIN + 1)) * MINUTE_MS;
    }

    static final long HOLD_MS = 10_000; // behaviour: a lobby bot whose time is up looks this often whether he can go
    static final int NOLIFE_IDLE_PCT = 15; // owner: he still idles in town now and then, rarely
    static final int NOLIFE_BREAKS = 5; // owner: a no-lifer takes a break this many times as rarely
    static final double GEAR_CHANCE = 0.4; // behaviour: a town or AFK activity starts with a gear visit (trade, wear, scroll) this often

    /** A town activity may open with a gear visit; training never does. */
    public static boolean gearVisit(BotLife.Activity a, double roll) {
        return (a == BotLife.Activity.TOWN || a == BotLife.Activity.AFK || a == BotLife.Activity.FMSHOP) && roll < GEAR_CHANCE;
    }

    /** Leaves the town activity (stands up when sitting) and gives him back to BotSolo. */
    static void end(Bot b, Res r, Character c) {
        b.shopper.gearVisit(false);
        if (c.getChair() >= 0) {
            BotChair.stand(c);
        }
        if (r.stallDue || r.stall != null && !r.stall.open) {
            BotStall.fail(c, "left before it opened");
        }
        r.stallDue = false;
        if (r.stall != null) {
            BotStall.close(c);
            r.stall = null;
        }
        if (r.trip != null) {
            r.trip.leave(c);
            r.trip = null;
        }
        r.town = null;
        BotMiniGame.close(c);
        if (r.lobby != null) {
            r.lobby.leave();
            r.lobby = null;
        }
        r.townMap = -1;
        r.walkTo = null;
        r.errandMap = -1;
        r.seat = null;
        r.hangRoll = -1;
        BotHangout.leave(r.charId);
        b.solo.resume();
    }
}
