package server.bot.life;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotNamesTest {
    @Test
    void jobWordsAreCaughtInAnyCaseOrLeet() {
        for (String n : new String[]{"ProudMage", "M4geXx", "Th1efy", "xXAssassinXx", "DarkDK", "N1ghtL0rd", "sn1per", "Pirate99", "hErO"}) {
            assertTrue(BotNames.jobWord(n), n);
        }
        for (String n : new String[]{"RawrSauce", "oOFrostOo", "Zenkai", "Kirby123", "mochibun", "Elysian"}) {
            assertFalse(BotNames.jobWord(n), n);
        }
    }

    @Test
    void tenThousandNamesAreValidClassFreeUniqueAndPlain() {
        Random r = new Random(84);
        Set<String> taken = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            String n = BotNames.idea(r, taken::contains);
            assertTrue(BotNames.ok(n), n);
            assertFalse(BotNames.jobWord(n), n);
            assertTrue(taken.add(n), "unique " + n);
            assertTrue(n.matches("[A-Za-z]+") && !BotNames.styled(n), "owner: no numbers for letters, no xX: " + n);
        }
        for (String n : new String[]{"xXVegetaXx", "iiPikachu", "Frieza45", "oOHaruOo", "xRyukx", "DaRkAnGeL", "Sh1k4m4ru"}) {
            assertTrue(BotNames.styled(n), n);
        }
        for (String n : new String[]{"Naruto", "Doritos", "IAteUrMom", "StormGoblin", "NoGfLOL", "Xenon"}) {
            assertFalse(BotNames.styled(n), n);
        }
    }
    /** Owner: believable player names. New names always hold a real word; made-up syllable names are caught for a rename. */
    @Test
    void noMadeUpNames() {
        Random r = new Random(5);
        int funny = 0;
        for (int i = 0; i < 10_000; i++) {
            String n = BotNames.idea(r);
            assertFalse(BotNames.madeUp(n), n);
        }
        for (String n : new String[]{"myulaeryo", "Chogokyo", "Gafaejozz", "Miachis", "kyorala", "Juhal", "kobomok", "Myuvaezi", "Shinavo", "karye"}) {
            assertTrue(BotNames.madeUp(n), n);
        }
        for (String n : new String[]{"StormGoblin", "iiHawk", "xImSpiderx", "NightPhoenix", "Pickle55", "XxGhostxX", "Mochibunchan", "Wh0C4res", "IAteUrMom"}) {
            assertFalse(BotNames.madeUp(n), n);
        }
    }
}
