package server.bot.life;

import server.bot.life.BotLook.Offer;
import server.bot.life.BotStyle.Theme;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntFunction;

/**
 * The cash shop read as outfits: named sets (one name on a hat, an outfit and more: Guan Yu, Mesoranger, SF Ninja) and colour
 * families, from the on-sale items' String.wz names. Items added to the shop later join on their own; bot/cash-looks.tsv fixes
 * what the names get wrong and adds items to the themes.
 */
final class BotWardrobe {
    // behaviour, not game data: name words read as a colour family
    private static final Map<String, String> COLOURS = new HashMap<>();
    static {
        String[][] families = {
                {"black", "black", "dark"}, {"white", "white", "snow", "ivory"}, {"grey", "grey", "gray", "silver"},
                {"red", "red", "maroon", "wine", "ruby", "crimson", "scarlet"}, {"pink", "pink", "rose"}, {"orange", "orange"},
                {"yellow", "yellow", "gold", "golden", "canary"}, {"green", "green", "lime", "olive", "apple", "mint"},
                {"blue", "blue", "navy", "sky", "azure", "aqua", "sapphire", "denim", "jeans"}, {"purple", "purple", "violet", "lavender"},
                {"brown", "brown", "beige", "khaki"}};
        for (String[] f : families) {
            for (int i = 1; i < f.length; i++) {
                COLOURS.put(f[i], f[0]);
            }
        }
    }
    private static final Set<String> NEUTRAL = Set.of("black", "white", "grey");
    private static final Set<String> FILLER = Set.of("male", "female", "m", "f", "for", "transformation", "the", "of", "a", "w", "with", "and");
    private static final int HAT = 100, TOP = 104, OVERALL = 105;

    private static volatile Rules rules;
    private static volatile BotWardrobe last;

    /** The tsv: sets to add or drop, colours, items never worn, items added to a theme. */
    record Rules(Map<String, Set<Integer>> sets, Set<String> noSets, Map<Integer, String> colours, Set<Integer> skip, Map<Theme, Set<Integer>> themes) {
        static Rules parse(List<String> lines) {
            Rules r = new Rules(new TreeMap<>(), new HashSet<>(), new HashMap<>(), new HashSet<>(), new EnumMap<>(Theme.class));
            for (String line : lines) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split("\t");
                String kind = f[0].trim(), key = f.length > 1 ? f[1].trim().toLowerCase() : "";
                List<Integer> ids = f.length > 2 ? Arrays.stream(f[2].trim().split("\\s+")).filter(s -> !s.isEmpty()).map(Integer::valueOf).toList() : List.of();
                switch (kind) {
                    case "set" -> r.sets.computeIfAbsent(key, k -> new TreeSet<>()).addAll(ids);
                    case "noset" -> r.noSets.add(key);
                    case "colour" -> ids.forEach(id -> r.colours.put(id, key));
                    case "skip" -> r.skip.addAll(ids);
                    case "theme" -> r.themes.computeIfAbsent(Theme.valueOf(key.toUpperCase()), t -> new HashSet<>()).addAll(ids);
                    default -> throw new IllegalArgumentException("cash-looks.tsv: unknown kind " + kind);
                }
            }
            return r;
        }
    }

    /** One look: the pools each slot is picked from (the first with a piece wins), and whether the hat is the Transparent Hat. */
    record Look(List<Set<Integer>> tiers, boolean seeThroughHat) {
    }

    private final Collection<Offer> offers;
    private final Map<Integer, Integer> gender = new HashMap<>();
    final Map<String, Set<Integer>> sets = new TreeMap<>();
    final Map<Integer, String> colour = new HashMap<>();
    final Set<Integer> seeThroughHats = new TreeSet<>();
    private final Set<Integer> skip;

    BotWardrobe(Collection<Offer> offers, IntFunction<String> names, Rules r) {
        this.offers = offers;
        this.skip = r.skip();
        Map<String, Set<Integer>> found = new TreeMap<>();
        for (Offer o : offers) {
            int id = o.itemId();
            if (id / 1000000 != 1 || r.skip().contains(id)) {
                continue;
            }
            gender.merge(id, o.gender(), (a, b) -> a == b ? a : 2);
            String name = names.apply(id);
            if (name == null) {
                continue;
            }
            List<String> words = Arrays.stream(name.toLowerCase().split("[^a-z0-9']+")).filter(w -> !w.isEmpty()).map(w -> w.endsWith("'s") ? w.substring(0, w.length() - 2) : w).toList();
            words.stream().filter(COLOURS::containsKey).findFirst().ifPresent(w -> colour.put(id, COLOURS.get(w)));
            if (words.contains("transparent")) {
                if (id / 10000 == HAT) {
                    seeThroughHats.add(id);
                }
                continue;
            }
            List<String> stem = words.stream().filter(w -> !COLOURS.containsKey(w) && !FILLER.contains(w)).toList();
            for (int k = 1; k <= 2 && k <= stem.size(); k++) {
                found.computeIfAbsent(String.join(" ", stem.subList(0, k)), x -> new TreeSet<>()).add(id);
            }
        }
        colour.putAll(r.colours());
        found.entrySet().removeIf(e -> !outfit(e.getValue()));
        found.keySet().removeIf(k -> !k.contains(" ") && found.keySet().stream().anyMatch(k2 -> k2.startsWith(k + " ")));
        found.keySet().removeAll(r.noSets());
        sets.putAll(found);
        r.sets().forEach((k, ids) -> sets.computeIfAbsent(k, x -> new TreeSet<>()).addAll(ids));
    }

    /** The shop's wardrobe, read once per catalog. */
    static BotWardrobe of(Collection<Offer> offers, IntFunction<String> names) {
        BotWardrobe w = last;
        if (w == null || w.offers != offers) {
            last = w = new BotWardrobe(offers, names, rules());
        }
        return w;
    }

    static Rules rules() {
        Rules r = rules;
        if (r == null) {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(BotWardrobe.class.getResourceAsStream("/bot/cash-looks.tsv"), StandardCharsets.UTF_8))) {
                rules = r = Rules.parse(in.lines().toList());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return r;
    }

    /** His theme's pieces with the tsv's additions, less what is never worn. */
    static Set<Integer> themed(Theme t) {
        Rules r = rules();
        Set<Integer> ids = new HashSet<>();
        Arrays.stream(t.items).forEach(ids::add);
        ids.addAll(r.themes().getOrDefault(t, Set.of()));
        ids.removeAll(r.skip());
        return ids;
    }

    /** A set: hat and outfit (top or overall) and a third slot. */
    private static boolean outfit(Set<Integer> ids) {
        Set<Integer> slots = new HashSet<>();
        ids.forEach(id -> slots.add(id / 10000));
        return slots.size() >= 3 && slots.contains(HAT) && (slots.contains(TOP) || slots.contains(OVERALL));
    }

    private boolean wears(int id, int g) {
        int og = gender.getOrDefault(id, 2);
        return (og == 2 || og == g) && BotStyle.suits(id, g);
    }

    private Set<Integer> wearable(Collection<Integer> ids, int g) {
        Set<Integer> out = new TreeSet<>();
        ids.stream().filter(id -> wears(id, g)).forEach(out::add);
        return out;
    }

    /** Per gender, built once: the sets he can wear, each colour family's pieces, the neutrals. */
    private record Fit(List<Set<Integer>> sets, Map<String, Set<Integer>> colours, Set<Integer> neutral) {
    }

    private final Fit[] fit = new Fit[2];

    private Fit fit(int g) {
        Fit f = fit[g];
        if (f == null) {
            Map<String, Set<Integer>> byColour = new TreeMap<>();
            colour.forEach((id, c) -> {
                if (gender.containsKey(id) && !skip.contains(id) && wears(id, g)) {
                    byColour.computeIfAbsent(c, x -> new TreeSet<>()).add(id);
                }
            });
            Set<Integer> neutral = new TreeSet<>();
            NEUTRAL.forEach(c -> neutral.addAll(byColour.getOrDefault(c, Set.of())));
            byColour.values().removeIf(ids -> !outfit(ids));
            fit[g] = f = new Fit(sets.values().stream().map(ids -> wearable(ids, g)).filter(BotWardrobe::outfit).toList(), byColour, neutral);
        }
        return f;
    }

    /** His look for that kind: a set is one seeded named set he can wear (one colour of it when it comes in several), then the neutrals; a colour look is one family, then the neutrals. Null: nothing fits him (his theme then). */
    Look look(BotStyle.Kind kind, long seed, int g) {
        Fit f = fit(g);
        Random rnd = new Random(seed * 0x9E3779B97F4A7C15L + 11);
        if (kind == BotStyle.Kind.SET && !f.sets().isEmpty()) {
            Set<Integer> set = f.sets().get(rnd.nextInt(f.sets().size()));
            List<String> tones = set.stream().map(colour::get).filter(c -> c != null).distinct().sorted().toList();
            String tone = tones.isEmpty() ? null : tones.get(rnd.nextInt(tones.size()));
            Set<Integer> mine = new TreeSet<>(set);
            mine.removeIf(id -> tone != null && colour.containsKey(id) && !tone.equals(colour.get(id)));
            return new Look(List.of(mine, set, f.neutral()), false);
        }
        if (kind == BotStyle.Kind.COLOUR && !f.colours().isEmpty()) {
            List<String> fams = new ArrayList<>(f.colours().keySet());
            return new Look(List.of(f.colours().get(fams.get(rnd.nextInt(fams.size()))), f.neutral()), BotStyle.seeThrough(seed));
        }
        return null;
    }
}
