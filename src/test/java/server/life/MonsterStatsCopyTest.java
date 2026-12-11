package server.life;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/** MonsterStats.copy() copies every instance field of a real mob's stats, as the per-field reflection lookup did. */
class MonsterStatsCopyTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void copyHoldsEveryField() throws Exception {
        try (BotSim sim = new BotSim(100020000, new java.awt.Point(0, 215), new java.awt.Point(0, 215))) {
            check();
        }
    }

    private static void check() throws Exception {
        for (int id : new int[]{100100, 1210100, 2230103, 8800002, 9300018}) {
            MonsterStats a = LifeFactory.getMonster(id).getStats();
            MonsterStats b = a.copy();
            assertNotSame(a, b);
            for (Field f : MonsterStats.class.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                f.setAccessible(true);
                assertEquals(f.get(a), f.get(b), "mob " + id + " field " + f.getName());
            }
        }
    }
}
