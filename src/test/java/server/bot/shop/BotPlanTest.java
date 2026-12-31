package server.bot.shop;

import client.Character;
import client.Job;
import client.inventory.Inventory;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;

class BotPlanTest {
    static final int SCROLL = 2043001;

    static BotPlan.Ranked ranked(int id, long price, double gain, boolean star) {
        return new BotPlan.Ranked(new BotMarket.Want(new BotOrders.Target(Set.of(id), BotOrders.Cat.NONE, 0, 0, 0, ""), 1, price * 8 / 10, price), price, gain, star);
    }

    @Test
    void underTheReserveNothingIsWanted() {
        BotPlan p = new BotPlan(100, 200, List.of(ranked(1, 50, 1, false)));
        assertEquals(0, p.spendable());
        assertEquals(List.of(), p.wants());
    }

    @Test
    void aTargetHoldsHalfBackAndStarsComeFirst() {
        BotPlan p = new BotPlan(1_100, 100, List.of(ranked(1, 100, 1, false), ranked(2, 5_000, 2, false), ranked(3, 300, 0, true)));
        assertEquals(1_000, p.spendable());
        assertEquals(500, p.allowance());
        assertEquals(List.of(3, 2, 1), p.wants().stream().map(w -> w.target().ids().iterator().next()).toList());
        assertEquals(1_000, p.wants().get(1).limit(), "the target is capped at spendable");
        assertEquals(1_000, new BotPlan(1_000, 0, List.of(ranked(1, 100, 1, false))).allowance());
    }

    static Character bot(int id, int account, long mesos, boolean permit) {
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getId()).thenReturn(id);
        Mockito.when(c.getAccountID()).thenReturn(account);
        Mockito.when(c.getMeso()).thenReturn((int) mesos);
        Mockito.when(c.getJob()).thenReturn(Job.BEGINNER);
        Mockito.when(c.getLevel()).thenReturn(50);
        for (InventoryType t : InventoryType.values()) {
            Inventory inv = Mockito.mock(Inventory.class);
            List<Item> items = t == InventoryType.CASH && permit ? List.of(new Item(5140000, (short) 1, (short) 1)) : List.of();
            Mockito.when(inv.iterator()).thenAnswer(i -> items.iterator());
            Mockito.when(inv.list()).thenReturn(items);
            Mockito.when(inv.getNumFreeSlot()).thenReturn((short) 10);
            Mockito.when(c.getInventory(t)).thenReturn(inv);
        }
        return c;
    }

    /** Every query: no rows. */
    static MockedStatic<tools.DatabaseConnection> noRows() {
        MockedStatic<tools.DatabaseConnection> db = Mockito.mockStatic(tools.DatabaseConnection.class);
        db.when(tools.DatabaseConnection::getConnection).thenAnswer(i -> Mockito.mock(java.sql.Connection.class, Mockito.RETURNS_DEEP_STUBS));
        return db;
    }

    interface Body {
        void run();
    }

    static void market(Body body) {
        try (MockedStatic<tools.DatabaseConnection> db = BotPlanTest.noRows();
             MockedStatic<BotPrices> pr = Mockito.mockStatic(BotPrices.class);
             MockedStatic<BotValue> v = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<BotScrolls> sc = Mockito.mockStatic(BotScrolls.class)) {
            pr.when(() -> BotPrices.perceived(any(), any())).thenReturn(70_000L);
            pr.when(() -> BotPrices.fair(any())).thenReturn(70_000L);
            pr.when(() -> BotPrices.storeCap(any())).thenReturn(Long.MAX_VALUE);
            v.when(BotValue::shopPrices).thenReturn(Map.of(SCROLL, 70_000));
            v.when(() -> BotValue.shopPrice(anyInt())).thenAnswer(i -> (int) i.getArgument(0) == SCROLL ? 70_000 : -1);
            sc.when(() -> BotScrolls.plan(any(Character.class), any(), any(), anyMap())).thenReturn(List.of(new BotScrolls.Step(SCROLL, -11, false)));
            body.run();
        }
    }

    @Test
    void plannedScrollUnderTheShopPriceIsBoughtOverItIsNot() {
        market(() -> {
            Character c = bot(901, 1, 10_000_000, false);
            BotPlan.stale(901);
            Item s = new Item(SCROLL, (short) 1, (short) 1);
            assertEquals(new BotPlan.Verdict(BotPlan.Kind.USE, 69_999), BotPlan.judge(c, s, 1, 50_000, 0));
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, s, 1, 80_000, 0));
        });
    }

    @Test
    void limitIsJudgesLimitAndTellsWhyNot() {
        market(() -> {
            Character c = bot(901, 1, 10_000_000, false);
            BotPlan.stale(901);
            Item s = new Item(SCROLL, (short) 1, (short) 1);
            assertEquals(new BotPlan.Cap(BotPlan.Why.OK, BotPlan.judge(c, s, 1, 50_000, 0).limit()), BotPlan.limit(c, s, 1, 50_000, 0, 1), "at a price he takes");
            assertEquals(new BotPlan.Cap(BotPlan.Why.OK, 69_999), BotPlan.limit(c, s, 1, 80_000, 0, 1), "a little over: the same limit, not a share of the ask");
            assertEquals(BotPlan.Why.NO_USE, BotPlan.limit(c, new Item(5000000, (short) 1, (short) 1), 1, 50_000, 0, 1).why(), "nothing he wants");
            assertEquals(BotPlan.Why.NO_USE, BotPlan.limit(c, s, 1, 50_000, 901, 1).why(), "his own stall");
            Character broke = bot(904, 1, 10_000, false);
            BotPlan.stale(904);
            assertEquals(BotPlan.Why.CANT_AFFORD, BotPlan.limit(broke, s, 1, 50_000, 0, 1).why(), "wants it, cannot pay");
            Character full = bot(905, 1, 10_000_000, false);
            Mockito.when(full.getInventory(InventoryType.USE).getNumFreeSlot()).thenReturn((short) 0);
            assertEquals(BotPlan.Why.NO_SLOT, BotPlan.limit(full, s, 1, 50_000, 0, 1).why());
        });
    }

    @Test
    void aPlannedScrollHeHoldsIsNotBoughtAgain() {
        market(() -> {
            Character c = bot(904, 1, 10_000_000, false);
            BotPlan.stale(904);
            Mockito.when(c.getItemQuantity(SCROLL, false)).thenReturn(1);
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, new Item(SCROLL, (short) 1, (short) 1), 1, 50_000, 0));
        });
    }

    @Test
    void ownAccountUntradeableCashAndQuestItemsAreSkipped() {
        market(() -> {
            Character c = bot(902, 7, 10_000_000, false);
            BotPlan.stale(902);
            Item s = new Item(SCROLL, (short) 1, (short) 1);
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, s, 1, 50_000, 902), "his own stall");
            var world = Mockito.mock(net.server.world.World.class, Mockito.RETURNS_DEEP_STUBS);
            Character alt = bot(903, 7, 0, false);
            Mockito.when(world.getPlayerStorage().getCharacterById(903)).thenReturn(alt);
            Mockito.when(c.getWorldServer()).thenReturn(world);
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, s, 1, 50_000, 903), "same account");
            Item locked = new Item(SCROLL, (short) 1, (short) 1);
            locked.setFlag((short) ItemConstants.UNTRADEABLE);
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, locked, 1, 50_000, 0));
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, new Item(5000000, (short) 1, (short) 1), 1, 1, 0), "cash");
            assertTrue(ItemInformationProvider.getInstance().isQuestItem(4031064));
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(c, new Item(4031064, (short) 1, (short) 1), 1, 1, 0), "quest");
            assertEquals(BotPlan.Kind.USE, BotPlan.judge(c, s, 1, 50_000, 0).kind());
        });
    }

    @Test
    void underTheReserveOrAFullBagNothingIsBought() {
        market(() -> {
            Character broke = bot(904, 1, 40_000, false);
            BotPlan.stale(904);
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(broke, new Item(SCROLL, (short) 1, (short) 1), 1, 50_000, 0), "price over spendable");
            Character full = bot(905, 1, 10_000_000, false);
            Mockito.when(full.getInventory(InventoryType.USE).getNumFreeSlot()).thenReturn((short) 0);
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(full, new Item(SCROLL, (short) 1, (short) 1), 1, 50_000, 0));
        });
    }

    @Test
    void flipOnlyThroughItsGate() {
        int item = 4006001; // Summoning Rock: no use to him
        int id = 1000;
        while (!BotMerchant.is(id) || new Random(id * 0x9E3779B97F4A7C15L + item).nextDouble() >= BotMerchant.FLIP.seen()) {
            id++;
        }
        int plain = 1000;
        while (BotMerchant.is(plain) || BotTrade.trader(plain) == BotTrade.Trader.GENEROUS) {
            plain++;
        }
        int fid = id, pid = plain;
        market(() -> {
            Item rock = new Item(item, (short) 1, (short) 1);
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(bot(fid, 1, 10_000_000, true), new Item(4000000, (short) 1, (short) 1), 1, 1_000, 0), "junk ETC: nobody buys a snail shell from him");
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(bot(pid, 1, 10_000_000, true), rock, 1, 1_000, 0), "owner: only a merchant flips; the rest buy what they use");
            BotPlan.Verdict v = BotPlan.judge(bot(fid, 1, 10_000_000, true), rock, 1, 1_000, 0);
            assertEquals(BotPlan.Kind.FLIP, v.kind());
            assertTrue(v.limit() <= Math.round(BotMerchant.FLIP.buy() * 70_000));
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(bot(fid, 1, 10_000_000, true), rock, 1, 65_000, 0), "not a steal");
            assertEquals(BotPlan.Verdict.SKIP, BotPlan.judge(bot(fid, 1, 3_000, true), rock, 1, 1_000, 0), "over a quarter of spendable");
        });
    }
}
