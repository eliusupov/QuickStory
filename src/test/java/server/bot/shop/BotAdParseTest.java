package server.bot.shop;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import tools.DatabaseConnection;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ways a player types an ad in the Free Market chat, read back as orders. */
class BotAdParseTest {
    static final int WS = 2340000, CS = 2049100, ILBI = 2070006, SUBI = 2070000, BWG = 1082146;

    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
    }

    /** side, item id (0 = any / not checked), price (-1 = not checked). */
    record Case(String text, Side side, int id, long price) {
    }

    static Case c(String text, Side side, int id, long price) {
        return new Case(text, side, id, price);
    }

    static final List<Case> CASES = List.of(
            c("S> ws 4m", Side.SELL, WS, 4_000_000), c("s>ws c/o", Side.SELL, WS, 0), c("wts ws", Side.SELL, WS, 0), c("selling ws pm", Side.SELL, WS, 0),
            c("B> ws", Side.BUY, WS, 0), c("b>ws 2m", Side.BUY, WS, 2_000_000), c("wtb ws", Side.BUY, WS, 0), c("buying ws", Side.BUY, WS, 0),
            c("wts ws 4m obo", Side.SELL, WS, 4_000_000), c("S> ws b/o 5m", Side.SELL, WS, 5_000_000), c("trading ws for cs", Side.TRADE, 0, -1),
            c("pc ws?", Side.PRICE_CHECK, WS, 0), c("S> ws 4.5m", Side.SELL, WS, 4_500_000), c("S> ws 4m5", Side.SELL, WS, 4_500_000),
            c("S> ws 4,500k", Side.SELL, WS, 4_500_000), c("S> ws 450k", Side.SELL, WS, 450_000), c("S> ws half mil", Side.SELL, WS, 500_000),
            c("S> ilbi 8m", Side.SELL, ILBI, 8_000_000), c("wts subi 300k", Side.SELL, SUBI, 300_000), c("B> cs 1.2m", Side.BUY, CS, 1_200_000),
            c("selling cs 1m pm me", Side.SELL, CS, 1_000_000), c("S> Steely Throwing-Knives 4m", Side.SELL, 2070005, 4_000_000),
            c("S> 10 Steely Throwing-Knives 500k", Side.SELL, 2070005, 500_000),
            c("S> Two-handed BW for accuracy 10%", Side.SELL, 2044214, 0), c("S> 2h bw acc 10%", Side.SELL, 2044214, 0),
            c("S> one handed sword att 60%", Side.SELL, 2043001, 0), c("S> Scroll for Two-Handed Sword for Accuracy 10%", Side.SELL, 2044014, 0));

    @Test
    void aLevelIsNeitherAPriceNorAQuantity() {
        for (String t : new String[]{"S > maple claw level 35", "S > maple claw lv35", "S> maple claw lvl 35", "S> maple claw lv. 35", "S> level 35 maple claw", "S > maple claw level 35. S > work gloves"}) {
            List<Order> out = BotTradeParse.parse(t, true);
            assertTrue(!out.isEmpty(), "not parsed: " + t);
            for (Order o : out) {
                assertTrue(o.price() == 0 && o.qty() <= 1, t + " => price " + o.price() + " qty " + o.qty());
            }
        }
        List<Order> priced = BotTradeParse.parse("S> maple claw lv35 3m", true);
        assertTrue(priced.stream().anyMatch(o -> o.price() == 3_000_000 && o.qty() <= 1), priced.toString());
    }

    @Test
    void everyWayOfTypingTheAdReadsBack() {
        List<String> bad = new ArrayList<>();
        for (Case k : CASES) {
            List<Order> out = BotTradeParse.parse(k.text(), true);
            boolean ok = out.stream().anyMatch(o -> o.side() == k.side() && (k.id() == 0 || o.target().ids().contains(k.id()))
                    && (k.price() < 0 || o.price() == k.price()));
            if (!ok) {
                bad.add(k.text() + " => " + out.stream().map(o -> o.side() + " " + o.target().ids() + " " + o.target().cat() + " " + o.price()).toList());
            }
        }
        assertTrue(bad.isEmpty(), bad.toString());
    }

    @Test
    void severalItemsInOneLineAreSeveralOrders() {
        List<Order> out = BotTradeParse.parse("S> ws 4m, cs 1m, ilbi 8m", true);
        assertTrue(out.size() == 3 && out.stream().allMatch(o -> o.side() == Side.SELL), out.toString());
    }

    @Test
    void shorthandScrollsAndGearNameTheirTargets() {
        for (String t : new String[]{"S> gfa60 1m", "wts ga60 pm", "S> dex 60 gloves 200k", "wtb 5 att bwg", "S> clean bwg 100k", "S> 7 slot bwg 100k"}) {
            List<Order> out = BotTradeParse.parse(t, true);
            assertTrue(!out.isEmpty() && (!out.get(0).target().ids().isEmpty() || out.get(0).target().cat() != BotOrders.Cat.UNKNOWN), t + " => " + out);
        }
    }

    @Test
    void anOverpricedOrNegotiableAdKeepsItsFlags() {
        Order o = BotTradeParse.parse("S> ws 4m c/o", true).get(0);
        assertTrue(o.openToOffers() && o.price() == 4_000_000, o.toString());
    }
}
