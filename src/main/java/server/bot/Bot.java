package server.bot;

import client.BuffStat;
import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import server.bot.brain.BotBrain;
import server.bot.brain.BotStrangers;
import server.bot.fight.BotBuff;
import server.bot.fight.BotCamp;
import server.bot.fight.BotEngage;
import server.bot.fight.BotFarm;
import server.bot.fight.BotGate;
import server.bot.fight.BotHeal;
import server.bot.fight.BotHurt;
import server.bot.fight.BotLoot;
import server.bot.fight.BotMobs;
import server.bot.fight.BotRest;
import server.bot.fight.BotStyle;
import server.bot.fight.BotTarget;
import server.bot.fight.BotTiming;
import server.bot.life.BotBuild;
import server.bot.life.BotChair;
import server.bot.life.BotMegaphone;
import server.bot.life.BotPet;
import server.bot.life.BotSolo;
import server.bot.life.BotTravel;
import server.bot.life.BotTrip;
import server.bot.life.BotWorld;
import server.bot.move.BotBody;
import server.bot.move.BotMove;
import server.bot.move.BotNav;
import server.bot.party.BotAlly;
import server.bot.party.BotFollow;
import server.bot.party.BotKpq;
import server.bot.party.BotKpqPuzzle;
import server.bot.party.BotSummon;
import server.bot.physics.BotPhysics;
import server.bot.shop.BotShop;
import server.maps.FieldLimit;
import server.maps.MiniDungeonInfo;
import server.maps.MapleMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Point;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/** One bot: the state its helpers share, the tick order (step) and the decision cascade (think). */
public final class Bot {
    public static final Logger log = LoggerFactory.getLogger(Bot.class);

    public static volatile java.util.Random rng; // tests seed it, shared by every bot

    public static java.util.Random rng() {
        java.util.Random r = rng;
        return r != null ? r : ThreadLocalRandom.current();
    }

    int accountId;
    public volatile Character bot;
    volatile boolean quit;
    public final BotStats stats = new BotStats();
    public final BotMood mood = new BotMood();
    private int lastLevel, lastJob;
    public int via; // how he reached the map he is on (BotEvents.Via)
    private long levelAt;
    private int levelFrom; // the level whose start levelAt marks (0: he logged in partway through it)
    /** The player he follows when he is in nobody's party; null: he plays on his own. */
    private volatile Character leader;
    /** Default true: he farms the map himself. */
    public volatile boolean farm = true;
    public final BotFarm circuit = new BotFarm();
    public final BotShop shopper = new BotShop(this);
    public final BotBrain brain = new BotBrain(this);
    public final BotKpq.Run kpq = new BotKpq.Run();
    public final server.bot.party.BotLpq.Run lpq = new server.bot.party.BotLpq.Run();
    public final server.bot.party.BotOpq.Run opq = new server.bot.party.BotOpq.Run();
    public final BotTravel travel = new BotTravel();
    /** Map id -> BotClock ms until which he stays off that map (told to leave, or found crowded). */
    public final Map<Integer, Long> avoid = new ConcurrentHashMap<>();
    public final BotSolo solo = new BotSolo(this);
    public final BotHurt hurt = new BotHurt(this);
    final BotHeal heal = new BotHeal(this);
    public final BotBuff buff = new BotBuff(this);
    public final BotRest rest = new BotRest(this);
    private final server.bot.life.BotNotice notice = new server.bot.life.BotNotice(this);
    public final BotStrangers strangers = new BotStrangers(this);
    public final BotFollow follow = new BotFollow(this);
    public final server.bot.party.BotParty party = new server.bot.party.BotParty(this);
    public final BotTrip trip = new BotTrip(this);
    public final BotMove move = new BotMove(this);
    public final BotTarget target = new BotTarget(this);
    public final BotCamp camp = new BotCamp(this);
    public final BotLoot loot = new BotLoot(this);
    public final BotPet pet = new BotPet(this);
    public final BotEngage engage = new BotEngage(this);
    final server.bot.fight.BotSwimFight swimFight = new server.bot.fight.BotSwimFight(this);
    public volatile long ownerHitAt;
    public volatile boolean stay; // set by BotBrain: do not copy the leader's moves
    public volatile Point farmSpot; // set by BotBrain farm_here: fight around this spot, not with the leader
    final Map<String, Long> rejectAt = new java.util.HashMap<>();
    final java.util.concurrent.atomic.AtomicBoolean ticking = new java.util.concurrent.atomic.AtomicBoolean();
    public BotStyle style = BotStyle.DEFAULT; // read once per tick
    public long swingUntil; // body held still (no keys) until a swing or cast animation ends
    public long planSeed = rng().nextLong(); // one human-chance roll per swing, not per tick
    public boolean backstep; // a shooter steps back from a mob inside engage_min_px after this shot (BotRanged.away)
    public long outAt;
    int keyMap;
    public int castMp; // MP cost of the last attack he chose
    private String lastError;
    public BotBody body; // null on maps the physics cannot simulate: he only replays the leader's moves
    private final Map<String, String> notes = new ConcurrentHashMap<>();

    public Bot() {
    }

    /** Safe to call any time, any number of times: state is reset first, so a failing disconnect cannot leave a half-dead bot behind. */
    void stop() {
        Character b;
        synchronized (Bot.class) {
            b = bot;
            BotRoster.remove(this);
            if (b != null) {
                BotEvents.emit(b, BotEvents.Kind.LOGOUT, 0, 0, 0, 0);
                BotMobs.releaseAll(b);
            }
            bot = null;
            lead(null);
            travel.cancel();
            engage.fighting = false;
            engage.returning = false;
            stay = false;
            farmSpot = null;
            target.followUntil = 0;
            target.ignored.clear();
            body = null;
            move.bodyMap = null;
            move.route.plan = null;
            target.farmPlatform = -1;
            move.airSwing = false;
            move.airBand = server.bot.move.BotMove.APEX_BAND;
            circuit.reset();
            swingUntil = 0;
            follow.queue.clear();
            hurt.swipes.clear();
            hurt.deadAt = 0;
            hurt.invincibleUntil = 0;
        }
        if (b != null) { // the disconnect saves him to the DB: outside the roster lock, or a slow save stops every bot's tick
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

    /** A player's channel change (Client.changeChannel, then PlayerLoggedinHandler on the other side) with no socket between; he stays where he stands. */
    public void changeChannel(int channel) {
        Character now = bot;
        if (now == null || channel == now.getClient().getChannel() || now.getEventInstance() != null) { // nothing to do (no wait for the roster lock), or in a party quest: a channel change leaves it
            return;
        }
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
            c.getClient().getChannelServer().removePlayer(c); // no save: he stays in memory; the autosave and the clean stop persist him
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
    /** The player he took as leader outside a party (null: none); leader() is the one he follows now. */
    public Character ownLeader() {
        return leader;
    }

    /** Takes c as his leader outside a party (null: none), kept in BotRoster.led so a leader's moves find him without a scan of every bot. */
    public synchronized void lead(Character c) {
        Character old = leader;
        if (old == c) {
            return;
        }
        if (old != null) {
            BotRoster.led(old.getId()).remove(this);
        }
        leader = c;
        if (c != null) {
            BotRoster.led(c.getId()).add(this);
        }
    }

    /** Owner's hard stop: in a party quest, waiting or partied in its lobby town, or fallen out of his player's run while it goes on, he goes nowhere but where the quest or his leader takes him. */
    public boolean inPq() {
        Character c = bot;
        if (c == null) {
            return false;
        }
        if (c.getEventInstance() != null) {
            return true;
        }
        Character lead = leader();
        return BotKpq.lobbyTown(c.getMapId()) && (lead != null || BotWorld.waitsForPq(this)) || lead != null && !(lead.getClient() instanceof BotClient) && lead.getEventInstance() != null;
    }

    /** Ends a trip that would take him out of a party quest or its lobby. From the lobby the way to a leader who is not in a run himself, and where a player sent him, stay open. */
    private void holdInPq() {
        if (travel.active() && inPq()) {
            Character lead = bot.getEventInstance() != null ? null : leader();
            boolean toLead = lead != null && lead.getEventInstance() == null && (lead.getMapId() == travel.dest() || follow.after(travel.dest()));
            if (!toLead && (bot.getEventInstance() != null || !party.sentTo(travel.dest()))) {
                travel.cancel();
            }
        }
    }

    public Character leader() {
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

    void tick() {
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

    private long expiredAt;

    public long chairGoneAt; // when the viewers have seen him off his chair

    public int steps; // counts his steps: a cache of what the other bots do holds for one

    void step() {
        if (bot == null) {
            return;
        }
        steps++;
        Character stored = leader;
        if (stored != null && !stored.isLoggedin()) {
            lead(null); // he stays online and plays on his own
        }
        Character follow = leader();
        if (follow != null && follow.getClient().getChannel() != bot.getClient().getChannel()) {
            changeChannel(follow.getClient().getChannel()); // he follows his leader's channel
        }
        if (!bot.isLoggedin()) {
            quit = true; // tickAll stops him once the pool is done
            return;
        }
        long wall = System.currentTimeMillis();
        if (wall - expiredAt >= 1500) { // a login's three 1.5 s expiry timers, run here: 9,000 fewer tasks in the server's timer queue
            expiredAt = wall;
            bot.expireBuffs();
            bot.expireDiseases();
            bot.expireCooldowns();
        }
        if (!BotNav.ready(bot.getMapId()) && Thread.currentThread().getName().startsWith("bot-tick")) {
            BotNav.request(bot.getMap()); // the graph of a map nobody built yet comes from the nav thread; he stands still until then
            return;
        }
        style = BotStyle.of(bot);
        long now = BotClock.now();
        stats.jumps += body == null ? 0 : body.takeJumps();
        stats.flush(bot, now, () -> mode() + " | " + notes.getOrDefault("plan", "") + " | " + notes.getOrDefault("target", ""));
        if (bot.getLevel() != lastLevel || bot.getJob().getId() != lastJob) {
            if (lastLevel > 0) {
                if (bot.getJob().getId() != lastJob) {
                    BotEvents.emit(bot, BotEvents.Kind.JOB, bot.getJob().getId(), 0, 0, 0);
                }
                if (bot.getLevel() != lastLevel) {
                    BotBuild.spend(bot);
                    boolean whole = levelFrom == lastLevel; // timed from his last level-up, not from login partway through it
                    int mins = whole ? (int) ((now - levelAt) / 60_000) : 0;
                    long expH = whole && now > levelAt ? constants.game.ExpTable.getExpNeededForLevel(lastLevel) * 3_600_000L / (now - levelAt) : 0; // the level he just finished, over the time it took
                    BotEvents.emit(bot, BotEvents.Kind.LEVEL, bot.getLevel(), mins, (int) Math.min(expH, Integer.MAX_VALUE), 0);
                    server.bot.shop.BotPace.level(bot.getId(), bot.getLevel(), mins);
                }
            }
            if (bot.getLevel() != lastLevel) { // a job advance alone does not restart the level's clock
                levelFrom = lastLevel > 0 ? bot.getLevel() : 0;
                levelAt = now;
            }
            lastLevel = bot.getLevel();
            lastJob = bot.getJob().getId();
        }
        mood.tick(bot, now);
        if (!bot.isAlive()) {
            hurt.dead(now);
            return;
        }
        hurt.deadAt = 0;
        MapleMap map = bot.getMap();
        if (map.getId() != strangers.arrivedMap) {
            strangers.arrive(map, now);
        }
        if (!avoid.isEmpty()) {
            strangers.pruneAvoid(now);
        }
        BotMobs.tick(bot, now);
        pet.tick(now);
        BotMegaphone.tick(bot, now);
        Point pos = bot.getPosition();
        BotPhysics.Field field = BotPhysics.forMap(map);
        if (field == null) {
            body = null;
        } else if (body == null || move.bodyMap != map || !pos.equals(move.bodyAt)) {
            BotBody old = body != null && move.bodyMap == map ? body : null;
            body = new BotBody(field, pos.x, pos.y, now);
            body.sendGapMs = BotBody.SEND_MS;
            if (old != null) {
                body.keepViewerQueue(old);
            }
            move.bodyMap = map;
            move.bodyAt = new Point(pos);
            move.route.plan = null;
        }
        move.keys = 0;
        think(map, pos, now);
        if (bot.getMap() != map) { // think warped him: the old body would overwrite his new position with the old map's
            return;
        }
        if (move.keys != 0 || !bot.getPosition().equals(pos) || body != null && (body.busy() || body.phys.hurt() || body.phys.hspeedPxPerSec() != 0 || body.phys.xi() != pos.x || body.phys.yi() != pos.y)) {
            BotChair.stand(bot); // any movement, keyed or not (replayed, knocked back, falling), stands him first: others draw the chair until showChair 0
        }
        if (body != null) {
            body.seated = bot.getChair() >= 1000000; // an item chair the client draws under him; a map seat only shows the pose, so off its exact spot he sat on air
        }
        move.drive(map, now);
        hurt.hazards(map, now);
        heal.regen(map, now);
    }

    public boolean can(BotGate.Action a) {
        return BotGate.can(a, bot::hasDisease) && !(a == BotGate.Action.ATTACK && BotChair.holds(this));
    }

    private void think(MapleMap map, Point pos, long now) {
        brain.expire(now);
        party.tick(now);
        holdInPq();
        heal.drink(map, pos, now);
        rest.judge(now);
        hurt.touch(map, pos, now);
        if (server.bot.shop.BotDeal.owns(this, map, pos, now)) {
            return;
        }
        if (now < swingUntil) {
            return;
        }
        if (notice.tick(map, pos, now)) {
            note("mode", "stops: a player is on his screen");
            return;
        }
        Character pqLead = stay && bot.getEventInstance() != null ? leader() : null;
        if (pqLead != null && pqLead.getEventInstance() == bot.getEventInstance() && pqLead.getMap() != map && !server.bot.party.BotLpq.room(pqLead.getMapId()) && !server.bot.party.BotOpq.room(pqLead.getMapId())) {
            stay = false; // in a party quest a "wait" ends when the leader moves on to the next stage: he goes with the party
            follow.followMapChange(pqLead);
        }
        if (stay) {
            follow.queue.clear();
            engage.returning = false;
            note("mode", "stay");
            return;
        }
        if (server.bot.party.BotKpqLead.tick(this, map, pos, now)) {
            note("mode", "kerning PQ lead");
            return;
        }
        if (server.bot.party.BotHpqLead.tick(this, map, pos, now)) {
            note("mode", "henesys PQ lead");
            return;
        }
        if (server.bot.party.BotLpqLead.RUN.tick(this, map, pos, now)) {
            note("mode", "ludi PQ lead");
            return;
        }
        if (server.bot.party.BotOpq.RUN.tick(this, map, pos, now)) {
            note("mode", "orbis PQ lead");
            return;
        }
        if (BotKpqPuzzle.tick(this, map, pos)) {
            note("mode", "kerning PQ puzzle");
            return;
        }
        if (rest.hang(map, now)) {
            return;
        }
        Character lead = leader();
        if (bot.getEventInstance() == null && follow.mate(lead) && follow.followMap(lead, now)) { // owner: always with his player, a shop run or not
            return;
        }
        Point shopSpot = shopper.tick(bot, lead, now);
        if (shopSpot != null) {
            note("mode", "shop run");
            if (move.inMotion()) {
                return;
            }
            if (server.bot.life.BotTravel.clickable(pos, shopSpot)) { // the shop NPC is on his screen: he clicks it from here
                shopper.arrived(now);
                move.idle(map, pos, shopSpot);
                return;
            }
            if (!move.go(map, pos, shopSpot, 10)) {
                if (!move.noWay) {
                    shopper.arrived(now);
                }
                move.idle(map, pos, shopSpot);
            }
            return;
        }
        solo.job(bot, now); // in town, on a trip or in a party too: not only when he picks his own map
        if (BotWorld.tick(this, map, pos, now)) {
            return;
        }
        if (solo.tick(now)) {
            return;
        }
        if (BotKpq.handOver(this, pos, now) || server.bot.party.BotLpq.tick(this, pos, now) || server.bot.party.BotOpq.tick(this, pos, now) || follow.followMap(lead, now) || BotKpq.tick(this, pos, now) || server.bot.party.BotHpq.tick(this, pos, now) || kpq.waits) {
            return;
        }
        boolean sameMap = lead != null && lead.getMap() == map;
        if (trip.watch(map, pos, now) || trip.rope(map, pos)) {
            return;
        }
        if (move.inMotion()) {
            return;
        }
        if (trip.tick(map, pos, now)) {
            return;
        }
        buff.tick(now);
        if (BotAlly.tick(this, now) || BotSummon.tick(this, now)) {
            return;
        }
        if (rest.resting()) {
            rest.tick(map, pos, now, lead);
            return;
        }
        if (BotNav.of(map) == null && server.bot.move.BotSwim.swimMap(map) && swimFight.tick(map, pos, now, lead, sameMap)) {
            return;
        }
        engage.tick(map, pos, now, lead, sameMap);
    }

    public void mapChanged() {
        farmSpot = null;
        boolean follow = circuit.follow;
        circuit.reset();
        circuit.follow = follow;
        engage.fighting = false;
        engage.returning = false;
    }

    public Item weapon() {
        return bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
    }

    /** One INFO line per change of a decision topic (mode, target, skill, buff, route), prefix [bot], for reading the owner's report from the log. */
    /** Every topic's last note, for a test's failure message. */
    public String notes() {
        return notes.toString();
    }

    public void note(String topic, String msg) {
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

    public String mode() {
        return notes.getOrDefault("mode", "");
    }

    public int attackSpeed(Item w) {
        return BotTiming.speed(BotTiming.weaponSpeed(w == null ? 0 : w.getItemId()), bot.getBuffedValue(BuffStat.BOOSTER), bot.getBuffedValue(BuffStat.SPEED_INFUSION));
    }

    /** First byte of every attack: 1 until his first map change after login, 0 after (v84 client truth log: 150 of 429 attacks 1, the rest 0, flipping at CHANGE_MAP). */
    public int fieldKey() {
        if (bot.getMapId() != keyMap) {
            keyMap = -1;
        }
        return keyMap < 0 ? 0 : 1;
    }
}
