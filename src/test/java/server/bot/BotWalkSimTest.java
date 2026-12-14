package server.bot;

import client.Job;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.fight.BotFight;
import server.bot.move.BotBody;
import server.bot.move.BotMove;
import server.bot.physics.BotPhysics;
import server.life.Monster;

import java.awt.Point;
import java.awt.Rectangle;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot farming and looting never plays the walk animation without moving, never dithers on its keys, and never swings at a mob out of reach of where the viewers last saw him. */
@Tag("sim")
class BotWalkSimTest {
    private static final int RUN_MS = 60_000;
    private static final int MIN_MOVE_PX = 3; // a walk fragment moves at least this far (a 125 px/s walk covers 16 px per 130 ms)
    private static final int WINDOW_MS = BotBody.SEND_MS;
    private static final int MAX_FLIPS_PER_S = 4; // piles on both sides of a kill and the next mob turn him around a few times a second; a dither is a flip every few ticks

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static int i16(byte[] p, int at) {
        return (short) ((p[at] & 0xFF) | (p[at + 1] & 0xFF) << 8);
    }

    private static int i32(byte[] p, int at) {
        return (p[at] & 0xFF) | (p[at + 1] & 0xFF) << 8 | (p[at + 2] & 0xFF) << 16 | (p[at + 3] & 0xFF) << 24;
    }

    private static int heldDir(Field f, Bot b) {
        try {
            return f.getInt(b.move) & (BotPhysics.LEFT | BotPhysics.RIGHT);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** x, y, stance, duration, command of every fragment of the bot's MOVE_PLAYER packet (x and y only on absolute ones, else 0). */
    private static List<int[]> fragments(byte[] p) {
        List<int[]> out = new ArrayList<>();
        int n = p[10] & 0xFF, at = 11;
        for (int f = 0; f < n; f++) {
            int cmd = p[at] & 0xFF;
            int shorts = cmd == 1 || cmd == 2 || cmd == 6 ? 2 : cmd == 3 || cmd == 4 || cmd == 7 || cmd == 8 || cmd == 9 || cmd == 11 || cmd == 14 ? 3 : cmd == 15 ? 6 : 5;
            int s = at + 1 + 2 * shorts;
            boolean abs = cmd == 0 || cmd == 15;
            out.add(new int[]{abs ? i16(p, at + 1) : 0, abs ? i16(p, at + 3) : 0, p[s] & 0xFF, (p[s + 1] & 0xFF) | (p[s + 2] & 0xFF) << 8, cmd});
            at = s + 3;
        }
        return out;
    }

    private static boolean reaches(List<Point> mobs, Point pos, boolean left, int[] wp) {
        Rectangle box = BotFight.box(pos, left, new Point(wp[1], wp[2]), new Point(wp[3], wp[4]));
        return mobs.stream().anyMatch(box::contains);
    }

    @Test
    void farmingAndLootingNeverWalksInPlace() throws Exception {
        List<String> fails = new ArrayList<>();
        for (int map : new int[]{104040000, 100020000}) {
            check(map, Job.BEGINNER, 8, fails);
            check(map, Job.FIGHTER, 40, fails);
        }
        assertTrue(fails.isEmpty(), String.join("\n", fails));
    }

    @SuppressWarnings("unchecked")
    private static void check(int map, Job job, int level, List<String> fails) throws Exception {
        BotEval.Case c = new BotEval.Case("walk", new BotEval.Spec(job, level, map), map, map);
        try (BotSim s = BotEval.hunt(c)) {
            Field kf = BotMove.class.getDeclaredField("keys");
            kf.setAccessible(true);
            int[] seen = {0};
            int[] prev = {Integer.MIN_VALUE};
            int[] view = {s.bot.getPosition().x, s.bot.getPosition().y};
            int[] walkFrags = {0}, stillWalk = {0}, flips = {0}, attacks = {0}, outOfReach = {0}, outOfReachSrv = {0}, maxFlipsS = {0}, lastDir = {0};
            long t0 = BotClock.now();
            List<Long> flipAt = new ArrayList<>();
            List<String> bad = new ArrayList<>();
            List<Object[]> pending = new ArrayList<>();
            long[] lastPacket = {-1};
            int[] packets = {0}, badSum = {0}, longFrag = {0}, pickups = {0}, pickupsMoving = {0}, shortBeforeSwing = {0};
            long[] gapSum = {0};
            int[] gaps = {0}, badGap = {0};
            List<Point> mobsBefore = new ArrayList<>(); // the swing's mob may be dead by the time the packet is seen
            s.run(RUN_MS, () -> {
                long now = BotClock.now();
                int keys = heldDir(kf, s.self);
                if (keys != 0) {
                    if (lastDir[0] != 0 && keys != lastDir[0]) {
                        flips[0]++;
                        flipAt.add(now);
                    }
                    lastDir[0] = keys;
                }
                flipAt.removeIf(t -> t < now - 1000);
                maxFlipsS[0] = Math.max(maxFlipsS[0], flipAt.size());
                List<byte[]> got = s.ownerClient.got;
                for (; seen[0] < got.size(); seen[0]++) {
                    byte[] p = got.get(seen[0]);
                    int op = BotSim.opcode(p);
                    if (op == SendOpcode.MOVE_PLAYER.getValue() && i32(p, 2) == s.bot.getId()) {
                        badSum[0] += shortBeforeSwing[0]; // a short packet no swing followed
                        shortBeforeSwing[0] = 0;
                        int sum = 0;
                        for (int[] f : fragments(p)) {
                            sum += f[3];
                            if (f[3] > BotBody.QUEUE_MS) {
                                longFrag[0]++;
                            }
                        }
                        packets[0]++;
                        if (sum < WINDOW_MS - 16) { // only before an air swing: his movement goes out first, so viewers see him in the air (owner)
                            shortBeforeSwing[0]++;
                            if (bad.size() < 6) {
                                bad.add(String.format("%.1fs durations sum %d", (now - t0) / 1000.0, sum));
                            }
                        } else if (sum > BotBody.QUEUE_MS + 1) {
                            badSum[0]++;
                            if (bad.size() < 6) {
                                bad.add(String.format("%.1fs durations sum %d", (now - t0) / 1000.0, sum));
                            }
                        }
                        if (lastPacket[0] >= 0 && now - lastPacket[0] < 2 * WINDOW_MS - 40) {
                            gaps[0]++;
                            gapSum[0] += now - lastPacket[0];
                            if (now - lastPacket[0] < WINDOW_MS - 40 || now - lastPacket[0] > WINDOW_MS + 40) {
                                badGap[0]++;
                            }
                        }
                        lastPacket[0] = now;
                        for (int[] f : fragments(p)) {
                            if (f[4] != 0 && f[4] != 15) {
                                continue;
                            }
                            if ((f[2] & ~1) == 2 && f[3] >= 60) {
                                walkFrags[0]++;
                                if (prev[0] != Integer.MIN_VALUE && Math.abs(f[0] - prev[0]) < MIN_MOVE_PX) {
                                    stillWalk[0]++;
                                    if (bad.size() < 6) {
                                        bad.add(String.format("%.1fs x %d -> %d in %d ms", (now - t0) / 1000.0, prev[0], f[0], f[3]));
                                    }
                                }
                            }
                            prev[0] = f[0];
                            view[0] = f[0];
                            view[1] = f[1];
                        }
                        for (Object[] a : pending) { // he is between the two packets' positions when he swings: out of reach only if neither end reaches
                            if (!reaches((List<Point>) a[0], new Point(view[0], view[1]), (boolean) a[1], (int[]) a[2])) {
                                outOfReach[0]++;
                            }
                        }
                        pending.clear();
                    } else if (op == SendOpcode.REMOVE_ITEM_FROM_MAP.getValue() && p[2] == 2 && i32(p, 7) == s.bot.getId()) {
                        pickups[0]++;
                        if (heldDir(kf, s.self) != 0) {
                            pickupsMoving[0]++;
                        }
                    } else if (op == SendOpcode.CLOSE_RANGE_ATTACK.getValue() && i32(p, 2) == s.bot.getId()) {
                        shortBeforeSwing[0] = 0;
                        attacks[0]++;
                        int[] wp = BotFight.weapon(s.self.weapon() == null ? 0 : s.self.weapon().getItemId());
                        boolean left = !s.self.body.phys.facingRight();
                        boolean atServer = reaches(mobsBefore, s.bot.getPosition(), left, wp);
                        if (atServer && !reaches(mobsBefore, new Point(view[0], view[1]), left, wp)) {
                            pending.add(new Object[]{new ArrayList<>(mobsBefore), left, wp});
                        }
                        if (!atServer) {
                            outOfReachSrv[0]++;
                        }
                    }
                }
                mobsBefore.clear();
                for (Monster m : s.map.getAllMonsters()) {
                    mobsBefore.add(m.getPosition());
                }
                return false;
            });
            badSum[0] += shortBeforeSwing[0];
            String what = job + " L" + level + " map " + map;
            System.out.println("[walk] " + what + ": walk frags " + walkFrags[0] + ", walking in place " + stillWalk[0] + " " + bad + ", flips " + flips[0] + " (max " + maxFlipsS[0] + "/s), attacks " + attacks[0]
                    + ", out of reach of the viewers' position " + outOfReach[0] + ", of the server's " + outOfReachSrv[0] + ", kills " + s.live.kills
                    + ", packets " + packets[0] + " bad sum " + badSum[0] + ", frags over the window " + longFrag[0] + ", mean gap " + (gaps[0] == 0 ? 0 : gapSum[0] / gaps[0]) + " (off " + badGap[0] + "/" + gaps[0] + "), pickups " + pickups[0] + " while walking " + pickupsMoving[0]);
            if (!s.tickErrors.isEmpty()) {
                fails.add(what + ": Bot.tick threw " + s.tickErrors.get(0));
            }
            if (badSum[0] > 0 || longFrag[0] > 0) {
                fails.add(what + ": " + badSum[0] + " packets whose durations do not sum to " + WINDOW_MS + " ms, " + longFrag[0] + " fragments longer: " + bad);
            }
            if (gaps[0] > 0 && (Math.abs(gapSum[0] / gaps[0] - WINDOW_MS) > 8 || badGap[0] > gaps[0] / 20)) {
                fails.add(what + ": packet gaps average " + gapSum[0] / gaps[0] + " ms, " + badGap[0] + " of " + gaps[0] + " off by more than 40 ms");
            }
            if (pickups[0] >= 5 && pickupsMoving[0] * 2 < pickups[0]) {
                fails.add(what + ": " + (pickups[0] - pickupsMoving[0]) + " of " + pickups[0] + " pickups made him stand first");
            }
            if (attacks[0] <= 5) {
                fails.add(what + ": barely attacked");
            }
            if (stillWalk[0] > walkFrags[0] / 100) {
                fails.add(what + ": " + stillWalk[0] + " of " + walkFrags[0] + " walk fragments do not move: " + bad);
            }
            if (maxFlipsS[0] > MAX_FLIPS_PER_S) {
                fails.add(what + ": " + maxFlipsS[0] + " left/right flips in one second");
            }
            if (outOfReach[0] > 0) {
                fails.add(what + ": " + outOfReach[0] + " swings the viewers saw from out of reach (his position there lags his real one)");
            }
        }
    }
}
