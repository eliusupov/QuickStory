package server.bot.life;

import client.Character;
import client.Job;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.Packet;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.CashShop;
import server.CashShop.CashItemFactory;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.life.BotMegaphone.Kind;
import server.bot.life.BotMegaphone.Purpose;
import server.bot.life.BotMegaphone.Shout;
import server.bot.shop.BotMarket;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A megaphone is bought with earned NX and used through the cash item handler; the item megaphone carries the item. */
@Tag("sim")
class BotMegaphoneSimTest {
    private static final int HENESYS = 100000000;
    private static final int GLOVES = 1082002;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static int nx(Character c) {
        return c.getCashShop().getCash(CashShop.NX_CREDIT);
    }

    private static List<byte[]> world(BotSim s) throws Exception {
        Server srv = Server.getInstance();
        Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
        List<byte[]> heard = new ArrayList<>();
        Mockito.doAnswer(i -> heard.add(((Packet) i.getArgument(1)).getBytes())).when(srv).broadcastMessage(Mockito.anyInt(), Mockito.any(Packet.class));
        CashItemFactory.loadAllCashItems();
        BotSim.setField(s.bot, "cashshop", new CashShop(1, s.bot.getId(), 0));
        return heard;
    }

    private static boolean has(byte[] p, int id) {
        for (int i = 0; i + 4 <= p.length; i++) {
            if ((p[i] & 0xFF) == (id & 0xFF) && (p[i + 1] & 0xFF) == (id >> 8 & 0xFF) && (p[i + 2] & 0xFF) == (id >> 16 & 0xFF) && (p[i + 3] & 0xFF) == (id >> 24 & 0xFF)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void aMegaphoneIsBoughtWithEarnedNxAndRefusedWithoutIt() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            world(s);
            int price = CashItemFactory.getItem(BotLook.snFor(Kind.SUPER.id, Integer.MAX_VALUE)).getPrice();
            assertNull(BotMegaphone.stock(s.bot, Kind.SUPER), "no NX, no megaphone");
            s.bot.getCashShop().gainCash(CashShop.NX_CREDIT, price - 1);
            assertNull(BotMegaphone.stock(s.bot, Kind.SUPER), "one NX short: refused");
            assertEquals(price - 1, nx(s.bot));
            assertEquals(0, s.bot.getItemQuantity(Kind.SUPER.id, false));
            s.bot.getCashShop().gainCash(CashShop.NX_CREDIT, 1);
            assertNotNull(BotMegaphone.stock(s.bot, Kind.SUPER));
            assertEquals(0, nx(s.bot), "exactly the shop's price");
            assertEquals(1, s.bot.getItemQuantity(Kind.SUPER.id, false));
            assertNotNull(BotMegaphone.stock(s.bot, Kind.SUPER));
            assertEquals(0, nx(s.bot), "one he holds is not bought again");
        }
    }

    @Test
    void everyKindGoesThroughTheHandlerAndTheItemMegaphoneCarriesTheItem() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            List<byte[]> heard = world(s);
            s.bot.getCashShop().gainCash(CashShop.NX_CREDIT, 50_000);
            Equip glove = new Equip(GLOVES, (short) 5);
            s.bot.getInventory(InventoryType.EQUIP).addItemFromDB(glove);
            Random r = new Random(1);
            for (Kind k : Kind.values()) {
                BotClock.advance(5000);
                int before = nx(s.bot);
                Shout sh = new Shout(k, Purpose.JOKE, k == Kind.TRIPLE ? List.of("a", "b", "c") : List.of("hello world"), k == Kind.ITEM ? glove : null);
                int n = heard.size();
                assertTrue(BotMegaphone.use(s.bot, sh), k.toString());
                assertEquals(k.world() ? n + 1 : n, heard.size(), k + (k.world() ? " reaches the whole world" : " goes to the channel"));
                assertTrue(nx(s.bot) < before, "bought with NX");
                assertEquals(0, s.bot.getItemQuantity(k.id, false), "and used up");
                if (k == Kind.ITEM) {
                    assertTrue(has(heard.get(n), GLOVES), "the item is in the packet");
                } else if (k.world()) {
                    assertTrue(!has(heard.get(n), GLOVES));
                }
            }
            assertEquals(Kind.values().length - 1, heard.size(), "all but the regular one reach the world");
        }
    }

    @Test
    void aMessageThatFitsOneLineIsOneMegaphoneAndATripleIsOnlyForWhatNeedsIt() throws Exception {
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            List<byte[]> heard = world(s);
            s.bot.getCashShop().gainCash(CashShop.NX_CREDIT, 50_000);
            int singles = 0, triples = 0;
            for (int seed = 0; seed < 400; seed++) {
                Shout sh = BotMegaphone.plan(s.bot, Purpose.DRAMA, Kind.TRIPLE, 0, new Random(seed));
                boolean one = sh.lines().size() == 1;
                assertEquals(one, sh.kind() != Kind.TRIPLE, sh.toString());
                if (one) {
                    singles++;
                    assertTrue(sh.lines().get(0).length() <= BotMegaphone.MAX_CHARS, sh.toString());
                } else {
                    triples++;
                    assertTrue(sh.lines().size() <= 3 && String.join(", ", sh.lines()).length() > BotMegaphone.MAX_CHARS - 4, "needs the lines: " + sh);
                }
                if (seed == 0) {
                    int n = heard.size();
                    BotClock.advance(5000);
                    assertTrue(BotMegaphone.use(s.bot, sh));
                    assertEquals(n + 1, heard.size(), "one use, one megaphone");
                    assertEquals(0, s.bot.getItemQuantity(sh.kind().id, false));
                }
            }
            assertTrue(singles > 0 && triples > 0, singles + " one-liners, " + triples + " triples");
        }
    }

    @Test
    void onlyAHighEndItemIsAdvertised() throws Exception {
        BotMarket market = Mockito.mock(BotMarket.class);
        BotMarket was = BotMarket.impl.getAndSet(market);
        java.util.function.Predicate<Item> real = BotMegaphone.highEnd;
        try (BotSim s = new BotSim(true, HENESYS, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            world(s);
            Equip plain = new Equip(GLOVES, (short) 5), godly = new Equip(1082003, (short) 6);
            s.bot.getInventory(InventoryType.EQUIP).addItemFromDB(plain);
            s.bot.getInventory(InventoryType.EQUIP).addItemFromDB(godly);
            Mockito.when(market.sells(s.bot)).thenReturn(List.of(new BotMarket.Offer(plain, 1, 90_000, 80_000), new BotMarket.Offer(godly, 1, 50_000_000, 40_000_000)));
            BotMegaphone.highEnd = it -> it == godly;
            Shout sh = BotMegaphone.plan(s.bot, Purpose.SELL, Kind.ITEM, 0, new Random(1));
            assertNotNull(sh);
            assertEquals(godly, sh.item(), "the one over the threshold");
            assertEquals(Kind.ITEM, sh.kind());
            BotMegaphone.highEnd = it -> false;
            assertNull(BotMegaphone.plan(s.bot, Purpose.SELL, Kind.ITEM, 0, new Random(1)), "nothing under the threshold gets a megaphone");
        } finally {
            BotMegaphone.highEnd = real;
            BotMarket.impl.set(was);
        }
    }
}
