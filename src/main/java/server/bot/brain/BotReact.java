package server.bot.brain;

import client.Character;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotUptime;
import server.bot.BotEvents;
import server.bot.BotHooks;
import server.bot.BotRoster;
import server.bot.BotTalk;
import server.bot.brain.BotRelation.Event;
import server.bot.life.BotPersona;
import server.life.Monster;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.ToDoubleFunction;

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
    // how readily he answers (social) and how fast he gets annoyed (risk): BotPersona's knobs, 0..1
    private static final ToDoubleFunction<BotPersona.Persona> FRIENDLY = p -> 0.25 + p.social() * 0.009, GRUMPY = p -> p.risk() / 100.0;
    private static final double FRIEND_BONUS = 1.5;

    static final String[] TY = {"ty", "thx", "ty!", "thanks", "tyvm", "thank u", "ty ^^"};
    static final String[] TY_BUFF = {"ty", "thx", "ty for the buff", "thx for the buff", "ty!", "nice, ty"};
    static final String[] TY_SALE = {"ty", "thx!", "ty for buying", "thanks", "enjoy", "ty, come again"};
    static final String[] GZ = {"gz", "gz!", "grats", "gratz", "congrats", "gz :D", "gj"};
    static final String[] ANNOYED = {"ks", "ks much?", "hey i was hitting that", "dude that was mine", "ugh ks", "seriously?", "mine lol"};
    static final String[] SORRY = {"sry", "mb sry", "oops sry", "my bad", "sorry!", "oh sry"};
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
    static int pct(int base, int botId, ToDoubleFunction<BotPersona.Persona> byPersona, BotRelation.Row rel) {
        if (rel.scammer()) {
            return 0;
        }
        return (int) Math.min(100, Math.round(base * byPersona.applyAsDouble(BotPersona.of(botId)) * (rel.friend() ? FRIEND_BONUS : 1)));
    }

    /** 0..1: how readily he answers a stranger, by persona. */
    public static double friendliness(int botId) {
        return FRIENDLY.applyAsDouble(BotPersona.of(botId));
    }

    /** He is told he kill-stole: an apology, no model. */
    public static void sorry(Character bot, Character to) {
        say(bot, to, pick(bot.getId(), "SORRY", SORRY, Bot.rng()));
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

    // what each player type says besides the common pools (type.pool = line|line); a type uses them 60% of the time
    private static final Map<String, String[]> OWN = new HashMap<>();

    static {
        for (String e : ("CHILL.TY=ty man|cheers;CHILL.GZ=gz man|nice one;CHILL.ANNOYED=eh ks|bro, my mob;CHILL.SORRY=my bad man|oops;CHILL.PARTY=hey|sup;CHILL.AGAIN=sup man|yo;"
                + "GRINDER.TY=ty|k ty;GRINDER.GZ=gz|gj;GRINDER.ANNOYED=ks|my mob;GRINDER.SORRY=sry|mb;GRINDER.PARTY=hi|k;GRINDER.AGAIN=yo|hey;"
                + "MERCHANT.TY=thanks, appreciated|ty, pleasure;MERCHANT.GZ=gz, nice level|congrats;MERCHANT.ANNOYED=that was my mob|please dont ks;MERCHANT.SORRY=sorry about that|my mistake;MERCHANT.PARTY=hello|ty for the inv;MERCHANT.AGAIN=hello again|good to see u;"
                + "SOCIAL.TY=ty!! :D|thank u!|tysm;SOCIAL.GZ=gz!!|omg gz :D|grats!!;SOCIAL.ANNOYED=aww ks|hey i was hitting that!;SOCIAL.SORRY=omg sry!|sorry sorry;SOCIAL.PARTY=hi!! :D|yay ty for inv;SOCIAL.AGAIN=hiii again!|omg hi!;"
                + "SHY.TY=ty..|thanks;SHY.GZ=gz..|congrats;SHY.ANNOYED=um ks..|that was mine..;SHY.SORRY=sorry..|im sorry;SHY.PARTY=hi..|ty;SHY.AGAIN=oh.. hi|hey..;"
                + "JOKER.TY=ty lol|aww ty|ty ty ty;JOKER.GZ=gz lol|ez gz|grats noob jk;JOKER.ANNOYED=ks lol|my mob thief;JOKER.SORRY=oops lol|sry not sry;JOKER.PARTY=lets goooo|ty lol;JOKER.AGAIN=u again lol|oh no its u;"
                + "VET.TY=ty, good luck out there|thanks;VET.GZ=gz, keep it up|nice one;VET.ANNOYED=hey, thats mine|easy on the ks;VET.SORRY=sorry about that|my bad;VET.PARTY=ty for the inv|hello;VET.AGAIN=hey, good to see u|hello again;"
                + "FASHION.TY=ty :D|aww ty ^^;FASHION.GZ=gz ^^|congrats :D;FASHION.ANNOYED=hey thats mine!|ks :(;FASHION.SORRY=sry ^^|oops sry;FASHION.PARTY=hi ^^|ty :D;FASHION.AGAIN=hi again ^^|hey :D").split(";")) {
            String[] kv = e.split("=");
            OWN.put(kv[0], kv[1].split("\\|"));
        }
    }

    private static String pick(int botId, String name, String[] pool, Random r) {
        String[] own = OWN.get(BotPersona.of(botId).type() + "." + name);
        return own != null && r.nextInt(100) < 60 ? pick(own, r) : pick(pool, r);
    }

    private static String pick(String[] pool, Random r) {
        return pool[r.nextInt(pool.length)];
    }

    private static void say(Character bot, Character to, String line) {
        BotEvents.emit(bot, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, line);
        BotVoice.map(bot, to, line);
    }

    /** allow() plus a bot_talk row with what decided: 1 said, 0 chance, 2 cooldown, 3 per-player cap. */
    private static boolean decide(Character bot, Character p, Kind k, int pct, Random r) {
        long now = BotClock.now();
        boolean roll = r.nextInt(100) < pct;
        boolean ok = roll && allow(bot.getId(), p.getId(), k, now, 100, r);
        int why = ok ? 1 : !roll ? 0 : onCooldown(bot.getId(), p.getId(), k, now) ? 2 : 3;
        BotTalk.emit(bot, p, BotTalk.Kind.REACT, BotTalk.Chan.WORLD, k.ordinal(), pct, why, k.name().toLowerCase() + (ok ? ": said something" : why == 0 ? ": rolled no" : why == 2 ? ": cooldown" : ": voices cap"), null);
        return ok;
    }

    private static synchronized boolean onCooldown(int botId, int playerId, Kind k, long now) {
        Long last = COOL.get(key(botId, playerId, k));
        return last != null && now - last < k.cooldownMs;
    }

    private static void thank(Character bot, Character p, int base, String[] pool, Random r) {
        BotRelation.Row rel = BotRelation.get(bot.getId(), p.getId());
        if (near(bot, p) && decide(bot, p, Kind.THANKS, pct(base, bot.getId(), FRIENDLY, rel), r)) {
            say(bot, p, pick(bot.getId(), "TY", pool, r));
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
            if (bot(c) && near(c, p) && decide(c, p, Kind.GZ, pct(GZ_PCT, c.getId(), FRIENDLY, BotRelation.get(c.getId(), p.getId())), r)) {
                say(c, p, pick(c.getId(), "GZ", GZ, r));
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
            BotTalk.emit(c, killer, BotTalk.Kind.KS, BotTalk.Chan.WORLD, m.getId(), 0, 0, "he did " + e.getValue() + " of " + m.getMaxHp() + " hp, the killer " + his, "kill stolen");
            if (decide(c, killer, Kind.KS, pct(KS_PCT, c.getId(), GRUMPY, rel), r)) {
                say(c, killer, server.bot.life.BotSocialLife.ksLine(c.getId(), rel.ks(), r));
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
        BotMemory.add(bot.getId(), leader.getId(), BotMemory.Kind.PARTY, "you partied with him (he invited you)", 4);
        Random r = Bot.rng();
        if (leader.getParty() != null && decide(bot, leader, Kind.PARTY, pct(PARTY_PCT, bot.getId(), FRIENDLY, BotRelation.get(bot.getId(), leader.getId())), r)) {
            String line = pick(bot.getId(), "PARTY", PARTY, r);
            BotEvents.emit(bot, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.PARTY.ordinal(), 0, 0, 0, line);
            BotVoice.deliver(bot.getId(), line, 0, s -> {
                leader.getWorldServer().partyChat(leader.getParty(), s, bot.getName());
                BotTalk.emit(bot, leader, BotTalk.Kind.SAY, BotTalk.Chan.PARTY, 0, 0, 0, s, "template");
            });
        }
    }

    static final String[] LONG_TIME = {"%s!! long time no see", "oh %s, been a while", "%s where u been", "hey %s, long time"};
    static final String[] PARTY_AGAIN = {"hey %s, party again?", "yo %s wanna hunt?", "%s! hunt again?"};
    static final String[] DEAL_AGAIN = {"hey %s, got more stuff?", "%s! another deal?", "oh hey %s, need anything?"};
    static final String[] WARY = {"oh its %s", "%s.. dont ks me again", "hey %s"};

    /** A greeting for a player he knows; null when he does not. */
    public static String greeting(BotRelation.Row rel, Random r) {
        return greeting(0, rel, false, BotUptime.now(), r);
    }

    /** He talks to this player: the greeting from what he knows (name, how long, deals, party, ks), and the first talk makes them known. */
    public static String greet(Character bot, Character player, BotRelation.Row rel, Random r) {
        String line = greeting(bot.getId(), rel, BotMemory.has(bot.getId(), player.getId(), BotMemory.Kind.PARTY), BotUptime.now(), r);
        BotMemory.writer.execute(() -> { // the tick thread never waits on the database
            BotRelation.meet(bot.getId(), player);
            BotMemory.seen(bot.getId(), player.getId(), player.getName(), player.getLevel(), server.bot.JobFamily.display(player.getJob()), player.getMap().getMapName());
        });
        return line;
    }

    private static String again(int botId, Random r) {
        return botId == 0 ? pick(AGAIN, r) : pick(botId, "AGAIN", AGAIN, r);
    }

    static String greeting(int botId, BotRelation.Row rel, boolean partied, long now, Random r) {
        if (!rel.known() || rel.scammer()) {
            return null;
        }
        if (rel.name().isEmpty()) {
            return again(botId, r);
        }
        long days = Math.max(0, (now - rel.lastSeen()) / 86_400_000L);
        String[] ctx = days >= 4 ? LONG_TIME : rel.ks() > 0 && !rel.friend() ? WARY : partied ? PARTY_AGAIN : rel.deals() > 0 ? DEAL_AGAIN : null;
        if (ctx != null && r.nextInt(100) < 60) {
            return String.format(pick(ctx, r), rel.name());
        }
        return r.nextBoolean() ? again(botId, r) : String.format(pick(rel.friend() ? FRIENDLY_NAMED : AGAIN_NAMED, r), rel.name());
    }
}
