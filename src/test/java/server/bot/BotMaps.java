package server.bot;

import org.mockito.Mockito;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.maps.Foothold;
import server.maps.FootholdTree;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** A MapleMap stand-in that carries a real map's footholds (read from Map.wz the way MapFactory does) and no portals. */
public final class BotMaps {
    private BotMaps() {
    }

    /** Every foothold of the map's WZ data, walls included. */
    public static List<Foothold> all(int id) {
        Data src = img(id);
        List<Foothold> all = new ArrayList<>();
        for (Data root : src.getChildByPath("foothold")) {
            for (Data cat : root) {
                for (Data d : cat) {
                    Foothold f = new Foothold(new Point(DataTool.getInt(d.getChildByPath("x1")), DataTool.getInt(d.getChildByPath("y1"))),
                            new Point(DataTool.getInt(d.getChildByPath("x2")), DataTool.getInt(d.getChildByPath("y2"))), Integer.parseInt(d.getName()));
                    f.setPrev(DataTool.getInt(d.getChildByPath("prev")));
                    f.setNext(DataTool.getInt(d.getChildByPath("next")));
                    all.add(f);
                }
            }
        }
        return all;
    }

    /** Ropes and ladders as {x, y1, y2}. */
    public static List<int[]> ropes(int id) {
        List<int[]> out = new ArrayList<>();
        Data ropes = img(id).getChildByPath("ladderRope");
        if (ropes != null) {
            for (Data r : ropes) {
                out.add(new int[]{DataTool.getInt(r.getChildByPath("x")), DataTool.getInt(r.getChildByPath("y1")), DataTool.getInt(r.getChildByPath("y2"))});
            }
        }
        return out;
    }

    /** Where the map's portal of that name stands. */
    public static Point portal(int id, String name) {
        for (Data p : img(id).getChildByPath("portal")) {
            if (name.equals(DataTool.getString(p.getChildByPath("pn"), ""))) {
                return new Point(DataTool.getInt(p.getChildByPath("x")), DataTool.getInt(p.getChildByPath("y")));
            }
        }
        throw new IllegalStateException(name);
    }

    private static Data img(int id) {
        Data img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img");
        String link = DataTool.getString(img.getChildByPath("info/link"), "");
        return link.isEmpty() ? img : DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Map/Map" + Integer.parseInt(link) / 100000000 + "/" + String.format("%09d", Integer.parseInt(link)) + ".img");
    }

    public static MapleMap real(int id) {
        Data img = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Map/Map" + id / 100000000 + "/" + String.format("%09d", id) + ".img");
        String link = DataTool.getString(img.getChildByPath("info/link"), "");
        Data src = link.isEmpty() ? img : DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Map/Map" + Integer.parseInt(link) / 100000000 + "/" + String.format("%09d", Integer.parseInt(link)) + ".img");
        List<Foothold> all = new ArrayList<>();
        Point lo = new Point();
        Point hi = new Point();
        for (Data root : src.getChildByPath("foothold")) {
            for (Data cat : root) {
                for (Data d : cat) {
                    Foothold f = new Foothold(new Point(DataTool.getInt(d.getChildByPath("x1")), DataTool.getInt(d.getChildByPath("y1"))),
                            new Point(DataTool.getInt(d.getChildByPath("x2")), DataTool.getInt(d.getChildByPath("y2"))), Integer.parseInt(d.getName()));
                    f.setPrev(DataTool.getInt(d.getChildByPath("prev")));
                    f.setNext(DataTool.getInt(d.getChildByPath("next")));
                    lo.x = Math.min(lo.x, f.getX1());
                    hi.x = Math.max(hi.x, f.getX2());
                    lo.y = Math.min(lo.y, f.getY1());
                    hi.y = Math.max(hi.y, f.getY2());
                    all.add(f);
                }
            }
        }
        FootholdTree tree = new FootholdTree(lo, hi);
        all.forEach(tree::insert);
        MapleMap map = Mockito.mock(MapleMap.class);
        Mockito.when(map.getId()).thenReturn(id);
        Mockito.when(map.getFootholds()).thenReturn(tree);
        Mockito.when(map.getPortals()).thenReturn(List.of());
        return map;
    }
}
