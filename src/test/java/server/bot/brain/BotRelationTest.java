package server.bot.brain;

import client.Character;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.bot.BotClock;
import server.bot.BotUptime;
import server.bot.brain.BotRelation.Event;
import server.bot.brain.BotRelation.Row;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** bot_player behind an in-memory table: what a bot learns of a player is written and read back after a restart. */
class BotRelationTest {
    private final Map<String, Object[]> table = new HashMap<>();

    private Connection fakeDb() throws Exception {
        Connection con = Mockito.mock(Connection.class);
        Mockito.when(con.prepareStatement(Mockito.anyString())).thenAnswer(inv -> {
            Map<Integer, Object> p = new HashMap<>();
            PreparedStatement ps = Mockito.mock(PreparedStatement.class);
            Mockito.doAnswer(i -> p.put(i.getArgument(0), i.getArgument(1))).when(ps).setInt(Mockito.anyInt(), Mockito.anyInt());
            Mockito.doAnswer(i -> p.put(i.getArgument(0), i.getArgument(1))).when(ps).setLong(Mockito.anyInt(), Mockito.anyLong());
            Mockito.doAnswer(i -> p.put(i.getArgument(0), i.getArgument(1))).when(ps).setString(Mockito.anyInt(), Mockito.any());
            Mockito.when(ps.executeUpdate()).thenAnswer(i -> {
                Object[] row = new Object[16];
                for (int c = 1; c <= 16; c++) {
                    row[c - 1] = p.get(c);
                }
                table.put(p.get(1) + "/" + p.get(2), row);
                return 1;
            });
            Mockito.when(ps.executeQuery()).thenAnswer(i -> {
                List<Object[]> rows = new ArrayList<>(table.values().stream().filter(r -> r[1].equals(p.get(1))).toList());
                int[] at = {-1};
                ResultSet rs = Mockito.mock(ResultSet.class);
                Mockito.when(rs.next()).thenAnswer(x -> ++at[0] < rows.size());
                // SELECT columns: bot_id, name, first_met, last_seen, deals, ... score = table columns 1 and 3..16
                Mockito.when(rs.getInt(Mockito.anyInt())).thenAnswer(x -> (Integer) rows.get(at[0])[col(x.getArgument(0))]);
                Mockito.when(rs.getLong(Mockito.anyInt())).thenAnswer(x -> ((Number) rows.get(at[0])[col(x.getArgument(0))]).longValue());
                Mockito.when(rs.getString(Mockito.anyInt())).thenAnswer(x -> (String) rows.get(at[0])[col(x.getArgument(0))]);
                return rs;
            });
            return ps;
        });
        return con;
    }

    /** SELECT index (1 = bot_id, 2 = name, 3.. = first_met ...) to INSERT index (0 = bot_id, 2 = name, 3.. = first_met ...). */
    private static int col(int select) {
        return select == 1 ? 0 : select;
    }

    private static Character player(int id, String name) {
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getId()).thenReturn(id);
        Mockito.when(c.getName()).thenReturn(name);
        return c;
    }

    @Test
    void whatABotLearnedSurvivesARestart() throws Exception {
        BotRelation.writer = Runnable::run;
        Connection con = fakeDb();
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenReturn(con);
            BotRelation.clear();
            Character him = player(70, "Xpower");

            BotRelation.note(7, him, Event.FAIR_DEAL);
            BotRelation.note(7, him, Event.HELPED_HIM);
            BotRelation.note(7, him, Event.KS);
            BotRelation.deals(7, him, 2, 150_000, 80_000, 5_000);
            Row before = BotRelation.get(7, 70);
            assertEquals(1, table.size());

            BotRelation.clear(); // a restart: only the table remains
            Row after = BotRelation.get(7, 70);
            assertEquals(before, after);
            assertEquals("Xpower", after.name());
            assertEquals(1, after.fair());
            assertEquals(1, after.helpedHim());
            assertEquals(1, after.ks());
            assertEquals(2, after.deals());
            assertEquals(150_000, after.mesos());
            assertEquals(80_000, after.lastPrice());
            assertEquals(5_000, after.gifted());
            assertEquals(1, after.score(), "+1 deal, +1 help, -1 ks");
            assertFalse(BotRelation.get(8, 70).known(), "another bot knows nothing of him");
            assertFalse(BotRelation.peek(7, 71).known());
        }
    }

    @Test
    void twoStrikesMakeAScammerAndHelpMakesAFriend() {
        BotRelation.writer = r -> { };
        BotRelation.clear();
        Character him = player(71, "Sly");
        BotRelation.note(9, him, Event.SCAM);
        assertFalse(BotRelation.get(9, 71).scammer());
        BotRelation.note(9, him, Event.SCAM);
        assertTrue(BotRelation.get(9, 71).scammer());
        assertFalse(BotRelation.get(9, 71).friend());

        Character pal = player(72, "Pal");
        for (int i = 0; i < 3; i++) {
            BotRelation.note(9, pal, Event.FAIR_DEAL);
        }
        assertTrue(BotRelation.get(9, 72).friend());
        for (int i = 0; i < 30; i++) {
            BotRelation.note(9, pal, Event.KS);
        }
        assertEquals(-BotRelation.SCORE_MAX, BotRelation.get(9, 72).score(), "the score is clamped");
    }

    @Test
    void thePromptLineIsShortTrueAndEmptyForAStranger() {
        BotRelation.writer = r -> { };
        BotRelation.clear();
        BotClock.useManual(1_000_000_000_000L);
        assertEquals("", BotRelation.get(9, 73).line(1_000));
        Character him = player(73, "Dee");
        BotRelation.note(9, him, Event.FAIR_DEAL);
        BotRelation.note(9, him, Event.KS);
        BotClock.advance(3 * 86_400_000L);
        String line = BotRelation.get(9, 73).line(BotUptime.now());
        BotClock.useSystem();
        assertTrue(line.startsWith("You know him: Dee"), line);
        assertTrue(line.contains("last seen 3 days ago") && line.contains("1 fair trade") && line.contains("steals your kills"), line);
        assertTrue(line.length() < 200, line);
    }
}
