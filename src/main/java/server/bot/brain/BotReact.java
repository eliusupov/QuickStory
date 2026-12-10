package server.bot.brain;

import client.Character;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotHooks;
import server.bot.BotRoster;
import server.bot.brain.BotRelation.Event;
import server.bot.life.BotLife;
import server.life.Monster;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * What a bot says when a real player does something: thanks for a buff, a sale or an invite, "gz" on a level-up, a grumble at a kill steal.
 * Pool lines through BotVoice, no model. Each is a chance by persona and relation, a cooldown per bot and player, and a cap per player
 * so a crowd answers with one or two voices. The same events feed BotRelation.
 */
public final class BotReact {
    enum Kind {
        THANKS(5 * 60_000L), GZ(20 * 60_000L), KS(5 * 60_000L), PARTY(10 * 60_000L), HELP(10 * 60_000L), INCIDENT(5 * 60_000L);

        final long cooldownMs;

        Kind(long cooldownMs) {
            this.cooldownMs = cooldownMs;
        }
    }

    // behaviour, not game data
    static final long WINDOW_MS = 2 * 60_000L;
    static final int WINDOW_MAX = 2;      // voices per player and kind in the window
    static final int SALE_PCT = 60, THANKS_PCT = 40, GZ_PCT = 12, KS_PCT = 50, PARTY_PCT = 55;
    static final double KS_SHARE = 0.25;  // of the mob's max HP: what he must have dealt for a steal to count
    private static final double[] FRIENDLY = {0.5, 1.0, 0.8}; // by BotLife.Type: LAZY, CAREFUL, AGGRESSIVE
    private static final double[] GRUMPY = {0.1, 0.5, 1.0};
    private static final double FRIEND_BONUS = 1.5;

    static final String[] TY = {"ty", "thx", "ty!", "thanks", "tyvm", "thank u", "ty ^^"};
    static final String[] TY_BUFF = {"ty", "thx", "ty for the buff", "thx for the buff", "ty!", "nice, ty"};
    static final String[] TY_SALE = {"ty", "thx!", "ty for buying", "thanks", "enjoy", "ty, come again"};
    static final String[] GZ = {"gz", "gz!", "grats", "gratz", "congrats", "gz :D", "gj"};
    static final String[] ANNOYED = {"ks", "ks much?", "hey i was hitting that", "dude that was mine", "ugh ks", "seriously?", "mine lol"};
    static final String[] PARTY = {"ty", "hi", "yo", "ty for inv", "hey", "hi!"};
    static final String[] AGAIN = {"yo again", "hey again", "oh hey", "sup", "hey"};
    static final String[] AGAIN_NAMED = {"hey %s", "sup %s", "oh hey %s", "yo %s"};
    static final String[] FRIENDLY_NAMED = {"yo %s!", "hey %s :D", "%s! sup", "long time %s"};

    private static final Map<Long, Long> COOL = new HashMap<>();
    private static final Map<Long, ArrayDeque<Long>> WINDOW = new HashMap<>();

    private BotReact() {
    }

    /** Tests. */
    public static synchronized void clear() {
        COOL.clear();
        WINDOW.clear();
    }

    private static long key(int botId, int playerId, Kind k) {
        return ((long) botId << 32 | (playerId & 0xffffffffL)) * 8 + k.ordinal();
    }

    /** True once per cooldown for this bot, player and kind. */
    static synchronized boolean once(int botId, int playerId, Kind k, long now) {
        Long last = COOL.get(key(botId, playerId, k));
        if (last != null && now - last < k.cooldownMs) {
            return false;
        }
        if (COOL.size() > 20_000) {
            COOL.values().removeIf(t -> now - t > 3_600_000L);
        }
        COOL.put(key(botId, playerId, k), now);
        return true;
    }

    /** The gate for a line: the chance, the pair cooldown, and the per-player cap. */
    static synchronized boolean allow(int botId, int playerId, Kind k, long now, int pct, Random r) {
        if (r.nextInt(100) >= pct) {
            return false;
        }
        Long last = COOL.get(key(botId, playerId, k));
        ArrayDeque<Long> w = WINDOW.computeIfAbsent((long) playerId * 8 + k.ordinal(), x -> new ArrayDeque<>());
        while (!w.isEmpty() && now - w.peekFirst() >= WINDOW_MS) {
            w.pollFirst();
        }
        if (last != null && now - last < k.cooldownMs || w.size() >= WINDOW_MAX) {
            return false;
        }
        COOL.put(key(botId, playerId, k), now);
        w.addLast(now);
        return true;
    }

    /** The chance after persona and what he thinks of the player: a scammer gets none, a friend more. */
    static int pct(int base, int botId, double[] byType, BotRelation.Row rel) {
        if (rel.scammer()) {
            return 0;
        }
        return (int) Math.min(100, Math.round(base * byType[BotLife.type(botId).ordinal()] * (rel.friend() ? FRIEND_BONUS : 1)));
    }

    private static boolean real(Character c) {
        return c != null && !(c.getClient() instanceof BotClient);
    }

    private static boolean bot(Character c) {
        return c != null && c.getClient() instanceof BotClient && BotRoster.BOTS.containsKey(c.getId());
    }

    private static boolean near(Character bot, Character p) {
        return bot.getMap() == p.getMap() && Math.abs(bot.getPosition().x - p.getPosition().x) <= BotHooks.SCREEN_W
                && Math.abs(bot.getPosition().y - p.getPosition().y) <= BotHooks.SCREEN_H;
    }

    private static String pick(String[] pool, Random r) {
        return pool[r.nextInt(pool.length)];
    }

    private static void say(Character bot, String line) {
        BotEvents.emit(bot, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, line);
        BotVoice.map(bot, line);
    }

    private static void thank(Character bot, Character p, int base, String[] pool, Random r) {
        BotRelation.Row rel = BotRelation.get(bot.getId(), p.getId());
        if (near(bot, p) && allow(bot.getId(), p.getId(), Kind.THANKS, BotClock.now(), pct(base, bot.getId(), FRIENDLY, rel), r)) {
            say(bot, pick(pool, r));
        }
    }

    /** A real player bought from his stall. */
    public static void sold(Character owner, int buyerId) {
        Character buyer = owner.getMap() == null ? null : owner.getMap().getCharacterById(buyerId);
        if (real(buyer) && bot(owner)) {
            BotRelation.note(owner.getId(), buyer, Event.FAIR_DEAL);
            thank(owner, buyer, SALE_PCT, TY_SALE, Bot.rng());
        }
    }

    /** A trade window with a real player went through; gift: he gave and got nothing. */
    public static void traded(Character bot, Character p, boolean gift) {
        if (real(p) && bot(bot)) {
            BotRelation.note(bot.getId(), p, gift ? Event.GIFT : Event.FAIR_DEAL);
            thank(bot, p, SALE_PCT, TY, Bot.rng());
        }
    }

    /** A buff or heal landed from one character on another; only a real player and a bot matter. */
    public static void buffed(Character from, Character to) {
        if (real(from) && bot(to)) {
            if (once(to.getId(), from.getId(), Kind.HELP, BotClock.now())) {
                BotRelation.note(to.getId(), from, Event.HELPED_ME);
            }
            thank(to, from, THANKS_PCT, TY_BUFF, Bot.rng());
        } else if (bot(from) && real(to) && once(from.getId(), to.getId(), Kind.HELP, BotClock.now())) {
            BotRelation.note(from.getId(), to, Event.HELPED_HIM);
        }
    }

    /** A real player gained a level: bots on his screen may say gz, one or two at most. */
    public static void levelUp(Character p) {
        if (!real(p) || p.getMap() == null) {
            return;
        }
        Random r = Bot.rng();
        List<Character> here = new java.util.ArrayList<>(p.getMap().getAllPlayers());
        Collections.shuffle(here, r);
        long now = BotClock.now();
        for (Character c : here) {
            if (bot(c) && near(c, p) && allow(c.getId(), p.getId(), Kind.GZ, now, pct(GZ_PCT, c.getId(), FRIENDLY, BotRelation.get(c.getId(), p.getId())), r)) {
                say(c, pick(GZ, r));
            }
        }
    }

    /** A mob died to `killer`: a bot who did most of its damage and is not with him was robbed. */
    public static void killed(Monster m, Character killer) {
        if (!real(killer) || killer.getMap() == null) {
            return;
        }
        Map<Integer, Long> dmg = m.damageTaken();
        long his = dmg.getOrDefault(killer.getId(), 0L);
        Random r = Bot.rng();
        long now = BotClock.now();
        for (Map.Entry<Integer, Long> e : dmg.entrySet()) {
            Bot b = BotRoster.BOTS.get(e.getKey());
            Character c = b == null ? null : b.bot;
            if (c == null || c.getMap() != killer.getMap() || c.isPartyMember(killer.getId()) || b.leader() == killer
                    || e.getValue() < m.getMaxHp() * KS_SHARE || e.getValue() <= his || !once(c.getId(), killer.getId(), Kind.INCIDENT, now)) {
                continue;
            }
            BotRelation.Row rel = BotRelation.note(c.getId(), killer, Event.KS);
            if (allow(c.getId(), killer.getId(), Kind.KS, now, pct(KS_PCT, c.getId(), GRUMPY, rel), r)) {
                say(c, pick(ANNOYED, r));
            }
        }
    }

    /** He accepted a real player's party invite. */
    public static void joined(Character bot, Character leader) {
        if (!real(leader) || !bot(bot)) {
            return;
        }
        long now = BotClock.now();
        if (once(bot.getId(), leader.getId(), Kind.HELP, now)) {
            BotRelation.note(bot.getId(), leader, Event.HELPED_HIM);
        }
        Random r = Bot.rng();
        if (leader.getParty() != null && allow(bot.getId(), leader.getId(), Kind.PARTY, now, pct(PARTY_PCT, bot.getId(), FRIENDLY, BotRelation.get(bot.getId(), leader.getId())), r)) {
            String line = pick(PARTY, r);
            BotEvents.emit(bot, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.PARTY.ordinal(), 0, 0, 0, line);
            BotVoice.deliver(bot.getId(), line, 0, s -> leader.getWorldServer().partyChat(leader.getParty(), s, bot.getName()));
        }
    }

    /** A greeting for a player he knows; null when he does not. */
    public static String greeting(BotRelation.Row rel, Random r) {
        if (!rel.known() || rel.scammer()) {
            return null;
        }
        if (rel.name().isEmpty() || r.nextBoolean()) {
            return pick(AGAIN, r);
        }
        return String.format(pick(rel.friend() ? FRIENDLY_NAMED : AGAIN_NAMED, r), rel.name());
    }
}
