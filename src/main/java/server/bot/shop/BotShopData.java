package server.bot.shop;

import constants.id.MapId;
import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.fight.BotAmmo;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.StatEffect;
import server.life.NPC;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.Portal;
import server.maps.MapleMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;

/** Pure shop lookups: potion kinds, best-value options, shop and NPC discovery, budget shares. */
public final class BotShopData {
    public enum Kind {HP, MP, MIXED, SCROLL, AMMO, OTHER}

    public record Use(short slot, int qty, Kind kind) {
    }
    /** A shop potion: its slot in the shop, price, and what it restores (capped at his max). */
    public record Option(int index, int itemId, int price, long restore) {
    }

    public static int count(List<Use> uses, Kind kind) {
        int n = 0;
        for (Use u : uses) {
            if (u.kind() == kind) {
                n += u.qty();
            }
        }
        return n;
    }
    private static final int WHITE_POTION_HP = 300; // the biggest HP potion the towns' shops sell

    /** What a potion must restore to count as one: a tenth of his max HP, at most a White Potion. */
    private static int hpUnit(int max) {
        return Math.min(WHITE_POTION_HP, max / 10);
    }

    /** His HP potions, one too small for him as its share of a real one, under a third of it not at all: 200 apples are no stock for a boss. */
    static int hpHeld(Character bot) {
        Snap s = snap(bot);
        int max = bot.getCurrentMaxHp();
        if (s.hp[0] != max) {
            double n = 0;
            for (int i = 0; i < s.items.length; i++) {
                if (s.pos[i] >= 1 && s.pos[i] <= s.limit && kind(s.items[i].getItemId()) == Kind.HP) {
                    double share = restore(effect(s.items[i].getItemId()), Kind.HP, max) / (double) Math.max(1, hpUnit(max));
                    n += share < 1 / 3.0 ? 0 : s.qty[i] * Math.min(1, share);
                }
            }
            s.hp[1] = (int) Math.ceil(n);
            s.hp[0] = max;
        }
        return s.hp[1];
    }

    private static final int[] AMMO_TOWNS = {100000000, 103000000, 120000000, 101000000, 102000000, 104000000, 200000000, 211000000, 220000000};

    /** The first shop selling ammo his weapon takes: his own town's, else the Victoria / Ossyria towns' (arrows Henesys, stars Kerning, bullets Nautilus). */
    private static final Map<Integer, Integer> NPC_MAP = new ConcurrentHashMap<>();

    /** The map the shop's NPC stands on (Etc.wz NpcLocation, the first one), 0 when unknown. */
    static int shopMap(Shop s) {
        return NPC_MAP.computeIfAbsent(s.getNpcId(), id -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.ETC).getData("NpcLocation.img");
            Data npc = d == null ? null : d.getChildByPath(Integer.toString(id));
            return npc == null ? 0 : DataTool.getInt("0", npc, 0);
        });
    }

    public static Shop ammoShop(Character bot) {
        int wid = weaponId(bot);
        List<MapleMap> towns = new ArrayList<>(List.of(bot.getMap().getReturnMap()));
        for (int id : AMMO_TOWNS) {
            towns.add(bot.getMap().getChannelServer().getMapFactory().getMap(id));
        }
        for (MapleMap town : towns) {
            for (NPC npc : npcs(town)) {
                Shop s = ShopFactory.getInstance().getShopForNPC(npc.getId());
                if (s != null && s.getItems().stream().anyMatch(i -> i.getPrice() > 0 && BotAmmo.fits(wid, i.getItemId(), bot.getLevel()))) {
                    return s;
                }
            }
        }
        return null;
    }
    private static final Map<Integer, List<Shop>> EQUIP_SHOPS = new ConcurrentHashMap<>();

    /** The shops that sell equips (weapon, armour, hat shops) in his town and its buildings first, then the other towns' (a shop's stock never changes). */
    static List<Shop> equipShops(Character bot) {
        MapleMap here = bot.getMap();
        List<Integer> towns = new ArrayList<>(List.of(here.getReturnMapId() == MapId.NONE ? here.getId() : here.getReturnMapId()));
        for (int id : AMMO_TOWNS) {
            towns.add(id);
        }
        List<Shop> out = new ArrayList<>();
        for (int town : towns) { // a town's map is fetched only the first time: asked every think
            for (Shop s : EQUIP_SHOPS.computeIfAbsent(town, id -> npcs(id == here.getId() ? here : here.getChannelServer().getMapFactory().getMap(id))
                    .stream().map(n -> ShopFactory.getInstance().getShopForNPC(n.getId()))
                    .filter(s -> s != null && s.getItems().stream().anyMatch(i -> i.getPrice() > 1 && ItemConstants.getInventoryType(i.getItemId()) == InventoryType.EQUIP)).distinct().toList())) {
                if (!out.contains(s)) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    static Shop potionShop(MapleMap town) {
        for (NPC npc : npcs(town)) {
            Shop s = ShopFactory.getInstance().getShopForNPC(npc.getId());
            if (s != null && s.getItems().stream().anyMatch(i -> i.getPrice() > 0
                    && (kind(i.getItemId()) == Kind.HP || kind(i.getItemId()) == Kind.MP))) {
                return s;
            }
        }
        return null;
    }
    /** The town's NPCs, then those of the maps its portals lead to, two hops, same town prefix, no field: Henesys sells potions in 100000102, behind the Market. */
    public static List<NPC> npcs(MapleMap town) {
        List<NPC> out = new ArrayList<>();
        Set<Integer> seen = new HashSet<>(Set.of(town.getId()));
        List<MapleMap> level = List.of(town);
        for (int hop = 0; hop < 3 && !level.isEmpty(); hop++) {
            List<MapleMap> next = new ArrayList<>();
            for (MapleMap m : level) {
                for (MapObject o : m.getMapObjects()) {
                    if (o.getType() == MapObjectType.NPC && o instanceof NPC npc) {
                        out.add(npc);
                    }
                }
                for (Portal p : hop < 2 ? m.getPortals() : List.<Portal>of()) {
                    int to = p.getTargetMapId();
                    if (to / 1_000_000 == town.getId() / 1_000_000 && to % 10_000 != 0 && seen.add(to)) { // buildings, not the town's fields
                        next.add(town.getChannelServer().getMapFactory().getMap(to));
                    }
                }
            }
            level = next;
        }
        return out;
    }
    /** Item effect, or null for an item without effect data (getItemEffect throws on those). */
    public static StatEffect effect(int itemId) {
        return EFFECTS.computeIfAbsent(itemId, id -> { // the provider re-reads the item's WZ file under one lock on every miss
            try {
                return java.util.Optional.ofNullable(ItemInformationProvider.getInstance().getItemEffect(id));
            } catch (RuntimeException e) {
                return java.util.Optional.empty();
            }
        }).orElse(null);
    }

    private static final java.util.Map<Integer, java.util.Optional<StatEffect>> EFFECTS = new java.util.concurrent.ConcurrentHashMap<>();

    static Kind kind(int itemId) {
        if (ItemConstants.getInventoryType(itemId) != InventoryType.USE) {
            return Kind.OTHER;
        }
        if (itemId / 10000 == 204) {
            return Kind.SCROLL;
        }
        if (ItemConstants.isRechargeable(itemId) || ItemConstants.isArrow(itemId)) {
            return Kind.AMMO; // never sold for room
        }
        StatEffect e = effect(itemId);
        if (e != null) {
            boolean hp = e.getHp() > 0 || e.getHpRate() > 0;
            boolean mp = e.getMp() > 0 || e.getMpRate() > 0;
            if (hp || mp) {
                return hp != mp ? (hp ? Kind.HP : Kind.MP) : Kind.MIXED; // never sold
            }
        }
        return Kind.OTHER;
    }

    /** The USE bag as it was scanned: valid while the slot map is unchanged and every item still has its slot and quantity. */
    private record Snap(int rev, short limit, Item[] items, short[] pos, short[] qty, List<Use> uses, int[] hp) { // hp: hpHeld at that max HP
        boolean fresh(Inventory inv) {
            if (inv.rev() != rev) {
                return false;
            }
            for (int i = 0; i < items.length; i++) {
                if (items[i].getPosition() != pos[i] || items[i].getQuantity() != qty[i]) {
                    return false;
                }
            }
            return true;
        }
    }

    private static Snap snap(Character bot) {
        Inventory inv = bot.getInventory(InventoryType.USE);
        if (inv.snap instanceof Snap c && c.fresh(inv)) {
            return c;
        }
        Snap s = scan(inv);
        inv.snap = s;
        return s;
    }

    public static List<Use> uses(Character bot) {
        return snap(bot).uses;
    }

    /** The USE items in list() order, from the cached scan: read only. */
    static Item[] useItems(Character bot) {
        return snap(bot).items;
    }

    /** What BotAmmo.count(wid, level, BotAmmo.bag(bot)) sums, from the cached scan. */
    static int ammoCount(Character bot, int wid, int level) {
        Snap s = snap(bot);
        int n = 0;
        for (int i = 0; i < s.items.length; i++) {
            if (s.pos[i] >= 1 && s.pos[i] <= s.limit && BotAmmo.fits(wid, s.items[i].getItemId(), level)) {
                n += s.qty[i];
            }
        }
        return n;
    }

    /** Full stacks of his weapon's stars he carries (each stack as a share of its own size), from the cached scan. */
    static double ammoSets(Character bot, int wid, int level) {
        Snap s = snap(bot);
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        double n = 0;
        for (int i = 0; i < s.items.length; i++) {
            int id = s.items[i].getItemId();
            if (s.pos[i] >= 1 && s.pos[i] <= s.limit && BotAmmo.fits(wid, id, level)) {
                n += (double) s.qty[i] / Math.max(1, ii.getSlotMax(bot.getClient(), id));
            }
        }
        return n;
    }

    static List<Use> scanUses(Character bot) {
        return scan(bot.getInventory(InventoryType.USE)).uses;
    }

    private static Snap scan(Inventory inv) {
        inv.lockInventory();
        try {
            short limit = inv.getSlotLimit();
            Item[] items = inv.list().toArray(new Item[0]);
            short[] pos = new short[items.length];
            short[] qty = new short[items.length];
            List<Use> out = new ArrayList<>();
            for (int i = 0; i < items.length; i++) {
                Item it = items[i];
                pos[i] = it.getPosition();
                qty[i] = it.getQuantity();
                if (pos[i] >= 1 && pos[i] <= limit) {
                    out.add(new Use(pos[i], qty[i], kind(it.getItemId())));
                }
            }
            out.sort(Comparator.comparingInt(Use::slot));
            return new Snap(inv.rev(), limit, items, pos, qty, java.util.Collections.unmodifiableList(out), new int[2]);
        } finally {
            inv.unlockInventory();
        }
    }
    private static long restore(StatEffect e, Kind kind, int max) {
        long r = kind == Kind.HP ? Math.max(e.getHp(), (long) (e.getHpRate() * max)) : Math.max(e.getMp(), (long) (e.getMpRate() * max));
        return Math.min(r, max); // overheal is waste
    }

    /** Most restored per meso; on a tie the bigger restore (fewer potions to drink). Null when none. */
    public static Option best(List<Option> options) {
        Option best = null;
        for (Option o : options) {
            if (o.price() <= 0 || o.restore() <= 0) {
                continue;
            }
            if (best == null) {
                best = o;
                continue;
            }
            long a = o.restore() * best.price();
            long b = best.restore() * o.price();
            if (a > b || a == b && o.restore() > best.restore()) {
                best = o;
            }
        }
        return best;
    }

    /** Share of the mesos for HP when he drank none yet: mages live on MP, warriors on HP. */
    static double hpShare(int job) {
        return job % 1000 / 100 == 2 ? 0.3 : job % 1000 / 100 == 1 ? 0.7 : 0.5;
    }

    /** Share of the mesos for HP, 0..1: by potions drunk since the last run, else `byClass`. A kind the shop lacks gets nothing. */
    static double hpShare(int hpDrunk, int mpDrunk, boolean hasHp, boolean hasMp, double byClass) {
        if (!hasMp) {
            return 1;
        }
        if (!hasHp) {
            return 0;
        }
        return hpDrunk + mpDrunk == 0 ? byClass : hpDrunk / (double) (hpDrunk + mpDrunk);
    }
    // behaviour, not game data (owner): spend part of the meso and keep the rest
    static final double BUDGET = 0.4;

    /** A player carries a few hundred potions of a kind, not a bag full: counted over the whole kind, as BotSupply.sellList sells what exceeds it, so a visit never buys back what it sold. */
    static int room(Character bot, int itemId) {
        return room(carry(bot), uses(bot), kind(itemId));
    }

    static int room(int carry, List<Use> uses, Kind kind) {
        return Math.max(0, carry - count(uses, kind));
    }

    static int carry(Character bot) {
        return 200 + Math.floorMod(bot.getId(), 3) * 100;
    }

    /** How many to buy: what the mesos pay for, up to what the free slots hold. */
    static int quantity(Option o, long mesos, int capacity) {
        return (int) Math.max(0, Math.min(Math.min(mesos / o.price(), capacity), Short.MAX_VALUE));
    }
    public static final Map<Integer, Optional<Shop>> SHOPS = new ConcurrentHashMap<>();

    /** The potion shop of his town, else the first of the Victoria / Ossyria towns' (Sleepywood, where the Ant Tunnel bots train, has none). */
    private static Shop potionShopNear(Character bot, MapleMap town) {
        Shop s = potionShop(town);
        for (int i = 0; s == null && i < AMMO_TOWNS.length; i++) {
            s = potionShop(bot.getMap().getChannelServer().getMapFactory().getMap(AMMO_TOWNS[i]));
        }
        return s;
    }

    static Shop townShop(Character bot) {
        MapleMap here = bot.getMap();
        Optional<Shop> known = here == null ? null : SHOPS.get(here.getReturnMapId() == MapId.NONE ? here.getId() : here.getReturnMapId()); // asked every swing: the map's own town id spares the channel lookup
        if (known != null) {
            return known.orElse(null);
        }
        MapleMap t = null;
        try {
            t = bot.getMap().getReturnMap();
        } catch (RuntimeException e) {
            // no channel (headless sim): no shop data
        }
        MapleMap town = t;
        return town == null ? null : SHOPS.computeIfAbsent(town.getId(), id -> Optional.ofNullable(potionShopNear(bot, town))).orElse(null);
    }

    /** Mesos one restored point costs him: the best shop potion of the kind (the ranking above); with no shop, the cheapest potion he carries; 0 with neither. */
    public static double mesoPerPoint(Character bot, Kind kind) {
        Shop s = townShop(bot);
        Option o = s == null ? null : best(bot, s, kind);
        if (o == null) {
            int max = kind == Kind.HP ? bot.getCurrentMaxHp() : bot.getCurrentMaxMp();
            for (Use u : uses(bot)) {
                int id = bot.getInventory(InventoryType.USE).getItem(u.slot()).getItemId();
                StatEffect e = u.kind() == kind ? effect(id) : null;
                int price = e == null ? -1 : ItemInformationProvider.getInstance().getPrice(id, 1);
                if (price > 0 && restore(e, kind, max) > 0 && (o == null || price < o.price())) {
                    o = new Option(0, id, price, restore(e, kind, max));
                }
            }
        }
        return o == null ? 0 : (double) o.price() / o.restore();
    }
    private record BestKey(Shop shop, Kind kind, int max) {
    }

    private static final Map<BestKey, Optional<Option>> BEST = new ConcurrentHashMap<>(); // a shop's stock never changes; asked on every swing choice

    public static Option best(Character bot, Shop shop, Kind kind) {
        if (kind == Kind.MP && server.bot.JobFamily.beginner(bot.getJob().getId())) { // his only MP cost is Three Snails (3 MP): his own pool covers it, no MP stock and no shop run waits on one
            return null;
        }
        int max = kind == Kind.HP ? bot.getCurrentMaxHp() : bot.getCurrentMaxMp();
        if (BEST.size() > 20_000) {
            BEST.clear();
        }
        return BEST.computeIfAbsent(new BestKey(shop, kind, max), k -> Optional.ofNullable(best(shop, kind, max))).orElse(null);
    }

    private static Option best(Shop shop, Kind kind, int max) {
        List<Option> options = new ArrayList<>();
        for (int i = 0; i < shop.getItems().size(); i++) {
            ShopItem it = shop.getItems().get(i);
            StatEffect e = it.getPrice() > 0 && kind(it.getItemId()) == kind ? effect(it.getItemId()) : null;
            if (e != null) {
                options.add(new Option(i, it.getItemId(), it.getPrice(), restore(e, kind, max)));
            }
        }
        if (kind == Kind.HP) { // too small to keep up with a hit is no bargain; a shop with only such sells him its biggest
            long need = Math.min(hpUnit(max), options.stream().mapToLong(Option::restore).max().orElse(0));
            options.removeIf(o -> o.restore() < need);
        }
        return best(options);
    }
    private record Weapon(int rev, int id) {
    }

    static int weaponId(Character bot) {
        Inventory inv = bot.getInventory(InventoryType.EQUIPPED);
        if (inv.snap instanceof Weapon w && w.rev == inv.rev()) {
            return w.id;
        }
        inv.lockInventory();
        try {
            Item it = inv.getItem((short) -11);
            Weapon w = new Weapon(inv.rev(), it == null ? 0 : it.getItemId());
            inv.snap = w;
            return w.id;
        } finally {
            inv.unlockInventory();
        }
    }

    static int weaponIdUncached(Character bot) {
        Item w = bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        return w == null ? 0 : w.getItemId();
    }
}
