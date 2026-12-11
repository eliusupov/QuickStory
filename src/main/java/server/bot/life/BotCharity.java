package server.bot.life;

import client.Character;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.brain.BotBrain;
import server.bot.brain.BotRelation;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A real player begs a bot for mesos ("1k plz", "can i have 5k"): some give, by his generosity, how he sees the player and how much is asked, by dropping mesos he owns
 * (the MesoDropHandler path: 10..50000, taken from his own purse). Nothing is ever created. Items go through the trade driver.
 */
public final class BotCharity {
    // behaviour, not game data
    static final int DEFAULT_ASK = 1000, MIN = 10, MAX = 50_000, PURSE_DIV = 10;
    static final long PAIR_GAP_MS = 30 * 60_000L;
    static final double STRANGER = 0.3, KNOWN = 0.6, FRIEND = 0.9;

    private static final Pattern AMOUNT = Pattern.compile("(?i)(\\d+(?:[.,]\\d+)?)\\s*([km])?\\b");
    private static final Pattern BEG = Pattern.compile("(?i)^\\W*(?:(?:hey|hi|yo|pls|plz|please)\\s+)*(?:(?:can|could|may) (?:i|u|you) (?:have|get|spare|give(?: me)?)|gimme|give me|spare(?: me)?|any spare|got any|pls give|plz give|u got)\\b.*"
            + "\\b(?:mesos?|money|\\d+(?:[.,]\\d+)?\\s*[km])\\b.*|^\\W*\\d+(?:[.,]\\d+)?\\s*[km]\\s*(?:mesos?\\s*)?(?:pls|plz|please)\\W*$|^\\W*(?:pls|plz)\\s+(?:give|spare)\\b.*\\b(?:mesos?|money|\\d+\\s*[km])\\b.*");

    /** What the bot has and can do right now; tests stub it. */
    interface Hands {
        int mesos();

        boolean near();

        void drop(int mesos);
    }

    private static final Map<Long, Long> GAVE = new ConcurrentHashMap<>();

    private BotCharity() {
    }

    static void clear() {
        GAVE.clear();
    }

    /** The mesos he asked for, 0 when the line is not a plea for mesos. */
    static int asked(String text) {
        if (!BEG.matcher(text).matches()) {
            return 0;
        }
        Matcher m = AMOUNT.matcher(text);
        if (!m.find()) {
            return DEFAULT_ASK;
        }
        double n = Double.parseDouble(m.group(1).replace(',', '.'));
        String u = m.group(2) == null ? "" : m.group(2).toLowerCase();
        double v = n * (u.equals("k") ? 1_000 : u.equals("m") ? 1_000_000 : 1);
        return (int) Math.min(Integer.MAX_VALUE, Math.round(v));
    }

    private static double sizeFactor(int amount) {
        return amount <= 1_000 ? 1 : amount <= 5_000 ? 0.6 : amount <= 20_000 ? 0.25 : 0.05;
    }

    /** Mesos to drop: 0 = no. */
    static int decide(int botId, int playerId, BotSocialLife.Rel rel, int amount, int purse, long now, Random r) {
        long k = BotSocialLife.key(botId, playerId);
        Long last = GAVE.get(k);
        if (rel.scammer() || rel.score() < 0 || last != null && now - last < PAIR_GAP_MS) {
            return 0;
        }
        int cap = Math.min(MAX, purse / PURSE_DIV);
        if (cap < MIN) {
            return 0;
        }
        double base = rel.friend() ? FRIEND : rel.known() ? KNOWN : STRANGER;
        double chance = BotPersona.of(botId).generous() / 100.0 * base * sizeFactor(amount);
        if (r.nextDouble() >= chance) {
            return 0;
        }
        return Math.max(MIN, Math.min(amount, cap));
    }

    private static final String[] NO = {"nope", "no lol", "i need it", "sry cant", "ask someone else"};
    private static final String[] BROKE = {"im broke too", "i have no mesos lol", "sry im poor"};
    private static final String[] AGAIN = {"i just gave u some", "i already gave u"};
    private static final String[] YES = {"here u go", "sure, dropped", "np, take it", "k dropped some"};
    private static final String[] LESS = {"only got a bit, take it", "here, that's all i can spare", "dropped what i can"};

    static String line(int given, int amount, boolean again, int purse, Random r) {
        if (again) {
            return BotSocialLife.pick(AGAIN, r);
        }
        return given > 0 ? BotSocialLife.pick(given < amount ? LESS : YES, r) : BotSocialLife.pick(purse / PURSE_DIV < MIN ? BROKE : NO, r);
    }

    /** The whole move for one bot and one plea: decide, drop, answer. Returns the line. */
    static String act(int botId, int playerId, BotSocialLife.Rel rel, String text, Hands h, long now, Random r) {
        int amount = asked(text);
        boolean again = GAVE.containsKey(BotSocialLife.key(botId, playerId)) && now - GAVE.get(BotSocialLife.key(botId, playerId)) < PAIR_GAP_MS;
        int give = h.near() ? decide(botId, playerId, rel, amount, h.mesos(), now, r) : 0;
        if (give > 0) {
            h.drop(give);
            GAVE.put(BotSocialLife.key(botId, playerId), now);
        }
        return line(give, amount, again && give == 0, h.mesos(), r);
    }

    static boolean heard(Character speaker, String text, BotBrain.Chat chat, List<Bot> named) {
        if (asked(text) <= 0) {
            return false;
        }
        Bot b = BotSocialLife.nearest(speaker, named);
        if (b == null || b.bot() == null) {
            return false;
        }
        Character bot = b.bot();
        BotRelation.Row row = BotRelation.get(bot.getId(), speaker.getId());
        BotSocialLife.Rel rel = new BotSocialLife.Rel(row.known(), row.friend(), row.scammer(), row.score());
        Hands hands = new Hands() {
            public int mesos() {
                return bot.getMeso();
            }

            public boolean near() {
                return bot.getMap() == speaker.getMap() && bot.getPosition().distance(speaker.getPosition()) <= server.bot.BotHooks.SCREEN_W / 2.0;
            }

            public void drop(int mesos) {
                bot.gainMeso(-mesos, false, true, false);
                bot.getMap().spawnMesoDrop(mesos, bot.getPosition(), bot, speaker, false, (byte) 0, (short) 0);
                server.bot.BotTalk.emit(bot, speaker, server.bot.BotTalk.Kind.GIFT, server.bot.BotTalk.Chan.WORLD, 0, mesos, 0, "dropped " + mesos + " mesos", "asked in chat");
            }
        };
        BotSocialLife.say(bot, speaker, chat, act(bot.getId(), speaker.getId(), rel, text, hands, BotClock.now(), Bot.rng()), "begged for mesos");
        return true;
    }
}
