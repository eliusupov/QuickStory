package server.bot.physics;

import org.junit.jupiter.api.Test;
import provider.wz.WZFiles;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The v84 client engine against rows recorded from an emulation of the real client code (x87 53-bit precision):
 * base engine, user layer, mob knockback and the physical space. Offline; the space rows read Map.wz XML.
 */
class VecCtrlGoldenTest {
    private static List<String> res(String name) {
        try (InputStream in = VecCtrlGoldenTest.class.getResourceAsStream("/vec/" + name)) {
            return List.of(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void expectClean(Map<String, int[]> cnt) {
        Map<String, Integer> bad = new TreeMap<>();
        int rows = 0;
        for (Map.Entry<String, int[]> e : cnt.entrySet()) {
            rows += e.getValue()[0];
            if (e.getValue()[1] != 0) bad.put(e.getKey(), e.getValue()[1]);
        }
        assertEquals(Map.of(), bad, "mismatching rows per op, of " + rows);
    }

    private static void chk(Map<String, int[]> cnt, String k, boolean ok, String msg) {
        int[] c = cnt.computeIfAbsent(k, z -> new int[2]);
        c[0]++;
        if (!ok) { c[1]++; if (c[1] <= 3) System.out.println("MISMATCH " + k + " " + msg); }
    }

    // ---- base engine

    private static double d(Map<String, String> m, String k, double def) { return m.containsKey(k) ? Double.parseDouble(m.get(k)) : def; }
    private static int i(Map<String, String> m, String k, int def) { return m.containsKey(k) ? (int) Double.parseDouble(m.get(k)) : def; }

    private static Map<String, String> parse(String s) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String t : s.trim().split(" ")) {
            int e = t.indexOf('=');
            m.put(t.substring(0, e), t.substring(e + 1));
        }
        return m;
    }

    private static void set(Object o, String n, double v) {
        try { var fl = o.getClass().getDeclaredField(n); fl.setAccessible(true); fl.setDouble(o, v); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static boolean eq(double a, double b) {
        if (a == b) return true;
        return Math.abs(a - b) <= 1e-9 * Math.max(1, Math.max(Math.abs(a), Math.abs(b)));
    }

    @Test
    void baseEngine() {
        Map<String, int[]> cnt = new TreeMap<>();
        Map<String, Integer> shown = new HashMap<>();
        for (String line : res("engine.txt")) {
            if (line.isBlank()) continue;
            String[] p = line.split(" => ");
            Map<String, String> in = parse(p[0]);
            Map<String, String> exp = parse(p[1]);
            String fn = in.get("fn");
            VecSpace.FieldAttr f = new VecSpace.FieldAttr();
            f.walk = d(in, "f.walk", 1); f.drag = d(in, "f.drag", 1); f.fly = d(in, "f.fly", 1); f.g = d(in, "f.g", 1);
            f.mapType = i(in, "f.mapType", 0);
            VecCtrl.Shoe s = new VecCtrl.Shoe();
            s.mass = d(in, "s.mass", 100); s.walkAcc = d(in, "s.walkAcc", 1); s.walkSpeed = d(in, "s.walkSpeed", 1);
            s.walkDrag = d(in, "s.walkDrag", 1); s.walkSlant = d(in, "s.walkSlant", 1); s.walkJump = d(in, "s.walkJump", 1);
            s.swimAcc = d(in, "s.swimAcc", 1); s.swimSpeedH = d(in, "s.swimSpeedH", 1); s.swimSpeedV = d(in, "s.swimSpeedV", 1);
            s.flyAcc = d(in, "s.flyAcc", 0); s.flySpeed = d(in, "s.flySpeed", 1);
            int otype = i(in, "otype", 0);
            int nfh = i(in, "n", 0);
            boolean hasH = in.containsKey("h.has");
            int[][] rows = new int[nfh + (hasH ? 1 : 0)][];
            for (int k = 0; k < nfh; k++) {
                String q = "f" + k + ".";
                int pv = i(in, q + "prev", -1), nx = i(in, q + "next", -1);
                rows[k] = new int[]{k + 1, i(in, q + "x1", 0), i(in, q + "y1", 0), i(in, q + "x2", 0), i(in, q + "y2", 0), pv + 1, nx + 1,
                        i(in, q + "page", 0), i(in, q + "zmass", 0), 0, 0, 0, 0};
            }
            if (hasH) rows[nfh] = new int[]{nfh + 1, i(in, "h.x1", 0), i(in, "h.y1", 0), i(in, "h.x2", 0), i(in, "h.y2", 0), 0, 0,
                    i(in, "h.page", 0), i(in, "h.zmass", 0), 0, 0, 0, 0};
            VecSpace space = new VecSpace(rows, new int[][]{{0, 0, 0, 0, 0, 0}}, null, null, f);
            VecSpace.Fh[] fhs = new VecSpace.Fh[nfh];
            for (int k = 0; k < nfh; k++) {
                String q = "f" + k + ".";
                fhs[k] = space.getFoothold(k + 1);
                set(fhs[k], "uvx", d(in, q + "uvx", 0)); set(fhs[k], "uvy", d(in, q + "uvy", 0)); set(fhs[k], "len", d(in, q + "len", 0));
                set(fhs[k], "attrWalk", d(in, q + "walk", 1)); set(fhs[k], "attrDrag", d(in, q + "drag", 1)); set(fhs[k], "attrForce", d(in, q + "force", 0));
            }
            List<VecSpace.Fh> candList = new ArrayList<>();
            if (in.containsKey("cand") && !in.get("cand").isEmpty())
                for (String cs : in.get("cand").split(",")) candList.add(fhs[Integer.parseInt(cs)]);
            int base = i(in, "base", 0);
            VecCtrl.Owner ow = new VecCtrl.Owner() {
                public int getType() { return otype; }
                public int onResolveMoveAction(int ix, int iy, int act, VecCtrl vc) { return act; }
                public void onPageZMassChanged(VecCtrl vc) { }
                public VecCtrl.Shoe getShoe() { return s; }
            };
            List<Integer> mcp = new ArrayList<>();
            VecCtrl vc = new VecCtrl(space, ow) {
                @Override protected void makeContinuousMovePath(int tt) { mcp.add(tt); }
                @Override protected int baseZMass() { return base; }
                @Override protected List<VecSpace.Fh> crossCandidates(int x, int y, int ax, int ay) { return candList; }
            };
            vc.mbrLeft = i(in, "mbrL", 0); vc.mbrTop = i(in, "mbrT", 0); vc.mbrRight = i(in, "mbrR", 0); vc.mbrBottom = i(in, "mbrB", 0);
            vc.field = f; vc.shoe = s;
            if (fn.equals("Work")) {
                int pi = i(in, "pfh", -1);
                vc.pfh = pi >= 0 ? fhs[pi] : null;
                int li = i(in, "last", -1), fi = i(in, "fallstart", -1), ni = i(in, "landnext", -1);
                vc.pfhLast = li >= 0 ? fhs[li] : null;
                vc.pfhFallStart = fi >= 0 ? fhs[fi] : null;
                vc.pfhLandingNext = ni >= 0 ? fhs[ni] : null;
            }
            if (hasH) {
                VecSpace.Fh h = space.getFoothold(nfh + 1);
                set(h, "uvx", d(in, "h.uvx", 0)); set(h, "uvy", d(in, "h.uvy", 0)); set(h, "len", d(in, "h.len", 0));
                set(h, "attrWalk", d(in, "h.walk", 1)); set(h, "attrDrag", d(in, "h.drag", 1)); set(h, "attrForce", d(in, "h.force", 0));
                vc.pfh = h;
                if (in.containsKey("fd.pfh")) vc.fallDownNextFh = h;
            }
            vc.apX = d(in, "ap.x", 0); vc.apY = d(in, "ap.y", 0); vc.apVx = d(in, "ap.vx", 0); vc.apVy = d(in, "ap.vy", 0);
            vc.rpPos = d(in, "rp.pos", 0); vc.rpV = d(in, "rp.v", 0);
            vc.inputX = i(in, "inX", 0); vc.inputY = i(in, "inY", 0);
            if (i(in, "ladder", 0) != 0) vc.ladder = space.getLadderOrRopeBySN(1);
            vc.wingsNow = i(in, "wingsNow", 0) != 0; vc.wingsParam = i(in, "wingsParam", 0);
            vc.impactNext = i(in, "imp.valid", 0) != 0; vc.impactVx = d(in, "imp.vx", 0); vc.impactVy = d(in, "imp.vy", 0);
            vc.fallDownNext = i(in, "fd.valid", 0) != 0;
            vc.page = i(in, "page", 0); vc.zmass = i(in, "zmass", 0);
            int t = i(in, "t", 30);
            int ret = 0;
            switch (fn) {
                case "CalcWalk" -> vc.calcWalk(t);
                case "CalcFloat" -> vc.calcFloat(t);
                case "JustJump" -> ret = vc.justJump() ? 1 : 0;
                case "Impact" -> vc.impact();
                case "FallDown" -> vc.fallDown();
                case "Detach" -> vc.detachFromFoothold();
                case "Work" -> vc.workUpdateActive(t);
                default -> throw new IllegalStateException(fn);
            }
            Map<String, Double> got = new LinkedHashMap<>();
            got.put("ap.x", vc.apX); got.put("ap.y", vc.apY); got.put("ap.vx", vc.apVx); got.put("ap.vy", vc.apVy);
            got.put("rp.pos", vc.rpPos); got.put("rp.v", vc.rpV);
            got.put("pfh", vc.pfh != null ? 1.0 : 0.0); got.put("ladder", vc.ladder != null ? 1.0 : 0.0);
            got.put("fallStart", vc.pfhFallStart != null ? 1.0 : 0.0);
            got.put("wingsNow", vc.wingsNow ? 1.0 : 0.0); got.put("imp.valid", vc.impactNext ? 1.0 : 0.0);
            got.put("fd.valid", vc.fallDownNext ? 1.0 : 0.0);
            got.put("page", (double) vc.page); got.put("zmass", (double) vc.zmass);
            if (fn.equals("JustJump")) got.put("ret", (double) ret);
            boolean mcpBad = false;
            if (fn.equals("Work")) {
                var fl = java.util.Arrays.asList(fhs);
                got.put("pfh", (double) fl.indexOf(vc.pfh));
                got.put("last", (double) fl.indexOf(vc.pfhLast));
                got.put("fallstart", (double) fl.indexOf(vc.pfhFallStart));
                got.put("landnext", (double) fl.indexOf(vc.pfhLandingNext));
                String gm = mcp.isEmpty() ? "-" : mcp.toString().replaceAll("[\\[\\] ]", "");
                if (!gm.equals(exp.get("mcp"))) {
                    mcpBad = true;
                    if (shown.merge(fn + "mcp", 1, Integer::sum) <= 3)
                        System.out.println("MISMATCH " + fn + " mcp exp=" + exp.get("mcp") + " got=" + gm + "  in: " + p[0]);
                }
            }
            int[] cn = cnt.computeIfAbsent(fn, k -> new int[2]);
            cn[0]++;
            boolean bad = false;
            for (var e : got.entrySet()) {
                double ex = Double.parseDouble(exp.get(e.getKey()));
                if (!eq(ex, e.getValue())) {
                    bad = true;
                    if (shown.merge(fn + e.getKey(), 1, Integer::sum) <= 2)
                        System.out.println("MISMATCH " + fn + " " + e.getKey() + " exp=" + ex + " got=" + e.getValue() + "  in: " + p[0]);
                }
            }
            if (bad || mcpBad) cn[1]++;
        }
        expectClean(cnt);
    }

    // ---- user layer

    private static int I(String s) { return (int) Long.parseLong(s); }

    private static class U extends VecCtrlUser {
        double climb;
        VecSpace.Ladder ret;
        int attaches, getlads, bases, dmgs, dmg, dvx, dvy;
        boolean attLadder;
        int[] lastArgs = new int[4];
        U(VecSpace sp) {
            super(sp, new VecCtrl.Owner() {
                public int getType() { return 1; }
                public int onResolveMoveAction(int ix, int iy, int act, VecCtrl vc) { return act; }
                public void onPageZMassChanged(VecCtrl vc) { }
                public VecCtrl.Shoe getShoe() { return sh0; }
            });
            shoe = sh0;
        }
        static final VecCtrl.Shoe sh0 = new VecCtrl.Shoe();
        @Override protected double climbStep() { return climb; }
        @Override protected VecSpace.Ladder findLadder(int a, int b, int d, int e) {
            if (getlads++ == 0) lastArgs = new int[]{a, b, d, e};
            return ret;
        }
        @Override protected void onAttachedObjectChanged(VecSpace.Fh f, VecSpace.Ladder l, int t) {
            attaches++; attLadder = l != null; super.onAttachedObjectChanged(f, l, t);
        }
        @Override public void calcWalk(int t) { bases++; }
        @Override public void calcFloat(int t) { bases++; }
        @Override protected boolean collisionDetectWalk(double a, double b, int[] t) { return false; }
        @Override protected boolean collisionDetectFloat(double a, double b, double c, double d, int[] t, boolean f) { return false; }
        @Override protected void setDamaged(int d, int vx, int vy) { dmgs++; dmg = d; dvx = vx; dvy = vy; }
    }

    private static VecSpace space(boolean fly, int l, int x, int y1, int y2) {
        VecSpace.FieldAttr a = new VecSpace.FieldAttr();
        if (fly) a.mapType = 2;
        return new VecSpace(new int[][]{{1, 0, 0, 100, 0, 0, 0, 0, 0, 0, 0, 0, 0}},
                new int[][]{{l, 0, x, y1, y2, 0}, {l, 0, x, y1, y2, 0}}, null, null, a);
    }

    @Test
    void userLayer() {
        Map<String, int[]> cnt = new TreeMap<>();
        for (String line : res("user.csv")) {
            if (line.isBlank()) continue;
            String[] f = line.split(",");
            switch (f[0]) {
                case "climb": {
                    VecSpace sp = space(false, I(f[2]), I(f[3]), I(f[4]), I(f[5]));
                    U u = new U(sp);
                    u.climb = Double.parseDouble(f[1]);
                    u.ladder = sp.getLadderOrRopeBySN(1);
                    u.apX = I(f[3]); u.apY = Double.parseDouble(f[6]);
                    u.inputY = I(f[7]); u.inputX = I(f[8]);
                    u.workLadderOrRope();
                    boolean ok = u.apX == Double.parseDouble(f[9]) && u.apY == Double.parseDouble(f[10])
                            && u.apVx == Double.parseDouble(f[11]) && u.apVy == Double.parseDouble(f[12])
                            && (u.attaches > 0 ? 1 : 0) == I(f[13]);
                    chk(cnt, "climb", ok, line + " got " + u.apX + "," + u.apY + " att " + u.attaches);
                    break;
                }
                case "begin": {
                    U u = new U(space(false, 0, 0, 0, 0));
                    u.apVy = Double.parseDouble(f[1]);
                    u.aplVy = u.apVy;
                    u.freeFallTicks = I(f[2]);
                    int r = u.beginUpdateActive();
                    chk(cnt, "begin", r == I(f[3]) && u.freeFallTicks == I(f[4]), line);
                    break;
                }
                case "fall": {
                    VecSpace sp = space(I(f[2]) != 0, 0, 0, 0, 0);
                    sp.attr.needSkillForFly = true;
                    U u = new U(sp);
                    u.shoe = new VecCtrl.Shoe();
                    if (I(f[3]) == 0) u.shoe.flyAcc = 1;
                                        u.freeFallTicks = I(f[1]);
                    u.ctx.isLocalUser = I(f[4]) != 0;
                    u.ctx.noFallDamageField = (I(f[5]) & 0x100000) != 0;
                    u.moveAction = I(f[6]);
                    u.onAttachedObjectChanged(I(f[7]) != 0 ? sp.getFoothold(1) : null, null, 0);
                    boolean ok = u.dmgs == I(f[8]) && (u.dmgs == 0 || (u.dmg == I(f[9]) && u.dvx == I(f[10]) && u.dvy == I(f[11])));
                    chk(cnt, "fall", ok, line + " got " + u.dmgs + " " + u.dmg + " " + u.dvx);
                    break;
                }
                case "work": {
                    VecSpace sp = space(I(f[10]) != 0, I(f[13]), I(f[14]), I(f[15]), I(f[16]));
                    U u = new U(sp);
                    u.climb = Double.parseDouble(f[1]);
                    u.keys = I(f[2]);
                    u.ctx.immovable = I(f[3]) != 0;
                    u.ctx.oneTimeAction = I(f[4]);
                    u.ctx.prone = I(f[5]) != 0;
                    u.ctx.reverseKeys = I(f[6]) != 0;
                    u.ctx.inputBlocked = I(f[7]) != 0;
                    u.ctx.ridingA = I(f[8]) != 0;
                    u.ctx.ridingB = I(f[9]) != 0;
                    if (I(f[11]) != 0) u.pfh = sp.getFoothold(1);
                    if (I(f[12]) != 0) u.ladder = sp.getLadderOrRopeBySN(1);
                    if (I(f[17]) != 0) u.ret = sp.getLadderOrRopeBySN(2);
                    u.apX = Double.parseDouble(f[18]); u.apY = Double.parseDouble(f[19]);
                    u.aplX = Double.parseDouble(f[20]); u.aplY = Double.parseDouble(f[21]);
                    u.apVy = Double.parseDouble(f[22]);
                    u.apVx = 5;
                    u.workUpdateActive(30);
                    boolean att = u.attaches > 0;
                    boolean ok = u.apX == Double.parseDouble(f[23]) && u.apY == Double.parseDouble(f[24])
                            && u.inputX == I(f[27]) && u.inputY == I(f[28])
                            && u.getlads == I(f[29]) && (att ? 1 : 0) == I(f[30])
                            && (att ? (u.attLadder ? 1 : 0) : -1) == I(f[31])
                            && (u.bases > 0 ? 1 : 0) == I(f[32]);
                    if (att && u.attLadder) ok &= u.apVx == 0 && u.apVy == 0;
                    if (u.getlads > 0 && ok) ok = Arrays.equals(u.lastArgs, new int[]{I(f[33]), I(f[34]), I(f[35]), I(f[36])});
                    chk(cnt, "work", ok, line + " got " + u.apX + "," + u.apY + " in " + u.inputX + "," + u.inputY
                            + " gl " + u.getlads + " att " + att + " base " + u.bases);
                    break;
                }
                default:
            }
        }
        expectClean(cnt);
    }

    // ---- mob knockback

    @Test
    void mobKnockback() {
        List<String> L = res("mob.txt");
        int n = 0, bad = 0, i = 0;
        while (i < L.size()) {
            if (!L.get(i).equals("CASE")) { i++; continue; }
            i++;
            int nf = Integer.parseInt(L.get(i++).split(" ")[1]);
            int[][] rows = new int[nf][];
            for (int q = 0; q < nf; q++) {
                String[] t = L.get(i++).split(" ");
                rows[q] = new int[]{q + 1, Integer.parseInt(t[1]), Integer.parseInt(t[2]), Integer.parseInt(t[3]), Integer.parseInt(t[4]),
                        Integer.parseInt(t[5]) + 1, Integer.parseInt(t[6]) + 1, 0, 0, 0, 0, 0, 0};
            }
            VecSpace sp = new VecSpace(rows, new int[0][], null, null, new VecSpace.FieldAttr());
            VecSpace.Fh[] f = new VecSpace.Fh[nf];
            for (int q = 0; q < nf; q++) f[q] = sp.getFoothold(q + 1);
            String[] in = L.get(i++).split(" ");
            String[] out = L.get(i++).split(" ");
            int ne = Integer.parseInt(L.get(i++).split(" ")[1]);
            List<String> ev = new ArrayList<>();
            for (int k = 0; k < ne; k++) ev.add(L.get(i++));
            int fi = Integer.parseInt(in[1]);
            VecCtrlMob m = new VecCtrlMob(sp);
            List<String> got = new ArrayList<>();
            m.sink = new VecCtrlMob.Sink() {
                public void attach(VecSpace.Fh x, int dt) {
                    int ix = -1;
                    for (int k = 0; k < nf; k++) if (f[k] == x) ix = k;
                    got.add("e att " + ix + " " + dt);
                }
                public void path(int dt) { got.add("e path " + dt); }
                public void action(int a) { got.add("e act " + a); }
            };
            m.pfh = fi >= 0 ? f[fi] : null;
            m.rpPos = Double.parseDouble(in[2]);
            m.rpV = Double.parseDouble(in[3]);
            m.ability = Integer.parseInt(in[4]);
            m.shoe.mass = Double.parseDouble(in[5]);
            m.apX = Double.parseDouble(in[6]); m.apY = Double.parseDouble(in[7]);
            m.apVx = Double.parseDouble(in[8]); m.apVy = Double.parseDouble(in[9]);
            m.knockback(Integer.parseInt(in[10]), Integer.parseInt(in[11]), Integer.parseInt(in[12]),
                    Integer.parseInt(in[13]), Integer.parseInt(in[14]));
            int gi = -1;
            for (int k = 0; k < nf; k++) if (f[k] == m.pfh) gi = k;
            boolean ok = gi == Integer.parseInt(out[1]) && ev.equals(got)
                    && eq(m.rpPos, Double.parseDouble(out[2])) && eq(m.rpV, Double.parseDouble(out[3]))
                    && eq(m.apX, Double.parseDouble(out[4])) && eq(m.apY, Double.parseDouble(out[5]))
                    && eq(m.apVx, Double.parseDouble(out[6])) && eq(m.apVy, Double.parseDouble(out[7]));
            n++;
            if (!ok) {
                bad++;
                if (bad <= 5) {
                    System.out.println("MISMATCH case " + n + " fh=" + gi + " pos=" + m.rpPos + " v=" + m.rpV + " ax=" + m.apX
                            + " ay=" + m.apY + " avx=" + m.apVx + " avy=" + m.apVy);
                    System.out.println("  want " + String.join(" ", out));
                    System.out.println("  ev want " + ev.size() + " got " + got.size() + (ev.equals(got) ? "" : " DIFF"));
                }
            }
        }
        assertEquals(0, bad, "mismatching knockback cases of " + n);
    }

    // ---- physical space

    @Test
    void space() {
        Map<String, int[]> cnt = new TreeMap<>();
        for (int mid : new int[]{100000000, 101000000, 105040300, 925040000}) {
            java.io.File w = WZFiles.MAP.getFile().resolve("Map/Map" + mid / 100000000 + "/" + String.format("%09d", mid) + ".img.xml").toFile();
            VecSpace sp = VecSpaceLoader.load(w, null);
            for (String line : res("space_" + mid + ".csv")) {
                if (line.isBlank()) continue;
                String[] p = line.split("\\|", -1);
                String[] in = p[0].replaceAll(",$", "").split(","), ex = p[1].replaceAll("^,", "").split(",", -1);
                String op = in[0];
                int[] v = new int[in.length - 2];
                for (int i = 2; i < in.length; i++) if (!in[i].isEmpty()) v[i - 2] = Integer.parseInt(in[i]);
                String got;
                switch (op) {
                    case "under" -> { int[] cy = {0}; var fh = sp.getFootholdUnderneath(v[0], v[1], cy, v[2], v[3]); got = (fh == null ? 0 : fh.sn) + "," + (fh == null ? "" : cy[0]); }
                    case "above" -> { int[] cy = {0}; var fh = sp.getFootholdAbove(v[0], v[1], cy, v[2]); got = (fh == null ? 0 : fh.sn) + "," + (fh == null ? "" : cy[0]); }
                    case "closest" -> { var fh = sp.getFootholdClosest(v[0], v[1]); got = "" + (fh == null ? 0 : fh.sn); }
                    case "range" -> { StringBuilder sb = new StringBuilder(); for (int y : sp.getFootholdRange(v[0], v[1], v[2])) sb.append(sb.length() > 0 ? ";" : "").append(y); got = sb.toString(); }
                    case "ladder" -> { var l = sp.getLadderOrRope(v[0], v[1], v[2], v[3]); got = "" + (l == null ? 0 : l.sn); }
                    case "cgt" -> { int[] x = {v[2]}, y = {v[3]}; boolean ok = sp.canGoThrough(v[0], v[1], x, y, v[4]); got = (ok ? 1 : 0) + "," + x[0] + "," + y[0]; }
                    case "blocked" -> got = VecSpace.isBlockedArea(sp.getFoothold(v[0]), sp.getFoothold(v[1]), v[2], v[3]) ? "1" : "0";
                    default -> throw new IllegalStateException(op);
                }
                String exp = String.join(",", ex);
                int[] c = cnt.computeIfAbsent(op, o -> new int[2]);
                c[0]++;
                if (!got.equals(exp)) {
                    if (op.equals("range") && sorted(got).equals(sorted(exp))) {
                        cnt.computeIfAbsent("range-order-only", o -> new int[2]);
                    } else {
                        c[1]++;
                        if (c[1] <= 3) System.out.println("MISMATCH " + mid + " " + line + " got=" + got);
                    }
                }
            }
        }
        expectClean(cnt);
    }

    private static String sorted(String s) { String[] t = s.split(";"); Arrays.sort(t); return String.join(";", t); }
}
