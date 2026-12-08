package testutil;

import provider.Data;
import provider.DataDirectoryEntry;
import provider.DataProvider;
import provider.wz.WZFiles;
import provider.wz.XMLWZFile;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-JVM parse-once view of the WZ XML tree. {@code XMLWZFile.getData} re-parses the image on
 * every call; the parsed DOM is read-only, so tests share it.
 */
public final class Wz {

    private static final Map<Path, DataProvider> PROVIDERS = new ConcurrentHashMap<>();

    private Wz() {
    }

    public static DataProvider provider(WZFiles file) {
        return provider(file.getFile());
    }

    public static DataProvider provider(Path dir) {
        return PROVIDERS.computeIfAbsent(dir.toAbsolutePath().normalize(), p -> new Cached(new XMLWZFile(dir)));
    }

    private record Cached(DataProvider src, Map<String, Data> images) implements DataProvider {
        Cached(DataProvider src) {
            this(src, new ConcurrentHashMap<>());
        }

        @Override
        public Data getData(String path) {
            Data d = images.get(path);
            if (d == null) {
                d = src.getData(path);
                if (d != null) {
                    images.put(path, d);
                }
            }
            return d;
        }

        @Override
        public DataDirectoryEntry getRoot() {
            return src.getRoot();
        }
    }
}
