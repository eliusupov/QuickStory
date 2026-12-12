package server.bot.fight;

import client.Character;
import client.inventory.Item;
import server.bot.Bot;
import server.bot.move.BotSwim;
import server.bot.physics.BotPhysics;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.List;

/** The farm step in a swim map, which has no platform graph: swim level with the nearest mob at his stand-off, face it, swing; take the drops he passes. */
public final class BotSwimFight {
    static final long RESCAN_MS = 500; // behavior: the nearest mob and drop are looked for again this often, not every tick

    private final Bot b;
    private long scanAt;
    private Monster mob;
    private MapItem loot;
    private int engaged;
    private long engageAt;

    public BotSwimFight(Bot b) {
        this.b = b;
    }

    /** True while it owns the tick: a swim map he farms, with a mob or a drop to go for. */
    public boolean tick(MapleMap map, Point pos, long now, Character lead, boolean sameMap) {
        boolean here = sameMap || b.farmSpot != null || lead == null;
        if (b.body == null || !here || now < b.target.followUntil || b.solo.passing(map) || b.strangers.shy(map, lead)
                || !(b.farm || b.farmSpot != null || now - b.ownerHitAt < BotEngage.IDLE_MS)) {
            return false;
        }
        if (now >= scanAt || mob != null && (!mob.isAlive() || b.target.ignores(mob.getObjectId())) || loot != null && loot.isPickedUp()) {
            scanAt = now + RESCAN_MS;
            mob = nearest(map, pos);
            loot = b.loot.nearestLoot(map, pos, true);
        }
        b.target.keep(mob);
        if (mob == null && loot == null) {
            return false;
        }
        b.engage.fighting = true;
        b.note("mode", "fight (swim)");
        boolean acted = false;
        if (loot != null && BotLoot.inPickupRange(pos, loot.getPosition(), loot)) {
            b.loot.pickUp(loot, loot.getObjectId(), now);
            acted = true;
        }
        BotAttack.Swing sw = mob == null ? null : b.engage.swing(map, pos, mob.getPosition().x < pos.x);
        int id;
        Point goal;
        if (sw != null) {
            id = sw.mobs().get(0).getObjectId();
            goal = sw.mobs().get(0).getPosition();
            b.castMp = sw.fx() == null ? 0 : BotAttack.family(b.bot.getJob().getId(), weaponId()) == BotMagic.INSTANCE ? BotMagic.mpCost(b.bot, sw.fx()) : sw.fx().getMpCon();
            b.note("plan", (sw.skill() == 0 ? "basic attack" : "skill " + sw.skill()) + " on " + sw.mobs().size() + " mob(s), facing " + (sw.left() ? "left" : "right"));
            if (sw.mobs().stream().noneMatch(m -> m.getObjectId() == engaged)) {
                engaged = id;
                engageAt = now + b.style.reactMinMs() + (long) (Bot.rng().nextDouble() * b.style.reactSpreadMs());
            }
            if (b.body.phys.facingRight() == sw.left()) { // a one-tick tap turns him; afloat he attacks in any pose
                b.move.keys |= sw.left() ? BotPhysics.LEFT : BotPhysics.RIGHT;
            } else if (now >= engageAt && b.can(BotGate.Action.ATTACK)) {
                b.engage.attack(sw);
                acted = b.target.damaging(sw.mobs().get(0), now);
            }
        } else if (mob != null && (loot == null || !acted && !nearer(pos, loot.getPosition(), mob.getPosition()))) {
            id = mob.getObjectId();
            goal = mob.getPosition();
            b.note("target", "mob " + mob.getId() + " oid " + id + " at " + goal.x + "," + goal.y);
            int off = standOff(b.bot, weaponId());
            int side = pos.x < goal.x ? -off : off;
            Point spot = BotSwim.reaches(map, goal.x + side, goal.y) ? new Point(goal.x + side, goal.y) // his side, else the other, else at the mob (a wall or the map's edge there)
                    : BotSwim.reaches(map, goal.x - side, goal.y) ? new Point(goal.x - side, goal.y) : goal;
            b.move.go(map, pos, spot, BotEngage.BODY_PX);
            if (b.move.noWay) {
                b.target.ignored.put(id, now + BotTarget.IGNORE_MS);
                scanAt = 0;
            }
        } else {
            id = loot.getObjectId();
            goal = loot.getPosition();
            b.note("target", "loot " + id);
            b.move.go(map, pos, goal, BotEngage.BODY_PX);
            if (b.move.noWay) {
                b.target.ignored.put(id, now + 3000); // as BotEngage's loot with no way
                scanAt = 0;
            }
        }
        b.target.stuck(id, pos, goal, acted, now);
        return true;
    }

    private static boolean nearer(Point pos, Point a, Point than) {
        return pos.distanceSq(a) < pos.distanceSq(than);
    }

    /** The nearest mob he may farm and can hit, by straight distance: in water every way is open. */
    private Monster nearest(MapleMap map, Point pos) {
        int acc = BotFight.swingAcc(b.bot);
        Monster best = null;
        double bestD = Double.MAX_VALUE;
        List<Monster> all = b.target.monsters(map);
        for (Monster m : all) {
            double d = pos.distanceSq(m.getPosition());
            if (d < bestD && b.target.farmable(m) && b.target.canHit(acc, m)) {
                best = m;
                bestD = d;
            }
        }
        return best;
    }

    private int weaponId() {
        Item w = b.weapon();
        return w == null ? 0 : w.getItemId();
    }

    /** BotEngage.standOff: shooters and casters stop at their reach, melee at the weapon's. */
    static int standOff(Character c, int wid) {
        BotAttack fam = BotAttack.family(c.getJob().getId(), wid);
        BotRanged.Spacing sp = BotRanged.Spacing.of(c.getJob().getId());
        return fam == BotRanged.INSTANCE ? Math.max(20, (int) (BotRanged.basicRangePx(c, BotFight.weaponType(wid)) * sp.engageMaxFrac()) - 20)
                : fam == BotMagic.INSTANCE ? BotMagic.BOLT_REACH_PX - 40 : Math.max(20, -BotFight.weapon(wid)[1] - 20);
    }
}
