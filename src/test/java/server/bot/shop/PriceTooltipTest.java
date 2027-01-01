package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PriceTooltipTest {
    @Test
    void shortMesos() {
        assertEquals("950", PriceTooltip.mesos(950));
        assertEquals("1.5k", PriceTooltip.mesos(1_499));
        assertEquals("50k", PriceTooltip.mesos(50_000));
        assertEquals("123k", PriceTooltip.mesos(123_456));
        assertEquals("1m", PriceTooltip.mesos(999_999));
        assertEquals("12.5m", PriceTooltip.mesos(12_480_000));
        assertEquals("1.5b", PriceTooltip.mesos(1_500_000_000L));
    }

    @Test
    void copyKeyMatchesTheClientHash() { // 32-bit FNV-1a, the same in tools/price-tooltip
        assertEquals(1093974683, PriceTooltip.key(1302000, 7, 0, -1, 2, 0, 0, 0, 0, 48, 52, 0, 0, 0, 0, 0, 0, 0));
    }

    /** owner (2027-01-01): a scrolled copy in the shop he is looking into gets its own price line, as the copies he holds do. */
    @Test
    void theCopiesInTheShopHeLooksIntoArePricedToo() {
        client.inventory.Item mine = new client.inventory.Item(1302000, (short) 1, (short) 1), listed = new client.inventory.Item(1432012, (short) 0, (short) 1);
        client.inventory.Inventory worn = mock(client.inventory.Inventory.class), bag = mock(client.inventory.Inventory.class);
        when(worn.list()).thenReturn(java.util.List.of());
        when(bag.list()).thenReturn(java.util.List.of(mine));
        client.Character chr = mock(client.Character.class);
        when(chr.getInventory(client.inventory.InventoryType.EQUIPPED)).thenReturn(worn);
        when(chr.getInventory(client.inventory.InventoryType.EQUIP)).thenReturn(bag);
        assertEquals(java.util.List.of(mine), PriceTooltip.shown(chr));
        server.maps.PlayerShop shop = mock(server.maps.PlayerShop.class);
        when(shop.getItems()).thenReturn(java.util.List.of(new server.maps.PlayerShopItem(listed, (short) 1, 4_700_000)));
        when(chr.getPlayerShop()).thenReturn(shop);
        assertEquals(java.util.List.of(mine, listed), PriceTooltip.shown(chr));
    }

    @Test
    void bands() {
        assertEquals("50k-100k", PriceTooltip.band(50_000, 100_000));
        assertEquals("1m-1.5m", PriceTooltip.band(1_000_000, 1_500_000));
        assertEquals("1m", PriceTooltip.band(1_000_000, 1_020_000));
    }
}
