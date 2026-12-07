package server.bot;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Evaluation harness that replaces owner playtests: a scripted owner plays beside the real Bot loop in the headless sim
 * (BotSim) on real hunting maps, and a scorecard of behaviour metrics is judged against THRESHOLDS. Also the end-to-end
 * instruction check (BotEvalInstructions). Run: ./mvnw -o test -Dtest=BotEval -Dsurefire.excludedGroups= -Dgroups=eval
 * Prints the scorecard and writes target/bot-eval.md. Time is BotClock (manual clock, no sleeping).
 */
@Tag("eval")
class BotEval {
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

    record Result(String name, List<String> fails, String metrics) {
    }

    static BotProbe lastProbe;
    static final List<Result> RESULTS = new ArrayList<>();
    static final List<String> EXTRA = new ArrayList<>();

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @AfterAll
    static void report() throws Exception {
        StringBuilder md = new StringBuilder("# Bot eval scorecard\n\n| scenario | result | metrics |\n|---|---|---|\n");
        for (Result r : RESULTS) {
            md.append("| ").append(r.name()).append(" | ").append(r.fails().isEmpty() ? "PASS" : "FAIL: " + String.join("; ", r.fails()))
                    .append(" | ").append(r.metrics()).append(" |\n");
        }
        for (String e : EXTRA) {
            md.append("\n").append(e).append("\n");
        }
        System.out.println("\n" + md);
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target", "bot-eval.md"), md.toString());
    }

    // ---- setup helpers ---------------------------------------------------------------------------------------------

    /** A sim on a real hunting map with its own mobs re-placed; bot and owner start on the widest platform. */
    static BotSim hunt(int mapId, boolean warps) throws Exception {
        return hunt(mapId, warps, mapId);
    }

    /** seed drives the mobs and the bot's own RNG: the same seed replays the same run. */
    static BotSim hunt(int mapId, boolean warps, long seed) throws Exception {
        BotSim s = new BotSim(true, mapId, new Point(0, 0), new Point(0, 0), SKILLS).live(seed);
        s.stats(120, 90, 30); // a level-40 fighter's accuracy; the sim default (DEX 50) cannot hit the Ant Tunnel mobs at all
        s.kit(4000, 1500, 100, 100);
        int n = 0;
        for (int[] m : s.natives) {
            if (n++ < 24) {
                s.mob(m[0], m[1], m[2]);
            }
        }
        BotNav nav = BotNav.of(s.map);
        // start where the most mobs he will fight (level <= his + 10) are, widest platform on a tie
        BotNav.Plat home = nav.plats.values().stream().max(Comparator.<BotNav.Plat>comparingLong(pl -> s.map.getAllMonsters().stream()
                .filter(m -> m.getLevel() <= 50 && nav.platformAt(m.getPosition()) == pl.id()).count()).thenComparingInt(pl -> pl.x2() - pl.x1())).orElseThrow();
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
                p.jumps, p.pointlessJumps, p.deaths, p.hpPots0, BotProbe.potions(p.s.bot, 2000002), p.maxSwingGapMs / 1000.0, p.s.live.kills, p.s.live.drops);
    }

    static void record(String name, List<String> fails, String metrics) {
        RESULTS.add(new Result(name, fails, metrics));
        if (!fails.isEmpty() && lastProbe != null) {
            System.out.println("[eval] trace " + name + ":\n  " + String.join("\n  ", lastProbe.trace));
        }
        System.out.println("[eval] " + name + ": " + (fails.isEmpty() ? "PASS" : "FAIL " + fails) + " | " + metrics);
        assertTrue(fails.isEmpty(), name + ": " + fails);
    }

    private static void farmIdle(int mapId, int seconds) throws Exception {
        try (BotSim s = hunt(mapId, false)) {
            BotProbe p = lastProbe = new BotProbe(s);
            s.run(seconds * 1000L, () -> {
                p.tick();
                return false;
            });
            List<String> fails = new ArrayList<>();
            judgeFarm(p, s, fails);
            record("farm idle " + mapId, fails, farmMetrics(p));
        }
    }

    /** Mobs walking about around him and meso piles lying on his platform: loot never makes him stand while a mob is near. */
    private static void lootAndMovers(int mapId) throws Exception {
        try (BotSim s = hunt(mapId, false)) {
            Point at = s.bot.getPosition();
            int mob = s.natives.get(0)[0];
            for (int i = 0; i < 6; i++) {
                s.mob(mob, at.x + (i % 2 == 0 ? 1 : -1) * (120 + 90 * i), at.y);
            }
            for (int x = -350; x <= 350; x += 100) {
                s.map.spawnMesoDrop(50, new Point(at.x + x, at.y), s.owner, s.bot, false, (byte) 0, (short) 0);
            }
            BotProbe p = lastProbe = new BotProbe(s);
            s.run(40_000, () -> {
                p.tick();
                return false;
            });
            List<String> fails = new ArrayList<>();
            judgeFarm(p, s, fails);
            record("loot + moving mobs " + mapId, fails, farmMetrics(p));
        }
    }

    @Test
    void lootAndMovers102010000() throws Exception {
        lootAndMovers(102010000);
    }

    @Test
    void lootAndMovers101010100() throws Exception {
        lootAndMovers(101010100);
    }

    @Test
    void farmIdle100020000() throws Exception {
        farmIdle(100020000, 30);
    }

    @Test
    void farmIdle101010100() throws Exception {
        farmIdle(101010100, 30);
    }

    @Test
    void farmIdle102010000() throws Exception {
        farmIdle(102010000, 30);
    }

    @Test
    void farmIdle103000101() throws Exception {
        farmIdle(103000101, 30);
    }

    @Test
    void farmIdle105040302() throws Exception {
        farmIdle(105040302, 30);
    }

    @Test
    void ownerFightsOnAnotherPlatform() throws Exception {
        ownerFights(100020000);
    }

    /** Seeds that once failed: 7 and 17 turned back mid-air on a stale drop route after landing, 15 flickered between a pile and a mob at the 300 px line. */
    @Test
    void ownerFightsRegressionSeeds() throws Exception {
        for (long seed : new long[]{7, 15, 17}) {
            ownerFights(seed);
        }
    }

    private static void ownerFights(long seed) throws Exception {
        try (BotSim s = hunt(100020000, false, seed)) {
            BotNav nav = BotNav.of(s.map);
            int home = nav.platformAt(s.bot.getPosition());
            // owner stands on the platform with the most mobs, away from the bot, and keeps hitting
            int[] count = new int[1];
            BotNav.Plat busy = nav.plats.values().stream().filter(pl -> pl.id() != home)
                    .max(Comparator.comparingLong(pl -> s.map.getAllMonsters().stream().filter(m -> nav.platformAt(m.getPosition()) == pl.id()).count())).orElseThrow();
            s.owner.setPosition(busy.centre());
            BotProbe p = lastProbe = new BotProbe(s);
            long[] hitAt = {0};
            s.run(12_000, () -> {
                long now = BotClock.now();
                if (now - hitAt[0] > 700) {
                    hitAt[0] = now;
                    Bot.onOwnerHit(s.owner);
                    count[0]++;
                }
                p.tick();
                return false;
            });
            List<String> fails = new ArrayList<>();
            judgeFarm(p, s, fails);
            record("owner fights (other platform) seed " + seed, fails, farmMetrics(p) + ", owner hits " + count[0]);
        }
    }

    /** Mob-free map, told to follow: he copies the owner (replays moves) and must be on the owner's platform within the latency limit after each leg. */
    @Test
    void ownerWalksAround() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(-60, 215), new Point(-60, 215), SKILLS)) {
            s.kit(4000, 1500, 100, 100);
            s.self.circuit.follow = true; // he farms by default; copying the owner's walk is what "follow me" asks for
            BotNav nav = BotNav.of(s.map);
            List<BotNav.Plat> legs = new ArrayList<>(nav.near(nav.platformAt(s.owner.getPosition()), s.owner.getPosition(), 4));
            BotProbe p = lastProbe = new BotProbe(s);
            List<String> fails = new ArrayList<>();
            double worst = 0;
            StringBuilder lags = new StringBuilder();
            for (BotNav.Plat leg : legs) {
                long t0 = BotClock.now();
                long[] arrived = {0};
                int[] k = {0};
                s.run(4500, () -> {
                    long now = BotClock.now();
                    int step = (int) ((now - t0) / 100);
                    if (step > k[0]) { // one fragment per 100 ms, walking back and forth on the leg's platform
                        k[0] = step;
                        s.ownerMove(new Point(leg.cx() + (step % 8 < 4 ? 1 : -1) * 20 * (step % 4), leg.y()), 2);
                    }
                    p.tick();
                    if (arrived[0] == 0 && nav.platformAt(s.bot.getPosition()) == leg.id()) {
                        arrived[0] = now - t0;
                    }
                    return false;
                });
                double lag = arrived[0] == 0 ? 99 : arrived[0] / 1000.0;
                worst = Math.max(worst, lag);
                lags.append(String.format("%d:%.1fs ", leg.id(), lag));
            }
            if (worst > FOLLOW_LATENCY_S_MAX) {
                fails.add(String.format("follow latency %.1fs > %.0fs", worst, FOLLOW_LATENCY_S_MAX));
            }
            if (p.flipFlops > FLIP_FLOPS_MAX) {
                fails.add(p.flipFlops + " facing flip-flops");
            }
            if (!s.tickErrors.isEmpty()) {
                fails.add("Bot.tick threw " + BotProbe.where(s.tickErrors.get(0)));
            }
            record("owner walks/climbs (follow)", fails, "platform arrival lags " + lags + "plats " + p.platforms + ", flip-flops " + p.flipFlops);
        }
    }

    @Test
    void ownerWarpsToAnotherMap() throws Exception {
        try (BotSim s = hunt(100020000, true)) {
            BotProbe p = lastProbe = new BotProbe(s);
            List<String> fails = new ArrayList<>();
            StringBuilder lags = new StringBuilder();
            s.run(1500, () -> {
                p.tick();
                return false;
            });
            for (int dest : new int[]{102010000, 103000101, 100020000}) {
                BotNav nav = BotNav.of(s.mapOf(dest));
                BotNav.Plat to = nav.plats.values().stream().max(Comparator.comparingInt(pl -> pl.x2() - pl.x1())).orElseThrow();
                long t0 = BotClock.now();
                s.ownerWarp(dest, to.centre());
                boolean there = s.run(6000, () -> {
                    p.tick();
                    return s.bot.getMapId() == dest;
                });
                double lag = (BotClock.now() - t0) / 1000.0;
                lags.append(String.format("%d:%s ", dest, there ? String.format("%.1fs", lag) : "never"));
                if (!there || lag > FOLLOW_LATENCY_S_MAX) {
                    fails.add("follow to " + dest + (there ? String.format(" took %.1fs", lag) : " never happened"));
                }
                s.run(1500, () -> {
                    p.tick();
                    return false;
                });
            }
            if (!s.tickErrors.isEmpty()) {
                fails.add("Bot.tick threw " + BotProbe.where(s.tickErrors.get(0)));
            }
            record("owner warps (follow map change)", fails, "latency " + lags);
        }
    }

    @Test
    void lowPotionsRestocks() throws Exception {
        try (BotSim s = hunt(100020000, false)) {
            for (short slot = 1; slot <= 96; slot++) {
                s.bot.getInventory(client.inventory.InventoryType.USE).removeSlot(slot);
            }
            s.bot.getInventory(client.inventory.InventoryType.USE).addItem(new client.inventory.Item(2000002, (short) 0, (short) 5));
            s.bot.getInventory(client.inventory.InventoryType.USE).addItem(new client.inventory.Item(2000003, (short) 0, (short) 5));
            s.bot.gainMeso(200_000, false);
            BotNav nav = BotNav.of(s.map);
            int home = nav.platformAt(s.bot.getPosition());
            BotNav.Plat quiet = nav.near(home, s.bot.getPosition(), 6).stream().filter(pl -> pl.id() != home).findFirst().orElseThrow();
            for (server.life.Monster m : new ArrayList<>(s.map.getAllMonsters())) { // a run needs a platform without mobs to wait on
                if (nav.platformAt(m.getPosition()) == quiet.id()) {
                    s.map.removeMapObject(m);
                }
            }
            BotProbe p = lastProbe = new BotProbe(s);
            double[] began = {-1};
            int hp0 = BotShop.count(BotShop.uses(s.bot), BotShop.Kind.HP);
            boolean[] bought = {false};
            s.run(RESTOCK_DONE_S_MAX * 1000L, () -> {
                p.tick();
                if (began[0] < 0 && s.self.shopper.running()) {
                    began[0] = p.seconds();
                }
                bought[0] = BotShop.count(BotShop.uses(s.bot), BotShop.Kind.HP) > hp0;
                return bought[0];
            });
            List<String> fails = new ArrayList<>();
            if (!s.tickErrors.isEmpty()) {
                fails.add("Bot.tick threw " + BotProbe.where(s.tickErrors.get(0)));
            }
            if (began[0] < 0 || began[0] > RESTOCK_START_S_MAX) {
                fails.add("potion run " + (began[0] < 0 ? "never started" : "started after " + began[0] + "s"));
            }
            if (!bought[0]) {
                fails.add("not restocked within " + RESTOCK_DONE_S_MAX + "s (HP potions " + hp0 + " -> " + BotShop.count(BotShop.uses(s.bot), BotShop.Kind.HP) + ")");
            }
            record("low potions (restock)", fails, String.format("run started %.1fs, HP potions %d -> %d in %.1fs, plats %s", began[0], hp0,
                    BotShop.count(BotShop.uses(s.bot), BotShop.Kind.HP), p.seconds(), p.platforms));
        }
    }

    /** Squishy bot among mobs that overlap him: he must drink in time and not die while he has potions. */
    @Test
    void hardHitsPotionsAndDeath() throws Exception {
        try (BotSim s = hunt(105040302, false)) {
            s.bot.updateMaxHpMaxMp(450, 800);
            s.bot.updateHpMp(450, 800);
            Point at = s.bot.getPosition();
            for (int i = 0; i < 3; i++) {
                s.mob(5150000, at.x + 10 + i * 5, at.y); // level 59, PAD 200: a mob far above him wandered in
            }
            BotProbe p = lastProbe = new BotProbe(s);
            s.run(12_000, () -> {
                p.tick();
                return p.deaths > 0;
            });
            List<String> fails = new ArrayList<>();
            int used = p.hpPots0 - BotProbe.potions(s.bot, 2000002);
            if (p.deaths > DEATHS_MAX && BotProbe.potions(s.bot, 2000002) > 0) {
                fails.add("died with " + BotProbe.potions(s.bot, 2000002) + " HP potions left");
            }
            if (p.minHpPct >= 100) {
                fails.add("setup: nothing ever hit him");
            }
            if (p.minHpPct < 100 && used == 0 && p.minHpPct < 50) {
                fails.add("HP fell to " + p.minHpPct + "% and he drank nothing");
            }
            record("mobs that hit hard", fails, String.format("min HP %d%%, HP potions used %d, deaths %d, tick errors %d, strongest mob PAD %d", p.minHpPct, used, p.deaths, s.tickErrors.size(),
                    s.map.getAllMonsters().stream().mapToInt(m -> m.getStats().getPADamage()).max().orElse(0)));
        }
    }

    @Test
    void instructionsEndToEnd() throws Exception {
        BotEvalInstructions.run(RESULTS, EXTRA);
    }
}
