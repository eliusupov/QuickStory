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
    void tenThousandNamesAreValidClassFreeAndVaried() {
        Random r = new Random(84);
        Set<String> roots = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            String n = BotNames.idea(r);
            assertTrue(BotNames.ok(n), n);
            assertFalse(BotNames.jobWord(n), n);
            roots.add(n.toLowerCase().replaceAll("[0-9]", ""));
        }
        assertTrue(roots.size() > 8_000, "roots " + roots.size());
    }
}
