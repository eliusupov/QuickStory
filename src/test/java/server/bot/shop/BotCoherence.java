package server.bot.shop;

import server.bot.life.BotSpam;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Coherence invariants for one bot's conversation, shared by the sims: `assertCoherent(wants, stock, lines)` or `check(...)` for the violations.
 * Lines mirror the bot_talk columns (kind SAY / TRADE_ITEM / TRADE_ANSWER, chan map / trade / whisper ...), oldest first, one bot only.
 * Items are named the way the bot says them (case ignored, "contains").
 */
public final class BotCoherence {
    public enum Rule { CONTRADICTION, DENIES_OWN, WINDOW_FIRST, RAW_NUMBER, DUP_VARIANT, UNNAMED_VARIANT, AD_GAP, AD_REPEAT, AD_NO_STOP }

    public record Line(long at, String kind, String chan, String txt) {
        public static Line say(long at, String chan, String txt) {
            return new Line(at, "SAY", chan, txt);
        }

        public static Line opened(long at) {
            return new Line(at, "TRADE_ANSWER", "trade", "accepted");
        }

        public static Line put(long at, String txt) {
            return new Line(at, "TRADE_ITEM", "trade", txt);
        }
    }

    public record Violation(Rule rule, long at, String what) {
        @Override
        public String toString() {
            return rule + " @" + at + ": " + what;
        }
    }

    /** One plan holds for a plan rebuild; ads follow the spam cadence (BotSpam: 1-3 min apart, a spell ends after MAX_ADS). */
    public static final long PLAN_WINDOW_MS = BotPlan.REBUILD_MS, AD_GAP_MS = BotSpam.AD_MIN_MS, SPELL_GAP_MS = BotSpam.AD_MAX_MS;
    public static final int MAX_ADS = BotSpam.MAX_ADS;

    private static final String START = "(?i)^\\W*(?:";
    private static final Pattern SELL = Pattern.compile(START + "s>|wts|selling)(?=\\W|$)"), BUY = Pattern.compile(START + "b>|wtb|w>|lf|buying)(?=\\W|$)"),
            PC = Pattern.compile(START + "pc|anyone selling)(?=\\W|$)"), AD = Pattern.compile(START + "s>|b>|w>|wts|wtb|lf|selling|buying|pc|anyone selling)(?=\\W|$)");
    private static final Pattern NOTHING = Pattern.compile("(?i)nothing for (ya|you)|nothing right now|nothing to sell|got nothing"),
            REFUSE = Pattern.compile("(?i)no use for it|dont need|don't need|not interested|dont want");
    private static final Pattern WANTING = Pattern.compile("(?i)\\b(need|lf|looking for|want|wtb)\\b");
    private static final Pattern NUM = Pattern.compile("(?<![\\w.])(\\d{1,3}(?:,\\d{3})+|\\d+)(\\.\\d+)?\\s*([km])?(?![\\w%])");
    private static final Pattern LABELED = Pattern.compile("^(\\d+)%.*"), BARE = Pattern.compile("^\\d[\\d.,]*[km]?$");

    private BotCoherence() {
    }

    public static void assertCoherent(Collection<String> wants, Collection<String> stock, List<Line> lines) {
        assertCoherent(wants, stock, List.of(), lines);
    }

    public static void assertCoherent(Collection<String> wants, Collection<String> stock, Collection<String> brought, List<Line> lines) {
        List<Violation> v = check(wants, stock, brought, lines);
        if (!v.isEmpty()) {
            throw new AssertionError("incoherent bot: " + v);
        }
    }

    public static List<Violation> check(Collection<String> wants, Collection<String> stock, List<Line> lines) {
        return check(wants, stock, List.of(), lines);
    }

    /** brought = what the player put in or asked for in the windows he opened. */
    public static List<Violation> check(Collection<String> wants, Collection<String> stock, Collection<String> brought, List<Line> lines) {
        List<Violation> out = new ArrayList<>();
        intents(wants, stock, lines, out);
        windowFirst(wants, stock, brought, lines, out);
        denies(wants, stock, brought, lines, out);
        for (Line l : lines) {
            if (l.kind().equals("SAY")) {
                quote(l, out);
            }
        }
        cadence(lines, out);
        return out;
    }

    private static Set<String> named(String text, Collection<String> names) {
        Set<String> hit = new HashSet<>();
        String t = text.toLowerCase(Locale.ROOT);
        for (String n : names) {
            if (t.contains(n.toLowerCase(Locale.ROOT))) {
                hit.add(n);
            }
        }
        return hit;
    }

    private static boolean ad(Line l) {
        return l.kind().equals("SAY") && !l.chan().equals("trade") && AD.matcher(l.txt()).find();
    }

    /** No item is bought or price-checked while it is sold or held for sale, within one plan window. */
    private static void intents(Collection<String> wants, Collection<String> stock, List<Line> lines, List<Violation> out) {
        Set<String> all = new HashSet<>(wants);
        all.addAll(stock);
        Set<String> seen = new HashSet<>();
        for (Line l : lines) {
            if (!ad(l)) {
                continue;
            }
            boolean sell = SELL.matcher(l.txt()).find(), asks = BUY.matcher(l.txt()).find() || PC.matcher(l.txt()).find();
            for (String n : named(l.txt(), all)) {
                if (asks && stock.contains(n) && seen.add("held " + n)) {
                    out.add(new Violation(Rule.CONTRADICTION, l.at(), "asks for " + n + " which he holds for sale: " + l.txt()));
                }
                for (Line o : lines) {
                    boolean other = ad(o) && o != l && Math.abs(o.at() - l.at()) <= PLAN_WINDOW_MS && named(o.txt(), all).contains(n);
                    if (sell && other && (BUY.matcher(o.txt()).find() || PC.matcher(o.txt()).find()) && seen.add("pair " + n)) {
                        out.add(new Violation(Rule.CONTRADICTION, l.at(), "sells and buys or price-checks " + n + ": " + l.txt() + " / " + o.txt()));
                    }
                }
            }
        }
    }

    /** In a window the player opened, the first line or item is his advertised want or what he brought, never other stock. */
    private static void windowFirst(Collection<String> wants, Collection<String> stock, Collection<String> brought, List<Line> lines, List<Violation> out) {
        Set<String> fit = new HashSet<>(wants);
        fit.addAll(brought);
        if (wants.isEmpty()) {
            fit.addAll(stock);
        }
        boolean fresh = false;
        for (Line l : lines) {
            if (l.kind().equals("TRADE_ANSWER")) {
                fresh = true;
            } else if (fresh && (l.kind().equals("TRADE_ITEM") || l.kind().equals("SAY") && l.chan().equals("trade"))) {
                fresh = false;
                Set<String> off = named(l.txt(), stock);
                off.removeAll(named(l.txt(), fit));
                if (!off.isEmpty()) {
                    out.add(new Violation(Rule.WINDOW_FIRST, l.at(), "opens with unrelated " + off + " instead of " + fit + ": " + l.txt()));
                }
            }
        }
    }

    /** "nothing for ya" / "no use for it" about an item he wants or holds, or while he holds stock or the player brought what he wants. */
    private static void denies(Collection<String> wants, Collection<String> stock, Collection<String> brought, List<Line> lines, List<Violation> out) {
        Set<String> own = new HashSet<>(wants);
        own.addAll(stock);
        boolean broughtOwn = brought.stream().anyMatch(b -> !named(b, own).isEmpty());
        for (Line l : lines) {
            if (!l.kind().equals("SAY")) {
                continue;
            }
            boolean nothing = NOTHING.matcher(l.txt()).find(), refuse = REFUSE.matcher(l.txt()).find() && !WANTING.matcher(l.txt()).find();
            if (nothing && (!stock.isEmpty() || broughtOwn) || (nothing || refuse) && !named(l.txt(), own).isEmpty() || refuse && broughtOwn) {
                out.add(new Violation(Rule.DENIES_OWN, l.at(), "says no to what he wants or holds: " + l.txt()));
            }
        }
    }

    /** Prices as players write them: 205k / 2.1m (or a plain number of at most 2 significant digits, or under 1000); a variant list names each variant once. */
    private static void quote(Line l, List<Violation> out) {
        Matcher m = NUM.matcher(l.txt());
        while (m.find()) {
            String digits = m.group(1).replace(",", "");
            boolean suffixed = m.group(3) != null;
            String mantissa = digits + (m.group(2) == null ? "" : m.group(2).substring(1));
            boolean raw = suffixed ? mantissa.replaceAll("0+$", "").length() > 3 : digits.length() > 3 && digits.replaceAll("0+$", "").length() > 2;
            if (raw) {
                out.add(new Violation(Rule.RAW_NUMBER, l.at(), m.group().trim() + " in: " + l.txt()));
            }
        }
        Set<String> segs = new HashSet<>(), labels = new HashSet<>();
        int labeled = 0, bare = 0;
        for (String raw : l.txt().split(",")) {
            String s = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[.!?]+$", "");
            Matcher lab = LABELED.matcher(s);
            if (lab.matches()) {
                labeled++;
                if (!labels.add(lab.group(1))) {
                    out.add(new Violation(Rule.DUP_VARIANT, l.at(), "variant " + lab.group(1) + "% twice: " + l.txt()));
                }
            } else if (BARE.matcher(s).matches()) {
                bare++;
                if (!segs.add(s)) {
                    out.add(new Violation(Rule.DUP_VARIANT, l.at(), "price " + s + " twice: " + l.txt()));
                }
            }
        }
        if (labeled >= 1 && bare >= 1) {
            out.add(new Violation(Rule.UNNAMED_VARIANT, l.at(), "a priced variant has no name: " + l.txt()));
        }
    }

    /** At least AD_GAP_MS between ads, never the same text as the last ad, a spell (gaps under SPELL_GAP_MS) of at most MAX_ADS. */
    private static void cadence(List<Line> lines, List<Violation> out) {
        Line prev = null;
        int run = 0;
        for (Line l : lines) {
            if (!ad(l)) {
                continue;
            }
            if (prev != null && l.at() - prev.at() < AD_GAP_MS) {
                out.add(new Violation(Rule.AD_GAP, l.at(), (l.at() - prev.at()) + " ms after the last ad: " + l.txt()));
            }
            if (prev != null && l.txt().equalsIgnoreCase(prev.txt())) {
                out.add(new Violation(Rule.AD_REPEAT, l.at(), "same ad twice in a row: " + l.txt()));
            }
            run = prev != null && l.at() - prev.at() <= SPELL_GAP_MS ? run + 1 : 1;
            if (run == MAX_ADS + 1) {
                out.add(new Violation(Rule.AD_NO_STOP, l.at(), "ad " + run + " of one spell: " + l.txt()));
            }
            prev = l;
        }
    }
}
