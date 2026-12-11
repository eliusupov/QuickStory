package server.bot.shop;

import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.ItemInformationProvider;
import server.bot.shop.BotOrders.Cat;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import server.bot.shop.BotOrders.Target;
import tools.Pair;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Trade chat text -> orders, no LLM. Lexicon = WZ item names + bot/trade-slang.tsv + the scroll grammar. */
public final class BotTradeParse {
    private static final Set<Integer> SUCCESS = Set.of(1, 3, 5, 10, 15, 20, 30, 40, 50, 60, 65, 70, 80, 100);
    private static final Set<String> NAME_STOP = Set.of("for", "of", "the", "a", "an", "s");
    private static final Pattern PRICE = Pattern.compile("(\\d+(?:\\.\\d+)?)(k|m|b|mil|mill|million|bil)");
    private static final Pattern GLUE_PRICE = Pattern.compile("(\\d+)(k|m)(\\d)");
    private static final Pattern SUFFIX = Pattern.compile("k|m|b|mil|mill|million|bil");
    private static final Pattern NUM = Pattern.compile("\\d+");
    private static final Pattern DEC = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern PCT = Pattern.compile("(\\d+)%");
    private static final Pattern QTY = Pattern.compile("x(\\d+)|(\\d+)x|(\\d+)pc");
    private static final Pattern LEVEL = Pattern.compile("(?:lvl|lv|level|lev)(\\d+)");
    private static final Pattern GLUED = Pattern.compile("([a-z]+)(\\d+)%?|(\\d+)%?([a-z]+)");
    private static final Pattern PLUS = Pattern.compile("\\+\\d+");
    private static final Pattern SCROLL = Pattern.compile("(?:\\[[^]]*] ?)?(dark )?scroll for (.+?) for (.+?)(?: \\d+%)?\\s*");
    private static final Map<String, String> STAT_WZ = Map.ofEntries(
            Map.entry("att", "att"), Map.entry("attack", "att"), Map.entry("weaponatt", "att"),
            Map.entry("magicatt", "matt"), Map.entry("magicattack", "matt"),
            Map.entry("accuracy", "acc"), Map.entry("avoidability", "avoid"),
            Map.entry("def", "def"), Map.entry("weapondef", "def"), Map.entry("magicdef", "mdef"),
            Map.entry("hp", "hp"), Map.entry("maxhp", "hp"), Map.entry("mp", "mp"),
            Map.entry("str", "str"), Map.entry("dex", "dex"), Map.entry("int", "int"), Map.entry("luk", "luk"),
            Map.entry("jump", "jump"), Map.entry("speed", "speed"));

    record Hit(String kind, String value) {
    }

    record Scroll(int id, String slot, String stat, int pct, boolean dark) {
    }

    private BotTradeParse() {
    }

    /** Builds the lexicon (about a second) so the first trade line is not slow. */
    public static void warm() {
        lex();
    }

    /** Poster / place fields left 0. */
    public static List<Order> parse(String text, boolean publicChat) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        Lex lx = lex();
        List<String> toks = new ArrayList<>();
        boolean fuzzy = false;
        for (String t : tokens(toBot(text))) {
            Matcher m = GLUED.matcher(t);
            String word = m.matches() ? m.group(1) != null ? m.group(1) : m.group(4) : null;
            Hit h = word == null ? null : lx.slang.get(word);
            if (h != null && (h.kind.equals("scroll") || h.kind.equals("stat")) || word != null && lx.stats.contains(word)) {
                String num = m.group(1) != null ? m.group(2) : m.group(3);
                num += num.length() <= 3 && SUCCESS.contains(Integer.parseInt(num)) ? "%" : "";
                toks.addAll(m.group(1) != null ? List.of(word, num) : List.of(num, word));
            } else {
                String fixed = lx.alias.getOrDefault(t, lx.fix(t));
                fuzzy |= !fixed.equals(t) && !lx.alias.containsKey(t);
                toks.add(fixed);
            }
        }
        List<Clause> clauses = new ArrayList<>();
        Clause cur = new Clause(null, false);
        Side first = null;
        for (int i = 0; i < toks.size(); ) {
            String t = toks.get(i);
            if (t.equals(",")) {
                cur = cut(clauses, cur);
                i++;
                continue;
            }
            int n = Math.min(lx.longest, toks.size() - i);
            Hit h = null;
            for (; n > 0; n--) {
                h = lx.slang.get(String.join(" ", toks.subList(i, i + n)));
                if (h != null) {
                    break;
                }
            }
            if (h != null && (h.kind.equals("intent") || h.kind.equals("ask"))) {
                cut(clauses, cur);
                cur = new Clause(Side.valueOf(h.value), h.kind.equals("intent"));
                first = first == null ? cur.side : first;
                i += n;
                continue;
            }
            boolean item = h != null ? Set.of("scroll", "slot", "name", "cat", "stat").contains(h.kind)
                    : !lx.skip(t) && !numeric(t);
            if (item && cur.priced && cur.hasItem) {
                Clause next = new Clause(cur.side, cur.strong);
                cut(clauses, cur);
                cur = next;
            }
            cur.toks.add(h != null ? String.join(" ", toks.subList(i, i + Math.max(n, 1))) : t);
            cur.hits.add(h);
            cur.hasItem |= item;
            cur.priced |= h == null && price(t, i + 1 < toks.size() ? toks.get(i + 1) : "") > 0;
            i += Math.max(n, 1);
        }
        cut(clauses, cur);
        boolean chatter = !clauses.isEmpty() && clauses.get(0).side == null && clauses.get(0).hits.stream().anyMatch(BotTradeParse::stop);
        if (publicChat && first == null || chatter) {
            return List.of();
        }
        List<Order> out = new ArrayList<>();
        Clause prev = null;
        for (Clause c : clauses) {
            if (!c.hasItem && prev != null && c.toks.stream().anyMatch(t -> Character.isDigit(t.charAt(0)))) {
                c.toks.addAll(0, prev.toks.subList(0, prev.itemEnd));
                c.hits.addAll(0, prev.hits.subList(0, prev.itemEnd));
            }
            // "ores: mithril 15k, steel 12k": a bare name borrows the category word before it
            Hit catHit = prev == null ? null : prev.hits.stream().filter(h -> h != null && h.kind.equals("cat")).findFirst().orElse(null);
            if (catHit != null && c.hasItem && c.hits.stream().noneMatch(h -> h != null && Set.of("scroll", "slot", "name", "cat", "stat").contains(h.kind))) {
                c.toks.add(prev.toks.get(prev.hits.indexOf(catHit)));
                c.hits.add(catHit);
            }
            Order o = lx.read(c, c.side != null ? c.side : first != null ? first : Side.BUY, text);
            // no marker in a whisper: only a catalog item, never a fuzzy near-hit on a common word
            boolean sure = first != null || o != null && (o.price() > 0 || o.openToOffers() || c.exact && !fuzzy
                    || c.hits.stream().anyMatch(h -> h != null && Set.of("scroll", "slot", "name", "cat").contains(h.kind)));
            if (o != null && sure) {
                out.add(o);
            }
            prev = c.hasItem ? c : prev;
        }
        return out;
    }

    /** Category of one item id, for categories and named targets alike. */
    static Cat catOf(int id) {
        int k = id / 10000;
        if (id / 1000000 == 1) {
            return k >= 130 && k < 170 ? Cat.WEAPON : Cat.ARMOR;
        }
        if (k == 200) {
            return lex().names.getOrDefault(id, "").contains("elixir") ? Cat.ELIXIR : Cat.POTION;
        }
        if (k == 204) {
            return Cat.SCROLL;
        }
        if (k == 207) {
            return Cat.STAR;
        }
        if (k == 206) {
            return Cat.ARROW;
        }
        if (k == 233) {
            return Cat.BULLET;
        }
        if (k == 228 || k == 229) {
            return Cat.BOOK;
        }
        if (k == 400 || k == 401 || k == 402) {
            return id / 1000 == 4000 ? Cat.NONE : Cat.ORE;
        }
        return Cat.NONE;
    }

    /** Scroll ids by slot / stat (null = any), success (0 = any); dark scrolls only when asked or by their 30/70 rate. */
    static Set<Integer> scrolls(String slot, String stat, int pct, boolean dark) {
        return lex().scrolls(slot, stat, pct, dark);
    }

    /** Ids whose WZ name equals (or, with a leading ~, contains) the text, case ignored. */
    static Set<Integer> named(String name) {
        return lex().named(name);
    }

    /** A word the lexicon knows as typed: an item-name word or a slang word. */
    static boolean known(String w) {
        Lex l = lex();
        return l.vocab.contains(w) || l.slang.containsKey(w) || l.alias.containsKey(w);
    }

    /** Slang rows that resolve to nothing; must stay empty. */
    static List<String> unresolved() {
        return lex().unresolved;
    }

    private static boolean stop(Hit h) {
        return h != null && h.kind.equals("stop");
    }

    private static Clause cut(List<Clause> out, Clause c) {
        if (!c.toks.isEmpty()) {
            out.add(c);
        }
        return new Clause(c.side, c.strong);
    }

    private static final Pattern EMOTE = Pattern.compile("(^|\\s)(?:[:;=][-^o']?[()dpo3/|*$]+|<3|xd+|o\\.o|-_-)(?=\\s|$)");

    /** Lower case, no apostrophes, no emotes, letters repeated more than twice cut to two ("dealll"), junk at both ends dropped ("show me\", "*** S> x ***"). */
    static String normalize(String text) {
        String s = text.toLowerCase(Locale.ROOT).replace("'", "").replace("\u2019", "").replace('\\', ' ');
        s = EMOTE.matcher(s).replaceAll("$1").replaceAll("([a-z])\\1{2,}", "$1$1");
        return s.replaceAll("^[^a-z0-9+>@-]+|[^a-z0-9%?>]+$", "").trim();
    }

    /** One spec word: "60%", "+7", "10 att", "5 slots", "3/7", "clean" (not clean slate), "dark". */
    static final Pattern SPEC = Pattern.compile("(?<![\\w.])(\\d{1,3}) ?(?:%|percent|pct)|(?<!\\w)\\+\\d{1,2}(?![\\dkmb])|(?<![\\w.])\\d{1,3} ?(?:att|atk|attack|watt|wa|matt|ma)\\b|(?<![\\w.])\\d ?slots?\\b|(?<![\\w/.])\\d/\\d(?![\\w/])|\\bclean\\b(?! slate)|\\bdark\\b");

    /** Equip and scroll spec words of a line as structured tokens: "60%", "clean", "+7", "10 att", "5 slots", "3/7", "dark". */
    static List<String> spec(String text) {
        List<String> out = new ArrayList<>();
        for (Matcher m = SPEC.matcher(normalize(text)); m.find(); ) {
            String t = m.group();
            String d = t.replaceAll("[^0-9]", "");
            String w = t.replaceAll("[^a-z]", "");
            out.add(t.contains("%") || w.equals("percent") || w.equals("pct") ? d + "%" : t.startsWith("+") || t.contains("/") || w.equals("clean") || w.equals("dark") ? t
                    : w.startsWith("slot") ? d + " slots" : d + " att");
        }
        return out;
    }

    /** Said to the other player, the verb points at him: "sell me X" / "will u sell X" is the speaker buying, "buy my X" / "wanna buy X" the speaker selling. */
    static String toBot(String text) {
        return normalize(text)
                .replaceAll("\\b(?:(?:will|would|can|could|do|did)\\s+)?(?:u|you|ya)\\s+(?:(?:wanna|wana|want to)\\s+)?sell\\b|\\bsell\\s+(?:me|us)\\b|\\b(?:i|ill|i will)\\s+give\\s+(?:u|you|ya)\\b", " wtb ")
                .replaceAll("\\bbuy\\s+(?:my|mine|from me)\\b|(?<!\\bi )(?<!\\bim )(?<!\\bid )\\b(?:wanna|wana|want to)\\s+buy\\b", " wts ");
    }

    static List<String> tokens(String text) {
        String s = text.toLowerCase(Locale.ROOT)
                .replaceAll("([a-z])\\1{2,}", "$1$1")
                .replace("c/o", "c_o").replace("s/b", "s_b").replace("a/w", "a_w").replace("b/o", "b_o")
                .replaceAll("\\b(\\d)/(\\d)\\b", "$1_$2")
                .replaceAll("(^|[^a-z0-9])([sbt])\\s*[>)]", "$1 $2> ")
                .replaceAll("(?<=\\d),(?=\\d{3})", "")
                .replaceAll("'", "")
                .replaceAll("(?<!\\d)\\.|\\.(?!\\d)", " ")
                .replaceAll("[,/|&;]|\\+(?!\\d)|\\band\\b", " , ")
                .replaceAll("[^a-z0-9_>%+., ]", " ");
        List<String> out = new ArrayList<>();
        for (String t : s.trim().split("\\s+")) {
            if (!t.isEmpty()) {
                out.add(singular(t));
            }
        }
        return out;
    }

    private static String singular(String t) {
        return t.length() > 3 && t.endsWith("s") && !t.endsWith("ss") && Character.isLetter(t.charAt(0)) ? t.substring(0, t.length() - 1) : t;
    }

    private static List<String> nameWords(String name) {
        List<String> out = new ArrayList<>();
        for (String w : name.toLowerCase(Locale.ROOT).replace("'", "").split("[^a-z0-9]+")) {
            w = singular(w);
            if (!w.isEmpty() && !NAME_STOP.contains(w)) {
                out.add(w);
            }
        }
        return out;
    }

    private static boolean numeric(String t) {
        return Character.isDigit(t.charAt(0)) || t.startsWith("+") || t.startsWith("x") && QTY.matcher(t).matches()
                || LEVEL.matcher(t).matches() || SUFFIX.matcher(t).matches();
    }

    /** Gross mesos of a price token (with the next token as its suffix if split), else 0. */
    static long price(String t, String next) {
        Matcher m = PRICE.matcher(t);
        double v;
        String suf;
        if (t.equals("half") && SUFFIX.matcher(next).matches()) {
            v = 0.5;
            suf = next;
        } else if ((m = GLUE_PRICE.matcher(t)).matches()) { // 4m5 is 4.5m
            v = Double.parseDouble(m.group(1) + "." + m.group(3));
            suf = m.group(2);
        } else if ((m = PRICE.matcher(t)).matches()) {
            v = Double.parseDouble(m.group(1));
            suf = m.group(2);
        } else if (DEC.matcher(t).matches() && SUFFIX.matcher(next).matches()) {
            v = Double.parseDouble(t);
            suf = next;
        } else if (NUM.matcher(t).matches() && t.length() <= 12 && Long.parseLong(t) >= 10000) {
            return Long.parseLong(t);
        } else {
            return 0;
        }
        long mul = suf.equals("k") ? 1_000 : suf.startsWith("b") ? 1_000_000_000 : 1_000_000;
        return Math.round(v * mul);
    }

    static int dl(String a, String b, int max) {
        if (Math.abs(a.length() - b.length()) > max) {
            return max + 1;
        }
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            d[i][0] = i;
        }
        for (int j = 0; j <= b.length(); j++) {
            d[0][j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int c = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + c);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }

    private static final class Clause {
        final Side side;
        final boolean strong;
        final List<String> toks = new ArrayList<>();
        final List<Hit> hits = new ArrayList<>();
        boolean hasItem;
        boolean priced;
        boolean exact;
        int itemEnd;

        Clause(Side side, boolean strong) {
            this.side = side;
            this.strong = strong;
        }
    }

    private static Lex lex() {
        return Holder.LEX;
    }

    private static final class Holder {
        static final Lex LEX = new Lex();
    }

    private static final class Lex {
        final Map<String, Hit> slang = new HashMap<>();
        final Map<String, Set<Integer>> slangIds = new HashMap<>();
        final Map<Integer, String> names = new HashMap<>();
        final Map<String, Set<Integer>> exact = new HashMap<>();
        final Map<String, List<Integer>> postings = new HashMap<>();
        final Map<Integer, Integer> nameLen = new HashMap<>();
        final List<Scroll> scrolls = new ArrayList<>();
        final Map<Integer, Integer> rates = new HashMap<>();
        final Set<String> slots = new HashSet<>();
        final Set<String> stats = new HashSet<>(STAT_WZ.values());
        final Set<String> vocab = new HashSet<>();
        final Set<String> slangWords = new HashSet<>();
        final Map<String, String> alias = new HashMap<>();
        final Map<String, String> fuzz = new ConcurrentHashMap<>();
        final List<String> unresolved = new ArrayList<>();
        int longest = 1;

        Lex() {
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            Data rates = DataProviderFactory.getDataProvider(WZFiles.ITEM).getData("Consume/0204.img");
            for (Pair<Integer, String> p : ii.getAllItems()) {
                int id = p.getLeft();
                if (id < 1000000 || id / 1000000 == 5 || !BotItems.exists(id) || p.getRight() == null || p.getRight().equals("NO-NAME")) {
                    continue;
                }
                String name = p.getRight().toLowerCase(Locale.ROOT).trim();
                names.put(id, name);
                exact.computeIfAbsent(name, k -> new LinkedHashSet<>()).add(id);
                Set<String> ws = new LinkedHashSet<>(nameWords(name));
                nameLen.put(id, ws.size());
                for (String w : ws) {
                    postings.computeIfAbsent(w, k -> new ArrayList<>()).add(id);
                }
                Matcher m = SCROLL.matcher(name);
                if (id / 10000 == 204) {
                    this.rates.put(id, DataTool.getInt("0" + id + "/info/success", rates, 0));
                }
                if (id / 10000 == 204 && m.matches()) {
                    String stat = STAT_WZ.get(m.group(3).replaceAll("[^a-z]", ""));
                    if (stat != null) {
                        String slot = slotKey(m.group(2));
                        slots.add(slot);
                        scrolls.add(new Scroll(id, slot, stat, this.rates.get(id), m.group(1) != null));
                    }
                }
            }
            vocab.addAll(postings.keySet());
            load();
        }

        static String slotKey(String wz) {
            String k = singular(wz.replaceAll("[^a-z]", ""));
            return k.equals("overallarmor") ? "overall" : k.equals("knuckler") ? "knuckle" : k;
        }

        private void load() {
            try (InputStream in = BotTradeParse.class.getResourceAsStream("/bot/trade-slang.tsv")) {
                if (in == null) {
                    unresolved.add("bot/trade-slang.tsv missing");
                    return;
                }
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.isBlank() || line.startsWith("#")) {
                        continue;
                    }
                    String[] f = line.split("\t");
                    if (f.length < 3 || !row(f[0], f[1].trim(), f[2].trim())) {
                        unresolved.add(line);
                    }
                }
            } catch (IOException e) {
                unresolved.add(e.toString());
            }
        }

        private boolean row(String phrase, String kind, String value) {
            String key = String.join(" ", tokens(phrase));
            boolean ok = switch (kind) {
                case "intent", "ask" -> Set.of("BUY", "SELL", "TRADE", "PRICE_CHECK").contains(value);
                case "mod" -> Set.of("offer", "each", "clean", "dark", "firm").contains(value);
                case "stop", "skip" -> true;
                case "stat" -> stats.contains(value);
                case "slot" -> slots.contains(value) || BotOrders.SLOTS.containsKey(value);
                case "word" -> alias.put(key, value) == null && (vocab.contains(value) || slots.contains(value));
                case "scroll" -> value.contains(":") && !scrolls(value.split(":")[0], value.split(":")[1], 0, false).isEmpty();
                case "cat" -> List.of(Cat.values()).stream().anyMatch(c -> c.name().equals(value));
                case "job" -> value.matches("[1-5]00");
                case "name" -> {
                    Set<Integer> ids = new LinkedHashSet<>();
                    for (String v : value.split(";")) {
                        ids.addAll(named(v));
                    }
                    slangIds.put(key, ids);
                    yield !ids.isEmpty();
                }
                default -> false;
            };
            if (ok && !key.isEmpty() && !kind.equals("word")) {
                slang.put(key, new Hit(kind, value));
                longest = Math.max(longest, key.split(" ").length);
                if (!kind.equals("skip") && !kind.equals("stop")) {
                    vocab.addAll(List.of(key.split(" ")));
                    slangWords.addAll(List.of(key.split(" ")));
                }
            }
            return ok;
        }

        Set<Integer> named(String name) {
            if (name.startsWith("~")) {
                String p = name.substring(1).toLowerCase(Locale.ROOT);
                if (exact.containsKey(p)) { // "work gloves" is the item of that name, not every colour of it
                    return exact.get(p);
                }
                Set<Integer> out = new LinkedHashSet<>();
                names.forEach((id, n) -> {
                    if (n.contains(p)) {
                        out.add(id);
                    }
                });
                return out;
            }
            return exact.getOrDefault(name.toLowerCase(Locale.ROOT).trim(), Set.of());
        }

        Set<Integer> scrolls(String slot, String stat, int pct, boolean dark) {
            Set<Integer> out = new LinkedHashSet<>();
            for (Scroll s : scrolls) {
                if ((slot == null || s.slot.equals(slot)) && (stat == null || s.stat.equals(stat))
                        && (pct == 0 || s.pct == pct) && (dark ? s.dark || s.pct == 30 || s.pct == 70 : pct != 0 || !s.dark)) {
                    out.add(s.id);
                }
            }
            return out;
        }

        boolean skip(String t) {
            Hit h = slang.get(t);
            return h != null && (h.kind.equals("skip") || h.kind.equals("mod"));
        }

        /** Typo fix: Damerau-Levenshtein 1 for length 4-7, 2 for 8+, against the vocabulary. */
        String fix(String t) {
            if (t.length() < 4 || !t.chars().allMatch(Character::isLetter) || vocab.contains(t) || slang.containsKey(t)) {
                return t;
            }
            if (fuzz.size() > 50_000) {
                fuzz.clear(); // ponytail: crude cap, an LRU if chat ever churns it
            }
            return fuzz.computeIfAbsent(t, w -> {
                int max = w.length() >= 8 ? 2 : 1;
                String best = w;
                int bd = max + 1;
                for (String v : vocab) {
                    if (v.length() < 4 || Math.abs(v.length() - w.length()) > max) {
                        continue;
                    }
                    int d = Math.min(dl(w, v, max), dl(w, v + "s", max));
                    if (d < bd || d == bd && rank(v) > rank(best)) {
                        bd = d;
                        best = v;
                    }
                }
                return bd <= max ? best : w;
            });
        }

        /** Slang words first, then the word in the most item names. */
        private int rank(String v) {
            return (slangWords.contains(v) ? 1_000_000 : 0) + postings.getOrDefault(v, List.of()).size();
        }

        /** Ids for leftover words by WZ name: most words matched, then the best share of the name; ties all. */
        Set<Integer> byName(List<String> words) {
            Set<Integer> whole = exact.get(String.join(" ", words));
            if (whole != null) {
                return new LinkedHashSet<>(whole);
            }
            Map<Integer, Integer> hits = new HashMap<>();
            for (String w : new LinkedHashSet<>(words)) {
                for (int id : postings.getOrDefault(w, List.of())) {
                    hits.merge(id, 1, Integer::sum);
                }
            }
            int bestHit = 0;
            double bestShare = 0;
            Set<Integer> out = new LinkedHashSet<>();
            for (Map.Entry<Integer, Integer> e : hits.entrySet()) {
                int h = e.getValue();
                double share = (double) h / nameLen.get(e.getKey());
                if (h > bestHit || h == bestHit && share > bestShare + 1e-9) {
                    bestHit = h;
                    bestShare = share;
                    out.clear();
                }
                if (h == bestHit && Math.abs(share - bestShare) < 1e-9) {
                    out.add(e.getKey());
                }
            }
            boolean rare = bestHit == 1 && words.stream().anyMatch(w -> postings.getOrDefault(w, List.of()).size() <= 3);
            return bestHit >= 2 || bestShare >= 0.5 || rare ? out : new LinkedHashSet<>();
        }

        Order read(Clause c, Side side, String raw) {
            int k = side == Side.TRADE ? c.toks.lastIndexOf("for") : -1;
            if (k > 0 && k < c.toks.size() - 1) {
                // "my claw for a dagger": the target is what they want, what they give goes in spec
                Clause get = new Clause(c.side, c.strong);
                get.toks.addAll(c.toks.subList(k + 1, c.toks.size()));
                get.hits.addAll(c.hits.subList(k + 1, c.hits.size()));
                Order o = read(get, side, raw);
                List<String> give = c.toks.subList(0, k).stream().filter(t -> !skip(t)).toList();
                if (o != null && !give.isEmpty()) {
                    Target t = o.target();
                    String spec = (t.spec() + " give:" + String.join("-", give).replace(' ', '-')).trim();
                    return new Order(0, 0, "", false, side, new Target(t.ids(), t.cat(), t.job(), t.level(), t.percent(), spec),
                            o.qty(), o.price(), o.each(), o.openToOffers(), 0, 0, 0, raw);
                }
            }
            long price = 0;
            int qty = 0, pct = 0, level = 0, job = 0;
            boolean each = false, offers = false, dark = false, scrollWord = false, stop = false;
            String slot = null, stat = null, scrollSlot = null, scrollStat = null;
            Cat cat = null;
            Set<Integer> ids = new LinkedHashSet<>();
            List<String> spec = new ArrayList<>();
            List<String> words = new ArrayList<>();
            List<String> named = new ArrayList<>();
            List<int[]> bare = new ArrayList<>();
            boolean seenItem = false;
            int itemEnd = 0;
            for (int j = 0; j < c.toks.size(); j++) {
                String t = c.toks.get(j);
                String next = j + 1 < c.toks.size() ? c.toks.get(j + 1) : "";
                Hit h = c.hits.get(j);
                if (h == null && stats.contains(t)) {
                    h = new Hit("stat", t);
                } else if (h == null && slots.contains(t)) {
                    h = new Hit("slot", t);
                }
                if (h != null) {
                    switch (h.kind) {
                        case "stop" -> stop = true;
                        case "mod" -> {
                            switch (h.value) {
                                case "offer" -> offers = true;
                                case "each" -> each = true;
                                case "dark" -> {
                                    dark = true;
                                    named.add("dark");
                                }
                                default -> spec.add(h.value);
                            }
                        }
                        case "scroll" -> {
                            scrollSlot = h.value.split(":")[0];
                            scrollStat = h.value.split(":")[1];
                        }
                        case "stat" -> {
                            if (!bare.isEmpty() && bare.get(bare.size() - 1)[1] == j - 1) {
                                spec.add(bare.remove(bare.size() - 1)[0] + " " + h.value);
                            } else {
                                stat = h.value;
                            }
                        }
                        case "slot" -> slot = h.value;
                        case "name" -> ids.addAll(slangIds.get(t));
                        case "cat" -> {
                            cat = Cat.valueOf(h.value);
                            scrollWord |= cat == Cat.SCROLL;
                        }
                        case "job" -> job = Integer.parseInt(h.value);
                        default -> {
                        }
                    }
                    if (Set.of("slot", "name", "cat").contains(h.kind)) {
                        named.addAll(List.of(t.split(" ")));
                    }
                    if (Set.of("scroll", "slot", "name", "cat", "stat").contains(h.kind)) {
                        seenItem = true;
                        itemEnd = j + 1;
                    }
                    continue;
                }
                long p = price(t, next);
                Matcher m;
                if (p > 0) {
                    price = p;
                    j += PRICE.matcher(t).matches() || GLUE_PRICE.matcher(t).matches() || !SUFFIX.matcher(next).matches() ? 0 : 1;
                } else if ((m = PCT.matcher(t)).matches()) {
                    pct = Integer.parseInt(m.group(1));
                } else if ((m = QTY.matcher(t)).matches()) {
                    qty = Integer.parseInt(m.group(m.group(1) != null ? 1 : m.group(2) != null ? 2 : 3));
                } else if ((m = LEVEL.matcher(t)).matches()) {
                    level = Integer.parseInt(m.group(1));
                } else if (Set.of("lvl", "lv", "level", "lev").contains(t) && NUM.matcher(next).matches()) {
                    level = Integer.parseInt(next);
                    j++;
                } else if (PLUS.matcher(t).matches() || t.matches("\\d_\\d")) {
                    spec.add(t.replace('_', '/'));
                } else if (NUM.matcher(t).matches() && t.length() <= 4) {
                    bare.add(new int[]{Integer.parseInt(t), j, seenItem ? 1 : 0});
                    if (NUM.matcher(t).matches() && next.equals("pc")) {
                        j++;
                    }
                } else if (t.equals("x") && NUM.matcher(next).matches()) {
                    qty = Integer.parseInt(next);
                    j++;
                } else if (!skip(t) && Character.isLetter(t.charAt(0))) {
                    words.add(t);
                    seenItem = true;
                    itemEnd = j + 1;
                }
            }
            c.itemEnd = itemEnd;
            boolean rate = bare.stream().anyMatch(b -> b[2] == 1 && SUCCESS.contains(b[0]));
            if (scrollSlot == null && ids.isEmpty() && (stat != null || slot != null)
                    && (scrollWord || pct > 0 || dark || stat != null && slot != null || slot != null && words.isEmpty() && rate)) {
                scrollSlot = slot;
                scrollStat = stat;
                words.remove("scroll");
            }
            boolean scroll = scrollSlot != null || scrollStat != null;
            for (int[] b : bare) {
                if (scroll && pct == 0 && b[2] == 1 && SUCCESS.contains(b[0])) {
                    pct = b[0];
                } else if (qty == 0 && b[0] > 0) {
                    qty = b[0];
                }
            }
            Cat outCat = cat;
            if (ids.isEmpty() && scroll) {
                ids = scrolls(scrollSlot, scrollStat, pct, dark);
                outCat = Cat.SCROLL;
            } else if (!words.isEmpty()) {
                List<String> all = new ArrayList<>(named);
                all.addAll(words);
                Set<Integer> found = byName(all);
                c.exact = exact.containsKey(String.join(" ", all));
                Cat want = cat;
                found.removeIf(id -> want != null && want != Cat.SCROLL && catOf(id) != want);
                if (ids.isEmpty() || !found.isEmpty() && ids.containsAll(found)) {
                    ids = found;
                }
            }
            if (stop && (!c.strong || ids.isEmpty())) {
                return null;
            }
            if (!ids.isEmpty() && pct > 0 && !scroll) {
                int want = pct;
                Set<Integer> exactRate = new LinkedHashSet<>(ids);
                exactRate.removeIf(id -> rates.getOrDefault(id, -1) != want);
                ids = exactRate.isEmpty() ? ids : exactRate;
            }
            if (!ids.isEmpty()) {
                outCat = catOf(ids.iterator().next());
            } else if (cat == null && slot != null && words.isEmpty()) {
                outCat = BotOrders.SLOTS.getOrDefault(slot, 0) < 130 ? Cat.ARMOR : Cat.WEAPON;
                spec.add(slot);
            } else if (cat == null) {
                if (!c.strong || words.isEmpty() && price == 0) {
                    return null;
                }
                outCat = Cat.UNKNOWN;
            }
            return new Order(0, 0, "", false, side, new Target(Set.copyOf(ids), outCat, job, level, pct, String.join(" ", spec)),
                    qty, price, each, offers, 0, 0, 0, raw);
        }
    }
}
