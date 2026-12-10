package server.bot;

import client.BuddylistEntry;
import client.Job;
import client.inventory.InventoryType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.brain.BotBrain;
import server.bot.life.BotSolo;
import server.bot.move.BotNav;
import server.bot.shop.BotShopData;
import server.Shop;
import server.ShopFactory;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A resident fresh from character creation (level 1 Beginner, 50,000 meso, no potions) and a stranger's chat. */
@Tag("sim")
class BotFreshSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static BotSim fresh(int map) throws Exception {
        BotSim s = new BotSim(true, map, new Point(0, 0), new Point(0, 0), Job.BEGINNER, 1);
        for (short slot = 1; slot <= 96; slot++) {
            s.bot.getInventory(InventoryType.USE).removeSlot(slot);
        }
        s.bot.gainMeso(50_000 - s.bot.getMeso(), false);
        s.self.leader = null;
        s.self.solo.off = true;
        return s;
    }

    /** The potion shop sits in a building behind the Market, two portals from the town: only that NPC has a shop here. */
    @Test
    void freshBotBuysPotionsThenFights() throws Exception {
        BotShopData.SHOPS.clear();
        try (BotSim s = fresh(100000000)) {
            ShopFactory sf = ShopFactory.getInstance();
            Shop shop = sf.getShopForNPC(1);
            Mockito.when(sf.getShopForNPC(Mockito.anyInt())).thenReturn(null);
            Mockito.when(sf.getShopForNPC(1011100)).thenReturn(shop);
            assertTrue(BotShopData.npcs(s.map).stream().anyMatch(n -> n.getId() == 1011100), "the pharmacist is found behind the Market");
            assertTrue(s.run(180_000, () -> BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP) > 0), "he buys HP potions in town");
            assertTrue(s.bot.getMeso() < 50_000);
            BotShopData.SHOPS.clear();
        }
        try (BotSim s = fresh(100020000)) {
            s.live(7);
            for (int[] m : s.natives.subList(0, Math.min(8, s.natives.size()))) {
                s.mob(m[0], m[1], m[2]);
            }
            s.kit(s.bot, 200, 50, 30, 0);
            s.run(60_000, () -> false);
            assertFalse(s.attacksOf(s.bot).isEmpty(), "with potions he fights");
        }
    }

    /** Low HP, no potion: he leaves the mobs for a platform none can reach, or heads for town; he never stands where mobs spawn. */
    @Test
    void lowHpWithoutPotionsDoesNotStandAmongMobs() throws Exception {
        try (BotSim s = fresh(100020000)) {
            s.live(11);
            s.bot.gainMeso(-s.bot.getMeso(), false); // broke: no shop run
            for (int[] m : s.natives) {
                s.mob(m[0], m[1], m[2]);
            }
            BotNav nav = BotNav.of(s.map);
            BotNav.Plat busy = nav.plats.values().stream().filter(p -> nav.mobPlatforms(s.map).contains(p.id())).findFirst().orElseThrow();
            s.bot.setPosition(BotEval.stand(s, busy, busy.cx()));
            s.bot.updateMaxHpMaxMp(500, 100);
            s.bot.updateHpMp(5, 100);
            assertTrue(s.self.rest.resting());
            s.run(120_000, () -> false);
            int on = nav.platformAt(s.bot.getPosition());
            boolean calm = !nav.mobPlatforms(s.map).contains(on);
            assertTrue(calm || s.self.travel.active() || s.bot.getMapId() != s.map.getId(), "rests on a calm platform or walks to town; mode " + s.self.mode() + ", platform " + on);
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    /** A death respawn (50 HP, no potion): the trip to his training map stops, he does not walk into the mobs again. */
    @Test
    void lowHpWithoutPotionsDropsHisTripToTheTrainingMap() throws Exception {
        try (BotSim s = fresh(100000000)) {
            s.live(5);
            s.bot.gainMeso(-s.bot.getMeso(), false);
            s.bot.updateMaxHpMaxMp(500, 100);
            s.bot.updateHpMp(5, 100);
            s.self.solo.off = false;
            java.lang.reflect.Field choice = BotSolo.class.getDeclaredField("choice"), ourDest = BotSolo.class.getDeclaredField("ourDest");
            choice.setAccessible(true);
            ourDest.setAccessible(true);
            choice.setInt(s.self.solo, 100010000);
            ourDest.setInt(s.self.solo, 100010000);
            s.self.travel.to(100010000);
            assertTrue(s.self.rest.resting());
            s.run(5_000, () -> false);
            assertFalse(s.self.travel.active(), "no trip while he is low with no potion; mode " + s.self.mode());
            assertTrue(s.tickErrors.isEmpty(), s.tickErrors.toString());
        }
    }

    @Test
    void aStrangersOrderEndsByItselfPartyAndBuddiesKeepTheirs() throws Exception {
        try (BotSim s = fresh(100000000)) {
            var other = s.player(77, new Point(10, 10));
            BotBrain brain = s.self.brain;
            s.self.stay = true;
            brain.ordered("stay", other);
            BotClock.advance(BotBrain.ORDER_MS - 1000);
            brain.expire(BotClock.now());
            assertTrue(s.self.stay, "still holds just before the limit");
            brain.spoke(other);
            BotClock.advance(BotBrain.ORDER_MS - 1000);
            brain.expire(BotClock.now());
            assertTrue(s.self.stay, "his chat renewed it");
            BotClock.advance(2000);
            brain.expire(BotClock.now());
            assertFalse(s.self.stay, "no chat for the limit: back to his own life");

            s.self.stay = true;
            brain.ordered("stay", other);
            brain.ordered("say", other);
            assertTrue(s.self.stay, "a plain say changes nothing");
            s.warp(other, s.mapOf(100000100), new Point(0, 0));
            brain.expire(BotClock.now());
            assertFalse(s.self.stay, "he left the map");

            s.bot.getBuddylist().put(new BuddylistEntry("Pal", "Default Group", 77, 1, true));
            s.self.stay = true;
            brain.ordered("stay", other);
            BotClock.advance(BotBrain.ORDER_MS * 3);
            brain.expire(BotClock.now());
            assertTrue(s.self.stay, "a buddy's order stays");
        }
    }

    /** Twenty fresh residents over four towns: each buys potions, picks a training map and sets off, within three sim minutes. */
    @Test
    void freshResidentsOfFourTownsShopThenHeadOut() throws Exception {
        BotShopData.SHOPS.clear();
        int[] towns = {100000000, 103000000, 101000000, 102000000};
        try (BotSim s = fresh(100000000)) {
            ShopFactory sf = ShopFactory.getInstance();
            Shop shop = sf.getShopForNPC(1);
            Mockito.when(sf.getShopForNPC(Mockito.anyInt())).thenReturn(null);
            for (int npc : new int[]{1011100, 1021100, 1031100, 1051002}) {
                Mockito.when(sf.getShopForNPC(npc)).thenReturn(shop);
            }
            java.util.List<Bot> bots = new java.util.ArrayList<>(java.util.List.of(s.self));
            for (int i = 1; i < 20; i++) {
                bots.add(s.addBot(100 + i, "R" + i, new Point(0, 0), Job.BEGINNER, 1));
            }
            for (int i = 0; i < bots.size(); i++) {
                Bot b = bots.get(i);
                b.leader = null;
                b.solo.off = false;
                for (short slot = 1; slot <= 96; slot++) {
                    b.bot.getInventory(InventoryType.USE).removeSlot(slot);
                }
                b.bot.gainMeso(50_000 - b.bot.getMeso(), false);
                server.maps.MapleMap town = s.mapOf(towns[i % towns.length]);
                s.warp(b.bot, town, new Point(town.getRandomPlayerSpawnpoint().getPosition()));
            }
            long t0 = BotClock.now(), shopped = -1;
            while (BotClock.now() - t0 < 180_000 && (shopped < 0 || bots.stream().anyMatch(b -> b.solo.map() < 0))) {
                s.run(1000, () -> false);
                BotSolo.awaitChoices(); // the training map is chosen on a real thread
                if (shopped < 0 && bots.stream().allMatch(b -> BotShopData.count(BotShopData.uses(b.bot), BotShopData.Kind.HP) > 0)) {
                    shopped = BotClock.now() - t0;
                }
            }
            s.run(10_000, () -> false); // the last to choose sets off on his next ticks
            assertTrue(shopped >= 0 && shopped <= 180_000, "all shopped after " + shopped + " ms");
            for (Bot b : bots) {
                String who = b.bot.getName() + " in " + b.bot.getMapId() + " mode " + b.mode();
                assertTrue(BotShopData.count(BotShopData.uses(b.bot), BotShopData.Kind.HP) > 0, "no potions: " + who);
                assertTrue(b.solo.map() >= 0, "no training map: " + who);
                assertTrue(b.travel.active() || b.bot.getMapId() != towns[bots.indexOf(b) % towns.length], "did not set off: " + who);
            }
        }
    }
}
