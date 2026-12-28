package server.bot.fight;

import client.Job;
import client.Skill;
import client.SkillFactory;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import server.bot.BotSim;
import server.bot.life.BotBuild;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a player beside a fighting Aran or Evan sees: every attack drawn to the side its mob is on, the dragon trailing without jerks. */
@Tag("sim")
class BotLooksSimTest {
    private static final int PIG = 1210100, RUN_MS = 60_000, MAP = 100020000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    /** A watching client's copy of one path (0x6a1aa0): plays the queued fragments in order, stands on an empty queue. */
    private static final class Path {
        final ArrayDeque<double[]> q = new ArrayDeque<>(); // x, y, stance, ms
        double x, y;
        int stance;

        void add(byte[] p) {
            int at = 11;
            for (int n = p[10] & 0xFF; n > 0; n--) {
                int cmd = p[at] & 0xFF;
                int shorts = cmd == 1 || cmd == 2 || cmd == 6 ? 2 : cmd == 3 || cmd == 4 || cmd == 7 || cmd == 8 || cmd == 9 || cmd == 11 || cmd == 14 ? 3 : cmd == 15 ? 6 : 5;
                int s = at + 1 + 2 * shorts;
                boolean abs = cmd == 0 || cmd == 15 || cmd == 4;
                q.add(new double[]{abs ? i16(p, at + 1) : Double.NaN, abs ? i16(p, at + 3) : Double.NaN, p[s] & 0xFF, i16(p, s + 1)});
                at = s + 3;
            }
        }

        void play(double ms) {
            while (!q.isEmpty()) {
                double[] f = q.peek();
                stance = (int) f[2];
                double share = f[3] <= ms ? 1 : ms / f[3];
                x += Double.isNaN(f[0]) ? 0 : (f[0] - x) * share;
                y += Double.isNaN(f[1]) ? 0 : (f[1] - y) * share;
                if (share < 1) {
                    f[3] -= ms;
                    return;
                }
                ms -= f[3];
                q.remove();
            }
        }

        /** The side the next frame draws him to. */
        boolean left() {
            return ((q.isEmpty() ? stance : (int) q.stream().filter(f -> f[3] > 0).findFirst().orElse(new double[]{0, 0, stance, 0})[2]) & 1) == 1;
        }
    }

    private static int i16(byte[] p, int at) {
        return (short) (p[at] & 0xFF | (p[at + 1] & 0xFF) << 8);
    }

    private static int i32(byte[] p, int at) {
        return i16(p, at) & 0xFFFF | i16(p, at + 2) << 16;
    }

    @ParameterizedTest
    @CsvSource({"ARAN4, 150, 11", "ARAN2, 60, 12", "EVAN10, 170, 13", "EVAN7, 90, 34"})
    void fightsTheWayAPlayerLooks(Job job, int level, long seed) throws Exception {
        try (BotSim s = new BotSim(false, MAP, new Point(450, 215), new Point(150, 215), job, level)) {
            Map<Integer, Integer> built = new TreeMap<>();
            for (int[] row : BotBuild.tableOf(s.bot)) {
                built.merge(row[0], row[1], Math::max);
            }
            built.forEach((id, lv) -> {
                Skill sk = SkillFactory.getSkill(id);
                s.bot.changeSkillLevel(sk, (byte) Math.min(lv, sk.getMaxLevel()), sk.getMaxLevel(), -1);
            });
            boolean evan = job.getId() / 100 == 22;
            if (evan && s.bot.getDragon() == null) {
                s.bot.createDragon();
            }
            if (evan) {
                s.bot.getDragon().setPosition(new Point(450, 215));
            }
            s.live(seed);
            for (int i = 0; i < 8; i++) { // every other one lives through many hits
                Monster m = s.mob(PIG, 100 + 80 * i, 215);
                m.addHp(i % 2 * 5_000_000);
            }
            Path body = new Path(), mir = new Path();
            body.x = mir.x = 450;
            body.y = mir.y = 215;
            int[] n = new int[10]; // attacks, drawn to the wrong side, sent to the empty side, dragon frames, dragon jumps, dragon far, -, -, read, dragon stance changes
            int[] lastX = {450}, stance = {4};
            List<Integer> skills = new ArrayList<>();
            s.run(RUN_MS, () -> {
                body.play(s.stepMs);
                mir.play(s.stepMs);
                if (evan) {
                    n[3]++;
                    n[4] += Math.abs(mir.x - lastX[0]) > 8 ? 1 : 0;
                    n[5] += Math.abs(mir.x - body.x) > 90 ? 1 : 0;
                    n[9] += (mir.stance & ~1) != (stance[0] & ~1) ? 1 : 0;
                    lastX[0] = (int) mir.x;
                    stance[0] = mir.stance;
                }
                List<byte[]> got;
                synchronized (s.ownerClient) {
                    got = new ArrayList<>(s.ownerClient.got.subList(n[8], s.ownerClient.got.size()));
                    n[8] = s.ownerClient.got.size();
                }
                for (byte[] p : got) {
                    int op = BotSim.opcode(p);
                    if (p.length < 12 || i32(p, 2) != s.bot.getId()) {
                        continue;
                    }
                    if (op == SendOpcode.MOVE_PLAYER.getValue()) {
                        body.add(p);
                    } else if (op == SendOpcode.MOVE_DRAGON.getValue()) {
                        mir.add(p);
                    } else if (op == SendOpcode.CLOSE_RANGE_ATTACK.getValue() || op == SendOpcode.RANGED_ATTACK.getValue() || op == SendOpcode.MAGIC_ATTACK.getValue()) {
                        int at = p[8] != 0 ? 13 : 9;
                        boolean left = (p[at + 2] & 0x80) != 0;
                        skills.add(p[8] != 0 ? i32(p, 9) : 0);
                        n[0]++;
                        n[1] += body.left() != left ? 1 : 0;
                        if ((p[6] & 0xF0) != 0) {
                            Monster m = s.map.getMonsterByOid(i32(p, at + 9));
                            int dx = m == null ? 0 : m.getPosition().x - s.bot.getPosition().x;
                            int sk = skills.get(skills.size() - 1);
                            boolean around = sk == BotAran.ROLLING_SPIN || sk == BotAran.COMBO_TEMPEST || sk == BotAran.OVER_DOUBLE || sk / 10000 >= 2216; // boxes on both sides of him
                            n[2] += !around && Math.abs(dx) > 40 && dx < 0 != left ? 1 : 0;
                        }
                    }
                }
                return false;
            });
            System.out.println("[looks] " + job + " attacks " + n[0] + ", drawn wrong " + n[1] + ", empty side " + n[2] + ", dragon frames " + n[3] + " jumps " + n[4] + " far " + n[5] + " stance changes " + n[9]
                    + " kills " + s.live.kills + " skills " + new java.util.TreeSet<>(skills));
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(n[0] > 10, "he fights: " + n[0]);
            assertEquals(0, n[1], "attacks the watcher sees with his back to the mob");
            assertEquals(0, n[2], "attacks to the side the mob is not on");
            assertTrue(n[4] == 0 && n[5] * 10 <= n[3], "the dragon keeps near without jumping");
        }
    }
}
