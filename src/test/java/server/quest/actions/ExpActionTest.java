package server.quest.actions;

import client.Character;
import client.Job;
import config.YamlConfig;
import constants.game.GameConstants;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Quest exp takes the quest rate at every job and level. */
class ExpActionTest {

    private static final int RAW = 101;
    private static final float EXP_RATE = 2.5f;
    private static final int QUEST_EXP_RATE = 7;

    private Character playerOf(Job job) {
        Character chr = mock(Character.class);
        when(chr.getJob()).thenReturn(job);
        when(chr.getExpRate()).thenReturn(EXP_RATE);
        when(chr.getQuestExpRate()).thenReturn(QUEST_EXP_RATE);
        return chr;
    }

    private void withQuestRate(boolean on, Runnable body) {
        boolean original = YamlConfig.config.server.USE_QUEST_RATE;
        try {
            YamlConfig.config.server.USE_QUEST_RATE = on;
            body.run();
        } finally {
            YamlConfig.config.server.USE_QUEST_RATE = original;
        }
    }

    @Test
    void theRateGoesByLevelNotByJob() {
        withQuestRate(true, () -> {
            Character chr = playerOf(Job.BEGINNER);
            ExpAction.runAction(chr, RAW);
            verify(chr).gainExp(RAW * QUEST_EXP_RATE, true, true);
        });
    }

    @Test
    void theRateIsOneUpToLevelTenTwoUpToTwentyAndThreeAbove() {
        for (int level : new int[]{1, 10}) {
            assertEquals(1, GameConstants.getQuestExpRateForLevel(level));
        }
        for (int level : new int[]{11, 20}) {
            assertEquals(2, GameConstants.getQuestExpRateForLevel(level));
        }
        for (int level : new int[]{21, 40, 70, 200}) {
            assertEquals(3, GameConstants.getQuestExpRateForLevel(level));
            assertEquals(3, GameConstants.getPartyQuestExpRateForLevel(level));
        }
        for (int level : new int[]{1, 10, 11, 20}) {
            assertEquals(1, GameConstants.getPartyQuestExpRateForLevel(level), "a party quest pays 1x up to level 20");
        }
    }

    /** The plain exp rate when USE_QUEST_RATE is off. */
    @Test
    void anAdvancedCharacterStillGetsTheExpRateWhenQuestRateIsOff() {
        withQuestRate(false, () -> {
            Character chr = playerOf(Job.EVAN1); // 2200
            ExpAction.runAction(chr, RAW);
            verify(chr).gainExp(Math.round(RAW * EXP_RATE), true, true);
        });
    }

    /** ...and the quest exp rate when it is on. */
    @Test
    void anAdvancedCharacterStillGetsTheQuestExpRateWhenQuestRateIsOn() {
        withQuestRate(true, () -> {
            Character chr = playerOf(Job.EVAN1); // 2200
            ExpAction.runAction(chr, RAW);
            verify(chr).gainExp(RAW * QUEST_EXP_RATE, true, true);
        });
    }
}
