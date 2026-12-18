package server.bot.shop;

import client.Character;
import client.Job;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopItem;
import server.bot.BotClock;
import server.bot.BotSim;
import server.maps.PlayerShopItem;

import java.awt.Point;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Free Market of mixed-level bots over 30 sim minutes, on a snapshot of the live server: 60 bots that browsed (level, job, mesos) and 600
 * stall listings (item, ask, fair), the real judge and the real budget. They walk trips of stalls and buy what BotPlan.read wants.
 */
@Tag("sim")
class BotFmSimTest {
    private static final int MAP = 100020000, STALL = 8, TRIP = 8, LOOKS_PER_HALF_HOUR = 22;

    private record Who(int level, int job, long meso) {
    }

    private record Line(int id, int qty, int ask, long fair) {
    }

    private static List<String[]> rows(String name) throws Exception {
        List<String[]> out = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(BotFmSimTest.class.getResourceAsStream(name)))) {
            for (String l; (l = in.readLine()) != null; ) {
                out.add(l.split("\t"));
            }
        }
        return out;
    }

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    /** Looks, buys, NO_MESOS looks, and the mesos each bot ended with against what his supplies need. */
    private record Result(int looks, int bought, int noMesos, int starved, Map<Integer, Integer> boughtByClass) {
    }

    /** What a base-stat copy of an equip a store sells is worth at most: the store's price less 1; MAX otherwise. */
    private static long store(Map<Integer, Integer> shopPrice, int id) {
        Integer p = shopPrice.get(id);
        return ItemConstants.getInventoryType(id) == InventoryType.EQUIP && p != null && p > 1 ? p - 1 : Long.MAX_VALUE;
    }

    private static Result market() throws Exception {
        List<Who> who = new ArrayList<>();
        for (String[] r : rows("fm-bots.tsv")) {
            who.add(new Who(Integer.parseInt(r[0]), Integer.parseInt(r[1]), Long.parseLong(r[2])));
        }
        Map<Integer, Integer> shopPrice = new HashMap<>();
        for (String[] r : rows("/server/bot/shop-stock.tsv")) {
            shopPrice.put(Integer.parseInt(r[0]), Integer.parseInt(r[1]));
        }
        Map<Integer, Long> unitFair = new HashMap<>();
        List<Line> lines = new ArrayList<>();
        for (String[] r : rows("fm-stock.tsv")) {
            int id = Integer.parseInt(r[0]);
            int qty = Integer.parseInt(r[1]);
            long fair = Long.parseLong(r[3]);
            if (Integer.parseInt(r[2]) >= 100) { // a listing under 100 mesos is a wrong price, not a market price
                lines.add(new Line(id, qty, Integer.parseInt(r[2]), fair));
            }
        }
        int looks = 0, bought = 0, noMesos = 0, starved = 0;
        Map<Integer, Integer> byClass = new HashMap<>();
        try (MockedStatic<BotPrices> pr = Mockito.mockStatic(BotPrices.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<BotValue> bv = Mockito.mockStatic(BotValue.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<BotShopData> sd = Mockito.mockStatic(BotShopData.class, Mockito.CALLS_REAL_METHODS);
             BotSim s = new BotSim(true, MAP, new Point(0, 0), new Point(0, 0), Job.getById(who.get(0).job()), who.get(0).level())) {
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            List<List<PlayerShopItem>> stalls = new ArrayList<>();
            List<PlayerShopItem> cur = new ArrayList<>();
            List<Line> shuffled = new ArrayList<>(lines);
            java.util.Collections.shuffle(shuffled, new Random(1));
            for (Line l : shuffled) {
                Item it;
                try {
                    it = ItemConstants.getInventoryType(l.id()) == InventoryType.EQUIP ? ii.getEquipById(l.id()) : new Item(l.id(), (short) 0, (short) l.qty());
                } catch (RuntimeException e) {
                    continue;
                }
                if (it == null) {
                    continue;
                }
                cur.add(new PlayerShopItem(it, (short) 1, l.ask()));
                if (cur.size() == STALL) {
                    stalls.add(cur);
                    cur = new ArrayList<>();
                }
            }

            for (Line l : lines) {
                double scale = ItemConstants.isRechargeable(l.id()) ? l.qty() / (double) Math.max(1, ii.getSlotMax(s.bot.getClient(), l.id())) : l.qty();
                unitFair.put(l.id(), Math.min(store(shopPrice, l.id()), Math.max(1, Math.round(l.fair() / scale))));
            }
            Shop potions = Mockito.mock(Shop.class);
            List<ShopItem> stock = new ArrayList<>();
            for (int id : new int[]{2000000, 2000001, 2000002, 2000003, 2000006}) {
                stock.add(new ShopItem((short) 1, id, shopPrice.get(id), 0));
            }
            Mockito.when(potions.getItems()).thenReturn(stock);
            sd.when(() -> BotShopData.townShop(Mockito.any())).thenReturn(potions);
            pr.when(() -> BotPrices.fair(Mockito.any())).thenAnswer(i -> unitFair.getOrDefault(((Item) i.getArgument(0)).getItemId(), 1L));
            bv.when(BotValue::shopPrices).thenReturn(shopPrice);
            bv.when(() -> BotValue.shopPrice(Mockito.anyInt())).thenAnswer(i -> shopPrice.getOrDefault((int) i.getArgument(0), -1));
            for (List<PlayerShopItem> st : stalls) { // a stall lists a base-stat store equip under the store, as BotAsk does now
                st.replaceAll(p -> new PlayerShopItem(p.getItem(), p.getBundles(), (int) Math.min(p.getPrice(), store(shopPrice, p.getItem().getItemId()))));
            }
            List<Character> bots = new ArrayList<>();
            for (int i = 0; i < who.size(); i++) {
                Who w = who.get(i);
                Character c = i == 0 ? s.bot : s.addBot(500 + i, "B" + i, new Point(0, 0), Job.getById(w.job()), w.level()).bot;
                c.gainMeso((int) (w.meso() - c.getMeso()), false);
                bots.add(c);
            }
            Random rng = new Random(7);
            long[] start = new long[bots.size()];
            for (int i = 0; i < bots.size(); i++) {
                start[i] = bots.get(i).getMeso();
            }
            List<List<PlayerShopItem>> open = new ArrayList<>(stalls);
            for (int round = 0; round < LOOKS_PER_HALF_HOUR / TRIP + 1; round++) {
                BotClock.advance(10 * 60_000L);
                for (int i = 0; i < bots.size(); i++) {
                    Character c = bots.get(i);
                    BotPlan.stale(c.getId());
                    long left = BotPlan.of(c).allowance();
                    for (int k = 0; k < TRIP; k++) {
                        List<PlayerShopItem> stall = open.get(rng.nextInt(open.size()));
                        looks++;
                        if (left <= 0) {
                            noMesos++;
                            continue;
                        }
                        boolean got = false, short_ = false;
                        for (BotPlan.Buy b : BotPlan.read(c, stall, 0, k / (double) TRIP)) {
                            if (b.price() > left || b.price() > c.getMeso()) {
                                short_ = true;
                                continue;
                            }
                            c.gainMeso((int) -b.price(), false);
                            left -= b.price();
                            byClass.merge(b.it().getItem().getItemId() / 10000, 1, Integer::sum);
                            stall.remove(b.it());
                            got = true;
                        }
                        bought += got ? 1 : 0;
                        noMesos += !got && short_ ? 1 : 0;
                        if (open.stream().allMatch(List::isEmpty)) {
                            break;
                        }
                    }
                }
            }
            for (int i = 0; i < bots.size(); i++) {
                starved += bots.get(i).getMeso() < Math.min(start[i], BotPlan.reserve(bots.get(i))) ? 1 : 0;
            }
        }
        System.out.println("FM looks " + looks + " bought " + bought + " (1 in " + (bought == 0 ? 0 : looks / bought) + ") noMesos " + noMesos + " (" + 100 * noMesos / Math.max(1, looks) + "%) starved " + starved + " byClass " + byClass);
        return new Result(looks, bought, noMesos, starved, byClass);
    }

    @Test
    void aMixedLevelMarketBuysAtARealisticRateAndNobodySpendsHisSupplies() throws Exception {
        Result r = market();
        assertTrue(r.bought() * 25 >= r.looks() && r.bought() * 10 <= r.looks() * 2, "buy rate " + r.bought() + "/" + r.looks());
        assertTrue(r.noMesos() * 10 < r.looks(), "NO_MESOS " + r.noMesos() + "/" + r.looks());
        assertTrue(r.starved() == 0, "bots below their supplies reserve: " + r.starved());
    }

    @Test
    void scrollsAreBoughtOnlyWithWhatIsLeftOverTheSuppliesReserve() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> plan = Mockito.mockStatic(BotPlan.class, Mockito.CALLS_REAL_METHODS)) {
            int weapon = s.bot.getInventory(InventoryType.EQUIPPED).getItem((short) -11).getItemId();
            int scroll = 0;
            for (int id = 2044000; id < 2049000 && scroll == 0; id++) {
                BotScrolls.Scroll sc = BotScrolls.scroll(id);
                if (sc != null && sc.success() >= 60 && sc.cursed() == 0 && !sc.gain().equals(new BotGear.Stats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)) && BotScrolls.scrollFits(id, weapon)) {
                    scroll = id;
                }
            }
            assertTrue(scroll != 0, "a scroll fits his weapon");
            Map<Integer, Long> prices = Map.of(scroll, 100_000L);
            List<BotGear.Mob> mobs = BotGear.mobs(2220100);
            plan.when(() -> BotPlan.reserve(Mockito.any())).thenReturn(100_000L);
            s.bot.gainMeso(150_000 - s.bot.getMeso(), false);
            assertTrue(BotScrolls.plan(s.bot, mobs, BotGear.Dials.MID, prices).isEmpty(), "50k over the reserve buys no 100k scroll");
            s.bot.gainMeso(20_000_000, false);
            server.bot.Bot.rng = new java.util.Random() { // the roll takes the last option that pays
                @Override
                public double nextDouble() {
                    return 0.9999;
                }
            };
            assertTrue(!BotScrolls.plan(s.bot, mobs, BotGear.Dials.MID, prices).isEmpty(), "a rich bot does");
        }
    }

    @Test
    void aShortBotNeverSellsAChaosScrollToTheNpcForAFractionOfItsMarketPrice() throws Exception {
        try (BotSim s = new BotSim(true, MAP, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 40);
             MockedStatic<BotPlan> plan = Mockito.mockStatic(BotPlan.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<BotPrices> pr = Mockito.mockStatic(BotPrices.class, Mockito.CALLS_REAL_METHODS)) {
            plan.when(() -> BotPlan.reserve(Mockito.any())).thenReturn(10_000_000L);
            Item chaos = new Item(2049100, (short) 0, (short) 1);
            long npc = ItemInformationProvider.getInstance().getPrice(2049100, 1);
            pr.when(() -> BotPrices.fair(Mockito.any())).thenReturn(20 * npc);
            assertTrue(BotValue.shortOfMesos(s.bot));
            assertTrue(BotValue.fate(s.bot, chaos) == BotValue.Fate.KEEP, "kept for the stall");
            pr.when(() -> BotPrices.fair(Mockito.any())).thenReturn(npc);
            assertTrue(BotValue.fate(s.bot, chaos) == BotValue.Fate.SELL, "sold when the NPC pays what the market does");
        }
    }
}
