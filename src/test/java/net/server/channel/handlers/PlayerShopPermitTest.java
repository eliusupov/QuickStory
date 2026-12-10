package net.server.channel.handlers;

import client.Character;
import client.Client;
import client.inventory.manipulator.InventoryManipulator;
import config.YamlConfig;
import net.packet.Packet;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.Trade;
import server.bot.BotActs;
import server.bot.BotPackets;
import server.maps.MapleMap;
import server.maps.PlayerShop;
import tools.PacketCreator;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

/** The store permit is reusable (as in GMS): opening a shop keeps it. A confirm on a trade that is gone does nothing. */
class PlayerShopPermitTest {
    @Test
    void permitIsKeptWhenTheShopOpens() {
        assertFalse(YamlConfig.config.server.USE_ERASE_PERMIT_ON_OPENSHOP);

        Client c = mock(Client.class);
        Character chr = mock(Character.class);
        MapleMap map = mock(MapleMap.class);
        when(c.getPlayer()).thenReturn(chr);
        when(c.tryacquireClient()).thenReturn(true);
        when(chr.getMap()).thenReturn(map);
        when(chr.getPosition()).thenReturn(new Point());
        when(chr.getId()).thenReturn(1);
        PlayerShop shop = new PlayerShop(chr, "title", 5140000);
        when(chr.getPlayerShop()).thenReturn(shop);

        try (MockedStatic<InventoryManipulator> im = Mockito.mockStatic(InventoryManipulator.class);
             MockedStatic<PacketCreator> pc = Mockito.mockStatic(PacketCreator.class, inv -> mock(Packet.class))) {
            new PlayerInteractionHandler().handlePacket(BotPackets.in(BotActs.shopOpen()), c);
            assertTrue(shop.isOpen());
            im.verify(() -> InventoryManipulator.removeById(any(), any(), anyInt(), anyInt(), anyBoolean(), anyBoolean()), never());
        }
    }

    @Test
    void confirmOnAGoneTradeDoesNothing() {
        Character none = mock(Character.class);
        assertDoesNotThrow(() -> Trade.completeTrade(none));

        Character alone = mock(Character.class);
        when(alone.getTrade()).thenReturn(new Trade((byte) 0, alone));
        assertDoesNotThrow(() -> Trade.completeTrade(alone));
    }
}
