package server.bot.life;

import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.bot.move.BotBody;
import server.bot.physics.BotPhysics;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.manipulator.InventoryManipulator;
import net.opcodes.SendOpcode;
import net.packet.Packet;
import net.server.channel.handlers.CancelChairHandler;
import net.server.channel.handlers.UseChairHandler;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import tools.PacketCreator;

/** A bot that owns a Relaxer sits on it: bots sit on it through the real chair handlers and stand up the real way. */
public final class BotChair {
    private static final int REST_SIT_PCT = 60; // share of bots that sit down to heal; the rest stand
    private static final UseChairHandler USE = new UseChairHandler();
    private static final CancelChairHandler CANCEL = new CancelChairHandler();
    private static final java.util.Map<Integer, Integer> RECOVERY = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<Integer, java.awt.Point> SEAT = new java.util.concurrent.ConcurrentHashMap<>(); // where each seated bot sat down

    private BotChair() {
    }

    static void sit(Character c) {
        int chair = favourite(c);
        if (c.getChair() < 0 && chair != 0 && caughtUp(c)) {
            USE.handlePacket(BotPackets.in(BotActs.useChair(chair)), c.getClient());
        }
    }

    public static void stand(Character c) {
        if (c.getChair() >= 0) {
            CANCEL.handlePacket(BotPackets.in(BotActs.cancelChair(-1)), c.getClient());
        }
    }

    /** showChair only tells the viewers which chair: their client (v84 0x9c0375) draws it, or takes it away, when his movement plays a type 11 fragment. A real client sends one at both changes, in the old stance, before the first fragment in the new one. */
    public static void changed(Character c, int chair) {
        if (chair < 1000000 || !(c.getClient() instanceof BotClient)) {
            return;
        }
        boolean sat = c.getChair() >= 0;
        java.awt.Point at = sat ? new java.awt.Point(c.getPosition()) : SEAT.remove(c.getId());
        if (sat) {
            SEAT.put(c.getId(), at);
        } else if (at == null) {
            at = c.getPosition();
        }
        server.maps.Foothold floor = c.getMap().getFootholds() == null ? null : c.getMap().getFootholds().findBelow(new java.awt.Point(at.x, at.y - 3));
        int fh = floor == null ? 0 : floor.getId(), left = c.getStance() & 1, sit = 20 + left, up = 4 + left;
        byte[] move = BotBody.encode(java.util.List.of(new int[]{11, at.x, at.y, 0, 0, fh, sat ? up : sit, 0, 0},
                new int[]{0, at.x, at.y, 0, 0, fh, sat ? sit : up, BotPhysics.TICK_MS, 0}));
        c.getMap().broadcastMessage(c, PacketCreator.movePlayer(c.getId(), BotPackets.in(move), move.length), false);
        Bot b = BotRoster.BOTS.get(c.getId());
        if (b != null) {
            long seen = b.body == null ? BotClock.now() + BotBody.QUEUE_MS : b.body.queued(BotPhysics.TICK_MS);
            b.chairGoneAt = sat ? b.chairGoneAt : seen;
        }
    }

    /** He may not swing yet: still seated (he stands now), or the viewers' queue has not played his standing up. */
    public static boolean holds(Bot b) {
        if (b.bot.getChair() >= 1000000) {
            stand(b.bot);
        }
        return BotClock.now() < b.chairGoneAt;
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

    /** His favourite chair: the one worth most on the market (an impulse buy over the Relaxer), 0 for none. */
    public static int favourite(Character c) {
        int best = 0;
        long most = -1;
        for (client.inventory.Item it : c.getInventory(InventoryType.SETUP).list()) {
            int id = it.getItemId();
            if (id / 10000 == 301) {
                long v = server.bot.shop.BotPrices.fair(it);
                if (v > most) {
                    best = id;
                    most = v;
                }
            }
        }
        return best;
    }

    /** HP a tick while he sits on his chair (its recoveryHP in Item.wz, in place of the standing amount); 0 when he is not on one. */
    public static int recovery(Character c) {
        int chair = c.getChair();
        if (chair / 10000 != 301) {
            return 0;
        }
        return RECOVERY.computeIfAbsent(chair, id -> DataTool.getInt("0" + id + "/info/recoveryHP", DataProviderFactory.getDataProvider(WZFiles.ITEM).getData("Install/0301.img"), 0));
    }
}
