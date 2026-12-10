package server.bot.shop;

import constants.inventory.ItemConstants;

/** Items the owner removed from his game (ItemConstants.ITEMS_TO_FILTER_OUT): bots never want, advertise, buy or list them. */
public final class BotItems {
    private BotItems() {
    }

    public static boolean exists(int itemId) {
        return !ItemConstants.ITEMS_TO_FILTER_OUT.contains(itemId);
    }
}
