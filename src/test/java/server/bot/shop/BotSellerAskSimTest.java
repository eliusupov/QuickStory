package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import net.packet.Packet;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.bot.BotSim;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The owner's cases: he opens the window and asks the bot for an item the bot holds ("how much for maple claw?", "sell me the helmet you got for warrior"); the bot is the seller: a price and the item in the window. */
class BotSellerAskSimTest {
    private static final int TOWN = 100000000, CLAW = 1472030, LAMA_STAFF = 1382012;
    private static final int[] HELMETS = {1002097, 1002613, 1002014};
    private static Executor was;

    private BotSim s;
    private Character bot, me;

    @BeforeAll
    static void init() {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
        BotTradeChat.words = false;
        BotTradeText.words = false;
    }

    @AfterAll
    static void done() {
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
        BotTradeChat.words = true;
        BotTradeText.words = true;
        Bot.rng = null;
    }

    @BeforeEach
    void setUp() throws Exception {
        BotMarket.impl.set(BotMarket.BASIC);
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        s = new BotSim(TOWN, new Point(0, 274), new Point(50, 274));
        s.self.leader = null;
        bot = s.bot;
        bot.gainMeso(2_000_000, false);
        me = s.player(2, new Point(20, 274));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        Mockito.when(c.getChannel()).thenReturn(1);
        me.setName("StartRaz1");
        me.setLevel(31);
        me.gainMeso(5_000_000, false);
        Bot.rng = new java.util.Random(7);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (me.getTrade() != null) {
            send(me, BotActs.miniRoomExit());
        }
        s.close();
        BotDeal.clear();
        BotOrders.clear();
        BotTradeChat.clear();
        Bot.rng = null;
    }

    private static void send(Character from, net.packet.OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private void give(Character who, int id) {
        who.getInventory(InventoryType.EQUIP).addItem(ItemInformationProvider.getInstance().getEquipById(id));
    }

    private void tell(String text) {
        send(me, BotActs.tradeChat(text));
        ticks(4);
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) {
            BotDeal.owns(s.self, s.map, bot.getPosition(), BotClock.now());
            BotClock.advance(BotDeal.STEP_MS);
        }
    }

    private void open() {
        send(me, BotActs.tradeCreate());
        send(me, BotActs.tradeInvite(bot.getId()));
        ticks(3);
        assertTrue(me.getTrade() != null && me.getTrade().isFullTrade(), "the window is open");
    }

    private List<String> lines() {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        List<String> out = new ArrayList<>();
        for (Packet p : got.getAllValues()) {
            byte[] b = p.getBytes();
            int op = (b[0] & 0xFF) | (b[1] & 0xFF) << 8;
            String w = new String(b, StandardCharsets.ISO_8859_1);
            int i = w.indexOf(" : ");
            if (op == SendOpcode.PLAYER_INTERACTION.getValue() && i >= 0 && !w.substring(0, i).endsWith("StartRaz1")) {
                out.add(w.substring(i + 3).split("[\\x00-\\x1f]")[0]);
            }
        }
        return out;
    }

    private boolean botPut(int... ids) {
        return bot.getTrade() != null && bot.getTrade().getItems().stream().anyMatch(it -> java.util.Arrays.stream(ids).anyMatch(id -> id == it.getItemId()));
    }

    @Test
    void howMuchForAnItemHeHoldsMakesHimTheSeller() {
        for (int i = 0; i < 5; i++) {
            give(bot, CLAW);
        }
        give(me, LAMA_STAFF);
        open();
        tell("hey");
        tell("how much for maple claw?");
        Item staff = me.getInventory(InventoryType.EQUIP).findById(LAMA_STAFF);
        send(me, BotActs.tradeItem(InventoryType.EQUIP, staff.getPosition(), (short) 1, 1));
        ticks(4);
        tell("show me");
        ticks(6);
        assertTrue(lines().stream().anyMatch(l -> BotDealIntent.mesosIn(l) > 0), "he named a price: " + lines());
        assertTrue(botPut(CLAW), "the claw is in his side of the window: " + lines());
        long asked = lines().stream().mapToLong(BotDealIntent::mesosIn).max().orElse(0);
        assertTrue(asked < 400_000, "a sane price for a level-30 claw, not 850k: " + lines());
    }

    @Test
    void sellMeTheHelmetForWarriorMakesHimTheSeller() {
        for (int id : HELMETS) {
            give(bot, id);
        }
        open();
        tell("sell me the hellment you got for warrior");
        tell("show me item first");
        ticks(6);
        assertTrue(lines().stream().noneMatch(l -> l.contains("dont have")), "he has helmets: " + lines());
        assertTrue(lines().stream().noneMatch(l -> l.contains("put it in")), "he is not the buyer: " + lines());
        assertTrue(botPut(HELMETS), "a helmet is in his side of the window: " + lines());
        assertTrue(lines().stream().noneMatch(l -> l.contains("go first") || l.contains("trust")), "showing in a window is safe, no scam talk: " + lines());
    }
}
