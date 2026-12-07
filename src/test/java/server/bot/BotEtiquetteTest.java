package server.bot;

import client.Character;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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
    void leavesAnotherPlayersMobAndDropAlone() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(-60, 215), new Point(150, 215))) {
            s.kit(4000, 1500, 100, 100);
            s.run(300, () -> false); // he is on the map first
            List<BotNav.Plat> ps = platforms(s);
            assertTrue(ps.size() > 1, "the map has a second platform");
            Character player = s.player(2, ps.get(1).centre()); // elsewhere: his platform stays open
            org.mockito.Mockito.when(player.getClient().getPlayer()).thenReturn(player);
            Monster theirs = s.mob(PIG, 0, 215);
            Monster free = s.mob(PIG, 200, 215);
            theirs.damage(player, 10, true);
            s.map.spawnItemDrop(free, player, new Item(BotSimMobs.ETC_ITEM, (short) 0, (short) 1), new Point(100, 215), (byte) 0, false);
            s.map.spawnItemDrop(free, s.bot, new Item(BotSimMobs.ETC_ITEM, (short) 0, (short) 1), new Point(120, 215), (byte) 0, false);
            List<MapItem> drops = new ArrayList<>();
            for (MapObject o : s.map.getMapObjectsInRange(new Point(0, 0), Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
                drops.add((MapItem) o);
                ((MapItem) o).setDropTime(System.currentTimeMillis() - 60_000); // ownership long expired
            }
            MapItem theirDrop = drops.stream().filter(d -> d.getOwnerId() == player.getId()).findFirst().orElseThrow();
            MapItem myDrop = drops.stream().filter(d -> d.getOwnerId() == s.bot.getId()).findFirst().orElseThrow();
            assertTrue(s.run(20_000, () -> myDrop.isPickedUp() && free.isAttackedBy(s.bot)), "he fights and loots his own: picked=" + myDrop.isPickedUp() + " attacked=" + free.isAttackedBy(s.bot) + " bot=" + s.bot.getPosition() + " plats=" + ps + " player=" + player.getPosition() + " theirs=" + theirs.getPosition() + " free=" + free.getPosition() + " mob attacked theirs=" + theirs.isAttackedBy(s.bot));
            s.run(5_000, () -> false);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
            assertFalse(theirs.isAttackedBy(s.bot), "their mob is left alone");
            assertFalse(theirDrop.isPickedUp(), "their drop is left alone");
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
            assertTrue(s.run(3_000, () -> s.self.partyPlat >= 0 && second.partyPlat >= 0), "both pick a platform");
            assertNotEquals(s.self.partyPlat, second.partyPlat);
            assertEquals(0, s.tickErrors.size(), s.tickErrors.toString());
        }
    }
}
