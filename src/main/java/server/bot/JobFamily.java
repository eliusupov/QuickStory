package server.bot;

import client.Job;
import constants.game.GameConstants;

import java.util.Map;

/** Which class family a job id belongs to and the job arithmetic that is the same for all of them; every Explorer-only `job / 100` in server/bot goes through here. */
public final class JobFamily {
    public enum Family {
        EXPLORER, CYGNUS, ARAN, EVAN
    }

    private static final Map<Integer, String> NAMES = Map.of(11, "Dawn Warrior", 12, "Blaze Wizard", 13, "Wind Archer", 14, "Night Walker", 15, "Thunder Breaker", 21, "Aran", 22, "Evan");

    private JobFamily() {
    }

    public static Family of(int job) {
        return GameConstants.isCygnus(job) ? Family.CYGNUS : GameConstants.isEvan(job) ? Family.EVAN : GameConstants.isAran(job) ? Family.ARAN : Family.EXPLORER;
    }

    /** Noblesse, Legend, Evan's first stage and the Explorer Beginner. */
    public static boolean beginner(int job) {
        return job == 0 || job == 1000 || job == 2000 || job == 2001;
    }

    /** Unique key per line: 1-5 Explorer, 11-15 Cygnus, 21 Aran, 22 Evan; 0 for a beginner stage. */
    public static int line(int job) {
        return beginner(job) ? 0 : job / 100;
    }

    /** The Explorer branch of the job: 1 warrior, 2 magician, 3 bowman, 4 thief, 5 pirate (0 for a beginner stage). Aran is a warrior, Evan a magician. */
    public static int branch(int job) {
        return job % 1000 / 100;
    }

    /** Character.wz `info/reqJob` bit of the job's branch, 0 for a beginner stage. */
    public static int reqBit(int job) {
        int b = branch(job);
        return b > 0 ? 1 << (b - 1) : 0;
    }

    /** The Explorer job whose PQ lobby spelling stands for this one: an Explorer is himself, any other class his branch's first job. */
    public static int asExplorer(int job) {
        return of(job) == Family.EXPLORER ? job : branch(job) * 100;
    }

    /** Chat spelling of the job: the enum name for an Explorer or a beginner stage, the class name for the others. */
    public static String display(Job job) {
        return NAMES.getOrDefault(line(job.getId()), job.name());
    }
}
