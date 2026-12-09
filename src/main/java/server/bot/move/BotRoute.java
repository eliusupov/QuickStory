package server.bot.move;

import server.bot.physics.BotPhysics;

import java.awt.Point;
import java.util.function.BiConsumer;

/** The hop across platforms in progress and the keys to hold for it. */
public final class BotRoute {
    public BotNav.Edge plan;
    public BotNav.Edge rope; // the rope he climbs to a portal in mid air
    private final BiConsumer<String, String> note;
    private final java.util.Set<BotNav.Edge> failed = new java.util.HashSet<>();
    private BotNav failedOn;
    private BotNav.Edge flying; // the hop he is in the air or on a rope for

    public BotRoute(BiConsumer<String, String> note) {
        this.note = note;
    }

    public BotRoute() {
        this((topic, msg) -> { });
    }

    /** Keys for this tick toward platform `dest` from platform `from`, or -1 when no route exists. */
    public int toward(BotNav nav, BotBody body, int from, int dest, int x) {
        if (failedOn != nav) {
            failed.clear();
            failedOn = nav;
        }
        BotNav.Edge e = nav.step(from, dest, x, failed);
        if (e == null && !failed.isEmpty()) { // every way left was missed once: try them all again
            failed.clear();
            e = nav.step(from, dest, x, failed);
        }
        if (e == null) {
            return -1;
        }
        if (plan == null || plan.from() != e.from() || plan.to() != e.to()) {
            plan = e;
            note.accept("route", e.kind() + " platform " + e.from() + " -> " + e.to() + " at x " + e.x());
        }
        return steer(body, plan, nav.plats.get(plan.from()));
    }

    private static int steer(BotBody body, BotNav.Edge e, BotNav.Plat from) {
        body.steer = () -> body.keys(e, from);
        return body.keys(e, from);
    }

    /** Keys while in the air or on a rope: the hop in progress, else straight up the rope. */
    public int busy(BotNav nav, BotBody body) {
        flying = plan != null ? plan : flying;
        return plan != null ? steer(body, plan, nav.plats.get(plan.from())) : body.phys.climbing() ? BotPhysics.UP : 0;
    }

    /** On his feet on platform `on`: a hop that put him anywhere but its target is not taken again while another way is left. */
    public void landed(int on) {
        if (flying != null && on != flying.to()) {
            failed.add(flying);
            if (flying == plan) { // back on the platform he left: the plan would take the same hop again
                plan = null;
            }
        }
        flying = null;
    }

    /** Keys to hang on the rope of `e` at hangY: walk to it, grab it, climb up to hangY and let go of the keys. With `stay` false: climb down and off; -1 once he stands on a floor again. */
    public int hang(BotNav nav, BotBody body, BotNav.Edge e, int hangY, boolean stay) {
        plan = null;
        if (body.phys.climbing()) {
            return !stay ? BotPhysics.DOWN : body.phys.yi() > hangY ? BotPhysics.UP : 0;
        }
        if (!stay) {
            return body.phys.onGround() ? -1 : 0;
        }
        return body.keys(e, nav.plats.get(e.from()));
    }

    /** Keys to climb to `spot` on a rope from platform `here`, or -1 when no rope leads there. */
    public int toSpot(BotNav nav, BotBody body, int here, Point spot) {
        rope = nav.ropeTo(here, spot);
        return rope == null ? -1 : hang(nav, body, rope, spot.y, true);
    }
}
