package server.bot.party;

import client.Job;

import java.util.List;
import java.util.stream.Stream;

/** Kerning PQ stage 1 over parties of Cygnus, Aran and Evan bots beside Explorers: each asks Cloto, hunts its coupons and brings its pass to the leader. */
class BotKpqStage1NewClassesSimTest extends BotKpqStage1SimBase {
    private static final Job[][] PARTIES = {
            {Job.THUNDERBREAKER1, Job.NIGHTWALKER1, Job.WARRIOR}, {Job.ARAN1, Job.BLAZEWIZARD1, Job.BOWMAN}, {Job.EVAN2, Job.WINDARCHER1, Job.THIEF},
            {Job.DAWNWARRIOR1, Job.EVAN2, Job.MAGICIAN, Job.ARAN1}};

    int slice() {
        return 99;
    }

    @Override
    Stream<Scenario> mine() {
        int[] answers = BotKpq.script().answers();
        int[] pool = {1, 3, 7};
        java.util.Random draw = new java.util.Random(9);
        java.util.ArrayList<Scenario> out = new java.util.ArrayList<>();
        for (int i = 0; i < PARTIES.length; i++) {
            Job[] jobs = PARTIES[i];
            int[] qs;
            do {
                qs = java.util.stream.IntStream.range(0, jobs.length).map(k -> pool[draw.nextInt(pool.length)]).toArray();
            } while (Math.abs(java.util.stream.IntStream.of(qs).map(q -> answers[q - 1]).sum() - 13 * jobs.length) > 2);
            out.add(new Scenario(100 + i, 300 + i, List.of(jobs), qs, 23 + i, 5_100, 0));
        }
        return out.stream();
    }
}
