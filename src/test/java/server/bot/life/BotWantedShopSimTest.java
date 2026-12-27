package server.bot.life;

import client.Character;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.BotSim;
import server.bot.shop.BotPlan;
import server.maps.MapObject;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.awt.Point;
import java.util.List;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** owner: a real player's shop draws the bots that want what it sells, and only those that can pay. */
class BotWantedShopSimTest {
    private static final int ROOM = 910000005;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aRealPlayersShopDrawsTheBotsThatWantWhatItSellsAndCanPay() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 274), new Point(50, 274), null, 0);
             MockedStatic<BotPlan> m = Mockito.mockStatic(BotPlan.class, Mockito.CALLS_REAL_METHODS)) {
            s.bot.gainMeso(10_000_000, false);
            Character me = s.player(2, new Point(20, 274));
            Item pole = ItemInformationProvider.getInstance().getEquipById(1442000);
            PlayerShop shop = new PlayerShop(me, "s", 5140000);
            shop.addItem(new PlayerShopItem(pole, (short) 1, 150_000));
            shop.setOpen(true);
            IntFunction<List<MapObject>> rooms = id -> id == ROOM ? List.of(shop) : List.of();
            BotBrowse.LISTED.put(((long) me.getId() << 32) | 1442000, Long.MIN_VALUE / 2); // listed long ago
            long[] worth = {142_499};
            m.when(() -> BotPlan.judge(Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyLong(), Mockito.anyInt(), Mockito.anyDouble()))
                    .thenAnswer(i -> new BotPlan.Verdict(BotPlan.Kind.USE, worth[0]));
            assertEquals(ROOM, BotBrowse.wantedRoom(s.bot, rooms), "he wants it at about the ask: he heads to that room");
            worth[0] = 10_000;
            assertEquals(0, BotBrowse.wantedRoom(s.bot, rooms), "worth a fraction of the ask to him: he stays");
            worth[0] = 142_499;
            s.bot.gainMeso(1_000 - s.bot.getMeso(), false);
            assertEquals(0, BotBrowse.wantedRoom(s.bot, rooms), "no mesos to pay: he stays");
            me.setPlayerShop(null);
        }
    }
}
