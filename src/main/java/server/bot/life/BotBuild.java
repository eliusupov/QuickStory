package server.bot.life;

import server.bot.BotEvents;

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
import server.bot.fight.BotFight;
import server.life.LifeFactory;
import server.life.Monster;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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

    /**
     * main / sec = AP codes (STR 64, DEX 128, INT 256, LUK 512). The secondary gets 1 AP in 5 (sec x 4 < main) until it reaches cap (0 = no cap).
     * alt = weapon types (item id / 10000) that pick spAlt instead of sp (null spAlt: one table).
     */
    public record Branch(int main, int sec, int cap, int[] alt, int[][] sp, int[][] spAlt) {
    }

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/09/14/maplestory-warrior-skills/ , .../2008/09/14/maplestory-fighter-skills/ , .../2008/09/19/maplestory-crusader-skills/ , .../2008/09/11/maplestory-hero-skills/
    private static final Branch FIGHTER = new Branch(STR, DEX, 0, new int[]{131, 141},
            new int[][]{
                    {Warrior.IMPROVED_HPREC, 5}, {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 13}, {SLASH_BLAST, 12}, {POWER_STRIKE, 20},
                    {SLASH_BLAST, 20}, {Warrior.IMPROVED_HPREC, 11},
                    {Fighter.SWORD_MASTERY, 19}, {Fighter.FINAL_ATTACK_SWORD, 30}, {Fighter.RAGE, 20}, {Fighter.POWER_GUARD, 30},
                    {Fighter.SWORD_MASTERY, 20}, {Fighter.SWORD_BOOSTER, 20},
                    {Crusader.COMBO, 30}, {Crusader.SWORD_COMA, 30}, {Crusader.SWORD_PANIC, 30}, {Crusader.SHOUT, 30}, {Crusader.ARMOR_CRASH, 7},
                    {Crusader.IMPROVING_MPREC, 20}, {Crusader.ARMOR_CRASH, 11},
                    {Hero.RUSH, 1}, {Hero.ADVANCED_COMBO, 1}, {Hero.BRANDISH, 30}, {Hero.ADVANCED_COMBO, 30}, {Hero.STANCE, 20},
                    {Hero.MAPLE_WARRIOR, 9}, {Hero.RUSH, 10}, {Hero.STANCE, 30}, {Hero.MAPLE_WARRIOR, 20}, {Hero.ENRAGE, 30}, {Hero.RUSH, 30},
                    {Hero.GUARDIAN, 30}, {Hero.ACHILLES, 30}, {Hero.HEROS_WILL, 5}, {Hero.MAPLE_WARRIOR, 30},
            },
            new int[][]{
                    {Warrior.IMPROVED_HPREC, 5}, {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 13}, {SLASH_BLAST, 12}, {POWER_STRIKE, 20},
                    {SLASH_BLAST, 20}, {Warrior.IMPROVED_HPREC, 11},
                    {Fighter.AXE_MASTERY, 19}, {Fighter.FINAL_ATTACK_AXE, 30}, {Fighter.RAGE, 20}, {Fighter.POWER_GUARD, 30},
                    {Fighter.AXE_MASTERY, 20}, {Fighter.AXE_BOOSTER, 20},
                    {Crusader.COMBO, 30}, {Crusader.AXE_COMA, 30}, {Crusader.AXE_PANIC, 30}, {Crusader.SHOUT, 30}, {Crusader.ARMOR_CRASH, 7},
                    {Crusader.IMPROVING_MPREC, 20}, {Crusader.ARMOR_CRASH, 11},
                    {Hero.RUSH, 1}, {Hero.ADVANCED_COMBO, 1}, {Hero.BRANDISH, 30}, {Hero.ADVANCED_COMBO, 30}, {Hero.STANCE, 20},
                    {Hero.MAPLE_WARRIOR, 9}, {Hero.RUSH, 10}, {Hero.STANCE, 30}, {Hero.MAPLE_WARRIOR, 20}, {Hero.ENRAGE, 30}, {Hero.RUSH, 30},
                    {Hero.GUARDIAN, 30}, {Hero.ACHILLES, 30}, {Hero.HEROS_WILL, 5}, {Hero.MAPLE_WARRIOR, 30},
            });

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/09/14/maplestory-page-skills/ , .../2008/09/19/maplestory-white-knight-skills/ , .../2008/09/19/maplestory-paladin-skills/
    private static final Branch PAGE = new Branch(STR, DEX, 50, new int[]{132, 142},
            new int[][]{
                    {Warrior.IMPROVED_HPREC, 5}, {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 13}, {SLASH_BLAST, 12}, {POWER_STRIKE, 20},
                    {SLASH_BLAST, 20}, {Warrior.IMPROVED_HPREC, 11},
                    {Page.SWORD_MASTERY, 19}, {Page.FINAL_ATTACK_SWORD, 30}, {Page.THREATEN, 20}, {Page.POWER_GUARD, 30},
                    {Page.SWORD_MASTERY, 20}, {Page.SWORD_BOOSTER, 20},
                    {WhiteKnight.SWORD_ICE_CHARGE, 1}, {WhiteKnight.SWORD_FIRE_CHARGE, 30}, {WhiteKnight.SWORD_ICE_CHARGE, 30},
                    {WhiteKnight.SWORD_LIT_CHARGE, 30}, {WhiteKnight.CHARGE_BLOW, 30}, {WhiteKnight.IMPROVING_MP_RECOVERY, 20},
                    {WhiteKnight.MAGIC_CRASH, 11},
                    {Paladin.RUSH, 1}, {Paladin.SWORD_HOLY_CHARGE, 20}, {Paladin.BLAST, 30}, {Paladin.MAPLE_WARRIOR, 9}, {Paladin.STANCE, 5},
                    {Paladin.ADVANCED_CHARGE, 10}, {Paladin.HEAVENS_HAMMER, 30}, {Paladin.STANCE, 30}, {Paladin.RUSH, 30},
                    {Paladin.HEROS_WILL, 1}, {Paladin.ACHILLES, 30}, {Paladin.GUARDIAN, 30}, {Paladin.MAPLE_WARRIOR, 30},
                    {Paladin.HEROS_WILL, 5},
            },
            new int[][]{
                    {Warrior.IMPROVED_HPREC, 5}, {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 13}, {SLASH_BLAST, 12}, {POWER_STRIKE, 20},
                    {SLASH_BLAST, 20}, {Warrior.IMPROVED_HPREC, 11},
                    {Page.BW_MASTERY, 19}, {Page.FINAL_ATTACK_BW, 30}, {Page.THREATEN, 20}, {Page.POWER_GUARD, 30},
                    {Page.BW_MASTERY, 20}, {Page.BW_BOOSTER, 20},
                    {WhiteKnight.BW_ICE_CHARGE, 1}, {WhiteKnight.BW_FIRE_CHARGE, 30}, {WhiteKnight.BW_ICE_CHARGE, 30},
                    {WhiteKnight.BW_LIT_CHARGE, 30}, {WhiteKnight.CHARGE_BLOW, 30}, {WhiteKnight.IMPROVING_MP_RECOVERY, 20},
                    {WhiteKnight.MAGIC_CRASH, 11},
                    {Paladin.RUSH, 1}, {Paladin.BW_HOLY_CHARGE, 20}, {Paladin.BLAST, 30}, {Paladin.MAPLE_WARRIOR, 9}, {Paladin.STANCE, 5},
                    {Paladin.ADVANCED_CHARGE, 10}, {Paladin.HEAVENS_HAMMER, 30}, {Paladin.STANCE, 30}, {Paladin.RUSH, 30},
                    {Paladin.HEROS_WILL, 1}, {Paladin.ACHILLES, 30}, {Paladin.GUARDIAN, 30}, {Paladin.MAPLE_WARRIOR, 30},
                    {Paladin.HEROS_WILL, 5},
            });

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/09/14/maplestory-spearman-skills/ , .../2008/09/19/maplestory-dragon-knight-skills/ , .../2008/09/10/maplestory-dark-knight-skills/
    private static final Branch SPEARMAN = new Branch(STR, DEX, 50, new int[]{144},
            new int[][]{
                    {Warrior.IMPROVED_HPREC, 5}, {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 13}, {SLASH_BLAST, 12}, {POWER_STRIKE, 20},
                    {SLASH_BLAST, 20}, {Warrior.IMPROVED_HPREC, 11},
                    {Spearman.SPEAR_MASTERY, 19}, {Spearman.SPEAR_BOOSTER, 6}, {Spearman.FINAL_ATTACK_SPEAR, 30}, {Spearman.SPEAR_MASTERY, 20},
                    {Spearman.IRON_WILL, 3}, {Spearman.HYPER_BODY, 30}, {Spearman.SPEAR_BOOSTER, 20}, {Spearman.IRON_WILL, 20},
                    {DragonKnight.ELEMENTAL_RESISTANCE, 1}, {DragonKnight.SPEAR_CRUSHER, 30}, {DragonKnight.DRAGON_BLOOD, 20},
                    {DragonKnight.ELEMENTAL_RESISTANCE, 10}, {DragonKnight.SACRIFICE, 3}, {DragonKnight.DRAGON_ROAR, 30},
                    {DragonKnight.ELEMENTAL_RESISTANCE, 20}, {DragonKnight.SPEAR_DRAGON_FURY, 30}, {DragonKnight.POWER_CRASH, 18},
                    {DarkKnight.RUSH, 1}, {DarkKnight.BEHOLDER, 10}, {DarkKnight.MAPLE_WARRIOR, 9}, {DarkKnight.AURA_OF_BEHOLDER, 25},
                    {DarkKnight.ACHILLES, 10}, {DarkKnight.STANCE, 20}, {DarkKnight.ACHILLES, 20}, {DarkKnight.STANCE, 30},
                    {DarkKnight.BERSERK, 20}, {DarkKnight.RUSH, 11}, {DarkKnight.HEX_OF_BEHOLDER, 20}, {DarkKnight.ACHILLES, 30},
                    {DarkKnight.HEROS_WILL, 1}, {DarkKnight.MAPLE_WARRIOR, 30}, {DarkKnight.BERSERK, 30}, {DarkKnight.RUSH, 30},
                    {DarkKnight.MONSTER_MAGNET, 30},
            },
            new int[][]{
                    {Warrior.IMPROVED_HPREC, 5}, {Warrior.IMPROVED_MAXHP, 10}, {POWER_STRIKE, 13}, {SLASH_BLAST, 12}, {POWER_STRIKE, 20},
                    {SLASH_BLAST, 20}, {Warrior.IMPROVED_HPREC, 11},
                    {Spearman.POLEARM_MASTERY, 19}, {Spearman.POLEARM_BOOSTER, 6}, {Spearman.FINAL_ATTACK_POLEARM, 30}, {Spearman.POLEARM_MASTERY, 20},
                    {Spearman.IRON_WILL, 3}, {Spearman.HYPER_BODY, 30}, {Spearman.POLEARM_BOOSTER, 20}, {Spearman.IRON_WILL, 20},
                    {DragonKnight.ELEMENTAL_RESISTANCE, 1}, {DragonKnight.POLE_ARM_DRAGON_FURY, 30}, {DragonKnight.DRAGON_BLOOD, 20},
                    {DragonKnight.ELEMENTAL_RESISTANCE, 10}, {DragonKnight.SACRIFICE, 3}, {DragonKnight.DRAGON_ROAR, 30},
                    {DragonKnight.ELEMENTAL_RESISTANCE, 20}, {DragonKnight.SACRIFICE, 30}, {DragonKnight.POWER_CRASH, 18},
                    {DarkKnight.RUSH, 1}, {DarkKnight.BEHOLDER, 10}, {DarkKnight.MAPLE_WARRIOR, 9}, {DarkKnight.AURA_OF_BEHOLDER, 25},
                    {DarkKnight.ACHILLES, 10}, {DarkKnight.STANCE, 20}, {DarkKnight.ACHILLES, 20}, {DarkKnight.STANCE, 30},
                    {DarkKnight.BERSERK, 20}, {DarkKnight.RUSH, 11}, {DarkKnight.HEX_OF_BEHOLDER, 20}, {DarkKnight.ACHILLES, 30},
                    {DarkKnight.HEROS_WILL, 1}, {DarkKnight.MAPLE_WARRIOR, 30}, {DarkKnight.BERSERK, 30}, {DarkKnight.RUSH, 30},
                    {DarkKnight.MONSTER_MAGNET, 30},
            });

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/08/17/maplestory-magician-skills/ , .../2008/08/17/maplestory-fire-poison-wizard-skills/ , .../2008/09/19/maplestory-3rd-job-fire-poison-skills/ (no 4th-job page: rows kept from digitaltq)
    private static final Branch FIRE_POISON = new Branch(INT, LUK, 0, new int[]{},
            new int[][]{
                    {Magician.ENERGY_BOLT, 1}, {Magician.IMPROVED_MP_RECOVERY, 5}, {Magician.IMPROVED_MAX_MP_INCREASE, 10},
                    {Magician.MAGIC_CLAW, 11}, {Magician.IMPROVED_MP_RECOVERY, 9}, {Magician.MAGIC_CLAW, 20}, {Magician.IMPROVED_MP_RECOVERY, 16},
                    {Magician.MAGIC_GUARD, 20},
                    {FPWizard.TELEPORT, 1}, {FPWizard.POISON_BREATH, 30}, {FPWizard.TELEPORT, 20}, {FPWizard.SLOW, 20}, {FPWizard.MP_EATER, 20},
                    {FPWizard.MEDITATION, 20}, {FPWizard.FIRE_ARROW, 12},
                    {FPMage.ELEMENT_AMPLIFICATION, 3}, {FPMage.SEAL, 1}, {FPMage.POISON_MIST, 30}, {FPMage.SPELL_BOOSTER, 11}, {FPMage.SEAL, 20},
                    {FPMage.EXPLOSION, 30}, {FPMage.ELEMENT_AMPLIFICATION, 30}, {FPMage.ELEMENT_COMPOSITION, 30},
                    {FPArchMage.METEOR_SHOWER, 10}, {FPArchMage.MAPLE_WARRIOR, 10}, {FPArchMage.METEOR_SHOWER, 30}, {FPArchMage.MAPLE_WARRIOR, 20},
                    {FPArchMage.PARALYZE, 30}, {FPArchMage.MAPLE_WARRIOR, 30}, {FPArchMage.ELQUINES, 30}, {FPArchMage.INFINITY, 30},
                    {FPArchMage.FIRE_DEMON, 30}, {FPArchMage.MANA_REFLECTION, 30}, {FPArchMage.BIG_BANG, 30}, {FPArchMage.HEROS_WILL, 1},
            }, null);

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/08/17/maplestory-magician-skills/ , .../2008/08/18/maplestory-icelightning-wizard-skills/ , .../2008/09/19/maplestory-3rd-job-ice-lightning-skills/ (no 4th-job page: rows kept from digitaltq)
    private static final Branch ICE_LIGHTNING = new Branch(INT, LUK, 0, new int[]{},
            new int[][]{
                    {Magician.ENERGY_BOLT, 1}, {Magician.IMPROVED_MP_RECOVERY, 5}, {Magician.IMPROVED_MAX_MP_INCREASE, 10},
                    {Magician.MAGIC_CLAW, 11}, {Magician.IMPROVED_MP_RECOVERY, 9}, {Magician.MAGIC_CLAW, 20}, {Magician.IMPROVED_MP_RECOVERY, 16},
                    {Magician.MAGIC_GUARD, 20},
                    {ILWizard.TELEPORT, 1}, {ILWizard.COLD_BEAM, 30}, {ILWizard.MP_EATER, 3}, {ILWizard.MEDITATION, 20}, {ILWizard.THUNDERBOLT, 30},
                    {ILWizard.TELEPORT, 20}, {ILWizard.MP_EATER, 20}, {ILWizard.SLOW, 1},
                    {ILMage.ICE_STRIKE, 30}, {ILMage.ELEMENT_AMPLIFICATION, 3}, {ILMage.SPELL_BOOSTER, 20}, {ILMage.ELEMENT_AMPLIFICATION, 30},
                    {ILMage.ELEMENT_COMPOSITION, 30}, {ILMage.SEAL, 20}, {ILMage.PARTIAL_RESISTANCE, 20}, {ILMage.THUNDER_SPEAR, 1},
                    {ILArchMage.BLIZZARD, 10}, {ILArchMage.MAPLE_WARRIOR, 10}, {ILArchMage.BLIZZARD, 30}, {ILArchMage.MAPLE_WARRIOR, 20},
                    {ILArchMage.CHAIN_LIGHTNING, 30}, {ILArchMage.MAPLE_WARRIOR, 30}, {ILArchMage.IFRIT, 30}, {ILArchMage.INFINITY, 30},
                    {ILArchMage.ICE_DEMON, 30}, {ILArchMage.MANA_REFLECTION, 30}, {ILArchMage.BIG_BANG, 30}, {ILArchMage.HEROS_WILL, 1},
            }, null);

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/08/17/maplestory-magician-skills/ , .../2008/08/18/maplestory-cleric-skills/ , .../2008/09/19/maplestory-priest-skills/ , .../2008/09/19/maplestory-bishop-skills/ (page ends at level 145: rest kept from digitaltq)
    private static final Branch CLERIC = new Branch(INT, LUK, 0, new int[]{},
            new int[][]{
                    {Magician.ENERGY_BOLT, 1}, {Magician.IMPROVED_MP_RECOVERY, 5}, {Magician.IMPROVED_MAX_MP_INCREASE, 10},
                    {Magician.MAGIC_CLAW, 11}, {Magician.IMPROVED_MP_RECOVERY, 9}, {Magician.MAGIC_CLAW, 20}, {Magician.IMPROVED_MP_RECOVERY, 16},
                    {Magician.MAGIC_GUARD, 20},
                    {Cleric.TELEPORT, 1}, {Cleric.HEAL, 30}, {Cleric.MP_EATER, 20}, {Cleric.TELEPORT, 20}, {Cleric.INVINCIBLE, 20},
                    {Cleric.BLESS, 20}, {Cleric.HOLY_ARROW, 11},
                    {Priest.SHINING_RAY, 1}, {Priest.DISPEL, 3}, {Priest.HOLY_SYMBOL, 2}, {Priest.MYSTIC_DOOR, 1}, {Priest.HOLY_SYMBOL, 30},
                    {Priest.ELEMENTAL_RESISTANCE, 13}, {Priest.SHINING_RAY, 30}, {Priest.ELEMENTAL_RESISTANCE, 20}, {Priest.DISPEL, 20},
                    {Priest.MYSTIC_DOOR, 16}, {Priest.DOOM, 20}, {Priest.SUMMON_DRAGON, 15},
                    {Bishop.GENESIS, 1}, {Bishop.RESURRECTION, 1}, {Bishop.MAPLE_WARRIOR, 9}, {Bishop.INFINITY, 30}, {Bishop.GENESIS, 8},
                    {Bishop.BAHAMUT, 30}, {Bishop.MAPLE_WARRIOR, 30}, {Bishop.ANGEL_RAY, 30}, {Bishop.RESURRECTION, 10}, {Bishop.GENESIS, 30},
                    {Bishop.MANA_REFLECTION, 30}, {Bishop.HOLY_SHIELD, 30}, {Bishop.BIG_BANG, 21},
            }, null);

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/09/14/maplestory-bowman-skills/ , .../2008/09/19/maplestory-hunter-skills/ , .../2008/09/19/maplestory-ranger-skills/ (no usable 4th-job order: rows kept from digitaltq)
    private static final Branch HUNTER = new Branch(DEX, STR, 50, new int[]{},
            new int[][]{
                    {Archer.ARROW_BLOW, 1}, {Archer.BLESSING_OF_AMAZON, 3}, {Archer.EYE_OF_AMAZON, 8}, {Archer.CRITICAL_SHOT, 20},
                    {Archer.DOUBLE_SHOT, 20}, {Archer.FOCUS, 9},
                    {Hunter.ARROW_BOMB, 1}, {Hunter.BOW_MASTERY, 19}, {Hunter.BOW_BOOSTER, 6}, {Hunter.SOUL_ARROW, 3}, {Hunter.FINAL_ATTACK, 30},
                    {Hunter.ARROW_BOMB, 30}, {Hunter.BOW_BOOSTER, 20}, {Hunter.SOUL_ARROW, 20}, {Hunter.BOW_MASTERY, 20},
                    {Ranger.STRAFE, 30}, {Ranger.MORTAL_BLOW, 5}, {Ranger.ARROW_RAIN, 30}, {Ranger.PUPPET, 5}, {Ranger.SILVER_HAWK, 30},
                    {Ranger.INFERNO, 27}, {Ranger.PUPPET, 20}, {Ranger.MORTAL_BLOW, 14},
                    {Bowmaster.HURRICANE, 10}, {Bowmaster.SHARP_EYES, 10}, {Bowmaster.MAPLE_WARRIOR, 10},
                    {Bowmaster.BOW_EXPERT, 10}, {Bowmaster.SHARP_EYES, 20}, {Bowmaster.HURRICANE, 20}, {Bowmaster.BOW_EXPERT, 20},
                    {Bowmaster.SHARP_EYES, 30}, {Bowmaster.HURRICANE, 30}, {Bowmaster.BOW_EXPERT, 30}, {Bowmaster.MAPLE_WARRIOR, 20},
                    {Bowmaster.CONCENTRATE, 30}, {Bowmaster.PHOENIX, 30}, {Bowmaster.MAPLE_WARRIOR, 30}, {Bowmaster.DRAGONS_BREATH, 30},
                    {Bowmaster.HAMSTRING, 30}, {Bowmaster.HEROS_WILL, 1},
            }, null);

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/09/14/maplestory-bowman-skills/ , .../2008/09/15/maplestory-crossbow-skills/ , .../2008/09/19/maplestory-sniper-skills/ (no 4th-job page: rows kept from digitaltq)
    private static final Branch CROSSBOWMAN = new Branch(DEX, STR, 50, new int[]{},
            new int[][]{
                    {Archer.ARROW_BLOW, 1}, {Archer.BLESSING_OF_AMAZON, 3}, {Archer.EYE_OF_AMAZON, 8}, {Archer.CRITICAL_SHOT, 20},
                    {Archer.DOUBLE_SHOT, 20}, {Archer.FOCUS, 9},
                    {Crossbowman.IRON_ARROW, 1}, {Crossbowman.CROSSBOW_MASTERY, 19}, {Crossbowman.CROSSBOW_BOOSTER, 5}, {Crossbowman.SOUL_ARROW, 5},
                    {Crossbowman.IRON_ARROW, 15}, {Crossbowman.FINAL_ATTACK, 30}, {Crossbowman.IRON_ARROW, 30}, {Crossbowman.CROSSBOW_BOOSTER, 15},
                    {Crossbowman.POWER_KNOCKBACK, 10}, {Crossbowman.CROSSBOW_MASTERY, 20}, {Crossbowman.CROSSBOW_BOOSTER, 20},
                    {Crossbowman.SOUL_ARROW, 20},
                    {Sniper.BLIZZARD, 1}, {Sniper.STRAFE, 30}, {Sniper.MORTAL_BLOW, 5}, {Sniper.ARROW_ERUPTION, 10}, {Sniper.BLIZZARD, 11},
                    {Sniper.PUPPET, 6}, {Sniper.ARROW_ERUPTION, 30}, {Sniper.PUPPET, 12}, {Sniper.BLIZZARD, 21}, {Sniper.GOLDEN_EAGLE, 20},
                    {Sniper.PUPPET, 20}, {Sniper.GOLDEN_EAGLE, 30}, {Sniper.MORTAL_BLOW, 15}, {Sniper.THRUST, 5},
                    {Marksman.MARKSMAN_BOOST, 1}, {Marksman.DRAGONS_BREATH, 1}, {Marksman.PIERCING_ARROW, 1},
                    {Marksman.FROST_PREY, 1}, {Marksman.SHARP_EYES, 10}, {Marksman.PIERCING_ARROW, 30}, {Marksman.MAPLE_WARRIOR, 10},
                    {Marksman.MARKSMAN_BOOST, 30}, {Marksman.SHARP_EYES, 20}, {Marksman.MAPLE_WARRIOR, 20}, {Marksman.SNIPE, 30},
                    {Marksman.SHARP_EYES, 30}, {Marksman.FROST_PREY, 30}, {Marksman.MAPLE_WARRIOR, 30}, {Marksman.DRAGONS_BREATH, 30},
                    {Marksman.BLIND, 28}, {Marksman.HEROS_WILL, 1},
            }, null);

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/09/14/maplestory-thief-skills/ , .../2008/09/19/maplestory-assassin-skills/ , .../2008/09/19/maplestory-hermit-skills/ , .../2008/09/19/maplestory-night-lord-skills/
    private static final Branch ASSASSIN = new Branch(LUK, DEX, 70, new int[]{},
            new int[][]{
                    {Rogue.LUCKY_SEVEN, 1}, {NIMBLE_BODY, 3}, {KEEN_EYES, 8}, {Rogue.LUCKY_SEVEN, 20}, {NIMBLE_BODY, 20}, {Rogue.DISORDER, 3},
                    {Rogue.DARK_SIGHT, 10},
                    {Assassin.CLAW_MASTERY, 3}, {Assassin.CRITICAL_THROW, 30}, {Assassin.CLAW_MASTERY, 5}, {Assassin.CLAW_BOOSTER, 5},
                    {Assassin.HASTE, 20}, {Assassin.ENDURE, 3}, {Assassin.DRAIN, 4}, {Assassin.CLAW_MASTERY, 20}, {Assassin.CLAW_BOOSTER, 20},
                    {Assassin.DRAIN, 28},
                    {Hermit.SHADOW_PARTNER, 30}, {Hermit.AVENGER, 5}, {Hermit.FLASH_JUMP, 14}, {Hermit.ALCHEMIST, 11}, {Hermit.AVENGER, 21},
                    {Hermit.FLASH_JUMP, 20}, {Hermit.AVENGER, 30}, {Hermit.ALCHEMIST, 20}, {Hermit.MESO_UP, 20}, {Hermit.SHADOW_WEB, 20},
                    {Hermit.SHADOW_MESO, 11},
                    {NightLord.VENOMOUS_STAR, 20}, {NightLord.SHADOW_SHIFTER, 5}, {NightLord.NINJA_AMBUSH, 20}, {NightLord.SHADOW_STARS, 10},
                    {NightLord.TRIPLE_THROW, 21}, {NightLord.SHADOW_STARS, 30}, {NightLord.NINJA_AMBUSH, 30}, {NightLord.VENOMOUS_STAR, 30},
                    {NightLord.MAPLE_WARRIOR, 20}, {NightLord.NINJA_STORM, 30}, {NightLord.SHADOW_SHIFTER, 10}, {NightLord.TAUNT, 20}, {NightLord.TRIPLE_THROW, 30},
                    {NightLord.SHADOW_SHIFTER, 30}, {NightLord.MAPLE_WARRIOR, 30}, {NightLord.HEROS_WILL, 4},
            }, null);

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/09/14/maplestory-thief-skills/ , .../2008/09/19/maplestory-bandit-skills/ , .../2008/09/19/maplestory-chief-bandit-skills/ , .../2008/09/19/maplestory-shadower-skills/
    private static final Branch BANDIT = new Branch(LUK, DEX, 70, new int[]{},
            new int[][]{
                    {Rogue.DOUBLE_STAB, 20}, {NIMBLE_BODY, 20}, {Rogue.DISORDER, 3}, {Rogue.DARK_SIGHT, 18},
                    {Bandit.DAGGER_MASTERY, 19}, {Bandit.SAVAGE_BLOW, 30}, {Bandit.DAGGER_BOOSTER, 5}, {Bandit.HASTE, 20},
                    {Bandit.DAGGER_BOOSTER, 20}, {Bandit.DAGGER_MASTERY, 20}, {Bandit.ENDURE, 20}, {Bandit.STEAL, 9},
                    {ChiefBandit.ASSAULTER, 1}, {ChiefBandit.BAND_OF_THIEVES, 18}, {ChiefBandit.ASSAULTER, 30}, {ChiefBandit.CHAKRA, 3},
                    {ChiefBandit.MESO_GUARD, 7}, {ChiefBandit.MESO_EXPLOSION, 30}, {ChiefBandit.PICKPOCKET, 20}, {ChiefBandit.MESO_GUARD, 20},
                    {ChiefBandit.BAND_OF_THIEVES, 30}, {ChiefBandit.CHAKRA, 20}, {ChiefBandit.SHIELD_MASTERY, 1},
                    {Shadower.BOOMERANG_STEP, 1}, {Shadower.VENOMOUS_STAB, 1}, {Shadower.SHADOW_SHIFTER, 1}, {Shadower.ASSASSINATE, 1},
                    {Shadower.MAPLE_WARRIOR, 1}, {Shadower.BOOMERANG_STEP, 30}, {Shadower.VENOMOUS_STAB, 30}, {Shadower.SHADOW_SHIFTER, 30},
                    {Shadower.ASSASSINATE, 30}, {Shadower.MAPLE_WARRIOR, 20}, {Shadower.TAUNT, 2}, {Shadower.SMOKE_SCREEN, 30},
                    {Shadower.NINJA_AMBUSH, 30}, {Shadower.TAUNT, 30}, {Shadower.MAPLE_WARRIOR, 30}, {Shadower.HEROS_WILL, 5},
            }, null);

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/09/19/maplestory-pirate-skills/ , .../2008/09/19/maplestory-infighter-skills/ , .../2008/09/19/maplestory-buccaneer-skills/ , .../2008/11/21/maplestory-viper-buccaneer-skills-skill-build/
    private static final Branch BRAWLER = new Branch(STR, DEX, 70, new int[]{},
            new int[][]{
                    {Pirate.SOMERSAULT_KICK, 20}, {Pirate.BULLET_TIME, 20}, {Pirate.FLASH_FIST, 20},
                    {Brawler.IMPROVE_MAX_HP, 10}, {Brawler.BACK_SPIN_BLOW, 1}, {Brawler.CORKSCREW_BLOW, 1}, {Brawler.KNUCKLER_MASTERY, 5},
                    {Brawler.KNUCKLER_BOOSTER, 6}, {Brawler.KNUCKLER_MASTERY, 19}, {Brawler.CORKSCREW_BLOW, 20}, {Brawler.DOUBLE_UPPERCUT, 20},
                    {Brawler.BACK_SPIN_BLOW, 20}, {Brawler.KNUCKLER_BOOSTER, 20}, {Brawler.MP_RECOVERY, 10}, {Brawler.KNUCKLER_MASTERY, 20},
                    {Brawler.OAK_BARREL, 1},
                    {Marauder.STUN_MASTERY, 19}, {Marauder.ENERGY_CHARGE, 16}, {Marauder.ENERGY_BLAST, 8}, {Marauder.ENERGY_CHARGE, 26},
                    {Marauder.ENERGY_BLAST, 22}, {Marauder.ENERGY_CHARGE, 40}, {Marauder.ENERGY_BLAST, 30}, {Marauder.TRANSFORMATION, 20},
                    {Marauder.SHOCKWAVE, 30}, {Marauder.ENERGY_DRAIN, 11}, {Marauder.STUN_MASTERY, 20},
                    {Buccaneer.BARRAGE, 1}, {Buccaneer.DRAGON_STRIKE, 1}, {Buccaneer.SPEED_INFUSION, 1}, {Buccaneer.TIME_LEAP, 1},
                    {Buccaneer.SPEED_INFUSION, 11}, {Buccaneer.DRAGON_STRIKE, 20}, {Buccaneer.BARRAGE, 10}, {Buccaneer.DRAGON_STRIKE, 30},
                    {Buccaneer.SUPER_TRANSFORMATION, 5}, {Buccaneer.BARRAGE, 30}, {Buccaneer.SUPER_TRANSFORMATION, 20}, {Buccaneer.DEMOLITION, 30},
                    {Buccaneer.SNATCH, 6}, {Buccaneer.MAPLE_WARRIOR, 10}, {Buccaneer.SNATCH, 20}, {Buccaneer.ENERGY_ORB, 30},
                    {Buccaneer.MAPLE_WARRIOR, 20}, {Buccaneer.TIME_LEAP, 30}, {Buccaneer.SPEED_INFUSION, 20}, {Buccaneer.MAPLE_WARRIOR, 30},
                    {Buccaneer.SNATCH, 30},
            }, null);

    // AyumiLove pre-Big Bang blog: https://ayumilovemaple.wordpress.com/2008/09/19/maplestory-pirate-skills/ , .../2008/09/19/maplestory-gunslinger-skills/ , .../2008/09/19/maplestory-valkyrie-skills/ , .../2008/11/17/maplestory-captain-corsair-skill-build/
    private static final Branch GUNSLINGER = new Branch(DEX, STR, 70, new int[]{},
            new int[][]{
                    {Pirate.DASH, 1}, {Pirate.DOUBLE_SHOT, 20}, {Pirate.BULLET_TIME, 20}, {Pirate.DASH, 10}, {Pirate.SOMERSAULT_KICK, 11},
                    {Gunslinger.GUN_MASTERY, 20}, {Gunslinger.INVISIBLE_SHOT, 20}, {Gunslinger.WINGS, 5}, {Gunslinger.RECOIL_SHOT, 20}, {Gunslinger.GUN_BOOSTER, 20},
                    {Gunslinger.BLANK_SHOT, 20}, {Gunslinger.WINGS, 10}, {Gunslinger.GRENADE, 11},
                    {Outlaw.BURST_FIRE, 20}, {Outlaw.OCTOPUS, 21}, {Outlaw.ICE_SPLITTER, 21}, {Outlaw.OCTOPUS, 30}, {Outlaw.GAVIOTA, 30},
                    {Outlaw.ICE_SPLITTER, 30}, {Outlaw.FLAME_THROWER, 11}, {Outlaw.HOMING_BEACON, 30},
                    {Corsair.ELEMENTAL_BOOST, 1}, {Corsair.WRATH_OF_THE_OCTOPI, 1}, {Corsair.AERIAL_STRIKE, 1}, {Corsair.BATTLE_SHIP, 1},
                    {Corsair.BATTLESHIP_CANNON, 30}, {Corsair.BATTLESHIP_TORPEDO, 1}, {Corsair.HYPNOTIZE, 1}, {Corsair.AERIAL_STRIKE, 30},
                    {Corsair.RAPID_FIRE, 30}, {Corsair.BULLSEYE, 20}, {Corsair.ELEMENTAL_BOOST, 16}, {Corsair.WRATH_OF_THE_OCTOPI, 20},
                    {Corsair.ELEMENTAL_BOOST, 30}, {Corsair.MAPLE_WARRIOR, 20}, {Corsair.BATTLESHIP_TORPEDO, 30}, {Corsair.HYPNOTIZE, 20},
                    {Corsair.MAPLE_WARRIOR, 30},
            }, null);

    /** Branch by 2nd-job line (job / 10). */
    public static final Map<Integer, Branch> LINES = Map.ofEntries(
            Map.entry(11, FIGHTER), Map.entry(12, PAGE), Map.entry(13, SPEARMAN),
            Map.entry(21, FIRE_POISON), Map.entry(22, ICE_LIGHTNING), Map.entry(23, CLERIC),
            Map.entry(31, HUNTER), Map.entry(32, CROSSBOWMAN),
            Map.entry(41, ASSASSIN), Map.entry(42, BANDIT),
            Map.entry(51, BRAWLER), Map.entry(52, GUNSLINGER));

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
            Map.entry(52, new Gear(16, new int[]{149}, 2330)));

    private BotBuild() {
    }

    /** The branch of an Explorer job (1st job: by the worn weapon type, item id / 10000), null for anyone else. */
    public static Branch branch(int job, int weaponType) {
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

    /** Fighters and Pages (job / 10 of 11, 12): 60% of them, by id, take a two-handed weapon for a new pick, the rest a one-handed one with a shield. Any other weapon type fits. */
    public static boolean handFits(int charId, int lineJob, int type) {
        if (lineJob / 10 != 11 && lineJob / 10 != 12 || type < 130 || type > 142) {
            return true;
        }
        boolean two = new java.util.Random(charId * 0x9E3779B97F4A7C15L + 7).nextInt(100) < TWO_HANDED_PERCENT;
        return two == (type >= 140);
    }

    static int[][] table(Branch b, int weaponType) {
        if (b.spAlt() != null) {
            for (int t : b.alt()) {
                if (t == weaponType) {
                    return b.spAlt();
                }
            }
        }
        return b.sp();
    }

    static int nextAp(Branch b, int main, int sec) {
        return sec * 4 < main && (b.cap() == 0 || sec < b.cap()) ? b.sec() : b.main();
    }

    /** First row below its target that the job can hold and that is not skipped, or 0. */
    static int nextSkill(IntUnaryOperator levelOf, int job, int[][] table, IntPredicate skip) {
        for (int[] s : table) {
            if (s[0] / 10000 <= job && levelOf.applyAsInt(s[0]) < s[1] && !skip.test(s[0])) {
                return s[0];
            }
        }
        return 0;
    }

    private static boolean lists(Branch b, int skill) {
        for (int[][] t : new int[][][]{b.sp(), b.spAlt() == null ? new int[0][] : b.spAlt()}) {
            for (int[] row : t) {
                if (row[0] == skill) {
                    return true;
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

    private static int stat(Character c, int code) {
        return switch (code) {
            case STR -> c.getStr();
            case DEX -> c.getDex();
            case INT -> c.getInt();
            default -> c.getLuk();
        };
    }

    private static final int LIGATOR = 9300001, KPQ_MIN = 21, KPQ_MAX = 30;

    /** His ACC hits under half the swings (client formula, BotFight.hitChance) on a mob of the map he trains on, or on KPQ's Ligators in its level band: DEX before STR, like a player. */
    static boolean missesHunt(Character chr) {
        Item w = chr.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        int acc = BotFight.accuracy(chr, BotFight.masterySkill(chr, w == null ? 0 : w.getItemId())[1]);
        List<Monster> mobs = new ArrayList<>();
        if (chr.getMap() != null) {
            chr.getMap().getMonsters().forEach(o -> mobs.add((Monster) o));
        }
        if (chr.getLevel() >= KPQ_MIN && chr.getLevel() <= KPQ_MAX) {
            mobs.add(LifeFactory.getMonster(LIGATOR));
        }
        for (Monster m : mobs) {
            if (m != null && BotFight.hitChance(acc, BotFight.mob(m.getId())[0], m.getLevel() - chr.getLevel()) < 0.5) {
                return true;
            }
        }
        return false;
    }

    /** All unspent AP and SP; safe to call any time. A skill that does not level (4th job without its book, no points in its pool) is skipped, so it always ends. */
    public static void spend(Character chr) {
        Item w = chr.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        int type = w == null ? 0 : w.getItemId() / 10000;
        int job = chr.getJob().getId();
        Client c = chr.getClient();
        for (int[] s : new int[][]{{1002, 3}, {chr.getId() % 2 == 0 ? 1000 : 1001, 3}}) { // the 6 free beginner points: Nimble Feet, then Three Snails or Recovery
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
            return;
        }
        refund(chr, lineJob(chr) / 10);
        for (int ap = chr.getRemainingAp(); ap > 0; ap--) {
            int pick = b.main() == STR && missesHunt(chr) ? DEX : nextAp(b, stat(chr, b.main()), stat(chr, b.sec()));
            AssignAPProcessor.APAssignAction(c, pick);
            BotEvents.emit(chr, BotEvents.Kind.AP, pick, stat(chr, pick), 0, 0);
        }
        Set<Integer> stuck = new HashSet<>();
        for (int sp = chr.getRemainingSp(); sp > 0; ) {
            int skill = nextSkill(chr::getSkillLevel, job, table(b, type), stuck::contains);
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
