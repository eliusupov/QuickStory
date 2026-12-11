package server.bot.party;

import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotSim;
import server.bot.move.BotNav;

import client.Character;
import client.Job;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.maps.MapItem;
import server.maps.MapObject;

import java.awt.Point;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kerning PQ stage 1 from the start: the leader (a real player) and three low-level bots enter at the stage's spawn; every bot asks Cloto, hunts its coupons from the real Ligators, gets its pass and hands it to the leader. */
@Tag("sim")
class BotKpqRunSimTest {
    private static final int STAGE1 = 103000800;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @org.junit.jupiter.api.BeforeEach
    void freshRoutes() {
        server.bot.move.BotRouteLearn.reset(); // what the other tests' bots learned about the hops is not this test's
    }

    /** Gear like a live bot's: the sim's seed buys from every shop, the GM shop too, and its Wizet hat (+999 all stats, +200 defense and avoid) makes the Ligators miss; and potions. */
    static void liveGear(Character c) {
        for (client.inventory.Item it : new java.util.ArrayList<>(c.getInventory(client.inventory.InventoryType.EQUIPPED).list())) {
            if (it.getItemId() == 1002140) {
                c.getInventory(client.inventory.InventoryType.EQUIPPED).removeSlot(it.getPosition());
                c.equipChanged();
            }
        }
        for (int i = 0; i < 20; i++) { // live bots carry stacks of red and blue potions (bots 2035, 2474, 3008: 1,500-2,900 each)
            c.getInventory(client.inventory.InventoryType.USE).addItem(new client.inventory.Item(2000000, (short) 0, (short) 100));
            c.getInventory(client.inventory.InventoryType.USE).addItem(new client.inventory.Item(2000002, (short) 0, (short) 100)); // the shop's best HP potion, what a bot with the mesos buys
            c.getInventory(client.inventory.InventoryType.USE).addItem(new client.inventory.Item(2000003, (short) 0, (short) 100));
        }
    }

    /** The passes the bots dropped within the leader's pick-up reach. */
    static int passesAtLeader(BotSim s, Character lead) {
        int n = 0;
        for (MapObject o : s.map.getMapObjects()) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.getItemId() == BotKpq.PASS && it.isPlayerDrop()
                    && Math.abs(it.getPosition().x - lead.getPosition().x) <= 30 && Math.abs(it.getPosition().y - lead.getPosition().y) <= 60) {
                n += it.getItem().getQuantity();
            }
        }
        return n;
    }
}
