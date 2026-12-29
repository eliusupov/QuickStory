package server.bot.life;

import client.Character;
import client.Client;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.maps.MapObject;
import server.maps.PlayerShop;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A player's shop is chosen about 2.5 times as often as a bot's, a room holding one REAL_ROOM_WEIGHT times; a trip never repeats a room. */
class BotBrowseWeightTest {
    private static final int BOT = 91001, REAL = 91002;

    /** Real objects, no mocks: the draws below ask each shop's owner id about a million times. */
    private static PlayerShop shop(int owner) throws Exception {
        Character c = Character.getDefault(Mockito.mock(Client.class));
        Field id = Character.class.getDeclaredField("id");
        id.setAccessible(true);
        id.setInt(c, owner);
        return new PlayerShop(c, "", 0);
    }

    @Test
    void realShopAndItsRoomDrawTheBrowsers() throws Exception {
        BotWorld.RES.put(BOT, Mockito.mock(BotWorld.Res.class));
        try {
            PlayerShop bot = shop(BOT), real = shop(REAL);
            assertEquals(1, BotBrowse.weight(bot));
            assertEquals(2.5, BotBrowse.weight(real));
            Random rng = new Random(1);
            int first = BotStall.FIRST_ROOM, rooms = BotStall.LAST_ROOM - first + 1;
            int realPicked = 0, realRoom = 0, n = 20_000;
            for (int i = 0; i < n; i++) {
                realPicked += BotBrowse.draw(List.<MapObject>of(bot, real), BotBrowse::weight, rng) == real ? 1 : 0;
                realRoom += BotBrowse.pickRoom(java.util.Set.of(), id -> List.of(id == first ? real : bot), rng) == first ? 1 : 0;
            }
            double shopRatio = (double) realPicked / (n - realPicked);
            double roomRatio = (double) realRoom / (n - realRoom) * (rooms - 1);
            assertTrue(Math.abs(shopRatio - 2.5) < 0.2, "shop ratio " + shopRatio);
            assertTrue(Math.abs(roomRatio - BotBrowse.REAL_ROOM_WEIGHT) < 0.8, "room ratio " + roomRatio);
            int last = BotStall.LAST_ROOM;
            assertEquals(last, BotBrowse.pickRoom(new java.util.HashSet<>(java.util.stream.IntStream.range(first, last).boxed().toList()), id -> List.of(bot), rng), "only the unseen room is left");
            assertEquals(0, BotBrowse.pickRoom(new java.util.HashSet<>(java.util.stream.IntStream.rangeClosed(first, last).boxed().toList()), id -> List.of(bot), rng));
        } finally {
            BotWorld.RES.remove(BOT);
        }
    }

    @Test
    void tenToTwentyPercentOfThePlayersVisitorsWantNothingAndNeverTheFirst() {
        BotBrowse.MIX.clear();
        Random rng = new Random(3);
        org.junit.jupiter.api.Assertions.assertFalse(BotBrowse.mix(8, false, 1), "nobody interested yet: no traffic");
        int keen = 0, random = 0;
        for (int i = 0; i < 3_000; i++) { // one in three that pass wants something
            boolean k = rng.nextInt(3) == 0;
            if (BotBrowse.mix(8, k, 1)) {
                keen += k ? 1 : 0;
                random += k ? 0 : 1;
            }
        }
        double share = keen / (double) (keen + random);
        org.junit.jupiter.api.Assertions.assertTrue(share >= 0.80 && share <= 0.90, "share " + share);
    }

    @Test
    void onlySoManyAreOnTheirWayToOneShopAtATime() {
        BotBrowse.COMING.clear();
        for (int bot = 0; bot < BotBrowse.COMING_MAX; bot++) {
            assertTrue(BotBrowse.coming(7, bot, 1_000, true));
        }
        org.junit.jupiter.api.Assertions.assertFalse(BotBrowse.coming(7, 99, 1_000, true), "enough of them");
        assertTrue(BotBrowse.coming(7, 3, 1_000, true), "he already is");
        assertTrue(BotBrowse.coming(8, 99, 1_000, true), "another shop");
        BotBrowse.arrived(7, 3);
        assertTrue(BotBrowse.coming(7, 99, 1_000, true), "one got there");
        assertTrue(BotBrowse.coming(7, 100, 200_000, true), "the others never showed up");
        BotBrowse.COMING.clear();
    }

    @Test
    void theLineIsFirstComeFirstServedAndSkipsWhoLeft() {
        BotBrowse.LINE.put(7, new java.util.LinkedHashMap<>(java.util.Map.of(1, 0L)));
        BotBrowse.LINE.get(7).put(2, 5_000L);
        org.junit.jupiter.api.Assertions.assertFalse(BotBrowse.turn(7, 2, 5_000), "1 was first");
        org.junit.jupiter.api.Assertions.assertFalse(BotBrowse.turn(7, 3, 5_000), "a newcomer does not cut in");
        org.junit.jupiter.api.Assertions.assertTrue(BotBrowse.turn(7, 2, 12_000), "1 is gone");
        org.junit.jupiter.api.Assertions.assertTrue(BotBrowse.turn(7, 3, 12_000), "nobody left in the line");
    }
}
