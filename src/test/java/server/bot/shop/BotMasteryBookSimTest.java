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

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A 4th-job bot buys the mastery book his build wants at Sly and reads it; the SP it frees goes in. */
@Tag("sim")
class BotMasteryBookSimTest {
    private static final int PRICE = 5_000_000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void heroBuysReadsAndSpends() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.HERO, 120)) {
            Mockito.when(Server.getInstance().getCurrentTime()).thenAnswer(i -> BotClock.now());
            Character bot = s.bot;
            List<ShopItem> stock = new ArrayList<>();
            for (int id = 2290000; id <= 2290152; id++) {
                Map<String, Integer> d = ItemInformationProvider.getInstance().getSkillStats(id, bot.getJob().getId());
                if (d != null && d.get("skillid") != 0) {
                    stock.add(new ShopItem((short) 1, id, PRICE, 0));
                }
            }
            assertTrue(stock.size() > 10, "Item.wz has the Hero's books: " + stock.size());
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
            assertTrue(!want.isEmpty(), "a fresh Hero wants books");
            bot.gainSp(200, GameConstants.getSkillBook(bot.getJob().getId()), false);
            BotBuild.spend(bot); // all he can spend without a book: the rest waits on master levels
            int masters = masters(bot, want), sp = bot.getRemainingSp();
            for (int i = 0; i < 40 && masters(bot, want) == masters; i++) { // a book can fail (its success rate): he buys again
                bot.gainMeso(PRICE, false);
                s.self.shopper.book(bot);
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
