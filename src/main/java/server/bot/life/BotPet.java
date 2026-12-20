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
import server.ItemInformationProvider;
import server.bot.physics.BotPhysics;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.maps.Foothold;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/** A bot's pet, through the real handlers: buys it and its pet items with his NX, wears them, summons and feeds it, lets it fetch drops and trail him. */
public final class BotPet {
    // behaviour, not game data
    static final int FEED_AT = 50; // the server sends the pet home at <= 5 and sets it to 15
    static final int CARE_MS = 60_000, CARE_SPREAD_MS = 240_000; // a visit to the cash shop and the pet's inventory, 1 to 5 minutes apart
    static final int MIN_NX = 1000; // the cheapest thing he buys for the pet (food)
    // v84 client image (CPet follow 0xa0b8bd, CDropPool pet loot 0x50d652 / sweep 0x5110a8) with the owner's patched config.ini
    static final int FOLLOW_STOP = 80; // the pet stands within this many px of the owner's x (0xa0bf4e)
    static final int LEASH_X = 450, LEASH_Y = 200; // owner outside the pet +- this: the pet snaps to him (0xa0bbeb; PetLeashX=450)
    static final int LOOT_LEFT = 100, LOOT_RIGHT = 100, LOOT_UP = 128, LOOT_DOWN = 40; // the pet's grab box (0x50d652; PetLootRange=4)
    static final int LOOT_DELAY_MS = 1000; // a drop must lie this long, and the pet re-sends a drop this often (PetLootDelay=1000; log: same-drop re-sends median 1021 ms)
    static final int LOOT_MS = 30; // the pet's own update tick, while nothing is in its box
    // owner: a pile is not taken at the tick rate. client-truth.log PET_LOOT, the gap from one drop to the next (gaps under 1.1 s, 3004 of them), its deciles
    static final int[] NEXT_MS = {0, 16, 29, 36, 47, 84, 129, 200, 416, 729, 1099};
    static final int OWNER_MS = 15_000; // a monster drop's ownership; only Magic Scales pets take others' drops after it
    static final int SWEEP_X = 400, SWEEP_Y = 64; // Wing Boots: the pet goes for drops within ownerX +- this and its own y +- this (PetSweepRange=275, PetSweepHeight=64)
    // client-truth.log MOVE_PET: packets 510 ms of fragments, median 515 ms apart
    static final int MOVE_MS = 510;
    static final int WING_BOOTS = 1812004, MAGIC_SCALES = 1812006;

    // equipped slots the real client used (inventoryitems of the players' pets): accessory, Item Pouch, Meso Magnet
    static final int ACCESSORY_SLOT = -114, POUCH_SLOT = -122, MAGNET_SLOT = -123, WING_BOOTS_SLOT = -126;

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
    private boolean left;
    private final Map<Integer, Long> tried = new HashMap<>();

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
            careAt = now + (CARE_MS + Bot.rng().nextInt(CARE_SPREAD_MS)) * BotPersona.of(c).shop() / 100;
            care(c);
        }
        Pet pet = out(c);
        if (pet == null) {
            return;
        }
        if (now >= lootAt) {
            lootAt = now + (fetch(c, pet, now) ? next(Bot.rng()) : LOOT_MS);
        }
        if (now >= moveAt) {
            moveAt = now + MOVE_MS;
            walk(c, pet, now);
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
            int sn = BotLook.nextBuy(nx, owned, c.getLevel(), c.getGender(), c.getId(), BotLook.wantsPermit(c));
            if (sn >= 0) {
                BotLook.buy(c, sn);
            }
        }
        dress(c);
        BotSalon.visit(c);
        Pet pet = out(c);
        if (pet == null) {
            pet = summon(c);
        }
        if (pet != null && hungry(pet)) {
            feed(c, pet);
        }
    }

    /** A pet item or cash equip from his EQUIP tab goes on, as the client's double-click does, into the slot the real client used. */
    private void dress(Character c) {
        Inventory worn = c.getInventory(InventoryType.EQUIPPED);
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (Item it : new ArrayList<>(c.getInventory(InventoryType.EQUIP).list())) {
            int slot = slotOf(it.getItemId(), ii.isCash(it.getItemId()), s -> worn.getItem((short) s) == null);
            if (slot != 0) {
                MOVE.handlePacket(BotPackets.in(BotActs.equip(tick(), it.getPosition(), (short) slot, false)), c.getClient());
                return; // ItemMoveHandler takes one move per 300 ms: the next piece goes on at his next visit
            }
        }
    }

    /** The empty slot the item goes into, 0 for none: pet items, and cash equips in their normal slot - 100 (EquipSlot.isAllowed), rings in the ring slots as worn rings sit in the db. */
    static int slotOf(int itemId, boolean cash, IntPredicate empty) {
        int slot = petSlot(itemId);
        if (slot == 0 && cash) {
            slot = cashSlot(itemId, empty);
        }
        return slot != 0 && empty.test(slot) && cashRule(itemId, cash, empty) ? slot : 0;
    }

    private static int petSlot(int itemId) {
        return itemId == 1812000 ? MAGNET_SLOT : itemId == 1812001 ? POUCH_SLOT : itemId == WING_BOOTS ? WING_BOOTS_SLOT : itemId / 1000 == 1802 ? ACCESSORY_SLOT : 0;
    }

    private static int cashSlot(int itemId, IntPredicate empty) {
        return switch (itemId / 10000) {
            case 100 -> -101;
            case 101 -> -102;
            case 102 -> -103;
            case 103 -> -104;
            case 104, 105 -> -105;
            case 106 -> -106;
            case 107 -> -107;
            case 108 -> -108;
            case 110 -> -109;
            case 170 -> -111;
            case 111 -> IntStream.of(-12, -13, -15, -16).filter(empty).findFirst().orElse(0);
            default -> 0;
        };
    }

    /** The server takes any cash move; the look needs a weapon under a cover and no cash bottom under a cash overall. */
    private static boolean cashRule(int itemId, boolean cash, IntPredicate empty) {
        int type = itemId / 10000;
        return !cash || type == 170 && !empty.test(-11) || type == 105 && empty.test(-106) || type != 170 && type != 105;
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

    private static Point at(Character c, Pet pet) {
        return pet.getPos() == null ? c.getPosition() : pet.getPos();
    }

    private static boolean worn(Character c, int itemId) {
        return c.getInventory(InventoryType.EQUIPPED).findById(itemId) != null;
    }

    /** One drop in the pet's grab box to the pet through the client's pet-loot packet; the client sends each drop again only after LOOT_DELAY_MS. */
    /** A gap after a pick-up drawn from the recorded ones: a decile, then evenly inside it. */
    static int next(java.util.Random rng) {
        int d = rng.nextInt(NEXT_MS.length - 1);
        return Math.max(LOOT_MS, NEXT_MS[d] + rng.nextInt(NEXT_MS[d + 1] - NEXT_MS[d] + 1));
    }

    /** True when the pet took a drop. */
    private boolean fetch(Character c, Pet pet, long now) {
        Point p = at(c, pet);
        tried.values().removeIf(t -> t <= now);
        if (c.getMap().getDroppedItemCount() == 0) { // no drop on the map: nothing to scan its objects for
            return false;
        }
        MapItem m = nextLoot(c, p, c.getMap().getMapObjectsInRange(p, 170.0 * 170.0, List.of(MapObjectType.ITEM)), it -> tried.containsKey(it.getObjectId()));
        if (m == null) {
            return false;
        }
        PET_LOOT.handlePacket(BotPackets.in(BotActs.petLoot(pet.getUniqueId(), b.fieldKey(), tick(), p.x, p.y, m.getObjectId(), 0)), c.getClient());
        tried.put(m.getObjectId(), now + LOOT_DELAY_MS);
        if (!m.isPickedUp()) {
            return false;
        }
        if (m.getMeso() > 0) {
            b.stats.mesos += m.getMeso();
        } else {
            b.stats.items++;
            if (m.getItemId() / 1_000_000 == 1) {
                BotEvents.emit(c, BotEvents.Kind.LOOT_RARE, m.getItemId(), 1, 0, 0);
            }
        }
        return true;
    }

    /** The pet follows the owner, or goes for a drop when it wears Wing Boots, through the client's move-pet packet: one packet per MOVE_MS with the fragments of that time. */
    private void walk(Character c, Pet pet, long now) {
        Point owner = c.getPosition();
        Point from = at(c, pet);
        if (b.body != null && b.body.phys.climbing()) { // client-truth.log: on a rope or ladder the pet hangs on his back, at his spot, stance 30/31, fh the ladder's -sn
            List<int[]> hang = new ArrayList<>();
            hang.add(new int[]{0, owner.x, owner.y, 0, 0, -b.body.phys.ladderSn(), left ? 31 : 30, MOVE_MS});
            MOVE_PET.handlePacket(BotPackets.in(BotActs.movePet(pet.getUniqueId(), from.x, from.y, hang)), c.getClient());
            return;
        }
        MapItem drop = null;
        if (worn(c, WING_BOOTS)) {
            drop = sweep(c, from, owner, c.getMap().getMapObjectsInRange(owner, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM)), it -> tried.containsKey(it.getObjectId()));
        }
        int walk = b.body == null ? (int) BotPhysics.WALK_PX_S : (int) Math.round(BotPhysics.WALK_PX_S * b.body.phys.speedStat() / 100); // the owner's walk speed
        Point to = follow(from, owner, drop == null ? null : drop.getPosition(), walk);
        int fh = pet.getFh();
        if (!to.equals(from)) {
            left = to.x != from.x ? to.x < from.x : left;
            Foothold f = c.getMap().getFootholds().findBelow(new Point(to.x, owner.y - 10));
            if (f != null) {
                to.y = f.calculateFooting(to.x);
                fh = f.getId();
            }
        }
        List<int[]> frags = new ArrayList<>();
        int ms = to.x == from.x ? 0 : Math.abs(to.x - from.x) * 1000 / walk;
        if (ms > 0 && ms <= MOVE_MS) {
            frags.add(new int[]{0, to.x, to.y, left ? -walk : walk, 0, fh, left ? 3 : 2, ms});
        }
        idle(frags, to, fh, MOVE_MS - (frags.isEmpty() ? 0 : ms));
        MOVE_PET.handlePacket(BotPackets.in(BotActs.movePet(pet.getUniqueId(), from.x, from.y, frags)), c.getClient());
    }

    /** Standing fragments for `total` ms: client-truth.log idle packets are two fragments, stance 4/5 and 22/23 (odd = facing left), the first 30..480 ms. */
    private void idle(List<int[]> frags, Point at, int fh, int total) {
        if (total < 30) {
            return;
        }
        int first = Bot.rng().nextBoolean() ? 22 : 4;
        int d = Math.min(total, 30 * (1 + Bot.rng().nextInt(16)));
        frags.add(new int[]{0, at.x, at.y, 0, 0, fh, first + (left ? 1 : 0), d});
        if (total > d) {
            frags.add(new int[]{0, at.x, at.y, 0, 0, fh, (first == 22 ? 4 : 22) + (left ? 1 : 0), total - d});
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

    /** The drop the pet grabs next: inside its box (0x50d652), nearest in x; null if none. */
    static MapItem nextLoot(Character chr, Point pet, Iterable<? extends MapObject> drops, Predicate<MapItem> skip) {
        return pick(chr, pet, null, drops, skip);
    }

    /** The drop a Wing Boots pet walks to: within ownerX +- SWEEP_X and its own y +- SWEEP_Y (sweep 0x5110a8), nearest in x; null if none. */
    static MapItem sweep(Character chr, Point pet, Point owner, Iterable<? extends MapObject> drops, Predicate<MapItem> skip) {
        return pick(chr, pet, owner, drops, skip);
    }

    /**
     * The drop the client's pet may take (CDropPool 0x50d652 / sweep 0x5110a8) that the server and the bag allow: not a player's drop, lying
     * LOOT_DELAY_MS, the pouch for items / magnet for mesos, ownership mine (or his party's, or free; after OWNER_MS only with Magic Scales),
     * no ignored item; the sweep when `owner` is given, else the grab box around the pet.
     */
    private static MapItem pick(Character chr, Point pet, Point owner, Iterable<? extends MapObject> drops, Predicate<MapItem> skip) {
        Rights r = lootRights(chr);
        boolean sweep = owner != null;
        boolean scales = worn(chr, MAGIC_SCALES);
        boolean ignore = chr.isEquippedPetItemIgnore();
        Set<Integer> excluded = ignore ? chr.getExcludedItems() : Set.of();
        MapItem best = null;
        int bestD = Integer.MAX_VALUE;
        for (MapObject o : drops) {
            if (!(o instanceof MapItem m)) {
                continue;
            }
            boolean meso = m.getMeso() > 0;
            boolean mine = m.getOwnerId() == chr.getId() || m.getPartyOwnerId() == chr.getPartyId(); // as the packet's owner type: MapItem.hasClientsideOwnership without the expiry
            if (m.isPickedUp() || m.isPlayerDrop() || m.age() < LOOT_DELAY_MS || !(meso ? r.mesos() : r.items()) || !m.canBePickedBy(chr) || server.bot.fight.BotLoot.belongsToPlayer(chr.getMap(), chr, m) || skip.test(m)
                    || !mine && m.getDropType() < 2 && !(scales && m.age() > OWNER_MS)
                    || (meso ? excluded.contains(Integer.MAX_VALUE) : excluded.contains(m.getItem().getItemId()))
                    || !meso && !InventoryManipulator.checkSpace(chr.getClient(), m.getItemId(), m.getItem().getQuantity(), "")) {
                continue;
            }
            Point p = m.getPosition();
            boolean in = sweep ? Math.abs(p.x - owner.x) < SWEEP_X && Math.abs(p.y - pet.y) < SWEEP_Y
                    : p.x >= pet.x - LOOT_LEFT && p.x < pet.x + LOOT_RIGHT && p.y >= pet.y - LOOT_UP && p.y < pet.y + LOOT_DOWN;
            int d = Math.abs(p.x - pet.x);
            if (in && d < bestD) {
                bestD = d;
                best = m;
            }
        }
        return best;
    }

    /**
     * Where the pet is one MOVE_MS later (pet client 0xa0b8bd): owner outside the leash box and it snaps to him; else it walks `walk` px/s
     * toward the drop it goes for, or toward the owner until it is within FOLLOW_STOP of his x. y is the caller's (foothold).
     */
    static Point follow(Point pet, Point owner, Point drop, int walk) {
        if (owner.x < pet.x - LEASH_X || owner.x >= pet.x + LEASH_X || owner.y < pet.y - LEASH_Y || owner.y >= pet.y + LEASH_Y) {
            return new Point(owner);
        }
        int dx = (drop == null ? owner : drop).x - pet.x;
        int go = drop == null ? Math.abs(dx) - (FOLLOW_STOP - 1) : Math.abs(dx);
        int step = Math.min(walk * MOVE_MS / 1000, go);
        return step <= 0 ? new Point(pet) : new Point(pet.x + Integer.signum(dx) * step, pet.y);
    }
}
