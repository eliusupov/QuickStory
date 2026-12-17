package server.bot.life;

import client.Character;
import client.Job;
import client.JobAdvance;

/** A new Evan bot skips the farm and the dragon tutorial like Maple Island (owner): level 10, his first job through JobAdvance, then Henesys. */
final class BotEvan {
    static final int EVAN = 2001;
    static final int HENESYS = BotZones.HENESYS;
    private static final int FIRST_JOB_LEVEL = 10; // Quest.wz Check.img lvmin of quest 22100

    private BotEvan() {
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

    /** The Evan start maps (900010000, the farm 100030xxx), where @goto does not work and nothing is to hunt. */
    static boolean tutorial(int mapId) {
        return mapId / 10000 == constants.id.MapId.EVAN_TUTORIAL_START / 10000 || mapId / 1000 == 100030;
    }
}
