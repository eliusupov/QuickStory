package server.bot.party;

import client.Character;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import scripting.event.EventInstanceManager;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.life.BotChair;
import server.bot.life.BotTravelMap;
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
    private int chase = -1; // the leader's map he is on his way to
    private boolean walking; // by the portals; once that trip ends short of it he is warped
    private Point warpAt;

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

    /** Copies the leader's walking that is due, only on a map his body cannot walk: elsewhere he walks to him himself (a copied move puts him where the leader was, floating). */
    public void replay(MapleMap map, long now) {
        Move m;
        while ((m = pollDue(queue, now)) != null) {
            if (m.data() != null && m.mapId() == b.bot.getMapId() && b.body == null) {
                replayAt = now;
                BotChair.stand(b.bot);
                b.bot.setStance(m.stance());
                map.movePlayer(b.bot, m.pos());
                map.broadcastMessage(b.bot, PacketCreator.movePlayer(b.bot.getId(),
                        new ByteBufInPacket(Unpooled.wrappedBuffer(m.data())), m.data().length), false);
            }
        }
    }

    /** He is on his way to that map after his leader. */
    public boolean after(int map) {
        return chase == map;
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

    /** His party's leader is a real player: where the player goes, he teleports (owner). */
    public boolean mate(Character lead) {
        return lead != null && !(lead.getClient() instanceof BotClient) && b.bot.getParty() != null && b.bot.getParty().getLeaderId() == lead.getId();
    }

    /** Like a party member the bot goes where the owner went, whatever else he is doing; only `stay` keeps him. With a player's party he is warped, else he walks the portals (BotTrip hides before a warp leg); an event map, no route or a trip that gave up warps him. */
    public boolean followMap(Character lead, long now) {
        if (b.stay || b.party.errand()) {
            queue.removeIf(m -> m.data() == null);
            chase = -1;
            return false;
        }
        Move m = dueMapChange(queue, now);
        if (m != null) {
            replayAt = now;
            chase = m.mapId();
            walking = false;
            warpAt = m.pos();
        }
        if (chase < 0) {
            return false;
        }
        if (b.bot.getMapId() == chase) {
            chase = -1;
            return false;
        }
        if (!walking && b.bot.getEventInstance() == null && !mate(lead) && BotTravelMap.route(b.bot.getMapId(), chase, true) != null) {
            walking = true;
            b.travel.to(chase);
        }
        if (walking && b.travel.active() && b.travel.dest() == chase) {
            return false;
        }
        int to = chase;
        chase = -1;
        EventInstanceManager run = b.bot.getEventInstance();
        if (run != null && (BotLpq.room(to) || BotOpq.room(to) || lead != null && lead.getMapId() != to)) { // a side room of Ludi or Orbis PQ is his to walk into, never a warp after the leader; a map the leader has left since would take him back a stage
            return false;
        }
        MapleMap dest = lead != null && lead.getMap().getId() == to ? lead.getMap()
                : b.bot.getClient().getChannelServer().getMapFactory().getMap(to);
        if (dest.getEventInstance() != null && dest.getEventInstance() != b.bot.getEventInstance()) { // a run he is not in (he left it, or a leader's old warp replayed late): no way in
            return false;
        }
        if (run != null && dest.getEventInstance() != run && !run.isEventCleared() && run.getPlayers().stream().anyMatch(p -> p != lead && !(p.getClient() instanceof BotClient))) { // owner: he never leaves a run a player is still in
            return false;
        }
        b.via = BotEvents.Via.FOLLOW.ordinal();
        b.bot.changeMap(dest, warpAt);
        b.bot.setMapTransitionComplete();
        b.shopper.drop();
        b.travel.cancel();
        b.mapChanged();
        return true;
    }
}
