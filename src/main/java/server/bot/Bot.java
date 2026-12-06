package server.bot;

import client.BuffStat;
import client.Character;
import client.Skill;
import client.inventory.Inventory;
import client.inventory.WeaponType;
import client.inventory.manipulator.InventoryManipulator;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.ByteBufOutPacket;
import net.packet.InPacket;
import net.packet.OutPacket;
import net.server.Server;
import net.server.channel.Channel;
import net.server.channel.handlers.CloseRangeDamageHandler;
import net.server.channel.handlers.SpecialMoveHandler;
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
import java.util.concurrent.ScheduledFuture;
import java.util.function.ToIntFunction;

public final class Bot {
    private static final Logger log = LoggerFactory.getLogger(Bot.class);
    public static final int BOT_CHAR_ID = 53;
    private static final int BOT_ACCOUNT_ID = 18;

    /** True while the bot is online and `accId` is its account: a real login would put the character in the game twice. */
    public static boolean blocksLogin(int accId) {
        return bot != null && accId == BOT_ACCOUNT_ID;
    }

    private static final int TICK_MS = 50;
    static final int DELAY_MS = 1000;
    static final int IDLE_MS = 60_000;
    private static final int HURT_MS = 2000;
    private static final int STEP = 6; // px per tick = 120 px/s, about the base walk speed
    private static final int FARM_RADIUS = 400;
    private static final int STUCK_TARGET_MS = 5000;
    private static final int STUCK_FOLLOW_MS = 20_000;
    private static final int FOLLOW_DIST = 60;
    private static final int TOUCH = 40;
    private static final double JUMP_ATTACK = 0.12; // share of swings thrown from the top of a jump
    private static final double PAUSE_CHANCE = 0.01; // per walking tick: a short stop on the way to a mob
    private static final CloseRangeDamageHandler MELEE_ATTACK = new CloseRangeDamageHandler();
    private static final TakeDamageHandler HURT = new TakeDamageHandler();
    private static final UseItemHandler USE_ITEM = new UseItemHandler();
    private static final SpecialMoveHandler CAST = new SpecialMoveHandler();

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
    static volatile Point farmSpot; // set by BotBrain farm_here: fight around this spot, not with the owner
    private static boolean fighting;
    private static boolean returning;
    private static long attackAt;
    private static long engageAt;
    private static long pauseUntil;
    private static Swing jumpSwing; // attack to throw at the top of the current jump
    private static int engaged;
    private static long buffAt;
    private static long followUntil;
    private static long progressAt;
    private static long stuckSince;
    private static int progressId;
    private static int bestDist;
    private static int lastPlatform;
    private static final Map<Integer, Long> ignored = new ConcurrentHashMap<>();
    private static long hurtUntil;
    private static long drinkAt;
    private static String lastError;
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
        farmSpot = null;
        followUntil = 0;
        ignored.clear();
        motion = 0;
        farmPlatform = -1;
        jumpSwing = null;
        queue.clear();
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
        if (stay) {
            queue.clear();
            returning = false;
            return;
        }
        Point shopSpot = BotShop.tick(bot, owner, now);
        if (shopSpot != null) {
            if (motion != 0) {
                moveStep(map);
            } else if (!go(map, pos, shopSpot, 10)) {
                BotShop.arrived(now);
                idle(map, pos, shopSpot);
            }
            return;
        }
        boolean sameMap = owner.getMap() == map;
        if (motion != 0) {
            if (jumpSwing != null && motion == AIR && mvy > -200) {
                attack(jumpSwing);
                jumpSwing = null;
            }
            moveStep(map);
            return;
        }
        buff(now);
        boolean here = sameMap || farmSpot != null;
        boolean ready = BotNav.of(map) != null && now >= followUntil
                && !(low(bot.getHp(), bot.getCurrentMaxHp(), 30) && BotShop.count(BotShop.uses(bot), BotShop.Kind.HP) == 0);
        boolean recent = ready && here && (farm || farmSpot != null || now - ownerHitAt < IDLE_MS);
        Monster mob = recent ? target(map, pos) : null;
        MapItem loot = recent && fighting ? nearestLoot(map, pos) : null;
        if (fighting(now, farm || farmSpot != null ? now : ownerHitAt, here, mob != null || loot != null)) {
            if (!fighting) {
                progressAt = stuckSince = now;
            }
            fighting = true;
            queue.removeIf(m -> m.data() != null); // owner's walking is not replayed after a fight
            fight(map, pos, now, mob, loot);
            return;
        }
        if (fighting) {
            fighting = false;
            returning = here;
        }
        if (returning && here) {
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
        if (farmSpot != null) {
            queue.clear();
            returning = BotNav.of(map) != null && BotNav.of(map).platformAt(pos) != BotNav.of(map).platformAt(farmSpot);
            return;
        }
        Move m;
        while ((m = pollDue(queue, now)) != null) {
            if (m.data() == null) {
                MapleMap dest = owner.getMap().getId() == m.mapId() ? owner.getMap()
                        : bot.getClient().getChannelServer().getMapFactory().getMap(m.mapId());
                bot.changeMap(dest, m.pos());
                bot.setMapTransitionComplete();
            } else if (m.mapId() == bot.getMapId()) {
                bot.setStance(m.stance());
                map.movePlayer(bot, m.pos());
                map.broadcastMessage(bot, PacketCreator.movePlayer(bot.getId(),
                        new ByteBufInPacket(Unpooled.wrappedBuffer(m.data())), m.data().length), false);
            }
        }
    }

    /** What one swing hits: skill (0 = basic attack), its effect, the mobs in its box, the side it faces. */
    record Swing(int skill, StatEffect fx, List<Monster> mobs, boolean left) {
    }

    private static Item weapon() {
        return bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
    }

    private static boolean farmable(Monster m) {
        return m.isAlive() && !m.getStats().isFriendly() && !m.isBoss() && m.getExp() > 0 && BotFight.mob(m.getId())[1] == 0
                && m.getLevel() <= bot.getLevel() + 10 && ignored.getOrDefault(m.getObjectId(), 0L) <= System.currentTimeMillis()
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

    /** Best attack from here by expected value (damage% x lines x mobs in its box, weighed by MP cost), or null when nothing is in reach. */
    private static Swing swing(MapleMap map, Point pos) {
        Item w = weapon();
        int[] wp = BotFight.weapon(w == null ? 0 : w.getItemId());
        Swing best = null;
        double top = 0;
        for (boolean left : new boolean[]{true, false}) {
            List<Monster> hit = inBox(map, BotFight.box(pos, left, new Point(wp[1], wp[2]), new Point(wp[3], wp[4])), pos, 1);
            if (BotFight.score(100, 1, hit.size(), 0) > top) {
                top = BotFight.score(100, 1, hit.size(), 0);
                best = new Swing(0, null, hit, left);
            }
            for (Skill sk : new ArrayList<>(bot.getSkills().keySet())) {
                int lv = bot.getSkillLevel(sk);
                StatEffect e = lv > 0 ? sk.getEffect(lv) : null;
                if (e == null || e.getLt() == null || e.getDamage() <= 0 || e.getAttackCount() <= 0 || !e.getStatups().isEmpty()
                        || e.getHpCon() > 0 || bot.getMp() < e.getMpCon() || bot.skillIsCooling(sk.getId())) {
                    continue;
                }
                hit = inBox(map, BotFight.box(pos, left, e.getLt(), e.getRb()), pos, Math.max(1, e.getMobCount()));
                double s = BotFight.score(e.getDamage(), e.getAttackCount(), hit.size(), e.getMpCon());
                if (s > top) {
                    top = s;
                    best = new Swing(sk.getId(), e, hit, left);
                }
            }
        }
        return best;
    }

    private static void fight(MapleMap map, Point pos, long now, Monster mob, MapItem loot) {
        Swing sw = swing(map, pos);
        boolean acted = false;
        int id;
        Point goal;
        if (sw != null) {
            id = sw.mobs().get(0).getObjectId();
            goal = sw.mobs().get(0).getPosition();
            boolean facing = bot.getStance() == (sw.left() ? 5 : 4); // stood and turned on an earlier tick
            idle(map, pos, new Point(pos.x + (sw.left() ? -1 : 1), pos.y));
            if (sw.mobs().stream().noneMatch(m -> m.getObjectId() == engaged)) {
                engaged = id;
                engageAt = now + 250 + (long) (Math.random() * 350);
            }
            if (facing && now >= attackAt && now >= engageAt) {
                attackAt = now + BotFight.interval(attackSpeed(), Math.random());
                if (Math.random() < JUMP_ATTACK) {
                    jump(pos);
                    jumpSwing = sw;
                } else {
                    attack(sw);
                }
                acted = true;
            }
        } else if (loot != null) {
            id = loot.getObjectId();
            goal = loot.getPosition();
            if (!walk(map, pos, goal, 10)) {
                bot.pickupItem(loot);
                acted = true;
            }
        } else {
            id = mob.getObjectId();
            goal = mob.getPosition();
            Item w = weapon();
            if (now < pauseUntil || !go(map, pos, goal, Math.max(20, -BotFight.weapon(w == null ? 0 : w.getItemId())[1] - 20))) {
                idle(map, pos, goal);
            } else if (motion == 0 && Math.random() < PAUSE_CHANCE) {
                pauseUntil = now + 300 + (long) (Math.random() * 1200);
            }
        }
        stuck(id, pos, goal, acted, now);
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

    private static int attackSpeed() {
        Item w = weapon();
        int speed = BotFight.weapon(w == null ? 0 : w.getItemId())[0];
        Integer booster = bot.getBuffedValue(BuffStat.BOOSTER);
        return Math.max(2, booster == null ? speed : speed - Math.abs(booster));
    }

    /** Keeps his learned buff skills up through the real skill-use handler, without dipping MP below the potion line. */
    private static void buff(long now) {
        if (now < buffAt) {
            return;
        }
        for (Skill sk : new ArrayList<>(bot.getSkills().keySet())) {
            int lv = bot.getSkillLevel(sk);
            StatEffect e = lv > 0 && !sk.isBeginnerSkill() ? sk.getEffect(lv) : null;
            if (e == null || e.getDuration() <= 0 || e.getStatups().isEmpty() || e.getDamage() > 0 || bot.hasBuffFromSourceid(sk.getId())
                    || bot.skillIsCooling(sk.getId()) || low(bot.getMp() - e.getMpCon(), bot.getCurrentMaxMp(), 30)) {
                continue;
            }
            OutPacket o = new ByteBufOutPacket();
            o.writeInt(0);
            o.writeInt(sk.getId());
            o.writeByte(lv);
            CAST.handlePacket(in(o), bot.getClient());
            buffAt = now + 1500;
            return;
        }
    }

    /** One swing through the real close-range handler: per line a hit roll against the mob's avoid, else MISS (0). */
    private static void attack(Swing sw) {
        StatEffect fx = sw.fx();
        int lines = fx == null ? 1 : Math.max(1, fx.getAttackCount());
        int pct = fx == null ? 100 : fx.getDamage();
        int max = bot.calculateMaxBaseDamage(bot.getTotalWatk());
        Item w = weapon();
        WeaponType type = w == null ? WeaponType.NOT_A_WEAPON : ItemInformationProvider.getInstance().getWeaponType(w.getItemId());
        int min = BotFight.minDamage(max, type.getMaxDamageMultiplier(), bot.getTotalStr(), bot.getTotalDex()) * pct / 100;
        int top = max * pct / 100;
        int acc = BotFight.accuracy(bot);
        OutPacket o = attackPacket(sw, BotFight.weapon(w == null ? 0 : w.getItemId())[5], lines, mob ->
                Math.random() < BotFight.hitChance(acc, BotFight.mob(mob.getId())[0], mob.getLevel() - bot.getLevel())
                        ? Math.max(1, min + (int) ((top - min) * Math.random())) : 0);
        MELEE_ATTACK.handlePacket(in(o), bot.getClient());
    }

    /** The client's close-range attack packet (v84 layout, as CloseRangeDamageHandler.parseDamage reads it). `action` is the weapon's swing, bit 15 of the action short = facing left. */
    static OutPacket attackPacket(Swing sw, int action, int lines, ToIntFunction<Monster> damage) {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(0);
        o.writeLong(0);
        o.writeByte(sw.mobs().size() << 4 | lines);
        o.writeLong(0);
        o.writeInt(sw.skill());
        o.writeLong(0);
        o.writeLong(0);
        o.writeByte(0);
        o.writeByte(action);
        o.writeByte(sw.left() ? 0x80 : 0);
        o.writeByte(0);
        o.writeByte(4);
        o.writeInt(0);
        for (Monster mob : sw.mobs()) {
            o.writeInt(mob.getObjectId());
            o.writeInt(0);
            o.writePos(mob.getPosition());
            o.writePos(mob.getPosition());
            o.writeShort(0);
            for (int i = 0; i < lines; i++) {
                o.writeInt(damage.applyAsInt(mob));
            }
            o.writeInt(0);
        }
        return o;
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
                HURT.handlePacket(in(hitPacket(m, Math.max(1, (int) (pa * (0.8 + 0.2 * Math.random()))), pos.x)), bot.getClient());
                return;
            }
        }
    }

    /** The client's bump-damage packet (damagefrom -1), the mob's side as the direction byte. */
    static OutPacket hitPacket(Monster m, int damage, int botX) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0);
        o.writeByte(-1);
        o.writeByte(0);
        o.writeInt(damage);
        o.writeInt(m.getId());
        o.writeInt(m.getObjectId());
        o.writeByte(m.getPosition().x < botX ? 1 : 0);
        return o;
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
                StatEffect e = it == null ? null : BotShop.effect(it.getItemId());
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
            int p = farmable(m) ? nav.platformAt(m.getPosition()) : -1;
            if (p == here || reach.containsKey(p)) {
                byPlatform.computeIfAbsent(p, k -> new ArrayList<>()).add(m);
            }
        }
        if (farmSpot != null) {
            farmPlatform = nav.platformAt(farmSpot);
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
                    && ignored.getOrDefault(it.getObjectId(), 0L) <= System.currentTimeMillis()
                    && (it.getMeso() > 0 || InventoryManipulator.checkSpace(bot.getClient(), it.getItemId(), it.getItem().getQuantity(), ""))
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
        if (nav == null) {
            return false;
        }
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

    private static void jump(Point pos) {
        motion = AIR;
        mx = pos.x;
        my = pos.y;
        mvx = 0;
        mvy = -BotNav.JUMP_SPEED;
        dropY = Integer.MIN_VALUE;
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
