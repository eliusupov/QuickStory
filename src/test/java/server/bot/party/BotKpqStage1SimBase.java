package server.bot.party;

import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotSim;
import server.bot.move.BotNav;

import client.Character;
import client.Job;
import net.server.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import scripting.event.EventInstanceManager;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kerning PQ stage 1 from the start, over many parties: the leader (a real player) and 2-4 low-level bots enter at the stage's spawn; every bot asks Cloto,
 * hunts its coupons from the real Ligators, gets its pass and hands it to the leader. A scenario fixes the seeds, the classes and levels, Cloto's draw,
 * how often the leader kills and where he stands. The scenarios are dealt over the slice classes so they run in parallel JVMs.
 */
@Tag("sim")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class BotKpqStage1SimBase {
    private static final int STAGE1 = 103000800, SLICES = 16, CASES = 48;
    private static final int[] POOL = {1, 3, 7}; // Cloto's questions of 10, 20 and 8 coupons: no one question bigger than half of what the party looks for
    private static final long[] LEAD_KILL_MS = {5_100, 3_000, 7_000, 4_000, 6_000}; // the owner live: 41 coupons looted at 20% a kill, 55 of the kills the bots', 765 s
    private static final Job[][] PARTIES = {
            {Job.BOWMAN, Job.MAGICIAN, Job.WARRIOR}, {Job.THIEF, Job.WARRIOR, Job.BOWMAN}, {Job.MAGICIAN, Job.MAGICIAN, Job.THIEF},
            {Job.WARRIOR, Job.BOWMAN}, {Job.THIEF, Job.MAGICIAN, Job.WARRIOR, Job.BOWMAN}, {Job.PIRATE, Job.MAGICIAN, Job.BOWMAN}};

    /** leadAt: 0 the stage spawn, else the n-th Ligator spawn point of the map. */
    record Scenario(int n, long seed, List<Job> jobs, int[] questions, int level, long leadKillMs, int leadAt) {
        @Override
        public String toString() {
            return "#" + n + " " + jobs + " lv" + level + " q" + java.util.Arrays.toString(questions) + " lead " + leadKillMs + " ms at " + leadAt + " seed " + seed;
        }
    }

    abstract int slice();

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    static List<Scenario> scenarios() {
        int[] answers = BotKpq.script().answers();
        Random draw = new Random(3);
        List<Scenario> out = new ArrayList<>();
        for (int i = 0; i < CASES; i++) {
            Job[] jobs = PARTIES[i % PARTIES.length];
            int[] qs;
            do { // about 13 coupons a bot, as the live runs looted
                qs = IntStream.range(0, jobs.length).map(k -> POOL[draw.nextInt(POOL.length)]).toArray();
            } while (Math.abs(IntStream.of(qs).map(q -> answers[q - 1]).sum() - 13 * jobs.length) > 2);
            out.add(new Scenario(i, i == 0 ? 11 : 100 + i, List.of(jobs), qs, 21 + i * 7 % 10, LEAD_KILL_MS[i % LEAD_KILL_MS.length], i % 4 == 3 ? i : 0));
        }
        return out;
    }

    Stream<Scenario> mine() {
        return scenarios().stream().filter(s -> s.n() % SLICES == slice());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mine")
    void botsBringTheirPassesFromTheSpawn(Scenario sc) throws Exception {
        Point spawn;
        try (BotSim probe = new BotSim(STAGE1, new Point(0, 0), new Point(0, 0))) {
            spawn = new Point(probe.map.getPortal(0).getPosition());
        }
        try (BotSim s = new BotSim(false, STAGE1, spawn, spawn, sc.jobs().get(0), sc.level())) {
            Server srv = Server.getInstance();
            Mockito.when(srv.getCurrentTime()).thenAnswer(i -> BotClock.now() + 10_000);
            net.server.channel.Channel ch = srv.getWorld(0).getChannel(1);
            Mockito.when(srv.getChannel(Mockito.anyInt(), Mockito.anyInt())).thenReturn(ch);
            int[] at = s.natives.get(sc.leadAt() % s.natives.size());
            Character lead = BotKpqTest.lead(s, sc.leadAt() == 0 ? new Point(spawn) : new Point(at[1], at[2]));
            List<Bot> bots = new ArrayList<>(List.of(s.self));
            for (int k = 1; k < sc.jobs().size(); k++) {
                bots.add(s.addBot(53 + k, "Sim" + sc.jobs().get(k).name(), new Point(spawn), sc.jobs().get(k), sc.level() + k % 3 - 1));
            }

            Iterator<Integer> draws = IntStream.of(sc.questions()).iterator();
            Map<Integer, Integer> grid = new HashMap<>() {
                @Override
                public Integer put(Integer id, Integer q) { // Cloto's draw, the scenario's
                    return super.put(id, q > 0 && !containsKey(id) ? draws.next() : q);
                }
            };
            EventInstanceManager eim = BotKpqTest.event(lead, grid, bots.stream().map(b -> b.bot).toList());
            for (Bot b : bots) {
                b.leader = lead;
                b.bot.setMapTransitionComplete();
                BotKpqTest.online(b.bot);
                b.bot.setEventInstance(eim); // a real character, no spy: a Mockito spy of Character slows every Character call of the sim
                BotKpqRunSimTest.liveGear(b.bot);
            }
            net.server.world.Party party = new net.server.world.Party(1, new net.server.world.PartyCharacter(lead));
            party.addMember(new net.server.world.PartyCharacter(lead));
            lead.setParty(party);
            lead.setLevel(200); // his kills' exp must not level him: the sim player has no guild record to update
            for (Bot b : bots) {
                party.addMember(new net.server.world.PartyCharacter(b.bot));
                b.bot.setParty(party);
            }
            Random rnd = new Random(sc.seed());
            dropDice().setSeed(sc.seed());
            s.steps = () -> 16 + rnd.nextInt(201); // the live server's ticks come 18-600 ms apart
            BotKpqTest.realDrops(9300001);
            s.live(sc.seed()).live.fakeDrops = false;
            for (int[] n : s.natives) {
                s.mob(n[0], n[1], n[2]);
            }

            List<BotEvents.Row> rows = new ArrayList<>();
            BotEvents.capture(rows::addAll);
            long start = BotClock.now();
            boolean done;
            try {
                long[] leadKill = {BotClock.now() + sc.leadKillMs()};
                done = s.run(15 * 60_000, () -> {
                    if (sc.leadKillMs() > 0 && BotClock.now() >= leadKill[0]) { // the owner hunts too: a Ligator of his, its drops his and his party's
                        leadKill[0] += sc.leadKillMs();
                        s.map.getAllMonsters().stream().filter(m -> m.isAlive()).skip(rnd.nextInt(5)).findFirst()
                                .ifPresent(m -> s.map.damageMonster(lead, m, m.getHp()));
                    }
                    return BotKpqRunSimTest.passesAtLeader(s, lead) == bots.size();
                });
            } finally {
                BotEvents.flush();
                BotEvents.capture(null);
            }
            long navFails = rows.stream().filter(r -> r.kind() == BotEvents.Kind.NAV_FAIL.ordinal()).count();
            long stucks = rows.stream().filter(r -> r.kind() == BotEvents.Kind.STUCK.ordinal()).count();
            StringBuilder why = new StringBuilder();
            for (Bot b : bots) {
                why.append("\n ").append(b.bot.getName()).append(" lv").append(b.bot.getLevel()).append(" grid ").append(grid.get(b.bot.getId()))
                        .append(" coupons ").append(b.bot.getItemQuantity(BotKpq.COUPON, false)).append(" pass ").append(b.bot.getItemQuantity(BotKpq.PASS, false))
                        .append(" hp ").append(b.bot.getHp()).append('/').append(b.bot.getCurrentMaxHp()).append(" at ").append(b.bot.getPosition())
                        .append(" plat ").append(BotNav.of(s.map).platformAt(b.bot.getPosition())).append(" mode ").append(b.mode())
                        .append(" noWay ").append(b.move.noWay).append(" dealt/min ").append(b.stats.dealt * 60_000 / Math.max(1, BotClock.now() - start)).append(" taken/min ").append(b.stats.taken * 60_000 / Math.max(1, BotClock.now() - start));
            }
            System.out.println("KPQ run " + sc + ": " + (BotClock.now() - start) / 1000 + " s sim, done " + done + ", kills " + s.live.kills + ", nav fails " + navFails + ", stuck " + stucks + why);
            assertTrue(done, "passes at the leader " + BotKpqRunSimTest.passesAtLeader(s, lead) + " " + s.tickErrors + why);
            for (Bot b : bots) {
                assertEquals(0, (int) grid.get(b.bot.getId()), b.bot.getName() + " answered Cloto");
            }
            Map<String, Long> spots = new HashMap<>(); // a loop: the same bot stuck again and again at one spot
            rows.stream().filter(r -> r.kind() == BotEvents.Kind.STUCK.ordinal()).forEach(r -> spots.merge(r.charId() + "@" + r.a() / 40 + "," + r.b() / 40, 1L, Long::sum));
            long worst = spots.values().stream().mapToLong(Long::longValue).max().orElse(0);
            long minutes = (BotClock.now() - start) / 60_000 + 1; // a 5 s target drop now and then on his platform is play, one spot every few seconds is a loop
            assertTrue(navFails <= 3 && worst <= minutes, "nav fails " + navFails + ", most STUCK at one spot " + worst + " " + spots);
        }
    }

    /** The server's drop dice (tools.Randomizer's generator), to fix a scenario's drops. */
    private static Random dropDice() throws Exception {
        java.lang.reflect.Field f = tools.Randomizer.class.getDeclaredField("rand");
        f.setAccessible(true);
        return (Random) f.get(null);
    }
}

class BotKpqStage1Slice0SimTest extends BotKpqStage1SimBase { int slice() { return 0; } }
class BotKpqStage1Slice1SimTest extends BotKpqStage1SimBase { int slice() { return 1; } }
class BotKpqStage1Slice2SimTest extends BotKpqStage1SimBase { int slice() { return 2; } }
class BotKpqStage1Slice3SimTest extends BotKpqStage1SimBase { int slice() { return 3; } }
class BotKpqStage1Slice4SimTest extends BotKpqStage1SimBase { int slice() { return 4; } }
class BotKpqStage1Slice5SimTest extends BotKpqStage1SimBase { int slice() { return 5; } }
class BotKpqStage1Slice6SimTest extends BotKpqStage1SimBase { int slice() { return 6; } }
class BotKpqStage1Slice7SimTest extends BotKpqStage1SimBase { int slice() { return 7; } }
class BotKpqStage1Slice8SimTest extends BotKpqStage1SimBase { int slice() { return 8; } }
class BotKpqStage1Slice9SimTest extends BotKpqStage1SimBase { int slice() { return 9; } }
class BotKpqStage1Slice10SimTest extends BotKpqStage1SimBase { int slice() { return 10; } }
class BotKpqStage1Slice11SimTest extends BotKpqStage1SimBase { int slice() { return 11; } }
class BotKpqStage1Slice12SimTest extends BotKpqStage1SimBase { int slice() { return 12; } }
class BotKpqStage1Slice13SimTest extends BotKpqStage1SimBase { int slice() { return 13; } }
class BotKpqStage1Slice14SimTest extends BotKpqStage1SimBase { int slice() { return 14; } }
class BotKpqStage1Slice15SimTest extends BotKpqStage1SimBase { int slice() { return 15; } }
