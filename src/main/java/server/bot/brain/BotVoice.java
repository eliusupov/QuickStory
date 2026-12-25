package server.bot.brain;

import client.Character;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotTalk;
import server.bot.life.BotPersona;
import tools.PacketCreator;

import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** How a bot types: a stable per-bot persona applied to every outgoing line (LLM or template), a typing delay, and a filter for what a 2005 player would never say. No LLM here. */
public final class BotVoice {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BotVoice.class);
    private static final ScheduledExecutorService LATER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "bot-voice");
        t.setDaemon(true);
        return t;
    });

    /** Tests switch the persona and the delay off to read plain text. */
    public static volatile boolean live = true;

    // behaviour, not game data: typing speed of a casual player
    static final int THINK_MIN_MS = 500, THINK_SPREAD_MS = 1500;
    static final int CHAR_MIN_MS = 150, CHAR_SPREAD_MS = 150;
    static final int TYPING_MAX_MS = 5000;
    /** The longest a line takes to land: he stays put this long so it is said where he is. */
    public static final long LINE_MAX_MS = THINK_MIN_MS + THINK_SPREAD_MS + TYPING_MAX_MS;
    static final int MAX_SENTENCE_WORDS = 12;

    enum Caps { LOWER, SENTENCE, SHOUT }

    enum End { PLAIN, DOTS, EXCL }

    /** typoPct and emoPct are per word / per line chances; slang indexes SLANG; emo indexes EMOTES. */
    record Persona(Caps caps, End end, int slang, int typoPct, int emo, int emoPct, int typingSpeed, boolean commas) {
    }

    private static final String[][] SLANG = { // you, your, are, please, thanks, okay
            {"u", "ur", "r", "pls", "ty", "k"},
            {"u", "ur", "r", "plz", "thx", "ok"},
            {"you", "your", "are", "please", "thanks", "ok"},
            {"ya", "ur", "r", "plz", "ty", "kk"},
            {"u", "ur", "r", "pls", "thx", "ok"},
            {"you", "ur", "are", "pls", "ty", "ok"}};
    private static final String[][] EMOTES = {{":P", "xD", "lol"}, {":D", "^^", "haha"}, {"xD", "lol", ":)"}, {"lol", ":P", "heh"}};
    private static final Pattern[] SLANG_FROM = {Pattern.compile("(?i)\\byou\\b"), Pattern.compile("(?i)\\byour\\b"), Pattern.compile("(?i)\\bare\\b"),
            Pattern.compile("(?i)\\bplease\\b"), Pattern.compile("(?i)\\bthanks?\\b"), Pattern.compile("(?i)\\b(?:okay|ok|k)\\b")};

    // what a 2005 player does not say; the last group is machinery that must never reach a chat window
    private static final Pattern ASSISTANT = Pattern.compile("(?is).*(hey there|how'?s (?:your|it|the|everything)|how are you|how'?re you|need anything|anything else|anything i can|"
            + "(?:i'?d|i would|i will|i'?ll) be (?:happy|glad|delighted)|happy to help|glad to help|\\bcertainly\\b|\\babsolutely\\b|of course|feel free|let me know|"
            + "how can i|\\bassist|my pleasure|great question|sure thing|hope (?:you|this)|day going|have a (?:great|nice|wonderful) day|\\bas an ai\\b|[—–]).*");
    private static final Pattern LEAK = Pattern.compile("(?is).*(brain offline|something broke|did not get that|\\bexception\\b|stack ?trace|\\bnull\\b|\\bhttp \\d{3}\\b|"
            + "\\bjson\\b|java\\.|lm studio|language model|\\bllm\\b|[{}]).*");

    /** Swearing, the client's own curse list (it shows those as ***) and "cc" (owner: bots never say it). */
    private static final Pattern BANNED = banned();

    private static Pattern banned() {
        String curses = "";
        try {
            curses = DataProviderFactory.getDataProvider(WZFiles.ETC).getData("Curse.img").getChildren().stream().map(d -> DataTool.getString(d, "").strip())
                    .filter(w -> !w.isEmpty() && !w.equalsIgnoreCase("blow")) // Savage Blow
                    .map(Pattern::quote).collect(Collectors.joining("|", "|\\b(?:", ")\\b"));
        } catch (RuntimeException e) {
            log.warn("no Curse.img: only the built-in swear words are blocked", e);
        }
        return Pattern.compile("(?i)\\bcc(?:'?s|'?ing|'?ed|'?d)?\\d*\\b|\\b(?:wtf\\w*|stfu|gtfo|ffs|omfg|bs|ass(?:es)?|(?:bad|kick|dumb|jack|lame)ass\\w*|dayum|dammit|crap\\w*|piss\\w*)\\b"
                + "|\\b(?:the|da|oh|as|to) hell\\b|\\bhell (?:yeah|no|of a)\\b|fu+c?k|sh[i1!]t|b[i1]tch|damn|balls\\b|\\b[a-z]{1,2}\\*+[a-z]*" + curses);
    }

    private BotVoice() {
    }

    // per player type: caps, line endings, slang sets (SLANG) and the emote set (EMOTES) he picks from; the bot's id seeds the pick, BotPersona's knobs set the amounts
    private record Voice(Caps caps, End[] ends, int[] slangs, int emo, int femaleEmo, String says) {
    }

    private static final java.util.Map<BotPersona.Archetype, Voice> VOICES = new java.util.EnumMap<>(java.util.Map.of(
            BotPersona.Archetype.CHILL, new Voice(Caps.LOWER, new End[]{End.PLAIN, End.DOTS}, new int[]{0, 1, 4}, 3, 1, "relaxed and easygoing, not in a hurry"),
            BotPersona.Archetype.GRINDER, new Voice(Caps.LOWER, new End[]{End.PLAIN}, new int[]{0, 1, 4}, 3, 2, "all business, here for exp, you keep answers very short"),
            BotPersona.Archetype.MERCHANT, new Voice(Caps.SENTENCE, new End[]{End.PLAIN}, new int[]{2, 1, 5}, 2, 2, "a trader who thinks in mesos and deals"),
            BotPersona.Archetype.SOCIAL, new Voice(Caps.LOWER, new End[]{End.EXCL, End.PLAIN}, new int[]{1, 3, 4}, 1, 1, "chatty and friendly, you love parties and meeting people"),
            BotPersona.Archetype.SHY, new Voice(Caps.LOWER, new End[]{End.DOTS, End.PLAIN}, new int[]{0, 3}, 2, 1, "quiet and a bit shy, short answers, a little unsure"),
            BotPersona.Archetype.JOKER, new Voice(Caps.LOWER, new End[]{End.EXCL, End.PLAIN}, new int[]{0, 3, 4}, 0, 1, "a joker who teases and never takes things seriously"),
            BotPersona.Archetype.VET, new Voice(Caps.SENTENCE, new End[]{End.PLAIN, End.DOTS}, new int[]{2, 1, 5}, 2, 2, "an old hand who is patient and likes to help newbies"),
            BotPersona.Archetype.FASHION, new Voice(Caps.LOWER, new End[]{End.EXCL}, new int[]{1, 3}, 1, 1, "into looks and cute gear, friendly")));

    /** Same bot, same persona, always: BotPersona's type picks the voice, its knobs (talk, social, risk) set typing speed, emotes and typos, the player's gender picks the emotes. */
    static Persona persona(int botId) {
        BotPersona.Persona bp = BotPersona.of(botId);
        Voice v = VOICES.get(bp.type());
        Random r = new Random(botId * 0x9E3779B97F4A7C15L + 0x51ED270B);
        Caps caps = bp.type() == BotPersona.Archetype.JOKER && r.nextInt(100) < 25 ? Caps.SHOUT : r.nextInt(100) < 40 ? Caps.values()[r.nextInt(2)] : v.caps();
        End end = r.nextInt(100) < 40 ? End.values()[r.nextInt(End.values().length)] : v.ends()[r.nextInt(v.ends().length)];
        int slang = r.nextInt(100) < 40 ? r.nextInt(SLANG.length) : v.slangs()[r.nextInt(v.slangs().length)];
        int emoPct = Math.min(100, bp.social() / 4 + (bp.playerFemale() ? 5 : 0) + r.nextInt(12));
        int typo = bp.risk() >= 65 ? 5 : bp.risk() >= 35 ? 2 : 0;
        boolean commas = r.nextInt(100) < (caps == Caps.SENTENCE ? 85 : 45);
        return new Persona(caps, end, slang, typo, bp.playerFemale() ? v.femaleEmo() : v.emo(), emoPct, (100 - bp.talk()) * CHAR_SPREAD_MS / 100, commas);
    }

    /** The persona as a few sentences for the prompt, so the model writes the way the voice layer will finish the line. Static per bot. */
    static String describe(int botId) {
        BotPersona.Persona bp = BotPersona.of(botId);
        Persona p = persona(botId);
        Voice v = VOICES.get(bp.type());
        String caps = p.caps() == Caps.LOWER ? "all lowercase" : p.caps() == Caps.SHOUT ? "in loud caps sometimes" : "with a capital first letter";
        return "You are " + v.says() + ". You are played by a " + (bp.playerFemale() ? "girl" : "guy") + ". You type " + caps + ", " + ("you".equals(SLANG[p.slang()][0]) ? "you spell words out" : "you type u, ur, r")
                + (p.end() == End.DOTS ? ", you trail off with .." : p.end() == End.EXCL ? ", you like a !" : "") + (p.typoPct() > 0 ? ", you make typos" : "")
                + (bp.talk() >= 70 ? ", you talk a lot" : bp.talk() < 35 ? ", you say little" : "") + ".";
    }

    /** Words, never numbers: any token with a digit is left as it is. */
    static String style(int botId, String line, Random r) {
        return style(botId, line, r, true);
    }

    /** Where a line is said: only AD may shout. */
    public enum Register { AD, TALK, WINDOW }

    public static String style(int botId, String line, Random r, Register reg) {
        return style(botId, line, r, reg == Register.AD);
    }

    /** shout = false: the trade window never shouts (the all-caps voice is for ads). */
    static String style(int botId, String line, Random r, boolean shout) {
        Persona p = persona(botId);
        String s = line.strip();
        if (!shout) {
            s = s.replaceFirst("(?i)^[sbt]>\s*", "");
        }
        String[] to = SLANG[p.slang()];
        for (int i = 0; i < SLANG_FROM.length; i++) {
            s = SLANG_FROM[i].matcher(s).replaceAll(to[i]);
        }
        StringBuilder out = new StringBuilder();
        String[] words = s.split(" ");
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            if (r.nextInt(100) < p.typoPct() && i > 0 && typable(w)) {
                w = typo(w, r);
            }
            out.append(i == 0 ? "" : " ").append(w);
        }
        s = out.toString();
        if (!p.commas()) {
            s = s.replace(", ", " ");
        }
        s = switch (p.caps()) {
            case LOWER -> s.toLowerCase();
            case SENTENCE -> s.isEmpty() ? s : java.lang.Character.toUpperCase(s.charAt(0)) + s.substring(1);
            case SHOUT -> shout && s.split(" ").length <= 4 ? s.toUpperCase() : s.toLowerCase();
        };
        s = switch (p.end()) {
            case PLAIN -> s.replaceAll("[.!]+$", "");
            case DOTS -> s.matches(".*[.!?]$") ? s : s + (r.nextInt(3) == 0 ? ".." : "");
            case EXCL -> s.replaceAll("\\.+$", "") + (s.matches(".*[.!?]$") || r.nextInt(3) != 0 ? "" : "!");
        };
        if (s.split(" ").length <= 8 && s.chars().noneMatch(java.lang.Character::isDigit) && r.nextInt(100) < p.emoPct()) {
            s += " " + EMOTES[p.emo()][r.nextInt(EMOTES[p.emo()].length)];
        }
        return s;
    }

    private static boolean typable(String w) {
        return w.length() >= 4 && w.chars().allMatch(java.lang.Character::isLowerCase);
    }

    private static String typo(String w, Random r) {
        int i = 1 + r.nextInt(w.length() - 2);
        return switch (r.nextInt(3)) {
            case 0 -> w.substring(0, i) + w.charAt(i + 1) + w.charAt(i) + w.substring(i + 2);
            case 1 -> w.substring(0, i) + w.substring(i + 1);
            default -> w.substring(0, i) + w.charAt(i) + w.substring(i);
        };
    }

    /** Milliseconds from his line arriving to the reply showing: a think pause plus typing, minus what the LLM already took. */
    static long delayMs(int botId, String line, long spentMs, Random r) {
        int chars = Math.min(line.length(), 200);
        long typing = Math.min(TYPING_MAX_MS, (long) chars * (CHAR_MIN_MS + persona(botId).typingSpeed()));
        return Math.max(0, THINK_MIN_MS + r.nextInt(THINK_SPREAD_MS) + typing - spentMs);
    }

    /** The look he takes at an equip before his first word about it: 1 s and half a second per scroll that passed, longer for a slow typist, never past 6 s; no dice, so the clock decides. */
    public static long readMs(int botId, int scrolls) {
        return Math.min(6000, (1000L + 500L * scrolls) * (CHAR_MIN_MS + persona(botId).typingSpeed()) / CHAR_MIN_MS);
    }

    /** Typing time for an in-window line (about 1-4 s): the persona's speed per character; 0 once the model already took over 3 s. */
    public static long windowMs(int botId, String line, long spentMs) {
        if (spentMs > 3000) {
            return 0;
        }
        int chars = Math.min(line.length(), 200);
        long typing = 500 + ThreadLocalRandom.current().nextInt(500) + (long) chars * (15 + persona(botId).typingSpeed() / 3);
        return Math.max(0, Math.min(4000, typing) - spentMs);
    }

    /** True for a model line a 2005 player would not write: assistant register, dashes, a long sentence, or machine words. Use before sending model text. */
    public static boolean rejects(String line) {
        if (line == null || ASSISTANT.matcher(line).matches() || leaks(line)) {
            return true;
        }
        for (String sentence : line.split("[.!?]+")) {
            if (!sentence.isBlank() && sentence.trim().split("\\s+").length > MAX_SENTENCE_WORDS) {
                return true;
            }
        }
        return false;
    }

    /** True for text that must never be shown in chat whoever wrote it. */
    static boolean leaks(String line) {
        return LEAK.matcher(line).matches() || swears(line);
    }

    public static boolean swears(String line) {
        return BANNED.matcher(line).find();
    }

    /** The one way out for a bot line: styled, delayed by typing time, never an error. spentMs: time already used since the player's line. */
    public static void deliver(int botId, String line, long spentMs, Consumer<String> send) {
        if (line == null || line.isBlank()) {
            return;
        }
        if (leaks(line)) {
            log.info("[bot {}] blocked line: {}", botId, line);
            return;
        }
        if (!live) {
            send.accept(line);
            return;
        }
        Random r = ThreadLocalRandom.current();
        String out = style(botId, line, r);
        long wait = delayMs(botId, out, spentMs, r);
        Runnable go = () -> {
            try {
                send.accept(out);
            } catch (RuntimeException e) {
                log.info("[bot {}] send failed: {}", botId, e.toString());
            }
        };
        if (wait <= 0) {
            go.run();
        } else {
            LATER.schedule(go, wait, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
    }

    /** In-window trade chat is typed at once (the deal steps run in order): the line in his voice, or null when it must not be shown. */
    public static String styled(int botId, String line) {
        if (line == null || line.isBlank() || leaks(line)) {
            return null;
        }
        return live ? style(botId, line, ThreadLocalRandom.current(), false) : line;
    }

    public static void map(Character bot, String line) {
        map(bot, null, line);
    }

    /** `to`: the player the line is for (null = everyone in earshot). */
    public static void map(Character bot, Character to, String line) {
        map(bot, to, line, null);
    }

    /** instead: asked when the line is due (styled line, its note); true = it went out another way, so the line is not sent here. */
    public static void map(Character bot, Character to, String line, BiPredicate<String, String> instead) {
        String how = BotTalk.takeHow("template");
        deliver(bot.getId(), line, 0, s -> {
            if (instead != null && instead.test(s, how)) {
                return;
            }
            bot.getMap().broadcastMessage(PacketCreator.getChatText(bot.getId(), s, false, 0));
            BotTalk.emit(bot, to, BotTalk.Kind.SAY, BotTalk.Chan.MAP, 0, 0, 0, s, how);
            told(bot, to, s);
        });
    }

    /** A line in the chat of the stall he is in (his own, or one he visits), for a real player; bots get none. */
    public static void shop(Character bot, Character to, String line, long spentMs) {
        server.maps.PlayerShop shop = bot.getPlayerShop();
        if (shop != null && !(to.getClient() instanceof BotClient)) {
            String how = BotTalk.takeHow("template");
            deliver(bot.getId(), line, spentMs, s -> {
                if (bot.getPlayerShop() == shop) {
                    shop.chat(bot.getClient(), s);
                    BotTalk.emit(bot, to, BotTalk.Kind.SAY, BotTalk.Chan.SHOP, 0, 0, 0, s, how);
                }
            });
        }
    }

    /** A whisper to a real player; bots get none. */
    public static void whisper(Character bot, Character to, String line, long spentMs) {
        whisper(bot, to, line, spentMs, null);
    }

    public static void whisper(Character bot, Character to, String line, long spentMs, BiPredicate<String, String> instead) {
        if (!(to.getClient() instanceof BotClient) && mayWhisper(bot, to)) {
            String how = BotTalk.takeHow("template");
            deliver(bot.getId(), line, spentMs, s -> {
                if (instead != null && instead.test(s, how)) {
                    return;
                }
                to.sendPacket(PacketCreator.getWhisperReceive(bot.getName(), bot.getClient().getChannel() - 1, false, s));
                BotTalk.emit(bot, to, BotTalk.Kind.SAY, BotTalk.Chan.WHISPER, 0, 0, 0, s, how);
                told(bot, to, s);
            });
        }
    }

    private static final long PROMPT_MS = 15 * 60_000L;
    private static final java.util.Map<Long, Long> PROMPTED = new java.util.concurrent.ConcurrentHashMap<>();

    /** He wrote to this bot (a whisper, his name in map chat, an invite he sent): the bot may whisper back for a while. */
    public static void prompted(Character bot, Character to) {
        PROMPTED.put((long) bot.getId() << 32 | to.getId() & 0xffffffffL, BotClock.now());
    }

    /** A bot whispers a real player only when he is on that player's buddy list, or the player spoke to him first just now. */
    public static boolean mayWhisper(Character bot, Character to) {
        if (to.getClient() instanceof BotClient || to.getBuddylist() != null && to.getBuddylist().containsVisible(bot.getId())) {
            return true;
        }
        Long at = PROMPTED.get((long) bot.getId() << 32 | to.getId() & 0xffffffffL);
        return at != null && BotClock.now() - at < PROMPT_MS;
    }

    /** What he said to a real player goes in their shared history, so the model knows it when the player answers. */
    private static void told(Character bot, Character to, String line) {
        if (to == null || to.getClient() instanceof BotClient) {
            return;
        }
        BotConvo.add(bot.getId(), to.getId(), "me: " + line);
    }
}
