package server.bot.life;

import client.Character;
import server.bot.Bot;
import server.bot.BotHooks;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Owner: a bot on the move who comes onto a real player's screen stops for 2 seconds. Once per meeting: the next is when they were a whole screen apart. */
public final class BotNotice {
    static final long STOP_MS = 2000; // owner
    static volatile List<Character> players = List.of(); // the world's real players, a second old at most (BotWorld): a handful to look through, never the map

    private final Bot b;
    private final Set<Integer> seen = new HashSet<>(2);
    private long until;

    public BotNotice(Bot b) {
        this.b = b;
    }

    /** True while he stands. */
    public boolean tick(MapleMap map, Point pos, long now) {
        if (b.body == null || !b.body.phys.onGround()) { // in the air or on a rope he finishes that first
            return false;
        }
        for (Character p : players) {
            int dx = Math.abs(p.getPosition().x - pos.x), dy = Math.abs(p.getPosition().y - pos.y);
            if (p.getMap() != map || dx > BotHooks.SCREEN_W || dy > BotHooks.SCREEN_H) {
                seen.remove(p.getId());
            } else if (dx <= BotHooks.SCREEN_W / 2 && dy <= BotHooks.SCREEN_H / 2 && seen.add(p.getId()) && b.body.phys.hspeedPxPerSec() != 0 && !together(p)) {
                until = now + STOP_MS;
            }
        }
        return now < until;
    }

    private boolean together(Character p) {
        return b.leader() == p || p.getParty() != null && b.bot.getParty() != null && p.getParty().getId() == b.bot.getParty().getId();
    }
}
