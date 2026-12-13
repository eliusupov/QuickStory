package server.partyquest;

import client.Character;
import scripting.AbstractPlayerInteraction;
import server.ItemInformationProvider;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Tory's prize at the end of Henesys PQ (owner's pool, what a level 10-20 player wants): a Rice Cake toward the hat every time, and one roll:
 * potions 40%, 5,000 mesos 30%, a level 10-20 equip of his class that monsters drop 22%, a classic 60% armour scroll 8%.
 */
public final class HenesysPqReward {
    static final int RICE_CAKE = 4001158; // 20 trade for Tory's hat
    static final int POTIONS = 40, MESOS = 30, GEAR = 22; // the rest: a scroll
    static final int POTION_QTY = 30, ORANGE = 2000001, BLUE = 2000003, MESO_PRIZE = 5000;
    static final int GEAR_MIN_LEVEL = 10, GEAR_MAX_LEVEL = 20;
    /** 60% scrolls: helmet DEF, earring INT, topwear DEF, overall DEX, bottomwear DEF, shoes DEX / jump / speed, gloves DEX. */
    static final int[] SCROLLS = {2040001, 2040301, 2040401, 2040501, 2040601, 2040701, 2040704, 2040707, 2040801};

    private static volatile List<Integer> dropped; // equips some monster drops
    private static final Map<Integer, List<Integer>> GEAR_BY_CLASS = new ConcurrentHashMap<>();

    private HenesysPqReward() {
    }

    enum Kind { POTIONS, MESOS, GEAR, SCROLL }

    static Kind roll(Random rnd) {
        int r = rnd.nextInt(100);
        return r < POTIONS ? Kind.POTIONS : r < POTIONS + MESOS ? Kind.MESOS : r < POTIONS + MESOS + GEAR ? Kind.GEAR : Kind.SCROLL;
    }

    /** The reqJob bit of his class (0: Beginner, who wears what every class wears). */
    static int classBit(int job) {
        int branch = job / 100 % 10;
        return branch == 0 ? 0 : 1 << (branch - 1);
    }

    /** Monster-dropped equips of level 10-20 for this class (reqJob bit; 0 = gear any class wears), no cash items. */
    static List<Integer> gear(int bit, List<Integer> pool, ItemInformationProvider ii) {
        List<Integer> out = new ArrayList<>();
        for (int id : pool) {
            Integer req = ii.getEquipStats(id) == null ? null : ii.getEquipStats(id).get("reqJob");
            int lv = ii.getEquipLevelReq(id);
            if (req != null && !ii.isCash(id) && lv >= GEAR_MIN_LEVEL && lv <= GEAR_MAX_LEVEL && (bit == 0 ? req == 0 : req > 0 && (req & bit) != 0)) {
                out.add(id);
            }
        }
        return out;
    }

    private static List<Integer> dropped() {
        List<Integer> d = dropped;
        if (d == null) {
            d = new ArrayList<>();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT DISTINCT itemid FROM drop_data WHERE itemid BETWEEN 1000000 AND 1999999");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    d.add(rs.getInt(1));
                }
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
            dropped = d;
        }
        return d;
    }

    /** False when his inventory has no room (Tory asks him to make room). */
    public static boolean give(Character c) {
        Random rnd = ThreadLocalRandom.current();
        AbstractPlayerInteraction api = c.getAbstractPlayerInteraction();
        Kind k = roll(rnd);
        int item = 0, qty = 1;
        switch (k) {
            case POTIONS -> {
                item = c.getJob().getId() / 100 % 10 == 2 ? BLUE : ORANGE;
                qty = POTION_QTY;
            }
            case GEAR -> {
                List<Integer> g = GEAR_BY_CLASS.computeIfAbsent(classBit(c.getJob().getId()), bit -> gear(bit, dropped(), ItemInformationProvider.getInstance()));
                item = g.isEmpty() ? SCROLLS[rnd.nextInt(SCROLLS.length)] : g.get(rnd.nextInt(g.size()));
            }
            case SCROLL -> item = SCROLLS[rnd.nextInt(SCROLLS.length)];
            default -> { }
        }
        if (!api.canHold(RICE_CAKE) || item != 0 && !api.canHold(item, qty)) {
            return false;
        }
        api.gainItem(RICE_CAKE, (short) 1);
        if (item != 0) {
            api.gainItem(item, (short) qty);
        } else {
            c.gainMeso(MESO_PRIZE, true);
        }
        return true;
    }
}
