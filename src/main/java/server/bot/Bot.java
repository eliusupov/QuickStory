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
import net.server.world.World;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import server.StatEffect;
import server.TimerManager;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;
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
    private static final Logger log = LoggerFactory.getLogger(Bot.class);
    public static final int BOT_CHAR_ID = 53;
    private static final int BOT_ACCOUNT_ID = 18;

    /** True while the bot is online and `accId` is its account: a real login would put the character in the game twice. */
    public static boolean blocksLogin(int accId) {
        return bot != null && accId == BOT_ACCOUNT_ID;
    }

    private static final int TICK_MS = 16; // the client's frame rate; decisions and physics run per tick
    static final int DELAY_MS = 1000;
    static final int IDLE_MS = 60_000;
    private static final double DARKNESS_HIT = 0.2; // client: darkness lets a line hit with 20% chance, else 0, whatever ACC
    private static final int INVINCIBLE_MS = 1500; // SetDamaged 0x9973cc: push 0x5dc after a hit with damage
    private static final int DEATH_MS = 2000; // he lies this long before pressing OK on the death dialog
    private static final int FARM_RADIUS = 400;
    private static final int ARRIVE_PX = 3; // closest he walks to a mob he cannot yet hit
    private static final int KEEP_TARGET_PX = 200; // another mob must be this much nearer before he switches (client mobs walk up to 175 px/s)
    private static final int KEEP_NEAR_PX = 300; // a target this close is kept whoever else is nearer (mobs mill about; swings at what is in reach happen anyway)
    private static final int LOOT_WAITS_PX = 300; // a mob this close is fought before loot off its path
    private static final int LOOT_DROPS_PX = 150; // ... and a pile he is already walking to is left for a mob this close
    private static int lootId;
    private static boolean lootMode;
    private static long lootModeAt;
    private static final int LOOT_MODE_MS = 800;
    private static final int STUCK_TARGET_MS = 5000;
    private static final int STUCK_FOLLOW_MS = 20_000;
    private static final int FOLLOW_DIST = 60;
    private static final double HOP_CHANCE = 0.12; // share of approaches closed with a jump and an air swing
    private static final int HOP_MIN_PX = 160; // only worth a jump when the mob is this far away
    private static final int REACT_MIN_MS = 150; // human reaction time before the first swing at a new target
    private static final int REACT_SPREAD_MS = 150;
    private static final CloseRangeDamageHandler MELEE_ATTACK = new CloseRangeDamageHandler();
    private static final TakeDamageHandler HURT = new TakeDamageHandler();
    private static final UseItemHandler USE_ITEM = new UseItemHandler();
    private static final SpecialMoveHandler CAST = new SpecialMoveHandler();
    private static final HealOvertimeHandler HEAL = new HealOvertimeHandler();
    private static final ChangeMapHandler CHANGE_MAP = new ChangeMapHandler();

    /** One owner action; data is the raw movement packet body, null for a map change. */
    record Move(long at, int mapId, Point pos, int stance, byte[] data) {
    }

    private static final Queue<Move> queue = new ConcurrentLinkedQueue<>();
    private static volatile Character bot;
    private static volatile Character owner;
    /** Default true: he farms the map himself. Chat (follow / stay / ...) sets false to override until released. */
    public static volatile boolean farm = true;
    private static ScheduledFuture<?> task;

    static java.util.Random rng() {
        java.util.Random r = rng;
        return r != null ? r : ThreadLocalRandom.current();
    }

    private static volatile long ownerHitAt;
    static volatile boolean stay; // set by BotBrain: do not copy the owner's moves
    static volatile Point farmSpot; // set by BotBrain farm_here: fight around this spot, not with the owner
    private static boolean fighting;
    private static boolean returning;
    private static long swingUntil; // body held still (no keys) until a swing or cast animation ends
    private static long engageAt;
    private static int targetId; // the mob he is working on; kept until it is gone or clearly worse than another
    static volatile java.util.Random rng; // tests seed it
    private static long planSeed = rng().nextLong(); // one human-chance roll per swing, not per tick
    private static boolean aloft; // was in the air or on a rope last tick
    private static boolean airSwing; // swing at the top of the current jump, when a mob is in reach by then
    private static int hopRollId; // the target the hop chance was rolled for
    private static boolean hop;
    private static int engaged;
    private static long followUntil;
    private static long progressAt;
    private static long stuckSince;
    private static int progressId;
    private static int bestDist;
    private static int lastPlatform;
    private static final Map<Integer, Long> ignored = new ConcurrentHashMap<>();
    private static long invincibleUntil;
    private static int hazardX, hazardY;
    private static int keyMap;
    private static long deadAt;
    private static long regenAt;
    private static long hpRegenMs;
    private static long mpRegenMs;
    private record Swipe(long due, Monster mob, int attack) {
    }

    private static final Queue<Swipe> swipes = new ConcurrentLinkedQueue<>();
    private static long drinkAt;
    private static int castMp; // MP cost of the last attack he chose
    private static String lastError;
    private static int farmPlatform = -1;
    private static final int REPLAY_QUIET_MS = 300; // after a replayed owner move the body stays out of the way
    private static BotBody body; // null on maps the physics cannot simulate: he only replays the owner's moves
    private static MapleMap bodyMap;
    private static Point bodyAt;
    private static final BotRoute route = new BotRoute(); // hop being crossed
    private static int keys; // held this tick
    private static long replayAt;

    private Bot() {
    }

    /** Returns an error message, or null when the bot is up. */
    public static synchronized String spawn(Character chr) {
        if (bot != null) {
            return "The bot is already running.";
        }
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT loggedin FROM accounts WHERE id = ?")) {
            ps.setInt(1, BOT_ACCOUNT_ID);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || rs.getInt("loggedin") != 0) {
                    return "The bot's account is logged in (or missing).";
                }
            }

            BotClient bc = new BotClient(chr.getClient().getWorld(), chr.getClient().getChannel());
            bc.setAccID(BOT_ACCOUNT_ID);
            Server.getInstance().loadAccountCharacters(bc);
            bot = Character.loadCharFromDB(BOT_CHAR_ID, bc, true);
            queue.clear();
            ownerHitAt = 0;
            owner = chr;
            bc.setPlayer(bot);
            Channel cserv = bc.getChannelServer();
            World wserv = bc.getWorldServer();
            cserv.addPlayer(bot);
            wserv.addPlayer(bot);
            bot.setEnteredChannelWorld();
            bot.changeMap(chr.getMap(), chr.getPosition());
            keyMap = bot.getMapId();
            bot.setMapTransitionComplete();
            bot.buffExpireTask(); // what a real login starts: without them buffs and cooldowns never end
            bot.diseaseExpireTask();
            bot.skillCooldownTask();
            BotBuild.spend(bot);
            task = TimerManager.getInstance().register(Bot::tick, TICK_MS);
            return null;
        } catch (Exception e) {
            despawn();
            return "Bot spawn failed: " + e;
        }
    }

    /** Safe to call any time, any number of times: state is reset first, so a failing disconnect cannot leave a half-dead bot behind. */
    public static synchronized void despawn() {
        Character b = bot;
        if (task != null) {
            task.cancel(false);
        }
        BotMobs.releaseAll();
        bot = null;
        owner = null;
        task = null;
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
        BotFarm.reset();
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

    public static Character bot() {
        return bot;
    }

    static Character owner() {
        return owner;
    }

    public static boolean isOwner(Character chr) {
        return chr == owner;
    }

    /** data is the movement bytes exactly as rebroadcast; the owner's position/stance are already updated. */
    public static void onOwnerMove(Character chr, byte[] data) {
        if (Math.abs(chr.getStance()) >> 1 == 4) { // alert (combat) stance 8/9: do not copy it
            return;
        }
        queue.add(new Move(BotClock.now(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), data));
    }

    public static void onMapChange(Character chr) {
        if (isOwner(chr)) {
            queue.add(new Move(BotClock.now(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), null));
        }
    }

    public static void onOwnerHit(Character chr) {
        if (isOwner(chr)) {
            ownerHitAt = BotClock.now();
        }
    }

    /** The mob's controlling client reported attackN (0-based): the hit is checked when its hit frame lands. */
    public static void onMobAttack(Monster m, int attack) {
        if (bot != null && m.getMap() == bot.getMap()) {
            swipes.add(new Swipe(BotClock.now() + BotHit.delay(m, attack), m, attack));
        }
    }

    /** Auto-accepts the party invite the owner just sent. */
    public static void acceptPartyInvite(Character invited, int partyId) {
        InviteCoordinator.answerInvite(InviteType.PARTY, invited.getId(), partyId, true);
        Party.joinParty(invited, partyId, false);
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

    private static synchronized void tick() {
        try {
            step();
        } catch (Exception e) {
            if (!String.valueOf(e).equals(lastError)) {
                lastError = String.valueOf(e);
                log.error("Bot tick failed", e);
            }
        }
    }

    private static void step() {
        if (bot == null) {
            return;
        }
        if (!bot.isLoggedin() || !owner.isLoggedin() || owner.getClient().getChannel() != bot.getClient().getChannel()) {
            despawn();
            return;
        }
        long now = BotClock.now();
        if (!bot.isAlive()) {
            if (deadAt == 0) {
                deadAt = now;
                BotMobs.releaseAll();
                owner.dropMessage(5, "Your bot died.");
            } else if (now - deadAt >= DEATH_MS) {
                respawn();
            }
            return;
        }
        deadAt = 0;
        MapleMap map = bot.getMap();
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
        drive(map, now);
        hazards(map, now);
        regen(map, now);
    }

    private static boolean can(BotGate.Action a) {
        return BotGate.can(a, bot::hasDisease);
    }

    /** The death dialog's OK: the client asks to change map to the return map and the server revives him there (EXP loss and buffs are the server's). */
    private static void respawn() {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(1);
        o.writeInt(bot.getMap().getReturnMapId());
        o.writeString("");
        o.writeByte(0);
        o.writeByte(0);
        o.writeByte(0);
        CHANGE_MAP.handlePacket(in(o), bot.getClient());
        bot.setMapTransitionComplete();
        deadAt = 0;
        invincibleUntil = 0;
        swipes.clear();
        onMapChange(owner);
    }

    /** The client's recovery (v84 TryRecovery): the HP timer only runs while he stands still and is hurt, the MP timer runs in any pose (owner truth: MP ticks every 10 s while walking or hanging on a rope); stunned freezes both. At the interval HEAL_OVER_TIME goes through the real handler. */
    private static void regen(MapleMap map, long now) {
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
            hp = BotRegen.hp(BotRegen.hpBonus(lvl), map.getRecovery());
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
    private static void hazards(MapleMap map, long now) {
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
    private static void drive(MapleMap map, long now) {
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
        if (move != null) {
            map.broadcastMessage(bot, PacketCreator.movePlayer(bot.getId(), in(move), move.length), false);
        }
        if (body.phys.fellOut()) { // like the client: back to the map's return point
            bot.changeMap(map.getReturnMap());
            bot.setMapTransitionComplete();
            onMapChange(owner);
        }
    }

    private static void think(MapleMap map, Point pos, long now) {
        drink(map, pos, now);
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
        Point shopSpot = BotShop.tick(bot, owner, now);
        if (shopSpot != null) {
            note("mode", "shop run");
            if (inMotion()) {
                return;
            }
            if (!go(map, pos, shopSpot, 10)) {
                BotShop.arrived(now);
                idle(map, pos, shopSpot);
            }
            return;
        }
        if (followMap(now)) {
            return;
        }
        boolean sameMap = owner.getMap() == map;
        if (inMotion()) {
            return;
        }
        buff(now);
        if (bot.getHp() < BotPotion.hpLine(bot.getJob().getId(), bot.getCurrentMaxHp(), 0) && BotShop.count(BotShop.uses(bot), BotShop.Kind.HP) == 0) {
            queue.removeIf(m -> m.data() != null); // out of HP potions and low: stand still and let the natural regen work
            returning = false;
            note("mode", "rest: low HP, no potions");
            return;
        }
        boolean here = sameMap || farmSpot != null;
        boolean ready = BotNav.of(map) != null && now >= followUntil;
        boolean recent = ready && here && (farm || farmSpot != null || now - ownerHitAt < IDLE_MS);
        if (recent && awayFromSpot(BotNav.of(map), pos, farmSpot)) {
            note("mode", "travel to farm spot");
            if (go(map, pos, farmSpot, FOLLOW_DIST)) {
                return;
            }
        }
        Monster mob = recent ? target(map, pos) : null;
        MapItem loot = recent && fighting ? nearestLoot(map, pos) : null;
        if (recent && farmSpot == null && mob == null && loot == null && BotFarm.active()) { // circuit: nothing to fight here yet
            Point trip = BotFarm.travel();
            Swing onTheWay = trip == null || BotFarm.leaving() ? null : swing(map, pos, null);
            if (onTheWay != null) {
                mob = onTheWay.mobs().get(0);
            } else {
                note("mode", trip == null ? "farm: wait on platform" : "farm: travel to next platform");
                returning = false;
                if (trip == null || go(map, pos, trip, FOLLOW_DIST)) {
                    return;
                }
                BotFarm.blocked();
            }
        }
        if (fighting(now, farm || farmSpot != null ? now : ownerHitAt, here, mob != null || loot != null)) {
            if (!fighting) {
                progressAt = stuckSince = now;
            }
            fighting = true;
            note("mode", "fight");
            queue.removeIf(m -> m.data() != null); // owner's walking is not replayed after a fight
            fight(map, pos, now, mob, loot);
            return;
        }
        if (fighting) {
            fighting = false;
            returning = here;
        }
        if (returning && here) {
            note("mode", "return to " + (farmSpot != null ? "farm spot" : "owner"));
            queue.clear();
            Point op = farmSpot != null ? farmSpot : owner.getPosition();
            if (go(map, pos, op, FOLLOW_DIST)) {
                return;
            }
            idle(map, pos, op);
            returning = false;
            return;
        }
        returning = false;
        note("mode", farmSpot != null ? "hold farm spot" : "follow owner");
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
    private static boolean followMap(long now) {
        Move m = dueMapChange(queue, now);
        if (m == null) {
            return false;
        }
        replayAt = now;
        MapleMap dest = owner.getMap().getId() == m.mapId() ? owner.getMap()
                : bot.getClient().getChannelServer().getMapFactory().getMap(m.mapId());
        bot.changeMap(dest, m.pos());
        bot.setMapTransitionComplete();
        farmSpot = null;
        boolean follow = BotFarm.follow;
        BotFarm.reset();
        BotFarm.follow = follow;
        fighting = false;
        returning = false;
        return true;
    }

    /** What one swing hits: skill (0 = basic attack), its effect, the mobs in its box, the side it faces. */
    record Swing(int skill, StatEffect fx, List<Monster> mobs, boolean left) {
    }

    private static Item weapon() {
        return bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
    }

    private static boolean farmable(Monster m) {
        return m.isAlive() && !m.getStats().isFriendly() && !m.isBoss() && m.getExp() > 0 && BotFight.mob(m.getId())[1] == 0
                && m.getLevel() <= bot.getLevel() + 10 && ignored.getOrDefault(m.getObjectId(), 0L) <= BotClock.now()
                && (farmSpot == null || Math.abs(m.getPosition().x - farmSpot.x) <= FARM_RADIUS);
    }

    private static List<Monster> inBox(MapleMap map, Rectangle box, Point pos, int cap) {
        List<Monster> out = new ArrayList<>();
        for (MapObject o : map.getMapObjectsInRect(box, List.of(MapObjectType.MONSTER))) {
            if (o instanceof Monster m && farmable(m)) {
                out.add(m);
            }
        }
        out.sort(Comparator.comparingInt(m -> Math.abs(m.getPosition().x - pos.x)));
        return out.subList(0, Math.min(cap, out.size()));
    }

    /** Best attack from here by expected value (damage per second, MP/HP priced in mesos; see BotFight.pick), or null when nothing is in reach. */
    private static Swing swing(MapleMap map, Point pos, Boolean left) {
        Item w = weapon();
        int wid = w == null ? 0 : w.getItemId();
        BotFight.Attacker a = BotFight.attacker(bot, wid, attackSpeed(w), BotShop.mesoPerPoint(bot, BotShop.Kind.MP), BotShop.mesoPerPoint(bot, BotShop.Kind.HP));
        return swing(bot, pos, BotFight.weapon(wid), a, (box, cap) -> inBox(map, box, pos, cap), BotFight.HUMAN_CHANCE, new java.util.Random(planSeed), left);
    }

    /** The attack effect of `sk` when he can throw it now (sealed, MP, HP cost, cooldown), else null; `why` hears the resource that is missing. */
    static StatEffect attackEffect(Character chr, Skill sk, Consumer<String> why) {
        int lv = chr.getSkillLevel(sk);
        StatEffect e = lv > 0 && !beginnerOnly(chr, sk.getId()) && BotFight.melee(sk.getId()) ? sk.getEffect(lv) : null;
        if (e == null || e.getDamage() <= 0 || e.getAttackCount() <= 0 || !e.getStatups().isEmpty() || e.getHp() > 0) {
            return null;
        }
        String no = chr.hasDisease(Disease.SEAL) ? "sealed" : chr.skillIsCooling(sk.getId()) ? "cooling down"
                : chr.getMp() < e.getMpCon() ? "no MP (need " + e.getMpCon() + ", have " + chr.getMp() + ")"
                : e.getHpCon() > 0 && low(chr.getHp() - e.getHpCon(), chr.getCurrentMaxHp(), 30) ? "no HP (cost " + e.getHpCon() + ")" : null;
        if (no != null) {
            why.accept("skill " + sk.getId() + " skipped: " + no);
            return null;
        }
        return e;
    }

    /** Melee skills reach as far as the weapon swing unless Skill.wz gives a box. */
    static Swing swing(Character chr, Point pos, int[] wp, BotFight.Attacker a, BiFunction<Rectangle, Integer, List<Monster>> inBox, double human, java.util.Random rnd, Boolean side) {
        List<Swing> swings = new ArrayList<>();
        List<BotFight.Cand> cands = new ArrayList<>();
        List<StatEffect> fx = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        boolean skills = BotGate.can(BotGate.Action.SKILL, chr::hasDisease);
        for (Skill sk : skills ? new ArrayList<>(chr.getSkills().keySet()) : List.<Skill>of()) {
            StatEffect e = attackEffect(chr, sk, skipped::add);
            if (e != null) {
                fx.add(e);
                ids.add(sk.getId());
            }
        }
        if (!skipped.isEmpty()) {
            note("skill-skip", String.join("; ", skipped));
        }
        for (boolean left : side == null ? new boolean[]{true, false} : new boolean[]{side}) {
            List<Monster> hit = inBox.apply(BotFight.box(pos, left, new Point(wp[1], wp[2]), new Point(wp[3], wp[4])), 1);
            swings.add(new Swing(0, null, hit, left));
            cands.add(BotFight.cand(a, hit, 0, 100, 1, 0, 0));
            for (int i = 0; i < fx.size(); i++) {
                StatEffect e = fx.get(i);
                Point lt = e.getLt() != null ? e.getLt() : new Point(wp[1], wp[2]);
                Point rb = e.getLt() != null ? e.getRb() : new Point(wp[3], wp[4]);
                hit = inBox.apply(BotFight.box(pos, left, lt, rb), Math.max(1, e.getMobCount()));
                swings.add(new Swing(ids.get(i), e, hit, left));
                cands.add(BotFight.cand(a, hit, ids.get(i), e.getDamage(), e.getAttackCount(), e.getMpCon(), e.getHpCon()));
            }
        }
        int pick = BotFight.pick(cands, human, rnd);
        return pick < 0 ? null : swings.get(pick);
    }

    private static void fight(MapleMap map, Point pos, long now, Monster mob, MapItem loot) {
        // a mob within the box's 10 px margin (BotFight.box) is hit facing either way: no turn for a ground mob's ~11 px 90 ms steps
        Swing sw = BotFarm.leaving() ? null : swing(map, pos, mob == null || body == null ? null : Math.abs(mob.getPosition().x - pos.x) <= 10 ? (Boolean) !body.phys.facingRight() : mob.getPosition().x < pos.x);
        boolean acted = false;
        int id;
        Point goal;
        if (sw != null) {
            castMp = sw.fx() == null ? 0 : sw.fx().getMpCon();
            id = sw.mobs().get(0).getObjectId();
            note("plan", (sw.skill() == 0 ? "basic attack" : "skill " + sw.skill()) + " on " + sw.mobs().size() + " mob(s), facing " + (sw.left() ? "left" : "right"));
            goal = sw.mobs().get(0).getPosition();
            boolean facing = body != null && body.phys.state() == BotPhysics.STAND && body.phys.facingRight() != sw.left() // stood and turned on an earlier tick
                    && can(BotGate.Action.ATTACK);
            idle(map, pos, new Point(pos.x + (sw.left() ? -1 : 1), pos.y));
            if (sw.mobs().stream().noneMatch(m -> m.getObjectId() == engaged)) {
                engaged = id;
                engageAt = now + REACT_MIN_MS + (long) (rng().nextDouble() * REACT_SPREAD_MS);
            }
            if (facing && now >= engageAt) {
                attack(sw);
                acted = true;
            }
        } else if (loot != null && lootMode(now, lootFirst(pos, mob, loot.getPosition(), loot.getObjectId() == lootId))) {
            id = loot.getObjectId();
            note("target", "loot " + id);
            lootId = id;
            goal = loot.getPosition();
            if (!walk(map, pos, goal, 10)) {
                bot.pickupItem(loot);
                acted = true;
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
                hop = rng().nextDouble() < HOP_CHANCE;
            }
            if (!go(map, pos, goal, Math.max(20, -BotFight.weapon(w == null ? 0 : w.getItemId())[1] - 20))) {
                // no swing reaches it from here (sw is null): on his own platform, close in until one does (mob on a lower step, body out of the box)
                if (!(BotNav.of(map).platformAt(goal) == BotNav.of(map).platformAt(pos) && walk(map, pos, goal, ARRIVE_PX))) {
                    idle(map, pos, goal);
                }
            } else if (hop && Math.abs(goal.x - pos.x) > HOP_MIN_PX && BotNav.of(map).platformAt(goal) == BotNav.of(map).platformAt(pos) && can(BotGate.Action.JUMP)) { // an air swing needs the mob on his own platform
                hop = false;
                airSwing = true;
                jump();
            }
        }
        stuck(id, pos, goal, acted, now);
    }

    /** Loot or mob: a change of mind sticks for LOOT_MODE_MS, so a mob crossing the line does not turn him back and forth. */
    private static boolean lootMode(long now, boolean want) {
        if (want != lootMode && (now - lootModeAt >= LOOT_MODE_MS || now < lootModeAt)) {
            lootMode = want;
            lootModeAt = now;
        }
        return lootMode;
    }

    /** Mobs first: loot waits while a mob is near, unless it lies on the way to that mob (a player loots in passing and when clear). A pile he already walks to is dropped only once a mob is really close (no flicker at the line). */
    static boolean lootFirst(Point pos, Monster mob, Point loot, boolean walking) {
        if (mob == null) {
            return true;
        }
        int mx = mob.getPosition().x;
        return Math.abs(mx - pos.x) > (walking ? LOOT_DROPS_PX : LOOT_WAITS_PX) || loot.x >= Math.min(pos.x, mx) && loot.x <= Math.max(pos.x, mx);
    }

    /** No progress toward the current target for 5 s: drop it for a while; for 20 s: give up fighting and follow. */
    private static void stuck(int id, Point pos, Point goal, boolean acted, long now) {
        int dist = Math.abs(goal.x - pos.x) + Math.abs(goal.y - pos.y);
        int plat = BotNav.of(bot.getMap()).platformAt(pos);
        if (id != progressId || plat != lastPlatform) {
            progressId = id;
            lastPlatform = plat;
            bestDist = dist;
            progressAt = now;
        }
        if (acted || dist < bestDist - 5) {
            bestDist = Math.min(bestDist, dist);
            progressAt = stuckSince = now;
        } else if (now - stuckSince > STUCK_FOLLOW_MS) {
            followUntil = now + 60_000;
            progressAt = stuckSince = now;
        } else if (now - progressAt > STUCK_TARGET_MS) {
            ignored.put(id, now + 30_000);
            progressAt = now;
        }
    }

    /** Keeps his learned buff skills up through the real skill-use handler, without dipping MP below the potion line. */
    private static void buff(long now) {
        if (!can(BotGate.Action.SKILL)) {
            return;
        }
        Skill sk = nextBuff(bot, id -> buffRetryAt.getOrDefault(id, 0L) > now, why -> note("buff", why));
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
        log.info("[bot] buff: cast skill {} lv{}{}", sk.getId(), lv, up ? " ok" : " had no effect, retry in 30s"); // every cast, never deduplicated
        if (!up) {
            buffRetryAt.put(sk.getId(), now + 30_000);
        }
        Item w = weapon();
        BotTiming.Move mv = BotTiming.cast(sk.getId(), w == null ? 0 : w.getItemId(), bot.getLevel(), attackSpeed(w));
        swingUntil = mv == null ? 0 : now + mv.totalMs();
    }

    /** Beginner skills (Recovery, Three Snails, ...) are for beginners; Nimble Feet is everyone's speed buff. */
    static boolean beginnerOnly(Character chr, int skillId) {
        int base = skillId % 10_000_000;
        return base / 10_000 == 0 && base != 1002 && chr.getJob() != null && chr.getJob().getId() % 1000 != 0;
    }

    /** First learned self-buff (duration and buff stats in its data, any class) that is not up and that he can pay for without dipping under the potion line. */
    static Skill nextBuff(Character chr, IntPredicate skipped, Consumer<String> why) {
        for (Skill sk : new ArrayList<>(chr.getSkills().keySet())) {
            int lv = chr.getSkillLevel(sk);
            StatEffect e = lv > 0 ? sk.getEffect(lv) : null;
            if (e == null || beginnerOnly(chr, sk.getId()) || e.getDuration() <= 0 || e.getStatups().isEmpty() || e.isMonsterRiding() || chr.hasBuffFromSourceid(sk.getId())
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

    private static final Map<String, String> notes = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> buffRetryAt = new ConcurrentHashMap<>();

    /** One INFO line per change of a decision topic (mode, target, skill, buff, route), prefix [bot], for reading the owner's report from the log. */
    static void note(String topic, String msg) {
        if (!msg.equals(notes.put(topic, msg))) {
            log.info("[bot] {}: {}", topic, msg);
        }
    }

    private static int attackSpeed(Item w) {
        return BotTiming.speed(BotTiming.weaponSpeed(w == null ? 0 : w.getItemId()), bot.getBuffedValue(BuffStat.BOOSTER));
    }

    /** One swing through the real close-range handler: per line a hit roll against the mob's avoid, else MISS (0). Holds the body for the swing's WZ duration. */
    private static void attack(Swing sw) {
        if (!can(BotGate.Action.ATTACK) || !swung(BotClock.now(), swingUntil)) {
            return;
        }
        StatEffect fx = sw.fx();
        int lines = fx == null ? 1 : Math.max(1, fx.getAttackCount());
        int pct = fx == null ? 100 : fx.getDamage();
        Item w = weapon();
        int wid = w == null ? 0 : w.getItemId();
        int speed = attackSpeed(w);
        BotFight.Attacker att = BotFight.attacker(bot, wid, speed, 0, 0);
        BotTiming.Move mv = BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, rng().nextDouble());
        if (mv.code() < 0) {
            note("skill", "no action data for skill " + sw.skill() + ", using the weapon stance");
            mv = BotTiming.move(0, wid, bot.getLevel(), speed, false, rng().nextDouble());
        }
        List<BotPackets.Hit> hits = new ArrayList<>();
        for (Monster mob : sw.mobs()) {
            int gap = mob.getLevel() - bot.getLevel();
            double chance = BotFight.hitChance(att.acc(), BotFight.mob(mob.getId())[0], gap);
            int pdd = mob.getStats().getPDDamage();
            double mult = BotFight.mult(wid, mv.code(), att.mult());
            int[] damage = new int[lines];
            for (int i = 0; i < lines; i++) {
                damage[i] = rng().nextDouble() < lineChance(bot.hasDisease(Disease.DARKNESS), chance)
                        ? BotFight.damage(att, mult, gap, pdd, pct, rng().nextInt(BotFight.ROLL), rng().nextInt(BotFight.ROLL)) : 0;
            }
            int n = mob.getStats().hitAnimations();
            hits.add(new BotPackets.Hit(mob.getObjectId(), mob.getPosition(), mv.hitMs(), damage, n <= 0 ? 0xFF : 6 + rng().nextInt(n),
                    BotPackets.foreAction(mob.getStance(), mob.getStats().getFixedStance() != 0), 0, 0));
        }
        int option = bot.getBuffedValue(BuffStat.SHADOWPARTNER) != null ? 8 : 0;
        List<Monster> led = sw.mobs().stream().filter(BotMobs::drives).toList(); // a hit that hands him the lead moves nothing yet: his client is not the controller
        MELEE_ATTACK.handlePacket(BotPackets.in(BotPackets.closeRange(
                new BotPackets.Attack(sw.skill(), 0, option, mv.code(), sw.left(), speed, fieldKey(), hits))), bot.getClient());
        long now = BotClock.now();
        for (BotPackets.Hit h : hits) {
            Monster m = led.stream().filter(l -> l.getObjectId() == h.oid()).findFirst().orElse(null);
            if (m != null && java.util.Arrays.stream(h.damage()).sum() > 0) {
                BotMobs.hit(m, h.hitAction(), bot.getPosition().x, java.util.Arrays.stream(h.damage()).max().getAsInt(),
                        BotMobs.kind(sw.skill(), wid, rng()), now);
            }
        }
        swingUntil = now + mv.totalMs();
        if (body != null) {
            body.alert(now);
        }
        planSeed = rng().nextLong();
        log.info("[bot] skill: {} on {} mob(s), facing {}, {} ms", sw.skill() == 0 ? "basic attack" : "skill " + sw.skill(), sw.mobs().size(), sw.left() ? "left" : "right", mv.totalMs());
    }

    /** First byte of every attack: 1 until his first map change after login, 0 after (v84 client truth log: 150 of 429 attacks 1, the rest 0, flipping at CHANGE_MAP). */
    private static int fieldKey() {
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
    private static void touch(MapleMap map, Point pos, long now) {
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
        if (miss) {
            return;
        }
        invincibleUntil = now + INVINCIBLE_MS;
        if (body != null && !standsFirm()) {
            int v = bot.getBuffedValue(BuffStat.POWERGUARD) != null ? 200 : 270;
            body.knocked(knockedLeft ? -v : v, -v);
        }
    }

    /** Power Stance: SetDamaged 0x996d2f rolls rand % 100 against the stance percent; below it he takes the damage without the knockback. */
    private static boolean standsFirm() {
        Integer stance = bot.getBuffedValue(BuffStat.STANCE);
        return stance != null && rng().nextInt(100) < Math.min(100, stance);
    }

    private static BotHit.Body body() {
        return new BotHit.Body(bot.getLevel(), bot.getJob().getId(), bot.getTotalStr(), bot.getTotalDex(), bot.getTotalInt(), bot.getTotalLuk());
    }

    /** Class base avoid (BotFight.baseAvoid, v84 client) + worn avoid + AVOID buff. */
    private static double avoid() {
        double sum = BotFight.baseAvoid(bot.getJob().getId(), bot.getTotalDex(), bot.getTotalLuk()) + buff(BuffStat.AVOID);
        for (Item it : bot.getInventory(InventoryType.EQUIPPED)) {
            if (it instanceof Equip e) {
                sum += e.getAvoid();
            }
        }
        return sum;
    }

    /** Worn weapon / magic defense plus the WDEF / MDEF buff (Iron Body etc.). Power Guard, Magic Guard etc. are applied by TakeDamageHandler. */
    private static int defense(boolean magic) {
        int sum = buff(magic ? BuffStat.MDEF : BuffStat.WDEF);
        for (Item it : bot.getInventory(InventoryType.EQUIPPED)) {
            if (it instanceof Equip e) {
                sum += magic ? e.getMdef() : e.getWdef();
            }
        }
        return sum;
    }

    private static int buff(BuffStat stat) {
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
    private static void drink(MapleMap map, Point pos, long now) {
        if (now < drinkAt) {
            return;
        }
        int maxHp = bot.getCurrentMaxHp();
        int maxMp = bot.getCurrentMaxMp();
        int hit = BotPotion.strongestHit(fought(map, pos), defense(false), defense(true), BotHit.standardPdd(bot.getJob().getId(), bot.getLevel()), body());
        boolean needHp = bot.getHp() < BotPotion.hpLine(bot.getJob().getId(), maxHp, hit);
        boolean needMp = bot.getMp() < BotPotion.mpLine(castMp, maxMp);
        if (!needHp && !needMp) {
            return;
        }
        Inventory inv = bot.getInventory(InventoryType.USE);
        List<BotPotion.Cand> have = new ArrayList<>();
        for (short s = 1; s <= inv.getSlotLimit(); s++) {
            Item it = inv.getItem(s);
            StatEffect e = it == null ? null : BotShop.effect(it.getItemId());
            if (e != null && (e.getHp() > 0 || e.getHpRate() > 0 || e.getMp() > 0 || e.getMpRate() > 0)) {
                have.add(BotPotion.cand(s, e, maxHp, maxMp));
            }
        }
        BotPotion.Cand c = BotPotion.pick(have, needHp, needMp, maxHp - bot.getHp(), maxMp - bot.getMp());
        if (c != null) {
            OutPacket o = new ByteBufOutPacket();
            o.writeInt(0);
            o.writeShort(c.slot());
            o.writeInt(inv.getItem(c.slot()).getItemId());
            USE_ITEM.handlePacket(in(o), bot.getClient());
            BotShop.drank(c.hp(), c.mp());
            drinkAt = now + BotPotion.cooldownMs(rng());
        }
    }

    /** Nearest mob on the platform to farm: sticks to one until it is empty, then the busiest reachable one. */
    private static Monster target(MapleMap map, Point pos) {
        BotFarm.off();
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
        if (farmSpot != null) { // a given spot is farmed where it is: nothing on its platform means he waits there, not that he wanders off
            return keep(nearest(byPlatform.getOrDefault(nav.platformAt(farmSpot), List.of()), pos, targetId));
        }
        int dest = BotFarm.follow ? -1 : BotFarm.dest(nav, map, here, byPlatform.keySet(), BotClock.now());
        if (dest >= 0) {
            return keep(nearest(byPlatform.getOrDefault(dest, List.of()), pos, targetId));
        }
        if (!byPlatform.containsKey(farmPlatform)) {
            farmPlatform = -1;
            for (int p : byPlatform.keySet()) {
                if (farmPlatform < 0 || byPlatform.get(p).size() > byPlatform.get(farmPlatform).size()) {
                    farmPlatform = p;
                }
            }
        }
        return keep(nearest(byPlatform.getOrDefault(farmPlatform, List.of()), pos, targetId));
    }

    private static Monster keep(Monster m) {
        targetId = m == null ? 0 : m.getObjectId();
        return m;
    }

    /** The nearest mob, but the current one (`keep` = its object id) stays while it chases him, while he loots, or while it is within KEEP_NEAR_PX or KEEP_TARGET_PX of the nearest. */
    static Monster nearest(List<Monster> ms, Point pos, int keep) {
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
        return current != null && (current.isBotDriven() || lootId != 0 || Math.abs(current.getPosition().x - pos.x) <= Math.max(KEEP_NEAR_PX, Math.abs(best.getPosition().x - pos.x) + KEEP_TARGET_PX)) ? current : best;
    }

    /** A farm spot on another platform that he can reach: he goes there before fighting anything. */
    static boolean awayFromSpot(BotNav nav, Point pos, Point spot) {
        int here = nav == null || spot == null ? -1 : nav.platformAt(pos);
        int dest = here < 0 ? -1 : nav.platformAt(spot);
        return dest >= 0 && dest != here && nav.bfs(here).containsKey(dest);
    }

    private static MapItem nearestLoot(MapleMap map, Point pos) {
        MapItem best = null;
        for (MapObject o : map.getMapObjectsInRange(pos, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.canBePickedBy(bot)
                    && ignored.getOrDefault(it.getObjectId(), 0L) <= BotClock.now()
                    && (it.getMeso() > 0 || InventoryManipulator.checkSpace(bot.getClient(), it.getItemId(), it.getItem().getQuantity(), ""))
                    && (best == null || Math.abs(it.getPosition().x - pos.x) < Math.abs(best.getPosition().x - pos.x))
                    && BotNav.of(map).platformAt(pos) == BotNav.of(map).platformAt(it.getPosition())) {
                best = it;
            }
        }
        return best;
    }

    /** Holds the keys of the hop in progress while he is in the air or on a rope; true when that took this tick. */
    private static boolean inMotion() {
        if (body == null || !body.busy()) {
            airSwing = false;
            if (aloft) { // landed: the hop is over, its air steering must not turn him again after a knockback or the next jump
                aloft = false;
                route.plan = null;
            }
            return false;
        }
        aloft = true;
        if (airSwing && !body.phys.climbing() && body.phys.vspeedPxPerSec() > -200) {
            Swing sw = swing(bot.getMap(), bot.getPosition(), !body.phys.facingRight());
            if (sw != null) {
                attack(sw);
                airSwing = false;
            }
        }
        keys |= route.busy(BotNav.of(bot.getMap()), body);
        return true;
    }

    /** Holds a direction key toward `to`; false when already within `stop` px (or no body). */
    private static boolean walk(MapleMap map, Point pos, Point to, int stop) {
        int dx = to.x - pos.x;
        if (body == null || Math.abs(dx) <= stop) {
            return false;
        }
        keys |= dx < 0 ? BotPhysics.LEFT : BotPhysics.RIGHT;
        return true;
    }

    /** Keys toward `to`, across platforms when needed; false when within `stop` px or no way there. */
    private static boolean go(MapleMap map, Point pos, Point to, int stop) {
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
            note("route", "no route from platform " + from + " to " + dest);
            return false;
        }
        keys |= k;
        return true;
    }

    private static void jump() {
        keys |= BotPhysics.JUMP;
        route.plan = null;
    }

    /** Stands still, turning toward `toward` with a direction key when he faces the other way. */
    private static void idle(MapleMap map, Point pos, Point toward) {
        if (body != null && toward.x != pos.x && body.phys.facingRight() == toward.x < pos.x) {
            keys |= toward.x < pos.x ? BotPhysics.LEFT : BotPhysics.RIGHT;
        }
    }

    private static InPacket in(byte[] b) {
        return new ByteBufInPacket(Unpooled.wrappedBuffer(b));
    }

    private static InPacket in(OutPacket o) {
        return in(o.getBytes());
    }
}
