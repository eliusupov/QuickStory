package server.bot;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import constants.game.ExpTable;
import constants.id.MapId;
import net.server.Server;
import net.server.channel.handlers.CancelChairHandler;
import net.server.channel.handlers.FaceExpressionHandler;
import net.server.world.Party;
import net.server.world.World;
import net.server.world.PartyCharacter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
final class BotWorld {
    private static final Logger log = LoggerFactory.getLogger(BotWorld.class);

    // Behaviour constants, not game formulas:
    private static final long TICK_MS = 1000, MINUTE_MS = 60_000, SAVE_MS = 10 * MINUTE_MS;
    private static final int SCREEN_W = 800, SCREEN_H = 600; // one v84 screen: who a bot may talk to
    private static final int SELL_COUNT = 10;
    private static final int LOGINS_PER_MINUTE = 500; // owner: residents come online in batches of 500
    private static final int FM_CHANNEL = 1; // owner: the Free Market crowd and its shops live on channel 1, as on a real server
    private static final int WALK_STOP_PX = 4; // inside BotTown's own "near" distance
    private static final int ERRAND_MIN_PCT = 10, ERRAND_SPAN_PCT = 51; // per bot, this share of his next moves is a trip out of town
    private static final long SHOP_STAY_MS = 60_000, FM_STAY_MS = 300_000; // a trip lasts between half and 1.5 times this
    private static final int TOWN_GAP_PX = 40, IDLE_FM_PCT = 15; // idle bots stand this far apart; this share of the ones waiting in a town go to the Free Market
    private static final int HANGOUT_PCT = 35, HANG_NEAR_PX = 8, HANG_NEAR_Y_PX = 60; // share of arrivals in a town that sit with a crowd; the same "near" as BotTown
    private static final long HANG_WALK_MS = 180_000; // gives up on a seat he cannot reach
    private static final Pattern RESIDENT = Pattern.compile("bot\\d+");

    private static final Map<Integer, Res> RES = new ConcurrentHashMap<>();
    private static final BotSocial SOCIAL = new BotSocial();
    private static final Map<Integer, Set<Integer>> INVITERS = new ConcurrentHashMap<>();
    private static final FaceExpressionHandler EMOTE = new FaceExpressionHandler();
    private static final CancelChairHandler CHAIR = new CancelChairHandler();
    private static volatile ScheduledFuture<?> task;
    private static long minuteAt;
    private static Set<Integer> playerIds = new HashSet<>();

    private static final class Res {
        final int charId, accId;
        final String name;
        final BotLife.Type type;
        int job;
        BotLife.Pace pace;
        volatile boolean on;
        long savedAt;
        final Set<Integer> keepers = ConcurrentHashMap.newKeySet();
        final Set<Integer> partied = new HashSet<>();
        int lastLevel, lastExp;
        Set<Integer> seen = new HashSet<>();
        final Map<Integer, long[]> metAt = new HashMap<>(); // player -> first seen ms, map, kills then
        // the tick thread's
        BotLife.Activity act;
        long actEnd;
        int townMap = -1;
        BotTown town;
        BotStall stall;
        List<BotTown.Spot> favs = List.of();
        Point walkTo;
        long townAt;
        int townNow = -1, fmRoll = -1; // the map r.town was made for; the map he last rolled the Free Market for
        int errandMap = -1, errandHome = -1; // a trip out of town (a shop, the Free Market, one of its rooms) and back
        long errandEnd;
        BotHangout.Seat seat; // his place in a town hangout, while he has one
        BotHangout.Talk talk;
        long seatStart, seatEnd;
        int hangRoll = -1; // the map he last rolled a hangout for
        BotKpq.Lobby lobby; // his Kerning Party Quest lobby visit, while he has one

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
        BotEvents.start();
        task = TimerManager.getInstance().register(BotWorld::run, TICK_MS);
    }

    private static void load() throws SQLException {
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT a.id AS acc, a.name AS acname, c.id AS cid, c.name AS cname, c.job AS job "
                     + "FROM accounts a JOIN characters c ON c.accountid = a.id WHERE a.name LIKE 'bot%'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                int cid = rs.getInt("cid");
                if (RESIDENT.matcher(rs.getString("acname")).matches() && !RES.containsKey(cid)) {
                    RES.put(cid, new Res(cid, rs.getInt("acc"), rs.getString("cname"), rs.getInt("job")));
                }
            }
        }
    }

    private static void run() {
        try {
            long now = BotClock.now();
            List<Character> players = players();
            Map<Integer, Bot> bots = new HashMap<>();
            for (Bot b : Bot.bots()) {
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
            if (now - minuteAt >= MINUTE_MS) {
                minuteAt = now;
                minute(now, today, players, bots);
            }
        } catch (Throwable e) {
            log.error("bots: world tick failed", e);
        }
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

    /** A real player who partied him or called him over: his map counts as an invitation (etiquette allows fighting there). */
    static void invitedBy(int botId, int playerId) {
        INVITERS.computeIfAbsent(botId, k -> ConcurrentHashMap.newKeySet()).add(playerId);
    }

    static Set<Integer> invitedMaps(int botId) {
        Set<Integer> out = new HashSet<>();
        Set<Integer> who = INVITERS.getOrDefault(botId, Set.of());
        for (Character c : players()) {
            if (who.contains(c.getId())) {
                out.add(c.getMapId());
            }
        }
        return out;
    }

    static Set<Integer> playerMaps(int channel) {
        Set<Integer> out = new HashSet<>();
        for (Character c : players()) {
            if (c.getClient().getChannel() == channel) {
                out.add(c.getMapId());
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
        Server.getInstance().getWorld(BotCreate.WORLD).getChannels().forEach(ch -> crowd.put(ch.getId(), ch.getPlayerStorage().getAllCharacters().size()));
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
                if (BotLife.favourite(buddies.contains(r.charId), r.pace.parties.getOrDefault(p.getId(), 0)) && BotLife.favouriteOnline(Bot.rng())) {
                    r.keepers.add(p.getId());
                    if (!r.on && BotAttack.playable(r.job)) {
                        login(r, now);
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
        for (Res r : RES.values()) {
            Bot b = bots.get(r.charId);
            if (!r.on || b == null) {
                continue;
            }
            Character c = b.bot;
            if (c == null) {
                continue;
            }
            r.pace.online(1.0 / 60, today);
            r.pace.gained(c.getLevel(), gained(r.lastLevel, r.lastExp, c.getLevel(), c.getExp()));
            r.lastLevel = c.getLevel();
            r.lastExp = c.getExp();
            Party party = c.getParty();
            if (party != null) {
                for (PartyCharacter pc : party.getMembers()) {
                    Character m = pc.getPlayer();
                    if (m != null && !(m.getClient() instanceof BotClient) && r.partied.add(m.getId())) {
                        r.pace.parties.merge(m.getId(), 1, Integer::sum);
                    }
                }
            }
            if (now - r.savedAt >= SAVE_MS) {
                save(r);
            }
            if (!leashed(b)) {
                social(b, c, r, players, now);
            }
        }
        int online = 0;
        for (Res r : RES.values()) {
            online += r.on ? 1 : 0;
        }
        int need = Math.min(BotCreate.ONLINE_MAX - online, LOGINS_PER_MINUTE);
        if (need > 0) {
            Map<Integer, Double> left = new HashMap<>();
            for (Res r : RES.values()) {
                if (!r.on && BotAttack.playable(r.job)) {
                    left.put(r.charId, 1.0);
                }
            }
            for (int id : BotLife.logins(left, need, Bot.rng())) {
                login(RES.get(id), now);
            }
        }
        if (BotLife.newcomerDue(MINUTE_MS, Bot.rng())) {
            try {
                BotCreate.newcomer();
                load();
            } catch (SQLException | RuntimeException e) {
                log.error("bots: newcomer not created", e);
            }
        }
    }

    private static double todayH(Res r, LocalDate today) {
        return today.equals(r.pace.day) ? r.pace.todayH : 0;
    }

    private static void login(Res r, long now) {
        String err = Bot.spawn(r.charId, r.accId, BotCreate.WORLD, lessCrowded());
        Character c = err == null ? Bot.character(r.charId) : null;
        if (c == null) {
            log.warn("[bot {}] not logged in: {}", r.name, err);
            return;
        }
        synchronized (Bot.class) { // no tick while he is moved
            BotSeed.place(c, BotSolo.plan(c.getId()).get(0));
        }
        r.pace = BotLife.Pace.load(BotData.life(r.charId));
        r.partied.clear();
        r.seen = new HashSet<>();
        r.lastLevel = c.getLevel();
        r.lastExp = c.getExp();
        r.savedAt = now;
        r.act = null;
        r.on = true;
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

    /** Leader, order or a party with a real player: his life is not the director's. */
    private static boolean leashed(Bot b) {
        Character c = b.bot;
        if (c == null || b.leader() != null || b.stay || b.farmSpot != null) {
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
        Character offerTo = null;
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
            BotSocial.Context ctx = new BotSocial.Context(true, !r.seen.contains(p.getId()),
                    r.act == BotLife.Activity.TRAIN && b.solo.map() == c.getMapId(), c.getLevel() - p.getLevel(),
                    r.seen.contains(p.getId()) && BotDeal.offers(c, p));
            BotSocial.Intent i;
            synchronized (SOCIAL) {
                i = SOCIAL.roll(c.getId(), p.getId(), now, ctx, Bot.rng());
            }
            if (i != null) {
                say = BotSocial.text(i, Bot.rng());
                BotEvents.emit(c, BotEvents.Kind.SOCIAL, p.getId(), i.ordinal(), 0, 0);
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
            c.getMap().broadcastMessage(PacketCreator.getChatText(c.getId(), say, false, 0));
            if (offerTo != null) {
                BotDeal.offer(c, offerTo);
            }
        }
    }

    static void answered(int botId, int playerId) {
        boolean was;
        synchronized (SOCIAL) {
            was = SOCIAL.answered(botId, playerId);
        }
        Character c = was ? Server.getInstance().getWorld(BotCreate.WORLD).getPlayerStorage().getCharacterById(botId) : null;
        BotEvents.emit(c, BotEvents.Kind.SOCIAL, playerId, -1, 1, 0);
    }

    // ---- activity (tick thread) ----

    static void respawned(int charId) {
        Res r = RES.get(charId);
        if (r != null) {
            r.act = null;
        }
    }

    /** Called every bot tick before BotSolo; true while a town activity owns him. */
    static boolean tick(Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        Res r = RES.get(c.getId());
        if (r == null || !r.on) {
            return false;
        }
        if (leashed(b)) {
            if (r.act != null) {
                end(b, r, c);
                r.act = null;
            }
            return false;
        }
        if (r.act == null || now >= r.actEnd) {
            decide(b, r, c, now);
        }
        if (r.act != BotLife.Activity.TOWN && r.act != BotLife.Activity.AFK && r.act != BotLife.Activity.FMSHOP) {
            return false;
        }
        if (r.errandMap >= 0) {
            if (b.travel.active()) {
                return false;
            }
            if (errand(b, r, c, map, pos, now)) {
                return true;
            }
        }
        if (map.getId() != r.townMap) {
            if (!b.travel.active()) { // no way there: train instead
                end(b, r, c);
                r.act = BotLife.Activity.TRAIN;
            }
            return false;
        }
        if (r.stall != null) {
            if (r.stall.tick(b, c, map, pos, now)) {
                return true;
            }
            BotStall.close(c);
            r.stall = null;
            r.townMap = MapId.FM_ENTRANCE;
            b.travel.to(r.townMap);
            return false;
        }
        r.townMap = BotErrand.run(b, c, map, r.townMap);
        return town(b, r, c, map, pos, now);
    }

    private static void decide(Bot b, Res r, Character c, long now) {
        end(b, r, c);
        LocalDate today = LocalDate.now();
        boolean sell = BotSupply.sellList(c).size() >= SELL_COUNT;
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            Inventory inv = c.getInventory(t);
            sell |= inv.getNumFreeSlot() == 0;
        }
        BotLife.Activity a = BotLife.next(r.type, new BotLife.State(r.pace.ratio(), todayH(r, today), BotShop.worth(c), sell, BotStall.worthy(c, BotTrade.REAL)), Bot.rng());
        BotKpq.Lobby kpq = a != BotLife.Activity.SHOP && a != BotLife.Activity.SELL ? BotKpq.wanted(c, Bot.rng()) : null;
        if (kpq != null) {
            a = BotLife.Activity.TOWN;
        }
        BotEvents.emit(c, BotEvents.Kind.ACTIVITY, r.act == null ? 0 : r.act.ordinal(), a.ordinal(), 0, (int) (r.pace.ratio() * 1000));
        r.act = a;
        r.actEnd = now + (BotLife.ACTIVITY_MIN_MIN + Bot.rng().nextInt(BotLife.ACTIVITY_MAX_MIN - BotLife.ACTIVITY_MIN_MIN + 1)) * MINUTE_MS;
        switch (a) {
            case SHOP, SELL -> b.shopper.restock(c);
            case TOWN, AFK, FMSHOP -> {
                BotErrand.begin(c, a);
                if (a == BotLife.Activity.FMSHOP) {
                    b.changeChannel(FM_CHANNEL);
                }
                boolean fm = a == BotLife.Activity.FMSHOP && c.getClient().getChannel() == FM_CHANNEL;
                int room = fm ? BotStall.room(Bot.rng(), FM_CHANNEL) : -1;
                r.stall = room > 0 ? new BotStall(BotTrade.REAL) : null;
                r.townMap = room > 0 ? room : fm ? MapId.FM_ENTRANCE : pickTown(c);
                r.lobby = kpq != null ? kpq : a == BotLife.Activity.TOWN && !fm ? BotKpq.join(c, Bot.rng()) : null;
                if (r.lobby != null) {
                    r.townMap = BotKpq.kerning();
                    b.changeChannel(FM_CHANNEL);
                }
                b.solo.off = true;
                if (gearVisit(a, Bot.rng().nextDouble())) {
                    b.shopper.gearVisit(true);
                }
                if (c.getMapId() != r.townMap) {
                    b.travel.to(r.townMap);
                }
            }
            default -> { }
        }
    }

    static final double GEAR_CHANCE = 0.4; // behaviour: a town or AFK activity starts with a gear visit (trade, wear, scroll) this often

    /** A town activity may open with a gear visit; training never does. */
    static boolean gearVisit(BotLife.Activity a, double roll) {
        return (a == BotLife.Activity.TOWN || a == BotLife.Activity.AFK || a == BotLife.Activity.FMSHOP) && roll < GEAR_CHANCE;
    }

    /** Leaves the town activity (stands up when sitting) and gives him back to BotSolo. */
    private static void end(Bot b, Res r, Character c) {
        b.shopper.gearVisit(false);
        if (c.getChair() >= 0) {
            CHAIR.handlePacket(Bot.in(BotActs.cancelChair(-1)), c.getClient());
        }
        if (r.stall != null) {
            BotStall.close(c);
            r.stall = null;
        }
        r.town = null;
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

    private static int pickTown(Character c) {
        Map<Integer, Integer> here = new HashMap<>();
        for (Bot o : Bot.bots()) {
            Character oc = o.bot;
            if (oc != null) {
                here.merge(oc.getMapId(), 1, Integer::sum);
            }
        }
        if (c.getClient().getChannel() != FM_CHANNEL) {
            here.put(BotZones.FREE_MARKET, Integer.MAX_VALUE / 2);
        }
        return BotLife.pickTown(c.getLevel(), here, Bot.rng());
    }

    private static boolean town(Bot b, Res r, Character c, MapleMap map, Point pos, long now) {
        if (r.town == null || r.townNow != map.getId()) {
            r.townNow = map.getId();
            r.favs = BotTown.favourites(c.getId(), BotTown.spots(map.getId()));
            r.town = new BotTown(r.favs, rnd -> spread(c, rnd), rnd -> errandFor(r, c, rnd));
            r.townAt = 0;
        }
        if (r.lobby != null && map.getId() == BotKpq.kerning()) {
            return lobby(b, r, c, map, pos, now);
        }
        if (r.hangRoll != map.getId()) {
            r.hangRoll = map.getId();
            BotHangout.leave(r.charId);
            r.seat = Bot.rng().nextInt(100) < HANGOUT_PCT ? join(r, c, map, now) : null;
        }
        boolean hung = r.seat != null && hangout(r, c, map, pos, now);
        if (!hung && now >= r.townAt) {
            r.townAt = now + TICK_MS;
            BotTown.Act a = r.town.tick(now, pos, seatTaken(map, c, BotTown.spots(map.getId())), Bot.rng());
            r.walkTo = a.kind() == BotTown.Do.WALK ? a.to() : null;
            switch (a.kind()) {
                case HOP -> b.jump();
                case EMOTE -> EMOTE.handlePacket(Bot.in(BotActs.emote(a.arg())), c.getClient());
                case SIT -> CHAIR.handlePacket(Bot.in(BotActs.cancelChair(a.arg())), c.getClient());
                case CHAIR -> BotChair.sit(c);
                case STAND_UP -> BotChair.stand(c);
                case ERRAND -> {
                    BotChair.stand(c);
                    r.errandHome = map.getId();
                    r.errandMap = a.arg();
                    r.errandEnd = 0;
                    r.walkTo = null;
                    trip(b, a.arg());
                    return true;
                }
                default -> { }
            }
        }
        b.note("mode", "town");
        if (r.walkTo != null) {
            if (b.inMotion()) {
                return true;
            }
            b.go(map, pos, r.walkTo, WALK_STOP_PX);
        }
        return true;
    }

    /** Stands beside Lakelis and now and then calls for a party, as players do at the Kerning PQ entrance. */
    private static boolean lobby(Bot b, Res r, Character c, MapleMap map, Point pos, long now) {
        String say = r.lobby.chat(c, now, Bot.rng());
        if (say != null) {
            BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, say);
            map.broadcastMessage(PacketCreator.getChatText(c.getId(), say, false, 0));
        }
        Point to = r.lobby.spot(map);
        b.note("mode", "town: kpq lobby");
        if (!b.inMotion() && to != null) {
            b.go(map, pos, to, WALK_STOP_PX);
        }
        return true;
    }

    private static BotHangout.Seat join(Res r, Character c, MapleMap map, long now) {
        BotNav nav = BotNav.of(map);
        List<BotHangout.Site> sites = nav == null ? List.of() : BotHangout.sites(map.getId(), nav, BotTown.spots(map.getId()));
        int from = nav == null ? -1 : nav.platformAt(c.getPosition());
        Set<Integer> reach = from < 0 ? new HashSet<>() : new HashSet<>(nav.bfs(from).keySet());
        reach.add(from);
        BotHangout.Seat seat = BotHangout.join(map.getId(), r.charId, Bot.rng(), sites, reach::contains);
        r.talk = new BotHangout.Talk(now, Bot.rng());
        r.seatStart = now;
        r.seatEnd = now + BotHangout.stay(Bot.rng());
        return seat;
    }

    /** Walks him to his hangout seat, sits him on the Relaxer, and lets him chat and emote; false once he has left (the town life goes on). */
    private static boolean hangout(Res r, Character c, MapleMap map, Point pos, long now) {
        Point to = r.seat.at();
        boolean there = Math.abs(pos.x - to.x) <= HANG_NEAR_PX && Math.abs(pos.y - to.y) <= HANG_NEAR_Y_PX;
        if (now >= r.seatEnd || (!there && now - r.seatStart > HANG_WALK_MS) || (there && c.getChair() < 0 && !sitDown(c))) {
            BotChair.stand(c);
            BotHangout.leave(r.charId);
            r.seat = null;
            r.walkTo = null;
            r.townAt = 0;
            return false;
        }
        r.walkTo = there ? null : to;
        if (there) {
            String say = r.talk.chat(now, Bot.rng());
            if (say != null) {
                BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, say);
                map.broadcastMessage(PacketCreator.getChatText(c.getId(), say, false, 0));
            }
            int face = r.talk.emote(now, Bot.rng());
            if (face > 0) {
                EMOTE.handlePacket(Bot.in(BotActs.emote(face)), c.getClient());
            }
        }
        return true;
    }

    private static boolean sitDown(Character c) {
        BotChair.sit(c);
        return c.getChair() >= 0;
    }

    /** A bot with no training map waiting in a town (BotSolo retries every 30 s): he lives the town life where he is instead of standing on the arrival point. */
    static boolean idleTown(Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        Res r = RES.get(c.getId());
        if (r == null || !r.on) {
            return false;
        }
        if (r.errandMap >= 0 && errand(b, r, c, map, pos, now)) {
            return true;
        }
        if (!map.isTown()) {
            return false;
        }
        if (r.fmRoll != map.getId()) {
            r.fmRoll = map.getId();
            if (map.getId() != MapId.FM_ENTRANCE && Bot.rng().nextInt(100) < IDLE_FM_PCT) {
                b.solo.toTown(MapId.FM_ENTRANCE);
                return false;
            }
        }
        return town(b, r, c, map, pos, now);
    }

    /** On his trip out of town (no trip of his is walking): he lives the life of the place he came to for a while, then sets off home. False when the trip is over. */
    private static boolean errand(Bot b, Res r, Character c, MapleMap map, Point pos, long now) {
        if (map.getId() == r.errandMap) {
            if (r.errandEnd == 0) {
                long stay = r.errandMap == MapId.FM_ENTRANCE ? FM_STAY_MS : SHOP_STAY_MS;
                r.errandEnd = now + stay / 2 + (long) (Bot.rng().nextDouble() * stay);
            }
            if (now < r.errandEnd) {
                return town(b, r, c, map, pos, now);
            }
            trip(b, r.errandHome);
        }
        r.errandMap = -1;
        return false;
    }

    private static void trip(Bot b, int dest) {
        if (b.solo.off) {
            b.travel.to(dest);
        } else {
            b.solo.toTown(dest);
        }
    }

    /** The map of a trip out of this town, or 0: a shop building, or the Free Market (BotTravel finds the way); he takes one now and then, some often, some rarely. */
    private static int errandFor(Res r, Character c, Random rnd) {
        MapleMap map = c.getMap();
        if (r.errandMap >= 0 || r.stall != null || rnd.nextInt(100) >= ERRAND_MIN_PCT + Math.floorMod(r.charId * 31L, ERRAND_SPAN_PCT)) {
            return 0;
        }
        List<Integer> in = BotTown.buildings(map.getId());
        if (map.getId() != MapId.FM_ENTRANCE && (in.isEmpty() || rnd.nextInt(3) == 0)) {
            return MapId.FM_ENTRANCE;
        }
        return in.isEmpty() ? 0 : in.get(rnd.nextInt(in.size()));
    }

    private static BotTown.Spot spread(Character c, Random rnd) {
        MapleMap map = c.getMap();
        BotNav nav = BotNav.of(map);
        if (nav == null) {
            return null;
        }
        int from = nav.platformAt(c.getPosition());
        Set<Integer> reach = from < 0 ? null : new HashSet<>(nav.bfs(from).keySet());
        if (reach != null) {
            reach.add(from);
        }
        return BotTown.spread(nav, BotTown.spots(map.getId()), rnd, p -> free(map, c, p), id -> id >= 0 && (reach == null || reach.contains(id)));
    }

    /** No other player stands at p or is walking there. */
    private static boolean free(MapleMap map, Character self, Point p) {
        long now = BotClock.now();
        for (Character o : map.getAllPlayers()) {
            Res or = o == self ? null : RES.get(o.getId());
            Point at = or != null && or.walkTo != null && or.townAt > now - TICK_MS ? or.walkTo : o.getPosition();
            if (o != self && at.distance(p) < TOWN_GAP_PX) {
                return false;
            }
        }
        return true;
    }

    private static boolean seatTaken(MapleMap map, Character self, List<BotTown.Spot> favs) {
        for (Character o : map.getAllPlayers()) {
            if (o != self && o.getChair() >= 0) {
                for (BotTown.Spot s : favs) {
                    if (s.kind() == BotTown.Kind.SEAT && s.seat() == o.getChair()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
