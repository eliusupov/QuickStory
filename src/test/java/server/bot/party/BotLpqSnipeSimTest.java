package server.bot.party;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import server.bot.BotSim;
import server.life.Monster;

import java.awt.Point;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ludi PQ stages 7 and 9: a bow or a crossbow alone shoots down every Ratz on the ledges, no thief needed. */
@Tag("sim")
class BotLpqSnipeSimTest {
    private static final List<Integer> LEDGE = List.of(9300169, 9300170, 9300171, 9300006);

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @ParameterizedTest
    @CsvSource({"922010700,HUNTER", "922010700,CROSSBOWMAN", "922010900,HUNTER", "922010900,CROSSBOWMAN"})
    void anArcherShootsTheLedgeRatz(int stage, Job job) throws Exception {
        Point st = BotLpqSimTest.spawn(stage);
        try (BotSim s = new BotSim(true, stage, st, st, job, 46)) {
            BotLpqSimTest.party(s, null, List.of(s.self), new HashMap<>());
            s.live(7).live.respawn = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }
            boolean done = s.run(6 * 60_000, () -> s.map.getAllMonsters().stream().noneMatch(m -> m.isAlive() && LEDGE.contains(m.getId())));
            assertTrue(done, "left " + s.map.getAllMonsters().stream().filter(Monster::isAlive).map(m -> m.getId() + "@" + m.getPosition().x + "," + m.getPosition().y).toList() + " bot at " + s.self.bot.getPosition());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
