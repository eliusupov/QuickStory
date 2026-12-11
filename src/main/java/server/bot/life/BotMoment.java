package server.bot.life;

import client.Character;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotHooks;
import server.bot.BotRoster;
import server.bot.BotTalk;
import server.bot.brain.BotBrainLlm;
import server.bot.brain.BotLlmGateway;
import server.bot.brain.BotVoice;
import server.bot.shop.BotWorth;

import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Emotional moments (I3): a scroll boom on a valuable item, a 10% success, a rare drop, a level-up, a death. A real player on his screen gets ONE model line (DIRECT, the fast path, the
 * item's value from BotWorth read-only), in persona; anyone else a scripted line or silence. The model never decides anything: it only words the moment, and any failure falls back to the script.
 */
public final class BotMoment {
    public enum Moment { BOOM, TEN, RARE, LEVEL, DEATH }

    // behaviour, not game data
    static final long VALUABLE = 500_000, BOT_GAP_MS = 5 * 60_000L, MAP_GAP_MS = 60_000L, LLM_MS = 4_000;
    static final int MAX_TOKENS = 60, TEN_PCT = 10, MAX_WORDS = 14;
    private static final Map<Moment, Integer> CHANCE = Map.of(Moment.BOOM, 100, Moment.TEN, 100, Moment.RARE, 100, Moment.LEVEL, 15, Moment.DEATH, 30);
    private static final Map<Moment, Integer> SCRIPTED = Map.of(Moment.BOOM, 30, Moment.TEN, 30, Moment.RARE, 30, Moment.LEVEL, 10, Moment.DEATH, 10);

    /** What the moment reads from the world; tests stub it. */
    interface Scene {
        boolean realNear(Character bot);

        boolean anyoneNear(Character bot);

        long fair(int itemId);

        int scrollSuccess(int scrollId);

        String itemName(int itemId);
    }

    /** The one model line; tests stub it. */
    interface Llm {
        String line(String key, String system, String user) throws Exception;
    }

    static volatile Scene scene = new Scene() {
        public boolean realNear(Character bot) {
            return near(bot, true);
        }

        public boolean anyoneNear(Character bot) {
            return near(bot, false);
        }

        public long fair(int itemId) {
            return BotWorth.quote(ItemInformationProvider.getInstance().getEquipById(itemId), null).fair();
        }

        public int scrollSuccess(int scrollId) {
            Map<String, Integer> m = ItemInformationProvider.getInstance().getEquipStats(scrollId);
            return m == null ? 100 : m.getOrDefault("success", 100);
        }

        public String itemName(int itemId) {
            return ItemInformationProvider.getInstance().getName(itemId);
        }
    };
    static volatile Llm llm = (key, system, user) -> BotBrainLlm.ask(BotLlmGateway.Prio.DIRECT, key, LLM_MS, system, user, MAX_TOKENS);
    static volatile Executor pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-moment");
        t.setDaemon(true);
        return t;
    });

    private static final Map<Integer, Long> BOT_LAST = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> MAP_LAST = new ConcurrentHashMap<>();

    private BotMoment() {
    }

    static void clear() {
        BOT_LAST.clear();
        MAP_LAST.clear();
    }

    private static boolean near(Character bot, boolean realOnly) {
        for (Character p : bot.getMap().getAllPlayers()) {
            if (p != bot && (!realOnly || !(p.getClient() instanceof BotClient)) && Math.abs(p.getPosition().x - bot.getPosition().x) <= BotHooks.SCREEN_W
                    && Math.abs(p.getPosition().y - bot.getPosition().y) <= BotHooks.SCREEN_H) {
                return true;
            }
        }
        return false;
    }

    /** Called for every bot event on his tick: cheap, the rest runs on the pool. */
    static void event(Character c, BotEvents.Kind k, int a, int b, int c2, int d) {
        Moment m = switch (k) {
            case SCROLL -> c2 == 2 ? Moment.BOOM : c2 == 1 ? Moment.TEN : null;
            case LOOT_RARE -> Moment.RARE;
            case LEVEL -> Moment.LEVEL;
            case DEATH -> Moment.DEATH;
            default -> null;
        };
        if (m == null || c == null || !BotRoster.BOTS.containsKey(c.getId())) {
            return;
        }
        int item = k == BotEvents.Kind.SCROLL ? b : k == BotEvents.Kind.LOOT_RARE ? a : 0;
        int scroll = k == BotEvents.Kind.SCROLL ? a : 0;
        pool.execute(() -> {
            try {
                run(c, m, item, scroll, BotClock.now(), Bot.rng());
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(BotMoment.class).debug("moment: {}", e.toString());
            }
        });
    }

    /** True when this moment is worth a line: the item's value, or a 10% scroll. */
    static Moment judge(Moment m, int item, int scroll, Scene s) {
        return switch (m) {
            case BOOM, RARE -> s.fair(item) >= VALUABLE ? m : null;
            case TEN -> s.scrollSuccess(scroll) <= TEN_PCT ? m : null;
            default -> m;
        };
    }

    /** Decides and speaks; returns "llm", "script" or null (silence). */
    static String run(Character bot, Moment m, int item, int scroll, long now, Random r) {
        Moment real = judge(m, item, scroll, scene);
        Long last = BOT_LAST.get(bot.getId());
        if (real == null || last != null && now - last < BOT_GAP_MS || r.nextInt(100) >= CHANCE.get(real)) {
            return null;
        }
        boolean player = scene.realNear(bot);
        String line = null, how = "script";
        if (player && mapFree(bot.getMapId(), now)) {
            line = word(bot, real, item, r);
            how = "llm";
        }
        if (line == null) {
            if (!scene.anyoneNear(bot) || r.nextInt(100) >= SCRIPTED.get(real)) {
                return null;
            }
            line = script(real, r);
            how = "script";
        }
        BOT_LAST.put(bot.getId(), now);
        BotTalk.how(how + " moment " + real.name().toLowerCase());
        BotSocialLife.talk.map(bot, null, line);
        return how;
    }

    private static synchronized boolean mapFree(int map, long now) {
        Long last = MAP_LAST.get(map);
        if (last != null && now - last < MAP_GAP_MS) {
            return false;
        }
        MAP_LAST.put(map, now);
        return true;
    }

    private static final Map<Moment, String[]> SCRIPT = Map.of(
            Moment.BOOM, new String[]{"noooo", "my item!!", "rip", "i quit lol", "why", "ugh boomed"},
            Moment.TEN, new String[]{"10% PASSED", "omg 10% worked", "no way 10%", "lets goooo"},
            Moment.RARE, new String[]{"omg what a drop", "nice drop!", "wow rare"},
            Moment.LEVEL, new String[]{"lvl up!", "ding", "yay lvl"},
            Moment.DEATH, new String[]{"ugh died", "rip", "noo died", "lol dead"});

    static String script(Moment m, Random r) {
        return BotSocialLife.pick(SCRIPT.get(m), r);
    }

    private static final Map<BotPersona.Archetype, String> SAYS = Map.of(
            BotPersona.Archetype.CHILL, "relaxed and easygoing", BotPersona.Archetype.GRINDER, "all business, very short", BotPersona.Archetype.MERCHANT, "a trader who thinks in mesos",
            BotPersona.Archetype.SOCIAL, "chatty and friendly", BotPersona.Archetype.SHY, "quiet and a bit shy", BotPersona.Archetype.JOKER, "a joker who never takes things seriously",
            BotPersona.Archetype.VET, "an old hand, patient", BotPersona.Archetype.FASHION, "into looks and cute gear");

    static String system(int botId) {
        BotPersona.Persona p = BotPersona.of(botId);
        return "You are a regular MapleStory player, " + SAYS.get(p.type()) + ". Something just happened to you and another player is standing next to you. React out loud in map chat: "
                + "lowercase, casual, 2-8 words, your own mood, no quotes, no emoji. Never mention being an AI or a bot, never an assistant line. Answer with the chat line only.";
    }

    static String user(Moment m, String item, long fair, int level) {
        String worth = fair >= 1_000_000 ? String.format("%.1fm", fair / 1_000_000.0) : fair / 1_000 + "k";
        return switch (m) {
            case BOOM -> "Your scroll just boomed and your " + item + " (worth about " + worth + " mesos) is gone.";
            case TEN -> "Your 10% scroll just passed on your " + item + " (worth about " + worth + " mesos).";
            case RARE -> "You just picked up a rare drop: " + item + " (worth about " + worth + " mesos).";
            case LEVEL -> "You just reached level " + level + ".";
            case DEATH -> "You just died.";
        };
    }

    /** One model call; null when the model is off, slow, over budget or off-voice, so the caller falls back to the script. */
    private static String word(Character bot, Moment m, int item, Random r) {
        try {
            boolean has = item > 0;
            String name = has ? scene.itemName(item) : "";
            long fair = has ? scene.fair(item) : 0;
            String out = llm.line("moment:" + bot.getId(), system(bot.getId()), user(m, name, fair, bot.getLevel()));
            return clean(out);
        } catch (Exception e) {
            return null;
        }
    }

    /** The model's text as one chat line, or null when it is empty, long, or not what a player types. */
    static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replaceAll("(?s)<think>.*?</think>", "").strip();
        int nl = s.indexOf('\n');
        s = (nl > 0 ? s.substring(0, nl) : s).replaceAll("^[\"'`]+|[\"'`]+$", "").strip();
        return s.isEmpty() || s.split("\\s+").length > MAX_WORDS || BotVoice.rejects(s) ? null : s;
    }
}
