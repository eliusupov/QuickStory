package server.bot;

import server.bot.brain.BotBrain;
import server.bot.fight.BotFarm;
import server.bot.move.BotNav;

import client.Character;
import client.Skill;
import client.SkillFactory;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.opcodes.SendOpcode;

import java.awt.Point;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless playtest of the real Bot tick loop (see BotSim): map 100020000 (Rain-Forest East of Henesys: ground platform 94,
 * upper platform 37 reachable only by ladder, jump-up ledges 44/41/54 above that) with real Pigs / Ribbon Pigs, a fixed
 * level 40 Fighter and a fake owner. Time is the wall clock, so each wait ends as soon as the behaviour shows up.
 * A failing scenario is a bot bug, not a test bug.
 */
@Tag("sim")
class BotSimTest {
    private static final int MAP = 100020000;
    private static final Point GROUND_AT = new Point(-60, 215), LEDGE_AT = new Point(-125, 125), UPPER_AT = new Point(700, 5), TOP_AT = new Point(700, -175);
    private static final int NIMBLE_FEET = 1002;
    private static final int IRON_BODY = 1001003;
    private static final int POWER_STRIKE = 1001004;
    private static final int SLASH_BLAST = 1001005;
    private static final int SWORD_BOOSTER = 1101004;
    private static final int PIG = 1210100;
    private static final int RIBBON_PIG = 1210102;
    private static final int[] FIGHTER_SKILLS = {NIMBLE_FEET, 3, IRON_BODY, 20, POWER_STRIKE, 20, SLASH_BLAST, 20, SWORD_BOOSTER, 20};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static BotSim sim(Point botAt, Point ownerAt) throws Exception {
        return sim(MAP, botAt, ownerAt);
    }

    private static BotSim sim(int mapId, Point botAt, Point ownerAt) throws Exception {
        BotSim s = new BotSim(mapId, botAt, ownerAt, FIGHTER_SKILLS);
        s.kit(4000, 1500, 100, 100);
        return s;
    }

    private static void assertNoTickErrors(BotSim s) {
        assertTrue(s.tickErrors.isEmpty(), "Bot.tick threw (swallowed + logged in the real server): " + s.tickErrors);
    }

    private static String stat(List<Integer> attacks) {
        long skill = attacks.stream().filter(a -> a != 0).count();
        return attacks.size() + " attacks, " + skill + " with a skill " + attacks.stream().filter(a -> a != 0).distinct().toList();
    }

    @Test
    void missesOpenTheInvincibilityWindowToo() throws Exception {
        java.util.Random always = new java.util.Random(1) {
            @Override
            public double nextDouble() {
                return 0; // every dodge roll is a miss
            }
        };
        try (BotSim s = sim(new Point(250, 215), new Point(150, 215))) {
            Bot.rng = always;
            try {
                s.mob(PIG, 250, 215);
                s.run(6000, () -> false);
            } finally {
                Bot.rng = null;
            }
            long hurts;
            synchronized (s.ownerClient) {
                hurts = s.ownerClient.got.stream().filter(p -> BotSim.opcode(p) == SendOpcode.DAMAGE_PLAYER.getValue() && (p[2] & 0xFF | (p[3] & 0xFF) << 8 | (p[4] & 0xFF) << 16 | (p[5] & 0xFF) << 24) == s.bot.getId()).count();
            }
            assertNoTickErrors(s);
            assertTrue(hurts >= 1 && hurts <= 6000 / 1500 + 1, "a client reports once per 1500 ms window, a miss included; got " + hurts + " in 6 s");
        }
    }

    @Test
    void groupedMobsGetSkillAttacksNotOnlyBasic() throws Exception {
        try (BotSim s = sim(new Point(250, 215), new Point(150, 215))) {
            for (int x : new int[]{190, 230, 280, 320, 360}) {
                s.mob(x % 2 == 0 ? PIG : RIBBON_PIG, x, 215);
            }
            s.run(5000, () -> s.attacks().stream().filter(a -> a == POWER_STRIKE || a == SLASH_BLAST).count() >= 2);
            List<Integer> attacks = s.attacks();
            System.out.println("[sim 1] " + stat(attacks) + ", mp " + s.bot.getMp() + "/" + s.bot.getCurrentMaxMp());
            assertNoTickErrors(s);
            assertTrue(attacks.size() > 0, "BUG: no attack at all in 5 s with five mobs next to him");
            assertTrue(attacks.stream().anyMatch(a -> a == POWER_STRIKE || a == SLASH_BLAST),
                    "BUG: only basic attacks against a mob group: " + stat(attacks));
        }
    }

    @Test
    void castsLearnedSelfBuffsAndRecastsAfterExpiry() throws Exception {
        try (BotSim s = sim(new Point(250, 215), new Point(150, 215))) {
            int[] buffs = {NIMBLE_FEET, SWORD_BOOSTER, IRON_BODY};
            s.run(4000, () -> s.bot.hasBuffFromSourceid(NIMBLE_FEET) && s.bot.hasBuffFromSourceid(SWORD_BOOSTER)
                    && s.bot.hasBuffFromSourceid(IRON_BODY));
            boolean[] first = new boolean[buffs.length];
            for (int i = 0; i < buffs.length; i++) {
                first[i] = s.bot.hasBuffFromSourceid(buffs[i]);
            }
            for (int id : buffs) { // what the duration timer does when a buff runs out
                Skill sk = SkillFactory.getSkill(id);
                s.bot.cancelEffect(sk.getEffect(s.bot.getSkillLevel(sk)), false, -1);
            }
            s.run(4000, () -> s.bot.hasBuffFromSourceid(NIMBLE_FEET) && s.bot.hasBuffFromSourceid(SWORD_BOOSTER)
                    && s.bot.hasBuffFromSourceid(IRON_BODY));
            System.out.println("[sim 2] first cast nimble/booster/ironbody " + first[0] + "/" + first[1] + "/" + first[2]
                    + ", recast " + s.bot.hasBuffFromSourceid(NIMBLE_FEET) + "/" + s.bot.hasBuffFromSourceid(SWORD_BOOSTER)
                    + "/" + s.bot.hasBuffFromSourceid(IRON_BODY));
            assertNoTickErrors(s);
            assertAll(
                    () -> assertTrue(first[0], "BUG: Nimble Feet (1002) never cast"),
                    () -> assertTrue(first[1], "BUG: Sword Booster (1101004) never cast"),
                    () -> assertTrue(first[2], "BUG: Iron Body (1001003) never cast"),
                    () -> assertTrue(s.bot.hasBuffFromSourceid(NIMBLE_FEET), "BUG: Nimble Feet not recast after expiry"),
                    () -> assertTrue(s.bot.hasBuffFromSourceid(SWORD_BOOSTER), "BUG: Sword Booster not recast after expiry"),
                    () -> assertTrue(s.bot.hasBuffFromSourceid(IRON_BODY), "BUG: Iron Body not recast after expiry"));
        }
    }

    private static int at(BotSim s, Point p) {
        return BotNav.of(s.map).platformAt(p);
    }

    @Test
    void climbsTheLadderToTheUpperPlatform() throws Exception {
        try (BotSim s = sim(new Point(-60, 215), new Point(-60, 215))) {
            int ground = at(s, GROUND_AT), upper = at(s, LEDGE_AT); // the ladder's top, the nearest platform up
            assertTrue(s.platform() == ground, "setup: bot starts on the ground platform, is on " + s.platform());
            s.mob(PIG, BotNav.of(s.map).plats.get(upper).x2() + 600, BotNav.of(s.map).plats.get(upper).y() - 30); // a mob away from the ladder top, so no touch knocks him off while he jumps for the grab
            invokeGoTo("go", "up", s);
            boolean arrived = s.run(12000, () -> s.platform() == upper && !climbing(s));
            s.run(700, () -> false); // the batch with the short climb leaves within 510 ms
            List<Integer> st = s.stances();
            boolean climbed = st.stream().anyMatch(v -> v >= 14 && v <= 17);
            System.out.println("[sim 3] arrived=" + arrived + " at " + s.bot.getPosition() + " plat " + s.platform()
                    + " climbStance=" + climbed + " distinctStances=" + st.stream().distinct().sorted().toList());
            assertNoTickErrors(s);
            assertTrue(climbed, "BUG: no ladder/rope stance (14-17) in the movement packets");
            assertTrue(arrived, "BUG: never arrived on the upper platform, ended at " + s.bot.getPosition());
        }
    }

    /** Perion West Street Corner (102010000): platform 104 -> 113 is a rope (no ladder, no jump-up) at x=520. */
    @Test
    void climbsTheRopeToTheUpperPlatform() throws Exception {
        try (BotSim s = sim(102010000, new Point(450, 1689), new Point(450, 1689))) {
            assertTrue(s.platform() == 104, "setup: bot starts on platform 104, is on " + s.platform());
            invokeGoTo("go", "up", s);
            boolean arrived = s.run(10000, () -> s.platform() == 113 && !climbing(s));
            List<Integer> st = s.stances();
            boolean climbed = st.stream().anyMatch(v -> v >= 16 && v <= 17);
            System.out.println("[sim 3b] arrived=" + arrived + " at " + s.bot.getPosition() + " plat " + s.platform()
                    + " ropeStance=" + climbed + " distinctStances=" + st.stream().distinct().sorted().toList());
            assertNoTickErrors(s);
            assertTrue(climbed, "BUG: no rope stance (16/17) in the movement packets");
            assertTrue(arrived, "BUG: never arrived on the platform above, ended at " + s.bot.getPosition());
        }
    }

    @Test
    void goPlatformUpperGoesThereAndStays() throws Exception {
        try (BotSim s = sim(new Point(700, 5), new Point(700, 5))) {
            int top = at(s, TOP_AT);
            assertTrue(s.platform() == at(s, UPPER_AT), "setup: bot starts on the middle platform, is on " + s.platform());
            for (int x : new int[]{300, 360, 420, 480}) { // the lure: more mobs on his own platform, out of his reach
                s.mob(PIG, x, 5);
            }
            s.mob(PIG, 700, -175);
            s.mob(RIBBON_PIG, 800, -175);
            // BotBrain numbers platforms P1.. by its world() text; ask it the same way the prompt does
            s.self.brain.world(s.bot);
            List<Integer> labels = s.self.brain.labels;
            int i = labels.indexOf(top);
            assertTrue(i >= 0, "setup: platform " + top + " is in the prompt's platform list " + labels);
            invokeGoTo("go_platform", "P" + (i + 1), s);
            boolean arrived = s.run(14000, () -> s.platform() == top && !climbing(s));
            int[] left = {0};
            if (arrived) {
                s.run(4000, () -> {
                    if (s.platform() != top && !climbing(s)) {
                        left[0]++;
                    }
                    return false;
                });
            }
            System.out.println("[sim 4] arrivedOnTop=" + arrived + ", ticks off the top platform in the following 4 s: " + left[0]
                    + ", now plat " + s.platform() + " " + s.bot.getPosition() + ", " + stat(s.attacks()));
            assertNoTickErrors(s);
            assertTrue(arrived, "BUG: never reached the top platform, ended at " + s.bot.getPosition() + " plat " + s.platform());
            assertTrue(left[0] == 0, "BUG: left the platform he was sent to (autonomy override): " + left[0] + " ticks elsewhere");
        }
    }

    @Test
    void lowHpDrinksAPotion() throws Exception {
        try (BotSim s = sim(new Point(250, 215), new Point(150, 215))) {
            int max = s.bot.getCurrentMaxHp();
            s.bot.updateHp(max * 3 / 10);
            int before = s.bot.getHp();
            int potions = potions(s.bot, 2000002);
            s.run(4000, () -> s.bot.getHp() > before || potions(s.bot, 2000002) < potions);
            System.out.println("[sim 5] hp " + before + " -> " + s.bot.getHp() + "/" + max + ", potions " + potions + " -> " + potions(s.bot, 2000002));
            assertNoTickErrors(s);
            assertTrue(potions(s.bot, 2000002) < potions && s.bot.getHp() > before, "BUG: HP at 30% and no potion used");
        }
    }

    /** Mobs on every spawn platform of the map, standing on its middle. */
    private static List<Integer> populate(BotSim s) {
        BotNav nav = BotNav.of(s.map);
        List<Integer> circuit = BotFarm.circuits(nav, s.map).get(0);
        for (int p : circuit) {
            s.mob(PIG, nav.plats.get(p).cx(), nav.plats.get(p).y() - 30);
        }
        return circuit;
    }

    @Test
    void farmsTheWholeMapAndNeverStandsAround() throws Exception {
        try (BotSim s = sim(new Point(-60, 215), new Point(-60, 215))) {
            List<Integer> circuit = populate(s);
            s.self.circuit.dwellMs = 6000; // the sim's mobs never die, so the dwell cap is what moves him on
            java.util.Set<Integer> seen = new java.util.HashSet<>();
            long[] last = {BotClock.now(), 0, 0}; // sample time, last move, last attack
            int[] seenAttacks = {0};
            Point[] prev = {s.bot.getPosition()};
            long[] busyMs = {0, 0}; // productive, total
            s.run(70_000, () -> {
                long now = BotClock.now();
                seen.add(s.platform());
                int n = s.attacks().size();
                if (n > seenAttacks[0]) {
                    seenAttacks[0] = n;
                    last[2] = now;
                }
                if (!s.bot.getPosition().equals(prev[0]) || climbing(s)) {
                    prev[0] = s.bot.getPosition();
                    last[1] = now;
                }
                busyMs[1] += now - last[0];
                busyMs[0] += now - last[0] > 0 && (now - last[1] < 400 || now - last[2] < 1000) ? now - last[0] : 0;
                last[0] = now;
                return false;
            });
            double busy = busyMs[0] / (double) busyMs[1];
            System.out.println("[sim farm] circuit " + circuit + ", platforms stood on " + seen + ", busy " + Math.round(busy * 100) + "%");
            assertNoTickErrors(s);
            assertTrue(seen.stream().filter(circuit::contains).count() >= 3, "BUG: farmed fewer than 3 circuit platforms in 70 s: " + seen);
            assertTrue(busy >= 0.9, "BUG: attacking or walking only " + Math.round(busy * 100) + "% of the time");
        }
    }

    @Test
    void farmHerePinsAndFarmMapUnpins() throws Exception {
        try (BotSim s = sim(new Point(-60, 215), new Point(-60, 215))) {
            BotNav nav = BotNav.of(s.map);
            int home = s.platform();
            List<Integer> circuit = BotFarm.circuits(nav, s.map).get(0);
            for (int p : circuit) { // mobs only elsewhere: pinned he waits, free he goes
                if (p != home) {
                    s.mob(PIG, nav.plats.get(p).cx(), nav.plats.get(p).y() - 30);
                }
            }
            s.self.farmSpot = new Point(s.bot.getPosition());
            s.run(8000, () -> s.platform() != home);
            assertTrue(s.platform() == home, "BUG: pinned (farm_here) but left his platform for " + s.platform());
            s.self.farmSpot = null;
            assertTrue(s.run(40_000, () -> s.platform() != home && !climbing(s)), "BUG: unpinned (farm_map) but never left platform " + home);
            assertNoTickErrors(s);
        }
    }

    private static boolean climbing(BotSim s) {
        return Math.abs(s.bot.getStance()) >> 1 >= 7 && Math.abs(s.bot.getStance()) >> 1 <= 8;
    }

    private static int potions(Character c, int id) {
        int n = 0;
        for (Item it : c.getInventory(InventoryType.USE)) {
            if (it.getItemId() == id) {
                n += it.getQuantity();
            }
        }
        return n;
    }

    private static void invokeGoTo(String action, String arg, BotSim s) {
        String said = s.self.brain.goTo(s.bot, new BotBrain.Action(action, arg, 1, "ok"), "ok");
        assertTrue("ok".equals(said), "setup: BotBrain.goTo(" + action + " " + arg + ") answered: " + said);
    }
}
