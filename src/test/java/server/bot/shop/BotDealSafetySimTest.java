package server.bot.shop;

import client.Character;
import client.Client;
import net.opcodes.SendOpcode;
import net.packet.OutPacket;
import net.packet.Packet;
import net.server.channel.handlers.PlayerInteractionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import server.bot.BotActs;
import server.bot.BotPackets;
import server.bot.BotSim;
import server.bot.move.BotNav;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The real Bot tick on Rain-Forest East of Henesys (Pigs): a trade invite in a fight. He stops fighting, gets out of mob reach, then accepts. */
@Tag("sim")
class BotDealSafetySimTest {
    private static final int MAP = 100020000;
    private static final int PIG = 1210100;
    private static final int ROAD = 260010000, ROAD_MOB = 2100102; // The Burning Road, Ariant
    private static final int[] FIGHTER_SKILLS = {1001004, 20, 1001005, 20};
    private static Executor was;

    @BeforeAll
    static void init() {
        server.bot.brain.BotVoice.live = false;
        BotSim.initOnce();
        was = BotDeal.run;
        BotDeal.run = Runnable::run;
    }

    @BeforeEach
    void clean() {
        BotDeal.clear();
    }

    @AfterAll
    static void done() {
        server.bot.brain.BotVoice.live = true;
        BotDeal.run = was;
    }

    private static void send(Character from, OutPacket o) {
        new PlayerInteractionHandler().handlePacket(BotPackets.in(o), from.getClient());
    }

    private static long attacks(BotSim s) {
        synchronized (s.ownerClient) {
            return s.ownerClient.got.stream().filter(p -> BotSim.opcode(p) == SendOpcode.CLOSE_RANGE_ATTACK.getValue()
                    && ((p[2] & 0xFF) | (p[3] & 0xFF) << 8 | (p[4] & 0xFF) << 16 | (p[5] & 0xFF) << 24) == s.bot.getId()).count();
        }
    }

    private static String heard(Character me) {
        ArgumentCaptor<Packet> got = ArgumentCaptor.forClass(Packet.class);
        Mockito.verify(me.getClient(), Mockito.atLeast(0)).sendPacket(got.capture());
        StringBuilder out = new StringBuilder();
        got.getAllValues().forEach(p -> out.append(new String(p.getBytes(), StandardCharsets.ISO_8859_1)).append('\n'));
        return out.toString();
    }

    private static Character me(BotSim s) throws Exception {
        Character me = s.player(2, new Point(100, 215));
        Client c = me.getClient();
        Mockito.when(c.tryacquireClient()).thenReturn(true);
        Mockito.when(c.getPlayer()).thenReturn(me);
        return me;
    }

    private static boolean calm(BotSim s) {
        BotNav nav = BotNav.of(s.map);
        return !nav.mobPlatforms(s.map).contains(nav.platformAt(s.bot.getPosition()));
    }

    @Test
    void inviteInAFightIsAcceptedOutOfMobReachAndReinvitedOnce() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(250, 215), new Point(150, 215), FIGHTER_SKILLS)) {
            s.kit(4000, 1500, 100, 100);
            s.mob(PIG, 250, 215);
            s.mob(PIG, 300, 215);
            assertTrue(s.run(6000, () -> attacks(s) > 0), "he fights first");
            Character me = me(s);

            send(me, BotActs.tradeCreate());
            send(me, BotActs.tradeInvite(s.bot.getId()));
            assertNotNull(s.bot.getTrade());
            assertFalse(s.bot.getTrade().isFullTrade(), "no accept within mob reach");
            long hits = attacks(s);
            boolean[] swung = {false};
            assertTrue(s.run(25_000, () -> {
                swung[0] |= s.bot.getTrade() != null && attacks(s) > hits;
                return s.bot.getTrade() != null && s.bot.getTrade().isFullTrade();
            }), "accepted within 25 s, at " + s.bot.getPosition() + " plat " + s.platform());
            assertFalse(swung[0], "no attack while a trade is pending or open");
            assertTrue(calm(s), "accepted on a platform outside mobPlatforms");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());

            long open = attacks(s);
            s.run(3000, () -> false);
            assertEquals(open, attacks(s), "no attack with the window open");

            s.mob(PIG, s.bot.getPosition().x, s.bot.getPosition().y);
            assertTrue(s.run(2000, () -> s.bot.getTrade() == null), "a mob on his platform: he leaves the window");
            assertTrue(s.run(25_000, () -> me.getTrade() != null && s.bot.getTrade() != null), "safe again, he invites once more");
            send(me, BotActs.tradeAccept());
            assertTrue(s.bot.getTrade().isFullTrade());
            assertTrue(calm(s));
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** The owner's Burning Road case: a mob on every platform, but a rope out of their reach: he climbs it, takes no hit for a moment and accepts there, no "come to town". */
    @Test
    void noCalmPlatformButARopeHeHangsOnItAndAccepts() throws Exception {
        try (BotSim s = new BotSim(ROAD, new Point(700, 275), new Point(650, 275), FIGHTER_SKILLS)) {
            s.kit(4000, 1500, 100, 100);
            BotNav nav = BotNav.of(s.map);
            for (BotNav.Plat p : nav.near(s.platform(), s.bot.getPosition(), Integer.MAX_VALUE)) {
                s.mob(ROAD_MOB, p.centre().x, p.centre().y);
            }
            Character me = s.player(2, new Point(650, 275));
            Client c = me.getClient();
            Mockito.when(c.tryacquireClient()).thenReturn(true);
            Mockito.when(c.getPlayer()).thenReturn(me);
            send(me, BotActs.tradeCreate());
            send(me, BotActs.tradeInvite(s.bot.getId()));
            assertTrue(s.run(25_000, () -> s.bot.getTrade() != null && s.bot.getTrade().isFullTrade()), "accepted: " + s.bot.getPosition() + " " + heard(me));
            assertTrue(s.self.body.phys.climbing(), "on the rope at " + s.bot.getPosition());
            assertFalse(heard(me).contains("ariant"), "no 'come to town'");
        }
    }

    @Test
    void noCalmPlatformDeclinesAndNamesTheTown() throws Exception {
        try (BotSim s = new BotSim(MAP, new Point(250, 215), new Point(150, 215), FIGHTER_SKILLS)) {
            s.kit(4000, 1500, 100, 100);
            BotNav nav = BotNav.of(s.map);
            for (BotNav.Plat p : nav.near(s.platform(), s.bot.getPosition(), Integer.MAX_VALUE)) {
                s.mob(PIG, p.centre().x, p.centre().y);
            }
            Character me = me(s);
            send(me, BotActs.tradeCreate());
            send(me, BotActs.tradeInvite(s.bot.getId()));
            assertTrue(s.run(2000, () -> s.bot.getTrade() == null), "declined");
            assertNull(me.getTrade());
            assertTrue(heard(me).contains("henesys"), "he names the town");
        }
    }
}
