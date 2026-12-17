package server.bot.shop;

import client.Character;
import client.Client;
import client.Job;
import client.Skill;
import client.SkillFactory;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.game.GameConstants;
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

/** A 4th-job Aran bot buys the mastery book his build wants at Sly (2290126-2290139 and the Maple Warrior pair) and reads it; the SP it frees goes in. */
@Tag("sim")
class BotAranBookSimTest {
    private static final int PRICE = 5_000_000;
    private static final int[] BOOK_SKILLS = {21120002, 21120001, 21121003, 21120005, 21120004, 21120006, 21120007, 21121000};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void everyAranBookIsInItemWzForHisSkillAtTwentyAndThirty() throws Exception {
        try (BotSim s = new BotSim(false, 140010000, new Point(250, 215), new Point(150, 215), Job.ARAN4, 120)) {
            books();
        }
    }

    private static void books() {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        Map<Integer, List<Integer>> masters = new java.util.TreeMap<>();
        for (int id = 2290000; id <= 2290152; id++) {
            Map<String, Integer> d = ii.getSkillStats(id, Job.ARAN4.getId());
            if (d != null && d.get("skillid") != 0 && d.get("skillid") / 10000 == 2112) {
                masters.computeIfAbsent(d.get("skillid"), k -> new ArrayList<>()).add(d.get("masterLevel"));
            }
        }
        for (int skill : BOOK_SKILLS) {
            assertEquals(List.of(20, 30), masters.get(skill).stream().sorted().toList(), "books of " + skill + " " + masters);
        }
    }

    @Test
    void aranBuysReadsAndSpends() throws Exception {
        try (BotSim s = new BotSim(false, 140010000, new Point(250, 215), new Point(150, 215), Job.ARAN4, 120)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Character bot = s.bot;
            List<ShopItem> stock = new ArrayList<>();
            for (int id = 2290000; id <= 2290152; id++) {
                Map<String, Integer> d = ItemInformationProvider.getInstance().getSkillStats(id, bot.getJob().getId());
                if (d != null && d.get("skillid") != 0) {
                    stock.add(new ShopItem((short) 1, id, PRICE, 0));
                }
            }
            Shop sly = Mockito.mock(Shop.class);
            Mockito.when(sly.getItems()).thenReturn(stock);
            Mockito.doAnswer(i -> {
                Client c = i.getArgument(0);
                c.getPlayer().gainMeso(-PRICE, false);
                c.getPlayer().getInventory(InventoryType.USE).addItem(new Item(i.<Integer>getArgument(2), (short) 0, (short) 1));
                return null;
            }).when(sly).buy(Mockito.any(Client.class), Mockito.anyShort(), Mockito.anyInt(), Mockito.anyShort());
            Mockito.when(ShopFactory.getInstance().getShop(2080001)).thenReturn(sly);

            List<Integer> want = BotBuild.bookSkills(bot);
            assertTrue(want.containsAll(List.of(21120001, 21120002, 21121003)), "a fresh Aran wants the books of his three master-10 skills: " + want);
            bot.gainSp(200, GameConstants.getSkillBook(bot.getJob().getId()), false);
            BotBuild.spend(bot);
            int masters = masters(bot, want), sp = bot.getRemainingSp();
            for (int i = 0; i < 40 && masters(bot, want) == masters; i++) { // a book can fail (its success rate): he buys again
                bot.gainMeso(PRICE, false);
                BotShop.book(bot);
            }
            assertTrue(masters(bot, want) > masters, "a book raised a master level");
            assertTrue(bot.getRemainingSp() < sp, "the freed SP went in");
        }
    }

    private static int masters(Character c, List<Integer> skills) {
        int n = 0;
        for (int id : skills) {
            Skill sk = SkillFactory.getSkill(id);
            n += c.getMasterLevel(sk);
        }
        return n;
    }
}
