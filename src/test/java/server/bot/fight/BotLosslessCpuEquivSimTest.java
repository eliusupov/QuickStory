package server.bot.fight;

import client.Character;
import client.Job;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.BotSim;
import server.bot.shop.BotPotion;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.IntPredicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lock-free damagedByOtherThan and the drink early-outs answer what the locked read and the full computation answered. */
@Tag("sim")
class BotLosslessCpuEquivSimTest {
    private static final int PIG = 4240000;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static boolean oldDamagedByOtherThan(Monster m, IntPredicate mine) {
        for (int id : m.damageTaken().keySet()) {
            if (!mine.test(id)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void damagedByOtherThanEqualsTheLockedKeySetRead() throws Exception {
        try (BotSim s = new BotSim(false, 100020000, new Point(250, 215), new Point(150, 215), Job.FIGHTER, 40)) {
            List<Character> players = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                Character p = s.player(100 + i, new Point(200 + i * 20, 215));
                org.mockito.Mockito.when(p.getClient().getPlayer()).thenReturn(p);
                players.add(p);
            }
            Random r = new Random(9);
            int trues = 0;
            for (int n = 0; n < 40; n++) {
                Monster m = s.mob(PIG, 100 + n * 20, 215);
                for (int round = 0; round < 12; round++) {
                    if (r.nextInt(3) > 0) {
                        m.damage(players.get(r.nextInt(players.size())), 1 + r.nextInt(5), true); // new and repeat attackers
                    }
                    Set<Integer> mine = new HashSet<>();
                    for (int i = 0; i < players.size(); i++) {
                        if (r.nextBoolean()) {
                            mine.add(100 + i);
                        }
                    }
                    IntPredicate p = mine::contains;
                    boolean want = oldDamagedByOtherThan(m, p);
                    trues += want ? 1 : 0;
                    assertEquals(want, m.damagedByOtherThan(p));
                    List<Integer> seen = new ArrayList<>();
                    m.damagedByOtherThan(id -> seen.add(id) | true); // everyone is mine: visits every attacker
                    assertEquals(m.damageTaken().keySet(), new HashSet<>(seen));
                    assertEquals(seen.size(), new HashSet<>(seen).size(), "no attacker twice");
                }
            }
            assertTrue(trues > 50, "the scenario must hit both answers: " + trues);
            assertEquals(false, s.mob(PIG, 40, 215).damagedByOtherThan(id -> false), "undamaged mob");
        }
    }

    @Test
    void nothingToDrinkAtFullHpAndMpWhateverMagicGuardAndTheHit() {
        Random r = new Random(4);
        for (int i = 0; i < 200_000; i++) {
            int job = new int[]{100, 200, 300, 400, 500, 0}[r.nextInt(6)] + r.nextInt(3) * 10;
            int maxHp = r.nextInt(30_000);
            int maxMp = r.nextInt(30_000);
            int hp = maxHp + (r.nextInt(4) == 0 ? r.nextInt(50) : 0);
            int mp = maxMp + (r.nextInt(4) == 0 ? r.nextInt(50) : 0);
            int castMp = r.nextInt(40_000) - 100;
            int hit = r.nextInt(200_000);
            Integer guard = r.nextBoolean() ? null : r.nextInt(101);
            BotPotion.Taken g = guard == null ? new BotPotion.Taken(hit, 0) : BotPotion.guarded(hit, guard, mp);
            assertTrue(hp >= BotPotion.hpLine(job, maxHp, g.hp()) && mp >= Math.min(maxMp, BotPotion.mpLine(castMp, maxMp) + g.mp()),
                    "job " + job + " hp " + hp + "/" + maxHp + " mp " + mp + "/" + maxMp + " cast " + castMp + " hit " + hit + " guard " + guard);
        }
    }

    @Test
    void anAttackOfZeroIgnoresTheDefense() {
        Random r = new Random(6);
        BotHit.Body body = new BotHit.Body(50, 110, 60, 20, 4, 20);
        for (int i = 0; i < 20_000; i++) {
            int def = r.nextInt(2000) - 100;
            int pdd = r.nextInt(100);
            int lvl = 1 + r.nextInt(120);
            boolean magic = r.nextBoolean();
            assertEquals(BotPotion.reduced(0, 0, pdd, lvl, body, magic), BotPotion.reduced(0, def, pdd, lvl, body, magic));
            assertEquals(0, BotPotion.reduced(-r.nextInt(5), def, pdd, lvl, body, magic));
        }
    }
}
