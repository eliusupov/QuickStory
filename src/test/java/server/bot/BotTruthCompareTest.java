package server.bot;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import server.bot.fight.BotFight;
import server.bot.fight.BotHit;
import server.ItemInformationProvider;
import server.life.LifeFactory;
import server.life.Monster;
import tools.DatabaseConnection;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.sql.SQLException;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/** Prints the real client's numbers from logs/combat-truth.log next to the bot's formulas. Only prints. */
class BotTruthCompareTest {
    private static final int SAMPLES = 2000;

    private static String stats(List<Integer> v, int zeros) {
        if (v.isEmpty()) {
            return "n=0";
        }
        return String.format("n=%d min=%d max=%d mean=%.1f miss=%.1f%%", v.size(), v.stream().min(Integer::compare).get(),
                v.stream().max(Integer::compare).get(), v.stream().mapToInt(i -> i).average().orElse(0), 100.0 * zeros / (v.size() + zeros));
    }

    @Test
    void compare() throws IOException {
        Assumptions.assumeTrue(Files.exists(BotTruth.FILE));
        List<String[]> rows = new ArrayList<>();
        for (String l : Files.readAllLines(BotTruth.FILE)) {
            rows.add(l.split("\t", -1));
        }
        Random rnd = new Random(1);

        // dealt: per mob, truth hits vs bot rolls from the same player's stats and the truth's own top hit
        Map<String, List<String[]>> atk = new TreeMap<>();
        rows.stream().filter(r -> r.length > 11 && r[1].equals("ATK")).forEach(r -> atk.computeIfAbsent(r[9], k -> new ArrayList<>()).add(r));
        for (var e : atk.entrySet()) {
            List<Integer> hits = new ArrayList<>();
            int miss = 0, top = 0, acc = 0, str = 0, dex = 0, plvl = 0, mlvl = 0, wid = 0;
            for (String[] r : e.getValue()) {
                String[] st = r[11].split(","), ml = r[9].split(","), pl = r[3].split(",");
                str = Integer.parseInt(st[0]);
                dex = Integer.parseInt(st[1]);
                acc = Integer.parseInt(st[6]);
                mlvl = Integer.parseInt(ml[1]);
                plvl = Integer.parseInt(pl[0]);
                wid = Integer.parseInt(r[5]);
                for (String d : r[10].split(",")) {
                    if (d.isEmpty()) {
                        continue;
                    }
                    int v = Integer.parseInt(d.replace("c", ""));
                    if (v == 0) {
                        miss++;
                    } else {
                        hits.add(v);
                        top = Math.max(top, v);
                    }
                }
            }
            int mobId = Integer.parseInt(e.getKey().split(",")[0]);
            double mult = 4.0;
            try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
                // an uncaught static-init failure would poison ItemInformationProvider for the whole reused fork
                db.when(DatabaseConnection::getConnection).thenThrow(new SQLException("no database in tests"));
                mult = ItemInformationProvider.getInstance().getWeaponType(wid).getMaxDamageMultiplier();
            } catch (Throwable ignored) {
            }
            int min = BotFight.minDamage(top, mult, str, dex, BotFight.mastery(0)); // ponytail: truth log has no mastery level, no defense
            double chance = BotFight.hitChance(acc, BotFight.mob(mobId)[0], mlvl - plvl);
            List<Integer> bot = new ArrayList<>();
            int botMiss = 0;
            for (int i = 0; i < SAMPLES; i++) {
                if (rnd.nextDouble() < chance) {
                    bot.add(Math.max(1, min + (int) ((top - min) * rnd.nextDouble())));
                } else {
                    botMiss++;
                }
            }
            System.out.println("DEALT mob " + e.getKey() + "\n  truth " + stats(hits, miss) + "\n  bot   " + stats(bot, botMiss));
        }

        // taken: per mob, truth hurt lines vs BotHit's roll off the mob's own attack value
        Map<String, List<String[]>> hurt = new TreeMap<>();
        rows.stream().filter(r -> r.length > 7 && r[1].equals("HURT")).forEach(r -> hurt.computeIfAbsent(r[2], k -> new ArrayList<>()).add(r));
        for (var e : hurt.entrySet()) {
            List<Integer> hits = new ArrayList<>();
            int miss = 0, wdef = 0;
            for (String[] r : e.getValue()) {
                int v = Integer.parseInt(r[4]);
                wdef = Integer.parseInt(r[6].split(",")[1]);
                if (v <= 0) {
                    miss++;
                } else {
                    hits.add(v);
                }
            }
            String botLine;
            try (MockedStatic<DatabaseConnection> db = Mockito.mockStatic(DatabaseConnection.class)) {
                db.when(DatabaseConnection::getConnection).thenAnswer(i -> Mockito.mock(java.sql.Connection.class, Mockito.RETURNS_DEEP_STUBS)); // the mob tables load once for the whole fork
                int pa = LifeFactory.getMonster(Integer.parseInt(e.getKey())).getPADamage();
                BotHit.Hit h = new BotHit.Hit(-1, pa, false, 0);
                int plvl = Integer.parseInt(e.getValue().get(0)[6].split(",")[0]);
                int mlvl = LifeFactory.getMonster(Integer.parseInt(e.getKey())).getLevel();
                BotHit.Body self = new BotHit.Body(plvl, 100, 4, 4, 4, 4); // ponytail: the log has no stats, level only
                List<Integer> bot = new ArrayList<>();
                for (int i = 0; i < SAMPLES; i++) {
                    bot.add(h.damage(wdef, BotHit.standardPdd(100, plvl), mlvl, self, rnd));
                }
                botLine = stats(bot, 0);
            } catch (Throwable t) {
                botLine = "n/a (" + t + ")";
            }
            System.out.println("TAKEN mob " + e.getKey() + " wdef " + wdef + "\n  truth " + stats(hits, miss) + "\n  bot   " + botLine + " (bot never misses)");
        }

        // regen: truth only, the bot has no regen formula
        List<Integer> hp = new ArrayList<>(), mp = new ArrayList<>(), gap = new ArrayList<>();
        for (String[] r : rows) {
            if (r.length > 5 && r[1].equals("HEAL")) {
                hp.add(Integer.parseInt(r[2]));
                mp.add(Integer.parseInt(r[3]));
                if (Long.parseLong(r[4]) > 0) {
                    gap.add((int) Long.parseLong(r[4]));
                }
            }
        }
        System.out.println("REGEN hp " + stats(hp, 0) + "\n      mp " + stats(mp, 0) + "\n      interval ms " + stats(gap, 0) + "  (bot: none)");
    }

    @Test
    void truthCounts() throws IOException {
        Assumptions.assumeTrue(Files.exists(BotTruth.PACKETS) || Files.exists(BotTruth.FILE));
        Map<String, Integer> ops = new TreeMap<>(), from = new TreeMap<>();
        if (Files.exists(BotTruth.PACKETS)) {
            for (String l : Files.readAllLines(BotTruth.PACKETS)) {
                ops.merge(l.split("\t", -1)[1], 1, Integer::sum);
            }
        }
        if (Files.exists(BotTruth.FILE)) {
            for (String l : Files.readAllLines(BotTruth.FILE)) {
                String[] r = l.split("\t", -1);
                if (r.length > 3 && r[1].equals("HURT")) {
                    from.merge(r[3], 1, Integer::sum);
                }
            }
        }
        System.out.println("TRUTH opcodes " + ops + "\nTRUTH damagefrom " + from);
    }
}
