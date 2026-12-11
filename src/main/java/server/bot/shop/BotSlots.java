package server.bot.shop;

import client.inventory.Equip;
import client.inventory.Item;
import client.inventory.manipulator.KarmaManipulator;
import constants.id.ItemId;
import constants.inventory.ItemConstants;
import server.ItemInformationProvider;
import server.Trade;
import server.bot.life.BotCashUse;

import java.util.Map;

/** Expected-value rules for the slot business: Vicious' Hammer, Clean Slates, Scissors of Karma, Chaos and White scrolls. Every price is a mesos figure the caller read from the market or the shop. */
final class BotSlots {
    static final int HAMMER_MAX = 2;
    private static final int HORNTAIL_NECKLACE = 1122000;
    private static final int[] CARDS = {ItemId.NX_CARD_100, ItemId.NX_CARD_250};
    private static final int[] CARD_NX = {1000, 2500};

    private BotSlots() {
    }

    /** Mesos of kills one NX costs: the cheapest NX card's farm cost over the NX it pays; -1 when no card has a drop source. */
    static double mesosPerNx() {
        double best = -1;
        for (int i = 0; i < CARDS.length; i++) {
            long farm = BotValue.farmCost(CARDS[i]);
            if (farm > 0 && (best < 0 || farm / (double) CARD_NX[i] < best)) {
                best = farm / (double) CARD_NX[i];
            }
        }
        return best;
    }

    /** Mesos an item costs in NX: its Cash Shop price at what NX costs to farm; -1 unknown. */
    static long nxMesos(int itemId) {
        int nx = BotCashUse.price(itemId);
        double per = nx > 0 ? mesosPerNx() : -1;
        return per > 0 ? Math.round(nx * per) : -1;
    }

    private static volatile long hammer = -1;

    /** The hammer's mesos cost; data and farm rates do not change in a run, so a found value is kept. */
    static long hammerMesos() {
        long h = hammer;
        if (h < 0) {
            h = hammer = nxMesos(BotCashUse.HAMMER);
        }
        return h;
    }

    /** The server's handler takes any equip with fewer than two; the Horntail necklace is the owner's exception. */
    static boolean hammerable(Equip e) {
        return e.getItemId() != HORNTAIL_NECKLACE && BotScrolled.tuc(e.getItemId()) > 0 && e.getVicious() < HAMMER_MAX;
    }

    /** The equip as a market sees it with `slots` free and `vicious` hammers in. */
    static Equip with(Equip e, int slots, int vicious) {
        Equip x = (Equip) e.copy();
        x.setUpgradeSlots((byte) slots);
        x.setVicious((short) vicious);
        return x;
    }

    /** Clean Slate: success%, cursed% (a failure destroys the item with that chance, from Item.wz); null when the id is not one. */
    record Slate(int id, int success, int cursed) {
    }

    static Slate slate(int id) {
        Map<String, Integer> m = ItemConstants.isCleanSlate(id) ? ItemInformationProvider.getInstance().getEquipStats(id) : null;
        return m == null || m.getOrDefault("success", 0) == 0 ? null : new Slate(id, m.get("success"), m.getOrDefault("cursed", 0));
    }

    /**
     * Gain of one clean slate on an item with a failed slot: p x (value with the slot back - value now) - the slate - (1 - p) x cursed x value now.
     * -infinity when the server would refuse it (ItemInformationProvider.canUseCleanSlate).
     */
    static double slateEv(Equip e, Slate s, long price) {
        if (!ItemInformationProvider.getInstance().canUseCleanSlate(e)) {
            return Double.NEGATIVE_INFINITY;
        }
        double p = s.success() / 100.0;
        long now = BotWorth.instance(e);
        long back = BotWorth.instance(with(e, e.getUpgradeSlots() + 1, e.getVicious()));
        return p * (back - now) - price - (1 - p) * s.cursed() / 100.0 * now;
    }

    /** A positive net gain after the fee on it. */
    static boolean pays(double ev) {
        return ev - Trade.getFee(Math.round(Math.max(ev, 0))) > 0;
    }

    /** Scissors of Karma: the item is untradeable only until the scissors (Item.wz tradeAvailable), and it sells for more than the scissors cost to make. */
    static boolean karmaPays(Item item, long scissors) {
        if (!item.isUntradeable() || KarmaManipulator.hasKarmaFlag(item) || !ItemInformationProvider.getInstance().isKarmaAble(item.getItemId()) || scissors < 0) {
            return false;
        }
        long v = BotWorth.unit(item)[0];
        return v - Trade.getFee(v) > scissors;
    }

    /** Gain of one scroll of this chance and price on the free slot: lands (gain scroll) or the slot is spent. */
    static double scrollEv(Equip e, BotScrolls.Scroll s, long price) {
        double p = s.success() / 100.0;
        Equip landed = spent(e);
        BotGear.Stats g = s.gain();
        landed.setLevel((byte) (e.getLevel() + 1));
        landed.setStr((short) (e.getStr() + g.str()));
        landed.setDex((short) (e.getDex() + g.dex()));
        landed.setInt((short) (e.getInt() + g.intl()));
        landed.setLuk((short) (e.getLuk() + g.luk()));
        landed.setWatk((short) (e.getWatk() + g.watk()));
        landed.setMatk((short) (e.getMatk() + g.matk()));
        landed.setAcc((short) (e.getAcc() + g.acc()));
        landed.setAvoid((short) (e.getAvoid() + g.avoid()));
        long now = BotWorth.instance(e);
        return p * BotWorth.instance(landed) + (1 - p) * BotWorth.instance(spent(e)) - now - price;
    }

    private static Equip spent(Equip e) {
        return with(e, e.getUpgradeSlots() - 1, e.getVicious());
    }

    /**
     * Gain of one chaos scroll (BOT-MARKET-DESIGN 2.6) by enumerating its one roll: every useful stat above 0 moves U{-range..range}, floored at 0; the summed move is put
     * on the item's main stat. A failure spends the slot, or keeps it under a white scroll (paid for on top).
     */
    static double chaosEv(Equip e, int success, int range, long price, long white, boolean useWhite) {
        double[] dist = {1};
        int offset = 0;
        for (String key : BotWorth.KEYS) {
            int x = BotWorth.stat(e, key);
            if (x <= 0) {
                continue;
            }
            double[] next = new double[dist.length + 2 * range];
            for (int i = 0; i < dist.length; i++) {
                for (int d = -range; d <= range; d++) {
                    int move = Math.max(0, x + d) - x;
                    next[i + move + range] += dist[i] / (2 * range + 1);
                }
            }
            dist = next;
            offset -= range;
        }
        String main = BotWorth.stat(e, "MAD") > BotWorth.stat(e, "PAD") ? "MAD" : "PAD";
        double after = 0;
        for (int i = 0; i < dist.length; i++) {
            if (dist[i] > 0) {
                after += dist[i] * BotWorth.instance(moved(e, main, i + offset));
            }
        }
        double p = success / 100.0;
        Equip kept = useWhite ? e : spent(e);
        return p * after + (1 - p) * BotWorth.instance(kept) - BotWorth.instance(e) - price - (useWhite ? white : 0);
    }

    private static Equip moved(Equip e, String key, int by) {
        Equip x = with(e, e.getUpgradeSlots() - 1, e.getVicious());
        x.setLevel((byte) (e.getLevel() + 1));
        short v = (short) Math.max(0, BotWorth.stat(e, key) + by);
        if (key.equals("MAD")) {
            x.setMatk(v);
        } else {
            x.setWatk(v);
        }
        return x;
    }

    /** A white scroll is worth its price when the failures it takes back pay: (1 - p) x the slot's value > its price. */
    static boolean whiteWorth(Equip e, int success, long white) {
        double slot = BotWorth.instance(e) - BotWorth.instance(spent(e));
        return (1 - success / 100.0) * slot > white;
    }
}
