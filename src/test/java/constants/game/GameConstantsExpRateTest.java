package constants.game;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameConstantsExpRateTest {

    @ParameterizedTest
    @CsvSource({
            "1, 1.2", "14, 1.2", "15, 1.5", "16, 1.8", "19, 2.7", "20, 3.0", "21, 3.24", "24, 3.96", "25, 4.2", "40, 4.8", "50, 6.0", "70, 7.2", "100, 8.4", "120, 9.6", "150, 12.0", "200, 12.0"
    })
    void expRateCurveMatchesTheApprovedMilestones(int level, float expectedRate) {
        assertEquals(expectedRate, GameConstants.getExpRateForLevel(level), 0.0001f);
    }

    @ParameterizedTest
    @CsvSource({"1, 1.0", "39, 1.0", "40, 2.0", "69, 2.0", "70, 3.0", "99, 3.0", "100, 4.0", "200, 4.0"})
    void questExpRateRunsOneToFourByLevel(int level, float expectedRate) {
        assertEquals(expectedRate, GameConstants.getQuestExpRateForLevel(level), 0.0001f);
    }

    @Test
    void effectiveExpRequirementNeverDropsBetweenLevels() {
        double previous = 0;
        for (int level = 1; level < 200; level++) {
            double effective = ExpTable.getExpNeededForLevel(level) / GameConstants.getExpRateForLevel(level);
            // the client's own table dips at 10 (1242 -> 1144)
            assertTrue(level == 10 || effective >= previous, "effective EXP dropped at level " + level);
            previous = effective;
        }
    }
}
