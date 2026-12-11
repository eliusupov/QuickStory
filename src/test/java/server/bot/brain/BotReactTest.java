package server.bot.brain;

import client.Character;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.brain.BotReact.Kind;
import server.bot.brain.BotRelation.Event;
import server.bot.life.BotLife;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotReactTest {
    private static final Random ALWAYS = new Random() {
        public int nextInt(int n) {
            return 0;
        }
    };

    @BeforeEach
    void clear() {
        BotReact.clear();
        BotRelation.writer = r -> { };
        BotRelation.clear();
    }

    @Test
    void aCrowdOfTwentySaysGzAtMostTwiceAndNotAgainSoon() {
        int said = 0;
        for (int bot = 1000; bot < 1020; bot++) {
            said += BotReact.allow(bot, 5, Kind.GZ, 0, 100, ALWAYS) ? 1 : 0;
        }
        assertEquals(BotReact.WINDOW_MAX, said, "every bot wanted to, two voices were let through");
        for (int bot = 1000; bot < 1020; bot++) {
            assertFalse(BotReact.allow(bot, 5, Kind.GZ, 30_000, 100, ALWAYS), "the next level-up half a minute later");
        }
    }

    @Test
    void theSameBotSaysItOnceUntilTheCooldownEnds() {
        assertTrue(BotReact.allow(1000, 5, Kind.THANKS, 0, 100, ALWAYS));
        assertFalse(BotReact.allow(1000, 5, Kind.THANKS, 10_000, 100, ALWAYS));
        assertFalse(BotReact.allow(1000, 5, Kind.THANKS, Kind.THANKS.cooldownMs - 1, 100, ALWAYS));
        assertTrue(BotReact.allow(1000, 5, Kind.THANKS, Kind.THANKS.cooldownMs + 1, 100, ALWAYS));
        assertTrue(BotReact.allow(1000, 6, Kind.THANKS, 10_000, 100, ALWAYS), "another player has his own cooldown");
    }

    @Test
    void lowRatesStayLowAcrossManyBots() {
        Random r = new Random(3);
        int gz = 0;
        for (int bot = 2000; bot < 2400; bot++) {
            gz += BotReact.allow(bot, 9, Kind.GZ, bot * 1_000_000L, BotReact.GZ_PCT, r) ? 1 : 0;
        }
        assertTrue(gz > 20 && gz < 80, "about 12% of 400 when the cap is out of the way: " + gz);
    }

    @Test
    void aScammerGetsNoThanksAndAFriendMore() {
        BotRelation.Row stranger = BotRelation.Row.NONE;
        Character him = Mockito.mock(Character.class);
        Mockito.when(him.getId()).thenReturn(40);
        Mockito.when(him.getName()).thenReturn("Him");
        for (int i = 0; i < 3; i++) {
            BotRelation.note(1, him, Event.FAIR_DEAL);
        }
        BotRelation.Row friend = BotRelation.get(1, 40);
        BotRelation.note(2, him, Event.SCAM);
        BotRelation.note(2, him, Event.SCAM);
        BotRelation.Row scammer = BotRelation.get(2, 40);
        java.util.function.ToDoubleFunction<server.bot.life.BotPersona.Persona> flat = p -> 1;
        assertEquals(40, BotReact.pct(40, 1, flat, stranger));
        assertEquals(60, BotReact.pct(40, 1, flat, friend));
        assertEquals(0, BotReact.pct(40, 2, flat, scammer));
    }

    @Test
    void personaDecidesWhoComplainsAboutAKillSteal() {
        java.util.Map<server.bot.life.BotPersona.Archetype, Integer> by = new java.util.EnumMap<>(server.bot.life.BotPersona.Archetype.class);
        java.util.function.ToDoubleFunction<server.bot.life.BotPersona.Persona> grumpy = p -> p.risk() / 100.0;
        for (int id = 1; id < 600; id++) {
            by.put(server.bot.life.BotPersona.of(id).type(), BotReact.pct(BotReact.KS_PCT, id, grumpy, BotRelation.Row.NONE));
        }
        assertTrue(by.get(server.bot.life.BotPersona.Archetype.GRINDER) > by.get(server.bot.life.BotPersona.Archetype.SHY), "a grinder complains, a shy one lets it go: " + by);
        assertTrue(by.get(server.bot.life.BotPersona.Archetype.SHY) > 0, "and silence is not the only outcome for anyone");
    }

    @Test
    void aKnownPlayerIsGreetedByNameAndAScammerIsNot() {
        Character him = Mockito.mock(Character.class);
        Mockito.when(him.getId()).thenReturn(41);
        Mockito.when(him.getName()).thenReturn("Dee");
        assertNull(BotReact.greeting(BotRelation.Row.NONE, new Random(1)));
        BotRelation.note(1, him, Event.FAIR_DEAL);
        boolean named = false;
        for (int seed = 0; seed < 20; seed++) {
            String g = BotReact.greeting(BotRelation.get(1, 41), new Random(seed * 100_003L));
            assertNotNull(g);
            named |= g.contains("Dee");
        }
        assertTrue(named);
        BotRelation.note(1, him, Event.SCAM);
        BotRelation.note(1, him, Event.SCAM);
        assertNull(BotReact.greeting(BotRelation.get(1, 41), new Random(1)));
    }
}
