package server.bot;

import client.Character;
import config.YamlConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** MapleMap.movePlayer keeps the visible-object set the copy-the-whole-map version produced, with objects coming, going and dying. */
class BotMovePlayerEquivTest {
    private static final List<MapObjectType> RANGED = Arrays.asList(MapObjectType.SHOP, MapObjectType.ITEM, MapObjectType.NPC, MapObjectType.MONSTER, MapObjectType.DOOR, MapObjectType.SUMMON, MapObjectType.REACTOR);

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static double range() {
        return YamlConfig.config.server.USE_MAXRANGE ? Double.POSITIVE_INFINITY : 722500;
    }

    private static void oldMove(MapleMap map, Character chr, Point pos) {
        chr.setPosition(pos);
        Map<Integer, MapObject> copy = new HashMap<>();
        for (MapObject o : map.getMapObjects()) {
            copy.put(o.getObjectId(), o);
        }
        for (MapObject mo : chr.getVisibleMapObjects()) {
            if (mo == null) {
                continue;
            }
            if (copy.get(mo.getObjectId()) == mo) {
                if (!chr.isMapObjectVisible(mo)) {
                    if (mo.getType() == MapObjectType.SUMMON || mo.getPosition().distanceSq(chr.getPosition()) <= range()) {
                        chr.addVisibleMapObject(mo);
                        mo.sendSpawnData(chr.getClient());
                    }
                } else if (mo.getType() != MapObjectType.SUMMON && mo.getPosition().distanceSq(chr.getPosition()) > range()) {
                    chr.removeVisibleMapObject(mo);
                    mo.sendDestroyData(chr.getClient());
                }
            } else {
                chr.removeVisibleMapObject(mo);
            }
        }
        for (MapObject mo : map.getMapObjectsInRange(chr.getPosition(), range(), RANGED)) {
            if (!chr.isMapObjectVisible(mo)) {
                mo.sendSpawnData(chr.getClient());
                chr.addVisibleMapObject(mo);
            }
        }
    }

    private static MapObject fake(Map<Integer, MapObject> objs, MapObjectType t, int id, int x) {
        server.maps.AbstractMapObject o = new server.maps.AbstractMapObject() {
            @Override
            public MapObjectType getType() {
                return t;
            }

            @Override
            public void sendSpawnData(client.Client c) {
            }

            @Override
            public void sendDestroyData(client.Client c) {
            }
        };
        o.setObjectId(id);
        o.setPosition(new Point(x, 215));
        objs.put(id, o);
        return o;
    }

    private static Object field(Object o, String name) throws Exception {
        java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static Set<Integer> ids(Character c) {
        Set<Integer> s = new TreeSet<>();
        for (MapObject o : c.getVisibleMapObjects()) {
            s.add(o.getObjectId());
        }
        return s;
    }

    @Test
    void sameVisibleSetAsTheCopyingVersion() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(0, 215), new Point(0, 215))) {
            Random rnd = new Random(5);
            @SuppressWarnings("unchecked")
            Map<Integer, MapObject> objs = (Map<Integer, MapObject>) field(s.map, "mapobjects");
            MapObjectType[] kinds = {MapObjectType.SHOP, MapObjectType.ITEM, MapObjectType.NPC, MapObjectType.MONSTER, MapObjectType.DOOR, MapObjectType.PLAYER, MapObjectType.SUMMON, MapObjectType.REACTOR};
            List<Integer> mobs = new ArrayList<>();
            int next = 800000;
            for (int i = 0; i < 120; i++) {
                fake(objs, kinds[rnd.nextInt(kinds.length)], next, -3000 + rnd.nextInt(7000));
                mobs.add(next++);
            }
            s.mob(1210100, 100, 215);
            Character a = s.bot, b = s.owner;
            for (int step = 0; step < 400; step++) {
                if (step % 7 == 0 && !mobs.isEmpty()) {
                    s.map.removeMapObject(mobs.remove(rnd.nextInt(mobs.size())));
                }
                if (step % 11 == 0) {
                    fake(objs, kinds[rnd.nextInt(kinds.length)], next, -3000 + rnd.nextInt(7000));
                    mobs.add(next++);
                }
                for (MapObject o : b.getVisibleMapObjects()) {
                    b.removeVisibleMapObject(o);
                }
                for (MapObject o : a.getVisibleMapObjects()) {
                    b.addVisibleMapObject(o);
                }
                Point p = new Point(-2000 + rnd.nextInt(5000), rnd.nextInt(400));
                s.map.movePlayer(a, p);
                oldMove(s.map, b, p);
                assertEquals(ids(b), ids(a), "step " + step + " at " + p);
            }
        }
    }

    /** A Free Market sized map (600 players and 400 shops as map objects): prints ms per 1,000 moves for each version. */
    @Test
    void crowdedMapCost() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(0, 215), new Point(0, 215))) {
            @SuppressWarnings("unchecked")
            Map<Integer, MapObject> objs = (Map<Integer, MapObject>) field(s.map, "mapobjects");
            for (int i = 0; i < 1000; i++) {
                fake(objs, i < 600 ? MapObjectType.PLAYER : MapObjectType.SHOP, 900000 + i, i % 40 * 20);
            }
            Character a = s.bot, b = s.owner;
            Random rnd = new Random(3);
            for (int round = 0; round < 3; round++) {
                long t0 = System.nanoTime();
                for (int i = 0; i < 3000; i++) {
                    s.map.movePlayer(a, new Point(rnd.nextInt(800), 215));
                }
                long t1 = System.nanoTime();
                for (int i = 0; i < 3000; i++) {
                    oldMove(s.map, b, new Point(rnd.nextInt(800), 215));
                }
                long t2 = System.nanoTime();
                System.out.printf("PERF movePlayer new %.1f us, copying %.1f us per move%n", (t1 - t0) / 3000e3, (t2 - t1) / 3000e3);
            }
            assertEquals(ids(b).size(), ids(a).size());
        }
    }
}
