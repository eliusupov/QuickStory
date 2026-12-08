package server.bot;

import java.util.function.BiConsumer;

/** The hop across platforms in progress and the keys to hold for it. */
final class BotRoute {
    BotNav.Edge plan;
    private final BiConsumer<String, String> note;

    BotRoute(BiConsumer<String, String> note) {
        this.note = note;
    }

    BotRoute() {
        this((topic, msg) -> { });
    }

    /** Keys for this tick toward platform `dest` from platform `from`, or -1 when no route exists. Portals teleport the body. */
    int toward(BotNav nav, BotBody body, int from, int dest, int x) {
        BotNav.Edge e = nav.step(from, dest, x);
        if (e == null) {
            return -1;
        }
        if (plan == null || plan.from() != e.from() || plan.to() != e.to()) {
            plan = e;
            note.accept("route", e.kind() + " platform " + e.from() + " -> " + e.to() + " at x " + e.x());
        }
        int k = body.keys(plan, nav.plats.get(plan.from()));
        if (plan.kind() == BotNav.Kind.PORTAL && (k & BotPhysics.UP) != 0) {
            body.teleport(plan.landX(), plan.toY());
            plan = null;
            return 0;
        }
        return k;
    }

    /** Keys while in the air or on a rope: the hop in progress, else straight up the rope. */
    int busy(BotNav nav, BotBody body) {
        return plan != null ? body.keys(plan, nav.plats.get(plan.from())) : body.phys.climbing() ? BotPhysics.UP : 0;
    }
}
