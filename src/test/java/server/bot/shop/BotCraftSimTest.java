package server.bot.shop;

import client.Character;
import client.Job;
import client.inventory.Equip;
import client.inventory.InventoryType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.ItemInformationProvider;
import server.bot.BotClock;
import server.bot.BotSim;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A crafter's project from the money set aside to the last sale: scrolled pieces listed for the stall, profit booked, volume bounded by what the market closes. */
@Tag("sim")
class BotCraftSimTest {
    static final int GLOVES = 1082002;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void clean() {
        BotCraft.reset();
    }

    @Test
    void aProjectHoldsItsMoneyBooksItsProfitListsTheFinishedPieceAndStopsAtWhatDemandAllows() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Character bot = s.bot;
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            BotScrolls.Scroll scroll = new BotScrolls.Scroll(2040807, 60, 0, false, new BotGear.Stats(0, 0, 0, 0, 3, 0, 0, 0, 0, 0));

            BotCraft.mark(bot, GLOVES, 100_000);
            assertEquals(100_000, BotBudget.held(bot.getId()), "the project's mesos are set aside");
            assertTrue(BotPlan.reserve(bot) >= 100_000, "and the plan's reserve counts them");
            BotCraft.spent(bot, 20_000);
            assertEquals(120_000, BotCraft.books(bot.getId()).spent());

            Equip done = BotCraft.outcome((Equip) ii.getEquipById(GLOVES), scroll, 4);
            bot.getInventory(InventoryType.EQUIP).addItem(done);
            BotCraft.finished(bot, done);
            BotCraft.release(bot);
            assertEquals(0, BotBudget.held(bot.getId()), "released at the end");
            assertEquals(1, BotCraft.books(bot.getId()).made());
            assertTrue(BotEcon.forSale(bot).stream().anyMatch(it -> it.getItemId() == GLOVES), "the scrolled piece is listed for sale");

            assertFalse(BotCraft.room(bot, GLOVES), "one unsold piece fills what nobody has yet bought");
            for (int buyer = 1; buyer <= 2 * BotCraft.STOCK_PER_CLOSES; buyer++) {
                BotLedger.close(GLOVES, BotPrices.fair(ii.getEquipById(GLOVES)), 1, buyer, "stall");
                BotClock.advance(1);
            }
            assertTrue(BotCraft.room(bot, GLOVES), "closes of the kind open room for one more");

            BotCraft.sold(bot.getId(), GLOVES, 1, 180_000);
            assertEquals(60_000, BotCraft.books(bot.getId()).profit(), "180k taken, 120k spent");
            assertEquals(1, BotCraft.books(bot.getId()).sold());
            assertEquals(0, BotCraft.stock(bot));

            BotCraft.finished(bot, (Equip) ii.getEquipById(GLOVES));
            assertEquals(60_000 + ii.getPrice(GLOVES, 1), BotCraft.books(bot.getId()).profit(), "a clean piece goes to the NPC for its price");
            assertEquals(0, BotCraft.stock(bot));
        }
    }

    /** Owner: a 5 attack glove tries for 8 and 10; the same sum stops him once his own is as good as any outcome. */
    @Test
    void aBotStrivesForABetterGloveAndStopsWhenHisOwnIsTheBest() {
        Equip clean = (Equip) ItemInformationProvider.getInstance().getEquipById(GLOVES);
        BotScrolls.Scroll sixty = new BotScrolls.Scroll(2040804, 60, 0, false, new BotGear.Stats(0, 0, 0, 0, 2, 0, 0, 0, 0, 0));
        long perAttack = 4_000_000, spend = 40_000_000;
        java.util.function.IntFunction<java.util.function.ToLongFunction<Equip>> wearing = own -> e -> Math.max(0, e.getWatk() - own) * perAttack;
        assertTrue(BotCraft.evaluate(clean, sixty, 1_000_000, 50_000, spend, 0, 0, wearing.apply(5)) != null, "5 attack on: the 8 and 10 attack outcomes pay for the try");
        assertEquals(null, BotCraft.evaluate(clean, sixty, 1_000_000, 50_000, spend, 0, 0, wearing.apply(10)), "10 attack on: no outcome is better, he stops");
        assertEquals(null, BotCraft.evaluate(clean, sixty, 1_000_000, 50_000, 5_000_000, 0, 0, wearing.apply(5)), "a poor one does not gamble most of his money");
    }
}
