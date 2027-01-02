package server.bot.shop;

import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.life.BotSolo;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A trainer with a few HP potions on a map that hurts: he never fights on at zero, goes to the town shop, buys for his burn rate and is back training. */
@Tag("sim")
class BotOutOfPotsSimTest {
    private static final int FIELD = 100020000, MUSHROOM = 2220100, HIT_PER_SECOND = 12;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static int hpPots(BotSim s) {
        return BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP);
    }

    @Test
    void aBossHitIsAnsweredWithAnElixirAndApplesAreNoStock() throws Exception {
        try (BotSim s = new BotSim(true, FIELD, new Point(-60, 215), new Point(-60, 215), Job.BANDIT, 47)) {
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            use.addItem(new Item(2010000, (short) 0, (short) 200)); // Apple, 30 HP
            assertTrue(hpPots(s) == 200 && (BotShopData.hpHeld(s.bot) == 0) == (s.bot.getCurrentMaxHp() > 900), "max HP " + s.bot.getCurrentMaxHp() + " held " + BotShopData.hpHeld(s.bot));
            use.addItem(new Item(2000002, (short) 0, (short) 30)); // White Potion
            assertTrue(BotShopData.hpHeld(s.bot) >= 30);
            use.addItem(new Item(2000004, (short) 0, (short) 5)); // Elixir
            s.bot.updateHp(s.bot.getCurrentMaxHp() / 5);
            s.run(3000, () -> use.countById(2000004) < 5);
            assertTrue(use.countById(2000004) < 5, "no Elixir at HP " + s.bot.getHp() + "/" + s.bot.getCurrentMaxHp());
            assertTrue(use.countById(2010000) == 200, "he ate an apple first");
        }
    }

    @Test
    void aTrainerOutOfPotionsRestocksInsteadOfDying() throws Exception {
        try (BotSim s = new BotSim(true, FIELD, new Point(-60, 215), new Point(0, 0), Job.MAGICIAN, 14).live(7)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Mockito.when(server.ShopFactory.getInstance().getShopForNPC(Mockito.anyInt()).getNpcId()).thenReturn(1011100);
            s.stepMs = 50; // the bot's real tick
            s.self.lead(null);
            s.self.solo.off = false;
            s.bot.setMapTransitionComplete();
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            use.addItem(new Item(2000000, (short) 0, (short) 30));
            s.bot.gainMeso(30_000 - s.bot.getMeso(), false);
            for (int i = 0; i < 12; i++) {
                s.mob(MUSHROOM, -300 + i * 50, 215);
            }
            int start = hpPots(s);
            boolean[] left = {false};
            boolean[] back = {false};
            long t0 = BotClock.now();
            int lowest = Integer.MAX_VALUE;
            for (int sec = 0; sec < 900 && s.bot.isAlive(); sec++) {
                s.run(1000, () -> false);
                if (sec % 5 == 0) {
                    BotSolo.awaitChoices();
                }
                if (!s.bot.getMap().isTown()) { // the field hits him: about 14 potions a minute
                    s.bot.updateHp(Math.max(0, s.bot.getHp() - HIT_PER_SECOND));
                }
                lowest = Math.min(lowest, hpPots(s));
                left[0] |= s.bot.getMap().isTown();
                back[0] |= hpPots(s) >= 100 && !s.bot.getMap().isTown(); // bought, then out of the town again: the end of the window may find him anywhere
            }
            System.out.println("OUTPOTS alive " + s.bot.isAlive() + " map " + s.bot.getMapId() + " pots " + start + "->" + hpPots(s) + " meso " + s.bot.getMeso() + " lowest " + lowest + " left " + left[0] + " back " + back[0] + " errors " + s.tickErrors);
            assertTrue(s.bot.isAlive(), "he died at map " + s.bot.getMapId() + " with " + hpPots(s) + " potions");
            assertTrue(left[0], "he never went to the shop");
            assertTrue(hpPots(s) > start, "he bought potions");
            assertTrue(back[0], "he went back out to train");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void tenStackedJunkItemsAreNoReasonToSellButAFullBagIs() throws Exception {
        try (BotSim s = new BotSim(true, FIELD, new Point(-60, 215), new Point(0, 0), Job.MAGICIAN, 14).live(7)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Mockito.when(server.ShopFactory.getInstance().getShopForNPC(Mockito.anyInt()).getNpcId()).thenReturn(1011100);
            s.stepMs = 50; // the bot's real tick
            s.self.lead(null);
            s.self.solo.off = false;
            s.bot.setMapTransitionComplete();
            var use = s.bot.getInventory(InventoryType.USE);
            for (short slot = 1; slot <= use.getSlotLimit(); slot++) {
                use.removeSlot(slot);
            }
            use.addItem(new Item(2000000, (short) 0, (short) 300));
            use.addItem(new Item(2000003, (short) 0, (short) 300));
            s.bot.gainMeso(50_000 - s.bot.getMeso(), false);
            var etc = s.bot.getInventory(InventoryType.ETC);
            for (int id = 4000001; id <= 4000012; id++) {
                etc.addItem(new Item(id, (short) 0, (short) 40));
            }
            for (int i = 0; i < 8; i++) {
                s.mob(MUSHROOM, -300 + i * 80, 215);
            }
            int free = etc.getNumFreeSlot();
            assertTrue(BotSupply.sellList(s.bot).size() >= 10, "ten or more items to sell: " + BotSupply.sellList(s.bot).size());
            assertFalse(BotSupply.sellDue(s.bot), "twelve stacks in a bag with " + free + " free slots");
            int runs = 0;
            boolean was = false;
            for (int sec = 0; sec < 600; sec++) {
                s.run(1000, () -> false);
                if (sec % 5 == 0) {
                    BotSolo.awaitChoices();
                }
                boolean now = s.self.shopper.running();
                runs += now && !was ? 1 : 0;
                was = now;
            }
            System.out.println("SELLRUNS " + runs + " etc free " + free + " -> " + etc.getNumFreeSlot() + " errors " + s.tickErrors);
            assertTrue(runs <= 2, "shop runs in 10 minutes: " + runs);
            for (int id = 4010000; etc.getNumFreeSlot() >= BotSupply.TIGHT; id++) {
                etc.addItem(new Item(id, (short) 0, (short) 1));
            }
            assertTrue(BotSupply.sellDue(s.bot), "a tight bag is due");
        }
    }
}
