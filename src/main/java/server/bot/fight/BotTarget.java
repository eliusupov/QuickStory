package server.bot.fight;

import client.Character;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotRoster;
import server.bot.life.BotMapMarket;
import server.bot.life.BotTravel;
import server.bot.life.BotTravelMap;
import server.bot.move.BotNav;
import server.bot.physics.BotPhysics;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Which mob he works on, what counts as his, and when he gives up on one. */
public final class BotTarget {
    private static final int FARM_RADIUS = 400;
    private static final long HIT_FIGHT_MS = 5000; // behaviour: a mob that hit him this lately is fought back, whatever else rules the target
    private static final long NO_MOB_MS = 45_000; // behaviour: no free mob this long on his training map means it is crowded, he moves on
    static final int CLOSE_PX = 80;
    private static final int STUCK_TARGET_MS = 5000;
    static final long IGNORE_MS = 30_000;
    private static final int STUCK_LEAVE = 5; // this many dropped targets within STUCK_LEAVE_MS: he cannot work this map
    private static final long STUCK_LEAVE_MS = 60_000;
    private static final int STUCK_FOLLOW_MS = 20_000;

    private final Bot b;
    int targetId; // the mob he is working on; kept until it is gone or clearly worse than another
    private long noMobAt;
    public long followUntil;
    long progressAt;
    private long stuckFrom;
    private int stuckDrops;
    long stuckSince;
    private int progressId;
    private int bestDist;
    private int hurtId; // the mob his swings are on, and the lowest HP it showed
    private long hurtHp, hurtAt;
    private int lastPlatform;
    private int progressMap;
    public final Map<Integer, Long> ignored = new ConcurrentHashMap<>();

    /** He gave up on this mob or drop for now (no way to it, no progress). */
    public boolean ignores(int oid) {
        return !ignored.isEmpty() && ignored.getOrDefault(oid, 0L) > BotClock.now();
    }
    public int farmPlatform = -1;

    public BotTarget(Bot b) {
        this.b = b;
    }

    public boolean farmable(Monster m) {
        if (b.kpq.hunt) {
            return m.isAlive() && !m.getStats().isFriendly();
        }
        return fair(m) && (hitsHim(m) // a mob hitting him he fights back, whoever's it is
                || !ignores(m.getObjectId()) && !hopeless(m) && (b.farmSpot == null || Math.abs(m.getPosition().x - b.farmSpot.x) <= FARM_RADIUS) && !(claimed(m) && !(m.isBoss() && b.bot.getParty() != null)) && !m.damagedByOtherThan(oursP)); // a party takes a boss together
    }

    private final java.util.function.IntPredicate oursP = this::ours;

    private BotMobSnap snap;

    List<Monster> monsters(MapleMap map) {
        snap = BotMobSnap.of(map);
        return snap.mobs;
    }

    /** The platform of the i-th mob of the last monsters(): read once for every bot of the map in this millisecond. */
    int platAt(int i, BotNav nav) {
        return snap.platformOf(i, nav);
    }

    private boolean fair(Monster m) {
        return m.isAlive() && !m.getStats().isFriendly() && m.getExp() > 0 && BotFight.mob(m.getId())[1] == 0 && m.getLevel() <= b.bot.getLevel() + 10 && (!m.isBoss() || takesBoss(m));
    }

    private int bossStep = -1, bossId, bossLevel, bossHp;
    private MapleMap bossMap;
    private boolean bossYield, bossFit;

    /** A field boss he survives (as the map choice reads it), on the map he hunts on and with no real player there but his own party: it is the player's else. */
    private boolean takesBoss(Monster m) {
        MapleMap map = b.bot.getMap();
        if (bossStep != b.steps || bossMap != map) {
            bossStep = b.steps;
            bossMap = map;
            bossYield = b.bot.getEventInstance() != null || b.solo.passing(map) || !b.strangers.around(map).isEmpty();
        }
        if (bossYield) {
            return false;
        }
        if (bossId != m.getId() || bossLevel != b.bot.getLevel() || bossHp != b.bot.getCurrentMaxHp()) {
            bossId = m.getId();
            bossLevel = b.bot.getLevel();
            bossHp = b.bot.getCurrentMaxHp();
            bossFit = BotTravelMap.survives(BotTravel.Fighter.of(b.bot), BotTravelMap.mob(bossId));
        }
        return bossFit;
    }

    /** A mob every swing of his misses is no target, not even one hitting him: he would stand at it for nothing. */
    boolean canHit(int acc, Monster m) {
        return b.bot.getEventInstance() != null || !BotFight.neverHits(acc, m.getId(), m.getLevel() - b.bot.getLevel());
    }

    private boolean hitsHim(Monster m) {
        return m.getObjectId() == b.hurt.hitByOid && BotClock.now() - b.hurt.hitAt < HIT_FIGHT_MS;
    }

    /** Him, his leader and his party: whose damage on a mob does not make it someone else's. */
    private boolean ours(int id) {
        Character lead = b.leader();
        return id == b.bot.getId() || lead != null && id == lead.getId() || b.bot.isPartyMember(id);
    }

    private static final int APEX_PX = (int) (BotPhysics.JUMP_PX_S * BotPhysics.JUMP_PX_S / (2 * BotPhysics.GRAVITY_PX_S2));
    /** The highest a swing or bolt can reach above the floor: his jump's rise plus the bolt's band at its far end (BotMagic). */
    private static final int REACH_UP_PX = APEX_PX + BotMagic.BOLT_Y_PX + BotMagic.BOLT_REACH_PX / 4;
    private int hopelessMap = -1;
    private final java.util.Set<Integer> hopelessIds = new java.util.HashSet<>();

    /** A mob type whose body hovers off the floor (a hanging or flying one) and that he stood under for the full STUCK_TARGET_MS without a scratch: no target on this map, however often it respawns. */
    private boolean hopeless(Monster m) {
        return hopelessMap == b.bot.getMapId() && hopelessIds.contains(m.getId());
    }

    /** Its body hangs or flies above a swing's box from the floor (Eos' Trixter hangs 154 px up). */
    public static boolean aloft(Monster m, BotNav nav) {
        return nav.floorGap(m.posX(), m.posY()) + BotHit.liftPx(m) > BotFight.BOX_MARGIN_PX;
    }

    private void giveUp(int id, Point pos, int plat) {
        Monster m = b.bot.getMap().getMonsterByOid(id);
        BotNav nav = BotNav.of(b.bot.getMap());
        if (m != null && nav != null && aloft(m, nav) && Math.abs(m.getPosition().x - pos.x) <= CLOSE_PX && nav.platformAt(m.getPosition()) == plat) {
            if (hopelessMap != b.bot.getMapId()) {
                hopelessMap = b.bot.getMapId();
                hopelessIds.clear();
            }
            hopelessIds.add(m.getId());
        }
    }

    private int claimStep = -1;
    private MapleMap claimMap;
    private int[] claims = new int[8];
    private int claimN;

    /** Another bot on this map fights it or drives its aggro. The other bots' targets are read once a step: nobody else moves while this bot's step runs. */
    boolean claimed(Monster m) {
        MapleMap map = b.bot.getMap();
        if (claimStep != b.steps || claimMap != map) {
            claimStep = b.steps;
            claimMap = map;
            claimN = 0;
            List<Bot> group = BotRoster.GROUP.get();
            for (Bot o : group != null ? group : BotRoster.BOTS.values()) {
                if (o != b && o.bot != null && o.bot.getMap() == map && o.engage.fighting) {
                    if (claimN == claims.length) {
                        claims = java.util.Arrays.copyOf(claims, claimN * 2);
                    }
                    claims[claimN++] = o.target.targetId;
                }
            }
        }
        int oid = m.getObjectId();
        for (int i = 0; i < claimN; i++) {
            if (claims[i] == oid) {
                return true;
            }
        }
        BotMobDrive d = BotMobs.drive(m);
        return d != null && d.by != null && d.by != b.bot;
    }

    public List<Monster> inBox(MapleMap map, Rectangle box, Point pos, int cap) {
        List<Monster> out = new ArrayList<>();
        Rectangle feetBelow = new Rectangle(box.x, box.y, box.width, 10_000); // a mob's feet may lie below the box while its body is in it: BotHit.reaches decides
        List<Monster> all = monsters(map);
        for (int i = 0; i < all.size(); i++) {
            Monster m = all.get(i);
            if (feetBelow.contains(m.getPosition())) {
                if (BotHit.reaches(m, box, snap.boundsOf(i)) && farmable(m)) {
                    out.add(m);
                }
            }
        }
        out.sort(Comparator.comparingInt(m -> Math.abs(m.getPosition().x - pos.x)));
        return out.subList(0, Math.min(cap, out.size()));
    }

    /** A swing counts as progress only while the mob loses HP: one he swings at for STUCK_TARGET_MS without a scratch (out of the server's reach, say) is dropped like one he cannot reach. */
    boolean damaging(Monster m, long now) {
        if (m.getObjectId() != hurtId || m.getHp() < hurtHp) {
            hurtId = m.getObjectId();
            hurtHp = m.getHp();
            hurtAt = now;
        }
        return now - hurtAt <= STUCK_TARGET_MS;
    }

    /** No progress toward the current target for 5 s: drop it for a while; for 20 s: give up fighting and follow. */
    void stuck(int id, Point pos, Point goal, boolean acted, long now) {
        int dist = Math.abs(goal.x - pos.x) + Math.abs(goal.y - pos.y);
        BotNav nav = BotNav.of(b.bot.getMap());
        int plat = nav == null ? -1 : nav.platformAt(pos);
        if (id != progressId || plat != lastPlatform) {
            progressId = id;
            lastPlatform = plat;
            bestDist = dist;
            progressAt = now;
            stuckSince = stuckSince == 0 || b.bot.getMapId() != progressMap ? now : stuckSince; // the first target, or the first on this map: no 'stuck since' carried from the last map
            progressMap = b.bot.getMapId();
        }
        if (acted || dist < bestDist - 5) {
            bestDist = Math.min(bestDist, dist);
            progressAt = stuckSince = now;
        } else if (now - stuckSince > STUCK_FOLLOW_MS && b.leader() != null) { // a solo bot has no one to follow: he only drops the target
            BotEvents.emit(b.bot, BotEvents.Kind.STUCK, pos.x, pos.y, (int) (now - stuckSince), plat);
            followUntil = now + 60_000;
            progressAt = stuckSince = now;
        } else if (now - progressAt > STUCK_TARGET_MS) {
            BotEvents.emit(b.bot, BotEvents.Kind.STUCK, pos.x, pos.y, (int) (now - progressAt), plat);
            ignored.put(id, now + IGNORE_MS);
            giveUp(id, pos, plat);
            progressAt = now;
            if (now - stuckFrom > STUCK_LEAVE_MS) {
                stuckFrom = now;
                stuckDrops = 0;
            }
            if (++stuckDrops >= STUCK_LEAVE && b.leader() == null && b.farmSpot == null && !b.stay) {
                stuckDrops = 0;
                b.solo.lost(now);
            }
        }
    }

    private volatile boolean asked;

    /** A player asked for his spot: his next pick is elsewhere on the map. Called from the chat thread. */
    public void yieldSpot() {
        asked = true;
    }

    /** Dry for minutes (BotDry), or a player asked for the spot: the mob and platform he works on are dropped, so the next pick is another. */
    void replan(long now) {
        if (targetId != 0) {
            ignored.put(targetId, now + IGNORE_MS);
        }
        targetId = 0;
        farmPlatform = -1;
        b.camp.spot = null;
        b.circuit.reset();
    }

    /** Nearest mob on the platform to farm: sticks to one until it is empty, then the busiest reachable one. */
    Monster target(MapleMap map, Point pos) {
        if (asked) {
            asked = false;
            replan(BotClock.now());
        }
        boolean circuitSteers = b.circuit.active();
        b.circuit.off();
        BotNav nav = BotNav.of(map);
        int here = nav.platformAt(pos);
        if (here < 0) {
            return null;
        }
        Map<Integer, BotNav.Edge> reach = nav.bfs(here);
        int acc = BotFight.swingAcc(b.bot);
        Monster hit = b.kpq.hunt ? null : map.getMonsterByOid(b.hurt.hitByOid); // the mob on him is fought before any spot or platform rule, if he can get at it; the circuit's dwell still moves him on
        if (!circuitSteers && hit != null && hitsHim(hit) && fair(hit) && canHit(acc, hit) && (nav.platformAt(hit.getPosition()) == here || reach.containsKey(nav.platformAt(hit.getPosition())))) {
            return keep(hit);
        }
        if (b.solo.passing(map)) { // on the way to his training map he fights only what is on him (above) or in his path (BotTrip.meet)
            noMobAt = 0;
            return null;
        }
        List<BotFarm.Spot> his = new ArrayList<>(); // half a screen each way of a real player is that player's spot; the rest of the map is not
        List<Character> players = b.strangers.around(map);
        if (!players.isEmpty() && b.leader() == null && b.farmSpot == null && !b.stay && b.bot.getEventInstance() == null && BotMapMarket.boss(map.getId())[0] > 0) {
            b.strangers.yieldMap(map, players.get(0));
        }
        for (Character p : players) {
            Point at = p.getPosition();
            his.add(new BotFarm.Spot(nav.platformAt(at), at.x - BotFarm.SECTION_PX / 2, at.x + BotFarm.SECTION_PX / 2, 0));
        }
        Map<Integer, List<Monster>> byPlatform = new HashMap<>();
        List<Monster> all = monsters(map);
        Monster boss = null;
        for (int i = 0; i < all.size(); i++) {
            Monster m = all.get(i);
            int p = farmable(m) && canHit(acc, m) && snap.bodyAboveFloor(i, nav) <= REACH_UP_PX ? platAt(i, nav) : -1; // a flyer over a void is on no floor he can reach it from
            if ((p == here || reach.containsKey(p)) && !within(his, p, m.posX())) {
                byPlatform.computeIfAbsent(p, k -> new ArrayList<>()).add(m);
                boss = m.isBoss() && (boss == null || m.getObjectId() == targetId) ? m : boss;
            }
        }
        if (b.farmSpot == null && b.leader() == null && !b.stay) {
            long now = BotClock.now();
            if (!byPlatform.isEmpty() || map.getId() != b.solo.map()) { // only his training map can be crowded: the clock does not run on the way
                noMobAt = 0;
            } else if (noMobAt == 0) {
                noMobAt = now;
            } else if (now - noMobAt >= NO_MOB_MS) {
                noMobAt = 0;
                b.solo.leave(now);
            }
        }
        if (b.farmSpot != null) { // a given spot is farmed where it is: nothing on its platform means he waits there, not that he wanders off
            return keep(nearest(b.style, byPlatform.getOrDefault(nav.platformAt(b.farmSpot), List.of()), pos, targetId));
        }
        if (boss != null && !b.circuit.follow) { // the boss before his stretch or platform, wherever on the map it is
            return keep(boss);
        }
        if (b.bot.getParty() != null && !b.circuit.follow) { // in a party each member holds one platform
            int plat = b.camp.partyPlatform(nav, map, pos, byPlatform, BotClock.now());
            return keep(nearest(b.style, byPlatform.getOrDefault(plat, List.of()), pos, targetId));
        }
        b.camp.spotBack = null;
        if (b.leader() == null && !b.circuit.follow && !b.circuit.ordered()) {
            List<Bot> mates = b.camp.mates(map);
            if (b.camp.crowded(map, mates)) {
                Monster m = b.camp.camp(nav, map, mates, his, pos, here, reach, byPlatform);
                if (b.camp.spot != null) {
                    return m;
                }
            }
        }
        b.camp.spot = null;
        int dest = b.circuit.follow ? -1 : b.circuit.dest(nav, map, here, byPlatform.keySet(), BotClock.now());
        Monster close = dest == here ? null : nearest(b.style, byPlatform.getOrDefault(here, List.of()), pos, targetId);
        if (close != null && !b.circuit.leaving() && Math.abs(close.getPosition().x - pos.x) <= CLOSE_PX) { // a mob next to him on his way out is fought, not walked through; unless the dwell cap or the owner sent him off
            return keep(close);
        }
        if (dest >= 0) {
            return keep(nearest(b.style, byPlatform.getOrDefault(dest, List.of()), pos, targetId));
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
        return keep(nearest(b.style, byPlatform.getOrDefault(farmPlatform, List.of()), pos, targetId));
    }

    private static boolean within(List<BotFarm.Spot> spots, int plat, int x) {
        for (BotFarm.Spot s : spots) {
            if (s.plat() == plat && x >= s.x1() && x <= s.x2()) {
                return true;
            }
        }
        return false;
    }

    /** Why he found no mob (for the IDLE event, once per idle stretch): his camp spot, then the map's live mobs by what ruled them out. */
    String idleWhy(MapleMap map) {
        int alive = 0, unfit = 0, taken = 0, others = 0, misses = 0;
        int acc = BotFight.swingAcc(b.bot);
        for (Monster m : monsters(map)) {
            if (!m.isAlive()) {
                continue;
            }
            alive++;
            if (!fair(m)) {
                unfit++;
            } else if (claimed(m)) {
                taken++;
            } else if (m.damagedByOtherThan(oursP)) {
                others++;
            } else if (!canHit(acc, m)) {
                misses++;
            }
        }
        return (b.camp.spot != null ? "camp" : b.circuit.active() ? "circuit" : "free") + " alive " + alive + " unfit " + unfit + " taken " + taken + " hitByOthers " + others + " cantHit " + misses;
    }

    Monster keep(Monster m) {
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
    static boolean awayFrom(MapleMap map, Point pos, Monster mob) {
        return BotNav.of(map).platformAt(mob.getPosition()) != BotNav.of(map).platformAt(pos);
    }

    /** A farm spot on another platform that he can reach: he goes there before fighting anything. */
    public static boolean awayFromSpot(BotNav nav, Point pos, Point spot) {
        int here = nav == null || spot == null ? -1 : nav.platformAt(pos);
        int dest = here < 0 ? -1 : nav.platformAt(spot);
        return dest >= 0 && dest != here && nav.bfs(here).containsKey(dest);
    }
}
