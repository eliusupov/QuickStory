package server.bot.life;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.Pet;
import client.inventory.manipulator.InventoryManipulator;
import net.server.Server;
import net.server.channel.handlers.ItemMoveHandler;
import net.server.channel.handlers.MovePetHandler;
import net.server.channel.handlers.PetFoodHandler;
import net.server.channel.handlers.PetLootHandler;
import net.server.channel.handlers.SpawnPetHandler;
import net.server.channel.handlers.UseCashItemHandler;
import server.CashShop;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** A bot's pet, through the real handlers: buys it and its pet items with his NX, wears them, summons and feeds it, lets it fetch drops and trail him. */
public final class BotPet {
    // behaviour, not game data
    static final int FEED_AT = 50; // the server sends the pet home at <= 5 and sets it to 15
    static final int CARE_MS = 60_000, CARE_SPREAD_MS = 240_000; // a visit to the cash shop and the pet's inventory, 1 to 5 minutes apart
    static final int MIN_NX = 1000; // the cheapest thing he buys for the pet (food)
    static final int FOLLOW_LAG = 3; // owner ticks the pet trails behind: UNCONFIRMED vs the real client
    static final int IDLE_RADIUS = 40; // owner this near the pet's target: the pet stands still: UNCONFIRMED
    // ItemPickupHandler's own limit, used as the outer bound; the real pet loot range is client-side: UNCONFIRMED
    static final int LOOT_X = 800, LOOT_Y = 600;
    // client-truth.log PET_LOOT: 723 packets, median 242 ms apart
    static final int LOOT_MS = 250;
    // client-truth.log MOVE_PET, 500 ms apart (median 516): start-x change per packet p99 = 140 px, median 0 (the pet stands when the owner does)
    static final int STEP = 140, MOVE_MS = 500;
    static final int PET_DROP_AGE_MS = 400; // Character.pickupItem refuses a younger drop

    // equipped slots the real client used (inventoryitems of the players' pets): accessory, Item Pouch, Meso Magnet
    static final int ACCESSORY_SLOT = -114, POUCH_SLOT = -122, MAGNET_SLOT = -123;

    private static final SpawnPetHandler SPAWN_PET = new SpawnPetHandler();
    private static final ItemMoveHandler MOVE = new ItemMoveHandler();
    private static final PetLootHandler PET_LOOT = new PetLootHandler();
    private static final MovePetHandler MOVE_PET = new MovePetHandler();
    private static final PetFoodHandler PET_FOOD = new PetFoodHandler();
    private static final UseCashItemHandler USE_CASH = new UseCashItemHandler(null); // pet food never reaches the note service

    /** What the server lets a pet pick up: PetLootHandler needs the pouch for items and the magnet for mesos. */
    record Rights(boolean items, boolean mesos) {
    }

    /** A food stack to use: USE inventory pet food (212xxxx, PetFoodHandler) or CASH 524xxxx food. */
    record Food(InventoryType type, short slot, int itemId) {
    }

    private final Bot b;
    private long careAt, lootAt, moveAt;
    private final List<Point> trail = new ArrayList<>();

    public BotPet(Bot b) {
        this.b = b;
    }

    /** Every tick: the pet fetches and trails; every minute or so he spends NX, dresses the pet, summons and feeds it. */
    public void tick(long now) {
        Character c = b.bot;
        if (careAt == 0) {
            careAt = now + Bot.rng().nextInt(CARE_SPREAD_MS);
        }
        if (now >= careAt) {
            careAt = now + CARE_MS + Bot.rng().nextInt(CARE_SPREAD_MS);
            care(c);
        }
        Pet pet = out(c);
        if (pet == null) {
            return;
        }
        if (now >= lootAt) {
            lootAt = now + LOOT_MS;
            fetch(c, pet, now);
        }
        if (now >= moveAt) {
            moveAt = now + MOVE_MS;
            walk(c, pet);
        }
    }

    private void care(Character c) {
        int nx = c.getCashShop().getCash(CashShop.NX_CREDIT);
        if (nx >= MIN_NX) {
            Set<Integer> owned = new HashSet<>();
            for (InventoryType t : new InventoryType[]{InventoryType.EQUIPPED, InventoryType.EQUIP, InventoryType.CASH}) {
                for (Item it : c.getInventory(t).list()) {
                    owned.add(it.getItemId());
                }
            }
            int sn = BotLook.nextBuy(nx, owned, c.getLevel(), c.getGender(), c.getId());
            if (sn >= 0) {
                BotLook.buy(c, sn);
            }
        }
        dress(c);
        Pet pet = out(c);
        if (pet == null) {
            pet = summon(c);
        }
        if (pet != null && hungry(pet)) {
            feed(c, pet);
        }
    }

    /** A pet item from his EQUIP tab goes on, as the client's double-click does, into the slot the real client used. */
    private void dress(Character c) {
        Inventory worn = c.getInventory(InventoryType.EQUIPPED);
        for (Item it : new ArrayList<>(c.getInventory(InventoryType.EQUIP).list())) {
            int slot = slotOf(it.getItemId());
            if (slot != 0 && worn.getItem((short) slot) == null) {
                MOVE.handlePacket(BotPackets.in(BotActs.equip(tick(), it.getPosition(), (short) slot, false)), c.getClient());
                return; // ItemMoveHandler takes one move per 300 ms: the next piece goes on at his next visit
            }
        }
    }

    static int slotOf(int itemId) {
        return itemId == 1812000 ? MAGNET_SLOT : itemId == 1812001 ? POUCH_SLOT : itemId / 1000 == 1802 ? ACCESSORY_SLOT : 0;
    }

    /** The pet out of the cash inventory through the spawn-pet packet; null when one is out already or none is held. */
    static Pet summon(Character c) {
        if (out(c) != null) {
            return null;
        }
        for (Item it : c.getInventory(InventoryType.CASH).list()) {
            Pet p = it.getPet();
            if (p != null) {
                SPAWN_PET.handlePacket(BotPackets.in(BotActs.spawnPet(0, it.getPosition(), false)), c.getClient());
                if (c.getPetIndex(p) >= 0) {
                    return p;
                }
            }
        }
        return null;
    }

    private static Pet out(Character c) {
        for (Pet p : c.getPets()) {
            if (p != null && p.isSummoned()) {
                return p;
            }
        }
        return null;
    }

    /** Food he holds, else cash pet food bought with NX, then the handler's own use of it. */
    private static void feed(Character c, Pet pet) {
        Food f = food(c);
        if (f == null) {
            int sn = BotLook.food(c.getCashShop().getCash(CashShop.NX_CREDIT), id -> pet.canConsume(id).getRight());
            if (sn < 0 || BotLook.buy(c, sn) == null || (f = food(c)) == null) {
                return;
            }
        }
        if (f.type() == InventoryType.USE) {
            PET_FOOD.handlePacket(BotPackets.in(BotActs.petFood(tick(), f.slot(), f.itemId())), c.getClient());
        } else {
            USE_CASH.handlePacket(BotPackets.in(BotActs.cashItem(f.slot(), f.itemId())), c.getClient());
        }
    }

    private static int tick() {
        return Server.getInstance().getCurrentTimestamp();
    }

    /** One drop to the pet through the client's pet-loot packet; one he could not take is left alone for a while. */
    private void fetch(Character c, Pet pet, long now) {
        List<MapObject> drops = new ArrayList<>(c.getMap().getMapObjectsInRange(c.getPosition(), Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM)));
        MapItem m = nextLoot(c, c.getPosition(), drops, it -> b.target.ignored.getOrDefault(it.getObjectId(), 0L) > now);
        if (m == null) {
            return;
        }
        Point p = pet.getPos() == null ? c.getPosition() : pet.getPos();
        PET_LOOT.handlePacket(BotPackets.in(BotActs.petLoot(pet.getUniqueId(), b.fieldKey(), tick(), p.x, p.y, m.getObjectId(), 0)), c.getClient());
        if (!m.isPickedUp()) {
            b.target.ignored.put(m.getObjectId(), now + 3000);
        } else if (m.getMeso() > 0) {
            b.stats.mesos += m.getMeso();
        } else {
            b.stats.items++;
            if (m.getItemId() / 1_000_000 == 1) {
                BotEvents.emit(c, BotEvents.Kind.LOOT_RARE, m.getItemId(), 1, 0, 0);
            }
        }
    }

    /** The pet trails his footholds through the client's move-pet packet. */
    private void walk(Character c, Pet pet) {
        trail.add(new Point(c.getPosition()));
        if (trail.size() > FOLLOW_LAG + 1) {
            trail.remove(0);
        }
        Point at = pet.getPos() == null ? c.getPosition() : pet.getPos();
        Point to = follow(at, trail);
        if (!to.equals(at)) {
            MOVE_PET.handlePacket(BotPackets.in(BotActs.movePet(pet.getUniqueId(), at.x, at.y, List.of(new int[]{0, to.x, to.y, 0, 0, pet.getFh(), 6, MOVE_MS}))), c.getClient());
        }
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

    /** The drop the summoned pet fetches next: nearest to the owner that PetLootHandler, the drop's ownership (never another player's) and his bag allow, within the outer bound; null if none. */
    static MapItem nextLoot(Character chr, Point owner, Iterable<? extends MapObject> drops, Predicate<MapItem> skip) {
        Rights r = lootRights(chr);
        boolean ignore = chr.isEquippedPetItemIgnore();
        Set<Integer> excluded = ignore ? chr.getExcludedItems() : Set.of();
        MapItem best = null;
        double bestD = Double.MAX_VALUE;
        for (MapObject o : drops) {
            if (!(o instanceof MapItem m)) {
                continue;
            }
            boolean meso = m.getMeso() > 0;
            if (m.isPickedUp() || m.age() < PET_DROP_AGE_MS || !(meso ? r.mesos() : r.items()) || !m.canBePickedBy(chr) || skip.test(m)
                    || m.getOwnerId() > 0 && m.getOwnerId() != chr.getId() && !chr.isPartyMember(m.getOwnerId())
                    || (meso ? excluded.contains(Integer.MAX_VALUE) : excluded.contains(m.getItem().getItemId()))
                    || !meso && !InventoryManipulator.checkSpace(chr.getClient(), m.getItemId(), m.getItem().getQuantity(), "")) {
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
