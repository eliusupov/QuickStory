package server.bot.life;

import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClient;
import server.bot.BotPackets;
import server.bot.BotRoster;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.manipulator.InventoryManipulator;
import constants.id.ItemId;
import net.opcodes.SendOpcode;
import net.packet.Packet;
import net.server.channel.handlers.CancelChairHandler;
import net.server.channel.handlers.UseChairHandler;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

/** A bot that owns a Relaxer sits on it: bots sit on it through the real chair handlers and stand up the real way. */
public final class BotChair {
    private static final int REST_SIT_PCT = 60; // share of bots that sit down to heal; the rest stand
    private static final UseChairHandler USE = new UseChairHandler();
    private static final CancelChairHandler CANCEL = new CancelChairHandler();
    private static int recoveryHp = -1;
    private static final java.util.Map<Integer, java.awt.Point> SEAT = new java.util.concurrent.ConcurrentHashMap<>(); // where each seated bot sat down

    private BotChair() {
    }

    static void sit(Character c) {
        if (c.getChair() < 0 && c.getInventory(InventoryType.SETUP).findById(ItemId.RELAXER) != null && caughtUp(c)) {
            USE.handlePacket(BotPackets.in(BotActs.useChair(ItemId.RELAXER)), c.getClient());
            SEAT.put(c.getId(), new java.awt.Point(c.getPosition()));
        }
    }

    public static void stand(Character c) {
        if (c.getChair() >= 0) {
            CANCEL.handlePacket(BotPackets.in(BotActs.cancelChair(-1)), c.getClient());
        }
    }

    /** A swing, cast or hit a bot sits through is a stance away from sit: the client stands him first, so the viewers' chair goes before it (MapleMap calls this ahead of every broadcast he is the source of). */
    public static void beforeBroadcast(Character c, Packet p) {
        if (c.getChair() >= 0 && c.getClient() instanceof BotClient) {
            byte[] b = p.getBytes();
            int op = b[0] & 0xFF | (b[1] & 0xFF) << 8;
            if (op == SendOpcode.CLOSE_RANGE_ATTACK.getValue() || op == SendOpcode.RANGED_ATTACK.getValue() || op == SendOpcode.MAGIC_ATTACK.getValue()
                    || op == SendOpcode.ENERGY_ATTACK.getValue() || op == SendOpcode.SKILL_EFFECT.getValue() || op == SendOpcode.DAMAGE_PLAYER.getValue()
                    || op == SendOpcode.MOVE_PLAYER.getValue() && moved(c)) { // owner: any walk off his seat, whatever moved him: the client cancels its chair before it moves
                stand(c);
            }
        }
    }

    private static boolean moved(Character c) {
        java.awt.Point seat = SEAT.get(c.getId());
        return seat != null && seat.distanceSq(c.getPosition()) > 4;
    }

    /** The chair shows on viewers at once but they play his walking about half a second late: he sits only once they have seen him stop, standing on a floor with no walk left to do. */
    static boolean caughtUp(Character c) {
        Bot b = BotRoster.BOTS.get(c.getId());
        if (b == null || b.body == null) {
            return true;
        }
        if (b.body.busy()) { // in the air or on a rope
            return false;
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
