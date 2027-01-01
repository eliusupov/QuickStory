package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import config.YamlConfig;
import constants.id.ItemId;
import constants.inventory.ItemConstants;
import net.server.channel.handlers.ScrollHandler;
import provider.wz.WZFiles;
import server.bot.life.BotBuild;
import server.ItemInformationProvider;
import server.life.LifeFactory;
import server.life.MonsterInformationProvider;
import server.maps.MapleMap;
import tools.DatabaseConnection;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** What an item is worth to a bot, from the server's own data (shop prices, drop_data rarity x drop multipliers x rates, NPC sell price). */
public final class BotValue {
    /** What a bot does with an item on a town visit. */
    public enum Fate { USE, KEEP, SELL }

    // Behaviour constants, not game data.
    /** A shop price above this many times the item's median shop price is a data outlier (Bronze Arrow 2800 vs 10). */
    static final double OUTLIER = 5;
    /** Rarity value never exceeds this: the dearest item a player-reachable shop sells (Inkwell Pendant of the Spirit 1122017). */
    static final long CAP = 100_000_000L;
    /** Equip quality weights: attack first, then the class main stat, then the secondary. */
    static final double W_ATT = 3;
    static final double W_MAIN = 2;
    static final double W_SEC = 1;
    /** An equip is worth value x (1 + QUALITY_WEIGHT x quality). */
    static final double QUALITY_WEIGHT = 0.5;
    /** A scroll goes to a stall while fair x SCROLL_FAIR beats the NPC's price x SCROLL_NPC. */
    static final double SCROLL_FAIR = 0.9;
    static final double SCROLL_NPC = 1.3;

    /** A drop-only star stack: STAR_BASE at effective attack 17 (Wolbi), x STAR_STEP per attack point; reqLevel / STAR_LEVEL_STEP adds attack points. */
    static final double STAR_BASE = 15_000;
    static final double STAR_STEP = 1.75;
    static final int STAR_LEVEL_STEP = 35;

    private static final int SCROLL_SHOP = 1052104;
    private static final int ROLL_MAX = 999999;
    private static final Pattern NPC_TYPE_FIRST = Pattern.compile("name=\"type\" value=\"n\"/>\\s*<string name=\"id\" value=\"(\\d+)\"");
    private static final Pattern NPC_ID_FIRST = Pattern.compile("name=\"id\" value=\"(\\d+)\"/>\\s*<string name=\"type\" value=\"n\"");

    /** Drop-table row of one item: dropper mob and its chance (out of 999999). */
    record Drop(int mob, int chance) {
    }

    /** Everything read from the DB and WZ once. */
    private record Index(Map<Integer, Integer> shopPrice, Map<Integer, Integer> cheapest, Set<Integer> scrollShop, Map<Integer, List<Drop>> drops,
                         Map<Integer, Double> mesosPerKill, double avgMesosPerKill, List<Drop> global) {
    }

    private static volatile Index index;
    private static Set<Integer> placed;

    private BotValue() {
    }

    private static Index index() {
        Index i = index;
        return i != null ? i : build();
    }

    private static synchronized Index build() {
        if (index != null) {
            return index;
        }
        Map<Integer, List<int[]>> shops = new HashMap<>();
        Map<Integer, Integer> npcOf = new HashMap<>();
        Map<Integer, List<Drop>> drops = new HashMap<>();
        Map<Integer, double[]> meso = new HashMap<>(); // mob -> chance, avg
        List<Drop> global = new ArrayList<>();
        try (Connection con = DatabaseConnection.getConnection()) {
            query(con, "SELECT shopid, npcid FROM shops", rs -> npcOf.put(rs.getInt(1), rs.getInt(2)));
            query(con, "SELECT shopid, itemid, price FROM shopitems",
                    rs -> shops.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>()).add(new int[]{rs.getInt(2), rs.getInt(3)}));
            query(con, "SELECT dropperid, itemid, chance, minimum_quantity, maximum_quantity FROM drop_data WHERE questid = 0 AND chance > 0", rs -> {
                if (!java.nio.file.Files.exists(provider.wz.WZFiles.MOB.getFile().resolve(String.format("%07d.img.xml", rs.getInt(1))))) {
                    return; // drop_data rows for mobs this client does not have
                }
                if (rs.getInt(2) == 0) {
                    meso.put(rs.getInt(1), new double[]{rs.getInt(3), (rs.getInt(4) + rs.getInt(5)) / 2.0});
                } else {
                    drops.computeIfAbsent(rs.getInt(2), k -> new ArrayList<>()).add(new Drop(rs.getInt(1), rs.getInt(3)));
                }
            });
            query(con, "SELECT itemid, chance FROM drop_data_global WHERE chance > 0 AND questid = 0", rs -> global.add(new Drop(rs.getInt(1), rs.getInt(2))));
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        Map<Integer, Double> perKill = new HashMap<>();
        double total = 0;
        for (Map.Entry<Integer, double[]> m : meso.entrySet()) {
            double v = mesosPerKill(m.getValue()[0], m.getKey(), m.getValue()[1]);
            perKill.put(m.getKey(), v);
            total += v;
        }
        List<int[]> scrolls = shops.get(SCROLL_SHOP);
        Set<Integer> scrollIds = new HashSet<>();
        if (scrolls != null) {
            scrolls.stream().filter(r -> BotItems.exists(r[0])).forEach(r -> scrollIds.add(r[0]));
        }
        index = new Index(shopPrices(shops, npcOf, shops.isEmpty() ? Set.of() : placedNpcs()), cheapest(shops), scrollIds, drops, perKill, meso.isEmpty() ? 0 : total / meso.size(), global);
        return index;
    }

    private interface Row {
        void read(ResultSet rs) throws SQLException;
    }

    private static void query(Connection con, String sql, Row row) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                row.read(rs);
            }
        }
    }

    /** Ids of the NPCs that stand in some map (Map.wz life type n). */
    static synchronized Set<Integer> placedNpcs() {
        if (placed != null) {
            return placed;
        }
        Set<Integer> out = java.util.concurrent.ConcurrentHashMap.newKeySet();
        try (Stream<Path> files = Files.walk(WZFiles.MAP.getFile().resolve("Map"))) {
            files.filter(p -> p.toString().endsWith(".img.xml")).toList().parallelStream().forEach(f -> {
                try {
                    String xml = Files.readString(f);
                    for (Pattern p : new Pattern[]{NPC_TYPE_FIRST, NPC_ID_FIRST}) {
                        Matcher m = p.matcher(xml);
                        while (m.find()) {
                            out.add(Integer.parseInt(m.group(1)));
                        }
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        placed = out;
        return out;
    }

    /**
     * Cheapest price per item over the shops a player can reach: NPC placed in a map and not an all-price-1 (GM) shop; a price above OUTLIER x the item's median
     * shop price is dropped. Rechargeables (stars, bullets) are priced per full stack, as stored in shopitems (Shop.buy charges that flat price).
     */
    public static Map<Integer, Integer> shopPrices(Map<Integer, List<int[]>> shops, Map<Integer, Integer> npcOf, Set<Integer> placedNpcs) {
        Map<Integer, List<Integer>> prices = new HashMap<>();
        for (Map.Entry<Integer, List<int[]>> s : shops.entrySet()) {
            boolean gm = s.getValue().stream().allMatch(r -> r[1] <= 1);
            if (gm || !placedNpcs.contains(npcOf.getOrDefault(s.getKey(), s.getKey()))) {
                continue;
            }
            for (int[] r : s.getValue()) {
                if (r[1] > 0) {
                    prices.computeIfAbsent(r[0], k -> new ArrayList<>()).add(r[1]);
                }
            }
        }
        Map<Integer, Integer> out = new HashMap<>();
        for (Map.Entry<Integer, List<Integer>> e : prices.entrySet()) {
            List<Integer> p = e.getValue();
            Collections.sort(p);
            double median = p.size() % 2 == 1 ? p.get(p.size() / 2) : (p.get(p.size() / 2 - 1) + p.get(p.size() / 2)) / 2.0;
            out.put(e.getKey(), p.stream().filter(v -> v <= OUTLIER * median).findFirst().orElse(p.get(0)));
        }
        return out;
    }

    /** Cheapest price per item over every shop row above 1 meso, placed or not: what the item costs anyone who asks an NPC for it. */
    static Map<Integer, Integer> cheapest(Map<Integer, List<int[]>> shops) {
        Map<Integer, Integer> out = new HashMap<>();
        shops.values().forEach(rows -> rows.stream().filter(r -> r[1] > 1).forEach(r -> out.merge(r[0], r[1], Math::min)));
        return out;
    }

    private static volatile Map<Integer, Long> crafts;

    /** Cheapest crafting-NPC cost per item: the fee plus each material at its own value; a recipe with a material of unknown value is skipped. */
    private static Map<Integer, Long> crafts() {
        Map<Integer, Long> c = crafts;
        return c != null ? c : buildCrafts();
    }

    private static synchronized Map<Integer, Long> buildCrafts() {
        if (crafts != null) {
            return crafts;
        }
        Map<Integer, Long> out = new HashMap<>();
        for (BotRecipes.Recipe r : BotRecipes.all()) {
            long total = r.fee();
            for (Map.Entry<Integer, Integer> m : r.mats().entrySet()) {
                int shop = index().cheapest().getOrDefault(m.getKey(), 0);
                long v = base(m.getKey());
                v = shop > 0 ? Math.min(v, shop) : v;
                total = v > 0 ? total + v * m.getValue() : -1;
                if (total < 0) {
                    break;
                }
            }
            if (total > 0) {
                out.merge(r.item(), total, Math::min);
            }
        }
        crafts = out;
        return out;
    }

    /** The most anything but a scrolled or rare-stat copy is worth: the cheapest way to get it from an NPC (shop price or crafting cost), or for an equip nothing is worse than at a lower price; -1 when none (and for stars, priced by attack). */
    static long cap(int itemId) {
        if (ItemConstants.isThrowingStar(itemId)) {
            return -1;
        }
        long own = direct(itemId);
        long dom = itemId / 1000000 == 1 ? dominated(itemId) : -1;
        return own > 0 && dom > 0 ? Math.min(own, dom) : Math.max(own, dom);
    }

    static long direct(int itemId) {
        long shop = index().cheapest().getOrDefault(itemId, -1);
        long craft = crafts().getOrDefault(itemId, -1L);
        return shop > 0 && craft > 0 ? Math.min(shop, craft) : Math.max(shop, craft);
    }

    private static final Map<Integer, Long> DOMINATED = new java.util.concurrent.ConcurrentHashMap<>();
    private static Map<Integer, List<Integer>> npcEquips;

    /** Cheapest direct price among the same kind of equip an NPC provides that is no worse in any stat, level need or job and has as many slots. */
    private static long dominated(int id) {
        return DOMINATED.computeIfAbsent(id, k -> {
            Map<Integer, List<Integer>> pool = npcEquips();
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            Map<String, Integer> x = ii.getEquipStats(id);
            long best = -1;
            for (int y : pool.getOrDefault(id / 10000, List.of())) {
                Map<String, Integer> w = y == id || x == null ? null : ii.getEquipStats(y);
                long price = w == null ? -1 : direct(y);
                if (price > 0 && (best < 0 || price < best) && noWorse(w, x, true)) {
                    best = price;
                }
            }
            return best;
        });
    }

    private static synchronized Map<Integer, List<Integer>> npcEquips() {
        if (npcEquips == null) {
            Set<Integer> ids = new HashSet<>(index().cheapest().keySet());
            ids.addAll(crafts().keySet());
            npcEquips = new HashMap<>();
            ids.stream().filter(i -> i / 1000000 == 1 && BotItems.exists(i)).forEach(i -> npcEquips.computeIfAbsent(i / 10000, k -> new ArrayList<>()).add(i));
        }
        return npcEquips;
    }

    /** -1 unless y has every requirement at most, the same job (or open to all) and the attack (PAD, MAD) at least: else the points of the other useful stats x has over y (0 when y is no worse). */
    static int extra(Map<String, Integer> y, Map<String, Integer> x) {
        int extra = 0;
        for (Map.Entry<String, Integer> e : x.entrySet()) {
            String k = e.getKey();
            int a = y.getOrDefault(k, 0), b = e.getValue();
            if (k.equals("PAD") || k.equals("MAD") || k.equals("reqJob") || k.startsWith("req") || k.equals("tuc") || !java.lang.Character.isUpperCase(k.charAt(0)) || BotItems.useless(k)) {
                continue;
            }
            extra += Math.max(0, b - a);
        }
        Map<String, Integer> core = new HashMap<>(x);
        core.keySet().removeIf(k -> java.lang.Character.isUpperCase(k.charAt(0)) && !k.equals("PAD") && !k.equals("MAD") && !BotItems.useless(k));
        return noWorse(y, core, false) ? extra : -1;
    }

    /** owner: a party quest prize with no other source starts at this share of the training mesos its runs cost; sales move it from there. */
    static final double PQ_SHARE = 0.25;
    static final double PQ_RUN_MIN = 22; // behaviour: a Kerning PQ run, lobby to Cloto
    private static volatile double trainMesosPerMin = -1;

    /** A training minute's mesos, from every bot: the live rate a PQ run is weighed against. */
    public static void trained(long mesos) {
        double m = trainMesosPerMin;
        trainMesosPerMin = m < 0 ? mesos : m + (mesos - m) / 1000; // ponytail: racy EWMA, close enough for a starting price
    }

    /** Starting price of a party quest prize: PQ_SHARE of the runs one copy takes at the live training rate; -1 when not a prize or no rate yet. */
    static long pqCost(int id) {
        return pqCost(server.partyquest.KerningPqReward.perRun(id), trainMesosPerMin);
    }

    static long pqCost(double perRun, double mesosPerMin) {
        return perRun > 0 && mesosPerMin > 0 ? Math.round(PQ_SHARE * PQ_RUN_MIN * mesosPerMin / perRun) : -1;
    }

    private static final Map<Long, Boolean> BETTER = new java.util.concurrent.ConcurrentHashMap<>();

    /** a is strictly better than b: ammo by attack and level need, equips by noWorse one way only; items an NPC sells or crafts (their store sets the cap) and cash items never compare. */
    static boolean better(int a, int b) {
        return BETTER.computeIfAbsent(((long) a << 32) | b, k -> {
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            if (ii.isCash(a) || ii.isCash(b) || direct(a) > 0 || direct(b) > 0 || ii.getEquipStats(a) == null || ii.getEquipStats(b) == null) { // null: no such item (2070014)
                return false;
            }
            if (ItemConstants.isRechargeable(a) || ItemConstants.isArrow(a)) {
                int atkA = ii.getWatkForProjectile(a), atkB = ii.getWatkForProjectile(b), lvA = ii.getEquipLevelReq(a), lvB = ii.getEquipLevelReq(b);
                return atkA >= atkB && lvA <= lvB && (atkA > atkB || lvA < lvB);
            }
            Map<String, Integer> x = ii.getEquipStats(a), y = ii.getEquipStats(b);
            return x != null && y != null && noWorse(x, y, true) && !noWorse(y, x, true);
        });
    }

    /** Every useful stat at least, every requirement at most, the same job (or open to all) and, when slots count, as many scroll slots. */
    private static boolean noWorse(Map<String, Integer> y, Map<String, Integer> x, boolean slots) {
        for (Map.Entry<String, Integer> e : x.entrySet()) {
            String k = e.getKey();
            int a = y.getOrDefault(k, 0), b = e.getValue();
            boolean ok = switch (k) {
                case "reqJob" -> a == 0 || a == b;
                case "reqLevel", "reqSTR", "reqDEX", "reqINT", "reqLUK", "reqPOP" -> a <= b;
                case "tuc" -> !slots || a >= b;
                default -> !java.lang.Character.isUpperCase(k.charAt(0)) || BotItems.useless(k) || a >= b;
            };
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /** The cheapest shop-sold equip no worse in any useful stat or requirement, slots excluded: its price and slots; the caller prices the slots it lacks. Null when none. */
    static BotWorth.Sub substitute(int id) {
        BotWorth.Sub cached = SUBSTITUTE.get(id);
        if (cached != null) {
            return cached.price() < 0 ? null : cached;
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        Map<String, Integer> x = ii.getEquipStats(id);
        int tucX = x == null ? 0 : x.getOrDefault("tuc", 0);
        BotWorth.Sub best = null;
        double bestBound = Double.MAX_VALUE;
        for (int y : npcEquips().getOrDefault(id / 10000, List.of())) {
            Map<String, Integer> w = y == id || x == null ? null : ii.getEquipStats(y);
            long price = w == null ? -1 : index().cheapest().getOrDefault(y, -1); // a shop's price, not a craft: crafting needs the materials farmed
            int extra = price <= 0 ? -1 : extra(w, x);
            if (extra < 0) {
                continue;
            }
            long near = Math.round(price * BotWorth.rollPremium(w, extra)); // owner: a near alternative in the store sets the price, its few missing stats priced by how rare a copy rolling them is
            int tucY = w.getOrDefault("tuc", 0);
            double bound = BotWorth.withSlots(near, tucY, tucX, near / (double) Math.max(1, tucY));
            if (bound < bestBound) {
                bestBound = bound;
                best = new BotWorth.Sub(near, tucY);
            }
        }
        SUBSTITUTE.put(id, best == null ? new BotWorth.Sub(-1, 0) : best);
        return best;
    }

    private static final Map<Integer, BotWorth.Sub> SUBSTITUTE = new java.util.concurrent.ConcurrentHashMap<>();

    /** Mesos of kills to farm one (kills needed x mesos per kill), whatever an NPC charges; stars by starValue; -1 with no drop source. */
    static long farmCost(int itemId) {
        return farmCost(itemId, Integer.MAX_VALUE);
    }

    /** Same, counting only mobs up to maxMobLevel (the ones a bot of his level trains on). */
    static long farmCost(int itemId, int maxMobLevel) {
        if (ItemConstants.isThrowingStar(itemId)) {
            return base(itemId);
        }
        Index ix = index();
        MonsterInformationProvider mip = MonsterInformationProvider.getInstance();
        long npc = Math.max(0, ItemInformationProvider.getInstance().getPrice(itemId, 1));
        long best = -1;
        for (Drop d : ix.drops().getOrDefault(itemId, List.of())) {
            if (maxMobLevel < Integer.MAX_VALUE && LifeFactory.getMonster(d.mob()).getLevel() > maxMobLevel) {
                continue;
            }
            boolean boss = mip.isBoss(d.mob());
            double p = d.chance() * MapleMap.dropMultiplier(itemId, boss, true) * dropRate(boss) / ROLL_MAX;
            double mesos = ix.mesosPerKill().getOrDefault(d.mob(), 0.0);
            if (p > 0 && mesos > 0) {
                long v = rarityValue(p, mesos, npc);
                best = best < 0 ? v : Math.min(best, v);
            }
        }
        for (Drop g : ix.global()) {
            if (g.mob() == itemId) { // global rows reuse Drop: mob = item id
                long v = rarityValue(g.chance() * dropRate(false) / ROLL_MAX, ix.avgMesosPerKill(), npc);
                best = best < 0 ? v : Math.min(best, v);
            }
        }
        return best;
    }

    /** Item ids some mob drops (quest rows excluded). */
    static Set<Integer> dropped() {
        return index().drops().keySet();
    }

    /** Cheapest crafting-NPC cost of an item, -1 none. */
    static long craftCost(int itemId) {
        return crafts().getOrDefault(itemId, -1L);
    }

    /** Scrolls Tulcus sells. */
    static Set<Integer> scrollShop() {
        return index().scrollShop();
    }

    /** Item id -> cheapest price among shops a real player can reach (no GM / 1-meso / unplaced shops). */
    public static Map<Integer, Integer> shopPrices() {
        return index().shopPrice();
    }

    /** Cheapest price among shops a real player can reach (per full stack for stars and bullets), outliers ignored; -1 when no such shop sells it. */
    static int shopPrice(int itemId) {
        return index().shopPrice().getOrDefault(itemId, -1);
    }

    /** The shop price that caps what players pay for an average copy. */
    static int marketShopPrice(int itemId) {
        int shop = shopPrice(itemId);
        long ceiling = shop > 0 ? BotWorth.prior(itemId, true) : -1;
        return ceiling > 0 && ceiling < shop - 1 ? (int) ceiling + 1 : shop;
    }

    private static double dropRate(boolean boss) {
        var w = YamlConfig.config.worlds.get(0);
        return boss ? w.boss_drop_rate : w.drop_rate;
    }

    private static double mesosPerKill(double chance, int mob, double avg) {
        boolean boss = MonsterInformationProvider.getInstance().isBoss(mob);
        double p = Math.min(1, chance * MapleMap.dropMultiplier(0, boss, true) * dropRate(boss) / ROLL_MAX);
        return p * avg * YamlConfig.config.worlds.get(0).meso_rate;
    }

    /** Mesos a bot spends farming one such item: kills needed (1 / p) x mesos each kill pays, never below the NPC price, capped at CAP. No usable source: the NPC price. */
    static long rarityValue(double pPerKill, double mesosPerKill, long npcPrice) {
        if (pPerKill <= 0 || mesosPerKill <= 0) {
            return npcPrice;
        }
        return Math.min(CAP, Math.max(npcPrice, Math.round(mesosPerKill / Math.min(1, pPerKill))));
    }

    /** Value of one full stack of stars: the NPC price when an NPC sells it, else rarity by attack (and level need) up to CAP. */
    static long starValue(int shop, int watk, int reqLevel) {
        if (shop > 0) {
            return shop;
        }
        return Math.min(CAP, Math.round(STAR_BASE * Math.pow(STAR_STEP, watk + reqLevel / STAR_LEVEL_STEP - 17)));
    }

    /**
     * Unit value in mesos of a fresh item (base stats): what the market pays for a clean one today, its estimate until the market has met it (BotWorth.fair).
     * Before it was the estimate for good, so what a stall is worth, what to store and a swap in a trade counted scrolls, stars and potions at a price the market had long left.
     */
    static long value(int itemId) {
        return BotWorth.fair(itemId);
    }

    static long base(int itemId) {
        if (ItemConstants.isThrowingStar(itemId)) {
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            return starValue(shopPrice(itemId), ii.getWatkForProjectile(itemId), ii.getEquipLevelReq(itemId));
        }
        int shop = shopPrice(itemId);
        if (shop > 0) {
            return shop;
        }
        long npc = Math.max(0, ItemInformationProvider.getInstance().getPrice(itemId, 1));
        long best = farmCost(itemId);
        return best < 0 ? npc : best;
    }

    /** Unit value of this item for a buyer of the given job: equips add roll quality and scroll gains. */
    static long value(Item item, int job) {
        return item instanceof Equip e ? scrolled(e, job) : value(item.getItemId());
    }

    /** An equip with roll and scrolls: clean value + the scrolls that landed + luck, less dead slots (see BotScrolled). Clean ones: value x roll quality. */
    static long scrolled(Equip e, int job) {
        return BotScrolled.of(e, job);
    }

    /** At least one scroll slot used: the NPC price no longer caps it. */
    static boolean touched(Item item) {
        return item instanceof Equip e && BotScrolled.touched(e);
    }

    private static short stat(Equip e, String key) {
        return switch (key) {
            case "STR" -> e.getStr();
            case "DEX" -> e.getDex();
            case "INT" -> e.getInt();
            case "LUK" -> e.getLuk();
            case "PAD" -> e.getWatk();
            case "MAD" -> e.getMatk();
            default -> 0;
        };
    }

    /** BotBuild AP code (STR 64, DEX 128, INT 256, LUK 512) as the Item.wz stat name. */
    private static String apName(int ap) {
        return switch (ap) {
            case 64 -> "STR";
            case 128 -> "DEX";
            case 256 -> "INT";
            case 512 -> "LUK";
            default -> null;
        };
    }

    /**
     * How far the equip sits above its base in the stats that matter for the job, -1..1 for a plain drop (+- one roll range), more when scrolled (0 = average roll).
     * Base +- min(ceil(10% of base), 5) per stat (ItemInformationProvider.getRandStat); stats the item has neither at base nor now are ignored.
     */
    static double rollQuality(Equip e, int job) {
        Map<String, Integer> base = ItemInformationProvider.getInstance().getEquipStats(e.getItemId());
        if (base == null) {
            return 0;
        }
        BotBuild.Branch b = BotBuild.branch(job, e.getItemId() / 10000);
        String[] keys = {b != null && b.main() == 256 ? "MAD" : "PAD", b == null ? null : apName(b.main()), b == null ? null : apName(b.sec())};
        double[] weights = {W_ATT, W_MAIN, W_SEC};
        double sum = 0;
        double wsum = 0;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] == null) {
                continue;
            }
            int bs = base.getOrDefault(keys[i], 0);
            int now = stat(e, keys[i]);
            if (bs == 0 && now == 0) {
                continue;
            }
            double range = Math.max(1, Math.min(Math.ceil(bs * 0.1), 5));
            sum += weights[i] * (now - bs) / range;
            wsum += weights[i];
        }
        return wsum == 0 ? 0 : sum / wsum;
    }

    private static final Map<Integer, Boolean> RARE = new java.util.concurrent.ConcurrentHashMap<>();

    /** No NPC shop or craft and no mob drop, or an owner's price floor: a tradeable one never goes to an NPC. */
    public static boolean rare(Item it) {
        int id = it.getItemId();
        return (BotPrices.least(id) > 0 || RARE.computeIfAbsent(id, k -> {
            if (dropped().isEmpty() || direct(k) > 0 || farmCost(k) >= 0 || dropped().contains(k) || ItemConstants.isThrowingStar(k)) { // no drop table loaded: nothing is known rare; a mob drops it (even one with no meso to price it by, like Mouse): not rare
                return false;
            }
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            return BotItems.exists(k) && !ii.isCash(k) && !ii.isQuestItem(k);
        })) && !it.isUntradeable();
    }

    /** Worth keeping to sell to players instead of an NPC. */
    static boolean valuable(int itemId) {
        return ItemConstants.isThrowingStar(itemId) || ItemConstants.isBullet(itemId) || index().scrollShop().contains(itemId) || value(itemId) * BotAsk.CUT > BotPrices.floor(itemId);
    }

    /** owner: an owned scroll counts at this share of its market price when he decides to use it, full price when he buys: no buying back what he just sold. */
    static final double KEEP_SHARE = 0.7;

    /** His scroll plan uses it (BotScrolls): a scroll he never would is sold or kept for the stall instead. */
    private static boolean plans(Character c, int id) {
        try {
            return BotPlan.scrollSteps(c, id, Math.round(KEEP_SHARE * BotScrolls.market(id))) > 0;
        } catch (RuntimeException e) {
            return !ItemConstants.isChaosScroll(id) && id != ItemId.WHITE_SCROLL; // no game data (sim): as before, a scroll that fits is used
        }
    }

    private static boolean fitsWorn(Character c, int scrollId) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        List<Integer> reqs = ii.getScrollReqs(scrollId);
        for (Item w : c.getInventory(InventoryType.EQUIPPED)) {
            if (w instanceof Equip e && e.getUpgradeSlots() > 0 && ScrollHandler.canScroll(scrollId, e.getItemId())
                    && (reqs.isEmpty() || reqs.contains(e.getItemId()))) {
                return true;
            }
        }
        return false;
    }

    /** His own ammo type: the Gear of the branch whose weapon he wields (USE item id / 1000). */
    private static int ammo(Character c) {
        Item w = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        if (w == null) {
            return 0;
        }
        int type = w.getItemId() / 10000;
        for (BotBuild.Gear g : BotBuild.GEAR.values()) {
            for (int t : g.weapons()) {
                if (t == type) {
                    return g.ammo();
                }
            }
        }
        return 0;
    }

    private static final Set<Integer> USEFUL_ETC = Set.of(ItemId.MAGIC_ROCK, 4006001); // the only ETC items a skill uses up (itemCon in Skill.wz): Magic Rock, Summoning Rock

    /** owner: nobody needs the other ETC items here: no stall, no advert, no bot buys them; a shop visit sells them to the NPC. */
    static boolean junkEtc(int id) {
        return ItemConstants.getInventoryType(id) == InventoryType.ETC && !USEFUL_ETC.contains(id);
    }

    /** USE (fits his own gear), KEEP (valuable), SELL. */
    public static Fate fate(Character c, Item item) {
        int id = item.getItemId();
        int cls = id / 10000;
        if (!BotItems.exists(id)) { // NPC only: never a stall or an advert
            return Fate.SELL;
        }
        if (id == ItemId.RELAXER || ItemInformationProvider.getInstance().isPartyQuestItem(id)) {
            return Fate.KEEP;
        }
        if (junkEtc(id)) {
            return ItemInformationProvider.getInstance().isQuestItem(id) ? Fate.KEEP : Fate.SELL;
        }
        if (BotAsk.npc(c, item)) { // his stall gave up on it
            return Fate.SELL;
        }
        if (BotPlan.flipping(c, id) || BotCraft.holds(c, item) || server.bot.life.BotSet.holds(c, item)) {
            return Fate.KEEP;
        }
        boolean scroll = cls == 204 && !ItemConstants.isChaosScroll(id) && !ItemConstants.isCleanSlate(id);
        boolean special = ItemConstants.isChaosScroll(id) || id == ItemId.WHITE_SCROLL;
        if ((scroll && fitsWorn(c, id) || special) && plans(c, id)) {
            return Fate.USE;
        }
        if (BotDesire.keeps(c, item)) { // his chair, scrolls for later
            return Fate.KEEP;
        }
        // potions and food (200-202), cures (2050), his ammo
        if (ItemConstants.isThrowingStar(id) && ammo(c) != 0 && id / 1000 == ammo(c) && spareStack(c, item)) {
            return shopPrice(id) > 0 ? Fate.SELL : Fate.KEEP; // a star an NPC sells finds no buyer at a stall
        }
        if (cls >= 200 && cls <= 202 || id / 1000 == 2050 || ammo(c) != 0 && id / 1000 == ammo(c)) {
            return Fate.USE;
        }
        if (rare(item) && !(item instanceof Equip && BotGear.aheadShare(c, id) >= 0.5)) { // owner: no shop and no drop (gachapon), only a stall or a trade
            return Fate.KEEP;
        }
        if (item instanceof Equip && BotGear.aheadShare(c, id) >= 0.5) { // he wears it within BotGear.HALF_HOURS of play
            return Fate.USE;
        }
        if (ItemConstants.isThrowingStar(id)) { // rare: a star he cannot use goes to the stall, never the NPC
            return Fate.KEEP;
        }
        boolean stall;
        if (BotShopData.kind(id) == BotShopData.Kind.AMMO) { // another class's ammo: worth a stall only as a real stack
            int max = ItemInformationProvider.getInstance().getSlotMax(c.getClient(), id);
            stall = ammoWorth(value(id), id, item.getQuantity(), max, ItemInformationProvider.getInstance().getUnitPrice(id)) * BotAsk.CUT > BotPrices.floor(id) * BotPlan.units(c, id, item.getQuantity());
        } else if (item instanceof Equip e) { // a roll above average for the class that wears it, or worth a stall as it is
            stall = rollQuality(e, ownJob(id, c.getJob().getId())) > 0 || beatsNpc(item);
        } else if (scroll) {
            stall = BotPrices.fair(item) * SCROLL_FAIR > ItemInformationProvider.getInstance().getPrice(id, 1) * SCROLL_NPC;
        } else {
            stall = valuable(id) || beatsNpc(item);
        }
        return stall && !(shortOfMesos(c) && npcPaysFair(c, item)) ? Fate.KEEP : Fate.SELL;
    }

    /**
     * A stall beats the NPC when players would pay more: the market's price (ledger sales, unsold sessions) is a markdown above the floor nobody lists under, some plan wants it,
     * or it is a drop-only equip or use item (not etc) nobody else is listing (no shop sells it, so a stall is the only way it reaches a player who needs it). An unsold stall ages to the NPC (BotAsk.MAX_SESSIONS).
     */
    static boolean beatsNpc(Item item) {
        int id = item.getItemId();
        long floor = BotPrices.floor(id);
        if (BotPrices.fair(item) * BotAsk.CUT > floor || BotPlan.wanted(id) || BotPrices.wanted(id) > 0) {
            return true;
        }
        return ItemConstants.getInventoryType(id) != InventoryType.ETC && shopPrice(id) <= 0 && floor > ItemInformationProvider.getInstance().getPrice(id, 1) && BotPrices.listed(id) == 0;
    }

    /** The NPC pays at least this share of what the market pays: under it a quick sale throws a prized item away (a chaos scroll for 100k that sells for millions). */
    static final double NPC_SHARE = 0.5;

    private static boolean npcPaysFair(Character c, Item item) {
        int id = item.getItemId();
        double fair = BotPrices.fair(item) * BotPlan.units(c, id, Math.max(1, item.getQuantity()));
        return ItemInformationProvider.getInstance().getPrice(id, Math.max(1, item.getQuantity())) >= NPC_SHARE * fair;
    }

    /** Under his reserve (ten minutes of potions and an ammo refill): quick mesos beat a stall's price when the NPC pays near it. */
    static boolean shortOfMesos(Character c) {
        return c.getMeso() < BotPlan.reserve(c);
    }

    /** The class an equip is made for (its reqJob bit), else the holder's. */
    static int ownJob(int itemId, int holderJob) {
        Map<String, Integer> s = ItemInformationProvider.getInstance().getEquipStats(itemId);
        int req = s == null ? 0 : s.getOrDefault("reqJob", 0);
        return req > 0 ? (Integer.numberOfTrailingZeros(req) + 1) * 100 : req < 0 ? 0 : holderJob;
    }

    /** A star stack of his own kind beyond the sets he carries (BotAmmo.sets), the best ones first (attack, then size). */
    private static boolean spareStack(Character c, Item item) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        int better = 0;
        for (Item it : c.getInventory(InventoryType.USE)) {
            if (it != item && it.getItemId() / 1000 == item.getItemId() / 1000) {
                int d = ii.getWatkForProjectile(it.getItemId()) - ii.getWatkForProjectile(item.getItemId());
                better += d > 0 || d == 0 && (it.getQuantity() > item.getQuantity() || it.getQuantity() == item.getQuantity() && it.getPosition() < item.getPosition()) ? 1 : 0;
            }
        }
        return better >= server.bot.fight.BotAmmo.sets(c.getId());
    }

    /** Stars and bullets are priced per full stack (BotWorth.share), arrows per piece. */
    static long ammoWorth(long unit, int id, int qty, int slotMax, double unitPrice) {
        return Math.round(unit * BotWorth.share(unit, id, qty, slotMax, unitPrice));
    }
}
