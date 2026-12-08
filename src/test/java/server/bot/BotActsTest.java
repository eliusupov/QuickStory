package server.bot;

import client.Character;
import client.Client;
import client.autoban.AutobanManager;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.Pet;
import client.inventory.manipulator.InventoryManipulator;
import client.processor.action.SpawnPetProcessor;
import net.packet.InPacket;
import net.packet.OutPacket;
import net.server.Server;
import net.server.channel.handlers.CancelChairHandler;
import net.server.channel.handlers.FaceExpressionHandler;
import net.server.channel.handlers.ItemMoveHandler;
import net.server.channel.handlers.MovePetHandler;
import net.server.channel.handlers.NPCShopHandler;
import net.server.channel.handlers.PetFoodHandler;
import net.server.channel.handlers.PetLootHandler;
import net.server.channel.handlers.PlayerInteractionHandler;
import net.server.channel.handlers.SpawnPetHandler;
import net.server.channel.handlers.UseChairHandler;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.Shop;
import server.Trade;
import server.maps.MapItem;
import server.maps.MapleMap;
import server.maps.PlayerShop;
import tools.HexTool;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Each builder's packet through the server's real handler: every byte read (or only the bytes the handler is known to ignore left), right call, right values. */
class BotActsTest {
    private final Client c = mock(Client.class);
    private final Character chr = mock(Character.class);
    private final MapleMap map = mock(MapleMap.class);

    BotActsTest() {
        when(c.getPlayer()).thenReturn(chr);
        when(c.tryacquireClient()).thenReturn(true);
        when(chr.getMap()).thenReturn(map);
        when(chr.getAutobanManager()).thenReturn(mock(AutobanManager.class));
    }

    private static InPacket in(OutPacket o) {
        return BotPackets.in(o);
    }

    private static String hex(OutPacket o) {
        return HexTool.toHexString(o.getBytes()).replace(" ", "");
    }

    @Test
    void itemMove() {
        Server server = mock(Server.class);
        when(server.getCurrentTime()).thenReturn(1_000_000L);
        try (MockedStatic<InventoryManipulator> m = Mockito.mockStatic(InventoryManipulator.class);
             MockedStatic<Server> s = Mockito.mockStatic(Server.class)) {
            s.when(Server::getInstance).thenReturn(server);
            InPacket p = in(BotActs.equip(1, (short) 3, (short) -5, true));
            new ItemMoveHandler().handlePacket(p, c);
            assertEquals(0, p.available());
            m.verify(() -> InventoryManipulator.equip(c, (short) 3, (short) -105));

            new ItemMoveHandler().handlePacket(in(BotActs.unequip(1, (short) -5, (short) 4)), c);
            m.verify(() -> InventoryManipulator.unequip(c, (short) -5, (short) 4));

            new ItemMoveHandler().handlePacket(in(BotActs.move(1, InventoryType.USE, (short) 1, (short) 2)), c);
            m.verify(() -> InventoryManipulator.move(c, InventoryType.USE, (short) 1, (short) 2));

            new ItemMoveHandler().handlePacket(in(BotActs.drop(1, InventoryType.ETC, (short) 6, (short) 9)), c);
            m.verify(() -> InventoryManipulator.drop(c, InventoryType.ETC, (short) 6, (short) 9));
        }
    }

    @Test
    void scrollLayout() { // ScrollHandler cannot run without the item database; same read order as its first lines
        InPacket p = in(BotActs.scroll(1, (short) 7, (short) -11, true));
        p.readInt();
        assertEquals(7, p.readShort());
        assertEquals(-11, p.readShort());
        assertEquals(2, (byte) p.readShort() & 2);
        assertEquals(0, p.available());
    }

    @Test
    void npcShop() {
        Shop shop = mock(Shop.class);
        when(chr.getShop()).thenReturn(shop);
        assertEquals("000A00E06E1F00E80302000000", hex(BotActs.shopBuy((short) 10, 0x1F6EE0, (short) 1000)));

        InPacket p = in(BotActs.shopBuy((short) 10, 2059000, (short) 5));
        new NPCShopHandler().handlePacket(p, c);
        assertEquals(4, p.available()); // the client's trailing int, ignored
        verify(shop).buy(c, (short) 10, 2059000, (short) 5);

        new NPCShopHandler().handlePacket(in(BotActs.shopSell((short) 2, 4000000, (short) 3)), c);
        verify(shop).sell(c, InventoryType.ETC, (short) 2, (short) 3);

        new NPCShopHandler().handlePacket(in(BotActs.shopRecharge((short) 4)), c);
        verify(shop).recharge(c, (byte) 4);

        assertEquals("03", hex(BotActs.shopLeave()));
        new NPCShopHandler().handlePacket(in(BotActs.shopLeave()), c);
        verify(chr).setShop(null);
    }

    @Test
    void trade() {
        Character other = mock(Character.class);
        when(other.getId()).thenReturn(77);
        when(chr.getId()).thenReturn(5);
        when(map.getCharacterById(77)).thenReturn(other);
        Trade trade = mock(Trade.class);
        try (MockedStatic<Trade> t = Mockito.mockStatic(Trade.class)) {
            InPacket p = in(BotActs.tradeInvite(77));
            new PlayerInteractionHandler().handlePacket(p, c);
            assertEquals(0, p.available());
            t.verify(() -> Trade.inviteTrade(chr, other));

            new PlayerInteractionHandler().handlePacket(in(BotActs.tradeDecline()), c);
            t.verify(() -> Trade.declineTrade(chr));

            new PlayerInteractionHandler().handlePacket(in(BotActs.tradeConfirm()), c);
            t.verify(() -> Trade.completeTrade(chr));

            when(chr.getTrade()).thenReturn(trade);
            p = in(BotActs.tradeMeso(12345));
            new PlayerInteractionHandler().handlePacket(p, c);
            assertEquals(0, p.available());
            verify(trade).setMeso(12345);

            new PlayerInteractionHandler().handlePacket(in(BotActs.tradeChat("hi")), c);
            verify(trade).chat("hi");

            new PlayerInteractionHandler().handlePacket(in(BotActs.miniRoomExit()), c);
            t.verify(() -> Trade.cancelTrade(chr, Trade.TradeResult.PARTNER_CANCEL));
        }
    }

    @Test
    void playerShop() {
        PlayerShop shop = mock(PlayerShop.class);
        when(map.getMapObject(1234)).thenReturn(shop);
        InPacket p = in(BotActs.shopVisit(1234));
        new PlayerInteractionHandler().handlePacket(p, c);
        assertEquals(0, p.available());
        verify(shop).visitShop(chr);

        when(chr.getPlayerShop()).thenReturn(shop);
        when(shop.isVisitor(chr)).thenReturn(true);
        p = in(BotActs.shopBuyItem(3, (short) 2));
        new PlayerInteractionHandler().handlePacket(p, c);
        assertEquals(0, p.available());
        verify(shop).buy(c, 3, (short) 2);
    }

    @Test
    void shopCreateAndAddItemLayout() {
        InPacket p = in(BotActs.shopCreate("hello", 5140000));
        assertEquals(0, p.readByte());
        assertEquals(4, p.readByte());
        assertEquals("hello", p.readString());
        p.skip(3);
        assertEquals(5140000, p.readInt());
        assertEquals(0, p.available());

        p = in(BotActs.shopAddItem(InventoryType.USE, (short) 2, (short) 3, (short) 10, 5000));
        assertEquals(0x16, p.readByte());
        assertEquals(InventoryType.USE.getType(), p.readByte());
        assertEquals(2, p.readShort());
        assertEquals(3, p.readShort());
        assertEquals(10, p.readShort());
        assertEquals(5000, p.readInt());
        assertEquals(0, p.available());
    }

    @Test
    void chairsAndEmote() {
        Inventory setup = mock(Inventory.class);
        when(setup.findById(3010000)).thenReturn(mock(Item.class));
        when(chr.getInventory(InventoryType.SETUP)).thenReturn(setup);
        InPacket p = in(BotActs.useChair(3010000));
        new UseChairHandler().handlePacket(p, c);
        assertEquals(0, p.available());
        verify(chr).sitChair(3010000);

        when(map.getSeats()).thenReturn(3);
        new CancelChairHandler().handlePacket(in(BotActs.cancelChair(-1)), c);
        verify(chr).sitChair(-1);
        new CancelChairHandler().handlePacket(in(BotActs.cancelChair(2)), c);
        verify(chr).sitChair(2);

        when(chr.isLoggedinWorld()).thenReturn(true);
        p = in(BotActs.emote(3));
        new FaceExpressionHandler().handlePacket(p, c);
        assertEquals(0, p.available());
        verify(chr).changeFaceExpression(3);
    }

    @Test
    void spawnPet() {
        try (MockedStatic<SpawnPetProcessor> m = Mockito.mockStatic(SpawnPetProcessor.class)) {
            InPacket p = in(BotActs.spawnPet(1, 5, true));
            new SpawnPetHandler().handlePacket(p, c);
            assertEquals(0, p.available());
            m.verify(() -> SpawnPetProcessor.processSpawnPet(c, (byte) 5, true));
        }
    }

    @Test
    void movePetMatchesRealHeaderAndMoves() {
        Pet pet = mock(Pet.class);
        when(chr.getPetIndex(26)).thenReturn((byte) 0);
        when(chr.getPet((byte) 0)).thenReturn(pet);
        when(chr.getId()).thenReturn(9);
        OutPacket o = BotActs.movePet(26, 0x01E9, (short) 0xFEB9, List.<int[]>of(new int[]{0, 0x01E9, (short) 0xFEBA, 0, 0x3C, 0, 6, 0x1E, 0}));
        // log sample (7 fragments, first 27 bytes): header + count + first fragment; count differs here (1 fragment)
        String real = "1A00000000000000E901B9FE0700E901BAFE00003C000000061E00";
        assertEquals(real.substring(0, 24), hex(o).substring(0, 24));
        assertEquals(real.substring(26), hex(o).substring(26, 26 + real.length() - 26));
        InPacket p = in(o);
        new MovePetHandler().handlePacket(p, c);
        assertEquals(9, p.available()); // client trailer, ignored
        verify(pet).updatePosition(any());
    }

    @Test
    void petLootMatchesRealSample() {
        Pet pet = mock(Pet.class);
        when(pet.isSummoned()).thenReturn(true);
        when(chr.getPetIndex(26)).thenReturn((byte) 0);
        when(chr.getPet((byte) 0)).thenReturn(pet);
        when(chr.isEquippedItemPouch()).thenReturn(true);
        MapItem item = mock(MapItem.class);
        when(item.getMeso()).thenReturn(0);
        when(item.getItem()).thenReturn(mock(Item.class));
        when(map.getMapObject(0x3B9ACA14)).thenReturn(item);
        OutPacket o = BotActs.petLoot(26, 1, 0x00E7A8B0, 0x01E2, 0x0023, 0x3B9ACA14, 0xA2913F1D);
        assertEquals("1A0000000000000001B0A8E700E201230014CA9A3B1D3F91A2000101", hex(o));
        InPacket p = in(o);
        new PetLootHandler().handlePacket(p, c);
        assertEquals(7, p.available()); // crc + 3 bytes, ignored
        verify(chr).pickupItem(item, 0);
    }

    @Test
    void petAutoPotMatchesRealSample() {
        OutPacket o = BotActs.petAutoPot(0x1A, 0x00E96F60, (short) 6, 2000003);
        assertEquals("1A0000000000000000606FE900060083841E00", hex(o));
        InPacket p = in(o); // PetAutoPotHandler needs the item database: same read order as its first lines
        assertEquals(0x1A, p.readByte());
        p.readLong();
        assertEquals(0x00E96F60, p.readInt());
        assertEquals(6, p.readShort());
        assertEquals(2000003, p.readInt());
        assertEquals(0, p.available());
    }

    @Test
    void petFood() {
        Pet pet = mock(Pet.class);
        Inventory use = mock(Inventory.class);
        Item food = mock(Item.class);
        when(food.getItemId()).thenReturn(2120000);
        when(food.getQuantity()).thenReturn((short) 5);
        when(use.getItem((short) 3)).thenReturn(food);
        when(chr.getInventory(InventoryType.USE)).thenReturn(use);
        when(chr.getNoPets()).thenReturn(1);
        when(chr.getPets()).thenReturn(new Pet[]{pet, null, null});
        when(chr.getPet((byte) 0)).thenReturn(pet);
        when(pet.getFullness()).thenReturn(50);
        Server server = mock(Server.class);
        when(server.getCurrentTime()).thenReturn(1_000_000L);
        try (MockedStatic<Server> s = Mockito.mockStatic(Server.class);
             MockedStatic<InventoryManipulator> m = Mockito.mockStatic(InventoryManipulator.class)) {
            s.when(Server::getInstance).thenReturn(server);
            InPacket p = in(BotActs.petFood(1, (short) 3, 2120000));
            new PetFoodHandler().handlePacket(p, c);
            assertEquals(0, p.available());
            m.verify(() -> InventoryManipulator.removeFromSlot(c, InventoryType.USE, (short) 3, (short) 1, false));
        }
    }
}
