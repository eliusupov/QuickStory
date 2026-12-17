package client;

import constants.game.GameConstants;
import scripting.AbstractPlayerInteraction;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Explorer job advancement without the NPC tests. Levels and rewards come from the advancement NPC
 * scripts: 1022000/1012100/1032001/1052001/1090000 (1st and 2nd job), 2020008-2020013 (3rd),
 * 2081100-2081500 (4th). Cygnus, Aran and Evan take the same step the advance quest scripts take
 * (scripts/quest 20101-20105, 20201-20205, 20311-20315, 20408, 21101, 21201, 21302, 21401, 22100-22109)
 * without the quest, and then claim their quest rewards (QuestGrants).
 */
public final class JobAdvance {
    private static final int SKILL_BOOK_ITEM = 2280003;
    private static final int SECOND_JOB_LETTER = 4031012;
    private static final int THIRD_JOB_NECKLACE = 4031058;
    private static final int RED_JADE = 4032312;
    private static final int EXAM_ITEM = 4032096; // Knighthood exam proof of the 1100 line; 1200..1500 follow
    private static final int EXAM_ITEM_COUNT = 30;
    private static final int FIRST_KNIGHT_MEDAL = 1142066; // 2nd 1142067, 3rd 1142068, chief 1142069
    private static final int FIRST_ARAN_MEDAL = 1142129; // 2nd..4th 1142130-1142132
    private static final int[] EVAN_LEVELS = {10, 20, 30, 40, 50, 60, 80, 100, 120, 160}; // Check.img lvmin of 22100-22109

    private static final Map<Integer, int[][]> KNIGHT_FIRST_JOB_ITEMS = Map.of(
            1100, new int[][]{{1302077, 1}},
            1200, new int[][]{{1372043, 1}},
            1300, new int[][]{{1452051, 1}, {2060000, 2000}},
            1400, new int[][]{{1472061, 1}, {2070000, 800}},
            1500, new int[][]{{1482014, 1}});

    private static final Map<Integer, int[][]> FIRST_JOB_ITEMS = Map.of(
            100, new int[][]{{1302077, 1}},
            200, new int[][]{{1372043, 1}},
            300, new int[][]{{1452051, 1}, {2060000, 1000}},
            400, new int[][]{{2070015, 500}, {1472061, 1}, {1332063, 1}},
            500, new int[][]{{1492000, 1}, {1482000, 1}, {2330000, 1000}});

    // Both 4th-job NPC visits: the advancement grant, then the "teach me the skills of my class" grant.
    private static final Map<Integer, int[]> FOURTH_JOB_SKILLS = Map.ofEntries(
            Map.entry(112, new int[]{1121001, 1120004, 1121008, 1121010, 1120005, 1121002}),
            Map.entry(122, new int[]{1221001, 1220005, 1221009, 1221002, 1221003, 1221004}),
            Map.entry(132, new int[]{1321001, 1320005, 1321007, 1321002, 1320008, 1320009}),
            Map.entry(212, new int[]{2121001, 2121002, 2121006, 2121007, 2121005}),
            Map.entry(222, new int[]{2221001, 2221002, 2221006, 2221007, 2221005, 2221003}),
            Map.entry(232, new int[]{2321001, 2321002, 2321005, 2321008, 2321006}),
            Map.entry(312, new int[]{3121002, 3120005, 3121007, 3121008, 3121006, 3121004}),
            Map.entry(322, new int[]{3221002, 3220004, 3221006, 3221007, 3221005, 3221001}),
            Map.entry(412, new int[]{4120002, 4120005, 4121006, 4121008, 4121004}),
            Map.entry(422, new int[]{4220002, 4220005, 4221007, 4221004, 4221001}),
            Map.entry(512, new int[]{5121001, 5121002, 5121007, 5121009, 5121003, 5121004, 5121005, 5121010}),
            Map.entry(522, new int[]{5220001, 5220002, 5221004, 5220011, 5221006, 5221007, 5221008, 5221009, 5221003}));

    private JobAdvance() {
    }

    private static boolean beginner(int id) {
        return id == 0 || id == 1000 || id == 2000 || id == 2001;
    }

    private static boolean knight(int id) {
        return id >= 1000 && id < 1600;
    }

    private static boolean evan(int id) {
        return id == 2001 || id >= 2200 && id <= 2218;
    }

    private static boolean advancing(int id) {
        return id < 600 || knight(id) || evan(id) || id == 2000 || id >= 2100 && id <= 2112;
    }

    private static int[] next(int id) {
        if (id == 1000) {
            return new int[]{1100, 1200, 1300, 1400, 1500};
        }
        if (id == 2000 || id == 2001) {
            return new int[]{id == 2000 ? 2100 : 2200};
        }
        if (evan(id)) {
            return id == 2200 ? new int[]{2210} : id == 2218 ? new int[0] : new int[]{id + 1};
        }
        if (id >= 600) {
            return !advancing(id) || id % 10 == 2 && id % 100 != 0 ? new int[0] : new int[]{id % 100 == 0 ? id + 10 : id + 1};
        }
        if (id == 0) {
            return new int[]{100, 200, 300, 400, 500};
        }
        if (id % 100 == 0) {
            return switch (id) {
                case 100 -> new int[]{110, 120, 130};
                case 200 -> new int[]{210, 220, 230};
                case 300 -> new int[]{310, 320};
                case 400 -> new int[]{410, 420};
                default -> new int[]{510, 520};
            };
        }
        return id % 10 < 2 ? new int[]{id + 1} : new int[0];
    }

    public static int levelNeeded(int from, int to) {
        if (evan(from)) {
            return EVAN_LEVELS[to == 2200 ? 0 : to - 2209];
        }
        if (from >= 1000) {
            return from % 1000 == 0 ? 10 : from % 100 == 0 ? 30 : from % 10 == 0 ? 70 : 120;
        }
        if (from == 0) {
            return to == 200 ? 8 : 10;
        }
        return from % 100 == 0 ? 30 : from % 10 == 0 ? 70 : 120;
    }

    public static List<Job> options(int jobId, int level) {
        List<Job> out = new ArrayList<>();
        if (jobId < 0 || !advancing(jobId)) {
            return out;
        }
        for (int to : next(jobId)) {
            if (level >= levelNeeded(jobId, to)) {
                out.add(Job.getById(to));
            }
        }
        return out;
    }

    public static List<Job> options(Character chr) {
        return options(chr.getJob().getId(), chr.getLevel());
    }

    public static String blocker(int jobId) {
        if (!advancing(jobId)) {
            return "Job advancement is not available for your job.";
        }
        int[] next = next(jobId);
        if (next.length == 0) {
            return "You are already at your final job.";
        }
        if (jobId == 0) {
            return "Level 10 needed for your first job (Magician: level 8).";
        }
        return "Level " + levelNeeded(jobId, next[0]) + " needed for your next job advancement.";
    }

    public static String name(Job job) {
        return switch (job) {
            case FP_WIZARD -> "Wizard (Fire/Poison)";
            case IL_WIZARD -> "Wizard (Ice/Lightning)";
            default -> GameConstants.getJobName(job.getId());
        };
    }

    /** The single option whose name starts with the text, else null. */
    public static Job match(List<Job> options, String text) {
        String key = text.toLowerCase().replaceAll("[^a-z]", "");
        Job found = null;
        for (Job job : options) {
            if (!key.isEmpty() && job.name().toLowerCase().replace("_", "").startsWith(key)) {
                if (found != null) {
                    return null;
                }
                found = job;
            }
        }
        return found;
    }

    /** Returns null when advanced, else the reason it was refused. */
    public static String advance(Character chr, Job target) {
        return advance(chr, target, new QuestGrants.Granted());
    }

    /** As above; whatever the quest rewards claimed after the advance paid is added to granted. */
    public static String advance(Character chr, Job target, QuestGrants.Granted granted) {
        int from = chr.getJob().getId();
        List<Job> options = options(chr);
        if (!options.contains(target)) {
            return options.isEmpty() ? blocker(from) : "You can't advance to " + name(target) + " now.";
        }

        int to = target.getId();
        boolean explorer = to < 600;
        AbstractPlayerInteraction pi = chr.getClient().getAbstractPlayerInteraction();
        if ((from == 0 || from == 1000) && !pi.canGetFirstJob(to / 100 % 10)) {
            return "You need " + pi.getFirstJobStatRequirement(to / 100 % 10) + " for that job.";
        }
        if (knight(from) && from % 1000 != 0 && from % 10 != 1 && chr.getRemainingSp() > (chr.getLevel() - levelNeeded(from, to)) * 3) {
            return "You have too much SP. Spend some on your current skills first.";
        }

        int[][] items = items(from, to);
        List<Object> ids = new ArrayList<>();
        List<Object> quantities = new ArrayList<>();
        for (int[] item : items) {
            ids.add(item[0]);
            quantities.add(item[1]);
        }
        if (!itemsFit(pi, ids, quantities)) {
            return "Make some room in your inventory first.";
        }

        if (explorer) {
            if (to % 100 != 0 && to % 10 == 0 && pi.haveItem(SECOND_JOB_LETTER)) {
                pi.gainItem(SECOND_JOB_LETTER, (short) -1);
            } else if (to % 10 == 1) {
                if (pi.haveItem(THIRD_JOB_NECKLACE)) {
                    pi.gainItem(THIRD_JOB_NECKLACE, (short) -1);
                }
                chr.removePartyQuestItem("JBQ");
            }
        } else if (knight(to) && to % 100 != 0 && to % 10 == 0 && pi.haveItem(examItem(to), EXAM_ITEM_COUNT)) {
            pi.gainItem(examItem(to), (short) -EXAM_ITEM_COUNT);
        } else if (to == 2111 && pi.haveItem(RED_JADE)) {
            pi.gainItem(RED_JADE, (short) -1);
        }

        chr.changeJob(target);

        for (int[] item : items) {
            pi.gainItem(item[0], (short) item[1]);
        }
        if (beginner(from)) {
            if (chr.getLevel() > 10) { // a beginner earns no SP past 10: the late first job gets the 3 a level he would have had (owner)
                chr.gainSp(3 * (chr.getLevel() - 10), GameConstants.getSkillBook(to), true);
            }
            chr.resetStats();
        }
        for (int skill : FOURTH_JOB_SKILLS.getOrDefault(to, new int[0])) {
            pi.teachSkill(skill, (byte) 0, (byte) 10, -1);
        }
        if (!explorer) {
            int quest = questId(to);
            pi.forceStartQuest(quest);
            pi.forceCompleteQuest(quest);
            QuestGrants.claim(chr, granted);
        }
        return null;
    }

    private static int examItem(int to) {
        return EXAM_ITEM + to / 100 - 11;
    }

    private static int[][] items(int from, int to) {
        if (to < 600) {
            return from == 0 ? FIRST_JOB_ITEMS.get(to) : to % 10 == 2 ? new int[][]{{SKILL_BOOK_ITEM, 1}} : new int[0][];
        }
        if (knight(to)) {
            int medal = FIRST_KNIGHT_MEDAL + (to % 100 == 0 ? 0 : to % 10 + 1);
            int[][] first = to % 100 == 0 ? KNIGHT_FIRST_JOB_ITEMS.get(to) : new int[0][];
            int[][] all = java.util.Arrays.copyOf(first, first.length + 1);
            all[first.length] = new int[]{medal, 1};
            return all;
        }
        if (to >= 2100 && to <= 2112) {
            int medal = FIRST_ARAN_MEDAL + (to % 100 == 0 ? 0 : to % 10 + 1);
            return to == 2112 ? new int[][]{{medal, 1}, {SKILL_BOOK_ITEM, 1}} : new int[][]{{medal, 1}};
        }
        return new int[0][];
    }

    private static int questId(int to) {
        if (knight(to)) {
            int line = to / 100 % 10;
            return to % 100 == 0 ? 20100 + line : to % 10 == 0 ? 20200 + line : to % 10 == 1 ? 20310 + line : 20408;
        }
        if (to >= 2100 && to <= 2112) {
            return to == 2100 ? 21101 : to == 2110 ? 21201 : to == 2111 ? 21302 : 21401;
        }
        return to == 2200 ? 22100 : 22101 + to - 2210;
    }

    private static boolean itemsFit(AbstractPlayerInteraction pi, List<Object> ids, List<Object> quantities) {
        return ids.isEmpty() || pi.canHoldAll(ids, quantities);
    }
}
