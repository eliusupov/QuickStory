package server.bot.party;

import client.Character;
import client.Job;
import net.opcodes.SendOpcode;
import net.server.Server;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotSim;
import server.bot.brain.BotBrain;
import server.bot.brain.BotVoice;
import server.bot.move.BotNav;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot partied with a real player, in real maps: his orders become actions, the answer comes when the action started. */
@Tag("sim")
class BotPartySimTest {
    private static final int BURNT = 106000101;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        BotParty.pool = Runnable::run;
        BotVoice.live = false;
    }

    @AfterAll
    static void done() {
        BotVoice.live = true;
    }

    private static Character party(BotSim s, Point at) throws Exception {
        Character lead = s.player(2, at);
        lead.setMGC(new net.server.guild.GuildCharacter(lead));
        Party p = new Party(1, new PartyCharacter(lead));
        p.addMember(new PartyCharacter(lead));
        p.addMember(new PartyCharacter(s.bot));
        lead.setParty(p);
        s.bot.setParty(p);
        s.self.lead(null);
        return lead;
    }

    private static int chats(BotSim s) {
        int n = 0;
        synchronized (s.ownerClient) {
            for (byte[] p : s.ownerClient.got) {
                n += BotSim.opcode(p) == SendOpcode.CHATTEXT.getValue() && !server.bot.life.BotCircles.smallTalk(text(p)) ? 1 : 0; // circle mates' small talk is not an answer
            }
        }
        return n;
    }

    /** CHATTEXT body: opcode, char id, gm flag, the string (short length + bytes). */
    private static String text(byte[] p) {
        int len = (p[7] & 0xFF) | (p[8] & 0xFF) << 8;
        return new String(p, 9, Math.min(len, p.length - 9), java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static void say(BotSim s, Character lead, String text) {
        assertTrue(BotParty.heard(s.self, lead, text, BotBrain.Chat.MAP), "not understood: " + text);
    }

    private static void viaPortals(BotSim s) {
        net.server.channel.Channel ch = Server.getInstance().getWorld(0).getChannel(1);
        org.mockito.Mockito.when(Server.getInstance().getChannel(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(ch);
    }

    @Test
    void farmHuntsOnTheSameMapAndAnswersOnlyWhenItStarted() throws Exception {
        try (BotSim s = new BotSim(true, BURNT, new Point(100, 2025), new Point(0, 0), Job.CROSSBOWMAN, 33)) {
            Character lead = party(s, new Point(0, 2025));
            BotSim.setField(lead, "level", 33); // at level 1 the shared exp levels him up and the bot may say gz
            s.live(5).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            s.self.circuit.follow = true;
            say(s, lead, "lets farm here");
            assertFalse(s.self.circuit.follow, "farm: still on the follow circuit");
            assertEquals(0, chats(s), "answered before anything started");
            assertTrue(s.run(10_000, () -> s.self.stats.killsEver > 0), "no kill within 10 s of 'farm'");
            assertEquals(BURNT, s.bot.getMapId());
            assertEquals(1, chats(s), "one answer once it started");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void stayStaysWhileTheLeaderLeavesAndFollowComesAlong() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(-300, 274), new Point(0, 0), Job.CROSSBOWMAN, 33)) {
            viaPortals(s);
            Character lead = party(s, new Point(-300, 274));
            s.bot.setMapTransitionComplete();
            say(s, lead, "stay");
            assertTrue(s.self.stay);
            assertEquals(1, chats(s));
            s.warp(lead, s.mapOf(100010000), new Point(0, 0));
            s.run(15_000, () -> false);
            assertEquals(100000000, s.bot.getMapId(), "stay: followed anyway");
            say(s, lead, "follow me");
            assertFalse(s.self.stay);
            assertTrue(s.run(90_000, () -> s.bot.getMapId() == 100010000), "follow: never reached the leader's map, at " + s.bot.getPosition());
            assertEquals(BotEvents.Via.PORTAL.ordinal(), s.self.via, "follow: arrived by a warp, not a portal");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void leaderWalksToTownAndTheBotFollowsThroughPortals() throws Exception {
        try (BotSim s = new BotSim(true, 100010000, new Point(0, 0), new Point(0, 0), Job.CROSSBOWMAN, 33)) {
            viaPortals(s);
            Character lead = party(s, new Point(0, 0));
            s.bot.setMapTransitionComplete();
            s.warp(lead, s.mapOf(100000000), new Point(0, 274));
            assertTrue(s.run(120_000, () -> s.bot.getMapId() == 100000000), "never followed to town, at " + s.bot.getPosition());
            assertEquals(BotEvents.Via.PORTAL.ordinal(), s.self.via, "followed by a warp in view");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void onTheSameMapHeWalksToTheLeaderNeverCopiesHisMoves() throws Exception {
        try (BotSim s = new BotSim(true, BURNT, new Point(100, 2025), new Point(0, 0), Job.CROSSBOWMAN, 33)) {
            BotNav nav = BotNav.of(s.map);
            Point top = nav.plats.values().stream().filter(p -> p.x2() - p.x1() >= 100).min(java.util.Comparator.comparingInt(BotNav.Plat::y)).orElseThrow().centre();
            Character lead = party(s, top);
            for (int i = 0; i < 20; i++) {
                server.bot.BotHooks.onPlayerMove(lead, new byte[]{0}); // the leader's movement packets
            }
            Point[] last = {new Point(s.bot.getPosition())};
            int[] worst = {0};
            boolean there = s.run(60_000, () -> {
                Point p = new Point(s.bot.getPosition());
                worst[0] = Math.max(worst[0], (int) p.distance(last[0]));
                last[0] = p;
                return nav.platformAt(p) == nav.platformAt(top);
            });
            assertTrue(there, "never reached the leader, at " + s.bot.getPosition());
            assertTrue(worst[0] < 60, "moved " + worst[0] + " px in one tick");
        }
    }

    @Test
    void neverIdlesOnARopeWhileTheLeaderFightsAbove() throws Exception {
        try (BotSim s = new BotSim(true, BURNT, new Point(100, 2025), new Point(0, 0), Job.CROSSBOWMAN, 33)) {
            BotNav nav = BotNav.of(s.map);
            Point top = nav.plats.values().stream().filter(p -> p.x2() - p.x1() >= 100).min(java.util.Comparator.comparingInt(BotNav.Plat::y)).orElseThrow().centre();
            Character lead = party(s, top);
            s.live(5).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            long[] still = {0};
            Point[] last = {null};
            long[] worst = {0};
            s.run(90_000, () -> {
                Point p = new Point(s.bot.getPosition());
                boolean climbing = s.self.body != null && s.self.body.phys.climbing();
                if (p.equals(last[0]) && climbing && !s.self.engage.fighting) {
                    still[0] += BotSim.STEP_MS;
                    worst[0] = Math.max(worst[0], still[0]);
                } else {
                    still[0] = 0;
                }
                last[0] = p;
                return false;
            });
            assertTrue(worst[0] < 10_000, "idle on a rope for " + worst[0] + " ms");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void theOfferForAPlaceIsMadeOnceForTheWholeParty() throws Exception {
        java.util.List<BotEvents.Row> rows = new java.util.concurrent.CopyOnWriteArrayList<>();
        BotEvents.capture(rows::addAll);
        try (BotSim s = new BotSim(true, BURNT, new Point(100, 2025), new Point(0, 0), Job.CROSSBOWMAN, 33)) {
            Character lead = party(s, new Point(0, 2025));
            s.bot.setLevel(120);
            for (int i = 0; i < 6; i++) {
                int map = i % 2 == 0 ? BURNT : 100010000;
                s.warp(s.bot, s.mapOf(map), new Point(0, 0));
                s.warp(lead, s.mapOf(map), new Point(0, 0));
                s.self.party.tick(BotClock.now());
                BotClock.advance(120_000);
            }
            BotEvents.flush();
            long offers = rows.stream().filter(r -> r.kind() == BotEvents.Kind.CHAT_OUT.ordinal() && r.txt() != null && r.txt().contains("for me here")).count();
            assertEquals(2, offers, "one offer per place, not one per visit: " + rows);
        } finally {
            BotEvents.capture(null);
        }
    }
}
