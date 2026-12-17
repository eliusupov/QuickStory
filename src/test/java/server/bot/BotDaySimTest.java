package server.bot;

import server.bot.life.BotSolo;
import server.bot.life.BotTravel;
import server.bot.life.BotTravelMap;
import server.bot.move.BotNav;
import server.bot.shop.BotShopData;

import client.Character;
import client.Job;
import client.Skill;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.opcodes.SendOpcode;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A bot on its own (no leader) for bot.day.min virtual minutes (default 2) on the map BotTravel picks for his numbers, through the real Bot loop:
 * prints exceptions, WARN/ERROR logs, idle stretches, skill mix, exp, mesos, bag, ammo, autoban points. -Dbot.day='Fighter' selects by name.
 */
@Tag("sim")
class BotDaySimTest {
    record Spec(Job job, int level) {
        @Override
        public String toString() {
            return job + " L" + level;
        }
    }

    static Stream<Spec> specs() {
        Pattern only = Pattern.compile(System.getProperty("bot.day", ""), Pattern.CASE_INSENSITIVE);
        return Stream.of(new Spec(Job.BEGINNER, 4), new Spec(Job.BEGINNER, 9), new Spec(Job.FIGHTER, 45), new Spec(Job.PAGE, 38), new Spec(Job.SPEARMAN, 62),
                new Spec(Job.FP_WIZARD, 32), new Spec(Job.IL_WIZARD, 50), new Spec(Job.CLERIC, 40), new Spec(Job.HUNTER, 33), new Spec(Job.CROSSBOWMAN, 45),
                new Spec(Job.ASSASSIN, 35), new Spec(Job.BANDIT, 50), new Spec(Job.BRAWLER, 35), new Spec(Job.GUNSLINGER, 40),
                new Spec(Job.DAWNWARRIOR2, 35), new Spec(Job.DAWNWARRIOR3, 72), new Spec(Job.DAWNWARRIOR3, 110), new Spec(Job.BLAZEWIZARD2, 35), new Spec(Job.BLAZEWIZARD3, 72), new Spec(Job.BLAZEWIZARD3, 110), new Spec(Job.WINDARCHER2, 40),
                new Spec(Job.WINDARCHER3, 72), new Spec(Job.WINDARCHER3, 110), new Spec(Job.NIGHTWALKER2, 40), new Spec(Job.NIGHTWALKER3, 72), new Spec(Job.NIGHTWALKER3, 110), new Spec(Job.THUNDERBREAKER2, 35), new Spec(Job.THUNDERBREAKER3, 72), new Spec(Job.THUNDERBREAKER3, 110),
                new Spec(Job.ARAN2, 35), new Spec(Job.ARAN3, 72), new Spec(Job.ARAN4, 125), new Spec(Job.EVAN4, 45), new Spec(Job.EVAN7, 85), new Spec(Job.EVAN9, 125), new Spec(Job.EVAN10, 165))
                .filter(sp -> only.matcher(sp.toString()).find());
    }

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static final List<String> LOGS = new ArrayList<>();

    private static void captureLogs() {
        LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
        AbstractAppender ap = new AbstractAppender("day", null, null, true, org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent e) {
                if (e.getLevel().isMoreSpecificThan(Level.WARN)) {
                    LOGS.add(e.getLevel() + " " + e.getLoggerName() + ": " + e.getMessage().getFormattedMessage() + (e.getThrown() == null ? "" : " | " + e.getThrown()));
                }
            }
        };
        ap.start();
        ctx.getConfiguration().getRootLogger().addAppender(ap, Level.WARN, null);
        ctx.updateLoggers();
    }

    private static int ammo(Character c) {
        int n = 0;
        for (Item it : c.getInventory(InventoryType.USE)) {
            int g = it.getItemId() / 1000;
            if (g == 2060 || g == 2061 || g == 2070 || g == 2330) {
                n += it.getQuantity();
            }
        }
        return n;
    }

    private static String autoban(Character c) throws Exception {
        java.lang.reflect.Field f = client.autoban.AutobanManager.class.getDeclaredField("points");
        f.setAccessible(true);
        return String.valueOf(f.get(c.getAutobanManager()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("specs")
    void aDayInTheLife(Spec sp) throws Exception {
        captureLogs();
        LOGS.clear();
        long minutes = Long.getLong("bot.day.min", 2); // the start of a day (shop run, first fights) for every class; -Dbot.day.min=60 for the long report
        long w0 = System.nanoTime();
        int map;
        try (BotSim probe = new BotSim(true, 100000000, new Point(0, 0), new Point(0, 0), sp.job(), sp.level())) {
            map = BotTravelMap.trainingMap(100000000, BotTravel.Fighter.of(probe.bot), false, m -> false);
        }
        assertTrue(map > 0, "a training map");
        try (BotSim s = new BotSim(true, map, new Point(0, 0), new Point(0, 0), sp.job(), sp.level()).live(7)) {
            int n = 0;
            for (int[] m : s.natives) {
                if (n++ < 24) {
                    s.mob(m[0], m[1], m[2]);
                }
            }
            BotNav nav = BotNav.of(s.map);
            BotNav.Plat home = nav.plats.values().stream().max(java.util.Comparator.<BotNav.Plat>comparingLong(pl -> s.map.getAllMonsters().stream()
                    .filter(m -> nav.platformAt(m.getPosition()) == pl.id()).count()).thenComparingInt(pl -> pl.x2() - pl.x1())).orElseThrow();
            s.bot.setPosition(BotEval.stand(s, home, home.cx()));
            s.self.lead(null);
            pin(s.self, map, s.bot.getLevel());
            for (BotShopData.Use u : BotShopData.uses(s.bot)) { // few potions left: the shop run happens in the first minutes
                if (u.kind() == BotShopData.Kind.HP || u.kind() == BotShopData.Kind.MP) {
                    s.bot.getInventory(InventoryType.USE).getItem(u.slot()).setQuantity((short) 10);
                }
            }
            BotProbe pr = new BotProbe(s);
            Character b = s.bot;
            int lv0 = b.getLevel();
            int exp0 = b.getExp();
            long mesos0 = b.getMeso();
            int ammo0 = ammo(b);
            int hp0 = BotProbe.hpPotions(b);
            Job job0 = b.getJob();
            Map<Integer, Integer> skills = new TreeMap<>();
            Map<String, Integer> modes = new TreeMap<>();
            Map<Integer, Integer> maps = new TreeMap<>();
            List<String> events = new ArrayList<>();
            java.util.Set<String> seen = new java.util.TreeSet<>();
            Pattern topic = Pattern.compile("(buff|skill-skip|shop|ammo)=([^,}]*)");
            int[] pk = {0};
            long[] idleFrom = {BotClock.now()};
            Point[] last = {new Point(b.getPosition())};
            long[] lastSwing = {BotClock.now()};
            long[] longestNoSwing = {0};
            int[] idles = {0};
            int[] minAmmo = {ammo0};
            int[] minHp = {hp0};
            int[] sampleAt = {0};
            int[] lvl = {lv0};
            boolean[] jobSeen = {false};
            long t0 = BotClock.now();
            long w1 = System.nanoTime();
            s.run(minutes * 60_000, () -> {
                long now = BotClock.now();
                synchronized (s.ownerClient) {
                    for (; pk[0] < s.ownerClient.got.size(); pk[0]++) {
                        byte[] p = s.ownerClient.got.get(pk[0]);
                        int op = BotSim.opcode(p);
                        if ((op == SendOpcode.CLOSE_RANGE_ATTACK.getValue() || op == SendOpcode.RANGED_ATTACK.getValue() || op == SendOpcode.MAGIC_ATTACK.getValue()) && i32(p, 2) == b.getId()) {
                            skills.merge((p[8] & 0xFF) > 0 ? i32(p, 9) : 0, 1, Integer::sum);
                            lastSwing[0] = now;
                        }
                    }
                    if (s.ownerClient.got.size() > 5000) {
                        s.ownerClient.got.clear();
                        pk[0] = 0;
                    }
                }
                if (b.getLevel() != lvl[0] || b.getJob() != job0 && !jobSeen[0]) {
                    jobSeen[0] |= b.getJob() != job0;
                    events.add(String.format("t=%ds level %d->%d job %s map %d", (now - t0) / 1000, lvl[0], b.getLevel(), b.getJob(), b.getMapId()));
                    lvl[0] = b.getLevel();
                }
                if (++sampleAt[0] % 16 == 0) {
                    String mode = s.self.mode();
                    modes.merge(mode, 1, Integer::sum);
                    java.util.regex.Matcher mt = topic.matcher(pr.decisions());
                    while (mt.find() && seen.size() < 40) {
                        seen.add(mt.group(1) + "=" + mt.group(2));
                    }
                    maps.merge(b.getMapId(), 1, Integer::sum);
                    minAmmo[0] = Math.min(minAmmo[0], ammo(b));
                    minHp[0] = Math.min(minHp[0], BotProbe.hpPotions(b));
                    Point p = b.getPosition();
                    boolean moved = p.distance(last[0]) > 3 || !b.isAlive() || now < pr.swingUntil();
                    if (moved || now - lastSwing[0] < 1500) {
                        if (now - idleFrom[0] > 20_000) {
                            idles[0]++;
                            events.add(String.format("idle %ds ending t=%ds at %d,%d map %d mode '%s' | %s", (now - idleFrom[0]) / 1000, (now - t0) / 1000, p.x, p.y, b.getMapId(), mode, pr.decisions()));
                        }
                        idleFrom[0] = now;
                        last[0] = new Point(p);
                    }
                    longestNoSwing[0] = Math.max(longestNoSwing[0], now - lastSwing[0]);
                }
                return false;
            });
            StringBuilder out = new StringBuilder("\n===== DAY " + sp + " on map " + map + " (" + minutes + " min, choose " + (w1 - w0) / 1_000_000_000 + "s, run " + (System.nanoTime() - w1) / 1_000_000_000 + "s) =====\n");
            out.append(String.format("level %d->%d exp %d->%d job %s->%s mesos %d->%d (kills %d drops %d)\n", lv0, b.getLevel(), exp0, b.getExp(), job0, b.getJob(), mesos0, b.getMeso(), s.live.kills, s.live.drops));
            out.append("attacks by skill id (0 = basic): ").append(skills).append('\n');
            out.append("learned: ");
            for (Map.Entry<Skill, Character.SkillEntry> e : b.getSkills().entrySet()) {
                if (e.getValue().skillevel > 0) {
                    out.append(e.getKey().getId()).append('/').append(e.getValue().skillevel).append(' ');
                }
            }
            out.append("\nseen: ").append(seen).append("\nmodes: ").append(modes).append("\nmaps: ").append(maps).append('\n');
            out.append(String.format("mp potions %d, hp potions %d->%d (min %d), ammo %d->%d (min %d), free slots equip %d use %d etc %d setup %d, hp %d/%d mp %d/%d alive %s\n", BotShopData.count(BotShopData.uses(b), BotShopData.Kind.MP), hp0, BotProbe.hpPotions(b), minHp[0], ammo0, ammo(b), minAmmo[0],
                    b.getInventory(InventoryType.EQUIP).getNumFreeSlot(), b.getInventory(InventoryType.USE).getNumFreeSlot(), b.getInventory(InventoryType.ETC).getNumFreeSlot(), b.getInventory(InventoryType.SETUP).getNumFreeSlot(),
                    b.getHp(), b.getCurrentMaxHp(), b.getMp(), b.getCurrentMaxMp(), b.isAlive()));
            out.append("autoban points ").append(autoban(b)).append(", banned ").append(b.isBanned()).append(", longest no-swing ").append(longestNoSwing[0] / 1000).append("s, idle stretches ").append(idles[0]).append('\n');
            events.forEach(e -> out.append("  ").append(e).append('\n'));
            if (s.live.kills == 0 || longestNoSwing[0] > 60_000) {
                out.append("  stalled at ").append(b.getPosition()).append(" wearing ").append(b.getInventory(InventoryType.EQUIPPED).list().stream().map(i -> i.getItemId()).toList()).append(", last decisions: ").append(pr.decisions()).append('\n');
            }
            int e0 = b.getExp();
            b.gainExp(10, false, false);
            out.append("gainExp(10) moved exp ").append(e0).append("->").append(b.getExp()).append("; mobs here: ");
            s.map.getAllMonsters().stream().limit(3).forEach(m -> out.append(m.getId()).append(" lv").append(m.getLevel()).append(" exp").append(m.getExp()).append(" hp").append(m.getMaxHp()).append("; "));
            out.append((char) 10);
            out.append("tick errors ").append(s.tickErrors.size()).append('\n');
            s.tickErrors.stream().limit(3).forEach(e -> out.append("  ").append(BotProbe.where(e)).append('\n'));
            out.append("warn/error logs ").append(LOGS.size()).append('\n');
            LOGS.stream().distinct().limit(8).forEach(l -> out.append("  ").append(l, 0, Math.min(l.length(), 300)).append('\n'));
            System.out.println(out);
            assertTrue(s.tickErrors.isEmpty(), "tick errors: " + s.tickErrors.stream().limit(3).map(BotProbe::where).toList());
        }
    }

    /** The sim cannot run a real portal walk (no channel, no cash shop), so his training map is where the sim put him. */
    private static void pin(Bot b, int map, int level) throws Exception {
        for (String[] f : new String[][]{{"choice", "" + map}, {"choiceLevel", "" + level}}) {
            java.lang.reflect.Field fl = BotSolo.class.getDeclaredField(f[0]);
            fl.setAccessible(true);
            fl.setInt(b.solo, Integer.parseInt(f[1]));
        }
    }

    private static int i32(byte[] p, int at) {
        return (p[at] & 0xFF) | (p[at + 1] & 0xFF) << 8 | (p[at + 2] & 0xFF) << 16 | (p[at + 3] & 0xFF) << 24;
    }
}
