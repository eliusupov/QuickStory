package server.bot.life;

import server.bot.BotSim;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.awt.Point;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Town errands through the real NPC scripts and the real spawn-pet handler. */
@Tag("sim")
class BotErrandSimTest {
    private static final int HENESYS = 100000000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static void world(Character bot) {
        bot.setMapTransitionComplete();
        Server srv = Server.getInstance();
        net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
        Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
        Mockito.doReturn(Mockito.mock(server.CashShop.class)).when(bot).getCashShop();
        Mockito.when(srv.getCurrentTime()).thenReturn(System.currentTimeMillis() + 10_000);
    }

    @Test
    void gachaponTakesATicketAndGivesAnItem() throws Exception {
        try (BotSim s = new BotSim(true, 101000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            world(s.bot);
            s.bot.getInventory(InventoryType.CASH).addItem(new Item(BotLook.TICKET, (short) 0, (short) 2));
            int items = held(s.bot);
            assertTrue(BotErrand.gacha(s.bot));
            assertEquals(1, s.bot.getItemQuantity(BotLook.TICKET, false));
            assertTrue(held(s.bot) > items);
        }
    }

    @Test
    void taxiMovesHimAndTakesTheFare() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            world(s.bot);
            s.bot.gainMeso(50_000 - s.bot.getMeso(), false);
            int to = BotErrand.taxi(s.bot, new Random(1));
            assertNotEquals(0, to);
            assertNotEquals(HENESYS, to);
            assertEquals(to, s.bot.getMapId());
            assertTrue(List.of(1000, 800).contains(50_000 - s.bot.getMeso()), "fare " + (50_000 - s.bot.getMeso()));
        }
    }

    @Test
    void petIsSpawnedThroughTheHandler() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            world(s.bot);
            Item egg = new Item(5000000, (short) 1, (short) 1, 1);
            egg.getPet().setName("Kitty");
            egg.getPet().setFullness(100);
            s.bot.getInventory(InventoryType.CASH).addItemFromDB(egg);
            assertTrue(BotErrand.pet(s.bot));
            assertTrue(s.bot.getPetIndex(egg.getPet()) >= 0);
        }
    }

    private static int held(Character c) {
        int n = 0;
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            n += c.getInventory(t).list().stream().mapToInt(Item::getQuantity).sum();
        }
        return n;
    }
}
