package server.bot.life;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotSim;
import server.bot.shop.BotBudget;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A social bot's minigame set: who plans it, what it holds aside, and the craft through Casey's real script. */
@Tag("sim")
class BotSetSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void clean() {
        BotSet.reset();
        BotSet.fit = c -> true;
    }

    private static Item cards(int n) {
        return new Item(BotMiniGame.MONSTER_CARD, (short) 0, (short) n);
    }

    @Test
    void onlySocialJokerAndFashionPersonasFitAtALowRate() {
        int fit = 0, social = 0;
        for (int id = 1; id <= 4000; id++) {
            BotPersona.Archetype t = BotPersona.of(id, 0).type();
            boolean f = BotSet.fit(id, t);
            fit += f ? 1 : 0;
            social += t == BotPersona.Archetype.SOCIAL || t == BotPersona.Archetype.JOKER || t == BotPersona.Archetype.FASHION ? 1 : 0;
            assertTrue(!f || t == BotPersona.Archetype.SOCIAL || t == BotPersona.Archetype.JOKER || t == BotPersona.Archetype.FASHION, "no set for " + t);
        }
        assertTrue(fit > 0 && fit < 0.4 * social, fit + " of " + social);
    }

    @Test
    void aBotWhoIsNoFitPlansNothing() throws Exception {
        try (BotSim s = new BotSim(true, BotMiniGame.TABLE_MAP, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            BotSet.fit = c -> false;
            s.bot.gainMeso(1_000_000, false);
            assertFalse(BotSet.holds(s.bot, cards(1)));
            assertEquals(0, BotSet.limit(s.bot, cards(15), 15));
            assertEquals(0, BotBudget.held(s.bot.getId()));
        }
    }

    @Test
    void theMaterialsAreBoughtInsideTheHeldBudgetAndCraftedAtCaseyThenTheHoldIsReleased() throws Exception {
        try (BotSim s = new BotSim(true, BotMiniGame.TABLE_MAP, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Character bot = s.bot;
            bot.setMapTransitionComplete();
            Server srv = Server.getInstance();
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            Mockito.when(srv.getCurrentTime()).thenReturn(System.currentTimeMillis() + 10_000);
            bot.gainMeso(1_000_000 - bot.getMeso(), false);

            assertTrue(BotSet.holds(bot, cards(1)), "the card is a material of his goal");
            long held = BotBudget.held(bot.getId());
            assertTrue(held > 0 && held <= BotSet.BUDGET * 1_000_000, "held " + held);
            long limit = BotSet.limit(bot, cards(15), 15);
            assertTrue(limit > 0 && limit <= held && limit <= bot.getMeso(), "limit " + limit);
            assertEquals(0, BotSet.limit(bot, new Item(2000000, (short) 0, (short) 1), 1), "not a material");
            assertEquals(0, BotSet.limit(bot, cards(16), 16), "more than he lacks");

            bot.getInventory(InventoryType.ETC).addItem(cards(BotMiniGame.CRAFT_CARDS - 1));
            assertFalse(BotSet.ready(bot));
            assertFalse(BotSet.craft(bot), "he never crafts without the materials");
            assertFalse(bot.haveItem(BotMiniGame.CARDS));
            assertTrue(BotSet.limit(bot, cards(1), 1) > 0, "one card still missing");

            bot.getInventory(InventoryType.ETC).addItem(cards(1));
            assertTrue(BotSet.ready(bot));
            assertTrue(BotSet.craft(bot));
            assertTrue(bot.haveItem(BotMiniGame.CARDS), "the set is in the bag");
            assertEquals(0, bot.getItemQuantity(BotMiniGame.MONSTER_CARD, false), "the cards were consumed");
            assertEquals(0, BotBudget.held(bot.getId()), "the hold is released");
            assertFalse(BotSet.holds(bot, cards(1)), "no goal once he has the set");
        }
    }
}
