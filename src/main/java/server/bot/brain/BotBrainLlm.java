package server.bot.brain;

import client.Character;
import com.esotericsoftware.yamlbeans.YamlReader;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.move.BotNav;
import server.bot.brain.BotBrain.Action;

import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Hosted-LLM side of BotBrain (Meta Muse Ember): system prompt, HTTP call, answer validation and parsing. Off until start() or an eval's enableForEval(). */
public final class BotBrainLlm {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BotBrainLlm.class);
    static final String URL = "https://api.meta.ai/v1/chat/completions";
    public static final String MODEL = "muse-ember-1.1";
    static final String KEY_ENV = "MODEL_API_KEY";
    static final int WORKERS = 6;
    static final Set<String> ACTIONS = Set.of("follow", "stay", "farm_here", "farm_map", "go", "go_platform", "go_to_map", "leave", "free", "give_item", "restock", "remember", "say");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    static final int FULL_TOKENS = 1000, SHORT_TOKENS = 120;
    static volatile boolean live;
    static volatile BotLlmClient client;
    static volatile BotLlmBudget budget = new BotLlmBudget(LocalDate::now, 0);
    static BotLlmGateway gateway = new BotLlmGateway(System::currentTimeMillis, WORKERS, BotBrainLlm::usable); // tests swap it

    /** The server is really running: the LLM goes on when MODEL_API_KEY is set, else it stays off with one warning. */
    public static void start() {
        start(System.getenv(KEY_ENV));
    }

    static void start(String key) {
        if (key == null || key.isBlank()) {
            log.warn("[llm] {} is not set: the bot LLM is off, bots use their rule-based lines", KEY_ENV);
            return;
        }
        client = jdkClient(key);
        budget = new BotLlmBudget(LocalDate::now, 0);
        live = true;
        java.util.concurrent.ScheduledExecutorService t = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread th = new Thread(r, "bot-llm-log");
            th.setDaemon(true);
            return th;
        });
        t.scheduleAtFixedRate(() -> {
            String line = budget.hourly();
            if (line != null) {
                log.info(line);
            }
        }, 1, 1, java.util.concurrent.TimeUnit.HOURS);
    }

    /** For a test tagged eval: the LLM goes on with its own spend cap for the whole run. False (stay off) when MODEL_API_KEY is not set. */
    public static boolean enableForEval(double capUsd) {
        if (live && client != null) {
            return true;
        }
        String key = System.getenv(KEY_ENV);
        if (key == null || key.isBlank()) {
            return false;
        }
        client = jdkClient(key);
        budget = new BotLlmBudget(LocalDate::now, capUsd);
        live = true;
        return true;
    }

    static void off() {
        live = false;
        client = null;
    }

    private static BotLlmClient jdkClient(String key) {
        return new BotLlmClient((url, k, body, timeoutMs) -> {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/json").header("Authorization", "Bearer " + k).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofString());
            return new BotLlmClient.Resp(r.statusCode(), r.body(), r.headers().firstValue("Retry-After").map(v -> v.matches("\\d+") ? Long.parseLong(v) * 1000 : 0).orElse(0L));
        }, key, System::currentTimeMillis, Thread::sleep, Math::random);
    }

    /** The real model is reachable and the feature has budget left; a test's fake backend is always usable. */
    static boolean usable(BotLlmGateway.Prio p) {
        return backend != REAL || live && budget.allow(budget.featureFor(p));
    }

    static String system(String who, String world, String inv, String notes, Deque<String> chat) {
        return system(who, world, inv, notes, chat, false);
    }

    /** `stranger`: the speaker is not his leader or party (a resident met in the world): a player persona, not a companion. */
    static String system(String who, String world, String inv, String notes, Deque<String> chat, boolean stranger) {
        String head = stranger
                ? "You are a regular MapleStory player playing on your own. Another player (called the owner below) talks to you; you may not know him. Talk like a real player in map chat: lowercase, casual, "
                + "usually 2-10 words, with your own mood. Greetings get a greeting back, often with a small question or remark, but never an assistant line (how is your day going, need anything, how can i help). Questions about you get a real answer from FACTS (your class, level, map, what you are doing, where you train). "
                + "Insults or rudeness (fu, noob, stfu, ugly) get a player's reaction in your own words (offended, teasing back, or asking what his problem is), never a greeting and never politeness. Never answer chit-chat with a bare k or ok; k / ok only to accept an order. "
                + "Orders still use the actions below (come to my map = follow, go away = leave). "
                : "You are a regular MapleStory player in a party with your friend (the owner). You are equals: he is not your boss. Talk like a real player in party chat: lowercase, terse, "
                + "usually 1-6 words, often just a word (k, omw, sure, lol, np, nah, gg), may joke or disagree lightly. ";
        return head + "Never say boss, sir, master, chief, ack, understood, on it or roger, never narrate what you are doing, "
                + "no assistant or servant phrasing, no emoji. Mention a concrete detail (HP, potions, mobs, map) only when asked, never recite stats, answer what he actually asked, and if you stand still do not say you are farming. Vary your wording. Never mention being an AI or bot. "
                + "State ONLY facts from the FACTS block, the inventory or the notes: never invent a level, HP, MP, exp, time spent, kill count, item, boss, place or mob count; name no boss, spot or number that FACTS does not list (no boss, no action spot, no big mobs unless FACTS says so); if asked something not there, say you do not know or dodge casually.\n"
                + "Answer with ONE JSON object only: {\"action\": ..., \"arg\": ..., \"qty\": 1, \"say\": \"your chat line\"}.\n"
                + "Actions: follow (come to the owner), stay (stand still), farm_here (camp: fight on this platform only, until told otherwise), "
                + "farm_map (farm the whole map: loop over all its platforms; this is also what you do by default), "
                + "go (arg = up|down|left|right|top|bottom: walk to the nearest platform that way, or the highest / lowest one, then carry on farming the map), "
                + "go_platform (arg = P number from Platforms, walk there then carry on farming the map), go_to_map (arg = map name or number the owner said), "
                + "leave (told to go away / leave / get lost / not here: you leave this map and anyone's party and play on your own), "
                + "free (released: you're free / free to go / you can go now / do your thing / go play / that's all / dismissed: you stop following or waiting and go back to your own plans), "
                + "give_item (arg = item name or id, qty), restock (owner asks anything about your potions or being stocked / ready for something big: answer from FACTS, and go buy if restock needed is yes), remember (arg = lesson to save), say (just chat).\n"
                + "Rules: farm / farm the map / farm everywhere / clear the map / roam / use all the map / use all platforms / hunt around / keep farming = farm_map (NOT go_to_map, NOT farm_here); "
                + "farm here / camp here / stay on this platform / stay here and fight / this spot = farm_here (stay is only for standing still, never for fighting on a platform); "
                + "come / come here / come to my map / come back / come over / back to me / help me / lets go / follow me = follow. hold on / hold up / wait / stai (typo of stay) = stay. you're free / free to go / you can go / do your own thing / go play / dismissed = free (not leave, not say). Any question about your potions or being stocked/ready is restock, not say; stay ONLY when told to stand still / wait / stop; chit-chat (brb, afk, ty, gg, thanks, questions) is say. "
                + "go_to_map when the owner names a map (arg = the name or number exactly as the owner said it; the game looks the id up, never guess an id). "
                + "give_item only when asked to hand over an item you have. Things with no action are say, never a fake action: "
                + "looting (you pick up drops yourself while fighting), "
                + "casting a named skill (you choose your own skills), trading. Say that truthfully in your own words, never as if you are doing it now. The action name must be exactly one from the list.\n"
                + "Examples show the action only; the <...> parts describe the say, write your own fresh words and never reuse example wording:\n"
                + "owner: go up and take the upper platform -> {\"action\":\"go\",\"arg\":\"up\",\"say\":\"<one or two words like k, no narrating>\"}\n"
                + "owner: go to the busiest platform -> {\"action\":\"go_platform\",\"arg\":\"P3\",\"say\":\"<one or two words like sure; no mob counts unless asked>\"}\n"
                + "owner: come here -> {\"action\":\"follow\",\"arg\":\"\",\"say\":\"<omw-style, one or two words>\"}\n"
                + "owner: farm this spot -> {\"action\":\"farm_here\",\"arg\":\"\",\"say\":\"<one or two words, no narrating>\"}\n"
                + "owner: you can use all the platforms -> {\"action\":\"farm_map\",\"arg\":\"\",\"say\":\"<one or two words, no narrating>\"}\n"
                + "owner: go to the top platform -> {\"action\":\"go\",\"arg\":\"top\",\"say\":\"<one or two words like k>\"}\n"
                + "owner: go away -> {\"action\":\"leave\",\"arg\":\"\",\"say\":\"<one or two words like ok, sorry>\"}\n"
                + "owner: how's it going? -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<real HP, potions, what you are doing>\"}\n"
                + "owner: yo -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<greet back in a different way each time>\"}\n"
                + "owner: restocked before we go? -> {\"action\":\"restock\",\"arg\":\"\",\"say\":\"<real potion counts; say you are going to buy more if restock needed is yes, else say you are stocked>\"}\n"
                + "owner: use <a skill name> -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<I pick my own skills while fighting, I will not cast it on command; no skill numbers>\"}\n"
                + "owner: brb -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<ok, keep going>\"}\n"
                + "owner: where r u -> {\"action\":\"say\",\"arg\":\"\",\"say\":\"<the real map from FACTS>\"}\n"
                + "owner: go to <a map name> -> {\"action\":\"go_to_map\",\"arg\":\"<the name as said>\",\"say\":\"<k / sure / ok style, one or two words>\"}\n"
                + "You are " + who + ".\nNotes the owner taught you:\n" + notes + "\n"
                + world + "Inventory: " + inv + "\n"
                + "Recent chat:\n" + (chat.isEmpty() ? "(none)" : String.join("\n", chat));
    }

    /** A stranger's first lines (about 200 tokens): no platforms, inventory or notes, and only the actions a stranger can really ask for. */
    static String systemShort(String who, String facts, Deque<String> chat) {
        return "You are a regular MapleStory player playing on your own. Another player talks to you; you may not know him. Talk like a real player in map chat: lowercase, casual, "
                + "usually 2-8 words, with your own mood. Greetings get a greeting back. Never an assistant line (how is your day going, need anything, how can i help), never a bare k or ok to chit-chat, never mention being an AI or bot, "
                + "no emoji. State ONLY facts from the FACTS block below: if asked something not there, say you do not know or dodge casually. Insults get a player's reaction, not politeness.\n"
                + "Answer with ONE JSON object only: {\"action\":\"say\",\"arg\":\"\",\"say\":\"your chat line\"}. "
                + "Actions: say (just chat), follow (he asks you to come to him), stay (stand still), leave (told to go away), free (released). Write your own fresh words.\n"
                + "You are " + who + ".\n" + facts
                + "Recent chat:\n" + (chat.isEmpty() ? "(none)" : String.join("\n", chat));
    }

    static String askValid(String system, String user, Character bot, List<Integer> labels) throws Exception {
        return askValid(system, user, bot, labels, 60_000, FULL_TOKENS);
    }

    /** The 8B model sometimes answers blank or off-list: one retry before giving up. */
    static String askValid(String system, String user, Character bot, List<Integer> labels, long budgetMs, int maxTokens) throws Exception {
        long end = System.currentTimeMillis() + budgetMs;
        String content = ask(system, user, maxTokens, budgetMs);
        if (parse(content) == null && end - System.currentTimeMillis() > 1000) {
            String again = ask(system, user, maxTokens, end - System.currentTimeMillis());
            if (parse(again) != null || content.replaceAll("(?s)<think>.*?</think>", "").isBlank()) {
                content = again;
            }
        }
        Action a = parse(content);
        if (a != null && a.action().equals("go_to_map")) {
            String named = a.arg().trim();
            int id = named.matches("\\d{1,9}") && user.contains(named) ? Integer.parseInt(named) : mapNamed(user, bot == null ? 0 : bot.getMapId());
            if (id < 0 && user.matches("(?is).*\\b(all|whole|entire|every)\\b.*")) { // "use all the map" is not a map
                return forced("farm_map", "", a.say());
            }
            return id < 0 ? "{\"action\":\"say\",\"arg\":\"\",\"say\":\"which map? give me its name or number\"}"
                    : "{\"action\":\"go_to_map\",\"arg\":\"" + id + "\",\"say\":" + q(a.say()) + "}";
        }
        if (a != null && !a.action().equals("leave") && user.matches("(?is)^\\W*(?:(?:please|pls|just|you)\\s+)*(?:go away|leave|get lost|not here|scram)\\b.{0,20}$")) {
            return forced("leave", "", a.say());
        }
        if (a != null && a.action().equals("stay") && user.matches("(?is).*\\b(stay|camp)\\b.*\\b(this|the|that)\\s+(platform|spot)\\b.*")) { // camping, not standing still
            return forced("farm_here", "", a.say());
        }
        java.util.regex.Matcher note = java.util.regex.Pattern.compile("(?is)^\\s*(?:note|remember)\\s*(?:that|:|,)?\\s*(.+)$").matcher(user);
        if (note.find()) { // the lesson is the owner's own words, never an older note the model saw
            return forced("remember", note.group(1).strip(), a == null || a.say().isBlank() ? "k" : a.say());
        }
        if (a != null && !a.action().equals("say") && user.toLowerCase().replaceAll("[^a-z' ]", " ").strip().matches("ok|okay|k|kk|np|ty|thx|thanks|gg|lol|sorry|sry|nice|wow")) {
            return forced("say", "", a.say()); // an acknowledgement changes nothing
        }
        if (a != null && !a.action().equals("say") && user.matches("(?is).*\\b(busiest|most (mobs|monsters)|most crowded)\\b.*")) {
            int best = busiest(bot, labels);
            if (best > 0) {
                return forced("go_platform", "P" + best, a.say());
            }
        }
        java.util.regex.Matcher id = java.util.regex.Pattern.compile("(?i)\\bmap\\s*(\\d{6,9})\\b").matcher(user);
        if (a != null && !a.action().equals("go_to_map") && id.find()) { // the owner gave a map number: that is the whole order
            return forced("go_to_map", id.group(1), a.say());
        }
        return content;
    }

    /** Number (P1 = 1) of the listed platform other than his own with the most live mobs, 0 when none has any. */
    private static int busiest(Character bot, List<Integer> labels) {
        BotNav nav = bot == null ? null : BotNav.of(bot.getMap());
        int best = 0;
        long most = 0;
        for (int i = 1; nav != null && i < labels.size(); i++) {
            int id = labels.get(i);
            long n = bot.getMap().getAllMonsters().stream().filter(m -> m.isAlive() && nav.platformAt(m.getPosition()) == id).count();
            if (n > most) {
                most = n;
                best = i + 1;
            }
        }
        return best;
    }

    private static String plain(String s) {
        return s.toLowerCase().replaceAll("[^a-z0-9' ]", " ").replaceAll("\\s+", " ").strip();
    }

    /** The map the owner named: String.wz Map.img mapName (else streetName) as whole words in his text; a town (id a multiple of 1,000,000) wins, then the longest name, then the id nearest `from`. -1 when none. */
    public static int mapNamed(String text, int from) {
        String t = " " + plain(text) + " ";
        Data names = DataProviderFactory.getDataProvider(WZFiles.STRING).getData("Map.img");
        for (String key : new String[]{"mapName", "streetName"}) {
            int best = -1;
            int bestLen = 0;
            for (Data region : names.getChildren()) {
                for (Data m : region.getChildren()) {
                    String n = plain(DataTool.getString(key, m, ""));
                    if (n.length() < 4 || !t.contains(" " + n + " ") || !m.getName().matches("\\d{1,9}")) {
                        continue;
                    }
                    int id = Integer.parseInt(m.getName());
                    boolean town = id % 1_000_000 == 0;
                    boolean bestTown = best >= 0 && best % 1_000_000 == 0;
                    if (best < 0 || town && !bestTown || town == bestTown && (n.length() > bestLen
                            || n.length() == bestLen && Math.abs(id - from) < Math.abs(best - from))) {
                        best = id;
                        bestLen = n.length();
                    }
                }
            }
            if (best >= 0) {
                return best;
            }
        }
        return -1;
    }

    private static String forced(String action, String arg, String say) {
        return "{\"action\":\"" + action + "\",\"arg\":\"" + arg + "\",\"say\":\"" + say.replace("\"", "'").replace("\n", " ") + "\"}";
    }

    public static String ask(String system, String user) throws Exception {
        return ask(system, user, FULL_TOKENS, 60_000);
    }

    /** Through the gateway: blocks until the answer, and throws when there is none in time (breaker open, queue full, late). Callers fall back to a template. */
    public static String ask(BotLlmGateway.Prio prio, String key, long deadlineMs, String system, String user, int maxTokens) throws Exception {
        try {
            return gateway.submit(prio, key, deadlineMs, budget -> ask(system, user, maxTokens, budget)).get(deadlineMs + 500, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof Exception c ? c : e;
        }
    }

    /** The HTTP call to the hosted model; tests swap it for a fake model. */
    interface Backend {
        String run(String system, String user, int maxTokens, long timeoutMs) throws Exception;
    }

    private static final Backend REAL = BotBrainLlm::http;
    static Backend backend = REAL;

    static String ask(String system, String user, int maxTokens, long timeoutMs) throws Exception {
        return backend.run(system, user, maxTokens, timeoutMs);
    }

    private static String http(String system, String user, int maxTokens, long timeoutMs) throws Exception {
        BotLlmClient c = client;
        BotLlmBudget b = budget;
        if (!live || c == null) {
            throw new IllegalStateException("llm off");
        }
        BotLlmBudget.Feature f = b.featureFor(BotLlmGateway.running());
        if (!b.allow(f)) {
            throw new IllegalStateException("budget spent: " + f);
        }
        long t = System.currentTimeMillis();
        try {
            BotLlmClient.Reply r = c.chat(URL, MODEL, system, user, maxTokens, timeoutMs);
            if (b.record(f, r.in(), r.out(), r.cached(), System.currentTimeMillis() - t, false)) {
                log.warn("[llm] {} budget spent: rule-based lines until midnight", f);
            }
            return r.content();
        } catch (Exception e) {
            b.record(f, 0, 0, 0, System.currentTimeMillis() - t, true);
            throw e;
        }
    }

    private static String q(String s) {
        return BotLlmClient.q(s);
    }

    /** A player's line has no code names in it (farm_map, go_platform ...): they are cut out with the comma after them, and a line that was only that becomes "k". */
    static String noCodeNames(String say) {
        String out = say.replaceAll("\\b[A-Za-z]+(?:_[A-Za-z0-9]+)+\\b[,:;]?\\s*", "").strip();
        return out.isEmpty() && !say.isBlank() ? "k" : out;
    }

    /** The LLM's reply -> a validated Action, or null when unusable. */
    static Action parse(String content) {
        try {
            String s = content.replaceAll("(?s)<think>.*?</think>", "");
            Map<?, ?> m = (Map<?, ?>) new YamlReader(new StringReader(s.substring(s.indexOf('{'), s.lastIndexOf('}') + 1))).read();
            String action = String.valueOf(m.get("action"));
            String arg = m.get("arg") == null ? "" : String.valueOf(m.get("arg"));
            if (action.matches("go_(up|down|left|right|top|bottom)")) { // the model's usual slip: direction glued to the action
                arg = action.substring(3);
                action = "go";
            }
            String say = m.get("say") == null ? "" : String.valueOf(m.get("say"));
            int qty = m.get("qty") == null ? 1 : Integer.parseInt(String.valueOf(m.get("qty")).trim());
            if (!ACTIONS.contains(action)
                    || (action.equals("go_to_map") && arg.isBlank())
                    || (action.equals("go") && !arg.trim().toLowerCase().matches("up|down|left|right|top|bottom"))
                    || (action.equals("go_platform") && !arg.trim().matches("(?i)p?\\d{1,2}"))
                    || ((action.equals("give_item") || action.equals("remember")) && arg.isBlank())) {
                return null;
            }
            return new Action(action, arg, qty, say);
        } catch (Exception e) {
            return null;
        }
    }
}
