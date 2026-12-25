package server.bot;

import client.Job;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.move.BotNav;
import server.bot.shop.BotPotion;
import server.ItemInformationProvider;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A scroll, an equip, a throwing star or an NX card on the floor beats the fight: taken within 5 s of the drop with mobs around, but never at the price of dropping under the potion line. */
@Tag("sim")
class BotPrizeSimTest {
    private static final int MAP = 104040000;
    private static final long WITHIN_MS = 5000;
    private static final int SCROLL = 2040002, EQUIP = 1302000, STAR = 2070000, NX_CARD = 4031865;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static BotSim hunt(long seed) throws Exception {
        return hunt(MAP, seed);
    }

    private static BotSim hunt(int map, long seed) throws Exception {
        BotSim s = BotEval.hunt(new BotEval.Case("prize", new BotEval.Spec(Job.FIGHTER, 40, map), map, seed));
        s.run(60_000, () -> mobNear(s, 250));
        return s;
    }

    private static boolean mobNear(BotSim s, int px) {
        Point p = s.bot.getPosition();
        return s.map.getAllMonsters().stream().anyMatch(m -> m.isAlive() && Math.abs(m.getPosition().x - p.x) <= px && Math.abs(m.getPosition().y - p.y) <= 60);
    }

    /** Drops `id` dx px from the bot on its platform, owned by the bot; the drop's clock starts now. */
    private static MapItem drop(BotSim s, int id, int dx) {
        BotNav nav = BotNav.of(s.map);
        Point p = s.bot.getPosition();
        return drop(s, id, BotEval.stand(s, nav.plats.get(nav.platformAt(p)), p.x + dx));
    }

    private static MapItem drop(BotSim s, int id, Point at) {
        Point p = s.bot.getPosition();
        Item item = id / 1_000_000 == 1 ? ItemInformationProvider.getInstance().getEquipById(id) : new Item(id, (short) 0, (short) 1);
        Monster from = s.map.getAllMonsters().stream().filter(Monster::isAlive).findFirst().orElseThrow();
        s.map.spawnItemDrop(from, s.bot, item, at, (byte) 0, false);
        for (MapObject o : s.map.getMapObjectsInRange(p, Double.POSITIVE_INFINITY, List.of(MapObjectType.ITEM))) {
            if (o instanceof MapItem it && it.getItemId() == id && !it.isPickedUp()) {
                it.setDropTime(BotClock.now());
                return it;
            }
        }
        throw new IllegalStateException("drop not on the map");
    }

    @Test
    void prizeIsTakenWithin5sWhileMobsAreAround() throws Exception {
        StringBuilder out = new StringBuilder();
        for (long seed = 1; seed <= 3; seed++) {
            for (int id : new int[]{SCROLL, EQUIP, STAR, NX_CARD}) {
                for (int dx : new int[]{-160, 160}) {
                    try (BotSim s = hunt(seed)) {
                        assertTrue(mobNear(s, 250), "setup: no mob near him");
                        MapItem it = drop(s, id, dx);
                        long t0 = BotClock.now();
                        boolean got = s.run(10_000, it::isPickedUp);
                        long took = BotClock.now() - t0;
                        out.append(String.format("%n[prize] seed %d item %d dx %d: %s in %d ms", seed, id, dx, got ? "taken" : "NOT taken", took));
                        assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw " + s.tickErrors);
                        assertTrue(got && took <= WITHIN_MS, "BUG: item " + id + " dx " + dx + " seed " + seed + " " + (got ? "taken only after " + took + " ms" : "never taken") + " | " + new BotProbe(s).decisions());
                    }
                }
            }
        }
        System.out.println(out);
    }

    /** A prize on the next ledge, within a screen (past the hop limit too): he climbs or drops to it inside the 5 s as well. */
    @Test
    void prizeOnTheNextLedgeIsTakenWithin5s() throws Exception {
        int tried = 0;
        for (int map : BotEval.HUNT_MAPS) {
            try (BotSim s = hunt(map, 1)) {
                BotNav nav = BotNav.of(s.map);
                Point p = s.bot.getPosition();
                int here = nav.platformAt(p);
                BotNav.Plat ledge = nav.plats.values().stream().filter(pl -> pl.id() != here && nav.bfs(here).get(pl.id()) != null && nav.bfs(here).get(pl.id()).from() == here
                        && Math.abs(Math.max(pl.x1() + 30, Math.min(pl.x2() - 30, p.x)) - p.x) <= 400 && Math.abs(pl.y() - p.y) <= 300).findFirst().orElse(null);
                if (ledge == null) {
                    continue;
                }
                tried++;
                MapItem it = drop(s, SCROLL, BotEval.stand(s, ledge, Math.max(ledge.x1() + 30, Math.min(ledge.x2() - 30, p.x))));
                long t0 = BotClock.now();
                boolean got = s.run(10_000, it::isPickedUp);
                long took = BotClock.now() - t0;
                System.out.println("[prize] ledge map " + map + " " + (got ? "taken" : "NOT taken") + " in " + took + " ms");
                assertTrue(got && took <= WITHIN_MS, "BUG: ledge drop " + (got ? "taken only after " + took + " ms" : "never taken") + " | " + new BotProbe(s).decisions());
            }
        }
        assertTrue(tried > 0, "setup: no ledge on the screen");
    }

    @Test
    void underThePotionLineHeDrinksFirstAndTakesItAfterwards() throws Exception {
        try (BotSim s = hunt(7)) {
            assertTrue(mobNear(s, 250), "setup: no mob near him");
            int line = BotPotion.hpLine(s.bot.getJob().getId(), s.bot.getCurrentMaxHp(), 0);
            s.bot.updateHpMp(line - 1, s.bot.getMp());
            BotSim.setField(s.self.heal, "drinkAt", BotClock.now() + 2000);
            MapItem it = drop(s, SCROLL, 160);
            BotProbe p = new BotProbe(s);
            long[] safeAt = {0};
            boolean got = s.run(15_000, () -> {
                boolean low = s.bot.getHp() < line;
                assertFalse(low && p.decisions().contains("loot " + it.getObjectId()), "BUG: went for the drop at HP " + s.bot.getHp() + " under the line " + line);
                if (!low && safeAt[0] == 0) {
                    safeAt[0] = BotClock.now();
                }
                return it.isPickedUp();
            });
            long took = BotClock.now() - safeAt[0];
            System.out.println("[prize] under the line: taken " + took + " ms after he was back over it");
            assertTrue(got && safeAt[0] > 0, "never taken | " + p.decisions());
            assertTrue(took <= WITHIN_MS, "BUG: taken " + took + " ms after he was safe");
        }
    }
}
