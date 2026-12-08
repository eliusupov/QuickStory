package server.bot;

import client.Job;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** One sim per class family: a seeded level-30 bot of the job hits pigs next to him with a skill of his family (sim mobs do not die). */
class BotFamilySimTest {
    private static final int PIG = 1210100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @ParameterizedTest
    @EnumSource(value = Job.class, names = {"FIGHTER", "HUNTER", "ASSASSIN", "GUNSLINGER", "FP_WIZARD", "CLERIC", "BRAWLER"})
    void killsWithItsSkills(Job job) throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), job, 30)) {
            s.kit(4000, 1500, 100, 100);
            List<Monster> mobs = new ArrayList<>();
            for (int x : new int[]{330, 380, 430}) {
                mobs.add(s.mob(PIG, x, 215));
            }
            long hp = mobs.stream().mapToLong(Monster::getHp).sum();
            s.run(8000, () -> skills(s).stream().filter(k -> k != 0).count() >= 5);
            List<Integer> skills = skills(s);
            System.out.println("[family " + job + "] attacks " + skills);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(mobs.stream().mapToLong(Monster::getHp).sum() < hp, "BUG: " + job + " never hurt a pig");
            assertTrue(skills.stream().anyMatch(k -> k != 0), "BUG: " + job + " only basic attacks: " + skills);
        }
    }

    /** Skill id of every close-range / ranged / magic attack the bot broadcast (0 = basic). Same body layout for all three. */
    private static List<Integer> skills(BotSim s) {
        List<Integer> out = new ArrayList<>();
        int[] ops = {SendOpcode.CLOSE_RANGE_ATTACK.getValue(), SendOpcode.RANGED_ATTACK.getValue(), SendOpcode.MAGIC_ATTACK.getValue()};
        synchronized (s.ownerClient) {
            for (byte[] p : s.ownerClient.got) {
                int op = (p[0] & 0xFF) | (p[1] & 0xFF) << 8;
                if ((op == ops[0] || op == ops[1] || op == ops[2]) && i32(p, 2) == s.bot.getId()) {
                    out.add((p[8] & 0xFF) > 0 ? i32(p, 9) : 0);
                }
            }
        }
        return out;
    }

    private static int i32(byte[] p, int at) {
        return (p[at] & 0xFF) | (p[at + 1] & 0xFF) << 8 | (p[at + 2] & 0xFF) << 16 | (p[at + 3] & 0xFF) << 24;
    }
}
