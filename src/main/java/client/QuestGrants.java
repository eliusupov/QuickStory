package client;

import constants.game.GameConstants;
import scripting.AbstractPlayerInteraction;

/**
 * Aran, Evan and Cygnus 3rd-job quest rewards without the quests (owner): every skill and SP reward whose level and
 * job a character meets is granted once, and the quest is started and completed so it is never paid
 * twice and its NPC stops offering it. Rows are the skill / SP rewards of the quests; levels and
 * jobs are Quest.wz Check.img lvmin and job, skills and SP are Act.img (Evan 225xx, 22300) and the
 * quest scripts (Aran 21703, 21720, 21733, 21734, 21740, 21748; 21758, 21500 and Cygnus 20601-20615 are in Act.img).
 * Mount, medal, dragon-equip, potion and tutorial rewards are left out.
 */
public final class QuestGrants {
    private record Row(int quest, int level, int minJob, int maxJob, int skill, int skillLevel, int master, int spJob, int sp) {
    }

    /** What one claim paid. */
    public static final class Granted {
        public int skills;
        public int sp;

        public boolean isEmpty() {
            return skills == 0 && sp == 0;
        }

        @Override
        public String toString() {
            return (skills > 0 ? skills + (skills == 1 ? " skill" : " skills") : "") + (skills > 0 && sp > 0 ? ", " : "") + (sp > 0 ? sp + " SP" : "");
        }
    }

    private static Row skill(int quest, int level, int minJob, int maxJob, int skill, int skillLevel, int master) {
        return new Row(quest, level, minJob, maxJob, skill, skillLevel, master, 0, 0);
    }

    private static Row sp(int quest, int level, int spJob, int sp) {
        return new Row(quest, level, 2200, 2218, 0, 0, 0, spJob, sp);
    }

    private static final Row[] ROWS = {
            skill(21703, 10, 2100, 2112, 21000000, 0, 10),
            skill(21720, 22, 2100, 2112, 21001003, 0, 20),
            skill(21733, 31, 2110, 2112, 21100000, 0, 20),
            skill(21734, 37, 2110, 2112, 21100005, 0, 20),
            skill(21740, 45, 2110, 2112, 21100004, 0, 20),
            skill(21748, 54, 2110, 2112, 21100002, 0, 30),
            skill(21758, 70, 2111, 2112, 21110002, 0, 20),
            skill(21500, 200, 2112, 2112, 20001005, 1, 1),
            skill(20601, 100, 1111, 1112, 11111004, 0, 20), skill(20602, 100, 1211, 1212, 12111004, 0, 20),
            skill(20603, 100, 1311, 1312, 13111002, 0, 20), skill(20604, 100, 1411, 1412, 14111005, 0, 20),
            skill(20605, 100, 1511, 1512, 15111004, 0, 20),
            skill(20611, 110, 1111, 1112, 11110005, 0, 10), skill(20612, 110, 1211, 1212, 12111003, 0, 20),
            skill(20613, 110, 1311, 1312, 13110003, 0, 20), skill(20614, 110, 1411, 1412, 14110004, 0, 20),
            skill(20615, 110, 1511, 1512, 15111005, 0, 20),
            skill(22300, 200, 2218, 2218, 20011005, 1, 1),
            sp(22500, 10, 2200, 1), sp(22506, 12, 2200, 1), sp(22509, 13, 2200, 1), sp(22510, 13, 2200, 1),
            sp(22511, 14, 2200, 1), sp(22518, 16, 2200, 1), sp(22521, 18, 2200, 1),
            sp(22524, 20, 2210, 1), sp(22527, 21, 2210, 1), sp(22528, 22, 2210, 1), sp(22530, 23, 2210, 1),
            sp(22531, 25, 2210, 1), sp(22532, 26, 2210, 1), sp(22533, 28, 2210, 1),
            sp(22539, 30, 2211, 1), sp(22547, 30, 2211, 1), sp(22552, 32, 2211, 1), sp(22553, 33, 2211, 1),
            sp(22557, 35, 2211, 1), sp(22559, 35, 2211, 1), sp(22561, 36, 2211, 1),
            sp(22562, 41, 2212, 1), sp(22566, 46, 2212, 1),
            sp(22569, 51, 2213, 1), sp(22574, 51, 2213, 2), sp(22575, 57, 2213, 1), sp(22576, 57, 2213, 1),
            sp(22580, 62, 2214, 1),
    };

    private QuestGrants() {
    }

    public static Granted claim(Character chr) {
        Granted out = new Granted();
        claim(chr, out);
        return out;
    }

    public static void claim(Character chr, Granted out) {
        int job = chr.getJob().getId();
        if (job < 1111 || job > 2218) {
            return;
        }
        int level = chr.getLevel();
        AbstractPlayerInteraction pi = chr.getClient().getAbstractPlayerInteraction();
        for (Row r : ROWS) {
            if (level < r.level || job < r.minJob || job > r.maxJob || pi.isQuestCompleted(r.quest)) {
                continue;
            }
            pi.forceStartQuest(r.quest);
            pi.forceCompleteQuest(r.quest);
            if (r.skill != 0) {
                pi.teachSkill(r.skill, (byte) r.skillLevel, (byte) r.master, -1);
                out.skills++;
            } else {
                chr.gainSp(r.sp, GameConstants.getSkillBook(r.spJob), false);
                out.sp += r.sp;
            }
        }
    }
}
