package server.bot.life;

import java.util.HashSet;
import java.util.Set;
import client.Character;
import client.Client;
import client.Job;
import client.JobAdvance;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import server.bot.Bot;
import server.bot.shop.BotGear;
import server.bot.shop.BotShopData;
import server.bot.shop.BotValue;
import server.ItemInformationProvider;
import server.StatEffect;
import server.maps.MapleMap;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * Brings a freshly created level-1 beginner to a higher level as if it had been played: the first live batch of bots only
 * (every bot after that starts at level 1). The character must already be on a map with its client and guild character
 * set, as after login. `path` is the job-id sequence of an Explorer branch, e.g. {100,110,111,112}.
 * <ul>
 * <li>Level and job: Character.levelUp each level (AP, SP, HP/MP exactly as the server gives them, the HP/MP rolls are the
 * server's own random ones), JobAdvance.advance to the next job on the path the moment its real threshold is reached,
 * BotBuild.spend after each level and advance. AP/SP BotBuild does not spend for a branch stay unspent.</li>
 * <li>Gear (BotBuild.GEAR, SLOTS, shield): per slot the best (weapon: PAD+MAD; armour and shield: PDD+MDD) equip that an NPC
 * shop sells and this level, stats and class can wear (reqLevel, reqSTR/DEX/INT/LUK, reqJob bit, not cash), put on through
 * InventoryManipulator.equip. The weapon is the branch's standard type (the next type only when the shop has none); it is
 * worn at the first job before BotBuild.spend, which reads the branch from it. Branch ammo gets one full stack of the best
 * shop ammo. A one-handed weapon also gets a shield. No overall.</li>
 * <li>Potions: one full stack of the shop's best HP potion and of its best MP potion (most restore per meso, BotShop's
 * rule).</li>
 * <li>Mesos: the price of one more full stack of each potion, i.e. one restock.</li>
 * </ul>
 */
public final class BotSeed {
    private BotSeed() {
    }

    /** Levels the new beginner to `level` along the job path, then dresses and stocks it from the shops' data. */
    public static void seed(Character chr, int level, int[] path) {
        seed(chr, level, path, shopStock());
    }

    /** `sold`: item id -> lowest price any NPC shop asks for it. */
    public static void seed(Character chr, int level, int[] path, Map<Integer, Integer> sold) {
        List<Job> next = new ArrayList<>();
        for (int id : path) {
            next.add(Job.getById(id));
        }
        BotBuild.Gear gear = BotBuild.GEAR.get(path.length > 1 ? BotBuild.key(path[1]) : path.length == 1 ? BotBuild.lineKey(path[0]) : 0);
        if (gear == null) {
            gear = new BotBuild.Gear(0, new int[]{130, 131, 132}, 0); // a beginner: any class's one-handed weapon
        }
        server.bot.JobFamily.Family family = path.length > 0 ? server.bot.JobFamily.of(path[0]) : server.bot.JobFamily.Family.EXPLORER;
        boolean cygnus = family == server.bot.JobFamily.Family.CYGNUS, knight = cygnus || family == server.bot.JobFamily.Family.ARAN;
        if (chr.getJob() == Job.BEGINNER && family == server.bot.JobFamily.Family.EVAN) {
            chr.setJob(Job.EVAN);
        }
        if (chr.getJob() == Job.BEGINNER && knight) {
            chr.setJob(cygnus ? Job.NOBLESSE : Job.LEGEND);
        }
        boolean first = true;
        while (chr.getLevel() < level) {
            chr.levelUp(false);
            if (!next.isEmpty() && JobAdvance.options(chr).contains(next.get(0))) {
                if (knight) {
                    BotBuild.spend(chr); // the job quests refuse a Knight with SP left
                }
                String refused = JobAdvance.advance(chr, next.remove(0));
                if (refused != null) {
                    throw new IllegalStateException("seed advance refused: " + refused);
                }
                if (first) {
                    first = false;
                    put(chr, bestWeapon(chr, sold, gear), -11);
                }
                BotBuild.spend(chr);
            }
        }
        wear(chr, sold, gear);
        long mesos = stock(chr, sold);
        chr.gainMeso((int) Math.min(mesos, Integer.MAX_VALUE), false);
        look(chr, level);
    }

    /** A resident still on Maple Island goes to a town of Victoria Island (or beyond, by level) as players of his level scatter; below level 30 mostly to the town of the job he plans. BotSolo sends him training from there. */
    private static final int RELAXER = 3010000; // the chair Maple Island's quest 1020 gives

    /** Owner: Maple Island is skipped: the level-pro command to his first job's level (8 a mage, 10 the rest) and the Relaxer; place() then sends him to Victoria. */
    static void skipIsland(Character chr, int firstJob) {
        while (chr.getLevel() < JobAdvance.levelNeeded(0, firstJob)) {
            chr.levelUp(false);
        }
        if (!chr.haveItemWithId(RELAXER, false)) {
            InventoryManipulator.addById(chr.getClient(), RELAXER, (short) 1);
        }
    }

    static void place(Character chr, int firstJob) {
        if (chr.getJob().getId() == BotCygnus.NOBLESSE) {
            String no = BotCygnus.start(chr, firstJob);
            if (no != null) {
                Bot.log.info("[bot] {} stays a Noblesse: {}", chr.getName(), no);
            }
            if (BotCygnus.tutorial(chr.getMapId())) {
                MapleMap ereve = chr.getClient().getChannelServer().getMapFactory().getMap(BotCygnus.EREVE);
                chr.changeMap(ereve, ereve.getRandomPlayerSpawnpoint());
                chr.setMapTransitionComplete();
            }
            return;
        }
        if (chr.getJob().getId() == BotEvan.EVAN) {
            String no = BotEvan.start(chr, firstJob);
            if (no != null) {
                Bot.log.info("[bot] {} stays an Evan: {}", chr.getName(), no);
            }
            if (BotEvan.tutorial(chr.getMapId())) {
                MapleMap henesys = chr.getClient().getChannelServer().getMapFactory().getMap(BotEvan.HENESYS);
                chr.changeMap(henesys, henesys.getRandomPlayerSpawnpoint());
                chr.setMapTransitionComplete();
            }
            return;
        }
        if (chr.getJob().getId() == BotLegend.LEGEND) {
            String no = BotLegend.start(chr, firstJob);
            if (no != null) {
                Bot.log.info("[bot] {} stays a Legend: {}", chr.getName(), no);
            }
            if (BotLegend.tutorial(chr.getMapId())) {
                MapleMap rien = chr.getClient().getChannelServer().getMapFactory().getMap(BotLegend.RIEN);
                chr.changeMap(rien, rien.getRandomPlayerSpawnpoint());
                chr.setMapTransitionComplete();
            }
            return;
        }
        if (chr.getMapId() >= 100000000) {
            return;
        }
        if (chr.getMapId() < 3_000_000) {
            skipIsland(chr, firstJob);
        }
        int level = chr.getLevel();
        int home = switch (server.bot.JobFamily.line(firstJob)) {
            case 1 -> 102000000;
            case 2 -> 101000000;
            case 3 -> 100000000;
            case 4 -> 103000000;
            case 5 -> 120000000;
            case 11, 12, 13, 14, 15 -> 130000000;
            case 21 -> 140000000;
            case 22 -> 100000000;
            default -> 104000000;
        };
        int pick = level < 30 && Bot.rng().nextInt(10) < 6 ? home : BotLife.pickTown(level, BotZones.home(firstJob), Map.of(), Bot.rng());
        MapleMap town = chr.getClient().getChannelServer().getMapFactory().getMap(pick);
        chr.changeMap(town, town.getRandomPlayerSpawnpoint());
        chr.setMapTransitionComplete();
    }

    /** Veteran look for the level (NX budget -> pet, pet equips, cash-shop clothing): the money lead's function goes here. */
    private static void look(Character chr, int level) {
    }

    static Map<Integer, Integer> shopStock() {
        return new HashMap<>(BotValue.shopPrices()); // never the GM / 1-meso shops
    }

    /** Takes away gear only a GM or 1-meso shop sells (no reachable shop, no drop) and what he cannot wear; he gets new gear by playing. */
    public static void clean(Character chr) {
        Map<Integer, Integer> sold = shopStock();
        Set<Integer> bad = new HashSet<>();
        for (int id : shopOnly()) {
            if (!sold.containsKey(id)) {
                bad.add(id);
            }
        }
        boolean worn = false;
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIPPED, InventoryType.EQUIP, InventoryType.USE}) {
            for (Item it : new ArrayList<>(chr.getInventory(t).list())) {
                if (bad.contains(it.getItemId()) || t != InventoryType.USE && !BotGear.genderFits(it.getItemId(), chr.getGender())
                        || t == InventoryType.EQUIPPED && !BotGear.canWear(chr, it.getItemId())) { // worn without the level, stats or job
                    chr.getInventory(t).removeItem(it.getPosition(), it.getQuantity(), false);
                    worn |= t == InventoryType.EQUIPPED;
                }
            }
        }
        if (worn) {
            chr.equipChanged(); // no re-dressing: gear comes from drops and real purchases
        }
    }

    private static volatile List<Integer> shopOnly;

    /** Items some shop sells and no mob drops: read once (shop and drop tables change only with a changeSet and a restart); spawn calls it before the roster lock. */
    public static List<Integer> shopOnly() {
        List<Integer> ids = shopOnly;
        if (ids == null) {
            List<Integer> read = new ArrayList<>();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT DISTINCT itemid FROM shopitems WHERE itemid NOT IN (SELECT itemid FROM drop_data)");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    read.add(rs.getInt(1));
                }
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
            shopOnly = ids = List.copyOf(read);
        }
        return ids;
    }

    /** His own weapon type first (from his id: 1H / 2H sword or axe, wand or staff, ...), then the branch's others; at 1st job only types that lead to the branch. */
    private static final double NEAR_BEST = 0.85;

    private static int bestWeapon(Character chr, Map<Integer, Integer> sold, BotBuild.Gear gear) {
        int[] ws = gear.weapons();
        int job = chr.getJob().getId();
        Integer line = BotBuild.GEAR.entrySet().stream().filter(e -> e.getValue() == gear).map(Map.Entry::getKey).findFirst().orElse(null);
        int own = new java.util.Random(chr.getId() * 0x9E3779B97F4A7C15L).nextInt(ws.length);
        for (int i = 0; i < ws.length; i++) {
            int type = ws[(own + i) % ws.length];
            if (line != null && job % 100 == 0 && job != 200 && BotBuild.branch(job, type) != BotBuild.LINES.get(line)) {
                continue;
            }
            if (line != null && !BotBuild.handFits(chr.getId(), line * 10, type)) {
                continue;
            }
            int id = best(chr, sold, gear, t -> t / 10000 == type, "PAD", "MAD");
            if (id != 0) {
                return id;
            }
        }
        return 0;
    }

    private static void wear(Character chr, Map<Integer, Integer> sold, BotBuild.Gear gear) {
        put(chr, bestWeapon(chr, sold, gear), -11);
        dress(chr, sold);
        if (gear.ammo() != 0) {
            int ammo = best(chr, sold, gear, id -> id / 1000 == gear.ammo(), "PAD");
            if (ammo != 0) {
                InventoryManipulator.addById(chr.getClient(), ammo, ItemInformationProvider.getInstance().getSlotMax(chr.getClient(), ammo));
            }
        }
        chr.equipChanged();
        chr.updateHpMp(chr.getCurrentMaxHp(), chr.getCurrentMaxMp());
    }

    private static volatile Set<Integer> redress;

    /** owner: the bots created Dec 12 all wore the old starter rule's outfit; each is re-dressed once, free, by the chooser (the ids are in bot_redress, a row goes when done). */
    public static void redress(Character chr) {
        Set<Integer> r = redress;
        if (r == null) {
            r = java.util.concurrent.ConcurrentHashMap.newKeySet();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT char_id FROM bot_redress");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    r.add(rs.getInt(1));
                }
            } catch (SQLException | IllegalStateException e) {
                r.clear(); // no table (a database before the changeSet): nobody to re-dress
            }
            redress = r;
        }
        if (!r.remove(chr.getId())) {
            return;
        }
        dress(chr, shopStock());
        chr.equipChanged();
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("DELETE FROM bot_redress WHERE char_id = ?")) {
            ps.setInt(1, chr.getId());
            ps.executeUpdate();
        } catch (SQLException e) {
            r.add(chr.getId()); // not recorded: he is re-dressed again next time, which only re-picks
        }
    }

    /** owner: the rest of his outfit by the gear chooser every later buy uses (BotGear.outfit), free. */
    private static void dress(Character chr, Map<Integer, Integer> sold) {
        BotGear.outfit(chr, sold.keySet()).forEach((slot, id) -> put(chr, id, slot));
    }

    /** A wearable item among the shop's scoring within NEAR_BEST of the best, chosen by his id (bots of one class and level dress differently), 0 for none. */
    private static int best(Character chr, Map<Integer, Integer> sold, BotBuild.Gear gear, IntPredicate kind, String... score) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        Map<Integer, Integer> vals = new java.util.TreeMap<>();
        for (int id : sold.keySet()) {
            Map<String, Integer> st = kind.test(id) ? ii.getEquipStats(id) : null;
            if (st == null || st.get("cash") != 0 || !BotGear.genderFits(id, chr.getGender()) || st.get("reqLevel") > chr.getLevel() || st.get("reqPOP") > 0
                    || st.get("reqSTR") > chr.getStr() || st.get("reqDEX") > chr.getDex() || st.get("reqINT") > chr.getInt() || st.get("reqLUK") > chr.getLuk()
                    || st.get("reqJob") != 0 && (st.get("reqJob") & gear.reqJob()) == 0) {
                continue;
            }
            int v = 0;
            for (String k : score) {
                v += st.getOrDefault(k, 0);
            }
            vals.put(id, v);
        }
        int top = vals.values().stream().max(Integer::compare).orElse(0);
        List<Integer> near = vals.keySet().stream().filter(id -> vals.get(id) >= top * NEAR_BEST).toList();
        return near.isEmpty() ? 0 : near.get(new java.util.Random((chr.getId() * 31L + near.get(0)) * 0x9E3779B97F4A7C15L).nextInt(near.size()));
    }

    private static void put(Character chr, int itemId, int slot) {
        if (itemId == 0) {
            return;
        }
        Item worn = chr.getInventory(InventoryType.EQUIPPED).getItem((short) slot);
        if (worn != null && worn.getItemId() == itemId) {
            return;
        }
        Client c = chr.getClient();
        InventoryManipulator.addById(c, itemId, (short) 1);
        for (Item it : chr.getInventory(InventoryType.EQUIP).list()) {
            if (it.getItemId() == itemId) {
                InventoryManipulator.equip(c, it.getPosition(), (short) slot);
                return;
            }
        }
    }

    /** One full stack of the best HP potion and of the best MP potion; returns what one more of each stack costs. */
    private static long stock(Character chr, Map<Integer, Integer> sold) {
        long cost = 0;
        for (boolean hp : new boolean[]{true, false}) {
            int max = hp ? chr.getCurrentMaxHp() : chr.getCurrentMaxMp();
            List<BotShopData.Option> options = new ArrayList<>();
            for (Map.Entry<Integer, Integer> e : sold.entrySet()) {
                StatEffect fx = e.getKey() / 10000 == 200 ? BotShopData.effect(e.getKey()) : null;
                if (fx == null || (fx.getHp() > 0 || fx.getHpRate() > 0) != hp || (fx.getMp() > 0 || fx.getMpRate() > 0) == hp) {
                    continue;
                }
                long restore = hp ? Math.max(fx.getHp(), (long) (fx.getHpRate() * max / 100)) : Math.max(fx.getMp(), (long) (fx.getMpRate() * max / 100));
                options.add(new BotShopData.Option(0, e.getKey(), e.getValue(), Math.min(restore, max)));
            }
            BotShopData.Option best = BotShopData.best(options);
            if (best != null) {
                short stack = ItemInformationProvider.getInstance().getSlotMax(chr.getClient(), best.itemId());
                InventoryManipulator.addById(chr.getClient(), best.itemId(), stack);
                cost += (long) best.price() * stack;
            }
        }
        return cost;
    }
}
