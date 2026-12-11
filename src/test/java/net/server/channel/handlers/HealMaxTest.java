package net.server.channel.handlers;

import org.junit.jupiter.api.Test;
import server.bot.fight.BotFight;
import server.bot.fight.BotFightMagic;

import static org.junit.jupiter.api.Assertions.assertTrue;

class HealMaxTest {
    @Test
    void clientMaxRollOnUndeadStaysUnderServerMax() {
        int intl = 182, luk = 40, mad = 150, hp = 300;
        var c = new BotFightMagic.Caster(37, intl, luk, mad, 0, 100, 0, new int[]{100, 100, 100, 100, 100});
        var heal = new BotFightMagic.MagicSkill(2301002, 0, 0, hp, 0, 5, 0);
        var wraith = new BotFightMagic.MagicMob(37, 0, 0, new int[]{0, 0, 0, 0, 0, 3, 0, 0});
        int top = BotFight.ROLL - 1;
        int client = BotFightMagic.magicLine(c, heal, wraith, 1, 0, new int[]{0, top, top, 0, 0});
        long max = AbstractDealDamageHandler.healMax(intl, luk, mad, hp);
        long old = Math.round((intl * 4.8 + luk * 4) * mad / 1000) * hp / 100;
        assertTrue(client > old * 1.5, "old formula would alert: " + client + " vs " + old);
        assertTrue(client <= max, client + " > " + max);
    }
}
