package server.bot;

import client.Character;
import net.server.channel.Channel;
import net.server.world.Party;
import net.server.world.World;
import server.TimerManager;
import server.maps.AbstractAnimatedMapObject;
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
        Point next = nextPoint(bot.getPosition(), owner.getPosition());
        if (next != null) {
            bot.setStance(next.x < bot.getPosition().x ? 3 : 2);
            ownerMap.movePlayer(bot, next);
        } else if (bot.getStance() < 4) {
            bot.setStance(bot.isFacingLeft() ? 5 : 4);
        } else {
            return;
        }
        ownerMap.broadcastMessage(bot, PacketCreator.movePlayer(bot.getId(), bot.getIdleMovement(),
                AbstractAnimatedMapObject.IDLE_MOVEMENT_PACKET_LENGTH), false);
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
