package server.bot;

import client.Character;
import client.inventory.Equip;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import constants.id.ItemId;
import constants.inventory.ItemConstants;
import net.server.Server;
import net.server.channel.handlers.ItemMoveHandler;
import net.server.channel.handlers.NPCShopHandler;
import net.server.channel.handlers.ScrollHandler;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.StatEffect;
import server.life.Monster;
import server.life.NPC;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.Portal;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;

/** Potion run: when HP or MP potions run low, walk to a monster-free platform, stand there a few seconds, then do the shop visit through the real handlers: sell junk, buy potions / ammo / gear, wear upgrades, scroll. */
final class BotShop {
    static final int LOW = 20;
    private static final int COOLDOWN_MS = 300_000;
    private static final int WEAPON_CHECK_MS = 60_000;
    private static final int WALK_MS = 60_000;
    private static final int SHOP_MIN_MS = 3000;
    private static final int SHOP_MAX_MS = 5000;
    private static final int ACT_MS = 400; // ItemMoveHandler drops moves closer than 300 ms
    private static final int[] SCROLL_SHOPS = {1052104, 9000069}; // Tulcus, Inkwell
    private static final NPCShopHandler SHOP_PACKETS = new NPCShopHandler();
    private static final ItemMoveHandler MOVE = new ItemMoveHandler();
    private static final ScrollHandler SCROLL = new ScrollHandler();

    enum Kind {HP, MP, MIXED, SCROLL, OTHER}

    record Use(short slot, int qty, Kind kind) {
    }

    private Character runner;
    private int phase; // 0 idle, 1 walking to the spot, 2 standing there, 3 doing the visit one step at a time
    private final Deque<Runnable> acts = new ArrayDeque<>();
    private long nextAt;
    private int[] fought = {};
    private long cooldownUntil;
    private long brokeUntil;
    private long weaponCheckAt;
    private Point spot;
    private volatile boolean asked; // the owner asked: the next tick starts a run, cooldown or not
    private volatile boolean visit; // chill time in town: the next tick starts a gear visit (trade, wear, scroll), potions or not
    private boolean scrolls; // this run is a gear visit: only then does he scroll, never between kills
    private Shop shop;
    private int hpDrunk;
    private int mpDrunk;

    /** A shop potion: its slot in the shop, price, and what it restores (capped at his max). */
    record Option(int index, int itemId, int price, long restore) {
    }

    static int count(List<Use> uses, Kind kind) {
        return uses.stream().filter(u -> u.kind() == kind).mapToInt(Use::qty).sum();
    }

    static boolean needed(List<Use> uses) {
        return count(uses, Kind.HP) < LOW || count(uses, Kind.MP) < LOW;
    }

    /** A run is worth it: a kind he is low on, and his mesos pay for at least one of the shop's best potion of it. */
    static boolean affordable(int heldHp, int heldMp, long mesos, Option hp, Option mp) {
        return heldHp < LOW && hp != null && mesos >= hp.price() || heldMp < LOW && mp != null && mesos >= mp.price();
    }

    static boolean affordable(Character bot) {
        Shop s = townShop(bot);
        List<Use> uses = uses(bot);
        return s != null && affordable(count(uses, Kind.HP), count(uses, Kind.MP), bot.getMeso(), best(bot, s, Kind.HP), best(bot, s, Kind.MP));
    }

    /** Slots to sell for room, in order: other use items, then scrolls. Anything that restores HP or MP is never sold. */
    static List<Short> sellOrder(List<Use> uses) {
        List<Short> out = new ArrayList<>();
        for (Kind k : new Kind[]{Kind.OTHER, Kind.SCROLL}) {
            uses.stream().filter(u -> u.kind() == k).forEach(u -> out.add(u.slot()));
        }
        return out;
    }

    /** The spot the bot should be at while on a run, or null when not on one. */
    Point tick(Character bot, Character leader, long now) {
        if (runner != bot) {
            runner = bot;
            phase = 0;
            acts.clear();
        }
        if (phase == 0 && visit && bot.getMap().isTown()) {
            visit = false;
            scrolls = start(bot, leader, now, potionShop(bot.getMap().getReturnMap()), safeSpot(bot), false);
            if (!scrolls) {
                return null;
            }
        } else if (phase == 0) {
            scrolls = false;
            boolean ask = asked;
            asked = false;
            Shop gear = null;
            if (!ask && now >= cooldownUntil && now >= weaponCheckAt) {
                weaponCheckAt = now + WEAPON_CHECK_MS;
                gear = weaponShop(bot);
            }
            if (gear == null) {
                if (!ask && (now < cooldownUntil && !outOfMp(bot) || now < brokeUntil || !needed(uses(bot)) && !lowAmmo(bot))) {
                    return null;
                }
                if (!affordable(bot) && !(lowAmmo(bot) && bot.getMeso() > 0)) { // nothing to buy yet: keep farming for mesos, look again in a second
                    brokeUntil = now + 1000;
                    return null;
                }
            }
            cooldownUntil = gear != null ? now : now + COOLDOWN_MS; // a new bow still wants its arrows
            if (!start(bot, leader, now, gear != null ? gear : lowAmmo(bot) ? ammoShop(bot) : potionShop(bot.getMap().getReturnMap()), safeSpot(bot), !ask && gear == null)) {
                brokeUntil = now + 1000;
                return null;
            }
        } else if (phase == 1 && now >= nextAt) {
            phase = 0;
            return null;
        } else if (phase == 2 && now >= nextAt) {
            acts.clear();
            for (Step st : steps(scrolls)) {
                acts.add(st == Step.TRADE ? () -> trade(bot) : st == Step.WEAR ? () -> wear(bot, -1) : () -> scroll(bot, -1));
            }
            phase = 3;
            nextAt = now;
        } else if (phase == 3 && now >= nextAt) {
            Runnable act = acts.poll();
            if (act == null) {
                if (!scrolls) {
                    say(bot, leader, "Back with potions.");
                }
                phase = 0;
                return null;
            }
            act.run();
            nextAt = now + ACT_MS;
        }
        return spot;
    }

    /** Owner rule "out means go refill": no MP potion left and MP under the cheapest attack skill he knows, so the run cooldown does not hold him. */
    static boolean outOfMp(Character bot) {
        if (count(uses(bot), Kind.MP) > 0) {
            return false;
        }
        int cheapest = Integer.MAX_VALUE;
        for (client.Skill sk : new ArrayList<>(bot.getSkills().keySet())) {
            int lv = bot.getSkillLevel(sk);
            StatEffect e = lv > 0 ? sk.getEffect(lv) : null;
            if (e != null && e.getDamage() > 0 && e.getAttackCount() > 0 && e.getMpCon() > 0) {
                cheapest = Math.min(cheapest, e.getMpCon());
            }
        }
        return bot.getMp() < cheapest && cheapest != Integer.MAX_VALUE;
    }

    /** Begins a run to the spot; false when there is no shop or no safe spot. The owner's own question is answered in chat, so no announcement then. */
    boolean start(Character bot, Character leader, long now, Shop town, Point at, boolean announce) {
        shop = town;
        spot = at;
        if (shop == null || spot == null) {
            return false;
        }
        runner = bot;
        mobs(bot);
        if (announce) {
            say(bot, leader, "Low on potions, going somewhere quiet to buy some.");
        }
        phase = 1;
        nextAt = now + WALK_MS; // gives up walking after this
        return true;
    }

    boolean running() {
        return phase != 0;
    }

    /** The leader asked about restocking: the normal run starts on the next tick when he holds less than a full stack of a potion kind. True when he is on it (or already was). */
    boolean restock(Character bot) {
        asked = phase == 0 && worth(bot);
        return asked || phase != 0;
    }

    /** Chill time in town: a gear visit once he stands in a town; off when the activity ends. */
    void gearVisit(boolean on) {
        visit = on;
    }

    enum Step {TRADE, WEAR, SCROLL}

    static List<Step> steps(boolean gearVisit) {
        return gearVisit ? List.of(Step.TRADE, Step.WEAR, Step.SCROLL) : List.of(Step.TRADE, Step.WEAR);
    }

    /** Holding less than one full stack of either potion kind (a stack of 0: he does not use that kind). */
    static boolean worth(int heldHp, int hpStack, int heldMp, int mpStack) {
        return heldHp < hpStack || heldMp < mpStack;
    }

    /** True when he holds less than a full stack of his best shop HP potion, or of his best shop MP potion. */
    static boolean worth(Character bot) {
        Shop s = townShop(bot);
        if (s == null) {
            return false;
        }
        Option hp = best(bot, s, Kind.HP);
        Option mp = best(bot, s, Kind.MP);
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        List<Use> uses = uses(bot);
        return worth(count(uses, Kind.HP), hp == null ? 0 : ii.getSlotMax(bot.getClient(), hp.itemId()),
                count(uses, Kind.MP), mp == null ? 0 : ii.getSlotMax(bot.getClient(), mp.itemId()));
    }

    /** The bot reached the spot: stand there a few seconds as if shopping. */
    void arrived(long now) {
        if (phase == 1) {
            phase = 2;
            nextAt = now + SHOP_MIN_MS + (long) (Bot.rng().nextDouble() * (SHOP_MAX_MS - SHOP_MIN_MS));
        }
    }

    /** Centre of the nearest reachable platform with no monsters on it (the bot's own first), or null. */
    private static Point safeSpot(Character bot) {
        BotNav nav = BotNav.of(bot.getMap());
        int here = nav == null ? -1 : nav.platformAt(bot.getPosition());
        if (here < 0) {
            return null;
        }
        Set<Integer> busy = new HashSet<>();
        for (Monster m : bot.getMap().getAllMonsters()) {
            busy.add(nav.platformAt(m.getPosition()));
        }
        for (BotNav.Plat p : nav.near(here, bot.getPosition(), Integer.MAX_VALUE)) {
            if (!busy.contains(p.id())) {
                return p.centre();
            }
        }
        return null;
    }

    private static void say(Character bot, Character leader, String text) {
        if (bot.getParty() != null) {
            bot.getWorldServer().partyChat(bot.getParty(), text, bot.getName());
        } else if (leader != null) {
            leader.dropMessage(5, text);
        }
    }

    private static final int[] AMMO_TOWNS = {100000000, 103000000, 120000000, 101000000, 102000000, 104000000, 200000000, 211000000, 220000000};

    /** The first shop selling ammo his weapon takes: his own town's, else the Victoria / Ossyria towns' (arrows Henesys, stars Kerning, bullets Nautilus). */
    static Shop ammoShop(Character bot) {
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

    /** The equips a shop sells that his gear share of the mesos pays (BUDGET is the potions'): item id -> price. */
    private static Map<Integer, Long> equips(Character bot, Shop shop) {
        Map<Integer, Long> out = new HashMap<>();
        shop.getItems().stream().filter(i -> i.getPrice() > 0 && i.getPrice() <= bot.getMeso() * (1 - BUDGET) && ItemConstants.getInventoryType(i.getItemId()) == InventoryType.EQUIP)
                .forEach(i -> out.put(i.getItemId(), (long) i.getPrice()));
        return out;
    }

    /** The first shop of his town (and its buildings) with a weapon BotGear would buy and wear: the Beginner's sword after a Magician advance, or any upgrade. */
    private Shop weaponShop(Character bot) {
        MapleMap town;
        try {
            town = bot.getMap().getReturnMap();
        } catch (RuntimeException e) {
            return null; // no channel (headless sim): no shop data
        }
        List<BotGear.Mob> mobs = mobs(bot);
        for (NPC npc : npcs(town)) {
            Shop s = ShopFactory.getInstance().getShopForNPC(npc.getId());
            Map<Integer, Long> equips = s == null ? Map.of() : equips(bot, s);
            if (!equips.isEmpty() && BotGear.best(bot, mobs, equips).containsKey(-11)) {
                return s;
            }
        }
        return null;
    }

    private static Shop potionShop(MapleMap town) {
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
    static List<NPC> npcs(MapleMap town) {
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
    static StatEffect effect(int itemId) {
        return EFFECTS.computeIfAbsent(itemId, id -> { // the provider re-reads the item's WZ file under one lock on every miss
            try {
                return java.util.Optional.ofNullable(ItemInformationProvider.getInstance().getItemEffect(id));
            } catch (RuntimeException e) {
                return java.util.Optional.empty();
            }
        }).orElse(null);
    }

    private static final java.util.Map<Integer, java.util.Optional<StatEffect>> EFFECTS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Kind kind(int itemId) {
        if (ItemConstants.getInventoryType(itemId) != InventoryType.USE) {
            return Kind.OTHER;
        }
        if (itemId / 10000 == 204) {
            return Kind.SCROLL;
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

    static List<Use> uses(Character bot) {
        List<Use> out = new ArrayList<>();
        Inventory inv = bot.getInventory(InventoryType.USE);
        short limit = inv.getSlotLimit();
        for (short s = 1; s <= limit; s++) {
            Item it = inv.getItem(s);
            if (it != null) {
                out.add(new Use(s, it.getQuantity(), kind(it.getItemId())));
            }
        }
        return out;
    }

    /** Counts a potion he drank, to split the next purchase by what he really uses. */
    void drank(int hp, int mp) {
        hpDrunk += hp > 0 ? 1 : 0;
        mpDrunk += mp > 0 ? 1 : 0;
    }

    private static long restore(StatEffect e, Kind kind, int max) {
        long r = kind == Kind.HP ? Math.max(e.getHp(), (long) (e.getHpRate() * max / 100)) : Math.max(e.getMp(), (long) (e.getMpRate() * max / 100));
        return Math.min(r, max); // overheal is waste
    }

    /** Most restored per meso; on a tie the bigger restore (fewer potions to drink). Null when none. */
    static Option best(List<Option> options) {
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

    // behaviour, not game data (owner): spend part of the meso and keep the rest; even a rich player holds 1k-3k of a potion
    static final double BUDGET = 0.4;

    static int room(Character bot, int itemId) {
        int held = 1000 + Math.floorMod(bot.getId(), 3) * 1000;
        return Math.max(0, held - bot.getItemQuantity(itemId, false));
    }

    /** How many to buy: what the mesos pay for, up to what the free slots hold. */
    static int quantity(Option o, long mesos, int capacity) {
        return (int) Math.max(0, Math.min(Math.min(mesos / o.price(), capacity), Short.MAX_VALUE));
    }

    static final Map<Integer, Optional<Shop>> SHOPS = new ConcurrentHashMap<>();

    private static Shop townShop(Character bot) {
        MapleMap t = null;
        try {
            t = bot.getMap().getReturnMap();
        } catch (RuntimeException e) {
            // no channel (headless sim): no shop data
        }
        MapleMap town = t;
        return town == null ? null : SHOPS.computeIfAbsent(town.getId(), id -> Optional.ofNullable(potionShop(town))).orElse(null);
    }

    /** Mesos one restored point costs him: the best shop potion of the kind (the ranking above); with no shop, the cheapest potion he carries; 0 with neither. */
    static double mesoPerPoint(Character bot, Kind kind) {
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

    private Option best(Character bot, Kind kind) {
        return best(bot, shop, kind);
    }

    private record BestKey(Shop shop, Kind kind, int max) {
    }

    private static final Map<BestKey, Optional<Option>> BEST = new ConcurrentHashMap<>(); // a shop's stock never changes; asked on every swing choice

    private static Option best(Character bot, Shop shop, Kind kind) {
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
        return best(options);
    }

    /** Gear is scored against the mobs he trains on: the ones of the last map that had any (towns have none). */
    private List<BotGear.Mob> mobs(Character bot) {
        int[] here = bot.getMap() == null ? new int[0] : bot.getMap().getAllMonsters().stream().mapToInt(Monster::getId).distinct().toArray();
        if (here.length > 0) {
            fought = here;
        }
        return BotGear.mobs(fought);
    }

    private static int tick() {
        return Server.getInstance().getCurrentTimestamp();
    }

    private static int indexOf(Shop s, int itemId) {
        for (int i = 0; i < s.getItems().size(); i++) {
            if (s.getItems().get(i).getItemId() == itemId) {
                return i;
            }
        }
        return -1;
    }

    /** Sells the junk (never an upgrade he is about to wear), then buys what BotSupply.plan says for this shop (potions, ammo, shop gear). */
    private static int weaponId(Character bot) {
        Item w = bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        return w == null ? 0 : w.getItemId();
    }

    static boolean lowAmmo(Character bot) {
        int wid = weaponId(bot);
        return BotAttack.family(bot.getJob().getId(), wid) == BotRanged.INSTANCE
                && BotAmmo.low(BotAmmo.count(wid, bot.getLevel(), BotAmmo.bag(bot)), BotRanged.Spacing.of(bot.getJob().getId()).restockAtAmmo());
    }

    private void trade(Character bot) {
        List<BotGear.Mob> mobs = mobs(bot);
        Set<Short> upgrades = new HashSet<>();
        BotGear.best(bot, mobs, Map.of()).values().forEach(p -> upgrades.add(p.ref().getPosition()));
        bot.setShop(shop);
        for (BotSupply.Sale s : BotSupply.sellList(bot)) {
            Item it = bot.getInventory(s.type()).getItem(s.slot());
            if (it != null && !(s.type() == InventoryType.EQUIP && upgrades.contains(s.slot()))) {
                long before = bot.getMeso();
                SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopSell(s.slot(), it.getItemId(), s.qty())), bot.getClient());
                BotEvents.emit(bot, BotEvents.Kind.SELL, it.getItemId(), s.qty(), (int) (bot.getMeso() - before), 0);
            }
        }
        if (BotAttack.family(bot.getJob().getId(), weaponId(bot)) == BotRanged.INSTANCE) { // ponytail: only the potion shop's ammo rows; a dedicated ammo-shop trip when that town has none
            BotAmmo.run(bot, shop, BotRanged.Spacing.of(bot.getJob().getId()).restockAtAmmo(), (long) (bot.getMeso() * (1 - BUDGET)));
        }
        Option hp = best(bot, Kind.HP);
        Option mp = best(bot, Kind.MP);
        long mesos = (long) (bot.getMeso() * BUDGET); // a player keeps most of his meso for gear and scrolls
        int hpQty = hp == null ? 0 : Math.min(room(bot, hp.itemId()), quantity(hp, (long) (mesos * hpShare(hpDrunk, mpDrunk, true, mp != null, hpShare(bot.getJob().getId()))), capacity(bot, hp.itemId())));
        int mpQty = mp == null ? 0 : Math.min(room(bot, mp.itemId()), quantity(mp, mesos - (hp == null ? 0 : (long) hpQty * hp.price()), capacity(bot, mp.itemId())));
        List<BotSupply.Want> potions = new ArrayList<>();
        if (hp != null) {
            potions.add(new BotSupply.Want(shop.getId(), hp.index(), hp.itemId(), hp.price(), hpQty));
        }
        if (mp != null) {
            potions.add(new BotSupply.Want(shop.getId(), mp.index(), mp.itemId(), mp.price(), mpQty));
        }
        hpDrunk = 0;
        mpDrunk = 0;
        List<BotSupply.Want> gear = new ArrayList<>();
        Map<Integer, Long> equips = equips(bot, shop);
        if (!equips.isEmpty()) {
            BotGear.best(bot, mobs, equips).values().stream().filter(p -> p.price() > 0)
                    .forEach(p -> gear.add(new BotSupply.Want(shop.getId(), indexOf(shop, p.id()), p.id(), (int) p.price(), 1)));
        }
        BotSupply.Needs needs = new BotSupply.Needs(potions, ammo(bot), gear, List.of(), List.of());
        for (BotSupply.Want w : BotSupply.plan(bot.getMeso(), needs).values().stream().flatMap(List::stream).toList()) {
            purchase(bot, w);
        }
        SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopLeave()), bot.getClient());
    }

    /** Restock of the ammo he holds that this shop sells. */
    private List<BotSupply.Want> ammo(Character bot) {
        List<BotSupply.Want> out = new ArrayList<>();
        int group = BotSupply.ammoGroup(bot);
        Set<Integer> ids = new LinkedHashSet<>();
        for (Item it : bot.getInventory(InventoryType.USE)) {
            if (group > 0 && it.getItemId() / 1000 == group) {
                ids.add(it.getItemId());
            }
        }
        for (int id : ids) {
            int index = indexOf(shop, id);
            if (index >= 0 && shop.getItems().get(index).getPrice() > 0) {
                out.add(BotSupply.ammo(shop.getId(), index, id, shop.getItems().get(index).getPrice(),
                        bot.getInventory(InventoryType.USE).countById(id), ItemInformationProvider.getInstance().getSlotMax(bot.getClient(), id)));
            }
        }
        return out;
    }

    private void purchase(Character bot, BotSupply.Want w) {
        if (ItemConstants.isRechargeable(w.itemId())) { // stars and bullets: the client's recharge button
            Item held = bot.getInventory(InventoryType.USE).findById(w.itemId());
            if (held != null) {
                SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopRecharge(held.getPosition())), bot.getClient());
                return;
            }
        }
        List<Short> sell = sellOrder(uses(bot));
        while (ItemConstants.getInventoryType(w.itemId()) == InventoryType.USE && !InventoryManipulator.checkSpace(bot.getClient(), w.itemId(), w.qty(), "") && !sell.isEmpty()) {
            short slot = sell.remove(0);
            Item it = bot.getInventory(InventoryType.USE).getItem(slot);
            SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopSell(slot, it.getItemId(), it.getQuantity())), bot.getClient());
        }
        long before = bot.getMeso();
        SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopBuy((short) w.index(), w.itemId(), (short) w.qty())), bot.getClient());
        BotEvents.emit(bot, BotEvents.Kind.BUY, w.itemId(), w.qty(), (int) (before - bot.getMeso()), 0);
        if (before == bot.getMeso()) {
            BotEvents.emit(bot, BotEvents.Kind.REJECT, 2, 1, 0, 0);
            BotEvents.emit(bot, BotEvents.Kind.WANT, w.itemId(), w.price(), (int) bot.getMeso(), 0);
        }
    }

    /** Wears the best of his EQUIP tab per slot, one move per step (left = moves still to do; -1 = count them now). */
    private void wear(Character bot, int left) {
        Map<Integer, BotGear.Piece> pick = BotGear.best(bot, mobs(bot), Map.of());
        int n = left < 0 ? pick.size() : left;
        if (n == 0 || pick.isEmpty()) {
            return;
        }
        Map.Entry<Integer, BotGear.Piece> e = pick.entrySet().iterator().next();
        MOVE.handlePacket(BotPackets.in(BotActs.equip(tick(), e.getValue().ref().getPosition(), e.getKey().shortValue(), false)), bot.getClient());
        BotEvents.emit(bot, BotEvents.Kind.EQUIP, e.getValue().ref().getItemId(), 0, e.getKey(), 0);
        if (n > 1) {
            acts.addFirst(() -> wear(bot, n - 1));
        }
    }

    private record Stock(Shop shop, int index, long price) {
    }

    /** Scrolls (and the white scroll) Tulcus and Inkwell sell, cheapest per id. */
    private static Map<Integer, Stock> scrollStock() {
        Map<Integer, Stock> out = new HashMap<>();
        for (int id : SCROLL_SHOPS) {
            Shop s = ShopFactory.getInstance().getShop(id);
            for (int i = 0; s != null && i < s.getItems().size(); i++) {
                ShopItem it = s.getItems().get(i);
                Stock old = out.get(it.getItemId());
                if ((it.getItemId() / 10000 == 204 || it.getItemId() == ItemId.WHITE_SCROLL) && it.getPrice() > 0 && (old == null || it.getPrice() < old.price())) {
                    out.put(it.getItemId(), new Stock(s, i, it.getPrice()));
                }
            }
        }
        return out;
    }

    private static boolean fetch(Character bot, Map<Integer, Stock> stock, int itemId) {
        Stock st = stock.get(itemId);
        if (bot.getInventory(InventoryType.USE).findById(itemId) == null && st != null) {
            bot.setShop(st.shop());
            SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopBuy((short) st.index(), itemId, (short) 1)), bot.getClient());
            SHOP_PACKETS.handlePacket(BotPackets.in(BotActs.shopLeave()), bot.getClient());
        }
        return bot.getInventory(InventoryType.USE).findById(itemId) != null;
    }

    /** One planned scroll per step, re-planned each time (a fail or a curse changes the rest); left = steps still to do, -1 = the plan's length. */
    private void scroll(Character bot, int left) {
        Map<Integer, Stock> stock = scrollStock();
        Map<Integer, Long> prices = new HashMap<>();
        stock.forEach((id, st) -> prices.put(id, st.price()));
        BotGear.Play play = BotGear.Play.valueOf(BotLife.type(bot.getId()).name());
        List<BotGear.Step> steps = BotGear.plan(bot, mobs(bot), play, prices, Set.of());
        int n = left < 0 ? steps.size() : left;
        if (n == 0 || steps.isEmpty()) {
            return;
        }
        BotGear.Step st = steps.get(0);
        if (st.white()) {
            fetch(bot, stock, ItemId.WHITE_SCROLL);
        }
        if (fetch(bot, stock, st.scroll())) {
            Item sc = bot.getInventory(InventoryType.USE).findById(st.scroll());
            Item target = bot.getInventory(InventoryType.EQUIPPED).getItem((short) st.slot());
            int level = target instanceof Equip te ? te.getLevel() : 0;
            int targetId = target == null ? 0 : target.getItemId();
            SCROLL.handlePacket(BotPackets.in(BotActs.scroll(tick(), sc.getPosition(), (short) st.slot(), st.white())), bot.getClient());
            Item after = bot.getInventory(InventoryType.EQUIPPED).getItem((short) st.slot());
            BotEvents.emit(bot, BotEvents.Kind.SCROLL, st.scroll(), targetId,
                    after == null ? 2 : after instanceof Equip ae && ae.getLevel() > level ? 1 : 0,
                    after instanceof Equip ae2 ? ae2.getUpgradeSlots() : 0);
            if (n > 1) {
                acts.addFirst(() -> scroll(bot, n - 1));
            }
        }
    }

    /** Slots the item can still fill: room in its stacks, empty slots, and use items that would be sold for room. */
    private static int capacity(Character bot, int itemId) {
        int slotMax = ItemInformationProvider.getInstance().getSlotMax(bot.getClient(), itemId);
        Inventory inv = bot.getInventory(InventoryType.USE);
        Set<Short> junk = new HashSet<>(sellOrder(uses(bot)));
        long room = 0;
        for (short s = 1; s <= inv.getSlotLimit(); s++) {
            Item it = inv.getItem(s);
            if (it == null || junk.contains(s)) {
                room += slotMax;
            } else if (it.getItemId() == itemId) {
                room += Math.max(0, slotMax - it.getQuantity());
            }
        }
        return (int) Math.min(room, Integer.MAX_VALUE);
    }
}
