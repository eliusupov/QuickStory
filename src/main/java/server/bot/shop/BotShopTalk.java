package server.bot.shop;

import client.Character;
import server.maps.PlayerShop;

/** A real player's own shop chat, heard by the bots inside it. */
public final class BotShopTalk {
    private BotShopTalk() {
    }

    /** The owner's line in his own shop. */
    public static void ownerSaid(PlayerShop shop, Character owner, String text) {
    }
}
