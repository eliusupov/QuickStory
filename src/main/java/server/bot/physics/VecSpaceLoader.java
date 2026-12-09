package server.bot.physics;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** Builds a VecSpace from a Map.wz xml export. */
public final class VecSpaceLoader {
    private VecSpaceLoader() { }

    /** Builds the space the way Load does from a Map.wz/Map/MapN/NNNNNNNNN.img.xml file (document order = enumeration order). */
    public static VecSpace load(File mapXml, VecSpace.Constants c) {
        try {
            Element root = parse(mapXml);
            VecSpace.Info info = new VecSpace.Info();
            List<int[]> fh = new ArrayList<>();
            List<int[]> lr = new ArrayList<>();
            for (Element top : children(root)) {
                switch (top.getAttribute("name")) {
                    case "info" -> {
                        for (Element e : children(top)) {
                            String v = e.getAttribute("value");
                            switch (e.getAttribute("name")) {
                                case "VRLimit" -> info.vrLimit = !v.isEmpty() && Integer.parseInt(v) != 0;
                                case "VRLeft" -> info.vrLeft = Integer.parseInt(v);
                                case "VRRight" -> info.vrRight = Integer.parseInt(v);
                                case "VRTop" -> info.vrTop = Integer.parseInt(v);
                                case "VRBottom" -> info.vrBottom = Integer.parseInt(v);
                                case "swim" -> info.swim = Integer.parseInt(v) != 0;
                                case "fly" -> info.fly = Integer.parseInt(v) != 0;
                                case "needSkillForFly" -> info.needSkillForFly = Integer.parseInt(v) != 0;
                                case "fs" -> info.fs = Double.parseDouble(v.replace(',', '.'));
                                default -> { }
                            }
                        }
                    }
                    case "foothold" -> {
                        for (Element g : children(top)) {
                            int page = Integer.parseInt(g.getAttribute("name"));
                            for (Element m : children(g)) {
                                int zm = Integer.parseInt(m.getAttribute("name"));
                                for (Element s : children(m)) {
                                    int[] r = new int[13];
                                    r[0] = Integer.parseInt(s.getAttribute("name"));
                                    r[7] = page;
                                    r[8] = zm;
                                    for (Element p : children(s)) {
                                        int v = Integer.parseInt(p.getAttribute("value"));
                                        switch (p.getAttribute("name")) {
                                            case "x1" -> r[1] = v;
                                            case "y1" -> r[2] = v;
                                            case "x2" -> r[3] = v;
                                            case "y2" -> r[4] = v;
                                            case "prev" -> r[5] = v;
                                            case "next" -> r[6] = v;
                                            case "drag" -> r[9] = v;
                                            case "force" -> r[10] = v;
                                            case "forbidFallDown" -> r[11] = v;
                                            case "cantThrough" -> r[12] = v;
                                            default -> { }
                                        }
                                    }
                                    fh.add(r);
                                }
                            }
                        }
                    }
                    case "ladderRope" -> {
                        int n = 0;
                        for (Element s : children(top)) n = Math.max(n, Integer.parseInt(s.getAttribute("name")));
                        int[][] rows = new int[n][6];
                        for (Element s : children(top)) {
                            int[] r = rows[Integer.parseInt(s.getAttribute("name")) - 1];
                            for (Element p : children(s)) {
                                int v = Integer.parseInt(p.getAttribute("value"));
                                switch (p.getAttribute("name")) {
                                    case "l" -> r[0] = v;
                                    case "uf" -> r[1] = v;
                                    case "x" -> r[2] = v;
                                    case "y1" -> r[3] = v;
                                    case "y2" -> r[4] = v;
                                    case "page" -> r[5] = v;
                                    default -> { }
                                }
                            }
                        }
                        lr.addAll(Arrays.asList(rows));
                    }
                    default -> { }
                }
            }
            return new VecSpace(fh.toArray(new int[0][]), lr.toArray(new int[0][]), info, c, null);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    static Element parse(File f) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getDocumentElement();
    }

    static List<Element> children(Element e) {
        List<Element> out = new ArrayList<>();
        NodeList nl = e.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n instanceof Element el) out.add(el);
        }
        return out;
    }
}
