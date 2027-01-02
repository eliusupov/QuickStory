package server.bot.shop;

import org.junit.jupiter.api.Test;
import server.bot.life.BotLife;
import server.bot.life.BotWorld;
import server.bot.shop.BotShopData.Kind;
import server.bot.shop.BotShopData.Option;
import server.bot.shop.BotShopData.Use;

import client.Character;
import org.mockito.Mockito;
import server.Shop;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotShopTest {
    @Test
    void triggersWhenEitherPotionKindIsLow() {
        assertTrue(BotShop.needed(List.of(new Use((short) 1, 50, Kind.HP), new Use((short) 2, 5, Kind.MP))));
        assertTrue(BotShop.needed(List.of(new Use((short) 1, 50, Kind.HP))));
        assertFalse(BotShop.needed(List.of(new Use((short) 1, 50, Kind.HP), new Use((short) 2, 20, Kind.MP))));
    }

    @Test
    void noRunWhenBrokeOrWhenTheMesosBuyNothingOfWhatIsLow() {
        Option hp = new Option(0, 1, 50, 100);
        Option mp = new Option(1, 2, 80, 100);
        assertFalse(BotShop.affordable(0, 0, 0, hp, mp), "no mesos: keep farming");
        assertFalse(BotShop.affordable(0, 0, 49, hp, mp));
        assertTrue(BotShop.affordable(0, 0, 50, hp, mp), "one HP potion");
        assertFalse(BotShop.affordable(50, 0, 60, hp, mp), "HP is stocked, MP costs 80");
        assertFalse(BotShop.affordable(50, 0, 80, hp, mp), "the visit spends 40% of the mesos on MP: 80 buys none");
        assertTrue(BotShop.affordable(50, 0, 200, hp, mp));
        assertFalse(BotShop.affordable(50, 50, 1000, hp, mp), "nothing low");
        assertFalse(BotShop.affordable(0, 0, 1000, null, null), "shop sells neither");
    }

    @Test
    void sellsOtherThenScrollsAndKeepsPotions() {
        List<Use> uses = List.of(new Use((short) 1, 5, Kind.SCROLL), new Use((short) 2, 50, Kind.HP),
                new Use((short) 3, 1, Kind.OTHER), new Use((short) 4, 9, Kind.MP), new Use((short) 5, 1, Kind.OTHER));
        assertEquals(List.of((short) 3, (short) 5, (short) 1), BotShop.sellOrder(uses));
        assertEquals(List.of(), BotShop.sellOrder(List.of(new Use((short) 1, 5, Kind.MIXED))));
    }

    @Test
    void starsAndArrowsAreNeverSoldForRoomAndPotionsStayAFewHundred() {
        assertEquals(Kind.AMMO, BotShopData.kind(2070015));
        assertEquals(Kind.AMMO, BotShopData.kind(2060000));
        assertEquals(List.of((short) 2), BotShop.sellOrder(List.of(new Use((short) 1, 376, Kind.AMMO), new Use((short) 2, 1, Kind.OTHER))));
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getId()).thenReturn(3071);
        assertEquals(400, BotShopData.carry(c));
    }

    @Test
    void aVisitNeverBuysBackWhatTheCarryLimitSold() {
        client.inventory.Item weak = new client.inventory.Item(2000000, (short) 1, (short) 100);
        client.inventory.Item strong = new client.inventory.Item(2000001, (short) 2, (short) 350);
        List<Use> held = List.of(new Use((short) 1, 100, Kind.HP), new Use((short) 2, 350, Kind.HP));
        assertEquals(0, BotShopData.room(400, held, Kind.HP), "the kind is over the carry: no id of it is bought");
        assertEquals(50, BotSupply.excess(List.of(weak, strong), 400, it -> it.getItemId()).get(0).qty());
        assertEquals(0, BotShopData.room(400, List.of(new Use((short) 1, 50, Kind.HP), new Use((short) 2, 350, Kind.HP)), Kind.HP), "sold down to the carry: still nothing");
        assertEquals(350, BotShopData.room(400, List.of(new Use((short) 1, 50, Kind.HP), new Use((short) 2, 900, Kind.MP)), Kind.HP));
    }

    @Test
    void picksBestRestorePerMeso() {
        Option small = new Option(0, 1, 50, 50);
        Option big = new Option(1, 2, 300, 600);
        assertEquals(big, BotShopData.best(List.of(small, big)));
        assertEquals(null, BotShopData.best(List.of(new Option(0, 1, 0, 50), new Option(1, 2, 10, 0))));
    }

    @Test
    void overhealIsNotOvervalued() {
        // restore already capped at max 500: the 1000-restore potion counts 500, so the cheaper 400-restore one wins
        Option cheap = new Option(0, 1, 100, 400);
        Option huge = new Option(1, 2, 400, 500);
        assertEquals(cheap, BotShopData.best(List.of(cheap, huge)));
    }

    @Test
    void splitsMoneyByWhatHeDrank() {
        assertEquals(0.75, BotShopData.hpShare(30, 10, true, true, 0.5), 1e-9);
        assertEquals(0.5, BotShopData.hpShare(0, 0, true, true, 0.5), 1e-9);
        assertEquals(0.3, BotShopData.hpShare(0, 0, true, true, BotShopData.hpShare(200)), 1e-9);
        assertEquals(0.7, BotShopData.hpShare(112), 1e-9);
        assertEquals(1, BotShopData.hpShare(0, 10, true, false, 0.5), 1e-9);
        assertEquals(0, BotShopData.hpShare(10, 0, false, true, 0.5), 1e-9);
    }

    @Test
    void quantityIsLimitedByMesosAndSlots() {
        Option o = new Option(0, 1, 50, 100);
        assertEquals(20, BotShopData.quantity(o, 1000, 200));
        assertEquals(200, BotShopData.quantity(o, 100_000, 200));
        assertEquals(0, BotShopData.quantity(o, 49, 200));
    }

    @Test
    void restockOnlyBelowAFullStackHeld() {
        assertFalse(BotShop.worth(100, 100, 100, 100)); // full stacks: stocked, however rich
        assertFalse(BotShop.worth(250, 100, 0, 0)); // no MP potion in the shop
        assertTrue(BotShop.worth(99, 100, 100, 100));
        assertTrue(BotShop.worth(100, 100, 5, 100));
    }

    @Test
    void ownersQuestionStartsTheRunOnlyWhenWorthIt() {
        BotShop shop = new BotShop(null);
        Character bot = Mockito.mock(Character.class);
        Character owner = Mockito.mock(Character.class);
        assertTrue(shop.start(bot, owner, 0, Mockito.mock(Shop.class), new Point(1, 2), false));
        assertTrue(shop.running());
        assertFalse(shop.start(bot, owner, 0, null, new Point(1, 2), false));
    }

    @Test
    void aPartyQuestMemberNeverLeavesForAShop() {
        Character bot = Mockito.mock(Character.class);
        server.bot.Bot b = new server.bot.Bot();
        b.bot = bot;
        b.stay = true; // he shops where he stands: no shop map to look up
        BotShop shop = b.shopper;
        assertTrue(shop.start(bot, null, 0, Mockito.mock(Shop.class), new Point(1, 2), false));
        Mockito.when(bot.getEventInstance()).thenReturn(Mockito.mock(scripting.event.EventInstanceManager.class));
        assertEquals(null, shop.tick(bot, null, 0));
        assertFalse(shop.running(), "a run under way is dropped in any PQ");
    }

    @Test
    void inAPlayersPartyInAPqLobbyTownHeNeverLeavesForAShop() {
        Character bot = Mockito.mock(Character.class), player = Mockito.mock(Character.class);
        server.bot.Bot b = new server.bot.Bot();
        b.bot = bot;
        b.lead(player);
        BotShop shop = b.shopper;
        Mockito.when(player.getClient()).thenReturn(Mockito.mock(client.Client.class));
        assertTrue(shop.start(bot, player, 0, Mockito.mock(Shop.class), new Point(1, 2), false));
        for (int town : new int[]{server.bot.party.BotKpq.kerning(), server.bot.party.BotHpq.LOBBY.town(), server.bot.party.BotLpq.LOBBY.town(), server.bot.party.BotOpq.LOBBY.town()}) {
            Mockito.when(bot.getMapId()).thenReturn(town);
            assertEquals(null, shop.tick(bot, player, 0), "owner: the party waits for nobody's potion run, map " + town);
            assertFalse(shop.running());
        }
    }

    @Test
    void onlyATownVisitScrolls() {
        assertTrue(BotShop.steps(true).contains(BotShop.Step.SCROLL));
        assertFalse(BotShop.steps(false).contains(BotShop.Step.SCROLL));
        assertTrue(BotWorld.gearVisit(BotLife.Activity.TOWN, 0) && BotWorld.gearVisit(BotLife.Activity.AFK, 0));
        assertFalse(BotWorld.gearVisit(BotLife.Activity.TRAIN, 0));
        assertFalse(BotWorld.gearVisit(BotLife.Activity.TOWN, 0.99));
    }
}
