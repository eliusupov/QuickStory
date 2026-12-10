package server.bot.party;

import client.Character;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import server.bot.Bot;
import server.bot.life.BotChair;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.maps.MapleMap;
import tools.PacketCreator;

import java.awt.Point;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Replays the leader's moves and map changes, a second late. */
public final class BotFollow {
    public static final int DELAY_MS = 1000;
    public static final int REPLAY_QUIET_MS = 300; // after a replayed leader move the body stays out of the way

    private final Bot b;
    public final Queue<Move> queue = new ConcurrentLinkedQueue<>();
    public long replayAt;

    /** One leader action; data is the raw movement packet body, null for a map change. */
    public record Move(long at, int mapId, Point pos, int stance, byte[] data) {
    }

    public BotFollow(Bot b) {
        this.b = b;
    }

    public void followMapChange(Character chr) {
        queue.add(new Move(BotClock.now(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), null));
    }

    static Move pollDue(Queue<Move> q, long now) {
        Move m = q.peek();
        return m != null && now - m.at() >= DELAY_MS ? q.poll() : null;
    }

    /** Copies the leader's walking that is due. */
    public void replay(MapleMap map, long now) {
        Move m;
        while ((m = pollDue(queue, now)) != null) {
            if (m.data() != null && m.mapId() == b.bot.getMapId()) {
                replayAt = now;
                BotChair.stand(b.bot);
                b.bot.setStance(m.stance());
                map.movePlayer(b.bot, m.pos());
                map.broadcastMessage(b.bot, PacketCreator.movePlayer(b.bot.getId(),
                        new ByteBufInPacket(Unpooled.wrappedBuffer(m.data())), m.data().length), false);
            }
        }
    }

    /** The newest owner map change that is due, dropping it and every older move; null when none. */
    public static Move dueMapChange(Queue<Move> q, long now) {
        Move last = null;
        for (Move m : q) {
            if (m.data() == null && now - m.at() >= DELAY_MS) {
                last = m;
            }
        }
        if (last != null) {
            Move cut = last;
            q.removeIf(m -> m.at() <= cut.at());
        }
        return last;
    }

    /** Like a party member the bot goes where the owner went, whatever else he is doing (farm spot, return trip); only `stay` keeps him. */
    public boolean followMap(Character lead, long now) {
        Move m = dueMapChange(queue, now);
        if (m == null) {
            return false;
        }
        replayAt = now;
        MapleMap dest = lead != null && lead.getMap().getId() == m.mapId() ? lead.getMap()
                : b.bot.getClient().getChannelServer().getMapFactory().getMap(m.mapId());
        b.via = BotEvents.Via.FOLLOW.ordinal();
        b.bot.changeMap(dest, m.pos());
        b.bot.setMapTransitionComplete();
        b.travel.cancel();
        b.mapChanged();
        return true;
    }
}
