package server.bot.life;

import server.bot.BotSim;
import server.bot.JobFamily;
import server.bot.brain.BotData;

import client.Character;
import client.inventory.InventoryType;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import tools.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Server start: the missing resident bots are created (account insert, level-1 gm-0 Beginner with the server's defaults), a second start creates none. */
@org.junit.jupiter.api.Tag("sim")
class BotCreateTest {
    private final List<String> sqls = new ArrayList<>();
    private final Map<String, Integer> accounts = new HashMap<>();
    private final Map<String, Integer> chars = new HashMap<>();
    private final Map<Integer, Integer> charOfAccount = new HashMap<>();
    private final AtomicInteger ids = new AtomicInteger(100);

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private long count(String prefix) {
        return sqls.stream().filter(q -> q.startsWith(prefix)).count();
    }

    /** A tiny in-memory accounts/characters table behind the JDBC mocks. */
    private Connection fakeDb(List<Integer> realLevels) throws Exception {
        Connection con = Mockito.mock(Connection.class);
        org.mockito.stubbing.Answer<PreparedStatement> prepare = inv -> {
            String sql = inv.getArgument(0);
            sqls.add(sql);
            Map<Integer, Object> p = new HashMap<>();
            int[] lastKey = {0};
            PreparedStatement ps = Mockito.mock(PreparedStatement.class);
            Mockito.doAnswer(i -> p.put(i.getArgument(0), i.getArgument(1))).when(ps).setString(Mockito.anyInt(), Mockito.any());
            Mockito.doAnswer(i -> p.put(i.getArgument(0), i.getArgument(1))).when(ps).setObject(Mockito.anyInt(), Mockito.any());
            Mockito.doAnswer(i -> p.put(i.getArgument(0), i.getArgument(1))).when(ps).setInt(Mockito.anyInt(), Mockito.anyInt());
            Mockito.when(ps.executeUpdate()).thenAnswer(i -> {
                if (sql.startsWith("INSERT INTO accounts")) {
                    lastKey[0] = ids.incrementAndGet();
                    accounts.put((String) p.get(1), lastKey[0]);
                } else if (sql.startsWith("INSERT INTO characters")) {
                    lastKey[0] = ids.incrementAndGet();
                    chars.put((String) p.get(15), lastKey[0]);
                    charOfAccount.put((Integer) p.get(14), lastKey[0]);
                }
                return 1;
            });
            Mockito.when(ps.getGeneratedKeys()).thenAnswer(i -> {
                ResultSet keys = Mockito.mock(ResultSet.class);
                Mockito.when(keys.next()).thenReturn(true);
                Mockito.when(keys.getInt(1)).thenReturn(lastKey[0]);
                return keys;
            });
            Mockito.when(ps.executeQuery()).thenAnswer(i -> {
                ResultSet rs = Mockito.mock(ResultSet.class);
                Integer hit = sql.startsWith("SELECT id FROM accounts") ? accounts.get(p.get(1))
                        : sql.startsWith("SELECT id FROM characters WHERE accountid") ? charOfAccount.get(p.get(1))
                        : sql.startsWith("SELECT id FROM characters WHERE name") ? chars.get(p.get(1)) : null;
                Iterator<Integer> levels = sql.startsWith("SELECT level") ? realLevels.iterator() : List.<Integer>of().iterator();
                int[] level = {0};
                Mockito.when(rs.next()).thenAnswer(j -> {
                    if (sql.startsWith("SELECT level")) {
                        if (levels.hasNext()) {
                            level[0] = levels.next();
                            return true;
                        }
                        return false;
                    }
                    return hit != null;
                });
                Mockito.when(rs.getInt("id")).thenReturn(hit == null ? 0 : hit);
                Mockito.when(rs.getInt("level")).thenAnswer(j -> level[0]);
                return rs;
            });
            return ps;
        };
        Mockito.when(con.prepareStatement(Mockito.anyString())).thenAnswer(prepare);
        Mockito.when(con.prepareStatement(Mockito.anyString(), Mockito.anyInt())).thenAnswer(prepare);
        return con;
    }

    @Test
    void startCreatesTheMissingResidentsOnce(@TempDir java.nio.file.Path dir) throws Exception {
        BotCreate.notes = dir;
        Connection con = fakeDb(List.of());
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class);
             MockedStatic<Server> server = Mockito.mockStatic(Server.class)) {
            db.when(DatabaseConnection::getConnection).thenReturn(con);
            Server srv = Mockito.mock(Server.class);
            server.when(Server::getInstance).thenReturn(srv);

            int[] some = java.util.stream.IntStream.concat(java.util.stream.IntStream.range(0, 5), java.util.stream.IntStream.of(BotCreate.SPREAD)).toArray(); // one per branch, and a Night Lord
            List<int[]> first = BotCreate.ensure(0, 1, some);
            int n = some.length;
            assertEquals(n, first.size());
            assertEquals(n, count("INSERT INTO accounts (name, password, birthday, tempban)"));
            assertEquals(n, count("UPDATE characters SET gm = 0 WHERE id = ?"));
            assertEquals(n, chars.size(), "unique names");
            assertEquals(n, accounts.size());
            assertTrue(accounts.containsKey("bot1") && accounts.containsKey("bot" + (BotCreate.SPREAD + 1)));
            ArgumentCaptor<Character> made = ArgumentCaptor.forClass(Character.class);
            Mockito.verify(srv, Mockito.times(n)).createCharacterEntry(made.capture());
            for (Character c : made.getAllValues()) {
                assertEquals(1, c.getLevel());
                assertEquals(0, c.getJob().getId());
                assertEquals(10000, c.getMapId());
                assertTrue(c.getName().length() <= 12);
                for (InventoryType t : List.of(InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC, InventoryType.CASH)) {
                    assertEquals(96, c.getInventory(t).getSlotLimit(), t.name());
                }
            }

            for (int[] r : first) {
                assertTrue(BotData.notes(r[0]).startsWith("plan: "), "plan noted");
            }

            List<int[]> second = BotCreate.ensure(0, 1, some);
            assertEquals(n, second.size());
            assertEquals(n, count("INSERT INTO accounts (name, password, birthday, tempban)"), "a second start creates none");
            Mockito.verify(srv, Mockito.times(n)).createCharacterEntry(Mockito.any());
            assertEquals(first.stream().map(r -> r[0]).toList(), second.stream().map(r -> r[0]).toList());
        }
    }

    @Test
    void altNamesQuotaAndGift() throws Exception {
        Connection con = fakeDb(List.of());
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenReturn(con);
            java.util.Random r = new java.util.Random(7);
            int shared = 0;
            for (int i = 0; i < 1000; i++) {
                String n = BotCreate.altName("DarkWolf", r);
                assertTrue(n.length() >= 4 && n.length() <= 12 && n.matches("[a-zA-Z]+"), n);
                shared += n.contains("Wolf") ? 1 : 0;
            }
            assertTrue(shared >= 550 && shared <= 700, "shared " + shared);
        }
        assertEquals(0, BotCreate.quotaLeft(BotCreate.DAILY_MAX));
        assertEquals(1, BotCreate.quotaLeft(BotCreate.DAILY_MAX - 1));

        java.util.Random r = new java.util.Random(3);
        for (int meso : new int[]{199_999, 200_000, 1_000_000, 100_000_000}) {
            Character main = Mockito.mock(Character.class);
            Mockito.when(main.getMeso()).thenReturn(meso);
            int gift = BotCreate.give(main, r);
            if (meso < BotCreate.GIFT_FLOOR) {
                assertEquals(0, gift);
                Mockito.verify(main, Mockito.never()).gainMeso(Mockito.anyInt(), Mockito.anyBoolean());
                continue;
            }
            assertTrue(gift >= meso / 10 || gift == BotCreate.GIFT_CAP);
            assertTrue(gift <= meso / 4 && gift <= BotCreate.GIFT_CAP);
            Mockito.verify(main).gainMeso(-gift, false);
        }
    }

    @Test
    void planSpreadsEveryBranchAndTierOverItsLevelRange() {
        java.util.Set<String> cells = new java.util.HashSet<>();
        for (int i = 0; i < BotCreate.RESIDENTS; i++) {
            BotCreate.Plan p = BotCreate.plan(i);
            cells.add(p.path()[0] + "/" + p.tier());
            assertEquals(p.path()[1] + 2, p.path()[3]);
            assertTrue(p.level() >= 1 && p.level() <= 200);
        }
        assertEquals(25, cells.size());
        assertEquals(1, BotCreate.plan(0).level());
        assertEquals(199, BotCreate.plan(BotCreate.SPREAD - 1).level()); // last spread resident: 4th job, top of the seed range (below the level-200 broadcast)
        assertEquals(0, BotCreate.plan(0).job());
        assertEquals(412, BotCreate.plan(BotCreate.FIRST_ROSTER - 1).path()[3]); // the last 300 of the first roster are Night Lords
        java.util.Map<Integer, Integer> lines = new java.util.TreeMap<>();
        for (int i = BotCreate.FIRST_ROSTER; i < BotCreate.RESIDENTS; i++) {
            BotCreate.Plan p = BotCreate.plan(i);
            assertEquals(0, p.tier());
            lines.merge(p.path()[1], 1, Integer::sum);
        }
        // owner: the 700 are the classic favourites, 200 assassins
        assertEquals(java.util.Map.of(410, 200, 230, 130, 310, 110, 130, 100, 110, 80, 420, 80), lines);
        assertEquals(410, BotCreate.plan(BotCreate.FIRST_ROSTER).path()[1]);
        assertTrue(BotCreate.plan(BotCreate.FIRST_ROSTER + 1).path()[1] != BotCreate.plan(BotCreate.FIRST_ROSTER + 2).path()[1]
                || BotCreate.plan(BotCreate.FIRST_ROSTER + 2).path()[1] != BotCreate.plan(BotCreate.FIRST_ROSTER + 3).path()[1], "lines interleave");
    }

    @Test
    void aCygnusNewcomerIsALevel1NoblesseOnTheTutorialMapWithAGmZeroAccount(@TempDir java.nio.file.Path dir) throws Exception {
        BotCreate.notes = dir;
        Connection con = fakeDb(List.of());
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class);
             MockedStatic<Server> server = Mockito.mockStatic(Server.class)) {
            db.when(DatabaseConnection::getConnection).thenReturn(con);
            Server srv = Mockito.mock(Server.class);
            server.when(Server::getInstance).thenReturn(srv);
            BotCreate.create("botCygnus1", "Rowanleaf", 0, 1, JobFamily.Family.CYGNUS);
            ArgumentCaptor<Character> made = ArgumentCaptor.forClass(Character.class);
            Mockito.verify(srv).createCharacterEntry(made.capture());
            Character c = made.getValue();
            assertEquals(1000, c.getJob().getId());
            assertEquals(1, c.getLevel());
            assertEquals(130030000, c.getMapId());
            assertEquals(1, count("UPDATE characters SET gm = 0 WHERE id = ?"));
        }
    }
}
