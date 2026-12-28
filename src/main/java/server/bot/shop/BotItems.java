package server.bot.shop;

import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Items bots may want, advertise, buy or list: not owner-removed drops (ItemConstants.ITEMS_TO_FILTER_OUT) unless an NPC shop still sells them, and no scroll that gives only DEF, HP or MP. */
public final class BotItems {
    private static volatile Set<Integer> sold;
    private static final Map<Integer, Boolean> DEF_SCROLL = new ConcurrentHashMap<>();

    private BotItems() {
    }

    public static boolean exists(int itemId) {
        return (!ItemConstants.ITEMS_TO_FILTER_OUT.contains(itemId) || sold().contains(itemId)) && !DEF_SCROLL.computeIfAbsent(itemId, BotItems::defScroll);
    }

    static void sold(Set<Integer> ids) {
        sold = ids;
    }

    /** owner: stats are only about damage; DEF, HP, MP, avoid, speed and jump count zero in every value (Item.wz stat names). Accuracy lands hits, so it counts. */
    public static boolean useless(String stat) {
        return switch (stat) {
            case "PDD", "MDD", "MHP", "MMP", "EVA", "Speed", "Jump" -> true;
            default -> false;
        };
    }

    static boolean defScroll(int itemId) {
        if (itemId / 10000 != 204) {
            return false;
        }
        Map<String, Integer> m = ItemInformationProvider.getInstance().getEquipStats(itemId);
        if (m == null) {
            return false;
        }
        boolean any = false;
        for (String k : new String[]{"PDD", "MDD", "MHP", "MMP"}) {
            any |= m.getOrDefault(k, 0) > 0;
        }
        if (!any) {
            return false;
        }
        for (String k : new String[]{"STR", "DEX", "INT", "LUK", "PAD", "MAD", "ACC", "EVA", "Speed", "Jump"}) {
            if (m.getOrDefault(k, 0) > 0) {
                return false;
            }
        }
        return true;
    }

    private static Set<Integer> sold() {
        Set<Integer> s = sold;
        if (s == null) {
            s = new HashSet<>();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT DISTINCT itemid FROM shopitems WHERE price > 1");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    s.add(rs.getInt(1));
                }
            } catch (SQLException | IllegalStateException e) {
                return Set.of();
            }
            sold = s;
        }
        return s;
    }
}
