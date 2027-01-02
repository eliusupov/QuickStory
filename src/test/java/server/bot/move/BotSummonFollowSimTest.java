package server.bot.move;

import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;
import server.maps.Summon;
import server.maps.SummonMovementType;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A bot's summons keep up with him on the other players' screens. */
@Tag("sim")
class BotSummonFollowSimTest {
    private static final int FLAME = 12001004, SILVER_HAWK = 3111005;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void summonsComeAlongAndTheOthersSeeIt() throws Exception {
        Point from = new Point(-300, 215), to = new Point(300, 215);
        try (BotSim s = new BotSim(104040000, from, to, FLAME, 1, SILVER_HAWK, 1)) {
            Summon flame = new Summon(s.bot, FLAME, from, SummonMovementType.FOLLOW), hawk = new Summon(s.bot, SILVER_HAWK, from, SummonMovementType.CIRCLE_FOLLOW);
            for (Summon x : new Summon[]{flame, hawk}) {
                s.map.spawnSummon(x);
                s.bot.addSummon(x.getSkill(), x);
            }
            int start = s.bot.getPosition().x;
            s.run(15_000, () -> Math.abs(s.bot.getPosition().x - to.x) < 100);
            s.run(2_000, () -> false);
            Point at = s.bot.getPosition();
            assertTrue(Math.abs(at.x - start) > 200, "he walked: " + start + " to " + at.x);
            assertTrue(Math.abs(flame.getPosition().x - at.x) <= 42 + 8, "Flame at " + flame.getPosition() + ", he at " + at);
            assertTrue(Math.abs(hawk.getPosition().x - at.x) <= 130 && Math.abs(hawk.getPosition().y - at.y) <= 130, "hawk at " + hawk.getPosition() + ", he at " + at);
            for (Summon x : new Summon[]{flame, hawk}) {
                assertTrue(s.ownerClient.got.stream().anyMatch(p -> BotSim.opcode(p) == SendOpcode.MOVE_SUMMON.getValue() && oid(p) == x.getObjectId()), "seen moving: " + x.getSkill());
            }
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw " + s.tickErrors);
        }
    }

    private static int oid(byte[] p) {
        return java.nio.ByteBuffer.wrap(p).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(6);
    }
}
