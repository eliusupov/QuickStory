package server.maps;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MobDensityTest {
    @Test
    void densityScalesTheCapButNeverEmptiesAMap() {
        assertEquals(64, MapleMap.mobCap(64, 1.0, 1.0));
        assertEquals(48, MapleMap.mobCap(64, 1.0, 0.75));
        assertEquals(1, MapleMap.mobCap(1, 0.75, 0.1));
        assertEquals(0, MapleMap.mobCap(0, 1.0, 0.75));
        assertEquals(10, MapleMap.mobCap(10, 1.0, 2.0));
    }

    @Test
    void theConfigValueIsRead() throws Exception {
        String line = Files.readAllLines(Path.of("config.yaml")).stream().filter(l -> l.trim().startsWith("MOB_DENSITY:")).findFirst().orElseThrow();
        assertEquals(Double.parseDouble(line.split(":")[1].split("#")[0].trim()), config.YamlConfig.config.server.MOB_DENSITY);
        assertTrue(config.YamlConfig.config.server.MOB_DENSITY > 0);
    }
}
