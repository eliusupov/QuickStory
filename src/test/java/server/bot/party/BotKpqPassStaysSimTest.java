package server.bot.party;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Stage 5: the passes the bots drop for the leader stay on the ground for him; no bot takes them back. */
@Tag("sim")
class BotKpqPassStaysSimTest {
    private static final int STAGE5 = 103000804;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static List<MapItem> passes(BotSim s) {
        return s.map.getMapObjects().stream().filter(o -> o.getType() == MapObjectType.ITEM && o instanceof MapItem it && it.getItemId() == BotKpq.PASS)
                .map(o -> (MapItem) o).toList();
    }

    @Test
    void passesDroppedForTheLeaderAreLeftForHim() throws Exception {
        try (BotSim s = new BotSim(true, STAGE5, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 30)) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            s.bot.setMapTransitionComplete();
            Point ground = new Point(s.map.getPortal("st00").getPosition());
            s.bot.setPosition(ground);
            Character lead = BotKpqTest.lead(s, new Point(ground.x + 100, ground.y));
            s.self.lead(lead);
            Bot second = s.addBot(54, "SimWarrior", new Point(ground.x + 20, ground.y), Job.WARRIOR, 30);
            second.lead(lead);
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            for (Bot b : List.of(s.self, second)) {
                b.bot.setEventInstance(eim);
                b.bot.setMapTransitionComplete();
                b.bot.getInventory(InventoryType.ETC).addItem(new Item(BotKpq.PASS, (short) 0, (short) 5)); // the ten Cloto asks for between them: they hand over only a full count
            }
            assertTrue(s.run(60_000, () -> s.bot.getItemQuantity(BotKpq.PASS, false) == 0 && second.bot.getItemQuantity(BotKpq.PASS, false) == 0), "both bots drop their pass " + s.tickErrors);
            assertEquals(2, passes(s).size());
            s.run(60_000, () -> false);
            assertTrue(passes(s).stream().noneMatch(MapItem::isPickedUp), "the bots took a pass back " + s.tickErrors);
            assertEquals(0, s.bot.getItemQuantity(BotKpq.PASS, false) + second.bot.getItemQuantity(BotKpq.PASS, false));
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** The leader's kill drops a coupon and an equip beside the bot: the PQ item is his to take, the player's equip is not. */
    @Test
    void botsTakeThePqCouponNotThePlayersEquip() throws Exception {
        try (BotSim s = new BotSim(false, 103000800, new Point(100, -341), new Point(100, -341), Job.WARRIOR, 24)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            s.bot.setMapTransitionComplete();
            Character lead = BotKpqTest.lead(s, new Point(100, -341));
            s.self.lead(lead);
            java.util.Map<Integer, Integer> grid = new java.util.HashMap<>(java.util.Map.of(s.bot.getId(), 7));
            EventInstanceManager eim = Mockito.mock(EventInstanceManager.class);
            Mockito.when(eim.gridCheck(Mockito.any())).thenAnswer(i -> grid.getOrDefault(i.<Character>getArgument(0).getId(), -1));
            Mockito.when(eim.isEventLeader(Mockito.any())).thenAnswer(i -> i.getArgument(0) == lead);
            s.bot.setEventInstance(eim);
            lead.setEventInstance(eim);
            net.server.world.Party party = new net.server.world.Party(1, new net.server.world.PartyCharacter(lead));
            party.addMember(new net.server.world.PartyCharacter(s.bot));
            lead.setParty(party);
            s.bot.setParty(party);
            server.life.Monster mob = server.life.LifeFactory.getMonster(9300001);
            s.map.spawnItemDrop(mob, lead, new Item(1302000, (short) 0, (short) 1), new Point(90, -341), (byte) 0, false);
            s.map.spawnItemDrop(mob, lead, new Item(BotKpq.COUPON, (short) 0, (short) 1), new Point(-20, -341), (byte) 0, false);
            List<MapItem> drops = s.map.getMapObjects().stream().filter(o -> o instanceof MapItem).map(o -> (MapItem) o).toList();
            MapItem equip = drops.stream().filter(d -> d.getItemId() == 1302000).findFirst().orElseThrow();
            MapItem coupon = drops.stream().filter(d -> d.getItemId() == BotKpq.COUPON).findFirst().orElseThrow();
            assertTrue(server.bot.fight.BotLoot.belongsToPlayer(s.map, s.bot, equip));
            assertFalse(server.bot.fight.BotLoot.belongsToPlayer(s.map, s.bot, coupon));
            Character mate = s.player(8, new Point(-200, -341)); // owner: a player who is not the leader keeps his own kills' coupons until he has his pass
            BotSim.setField(mate, "client", lead.getClient());
            mate.setEventInstance(eim);
            s.map.spawnItemDrop(mob, mate, new Item(BotKpq.COUPON, (short) 0, (short) 1), new Point(-60, -341), (byte) 0, false);
            MapItem his = s.map.getMapObjects().stream().filter(o -> o instanceof MapItem m && m != coupon && m.getItemId() == BotKpq.COUPON).map(o -> (MapItem) o).findFirst().orElseThrow();
            assertTrue(server.bot.fight.BotLoot.belongsToPlayer(s.map, s.bot, his), "his kill, no pass yet");
            assertTrue(s.run(20_000, coupon::isPickedUp), "the coupon is taken " + s.tickErrors);
            assertFalse(his.isPickedUp(), "the bot took the player's coupon before his pass");
            mate.getInventory(client.inventory.InventoryType.ETC).addItem(new Item(BotKpq.PASS, (short) 0, (short) 1));
            assertFalse(server.bot.fight.BotLoot.belongsToPlayer(s.map, s.bot, his), "he has his pass: the coupon is the party's");
            s.run(10_000, () -> false);
            assertFalse(equip.isPickedUp(), "the player's equip was taken");
        }
    }
}
