package server.bot.brain;

import client.Character;
import server.bot.BotClock;
import server.bot.BotTalk;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * What a bot started with a real player and why: a trade, party or buddy invite, a gift, a whisper or map line aimed at him. Recorded by BotTalk.emit
 * (the one place those pass), kept per bot and player for TTL_MS, read when he talks back: one fact line in the model prompt, or a canned answer
 * when he asks why. In RAM, bounded, touched only when such a row is emitted or he speaks to the bot.
 */
public final class BotWhy {
    static final long TTL_MS = 5 * 60_000L;
    private static final long MERGE_MS = 60_000L; // an invite and the line that announced it are one start
    private static final int MAX = 2_000;

    /** act: what the bot did; because: the reason ("" when unknown); say: canned answers to "why" in the bots' chat style. */
    private record Why(String cat, String act, String because, String[] say) {
    }

    private static final String[] DEAL = {"wanted to make u a deal", "got a deal for u", "wanted to trade u some stuff"};
    private static final Map<String, Why> BY_NOTE = Map.ofEntries(
            Map.entry("his own offer", new Why("trade", "sent him a trade invite", "you have a deal of your own to offer him, something to buy or sell", DEAL)),
            Map.entry("player asked to trade", new Why("trade", "sent him a trade invite", "he asked to trade with you", new String[]{"u asked to trade", "u wanted to trade right"})),
            Map.entry("party recruit: invited", new Why("party", "invited him to your party", "he asked for a party (a pq)", new String[]{"u said u wanted pq", "u wanted a party right? sent u inv", "u asked for pq so i invited u"})),
            Map.entry("pq join: invited", new Why("party", "invited him to your party", "he asked for a party (a pq)", new String[]{"u said u wanted pq", "u wanted a party right? sent u inv", "u asked for pq so i invited u"})),
            Map.entry("party recruit: asked to be invited", new Why("party", "asked him to invite you to his party", "he asked for a party (a pq)", new String[]{"u said u wanted pq, so inv me", "u wanted a party so i asked u to inv me"})),
            Map.entry("party recruit: buff needs party", new Why("party", "told him a buff needs a party", "he asked for a buff, which only works in a party", new String[]{"buffs need a party, thats why", "i need to be in ur party to buff u"})),
            Map.entry("buddy gz", new Why("say", "congratulated him in a whisper", "he leveled up", new String[]{"just saying gz lol", "u leveled so gz"})),
            Map.entry("crowd etiquette", new Why("say", "said a polite line to the crowd around him", "that is how you act in a crowd", new String[]{"just being friendly lol", "just saying hi"})),
            Map.entry("noob asks", new Why("say", "asked him for help", "you are new and need help", new String[]{"im new and need some help lol", "just need some help, got spare stuff?"})),
            Map.entry("llm opener", new Why("say", "started a chat with him", "you felt like talking", new String[]{"just wanted to chat lol", "nothing just saying hi"})));

    private static final Why HUNT = new Why("say", "whispered him asking to hunt together", "you remember partying with him", new String[]{"wanted to hunt w u", "thought we could hunt together"});
    private static final Why DEALS = new Why("say", "whispered him asking if he has more stuff to sell", "you remember dealing with him", new String[]{"wanted to see if u got more stuff", "was wondering if u had any deals"});
    private static final Why LEVEL = new Why("say", "whispered him asking his level", "you were curious how far he got", new String[]{"just curious what lvl u r now", "wanted to see how far u got"});
    private static final Why HELLO = new Why("say", "whispered him a hello", "you remember him", new String[]{"just saying hi lol", "saw u around so said hi"});

    /** Nothing known about the reason, only the act: still better than "lol what". */
    private static final Map<String, Why> BARE = Map.of(
            "trade", new Why("trade", "sent him a trade invite", "", new String[]{"i sent u a trade invite", "i wanted to trade u"}),
            "party", new Why("party", "invited him to your party", "", new String[]{"i sent u a party inv", "i invited u to my party"}),
            "buddy", new Why("buddy", "sent him a buddy request", "", new String[]{"wanted to add u as buddy", "i sent u a buddy req"}),
            "gift", new Why("gift", "dropped an item for him", "", new String[]{"that drop is for u", "dropped it for u"}));

    private static final class Mem {
        long at;
        Why why;
        String txt;
    }

    private static final Map<Long, Mem> MEM = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Mem> e) {
            return size() > MAX;
        }
    };

    private BotWhy() {
    }

    private static long key(int bot, int player) {
        return (long) bot << 32 | player & 0xffffffffL;
    }

    /** BotTalk.emit: `from` is a bot, `to` a real player. Rows that start nothing are ignored. */
    public static void emitted(Character from, Character to, BotTalk.Kind k, String note, Supplier<String> txt) {
        if (k == BotTalk.Kind.TRADE_INVITE || k == BotTalk.Kind.PARTY_INVITE || k == BotTalk.Kind.BUDDY_INVITE || k == BotTalk.Kind.GIFT || k == BotTalk.Kind.SAY && note != null) {
            started(from.getId(), to.getId(), k, note, txt.get());
        }
    }

    public static void started(int bot, int player, BotTalk.Kind k, String note, String txt) {
        Why w = switch (k) {
            case TRADE_INVITE -> BY_NOTE.getOrDefault(note == null ? "" : note, BARE.get("trade"));
            case PARTY_INVITE -> txt != null && txt.startsWith("party invite refused") ? null : BY_NOTE.getOrDefault(note == null ? "" : note, BARE.get("party"));
            case BUDDY_INVITE -> BARE.get("buddy");
            case GIFT -> new Why("gift", "dropped an item for him", "he asked you for it", new String[]{"u asked for it", "u wanted it right"});
            case SAY -> note == null ? null : "buddy whisper".equals(note) ? whisper(txt) : BY_NOTE.get(note);
            default -> null;
        };
        if (w == null) {
            return;
        }
        long now = BotClock.now();
        synchronized (MEM) {
            Mem m = MEM.computeIfAbsent(key(bot, player), x -> new Mem());
            boolean sameStart = m.why != null && m.why.cat.equals(w.cat) && now - m.at < MERGE_MS && !w.cat.equals("say");
            if (!sameStart || !w.because.isEmpty() || m.why.because.isEmpty()) {
                m.why = w;
            }
            m.at = now;
            m.txt = w.cat.equals("say") ? txt : null;
        }
    }

    private static Why whisper(String txt) {
        String t = txt == null ? "" : txt.toLowerCase();
        return t.contains("hunt") ? HUNT : t.contains("deal") || t.contains("stuff") || t.contains("need anything") ? DEALS : t.contains("lvl") ? LEVEL : HELLO;
    }

    private static Mem live(int bot, int player) {
        Mem m = MEM.get(key(bot, player));
        return m == null || BotClock.now() - m.at > TTL_MS ? null : m;
    }

    /** One line for the model prompt, or "". */
    public static String fact(int bot, int player) {
        synchronized (MEM) {
            Mem m = live(bot, player);
            if (m == null) {
                return "";
            }
            return " You started this, not him: " + (BotClock.now() - m.at) / 1000 + " s ago you " + m.why.act + (m.txt == null ? "" : " (\"" + m.txt + "\")")
                    + (m.why.because.isEmpty() ? "" : " because " + m.why.because) + ". If he asks why or what you want, tell him that, short.";
        }
    }

    private static final Pattern ASKS = Pattern.compile("(?i)^\\W*(?:why|y|wat|wut|what|wdym|huh|who)(?:\\W+(?:tho|lol|me|now|did|u|you|do|r|are|is))*\\W*$"
            + "|\\bwhat\\W+(?:do\\W+|does\\W+)?(?:you|u|ya)\\W+(?:want|need)\\b|\\bwhat\\W+for\\b|\\bwhat\\W+(?:is\\W+)?(?:this|that|it)\\W+(?:for|about)\\b"
            + "|\\bwhy\\W+(?:did\\W+|do\\W+|are\\W+|r\\W+)?(?:you|u|ya)\\W+(?:\\w+\\W+){0,3}me\\b|\\bwhy\\W+me\\b|\\bwho\\W+(?:are|r)\\W+(?:you|u)\\b|\\bwho\\W+dis\\b"
            + "|\\b(?:traded|invited|invd|invite|added|whispered|messaged|msged|pmd|dropped|gave)\\W+me\\b|\\b(?:you|u)\\W+(?:just\\W+)?(?:trade|traded|inv|invited|invd|added|whispered|pmd|msged)\\b"
            + "|^\\W*\\?+\\W*$");
    private static final Pattern LOOSE = Pattern.compile("(?i)\\?|\\b(?:why|what|wat|who|wdym)\\b");

    /** A canned answer to "why / what do you want / you traded me ..." when the bot started it; null when it did not or the reason has no wording. loose: any question will do (the model is down). */
    public static String answer(int bot, int player, String text, boolean loose) {
        if (text == null || text.length() > 60 && !loose) {
            return null;
        }
        synchronized (MEM) {
            Mem m = live(bot, player);
            if (m == null || !(ASKS.matcher(text).find() || loose && LOOSE.matcher(text).find())) {
                return null;
            }
            return m.why.say[ThreadLocalRandom.current().nextInt(m.why.say.length)];
        }
    }

    public static void clear() {
        synchronized (MEM) {
            MEM.clear();
        }
    }
}
