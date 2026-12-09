package server.bot.life;

import client.Character;
import server.life.MonsterInformationProvider;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;

/**
 * The Monster Book goal of a resident: one card of every mob type on his training map, five of each (the stack the book holds). Cards drop
 * and are picked up through the normal path; this only tells BotSolo which maps still miss cards for him.
 */
public final class BotBook {
    public static final int FULL = 5; // MonsterBook.addCard stops at 5 per card
    static final long GIVE_UP_MS = 1_500_000; // once he has outleveled the map he tries 25 minutes more (the owner's 20-30), then moves on

    /** `have` is his cards (id -> count), `cardsOf` the card ids dropped by the mobs of a map. */
    public record Goal(Map<Integer, Integer> have, IntFunction<int[]> cardsOf, boolean[] outleveled) {
        /** Cards of the map's mobs he holds fewer than FULL of. */
        int missing(int map) {
            int n = 0;
            for (int card : cardsOf.apply(map)) {
                n += have.getOrDefault(card, 0) < FULL ? 1 : 0;
            }
            return n;
        }
    }

    private static final Map<Integer, int[]> CARDS = new ConcurrentHashMap<>();

    /** Null when the book cannot be completed yet: a beginner under level 10 stops at 4 per card (MonsterBook.addCard). */
    static Goal of(Character c) {
        if (c.getMonsterBook() == null || c.getLevel() < 10 && c.isBeginnerJob()) {
            return null;
        }
        Map<Integer, Integer> have = new HashMap<>();
        c.getMonsterBook().getCardSet().forEach(e -> have.put(e.getKey(), e.getValue()));
        return new Goal(have, BotBook::cards, new boolean[1]);
    }

    /** The card each distinct mob of the map drops, from the drop table the server itself rolls. */
    static int[] cards(int map) {
        return CARDS.computeIfAbsent(map, m -> BotTravelMap.node(m).mobs().stream().distinct().flatMap(mob ->
                MonsterInformationProvider.getInstance().retrieveDrop(mob).stream().map(e -> e.itemId).filter(id -> id / 10000 == 238)).distinct()
                .mapToInt(Integer::intValue).toArray());
    }
}
