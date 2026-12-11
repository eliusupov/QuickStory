package server.bot.shop;

import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.Phase;
import server.bot.shop.BotDealFsm.Role;
import server.bot.shop.BotDealFsm.Slots;
import server.bot.shop.BotDealFsm.Standing;

/** The one reader: a line of chat becomes one Intent and its slots. Rules first; byRule false = the model read it. */
public final class BotDealIntent {
    /** What the reader needs from the session: windowItemId and adItemId are 0 when none. */
    public record Ctx(Phase phase, Role role, Standing standing, int windowItemId, int adItemId) {
        public static final Ctx NONE = new Ctx(null, null, null, 0, 0);
    }

    public record Reading(Intent intent, Slots slots, boolean byRule) {
    }

    private BotDealIntent() {
    }

    public static Reading read(String text, Ctx ctx) {
        return new Reading(Intent.UNCLEAR, Slots.NONE, true);
    }
}
