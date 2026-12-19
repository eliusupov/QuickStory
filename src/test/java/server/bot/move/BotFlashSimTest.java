package server.bot.move;

import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotMaps;
import server.bot.BotSim;

import java.awt.Point;
import java.util.Comparator;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A thief with Flash Jump on a long flat leg jumps and flashes now and then: type 6 fragments in his movement packets, MP spent. */
@Tag("sim")
class BotFlashSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void longLegGetsFlashJumps() throws Exception {
        int map = 104040000; // a field: no Flash Jump in towns
        BotNav nav = BotNav.of(BotMaps.real(map));
        BotNav.Plat p = nav.plats.values().stream().max(Comparator.comparingInt(q -> q.x2() - q.x1())).get();
        try (BotSim s = new BotSim(map, new Point(p.x1() + 40, p.y()), new Point(p.x2() - 40, p.y()), 4111006, 20)) {
            s.kit(500, 500, 0, 0);
            s.mob(1210100, p.x2() - 60, p.y());
            int mp = s.bot.getMp();
            s.run(40_000, () -> false);
            int flashes = 0;
            synchronized (s.ownerClient) {
                for (byte[] pk : s.ownerClient.got) {
                    if (BotSim.opcode(pk) == SendOpcode.MOVE_PLAYER.getValue() && pk.length > 11) {
                        int n = pk[10] & 0xFF, at = 11;
                        for (int f = 0; f < n && at < pk.length; f++) {
                            int cmd = pk[at] & 0xFF;
                            flashes += cmd == 6 ? 1 : 0;
                            int shorts = cmd == 1 || cmd == 2 || cmd == 6 ? 2 : cmd == 3 || cmd == 4 || cmd == 7 || cmd == 8 || cmd == 9 || cmd == 11 || cmd == 14 ? 3 : cmd == 15 ? 6 : 5;
                            at += 1 + 2 * shorts + 3;
                        }
                    }
                }
            }
            System.out.println("[flash] pos " + s.bot.getPosition() + " p " + p + " fragments " + flashes + ", mp " + mp + " -> " + s.bot.getMp());
            assertTrue(flashes > 0, "no Flash Jump fragment sent");
        }
    }
}
