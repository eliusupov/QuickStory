package server.bot;

import client.Character;
import net.server.channel.Channel;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import net.server.world.Party;
import net.server.world.World;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import server.TimerManager;
import server.maps.MapleMap;
import tools.DatabaseConnection;
import tools.PacketCreator;

import java.awt.Point;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ScheduledFuture;

public final class Bot {
    public static final int BOT_CHAR_ID = 53;
    private static final int BOT_ACCOUNT_ID = 18;
    private static final int TICK_MS = 50;
    static final int DELAY_MS = 1000;

    /** One owner action; data is the raw movement packet body, null for a map change. */
    record Move(long at, int mapId, Point pos, int stance, byte[] data) {
    }

    private static final Queue<Move> queue = new ConcurrentLinkedQueue<>();
    private static volatile Character bot;
    private static volatile Character owner;
    private static ScheduledFuture<?> task;

    private Bot() {
    }

    /** Returns an error message, or null when the bot is up. */
    public static synchronized String spawn(Character chr) {
        if (bot != null) {
            return "The bot is already running.";
        }
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT loggedin FROM accounts WHERE id = ?")) {
            ps.setInt(1, BOT_ACCOUNT_ID);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || rs.getInt("loggedin") != 0) {
                    return "The bot's account is logged in (or missing).";
                }
            }

            BotClient bc = new BotClient(chr.getClient().getWorld(), chr.getClient().getChannel());
            bot = Character.loadCharFromDB(BOT_CHAR_ID, bc, true);
            queue.clear();
            owner = chr;
            bc.setPlayer(bot);
            Channel cserv = bc.getChannelServer();
            World wserv = bc.getWorldServer();
            cserv.addPlayer(bot);
            wserv.addPlayer(bot);
            bot.setEnteredChannelWorld();
            bot.changeMap(chr.getMap(), chr.getPosition());
            bot.setMapTransitionComplete();
            task = TimerManager.getInstance().register(Bot::tick, TICK_MS);
            return null;
        } catch (Exception e) {
            despawn();
            return "Bot spawn failed: " + e;
        }
    }

    public static synchronized void despawn() {
        if (task != null) {
            task.cancel(false);
        }
        if (bot != null) {
            bot.getClient().forceDisconnect();
        }
        bot = null;
        owner = null;
        task = null;
        queue.clear();
    }

    public static boolean isOwner(Character chr) {
        return chr == owner;
    }

    /** data is the movement bytes exactly as rebroadcast; the owner's position/stance are already updated. */
    public static void onOwnerMove(Character chr, byte[] data) {
        queue.add(new Move(System.currentTimeMillis(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), data));
    }

    public static void onMapChange(Character chr) {
        if (isOwner(chr)) {
            queue.add(new Move(System.currentTimeMillis(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), null));
        }
    }

    /** Auto-accepts the party invite the owner just sent. */
    public static void acceptPartyInvite(Character invited, int partyId) {
        InviteCoordinator.answerInvite(InviteType.PARTY, invited.getId(), partyId, true);
        Party.joinParty(invited, partyId, false);
    }

    static Move pollDue(Queue<Move> q, long now) {
        Move m = q.peek();
        return m != null && now - m.at() >= DELAY_MS ? q.poll() : null;
    }

    private static synchronized void tick() {
        if (bot == null) {
            return;
        }
        if (!bot.isLoggedin() || !owner.isLoggedin() || owner.getClient().getChannel() != bot.getClient().getChannel()) {
            despawn();
            return;
        }
        Move m;
        while ((m = pollDue(queue, System.currentTimeMillis())) != null) {
            if (m.data() == null) {
                bot.changeMap(bot.getClient().getChannelServer().getMapFactory().getMap(m.mapId()), m.pos());
                bot.setMapTransitionComplete();
            } else if (m.mapId() == bot.getMapId()) {
                bot.setStance(m.stance());
                MapleMap map = bot.getMap();
                map.movePlayer(bot, m.pos());
                map.broadcastMessage(bot, PacketCreator.movePlayer(bot.getId(),
                        new ByteBufInPacket(Unpooled.wrappedBuffer(m.data())), m.data().length), false);
            }
        }
    }
}
