package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;

class BotPlanScrollMemoTest {
    private static final int SCROLL = BotPlanTest.SCROLL;

    private static void list(Character c, InventoryType t, List<Item> items) {
        Inventory inv = c.getInventory(t);
        Mockito.when(inv.iterator()).thenAnswer(i -> items.iterator());
        Mockito.when(inv.list()).thenReturn(items);
    }

    private static int planned(AtomicInteger plans, Character c, Item s, long price) {
        BotPlan.of(c);
        plans.set(0);
        BotPlan.judge(c, s, 1, price, 0);
        return plans.get();
    }

    @Test
    void memoAnswersLikeAFreshPlanAndRecomputesWhenHisInputsChange() {
        AtomicInteger plans = new AtomicInteger();
        try (var db = BotPlanTest.noRows();
             MockedStatic<BotPrices> pr = Mockito.mockStatic(BotPrices.class);
             MockedStatic<BotValue> v = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<BotScrolls> sc = Mockito.mockStatic(BotScrolls.class)) {
            pr.when(() -> BotPrices.perceived(any(), any())).thenReturn(70_000L);
            pr.when(() -> BotPrices.fair(any())).thenReturn(70_000L);
            v.when(BotValue::shopPrices).thenReturn(Map.of(SCROLL, 70_000));
            v.when(() -> BotValue.shopPrice(anyInt())).thenAnswer(i -> (int) i.getArgument(0) == SCROLL ? 70_000 : -1);
            sc.when(() -> BotScrolls.plan(any(Character.class), any(), any(), anyMap(), any())).thenAnswer(i -> {
                plans.incrementAndGet();
                return List.of(new BotScrolls.Step(SCROLL, -11, false));
            });
            BotPlan.reset();
            Character c = BotPlanTest.bot(961, 1, 10_000_000, false);
            BotPlan.stale(961);
            Equip worn = new Equip(1040000, (short) -5, 7);
            List<Item> equipped = new ArrayList<>(List.of(worn));
            List<Item> use = new ArrayList<>();
            list(c, InventoryType.EQUIPPED, equipped);
            list(c, InventoryType.USE, use);
            Item s = new Item(SCROLL, (short) 1, (short) 1);

            BotPlan.Verdict first = BotPlan.judge(c, s, 1, 50_000, 0);
            assertEquals(first, BotPlan.judge(c, s, 1, 50_000, 0));
            assertEquals(0, planned(plans, c, s, 50_000), "same him, same price: kept");
            BotPlan.reset();
            plans.set(0);
            assertEquals(first, BotPlan.judge(c, s, 1, 50_000, 0), "a fresh plan says the same");
            assertEquals(1, plans.get());

            assertEquals(1, planned(plans, c, s, 51_000), "another price");
            worn.setUpgradeSlots((byte) 6);
            assertEquals(1, planned(plans, c, s, 50_000), "slots changed");
            worn.setLevel((byte) 1);
            assertEquals(1, planned(plans, c, s, 50_000), "scroll count changed");
            Mockito.when(c.getMeso()).thenReturn(9_000_000);
            assertEquals(1, planned(plans, c, s, 50_000), "mesos changed");
            use.add(new Item(2040001, (short) 1, (short) 1));
            assertEquals(1, planned(plans, c, s, 50_000), "a scroll added");
            assertEquals(0, planned(plans, c, s, 50_000));
        }
    }
}
