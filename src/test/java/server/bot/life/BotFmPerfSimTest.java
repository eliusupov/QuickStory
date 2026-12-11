package server.bot.life;

import client.Character;
import client.Job;
import client.inventory.InventoryType;
import client.inventory.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.BotSim;
import server.bot.shop.BotTrade;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the Free Market crowd costs a tick: residents holding an open stall in the rooms, residents loitering in the entrance. Prints us per bot-tick for each kind. */
@Tag("sim")
class BotFmPerfSimTest {
    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    @Test
    void smoke() throws Exception {
        double[] r = run(24, 600, 200);
        assertTrue(r[0] > 0);
    }

    public static void main(String[] a) throws Exception {
        init();
        double[] r = new BotFmPerfSimTest().run(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
        System.out.printf("RESULT stalled %.1f us/bot-tick, loitering %.1f us/bot-tick (%d stalls open of %d)%n", r[0], r[1], (int) r[2], (int) r[3]);
        System.exit(0);
    }

    /** {stalled us, loitering us, stalls open, stalled bots}; half the bots stall, half loiter. */
    double[] run(int n, int warm, int ticks) throws Exception {
        try (BotSim s = new BotSim(true, 910000001, new Point(0, 0), new Point(0, 0), Job.FIGHTER, 50)) {
            Random rnd = new Random(7);
            Bot.rng = new Random(7);
            List<Bot> stalled = new ArrayList<>(), loiter = new ArrayList<>();
            MapleMap entrance = s.mapOf(constants.id.MapId.FM_ENTRANCE);
            for (int i = 0; i < n; i++) {
                Bot b = i == 0 ? s.self : s.addBot(7000 + i, "F" + i, new Point(0, 0), Job.values()[0].equals(Job.BEGINNER) ? Job.FIGHTER : Job.FIGHTER, 40 + rnd.nextInt(50));
                b.leader = null;
                Character c = b.bot;
                c.setMapTransitionComplete();
                BotWorld.Res r = new BotWorld.Res(c.getId(), 1, c.getName(), c.getJob().getId());
                r.on = true;
                BotWorld.RES.put(r.charId, r);
                if (i % 2 == 0) {
                    c.getInventory(InventoryType.CASH).addItem(new Item(5140000, (short) 0, (short) 1));
                    for (int id : new int[]{2070005, 2070006, 2070007}) {
                        c.getInventory(InventoryType.USE).addItem(new Item(id, (short) 0, (short) 800));
                    }
                    c.gainMeso(5_000_000, false);
                    BotStall st = BotStall.claim(r, BotTrade.REAL, 1);
                    if (st == null) {
                        i++;
                        continue;
                    }
                    r.act = BotLife.Activity.FMSHOP;
                    r.actEnd = Long.MAX_VALUE;
                    r.townMap = st.room.getId();
                    s.warp(c, st.room, st.spot);
                    stalled.add(b);
                } else {
                    r.act = BotLife.Activity.TOWN;
                    r.actEnd = Long.MAX_VALUE;
                    r.townMap = entrance.getId();
                    s.warp(c, entrance, new Point(entrance.getRandomPlayerSpawnpoint().getPosition()));
                    loiter.add(b);
                }
            }
            List<Bot> all = new ArrayList<>(stalled);
            all.addAll(loiter);
            long[] ns = new long[2];
            for (int t = 0; t < warm + ticks; t++) {
                java.util.Map<MapleMap, List<Bot>> groups = new java.util.HashMap<>();
                for (Bot b : all) {
                    groups.computeIfAbsent(b.bot.getMap(), k -> new ArrayList<>()).add(b);
                }
                if (t == warm) {
                    System.out.println("MEASURE_START " + java.time.Instant.now());
                }
                for (int k = 0; k < 2; k++) {
                    for (Bot b : k == 0 ? stalled : loiter) {
                        BotRoster.GROUP.set(groups.get(b.bot.getMap()));
                        long t0 = System.nanoTime();
                        try {
                            BotSim.step(b);
                        } catch (Throwable e) {
                            s.tickErrors.add(e);
                        }
                        if (t >= warm) {
                            ns[k] += System.nanoTime() - t0;
                        }
                    }
                }
                BotRoster.GROUP.remove();
                for (Bot b : all) {
                    ((BotSim.CapClient) b.bot.getClient()).got.clear();
                }
                BotClock.advance(BotSim.STEP_MS);
            }
            long open = stalled.stream().filter(b -> b.bot.getPlayerShop() != null && b.bot.getPlayerShop().isOpen()).count();
            if (!s.tickErrors.isEmpty()) {
                s.tickErrors.get(0).printStackTrace(System.out);
            }
            return new double[]{ns[0] / 1000.0 / ticks / Math.max(1, stalled.size()), ns[1] / 1000.0 / ticks / Math.max(1, loiter.size()), open, stalled.size()};
        } finally {
            BotWorld.RES.clear();
        }
    }
}
