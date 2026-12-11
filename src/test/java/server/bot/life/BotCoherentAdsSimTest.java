package server.bot.life;

import client.Character;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.shop.BotCoherence;
import server.bot.shop.BotMarket;
import server.bot.shop.BotOrders.Target;
import server.bot.shop.BotTradeParse;
import tools.DatabaseConnection;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** One bot's ads and price checks over many spells never contradict what he sells (the live bot 5982 sold a Pole Arm, asked for one and price-checked it at once). */
class BotCoherentAdsSimTest {
    static final int POLE_ARM = 1442000, SWORD = 1302000, WORK_GLOVES = 1082002, GLOVE_SCROLL = 2040801;

    @BeforeAll
    static void wz() {
        try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
            db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
            ItemInformationProvider.getInstance();
        }
        BotTradeParse.parse("S> ilbis 8m", true);
    }

    static BotMarket.Want want(int id, long open) {
        return new BotMarket.Want(new Target(Set.of(id), null, 0, 0, 0, null), 1, open, open * 5 / 4);
    }

    @Test
    void adsPriceChecksAndSellListOfOneBotAreCoherentInEveryStyle() {
        String sword = ItemInformationProvider.getInstance().getName(SWORD), pole = ItemInformationProvider.getInstance().getName(POLE_ARM);
        BotMarket m = Mockito.mock(BotMarket.class);
        Mockito.when(m.sells(Mockito.any())).thenReturn(List.of(new BotMarket.Offer(new Item(POLE_ARM, (short) 0, (short) 1), 1, 3000, 2000),
                new BotMarket.Offer(new Item(SWORD, (short) 0, (short) 1), 1, 1_200_000, 900_000)));
        Mockito.when(m.wants(Mockito.any())).thenReturn(List.of(want(POLE_ARM, 2000), want(WORK_GLOVES, 40_000), want(GLOVE_SCROLL, 300_000)));
        BotMarket was = BotMarket.impl.getAndSet(m);
        try {
            Character bot = Mockito.mock(Character.class);
            Mockito.when(bot.getId()).thenReturn(5982);
            List<String> wants = List.of(ItemInformationProvider.getInstance().getName(WORK_GLOVES), ItemInformationProvider.getInstance().getName(GLOVE_SCROLL));
            int lines = 0;
            for (BotSpam.Style style : BotSpam.Style.values()) {
                for (int seed = 0; seed < 40; seed++) {
                    Random rng = new Random(seed);
                    BotSpam.Spammer s = new BotSpam.Spammer(true, style, 0, rng);
                    s.setAds(BotHangout.ads(bot, rng), Long.MAX_VALUE);
                    List<BotCoherence.Line> said = new ArrayList<>();
                    for (long now = 0; now < s.endAt; now += 500) {
                        String say = s.due(now) ? s.say(now, rng) : null;
                        if (say != null) {
                            said.add(BotCoherence.Line.say(now, "map", say));
                        }
                    }
                    lines += said.size();
                    var bad = BotCoherence.check(wants, List.of(pole, sword), said).stream().filter(v -> v.rule() != BotCoherence.Rule.AD_REPEAT).toList(); // REPEAT style repeats by design
                    assertTrue(bad.isEmpty(), style + " seed " + seed + " " + said + " " + bad);
                }
            }
            assertTrue(lines > 200, "lines " + lines);
        } finally {
            BotMarket.impl.set(was);
        }
    }
}
