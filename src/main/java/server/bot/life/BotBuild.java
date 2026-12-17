package server.bot.life;

import server.bot.shop.BotGear;
import server.bot.BotEvents;
import server.bot.JobFamily;
import server.bot.brain.BotData;

import client.Character;
import client.Skill;
import client.SkillFactory;
import constants.game.GameConstants;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.processor.stat.AssignAPProcessor;
import client.processor.stat.AssignSPProcessor;
import constants.skills.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/**
 * Spends the bot's AP and SP like a classic (pre-Big Bang) Explorer. One self-contained Branch per 2nd-job line: its AP rule and its SP order
 * ({skill, target level}, in spend order, cumulative per skill). Rows above the current job are skipped, so one table covers all four jobs.
 */
public final class BotBuild {
    private static final int STR = 64;
    private static final int DEX = 128;
    private static final int INT = 256;
    private static final int LUK = 512;
    // v84 Skill.wz ids; constants.skills still has the old v83 ones for these
    private static final int POWER_STRIKE = 1001004;
    private static final int SLASH_BLAST = 1001005;
    private static final int NIMBLE_BODY = 4000000;
    private static final int KEEN_EYES = 4000001;


    /** off value of the warrior AP rule (3 STR : 2 DEX until the cap). */
    static final int WARRIOR = Integer.MAX_VALUE;
    /** off value of the plain 1-in-5 rule (thieves: AyumiLove's thief page gives no numbers). */
    static final int RATIO = Integer.MIN_VALUE;

    /**
     * main / sec = AP codes (STR 64, DEX 128, INT 256, LUK 512). off: the secondary is kept at level + off (AyumiLove's archer, pirate and magician
     * rules), or WARRIOR / RATIO as above. cap = most the secondary gets (WARRIOR, RATIO; 0 = none).
     * alt = weapon types (item id / 10000) that pick spAlt instead of sp (null spAlt: one table).
     * sp[stage][variant] = rows {skill, cumulative target level} in spend order; variant 0 is AyumiLove's recommended build, the others her alternatives or the DigitalTQ pre-Big Bang guides'.
     */
    public record Branch(int main, int sec, int cap, int off, int[] alt, int[][][][] sp, int[][][][] spAlt) {
    }

    private static final int[][] WAR1 = {
            {Warrior.IMPROVED_HPREC, 5}, {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 13}, {SLASH_BLAST, 12}, {POWER_STRIKE, 20},
            {SLASH_BLAST, 20}, {Warrior.IMPROVED_HPREC, 11}};
    private static final int[][] MAG1 = {
            {Magician.ENERGY_BOLT, 1}, {Magician.IMPROVED_MP_RECOVERY, 5}, {Magician.IMPROVED_MAX_MP_INCREASE, 10},
            {Magician.MAGIC_CLAW, 11}, {Magician.IMPROVED_MP_RECOVERY, 9}, {Magician.MAGIC_CLAW, 20}, {Magician.IMPROVED_MP_RECOVERY, 16},
            {Magician.MAGIC_GUARD, 20}};
    private static final int[][] ARC1A = {
            {Archer.ARROW_BLOW, 1}, {Archer.BLESSING_OF_AMAZON, 3}, {Archer.EYE_OF_AMAZON, 8}, {Archer.CRITICAL_SHOT, 20},
            {Archer.DOUBLE_SHOT, 20}, {Archer.FOCUS, 9}};
    private static final int[][] ARC1B = {
            {Archer.ARROW_BLOW, 1}, {Archer.BLESSING_OF_AMAZON, 3}, {Archer.EYE_OF_AMAZON, 8}, {Archer.DOUBLE_SHOT, 20},
            {Archer.CRITICAL_SHOT, 20}, {Archer.BLESSING_OF_AMAZON, 12}};
    // digitaltq.com/maplestory-fighter-crusader-hero-pre-big-bang-skill-build-guide (the Warrior 1st-job build, same on its Page and Spearman pages)
    private static final int[][] WAR1_B = {
            {Warrior.IMPROVED_HPREC, 5}, {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 1}, {SLASH_BLAST, 20}, {POWER_STRIKE, 20},
            {Warrior.IMPROVED_HPREC, 11}};
    // digitaltq.com/maplestory-fire-poison-pre-big-bang-skill-build-guide (the Magician 1st-job build, same on its Ice/Lightning and Cleric pages)
    private static final int[][] MAG1_B = {
            {Magician.ENERGY_BOLT, 1}, {Magician.IMPROVED_MP_RECOVERY, 5}, {Magician.IMPROVED_MAX_MP_INCREASE, 10},
            {Magician.IMPROVED_MP_RECOVERY, 16}, {Magician.MAGIC_CLAW, 20}, {Magician.MAGIC_GUARD, 20}};
    // digitaltq.com/maplestory-archer-hunter-ranger-bowmaster-pre-big-bang-skill-build-guide (the Archer 1st-job build, same on its Crossbowman page)
    private static final int[][] ARC1C = {
            {Archer.ARROW_BLOW, 1}, {Archer.DOUBLE_SHOT, 1}, {Archer.BLESSING_OF_AMAZON, 3}, {Archer.EYE_OF_AMAZON, 8},
            {Archer.DOUBLE_SHOT, 20}, {Archer.CRITICAL_SHOT, 20}, {Archer.FOCUS, 9}};

    // AyumiLove pre-Big Bang blog (ayumilovemaple.wordpress.com): 2008/09/14/maplestory-warrior-skills/ , 2008/09/14/maplestory-fighter-skills/ , 2008/09/19/maplestory-crusader-skills/ , 2008/09/11/maplestory-hero-skills/ (one build each on her pages)
    private static final int[][] FIGHTER_S = {
            {Fighter.SWORD_MASTERY, 19}, {Fighter.FINAL_ATTACK_SWORD, 30}, {Fighter.RAGE, 20}, {Fighter.POWER_GUARD, 30},
            {Fighter.SWORD_MASTERY, 20}, {Fighter.SWORD_BOOSTER, 20}};
    private static final int[][] FIGHTER_A = {
            {Fighter.AXE_MASTERY, 19}, {Fighter.FINAL_ATTACK_AXE, 30}, {Fighter.RAGE, 20}, {Fighter.POWER_GUARD, 30},
            {Fighter.AXE_MASTERY, 20}, {Fighter.AXE_BOOSTER, 20}};
    private static final int[][] CRUSADER_S = {
            {Crusader.COMBO, 30}, {Crusader.SWORD_COMA, 30}, {Crusader.SWORD_PANIC, 30}, {Crusader.SHOUT, 30}, {Crusader.ARMOR_CRASH, 7},
            {Crusader.IMPROVING_MPREC, 20}, {Crusader.ARMOR_CRASH, 11}};
    private static final int[][] CRUSADER_A = {
            {Crusader.COMBO, 30}, {Crusader.AXE_COMA, 30}, {Crusader.AXE_PANIC, 30}, {Crusader.SHOUT, 30}, {Crusader.ARMOR_CRASH, 7},
            {Crusader.IMPROVING_MPREC, 20}, {Crusader.ARMOR_CRASH, 11}};
    private static final int[][] HERO = {
            {Hero.RUSH, 1}, {Hero.ADVANCED_COMBO, 1}, {Hero.BRANDISH, 30}, {Hero.ADVANCED_COMBO, 30}, {Hero.STANCE, 20},
            {Hero.MAPLE_WARRIOR, 9}, {Hero.RUSH, 12}, {Hero.STANCE, 30}, {Hero.MAPLE_WARRIOR, 20}, {Hero.ENRAGE, 30}, {Hero.RUSH, 30},
            {Hero.GUARDIAN, 30}, {Hero.ACHILLES, 30}, {Hero.MONSTER_MAGNET, 11}};
    // digitaltq.com/maplestory-fighter-crusader-hero-pre-big-bang-skill-build-guide
    private static final int[][] CRUSADER_S2 = {
            {Crusader.COMBO, 30}, {Crusader.SWORD_COMA, 30}, {Crusader.SWORD_PANIC, 30}, {Crusader.SHOUT, 30}, {Crusader.ARMOR_CRASH, 20},
            {Crusader.IMPROVING_MPREC, 11}};
    // digitaltq.com/maplestory-fighter-crusader-hero-pre-big-bang-skill-build-guide
    private static final int[][] CRUSADER_A2 = {
            {Crusader.COMBO, 30}, {Crusader.AXE_COMA, 30}, {Crusader.AXE_PANIC, 30}, {Crusader.SHOUT, 30}, {Crusader.ARMOR_CRASH, 20},
            {Crusader.IMPROVING_MPREC, 11}};
    // digitaltq.com/maplestory-fighter-crusader-hero-pre-big-bang-skill-build-guide
    private static final int[][] HERO_B = {
            {Hero.RUSH, 1}, {Hero.BRANDISH, 10}, {Hero.ADVANCED_COMBO, 10}, {Hero.MAPLE_WARRIOR, 10}, {Hero.BRANDISH, 30},
            {Hero.ADVANCED_COMBO, 30}, {Hero.MAPLE_WARRIOR, 20}, {Hero.STANCE, 30}, {Hero.MAPLE_WARRIOR, 30}, {Hero.ENRAGE, 30},
            {Hero.ACHILLES, 30}, {Hero.RUSH, 30}, {Hero.HEROS_WILL, 5}, {Hero.GUARDIAN, 26}};
    private static final Branch FIGHTER = new Branch(STR, DEX, 100, WARRIOR, new int[]{131, 141},
            new int[][][][]{{WAR1, WAR1_B}, {FIGHTER_S}, {CRUSADER_S, CRUSADER_S2}, {HERO, HERO_B}},
            new int[][][][]{{WAR1, WAR1_B}, {FIGHTER_A}, {CRUSADER_A, CRUSADER_A2}, {HERO, HERO_B}});

    // AyumiLove: 2008/09/14/maplestory-page-skills/ , 2008/09/19/maplestory-white-knight-skills/ , 2008/09/19/maplestory-paladin-skills/ (one build each on her pages; the Paladin page ends at level 163, Stance 30)
    private static final int[][] PAGE_S = {
            {Page.SWORD_MASTERY, 19}, {Page.FINAL_ATTACK_SWORD, 30}, {Page.THREATEN, 20}, {Page.POWER_GUARD, 30},
            {Page.SWORD_MASTERY, 20}, {Page.SWORD_BOOSTER, 20}};
    private static final int[][] PAGE_B = {
            {Page.BW_MASTERY, 19}, {Page.FINAL_ATTACK_BW, 30}, {Page.THREATEN, 20}, {Page.POWER_GUARD, 30},
            {Page.BW_MASTERY, 20}, {Page.BW_BOOSTER, 20}};
    private static final int[][] WK_S = {
            {WhiteKnight.SWORD_ICE_CHARGE, 1}, {WhiteKnight.SWORD_FIRE_CHARGE, 30}, {WhiteKnight.SWORD_ICE_CHARGE, 30},
            {WhiteKnight.SWORD_LIT_CHARGE, 30}, {WhiteKnight.CHARGE_BLOW, 30}, {WhiteKnight.IMPROVING_MP_RECOVERY, 20},
            {WhiteKnight.MAGIC_CRASH, 11}};
    private static final int[][] WK_B = {
            {WhiteKnight.BW_ICE_CHARGE, 1}, {WhiteKnight.BW_FIRE_CHARGE, 30}, {WhiteKnight.BW_ICE_CHARGE, 30},
            {WhiteKnight.BW_LIT_CHARGE, 30}, {WhiteKnight.CHARGE_BLOW, 30}, {WhiteKnight.IMPROVING_MP_RECOVERY, 20},
            {WhiteKnight.MAGIC_CRASH, 11}};
    private static final int[][] PALADIN_S = {
            {Paladin.RUSH, 1}, {Paladin.SWORD_HOLY_CHARGE, 20}, {Paladin.BLAST, 30}, {Paladin.MAPLE_WARRIOR, 9}, {Paladin.STANCE, 5},
            {Paladin.ADVANCED_CHARGE, 10}, {Paladin.HEAVENS_HAMMER, 30}, {Paladin.STANCE, 30}};
    private static final int[][] PALADIN_B = {
            {Paladin.RUSH, 1}, {Paladin.BW_HOLY_CHARGE, 20}, {Paladin.BLAST, 30}, {Paladin.MAPLE_WARRIOR, 9}, {Paladin.STANCE, 5},
            {Paladin.ADVANCED_CHARGE, 10}, {Paladin.HEAVENS_HAMMER, 30}, {Paladin.STANCE, 30}};
    // digitaltq.com/maplestory-page-white-knight-paladin-pre-big-bang-skill-build-guide
    private static final int[][] WK_S2 = {
            {WhiteKnight.SWORD_FIRE_CHARGE, 30}, {WhiteKnight.SWORD_ICE_CHARGE, 30}, {WhiteKnight.SWORD_LIT_CHARGE, 30},
            {WhiteKnight.CHARGE_BLOW, 30}, {WhiteKnight.MAGIC_CRASH, 20}, {WhiteKnight.IMPROVING_MP_RECOVERY, 11}};
    // digitaltq.com/maplestory-page-white-knight-paladin-pre-big-bang-skill-build-guide
    private static final int[][] WK_B2 = {
            {WhiteKnight.BW_FIRE_CHARGE, 30}, {WhiteKnight.BW_ICE_CHARGE, 30}, {WhiteKnight.BW_LIT_CHARGE, 30},
            {WhiteKnight.CHARGE_BLOW, 30}, {WhiteKnight.MAGIC_CRASH, 20}, {WhiteKnight.IMPROVING_MP_RECOVERY, 11}};
    // digitaltq.com/maplestory-page-white-knight-paladin-pre-big-bang-skill-build-guide
    private static final int[][] PALADIN_S2 = {
            {Paladin.RUSH, 1}, {Paladin.ADVANCED_CHARGE, 10}, {Paladin.MAPLE_WARRIOR, 10}, {Paladin.HEAVENS_HAMMER, 30},
            {Paladin.BLAST, 30}, {Paladin.STANCE, 30}, {Paladin.MAPLE_WARRIOR, 20}, {Paladin.SWORD_HOLY_CHARGE, 20},
            {Paladin.MAPLE_WARRIOR, 30}, {Paladin.ACHILLES, 30}, {Paladin.RUSH, 30}, {Paladin.HEROS_WILL, 5}, {Paladin.GUARDIAN, 26}};
    // digitaltq.com/maplestory-page-white-knight-paladin-pre-big-bang-skill-build-guide
    private static final int[][] PALADIN_B2 = {
            {Paladin.RUSH, 1}, {Paladin.ADVANCED_CHARGE, 10}, {Paladin.MAPLE_WARRIOR, 10}, {Paladin.HEAVENS_HAMMER, 30},
            {Paladin.BLAST, 30}, {Paladin.STANCE, 30}, {Paladin.MAPLE_WARRIOR, 20}, {Paladin.BW_HOLY_CHARGE, 20},
            {Paladin.MAPLE_WARRIOR, 30}, {Paladin.ACHILLES, 30}, {Paladin.RUSH, 30}, {Paladin.HEROS_WILL, 5}, {Paladin.GUARDIAN, 26}};
    private static final Branch PAGE = new Branch(STR, DEX, 100, WARRIOR, new int[]{132, 142},
            new int[][][][]{{WAR1, WAR1_B}, {PAGE_S}, {WK_S, WK_S2}, {PALADIN_S, PALADIN_S2}},
            new int[][][][]{{WAR1, WAR1_B}, {PAGE_B}, {WK_B, WK_B2}, {PALADIN_B, PALADIN_B2}});

    // AyumiLove: 2008/09/14/maplestory-spearman-skills/ , 2008/09/19/maplestory-dragon-knight-skills/ (spear-only and polearm-only builds; her hybrid build needs both weapons, not used) , 2008/09/10/maplestory-dark-knight-skills/ (Late Berserk build; Early Berserk ends at level 138, not used)
    private static final int[][] SPEARMAN_S = {
            {Spearman.SPEAR_MASTERY, 19}, {Spearman.SPEAR_BOOSTER, 6}, {Spearman.FINAL_ATTACK_SPEAR, 30}, {Spearman.SPEAR_MASTERY, 20},
            {Spearman.IRON_WILL, 3}, {Spearman.HYPER_BODY, 30}, {Spearman.SPEAR_BOOSTER, 20}, {Spearman.IRON_WILL, 20}};
    private static final int[][] SPEARMAN_P = {
            {Spearman.POLEARM_MASTERY, 19}, {Spearman.POLEARM_BOOSTER, 6}, {Spearman.FINAL_ATTACK_POLEARM, 30}, {Spearman.POLEARM_MASTERY, 20},
            {Spearman.IRON_WILL, 3}, {Spearman.HYPER_BODY, 30}, {Spearman.POLEARM_BOOSTER, 20}, {Spearman.IRON_WILL, 20}};
    private static final int[][] DRAGON_S = {
            {DragonKnight.ELEMENTAL_RESISTANCE, 1}, {DragonKnight.SPEAR_CRUSHER, 30}, {DragonKnight.DRAGON_BLOOD, 20},
            {DragonKnight.ELEMENTAL_RESISTANCE, 10}, {DragonKnight.SACRIFICE, 3}, {DragonKnight.DRAGON_ROAR, 30},
            {DragonKnight.ELEMENTAL_RESISTANCE, 20}, {DragonKnight.SPEAR_DRAGON_FURY, 30}, {DragonKnight.POWER_CRASH, 18}};
    private static final int[][] DRAGON_P = {
            {DragonKnight.ELEMENTAL_RESISTANCE, 1}, {DragonKnight.POLE_ARM_DRAGON_FURY, 30}, {DragonKnight.DRAGON_BLOOD, 20},
            {DragonKnight.ELEMENTAL_RESISTANCE, 10}, {DragonKnight.SACRIFICE, 3}, {DragonKnight.DRAGON_ROAR, 30},
            {DragonKnight.ELEMENTAL_RESISTANCE, 20}, {DragonKnight.SACRIFICE, 30}, {DragonKnight.POWER_CRASH, 18}};
    private static final int[][] DARK_KNIGHT = {
            {DarkKnight.RUSH, 1}, {DarkKnight.BEHOLDER, 10}, {DarkKnight.MAPLE_WARRIOR, 9}, {DarkKnight.AURA_OF_BEHOLDER, 25},
            {DarkKnight.ACHILLES, 10}, {DarkKnight.STANCE, 20}, {DarkKnight.ACHILLES, 20}, {DarkKnight.STANCE, 30},
            {DarkKnight.BERSERK, 20}, {DarkKnight.RUSH, 11}, {DarkKnight.HEX_OF_BEHOLDER, 20}, {DarkKnight.ACHILLES, 30},
            {DarkKnight.HEROS_WILL, 1}};
    // AyumiLove: 2008/09/10/maplestory-dark-knight-skills/ (Early Berserk build; ends at level 138, then the Late Berserk rows above: Aura / Berserk 2:1 interleave kept as Berserk first)
    private static final int[][] DARK_KNIGHT_E = {
            {DarkKnight.RUSH, 1}, {DarkKnight.BEHOLDER, 10}, {DarkKnight.AURA_OF_BEHOLDER, 10}, {DarkKnight.BERSERK, 19},
            {DarkKnight.AURA_OF_BEHOLDER, 25}, {DarkKnight.MAPLE_WARRIOR, 9}, {DarkKnight.ACHILLES, 10}, {DarkKnight.STANCE, 20},
            {DarkKnight.ACHILLES, 20}, {DarkKnight.STANCE, 30}, {DarkKnight.BERSERK, 20}, {DarkKnight.RUSH, 11},
            {DarkKnight.HEX_OF_BEHOLDER, 20}, {DarkKnight.ACHILLES, 30}, {DarkKnight.HEROS_WILL, 1}};
    // digitaltq.com/maplestory-spearman-dragon-knight-dark-knight-pre-big-bang-skill-build-guide (Rush, Aura of Beholder capped at max level)
    private static final int[][] DARK_KNIGHT_B = {
            {DarkKnight.RUSH, 1}, {DarkKnight.BERSERK, 10}, {DarkKnight.MAPLE_WARRIOR, 10}, {DarkKnight.BEHOLDER, 10},
            {DarkKnight.BERSERK, 20}, {DarkKnight.AURA_OF_BEHOLDER, 10}, {DarkKnight.STANCE, 30}, {DarkKnight.ACHILLES, 30},
            {DarkKnight.MAPLE_WARRIOR, 20}, {DarkKnight.BERSERK, 30}, {DarkKnight.AURA_OF_BEHOLDER, 25}, {DarkKnight.HEX_OF_BEHOLDER, 20},
            {DarkKnight.MAPLE_WARRIOR, 30}, {DarkKnight.MONSTER_MAGNET, 30}, {DarkKnight.RUSH, 30}};
    private static final Branch SPEARMAN = new Branch(STR, DEX, 100, WARRIOR, new int[]{144},
            new int[][][][]{{WAR1, WAR1_B}, {SPEARMAN_S}, {DRAGON_S}, {DARK_KNIGHT, DARK_KNIGHT_E, DARK_KNIGHT_B}},
            new int[][][][]{{WAR1, WAR1_B}, {SPEARMAN_P}, {DRAGON_P}, {DARK_KNIGHT, DARK_KNIGHT_E, DARK_KNIGHT_B}});

    // AyumiLove: 2008/08/17/maplestory-magician-skills/ , 2008/08/17/maplestory-fire-poison-wizard-skills/ (3 builds) , 2008/09/19/maplestory-3rd-job-fire-poison-skills/ (2 builds); she has no F/P Archmage page, the 4th-job rows are the digitaltq ones
    private static final int[][] FPW_0 = {
            {FPWizard.TELEPORT, 1}, {FPWizard.FIRE_ARROW, 30}, {FPWizard.MP_EATER, 3}, {FPWizard.MEDITATION, 20}, {FPWizard.POISON_BREATH, 30},
            {FPWizard.TELEPORT, 20}, {FPWizard.MP_EATER, 20}, {FPWizard.SLOW, 1}};
    private static final int[][] FPW_1 = {
            {FPWizard.TELEPORT, 1}, {FPWizard.FIRE_ARROW, 30}, {FPWizard.TELEPORT, 20}, {FPWizard.MP_EATER, 3}, {FPWizard.MEDITATION, 20},
            {FPWizard.MP_EATER, 20}, {FPWizard.SLOW, 20}, {FPWizard.POISON_BREATH, 11}};
    private static final int[][] FPW_2 = {
            {FPWizard.TELEPORT, 1}, {FPWizard.POISON_BREATH, 30}, {FPWizard.TELEPORT, 19}, {FPWizard.SLOW, 20}, {FPWizard.MP_EATER, 20},
            {FPWizard.MEDITATION, 20}};
    private static final int[][] FPM_0 = {
            {FPMage.ELEMENT_AMPLIFICATION, 3}, {FPMage.SEAL, 1}, {FPMage.POISON_MIST, 30}, {FPMage.SPELL_BOOSTER, 11}, {FPMage.SEAL, 20},
            {FPMage.EXPLOSION, 30}, {FPMage.ELEMENT_AMPLIFICATION, 30}, {FPMage.ELEMENT_COMPOSITION, 30}};
    private static final int[][] FPM_1 = {
            {FPMage.ELEMENT_AMPLIFICATION, 4}, {FPMage.SPELL_BOOSTER, 11}, {FPMage.EXPLOSION, 30}, {FPMage.SEAL, 1},
            {FPMage.ELEMENT_AMPLIFICATION, 30}, {FPMage.POISON_MIST, 30}, {FPMage.ELEMENT_COMPOSITION, 30}, {FPMage.SEAL, 20}};
    private static final int[][] FP_ARCH = {
            {FPArchMage.METEOR_SHOWER, 10}, {FPArchMage.MAPLE_WARRIOR, 10}, {FPArchMage.METEOR_SHOWER, 30}, {FPArchMage.MAPLE_WARRIOR, 20},
            {FPArchMage.PARALYZE, 30}, {FPArchMage.MAPLE_WARRIOR, 30}, {FPArchMage.ELQUINES, 30}, {FPArchMage.INFINITY, 30},
            {FPArchMage.FIRE_DEMON, 30}, {FPArchMage.MANA_REFLECTION, 30}, {FPArchMage.BIG_BANG, 30}, {FPArchMage.HEROS_WILL, 1}};
    // digitaltq.com/maplestory-fire-poison-pre-big-bang-skill-build-guide (Poison Breath capped at its max level)
    private static final int[][] FPW_3 = {
            {FPWizard.TELEPORT, 1}, {FPWizard.FIRE_ARROW, 30}, {FPWizard.TELEPORT, 7}, {FPWizard.MP_EATER, 20}, {FPWizard.MEDITATION, 20},
            {FPWizard.TELEPORT, 20}, {FPWizard.POISON_BREATH, 30}};
    // digitaltq.com/maplestory-fire-poison-pre-big-bang-skill-build-guide
    private static final int[][] FPM_2 = {
            {FPMage.ELEMENT_AMPLIFICATION, 1}, {FPMage.EXPLOSION, 1}, {FPMage.POISON_MIST, 30}, {FPMage.SPELL_BOOSTER, 12},
            {FPMage.EXPLOSION, 30}, {FPMage.SPELL_BOOSTER, 20}, {FPMage.ELEMENT_AMPLIFICATION, 30}, {FPMage.PARTIAL_RESISTANCE, 20},
            {FPMage.SEAL, 20}, {FPMage.ELEMENT_COMPOSITION, 1}};
    private static final Branch FIRE_POISON = new Branch(INT, LUK, 0, 3, new int[]{},
            new int[][][][]{{MAG1, MAG1_B}, {FPW_0, FPW_1, FPW_2, FPW_3}, {FPM_0, FPM_1, FPM_2}, {FP_ARCH}}, null);

    // AyumiLove: 2008/08/17/maplestory-magician-skills/ , 2008/08/18/maplestory-icelightning-wizard-skills/ (3 builds) , 2008/09/19/maplestory-3rd-job-ice-lightning-skills/ (2 builds); no I/L Archmage page, the 4th-job rows are the digitaltq ones
    private static final int[][] ILW_0 = {
            {ILWizard.TELEPORT, 1}, {ILWizard.COLD_BEAM, 30}, {ILWizard.MP_EATER, 3}, {ILWizard.MEDITATION, 20}, {ILWizard.THUNDERBOLT, 30},
            {ILWizard.TELEPORT, 20}, {ILWizard.MP_EATER, 20}, {ILWizard.SLOW, 1}};
    private static final int[][] ILW_1 = {
            {ILWizard.TELEPORT, 1}, {ILWizard.THUNDERBOLT, 30}, {ILWizard.MP_EATER, 3}, {ILWizard.MEDITATION, 20}, {ILWizard.COLD_BEAM, 30},
            {ILWizard.TELEPORT, 20}, {ILWizard.MP_EATER, 20}, {ILWizard.SLOW, 1}};
    private static final int[][] ILW_2 = {
            {ILWizard.TELEPORT, 1}, {ILWizard.THUNDERBOLT, 30}, {ILWizard.TELEPORT, 20}, {ILWizard.MP_EATER, 3}, {ILWizard.MEDITATION, 20},
            {ILWizard.MP_EATER, 20}, {ILWizard.SLOW, 20}, {ILWizard.COLD_BEAM, 11}};
    private static final int[][] ILM_0 = {
            {ILMage.ICE_STRIKE, 30}, {ILMage.ELEMENT_AMPLIFICATION, 3}, {ILMage.SPELL_BOOSTER, 11}, {ILMage.ELEMENT_COMPOSITION, 30},
            {ILMage.THUNDER_SPEAR, 30}, {ILMage.PARTIAL_RESISTANCE, 1}, {ILMage.ELEMENT_AMPLIFICATION, 30}, {ILMage.SEAL, 19}};
    private static final int[][] ILM_1 = {
            {ILMage.ICE_STRIKE, 30}, {ILMage.ELEMENT_AMPLIFICATION, 3}, {ILMage.SPELL_BOOSTER, 20}, {ILMage.ELEMENT_AMPLIFICATION, 30},
            {ILMage.ELEMENT_COMPOSITION, 30}, {ILMage.SEAL, 20}, {ILMage.PARTIAL_RESISTANCE, 20}};
    private static final int[][] IL_ARCH = {
            {ILArchMage.BLIZZARD, 10}, {ILArchMage.MAPLE_WARRIOR, 10}, {ILArchMage.BLIZZARD, 30}, {ILArchMage.MAPLE_WARRIOR, 20},
            {ILArchMage.CHAIN_LIGHTNING, 30}, {ILArchMage.MAPLE_WARRIOR, 30}, {ILArchMage.IFRIT, 30}, {ILArchMage.INFINITY, 30},
            {ILArchMage.ICE_DEMON, 30}, {ILArchMage.MANA_REFLECTION, 30}, {ILArchMage.BIG_BANG, 30}, {ILArchMage.HEROS_WILL, 1}};
    // digitaltq.com/maplestory-ice-lightning-pre-big-bang-skill-build-guide
    private static final int[][] ILW_3 = {
            {ILWizard.TELEPORT, 1}, {ILWizard.THUNDERBOLT, 30}, {ILWizard.TELEPORT, 7}, {ILWizard.MP_EATER, 20},
            {ILWizard.MEDITATION, 20}, {ILWizard.TELEPORT, 20}, {ILWizard.COLD_BEAM, 30}, {ILWizard.SLOW, 1}};
    // digitaltq.com/maplestory-ice-lightning-pre-big-bang-skill-build-guide
    private static final int[][] ILM_2 = {
            {ILMage.ELEMENT_AMPLIFICATION, 1}, {ILMage.ICE_STRIKE, 30}, {ILMage.SPELL_BOOSTER, 12}, {ILMage.ELEMENT_AMPLIFICATION, 30},
            {ILMage.SPELL_BOOSTER, 20}, {ILMage.ELEMENT_COMPOSITION, 30}, {ILMage.PARTIAL_RESISTANCE, 20}, {ILMage.SEAL, 20}};
    private static final Branch ICE_LIGHTNING = new Branch(INT, LUK, 0, 3, new int[]{},
            new int[][][][]{{MAG1, MAG1_B}, {ILW_0, ILW_1, ILW_2, ILW_3}, {ILM_0, ILM_1, ILM_2}, {IL_ARCH}}, null);

    // AyumiLove: 2008/08/17/maplestory-magician-skills/ , 2008/08/18/maplestory-cleric-skills/ , 2008/09/19/maplestory-priest-skills/ (3 builds) , 2008/09/19/maplestory-bishop-skills/ (ends at level 145: the rest is digitaltq, she has no later page)
    private static final int[][] CLERIC_2 = {
            {Cleric.TELEPORT, 1}, {Cleric.HEAL, 30}, {Cleric.MP_EATER, 20}, {Cleric.TELEPORT, 20}, {Cleric.INVINCIBLE, 20},
            {Cleric.BLESS, 20}, {Cleric.HOLY_ARROW, 11}};
    private static final int[][] PRIEST_0 = {
            {Priest.SHINING_RAY, 1}, {Priest.DISPEL, 3}, {Priest.HOLY_SYMBOL, 2}, {Priest.MYSTIC_DOOR, 1}, {Priest.HOLY_SYMBOL, 30},
            {Priest.ELEMENTAL_RESISTANCE, 13}, {Priest.SHINING_RAY, 30}, {Priest.ELEMENTAL_RESISTANCE, 20}, {Priest.DISPEL, 20},
            {Priest.SUMMON_DRAGON, 30}, {Priest.DOOM, 20}};
    private static final int[][] PRIEST_1 = {
            {Priest.SHINING_RAY, 1}, {Priest.DISPEL, 3}, {Priest.HOLY_SYMBOL, 2}, {Priest.MYSTIC_DOOR, 1}, {Priest.HOLY_SYMBOL, 30},
            {Priest.ELEMENTAL_RESISTANCE, 13}, {Priest.SHINING_RAY, 30}, {Priest.ELEMENTAL_RESISTANCE, 20}, {Priest.DISPEL, 20},
            {Priest.SUMMON_DRAGON, 30}, {Priest.MYSTIC_DOOR, 20}};
    private static final int[][] PRIEST_2 = {
            {Priest.SHINING_RAY, 1}, {Priest.DISPEL, 3}, {Priest.HOLY_SYMBOL, 2}, {Priest.MYSTIC_DOOR, 1}, {Priest.HOLY_SYMBOL, 30},
            {Priest.ELEMENTAL_RESISTANCE, 13}, {Priest.SHINING_RAY, 30}, {Priest.ELEMENTAL_RESISTANCE, 20}, {Priest.DISPEL, 20},
            {Priest.MYSTIC_DOOR, 16}, {Priest.DOOM, 20}, {Priest.SUMMON_DRAGON, 15}};
    private static final int[][] BISHOP = {
            {Bishop.GENESIS, 1}, {Bishop.RESURRECTION, 1}, {Bishop.MAPLE_WARRIOR, 9}, {Bishop.INFINITY, 30}, {Bishop.GENESIS, 8},
            {Bishop.BAHAMUT, 30}, {Bishop.MAPLE_WARRIOR, 30}, {Bishop.ANGEL_RAY, 30}, {Bishop.RESURRECTION, 10}, {Bishop.GENESIS, 30},
            {Bishop.MANA_REFLECTION, 30}, {Bishop.HOLY_SHIELD, 30}, {Bishop.BIG_BANG, 21}};
    // digitaltq.com/maplestory-cleric-priest-bishop-pre-big-bang-skill-build-guide
    private static final int[][] CLERIC_2B = {
            {Cleric.TELEPORT, 1}, {Cleric.HEAL, 30}, {Cleric.MP_EATER, 20}, {Cleric.INVINCIBLE, 5}, {Cleric.BLESS, 20},
            {Cleric.TELEPORT, 20}, {Cleric.INVINCIBLE, 20}, {Cleric.HOLY_ARROW, 11}};
    // digitaltq.com/maplestory-cleric-priest-bishop-pre-big-bang-skill-build-guide
    private static final int[][] PRIEST_3 = {
            {Priest.DISPEL, 3}, {Priest.HOLY_SYMBOL, 30}, {Priest.MYSTIC_DOOR, 1}, {Priest.SHINING_RAY, 30}, {Priest.SUMMON_DRAGON, 30},
            {Priest.ELEMENTAL_RESISTANCE, 20}, {Priest.DISPEL, 20}, {Priest.MYSTIC_DOOR, 20}, {Priest.DOOM, 1}};
    // digitaltq.com/maplestory-cleric-priest-bishop-pre-big-bang-skill-build-guide
    private static final int[][] BISHOP_B = {
            {Bishop.GENESIS, 30}, {Bishop.MAPLE_WARRIOR, 30}, {Bishop.RESURRECTION, 1}, {Bishop.BAHAMUT, 30}, {Bishop.ANGEL_RAY, 30},
            {Bishop.RESURRECTION, 10}, {Bishop.INFINITY, 30}, {Bishop.MANA_REFLECTION, 30}, {Bishop.HOLY_SHIELD, 30},
            {Bishop.BIG_BANG, 21}};
    private static final Branch CLERIC = new Branch(INT, LUK, 0, 3, new int[]{},
            new int[][][][]{{MAG1, MAG1_B}, {CLERIC_2, CLERIC_2B}, {PRIEST_0, PRIEST_1, PRIEST_2, PRIEST_3}, {BISHOP, BISHOP_B}}, null);

    // AyumiLove: 2008/09/14/maplestory-bowman-skills/ (2 builds) , 2008/09/19/maplestory-hunter-skills/ , 2008/09/19/maplestory-ranger-skills/ , 2008/12/01/maplestory-bow-master-skills-skill-build/ (a max-level summary only: rows follow its summary line order)
    private static final int[][] HUNTER_2 = {
            {Hunter.ARROW_BOMB, 1}, {Hunter.BOW_MASTERY, 19}, {Hunter.BOW_BOOSTER, 6}, {Hunter.SOUL_ARROW, 3}, {Hunter.FINAL_ATTACK, 30},
            {Hunter.ARROW_BOMB, 30}, {Hunter.BOW_BOOSTER, 20}, {Hunter.SOUL_ARROW, 20}, {Hunter.BOW_MASTERY, 20}};
    private static final int[][] RANGER = {
            {Ranger.STRAFE, 30}, {Ranger.MORTAL_BLOW, 5}, {Ranger.ARROW_RAIN, 30}, {Ranger.PUPPET, 5}, {Ranger.SILVER_HAWK, 30},
            {Ranger.INFERNO, 27}, {Ranger.PUPPET, 20}, {Ranger.MORTAL_BLOW, 14}};
    private static final int[][] BOWMASTER = {
            {Bowmaster.MAPLE_WARRIOR, 20}, {Bowmaster.HEROS_WILL, 1}, {Bowmaster.PHOENIX, 30}, {Bowmaster.SHARP_EYES, 30},
            {Bowmaster.BOW_EXPERT, 30}, {Bowmaster.CONCENTRATE, 30}, {Bowmaster.DRAGONS_BREATH, 30}, {Bowmaster.HURRICANE, 30},
            {Bowmaster.HAMSTRING, 30}};
    // digitaltq.com/maplestory-archer-hunter-ranger-bowmaster-pre-big-bang-skill-build-guide
    private static final int[][] RANGER_B = {
            {Ranger.STRAFE, 30}, {Ranger.MORTAL_BLOW, 5}, {Ranger.ARROW_RAIN, 30}, {Ranger.PUPPET, 5}, {Ranger.SILVER_HAWK, 30},
            {Ranger.PUPPET, 20}, {Ranger.THRUST, 20}, {Ranger.MORTAL_BLOW, 20}};
    // digitaltq.com/maplestory-archer-hunter-ranger-bowmaster-pre-big-bang-skill-build-guide
    private static final int[][] BOWMASTER_B = {
            {Bowmaster.HURRICANE, 1}, {Bowmaster.SHARP_EYES, 10}, {Bowmaster.HURRICANE, 10}, {Bowmaster.MAPLE_WARRIOR, 10},
            {Bowmaster.BOW_EXPERT, 10}, {Bowmaster.SHARP_EYES, 20}, {Bowmaster.HURRICANE, 20}, {Bowmaster.BOW_EXPERT, 20},
            {Bowmaster.SHARP_EYES, 30}, {Bowmaster.HURRICANE, 30}, {Bowmaster.BOW_EXPERT, 30}, {Bowmaster.MAPLE_WARRIOR, 20},
            {Bowmaster.CONCENTRATE, 30}, {Bowmaster.PHOENIX, 30}, {Bowmaster.MAPLE_WARRIOR, 30}, {Bowmaster.DRAGONS_BREATH, 30},
            {Bowmaster.HAMSTRING, 30}, {Bowmaster.HEROS_WILL, 1}};
    private static final Branch HUNTER = new Branch(DEX, STR, 0, 5, new int[]{},
            new int[][][][]{{ARC1A, ARC1B, ARC1C}, {HUNTER_2}, {RANGER, RANGER_B}, {BOWMASTER, BOWMASTER_B}}, null);

    // AyumiLove: 2008/09/14/maplestory-bowman-skills/ (2 builds) , 2008/09/15/maplestory-crossbow-skills/ (her Focus rows are 1st-job SP, left out) , 2008/09/19/maplestory-sniper-skills/ ; no Marksman page, the 4th-job rows are the digitaltq ones
    private static final int[][] CROSSBOWMAN_2 = {
            {Crossbowman.IRON_ARROW, 1}, {Crossbowman.CROSSBOW_MASTERY, 19}, {Crossbowman.CROSSBOW_BOOSTER, 5}, {Crossbowman.SOUL_ARROW, 5},
            {Crossbowman.IRON_ARROW, 15}, {Crossbowman.FINAL_ATTACK, 30}, {Crossbowman.IRON_ARROW, 30}, {Crossbowman.CROSSBOW_BOOSTER, 15},
            {Crossbowman.POWER_KNOCKBACK, 10}, {Crossbowman.CROSSBOW_MASTERY, 20}};
    private static final int[][] SNIPER = {
            {Sniper.BLIZZARD, 1}, {Sniper.STRAFE, 30}, {Sniper.MORTAL_BLOW, 5}, {Sniper.ARROW_ERUPTION, 10}, {Sniper.BLIZZARD, 11},
            {Sniper.PUPPET, 6}, {Sniper.ARROW_ERUPTION, 30}, {Sniper.PUPPET, 12}, {Sniper.BLIZZARD, 21}, {Sniper.GOLDEN_EAGLE, 20},
            {Sniper.PUPPET, 20}, {Sniper.GOLDEN_EAGLE, 30}, {Sniper.MORTAL_BLOW, 15}, {Sniper.THRUST, 5}};
    private static final int[][] MARKSMAN = {
            {Marksman.MARKSMAN_BOOST, 1}, {Marksman.DRAGONS_BREATH, 1}, {Marksman.PIERCING_ARROW, 1},
            {Marksman.FROST_PREY, 1}, {Marksman.SHARP_EYES, 10}, {Marksman.PIERCING_ARROW, 30}, {Marksman.MAPLE_WARRIOR, 10},
            {Marksman.MARKSMAN_BOOST, 30}, {Marksman.SHARP_EYES, 20}, {Marksman.MAPLE_WARRIOR, 20}, {Marksman.SNIPE, 30},
            {Marksman.SHARP_EYES, 30}, {Marksman.FROST_PREY, 30}, {Marksman.MAPLE_WARRIOR, 30}, {Marksman.DRAGONS_BREATH, 30},
            {Marksman.BLIND, 28}, {Marksman.HEROS_WILL, 1}};
    private static final Branch CROSSBOWMAN = new Branch(DEX, STR, 0, 0, new int[]{},
            new int[][][][]{{ARC1A, ARC1B, ARC1C}, {CROSSBOWMAN_2}, {SNIPER}, {MARKSMAN}}, null);

    // AyumiLove: 2008/09/14/maplestory-thief-skills/ , 2008/09/19/maplestory-assassin-skills/ , .../maplestory-hermit-skills/ , .../maplestory-night-lord-skills/ (one build; Fake 30 / Maple Warrior 30 as her summary ends)
    private static final int[][] THIEF_A = {
            {Rogue.LUCKY_SEVEN, 1}, {NIMBLE_BODY, 3}, {KEEN_EYES, 8}, {Rogue.LUCKY_SEVEN, 20}, {NIMBLE_BODY, 20}, {Rogue.DISORDER, 3},
            {Rogue.DARK_SIGHT, 10}};
    private static final int[][] ASSASSIN_2 = {
            {Assassin.CLAW_MASTERY, 3}, {Assassin.CRITICAL_THROW, 30}, {Assassin.CLAW_MASTERY, 5}, {Assassin.CLAW_BOOSTER, 5},
            {Assassin.HASTE, 20}, {Assassin.ENDURE, 3}, {Assassin.DRAIN, 4}, {Assassin.CLAW_MASTERY, 20}, {Assassin.CLAW_BOOSTER, 20},
            {Assassin.DRAIN, 28}};
    private static final int[][] HERMIT = {
            {Hermit.SHADOW_PARTNER, 30}, {Hermit.AVENGER, 5}, {Hermit.FLASH_JUMP, 14}, {Hermit.ALCHEMIST, 11}, {Hermit.AVENGER, 21},
            {Hermit.FLASH_JUMP, 20}, {Hermit.AVENGER, 30}, {Hermit.ALCHEMIST, 20}, {Hermit.MESO_UP, 20}, {Hermit.SHADOW_WEB, 20},
            {Hermit.SHADOW_MESO, 11}};
    private static final int[][] NIGHT_LORD = {
            {NightLord.VENOMOUS_STAR, 20}, {NightLord.SHADOW_SHIFTER, 5}, {NightLord.NINJA_AMBUSH, 20}, {NightLord.SHADOW_STARS, 10},
            {NightLord.TRIPLE_THROW, 21}, {NightLord.SHADOW_STARS, 30}, {NightLord.NINJA_AMBUSH, 30}, {NightLord.VENOMOUS_STAR, 30},
            {NightLord.MAPLE_WARRIOR, 20}, {NightLord.NINJA_STORM, 27}, {NightLord.TAUNT, 20}, {NightLord.TRIPLE_THROW, 30},
            {NightLord.SHADOW_SHIFTER, 30}, {NightLord.MAPLE_WARRIOR, 30}};
    // digitaltq.com/maplestory-thief-assassin-hermit-night-lord-pre-big-bang-skill-build-guide
    private static final int[][] ASSASSIN_2B = {
            {Assassin.CLAW_MASTERY, 5}, {Assassin.CLAW_BOOSTER, 8}, {Assassin.CRITICAL_THROW, 30}, {Assassin.HASTE, 20},
            {Assassin.CLAW_MASTERY, 20}, {Assassin.CLAW_BOOSTER, 20}, {Assassin.ENDURE, 3}, {Assassin.DRAIN, 28}};
    // digitaltq.com/maplestory-thief-assassin-hermit-night-lord-pre-big-bang-skill-build-guide
    private static final int[][] NIGHT_LORD_B = {
            {NightLord.MAPLE_WARRIOR, 10}, {NightLord.TRIPLE_THROW, 10}, {NightLord.SHADOW_STARS, 10}, {NightLord.SHADOW_SHIFTER, 10},
            {NightLord.TRIPLE_THROW, 20}, {NightLord.SHADOW_STARS, 20}, {NightLord.SHADOW_SHIFTER, 20}, {NightLord.VENOMOUS_STAR, 7},
            {NightLord.TRIPLE_THROW, 30}, {NightLord.MAPLE_WARRIOR, 20}, {NightLord.SHADOW_STARS, 30}, {NightLord.SHADOW_SHIFTER, 30},
            {NightLord.VENOMOUS_STAR, 17}, {NightLord.MAPLE_WARRIOR, 30}, {NightLord.VENOMOUS_STAR, 27}, {NightLord.TAUNT, 30},
            {NightLord.NINJA_AMBUSH, 30}, {NightLord.NINJA_STORM, 30}, {NightLord.HEROS_WILL, 4}};
    private static final Branch ASSASSIN = new Branch(LUK, DEX, 70, RATIO, new int[]{},
            new int[][][][]{{THIEF_A}, {ASSASSIN_2, ASSASSIN_2B}, {HERMIT}, {NIGHT_LORD, NIGHT_LORD_B}}, null);

    // AyumiLove: 2008/09/14/maplestory-thief-skills/ , 2008/09/19/maplestory-bandit-skills/ , .../maplestory-chief-bandit-skills/ (BOT, Assaulter and Meso Explosion builds) , .../maplestory-shadower-skills/ (Free SP left unspent, as she does)
    private static final int[][] THIEF_B = {
            {Rogue.DOUBLE_STAB, 20}, {NIMBLE_BODY, 20}, {Rogue.DISORDER, 3}, {Rogue.DARK_SIGHT, 18}};
    private static final int[][] BANDIT_2 = {
            {Bandit.DAGGER_MASTERY, 19}, {Bandit.SAVAGE_BLOW, 30}, {Bandit.DAGGER_BOOSTER, 5}, {Bandit.HASTE, 20},
            {Bandit.DAGGER_BOOSTER, 20}, {Bandit.DAGGER_MASTERY, 20}, {Bandit.ENDURE, 20}, {Bandit.STEAL, 9}};
    private static final int[][] CHIEF_BOT = {
            {ChiefBandit.ASSAULTER, 1}, {ChiefBandit.BAND_OF_THIEVES, 18}, {ChiefBandit.ASSAULTER, 30}, {ChiefBandit.CHAKRA, 3},
            {ChiefBandit.MESO_GUARD, 7}, {ChiefBandit.MESO_EXPLOSION, 30}, {ChiefBandit.PICKPOCKET, 20}, {ChiefBandit.MESO_GUARD, 20},
            {ChiefBandit.BAND_OF_THIEVES, 30}, {ChiefBandit.CHAKRA, 20}, {ChiefBandit.SHIELD_MASTERY, 1}};
    private static final int[][] CHIEF_AST = {
            {ChiefBandit.ASSAULTER, 1}, {ChiefBandit.ASSAULTER, 30}, {ChiefBandit.CHAKRA, 3}, {ChiefBandit.MESO_GUARD, 7},
            {ChiefBandit.MESO_EXPLOSION, 30}, {ChiefBandit.PICKPOCKET, 20}, {ChiefBandit.MESO_GUARD, 20}, {ChiefBandit.BAND_OF_THIEVES, 30},
            {ChiefBandit.CHAKRA, 20}, {ChiefBandit.SHIELD_MASTERY, 1}};
    private static final int[][] CHIEF_ME = {
            {ChiefBandit.ASSAULTER, 1}, {ChiefBandit.CHAKRA, 3}, {ChiefBandit.MESO_GUARD, 7}, {ChiefBandit.MESO_EXPLOSION, 30},
            {ChiefBandit.ASSAULTER, 30}, {ChiefBandit.PICKPOCKET, 20}, {ChiefBandit.MESO_GUARD, 20}, {ChiefBandit.BAND_OF_THIEVES, 30},
            {ChiefBandit.CHAKRA, 20}, {ChiefBandit.SHIELD_MASTERY, 1}};
    private static final int[][] SHADOWER = {
            {Shadower.BOOMERANG_STEP, 1}, {Shadower.VENOMOUS_STAB, 1}, {Shadower.SHADOW_SHIFTER, 1}, {Shadower.ASSASSINATE, 1},
            {Shadower.MAPLE_WARRIOR, 1}, {Shadower.BOOMERANG_STEP, 30}, {Shadower.VENOMOUS_STAB, 30}, {Shadower.SHADOW_SHIFTER, 30},
            {Shadower.ASSASSINATE, 30}, {Shadower.MAPLE_WARRIOR, 20}, {Shadower.TAUNT, 2}, {Shadower.SMOKE_SCREEN, 30},
            {Shadower.NINJA_AMBUSH, 30}, {Shadower.TAUNT, 30}};
    // digitaltq.com/maplestory-rogue-bandit-chief-bandit-shadower-pre-big-bang-skill-build-guide
    private static final int[][] CHIEF_4 = {
            {ChiefBandit.ASSAULTER, 1}, {ChiefBandit.CHAKRA, 3}, {ChiefBandit.MESO_EXPLOSION, 30}, {ChiefBandit.BAND_OF_THIEVES, 30},
            {ChiefBandit.MESO_GUARD, 20}, {ChiefBandit.ASSAULTER, 30}, {ChiefBandit.PICKPOCKET, 20}, {ChiefBandit.CHAKRA, 21}};
    // digitaltq.com/maplestory-rogue-bandit-chief-bandit-shadower-pre-big-bang-skill-build-guide (Hero's Will capped at max level)
    private static final int[][] SHADOWER_B = {
            {Shadower.BOOMERANG_STEP, 1}, {Shadower.VENOMOUS_STAB, 1}, {Shadower.SHADOW_SHIFTER, 1}, {Shadower.SMOKE_SCREEN, 1},
            {Shadower.MAPLE_WARRIOR, 10}, {Shadower.BOOMERANG_STEP, 30}, {Shadower.ASSASSINATE, 30}, {Shadower.MAPLE_WARRIOR, 20},
            {Shadower.SMOKE_SCREEN, 10}, {Shadower.SHADOW_SHIFTER, 30}, {Shadower.SMOKE_SCREEN, 30}, {Shadower.MAPLE_WARRIOR, 30},
            {Shadower.TAUNT, 30}, {Shadower.VENOMOUS_STAB, 30}, {Shadower.HEROS_WILL, 5}, {Shadower.NINJA_AMBUSH, 25}};
    private static final Branch BANDIT = new Branch(LUK, DEX, 70, RATIO, new int[]{},
            new int[][][][]{{THIEF_B}, {BANDIT_2}, {CHIEF_BOT, CHIEF_AST, CHIEF_ME, CHIEF_4}, {SHADOWER, SHADOWER_B}}, null);

    // AyumiLove: 2008/09/19/maplestory-pirate-skills/ , .../maplestory-infighter-skills/ , .../maplestory-buccaneer-skills/ (2 builds; her Marauder Energy Drain is a Marauder skill and has no SP pool at 4th job, "Double Barrel Fire" has no v84 id) , 2008/11/21/maplestory-viper-buccaneer-skills-skill-build/
    private static final int[][] PIRATE_B = {
            {Pirate.SOMERSAULT_KICK, 20}, {Pirate.BULLET_TIME, 20}, {Pirate.FLASH_FIST, 20}};
    private static final int[][] BRAWLER_2 = {
            {Brawler.IMPROVE_MAX_HP, 10}, {Brawler.BACK_SPIN_BLOW, 1}, {Brawler.CORKSCREW_BLOW, 1}, {Brawler.KNUCKLER_MASTERY, 5},
            {Brawler.KNUCKLER_BOOSTER, 6}, {Brawler.KNUCKLER_MASTERY, 19}, {Brawler.CORKSCREW_BLOW, 20}, {Brawler.DOUBLE_UPPERCUT, 20},
            {Brawler.BACK_SPIN_BLOW, 20}, {Brawler.KNUCKLER_BOOSTER, 20}, {Brawler.MP_RECOVERY, 10}, {Brawler.KNUCKLER_MASTERY, 20},
            {Brawler.OAK_BARREL, 1}};
    private static final int[][] MARAUDER_0 = {
            {Marauder.STUN_MASTERY, 19}, {Marauder.ENERGY_CHARGE, 16}, {Marauder.ENERGY_BLAST, 8}, {Marauder.ENERGY_CHARGE, 26},
            {Marauder.ENERGY_BLAST, 22}, {Marauder.ENERGY_CHARGE, 40}, {Marauder.ENERGY_BLAST, 30}, {Marauder.TRANSFORMATION, 20},
            {Marauder.SHOCKWAVE, 30}, {Marauder.ENERGY_DRAIN, 11}, {Marauder.STUN_MASTERY, 20}};
    private static final int[][] MARAUDER_1 = {
            {Marauder.STUN_MASTERY, 2}, {Marauder.TRANSFORMATION, 1}, {Marauder.SHOCKWAVE, 1}, {Marauder.STUN_MASTERY, 20},
            {Marauder.SHOCKWAVE, 10}, {Marauder.ENERGY_CHARGE, 22}, {Marauder.SHOCKWAVE, 21}, {Marauder.ENERGY_CHARGE, 40},
            {Marauder.ENERGY_BLAST, 27}, {Marauder.SHOCKWAVE, 30}, {Marauder.ENERGY_BLAST, 30}, {Marauder.TRANSFORMATION, 20},
            {Marauder.ENERGY_DRAIN, 11}};
    private static final int[][] VIPER = {
            {Buccaneer.BARRAGE, 1}, {Buccaneer.SPEED_INFUSION, 1}, {Buccaneer.DRAGON_STRIKE, 1}, {Buccaneer.TIME_LEAP, 1},
            {Buccaneer.SPEED_INFUSION, 11}, {Buccaneer.DRAGON_STRIKE, 20}, {Buccaneer.BARRAGE, 10}, {Buccaneer.DRAGON_STRIKE, 30},
            {Buccaneer.SUPER_TRANSFORMATION, 5}, {Buccaneer.BARRAGE, 30}, {Buccaneer.SUPER_TRANSFORMATION, 16}, {Buccaneer.DEMOLITION, 1},
            {Buccaneer.SNATCH, 1}, {Buccaneer.SUPER_TRANSFORMATION, 20}, {Buccaneer.DEMOLITION, 30}, {Buccaneer.SNATCH, 6},
            {Buccaneer.MAPLE_WARRIOR, 10}, {Buccaneer.SNATCH, 20}, {Buccaneer.ENERGY_ORB, 30}, {Buccaneer.MAPLE_WARRIOR, 20},
            {Buccaneer.TIME_LEAP, 30}, {Buccaneer.SPEED_INFUSION, 20}};
    // digitaltq.com/maplestory-pirate-brawler-marauder-buccaneer-pre-big-bang-skill-build-guide
    private static final int[][] PIRATE_B2 = {
            {Pirate.FLASH_FIST, 1}, {Pirate.SOMERSAULT_KICK, 20}, {Pirate.DASH, 10}, {Pirate.BULLET_TIME, 20}, {Pirate.FLASH_FIST, 11}};
    // digitaltq.com/maplestory-pirate-brawler-marauder-buccaneer-pre-big-bang-skill-build-guide
    private static final int[][] BRAWLER_2B = {
            {Brawler.IMPROVE_MAX_HP, 10}, {Brawler.BACK_SPIN_BLOW, 3}, {Brawler.KNUCKLER_MASTERY, 5}, {Brawler.KNUCKLER_BOOSTER, 10},
            {Brawler.KNUCKLER_MASTERY, 20}, {Brawler.BACK_SPIN_BLOW, 20}, {Brawler.CORKSCREW_BLOW, 20}, {Brawler.DOUBLE_UPPERCUT, 20},
            {Brawler.KNUCKLER_BOOSTER, 20}, {Brawler.MP_RECOVERY, 10}, {Brawler.OAK_BARREL, 1}};
    // digitaltq.com/maplestory-pirate-brawler-marauder-buccaneer-pre-big-bang-skill-build-guide (Maple Warrior capped at its max level)
    private static final int[][] VIPER_B = {
            {Buccaneer.SPEED_INFUSION, 1}, {Buccaneer.DRAGON_STRIKE, 10}, {Buccaneer.SPEED_INFUSION, 12}, {Buccaneer.DRAGON_STRIKE, 30},
            {Buccaneer.MAPLE_WARRIOR, 13}, {Buccaneer.SUPER_TRANSFORMATION, 1}, {Buccaneer.BARRAGE, 1}, {Buccaneer.DEMOLITION, 30},
            {Buccaneer.BARRAGE, 30}, {Buccaneer.SUPER_TRANSFORMATION, 10}, {Buccaneer.MAPLE_WARRIOR, 23}, {Buccaneer.TIME_LEAP, 1},
            {Buccaneer.ENERGY_ORB, 30}, {Buccaneer.MAPLE_WARRIOR, 30}, {Buccaneer.SNATCH, 30}, {Buccaneer.SPEED_INFUSION, 20},
            {Buccaneer.TIME_LEAP, 28}};
    private static final Branch BRAWLER = new Branch(STR, DEX, 0, 5, new int[]{},
            new int[][][][]{{PIRATE_B, PIRATE_B2}, {BRAWLER_2, BRAWLER_2B}, {MARAUDER_0, MARAUDER_1}, {VIPER, VIPER_B}}, null);

    // AyumiLove: 2008/09/19/maplestory-pirate-skills/ , .../maplestory-gunslinger-skills/ (2 builds) , .../maplestory-valkyrie-skills/ (4 builds) , 2008/11/17/maplestory-captain-corsair-skill-build/
    private static final int[][] PIRATE_G = {
            {Pirate.DASH, 1}, {Pirate.DOUBLE_SHOT, 20}, {Pirate.BULLET_TIME, 20}, {Pirate.DASH, 10}, {Pirate.SOMERSAULT_KICK, 11}};
    private static final int[][] GUNSLINGER_0 = {
            {Gunslinger.GUN_MASTERY, 20}, {Gunslinger.INVISIBLE_SHOT, 20}, {Gunslinger.RECOIL_SHOT, 20}, {Gunslinger.GUN_BOOSTER, 20},
            {Gunslinger.BLANK_SHOT, 20}, {Gunslinger.WINGS, 10}};
    private static final int[][] GUNSLINGER_1 = {
            {Gunslinger.INVISIBLE_SHOT, 1}, {Gunslinger.GUN_MASTERY, 5}, {Gunslinger.GUN_BOOSTER, 6}, {Gunslinger.GUN_MASTERY, 20},
            {Gunslinger.INVISIBLE_SHOT, 20}, {Gunslinger.WINGS, 5}, {Gunslinger.RECOIL_SHOT, 20}, {Gunslinger.BLANK_SHOT, 20},
            {Gunslinger.WINGS, 10}, {Gunslinger.GUN_BOOSTER, 11}};
    private static final int[][] OUTLAW_0 = {
            {Outlaw.BURST_FIRE, 20}, {Outlaw.OCTOPUS, 21}, {Outlaw.ICE_SPLITTER, 21}, {Outlaw.OCTOPUS, 30}, {Outlaw.GAVIOTA, 30},
            {Outlaw.ICE_SPLITTER, 30}, {Outlaw.FLAME_THROWER, 11}, {Outlaw.HOMING_BEACON, 30}};
    private static final int[][] OUTLAW_1 = {
            {Outlaw.BURST_FIRE, 20}, {Outlaw.ICE_SPLITTER, 30}, {Outlaw.OCTOPUS, 30}, {Outlaw.GAVIOTA, 30}, {Outlaw.FLAME_THROWER, 11},
            {Outlaw.HOMING_BEACON, 30}};
    private static final int[][] OUTLAW_2 = {
            {Outlaw.BURST_FIRE, 20}, {Outlaw.FLAME_THROWER, 30}, {Outlaw.ICE_SPLITTER, 26}, {Outlaw.OCTOPUS, 30}, {Outlaw.GAVIOTA, 15},
            {Outlaw.HOMING_BEACON, 30}};
    private static final int[][] OUTLAW_3 = {
            {Outlaw.BURST_FIRE, 20}, {Outlaw.OCTOPUS, 30}, {Outlaw.ICE_SPLITTER, 25}, {Outlaw.FLAME_THROWER, 30}, {Outlaw.HOMING_BEACON, 1},
            {Outlaw.GAVIOTA, 15}, {Outlaw.HOMING_BEACON, 30}, {Outlaw.ICE_SPLITTER, 26}};
    private static final int[][] CORSAIR = {
            {Corsair.ELEMENTAL_BOOST, 1}, {Corsair.WRATH_OF_THE_OCTOPI, 1}, {Corsair.AERIAL_STRIKE, 1}, {Corsair.BATTLE_SHIP, 1},
            {Corsair.BATTLESHIP_CANNON, 1}, {Corsair.BATTLESHIP_TORPEDO, 1}, {Corsair.BATTLESHIP_CANNON, 30}, {Corsair.HYPNOTIZE, 1},
            {Corsair.AERIAL_STRIKE, 30}, {Corsair.RAPID_FIRE, 30}, {Corsair.BULLSEYE, 20}, {Corsair.ELEMENTAL_BOOST, 16},
            {Corsair.WRATH_OF_THE_OCTOPI, 20}, {Corsair.ELEMENTAL_BOOST, 30}, {Corsair.MAPLE_WARRIOR, 20}, {Corsair.BATTLESHIP_TORPEDO, 30},
            {Corsair.HYPNOTIZE, 20}};
    // digitaltq.com/maplestory-pirate-gunslinger-outlaw-corsair-pre-big-bang-skill-build-guide
    private static final int[][] PIRATE_G2 = {
            {Pirate.DOUBLE_SHOT, 20}, {Pirate.DASH, 10}, {Pirate.BULLET_TIME, 20}, {Pirate.SOMERSAULT_KICK, 11}};
    // digitaltq.com/maplestory-pirate-gunslinger-outlaw-corsair-pre-big-bang-skill-build-guide
    private static final int[][] OUTLAW_4 = {
            {Outlaw.BURST_FIRE, 20}, {Outlaw.ICE_SPLITTER, 26}, {Outlaw.GAVIOTA, 4}, {Outlaw.OCTOPUS, 1}, {Outlaw.HOMING_BEACON, 1},
            {Outlaw.FLAME_THROWER, 30}, {Outlaw.OCTOPUS, 30}, {Outlaw.HOMING_BEACON, 30}, {Outlaw.GAVIOTA, 15}};
    // digitaltq.com/maplestory-pirate-gunslinger-outlaw-corsair-pre-big-bang-skill-build-guide
    private static final int[][] CORSAIR_B = {
            {Corsair.BATTLE_SHIP, 1}, {Corsair.BATTLESHIP_CANNON, 1}, {Corsair.RAPID_FIRE, 1}, {Corsair.BULLSEYE, 1},
            {Corsair.BATTLESHIP_CANNON, 30}, {Corsair.MAPLE_WARRIOR, 10}, {Corsair.BULLSEYE, 20}, {Corsair.MAPLE_WARRIOR, 20},
            {Corsair.BATTLESHIP_TORPEDO, 1}, {Corsair.BATTLE_SHIP, 10}, {Corsair.RAPID_FIRE, 30}, {Corsair.WRATH_OF_THE_OCTOPI, 1},
            {Corsair.BATTLESHIP_TORPEDO, 27}, {Corsair.AERIAL_STRIKE, 30}, {Corsair.WRATH_OF_THE_OCTOPI, 20}, {Corsair.MAPLE_WARRIOR, 30},
            {Corsair.ELEMENTAL_BOOST, 30}, {Corsair.HYPNOTIZE, 13}};
    private static final Branch GUNSLINGER = new Branch(DEX, STR, 0, 0, new int[]{},
            new int[][][][]{{PIRATE_G, PIRATE_G2}, {GUNSLINGER_0, GUNSLINGER_1}, {OUTLAW_0, OUTLAW_1, OUTLAW_2, OUTLAW_3, OUTLAW_4}, {CORSAIR, CORSAIR_B}}, null);

    // Cygnus lines: ids and max levels from Skill.wz 11xx-15xx; the Cygnus constants classes carry some v83 ids. A row {skill, level, minLevel} is spent only from minLevel on
    // and holds back the rows after it (the guides save SP for these 3rd-job skills; neither Skill.wz nor the server gates them).
    // xtreme702 hidden-street.net/forum/threads/41316 , Lionheart .../40186 (Dawn Warrior); AP Normal / Low / Dexless as in WARRIOR_V
    private static final int[][] DW1_A = {{11000000, 10}, {11001002, 1}, {11001003, 20}, {11001002, 20}, {11001004, 10}, {11001001, 1}};
    private static final int[][] DW1_B = {{11000000, 10}, {11001001, 10}, {11001004, 1}, {11001002, 1}, {11001003, 20}, {11001002, 20}};
    private static final int[][] DW1_C = {{11000000, 10}, {11001002, 5}, {11001004, 1}, {11001003, 20}, {11001002, 20}, {11001004, 11}};
    private static final int[][] DW2_A = {{11101005, 1}, {11100000, 19}, {11101001, 12}, {11101004, 21}, {11101003, 20}, {11101002, 30}, {11101005, 10},
            {11101001, 20}, {11100000, 20}};
    private static final int[][] DW2_B = {{11100000, 3}, {11101004, 30}, {11101003, 20}, {11101002, 30}, {11101005, 10}, {11100000, 20}, {11101001, 11}};
    private static final int[][] DW2_C = {{11101005, 10}, {11100000, 20}, {11101004, 30}, {11101003, 20}, {11101001, 20}, {11101002, 21}};
    private static final int[][] DW3_A = {{11111006, 21}, {11111001, 20}, {11111007, 20}, {11111004, 30, 100}, {11111006, 30}, {11110005, 20, 110}, {11111003, 20}, {11111002, 11}};
    private static final int[][] DW3_B = {{11111007, 20}, {11111006, 30}, {11111001, 20}, {11111004, 30, 100}, {11110005, 20, 110}, {11111003, 20}, {11111002, 11}};
    private static final int[][] DW3_C = {{11111006, 30}, {11111007, 20}, {11111001, 20}, {11111004, 30, 100}, {11110005, 20, 110}, {11111003, 20}, {11111002, 11}};
    private static final Branch DAWN_WARRIOR = new Branch(STR, DEX, 60, WARRIOR, new int[]{},
            new int[][][][]{{DW1_A, DW1_B, DW1_C}, {DW2_A, DW2_B, DW2_C}, {DW3_A, DW3_B, DW3_C}}, null);

    // AyumiLove 2008/10/31/maplestory-knights-of-cygnus-flame-wizard-skill-build-guide-oz/ (Magic Guard before Magic Armor: it requires it)
    private static final int[][] BW1 = {{12001003, 20}, {12001004, 20}, {12001001, 10}, {12001002, 1}, {12000000, 10}};
    private static final int[][] BW2 = {{12101006, 20}, {12101005, 20}, {12101004, 20}, {12101003, 20}, {12101002, 1}, {12101001, 20}, {12101000, 20}};
    private static final int[][] BW3_A = {{12111005, 30}, {12111006, 30}, {12110001, 20}, {12111004, 20}, {12110000, 11}, {12111002, 20}, {12111003, 20}};
    private static final int[][] BW3_B = {{12111006, 30}, {12111005, 30}, {12110001, 20}, {12111004, 20}, {12110000, 11}, {12111002, 20}, {12111003, 20}};
    private static final Branch BLAZE_WIZARD = new Branch(INT, LUK, 0, 3, new int[]{},
            new int[][][][]{{BW1}, {BW2}, {BW3_A, BW3_B}}, null);

    // SienZ hidden-street.net/forum/threads/38597 (Mastery-first from its replies for variant B); the bow needs no STR until about level 65 (it gives no numbers: the Hunter rule)
    private static final int[][] WA1 = {{13001004, 1}, {13000001, 8}, {13001003, 20}, {13000000, 20}, {13001004, 20}};
    private static final int[][] WA2_A = {{13101005, 20}, {13100000, 19}, {13101006, 10}, {13101001, 6}, {13100004, 20}, {13101003, 1}, {13101001, 20},
            {13101003, 20}, {13101002, 1}, {13100000, 20}, {13001002, 10}};
    private static final int[][] WA2_B = {{13100000, 20}, {13101005, 20}, {13101006, 10}, {13101001, 6}, {13100004, 20}, {13101003, 1}, {13101001, 20},
            {13101003, 20}, {13101002, 1}, {13001002, 10}};
    private static final int[][] WA3 = {{13111005, 1}, {13111006, 20}, {13111005, 10}, {13111007, 20}, {13111001, 30}, {13111004, 20}, {13111002, 20, 100},
            {13110003, 20, 110}, {13111000, 20}};
    private static final Branch WIND_ARCHER = new Branch(DEX, STR, 0, 5, new int[]{},
            new int[][][][]{{WA1}, {WA2_A, WA2_B}, {WA3}}, null);

    // Ratatosk hidden-street.net/forum/threads/39291 , CaiStiify .../43848 (Night Walker); the thief rule of ASSASSIN
    private static final int[][] NW1_A = {{14001004, 20}, {14000000, 10}, {14000001, 8}, {14001002, 3}, {14001003, 10}, {14001005, 10}};
    private static final int[][] NW1_B = {{14001004, 20}, {14000000, 10}, {14000001, 8}, {14001002, 3}, {14001005, 7}, {14001003, 10}, {14001005, 20}};
    private static final int[][] NW2 = {{14101004, 20}, {14100000, 20}, {14100001, 30}, {14101002, 11}, {14101003, 20}, {14101006, 20}};
    private static final int[][] NW3 = {{14111006, 30}, {14111000, 30}, {14111002, 30}, {14111005, 20, 100}, {14110004, 20, 110}, {14110003, 20}, {14111001, 1}};
    private static final Branch NIGHT_WALKER = new Branch(LUK, DEX, 70, RATIO, new int[]{},
            new int[][][][]{{NW1_A, NW1_B}, {NW2}, {NW3}}, null);

    // AyumiLove 2008/10/20/maplestory-knights-of-cygnus-hawkeye-pirate-lightning-striker/ , Philo hidden-street.net/forum/threads/41407 (Booster and Charge builds); Knuckle Booster 20 first: Speed Infusion requires it
    private static final int[][] TB1_A = {{15001004, 20}, {15001002, 20}, {15001003, 10}, {15000000, 10}, {15001001, 1}};
    private static final int[][] TB1_B = {{15000000, 10}, {15001001, 20}, {15001002, 20}, {15001003, 10}, {15001004, 1}};
    private static final int[][] TB2_A = {{15101003, 20}, {15100000, 10}, {15100001, 20}, {15101002, 20}, {15100004, 20}, {15101005, 20}, {15101006, 11}};
    private static final int[][] TB2_B = {{15100000, 10}, {15100001, 20}, {15101003, 20}, {15100004, 20}, {15101002, 20}, {15101005, 20}, {15101006, 11}};
    private static final int[][] TB2_C = {{15100000, 10}, {15100001, 20}, {15101003, 20}, {15100004, 20}, {15101005, 20}, {15101006, 20}, {15101002, 11}};
    private static final int[][] TB3_A = {{15101002, 20}, {15111007, 30}, {15110000, 20}, {15111001, 20}, {15111006, 20}, {15111002, 10}, {15111003, 20},
            {15111004, 20, 100}, {15111005, 11, 110}};
    private static final int[][] TB3_B = {{15101002, 20}, {15110000, 20}, {15111007, 30}, {15111001, 20}, {15111002, 10}, {15111003, 20}, {15111004, 20, 100},
            {15111005, 20, 110}, {15111006, 11}};
    private static final Branch THUNDER_BREAKER = new Branch(STR, DEX, 0, 5, new int[]{},
            new int[][][][]{{TB1_A, TB1_B}, {TB2_A, TB2_B, TB2_C}, {TB3_A, TB3_B}}, null);

    /**
     * A build the character keeps for life, on top of his line's Branch (research: docs/work-plan/BOT-BUILD-VARIANTS.md). cap = most the secondary stat gets
     * (-1 = the Branch's own); first = SP rows spent before the table; percent = share of the line's bots, each line's sum is 100.
     */
    public record Variant(String name, int percent, int cap, int[][] first) {
    }

    private static final int[][] NO_SP = {};
    private static final Variant STANDARD = new Variant("standard", 100, -1, NO_SP);

    private static Variant[] mix(Variant... v) {
        return v;
    }

    /** Warriors: normal DEX to 100, low DEX to 50, dexless (all STR, DEX from gear). */
    private static final Variant[] WARRIOR_V = mix(new Variant("standard", 60, 100, NO_SP), new Variant("lowdex", 30, 50, NO_SP), new Variant("dexless", 10, 25, NO_SP));
    private static final Variant[] MAGE_V = mix(new Variant("standard", 75, -1, NO_SP), new Variant("lukless", 25, 10, NO_SP));
    private static final Variant[] ARCHER_V = mix(new Variant("standard", 75, -1, NO_SP), new Variant("pure", 25, 25, NO_SP));
    private static final Variant[] SIN_V = mix(new Variant("standard", 50, -1, NO_SP), new Variant("lowdex", 20, 50, NO_SP), new Variant("dexless", 30, 25, NO_SP)); // owner: every class spends SP as AyumiLove's build; a variant changes only the AP
    private static final Variant[] BANDIT_V = mix(new Variant("standard", 65, -1, NO_SP), new Variant("dexless", 35, 25, NO_SP));
    private static final Variant[] PIRATE_V = mix(new Variant("standard", 80, -1, NO_SP), new Variant("pure", 20, 25, NO_SP));
    // xtreme702's four Dawn Warrior AP builds: normal (DEX cap 60, the Branch's), high (80), low (50), dexless (DEX 4)
    private static final Variant[] DAWN_V = mix(new Variant("standard", 45, -1, NO_SP), new Variant("high", 15, 80, NO_SP), new Variant("lowdex", 30, 50, NO_SP), new Variant("dexless", 10, 4, NO_SP));
    private static final Variant[] BLAZE_V = mix(new Variant("standard", 75, -1, NO_SP), new Variant("lukless", 25, 4, NO_SP)); // Blaze Wizard guides: LUK 4, all INT

    /** Variants by 2nd-job line (job / 10). */
    public static final Map<Integer, Variant[]> VARIANTS = Map.ofEntries(
            Map.entry(11, WARRIOR_V), Map.entry(12, WARRIOR_V), Map.entry(13, WARRIOR_V),
            Map.entry(21, MAGE_V), Map.entry(22, MAGE_V), Map.entry(23, MAGE_V),
            Map.entry(31, ARCHER_V), Map.entry(32, ARCHER_V),
            Map.entry(41, SIN_V), Map.entry(42, BANDIT_V),
            Map.entry(51, PIRATE_V), Map.entry(52, PIRATE_V),
            Map.entry(111, DAWN_V), Map.entry(121, BLAZE_V), Map.entry(131, ARCHER_V), Map.entry(141, SIN_V), Map.entry(151, PIRATE_V));

    /** The variant a character of that line gets: a fixed function of his id, with each variant's share of the ids. */
    public static Variant variantOf(int charId, int line) {
        Variant[] vs = VARIANTS.get(line);
        if (vs == null) {
            return STANDARD;
        }
        int roll = new java.util.Random(charId * 0x9E3779B97F4A7C15L + 211).nextInt(100);
        for (Variant v : vs) {
            roll -= v.percent();
            if (roll < 0) {
                return v;
            }
        }
        return vs[0];
    }

    /** His variant as stored in his notes (`build: dexless`); derived and stored on first use, so later share changes leave him as he is. */
    public static Variant variant(int charId, int line) {
        Variant[] vs = VARIANTS.get(line);
        if (vs == null) {
            return STANDARD;
        }
        String notes = BotData.notes(charId);
        if (notes != null) {
            for (String l : notes.split("\n")) {
                if (l.startsWith("build:")) {
                    for (Variant v : vs) {
                        if (v.name().equals(l.substring(6).trim())) {
                            return v;
                        }
                    }
                }
            }
        }
        Variant v = variantOf(charId, line);
        BotData.notes(charId, (notes == null ? "" : notes) + "build: " + v.name() + "\n");
        return v;
    }

    /** Per mille of the beginners (job 0, level 10 or less) who never advance: the classic perma-beginner (about 1% of the roster, the rest of 3000 are on a branch). */
    static final int PERMA_PER_MILLE = 10; // owner: about 1% stay Beginners for good

    /** Perma-beginners are STR (all AP in STR) or DEX (all in DEX) beginners: oddjobs "STR Beginner" and "DEX Beginner"; 60% STR. */
    static String permaName(int charId) {
        java.util.Random r = seeded(charId, 23); // the same stream as permaRoll, its second draw
        r.nextInt(1000);
        return r.nextInt(100) < 60 ? "permastr" : "permadex";
    }

    private static java.util.Random seeded(int charId, int salt) {
        java.util.Random r = new java.util.Random(charId * 0x9E3779B97F4A7C15L + salt);
        r.nextLong(); // first draws of neighbouring seeds are correlated
        r.nextLong();
        return r;
    }

    /** Next AP of a perma-beginner: DEX beginners all DEX; STR beginners all STR but 1 point in 5 of it in DEX, or a beginner cannot hit what he trains on (accuracy is 0.8 DEX + 0.5 LUK). */
    static int permaAp(int main, int str, int dex) {
        return main == STR && dex * 4 >= str ? STR : DEX;
    }

    /** Whether this character is a perma-beginner: a fixed function of his id. */
    static boolean permaRoll(int charId) {
        return seeded(charId, 23).nextInt(1000) < PERMA_PER_MILLE;
    }

    private static String buildOf(String notes) {
        if (notes != null) {
            for (String l : notes.split("\n")) {
                if (l.startsWith("build:")) {
                    return l.substring(6).trim();
                }
            }
        }
        return null;
    }

    /** The notes of a perma-beginner: the plan is just the beginner (so BotSolo.job has nothing to advance to) and the build says which. */
    static String withPerma(String notes, int charId) {
        StringBuilder b = new StringBuilder("plan: 0\nbuild: ").append(permaName(charId)).append('\n');
        if (notes != null) {
            for (String l : notes.split("\n")) {
                if (!l.isEmpty() && !l.startsWith("plan:") && !l.startsWith("build:")) {
                    b.append(l).append('\n');
                }
            }
        }
        return b.toString();
    }

    /** The AP code a perma-beginner puts everything in (STR or DEX, see permaAp), 0 for anyone else. A beginner who rolls it becomes one here, once, and it is stored in his notes. */
    public static int perma(Character chr) {
        String notes = BotData.notes(chr.getId());
        String build = buildOf(notes);
        if (build == null && chr.getJob().getId() == 0 && chr.getLevel() <= 10 && permaRoll(chr.getId())) {
            BotData.notes(chr.getId(), withPerma(notes, chr.getId()));
            build = permaName(chr.getId());
        }
        return "permastr".equals(build) ? STR : "permadex".equals(build) ? DEX : 0;
    }

    /** Branch by 2nd-job line (job / 10): Explorer 11..52, Cygnus 111..151, Aran 211, Evan 221; the new ones come with their tables. */
    public static final Map<Integer, Branch> LINES = Map.ofEntries(
            Map.entry(11, FIGHTER), Map.entry(12, PAGE), Map.entry(13, SPEARMAN),
            Map.entry(21, FIRE_POISON), Map.entry(22, ICE_LIGHTNING), Map.entry(23, CLERIC),
            Map.entry(31, HUNTER), Map.entry(32, CROSSBOWMAN),
            Map.entry(41, ASSASSIN), Map.entry(42, BANDIT),
            Map.entry(51, BRAWLER), Map.entry(52, GUNSLINGER),
            Map.entry(111, DAWN_WARRIOR), Map.entry(121, BLAZE_WIZARD), Map.entry(131, WIND_ARCHER), Map.entry(141, NIGHT_WALKER), Map.entry(151, THUNDER_BREAKER));

    /**
     * What a character of the branch wears. reqJob = Character.wz `info/reqJob` bit of the class (1 warrior, 2 mage, 4 bowman, 8 thief, 16 pirate;
     * 0 = any class). weapons = item id / 10000, standard first. ammo = USE item id / 1000 kept in stock (0 = none).
     */
    public record Gear(int reqJob, int[] weapons, int ammo) {
    }

    /** Worn slots a seeded character fills: hat, top or overall, bottom, shoes, gloves, cape, weapon; shield (-10) only with a one-handed weapon. */
    static final short[] SLOTS = {-1, -5, -6, -7, -8, -9, -11};

    public static boolean shield(int weaponType) {
        return weaponType >= 130 && weaponType <= 133 || weaponType == 137 || weaponType == 138;
    }

    public static final Map<Integer, Gear> GEAR = Map.ofEntries(
            Map.entry(11, new Gear(1, new int[]{140, 130, 141, 131}, 0)),
            Map.entry(12, new Gear(1, new int[]{142, 132, 140, 130}, 0)), // blunt weapon first: at 1st job a sword means Fighter
            Map.entry(13, new Gear(1, new int[]{143, 144}, 0)),
            Map.entry(21, new Gear(2, new int[]{137, 138}, 0)),
            Map.entry(22, new Gear(2, new int[]{137, 138}, 0)),
            Map.entry(23, new Gear(2, new int[]{137, 138}, 0)),
            Map.entry(31, new Gear(4, new int[]{145}, 2060)),
            Map.entry(32, new Gear(4, new int[]{146}, 2061)),
            Map.entry(41, new Gear(8, new int[]{147}, 2070)),
            Map.entry(42, new Gear(8, new int[]{133}, 0)),
            Map.entry(51, new Gear(16, new int[]{148}, 0)),
            Map.entry(52, new Gear(16, new int[]{149}, 2330)),
            Map.entry(111, new Gear(1, new int[]{140, 130}, 0)),
            Map.entry(121, new Gear(2, new int[]{137, 138}, 0)),
            Map.entry(131, new Gear(4, new int[]{145}, 2060)),
            Map.entry(141, new Gear(8, new int[]{147}, 2070)),
            Map.entry(151, new Gear(16, new int[]{148}, 0)));

    private BotBuild() {
    }

    /** The LINES / VARIANTS / GEAR key of a Cygnus, Aran or Evan job: each has one line per class, so a 1st job keys to it too (1100 -> 111, 2100 -> 211, 2200 -> 221). */
    static int lineKey(int job) {
        return job % 100 == 0 ? job / 100 * 10 + 1 : job / 10;
    }

    /** The VARIANTS / GEAR key of any job: job / 10 for an Explorer, lineKey for the others. */
    public static int key(int job) {
        return JobFamily.of(job) == JobFamily.Family.EXPLORER ? job / 10 : lineKey(job);
    }

    /** The branch of a job (Explorer 1st job: by the worn weapon type, item id / 10000), null for a beginner stage or a line with no table yet (the new families: keys 111..151, 211, 221). */
    public static Branch branch(int job, int weaponType) {
        if (JobFamily.of(job) != JobFamily.Family.EXPLORER) {
            return JobFamily.beginner(job) ? null : LINES.get(lineKey(job));
        }
        if (job < 100 || job > 522) {
            return null;
        }
        if (job % 100 != 0) {
            return LINES.get(job / 10);
        }
        return LINES.get(switch (job) {
            case 100 -> weaponType == 132 || weaponType == 142 ? 12 : weaponType == 143 || weaponType == 144 ? 13 : 11;
            case 200 -> 21;
            case 300 -> weaponType == 146 ? 32 : 31;
            case 400 -> weaponType == 133 ? 42 : 41;
            default -> weaponType == 149 ? 52 : 51;
        });
    }

    /** The job whose branch he builds and whose weapon types he wears: at 1st job the 2nd job of his plan, else his own job. */
    public static int lineJob(Character chr) {
        int job = chr.getJob().getId();
        List<Integer> plan = job > 0 && job % 100 == 0 ? BotSolo.plan(chr.getId()) : List.of();
        return plan.size() > 1 && plan.get(0) == job ? plan.get(1) : job;
    }

    static final int TWO_HANDED_PERCENT = 60;

    /** Fighters, Pages and Dawn Warriors (job / 10 of 11, 12, 111): 60% of them, by id, take a two-handed weapon for a new pick, the rest a one-handed one with a shield. Any other weapon type fits. */
    public static boolean handFits(int charId, int lineJob, int type) {
        if (lineJob / 10 != 11 && lineJob / 10 != 12 && lineJob / 10 != 111 || type < 130 || type > 142) {
            return true;
        }
        boolean two = new java.util.Random(charId * 0x9E3779B97F4A7C15L + 7).nextInt(100) < TWO_HANDED_PERCENT;
        return two == (type >= 140);
    }

    /** Which of a stage's n builds a character follows: variant 0 (AyumiLove's recommended one) twice as likely as any other. */
    static int variant(int charId, int stage, int n) {
        return n == 1 ? 0 : Math.max(0, new java.util.Random(charId * 0x9E3779B97F4A7C15L + 31L * stage + 13).nextInt(n + 1) - 1);
    }

    /** The same with the SP rows of his variant first. */
    static int[][] table(Branch b, int weaponType, int charId, Variant v) {
        List<int[]> rows = new ArrayList<>(List.of(v.first()));
        rows.addAll(List.of(table(b, weaponType, charId)));
        return rows.toArray(new int[0][]);
    }

    /** The character's whole SP table: per stage the build he follows. */
    static int[][] table(Branch b, int weaponType, int charId) {
        int[][][][] stages = b.sp();
        if (b.spAlt() != null) {
            for (int t : b.alt()) {
                if (t == weaponType) {
                    stages = b.spAlt();
                }
            }
        }
        List<int[]> rows = new ArrayList<>();
        for (int s = 0; s < stages.length; s++) {
            rows.addAll(List.of(stages[s][variant(charId, s, stages[s].length)]));
        }
        return rows.toArray(new int[0][]);
    }

    static int nextAp(Branch b, int main, int sec, int level, int cap) {
        boolean secondary = switch (b.off()) {
            case WARRIOR -> (sec - 4) * 3 < (main - 35) * 2 && sec < cap;
            case RATIO -> sec * 4 < main && (cap == 0 || sec < cap);
            default -> sec < level + b.off() && (cap == 0 || sec < cap);
        };
        return secondary ? b.sec() : b.main();
    }

    /** The gear's need first: below it the secondary stat takes the point, above it the build's own rule. */
    public static int nextAp(Branch b, int main, int sec, int level, int cap, int need) {
        return need > sec && (cap == 0 || sec < cap) ? b.sec() : nextAp(b, main, sec, level, cap);
    }

    /** First row below its target that the job can hold and that is not skipped, or 0. */
    static int nextSkill(IntUnaryOperator levelOf, int job, int[][] table, IntPredicate skip) {
        return nextSkill(levelOf, job, table, skip, Integer.MAX_VALUE);
    }

    /** The same at a character level: a row with a 3rd element (a level) that he has not reached yet is the one he saves his SP for, so it returns 0. */
    static int nextSkill(IntUnaryOperator levelOf, int job, int[][] table, IntPredicate skip, int level) {
        for (int[] s : table) {
            if (s[0] / 10000 <= job && levelOf.applyAsInt(s[0]) < s[1] && !skip.test(s[0])) {
                return s.length > 2 && level < s[2] ? 0 : s[0];
            }
        }
        return 0;
    }

    private static boolean lists(Branch b, int skill) {
        for (int[][][][] stages : new int[][][][][]{b.sp(), b.spAlt() == null ? new int[0][][][] : b.spAlt()}) {
            for (int[][][] variants : stages) {
                for (int[][] rows : variants) {
                    for (int[] row : rows) {
                        if (row[0] == skill) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /** A skill only a sibling branch (same class, other 2nd job) plans, not his own line: SP put there when he built for the wrong branch. Warriors differ only in guide picks of shared skills, so they keep theirs. */
    static boolean misspent(int line, int skill) {
        if (line / 10 == 1 || !LINES.containsKey(line) || lists(LINES.get(line), skill)) {
            return false;
        }
        for (Map.Entry<Integer, Branch> e : LINES.entrySet()) {
            if (e.getKey() / 10 == line / 10 && lists(e.getValue(), skill)) {
                return true;
            }
        }
        return false;
    }

    /** Takes back the SP of misspent skills, like an SP reset; spend then puts it where the plan wants it. */
    private static void refund(Character chr, int line) {
        for (Map.Entry<Skill, Character.SkillEntry> e : new ArrayList<>(chr.getSkills().entrySet())) {
            int level = e.getValue().skillevel;
            if (level > 0 && misspent(line, e.getKey().getId())) {
                chr.changeSkillLevel(e.getKey(), (byte) 0, e.getValue().masterlevel, e.getValue().expiration);
                chr.gainSp(level, GameConstants.getSkillBook(e.getKey().getId() / 10000), false);
            }
        }
    }

    /** The levels his SP would hold had he followed the table in order: the SP he put in the table's skills, refilled row by row. */
    static Map<Integer, Integer> planned(IntUnaryOperator levelOf, IntUnaryOperator capOf, int job, int[][] table) {
        Map<Integer, Integer> want = new HashMap<>();
        for (int[] s : table) {
            want.putIfAbsent(s[0], 0);
        }
        int budget = 0;
        for (int id : want.keySet()) {
            budget += levelOf.applyAsInt(id);
        }
        for (int[] s : table) {
            if (s[0] / 10000 <= job) {
                int add = Math.min(budget, Math.max(0, Math.min(s[1], capOf.applyAsInt(s[0])) - want.get(s[0])));
                want.merge(s[0], add, Integer::sum);
                budget -= add;
            }
        }
        return want;
    }

    /** Takes back SP put ahead of the plan (an older build order), so spend refills AyumiLove's rows in order. */
    private static void overspent(Character chr, int[][] table) {
        int job = chr.getJob().getId();
        if (job == 2001 || job / 100 == 22) { // Evan's SP books are per stage: moving points between them would strand them
            return;
        }
        IntUnaryOperator cap = id -> {
            Skill sk = SkillFactory.getSkill(id);
            return sk == null ? 0 : sk.isFourthJob() ? chr.getMasterLevel(sk) : sk.getMaxLevel();
        };
        planned(chr::getSkillLevel, cap, job, table).forEach((id, want) -> {
            Skill sk = SkillFactory.getSkill(id);
            int level = chr.getSkillLevel(id);
            if (sk != null && level > want) {
                chr.changeSkillLevel(sk, (byte) (int) want, chr.getMasterLevel(sk), chr.getSkillExpiration(sk));
                chr.gainSp(level - want, GameConstants.getSkillBook(id / 10000), false);
            }
        });
    }

    private static int stat(Character c, int code) {
        return switch (code) {
            case STR -> c.getStr();
            case DEX -> c.getDex();
            case INT -> c.getInt();
            default -> c.getLuk();
        };
    }

    /** His whole SP table as he spends it (his variant's rows first); empty for a job with no branch. */
    public static int[][] tableOf(Character chr) {
        Item w = chr.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        int type = w == null ? 0 : w.getItemId() / 10000;
        Branch b = branch(lineJob(chr), type);
        return b == null ? new int[0][] : table(b, type, chr.getId(), variant(chr.getId(), key(lineJob(chr))));
    }

    /** The skills whose mastery books he wants, in his table's order: 4th-job rows above the skill's master level. */
    public static List<Integer> bookSkills(Character chr) {
        List<Integer> out = new ArrayList<>();
        int job = chr.getJob().getId();
        if (job % 10 != 2 || job / 100 == 22) {
            return out;
        }
        for (int[] s : tableOf(chr)) {
            Skill sk = SkillFactory.getSkill(s[0]);
            if (s[0] / 10000 <= job && sk != null && sk.isFourthJob() && s[1] > chr.getMasterLevel(sk) && !out.contains(s[0])) {
                out.add(s[0]);
            }
        }
        return out;
    }

    /** All unspent AP and SP; safe to call any time. A skill that does not level (4th job without its book, no points in its pool) is skipped, so it always ends. */
    public static void spend(Character chr) {
        Item w = chr.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        int type = w == null ? 0 : w.getItemId() / 10000;
        int job = chr.getJob().getId();
        Client c = chr.getClient();
        int block = chr.getBeginnerSkillBlock();
        for (int[] s : new int[][]{{block + 1002, 3}, {block + (chr.getId() % 2 == 0 ? 1000 : 1001), 3}}) { // the 6 free beginner points: Nimble Feet, then Three Snails or Recovery
            while (SkillFactory.getSkill(s[0]) != null && chr.getSkillLevel(s[0]) < s[1] && chr.getLevel() > 1) {
                int before = chr.getSkillLevel(s[0]);
                AssignSPProcessor.SPAssignAction(c, s[0]);
                if (chr.getSkillLevel(s[0]) == before) {
                    break;
                }
                BotEvents.emit(chr, BotEvents.Kind.SP, s[0], chr.getSkillLevel(s[0]), 0, 0);
            }
        }
        Branch b = branch(lineJob(chr), type);
        if (b == null) {
            int main = job == 0 ? perma(chr) : 0;
            for (int ap = chr.getRemainingAp(); main != 0 && ap > 0; ap--) {
                int pick = permaAp(main, chr.getStr(), chr.getDex());
                AssignAPProcessor.APAssignAction(c, pick);
                BotEvents.emit(chr, BotEvents.Kind.AP, pick, stat(chr, pick), 0, 0);
            }
            return;
        }
        refund(chr, key(lineJob(chr)));
        Variant var = variant(chr.getId(), key(lineJob(chr)));
        int cap = var.cap() >= 0 ? var.cap() : b.cap();
        int need = var.name().equals("standard") ? BotGear.secNeed(lineJob(chr), chr.getLevel(), b.main(), b.sec(), stat(chr, b.main()), cap) : -1; // the "less" variants live on gear bonuses
        for (int ap = chr.getRemainingAp(); ap > 0; ap--) {
            int pick = nextAp(b, stat(chr, b.main()), stat(chr, b.sec()), chr.getLevel(), cap, need);
            AssignAPProcessor.APAssignAction(c, pick);
            BotEvents.emit(chr, BotEvents.Kind.AP, pick, stat(chr, pick), 0, 0);
        }
        int[][] table = table(b, type, chr.getId(), var);
        overspent(chr, table);
        Set<Integer> stuck = new HashSet<>();
        for (int sp = chr.getRemainingSp(); sp > 0; ) {
            int skill = nextSkill(chr::getSkillLevel, job, table, stuck::contains, chr.getLevel());
            if (skill == 0) {
                return;
            }
            int before = chr.getSkillLevel(skill);
            AssignSPProcessor.SPAssignAction(c, skill);
            if (chr.getSkillLevel(skill) > before) {
                sp--;
                BotEvents.emit(chr, BotEvents.Kind.SP, skill, chr.getSkillLevel(skill), 0, 0);
            } else {
                stuck.add(skill);
            }
        }
    }
}
