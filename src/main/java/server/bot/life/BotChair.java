package server.bot.life;

import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotPackets;
import server.bot.BotRoster;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.manipulator.InventoryManipulator;
import constants.id.ItemId;
import net.server.channel.handlers.CancelChairHandler;
import net.server.channel.handlers.UseChairHandler;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

/** The Relaxer every player starts with: bots sit on it through the real chair handlers and stand up the real way. */
public final class BotChair {
    private static final int REST_SIT_PCT = 60; // share of bots that sit down to heal; the rest stand
    private static final UseChairHandler USE = new UseChairHandler();
    private static final CancelChairHandler CANCEL = new CancelChairHandler();
    private static int recoveryHp = -1;

    private BotChair() {
    }

    public static void give(Character c) {
        if (c.getInventory(InventoryType.SETUP).findById(ItemId.RELAXER) == null) {
            InventoryManipulator.addById(c.getClient(), ItemId.RELAXER, (short) 1);
        }
    }

    static void sit(Character c) {
        if (c.getChair() < 0 && c.getInventory(InventoryType.SETUP).findById(ItemId.RELAXER) != null && caughtUp(c)) {
            USE.handlePacket(BotPackets.in(BotActs.useChair(ItemId.RELAXER)), c.getClient());
        }
    }

    public static void stand(Character c) {
        if (c.getChair() >= 0) {
            CANCEL.handlePacket(BotPackets.in(BotActs.cancelChair(-1)), c.getClient());
        }
    }

    /** The chair shows on viewers at once but they play his walking about half a second late: he sits only once they have seen him stop. */
    static boolean caughtUp(Character c) {
        Bot b = BotRoster.BOTS.get(c.getId());
        if (b == null || b.body == null) {
            return true;
        }
        b.move.flush();
        return b.body.viewersCaughtUp();
    }

    /** Resting to heal: some bots sit, by their own habit. */
    public static void rest(Character c) {
        if (Math.floorMod(c.getId() * 31, 100) < REST_SIT_PCT) {
            sit(c);
        }
    }

    /** HP a tick while he sits on the Relaxer (its recoveryHP in Item.wz, in place of the standing amount); 0 when he is not on it. */
    public static int recovery(Character c) {
        if (c.getChair() != ItemId.RELAXER) {
            return 0;
        }
        if (recoveryHp < 0) {
            recoveryHp = DataTool.getInt("0" + ItemId.RELAXER + "/info/recoveryHP", DataProviderFactory.getDataProvider(WZFiles.ITEM).getData("Install/0301.img"), 0);
        }
        return recoveryHp;
    }
}
