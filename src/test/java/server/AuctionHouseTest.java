package server;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import io.netty.buffer.Unpooled;
import net.packet.ByteBufInPacket;
import net.server.channel.handlers.MTSHandler;
import net.server.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.bot.BotSim;
import server.maps.HiredMerchant;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;
import tools.PacketCreator;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The MTS as a meso auction house over the world's open stalls: listed, bought from afar, paid like an in-person buy. */
@Tag("sim")
class AuctionHouseTest {
    private static final int SCROLL = 2040000, OTHER_SCROLL = 2040001, SWORD = 1302000, TOPWEAR_LUK = 2040436;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static Character player(BotSim s, int id, int meso) throws Exception {
        Character ch = s.player(id, new Point(0, 0));
        Mockito.when(ch.getClient().getPlayer()).thenReturn(ch);
        ch.gainMeso(meso - ch.getMeso(), false);
        return ch;
    }

    private static int idOf(List<AuctionHouse.Listing> l, int itemId) {
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).item().getItem().getItemId() == itemId) {
                return i + 1;
            }
        }
        throw new AssertionError(itemId + " not listed in " + l);
    }

    @Test
    void listsOpenStallsAndBuysFromAfarLikeInPerson() throws Exception {
        try (BotSim s = new BotSim(true, 910000001, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Character seller = player(s, 9101, 0);
            PlayerShop shop = new PlayerShop(seller, "s", 5140000);
            shop.addItem(new PlayerShopItem(new Item(SCROLL, (short) 0, (short) 1), (short) 1, 30_000));
            shop.addItem(new PlayerShopItem(ItemInformationProvider.getInstance().getEquipById(SWORD), (short) 1, 60_000));
            seller.setPlayerShop(shop);
            shop.setOpen(true);

            Character merchantOwner = player(s, 9102, 0);
            HiredMerchant hm = new HiredMerchant(merchantOwner, "m", 5030000);
            hm.addItem(new PlayerShopItem(new Item(OTHER_SCROLL, (short) 0, (short) 1), (short) 2, 20_000));
            hm.setOpen(true);
            net.server.PlayerStorage online = new net.server.PlayerStorage();
            online.addPlayer(merchantOwner);
            Mockito.when(net.server.Server.getInstance().getWorld(merchantOwner.getWorld()).getPlayerStorage()).thenReturn(online);

            World w = Mockito.mock(World.class);
            Mockito.when(w.getActivePlayerShops()).thenReturn(List.of(shop));
            Mockito.when(w.getActiveMerchants()).thenReturn(List.of(hm));

            assertEquals(3, AuctionHouse.listings(w, 0, null, null).size());
            assertEquals(1, AuctionHouse.listings(w, InventoryType.EQUIP.getType(), null, null).size(), "equip tab: the sword only");
            assertEquals(1, AuctionHouse.listings(w, 0, null, "Player9102").size(), "by seller");

            Character buyer = player(s, 9103, 200_000);
            List<AuctionHouse.Listing> seen = AuctionHouse.listings(w, 0, null, null);
            AuctionHouse.snapshot(buyer, seen);

            assertTrue(AuctionHouse.buy(buyer.getClient(), idOf(seen, SCROLL)));
            assertEquals(170_000, buyer.getMeso());
            assertEquals(30_000 - server.Trade.getFee(30_000), seller.getMeso(), "owner paid as in person");
            assertEquals(1, buyer.getInventory(InventoryType.USE).countById(SCROLL));
            assertFalse(AuctionHouse.buy(buyer.getClient(), idOf(seen, SCROLL)), "sold out listing");
            assertEquals(170_000, buyer.getMeso());

            assertTrue(AuctionHouse.buy(buyer.getClient(), idOf(seen, OTHER_SCROLL)), "one bundle from the merchant");
            assertEquals(150_000, buyer.getMeso());
            assertEquals(1, buyer.getInventory(InventoryType.USE).countById(OTHER_SCROLL));
            assertEquals(1, hm.getItems().get(0).getBundles(), "a bundle left");
            assertEquals(20_000 - server.Trade.getFee(20_000), merchantOwner.getMerchantMeso(), "Fredrick holds the merchant's take");
            assertEquals(2, AuctionHouse.listings(w, 0, null, null).size(), "the sold scroll is gone, the sword and the bundle left");

            List<AuctionHouse.Listing> own = AuctionHouse.listings(w, 0, null, null);
            AuctionHouse.snapshot(seller, own);
            seller.gainMeso(100_000, false);
            int before = seller.getMeso();
            assertFalse(AuctionHouse.buy(seller.getClient(), idOf(own, SWORD)), "no buying your own item");
            assertEquals(before, seller.getMeso());
        }
    }

    /** The owner's recorded clicks (logs/client-truth.log, 2026-12-12..28): what the client asks for is what it gets, whatever was open before. */
    @Test
    void recordedClicksNeverLoseListings() throws Exception {
        try (BotSim s = new BotSim(true, 910000001, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40)) {
            Character seller = player(s, 9111, 0);
            PlayerShop shop = new PlayerShop(seller, "s", 5140001);
            for (int i = 0; i < 20; i++) {
                shop.addItem(new PlayerShopItem(ItemInformationProvider.getInstance().getEquipById(SWORD), (short) 1, 60_000 + i));
            }
            shop.addItem(new PlayerShopItem(new Item(TOPWEAR_LUK, (short) 0, (short) 1), (short) 1, 30_000));
            shop.setOpen(true);
            World w = seller.getWorldServer();
            Mockito.when(w.getActivePlayerShops()).thenReturn(List.of(shop));
            Mockito.when(w.getActiveMerchants()).thenReturn(List.of());

            Character buyer = player(s, 9112, 0);
            CashShop open = Mockito.mock(CashShop.class);
            Mockito.when(open.isOpened()).thenReturn(true);
            java.lang.reflect.Field f = Character.class.getDeclaredField("cashshop");
            f.setAccessible(true);
            f.set(buyer, open);
            try (MockedStatic<PacketCreator> out = Mockito.mockStatic(PacketCreator.class, Mockito.CALLS_REAL_METHODS)) {
                click(buyer, "050100000000000000010000000100000000000000"); // page 2 of everything
                shown(out, 5, 0, 1, 2);
                click(buyer, "06010000000000000000000000010000000B00746F7077656172206C756B"); // search "topwear luk" from page 2
                shown(out, 1, 0, 0, 1);
                click(buyer, "050100000000000000000000000101010000000000"); // back to everything
                shown(out, 16, 0, 0, 2);
            }
        }
    }

    private static void click(Character c, String hex) {
        new MTSHandler().handlePacket(new ByteBufInPacket(Unpooled.wrappedBuffer(java.util.HexFormat.of().parseHex(hex))), c.getClient());
    }

    private static void shown(MockedStatic<PacketCreator> out, int rows, int type, int page, int pages) {
        out.verify(() -> PacketCreator.sendMTS(Mockito.argThat(l -> l != null && l.size() == rows), Mockito.eq(1), Mockito.eq(type), Mockito.eq(page), Mockito.eq(pages)));
        out.clearInvocations();
    }
}
