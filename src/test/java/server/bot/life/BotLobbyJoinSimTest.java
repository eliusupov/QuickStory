package server.bot.life;

import client.Character;
import client.Job;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.Bot;
import server.bot.BotHooks;
import server.bot.BotSim;
import server.bot.brain.BotBrain;
import server.bot.brain.BotVoice;
import server.bot.party.BotKpqLead;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lobby bots that got to Kerning City the way live ones do (life picks the lobby, a trip walks there) answer a real player's "j>pq". */
@Tag("sim")
class BotLobbyJoinSimTest {
    private static final int KERNING = 103000000, NEXT_DOOR = 103010000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
        BotVoice.live = false;
    }

    @AfterEach
    void clear() throws Exception {
        BotWorld.RES.values().stream().filter(r -> r.lobby != null).forEach(r -> r.lobby.leave()); // the lobby outlives a sim
        BotWorld.RES.clear();
        java.lang.reflect.Method reset = BotKpqLead.class.getDeclaredMethod("reset");
        reset.setAccessible(true);
        reset.invoke(null);
    }

    /** Owner: at login a lobby bot is put in his lobby, so a restart does not leave it empty while they walk there. */
    @Test
    void aBotThatJustLoggedInIsInHisLobbyAtOnce() throws Exception {
        try (BotSim s = new BotSim(true, NEXT_DOOR, new Point(0, 0), new Point(0, 0), Job.WARRIOR, 30)) {
            BotSim.setField(s.bot, "awayFromWorld", new AtomicBoolean(false));
            s.self.lead(null);
            s.kit(3000, 300, 1000, 1000); // stocked: a bot short of potions shops before any lobby
            BotWorld.Res r = null;
            for (int i = 0; i < 30 && (r == null || r.lobby == null); i++) { // life may roll a shop or a stall: log in again
                s.warp(s.bot, s.mapOf(NEXT_DOOR), new Point(s.mapOf(NEXT_DOOR).getPortal(0).getPosition()));
                r = new BotWorld.Res(s.bot.getId(), 1, s.bot.getName(), s.bot.getJob().getId());
                r.on = true;
                BotWorld.RES.put(s.bot.getId(), r);
                BotWorld.Res in = r;
                s.run(5_000, () -> in.act != null);
            }
            assertTrue(r.lobby != null, "he took a lobby spot, not " + r.act);
            s.run(200, () -> false);
            assertEquals(KERNING, s.bot.getMapId());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void botsThatWalkedIntoTheLobbyJoinAPlayer() throws Exception {
        Point at;
        try (BotSim probe = new BotSim(true, NEXT_DOOR, new Point(0, 0), new Point(0, 0))) {
            at = new Point(probe.map.getPortal(0).getPosition());
        }
        try (BotSim s = new BotSim(true, NEXT_DOOR, new Point(at), new Point(at), Job.WARRIOR, 30)) {
            List<Bot> bots = new ArrayList<>(List.of(s.self));
            for (int k = 1; k < 6; k++) {
                bots.add(s.addBot(60 + k, "SimLobby" + k, new Point(at), Job.WARRIOR, 30));
            }
            for (Bot b : bots) {
                Character c = b.bot;
                BotSim.setField(c, "awayFromWorld", new AtomicBoolean(false));
                b.lead(null);
                BotWorld.Res r = new BotWorld.Res(c.getId(), 1, c.getName(), c.getJob().getId());
                r.on = true;
                r.decided = true; // on for a while already: he walks
                BotWorld.RES.put(c.getId(), r);
            }
            Character me = s.player(2, new Point(at));
            me.setLevel(30);
            BotSim.setField(me, "loggedIn", true);
            Mockito.when(me.getClient().getPlayer()).thenReturn(me);
            Mockito.when(me.getClient().getChannel()).thenReturn(bots.get(0).bot.getClient().getChannel());

            for (int i = 0; i < 30 && bots.stream().anyMatch(b -> BotWorld.RES.get(b.bot.getId()).lobby == null); i++) {
                s.run(BotSim.STEP_MS, () -> false);
                for (Bot b : bots) {
                    BotWorld.Res r = BotWorld.RES.get(b.bot.getId());
                    if (r.lobby == null) {
                        r.act = null; // life rolled a shop or a stall, not the lobby: roll again
                    }
                }
            }
            s.run(5 * 60_000, () -> bots.stream().allMatch(b -> b.bot.getMapId() == KERNING));
            for (Bot b : bots) {
                assertEquals(KERNING, b.bot.getMapId(), "bot " + b.bot.getId() + " walked to the lobby");
            }
            s.run(30_000, () -> false);
            s.warp(me, s.mapOf(KERNING), new Point(at));

            BotHooks.onChat(me, "j>pq", BotBrain.Chat.MAP, null);
            assertTrue(bots.stream().anyMatch(BotKpqLead::leads),
                    "a join run started; trips still active: " + bots.stream().filter(b -> b.travel.active()).count() + " of " + bots.size());
        }
    }
}
