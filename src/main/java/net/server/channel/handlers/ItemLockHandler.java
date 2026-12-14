package net.server.channel.handlers;

import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import net.AbstractPacketHandler;
import net.packet.InPacket;

/**
 * Right-click lock from the QuickStory client edit (tools/item-lock-sellall): toggles the item's LOCK flag,
 * which the v84 client draws as a padlock and Sell All skips.
 */
public final class ItemLockHandler extends AbstractPacketHandler {
    @Override
    public void handlePacket(InPacket p, Client c) {
        InventoryType type = InventoryType.getByType(p.readByte());
        short slot = p.readShort();
        if (type == null) {
            return;
        }
        Item item = c.getPlayer().getInventory(type).getItem(slot);
        if (item == null) {
            return;
        }
        boolean locked = (item.getFlag() & ItemConstants.LOCK) != 0;
        // a timed item expiring while locked is made permanent by the expiry check (Character), so only unlock those
        if (!locked && item.getExpiration() != -1) {
            return;
        }
        item.setFlag((short) (item.getFlag() ^ ItemConstants.LOCK));
        c.getPlayer().forceUpdateItem(item);
    }
}
