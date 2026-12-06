package server.bot;

import client.Character;
import client.SkillFactory;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.ByteBufOutPacket;
import net.packet.InPacket;
import net.packet.OutPacket;
import net.server.channel.Channel;
import net.server.channel.handlers.CloseRangeDamageHandler;
import net.server.channel.handlers.TakeDamageHandler;
import net.server.channel.handlers.UseItemHandler;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import net.server.world.Party;
import net.server.world.World;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import server.ItemInformationProvider;
import server.StatEffect;
import server.TimerManager;
import server.life.Monster;
import server.maps.Foothold;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;
import tools.DatabaseConnection;
import tools.PacketCreator;

import java.awt.Point;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ScheduledFuture;

public final class Bot {
    public static final int BOT_CHAR_ID = 53;
    private static final int BOT_ACCOUNT_ID = 18;
    private static final int TICK_MS = 50;
    static final int DELAY_MS = 1000;
    static final int IDLE_MS = 60_000;
    private static final int ATTACK_MS = 600;
    private static final int HURT_MS = 2000;
    private static final int STEP = 6; // px per tick = 120 px/s, about the base walk speed
    private static final int MELEE = 60;
    private static final int FOLLOW_DIST = 60;
    private static final int TOUCH = 40;
    private static final int[] ATTACKS = {1001004, 1001005}; // Power Strike, Slash Blast: the class-specific part
    private static final CloseRangeDamageHandler MELEE_ATTACK = new CloseRangeDamageHandler();
    private static final TakeDamageHandler HURT = new TakeDamageHandler();
    private static final UseItemHandler USE_ITEM = new UseItemHandler();

    /** One owner action; data is the raw movement packet body, null for a map change. */
    record Move(long at, int mapId, Point pos, int stance, byte[] data) {
    }

    private static final Queue<Move> queue = new ConcurrentLinkedQueue<>();
    private static volatile Character bot;
    private static volatile Character owner;
    /** Default true: he farms the map himself. Chat (follow / stay / ...) sets false to override until released. */
    public static volatile boolean farm = true;
    private static ScheduledFuture<?> task;
    private static volatile long ownerHitAt;
    static volatile boolean stay; // set by BotBrain: do not copy the owner's moves
    static volatile boolean farmHere; // set by BotBrain: fight around the current spot (for the fight code to read)
    private static boolean fighting;
    private static boolean returning;
    private static long attackAt;
    private static long hurtUntil;
    private static long drinkAt;
    private static int farmPlatform = -1;
    private static final int AIR = 1;
    private static final int CLIMB = 2;
    private static int motion; // 0 on the ground
    private static double mx;
    private static double my;
    private static double mvx;
    private static double mvy;
    private static int dropY = Integer.MIN_VALUE; // a down-jump may not land again until this far below
    private static int climbTo;
    private static int climbStance;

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
            bot.setMapTransitionComplete();
            BotBuild.spend(bot);
            task = TimerManager.getInstance().register(Bot::tick, TICK_MS);
            return null;
        } catch (Exception e) {
            despawn();
            return "Bot spawn failed: " + e;
        }
    }

    public static synchronized void despawn() {
        if (task != null) {
            task.cancel(false);
        }
        if (bot != null) {
            bot.getClient().forceDisconnect();
        }
        bot = null;
        owner = null;
        task = null;
        fighting = false;
        returning = false;
        stay = false;
        farmHere = false;
        motion = 0;
        farmPlatform = -1;
        queue.clear();
    }

    static Character bot() {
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
        int action = Math.abs(chr.getStance()) >> 1;
        if (action >= 9 && action <= 29) { // swing/stab/shoot actions: do not copy owner's combat stances
            return;
        }
        queue.add(new Move(System.currentTimeMillis(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), data));
    }

    public static void onMapChange(Character chr) {
        if (isOwner(chr)) {
            queue.add(new Move(System.currentTimeMillis(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), null));
        }
    }

    public static void onOwnerHit(Character chr) {
        if (isOwner(chr)) {
            ownerHitAt = System.currentTimeMillis();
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
        if (bot == null) {
            return;
        }
        if (!bot.isLoggedin() || !owner.isLoggedin() || owner.getClient().getChannel() != bot.getClient().getChannel()) {
            despawn();
            return;
        }
        if (!bot.isAlive()) {
            owner.dropMessage(5, "Your bot died.");
            despawn();
            return;
        }
        long now = System.currentTimeMillis();
        MapleMap map = bot.getMap();
        Point pos = bot.getPosition();
        drink(now);
        touch(map, pos, now);
        if (BotShop.tick(bot, owner, now)) {
            return;
        }
        boolean sameMap = owner.getMap() == map;
        if (motion != 0) {
            moveStep(map);
            return;
        }
        boolean recent = sameMap && (farm || now - ownerHitAt < IDLE_MS);
        Monster mob = recent ? target(map, pos) : null;
        MapItem loot = recent && fighting ? nearestLoot(map, pos) : null;
        if (fighting(now, farm ? now : ownerHitAt, sameMap, mob != null || loot != null)) {
            fighting = true;
            queue.removeIf(m -> m.data() != null); // owner's walking is not replayed after a fight
            fight(map, pos, now, mob, loot);
            return;
        }
        if (fighting) {
            fighting = false;
            returning = sameMap;
        }
        if (stay) {
            queue.clear();
            returning = false;
            return;
        }
        if (returning && sameMap) {
            queue.clear();
            Point op = owner.getPosition();
            if (go(map, pos, op, FOLLOW_DIST)) {
                return;
            }
            idle(map, pos, op);
            returning = false;
            return;
        }
        returning = false;
        Move m;
        while ((m = pollDue(queue, now)) != null) {
            if (m.data() == null) {
                bot.changeMap(bot.getClient().getChannelServer().getMapFactory().getMap(m.mapId()), m.pos());
                bot.setMapTransitionComplete();
            } else if (m.mapId() == bot.getMapId()) {
                bot.setStance(m.stance());
                map.movePlayer(bot, m.pos());
                map.broadcastMessage(bot, PacketCreator.movePlayer(bot.getId(),
                        new ByteBufInPacket(Unpooled.wrappedBuffer(m.data())), m.data().length), false);
            }
        }
    }

    private static void fight(MapleMap map, Point pos, long now, Monster mob, MapItem loot) {
        Monster near = adjacent(map, pos);
        if (near != null) {
            idle(map, pos, near.getPosition());
            if (now >= attackAt) {
                attackAt = now + ATTACK_MS;
                attack(near);
            }
        } else if (loot != null) {
            if (!walk(map, pos, loot.getPosition(), 10)) {
                bot.pickupItem(loot);
            }
        } else if (mob != null && !go(map, pos, mob.getPosition(), MELEE - 10)) {
            idle(map, pos, mob.getPosition());
        }
    }

    /** Best learned attack he can pay MP for, else basic attack; fed through the real close-range handler. */
    private static void attack(Monster mob) {
        int skill = 0;
        StatEffect fx = null;
        for (int id : ATTACKS) {
            int lv = bot.getSkillLevel(id);
            if (lv > 0) {
                StatEffect e = SkillFactory.getSkill(id).getEffect(lv);
                if (bot.getMp() >= e.getMpCon() && (fx == null || e.getDamage() * e.getAttackCount() > fx.getDamage() * fx.getAttackCount())) {
                    skill = id;
                    fx = e;
                }
            }
        }
        int lines = fx == null ? 1 : Math.max(1, fx.getAttackCount());
        int max = bot.calculateMaxBaseDamage(bot.getTotalWatk()) * (fx == null ? 100 : fx.getDamage()) / 100;
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(0);
        o.writeLong(0);
        o.writeByte(0x10 | lines);
        o.writeLong(0);
        o.writeInt(skill);
        o.writeLong(0);
        o.writeLong(0);
        o.writeByte(0);
        o.writeByte(5); // swingO1
        o.writeByte(bot.isFacingLeft() ? 0x80 : 0);
        o.writeByte(0);
        o.writeByte(4);
        o.writeInt(0);
        o.writeInt(mob.getObjectId());
        o.writeInt(0);
        o.writePos(mob.getPosition());
        o.writePos(mob.getPosition());
        o.writeShort(0);
        for (int i = 0; i < lines; i++) {
            o.writeInt(Math.max(1, (int) (max * (0.7 + 0.3 * Math.random()))));
        }
        o.writeInt(0);
        MELEE_ATTACK.handlePacket(in(o), bot.getClient());
    }

    /** Mob touching him: the damage a real hit would send, through the real take-damage handler. */
    private static void touch(MapleMap map, Point pos, long now) {
        if (now < hurtUntil) {
            return;
        }
        for (Monster m : map.getAllMonsters()) {
            int pa = m.getStats().getPADamage();
            Point mp = m.getPosition();
            if (m.isAlive() && pa > 0 && Math.abs(mp.x - pos.x) <= TOUCH && Math.abs(mp.y - pos.y) <= TOUCH) {
                hurtUntil = now + HURT_MS;
                OutPacket o = new ByteBufOutPacket();
                o.writeInt(0);
                o.writeByte(-1);
                o.writeByte(0);
                o.writeInt(Math.max(1, (int) (pa * (0.8 + 0.2 * Math.random()))));
                o.writeInt(m.getId());
                o.writeInt(m.getObjectId());
                o.writeByte(mp.x < pos.x ? 1 : 0);
                HURT.handlePacket(in(o), bot.getClient());
                return;
            }
        }
    }

    /** HP below 50% / MP below 30%: first plain HP / MP item in USE, through the real item-use handler. */
    private static void drink(long now) {
        if (now < drinkAt) {
            return;
        }
        Inventory inv = bot.getInventory(InventoryType.USE);
        for (boolean hp : new boolean[]{true, false}) {
            if (!(hp ? low(bot.getHp(), bot.getCurrentMaxHp(), 50) : low(bot.getMp(), bot.getCurrentMaxMp(), 30))) {
                continue;
            }
            for (short s = 1; s <= inv.getSlotLimit(); s++) {
                Item it = inv.getItem(s);
                StatEffect e = it == null ? null : ItemInformationProvider.getInstance().getItemEffect(it.getItemId());
                if (e != null && (hp ? e.getHp() > 0 || e.getHpRate() > 0 : e.getMp() > 0 || e.getMpRate() > 0)
                        && (hp ? e.getMp() == 0 && e.getMpRate() == 0 : e.getHp() == 0 && e.getHpRate() == 0)) {
                    OutPacket o = new ByteBufOutPacket();
                    o.writeInt(0);
                    o.writeShort(s);
                    o.writeInt(it.getItemId());
                    USE_ITEM.handlePacket(in(o), bot.getClient());
                    drinkAt = now + 1000;
                    return;
                }
            }
        }
    }

    private static Monster adjacent(MapleMap map, Point pos) {
        Monster best = null;
        for (Monster m : map.getAllMonsters()) {
            Point mp = m.getPosition();
            if (m.isAlive() && !m.getStats().isFriendly() && Math.abs(mp.x - pos.x) <= MELEE && Math.abs(mp.y - pos.y) <= TOUCH
                    && (best == null || Math.abs(mp.x - pos.x) < Math.abs(best.getPosition().x - pos.x))) {
                best = m;
            }
        }
        return best;
    }

    /** Nearest mob on the platform to farm: sticks to one until it is empty, then the busiest reachable one. */
    private static Monster target(MapleMap map, Point pos) {
        BotNav nav = BotNav.of(map);
        int here = nav.platformAt(pos);
        if (here < 0) {
            return null;
        }
        Map<Integer, BotNav.Edge> reach = nav.bfs(here);
        Map<Integer, List<Monster>> byPlatform = new HashMap<>();
        for (Monster m : map.getAllMonsters()) {
            int p = m.isAlive() && !m.getStats().isFriendly() ? nav.platformAt(m.getPosition()) : -1;
            if (p == here || reach.containsKey(p)) {
                byPlatform.computeIfAbsent(p, k -> new ArrayList<>()).add(m);
            }
        }
        if (!byPlatform.containsKey(farmPlatform)) {
            farmPlatform = -1;
            for (int p : byPlatform.keySet()) {
                if (farmPlatform < 0 || byPlatform.get(p).size() > byPlatform.get(farmPlatform).size()) {
                    farmPlatform = p;
                }
            }
        }
        Monster best = null;
        for (Monster m : byPlatform.getOrDefault(farmPlatform, List.of())) {
            if (best == null || Math.abs(m.getPosition().x - pos.x) < Math.abs(best.getPosition().x - pos.x)) {
                best = m;
            }
        }
        return best;
    }

    private static MapItem nearestLoot(MapleMap map, Point pos) {
        MapItem best = null;
        for (MapObject o : map.getMapObjectsInRange(pos, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.canBePickedBy(bot)
                    && (best == null || Math.abs(it.getPosition().x - pos.x) < Math.abs(best.getPosition().x - pos.x))
                    && BotNav.of(map).platformAt(pos) == BotNav.of(map).platformAt(it.getPosition())) {
                best = it;
            }
        }
        return best;
    }

    private static Foothold below(MapleMap map, int x, int y) {
        return map.getFootholds().findBelow(new Point(x, y - 30));
    }

    /** One walking step toward `to`; false when already within `stop` px or off the ground. */
    private static boolean walk(MapleMap map, Point pos, Point to, int stop) {
        int dx = to.x - pos.x;
        if (Math.abs(dx) <= stop) {
            return false;
        }
        int nx = pos.x + Integer.signum(dx) * STEP;
        Foothold f = below(map, nx, pos.y);
        if (f == null || Math.abs(BotNav.footingY(f, nx) - pos.y) > 30) {
            return false;
        }
        bot.setStance(dx < 0 ? 3 : 2);
        send(map, new Point(nx, BotNav.footingY(f, nx)), Integer.signum(dx) * STEP * 1000 / TICK_MS, 0, f.getId(), TICK_MS);
        return true;
    }

    /** One step toward `to`, across platforms when needed; false when within `stop` px or no way there. */
    private static boolean go(MapleMap map, Point pos, Point to, int stop) {
        BotNav nav = BotNav.of(map);
        int from = nav.platformAt(pos);
        int dest = nav.platformAt(to);
        if (from < 0 || dest < 0) {
            return false;
        }
        if (from == dest) {
            return walk(map, pos, to, stop);
        }
        BotNav.Edge e = nav.step(from, dest, pos.x);
        if (e == null) {
            return false;
        }
        if (walk(map, pos, new Point(e.x(), pos.y), 5)) {
            return true;
        }
        if (Math.abs(pos.x - e.x()) > 12) {
            return false;
        }
        mx = pos.x;
        my = pos.y;
        int dir = Integer.signum(e.landX() - pos.x);
        switch (e.kind()) {
            case DROP -> { // walk off the edge, or down-jump when the platform continues
                motion = AIR;
                mvx = dir * BotNav.WALK_SPEED;
                mvy = 0;
                dropY = pos.y + 12;
            }
            case JUMP -> {
                motion = AIR;
                mvx = Math.max(-BotNav.WALK_SPEED, Math.min(BotNav.WALK_SPEED, (e.landX() - pos.x) / BotNav.airtime(pos.y - e.toY())));
                mvy = -BotNav.JUMP_SPEED;
                dropY = Integer.MIN_VALUE;
            }
            default -> { // rope or ladder
                motion = CLIMB;
                mx = e.x();
                climbTo = e.toY();
                climbStance = e.kind() == BotNav.Kind.LADDER ? 14 : 16;
            }
        }
        return true;
    }

    /** One tick of a jump / fall / climb; lands on the first floor crossed on the way down. */
    private static void moveStep(MapleMap map) {
        double dt = TICK_MS / 1000.0;
        int facing = bot.getStance() & 1;
        if (motion == CLIMB) {
            int dir = Integer.signum(climbTo - (int) my);
            my += dir * 6;
            bot.setStance(climbStance + facing);
            if (dir == 0 || (climbTo - my) * dir <= 0) {
                my = climbTo;
                land(map, (int) mx, (int) my);
            } else {
                send(map, new Point((int) mx, (int) my), 0, dir * 6 * 1000 / TICK_MS, 0, TICK_MS);
            }
            return;
        }
        mvy = Math.min(BotNav.FALL_SPEED, mvy + BotNav.GRAVITY * dt);
        double nx = mx + mvx * dt;
        double ny = my + mvy * dt;
        Foothold under = map.getFootholds().findBelow(new Point((int) nx, (int) my));
        if (under == null) {
            nx = mx; // no ground that way
            mvx = 0;
        } else if (mvy > 0 && ny > dropY && BotNav.footingY(under, (int) nx) <= ny) {
            land(map, (int) nx, BotNav.footingY(under, (int) nx));
            return;
        }
        mx = nx;
        my = ny;
        if (mvx != 0) {
            facing = mvx < 0 ? 1 : 0;
        }
        bot.setStance(6 + facing);
        send(map, new Point((int) mx, (int) my), (int) mvx, (int) mvy, 0, TICK_MS);
    }

    private static void land(MapleMap map, int x, int y) {
        motion = 0;
        Foothold f = below(map, x, y);
        bot.setStance(4 + (bot.getStance() & 1));
        send(map, new Point(x, y), 0, 0, f == null ? 0 : f.getId(), TICK_MS);
    }

    /** Stand still facing `toward`; sends a packet only when the stance changes. */
    private static void idle(MapleMap map, Point pos, Point toward) {
        int stance = toward.x < pos.x ? 5 : 4;
        if (bot.getStance() != stance) {
            bot.setStance(stance);
            Foothold f = below(map, pos.x, pos.y);
            send(map, pos, 0, 0, f == null ? 0 : f.getId(), 0);
        }
    }

    private static void send(MapleMap map, Point p, int vx, int vy, int fh, int duration) {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(1);
        o.writeByte(0);
        o.writeShort(p.x);
        o.writeShort(p.y);
        o.writeShort(vx);
        o.writeShort(vy);
        o.writeShort(fh);
        o.writeByte(bot.getStance());
        o.writeShort(duration);
        map.movePlayer(bot, p);
        map.broadcastMessage(bot, PacketCreator.movePlayer(bot.getId(), in(o), 15), false);
    }

    private static InPacket in(OutPacket o) {
        return new ByteBufInPacket(Unpooled.wrappedBuffer(o.getBytes()));
    }
}
