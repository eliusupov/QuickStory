package server.bot.fight;

import client.Character;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.life.BotChair;
import server.bot.move.BotNav;
import server.bot.shop.BotPotion;
import server.bot.shop.BotShop;
import server.bot.shop.BotShopData;
import server.maps.MapleMap;

import java.awt.Point;

/** Low HP with no potion: rest on a rope or platform, and give up a map that beats him. */
public final class BotRest {
    private static final long LOSE_WINDOW_MS = 120_000;
    private static final int LOSE_POTS = 10, LOSE_KILLS = 3; // behaviour: this many potions drunk for fewer kills in a window means the map is too hard, he moves on
    private static final long REST_MAX_MS = 30_000; // behaviour: resting on a rope or platform lasts this long, then he heals in town
    private static final int LOSE_RATIO = 3; // behaviour: potions burning while he takes this many times the damage he deals is a lost map whatever the kills
    private static final double RETREAT_HP = 0.8; // he goes back to fighting at this share of his HP
    private static final long HANG_GRAB_MS = 20_000, NO_ROPE_MS = 120_000;

    private final Bot b;
    private long windowAt;
    long windowKills, winDealt, winTaken, restSince;
    int windowPots, drunk;
    private boolean retreat;
    private BotNav.Edge hangEdge;
    private int hangY;
    private long hangSince;
    private long noRopeUntil;
    private final BotDry dry = new BotDry();
    private long seenDealt, seenKills, mobsAt;
    private boolean mobs;

    public BotRest(Bot b) {
        this.b = b;
    }

    /** Hanging on a rope to rest, until HP is back or he can buy potions; then down again. True while it owns the tick. */
    public boolean hang(MapleMap map, long now) {
        BotNav nav = BotNav.of(map);
        if (hangEdge == null || nav == null || b.body == null) {
            return false;
        }
        boolean stay = resting() && !tired(now) && (retreat || !BotShop.affordable(b.bot) && !b.shopper.running()) && b.leader() == null;
        if (stay && !b.body.phys.climbing() && now - hangSince > HANG_GRAB_MS) { // the rope would not take him
            hangEdge = null;
            noRopeUntil = now + NO_ROPE_MS;
            return false;
        }
        int k = b.move.route.hang(nav, b.body, hangEdge, hangY, stay);
        if (k < 0) {
            hangEdge = null;
            return false;
        }
        b.note("mode", stay ? "rest: hanging on a rope" : "rest over: down the rope");
        b.move.keys |= k;
        return true;
    }

    /** Low on HP with no HP potion, or retreating from a map that beats him: he stays out of fights until regen lifts him over the line (RETREAT_HP when retreating). */
    public boolean resting() {
        int max = b.bot.getCurrentMaxHp();
        if (retreat && (b.bot.getHp() >= max * RETREAT_HP || BotShopData.count(BotShopData.uses(b.bot), BotShopData.Kind.HP) > 0 // potions: he drinks and goes on
                || tired(BotClock.now()) && b.bot.getMap().getAllMonsters().isEmpty())) { // safe in town: he heals and shops from there
            retreat = false;
        }
        boolean low = b.bot.getHp() < BotPotion.hpLine(b.bot.getJob().getId(), max, 0);
        boolean r = retreat && b.bot.getHp() < max * RETREAT_HP || low && BotShopData.count(BotShopData.uses(b.bot), BotShopData.Kind.HP) == 0;
        restSince = r ? (restSince == 0 ? BotClock.now() : restSince) : 0;
        return r;
    }

    /** A solo trainer who deals nothing for BotDry.DRY_MS on a map with mobs is logged as STUCK and re-plans: another platform and map first, then off the map. */
    private void dry(long now) {
        MapleMap map = b.bot.getMap();
        if (now - mobsAt >= 1000) {
            mobsAt = now;
            mobs = map != null && map.getAllMonsters().stream().anyMatch(m -> m.isAlive() && !m.getStats().isFriendly());
        }
        boolean progress = b.stats.dealtAt != seenDealt || b.stats.killsEver != seenKills;
        seenDealt = b.stats.dealtAt;
        seenKills = b.stats.killsEver;
        boolean counting = map != null && mobs && b.farmSpot == null && b.leader() == null && !b.stay && !b.solo.off && b.bot.isAlive() && !resting() && !b.shopper.running();
        int strike = dry.tick(now, map == null ? -1 : map.getId(), counting, progress);
        if (strike == 0) {
            return;
        }
        Point pos = b.bot.getPosition();
        BotNav nav = BotNav.of(map);
        BotEvents.emit(b.bot, BotEvents.Kind.STUCK, pos.x, pos.y, (int) (strike * BotDry.DRY_MS), nav == null ? -1 : nav.platformAt(pos));
        b.target.replan(now);
        if (strike == 1) {
            b.solo.leave(now);
            return;
        }
        b.via = BotEvents.Via.WARP.ordinal();
        b.travel.cancel();
        b.bot.changeMap(map.getReturnMap());
        b.bot.setMapTransitionComplete();
        b.mapChanged();
    }

    private boolean tired(long now) {
        return restSince > 0 && now - restSince > REST_MAX_MS;
    }

    /** Every LOSE_WINDOW_MS: potions burning on a map that beats him (few kills, or he takes far more than he deals) means he retreats and picks another map, on the way to it too. */
    public void judge(long now) {
        dry(now);
        if (now - windowAt < LOSE_WINDOW_MS) {
            return;
        }
        if (windowAt > 0 && b.farmSpot == null && b.leader() == null && !b.stay && drunk - windowPots >= LOSE_POTS
                && (b.stats.killsEver - windowKills < LOSE_KILLS || winTaken > LOSE_RATIO * winDealt)) {
            retreat = true;
            b.solo.lost(now);
        }
        winDealt = winTaken = 0;
        windowAt = now;
        windowKills = b.stats.killsEver;
        windowPots = drunk;
    }

    /** Out of HP potions and low: natural regen, on a platform no mob can reach, else in town. */
    public void tick(MapleMap map, Point pos, long now, Character lead) {
        b.follow.queue.removeIf(m -> m.data() != null);
        b.engage.returning = false;
        BotNav nav = BotNav.of(map);
        int on = nav == null ? -1 : nav.platformAt(pos);
        if (tired(now) && lead == null && b.farmSpot == null) { // regen is too slow to wait out: he heals and buys potions in town
            b.note("mode", "rest: to town");
            if (!b.travel.active()) {
                b.solo.toTown(map.getReturnMap().getId());
            }
            return;
        }
        Point haven = on < 0 ? null : nav.calmSpot(map, on, pos);
        BotNav.Edge rope = on < 0 || now < noRopeUntil ? null : nav.hangRope(on, pos);
        if (rope != null && (haven == null || Math.abs(rope.x() - pos.x) < Math.abs(haven.x - pos.x) + Math.abs(haven.y - pos.y))) {
            hangEdge = rope; // a rope nearer than any calm platform: hang out of the mobs' reach
            hangY = BotNav.hangY(rope, nav.plats.get(on));
            hangSince = now;
            b.note("mode", "rest: to the rope");
        } else if (haven != null) {
            b.note("mode", "rest: low HP, no potions");
            if (!b.move.inMotion() && !b.move.go(map, pos, haven, 10)) {
                BotChair.rest(b.bot);
            }
        } else {
            b.note("mode", "rest: no calm platform");
            if (on >= 0 && lead == null && b.farmSpot == null && !b.travel.active()) {
                b.solo.toTown(map.getReturnMap().getId());
            }
        }
    }
}
