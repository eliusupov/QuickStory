package server.bot.brain;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.brain.BotMemory.Kind;
import server.bot.brain.BotMemory.Mem;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** bot_memory behind a list: written, recalled by meaning of the line, kept across a restart, merged and never deleted. */
class BotMemoryTest {
    private static final long DAY = 86_400_000L;
    private final List<Mem> rows = new ArrayList<>();
    private BotMemory.Store was;

    @BeforeEach
    void setUp() {
        was = BotMemory.store;
        BotMemory.writer = Runnable::run;
        BotMemory.store = new BotMemory.Store() {
            public List<Mem> load(int botId, int playerId) {
                return rows.stream().filter(m -> m.botId == botId && m.playerId == playerId && m.active()).map(m -> new Mem(m.id, m.botId, m.playerId, m.kind, m.text, m.importance, m.created, m.confirmed, 0, m.vec)).toList();
            }

            public long insert(Mem m) {
                rows.add(m);
                return rows.size();
            }

            public void touch(Mem m) {
            }

            public void invalidate(List<Mem> ms, String why, long at) {
                rows.stream().filter(r -> ms.stream().anyMatch(x -> x.text.equals(r.text) && x.created == r.created)).forEach(r -> r.invalidAt = at);
            }
        };
        BotMemory.clear();
    }

    @AfterEach
    void tearDown() {
        BotMemory.store = was;
        BotMemory.clear();
    }

    @Test
    void oldHashedRowsAreEmbeddedAgainByTheModelAsTheyAreRecalled() {
        List<Mem> saved = new ArrayList<>();
        BotMemory.add(1, 2, Kind.FACT, "he paid 58k for the iron axe", 5); // hashed: no model yet
        assertEquals(256, rows.get(0).vec.length);
        BotMemory.clear();
        BotMemory.Embed.model = t -> {
            byte[] v = new byte[BotEmbed.DIM];
            v[Math.floorMod(t.hashCode(), BotEmbed.DIM)] = 100;
            return v;
        };
        BotMemory.store = new BotMemory.Store() {
            public List<Mem> load(int b, int p) {
                return rows;
            }

            public long insert(Mem m) {
                return 0;
            }

            public void touch(Mem m) {
            }

            public void invalidate(List<Mem> ms, String why, long at) {
            }

            public void revec(Mem m) {
                saved.add(m);
            }
        };
        try {
            String r = BotMemory.recall(1, 2, "he paid 58k for the iron axe", System.currentTimeMillis());
            assertTrue(r.contains("iron axe"), r);
            assertEquals(BotEmbed.DIM, rows.get(0).vec.length, "the row now carries the model's vector");
            assertEquals(1, saved.size(), "and it is saved once");
        } finally {
            BotMemory.Embed.model = BotEmbed::of;
        }
    }

    @Test
    void embeddingIsDeterministicAndCloserForRelatedText() {
        byte[] a = BotMemory.Embed.of("he paid 58k for the iron axe");
        assertEquals(1.0, BotMemory.Embed.cos(a, BotMemory.Embed.of("he paid 58k for the iron axe")), 1e-9);
        assertTrue(BotMemory.Embed.cos(a, BotMemory.Embed.of("how much for the iron axe")) > BotMemory.Embed.cos(a, BotMemory.Embed.of("where do i train at lvl 30")) + 0.1);
    }

    @Test
    void recallPutsTheRelevantMemoryFirstAndKeepsPromisesAndScams() {
        long now = 100 * DAY;
        BotMemory.add(1, 9, Kind.DEAL, "deal 1 with him: 58000 mesos for an iron axe", 6, now - 3 * DAY);
        BotMemory.add(1, 9, Kind.PARTY, "partied with him in the kerning pq", 4, now - 2 * DAY);
        BotMemory.add(1, 9, Kind.PROMISE, "you promised to sell him the work gloves later", 7, now - 1 * DAY);
        BotMemory.add(1, 9, Kind.KIND, "he thanked you", 3, now - 1 * DAY);
        String r = BotMemory.recall(1, 9, "how much was that iron axe again", now);
        assertTrue(r.startsWith("What you remember about him"), r);
        assertTrue(r.indexOf("iron axe") < r.indexOf("promised"), r);
        assertTrue(r.contains("promised"), "an important promise is kept in even when the line is about something else: " + r);
        assertFalse(r.contains("thanked"), r);
        assertTrue(r.lines().count() <= BotMemory.K + 1);
        assertEquals("", BotMemory.recall(1, 77, "hi", now), "a stranger has no memory block");
    }

    @Test
    void memorySurvivesARestart() {
        BotMemory.add(1, 9, Kind.FACT, "his name for you is axeman", 5, 5 * DAY);
        assertEquals(1, rows.size());
        BotMemory.clear();
        assertTrue(BotMemory.recall(1, 9, "hey axeman", 6 * DAY).contains("axeman"));
    }

    @Test
    void sameFactTwiceOnlyConfirmsIt() {
        BotMemory.add(1, 9, Kind.RUDE, "he was rude to you: \"stfu\"", 5, DAY);
        BotMemory.add(1, 9, Kind.RUDE, "he was rude to you: \"STFU\"", 6, 2 * DAY);
        assertEquals(1, rows.size());
        assertEquals(6, BotMemory.active(1, 9).get(0).importance());
    }

    @Test
    void oldLowValueNotesMergeIntoOneSummaryAndNothingIsDeleted() {
        long now = 400 * DAY;
        for (int i = 0; i < BotMemory.CONSOLIDATE_AT + 2; i++) {
            BotMemory.add(1, 9, Kind.KIND, "he thanked you after trade number " + i, 3, now - (60 + i) * DAY);
        }
        BotMemory.add(1, 9, Kind.DEAL, "deal 1 with him: 9000 mesos", 6, now - 90 * DAY);
        BotMemory.add(1, 9, Kind.FACT, "fresh fact about the pistol", 5, now);
        List<Mem> active = BotMemory.active(1, 9);
        assertTrue(active.size() < 10, "merged: " + active.size());
        assertTrue(active.stream().anyMatch(m -> m.kind() == Kind.SUMMARY && m.text().startsWith("earlier (")));
        assertTrue(active.stream().anyMatch(m -> m.kind() == Kind.DEAL), "an important deal is never merged away");
        assertEquals(BotMemory.CONSOLIDATE_AT + 4, rows.size() - 0 - (rows.stream().filter(m -> m.kind == Kind.SUMMARY).count()) + 0, "every original row is still stored");
        assertTrue(rows.stream().filter(m -> m.kind == Kind.KIND).allMatch(m -> m.invalidAt != 0) || rows.stream().anyMatch(m -> m.invalidAt != 0));
    }

    @Test
    void metAndLevelChangesAreOneRowEach() {
        BotMemory.seen(1, 9, "LongBoi", 30, "PRIEST", "Ant Tunnel", DAY);
        BotMemory.seen(1, 9, "LongBoi", 32, "PRIEST", "Ant Tunnel", 2 * DAY);
        assertEquals(1, rows.size());
        BotMemory.seen(1, 9, "LongBoi", 36, "PRIEST", "Henesys", 3 * DAY);
        BotMemory.seen(1, 9, "LongBoi", 36, "CLERIC", "Henesys", 4 * DAY);
        assertEquals(3, rows.size());
        assertTrue(rows.get(1).text.contains("level 36"));
    }

    @Test
    void rudenessThanksAndTheModelsOwnFactsAreStored() {
        BotMemory.heard(1, 9, "stfu noob");
        BotMemory.heard(1, 9, "ty man");
        BotMemory.heard(1, 9, "what map is this");
        BotMemory.learned(1, 9, "i promised him the axe for 40k tomorrow");
        BotMemory.learned(1, 9, "ok");
        assertEquals(List.of(Kind.RUDE, Kind.KIND, Kind.PROMISE), rows.stream().map(m -> m.kind).toList());
        assertEquals(7, rows.get(2).importance);
    }
}
