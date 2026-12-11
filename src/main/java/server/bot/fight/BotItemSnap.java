package server.bot.fight;

import server.bot.BotClock;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** The drops of a map as of this millisecond, read once and shared by the bots one thread steps on that map; every user tests isPickedUp. */
final class BotItemSnap {
    private static final ThreadLocal<BotItemSnap> LAST = new ThreadLocal<>();
    private static final List<MapObjectType> ITEM = List.of(MapObjectType.ITEM);

    final MapleMap map;
    final List<MapItem> items = new ArrayList<>();
    private final long at;
    private final int dropped;
    private final byte[] human; // 0 unknown, 1 owner is a real player on the map, 2 not

    private BotItemSnap(MapleMap map, long at, int dropped) {
        this.map = map;
        this.at = at;
        this.dropped = dropped;
        for (MapObject o : map.getMapObjectsInRange(new Point(), Double.POSITIVE_INFINITY, ITEM)) {
            if (o instanceof MapItem it) {
                items.add(it);
            }
        }
        this.human = new byte[items.size()];
    }

    static BotItemSnap of(MapleMap map) {
        BotItemSnap s = LAST.get();
        long now = BotClock.now();
        int dropped = map.getDroppedItemCount();
        if (s == null || s.map != map || s.at != now || s.dropped != dropped) {
            s = new BotItemSnap(map, now, dropped);
            LAST.set(s);
        }
        return s;
    }

    /** BotLoot.human of the i-th drop's owner: the same answer for every bot of the map within the millisecond. */
    boolean humanOwner(int i) {
        if (human[i] == 0) {
            human[i] = (byte) (BotLoot.human(map, items.get(i).getOwnerId()) ? 1 : 2);
        }
        return human[i] == 1;
    }
}
