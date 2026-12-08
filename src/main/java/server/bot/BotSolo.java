package server.bot;

import client.Character;
import client.Job;
import client.JobAdvance;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Solo life: with no leader and no order he decides where he is, nothing else (fighting is the farm-map code). He trains on the map
 * BotTravel.trainingMap picks for his numbers (chosen on a background thread), walks there, takes his job when it is due, and after a
 * death in town sometimes rests a while before he trains again.
 */
final class BotSolo {
    // Behaviour constants, not game formulas:
    static final double REST_CHANCE = 0.25; // share of respawns after which he rests in town instead of going straight back
    static final long REST_MS = 60_000;
    static final long RETRY_MS = 30_000; // wait before choosing again when no map suits him
    static final long AVOID_MS = 300_000; // a map he could not reach is skipped this long
    static final long JOB_CHECK_MS = 10_000;
    static final int CANDIDATES = 24; // one of the best this many training maps: near the real players when there are some, else at random so residents scatter
    /** The planned job path per bot (Warrior -> Fighter -> Crusader -> Hero): the one place the default is named. */
    static final List<Integer> DEFAULT_PLAN = List.of(100, 110, 111, 112);

    private static final ExecutorService CHOOSER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-training-map");
        t.setDaemon(true);
        return t;
    });

    private final Bot b;
    private int choice = -1; // the training map
    private int choiceLevel; // the level it was chosen for
    private Future<Integer> pending;
    private int pendingLevel;
    private long retryAt;
    private int ourDest = -1; // the trip he started himself; any other active trip is an order
    private int orderDest = -1;
    private int lastMap = -1;
    private long restUntil;
    private long jobAt;
    private List<Integer> plan;
    volatile boolean off; // BotWorld has him in town: he does not train

    BotSolo(Bot b) {
        this.b = b;
    }

    /** True when he is resting and the rest of his thinking must wait. */
    boolean tick(long now) {
        Character c = b.bot;
        int map = c.getMapId();
        int was = lastMap;
        lastMap = map;
        BotTravel t = b.travel;
        if (b.leader() != null || b.stay || b.farmSpot != null || off) {
            lastMap = -1;
            return false;
        }
        if (t.active() && t.dest() != ourDest) { // a trip somebody ordered
            orderDest = t.dest();
            return false;
        }
        if (orderDest >= 0 && !t.active()) { // he trains where the order took him until his next level
            if (map == orderDest) {
                choice = orderDest;
                choiceLevel = c.getLevel();
            }
            orderDest = -1;
            return false;
        }
        job(c, now);
        if (ourDest >= 0 && !t.active()) {
            if (map != ourDest) {
                b.avoid.put(ourDest, now + AVOID_MS); // no route: pick another map
            }
            ourDest = -1;
        }
        if (was != -1 && map != was && map != choice && ourDest < 0) { // moved without his own trip: the death respawn
            restUntil = Bot.rng().nextDouble() < REST_CHANCE ? now + REST_MS : 0;
        }
        pick(c, now);
        if (now < restUntil) {
            b.note("mode", "rest in town");
            return true;
        }
        if (choice >= 0 && map != choice && ourDest < 0 && !t.active()) {
            t.to(choice);
            ourDest = choice;
            b.note("mode", "travel to training map " + choice);
        }
        return false;
    }

    /** Takes a finished choice, and starts a new one at level-up, when the map must be left or when he has none. */
    private void pick(Character c, long now) {
        if (pending != null && pending.isDone()) {
            int m = -1;
            try {
                m = pending.get();
            } catch (Exception e) {
                Bot.log.error("[bot] training map choice failed", e);
            }
            pending = null;
            choiceLevel = pendingLevel;
            if (m >= 0) {
                BotEvents.emit(c, BotEvents.Kind.TRAIN_PICK, m, 0, CANDIDATES, 0);
                choice = m;
                ourDest = -1;
                b.travel.cancel();
            } else {
                retryAt = now + RETRY_MS;
            }
        }
        boolean leave = choice >= 0 && b.avoid.getOrDefault(choice, 0L) > now;
        if (pending == null && now >= retryAt && (choice < 0 || c.getLevel() != choiceLevel || leave)) {
            Set<Integer> skip = new HashSet<>();
            b.avoid.forEach((m, until) -> {
                if (until > now) {
                    skip.add(m);
                }
            });
            BotTravel.Fighter f = BotTravel.Fighter.of(c);
            int from = c.getMapId();
            boolean boat = BotTravel.boat(c.getLevel(), c.getMeso());
            Set<Integer> players = BotWorld.playerMaps();
            Set<Integer> invited = BotWorld.invitedMaps(c.getId());
            pendingLevel = c.getLevel();
            int level = c.getLevel();
            pending = CHOOSER.submit(() -> choose(from, level, f, boat, skip, players, invited));
        }
    }

    /** The map, with the route's maps parsed too so the tick thread never meets a cold one. */
    static int choose(int from, int level, BotTravel.Fighter f, boolean boat, Set<Integer> skip, Set<Integer> playerMaps, Set<Integer> invited) {
        List<Integer> ranked = BotTravel.trainingMaps(from, f, boat, skip::contains, CANDIDATES);
        Map<Integer, Integer> legs = new HashMap<>();
        for (int cand : ranked) {
            for (int pm : playerMaps) {
                List<BotTravel.Link> r = BotTravel.route(cand, pm, boat);
                if (r != null) {
                    legs.merge(cand, r.size(), Math::min);
                }
            }
        }
        List<Integer> open = ranked.stream().filter(c -> !playerMaps.contains(c) || invited.contains(c)).toList();
        int m = !legs.isEmpty() ? BotLife.pickTraining(ranked, legs, playerMaps, invited) : weighted(open, level);
        if (m >= 0) {
            for (BotTravel.Link l : BotTravel.route(from, m, boat)) {
                BotTravel.route(l.to(), m, boat);
            }
        }
        return m;
    }

    /** One of the maps at random, by how well the level fits the crowd that trains there (BotZones). */
    private static int weighted(List<Integer> maps, int level) {
        if (maps.isEmpty()) {
            return -1;
        }
        if (Bot.rng().nextDouble() < BotZones.STRAY) {
            return maps.get(Bot.rng().nextInt(maps.size()));
        }
        double total = 0;
        for (int m : maps) {
            total += BotZones.training(level, m);
        }
        double x = Bot.rng().nextDouble() * total;
        int last = -1;
        for (int m : maps) {
            last = m;
            x -= BotZones.training(level, m);
            if (x < 0) {
                break;
            }
        }
        return last;
    }

    /** Back from town life: forget the trips of the last activity and pick his training map afresh. */
    void resume() {
        off = false;
        choiceLevel = -1;
        ourDest = -1;
        orderDest = -1;
        restUntil = 0;
        lastMap = -1;
    }

    int map() {
        return choice;
    }

    /** Takes the next job of his plan as soon as JobAdvance allows it, then spends the AP / SP it leaves. */
    void job(Character c, long now) {
        int job = c.getJob().getId();
        if (now < jobAt) {
            return;
        }
        jobAt = now + JOB_CHECK_MS;
        if (JobAdvance.options(c).isEmpty()) {
            return;
        }
        if (plan == null) {
            plan = plan(BotBrain.notes(c));
        }
        int i = job == 0 ? 0 : plan.indexOf(job) + 1;
        if (i == 0 && job != 0 || i >= plan.size()) {
            return;
        }
        Job target = Job.getById(plan.get(i));
        if (target == null || !JobAdvance.options(c).contains(target)) {
            return;
        }
        String no = JobAdvance.advance(c, target);
        if (no != null) {
            Bot.log.info("[bot] job {}: {}", target, no);
            return;
        }
        BotBuild.spend(c);
        choiceLevel = -1; // new job, new numbers
    }

    /** The `plan: 100 110 111 112` line of his notes file (job ids); written with the default when missing. */
    static List<Integer> plan(Path notes) {
        try {
            if (Files.exists(notes)) {
                for (String l : Files.readAllLines(notes, StandardCharsets.UTF_8)) {
                    if (l.startsWith("plan:")) {
                        return Arrays.stream(l.substring(5).trim().split("\\s+")).map(Integer::valueOf).toList();
                    }
                }
            } else {
                Files.createDirectories(notes.toAbsolutePath().getParent());
            }
            Files.writeString(notes, "plan: " + String.join(" ", DEFAULT_PLAN.stream().map(String::valueOf).toList()) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | NumberFormatException e) {
            Bot.log.error("[bot] plan line unreadable, using the default", e);
        }
        return DEFAULT_PLAN;
    }
}
