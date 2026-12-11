package provider.wz;

import provider.Data;
import provider.DataEntity;

import java.awt.Point;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Immutable binary snapshot of an XMLDomMapleData tree; see XMLWZFile.getData. */
public final class BinMapleData implements Data {
    private static final int MAGIC = 0x57435A31;
    private static final int VERSION = 1;
    private static final int END = 0x454E4421;
    private static final int UNKNOWN = 255; // element names XMLDomMapleData has no type for ("extended")

    private static final DataType[] TYPES = {
            DataType.PROPERTY, DataType.CANVAS, DataType.CONVEX, DataType.SOUND, DataType.UOL, DataType.DOUBLE,
            DataType.FLOAT, DataType.INT, DataType.SHORT, DataType.STRING, DataType.VECTOR, DataType.IMG_0x00};

    private static final BinMapleData[] NO_CHILDREN = new BinMapleData[0];

    private final String name;
    private final DataType type;
    private final Object value; // Point is kept as int[2] and copied out
    private final BinMapleData[] children;
    private BinMapleData parent;

    private BinMapleData(String name, DataType type, Object value, int childCount) {
        this.name = name;
        this.type = type;
        this.value = value;
        this.children = childCount == 0 ? NO_CHILDREN : new BinMapleData[childCount];
    }

    @Override
    public Data getChildByPath(String path) {
        String[] segments = path.split("/");
        if (segments[0].equals("..")) {
            return ((Data) getParent()).getChildByPath(path.substring(path.indexOf("/") + 1));
        }

        BinMapleData cur = this;
        for (String s : segments) {
            BinMapleData found = null;
            for (BinMapleData c : cur.children) {
                if (c.name.equals(s)) {
                    found = c;
                    break;
                }
            }
            if (found == null) {
                return null;
            }
            cur = found;
        }
        return cur;
    }

    @Override
    public List<Data> getChildren() {
        return new ArrayList<>(Arrays.asList(children));
    }

    @Override
    public Object getData() {
        if (value instanceof int[] xy) {
            return new Point(xy[0], xy[1]);
        }
        return value;
    }

    @Override
    public DataType getType() {
        return type;
    }

    @Override
    public DataEntity getParent() {
        return parent;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public Iterator<Data> iterator() {
        return getChildren().iterator();
    }

    static Path cacheFile(Path xml) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-1")
                    .digest(xml.toAbsolutePath().normalize().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return Path.of(System.getProperty("java.io.tmpdir"), "cosmic-wzcache", java.util.HexFormat.of().formatHex(h) + ".bin");
        } catch (Exception e) {
            return null;
        }
    }

    /** Returns null when the cache file is missing, stale or unreadable. */
    static BinMapleData read(Path cache, long size, long mtime) {
        try (InputStream raw = Files.newInputStream(cache)) {
            long fileSize = Files.size(cache);
            DataInputStream in = new DataInputStream(new BufferedInputStream(raw, 1 << 16));
            if (in.readInt() != MAGIC || in.readInt() != VERSION || in.readLong() != size || in.readLong() != mtime) {
                return null;
            }
            int n = in.readInt();
            if (n < 0 || n > fileSize) {
                return null;
            }
            String[] strings = new String[n];
            for (int i = 0; i < n; i++) {
                strings[i] = in.readUTF();
            }
            BinMapleData root = readNode(in, strings, null, fileSize);
            if (in.readInt() != END || in.read() != -1) {
                return null;
            }
            return root;
        } catch (Exception e) {
            return null;
        }
    }

    private static BinMapleData readNode(DataInputStream in, String[] strings, BinMapleData parent, long limit) throws IOException {
        String name = strings[in.readInt()];
        int code = in.readUnsignedByte();
        DataType type = code == UNKNOWN ? null : TYPES[code];
        Object value = type == null ? null : switch (type) {
            case DOUBLE -> in.readDouble();
            case FLOAT -> in.readFloat();
            case INT -> in.readInt();
            case SHORT -> in.readShort();
            case STRING, UOL -> strings[in.readInt()];
            case VECTOR -> new int[]{in.readInt(), in.readInt()};
            default -> null;
        };
        int count = in.readInt();
        if (count < 0 || count > limit) {
            throw new IOException("bad child count");
        }
        BinMapleData node = new BinMapleData(name, type, value, count);
        node.parent = parent;
        for (int i = 0; i < count; i++) {
            node.children[i] = readNode(in, strings, node, limit);
        }
        return node;
    }

    /** Snapshots tree to cache via temp file and atomic move; errors are ignored. */
    static void write(Path cache, Data tree, long size, long mtime) {
        Path tmp = null;
        try {
            Files.createDirectories(cache.getParent());
            Map<String, Integer> index = new HashMap<>();
            List<String> strings = new ArrayList<>();
            ByteArrayOutputStream body = new ByteArrayOutputStream(1 << 16);
            DataOutputStream out = new DataOutputStream(body);
            writeNode(out, tree, index, strings);
            out.writeInt(END);
            out.flush();

            tmp = Files.createTempFile(cache.getParent(), "wz", ".tmp");
            try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(tmp), 1 << 16)) {
                DataOutputStream head = new DataOutputStream(os);
                head.writeInt(MAGIC);
                head.writeInt(VERSION);
                head.writeLong(size);
                head.writeLong(mtime);
                head.writeInt(strings.size());
                for (String s : strings) {
                    head.writeUTF(s);
                }
                body.writeTo(head);
                head.flush();
            }
            Files.move(tmp, cache, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            // another fork may have won the race, or the cache is unusable; XML stays the source
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static int intern(String s, Map<String, Integer> index, List<String> strings) {
        Integer i = index.get(s);
        if (i == null) {
            i = strings.size();
            index.put(s, i);
            strings.add(s);
        }
        return i;
    }

    private static void writeNode(DataOutputStream out, Data d, Map<String, Integer> index, List<String> strings) throws IOException {
        DataType type = d.getType();
        int code = type == null ? UNKNOWN : Arrays.asList(TYPES).indexOf(type);
        if (code < 0) {
            throw new IOException("unsupported type " + type);
        }
        out.writeInt(intern(d.getName(), index, strings));
        out.writeByte(code);
        Object v = type == null ? null : d.getData();
        switch (type == null ? DataType.NONE : type) {
            case DOUBLE -> out.writeDouble((Double) v);
            case FLOAT -> out.writeFloat((Float) v);
            case INT -> out.writeInt((Integer) v);
            case SHORT -> out.writeShort((Short) v);
            case STRING, UOL -> out.writeInt(intern((String) v, index, strings));
            case VECTOR -> {
                Point p = (Point) v;
                out.writeInt(p.x);
                out.writeInt(p.y);
            }
            default -> {
            }
        }
        List<Data> kids = d.getChildren();
        out.writeInt(kids.size());
        for (Data k : kids) {
            writeNode(out, k, index, strings);
        }
    }
}
