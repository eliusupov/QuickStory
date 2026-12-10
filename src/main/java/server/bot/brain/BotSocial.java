package server.bot.brain;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

public final class BotSocial {
    public enum Intent {GREET, COMMENT, ASK_PARTY, OFFER_TRADE}

    public record Context(boolean realPlayer, boolean arrived, boolean trainingMap, int levelGap, boolean hasItemForHim, boolean known) {
        public Context(boolean realPlayer, boolean arrived, boolean trainingMap, int levelGap, boolean hasItemForHim) {
            this(realPlayer, arrived, trainingMap, levelGap, hasItemForHim, false);
        }
    }

    // Behaviour constants, not game formulas:
    private static final double GREET_CHANCE = 0.05;
    private static final double KNOWN_GREET_CHANCE = 0.4; // he has dealt with this player before
    private static final double OTHER_CHANCE = 0.02;
    private static final int PARTY_LEVEL_GAP = 10;
    private static final long PAIR_COOLDOWN_MS = 30 * 60_000L;
    private static final long PLAYER_WINDOW_MS = 10 * 60_000L;
    private static final int PLAYER_WINDOW_MAX = 3;
    private static final long ANSWER_WAIT_MS = 60_000L;
    private static final long BACKOFF_MS = 2 * 60 * 60_000L;

    private static final Map<Intent, String[]> TEXTS = Map.of(
            Intent.GREET, new String[]{"hi", "yo", "hey", "hello"},
            Intent.COMMENT, new String[]{"nice map", "this place is crowded", "so many mobs here", "grinding is slow lol"},
            Intent.ASK_PARTY, new String[]{"party?", "wanna party", "want to party up?", "party anyone?"},
            Intent.OFFER_TRADE, new String[]{"i got some spare stuff", "got some spare items, want any?", "have extra stuff if u want it", "wanna trade?"});

    private final Map<Long, Long> lastInitiation = new HashMap<>();
    private final Map<Long, Long> pending = new HashMap<>();
    private final Map<Long, Long> backoffUntil = new HashMap<>();
    private final Map<Integer, ArrayDeque<Long>> perPlayer = new HashMap<>();

    private static long key(int botId, int playerId) {
        return ((long) botId << 32) | (playerId & 0xffffffffL);
    }

    public Intent roll(int botId, int playerId, long now, Context c, Random r) {
        if (!c.realPlayer()) {
            return null;
        }
        long k = key(botId, playerId);
        Long sent = pending.get(k);
        if (sent != null && now - sent >= ANSWER_WAIT_MS) {
            pending.remove(k);
            backoffUntil.put(k, sent + ANSWER_WAIT_MS + BACKOFF_MS);
        }
        Long until = backoffUntil.get(k);
        if (until != null && now < until) {
            return null;
        }
        Long last = lastInitiation.get(k);
        if (last != null && now - last < PAIR_COOLDOWN_MS) {
            return null;
        }
        ArrayDeque<Long> recent = perPlayer.computeIfAbsent(playerId, p -> new ArrayDeque<>());
        while (!recent.isEmpty() && now - recent.peekFirst() >= PLAYER_WINDOW_MS) {
            recent.pollFirst();
        }
        if (recent.size() >= PLAYER_WINDOW_MAX) {
            return null;
        }
        Intent pick = pick(c, r);
        if (pick != null) {
            lastInitiation.put(k, now);
            pending.put(k, now);
            recent.addLast(now);
        }
        return pick;
    }

    private static Intent pick(Context c, Random r) {
        if (c.arrived()) {
            return r.nextDouble() < (c.known() ? KNOWN_GREET_CHANCE : GREET_CHANCE) ? Intent.GREET : null;
        }
        Intent pick = null;
        if (r.nextDouble() < OTHER_CHANCE) {
            pick = Intent.COMMENT;
        }
        if (r.nextDouble() < OTHER_CHANCE && c.trainingMap() && Math.abs(c.levelGap()) <= PARTY_LEVEL_GAP) {
            pick = Intent.ASK_PARTY;
        }
        if (r.nextDouble() < OTHER_CHANCE && c.hasItemForHim()) {
            pick = Intent.OFFER_TRADE;
        }
        return pick;
    }

    public boolean answered(int botId, int playerId) {
        return pending.remove(key(botId, playerId)) != null;
    }

    public static String text(Intent i, Random r) {
        String[] t = TEXTS.get(i);
        return t[r.nextInt(t.length)];
    }
}
