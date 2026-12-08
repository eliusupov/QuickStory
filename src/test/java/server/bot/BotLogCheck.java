package server.bot;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Reads the [bot] lines of a live server log (default logs/cosmic-log.log, or -Dbot.log=path) and flags what the sim eval flags:
 * idle gaps while fighting, facing flip-flops, target flip-flops, unroutable targets, chat with banned words / too long / admitting a bot.
 * Run: ./mvnw -o test -Dtest=BotLogCheck -Dsurefire.excludedGroups= -Dgroups=eval ; the list goes to the console and target/bot-logcheck.md.
 */
@Tag("eval")
class BotLogCheck {
    static final int FIGHT_GAP_MS = 6000;     // fighting logs a swing every second or so; this long with none is a visible freeze
    static final int FLIP_WINDOW_MS = 3000;   // 4 facing reversals inside this = flip-flop
    static final int TARGET_FLIP_MS = 5000;   // mob A -> B -> A inside this = target flip-flop
    static final Pattern LINE = Pattern.compile("^(\\d\\d):(\\d\\d):(\\d\\d)\\.(\\d{3}) .*? - (?:\\[[^\\]]+\\] )?\\[bot\\] ([\\w-]+): (.*)$");
    static final Pattern TARGET = Pattern.compile("^mob \\d+ oid (\\d+) at ");

    record Ev(long t, String topic, String msg) {
        String at() {
            long s = t / 1000 % 86400;
            return String.format("%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
        }
    }

    static List<String> analyze(List<String> logLines) {
        List<Ev> evs = new ArrayList<>();
        long day = 0;
        long prev = -1;
        List<String> out = new ArrayList<>();
        for (String l : logLines) {
            if (l.contains("Bot tick failed")) {
                out.add("bot tick threw: " + l);
            }
            Matcher m = LINE.matcher(l);
            if (!m.matches()) {
                continue;
            }
            long t = ((Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 60 + Long.parseLong(m.group(3))) * 1000 + Long.parseLong(m.group(4));
            if (prev > t + 3_600_000) {
                day += 86_400_000;
            }
            prev = t;
            evs.add(new Ev(t + day, m.group(5), m.group(6)));
        }
        String mode = "";
        long modeAt = 0, lastSwing = 0;
        List<Ev> flips = new ArrayList<>(); // swings that reversed facing
        String facing = "";
        List<Ev> targets = new ArrayList<>();
        for (Ev e : evs) {
            if (mode.equals("fight") && lastSwing > 0 && e.t() - lastSwing > FIGHT_GAP_MS && !e.topic().equals("chat") && !e.msg().startsWith("loot")) {
                out.add(e.at() + " idle gap: no swing for " + (e.t() - lastSwing) / 1000 + " s while fighting (next: " + e.topic() + ": " + e.msg() + ")");
                lastSwing = e.t();
            }
            switch (e.topic()) {
                case "mode" -> {
                    mode = e.msg();
                    modeAt = e.t();
                    lastSwing = mode.equals("fight") ? e.t() : 0;
                }
                case "skill" -> {
                    lastSwing = e.t();
                    String f = e.msg().contains("facing left") ? "left" : e.msg().contains("facing right") ? "right" : "";
                    if (!f.isEmpty() && !facing.isEmpty() && !f.equals(facing)) {
                        flips.add(e);
                        while (flips.get(0).t() < e.t() - FLIP_WINDOW_MS) {
                            flips.remove(0);
                        }
                        if (flips.size() >= 4) {
                            out.add(e.at() + " facing flip-flop: " + flips.size() + " reversals in " + (e.t() - flips.get(0).t()) + " ms");
                            flips.clear();
                        }
                    }
                    facing = f.isEmpty() ? facing : f;
                }
                case "target" -> {
                    Matcher tm = TARGET.matcher(e.msg());
                    if (tm.find()) {
                        targets.add(e);
                        int n = targets.size();
                        if (n >= 3 && oid(targets.get(n - 1)).equals(oid(targets.get(n - 3))) && !oid(targets.get(n - 1)).equals(oid(targets.get(n - 2)))
                                && e.t() - targets.get(n - 3).t() < TARGET_FLIP_MS) {
                            out.add(e.at() + " target flip-flop: mob " + oid(targets.get(n - 1)) + " -> " + oid(targets.get(n - 2)) + " -> back within " + (e.t() - targets.get(n - 3).t()) + " ms");
                        }
                    }
                }
                case "route" -> {
                    if (e.msg().matches("(?i).*(no route|stuck|fail|give up|unreachable).*")) {
                        out.add(e.at() + " " + e.msg());
                    }
                }
                case "chat" -> chatProblems(e, out);
                default -> {
                }
            }
        }
        return out;
    }

    private static String oid(Ev e) {
        Matcher m = TARGET.matcher(e.msg());
        return m.find() ? m.group(1) : "";
    }

    private static void chatProblems(Ev e, List<String> out) {
        if (e.msg().startsWith("brain offline") || e.msg().startsWith("unusable")) {
            out.add(e.at() + " chat: " + e.msg());
            return;
        }
        int i = e.msg().lastIndexOf(" -> ");
        String say = i < 0 ? "" : e.msg().substring(i + 4);
        if (say.isBlank()) {
            return;
        }
        List<String> why = new ArrayList<>();
        if (BotEvalInstructions.BANNED.matcher(say).find()) {
            why.add("banned word");
        }
        if (BotEvalInstructions.ADMITS_BOT.matcher(say).find()) {
            why.add("mentions bot/AI");
        }
        if (say.trim().split("\\s+").length > BotEvalInstructions.MAX_WORDS) {
            why.add("over " + BotEvalInstructions.MAX_WORDS + " words");
        }
        if (!why.isEmpty()) {
            out.add(e.at() + " chat reply (" + String.join(", ", why) + "): \"" + say + "\"");
        }
    }

    @Test
    void flagsWhatTheBadLogContains() {
        List<String> log = List.of(
                "10:00:00.000 [w] INFO  bot.Bot - [bot] mode: fight",
                "10:00:01.000 [w] INFO  bot.Bot - [bot] skill: basic attack on 1 mob(s), facing left, 600 ms",
                "10:00:01.500 [w] INFO  bot.Bot - [bot] skill: basic attack on 1 mob(s), facing right, 600 ms",
                "10:00:02.000 [w] INFO  bot.Bot - [bot] skill: basic attack on 1 mob(s), facing left, 600 ms",
                "10:00:02.500 [w] INFO  bot.Bot - [bot] skill: basic attack on 1 mob(s), facing right, 600 ms",
                "10:00:02.800 [w] INFO  bot.Bot - [bot] skill: basic attack on 1 mob(s), facing left, 600 ms",
                "10:00:03.000 [w] INFO  bot.Bot - [bot] target: mob 1 oid 11 at 5,5",
                "10:00:03.500 [w] INFO  bot.Bot - [bot] target: mob 1 oid 12 at 5,5",
                "10:00:04.000 [w] INFO  bot.Bot - [bot] target: mob 1 oid 11 at 5,5",
                "10:00:15.000 [w] INFO  bot.Bot - [bot] route: no route from platform 1 to 2",
                "10:00:16.000 [b] INFO  bot.BotBrain - [bot] chat: go_platform P2 -> ack, movin' down to P2 with those 10 mobs now friend");
        List<String> got = analyze(log);
        System.out.println(got);
        assertEquals(1, got.stream().filter(s -> s.contains("facing flip-flop")).count());
        assertEquals(1, got.stream().filter(s -> s.contains("target flip-flop")).count());
        assertEquals(1, got.stream().filter(s -> s.contains("idle gap")).count());
        assertEquals(1, got.stream().filter(s -> s.contains("no route") && !s.contains("idle gap")).count());
        assertEquals(1, got.stream().filter(s -> s.contains("chat reply") && s.contains("banned word")).count());
    }

    @Test
    void liveLog() throws Exception {
        Path log = Path.of(System.getProperty("bot.log", "logs/cosmic-log.log"));
        assumeTrue(Files.exists(log), "no log at " + log);
        List<String> found = analyze(Files.readAllLines(log, java.nio.charset.StandardCharsets.UTF_8));
        String md = "# Bot log check: " + log + "\n\n" + (found.isEmpty() ? "no anomalies\n" : found.stream().map(s -> "- " + s).collect(java.util.stream.Collectors.joining("\n")) + "\n");
        System.out.println(md);
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target", "bot-logcheck.md"), md);
        assertTrue(found.isEmpty(), found.size() + " anomalies, see target/bot-logcheck.md");
    }
}
