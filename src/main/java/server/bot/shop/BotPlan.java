package server.bot.shop;

import client.Character;
import client.inventory.Item;

import java.util.List;

/** A bot's budget and ranked wants. */
public final class BotPlan {
    public enum Kind { SKIP, USE, FLIP }

    public record Verdict(Kind kind, long limit) {
        public static final Verdict SKIP = new Verdict(Kind.SKIP, 0);
    }

    private BotPlan() {
    }

    public static BotPlan of(Character bot) {
        return new BotPlan();
    }

    public long spendable() {
        return 0;
    }

    public long allowance() {
        return 0;
    }

    /** Affordable, best gain per meso first; a claw user's stars first. */
    public List<BotMarket.Want> wants() {
        return List.of();
    }

    /** price is the total for qty. */
    public static Verdict judge(Character bot, Item item, int qty, long price, int sellerId) {
        return Verdict.SKIP;
    }
}
