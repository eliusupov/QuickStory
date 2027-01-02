package server.bot.party;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Orbis PQ's guessing rooms: the answer is one of a few combinations, and each wrong try tells whether one place of it was right (Eak's words,
 * 2013001.js). What the party tries next is the first combination every answer so far still allows.
 */
final class BotOpqGuess {
    /** How many places of a try Eak counts as right. */
    interface Hits {
        int of(int[] answer, int[] tried);
    }

    private record Told(int[] tried, boolean one) {
    }

    private final List<int[]> combos;
    private final Hits hits;
    private final List<Told> told = new ArrayList<>();
    private int[] current;

    BotOpqGuess(List<int[]> combos, Hits hits) {
        this.combos = combos;
        this.hits = hits;
    }

    /** The sealed room: three players spread over three platforms; a platform is right with the answer's number on it. */
    static BotOpqGuess sealed() {
        List<int[]> out = new ArrayList<>();
        for (int a = 0; a <= 3; a++) {
            for (int b = 0; a + b <= 3; b++) {
                out.add(new int[]{a, b, 3 - a - b});
            }
        }
        out.sort(java.util.Comparator.comparingInt(c -> Math.abs(c[0] - 1) + Math.abs(c[1] - 1) + Math.abs(c[2] - 1))); // one on each first, as players do
        return new BotOpqGuess(out, (x, y) -> (x[0] == y[0] ? 1 : 0) + (x[1] == y[1] ? 1 : 0) + (x[2] == y[2] ? 1 : 0));
    }

    /** On the way up: two levers of five pushed; only a pushed lever that is the answer's counts. */
    static BotOpqGuess levers() {
        List<int[]> out = new ArrayList<>();
        for (int a = 0; a < 5; a++) {
            for (int b = a + 1; b < 5; b++) {
                int[] c = new int[5];
                c[a] = c[b] = 1;
                out.add(c);
            }
        }
        return new BotOpqGuess(out, (x, y) -> {
            int n = 0;
            for (int i = 0; i < 5; i++) {
                n += x[i] & y[i];
            }
            return n;
        });
    }

    /** A wrong try and what Eak said of it: one place right, or none. */
    synchronized void wrong(int[] tried, boolean one) {
        told.add(new Told(tried.clone(), one));
        current = null;
    }

    synchronized boolean fits(int[] c) {
        for (Told t : told) {
            if (Arrays.equals(c, t.tried()) || hits.of(c, t.tried()) > 0 != t.one()) {
                return false;
            }
        }
        return true;
    }

    /** What the party tries now: one that holds at least `fixed` in each place (players standing there already); the last one as long as it does. */
    synchronized int[] next(int[] fixed) {
        if (current != null && holds(current, fixed)) {
            return current;
        }
        for (int round = 0; round < 2; round++) {
            for (int[] c : combos) {
                if (holds(c, fixed) && fits(c)) {
                    return current = c;
                }
            }
            boolean any = combos.stream().anyMatch(this::fits);
            if (any) { // the players stand where no answer is left: they are in the way until they move
                return null;
            }
            told.clear(); // every one told wrong: someone moved between the try and the answer
        }
        return null;
    }

    private static boolean holds(int[] c, int[] fixed) {
        for (int i = 0; i < fixed.length; i++) {
            if (fixed[i] > c[i]) {
                return false;
            }
        }
        return true;
    }
}
