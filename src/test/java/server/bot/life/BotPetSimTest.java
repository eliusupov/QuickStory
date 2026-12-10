package server.bot.life;

import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.CashShop;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot with NX buys a pet, magnet and pouch at the cash shop, wears them, summons the pet, and the pet fetches his drops through the real pet-loot handler. */
@Tag("sim")
class BotPetSimTest {
    private static final int HENESYS = 100000000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void botWithNxOwnsASummonedPetThatLoots() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            CashShop.CashItemFactory.loadAllCashItems();
            BotSim.setField(s.bot, "cashshop", new CashShop(1, s.bot.getId(), 0));
            s.bot.getCashShop().gainCash(CashShop.NX_CREDIT, 60_000); // enough for a look-first or store-first bot to reach the pet gear
            Bot.rng = new Random(5);
            try {
                s.stepMs = 250;
                long petFirst = java.util.stream.LongStream.iterate(0, x -> x + 1).filter(x -> BotLook.Taste.of(x).spender() == BotStyle.Spender.PET).findFirst().orElseThrow();
                Item egg = BotLook.buy(s.bot, BotLook.nextBuy(60_000, java.util.Set.of(), 40, 0, petFirst));
                egg.getPet().setName("Pet"); // the mocked database returns no row for the new pet
                egg.getPet().setFullness(100);
                assertTrue(s.run(40 * 60_000, () -> s.bot.isEquippedItemPouch() && s.bot.isEquippedMesoMagnet() && s.bot.getPet(0) != null), "pet and its loot items within 40 sim minutes");
                int nx = s.bot.getCashShop().getCash(CashShop.NX_CREDIT);
                assertTrue(nx < 60_000, "spent: " + nx);
                assertTrue(s.bot.getPet(0).isSummoned());
                assertEquals(-122, s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -122).getPosition());

                Item potion = new Item(2000000, (short) 0, (short) 1);
                Point at = new Point(s.bot.getPosition().x + 30, s.bot.getPosition().y);
                s.map.spawnItemDrop(s.bot, s.bot, potion, at, (byte) 0, false);
                s.map.spawnMesoDrop(500, at, s.bot, s.bot, false, (byte) 0, (short) 0);
                for (MapObject o : s.map.getMapObjectsInRange(at, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
                    ((MapItem) o).setDropTime(BotClock.now());
                }
                s.botClient.got.clear();
                int before = s.bot.getMeso();
                assertTrue(s.run(10_000, () -> s.self.stats.items == 1 && s.self.stats.mesos == 500), "the pet took the drop and the mesos");
                assertEquals(before + 500, s.bot.getMeso());
                assertNotNull(s.bot.getInventory(InventoryType.USE).findById(2000000));
                assertTrue(s.botClient.got.stream().anyMatch(p -> BotSim.opcode(p) == SendOpcode.REMOVE_ITEM_FROM_MAP.getValue() && p[2] == 5), "pet pick-up animation");
                assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw " + s.tickErrors);
            } finally {
                Bot.rng = null;
            }
        }
    }
}
