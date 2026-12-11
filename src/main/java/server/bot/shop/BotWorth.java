package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.Item;
import server.ItemInformationProvider;

import java.util.LinkedHashMap;
import java.util.Map;

/** What an item instance is worth: one door for value, band and traits. Facade over BotPrices and BotValue for now. */
public final class BotWorth {
    public enum Basis { NPC, CRAFT, SUBSTITUTE, FARM, TRADES }

    public enum Tier { BELOW, AVG, ABOVE, PERFECT_CLEAN, SCROLLED, GODLY }

    public enum Track { NONE, SURE, P60, P10, CHAOS }

    /** Totals for the instance's quantity. fair in low..high; npcSell what an NPC pays; npcBuy the cheapest NPC or craft route (-1 none); useValue what it is worth to the viewer in use (0 none). */
    public record Quote(long fair, long low, long high, double confidence, long npcSell, long npcBuy, Basis basis, long useValue) {
    }

    public record Traits(int slotsTotal, int slotsLeft, int scrollsUsed, int successes, Map<String, Integer> overClean, int points, Track track, Tier tier, String priceStat) {
    }

    private BotWorth() {
    }

    /** viewer null = the market's own view. */
    public static Quote quote(Item item, Character viewer) {
        int id = item.getItemId();
        double u = BotTrade.units(BotTrade.REAL, item);
        BotTrade.Band r = BotPrices.range(item);
        long cap = BotPrices.src.cap(id);
        long use = viewer == null ? 0 : Math.round(BotValue.value(item, viewer.getJob().getId()) * u);
        return new Quote(Math.round(BotPrices.fair(item) * u), Math.round(r.floor() * u), Math.round(r.ceil() * u), BotLedger.confidence(id),
                Math.round(BotPrices.src.npcSell(id) * u), cap > 0 ? Math.round(cap * u) : -1,
                BotPrices.src.shopPrice(id) > 0 ? Basis.NPC : Basis.FARM, use);
    }

    public static Traits traits(Item item) {
        if (!(item instanceof Equip e)) {
            return new Traits(0, 0, 0, 0, Map.of(), 0, Track.NONE, Tier.AVG, null);
        }
        int id = e.getItemId();
        int total = BotScrolled.tuc(id);
        Map<String, Integer> base = ItemInformationProvider.getInstance().getEquipStats(id);
        Map<String, Integer> over = new LinkedHashMap<>();
        if (base != null) {
            plus(over, "STR", e.getStr(), base);
            plus(over, "DEX", e.getDex(), base);
            plus(over, "INT", e.getInt(), base);
            plus(over, "LUK", e.getLuk(), base);
            plus(over, "PAD", e.getWatk(), base);
            plus(over, "MAD", e.getMatk(), base);
        }
        boolean touched = BotScrolled.touched(e);
        double q = BotValue.rollQuality(e, BotValue.ownJob(id, 0));
        Tier tier = touched ? Tier.SCROLLED : q < -0.05 ? Tier.BELOW : q > 0.05 ? Tier.ABOVE : Tier.AVG;
        return new Traits(total, e.getUpgradeSlots(), Math.max(e.getLevel(), total - e.getUpgradeSlots()), e.getLevel(), Map.copyOf(over), 0, Track.NONE, tier, null);
    }

    private static void plus(Map<String, Integer> out, String key, int now, Map<String, Integer> base) {
        int d = now - base.getOrDefault(key, 0);
        if (d != 0) {
            out.put(key, d);
        }
    }
}
