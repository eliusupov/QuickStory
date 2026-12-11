package server.bot.life;

import org.junit.jupiter.api.Test;
import server.bot.life.BotPersona.Archetype;
import server.bot.life.BotPersona.Persona;
import server.bot.shop.BotMerchant;
import server.bot.shop.BotTrade;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotPersonaTest {
    private static final int N = 20_000;

    @Test
    void newCharactersFollowThePlayerGender() {
        Random r = new Random(7);
        int women = 0, womenOnFemale = 0, men = 0, menOnFemale = 0;
        for (int i = 0; i < N; i++) {
            boolean woman = BotPersona.playerFemale(r);
            int gender = BotPersona.characterGender(woman, r);
            if (woman) {
                women++;
                womenOnFemale += gender;
            } else {
                men++;
                menOnFemale += gender;
            }
        }
        assertEquals(women, womenOnFemale, "every female player plays a female character");
        assertEquals(0.15, women / (double) N, 0.01);
        assertTrue(menOnFemale / (double) men >= 0.15 && menOnFemale / (double) men <= 0.20, "some male players play female characters: " + menOnFemale / (double) men);
    }

    @Test
    void existingCharactersGetAFixedPlayerFromIdAndCharacterGender() {
        int femaleChars = 0, women = 0;
        for (int id = 1; id <= N; id++) {
            boolean femaleChar = new Random(id).nextInt(100) < 30;
            Persona p = BotPersona.derive(id, femaleChar ? 1 : 0, null);
            assertEquals(p, BotPersona.derive(id, femaleChar ? 1 : 0, null), "same bot, same person");
            assertFalse(p.playerFemale() && !femaleChar, "a woman never plays a male character");
            femaleChars += femaleChar ? 1 : 0;
            women += p.playerFemale() ? 1 : 0;
        }
        double maleOnFemale = (femaleChars - women) / (double) (N - women);
        assertEquals(0.15, women / (double) N, 0.015);
        assertTrue(maleOnFemale >= 0.15 && maleOnFemale <= 0.20, "male players on female characters: " + maleOnFemale);
    }

    @Test
    void thePlayerKeptWithTheCharacterWinsAndNeverContradictsHim() {
        BotLife.Pace pace = new BotLife.Pace();
        pace.persona = "F";
        assertTrue(BotPersona.derive(5, 1, true).playerFemale());
        assertFalse(BotPersona.derive(5, 0, true).playerFemale(), "a male character is a man's");
        assertEquals(pace.persona, BotLife.Pace.load(pace.text()).persona);
        pace.persona = BotPersona.derive(5, 1, true).code();
        assertEquals(pace.persona, BotLife.Pace.load(pace.text()).persona, "kept in the life file");
        assertEquals(null, BotLife.Pace.load("online=1.0 owner=2.0").persona);
    }

    @Test
    void archetypesAreAllUsedAndTrueToTheBot() {
        Map<Archetype, Integer> n = new EnumMap<>(Archetype.class);
        int merchants = 0;
        for (int id = 1; id <= N; id++) {
            Archetype a = BotPersona.archetype(id, false);
            n.merge(a, 1, Integer::sum);
            assertEquals(BotMerchant.is(id), a == Archetype.MERCHANT, "the merchant flag is the merchant type");
            merchants += BotMerchant.is(id) ? 1 : 0;
            if (a == Archetype.FASHION) {
                assertEquals(2, BotStyle.zeal(id), "a fashion lover is all-out about his look");
            }
            if (a == Archetype.VET) {
                assertNotEquals(BotTrade.Trader.GREEDY, BotTrade.trader(id), "a helpful vet is not a greedy trader");
            }
        }
        for (Archetype a : Archetype.values()) {
            assertTrue(n.getOrDefault(a, 0) > N / 40, a + " too rare: " + n);
            assertTrue(n.get(a) < N * 0.35, a + " too common: " + n);
        }
        assertTrue(merchants > 0);
    }

    @Test
    void grindersAreAggressiveAndTheCasualAreLazy() {
        int grinderAggr = 0, grinders = 0, chillLazy = 0, chill = 0;
        for (int id = 1; id <= N; id++) {
            Archetype a = BotPersona.archetype(id, false);
            if (a == Archetype.GRINDER) {
                grinders++;
                grinderAggr += BotLife.type(id) == BotLife.Type.AGGRESSIVE ? 1 : 0;
            } else if (a == Archetype.CHILL) {
                chill++;
                chillLazy += BotLife.type(id) == BotLife.Type.LAZY ? 1 : 0;
            }
        }
        assertTrue(grinderAggr > grinders * 0.5, "grinders play hard");
        assertTrue(chillLazy > chill * 0.3 && chillLazy < chill * 0.8, "casuals lean lazy");
    }

    @Test
    void genderLeansTheOddsOnlyALittle() {
        for (Archetype a : Archetype.values()) {
            int m = 0, f = 0;
            for (int id = 1; id <= N; id++) {
                m += BotPersona.archetype(id, false) == a ? 1 : 0;
                f += BotPersona.archetype(id, true) == a ? 1 : 0;
            }
            assertTrue(Math.abs(m - f) < N * 0.03, a + " men " + m + " women " + f);
        }
    }

    @Test
    void everyBotIsHisOwnPerson() {
        Set<String> seen = new HashSet<>();
        for (int id = 1; id <= 2000; id++) {
            Persona p = BotPersona.derive(id, 0, null);
            assertTrue(p.talk() >= 0 && p.talk() <= 100 && p.social() <= 100 && p.generous() <= 100 && p.risk() <= 100 && p.shop() >= 30);
            seen.add(p.talk() + "/" + p.social() + "/" + p.generous() + "/" + p.risk() + "/" + p.shop());
        }
        assertTrue(seen.size() > 1500, "seeded variation: " + seen.size());
        assertTrue(BotPersona.derive(1, 0, null).talk() >= 0);
    }

    @Test
    void theTypeDrivesTheTraits() {
        double vetGenerous = 0, grinderGenerous = 0, socialTalk = 0, shyTalk = 0;
        int v = 0, g = 0, so = 0, sh = 0;
        for (int id = 1; id <= N; id++) {
            Persona p = BotPersona.derive(id, 0, null);
            switch (p.type()) {
                case VET -> { vetGenerous += p.generous(); v++; }
                case GRINDER -> { grinderGenerous += p.generous(); g++; }
                case SOCIAL -> { socialTalk += p.talk(); so++; }
                case SHY -> { shyTalk += p.talk(); sh++; }
                default -> { }
            }
        }
        assertTrue(vetGenerous / v > grinderGenerous / g + 30);
        assertTrue(socialTalk / so > shyTalk / sh + 40);
    }
}
