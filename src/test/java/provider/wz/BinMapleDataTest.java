package provider.wz;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import provider.Data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BinMapleDataTest {
    private static final Path WZ = Path.of("wz");
    private static final int PER_DIR = 20;

    @TempDir
    Path tmp;

    private static List<Path> xmls(Path dir) throws IOException {
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(p -> p.toString().endsWith(".xml")).sorted().toList();
        }
    }

    private static XMLDomMapleData parse(Path xml) throws IOException {
        try (var in = new java.io.FileInputStream(xml.toFile())) {
            return new XMLDomMapleData(in, xml.getParent());
        }
    }

    private BinMapleData roundTrip(Path xml, Data parsed) throws IOException {
        Path cache = tmp.resolve("c" + Math.abs(xml.toString().hashCode()) + ".bin");
        long size = Files.size(xml);
        long mtime = Files.getLastModifiedTime(xml).toMillis();
        BinMapleData.write(cache, parsed, size, mtime);
        BinMapleData bin = BinMapleData.read(cache, size, mtime);
        assertNotNull(bin, xml.toString());
        return bin;
    }

    private static int compare(Data a, Data b, String where) {
        assertEquals(a.getName(), b.getName(), where);
        assertEquals(a.getType(), b.getType(), where);
        Object x = a.getType() == null ? null : a.getData(); // XML getData throws on untyped nodes
        Object y = b.getData();
        assertEquals(x, y, where);
        if (x != null) {
            assertEquals(x.getClass(), y.getClass(), where);
        }
        List<Data> ca = a.getChildren();
        List<Data> cb = b.getChildren();
        assertEquals(ca.size(), cb.size(), where);
        int n = 1;
        for (int i = 0; i < ca.size(); i++) {
            String w = where + "/" + ca.get(i).getName();
            assertSame(b, cb.get(i).getParent(), w);
            String nm = cb.get(i).getName();
            Data viaPath = b.getChildByPath(nm);
            if (nm.isEmpty() || nm.contains("/")) {
                assertEquals(a.getChildByPath(nm) == null, viaPath == null, w);
                n += compare(ca.get(i), cb.get(i), w);
                continue;
            }
            assertNotNull(viaPath, w);
            Data x2 = a.getChildByPath(nm);
            assertEquals(x2.getData(), viaPath.getData(), w);
            assertEquals(x2.getChildren().size(), viaPath.getChildren().size(), w);
            n += compare(ca.get(i), cb.get(i), w);
        }
        return n;
    }

    @Test
    void everyWzDirectoryMatchesXml() throws IOException {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isDirectory(WZ));
        TreeMap<String, Integer> dirs = new TreeMap<>();
        long nodes = 0;
        List<Path> dirList;
        try (Stream<Path> s = Files.list(WZ)) {
            dirList = s.filter(Files::isDirectory).sorted().toList();
        }
        for (Path dir : dirList) {
            List<Path> all = xmls(dir);
            List<Path> pick = new ArrayList<>();
            int step = Math.max(1, all.size() / PER_DIR);
            for (int i = 0; i < all.size(); i += step) {
                pick.add(all.get(i));
            }
            if (dir.getFileName().toString().equals("Map.wz")) {
                all.stream().sorted(Comparator.comparingLong((Path p) -> p.toFile().length()).reversed())
                        .limit(5).forEach(p -> { if (!pick.contains(p)) pick.add(p); });
            }
            for (Path xml : pick) {
                XMLDomMapleData dom = parse(xml);
                nodes += compare(dom, roundTrip(xml, dom), xml.toString());
            }
            dirs.put(dir.getFileName().toString(), pick.size());
        }
        System.out.println("WZ-EQUIV images per dir " + dirs + " nodes=" + nodes);
        assertTrue(dirs.size() >= 10);
    }

    @Test
    void pathNavigationMatchesXml() throws IOException {
        Path xml = Path.of("wz/Map.wz/Map/Map1/100000000.img.xml");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(xml));
        XMLDomMapleData dom = parse(xml);
        BinMapleData bin = roundTrip(xml, dom);
        for (String p : new String[]{"info", "info/town", "info/nope", "nope/x", "foothold", "", "info/", "info//town", "a/../info"}) {
            Data a = dom.getChildByPath(p);
            Data b = bin.getChildByPath(p);
            assertEquals(a == null, b == null, p);
            if (a != null) {
                assertEquals(a.getName(), b.getName(), p);
                assertEquals(a.getData(), b.getData(), p);
            }
        }
        Data a = dom.getChildByPath("info/town");
        Data b = bin.getChildByPath("info/town");
        assertEquals(a.getChildByPath("../bgm").getData(), b.getChildByPath("../bgm").getData());
        assertEquals(a.getChildByPath("../../info/bgm").getData(), b.getChildByPath("../../info/bgm").getData());
        assertNull(bin.getParent());
        assertEquals("info", ((Data) b.getParent()).getName());
    }

    @Test
    void staleAndCorruptCacheFallBackToXml() throws IOException {
        Path root = tmp.resolve("Test.wz");
        Files.createDirectories(root);
        Path xml = root.resolve("a.img.xml");
        Files.writeString(xml, "<imgdir name=\"a.img\"><int name=\"v\" value=\"1\"/></imgdir>");
        XMLWZFile wz = new XMLWZFile(root);
        Path cache = BinMapleData.cacheFile(xml);
        try {
            assertInstanceOf(XMLDomMapleData.class, wz.getData("a.img"));
            assertTrue(Files.exists(cache));
            Data hit = wz.getData("a.img");
            assertInstanceOf(BinMapleData.class, hit);
            assertEquals(1, hit.getChildByPath("v").getData());

            Files.writeString(xml, "<imgdir name=\"a.img\"><int name=\"v\" value=\"22\"/></imgdir>");
            Data fresh = wz.getData("a.img");
            assertInstanceOf(XMLDomMapleData.class, fresh);
            assertEquals(22, fresh.getChildByPath("v").getData());
            assertInstanceOf(BinMapleData.class, wz.getData("a.img"));

            Files.setLastModifiedTime(xml, FileTime.fromMillis(Files.getLastModifiedTime(xml).toMillis() + 5000));
            assertInstanceOf(XMLDomMapleData.class, wz.getData("a.img"));
            assertInstanceOf(BinMapleData.class, wz.getData("a.img"));

            byte[] bytes = Files.readAllBytes(cache);
            Files.write(cache, java.util.Arrays.copyOf(bytes, bytes.length - 9));
            assertEquals(22, wz.getData("a.img").getChildByPath("v").getData());
            assertInstanceOf(BinMapleData.class, wz.getData("a.img"));

            Files.write(cache, new byte[]{1, 2, 3});
            assertEquals(22, wz.getData("a.img").getChildByPath("v").getData());
            bytes = Files.readAllBytes(cache);
            bytes[bytes.length / 2] ^= 0x7f;
            Files.write(cache, bytes);
            assertEquals(22, wz.getData("a.img").getChildByPath("v").getData());
        } finally {
            Files.deleteIfExists(cache);
        }
    }
}
