package server.bot.shop;

/** What closed deals say an item is worth: stub until the ledger lands; table `bot_price`. */
public final class BotLedger {
    private BotLedger() {
    }

    /** Unit price learned from closes, -1 = none. */
    public static long price(int itemId) {
        return -1;
    }

    /** 0..1, how much real trade stands behind price(). */
    public static double confidence(int itemId) {
        return 0;
    }

    /** Every close: stall or merchant sale, completed trade, filled order. unitPrice is per piece; venue is a short tag (trade, stall, merchant, order). */
    public static void close(int itemId, long unitPrice, int qty, int counterpartyId, String venue) {
    }
}
