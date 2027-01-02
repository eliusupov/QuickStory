package server.bot.shop;

import org.junit.jupiter.api.Test;
import server.bot.fight.BotHit;
import server.bot.shop.BotPotion.Cand;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BotPotionTest {
    private static final BotHit.Body NONE = new BotHit.Body(0, 0, 0, 0, 0, 0);

    private static final int WARRIOR = 110;
    private static final int MAGE = 210;

    @Test
    void hpLineIsClassFloorAgainstWeakMobs() {
        assertEquals(400, BotPotion.hpLine(WARRIOR, 1000, 20));
        assertEquals(550, BotPotion.hpLine(MAGE, 1000, 20));
    }

    @Test
    void cygnusAndAranWarriorsShareTheWarriorFloor() {
        assertEquals(400, BotPotion.hpLine(1110, 1000, 20), "Dawn Warrior");
        assertEquals(400, BotPotion.hpLine(2112, 1000, 20), "Aran");
        assertEquals(550, BotPotion.hpLine(1210, 1000, 20), "Blaze Wizard");
        assertEquals(550, BotPotion.hpLine(2217, 1000, 20), "Evan");
    }

    @Test
    void hpLineIsTwoHardestHitsAndNeverAboveMax() {
        assertEquals(600, BotPotion.hpLine(WARRIOR, 1000, 300));
        assertEquals(1000, BotPotion.hpLine(MAGE, 1000, 900));
    }

    @Test
    void mpLineIsTheNextCastCost() {
        assertEquals(3, BotPotion.mpLine(3, 500));
        assertEquals(0, BotPotion.mpLine(0, 500));
        assertEquals(40, BotPotion.mpLine(60, 40));
    }

    @Test
    void defenseReducesTheHit() {
        assertEquals(85, BotPotion.reduced(100, 0, 0, 1, NONE, false));
        assertEquals(75, BotPotion.reduced(100, 20, 0, 1, NONE, false));
        assertEquals(80, BotPotion.reduced(100, 0, 0, 1, NONE, true));
        assertEquals(0, BotPotion.reduced(0, 20, 0, 1, NONE, false));
    }

    @Test
    void picksBiggestPotionThatFitsElseSmallest() {
        Cand small = new Cand((short) 1, 50, 0);
        Cand mid = new Cand((short) 2, 300, 0);
        Cand big = new Cand((short) 3, 1000, 0);
        List<Cand> have = List.of(big, small, mid);
        assertEquals(mid, BotPotion.pick(have, true, false, 400, 0));
        assertEquals(small, BotPotion.pick(have, true, false, 30, 0));
        assertEquals(big, BotPotion.pick(have, true, false, 5000, 0));
        assertNull(BotPotion.pick(List.of(new Cand((short) 4, 0, 100)), true, false, 500, 500));
    }

    @Test
    void inDangerTheStrongestPotionAnElixirToo() {
        Cand apple = new Cand((short) 1, 30, 0);
        Cand elixir = new Cand((short) 2, 1400, 900);
        Cand power = new Cand((short) 3, 2800, 1800);
        assertEquals(power, BotPotion.strongest(List.of(apple, elixir, power), 2200));
        assertEquals(elixir, BotPotion.strongest(List.of(apple, power, elixir), 1300));
        assertNull(BotPotion.strongest(List.of(), 900));
    }

    @Test
    void elixirOnlyWhenBothAreNeeded() {
        Cand hp = new Cand((short) 1, 300, 0);
        Cand elixir = new Cand((short) 2, 500, 500);
        assertEquals(hp, BotPotion.pick(List.of(elixir, hp), true, false, 900, 900));
        assertEquals(elixir, BotPotion.pick(List.of(elixir, hp), true, true, 900, 900));
        assertEquals(hp, BotPotion.pick(List.of(elixir, hp), true, true, 900, 100));
    }
}
