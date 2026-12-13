package server.bot.life;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Omok move choice on the server's 15x15 board: take a five, block a five, else the best-scoring cell; `width` > 1 lets a casual player pick among near-best cells; `missPct` of his moves he does not look at the other side's threats. */
final class BotOmokAi {
    static final int N = 15;
    private static final int[][] DIRS = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
    private static final int[] WINDOW = {0, 1, 8, 64, 512}; // score of a five-cell window holding 0..4 of one colour and none of the other

    private BotOmokAi() {
    }

    /** board[y][x]: 0 empty, else the piece type. Returns {x, y}, or null when the board is full. */
    static int[] choose(int[][] b, int me, Random r, int width, int missPct) {
        int opp = 3 - me;
        List<int[]> empty = new ArrayList<>();
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                if (b[y][x] == 0) {
                    empty.add(new int[]{x, y});
                }
            }
        }
        if (empty.isEmpty()) {
            return null;
        }
        if (empty.size() == N * N) {
            return new int[]{N / 2, N / 2};
        }
        boolean blind = r.nextInt(100) < missPct;
        for (int who : blind ? new int[]{me} : new int[]{me, opp}) {
            for (int[] c : empty) {
                if (makesFive(b, c[0], c[1], who)) {
                    return c;
                }
            }
        }
        List<int[]> ranked = new ArrayList<>(empty);
        int[] score = new int[N * N];
        for (int[] c : empty) {
            score[c[1] * N + c[0]] = rate(b, c[0], c[1], me) + (blind ? 0 : rate(b, c[0], c[1], opp) * 9 / 10);
        }
        ranked.sort((p, q) -> score[q[1] * N + q[0]] - score[p[1] * N + p[0]]);
        int best = score[ranked.get(0)[1] * N + ranked.get(0)[0]];
        int pool = 1;
        while (pool < Math.min(width, ranked.size()) && score[ranked.get(pool)[1] * N + ranked.get(pool)[0]] * 2 >= best) {
            pool++;
        }
        return ranked.get(r.nextInt(pool));
    }

    /** The server counts any run of five or more. */
    static boolean makesFive(int[][] b, int x, int y, int who) {
        if (b[y][x] != 0) {
            return false;
        }
        for (int[] d : DIRS) {
            if (1 + run(b, x, y, d[0], d[1], who) + run(b, x, y, -d[0], -d[1], who) >= 5) {
                return true;
            }
        }
        return false;
    }

    private static int run(int[][] b, int x, int y, int dx, int dy, int who) {
        int n = 0;
        for (int cx = x + dx, cy = y + dy; cx >= 0 && cx < N && cy >= 0 && cy < N && b[cy][cx] == who; cx += dx, cy += dy) {
            n++;
        }
        return n;
    }

    /** What `who` would gain by a piece at (x, y): the five-cell windows through it that the other colour has not touched. */
    private static int rate(int[][] b, int x, int y, int who) {
        int total = 0;
        for (int[] d : DIRS) {
            for (int start = -4; start <= 0; start++) {
                int mine = 0;
                boolean clean = true;
                for (int k = 0; k < 5 && clean; k++) {
                    int cx = x + (start + k) * d[0], cy = y + (start + k) * d[1];
                    if (cx < 0 || cx >= N || cy < 0 || cy >= N) {
                        clean = false;
                    } else if (b[cy][cx] == who) {
                        mine++;
                    } else if (b[cy][cx] != 0 && !(cx == x && cy == y)) {
                        clean = false;
                    }
                }
                if (clean) {
                    total += WINDOW[Math.min(4, mine)];
                }
            }
        }
        return total;
    }

    /** The other side wins at two or more cells and `me` at none: nothing can stop it (an open four, or two fours). */
    static boolean lost(int[][] b, int me) {
        int opp = 3 - me;
        int theirs = 0;
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                if (makesFive(b, x, y, me)) {
                    return false;
                }
                theirs += makesFive(b, x, y, opp) ? 1 : 0;
            }
        }
        return theirs >= 2;
    }
}
