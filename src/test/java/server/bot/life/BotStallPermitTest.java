package server.bot.life;

import client.Character;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.Test;
import server.maps.PlayerShop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A bot opens a personal store with the best permit he owns, upgraded before regular, and never a hired merchant (5030000 and up, no one at the stall). */
class BotStallPermitTest {
    static final int REGULAR = 5140000, PINK_VIP = 5140002, HIRED = 5030000;

    private static Character holding(int... ids) {
        Inventory cash = new Inventory(null, InventoryType.CASH, (byte) 96);
        for (int id : ids) {
            cash.addItem(new Item(id, (short) 0, (short) 1));
        }
        Character c = mock(Character.class);
        when(c.getInventory(InventoryType.CASH)).thenReturn(cash);
        return c;
    }

    @Test
    void anUpgradedPermitBeatsTheRegularOne() {
        assertEquals(PINK_VIP, BotStall.permit(holding(REGULAR, PINK_VIP)).getItemId());
        assertEquals(REGULAR, BotStall.permit(holding(REGULAR)).getItemId());
        assertTrue(PlayerShop.slots(PINK_VIP) > PlayerShop.slots(REGULAR), "more slots");
    }

    @Test
    void slotsFollowTheV84PermitText() {
        // v84 String.wz Cash.img: 5140000 "Can sell up to 16 items at once", 5140006 Holiday "up to 24 items at once"
        assertEquals(16, PlayerShop.slots(REGULAR));
        assertEquals(24, PlayerShop.slots(5140006));
    }

    @Test
    void aHiredMerchantPermitIsNeverUsed() {
        assertNull(BotStall.permit(holding(HIRED)));
        assertEquals(REGULAR, BotStall.permit(holding(HIRED, REGULAR)).getItemId());
    }
}
