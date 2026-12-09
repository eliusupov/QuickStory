package server.bot.shop;

import client.Character;
import client.Disease;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import server.bot.life.BotBuild;
import server.StatEffect;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the bot drinks against debuffs, which buff pills pay, which shop potion is best, and what he buys with his mesos in which order. */
public final class BotSupply {
    // behaviour, not game data
    /** Potions bought so he survives this many kills. */
    static final int POTION_KILLS = 200;
    /** Ammo is restocked when the held count is below this share (percent) of a full stack. */
    static final int AMMO_BELOW_PCT = 50;

    private BotSupply() {
    }

    /** A cure in a USE slot (or shop): its price and the diseases it removes. */
    public record Cure(short slot, int itemId, int price, Set<Disease> cures) {
    }

    /** A shop potion: flat restore and percent rate (both from Item.wz), in a given shop. */
    record Offer(int shop, int index, int itemId, int price, int flat, int rate) {
    }

    /** A purchase: shop id, slot in the shop, item, unit price (a full stack for stars / bullets), units wanted. */
    record Want(int shop, int index, int itemId, int price, int qty) {
    }

    /** Wants by tier, in the fixed priority order. */
    record Needs(List<Want> potions, List<Want> ammo, List<Want> gear, List<Want> scrolls, List<Want> books) {
        List<List<Want>> tiers() {
            return List.of(potions, ammo, gear, scrolls, books);
        }
    }

    record Sale(InventoryType type, short slot, short qty) {
    }

    private static Set<Disease> flags(int itemId) {
        StatEffect e = BotShopData.effect(itemId);
        if (e == null) {
            return Set.of();
        }
        List<Disease> l = e.getCureDebuffs();
        return l == null || l.isEmpty() ? Set.of() : EnumSet.copyOf(l);
    }

    /** The cures in his USE inventory, with the price a shop asks for them. */
    public static List<Cure> cures(Character chr) {
        List<Cure> out = new ArrayList<>();
        Inventory inv = chr.getInventory(InventoryType.USE);
        for (short s = 1; s <= inv.getSlotLimit(); s++) {
            Item it = inv.getItem(s);
            Set<Disease> f = it == null ? Set.of() : flags(it.getItemId());
            if (!f.isEmpty()) {
                out.add(new Cure(s, it.getItemId(), BotValue.shopPrice(it.getItemId()), f));
            }
        }
        return out;
    }

    /** The cheapest cure that removes all the given diseases; null when there are none or no item does. */
    public static Cure cure(Set<Disease> have, List<Cure> items) {
        Cure best = null;
        for (Cure c : items) {
            if (c.cures().containsAll(have) && (best == null || c.price() < best.price())) {
                best = c;
            }
        }
        return have.isEmpty() ? null : best;
    }

    /** The diseases he has now that a cure item can remove. */
    public static Set<Disease> curable(Character chr) {
        Set<Disease> out = EnumSet.noneOf(Disease.class);
        for (Disease d : new Disease[]{Disease.POISON, Disease.SEAL, Disease.CURSE, Disease.WEAKEN, Disease.DARKNESS}) {
            if (chr.hasDisease(d)) {
                out.add(d);
            }
        }
        return out;
    }

    /**
     * A buff pill pays when the mesos from the kills it adds during its duration beat its price.
     * dpsWith / dpsWithout: his expected damage per second from BotFight (hit chance inside, so accuracy pills show up there).
     */
    static boolean paysOff(int price, double dpsWith, double dpsWithout, int mobHp, long mesoPerKill, long durationMs) {
        if (price <= 0 || mobHp <= 0) {
            return false;
        }
        double extraKills = (dpsWith - dpsWithout) / mobHp * durationMs / 1000.0;
        return extraKills * mesoPerKill > price;
    }

    static int restore(Offer o, int max) {
        return (int) Math.min(Math.max(o.flat(), (long) o.rate() * max / 100), max);
    }

    /** The offer with the most restore per meso over all shops, at his pool (percent items win on a big pool); null when none. */
    static Offer bestRestore(List<Offer> offers, int max) {
        List<BotShopData.Option> options = new ArrayList<>();
        for (int i = 0; i < offers.size(); i++) {
            Offer o = offers.get(i);
            options.add(new BotShopData.Option(i, o.itemId(), o.price(), restore(o, max)));
        }
        BotShopData.Option b = BotShopData.best(options);
        return b == null ? null : offers.get(b.index());
    }

    /** Potions to buy for POTION_KILLS kills at this much HP (or MP) lost per kill. */
    static int potionQty(double lostPerKill, int restore) {
        return restore <= 0 ? 0 : (int) Math.ceil(POTION_KILLS * lostPerKill / restore);
    }

    /** Ammo wanted: a star / bullet is one stack at the stack price, arrows are bought per piece up to a full stack; nothing above the restock line. */
    static Want ammo(int shop, int index, int itemId, int price, int held, int slotMax) {
        if (held * 100 >= slotMax * AMMO_BELOW_PCT) {
            return new Want(shop, index, itemId, price, 0);
        }
        return new Want(shop, index, itemId, price, ItemConstants.isRechargeable(itemId) ? 1 : slotMax - held);
    }

    /** Spends mesos tier by tier (potions, ammo, gear, scrolls, books); a want that cannot be fully paid takes what is left and ends the plan. Per shop, in order. */
    static Map<Integer, List<Want>> plan(long mesos, Needs needs) {
        Map<Integer, List<Want>> out = new LinkedHashMap<>();
        for (List<Want> tier : needs.tiers()) {
            for (Want w : tier) {
                int qty = (int) Math.min(w.qty(), mesos / w.price());
                if (qty > 0) {
                    mesos -= (long) qty * w.price();
                    out.computeIfAbsent(w.shop(), k -> new ArrayList<>()).add(new Want(w.shop(), w.index(), w.itemId(), w.price(), qty));
                }
                if (qty < w.qty()) {
                    return out;
                }
            }
        }
        return out;
    }

    static int ammoGroup(Character chr) {
        Item w = chr.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        BotBuild.Branch b = BotBuild.branch(chr.getJob().getId(), w == null ? 0 : w.getItemId() / 10000);
        for (Map.Entry<Integer, BotBuild.Branch> e : BotBuild.LINES.entrySet()) {
            if (e.getValue() == b) {
                return BotBuild.GEAR.get(e.getKey()).ammo();
            }
        }
        return 0;
    }

    private static boolean restores(int itemId) {
        StatEffect e = BotShopData.effect(itemId);
        return e != null && (e.getHp() > 0 || e.getHpRate() > 0 || e.getMp() > 0 || e.getMpRate() > 0);
    }

    // behaviour, not game data: this many items to sell, or a full bag, and he goes to a shop
    static final int SELL_COUNT = 10;

    /** Enough to sell, or a bag with no free slot. */
    public static boolean sellDue(Character chr) {
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            if (chr.getInventory(t).getNumFreeSlot() == 0) {
                return true;
            }
        }
        return sellList(chr).size() >= SELL_COUNT;
    }

    // behaviour: a shop visit sells the least valuable items of a tab until this many slots are free, so loot never stops for a full bag
    static final int ROOM = 10;

    /** The item of this tab worth least that he may sell (not a kept one, not in `keep`), or null. */
    static Item least(Character chr, InventoryType t, Set<Short> keep) {
        int ammo = ammoGroup(chr);
        Item least = null;
        long lowest = 0;
        for (Item it : chr.getInventory(t)) {
            long v = BotValue.value(it, chr.getJob().getId()) * it.getQuantity();
            if (!keep.contains(it.getPosition()) && !kept(t, it, ammo) && (least == null || v < lowest)) {
                least = it;
                lowest = v;
            }
        }
        return least;
    }

    /** Potions and his ammo are never sold, not even to make room. */
    static boolean kept(InventoryType t, Item it, int ammo) {
        return t == InventoryType.USE && (restores(it.getItemId()) || ammo > 0 && it.getItemId() / 1000 == ammo);
    }

    /** Unequipped items BotValue says to sell; never potions or his ammo. No storage. */
    public static List<Sale> sellList(Character chr) {
        int ammo = ammoGroup(chr);
        List<Sale> out = new ArrayList<>();
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            Inventory inv = chr.getInventory(t);
            for (short s = 1; s <= inv.getSlotLimit(); s++) {
                Item it = inv.getItem(s);
                if (it == null || BotValue.fate(chr, it) != BotValue.Fate.SELL) {
                    continue;
                }
                if (!kept(t, it, ammo)) {
                    out.add(new Sale(t, s, it.getQuantity()));
                }
            }
        }
        return out;
    }
}
