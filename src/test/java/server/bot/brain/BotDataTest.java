package server.bot.brain;

import server.bot.life.BotLife;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import tools.DatabaseConnection;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Notes and life state round-trip through bot_data (an in-memory table behind the JDBC mocks), and old files are imported once. */
class BotDataTest {
    private final Map<Integer, String[]> table = new HashMap<>();
    private final Map<String, Integer> chars = Map.of("Ann", 7, "Bob", 8);

    private Connection fakeDb() throws Exception {
        Connection con = Mockito.mock(Connection.class);
        Mockito.when(con.prepareStatement(Mockito.anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            Map<Integer, Object> p = new HashMap<>();
            PreparedStatement ps = Mockito.mock(PreparedStatement.class);
            Mockito.doAnswer(i -> p.put(i.getArgument(0), i.getArgument(1))).when(ps).setString(Mockito.anyInt(), Mockito.any());
            Mockito.doAnswer(i -> p.put(i.getArgument(0), i.getArgument(1))).when(ps).setInt(Mockito.anyInt(), Mockito.anyInt());
            Mockito.when(ps.executeUpdate()).thenAnswer(i -> {
                int col = sql.contains("(char_id, notes)") ? 0 : 1;
                table.computeIfAbsent((Integer) p.get(1), k -> new String[2])[col] = (String) p.get(2);
                return 1;
            });
            Mockito.when(ps.executeQuery()).thenAnswer(i -> {
                ResultSet rs = Mockito.mock(ResultSet.class);
                String[] row = sql.startsWith("SELECT notes") ? table.get(p.get(1)) : null;
                Integer id = sql.startsWith("SELECT id") ? chars.get(p.get(1)) : null;
                Mockito.when(rs.next()).thenReturn(row != null || id != null);
                if (row != null) {
                    Mockito.when(rs.getString(1)).thenReturn(row[0]);
                    Mockito.when(rs.getString(2)).thenReturn(row[1]);
                }
                if (id != null) {
                    Mockito.when(rs.getInt("id")).thenReturn(id);
                }
                return rs;
            });
            return ps;
        });
        return con;
    }

    @Test
    void notesAndLifeRoundTripAndOldFilesAreImportedOnce(@TempDir Path dir) throws Exception {
        Connection con = fakeDb();
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenReturn(con);
            BotData.CACHE.clear();

            BotData.notes(7, "plan: 100 110 111 112\n- likes slimes\n");
            BotLife.Pace p = new BotLife.Pace();
            p.ownerH = 0.3;
            p.parties.put(59, 3);
            BotData.life(7, p.text());
            assertEquals("plan: 100 110 111 112\n- likes slimes\n", table.get(7)[0]);
            BotData.CACHE.clear(); // a restart: read back from the table
            assertEquals("plan: 100 110 111 112\n- likes slimes\n", BotData.notes(7));
            assertEquals(Map.of(59, 3), BotLife.Pace.load(BotData.life(7)).parties);
            assertNull(BotData.notes(8));

            Files.writeString(dir.resolve("Ann.md"), "plan: 1\nold file\n");
            Files.writeString(dir.resolve("Bob.md"), "plan: 100 120\n");
            Files.writeString(dir.resolve("Bob.life"), "online=2.0 owner=0.5 day= today=0.0 party=\n");
            Files.writeString(dir.resolve("Ghost.md"), "no such character\n");
            Files.writeString(dir.resolve(".fresh-start-1"), "done");
            BotData.importFiles(dir);
            BotData.CACHE.clear();
            assertEquals("plan: 100 110 111 112\n- likes slimes\n", BotData.notes(7), "a row that exists is not overwritten");
            assertEquals("plan: 100 120\n", BotData.notes(8));
            assertEquals(2.0, BotLife.Pace.load(BotData.life(8)).onlineH);
            assertEquals(2, table.size(), "no row for a character that does not exist");
            assertEquals(true, Files.exists(dir.resolve("Bob.md")), "files stay");
        }
    }
}
