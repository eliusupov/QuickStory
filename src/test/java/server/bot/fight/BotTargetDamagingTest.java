package server.bot.fight;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.life.Monster;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotTargetDamagingTest {
    private static Monster mob(int oid, int hp) {
        Monster m = Mockito.mock(Monster.class);
        Mockito.when(m.getObjectId()).thenReturn(oid);
        Mockito.when(m.getHp()).thenReturn(hp);
        return m;
    }

    @Test
    void swingsAtAMobThatLosesNoHpStopCountingAsProgress() {
        BotTarget t = new BotTarget(null);
        Monster m = mob(7, 100);
        assertTrue(t.damaging(m, 0));
        assertTrue(t.damaging(m, 4_000));
        assertFalse(t.damaging(m, 5_001), "5 s of swings and not a scratch");
    }

    @Test
    void aHitRestartsTheWindow() {
        BotTarget t = new BotTarget(null);
        assertTrue(t.damaging(mob(7, 100), 0));
        assertTrue(t.damaging(mob(7, 90), 4_000));
        assertTrue(t.damaging(mob(7, 90), 8_000));
        assertFalse(t.damaging(mob(7, 90), 9_001));
        assertTrue(t.damaging(mob(8, 100), 9_002), "another mob starts afresh");
    }
}
