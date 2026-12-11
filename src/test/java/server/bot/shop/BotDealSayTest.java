package server.bot.shop;

import org.junit.jupiter.api.Test;
import server.bot.brain.BotVoice.Register;
import server.bot.shop.BotDealFsm.SayKey;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotDealSayTest {
    private static final Pattern EMOTE = Pattern.compile("(?i)(:[pd)]|\\^\\^|\\bxd\\b|\\blol\\b|\\bhaha\\b|\\bheh\\b)");

    private static Map<String, Object> vars() {
        Map<String, Object> v = new HashMap<>();
        v.put("n", 58_000L);
        v.put("put", 29_000_000L);
        v.put("need", 2_900_000L);
        v.put("unit", 50_000L);
        v.put("total", 10_000_000L);
        v.put("lo", 40_000L);
        v.put("hi", 60_000L);
        v.put("qty", 200);
        v.put("have", 40);
        v.put("item", "work gloves");
        v.put("stat", "10 att");
        v.put("want", "15 att");
        v.put("alt", "steelys");
        v.put("altn", 500_000L);
        v.put("fm", "fm3");
        v.put("ch", 1);
        v.put("map", "henesys");
        return v;
    }

    private static String pool(String key) {
        return key.replace("_EA", "").replace("_ALT", "");
    }

    @Test
    void aPlaceIsSaidAsAPlayerTypesItNeverAMapId() {
        org.junit.jupiter.api.Assertions.assertEquals("fm", BotDeal.where(910000000));
        org.junit.jupiter.api.Assertions.assertEquals("fm7", BotDeal.where(910000007));
        org.junit.jupiter.api.Assertions.assertEquals("orbis", BotDeal.where(200020000));
    }

    @Test
    void everyKeyHasSixLinesPerRegisterAndTrader() {
        Set<String> keys = new HashSet<>();
        for (SayKey k : SayKey.values()) {
            keys.add(k.name());
        }
        Set<String> seen = new HashSet<>();
        for (BotDealSay.Row r : BotDealSay.rows()) {
            assertTrue(keys.contains(pool(r.key())), "unknown key " + r.key());
            seen.add(pool(r.key()));
        }
        assertEquals(keys, seen, "every say-key has a pool");
        Set<String> groups = new HashSet<>();
        BotDealSay.rows().forEach(r -> groups.add(r.key() + "/" + r.reg()));
        for (String g : groups) {
            for (char t : "GFR".toCharArray()) {
                long n = BotDealSay.rows().stream().filter(r -> (r.key() + "/" + r.reg()).equals(g) && (r.traders().equals("*") || r.traders().indexOf(t) >= 0)).count();
                assertTrue(n >= 6, g + " trader " + t + " has " + n);
            }
        }
    }

    @Test
    void talkAndWindowLinesAreLowerCaseWithoutLongNumbersOrEmotes() {
        for (BotDealSay.Row r : BotDealSay.rows()) {
            String t = r.text();
            assertFalse(t.contains("!"), t);
            if (r.reg() == Register.AD) {
                continue;
            }
            assertEquals(t.toLowerCase(), t, "caps in " + t);
            assertFalse(t.matches("(?i).*\\d\\s*mesos.*") || t.matches("(?i).*\\{\\w+}\\s*mesos.*"), t);
            assertFalse(t.matches("^[sbt]>.*"), t);
            assertFalse(EMOTE.matcher(t).find() && t.matches(".*[\\d{].*"), "emote with a number: " + t);
        }
    }

    @Test
    void everyKeyAnswersInEveryRegisterItHas() {
        for (SayKey k : SayKey.values()) {
            for (Register reg : new Register[]{Register.TALK, Register.WINDOW}) {
                String s = BotDealSay.say(k, reg, 7, vars(), 3);
                assertNotNull(s, k + " " + reg);
                assertEquals(s.toLowerCase(), s);
                assertFalse(s.contains("{"), s);
                assertTrue(s.split(" ").length <= (reg == Register.WINDOW ? 7 : 9), s);
            }
        }
    }

    @Test
    void myNumberIsSaidEveryTimeWithTheNumber() {
        Map<String, Object> v = vars();
        Set<String> said = new HashSet<>();
        for (int i = 0; i < 6; i++) {
            v.put("said", i);
            v.put("saidLines", Set.copyOf(said));
            String s = BotDealSay.say(SayKey.MY_NUMBER, Register.WINDOW, 5, v, i);
            assertNotNull(s, "ask " + i);
            assertTrue(s.matches(".*\\d.*"), s);
            said.add(s);
        }
    }

    @Test
    void numbersAreShortAndRoundOnlyWhenExact() {
        assertEquals("2.9k", BotDealSay.money(2_900, 1, Register.TALK));
        assertEquals("2950", BotDealSay.money(2_950, 1, Register.TALK));
        assertEquals("60k", BotDealSay.money(60_000, 1, Register.TALK));
        assertEquals("58050", BotDealSay.money(58_050, 1, Register.TALK));
        assertEquals("4m", BotDealSay.money(4_000_000, 1, Register.TALK));
        assertEquals("1234567", BotDealSay.money(1_234_567, 1, Register.TALK));
        Set<String> forms = new HashSet<>();
        for (int bot = 0; bot < 20; bot++) {
            forms.add(BotDealSay.money(4_500_000, bot, Register.TALK));
        }
        assertEquals(Set.of("4.5m", "4m5"), forms);
    }

    @Test
    void stackableFirstLineSaysUnitAndTotal() {
        Map<String, Object> v = vars();
        v.put("said", 0);
        for (SayKey k : List.of(SayKey.QUOTE, SayKey.COUNTER, SayKey.FINAL)) {
            for (int seed = 0; seed < 20; seed++) {
                String s = BotDealSay.say(k, Register.TALK, 5, v, seed);
                assertTrue(s.contains("50k") && s.contains("10m"), s);
            }
        }
    }

    @Test
    void notHaveAddsTheNearestAlternativeWhenThereIsOne() {
        Map<String, Object> v = vars();
        assertTrue(BotDealSay.say(SayKey.NOT_HAVE, Register.TALK, 5, v, 1).contains("steelys"));
        v.remove("alt");
        assertFalse(BotDealSay.say(SayKey.NOT_HAVE, Register.TALK, 5, v, 1).contains("steelys"));
    }

    @Test
    void ladderAndNoRepeat() {
        Map<String, Object> v = vars();
        v.put("qty", 1);
        v.put("said", 0);
        String first = BotDealSay.say(SayKey.ACCEPT, Register.TALK, 5, v, 4);
        v.put("said", 1);
        String second = BotDealSay.say(SayKey.ACCEPT, Register.TALK, 5, v, 4);
        assertTrue(second.split(" ").length <= 3, second);
        v.put("said", 2);
        assertNull(BotDealSay.say(SayKey.ACCEPT, Register.TALK, 5, v, 4));
        v.put("said", 0);
        Set<String> said = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            v.put("saidLines", Set.copyOf(said));
            String s = BotDealSay.say(SayKey.HOLD, Register.TALK, 5, v, i);
            if (s == null) {
                break;
            }
            assertTrue(said.add(s), "repeated " + s);
        }
        assertEquals(8, said.size(), "pool used up, then null");
        assertNotNull(first);
    }

    @Test
    void validatorRejectsBadModelOutput() {
        BotDealSay.Allowed ok = new BotDealSay.Allowed(Set.of(60_000L, 58_000L), 58_000L, Set.of("work gloves"), Set.of("work gloves", "ilbi"), false);
        assertTrue(BotDealSay.valid("ill do 58k", ok));
        assertTrue(BotDealSay.valid("deal 58k", ok));
        assertTrue(BotDealSay.valid("58000 for the work gloves", ok));
        assertFalse(BotDealSay.valid("Accept 58000 mesos", ok));
        assertFalse(BotDealSay.valid("accept 58000", ok));
        assertFalse(BotDealSay.valid("deal: 60k", ok));
        assertFalse(BotDealSay.valid("counter: 58k", ok));
        assertFalse(BotDealSay.valid("offer: 58k", ok));
        assertFalse(BotDealSay.valid("ill do 58,000", ok));
        assertFalse(BotDealSay.valid("ill do 59k", ok), "wrong number");
        assertFalse(BotDealSay.valid("ill do 60k", ok), "key amount missing");
        assertFalse(BotDealSay.valid("ill do 58k for the ilbi", ok), "item outside the deal");
        assertFalse(BotDealSay.valid("ill do 58k!", ok));
        assertFalse(BotDealSay.valid("omw, 58k", ok));
        assertTrue(BotDealSay.valid("omw, 58k", new BotDealSay.Allowed(ok.amounts(), 58_000L, ok.items(), ok.otherItems(), true)));
        assertFalse(BotDealSay.valid("S> work gloves 58k", ok));
        assertFalse(BotDealSay.valid("ok so i think i can do 58k for you", ok), "more than 9 words");
        assertFalse(BotDealSay.valid("how can i help, 58k", ok), "assistant register");
        assertTrue(BotDealSay.valid("58k", new BotDealSay.Allowed(Set.of(58_000L), 0, Set.of(), Set.of(), false)));
    }
}
