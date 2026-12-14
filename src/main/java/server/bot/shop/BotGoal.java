package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import server.ItemInformationProvider;
import server.Shop;
import server.ShopItem;
import server.bot.life.BotZones;
import server.bot.shop.BotGear.Me;
import server.bot.shop.BotGear.Piece;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The goal planner: per gear slot the piece that pays the most damage per meso (BotGear), and the cheapest way to get it: an NPC shop, the market, a crafting
 * NPC, or farming a mob's drop. A drop costs the mesos of the kills it takes (BotValue.farmCost), which is what his time is worth, so the paths compare in mesos.
 */
final class BotGoal {
    /** Declared in the order ties go: a sure NPC buy beats the market, which beats a craft, which beats a farm. */
    enum Source { NPC, MARKET, CRAFT, DROP }

    record Path(Source source, long cost) {
    }

    /** What each way costs for one item, mesos; -1 = no such way. */
    interface Costs {
        long npc(int id);

        /** The market's price, only where trades back it. */
        long market(int id);

        long craft(int id);

        long farm(int id);
    }

    /** A piece he could wear and the way it is got at that cost (the piece's price). */
    record Cand(Piece piece, Path path) {
    }

    /** A goal or its substitute: the piece, how it is got, what wearing it gains in mesos. */
    record Pick(Piece piece, Path path, double gain) {
    }

    // behaviour, not game data
    /** Pieces judged per slot and way: the most damage on him first (then the least taken, then the cheapest). */
    static final int PER_SLOT = 10;

    private BotGoal() {
    }

    /** The cheapest way to get an item; null when none. */
    static Path cheapest(Costs k, int id) {
        Path best = null;
        for (Source s : Source.values()) {
            long cost = switch (s) {
                case NPC -> k.npc(id);
                case MARKET -> k.market(id);
                case CRAFT -> k.craft(id);
                case DROP -> k.farm(id);
            };
            if (cost > 0 && (best == null || cost < best.cost())) {
                best = new Path(s, cost);
            }
        }
        return best;
    }

    /**
     * Per slot: the goal (best damage within ten times what he can spend, so he saves toward it), the substitute (best within what he can spend now) when it
     * differs, and the best drop to farm, which costs time and no mesos.
     */
    static List<Pick> picks(Me me, List<Piece> worn, List<Cand> cands, long spendable, long seed) {
        Map<Integer, Path> path = new HashMap<>();
        List<Piece> money = new ArrayList<>(), farm = new ArrayList<>();
        for (Cand c : cands) {
            path.put(c.piece().id(), c.path());
            (c.path().source() == Source.DROP ? farm : money).add(c.piece());
        }
        BotGear.Score now = BotGear.score(me);
        Map<Integer, Pick> out = new LinkedHashMap<>();
        long[] mesos = {BotGear.targetX(seed) * spendable, spendable, Long.MAX_VALUE};
        List<List<Piece>> pools = List.of(money, money, farm);
        for (int i = 0; i < pools.size(); i++) {
            for (Piece p : BotGear.best(me, worn, pools.get(i), mesos[i], seed).values()) {
                out.putIfAbsent(p.id(), new Pick(p, path.get(p.id()), BotGear.worth(now, BotGear.score(me.swap(BotGear.displaced(worn, p), p)))));
            }
        }
        return new ArrayList<>(out.values());
    }

    /** His own prices: the town shops he reaches, the ledger where it has real trades, the crafting NPC, the drop tables. */
    static Costs costs(Character c, Map<Integer, Long> shop) {
        int reach = c.getLevel() + BotZones.BAND_BELOW;
        return new Costs() {
            @Override
            public long npc(int id) {
                return shop.getOrDefault(id, -1L);
            }

            @Override
            public long market(int id) {
                BotWorth.Quote q = BotWorth.quote(ItemInformationProvider.getInstance().getEquipById(id), null);
                return q.basis() == BotWorth.Basis.TRADES ? q.low() : -1;
            }

            @Override
            public long craft(int id) {
                return BotValue.craftCost(id);
            }

            @Override
            public long farm(int id) {
                return BotValue.farmCost(id, reach);
            }
        };
    }

    /** owner: knowledge gaps, a little: of items his own shops do not sell, a normal player has not heard of this share, a careless one of twice it. Fixed per player and item. */
    static final int UNKNOWN_PCT = 10;

    static boolean knows(long botId, int itemId, boolean ownShop) {
        BotGear.Savvy s = BotGear.savvy(botId);
        if (ownShop || s == BotGear.Savvy.PERFECT) {
            return true;
        }
        int h = (int) Math.floorMod((botId * 31 + itemId) * 0x9E3779B97F4A7C15L >>> 20, 100L);
        return h >= (s == BotGear.Savvy.CARELESS ? 2 : 1) * UNKNOWN_PCT;
    }

    /** Equips of any source he knows of and could wear now, per slot the PER_SLOT doing the most for him, each with its cheapest path. */
    static List<Cand> cands(Character c, Me me, Costs k, Map<Integer, Long> shop, long cap) {
        List<Piece> worn = worn(c, me);
        Set<Integer> ids = new HashSet<>(shop.keySet());
        ids.addAll(BotValue.dropped());
        ids.addAll(BotLedger.traded());
        ids.addAll(BotValue.shopPrices().keySet());
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        Map<Integer, List<Cand>> bySlot = new HashMap<>();
        for (int id : ids) {
            int slot = BotGear.slotOf(id);
            BotGear.Req r = slot == 0 || id / 1000000 != 1 || !BotItems.exists(id) ? null : BotGear.Req.of(id);
            if (r == null || !BotGear.genderFits(id, c.getGender()) || !BotGear.canWear(me, r, id) || !knows(c.getId(), id, shop.containsKey(id))) {
                continue;
            }
            Path p = cheapest(k, id);
            if (p == null || p.source() != Source.DROP && p.cost() > cap) {
                continue;
            }
            bySlot.computeIfAbsent(slot, s -> new ArrayList<>()).add(new Cand(BotGear.piece((Equip) ii.getEquipById(id), slot, me, p.cost(), false), p));
        }
        List<Cand> out = new ArrayList<>();
        Map<Cand, BotGear.Score> score = new java.util.IdentityHashMap<>();
        for (List<Cand> l : bySlot.values()) {
            for (Cand x : l) {
                Piece p = x.piece().ceiling();
                score.put(x, BotGear.score(me.swap(BotGear.displaced(worn, p), p)));
            }
            for (boolean drop : new boolean[]{false, true}) {
                l.stream().filter(x -> (x.path().source() == Source.DROP) == drop)
                        .sorted(Comparator.comparingDouble((Cand x) -> -score.get(x).damage()).thenComparingDouble(x -> score.get(x).taken())
                                .thenComparingLong(x -> x.path().cost()).thenComparingInt(x -> x.piece().id()))
                        .limit(PER_SLOT).forEach(out::add);
            }
        }
        return out;
    }

    /** Prices of the equips the shops he reaches sell (item id -> mesos). */
    static Map<Integer, Long> shopEquips(Character c) {
        Map<Integer, Long> shop = new HashMap<>();
        for (Shop s : BotShopData.equipShops(c)) {
            for (ShopItem i : s.getItems()) {
                if (i.getPrice() > 1 && equip(i.getItemId())) {
                    shop.merge(i.getItemId(), (long) i.getPrice(), Math::min);
                }
            }
        }
        return shop;
    }

    private static boolean equip(int id) {
        return constants.inventory.ItemConstants.getInventoryType(id) == InventoryType.EQUIP;
    }

    /** What he wears, as pieces. */
    static List<Piece> worn(Character c, Me me) {
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(BotGear.piece((Equip) it, it.getPosition(), me, 0, false));
        }
        return worn;
    }
}
