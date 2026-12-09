package server.bot.life;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.Pet;
import server.maps.MapItem;

import java.awt.Point;
import java.util.List;
import java.util.Set;

/** What a bot's pet needs: food when hungry, loot it may pick, and where it stands next to its owner. */
final class BotPet {
    // behaviour, not game data
    static final int FEED_AT = 50; // the server sends the pet home at <= 5 and sets it to 15
    static final int FOLLOW_LAG = 3; // owner ticks the pet trails behind: UNCONFIRMED vs the real client
    static final int IDLE_RADIUS = 40; // owner this near the pet's target: the pet stands still: UNCONFIRMED
    // ItemPickupHandler's own limit, used as the outer bound; the real pet loot range is client-side: UNCONFIRMED
    static final int LOOT_X = 800, LOOT_Y = 600;
    // client-truth.log MOVE_PET, 500 ms apart (median 516): start-x change per packet p99 = 140 px, median 0 (the pet stands when the owner does)
    static final int STEP = 140;

    /** What the server lets a pet pick up: PetLootHandler needs the pouch for items and the magnet for mesos. */
    record Rights(boolean items, boolean mesos) {
    }

    /** A food stack to use: USE inventory pet food (212xxxx, PetFoodHandler) or CASH 524xxxx food. */
    record Food(InventoryType type, short slot, int itemId) {
    }

    private BotPet() {
    }

    static boolean hungry(Pet pet) {
        return pet.getFullness() < FEED_AT;
    }

    /** USE pet food first (PetFoodHandler accepts any 212xxxx), else cash food some pet can eat (UseCashItemHandler), else null. */
    static Food food(Character chr) {
        Inventory use = chr.getInventory(InventoryType.USE);
        for (Item it : use.list()) {
            if (it.getItemId() / 10000 == 212 && it.getQuantity() > 0) {
                return new Food(InventoryType.USE, it.getPosition(), it.getItemId());
            }
        }
        for (Item it : chr.getInventory(InventoryType.CASH).list()) {
            if (it.getItemId() / 10000 == 524 && it.getQuantity() > 0) {
                for (Pet pet : chr.getPets()) {
                    if (pet != null && pet.canConsume(it.getItemId()).getRight()) {
                        return new Food(InventoryType.CASH, it.getPosition(), it.getItemId());
                    }
                }
            }
        }
        return null;
    }

    static Rights lootRights(Character chr) {
        return new Rights(chr.isEquippedItemPouch(), chr.isEquippedMesoMagnet());
    }

    /** The drop the summoned pet fetches next: nearest to the owner that PetLootHandler and the drop's ownership allow, within the outer bound; null if none. */
    static MapItem nextLoot(Character chr, Point owner, Iterable<MapItem> drops) {
        Rights r = lootRights(chr);
        boolean ignore = chr.isEquippedPetItemIgnore();
        Set<Integer> excluded = ignore ? chr.getExcludedItems() : Set.of();
        MapItem best = null;
        double bestD = Double.MAX_VALUE;
        for (MapItem m : drops) {
            boolean meso = m.getMeso() > 0;
            if (m.isPickedUp() || !(meso ? r.mesos() : r.items()) || !m.canBePickedBy(chr)
                    || (meso ? excluded.contains(Integer.MAX_VALUE) : excluded.contains(m.getItem().getItemId()))) {
                continue;
            }
            Point p = m.getPosition();
            if (Math.abs(p.x - owner.x) > LOOT_X || Math.abs(p.y - owner.y) > LOOT_Y) {
                continue;
            }
            double d = p.distanceSq(owner);
            if (d < bestD) {
                bestD = d;
                best = m;
            }
        }
        return best;
    }

    /** The pet's next spot: it trails the owner's footholds FOLLOW_LAG ticks behind, at most STEP px per tick, and stands when the owner stands. trail is oldest to newest, never empty. */
    static Point follow(Point pet, List<Point> trail) {
        Point target = trail.get(Math.max(0, trail.size() - 1 - FOLLOW_LAG));
        int dx = target.x - pet.x;
        if (Math.abs(dx) <= IDLE_RADIUS && Math.abs(target.y - pet.y) <= IDLE_RADIUS) {
            return pet;
        }
        if (Math.abs(dx) <= STEP) {
            return new Point(target);
        }
        int x = pet.x + Integer.signum(dx) * STEP;
        Point near = target;
        for (Point p : trail) { // y of the trail point closest in x: stays on his footholds
            if (Math.abs(p.x - x) < Math.abs(near.x - x)) {
                near = p;
            }
        }
        return new Point(x, near.y);
    }
}
