package server.bot;

import server.bot.move.BotNav;
import server.bot.shop.BotShopData;

import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;

/** Low on potions with mesos in the bag: the potion run starts and he is back stocked within the limits. */
@Tag("eval")
class BotEvalRestock {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterAll
    static void report() throws Exception {
        BotEval.report("restock");
    }

    static List<BotEval.Case> cases() {
        return BotEval.cases("low potions (restock)", new int[]{100020000});
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void lowPotionsRestocks(BotEval.Case c) throws Exception {
        try (BotSim s = BotEval.hunt(c)) {
            for (short slot = 1; slot <= 96; slot++) {
                s.bot.getInventory(InventoryType.USE).removeSlot(slot);
            }
            s.bot.getInventory(InventoryType.USE).addItem(new Item(2000002, (short) 0, (short) 5));
            s.bot.getInventory(InventoryType.USE).addItem(new Item(2000003, (short) 0, (short) 5));
            s.bot.gainMeso(200_000, false);
            BotNav nav = BotNav.of(s.map);
            int home = nav.platformAt(s.bot.getPosition());
            BotNav.Plat quiet = nav.near(home, s.bot.getPosition(), 6).stream().filter(pl -> pl.id() != home).findFirst().orElseThrow();
            for (server.life.Monster m : new ArrayList<>(s.map.getAllMonsters())) { // a run needs a platform without mobs to wait on
                if (nav.platformAt(m.getPosition()) == quiet.id()) {
                    s.map.removeMapObject(m);
                }
            }
            BotProbe p = BotEval.lastProbe = new BotProbe(s);
            double[] began = {-1};
            int hp0 = BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP);
            boolean[] bought = {false};
            s.run(BotEval.RESTOCK_DONE_S_MAX * 1000L, () -> {
                p.tick();
                if (began[0] < 0 && s.self.shopper.running()) {
                    began[0] = p.seconds();
                }
                bought[0] = BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP) > hp0;
                return bought[0];
            });
            List<String> fails = new ArrayList<>();
            if (!s.tickErrors.isEmpty()) {
                fails.add("Bot.tick threw " + BotProbe.where(s.tickErrors.get(0)));
            }
            if (began[0] < 0 || began[0] > BotEval.RESTOCK_START_S_MAX) {
                fails.add("potion run " + (began[0] < 0 ? "never started" : "started after " + began[0] + "s"));
            }
            if (!bought[0]) {
                fails.add("not restocked within " + BotEval.RESTOCK_DONE_S_MAX + "s (HP potions " + hp0 + " -> " + BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP) + ")");
            }
            BotEval.record(c.toString(), fails, String.format("run started %.1fs, HP potions %d -> %d in %.1fs, plats %s", began[0], hp0,
                    BotShopData.count(BotShopData.uses(s.bot), BotShopData.Kind.HP), p.seconds(), p.platforms));
        }
    }
}
