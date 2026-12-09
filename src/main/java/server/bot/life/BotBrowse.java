package server.bot.life;

import client.Character;
import client.inventory.Equip;
import client.inventory.Item;
import net.server.channel.handlers.PlayerInteractionHandler;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.shop.BotSupply;
import server.maps.HiredMerchant;
import server.maps.MapObject;
import server.maps.MapleMap;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.util.ArrayList;
import java.util.List;

/** Buying at Free Market stalls. */
final class BotBrowse {
    private static final PlayerInteractionHandler SHOP = new PlayerInteractionHandler();

    private BotBrowse() {
    }

    /** He looks over the room's open shops (bots' and players') and buys the first equip that is a real upgrade within his gear budget, through the shop handler. */
    static void browse(Bot b, Character c, MapleMap map) {
        if (c.getPlayerShop() != null || c.getHiredMerchant() != null || c.getTrade() != null) {
            return;
        }
        for (MapObject o : map.getMapObjectsInRange(c.getPosition(), Double.MAX_VALUE, BotStall.STALLS)) {
            List<PlayerShopItem> stock = o instanceof PlayerShop s && s.isOpen() && !s.isOwner(c) ? s.getItems()
                    : o instanceof HiredMerchant m && m.isOpen() && !m.isOwner(c) ? m.getItems() : List.of();
            List<Item> items = new ArrayList<>();
            List<Long> prices = new ArrayList<>();
            List<Integer> index = new ArrayList<>();
            for (int i = 0; i < stock.size(); i++) {
                PlayerShopItem it = stock.get(i);
                if (it.isExist() && it.getBundles() > 0 && it.getItem() instanceof Equip) {
                    items.add(it.getItem());
                    prices.add((long) it.getPrice());
                    index.add(i);
                }
            }
            int k = items.isEmpty() ? -1 : b.shopper.upgrade(c, items, prices);
            for (int i = 0; k < 0 && i < stock.size(); i++) { // a claw user also looks for stars
                PlayerShopItem it = stock.get(i);
                if (it.isExist() && it.getBundles() > 0 && BotSupply.fairStar(c, it.getItem(), it.getPrice())) {
                    items.add(it.getItem());
                    index.add(i);
                    k = items.size() - 1;
                }
            }
            if (k < 0) {
                continue;
            }
            long before = c.getMeso();
            SHOP.handlePacket(BotPackets.in(BotActs.shopVisit(o.getObjectId())), c.getClient());
            if (c.getPlayerShop() != null || c.getHiredMerchant() != null) {
                SHOP.handlePacket(BotPackets.in(BotActs.shopBuyItem(index.get(k), (short) 1)), c.getClient());
                SHOP.handlePacket(BotPackets.in(BotActs.miniRoomExit()), c.getClient());
            }
            if (c.getMeso() < before) {
                BotEvents.emit(c, BotEvents.Kind.BUY, items.get(k).getItemId(), 1, (int) (before - c.getMeso()), 0);
                return;
            }
        }
    }
}
