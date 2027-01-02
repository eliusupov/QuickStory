package server.bot.physics;

import java.util.ArrayList;
import java.util.List;

/** v84 CMovePath: one 30 ms step at a time, equal steps merge (Add 0x6a1859), a packet once 500 ms are queued (NeedsFlush 0x6a1502). Fragments are {type, x, y, vx, vy, fh, stance, ms}. */
public final class MovePath {
    public static final int STEP_MS = 30, SEND_MS = 17 * STEP_MS; // the first step count that reaches 500 ms

    private final List<int[]> frags = new ArrayList<>();
    private int queued;
    private long playEnd;
    private int[] sent; // where the viewers leave it: the last fragment sent

    /** A path starting at rest at (x, y). */
    public void restart(int x, int y, int fh, int stance) {
        frags.clear();
        queued = 0;
        sent = new int[]{0, x, y, 0, 0, fh, stance, 0};
    }

    public void add(int type, int x, int y, int vx, int vy, int fh, int stance, int ms) {
        queued += ms;
        int[] f = frags.isEmpty() ? null : frags.get(frags.size() - 1);
        boolean open = f != null && f[0] == 0 && f[7] == 0;
        boolean same = type == 0 && f != null && f[0] == 0 && f[5] == fh && f[6] == stance
                && Integer.signum(f[3]) == Integer.signum(vx) && Integer.signum(f[4]) == Integer.signum(vy);
        if (!open && !same) {
            frags.add(new int[]{type, x, y, vx, vy, fh, stance, ms});
            return;
        }
        f[0] = type;
        f[1] = x;
        f[2] = y;
        f[3] = vx;
        f[4] = vy;
        f[5] = fh;
        f[6] = stance;
        f[7] += ms;
    }

    /** MakeNewMovePathElem 0x6a19d1: the next step does not merge into the last one. */
    void cut(int x, int y, int vx, int vy, int fh, int stance) {
        frags.add(new int[]{0, x, y, vx, vy, fh, stance, 0});
    }

    public int queued() {
        return queued;
    }

    public List<int[]> frags() {
        return frags;
    }

    /** The start of the path, where the last packet left it. */
    public int[] start() {
        return sent;
    }

    /** The fragments for a packet sent now; null when it only stood where the viewers already have it. They play it `leadMs` later when they have nothing queued. */
    public List<int[]> take(long now, int leadMs) {
        frags.removeIf(f -> f[0] == 0 && f[7] == 0);
        boolean still = frags.stream().allMatch(f -> f[0] == 0 && f[1] == sent[1] && f[2] == sent[2] && f[3] == 0 && f[4] == 0 && f[5] == sent[5] && f[6] == sent[6]);
        List<int[]> out = null;
        if (!still) {
            out = new ArrayList<>();
            for (int[] f : frags) { // a jump's fragment carries its speed, not a place
                out.add(f[0] == 1 || f[0] == 2 ? new int[]{f[0], f[3], f[4], 0, 0, 0, f[6], f[7]} : f);
            }
            if (playEnd <= now) {
                out.add(0, new int[]{0, sent[1], sent[2], 0, 0, sent[5], sent[6], leadMs});
                queued += leadMs;
            }
            playEnd = Math.max(playEnd, now) + queued;
        }
        if (!frags.isEmpty()) {
            sent = frags.get(frags.size() - 1).clone();
            sent[3] = sent[4] = 0;
        }
        frags.clear();
        queued = 0;
        return out;
    }
}
