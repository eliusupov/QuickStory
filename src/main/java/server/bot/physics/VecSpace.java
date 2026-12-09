package server.bot.physics;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.w3c.dom.Element;

/**
 * Port of the v84 client CWvsPhysicalSpace2D (global at [0xc452f0]): foothold / ladder store and its queries.
 * Immutable after build. Docs: scratchpad re/phys/A-api.md, A-doc.md.
 */
public final class VecSpace {

    /** Physics.img values; the field order is the v84 CONSTANTS object layout (offset = 8 * index). */
    public static final class Constants {
        public double walkForce = 140000, walkSpeed = 125, walkDrag = 80000, slipForce = 60000, slipSpeed = 120,
                floatDrag1 = 100000, floatDrag2 = 10000, floatCoefficient = 0.01, swimForce = 120000, swimSpeed = 140,
                flyForce = 120000, flySpeed = 200, gravityAcc = 2000, fallSpeed = 670, jumpSpeed = 555,
                maxFriction = 2, minFriction = 0.05, swimSpeedDec = 0.9, flyJumpDec = 35;

        public static Constants fromPhysicsXml(File f) {
            Constants c = new Constants();
            try {
                Element root = VecSpaceLoader.parse(f);
                for (Element e : VecSpaceLoader.children(root)) {
                    String v = e.getAttribute("value").replace(',', '.');
                    if (v.isEmpty()) continue;
                    double d = Double.parseDouble(v);
                    switch (e.getAttribute("name")) {
                        case "walkForce" -> c.walkForce = d;
                        case "walkSpeed" -> c.walkSpeed = d;
                        case "walkDrag" -> c.walkDrag = d;
                        case "slipForce" -> c.slipForce = d;
                        case "slipSpeed" -> c.slipSpeed = d;
                        case "floatDrag1" -> c.floatDrag1 = d;
                        case "floatDrag2" -> c.floatDrag2 = d;
                        case "floatCoefficient" -> c.floatCoefficient = d;
                        case "swimForce" -> c.swimForce = d;
                        case "swimSpeed" -> c.swimSpeed = d;
                        case "flyForce" -> c.flyForce = d;
                        case "flySpeed" -> c.flySpeed = d;
                        case "gravityAcc" -> c.gravityAcc = d;
                        case "fallSpeed" -> c.fallSpeed = d;
                        case "jumpSpeed" -> c.jumpSpeed = d;
                        case "maxFriction" -> c.maxFriction = d;
                        case "minFriction" -> c.minFriction = d;
                        case "swimSpeedDec" -> c.swimSpeedDec = d;
                        case "flyJumpDec" -> c.flyJumpDec = d;
                        default -> { }
                    }
                }
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            return c;
        }
    }

    /** CAttrField (SetFieldAttr 0xa918fa). mapType: 0 normal, 1 swim, 2 user-fly. */
    public static final class FieldAttr {
        public double walk = 1, drag = 1, fly = 1, g = 1;
        public int mapType;
        public boolean needSkillForFly;
        public int[][] swimRects = new int[0][]; // {left, top, right, bottom}

        public boolean isSwimMap() { return mapType == 1; }
        public boolean isUserFlyMap() { return mapType == 2; }
    }

    /** map info node values read by Load / SetFieldAttr. */
    public static final class Info {
        public boolean vrLimit;
        public int vrLeft, vrRight, vrTop, vrBottom;
        public boolean swim, fly, needSkillForFly;
        public double fs; // 0 = absent
    }

    /** CStaticFoothold (0x58 bytes). */
    public static final class Fh {
        public final int sn, x1, y1, x2, y2, page, zMass, prevSn, nextSn;
        public final double uvx, uvy, len;
        /** CAttrFoothold: walk is always 1.0 (never loaded); drag/force are Map.wz value * 0.01 when non zero (drag default 1, force 0). */
        public final double attrWalk, attrDrag, attrForce;
        public final boolean forbidFallDown, cantThrough;
        public Fh prev, next;

        Fh(int sn, int x1, int y1, int x2, int y2, int page, int zMass, int prevSn, int nextSn,
           int drag100, int force100, boolean forbidFallDown, boolean cantThrough) {
            this.sn = sn; this.x1 = x1; this.y1 = y1; this.x2 = x2; this.y2 = y2;
            this.page = page; this.zMass = zMass; this.prevSn = prevSn; this.nextSn = nextSn;
            double dx = x2 - x1, dy = y2 - y1;
            this.len = Math.sqrt(dx * dx + dy * dy);
            this.uvx = dx / len;
            this.uvy = dy / len;
            this.attrWalk = 1.0;
            this.attrDrag = drag100 != 0 ? drag100 * 0.01 : 1.0;
            this.attrForce = force100 != 0 ? force100 * 0.01 : 0.0;
            this.forbidFallDown = forbidFallDown;
            this.cantThrough = cantThrough;
        }

        public boolean isVertical() { return uvx <= 0.0; }
    }

    /** CLadderOrRope (0x1c bytes); sn is the 1-based key in Map.wz ladderRope. */
    public static final class Ladder {
        public final int sn, l, uf, x, y1, y2, page;

        Ladder(int sn, int l, int uf, int x, int y1, int y2, int page) {
            this.sn = sn; this.l = l; this.uf = uf; this.x = x; this.y1 = y1; this.y2 = y2; this.page = page;
        }
    }

    public final Constants constants;
    public final FieldAttr attr;
    /** m_rcMBR: left, top, right, bottom. */
    public final int mbrLeft, mbrTop, mbrRight, mbrBottom;
    public final int baseZMass;
    private final Fh[] list;                 // m_lFoothold, load order
    private final java.util.Map<Integer, Fh> bySn = new java.util.HashMap<>();
    private final Ladder[] ladders;          // index = sn - 1
    private final int[] massLow, massHigh;   // m_aMassRange (0x7fffffff / 0x80000000 when empty)
    private final int[] indexZMass;          // m_aIndexZMass, order of first appearance
    private final int[][] massSn;            // m_aaMassFootholdList
    private final VecFhTree tree = new VecFhTree();

    // fhRows: {sn,x1,y1,x2,y2,prevSn,nextSn,page,zMass,drag,force,forbidFallDown,cantThrough} in Map.wz enumeration order.
    // ladderRows: {l,uf,x,y1,y2,page} for sn = 1..n.
    public VecSpace(int[][] fhRows, int[][] ladderRows, Info info, Constants constants, FieldAttr attr) {
        this.constants = constants == null ? new Constants() : constants;
        this.attr = attr == null ? new FieldAttr() : attr;
        int mL = Integer.MAX_VALUE, mT = Integer.MAX_VALUE, mR = Integer.MIN_VALUE, mB = Integer.MIN_VALUE;
        int maxZ = -1;
        for (int[] r : fhRows) maxZ = Math.max(maxZ, r[8]);
        massLow = new int[maxZ + 1];
        massHigh = new int[maxZ + 1];
        Arrays.fill(massLow, Integer.MAX_VALUE);
        Arrays.fill(massHigh, Integer.MIN_VALUE);
        List<List<Integer>> ml = new ArrayList<>();
        for (int i = 0; i <= maxZ; i++) ml.add(new ArrayList<>());
        List<Integer> idx = new ArrayList<>();
        list = new Fh[fhRows.length];
        int n = 0;
        for (int[] r : fhRows) {
            Fh f = new Fh(r[0], r[1], r[2], r[3], r[4], r[7], r[8], r[5], r[6], r[9], r[10], r[11] != 0, r[12] != 0);
            list[n++] = f;
            bySn.put(f.sn, f);
            tree.insert(Math.min(f.x1, f.x2), Math.min(f.y1, f.y2), Math.max(f.x1, f.x2), Math.max(f.y1, f.y2), f);
            int xmin = Math.min(f.x1, f.x2), xmax = Math.max(f.x1, f.x2);
            int ymin = Math.min(f.y1, f.y2), ymax = Math.max(f.y1, f.y2);
            mL = Math.min(mL, xmin + 30);
            mR = Math.max(mR, xmax - 30);
            mT = Math.min(mT, ymin - 360);
            mB = Math.max(mB, ymax + 10);
            massLow[f.zMass] = Math.min(massLow[f.zMass], xmin);
            massHigh[f.zMass] = Math.max(massHigh[f.zMass], xmax);
            if (ml.get(f.zMass).isEmpty()) idx.add(f.zMass);
            ml.get(f.zMass).add(f.sn);
        }
        for (Fh f : list) {
            f.prev = f.prevSn != 0 ? bySn.get(f.prevSn) : null;
            f.next = f.nextSn != 0 ? bySn.get(f.nextSn) : null;
        }
        if (info != null && info.vrLimit) {
            if (info.vrLeft != 0 && mL < info.vrLeft + 20) mL = info.vrLeft + 20;
            if (info.vrRight != 0 && mR > info.vrRight - 20) mR = info.vrRight - 20;
            if (info.vrTop != 0 && mT < info.vrTop + 65) mT = info.vrTop + 65;
            if (info.vrBottom != 0 && mB > info.vrBottom) mB = info.vrBottom;
        }
        mbrLeft = mL; mbrTop = mT; mbrRight = mR; mbrBottom = mB;
        int base = 0;
        for (int i = 0; i < massLow.length; i++) {
            if (massHigh[i] >= massLow[i]) { base = i; break; }
        }
        baseZMass = base;
        indexZMass = idx.stream().mapToInt(Integer::intValue).toArray();
        massSn = new int[maxZ + 1][];
        for (int i = 0; i <= maxZ; i++) massSn[i] = ml.get(i).stream().mapToInt(Integer::intValue).toArray();
        ladders = new Ladder[ladderRows.length];
        for (int i = 0; i < ladderRows.length; i++) {
            int[] r = ladderRows[i];
            ladders[i] = new Ladder(i + 1, r[0] != 0 ? 1 : 0, r[1] != 0 ? 1 : 0, r[2], r[3], r[4], r[5]);
        }
        if (info != null) {
            if (this.attr.walk == 1 && this.attr.drag == 1) {
                double fs = info.fs == 0 ? 1.0 : info.fs;
                this.attr.walk = fs;
                this.attr.drag = fs;
            }
            if (info.swim) this.attr.mapType = 1;
            else if (info.fly) {
                this.attr.mapType = 2;
                this.attr.needSkillForFly = info.needSkillForFly;
            }
        }
    }

    // ---------------------------------------------------------------- simple accessors

    public int massCount() { return massLow.length; }
    public int massRangeLow(int z) { return massLow[z]; }
    public int massRangeHigh(int z) { return massHigh[z]; }
    public int[] indexZMass() { return indexZMass.clone(); }
    public int[] massFootholdList(int z) { return massSn[z].clone(); }
    public List<Fh> footholds() { return Arrays.asList(list); }
    public int ladderCount() { return ladders.length; }

    /** GetFoothold(sn) 0x5166c6. */
    public Fh getFoothold(int sn) { return sn == 0 ? null : bySn.get(sn); }

    /** GetLadderOrRopeBySN. */
    public Ladder getLadderOrRopeBySN(int sn) { return sn >= 1 && sn <= ladders.length ? ladders[sn - 1] : null; }

    // ---------------------------------------------------------------- queries

    /** GetCrossCandidate: inlined tree search 0x511578 on [inst+0x44]; result order = real TFHTree order. */
    public List<Fh> getCrossCandidate(int x1, int y1, int x2, int y2) {
        return tree.search(Math.min(x1, x2), Math.min(y1, y2), Math.max(x1, x2), Math.max(y1, y2));
    }

    /** 0xa9120b. Returns the foothold under/at (x,y) going up to yMax (yMax &lt;= y); outCy[0] = its y at x. */
    public Fh getFootholdAbove(int x, int y, int[] outCy, int yMax) {
        if (yMax > y) return null;
        Fh best = null;
        int run = yMax;
        for (Fh f : getCrossCandidate(x - 1, yMax, x + 1, y + 1)) {
            if (f.x1 < f.x2 && f.x1 <= x && f.x2 >= x) {
                int cy = f.y1 + (f.y2 - f.y1) * (x - f.x1) / (f.x2 - f.x1);
                if (cy <= y && cy > run) {
                    run = cy;
                    if (outCy != null) outCy[0] = cy;
                    best = f;
                }
            }
        }
        return best;
    }

    /** 0xa912f3. First foothold at/below y (y &lt;= yMax) within x+-rangeX; outCy[0] is always written (yMax when none). */
    public Fh getFootholdUnderneath(int x, int y, int[] outCy, int yMax, int rangeX) {
        if (yMax < y) return null;
        Fh best = null;
        int run = yMax;
        for (Fh f : getCrossCandidate(x - rangeX, y - 1, x + rangeX, yMax)) {
            if (f.x1 < f.x2 && f.x1 <= x && f.x2 >= x) {
                int cy = f.y1 + (f.y2 - f.y1) * (x - f.x1) / (f.x2 - f.x1);
                if (cy >= y && cy < run) {
                    run = cy;
                    best = f;
                }
            }
        }
        if (outCy != null) outCy[0] = run;
        return best;
    }

    /** 0xa913e5. Nearest foothold midpoint (footholds with x1+8 &lt;= x2 only), load order, strict &lt;. */
    public Fh getFootholdClosest(int x, int y) {
        Fh best = null;
        int bestD = Integer.MAX_VALUE;
        for (Fh f : list) {
            if (f.x1 + 8 > f.x2) continue;
            int mx = (f.x1 + f.x2) / 2 - x;
            int my = (f.y1 + f.y2) / 2 - y;
            int d = my * my + mx * mx;
            if (d < bestD) { bestD = d; best = f; }
        }
        return best;
    }

    /** 0xa91467: y values of all footholds crossing the vertical line x between y1 and y2 (candidate order). */
    public List<Integer> getFootholdRange(int x, int y1, int y2) {
        List<Integer> out = new ArrayList<>();
        for (Fh f : getCrossCandidate(x - 1, y1 - 1, x + 1, y2 + 1)) {
            if (f.x1 < f.x2 && f.x1 <= x && f.x2 >= x) {
                int cy = f.y1 + (f.y2 - f.y1) * (x - f.x1) / (f.x2 - f.x1);
                if (cy >= y1 && y2 >= cy) out.add(cy);
            }
        }
        return out;
    }

    /** 0xa91871: first ladder (by sn) whose x is within +-10 of [min(x1,x2),max(x1,x2)] and y range overlaps. */
    public Ladder getLadderOrRope(int x1, int y1, int x2, int y2) {
        int xmin = Math.min(x1, x2) - 10, xmax = Math.max(x1, x2) + 10;
        int ymin = Math.min(y1, y2), ymax = Math.max(y1, y2);
        for (Ladder l : ladders) {
            if (xmin <= l.x && l.x <= xmax && ymin <= l.y2 && l.y1 <= ymax) return l;
        }
        return null;
    }

    /**
     * 0xa9153e. Sweeps (xm1,ym1)-(xm2[0],ym2[0]) against footholds (walls always, slopes with uvx&gt;0 always, others only when
     * zMass is 0 or equals nZMass). true = free; false = blocked, xm2/ym2 overwritten with the truncated hit point.
     */
    public boolean canGoThrough(int xm1, int ym1, int[] xm2, int[] ym2, int nZMass) {
        int x2 = xm2[0], y2 = ym2[0];
        int dx = x2 - xm1, dy = y2 - ym1;
        if (dx == 0 && dy == 0) return true;
        int bestDen = 1, bestNum = 2;
        Fh bestA = null, bestB = null;
        for (Fh f : getCrossCandidate(xm1, ym1, x2, y2)) {
            if (!(f.uvx > 0.0) && f.zMass != 0 && f.zMass != nZMass) continue;
            int fdx = f.x2 - f.x1, fdy = f.y2 - f.y1;
            int s1 = (ym1 - f.y1) * fdx - (xm1 - f.x1) * fdy;
            int s2 = (y2 - f.y1) * fdx - (x2 - f.x1) * fdy;
            if (s1 > 0 || s2 < 0) continue;
            if (s1 == 0 && s2 == 0) continue;
            int t1 = (f.y1 - ym1) * dx - (f.x1 - xm1) * dy;
            int t2 = (f.y2 - ym1) * dx - (f.x2 - xm1) * dy;
            if (t1 < 0 && t2 < 0) continue;
            if (t1 > 0 && t2 > 0) continue;
            Fh nA, nB;
            if (t1 == 0) {
                Fh p = f.prev;
                if (p == null || !isBlockedArea(p, f, x2, y2)) continue;
                nA = p; nB = f;
            } else if (t2 != 0) {
                nA = f; nB = f;
            } else {
                Fh n = f.next;
                if (n == null || !isBlockedArea(f, n, x2, y2)) continue;
                nA = f; nB = n;
            }
            int den = Math.abs(fdy * dx - fdx * dy);
            int num = Math.abs(f.y2 * f.x1 - f.x2 * f.y1 - fdy * xm1 + fdx * ym1);
            long diff = (long) den * bestNum - (long) (num * bestDen);
            if (diff > 0) {
                bestA = nB; bestDen = den; bestNum = num; bestB = nA;
            } else if (diff == 0) {
                if (bestA != null && (bestA.x2 - bestA.x1) * (nB.y1 - bestA.y1) - (nB.x1 - bestA.x1) * (bestA.y2 - bestA.y1) < 0) {
                    bestA = nB;
                }
                if (bestB != null && (bestB.x2 - bestB.x1) * (nA.y2 - bestB.y1) - (nA.x2 - bestB.x1) * (bestB.y2 - bestB.y1) < 0) {
                    bestB = nA;
                }
            }
        }
        if (bestA == null || bestB == null) return true;
        double t = (double) bestNum / bestDen;
        xm2[0] = (int) (dx * t + xm1);
        ym2[0] = (int) (dy * t + ym1);
        return false;
    }

    // ---------------------------------------------------------------- pure geometry helpers (VecCtrl.cpp side)

    /** is_blocked_area 0x9fb2ae (cdecl). */
    public static boolean isBlockedArea(Fh a, Fh b, int x, int y) {
        int ax = a.x2 - a.x1, ay = a.y2 - a.y1;
        int d1 = ax * (b.y2 - a.y1) - ay * (b.x2 - a.x1);
        int e = ax * (y - a.y1) - ay * (x - a.x1);
        int f = (b.x2 - b.x1) * (y - b.y1) - (b.y2 - b.y1) * (x - b.x1);
        return d1 > 0 ? (e > 0 && f > 0) : (e > 0 || f > 0);
    }

    /** v95 get_cross_product (VecCtrl.cpp); pure int math, not located as a separate function in v84. */
    public static int getCrossProduct(int xOrg, int yOrg, int x1, int y1, int x2, int y2) {
        return (y2 - yOrg) * (x1 - xOrg) - (y1 - yOrg) * (x2 - xOrg);
    }
}
