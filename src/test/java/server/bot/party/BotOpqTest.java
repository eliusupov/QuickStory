package server.bot.party;

import client.Character;
import client.Job;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import server.bot.BotSim;
import server.bot.life.BotTravelMap;
import server.maps.MapleMap;

import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.Point;
import java.awt.Rectangle;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotOpqTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterEach
    void clear() {
        BotOpq.LOBBY.members().clear();
    }

    private static Element child(Element e, String name) {
        NodeList l = e.getChildNodes();
        for (int i = 0; i < l.getLength(); i++) {
            if (l.item(i) instanceof Element c && name.equals(c.getAttribute("name"))) {
                return c;
            }
        }
        throw new AssertionError("no " + name);
    }

    private static Element reactor(String id) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(Path.of("wz", "Reactor.wz", id + ".img.xml").toFile()).getDocumentElement();
    }

    /** What a swing must meet is the client's own picture of the reactor: Reactor.wz, state 0, frame 0, its size less its origin. */
    @Test
    void theReactorsAreAsBigAsTheClientDrawsThem() throws Exception {
        for (int id : new int[]{BotOpq.CLOUD_BOX, BotOpq.LEVER, BotOpq.POT, BotOpq.LOUNGE_BOX, BotOpq.LP_BOX, BotOpq.LP_BOX + 6, BotOpq.MUSIC_BOX, BotOpq.SEALED_BOX, BotOpq.UP_BOX}) {
            Element root = reactor(String.format("%07d", id));
            NodeList info = child(root, "info").getElementsByTagName("string");
            for (int i = 0; i < info.getLength(); i++) {
                if (info.item(i) instanceof Element e && e.getAttribute("name").equals("link")) {
                    root = reactor(e.getAttribute("value"));
                }
            }
            int state = id >= BotOpq.MUSIC_BOX && id <= BotOpq.UP_BOX ? 1 : 0; // Eak's boxes show from state 1
            Element c = child(child(root, "" + state), "0"), o = child(c, "origin");
            assertEquals(new Rectangle(-Integer.parseInt(o.getAttribute("x")), -Integer.parseInt(o.getAttribute("y")), Integer.parseInt(c.getAttribute("width")), Integer.parseInt(c.getAttribute("height"))),
                    BotOpq.sprite(id), "reactor " + id);
        }
    }

    /** Whatever the answer, what Eak says leads to it: the sealed room's ten, the levers' ten. */
    @Test
    void theGuessesFindEveryAnswer() {
        for (boolean levers : new boolean[]{false, true}) {
            int answers = 0, worst = 0;
            for (int code = 0; code < (levers ? 32 : 64); code++) {
                int[] answer = levers ? new int[]{code & 1, code >> 1 & 1, code >> 2 & 1, code >> 3 & 1, code >> 4 & 1} : new int[]{code & 3, code >> 2 & 3, code >> 4 & 3};
                if (Arrays.stream(answer).sum() != (levers ? 2 : 3)) {
                    continue;
                }
                answers++;
                BotOpqGuess g = levers ? BotOpqGuess.levers() : BotOpqGuess.sealed();
                int[] none = new int[answer.length], t = g.next(none);
                int tries = 1;
                for (; !Arrays.equals(t, answer); tries++, t = g.next(none)) {
                    assertTrue(tries < 11, "going round for " + Arrays.toString(answer));
                    boolean one = false;
                    for (int i = 0; i < t.length; i++) {
                        one |= levers ? t[i] == 1 && answer[i] == 1 : t[i] == answer[i]; // 2013001.js
                    }
                    g.wrong(t, one);
                }
                worst = Math.max(worst, tries);
            }
            assertEquals(10, answers);
            assertTrue(worst <= 7, "tries " + worst);
        }
    }

    /** A player on a platform is part of the try. */
    @Test
    void aPlayerOnAPlatformIsCounted() {
        assertArrayEquals(new int[]{2, 0, 1}, pickFor(new int[]{2, 0, 1}));
        assertEquals(3, pickFor(new int[]{3, 0, 0})[0]);
    }

    private static int[] pickFor(int[] fixed) {
        return BotOpqGuess.sealed().next(fixed);
    }

    /** Owner: bots of 51-70 wait by Wonky, and they get there on foot and by ship. */
    @Test
    void theLobbyTakesTheLevelsItWasMadeFor() throws Exception {
        try (BotSim s = new BotSim(true, BotOpq.TOWN, new Point(198, -47), new Point(198, -47), Job.FIGHTER, 60)) {
            Character c = s.bot;
            BotKpqTest.online(c);
            assertNotNull(BotOpq.wanted(c, new Random(1)), "level 60 into an empty lobby");
            BotOpq.LOBBY.members().clear();
            c.setLevel(71);
            assertNull(BotOpq.wanted(c, new Random(1)));
            c.setLevel(50);
            assertNull(BotOpq.wanted(c, new Random(1)));
            MapleMap m = s.map;
            assertNotNull(server.bot.life.BotTravel.npc(c, BotOpq.WONKY), "Wonky stands in " + m.getId());
        }
        assertNotNull(BotTravelMap.route(200000000, BotOpq.TOWN, true), "from Orbis");
        assertNotNull(BotTravelMap.route(104000000, BotOpq.TOWN, true), "from Victoria");
    }
}
