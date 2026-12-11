package server.bot.fight;

/** A training bot that deals nothing for DRY_MS while mobs stand on his map is stuck whatever the reason: strike 1 re-plans his platform and map, strike 2 and on takes him off the map. */
public final class BotDry {
    public static final long DRY_MS = 180_000; // behaviour: three minutes without a hit on a map with mobs
    private static final long GAP_MS = 5000; // behaviour: ticks further apart than this (a shop run, a rest in town) restart the count

    private long since, last;
    private int map = -1, strikes;

    /** Strike number when he has been dry for DRY_MS, else 0. `counting`: he trains on a map with mobs; `progress`: he dealt damage. */
    public int tick(long now, int mapId, boolean counting, boolean progress) {
        if (!counting || progress || mapId != map || now - last > GAP_MS) {
            since = now;
            strikes = 0;
            map = mapId;
        }
        last = now;
        if (now - since < DRY_MS) {
            return 0;
        }
        since = now;
        return ++strikes;
    }
}
