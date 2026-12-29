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

    /** The next swap {from, to} that brings his best stars to the front, null when they are: the server throws from the first slot that fits (stack). */
    public static short[] bestFirst(int weaponId, int level, List<Stack> bag, IntFunction<Info> info) {
        List<Stack> own = bag.stream().filter(s -> ItemConstants.isThrowingStar(s.itemId()) && fits(weaponId, s.itemId(), level)).toList();
        for (int i = 0; i < own.size(); i++) {
            Stack best = own.get(i);
            for (Stack s : own.subList(i, own.size())) {
                best = info.apply(s.itemId()).pad() > info.apply(best.itemId()).pad() ? s : best;
            }
            if (best != own.get(i)) {
                return new short[]{best.slot(), own.get(i).slot()};
            }
        }
        return null;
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
    public record Info(int pad, int reqLevel, int slotMax, double unit) {
    }

    public static IntFunction<Info> info(Client c) {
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

    /** A gunslinger carries this many full stacks of bullets. */
    static final int STAR_SETS = 4;
    /** Owner: a claw user carries 4 to 16 full stacks (sets) of stars, 8 on average. */
    private static final int[] SETS = {4, 5, 6, 6, 7, 7, 8, 8, 8, 8, 8, 8, 9, 9, 11, 16};
    static final int SWEET = 8;
    /** Share of what he can spend that he holds as star stock. */
    static final double STOCK_SHARE = 0.4;

    /** A star he could carry, its price per full stack. */
    public record Cand(int itemId, int pad, long price) {
    }

    /** How many sets of stars this bot carries, fixed by his id. */
    public static int sets(int charId) {
        return SETS[Math.floorMod(charId * 0x9E3779B97F4A7C15L >>> 29, SETS.length)];
    }

    /** The star and the number of full stacks he aims to carry; he restocks when he holds fewer than low() sets. */
    public record Aim(int itemId, int sets, int slotMax) {
        public int low() {
            return Math.max(1, sets / 2);
        }
    }

    /**
     * The best star his stock budget pays `most` stacks of (strongest, then cheaper), else the best attack per meso he can pay one stack of;
     * sets = what the budget buys of it, between the restock floor and `most`. Null when he can pay none.
     */
    public static Aim aim(long budget, int restockAt, List<Cand> cands, IntFunction<Info> info, int most) {
        long stock = (long) (budget * STOCK_SHARE);
        Cand best = null;
        for (Cand c : cands) {
            if (c.price() > 0 && c.price() * most <= stock && (best == null || c.pad() > best.pad() || c.pad() == best.pad() && c.price() < best.price())) {
                best = c;
            }
        }
        for (Cand c : cands) {
            if (best == null || best.price() * most > stock) {
                if (c.price() > 0 && c.price() <= budget && (best == null || (double) c.pad() / c.price() > (double) best.pad() / best.price())) {
                    best = c;
                }
            }
        }
        if (best == null) {
            return null;
        }
        int slotMax = Math.max(1, info.apply(best.itemId()).slotMax());
        int floor = restockAt / slotMax + 1;
        return new Aim(best.itemId(), (int) Math.max(floor, Math.min(most, stock / best.price())), slotMax);
    }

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
        return plan(weaponId, level, mesos, restockAt, bag, rows, info, null);
    }

    /** `aim`: how many stacks of stars he carries (null: what the rows alone and `mesos` give). */
    static List<Step> plan(int weaponId, int level, long mesos, int restockAt, List<Stack> bag, List<Row> rows, IntFunction<Info> info, Aim aim) {
        List<Step> out = new ArrayList<>();
        long left = mesos;
        int have = count(weaponId, level, bag);
        double haveSets = 0;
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
                haveSets += 1;
            } else {
                haveSets += (double) s.qty() / i.slotMax();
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
        if (best != null && ItemConstants.isThrowingStar(best.itemId())) {
            Aim a = aim != null ? aim : aim(mesos, restockAt, rows.stream().filter(r -> r.price() > 0 && fits(weaponId, r.itemId(), level) && info.apply(r.itemId()).reqLevel() <= level)
                    .map(r -> new Cand(r.itemId(), info.apply(r.itemId()).pad(), r.price())).toList(), info, SWEET);
            int stacks = (int) Math.ceil((a == null ? 1 : a.sets()) - haveSets - 1e-9);
            for (; stacks > 0 && best.price() <= left; stacks--) {
                out.add(new Step(Act.BUY, (short) -1, best.index(), best.itemId(), bi.slotMax(), best.price()));
                left -= best.price();
            }
            return out;
        }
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
    public static void run(Character bot, Shop shop, int restockAt, long mesos, Aim aim) {
        List<Row> rows = new ArrayList<>();
        List<ShopItem> items = shop.getItems();
        for (int i = 0; i < items.size(); i++) {
            rows.add(new Row(i, items.get(i).getItemId(), items.get(i).getPrice()));
        }
        Client c = bot.getClient();
        for (Step s : plan(bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId(), bot.getLevel(), mesos, restockAt, bag(bot), rows, info(c), aim)) {
            if (s.act() == Act.RECHARGE) {
                shop.recharge(c, s.slot());
            } else {
                shop.buy(c, (short) s.index(), s.itemId(), (short) s.qty());
            }
        }
    }
}
