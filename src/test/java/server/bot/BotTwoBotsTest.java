package server.bot;

import client.Character;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.life.Monster;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Two bots on one map: each ticks, targets and fights on its own; a mob one of them drives is advanced by that bot's tick only. */
class BotTwoBotsTest {
    private static final int MAP = 100020000;
    private static final int PIG = 1210100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void eachBotFightsItsOwnMob() throws Exception {
        try (BotSim s = new BotSim(MAP, new Point(-60, 215), new Point(150, 215))) {
            s.kit(4000, 1500, 100, 100);
            Bot second = s.addBot(54, "SimBot2", new Point(330, 215));
            s.mob(PIG, 0, 215);
            s.mob(PIG, 400, 215);
            assertTrue(s.run(15_000, () -> !s.attacks().isEmpty() && !s.attacksOf(second.bot()).isEmpty()),
                    "both bots attack: first " + s.attacks().size() + ", second " + s.attacksOf(second.bot()).size());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void aDrivenMobMovesOnlyWithItsLeadersTick() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            Character owner = s.player(2, new Point(150, 215));
            Monster m = s.mob(PIG, 40, 215);
            m.aggroSwitchController(owner, false);
            m.aggroMonsterDamage(s.bot, 10);
            BotMobs.tick(s.bot, BotClock.now());
            Character other = Mockito.mock(Character.class);
            long clock = BotMobs.drive(m).clock;
            BotClock.advance(300);
            BotMobs.tick(other, BotClock.now());
            assertEquals(clock, BotMobs.drive(m).clock, "another bot's tick leaves it alone");
            BotMobs.tick(s.bot, BotClock.now());
            assertNotEquals(clock, BotMobs.drive(m).clock, "its leader's tick advances it");
        }
    }
}
