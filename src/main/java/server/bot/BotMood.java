package server.bot;

import client.Character;
import net.server.channel.handlers.FaceExpressionHandler;

import java.util.Random;
import java.util.regex.Pattern;

/**
 * A bot's face reacts to what is said to or around him and to what happens to him, never on its own: a chance, a short human delay and
 * a cooldown per bot. Face ids are the free set 1..7 (Face.wz order: hit, smile, troubled, cry, angry, bewildered, stunned); the cash
 * faces above 7 stay unused.
 */
public final class BotMood {
    public enum Mood {
        SMILE(2), SAD(3), CRY(4), ANGRY(5), SURPRISE(6);

        final int face;

        Mood(int face) {
            this.face = face;
        }
    }

    static final long COOLDOWN_MS = 30_000, DELAY_MIN_MS = 600, DELAY_SPAN_MS = 1_800;
    public static final int TO_ME_PCT = 55, AROUND_PCT = 12;
    private static final FaceExpressionHandler EMOTE = new FaceExpressionHandler();
    private static final Pattern INSULT = Pattern.compile("(?i)\\b(idiot|stupid|noob|trash|suck\\w*|dumb|shut up|ugly|loser|scam\\w*|useless|hate you)\\b|fuck|bitch");
    private static final Pattern WOW = Pattern.compile("(?i)\\b(wow|omg|whoa|no way|insane|crazy)\\b");
    private static final Pattern LAUGH = Pattern.compile("(?i)\\b(lol|lmao|rofl|haha\\w*|hehe\\w*|xd|funny|joke)\\b");
    private static final Pattern NICE = Pattern.compile("(?i)\\b(hi|hello|hey|yo|thanks|thank you|thx|ty|nice|gj|gz|congrats|cute|cool|love|awesome|pretty|welcome)\\b");

    private volatile Mood pending;
    private volatile long at, coolUntil;

    /** What a line of chat makes him feel, or null. */
    static Mood hear(String text, Random r) {
        if (INSULT.matcher(text).find()) {
            return r.nextBoolean() ? Mood.ANGRY : Mood.CRY;
        }
        if (WOW.matcher(text).find()) {
            return Mood.SURPRISE;
        }
        return LAUGH.matcher(text).find() || NICE.matcher(text).find() ? Mood.SMILE : null;
    }

    /** The one entry for every trigger: a bot (not a player) maybe reacts, pct percent of the time. */
    public static void react(Character c, Mood m, int pct) {
        Bot b = c == null ? null : BotRoster.BOTS.get(c.getId());
        if (b != null && m != null) {
            b.mood.react(m, pct, BotClock.now(), Bot.rng());
        }
    }

    public static void onChat(Character c, String text, int pct) {
        react(c, hear(text, Bot.rng()), pct);
    }

    static void onEvent(Character c, BotEvents.Kind k, int a, int result) {
        switch (k) {
            case SCROLL -> react(c, result == 1 ? Mood.SMILE : Bot.rng().nextBoolean() ? Mood.CRY : Mood.ANGRY, result == 1 ? 60 : 85);
            case LEVEL -> react(c, Mood.SMILE, 80);
            case DEATH -> react(c, Mood.CRY, 85);
            case TRADE, SHOP_SALE -> react(c, Mood.SMILE, 45);
            case PARTY, BUDDY -> react(c, a == 1 ? Mood.SMILE : null, 45);
            case REJECT -> react(c, a == 2 ? Mood.SAD : null, 60);
            default -> { }
        }
    }

    void react(Mood m, int pct, long now, Random r) {
        if (pending == null && now >= coolUntil && r.nextInt(100) < pct) {
            pending = m;
            at = now + DELAY_MIN_MS + (long) (r.nextDouble() * DELAY_SPAN_MS);
        }
    }

    /** The face id to show now, or 0; starts the cooldown. */
    int due(long now) {
        Mood m = pending;
        if (m == null || now < at) {
            return 0;
        }
        pending = null;
        coolUntil = now + COOLDOWN_MS;
        return m.face;
    }

    void tick(Character c, long now) {
        int face = due(now);
        if (face > 0) {
            EMOTE.handlePacket(BotPackets.in(BotActs.emote(face)), c.getClient());
        }
    }
}
