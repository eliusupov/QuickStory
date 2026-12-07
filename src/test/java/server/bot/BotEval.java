package server.bot;

import client.Job;

import java.awt.Point;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Shared parts of the evaluation harness that replaces owner playtests: a scripted owner plays beside the real Bot loop in
 * the headless sim (BotSim) and a scorecard of behaviour metrics is judged against THRESHOLDS. Each scenario is its own
 * test class (BotEval*, tag eval) so forks run them in parallel; a case is scenario x class x level x map x seed.
 * Run all: ./mvnw -o test -Dtest='BotEval*' -Dsurefire.excludedGroups= -Dgroups=eval
 * One scenario: -Dtest=BotEvalFarmIdle; one case: add -Dbot.case='Fighter L40.*100020000' (regex on the case name).
 * Each class prints its scorecard and writes target/bot-eval/<scenario>.md. Time is BotClock (manual clock, no sleeping).
 */
final class BotEval {
    // ---- THRESHOLDS: behaviour targets, not game formulas ---------------------------------------------------------
    static final double ACTIVE_MIN_PCT = 85;       // a farmer is swinging or walking to a mob nearly all the time mobs are reachable (the human reaction pause before each new mob, REACT_MIN_MS, counts as idle)
    static final int STUCK_EPISODES_MAX = 0;       // 2 s of no swing and no motion with a reachable mob is a visible freeze
    static final int FLIP_FLOPS_MAX = 0;           // facing A-B-A inside 400 ms looks like a twitching bot
    static final int TARGET_FLIPS_MAX = 0;         // mob A -> B -> A inside 5 s is indecision, the same rule BotLogCheck applies to the live log
    static final double SWITCHES_PER_MIN_MAX = 20; // mobs wander, so the nearest one changes; a switch away from a live mob (a kill is not one) beyond this is indecision, A-B-A is caught by TARGET_FLIPS_MAX
    static final int POINTLESS_JUMPS_MAX = 1;      // a jump with no platform change and no air-swing target is wasted motion
    static final int TOO_FAST_SWINGS_MAX = 0;      // a swing before the previous animation could end is a bot tell
    static final double SB_SHARE_MIN_PCT = 50;     // with 3+ mobs in the box, the multi-target skill should be the usual choice
    static final double FOLLOW_LATENCY_S_MAX = 3;  // a party member is with you within a few seconds of a warp or walk
    static final int DEATHS_MAX = 0;               // with potions in the bag he must not die
    static final int RESTOCK_START_S_MAX = 10;     // low on potions: he heads for the shop spot within this
    static final int RESTOCK_DONE_S_MAX = 25;      // and is back stocked within this
    static final double INSTRUCTIONS_UNDERSTOOD_MIN_PCT = 95; // owner phrases mapped to the right state AND an acceptable reply

    static final long SWING_GAP_MS_MAX = 3000;     // effective players do not stand 3 s without a swing with a live mob in or near reach (loot included)
    static final int[] SKILLS = {1002, 3, 1001003, 20, 1001004, 20, 1001005, 20, 1101004, 20};
    static final int[] HUNT_MAPS = {100020000, 101010100, 102010000, 103000101, 105040302};

    /** A class at a level and the hunting maps it can fight on; scenarios run it only on maps listed here. Add rows to extend. */
    record Spec(Job job, int level, int... maps) {
        String label() {
            return job + " L" + level;
        }
    }

    /** The one place to extend: every class x level the evals cover. Only the melee (Warrior line) family attacks today. */
    static final List<Spec> CLASSES = List.of(
            new Spec(Job.FIGHTER, 40, HUNT_MAPS),
            new Spec(Job.FIGHTER, 30, 100020000, 101010100, 102010000),
            new Spec(Job.WARRIOR, 15, 100020000),
            new Spec(Job.BEGINNER, 8, 100020000),
            new Spec(Job.CRUSADER, 70, 103000101, 105040302));

    /** One test case: its name is the display name, so it can be grepped and selected with -Dbot.case. */
    record Case(String scenario, Spec spec, int map, long seed) {
        @Override
        public String toString() {
            return scenario + " " + spec.label() + " map " + map + (seed == map ? "" : " seed " + seed);
        }
    }

    /** Cases of a scenario: every class that hunts one of its maps, with each seed (none: the map id seeds the run). */
    static List<Case> cases(String scenario, int[] maps, long... seeds) {
        Pattern only = Pattern.compile(System.getProperty("bot.case", ""));
        List<Case> out = new ArrayList<>();
        for (Spec sp : CLASSES) {
            for (int map : maps) {
                if (java.util.Arrays.stream(sp.maps()).noneMatch(m -> m == map)) {
                    continue;
                }
                for (long seed : seeds.length == 0 ? new long[]{map} : seeds) {
                    Case c = new Case(scenario, sp, map, seed);
                    if (only.matcher(c.toString()).find()) {
                        out.add(c);
                    }
                }
            }
        }
        return out;
    }

    record Result(String name, List<String> fails, String metrics) {
    }

    static BotProbe lastProbe;
    static final List<Result> RESULTS = new ArrayList<>();
    static final List<String> EXTRA = new ArrayList<>();

    /** Prints this class's scorecard and writes target/bot-eval/<name>.md; clears it for the next class in the fork. */
    static void report(String name) throws Exception {
        StringBuilder md = new StringBuilder("# Bot eval scorecard: " + name + "\n\n| scenario | result | metrics |\n|---|---|---|\n");
        for (Result r : RESULTS) {
            md.append("| ").append(r.name()).append(" | ").append(r.fails().isEmpty() ? "PASS" : "FAIL: " + String.join("; ", r.fails()))
                    .append(" | ").append(r.metrics()).append(" |\n");
        }
        for (String e : EXTRA) {
            md.append("\n").append(e).append("\n");
        }
        System.out.println("\n" + md);
        Path dir = Path.of("target", "bot-eval");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(name + ".md"), md.toString());
        RESULTS.clear();
        EXTRA.clear();
    }

    // ---- setup helpers ---------------------------------------------------------------------------------------------

    /** A sim of the case's class and level on a real hunting map with its own mobs re-placed; bot and owner start on the widest platform. The seed drives the mobs and the bot's own RNG: the same seed replays the same run. */
    static BotSim hunt(Case c) throws Exception {
        BotSim s = new BotSim(true, c.map(), new Point(0, 0), new Point(0, 0), c.spec().job(), c.spec().level()).live(c.seed());
        int n = 0;
        for (int[] m : s.natives) {
            if (n++ < 24) {
                s.mob(m[0], m[1], m[2]);
            }
        }
        BotNav nav = BotNav.of(s.map);
        // start where the most mobs he will fight (level <= his + 10) are, widest platform on a tie
        BotNav.Plat home = nav.plats.values().stream().max(Comparator.<BotNav.Plat>comparingLong(pl -> s.map.getAllMonsters().stream()
                .filter(m -> m.getLevel() <= c.spec().level() + 10 && nav.platformAt(m.getPosition()) == pl.id()).count()).thenComparingInt(pl -> pl.x2() - pl.x1())).orElseThrow();
        s.bot.setPosition(stand(s, home, home.cx()));
        s.owner.setPosition(stand(s, home, home.cx() + 80));
        return s;
    }

    /** A standing point on the platform at x (its foothold's height there, not the platform's average). */
    static Point stand(BotSim s, BotNav.Plat pl, int x) {
        server.maps.Foothold f = s.map.getFootholds().findBelow(new Point(x, pl.y() - 3));
        return f == null ? pl.centre() : new Point(x, f.calculateFooting(x));
    }

    static String pct(double d) {
        return String.format("%.0f%%", d);
    }

    /** The judgement every farming scenario shares. */
    static void judgeFarm(BotProbe p, BotSim s, List<String> fails) {
        if (!s.tickErrors.isEmpty()) {
            fails.add("Bot.tick threw " + BotProbe.where(s.tickErrors.get(0)));
        }
        if (p.mobMs == 0) {
            fails.add("setup: no farmable mob reachable (map spawns " + s.natives.size() + "; id/level/exp/boss/platform: " + s.map.getAllMonsters().stream().limit(4)
                    .map(m -> m.getId() + "/" + m.getLevel() + "/" + m.getExp() + "/" + m.isBoss() + "/" + BotNav.of(s.map).platformAt(m.getPosition())).toList() + ")");
        }
        if (p.attacks.isEmpty()) {
            fails.add("never attacked; last decisions " + p.decisions());
        }
        if (p.activePct() < ACTIVE_MIN_PCT) {
            fails.add("active " + pct(p.activePct()) + " < " + pct(ACTIVE_MIN_PCT));
        }
        if (p.stuckEpisodes > STUCK_EPISODES_MAX) {
            fails.add(p.stuckEpisodes + " stuck episodes");
        }
        if (p.flipFlops > FLIP_FLOPS_MAX) {
            fails.add(p.flipFlops + " facing flip-flops");
        }
        if (p.targetFlips > TARGET_FLIPS_MAX) {
            fails.add(p.targetFlips + " target flip-flops (A-B-A inside " + BotProbe.TARGET_FLIP_MS / 1000 + " s)");
        }
        if (p.perMin(p.switches) > SWITCHES_PER_MIN_MAX) {
            fails.add(String.format("%.0f target switches/min > %.0f", p.perMin(p.switches), SWITCHES_PER_MIN_MAX));
        }
        if (p.pointlessJumps > POINTLESS_JUMPS_MAX) {
            fails.add(p.pointlessJumps + " jumps not toward a mob");
        }
        if (p.tooFast > TOO_FAST_SWINGS_MAX) {
            fails.add(p.tooFast + " swings faster than the animation");
        }
        if (p.multiTargetSwings() >= 3 && 100.0 * p.multiTargetSb() / p.multiTargetSwings() < SB_SHARE_MIN_PCT) {
            fails.add("Slash Blast only " + p.multiTargetSb() + " of " + p.multiTargetSwings() + " swings at 3+ mobs");
        }
        if (p.deaths > DEATHS_MAX) {
            fails.add(p.deaths + " deaths");
        }
        if (p.swingGaps > 0) {
            fails.add(p.swingGaps + " stretches over " + SWING_GAP_MS_MAX / 1000 + " s with no swing while a mob was near (longest " + p.maxSwingGapMs / 1000.0 + " s)");
        }
        fails.addAll(p.notes.stream().limit(4).toList());
    }

    static String farmMetrics(BotProbe p) {
        return String.format("mobs %d, from %s to %s, active %s, stuck %d, atk/min %.0f (gap %.1fx), plats %s, %s, switches/min %.0f, flip-flops %d, jumps %d (%d pointless), deaths %d, potions HP %d->%d, longest no-swing %.1fs, kills %d drops %d",
                p.s.map.getAllMonsters().size(), p.startAt.x + "," + p.startAt.y, p.s.bot.getPosition().x + "," + p.s.bot.getPosition().y, pct(p.activePct()), p.stuckEpisodes, p.perMin(p.attacks.size()), p.gapRatio(), p.platforms, p.mix(), p.perMin(p.switches), p.flipFlops,
                p.jumps, p.pointlessJumps, p.deaths, p.hpPots0, BotProbe.hpPotions(p.s.bot), p.maxSwingGapMs / 1000.0, p.s.live.kills, p.s.live.drops);
    }

    static void record(String name, List<String> fails, String metrics) {
        RESULTS.add(new Result(name, fails, metrics));
        if (!fails.isEmpty() && lastProbe != null) {
            System.out.println("[eval] trace " + name + ":\n  " + String.join("\n  ", lastProbe.trace));
        }
        System.out.println("[eval] " + name + ": " + (fails.isEmpty() ? "PASS" : "FAIL " + fails) + " | " + metrics);
        assertTrue(fails.isEmpty(), name + ": " + fails);
    }
}
