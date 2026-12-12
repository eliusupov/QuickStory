package server.bot.fight;

import server.bot.BotClock;
import server.bot.move.BotNav;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Rectangle;
import java.util.Arrays;
import java.util.List;

/** The mobs of a map as of this millisecond, read once and shared by the bots one thread steps on that map; every user tests isAlive. */
final class BotMobSnap {
    private static final int UNSET = Integer.MIN_VALUE;
    private static final ThreadLocal<BotMobSnap> LAST = new ThreadLocal<>();

    final MapleMap map;
    final List<Monster> mobs;
    private final long at;
    private final int spawned;
    private final int[] plat;
    private final int[] gap;
    private final Rectangle[] bounds;
    private BotNav nav;

    private BotMobSnap(MapleMap map, long at, int spawned) {
        this.map = map;
        this.at = at;
        this.spawned = spawned;
        this.mobs = map.getAllMonsters();
        this.plat = new int[mobs.size()];
        Arrays.fill(plat, UNSET);
        this.gap = new int[mobs.size()];
        Arrays.fill(gap, UNSET);
        this.bounds = new Rectangle[mobs.size()];
    }

    static BotMobSnap of(MapleMap map) {
        BotMobSnap s = LAST.get();
        long now = BotClock.now();
        int spawned = map.getSpawnedMonstersOnMap();
        if (s == null || s.map != map || s.at != now || s.spawned != spawned) {
            s = new BotMobSnap(map, now, spawned);
            LAST.set(s);
        }
        return s;
    }

    int platformOf(int i, BotNav nav) {
        if (this.nav != nav) {
            this.nav = nav;
            Arrays.fill(plat, UNSET);
        }
        int p = plat[i];
        if (p == UNSET) {
            Monster m = mobs.get(i);
            p = plat[i] = nav.platformAt(m.posX(), m.posY());
        }
        return p;
    }

    /** How far above the floor under the i-th mob its body ends. */
    int bodyAboveFloor(int i, BotNav nav) {
        int g = gap[i];
        if (g == UNSET) {
            Monster m = mobs.get(i);
            Rectangle b = boundsOf(i);
            long up = (long) nav.floorGap(m.posX(), m.posY()) - b.y - b.height;
            g = gap[i] = (int) Math.min(up, Integer.MAX_VALUE);
        }
        return g;
    }

    Rectangle boundsOf(int i) {
        Rectangle r = bounds[i];
        if (r == null) {
            r = bounds[i] = BotHit.bounds(mobs.get(i).getId());
        }
        return r;
    }
}
