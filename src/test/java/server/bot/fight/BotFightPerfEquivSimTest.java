package server.bot.fight;

import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotSim;
import server.bot.move.BotNav;
import server.bot.shop.BotPotion;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Per-step mob snapshot, platform and bounds memo, and the threat-only potion scan give what the per-call scans gave. */
@Tag("sim")
class BotFightPerfEquivSimTest {
    private static final int PIG = 4240000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static List<Monster> oldInBox(BotTarget t, MapleMap map, Rectangle box, Point pos, int cap) {
        List<Monster> out = new ArrayList<>();
        Rectangle feetBelow = new Rectangle(box.x, box.y, box.width, 10_000);
        for (MapObject o : map.getMapObjectsInRect(feetBelow, List.of(MapObjectType.MONSTER))) {
            if (o instanceof Monster m && BotHit.reaches(m, box) && t.farmable(m)) {
                out.add(m);
            }
        }
        out.sort(Comparator.comparingInt(m -> Math.abs(m.getPosition().x - pos.x)));
        return out.subList(0, Math.min(cap, out.size()));
    }

    private static List<Monster> oldFought(MapleMap map, Point pos) {
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformAt(pos);
        List<Monster> out = new ArrayList<>();
        for (Monster m : map.getAllMonsters()) {
            if (here >= 0 && nav.platformAt(m.getPosition()) == here) {
                out.add(m);
            }
        }
        return out;
    }

    @Test
    void snapshotInBoxAndThreatScanEqualTheOldScans() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.FIGHTER, 40).live(7)) {
            MapleMap map = s.self.bot().getMap();
            List<Monster> mobs = new ArrayList<>();
            for (int x = 100; x < 1100; x += 70) {
                mobs.add(s.mob(PIG, x, 215));
            }
            Bot b = s.self;
            BotHeal heal = new BotHeal(b);
            BotNav nav = BotNav.of(map);
            Random r = new Random(11);
            int hits = 0;
            int threats = 0;
            for (int round = 0; round < 150; round++) {
                if (round % 2 == 0) {
                    server.bot.BotClock.advance(1); // a new millisecond: the snapshot is read again; odd rounds share the last one
                }
                if (round % 25 == 24) {
                    Monster dead = mobs.get(r.nextInt(mobs.size()));
                    map.killMonster(dead, s.self.bot(), false, (short) 0);
                }
                for (int i = 0; i < mobs.size(); i++) {
                    if (r.nextInt(5) == 0) {
                        b.target.ignored.put(mobs.get(i).getObjectId(), r.nextBoolean() ? Long.MAX_VALUE : 0L);
                    }
                }
                List<Monster> all = b.target.monsters(map);
                assertSame(BotMobSnap.of(map), BotMobSnap.of(map), "one snapshot per millisecond");
                assertEquals(map.getAllMonsters(), all, "same mobs, same order");
                for (int i = 0; i < all.size(); i++) {
                    assertEquals(nav.platformAt(all.get(i).getPosition()), b.target.platAt(i, nav), "platform memo");
                }
                for (int k = 0; k < 20; k++) {
                    Point pos = new Point(r.nextInt(1200), 150 + r.nextInt(150));
                    Rectangle box = new Rectangle(r.nextInt(1000), 100 + r.nextInt(200), 30 + r.nextInt(400), 30 + r.nextInt(200));
                    int cap = 1 + r.nextInt(4);
                    List<Monster> want = oldInBox(b.target, map, box, pos, cap);
                    hits += want.isEmpty() ? 0 : 1;
                    assertEquals(want, b.target.inBox(map, box, pos, cap), "round " + round + " box " + box);
                    if (k == 10) { // a kill inside the step: the snapshot still lists it, every user tests isAlive
                        map.killMonster(mobs.get(r.nextInt(mobs.size())), s.self.bot(), false, (short) 0);
                    }
                    for (int def : new int[]{0, 40, 300}) {
                        int top = BotPotion.strongestHit(oldFought(map, pos), def, def / 2, 20, b.hurt.body());
                        int got = BotPotion.strongestHit(heal.fought(map, pos), def, def / 2, 20, b.hurt.body());
                        assertEquals(top, got, "threat scan at " + pos);
                        threats += top > 0 ? 1 : 0;
                    }
                }
            }
            assertTrue(hits > 100 && threats > 100, "the scenario must find mobs: " + hits + " boxes, " + threats + " threats");
        }
    }

    @Test
    void actionCodeMapHasTheFirstIndexOfEveryName() throws Exception {
        java.lang.reflect.Field f = BotTiming.class.getDeclaredField("CODES");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> codes = (List<String>) f.get(null);
        for (String c : codes) {
            assertEquals(codes.indexOf(c), BotTiming.code(c), c);
        }
        assertEquals(-1, BotTiming.code("noSuchAction"));
    }

    @Test
    void zeroRollMoveMemoEqualsTheComputation() {
        for (int skill : new int[]{0, 1001004, 1001005, 5001003, 4001334, 3101005, 2301002})
            for (int weapon : new int[]{0, 1302000, 1492002, 1452000, 1382000, 1472000})
                for (int level : new int[]{1, 35, 39, 99})
                    for (int speed = 2; speed <= 9; speed++) {
                        BotTiming.Move want = BotTiming.compute(skill, weapon, level, speed, false, 0);
                        assertEquals(want, BotTiming.move(skill, weapon, level, speed, false, 0), "miss " + skill + "/" + weapon + "/" + level + "/" + speed);
                        assertEquals(want, BotTiming.move(skill, weapon, level, speed, false, 0), "hit");
                        assertEquals(BotTiming.compute(skill, weapon, level, speed, true, 0), BotTiming.move(skill, weapon, level, speed, true, 0), "prone is not memoised");
                    }
    }

    private static MapItem oldNearest(Bot b, MapleMap map, Point pos, boolean hop) {
        MapItem best = null;
        int bestCost = Integer.MAX_VALUE;
        int here = BotNav.of(map).platformAt(pos);
        for (MapObject o : map.getMapObjectsInRange(pos, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
            if (o instanceof MapItem it && !it.isPickedUp() && it.canBePickedBy(b.bot()) && !BotLoot.belongsToPlayer(map, b.bot(), it) && it.age() >= BotLoot.PICK_MS / 2 && b.bot().needQuestItem(it.getQuest(), it.getItemId())
                    && (it.getOwnerId() <= 0 || it.getOwnerId() == b.bot().getId() || b.bot().isPartyMember(it.getOwnerId()) || BotLoot.abandoned(map, it))
                    && b.target.ignored.getOrDefault(it.getObjectId(), 0L) <= server.bot.BotClock.now()
                    && (it.getMeso() > 0 || client.inventory.manipulator.InventoryManipulator.checkSpace(b.bot().getClient(), it.getItemId(), it.getItem().getQuantity(), "") && !server.bot.shop.BotSupply.junk(b.bot(), it.getItem()))) {
                int dx = Math.abs(it.getPosition().x - pos.x), dy = Math.abs(it.getPosition().y - pos.y);
                boolean same = BotNav.of(map).platformAt(it.getPosition()) == here;
                boolean prize = BotLoot.prized(it);
                int cost = (same ? dx : dx + dy + 150) - (prize ? 100_000 : 0);
                if ((same || (prize ? dx <= server.bot.BotHooks.SCREEN_W / 2 && dy <= server.bot.BotHooks.SCREEN_H / 2 && BotNav.of(map).bfs(here).containsKey(BotNav.of(map).platformAt(it.getPosition())) : (hop || it.age() >= BotLoot.LOOT_LATE_MS) && dx + dy <= BotLoot.LOOT_HOP_PX)) && cost < bestCost) {
                    best = it;
                    bestCost = cost;
                }
            }
        }
        return best;
    }

    @Test
    void sharedDropSnapshotPicksTheSameLootAsTheOldScan() throws Exception {
        try (BotSim s = new BotSim(true, 100020000, new Point(-60, 215), new Point(150, 215)).live(7)) {
            s.self.leader = null;
            Bot second = s.addBot(54, "SimBot2", new Point(-20, 215));
            second.leader = null;
            client.Character human = s.player(77, new Point(150, 215));
            org.mockito.Mockito.when(human.getClient().getPlayer()).thenReturn(human);
            client.Character[] owners = {s.bot, second.bot, human, null};
            Random r = new Random(3);
            List<MapItem> drops = new ArrayList<>();
            int found = 0;
            int varied = 0;
            for (int round = 0; round < 60; round++) {
                if (round % 3 == 0) {
                    client.Character owner = owners[r.nextInt(owners.length)];
                    int itemId = new int[]{4000000, 1302000, 2070000, 2000000}[r.nextInt(4)];
                    s.map.spawnItemDrop(s.bot, owner == null ? s.bot : owner, new client.inventory.Item(itemId, (short) 0, (short) 1), new Point(-200 + r.nextInt(800), 215), (byte) 0, false);
                    for (MapObject o : s.map.getMapObjectsInRange(new Point(), Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
                        if (!drops.contains(o)) {
                            drops.add((MapItem) o);
                            ((MapItem) o).setDropTime(server.bot.BotClock.now() - r.nextInt(20_000));
                        }
                    }
                }
                if (r.nextInt(6) == 0 && !drops.isEmpty()) {
                    drops.get(r.nextInt(drops.size())).setPickedUp(true);
                }
                if (r.nextInt(4) == 0 && !drops.isEmpty()) {
                    s.self.target.ignored.put(drops.get(r.nextInt(drops.size())).getObjectId(), r.nextBoolean() ? Long.MAX_VALUE : 0L);
                }
                if (round % 2 == 0) {
                    server.bot.BotClock.advance(700);
                }
                for (Bot b : List.of(s.self, second)) {
                    for (int k = 0; k < 6; k++) {
                        Point pos = new Point(-200 + r.nextInt(900), 215);
                        boolean hop = r.nextBoolean();
                        MapItem want = oldNearest(b, s.map, pos, hop);
                        assertSame(want, b.loot.nearestLoot(s.map, pos, hop), "round " + round + " bot " + b.bot().getId() + " at " + pos);
                        found += want == null ? 0 : 1;
                        varied += want == null ? 1 : 0;
                    }
                }
            }
            assertTrue(found > 50 && varied > 5, "the scenario must find loot and refuse some: " + found + " picks, " + varied + " none");
        }
    }

    @Test
    void regenAndCureShortcutsKeepTheirAnswers() {
        for (int lvl = 0; lvl <= 1; lvl++) {
            int improved = lvl;
            java.util.function.IntUnaryOperator skill = id -> id == 1000000 ? improved : 0;
            for (long ms = 0; ms <= 20_000; ms += 50) {
                assertEquals(ms >= BotRegen.hpInterval(skill), BotRegen.hpDue(ms, skill), "ms " + ms + " improved " + improved);
            }
        }
    }
}
