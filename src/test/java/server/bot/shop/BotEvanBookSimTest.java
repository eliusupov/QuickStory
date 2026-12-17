package server.bot.shop;

import client.Character;
import client.Client;
import client.Job;
import client.SkillFactory;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopFactory;
import server.ShopItem;
import server.bot.BotClock;
import server.bot.BotSim;
import server.bot.life.BotBuild;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A 10th-growth Evan bot buys Sly's four skill books and the mastery books his build wants (2280026-29, 2290140-52), reads them, and the SP they free goes in. */
@Tag("sim")
class BotEvanBookSimTest {
    private static final int PRICE = 5_000_000;
    private static final int[] SKILLS = {22171003, 22170001, 22181002, 22181003};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void evanBuysReadsAndSpendsHisBooks() throws Exception {
        try (BotSim s = new BotSim(false, 240000002, new Point(250, 275), new Point(150, 275), Job.EVAN10, 160)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Character bot = s.bot;
            List<ShopItem> stock = new ArrayList<>();
            for (int id : List.of(2280026, 2280027, 2280028, 2280029, 2290140, 2290141, 2290142, 2290143, 2290144, 2290145, 2290146, 2290147, 2290148, 2290149, 2290150, 2290151, 2290152, 5620006, 5620007, 5620008)) {
                assertTrue(ItemInformationProvider.getInstance().getSkillStats(id, bot.getJob().getId()).get("skillid") != 0, id + " is not an Evan 10 book");
                stock.add(new ShopItem((short) 1, id, PRICE, 0));
            }
            Shop sly = Mockito.mock(Shop.class);
            Mockito.when(sly.getItems()).thenReturn(stock);
            Mockito.doAnswer(i -> {
                Client c = i.getArgument(0);
                c.getPlayer().gainMeso(-PRICE, false);
                c.getPlayer().getInventory(i.<Integer>getArgument(2) / 10000 == 562 ? InventoryType.CASH : InventoryType.USE).addItem(new Item(i.<Integer>getArgument(2), (short) 0, (short) 1));
                return null;
            }).when(sly).buy(Mockito.any(Client.class), Mockito.anyShort(), Mockito.anyInt(), Mockito.anyShort());
            Mockito.when(ShopFactory.getInstance().getShop(2080001)).thenReturn(sly);

            List<Integer> want = BotBuild.bookSkills(bot);
            assertTrue(want.containsAll(List.of(22170001, 22171003, 22171002, 22181002, 22181003, 22181001, 22181000, 22111001, 22141002, 22140000)), "he wants these books: " + want);
            for (int skill : SKILLS) {
                assertEquals(0, bot.getMasterLevel(SkillFactory.getSkill(skill)), skill + " needs its book");
            }
            bot.gainSp(200, 8, false);
            bot.gainSp(200, 9, false);
            bot.gainSp(200, 2, false);
            bot.gainSp(200, 5, false);
            BotBuild.spend(bot);
            for (int skill : SKILLS) {
                assertEquals(0, bot.getSkillLevel(SkillFactory.getSkill(skill)), skill + " bought without its book");
            }
            for (int i = 0; i < 400; i++) { // a read can fail (its success rate): he buys again
                bot.gainMeso(PRICE, false);
                BotClock.advance(3100); // the cash item gap
                BotShop.book(bot);
            }
            for (int skill : SKILLS) {
                assertEquals(30, bot.getSkillLevel(SkillFactory.getSkill(skill)) + (skill == 22181003 ? 10 : 0), skill + " not maxed: " + bot.getSkillLevel(SkillFactory.getSkill(skill)));
            }
            for (int[] cash : new int[][]{{22111001, 20}, {22141002, 15}, {22140000, 15}}) { // the three cash books
                assertEquals(cash[1], bot.getMasterLevel(SkillFactory.getSkill(cash[0])), cash[0] + " master level");
                assertEquals(cash[1], bot.getSkillLevel(SkillFactory.getSkill(cash[0])), cash[0] + " level");
            }
            assertEquals(10, bot.getMasterLevel(SkillFactory.getSkill(22171000)), "2280003 has no Evan skill: Maple Warrior stays at the 10 the job grants");
            System.out.println("[evan books] SP left " + java.util.Arrays.toString(bot.getRemainingSps()) + " masters " + Map.of(22171003, bot.getMasterLevel(SkillFactory.getSkill(22171003)), 22181002, bot.getMasterLevel(SkillFactory.getSkill(22181002)), 22181003, bot.getMasterLevel(SkillFactory.getSkill(22181003))));
        }
    }
}
