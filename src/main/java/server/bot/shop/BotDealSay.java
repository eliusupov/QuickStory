package server.bot.shop;

import server.bot.brain.BotVoice;
import server.bot.brain.BotVoice.Register;
import server.bot.shop.BotDealFsm.SayKey;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The one mouth: a say-key and exact numbers become a line in a register, from the pools in bot/deal-lines.tsv. */
public final class BotDealSay {
    /** key (or KEY_EA / KEY_ALT), register, trader letters ('*' = all), text with {placeholders}. */
    record Row(String key, Register reg, String traders, String text) {
    }

    private static final Pattern HOLE = Pattern.compile("\\{(\\w+)}");
    private static final Set<String> MONEY = Set.of("n", "put", "need", "unit", "total", "altn", "lo", "hi");
    private static final int SHORT_WORDS = 3, WINDOW_WORDS = 7, MAX_WORDS = 9;
    private static final List<Row> ROWS = load();

    private BotDealSay() {
    }

    private static List<Row> load() {
        List<Row> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(BotDealSay.class.getResourceAsStream("/bot/deal-lines.tsv"), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                String[] c = l.split("\t", 4);
                if (c.length == 4 && !l.startsWith("#")) {
                    out.add(new Row(c[0], Register.valueOf(c[1]), c[2], c[3]));
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("bot/deal-lines.tsv", e);
        }
        return List.copyOf(out);
    }

    static List<Row> rows() {
        return ROWS;
    }

    /** null = no line (third time, or the pool is used up); the caller falls back to the action alone. vars: raw numbers and names, "said" (times this key was said), "saidLines" (everything said this session). trader is the bot's id. */
    public static String say(SayKey key, Register reg, int trader, Map<String, Object> vars, int seed) {
        int said = vars.get("said") instanceof Number n ? n.intValue() : 0;
        boolean again = key == SayKey.MY_NUMBER; // asked again, he answers again
        if (said >= 2 && !again) {
            return null;
        }
        String k = poolKey(key, said, vars);
        char t = "GFR".charAt(server.bot.shop.BotTrade.trader(trader).ordinal());
        List<String> pick = new ArrayList<>();
        for (Row r : ROWS) {
            if (r.key().equals(k) && (r.reg() == reg || reg == Register.WINDOW && r.reg() == Register.TALK) && (r.traders().equals("*") || r.traders().indexOf(t) >= 0)) {
                String s = fill(r.text(), vars, trader, reg);
                int words = s == null ? 0 : s.split(" ").length;
                if (s != null && (key == SayKey.SHOP_ASK_LOWER || words <= (reg == Register.WINDOW ? WINDOW_WORDS : MAX_WORDS)) && (said == 0 || words <= SHORT_WORDS) && (again || !heard(s, vars))) {
                    pick.add(s);
                }
            }
        }
        if (pick.isEmpty() && (vars.containsKey("qty") || vars.containsKey("alt") || vars.get("only") != null)) {
            Map<String, Object> plain = new java.util.HashMap<>(vars);
            plain.remove("qty");
            plain.remove("alt");
            plain.remove("only");
            return say(key, reg, trader, plain, seed);
        }
        return pick.isEmpty() ? null : pick.get(new Random(seed * 31L + said).nextInt(pick.size()));
    }

    private static String poolKey(SayKey key, int said, Map<String, Object> vars) {
        boolean stack = vars.get("qty") instanceof Number q && q.longValue() > 1;
        if (stack && said == 0 && (key == SayKey.QUOTE || key == SayKey.COUNTER || key == SayKey.FINAL)) {
            return key.name() + "_EA";
        }
        if (key == SayKey.NOT_WANTED && vars.get("only") != null) {
            return "NOT_WANTED_ALT"; // a deal is on: he names the item he does want
        }
        if (key == SayKey.NAME_AND_BID && said > 0 && String.valueOf(vars.get("item")).contains(" + ")) {
            return "NAME_AND_BID_ALT"; // a new total for more items: short, the items are in the window
        }
        return key == SayKey.NOT_HAVE && vars.get("alt") != null ? "NOT_HAVE_ALT" : key.name();
    }

    private static boolean heard(String line, Map<String, Object> vars) {
        if (vars.get("saidLines") instanceof Collection<?> c) {
            String n = norm(line);
            for (Object o : c) {
                if (norm(String.valueOf(o)).equals(n)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", "").replaceAll("\\s+", " ").trim();
    }

    /** null when a slot the line needs is missing. */
    private static String fill(String text, Map<String, Object> vars, int trader, Register reg) {
        Matcher m = HOLE.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Object v = vars.get(m.group(1));
            if (v == null) {
                return null;
            }
            String s = MONEY.contains(m.group(1)) && v instanceof Number n ? money(n.longValue(), trader, reg) : String.valueOf(v).toLowerCase(Locale.ROOT);
            m.appendReplacement(sb, Matcher.quoteReplacement(s));
        }
        return m.appendTail(sb).toString();
    }

    /** 2.9k, 60k, 1.2m, 4m5 (by persona); a number that would round is said in full. One form for TALK, WINDOW and AD. */
    static String money(long x, int trader, Register reg) {
        boolean m5 = (trader * 0x9E3779B1 >>> 28 & 1) == 1;
        if (x >= 1_000_000 && x % 100_000 == 0) {
            long tenth = x / 100_000 % 10;
            return x / 1_000_000 + (tenth == 0 ? "m" : m5 ? "m" + tenth : "." + tenth + "m");
        }
        if (x >= 1_000 && x < 1_000_000 && x % 100 == 0) {
            return x % 1_000 == 0 ? x / 1_000 + "k" : x / 1_000 + "." + x / 100 % 10 + "k";
        }
        return String.valueOf(x);
    }

    /** What a model line may contain: the deal's amounts, the amount this key is about (0 = none required), and the items. otherItems = game names that are not in this deal. */
    public record Allowed(Set<Long> amounts, long keyAmount, Set<String> items, Set<String> otherItems, boolean commit) {
    }

    private static final Pattern NUM = Pattern.compile("(?<![\\w.])(\\d+(?:\\.\\d+)?)\\s?(k|m|mil|mill|million)?(?![a-z\\d])");
    private static final Pattern LABEL = Pattern.compile("^(?:accept|counter|offer|deal|quote|final|decline|hold|say|intent|move)\\s*[:=-]|^(?:accept|counter|offer|quote|decline)\\s+\\d");
    private static final Pattern LONG = Pattern.compile("(?i)\\d[\\d,]*\\s*mesos?\\b|\\d{1,3}(?:,\\d{3})+");
    private static final Pattern COMMIT = Pattern.compile("(?i)\\b(?:omw|sending|here u go|here you go)\\b");

    /** Checks a reworded line before it is sent; false = use the pool line. */
    public static boolean valid(String candidate, Allowed ok) {
        if (candidate == null || candidate.isBlank() || candidate.contains("!") || BotVoice.rejects(candidate)) {
            return false;
        }
        String s = candidate.strip();
        String low = s.toLowerCase(Locale.ROOT);
        if (s.split("\\s+").length > MAX_WORDS || LABEL.matcher(low).find() || low.matches("^[sbt]>.*") || LONG.matcher(s).find()
                || s.matches(".*\\b[A-Z_]{4,}\\b.*") || !ok.commit() && COMMIT.matcher(s).find()) {
            return false;
        }
        for (String other : ok.otherItems()) {
            if (!ok.items().contains(other) && low.contains(other.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        boolean key = ok.keyAmount() <= 0;
        Matcher m = NUM.matcher(low.replaceAll("\\b(\\d+)m(\\d{1,3})\\b", "$1.$2m"));
        while (m.find()) {
            double v = Double.parseDouble(m.group(1)) * (m.group(2) == null ? 1 : m.group(2).equals("k") ? 1_000 : 1_000_000);
            long amount = Math.round(v);
            if (!ok.amounts().contains(amount) && amount != ok.keyAmount()) {
                return false;
            }
            key |= amount == ok.keyAmount();
        }
        return key;
    }
}
