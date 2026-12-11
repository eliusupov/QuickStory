package server.bot.shop;

import server.bot.brain.BotBrainLlm;
import server.bot.brain.BotLlmGateway;
import server.bot.brain.BotVoice;
import server.ItemInformationProvider;
import server.bot.shop.BotTrade.In;
import server.bot.shop.BotTrade.Move;
import server.bot.shop.BotTrade.Out;
import server.bot.shop.BotTrade.Priced;
import server.bot.shop.BotTrade.Reply;
import server.bot.shop.BotTrade.Trader;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Trade chat: the player's text read into one move, and the bot's reply worded; numbers always come from code. */
final class BotTradeText {
    private BotTradeText() {
    }

    private static final Pattern MESOS = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(million|mill|mil|k|m)?(?![a-z])", Pattern.CASE_INSENSITIVE);
    /** Sellers' words that are not an answer to his offer: the trust trade. */
    private static final Pattern TRUST = Pattern.compile("(?s).*\\b(trust|u go first|you go first|give first|pay (?:u |you )?(?:after|later)|ill pay after|send first)\\b.*");
    /** What an assistant says and a 2005 player never does. */
    private static final Pattern ASSISTANT = Pattern.compile("(?is).*(hey there|how'?s (?:your|it|the) |how are you|need anything|anything else|assist|help you|day going|!).*");
    static final long LLM_MS = BotBrainLlm.TRADE_MS; // slower than this: the template or the keywords answer

    /** Facts mean a window is open with him: he goes first. */
    private static BotLlmGateway.Prio prio(String facts) {
        return facts == null || facts.isEmpty() ? BotLlmGateway.Prio.DIRECT : BotLlmGateway.Prio.TRADE;
    }

    static boolean words = true; // tests turn the model off

    /** First amount in the text ("50k", "1.5m", "4m5", "half mil", "50,000"), -1 if none. */
    static long mesosIn(String text) {
        String t = text.replace(",", "").replaceAll("(?i)\\bhalf\\s*(?:a\\s*)?(?:mil|mill|million|m)\\b", "500k").replaceAll("(?i)\\b(\\d+)m(\\d{1,3})\\b", "$1.$2m");
        Matcher m = MESOS.matcher(t);
        if (!m.find()) {
            return -1;
        }
        double n = Double.parseDouble(m.group(1));
        String s = m.group(2);
        return Math.round(n * (s == null ? 1 : s.equalsIgnoreCase("k") ? 1_000 : 1_000_000));
    }

    private static final Pattern FINAL = Pattern.compile("(?s).*\\b(final|last price|last offer|firm|lowest|rock bottom|bottom price|not going lower|no lower|cant go lower|wont go lower|take it or leave it|or no deal|or nothing|no haggl\\w*|non ?negotiable)\\b.*");

    /** The player calls this price his last word. */
    static boolean isFinal(String text) {
        return FINAL.matcher(text.toLowerCase().replace("'", "")).matches();
    }

    static boolean trust(String text) {
        return TRUST.matcher(text.toLowerCase().replace("'", "")).matches();
    }

    /** Keyword reading, used when the model's answer is not a valid move. */
    static In readKeywords(String text) {
        String s = text.toLowerCase();
        boolean num = mesosIn(s) >= 0;
        if (s.matches("(?s).*\\b(cancel|never ?mind|bye|forget it)\\b.*")) {
            return In.CANCEL;
        }
        if (s.matches("(?s).*\\b(got anything|anything for me|what do you (have|sell))\\b.*")) {
            return In.WANT_OFFERS;
        }
        if (s.matches("(?s).*\\b(swap|exchange|trade you|trade for)\\b.*")) {
            return In.SWAP;
        }
        if (s.matches("(?s).*\\b(free|gift|spare|donat\\w*|can i have|please give)\\b.*") && !num) {
            return In.ASK_GIFT;
        }
        if (s.matches("(?s).*\\b(also|and the|add)\\b.*") && !num) {
            return In.ADD_ITEM;
        }
        if (num && (s.matches("(?s).*\\b(offer|give|pay|how about|for|final|last|obo|b/o|c/o)\\b.*") || s.replaceAll("(?i)half|mill?(ion)?|[\\d.,km?\\s]", "").isEmpty())) {
            return s.contains("?") || s.contains("how about") ? In.COUNTER : In.OFFER;
        }
        if (s.matches("(?s).*\\b(no deal|no thanks|not ok|nah|nope|too much|too expensive|too low|too high)\\b.*|\\W*no\\b.*")) {
            return In.REJECT;
        }
        if (s.matches("(?s).*\\b(deal|ok|okay|k+|fine|accept|yes|yep|ya|ye|yea|yeah|sure|done|alright|sold|ty|thx|thanks)\\b.*")) {
            return In.ACCEPT;
        }
        if (s.matches("(?s).*\\b(no|nah|nope|too much|too expensive|pass)\\b.*")) {
            return In.REJECT;
        }
        if (s.matches("(?s).*\\b(price|how much|cost|worth|c/o|obo|b/o|pc)\\b.*")) {
            return In.ASK_PRICE;
        }
        return In.CHAT;
    }

    static In readLlm(String text, String facts) throws Exception {
        String system = "You read one chat message from a player in a Maple Story trade with another player and output exactly one move name, nothing else. "
                + "A bare ok / k / yes / deal / sure answers your last offer: ACCEPT. What is in the trade window (true, from the server): " + facts + " Moves: "
                + "ASK_PRICE (asks the price), OFFER (offers an amount of mesos), COUNTER (answers your price with a different amount), ACCEPT (agrees to your price), REJECT (refuses, no amount), "
                + "ADD_ITEM (wants another item added), SWAP (offers their item for yours), ASK_GIFT (asks politely for a free item), WANT_OFFERS (asks what you have for them), CANCEL (leaves the deal), CHAT (anything else).";
        for (int i = 0; i < 2; i++) {
            In in = parseMove(BotBrainLlm.ask(prio(facts), null, LLM_MS, BotBrainLlm.TRADE_EFFORT, system, text, 20));
            if (in != null) {
                return in;
            }
        }
        return null;
    }

    static In parseMove(String content) {
        String s = content.replaceAll("(?s)<think>.*?</think>", "").toUpperCase();
        Matcher m = Pattern.compile("[A-Z_]+").matcher(s);
        while (m.find()) {
            for (In in : In.values()) {
                if (in.name().equals(m.group())) {
                    return in;
                }
            }
        }
        return null;
    }

    /** The player's text as one move; the amount is always read from the text, never from the model. Attach item context with a new Move afterwards. */
    static Move read(String text, String facts) {
        In in = readKeywords(text);
        if (in == In.CHAT || text.trim().split("\\s+").length > 4) { // a short plain line is read by the rules; the model reads the rest
            in = null;
            try {
                in = words ? readLlm(text, facts) : null;
            } catch (Exception e) {
                // model down: keywords
            }
        }
        if (in == null) {
            in = readKeywords(text);
        }
        long mesos = mesosIn(text);
        if (mesos > 0 && isFinal(text) && (in == In.CHAT || in == In.REJECT || in == In.ASK_PRICE)) {
            in = In.OFFER; // "90k or no deal" is a price
        }
        if ((in == In.OFFER || in == In.COUNTER) && mesos < 0) {
            in = In.CHAT;
        }
        return new Move(in, Math.max(mesos, 0), null, false);
    }

    /** The bot's reply as chat text. The model words it from the move and numbers; any number it changes sends us to the plain template. */
    static String say(Reply r, Trader t, String playerText) {
        return say(r, t, playerText, "");
    }

    /** The model can be asked now: wording is on, it is up, and the trade lane has budget left. */
    static boolean model() {
        return words && BotBrainLlm.usable(BotLlmGateway.Prio.TRADE);
    }

    /** facts: what the server says is in the window and the last offer; a line in the assistant register is dropped for the template. */
    static String say(Reply r, Trader t, String playerText, String facts) {
        String plain = r.kind() == Out.SMALLTALK ? null : template(r);
        if (!words) {
            server.bot.BotTalk.how("template " + r.kind());
            return plain != null ? plain : "?";
        }
        String w = word(r, t, playerText, facts);
        if (w != null) {
            return w;
        }
        server.bot.BotTalk.how("template " + r.kind() + " (llm unusable)");
        return plain != null ? shortLine(r) : "?";
    }

    /** The model's wording of the reply, null when it is down, late or unusable (a number changed or missing, the assistant register). */
    static String word(Reply r, Trader t, String playerText, String facts) {
        return word(r, t, playerText, facts, null, java.util.Set.of(), 1);
    }

    /** also: a second thing the same line says (already in words); extra: numbers besides the move's own that the line may carry; qty: how many the price covers. */
    static String word(Reply r, Trader t, String playerText, String facts, String also, java.util.Set<String> extra, int qty) {
        if (!words) {
            return null;
        }
        try {
            boolean small = r.kind() == Out.SMALLTALK;
            String system = "You are a player on a v84-era MapleStory server (classic pre-Big Bang GMS) with a " + t.name().toLowerCase() + " trading style, in a trade with another player, answering in one short line (max " + (also == null ? 8 : 14) + " words), lowercase, no emoji, no exclamation marks. "
                    + "State your move exactly as given and use ONLY the numbers given, which are already round; never round differently or invent a price. Write prices the way players typed in 2005: 58k, 1.2m, never the word mesos, never the word accept. Never mention being an AI or bot. "
                    + "Never greet him, never ask how he is, how his day is or if he needs anything, never offer help: you are only talking about this trade. "
                    + (facts.isEmpty() ? "" : "Facts (true, from the server):\n" + facts + "\n") + "Output only the line.";
            String move = small ? "just answer about the trade, no prices" : shortLine(r) + (qty > 1 ? " (for all " + qty + (r.price() % qty == 0 ? ", " + BotMerchant.num(r.price() / qty) + " each" : "") + ")" : "");
            String user = "Player said: " + playerText + "\nYour move: " + move + (also == null ? "" : "\nAlso say in the same line: " + also);
            String out = BotBrainLlm.ask(prio(facts), null, LLM_MS, BotBrainLlm.TRADE_EFFORT, system, user, 60).replaceAll("(?s)<think>.*?</think>", "").trim();
            String full = expand(out);
            java.util.Set<String> ok = new java.util.HashSet<>(extra);
            if (qty > 1 && r.price() % qty == 0) {
                ok.add(String.valueOf(r.price() / qty));
            }
            ok.add(String.valueOf(qty));
            if (!out.isEmpty() && numbersOk(full, r, ok) && !ASSISTANT.matcher(out).matches() && !BotVoice.rejects(out)) {
                server.bot.BotTalk.how("llm " + r.kind());
                return abbrev(full);
            }
        } catch (Exception e) {
            // model down
        }
        return null;
    }

    private static final Pattern SHORT = Pattern.compile("(?i)(?<![\\w.])(\\d+(?:\\.\\d+)?)\\s*([km])(?![a-z])");
    private static final Pattern DIGITS = Pattern.compile("(?<![\\d,.])\\d[\\d,]{3,}(?![\\d,])");

    /** 58k, 1.2m -> 58000, 1200000, so the numbers can be checked. */
    static String expand(String s) {
        return SHORT.matcher(s.replaceAll("(?<=\\d),(?=\\d)", "")).replaceAll(x -> String.valueOf(Math.round(Double.parseDouble(x.group(1)) * (x.group(2).equalsIgnoreCase("k") ? 1_000 : 1_000_000))));
    }

    /** One number format in the window, the 2005 one: 58k, 4.5m (exact digits when the short form would round). */
    static String abbrev(String s) {
        return DIGITS.matcher(s).replaceAll(x -> BotMerchant.num(Long.parseLong(x.group().replace(",", ""))));
    }

    /** The move in the words players used: "58k?", "ill do 58k", "deal 58k"; no "mesos". */
    static String shortLine(Reply r) {
        String p = BotMerchant.num(r.price());
        java.util.Random rng = server.bot.Bot.rng();
        return switch (r.kind()) {
            case QUOTE -> new String[]{p + "?", p + " ok?", p + " for it"}[rng.nextInt(3)];
            case COUNTER -> new String[]{"ill do " + p, "how about " + p, p + "?", "can do " + p}[rng.nextInt(4)];
            case FINAL -> new String[]{p + " final", p + " lowest"}[rng.nextInt(2)];
            case ACCEPT -> r.price() > 0 ? new String[]{"deal " + p, "ok " + p, "deal"}[rng.nextInt(3)] : "deal";
            default -> template(r);
        };
    }

    private static boolean numbersOk(String out, Reply r, java.util.Set<String> extra) {
        List<String> allowed = new ArrayList<>(extra);
        allowed.add(String.valueOf(r.price()));
        for (Priced p : r.items()) {
            allowed.add(String.valueOf(p.price()));
            allowed.add(String.valueOf(p.item().getItemId()));
        }
        Matcher m = Pattern.compile("\\d[\\d,]*").matcher(out);
        boolean any = false;
        while (m.find()) {
            any = true;
            if (!allowed.contains(m.group().replace(",", ""))) {
                return false;
            }
        }
        return any || (r.price() <= 0 && r.items().isEmpty());
    }

    static String template(Reply r) {
        return switch (r.kind()) {
            case QUOTE -> String.format("%,d mesos for it", r.price());
            case COUNTER -> String.format("how about %,d mesos", r.price());
            case FINAL -> String.format("%,d final", r.price());
            case ACCEPT -> r.price() > 0 ? String.format("deal, %,d mesos", r.price()) : "deal";
            case DECLINE -> "nah too much for me, no deal gl";
            case OFFER_LIST -> r.items().isEmpty() ? "nothing for you right now" : "I have: " + String.join(", ", r.items().stream().map(p -> name(p.item().getItemId()) + " " + String.format("%,d", p.price())).toList());
            case GIFT -> "sure, here, take it";
            case SMALLTALK -> "hm ok";
        };
    }

    private static String name(int id) {
        try {
            return ItemInformationProvider.getInstance().getName(id);
        } catch (Exception e) {
            return String.valueOf(id);
        }
    }
}
