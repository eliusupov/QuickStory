package server.bot.physics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import server.bot.physics.VecSpace.Fh;

/** R*-tree, 4 entries per node (5th is the transient overflow slot); insert order decides the candidate order. */
final class VecFhTree {
    private static final class Entry {
        int[] r; Fh data; Node child;
        Entry(int[] r, Fh data, Node child) { this.r = r; this.data = data; this.child = child; }
        Entry copy() { return new Entry(r.clone(), data, child); }
    }

    private static final class Node {
        Node parent; final int level; final Entry[] e = new Entry[5]; int n; boolean valid; final int[] mbr = new int[4];
        Node(int level) { this.level = level; }
    }

    private Node root = new Node(0);

    void insert(int l, int t, int r, int b, Fh f) {
        insert(new Entry(new int[] {l, t, r, b}, f, null), new ArrayList<>(), 0);
    }

    List<Fh> search(int l, int t, int r, int b) {
        List<Fh> out = new ArrayList<>();
        search(root, new int[] {l, t, r, b}, out);
        return out;
    }

    private void search(Node nd, int[] q, List<Fh> out) {
        for (int i = 0; i < nd.n; i++) {
            int[] r = nd.e[i].r;
            if (r[2] < q[0] || r[3] < q[1] || r[0] > q[2] || r[1] > q[3]) continue;
            if (nd.level == 0) {
                if (!out.contains(nd.e[i].data)) out.add(nd.e[i].data);
            } else {
                search(nd.e[i].child, q, out);
            }
        }
    }

    private static int[] union(int[] a, int[] b) {
        return new int[] {Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[2], b[2]), Math.max(a[3], b[3])};
    }

    private static int[] intersect(int[] a, int[] b) {
        if (a[2] < b[0] || a[3] < b[1] || a[0] > b[2] || a[1] > b[3]) return null;
        return new int[] {Math.max(b[0], a[0]), Math.max(b[1], a[1]), Math.min(b[2], a[2]), Math.min(b[3], a[3])};
    }

    private static int area(int[] r) { return (r[3] - r[1]) * (r[2] - r[0]); }

    private static int overlapArea(int[] a, int[] b) {
        int[] i = intersect(a, b);
        return i == null ? 0 : area(i);
    }

    private static int[] mbr(Node nd) {
        if (!nd.valid) {
            int[] m = nd.e[0].r.clone();
            for (int i = 1; i < nd.n; i++) m = union(m, nd.e[i].r);
            System.arraycopy(m, 0, nd.mbr, 0, 4);
            nd.valid = true;
        }
        return nd.mbr;
    }

    private static void addBranch(Node nd, Entry en) {
        nd.e[nd.n++] = en.copy();
        if (nd.level > 0) en.child.parent = nd;
        if (nd.n == 1) {
            nd.valid = true;
            System.arraycopy(en.r, 0, nd.mbr, 0, 4);
        } else if (nd.valid) {
            System.arraycopy(union(nd.mbr, en.r), 0, nd.mbr, 0, 4);
        }
    }

    private static Entry findEntry(Node parent, Node child) {
        for (int i = parent.n - 1; i >= 0; i--) if (parent.e[i].child == child) return parent.e[i];
        return null;
    }

    private void adjustTree(Node nd, int[] rect) {
        if (nd == root) return;
        do {
            Node p = nd.parent;
            Entry pe = findEntry(p, nd);
            if (rect != null) {
                mbr(nd);
                System.arraycopy(union(nd.mbr, rect), 0, nd.mbr, 0, 4);
            } else {
                nd.valid = false;
                mbr(nd);
            }
            pe.r = nd.mbr.clone();
            nd = p;
        } while (nd != root);
    }

    private Node chooseSubtree(int[] rect, int level) {
        Node nd = root;
        while (nd.level != level) {
            Entry best = null;
            if (nd.level == 1) {
                int bestOvl = 0, bestEnl = 0;
                for (int i = 0; i < nd.n; i++) {
                    Entry en = nd.e[i];
                    int[] u = union(rect, en.r);
                    int before = 0, after = 0;
                    for (int j = 0; j < nd.n; j++) {
                        if (j == i) continue;
                        before += overlapArea(en.r, nd.e[j].r);
                        after += overlapArea(u, nd.e[j].r);
                    }
                    int ovl = after - before;
                    int enl = area(u) - area(en.r);
                    if (best == null || ovl < bestOvl || (ovl == bestOvl && bestEnl < enl)) {
                        best = en; bestOvl = ovl; bestEnl = enl;
                    }
                }
            } else {
                int bestEnl = 0, bestArea = 0;
                for (int i = 0; i < nd.n; i++) {
                    Entry en = nd.e[i];
                    int uArea = area(union(rect, en.r));
                    int enl = uArea - area(en.r);
                    if (best == null || enl < bestEnl || (enl == bestEnl && uArea < bestArea)) {
                        best = en; bestEnl = enl; bestArea = uArea;
                    }
                }
            }
            nd = best.child;
        }
        return nd;
    }

    private void insert(Entry en, List<Integer> flags, int level) {
        Node nd = chooseSubtree(en.r, level);
        addBranch(nd, en);
        adjustTree(nd, en.r);
        while (nd.n > 4) {
            Node sib = overflowTreatment(nd, flags);
            if (sib == null) return;
            if (nd != root) {
                Node p = nd.parent;
                findEntry(p, nd).r = mbr(nd).clone();
                addBranch(p, new Entry(mbr(sib).clone(), null, sib));
                nd = p;
            } else {
                Node nr = new Node(nd.level + 1);
                root = nr;
                addBranch(nr, new Entry(mbr(nd).clone(), null, nd));
                addBranch(nr, new Entry(mbr(sib).clone(), null, sib));
                return;
            }
        }
    }

    private Node overflowTreatment(Node nd, List<Integer> flags) {
        if (nd != root && !flags.contains(nd.level)) {
            flags.add(nd.level);
            reInsert(nd, flags);
            return null;
        }
        return split(nd);
    }

    private void reInsert(Node nd, List<Integer> flags) {
        int[] m = mbr(nd);
        int cx = (m[0] + m[2]) / 2, cy = (m[1] + m[3]) / 2;
        int[] idx = new int[5], dist = new int[5];
        for (int i = 0; i < 5; i++) {
            int[] r = nd.e[i].r;
            int ex = (r[2] + r[0]) / 2 - cx, ey = (r[3] + r[1]) / 2 - cy;
            idx[i] = i;
            dist[i] = ey * ey + ex * ex;
        }
        for (int p = 0; p < 4; p++) {
            for (int q = p + 1; q < 5; q++) {
                if (dist[p] < dist[q]) {
                    int t = dist[p]; dist[p] = dist[q]; dist[q] = t;
                    t = idx[p]; idx[p] = idx[q]; idx[q] = t;
                }
            }
        }
        Entry[] tmp = new Entry[2];
        for (int k = 0; k < 2; k++) {
            tmp[k] = nd.e[idx[k]].copy();
            removeEntry(nd, idx[k]);
            if (k == 0 && idx[1] == nd.n) idx[1] = idx[0];
        }
        adjustTree(nd, null);
        for (int k = 1; k >= 0; k--) insert(tmp[k], flags, nd.level);
    }

    private static void removeEntry(Node nd, int i) {
        int last = nd.n - 1;
        if (i < last) nd.e[i] = nd.e[last];
        nd.e[last] = null;
        nd.n--;
        nd.valid = false;
    }

    private Node split(Node nd) {
        Entry[][] sorted = new Entry[2][5];
        int[][] margin = new int[2][];
        int[][][] a = new int[2][3][], b = new int[2][3][];
        long[] sum = new long[2];
        for (int axis = 0; axis < 2; axis++) {
            int lo = axis == 0 ? 0 : 1, hi = axis == 0 ? 2 : 3;
            int[] idx = {0, 1, 2, 3, 4};
            for (int i = 0; i < 4; i++) {
                for (int j = i + 1; j < 5; j++) {
                    int[] x = nd.e[idx[i]].r, y = nd.e[idx[j]].r;
                    if (x[lo] > y[lo] || (x[lo] == y[lo] && x[hi] > y[hi])) {
                        int t = idx[i]; idx[i] = idx[j]; idx[j] = t;
                    }
                }
            }
            for (int i = 0; i < 5; i++) sorted[axis][i] = nd.e[idx[i]].copy();
            int[] ma = sorted[axis][0].r, mb = sorted[axis][4].r;
            for (int k = 1; k <= 2; k++) {
                ma = union(ma, sorted[axis][k].r);
                mb = union(mb, sorted[axis][4 - k].r);
                a[axis][k] = ma;
                b[axis][k] = mb;
            }
            sum[axis] = m(a[axis][1]) + m(b[axis][2]) + m(b[axis][1]) + m(a[axis][2]);
        }
        int axis = sum[0] >= sum[1] ? 1 : 0;
        int n1 = -1, bestOvl = 0, bestArea = 0;
        for (int d = 0; d < 2; d++) {
            int[] ra = a[axis][d + 1], rb = b[axis][2 - d];
            int ovl = overlapArea(ra, rb);
            int ar = area(ra) + area(rb);
            if (n1 == -1 || ovl < bestOvl || (ovl == bestOvl && ar < bestArea)) {
                n1 = d + 2; bestOvl = ovl; bestArea = ar;
            }
        }
        Node sib = new Node(nd.level);
        for (int i = 0; i < nd.n; i++) nd.e[i] = null;
        nd.n = 0;
        nd.valid = false;
        for (int i = 0; i < n1; i++) addBranch(nd, sorted[axis][i]);
        for (int i = n1; i < 5; i++) addBranch(sib, sorted[axis][i]);
        return sib;
    }

    private static int m(int[] r) { return (r[2] - r[0]) + (r[3] - r[1]); }
}
