package server.bot.fight;

import client.Job;
import client.Skill;
import client.SkillFactory;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;
import server.bot.life.BotBuild;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A 4th-job Aran on immortal pigs: his combo builds from landed lines, the combo skills and the chain go through the real handlers. */
@Tag("sim")
class BotAranSimTest {
    private static final int PIG = 1210100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void buildsComboAndUsesComboSkillsAndChains() throws Exception {
        try (BotSim s = built()) {
            assertTrue(BotAttack.family(s.bot.getJob().getId(), s.self.weapon().getItemId()) instanceof BotAran, "a polearm Aran plays through BotAran");
            s.live(5);
            for (int x = 300; x <= 600; x += 50) {
                s.mob(PIG, x, 215).addHp(5_000_000); // they walk and get pushed, and outlast the combo
            }
            Set<Integer> used = new TreeSet<>();
            int[] top = {0};
            s.run(300_000, () -> {
                top[0] = Math.max(top[0], s.bot.getCombo());
                used.addAll(attacks(s));
                return used.stream().anyMatch(BotAran::triple) && used.stream().anyMatch(BotAran::finisher) && used.stream().anyMatch(BotAran::comboAttack);
            });
            System.out.println("[aran sim] top combo " + top[0] + " attacks " + used);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(top[0] >= 30 && used.stream().anyMatch(BotAran::comboAttack), "the combo builds from landed lines and buys a combo skill: " + top[0] + " " + used);
            assertTrue(used.stream().anyMatch(BotAran::triple), "a Triple Swing: " + used);
            assertTrue(used.stream().anyMatch(BotAran::finisher), "a finisher after it: " + used);
            assertTrue((used.contains(BotAran.OVER_DOUBLE) || used.contains(BotAran.OVER_TRIPLE)) && used.stream().noneMatch(x -> x == BotAran.DOUBLE_SWING || x == BotAran.TRIPLE_SWING || x == BotAran.FULL_DOUBLE || x == BotAran.FULL_TRIPLE), "Over Swing replaces Double and Triple Swing: " + used);
        }
    }

    /** With no other attack skill the combo skills are all he has: each goes out at its own count and the server spends the combo. */
    @Test
    void spendsTheComboOnTheSkillItBuys() throws Exception {
        for (int[] c : new int[][]{{30, BotAran.COMBO_SMASH}, {100, BotAran.COMBO_FENRIR}, {200, BotAran.COMBO_TEMPEST}}) {
            try (BotSim s = built()) {
                for (int id : new int[]{21000002, 21100001, 21100002, 21110003, 21110006, 21110007, 21110008, 21120005, 21120009, 21120010, 21100005, 21120007}) {
                    s.bot.changeSkillLevel(SkillFactory.getSkill(id), (byte) 0, 0, -1);
                }
                s.mob(PIG, 300, 215);
                s.mob(PIG, 330, 215);
                s.bot.setCombo((short) c[0]);
                Set<Integer> used = new TreeSet<>();
                int[] left = {-1};
                s.run(60_000, () -> {
                    used.addAll(attacks(s));
                    if (used.contains(c[1])) {
                        left[0] = s.bot.getCombo();
                    }
                    return left[0] >= 0;
                });
                assertTrue(left[0] >= 0, "combo " + c[0] + " should send " + c[1] + ": " + used);
                assertTrue(left[0] < c[0], "the server spent the combo: " + left[0]);
            }
        }
    }

    private static BotSim built() throws Exception {
        BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.ARAN4, 150);
        {
            for (Item spare : new ArrayList<>(s.bot.getInventory(InventoryType.EQUIP).list())) {
                s.bot.getInventory(InventoryType.EQUIP).removeSlot(spare.getPosition());
            }
            Map<Integer, Integer> built = new TreeMap<>();
            for (int[] row : BotBuild.tableOf(s.bot)) {
                built.merge(row[0], row[1], Math::max);
            }
            built.forEach((id, lv) -> {
                Skill sk = SkillFactory.getSkill(id);
                s.bot.changeSkillLevel(sk, (byte) Math.min(lv, sk.getMaxLevel()), sk.getMaxLevel(), -1);
            });
        }
        return s;
    }

    private static Set<Integer> attacks(BotSim s) {
        Set<Integer> out = new TreeSet<>();
        int close = SendOpcode.CLOSE_RANGE_ATTACK.getValue(), ranged = SendOpcode.RANGED_ATTACK.getValue();
        synchronized (s.ownerClient) {
            for (byte[] p : s.ownerClient.got) {
                int op = (p[0] & 0xFF) | (p[1] & 0xFF) << 8;
                if (p.length >= 11 && (op == close || op == ranged) && (p[2] & 0xFF | (p[3] & 0xFF) << 8 | (p[4] & 0xFF) << 16 | (p[5] & 0xFF) << 24) == s.bot.getId()) {
                    out.add((p[8] & 0xFF) > 0 ? (p[9] & 0xFF) | (p[10] & 0xFF) << 8 | (p[11] & 0xFF) << 16 | (p[12] & 0xFF) << 24 : 0);
                }
            }
        }
        return out;
    }
}
