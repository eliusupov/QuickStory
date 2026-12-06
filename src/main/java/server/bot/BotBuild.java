package server.bot;

import client.Character;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.processor.stat.AssignAPProcessor;
import client.processor.stat.AssignSPProcessor;
import constants.skills.Fighter;
import constants.skills.Warrior;

import java.util.function.IntUnaryOperator;

/** Spends the bot's AP and SP like a classic Warrior -> Fighter. */
public final class BotBuild {
    private static final int STR = 64;
    private static final int DEX = 128;
    // v84 Skill.wz ids; constants.skills.Warrior still has the old v83 ones for these three
    private static final int IRON_BODY = 1001003;
    private static final int POWER_STRIKE = 1001004;
    private static final int SLASH_BLAST = 1001005;
    // ayumilove.net has no classic Fighter page (its guides are post-Big Bang); this is the well-known classic order:
    // STR with DEX at 1/4 of STR, then mastery -> booster -> final attack -> rage -> power guard.
    private static final int[][] SWORD = {
            {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 20}, {SLASH_BLAST, 20}, {IRON_BODY, 20},
            {Fighter.SWORD_MASTERY, 20}, {Fighter.SWORD_BOOSTER, 20}, {Fighter.FINAL_ATTACK_SWORD, 30},
            {Fighter.RAGE, 20}, {Fighter.POWER_GUARD, 30}};
    private static final int[][] AXE = {
            {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 20}, {SLASH_BLAST, 20}, {IRON_BODY, 20},
            {Fighter.AXE_MASTERY, 20}, {Fighter.AXE_BOOSTER, 20}, {Fighter.FINAL_ATTACK_AXE, 30},
            {Fighter.RAGE, 20}, {Fighter.POWER_GUARD, 30}};

    private BotBuild() {
    }

    static int nextAp(int str, int dex) {
        return dex * 4 < str ? DEX : STR;
    }

    /** First skill below its target that the job can hold, or 0. */
    static int nextSkill(IntUnaryOperator levelOf, int job, boolean axe) {
        for (int[] s : axe ? AXE : SWORD) {
            if (s[0] / 10000 <= job && levelOf.applyAsInt(s[0]) < s[1]) {
                return s[0];
            }
        }
        return 0;
    }

    public static void spend(Character chr) {
        int job = chr.getJob().getId();
        if (job != 100 && job != 110) {
            return;
        }
        Client c = chr.getClient();
        for (int ap = chr.getRemainingAp(); ap > 0; ap--) {
            AssignAPProcessor.APAssignAction(c, nextAp(chr.getStr(), chr.getDex()));
        }
        Item weapon = chr.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        boolean axe = weapon != null && (weapon.getItemId() / 10000 == 131 || weapon.getItemId() / 10000 == 141);
        for (int sp = chr.getRemainingSp(); sp > 0; sp--) {
            int skill = nextSkill(chr::getSkillLevel, job, axe);
            if (skill == 0) {
                return;
            }
            AssignSPProcessor.SPAssignAction(c, skill);
        }
    }
}
