package server.bot.fight;

import client.Character;
import client.Job;
import client.inventory.Item;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.BotClock;
import server.bot.BotSim;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Field bosses: a bot who survives one kills it, leaves it and its map to a real player, and in that player's party helps and leaves him the drops. Eos Tower's Hidden Tower, Rombot (live: level 100+ priests stood by it). */
@Tag("sim")
class BotBossSimTest {
    private static final int MAP = 221020701, ROMBOT = 4130103, BLOCK = 4230109;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static BotSim sim(Job job, int level) throws Exception {
        Point door = server.bot.BotMaps.portal(MAP, "out00");
        BotSim s = new BotSim(true, MAP, door, door, job, level).live(5);
        s.self.lead(null);
        s.self.solo.off = true; // only the hunt here, not where he trains next
        return s;
    }

    private static Monster rombot(BotSim s) {
        int[] at = s.natives.stream().filter(n -> n[0] == ROMBOT).findFirst().orElseThrow();
        return s.mob(ROMBOT, at[1], at[2]);
    }

    private static void leaves(BotSim s, Character p) {
        s.warp(p, uncheckedMap(s), new Point(0, 0));
    }

    private static server.maps.MapleMap uncheckedMap(BotSim s) {
        try {
            return s.mapOf(221020700);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aBotWhoSurvivesTheBossKillsItAmongItsMobs() throws Exception {
        for (Job job : new Job[]{Job.PRIEST, Job.RANGER, Job.CRUSADER}) {
            try (BotSim s = sim(job, 100)) {
                Monster boss = rombot(s);
                s.natives.stream().filter(n -> n[0] != ROMBOT).limit(12).forEach(n -> s.mob(n[0], n[1], n[2]));
                assertTrue(s.run(120_000, () -> !boss.isAlive()), job + " left the boss at " + boss.getHp() + " hp, he is at " + s.bot.getPosition());
                assertTrue(s.tickErrors.isEmpty(), () -> s.tickErrors.toString());
            }
        }
    }

    @Test
    void aBotWhoWouldNotSurviveItLeavesItAlone() throws Exception {
        try (BotSim s = sim(Job.CLERIC, 58)) {
            Monster boss = s.mob(6300005, 0, 400); // Zombie Mushmom
            assertTrue(boss.isBoss() && boss.getLevel() <= 58 + 10);
            assertFalse(s.self.target.farmable(boss));
            assertTrue(s.self.target.farmable(s.mob(BLOCK, boss.getPosition().x, boss.getPosition().y)));
        }
    }

    @Test
    void theBossAndItsMapAreARealPlayersWhileHeIsThere() throws Exception {
        try (BotSim s = sim(Job.PRIEST, 100)) {
            Monster boss = rombot(s);
            assertEquals(boss, s.self.target.target(s.map, s.bot.getPosition()));
            Character p = s.player(2, s.map.getPortal("out00").getPosition());
            s.self.steps++;
            assertFalse(boss.equals(s.self.target.target(s.map, s.bot.getPosition())));
            assertFalse(s.self.target.farmable(boss), "no stray hit either");
            assertTrue(s.self.avoid.getOrDefault(MAP, 0L) > BotClock.now(), "he goes to train elsewhere");
            leaves(s, p);
            s.self.steps++;
            assertTrue(s.self.target.farmable(boss));
        }
    }

    @Test
    void inARealPlayersPartyHeHelpsAndTheDropsAreThePlayers() throws Exception {
        try (BotSim s = sim(Job.PRIEST, 100)) {
            Monster boss = rombot(s), block = s.mob(BLOCK, 0, 400);
            Character p = s.player(2, s.map.getPortal("out00").getPosition());
            Mockito.when(p.getClient().getPlayer()).thenReturn(p);
            Party party = new Party(1, new PartyCharacter(p));
            party.addMember(new PartyCharacter(p));
            party.addMember(new PartyCharacter(s.bot));
            p.setParty(party);
            s.bot.setParty(party);
            assertTrue(s.self.target.farmable(boss), "in his party the boss is fought");
            assertEquals(boss, s.self.target.target(s.map, s.bot.getPosition()));
            assertTrue(s.self.avoid.isEmpty());
            MapItem loot = drop(s, boss);
            assertTrue(loot.canBePickedBy(p), "the player may take it at once");
            assertTrue(BotLoot.belongsToPlayer(s.map, s.bot, loot));
            s.bot.pickupItem(loot);
            assertFalse(loot.isPickedUp());
            assertFalse(BotLoot.belongsToPlayer(s.map, s.bot, drop(s, block)), "the bot's own kill of a plain mob is his as before");
            leaves(s, p);
            assertFalse(BotLoot.belongsToPlayer(s.map, s.bot, loot), "no player on the map to take it");
        }
    }

    private static MapItem drop(BotSim s, Monster from) {
        s.map.spawnItemDrop(from, s.bot, new Item(4000000, (short) 0, (short) 1), s.bot.getPosition(), (byte) 1, false);
        MapItem it = null;
        for (MapObject o : s.map.getMapObjectsInRange(s.bot.getPosition(), Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
            if (it == null || o.getObjectId() > it.getObjectId()) {
                it = (MapItem) o;
            }
        }
        it.setDropTime(BotClock.now() - 3000);
        return it;
    }
}
