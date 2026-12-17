package server.bot;

import server.bot.brain.BotData;
import server.bot.life.BotBuild;
import server.bot.life.BotSeed;

import client.Character;
import client.Job;
import client.Skill;
import client.SkillFactory;
import constants.game.ExpTable;
import constants.game.GameConstants;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

import java.awt.Point;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A new Cygnus, Aran or Evan bot walked from its beginner (level 1, the creator's recipe: Noblesse 1000, Legend 2000, Evan 2001) up its whole plan, one level at a time
 * through the server's own level-up (gainExp), BotSolo.job each level (the real advance and quest-reward path) and the bot's own SP/AP spend. Checks, per level:
 * the job is the one its level allows (quest Check.img lvmin), all AP is spent, quest rewards (Aran skills, Evan SP by book) arrive at their quest's level and not before,
 * and after every advance the bot, dressed for the job, attacks pigs. At the end: the SP sits where the build table puts it.
 */
@Tag("sim")
class BotClassProgressSimTest {
    private static final int PIG = 1210100;
    private static final int ID = 53; // BotSim's bot

    /** at[i] = the level job plan[i] is taken at (Quest.wz Check.img lvmin of its advance quest). */
    record Line(String name, int beginner, int[] plan, int[] at, int to) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Line> lines() {
        Stream.Builder<Line> out = Stream.builder();
        String[] names = {"Dawn Warrior", "Blaze Wizard", "Wind Archer", "Night Walker", "Thunder Breaker"};
        for (int i = 0; i < 5; i++) {
            int l = 1100 + i * 100;
            out.add(new Line(names[i], 1000, new int[]{l, l + 10, l + 11}, new int[]{10, 30, 70}, 120)); // the server's Cygnus level cap
        }
        out.add(new Line("Aran", 2000, new int[]{2100, 2110, 2111, 2112}, new int[]{10, 30, 70, 120}, 125));
        out.add(new Line("Evan", 2001, new int[]{2200, 2210, 2211, 2212, 2213, 2214, 2215, 2216, 2217, 2218}, new int[]{10, 20, 30, 40, 50, 60, 80, 100, 120, 160}, 165));
        return out.build();
    }

    /** Aran skills a quest pays, by quest: {quest, skill}; the level is the quest's lvmin (scripts/quest/217xx.js teachSkill). */
    private static final int[][] ARAN_QUEST_SKILLS = {{21703, 21000000}, {21720, 21001003}, {21733, 21100000}, {21734, 21100005}, {21740, 21100004}, {21748, 21100002}, {21758, 21110002}};

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static Data quest(String img, String path) {
        return DataProviderFactory.getDataProvider(WZFiles.QUEST).getData(img + ".img").getChildByPath(path);
    }

    private static int lvmin(int quest) {
        return DataTool.getInt(quest("Check", quest + "/0/lvmin"), 0);
    }

    private static int minJob(int quest) {
        return quest("Check", quest + "/0/job").getChildren().stream().mapToInt(d -> DataTool.getInt(d, 0)).min().orElse(0);
    }

    /** Evan's SP quests from Act.img: {quest, lvmin, book, sp}. */
    private static List<int[]> evanSpQuests() {
        List<int[]> rows = new ArrayList<>();
        for (int q = 22500; q <= 22600; q++) {
            Data sp = quest("Act", q + "/1/sp");
            if (sp == null) {
                continue;
            }
            for (Data a : sp.getChildren()) {
                Data jobs = a.getChildByPath("job");
                int job = DataTool.getInt(jobs.getChildren().get(0), 0);
                rows.add(new int[]{q, lvmin(q), GameConstants.getSkillBook(job), DataTool.getInt(a.getChildByPath("sp_value"), 0)});
            }
        }
        return rows;
    }

    private static boolean beginnerSkill(int id) {
        return JobFamily.beginner(id / 10000);
    }

    /** SP the character has earned in a book: what is left plus the levels of its skills. */
    private static int earned(Character c, int book) {
        int n = c.getRemainingSps()[book];
        for (Map.Entry<Skill, Character.SkillEntry> e : c.getSkills().entrySet()) {
            int id = e.getKey().getId();
            if (!beginnerSkill(id) && GameConstants.getSkillBook(id / 10000) == book) {
                n += e.getValue().skillevel;
            }
        }
        return n;
    }

    private static Map<Integer, Integer> stock() throws Exception {
        Map<Integer, Integer> stock = new HashMap<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(BotSimBuild.class.getResourceAsStream("shop-stock.tsv")))) {
            for (String line; (line = in.readLine()) != null; ) {
                String[] f = line.split("\t");
                stock.put(Integer.parseInt(f[0]), Integer.parseInt(f[1]));
            }
        }
        return stock;
    }

    private static int i32(byte[] p, int at) {
        return (p[at] & 0xFF) | (p[at + 1] & 0xFF) << 8 | (p[at + 2] & 0xFF) << 16 | (p[at + 3] & 0xFF) << 24;
    }

    /** The bot, dressed for its job, among pigs for up to 40 virtual seconds: the skill ids it attacked with (0 = basic). */
    private static Map<Integer, Integer> fight(BotSim s, Line l, Map<Integer, Integer> stock) throws Exception {
        Character b = s.bot;
        b.setPosition(new Point(250, 215));
        s.owner.setPosition(new Point(150, 215));
        BotSeed.seed(b, b.getLevel(), l.plan(), stock); // no levels to walk: it dresses and stocks him for his job, as the shops would
        b.updateHpMp(b.getCurrentMaxHp(), b.getCurrentMaxMp());
        int from;
        synchronized (s.ownerClient) {
            from = s.ownerClient.got.size();
        }
        Map<Integer, Integer> used = new TreeMap<>();
        int[] seen = {from};
        s.run(40_000, () -> {
            synchronized (s.ownerClient) {
                for (; seen[0] < s.ownerClient.got.size(); seen[0]++) {
                    byte[] p = s.ownerClient.got.get(seen[0]);
                    int op = BotSim.opcode(p);
                    if ((op == SendOpcode.CLOSE_RANGE_ATTACK.getValue() || op == SendOpcode.RANGED_ATTACK.getValue() || op == SendOpcode.MAGIC_ATTACK.getValue()) && i32(p, 2) == b.getId()) {
                        used.merge((p[8] & 0xFF) > 0 ? i32(p, 9) : 0, 1, Integer::sum);
                    }
                }
            }
            return used.values().stream().mapToInt(Integer::intValue).sum() >= 8;
        });
        return used;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lines")
    void aNewBotWalksItsLineToTheFinalJob(Line l) throws Exception {
        long w0 = System.nanoTime();
        BotData.CACHE.put(ID, new String[]{"plan: " + String.join(" ", java.util.Arrays.stream(l.plan()).mapToObj(String::valueOf).toList()) + "\n", null});
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.BEGINNER, 1)) {
            Character b = s.bot;
            b.setJob(Job.getById(l.beginner())); // what the creator's recipe makes: level 1 in the class's beginner job
            for (int x = 300; x <= 600; x += 50) {
                s.mob(PIG, x, 215);
            }
            Map<Integer, Integer> stock = stock();
            List<String> log = new ArrayList<>();
            List<String> problems = new ArrayList<>();
            List<int[]> evanSp = l.beginner() == 2001 ? evanSpQuests() : List.of();
            Map<Integer, Integer> aranSkillAt = new TreeMap<>();
            int sumAp = b.getStr() + b.getDex() + b.getInt() + b.getLuk();
            int expectedAp = sumAp;
            int jobIndex = -1; // plan jobs taken so far
            while (b.getLevel() < l.to()) {
                int level = b.getLevel();
                int oldJob = b.getJob().getId();
                int[] before = new int[10];
                for (int k = 0; k < 10; k++) {
                    before[k] = earned(b, k);
                }
                b.gainExp(ExpTable.getExpNeededForLevel(level), false, false);
                if (b.getLevel() != level + 1) {
                    problems.add("gainExp from " + level + " reached level " + b.getLevel());
                    break;
                }
                BotClock.advance(11_000);
                s.self.solo.job(b, BotClock.now());
                level = b.getLevel();

                int want = l.beginner();
                int taken = 0;
                for (int i = 0; i < l.plan().length; i++) {
                    if (level >= l.at()[i]) {
                        want = l.plan()[i];
                        taken = i + 1;
                    }
                }
                if (b.getJob().getId() != want) {
                    problems.add("level " + level + ": job " + b.getJob() + " (" + b.getJob().getId() + "), plan says " + want);
                }
                if (taken > jobIndex + 1) {
                    jobIndex = taken - 1;
                    Map<Integer, Integer> used = fight(s, l, stock);
                    Set<Integer> skills = new TreeSet<>(used.keySet());
                    log.add("level " + level + " job " + b.getJob() + ": attacks " + used);
                    if (used.isEmpty()) {
                        problems.add("level " + level + ": " + b.getJob() + " never attacked; mode " + s.self.mode() + " at " + b.getPosition() + " map " + b.getMapId() + " hp " + b.getHp() + "/" + b.getCurrentMaxHp() + " alive " + b.isAlive()
                                + " mobs " + s.map.getAllMonsters().size() + " | " + new BotProbe(s).decisions());
                    }
                }
                if (b.getRemainingAp() != 0) {
                    problems.add("level " + level + ": " + b.getRemainingAp() + " AP unspent");
                }
                int[] delta = new int[10];
                for (int k = 0; k < 10; k++) {
                    delta[k] = earned(b, k) - before[k];
                }
                if (l.beginner() == 2001) {
                    int[] quest = new int[10];
                    int previous = level - 1;
                    for (int[] r : evanSp) {
                        if (r[1] > previous && r[1] <= level || previous == 0) {
                            quest[r[2]] += r[3];
                        }
                    }
                    int from = GameConstants.getSkillBook(oldJob), to = GameConstants.getSkillBook(b.getJob().getId());
                    for (int k = 0; k < 10; k++) {
                        int extra = delta[k] - quest[k]; // what is not a quest: the level's 3 SP and an advance's
                        boolean mine = k == from || k == to;
                        if (extra < 0 || !mine && extra != 0 || extra > 3 + 3) {
                            problems.add("level " + level + ": book " + k + " earned " + delta[k] + " SP, its quests pay " + quest[k] + " (job " + oldJob + " -> " + b.getJob().getId() + ")");
                        }
                    }
                }
                if (l.beginner() == 2000) {
                    for (int[] q : ARAN_QUEST_SKILLS) {
                        boolean has = b.getMasterLevel(SkillFactory.getSkill(q[1])) > 0;
                        if (has) {
                            aranSkillAt.putIfAbsent(q[1], level);
                        }
                        boolean due = level >= lvmin(q[0]) && b.getJob().getId() >= minJob(q[0]);
                        if (has != due) {
                            problems.add("level " + level + " job " + b.getJob().getId() + ": skill " + q[1] + " of quest " + q[0] + " (lvmin " + lvmin(q[0]) + ", job " + minJob(q[0]) + ") is " + (has ? "there early" : "missing"));
                        }
                    }
                }
            }
            StringBuilder out = new StringBuilder("\n===== PROGRESS " + l + " 1->" + b.getLevel() + " job " + b.getJob() + " (" + (System.nanoTime() - w0) / 1_000_000_000 + "s) =====\n");
            log.forEach(e -> out.append("  ").append(e).append('\n'));
            out.append("stats str ").append(b.getStr()).append(" dex ").append(b.getDex()).append(" int ").append(b.getInt()).append(" luk ").append(b.getLuk()).append(" ap left ").append(b.getRemainingAp())
                    .append(", sp left ").append(java.util.Arrays.toString(b.getRemainingSps())).append('\n');
            out.append("skills: ");
            for (Map.Entry<Skill, Character.SkillEntry> e : b.getSkills().entrySet()) {
                if (e.getValue().skillevel > 0 || e.getValue().masterlevel > 0) {
                    out.append(e.getKey().getId()).append('/').append(e.getValue().skillevel).append(e.getValue().masterlevel > 0 ? "m" + e.getValue().masterlevel : "").append(' ');
                }
            }
            out.append("\nleft SP, by book:");
            for (int k = 0; k < 10; k++) {
                if (b.getRemainingSps()[k] > 0) {
                    out.append(" book ").append(k).append(" has ").append(b.getRemainingSps()[k]).append(" with");
                    for (Map.Entry<Skill, Character.SkillEntry> e : b.getSkills().entrySet()) {
                        int id = e.getKey().getId();
                        if (!beginnerSkill(id) && GameConstants.getSkillBook(id / 10000) == k) {
                            out.append(' ').append(id).append('=').append(e.getValue().skillevel).append("/max").append(e.getKey().getMaxLevel()).append("/master").append(e.getValue().masterlevel);
                        }
                    }
                    out.append(';');
                    for (Map.Entry<Skill, Character.SkillEntry> e : b.getSkills().entrySet()) { // SP may stay only where every skill of the book waits for its mastery book
                        int id = e.getKey().getId();
                        int cap = e.getValue().masterlevel > 0 ? e.getValue().masterlevel : e.getKey().getMaxLevel();
                        if (!beginnerSkill(id) && GameConstants.getSkillBook(id / 10000) == k && e.getValue().skillevel < cap) {
                            problems.add("book " + k + " keeps " + b.getRemainingSps()[k] + " SP but " + id + " is at " + e.getValue().skillevel + " of " + cap);
                        }
                    }
                }
            }
            out.append("\naran quest skills at levels ").append(aranSkillAt).append('\n');
            problems.forEach(p -> out.append("  PROBLEM ").append(p).append('\n'));
            out.append("tick errors ").append(s.tickErrors.size()).append('\n');
            System.out.println(out);
            assertTrue(problems.isEmpty(), problems.toString());
            assertTrue(s.tickErrors.isEmpty(), "tick errors: " + s.tickErrors.stream().limit(3).map(BotProbe::where).toList());
            assertEquals(l.plan()[l.plan().length - 1], b.getJob().getId());
        }
    }
}
