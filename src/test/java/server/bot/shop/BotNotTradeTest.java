package server.bot.shop;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import tools.DatabaseConnection;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotNotTradeTest {
    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
        BotTradeParse.parse("S> ilbis 8m", true);
    }

    @Test
    void chatIsNotTrade() {
        List<String> bad = new ArrayList<>();
        for (String s : new String[]{"thanks", "hello there", "what level are you", "how is your day", "ty", "lol ok", "where are you going",
                "nice to meet you", "can u help me with a quest", "brb"}) {
            if (!BotTradeParse.parse(s, false).isEmpty() || !BotTradeParse.parse(s, true).isEmpty()) {
                bad.add(s);
            }
        }
        assertEquals(List.of(), bad);
    }

    @Test
    void tradeStaysTrade() {
        List<String> bad = new ArrayList<>();
        for (String s : new String[]{"S> white scroll 2m", "B> ilbis 8m", "wts white scroll 2m", "wtb dark scroll for gloves for att 60%", "how much for ur spear",
                "buying pots 500 each", "pc gfa60", "offer for shoe attack scroll", "do you have a white scroll", "selling work gloves 5k"}) {
            if (BotTradeParse.parse(s, false).isEmpty()) {
                bad.add(s);
            }
        }
        assertEquals(List.of(), bad);
    }
}
