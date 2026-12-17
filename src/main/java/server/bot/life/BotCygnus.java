package server.bot.life;

import client.Character;
import client.Job;
import client.JobAdvance;

/** A new Cygnus bot skips the Ereve tutorial like Maple Island (owner): level 10, his first job through JobAdvance, then Ereve. */
final class BotCygnus {
    static final int NOBLESSE = 1000;
    static final int EREVE = BotZones.EREVE;
    private static final int FIRST_JOB_LEVEL = 10; // Quest.wz Check.img lvmin of quests 20101-20104

    private BotCygnus() {
    }

    /** Null when he took the job, else why not. */
    static String start(Character chr, int firstJob) {
        while (chr.getLevel() < FIRST_JOB_LEVEL) {
            chr.levelUp(false);
        }
        Job job = Job.getById(firstJob);
        return JobAdvance.options(chr).contains(job) ? JobAdvance.advance(chr, job) : "JobAdvance offers no " + job;
    }

    /** The Noblesse start maps (130030000 ...). */
    static boolean tutorial(int mapId) {
        return mapId / 10000 == 13003;
    }
}
