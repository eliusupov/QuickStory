package client.inventory;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;
import tools.Pair;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ItemFactorySaveTest {
    private static ResultSet keys(int... ks) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        Integer[] vals = new Integer[ks.length];
        for (int i = 0; i < ks.length; i++) {
            vals[i] = ks[i];
        }
        if (ks.length == 0) {
            when(rs.next()).thenReturn(false);
        } else {
            Boolean[] nexts = new Boolean[ks.length + 1];
            for (int i = 0; i < ks.length; i++) {
                nexts[i] = true;
            }
            nexts[ks.length] = false;
            when(rs.next()).thenReturn(nexts[0], java.util.Arrays.copyOfRange(nexts, 1, nexts.length));
            when(rs.getInt(1)).thenReturn(vals[0], java.util.Arrays.copyOfRange(vals, 1, vals.length));
        }
        return rs;
    }

    private static PreparedStatement psWithKeys(int... ks) throws SQLException {
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = keys(ks);
        when(ps.getGeneratedKeys()).thenReturn(rs);
        return ps;
    }

    @Test
    void keysInRowOrderPass() throws SQLException {
        assertEquals(List.of(10, 11, 12), ItemFactory.orderedKeys(psWithKeys(10, 11, 12), 3));
    }

    @Test
    void wrongCountOrOrderIsRejected() throws SQLException {
        assertNull(ItemFactory.orderedKeys(psWithKeys(10, 11), 3));
        assertNull(ItemFactory.orderedKeys(psWithKeys(10, 11, 12, 13), 3));
        assertNull(ItemFactory.orderedKeys(psWithKeys(10, 12, 11), 3));
        assertNull(ItemFactory.orderedKeys(psWithKeys(10, 10, 11), 3));
    }

    private static Equip equip(int itemId, int str) {
        Equip e = mock(Equip.class);
        when(e.getItemId()).thenReturn(itemId);
        when(e.getStr()).thenReturn((short) str);
        return e;
    }

    private static List<Pair<Item, InventoryType>> items() {
        Item use = new Item(2000000, (short) 1, (short) 10);
        return List.of(new Pair<>(equip(1302000, 5), InventoryType.EQUIPPED), new Pair<>(use, InventoryType.USE), new Pair<>(equip(1002000, 9), InventoryType.EQUIP));
    }

    private static Connection con(PreparedStatement delete, PreparedStatement item, PreparedStatement equip) throws SQLException {
        Connection con = mock(Connection.class);
        when(con.prepareStatement(anyString())).thenAnswer(i -> {
            String sql = i.getArgument(0);
            return sql.startsWith("DELETE") ? delete : equip;
        });
        when(con.prepareStatement(anyString(), eq(Statement.RETURN_GENERATED_KEYS))).thenReturn(item);
        return con;
    }

    @Test
    void equipStatsGoToTheirOwnItemKey() throws SQLException {
        PreparedStatement delete = mock(PreparedStatement.class);
        PreparedStatement item = psWithKeys(100, 101, 102);
        PreparedStatement equip = mock(PreparedStatement.class);
        ItemFactory.INVENTORY.saveItems(items(), 7, con(delete, item, equip));

        verify(item, times(3)).addBatch();
        verify(item).executeBatch();
        InOrder o = Mockito.inOrder(equip);
        o.verify(equip).setInt(1, 100);
        o.verify(equip).setInt(2, 0);
        o.verify(equip).setInt(3, 0);
        o.verify(equip).setInt(4, 5);
        o.verify(equip).addBatch();
        o.verify(equip).setInt(1, 102);
        o.verify(equip, Mockito.atLeastOnce()).setInt(eq(4), eq(9));
        o.verify(equip).addBatch();
        verify(equip).executeBatch();
        verify(delete, times(1)).executeUpdate();
    }

    @Test
    void badKeysDeleteAndFallBackToOneByOne() throws SQLException {
        PreparedStatement delete = mock(PreparedStatement.class);
        PreparedStatement item = mock(PreparedStatement.class);
        ResultSet bad = keys(100, 99, 102);
        ResultSet k0 = keys(200);
        ResultSet k1 = keys(201);
        ResultSet k2 = keys(202);
        when(item.getGeneratedKeys()).thenReturn(bad, k0, k1, k2);
        PreparedStatement equip = mock(PreparedStatement.class);
        ItemFactory.INVENTORY.saveItems(items(), 7, con(delete, item, equip));

        verify(delete, times(2)).executeUpdate();
        verify(item, times(3)).executeUpdate();
        verify(equip, times(2)).executeUpdate();
        verify(equip).setInt(1, 200);
        verify(equip).setInt(1, 201);
        verify(equip, never()).setInt(1, 100);
        verify(equip, never()).executeBatch();
    }

    @Test
    void noItemsOnlyDeletes() throws SQLException {
        PreparedStatement delete = mock(PreparedStatement.class);
        PreparedStatement item = mock(PreparedStatement.class);
        ItemFactory.INVENTORY.saveItems(List.of(), 7, con(delete, item, mock(PreparedStatement.class)));
        verify(delete).executeUpdate();
        verify(item, never()).addBatch();
    }
}
