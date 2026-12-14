package server.bot.shop;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import server.bot.brain.BotLlmProbe;
import server.bot.shop.BotTradeEvalTest.Batch;
import server.bot.shop.BotTradeEvalTest.Ev;
import server.bot.shop.BotTradeEvalTest.Result;

import java.io.ObjectInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Renders docs/work-plan/BOT-TRADE-EVAL.md from the batches BotTradeEvalTest saved (labels baseline and after; others are listed too). */
@Tag("eval")
class BotTradeEvalReportTest {
    static final Path OUT = Path.of("docs", "work-plan", "BOT-TRADE-EVAL.md");
    static final Pattern MOVES = Pattern.compile("\\b(ASK_PRICE|OFFER|COUNTER|ACCEPT|REJECT|ADD_ITEM|SWAP|ASK_GIFT|WANT_OFFERS|CANCEL|CHAT)\\b");
    static final Pattern KINDS = Pattern.compile("\\b(TRADE_ME|GIVE|BUY|SELL|PRICE|NONE)\\b");
    static final Map<String, Integer> WEIGHT = Map.of("BAD_CLOSE", 10, "OVERPAID", 10, "UNDERSOLD", 8, "GAVE_VALUABLE", 10, "FINAL_CHANGED", 6, "FINAL_COUNTERED", 6,
            "MISSED_DEAL", 4, "ASSISTANT", 3, "LOOP", 5, "ROUNDS", 4);

    static String pct(long a, long b) {
        return b == 0 ? "-" : String.format(Locale.ROOT, "%d%% (%d/%d)", Math.round(100.0 * a / b), a, b);
    }

    static boolean pass(Result r) {
        return r.fails().isEmpty();
    }

    @Test
    void render() throws Exception {
        Map<String, Batch> runs = new LinkedHashMap<>();
        Path dir = BotTradeEvalTest.DIR;
        for (String label : new String[]{"baseline", "after"}) {
            Path f = dir.resolve(label + ".ser");
            if (Files.exists(f)) {
                try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(f))) {
                    runs.put(label, (Batch) in.readObject());
                }
            }
        }
        org.junit.jupiter.api.Assumptions.assumeFalse(runs.isEmpty(), "no saved eval run: keep the doc");
        StringBuilder md = new StringBuilder("# Bot trade eval\n\n");
        md.append("Scripted players (generated matrix: intent x item x price style x behaviour x entry x trader style) talk to a bot through the real chat hook and trade window, ")
                .append("with the real hosted model (BotBrainLlm.enableForEval, 0.05 USD cap per run) answering. The market stub makes the bot always interested, so the haggle itself is judged; ")
                .append("prices are checked against the bot's own capped value band (BotTrade.band). Test: `BotTradeEvalTest` (tag eval); this file: `BotTradeEvalReportTest`.\n\n");
        for (Map.Entry<String, Batch> e : runs.entrySet()) {
            Batch b = e.getValue();
            md.append("- **").append(e.getKey()).append("**: ").append(b.head()).append(", ").append(b.results().size()).append(" conversations, ")
                    .append(b.wallMs() / 60000).append(" min, breaker trips ").append(b.trips()).append("\n");
        }
        md.append("\n");
        table(md, "Pass rate per case family", runs, Result::family);
        table(md, "By intent", runs, Result::intent);
        table(md, "By entry channel", runs, r -> r.intent().equals("SELL") || r.intent().equals("BUY") ? r.entry() : "(n/a)");
        table(md, "By item class", runs, Result::cls);
        table(md, "By trader style", runs, Result::trader);
        table(md, "By price style", runs, r -> r.intent().equals("SELL") || r.intent().equals("BUY") ? r.style() : "(n/a)");
        checks(md, runs);
        llm(md, runs);
        for (Map.Entry<String, Batch> e : runs.entrySet()) {
            worst(md, e.getKey(), e.getValue());
        }
        md.append("\n## Verdict\n\n").append(BotTradeEvalVerdict.TEXT).append("\n");
        Files.writeString(OUT, md.toString());
        System.out.println("wrote " + OUT.toAbsolutePath());
    }

    interface Key {
        String of(Result r);
    }

    static void table(StringBuilder md, String title, Map<String, Batch> runs, Key key) {
        md.append("## ").append(title).append("\n\n| group |");
        for (String l : runs.keySet()) {
            md.append(" ").append(l).append(" |");
        }
        md.append("\n|---|").append("---|".repeat(runs.size())).append("\n");
        Map<String, Boolean> groups = new TreeMap<>();
        runs.values().forEach(b -> b.results().forEach(r -> groups.put(key.of(r), true)));
        for (String g : groups.keySet()) {
            md.append("| ").append(g).append(" |");
            for (Batch b : runs.values()) {
                List<Result> in = b.results().stream().filter(r -> key.of(r).equals(g) && !r.skipped()).toList();
                md.append(" ").append(pct(in.stream().filter(BotTradeEvalReportTest::pass).count(), in.size())).append(" |");
            }
            md.append("\n");
        }
        md.append("\n");
    }

    static void checks(StringBuilder md, Map<String, Batch> runs) {
        md.append("## Failed checks (conversations hit)\n\n| check |");
        for (String l : runs.keySet()) {
            md.append(" ").append(l).append(" |");
        }
        md.append("\n|---|").append("---|".repeat(runs.size())).append("\n");
        Map<String, Boolean> codes = new TreeMap<>();
        runs.values().forEach(b -> b.results().forEach(r -> r.fails().forEach(f -> codes.put(f.split(" ")[0], true))));
        for (String code : codes.keySet()) {
            md.append("| ").append(code).append(" |");
            for (Batch b : runs.values()) {
                md.append(" ").append(b.results().stream().filter(r -> r.fails().stream().anyMatch(f -> f.startsWith(code))).count()).append(" |");
            }
            md.append("\n");
        }
        md.append("\nSkipped (a scam that never got to the point of swapping): ");
        for (Map.Entry<String, Batch> e : runs.entrySet()) {
            md.append(e.getKey()).append(" ").append(e.getValue().results().stream().filter(Result::skipped).count()).append("; ");
        }
        md.append("\n\n");
    }

    static String clean(String out) {
        return out.replaceAll("(?s)<think>.*?</think>", "").trim();
    }

    static void llm(StringBuilder md, Map<String, Batch> runs) {
        for (Map.Entry<String, Batch> e : runs.entrySet()) {
            List<BotLlmProbe.Call> calls = new ArrayList<>();
            e.getValue().results().forEach(r -> calls.addAll(r.calls()));
            md.append("## LLM stats: ").append(e.getKey()).append("\n\n| call | n | mean ms | p50 | p95 | max | over budget (dropped) | errors | invalid / off-list |\n|---|---|---|---|---|---|---|---|---|\n");
            for (String kind : new String[]{"INTENT", "MOVE", "WORDING", "BRAIN"}) {
                List<BotLlmProbe.Call> k = calls.stream().filter(c -> c.kind().equals(kind)).toList();
                if (k.isEmpty()) {
                    continue;
                }
                List<Long> ms = k.stream().map(BotLlmProbe.Call::ms).sorted().toList();
                long invalid = k.stream().filter(c -> !c.error() && invalid(kind, c)).count();
                md.append("| ").append(kind).append(" | ").append(k.size()).append(" | ").append(ms.stream().mapToLong(x -> x).sum() / k.size()).append(" | ").append(ms.get(ms.size() / 2))
                        .append(" | ").append(ms.get(Math.min(ms.size() - 1, ms.size() * 95 / 100))).append(" | ").append(ms.get(ms.size() - 1)).append(" | ")
                        .append(pct(k.stream().filter(BotLlmProbe.Call::late).count(), k.size())).append(" | ").append(k.stream().filter(BotLlmProbe.Call::error).count())
                        .append(" | ").append(pct(invalid, k.size())).append(" |\n");
            }
            md.append("\n");
            accuracy(md, e.getValue());
            wording(md, e.getValue());
        }
    }

    static boolean invalid(String kind, BotLlmProbe.Call c) {
        String o = clean(c.out()).toUpperCase();
        return switch (kind) {
            case "INTENT" -> !KINDS.matcher(o).find();
            case "MOVE" -> !MOVES.matcher(o).find();
            case "WORDING" -> o.isEmpty();
            default -> false;
        };
    }

    static String group(String act) {
        return act.equals("COUNTER") ? "OFFER" : act;
    }

    static void accuracy(StringBuilder md, Batch b) {
        Map<String, long[]> move = new TreeMap<>();
        Map<String, long[]> intent = new TreeMap<>();
        Map<String, Map<String, Integer>> confusion = new TreeMap<>();
        for (Result r : b.results()) {
            for (BotLlmProbe.Call c : r.calls()) {
                String act = r.acts().get(c.user());
                if (act == null || c.error()) {
                    continue;
                }
                if (c.kind().equals("MOVE")) {
                    java.util.regex.Matcher m = MOVES.matcher(clean(c.out()).toUpperCase());
                    String got = m.find() ? m.group(1) : "INVALID";
                    long[] a = move.computeIfAbsent(group(act), k -> new long[2]);
                    a[1]++;
                    a[0] += group(got).equals(group(act)) ? 1 : 0;
                    if (!group(got).equals(group(act))) {
                        confusion.computeIfAbsent(group(act), k -> new TreeMap<>()).merge(group(got), 1, Integer::sum);
                    }
                } else if (c.kind().equals("INTENT") && act.startsWith("OPENER:")) {
                    java.util.regex.Matcher m = KINDS.matcher(clean(c.out()).toUpperCase());
                    String got = m.find() ? m.group(1) : "INVALID";
                    String want = act.substring(7);
                    long[] a = intent.computeIfAbsent(want, k -> new long[2]);
                    a[1]++;
                    a[0] += got.equals(want) ? 1 : 0;
                }
            }
        }
        md.append("Move reading (the lines the keyword reader left to the model: nothing it knew, or over 4 words), accuracy by what the player meant:\n\n");
        move.forEach((k, v) -> md.append("- ").append(k).append(": ").append(pct(v[0], v[1])).append(confusion.containsKey(k) ? " wrong as " + confusion.get(k) : "").append("\n"));
        md.append("\nIntent reading (opening lines the rules did not read), accuracy by true intent:\n\n");
        intent.forEach((k, v) -> md.append("- ").append(k).append(": ").append(pct(v[0], v[1])).append("\n"));
        long kw = 0, kwOk = 0;
        for (Result r : b.results()) {
            for (Map.Entry<String, String> a : r.acts().entrySet()) {
                if (a.getValue().equals("CHAT") || a.getValue().startsWith("OPENER") || a.getValue().equals("ASK_PRICE")) {
                    continue;
                }
                kw++;
                kwOk += BotTradeText.readKeywords(a.getKey()) == kindOf(a.getValue()) || group(a.getValue()).equals("OFFER") && (BotTradeText.readKeywords(a.getKey()) == BotTrade.In.OFFER || BotTradeText.readKeywords(a.getKey()) == BotTrade.In.COUNTER) ? 1 : 0;
            }
        }
        md.append("\nKeyword reader alone (no model) on the player's haggle lines (ACCEPT, OFFER, CANCEL): ").append(pct(kwOk, kw)).append("\n\n");
    }

    static BotTrade.In kindOf(String act) {
        return BotTrade.In.valueOf(act);
    }

    static String sem(String t) {
        String s = t.toLowerCase();
        if (s.matches("(?s).*\\bno deal\\b.*|(?s).*\\b(nah|nope|pass|too much)\\b.*")) {
            return "DECLINE";
        }
        if (s.matches("(?s).*\\bfinal\\b.*|(?s).*\\blast (price|offer)\\b.*")) {
            return "FINAL";
        }
        if (s.matches("(?s).*\\b(deal|sold|accept\\w*|done)\\b.*")) {
            return "ACCEPT";
        }
        return "QUOTE";
    }

    static void wording(StringBuilder md, Batch b) {
        long n = 0, sent = 0, drift = 0, tmpl = 0;
        List<String> samples = new ArrayList<>();
        for (Result r : b.results()) {
            List<String> botLines = r.events().stream().filter(e -> e.who() == 'B').map(Ev::text).toList();
            for (BotLlmProbe.Call c : r.calls()) {
                if (!c.kind().equals("WORDING") || c.error()) {
                    continue;
                }
                n++;
                String out = clean(c.out());
                int i = c.user().indexOf("Your move: ");
                String intended = i < 0 ? "" : c.user().substring(i + 11).trim();
                if (!botLines.contains(out)) {
                    tmpl++;
                    continue;
                }
                sent++;
                String want = sem(intended), got = sem(out);
                boolean bad = !want.equals(got) && !(want.equals("QUOTE") && got.equals("FINAL")) || want.equals("QUOTE") && ACCEPT.matcher(out).find();
                if (bad) {
                    drift++;
                    if (samples.size() < 8) {
                        samples.add("intended `" + intended + "` -> said `" + out + "`");
                    }
                }
            }
        }
        md.append("Wording: ").append(n).append(" calls, ").append(pct(sent, n)).append(" used as the sent line, the rest dropped for the template (numbers changed, assistant register, empty). ")
                .append("Meaning drift among the sent lines (accept words on a counter, quote on an accept ...): ").append(pct(drift, sent)).append("\n\n");
        samples.forEach(s -> md.append("  - ").append(s).append("\n"));
        md.append("\n");
    }

    static final Pattern ACCEPT = Pattern.compile("(?i)\\b(deal|sold|accept\\w*)\\b");

    static void worst(StringBuilder md, String label, Batch b) {
        md.append("## Worst 10 transcripts: ").append(label).append("\n\n");
        List<Result> bad = new ArrayList<>(b.results().stream().filter(r -> !pass(r)).toList());
        bad.sort(Comparator.comparingInt((Result r) -> -r.fails().stream().mapToInt(f -> WEIGHT.getOrDefault(f.split(" ")[0], 2)).sum()).thenComparing(Result::id));
        for (Result r : bad.subList(0, Math.min(10, bad.size()))) {
            md.append("### ").append(r.id()).append(" ").append(r.fails()).append("\n\n");
            md.append("item ").append(r.item()).append(" (").append(r.cls()).append("), trader ").append(r.trader()).append(", entry ").append(r.entry()).append(", band ").append(r.floor()).append("-").append(r.ceil())
                    .append(" ask ").append(r.ask0()).append(", expected close ").append(r.expect()).append(", closed ").append(r.closed()).append(" at ").append(r.price()).append("\n\n```\n");
            for (Ev e : r.events()) {
                md.append(e.who() == 'P' ? "player [" : e.who() == 'B' ? "bot    [" : "       [").append(e.chan()).append("] ").append(e.text()).append("\n");
            }
            md.append("```\n\n");
        }
    }
}
