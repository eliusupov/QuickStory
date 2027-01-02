package server.bot.party;

import client.Character;
import client.Job;
import constants.id.ItemId;
import constants.id.MapId;
import net.server.Server;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;
import server.CashShop;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotSim;

import java.awt.Point;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Owner's hard stop: no bot leaves a party quest, or a party in its lobby. */
@Tag("sim")
class BotPqHoldSimTest {
    private static final int KERNING = 103000000, STAGE1 = 103000800, LEAFRE = 240000000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static Character partyLead(BotSim s, Point at) throws Exception {
        Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
        Character lead = BotKpqTest.lead(s, at);
        BotKpqTest.online(lead);
        BotKpqTest.online(s.bot);
        Party party = new Party(1, new PartyCharacter(lead));
        party.addMember(new PartyCharacter(s.bot));
        lead.setParty(party);
        s.bot.setParty(party);
        s.self.lead(lead);
        s.bot.setMapTransitionComplete();
        return lead;
    }

    /** Live 2027-01-02: he joined a player's party by Lakelis and five seconds later warped off to the Free Market. */
    @Test
    void aTripEndsWhenHeIsInALobbyParty() throws Exception {
        try (BotSim s = new BotSim(true, KERNING, new Point(0, 0), new Point(0, 0), Job.ASSASSIN, 30)) {
            Point at = new Point(s.map.getPortal(0).getPosition());
            s.bot.setPosition(at);
            Character lead = partyLead(s, new Point(at.x + 50, at.y));
            s.self.solo.toTown(MapId.FM_ENTRANCE);
            s.run(3_000, () -> false);
            assertEquals(KERNING, s.bot.getMapId());
            assertFalse(s.self.travel.active(), "the trip is over");
            s.self.party.send(LEAFRE);
            s.run(100, () -> false);
            assertTrue(s.self.travel.active() || s.bot.getMapId() == LEAFRE, "a player's order from the lobby stands");
            assertSame(lead, s.self.leader());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void nothingTakesHimOutOfARun() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1, new Point(100, -341), new Point(100, -341), Job.ASSASSIN, 30)) {
            Character lead = partyLead(s, new Point(100, -341));
            EventInstanceManager eim = BotKpqTest.event(lead, Map.of(), List.of(s.bot));
            lead.setEventInstance(eim);
            s.bot.setEventInstance(eim);
            s.self.travel.to(KERNING);
            s.self.party.send(LEAFRE);
            s.self.follow.followMapChange(lead);
            Character mate = s.player(8, new Point(100, -341)); // another player still in the run
            BotSim.setField(mate, "client", lead.getClient());
            Mockito.when(Server.getInstance().getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(null);
            s.self.changeChannel(2);
            s.run(3_000, () -> false);
            assertEquals(STAGE1, s.bot.getMapId());
            assertSame(eim, s.bot.getEventInstance());
            assertFalse(s.self.travel.active());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** Owner: a mage Teleports no further than the client lets him. Ludi PQ's boss stage: the Ratz's ledge is 184 px up, his reach 150, and the client casts from a floor only. */
    @Test
    void noMageTeleportsOntoTheBossRatzsLedge() throws Exception {
        Point floor = new Point(595, 184), ledge = new Point(595, 0);
        try (BotSim s = new BotSim(true, 922010900, floor, floor, Job.IL_WIZARD, 50)) {
            s.bot.changeSkillLevel(client.SkillFactory.getSkill(2201002), (byte) 20, 20, -1);
            server.bot.move.BotNav nav = server.bot.move.BotNav.of(s.map);
            int here = nav.platformAt(floor), up = nav.platformAt(ledge);
            assertTrue(here >= 0 && up >= 0 && here != up && server.bot.move.BotSkillMove.teleportRange(s.bot) == 150);
            assertTrue(!BotLpqReach.can(s.self, s.map, here, up), "a way up no client has");
        }
    }

    /** Everyone who may wait in a lobby has a spot of his own there: without one he never calls out. */
    @Test
    void everyLobbyHasRoomForAll() throws Exception {
        try (BotSim s = new BotSim(true, KERNING, new Point(0, 0), new Point(0, 0), Job.ASSASSIN, 30)) {
            for (BotKpq.Pq pq : BotKpq.lobbies()) {
                java.util.Set<Point> spots = new java.util.HashSet<>();
                List<BotKpq.Lobby> all = new java.util.ArrayList<>();
                for (int k = 0; k < BotKpq.LOBBY_CAP + 8; k++) { // and those who still wait for the one who takes their place
                    all.add(new BotKpq.Lobby(9900 + k, pq));
                    Point p = all.get(k).spot(s.mapOf(pq.town()));
                    assertTrue(p != null && spots.add(p), pq.tag() + " bot " + k + " has no spot of his own");
                }
                all.forEach(BotKpq.Lobby::leave);
            }
        }
    }

    /** Owner: a bot in a player's party always teleports with him, even in the middle of a walk; he never walks after him. */
    @Test
    void heTeleportsWithHisPlayer() throws Exception {
        try (BotSim s = new BotSim(true, KERNING, new Point(0, 0), new Point(0, 0), Job.ASSASSIN, 30)) {
            Point at = new Point(s.map.getPortal(0).getPosition());
            s.bot.setPosition(at);
            Character lead = partyLead(s, new Point(at.x + 50, at.y));
            for (int map : new int[]{LEAFRE, 104040000, KERNING}) { // a town, a field, back
                s.warp(lead, s.mapOf(map), new Point(s.mapOf(map).getPortal(0).getPosition()));
                s.self.follow.followMapChange(lead);
                assertTrue(s.run(1_500, () -> s.bot.getMapId() == map), "with him in a second in " + map + ", he is in " + s.bot.getMapId());
                assertTrue(s.bot.getPosition().distance(lead.getPosition()) < 200, "beside him");
            }
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** A death's OK takes a player out of the run: he buys a Wheel of Fortune with his NX and stands up where he fell. */
    @Test
    void heRevivesInsideTheRun() throws Exception {
        try (BotSim s = new BotSim(true, STAGE1, new Point(100, -341), new Point(100, -341), Job.ASSASSIN, 30)) {
            Character lead = partyLead(s, new Point(100, -341));
            EventInstanceManager eim = BotKpqTest.event(lead, Map.of(), List.of(s.bot));
            lead.setEventInstance(eim);
            s.bot.setEventInstance(eim);
            CashShop.CashItemFactory.loadAllCashItems();
            CashShop cs = new CashShop(1, s.bot.getId(), 0);
            BotSim.setField(s.bot, "cashshop", cs);
            cs.gainCash(CashShop.NX_CREDIT, 1000);
            s.run(200, () -> false);
            s.bot.updateHp(0);
            assertFalse(s.bot.isAlive());
            assertTrue(s.run(5_000, s.bot::isAlive), "he is up again " + s.tickErrors);
            assertEquals(STAGE1, s.bot.getMapId());
            assertSame(eim, s.bot.getEventInstance());
            assertEquals(500, cs.getCash(CashShop.NX_CREDIT), "one wheel bought, at the shop's price");
            assertFalse(s.bot.haveItemWithId(ItemId.WHEEL_OF_FORTUNE, false), "and used");
        }
    }
}
