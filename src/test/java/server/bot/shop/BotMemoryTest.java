package server.bot.shop;

import org.junit.jupiter.api.Test;
import server.bot.shop.BotTrade.In;
import server.bot.shop.BotTrade.Memory;
import server.bot.shop.BotTrade.Move;
import server.bot.shop.BotTrade.Out;
import server.bot.shop.BotTrade.Trader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static server.bot.shop.BotTradeTest.RARE;
import static server.bot.shop.BotTradeTest.item;
import static server.bot.shop.BotTradeTest.talk;

/** What a bot remembers of a player changes his price and his gifts. */
class BotMemoryTest {
    private static final Memory FRIEND = new Memory(0, 0, 0, 0, false, false, 3, 0);
    private static final Memory SCAMMER = new Memory(0, 0, 0, 0, true, true, -4, 2);

    @Test
    void aFriendGetsABetterPriceThanAStrangerButNeverUnderFloor() {
        for (Trader t : Trader.values()) {
            var stranger = talk(t, Memory.NONE);
            var friend = talk(t, FRIEND);
            long a = stranger.move(Move.item(In.ASK_PRICE, item(RARE))).price();
            long b = friend.move(Move.item(In.ASK_PRICE, item(RARE))).price();
            assertTrue(b < a, t + ": friend " + b + " stranger " + a);
            assertTrue(b >= friend.floor);
        }
    }

    @Test
    void aFriendIsGivenSmallThingsLikeABuddy() {
        assertEquals(Out.DECLINE, talk(Trader.GREEDY, Memory.NONE).move(Move.of(In.ASK_GIFT)).kind());
        assertEquals(Out.GIFT, talk(Trader.GREEDY, new Memory(0, 0, 0, 0, false, false, 5, 0)).move(Move.of(In.ASK_GIFT)).kind());
    }

    @Test
    void aScammerGetsNothingEvenAsABuddy() {
        for (Trader t : Trader.values()) {
            assertEquals(Out.DECLINE, talk(t, SCAMMER).move(Move.of(In.ASK_GIFT)).kind());
        }
    }

    @Test
    void oneStrikeIsNotAScammerYetAndNotAFriend() {
        Memory one = new Memory(0, 0, 0, 0, false, false, 5, 1);
        assertTrue(!one.scammer() && !one.friend());
    }
}
