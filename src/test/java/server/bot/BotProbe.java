package server.bot;

import client.Character;
import client.BuffStat;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import server.bot.fight.BotTarget;
import server.bot.fight.BotTiming;
import server.bot.move.BotBody;
import server.bot.move.BotNav;
import server.bot.shop.BotShopData;
import server.life.Monster;

import java.awt.Point;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Watches one BotSim run tick by tick (call tick() from the run loop) and turns it into the numbers BotEval judges. */
public final class BotProbe {
    static final int STUCK_MS = 2000; // no swing and no motion for this long while a mob is reachable = one stuck episode
    static final int TARGET_FLIP_MS = 5000; // mob A -> B -> A inside this = indecision (same window as BotLogCheck)
    static final int FLIP_FLOP_MS = 400; // facing A -> B -> A inside this = one flip-flop

    final BotSim s;
    final long t0 = BotClock.now();
    private long last = t0;
    private int packets;
    private boolean alive = true, ground = true, started;
    private int facing = -1, lastTarget;
    private long lastTargetAt;
    private long idleRun, lastFlipAt, prevFlipAt;
    private boolean idleCounted;
    private final Deque<long[]> hist = new ArrayDeque<>();
    private final Map<Integer, Set<Integer>> reach = new HashMap<>();

    static final int NEAR_PX = 150; // a mob this close on his platform is one he should be hitting or about to hit
    long mobMs, activeMs, idleMs;
    /** Longest stretch with a live farmable mob within NEAR_PX on his platform and no swing, and the stretches over SWING_GAP_MS. */
    long maxSwingGapMs;
    int swingGaps;
    private final List<String> ring = new ArrayList<>();
    private final List<long[]> recent = new ArrayList<>(); // {target id, since} per switch
    private long nearSince, lastSwingAt, gapAt;
    private boolean gapCounted;
    int stuckEpisodes, switches, targetFlips, flipFlops, jumps, pointlessJumps, deaths, tooFast;
    final List<String> notes = new ArrayList<>();
    final Set<Integer> platforms = new TreeSet<>();
    /** {time ms since start, skill, targets, min expected swing ms} per swing the bot broadcast. */
    final List<long[]> attacks = new ArrayList<>();
    final int hpPots0, mpPots0;
    final Point startAt;
    int minHpPct = 100;
    /** Bot position and target every 500 ms, printed when a scenario fails. */
    final List<String> trace = new ArrayList<>();
    private long traceAt;

    BotProbe(BotSim s) {
        this.s = s;
        startAt = new Point(s.bot.getPosition());
        hpPots0 = hpPotions(s.bot);
        mpPots0 = BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.MP);
    }

    /** HP potions of any kind in the bag. */
    public static int hpPotions(Character c) {
        return BotShopData.count(BotShopData.uses(c), BotShopData.Kind.HP);
    }

    static int potions(Character c, int id) {
        int n = 0;
        for (Item it : c.getInventory(InventoryType.USE)) {
            if (it.getItemId() == id) {
                n += it.getQuantity();
            }
        }
        return n;
    }

    // ---- the Bot's private state, read the way a debugger would ------------------------------------------------

    private Object get(String name) {
        return get(s.self, name);
    }

    private static Object get(Object from, String name) {
        try {
            Field f = from.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(from);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The Bot's last decision per topic (mode, target, plan, route, ...), as logged at INFO. */
    String decisions() {
        return String.valueOf(get("notes"));
    }

    static String where(Throwable t) {
        StringBuilder b = new StringBuilder(String.valueOf(t));
        int n = 0;
        for (StackTraceElement e : t.getStackTrace()) {
            if (e.getClassName().startsWith("server.") || e.getClassName().startsWith("client.")) {
                b.append(" @").append(e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1)).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber());
                if (++n == 3) {
                    break;
                }
            }
        }
        return b.toString();
    }

    int targetId() {
        return (int) get(s.self.target, "targetId");
    }

    long swingUntil() {
        return (long) get("swingUntil");
    }

    private BotBody body() {
        return (BotBody) get("body");
    }

    private boolean farmable(Monster m) {
        try {
            Method f = BotTarget.class.getDeclaredMethod("farmable", Monster.class);
            f.setAccessible(true);
            return (boolean) f.invoke(s.self.target, m);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- sampling -------------------------------------------------------------------------------------------

    /** True when a farmable mob stands on his platform or one he can route to. */
    boolean mobReachable(int plat) {
        BotNav nav = BotNav.of(s.bot.getMap());
        if (nav == null || plat < 0) {
            return false;
        }
        Set<Integer> ok = reach.computeIfAbsent(plat, p -> {
            Set<Integer> r = new HashSet<>(nav.bfs(p).keySet());
            r.add(p);
            return r;
        });
        for (Monster m : s.bot.getMap().getAllMonsters()) {
            if (farmable(m) && ok.contains(nav.platformAt(m.getPosition()))) {
                return true;
            }
        }
        return false;
    }

    void tick() {
        long now = BotClock.now();
        long dt = Math.min(now - last, 100);
        last = now;
        Character b = s.bot;
        boolean aliveNow = b.isAlive();
        if (alive && !aliveNow) {
            deaths++;
            notes.add(String.format("died at %.1fs", (now - t0) / 1000.0));
        }
        alive = aliveNow;
        scanPackets(now);
        if (!aliveNow) {
            hist.clear();
            return;
        }
        minHpPct = Math.min(minHpPct, (int) (100L * b.getHp() / Math.max(1, b.getCurrentMaxHp())));
        Point p = b.getPosition();
        BotNav nav = BotNav.of(b.getMap());
        int plat = nav == null ? -1 : nav.platformAt(p);
        if (plat >= 0) {
            platforms.add(plat);
        }
        hist.add(new long[]{now, p.x, p.y});
        while (hist.peekFirst()[0] < now - 250) {
            hist.pollFirst();
        }
        long[] old = hist.peekFirst();
        BotBody body = body();
        boolean moving = Math.abs(old[1] - p.x) + Math.abs(old[2] - p.y) >= 3 || body != null && body.busy();
        boolean swinging = now < swingUntil();
        trackSwingGap(now, p, plat, nav);
        if (mobReachable(plat) && !s.self.circuit.idling(now)) { // the circuit's deliberate pause is neither active nor a stall
            mobMs += dt;
            if (swinging || moving) {
                activeMs += dt;
                idleRun = 0;
                idleCounted = false;
            } else {
                idleMs += dt;
                idleRun += dt;
                if (idleRun > STUCK_MS && !idleCounted) {
                    idleCounted = true;
                    stuckEpisodes++;
                    notes.add(String.format("stuck at %.1fs at %d,%d plat %d (target %d)", (now - t0) / 1000.0, p.x, p.y, plat, targetId()));
                }
            }
        } else {
            idleRun = 0;
            idleCounted = false;
        }
        if (now - traceAt >= 500) {
            traceAt = now;
            Monster tm = s.bot.getMap().getAllMonsters().stream().filter(m -> m.getObjectId() == targetId()).findFirst().orElse(null);
            trace.add(String.format("%.1fs %d,%d plat %d st %d%s", (now - t0) / 1000.0, p.x, p.y, plat, s.bot.getStance(), tm == null ? "" : " -> mob " + tm.getPosition().x + "," + tm.getPosition().y + " plat " + nav.platformAt(tm.getPosition())) + " | " + decisions());
        }
        int t = targetId();
        if (t != 0 && lastTarget != 0 && t != lastTarget && s.bot.getMap().getMonsterByOid(lastTarget) != null) { // a kill is not indecision
            switches++;
            if (recent.isEmpty() || recent.get(recent.size() - 1)[0] != lastTarget) {
                recent.add(new long[]{lastTarget, lastTargetAt});
            }
            recent.add(new long[]{t, now});
            int n = recent.size();
            if (n >= 3 && recent.get(n - 1)[0] == recent.get(n - 3)[0] && now - recent.get(n - 3)[1] < TARGET_FLIP_MS) {
                targetFlips++;
                notes.add(String.format("target flip-flop at %.1fs: mob %d -> %d -> back", (now - t0) / 1000.0, recent.get(n - 3)[0], recent.get(n - 2)[0]));
            }
        }
        if (t != 0) {
            if (t != lastTarget) {
                lastTargetAt = now;
            }
            lastTarget = t;
        }
        int face = b.getStance() & 1;
        ring.add(String.format("%.2f %d,%d st %d %s", (now - t0) / 1000.0, p.x, p.y, b.getStance(), decisions()));
        if (ring.size() > 60) {
            ring.remove(0);
        }
        if (started && face != facing) {
            if (prevFlipAt > 0 && now - prevFlipAt < FLIP_FLOP_MS && now - lastFlipAt < FLIP_FLOP_MS) {
                flipFlops++;
                notes.add(String.format("facing flip-flop at %.1fs", (now - t0) / 1000.0));
                System.out.println("[probe] flip-flop context:\n  " + String.join("\n  ", ring.subList(Math.max(0, ring.size() - 40), ring.size())));
            }
            prevFlipAt = lastFlipAt;
            lastFlipAt = now;
        }
        facing = face;
        boolean onGround = body == null || body.phys.onGround();
        if (ground && !onGround && body != null && !body.phys.hurt() && body.phys.vspeedPxPerSec() < -150) { // a knockback is not a jump
            jumps++;
            if (!jumpTowardMob(nav, plat, p)) {
                pointlessJumps++;
                notes.add(String.format("jump not toward a mob at %.1fs at %d,%d", (now - t0) / 1000.0, p.x, p.y));
            }
        }
        ground = onGround;
        started = true;
    }

    private boolean nearMob(Point p, int plat, BotNav nav) {
        for (Monster m : s.bot.getMap().getAllMonsters()) {
            if (farmable(m) && nav.platformAt(m.getPosition()) == plat && Math.abs(m.getPosition().x - p.x) <= NEAR_PX && Math.abs(m.getPosition().y - p.y) <= NEAR_PX / 5) {
                return true;
            }
        }
        return false;
    }

    private void trackSwingGap(long now, Point p, int plat, BotNav nav) {
        if (plat < 0 || s.self.shopper.running() || !nearMob(p, plat, nav)) {
            nearSince = 0;
            gapCounted = false;
            return;
        }
        if (nearSince == 0) {
            nearSince = now;
        }
        long gap = now - Math.max(nearSince, lastSwingAt);
        if (gap > maxSwingGapMs) {
            maxSwingGapMs = gap;
            gapAt = now - t0;
        }
        if (gap > BotEval.SWING_GAP_MS_MAX && !gapCounted) {
            gapCounted = true;
            swingGaps++;
            notes.add(String.format("no swing for %.1f s with a mob near, at %.1fs at %d,%d (target %d) | %s", gap / 1000.0, (now - t0) / 1000.0, p.x, p.y, targetId(), decisions()));
        }
    }

    /** A jump is explained by his current target being on another platform, or far enough on this one for an air swing (BotStyle.DEFAULT.hopMinPx()). */
    private boolean jumpTowardMob(BotNav nav, int plat, Point p) {
        int id = targetId();
        for (Monster m : s.bot.getMap().getAllMonsters()) {
            if (m.getObjectId() == id) {
                return nav.platformAt(m.getPosition()) != plat || Math.abs(m.getPosition().x - p.x) >= 160 - 40; // the mob walks on between his decision and the jump
            }
        }
        return false;
    }

    private void scanPackets(long now) {
        synchronized (s.ownerClient) {
            for (; packets < s.ownerClient.got.size(); packets++) {
                byte[] p = s.ownerClient.got.get(packets);
                if (BotSim.opcode(p) != SendOpcode.CLOSE_RANGE_ATTACK.getValue() || i32(p, 2) != s.bot.getId()) {
                    continue;
                }
                int skill = (p[8] & 0xFF) > 0 ? i32(p, 9) : 0;
                int targets = (p[6] & 0xFF) >> 4;
                long min = minSwingMs(skill);
                if (!attacks.isEmpty()) {
                    long[] prev = attacks.get(attacks.size() - 1);
                    if (now - t0 - prev[0] < 0.9 * prev[3]) {
                        tooFast++;
                        notes.add(String.format("swing %d ms after the previous (needs >= %d)", now - t0 - prev[0], prev[3]));
                    }
                }
                attacks.add(new long[]{now - t0, skill, targets, min});
                lastSwingAt = now;
                gapCounted = false;
            }
        }
    }

    private static int i32(byte[] p, int at) {
        return (p[at] & 0xFF) | (p[at + 1] & 0xFF) << 8 | (p[at + 2] & 0xFF) << 16 | (p[at + 3] & 0xFF) << 24;
    }

    private long minSwingMs(int skill) {
        int wid = 1302000;
        int speed = BotTiming.speed(BotTiming.weaponSpeed(wid), s.bot.getBuffedValue(BuffStat.BOOSTER));
        long min = Long.MAX_VALUE;
        for (double r : new double[]{0, 0.34, 0.67, 0.99}) {
            min = Math.min(min, BotTiming.move(skill, wid, s.bot.getLevel(), speed, false, r).totalMs());
        }
        return min;
    }

    // ---- results --------------------------------------------------------------------------------------------

    double seconds() {
        return (last - t0) / 1000.0;
    }

    double activePct() {
        return mobMs == 0 ? 100 : 100.0 * activeMs / mobMs;
    }

    double perMin(int n) {
        return n * 60.0 / Math.max(1, seconds());
    }

    int swings(int skill) {
        return (int) attacks.stream().filter(a -> a[1] == skill).count();
    }

    /** Median of swing gaps below 3 s divided by the swing's own minimum time; 0 when fewer than 3 swings. */
    double gapRatio() {
        List<Double> r = new ArrayList<>();
        for (int i = 1; i < attacks.size(); i++) {
            long gap = attacks.get(i)[0] - attacks.get(i - 1)[0];
            if (gap < 3000) {
                r.add(gap / (double) attacks.get(i - 1)[3]);
            }
        }
        if (r.size() < 2) {
            return 0;
        }
        r.sort(null);
        return r.get(r.size() / 2);
    }

    /** "PS 3 / SB 5 / basic 2; with >= 3 targets: SB 4 of 6". */
    String mix() {
        int multi = 0;
        int multiSb = 0;
        for (long[] a : attacks) {
            if (a[2] >= 3) {
                multi++;
                multiSb += a[1] == 1001005 ? 1 : 0;
            }
        }
        return "PS " + swings(1001004) + " / SB " + swings(1001005) + " / basic " + swings(0) + "; 3+ targets: SB " + multiSb + " of " + multi;
    }

    int multiTargetSwings() {
        return (int) attacks.stream().filter(a -> a[2] >= 3).count();
    }

    int multiTargetSb() {
        return (int) attacks.stream().filter(a -> a[2] >= 3 && a[1] == 1001005).count();
    }
}
