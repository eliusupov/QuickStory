package server.bot;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.StatEffect;
import server.life.Monster;
import server.life.NPC;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;

/** Potion run: when HP or MP potions run low, walk to a monster-free platform, stand there a few seconds, then buy from the return town's potion shop data. */
final class BotShop {
    static final int LOW = 20;
    private static final int COOLDOWN_MS = 300_000;
    private static final int WALK_MS = 60_000;
    private static final int SHOP_MIN_MS = 3000;
    private static final int SHOP_MAX_MS = 5000;

    enum Kind {HP, MP, MIXED, SCROLL, OTHER}

    record Use(short slot, int qty, Kind kind) {
    }

    private Character runner;
    private int phase; // 0 idle, 1 walking to the spot, 2 shopping there
    private long nextAt;
    private long cooldownUntil;
    private long brokeUntil;
    private Point spot;
    private volatile boolean asked; // the owner asked: the next tick starts a run, cooldown or not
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

    private static boolean affordable(Character bot) {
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
        }
        if (phase == 0) {
            boolean ask = asked;
            asked = false;
            if (!ask && (now < cooldownUntil && !outOfMp(bot) || now < brokeUntil || !needed(uses(bot)))) {
                return null;
            }
            if (!affordable(bot)) { // nothing to buy yet: keep farming for mesos, look again in a second
                brokeUntil = now + 1000;
                return null;
            }
            cooldownUntil = now + COOLDOWN_MS;
            if (!start(bot, leader, now, potionShop(bot.getMap().getReturnMap()), safeSpot(bot), !ask)) {
                brokeUntil = now + 1000;
                return null;
            }
        } else if (phase == 1 && now >= nextAt) {
            phase = 0;
            return null;
        } else if (phase == 2 && now >= nextAt) {
            shopRun(bot);
            say(bot, leader, "Back with potions.");
            phase = 0;
            return null;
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

    private static Shop potionShop(MapleMap town) {
        for (MapObject o : town.getMapObjects()) {
            if (o.getType() == MapObjectType.NPC && o instanceof NPC npc) {
                Shop s = ShopFactory.getInstance().getShopForNPC(npc.getId());
                if (s != null && s.getItems().stream().anyMatch(i -> i.getPrice() > 0
                        && (kind(i.getItemId()) == Kind.HP || kind(i.getItemId()) == Kind.MP))) {
                    return s;
                }
            }
        }
        return null;
    }

    /** Item effect, or null for an item without effect data (getItemEffect throws on those). */
    static StatEffect effect(int itemId) {
        try {
            return ItemInformationProvider.getInstance().getItemEffect(itemId);
        } catch (RuntimeException e) {
            return null;
        }
    }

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
        for (short s = 1; s <= inv.getSlotLimit(); s++) {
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

    /** Share of the mesos for HP, 0..1: by potions drunk since the last run; even when he drank none. A kind the shop lacks gets nothing. */
    static double hpShare(int hpDrunk, int mpDrunk, boolean hasHp, boolean hasMp) {
        if (!hasMp) {
            return 1;
        }
        if (!hasHp) {
            return 0;
        }
        return hpDrunk + mpDrunk == 0 ? 0.5 : hpDrunk / (double) (hpDrunk + mpDrunk);
    }

    /** How many to buy: what the mesos pay for, up to what the free slots hold. */
    static int quantity(Option o, long mesos, int capacity) {
        return (int) Math.max(0, Math.min(Math.min(mesos / o.price(), capacity), Short.MAX_VALUE));
    }

    private static final Map<Integer, Optional<Shop>> SHOPS = new ConcurrentHashMap<>();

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

    private static Option best(Character bot, Shop shop, Kind kind) {
        int max = kind == Kind.HP ? bot.getCurrentMaxHp() : bot.getCurrentMaxMp();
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

    private void shopRun(Character bot) {
        Option hp = best(bot, Kind.HP);
        Option mp = best(bot, Kind.MP);
        long mesos = bot.getMeso();
        buy(bot, hp, (long) (mesos * hpShare(hpDrunk, mpDrunk, hp != null, mp != null)));
        buy(bot, mp, bot.getMeso()); // what HP left unspent goes to MP
        hpDrunk = 0;
        mpDrunk = 0;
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

    /** Buys the option with the mesos given, selling use items for room. */
    private void buy(Character bot, Option best, long mesos) {
        if (best == null) {
            return;
        }
        int qty = quantity(best, mesos, capacity(bot, best.itemId()));
        if (qty <= 0) {
            return;
        }
        List<Short> sell = sellOrder(uses(bot));
        while (!InventoryManipulator.checkSpace(bot.getClient(), best.itemId(), qty, "") && !sell.isEmpty()) {
            short slot = sell.remove(0);
            shop.sell(bot.getClient(), InventoryType.USE, slot, bot.getInventory(InventoryType.USE).getItem(slot).getQuantity());
        }
        shop.buy(bot.getClient(), (short) best.index(), best.itemId(), (short) qty);
    }
}
