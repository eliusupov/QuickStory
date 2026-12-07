package server.bot;

import client.Character;
import client.inventory.Equip;
import client.inventory.Item;

/** What an item is worth to a bot, from the server's own data (shop prices, drop_data rarity x drop multipliers x rates, NPC sell price). */
final class BotValue {
    /** What a bot does with an item on a town visit. */
    enum Fate { USE, KEEP, SELL }

    private BotValue() {
    }

    /** Cheapest price among shops a real player can reach (NPC placed in a map), outliers ignored; -1 when no such shop sells it. */
    static int shopPrice(int itemId) {
        return -1; // ponytail: contract stub, filled by the BotValue worker
    }

    /** Unit value in mesos of a fresh item (base stats). */
    static long value(int itemId) {
        return 0;
    }

    /** Unit value of this item for a buyer of the given job: equips add roll quality and scroll gains. */
    static long value(Item item, int job) {
        return value(item.getItemId());
    }

    /** How far the equip sits above its base in the stats that matter for the job, -1..1 (0 = average roll). */
    static double rollQuality(Equip e, int job) {
        return 0;
    }

    /** Worth keeping to sell to players instead of an NPC. */
    static boolean valuable(int itemId) {
        return false;
    }

    /** USE (fits his own gear), KEEP (valuable), SELL. */
    static Fate fate(Character c, Item item) {
        return Fate.SELL;
    }
}
