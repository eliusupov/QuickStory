package server.bot.shop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** What the crafting NPCs charge: each script lists itemSet / matSet / matQtySet / costSet arrays in step; one recipe per item. */
final class BotRecipes {
    private BotRecipes() {
    }

    record Recipe(int item, long fee, Map<Integer, Integer> mats) {
    }

    private static final Pattern ENTRY = Pattern.compile("\\[[^\\]]*\\]|-?\\d+");
    private static final Pattern NUM = Pattern.compile("\\d+");
    private static List<Recipe> all;

    private static List<List<List<Integer>>> arrays(String js, String name) {
        List<List<List<Integer>>> out = new ArrayList<>();
        Matcher m = Pattern.compile("var " + name + "\\s*=\\s*\\[(.*?)\\];", Pattern.DOTALL).matcher(js);
        while (m.find()) {
            List<List<Integer>> entries = new ArrayList<>();
            Matcher e = ENTRY.matcher(m.group(1));
            while (e.find()) {
                List<Integer> nums = new ArrayList<>();
                Matcher n = NUM.matcher(e.group());
                while (n.find()) {
                    nums.add(Integer.parseInt(n.group()));
                }
                entries.add(nums);
            }
            out.add(entries);
        }
        return out;
    }

    static List<Recipe> parse(String js) {
        List<List<List<Integer>>> items = arrays(js, "itemSet"), mats = arrays(js, "matSet"), qtys = arrays(js, "matQtySet"), costs = arrays(js, "costSet");
        List<Recipe> out = new ArrayList<>();
        if (items.size() != mats.size() || items.size() != qtys.size() || items.size() != costs.size()) {
            return out;
        }
        for (int k = 0; k < items.size(); k++) {
            List<List<Integer>> it = items.get(k), ma = mats.get(k), qt = qtys.get(k), co = costs.get(k);
            if (it.size() != ma.size() || it.size() != qt.size() || it.size() != co.size()) {
                continue;
            }
            for (int i = 0; i < it.size(); i++) {
                List<Integer> m = ma.get(i), q = qt.get(i);
                if (it.get(i).size() != 1 || m.isEmpty() || m.size() != q.size()) {
                    continue;
                }
                Map<Integer, Integer> need = new LinkedHashMap<>();
                for (int j = 0; j < m.size(); j++) {
                    need.merge(m.get(j), q.get(j), Integer::sum);
                }
                out.add(new Recipe(it.get(i).get(0), co.get(i).isEmpty() ? 0 : co.get(i).get(0), need));
            }
        }
        return out;
    }

    static synchronized List<Recipe> all() {
        if (all != null) {
            return all;
        }
        List<Recipe> out = new ArrayList<>();
        Path dir = Path.of("scripts", "npc");
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                for (Path f : files.filter(p -> p.toString().endsWith(".js")).toList()) {
                    out.addAll(parse(Files.readString(f)));
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        all = out;
        return out;
    }
}
