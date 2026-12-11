package server.bot.life;

import client.Character;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.Bot;
import server.bot.brain.BotBrain;
import server.bot.brain.BotBrainLlm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "where do i train at 30", "how do i get to perion": answered from the map data (BotZones, BotTravelMap), in the asked bot's voice, with real map names. No model:
 * a line the rules cannot read (no level, no map found) is left to the normal brain.
 */
public final class BotGuide {
    public enum Ask { TRAIN, ROUTE }

    record Q(Ask ask, int level, int map) {
    }

    /** The map knowledge the answer needs; tests stub it. */
    interface Maps {
        int named(String text, int from);

        List<Integer> trainable(int level, int from);

        List<Integer> route(int from, int to);

        String name(int map);
    }

    static final int MAX_STEPS = 4, MAX_MAPS = 2;
    private static final Pattern LEVEL = Pattern.compile("(?i)\\b(?:lv|lvl|level)\\.?\\s*(\\d{1,3})\\b|\\bat (\\d{1,3})\\b|\\b(\\d{1,3})\\s*(?:lv|lvl|level)\\b");
    private static final Pattern TRAIN = Pattern.compile("(?i)\\bwhere\\b.*\\b(?:train|training|level|lvl|grind|grinding|hunt|hunting|farm|farming|exp)\\b|\\b(?:best|good|nice|fast)\\s+(?:map|place|spot)s?\\b.*\\b(?:train|level|lvl|grind|hunt|farm|exp)|"
            + "\\b(?:where|what map)\\s+(?:do|can|should|would)\\s+(?:i|we)\\s+go\\b.*\\b(?:lv|lvl|level|\\d+)|\\bwhere to (?:train|level|lvl|grind|hunt)\\b");
    private static final Pattern GOTO = Pattern.compile("(?i)\\bhow\\s+(?:do|can|to|should|would)\\s+(?:i|we|u|you)?\\s*(?:get|go|travel|reach|find|walk)\\b|\\bhow\\s+to\\s+(?:get|go|reach)\\b|\\bwhere(?:'s|s| is| are)\\b|\\b(?:way|directions?|route)\\s+to\\b|\\bhow far is\\b");

    static volatile Maps maps = new Maps() {
        public int named(String text, int from) {
            return BotBrainLlm.mapNamed(text, from);
        }

        public List<Integer> trainable(int level, int from) {
            List<int[]> ranked = new ArrayList<>();
            for (int m : BotTravelMap.reach(from, false, true).keySet()) {
                List<Integer> mobs = BotTravelMap.node(m).mobs();
                if (mobs.isEmpty() || !BotZones.trainable(m, mobs) || !BotZones.fits(level, m)) {
                    continue;
                }
                int mean = (int) Math.round(mobs.stream().mapToInt(id -> BotTravelMap.mob(id).level()).average().orElse(0));
                ranked.add(new int[]{m, Math.abs(mean - level)});
            }
            ranked.sort(Comparator.<int[]>comparingInt(a -> a[1]).thenComparingInt(a -> Math.abs(a[0] - from)));
            return ranked.stream().limit(MAX_MAPS).map(a -> a[0]).toList();
        }

        public List<Integer> route(int from, int to) {
            List<BotTravel.Link> legs = BotTravelMap.route(from, to, true);
            return legs == null ? List.of() : legs.stream().map(BotTravel.Link::to).toList();
        }

        public String name(int map) {
            return BotGuide.name(map);
        }
    };

    static Executor pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-guide");
        t.setDaemon(true);
        return t;
    });

    private BotGuide() {
    }

    /** The map's name as the client shows it (String.wz Map.img), else its id. */
    static String name(int map) {
        Data names = DataProviderFactory.getDataProvider(WZFiles.STRING).getData("Map.img");
        for (Data region : names.getChildren()) {
            Data m = region.getChildByPath(Integer.toString(map));
            if (m != null) {
                String n = DataTool.getString("mapName", m, "");
                return n.isEmpty() ? DataTool.getString("streetName", m, Integer.toString(map)) : n;
            }
        }
        return Integer.toString(map);
    }

    /** What he asked, or null when the rules are not sure. */
    static Q read(String text, int level, int from, Maps m) {
        Matcher lv = LEVEL.matcher(text);
        int said = 0;
        if (lv.find()) {
            for (int i = 1; i <= 3 && said == 0; i++) {
                said = lv.group(i) == null ? 0 : Integer.parseInt(lv.group(i));
            }
        }
        if (TRAIN.matcher(text).find()) {
            int l = said > 0 && said <= 200 ? said : level;
            return new Q(Ask.TRAIN, l, from);
        }
        if (GOTO.matcher(text).find()) {
            int to = m.named(text, from);
            return to >= 0 && to != from ? new Q(Ask.ROUTE, 0, to) : null;
        }
        return null;
    }

    private static final String[] TRAIN_ONE = {"at %1$d id go %2$s", "%2$s is good at lvl %1$d", "try %2$s", "%2$s, thats where i'd train"};
    private static final String[] TRAIN_TWO = {"at %1$d try %2$s or %3$s", "%2$s or %3$s, both ok for lvl %1$d", "%2$s is good, %3$s if its crowded"};
    private static final String[] NONE = {"hmm dunno a good map for that lvl", "idk, not sure at that lvl"};
    private static final String[] NO_WAY = {"idk how to get there", "not sure how, sry"};
    private static final String[] DUNNO = {"idk sry", "no idea", "dunno"};

    /** The scripted answer; `bot` decides whether a shy one knows. */
    static String answer(Q q, int botId, int from, Maps m, Random r) {
        BotPersona.Persona ps = BotPersona.of(botId);
        if (ps.type() == BotPersona.Archetype.SHY && ps.talk() < 30 && r.nextInt(100) < 20) {
            return BotSocialLife.pick(DUNNO, r);
        }
        if (q.ask() == Ask.TRAIN) {
            List<Integer> t = m.trainable(q.level(), from);
            if (t.isEmpty()) {
                return BotSocialLife.pick(NONE, r);
            }
            return String.format(BotSocialLife.pick(t.size() == 1 ? TRAIN_ONE : TRAIN_TWO, r), q.level(), m.name(t.get(0)), t.size() > 1 ? m.name(t.get(1)) : "");
        }
        List<Integer> legs = m.route(from, q.map());
        if (legs.isEmpty()) {
            return BotSocialLife.pick(NO_WAY, r);
        }
        List<String> steps = new ArrayList<>();
        for (int to : legs.subList(0, Math.min(legs.size(), MAX_STEPS))) {
            steps.add(m.name(to));
        }
        return "from here go to " + String.join(", then ", steps) + (legs.size() > MAX_STEPS ? " and so on" : "");
    }

    /** A direction question to a bot he stands near: the nearest bot (or the named one) answers from the map data. */
    static boolean heard(Character speaker, String text, BotBrain.Chat chat, List<Bot> named) {
        Q q;
        try {
            q = read(text, speaker.getLevel(), speaker.getMapId(), maps);
        } catch (RuntimeException e) {
            return false;
        }
        Bot b = q == null ? null : BotSocialLife.nearest(speaker, named);
        if (b == null || b.bot() == null) {
            return false;
        }
        Character bot = b.bot();
        int from = speaker.getMapId();
        pool.execute(() -> {
            try {
                BotSocialLife.say(bot, speaker, chat, answer(q, bot.getId(), from, maps, Bot.rng()), "map guide: " + q.ask().name().toLowerCase());
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(BotGuide.class).debug("guide: {}", e.toString());
            }
        });
        return true;
    }
}
