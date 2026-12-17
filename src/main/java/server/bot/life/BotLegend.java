package server.bot.life;

import client.Character;
import client.Job;
import client.JobAdvance;
import constants.id.MapId;

/** A new Aran bot skips the Rien tutorial like Maple Island (owner): level 10, his first job through JobAdvance, then Rien. */
final class BotLegend {
    static final int LEGEND = 2000;
    static final int RIEN = BotZones.RIEN;
    private static final int FIRST_JOB_LEVEL = 10; // Quest.wz Check.img lvmin of quests 21100/21101

    private BotLegend() {
    }

    /** Null when he took the job, else why not. */
    static String start(Character chr, int firstJob) {
        while (chr.getLevel() < FIRST_JOB_LEVEL) {
            chr.levelUp(false);
        }
        Job job = Job.getById(firstJob);
        String no = JobAdvance.options(chr).contains(job) ? JobAdvance.advance(chr, job) : "JobAdvance offers no " + job;
        if (no == null) {
            BotBuild.spend(chr);
        }
        return no;
    }

    /** The Aran start maps (914000000 and the cutscene maps 9140xxxxx), where @goto does not work and nothing is to hunt. */
    static boolean tutorial(int mapId) {
        return mapId / 100000 == MapId.ARAN_TUTORIAL_START / 100000;
    }
}
