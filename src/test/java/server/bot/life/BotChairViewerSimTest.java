package server.bot.life;

import client.Character;
import client.Job;
import constants.id.ItemId;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.move.BotBody;
import server.bot.party.BotFollow;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A viewer's client (v84): showChair only says which chair (0x9b25fc); it is drawn or taken away when a type 11 fragment of his movement plays (0x9c0375). While it is drawn no fragment may move him and he may not swing. */
@Tag("sim")
class BotChairViewerSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    static final class Viewer {
        final BotSim s;
        final Map<Integer, Integer> chair = new HashMap<>();
        final Map<Integer, Point> at = new HashMap<>();
        final Map<Integer, Long> end = new HashMap<>(), moveEnd = new HashMap<>();
        final List<String> bad = new ArrayList<>();
        final List<String> trace = new ArrayList<>();
        final Map<Integer, Integer> had = new HashMap<>(), told = new HashMap<>(); // told: the last showChair
        final Map<Integer, Long> goneAt = new HashMap<>(); // when the viewer sees his chair go
        int seen, movesSeated;

        Viewer(BotSim s) {
            this.s = s;
            seen = s.ownerClient.got.size();
        }

        private static int i16(byte[] p, int i) {
            return (short) ((p[i] & 0xFF) | (p[i + 1] & 0xFF) << 8);
        }

        /** He (re)joins the map while `b` is where he is: the spawn packet carries the chair, and his queue is empty. */
        void join(Character b) {
            chair.put(b.getId(), b.getChair() >= 1000000 ? b.getChair() : 0);
            told.put(b.getId(), chair.get(b.getId()));
            goneAt.remove(b.getId());
            trace.add(BotClock.now() + " bot " + b.getId() + " viewer joins with " + chair.get(b.getId()));
            at.remove(b.getId());
            end.remove(b.getId());
            moveEnd.remove(b.getId());
        }

        void sync(Character b) {
            if (b.getMap() != s.map) {
                chair.remove(b.getId());
                return;
            }
            if (!chair.containsKey(b.getId())) {
                join(b);
            }
            int now = b.getChair();
            if (had.getOrDefault(b.getId(), -1) != now) {
                trace.add(BotClock.now() + " bot " + b.getId() + " server chair " + had.getOrDefault(b.getId(), -1) + " -> " + now + " pos " + b.getPosition());
                had.put(b.getId(), now);
            }
            int shown = chair.getOrDefault(b.getId(), 0);
            if ((shown != 0) != (b.getChair() >= 1000000)) {
                if (bad.isEmpty()) {
                    bad.addAll(trace.subList(Math.max(0, trace.size() - 14), trace.size()));
                }
                bad.add("bot " + b.getId() + " viewer draws chair " + shown + " but he has " + b.getChair());
            }
        }

        void drain() {
            List<byte[]> got;
            synchronized (s.ownerClient) {
                got = new ArrayList<>(s.ownerClient.got.subList(seen, s.ownerClient.got.size()));
                seen += got.size();
            }
            for (byte[] p : got) {
                int op = BotSim.opcode(p);
                int cid = (p[2] & 0xFF) | (p[3] & 0xFF) << 8 | (p[4] & 0xFF) << 16 | (p[5] & 0xFF) << 24;
                if (op == SendOpcode.SHOW_CHAIR.getValue()) {
                    int item = (p[6] & 0xFF) | (p[7] & 0xFF) << 8 | (p[8] & 0xFF) << 16 | (p[9] & 0xFF) << 24;
                    told.put(cid, item);
                    trace.add(BotClock.now() + " bot " + cid + " viewer gets showChair " + item);
                    if (item != 0 && moveEnd.getOrDefault(cid, 0L) > BotClock.now()) {
                        bad.add("bot " + cid + " chair shown " + (moveEnd.get(cid) - BotClock.now()) + " ms before the viewer has seen him stop");
                    }
                } else if ((op == SendOpcode.CLOSE_RANGE_ATTACK.getValue() || op == SendOpcode.RANGED_ATTACK.getValue() || op == SendOpcode.MAGIC_ATTACK.getValue()
                        || op == SendOpcode.SKILL_EFFECT.getValue()) && (chair.getOrDefault(cid, 0) != 0 || op != SendOpcode.SKILL_EFFECT.getValue() && goneAt.getOrDefault(cid, 0L) > BotClock.now())) {
                    bad.add("bot " + cid + " swings or casts (" + java.util.Arrays.stream(SendOpcode.values()).filter(o -> o.getValue() == op).findFirst().orElse(null) + ") under the chair " + chair.get(cid));
                } else if (op == SendOpcode.SPAWN_PLAYER.getValue()) {
                    at.remove(cid);
                    trace.add(BotClock.now() + " bot " + cid + " viewer gets spawn");
                } else if (op == SendOpcode.REMOVE_PLAYER_FROM_MAP.getValue()) {
                    trace.add(BotClock.now() + " bot " + cid + " viewer gets remove");
                } else if (op == SendOpcode.MOVE_PLAYER.getValue()) {
                    move(cid, p);
                }
            }
        }

        private void move(int cid, byte[] p) {
            long t = Math.max(BotClock.now(), end.getOrDefault(cid, 0L));
            int n = p[10] & 0xFF, i = 11;
            for (int f = 0; f < n && i < p.length; f++) {
                int cmd = p[i] & 0xFF, len;
                int x = 0, y = 0, vx = 0, vy = 0, stance;
                boolean abs = false;
                switch (cmd) {
                    case 1, 2, 6 -> {
                        vx = i16(p, i + 1);
                        vy = i16(p, i + 3);
                        stance = p[i + 5] & 0xFF;
                        len = 8;
                    }
                    case 3, 4, 7, 8, 9, 11 -> {
                        stance = p[i + 7] & 0xFF;
                        len = 10;
                    }
                    case 14 -> {
                        vx = i16(p, i + 1);
                        vy = i16(p, i + 3);
                        stance = p[i + 7] & 0xFF;
                        len = 10;
                    }
                    default -> {
                        abs = true;
                        x = i16(p, i + 1);
                        y = i16(p, i + 3);
                        vx = i16(p, i + 5);
                        vy = i16(p, i + 7);
                        len = cmd == 15 ? 16 : 14;
                        stance = p[i + len - 3] & 0xFF;
                    }
                }
                Point last = at.get(cid);
                if (cmd == 11) {
                    if (chair.getOrDefault(cid, 0) != 0 && told.getOrDefault(cid, 0) == 0) {
                        goneAt.put(cid, t);
                    }
                    chair.put(cid, told.getOrDefault(cid, 0));
                    i += len;
                    continue;
                }
                boolean seated = chair.getOrDefault(cid, 0) != 0;
                boolean moving = vx != 0 || vy != 0 || !abs || cmd == 15 || abs && last != null && !last.equals(new Point(x, y));
                boolean sitStance = stance == 20 || stance == 21;
                if (seated && (moving || !(sitStance || stance == 4 || stance == 5 || stance == 8 || stance == 9))) {
                    bad.add("bot " + cid + " chair " + chair.get(cid) + " cmd " + cmd + " stance " + stance + " v " + vx + "," + vy + " at " + x + "," + y + " was " + last);
                    movesSeated++;
                }
                t += p[i + len - 2] & 0xFF | (p[i + len - 1] & 0xFF) << 8;
                if (moving) {
                    moveEnd.put(cid, t);
                }
                if (sitStance && moving) {
                    bad.add("bot " + cid + " sit stance " + stance + " in a moving fragment cmd " + cmd + " v " + vx + "," + vy + " at " + x + "," + y + " was " + last);
                }
                if (abs) {
                    at.put(cid, new Point(x, y));
                }
                i += len;
            }
            end.put(cid, t);
        }
    }

    private static Bot town(BotSim s, Bot b) throws Exception {
        Character c = b.bot;
        BotSim.setField(c, "awayFromWorld", new AtomicBoolean(false));
        relaxer(c);
        b.lead(null);
        BotWorld.Res r = new BotWorld.Res(c.getId(), 1, c.getName(), c.getJob().getId());
        r.on = true;
        r.act = BotLife.Activity.TOWN;
        r.actEnd = Long.MAX_VALUE;
        r.townMap = s.map.getId();
        BotWorld.RES.put(c.getId(), r);
        return b;
    }

    private void townLife(int mapId) throws Exception {
        try (BotSim s = new BotSim(true, mapId, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            List<Bot> bots = new ArrayList<>();
            bots.add(town(s, s.self));
            for (int i = 1; i < 4; i++) {
                bots.add(town(s, s.addBot(100 + i, "B" + i, new Point(0, 0), Job.values()[i % 3 == 0 ? 0 : 1], 50)));
            }
            Random r = new Random(7);
            Viewer v = new Viewer(s);
            int sits = 0;
            for (long t = 0; t < 4 * 60_000; t += BotSim.STEP_MS) {
                s.run(BotSim.STEP_MS, () -> false);
                for (Bot b : bots) {
                    if (r.nextInt(900) == 0 && b.bot.getChair() < 0) {
                        BotChair.sit(b.bot);
                    }
                }
                v.drain();
                if (r.nextInt(400) == 0) {
                    Bot b = bots.get(r.nextInt(bots.size()));
                    v.join(b.bot);
                }
                for (Bot b : bots) {
                    v.sync(b.bot);
                    if (b.bot.getChair() >= 1000000 && v.chair.getOrDefault(b.bot.getId(), 0) != 0) {
                        sits++;
                    }
                }
            }
            BotWorld.RES.clear();
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            assertTrue(sits > 80, "seated bot-steps " + sits);
            assertTrue(v.bad.isEmpty(), v.bad.size() + " bad: " + v.bad.subList(0, Math.min(16, v.bad.size())));
        }
    }

    @Test
    void aTownLifeNeverMovesABotThatTheViewerDrawsSitting() throws Exception {
        townLife(100000000);
    }

    @Test
    void aFreeMarketLifeNeverMovesABotThatTheViewerDrawsSitting() throws Exception {
        townLife(constants.id.MapId.FM_ENTRANCE);
    }

    @Test
    void aReplayedLeaderWalkStandsASeatedBotBeforeHeMoves() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            BotSim.setField(s.bot, "awayFromWorld", new AtomicBoolean(false));
            relaxer(s.bot);
            assertTrue(s.run(5000, () -> s.self.body != null && !s.self.body.busy()));
            s.run(300, () -> false);
            BotChair.sit(s.bot);
            s.run(300, () -> false);
            assertEquals(ItemId.RELAXER, s.bot.getChair());
            Viewer v = new Viewer(s);
            v.join(s.bot);
            Point p = s.bot.getPosition();
            byte[] data = BotBody.encode(List.of(new int[]{0, p.x + 60, p.y, 120, 0, 0, 2, 400, 0}));
            s.self.follow.queue.add(new BotFollow.Move(BotClock.now(), s.map.getId(), new Point(p.x + 60, p.y), 2, data));
            s.run(600, () -> false);
            v.drain();
            assertTrue(v.bad.isEmpty(), v.bad.toString());
            assertEquals(Math.max(0, s.bot.getChair()), v.chair.get(s.bot.getId()));
        }
    }

    @Test
    void aRushOrTeleportOnTheSpotStandsASeatedBotBeforeHeMoves() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            s.self.stay = true;
            BotSim.setField(s.bot, "awayFromWorld", new AtomicBoolean(false));
            relaxer(s.bot);
            assertTrue(s.run(5000, () -> s.self.body != null && !s.self.body.busy()));
            s.run(300, () -> false);
            BotChair.sit(s.bot);
            s.run(300, () -> false);
            assertEquals(ItemId.RELAXER, s.bot.getChair());
            Viewer v = new Viewer(s);
            v.join(s.bot);
            s.self.body.rush(s.bot.getPosition().x + 50, s.bot.getPosition().y);
            s.run(300, () -> false);
            v.drain();
            assertTrue(v.bad.isEmpty(), v.bad.toString());
            assertTrue(s.bot.getChair() < 0);
            assertEquals(0, v.chair.get(s.bot.getId()));
        }
    }

    /** owner: bots still walked about seated: whatever path moves him, a move off his seat stands him first, as the client cancels its chair before it walks; a move on the spot does not. */
    @Test
    void aMoveOffHisSeatStandsHimAMoveOnTheSpotDoesNot() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            s.self.stay = true;
            BotSim.setField(s.bot, "awayFromWorld", new AtomicBoolean(false));
            relaxer(s.bot);
            assertTrue(s.run(5000, () -> s.self.body != null && !s.self.body.busy()));
            s.run(300, () -> false);
            BotChair.sit(s.bot);
            assertEquals(ItemId.RELAXER, s.bot.getChair());
            net.packet.Packet move = new net.packet.ByteBufOutPacket(net.opcodes.SendOpcode.MOVE_PLAYER);
            BotChair.beforeBroadcast(s.bot, move);
            assertEquals(ItemId.RELAXER, s.bot.getChair(), "a move on the spot: still seated");
            Point p = s.bot.getPosition();
            s.bot.setPosition(new Point(p.x + 40, p.y));
            BotChair.beforeBroadcast(s.bot, move);
            assertTrue(s.bot.getChair() < 0, "moved off his seat: he stood up first");
        }
    }

    static void relaxer(client.Character c) {
        client.inventory.manipulator.InventoryManipulator.addById(c.getClient(), ItemId.RELAXER, (short) 1);
    }
}
