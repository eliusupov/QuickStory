package server.bot.life;

import server.bot.Bot;
import server.bot.BotTrainingSpreadTest;
import server.bot.brain.BotData;
import server.bot.fight.BotFight;
import server.bot.fight.BotHit;

import client.Character;
import client.Client;
import client.Job;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import scripting.AbstractPlayerInteraction;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BotSoloTest {
    static final BotTravel.Fighter BEGINNER =new BotTravel.Fighter(new BotFight.Attacker(12, 5, 4.0, 17, 0, 6, 1, 1302000, 6, 0, 0),
            50, 0, 0, 0, new BotHit.Body(1, 0, 12, 5, 4, 4));
    static final BotTravel.Fighter WARRIOR =new BotTravel.Fighter(new BotFight.Attacker(120, 50, 4.0, 100, 3, 150, 40, 1302000, 6, 0, 0),
            2500, 60, 30, 30, new BotHit.Body(40, 110, 120, 50, 4, 30));
    private static final BotTravel.Mob SNAIL = new BotTravel.Mob(1, 8, 3, 12, 0, 0, 0);
    private static final BotTravel.Mob TOUGH = new BotTravel.Mob(2, 100_000, 99, 5, 0, 0, 0); // survivable, never dies in few swings
    private static final BotTravel.Mob HIGH = new BotTravel.Mob(40, 8, 3, 1, 0, 0, 0); // harmless but 39 levels above a beginner: BotTarget.farmable skips it
    private static final BotTravel.Mob DEADLY = new BotTravel.Mob(50, 1000, 999, 150, 0, 0, 0);

    private static double score(BotTravel.Fighter f, Integer... mobs) {
        List<BotTravel.Mob> all = List.of(SNAIL, TOUGH, DEADLY, HIGH);
        return BotTravelMap.score(new BotTravel.Node(List.of(), Set.of(), List.of(mobs), false, true, false), f, all::get);
    }

    @Test
    void mapScoreIsExpOfMobsHeKillsAndZeroWithAnUnsurvivableMob() {
        assertTrue(score(BEGINNER, 0, 0) > 0);
        assertEquals(score(BEGINNER, 0, 0), score(BEGINNER, 0, 0, 1), 0.05); // a mob he needs many swings for adds little
        assertEquals(0, score(BEGINNER, 0, 0, 2));
        assertEquals(0, score(BEGINNER, 2));
        assertEquals(score(BEGINNER, 0), score(BEGINNER, 0, 3), 1e-9); // a mob over his level + 10 adds nothing
        assertTrue(score(WARRIOR, 0, 0, 2) > score(WARRIOR, 0, 0) + 100);
    }

    /** Real Map.wz / Mob.wz: the first call parses ~300 maps. */
    @Tag("sim")
    @Test
    void chosenMapFollowsHisDamageRange() {
        int weak = BotTravelMap.trainingMap(10000, BEGINNER, false, m -> false);
        assertTrue(weak > 0, "a map");
        assertTrue(BotTravelMap.node(weak).mobs().stream().allMatch(id -> BotTravelMap.survives(BEGINNER, mob(id))));
        assertTrue(maxLevel(weak) <= 2, "level 1-2 mobs, got " + maxLevel(weak));
        int strong = BotTravelMap.trainingMap(10000, WARRIOR, false, m -> false);
        assertTrue(maxLevel(strong) > maxLevel(weak), "stronger fighter, harder map: " + strong + " vs " + weak);
        assertTrue(BotTravelMap.trainingMap(10000, BEGINNER, false, m -> m == weak) != weak, "avoided map is skipped");
    }

    private static BotTravel.Mob mob(int id) {
        return BotTravelMap.mob(id);
    }

    private static int maxLevel(int map) {
        return BotTravelMap.node(map).mobs().stream().mapToInt(id -> mob(id).level()).max().orElse(0);
    }

    @Test
    void beginnerAtTenBecomesWarriorPerHisPlanLineThenSpends() throws Exception {
        BotData.CACHE.clear();
        try (var db = org.mockito.Mockito.mockStatic(tools.DatabaseConnection.class)) {
            db.when(tools.DatabaseConnection::getConnection).thenReturn(mock(java.sql.Connection.class, org.mockito.Answers.RETURNS_DEEP_STUBS));
            AbstractPlayerInteraction pi = mock(AbstractPlayerInteraction.class);
            when(pi.canGetFirstJob(anyInt())).thenReturn(true);
            when(pi.canHoldAll(anyList(), anyList())).thenReturn(true);
            Client client = mock(Client.class);
            when(client.getAbstractPlayerInteraction()).thenReturn(pi);
            Character chr = mock(Character.class);
            Job[] job = {Job.BEGINNER};
            when(chr.getJob()).thenAnswer(i -> job[0]);
            when(chr.getLevel()).thenReturn(10);
            when(chr.getName()).thenReturn("SoloTestBot");
            when(chr.getClient()).thenReturn(client);
            when(client.getPlayer()).thenReturn(chr);
            when(chr.getRemainingSps()).thenReturn(new int[10]);
            when(chr.getInventory(InventoryType.EQUIPPED)).thenReturn(mock(Inventory.class));
            doAnswer(i -> {
                job[0] = i.getArgument(0);
                return null;
            }).when(chr).changeJob(org.mockito.ArgumentMatchers.any());
            Bot b = new Bot();
            b.solo.job(chr, 0);
            verify(chr).changeJob(Job.WARRIOR);
            verify(chr).getRemainingAp(); // BotBuild.spend ran as a Warrior
            assertTrue(BotData.notes(0).startsWith("plan: 100 110 111 112\nbuild: "), BotData.notes(0)); // spend stored his variant
            assertEquals(List.of(100, 110, 111, 112), BotSolo.plan(0));
            BotData.notes(0, "plan: 100 120\n");
            assertEquals(List.of(100, 120), BotSolo.plan(0));
        } finally {
            BotData.CACHE.clear();
        }
    }

    @Test
    void aMagicianAdvancesAtEightTheOthersWaitForTen() {
        BotData.CACHE.clear();
        try (var db = org.mockito.Mockito.mockStatic(tools.DatabaseConnection.class)) {
            db.when(tools.DatabaseConnection::getConnection).thenReturn(mock(java.sql.Connection.class, org.mockito.Answers.RETURNS_DEEP_STUBS));
            AbstractPlayerInteraction pi = mock(AbstractPlayerInteraction.class);
            when(pi.canGetFirstJob(anyInt())).thenReturn(true);
            when(pi.canHoldAll(anyList(), anyList())).thenReturn(true);
            Client client = mock(Client.class);
            when(client.getAbstractPlayerInteraction()).thenReturn(pi);
            for (int[] t : new int[][]{{1, 200, 8, 1}, {2, 100, 9, 0}, {3, 400, 10, 1}}) {
                Character chr = mock(Character.class);
                when(chr.getId()).thenReturn(t[0]);
                when(chr.getJob()).thenReturn(Job.BEGINNER);
                when(chr.getLevel()).thenReturn(t[2]);
                when(chr.getClient()).thenReturn(client);
                when(client.getPlayer()).thenReturn(chr);
                when(chr.getRemainingSps()).thenReturn(new int[10]);
                when(chr.getInventory(InventoryType.EQUIPPED)).thenReturn(mock(Inventory.class));
                BotData.notes(t[0], "plan: " + t[1] + "\n");
                Bot b = new Bot();
                b.bot = chr;
                b.solo.job(chr, 0);
                verify(chr, org.mockito.Mockito.times(t[3])).changeJob(Job.getById(t[1]));
            }
        } finally {
            BotData.CACHE.clear();
        }
    }

    @Test
    void residentsWithNobodyAroundScatterOverTheBestMaps() {
        java.util.Set<Integer> picked = new java.util.HashSet<>();
        for (int i = 0; i < 60; i++) {
            picked.add(BotSolo.choose(100000000, 40, WARRIOR, false, Set.of(), Set.of(), Set.of(), Map.of()));
        }
        assertTrue(picked.size() >= 3, "picked " + picked);
    }

    @Test
    void theEmptierFittingMapIsPickedAndAnOverCapMapIsLeft() {
        int a = 104040001, b = 104040002, level = 12;
        assertTrue(BotZones.fits(level, a) && BotZones.fits(level, b));
        BotTravel.Fighter f = BotTrainingSpreadTest.fighter(level);
        Map<Integer, Integer> load = Map.of(a, BotZones.capOf(a) * 9 / 10, b, BotZones.capOf(b) / 10);
        int picksA = 0, picksB = 0;
        Bot.rng = new java.util.Random(5);
        try {
            for (int i = 0; i < 400; i++) {
                int m = BotSolo.choose(100000000, level, f, true, Set.of(), Set.of(), Set.of(), load, i * 31L);
                picksA += m == a ? 1 : 0;
                picksB += m == b ? 1 : 0;
            }
        } finally {
            Bot.rng = null;
        }
        assertTrue(picksB > 3 * picksA, "crowded " + picksA + " empty " + picksB);
        for (int i = 0; i < 20; i++) {
            assertTrue(BotSolo.choose(100000000, level, f, true, Set.of(), Set.of(), Set.of(), Map.of(a, BotZones.capOf(a)), i * 31L, a) != a, "stayed on a map over its cap");
        }
    }

    @Test
    void aMapThatBeatHimIsSkippedForHalfAnHourAndANormalLeaveDoesNotShortenIt() throws Exception {
        Bot b = new Bot();
        b.bot = mock(Character.class);
        when(b.bot.getMapId()).thenReturn(103000101);
        java.lang.reflect.Field f = BotSolo.class.getDeclaredField("choice");
        f.setAccessible(true);
        f.setInt(b.solo, 103000101);
        b.solo.lost(1000);
        assertEquals(1000 + BotSolo.LOST_MS, b.avoid.get(103000101));
        b.solo.leave(2000);
        assertEquals(1000 + BotSolo.LOST_MS, b.avoid.get(103000101));
    }

    @Test
    void noFreeMobOnTheWayDoesNotGiveUpTheTrainingMap() throws Exception {
        Bot b = new Bot();
        b.bot = mock(Character.class);
        java.lang.reflect.Field f = BotSolo.class.getDeclaredField("choice");
        f.setAccessible(true);
        f.setInt(b.solo, 103000101);
        when(b.bot.getMapId()).thenReturn(103000000);
        b.solo.leave(1000);
        assertTrue(b.avoid.isEmpty());
        when(b.bot.getMapId()).thenReturn(103000101);
        b.solo.leave(1000);
        assertEquals(1000 + BotSolo.AVOID_MS, b.avoid.get(103000101));
    }

    @Test
    void anotherControllersTripEndingIsNoFailureOfHisOwn() throws Exception {
        Character chr = mock(Character.class);
        when(chr.getMap()).thenReturn(mock(server.maps.MapleMap.class));
        when(chr.getJob()).thenReturn(Job.BEGINNER);
        when(chr.getLevel()).thenReturn(5);
        when(chr.getClient()).thenReturn(mock(Client.class));
        when(chr.getMapId()).thenReturn(100000000);
        Bot b = new Bot();
        b.bot = chr;
        for (String n : new String[]{"restUntil", "bookAt", "capAt", "retryAt"}) {
            java.lang.reflect.Field f = BotSolo.class.getDeclaredField(n);
            f.setAccessible(true);
            f.setLong(b.solo, 1_000_000);
        }
        for (String n : new String[]{"choice", "choiceLevel", "ourDest"}) {
            java.lang.reflect.Field f = BotSolo.class.getDeclaredField(n);
            f.setAccessible(true);
            f.setInt(b.solo, n.equals("choiceLevel") ? 5 : 100030300);
        }
        b.travel.to(120000000); // an errand takes the trip, then ends
        b.solo.tick(1000);
        b.travel.cancel();
        b.solo.tick(2000);
        b.solo.tick(3000);
        assertTrue(b.avoid.isEmpty(), "avoided " + b.avoid);
    }

    @Test
    void dyingOnTheWayDropsTheTrainingMapButDyingOnItDoesNot() throws Exception {
        Character chr = mock(Character.class);
        Bot b = new Bot();
        b.bot = chr;
        java.lang.reflect.Field f = BotSolo.class.getDeclaredField("choice");
        f.setAccessible(true);
        f.setInt(b.solo, 800010000);
        when(chr.getMapId()).thenReturn(800010000);
        b.solo.died(1000);
        assertTrue(b.avoid.isEmpty());
        when(chr.getMapId()).thenReturn(801010000);
        b.solo.died(1000);
        assertEquals(1000 + BotSolo.LOST_MS, b.avoid.get(800010000));
    }

    @Test
    void aNewActivityDoesNotTurnHisTripToTheTrainingMapIntoAnOrder() throws Exception {
        Bot b = new Bot();
        java.lang.reflect.Field choice = BotSolo.class.getDeclaredField("choice");
        java.lang.reflect.Field ourDest = BotSolo.class.getDeclaredField("ourDest");
        choice.setAccessible(true);
        ourDest.setAccessible(true);
        choice.setInt(b.solo, 100030300);
        ourDest.setInt(b.solo, 100030300);
        b.travel.to(100030300);
        b.solo.resume();
        assertFalse(b.travel.active());
        b.travel.to(120000000); // an order stays
        b.solo.resume();
        assertTrue(b.travel.active());
    }

    @Test
    void noFreeSpotSendsHimToSitInTownThenHeTriesAgain() throws Exception {
        Character chr = mock(Character.class);
        server.maps.MapleMap town = mock(server.maps.MapleMap.class);
        when(town.isTown()).thenReturn(true);
        when(chr.getMap()).thenReturn(town);
        when(chr.getJob()).thenReturn(Job.BEGINNER);
        when(chr.getLevel()).thenReturn(5);
        when(chr.getChair()).thenReturn(-1);
        when(chr.getInventory(InventoryType.SETUP)).thenReturn(mock(Inventory.class));
        Bot b = new Bot();
        b.bot = chr;
        b.solo.afk(chr, 1000);
        assertTrue(b.solo.tick(1000 + BotSolo.AFK_MIN_MS - 1)); // still sitting
        verify(chr, org.mockito.Mockito.atLeastOnce()).getInventory(InventoryType.SETUP); // BotChair.sit tried
        java.lang.reflect.Field f = BotSolo.class.getDeclaredField("retryAt");
        f.setAccessible(true);
        long retry = f.getLong(b.solo);
        assertTrue(retry >= 1000 + BotSolo.AFK_MIN_MS && retry <= 1000 + BotSolo.AFK_MAX_MS);
    }

    @Test
    void heDoesNotRestInAFieldNorOnATripToTheTownHisWalkIsAfterTheRest() throws Exception {
        Character chr = mock(Character.class);
        server.maps.MapleMap field = mock(server.maps.MapleMap.class);
        when(chr.getMap()).thenReturn(field);
        when(chr.getJob()).thenReturn(Job.BEGINNER);
        when(chr.getLevel()).thenReturn(5);
        Bot b = new Bot();
        b.bot = chr;
        when(chr.getMapId()).thenReturn(100000000);
        for (String n : new String[]{"restUntil", "bookAt", "capAt"}) {
            java.lang.reflect.Field f = BotSolo.class.getDeclaredField(n);
            f.setAccessible(true);
            f.setLong(b.solo, 1_000_000);
        }
        for (String n : new String[]{"choice", "choiceLevel"}) {
            java.lang.reflect.Field f = BotSolo.class.getDeclaredField(n);
            f.setAccessible(true);
            f.setInt(b.solo, n.equals("choice") ? 100000000 : 5);
        }
        assertFalse(b.solo.tick(1000)); // in a field with nowhere to go: no rest among the mobs
        server.maps.MapleMap town = mock(server.maps.MapleMap.class);
        when(town.isTown()).thenReturn(true);
        when(chr.getMap()).thenReturn(town);
        b.travel.to(120000000);
        assertFalse(b.solo.tick(1000)); // on the trip to the town: the trip walks
    }

    @Test
    void aFewBotsStayBeginners() {
        long perma = java.util.stream.IntStream.range(0, 3000).filter(BotBuild::permaRoll).count();
        assertTrue(perma > 15 && perma < 50, perma + " perma beginners of 3000");
    }

    /** Every map of his band full on every channel: he takes one off it rather than going to town (owner: they use the maps). */
    @Test
    void withHisBandFullEverywhereHeMakesDoWithAMapOffIt() {
        int level = 10, from = 100000000;
        BotTravel.Fighter f = BotTrainingSpreadTest.fighter(level);
        BotTravel.Fighter tough = f.withMaxHp(f.maxHp() * BotTravel.SURVIVE_HITS / BotSolo.CLASSIC_HITS);
        Map<Integer, Integer> load = new java.util.HashMap<>();
        for (int m : BotTravelMap.reach(from, false, true).keySet()) {
            if (BotZones.trainable(m, BotTravelMap.node(m).mobs()) && BotSolo.suits(m, level, f, tough, 0)) {
                load.put(m, BotZones.capOf(m));
            }
        }
        assertTrue(load.size() > 20, "his band: " + load.size() + " maps");
        BotSolo.Settle r = BotSolo.settle(from, level, f, false, Set.<Integer>of(), Set.<Integer>of(), 1L, -1, null, 0, 1, List.of(1, 2), ch -> load, ch -> Set.<Integer>of(), true, true);
        assertTrue(r.map() >= 0 && !load.containsKey(r.map()), "picked " + r.map());
    }

    /** Live: with his band full a lv 14 took Korean Folk Town's Moon Bunny and Hodori maps (mobs lv 25+) and died there with potions left, ~600 an hour. */
    @Test
    void aFullBandDoesNotSendHimToMobsFarAboveHim() {
        for (int map : new int[]{222010000, 222010100, 103000104, 106010101}) {
            assertFalse(BotZones.fits(14, map, BotSolo.STRETCH), "lv 14 stretched to " + map + " (mobs lv " + BotZones.mean(map) + ")");
            BotTravel.Fighter f = BotTrainingSpreadTest.fighter(30); // geared well enough to "kill" them, as the live ones were
            assertFalse(BotSolo.suits(map, 14, f, f, BotSolo.STRETCH), "lv 14 makes do on " + map + " (mobs lv " + BotZones.mean(map) + ")");
        }
        assertTrue(BotZones.fits((int) BotZones.mean(100020000) + BotZones.BAND_ABOVE + BotSolo.STRETCH, 100020000, BotSolo.STRETCH), "an easier map is still his to make do with");
    }

    /** Owner: no HP potion and no mesos for one, he trains on easier maps (his band BROKE_EASIER levels lower) until he can buy some. */
    @Test
    void aBrokeBotWithNoPotionsTrainsOnEasierMaps() {
        int level = 30, from = 100000000;
        BotTravel.Fighter f = BotTrainingSpreadTest.fighter(level);
        double usual = 0, broke = 0;
        java.util.Random was = server.bot.Bot.rng;
        try {
            for (long taste = 1; taste <= 40; taste++) { // a weighted draw: the bands overlap, so one pick each can land either way; each pair draws the same number
                server.bot.Bot.rng = new java.util.Random(taste);
                BotSolo.Settle u = BotSolo.settle(from, level, f, false, Set.<Integer>of(), Set.<Integer>of(), taste, -1, null, 0, 1, List.of(1), ch -> Map.of(), ch -> Set.<Integer>of(), true, true);
                server.bot.Bot.rng = new java.util.Random(taste);
                BotSolo.Settle b = BotSolo.settle(from, level - BotSolo.BROKE_EASIER, f, false, Set.<Integer>of(), Set.<Integer>of(), taste, -1, null, 0, 1, List.of(1), ch -> Map.of(), ch -> Set.<Integer>of(), true, true);
                assertTrue(u.map() >= 0 && b.map() >= 0);
                usual += BotZones.mean(u.map());
                broke += BotZones.mean(b.map());
            }
        } finally {
            server.bot.Bot.rng = was;
        }
        assertTrue(broke < usual, "broke maps lv " + broke / 40 + " vs usual lv " + usual / 40);
    }

    /** Live: lv 12-15 bots picked Korean Folk Town fresh (no stretch) because they 'kill' its easy mobs, and its lv-40 ones they never fight killed them ~450 an hour. */
    @Test
    void mobsHeNeverFightsKeepHimOffTheMap() {
        BotTravel.Fighter f = BotTrainingSpreadTest.fighter(14);
        BotTravel.Fighter geared = new BotTravel.Fighter(new server.bot.fight.BotFight.Attacker(100, 40, 4.0, 80, 3, 130, 14, 1302000, 6, 0, 0), 8000, 60, 30, 30, f.body()); // a lv 14 the model has 'surviving' their hits (live bots did)
        for (int map : new int[]{222010000, 222010100, 222010101, 222010001, 222010102}) {
            String mobs = BotTravelMap.node(map).mobs().stream().map(id -> id + ":" + BotTravelMap.mob(id).level()).toList().toString();
            assertFalse(BotSolo.suits(map, 14, f, geared), "lv 14 on " + map + " " + mobs);
        }
    }
}
