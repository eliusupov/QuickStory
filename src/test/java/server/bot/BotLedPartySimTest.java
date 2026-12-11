package server.bot;

import client.Character;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A party of three bots led by a bot (a friend circle): the members keep moving and killing, none stalls waiting for a player. */
class BotLedPartySimTest {
    private static final int MAP = 100020000, PIG = 1210100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void membersOfABotLedPartyKeepFighting() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(900, 215))) {
            s.kit(4000, 1500, 100, 100);
            Bot m1 = s.addBot(54, "Mate1", new Point(330, 215));
            Bot m2 = s.addBot(55, "Mate2", new Point(200, 215));
            Party p = new Party(1, new PartyCharacter(s.bot));
            p.addMember(new PartyCharacter(s.bot));
            p.addMember(new PartyCharacter(m1.bot()));
            p.addMember(new PartyCharacter(m2.bot()));
            for (Character c : new Character[]{s.bot, m1.bot(), m2.bot()}) {
                c.setParty(p);
            }
            s.self.leader = null;
            m1.leader = null;
            m2.leader = null;
            for (int x = -100; x <= 500; x += 100) {
                s.mob(PIG, x, 215);
            }
            s.run(60_000, () -> false);
            assertTrue(!s.attacksOf(m1.bot()).isEmpty() && !s.attacksOf(m2.bot()).isEmpty(), "members attack");
            int dest = 102010000;
            s.warp(s.bot, s.mapOf(dest), s.mapOf(dest).getPortal(0).getPosition());
            boolean followed = s.run(30_000, () -> m1.bot().getMapId() == dest && m2.bot().getMapId() == dest);
            assertTrue(followed, "members follow their bot leader");
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }
}
