package server.bot.fight;

import client.Job;
import client.SkillFactory;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import server.bot.Bot;
import server.bot.BotSim;
import server.bot.physics.BotPhysics;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shooters stand off at the weapon's reach: most shots leave from far out, few from under the job's engage_min_px. */
@org.junit.jupiter.api.Tag("sim")
class BotRangedSpacingSimTest {
    private static final int PIG = 4240000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @ParameterizedTest
    @EnumSource(value = Job.class, names = {"ASSASSIN", "HUNTER", "CROSSBOWMAN", "GUNSLINGER"})
    void shotsLeaveFromFarOut(Job job) throws Exception {
        List<Integer> dist = new ArrayList<>();
        int range = 0, min = 0;
        for (int seed = 1; seed <= 24; seed++) { // where the pigs wander decides one run: 6 failed by chance now and then
            try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), job, 40).live(seed)) {
            s.live.respawn = false;
            s.bot.changeSkillLevel(SkillFactory.getSkill(4000001), (byte) 8, 8, -1);
            s.bot.changeSkillLevel(SkillFactory.getSkill(3000002), (byte) 8, 8, -1);
            for (int x : new int[]{500, 700}) {
                s.mob(PIG, x, 215).addHp(60000);
            }
            int wt = BotFight.weaponType(s.self.weapon().getItemId());
            range = BotRanged.basicRangePx(s.bot, wt);
            min = BotRanged.Spacing.of(job.getId()).engageMinPx();
            int[] seen = {0, -1};
            int before = dist.size();
            s.run(120_000, () -> {
                int n = shots(s);
                if (n > seen[0]) {
                    seen[0] = n;
                    dist.add(seen[1]);
                }
                seen[1] = s.bot.getMap().getAllMonsters().stream().filter(Monster::isAlive).mapToInt(m -> Math.abs(m.getPosition().x - s.bot.getPosition().x)).min().orElse(-1);
                return dist.size() - before >= 40 || s.bot.getMap().getAllMonsters().stream().noneMatch(Monster::isAlive);
            });
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            }
        }
        dist.sort(null);
        int least = min;
        double reach = range * 0.4;
        long close = dist.stream().filter(d -> d < least).count();
        long far = dist.stream().filter(d -> d >= reach).count();
        System.out.println("[spacing " + job + "] range " + range + " engageMin " + min + " shots " + dist.size()
                + " p10 " + p(dist, 10) + " median " + p(dist, 50) + " p90 " + p(dist, 90) + " under-min " + close + " beyond-40% " + far);
        assertTrue(dist.size() >= 90, "BUG: only " + dist.size() + " shots");
        assertTrue(far * 100 >= dist.size() * 70, "BUG: " + job + " shoots from close up, median " + p(dist, 50) + " of range " + range);
        assertTrue(close * 100 <= dist.size() * 10, "BUG: " + job + " shoots from under engageMin " + min + ": " + close + " of " + dist.size());
    }

    @ParameterizedTest
    @EnumSource(value = Job.class, names = {"GUNSLINGER", "FIGHTER"})
    void jumpAttacksFollowTheClass(Job job) throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(500, 215), new Point(150, 215), job, 40)) {
            Bot.rng = new java.util.Random(7);
            s.mob(PIG, 840, 215);
            int[] n = {0, 0, 0};
            s.run(90_000, () -> {
                int now = shots(s);
                if (now > n[0]) {
                    n[0] = now;
                    n[1] += s.self.body.phys.onGround() ? 0 : 1;
                }
                return n[0] >= 120;
            });
            double rate = n[1] / (double) Math.max(1, n[0]);
            System.out.println("[jump " + job + "] shots " + n[0] + " airborne " + n[1] + " rate " + rate);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(n[0] >= 60, "BUG: only " + n[0] + " attacks");
            double nominal = BotRanged.Spacing.of(job.getId()).jumpAttackRate();
            assertTrue(Math.abs(rate - nominal) < 0.12, "BUG: " + job + " jump-attack rate " + rate + " vs " + nominal);
        }
    }

    @org.junit.jupiter.api.Test
    void assassinJumpThrowsComeEarlyMidOrAtTheTop() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(500, 215), new Point(150, 215), Job.ASSASSIN, 40)) {
            Bot.rng = new java.util.Random(7);
            s.mob(PIG, 840, 215);
            int[] n = {0, 0, 0, 0, 0, 0}; // throws, airborne throws, early throws, jumps, airborne last tick, throws at the top
            s.run(60_000, () -> {
                boolean air = !s.self.body.phys.onGround();
                n[3] += air && n[4] == 0 ? 1 : 0;
                n[4] = air ? 1 : 0;
                int now = shots(s);
                if (now > n[0]) {
                    n[0] = now;
                    n[1] += air ? 1 : 0;
                    n[2] += air && s.self.body.phys.vspeedPxPerSec() < -0.3 * BotPhysics.JUMP_PX_S ? 1 : 0;
                    n[5] += air && s.self.body.phys.vspeedPxPerSec() >= 0 ? 1 : 0;
                }
                return n[0] >= 40;
            });
            System.out.println("[jump-throw] throws " + n[0] + " airborne " + n[1] + " early " + n[2] + " top " + n[5] + " jumps " + n[3]);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(n[0] >= 40, "BUG: only " + n[0] + " throws");
            assertTrue(n[1] * 10 >= n[0] * 8, "BUG: only " + n[1] + " of " + n[0] + " throws in the air");
            assertTrue(n[2] >= 3 && n[5] >= 3, "owner: some throws early in the jump, some at its top: early " + n[2] + " top " + n[5]);
            assertTrue(n[3] <= n[1] + 3, "BUG: " + n[3] + " jumps for " + n[1] + " air throws");
        }
    }

    @org.junit.jupiter.api.Test
    void assassinShootsAMobOnTheLedgeAboveFromBelow() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(-130, 125), new Point(-150, 125), Job.ASSASSIN, 40)) {
            Bot.rng = new java.util.Random(7);
            s.mob(PIG, -20, 65);
            int[] low = {0};
            int[] n = {0};
            s.run(20_000, () -> {
                int now = shots(s);
                if (now > n[0]) {
                    n[0] = now;
                    low[0] += s.bot.getPosition().y > 65 ? 1 : 0;
                }
                return low[0] > 0;
            });
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(low[0] > 0, "BUG: never shot the ledge mob from below, " + n[0] + " shots");
        }
    }

    /** The mob stands on the ledge above: he climbs to it by jumps, and any swing that falls inside such a jump is an air attack. */
    @ParameterizedTest
    @EnumSource(value = Job.class, names = {"FP_WIZARD", "CLERIC", "HUNTER", "CROSSBOWMAN", "FIGHTER", "BANDIT", "GUNSLINGER", "ASSASSIN"})
    void airAttacksFollowTheClassOnARouteHop(Job job) throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(-200, 215), new Point(-220, 215), job, 40)) {
            Bot.rng = new java.util.Random(7);
            s.mob(PIG, -40, 65);
            int[] n = {0, 0};
            s.run(40_000, () -> {
                int now = shots(s);
                if (now > n[0]) {
                    n[0] = now;
                    n[1] += s.self.body.phys.onGround() ? 0 : 1;
                }
                return n[0] >= 40;
            });
            System.out.println("[air " + job + "] attacks " + n[0] + " airborne " + n[1]);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(n[0] >= 25, "BUG: " + job + " only attacked " + n[0] + " times");
            if (!BotEngage.airborneAttacks(job.getId())) {
                org.junit.jupiter.api.Assertions.assertEquals(0, n[1], "BUG: " + job + " attacked in the air " + n[1] + " of " + n[0]);
            } else if (job == Job.ASSASSIN) {
                assertTrue(n[1] >= 3, "BUG: assassin air attacks " + n[1] + " of " + n[0]);
            } else {
                assertTrue(n[1] * 10 <= n[0], "BUG: " + job + " attacks mostly on the ground, got " + n[1] + " of " + n[0] + " in the air");
            }
        }
    }

    private static int p(List<Integer> sorted, int pct) {
        return sorted.isEmpty() ? -1 : sorted.get(Math.min(sorted.size() - 1, sorted.size() * pct / 100));
    }

    private static int shots(BotSim s) {
        int n = 0;
        synchronized (s.ownerClient) {
            for (byte[] p : s.ownerClient.got) {
                int op = (p[0] & 0xFF) | (p[1] & 0xFF) << 8;
                int id = (p[2] & 0xFF) | (p[3] & 0xFF) << 8 | (p[4] & 0xFF) << 16 | (p[5] & 0xFF) << 24;
                if ((op == SendOpcode.RANGED_ATTACK.getValue() || op == SendOpcode.MAGIC_ATTACK.getValue() || op == SendOpcode.CLOSE_RANGE_ATTACK.getValue()) && id == s.bot.getId()) {
                    n++;
                }
            }
        }
        return n;
    }
}
