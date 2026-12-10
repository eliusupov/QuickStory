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

/** Items bots may want, advertise, buy or list: not owner-removed drops (ItemConstants.ITEMS_TO_FILTER_OUT) unless an NPC shop still sells them, and no DEF-only scroll. */
public final class BotItems {
    private static final String[] USEFUL = {"STR", "DEX", "INT", "LUK", "PAD", "MAD", "ACC", "EVA", "MHP", "MMP", "Speed", "Jump"};
    private static volatile Set<Integer> sold;

    private BotItems() {
    }

    public static boolean exists(int itemId) {
        return (!ItemConstants.ITEMS_TO_FILTER_OUT.contains(itemId) || sold().contains(itemId)) && !defScroll(itemId);
    }

    static void sold(Set<Integer> ids) {
        sold = ids;
    }

    private static boolean defScroll(int itemId) {
        if (itemId / 10000 != 204) {
            return false;
        }
        Map<String, Integer> m = ItemInformationProvider.getInstance().getEquipStats(itemId);
        if (m == null || m.getOrDefault("PDD", 0) + m.getOrDefault("MDD", 0) <= 0) {
            return false;
        }
        for (String k : USEFUL) {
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
