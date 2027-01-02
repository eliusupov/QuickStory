package server.bot.party;

import client.Character;
import config.YamlConfig;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import net.server.world.Party;
import net.server.world.PartyOperation;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.brain.BotReact;
import server.bot.brain.BotSocial;
import server.bot.brain.BotVoice;
import server.bot.life.BotHangout;
import server.bot.life.BotWorld;
import server.bot.shop.BotDeal;
import tools.PacketCreator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * A real player's party call ("who wants party", "lf pq"), "invite me", or his "ok" to a bot's "party?": the suitable bots answer and
 * invite, all in code with pool lines. A bot that is not suitable stays quiet, or says why when he was named. The model is never asked.
 */
public final class BotRecruit {
    public enum Kind { CALL, INVITE_ME, YES }

    // behaviour, not game data
    static final int CALL_BOTS = 2;           // bots that answer one call
    static final long OFFER_MS = 60_000;      // his "ok" this soon after a bot's "party?" takes it
    static final long WAIT_MS = 90_000;       // a bot that opened a party waits this long for him to join

    private static final String PARTY = "(?:p+a+r+r*t+y+|pt|pq|kpq|lpq|opq)";
    private static final Pattern INVITE_ME = Pattern.compile("(?i)\\b(?:inv|invite|" + PARTY + ")\\s+(?:me|pls|plz)\\b|\\b(?:can|could|pls|plz|will)\\s+(?:u|you|ya)\\s+(?:inv|invite|" + PARTY + ")\\b|\\binv(?:ite)?\\b.*\\bme\\b");
    private static final Pattern CALL = Pattern.compile("(?i)\\b(?:who|anyone|anybody|any ?1|someone|somebody|any|lf[gm]?|looking for|need|needs|wanna|wana|want|wants|join|lets|let us|ready for)\\b[^.?!]*\\b" + PARTY + "\\b|^\\W*" + PARTY + "\\W*$|\\b" + PARTY + "\\s*\\?");
    private static final Pattern YES = Pattern.compile("(?i)^\\W*(?:ok|okay|k|kk|y|yes|yea|yeah|ya|yep|sure|sure thing|lets go|lets|why not|sup|pls|plz)\\W*$");

    static final String[] SENT = {"sure, inv sent", "ok sent u inv", "yea sending inv", "sure, check ur inv", "ok inv sent"};
    static final String[] ASK = {"me! inv me", "sure inv me", "i can, invite me", "inv me pls", "im in, inv me"};
    static final String[] NEED_PARTY = {"need party for that, inv me", "party me first", "inv me to party first"};

    static Invite invite = BotRecruit::send;

    interface Invite {
        boolean send(Character bot, Character to);
    }

    private static final Map<Long, Long> OFFERS = new ConcurrentHashMap<>();

    private BotRecruit() {
    }

    /** Tests. */
    public static void clear() {
        OFFERS.clear();
    }

    private static long key(int botId, int playerId) {
        return ((long) botId << 32) | (playerId & 0xffffffffL);
    }

    /** A bot asked this player "party?" on the map: his "ok" within OFFER_MS is a yes to him. */
    public static void offered(int botId, int playerId, long now) {
        OFFERS.put(key(botId, playerId), now);
    }

    private static boolean offering(int botId, int playerId, long now) {
        Long at = OFFERS.get(key(botId, playerId));
        return at != null && now - at < OFFER_MS;
    }

    public static Kind read(String text) {
        if (INVITE_ME.matcher(text).find()) {
            return Kind.INVITE_ME;
        }
        if (CALL.matcher(text).find()) {
            return Kind.CALL;
        }
        return YES.matcher(text).matches() ? Kind.YES : null;
    }

    /** Why this bot will not party with him, in his words; null = he will. */
    static String why(Bot b, Character speaker, long now) {
        Character me = b.bot;
        if (me == null || !me.isAlive()) {
            return "";
        }
        if (me.getParty() != null) {
            return speaker.getParty() != null && speaker.getParty().getId() == me.getParty().getId() ? "we r in a party already" : "im in a party already";
        }
        if (speaker.getLevel() < 10 && !YamlConfig.config.server.USE_PARTY_FOR_STARTERS) {
            return "u need lvl 10 for party";
        }
        int gap = me.getLevel() - speaker.getLevel();
        if (gap > BotSocial.PARTY_LEVEL_GAP) {
            return "im way higher lvl than u";
        }
        if (gap < -BotSocial.PARTY_LEVEL_GAP) {
            return "ur lvl is too high for me";
        }
        if (me.getEventInstance() != null) {
            return "in a pq rn";
        }
        if (BotHangout.advertised(me, now) != null) {
            return "at my stall rn";
        }
        if (!BotDeal.free(me) || b.shopper.running()) {
            return "busy rn";
        }
        Character lead = b.leader();
        return lead != null && lead != speaker ? "with a friend rn" : null;
    }

    private static String pick(String[] pool, Random r) {
        return pool[r.nextInt(pool.length)];
    }

    /** True = taken: the line was a party call, an "invite me", or a yes to a bot's "party?", and the brain never sees it. */
    public static boolean heard(Character speaker, String text, BotBrain.Chat chat, List<Bot> named) {
        if (chat != BotBrain.Chat.MAP && chat != BotBrain.Chat.WHISPER) {
            return false;
        }
        Kind k = read(text);
        if (k == null) {
            return false;
        }
        long now = BotClock.now();
        Random r = Bot.rng();
        if (k == Kind.YES) {
            List<Bot> yes = new ArrayList<>();
            for (Bot b : named.isEmpty() ? BotRoster.bots() : named) {
                if (b.bot != null && b.bot != speaker && b.bot.getMap() == speaker.getMap() && offering(b.bot.getId(), speaker.getId(), now)) {
                    yes.add(b);
                }
            }
            for (Bot b : yes) {
                OFFERS.remove(key(b.bot.getId(), speaker.getId()));
                reply(b, speaker, chat, why(b, speaker, now), true, r);
            }
            return !yes.isEmpty();
        }
        if (!named.isEmpty()) {
            for (Bot b : named) {
                reply(b, speaker, chat, why(b, speaker, now), true, r);
            }
            return true;
        }
        List<Bot> ok = new ArrayList<>();
        for (Bot b : BotRoster.bots()) {
            if (b.bot != null && b.bot != speaker && b.bot.getMap() == speaker.getMap() && why(b, speaker, now) == null) {
                ok.add(b);
            }
        }
        ok.sort(Comparator.comparingDouble((Bot b) -> -BotReact.friendliness(b.bot.getId()))
                .thenComparingDouble(b -> b.bot.getPosition().distanceSq(speaker.getPosition())));
        int n = Math.min(ok.size(), k == Kind.CALL ? CALL_BOTS : 1);
        for (int i = 0; i < n; i++) {
            reply(ok.get(i), speaker, chat, null, i == 0, r);
        }
        return true;
    }

    /** One bot's answer: why not (named, or told), else a line and, when `invites`, the party request itself (he asks to be invited when he cannot send one). */
    private static void reply(Bot b, Character to, BotBrain.Chat chat, String why, boolean invites, Random r) {
        Character me = b.bot;
        if (why != null) {
            if (!why.isEmpty()) {
                say(me, to, chat, why, "party recruit: refused");
            }
            return;
        }
        BotWorld.answered(me.getId(), to.getId());
        boolean sent = invites && to.getParty() == null && invite.send(me, to);
        if (sent) {
            b.party.recruiting(BotClock.now());
        }
        say(me, to, chat, pick(sent ? SENT : ASK, r), "party recruit: " + (sent ? "invited" : "asked to be invited"));
    }

    /** A stranger asked for a party buff: only a party member gets one, so he asks to be invited. */
    public static void needParty(Bot b, Character to, BotBrain.Chat chat) {
        say(b.bot, to, chat, pick(NEED_PARTY, Bot.rng()), "party recruit: buff needs party");
    }

    private static void say(Character me, Character to, BotBrain.Chat chat, String line, String how) {
        BotTalk.how(how);
        if (chat == BotBrain.Chat.WHISPER) {
            BotVoice.prompted(me, to);
            BotVoice.whisper(me, to, line, 0);
        } else {
            BotVoice.map(me, to, line);
        }
    }

    /** He opens a party of his own and invites the player. */
    public static boolean send(Character bot, Character to) {
        Party p = bot.getParty();
        if (p == null) {
            if (!Party.createParty(bot, true)) {
                return false;
            }
            p = bot.getParty();
        }
        if (p.getMembers().size() >= 6 || !InviteCoordinator.createInvite(InviteType.PARTY, bot, p.getId(), to.getId())) {
            return false;
        }
        to.sendPacket(PacketCreator.partyInvite(bot));
        return true;
    }

    /** `joiner` just joined a party led by a bot (his request): the real player leads it, as in every party a bot is in. */
    public static void joined(Character joiner) {
        Party p = joiner.getParty();
        Character lead = p == null || p.getLeader() == null ? null : p.getLeader().getPlayer();
        Bot b = lead == null ? null : BotRoster.BOTS.get(lead.getId());
        if (b == null || joiner.getClient() instanceof BotClient || !(lead.getClient() instanceof BotClient)) {
            return;
        }
        if (BotKpqLead.leads(b) || BotLpqLead.RUN.leads(b) || BotOpq.RUN.leads(b) || BotHpqLead.leads(b)) { // he asked to join a bot's PQ run: the bot keeps leading
            return;
        }
        joiner.getWorldServer().updateParty(p.getId(), PartyOperation.CHANGE_LEADER, p.getMemberById(joiner.getId()));
        BotReact.joined(lead, joiner);
    }

    /** Tick: a party he opened that nobody joined is closed. */
    public static boolean abandoned(Party p, long recruitAt, long now) {
        return recruitAt != 0 && p.getMembers().size() <= 1 && now - recruitAt > WAIT_MS;
    }
}
