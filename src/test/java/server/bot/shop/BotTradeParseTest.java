package server.bot.shop;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.shop.BotOrders.Cat;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Target;
import tools.DatabaseConnection;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotTradeParseTest {
    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
        BotTradeParse.parse("S> ilbis 8m", true);
    }

    @Test
    void everySlangRowResolves() {
        assertEquals(List.of(), BotTradeParse.unresolved());
    }

    @Test
    void corpusMeetsTheGates() throws IOException {
        int sides = 0, sideOk = 0, targets = 0, targetOk = 0, prices = 0, priceOk = 0, qtys = 0, qtyOk = 0, negs = 0, negOk = 0;
        List<String> misses = new ArrayList<>();
        for (String line : corpus()) {
            String[] f = (line + "\t\t\t\t\t").split("\t", -1);
            List<Order> got = BotTradeParse.parse(f[0], !f[5].trim().equals("w"));
            if (f[1].trim().equals("-")) {
                negs++;
                negOk += got.isEmpty() ? 1 : 0;
                if (!got.isEmpty()) {
                    misses.add("NEG " + f[0] + " -> " + got);
                }
                continue;
            }
            String[] side = f[1].split(";"), target = f[2].split(";", -1), qty = f[3].split(";", -1), price = f[4].split(";", -1);
            for (int i = 0; i < side.length; i++) {
                Order o = i < got.size() ? got.get(i) : null;
                boolean count = o != null && got.size() == side.length;
                sides++;
                boolean s = count && o.side().name().equals(side[i].trim());
                sideOk += s ? 1 : 0;
                targets++;
                boolean t = count && i < target.length && fits(target[i].trim(), o.target());
                targetOk += t ? 1 : 0;
                boolean p = true;
                if (i < price.length && !price[i].isBlank()) {
                    prices++;
                    p = count && o.price() == Long.parseLong(price[i].trim());
                    priceOk += p ? 1 : 0;
                }
                boolean q = true;
                if (i < qty.length && !qty[i].isBlank()) {
                    qtys++;
                    q = count && o.qty() == Integer.parseInt(qty[i].trim());
                    qtyOk += q ? 1 : 0;
                }
                if (!(s && t && p && q)) {
                    misses.add(f[0] + " [" + i + "] -> " + (o == null ? got : o.side() + " " + o.target() + " q" + o.qty() + " p" + o.price()));
                }
            }
        }
        String report = String.format("side %d/%d target %d/%d price %d/%d qty %d/%d negatives %d/%d%n%s",
                sideOk, sides, targetOk, targets, priceOk, prices, qtyOk, qtys, negOk, negs, String.join("\n", misses));
        System.out.println(report);
        assertTrue(sides >= 120 && negs >= 25, report);
        assertTrue(sideOk >= 0.95 * sides, report);
        assertTrue(targetOk >= 0.85 * targets, report);
        assertEquals(prices, priceOk, report);
        assertEquals(negs, negOk, report);
    }

    @Test
    void parseIsUnderAMillisecondWarm() throws IOException {
        List<String> lines = corpus().stream().map(l -> l.split("\t")[0]).toList();
        for (String l : lines) {
            BotTradeParse.parse(l, true);
        }
        long t0 = System.nanoTime();
        int n = 0;
        for (int r = 0; r < 20; r++) {
            for (String l : lines) {
                BotTradeParse.parse(l, true);
                n++;
            }
        }
        long avg = (System.nanoTime() - t0) / n;
        assertTrue(avg < 1_000_000, "avg ns " + avg);
    }

    @Test
    void scrollGrammarSplitsBySuccess() {
        Set<Integer> gfa = BotTradeParse.scrolls("glove", "att", 0, false);
        assertTrue(gfa.contains(2040821) && gfa.size() >= 3 && !gfa.contains(2040804) && !gfa.contains(2040805), gfa.toString());
        assertTrue(BotTradeParse.parse("S> gfa 60", true).stream().noneMatch(o -> o.target().ids().contains(2040804)));
    }

    @Test
    void jobTargetsRoundTripThroughFits() {
        Target war = BotTradeParse.parse("lf lvl 50 warrior gear", true).get(0).target();
        assertTrue(war.fits(1302010) && !war.fits(1332003) && !war.fits(1372011), war.toString());
        Target sin = BotTradeParse.parse("S> thief claw", true).get(0).target();
        assertTrue(sin.fits(1472001) && !sin.fits(1302010), sin.toString());
        Target bow = BotTradeParse.parse("lf bowman gloves", true).get(0).target();
        assertTrue(bow.fits(1082071) && !bow.fits(1082009) && !bow.fits(1082062), bow.toString());
    }

    @Test
    void slotWordsNarrowTheCategory() {
        Target shoes = BotTradeParse.parse("wtb warrior shoes", true).get(0).target();
        assertTrue(shoes.fits(1072002) && !shoes.fits(1072006) && !shoes.fits(1002000) && !shoes.fits(1302010), shoes.toString());
        Target ears = BotTradeParse.parse("S> 30 str earrings 4m", true).get(0).target();
        assertTrue(ears.fits(1032000) && !ears.fits(1002000), ears.toString());
        Target dagger = BotTradeParse.parse("trading my claw for a dagger", true).get(0).target();
        assertTrue(dagger.fits(1332003) && !dagger.fits(1472001) && dagger.spec().contains("give:claw"), dagger.toString());
    }

    private static boolean fits(String want, Target t) {
        if (want.equals("?")) {
            return t.cat() == Cat.UNKNOWN && t.ids().isEmpty();
        }
        if (want.startsWith("cat:")) {
            String[] c = want.split(":");
            return t.ids().isEmpty() && t.cat().name().equals(c[1])
                    && (c.length < 3 || t.job() == Integer.parseInt(c[2])) && (c.length < 4 || t.level() == Integer.parseInt(c[3]))
                    && (c.length < 5 || List.of(t.spec().split(" ")).contains(c[4]));
        }
        if (want.startsWith("scroll:")) {
            String[] c = want.split(":");
            Set<Integer> ids = BotTradeParse.scrolls(c[1].equals("*") ? null : c[1], c[2].equals("*") ? null : c[2],
                    Integer.parseInt(c[3]), c.length > 4);
            return !ids.isEmpty() && t.ids().equals(ids);
        }
        Set<Integer> ids = BotTradeParse.named(want);
        return !ids.isEmpty() && t.ids().equals(ids);
    }

    private static List<String> corpus() throws IOException {
        try (InputStream in = BotTradeParseTest.class.getResourceAsStream("/bot/trade-corpus.tsv")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(l -> !l.isBlank() && !l.startsWith("#")).toList();
        }
    }

    @Test
    void workGlovesIsTheWorkGlovesNotEveryColourOfThem() {
        for (String ad : new String[]{"S> work gloves", "S> work glove", "S> wg 100k"}) {
            Set<Integer> ids = BotTradeParse.parse(ad, true).get(0).target().ids();
            assertEquals(Set.of(1082002), ids, ad);
        }
        assertEquals(Set.of(1082149), BotTradeParse.parse("S> bwg", true).get(0).target().ids());
    }
}
