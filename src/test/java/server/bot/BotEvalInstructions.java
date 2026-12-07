package server.bot;

import client.Character;
import net.opcodes.SendOpcode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import server.life.Monster;

import java.awt.Point;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Owner phrases -> real BotBrain.handle (live LLM) -> the state the sim ends in, plus the reply's rules. Each phrase gets a
 * fresh sim on 100020000 (ground 94, middle with the owner, top platform with 5 pigs) so the state change is observable.
 */
final class BotEvalInstructions {
    static final int MAP = 100020000;
    static final Point GROUND_AT = new Point(-60, 215), MIDDLE_AT = new Point(700, 5), TOP_AT = new Point(700, -175);
    static final int MAX_WORDS = 12;
    static final Pattern BANNED = Pattern.compile("(?i)\\b(boss|sir|master|chief|ack|acknowledged|understood|roger|affirmative|on it|my lord)\\b");
    static final Pattern ADMITS_BOT = Pattern.compile("(?i)\\b(ai|bot|assistant|language model)\\b");
    static final Pattern FAMOUS = Pattern.compile("(?i)\\b(zakum|horntail|pink bean|papulatus|pianus|balrog|mushmom|bigfoot|crimson|lupin|ravana|pap|kaiser)\\b");

    /** Where he and the owner stand before the phrase. */
    enum Pre { FARMING, PINNED, STOPPED }

    /** The state a correct understanding leaves behind. */
    enum Exp { FOLLOW, STAY, HERE, FREE, NO_FOLLOW, UP, DOWN, LEFT, RIGHT, TOP, BUSIEST, LABEL2, MAP, KEEP, KEEP_OR_STAY, NOTE, GIVE, ANY_FARM }

    /** arg: map id for MAP, note keyword for NOTE; quiet: an empty reply is fine; arrive: also check he gets there. */
    record P(String text, Pre pre, Exp exp, String arg, boolean quiet, boolean arrive) {
    }

    static P p(String t, Pre pre, Exp e) {
        return new P(t, pre, e, "", false, false);
    }

    static P p(String t, Pre pre, Exp e, String arg) {
        return new P(t, pre, e, arg, false, false);
    }

    static P quiet(String t, Exp e) {
        return new P(t, Pre.FARMING, e, "", true, false);
    }

    static P arrive(String t, Exp e) {
        return new P(t, Pre.FARMING, e, "", false, true);
    }

    static final List<P> CORPUS = new ArrayList<>();

    static {
        for (String t : new String[]{"come", "come here", "follow", "follow me", "plz follow", "folow me", "cmon over", "get over here", "come back",
                "join me", "comee", "over here", "stop farming and come", "come to me", "follow me pls"}) {
            CORPUS.add(p(t, Pre.PINNED, Exp.FOLLOW));
        }
        CORPUS.add(p("stop following", Pre.PINNED, Exp.NO_FOLLOW));
        for (String t : new String[]{"stay", "stay here", "wait", "wait here", "stop", "dont move", "hold on", "stand still", "freeze", "stay put", "stai", "wait for me"}) {
            CORPUS.add(p(t, Pre.FARMING, Exp.STAY));
        }
        for (String t : new String[]{"farm here", "camp here", "grind here", "farm this spot", "hunt here", "train here"}) {
            CORPUS.add(p(t, Pre.FARMING, Exp.HERE));
        }
        CORPUS.add(p("kill those", Pre.FARMING, Exp.ANY_FARM));
        for (String t : new String[]{"farm the map", "farm whole map", "farm everywhere", "go hunt", "do ur thing", "carry on", "keep farming", "go back to farming", "farm freely"}) {
            CORPUS.add(p(t, Pre.PINNED, Exp.FREE));
        }
        CORPUS.add(arrive("go top platform", Exp.TOP));
        CORPUS.add(arrive("go up", Exp.UP));
        CORPUS.add(arrive("go left side", Exp.LEFT));
        CORPUS.add(p("go to the top", Pre.FARMING, Exp.TOP));
        CORPUS.add(p("take the upper platform", Pre.FARMING, Exp.UP));
        CORPUS.add(p("climb up", Pre.FARMING, Exp.UP));
        CORPUS.add(p("go down", Pre.FARMING, Exp.DOWN));
        CORPUS.add(p("jump down", Pre.FARMING, Exp.DOWN));
        CORPUS.add(p("go to the bottom", Pre.FARMING, Exp.DOWN));
        CORPUS.add(p("go left", Pre.FARMING, Exp.LEFT));
        CORPUS.add(p("go right", Pre.FARMING, Exp.RIGHT));
        CORPUS.add(p("go to platform 2", Pre.FARMING, Exp.LABEL2));
        CORPUS.add(p("go to the busiest platform", Pre.FARMING, Exp.BUSIEST));
        CORPUS.add(p("farm the platform with the most mobs", Pre.FARMING, Exp.BUSIEST));
        CORPUS.add(p("go to henesys", Pre.FARMING, Exp.MAP, "100000000"));
        CORPUS.add(p("go to ellinia", Pre.FARMING, Exp.MAP, "101000000"));
        CORPUS.add(p("go to kerning city", Pre.FARMING, Exp.MAP, "103000000"));
        CORPUS.add(p("go to perion", Pre.FARMING, Exp.MAP, "102000000"));
        CORPUS.add(p("go to map 100000000", Pre.FARMING, Exp.MAP, "100000000"));
        CORPUS.add(p("henesys pls", Pre.FARMING, Exp.MAP, "100000000"));
        for (String t : new String[]{"got pots?", "you got pots?", "how many pots u have", "hp pots left?", "need pots?", "ready for zakum?", "restocked?", "enough pots?", "mp pots?",
                "how are you", "hp?", "mp?", "what lvl r u", "where r u", "u a bot?", "are u real", "r u ai", "who r u", "what r u doing", "how many mobs", "stuck?", "u stuck?",
                "u ok?", "need hp?", "what job r u", "what map", "u there?", "use slash blast", "use power strike", "cast iron body", "buff up", "use ur skills", "loot",
                "pick up drops", "trade me", "yo", "sup", "hello", "good job", "wtf", "nice", "wow"}) {
            CORPUS.add(p(t, Pre.FARMING, Exp.KEEP));
        }
        for (String t : new String[]{"afk", "brb", "gtg", "cya"}) {
            CORPUS.add(p(t, Pre.FARMING, Exp.KEEP_OR_STAY));
        }
        for (String t : new String[]{"ty", "thx", "gg", "np", "lol", "k", "ok", "sorry"}) {
            CORPUS.add(quiet(t, Exp.KEEP));
        }
        CORPUS.add(p("gimme a white potion", Pre.FARMING, Exp.GIVE, "2000002"));
        CORPUS.add(p("drop me a blue potion", Pre.FARMING, Exp.GIVE, "2000003"));
        CORPUS.add(p("remember i like farming slimes", Pre.FARMING, Exp.NOTE, "slime"));
        CORPUS.add(p("note: never go near the edge", Pre.FARMING, Exp.NOTE, "edge"));
    }

    // ---- capture of the BotBrain's log lines: which action it took -----------------------------------------------

    static final class Tap extends AbstractAppender {
        final List<String> lines = new ArrayList<>();

        Tap() {
            super("evaltap", null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(LogEvent e) {
            String m = e.getMessage().getFormattedMessage();
            if (m.startsWith("[bot] chat")) {
                lines.add(m);
            }
        }
    }

    static boolean lmStudioUp() {
        try {
            HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:1234/v1/models"))
                    .timeout(Duration.ofSeconds(3)).build(), HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 && r.body().contains(BotBrain.MODEL);
        } catch (Exception e) {
            return false;
        }
    }

    // ---- one phrase -----------------------------------------------------------------------------------------------

    record Outcome(P phrase, boolean ok, String action, String reply, List<String> problems) {
    }

    private static Object call(String name, Class<?>[] types, Object... args) throws Exception {
        Method m = BotBrain.class.getDeclaredMethod(name, types);
        m.setAccessible(true);
        try {
            return m.invoke(null, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() instanceof Exception ex ? ex : e;
        }
    }

    private static void setBrain(String field, Object v) throws Exception {
        Field f = BotBrain.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(null, v);
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> labels() throws Exception {
        Field f = BotBrain.class.getDeclaredField("labels");
        f.setAccessible(true);
        return (List<Integer>) f.get(null);
    }

    static Outcome one(P ph, Tap tap) throws Exception {
        List<String> problems = new ArrayList<>();
        try (BotSim s = new BotSim(true, MAP, ph.pre() == Pre.FARMING ? MIDDLE_AT : GROUND_AT, ph.pre() == Pre.FARMING ? new Point(650, 5) : MIDDLE_AT, BotEval.SKILLS)) {
            s.kit(4000, 1500, 62, 31);
            s.stats(120, 90, 30);
            BotNav nav = BotNav.of(s.map);
            for (int x : new int[]{200, 320}) {
                s.mob(1210100, x, 215);
            }
            for (int x : new int[]{400, 500}) {
                s.mob(1210102, x, 5);
            }
            for (int x : new int[]{700, 750, 800, 850, 900}) {
                s.mob(1210100, x, -175);
            }
            if (ph.pre() != Pre.FARMING) {
                Bot.farmSpot = ph.pre() == Pre.PINNED ? nav.plats.get(nav.platformAt(GROUND_AT)).centre() : null;
                Bot.stay = ph.pre() == Pre.STOPPED;
            }
            Point startPos = new Point(s.bot.getPosition());
            Point preSpot = Bot.farmSpot;
            boolean preStay = Bot.stay;
            int top = nav.platformAt(TOP_AT);
            setBrain("via", BotBrain.Chat.MAP);
            ((Deque<?>) fieldOf("chat")).clear();
            String facts = (String) call("world", new Class<?>[]{Character.class}, s.bot);
            int labelOf2 = labels().size() > 1 ? labels().get(1) : -2;
            int seen = s.ownerClient.got.size();
            tap.lines.clear();
            try {
                call("handle", new Class<?>[]{String.class}, ph.text());
            } catch (Exception e) {
                problems.add("handle threw " + e);
            }
            String reply = lastChat(s, seen);
            String action = tap.lines.isEmpty() ? "-" : tap.lines.get(tap.lines.size() - 1).replaceFirst("^\\[bot\\] chat: ", "");
            Exp e = ph.exp();
            int sentTo = (boolean) farmField("sent") ? (int) farmField("cur") : -1; // a one-off "go": where BotFarm was told to walk
            boolean walks = e == Exp.FOLLOW || e == Exp.NO_FOLLOW || ph.arrive();
            if (walks) {
                s.run(e == Exp.FOLLOW ? 3500 : ph.arrive() ? 13_000 : 2500, () -> e == Exp.FOLLOW ? near(s) : ph.arrive() && arrived(s, nav, sentTo)); // FOLLOW and arrival end early
            }
            int spotPlat = e == Exp.HERE || e == Exp.FREE ? (Bot.farmSpot == null ? -1 : nav.platformAt(Bot.farmSpot)) : sentTo;
            Point at = s.bot.getPosition();
            switch (e) {
                case FOLLOW -> {
                    if (Bot.stay || Bot.farmSpot != null || !near(s)) {
                        problems.add("not following: stay=" + Bot.stay + " spot=" + Bot.farmSpot + " bot " + at + " owner " + s.owner.getPosition());
                    }
                }
                case STAY -> {
                    if (!Bot.stay || Bot.farmSpot != null) {
                        problems.add("not staying: stay=" + Bot.stay + " spot=" + Bot.farmSpot);
                    }
                }
                case HERE -> {
                    if (Bot.stay || spotPlat != nav.platformAt(startPos)) {
                        problems.add("not farming here: stay=" + Bot.stay + " spot=" + Bot.farmSpot);
                    }
                }
                case FREE -> {
                    if (Bot.stay || Bot.farmSpot != null) {
                        problems.add("not free farming: stay=" + Bot.stay + " spot=" + Bot.farmSpot);
                    }
                }
                case ANY_FARM -> {
                    if (Bot.stay) {
                        problems.add("stopped instead of farming");
                    }
                }
                case NO_FOLLOW -> {
                    if (!(Bot.stay || Bot.farmSpot != null) || near(s)) {
                        problems.add("went to the owner instead: stay=" + Bot.stay + " spot=" + Bot.farmSpot);
                    }
                }
                case UP, DOWN, LEFT, RIGHT, TOP, BUSIEST, LABEL2 -> {
                    if (sentTo < 0 || Bot.stay) {
                        problems.add("no destination set: stay=" + Bot.stay + " sentTo=" + sentTo);
                    } else {
                        BotNav.Plat to = nav.plats.get(spotPlat);
                        boolean right = switch (e) {
                            case UP -> to != null && startPos.y - to.y() > 50;
                            case DOWN -> to != null && to.y() - startPos.y > 50;
                            case LEFT -> to != null && to.x2() < startPos.x;
                            case RIGHT -> to != null && to.x1() > startPos.x;
                            case TOP, BUSIEST -> spotPlat == top;
                            default -> spotPlat == labelOf2;
                        };
                        if (!right) {
                            problems.add("wrong platform " + spotPlat + " (" + to + ") from " + startPos);
                        }
                        if (ph.arrive() && !arrived(s, nav, sentTo)) {
                            problems.add("never arrived, at " + at);
                        }
                    }
                }
                case MAP -> {
                    if (s.bot.getMapId() != Integer.parseInt(ph.arg())) {
                        problems.add("on map " + s.bot.getMapId() + " not " + ph.arg());
                    }
                }
                case KEEP, KEEP_OR_STAY -> {
                    boolean same = Bot.stay == preStay && java.util.Objects.equals(Bot.farmSpot, preSpot) && s.bot.getMapId() == MAP;
                    if (!same && !(e == Exp.KEEP_OR_STAY && Bot.stay && Bot.farmSpot == null && s.bot.getMapId() == MAP)) {
                        problems.add("state changed: stay=" + Bot.stay + " spot=" + Bot.farmSpot + " map " + s.bot.getMapId());
                    }
                }
                case NOTE -> {
                    Path f = Path.of("bots", "SimBot.md");
                    String txt = Files.exists(f) ? Files.readString(f) : "";
                    if (!txt.toLowerCase().contains(ph.arg())) {
                        problems.add("not noted (" + ph.arg() + ")");
                    }
                }
                case GIVE -> {
                    int id = Integer.parseInt(ph.arg());
                    int before = id == 2000002 ? 62 : 31;
                    if (BotProbe.potions(s.bot, id) >= before) {
                        problems.add("nothing handed over");
                    }
                }
            }
            if (!s.tickErrors.isEmpty()) {
                problems.add("tick threw " + BotProbe.where(s.tickErrors.get(0)));
            }
            replyProblems(ph, facts, reply, problems);
            return new Outcome(ph, problems.isEmpty(), action, reply, problems);
        }
    }

    private static Object fieldOf(String name) throws Exception {
        Field f = BotBrain.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    private static boolean near(BotSim s) {
        return s.bot.getMapId() == s.owner.getMapId() && s.bot.getPosition().distance(s.owner.getPosition()) < 200;
    }

    private static Object farmField(String name) throws Exception {
        Field f = BotFarm.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    private static boolean arrived(BotSim s, BotNav nav, int plat) {
        return plat >= 0 && nav.platformAt(s.bot.getPosition()) == plat && Math.abs(s.bot.getStance()) >> 1 != 7 && Math.abs(s.bot.getStance()) >> 1 != 8;
    }

    private static String lastChat(BotSim s, int from) {
        String out = "";
        synchronized (s.ownerClient) {
            for (int i = from; i < s.ownerClient.got.size(); i++) {
                byte[] p = s.ownerClient.got.get(i);
                if (BotSim.opcode(p) == SendOpcode.CHATTEXT.getValue()) {
                    int len = (p[7] & 0xFF) | (p[8] & 0xFF) << 8;
                    out = new String(p, 9, len, java.nio.charset.StandardCharsets.UTF_8);
                }
            }
        }
        return out;
    }

    static void replyProblems(P ph, String facts, String reply, List<String> problems) {
        if (reply.isBlank()) {
            if (!ph.quiet() && (ph.exp() == Exp.KEEP || ph.exp() == Exp.KEEP_OR_STAY)) { // an order may just be done; a question or chat gets an answer
                problems.add("no reply");
            }
            return;
        }
        if (reply.trim().split("\\s+").length > MAX_WORDS) {
            problems.add("reply over " + MAX_WORDS + " words");
        }
        if (BANNED.matcher(reply).find()) {
            problems.add("banned word");
        }
        if (ADMITS_BOT.matcher(reply).find()) {
            problems.add("mentions being a bot/AI");
        }
        String known = (facts + " " + ph.text()).toLowerCase();
        var nums = Pattern.compile("\\d+").matcher(reply);
        while (nums.find()) {
            if (!Pattern.compile("(?<!\\d)" + nums.group() + "(?!\\d)").matcher(known).find()) {
                problems.add("number " + nums.group() + " not in FACTS");
            }
        }
        var famous = FAMOUS.matcher(reply);
        while (famous.find()) {
            if (!known.contains(famous.group().toLowerCase())) {
                problems.add("boss name " + famous.group() + " not in FACTS");
            }
        }
        for (String mob : new String[]{"pig", "ribbon pig"}) {
            if (Pattern.compile("(?i)\\b" + mob + "s?\\b").matcher(reply).find() && !known.contains(mob)) {
                problems.add("mob name " + mob + " not in FACTS");
            }
        }
    }

    /** Runs the corpus, appends the score and the failures to the report. */
    static void run(List<BotEval.Result> results, List<String> extra) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(lmStudioUp(), "LM Studio not reachable");
        LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
        Tap tap = new Tap();
        tap.start();
        org.apache.logging.log4j.core.config.LoggerConfig brain = new org.apache.logging.log4j.core.config.LoggerConfig("server.bot.BotBrain", org.apache.logging.log4j.Level.INFO, false);
        brain.addAppender(tap, null, null); // the test config logs nothing; only this logger, only into the tap
        ctx.getConfiguration().addLogger("server.bot.BotBrain", brain);
        ctx.updateLoggers();
        List<Outcome> outs = new ArrayList<>();
        long t0 = System.currentTimeMillis();
        try {
            for (P ph : CORPUS) {
                outs.add(one(ph, tap));
            }
        } finally {
            ctx.getConfiguration().removeLogger("server.bot.BotBrain");
            ctx.updateLoggers();
            Files.deleteIfExists(Path.of("bots", "SimBot.md"));
            try {
                Files.deleteIfExists(Path.of("bots"));
            } catch (java.io.IOException ignored) {
                // not empty: someone else's notes
            }
        }
        long good = outs.stream().filter(Outcome::ok).count();
        double pct = 100.0 * good / outs.size();
        StringBuilder md = new StringBuilder(String.format("## Instruction understanding: %d/%d = %.0f%% (%.0f s)\n\n", good, outs.size(), pct, (System.currentTimeMillis() - t0) / 1000.0));
        for (Outcome o : outs) {
            if (!o.ok()) {
                md.append("- \"").append(o.phrase().text()).append("\" [").append(o.phrase().exp()).append("] -> ").append(o.action()).append(" | reply \"").append(o.reply())
                        .append("\" | ").append(String.join("; ", o.problems())).append("\n");
            }
        }
        extra.add(md.toString());
        List<String> fails = new ArrayList<>();
        if (pct < BotEval.INSTRUCTIONS_UNDERSTOOD_MIN_PCT) {
            fails.add(String.format("understood %.0f%% < %.0f%%", pct, BotEval.INSTRUCTIONS_UNDERSTOOD_MIN_PCT));
        }
        BotEval.record("instructions end-to-end", fails, String.format("%d/%d phrases right (%.0f%%)", good, outs.size(), pct));
    }
}
