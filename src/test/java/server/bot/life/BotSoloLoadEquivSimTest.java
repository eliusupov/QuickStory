package server.bot.life;

import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.BotSim;

import client.Character;
import client.Client;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The training-map choice counts all channels in one pass and asks a mob's farm item once per choice, and still answers what the per-channel scan and the per-spawn ask answered. */
@Tag("sim")
class BotSoloLoadEquivSimTest {
    static final int HOME = 100000000, CHANNELS = 4;

    private static List<Integer> maps() {
        return new ArrayList<>(BotTravelMap.reach(HOME, true, true).keySet()).subList(0, 40);
    }

    /** The old BotSolo.load(ch): one scan of all bots per channel. */
    private static Map<Integer, Integer> oldLoad(BotSolo self, int ch, Map<Long, Long> full, Method slot) throws Exception {
        Map<Integer, Integer> out = new HashMap<>();
        for (Bot o : BotRoster.bots()) {
            Character c = o.bot;
            if (o.solo == self || c == null || c.getClient().getChannel() != ch) {
                continue;
            }
            int m = (int) slot.invoke(o.solo);
            if (m >= 0) {
                out.merge(m, 1, Integer::sum);
            }
            if (m != c.getMapId()) {
                out.merge(c.getMapId(), 1, Integer::sum);
            }
        }
        long now = BotClock.now();
        full.forEach((k, until) -> {
            if (until > now && k >> 32 == ch) {
                int m = (int) (long) k;
                if (m != self.map()) {
                    out.merge(m, BotZones.capOf(m), Math::max);
                }
            }
        });
        return out;
    }

    @Test
    @SuppressWarnings("unchecked")
    void onePassCountsEqualThePerChannelScan() throws Exception {
        List<Integer> maps = maps();
        Method slot = BotSolo.class.getDeclaredMethod("slot");
        slot.setAccessible(true);
        Field fullField = BotSolo.class.getDeclaredField("FULL");
        fullField.setAccessible(true);
        Map<Long, Long> full = (Map<Long, Long>) fullField.get(null);
        Client[] clients = new Client[CHANNELS + 1];
        for (int ch = 1; ch < CHANNELS; ch++) { // the last channel holds no bots
            clients[ch] = mock(Client.class, org.mockito.Mockito.withSettings().stubOnly().mockMaker(org.mockito.MockMakers.SUBCLASS));
            when(clients[ch].getChannel()).thenReturn(ch);
        }
        Random r = new Random(9);
        List<Bot> bots = new ArrayList<>();
        List<Character> chars = new ArrayList<>();
        int[][] at = new int[60][1];
        try {
            for (int i = 0; i < 60; i++) {
                Bot b = new Bot();
                int id = 910_000 + i, k = i;
                Character c = mock(Character.class, org.mockito.Mockito.withSettings().stubOnly().mockMaker(org.mockito.MockMakers.SUBCLASS));
                when(c.getId()).thenReturn(id);
                when(c.getClient()).thenReturn(clients[1 + i % (CHANNELS - 1)]);
                when(c.getMapId()).thenAnswer(x -> at[k][0]);
                b.bot = c;
                BotRoster.BOTS.put(id, b);
                bots.add(b);
                chars.add(c);
            }
            for (int round = 0; round < 200; round++) {
                full.clear();
                long now = BotClock.now();
                for (int j = r.nextInt(6); j > 0; j--) {
                    full.put((long) (1 + r.nextInt(CHANNELS)) << 32 | maps.get(r.nextInt(maps.size())), now + (r.nextBoolean() ? 3_600_000 : -3_600_000));
                }
                for (int i = 0; i < bots.size(); i++) {
                    Bot b = bots.get(i);
                    at[i][0] = maps.get(r.nextInt(maps.size()));
                    b.bot = r.nextInt(15) == 0 ? null : chars.get(i); // a bot logging out
                    BotSim.setField(b.solo, "choice", r.nextInt(3) == 0 ? -1 : maps.get(r.nextInt(maps.size())));
                    BotSim.setField(b.solo, "claim", r.nextInt(3) == 0 ? maps.get(r.nextInt(maps.size())) : -1);
                    b.solo.off = r.nextInt(8) == 0;
                }
                BotSolo self = bots.get(r.nextInt(bots.size())).solo;
                Map<Long, Long> before = new HashMap<>(full);
                List<Map<Integer, Integer>> want = new ArrayList<>();
                for (int ch = 1; ch <= CHANNELS; ch++) {
                    want.add(oldLoad(self, ch, before, slot));
                }
                Map<Integer, Map<Integer, Integer>> got = self.loads();
                for (int ch = 1; ch <= CHANNELS; ch++) {
                    assertEquals(want.get(ch - 1), got.getOrDefault(ch, Map.of()), "round " + round + " channel " + ch);
                }
            }
        } finally {
            full.clear();
            for (int i = 0; i < 60; i++) {
                BotRoster.BOTS.remove(910_000 + i);
            }
        }
    }

    @Test
    void aMemoMarketTargetsWhatTheMarketTargets() {
        List<Integer> maps = maps();
        Random r = new Random(3);
        for (int round = 0; round < 20; round++) {
            long seed = r.nextLong();
            IntUnaryOperator need = mob -> Math.floorMod(Long.hashCode((seed ^ mob) * 0x9E3779B97F4A7C15L), 7) == 0 ? 2_040_000 + mob % 100 : 0;
            BotMapMarket.Market market = new BotMapMarket.Market(0.3, (m, mob) -> 0, need), once = market.memo();
            for (int m : maps) {
                assertEquals(BotMapMarket.target(m, market), BotMapMarket.target(m, once), "round " + round + " map " + m);
            }
        }
    }
}
