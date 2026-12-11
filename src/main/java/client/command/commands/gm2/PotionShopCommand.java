package client.command.commands.gm2;

import client.Client;
import client.command.Command;
import server.Shop;
import server.ShopFactory;

public class PotionShopCommand extends Command {
    static final int POTION_SHOP_ID = 9000070;

    {
        setDescription("Usage: !potionshop (opens the potion shop).");
    }

    @Override
    public void execute(Client c, String[] params) {
        Shop shop = ShopFactory.getInstance().getShop(POTION_SHOP_ID);
        if (shop == null) {
            c.getPlayer().dropMessage(5, "The potion shop is unavailable.");
        } else {
            shop.sendShop(c);
        }
    }
}
