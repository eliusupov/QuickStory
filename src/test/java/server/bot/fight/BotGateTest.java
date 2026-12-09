package server.bot.fight;

import client.Disease;
import org.junit.jupiter.api.Test;
import server.bot.fight.BotGate.Action;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotGateTest {
    @Test
    void stunBlocksEverything() {
        for (Action a : Action.values()) {
            assertFalse(BotGate.can(a, Set.of(Disease.STUN)::contains));
            assertTrue(BotGate.can(a, d -> false));
        }
    }

    @Test
    void sealOnlySkillsWeakenOnlyJump() {
        assertFalse(BotGate.can(Action.SKILL, Set.of(Disease.SEAL)::contains));
        assertTrue(BotGate.can(Action.ATTACK, Set.of(Disease.SEAL)::contains));
        assertFalse(BotGate.can(Action.JUMP, Set.of(Disease.WEAKEN)::contains));
        assertTrue(BotGate.can(Action.MOVE, Set.of(Disease.WEAKEN)::contains));
    }

    @Test
    void confuseSwapsDirections() {
        assertEquals(2, BotGate.keys(1, 1, 2, true));
        assertEquals(1, BotGate.keys(2, 1, 2, true));
        assertEquals(6, BotGate.keys(5, 1, 2, true));
        assertEquals(1, BotGate.keys(1, 1, 2, false));
    }
}
