package server.bot.life;

import client.Character;
import client.Job;
import client.inventory.manipulator.InventoryManipulator;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.brain.BotVoice;
import server.bot.life.BotMiniGame.Kind;
import server.bot.life.BotMiniGame.Room;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotMiniGameTest {
    private static final PlayerInteractionHandler PI = new PlayerInteractionHandler();

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        BotVoice.live = false;
    }

    @AfterEach
    void clean() {
        BotMiniGame.ROOMS.clear();
        BotVoice.live = true;
    }

    private static int[][] board(String... rows) {
        int[][] b = new int[BotOmokAi.N][BotOmokAi.N];
        for (int y = 0; y < rows.length; y++) {
            for (int x = 0; x < rows[y].length(); x++) {
                b[y][x] = rows[y].charAt(x) == 'x' ? 1 : rows[y].charAt(x) == 'o' ? 2 : 0;
            }
        }
        return b;
    }

    @Test
    void omokTakesTheFiveBeforeBlocking() {
        int[][] b = new int[BotOmokAi.N][BotOmokAi.N];
        for (int x = 1; x <= 4; x++) {
            b[0][x] = 1;
        }
        for (int x = 0; x <= 3; x++) {
            b[3][x] = 2; // he has a four too, but the five is the move
        }
        int[] m = BotOmokAi.choose(b, 1, new Random(1), 1, 0);
        assertTrue(m[1] == 0 && (m[0] == 0 || m[0] == 5), m[0] + "," + m[1]);
    }

    @Test
    void omokBlocksAFour() {
        int[][] b = board("........", ".oooo...");
        b[0][0] = 1;
        int[] m = BotOmokAi.choose(b, 1, new Random(1), 1, 0);
        assertTrue(m[1] == 1 && (m[0] == 0 || m[0] == 5), m[0] + "," + m[1]);
    }

    @Test
    void omokBlocksAnOpenThree() {
        int[][] b = board(".", "...ooo", "");
        b[1][0] = 0;
        b[0][0] = 1;
        int[] m = BotOmokAi.choose(b, 1, new Random(1), 1, 0);
        assertTrue(m[1] == 1 && (m[0] == 2 || m[0] == 6), m[0] + "," + m[1]);
    }

    @Test
    void omokStartsInTheMiddleAndSeesALostPosition() {
        int[] m = BotOmokAi.choose(new int[15][15], 1, new Random(1), 1, 0);
        assertEquals(7, m[0]);
        assertEquals(7, m[1]);
        int[][] b = board("", ".ooo..", "");
        b[1][4] = 2;
        b[1][1] = b[1][2] = b[1][3] = b[1][4] = 2;
        assertTrue(BotOmokAi.lost(b, 1));
        b[1][0] = 1;
        assertFalse(BotOmokAi.lost(b, 1));
    }

    @Test
    void cardMemoryPlaysARememberedPairAndClearsTheTable() {
        Random r = new Random(5);
        BotCardMemory mem = new BotCardMemory(12, 6, 0);
        mem.seen(3, 7);
        mem.seen(9, 4);
        mem.seen(5, 7);
        assertTrue(mem.first(r) == 3 || mem.first(r) == 5);
        assertEquals(5, mem.second(3, 7, r));
        int[] deck = {0, 1, 2, 3, 4, 5, 0, 1, 2, 3, 4, 5};
        mem = new BotCardMemory(12, 6, 0);
        int turns = 0;
        while (!mem.done() && turns++ < 200) {
            int a = mem.first(r);
            mem.seen(a, deck[a]);
            int b = mem.second(a, deck[a], r);
            mem.seen(b, deck[b]);
            if (deck[a] == deck[b]) {
                mem.matched(a, b);
            }
        }
        assertTrue(mem.done());
    }

    @Test
    void theyMissAFiveOrACardNowAndThen() {
        Random r = new Random(9);
        int blocked = 0, recalled = 0, n = 4000;
        for (int i = 0; i < n; i++) {
            int[][] b = board("........", ".oooo...");
            b[0][0] = 1;
            int[] m = BotOmokAi.choose(b, 1, r, 1, BotMiniGame.MISS_PCT);
            blocked += m[1] == 1 && (m[0] == 0 || m[0] == 5) ? 1 : 0;
            BotCardMemory mem = new BotCardMemory(12, 6, BotMiniGame.MISS_PCT);
            mem.seen(3, 7);
            recalled += mem.second(5, 7, r) == 3 ? 1 : 0;
        }
        assertTrue(blocked > n * 0.75 && blocked < n * 0.95, "blocked " + blocked); // a blind move may still land on the block
        assertTrue(Math.abs(recalled / (double) n - 0.8) < 0.03, "recalled " + recalled);
    }

    private static OutPacket mode(int m) {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(m);
        return o;
    }

    private static void guest(BotSim s, OutPacket o) {
        PI.handlePacket(BotPackets.in(o), s.owner.getClient());
    }

    private static Room room(BotSim s, int item, Kind kind) throws Exception {
        InventoryManipulator.addById(s.bot.getClient(), item, (short) 1);
        Room rm = BotMiniGame.open(s.bot, new Random(3), 0, kind);
        assertNotNull(rm);
        OutPacket join = mode(4);
        join.writeInt(rm.game.getObjectId());
        join.writeByte(0);
        guest(s, join);
        assertEquals(s.owner, rm.game.getVisitor());
        return rm;
    }

    private static long run(Room rm, long now, int steps, java.util.function.BooleanSupplier until) {
        for (int i = 0; i < steps && !until.getAsBoolean(); i++) {
            now += 1000;
            BotMiniGame.step(rm, now, true);
        }
        return now;
    }

    private static long start(BotSim s, Room rm, long now) {
        BotMiniGame.step(rm, now, true);
        guest(s, mode(0x3A));
        now = run(rm, now, 30, () -> rm.playing);
        assertTrue(rm.playing);
        return now;
    }

    @Test
    @Tag("sim")
    void aMatchCardsGameRunsToTheEnd() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            Room rm = room(s, 4080100, Kind.GAME);
            assertFalse(rm.omok);
            long now = start(s, rm, 0);
            int slots = rm.game.getMatchesToWin() * 2;
            int mistakes = 2;
            for (int i = 0; i < 4000 && rm.game.isMatchInProgress(); i++) {
                now += 1000;
                BotMiniGame.step(rm, now, true);
                if (rm.botTurn || !rm.game.isMatchInProgress()) {
                    continue;
                }
                int a = -1;
                for (int k = 0; k < slots && a < 0; k++) {
                    a = rm.mem.isGone(k) ? -1 : k;
                }
                int b = -1;
                for (int k = 0; k < slots && b < 0; k++) {
                    boolean live = !rm.mem.isGone(k) && k != a;
                    boolean pair = live && rm.game.getCardId(k) == rm.game.getCardId(a);
                    b = live && pair == (mistakes == 0) ? k : -1;
                }
                mistakes = Math.max(0, mistakes - 1);
                OutPacket p1 = mode(0x44);
                p1.writeByte(1);
                p1.writeByte(a);
                guest(s, p1);
                OutPacket p2 = mode(0x44);
                p2.writeByte(0);
                p2.writeByte(b);
                guest(s, p2);
            }
            BotMiniGame.step(rm, now + 1000, true);
            assertFalse(rm.game.isMatchInProgress());
            assertFalse(rm.playing);
            assertEquals(rm.game.getMatchesToWin(), rm.botPairs + rm.guestPairs);
            assertNotNull(rm.end);
        }
    }

    @Test
    @Tag("sim")
    void anOmokGameRunsToTheEndAndTheBotWins() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            Room rm = room(s, 4080000, Kind.GAME);
            assertTrue(rm.omok);
            long now = start(s, rm, 0);
            Random r = new Random(9);
            List<int[]> free = new ArrayList<>();
            for (int y = 0; y < 15; y++) {
                for (int x = 0; x < 15; x++) {
                    free.add(new int[]{x, y});
                }
            }
            int guestPiece = 3 - rm.botPiece;
            for (int i = 0; i < 400 && rm.game.isMatchInProgress(); i++) {
                now += 1000;
                BotMiniGame.step(rm, now, true);
                if (rm.botTurn || !rm.game.isMatchInProgress()) {
                    continue;
                }
                int[] m;
                do {
                    m = free.remove(r.nextInt(free.size()));
                } while (rm.board[m[1]][m[0]] != 0);
                OutPacket o = mode(0x40);
                o.writeInt(m[0]);
                o.writeInt(m[1]);
                o.writeByte(guestPiece);
                guest(s, o);
            }
            BotMiniGame.step(rm, now + 1000, true);
            assertFalse(rm.game.isMatchInProgress());
            assertEquals(BotMiniGame.End.WIN, rm.end);
        }
    }

    @Test
    @Tag("sim")
    void aTieRequestIsAccepted() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            Room rm = room(s, 4080000, Kind.GAME);
            long now = start(s, rm, 0);
            guest(s, mode(0x32));
            run(rm, now, 30, () -> !rm.game.isMatchInProgress());
            assertFalse(rm.game.isMatchInProgress());
            assertEquals(BotMiniGame.End.TIE, rm.end);
        }
    }

    private static OutPacket chat(String text) {
        OutPacket o = mode(6);
        o.writeString(text);
        return o;
    }

    @Test
    @Tag("sim")
    @SuppressWarnings("unchecked")
    void fameObeysTheDailyRuleAndWaitsForPlease() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            java.lang.reflect.Field objects = server.maps.MapleMap.class.getDeclaredField("mapobjects");
            objects.setAccessible(true);
            ((java.util.Map<Integer, Object>) objects.get(s.map)).put(s.owner.getObjectId(), s.owner); // what addPlayer does
            BotSim.setField(s.bot, "lastmonthfameids", new ArrayList<Integer>());
            Room rm = room(s, 4080100, Kind.FAME);
            int fame = s.owner.getFame();
            guest(s, chat("fame me"));
            long now = run(rm, 0, 30, () -> false);
            assertEquals(fame, s.owner.getFame());
            guest(s, chat("fame me pls"));
            now = run(rm, now, 30, () -> false);
            assertEquals(fame + 1, s.owner.getFame());
            guest(s, chat("fame me pls"));
            run(rm, now, 30, () -> false);
            assertEquals(fame + 1, s.owner.getFame());
            assertEquals(BotMiniGame.Fame.NOT_TODAY, BotMiniGame.fame(s.bot, s.owner, true));
        }
    }

    @Test
    @Tag("sim")
    void aRoomClosesWhenIdleOrAlone() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            InventoryManipulator.addById(s.bot.getClient(), 4080100, (short) 1);
            Room rm = BotMiniGame.open(s.bot, new Random(3), 0, Kind.GAME);
            assertNotNull(rm);
            assertTrue(BotMiniGame.step(rm, BotMiniGame.IDLE_MS - 1, true));
            assertFalse(BotMiniGame.step(rm, BotMiniGame.IDLE_MS + 1, true));
            assertNull(s.bot.getMiniGame());
            Room again = BotMiniGame.open(s.bot, new Random(3), 0, Kind.GAME);
            assertNotNull(again);
            assertFalse(BotMiniGame.step(again, 10, false));
            assertNull(s.bot.getMiniGame());
        }
    }
}
