package server.bot;

import client.BuddylistEntry;
import client.Job;
import client.inventory.InventoryType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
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
        BotShop.SHOPS.clear();
        try (BotSim s = fresh(100000000)) {
            ShopFactory sf = ShopFactory.getInstance();
            Shop shop = sf.getShopForNPC(1);
            Mockito.when(sf.getShopForNPC(Mockito.anyInt())).thenReturn(null);
            Mockito.when(sf.getShopForNPC(1011100)).thenReturn(shop);
            assertTrue(BotShop.npcs(s.map).stream().anyMatch(n -> n.getId() == 1011100), "the pharmacist is found behind the Market");
            assertTrue(s.run(180_000, () -> BotShop.count(BotShop.uses(s.bot), BotShop.Kind.HP) > 0), "he buys HP potions in town");
            assertTrue(s.bot.getMeso() < 50_000);
            BotShop.SHOPS.clear();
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
            assertTrue(s.self.resting());
            s.run(120_000, () -> false);
            int on = nav.platformAt(s.bot.getPosition());
            boolean calm = !nav.mobPlatforms(s.map).contains(on);
            assertTrue(calm || s.self.travel.active(), "rests on a calm platform or walks to town; mode " + s.self.mode() + ", platform " + on);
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
}
