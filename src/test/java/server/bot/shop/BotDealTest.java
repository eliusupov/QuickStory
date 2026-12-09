package server.bot.shop;

import server.bot.BotActs;
import server.bot.BotPackets;
import server.bot.BotSim;

import client.Character;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.OutPacket;
import net.packet.Packet;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A player invites a bot to trade, asks a price, makes an offer, pays and confirms: all through the real handler; item and mesos swap. */
class BotDealTest {
    private static final int STAR = 2070000;
    private static Executor was;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
    }

    @AfterAll
    static void done() {
        BotDeal.run = was;
    }

    private static void send(Character from, OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private static long botLines(Client player) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(player, Mockito.atLeast(0)).sendPacket(got.capture());
        return got.getAllValues().stream().filter(p -> new String(p.getBytes(), StandardCharsets.ISO_8859_1).contains("SimBot : ")).count();
    }

    @Test
    void invitePriceDealAndSwap() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(0, 215), new Point(50, 215))) {
            Character bot = s.bot;
            Character me = s.player(2, new Point(20, 215));
            Client mine = me.getClient();
            Mockito.when(mine.tryacquireClient()).thenReturn(true);
            Mockito.when(mine.getPlayer()).thenReturn(me);
            me.setLevel(50);
            me.gainMeso(1_000_000, false);
            bot.getInventory(InventoryType.USE).addItem(new Item(STAR, (short) 0, (short) 1));
            String name = server.ItemInformationProvider.getInstance().getName(STAR);
            int botMeso = bot.getMeso();

            send(me, BotActs.tradeCreate());
            send(me, BotActs.tradeInvite(bot.getId()));
            assertNotNull(bot.getTrade());
            assertTrue(bot.getTrade().isFullTrade(), "the bot accepted the invite");
            BotTrade.Talk talk = BotDeal.talkOf(bot);
            assertNotNull(talk);

            long before = botLines(mine);
            send(me, BotActs.tradeChat("how much for " + name));
            assertTrue(botLines(mine) > before, "he answers in trade chat");
            assertTrue(talk.ask > 0 && talk.bundle.size() == 1, "he quoted the item");

            send(me, BotActs.tradeChat("i offer 900000"));
            assertTrue(talk.done, "the offer closed the deal");
            assertEquals(1, bot.getTrade().getItems().size(), "the item is in his window");
            send(me, BotActs.tradeMeso(900_000));
            send(me, BotActs.tradeConfirm());

            assertNull(bot.getTrade());
            assertNull(me.getTrade());
            assertNotNull(me.getInventory(InventoryType.USE).findById(STAR), "the player got the item");
            assertNull(bot.getInventory(InventoryType.USE).findById(STAR));
            assertTrue(bot.getMeso() > botMeso, "the bot got the mesos");
        }
    }
}
