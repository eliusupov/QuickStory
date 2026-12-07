package server.bot;

import client.Character;
import client.Client;
import client.Job;
import client.JobAdvance;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import server.ItemInformationProvider;
import server.StatEffect;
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
 * <li>Gear: per slot the best (weapon: PAD+MAD; armour: PDD+MDD) equip that an NPC shop sells and this level, stats and job
 * can wear (reqLevel, reqSTR/DEX/INT/LUK, reqJob bit of the branch, not cash), put on through InventoryManipulator.equip.
 * Weapon types per job line: WEAPONS. A bow, crossbow, claw or gun also gets one full stack of the best shop ammo for it.
 * No shield, no overall.</li>
 * <li>Potions: one full stack of the shop's best HP potion and of its best MP potion (most restore per meso, BotShop's
 * rule).</li>
 * <li>Mesos: the price of one more full stack of each potion, i.e. one restock.</li>
 * </ul>
 */
public final class BotSeed {
    /** Weapon item types (item id / 10000) per job line (first jobs by id, later jobs id / 10 * 10); 0 = beginner. Fighter: swords, the family BotBuild picks skills for. */
    private static final Map<Integer, int[]> WEAPONS = Map.ofEntries(
            Map.entry(0, new int[]{130, 131, 132}),
            Map.entry(100, new int[]{130, 131, 132, 140, 141, 142, 143, 144}), Map.entry(110, new int[]{130, 140}),
            Map.entry(120, new int[]{130, 132, 140, 142}), Map.entry(130, new int[]{143, 144}),
            Map.entry(200, new int[]{137, 138}), Map.entry(210, new int[]{137, 138}), Map.entry(220, new int[]{137, 138}), Map.entry(230, new int[]{137, 138}),
            Map.entry(300, new int[]{145, 146}), Map.entry(310, new int[]{145}), Map.entry(320, new int[]{146}),
            Map.entry(400, new int[]{133, 147}), Map.entry(410, new int[]{147}), Map.entry(420, new int[]{133}),
            Map.entry(500, new int[]{148, 149}), Map.entry(510, new int[]{148}), Map.entry(520, new int[]{149}));
    private static final int[][] ARMOUR = {{100, -1}, {104, -5}, {106, -6}, {107, -7}, {108, -8}, {110, -9}}; // item type, equipped slot

    private BotSeed() {
    }

    /** Levels the new beginner to `level` along the job path, then dresses and stocks it from the shops' data. */
    public static void seed(Character chr, int level, int[] path) {
        seed(chr, level, path, shopStock());
    }

    /** `sold`: item id -> lowest price any NPC shop asks for it. */
    static void seed(Character chr, int level, int[] path, Map<Integer, Integer> sold) {
        List<Job> next = new ArrayList<>();
        for (int id : path) {
            next.add(Job.getById(id));
        }
        while (chr.getLevel() < level) {
            chr.levelUp(false);
            if (!next.isEmpty() && JobAdvance.options(chr).contains(next.get(0))) {
                String refused = JobAdvance.advance(chr, next.remove(0));
                if (refused != null) {
                    throw new IllegalStateException("seed advance refused: " + refused);
                }
                BotBuild.spend(chr);
            }
        }
        wear(chr, sold);
        long mesos = stock(chr, sold);
        chr.gainMeso((int) Math.min(mesos, Integer.MAX_VALUE), false);
        look(chr, level);
    }

    /** Veteran look for the level (NX budget -> pet, pet equips, cash-shop clothing): the money lead's function goes here. */
    private static void look(Character chr, int level) {
    }

    static Map<Integer, Integer> shopStock() {
        Map<Integer, Integer> sold = new HashMap<>();
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT itemid, MIN(price) FROM shopitems WHERE price > 0 GROUP BY itemid");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                sold.put(rs.getInt(1), rs.getInt(2));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return sold;
    }

    private static void wear(Character chr, Map<Integer, Integer> sold) {
        int job = chr.getJob().getId();
        int[] types = WEAPONS.get(job < 100 ? 0 : job % 100 == 0 ? job : job / 10 * 10);
        int weapon = best(chr, sold, id -> contains(types, id / 10000), "PAD", "MAD");
        put(chr, weapon, -11);
        for (int[] a : ARMOUR) {
            put(chr, best(chr, sold, id -> id / 10000 == a[0], "PDD", "MDD"), a[1]);
        }
        int ammo = switch (weapon / 10000) {
            case 145 -> 2060;
            case 146 -> 2061;
            case 147 -> 2070;
            case 149 -> 2330;
            default -> 0;
        };
        if (ammo != 0) {
            int best = best(chr, sold, id -> id / 1000 == ammo, "PAD");
            if (best != 0) {
                InventoryManipulator.addById(chr.getClient(), best, ItemInformationProvider.getInstance().getSlotMax(chr.getClient(), best));
            }
        }
        chr.equipChanged();
        chr.updateHpMp(chr.getCurrentMaxHp(), chr.getCurrentMaxMp());
    }

    private static boolean contains(int[] a, int v) {
        for (int x : a) {
            if (x == v) {
                return true;
            }
        }
        return false;
    }

    /** The highest-scoring wearable item among the shop's, 0 for none; the lowest id on a tie so every seeding picks the same. */
    private static int best(Character chr, Map<Integer, Integer> sold, IntPredicate kind, String... score) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        int bit = chr.getJob().getId() < 100 ? 0 : 1 << (chr.getJob().getId() / 100 - 1);
        int best = 0;
        int top = -1;
        for (int id : sold.keySet()) {
            Map<String, Integer> st = kind.test(id) ? ii.getEquipStats(id) : null;
            if (st == null || st.get("cash") != 0 || st.get("reqLevel") > chr.getLevel() || st.get("reqPOP") > 0
                    || st.get("reqSTR") > chr.getStr() || st.get("reqDEX") > chr.getDex() || st.get("reqINT") > chr.getInt() || st.get("reqLUK") > chr.getLuk()
                    || st.get("reqJob") != 0 && (st.get("reqJob") & bit) == 0) {
                continue;
            }
            int v = 0;
            for (String k : score) {
                v += st.getOrDefault(k, 0);
            }
            if (v > top || v == top && id < best) {
                top = v;
                best = id;
            }
        }
        return best;
    }

    private static void put(Character chr, int itemId, int slot) {
        if (itemId == 0) {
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
            List<BotShop.Option> options = new ArrayList<>();
            for (Map.Entry<Integer, Integer> e : sold.entrySet()) {
                StatEffect fx = e.getKey() / 10000 == 200 ? BotShop.effect(e.getKey()) : null;
                if (fx == null || (fx.getHp() > 0 || fx.getHpRate() > 0) != hp || (fx.getMp() > 0 || fx.getMpRate() > 0) == hp) {
                    continue;
                }
                long restore = hp ? Math.max(fx.getHp(), (long) (fx.getHpRate() * max / 100)) : Math.max(fx.getMp(), (long) (fx.getMpRate() * max / 100));
                options.add(new BotShop.Option(0, e.getKey(), e.getValue(), Math.min(restore, max)));
            }
            BotShop.Option best = BotShop.best(options);
            if (best != null) {
                short stack = ItemInformationProvider.getInstance().getSlotMax(chr.getClient(), best.itemId());
                InventoryManipulator.addById(chr.getClient(), best.itemId(), stack);
                cost += (long) best.price() * stack;
            }
        }
        return cost;
    }
}
