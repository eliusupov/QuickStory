package server.bot.fight;

import client.Character;
import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotSim;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotMagicEvanTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void criticalMagicIsTheCritWordOfItsSkillData() {
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getJob()).thenReturn(Job.EVAN7);
        Mockito.when(c.getBuffedValue(client.BuffStat.SHARP_EYES)).thenReturn(null);
        Mockito.when(c.getSkillLevel(22140000)).thenReturn(1);
        assertEquals(16 << 8 | 108, BotMagic.caster(c, 0).sharpEyes(), "Skill.wz 2214 level 1: prop 16, damage 108");
        Mockito.when(c.getSkillLevel(22140000)).thenReturn(0);
        assertEquals(0, BotMagic.caster(c, 0).sharpEyes());
    }
}
