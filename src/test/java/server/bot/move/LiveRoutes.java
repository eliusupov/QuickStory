package server.bot.move;

/** Test helper: a live bot's route profile and what the route learner recorded, for tests outside this package. */
public final class LiveRoutes {
    private LiveRoutes() {
    }

    /** The route profile a live bot has once he walked anywhere (BotMove.go): risk 0..100. */
    public static void profile(server.bot.Bot b, int risk) {
        b.move.route.who = BotPath.Profile.of(b.bot.getId(), risk);
    }
}
