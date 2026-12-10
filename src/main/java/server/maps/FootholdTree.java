/*
	This file is part of the OdinMS Maple Story Server
    Copyright (C) 2008 Patrick Huy <patrick.huy@frz.cc>
		       Matthias Butz <matze@odinms.de>
		       Jan Christian Meyer <vimes@odinms.de>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as
    published by the Free Software Foundation version 3 as published by
    the Free Software Foundation. You may not use, modify or distribute
    this program under any other version of the GNU Affero General Public
    License.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/
package server.maps;

import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * @author Matze
 */
public class FootholdTree {
    private FootholdTree nw = null;
    private FootholdTree ne = null;
    private FootholdTree sw = null;
    private FootholdTree se = null;
    private final List<Foothold> footholds = new ArrayList<>();
    private volatile Slabs slabs; // `footholds` by x, rebuilt when its size changes
    private final Point p1;
    private final Point p2;
    private final Point center;
    private int depth = 0;
    private static final int maxDepth = 8;
    private int maxDropX;
    private int minDropX;

    public FootholdTree(Point p1, Point p2) {
        this.p1 = p1;
        this.p2 = p2;
        center = new Point((p2.x - p1.x) / 2, (p2.y - p1.y) / 2);
    }

    public FootholdTree(Point p1, Point p2, int depth) {
        this.p1 = p1;
        this.p2 = p2;
        this.depth = depth;
        center = new Point((p2.x - p1.x) / 2, (p2.y - p1.y) / 2);
    }

    public void insert(Foothold f) {
        if (depth == 0) {
            if (f.getX1() > maxDropX) {
                maxDropX = f.getX1();
            }
            if (f.getX1() < minDropX) {
                minDropX = f.getX1();
            }
            if (f.getX2() > maxDropX) {
                maxDropX = f.getX2();
            }
            if (f.getX2() < minDropX) {
                minDropX = f.getX2();
            }
        }
        if (depth == maxDepth ||
                (f.getX1() >= p1.x && f.getX2() <= p2.x &&
                        f.getY1() >= p1.y && f.getY2() <= p2.y)) {
            footholds.add(f);
        } else {
            if (nw == null) {
                nw = new FootholdTree(p1, center, depth + 1);
                ne = new FootholdTree(new Point(center.x, p1.y), new Point(p2.x, center.y), depth + 1);
                sw = new FootholdTree(new Point(p1.x, center.y), new Point(center.x, p2.y), depth + 1);
                se = new FootholdTree(center, p2, depth + 1);
            }
            if (f.getX2() <= center.x && f.getY2() <= center.y) {
                nw.insert(f);
            } else if (f.getX1() > center.x && f.getY2() <= center.y) {
                ne.insert(f);
            } else if (f.getX2() <= center.x && f.getY1() > center.y) {
                sw.insert(f);
            } else {
                se.insert(f);
            }
        }
    }

    /** Per x slab (from[k] up to the next start): the indices, in list order, of the footholds spanning it. */
    private record Slabs(int size, int[] from, int[][] hits) {
    }

    private Slabs slabs() {
        int n = footholds.size();
        int[] x1 = new int[n], x2 = new int[n], at = new int[2 * n];
        for (int i = 0; i < n; i++) {
            x1[i] = footholds.get(i).getX1();
            x2[i] = footholds.get(i).getX2();
            at[2 * i] = x1[i];
            at[2 * i + 1] = x2[i] + 1; // a foothold spans x1..x2: it enters at x1 and leaves at x2 + 1
        }
        int[] from = Arrays.stream(at).sorted().distinct().toArray();
        int[][] hits = new int[from.length][];
        int[] buf = new int[n];
        for (int k = 0; k < from.length; k++) {
            int m = 0;
            for (int i = 0; i < n; i++) {
                if (x1[i] <= from[k] && x2[i] >= from[k]) {
                    buf[m++] = i;
                }
            }
            hits[k] = Arrays.copyOf(buf, m);
        }
        return new Slabs(n, from, hits);
    }

    private void collectXMatches(Point p, List<Foothold> list) {
        Slabs s = slabs;
        if (s == null || s.size() != footholds.size()) {
            s = slabs();
            slabs = s;
        }
        int k = Arrays.binarySearch(s.from(), p.x);
        if (k < -1) {
            k = -k - 2;
        }
        if (k >= 0) {
            for (int i : s.hits()[k]) {
                list.add(footholds.get(i));
            }
        }
        if (nw != null) {
            if (p.x <= center.x && p.y <= center.y) {
                nw.collectXMatches(p, list);
            } else if (p.x > center.x && p.y <= center.y) {
                ne.collectXMatches(p, list);
            } else if (p.x <= center.x && p.y > center.y) {
                sw.collectXMatches(p, list);
            } else {
                se.collectXMatches(p, list);
            }
        }
    }

    private Foothold findWallR(Point p1, Point p2) {
        Foothold ret;
        for (Foothold f : footholds) {
            if (f.isWall() && f.getX1() >= p1.x && f.getX1() <= p2.x &&
                    f.getY1() >= p1.y && f.getY2() <= p1.y) {
                return f;
            }
        }
        if (nw != null) {
            if (p1.x <= center.x && p1.y <= center.y) {
                ret = nw.findWallR(p1, p2);
                if (ret != null) {
                    return ret;
                }
            }
            if ((p1.x > center.x || p2.x > center.x) && p1.y <= center.y) {
                ret = ne.findWallR(p1, p2);
                if (ret != null) {
                    return ret;
                }
            }
            if (p1.x <= center.x && p1.y > center.y) {
                ret = sw.findWallR(p1, p2);
                if (ret != null) {
                    return ret;
                }
            }
            if ((p1.x > center.x || p2.x > center.x) && p1.y > center.y) {
                ret = se.findWallR(p1, p2);
                return ret;
            }
        }
        return null;
    }

    public Foothold findWall(Point p1, Point p2) {
        if (p1.y != p2.y) {
            throw new IllegalArgumentException();
        }
        return findWallR(p1, p2);
    }

    public Foothold findBelow(Point p) {
        List<Foothold> xMatches = new ArrayList<>();
        collectXMatches(p, xMatches);
        Collections.sort(xMatches);
        for (Foothold fh : xMatches) {
            if (!fh.isWall()) {
                if (fh.getY1() != fh.getY2()) {
                    int calcY;
                    double s1 = Math.abs(fh.getY2() - fh.getY1());
                    double s2 = Math.abs(fh.getX2() - fh.getX1());
                    double s4 = Math.abs(p.x - fh.getX1());
                    double alpha = Math.atan(s2 / s1);
                    double beta = Math.atan(s1 / s2);
                    double s5 = Math.cos(alpha) * (s4 / Math.cos(beta));
                    if (fh.getY2() < fh.getY1()) {
                        calcY = fh.getY1() - (int) s5;
                    } else {
                        calcY = fh.getY1() + (int) s5;
                    }
                    if (calcY >= p.y) {
                        return fh;
                    }
                } else {
                    if (fh.getY1() >= p.y) {
                        return fh;
                    }
                }
            }
        }
        return null;
    }

    public int getX1() {
        return p1.x;
    }

    public int getX2() {
        return p2.x;
    }

    public int getY1() {
        return p1.y;
    }

    public int getY2() {
        return p2.y;
    }

    public int getMaxDropX() {
        return maxDropX;
    }

    public int getMinDropX() {
        return minDropX;
    }
}
