package server.bot.life;

import client.Character;
import client.inventory.Item;
import constants.id.ItemId;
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
import server.bot.life.BotStyle.Spender;
import server.bot.life.BotStyle.Theme;
import server.bot.shop.BotMerchant;
import server.bot.shop.BotTrade;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What a bot buys with the NX it picked up: pet gear, the store permit and a themed look, in the order of his taste. Instant cash shop purchase, no packets. */
public final class BotLook {
    // behaviour, not game data: the spending order and which clothing slots a bot buys
    private static final int MAGNET = 1812000;
    private static final int POUCH = 1812001;
    private static final int PERMIT = 5140000;
    static final int TICKET = 5220000;
    // behaviour, not game data: evolving eggs (CashOperation/pet rules make them awkward as a first pet)
    private static final Set<Integer> NOT_FIRST_PET = Set.of(5000028, 5000047);
    // behaviour, not game data: equip type (itemId / 10000) of the slots a bot dresses: hat, top, overall, bottom, shoes, glove, cape, eye, face, earring, weapon cover, ring
    private static final int TOP = 104, OVERALL = 105, BOTTOM = 106;
    private static final List<Integer> CORE = List.of(100, OVERALL, 107);
    private static final List<Integer> REST = List.of(110, 102);
    private static final List<Integer> REST_ALL = List.of(110, 102, 101, 103, 108, 170, 111);
    private static final int DONE = -2;

    /** A catalog line: Commodity SN, item, NX price, Commodity Gender (0 male, 1 female, 2 either). */
    record Offer(int sn, int itemId, int price, int gender) {
    }

    private static volatile List<Offer> catalog;

    private BotLook() {
    }

    /** What a bot cares about: what he buys first, his look (null: none), how much of it he wants (BotStyle.zeal) and how he builds it (BotStyle.kind). */
    record Taste(Spender spender, Theme theme, int zeal, BotStyle.Kind kind) {
        Taste(Spender spender, Theme theme, int zeal) {
            this(spender, theme, zeal, BotStyle.Kind.THEME);
        }

        static Taste of(long seed) {
            return new Taste(BotStyle.spender(seed, BotTrade.trader(seed) == BotTrade.Trader.GREEDY), BotStyle.theme(seed), BotStyle.zeal(seed), BotStyle.kind(seed));
        }

        /** The same taste with the permit first: a want that outranks his spender type while he lacks one. */
        Taste saving() {
            return new Taste(Spender.TRADER, theme, zeal, kind);
        }
    }

    /** Item names for reading the shop as outfits (BotWardrobe); tests swap it. */
    static IntFunction<String> names = id -> ItemInformationProvider.getInstance().getName(id);

    /** The SN to buy next, or -1 (nothing left to want, or saving up for it). owned = every item id the bot holds, equipped included. */
    static int nextBuy(int nx, Set<Integer> owned, int level, int gender, long seed) {
        return nextBuy(nx, owned, level, gender, seed, false);
    }

    /** `permitWanted`: the permit comes before everything else (see wantsPermit). */
    static int nextBuy(int nx, Set<Integer> owned, int level, int gender, long seed, boolean permitWanted) {
        Taste taste = Taste.of(seed);
        return nextBuy(catalog(), id -> ItemInformationProvider.getInstance().getEquipLevelReq(id), BotLook::wearsOn, nx, owned, level, gender, seed, permitWanted ? taste.saving() : taste);
    }

    /** He trades (a merchant, a greedy trader, or holds goods worth a shop), is old enough for the cash store and has no permit: he saves for it and buys it first. */
    static boolean wantsPermit(Character c) {
        return levelOk(PERMIT, c.getLevel()) && BotStall.permit(c) == null
                && (BotMerchant.is(c.getId()) || Taste.of(c.getId()).spender() == Spender.TRADER || BotStall.goods(c, BotTrade.REAL));
    }

    /** The NX he may spend on what he only likes (a Gachapon ticket, a salon coupon): his NX less the permit he is saving for. */
    static int spare(Character c) {
        return left(c.getCashShop().getCash(CashShop.NX_CREDIT), wantsPermit(c), catalog());
    }

    static int left(int nx, boolean saving, Collection<Offer> offers) {
        Offer permit = saving ? cheapest(offers, x -> x.itemId() == PERMIT) : null;
        return permit == null ? nx : nx - permit.price();
    }

    /** His pet chain, the store permit and his themed look in the order of his spender type (the look's core pieces first for FASHION). The permit's price is kept back from the pet purchases of a PET bot. */
    static int nextBuy(Collection<Offer> offers, IntUnaryOperator reqLevel, BiPredicate<Integer, Integer> wears, int nx, Set<Integer> owned, int level, int gender, long seed, Taste taste) {
        boolean lacks = owned.stream().noneMatch(ItemConstants::isPlayerShop);
        Offer plain = lacks ? cheapest(offers, x -> ItemConstants.isPlayerShop(x.itemId()) && levelOk(x.itemId(), level)) : null;
        int spare = nx - (taste.spender() == Spender.PET && plain != null ? plain.price() : 0);
        IntSupplier pet = () -> petChain(offers, wears, spare, owned, gender, seed);
        IntSupplier store = () -> plain == null ? DONE : pay(choosePermit(offers, nx, level, taste, seed), nx);
        Set<Integer> held = new HashSet<>(owned);
        held.retainAll(offers.stream().map(Offer::itemId).collect(Collectors.toSet()));
        IntSupplier core = () -> piece(offers, held, reqLevel, level, gender, seed, taste, true, nx);
        IntSupplier rest = () -> piece(offers, held, reqLevel, level, gender, seed, taste, false, nx);
        List<IntSupplier> steps = switch (taste.spender()) {
            case PET -> List.of(pet, store, core, rest);
            case TRADER -> List.of(store, pet, core, rest);
            case FASHION -> List.of(core, pet, store, rest);
        };
        for (IntSupplier step : steps) {
            int sn = step.getAsInt();
            if (sn != DONE) {
                return sn;
            }
        }
        return -1;
    }

    /** A pet (any, drawn by seed, only once the magnet, pouch and wing boots fit behind it), magnet, pouch, wing boots, one pet equip it can wear. -1: saving up; DONE: nothing more. */
    private static int petChain(Collection<Offer> offers, BiPredicate<Integer, Integer> wears, int spare, Set<Integer> owned, int gender, long seed) {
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
        return DONE;
    }

    /** The next themed piece he lacks (core: hat, outfit, shoes; else the other slots of his zeal): its sn, -1 while he can't pay it, DONE when he has them all. */
    private static int piece(Collection<Offer> offers, Set<Integer> held, IntUnaryOperator reqLevel, int level, int gender, long seed, Taste taste, boolean core, int nx) {
        if (taste.theme() == null || taste.zeal() == 0) {
            return DONE;
        }
        BotWardrobe.Look look = taste.kind() == BotStyle.Kind.THEME ? null : BotWardrobe.of(offers, names).look(taste.kind(), seed, gender);
        List<Set<Integer>> tiers = look == null ? List.of(BotWardrobe.themed(taste.theme())) : look.tiers();
        Set<Integer> seeThrough = look != null && look.seeThroughHat() ? BotWardrobe.of(offers, names).seeThroughHats : Set.of();
        IntFunction<Offer> pick = slot -> {
            for (Set<Integer> pool : slot == 100 && !seeThrough.isEmpty() ? List.of(seeThrough) : tiers) {
                List<Offer> fit = offers.stream().filter(o -> o.itemId() / 10000 == slot && pool.contains(o.itemId()) && fits(o, gender)
                        && BotStyle.suits(o.itemId(), gender) && reqLevel.applyAsInt(o.itemId()) <= level).toList();
                List<Integer> ids = fit.stream().map(Offer::itemId).distinct().sorted().toList();
                if (!ids.isEmpty()) {
                    int id = ids.get(new Random(seed * 31 + slot).nextInt(ids.size()));
                    return cheapest(fit, o -> o.itemId() == id);
                }
            }
            return null;
        };
        IntPredicate has = slot -> held.stream().anyMatch(id -> id / 10000 == slot);
        List<Integer> slots = core ? CORE : taste.zeal() >= 2 ? REST_ALL : REST;
        for (int slot : slots) {
            Offer one = slot == OVERALL || has.test(slot) ? null : pick.apply(slot);
            List<Offer> missing = slot == OVERALL ? outfit(pick, has, seed, o -> rank(tiers, o)) : one == null ? List.of() : List.of(one);
            if (!missing.isEmpty()) {
                return pay(missing.get(0), nx);
            }
        }
        return DONE;
    }

    /** Which of his look's pools the piece came from: lower is nearer his look. */
    private static int rank(List<Set<Integer>> tiers, Offer o) {
        for (int i = 0; i < tiers.size(); i++) {
            if (tiers.get(i).contains(o.itemId())) {
                return i;
            }
        }
        return tiers.size();
    }

    /** What he still needs for his outfit: the overall, or top and bottom (the one nearer his look, else his own seeded choice; the other when his look has none for him). */
    private static List<Offer> outfit(IntFunction<Offer> pick, IntPredicate has, long seed, java.util.function.ToIntFunction<Offer> rank) {
        if (has.test(OVERALL)) {
            return List.of();
        }
        Offer top = has.test(TOP) ? null : pick.apply(TOP), bottom = has.test(BOTTOM) ? null : pick.apply(BOTTOM), overall = pick.apply(OVERALL);
        List<Offer> pair = Stream.of(top, bottom).filter(Objects::nonNull).toList();
        if (has.test(TOP) || has.test(BOTTOM)) {
            return pair;
        }
        boolean full = top != null && bottom != null;
        if (overall != null && full && rank.applyAsInt(overall) != Math.max(rank.applyAsInt(top), rank.applyAsInt(bottom))) {
            return rank.applyAsInt(overall) < Math.max(rank.applyAsInt(top), rank.applyAsInt(bottom)) ? List.of(overall) : pair;
        }
        return overall != null && (!full || new Random(seed * 31 + OVERALL + 1000).nextBoolean()) ? List.of(overall) : full ? pair : List.of();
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

    /** He has a Wheel of Fortune, which revives him where he died; without one he buys it with his NX. */
    public static boolean wheel(Character c) {
        return c.haveItemWithId(ItemId.WHEEL_OF_FORTUNE, false) || c.getCashShop() != null && buy(c, snFor(ItemId.WHEEL_OF_FORTUNE, c.getCashShop().getCash(CashShop.NX_CREDIT))) != null;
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

    /** The personal-store permit he buys with his NX (the plain one, or a decorated one by his taste and purse), or -1. */
    static int permit(int nx, int level, long seed) {
        Offer o = choosePermit(catalog(), nx, level, Taste.of(seed), seed);
        return o == null ? -1 : pay(o, nx);
    }

    /** Every on-sale personal-store permit he may use is a candidate (never a hired merchant's). He takes the plain, cheapest one; a showy one (a look that matters to him: FASHION with zeal, or zeal 2) takes the dearest he can pay, and one with NX to spare (twice its price) takes it on a seeded half of the draws. Nothing affordable: the cheapest, which he saves for. */
    static Offer choosePermit(Collection<Offer> offers, int nx, int level, Taste taste, long seed) {
        List<Offer> all = offers.stream().filter(x -> ItemConstants.isPlayerShop(x.itemId()) && x.price() > 0 && levelOk(x.itemId(), level))
                .sorted(Comparator.comparingInt(Offer::price).thenComparingInt(Offer::sn)).toList();
        List<Offer> can = all.stream().filter(x -> x.price() <= nx).toList();
        if (can.isEmpty()) {
            return all.isEmpty() ? null : all.get(0);
        }
        Offer dear = can.get(can.size() - 1);
        boolean showy = taste.zeal() == 2 || taste.zeal() == 1 && taste.spender() == Spender.FASHION;
        boolean rich = nx >= 2L * dear.price() && new Random(seed * 0x9E3779B97F4A7C15L + 5).nextBoolean();
        return showy || rich ? dear : can.get(0);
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

    private static Offer cheapest(Collection<Offer> offers, java.util.function.Predicate<Offer> p) {
        return offers.stream().filter(p).filter(o -> o.price() > 0).min(Comparator.comparingInt(Offer::price).thenComparingInt(Offer::sn)).orElse(null);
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
        if (ItemConstants.isPet(id) || id == ItemId.WHEEL_OF_FORTUNE || id == MAGNET || id == POUCH || id == BotPet.WING_BOOTS || ItemConstants.isPlayerShop(id) || id == TICKET || BotCashUse.sells(id) || id / 1000 == 1802 || id / 10000 == 524 || id / 10000 == 515 || BotMegaphone.sells(id)) {
            return true;
        }
        return CORE.contains(id / 10000) || REST_ALL.contains(id / 10000) || id / 10000 == TOP || id / 10000 == BOTTOM;
    }
}
