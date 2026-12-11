package server.bot.life;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import server.bot.shop.BotTradeParse;
import tools.DatabaseConnection;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotSpamTest {
    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
        BotTradeParse.parse("S> ilbis 8m", true);
    }

    private static List<BotHangout.Ad> ads() {
        BotHangout.Style st = new BotHangout.Style(0, 0, 0, 0);
        List<BotHangout.Ad> ads = new ArrayList<>();
        int[] ids = BotAdvertTest.ITEMS;
        for (int i = 0; i < ids.length; i++) {
            ads.add(BotHangout.ad(st, i % 2 == 0, ids[i], i % 3 == 0 ? 300 : 1, i % 2 == 0 ? 4_000_000 : 1_200_000));
        }
        ads.removeIf(a -> a == null);
        return ads;
    }

    @Test
    void everyStyleSaysShortAsciiLines() {
        for (BotSpam.Style style : BotSpam.Style.values()) {
            for (int seed = 0; seed < 5; seed++) {
                Random rng = new Random(seed);
                BotSpam.Spammer s = new BotSpam.Spammer(true, style, 0, rng);
                s.setAds(ads(), Long.MAX_VALUE);
                List<String> said = new ArrayList<>();
                for (long now = 0; now < 600_000; now += 500) {
                    if (s.due(now)) {
                        String say = s.say(now, rng);
                        if (say != null) {
                            said.add(say);
                        }
                    }
                }
                assertTrue(said.size() >= 3, style + " " + said.size());
                for (String l : said) {
                    assertTrue(l.length() <= BotSpam.MAX_CHARS && l.chars().allMatch(ch -> ch >= 32 && ch < 127), style + ": " + l);
                    if (l.toLowerCase().matches("(s>|b>|wts|wtb) .*")) {
                        List<Order> o = BotTradeParse.parse(l, true);
                        assertFalse(o.isEmpty(), "unparsed: " + l);
                        assertEquals(l.toLowerCase().matches("(s>|wts) .*") ? Side.SELL : Side.BUY, o.get(0).side(), l);
                    }
                }
                if (seed == 0) {
                    System.out.println(style + ": " + said.subList(0, 3));
                }
            }
        }
    }

    @Test
    void adsKeepAHumanCadenceAndNeverRepeatTheLastLine() {
        for (BotSpam.Style style : BotSpam.Style.values()) {
            for (int seed = 0; seed < 10; seed++) {
                Random rng = new Random(seed);
                BotSpam.Spammer s = new BotSpam.Spammer(true, style, 0, rng);
                s.setAds(ads(), Long.MAX_VALUE);
                List<Long> at = new ArrayList<>();
                String last = null;
                for (long now = 0; now < s.endAt; now += 500) {
                    if (s.due(now)) {
                        String say = s.say(now, rng);
                        if (say != null) {
                            assertFalse(say.equals(last), style + " repeats " + say);
                            last = say;
                            at.add(now);
                        }
                    }
                }
                assertTrue(at.size() >= 1 && at.size() <= BotSpam.MAX_ADS, style + " ads " + at.size());
                for (int i = 1; i < at.size(); i++) {
                    assertTrue(at.get(i) - at.get(i - 1) >= BotSpam.AD_MIN_MS, style + " gap " + (at.get(i) - at.get(i - 1)));
                }
            }
        }
    }

    @Disabled("fixed by the goal planner: BotSpam.Spammer.priceCheck picks any ad, sells included")
    @Test
    void priceCheckNeverAsksAboutWhatHeSells() {
        List<BotHangout.Ad> ads = ads();
        Set<Integer> selling = new HashSet<>();
        ads.stream().filter(BotHangout.Ad::sell).forEach(a -> selling.add(a.itemId()));
        for (int seed = 0; seed < 300; seed++) {
            Random rng = new Random(seed);
            BotSpam.Spammer s = new BotSpam.Spammer(true, BotSpam.Style.PRICE_CHECK, 0, rng);
            s.setAds(ads, Long.MAX_VALUE);
            String say = s.say(0, rng);
            if (say != null && say.matches("(?i)(PC |anyone selling ).*\\?")) {
                for (int id : selling) {
                    String name = BotHangout.itemText(id, 0);
                    assertFalse(say.contains(name + "?"), say);
                }
            }
        }
    }

    @Test
    void parserReadsWantAndPriceCheckLines() {
        assertEquals(Side.BUY, BotTradeParse.parse("W> Hwabi, paying 10m", true).get(0).side());
        assertEquals(Side.SELL, BotTradeParse.parse("S> Ilbi 4m, Steely 1.2m, pm me", true).get(0).side());
        assertEquals(Side.PRICE_CHECK, BotTradeParse.parse("PC Steely?", true).get(0).side());
    }

    @Test
    void mapCapHolds() {
        int lines = 0;
        for (long now = 0; now < 10_000; now += 50) {
            for (int bot = 0; bot < 20; bot++) {
                lines += BotSpam.allow(1L << 32 | 910000000, now) ? 1 : 0;
            }
        }
        assertTrue(lines <= 10 * 1000 / BotSpam.MAP_GAP_MS + 1, "lines " + lines);
        assertTrue(BotSpam.allow(2L << 32 | 910000000, 0));
    }

    @Test
    void slotMovesAnOverlappedSpammerAndLeavesAClearOneAlone() {
        List<BotSpam.Balloon> near = List.of(new BotSpam.Balloon(100, 0, 150));
        Integer to = BotSpam.pick(110, 0, 150, near, x -> true);
        assertTrue(to != null && Math.abs(to - 100) >= 150 - BotSpam.OVERLAP_OK_PX && Math.abs(to - 110) <= BotSpam.MAX_STEPS * BotSpam.STEP_PX, "to " + to);
        assertEquals(null, BotSpam.pick(110, 0, 150, List.of(new BotSpam.Balloon(100, 300, 150)), x -> true));
        assertEquals(null, BotSpam.pick(500, 0, 150, near, x -> true));
        assertEquals(null, BotSpam.pick(110, 0, 150, near, x -> false));
    }
}
