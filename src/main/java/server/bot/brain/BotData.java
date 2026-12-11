package server.bot.brain;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.DatabaseConnection;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** A resident's chat notes (with his `plan:` line) and life state (BotLife.Pace) as text, one bot_data row per character, cached in memory. */
public final class BotData {
    private static final Logger log = LoggerFactory.getLogger(BotData.class);
    private static final int NOTES = 0, LIFE = 1;
    private static final String[] COLUMN = {"notes", "life"};
    public static final Map<Integer, String[]> CACHE = new ConcurrentHashMap<>();

    private BotData() {
    }

    public static String notes(int charId) {
        return row(charId)[NOTES];
    }

    public static void notes(int charId, String text) {
        set(charId, NOTES, text);
    }

    public static String life(int charId) {
        return row(charId)[LIFE];
    }

    public static void life(int charId, String text) {
        set(charId, LIFE, text);
    }

    private static String[] row(int charId) {
        String[] r = CACHE.get(charId);
        if (r != null) {
            return r;
        }
        r = new String[2];
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT notes, life FROM bot_data WHERE char_id = ?")) {
            ps.setInt(1, charId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    r[NOTES] = rs.getString(1);
                    r[LIFE] = rs.getString(2);
                }
            }
        } catch (SQLException | RuntimeException e) { // no pool (tests, start-up): a tick goes on without the row
            log.warn("[bot {}] bot_data not read: {}", charId, e.toString());
            return r;
        }
        String[] had = CACHE.putIfAbsent(charId, r);
        return had != null ? had : r;
    }

    private static synchronized void set(int charId, int col, String text) {
        row(charId)[col] = text;
        String c = COLUMN[col];
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("INSERT INTO bot_data (char_id, " + c + ") VALUES (?, ?) ON DUPLICATE KEY UPDATE " + c + " = VALUES(" + c + ")")) {
            ps.setInt(1, charId);
            ps.setString(2, text);
            ps.executeUpdate();
        } catch (SQLException | RuntimeException e) {
            log.warn("[bot {}] bot_data not saved: {}", charId, e.toString());
        }
    }

    /** One-time move of the old `<name>.md` / `<name>.life` files: only for existing characters and only where the database has nothing yet. The files stay. */
    public static void importFiles(Path dir) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                String file = f.getFileName().toString();
                int dot = file.lastIndexOf('.');
                int col = dot < 0 ? -1 : List.of(".md", ".life").indexOf(file.substring(dot));
                if (col < 0 || !Files.isRegularFile(f)) {
                    continue;
                }
                int id = charId(file.substring(0, dot));
                if (id >= 0 && row(id)[col] == null) {
                    set(id, col, Files.readString(f, StandardCharsets.UTF_8));
                    log.info("[bot {}] imported {}", id, file);
                }
            }
        } catch (IOException | SQLException e) {
            log.warn("bots: old files not imported: {}", e.toString());
        }
    }

    private static int charId(String name) throws SQLException {
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT id FROM characters WHERE name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt("id") : -1;
            }
        }
    }
}
