package server.bot.fight;

import client.Character;
import client.inventory.Item;
import net.server.channel.handlers.AbstractDealDamageHandler;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotEvents;
import server.bot.life.BotWorldTown;
import server.bot.move.BotNav;
import server.bot.physics.BotPhysics;
import server.bot.shop.BotPotion;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapleMap;

import java.awt.Point;

/** The farm and fight step: swing, loot or walk to a mob, hop, return to the leader or spot. */
public final class BotEngage {
    public static final int IDLE_MS = 60_000;
    private static final double DARKNESS_HIT = 0.2; // client: darkness lets a line hit with 20% chance, else 0, whatever ACC
    static final int BODY_PX = 10; // BotFight.box margin: a mob this close is inside the swing box on either side
    private static final int HOP_PX = 100; // platform he needs ahead of a jump attack so he lands on it
    private static final int ARRIVE_PX = 3; // closest he walks to a mob he cannot yet hit
    private static final int THREAT_PX = 100; // behavior: a mob this near may touch him before he acts again
    private static final int BRACE_AHEAD_MS = 300; // behavior: on his way he braces this long before his invincibility ends

    private final Bot b;
    static final long GLUE_QUIET_MS = 3000; // behaviour: the leader's moves are not replayed this long
    static final int TOWN_LEASH_PX = 700;    // behaviour: in town he strays this far from his leader
    public boolean fighting;
    public boolean returning;
    private long engageAt;
    private int hopRollId; // the target the hop chance was rolled for
    private boolean hop;
    private int engaged;
    private boolean jumping; // a claw thrower mid jump-throw rhythm: jump, throw at the top, land, jump again
    private long idleSince, idleLast;
    private long lastFightAt;
    /** Damage % of his last attack times its lines, over 100 (a basic attack = 1): how hard he hits for hits-to-kill (BotGear.score). ponytail: Shadow Partner and charges left out. */
    public double power = 1;
    private long dropAt; // the next 50k stack a Shadower drops for a boss

    public BotEngage(Bot b) {
        this.b = b;
    }

    public static boolean fighting(long now, long ownerHitAt, boolean sameMap, boolean hasTarget) {
        return sameMap && hasTarget && now - ownerHitAt < IDLE_MS;
    }

    private int weaponId() {
        Item w = b.weapon();
        return w == null ? 0 : w.getItemId();
    }

    public BotAttack.Swing swing(MapleMap map, Point pos, Boolean left) {
        BotAttack fam = BotAttack.family(b.bot.getJob().getId(), weaponId());
        BotAttack.Swing sw = fam.pick(b, map, pos, left);
        if (sw == null || !sw.mobs().stream().allMatch(m -> inServerRange(sw.skill(), fam, m))) {
            return null;
        }
        power = sw.fx() == null ? 1 : Math.max(1, (fam == BotMagic.INSTANCE ? sw.fx().getMatk() : sw.fx().getDamage()) / 100.0 * BotRanged.lines(sw.fx()));
        return sw;
    }

    /** The swing he would make from `pos` (a spot he is not at yet): planning only, the server's reach is checked when he swings. */
    public BotAttack.Swing reach(MapleMap map, Point pos, Boolean left) {
        return BotAttack.family(b.bot.getJob().getId(), weaponId()).pick(b, map, pos, left);
    }

    /** The server's own attack distance rule: a hit past it is a DISTANCE_HACK alert, so he walks closer instead. */
    private boolean inServerRange(int skill, BotAttack fam, Monster m) {
        return b.bot.getPosition().distanceSq(m.getPosition()) <= AbstractDealDamageHandler.distanceToDetect(b.bot, skill, fam == BotRanged.INSTANCE, fam == BotMagic.INSTANCE);
    }

    /** On the ground he turns to the swing's side first, and swings once the viewers see him turned. */
    private boolean turned(boolean left) {
        if (b.body == null || !b.body.phys.onGround()) {
            return true;
        }
        if (b.body.phys.facingRight() == left) {
            b.move.keys |= left ? BotPhysics.LEFT : BotPhysics.RIGHT;
            return false;
        }
        if (b.body.turnDue()) {
            b.move.flush();
        }
        return b.body.turnShown();
    }

    public void attack(BotAttack.Swing sw) {
        if (b.body != null && b.body.phys.state() == BotPhysics.FALL && !airborneAttacks(b.bot.getJob().getId()) || !turned(sw.left())) {
            return;
        }
        long hp = 0;
        for (Monster m : sw.mobs()) {
            hp += m.getHp();
        }
        for (Monster m : sw.mobs()) {
            // a steal only from a real player still on the map: a bot or someone who left is no one to steal from
            if (m.damagedByOtherThan(id -> id == b.bot.getId() || b.bot.isPartyMember(id) || !(b.bot.getMap().getCharacterById(id) instanceof Character o) || o.getClient() instanceof BotClient)) {
                BotEvents.emit(b.bot, BotEvents.Kind.KS, m.getId(), 0, 0, 0);
            }
        }
        BotAttack.family(b.bot.getJob().getId(), weaponId()).send(b, sw);
        for (Monster m : sw.mobs()) {
            hp -= m.getHp();
            if (!m.isAlive()) {
                b.stats.kills++;
                b.stats.killsEver++;
            }
        }
        b.stats.dealt += hp;
        if (hp > 0) {
            b.stats.dealtAt = server.bot.BotClock.now();
        }
        b.rest.winDealt += hp;
        b.stats.skill(sw.skill(), sw.fx() == null ? 0 : sw.fx().getMpCon(), sw.mobs().size());
    }

    public void tick(MapleMap map, Point pos, long now, Character lead, boolean sameMap) {
        boolean here = sameMap || b.farmSpot != null || lead == null;
        boolean ready = BotNav.of(map) != null && now >= b.target.followUntil;
        boolean recent = ready && here && (b.farm || b.farmSpot != null || now - b.ownerHitAt < IDLE_MS);
        if (recent && BotTarget.awayFromSpot(BotNav.of(map), pos, b.farmSpot)) {
            b.note("mode", "travel to farm spot");
            if (b.move.go(map, pos, b.farmSpot, b.style.followDist())) {
                return;
            }
        }
        Monster mob = recent ? b.target.target(map, pos) : null;
        MapItem loot = recent && (fighting || now - lastFightAt < BotLoot.LOOT_SWEEP_MS) ? b.loot.nearestLoot(map, pos, mob == null || b.loot.inRound() || BotTarget.awayFrom(map, pos, mob) || b.camp.spot != null && Math.abs(mob.getPosition().x - pos.x) > b.style.lootWaitsPx() && BotNav.of(map).platformAt(pos) == b.camp.spot.plat()) : null;
        if (recent && b.farmSpot == null && mob == null && loot == null && (b.circuit.active() || b.camp.spotBack != null)) { // circuit: nothing to fight here yet
            Point trip = b.circuit.active() ? b.circuit.travel() : b.camp.spotBack;
            BotAttack.Swing onTheWay = trip == null || b.circuit.leaving() ? null : swing(map, pos, null);
            if (onTheWay != null) {
                mob = onTheWay.mobs().get(0);
            } else {
                b.note("mode", trip == null ? "farm: wait on platform" : "farm: travel to next platform");
                returning = false;
                if (trip == null || b.move.go(map, pos, trip, b.style.followDist())) {
                    return;
                }
                b.circuit.blocked();
            }
        }
        if (fighting(now, b.farm || b.farmSpot != null ? now : b.ownerHitAt, here, mob != null || loot != null)) {
            if (!fighting) {
                b.target.progressAt = b.target.stuckSince = now;
            }
            fighting = true;
            lastFightAt = now;
            b.note("mode", "fight");
            b.follow.queue.removeIf(m -> m.data() != null); // owner's walking is not replayed after a fight
            fight(map, pos, now, mob, loot, b.loot.round(loot, now, halfKilled(map)));
            return;
        }
        if (fighting) {
            fighting = false;
            returning = here && (b.farmSpot != null || lead != null);
        }
        if (returning && here) {
            b.note("mode", "return to " + (b.farmSpot != null ? "farm spot" : "leader"));
            b.follow.queue.clear();
            Point op = b.farmSpot != null ? b.farmSpot : lead.getPosition();
            if (b.move.go(map, pos, op, b.style.followDist())) {
                return;
            }
            b.move.idle(map, pos, op);
            returning = false;
            return;
        }
        returning = false;
        if (lead != null && sameMap && b.farmSpot == null && !b.circuit.follow && map.isTown() && townWith(map, pos, now, lead)) {
            return;
        }
        if (lead == null && b.farmSpot == null && !b.travel.active() && b.solo.map() < 0 && BotWorldTown.idleTown(b, map, pos, now)) {
            return;
        }
        b.note("mode", b.farmSpot != null ? "hold farm spot" : lead != null ? "follow leader" : "idle");
        if (b.farmSpot == null && lead == null) {
            if (now - idleLast > 2000) {
                idleSince = now;
            }
            idleLast = now;
            if (now - idleSince > 10_000) {
                BotEvents.emit(b.bot, BotEvents.Kind.IDLE, (int) (now - idleSince), 0, 0, 0, b.target.idleWhy(map));
                idleSince = now;
            }
        }
        if (b.farmSpot != null) {
            b.follow.queue.clear();
            returning = BotNav.of(map) != null && BotNav.of(map).platformAt(pos) != BotNav.of(map).platformAt(b.farmSpot);
            return;
        }
        b.follow.replay(map, now);
        if (lead != null && sameMap && b.farmSpot == null && now - b.follow.replayAt > GLUE_QUIET_MS && !b.move.inMotion()) {
            b.move.go(map, pos, lead.getPosition(), b.style.followDist()); // the leader stopped walking: he comes to him on his own feet, never waits on a rope or ledge
        }
    }

    /** In a town with his leader: he lives the town near him and walks back when he is far, instead of trailing his moves. */
    private boolean townWith(MapleMap map, Point pos, long now, Character lead) {
        b.follow.queue.clear();
        if (Math.abs(pos.x - lead.getPosition().x) > TOWN_LEASH_PX || Math.abs(pos.y - lead.getPosition().y) > TOWN_LEASH_PX / 2) {
            b.note("mode", "town: back to leader");
            return b.move.go(map, pos, lead.getPosition(), b.style.followDist());
        }
        b.note("mode", "town: near leader");
        BotWorldTown.idleTown(b, map, pos, now);
        return true;
    }

    public void fight(MapleMap map, Point pos, long now, Monster mob, MapItem loot) {
        fight(map, pos, now, mob, loot, false);
    }

    /** A trip passes a drop on his platform: he takes it before he walks on, mobs in reach or not: a new kill is new loot. */
    public boolean lootOnTrip(MapleMap map, Point pos, long now) {
        MapItem loot = BotNav.of(map) == null ? null : b.loot.nearestLoot(map, pos, false);
        if (loot == null) {
            return false;
        }
        fight(map, pos, now, null, loot, true);
        return true;
    }

    /** The mob he is on is hurt and alive: he finishes it before he turns to the loot. */
    private boolean halfKilled(MapleMap map) {
        Monster m = map.getMonsterByOid(engaged);
        return m != null && m.isAlive() && m.getHp() < m.getMaxHp();
    }

    /** needed: the loot comes before the mobs in reach like a prized drop: what his task needs (a PQ coupon), or his loot round. */
    public void fight(MapleMap map, Point pos, long now, Monster mob, MapItem loot, boolean needed) {
        boolean grab = loot != null && (needed || BotLoot.prized(loot)) && b.bot.getHp() >= BotPotion.hpLine(b.bot.getJob().getId(), b.bot.getCurrentMaxHp(), 0); // a scroll, equip or star beats the fight unless he is in danger
        boolean toLoot = loot != null && (grab || mob == null);
        if (toLoot && loot.getObjectId() != bracedLoot) {
            bracedLoot = loot.getObjectId();
            bracedSince = now;
        }
        boolean fedUp = toLoot && now - bracedSince > BRACE_LOOT_MS; // a mob by the drop: the brace and the walk to it pulled him back and forth for good (LPQ stage 3), so after a while he just takes it
        if (!fedUp && brace(map, pos, toLoot ? loot.getPosition() : mob != null ? mob.getPosition() : pos, now)) {
            b.backstep = false; // else the step back and the brace pull him back and forth, and neither lets him shoot
            b.target.stuck(mob != null ? mob.getObjectId() : loot != null ? loot.getObjectId() : 0, pos, pos, true, now);
            return;
        }
        boolean leaving = b.circuit.leaving() && (mob == null || !onTop(pos, mob.getPosition())); // a mob on top of him is hit, whatever the platform he is leaving
        // a mob within the box's 10 px margin (BotFight.box) is hit facing either way: no turn for a ground mob's ~11 px 90 ms steps
        BotAttack.Swing sw = leaving ? null : swing(map, pos, mob == null || b.body == null ? null : Math.abs(mob.getPosition().x - pos.x) <= 10 ? (Boolean) !b.body.phys.facingRight() : mob.getPosition().x < pos.x);
        if (sw == null && mob != null && !leaving) { // a mob on his platform in reach on the other side is killed before he walks on
            BotAttack.Swing behind = swing(map, pos, null);
            sw = behind != null && !BotTarget.awayFrom(map, pos, behind.mobs().get(0)) ? behind : null;
        }
        boolean acted = false;
        int id;
        Point goal;
        if (!grab && sw == null && mob != null && mob.getObjectId() == engaged && now < engageAt && !leaving) { // turned to it a moment ago: he waits for it, he does not walk off and turn back
            id = engaged;
            goal = mob.getPosition();
            b.move.idle(map, pos, goal);
        } else if (sw != null && !grab) {
            b.castMp = sw.fx() == null ? 0 : BotAttack.family(b.bot.getJob().getId(), weaponId()) == BotMagic.INSTANCE ? BotMagic.mpCost(b.bot, sw.fx()) : sw.fx().getMpCon();
            id = sw.mobs().get(0).getObjectId();
            b.note("plan", (sw.skill() == 0 ? "basic attack" : "skill " + sw.skill()) + " on " + sw.mobs().size() + " mob(s), facing " + (sw.left() ? "left" : "right"));
            goal = sw.mobs().get(0).getPosition();
            Point away = b.backstep && b.body != null ? BotRanged.away(b.bot, BotNav.of(map), b.body.phys, pos, sw) : null;
            b.backstep = away != null;
            if (away != null && b.move.walk(map, pos, away, 5)) {
                b.target.stuck(id, pos, away, false, now);
                return;
            }
            boolean facing = b.body != null && b.body.phys.state() == BotPhysics.STAND && b.body.phys.facingRight() != sw.left() // stood and turned on an earlier tick
                    && b.can(BotGate.Action.ATTACK);
            b.move.idle(map, pos, new Point(pos.x + (sw.left() ? -1 : 1), pos.y));
            if (sw.mobs().stream().noneMatch(m -> m.getObjectId() == engaged)) {
                engaged = id;
                jumping = false;
                engageAt = now + b.style.reactMinMs() + (long) (Bot.rng().nextDouble() * b.style.reactSpreadMs());
            }
            if (facing && now >= engageAt) {
                if (now >= dropAt && BotMesoExplosion.prep(b, sw)) {
                    dropAt = now + BotPotion.cooldownMs(Bot.rng()); // an inventory action, at an item use's pace
                } else if (!jumpShot(map, pos, sw)) {
                    attack(sw);
                }
                acted = b.target.damaging(sw.mobs().get(0), now);
            }
        } else if (loot != null && (grab || mob == null || b.loot.lootMode(now, BotTarget.awayFrom(map, pos, mob) || loot.age() >= BotLoot.LOOT_LATE_MS || BotLoot.lootFirst(b.style, pos, mob, loot.getPosition(), loot.getObjectId() == b.loot.lootId)))) {
            id = loot.getObjectId();
            b.note("target", "loot " + id);
            b.loot.lootId = id;
            goal = loot.getPosition();
            b.move.go(map, pos, goal, 10);
            if (b.move.noWay) {
                b.target.ignored.put(id, now + 3000);
            } else if (BotLoot.inPickupRange(pos, goal, loot)) { // like the client: only what lies in his pick-up box, never from afar
                b.loot.pickUp(loot, id, now);
                acted = true;
            }
        } else {
            id = mob.getObjectId();
            b.loot.lootId = 0;
            b.note("target", "mob " + mob.getId() + " oid " + id + " at " + mob.getPosition().x + "," + mob.getPosition().y);
            goal = mob.getPosition();
            Item w = b.weapon();
            if (hopRollId != id) {
                hopRollId = id;
                hop = Bot.rng().nextDouble() < b.style.hopChance();
            }
            if (ledgeShot(pos, goal, standOff(w == null ? 0 : w.getItemId()))) {
                b.move.airSwing = true;
                b.move.airBand = 0; // the mob on the ledge above: thrown from the top of the jump
                b.move.jump();
            } else if (!b.move.go(map, pos, goal, standOff(w == null ? 0 : w.getItemId()))) {
                // no swing reaches it from here (sw is null): on his own platform, close in until one does (mob on a lower step, body out of the box)
                if (!(BotNav.of(map).platformAt(goal) == BotNav.of(map).platformAt(pos) && b.move.walk(map, pos, goal, ARRIVE_PX))) {
                    b.move.idle(map, pos, goal);
                }
            } else if (hop && Math.abs(goal.x - pos.x) > b.style.hopMinPx() && BotNav.of(map).platformAt(goal) == BotNav.of(map).platformAt(pos) && b.can(BotGate.Action.JUMP) && airborneAttacks(b.bot.getJob().getId())
                    && (!melee() || blocked(map, pos, goal, id))) { // an air swing needs the mob on his own platform
                hop = false;
                b.move.airSwing = true;
                b.move.jump();
            }
        }
        b.target.stuck(id, pos, goal, acted, now);
    }

    private static final long BRACE_LOOT_MS = 3000; // behaviour
    private int bracedLoot;
    private long bracedSince;

    /** A hit from a mob near him would throw him off his platform (on his way elsewhere: below his goal, from where he must climb again): he walks toward its middle, through the mob if it stands there, so the knockback throws him inward. On his way, the invincibility after a hit carries him past the mobs. */
    private boolean brace(MapleMap map, Point pos, Point goal, long now) {
        BotNav nav = BotNav.of(map);
        if (b.body == null || nav == null || !b.body.phys.onGround()) {
            return false;
        }
        int here = nav.platformOf(b.body.phys, pos);
        boolean fighting = nav.platformAt(goal) == here;
        if (!fighting && now < b.hurt.invincibleUntil - BRACE_AHEAD_MS) {
            return false;
        }
        BotNav.Plat p = nav.plats.get(here);
        if (p == null || Math.abs(p.cx() - pos.x) <= ARRIVE_PX) {
            return false;
        }
        int v = b.hurt.knockPxS();
        for (Monster m : b.target.monsters(map)) {
            Point mp = m.getPosition();
            if (m.isAlive() && !m.getStats().isFriendly() && Math.abs(mp.x - pos.x) <= THREAT_PX && Math.abs(mp.y - pos.y) <= THREAT_PX && nav.platformAt(mp) == here) {
                boolean left = mp.x > pos.x; // the knockback goes away from the mob; no key held: a swing in progress locks his body
                Point land = b.body.phys.knockLanding(left ? -v : v, -v, 0);
                if (land == null || nav.platformAt(land) != here && (fighting || nav.platformAt(land) != nav.platformAt(goal) && land.y > Math.max(pos.y, goal.y))) {
                    b.note("plan", "brace: toward the middle of platform " + here);
                    return b.move.walk(map, pos, p.centre(), ARRIVE_PX);
                }
            }
        }
        return false;
    }

    /** A mob on a ledge above him, within the jump's rise and in reach sideways: he jumps and shoots it instead of walking round. */
    private boolean ledgeShot(Point pos, Point mob, int reachPx) {
        int above = pos.y - mob.y;
        double apex = BotPhysics.JUMP_PX_S * BotPhysics.JUMP_PX_S / (2 * BotPhysics.GRAVITY_PX_S2);
        return b.body != null && airborneAttacks(b.bot.getJob().getId()) && b.body.phys.onGround() && above >= BotRanged.Spacing.of(b.bot.getJob().getId()).jumpAttackIfTargetAbovePx() && above <= apex
                && Math.abs(mob.x - pos.x) <= reachPx && b.can(BotGate.Action.JUMP);
    }

    /** Launches a jump attack with the class's jump_attack_rate: forward at the target, or (shooters) away from it, firing at the top of the jump; false when he stays and swings. */
    private boolean jumpShot(MapleMap map, Point pos, BotAttack.Swing sw) {
        BotRanged.Spacing sp = BotRanged.Spacing.of(b.bot.getJob().getId());
        BotNav nav = BotNav.of(map);
        int k = b.body == null ? -1 : nav.platformOf(b.body.phys, pos);
        if (k < 0 || melee() || !b.can(BotGate.Action.JUMP) || !jumping && Bot.rng().nextDouble() >= sp.jumpAttackRate()) {
            jumping = false;
            return false;
        }
        boolean toward = BotAttack.family(b.bot.getJob().getId(), weaponId()) != BotRanged.INSTANCE || Bot.rng().nextBoolean();
        boolean left = toward == sw.left();
        BotNav.Plat pl = nav.plats.get(k);
        if (left ? pos.x - HOP_PX < pl.x1() : pos.x + HOP_PX > pl.x2()) {
            jumping = false;
            return false;
        }
        jumping = server.bot.JobFamily.branch(b.bot.getJob().getId()) == 4;
        b.move.passKeys = left ? BotPhysics.LEFT : BotPhysics.RIGHT;
        b.move.airSwing = true;
        b.move.airBand = new double[]{0.7, 0.3, 0}[Bot.rng().nextInt(3)]; // owner: early, a quarter second in, or at the top
        b.move.jump();
        return true;
    }

    /** The owner's rule: magicians (2xx) and archers (3xx) never attack in the air. The client refuses an Aran's swings there (0x988c9c). */
    public static boolean airborneAttacks(int job) {
        int cls = job / 100 % 10;
        return cls != 2 && cls != 3 && !BotAran.aran(job);
    }

    private boolean melee() {
        BotAttack fam = BotAttack.family(b.bot.getJob().getId(), weaponId());
        return fam == BotMelee.INSTANCE || fam == BotAran.INSTANCE;
    }

    /** A mob other than his target stands between him and it: a melee bot jump-attacks forward through it, taking the hit instead of stopping. */
    private boolean blocked(MapleMap map, Point pos, Point goal, int targetId) {
        int lo = Math.min(pos.x, goal.x), hi = Math.max(pos.x, goal.x);
        for (Monster m : b.target.monsters(map)) {
            Point mp = m.getPosition();
            if (m.getObjectId() != targetId && m.isAlive() && !m.getStats().isFriendly() && mp.x > lo && mp.x < hi && Math.abs(mp.y - pos.y) <= THREAT_PX) {
                return true;
            }
        }
        return false;
    }

    /** A mob inside the swing box's body margin (BotFight.box): hit from either side, even while he walks off a platform. */
    static boolean onTop(Point pos, Point mob) {
        return Math.abs(mob.x - pos.x) <= BODY_PX && Math.abs(mob.y - pos.y) <= BODY_PX;
    }

    /** How near he walks before a swing should reach: shooters and casters stop at their reach, melee at the weapon's. */
    private int standOff(int wid) { // ponytail: no back-off under engageMinPx yet
        BotAttack fam = BotAttack.family(b.bot.getJob().getId(), wid);
        BotRanged.Spacing sp = BotRanged.Spacing.of(b.bot.getJob().getId());
        return fam == BotRanged.INSTANCE ? Math.max(20, (int) (BotRanged.basicRangePx(b.bot, BotFight.weaponType(wid)) * sp.engageMaxFrac()) - 20)
                : fam == BotMagic.INSTANCE ? BotMagic.BOLT_REACH_PX - 40 : Math.max(20, -BotFight.weapon(wid)[1] - 20);
    }

    /** A new attack waits for the previous swing's animation, whatever code path asks for it. */
    static boolean swung(long now, long swingUntil) {
        return now >= swingUntil;
    }

    static double lineChance(boolean darkness, double chance) {
        return darkness ? DARKNESS_HIT : chance;
    }
}
