package server.bot;

import client.Job;
import constants.id.ItemId;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot never moves with an item chair up: an unkeyed movement (a knockback) stands him first, with the showChair 0 the viewers need to stop drawing it. */
@Tag("sim")
class BotChairMoveSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void aKnockbackStandsASeatedBotBeforeHeMoves() throws Exception {
        try (BotSim s = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            s.self.stay = true;
            s.run(200, () -> false);
            BotSim.setField(s.bot, "awayFromWorld", new java.util.concurrent.atomic.AtomicBoolean(false));
            s.bot.sitChair(ItemId.RELAXER);
            assertEquals(ItemId.RELAXER, s.bot.getChair());
            s.ownerClient.got.clear();
            assertTrue(s.self.body.phys.knockback(200, -200));
            assertTrue(s.run(100, () -> s.bot.getChair() < 0));
            assertTrue(s.ownerClient.got.stream().anyMatch(p -> BotSim.opcode(p) == SendOpcode.SHOW_CHAIR.getValue()));
        }
    }
}
