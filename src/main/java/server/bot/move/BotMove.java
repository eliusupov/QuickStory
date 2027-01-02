package server.bot.move;

import client.BuffStat;
import client.Character;
import client.Disease;
import net.server.channel.handlers.InnerPortalHandler;
import net.server.channel.handlers.MoveDragonHandler;
import net.server.channel.handlers.MoveSummonHandler;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.fight.BotAttack;
import server.bot.fight.BotEngage;
import server.bot.fight.BotGate;
import server.bot.life.BotPersona;
import server.bot.life.BotTravel;
import server.bot.party.BotFollow;
import server.bot.party.BotKpqPuzzle;
import server.bot.physics.BotPhysics;
import server.maps.Dragon;
import server.maps.MapleMap;
import server.maps.Portal;
import server.maps.Summon;
import server.maps.SummonMovementType;
import tools.PacketCreator;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;

/** Keys to body: walk, jump, the hop in progress, and the movement sent each tick. */
public final class BotMove {
    private final Bot b;
    public final BotRoute route;
    private final BotSwim.Pilot swim = new BotSwim.Pilot();
    private static final MoveDragonHandler MOVE_DRAGON = new MoveDragonHandler();
    private static final MoveSummonHandler MOVE_SUMMON = new MoveSummonHandler();
    private static final InnerPortalHandler INNER_PORTAL = new InnerPortalHandler();
    static final int HOP_UP = 10; // the client puts him this far over the portal (457 of the owner's recorded hops, every one)
    private final BotFollower mir = new BotFollower(BotFollower.MIR, false);
    private final Map<Summon, BotFollower> summons = new IdentityHashMap<>();
    private long navFail;
    private long clearWaitFrom;
    static final int CLEAR_PX = 120, CLEAR_WAIT_MS = 8000; // behavior: a mob this near his landing waits him on the rope (no knockback there), up to this long
    public boolean noWay; // the last go() found no route
    public int passKeys; // direction held in the air of a hop over a mob
    private boolean aloft; // was in the air or on a rope last tick
    public static final double APEX_BAND = 0.3; // share of the take-off speed still counted as the top of the jump
    public boolean airSwing; // swing in the air of the current jump as soon as a mob is in reach
    public double airBand = APEX_BAND; // owner: when in the jump he swings, as the share of take-off speed left (0.7 early, 0.3 a quarter second in, 0 at the top)
    private boolean hopSwung; // the route hop in progress already had its swing
    public MapleMap bodyMap;
    public Point bodyAt;
    public int keys; // held this tick
    static final int FLASH_ROLL_MS = 1500; // a thief tries a jump + Flash Jump on a long straight leg about this often, half the time
    private long flashAt;
    private long pauseUntil, pauseCheckAt;
    private Point flashGoal; // the leg a Flash Jump is meant for, while he is in the air from the jump that starts it
    private int walkX, walkStop, walkKey, walkStep = -1; // this step's plain walk: where to, how near, the key it pressed

    public BotMove(Bot b) {
        this.b = b;
        route = new BotRoute(b::note);
    }

    /** Runs the body with the keys decided this tick and sends the movement the way the client does. */
    public void drive(MapleMap map, long now) {
        if (b.bot == null || b.body == null || now - b.follow.replayAt < BotFollow.REPLAY_QUIET_MS) {
            if (b.bot != null) {
                followers(b.bot.getPosition(), now);
            }
            if (b.body != null) {
                b.body.steer = null;
            }
            return;
        }
        if (map.isTown()) {
            server.bot.fight.BotBuff.dismiss(b.bot, BuffStat.SPEED); // cast in the field or by a party member: he walks a town at his own speed
        }
        Integer speed = b.bot.getBuffedValue(BuffStat.SPEED);
        Integer jump = b.bot.getBuffedValue(BuffStat.JUMP);
        int gearSpeed = 0, gearJump = 0; // the client's speed / jump: 100 + equipped + buffs, capped in setStats
        for (client.inventory.Item it : b.bot.getInventory(client.inventory.InventoryType.EQUIPPED)) {
            if (it instanceof client.inventory.Equip eq) {
                gearSpeed += eq.getSpeed();
                gearJump += eq.getJump();
            }
        }
        int pct = 100 + gearSpeed + (speed == null ? 0 : speed);
        boolean sick = b.bot.hasAnyDisease(); // none for nearly every bot: the checks below are then all false
        if (sick && b.bot.hasDisease(Disease.SLOW)) { // MobSkill.img slow: x is the speed percent he keeps
            pct = Math.min(pct, b.bot.getAllDiseases().get(Disease.SLOW).getRight().getX());
        }
        b.body.phys.setStats(pct, 100 + gearJump + (jump == null ? 0 : jump));
        if (b.body.steer == null && walkStep == b.steps && (keys & (BotPhysics.LEFT | BotPhysics.RIGHT)) == walkKey) { // a long step: the walk key follows the body each physics step and lets go at the spot, as a hop's keys do
            BotPhysics ph = b.body.phys;
            int x = walkX, stop = walkStop;
            b.body.steer = () -> Math.abs(x - ph.xi()) <= stop ? 0 : x < ph.xi() ? BotPhysics.LEFT : BotPhysics.RIGHT;
        }
        boolean confused = sick && b.bot.hasDisease(Disease.CONFUSE), jumps = !sick || b.can(BotGate.Action.JUMP);
        b.body.phys.setImmobile(sick && !b.can(BotGate.Action.MOVE));
        keys = BotGate.keys(keys, BotPhysics.LEFT, BotPhysics.RIGHT, confused);
        if (!jumps) {
            keys &= ~BotPhysics.JUMP;
        }
        java.util.function.IntSupplier hop = b.body.steer;
        if (hop != null) { // the same gates on every physics step's keys
            b.body.steer = () -> {
                int k = BotGate.keys(hop.getAsInt(), BotPhysics.LEFT, BotPhysics.RIGHT, confused);
                return jumps ? k : k & ~BotPhysics.JUMP;
            };
        }
        byte[] move = b.body.advance(now, keys);
        if (move == null && b.bot.getChair() >= 0) {
            move = b.body.flushNow(); // a sitting bot's pose reaches the viewers at once: nothing waits behind a later chair change
        }
        Point at = new Point(b.body.phys.xi(), b.body.phys.yi());
        if (!at.equals(bodyAt) || b.bot.getStance() != b.body.stance()) { // the server's view follows every tick, the broadcast keeps the client's cadence
            bodyAt = at;
            b.bot.setStance(b.body.stance());
            map.movePlayer(b.bot, bodyAt);
        }
        broadcastMove(move);
        followers(at, now);
        if (b.body.phys.fellOut()) { // like the client: back to the map's return point; owner: in a party quest that is its exit, so back to the stage's start
            b.via = BotEvents.Via.WARP.ordinal();
            b.bot.changeMap(b.bot.getEventInstance() != null ? map : map.getReturnMap());
            b.bot.setMapTransitionComplete();
            Character lead = b.leader();
            if (lead != null) {
                b.follow.followMapChange(lead);
            }
        }
    }

    /** Up at a portal. One to a spot on the same map is the client's own hop, no map change: a map change took him off the viewers' screens and back on. */
    public void enter(Portal p) {
        MapleMap map = b.bot.getMap();
        Portal to = b.body == null || p.getScriptName() != null || p.getTargetMapId() != map.getId() ? null : map.getPortal(p.getTarget());
        if (to == null) {
            BotTravel.changeMap(b.bot, p.getName());
        } else if (!b.body.hopping()) {
            Point at = to.getPosition();
            INNER_PORTAL.handlePacket(BotPackets.in(BotActs.innerPortal(p.getName(), b.body.phys.xi(), b.body.phys.yi(), at.x, at.y)), b.bot.getClient());
            b.body.hop(at.x, at.y - HOP_UP);
        }
    }

    /** Mir and his summons keep up with him, walking or not. */
    private void followers(Point at, long now) {
        Character c = b.bot;
        Dragon d = c.getDragon();
        if (d != null) {
            mir.follow(c, d, at, now, (from, frags) -> MOVE_DRAGON.handlePacket(BotPackets.in(BotActs.moveDragon(from.x, from.y, frags)), c.getClient()));
        }
        if (c.isSummonsEmpty()) {
            summons.clear();
            return;
        }
        Collection<Summon> out = new ArrayList<>(c.getSummonsValues());
        summons.keySet().removeIf(s -> !out.contains(s));
        for (Summon s : out) {
            if (s.getMovementType() != SummonMovementType.STATIONARY) {
                follower(s).follow(c, s, at, now, (from, frags) -> MOVE_SUMMON.handlePacket(BotPackets.in(BotActs.moveSummon(s.getObjectId(), from.x, from.y, frags)), c.getClient()));
            }
        }
    }

    private BotFollower follower(Summon s) {
        return summons.computeIfAbsent(s, BotFollower::of);
    }

    /** A summon of his attacks: it holds still until `until`. */
    public void summonBusy(Summon s, long until) {
        follower(s).busy(until);
    }

    /** A floor with no way off (the pit under a map) that a touch portal (type 3) to another map stands over: like the client, walking into it takes him out. */
    private boolean touchOut(MapleMap map, BotNav.Plat on, Point pos) {
        server.maps.Portal out = null;
        for (server.maps.Portal p : map.getPortals()) {
            Point at = p.getPosition();
            if (p.getType() == 3 && p.getTargetMapId() != map.getId() && p.getTargetMapId() != 999999999 && at.x >= on.x1() && at.x <= on.x2() && at.y <= on.y() && on.y() - at.y <= 120
                    && (out == null || Math.abs(at.x - pos.x) < Math.abs(out.getPosition().x - pos.x))) {
                out = p;
            }
        }
        if (out == null) {
            return false;
        }
        if (Math.abs(out.getPosition().x - pos.x) <= BotBody.ARRIVE) {
            BotTravel.changeMap(b.bot, out.getName());
            return true;
        }
        return walk(map, pos, new Point(out.getPosition().x, on.y()), 0);
    }

    public void flush() {
        if (b.body != null && b.bot.getMap() != null) {
            broadcastMove(b.body.flushNow());
        }
    }

    private void broadcastMove(byte[] move) {
        if (move != null) {
            b.bot.getMap().broadcastMessage(b.bot, PacketCreator.movePlayer(b.bot.getId(), BotPackets.in(move), move.length), false);
        }
    }

    /** Holds the keys of the hop in progress while he is in the air or on a rope; true when that took this tick. */
    public boolean inMotion() {
        if (b.body == null || !b.body.busy() || b.body.phys.state() == BotPhysics.SWIM && !b.body.phys.hurt()) { // swimming: go() steers him every tick
            airSwing = false;
            airBand = APEX_BAND;
            hopSwung = false;
            passKeys = 0;
            flashGoal = null;
            if (aloft) { // landed: the hop is over, its air steering must not turn him again after a knockback or the next jump
                aloft = false;
                route.plan = null;
            }
            return false;
        }
        aloft = true;
        trapClear = null;
        if (b.body.phys.hurt()) { // knocked back: he holds against the push, as a player presses on through a hit
            b.body.steer = null;
            keys |= b.body.phys.hspeedPxPerSec() > 0 ? BotPhysics.LEFT : BotPhysics.RIGHT;
            return true;
        }
        if (flashGoal != null && !b.body.phys.climbing()) {
            BotSkillMove.tryFlashJump(b.bot, b.body, flashGoal, b.castMp);
            keys |= flashGoal.x < b.body.phys.xi() ? BotPhysics.LEFT : BotPhysics.RIGHT;
            if (b.body.phys.vspeedPxPerSec() > 0) { // one try per jump, taken on the way up
                flashGoal = null;
            }
        }
        if ((airSwing || b.engage.fighting && route.plan != null && !hopSwung) && BotEngage.airborneAttacks(b.bot.getJob().getId()) && !b.body.phys.climbing() && b.body.phys.vspeedPxPerSec() >= -airBand * BotPhysics.JUMP_PX_S) { // thrown in the air, not on take-off
            BotAttack.Swing sw = b.engage.swing(b.bot.getMap(), b.bot.getPosition(), null);
            if (sw != null) {
                flush(); // the viewers see him in the air before the throw, not on the ground
                b.engage.attack(sw);
                airSwing = false;
                airBand = APEX_BAND;
                hopSwung = true;
            }
        }
        keys |= route.busy(BotNav.of(b.bot.getMap()), b.body) | passKeys;
        return true;
    }

    /** The KPQ puzzle's walk or climb toward `spot` (null: down off the rope he hangs on); false when there is no way. */
    public boolean reachSpot(MapleMap map, Point pos, Point spot, boolean rope) {
        BotNav nav = BotNav.of(map);
        if (nav == null || b.body == null) {
            return false;
        }
        int k = BotKpqPuzzle.step(nav, b.body, route, pos, spot, rope);
        keys |= Math.max(0, k);
        return k >= 0;
    }

    /** Holds a direction key toward `to`; false when already within `stop` px (or no body). */
    public boolean walk(MapleMap map, Point pos, Point to, int stop) {
        int dx = to.x - pos.x;
        if (b.body == null || Math.abs(dx) <= stop) {
            return false;
        }
        if (BotSkillMove.tryTeleport(b.bot, b.body, BotNav.of(map), to, b.castMp) || BotSkillMove.tryFlashJump(b.bot, b.body, to, b.castMp)) {
            return true;
        }
        keys |= dx < 0 ? BotPhysics.LEFT : BotPhysics.RIGHT;
        walkX = to.x;
        walkStop = stop;
        walkKey = dx < 0 ? BotPhysics.LEFT : BotPhysics.RIGHT;
        walkStep = b.steps;
        long now = server.bot.BotClock.now();
        if (b.body.phys.onGround() && Math.abs(dx) >= BotSkillMove.FLASH_MIN_LEG && now >= flashAt && BotSkillMove.hasFlashJump(b.bot)) {
            flashAt = now + FLASH_ROLL_MS;
            if (Bot.rng().nextBoolean() && b.can(BotGate.Action.JUMP)) {
                keys |= BotPhysics.JUMP;
                flashGoal = to;
            }
        }
        return true;
    }

    /** A walk with nothing urgent stops now and then, as the owner's does (BotPath.STOP_PER_S, STOP_MS); true while he stands. A casual bot sometimes turns on the spot at the start (the key press idle() uses). */
    public boolean dawdle(long now) {
        if (b.body == null || !b.body.phys.onGround() || b.body.busy()) {
            return false;
        }
        if (now < pauseUntil) {
            return true;
        }
        long dt = Math.min(now - pauseCheckAt, 1000);
        pauseCheckAt = now;
        if (dt <= 0 || Bot.rng().nextDouble() >= BotPath.STOP_PER_S * dt / 1000) {
            return false;
        }
        pauseUntil = now + BotPath.stopMs(Bot.rng());
        if (route.who != null && route.who.style() == BotPath.Style.CASUAL && Bot.rng().nextBoolean()) {
            keys |= b.body.phys.facingRight() ? BotPhysics.LEFT : BotPhysics.RIGHT; // a one-sample tap: he faces the other way
        }
        return true;
    }

    /** Keys toward `to`, across platforms when needed; false when within `stop` px or no way there. */
    private static final int ROPE_OFF_PX = 10; // behaviour: this close under a floor, a jump off the rope lands on it

    public boolean go(MapleMap map, Point pos, Point to, int stop) {
        noWay = false;
        BotNav nav = BotNav.of(map);
        if (nav == null && b.body != null && BotSwim.swimMap(map)) {
            int k = swim.keys(map, b.body, to, stop, server.bot.BotClock.now());
            if (k == BotSwim.Pilot.NO_WAY) {
                noWay = true;
                long fail = -(to.x * 100_000L + to.y);
                if (navFail != fail) { // c=2: no way swimming, a/b the spot
                    navFail = fail;
                    BotEvents.emit(b.bot, BotEvents.Kind.NAV_FAIL, to.x, to.y, 2, 0);
                }
            } else if (k >= 0) {
                keys |= k;
            }
            return k >= 0;
        }
        if (nav == null || b.body == null) {
            return false;
        }
        if (route.who == null) {
            BotPersona.Persona p = BotPersona.of(b.bot);
            route.who = BotPath.Profile.of(b.bot.getId(), p.risk());
        }
        int from = nav.platformOf(b.body.phys, pos);
        int dest = nav.platformAt(to);
        if (from < 0 || dest < 0) {
            return false;
        }
        route.landed(from);
        if (nav.graph.getOrDefault(from, java.util.List.of()).isEmpty() && touchOut(map, nav.plats.get(from), pos)) {
            return true;
        }
        if (from == dest && b.body.phys.climbing()) { // on a rope by the platform's floor (platformAt reads him as on it): to its height, then off toward its middle
            BotNav.Plat p = nav.plats.get(dest);
            route.plan = null;
            boolean level = b.body.phys.atTop() || pos.y >= p.y() && pos.y - p.y() <= ROPE_OFF_PX;
            keys |= level ? BotPhysics.JUMP | (p.cx() < pos.x ? BotPhysics.LEFT : BotPhysics.RIGHT) : pos.y < p.y() ? BotPhysics.DOWN : BotPhysics.UP;
            return true;
        }
        if (from == dest) {
            route.plan = null;
            return walk(map, pos, to, stop);
        }
        int k = route.toward(nav, b.body, from, dest, pos.x);
        if (k < 0) {
            noWay = true;
            b.note("route", "no route from platform " + from + " to " + dest);
            if (navFail != from * 100_000L + dest) {
                navFail = from * 100_000L + dest;
                BotEvents.emit(b.bot, BotEvents.Kind.NAV_FAIL, from, dest, 0, 0);
            }
            return false;
        }
        if (route.plan.kind() == BotNav.Kind.PORTAL && b.body.phys.onGround() && Math.abs(pos.x - route.plan.x()) <= BotBody.ARRIVE) {
            map.getPortals().stream().filter(p -> p.getTargetMapId() == map.getId()).min(java.util.Comparator.comparingDouble(p -> p.getPosition().distance(pos)))
                    .ifPresent(this::enter);
            return true;
        }
        if (b.body.phys.climbing() && (k & BotPhysics.JUMP) != 0 && (k & (BotPhysics.LEFT | BotPhysics.RIGHT)) != 0 && mobAt(map, BotNavGraph.arriveX(route.plan), nav.plats.get(route.plan.to()).y())) {
            long now = server.bot.BotClock.now();
            clearWaitFrom = clearWaitFrom == 0 ? now : clearWaitFrom;
            if (now - clearWaitFrom < CLEAR_WAIT_MS) {
                b.body.steer = null;
                return true;
            }
        } else {
            clearWaitFrom = 0;
        }
        if (b.body.phys.onGround() && route.plan != null && waitsForTrap(map, nav, pos)) {
            return true;
        }
        if (route.plan != null && BotSkillMove.alongWalk(b.bot, b.body, nav, route.plan, b.castMp)) {
            return true;
        }
        keys |= k;
        return true;
    }

    private static final int TRAP_WAIT_MS = 2500, TRAP_STAY_MS = 200, TRAP_MARGIN_MS = 100; // behaviour: one turn of a trap; how long he still stands where a hop put him before the next takes him off; how near a trap in time he dares
    private BotNav.Edge trapClear; // the hop he found clear: taken without another look
    private long trapWaitFrom;

    /** A hop a trap would meet waits for the trap's gap on a spot no trap reaches. His own hop is run ahead on a copy of his body; only on maps with such traps, until it is clear. */
    private boolean waitsForTrap(MapleMap map, BotNav nav, Point pos) {
        BotNav.Edge e = route.plan;
        if (e.kind() != BotNav.Kind.JUMP || e == trapClear || !server.bot.fight.BotHazard.timed(map.getId())) {
            return false;
        }
        long now = server.bot.BotClock.now();
        if (trapWaitFrom == 0) {
            trapWaitFrom = now;
        }
        if (now - trapWaitFrom < TRAP_WAIT_MS && !server.bot.fight.BotHazard.trapped(map.getId(), pos.x, pos.y, -1) && meetsTrap(map, nav, e, now)) {
            b.body.steer = null;
            return true;
        }
        trapWaitFrom = 0;
        trapClear = e;
        return false;
    }

    private boolean meetsTrap(MapleMap map, BotNav nav, BotNav.Edge e, long now) {
        BotBody ghost = new BotBody(nav.field, b.body.phys.xi(), b.body.phys.yi(), 0);
        ghost.phys.setStats(b.body.phys.speedStat(), b.body.phys.jumpStat());
        long landed = 0;
        for (long t = 50; t <= BotNavGraph.CARRY_MS && (landed == 0 || t - landed < TRAP_STAY_MS); t += 50) {
            ghost.advance(t, landed != 0 ? 0 : ghost.keys(e, nav.plats.get(e.from()), nav.plats.get(e.to())));
            if (landed == 0 && !ghost.busy() && nav.platformOf(ghost.phys, new Point(ghost.phys.xi(), ghost.phys.yi())) != e.from()) {
                landed = t;
            }
            for (int off = -TRAP_MARGIN_MS; off <= TRAP_MARGIN_MS; off += TRAP_MARGIN_MS) {
                if (server.bot.fight.BotHazard.trapped(map.getId(), ghost.phys.xi(), ghost.phys.yi(), now + t + off)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean mobAt(MapleMap map, int x, int y) {
        return map.getAllMonsters().stream().anyMatch(m -> m.isAlive() && !m.getStats().isFriendly() && m.getPADamage() > 0
                && Math.abs(m.getPosition().x - x) < CLEAR_PX && Math.abs(m.getPosition().y - y) < CLEAR_PX / 2);
    }

    public void jump() {
        keys |= BotPhysics.JUMP;
        route.plan = null;
    }

    /** Stands still, turning toward `toward` with a direction key when he faces the other way. */
    public void idle(MapleMap map, Point pos, Point toward) {
        if (b.body != null && b.body.phys.onGround() && toward.x != pos.x && b.body.phys.facingRight() == toward.x < pos.x) {
            keys |= toward.x < pos.x ? BotPhysics.LEFT : BotPhysics.RIGHT;
        }
    }
}
