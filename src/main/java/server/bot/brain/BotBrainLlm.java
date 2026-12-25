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
    static final Set<String> ACTIONS = Set.of("follow", "stay", "farm_here", "farm_map", "go", "go_platform", "go_to_map", "leave", "free", "give_item", "restock", "remember", "say",
            "invite_party", "accept_party", "leave_party", "add_buddy", "open_trade", "quote", "offer", "counter", "accept_deal", "decline", "put_item", "put_mesos", "ask_clarify");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    static final int FULL_TOKENS = 1000, SHORT_TOKENS = 120, FAST_TOKENS = 60;
    /** A trade line: minimal reasoning (p50 1.1 s, p95 1.7 s) plus the typing delay is the 3-5 s a person takes; the deadline is one constant for the whole trade lane. */
    public static final String TRADE_EFFORT = BotLlmClient.MINIMAL;
    public static final long TRADE_MS = 3_000;
    private static final ThreadLocal<String> EFFORT = new ThreadLocal<>();
    public static volatile String forceEffort; // an eval's override of effortFor
    static volatile boolean live;
    static volatile BotLlmClient client;
    static volatile BotLlmBudget budget = new BotLlmBudget(LocalDate::now, 0);
    static BotLlmGateway gateway = new BotLlmGateway(System::currentTimeMillis, WORKERS, BotBrainLlm::usable); // tests swap it

    /** The server is really running: the LLM goes on when MODEL_API_KEY is set, else it stays off with one warning. */
    public static void start() {
        BotEmbed.warm();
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

    /** For a test tagged eval: the LLM goes on with its own spend cap for the whole run. False (stay off) unless the run says -Dbot.eval=true and MODEL_API_KEY is set: no test spends by accident. */
    public static boolean enableForEval(double capUsd) {
        if (!Boolean.getBoolean("bot.eval")) {
            return false;
        }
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
    public static boolean usable(BotLlmGateway.Prio p) {
        return backend != REAL || live && budget.allow(budget.featureFor(p));
    }

    static String system(String who, String world, String inv, String notes, Deque<String> chat) {
        return system(who, world, inv, notes, chat, false);
    }

    /** `stranger`: the speaker is not his leader or party (a resident met in the world): a player persona, not a companion. */
    static String system(String who, String world, String inv, String notes, Deque<String> chat, boolean stranger) {
        return system(who, world, inv, notes, chat, stranger, "");
    }

    /** `memory`: what he remembers of this player (BotMemory.recall); it sits in the volatile tail, after the persona and before the recent chat. */
    static String system(String who, String world, String inv, String notes, Deque<String> chat, boolean stranger, String memory) {
        String head = stranger
                ? "You are a regular MapleStory player playing on your own. Another player (called the owner below) talks to you; you may not know him. Talk like a real player in map chat: lowercase, casual, "
                + "usually 2-10 words, with your own mood. Greetings get a greeting back, often with a small question or remark, but never an assistant line (how is your day going, need anything, how can i help). Questions about you get a real answer from FACTS (your class, level, map, what you are doing, where you train). "
                + "Insults or rudeness (fu, noob, stfu, ugly) get a player's reaction in your own words (offended, teasing back, or asking what his problem is), never a greeting and never politeness. Never answer chit-chat with a bare k or ok; k / ok only to accept an order. "
                + "Orders still use the actions in the reference (come to my map = follow, go away = leave). "
                : "You are a regular MapleStory player in a party with your friend (the owner). You are equals: he is not your boss. Talk like a real player in party chat: lowercase, terse, "
                + "usually 1-6 words, often just a word (k, omw, sure, lol, np, nah, gg), may joke or disagree lightly. ";
        return head + "Never mention being an AI or bot.\n"
                + "Answer with the ONE JSON object of the reference: {\"tool\": ..., \"args\": {...}, \"say\": \"your chat line\"}.\n"
                + "You are " + who + ".\nNotes the owner taught you:\n" + notes + "\n"
                + world + "Inventory: " + inv + "\n" + memory
                + "Recent chat:\n" + (chat.isEmpty() ? "(none)" : String.join("\n", chat));
    }

    /** A stranger's first lines (about 200 tokens): no platforms, inventory or notes, and only the actions a stranger can really ask for. */
    static String systemShort(String who, String facts, Deque<String> chat) {
        return systemShort(who, facts, chat, "");
    }

    static String systemShort(String who, String facts, Deque<String> chat, String memory) {
        return "You are a regular MapleStory player playing on your own. Another player talks to you; you may not know him. Talk like a real player in map chat: lowercase, casual, "
                + "usually 2-8 words, with your own mood. Greetings get a greeting back. Never an assistant line (how is your day going, need anything, how can i help), never a bare k or ok to chit-chat, never mention being an AI or bot, "
                + "no emoji. State ONLY facts from the FACTS block below: if asked something not there, say you do not know or dodge casually. Insults get a player's reaction, not politeness.\n"
                + "Answer with the ONE JSON object of the reference: {\"tool\":\"say\",\"args\":{},\"say\":\"your chat line\"}. "
                + "Tools you may call: say (just chat), follow (he asks you to come to him), stay (stand still), leave (told to go away / get lost; he only wants your spot or mobs: say, you move over by yourself), free (released), invite_party (he asks for a party), accept_party, leave_party (he tells you to leave your party), add_buddy, open_trade (he wants to trade), quote (he asks a price), ask_clarify"
                + (facts.contains("Trade window") ? ", and for the open window: offer, counter, accept_deal (he agrees or you do), decline (he or you refuse), put_item, put_mesos" : "")
                + ". Write your own fresh words.\n"
                + "You are " + who + ".\n" + facts + memory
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
            String again = ask(system, user + "\n(answer with the JSON object only)", maxTokens, end - System.currentTimeMillis());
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
        return ask(prio, key, deadlineMs, null, system, user, maxTokens);
    }

    /** effort null = what effortFor picks. */
    public static String ask(BotLlmGateway.Prio prio, String key, long deadlineMs, String effort, String system, String user, int maxTokens) throws Exception {
        try {
            return gateway.submit(prio, key, deadlineMs, budget -> withEffort(effort, () -> ask(system, user, maxTokens, budget))).get(deadlineMs + 500, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof Exception c ? c : e;
        }
    }

    /** Runs the body on this thread with the reasoning effort every model call inside it uses (null = effortFor). */
    static <T> T withEffort(String effort, java.util.concurrent.Callable<T> body) throws Exception {
        EFFORT.set(effort);
        try {
            return body.call();
        } finally {
            EFFORT.remove();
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
        boolean json = system.contains("ONE JSON object of the reference"); // the chat turn: strict JSON; move reads and wording lines are plain text
        try {
            BotLlmClient.Reply r = c.chat(URL, MODEL, BotLlmShared.with(system), user, maxTokens, timeoutMs, forceEffort != null ? forceEffort : EFFORT.get() != null ? EFFORT.get() : effortFor(maxTokens), json);
            if (b.record(f, r.in(), r.out(), r.cached(), System.currentTimeMillis() - t, false)) {
                log.warn("[llm] {} budget spent: rule-based lines until midnight", f);
            }
            return r.content();
        } catch (Exception e) {
            b.record(f, 0, 0, 0, System.currentTimeMillis() - t, true);
            throw e;
        }
    }

    /** The hosted model's usage line since the last call of this (eval reports); null when nothing was called. */
    public static String stats() {
        return budget.hourly();
    }

    /** The deadline-bound fast path (a move name, one wording line, an intent word) stays minimal: low and medium run 2.3x and 2.9x the mean and 4x the p95 of minimal, so a 4 s deadline times out and trips the breaker. A chat turn has 8 s and uses medium. */
    static String effortFor(int maxTokens) {
        return maxTokens <= FAST_TOKENS ? BotLlmClient.MINIMAL : BotLlmClient.MEDIUM;
    }

    private static String q(String s) {
        return BotLlmClient.q(s);
    }

    /** A player's line has no code names in it (farm_map, go_platform ...): they are cut out with the comma after them, and a line that was only that becomes "k". */
    static String noCodeNames(String say) {
        String out = say.replaceAll("\\b[A-Za-z]+(?:_[A-Za-z0-9]+)+\\b[,:;]?\\s*", "").strip();
        return out.isEmpty() && !say.isBlank() ? "k" : out;
    }

    /** The name of the one argument each tool's code reads as `arg` (legacy {"action","arg"} answers carry it directly). */
    static final Map<String, String> ARG_KEY = Map.ofEntries(Map.entry("go", "dir"), Map.entry("go_platform", "p"), Map.entry("go_to_map", "map"), Map.entry("give_item", "item"),
            Map.entry("remember", "note"), Map.entry("quote", "item"), Map.entry("offer", "item"), Map.entry("counter", "price"), Map.entry("put_item", "item"),
            Map.entry("put_mesos", "amount"), Map.entry("decline", "reason"), Map.entry("ask_clarify", "question"));

    /** The LLM's reply -> a validated Action, or null when unusable. Takes {"tool","args":{..},"say","mem"} and the older {"action","arg","qty","say"}. */
    static Action parse(String content) {
        try {
            String s = content.replaceAll("(?s)<think>.*?</think>", "");
            Map<?, ?> m = (Map<?, ?>) new YamlReader(new StringReader(s.substring(s.indexOf('{'), s.lastIndexOf('}') + 1))).read();
            boolean tool = m.get("tool") != null;
            String action = String.valueOf(m.get(tool ? "tool" : "action"));
            Map<String, String> args = new java.util.LinkedHashMap<>();
            if (tool && m.get("args") instanceof Map<?, ?> am) {
                am.forEach((k, v) -> args.put(String.valueOf(k), v == null ? "" : String.valueOf(v).strip()));
            }
            String arg = tool ? args.getOrDefault(ARG_KEY.getOrDefault(action, ""), "") : m.get("arg") == null ? "" : String.valueOf(m.get("arg"));
            if (action.matches("go_(up|down|left|right|top|bottom)")) { // the model's usual slip: direction glued to the action
                arg = action.substring(3);
                action = "go";
            }
            String say = m.get("say") == null ? "" : String.valueOf(m.get("say"));
            String qtyText = tool ? args.getOrDefault("qty", "1") : m.get("qty") == null ? "1" : String.valueOf(m.get("qty"));
            int qty = qtyText.isBlank() ? 1 : Integer.parseInt(qtyText.trim());
            String mem = m.get("mem") == null ? "" : String.valueOf(m.get("mem")).strip();
            if (!ACTIONS.contains(action)
                    || (action.equals("go_to_map") && arg.isBlank())
                    || (action.equals("go") && !arg.trim().toLowerCase().matches("up|down|left|right|top|bottom"))
                    || (action.equals("go_platform") && !arg.trim().matches("(?i)p?\\d{1,2}"))
                    || (Set.of("give_item", "remember", "quote", "offer", "put_item", "counter", "put_mesos").contains(action) && arg.isBlank())
                    || (action.equals("offer") && args.getOrDefault("price", "").isBlank() && tool)) {
                return null;
            }
            return new Action(action, arg, qty, say, args, mem);
        } catch (Exception e) {
            return null;
        }
    }
}
