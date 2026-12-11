package server.bot.brain;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.bot.BotUptime;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Long-term episodic memory of each bot about each real player (table bot_memory): facts, deals, promises, rudeness, kindness, party history. Nothing is ever deleted: old low-value rows are
 * merged into one summary row and marked invalid (why = "merged into #id"). A row is embedded once, when written (the local MiniLM model, BotEmbed; the hashed n-gram vector when it is not loaded), and the top-k for the current
 * line go into the volatile tail of the prompt, never into the cached prefix. Shape follows the owner's ai-influencer memory (facts with importance / invalid_at, vectors stored once,
 * recall = cosine + importance + recency, a janitor that marks instead of deleting).
 */
public final class BotMemory {
    private static final Logger log = LoggerFactory.getLogger(BotMemory.class);

    public enum Kind { MET, LEVEL, DEAL, PROMISE, RUDE, KIND, PARTY, FACT, SUMMARY }

    // behaviour, not game data
    static final int K = 4, DIM = 256, TEXT_MAX = 200, CONSOLIDATE_AT = 40, KEEP_RECENT_DAYS = 14, KEEP_IMPORTANCE = 7, REEMBED_PER_RECALL = 8;
    static final double COS_MIN = 0.12, HALF_LIFE_DAYS = 30;
    private static final int PAIRS_IN_RAM = 3000;
    private static final long DAY_MS = 86_400_000L;

    public static final class Mem {
        long id;
        final int botId, playerId;
        final Kind kind;
        String text;
        int importance;
        final long created;
        long confirmed;
        long invalidAt;
        byte[] vec;

        Mem(long id, int botId, int playerId, Kind kind, String text, int importance, long created, long confirmed, long invalidAt, byte[] vec) {
            this.id = id;
            this.botId = botId;
            this.playerId = playerId;
            this.kind = kind;
            this.text = text;
            this.importance = importance;
            this.created = created;
            this.confirmed = confirmed;
            this.invalidAt = invalidAt;
            this.vec = vec;
        }

        public String text() {
            return text;
        }

        public Kind kind() {
            return kind;
        }

        public int importance() {
            return importance;
        }

        boolean active() {
            return invalidAt == 0;
        }
    }

    /** Where rows live; the default is MySQL, tests use a list. */
    interface Store {
        List<Mem> load(int botId, int playerId);

        long insert(Mem m);

        void touch(Mem m);

        void invalidate(List<Mem> ms, String why, long at);

        /** A row's vector was re-embedded. */
        default void revec(Mem m) {
        }
    }

    static Store store = new Jdbc();
    /** Ages count server-up time: the world is frozen while the server is off. */
    static volatile java.util.function.LongSupplier clock = BotUptime::now;

    private static long now() {
        return clock.getAsLong();
    }
    /** Tests replace it to run the writes at once. */
    static Executor writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-memory");
        t.setDaemon(true);
        return t;
    });

    private static final Map<Long, List<Mem>> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, List<Mem>> e) {
            return size() > PAIRS_IN_RAM;
        }
    };

    private BotMemory() {
    }

    private static long key(int botId, int playerId) {
        return ((long) botId << 32) | (playerId & 0xffffffffL);
    }

    /** A restart or a test. */
    public static synchronized void clear() {
        CACHE.clear();
    }

    private static List<Mem> pair(int botId, int playerId) {
        return CACHE.computeIfAbsent(key(botId, playerId), k -> new ArrayList<>(store.load(botId, playerId)));
    }

    public static void add(int botId, int playerId, Kind kind, String text, int importance) {
        add(botId, playerId, kind, text, importance, now());
    }

    /** The same text again only confirms the old row (and raises its importance); a new text is embedded once and saved behind. */
    static synchronized void add(int botId, int playerId, Kind kind, String text, int importance, long now) {
        String t = text.replaceAll("\\s+", " ").strip();
        if (t.isEmpty()) {
            return;
        }
        t = t.length() > TEXT_MAX ? t.substring(0, TEXT_MAX) : t;
        List<Mem> ms = pair(botId, playerId);
        String norm = Embed.plain(t);
        for (Mem m : ms) {
            if (m.active() && m.kind == kind && Embed.plain(m.text).equals(norm)) {
                m.confirmed = now;
                m.importance = Math.max(m.importance, importance);
                writer.execute(() -> store.touch(m));
                return;
            }
        }
        Mem m = new Mem(0, botId, playerId, kind, t, Math.max(1, Math.min(10, importance)), now, now, 0, Embed.hashed(t));
        ms.add(m);
        writer.execute(() -> {
            m.vec = Embed.of(m.text);
            m.id = store.insert(m);
        });
        if (ms.stream().filter(Mem::active).count() > CONSOLIDATE_AT) {
            consolidate(botId, playerId, now);
        }
    }

    /** Never loads (the tick thread): false until the pair has been read once. */
    public static synchronized boolean has(int botId, int playerId, Kind kind) {
        List<Mem> ms = CACHE.get(key(botId, playerId));
        return ms != null && ms.stream().anyMatch(m -> m.active() && m.kind == kind);
    }

    public static synchronized List<Mem> active(int botId, int playerId) {
        return pair(botId, playerId).stream().filter(Mem::active).toList();
    }

    /** The most relevant memories of this player for this line, as short lines for the prompt tail; "" when none. */
    public static String recall(int botId, int playerId, String line) {
        return recall(botId, playerId, line, now());
    }

    static synchronized String recall(int botId, int playerId, String line, long now) {
        byte[] q = Embed.of(line);
        reembed(botId, playerId, q.length);
        record Scored(Mem m, double score) {
        }
        List<Scored> out = new ArrayList<>();
        for (Mem m : pair(botId, playerId)) {
            if (!m.active()) {
                continue;
            }
            double cos = Embed.cos(q, m.vec);
            if (cos < COS_MIN && m.importance < KEEP_IMPORTANCE) {
                continue;
            }
            double age = Math.max(0, (now - m.confirmed) / (double) DAY_MS);
            out.add(new Scored(m, 2 * cos + m.importance / 20.0 + 0.3 * Math.pow(0.5, age / HALF_LIFE_DAYS)));
        }
        out.sort(Comparator.comparingDouble((Scored s) -> -s.score()));
        StringBuilder b = new StringBuilder();
        for (Scored s : out.subList(0, Math.min(K, out.size()))) {
            long days = Math.max(0, (now - s.m().created) / DAY_MS);
            b.append("- ").append(days == 0 ? "today" : days + "d ago").append(": ").append(s.m().text).append('\n');
        }
        return b.length() == 0 ? "" : "What you remember about him (true, from your own past):\n" + b;
    }

    /** Rows saved with the other embedder (the hashed vectors, before the model) are embedded again a few at a time, as they are recalled. */
    private static void reembed(int botId, int playerId, int dim) {
        int left = REEMBED_PER_RECALL;
        for (Mem m : pair(botId, playerId)) {
            if (left > 0 && m.active() && m.vec != null && m.vec.length != dim) {
                left--;
                m.vec = Embed.of(m.text);
                if (m.vec.length == BotEmbed.DIM) {
                    writer.execute(() -> store.revec(m));
                }
            }
        }
    }

    /** Merges the old, low-importance rows of one kind into one summary row each and marks the originals invalid. Nothing is deleted. */
    static void consolidate(int botId, int playerId, long now) {
        List<Mem> ms = pair(botId, playerId);
        Map<Kind, List<Mem>> old = new LinkedHashMap<>();
        for (Mem m : ms) {
            if (m.active() && m.kind != Kind.SUMMARY && m.importance < KEEP_IMPORTANCE && now - m.created > KEEP_RECENT_DAYS * DAY_MS) {
                old.computeIfAbsent(m.kind, k -> new ArrayList<>()).add(m);
            }
        }
        for (Map.Entry<Kind, List<Mem>> e : old.entrySet()) {
            List<Mem> g = e.getValue();
            if (g.size() < 3) {
                continue;
            }
            g.sort(Comparator.comparingInt((Mem m) -> -m.importance).thenComparingLong(m -> -m.created));
            StringBuilder t = new StringBuilder("earlier (" + g.size() + " " + e.getKey().name().toLowerCase() + " notes): ");
            for (Mem m : g.subList(0, Math.min(3, g.size()))) {
                if (t.length() + m.text.length() + 2 > TEXT_MAX) {
                    break;
                }
                t.append(m.text).append("; ");
            }
            int imp = g.stream().mapToInt(m -> m.importance).max().orElse(3);
            long first = g.stream().mapToLong(m -> m.created).min().orElse(now);
            String text = t.toString().strip();
            Mem sum = new Mem(0, botId, playerId, Kind.SUMMARY, text, imp, first, now, 0, Embed.hashed(text));
            ms.add(sum);
            for (Mem m : g) {
                m.invalidAt = now;
            }
            List<Mem> gone = List.copyOf(g);
            writer.execute(() -> {
                sum.vec = Embed.of(sum.text);
                sum.id = store.insert(sum);
                store.invalidate(gone, "merged into #" + sum.id, now);
            });
        }
    }

    /** Level and job as first met and when they change by 5 levels or a new job; one row each. */
    public static void seen(int botId, int playerId, String name, int level, String job, String map) {
        seen(botId, playerId, name, level, job, map, now());
    }

    static synchronized void seen(int botId, int playerId, String name, int level, String job, String map, long now) {
        List<Mem> ms = pair(botId, playerId);
        Mem last = null;
        for (Mem m : ms) {
            if (m.active() && (m.kind == Kind.MET || m.kind == Kind.LEVEL) && (last == null || m.created >= last.created)) {
                last = m;
            }
        }
        if (last == null) {
            add(botId, playerId, Kind.MET, "first met " + name + ", level " + level + " " + job + ", at " + map, 6, now);
            return;
        }
        java.util.regex.Matcher x = java.util.regex.Pattern.compile("level (\\d+) ([A-Z_]+)").matcher(last.text);
        if (x.find() && (!x.group(2).equals(job) || level - Integer.parseInt(x.group(1)) >= 5)) {
            add(botId, playerId, Kind.LEVEL, "he is now level " + level + " " + job, 4, now);
        }
    }

    /** One true thing from his own line: rudeness or thanks. */
    public static void heard(int botId, int playerId, String text) {
        String s = text.toLowerCase();
        if (s.matches("(?s).*\\b(fu|fuck\\w*|stfu|noob|idiot|stupid|ugly|trash|suck\\w*|shut up|retard\\w*)\\b.*")) {
            add(botId, playerId, Kind.RUDE, "he was rude to you: \"" + text.strip() + "\"", 5);
        } else if (s.matches("(?s).*\\b(thanks|thank you|ty|thx|tyvm|gz|nice one)\\b.*")) {
            add(botId, playerId, Kind.KIND, "he thanked you", 3);
        }
    }

    /** A thing the model chose to keep (the optional "mem" of its answer): a promise when it says so, else a fact. */
    public static void learned(int botId, int playerId, String fact) {
        String f = fact == null ? "" : fact.strip();
        if (f.length() < 4 || f.length() > 120) {
            return;
        }
        add(botId, playerId, f.toLowerCase().matches(".*\\b(promis\\w*|will|ill|later|after|owe\\w*)\\b.*") ? Kind.PROMISE : Kind.FACT, f, f.toLowerCase().contains("promis") ? 7 : 5);
    }

    /** Hashed word / trigram / bigram vector, int8 quantised. Deterministic: the same text is the same vector on every machine, so a row is embedded once and never again. */
    static final class Embed {
        private Embed() {
        }

        static String plain(String s) {
            return s.toLowerCase().replaceAll("[^a-z0-9' ]", " ").replaceAll("\\s+", " ").strip();
        }

        private static void put(float[] v, String f, float w) {
            int h = f.hashCode() * 0x9E3779B1;
            h ^= h >>> 15;
            v[(h & 0x7fffffff) % DIM] += (h & 0x40000000) == 0 ? w : -w;
        }

        static volatile java.util.function.Function<String, byte[]> model = BotEmbed::of; // tests swap it

        /** The model's vector when it is loaded, else the hashed one. */
        static byte[] of(String text) {
            byte[] m = model.apply(text);
            return m != null ? m : hashed(text);
        }

        static byte[] hashed(String text) {
            float[] v = new float[DIM];
            String[] w = plain(text).split(" ");
            for (int i = 0; i < w.length; i++) {
                if (w[i].isEmpty()) {
                    continue;
                }
                put(v, "w" + w[i], 1f);
                if (i + 1 < w.length) {
                    put(v, "b" + w[i] + " " + w[i + 1], 0.7f);
                }
                String p = "^" + w[i] + "$";
                for (int c = 0; c + 3 <= p.length(); c++) {
                    put(v, "t" + p.substring(c, c + 3), 0.4f);
                }
            }
            double n = 0;
            for (float x : v) {
                n += x * x;
            }
            byte[] out = new byte[DIM];
            if (n > 0) {
                for (int i = 0; i < DIM; i++) {
                    out[i] = (byte) Math.round(v[i] / Math.sqrt(n) * 127);
                }
            }
            return out;
        }

        static double cos(byte[] a, byte[] b) {
            if (b == null || a.length != b.length) {
                return 0;
            }
            long d = 0, na = 0, nb = 0;
            for (int i = 0; i < a.length; i++) {
                d += a[i] * b[i];
                na += a[i] * a[i];
                nb += b[i] * b[i];
            }
            return na == 0 || nb == 0 ? 0 : d / Math.sqrt((double) na * nb);
        }
    }

    private static final class Jdbc implements Store {
        public List<Mem> load(int botId, int playerId) {
            List<Mem> out = new ArrayList<>();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT id, kind, text, importance, created, last_confirmed, vec FROM bot_memory WHERE bot_id = ? AND player_id = ? AND invalid_at IS NULL ORDER BY id")) {
                ps.setInt(1, botId);
                ps.setInt(2, playerId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new Mem(rs.getLong(1), botId, playerId, Kind.valueOf(rs.getString(2)), rs.getString(3), rs.getInt(4), rs.getLong(5), rs.getLong(6), 0, rs.getBytes(7)));
                    }
                }
            } catch (SQLException | RuntimeException e) {
                log.debug("bot_memory not read for {}/{}: {}", botId, playerId, e.toString());
            }
            return out;
        }

        public long insert(Mem m) {
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("INSERT INTO bot_memory (bot_id, player_id, kind, text, importance, created, last_confirmed, vec) VALUES (?,?,?,?,?,?,?,?)", java.sql.Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, m.botId);
                ps.setInt(2, m.playerId);
                ps.setString(3, m.kind.name());
                ps.setString(4, m.text);
                ps.setInt(5, m.importance);
                ps.setLong(6, m.created);
                ps.setLong(7, m.confirmed);
                ps.setBytes(8, m.vec);
                ps.executeUpdate();
                try (ResultSet k = ps.getGeneratedKeys()) {
                    return k.next() ? k.getLong(1) : 0;
                }
            } catch (SQLException | RuntimeException e) {
                log.warn("[bot {}] bot_memory not saved for {}: {}", m.botId, m.playerId, e.toString());
                return 0;
            }
        }

        public void touch(Mem m) {
            if (m.id == 0) {
                return;
            }
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("UPDATE bot_memory SET last_confirmed = ?, importance = ? WHERE id = ?")) {
                ps.setLong(1, m.confirmed);
                ps.setInt(2, m.importance);
                ps.setLong(3, m.id);
                ps.executeUpdate();
            } catch (SQLException | RuntimeException e) {
                log.warn("bot_memory not updated for #{}: {}", m.id, e.toString());
            }
        }

        public void revec(Mem m) {
            if (m.id == 0) {
                return;
            }
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("UPDATE bot_memory SET vec = ? WHERE id = ?")) {
                ps.setBytes(1, m.vec);
                ps.setLong(2, m.id);
                ps.executeUpdate();
            } catch (SQLException | RuntimeException e) {
                log.warn("bot_memory vector not updated for #{}: {}", m.id, e.toString());
            }
        }

        public void invalidate(List<Mem> ms, String why, long at) {
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("UPDATE bot_memory SET invalid_at = ?, why = ? WHERE id = ? AND invalid_at IS NULL")) {
                for (Mem m : ms) {
                    if (m.id != 0) {
                        ps.setLong(1, at);
                        ps.setString(2, why);
                        ps.setLong(3, m.id);
                        ps.addBatch();
                    }
                }
                ps.executeBatch();
            } catch (SQLException | RuntimeException e) {
                log.warn("bot_memory not merged: {}", e.toString());
            }
        }
    }
}
