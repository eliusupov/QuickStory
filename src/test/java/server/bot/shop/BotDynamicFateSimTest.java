package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.Item;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.BotClock;
import server.bot.BotSim;

import java.awt.Point;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A spare goes to a stall or an NPC by what the market does, not by a fixed price. */
@Tag("sim")
class BotDynamicFateSimTest {
    private static final int MAPLE_CLAW = 1472030, LOLICO_ARMOR = 1040015, SNAIL_SHELL = 4000000, SUMMONING_ROCK = 4006001;

    @AfterEach
    void clean() {
        BotPrices.reset();
        BotAsk.reset();
        BotPlan.WANTED.clear();
    }

    private static Item equip(int id) {
        return ItemInformationProvider.getInstance().getEquipById(id);
    }

    private static <T> T inSim(java.util.function.Function<Character, T> body) throws Exception {
        BotSim.initOnce();
        try (BotSim s = new BotSim(true, 100020000, new Point(0, 0), new Point(0, 0))) {
            Mockito.when(net.server.Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            s.bot.gainMeso(50_000_000, false);
            return body.apply(s.bot);
        }
    }

    @Test
    void aSpareDropOnlyEquipNobodyListsGoesToAStallAndAGlutGoesToTheNpc() throws Exception {
        inSim(c -> {
            for (int id : new int[]{MAPLE_CLAW, LOLICO_ARMOR}) {
                assertEquals(BotValue.Fate.KEEP, BotValue.fate(c, equip(id)), id + " has no shop and no stall lists it: players get it only from a stall");
                BotPrices.seen(c.getId() + 1, id);
                assertEquals(BotValue.Fate.SELL, BotValue.fate(c, equip(id)), id + " another stall already lists it: supply meets no shown demand");
                BotPlan.WANTED.put(id, BotClock.now());
                assertEquals(BotValue.Fate.KEEP, BotValue.fate(c, equip(id)), id + " a plan wants it: demand beats the glut");
            }
            return null;
        });
    }

    @Test
    void aGearPieceThatPaysNothingOverTheNpcIsSold() throws Exception {
        inSim(c -> {
            assertEquals(BotValue.Fate.SELL, BotValue.fate(c, equip(1452085)), "Astaroth Bow: NPC 1 meso, floor 1");
            return null;
        });
    }

    @Test
    void aJunkEtcIsNeverForSaleEvenWhenAPlanWantsIt() throws Exception {
        inSim(c -> {
            Item shells = new Item(SNAIL_SHELL, (short) 0, (short) 100);
            assertEquals(BotValue.Fate.SELL, BotValue.fate(c, shells));
            BotPrices.want(c.getId() + 1, Set.of(SNAIL_SHELL));
            assertEquals(BotValue.Fate.SELL, BotValue.fate(c, shells), "junk goes to the NPC");
            assertNull(BotPlan.offered(c, shells, 100), "no bot buys it");
            Item rocks = new Item(SUMMONING_ROCK, (short) 0, (short) 10);
            BotPrices.want(c.getId() + 1, Set.of(SUMMONING_ROCK));
            assertEquals(BotValue.Fate.KEEP, BotValue.fate(c, rocks), "skills use it up: a stall serves him");
            c.getInventory(client.inventory.InventoryType.ETC).addItem(shells);
            c.getInventory(client.inventory.InventoryType.ETC).addItem(rocks);
            List<Integer> sale = BotEcon.forSale(c).stream().map(Item::getItemId).toList();
            assertTrue(sale.contains(SUMMONING_ROCK) && !sale.contains(SNAIL_SHELL), sale.toString());
            return null;
        });
    }

    @Test
    void aMarketPriceAboveTheNpcMarkdownRoutesToAStallWithoutAnyPlan() throws Exception {
        inSim(c -> {
            Item rocks = new Item(SUMMONING_ROCK, (short) 0, (short) 100);
            for (int i = 0; i < 40; i++) {
                BotPrices.close(rocks, 100, 300_000, c.getId() + 1 + i, "stall");
            }
            BotLedger.tick();
            assertTrue(BotPrices.fair(rocks) * BotAsk.CUT > BotPrices.floor(SUMMONING_ROCK), "ledger price " + BotPrices.fair(rocks));
            assertEquals(BotValue.Fate.KEEP, BotValue.fate(c, rocks));
            return null;
        });
    }

    @Test
    void stockNobodyBuysAgesToTheNpc() throws Exception {
        inSim(c -> {
            Item claw = equip(MAPLE_CLAW);
            assertEquals(BotValue.Fate.KEEP, BotValue.fate(c, claw));
            int sessions = 0;
            while (!BotAsk.plan(c.getId(), List.of(claw), BotTrade.Trader.FAIR, BotTrade.REAL, c.getJob().getId(), false, new Random(1), BotAsk.real(c), BotClock.now()).isEmpty()) {
                assertTrue(++sessions <= BotAsk.MAX_SESSIONS, "still listed after " + sessions + " sessions");
            }
            assertTrue(BotAsk.npc(c.getId(), MAPLE_CLAW));
            assertEquals(BotValue.Fate.SELL, BotValue.fate(c, claw), "his stall gave up on it");
            return null;
        });
    }
}
