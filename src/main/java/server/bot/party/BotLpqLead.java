package server.bot.party;

import client.inventory.Item;
import server.bot.Bot;
import server.bot.fight.BotAttack;
import server.bot.fight.BotFight;
import server.bot.fight.BotRanged;
import server.bot.move.BotNav;
import server.bot.move.BotSkillMove;
import server.life.Monster;
import server.maps.MapFactory;
import server.maps.MapleMap;
import server.maps.Portal;

import java.util.List;

/**
 * Ludi PQ with no real player: now and then bots of the Ludibrium lobby (Eos Tower 100th floor) form a party of six and one leads it like a player.
 * The party is never a fixed line-up but always one that can finish: a mage with Teleport (stage 4's Shadow Eyes, stage 5's high room), a thief
 * with Dark Sight (stage 5's golem room) and one whose shot reaches the ledge Ratz (stages 7 and 9); the rest any job of the lobby. One run at a
 * time in the world (BotPqLead); inside the leader is BotLpq's, like any bot that leads the event.
 */
public final class BotLpqLead {
    static final int SIZE = 6; // LudiPQ.js maxPlayers: a death (which drops a player out) still leaves minPlayers
    private static final int[] SNIPE_MAPS = {922010700, 922010900}; // the stages whose Ratz stand on a ledge
    private static volatile int shotPx = -1;
    /** LudiPQ.js: minPlayers 5, eventTime 45 min and the way home. */
    public static final BotPqLead RUN = new BotPqLead(new BotPqLead.Quest(BotLpq.LOBBY, SIZE, 5, 50 * 60_000L, BotLpq::tick,
            List.of(o -> BotSkillMove.teleportRange(o.bot) > 0, o -> BotLpq.darkSight(o.bot), BotLpqLead::shooter)));

    private BotLpqLead() {
    }

    /** His shot reaches a ledge Ratz from the nearest floor he gets to, at least when it walks to the ledge's near end. */
    static boolean shooter(Bot b) {
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        return BotAttack.family(b.bot.getJob().getId(), wid) == BotRanged.INSTANCE && BotRanged.basicRangePx(b.bot, BotFight.weaponType(wid)) >= shotPx();
    }

    /** The longest gap from a floor anyone gets to (walking, a running jump, off a rope's top) to the near end of a ledge a Ratz stands on, over the snipe stages. */
    static int shotPx() {
        int px = shotPx;
        if (px < 0) {
            px = 0;
            for (int id : SNIPE_MAPS) {
                px = Math.max(px, gap(MapFactory.loadMapFromWz(id, 0, 1, null)));
            }
            shotPx = px;
        }
        return px;
    }

    static int gap(MapleMap m) {
        BotNav nav = BotNav.of(m);
        Portal st = m.getPortal("st00");
        int start = nav == null || st == null ? -1 : nav.platformAt(st.getPosition());
        if (start < 0) {
            return 0;
        }
        List<BotLpqReach.Hop> hops = BotLpqReach.leaps(m, nav, 100, 100);
        int apex = BotLpq.apex(m, nav, start, 100, 100), worst = 0;
        for (Monster mob : m.getAllMonsters()) {
            int ledge = nav.platformAt(mob.getPosition());
            if (ledge < 0 || ledge == start || nav.bfs(start).containsKey(ledge)) {
                continue;
            }
            BotNav.Plat l = nav.plats.get(ledge);
            int best = Integer.MAX_VALUE;
            for (BotNav.Plat p : nav.plats.values()) {
                int dy = p.y() - l.y();
                if (dy < 0 || dy > apex || p.id() == ledge || BotLpqReach.route(nav, hops, start, p.id()) == null) {
                    continue;
                }
                int dx = l.x1() > p.x2() ? l.x1() - p.x2() : p.x1() > l.x2() ? p.x1() - l.x2() : 0;
                best = Math.min(best, dx);
            }
            if (best < Integer.MAX_VALUE) {
                worst = Math.max(worst, best);
            }
        }
        return worst;
    }
}
