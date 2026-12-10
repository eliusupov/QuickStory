package server.bot.brain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The last few lines between one bot and one player, so talking to A then B never mixes. In RAM only. */
public final class BotConvo {
    static final int LINES = 6;
    private static final int PAIRS = 300;
    private static final Map<Long, Deque<String>> HISTORY = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Deque<String>> e) {
            return size() > PAIRS;
        }
    };

    private BotConvo() {
    }

    private static long key(int botId, int playerId) {
        return (long) botId << 32 | playerId & 0xffffffffL;
    }

    public static synchronized void add(int botId, int playerId, String line) {
        Deque<String> d = HISTORY.computeIfAbsent(key(botId, playerId), k -> new ArrayDeque<>());
        d.add(line);
        while (d.size() > LINES) {
            d.poll();
        }
    }

    public static synchronized List<String> lines(int botId, int playerId) {
        Deque<String> d = HISTORY.get(key(botId, playerId));
        return d == null ? List.of() : new ArrayList<>(d);
    }

    public static synchronized void clear() {
        HISTORY.clear();
    }
}
