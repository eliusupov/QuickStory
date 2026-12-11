package server.bot;

import client.Character;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.bot.move.BotNav;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;
import client.inventory.Item;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Manners among other players: no kill-stealing, no looting their drops, one platform per party member. */
@org.junit.jupiter.api.Tag("sim")
class BotEtiquetteTest {
    private static final int MAP = 100020000;
    private static final int PIG = 1210100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    /** Reachable platforms wide enough for a mob, the bot's own first. */
    private static List<BotNav.Plat> platforms(BotSim s) {
        BotNav nav = BotNav.of(s.map);
        int here = nav.platformAt(s.bot.getPosition());
        List<BotNav.Plat> out = new ArrayList<>();
        out.add(nav.plats.get(here));
        nav.bfs(here).keySet().stream().filter(p -> p != here && nav.plats.get(p).x2() - nav.plats.get(p).x1() >= 100)
                .sorted(Comparator.comparingInt(p -> p)).forEach(p -> out.add(nav.plats.get(p)));
        return out;
    }

    @Test
    void residentKillsAndLootsHisOwnAndLeavesAnotherPlayersAlone() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215)).live(7)) {
            s.self.leader = null;
            s.kit(4000, 1500, 100, 100);
            List<BotNav.Plat> ps = platforms(s);
            assertTrue(ps.size() > 1, "the map has a second platform");
            s.mob(PIG, ps.get(0).cx() - 40, ps.get(0).y() - 5);
            s.mob(PIG, ps.get(0).cx() + 40, ps.get(0).y() - 5);
            int meso0 = s.bot.getMeso();
            assertTrue(s.run(60_000, () -> s.live.kills > 0 && s.bot.getMeso() > meso0), "alone, he kills and loots his own drops");

            Character player = s.player(2, ps.get(1).centre()); // arrives after him, on another platform
            org.mockito.Mockito.when(player.getClient().getPlayer()).thenReturn(player);
            Monster theirs = s.mob(PIG, ps.get(1).cx(), ps.get(1).y() - 5);
            theirs.damage(player, 10, true);
            s.map.spawnItemDrop(theirs, player, new Item(BotSimMobs.ETC_ITEM, (short) 0, (short) 1), ps.get(1).centre(), (byte) 0, false); // at his feet: he is still there for it
            List<MapItem> theirDrops = new ArrayList<>();
            for (MapObject o : s.map.getMapObjectsInRange(new Point(0, 0), Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
                if (((MapItem) o).getOwnerId() == player.getId()) {
                    theirDrops.add((MapItem) o);
                    ((MapItem) o).setDropTime(System.currentTimeMillis() - 60_000); // ownership long expired
                }
            }
            assertEquals(1, theirDrops.size());
            int kills1 = s.live.kills;
            int meso1 = s.bot.getMeso();
            s.run(60_000, () -> false);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            assertTrue(s.live.kills > kills1 && s.bot.getMeso() > meso1, "he keeps killing and looting his own");
            assertFalse(theirs.isAttackedBy(s.bot), "their mob is left alone");
            assertFalse(theirDrops.get(0).isPickedUp(), "their drop is left alone");
        }
    }

    @Test
    void partyMembersTakeDifferentPlatforms() throws Exception {
        try (BotSim s = new BotSim(MAP, new Point(-60, 215), new Point(150, 215))) {
            s.kit(4000, 1500, 100, 100);
            Bot second = s.addBot(54, "SimBot2", new Point(-40, 215));
            List<BotNav.Plat> ps = platforms(s);
            assertTrue(ps.size() > 1, "the map has a second platform");
            s.mob(PIG, ps.get(0).cx(), ps.get(0).y() - 5);
            s.mob(PIG, ps.get(1).cx(), ps.get(1).y() - 5);
            Party party = new Party(1, new PartyCharacter(s.bot));
            party.addMember(new PartyCharacter(s.bot));
            party.addMember(new PartyCharacter(second.bot));
            s.bot.setParty(party);
            second.bot.setParty(party);
            assertTrue(s.run(3_000, () -> s.self.camp.partyPlat >= 0 && second.camp.partyPlat >= 0), "both pick a platform");
            assertNotEquals(s.self.camp.partyPlat, second.camp.partyPlat);
            assertEquals(0, s.tickErrors.size(), s.tickErrors.toString());
        }
    }
}
