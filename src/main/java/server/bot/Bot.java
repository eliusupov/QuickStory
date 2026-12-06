package server.bot;

import client.Character;
import net.server.channel.Channel;
import net.server.world.Party;
import net.server.world.World;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import net.packet.ByteBufOutPacket;
import net.packet.InPacket;
import net.packet.OutPacket;
import server.TimerManager;
import server.maps.Foothold;
import server.maps.MapleMap;
import tools.DatabaseConnection;
import tools.PacketCreator;

import java.awt.Point;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.ScheduledFuture;

public final class Bot {
    public static final int BOT_CHAR_ID = 53;
    private static final int BOT_ACCOUNT_ID = 18;
    private static final int TICK_MS = 200;
    static final int FOLLOW_DISTANCE = 80;
    static final int STEP = 40;
    static final int MAX_WALK_DY = 100;
    private static final int MOVEMENT_LENGTH = 15;

    private static Character bot;
    private static Character owner;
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
            owner = chr;
            bc.setPlayer(bot);
            Channel cserv = bc.getChannelServer();
            World wserv = bc.getWorldServer();
            cserv.addPlayer(bot);
            wserv.addPlayer(bot);
            bot.setEnteredChannelWorld();
            bot.leaveParty();
            bot.changeMap(chr.getMap(), chr.getPosition());
            bot.setMapTransitionComplete();

            Party party = chr.getParty();
            if (party == null && Party.createParty(chr, true)) {
                party = chr.getParty();
            }
            if (party == null || !Party.joinParty(bot, party.getId(), true)) {
                despawn();
                return "Could not join your party.";
            }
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
            bot.leaveParty();
            bot.getClient().forceDisconnect();
        }
        bot = null;
        owner = null;
        task = null;
    }

    private static synchronized void tick() {
        if (bot == null) {
            return;
        }
        if (!bot.isLoggedin() || !owner.isLoggedin() || owner.getClient().getChannel() != bot.getClient().getChannel()) {
            despawn();
            return;
        }
        MapleMap ownerMap = owner.getMap();
        if (ownerMap == null) {
            return;
        }
        if (bot.getMapId() != owner.getMapId()) {
            bot.changeMap(ownerMap, owner.getPosition());
            bot.setMapTransitionComplete();
            return;
        }
        Point cur = bot.getPosition();
        Point next = nextPoint(cur, owner.getPosition());
        int vx = 0;
        int duration = 0;
        if (next != null) {
            boolean walk = Math.abs(next.x - cur.x) <= STEP && Math.abs(next.y - cur.y) <= MAX_WALK_DY;
            if (walk) {
                vx = (next.x - cur.x) * 1000 / TICK_MS;
                duration = TICK_MS;
            }
            bot.setStance(next.x < cur.x ? 3 : 2);
        } else if (bot.getStance() < 4) {
            next = new Point(cur);
            bot.setStance(bot.isFacingLeft() ? 5 : 4);
        } else {
            return;
        }
        int fh = ground(ownerMap, next);
        ownerMap.movePlayer(bot, next);
        ownerMap.broadcastMessage(bot, PacketCreator.movePlayer(bot.getId(), movement(next, vx, fh, bot.getStance(), duration),
                MOVEMENT_LENGTH), false);
    }

    /** Puts p on the foothold under it; returns that foothold id, or 0 (in the air) if none. */
    private static int ground(MapleMap map, Point p) {
        Foothold fh = map.getFootholds().findBelow(new Point(p.x, p.y - 30));
        if (fh == null) {
            return 0;
        }
        p.y = fh.getX1() == fh.getX2() ? fh.getY1()
                : fh.getY1() + (fh.getY2() - fh.getY1()) * (p.x - fh.getX1()) / (fh.getX2() - fh.getX1());
        return fh.getId();
    }

    /** One absolute-movement fragment, same layout as AbstractAnimatedMapObject's idle packet. */
    private static InPacket movement(Point p, int vx, int fh, int stance, int duration) {
        OutPacket out = new ByteBufOutPacket();
        out.writeByte(1);
        out.writeByte(0);
        out.writeShort(p.x);
        out.writeShort(p.y);
        out.writeShort(vx);
        out.writeShort(0);
        out.writeShort(fh);
        out.writeByte(stance);
        out.writeShort(duration);
        return new ByteBufInPacket(Unpooled.wrappedBuffer(out.getBytes()));
    }

    /** Next bot position, or null to stay. A gap too tall to walk snaps onto the owner. */
    static Point nextPoint(Point from, Point to) {
        int dx = to.x - from.x;
        int dy = to.y - from.y;
        if (Math.abs(dy) > MAX_WALK_DY) {
            return new Point(to);
        }
        if (Math.abs(dx) <= FOLLOW_DISTANCE) {
            return null;
        }
        int step = Math.min(STEP, Math.abs(dx) - FOLLOW_DISTANCE / 2);
        return new Point(from.x + Integer.signum(dx) * step, from.y + Math.round((float) dy * step / Math.abs(dx)));
    }
}
