package server.bot.life;

import client.Character;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.BotEvents;
import server.CashShop;
import server.CashShop.CashItem;
import server.CashShop.CashItemFactory;
import server.ItemInformationProvider;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/** What a bot buys with the NX it picked up: a pet, then magnet, pouch, wing boots and a pet equip, then clothing; the store permit's price stays in his pocket. Instant cash shop purchase, no packets. */
final class BotLook {
    // behaviour, not game data: the spending order and which clothing slots a bot buys
    private static final int MAGNET = 1812000;
    private static final int POUCH = 1812001;
    private static final int PERMIT = 5140000;
    static final int TICKET = 5220000;
    // behaviour, not game data: evolving eggs (CashOperation/pet rules make them awkward as a first pet)
    private static final Set<Integer> NOT_FIRST_PET = Set.of(5000028, 5000047);
    // behaviour, not game data: equip type (itemId / 10000) of the slots a bot dresses: hat, top, overall, bottom, shoes, glove, cape, eye, face, earring
    private static final int[] SLOTS = {100, 104, 105, 106, 107, 108, 110, 102, 101, 103};
    private static final int TOP = 104, OVERALL = 105, BOTTOM = 106;

    /** A catalog line: Commodity SN, item, NX price, Commodity Gender (0 male, 1 female, 2 either). */
    record Offer(int sn, int itemId, int price, int gender) {
    }

    private static volatile List<Offer> catalog;

    private BotLook() {
    }

    /** The SN to buy next, or -1 (nothing left to want, or saving up for it). owned = every item id the bot holds, equipped included. */
    static int nextBuy(int nx, Set<Integer> owned, int level, int gender, long seed) {
        return nextBuy(catalog(), id -> ItemInformationProvider.getInstance().getEquipLevelReq(id), BotLook::wearsOn, nx, owned, level, gender, seed, false);
    }

    /** A pet (any, drawn by seed, only once the magnet, pouch and wing boots fit behind it), magnet, pouch, wing boots, one pet equip it can wear, then the permit and clothing when `looks`. The permit's price is kept back from the pet purchases. */
    static int nextBuy(Collection<Offer> offers, IntUnaryOperator reqLevel, BiPredicate<Integer, Integer> wears, int nx, Set<Integer> owned, int level, int gender, long seed, boolean looks) {
        Offer permit = !owned.contains(PERMIT) && levelOk(PERMIT, level) ? cheapest(offers, x -> x.itemId() == PERMIT) : null;
        int spare = nx - (permit == null ? 0 : permit.price());
        Integer petId = owned.stream().filter(ItemConstants::isPet).findFirst().orElse(null);
        if (petId == null) {
            int gear = 0;
            for (int id : new int[]{MAGNET, POUCH, BotPet.WING_BOOTS}) {
                Offer o = owned.contains(id) ? null : cheapest(offers, x -> x.itemId() == id);
                gear += o == null ? 0 : o.price();
            }
            int room = spare - gear;
            List<Offer> pets = offers.stream().filter(o -> ItemConstants.isPet(o.itemId()) && !NOT_FIRST_PET.contains(o.itemId()) && fits(o, gender) && o.price() <= room)
                    .sorted(Comparator.comparingInt(Offer::sn)).toList();
            return pets.isEmpty() ? -1 : pets.get(new Random(seed * 0x9E3779B97F4A7C15L).nextInt(pets.size())).sn();
        }
        for (int id : new int[]{MAGNET, POUCH, BotPet.WING_BOOTS}) {
            if (!owned.contains(id)) {
                Offer o = cheapest(offers, x -> x.itemId() == id);
                if (o != null) {
                    return pay(o, spare);
                }
            }
        }
        if (owned.stream().noneMatch(id -> id / 1000 == 1802)) {
            List<Offer> equips = offers.stream().filter(o -> o.itemId() / 1000 == 1802 && o.price() <= spare && wears.test(o.itemId(), petId))
                    .sorted(Comparator.comparingInt(Offer::sn)).toList();
            if (!equips.isEmpty()) {
                return equips.get(new Random(seed * 0x9E3779B97F4A7C15L + 1).nextInt(equips.size())).sn();
            }
        }
        if (!looks) {
            return -1;
        }
        if (permit != null) {
            return pay(permit, nx);
        }
        for (int slot : slotOrder(seed)) {
            if (heldSlot(owned, slot) || (slot == OVERALL ? heldSlot(owned, TOP) || heldSlot(owned, BOTTOM) : (slot == TOP || slot == BOTTOM) && heldSlot(owned, OVERALL))) {
                continue;
            }
            List<Offer> fit = new ArrayList<>();
            for (Offer o : offers) {
                if (o.itemId() / 10000 == slot && o.price() > 0 && fits(o, gender) && reqLevel.applyAsInt(o.itemId()) <= level) {
                    fit.add(o);
                }
            }
            if (!fit.isEmpty()) {
                fit.sort(Comparator.comparingInt(Offer::itemId).thenComparingInt(Offer::price).thenComparingInt(Offer::sn));
                return pay(fit.get(new Random(seed * 31 + slot).nextInt(fit.size())), nx);
            }
        }
        return -1;
    }

    /** The Gachapon ticket's sn when he can pay it with his NX, or -1. */
    static int ticket(int nx) {
        Offer o = cheapest(catalog(), x -> x.itemId() == TICKET);
        return o == null ? -1 : pay(o, nx);
    }

    /** The cheapest on-sale line of that item he can pay with his NX (a salon coupon, say), or -1. */
    static int snFor(int itemId, int nx) {
        Offer o = cheapest(catalog(), x -> x.itemId() == itemId);
        return o == null ? -1 : pay(o, nx);
    }

    /** The cheapest cash pet food (524xxxx) his pet eats that he can pay with his NX, or -1. */
    static int food(int nx, IntPredicate eats) {
        Offer o = cheapest(catalog(), x -> x.itemId() / 10000 == 524 && eats.test(x.itemId()));
        return o == null ? -1 : pay(o, nx);
    }

    private static final java.util.Map<Integer, Set<Integer>> PET_EQUIP = new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether the pet equip is made for that pet: Character.wz PetEquip names the pets it fits. */
    static boolean wearsOn(int equipId, int petId) {
        return PET_EQUIP.computeIfAbsent(equipId, id -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("PetEquip/0" + id + ".img");
            Set<Integer> pets = new java.util.HashSet<>();
            if (d != null) {
                for (Data c : d.getChildren()) {
                    if (c.getName().matches("\\d+")) {
                        pets.add(Integer.parseInt(c.getName()));
                    }
                }
            }
            return pets;
        }).contains(petId);
    }

    /** The cheapest player-shop permit on sale he can pay with his NX, or -1. */
    static int permit(int nx, int level) {
        Offer o = cheapest(catalog(), x -> ItemConstants.isPlayerShop(x.itemId()) && levelOk(x.itemId(), level));
        return o == null ? -1 : pay(o, nx);
    }

    /** The handler's own buy sequence without packets; the new item goes straight into the bot's inventory (as taking it out of the cash inventory does). Null when refused. */
    static Item buy(Character chr, int sn) {
        CashItem ci = CashItemFactory.getItem(sn);
        CashShop cs = chr.getCashShop();
        if (ci == null || !ci.isOnSale() || ci.getPrice() <= 0 || ci.getPrice() > cs.getCash(CashShop.NX_CREDIT)
                || !levelOk(ci.getItemId(), chr.getLevel()) || !chr.canHold(ci.getItemId())) {
            return null;
        }
        Item item = ci.toItem();
        cs.gainCash(CashShop.NX_CREDIT, ci, chr.getWorld());
        if (chr.getInventory(item.getInventoryType()).addItem(item) == -1) {
            cs.gainCash(CashShop.NX_CREDIT, ci.getPrice());
            return null;
        }
        BotEvents.emit(chr, BotEvents.Kind.CASH_BUY, ci.getItemId(), ci.getPrice(), 0, 0);
        return item;
    }

    // the handler's level gates (cash store 16, MapleLife 30)
    private static boolean levelOk(int itemId, int level) {
        return !(ItemConstants.isCashStore(itemId) && level < 16) && !(ItemConstants.isMapleLife(itemId) && level < 30);
    }

    private static int pay(Offer o, int nx) {
        return o.price() <= nx ? o.sn() : -1;
    }

    private static boolean fits(Offer o, int gender) {
        return o.price() > 0 && (o.gender() == 2 || o.gender() == gender);
    }

    private static boolean heldSlot(Set<Integer> owned, int slot) {
        return owned.stream().anyMatch(id -> id / 10000 == slot);
    }

    private static Offer cheapest(Collection<Offer> offers, java.util.function.Predicate<Offer> p) {
        return offers.stream().filter(p).filter(o -> o.price() > 0).min(Comparator.comparingInt(Offer::price).thenComparingInt(Offer::sn)).orElse(null);
    }

    /** Slot order drawn from the style seed: same seed, same order. */
    static List<Integer> slotOrder(long seed) {
        List<Integer> l = new ArrayList<>();
        for (int s : SLOTS) {
            l.add(s);
        }
        java.util.Collections.shuffle(l, new Random(seed));
        return l;
    }

    // on-sale lines of the items a bot may want, read once from Commodity.img (CashItem keeps no gender)
    private static List<Offer> catalog() {
        List<Offer> c = catalog;
        if (c == null) {
            c = new ArrayList<>();
            for (Data d : DataProviderFactory.getDataProvider(WZFiles.ETC).getData("Commodity.img").getChildren()) {
                int sn = DataTool.getIntConvert("SN", d);
                CashItem ci = CashItemFactory.getItem(sn);
                if (ci != null && ci.isOnSale() && ci.getPrice() > 0 && wanted(ci.getItemId())) {
                    c.add(new Offer(sn, ci.getItemId(), ci.getPrice(), DataTool.getIntConvert("Gender", d, 2)));
                }
            }
            catalog = c;
        }
        return c;
    }

    private static boolean wanted(int id) {
        if (ItemConstants.isPet(id) || id == MAGNET || id == POUCH || id == BotPet.WING_BOOTS || id == PERMIT || id == TICKET || id / 1000 == 1802 || id / 10000 == 524 || id / 10000 == 515) {
            return true;
        }
        for (int s : SLOTS) {
            if (id / 10000 == s) {
                return true;
            }
        }
        return false;
    }
}
