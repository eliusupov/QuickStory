package server.bot;

import client.Character;
import client.Job;
import client.SkillFactory;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.party.BotAlly;
import server.bot.shop.BotShop;
import server.bot.shop.BotShopData;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.maps.MapObject;
import server.life.NPC;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One sim per class family: a seeded level-30 bot of the job hits pigs next to him with a skill of his family (sim mobs do not die). */
@org.junit.jupiter.api.Tag("sim")
class BotFamilySimTest {
    private static final int PIG = 1210100;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @ParameterizedTest
    @EnumSource(value = Job.class, names = {"FIGHTER", "HUNTER", "ASSASSIN", "GUNSLINGER", "FP_WIZARD", "CLERIC", "BRAWLER"})
    void killsWithItsSkills(Job job) throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), job, 30)) {
            for (Item spare : new ArrayList<>(s.bot.getInventory(InventoryType.EQUIP).list())) {
                s.bot.getInventory(InventoryType.EQUIP).removeSlot(spare.getPosition()); // nothing to sell: a seeded bag's spares send him on a shop run before he swings
            }
            List<Monster> mobs = new ArrayList<>();
            for (int x : new int[]{330, 380, 430}) {
                mobs.add(s.mob(PIG, x, 215));
            }
            long hp = mobs.stream().mapToLong(Monster::getHp).sum();
            s.run(8000, () -> skills(s).stream().filter(k -> k != 0).count() >= 5);
            List<Integer> skills = skills(s);
            System.out.println("[family " + job + "] weapon " + s.self.weapon().getItemId() + " attacks " + skills);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(mobs.stream().mapToLong(Monster::getHp).sum() < hp, "BUG: " + job + " never hurt a pig");
            assertTrue(skills.stream().anyMatch(k -> k != 0), "BUG: " + job + " only basic attacks: " + skills);
        }
    }

    @Test
    void heroRushesThroughAPigLine() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.HERO, 120)) {
            s.bot.changeSkillLevel(SkillFactory.getSkill(1121006), (byte) 30, 30, -1);
            for (int x = 300; x <= 450; x += 30) {
                s.mob(PIG, x, 215);
            }
            int[] far = {0};
            s.run(10000, () -> {
                far[0] = Math.max(far[0], s.bot.getPosition().x - 250);
                return skills(s).contains(1121006);
            });
            System.out.println("[rush] attacks " + skills(s) + ", furthest +" + far[0]);
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(skills(s).contains(1121006), "BUG: Rush never picked: " + skills(s));
        }
    }

    @Test
    void hunterStepsBackFromAPigInsideItsMinRange() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(500, 215), new Point(400, 215), Job.HUNTER, 30)) {
            s.mob(PIG, 540, 215);
            int[] back = {0, 0};
            s.run(10000, () -> {
                back[1] += s.self.backstep ? 1 : 0;
                back[0] = Math.max(back[0], 500 - s.bot.getPosition().x);
                return back[0] > 40;
            });
            System.out.println("[backstep] attacks " + skills(s) + ", backstep ticks " + back[1] + ", stepped back " + back[0] + " px");
            assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw: " + s.tickErrors);
            assertTrue(back[0] > 40, "BUG: hunter never stepped back from a pig 40 px away");
        }
    }

    @Test
    void assassinOutOfStarsShopsWhereStarsAreSold() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.ASSASSIN, 30)) {
            for (Item it : new ArrayList<>(s.bot.getInventory(InventoryType.USE).list())) {
                if (it.getItemId() / 10000 == 207) {
                    s.bot.getInventory(InventoryType.USE).removeSlot(it.getPosition());
                }
            }
            assertTrue(BotShop.lowAmmo(s.bot), "no stars left is low");
            Shop stars = Mockito.mock(Shop.class);
            Mockito.when(stars.getItems()).thenReturn(List.of(new ShopItem((short) 1000, 2070000, 500, 0)));
            NPC npc = null;
            for (MapObject o : s.bot.getMap().getReturnMap().getMapObjects()) {
                if (o instanceof NPC n) {
                    npc = n;
                }
            }
            Mockito.when(ShopFactory.getInstance().getShopForNPC(npc.getId())).thenReturn(stars);
            assertSame(stars, BotShopData.ammoShop(s.bot), "the town's star seller, not a potion shop");
        }
    }

    @Test
    void clericHealsWhenAskedInChat() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(-60, 215), new Point(400, 215), 2301002, 10, 2301004, 10)) {
            s.kit(4000, 1500, 0, 0);
            s.bot.setJob(Job.CLERIC);
            Character ally = s.player(2, new Point(100, 215));
            Party p = new Party(1, new PartyCharacter(s.bot));
            p.addMember(new PartyCharacter(s.bot));
            p.addMember(new PartyCharacter(ally));
            s.bot.setParty(p);
            ally.setParty(p);
            s.map.addMapObject(s.bot);
            s.map.addMapObject(ally);
            assertTrue(BotAlly.tick(s.self, BotClock.now()) && ally.hasBuffFromSourceid(2301004), "setup: Bless on him");
            assertTrue(!BotAlly.tick(s.self, BotClock.now() + 10_000), "setup: nobody needs anything");
            assertTrue(BotAlly.ask(s.self, ally, "can i get a heal pls"), "BUG: 'heal' not understood");
            assertTrue(BotAlly.tick(s.self, BotClock.now() + 20_000), "BUG: asked for Heal, nothing cast");
        }
    }

    /** Skill id of every close-range / ranged / magic attack the bot broadcast (0 = basic). Same body layout for all three. */
    private static List<Integer> skills(BotSim s) {
        List<Integer> out = new ArrayList<>();
        int[] ops = {SendOpcode.CLOSE_RANGE_ATTACK.getValue(), SendOpcode.RANGED_ATTACK.getValue(), SendOpcode.MAGIC_ATTACK.getValue()};
        synchronized (s.ownerClient) {
            for (byte[] p : s.ownerClient.got) {
                int op = (p[0] & 0xFF) | (p[1] & 0xFF) << 8;
                if ((op == ops[0] || op == ops[1] || op == ops[2]) && i32(p, 2) == s.bot.getId()) {
                    out.add((p[8] & 0xFF) > 0 ? i32(p, 9) : 0);
                }
            }
        }
        return out;
    }

    private static int i32(byte[] p, int at) {
        return (p[at] & 0xFF) | (p[at + 1] & 0xFF) << 8 | (p[at + 2] & 0xFF) << 16 | (p[at + 3] & 0xFF) << 24;
    }
}
