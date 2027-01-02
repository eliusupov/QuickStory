package server.partyquest;

import org.junit.jupiter.api.Test;
import provider.Data;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrbisPqRewardTest {
    /** Owner: scrolls the likeliest, then weapons (50 over 60 over 70), then the pink cape at 2%; one prize likelier than two. */
    @Test
    void rollsInTheOwnersOrder() {
        Random rnd = new Random(1);
        int n = 300_000, two = 0, cape = 0, rolls = 0, s60 = 0, s30 = 0;
        int[] tier = new int[3];
        for (int i = 0; i < n; i++) {
            List<Integer> got = OrbisPqReward.roll(rnd);
            two += got.size() == 2 ? 1 : 0;
            assertTrue(got.stream().filter(id -> id == OrbisPqReward.PINK_CAPE).count() <= 1, "two capes");
            cape += got.contains(OrbisPqReward.PINK_CAPE) ? 1 : 0;
            for (int id : got) {
                rolls++;
                if (id / 10_000 == 204) {
                    int first = id % 100;
                    s60 += first == 1 ? 1 : 0;
                    s30 += first != 1 ? 1 : 0;
                } else if (id != OrbisPqReward.PINK_CAPE) {
                    tier[tierOf(id)]++;
                }
            }
        }
        assertEquals(0.30, two / (double) n, 0.005);
        assertEquals(0.02, cape / (double) n, 0.001);
        assertEquals(0.40, s60 / (double) rolls, 0.005);
        assertEquals(0.265, s30 / (double) rolls, 0.005);
        assertTrue(s60 + s30 > tier[0] + tier[1] + tier[2] && tier[0] > tier[1] && tier[1] > tier[2] && tier[2] > cape, "order");
    }

    private static int tierOf(int id) {
        for (int t = 0; t < 3; t++) {
            for (int[] type : OrbisPqReward.WEAPONS[t]) {
                for (int w : type) {
                    if (w == id) {
                        return t;
                    }
                }
            }
        }
        throw new AssertionError("not in the pool: " + id);
    }

    /** The ids against the client data: scrolls by success and attack, weapons by level and never a bound or quest one. */
    @Test
    void theIdsAreWhatTheClientDataSays() {
        Data scrolls = DataProviderFactory.getDataProvider(WZFiles.ITEM).getData("Consume/0204.img");
        for (int type : LudiPqReward.WEAPONS) {
            for (int[] s : new int[][]{{LudiPqReward.scroll(type), 60, 2}, {OrbisPqReward.scroll30(type), 30, 5}}) {
                String at = String.format("%08d/info/", s[0]);
                assertEquals(s[1], DataTool.getIntConvert(at + "success", scrolls, 0), "success of " + s[0]);
                assertEquals(s[2], Math.max(DataTool.getIntConvert(at + "incPAD", scrolls, 0), DataTool.getIntConvert(at + "incMAD", scrolls, 0)), "attack of " + s[0]);
            }
        }
        DataProvider chr = DataProviderFactory.getDataProvider(WZFiles.CHARACTER);
        for (int t = 0; t < 3; t++) {
            for (int[] type : OrbisPqReward.WEAPONS[t]) {
                for (int id : type) {
                    Data info = chr.getData(String.format("Weapon/%08d.img", id)).getChildByPath("info");
                    int level = DataTool.getIntConvert("reqLevel", info, 0), want = 50 + 10 * t;
                    assertTrue(level == want || (id / 10_000 == 137 || id / 10_000 == 138) && Math.abs(level - want) <= 5, id + " is level " + level);
                    assertEquals(0, DataTool.getIntConvert("tradeBlock", info, 0) + DataTool.getIntConvert("notSale", info, 0) + DataTool.getIntConvert("cash", info, 0), "bound " + id);
                }
            }
        }
        assertEquals(50, DataTool.getIntConvert("info/reqLevel", chr.getData("Cape/01102041.img"), 0));
    }

    @Test
    void minervaGivesItAndTheTowerTakesEveryoneFrom51() throws Exception {
        String minerva = Files.readString(Path.of("scripts", "npc", "2013002.js"));
        assertTrue(minerva.contains("Java.type('server.partyquest.OrbisPqReward').give(cm.getPlayer())"));
        assertFalse(minerva.contains("giveEventReward"));
        String pq = Files.readString(Path.of("scripts", "event", "OrbisPQ.js"));
        assertTrue(pq.contains("var minLevel = 51, maxLevel = 255;"));
        assertTrue(pq.contains("const maxLobbies = 6;"));
    }
}
