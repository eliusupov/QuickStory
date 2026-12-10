package server.bot;

import client.Character;
import net.packet.OutPacket;
import net.server.channel.handlers.SpecialMoveHandler;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The one way a bot sends SPECIAL_MOVE. The handler's autoban counts casts that share one server timestamp (updated every 777 ms) and disconnects
 * at 28; a real client casts one skill per key press, so a bot waits a cast animation between two of them, whoever sends.
 */
public final class BotCast {
    public static final long GAP_MS = 300;
    private static final SpecialMoveHandler HANDLER = new SpecialMoveHandler();
    private static final Map<Integer, Long> LAST = new ConcurrentHashMap<>();

    private BotCast() {
    }

    public static boolean ready(Character chr, long now) {
        long since = now - LAST.getOrDefault(chr.getId(), Long.MIN_VALUE / 2);
        return since >= GAP_MS || since < 0; // a clock that went back is another sim, not a cast in the future
    }

    /** Sends the cast through the real handler; false (nothing sent) while the last one's animation is not over. */
    public static boolean send(Character chr, OutPacket o, long now) {
        if (!ready(chr, now)) {
            return false;
        }
        LAST.put(chr.getId(), now);
        HANDLER.handlePacket(BotPackets.in(o), chr.getClient());
        return true;
    }
}
