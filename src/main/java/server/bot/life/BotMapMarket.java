package server.bot.life;

import client.Character;
import client.inventory.Item;
import net.server.channel.Channel;
import net.server.world.World;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import tools.StringUtil;
import net.server.Server;
import server.bot.BotClock;
import server.bot.shop.BotMarket;
import server.bot.shop.BotMerchant;
import server.bot.shop.BotPlan;
import server.bot.shop.BotValue;
import server.bot.shop.BotWorth;
import server.life.MonsterDropEntry;
import server.life.MonsterInformationProvider;
import server.life.SpawnPoint;
import server.maps.MapleMap;
import config.YamlConfig;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntToLongFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.ToDoubleBiFunction;
import java.util.function.ToLongFunction;

/**
 * The market side of the training-map choice (BotSolo.choose): what a kill is worth at ledger prices (after the NPC floor), how much a persona lets drops
 * count against exp, the drop-only items his plan needs (a farm goal), and the field boss a grinder camps. Pure over the seams so tests run without a server.
 */
public final class BotMapMarket {
    // Behaviour constants, not game formulas: the share of a map's worth that is drops (the rest is exp)
    static final double[] TYPE_WEIGHT = {0.4, 0.3, 0.15}; // BotLife.Type LAZY, CAREFUL, AGGRESSIVE: the pushing leveler weighs exp most
    static final double GRINDER_WEIGHT = 0.6, MERCHANT_WEIGHT = 0.8;
    static final double BOSS_MIN_WEIGHT = GRINDER_WEIGHT; // only grinders and merchants camp bosses
    static final long CAMP_MS = BotSolo.BORED_MAX_MS; // a camp claim lapses after one stay on a map (a bot that logged out)
    private static final int ROLL_MAX = 999999;

    /** `kill` is the mesos one kill of a mob pays on a map (0 for a boss he may not camp), `need` the item of his plan a mob drops (0 none), `learned` the scale his own stays there put on a map's worth (BotMapLearn). */
    public record Market(double weight, ToDoubleBiFunction<Integer, Integer> kill, IntUnaryOperator need, IntToDoubleFunction learned) {
        public Market(double weight, ToDoubleBiFunction<Integer, Integer> kill, IntUnaryOperator need) {
            this(weight, kill, need, map -> 1);
        }

        /** The same market with `need` kept per mob: for one choice, where the same mobs stand on many maps. */
        Market memo() {
            Map<Integer, Integer> seen = new HashMap<>();
            return new Market(weight, kill, mob -> seen.computeIfAbsent(mob, need::applyAsInt), learned);
        }
    }

    private record Camp(int charId, long until) {
    }

    private static final Map<Integer, Camp> CAMPS = new ConcurrentHashMap<>();
    private static final Map<Integer, int[]> BOSSES = new ConcurrentHashMap<>();
    private static final Map<Integer, double[]> KILLS = new ConcurrentHashMap<>();
    static final long KILL_TTL_MS = 600_000;

    private BotMapMarket() {
    }

    /** The persona's share of drops in a map's worth. */
    static double weight(BotLife.Type type, BotLife.Habit habit, boolean merchant) {
        return merchant ? MERCHANT_WEIGHT : habit.compareTo(BotLife.Habit.HARDCORE) >= 0 ? GRINDER_WEIGHT : TYPE_WEIGHT[type.ordinal()];
    }

    /** Exp and drops each as a share of the best map's, blended by the persona's weight. */
    static double worth(double exp, double drop, double bestExp, double bestDrop, double weight) {
        return (1 - weight) * (bestExp > 0 ? exp / bestExp : 0) + weight * (bestDrop > 0 ? drop / bestDrop : 0);
    }

    /** Mesos one kill pays: meso drops plus each item at `price` (per piece, the ledger's fair value floored at the NPC), by its chance with the server's multipliers. */
    static double kill(List<MonsterDropEntry> drops, boolean boss, double dropRate, double mesoRate, ToLongFunction<Integer> price) {
        double sum = 0;
        for (MonsterDropEntry d : drops) {
            if (d.questid != 0 || d.chance <= 0) {
                continue;
            }
            double p = Math.min(1, d.chance * MapleMap.dropMultiplier(d.itemId, boss, true) * dropRate / ROLL_MAX);
            double qty = Math.max(1, (d.Minimum + d.Maximum) / 2.0);
            sum += p * qty * (d.itemId == 0 ? mesoRate : price.applyAsLong(d.itemId));
        }
        return sum;
    }

    private static final Map<Integer, long[]> PRICES = new ConcurrentHashMap<>();

    /** The ledger's price of one piece, never under what the NPC pays (kept KILL_TTL_MS); 0 without the server's data. */
    public static long price(int itemId) {
        long now = BotClock.now();
        long[] p = PRICES.get(itemId);
        if (p == null || now - p[1] > KILL_TTL_MS) {
            try {
                BotWorth.Quote q = BotWorth.quote(new Item(itemId, (short) 0, (short) 1), null);
                p = new long[]{Math.max(q.fair(), q.npcSell()), now};
            } catch (RuntimeException | LinkageError e) {
                p = new long[]{0, now};
            }
            PRICES.put(itemId, p);
        }
        return p[0];
    }

    /** The field boss of a map and the seconds its spawn point waits: {mob id, mobTime}; {0, 0} for none. A boss with a timer the server treats as a real respawn (SpawnPoint). */
    public static int[] boss(int map) {
        return BOSSES.computeIfAbsent(map, m -> {
            Data life = BotTravelMap.map(m) == null ? null : BotTravelMap.map(m).getChildByPath("life");
            for (Data l : life == null ? List.<Data>of() : life) {
                int id = Integer.parseInt(DataTool.getString(l.getChildByPath("id")));
                int time = DataTool.getInt("mobTime", l, 0);
                if ("m".equals(DataTool.getString(l.getChildByPath("type"))) && time >= SpawnPoint.FIELD_BOSS_MIN_MOB_TIME && wzBoss(id)) {
                    return new int[]{id, time};
                }
            }
            return new int[]{0, 0};
        });
    }

    private static boolean wzBoss(int id) {
        Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(id + ".img", '0', 11));
        return d != null && d.getChildByPath("info") != null && DataTool.getIntConvert("boss", d.getChildByPath("info"), 0) > 0;
    }

    /** How long a field boss stays dead on this server. */
    static long respawnMs() {
        return SpawnPoint.FIELD_BOSS_RESPAWN_MILLIS;
    }

    /**
     * The market for a pick. `perKill` is mesos per kill of a mob; `need` the item of his plan a mob drops; `due` the ms until a map's boss is up; `taken` whether
     * another bot camps the map. A boss counts only for grinders and merchants, when it is up within its respawn timer and nobody else camps it.
     */
    static Market market(double weight, IntToDoubleFunction perKill, IntUnaryOperator need, IntToLongFunction due, IntPredicate taken) {
        return new Market(weight, (map, mob) -> mob == boss(map)[0] && (weight < BOSS_MIN_WEIGHT || due.applyAsLong(map) > respawnMs() || taken.test(map)) ? 0 : perKill.applyAsDouble(mob), need);
    }

    /** His market: persona weight, ledger prices, the items his plan wants that only drop (no NPC sells them), the live boss and the camp claims. Null (exp alone) without the server's data. */
    public static Market of(Character c) {
        try {
            double w = weight(BotLife.type(c.getId()), BotLife.habit(c.getAccountID()), BotMerchant.is(c.getId()));
            List<BotMarket.Want> wants = BotPlan.of(c).wants();
            Map<Integer, Integer> shop = BotValue.shopPrices();
            IntUnaryOperator need = mob -> drops(mob).stream().filter(d -> d.questid == 0 && !shop.containsKey(d.itemId) && wants.stream().anyMatch(x -> x.target().fits(d.itemId)))
                    .mapToInt(d -> d.itemId).findFirst().orElse(0);
            int me = c.getId(), ch = c.getClient().getChannel();
            long now = BotClock.now();
            Market m = market(w, BotMapMarket::killValue, need, map -> due(map, ch), map -> !free(map, me, now));
            return new Market(m.weight(), m.kill(), m.need(), map -> BotMapLearn.factor(me, map, w));
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** A drop table the database cannot give is no drops: the choice falls back to exp, it does not fail. */
    private static List<MonsterDropEntry> drops(int mob) {
        try {
            return MonsterInformationProvider.getInstance().retrieveDrop(mob);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static double killValue(int mob) {
        long now = BotClock.now();
        double[] k = KILLS.get(mob);
        if (k == null || now - k[1] > KILL_TTL_MS) {
            var w = YamlConfig.config.worlds.get(0);
            boolean boss = MonsterInformationProvider.getInstance().isBoss(mob);
            k = new double[]{kill(drops(mob), boss, boss ? w.boss_drop_rate : w.drop_rate, w.meso_rate, BotMapMarket::price), now};
            KILLS.put(mob, k);
        }
        return k[0];
    }

    /** Ms until the boss of `map` is up on his channel: 0 when it stands or the map is not loaded (it spawns when someone enters), else its respawn timer. */
    private static long due(int map, int ch) {
        World w = Server.getInstance().getWorld(BotCreate.WORLD);
        Channel c = w == null ? null : w.getChannel(ch);
        if (c == null || !c.getMapFactory().isMapLoaded(map)) {
            return 0;
        }
        return c.getMapFactory().getMap(map).getMonsterById(boss(map)[0]) != null ? 0 : respawnMs();
    }

    /** True when nobody else holds the camp of `map`. */
    static boolean free(int map, int charId, long now) {
        Camp c = CAMPS.get(map);
        return c == null || c.until() <= now || c.charId() == charId;
    }

    /** He camps `map` if it is a boss map he gets value from; any earlier camp of his lapses. */
    static void camp(int map, int charId, Market m, long now) {
        CAMPS.values().removeIf(c -> c.charId() == charId);
        int boss = boss(map)[0];
        if (boss > 0 && m != null && m.kill().applyAsDouble(map, boss) > 0 && free(map, charId, now)) {
            CAMPS.put(map, new Camp(charId, now + CAMP_MS));
        }
    }

    /** The item of his plan that a mob on `map` drops (0 for none): his farm goal there. */
    static int target(int map, Market m) {
        for (int mob : BotTravelMap.node(map).mobs()) {
            int item = m.need().applyAsInt(mob);
            if (item > 0) {
                return item;
            }
        }
        return 0;
    }

    static void reset() {
        CAMPS.clear();
        KILLS.clear();
        PRICES.clear();
    }
}
