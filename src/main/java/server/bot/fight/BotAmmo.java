package server.bot.fight;

import client.BuffStat;
import client.Character;
import client.Client;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.id.ItemId;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopItem;
import server.StatEffect;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;

/** Projectile rules of RangedAttackHandler (which stack the server uses, can he shoot) and the ammo side of a shop run. */
public final class BotAmmo {
    /** A USE slot holding something. */
    record Stack(short slot, int itemId, int qty) {
    }

    /** Skills RangedAttackHandler lets through with no projectile in the bag. */
    static final Set<Integer> NO_PROJECTILE = Set.of(11101004, 15111007, 14101006, 4111004, 13101005, 21100004, 21110004, 21120006);
    private static final Set<Integer> NO_CONSUME = Set.of(11101004, 15111007, 14101006);

    private BotAmmo() {
    }

    public static List<Stack> bag(Character c) {
        Inventory inv = c.getInventory(InventoryType.USE);
        List<Stack> out = new ArrayList<>();
        Item[] slots = inv.bySlot();
        for (int i = 1; i < slots.length; i++) {
            Item it = slots[i];
            if (it != null) {
                out.add(new Stack(it.getPosition(), it.getItemId(), it.getQuantity()));
            }
        }
        return out;
    }

    /** The handler's per-item rule (quantity aside): arrow kind for the bow, star for the claw (level gates), bullet for the gun (level gate, capsules 70). */
    public static boolean fits(int weaponId, int itemId, int level) {
        int wt = BotFight.weaponType(weaponId);
        boolean mitten = weaponId == ItemId.MAGICAL_MITTEN;
        boolean bow = ItemConstants.isArrowForBow(itemId);
        boolean cbow = ItemConstants.isArrowForCrossBow(itemId);
        if (wt == 47 && ItemConstants.isThrowingStar(itemId) && !mitten) {
            return !((itemId == ItemId.HWABI_THROWING_STARS || itemId == ItemId.BALANCED_FURY) && level < 70) && !(itemId == ItemId.CRYSTAL_ILBI_THROWING_STARS && level < 50);
        }
        if (wt == 49 && ItemConstants.isBullet(itemId)) {
            return itemId == ItemId.BLAZE_CAPSULE || itemId == ItemId.GLAZE_CAPSULE ? level >= 70 : level > itemId % 10 * 20 + 9;
        }
        return wt == 45 && bow || wt == 46 && cbow || mitten && (bow || cbow);
    }

    /** Projectiles one attack needs: the skill's bulletCount (1 for a basic shot), doubled by Shadow Partner. */
    static int bullets(StatEffect fx, boolean shadowPartner) {
        return (fx == null ? 1 : fx.getBulletCount()) * (shadowPartner ? 2 : 1);
    }

    /** Projectiles the server takes off the stack: the skill's bulletConsume when it has one, else the bullets. */
    static int consume(StatEffect fx, boolean shadowPartner) {
        return fx != null && fx.getBulletConsume() != 0 ? fx.getBulletConsume() * (shadowPartner ? 2 : 1) : bullets(fx, shadowPartner);
    }

    /** The first USE slot the server will take the projectile from: it fits and holds at least `need`. Null: the server drops the packet. */
    static Stack stack(int weaponId, int level, List<Stack> bag, int need) {
        for (Stack s : bag) {
            if (s.qty() >= need && fits(weaponId, s.itemId(), level)) {
                return s;
            }
        }
        return null;
    }

    /** True when the server accepts the attack with no projectile: Soul Arrow, or one of the skills it exempts. */
    static boolean free(Character c, int skill) {
        return c.getBuffedValue(BuffStat.SOULARROW) != null || NO_PROJECTILE.contains(skill);
    }

    /** True when the server takes nothing off the stack. */
    static boolean keeps(Character c, int skill) {
        return c.getBuffedValue(BuffStat.SOULARROW) != null || c.getBuffedValue(BuffStat.SHADOW_CLAW) != null || NO_CONSUME.contains(skill);
    }

    /** He can shoot: the server finds a stack for it (enough for the consumption too) or lets it through without. */
    static boolean canShoot(Character c, int weaponId, List<Stack> bag, int skill, StatEffect fx) {
        boolean sp = c.getBuffedValue(BuffStat.SHADOWPARTNER) != null;
        Stack s = stack(weaponId, c.getLevel(), bag, Math.max(bullets(fx, sp), consume(fx, sp)));
        return s != null || free(c, skill);
    }

    /** Projectiles of his weapon's kind he carries (quantity of every stack the server could pick). */
    public static int count(int weaponId, int level, List<Stack> bag) {
        return bag.stream().filter(s -> fits(weaponId, s.itemId(), level)).mapToInt(Stack::qty).sum();
    }

    /** The stack Character.getTotalWatk already counts: the first of his weapon's kind holding anything (no level gate). */
    static Stack counted(int weaponId, List<Stack> bag) {
        return bag.stream().filter(s -> s.qty() > 0 && fits(weaponId, s.itemId(), Integer.MAX_VALUE)).findFirst().orElse(null);
    }

    /** Attack of a projectile (Item.wz incPAD), 0 for none. */
    static int pad(Stack s) {
        return s == null ? 0 : ItemInformationProvider.getInstance().getWatkForProjectile(s.itemId());
    }

    /** Shots left with one projectile per shot (doubled under Shadow Partner). */
    static int shots(int count, int perShot) {
        return perShot <= 0 ? Integer.MAX_VALUE : count / perShot;
    }

    /** Restock run starts: restock_at_ammo left or fewer (0 = only when out). */
    public static boolean low(int count, int restockAt) {
        return count <= restockAt;
    }

    /** Item.wz info of a projectile: attack (incPAD), required level, stack size, recharge price per piece. */
    record Info(int pad, int reqLevel, int slotMax, double unit) {
    }

    static IntFunction<Info> info(Client c) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        return id -> {
            var stats = ii.getEquipStats(id);
            return new Info(ii.getWatkForProjectile(id), stats == null ? 0 : stats.getOrDefault("reqLevel", 0), ii.getSlotMax(c, id), ii.getUnitPrice(id));
        };
    }

    /** A shop row: its index in the shop's list (what Shop.buy takes as the slot), item, price (per piece; a rechargeable item sells as one full stack). */
    record Row(int index, int itemId, int price) {
    }

    enum Act {RECHARGE, BUY}

    record Step(Act act, short slot, int index, int itemId, int qty, long cost) {
    }

    /** A thief or gunslinger carries this many full stacks of stars / bullets. */
    static final int STAR_SETS = 4;

    /** How much to hold after a run: whole stacks, enough that `restockAt` is not already hit. */
    static int carry(int restockAt, int slotMax) {
        return (restockAt / Math.max(1, slotMax) + 1) * Math.max(1, slotMax);
    }

    /**
     * One shop run: first recharge every rechargeable stack of his weapon's kind that is not full (strongest first; the shop's own Shop.recharge price),
     * then, when he still holds under `carry`, buy the best row: highest attack per meso among rows that fit his weapon and level (Item.wz reqLevel too),
     * ties to the stronger, then cheaper. Arrows by the piece, stars and bullets as full stacks.
     */
    static List<Step> plan(int weaponId, int level, long mesos, int restockAt, List<Stack> bag, List<Row> rows, IntFunction<Info> info) {
        List<Step> out = new ArrayList<>();
        long left = mesos;
        int have = count(weaponId, level, bag);
        List<Stack> own = new ArrayList<>(bag.stream().filter(s -> fits(weaponId, s.itemId(), level) && ItemConstants.isRechargeable(s.itemId())).toList());
        own.sort(Comparator.comparingInt((Stack s) -> info.apply(s.itemId()).pad()).reversed());
        for (Stack s : own) {
            Info i = info.apply(s.itemId());
            int missing = i.slotMax() - s.qty();
            long cost = (long) Math.ceil(i.unit() * missing);
            if (missing > 0 && cost <= left) {
                out.add(new Step(Act.RECHARGE, s.slot(), -1, s.itemId(), missing, cost));
                left -= cost;
                have += missing;
            }
        }
        Row best = null;
        for (Row r : rows) {
            Info i = info.apply(r.itemId());
            if (r.price() > 0 && r.price() <= left && fits(weaponId, r.itemId(), level) && i.reqLevel() <= level && (best == null || better(r, info.apply(r.itemId()), best, info.apply(best.itemId())))) {
                best = r;
            }
        }
        Info bi = best == null ? null : info.apply(best.itemId());
        int target = best == null ? 0 : ItemConstants.isRechargeable(best.itemId()) ? Math.max(carry(restockAt, bi.slotMax()), STAR_SETS * bi.slotMax()) : carry(restockAt, bi.slotMax());
        if (best == null || !own.isEmpty() && have >= target) {
            return out;
        }
        int want = target - have;
        if (ItemConstants.isRechargeable(best.itemId())) {
            for (int stacks = (want + bi.slotMax() - 1) / bi.slotMax(); stacks > 0 && best.price() <= left; stacks--) {
                out.add(new Step(Act.BUY, (short) -1, best.index(), best.itemId(), bi.slotMax(), best.price()));
                left -= best.price();
            }
        } else {
            int qty = (int) Math.min(Math.min(want, left / best.price()), Short.MAX_VALUE);
            if (qty > 0) {
                out.add(new Step(Act.BUY, (short) -1, best.index(), best.itemId(), qty, (long) qty * best.price()));
            }
        }
        return out;
    }

    private static double perMeso(Row r, Info i) {
        return ItemConstants.isRechargeable(r.itemId()) ? (double) i.pad() * i.slotMax() / r.price() : (double) i.pad() / r.price();
    }

    private static boolean better(Row a, Info ai, Row b, Info bi) {
        int c = Double.compare(perMeso(a, ai), perMeso(b, bi));
        c = c != 0 ? c : Integer.compare(ai.pad(), bi.pad());
        return c != 0 ? c > 0 : a.price() < b.price();
    }

    /** Runs the plan against an open shop through the shop's own recharge / buy. */
    public static void run(Character bot, Shop shop, int restockAt, long mesos) {
        List<Row> rows = new ArrayList<>();
        List<ShopItem> items = shop.getItems();
        for (int i = 0; i < items.size(); i++) {
            rows.add(new Row(i, items.get(i).getItemId(), items.get(i).getPrice()));
        }
        Client c = bot.getClient();
        for (Step s : plan(bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId(), bot.getLevel(), mesos, restockAt, bag(bot), rows, info(c))) {
            if (s.act() == Act.RECHARGE) {
                shop.recharge(c, s.slot());
            } else {
                shop.buy(c, (short) s.index(), s.itemId(), (short) s.qty());
            }
        }
    }
}
