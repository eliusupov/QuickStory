package server.bot.shop;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.Slots;
import tools.DatabaseConnection;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules reader against bot/deal-intents.tsv: line, intent, amount, flags (locked final each net split all qty=N delta=N side=X spec=S item=I). */
class BotDealIntentTest {
    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
    }

    static BotDealIntent.Reading read(String line) {
        return BotDealIntent.read(line, BotDealIntent.Ctx.NONE);
    }

    static List<String> corpus() throws IOException {
        List<String> out = new ArrayList<>();
        try (InputStream in = BotDealIntentTest.class.getResourceAsStream("/bot/deal-intents.tsv")) {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String l; (l = r.readLine()) != null; ) {
                if (!l.isBlank() && !l.startsWith("#")) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    /** Flags that disagree with the reading, empty when all hold. */
    static String flagMiss(String flags, Slots s) {
        for (String f : flags.trim().split("\\s+")) {
            if (f.isEmpty() || f.equals("locked")) {
                continue;
            }
            String[] kv = f.split("=", 2);
            String have = switch (kv[0]) {
                case "final" -> String.valueOf(s.fin());
                case "each" -> String.valueOf(s.each());
                case "net" -> String.valueOf(s.net());
                case "split" -> String.valueOf(s.split());
                case "all" -> String.valueOf(s.all());
                case "qty" -> String.valueOf(s.qty());
                case "delta" -> String.valueOf(s.delta());
                case "side" -> String.valueOf(s.side());
                case "spec" -> String.valueOf(s.spec() == null ? null : s.spec().replace(' ', '_'));
                case "item" -> String.valueOf(s.item() == null ? null : s.item().replace(' ', '_'));
                default -> "unknown flag " + kv[0];
            };
            String want = kv.length > 1 ? kv[1] : "true";
            if (!have.equals(want)) {
                return kv[0] + " want " + want + " got " + have;
            }
        }
        return "";
    }

    @Test
    void corpusMeetsTheGates() throws IOException {
        int n = 0, ok = 0, locked = 0, lockedOk = 0, amounts = 0, amountOk = 0, flags = 0, flagOk = 0;
        List<String> misses = new ArrayList<>();
        for (String line : corpus()) {
            String[] f = (line + "\t\t\t").split("\t", -1);
            BotDealIntent.Reading r = read(f[0]);
            Intent want = Intent.valueOf(f[1].trim());
            boolean lock = f[3].contains("locked");
            n++;
            ok += r.intent() == want ? 1 : 0;
            locked += lock ? 1 : 0;
            lockedOk += lock && r.intent() == want ? 1 : 0;
            if (r.intent() != want) {
                misses.add("INTENT " + f[0] + " -> " + r.intent() + " want " + want + (lock ? " (locked)" : ""));
                continue;
            }
            long amount = f[2].isBlank() ? 0 : Long.parseLong(f[2].trim());
            amounts++;
            if (r.slots().amount() == amount) {
                amountOk++;
            } else {
                misses.add("AMOUNT " + f[0] + " -> " + r.slots().amount() + " want " + amount);
            }
            String miss = flagMiss(f[3], r.slots());
            if (!f[3].replace("locked", "").isBlank()) {
                flags++;
                if (miss.isEmpty()) {
                    flagOk++;
                } else {
                    misses.add("FLAG " + f[0] + " -> " + miss);
                }
            }
        }
        System.out.println("deal-intents: " + ok + "/" + n + " intents, locked " + lockedOk + "/" + locked + ", amounts " + amountOk + "/" + amounts + ", flags " + flagOk + "/" + flags);
        misses.forEach(System.out::println);
        assertTrue(n >= 250, "corpus size " + n);
        assertTrue(ok >= n * 0.9, "intent rate " + ok + "/" + n + " " + misses);
        assertEquals(locked, lockedOk, "locked readings " + misses);
        assertEquals(amounts, amountOk, "amounts " + misses);
        assertEquals(flags, flagOk, "flags " + misses);
    }

    @Test
    void aWantWithNoPercentMeansAnyVariantAndANamedOneIsKept() {
        assertEquals(Slots.ANY, read("B> scroll for gloves for att").slots().spec());
        assertEquals(Slots.ANY, read("wtb gfa").slots().spec());
        assertEquals("60%", read("wtb gfa 60%").slots().spec());
        assertEquals("10%", read("got the 10% one").slots().spec());
        assertEquals("60%", read("B> scroll for gloves for att 60 percent").slots().spec());
        assertNull(read("ok").slots().spec());
    }

    @Test
    void theModelOnlyRereadsUnclearAndLongChitchat() {
        assertTrue(read("???").needsModel());
        assertTrue(read("i was thinking about how the weather is today").needsModel());
        assertFalse(read("lol").needsModel());
        assertFalse(read("hi there").needsModel());
        assertFalse(read("ok").needsModel());
        assertFalse(read("60k").needsModel());
    }

    @Test
    void hisItemPlusMesosIsASwapNotARaise() {
        assertEquals(Intent.SWAP, read("I have a 5att work glove, trade + 200k?").intent());
        assertEquals(200_000, read("I have a 5att work glove, trade + 200k?").slots().amount());
        assertEquals(Intent.SWAP, read("no no, 200k + my work glove for your glove").intent());
    }

    @Test
    void itAndThatResolveFromTheSession() {
        BotDealIntent.Ctx w = new BotDealIntent.Ctx(null, null, null, 1302000, 2070006);
        assertEquals("1302000", BotDealIntent.read("show it", w).slots().item());
        assertEquals("1302000", BotDealIntent.read("how much for that", w).slots().item());
        assertEquals("2070006", BotDealIntent.read("how much is the one in ur ad", w).slots().item());
        BotDealIntent.Ctx adOnly = new BotDealIntent.Ctx(null, null, null, 0, 2070006);
        assertEquals("2070006", BotDealIntent.read("show", adOnly).slots().item());
        assertNull(BotDealIntent.read("show me\\", BotDealIntent.Ctx.NONE).slots().item());
    }

    @Test
    void theBotsNameIsCutOut() {
        BotDealIntent.Ctx named = new BotDealIntent.Ctx(null, null, null, 0, 0, "Pianiajia");
        assertEquals(Intent.INVITE_ME, BotDealIntent.read("Pianiajia lets trade", named).intent());
        assertEquals("blue snail shell", BotDealIntent.read("Pianiajia can you give me a blue snail shell", named).slots().item());
        assertEquals(Intent.INVITE_ME, read("SimBot lets trade").intent());
    }

    @Test
    void everyIntentOfTheListIsReadBySomeRule() throws IOException {
        Set<Intent> seen = new java.util.HashSet<>();
        for (String line : corpus()) {
            seen.add(Intent.valueOf(line.split("\t")[1].trim()));
        }
        assertEquals(Set.of(Intent.values()), seen, "the corpus covers the closed list");
    }
}
