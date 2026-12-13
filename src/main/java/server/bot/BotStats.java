package server.bot;

import client.Character;
import client.inventory.InventoryType;
import server.bot.shop.BotShopData;
import server.bot.BotEvents.Kind;

import java.util.HashMap;
import java.util.Map;

/** One bot's counters for the minute (farm, combat, skills, moves, tick time); flush() turns them into the summary rows. Touched by his tick only. */
public final class BotStats {
    static final long MINUTE_MS = 60_000;
    static final long PERF_MS = 300_000;
    static final long SNAPSHOT_MS = 600_000;

    public long killsEver, dealtAt; // dealtAt: when his last swing took HP off a mob
    public long kills, mesos, items, dealt, taken, tickNs, worstNs;
    public long expEver, mesosEver, loot; // totals since login: exp (level-ups counted), mesos looted, ledger value of the items looted
    public int hpPots, mpPots, jumps, climbs, flips;
    private final Map<Integer, int[]> skills = new HashMap<>(); // skill -> casts, mp spent, hits
    private long minuteAt, snapshotAt, perfAt;
    private int lastExp, lastLevel;

    /** HP potions left in the high half, MP potions in the low half. */
    public static int pots(Character c) {
        var uses = BotShopData.uses(c);
        return Math.min(0x7fff, BotShopData.count(uses, BotShopData.Kind.HP)) << 16 | Math.min(0xffff, BotShopData.count(uses, BotShopData.Kind.MP));
    }

    public void skill(int skillId, int mp, int hits) {
        int[] s = skills.computeIfAbsent(skillId, k -> new int[3]);
        s[0]++;
        s[1] += mp;
        s[2] += hits;
    }

    void tick(long ns) {
        tickNs += ns;
        worstNs = Math.max(worstNs, ns);
    }

    /** Called every tick: writes the rows when the minute (or ten minutes) is up. */
    void flush(Character c, long now, java.util.function.Supplier<String> doing) {
        if (minuteAt == 0) {
            minuteAt = snapshotAt = perfAt = now;
            lastExp = c.getExp();
            lastLevel = c.getLevel();
            return;
        }
        if (now - minuteAt >= MINUTE_MS) {
            minuteAt = now;
            int gained = Math.max(0, c.getExp() - lastExp);
            long total = c.getExp() - lastExp;
            for (int l = lastLevel; l < c.getLevel(); l++) {
                total += constants.game.ExpTable.getExpNeededForLevel(l); // each level he passed paid what it needs
            }
            expEver += Math.max(0, total);
            mesosEver += mesos;
            lastExp = c.getExp();
            lastLevel = c.getLevel();
            if (kills + items + mesos > 0) {
                BotEvents.emit(c, Kind.FARM, (int) kills, gained, (int) mesos, (int) items);
                server.bot.shop.BotValue.trained(mesos);
            }
            if (dealt + taken + hpPots + mpPots > 0) {
                BotEvents.emit(c, Kind.COMBAT, (int) Math.min(dealt, Integer.MAX_VALUE), (int) Math.min(taken, Integer.MAX_VALUE), hpPots, mpPots,
                        dealt == 0 && taken > 0 ? doing.get() : null); // hit without hitting back: what he was doing instead
            }
            skills.forEach((id, s) -> BotEvents.emit(c, Kind.SKILL, id, s[0], s[1], s[2]));
            kills = mesos = items = dealt = taken = 0;
            hpPots = mpPots = 0;
            skills.clear();
        }
        if (now - perfAt >= PERF_MS) {
            perfAt = now;
            if (jumps + climbs + flips > 0) {
                BotEvents.emit(c, Kind.MOVE, jumps, climbs, flips, 0);
            }
            BotEvents.emit(c, Kind.PERF, (int) (tickNs / 1_000_000), (int) (worstNs / 1_000_000), 0, 0);
            tickNs = worstNs = 0;
            jumps = climbs = flips = 0;
        }
        if (now - snapshotAt >= SNAPSHOT_MS) {
            snapshotAt = now;
            int free = 0;
            for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
                free = free << 8 | Math.min(255, c.getInventory(t).getSlotLimit() - c.getInventory(t).list().size());
            }
            BotEvents.emit(c, Kind.SNAPSHOT, c.getLevel(), c.getMeso(), pots(c), free);
        }
    }
}
